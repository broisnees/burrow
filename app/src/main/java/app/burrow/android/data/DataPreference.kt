package app.burrow.android.data

import android.content.Context
import android.util.Log
import app.burrow.android.B00mApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Prefer mobile data": Android's own per-app setting (Settings.Secure mobile_data_preferred_uids,
 * Android 12+). Android then gives those apps mobile data as their default network while it is up,
 * Wi-Fi otherwise, and keeps it across network changes and reboots. Writing it needs
 * WRITE_SECURE_SETTINGS, which the shell user has, so root or Shizuku both work, and so does either
 * firewall mode, or none.
 *
 * Other uids already in the setting (set by a work profile admin, say) are kept: only the uids we
 * added are replaced.
 */
class DataPreference(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_root", Context.MODE_PRIVATE)
    private var started = false

    fun start() {
        if (started || android.os.Build.VERSION.SDK_INT < 31) return
        started = true
        app.scope.launch {
            combine(app.prefs.rules, app.shell.root, app.shell.state) { r, _, _ ->
                (r.onMobileData - r.blockedOn(NetworkKind.Cellular)) to app.shell.ready
            }.distinctUntilChanged().collectLatest { (pkgs, ready) ->
                if (!ready) return@collectLatest
                delay(150) // Coalesce quick edits into one write.
                sync(pkgs)
            }
        }
    }

    private suspend fun sync(pkgs: Set<String>) {
        val pm = app.packageManager
        val want = withContext(Dispatchers.Default) {
            pkgs.mapNotNullTo(HashSet()) { runCatching { pm.getPackageUid(it, 0) }.getOrNull() }
        }
        val mine = sp.getStringSet(KEY_MINE, emptySet()).orEmpty().mapNotNullTo(HashSet()) { it.toIntOrNull() }
        val current = parse(android.provider.Settings.Secure.getString(app.contentResolver, SETTING))
        val next = (current - mine) + want
        if (next == current && want == mine) return
        val r = app.shell.run(
            if (next.isEmpty()) "settings delete secure $SETTING >/dev/null"
            else "settings put secure $SETTING '${next.sorted().joinToString(";")}'"
        )
        if (r.ok) {
            sp.edit().putStringSet(KEY_MINE, want.mapTo(HashSet()) { it.toString() }).apply()
            Log.i(TAG, "Prefer mobile data: ${want.size} apps")
        } else Log.w(TAG, "Prefer mobile data failed: ${r.out.take(200)}")
    }

    companion object {
        private const val TAG = "B00mFirewall"
        private const val KEY_MINE = "prefer_data_uids"
        const val SETTING = "mobile_data_preferred_uids"

        fun parse(value: String?): Set<Int> =
            value.orEmpty().split(';').mapNotNullTo(HashSet()) { it.trim().toIntOrNull() }
    }
}
