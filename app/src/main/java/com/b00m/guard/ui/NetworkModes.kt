package com.b00m.guard.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PublicOff
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.b00m.guard.B00mApp
import com.b00m.guard.data.FirewallEngine
import com.b00m.guard.data.NetMode
import kotlinx.coroutines.launch

val NetMode.label get() = when (this) {
    NetMode.Both -> "Wi-Fi and mobile data"
    NetMode.WifiOnly -> "Wi-Fi only"
    NetMode.DataOnly -> "Mobile data only"
    NetMode.PreferData -> "Prefer mobile data"
    NetMode.Off -> "No internet"
}

val NetMode.icon: ImageVector get() = when (this) {
    NetMode.Both -> Icons.Rounded.Language
    NetMode.WifiOnly -> Icons.Rounded.Wifi
    NetMode.DataOnly -> Icons.Rounded.AccountBalance
    NetMode.PreferData -> Icons.Rounded.SwapVert
    NetMode.Off -> Icons.Rounded.PublicOff
}

/** Row on the app page: shows the app's connection mode, opens the picker. */
@Composable
fun ConnectionRow(pkg: String, mode: NetMode, firewallEnabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val t = LocalTokens.current
    ActionRow(
        "Connection", { open = true }, icon = mode.icon,
        description = mode.label + if (!firewallEnabled && mode != NetMode.Both) " · saved, firewall off" else "",
        color = if (mode == NetMode.Off) t.dangerForeground else t.foreground,
    )
    if (open) NetworkModeSheet(pkg, mode) { open = false }
}

@Composable
fun NetworkModeSheet(pkg: String, current: NetMode, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val b00m = context.applicationContext as B00mApp
    val engine by b00m.prefs.engine.collectAsStateWithLifecycle()
    val root = engine == FirewallEngine.Root
    val scope = rememberCoroutineScope()
    var alwaysOn by remember { mutableStateOf(b00m.system.mobileDataAlwaysOn()) }
    val routes = if (root) "" else " Needs Root firewall mode to switch networks; in VPN mode it's only cut off on Wi-Fi."

    Sheet(onDismiss, "Connection", "Which networks this app may use.") { close ->
        SheetGroup {
            val options = listOf(
                Choice(NetMode.Both, NetMode.Both.label, "Android's normal choice: Wi-Fi when connected.", NetMode.Both.icon),
                Choice(NetMode.WifiOnly, NetMode.WifiOnly.label, "Never touches mobile data. Good for video and big downloads.", NetMode.WifiOnly.icon),
                Choice(NetMode.DataOnly, NetMode.DataOnly.label, "Always on mobile data, even when Wi-Fi is on. Never uses Wi-Fi. Good for banking.$routes", NetMode.DataOnly.icon),
                Choice(NetMode.PreferData, NetMode.PreferData.label, "Mobile data while it's on, Wi-Fi as a fallback.$routes", NetMode.PreferData.icon),
                Choice(NetMode.Off, NetMode.Off.label, "Blocked on every network.", NetMode.Off.icon),
            )
            options.forEachIndexed { i, o ->
                if (i > 0) RowSeparator(66.dp)
                SheetRow(o.label, { close { b00m.prefs.setNetworkMode(pkg, o.value) } }, o.description, o.icon,
                    selected = o.value == current)
            }
        }
        if (root && !alwaysOn) {
            SheetGroup {
                SheetRow(
                    "Keep mobile data on behind Wi-Fi",
                    {
                        scope.launch {
                            if (b00m.system.setMobileDataAlwaysOn(true).ok) alwaysOn = true
                            else toast(context, "Needs root or Shizuku. Or turn on Developer options → Mobile data always active.")
                        }
                    },
                    "The two mobile data modes need it. Without it, those apps fall back to Wi-Fi or wait.",
                    Icons.Rounded.SignalCellularAlt, color = LocalTokens.current.primary,
                )
            }
        }
        Text(
            "Your Wi-Fi and Mobile data switches on Home follow this choice.",
            style = Type.sm, color = LocalTokens.current.foregroundSecondary, modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}
