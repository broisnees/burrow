package app.burrow.android.ui

import app.burrow.android.B00mApp
import app.burrow.android.data.FirewallEngine
import app.burrow.android.firewall.FirewallService
import app.burrow.android.shizuku.RootState

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.data.AppRepository
import app.burrow.android.firewall.AppBlocks
import app.burrow.android.firewall.BlockDest
import app.burrow.android.firewall.BlockEvent
import app.burrow.android.firewall.BlockLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ActivityView { Apps, Timeline }

/** A run of attempts by one app with no gap over [BURST_GAP_MS]: one row instead of dozens. */
private data class Burst(val key: Long, val pkg: String, val count: Int, val first: Long, val last: Long, val dests: Int, val sample: BlockEvent)

private const val BURST_GAP_MS = 15_000L
private const val COLLAPSED_DESTS = 3

/** Folds newest-first events into bursts. O(n) over at most 300 events. */
private fun bursts(events: List<BlockEvent>): List<Burst> {
    val out = ArrayList<Burst>()
    var i = 0
    while (i < events.size) {
        val head = events[i]
        val seen = HashSet<String>()
        var j = i
        var oldest = head.time
        while (j < events.size && events[j].pkg == head.pkg && oldest - events[j].time <= BURST_GAP_MS) {
            seen += "${events[j].host}:${events[j].port}"
            oldest = events[j].time
            j++
        }
        out += Burst(head.id, head.pkg, j - i, oldest, head.time, seen.size, head)
        i = j
    }
    return out
}

/** What the firewall blocked, grouped by app (default) or as a timeline of bursts. In memory only. */
@Composable
fun ActivityScreen(
    repo: AppRepository,
    firewallOn: Boolean,
    listState: LazyListState,
    onOpenApp: (String) -> Unit,
    onFirewallOn: () -> Unit,
) {
    val t = LocalTokens.current
    val stats by BlockLog.stats.collectAsStateWithLifecycle()
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as B00mApp
    val engine by app.prefs.engine.collectAsStateWithLifecycle()
    val ready by app.rootFirewall.log.ready.collectAsStateWithLifecycle()
    val active by FirewallService.active.collectAsStateWithLifecycle()
    val rules by app.prefs.rules.collectAsStateWithLifecycle()
    val rootOn = app.shell.root.collectAsStateWithLifecycle().value == RootState.Granted
    val status = when {
        !firewallOn -> "Turn on the firewall to log new attempts."
        !active -> "Waiting for the firewall to connect."
        engine == FirewallEngine.Root && !rootOn ->
            "Blocking works with Shizuku, but Android only shares blocked attempts with root or in VPN mode."
        engine == FirewallEngine.Root && !ready -> "Connecting to the root activity log…"
        !rules.lockdown && rules.restricted.isEmpty() -> "No active app blocks. Block Wi-Fi or data for an app to see its connection attempts."
        else -> "Listening for blocked connections. Open a restricted app on the network you blocked."
    }
    var view by persistedEnum("activity_view", ActivityView.Apps)
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val timeline = remember(stats.events) { bursts(stats.events) }
    val clock = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val short = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Page(header = {
        HeaderBar("Activity") {
            if (stats.total > 0) IconBtn(Icons.Rounded.DeleteSweep, "Clear activity", BlockLog::clear)
        }
    }) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
            item(key = "focus") {
                val apps by repo.apps.collectAsStateWithLifecycle()
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                    FocusPanel(apps, rules, firewallOn, onFirewallOn)
                }
            }
            item(key = "summary") {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Section {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${stats.total}", style = Type.title, color = t.foreground)
                            Text(
                                when {
                                    !firewallOn -> "The firewall is off, so nothing is being blocked"
                                    stats.apps.isEmpty() -> "blocked attempts this session"
                                    else -> "blocked attempts from ${stats.apps.size} ${if (stats.apps.size == 1) "app" else "apps"} this session"
                                },
                                style = Type.sm, color = t.foregroundSecondary,
                            )
                        }
                        if (!firewallOn) {
                            RowSeparator()
                            ActionRow("Turn on firewall", onFirewallOn, color = t.primary)
                        }
                    }
                }
            }
            if (stats.total == 0) {
                item(key = "empty") {
                    Text(
                        status,
                        style = Type.sm, color = t.foregroundSecondary, modifier = Modifier.padding(20.dp),
                    )
                }
                return@LazyColumn
            }
            item(key = "view") {
                Segmented(
                    listOf(ActivityView.Apps to "By app", ActivityView.Timeline to "Timeline"), view, { view = it },
                    Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                    icons = listOf(Icons.Rounded.Apps, Icons.Rounded.Schedule),
                )
            }
            when (view) {
                ActivityView.Apps -> items(stats.apps, key = { "app-" + it.pkg }, contentType = { "app" }) { a ->
                    AppCard(repo, a, expanded[a.pkg] == true, { expanded[a.pkg] = expanded[a.pkg] != true }, onOpenApp, short)
                }
                ActivityView.Timeline -> {
                    item(key = "h-time") { SectionHeader("Recent", timeline.size) }
                    items(timeline, key = { "b-" + it.key }, contentType = { "burst" }) { b ->
                        val label = repo.find(b.pkg)?.label ?: b.pkg
                        val detail = if (b.count == 1) b.sample.where()
                        else "${b.count} attempts · ${b.dests} ${if (b.dests == 1) "destination" else "destinations"}"
                        val time = if (b.count == 1 || b.first / 1000 == b.last / 1000) clock.format(Date(b.last))
                        else clock.format(Date(b.first)) + "\n– " + clock.format(Date(b.last))
                        EventRow(repo, b.pkg, label, detail, time, onOpenApp)
                    }
                }
            }
        }
    }
}

/** One app: total, last attempt, busiest destinations. Tap to show all of them. */
@Composable
private fun AppCard(
    repo: AppRepository, a: AppBlocks, open: Boolean, onToggle: () -> Unit, onOpen: (String) -> Unit, time: SimpleDateFormat,
) {
    val t = LocalTokens.current
    val label = repo.find(a.pkg)?.label ?: a.pkg
    val shown = if (open) a.dests else a.dests.take(COLLAPSED_DESTS)
    val rotation = if (open) 180f else 0f
    Column(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).fillMaxWidth()
            .background(t.groupedCard, RoundedCornerShape(Shape.group))
            .animateContentSize(spring(dampingRatio = 1f, stiffness = 700f)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClick = { onOpen(a.pkg) })
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AppIcon(repo, a.pkg, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Last tried ${time.format(Date(a.last))} · ${a.dests.size} ${if (a.dests.size == 1) "destination" else "destinations"}",
                    style = Type.sm, color = t.foregroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.background(t.danger, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text("${a.count}", style = Type.smMedium, color = t.dangerForeground)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.iconMuted, modifier = Modifier.size(20.dp))
        }
        shown.forEach { d ->
            RowSeparator(16.dp)
            DestRow(d, time)
        }
        if (a.dests.size > COLLAPSED_DESTS) {
            RowSeparator(16.dp)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (open) "Show fewer" else "Show all ${a.dests.size}", style = Type.smMedium, color = t.primary, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = t.primary,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation })
            }
        }
    }
}

@Composable
private fun DestRow(d: BlockDest, time: SimpleDateFormat) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(d.proto, style = Type.caption, color = t.foregroundSecondary,
            modifier = Modifier.background(t.selected, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        Text(if (d.proto == "DNS") d.host else "${d.host} :${d.port}", style = Type.sm, color = t.foreground,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("×${d.count}", style = Type.smMedium, color = t.foreground)
        Text(time.format(Date(d.last)), style = Type.caption, color = t.foregroundSecondary)
    }
}

private fun BlockEvent.where() = if (proto == "DNS") host else "$host:$port"

@Composable
private fun EventRow(repo: AppRepository, pkg: String, label: String, detail: String, trailing: String?, onOpen: (String) -> Unit) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { onOpen(pkg) }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(repo, pkg, 32.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Type.sm, color = t.dangerForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Text(trailing, style = Type.caption, color = t.foregroundSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}
