package app.burrow.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelfImprovement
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
import app.burrow.android.B00mApp
import app.burrow.android.data.AppEntry
import app.burrow.android.data.AppRepository
import app.burrow.android.data.Rules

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
    val history by b00m.usage.history.collectAsStateWithLifecycle()
    val week = remember(history) { history?.takeLast(7) }
    // Last ranking, saved, so the row is on screen in its final shape from the first frame.
    val ui = remember { b00m.getSharedPreferences("b00m_ui", android.content.Context.MODE_PRIVATE) }
    val cached = remember { ui.getString(KEY_FREQUENT, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty() }
    LaunchedEffect(Unit) {
        // The cached row is already on screen; refresh after startup instead of competing with it.
        if (cached.isNotEmpty()) kotlinx.coroutines.delay(1_200)
        if (usage == null) b00m.usage.refresh()
        if (history == null) b00m.usage.refreshHistory()
    }

    val byPkg = remember(apps) { apps.associateBy { it.pkg } }
    // Ranked by the week's screen time (the Wellbeing data) plus today, so the row is steady day to day.
    // Pinned apps have their own list section on Home, so they leave this row. O(apps used), once per change.
    val ranked = remember(usage, week) {
        // Wait for the week: ranking on today first, then the week, would reorder the row in front of the user.
        if (week == null && (cached.isNotEmpty() || usage == null)) return@remember null
        val score = HashMap<String, Long>()
        week.orEmpty().forEach { day -> day.apps.forEach { (pkg, ms) -> score.merge(pkg, ms, Long::plus) } }
        if (week == null) usage.orEmpty().forEach { (pkg, u) -> score.merge(pkg, u.foregroundMs, Long::plus) }
        score.entries.filter { it.value > 60_000 && it.key != "app.burrow.android" }.sortedByDescending { it.value }.map { it.key }
    }
    LaunchedEffect(ranked) {
        ranked?.take(FREQUENT_COUNT + 8)?.joinToString(",")?.let { ui.edit().putString(KEY_FREQUENT, it).apply() }
    }
    // Pinned apps have their own list section on Home, so they leave this row.
    val shown = remember(ranked, cached, byPkg, pinned) {
        val skip = pinned.toHashSet()
        (ranked ?: cached).asSequence().filter { it in byPkg && it !in skip }.take(FREQUENT_COUNT).mapNotNull(byPkg::get).toList()
    }
    if (shown.isEmpty()) return

    Column(Modifier.padding(top = 4.dp)) {
        SectionHeader(if (pinned.isEmpty()) "Frequent · long-press to pin" else "Frequent")
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            val gap = 8.dp
            val columns = tileColumns(maxWidth.value, LocalDensity.current.fontScale)
            val stride = (maxWidth + gap) / columns
            val pages = (shown.size + columns - 1) / columns
            val pager = rememberPagerState { pages }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(state = pager, pageSpacing = gap, modifier = Modifier.fillMaxWidth()) { page ->
                    val start = page * columns
                    val count = (shown.size - start).coerceIn(0, columns)
                    val inset = stride * (columns - count) / 2
                    Row(Modifier.fillMaxWidth().padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(count) { index ->
                            PinnedTile(repo, shown[start + index], rules, onOpen, onAction, Modifier.weight(1f))
                        }
                    }
                }
                if (pages > 7) {
                    Text("${pager.currentPage + 1} / $pages", style = Type.caption, color = t.foregroundSecondary,
                        modifier = Modifier.padding(top = 6.dp))
                } else if (pages > 1) {
                    Row(Modifier.padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(pages) { index ->
                            val selected = index == pager.currentPage
                            Box(Modifier.size(if (selected) 14.dp else 5.dp, 5.dp)
                                .background(if (selected) t.foregroundSecondary else t.border, CircleShape))
                        }
                    }
                }
            }
        }
    }
}

// Reserve room for a typical nine-character label at the current text scale.
private const val FREQUENT_COUNT = 9
private const val KEY_FREQUENT = "frequent"

internal fun tileColumns(widthDp: Float, fontScale: Float): Int {
    val minimum = 12f + 74f * fontScale.coerceAtLeast(1f)
    return ((widthDp + 8f) / (minimum + 8f)).toInt().coerceIn(1, 4)
}

private enum class TileState { Allowed, Blocked, Partial, Paused }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedTile(repo: AppRepository, app: AppEntry, rules: Rules, onOpen: (String) -> Unit, onAction: (AppEntry) -> Unit, modifier: Modifier) {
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
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(t.groupedCard)
            .combinedClickable(onLongClickLabel = "Quick actions", onLongClick = { onAction(app) }) { onOpen(app.pkg) }
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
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
        Spacer(Modifier.height(8.dp))
        Text(app.label, style = Type.footnote, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Spacer(Modifier.height(2.dp))
        Text(label, style = Type.caption, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            // Distracting: in Focus's list, so starting Focus cuts it too.
            val distracting = app.pkg in rules.focusApps
            QuickButton(Icons.Rounded.SelfImprovement, if (distracting) "In Focus" else "Focus",
                if (distracting) t.update else t.groupedCard, if (distracting) t.updateForeground else t.foreground, Modifier.weight(1f)) {
                b00m.prefs.setFocusApp(app.pkg, !distracting)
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
        Text(label, style = Type.smMedium, color = fg, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp))
    }
}
