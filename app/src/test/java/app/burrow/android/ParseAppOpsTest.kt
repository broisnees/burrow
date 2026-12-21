package app.burrow.android

import app.burrow.android.data.Controls
import org.junit.Assert.assertEquals
import org.junit.Test

class ParseAppOpsTest {
    @Test fun networkModes() {
        assertEquals(true, Controls.parseNetwork("app.burrow.android:allow"))
        assertEquals(false, Controls.parseNetwork("com.test: deny"))
        assertEquals(false, Controls.parseNetwork("chain:disabled"))
        assertEquals(true, Controls.parseNetwork("true"))
        assertEquals(null, Controls.parseNetwork("Unknown command"))
    }

    @Test
    fun restrictionAtUidOrPackageLevelWins() {
        val out = """
            Uid mode: RUN_ANY_IN_BACKGROUND: ignore
            Uid mode: SYSTEM_ALERT_WINDOW: allow
            RUN_ANY_IN_BACKGROUND: allow; time=+1h2m ago
            SYSTEM_ALERT_WINDOW: deny
            READ_CLIPBOARD: allow; time=+3s ago
            MANAGE_EXTERNAL_STORAGE: default
        """.trimIndent()
        val m = Controls.parseAppOps(out)
        assertEquals("ignore", m["RUN_ANY_IN_BACKGROUND"])
        assertEquals("deny", m["SYSTEM_ALERT_WINDOW"])
        assertEquals("allow", m["READ_CLIPBOARD"])
        assertEquals("default", m["MANAGE_EXTERNAL_STORAGE"])
    }

    @Test
    fun noOperations() {
        assertEquals(emptyMap<String, String>(), Controls.parseAppOps("No operations."))
    }
}
