package app.still.music

import app.still.kit.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.still.music.ui.Corners
import app.still.music.ui.LibraryPress
import app.still.kit.StillGlyph
import app.still.music.ui.PickerPress
import app.still.music.ui.QueuePress
import app.still.music.ui.RowPress
import app.still.kit.StillPress
import app.still.music.ui.glyphShare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Concentric corners (December 2026, as on the computer): a highlight that holds a cover is rounded by the
 * cover's radius plus the gap between the cover's edge and the highlight's. Pure geometry, from each row's layout
 * (Rows.kt, Player.kt, Menu.kt): its height, the padding before the cover, the cover's size and corners.
 */
class ConcentricTest {
    private class Surface(val name: String, val press: StillPress, val height: Dp, val padStart: Dp, val cover: Dp, val coverRadius: Dp) {
        /** Between the cover's leading edge and the highlight's. */
        val gapH get() = padStart - press.inset
        /** Between the cover's top and the highlight's (the cover is centred). */
        val gapV get() = (height - cover) / 2 - press.insetV
    }

    private val surfaces = listOf(
        // SongRow: 64 dp, the 48 dp cover 16 dp in.
        Surface("song row", RowPress, 64.dp, 16.dp, 48.dp, Corners.ROW),
        // NavRow around a 48 dp cover (Recent, search): at least 68 dp, 16 dp in, 8 dp top and bottom.
        Surface("list row", RowPress, maxOf(68.dp, 48.dp + 16.dp), 16.dp, 48.dp, Corners.ROW),
        // NavRow in Library: the 58 dp tile makes it 74 dp.
        Surface("library row", LibraryPress, maxOf(68.dp, 58.dp + 16.dp), 16.dp, 58.dp, Corners.LIBRARY),
        // The queue: 60 dp, the 44 dp cover 20 dp in.
        Surface("queue row", QueuePress, 60.dp, 20.dp, 44.dp, Corners.SMALL),
        // Add to playlist: 60 dp, the 42 dp cover 20 dp in.
        Surface("add to playlist row", PickerPress, 60.dp, 20.dp, 42.dp, Corners.SMALL),
    )

    @Test fun eachPressAroundACoverIsTheCoversRadiusPlusTheGap() {
        for (s in surfaces) {
            assertEquals("${s.name}: ${s.coverRadius} + ${s.gapH}", (s.coverRadius + s.gapH).value, s.press.radius.value, 0.01f)
        }
    }

    @Test fun theGapIsAboutEvenRoundTheCover() {
        // The radius takes the leading gap; the gap above may differ by 2 dp at most, else the inset moves.
        for (s in surfaces) assertTrue("${s.name}: ${s.gapH} across, ${s.gapV} above", abs((s.gapH - s.gapV).value) <= 2f)
    }

    @Test fun theNumbers() {
        assertEquals(16f, RowPress.radius.value)
        assertEquals(20f, LibraryPress.radius.value)
        assertEquals(13f, QueuePress.radius.value)
        assertEquals(14f, PickerPress.radius.value)
        // A touch rounder than before December 2026's change (7, 11, 5 and 10).
        assertTrue(Corners.ROW > 7.dp && Corners.LIBRARY > 11.dp && Corners.SMALL > 5.dp && Corners.TILE > 10.dp && Corners.BIG > 15.dp)
    }

    @Test fun collectionGlyphsTakeHalfTheTileTheLikedGemABitMore() {
        assertEquals(0.52f, glyphShare(StillGlyph.GemFilled))
        assertEquals(0.50f, glyphShare(StillGlyph.Songs))
        assertEquals(0.50f, glyphShare(StillGlyph.Missing))
    }
}
