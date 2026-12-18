package com.b00m.guard.firewall

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.b00m.guard.B00mApp
import com.b00m.guard.data.NetworkKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-app firewall without root. Blocked apps for the current network are routed into a local VPN.
 * Their packets are read only to log who tried to connect where, then dropped, so they get no
 * connection. Every other app keeps its normal route and never touches this service. Idle cost: one
 * thread parked in poll(), zero CPU until a blocked app sends something.
 */
class FirewallService : VpnService() {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tun: ParcelFileDescriptor? = null
    private var applied: Policy? = null
    private var reader: PacketReader? = null

    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private val networks = ConcurrentHashMap<Network, NetworkCapabilities>()
    private val networkKind = MutableStateFlow(NetworkKind.None)
    private val cellularUp = MutableStateFlow(false)
    private var callbackRegistered = false

    /** Tracks real (non-VPN) networks, so our own tunnel never hides whether we are on Wi-Fi. */
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            networks[network] = caps
            networkKind.value = currentKind()
            cellularUp.value = networks.values.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
        }

        override fun onLost(network: Network) {
            networks.remove(network)
            networkKind.value = currentKind()
            cellularUp.value = networks.values.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as B00mApp
        if (intent?.action == ACTION_STOP) {
            app.prefs.setFirewallEnabled(false)
            shutdown()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_HANDOFF || app.prefs.engine.value == com.b00m.guard.data.FirewallEngine.Root) {
            // Root mode enforces in the kernel: release the VPN slot without turning the firewall off.
            shutdown(report = false)
            return START_NOT_STICKY
        }
        // Started by us or by Always-on VPN: either way the user wants it on.
        app.prefs.setFirewallEnabled(true)
        if (!callbackRegistered) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            networkKind.value = currentKind()
            cm.registerNetworkCallback(request, callback)
            callbackRegistered = true
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            observe(app)
            watchLimits(app)
        }
        return START_STICKY
    }

    /**
     * Daily limits: while any app has one, compare today's usage every few minutes and block the
     * apps that went over. Nothing runs when no limits are set.
     */
    private fun watchLimits(app: B00mApp) = scope.launch {
        app.prefs.rules.collectLatest { rules ->
            if (rules.limits.isEmpty()) return@collectLatest
            while (true) {
                val usage = app.usage.refresh()
                if (usage != null) {
                    val over = rules.limits.filter { (pkg, l) -> usage[pkg]?.exceeds(l) == true }.keys
                    withContext(Dispatchers.Main) { app.prefs.setLimitBlocked(app.prefs.rules.value.limitBlocked + over) }
                }
                delay(3 * 60_000L)
            }
        }
    }

    private fun observe(app: B00mApp) = scope.launch {
        // Apply immediately, keeping only the newest pending policy during a rebuild.
        combine(networkKind, cellularUp, app.prefs.rules) { kind, cell, rules ->
            if (rules.lockdown) Policy(kind, true, rules.lockdownAllow)
            // Apps move to mobile data only if root or Shizuku could tell Android to (DataPreference).
            else Policy(kind, false, rules.blockedNow(kind, cell && app.shell.ready))
        }
            .distinctUntilChanged()
            .conflate()
            .collect { apply(it) }
    }

    private fun currentKind(): NetworkKind {
        // A visible Wi-Fi network can be a captive portal while mobile data is the default.
        val active = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (active != null) {
            if (active.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                active.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return NetworkKind.Wifi
            if (active.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return NetworkKind.Cellular
        }
        var cellular = false
        for (caps in networks.values) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) return NetworkKind.Wifi // Android prefers Wi-Fi/Ethernet whenever it is up.
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cellular = true
        }
        return if (cellular) NetworkKind.Cellular else NetworkKind.None
    }

    @Synchronized
    private fun apply(target: Policy) {
        if (!callbackRegistered || target == applied) return
        val builder = Builder()
            .setSession("Burrow firewall")
            .addAddress("10.111.222.1", 32)
            .addAddress("fd00:b00:b00::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            // DNS for blocked apps goes into the tunnel too, so lookups can't leak out.
            .addDnsServer("10.111.222.2")
            .addDnsServer("fd00:b00:b00::2")
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        var added = 0
        if (target.lockdown) {
            // Everything goes into the tunnel except us and the user's allowlist.
            builder.addDisallowedApplication(packageName)
            for (pkg in target.packages) runCatching { builder.addDisallowedApplication(pkg) }
            added = -1
        } else {
            for (pkg in target.packages) {
                try {
                    builder.addAllowedApplication(pkg); added++
                } catch (_: Exception) { /* uninstalled since the rule was made */ }
            }
            // Nothing to block here: route only ourselves (we never use the network) so the service
            // stays alive to react the moment the network type changes.
            if (added == 0) builder.addAllowedApplication(packageName)
        }

        val next = try {
            builder.establish()
        } catch (e: Exception) {
            Log.w(TAG, "establish failed", e); null
        } ?: run {
            // Consent was revoked: turn the switch off instead of pretending to block.
            (application as B00mApp).prefs.setFirewallEnabled(false)
            shutdown()
            return
        }
        val previous = tun
        val previousReader = reader
        tun = next
        reader = PacketReader(next, cm, packageManager).also { it.start() }
        previousReader?.stop()
        previous?.close() // Close after the new tunnel is up, so blocked apps never leak in between.
        applied = target
        _active.value = true
        _blockingNow.value = added
        Log.i(TAG, "Applied ${target.network} policy, lockdown=${target.lockdown}, apps=$added")
    }

    @Synchronized
    private fun shutdown(report: Boolean = true) {
        scope.cancel()
        if (callbackRegistered) runCatching { cm.unregisterNetworkCallback(callback) }
        callbackRegistered = false
        reader?.stop()
        reader = null
        runCatching { tun?.close() }
        tun = null
        applied = null
        if (report) {
            _active.value = false
            _blockingNow.value = 0
        }
        stopSelf()
    }

    override fun onRevoke() {
        // Another VPN took over or the user turned us off in system settings.
        (application as B00mApp).prefs.setFirewallEnabled(false)
        shutdown()
    }

    override fun onDestroy() {
        if (tun != null || callbackRegistered) shutdown()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "B00mFirewall"
        const val ACTION_STOP = "com.b00m.guard.STOP"
        const val ACTION_HANDOFF = "com.b00m.guard.HANDOFF"

        /** The root engine reports its state through the same flows the UI already reads. */
        fun report(active: Boolean, blocking: Int) {
            _active.value = active
            _blockingNow.value = blocking
        }

        /** Turn the firewall on or off with whichever engine is selected. Returns false if VPN consent is needed first. */
        fun setEnabled(context: Context, on: Boolean): Boolean {
            val app = context.applicationContext as B00mApp
            if (app.prefs.engine.value == com.b00m.guard.data.FirewallEngine.Root) {
                app.prefs.setFirewallEnabled(on)
                return true
            }
            if (!on) { stop(context); return true }
            if (VpnService.prepare(context) != null) return false
            start(context)
            return true
        }

        /** Switch engines without changing whether the firewall is on. */
        fun switchEngine(context: Context, engine: com.b00m.guard.data.FirewallEngine): Boolean {
            val app = context.applicationContext as B00mApp
            app.prefs.setEngine(engine)
            if (engine == com.b00m.guard.data.FirewallEngine.Root) {
                if (_active.value || app.prefs.firewallEnabled.value) {
                    context.startService(Intent(context, FirewallService::class.java).setAction(ACTION_HANDOFF))
                }
                return true
            }
            report(false, 0)
            return !app.prefs.firewallEnabled.value || setEnabled(context, true)
        }

        private val _active = MutableStateFlow(false)
        val active: StateFlow<Boolean> = _active

        /** Apps routed into the tunnel right now (0 while the current network has no rules, -1 in lockdown). */
        private val _blockingNow = MutableStateFlow(0)
        val blockingNow: StateFlow<Int> = _blockingNow

        fun start(context: Context) {
            context.startService(Intent(context, FirewallService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, FirewallService::class.java).setAction(ACTION_STOP))
        }
    }
}

/** What the tunnel enforces: apps to block, or in lockdown the apps to let through. */
data class Policy(val network: NetworkKind, val lockdown: Boolean, val packages: Set<String>)
