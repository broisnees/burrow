package app.burrow.android

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import app.burrow.android.data.AppEntry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures the hot paths on worst-case data. Results go to logcat under tag B00M_PERF.
 * Run: ./gradlew connectedBenchmarkAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class PerfTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = rule.activity.application as B00mApp
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun log(msg: String) = Log.i("B00M_PERF", msg)

    private fun gfx(reset: Boolean = false): String =
        device.executeShellCommand("dumpsys gfxinfo app.burrow.android" + if (reset) " reset" else "")

    private fun jankSummary(s: String) = s.lineSequence().filter {
        it.contains("Total frames rendered") || it.contains("Janky frames") || it.contains("50th percentile") ||
            it.contains("90th percentile") || it.contains("95th percentile") || it.contains("99th percentile")
    }.take(6).joinToString(" | ") { it.trim() }

    private fun framestats(pkg: String = "app.burrow.android"): String {
        val out = device.executeShellCommand("dumpsys gfxinfo $pkg framestats")
        val start = out.indexOf("---PROFILEDATA---"); if (start < 0) return "no framestats"
        val lines = out.substring(start).lines().drop(1).takeWhile { !it.startsWith("---PROFILEDATA---") }
        val header = lines.first().split(",")
        fun col(n: String) = header.indexOf(n)
        val rows = lines.drop(1).filter { it.isNotBlank() }.map { l -> l.split(",").map { it.toLongOrNull() ?: 0L } }
            .filter { it[0] == 0L } // flags 0 = normal frames
        if (rows.isEmpty()) return "0 frames"
        val main = rows.map { (it[col("SyncQueued")] - it[col("Vsync")]) / 1e6 }.sorted()
        val render = rows.map { (it[col("FrameCompleted")] - it[col("SyncStart")]) / 1e6 }.sorted()
        fun p(l: List<Double>, q: Double) = "%.1f".format(l[((l.size - 1) * q).toInt()])
        return "frames=${rows.size} MAIN-thread ms p50=${p(main, .5)} p90=${p(main, .9)} p99=${p(main, .99)} | RENDER ms p50=${p(render, .5)} p90=${p(render, .9)}"
    }

    private fun synthetic(n: Int): List<AppEntry> {
        val real = app.apps.loadNowForTest()
        return List(n) { i ->
            val base = real[i % real.size]
            // First copy keeps the real package so its icon decodes; the rest stress row count.
            val pkg = if (i < real.size) base.pkg else "${base.pkg}.copy$i"
            base.copy(pkg = pkg, label = "${base.label} $i", searchKey = "${base.label} $i $pkg".lowercase(), isSystem = false)
        }
    }

    @Test
    fun appListLoad() {
        repeat(2) { app.apps.loadNowForTest() } // warm
        val runs = List(5) {
            val t = SystemClock.elapsedRealtimeNanos(); val n = app.apps.loadNowForTest().size
            ((SystemClock.elapsedRealtimeNanos() - t) / 1e6) to n
        }
        log("load: apps=${runs[0].second} ms=" + runs.joinToString { "%.1f".format(it.first) } + " (IO thread, off main)")
    }

    @Test
    fun filterAndScroll1000() {
        val list = synthetic(1000)
        rule.runOnIdle { app.apps.replaceForTest(list) }
        rule.waitForIdle()

        // Search: type one character at a time; measure main-thread time per keystroke until idle.
        val field = rule.onNode(hasSetTextAction())
        gfx(reset = true)
        val times = "camera".map { c ->
            val t = SystemClock.elapsedRealtimeNanos()
            field.performTextInput(c.toString())
            rule.waitForIdle()
            (SystemClock.elapsedRealtimeNanos() - t) / 1e6
        }
        log("search keystroke to idle, 1000 apps (ms): " + times.joinToString { "%.1f".format(it) })
        log("search frames: " + framestats())
        val filterNs = List(50) { k ->
            val q = "camera".take(1 + k % 6); val t = SystemClock.elapsedRealtimeNanos()
            list.count { it.searchKey.contains(q) }; SystemClock.elapsedRealtimeNanos() - t
        }.sorted()
        log("filter pass over 1000 apps, median ms: " + "%.3f".format(filterNs[25] / 1e6))
        field.performTextClearance()
        rule.runOnUiThread {
            androidx.core.view.WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
            rule.activity.currentFocus?.clearFocus()
        }
        rule.waitForIdle(); SystemClock.sleep(600)

        // Fling-scroll the whole list with real touch input, then read frame stats.
        gfx(reset = true)
        val list2 = device.findObject(By.scrollable(true))
        repeat(12) { list2.fling(Direction.DOWN, 6000) }
        repeat(14) { list2.fling(Direction.UP, 6000) }
        rule.waitForIdle()
        log("scroll 1000 apps: " + jankSummary(gfx()))
        log("scroll 1000 apps: " + framestats())

        // Toggle Wi-Fi block on a row: main-thread time until idle.
        val toggles = List(10) {
            val t = SystemClock.elapsedRealtimeNanos()
            rule.runOnUiThread { app.prefs.setWifiBlocked(list[it].pkg, true) }
            rule.waitForIdle()
            (SystemClock.elapsedRealtimeNanos() - t) / 1e6
        }
        log("toggle wifi block, to idle (ms): " + toggles.joinToString { "%.1f".format(it) })
        rule.runOnUiThread { list.take(10).forEach { app.prefs.setWifiBlocked(it.pkg, false) } }

        // Open an app's detail screen (real tap on a visible row) and come back.
        val opens = List(5) { i ->
            val label = list.take(40).map { it.label }.first { device.hasObject(By.text(it)) }
            val t = SystemClock.elapsedRealtimeNanos()
            device.findObject(By.text(label)).click()
            rule.waitUntil(5000) { rule.onAllNodesWithText("Network").fetchSemanticsNodes().isNotEmpty() }
            val shown = (SystemClock.elapsedRealtimeNanos() - t) / 1e6
            rule.waitForIdle()
            log("detail visible after %.1f ms".format(shown))
            val ms = (SystemClock.elapsedRealtimeNanos() - t) / 1e6
            device.pressBack(); rule.waitForIdle()
            ms
        }
        log("open detail, tap to idle (ms): " + opens.joinToString { "%.1f".format(it) })
    }

    /** Calibration: the same flings on the system Settings app, to separate app cost from the emulator's GPU. */
    @Test
    fun controlSettingsScroll() {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_SETTINGS)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        device.wait(androidx.test.uiautomator.Until.hasObject(By.scrollable(true)), 5000)
        SystemClock.sleep(1500)
        device.executeShellCommand("dumpsys gfxinfo com.android.settings reset")
        val l = device.findObject(By.scrollable(true))
        repeat(6) { l.fling(Direction.DOWN, 6000) }
        repeat(6) { l.fling(Direction.UP, 6000) }
        SystemClock.sleep(500)
        log("CONTROL settings scroll: " + jankSummary(device.executeShellCommand("dumpsys gfxinfo com.android.settings")))
        log("CONTROL settings scroll: " + framestats("com.android.settings"))
        device.pressBack()
    }

    @Test
    fun idleIsQuiet() {
        rule.waitForIdle()
        SystemClock.sleep(1500)
        gfx(reset = true)
        SystemClock.sleep(5000)
        log("idle 5s: " + jankSummary(gfx()))
        val mem = device.executeShellCommand("dumpsys meminfo app.burrow.android").lineSequence()
            .firstOrNull { it.trim().startsWith("TOTAL PSS") || it.trim().startsWith("TOTAL") }?.trim()
        log("memory: $mem")
    }
}
