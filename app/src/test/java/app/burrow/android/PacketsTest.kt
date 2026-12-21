package app.burrow.android

import app.burrow.android.firewall.Packets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketsTest {
    private fun ipv4(proto: Int, sport: Int, dport: Int, payload: ByteArray = ByteArray(0), tcpFlags: Int = 0x02): ByteArray {
        val l4 = if (proto == Packets.TCP) ByteArray(20).also { it[13] = tcpFlags.toByte() } else ByteArray(8)
        l4[0] = (sport shr 8).toByte(); l4[1] = sport.toByte(); l4[2] = (dport shr 8).toByte(); l4[3] = dport.toByte()
        val ip = ByteArray(20)
        ip[0] = 0x45; ip[9] = proto.toByte()
        byteArrayOf(10, 111, 222.toByte(), 1).copyInto(ip, 12)
        byteArrayOf(93, 184.toByte(), 216.toByte(), 34).copyInto(ip, 16)
        return ip + l4 + payload
    }

    @Test fun tcpSynOpensFlowButAckDoesNot() {
        val syn = ipv4(Packets.TCP, 40000, 443)
        val p = Packets.parse(syn, syn.size)!!
        assertEquals(443, p.dstPort); assertEquals(40000, p.srcPort); assertTrue(p.opensFlow)
        val ack = ipv4(Packets.TCP, 40000, 443, tcpFlags = 0x10)
        assertFalse(Packets.parse(ack, ack.size)!!.opensFlow)
    }

    @Test fun readsDnsQueryName() {
        val name = byteArrayOf(3) + "api".toByteArray() + byteArrayOf(7) + "example".toByteArray() + byteArrayOf(3) + "com".toByteArray() + byteArrayOf(0)
        val pkt = ipv4(Packets.UDP, 5000, 53, ByteArray(12) + name + ByteArray(4))
        assertEquals("api.example.com", Packets.parse(pkt, pkt.size)!!.dnsName)
    }

    @Test fun rejectsTruncatedAndUnknown() {
        assertNull(Packets.parse(ByteArray(10), 10))
        val icmp = ipv4(1, 0, 0)
        assertNull(Packets.parse(icmp, icmp.size))
        val bad = ByteArray(12) + byteArrayOf(70) + "x".toByteArray()
        assertNull(Packets.dnsName(bad, 12, bad.size))
    }

    private fun checksumOk(b: ByteArray, from: Int, to: Int, pseudo: Int): Boolean {
        var s = pseudo
        var i = from
        while (i + 1 < to) { s += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF); i += 2 }
        if (i < to) s += (b[i].toInt() and 0xFF) shl 8
        while (s ushr 16 != 0) s = (s and 0xFFFF) + (s ushr 16)
        return s == 0xFFFF
    }

    private fun pseudo(r: ByteArray, proto: Int): Int {
        var s = 0
        for (i in 12 until 20 step 2) s += ((r[i].toInt() and 0xFF) shl 8) or (r[i + 1].toInt() and 0xFF)
        return s + proto + (r.size - 20)
    }

    @Test fun dnsQueryGetsValidNxdomain() {
        val name = byteArrayOf(7) + "example".toByteArray() + byteArrayOf(3) + "com".toByteArray() + byteArrayOf(0)
        val header = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 1)
        val q = ipv4(Packets.UDP, 5000, 53, header + name + byteArrayOf(0, 1, 0, 1) + ByteArray(11))
        val r = Packets.reject(q, q.size, Packets.parse(q, q.size)!!)!!
        assertTrue("ip checksum", checksumOk(r, 0, 20, 0))
        assertTrue("udp checksum", checksumOk(r, 20, r.size, pseudo(r, Packets.UDP)))
        val dns = 28
        assertEquals(0x12, r[dns].toInt()); assertEquals(0x34, r[dns + 1].toInt())
        assertEquals(0x83, r[dns + 3].toInt() and 0xFF) // NXDOMAIN
        assertEquals(0, r[dns + 11].toInt()) // extra record dropped
        assertEquals(5000, ((r[22].toInt() and 0xFF) shl 8) or (r[23].toInt() and 0xFF)) // back to the app's port
    }

    @Test fun tcpSynGetsValidReset() {
        val syn = ipv4(Packets.TCP, 40000, 443).also { it[24] = 0; it[25] = 0; it[26] = 0x01; it[27] = 0x00 } // seq = 256
        val r = Packets.reject(syn, syn.size, Packets.parse(syn, syn.size)!!)!!
        assertTrue(checksumOk(r, 0, 20, 0))
        assertTrue(checksumOk(r, 20, r.size, pseudo(r, Packets.TCP)))
        assertEquals(0x14, r[33].toInt()) // RST+ACK
        assertEquals(257, ((r[30].toInt() and 0xFF) shl 8) or (r[31].toInt() and 0xFF)) // ack = seq + 1
    }
}
