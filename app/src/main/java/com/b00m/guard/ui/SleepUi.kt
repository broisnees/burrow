package com.b00m.guard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.b00m.guard.B00mApp
import com.b00m.guard.data.Radio

private val Radio.icon get() = when (this) {
    Radio.Wifi -> Icons.Rounded.Wifi
    Radio.Data -> Icons.Rounded.SignalCellularAlt
    Radio.Bluetooth -> Icons.Rounded.Bluetooth
    Radio.Location -> Icons.Rounded.LocationOn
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
            else -> "${config.schedule.label()} · $radios"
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
    fun edit(f: (com.b00m.guard.data.SleepConfig) -> com.b00m.guard.data.SleepConfig) = b00m.sleep.update(f(config))

    Sheet(onDismiss, "Sleep mode", "Turns radios off overnight, then back on.") { close ->
        SheetGroup {
            ToggleRow("Sleep mode", config.enabled, { on -> edit { it.copy(enabled = on) } }, icon = Icons.Rounded.Bedtime,
                enabled = hasAccess, description = if (hasAccess) "Every night, on its own" else "Needs root or Shizuku")
            RowSeparator(66.dp)
            SheetRow("Hours", { picking = true }, config.schedule.label(), Icons.Rounded.Schedule)
        }
        Text("Turn off", style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(start = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Radio.entries.forEach { r ->
                val on = r in config.radios
                Column(
                    Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(18.dp))
                        .background(if (on) t.primary else t.groupedCard)
                        .toggleable(on, role = Role.Checkbox) { edit { c -> c.copy(radios = if (on) c.radios - r else c.radios + r) } },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    Icon(r.icon, null, tint = if (on) t.onPrimary else t.foreground, modifier = Modifier.size(24.dp))
                    Text(if (r == Radio.Data) "Data" else r.label, style = Type.footnote, color = if (on) t.onPrimary else t.foreground,
                        maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
        if (Radio.Data in config.radios) {
            Text("Calls and texts still work with data off.", style = Type.sm, color = t.foregroundSecondary,
                modifier = Modifier.padding(horizontal = 8.dp))
        }
        SheetGroup {
            ToggleRow("Wake when I unlock", config.wakeOnUnlock, { on -> edit { it.copy(wakeOnUnlock = on) } },
                icon = Icons.Rounded.LockOpen, description = "Unlocking brings it all back until morning")
        }
        if (asleep != null) SheetButton("Wake up now", { close { b00m.sleep.wakeNow() } })
        SheetButton("Done", { close() }, ButtonKind.Neutral)
    }
    if (picking) ScheduleSheet(config.schedule, title = "Sleep hours", subtitle = "Radios go off at the start and come back at the end.",
        canRemove = false, onPick = { s ->
        if (s == null) edit { it.copy(enabled = false) } else edit { it.copy(schedule = s, enabled = true) }
    }, onDismiss = { picking = false })
}
