package app.burrow.android.ui

import app.burrow.android.B00mApp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.data.AppEntry
import app.burrow.android.data.AppRepository
import app.burrow.android.data.Rules
import app.burrow.android.firewall.FirewallService
import app.burrow.android.shizuku.ShizukuState

enum class AppFilter(val label: String) { User("User apps"), System("System apps"), All("All apps") }

@Immutable
data class FirewallUi(val enabled: Boolean, val active: Boolean)

@Composable
fun HomeScreen(
    repo: AppRepository,
    apps: List<AppEntry>?,
    rules: Rules,
    firewall: FirewallUi,
    shizuku: ShizukuState,
    query: String,
    onQuery: (String) -> Unit,
    filter: AppFilter,
    onFilter: (AppFilter) -> Unit,
    listState: LazyListState,
    onFirewallToggle: (Boolean) -> Unit,
    onLockdown: (Boolean) -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onWifi: (String, Boolean) -> Unit,
    onData: (String, Boolean) -> Unit,
) {
    val t = LocalTokens.current
    var searching by rememberSaveable { mutableStateOf(query.isNotEmpty()) }
    var restrictedOpen by persistedBoolean("home_restricted_open", true)
    var appsOpen by persistedBoolean("home_apps_open", true)

    var pinnedOpen by persistedBoolean("home_pinned_open", true)
    val pinned by (androidx.compose.ui.platform.LocalContext.current.applicationContext as B00mApp)
        .prefs.pinned.collectAsStateWithLifecycle()
    // Most recently pinned first. Map lookup keeps this O(pinned + apps).
    val pinnedApps = remember(pinned, apps) {
        val byPkg = apps.orEmpty().associateBy { it.pkg }
        pinned.asReversed().mapNotNull(byPkg::get)
    }
    // Stable placement: a row the user just toggled keeps its section while it is on screen, so a tap
    // never moves content under the finger. It moves once it scrolls out of view or the screen is left.
    val held = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    fun isRestricted(pkg: String) = pkg in rules.wifiBlocked || pkg in rules.dataBlocked || pkg in rules.pauses
    val hold = { pkg: String -> if (pkg !in held) held[pkg] = isRestricted(pkg) }
    val onWifi = { pkg: String, b: Boolean -> hold(pkg); onWifi(pkg, b) }
    val onData = { pkg: String, b: Boolean -> hold(pkg); onData(pkg, b) }
    LaunchedEffect(query, filter, searching) { held.clear() }
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow {
            if (held.isEmpty()) emptySet() else listState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
        }.collect { visible ->
            // Lazy lists anchor on the first visible key, so moving an off-screen row shifts nothing in view.
            held.keys.filter { "r$it" !in visible && "a$it" !in visible && "p$it" !in visible }.forEach(held::remove)
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) held.clear() }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o); held.clear() }
    }
    // One O(n) pass, only when its inputs change. n = installed apps (hundreds); well under 1 ms.
    val heldNow = held.toMap()
    val (restricted, others) = remember(apps, query, filter, rules, pinned, searching, heldNow) {
        val q = query.trim().lowercase()
        // Pinned apps live only in their own section; search still finds them.
        val skip = if (searching) emptySet() else pinned.toHashSet()
        apps.orEmpty().filter { a ->
            if (a.pkg in skip) return@filter false
            val pass = when (filter) {
                AppFilter.User -> !a.isSystem
                AppFilter.System -> a.isSystem
                AppFilter.All -> true
            }
            pass && (q.isEmpty() || a.searchKey.contains(q))
        }.partition { heldNow[it.pkg] ?: isRestricted(it.pkg) }
    }

    BackHandler(enabled = searching) { searching = false; onQuery("") }

    // Long-press on any app opens its quick actions.
    var actionFor by remember { mutableStateOf<AppEntry?>(null) }
    actionFor?.let { app -> AppActionsSheet(app, rules, onOpenApp, onWifi, onData) { actionFor = null } }

    Page(header = {
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
            Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Close search", { searching = false; onQuery("") })
                SearchField(query, onQuery, "Search apps", Modifier.weight(1f).focusRequester(focus))
            }
        } else {
            HeaderBar("Apps") {
                IconBtn(Icons.Rounded.Search, "Search apps", { searching = true })
                FilterMenu(filter, onFilter)
            }
        }
    }) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        ) {
            if (!searching) {
                item(key = "health", contentType = "health") { HealthCard(onOpenSettings) }
                item(key = "controls", contentType = "controls") {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Section {
                            FirewallRow(firewall, rules, onFirewallToggle)
                            RowSeparator(66.dp)
                            ToggleRow(
                                "Lockdown", rules.lockdown, onLockdown, icon = Icons.Rounded.Lock,
                                description = if (rules.lockdown) "Every app is cut off except ${rules.lockdownAllow.size} allowed"
                                else "Cut every app off at once",
                            )
                            if (shizuku != ShizukuState.Ready) {
                                RowSeparator(66.dp)
                                ActionRow(
                                    "Unlock permission control", onOpenSettings,
                                    description = "Root or Shizuku · camera, storage, background and more",
                                    icon = Icons.Rounded.AdminPanelSettings, color = t.updateForeground,
                                )
                            }
                        }
                    }
                }
            }
            if (!searching && apps != null) {
                item(key = "new-apps", contentType = "new-apps") { NewAppsCard(repo, apps, rules, onOpenApp) }
                item(key = "pinned", contentType = "pinned") {
                    PinnedRow(repo, apps, rules, onOpenApp, onAction = { actionFor = it })
                }
            }
            if (apps == null) {
                item(key = "loading") { Box(Modifier.padding(12.dp)) { LoadingRows(6) } }
            }
            if (pinnedApps.isNotEmpty() && !searching) {
                item(key = "h-pinned", contentType = "header") {
                    SectionHeader("Pinned", pinnedApps.size, pinnedOpen) { pinnedOpen = !pinnedOpen }
                }
                if (pinnedOpen) appItems(pinnedApps, repo, rules, "p", onOpenApp, onWifi, onData) { actionFor = it }
            }
            if (restricted.isNotEmpty()) {
                item(key = "h-restricted", contentType = "header") {
                    SectionHeader("Restricted", restricted.size, restrictedOpen) { restrictedOpen = !restrictedOpen }
                }
                if (restrictedOpen) appItems(restricted, repo, rules, "r", onOpenApp, onWifi, onData) { actionFor = it }
            }
            if (apps != null) {
                item(key = "h-apps", contentType = "header") {
                    SectionHeader(filter.label, others.size, appsOpen) { appsOpen = !appsOpen }
                }
                if (appsOpen) appItems(others, repo, rules, "a", onOpenApp, onWifi, onData) { actionFor = it }
                if (restricted.isEmpty() && others.isEmpty()) {
                    item(key = "empty") {
                        Text("No apps match.", style = Type.sm, color = t.foregroundSecondary, modifier = Modifier.padding(20.dp))
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.appItems(
    list: List<AppEntry>, repo: AppRepository, rules: Rules, prefix: String,
    onOpen: (String) -> Unit, onWifi: (String, Boolean) -> Unit, onData: (String, Boolean) -> Unit,
    onLongPress: (AppEntry) -> Unit,
) = items(list, key = { prefix + it.pkg }, contentType = { "app" }) { app ->
    AppRow(
        repo, app,
        pausedUntil = rules.pauses[app.pkg],
        lockdown = if (rules.lockdown) app.pkg in rules.lockdownAllow else null,
        wifiBlocked = app.pkg in rules.wifiBlocked,
        dataBlocked = app.pkg in rules.dataBlocked,
        onOpen = onOpen, onWifi = onWifi, onData = onData, onLongPress = { onLongPress(app) },
    )
}

/** What's stopping protection right now, each with its fix. Nothing shows when all is well. */
@Composable
private fun HealthCard(onOpenSettings: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val issues by b00m.health.issues.collectAsStateWithLifecycle()
    // Settings changed outside the app (battery exemption, alarms) show up when Home comes back.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { b00m.health.recheck(); onPauseOrDispose {} }
    if (issues.isEmpty()) return
    val t = LocalTokens.current
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        issues.forEach { issue ->
            Notice(issue.title, issue.body, if (issue.urgent) Icons.Rounded.Warning else Icons.Rounded.Info,
                if (issue.urgent) t.warning else t.selected, if (issue.urgent) t.warningForeground else t.foreground,
                action = issue.action, onAction = { b00m.health.fix(context, issue, onOpenSettings) })
        }
    }
}

@Composable
private fun FilterMenu(filter: AppFilter, onFilter: (AppFilter) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val t = LocalTokens.current
    Box {
        IconBtn(Icons.Rounded.FilterList, "Filter: ${filter.label}", { open = true },
            tint = if (filter == AppFilter.User) t.foreground else t.primary)
        DropdownMenu(open, { open = false }, containerColor = t.groupedCard) {
            AppFilter.entries.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.label, style = Type.body, color = t.foreground) },
                    trailingIcon = { if (f == filter) Icon(Icons.Rounded.Check, null, tint = t.primary) },
                    onClick = { onFilter(f); open = false },
                )
            }
        }
    }
}

@Composable
private fun FirewallRow(state: FirewallUi, rules: Rules, onToggle: (Boolean) -> Unit) {
    val t = LocalTokens.current
    val count by FirewallService.blockingNow.collectAsStateWithLifecycle()
    val saved = remember(rules) { rules.restricted.size }
    val (subtitle, iconFg, iconBg) = when {
        state.enabled && state.active && count < 0 -> Triple("Lockdown · every app cut off", t.dangerForeground, t.danger)
        state.enabled && state.active -> Triple(
            when {
                saved == 0 -> "On · no apps blocked yet"
                count == saved -> "On · $count ${if (count == 1) "app" else "apps"} blocked"
                else -> "On · $count of $saved blocked here"
            }, t.successForeground, t.success,
        )
        state.enabled -> Triple("Starting…", t.foregroundSecondary, t.selected)
        saved > 0 -> Triple("Off · $saved ${if (saved == 1) "rule" else "rules"} paused", t.warningForeground, t.warning)
        else -> Triple("Off", t.foregroundSecondary, t.selected)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(state.enabled, role = Role.Switch, onValueChange = onToggle)
            .heightIn(min = Shape.row)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RowIcon(Icons.Rounded.Shield, iconFg, iconBg)
        Column(Modifier.weight(1f)) {
            Text("Firewall", style = Type.bodyMedium, color = t.foreground)
            Text(subtitle, style = Type.sm, color = if (state.enabled && state.active) iconFg else t.foregroundSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Switch(state.enabled, null, colors = switchColors())
    }
}

@Composable
fun switchColors() = LocalTokens.current.let { t ->
    SwitchDefaults.colors(
        checkedTrackColor = t.primary, checkedThumbColor = t.onPrimary,
        uncheckedTrackColor = t.switchTrackOff, uncheckedThumbColor = t.switchThumbOff,
        uncheckedBorderColor = Color.Transparent,
    )
}

/** Flat T3 row: icon, label, a status line that says what is blocked, and two one-tap toggles. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppRow(
    repo: AppRepository,
    app: AppEntry,
    pausedUntil: Long?,
    lockdown: Boolean?,
    wifiBlocked: Boolean,
    dataBlocked: Boolean,
    onOpen: (String) -> Unit,
    onWifi: (String, Boolean) -> Unit,
    onData: (String, Boolean) -> Unit,
    onLongPress: () -> Unit,
) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val (status, color) = when {
        lockdown == true -> "Allowed during Lockdown" to t.successForeground
        lockdown == false -> "Blocked by Lockdown" to t.dangerForeground
        pausedUntil != null -> "Paused until ${android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(pausedUntil))}" to t.dangerForeground
        wifiBlocked && dataBlocked -> "Wi-Fi and mobile data blocked" to t.dangerForeground
        wifiBlocked -> "Wi-Fi blocked" to t.dangerForeground
        dataBlocked -> "Mobile data blocked" to t.dangerForeground
        !app.enabled -> "Disabled" to t.warningForeground
        !app.usesInternet -> "No internet access" to t.foregroundSecondary
        else -> app.pkg to t.foregroundSecondary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .combinedClickable(onLongClickLabel = "Quick actions", onLongClick = onLongPress) { onOpen(app.pkg) }
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(repo, app.pkg, 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, style = Type.sm, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (pausedUntil == null && lockdown == null) {
            NetToggle(wifiBlocked, Icons.Rounded.Wifi, Icons.Rounded.WifiOff,
                if (wifiBlocked) "Allow ${app.label} on Wi-Fi" else "Block ${app.label} on Wi-Fi") { onWifi(app.pkg, !wifiBlocked) }
            NetToggle(dataBlocked, Icons.Rounded.SignalCellularAlt, Icons.Rounded.SignalCellularOff,
                if (dataBlocked) "Allow ${app.label} on mobile data" else "Block ${app.label} on mobile data") { onData(app.pkg, !dataBlocked) }
        }
    }
}

@Composable
private fun NetToggle(blocked: Boolean, on: ImageVector, off: ImageVector, label: String, onClick: () -> Unit) {
    val t = LocalTokens.current
    IconBtn(
        icon = if (blocked) off else on, contentDescription = label, onClick = onClick, size = 48.dp,
        tint = if (blocked) t.dangerForeground else t.iconMuted,
        bg = if (blocked) t.danger else Color.Transparent,
    )
}
