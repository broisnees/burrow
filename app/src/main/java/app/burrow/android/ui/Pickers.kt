package app.burrow.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.burrow.android.data.Schedule
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

private val PRESETS = listOf(
    Choice(Schedule(23 * 60, 7 * 60), "Night", "23:00–07:00 · every day", Icons.Rounded.Bedtime),
    Choice(Schedule(9 * 60, 17 * 60, Schedule.WEEKDAYS), "Work", "09:00–17:00 · Mon–Fri", Icons.Rounded.Work),
    Choice(Schedule(8 * 60, 15 * 60, Schedule.WEEKDAYS), "School", "08:00–15:00 · Mon–Fri", Icons.Rounded.School),
    Choice(Schedule(18 * 60, 23 * 60), "Evenings", "18:00–23:00 · every day", Icons.Rounded.WbTwilight),
)

/** Pick a block window: presets first (one tap), custom hours and days on demand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSheet(
    current: Schedule?, onPick: (Schedule?) -> Unit, onDismiss: () -> Unit,
    title: String = "Block schedule",
    subtitle: String = "No internet for this app during these hours.",
    canRemove: Boolean = true,
) {
    val t = LocalTokens.current
    val isPreset = current == null || PRESETS.any { it.value == current }
    var custom by remember { mutableStateOf(false) }
    // Wheels step by 5 minutes; round a stored odd minute to the nearest step.
    fun step(v: Int) = ((v + 2) / 5 * 5) % (24 * 60)
    var start by remember { mutableIntStateOf(step(current?.start ?: 22 * 60)) }
    var end by remember { mutableIntStateOf(step(current?.end ?: 7 * 60)) }
    var days by remember { mutableIntStateOf(current?.days ?: Schedule.ALL_DAYS) }

    Sheet(onDismiss, title, subtitle) { close ->
        AnimatedContent(custom, transitionSpec = { fadeIn(spring(stiffness = 900f)) togetherWith fadeOut(spring(stiffness = 900f)) }, label = "schedule") { editing ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!editing) {
                    SheetGroup {
                        PRESETS.forEachIndexed { i, o ->
                            if (i > 0) RowSeparator(66.dp)
                            SheetRow(o.label, { close { onPick(o.value) } }, o.description, o.icon, selected = o.value == current)
                        }
                        RowSeparator(66.dp)
                        SheetRow("Custom hours", { custom = true },
                            if (!isPreset && current != null) current.label() else "Pick your own times and days", Icons.Rounded.Tune,
                            selected = if (!isPreset) true else null)
                    }
                    if (current != null && canRemove) {
                        SheetGroup {
                            SheetRow("Remove schedule", { close { onPick(null) } }, icon = Icons.Rounded.DeleteOutline, color = t.dangerForeground)
                        }
                    }
                } else {
                    SheetGroup {
                        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                            for ((name, value, set) in listOf(
                                Triple("Starts", start) { v: Int -> start = v },
                                Triple("Ends", end) { v: Int -> end = v },
                            )) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(name, style = Type.footnote, color = t.foregroundSecondary)
                                    TimeWheels(value, set)
                                }
                            }
                        }
                    }
                    val span = ((end - start) + 24 * 60) % (24 * 60)
                    Text(
                        when {
                            span == 0 -> "Start and end can't be the same"
                            else -> "${span / 60} h${if (span % 60 != 0) " ${span % 60} min" else ""}" + if (end <= start) " · ends the next day" else ""
                        },
                        style = Type.sm, color = if (span == 0) t.dangerForeground else t.foregroundSecondary,
                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Text("Days", style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DayOfWeek.entries.forEach { d ->
                            val bit = 1 shl (d.value - 1)
                            val on = days and bit != 0
                            Box(
                                Modifier.weight(1f).aspectRatio(1f)
                                    .background(if (on) t.primary else t.groupedCard, CircleShape)
                                    .toggleable(on, role = Role.Checkbox) { days = days xor bit },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = Type.smMedium,
                                    color = if (on) t.onPrimary else t.foreground)
                            }
                        }
                    }
                    SheetButton("Save schedule", { close { onPick(Schedule(start, end, days)) } }, enabled = days != 0 && start != end)
                    SheetButton("Back to presets", { custom = false }, ButtonKind.Neutral)
                }
            }
        }
    }
}
