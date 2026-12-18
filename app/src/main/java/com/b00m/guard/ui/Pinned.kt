package com.b00m.guard.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.b00m.guard.B00mApp
import com.b00m.guard.data.AppEntry
import com.b00m.guard.data.AppRepository
import com.b00m.guard.data.Rules

/**
 * Pinned apps: big tiles at the top of Home for the apps the user changes most. With nothing pinned
 * it suggests today's most used apps, so the row is useful from the first launch.
 */
@Composable
fun PinnedRow(repo: AppRepository, apps: List<AppEntry>, rules: Rules, onOpen: (String) -> Unit, onAction: (AppEntry) -> Unit) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    val pinned by b00m.prefs.pinned.collectAsStateWithLifecycle()
    val usage by b00m.usage.today.collectAsStateWithLifecycle()
    LaunchedEffect(pinned.isEmpty()) { if (pinned.isEmpty() && usage == null) b00m.usage.refresh() }

    val byPkg = remember(apps) { apps.associateBy { it.pkg } }
    val pinnedApps = remember(pinned, byPkg) { pinned.asReversed().mapNotNull(byPkg::get) }
    val frequent = remember(pinnedApps.isEmpty(), usage, byPkg) {
        if (pinnedApps.isNotEmpty()) emptyList()
        else usage.orEmpty().entries.asSequence()
            .filter { (pkg, u) -> u.foregroundMs > 60_000 && pkg in byPkg && pkg != "com.b00m.guard" }
            .sortedByDescending { it.value.foregroundMs }.take(8).mapNotNull { byPkg[it.key] }.toList()
    }
    val shown = pinnedApps.ifEmpty { frequent }
    if (shown.isEmpty()) return

    Column(Modifier.padding(top = 4.dp)) {
        SectionHeader(if (pinnedApps.isEmpty()) "Frequent · long-press to pin" else "Pinned", pinnedApps.size.takeIf { it > 0 })
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.pkg }) { app -> PinnedTile(repo, app, rules, onOpen, onAction) }
        }
    }
}

private enum class TileState { Allowed, Blocked, Partial, Paused }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedTile(repo: AppRepository, app: AppEntry, rules: Rules, onOpen: (String) -> Unit, onAction: (AppEntry) -> Unit) {
    val t = LocalTokens.current
    val wifi = app.pkg in rules.wifiBlocked
    val data = app.pkg in rules.dataBlocked
    val state = when {
        app.pkg in rules.pauses -> TileState.Paused
        wifi && data -> TileState.Blocked
        wifi || data -> TileState.Partial
        else -> TileState.Allowed
    }
    val (label, color) = when (state) {
        TileState.Paused -> "Paused" to t.dangerForeground
        TileState.Blocked -> "Blocked" to t.dangerForeground
        TileState.Partial -> (if (wifi) "No Wi-Fi" else "No data") to t.warningForeground
        TileState.Allowed -> "Online" to t.foregroundSecondary
    }
    Column(
        Modifier
            .width(88.dp)
            .background(t.groupedCard, RoundedCornerShape(22.dp))
            .combinedClickable(onLongClickLabel = "Quick actions", onLongClick = { onAction(app) }) { onOpen(app.pkg) }
            .padding(top = 14.dp, bottom = 12.dp, start = 6.dp, end = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            AppIcon(repo, app.pkg, 44.dp)
            if (state != TileState.Allowed) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(18.dp)
                        .background(color, CircleShape).border(2.dp, t.groupedCard, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state == TileState.Paused) Icon(Icons.Rounded.Pause, null, tint = Color.White, modifier = Modifier.size(11.dp))
                }
            }
        }
        Text(app.label, style = Type.footnote, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(label, style = Type.caption, color = color, maxLines = 1)
    }
}

/** Quick actions for one app, from a long-press anywhere on Home. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppActionsSheet(
    app: AppEntry,
    rules: Rules,
    onOpen: (String) -> Unit,
    onWifi: (String, Boolean) -> Unit,
    onData: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    val pinned by b00m.prefs.pinned.collectAsStateWithLifecycle()
    val isPinned = app.pkg in pinned
    val paused = rules.pauses[app.pkg]
    Sheet(onDismiss, app.label, app.pkg) { close ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val wifiOff = app.pkg in rules.wifiBlocked
            val dataOff = app.pkg in rules.dataBlocked
            QuickButton(Icons.Rounded.PushPin, if (isPinned) "Pinned" else "Pin",
                if (isPinned) t.update else t.groupedCard, if (isPinned) t.updateForeground else t.foreground, Modifier.weight(1f)) {
                close { b00m.prefs.setPinned(app.pkg, !isPinned) }
            }
            QuickButton(Icons.Rounded.Wifi, if (wifiOff) "Wi-Fi off" else "Wi-Fi",
                if (wifiOff) t.danger else t.groupedCard, if (wifiOff) t.dangerForeground else t.foreground, Modifier.weight(1f)) {
                onWifi(app.pkg, !wifiOff)
            }
            QuickButton(Icons.Rounded.SignalCellularAlt, if (dataOff) "Data off" else "Data",
                if (dataOff) t.danger else t.groupedCard, if (dataOff) t.dangerForeground else t.foreground, Modifier.weight(1f)) {
                onData(app.pkg, !dataOff)
            }
        }
        SheetGroup {
            if (paused != null) {
                SheetRow("Resume internet", { close { b00m.prefs.pause(app.pkg, null) } }, icon = Icons.Rounded.PlayArrow, color = t.primary)
            } else {
                SheetRow("Pause internet for 15 minutes", { close { b00m.prefs.pause(app.pkg, 15) } }, icon = Icons.Rounded.Timer)
                RowSeparator(66.dp)
                SheetRow("Pause internet for 1 hour", { close { b00m.prefs.pause(app.pkg, 60) } }, icon = Icons.Rounded.Timer)
            }
            RowSeparator(66.dp)
            SheetRow("Open app settings", { close { onOpen(app.pkg) } }, icon = Icons.AutoMirrored.Rounded.OpenInNew)
        }
    }
}

/** Big square toggle: the colour says the state (blue pinned, red blocked). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .background(bg, RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
        Text(label, style = Type.smMedium, color = fg, maxLines = 1)
    }
}
