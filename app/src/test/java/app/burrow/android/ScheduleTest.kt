package app.burrow.android

import app.burrow.android.data.AppUsage
import app.burrow.android.data.Limit
import app.burrow.android.data.NetworkKind
import app.burrow.android.data.Rules
import app.burrow.android.data.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ScheduleTest {
    // 2026-12-14 is a Monday.
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 14 + day, h, m)

    @Test fun overnightWindowSpansMidnightOnTheRightDays() {
        val night = Schedule(23 * 60, 7 * 60, Schedule.WEEKDAYS) // Mon–Fri nights
        assertTrue(night.isActive(at(0, 23, 30)))   // Mon 23:30
        assertTrue(night.isActive(at(1, 6, 59)))    // Tue 06:59, from Monday night
        assertFalse(night.isActive(at(1, 7, 0)))    // ends at 07:00
        assertTrue(night.isActive(at(5, 3)))        // Sat 03:00, from Friday night
        assertFalse(night.isActive(at(5, 23, 30)))  // Saturday night isn't scheduled
        assertFalse(night.isActive(at(0, 3)))       // Mon 03:00: Sunday night isn't scheduled
    }

    @Test fun nextChangeFindsTheNearestBoundary() {
        val work = Schedule(9 * 60, 17 * 60, Schedule.WEEKDAYS)
        assertEquals(at(0, 9), work.nextChange(at(0, 8)))
        assertEquals(at(0, 17), work.nextChange(at(0, 9)))
    }

    @Test fun scheduledAndLimitedAppsAreBlockedOnBothNetworks() {
        val r = Rules(
            schedules = mapOf("a" to Schedule(9 * 60, 17 * 60)), limitBlocked = setOf("b"), wifiBlocked = setOf("c"),
        ).evaluate(at(0, 10))
        assertEquals(setOf("a", "b", "c"), r.blockedOn(NetworkKind.Wifi))
        assertEquals(setOf("a", "b"), r.blockedOn(NetworkKind.Cellular))
        assertEquals(setOf("b"), r.evaluate(at(0, 18)).blockedOn(NetworkKind.Cellular))
    }

    @Test fun limitsTripOnTimeOrData() {
        assertTrue(AppUsage(foregroundMs = 30 * 60_000L).exceeds(Limit(minutes = 30)))
        assertFalse(AppUsage(foregroundMs = 29 * 60_000L).exceeds(Limit(minutes = 30)))
        assertTrue(AppUsage(wifiBytes = 60_000_000, mobileBytes = 50_000_000).exceeds(Limit(megabytes = 100)))
        assertFalse(AppUsage(wifiBytes = 99_000_000).exceeds(Limit(megabytes = 100)))
    }

    @Test fun encodingRoundTrips() {
        val s = Schedule(22 * 60 + 30, 6 * 60 + 15, 0b1010101)
        assertEquals(s, Schedule.decode(s.encode()))
    }
}
