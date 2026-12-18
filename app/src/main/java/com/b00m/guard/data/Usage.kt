package com.b00m.guard.data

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

    private val _week = MutableStateFlow<List<DayUsage>?>(null)
    /** The last 7 days, oldest first; today is last. Null until loaded or without access. */
    val week: StateFlow<List<DayUsage>?> = _week.asStateFlow()

    /** Home screens count as "not using an app", like Digital Wellbeing. */
    private val launchers by lazy {
        val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        pm.queryIntentActivities(home, 0).mapTo(HashSet()) { it.activityInfo.packageName } + "com.android.systemui"
    }

    /**
     * One pass over 7 days of events, crediting each session to its day and hour (sessions crossing
     * midnight or an hour are split). Device data per day comes from 14 summary queries. Runs on IO;
     * about 100 ms for a heavy week, and only while the Usage tab is open.
     */
    suspend fun refreshWeek(): List<DayUsage>? = lock.withLock {
        if (!hasAccess()) return@withLock null.also { _week.value = null }
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val now = System.currentTimeMillis()
            val starts = LongArray(7) { today.minusDays((6 - it).toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
            val ends = LongArray(7) { if (it < 6) starts[it + 1] else now }
            val hours = Array(7) { LongArray(24) }
            val apps = Array(7) { HashMap<String, Long>() }
            val unlocks = IntArray(7)
            fun dayOf(t: Long): Int { for (d in 6 downTo 0) if (t >= starts[d]) return d; return -1 }
            fun credit(pkg: String, from: Long, to: Long) {
                var t = maxOf(from, starts[0])
                while (t < to) {
                    val d = dayOf(t)
                    val hour = ((t - starts[d]) / HOUR).toInt().coerceIn(0, 23)
                    val stop = minOf(to, ends[d], starts[d] + (hour + 1) * HOUR)
                    if (stop <= t) break
                    hours[d][hour] += stop - t
                    apps[d][pkg] = (apps[d][pkg] ?: 0) + (stop - t)
                    t = stop
                }
            }
            val usm = context.getSystemService(UsageStatsManager::class.java)
            val events = usm.queryEvents(starts[0], now)
            val e = UsageEvents.Event()
            val resumed = HashMap<String, Long>()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> if (e.packageName !in launchers) resumed.putIfAbsent(e.packageName, e.timeStamp)
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                        resumed.remove(e.packageName)?.let { credit(e.packageName, it, e.timeStamp) }
                    KEYGUARD_HIDDEN -> dayOf(e.timeStamp).takeIf { it >= 0 }?.let { unlocks[it]++ }
                }
            }
            for ((p, t) in resumed) credit(p, t, now)
            val nsm = context.getSystemService(NetworkStatsManager::class.java)
            fun device(type: Int, d: Int) = runCatching {
                nsm.querySummaryForDevice(type, null, starts[d], ends[d]).let { it.rxBytes + it.txBytes }
            }.getOrDefault(0L)
            List(7) { d ->
                DayUsage(starts[d], hours[d].sum(), device(ConnectivityManager.TYPE_WIFI, d), device(ConnectivityManager.TYPE_MOBILE, d),
                    unlocks[d], hours[d].toList(), apps[d])
            }
        }.also { _week.value = it }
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
) {
    val totalBytes get() = wifiBytes + mobileBytes
}
