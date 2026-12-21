package app.burrow.android

import app.burrow.android.data.AppUpdates
import app.burrow.android.data.DataPreference
import app.burrow.android.data.DnsGuard
import app.burrow.android.data.FocusLock
import app.burrow.android.data.Health
import app.burrow.android.data.NewAppGuard
import app.burrow.android.data.SleepMode
import app.burrow.android.data.SystemControls
import app.burrow.android.data.Usage
import app.burrow.android.firewall.RootFirewall

import android.app.Application
import app.burrow.android.data.AppRepository
import app.burrow.android.data.Controls
import app.burrow.android.data.Prefs
import app.burrow.android.shizuku.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class B00mApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs by lazy { Prefs(this, scope) }
    val apps by lazy { AppRepository(this, scope) }
    val shell by lazy { Shell(this) }
    val controls by lazy { Controls(this, shell) }
    val usage by lazy { Usage(this) }
    val system by lazy { SystemControls(this, shell) }
    val rootFirewall by lazy { RootFirewall(this) }
    val guard by lazy { NewAppGuard(this) }
    val sleep by lazy { SleepMode(this) }
    val focusLock by lazy { FocusLock(this) }
    val dataPreference by lazy { DataPreference(this) }
    val dnsGuard by lazy { DnsGuard(this) }
    val health by lazy { Health(this) }
    val updates by lazy { AppUpdates(this, scope) }

    override fun onCreate() {
        super.onCreate()
        rootFirewall.start()
        guard.start()
        sleep.reevaluate()
        focusLock.start()
        dataPreference.start()
        health.start()
    }

    /** Android forgets sensor blocks when the phone restarts: put them back once access is there. */
    private var sensorsApplied = false

    fun reapplySensorBlocks() {
        val pkgs = prefs.rules.value.sensorBlocked
        if (sensorsApplied || pkgs.isEmpty() || !shell.ready) return
        sensorsApplied = true
        scope.launch { if (!system.setSensorsBlocked(pkgs, true).ok) sensorsApplied = false }
    }
}

