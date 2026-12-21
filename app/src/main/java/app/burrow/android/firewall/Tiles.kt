package app.burrow.android.firewall

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.burrow.android.B00mApp
import app.burrow.android.MainActivity

/** Quick Settings: turn the firewall on or off without opening the app. */
class FirewallTile : TileService() {
    private val b00m get() = application as B00mApp

    override fun onStartListening() = render()

    override fun onClick() {
        if (!FirewallService.setEnabled(this, !b00m.prefs.firewallEnabled.value)) openApp() // VPN consent needs an activity.
        render(!b00m.prefs.firewallEnabled.value)
    }

    private fun render(on: Boolean = b00m.prefs.firewallEnabled.value) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (!on) "Off" else b00m.prefs.rules.value.let { r ->
            val n = (r.wifiBlocked + r.dataBlocked).size
            if (r.lockdown) "Lockdown" else if (n == 0) "On" else "$n apps blocked"
        }
        tile.updateTile()
    }

    private fun openApp() = launch(this)

    companion object {
        fun launch(service: TileService) {
            val intent = Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                service.startActivityAndCollapse(
                    PendingIntent.getActivity(service, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                service.startActivityAndCollapse(intent)
            }
        }
    }
}

/** Quick Settings: cut every app off at once, except the Lockdown allowlist. */
class LockdownTile : TileService() {
    private val b00m get() = application as B00mApp

    override fun onStartListening() = render(b00m.prefs.rules.value.lockdown)

    override fun onClick() {
        val on = !b00m.prefs.rules.value.lockdown
        b00m.prefs.setLockdown(on)
        if (on && !b00m.prefs.firewallEnabled.value) {
            if (!FirewallService.setEnabled(this, true)) FirewallTile.launch(this)
        }
        render(on)
    }

    private fun render(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (!on) "Off" else b00m.prefs.rules.value.lockdownAllow.size.let { if (it == 0) "Everything blocked" else "$it apps allowed" }
        tile.updateTile()
    }
}
