package app.burrow.android.firewall

import app.burrow.android.data.FirewallEngine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import app.burrow.android.B00mApp

/** Brings the firewall back after a reboot or app update if it was on and consent still stands. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as B00mApp
        app.prefs.reevaluate()
        // Root mode: B00mApp.onCreate already started the root engine, which rewrites the kernel rules.
        if (app.prefs.engine.value == FirewallEngine.Vpn &&
            app.prefs.firewallEnabled.value && VpnService.prepare(context) == null) {
            FirewallService.start(context)
        }
    }
}
