package app.burrow.android.firewall

import android.content.Context
import android.util.Log
import app.burrow.android.B00mApp
import app.burrow.android.shizuku.Shell

/**
 * Kernel firewall without root: Android's own per-app deny list (FIREWALL_CHAIN_OEM_DENY_3), set
 * through `cmd connectivity`, which the shell user (and so Shizuku) may call. Like the root engine
 * it needs no VPN, so Tailscale keeps running. A deny cuts the app off every network, so the caller
 * passes the apps blocked on the network the phone is on now and re-applies when it changes.
 *
 * The deny bits live in the kernel until reboot. The set we wrote is saved, so after a process
 * restart only the difference is sent, and the first write of each process re-sends all of it.
 */
class ChainFirewall(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_root", Context.MODE_PRIVATE)

    private val written: Set<String> get() = sp.getStringSet(KEY_DENIED, emptySet()).orEmpty()

    /** What one write did: apps blocked now, and how many it lifted or added to match the rules. */
    data class Outcome(val ok: Boolean, val blocked: Int, val lifted: Int, val added: Int)

    /**
     * Makes Android's deny list equal [deny], judged by what the kernel really holds, not by what we
     * think we wrote: read the list, write only the difference, read it again to confirm. Leftovers
     * from a killed run, an older build or anything else are lifted on the next write.
     */
    suspend fun apply(deny: Set<String>): Outcome {
        val pm = app.packageManager
        // Android refuses the deny bit for core system uids (below 10000); root mode's lockdown leaves them alone too.
        val want = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            deny.filterTo(HashSet()) { it != app.packageName && (uidOf(it) ?: 0) >= android.os.Process.FIRST_APPLICATION_UID }
        }
        val wantIds = want.mapNotNullTo(HashSet()) { uidOf(it)?.rem(100_000) }
        val kernel = deniedIdsInKernel()
        val idsToLift = if (kernel != null) kernel - wantIds else emptySet()
        val off = if (kernel != null) want.filterTo(HashSet()) { (uidOf(it)?.rem(100_000)) !in kernel } else want
        // Without a readable kernel list, fall back to lifting what we recorded.
        val on = (idsToLift.flatMapTo(HashSet()) { pm.getPackagesForUid(it)?.toList().orEmpty() } +
            (if (kernel == null) written - want else emptySet()))
        if (off.isEmpty() && on.isEmpty()) {
            sp.edit().putStringSet(KEY_DENIED, want).apply()
            return Outcome(true, want.size, 0, 0)
        }
        // Record before writing: if the process dies mid-script, the next run still knows what to undo.
        sp.edit().putStringSet(KEY_DENIED, written + off).commit()
        val r = app.shell.run(Chain.script(off, on))
        val after = deniedIdsInKernel()
        val ok = if (after != null) {
            // Confirmed by the kernel itself; apps uninstalled meanwhile don't count.
            after == wantIds.filterTo(HashSet()) { id -> pm.getPackagesForUid(id) != null }
        } else r.ok && Chain.failed(r.out).all { it != Chain.CHAIN && !installed(it) }
        if (ok) {
            sp.edit().putStringSet(KEY_DENIED, want).apply()
            Log.i(TAG, "Chain rules applied: ${want.size} apps denied (+${off.size} -${on.size})")
        } else {
            Log.w(TAG, "Chain rules don't match yet: want ${wantIds.size}, kernel ${after?.size} · ${r.out.take(200).replace('\n', ' ')}")
        }
        return Outcome(ok, after?.size ?: want.size, on.size, off.size)
    }

    /** Lets every app back on, ours or left over. */
    suspend fun clear(): Boolean = apply(emptySet()).ok

    val hasRules get() = written.isNotEmpty()

    /** App ids in Android's OEM_DENY_3 list, or null if the list can't be read. */
    private suspend fun deniedIdsInKernel(): Set<Int>? {
        val r = app.shell.run("dumpsys connectivity trafficcontroller")
        if (!r.ok || "sUidOwnerMap" !in r.out) return null
        return Chain.deniedAppIds(r.out)
    }

    private fun uidOf(pkg: String) = runCatching { app.packageManager.getPackageUid(pkg, 0) }.getOrNull()
    private fun installed(pkg: String) = uidOf(pkg) != null

    private companion object {
        const val TAG = "B00mFirewall"
        const val KEY_DENIED = "chain_denied"
    }
}

/** Builds the shell script. Pure, so it is unit tested. */
object Chain {
    const val FAIL = "B00M_FAIL:"
    const val CHAIN = "chain"
    private val PKG = Regex("[A-Za-z0-9_.]{1,255}")

    fun script(deny: Set<String>, allow: Set<String>): String = buildString {
        if (deny.isNotEmpty()) appendLine("cmd connectivity set-chain3-enabled true || echo $FAIL$CHAIN")
        fun line(pkg: String, enabled: Boolean) {
            if (!PKG.matches(pkg)) return
            val q = Shell.q(pkg)
            // Allowing an app that has no deny entry (never blocked, or another user's copy) errors out, so a
            // failure only counts if the app really is still denied afterwards.
            val check = if (enabled) " || cmd connectivity get-package-networking-enabled $q 2>/dev/null | grep -q ':allow'" else ""
            appendLine("{ cmd connectivity set-package-networking-enabled $enabled $q >/dev/null 2>&1$check; } || echo $FAIL$pkg")
        }
        deny.sorted().forEach { line(it, false) }
        allow.sorted().forEach { line(it, true) }
        appendLine("true")
    }

    private val OWNER_LINE = Regex("""^\s*(\d+)\s+.*\bOEM_DENY_3_MATCH\b""")

    /** App ids (uid without the user part) marked OEM_DENY_3 in `dumpsys connectivity trafficcontroller`. */
    fun deniedAppIds(dump: String): Set<Int> = dump.lineSequence()
        .mapNotNull { OWNER_LINE.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        .mapTo(HashSet()) { it % 100_000 }
        .filterTo(HashSet()) { it >= android.os.Process.FIRST_APPLICATION_UID }

    /** What failed, from the script output: package names, or [CHAIN] if the deny list couldn't be turned on. */
    fun failed(out: String): Set<String> = out.lineSequence()
        .filter { it.startsWith(FAIL) }.mapTo(HashSet()) { it.removePrefix(FAIL).trim() }
}
