package app.burrow.android.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.burrow.android.B00mApp
import app.burrow.android.MainActivity
import app.burrow.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class GuardMode { Off, Notify, Block }

/**
 * New app guard: notices apps installed since it last looked and, in Block mode, cuts their internet
 * until the user allows them. Updates never count: we diff against the set of packages we have seen.
 *
 * Detection: a runtime install listener while the process lives (instant), plus a check on every
 * process start and a 15-minute periodic job, because Android doesn't deliver install broadcasts to
 * apps that aren't running. Each check is one package list read (~10 ms) and only runs when Android
 * says something changed (getChangedPackages sequence number).
 */
class NewAppGuard(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_guard", Context.MODE_PRIVATE)
    private val pm = app.packageManager
    private val lock = Mutex()

    private val _mode = MutableStateFlow(
        runCatching { GuardMode.valueOf(sp.getString(KEY_MODE, null) ?: "") }.getOrDefault(GuardMode.Block)
    )
    val mode: StateFlow<GuardMode> = _mode.asStateFlow()

    /** New apps waiting for the user's decision, newest last. */
    private val _pending = MutableStateFlow(sp.getStringSet(KEY_PENDING, emptySet())!!.toList())
    val pending: StateFlow<List<String>> = _pending.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                app.scope.launch { check() }
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        schedule()
        app.scope.launch { check() }
    }

    fun setMode(mode: GuardMode) {
        _mode.value = mode
        sp.edit().putString(KEY_MODE, mode.name).apply()
        if (mode == GuardMode.Off) clearPending()
    }

    /** Diff installed packages against the ones we know. First run only learns, it never flags. */
    suspend fun check() = lock.withLock {
        val seq = withContext(Dispatchers.IO) { pm.getChangedPackages(sp.getInt(KEY_SEQ, 0)) }
        val known = sp.getStringSet(KEY_KNOWN, null)
        if (known != null && seq == null) return@withLock // Nothing installed, updated or removed since.
        val (installed, internet) = withContext(Dispatchers.IO) {
            val all = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            all.mapTo(HashSet()) { it.packageName } to
                all.filter { it.requestedPermissions?.contains(Manifest.permission.INTERNET) == true }.mapTo(HashSet()) { it.packageName }
        }
        val fresh = if (known == null) emptySet() else installed - known - app.packageName
        sp.edit()
            .putStringSet(KEY_KNOWN, installed)
            .putInt(KEY_SEQ, seq?.sequenceNumber ?: sp.getInt(KEY_SEQ, 0))
            .apply()
        // Uninstalled while pending: drop them.
        if (_pending.value.any { it !in installed }) setPending(_pending.value.filter { it in installed })
        if (fresh.isEmpty() || _mode.value == GuardMode.Off) return@withLock
        for (pkg in fresh) {
            val usesNet = pkg in internet
            if (_mode.value == GuardMode.Block && usesNet) withContext(Dispatchers.Main) {
                app.prefs.setWifiBlocked(pkg, true)
                app.prefs.setDataBlocked(pkg, true)
            }
            if (usesNet) setPending(_pending.value - pkg + pkg)
            notify(pkg, blocked = _mode.value == GuardMode.Block && usesNet, usesNet = usesNet)
            Log.i("B00mGuard", "New app $pkg, internet=${usesNet}, mode=${_mode.value}")
        }
    }

    /** Let the app online and stop asking. */
    fun allow(pkg: String) {
        app.prefs.setWifiBlocked(pkg, false)
        app.prefs.setDataBlocked(pkg, false)
        resolve(pkg)
    }

    /** Keep its block as a normal rule and stop asking. */
    fun keepBlocked(pkg: String) {
        app.prefs.setWifiBlocked(pkg, true)
        app.prefs.setDataBlocked(pkg, true)
        resolve(pkg)
    }

    private fun resolve(pkg: String) {
        setPending(_pending.value - pkg)
        NotificationManagerCompat.from(app).cancel(pkg, NOTIFY_ID)
    }

    private fun clearPending() = setPending(emptyList())

    private fun setPending(list: List<String>) {
        _pending.value = list
        sp.edit().putStringSet(KEY_PENDING, list.toSet()).apply()
    }

    private fun notify(pkg: String, blocked: Boolean, usesNet: Boolean) {
        val nm = NotificationManagerCompat.from(app)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (Build.VERSION.SDK_INT >= 26) {
            app.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "New apps", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When an app is installed, so you can decide if it gets internet"
                }
            )
        }
        val label = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
        val code = pkg.hashCode()
        fun action(act: String) = PendingIntent.getBroadcast(
            app, code xor act.hashCode(),
            Intent(app, GuardAction::class.java).setAction(act).putExtra(EXTRA_PKG, pkg),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            app, code, Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_APP, pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_shield)
            .setContentTitle(if (blocked) "$label is offline" else "New app: $label")
            .setContentText(
                when {
                    blocked -> "Burrow blocked its internet until you allow it."
                    usesNet -> "It can use the internet. Block it if you don't trust it."
                    else -> "It doesn't ask for internet access."
                }
            )
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .apply {
                if (usesNet) {
                    addAction(0, "Allow internet", action(ACTION_ALLOW))
                    addAction(0, if (blocked) "Keep blocked" else "Block", action(ACTION_BLOCK))
                }
            }
            .build()
        runCatching { nm.notify(pkg, NOTIFY_ID, n) }
    }

    private fun schedule() {
        val js = app.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(app, GuardJob::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true)
                .build()
        )
    }

    companion object {
        private const val KEY_MODE = "mode"
        private const val KEY_KNOWN = "known"
        private const val KEY_SEQ = "seq"
        private const val KEY_PENDING = "pending"
        private const val CHANNEL = "new_apps"
        private const val NOTIFY_ID = 4201
        private const val JOB_ID = 4202
        const val EXTRA_PKG = "pkg"
        const val ACTION_ALLOW = "app.burrow.android.GUARD_ALLOW"
        const val ACTION_BLOCK = "app.burrow.android.GUARD_BLOCK"
    }
}

/** Notification buttons. */
class GuardAction : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as B00mApp
        val pkg = intent.getStringExtra(NewAppGuard.EXTRA_PKG) ?: return
        when (intent.action) {
            NewAppGuard.ACTION_ALLOW -> app.guard.allow(pkg)
            NewAppGuard.ACTION_BLOCK -> app.guard.keepBlocked(pkg)
        }
    }
}

/** Periodic catch-up for installs that happened while Burrow wasn't running. */
class GuardJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as B00mApp
        app.scope.launch {
            runCatching { app.guard.check() }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
