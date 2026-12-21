package app.burrow.android.data

import android.content.Context
import android.util.Log
import app.burrow.android.B00mApp
import app.burrow.android.shizuku.RootState
import app.burrow.android.shizuku.Shell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What Focus does to the chosen apps besides cutting their internet. */
enum class FocusStyle { Internet, Pause, Hide }

/**
 * Focus lock: while Focus runs, the chosen apps are also paused (grey icon, won't open) or hidden
 * (gone from the home screen and app drawer). What was changed is saved, so the apps come back when
 * Focus ends, even if Burrow was killed in between: the pause-expiry alarm restarts the process and
 * the restore runs again on every start until it succeeds.
 */
class FocusLock(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_focus", Context.MODE_PRIVATE)
    private val lock = Mutex()

    private val _style = MutableStateFlow(
        runCatching { FocusStyle.valueOf(sp.getString(KEY_STYLE, null) ?: "") }.getOrDefault(FocusStyle.Internet)
    )
    val style: StateFlow<FocusStyle> = _style.asStateFlow()

    fun setStyle(s: FocusStyle) {
        _style.value = s
        sp.edit().putString(KEY_STYLE, s.name).apply()
    }

    private var started = false

    fun start() {
        if (started) return
        started = true
        app.scope.launch {
            combine(app.prefs.rules, _style, app.shell.root, app.shell.state) { r, s, _, _ ->
                val focusing = r.focusApps.isNotEmpty() && r.focusApps.all { it in r.pauses }
                // "Never block" apps are left alone by Focus too.
                if (focusing && s != FocusStyle.Internet) (r.focusApps - r.lockdownAllow) to s else emptySet<String>() to s
            }.distinctUntilChanged().collect { (want, s) -> reconcile(want, s) }
        }
    }

    /** How the lock was applied. Hide with root uses pm hide; with Shizuku, pm disable-user does the same job. */
    private enum class Method { Suspend, Hide, Disable }

    private fun methodFor(style: FocusStyle) = when (style) {
        FocusStyle.Hide -> if (app.shell.root.value == RootState.Granted) Method.Hide else Method.Disable
        else -> Method.Suspend
    }

    /** Deep reset: bring back every app Focus paused, hid or disabled. */
    suspend fun releaseAll() = reconcile(emptySet(), _style.value)

    private suspend fun reconcile(want: Set<String>, style: FocusStyle) = lock.withLock {
        val applied = readApplied()
        if (applied.isEmpty() && want.isEmpty()) return@withLock
        app.shell.autoConnectRoot()
        val base = methodFor(style)
        // Hiding or disabling an app makes Android delete its widgets for good, and unhiding can't bring them
        // back. Apps with a widget placed anywhere get paused instead: the widget greys out and returns intact.
        // If the widget list can't be read, pause everything rather than risk it.
        val widgets = if (base == Method.Suspend || want.isEmpty()) emptySet() else placedWidgetPackages()
        fun target(pkg: String) = if (widgets == null || pkg in widgets) Method.Suspend else base

        val undo = applied.filter { (pkg, m) -> pkg !in want || m != target(pkg) }
        for ((m, pkgs) in undo.entries.groupBy({ it.value }, { it.key })) {
            if (!app.shell.run(command(pkgs.toSet(), m, on = false), rootOnly = m == Method.Hide).ok) {
                Log.w(TAG, "Restore failed, will retry on next start: $pkgs")
                return@withLock
            }
        }
        if (undo.isNotEmpty()) Log.i(TAG, "Focus: restored ${undo.size} apps")
        val kept = applied - undo.keys
        writeApplied(kept)

        val add = (want - kept.keys).groupBy(::target)
        var now = kept
        for ((m, pkgs) in add) {
            val r = app.shell.run(command(pkgs.toSet(), m, on = true))
            if (r.ok) {
                now = now + pkgs.associateWith { m }
                Log.i(TAG, "Focus: ${m.name.lowercase()} ${pkgs.size} apps")
            } else Log.w(TAG, "Focus lock failed: ${r.out.take(200)}")
        }
        writeApplied(now)
    }

    /** Packages with a widget placed on any host (home screen, lock screen). Null if the list can't be read. */
    private suspend fun placedWidgetPackages(): Set<String>? {
        val r = app.shell.run("dumpsys appwidget")
        if (!r.ok) return null
        val lines = r.out.lines()
        val from = lines.indexOfFirst { it.trim() == "Widgets:" }
        if (from < 0) return null // Unknown format: treat as unreadable.
        val to = lines.drop(from + 1).indexOfFirst { it.trim() == "Hosts:" }.let { if (it < 0) lines.size else from + 1 + it }
        val provider = Regex("""provider=.*?ComponentInfo\{([^/}]+)/""")
        return lines.subList(from + 1, to).mapNotNullTo(HashSet()) { provider.find(it)?.groupValues?.get(1) }
    }

    /** Which apps Focus changed and how. Older builds saved one method for the whole set. */
    private fun readApplied(): Map<String, Method> {
        sp.getStringSet(KEY_APPLIED_V2, null)?.let { set ->
            return set.mapNotNull { e ->
                val (m, pkg) = e.split('|', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                runCatching { pkg to Method.valueOf(m) }.getOrNull()
            }.toMap()
        }
        val old = sp.getStringSet(KEY_APPLIED, emptySet()).orEmpty()
        // "Pause" meant suspend, "Hide" meant pm hide.
        val how = when (val v = sp.getString(KEY_APPLIED_HOW, null)) {
            "Hide" -> Method.Hide
            null, "Pause" -> Method.Suspend
            else -> runCatching { Method.valueOf(v) }.getOrDefault(Method.Suspend)
        }
        return old.associateWith { how }
    }

    private fun writeApplied(m: Map<String, Method>) {
        sp.edit().remove(KEY_APPLIED).remove(KEY_APPLIED_HOW)
            .putStringSet(KEY_APPLIED_V2, m.map { (pkg, how) -> "${how.name}|$pkg" }.toSet()).apply()
    }

    private fun command(pkgs: Set<String>, method: Method, on: Boolean): String {
        val user = android.os.Process.myUid() / 100000
        val mine = app.packageName
        val list = pkgs.filter { it != mine }.sorted()
        // && so a failed restore is reported and retried, never silently dropped.
        return when (method) {
            Method.Hide -> list.joinToString(" && ") { "pm ${if (on) "hide" else "unhide"} --user $user ${Shell.q(it)} >/dev/null" }
            Method.Disable -> list.joinToString(" && ") {
                "pm ${if (on) "disable-user" else "enable"} --user $user ${Shell.q(it)} >/dev/null"
            }
            Method.Suspend -> "cmd package ${if (on) "suspend" else "unsuspend"} --user $user ${list.joinToString(" ") { Shell.q(it) }}"
        }
    }

    private companion object {
        const val TAG = "B00mFocus"
        const val KEY_STYLE = "style"
        const val KEY_APPLIED = "applied"
        const val KEY_APPLIED_HOW = "applied_how"
        const val KEY_APPLIED_V2 = "applied_by_app"
    }
}
