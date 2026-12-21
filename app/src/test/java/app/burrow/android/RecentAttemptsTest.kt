package app.burrow.android

import app.burrow.android.firewall.PacketInfo
import app.burrow.android.firewall.RecentAttempts
import org.junit.Assert.*
import org.junit.Test

class RecentAttemptsTest {
    private val packet = PacketInfo(4, 20, 17, byteArrayOf(), byteArrayOf(1,2,3,4), 12345, 443, true, null)

    @Test fun reusedSocketExpiresEvenWithRepeatedTraffic() {
        val seen = RecentAttempts()
        assertFalse(seen.duplicate(1, packet, 0))
        assertTrue(seen.duplicate(1, packet, 2500))
        assertFalse(seen.duplicate(1, packet, 3000))
    }

    @Test fun separateAppsAndDestinationsAreCounted() {
        val seen = RecentAttempts()
        assertFalse(seen.duplicate(1, packet, 0))
        assertFalse(seen.duplicate(2, packet, 1))
        assertFalse(seen.duplicate(1, packet.copy(dstPort = 80), 2))
        assertFalse(seen.duplicate(1, packet.copy(dst = byteArrayOf(1,2,3,5)), 3))
    }
}
