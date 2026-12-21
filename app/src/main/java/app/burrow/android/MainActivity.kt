package app.burrow.android

import app.burrow.android.data.FirewallEngine
import app.burrow.android.firewall.BlockLog
import app.burrow.android.shizuku.RootState
import app.burrow.android.ui.persistedEnum
import app.burrow.android.ui.toast

import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import app.burrow.android.ui.LocalTokens
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.burrow.android.data.ThemeMode
import app.burrow.android.data.UpdateState
import app.burrow.android.firewall.FirewallService
import app.burrow.android.ui.AppDetailScreen
import app.burrow.android.ui.AppFilter
import app.burrow.android.ui.B00mTheme
import app.burrow.android.ui.FirewallUi
import app.burrow.android.ui.HomeScreen
import app.burrow.android.ui.SettingsScreen
import app.burrow.android.ui.ActivityScreen
import app.burrow.android.ui.UsageScreen
import app.burrow.android.ui.SensorsScreen
import androidx.compose.material.icons.rounded.HourglassBottom
import app.burrow.android.ui.BottomBar
import app.burrow.android.ui.TabItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timeline
import app.burrow.android.shizuku.ShizukuState

class MainActivity : ComponentActivity() {
    private val b00m get() = application as B00mApp

    /** An app page to open, from a notification tap. */
    private val openRequest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_APP)?.let { openRequest.value = it }
    }

    companion object { const val EXTRA_OPEN_APP = "open_app" }

    /** Hosts Google Play's update screens; the result only matters when an immediate update is declined. */
    private val updateFlow = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        b00m.updates.onFlowResult(result.resultCode == RESULT_OK, b00m.updates.lastFlowImmediate)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) intent?.getStringExtra(EXTRA_OPEN_APP)?.let { openRequest.value = it }
        b00m.apps // Start indexing only when a UI is requested.
        b00m.updates.launcher = updateFlow
        b00m.scope.launch {
            b00m.shell.autoConnectRoot()
            b00m.reapplySensorBlocks()
        }
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val mode = display.mode
        val rate = display.supportedModes.asSequence()
            .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
            .map { it.refreshRate }.filter { it <= 120.1f }.maxOrNull()
        if (rate != null && rate > 60.1f) {
            window.attributes = window.attributes.apply { preferredRefreshRate = rate }
        }
        // Edge-to-edge before the first frame: applied later, it moves every screen by the status bar height.
        val startDark = when (b00m.prefs.theme.value) {
            ThemeMode.System -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }
        val startStyle = if (startDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = startStyle, navigationBarStyle = startStyle)
        setContent {
            val theme by b00m.prefs.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            B00mTheme(theme) { Root(theme) }
        }
    }

    /** Another app set as Always-on VPN, if any. Read directly when allowed, else through root or Shizuku. */
    private suspend fun otherAlwaysOnVpn(): String? {
        val direct = runCatching { android.provider.Settings.Secure.getString(contentResolver, "always_on_vpn_app") }.getOrNull()
        val pkg = direct ?: if (b00m.shell.ready) b00m.system.alwaysOnVpnApp() else null
        return pkg?.takeIf { it.isNotBlank() && it != "null" && it != packageName }
    }

    private fun labelOf(pkg: String) =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    override fun onDestroy() {
        if (b00m.updates.launcher === updateFlow) b00m.updates.launcher = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        b00m.shell.recheck()
        b00m.prefs.reevaluate()
        b00m.reapplySensorBlocks()
        b00m.updates.check()
        // The process may have been killed; bring enforcement back if the user left it on.
        if (b00m.prefs.engine.value == FirewallEngine.Vpn &&
            b00m.prefs.firewallEnabled.value && !FirewallService.active.value && VpnService.prepare(this) == null) {
            FirewallService.start(this)
        }
    }

    @Composable
    private fun Root(theme: ThemeMode) {
        val prefs = b00m.prefs
        val apps by b00m.apps.apps.collectAsStateWithLifecycle()
        val rules by prefs.rules.collectAsStateWithLifecycle()
        val firewallEnabled by prefs.firewallEnabled.collectAsStateWithLifecycle()
        val firewallActive by FirewallService.active.collectAsStateWithLifecycle()
        val root by b00m.shell.root.collectAsStateWithLifecycle()
        val shizuku by b00m.shell.state.collectAsStateWithLifecycle()

        // Tabs stay mounted underneath; app pages push on top. Routes: "tabs", "sensors", "app:<package>".
        var tab by persistedEnum("tab", Tab.Apps)
        val stack = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) {
            mutableStateListOf("tabs")
        }
        val focus = LocalFocusManager.current
        fun push(route: String) {
            if (stack.last() == route) return
            focus.clearFocus()
            stack.add(route)
        }
        fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
        BackHandler(enabled = stack.size > 1) { pop() }
        val open by openRequest.collectAsStateWithLifecycle()
        LaunchedEffect(open) {
            open?.let { stack.retainAll(listOf("tabs")); tab = Tab.Apps; push("app:$it"); openRequest.value = null }
        }
        BackHandler(enabled = stack.size == 1 && tab != Tab.Apps) { tab = Tab.Apps }

        var query by rememberSaveable { mutableStateOf("") }
        var filter by persistedEnum("apps_filter", AppFilter.User)
        // Hoisted so every tab keeps its scroll position across tab switches and app pages.
        val appsList = rememberLazyListState()
        val activityList = rememberLazyListState()
        val usageList = rememberLazyListState()
        val settingsList = rememberLazyListState()

        val tapScope = androidx.compose.runtime.rememberCoroutineScope()
        val tabTaps = remember { TabTaps() }
        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
        val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (VpnService.prepare(this) == null) FirewallService.start(this)
        }
        val setFirewall: (Boolean) -> Unit = { on ->
            if (!on || prefs.engine.value != FirewallEngine.Vpn) FirewallService.setEnabled(this, on)
            else b00m.scope.launch {
                // Android runs one VPN at a time and an Always-on VPN (Tailscale, say) holds the slot.
                val other = otherAlwaysOnVpn()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    when {
                        other != null && b00m.shell.ready -> {
                            FirewallService.switchEngine(this@MainActivity, FirewallEngine.Root)
                            prefs.setFirewallEnabled(true)
                            toast(this@MainActivity, "${labelOf(other)} holds the VPN slot, so Burrow blocks in Android's firewall instead")
                        }
                        other != null -> toast(this@MainActivity,
                            "${labelOf(other)} is your Always-on VPN, so Burrow's VPN can't start. Connect Shizuku or root, or turn off Always-on in VPN settings.")
                        !FirewallService.setEnabled(this@MainActivity, true) -> VpnService.prepare(this@MainActivity)?.let { vpnConsent.launch(it) }
                    }
                }
            }
        }
        // Kernel mode needs root or Shizuku. With neither (Shizuku stops at every reboot unless rooted),
        // keep the rules enforced through the VPN engine instead of sitting on "Starting…".
        val engine by prefs.engine.collectAsStateWithLifecycle()
        LaunchedEffect(root, shizuku, engine, firewallEnabled) {
            fun lost() = prefs.engine.value == FirewallEngine.Root && prefs.firewallEnabled.value &&
                b00m.shell.root.value.let { it != RootState.Granted && it != RootState.Checking } &&
                b00m.shell.state.value != ShizukuState.Ready
            if (!lost()) return@LaunchedEffect
            kotlinx.coroutines.delay(4000) // Shizuku's binder and su both answer a moment after launch.
            if (!lost()) return@LaunchedEffect
            toast(this@MainActivity, "Root and Shizuku are off, so the firewall now runs as a VPN")
            if (!FirewallService.switchEngine(this@MainActivity, FirewallEngine.Vpn)) {
                VpnService.prepare(this@MainActivity)?.let { vpnConsent.launch(it) }
            }
        }
        val setLockdown: (Boolean) -> Unit = { on ->
            prefs.setLockdown(on)
            if (on && !firewallEnabled) setFirewall(true)
        }
        val onWifi: (String, Boolean) -> Unit = { pkg, blocked -> prefs.setWifiBlocked(pkg, blocked) }
        val onData: (String, Boolean) -> Unit = { pkg, blocked -> prefs.setDataBlocked(pkg, blocked) }
        val access = if (root == RootState.Granted) ShizukuState.Ready else shizuku
        val blocked by BlockLog.stats.collectAsStateWithLifecycle()
        val update by b00m.updates.state.collectAsStateWithLifecycle()

        AnimatedContent(
            modifier = Modifier.fillMaxSize().background(LocalTokens.current.chrome),
            targetState = stack.last(),
            transitionSpec = {
                // Layered push like a native stack: the new page covers the old one, which drifts a
                // quarter width behind it. Both stay opaque, so nothing ever shows through or blinks.
                val forward = targetState != "tabs"
                val motion = spring<IntOffset>(dampingRatio = 1f, stiffness = 700f, visibilityThreshold = IntOffset(1, 1))
                if (forward) {
                    (slideInHorizontally(motion) { it } togetherWith slideOutHorizontally(motion) { -it / 4 })
                        .apply { targetContentZIndex = 1f }
                } else {
                    (slideInHorizontally(motion) { -it / 4 } togetherWith slideOutHorizontally(motion) { it })
                        .apply { targetContentZIndex = -1f }
                }.using(null)
            },
            label = "nav",
        ) { r ->
            if (r == "sensors") {
                SensorsScreen(apps, access, onBack = ::pop)
            } else if (r.startsWith("app:")) {
                val app = apps?.let { b00m.apps.find(r.removePrefix("app:")) }
                if (app == null) {
                    if (apps != null && r == stack.last()) LaunchedEffect(r) { pop() } // Uninstalled while open.
                } else {
                    AppDetailScreen(
                        app = app, rules = rules, firewallEnabled = firewallEnabled, shizuku = access,
                        onBack = ::pop, onWifi = onWifi, onData = onData,
                        onOpenSettings = { stack.retainAll(listOf("tabs")); tab = Tab.Settings },
                        onFirewallOn = { setFirewall(true) },
                    )
                }
            } else Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        Tab.Apps -> HomeScreen(
                            repo = b00m.apps, apps = apps, rules = rules,
                            firewall = FirewallUi(firewallEnabled, firewallActive), shizuku = access,
                            query = query, onQuery = { query = it }, filter = filter, onFilter = { filter = it },
                            listState = appsList, onFirewallToggle = setFirewall, onLockdown = setLockdown,
                            onOpenApp = { push("app:$it") }, onOpenSettings = { tab = Tab.Settings },
                            onWifi = onWifi, onData = onData,
                        )
                        Tab.Usage -> UsageScreen(
                            apps, rules, firewallEnabled, access == ShizukuState.Ready, usageList,
                            onOpenApp = { push("app:$it") }, onFirewallOn = { setFirewall(true) },
                        )
                        Tab.Activity -> ActivityScreen(
                            b00m.apps, firewallEnabled, activityList,
                            onOpenApp = { push("app:$it") }, onFirewallOn = { setFirewall(true) },
                        )
                        Tab.Settings -> SettingsScreen(shizuku, theme, prefs::setTheme, settingsList, onOpenSensors = { push("sensors") })
                    }
                }
                BottomBar(
                    listOf(
                        TabItem(Tab.Apps, "Apps", Icons.Rounded.Apps),
                        TabItem(Tab.Usage, "Usage", Icons.Rounded.HourglassBottom),
                        TabItem(Tab.Activity, "Activity", Icons.Rounded.Timeline, badge = if (blocked.total > 0 && tab != Tab.Activity) 1 else 0),
                        TabItem(Tab.Settings, "Settings", Icons.Rounded.Settings,
                            badge = if ((update is UpdateState.Available || update is UpdateState.Ready) && tab != Tab.Settings) 1 else 0),
                    ),
                    tab,
                ) { picked ->
                    focus.clearFocus()
                    if (picked != tab) { tabTaps.count = 0; tab = picked; return@BottomBar }
                    // Tap the current tab: back to the top. Three quick taps: to the bottom.
                    val now = android.os.SystemClock.uptimeMillis()
                    tabTaps.count = if (now - tabTaps.at < 450) tabTaps.count + 1 else 1
                    tabTaps.at = now
                    val list = when (picked) {
                        Tab.Apps -> appsList
                        Tab.Usage -> usageList
                        Tab.Activity -> activityList
                        Tab.Settings -> settingsList
                    }
                    when (tabTaps.count) {
                        1 -> tapScope.launch { list.animateScrollToItem(0) }
                        3 -> tapScope.launch {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            val last = list.layoutInfo.totalItemsCount - 1
                            if (last >= 0) list.scrollToItem(last, Int.MAX_VALUE / 2)
                        }
                    }
                }
            }
        }
    }
}

enum class Tab { Apps, Usage, Activity, Settings }

/** Taps on the already-selected tab, for tap-to-top and triple-tap-to-bottom. Plain fields: no recomposition. */
private class TabTaps { var count = 0; var at = 0L }
