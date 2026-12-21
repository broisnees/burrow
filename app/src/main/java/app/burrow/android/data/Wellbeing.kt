package app.burrow.android.data

import androidx.compose.runtime.Immutable
import java.time.DayOfWeek
import java.time.LocalDateTime

/** A weekly block window. Minutes of day; end before start means it runs overnight. */
@Immutable
data class Schedule(val start: Int, val end: Int, val days: Int = ALL_DAYS) {
    fun hasDay(d: DayOfWeek) = days and (1 shl (d.value - 1)) != 0

    fun isActive(now: LocalDateTime): Boolean {
        val m = now.hour * 60 + now.minute
        val today = now.dayOfWeek
        return if (start < end) hasDay(today) && m >= start && m < end
        else (hasDay(today) && m >= start) || (hasDay(today.minus(1)) && m < end)
    }

    /** The next moment this window opens or closes, strictly after [now]. */
    fun nextChange(now: LocalDateTime): LocalDateTime? {
        val base = now.toLocalDate()
        var best: LocalDateTime? = null
        for (d in 0..8L) {
            val day = base.plusDays(d)
            for (m in intArrayOf(start, end)) {
                val t = day.atTime(m / 60, m % 60)
                if (t.isAfter(now) && (best == null || t.isBefore(best))) best = t
            }
        }
        return best
    }

    fun label(): String {
        val dayText = when (days) {
            ALL_DAYS -> "Every day"
            WEEKDAYS -> "Mon–Fri"
            WEEKEND -> "Sat–Sun"
            else -> DayOfWeek.entries.filter(::hasDay).joinToString(" ") {
                it.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
            }
        }
        return "${hhmm(start)}–${hhmm(end)} · $dayText"
    }

    fun encode() = "$start,$end,$days"

    companion object {
        const val ALL_DAYS = 0b1111111
        const val WEEKDAYS = 0b0011111
        const val WEEKEND = 0b1100000
        fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        fun decode(s: String): Schedule? = s.split(',').mapNotNull { it.toIntOrNull() }
            .takeIf { it.size == 3 }?.let { Schedule(it[0], it[1], it[2]) }
    }
}

/** Daily limits. null = no limit. */
@Immutable
data class Limit(val minutes: Int? = null, val megabytes: Int? = null) {
    val isEmpty get() = minutes == null && megabytes == null
}

@Immutable
data class AppUsage(val foregroundMs: Long = 0, val wifiBytes: Long = 0, val mobileBytes: Long = 0) {
    val totalBytes get() = wifiBytes + mobileBytes

    fun exceeds(limit: Limit) =
        (limit.minutes != null && foregroundMs >= limit.minutes * 60_000L) ||
            (limit.megabytes != null && totalBytes >= limit.megabytes * 1_000_000L)
}

fun formatDuration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> if (ms > 0) "<1m" else "0m"
        m < 60 -> "${m}m"
        else -> "${m / 60}h ${m % 60}m"
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.1f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    b >= 1_000 -> "%.0f KB".format(b / 1e3)
    else -> "$b B"
}
