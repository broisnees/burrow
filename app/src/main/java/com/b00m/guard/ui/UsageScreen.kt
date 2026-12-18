package com.b00m.guard.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.rounded.PublicOff
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.b00m.guard.B00mApp
import com.b00m.guard.data.AppEntry
import com.b00m.guard.data.AppUsage
import com.b00m.guard.data.Rules
import com.b00m.guard.data.formatBytes
import com.b00m.guard.data.formatDuration
import kotlinx.coroutines.launch

/** Digital wellbeing: today's screen time and data per app, limits and Focus mode. */
@Composable
fun UsageScreen(
    apps: List<AppEntry>?,
    rules: Rules,
    firewallOn: Boolean,
    accessReady: Boolean,
    listState: LazyListState,
    onOpenApp: (String) -> Unit,
    onFirewallOn: () -> Unit,
) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val scope = rememberCoroutineScope()
    val usage by b00m.usage.today.collectAsStateWithLifecycle()
    val history by b00m.usage.history.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(tick) {
        val job = scope.launch { b00m.usage.refresh(); b00m.usage.refreshHistory() }
        onPauseOrDispose { job.cancel() }
    }
    var metric by persistedEnum("usage_metric", Metric.Time)
    var range by persistedEnum("usage_range", Range.Week)
    // Bars for the chosen range: days for 7 and 30, weeks for 3 months. Recomputed only when data or range change.
    val periods = remember(history, range) { history?.let { periodsOf(it, range) } }
    var sel by rememberSaveable(range) { mutableIntStateOf(Int.MAX_VALUE) }
    val selIndex = periods?.let { sel.coerceIn(0, it.lastIndex) } ?: 0
    val selected = periods?.getOrNull(selIndex)
    val isCurrent = periods != null && selIndex == periods.lastIndex

    val byPkg = remember(apps) { apps.orEmpty().associateBy { it.pkg } }
    // Rows for the selected bar. The current day uses the live numbers, which are fresher than the history pass.
    val ranked = remember(usage, selected, metric, byPkg, range) {
        val live = isCurrent && range != Range.Quarter
        val times = selected?.apps.orEmpty()
        val bytes: Map<String, Long> = if (live) usage.orEmpty().mapValues { it.value.totalBytes } else selected?.appBytes.orEmpty()
        (times.keys + bytes.keys).filter { it in byPkg }
            .map { it to AppUsage(times[it] ?: 0, bytes[it] ?: 0, 0) }
            .filter { (_, u) -> u.foregroundMs > 30_000 || u.totalBytes > 1_000_000 }
            .sortedByDescending { (_, u) -> if (metric == Metric.Data) u.totalBytes else u.foregroundMs }
    }
    val focusing = rules.focusApps.isNotEmpty() && rules.focusApps.all { it in rules.pauses }
    val focusEnd = rules.focusApps.mapNotNull { rules.pauses[it] }.maxOrNull()

    var choosing by remember { mutableStateOf(false) }
    if (choosing) FocusAppsSheet(apps.orEmpty(), usage, rules.focusApps) { choosing = false }

    Page(header = {
        HeaderBar("Usage") {
            IconBtn(Icons.Rounded.Refresh, "Refresh", { tick++ })
        }
    }) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
            if (usage == null) {
                item(key = "access") {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Section(footer = "Android keeps these numbers already. Burrow only reads them, on this phone.") {
                            RowLayout(Modifier, "Allow usage access",
                                description = "Needed for screen time, data per app and daily limits",
                                icon = { RowIcon(Icons.Rounded.BarChart) }) {}
                            RowSeparator(66.dp)
                            ActionRow(if (accessReady) "Allow with root or Shizuku" else "Open Usage access settings", color = t.primary, onClick = {
                                if (accessReady) scope.launch { b00m.system.grantUsageAccess(); b00m.usage.refresh() }
                                else runCatching {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            })
                        }
                    }
                }
                return@LazyColumn
            }
            item(key = "metric") {
                Segmented(listOf(Metric.Time to "Screen time", Metric.Data to "Data"), metric, { metric = it },
                    Modifier.padding(horizontal = 12.dp), icons = listOf(Icons.Rounded.HourglassBottom, Icons.Rounded.DataUsage))
            }
            item(key = "range") {
                Segmented(listOf(Range.Week to Range.Week.label, Range.Month to Range.Month.label, Range.Quarter to Range.Quarter.label),
                    range, { range = it }, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
            }
            item(key = "chart") {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                    HistoryCard(periods, selIndex, { sel = it }, metric, range, byPkg)
                }
            }
            if (selected != null && periods != null) item(key = "stats") {
                // Per day over finished periods, the same ones the chart's average line uses.
                val time = metric == Metric.Time
                val counted = periods.dropLast(1).filter { if (time) it.recordedDays == it.days && it.foregroundMs > 0 else it.totalBytes > 0 }
                val days = counted.sumOf { it.days }
                val avg = if (days == 0) null else counted.sumOf { if (time) it.foregroundMs else it.totalBytes } / days
                val top = (if (metric == Metric.Data) selected.appBytes else selected.apps).entries.filter { it.key in byPkg }.maxByOrNull { it.value }
                Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Unlocks", if (selected.recordedDays > 0) "${selected.unlocks}" else "–", Icons.Rounded.LockOpen, Modifier.weight(1f))
                    StatTile("Daily average", avg?.let { if (time) formatDuration(it) else formatBytes(it) } ?: "–", Icons.Rounded.Insights, Modifier.weight(1f))
                    StatTile(if (metric == Metric.Data) "Most data" else "Most used", top?.let { byPkg[it.key]?.label } ?: "–", Icons.Rounded.Star, Modifier.weight(1f),
                        app = top?.key)
                }
            }
            val hours = selected?.hours
            if (hours != null && selected.foregroundMs > 0) item(key = "hours") {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                    Section(title = "Through the day") {
                        val peak = hours.indices.maxByOrNull { hours[it] } ?: 0
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Busiest around ${hourLabel(peak)} · ${formatDuration(hours[peak])}", style = Type.sm, color = t.foregroundSecondary)
                            HourChart(hours, "Screen time per hour")
                        }
                    }
                }
            }
            item(key = "focus") {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                    FocusCard(
                        rules = rules, focusing = focusing, focusEnd = focusEnd, firewallOn = firewallOn,
                        onChoose = { choosing = true },
                        onStart = { m -> if (!firewallOn) onFirewallOn(); b00m.prefs.focus(m) },
                        onEnd = { b00m.prefs.focus(null) },
                    )
                }
            }
            item(key = "h-apps") {
                SectionHeader(selected?.let { periodTitle(it, isCurrent, long = true) } ?: "Apps", ranked.size)
            }
            if (selected != null && metric == Metric.Time && selected.recordedDays < selected.days) item(key = "time-note") {
                Text("Android had already cleared screen time for ${if (selected.days == 1) "this day" else "some of these days"}. Burrow saves every day from now on, so this fills in over time.",
                    style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            items(ranked, key = { it.first }) { (pkg, u) ->
                val app = byPkg.getValue(pkg)
                val limit = rules.limits[pkg]
                val (note, color) = when {
                    pkg in rules.limitBlocked -> "Limit reached" to t.dangerForeground
                    limit?.minutes != null -> "Limit ${formatDuration(limit.minutes * 60_000L)}" to t.foregroundSecondary
                    limit?.megabytes != null -> "Limit ${limit.megabytes} MB" to t.foregroundSecondary
                    else -> null to t.foregroundSecondary
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onOpenApp(pkg) }.padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AppIcon(b00m.apps, pkg, 36.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                if (metric == Metric.Data) formatDuration(u.foregroundMs).takeIf { u.foregroundMs > 0 }
                                else formatBytes(u.totalBytes).takeIf { u.totalBytes > 0 }, note,
                            ).joinToString(" · "),
                            style = Type.sm, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(if (metric == Metric.Data) formatBytes(u.totalBytes) else formatDuration(u.foregroundMs),
                        style = Type.smMedium, color = t.foreground, textAlign = TextAlign.End)
                }
            }
        }
    }
}

/** Focus: pick distracting apps, then cut their internet for a while. Shows a live countdown while on. */
@Composable
private fun FocusCard(
    rules: Rules, focusing: Boolean, focusEnd: Long?, firewallOn: Boolean,
    onChoose: () -> Unit, onStart: (Int) -> Unit, onEnd: () -> Unit,
) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val count = rules.focusApps.size
    val now by produceState(System.currentTimeMillis(), focusing, focusEnd) {
        while (focusing) { value = System.currentTimeMillis(); delay(1_000) }
    }
    Column(
        Modifier.fillMaxWidth().background(if (focusing) t.update else t.groupedCard, RoundedCornerShape(Shape.group)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(Icons.Rounded.SelfImprovement, if (focusing) t.onPrimary else t.primary, if (focusing) t.primary else t.update, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(if (focusing) "Focusing" else "Focus", style = Type.bodyMedium, color = t.foreground)
                Text(
                    when {
                        focusing && focusEnd != null -> "until " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(focusEnd))
                        count == 0 -> "Pick the apps that distract you"
                        else -> "Cuts the internet of $count ${if (count == 1) "app" else "apps"}"
                    },
                    style = Type.sm, color = t.foregroundSecondary,
                )
            }
            if (focusing && focusEnd != null) {
                val left = (focusEnd - now).coerceAtLeast(0) / 1000
                Text(
                    if (left >= 3600) "%d:%02d:%02d".format(left / 3600, left / 60 % 60, left % 60) else "%d:%02d".format(left / 60, left % 60),
                    style = Type.heading, color = t.updateForeground,
                )
            }
        }
        // Who gets cut: up to six icons, tap to edit.
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled = !focusing, onClick = onChoose)
                .background(if (focusing) Color.Transparent else t.selected.copy(alpha = 0.5f)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (count == 0) {
                Icon(Icons.Rounded.Add, null, tint = t.primary, modifier = Modifier.size(20.dp))
                Text("Choose apps", style = Type.smMedium, color = t.primary, modifier = Modifier.weight(1f))
            } else {
                rules.focusApps.take(6).forEach { AppIcon(b00m.apps, it, 28.dp) }
                if (count > 6) Text("+${count - 6}", style = Type.smMedium, color = t.foregroundSecondary)
                Spacer(Modifier.weight(1f))
                if (!focusing) Text("Edit", style = Type.smMedium, color = t.primary)
            }
        }
        FocusStyleRow(focusing)
        if (focusing) {
            SheetButton("End focus", onEnd, ButtonKind.Neutral)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(25 to "25 min", 60 to "1 hour", 120 to "2 hours").forEach { (m, label) ->
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .background(if (count > 0) t.primary else t.selected, CircleShape)
                            .clickable(role = Role.Button) { if (count > 0) onStart(m) else onChoose() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = Type.smMedium, color = if (count > 0) t.onPrimary else t.foregroundSecondary, maxLines = 1)
                    }
                }
            }
            if (count > 0 && !firewallOn) {
                Text("Starting Focus turns on the firewall.", style = Type.footnote, color = t.foregroundSecondary)
            }
        }
    }
}

/** Multi-select of user apps, most used first, so the likely distractions are on top. */
@Composable
private fun FocusAppsSheet(apps: List<AppEntry>, usage: Map<String, AppUsage>?, chosen: Set<String>, onDismiss: () -> Unit) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    val list = remember(apps, usage) {
        apps.filter { !it.isSystem || (usage?.get(it.pkg)?.foregroundMs ?: 0) > 60_000 }
            .sortedWith(compareByDescending<AppEntry> { usage?.get(it.pkg)?.foregroundMs ?: 0L }.thenBy { it.label.lowercase() })
    }
    Sheet(onDismiss, "Distracting apps", "Focus cuts their internet. Most used today come first.", scrollable = false) { close ->
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(list, key = { it.pkg }) { app ->
                val on = app.pkg in chosen
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp))
                        .toggleable(on, role = Role.Checkbox) { b00m.prefs.setFocusApp(app.pkg, it) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AppIcon(b00m.apps, app.pkg, 36.dp)
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        usage?.get(app.pkg)?.takeIf { it.foregroundMs > 0 }?.let {
                            Text(formatDuration(it.foregroundMs) + " today", style = Type.sm, color = t.foregroundSecondary)
                        }
                    }
                    SelectMark(on)
                }
            }
        }
        SheetButton("Done", { close() })
    }
}

enum class Metric { Time, Data }

private fun dayName(start: Long, long: Boolean = false): String =
    java.text.SimpleDateFormat(if (long) "EEEE, d MMM" else "EEE", java.util.Locale.getDefault()).format(java.util.Date(start))

private fun hourLabel(h: Int) = when {
    h == 0 -> "12 AM"
    h < 12 -> "$h AM"
    h == 12 -> "12 PM"
    else -> "${h - 12} PM"
}

/** Range switch for the history card: days for 7 and 30, weeks for 3 months. */
enum class Range(val label: String) { Week("7 days"), Month("30 days"), Quarter("3 months") }

/** One bar: a day, or a week in the 3-month view. [hours] only for single days. */
@androidx.compose.runtime.Immutable
data class Period(
    val start: Long, val days: Int, val recordedDays: Int, val foregroundMs: Long, val wifiBytes: Long, val mobileBytes: Long,
    val unlocks: Int, val hours: List<Long>?, val apps: Map<String, Long>, val appBytes: Map<String, Long>,
) {
    val totalBytes get() = wifiBytes + mobileBytes
}

private fun periodsOf(history: List<com.b00m.guard.data.DayUsage>, range: Range): List<Period> {
    fun of(days: List<com.b00m.guard.data.DayUsage>): Period {
        val apps = HashMap<String, Long>()
        val bytes = HashMap<String, Long>()
        days.forEach { d -> d.apps.forEach { (k, v) -> apps.merge(k, v, Long::plus) }; d.appBytes.forEach { (k, v) -> bytes.merge(k, v, Long::plus) } }
        return Period(
            days.first().start, days.size, days.count { it.recorded }, days.sumOf { it.foregroundMs }, days.sumOf { it.wifiBytes },
            days.sumOf { it.mobileBytes }, days.sumOf { it.unlocks }, days.singleOrNull()?.hours, apps, bytes,
        )
    }
    return when (range) {
        Range.Week -> history.takeLast(7).map { of(listOf(it)) }
        Range.Month -> history.takeLast(30).map { of(listOf(it)) }
        // 13 weeks, the last one ending today.
        Range.Quarter -> history.takeLast(91).reversed().chunked(7).map { of(it.reversed()) }.reversed()
    }
}

private val shortDate get() = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault())

private fun periodTitle(p: Period, current: Boolean, long: Boolean = false): String = when {
    p.days == 1 && current -> "Today"
    p.days == 1 -> dayName(p.start, long)
    current -> "This week"
    else -> "Week of " + shortDate.format(java.util.Date(p.start))
}

@Composable
private fun HistoryCard(periods: List<Period>?, sel: Int, onSelect: (Int) -> Unit, metric: Metric, range: Range, byPkg: Map<String, AppEntry>) {
    val t = LocalTokens.current
    Section {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (periods == null || periods.isEmpty()) {
                Text("Loading your history…", style = Type.sm, color = t.foregroundSecondary)
                Box(Modifier.fillMaxWidth().height(172.dp))
                return@Column
            }
            val p = periods[sel]
            val current = sel == periods.lastIndex
            val time = metric == Metric.Time
            val value: (Period) -> Long = { if (time) it.foregroundMs else it.totalBytes }
            val fmt: (Long) -> String = { if (time) formatDuration(it) else formatBytes(it) }
            // Average over finished bars that have data; the running day or week would drag it down.
            val past = periods.dropLast(1).filter { (!time || it.recordedDays == it.days) && value(it) > 0 }.map(value)
            val avg = if (past.isEmpty()) null else past.sum() / past.size
            val unit = if (range == Range.Quarter) "weekly" else "daily"
            Text(periodTitle(p, current, long = true), style = Type.footnote, color = t.foregroundSecondary)
            Text(if (time && p.recordedDays == 0) "Not recorded" else fmt(value(p)), style = Type.title, color = t.foreground)
            val compare = avg?.takeIf { it > 0 && !(time && p.recordedDays == 0) && !current }?.let { a ->
                val pct = ((value(p) - a) * 100 / a).toInt()
                when {
                    pct > 5 -> "$pct% above your $unit average" to t.warningForeground
                    pct < -5 -> "${-pct}% below your $unit average" to t.successForeground
                    else -> "About your $unit average" to t.foregroundSecondary
                }
            } ?: avg?.takeIf { current }?.let { "Your $unit average is ${fmt(it)}" to t.foregroundSecondary }
            if (!time) Text("Wi-Fi ${formatBytes(p.wifiBytes)} · mobile ${formatBytes(p.mobileBytes)}", style = Type.sm, color = t.foregroundSecondary)
            if (compare != null) Text(compare.first, style = Type.smMedium, color = compare.second)
            Spacer(Modifier.height(12.dp))
            val labels = periods.mapIndexed { i, it ->
                when (range) {
                    Range.Week -> if (i == periods.lastIndex) "Today" else dayName(it.start)
                    // Every 7th day / 4th week, counted back from today so the newest bar is labeled.
                    Range.Month -> if ((periods.lastIndex - i) % 7 == 0) shortDate.format(java.util.Date(it.start)) else ""
                    Range.Quarter -> if ((periods.lastIndex - i) % 4 == 0) shortDate.format(java.util.Date(it.start)) else ""
                }
            }
            WeekChart(
                values = periods.map { value(it).toFloat() },
                labels = labels,
                selected = sel, onSelect = onSelect, average = avg?.toFloat(),
                description = "${range.label}, " + periods.joinToString { "${periodTitle(it, false)} ${fmt(value(it))}" },
            )
            val parts = (if (time) p.apps else p.appBytes).entries.filter { it.key in byPkg }.sortedByDescending { it.value }
                .map { byPkg.getValue(it.key).label to it.value }
            if (parts.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                ShareBar(parts, if (time) p.foregroundMs else parts.sumOf { it.second }, fmt)
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, app: String? = null) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    Column(
        modifier.background(t.groupedCard, RoundedCornerShape(22.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (app != null) AppIcon(b00m.apps, app, 28.dp) else Icon(icon, null, tint = t.primary, modifier = Modifier.size(28.dp))
        Column {
            Text(value, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = Type.caption, color = t.foregroundSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "While focusing": cut internet only, or also pause or hide the apps. Changes apply to a running Focus too. */
@Composable
private fun FocusStyleRow(focusing: Boolean) {
    val t = LocalTokens.current
    val b00m = LocalContext.current.applicationContext as B00mApp
    val style by b00m.focusLock.style.collectAsStateWithLifecycle()
    val root by b00m.shell.root.collectAsStateWithLifecycle()
    val access = b00m.shell.ready
    var open by remember { mutableStateOf(false) }
    val label = when (style) {
        com.b00m.guard.data.FocusStyle.Internet -> "Cut internet"
        com.b00m.guard.data.FocusStyle.Pause -> "Cut internet and pause apps"
        com.b00m.guard.data.FocusStyle.Hide -> "Cut internet and hide apps"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { open = true }
            .background(t.selected.copy(alpha = if (focusing) 0.25f else 0.5f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.SelfImprovement, null, tint = t.foregroundSecondary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text("While focusing", style = Type.caption, color = t.foregroundSecondary)
            Text(label, style = Type.smMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Change", style = Type.smMedium, color = t.primary)
    }
    if (open) ChoiceSheet(
        "While focusing",
        listOf(
            Choice(com.b00m.guard.data.FocusStyle.Internet, "Cut internet", "Apps open, but can't load anything.", Icons.Rounded.PublicOff),
            Choice(com.b00m.guard.data.FocusStyle.Pause, "Pause apps",
                if (access) "Icons turn grey and the apps won't open until Focus ends. Notifications wait too." else "Needs root or Shizuku.",
                Icons.Rounded.PauseCircle),
            Choice(com.b00m.guard.data.FocusStyle.Hide, "Hide apps",
                if (root == com.b00m.guard.shizuku.RootState.Granted) "Gone from your home screen and app drawer until Focus ends. Some launchers put the icon back in the app drawer, not its old home screen spot."
                else "Needs root. With Shizuku, apps are paused instead.",
                Icons.Rounded.VisibilityOff),
        ),
        style,
        { s ->
            if (s != com.b00m.guard.data.FocusStyle.Internet && !access) return@ChoiceSheet
            b00m.focusLock.setStyle(s)
        },
        { open = false },
        subtitle = "Burrow always brings the apps back when Focus ends.",
    )
}
