package app.burrow.android

import app.burrow.android.data.NetMode
import app.burrow.android.data.Rules
import app.burrow.android.firewall.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetModeTest {
    @Test fun everyModeRoundTrips() {
        NetMode.entries.forEach { m -> assertEquals(m, Rules().withNetworkMode("a", m).networkMode("a")) }
    }

    @Test fun dataOnlyBlocksWifiAndRoutes() {
        val r = Rules().withNetworkMode("bank", NetMode.DataOnly)
        assertTrue("bank" in r.wifiBlocked && "bank" in r.preferData && "bank" !in r.dataBlocked)
        val back = r.withNetworkMode("bank", NetMode.Both)
        assertTrue(back.wifiBlocked.isEmpty() && back.preferData.isEmpty())
    }

    @Test fun routesOnlyWithAMobileInterface() {
        val s = Routes.script(setOf(10200), "rmnet_data1")
        assertTrue(s.contains("ip rule add iif lo uidrange 10200-10200 lookup rmnet_data1 priority ${Routes.PRIORITY}"))
        assertTrue(s.contains("ip -6 rule add iif lo uidrange 10200-10200 lookup rmnet_data1"))
        assertTrue(s.startsWith(Routes.remove()))
        assertFalse(Routes.script(setOf(10200), null).contains("rule add"))
        assertFalse(Routes.script(setOf(10200), "x; reboot").contains("rule add"))
    }
}
