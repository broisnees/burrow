package app.burrow.android.data

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * Today's screen time and data per app, from Android's own counters (no tracking of our own).
 * Needs Usage access, which the user grants once in system settings (or Burrow grants via root/Shizuku).
 */
class Usage(private val context: Context) {
    private val pm = context.packageManager
    private val lock = Mutex()
    private val _today = MutableStateFlow<Map<String, AppUsage>?>(null)
    val today: StateFlow<Map<String, AppUsage>?> = _today.asStateFlow()

    private val _history = MutableStateFlow<List<DayUsage>?>(null)
    /** The last [HISTORY_DAYS] days, oldest first; today is last. Null until loaded or without access. */
    val history: StateFlow<List<DayUsage>?> = _history.asStateFlow()

    /** Home screens count as "not using an app", like Digital Wellbeing. */
    private val launchers by lazy {
        val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        pm.queryIntentActivities(home, 0).mapTo(HashSet()) { it.activityInfo.packageName } + "com.android.systemui"
    }

    private val days = DayStore(java.io.File(context.filesDir, "usage_days.json"))

    /**
     * 90 days of screen time and data. Android keeps exact screen time for only ~10 days, so every
     * finished day is saved once and never recomputed; after the first load only today is computed.
     * One pass over the needed events credits each session to its day and hour (split at midnight and
     * on the hour). Runs on IO and only while a screen that shows it is open.
     */
    suspend fun refreshHistory(): List<DayUsage>? = lock.withLock {
        if (!hasAccess()) return@withLock null.also { _history.value = null }
        withContext(Dispatchers.IO) {
            val began = android.os.SystemClock.elapsedRealtime()
            val n = HISTORY_DAYS
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val now = System.currentTimeMillis()
            val starts = LongArray(n) { today.minusDays((n - 1 - it).toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
            val ends = LongArray(n) { if (it < n - 1) starts[it + 1] else now }
            val saved = days.load()
            val need = BooleanArray(n) { it == n - 1 || saved[starts[it]] == null }
            val first = need.indexOfFirst { it }
            val hours = arrayOfNulls<LongArray>(n)
            val apps = arrayOfNulls<HashMap<String, Long>>(n)
            for (d in 0 until n) if (need[d]) { hours[d] = LongArray(24); apps[d] = HashMap() }
            val unlocks = IntArray(n)
            fun dayOf(t: Long): Int {
                if (t < starts[0]) return -1
                // Binary search: n is 90 and this runs per event.
                var lo = 0; var hi = n - 1
                while (lo < hi) { val mid = (lo + hi + 1) / 2; if (starts[mid] <= t) lo = mid else hi = mid - 1 }
                return lo
            }
            fun credit(pkg: String, from: Long, to: Long) {
                var t = maxOf(from, starts[first])
                while (t < to) {
                    val d = dayOf(t)
                    val hour = ((t - starts[d]) / HOUR).toInt().coerceIn(0, 23)
                    val stop = minOf(to, ends[d], starts[d] + (hour + 1) * HOUR)
                    if (stop <= t) break
                    if (need[d]) {
                        hours[d]!![hour] += stop - t
                        apps[d]!!.merge(pkg, stop - t, Long::plus)
                    }
                    t = stop
                }
            }
            var firstEvent = Long.MAX_VALUE
            val usm = context.getSystemService(UsageStatsManager::class.java)
            val events = usm.queryEvents(starts[first], now)
            val e = UsageEvents.Event()
            val resumed = HashMap<String, Long>()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (firstEvent == Long.MAX_VALUE) firstEvent = e.timeStamp
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> if (e.packageName !in launchers) resumed.putIfAbsent(e.packageName, e.timeStamp)
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                        resumed.remove(e.packageName)?.let { credit(e.packageName, it, e.timeStamp) }
                    KEYGUARD_HIDDEN -> dayOf(e.timeStamp).takeIf { it >= 0 && need[it] }?.let { unlocks[it]++ }
                }
            }
            for ((p, t) in resumed) credit(p, t, now)
            val nsm = context.getSystemService(NetworkStatsManager::class.java)
            fun device(type: Int, d: Int) = runCatching {
                nsm.querySummaryForDevice(type, null, starts[d], ends[d]).let { it.rxBytes + it.txBytes }
            }.getOrDefault(0L)
            val fresh = ArrayList<DayUsage>()
            val result = List(n) { d ->
                if (!need[d]) return@List saved.getValue(starts[d])
                val wifi = device(ConnectivityManager.TYPE_WIFI, d)
                val mobile = device(ConnectivityManager.TYPE_MOBILE, d)
                // Per-app data only for days with traffic; the top apps are enough for the list.
                val perApp = if (wifi + mobile == 0L) emptyMap() else {
                    val m = HashMap(bytes(ConnectivityManager.TYPE_WIFI, starts[d], ends[d]))
                    bytes(ConnectivityManager.TYPE_MOBILE, starts[d], ends[d]).forEach { (k, v) -> m.merge(k, v, Long::plus) }
                    m.entries.sortedByDescending { it.value }.take(TOP_APPS).associate { it.key to it.value }
                }
                DayUsage(
                    starts[d], hours[d]!!.sum(), wifi, mobile, unlocks[d], hours[d]!!.toList(), apps[d]!!,
                    appBytes = perApp,
                    recorded = d == n - 1 || (firstEvent != Long.MAX_VALUE && dayOf(firstEvent) <= d),
                ).also { if (d < n - 1) fresh += it }
            }
            if (fresh.isNotEmpty()) days.save(fresh, keepFrom = starts[0])
            android.util.Log.i("B00mUsage", "History: computed ${need.count { it }} of $n days in ${android.os.SystemClock.elapsedRealtime() - began} ms")
            result
        }.also { _history.value = it }
    }

    fun hasAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Reloads today's numbers off the main thread. Concurrent calls share one load. */
    suspend fun refresh(): Map<String, AppUsage>? = lock.withLock {
        if (!hasAccess()) return@withLock null.also { _today.value = null }
        withContext(Dispatchers.IO) {
            val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val now = System.currentTimeMillis()
            val fg = foreground(start, now)
            val wifi = bytes(ConnectivityManager.TYPE_WIFI, start, now)
            val mobile = bytes(ConnectivityManager.TYPE_MOBILE, start, now)
            (fg.keys + wifi.keys + mobile.keys).associateWith {
                AppUsage(fg[it] ?: 0, wifi[it] ?: 0, mobile[it] ?: 0)
            }
        }.also { _today.value = it }
    }

    /** Foreground time from resume/pause events: exact for today, unlike the daily buckets. */
    private fun foreground(start: Long, end: Long): Map<String, Long> {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val events = usm.queryEvents(start, end)
        val e = UsageEvents.Event()
        val resumed = HashMap<String, Long>()
        val total = HashMap<String, Long>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> if (e.packageName !in launchers) resumed.putIfAbsent(e.packageName, e.timeStamp)
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> resumed.remove(e.packageName)?.let {
                    total[e.packageName] = (total[e.packageName] ?: 0) + (e.timeStamp - it)
                }
            }
        }
        for ((p, t) in resumed) total[p] = (total[p] ?: 0) + (end - t) // Still on screen.
        return total
    }

    private fun bytes(type: Int, start: Long, end: Long): Map<String, Long> {
        val nsm = context.getSystemService(NetworkStatsManager::class.java)
        val out = HashMap<String, Long>()
        val names = HashMap<Int, String?>()
        runCatching {
            val stats = nsm.querySummary(type, null, start, end)
            try {
                val b = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(b)
                    val pkg = names.getOrPut(b.uid) { pm.getPackagesForUid(b.uid)?.firstOrNull() } ?: continue
                    out[pkg] = (out[pkg] ?: 0) + b.rxBytes + b.txBytes
                }
            } finally {
                stats.close()
            }
        }
        return out
    }
}

private const val HOUR = 3_600_000L
const val HISTORY_DAYS = 91 // 13 full weeks.
private const val TOP_APPS = 40
private const val KEYGUARD_HIDDEN = 18 // UsageEvents.Event.KEYGUARD_HIDDEN, API 28.

/** One day of the week view. [hours] has 24 entries of foreground ms. */
data class DayUsage(
    val start: Long,
    val foregroundMs: Long,
    val wifiBytes: Long,
    val mobileBytes: Long,
    val unlocks: Int,
    val hours: List<Long>,
    val apps: Map<String, Long>,
    /** Data per app (Wi-Fi + mobile), top apps only. */
    val appBytes: Map<String, Long> = emptyMap(),
    /** False when Android had already dropped this day's screen time before Burrow saved it. */
    val recorded: Boolean = true,
) {
    val totalBytes get() = wifiBytes + mobileBytes
}

/**
 * Finished days, saved once. One small JSON file (~90 days x 40 apps); read once per process, written
 * only when new days finish. Atomic replace so a crash never leaves half a file.
 */
private class DayStore(private val file: java.io.File) {
    private var cache: HashMap<Long, DayUsage>? = null

    fun load(): Map<Long, DayUsage> = cache ?: HashMap<Long, DayUsage>().also { m ->
        runCatching {
            val arr = org.json.JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                fun map(k: String) = o.optJSONObject(k)?.let { j -> j.keys().asSequence().associateWith { j.getLong(it) } }.orEmpty()
                val h = o.optJSONArray("h")
                val day = DayUsage(
                    o.getLong("s"), o.getLong("f"), o.getLong("w"), o.getLong("m"), o.getInt("u"),
                    List(24) { h?.optLong(it) ?: 0L }, map("a"), map("b"), o.optBoolean("r", true),
                )
                m[day.start] = day
            }
        }
        cache = m
    }

    fun save(fresh: List<DayUsage>, keepFrom: Long) {
        val m = HashMap(load())
        fresh.forEach { m[it.start] = it }
        m.keys.removeAll { it < keepFrom - 2 * 86_400_000L }
        cache = m
        val arr = org.json.JSONArray()
        m.values.sortedBy { it.start }.forEach { d ->
            arr.put(org.json.JSONObject().apply {
                put("s", d.start); put("f", d.foregroundMs); put("w", d.wifiBytes); put("m", d.mobileBytes); put("u", d.unlocks)
                put("r", d.recorded); put("h", org.json.JSONArray(d.hours)); put("a", org.json.JSONObject(d.apps as Map<*, *>))
                put("b", org.json.JSONObject(d.appBytes as Map<*, *>))
            })
        }
        runCatching {
            val tmp = java.io.File(file.path + ".tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        }
    }
}
