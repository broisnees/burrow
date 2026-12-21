package app.burrow.android.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.burrow.android.R

private enum class Launcher(val icon: Int) {
    Original(R.mipmap.ic_launcher), Dark(R.mipmap.ic_launcher_dark),
    Light(R.mipmap.ic_launcher_light), Sage(R.mipmap.ic_launcher_sage),
    Dusk(R.mipmap.ic_launcher_dusk), Sand(R.mipmap.ic_launcher_sand);

    fun component(context: Context) =
        ComponentName(context, "${context.packageName}.Launcher$name")
}

private fun Context.selectedLauncher() = Launcher.entries.firstOrNull {
    packageManager.getComponentEnabledSetting(it.component(this)) ==
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
} ?: Launcher.Original

private fun Context.selectLauncher(target: Launcher) {
    // Enable first on older Android so there's always a launchable entry.
    val changes = (listOf(target) + (Launcher.entries - target)).map {
        it.component(this) to if (it == target) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    val flags = PackageManager.DONT_KILL_APP
    if (Build.VERSION.SDK_INT >= 33) {
        packageManager.setComponentEnabledSettings(changes.map { (component, state) ->
            PackageManager.ComponentEnabledSetting(component, state, flags)
        })
    } else {
        changes.forEach { (component, state) ->
            packageManager.setComponentEnabledSetting(component, state, flags)
        }
    }
}

@Composable
fun LauncherPicker() {
    val context = LocalContext.current
    val t = LocalTokens.current
    var selected by remember(context) { mutableStateOf(context.selectedLauncher()) }
    var preview by rememberSaveable { mutableStateOf(selected) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("App icon", style = Type.bodyMedium, color = t.foreground, modifier = Modifier.weight(1f))
            Text("Premium collection", style = Type.caption, color = t.primary,
                modifier = Modifier.background(t.primary.copy(alpha = 0.1f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp))
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Launcher.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { option ->
                        val active = option == preview
                        val shape = RoundedCornerShape(16.dp)
                        val image = remember(context, option) {
                            context.getDrawable(option.icon)!!.toBitmap(192, 192).asImageBitmap()
                        }
                        Column(
                            Modifier.weight(1f).clip(shape)
                                .background(if (active) t.primary.copy(alpha = 0.08f) else t.card)
                                .border(if (active) 2.dp else 1.dp, if (active) t.primary else t.border, shape)
                                .selectable(active, role = Role.RadioButton) {
                                    preview = option
                                }.padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Image(image, null, Modifier.size(56.dp))
                            Text(option.name, style = Type.footnote, color = if (active) t.primary else t.foreground)
                        }
                    }
                }
            }
        }
        Button(
            onClick = {
                try {
                    context.selectLauncher(preview)
                    selected = preview
                    Toast.makeText(context, "Icon changed to ${selected.name}", Toast.LENGTH_SHORT).show()
                } catch (e: RuntimeException) {
                    selected = context.selectedLauncher()
                    preview = selected
                    Toast.makeText(context, "Couldn’t change the app icon", Toast.LENGTH_SHORT).show()
                }
            },
            enabled = preview != selected,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = t.primary, contentColor = t.onPrimary,
                disabledContainerColor = t.selected, disabledContentColor = t.foregroundSecondary
            )
        ) {
            Text(if (preview == selected) "${selected.name} is active" else "Use ${preview.name} icon",
                style = Type.bodyMedium)
        }
        Text("Your launcher may recolor themed icons. Changing icons may move your home screen shortcut.",
            style = Type.footnote, color = t.foregroundSecondary)
    }
}
