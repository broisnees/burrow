package com.b00m.guard.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.b00m.guard.shizuku.RootState
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import com.b00m.guard.firewall.BlockLog
import androidx.compose.material.icons.rounded.AppSettingsAlt
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GetApp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PublicOff
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.b00m.guard.B00mApp
import com.b00m.guard.data.AppDetail
import com.b00m.guard.data.AppEntry
import com.b00m.guard.data.Rules
import com.b00m.guard.shizuku.ShellResult
import com.b00m.guard.shizuku.ShizukuState
import kotlinx.coroutines.launch

private val GROUP_ICONS = mapOf(
    "location" to Icons.Rounded.LocationOn, "camera" to Icons.Rounded.CameraAlt, "mic" to Icons.Rounded.Mic,
    "storage" to Icons.Rounded.PhotoLibrary, "contacts" to Icons.Rounded.Contacts, "phone" to Icons.Rounded.Phone,
    "sms" to Icons.Rounded.Sms, "calendar" to Icons.Rounded.CalendarMonth, "nearby" to Icons.Rounded.Bluetooth,
    "notifications" to Icons.Rounded.Notifications, "sensors" to Icons.Rounded.MonitorHeart,
    "activity" to Icons.AutoMirrored.Rounded.DirectionsRun,
)

private val OP_ICONS = mapOf(
    "RUN_ANY_IN_BACKGROUND" to Icons.Rounded.Sync, "READ_CLIPBOARD" to Icons.Rounded.ContentPaste,
    "ACTIVATE_VPN" to Icons.Rounded.VpnKey, "MANAGE_EXTERNAL_STORAGE" to Icons.Rounded.FolderOpen,
    "SYSTEM_ALERT_WINDOW" to Icons.Rounded.Layers, "REQUEST_INSTALL_PACKAGES" to Icons.Rounded.GetApp,
    "WRITE_SETTINGS" to Icons.Rounded.AppSettingsAlt, "SCHEDULE_EXACT_ALARM" to Icons.Rounded.Alarm,
    "GET_USAGE_STATS" to Icons.Rounded.BarChart,
)

@Composable
fun AppDetailScreen(
    app: AppEntry,
    rules: Rules,
    firewallEnabled: Boolean,
    shizuku: ShizukuState,
    onBack: () -> Unit,
    onWifi: (String, Boolean) -> Unit,
    onData: (String, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onFirewallOn: () -> Unit,
) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val controls = b00m.controls
    val scope = rememberCoroutineScope()
    val ready = shizuku == ShizukuState.Ready

    // Cached detail draws the final layout on the first frame; fresh values replace it in place.
    var detail by remember(app.pkg) { mutableStateOf(controls.cached(app.pkg)) }
    var reload by remember { mutableIntStateOf(0) }
    val root by b00m.shell.root.collectAsStateWithLifecycle()
    var timerOpen by remember(app.pkg) { mutableStateOf(false) }
    val pausedUntil = rules.pauses[app.pkg]
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<String, suspend () -> ShellResult>?>(null) }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(app.pkg) {
        // The first resume is the page opening, which the load below already covers.
        if (resumed++ > 0) reload++
        onPauseOrDispose { }
    }
    LaunchedEffect(app.pkg, ready, root, reload, busy) {
        if (busy) return@LaunchedEffect
        if (detail == null && ready) detail = controls.load(app.pkg, app.uid, privileged = false)
        detail = controls.load(app.pkg, app.uid)
    }

    /** Show the change now, run it, then re-read the real state so the UI never lies. */
    fun change(optimistic: (AppDetail) -> AppDetail, action: suspend () -> ShellResult) {
        if (busy) return
        busy = true
        detail = detail?.let(optimistic)
        scope.launch {
            val r = action()
            if (!r.ok || r.out.contains("Error:") || r.out.contains("Exception")) {
                Toast.makeText(context, r.out.trim().lineSequence().first().take(140).ifBlank { "Android refused this change" }, Toast.LENGTH_LONG).show()
            }
            busy = false
            reload++
        }
    }

    if (timerOpen) {
        ChoiceSheet(
            "Pause internet",
            listOf(5 to "5 minutes", 15 to "15 minutes", 60 to "1 hour", 480 to "8 hours").map { (m, l) -> Choice(m, l, icon = Icons.Rounded.Timer) },
            null, { b00m.prefs.pause(app.pkg, it) }, { timerOpen = false },
            subtitle = "Blocks Wi-Fi and mobile data for ${app.label}. Your saved rules come back when the timer ends.",
            showMarks = false,
        )
    }

    pending?.let { (message, action) ->
        ConfirmSheet("Confirm change", message, "Continue", { change({ it }, action) }, { pending = null })
    }

    val openInfo = {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
    val stats by BlockLog.stats.collectAsStateWithLifecycle()
    val usageToday by b00m.usage.today.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { b00m.usage.refresh() }
    var picker by remember { mutableStateOf<String?>(null) }
    when (picker) {
        "time" -> ChoiceSheet("Daily screen time limit",
            listOf(null to "No limit", 15 to "15 minutes", 30 to "30 minutes", 60 to "1 hour", 120 to "2 hours", 180 to "3 hours")
                .map { (v, l) -> Choice(v, l, icon = if (v == null) Icons.Rounded.AllInclusive else Icons.Rounded.HourglassBottom) },
            rules.limits[app.pkg]?.minutes, { b00m.prefs.setLimit(app.pkg, (rules.limits[app.pkg] ?: com.b00m.guard.data.Limit()).copy(minutes = it)) },
            { picker = null },
            subtitle = (usageToday?.get(app.pkg)?.let { "Used ${com.b00m.guard.data.formatDuration(it.foregroundMs)} today. " } ?: "") +
                "Internet is cut once the limit is reached, until midnight.")
        "data" -> ChoiceSheet("Daily data limit",
            listOf(null to "No limit", 50 to "50 MB", 100 to "100 MB", 250 to "250 MB", 500 to "500 MB", 1000 to "1 GB", 2000 to "2 GB")
                .map { (v, l) -> Choice(v, l, icon = if (v == null) Icons.Rounded.AllInclusive else Icons.Rounded.DataUsage) },
            rules.limits[app.pkg]?.megabytes, { b00m.prefs.setLimit(app.pkg, (rules.limits[app.pkg] ?: com.b00m.guard.data.Limit()).copy(megabytes = it)) },
            { picker = null },
            subtitle = (usageToday?.get(app.pkg)?.let { "Used ${com.b00m.guard.data.formatBytes(it.totalBytes)} today. " } ?: "") +
                "Wi-Fi and mobile data both count.")
        "schedule" -> ScheduleSheet(rules.schedules[app.pkg], { b00m.prefs.setSchedule(app.pkg, it) }, { picker = null })
    }
    val recent = remember(stats.events, app.pkg) { stats.events.asSequence().filter { it.pkg == app.pkg }.take(5).toList() }

    Page(header = {
        HeaderBar(app.label, leading = { IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack) }) {
            val pinned by b00m.prefs.pinned.collectAsStateWithLifecycle()
            val isPinned = app.pkg in pinned
            IconBtn(if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (isPinned) "Unpin from Home" else "Pin to Home",
                { b00m.prefs.setPinned(app.pkg, !isPinned) }, tint = if (isPinned) t.primary else t.foreground)
            IconBtn(Icons.Rounded.Info, "System app info", openInfo)
        }
    }) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "head") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AppIcon(b00m.apps, app.pkg, size = 48.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.pkg, style = Type.sm, color = t.foregroundSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                detail?.versionName?.takeIf { it.isNotEmpty() }?.let { "v$it" },
                                if (app.isSystem) "System app" else "User app",
                                "No internet access".takeIf { !app.usesInternet },
                                "Disabled".takeIf { detail?.enabled == false },
                            ).joinToString(" · "),
                            style = Type.sm, color = t.foregroundSecondary, maxLines = 2,
                        )
                    }
                }
            }

            if (!ready) {
                item(key = "shizuku") {
                    Notice(
                        title = if (shizuku == ShizukuState.NeedsPermission) "Allow Burrow in Shizuku" else "Permission controls",
                        body = "Use root or Shizuku for direct changes, or open system app info below. The firewall works independently.",
                        icon = Icons.Rounded.AdminPanelSettings,
                        bg = t.update, fg = t.updateForeground,
                        action = if (shizuku == ShizukuState.NeedsPermission) "Allow" else "Set up",
                        onAction = { if (shizuku == ShizukuState.NeedsPermission) b00m.shell.requestPermission() else onOpenSettings() },
                    )
                }
            }

            item(key = "net") {
                val wifiBlocked = app.pkg in rules.wifiBlocked
                val dataBlocked = app.pkg in rules.dataBlocked
                Section(
                    title = "Network",
                    footer = if (!firewallEnabled && (wifiBlocked || dataBlocked || pausedUntil != null)) "The firewall is off, so these blocks are saved but not enforced." else null,
                ) {
                    if (pausedUntil != null) {
                        val end = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(pausedUntil))
                        ActionRow("End internet pause", description = "Until $end · Saved rules below resume automatically",
                            icon = Icons.Rounded.Timer, color = t.primary, onClick = { b00m.prefs.pause(app.pkg, null) })
                        RowSeparator(66.dp)
                    } else if (firewallEnabled && app.usesInternet) {
                        ActionRow("Pause internet…", description = "Block both networks for 5 minutes to 8 hours",
                            icon = Icons.Rounded.Timer, onClick = { timerOpen = true })
                        RowSeparator(66.dp)
                    }
                    ToggleRow("Wi-Fi", !wifiBlocked, { onWifi(app.pkg, !it) }, icon = Icons.Rounded.Wifi,
                        description = if (pausedUntil != null || !firewallEnabled) "Saved rule" else if (wifiBlocked) "Blocked by the firewall" else "Allowed")
                    RowSeparator(66.dp)
                    ToggleRow("Mobile data", !dataBlocked, { onData(app.pkg, !it) }, icon = Icons.Rounded.SignalCellularAlt,
                        description = if (pausedUntil != null || !firewallEnabled) "Saved rule" else if (dataBlocked) "Blocked by the firewall" else "Allowed")
                    RowSeparator(66.dp)
                    ToggleRow("Allow during Lockdown", app.pkg in rules.lockdownAllow,
                        { b00m.prefs.setLockdownAllowed(app.pkg, it) }, icon = Icons.Rounded.Lock,
                        description = if (rules.lockdown) "Lockdown is on now" else "Keep this app online when Lockdown is on")
                    if (!firewallEnabled && (wifiBlocked || dataBlocked || pausedUntil != null)) {
                        RowSeparator(66.dp)
                        ActionRow("Turn on firewall", onFirewallOn, color = t.primary)
                    }
                    val d = detail
                    RowSeparator(66.dp)
                    ToggleRow(
                        "Background data", d?.backgroundDataAllowed?.takeIf { ready }, enabled = ready, interactive = !busy,
                        icon = Icons.Rounded.DataSaverOn,
                        description = "Use metered data in the background",
                        onChange = { allow ->
                            change({ it.copy(backgroundDataAllowed = allow) }) { controls.setBackgroundData(app.uid, allow) }
                        },
                    )
                    if (controls.packageNetworkingSupported) {
                        RowSeparator(66.dp)
                        ToggleRow(
                            "All networks", d?.networkingAllowed?.takeIf { ready && d.chainEnabled == true }, enabled = ready, interactive = !busy,
                            icon = Icons.Rounded.PublicOff,
                            description = when {
                                !ready -> "Requires root or Shizuku"
                                d?.chainEnabled == false -> "Android’s network filter is off"
                                d?.networkingAllowed == null || d.chainEnabled == null -> "Unavailable on this device"
                                else -> "System network rule, independent of the VPN"
                            },
                            onChange = { allow ->
                                change({ it.copy(networkingAllowed = allow) }) { controls.setNetworking(app.pkg, allow) }
                            },
                        )
                        if (ready && d?.chainEnabled == false && d.networkingAllowed != null) {
                            ActionRow("Enable system filter", onClick = {
                                pending = "This enables Android’s device-wide network filter. Existing deny rules for other apps will also take effect." to controls::enableChain
                            })
                        }
                    }
                }
            }

            item(key = "wellbeing") {
                val u = usageToday?.get(app.pkg)
                val limit = rules.limits[app.pkg]
                val schedule = rules.schedules[app.pkg]
                Section(
                    title = "Limits and schedule",
                    footer = when {
                        !firewallEnabled && (limit != null || schedule != null) -> "Limits and schedules block the network, so they need the firewall on."
                        usageToday == null -> "Allow usage access in the Usage tab to see screen time and use limits."
                        else -> null
                    },
                ) {
                    if (u != null) {
                        RowLayout(Modifier, "Today: ${com.b00m.guard.data.formatDuration(u.foregroundMs)}",
                            description = "Wi-Fi ${com.b00m.guard.data.formatBytes(u.wifiBytes)} · Mobile ${com.b00m.guard.data.formatBytes(u.mobileBytes)}",
                            icon = { RowIcon(Icons.Rounded.BarChart) }) {}
                        RowSeparator(66.dp)
                    }
                    if (app.pkg in rules.limitBlocked) {
                        ActionRow("Limit reached · blocked until midnight", description = "Tap to remove the limit and unblock now",
                            icon = Icons.Rounded.HourglassBottom, color = t.dangerForeground, onClick = { b00m.prefs.unblockToday(app.pkg) })
                        RowSeparator(66.dp)
                    }
                    ActionRow("Screen time limit", icon = Icons.Rounded.HourglassBottom, enabled = usageToday != null,
                        description = limit?.minutes?.let { "${com.b00m.guard.data.formatDuration(it * 60_000L)} a day, then no internet" } ?: "None",
                        onClick = { picker = "time" })
                    RowSeparator(66.dp)
                    ActionRow("Data limit", icon = Icons.Rounded.DataUsage, enabled = usageToday != null,
                        description = limit?.megabytes?.let { "$it MB a day, then no internet" } ?: "None",
                        onClick = { picker = "data" })
                    RowSeparator(66.dp)
                    ActionRow("Block schedule", icon = Icons.Rounded.Schedule,
                        description = schedule?.let { (if (app.pkg in rules.scheduledNow) "Blocking now · " else "") + it.label() } ?: "None",
                        onClick = { picker = "schedule" })
                    RowSeparator(66.dp)
                    ToggleRow("Distracting app", app.pkg in rules.focusApps, { b00m.prefs.setFocusApp(app.pkg, it) },
                        icon = Icons.Rounded.SelfImprovement, description = "Focus mode cuts its internet")
                }
            }

            item(key = "sensors") {
                val blocked = app.pkg in rules.sensorBlocked
                Section(title = "Sensors", footer = if (!ready) "Needs root or Shizuku." else null) {
                    ToggleRow("Motion and environment sensors", if (ready) !blocked else null, enabled = ready, interactive = !busy,
                        icon = Icons.Rounded.Sensors,
                        description = if (blocked) "Blocked · the app gets no sensor data" else "Accelerometer, gyroscope, light and more",
                        onChange = { allow ->
                            b00m.prefs.setSensorBlocked(app.pkg, !allow)
                            change({ it }) { b00m.system.setSensorsBlocked(listOf(app.pkg), !allow) }
                        })
                }
            }

            if (recent.isNotEmpty()) {
                item(key = "recent") {
                    Section(title = "Recently blocked") {
                        recent.forEachIndexed { i, e ->
                            if (i > 0) RowSeparator()
                            RowLayout(Modifier, label = if (e.proto == "DNS") e.host else "${e.host}:${e.port}",
                                description = e.proto + " · " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(e.time))) {}
                        }
                    }
                }
            }

            val d = detail
            if (d == null) item(key = "loading") { LoadingRows(3) }
            if (d != null && d.groups.isNotEmpty()) {
                item(key = "perms") {
                    Section(title = "Permissions") {
                        d.groups.forEachIndexed { i, g ->
                            if (i > 0) RowSeparator(66.dp)
                            ToggleRow(
                                g.group.label, g.granted, enabled = ready, interactive = !busy,
                                icon = GROUP_ICONS[g.group.id],
                                description = g.group.description,
                                onChange = { grant ->
                                    change({ cur -> cur.copy(groups = cur.groups.map { if (it.group.id == g.group.id) it.copy(granted = grant) else it }) }) {
                                        controls.setGroup(app.pkg, g, grant)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (d != null) {
                item(key = "ops") {
                    Section(title = "Special access") {
                        d.ops.forEachIndexed { i, o ->
                            if (i > 0) RowSeparator(66.dp)
                            ToggleRow(
                                o.def.label, o.allowed, enabled = ready, interactive = !busy,
                                icon = OP_ICONS[o.def.op],
                                description = o.def.description,
                                onChange = { allow ->
                                    change({ cur -> cur.copy(ops = cur.ops.map { if (it.def.op == o.def.op) it.copy(allowed = allow) else it }) }) {
                                        controls.setOp(app.pkg, o.def, allow)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (ready && d != null) {
                item(key = "root") {
                    Section(
                        title = if (root == RootState.Granted) "Root tools" else "App tools",
                        footer = "Disabled apps disappear from the launcher and can't run until you enable them here.",
                    ) {
                        ActionRow(if (d.enabled) "Disable app" else "Enable app", icon = Icons.Rounded.Block,
                            color = if (d.enabled) t.dangerForeground else t.primary, onClick = {
                                pending = (if (d.enabled) "Disable ${app.label}? It stops running and leaves the launcher until you enable it here."
                                    else "Enable ${app.label}?") to suspend { controls.setEnabled(app.pkg, !d.enabled) }
                            })
                        if (root == RootState.Granted && !app.isSystem) {
                            RowSeparator(66.dp)
                            ActionRow(if (d.suspended) "Resume app" else "Pause app", icon = Icons.Rounded.PauseCircle,
                                description = "Hide notifications and block launching", onClick = {
                                    pending = (if (d.suspended) "Resume ${app.label}?" else "Pause ${app.label} until you resume it here?") to
                                        suspend { controls.pause(app.pkg, !d.suspended) }
                                })
                            RowSeparator(66.dp)
                            ActionRow("Force stop", icon = Icons.Rounded.StopCircle,
                                description = "Close the app and its existing connections", onClick = {
                                    pending = "Force stop ${app.label}? Unsaved work may be lost." to suspend { controls.stop(app.pkg) }
                                })
                        }
                    }
                }
            }
            item(key = "actions") {
                Section {
                    ActionRow("Open system app info", icon = Icons.AutoMirrored.Rounded.OpenInNew, onClick = { openInfo() })
                    if (ready) {
                        RowSeparator(66.dp)
                        ActionRow("Reset app operations", icon = Icons.Rounded.Restore, color = t.dangerForeground,
                            description = "Restore default app operations for this app only",
                            onClick = { pending = "Reset app operations for ${app.label}? Runtime permissions are unchanged." to suspend { controls.resetOps(app.pkg) } })
                    }
                }
            }
            item(key = "bottom") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}
