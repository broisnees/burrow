package com.b00m.guard

import android.app.Application
import com.b00m.guard.data.AppRepository
import com.b00m.guard.data.Controls
import com.b00m.guard.data.Prefs
import com.b00m.guard.shizuku.Shell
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
    val usage by lazy { com.b00m.guard.data.Usage(this) }
    val system by lazy { com.b00m.guard.data.SystemControls(this, shell) }
    val rootFirewall by lazy { com.b00m.guard.firewall.RootFirewall(this) }
    val guard by lazy { com.b00m.guard.data.NewAppGuard(this) }
    val sleep by lazy { com.b00m.guard.data.SleepMode(this) }
    val focusLock by lazy { com.b00m.guard.data.FocusLock(this) }
    val dataPreference by lazy { com.b00m.guard.data.DataPreference(this) }
    val dnsGuard by lazy { com.b00m.guard.data.DnsGuard(this) }
    val health by lazy { com.b00m.guard.data.Health(this) }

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

