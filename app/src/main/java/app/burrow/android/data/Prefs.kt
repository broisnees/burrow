package app.burrow.android.data

import app.burrow.android.B00mApp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Every per-app rule. Immutable so Compose can skip rows whose values did not change. */
@Immutable
data class Rules(
    val wifiBlocked: Set<String> = emptySet(),
    val dataBlocked: Set<String> = emptySet(),
    val pauses: Map<String, Long> = emptyMap(),
    /** Block every app except [lockdownAllow], on every network. [lockdownAllow] is the "Never block" list:
     *  Lockdown, Focus, schedules and limits all skip those apps. */
    val lockdown: Boolean = false,
    val lockdownAllow: Set<String> = emptySet(),
    val schedules: Map<String, Schedule> = emptyMap(),
    val limits: Map<String, Limit> = emptyMap(),
    /** Apps over today's limit. Cleared at midnight. */
    val limitBlocked: Set<String> = emptySet(),
    /** Apps that Focus mode pauses. */
    val focusApps: Set<String> = emptySet(),
    /** Apps whose sensors are cut off (re-applied after every reboot, Android forgets it). */
    val sensorBlocked: Set<String> = emptySet(),
    /** Apps sent over mobile data even while Wi-Fi is connected (root mode). */
    val preferData: Set<String> = emptySet(),
    /** Derived, never stored: schedule windows open right now. */
    val scheduledNow: Set<String> = emptySet(),
) {
    fun expire(now: Long) = copy(pauses = pauses.filterValues { it > now })

    fun withPause(pkg: String, until: Long?) =
        copy(pauses = if (until == null) pauses - pkg else pauses + (pkg to until))

    val restricted get() = wifiBlocked + dataBlocked + pauses.keys + scheduledNow + limitBlocked

    /** Blocked on both networks, whatever the per-network switches say. */
    private val always get() = (pauses.keys + scheduledNow + limitBlocked) - lockdownAllow

    fun blockedOn(network: NetworkKind): Set<String> = when (network) {
        NetworkKind.Wifi -> wifiBlocked + always
        NetworkKind.Cellular -> dataBlocked + always
        NetworkKind.None -> emptySet()
    }

    /**
     * Apps to cut off right now. On Wi-Fi, an app that prefers mobile data really runs on mobile data
     * while it is up, so its mobile data switch decides, not its Wi-Fi one.
     */
    fun blockedNow(network: NetworkKind, cellularUp: Boolean): Set<String> {
        if (network != NetworkKind.Wifi || !cellularUp) return blockedOn(network)
        val onData = onMobileData
        return (blockedOn(NetworkKind.Wifi) - onData) + (blockedOn(NetworkKind.Cellular) intersect onData)
    }

    /**
     * Apps sent over mobile data while Wi-Fi is up: the ones that prefer it, and the ones blocked on
     * Wi-Fi only, so "no Wi-Fi" means "use mobile data instead", not "no internet".
     */
    val onMobileData: Set<String> get() = preferData + (wifiBlocked - dataBlocked - always)

    fun networkMode(pkg: String): NetMode {
        val w = pkg in wifiBlocked
        val d = pkg in dataBlocked
        return when {
            w && d -> NetMode.Off
            d -> NetMode.WifiOnly
            w -> NetMode.DataOnly
            pkg in preferData -> NetMode.PreferData
            else -> NetMode.Both
        }
    }

    fun withNetworkMode(pkg: String, mode: NetMode): Rules {
        val (w, d, p) = when (mode) {
            NetMode.Both -> Triple(false, false, false)
            NetMode.WifiOnly -> Triple(false, true, false)
            NetMode.DataOnly -> Triple(true, false, true)
            NetMode.PreferData -> Triple(false, false, true)
            NetMode.Off -> Triple(true, true, false)
        }
        fun Set<String>.with(on: Boolean) = if (on) this + pkg else this - pkg
        return copy(wifiBlocked = wifiBlocked.with(w), dataBlocked = dataBlocked.with(d), preferData = preferData.with(p))
    }

    fun evaluate(now: LocalDateTime) = copy(scheduledNow = schedules.filterValues { it.isActive(now) }.keys)
}

enum class NetworkKind { Wifi, Cellular, None }

/**
 * Which networks one app may use. DataOnly and PreferData also route the app over mobile data while
 * Wi-Fi is connected (root mode, needs "Mobile data always active"); the others only block.
 */
enum class NetMode { Both, WifiOnly, DataOnly, PreferData, Off }

enum class ThemeMode { System, Light, Dark }

/** How blocking is enforced. Vpn works everywhere; Root uses the kernel firewall and leaves the VPN slot free (Tailscale etc). */
enum class FirewallEngine { Vpn, Root }

/**
 * All persisted state. Reads once at startup, then every write updates the in-memory flow first
 * and persists with apply() so the main thread never waits on disk. Mutations run on the main thread.
 */
class Prefs(private val context: Context, private val scope: CoroutineScope) {
    private val sp = context.getSharedPreferences("b00m", Context.MODE_PRIVATE)

    private val _rules = MutableStateFlow(read())
    val rules: StateFlow<Rules> = _rules.asStateFlow()

    private val _firewallEnabled = MutableStateFlow(sp.getBoolean(KEY_FIREWALL, false))
    val firewallEnabled: StateFlow<Boolean> = _firewallEnabled.asStateFlow()

    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME, null) ?: "") }.getOrDefault(ThemeMode.System)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _engine = MutableStateFlow(
        runCatching { FirewallEngine.valueOf(sp.getString(KEY_ENGINE, null) ?: "") }.getOrDefault(FirewallEngine.Vpn)
    )
    val engine: StateFlow<FirewallEngine> = _engine.asStateFlow()

    /** Apps pinned to the top of the home list, in the order the user pinned them. Kept apart from Rules so pinning never touches the firewall. */
    private val _pinned = MutableStateFlow(sp.getString(KEY_PINNED, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty())
    val pinned: StateFlow<List<String>> = _pinned.asStateFlow()

    fun setPinned(pkg: String, on: Boolean) {
        val next = if (on) (_pinned.value - pkg) + pkg else _pinned.value - pkg
        _pinned.value = next
        sp.edit().putString(KEY_PINNED, next.joinToString("\n")).apply()
    }

    fun setEngine(engine: FirewallEngine) {
        _engine.value = engine
        sp.edit().putString(KEY_ENGINE, engine.name).apply()
    }

    private var timer: Job? = null

    init {
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = reevaluate()
        }, IntentFilter(Intent.ACTION_TIME_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        reevaluate()
    }

    /**
     * Brings time-based rules up to date (pause expiry, schedule windows, the daily limit reset) and
     * arms one timer for the next change. An inexact alarm backs it up while the phone sleeps.
     */
    fun reevaluate() {
        timer?.cancel()
        val nowMs = System.currentTimeMillis()
        val now = LocalDateTime.now()
        val today = LocalDate.now().toEpochDay()
        var r = _rules.value.expire(nowMs).evaluate(now)
        if (sp.getLong(KEY_LIMIT_DAY, today) != today) r = r.copy(limitBlocked = emptySet())
        sp.edit().putLong(KEY_LIMIT_DAY, today).apply()
        if (r != _rules.value) { _rules.value = r; persist() }

        val zone = ZoneId.systemDefault()
        val next = listOfNotNull(
            r.pauses.values.minOrNull(),
            r.schedules.values.mapNotNull { it.nextChange(now) }.minOrNull()?.atZone(zone)?.toInstant()?.toEpochMilli(),
            LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().takeIf { r.limitBlocked.isNotEmpty() },
        ).minOrNull() ?: return
        timer = scope.launch {
            delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            reevaluate()
        }
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            context, 0, Intent(context, RulesTick::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next + 1000, pi)
    }

    private fun mutate(f: (Rules) -> Rules) {
        _rules.update(f)
        persist()
        reevaluate()
    }

    fun pause(pkg: String, minutes: Int?) =
        mutate { it.withPause(pkg, minutes?.let { m -> System.currentTimeMillis() + m * 60_000L }) }

    /** Focus mode: pause every focus app at once, or end it. */
    fun focus(minutes: Int?) = mutate { r ->
        val until = minutes?.let { System.currentTimeMillis() + it * 60_000L }
        r.copy(pauses = if (until == null) r.pauses - r.focusApps else r.pauses + r.focusApps.associateWith { until })
    }

    fun setWifiBlocked(pkg: String, blocked: Boolean) = mutate { it.copy(wifiBlocked = it.wifiBlocked.toggled(pkg, blocked)) }
    // Blocking mobile data also drops "send over mobile data", or the app would be routed into the block.
    fun setDataBlocked(pkg: String, blocked: Boolean) = mutate {
        it.copy(dataBlocked = it.dataBlocked.toggled(pkg, blocked), preferData = if (blocked) it.preferData - pkg else it.preferData)
    }
    fun setNetworkMode(pkg: String, mode: NetMode) = mutate { it.withNetworkMode(pkg, mode) }
    fun setLockdown(on: Boolean) = mutate { it.copy(lockdown = on) }
    fun setLockdownAllowed(pkg: String, allowed: Boolean) = mutate { it.copy(lockdownAllow = it.lockdownAllow.toggled(pkg, allowed)) }
    fun setFocusApp(pkg: String, on: Boolean) = mutate { it.copy(focusApps = it.focusApps.toggled(pkg, on)) }
    fun setSensorBlocked(pkg: String, on: Boolean) = mutate { it.copy(sensorBlocked = it.sensorBlocked.toggled(pkg, on)) }

    fun setSchedule(pkg: String, s: Schedule?) =
        mutate { it.copy(schedules = if (s == null) it.schedules - pkg else it.schedules + (pkg to s)) }

    fun setLimit(pkg: String, l: Limit) = mutate {
        it.copy(
            limits = if (l.isEmpty) it.limits - pkg else it.limits + (pkg to l),
            limitBlocked = it.limitBlocked - pkg, // A new limit gets a fresh check.
        )
    }

    fun setLimitBlocked(pkgs: Set<String>) { if (pkgs != _rules.value.limitBlocked) mutate { it.copy(limitBlocked = pkgs) } }

    fun unblockToday(pkg: String) = mutate { it.copy(limitBlocked = it.limitBlocked - pkg, limits = it.limits - pkg) }

    fun forget(pkg: String) = mutate {
        it.copy(
            wifiBlocked = it.wifiBlocked - pkg, dataBlocked = it.dataBlocked - pkg, pauses = it.pauses - pkg,
            schedules = it.schedules - pkg, limits = it.limits - pkg, limitBlocked = it.limitBlocked - pkg,
            preferData = it.preferData - pkg,
        )
    }

    /** Deep reset: every per-app rule back to default. Pins, theme and usage history stay. */
    fun resetRules() = mutate { Rules() }

    fun setFirewallEnabled(enabled: Boolean) {
        _firewallEnabled.value = enabled
        sp.edit().putBoolean(KEY_FIREWALL, enabled).apply()
    }

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        sp.edit().putString(KEY_THEME, mode.name).apply()
    }

    // ---- Backup ----

    fun export(): String = JSONObject().apply {
        val r = _rules.value
        put("version", 1)
        put("wifiBlocked", JSONArray(r.wifiBlocked.sorted()))
        put("dataBlocked", JSONArray(r.dataBlocked.sorted()))
        put("lockdownAllow", JSONArray(r.lockdownAllow.sorted()))
        put("focusApps", JSONArray(r.focusApps.sorted()))
        put("sensorBlocked", JSONArray(r.sensorBlocked.sorted()))
        put("preferData", JSONArray(r.preferData.sorted()))
        put("schedules", JSONObject(r.schedules.mapValues { it.value.encode() }))
        put("limits", JSONObject(r.limits.mapValues { (_, l) -> "${l.minutes ?: ""},${l.megabytes ?: ""}" }))
        put("theme", _theme.value.name)
        put("pinned", JSONArray(_pinned.value))
    }.toString(2)

    /** Replaces every rule with the backup's. Returns false if the file is not a Burrow backup. */
    fun import(json: String): Boolean = runCatching {
        val o = JSONObject(json)
        require(o.optInt("version") == 1)
        fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map(a::getString).toSet() }.orEmpty()
        fun map(k: String) = o.optJSONObject(k)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
        val r = Rules(
            wifiBlocked = set("wifiBlocked"), dataBlocked = set("dataBlocked"), lockdownAllow = set("lockdownAllow"),
            focusApps = set("focusApps"), sensorBlocked = set("sensorBlocked"), preferData = set("preferData"),
            schedules = map("schedules").mapNotNull { (k, v) -> Schedule.decode(v)?.let { k to it } }.toMap(),
            limits = map("limits").mapValues { (_, v) -> decodeLimit(v) }.filterValues { !it.isEmpty },
        )
        o.optJSONArray("pinned")?.let { a -> (0 until a.length()).map(a::getString).forEach { setPinned(it, true) } }
        o.optString("theme").takeIf { it.isNotEmpty() }?.let { t -> runCatching { setTheme(ThemeMode.valueOf(t)) } }
        mutate { r }
    }.isSuccess

    // ---- Storage ----

    private fun read(): Rules {
        fun set(k: String) = sp.getStringSet(k, emptySet()).orEmpty().toSet()
        fun pairs(k: String) = set(k).mapNotNull { e -> e.indexOf('|').takeIf { it > 0 }?.let { e.substring(0, it) to e.substring(it + 1) } }
        return Rules(
            wifiBlocked = set(KEY_WIFI),
            dataBlocked = set(KEY_DATA),
            pauses = set(KEY_PAUSES).mapNotNull { item ->
                item.substringAfterLast(':').toLongOrNull()?.let { item.substringBeforeLast(':') to it }
            }.toMap(),
            lockdown = sp.getBoolean(KEY_LOCKDOWN, false),
            lockdownAllow = set(KEY_LOCKDOWN_ALLOW),
            schedules = pairs(KEY_SCHEDULES).mapNotNull { (p, v) -> Schedule.decode(v)?.let { p to it } }.toMap(),
            limits = pairs(KEY_LIMITS).associate { (p, v) -> p to decodeLimit(v) },
            limitBlocked = set(KEY_LIMIT_BLOCKED),
            focusApps = set(KEY_FOCUS),
            sensorBlocked = set(KEY_SENSORS),
            preferData = set(KEY_PREFER_DATA),
        )
    }

    private fun persist() {
        val r = _rules.value
        sp.edit()
            .putStringSet(KEY_WIFI, r.wifiBlocked).putStringSet(KEY_DATA, r.dataBlocked)
            .putStringSet(KEY_PAUSES, r.pauses.map { (pkg, end) -> "$pkg:$end" }.toSet())
            .putBoolean(KEY_LOCKDOWN, r.lockdown).putStringSet(KEY_LOCKDOWN_ALLOW, r.lockdownAllow)
            .putStringSet(KEY_SCHEDULES, r.schedules.map { (p, s) -> "$p|${s.encode()}" }.toSet())
            .putStringSet(KEY_LIMITS, r.limits.map { (p, l) -> "$p|${l.minutes ?: ""},${l.megabytes ?: ""}" }.toSet())
            .putStringSet(KEY_LIMIT_BLOCKED, r.limitBlocked)
            .putStringSet(KEY_FOCUS, r.focusApps)
            .putStringSet(KEY_SENSORS, r.sensorBlocked)
            .putStringSet(KEY_PREFER_DATA, r.preferData)
            .apply()
    }

    private fun decodeLimit(v: String) = v.split(',').let { Limit(it.getOrNull(0)?.toIntOrNull(), it.getOrNull(1)?.toIntOrNull()) }

    private fun Set<String>.toggled(pkg: String, on: Boolean) = if (on) this + pkg else this - pkg

    private companion object {
        const val KEY_LOCKDOWN = "lockdown"
        const val KEY_LOCKDOWN_ALLOW = "lockdown_allow"
        const val KEY_PAUSES = "pause_deadlines"
        const val KEY_WIFI = "wifi_blocked"
        const val KEY_DATA = "data_blocked"
        const val KEY_SCHEDULES = "schedules"
        const val KEY_LIMITS = "limits"
        const val KEY_LIMIT_BLOCKED = "limit_blocked"
        const val KEY_LIMIT_DAY = "limit_day"
        const val KEY_FOCUS = "focus_apps"
        const val KEY_SENSORS = "sensor_blocked"
        const val KEY_PREFER_DATA = "prefer_data"
        const val KEY_FIREWALL = "firewall_enabled"
        const val KEY_THEME = "theme"
        const val KEY_ENGINE = "firewall_engine"
        const val KEY_PINNED = "pinned"
    }
}

/** Alarm target: wakes the process to apply a schedule or expiry while the phone sleeps. */
class RulesTick : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as B00mApp).prefs.reevaluate()
    }
}
