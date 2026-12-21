package app.burrow.android.ui

import app.burrow.android.firewall.FirewallTile
import app.burrow.android.firewall.LockdownTile

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.RestartAlt
import app.burrow.android.data.UpdateState
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Adb
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.burrow.android.R
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.burrow.android.B00mApp
import app.burrow.android.BuildConfig
import app.burrow.android.data.ThemeMode
import app.burrow.android.shizuku.RootState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import app.burrow.android.shizuku.Shell
import app.burrow.android.shizuku.ShizukuState

@Composable
fun SettingsScreen(
    shizuku: ShizukuState, theme: ThemeMode, onTheme: (ThemeMode) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenSensors: () -> Unit,
) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val magisk = androidx.compose.runtime.remember {
        context.packageManager.getLaunchIntentForPackage("com.topjohnwu.magisk")
    }
    val root = b00m.shell.root.collectAsStateWithLifecycle().value
    val ready = root == RootState.Granted || shizuku == ShizukuState.Ready
    fun open(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    Page(header = { HeaderBar("Settings") }) {
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "access") {
                Section(footer = "Root or Shizuku lets Burrow change permissions, pause apps and run the kernel firewall. Nothing leaves your phone.") {
                    // One line that answers "is Burrow fully working?" before the details.
                    RowLayout(Modifier,
                        label = when {
                            root == RootState.Granted -> "Full control · Root"
                            shizuku == ShizukuState.Ready -> "Full control · Shizuku"
                            else -> "Limited control"
                        },
                        description = if (ready) "Every feature on this page works" else "Firewall works through VPN. Set up root or Shizuku below for the rest",
                        icon = { RowIcon(if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.Info, if (ready) t.successForeground else t.warningForeground) },
                    ) {}
                    RowSeparator(66.dp)
                    val rootStatus = when (root) {
                        RootState.Granted -> "Verified as UID 0 · In use"
                        RootState.Checking -> "Waiting for root manager…"
                        RootState.Denied -> "Denied or unavailable. Check your root manager, then retry"
                        RootState.Available -> "Root tool found · Approval needed"
                        RootState.Unknown -> "No visible su · Tap to check anyway"
                    }
                    ActionRow(if (root == RootState.Granted) "Disconnect root" else "Root",
                        description = rootStatus, icon = Icons.Rounded.AdminPanelSettings, onClick = {
                            if (root == RootState.Granted) b00m.shell.disconnectRoot()
                            else b00m.scope.launch { b00m.shell.checkRoot() }
                        })
                    if (magisk != null && root != RootState.Granted) {
                        RowSeparator(66.dp)
                        ActionRow("Open Magisk", description = "Superuser → Burrow → Allow",
                            icon = Icons.AutoMirrored.Rounded.OpenInNew, onClick = { open(magisk) })
                    }
                    RowSeparator(66.dp)
                    val (status, action) = when (shizuku) {
                        ShizukuState.Ready -> "Connected" to null
                        ShizukuState.NeedsPermission -> "Running. Allow Burrow to use it" to "Allow Shizuku"
                        ShizukuState.NotRunning -> "Installed but not running. Start it with Wireless debugging, no PC needed" to "Open Shizuku"
                        ShizukuState.NotInstalled -> "Free app that gives Burrow control without root" to "Get Shizuku"
                    }
                    RowLayout(Modifier, label = "Shizuku", description = status, icon = {
                        RowIcon(Icons.Rounded.Adb, if (shizuku == ShizukuState.Ready) t.successForeground else t.foreground)
                    }) {}
                    if (action != null && root != RootState.Granted) {
                        RowSeparator(66.dp)
                        ActionRow(action, color = t.primary, onClick = {
                            when (shizuku) {
                                ShizukuState.NeedsPermission -> b00m.shell.requestPermission()
                                ShizukuState.NotRunning -> context.packageManager.getLaunchIntentForPackage(Shell.SHIZUKU_PKG)?.let(::open)
                                else -> open(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                            }
                        }, trailing = {
                            Text("Check again", style = Type.smMedium, color = t.foregroundSecondary,
                                modifier = Modifier.clickable { b00m.shell.recheck() }.padding(8.dp))
                        })
                    }
                }
            }

            item(key = "g-protect") { GroupLabel("Protection") }
            item(key = "firewall") {
                Section(
                    title = "Firewall",
                    footer = "Kernel mode needs no VPN, so Tailscale keeps working. With Shizuku, reconnect it after each restart. With root, blocks come back on their own.",
                ) {
                    FirewallModeRow(ready)
                    RowSeparator(66.dp)
                    NewAppGuardRow()
                    RowSeparator(66.dp)
                    ActionRow("VPN settings", icon = Icons.Rounded.VpnLock, description = "Always-on VPN keeps blocks after restarts",
                        onClick = { open(Intent(Settings.ACTION_VPN_SETTINGS)) },
                        trailing = { RowIcon(Icons.AutoMirrored.Rounded.OpenInNew, t.iconMuted, androidx.compose.ui.graphics.Color.Transparent) })
                }
            }
            item(key = "web") { WebsiteSection(ready, root == RootState.Granted) }
            item(key = "privacy") {
                Section(title = "Privacy") {
                    SensorsRow(onOpenSensors)
                    RowSeparator(66.dp)
                    RevokeEverywhereRow(ready)
                }
            }

            item(key = "g-phone") { GroupLabel("Phone") }
            item(key = "sleep") {
                Section(
                    title = "Night",
                    footer = "Sleep mode quiets the phone for the night window and brings it back after, or when you unlock. Alarms and calls still ring.",
                ) {
                    SleepModeRow(ready)
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) item(key = "tiles") {
                val bar = context.getSystemService(android.app.StatusBarManager::class.java)
                Section(title = "Quick Settings") {
                    ActionRow("Firewall tile", icon = Icons.Rounded.Shield,
                        description = "Turn the firewall on or off from the shade", onClick = {
                            addTile(context, bar, "Firewall", FirewallTile::class.java, R.drawable.ic_tile_shield)
                        }, trailing = { AddChip() })
                    RowSeparator(66.dp)
                    ActionRow("Lockdown tile", icon = Icons.Rounded.Lock,
                        description = "Cut every app off in one tap", onClick = {
                            addTile(context, bar, "Lockdown", LockdownTile::class.java, R.drawable.ic_tile_lock)
                        }, trailing = { AddChip() })
                }
            }

            item(key = "g-look") { GroupLabel("Appearance") }
            item(key = "theme") {
                Segmented(
                    listOf(ThemeMode.System to "System", ThemeMode.Light to "Light", ThemeMode.Dark to "Dark"),
                    theme, onTheme,
                    icons = listOf(Icons.Rounded.PhoneAndroid, Icons.Rounded.LightMode, Icons.Rounded.DarkMode),
                )
            }
            item(key = "launcher") { LauncherPicker() }

            item(key = "g-data") { GroupLabel("Data and help") }
            item(key = "backup") { BackupSection() }
            item(key = "troubleshoot") { TroubleshootSection(ready) }
            item(key = "about") {
                Section {
                    RowLayout(Modifier, label = "Burrow ${BuildConfig.VERSION_NAME}",
                        description = "No internet permission, no tracking. Rules stay on this phone.",
                        icon = { RowIcon(Icons.Rounded.Info) }) {}
                    RowSeparator(66.dp)
                    UpdateRow(b00m)
                    RowSeparator(66.dp)
                    ActionRow("Privacy policy", icon = Icons.Rounded.PrivacyTip, description = "What Burrow keeps on this phone, and what it never collects",
                        onClick = { open(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL))) },
                        trailing = { RowIcon(Icons.AutoMirrored.Rounded.OpenInNew, t.iconMuted, androidx.compose.ui.graphics.Color.Transparent) })
                }
            }
        }
    }
}

private const val PRIVACY_POLICY_URL = "https://burrow-privacy.jotko.workers.dev"

/** Google Play in-app updates: offer, download progress, then one tap to restart into the new version. */
@Composable
private fun UpdateRow(b00m: B00mApp) {
    val state by b00m.updates.state.collectAsStateWithLifecycle()
    when (val s = state) {
        UpdateState.Unknown -> ActionRow("Check for updates", icon = Icons.Rounded.SystemUpdate,
            description = "Updates come through Google Play", onClick = { b00m.updates.check(force = true) })
        UpdateState.UpToDate -> ActionRow("Up to date", icon = Icons.Rounded.CheckCircle,
            description = "This is the latest version on Google Play", onClick = { b00m.updates.check(force = true) })
        is UpdateState.Available -> ActionRow("Update available", icon = Icons.Rounded.SystemUpdate, color = LocalTokens.current.primary,
            description = "A new version of Burrow is on Google Play", onClick = { b00m.updates.download() },
            trailing = { Pill("Update") })
        is UpdateState.Downloading -> ActionRow("Downloading update", icon = Icons.Rounded.Downloading, enabled = false,
            description = "${(s.progress * 100).toInt()}% · keep using Burrow meanwhile", onClick = {})
        UpdateState.Ready -> ActionRow("Restart to update", icon = Icons.Rounded.RestartAlt, color = LocalTokens.current.primary,
            description = "The new version is downloaded", onClick = { b00m.updates.install() },
            trailing = { Pill("Restart") })
    }
}

@Composable
private fun Pill(text: String) {
    val t = LocalTokens.current
    Text(text, style = Type.smMedium, color = t.primary,
        modifier = Modifier.background(t.primary.copy(alpha = 0.1f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp))
}

/** Header over a run of related sections: bigger and darker than a section title, so the page reads in a few chunks. */
@Composable
private fun GroupLabel(text: String) {
    Text(text, style = Type.heading.copy(fontSize = 17.sp, lineHeight = 22.sp), color = LocalTokens.current.foreground,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() })
}

@Composable
private fun AddChip() = Pill("Add")

@androidx.annotation.RequiresApi(33)
private fun addTile(context: android.content.Context, bar: android.app.StatusBarManager, label: String, cls: Class<*>, icon: Int) {
    bar.requestAddTileService(
        android.content.ComponentName(context, cls), label,
        android.graphics.drawable.Icon.createWithResource(context, icon), context.mainExecutor,
    ) { result ->
        val msg = when (result) {
            android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "$label tile added"
            android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "$label tile is already in Quick Settings"
            else -> null
        }
        if (msg != null) android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
