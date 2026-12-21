package app.burrow.android.data

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Immutable
import app.burrow.android.B00mApp
import app.burrow.android.R
import app.burrow.android.shizuku.RootState
import app.burrow.android.shizuku.Shell
import app.burrow.android.shizuku.ShizukuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

enum class Fix { Setup, OpenShizuku, AllowShizuku, ExactAlarms, Battery }

@Immutable
data class Issue(val id: String, val title: String, val body: String, val action: String, val fix: Fix, val urgent: Boolean)

/**
 * What's stopping Burrow from doing what it was asked: root or Shizuku gone while a feature needs it,
 * exact alarms refused, battery optimization. Home shows the list; a lost connection also gets a
 * notification, because after a reboot nobody opens the app to notice. When access comes back,
 * everything that needs it is applied again on its own.
 */
class Health(private val app: B00mApp) {
    private val _issues = MutableStateFlow<List<Issue>>(emptyList())
    val issues: StateFlow<List<Issue>> = _issues.asStateFlow()
    private val recheck = MutableStateFlow(0)
    private var started = false

    fun recheck() { recheck.value++ }

    fun start() {
        if (started) return
        started = true
        app.scope.launch {
            merge(app.shell.root, app.shell.state, app.prefs.firewallEnabled, app.prefs.engine, app.prefs.rules,
                app.sleep.config, app.focusLock.style, app.dnsGuard.on, recheck).collectLatest {
                delay(200)
                _issues.value = compute()
            }
        }
        // Access came back (Shizuku started, root reconnected): put back what the kernel or Android forgot.
        app.scope.launch {
            combine(app.shell.root, app.shell.state) { _, _ -> app.shell.ready to (app.shell.root.value == RootState.Granted) }
                .distinctUntilChanged().filter { it.first }.collect { (_, root) ->
                    app.sleep.reevaluate()
                    app.reapplySensorBlocks()
                    if (root) app.dnsGuard.reapply()
                }
        }
        // Notify about a lost connection only once it has lasted: Shizuku takes a moment at boot.
        app.scope.launch {
            issues.collectLatest { list ->
                val urgent = list.firstOrNull { it.urgent }
                if (urgent == null) { cancel(); return@collectLatest }
                delay(20_000)
                notify(urgent)
            }
        }
    }

    /** Features turned on that can't work without root or Shizuku. */
    private fun needingAccess(): List<String> {
        val r = app.prefs.rules.value
        return buildList {
            if (app.prefs.firewallEnabled.value && app.prefs.engine.value == FirewallEngine.Root) add("Firewall")
            if (app.sleep.config.value.enabled) add("Sleep mode")
            if (r.focusApps.isNotEmpty() && app.focusLock.style.value != FocusStyle.Internet) add("Focus")
            if (r.sensorBlocked.isNotEmpty()) add("Sensor blocks")
        }
    }

    private fun compute(): List<Issue> = buildList {
        val shell = app.shell
        val needs = needingAccess()
        if (needs.isNotEmpty() && !shell.ready) {
            val what = needs.joinToString(", ")
            val rootLost = app.getSharedPreferences("b00m_shell", Context.MODE_PRIVATE).getBoolean("root_approved", false)
            add(when (shell.state.value) {
                ShizukuState.NotRunning -> Issue("access", "Shizuku isn't running", "$what paused until it starts.", "Open Shizuku", Fix.OpenShizuku, true)
                ShizukuState.NeedsPermission -> Issue("access", "Allow Burrow in Shizuku", "$what paused until you allow it.", "Allow", Fix.AllowShizuku, true)
                else -> Issue("access", if (rootLost) "Root access lost" else "Needs root or Shizuku",
                    "$what paused.", "Set up", Fix.Setup, true)
            })
        }
        if (app.dnsGuard.on.value && shell.root.value != RootState.Granted) {
            add(Issue("dns", "DNS bypass block is off", "It needs root. Apps can skip the website filter meanwhile.", "Set up", Fix.Setup, false))
        }
        val r = app.prefs.rules.value
        val timed = app.sleep.config.value.enabled || r.schedules.isNotEmpty() || r.pauses.isNotEmpty()
        if (timed && Build.VERSION.SDK_INT >= 31 && !app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) {
            add(Issue("alarms", "Schedules may run late", "Android won't let Burrow set exact alarms.", "Allow", Fix.ExactAlarms, false))
        }
        val running = timed || app.prefs.firewallEnabled.value
        if (running && !app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) {
            add(Issue("battery", "Android may hold Burrow back", "Battery optimization can delay schedules and Sleep mode.",
                if (shell.ready) "Exempt Burrow" else "Open settings", Fix.Battery, false))
        }
    }

    /** Runs an issue's fix. [onSetup] opens Burrow's own settings. */
    fun fix(context: Context, issue: Issue, onSetup: () -> Unit) {
        fun open(i: Intent) = runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        when (issue.fix) {
            Fix.Setup -> onSetup()
            Fix.OpenShizuku -> context.packageManager.getLaunchIntentForPackage(Shell.SHIZUKU_PKG)?.let(::open)
            Fix.AllowShizuku -> app.shell.requestPermission()
            Fix.ExactAlarms -> if (Build.VERSION.SDK_INT >= 31)
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${app.packageName}")))
            Fix.Battery -> if (app.shell.ready) app.scope.launch {
                app.shell.run("cmd deviceidle whitelist +${app.packageName}")
                recheck()
            } else open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun notify(issue: Issue) {
        val nm = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Protection status", NotificationManager.IMPORTANCE_DEFAULT))
        val target = (if (issue.fix == Fix.OpenShizuku) app.packageManager.getLaunchIntentForPackage(Shell.SHIZUKU_PKG) else null)
            ?: app.packageManager.getLaunchIntentForPackage(app.packageName)
        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_shield)
            .setContentTitle(issue.title)
            .setContentText(issue.body)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .apply { target?.let { setContentIntent(PendingIntent.getActivity(app, 21, it, PendingIntent.FLAG_IMMUTABLE)) } }
            .build()
        nm.notify(ID, n)
    }

    private fun cancel() = app.getSystemService(NotificationManager::class.java).cancel(ID)

    private companion object {
        const val CHANNEL = "health"
        const val ID = 4310
    }
}
