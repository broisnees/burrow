package app.burrow.android.firewall

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Drains one tunnel and logs the first packet of each blocked flow. Sleeps in poll() on the tunnel and
 * a wake pipe, so it costs nothing while idle and stops at once when the tunnel is replaced.
 */
class PacketReader(
    private val tun: ParcelFileDescriptor,
    private val cm: ConnectivityManager,
    private val pm: PackageManager,
) {
    private val wake: Array<FileDescriptor> = Os.pipe()
    @Volatile private var running = true
    private val thread = Thread(::loop, "b00m-tun").apply { isDaemon = true }

    /** Recent flows (by protocol + source port) so retransmits are looked up and logged once. */
    private val seen = object : LinkedHashMap<Int, Unit>(64, .75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Unit>?) = size > 256
    }
    private val uidNames = HashMap<Int, String>()

    fun start() = thread.start()

    fun stop() {
        running = false
        runCatching { Os.write(wake[1], byteArrayOf(1), 0, 1) }
        runCatching { thread.join(200) }
        runCatching { Os.close(wake[0]) }
        runCatching { Os.close(wake[1]) }
    }

    private fun loop() {
        val fd = tun.fileDescriptor
        runCatching { Os.fcntlInt(fd, OsConstants.F_SETFL, OsConstants.O_NONBLOCK) }
        val polls = arrayOf(
            StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() },
            StructPollfd().apply { this.fd = wake[0]; events = OsConstants.POLLIN.toShort() },
        )
        val buf = ByteArray(32 * 1024)
        while (running) {
            try {
                Os.poll(polls, -1)
                if (!running || polls[1].revents.toInt() != 0) return
                while (running) {
                    val n = Os.read(fd, buf, 0, buf.size)
                    if (n <= 0) break
                    handle(buf, n)
                }
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue
                return // Tunnel closed.
            } catch (_: Exception) {
                return
            }
        }
    }

    private fun handle(buf: ByteArray, n: Int) {
        val p = Packets.parse(buf, n) ?: return
        // Instant fail first, so the app hears "no" before we spend time on logging.
        Packets.reject(buf, n, p)?.let { reply -> runCatching { Os.write(tun.fileDescriptor, reply, 0, reply.size) } }
        if (!p.opensFlow) return
        val key = (p.proto shl 16) or p.srcPort
        if (p.dnsName == null && seen.put(key, Unit) != null) return
        val pkg = owner(p) ?: return
        val proto = when {
            p.dnsName != null -> "DNS"
            p.proto == Packets.TCP -> "TCP"
            else -> "UDP"
        }
        val host = p.dnsName ?: runCatching { InetAddress.getByAddress(p.dst).hostAddress }.getOrNull() ?: return
        BlockLog.add(pkg, proto, host, p.dstPort)
    }

    private fun owner(p: PacketInfo): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        val uid = runCatching {
            cm.getConnectionOwnerUid(
                p.proto,
                InetSocketAddress(InetAddress.getByAddress(p.src), p.srcPort),
                InetSocketAddress(InetAddress.getByAddress(p.dst), p.dstPort),
            )
        }.getOrDefault(-1)
        if (uid < 0) return null
        return uidNames.getOrPut(uid) { pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid:$uid" }
    }
}
