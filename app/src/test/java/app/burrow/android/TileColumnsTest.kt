package app.burrow.android

import app.burrow.android.ui.tileColumns
import org.junit.Assert.assertEquals
import org.junit.Test

class TileColumnsTest {
    @Test fun fitsFourOnStandardPhoneAndThreeWithLargerLabels() {
        assertEquals(4, tileColumns(376f, 1f))
        assertEquals(3, tileColumns(376f, 1.3f))
    }

    @Test fun adaptsToCompactWindowsAndLargeText() {
        assertEquals(3, tileColumns(296f, 1f))
        assertEquals(2, tileColumns(376f, 2f))
        assertEquals(1, tileColumns(140f, 2f))
        assertEquals(4, tileColumns(800f, 1.3f))
    }
}
