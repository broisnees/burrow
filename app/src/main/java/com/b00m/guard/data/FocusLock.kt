package com.b00m.guard.data

import android.content.Context
import android.util.Log
import com.b00m.guard.B00mApp
import com.b00m.guard.shizuku.RootState
import com.b00m.guard.shizuku.Shell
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
            combine(app.prefs.rules, _style, app.shell.root) { r, s, _ ->
                val focusing = r.focusApps.isNotEmpty() && r.focusApps.all { it in r.pauses }
                if (focusing && s != FocusStyle.Internet) r.focusApps to s else emptySet<String>() to s
            }.distinctUntilChanged().collect { (want, s) -> reconcile(want, s) }
        }
    }

    private suspend fun reconcile(want: Set<String>, style: FocusStyle) = lock.withLock {
        val applied = sp.getStringSet(KEY_APPLIED, emptySet()).orEmpty()
        val how = runCatching { FocusStyle.valueOf(sp.getString(KEY_APPLIED_HOW, null) ?: "") }.getOrDefault(FocusStyle.Pause)
        if (applied.isEmpty() && want.isEmpty()) return@withLock
        if (want.isEmpty() || how != style) {
            if (applied.isNotEmpty()) {
                app.shell.autoConnectRoot()
                if (!app.shell.run(command(applied, how, on = false), rootOnly = how == FocusStyle.Hide).ok) {
                    Log.w(TAG, "Restore failed, will retry on next start: $applied")
                    return@withLock
                }
                Log.i(TAG, "Focus over: restored ${applied.size} apps")
            }
            sp.edit().remove(KEY_APPLIED).remove(KEY_APPLIED_HOW).apply()
            if (want.isEmpty()) return@withLock
        }
        val add = want - (if (how == style) applied else emptySet())
        if (add.isEmpty()) return@withLock
        app.shell.autoConnectRoot()
        // Hiding needs root; with Shizuku only, fall back to pausing so Focus still locks the apps.
        val real = if (style == FocusStyle.Hide && app.shell.root.value != RootState.Granted) FocusStyle.Pause else style
        val r = app.shell.run(command(add, real, on = true))
        val done = if (real == style) applied + add else add
        if (r.ok) {
            sp.edit().putStringSet(KEY_APPLIED, done).putString(KEY_APPLIED_HOW, real.name).apply()
            Log.i(TAG, "Focus: ${real.name.lowercase()} ${add.size} apps")
        } else Log.w(TAG, "Focus lock failed: ${r.out.take(200)}")
    }

    private fun command(pkgs: Set<String>, style: FocusStyle, on: Boolean): String {
        val user = android.os.Process.myUid() / 100000
        val mine = app.packageName
        val list = pkgs.filter { it != mine }.sorted()
        return when (style) {
            // && so a failed unhide is reported and retried, never silently dropped.
            FocusStyle.Hide -> list.joinToString(" && ") { "pm ${if (on) "hide" else "unhide"} --user $user ${Shell.q(it)} >/dev/null" }
            else -> "cmd package ${if (on) "suspend" else "unsuspend"} --user $user ${list.joinToString(" ") { Shell.q(it) }}"
        }
    }

    private companion object {
        const val TAG = "B00mFocus"
        const val KEY_STYLE = "style"
        const val KEY_APPLIED = "applied"
        const val KEY_APPLIED_HOW = "applied_how"
    }
}
