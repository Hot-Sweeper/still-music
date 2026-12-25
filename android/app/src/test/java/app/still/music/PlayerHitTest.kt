package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.util.lerp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * While the player opens or closes, only a touch on its surface as it is on screen takes it (December 2026: an
 * upward scroll right after closing grabbed the shrinking player and opened it again). Every other touch is the
 * page's: the list under it scrolls at once, and the player goes on where it was going.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PlayerHitTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dp get() = rule.density.density

    @Before fun setUp() {
        Toasts.dismiss()
        deck.currentId = "night-drive"; deck.durationMs = 214_000
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        val lib = Fixtures.load()
        // A list long enough to scroll both ways, these first (All songs keeps the library's order).
        val more = (0 until 40).map { i ->
            Track(JSONObject().put("id", "extra-$i").put("title", "Extra song $i").put("artist", "Solenne").put("album", "Long list")
                .put("duration", 200).put("hasCover", false).put("added", 1_800_000_000_000L - i * 86_400_000L).put("file", "extra-$i.opus"))
        }
        lib.set(lib.now.copy(tracks = more + lib.now.tracks))
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.AllSongs) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        // Down the list a way first, so it can scroll back as well as on.
        rule.onRoot().performTouchInput { down(Offset(width * 0.5f, height * 0.6f)); repeat(40) { moveBy(Offset(0f, -12f * dp), 16) }; repeat(6) { moveBy(Offset(0f, 0f), 16) }; up() }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
    }

    private fun size() = rule.onRoot().fetchSemanticsNode().size
    /** The mini player's pill at rest (its touch area stays there while the player moves). */
    private fun pill() = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot

    /** Where the list's song rows are now: title to the middle of its row (px). */
    private fun rows(): Map<String, Float> = rule.onAllNodes(hasText("Extra song", substring = true)).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0f }
        .associate { n -> n.config[SemanticsProperties.Text].joinToString() to n.boundsInRoot.center.y }

    /** How far the list moved between two looks (px, up negative): the same rows compared. */
    private fun moved(before: Map<String, Float>, after: Map<String, Float>): Float {
        val both = before.keys.intersect(after.keys)
        assertTrue("no row seen both times", both.isNotEmpty())
        return both.map { after.getValue(it) - before.getValue(it) }.average().toFloat()
    }

    /** The surface's top on screen at [e] (px): the pill's top at 0, the screen's at 1. */
    private fun surfaceTop(e: Float, pillTop: Float) = lerp(pillTop, 0f, e)

    /** A hand's drag: lands at [at], goes [dy] dp in small steps a frame apart, rests a moment, lets go. */
    private fun TouchInjectionScope.drag(at: Offset, dy: Float) {
        down(at)
        repeat(16) { moveBy(Offset(0f, dy * dp / 16), 16) }
        repeat(4) { moveBy(Offset.Zero, 16) }
        up()
    }

    /** Starts the player gliding to [target] and stops the clock when it is about half way. */
    private fun midGlide(target: Float) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { if (target == 0f) ui.closePlayer() else ui.openPlayer() }
        var n = 0
        while (n++ < 60 && (if (target == 0f) ui.expand.value > 0.6f else ui.expand.value < 0.35f)) rule.mainClock.advanceTimeByFrame()
        val e = ui.expand.value
        assertTrue("mid glide at $e", e > 0.05f && e < 0.95f)
    }

    private fun land() { rule.mainClock.autoAdvance = true; rule.mainClock.advanceTimeBy(2000); rule.waitForIdle() }

    private fun openFully() { ui.scope.launch { ui.expand.snapTo(1f) }; rule.waitForIdle() }

    @Test fun closingAnUpwardScrollOutsideThePillScrollsTheListAndNeverReopens() {
        val pillTop = pill().top
        openFully()
        val before = rows()
        midGlide(0f)
        val e = ui.expand.value
        // Above the shrinking surface (out of the slop), over the list: its rows are drawn again from the first frame of the close.
        val y = surfaceTop(e, pillTop) - 40 * dp
        assertTrue("room above the surface", y > 180 * dp)
        rule.onRoot().performTouchInput { drag(Offset(size().width * 0.5f, y), -120f) }
        // Never taken: it went on closing all the while, and lands closed.
        assertTrue("expand ${ui.expand.value} after the scroll, $e before", ui.expand.value < e)
        land()
        assertEquals(0f, ui.expand.value, 0f)
        val d = moved(before, rows())
        assertTrue("the list moved $d px", d < -80 * dp)
    }

    @Test fun closingADragThatLandsOnTheShrinkingPlayerStillCatchesItAndCanOpenItAgain() {
        val pillTop = pill().top
        openFully()
        val before = rows()
        midGlide(0f)
        val e = ui.expand.value
        // On the surface, a little below its top edge (its cover's place).
        val y = surfaceTop(e, pillTop) + 60 * dp
        rule.onRoot().performTouchInput { down(Offset(size().width * 0.5f, y)); repeat(20) { moveBy(Offset(0f, -18f * dp), 16) }; up() }
        land()
        assertEquals(1f, ui.expand.value, 0f)
        assertEquals(0f, moved(before, rows()), 1f)
    }

    @Test fun closingATouchJustOutsideTheEdgeWithinTheSlopStillCatchesIt() {
        val pillTop = pill().top
        openFully()
        midGlide(0f)
        val e = ui.expand.value
        // 5 dp above the surface's top edge, under HIT_SLOP (8 dp).
        val y = surfaceTop(e, pillTop) - 5 * dp
        rule.onRoot().performTouchInput { down(Offset(size().width * 0.5f, y)); repeat(20) { moveBy(Offset(0f, -18f * dp), 16) }; up() }
        land()
        assertEquals(1f, ui.expand.value, 0f)
    }

    @Test fun openingADownwardScrollOutsideThePlayerScrollsTheListAndItStillOpens() {
        val pillTop = pill().top
        val before = rows()
        midGlide(1f)
        val e = ui.expand.value
        val top = surfaceTop(e, pillTop)
        assertTrue(top > 200 * dp)
        // Above the growing surface: a scroll back up the list (finger going down).
        rule.onRoot().performTouchInput { drag(Offset(size().width * 0.5f, top * 0.5f), 120f) }
        land()
        assertEquals(1f, ui.expand.value, 0f)
        val d = moved(before, rows())
        assertTrue("the list moved $d px", d > 80 * dp)
    }

    @Test fun openingADragThatLandsOnTheGrowingPlayerCatchesItAndCanCloseIt() {
        val pillTop = pill().top
        val before = rows()
        midGlide(1f)
        val e = ui.expand.value
        val y = surfaceTop(e, pillTop) + 40 * dp
        rule.onRoot().performTouchInput { down(Offset(size().width * 0.5f, y)); repeat(20) { moveBy(Offset(0f, 18f * dp), 16) }; up() }
        land()
        assertEquals(0f, ui.expand.value, 0f)
        assertEquals(0f, moved(before, rows()), 1f)
    }

    @Test fun openPlayerStillTakesADragAnywhere() {
        val s = size()
        // Open, anywhere outside a control: near the top, on the cover, under it. Down 400 dp closes it, as before.
        for (f in listOf(0.08f, 0.12f, 0.3f, 0.5f)) {
            openFully()
            rule.onRoot().performTouchInput { down(Offset(s.width * 0.5f, s.height * f)); repeat(16) { moveBy(Offset(0f, 25f * dp), 16) }; up() }
            land()
            assertEquals("from ${(f * 100).toInt()} % down", 0f, ui.expand.value, 0f)
        }
    }
}
