package app.burrow.android.ui

import app.burrow.android.data.SleepConfig

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.B00mApp
import app.burrow.android.data.Bedtime
import app.burrow.android.data.Radio
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.FilterBAndW
import androidx.compose.material.icons.rounded.Lock

private val Radio.icon get() = when (this) {
    Radio.Wifi -> Icons.Rounded.Wifi
    Radio.Data -> Icons.Rounded.SignalCellularAlt
    Radio.Bluetooth -> Icons.Rounded.Bluetooth
    Radio.Location -> Icons.Rounded.LocationOn
}

private val Bedtime.icon get() = when (this) {
    Bedtime.Dnd -> Icons.Rounded.DoNotDisturbOn
    Bedtime.Grayscale -> Icons.Rounded.FilterBAndW
    Bedtime.Saver -> Icons.Rounded.BatterySaver
    Bedtime.Lock -> Icons.Rounded.Lock
}

/** Toggle chips that wrap: full labels, nothing truncated. Filled when on. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipGroup(items: List<T>, isOn: (T) -> Boolean, onToggle: (T, Boolean) -> Unit, look: (T) -> Pair<ImageVector, String>) {
    val t = LocalTokens.current
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val on = isOn(item)
            val (icon, label) = look(item)
            Row(
                Modifier.height(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (on) t.primary else t.groupedCard)
                    .toggleable(on, role = Role.Checkbox) { onToggle(item, on) }
                    .padding(start = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(icon, null, tint = if (on) t.onPrimary else t.foregroundSecondary, modifier = Modifier.size(18.dp))
                Text(label, style = Type.smMedium, color = if (on) t.onPrimary else t.foreground, maxLines = 1)
            }
        }
    }
}

/** Settings row for Sleep mode: what it does tonight, opens the editor. */
@Composable
fun SleepModeRow(hasAccess: Boolean) {
    val b00m = LocalContext.current.applicationContext as B00mApp
    val config by b00m.sleep.config.collectAsStateWithLifecycle()
    val asleep by b00m.sleep.asleep.collectAsStateWithLifecycle()
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    val radios = config.radios.sortedBy { it.ordinal }.joinToString(", ") { it.label }
    ActionRow(
        "Sleep mode", { open = true }, icon = Icons.Rounded.Bedtime,
        color = if (asleep != null) t.primary else t.foreground,
        description = when {
            asleep != null -> "Sleeping now · ${radios.ifEmpty { "nothing" }} off"
            !config.enabled -> "Turn Wi-Fi, data and Bluetooth off at night"
            !hasAccess -> "Needs root or Shizuku"
            else -> "${config.schedule.label()} · " + (config.radios.sortedBy { it.ordinal }.map { it.label } +
                config.bedtime.sortedBy { it.ordinal }.map { it.label }).joinToString(", ")
        },
    )
    if (open) SleepSheet(hasAccess) { open = false }
}

@Composable
private fun SleepSheet(hasAccess: Boolean, onDismiss: () -> Unit) {
    val b00m = LocalContext.current.applicationContext as B00mApp
    val config by b00m.sleep.config.collectAsStateWithLifecycle()
    val asleep by b00m.sleep.asleep.collectAsStateWithLifecycle()
    val t = LocalTokens.current
    var picking by remember { mutableStateOf(false) }
    fun edit(f: (SleepConfig) -> SleepConfig) = b00m.sleep.update(f(config))

    Sheet(onDismiss, "Sleep mode", "Quiets the phone overnight, then brings it back.") { close ->
        SheetGroup {
            ToggleRow("Sleep mode", config.enabled, { on -> edit { it.copy(enabled = on) } }, icon = Icons.Rounded.Bedtime,
                enabled = hasAccess, description = if (hasAccess) null else "Needs root or Shizuku")
            RowSeparator(66.dp)
            SheetRow("Hours", { picking = true }, config.schedule.label(), Icons.Rounded.Schedule)
        }
        Text("Turn off", style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(start = 8.dp))
        ChipGroup(Radio.entries, { it in config.radios }, { r, on -> edit { c -> c.copy(radios = if (on) c.radios - r else c.radios + r) } }) { r ->
            r.icon to r.label
        }
        Spacer(Modifier.height(4.dp))
        Text("Also", style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(start = 8.dp))
        ChipGroup(Bedtime.entries, { it in config.bedtime }, { b, on -> edit { c -> c.copy(bedtime = if (on) c.bedtime - b else c.bedtime + b) } }) { b ->
            b.icon to b.label
        }
        Spacer(Modifier.height(4.dp))
        SheetGroup {
            ToggleRow("Wake when I unlock", config.wakeOnUnlock, { on -> edit { it.copy(wakeOnUnlock = on) } },
                icon = Icons.Rounded.LockOpen, description = "Ends sleep for the night")
        }
        if (asleep != null) SheetButton("Wake up now", { close { b00m.sleep.wakeNow() } })
        SheetButton("Done", { close() }, ButtonKind.Neutral)
    }
    if (picking) ScheduleSheet(config.schedule, title = "Sleep hours", subtitle = "Radios go off at the start and come back at the end.",
        canRemove = false, onPick = { s ->
        if (s == null) edit { it.copy(enabled = false) } else edit { it.copy(schedule = s, enabled = true) }
    }, onDismiss = { picking = false })
}
