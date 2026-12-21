package app.burrow.android.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NoPhotography
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.SensorsOff
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.B00mApp
import app.burrow.android.data.AppEntry
import app.burrow.android.data.SensorInfo
import app.burrow.android.shizuku.RootState
import app.burrow.android.shizuku.ShizukuState
import kotlinx.coroutines.launch

enum class SensorTab { Apps, Hardware }

/** Group and icon for a sensor type, so the list reads like a spec sheet instead of vendor strings. */
private fun sensorIcon(kind: String): ImageVector {
    val k = kind.lowercase()
    return when {
        "accel" in k || "motion" in k || "significant" in k || "tilt" in k -> Icons.Rounded.Vibration
        "gyro" in k || "rotation" in k || "orientation" in k || "gravity" in k -> Icons.Rounded.ScreenRotation
        "magnet" in k || "compass" in k -> Icons.Rounded.Explore
        "step" in k || "activity" in k || "walk" in k -> Icons.AutoMirrored.Rounded.DirectionsWalk
        "light" in k -> Icons.Rounded.LightMode
        "proximity" in k || "touch" in k || "hinge" in k || "pickup" in k -> Icons.Rounded.TouchApp
        "pressure" in k -> Icons.Rounded.Speed
        "temperature" in k -> Icons.Rounded.Thermostat
        "humidity" in k -> Icons.Rounded.WaterDrop
        "heart" in k || "body" in k -> Icons.Rounded.Favorite
        "air" in k -> Icons.Rounded.Air
        else -> Icons.Rounded.Sensors
    }
}

/** "lsm6dso Accelerometer Non-wakeup" → "lsm6dso". Keeps the chip name, drops what the row already says. */
private fun chipName(s: SensorInfo): String {
    val drop = Regex("(?i)\\b(non-?wakeup|wakeup|sensor|${Regex.escape(s.kind)})\\b")
    val n = s.name.replace(drop, "").replace('_', ' ').replace(Regex("\\s+"), " ").trim()
    return n.ifBlank { s.vendor }
}

/** Sensors: camera and mic kill switches, per-app sensor blocks, and the phone's sensor hardware. */
@Composable
fun SensorsScreen(apps: List<AppEntry>?, shizuku: ShizukuState, onBack: () -> Unit) {
    val t = LocalTokens.current
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val scope = rememberCoroutineScope()
    val root by b00m.shell.root.collectAsStateWithLifecycle()
    val ready = root == RootState.Granted || shizuku == ShizukuState.Ready
    val rules by b00m.prefs.rules.collectAsStateWithLifecycle()
    var camera by remember { mutableStateOf(b00m.system.privacyEnabled(camera = true)) }
    var mic by remember { mutableStateOf(b00m.system.privacyEnabled(camera = false)) }
    var tab by persistedEnum("sensors_tab", SensorTab.Apps)
    var busy by remember { mutableStateOf(false) }
    val userApps = remember(apps) { apps.orEmpty().filter { !it.isSystem }.sortedBy { it.label.lowercase() } }
    val blockedCount = userApps.count { it.pkg in rules.sensorBlocked }
    val sensors = b00m.system.sensors

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun privacy(sensor: String, block: Boolean, set: (Boolean) -> Unit) {
        set(block) // Optimistic: flip now, roll back if Android refuses.
        scope.launch {
            val r = b00m.system.setPrivacy(sensor, block)
            if (!r.ok) { set(!block); toast("Android refused: ${r.out.take(100)}") }
        }
    }
    fun block(pkgs: List<String>, on: Boolean) {
        if (!ready) { toast("Connect root or Shizuku in Settings first"); return }
        pkgs.forEach { b00m.prefs.setSensorBlocked(it, on) }
        busy = true
        scope.launch {
            val r = b00m.system.setSensorsBlocked(pkgs, on)
            if (!r.ok) { pkgs.forEach { b00m.prefs.setSensorBlocked(it, !on) }; toast("Android refused: ${r.out.take(100)}") }
            busy = false
        }
    }

    Page(header = {
        HeaderBar("Sensors", leading = { IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack) })
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp)) {
            if (b00m.system.privacyToggles) item(key = "kill") {
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KillTile("Camera", camera, if (camera) Icons.Rounded.NoPhotography else Icons.Rounded.CameraAlt, ready, Modifier.weight(1f)) {
                        privacy("camera", !camera) { camera = it }
                    }
                    KillTile("Microphone", mic, if (mic) Icons.Rounded.MicOff else Icons.Rounded.Mic, ready, Modifier.weight(1f)) {
                        privacy("microphone", !mic) { mic = it }
                    }
                }
                Text(
                    if (ready) "Blocks every app, like Android's own privacy switches." else "Connect root or Shizuku in Settings to use these.",
                    style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 8.dp),
                )
            }
            item(key = "tabs") {
                Segmented(
                    listOf(SensorTab.Apps to "Apps", SensorTab.Hardware to "${sensors.size} sensors"), tab, { tab = it },
                    Modifier.padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 8.dp),
                )
            }
            when (tab) {
                SensorTab.Apps -> {
                    item(key = "all") {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Section(footer = "Blocked apps get no motion, light, compass or step data. System apps are left alone so screen rotation keeps working. Android clears this on restart; Burrow puts it back when you open it.") {
                                val all = userApps.isNotEmpty() && blockedCount == userApps.size
                                ActionRow(
                                    if (all) "Restore sensors for all apps" else "Block sensors for all apps",
                                    icon = if (all) Icons.Rounded.Sensors else Icons.Rounded.SensorsOff,
                                    color = if (all) t.foreground else t.dangerForeground,
                                    enabled = ready && !busy,
                                    description = "$blockedCount of ${userApps.size} apps blocked",
                                    onClick = { block(userApps.map { it.pkg }, !all) },
                                )
                            }
                        }
                    }
                    itemsIndexed(userApps, key = { _, a -> a.pkg }) { i, app ->
                        val on = app.pkg in rules.sensorBlocked
                        Column(Modifier.padding(horizontal = 12.dp)) {
                            GroupedItem(i, userApps.size) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                        .toggleable(on, enabled = ready, role = Role.Switch) { block(listOf(app.pkg), it) }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    AppIcon(b00m.apps, app.pkg, 36.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(if (on) "Sensors blocked" else "Allowed", style = Type.sm,
                                            color = if (on) t.dangerForeground else t.foregroundSecondary)
                                    }
                                    androidx.compose.material3.Switch(on, null, enabled = ready, colors = switchColors())
                                }
                            }
                        }
                    }
                }
                SensorTab.Hardware -> {
                    itemsIndexed(sensors, key = { i, s -> "s$i${s.name}" }) { i, s ->
                        Column(Modifier.padding(horizontal = 12.dp)) {
                            GroupedItem(i, sensors.size) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    IconTile(sensorIcon(s.kind))
                                    Column(Modifier.weight(1f)) {
                                        Text(s.kind, style = Type.bodyMedium, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${chipName(s)} · ${s.vendor}", style = Type.sm, color = t.foregroundSecondary,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("%.2f mA".format(s.powerMa), style = Type.smMedium, color = t.foreground)
                                        if (s.wakeUp) Text("Wake-up", style = Type.caption, color = t.warningForeground)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Big square kill switch: red when blocked, neutral when allowed. */
@Composable
private fun KillTile(label: String, blocked: Boolean, icon: ImageVector, enabled: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val t = LocalTokens.current
    Column(
        modifier
            .background(if (blocked) t.danger else t.groupedCard, RoundedCornerShape(Shape.group))
            .toggleable(blocked, enabled = enabled, role = Role.Switch) { onToggle() }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.background(if (blocked) t.dangerForeground else t.selected, CircleShape).padding(10.dp),
        ) {
            androidx.compose.material3.Icon(icon, null, tint = if (blocked) t.danger else t.foreground)
        }
        Column {
            Text(label, style = Type.bodyMedium, color = if (enabled) t.foreground else t.foregroundSecondary)
            Text(if (blocked) "Blocked" else "Allowed", style = Type.sm, color = if (blocked) t.dangerForeground else t.foregroundSecondary)
        }
    }
}

/** One row of a card that spans several lazy items: only the first and last get rounded corners. */
@Composable
fun GroupedItem(index: Int, count: Int, content: @Composable () -> Unit) {
    val t = LocalTokens.current
    val r = Shape.group
    val shape = RoundedCornerShape(
        topStart = if (index == 0) r else 0.dp, topEnd = if (index == 0) r else 0.dp,
        bottomStart = if (index == count - 1) r else 0.dp, bottomEnd = if (index == count - 1) r else 0.dp,
    )
    val edge = index == 0 || index == count - 1
    Column(Modifier.fillMaxWidth().then(if (edge) Modifier.clip(shape) else Modifier).background(t.groupedCard, shape)) {
        if (index > 0) RowSeparator(66.dp)
        content()
    }
}
