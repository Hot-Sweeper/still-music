package app.still.music

import app.still.kit.*
import app.still.kit.sheetShouldClose
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetDragTest {
    private val fling = 2475f // 900 dp/s at 2.75x

    @Test fun shortPullSpringsBack() = assertFalse(sheetShouldClose(300f, 1000f, 0f, fling))
    @Test fun pastTheLineCloses() = assertTrue(sheetShouldClose(360f, 1000f, 0f, fling))
    @Test fun flickDownClosesFromAnywhere() = assertTrue(sheetShouldClose(20f, 1000f, 3000f, fling))
    @Test fun flickBackUpKeepsItOpen() = assertFalse(sheetShouldClose(400f, 1000f, -3000f, fling))
    @Test fun slowDriftUpPastTheLineStillCloses() = assertTrue(sheetShouldClose(400f, 1000f, -500f, fling))
}
