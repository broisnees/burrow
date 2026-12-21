package app.burrow.android

import app.burrow.android.data.DataPreference
import app.burrow.android.data.NetMode
import app.burrow.android.data.NetworkKind
import app.burrow.android.data.Rules
import app.burrow.android.firewall.Chain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuEngineTest {
    private val rules = Rules()
        .withNetworkMode("bank", NetMode.DataOnly)
        .withNetworkMode("video", NetMode.WifiOnly)
        .withNetworkMode("game", NetMode.Off)
        .withNetworkMode("chat", NetMode.PreferData)

    @Test fun onWifiWithMobileDataUpPreferDataAppsFollowTheirDataSwitch() {
        assertEquals(setOf("game"), rules.blockedNow(NetworkKind.Wifi, cellularUp = true))
    }

    @Test fun wifiBlockedAppMovesToMobileDataInsteadOfLosingInternet() {
        val r = Rules().copy(wifiBlocked = setOf("nbank"))
        assertEquals(emptySet<String>(), r.blockedNow(NetworkKind.Wifi, cellularUp = true))
        assertEquals(setOf("nbank"), r.blockedNow(NetworkKind.Wifi, cellularUp = false))
        assertTrue("nbank" in r.onMobileData)
        val both = r.copy(dataBlocked = setOf("nbank"))
        assertEquals(setOf("nbank"), both.blockedNow(NetworkKind.Wifi, cellularUp = true))
        assertFalse("nbank" in both.onMobileData)
    }

    @Test fun onWifiWithoutMobileDataAWifiBlockedAppIsCut() {
        assertEquals(setOf("bank", "game"), rules.blockedNow(NetworkKind.Wifi, cellularUp = false))
    }

    @Test fun onMobileData() {
        assertEquals(setOf("video", "game"), rules.blockedNow(NetworkKind.Cellular, cellularUp = true))
    }

    @Test fun chainScriptDeniesThenAllowsAndRejectsBadNames() {
        val s = Chain.script(setOf("b.app", "a.app"), setOf("c.app", "x; reboot"))
        val lines = s.lines()
        assertTrue(lines[0].startsWith("cmd connectivity set-chain3-enabled true"))
        assertTrue(lines[1].contains("set-package-networking-enabled false 'a.app'"))
        assertTrue(lines[2].contains("set-package-networking-enabled false 'b.app'"))
        assertTrue(lines[3].contains("set-package-networking-enabled true 'c.app'"))
        assertTrue(lines[3].contains("get-package-networking-enabled 'c.app'"))
        assertFalse(s.contains("reboot"))
        assertFalse(Chain.script(emptySet(), setOf("c.app")).contains("set-chain3-enabled"))
    }

    @Test fun neverBlockSkipsAutomaticBlocksButNotSwitches() {
        val r = Rules(lockdownAllow = setOf("bank"), pauses = mapOf("bank" to Long.MAX_VALUE, "game" to Long.MAX_VALUE),
            wifiBlocked = setOf("x"))
        assertEquals(setOf("game", "x"), r.blockedOn(NetworkKind.Wifi))
    }

    @Test fun kernelDumpParse() {
        val dump = """
          current ownerMatch configuration: 6144 OEM_DENY_3_MATCH BACKGROUND_MATCH
          sUidOwnerMap:
            1010231 OEM_DENY_3_MATCH
            10278 DOZABLE_MATCH OEM_DENY_3_MATCH
            20219 DOZABLE_MATCH BACKGROUND_MATCH
            1000 OEM_DENY_3_MATCH
        """.trimIndent()
        assertEquals(setOf(10231, 10278), Chain.deniedAppIds(dump))
    }

    @Test fun chainFailuresParse() {
        assertEquals(setOf("a.app", Chain.CHAIN), Chain.failed("x\n${Chain.FAIL}a.app\n${Chain.FAIL}${Chain.CHAIN}\n"))
    }

    @Test fun preferredUidsParse() {
        assertEquals(setOf(10372, 10200), DataPreference.parse("10372;10200"))
        assertEquals(emptySet<Int>(), DataPreference.parse(null))
        assertEquals(emptySet<Int>(), DataPreference.parse("null"))
    }
}
