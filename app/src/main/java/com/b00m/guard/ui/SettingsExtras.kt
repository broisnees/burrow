package com.b00m.guard.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.b00m.guard.B00mApp
import com.b00m.guard.data.DNS_PRESETS
import com.b00m.guard.data.FirewallEngine
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Memory
import com.b00m.guard.data.PERM_GROUPS
import com.b00m.guard.data.PermGroup
import com.b00m.guard.data.SystemControls
import kotlinx.coroutines.launch

internal fun toast(context: android.content.Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

fun permIcon(id: String): ImageVector = when (id) {
    "location" -> Icons.Rounded.LocationOn
    "camera" -> Icons.Rounded.CameraAlt
    "mic" -> Icons.Rounded.Mic
    "storage" -> Icons.Rounded.PhotoLibrary
    "contacts" -> Icons.Rounded.Contacts
    "phone" -> Icons.Rounded.Phone
    "sms" -> Icons.Rounded.Sms
    "calendar" -> Icons.Rounded.CalendarMonth
    "nearby" -> Icons.Rounded.Bluetooth
    "notifications" -> Icons.Rounded.Notifications
    "sensors" -> Icons.Rounded.Favorite
    "activity" -> Icons.AutoMirrored.Rounded.DirectionsRun
    else -> Icons.Rounded.Shield
}

/** Website blocking: a filtering Private DNS for every app, plus a custom domain list with root. */
@Composable
fun WebsiteSection(ready: Boolean, root: Boolean) {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(b00m.system.privateDnsHost()) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val current = DNS_PRESETS.firstOrNull { it.host == host }

    if (picking) {
        ChoiceSheet(
            "Filter websites",
            DNS_PRESETS.map { Choice(it.host, it.label, it.description, if (it.host == null) Icons.Rounded.Public else Icons.Rounded.Shield) },
            host,
            { h ->
                val before = host
                host = h // Optimistic.
                scope.launch {
                    val r = b00m.system.setPrivateDns(h)
                    host = b00m.system.privateDnsHost()
                    if (!r.ok) { host = before; toast(context, "Android refused: ${r.out.take(100)}") }
                    b00m.dnsGuard.reapply() // Its exemption follows the Private DNS provider.
                }
            },
            { picking = false },
            subtitle = "Every app on the phone uses this. Works next to the firewall.",
        )
    }
    if (editing) HostsSheet { editing = false }

    Section(
        title = "Website blocking",
        footer = "Uses Android's Private DNS, so it covers every app and works alongside the firewall. " +
            if (root) "Stop bypass keeps Chrome and other apps from using their own DNS to get around it." else "Apps with their own secure DNS, like Chrome, can get around it without root.",
    ) {
        ActionRow("Filter websites", icon = Icons.Rounded.Dns, enabled = ready,
            description = when {
                !ready -> "Needs root or Shizuku"
                current != null -> current.label
                host != null -> "Custom: $host"
                else -> "Off"
            },
            onClick = { picking = true })
        RowSeparator(66.dp)
        ActionRow("Blocked domains", icon = Icons.Rounded.Block, enabled = root,
            description = if (root) "Your own list of sites to block on every app" else "Needs root (Magisk systemless hosts)",
            onClick = { editing = true })
        RowSeparator(66.dp)
        val guard by b00m.dnsGuard.on.collectAsStateWithLifecycle()
        ToggleRow("Stop bypass", guard, { b00m.dnsGuard.set(it) }, icon = Icons.Rounded.Shield, enabled = root,
            description = if (root) "Block apps' own secure DNS, like Chrome's" else "Needs root")
    }
}

@Composable
private fun HostsSheet(onDismiss: () -> Unit) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val scope = rememberCoroutineScope()
    val domains = remember { mutableStateListOf<String>() }
    var available by remember { mutableStateOf<Boolean?>(null) }
    var input by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        available = b00m.system.hostsAvailable()
        if (available == true) domains.addAll(b00m.system.readBlockedDomains())
    }
    val clean = input.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
    val valid = SystemControls.validDomain(clean) && clean !in domains
    fun add() { if (valid) { domains.add(0, clean); input = "" } }

    Sheet(onDismiss, "Blocked domains", "Blocked on every app and browser, including subdomains you add separately.") { close ->
        when (available) {
            null -> Text("Checking Magisk…", style = Type.sm, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 8.dp))
            false -> {
                Notice("Systemless hosts is off", "Open Magisk → Settings → Systemless hosts, then restart the phone once.",
                    Icons.Rounded.Block, t.warning, t.warningForeground)
                SheetButton("Close", { close() }, ButtonKind.Neutral)
            }
            true -> {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(t.groupedCard, CircleShape).padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Language, null, tint = t.iconMuted, modifier = Modifier.size(20.dp))
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        if (input.isEmpty()) Text("example.com", style = Type.body, color = t.foregroundSecondary)
                        BasicTextField(
                            input, { input = it }, singleLine = true,
                            textStyle = Type.body.copy(color = t.foreground), cursorBrush = SolidColor(t.primary),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    IconBtn(Icons.Rounded.Add, "Add domain", ::add, size = 40.dp,
                        tint = if (valid) t.onPrimary else t.iconMuted, bg = if (valid) t.primary else t.selected)
                }
                if (domains.isEmpty()) {
                    Text("No domains yet. Add one above.", style = Type.sm, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 8.dp))
                } else {
                    SheetGroup {
                        domains.forEachIndexed { i, d ->
                            if (i > 0) RowSeparator(66.dp)
                            RowLayout(Modifier, d, icon = { IconTile(Icons.Rounded.Block, t.dangerForeground, t.danger) }) {
                                IconBtn(Icons.Rounded.Close, "Remove $d", { domains.remove(d) }, size = 40.dp, tint = t.iconMuted)
                            }
                        }
                    }
                }
                SheetButton(if (saving) "Saving…" else when (domains.size) { 0 -> "Save"; 1 -> "Save 1 domain"; else -> "Save ${domains.size} domains" }, {
                    saving = true
                    scope.launch {
                        val r = b00m.system.writeBlockedDomains(domains.toList())
                        toast(context, if (r.ok) "Saved ${domains.size} domains" else "Could not save: ${r.out.take(80)}")
                        saving = false
                        if (r.ok) close()
                    }
                }, enabled = !saving)
            }
        }
    }
}

/** Settings row that opens the Sensors page. */
@Composable
fun SensorsRow(onOpen: () -> Unit) {
    val b00m = LocalContext.current.applicationContext as B00mApp
    ActionRow("Sensors", icon = Icons.Rounded.Sensors, onClick = onOpen,
        description = "Camera and mic switches, per-app sensor blocks, ${b00m.system.sensors.size} sensors")
}

/** Revoke one permission from every user app in one go. */
@Composable
fun RevokeEverywhereRow(ready: Boolean) {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<PermGroup, Map<String, List<String>>>?>(null) }

    if (picking) {
        ChoiceSheet<PermGroup?>(
            "Revoke from every app",
            PERM_GROUPS.map { Choice(it, it.label, it.description, permIcon(it.id)) },
            null,
            { g -> if (g != null) scope.launch { confirm = g to b00m.system.holdersOf(g) } },
            { picking = false },
            subtitle = "Pick a permission. You'll see how many apps have it before anything changes.",
            showMarks = false,
        )
    }
    confirm?.let { (g, holders) ->
        if (holders.isEmpty()) {
            ConfirmSheet("No apps have ${g.label.lowercase()}", "Nothing to revoke right now.", "OK", {}, { confirm = null }, icon = permIcon(g.id))
        } else {
            ConfirmSheet(
                "Revoke ${g.label.lowercase()}?",
                "${holders.size} apps lose ${g.label.lowercase()} access. Each one asks again the next time it needs it.",
                "Revoke from ${holders.size} apps",
                {
                    scope.launch {
                        val r = b00m.system.revokeEverywhere(holders)
                        toast(context, if (r.ok) "Revoked from ${holders.size} apps" else "Some apps refused")
                    }
                },
                { confirm = null }, danger = true, icon = permIcon(g.id),
            )
        }
    }

    ActionRow("Revoke from every app", icon = Icons.Rounded.PersonRemove, enabled = ready,
        description = if (ready) "Take location, camera, mic and more from all apps at once" else "Needs root or Shizuku",
        onClick = { picking = true })
}

/** Export and import every rule as a JSON file the user keeps. */
@Composable
fun BackupSection() {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    var importing by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(b00m.prefs.export().toByteArray()) } }.isSuccess
        toast(context, if (ok) "Rules exported" else "Could not write the file")
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
        toast(context, if (text != null && b00m.prefs.import(text)) "Rules restored" else "That file isn't a Burrow backup")
    }
    if (importing) {
        ConfirmSheet("Replace all rules?", "Importing a backup replaces every current firewall rule, schedule and limit.",
            "Choose backup file", { open.launch(arrayOf("application/json", "text/*")) }, { importing = false },
            danger = true, icon = Icons.Rounded.Download)
    }
    Section(title = "Backup") {
        ActionRow("Export rules", icon = Icons.Rounded.Upload, description = "Firewall, schedules, limits and more, as a file",
            onClick = { save.launch("b00m-rules.json") })
        RowSeparator(66.dp)
        ActionRow("Import rules", icon = Icons.Rounded.Download, description = "Restore from a Burrow backup file", onClick = { importing = true })
    }
}


/** Firewall mode: VPN (works without root) or Root (kernel rules, VPN slot stays free for Tailscale). */
@Composable
fun FirewallModeRow(root: Boolean) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val engine by b00m.prefs.engine.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var alwaysOn by remember { mutableStateOf<String?>(null) }
    androidx.lifecycle.compose.LifecycleResumeEffect(engine, root) {
        val job = b00m.scope.launch { alwaysOn = if (root) b00m.system.alwaysOnVpnApp() else null }
        onPauseOrDispose { job.cancel() }
    }

    if (picking) {
        ChoiceSheet(
            "Firewall mode",
            listOf(
                Choice(FirewallEngine.Vpn, "VPN", "Works anywhere. Uses Android's one VPN slot, so Tailscale can't run alongside.", Icons.Rounded.VpnKey),
                Choice(FirewallEngine.Root, "Kernel", if (root) "Android's own firewall, through root or Shizuku. Tailscale keeps working." else "Needs root or Shizuku. Connect one above first.", Icons.Rounded.Memory),
            ),
            engine,
            { e ->
                if (e == FirewallEngine.Root && !root) { toast(context, "Connect root or Shizuku first"); return@ChoiceSheet }
                if (!com.b00m.guard.firewall.FirewallService.switchEngine(context, e)) {
                    b00m.prefs.setFirewallEnabled(false)
                    toast(context, "Turn the firewall on again to give Burrow VPN permission")
                }
            },
            { picking = false },
            subtitle = "Your rules stay the same in both modes.",
        )
    }
    ActionRow("Firewall mode", icon = if (engine == FirewallEngine.Root) Icons.Rounded.Memory else Icons.Rounded.VpnKey,
        description = if (engine == FirewallEngine.Root) "Kernel · Tailscale can run alongside" else "VPN · other VPN apps can't run",
        onClick = { picking = true })
    if (engine == FirewallEngine.Root && alwaysOn == context.packageName) {
        RowSeparator(66.dp)
        ActionRow("Turn off Always-on VPN for Burrow", color = t.warningForeground, icon = Icons.Rounded.VpnKey,
            description = "Android still saves Burrow as the Always-on VPN, so Tailscale can't connect. Open VPN settings → Burrow → turn off Always-on.",
            onClick = { runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } })
    }
}

/** New app guard mode, plus the notification permission it needs to tell you. */
@Composable
fun NewAppGuardRow() {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val mode by b00m.guard.mode.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast(context, "Burrow still guards new apps, but can't tell you about them")
    }
    if (picking) {
        ChoiceSheet(
            "New app guard",
            listOf(
                Choice(com.b00m.guard.data.GuardMode.Block, "Block until allowed", "New apps get no internet until you tap Allow. Safest.", Icons.Rounded.GppMaybe),
                Choice(com.b00m.guard.data.GuardMode.Notify, "Notify only", "Tell me about new apps, but let them online.", Icons.Rounded.Notifications),
                Choice(com.b00m.guard.data.GuardMode.Off, "Off", "Don't watch for new apps.", Icons.Rounded.NotificationsOff),
            ),
            mode,
            { m ->
                b00m.guard.setMode(m)
                if (m != com.b00m.guard.data.GuardMode.Off && android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            },
            { picking = false },
            subtitle = "Updates to apps you already have never count.",
        )
    }
    ActionRow("New app guard", icon = Icons.Rounded.GppMaybe, onClick = { picking = true },
        description = when (mode) {
            com.b00m.guard.data.GuardMode.Block -> "On · new apps stay offline until you allow them"
            com.b00m.guard.data.GuardMode.Notify -> "Notify only"
            com.b00m.guard.data.GuardMode.Off -> "Off"
        })
}

/** Settings → Troubleshooting: re-sync Android's block list with the rules, or undo everything. */
@Composable
fun TroubleshootSection(ready: Boolean) {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<List<String>?>(null) }
    if (confirming) {
        ConfirmSheet("Reset everything?",
            "Turns the firewall, Lockdown and Sleep mode off, clears every app rule, schedule and limit, and lifts every block Burrow put in Android. Usage history, pins and theme stay.",
            "Reset everything", {
                busy = true
                b00m.scope.launch {
                    val lines = runCatching { com.b00m.guard.data.DeepReset.run(b00m) }
                        .getOrElse { listOf("Reset stopped: ${it.message}. Restart the phone to clear Android blocks.") }
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { busy = false; report = lines }
                }
            }, { confirming = false }, danger = true, icon = Icons.Rounded.RestartAlt)
    }
    report?.let { lines ->
        Sheet({ report = null }, "Reset done") { close ->
            SheetGroup {
                lines.forEach { Text(it, style = Type.body, color = LocalTokens.current.foregroundSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) }
            }
            SheetButton("Done", { close() }, ButtonKind.Primary)
        }
    }
    Section(title = "Troubleshooting", footer = "Apps without internet even with the firewall off? Check fixes it. Restarting the phone also clears Android's block list.") {
        ActionRow("Check blocked apps", icon = Icons.Rounded.FactCheck, enabled = ready && !busy,
            description = if (ready) "Match Android's block list to your rules" else "Needs Shizuku or root",
            onClick = {
                busy = true
                b00m.scope.launch {
                    val o = runCatching { b00m.rootFirewall.check() }.getOrNull()
                    val msg = when {
                        o == null -> "Couldn't read Android's block list"
                        !o.ok -> "Some apps couldn't be changed. Try again, or use Deep reset"
                        o.lifted == 0 && o.added == 0 -> "All good · ${o.blocked} blocked, as your rules say"
                        else -> buildString {
                            if (o.lifted > 0) append("Unblocked ${o.lifted} stuck app${if (o.lifted == 1) "" else "s"}")
                            if (o.added > 0) { if (isNotEmpty()) append(" · "); append("blocked ${o.added} missing") }
                        }
                    }
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { busy = false; toast(context, msg) }
                }
            })
        RowSeparator(66.dp)
        ActionRow("Deep reset", icon = Icons.Rounded.RestartAlt, color = LocalTokens.current.dangerForeground, enabled = !busy,
            description = "Undo every change Burrow made and start fresh", onClick = { confirming = true })
    }
}
