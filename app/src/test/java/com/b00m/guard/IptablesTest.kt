package com.b00m.guard

import com.b00m.guard.firewall.Iptables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IptablesTest {
    @Test fun bothNetworksBlocksEveryInterfaceIncludingVpnTunnels() {
        val r = Iptables.rules(setOf(10100), setOf(10100), null, v6 = false)
        assertTrue("-A b00m -m owner --uid-owner 10100 -j b00m_reject" in r)
        assertFalse(r.any { "-o wlan+" in it })
    }

    @Test fun wifiOnlyMatchesWifiInterfacesOnly() {
        val r = Iptables.rules(setOf(10200), emptySet(), null, v6 = false).filter { "10200" in it }
        assertEquals(Iptables.WIFI.size, r.size)
        assertTrue(r.all { Iptables.WIFI.any { i -> "-o $i " in it } })
    }

    @Test fun dataOnlyMatchesMobileInterfaces() {
        val r = Iptables.rules(emptySet(), setOf(10300), null, v6 = true).filter { "10300" in it }
        assertEquals(Iptables.MOBILE.size, r.size)
        assertTrue(r.none { "wlan" in it })
    }

    @Test fun lockdownAllowsListThenRejectsAppRange() {
        val r = Iptables.rules(setOf(10400), emptySet(), setOf(10500), v6 = false)
        val allow = r.indexOf("-A b00m -m owner --uid-owner 10500 -j RETURN")
        val reject = r.indexOf("-A b00m -m owner --uid-owner 10000-19999 -j b00m_reject")
        assertTrue(allow in 0 until reject)
        assertTrue(r.none { "10400" in it })
    }

    @Test fun v6UsesIcmp6Reject() {
        assertTrue(Iptables.rules(emptySet(), emptySet(), null, v6 = true).any { "icmp6-port-unreachable" in it })
        assertTrue(Iptables.script(emptySet(), emptySet(), null).contains("ip6tables-restore -w --noflush"))
    }

    @Test fun wifiOnlyBlockAlsoCoversTunnelsWhileOnWifi() {
        val onWifi = Iptables.rules(setOf(10600), emptySet(), null, v6 = false, current = com.b00m.guard.data.NetworkKind.Wifi)
        assertTrue("-A b00m -o tun+ -m owner --uid-owner 10600 -j b00m_reject" in onWifi)
        val onData = Iptables.rules(setOf(10600), emptySet(), null, v6 = false, current = com.b00m.guard.data.NetworkKind.Cellular)
        assertFalse(onData.any { "tun+" in it })
    }

    @Test fun dataOnlyBlockCoversTunnelsWhileOnMobile() {
        val r = Iptables.rules(emptySet(), setOf(10700), null, v6 = true, current = com.b00m.guard.data.NetworkKind.Cellular)
        assertTrue("-A b00m -o tun+ -m owner --uid-owner 10700 -j b00m_reject" in r)
    }

    @Test fun scriptLogsRejectsToNflogGroup() {
        assertTrue(Iptables.script(setOf(10800), emptySet(), null).contains("--nflog-group ${Iptables.LOG_GROUP}"))
    }
}
