package com.b00m.guard.firewall

import android.system.Os
import android.util.Log
import com.b00m.guard.B00mApp
import java.io.File
import java.net.InetAddress

/**
 * Activity log for the root firewall. Rejected packets are copied by the kernel (NFLOG) to a tiny
 * native helper running as root, which writes "<uid> <hex>" lines into a named pipe that this class
 * reads. The helper is started through the existing root session, so there is no extra root prompt,
 * and it exits by itself when this process (the pipe's reader) dies.
 *
 * Cost: one thread blocked in read() while idle; per blocked packet, a hex decode and a parse.
 */
class RootLog(private val app: B00mApp) {
    @Volatile private var thread: Thread? = null
    private val pipe by lazy { File(app.filesDir, "rootlog.pipe") }
    private val exe get() = File(app.applicationInfo.nativeLibraryDir, "libb00mlog.so")

    /** Recent flows (uid + protocol + source port) so retransmits are logged once. */
    private val seen = object : LinkedHashMap<Long, Unit>(64, .75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Unit>?) = size > 256
    }
    private val names = HashMap<Int, String>()

    suspend fun start() {
        if (thread?.isAlive == true) return
        if (!exe.exists()) { Log.w(TAG, "log helper missing at $exe"); return }
        if (!pipe.exists()) runCatching { Os.mkfifo(pipe.absolutePath, 0x180 /* 0600 */) }
            .onFailure { Log.w(TAG, "mkfifo failed", it); return }
        // Reader first: opening a FIFO blocks until both ends are open, in either order.
        thread = Thread(::read, "b00m-rootlog").apply { isDaemon = true; start() }
        val r = app.shell.run(
            "pkill -f libb00mlog.so 2>/dev/null; (setsid '${exe.absolutePath}' ${Iptables.LOG_GROUP} > '${pipe.absolutePath}' 2>/dev/null &) ; true",
            rootOnly = true,
        )
        if (!r.ok) Log.w(TAG, "log helper start failed: ${r.out.take(200)}")
    }

    suspend fun stop() {
        if (thread == null) return
        app.shell.run("pkill -f libb00mlog.so 2>/dev/null; true", rootOnly = true)
        thread = null
    }

    private fun read() {
        try {
            pipe.inputStream().bufferedReader().useLines { lines ->
                for (line in lines) handle(line)
            }
        } catch (e: Exception) {
            Log.w(TAG, "log reader stopped", e)
        }
        if (thread === Thread.currentThread()) thread = null
    }

    private fun handle(line: String) {
        val space = line.indexOf(' ')
        if (space <= 0) return // "ready" and noise.
        val uid = line.substring(0, space).toIntOrNull() ?: return
        val hex = line.length - space - 1
        if (hex < 40) return
        val bytes = ByteArray(hex / 2)
        for (i in bytes.indices) {
            val hi = Character.digit(line[space + 1 + 2 * i], 16)
            val lo = Character.digit(line[space + 2 + 2 * i], 16)
            if (hi < 0 || lo < 0) return
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        val p = Packets.parse(bytes, bytes.size) ?: return
        if (!p.opensFlow && p.dnsName == null) return
        val key = (uid.toLong() shl 32) or (p.proto.toLong() shl 16) or p.srcPort.toLong()
        if (p.dnsName == null && seen.put(key, Unit) != null) return
        val pkg = names.getOrPut(uid) { app.packageManager.getPackagesForUid(uid)?.firstOrNull() ?: "uid:$uid" }
        val proto = when {
            p.dnsName != null -> "DNS"
            p.proto == Packets.TCP -> "TCP"
            else -> "UDP"
        }
        val host = p.dnsName ?: runCatching { InetAddress.getByAddress(p.dst).hostAddress }.getOrNull() ?: return
        BlockLog.add(pkg, proto, host, p.dstPort)
    }

    companion object { private const val TAG = "B00mFirewall" }
}
