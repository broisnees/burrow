package app.burrow.android.firewall

import app.burrow.android.shizuku.ShizukuState

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import app.burrow.android.B00mApp
import app.burrow.android.data.FirewallEngine
import app.burrow.android.data.NetworkKind
import app.burrow.android.data.Rules
import app.burrow.android.shizuku.RootState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root firewall: the same rules as the VPN firewall, enforced by the kernel (iptables owner match).
 * No VPN is used, so Tailscale or any other VPN app can run alongside. Rules live in the kernel, so
 * they keep working while B00M's process is dead; the app only rewrites them when rules change.
 *
 * Wi-Fi and mobile blocks match the outgoing interface. Traffic an app sends into another VPN
 * (Tailscale's tun0) has no Wi-Fi or mobile interface, so apps blocked on the network the phone is on
 * right now are also blocked on tun+. That part follows the current network, tracked here.
 */
class RootFirewall(private val app: B00mApp) {
    private var started = false
    private val cm by lazy { app.getSystemService(ConnectivityManager::class.java) }
    private val kind = MutableStateFlow(Net(NetworkKind.None, null))
    val log by lazy { RootLog(app) }
    private val chain by lazy { ChainFirewall(app) }

    /** The mobile data interface while it is up, even in the background behind Wi-Fi. Null otherwise. */
    val cellular get() = kind.value.cellular

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { kind.value = currentNet() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { kind.value = currentNet() }
        override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) { kind.value = currentNet() }
        override fun onLost(network: Network) { kind.value = currentNet() }
    }

    fun start() {
        if (started) return
        started = true
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        kind.value = currentNet()
        // Kernel rules outlive the process, so after a restart they are already enforcing. Show that on
        // the first frame (last known count) instead of "Starting…" until the rewrite lands.
        if (app.prefs.engine.value == FirewallEngine.Root && app.prefs.firewallEnabled.value &&
            (app.shell.root.value == RootState.Granted || chain.hasRules) && !FirewallService.active.value
        ) FirewallService.report(active = true, blocking = last.getInt(KEY_LAST, 0))
        runCatching { cm.registerNetworkCallback(request, callback) }
        // Wakes the process when a network comes up while B00M isn't running, so tun rules follow it.
        runCatching {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            cm.registerNetworkCallback(request, PendingIntent.getBroadcast(app, 7, Intent(app, NetWake::class.java), flags))
        }
        app.scope.launch {
            combine(
                combine(app.prefs.firewallEnabled, app.prefs.engine, app.prefs.rules, ::Triple),
                app.shell.root, app.shell.state, kind,
            ) { (on, engine, rules), root, shizuku, k ->
                Want(on && engine == FirewallEngine.Root, root == RootState.Granted,
                    shizuku == ShizukuState.Ready, rules, k)
            }
                .distinctUntilChanged()
                .collectLatest { want ->
                    delay(120) // Coalesce bursts of rule edits and network flaps into one rewrite.
                    gate.withLock { apply(want) }
                    // A failed write (Shizuku restarting, netd busy) is retried, so it never sits on "Starting…".
                    var wait = 3_000L
                    while (!lastOk) {
                        delay(wait)
                        gate.withLock { apply(want) }
                        wait = (wait * 3).coerceAtMost(60_000L)
                    }
                }
        }
        // After a restart the kernel rules are gone; reconnect root (only if approved before) to rewrite them.
        app.scope.launch {
            if (app.prefs.engine.value == FirewallEngine.Root && app.prefs.firewallEnabled.value) app.shell.autoConnectRoot()
        }
    }

    /** The physical network in use, ignoring VPNs (Tailscale's network has the VPN transport). */
    private fun currentNet(): Net {
        @Suppress("DEPRECATION")
        val nets = runCatching { cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } } }.getOrDefault(emptyList())
            .filter { (_, c) -> !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        // The internet APN, not IMS/MMS ones (those lack INTERNET, filtered above).
        val cell = nets.firstOrNull { (_, c) -> c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
            ?.let { (n, _) -> runCatching { cm.getLinkProperties(n)?.interfaceName }.getOrNull() }
        val k = when {
            nets.any { (_, c) -> c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } -> NetworkKind.Wifi
            cell != null || nets.any { (_, c) -> c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> NetworkKind.Cellular
            else -> NetworkKind.None
        }
        return Net(k, cell)
    }

    private data class Net(val kind: NetworkKind, val cellular: String?)

    private data class Want(val enforce: Boolean, val root: Boolean, val shizuku: Boolean, val rules: Rules, val net: Net) {
        val kind get() = net.kind
    }

    private var installed = false
    private var cleaned = false
    @Volatile private var lastOk = true
    /** One writer at a time: the rules collector, Check blocked apps and Deep reset. */
    private val gate = kotlinx.coroutines.sync.Mutex()

    private suspend fun apply(want: Want) {
        lastOk = true
        current = want
        if (!want.root) {
            log.stop()
            if (want.shizuku) return applyChain(want)
            if (want.enforce) FirewallService.report(active = false, blocking = 0)
            return
        }
        // Root is back: the kernel rules below take over from the Shizuku deny list.
        if (chain.hasRules || !chainSwept) { if (chain.clear()) chainSwept = true }
        if (!want.enforce) {
            log.stop()
            // Clear leftovers once per process (e.g. after switching back to VPN mode), then stay idle.
            if (installed || !cleaned) {
                app.shell.run(Iptables.remove() + "\n" + Routes.remove(), rootOnly = true)
                installed = false
                cleaned = true
            }
            if (app.prefs.engine.value == FirewallEngine.Root) FirewallService.report(active = false, blocking = 0)
            return
        }
        val pm = app.packageManager
        val uids = withContext(Dispatchers.Default) {
            fun uidsOf(pkgs: Collection<String>) = pkgs.mapNotNull { pkg ->
                try { pm.getPackageUid(pkg, 0) } catch (_: PackageManager.NameNotFoundException) { null }
            }.toSet()
            val r = want.rules
            Triple(uidsOf(r.blockedOn(NetworkKind.Wifi)), uidsOf(r.blockedOn(NetworkKind.Cellular)),
                if (r.lockdown) uidsOf(r.lockdownAllow) + android.os.Process.myUid() else null)
        }
        // Prefer mobile data is Android's own setting now (DataPreference); this drops rules older builds added.
        val result = app.shell.run(
            Iptables.script(uids.first, uids.second, uids.third, want.kind) + "\n" + Routes.remove() +
                "\n" + Iptables.verify(),
            rootOnly = true,
        )
        if (result.ok) {
            installed = true
            val blocking = if (uids.third != null) -1 else (uids.first + uids.second).size
            FirewallService.report(active = true, blocking = blocking)
            last.edit().putInt(KEY_LAST, blocking).apply()
            Log.i(TAG, "Root rules applied: wifi=${uids.first.size} data=${uids.second.size} lockdown=${uids.third != null} network=${want.kind}")
            log.start()
        } else {
            lastOk = false
            FirewallService.report(active = false, blocking = 0)
            Log.w(TAG, "Root rules failed: ${result.out.take(300)}")
        }
    }

    private var chainSwept = false

    /** Shizuku without root: Android's per-app deny list. A deny covers every network, so it follows the current one. */
    private suspend fun applyChain(want: Want) {
        if (!want.enforce) {
            // Once per process, also sweep the kernel list: off must mean nothing stays blocked.
            if (chain.hasRules || !chainSwept) { if (chain.clear()) chainSwept = true }
            if (app.prefs.engine.value == FirewallEngine.Root) FirewallService.report(active = false, blocking = 0)
            return
        }
        val r = want.rules
        // No network: nothing can leave anyway. Keep the current list instead of lifting every block.
        if (want.kind == NetworkKind.None && !r.lockdown) return
        val deny = chainDeny(want)
        if (chain.apply(deny).ok) {
            val blocking = if (r.lockdown) -1 else deny.size
            FirewallService.report(active = true, blocking = blocking)
            last.edit().putInt(KEY_LAST, blocking).apply()
        } else {
            lastOk = false
            FirewallService.report(active = false, blocking = 0)
        }
    }

    private suspend fun chainDeny(want: Want): Set<String> {
        val r = want.rules
        return if (r.lockdown) {
            val apps = app.apps.apps.filterNotNull().first()
            apps.filter { it.usesInternet }.mapTo(HashSet()) { it.pkg } - r.lockdownAllow
        } else r.blockedNow(want.kind, want.net.cellular != null)
    }

    @Volatile private var current: Want? = null

    /**
     * "Check blocked apps": compare Android's deny list with what the rules want right now and fix any
     * difference. Null without root or Shizuku (the list can't be read).
     */
    suspend fun check(): ChainFirewall.Outcome? {
        if (!app.shell.ready) return null
        return gate.withLock { checkLocked() }
    }

    private suspend fun checkLocked(): ChainFirewall.Outcome {
        val w = current
        val kernelMode = w != null && w.enforce && !w.root && w.shizuku
        return chain.apply(if (kernelMode) chainDeny(w!!) else emptySet())
    }

    /** Deep reset: lift every block Burrow put in Android, whatever the rules say. */
    suspend fun deepClean(): Boolean {
        if (!app.shell.ready) return false
        return gate.withLock { deepCleanLocked() }
    }

    private suspend fun deepCleanLocked(): Boolean {
        val ok = chain.clear()
        if (app.shell.root.value == RootState.Granted) {
            app.shell.run(Iptables.remove() + "\n" + Routes.remove(), rootOnly = true)
            installed = false
        }
        log.stop()
        return ok
    }

    private val last by lazy { app.getSharedPreferences("b00m_root", Context.MODE_PRIVATE) }

    companion object {
        private const val TAG = "B00mFirewall"
        private const val KEY_LAST = "last_blocking"
    }
}

/** A network came up while the process was asleep: starting the app is enough, RootFirewall does the rest. */
class NetWake : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as B00mApp).rootFirewall.start()
    }
}

/** Builds the shell script. Pure, so it is unit tested. */
object Iptables {
    private const val CHAIN = "b00m"
    private const val REJECT = "b00m_reject"
    const val LOG_GROUP = 47
    val WIFI = listOf("wlan+", "eth+", "v4-wlan+")
    val MOBILE = listOf("rmnet+", "r_rmnet+", "v4-rmnet+", "ccmni+", "v4-ccmni+", "seth+", "pdp+", "rev_rmnet+")
    val TUNNELS = listOf("tun+")

    /**
     * Rule lines (without the binary) for one address family. Both-network blocks match every
     * interface, VPN tunnels included. Single-network blocks match that network's interfaces, plus
     * tunnels while the phone is on that network, so a VPN like Tailscale can't carry the app around it.
     */
    fun rules(
        wifi: Set<Int>, data: Set<Int>, lockdownAllow: Set<Int>?, v6: Boolean, current: NetworkKind = NetworkKind.None,
    ): List<String> = buildList {
        add("-A $REJECT -p tcp -j REJECT --reject-with tcp-reset")
        add("-A $REJECT -j REJECT --reject-with ${if (v6) "icmp6-port-unreachable" else "icmp-port-unreachable"}")
        add("-A $CHAIN -o lo -j RETURN")
        if (lockdownAllow != null) {
            lockdownAllow.sorted().forEach { add("-A $CHAIN -m owner --uid-owner $it -j RETURN") }
            add("-A $CHAIN -m owner --uid-owner 10000-19999 -j $REJECT")
            return@buildList
        }
        val both = wifi intersect data
        both.sorted().forEach { add("-A $CHAIN -m owner --uid-owner $it -j $REJECT") }
        (wifi - both).sorted().forEach { uid -> WIFI.forEach { add("-A $CHAIN -o $it -m owner --uid-owner $uid -j $REJECT") } }
        (data - both).sorted().forEach { uid -> MOBILE.forEach { add("-A $CHAIN -o $it -m owner --uid-owner $uid -j $REJECT") } }
        val onNow = when (current) {
            NetworkKind.Wifi -> wifi - both
            NetworkKind.Cellular -> data - both
            else -> emptySet()
        }
        onNow.sorted().forEach { uid -> TUNNELS.forEach { add("-A $CHAIN -o $it -m owner --uid-owner $uid -j $REJECT") } }
    }

    fun script(wifi: Set<Int>, data: Set<Int>, lockdownAllow: Set<Int>?, current: NetworkKind = NetworkKind.None): String = buildString {
        for (v6 in listOf(false, true)) {
            val bin = if (v6) "ip6tables" else "iptables"
            // Fresh chains, hooked first in OUTPUT once. -w waits for netd's lock instead of failing.
            appendLine("$bin -w -N $CHAIN 2>/dev/null; $bin -w -N $REJECT 2>/dev/null")
            appendLine("$bin -w -F $CHAIN; $bin -w -F $REJECT")
            val lines = rules(wifi, data, lockdownAllow, v6, current)
            // One restore call is ~100x faster than a process per rule; fall back if the binary is missing.
            appendLine("if command -v $bin-restore >/dev/null; then $bin-restore -w --noflush <<'B00M_EOF'")
            appendLine("*filter")
            lines.forEach(::appendLine)
            appendLine("COMMIT")
            appendLine("B00M_EOF")
            appendLine("else")
            lines.forEach { appendLine("$bin -w $it") }
            appendLine("fi")
            // Copy each rejected packet's head to the activity log, rate limited. Optional: skipped if the kernel lacks it.
            appendLine(
                "$bin -w -I $REJECT 1 -m limit --limit 50/sec --limit-burst 100 -j NFLOG --nflog-group $LOG_GROUP 2>/dev/null || " +
                    "$bin -w -I $REJECT 1 -j NFLOG --nflog-group $LOG_GROUP 2>/dev/null || true"
            )
            appendLine("$bin -w -C OUTPUT -j $CHAIN 2>/dev/null || $bin -w -I OUTPUT 1 -j $CHAIN")
        }
    }

    /** Run last: the exit code is the last command's, so this confirms both hooks are in place. */
    fun verify() = "iptables -w -C OUTPUT -j $CHAIN && ip6tables -w -C OUTPUT -j $CHAIN"

    fun remove(): String = listOf("iptables", "ip6tables").joinToString("\n") { bin ->
        "$bin -w -D OUTPUT -j $CHAIN 2>/dev/null; $bin -w -F $CHAIN 2>/dev/null; $bin -w -X $CHAIN 2>/dev/null; " +
            "$bin -w -F $REJECT 2>/dev/null; $bin -w -X $REJECT 2>/dev/null"
    } + "\ntrue"
}

/**
 * Per-app routing over mobile data while Wi-Fi is up: one policy rule per app, looked up before
 * Android's own per-network rules (13000 VPN, 15000+ default network) so a VPN still wins.
 * If the mobile table has no route the lookup falls through to Wi-Fi, so nothing breaks.
 */
object Routes {
    const val PRIORITY = 14500
    private val IFACE = Regex("[A-Za-z0-9_.-]{1,15}")

    fun script(uids: Set<Int>, iface: String?): String = buildString {
        appendLine(remove())
        if (iface == null || !IFACE.matches(iface)) return@buildString
        for (uid in uids.sorted()) for (ip in listOf("ip", "ip -6")) {
            appendLine("$ip rule add iif lo uidrange $uid-$uid lookup $iface priority $PRIORITY 2>/dev/null")
        }
    }

    fun remove() = listOf("ip", "ip -6").joinToString("\n") { "while $it rule del priority $PRIORITY 2>/dev/null; do :; done" }
}
