package app.burrow.android.firewall

import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.util.Log
import app.burrow.android.B00mApp
import java.io.File
import java.net.InetAddress

/** Keep a dedicated stream open only while the root firewall is active. */
class RootLog(private val app: B00mApp) {
    private val connected = MutableStateFlow(false)
    val ready = connected.asStateFlow()
    private var reader: Job? = null
    @Volatile private var process: Process? = null
    private val exe get() = File(app.applicationInfo.nativeLibraryDir, "libb00mlog.so")

    fun start() {
        if (reader?.isActive == true) return
        reader = app.scope.launch(Dispatchers.IO) {
            var retry = 1000L
            while (isActive) {
                try {
                    // A pipe owned by this process gives us EOF if the helper exits.
                    val child = ProcessBuilder("su", "-c", "exec '${exe.absolutePath}' ${Iptables.LOG_GROUP}")
                        .redirectErrorStream(true).start()
                    process = child
                    ensureActive()
                    val seen = RecentAttempts()
                    val names = HashMap<Int, String>()
                    child.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            ensureActive()
                            if (line == "ready") {
                                connected.value = true
                                Log.i(TAG, "Root activity listener ready")
                            } else if (connected.value) {
                                handle(line, seen, names)
                            } else {
                                Log.w(TAG, "Activity startup: ${line.take(120)}")
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Activity reader failed", e)
                } finally {
                    process?.destroy()
                    process = null
                    connected.value = false
                }
                ensureActive()
                Log.w(TAG, "Activity reader stopped, retrying in ${retry}ms")
                delay(retry)
                retry = (retry * 2).coerceAtMost(30000L)
            }
        }
    }

    suspend fun stop() {
        val job = reader ?: return
        job.cancel()
        process?.destroy()
        job.join()
        reader = null
    }

    private fun handle(line: String, seen: RecentAttempts, names: MutableMap<Int, String>) {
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
        if (p.dnsName == null && seen.duplicate(uid, p, SystemClock.elapsedRealtime())) return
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

/** Ignore immediate retransmissions, but allow a reused socket to be counted again. */
internal class RecentAttempts {
    private data class Flow(val uid: Int, val protocol: Int, val source: Int, val host: String, val port: Int)
    private val seen = object : LinkedHashMap<Flow, Long>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Flow, Long>?) = size > 256
    }
    fun duplicate(uid: Int, packet: PacketInfo, now: Long): Boolean {
        val key = Flow(uid, packet.proto, packet.srcPort, packet.dst.toString(Charsets.ISO_8859_1), packet.dstPort)
        val previous = seen[key]
        if (previous != null && now - previous < 3000L) return true
        seen[key] = now
        return false
    }
}
