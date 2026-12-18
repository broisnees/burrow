package com.b00m.guard.ui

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
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Lock
import com.b00m.guard.R
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.b00m.guard.B00mApp
import com.b00m.guard.BuildConfig
import com.b00m.guard.data.ThemeMode
import com.b00m.guard.shizuku.RootState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.b00m.guard.shizuku.Shell
import com.b00m.guard.shizuku.ShizukuState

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
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "root") {
                Section(title = "Root access", footer = "Approve Burrow in your root manager. Root unlocks permission changes, app suspension and force stop for this session.") {
                    val status = when (root) {
                        RootState.Granted -> "Verified as UID 0 · Using root"
                        RootState.Checking -> "Waiting for root manager…"
                        RootState.Denied -> "Access denied or unavailable. Check your root manager, then retry."
                        RootState.Available -> "Root tool detected · Approval required"
                        RootState.Unknown -> "No visible su · Tap to check anyway"
                    }
                    ActionRow(if (root == RootState.Granted) "Disconnect root" else "Check root access",
                        description = status, icon = Icons.Rounded.AdminPanelSettings, onClick = {
                            if (root == RootState.Granted) b00m.shell.disconnectRoot()
                            else b00m.scope.launch { b00m.shell.checkRoot() }
                        })
                    if (magisk != null && root != RootState.Granted) {
                        RowSeparator(66.dp)
                        ActionRow("Open Magisk", description = "Superuser → Burrow → Allow",
                            icon = Icons.AutoMirrored.Rounded.OpenInNew, onClick = { open(magisk) })
                    }
                }
            }
            item(key = "shizuku") {
                val (status, action) = when (shizuku) {
                    ShizukuState.Ready -> "Connected. Permission control is on." to null
                    ShizukuState.NeedsPermission -> "Running. Allow Burrow to use it." to "Allow"
                    ShizukuState.NotRunning -> "Installed but not running. Open Shizuku and start it (Wireless debugging, no PC needed)." to "Open Shizuku"
                    ShizukuState.NotInstalled -> "Not installed. Shizuku is a free app that lets Burrow change permissions without root." to "Get Shizuku"
                }
                Section(
                    title = "Permission control",
                    footer = "Shizuku gives Burrow the same rights as a USB debugging shell. Nothing leaves your phone.",
                ) {
                    RowLayout(
                        Modifier,
                        label = "Shizuku",
                        description = status,
                        icon = {
                            RowIcon(
                                if (shizuku == ShizukuState.Ready) Icons.Rounded.CheckCircle else Icons.Rounded.AdminPanelSettings,
                                if (shizuku == ShizukuState.Ready) t.successForeground else t.foreground,
                            )
                        },
                    ) {}
                    if (action != null) {
                        RowSeparator(66.dp)
                        ActionRow(action, color = t.primary, onClick = {
                            when (shizuku) {
                                ShizukuState.NeedsPermission -> b00m.shell.requestPermission()
                                ShizukuState.NotRunning -> context.packageManager.getLaunchIntentForPackage(Shell.SHIZUKU_PKG)?.let(::open)
                                else -> open(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                            }
                        })
                        RowSeparator(66.dp)
                        ActionRow("Check again", onClick = { b00m.shell.recheck() })
                    }
                }
            }

            item(key = "battery") {
                Section(
                    title = "Battery",
                    footer = "Sleep mode switches radios off for the night window and back on after, or when you unlock. Alarms and calls still ring.",
                ) {
                    SleepModeRow(root == RootState.Granted || shizuku == ShizukuState.Ready)
                }
            }

            item(key = "firewall") {
                Section(
                    title = "Firewall",
                    footer = "Kernel mode needs no VPN, so Tailscale keeps working. With Shizuku, reconnect it after each restart; with root, blocks come back by themselves.",
                ) {
                    FirewallModeRow(root == RootState.Granted || shizuku == ShizukuState.Ready)
                    RowSeparator(66.dp)
                    NewAppGuardRow()
                    RowSeparator(66.dp)
                    ActionRow("VPN settings", icon = Icons.Rounded.VpnLock, description = "Always-on VPN keeps blocks after restarts",
                        onClick = { open(Intent(Settings.ACTION_VPN_SETTINGS)) },
                        trailing = { RowIcon(Icons.AutoMirrored.Rounded.OpenInNew, t.iconMuted, androidx.compose.ui.graphics.Color.Transparent) })
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        val bar = context.getSystemService(android.app.StatusBarManager::class.java)
                        RowSeparator(66.dp)
                        ActionRow("Add Firewall tile", icon = Icons.Rounded.Shield,
                            description = "Toggle the firewall from Quick Settings", onClick = {
                                addTile(context, bar, "Firewall", com.b00m.guard.firewall.FirewallTile::class.java, R.drawable.ic_tile_shield)
                            })
                        RowSeparator(66.dp)
                        ActionRow("Add Lockdown tile", icon = Icons.Rounded.Lock,
                            description = "Cut every app off in one tap", onClick = {
                                addTile(context, bar, "Lockdown", com.b00m.guard.firewall.LockdownTile::class.java, R.drawable.ic_tile_lock)
                            })
                    }
                }
            }

            item(key = "web") { WebsiteSection(ready, root == RootState.Granted) }
            item(key = "sensors") { SensorsEntry(onOpenSensors) }
            item(key = "power") { RootExtrasSection(ready) }
            item(key = "backup") { BackupSection() }
            item(key = "troubleshoot") { TroubleshootSection(ready) }

            item(key = "theme") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Appearance", style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 16.dp))
                    Segmented(
                        listOf(ThemeMode.System to "System", ThemeMode.Light to "Light", ThemeMode.Dark to "Dark"),
                        theme, onTheme,
                        icons = listOf(Icons.Rounded.PhoneAndroid, Icons.Rounded.LightMode, Icons.Rounded.DarkMode),
                    )
                }
            }

            item(key = "launcher") { LauncherPicker() }

            item(key = "about") {
                Section(title = "About") {
                    RowLayout(Modifier, label = "Burrow ${BuildConfig.VERSION_NAME}",
                        description = "No internet permission, no tracking. Rules stay on this phone.",
                        icon = { RowIcon(Icons.Rounded.Info) }) {}
                }
            }
        }
    }
}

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
