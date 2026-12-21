package app.burrow.android.data

import android.util.Log
import app.burrow.android.B00mApp
import app.burrow.android.firewall.FirewallService

/**
 * Settings → Deep reset: undo everything Burrow changed in Android and clear every rule, for when
 * something went wrong. Each step runs even if an earlier one failed; the result says what was done.
 * Kept: usage history, pins, theme and app icon.
 */
object DeepReset {
    suspend fun run(app: B00mApp): List<String> {
        val done = mutableListOf<String>()
        val before = app.prefs.rules.value
        val access = app.shell.ready

        // 1. Firewall off (VPN stopped, kernel engine idle).
        app.prefs.setLockdown(false)
        if (FirewallService.active.value) FirewallService.stop(app)
        app.prefs.setFirewallEnabled(false)
        done += "Firewall turned off"

        // 2. Sensors Burrow cut off come back before their list is cleared.
        if (access && before.sensorBlocked.isNotEmpty() &&
            app.system.setSensorsBlocked(before.sensorBlocked, false).ok
        ) done += "Sensors back for ${before.sensorBlocked.size} apps"

        // 3. Every rule back to default. Prefer mobile data follows by itself (DataPreference).
        app.prefs.resetRules()
        done += "All app rules cleared"

        if (access) {
            // 4. Android's deny list and kernel rules: lifted for every app, ours or left over.
            done += if (app.rootFirewall.deepClean()) "No app is blocked in Android" else "Some blocks couldn't be lifted; restart the phone"
            // 5. Apps Focus paused, hid or disabled.
            app.focusLock.releaseAll()
            done += "Focus apps restored"
        } else {
            done += "Connect Shizuku or root to also lift blocks inside Android (a restart clears them too)"
        }

        // 6. Sleep mode off; radios it turned off come back on.
        val sleep = app.sleep.config.value
        if (sleep.enabled || app.sleep.asleep.value != null) {
            app.sleep.update(sleep.copy(enabled = false))
            done += "Sleep mode off, radios restored"
        }
        // 7. DNS bypass block off (its kernel chain goes with it).
        if (app.dnsGuard.on.value) { app.dnsGuard.set(false); done += "DNS bypass block off" }
        Log.i("B00mReset", done.joinToString(" · "))
        return done
    }
}
