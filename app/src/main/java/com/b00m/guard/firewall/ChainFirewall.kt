package com.b00m.guard.firewall

import android.content.Context
import android.util.Log
import com.b00m.guard.B00mApp
import com.b00m.guard.shizuku.Shell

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
    private var synced = false

    private val written: Set<String> get() = sp.getStringSet(KEY_DENIED, emptySet()).orEmpty()

    /** True once the kernel denies exactly [deny]. */
    suspend fun apply(deny: Set<String>): Boolean {
        // Android refuses the deny bit for core system uids (below 10000), as root mode's lockdown leaves them alone too.
        val want = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            deny.filterTo(HashSet()) { it != app.packageName && uidOf(it).let { u -> u == null || u >= android.os.Process.FIRST_APPLICATION_UID } }
        }
        // First write of this process: also read what the kernel really denies, so blocks left by a
        // run that was killed halfway (or by an older build) are lifted instead of lingering.
        val before = written + (if (synced) emptySet() else deniedInKernel())
        val off = if (synced) want - before else want
        val on = before - want
        if (synced && off.isEmpty() && on.isEmpty()) return true
        // Record before writing: if the process dies mid-script, the next start still knows what to undo.
        sp.edit().putStringSet(KEY_DENIED, before + off).commit()
        val r = app.shell.run(Chain.script(off, on))
        // A package uninstalled since can't be set; it is simply dropped from the set.
        val failed = Chain.failed(r.out)
        val gone = failed.filterTo(HashSet()) { it != Chain.CHAIN && !installed(it) }
        val ok = r.ok && (failed - gone).isEmpty()
        if (ok) {
            sp.edit().putStringSet(KEY_DENIED, want - gone).apply()
            synced = true
            Log.i(TAG, "Chain rules applied: ${want.size} apps denied (+${off.size} -${on.size})")
        } else {
            // Some may be denied already: remember them so a later write or clear lets them back on.
            sp.edit().putStringSet(KEY_DENIED, before + off - gone).apply()
            Log.w(TAG, "Chain rules failed: ${r.out.take(300).replace('\n', ' ')}")
        }
        return ok
    }

    /** Lets every app we denied back on. */
    suspend fun clear(): Boolean {
        val before = written + deniedInKernel()
        if (before.isEmpty()) return true
        val r = app.shell.run(Chain.script(emptySet(), before))
        val ok = r.ok && Chain.failed(r.out).all { !installed(it) }
        if (ok) {
            sp.edit().remove(KEY_DENIED).apply()
            synced = false
            Log.i(TAG, "Chain rules cleared")
        }
        return ok
    }

    val hasRules get() = written.isNotEmpty()

    /** Packages (user 0) currently in Android's OEM_DENY_3 list, read from the traffic controller dump. */
    private suspend fun deniedInKernel(): Set<String> {
        val r = app.shell.run("dumpsys connectivity trafficcontroller")
        if (!r.ok || "sUidOwnerMap" !in r.out) return emptySet()
        val pm = app.packageManager
        return Chain.deniedAppIds(r.out).flatMapTo(HashSet()) { id -> pm.getPackagesForUid(id)?.toList().orEmpty() }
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
