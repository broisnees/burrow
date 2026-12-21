package app.burrow.android.firewall

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One blocked connection attempt: the first packet of a TCP connection, a UDP flow or a DNS lookup. */
@Immutable
data class BlockEvent(
    val id: Long,
    val time: Long,
    val pkg: String,
    val proto: String,
    /** DNS name for lookups, otherwise the destination address. */
    val host: String,
    val port: Int,
)

/** One destination an app kept trying, with how often and when last. */
@Immutable
data class BlockDest(val proto: String, val host: String, val port: Int, val count: Int, val last: Long)

/** Everything blocked for one app since the log started, busiest destinations first. */
@Immutable
data class AppBlocks(val pkg: String, val count: Int, val last: Long, val dests: List<BlockDest>)

@Immutable
data class BlockStats(
    val events: List<BlockEvent> = emptyList(),
    val perApp: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    /** Grouped view, busiest app first. Counts cover everything, not only the last [CAP] events. */
    val apps: List<AppBlocks> = emptyList(),
)

/**
 * In-memory log of what the firewall blocked. Written from the packet thread, published to the UI at
 * most every 250 ms so a chatty app can't flood recomposition. Bounded: [CAP] events, never grows.
 */
object BlockLog {
    private const val CAP = 300
    private val lock = Any()
    private val ring = ArrayDeque<BlockEvent>(CAP)
    private val counts = HashMap<String, Int>()
    private val lastSeen = HashMap<String, Long>()
    private const val DESTS_PER_APP = 40

    private class Dest(val proto: String, val host: String, val port: Int) { var count = 0; var last = 0L }

    /** Per app: destinations in access order, so the one not hit for longest is dropped past the cap. */
    private val dests = HashMap<String, LinkedHashMap<String, Dest>>()
    private var total = 0
    private var nextId = 0L
    private var publishPending = false
    private val main = Handler(Looper.getMainLooper())

    private val _stats = MutableStateFlow(BlockStats())
    val stats: StateFlow<BlockStats> = _stats.asStateFlow()

    private val publish = Runnable {
        val snapshot = synchronized(lock) {
            publishPending = false
            val apps = counts.entries.map { (pkg, n) ->
                AppBlocks(pkg, n, lastSeen[pkg] ?: 0L,
                    dests[pkg].orEmpty().values.map { BlockDest(it.proto, it.host, it.port, it.count, it.last) }
                        .sortedWith(compareByDescending<BlockDest> { it.count }.thenByDescending { it.last }))
            }.sortedWith(compareByDescending<AppBlocks> { it.count }.thenByDescending { it.last })
            BlockStats(ring.toList().asReversed(), HashMap(counts), total, apps)
        }
        _stats.value = snapshot
    }

    fun add(pkg: String, proto: String, host: String, port: Int) {
        val schedule = synchronized(lock) {
            if (ring.size == CAP) ring.removeFirst()
            val now = System.currentTimeMillis()
            ring.addLast(BlockEvent(nextId++, now, pkg, proto, host, port))
            counts[pkg] = (counts[pkg] ?: 0) + 1
            lastSeen[pkg] = now
            val byDest = dests.getOrPut(pkg) {
                object : LinkedHashMap<String, Dest>(16, .75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Dest>?) = size > DESTS_PER_APP
                }
            }
            byDest.getOrPut("$proto $host $port") { Dest(proto, host, port) }.apply { count++; last = now }
            total++
            !publishPending.also { publishPending = true }
        }
        if (schedule) main.postDelayed(publish, 250)
    }

    fun clear() {
        synchronized(lock) { ring.clear(); counts.clear(); lastSeen.clear(); dests.clear(); total = 0 }
        main.removeCallbacks(publish)
        main.post(publish)
    }
}

/** Parsed header of a packet read from the tunnel. Only what the log needs. */
data class PacketInfo(
    val version: Int,
    /** Offset of the TCP/UDP header. */
    val l4: Int,
    val proto: Int,
    val src: ByteArray,
    val dst: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    /** True for a TCP SYN or any UDP datagram: the start of a flow worth logging. */
    val opensFlow: Boolean,
    val dnsName: String?,
)

object Packets {
    const val TCP = 6
    const val UDP = 17

    /** Parses an IPv4 or IPv6 packet. Returns null for anything that is not TCP or UDP. */
    fun parse(b: ByteArray, len: Int): PacketInfo? {
        if (len < 20) return null
        val version = (b[0].toInt() ushr 4) and 0xF
        val proto: Int
        val l4: Int
        val src: ByteArray
        val dst: ByteArray
        when (version) {
            4 -> {
                l4 = (b[0].toInt() and 0xF) * 4
                proto = b[9].toInt() and 0xFF
                src = b.copyOfRange(12, 16); dst = b.copyOfRange(16, 20)
            }
            6 -> {
                if (len < 40) return null
                l4 = 40 // Extension headers are rare on app traffic; anything else is skipped below.
                proto = b[6].toInt() and 0xFF
                src = b.copyOfRange(8, 24); dst = b.copyOfRange(24, 40)
            }
            else -> return null
        }
        if (proto != TCP && proto != UDP) return null
        if (len < l4 + 8) return null
        val sport = u16(b, l4)
        val dport = u16(b, l4 + 2)
        val opens = if (proto == TCP) {
            len >= l4 + 14 && (b[l4 + 13].toInt() and 0x12) == 0x02 // SYN without ACK
        } else true
        val dns = if (proto == UDP && dport == 53) dnsName(b, l4 + 8 + 12, len) else null
        return PacketInfo(version, l4, proto, src, dst, sport, dport, opens, dns)
    }

    /**
     * Instant fail: an answer that makes a blocked app give up at once instead of waiting for a
     * timeout. DNS queries get NXDOMAIN, TCP SYNs get a reset. Returns null for anything else.
     */
    fun reject(b: ByteArray, len: Int, p: PacketInfo): ByteArray? = when {
        p.proto == UDP && p.dstPort == 53 -> nxdomain(b, len, p)
        p.proto == TCP && p.opensFlow -> reset(b, p)
        else -> null
    }

    private fun nxdomain(b: ByteArray, len: Int, p: PacketInfo): ByteArray? {
        val dns = p.l4 + 8
        if (len < dns + 12) return null
        // Header + first question only: walk the name, then QTYPE and QCLASS.
        var i = dns + 12
        while (i < len && b[i].toInt() != 0) i += (b[i].toInt() and 0xFF) + 1
        val end = i + 5
        if (end > len) return null
        val msg = b.copyOfRange(dns, end)
        msg[2] = ((msg[2].toInt() and 0x79) or 0x80).toByte() // QR=1, keep opcode and RD
        msg[3] = 0x83.toByte() // RA=1, RCODE=3 NXDOMAIN
        msg[4] = 0; msg[5] = 1 // QDCOUNT=1
        for (k in 6..11) msg[k] = 0 // No answers, authority or extra records
        val udp = ByteArray(8 + msg.size)
        put16(udp, 0, p.dstPort); put16(udp, 2, p.srcPort); put16(udp, 4, udp.size)
        msg.copyInto(udp, 8)
        return ip(p.version, p.dst, p.src, UDP, udp, 6)
    }

    private fun reset(b: ByteArray, p: PacketInfo): ByteArray {
        val seq = ((b[p.l4 + 4].toLong() and 0xFF) shl 24) or ((b[p.l4 + 5].toLong() and 0xFF) shl 16) or
            ((b[p.l4 + 6].toLong() and 0xFF) shl 8) or (b[p.l4 + 7].toLong() and 0xFF)
        val ack = (seq + 1) and 0xFFFFFFFFL
        val tcp = ByteArray(20)
        put16(tcp, 0, p.dstPort); put16(tcp, 2, p.srcPort)
        tcp[8] = (ack shr 24).toByte(); tcp[9] = (ack shr 16).toByte(); tcp[10] = (ack shr 8).toByte(); tcp[11] = ack.toByte()
        tcp[12] = 0x50 // 5 words, no options
        tcp[13] = 0x14 // RST + ACK
        return ip(p.version, p.dst, p.src, TCP, tcp, 16)
    }

    /** Wraps a TCP/UDP segment in an IPv4/IPv6 header and fills in every checksum. */
    private fun ip(version: Int, src: ByteArray, dst: ByteArray, proto: Int, l4: ByteArray, csumAt: Int): ByteArray {
        var sum = sum(src) + sum(dst) + proto + l4.size
        if (version == 6) sum += 0 // Upper-layer length fits in 16 bits for these tiny packets.
        sum += sum(l4)
        val c = fold(sum).let { if (it == 0 && proto == UDP) 0xFFFF else it }
        put16(l4, csumAt, c)
        return if (version == 4) {
            val h = ByteArray(20)
            h[0] = 0x45; put16(h, 2, 20 + l4.size); h[6] = 0x40; h[8] = 64; h[9] = proto.toByte()
            src.copyInto(h, 12); dst.copyInto(h, 16)
            put16(h, 10, fold(sum(h)))
            h + l4
        } else {
            val h = ByteArray(40)
            h[0] = 0x60; put16(h, 4, l4.size); h[6] = proto.toByte(); h[7] = 64
            src.copyInto(h, 8); dst.copyInto(h, 24)
            h + l4
        }
    }

    private fun sum(b: ByteArray): Int {
        var s = 0
        var i = 0
        while (i + 1 < b.size) { s += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF); i += 2 }
        if (i < b.size) s += (b[i].toInt() and 0xFF) shl 8
        return s
    }

    private fun fold(s0: Int): Int {
        var s = s0
        while (s ushr 16 != 0) s = (s and 0xFFFF) + (s ushr 16)
        return s.inv() and 0xFFFF
    }

    private fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte() }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    /** Reads the first question name of a DNS query, e.g. "api.example.com". */
    fun dnsName(b: ByteArray, start: Int, len: Int): String? {
        var i = start
        val sb = StringBuilder()
        while (i < len) {
            val n = b[i].toInt() and 0xFF
            if (n == 0) return sb.toString().ifEmpty { null }
            if (n > 63 || i + 1 + n > len) return null // Compression pointers never appear in a query's first name.
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 1..n) sb.append((b[i + k].toInt() and 0xFF).toChar())
            i += n + 1
        }
        return null
    }
}
