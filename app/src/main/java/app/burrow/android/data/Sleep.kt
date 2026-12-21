package app.burrow.android.data

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import app.burrow.android.B00mApp
import app.burrow.android.R
import app.burrow.android.shizuku.ShizukuState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import java.time.ZoneId

/** A radio Sleep mode can switch off. [off]/[on] run through root or Shizuku; [setting] reads its state. */
enum class Radio(val label: String, val off: String, val on: String, val setting: String) {
    Wifi("Wi-Fi", "svc wifi disable", "svc wifi enable", "global wifi_on"),
    Data("Mobile data", "svc data disable", "svc data enable", "global mobile_data"),
    Bluetooth("Bluetooth", "svc bluetooth disable 2>/dev/null || cmd bluetooth_manager disable",
        "svc bluetooth enable 2>/dev/null || cmd bluetooth_manager enable", "global bluetooth_on"),
    Location("Location", "cmd location set-location-enabled false", "cmd location set-location-enabled true", "secure location_mode"),
}

/**
 * Something Sleep mode does to the phone at bedtime besides radios. [check] reads whether it's already
 * in that state (then it's left alone and not undone), [undo] reverses it at wake. Lock has neither:
 * it runs once and the user unlocks as usual.
 */
enum class Bedtime(val label: String, val apply: String, val undo: String?, val check: String?) {
    Dnd("Do Not Disturb", "cmd notification set_dnd priority", "cmd notification set_dnd off", "global zen_mode"),
    Grayscale("Grayscale", "settings put secure accessibility_display_daltonizer 0; settings put secure accessibility_display_daltonizer_enabled 1",
        "settings put secure accessibility_display_daltonizer_enabled 0", "secure accessibility_display_daltonizer_enabled"),
    Saver("Battery saver", "cmd power set-mode 1", "cmd power set-mode 0", "global low_power"),
    /** KEYCODE_SLEEP: screen off and locked, same as the power button. */
    Lock("Lock screen", "input keyevent 223", null, null),
}

@Immutable
data class SleepConfig(
    val enabled: Boolean = false,
    val schedule: Schedule = Schedule(23 * 60, 7 * 60),
    val radios: Set<Radio> = setOf(Radio.Wifi, Radio.Data, Radio.Bluetooth),
    /** Unlocking the phone inside the window brings the radios back until the window ends. */
    val wakeOnUnlock: Boolean = true,
    val bedtime: Set<Bedtime> = emptySet(),
)

/**
 * Sleep mode: turns radios off for a nightly window to save battery, and back on after. Only radios
 * that were on get turned off, and only those come back, so a choice the user made stays as it was.
 * Exact alarms open and close the window; a small foreground service watches for unlock meanwhile.
 * Nothing runs outside the window.
 */
class SleepMode(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_sleep", Context.MODE_PRIVATE)
    private val lock = Mutex()

    private val _config = MutableStateFlow(read())
    val config: StateFlow<SleepConfig> = _config.asStateFlow()

    /** Radios Sleep mode switched off and owes back. Null when not sleeping. */
    private val _asleep = MutableStateFlow(if (sp.getBoolean(KEY_ACTIVE, false)) radios(KEY_OFF) else null)
    val asleep: StateFlow<Set<Radio>?> = _asleep.asStateFlow()

    fun update(c: SleepConfig) {
        _config.value = c
        sp.edit()
            .putBoolean(KEY_ENABLED, c.enabled).putString(KEY_SCHEDULE, c.schedule.encode())
            .putStringSet(KEY_RADIOS, c.radios.map { it.name }.toSet()).putBoolean(KEY_UNLOCK, c.wakeOnUnlock)
            .putStringSet(KEY_BEDTIME, c.bedtime.map { it.name }.toSet())
            .remove(KEY_SNOOZE) // A changed window starts clean.
            .apply()
        reevaluate()
    }

    /** Ends tonight's sleep early (unlock, notification button). It starts again at the next window. */
    fun wakeNow() {
        sp.edit().putLong(KEY_SNOOZE, windowEnd() ?: 0L).apply()
        reevaluate()
    }

    fun reevaluate() {
        app.scope.launch {
            lock.withLock {
                val c = _config.value
                val now = LocalDateTime.now()
                val inWindow = c.schedule.isActive(now)
                if (!inWindow) sp.edit().remove(KEY_SNOOZE).apply()
                val want = c.enabled && inWindow && System.currentTimeMillis() >= sp.getLong(KEY_SNOOZE, 0L)
                val asleep = _asleep.value
                when {
                    want && asleep == null -> sleep(c)
                    !want && asleep != null -> wake(asleep)
                    want && asleep != null -> SleepService.start(app) // Process restarted mid-night: watch for unlock again.
                }
                arm(c, now)
            }
        }
    }

    private suspend fun awaitAccess(): Boolean {
        app.shell.autoConnectRoot()
        // Shizuku's binder arrives a moment after a cold start from an alarm.
        repeat(20) {
            if (app.shell.ready) return true
            app.shell.recheck()
            delay(250)
        }
        return app.shell.ready
    }

    private suspend fun sleep(c: SleepConfig) {
        if (c.radios.isEmpty() && c.bedtime.isEmpty()) { Log.w(TAG, "Sleep skipped: nothing chosen"); return }
        if (!awaitAccess()) { Log.w(TAG, "Sleep skipped: no root or Shizuku"); return }
        val order = c.radios.sortedBy { it.ordinal }
        val on = if (order.isEmpty()) emptySet() else {
            val states = app.shell.run(order.joinToString("; ") { "settings get ${it.setting}" }).out.lines()
            order.filterIndexed { i, _ -> states.getOrNull(i)?.trim().let { it != null && it != "0" && it != "null" } }.toSet()
        }
        if (on.isNotEmpty()) {
            val r = app.shell.run(on.joinToString("\n") { it.off })
            if (!r.ok) Log.w(TAG, "Some radios stayed on: ${r.out.take(200)}")
        }
        // Bedtime extras: skip what's already in that state, so waking doesn't undo the user's own choice.
        val checked = c.bedtime.filter { it.check != null }.sortedBy { it.ordinal }
        val already = if (checked.isEmpty()) emptyList() else app.shell.run(checked.joinToString("; ") { "settings get ${it.check}" }).out.lines()
        val owed = checked.filterIndexed { i, _ -> already.getOrNull(i)?.trim().let { it == null || it == "0" || it == "null" } }.toSet()
        // Lock goes last, after everything else has changed.
        val run = (owed + c.bedtime.filter { it.check == null }).sortedBy { it.ordinal }
        if (run.isNotEmpty()) {
            val r = app.shell.run(run.joinToString("\n") { it.apply })
            if (!r.ok) Log.w(TAG, "Some bedtime steps failed: ${r.out.take(200)}")
        }
        _asleep.value = on
        sp.edit().putBoolean(KEY_ACTIVE, true).putStringSet(KEY_OFF, on.map { it.name }.toSet())
            .putStringSet(KEY_OWED, owed.map { it.name }.toSet()).apply()
        Log.i(TAG, "Sleeping, turned off: ${on.joinToString { it.label }.ifEmpty { "nothing (all already off)" }}")
        SleepService.start(app)
    }

    private suspend fun wake(off: Set<Radio>) {
        val owed = bedtime(KEY_OWED).mapNotNull { it.undo }
        if (off.isNotEmpty() || owed.isNotEmpty()) {
            if (!awaitAccess()) { Log.w(TAG, "Wake delayed: no root or Shizuku"); return }
            app.shell.run((off.sortedBy { it.ordinal }.map { it.on } + owed).joinToString("\n"))
        }
        _asleep.value = null
        sp.edit().putBoolean(KEY_ACTIVE, false).remove(KEY_OFF).remove(KEY_OWED).apply()
        Log.i(TAG, "Awake, turned back on: ${off.joinToString { it.label }}")
        SleepService.stop(app)
    }

    private fun windowEnd(): Long? {
        val s = _config.value.schedule
        val now = LocalDateTime.now()
        return if (s.isActive(now)) s.nextChange(now)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() else null
    }

    /** One exact alarm at the next edge of the window, so radios switch on time even in Doze. */
    private fun arm(c: SleepConfig, now: LocalDateTime) {
        val alarm = app.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(app, 11, Intent(app, SleepTick::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val next = c.schedule.nextChange(now)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        if ((!c.enabled && _asleep.value == null) || next == null) { alarm.cancel(pi); return }
        val exact = Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()
        if (exact) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next + 500, pi)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next + 500, pi)
    }

    private fun radios(key: String) = sp.getStringSet(key, emptySet()).orEmpty()
        .mapNotNull { runCatching { Radio.valueOf(it) }.getOrNull() }.toSet()

    private fun bedtime(key: String) = sp.getStringSet(key, emptySet()).orEmpty()
        .mapNotNull { runCatching { Bedtime.valueOf(it) }.getOrNull() }.toSet()

    private fun read() = SleepConfig(
        enabled = sp.getBoolean(KEY_ENABLED, false),
        schedule = sp.getString(KEY_SCHEDULE, null)?.let(Schedule::decode) ?: SleepConfig().schedule,
        radios = if (sp.contains(KEY_RADIOS)) radios(KEY_RADIOS) else SleepConfig().radios,
        wakeOnUnlock = sp.getBoolean(KEY_UNLOCK, true),
        bedtime = bedtime(KEY_BEDTIME),
    )

    companion object {
        private const val TAG = "B00mSleep"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SCHEDULE = "schedule"
        private const val KEY_RADIOS = "radios"
        private const val KEY_UNLOCK = "wake_on_unlock"
        private const val KEY_ACTIVE = "active"
        private const val KEY_OFF = "turned_off"
        private const val KEY_SNOOZE = "snooze_until"
        private const val KEY_BEDTIME = "bedtime"
        private const val KEY_OWED = "bedtime_owed"
    }
}

/** Alarm target at each window edge. Also starts the service, which exact alarms are allowed to do. */
class SleepTick : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as B00mApp).sleep.reevaluate()
    }
}

/**
 * Runs only while radios are off: shows what's off with a Wake up button, and turns them back on
 * when the phone is unlocked (if the user wants that). USER_PRESENT can't reach a manifest receiver,
 * so something has to be alive to hear it.
 */
class SleepService : Service() {
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = applicationContext as B00mApp
            if (app.sleep.config.value.wakeOnUnlock) app.sleep.wakeNow()
        }
    }
    private var listening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as B00mApp
        if (intent?.action == ACTION_WAKE) {
            app.sleep.wakeNow()
            return START_NOT_STICKY
        }
        val off = app.sleep.asleep.value
        if (off == null) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sleep mode", NotificationManager.IMPORTANCE_LOW))
        val wake = PendingIntent.getService(this, 1, Intent(this, SleepService::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_IMMUTABLE)
        val open = packageManager.getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 2, it, PendingIntent.FLAG_IMMUTABLE) }
        val text = if (off.isEmpty()) "Everything was already off" else off.sortedBy { it.ordinal }.joinToString(", ") { it.label } + " off"
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile_shield)
            .setContentTitle("Sleeping")
            .setContentText(text + if (app.sleep.config.value.wakeOnUnlock) " · back on when you unlock" else "")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Wake up now", wake).build())
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        }.onFailure { Log.w("B00mSleep", "No foreground service: unlock won't wake radios", it); stopSelf() }
        if (!listening) {
            ContextCompat.registerReceiver(this, unlock, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
            listening = true
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (listening) unregisterReceiver(unlock)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "sleep"
        private const val ID = 4303
        private const val ACTION_WAKE = "app.burrow.android.SLEEP_WAKE"

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, SleepService::class.java)) }
                .onFailure { Log.w("B00mSleep", "Can't start sleep service from background", it) }
        }

        fun stop(context: Context) = context.stopService(Intent(context, SleepService::class.java))
    }
}
