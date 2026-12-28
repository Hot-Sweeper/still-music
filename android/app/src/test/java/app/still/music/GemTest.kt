package app.still.music

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.GemPlay
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.hypot

/** The like (DESIGN.md, The like is a gem): played by every gem of the song from the library's moment, not the tap. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class GemTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val played = mutableListOf<Triple<String, String, Boolean>>()

    @Before fun setUp() {
        Toasts.dismiss()
        lib = Fixtures.load()
        deck.currentId = "paper-moons"
        deck.durationMs = 187_000
        GemPlay.onPlay = { id, where, on -> synchronized(played) { played += Triple(id, where, on) } }
    }

    @After fun tearDown() { GemPlay.onPlay = null }

    private fun show(player: Boolean) {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.waitForIdle()
        if (player) { rule.runOnIdle { ui.scope.launch { ui.expand.snapTo(1f) } }; rule.waitForIdle() }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
    }

    private fun density() = rule.density.density

    /** How many pixels differ between two frames in the ring between [inner] and [outer] dp round [c]. */
    private fun changed(a: ImageBitmap, b: ImageBitmap, c: androidx.compose.ui.geometry.Offset, inner: Float, outer: Float): Int {
        val pa = a.toPixelMap(); val pb = b.toPixelMap()
        val d = density()
        var n = 0
        val r = (outer * d).toInt()
        for (y in (c.y.toInt() - r)..(c.y.toInt() + r)) for (x in (c.x.toInt() - r)..(c.x.toInt() + r)) {
            if (x < 0 || y < 0 || x >= pa.width || y >= pa.height) continue
            val dist = hypot(x - c.x, y - c.y) / d
            if (dist < inner || dist > outer) continue
            if (pa[x, y] != pb[x, y]) n++
        }
        return n
    }

    private fun gemNow(): Rect = rule.onNodeWithContentDescription(StillMusicApp.text(R.string.unlike)).fetchSemanticsNode().boundsInRoot

    /** The gem of the row titled [title] that is on screen (the other pages' rows sit off to the side). */
    private fun rowGem(title: String): Rect {
        val w = rule.onRoot().fetchSemanticsNode().size.width
        fun Rect.shown() = left >= 0f && right <= w
        val rows = rule.onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.shown() }
        return rule.onAllNodesWithContentDescription(StillMusicApp.text(R.string.liked), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }.first { m -> m.shown() && rows.any { m.center.y > it.top - 8f && m.center.y < it.bottom + 40f * density() } }
    }

    @Test fun likingFromTheMenuPlaysOnTheRowAndOnNowPlaying() {
        show(player = true)
        rule.runOnIdle { ui.menu = Fixtures.t("paper-moons") }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText(StillMusicApp.text(R.string.like_tile)).performClick()
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        assertTrue(lib.isLiked("paper-moons"))
        val got = synchronized(played) { played.toList() }
        assertTrue("the row's gem played: $got", Triple("paper-moons", "row", true) in got)
        assertTrue("Now Playing's gem played: $got", Triple("paper-moons", "now playing", true) in got)
        assertTrue("the sheet's gem played: $got", Triple("paper-moons", "menu", true) in got)
        // Only that song's gems.
        assertTrue(got.all { it.first == "paper-moons" })
    }

    @Test fun doubleTappingTheCoverPlaysTheNowPlayingGemOnce() {
        show(player = true)
        val cover = rule.onNodeWithTag("big:paper-moons", useUnmergedTree = true)
        repeat(2) {
            cover.performTouchInput { doubleClick() }
            rule.mainClock.advanceTimeBy(900)
            rule.waitForIdle()
            assertTrue(lib.isLiked("paper-moons"))
        }
        assertEquals(1, synchronized(played) { played.count { it == Triple("paper-moons", "now playing", true) } })
    }

    @Test fun oneTapOnTheCoverPausesOrPlaysAndKeepsLikesAndSwipes() {
        show(player = true)
        val cover = rule.onNodeWithTag("big:paper-moons", useUnmergedTree = true)
        fun toggles() = deck.calls.count { it == "toggle" }
        // One tap pauses or plays, and likes nothing.
        cover.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        assertEquals(1, toggles())
        assertFalse(lib.isLiked("paper-moons"))
        cover.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        assertEquals(2, toggles())
        // The tap acts at once, with no wait for a possible second tap.
        cover.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(16); rule.waitForIdle()
        assertEquals(3, toggles())
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        // Two taps like; the second takes the first one's pause back, so the music goes on as it was.
        val playing = deck.playing
        cover.performTouchInput { doubleClick() }
        rule.mainClock.advanceTimeBy(900); rule.waitForIdle()
        assertTrue(lib.isLiked("paper-moons"))
        assertEquals(5, toggles())
        assertEquals(playing, deck.playing)
        // Swiping sideways (skip) or down (close the player) never pauses or plays.
        cover.performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(900); rule.waitForIdle()
        assertEquals(5, toggles())
        cover.performTouchInput { swipeDown() }
        rule.mainClock.advanceTimeBy(900); rule.waitForIdle()
        assertEquals(5, toggles())
    }

    @Test fun aLikeFromElsewhereOpensARingRoundNowPlayingsGem() {
        show(player = true)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { lib.toggleLike("paper-moons") }
        rule.mainClock.advanceTimeBy(300)
        val mid = rule.onRoot().captureToImage()
        rule.mainClock.advanceTimeBy(1500)
        val rest = rule.onRoot().captureToImage()
        val c = gemNow().center
        // The ring, beyond the stone (26 dp, at most 107 %): about 17 dp out from its centre by now.
        assertTrue(changed(mid, rest, c, 14f, 24f) > 30)
    }

    @Test fun aLikeFromElsewhereOpensARingRoundTheRowsGem() {
        show(player = false)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { lib.toggleLike("paper-moons") }
        rule.mainClock.advanceTimeBy(300)
        val mid = rule.onRoot().captureToImage()
        val c = rowGem("Paper Moons").center
        rule.mainClock.advanceTimeBy(1500)
        val rest = rule.onRoot().captureToImage()
        // The row's stone is 17 dp; its ring is about 10 dp out by now.
        assertTrue(changed(mid, rest, c, 9f, 14f) > 20)
    }

    @Test fun unlikingOnlySettlesWithNoRing() {
        deck.currentId = "night-drive"
        show(player = true)
        val c = gemNow().center
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { lib.toggleLike("night-drive") }
        val frames = listOf(50L, 70L, 60L, 60L).map { rule.mainClock.advanceTimeBy(it); rule.onRoot().captureToImage() }
        rule.mainClock.advanceTimeBy(1000)
        val rest = rule.onRoot().captureToImage()
        assertTrue(synchronized(played) { played.toList() }.contains(Triple("night-drive", "now playing", false)))
        // The stone (26 dp, never past 100 % here) moves; nothing beyond it ever shows.
        assertTrue("it settles", changed(frames[0], rest, c, 0f, 13f) > 0)
        frames.forEach { assertEquals(0, changed(it, rest, c, 13.5f, 34f)) }
    }

    @Test fun anUnlikedRowsGemGetsSmallToItsCentreAndGoes() {
        show(player = false)
        val c = rowGem("Night Drive").center
        rule.mainClock.autoAdvance = false
        val before = rule.onRoot().captureToImage()
        rule.runOnUiThread { lib.toggleLike("night-drive") }
        rule.mainClock.advanceTimeBy(64)
        val mid = rule.onRoot().captureToImage()
        rule.mainClock.advanceTimeBy(400)
        val rest = rule.onRoot().captureToImage()
        // Half way it is still there but smaller: its middle stays, its edge has gone (17 dp stone).
        assertTrue("still showing", changed(mid, rest, c, 0f, 4f) > 0)
        assertTrue("got smaller", changed(before, mid, c, 5f, 9f) > 0)
        assertEquals("never wider than it was", 0, changed(before, mid, c, 10f, 16f))
    }

    @Test fun withReducedMotionNothingMoves() {
        val cr = ApplicationProvider.getApplicationContext<Context>().contentResolver
        android.provider.Settings.Global.putFloat(cr, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            show(player = true)
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread { lib.toggleLike("paper-moons") }
            val frames = listOf(32L, 120L, 200L, 250L).map { rule.mainClock.advanceTimeBy(it); rule.onRoot().captureToImage() }
            rule.mainClock.advanceTimeBy(1500)
            val rest = rule.onRoot().captureToImage()
            val c = gemNow().center
            frames.forEach { assertEquals(0, changed(it, rest, c, 0f, 34f)) }
            assertTrue(synchronized(played) { played.toList() }.isEmpty())
        } finally {
            android.provider.Settings.Global.putFloat(cr, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }
}
