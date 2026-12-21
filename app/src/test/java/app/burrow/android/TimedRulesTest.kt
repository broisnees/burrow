package app.burrow.android

import app.burrow.android.data.NetworkKind
import app.burrow.android.data.Rules
import org.junit.Assert.assertEquals
import org.junit.Test

class TimedRulesTest {
    @Test fun expiresAtDeadlineWithoutClearingOtherRules() {
        val saved = Rules(setOf("a"), setOf("b"))
        val paused = saved.withPause("a", 100).withPause("c", 120)
        assertEquals(setOf("a", "b", "c"), paused.expire(99).blockedOn(NetworkKind.Cellular))
        assertEquals(setOf("b", "c"), paused.expire(100).blockedOn(NetworkKind.Cellular))
        assertEquals(setOf("a", "c"), paused.expire(100).blockedOn(NetworkKind.Wifi))
        assertEquals(saved, paused.expire(120))
    }

    @Test fun repeatedCancellationAndEditsAreSafe() {
        val edited = Rules().withPause("a", 100).copy(dataBlocked = setOf("a"))
        val ended = edited.withPause("a", null)
        assertEquals(ended, ended.withPause("a", null))
        assertEquals(setOf("a"), ended.blockedOn(NetworkKind.Cellular))
        assertEquals(emptySet<String>(), ended.blockedOn(NetworkKind.Wifi))
    }

    @Test fun reschedulingKeepsOnlyLatestDeadline() {
        val rules = Rules().withPause("a", 10).withPause("a", 20)
        assertEquals(setOf("a"), rules.expire(10).restricted)
        assertEquals(emptySet<String>(), rules.expire(20).restricted)
        assertEquals(emptySet<String>(), rules.blockedOn(NetworkKind.None))
    }
}
