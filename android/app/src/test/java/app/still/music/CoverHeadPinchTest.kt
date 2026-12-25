package app.still.music

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.CoverLift
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A collection page's header cover (CoverPinch.kt, pinchableCover): two fingers zoom it where it is at once,
 * as Now Playing's cover, with no tap first; it springs back on release. One finger still taps it big
 * (CoverViewer.kt) and still scrolls the page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverHeadPinchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library

    @Before fun setUp() {
        lib = Fixtures.load()
        Covers.putFull("", null)
    }

    @After fun tearDown() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun settle(ms: Long = 1500) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    private fun page(route: Route) {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.select(Page.Library)
        rule.waitForIdle()
        ui.push(route)
        settle()
    }

    /** The header cover on screen (the open page's). */
    private fun lift(): CoverLift = ui.lifts.single { it.coords?.isAttached == true }

    private fun bounds(): Rect {
        val c = lift().coords!!
        return Rect(c.localToRoot(Offset.Zero), c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat())))
    }

    /** Where the cover's point [u] (from its centre, unzoomed) is drawn now. */
    private fun drawn(b: Rect, u: Offset): Offset { val p = lift().pinch; return b.center + p.pan + u * p.scale }

    private fun pinch(shot: String?, reduced: Boolean = false) {
        val before = bounds()
        val stack = ui.stack().size
        rule.mainClock.autoAdvance = false
        val from = before.center + Offset(-0.12f, -0.08f) * before.width
        val to = from + Offset(0.2f, 0.15f) * before.width
        val half = Offset(before.width * 0.12f, 0f)
        val u = from - before.center
        // No tap first: both fingers land and move.
        rule.onRoot().performTouchInput {
            down(0, from - half)
            down(1, from + half)
            updatePointerTo(0, to - half * 1.8f)
            updatePointerTo(1, to + half * 1.8f)
            move(16)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        val p = lift().pinch
        assertEquals(1.8f, p.scale, 0.01f)
        assertEquals(1f, p.shade, 0f)
        assertTrue("the point left the fingers: ${drawn(before, u)} vs $to", (drawn(before, u) - to).getDistance() < 2f)
        assertNull(ui.viewer.shown)
        if (shot != null) rule.onRoot().captureRoboImage("${System.getProperty("still.shots")}/$shot")
        rule.onRoot().performTouchInput { up(1) }
        rule.mainClock.advanceTimeBy(80)
        if (reduced) assertEquals(1f, p.scale, 0f)
        else assertTrue("returning: ${p.scale}", p.scale > 1f && p.scale < 1.8f)
        // The finger left behind neither scrolls the page nor taps the cover big.
        rule.onRoot().performTouchInput { moveTo(0, before.center + Offset(0f, -before.height)); up(0) }
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(1f, p.scale, 0f)
        assertEquals(Offset.Zero, p.pan)
        assertEquals(0f, p.shade, 0f)
        assertNull(ui.viewer.shown)
        assertEquals(stack, ui.stack().size)
        assertEquals(before, bounds())
    }

    @Test fun playlistMosaicZoomsWithTwoFingersAtOnce() {
        page(Route.Playlist(Fixtures.playlistId))
        pinch("cover-head-pinch-playlist-oled.png")
    }

    @Test fun albumZoomsWithTwoFingersAtOnce() {
        page(Route.Album("Orbit|Mara Vale"))
        pinch("cover-head-pinch-album-oled.png")
    }

    @Test fun artistZoomsWithTwoFingersAtOnce() {
        page(Route.Artist("Mara Vale"))
        pinch(null)
    }

    @Test @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun wideHeaderZoomsOverTheSongs() {
        page(Route.Playlist(Fixtures.playlistId))
        pinch("cover-head-pinch-wide-oled.png")
    }

    @Test fun reducedMotionZoomsAndRestsWithoutTravel() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        page(Route.Playlist(Fixtures.playlistId))
        pinch(null, reduced = true)
    }

    @Test fun oneFingerTapStillShowsItBig() {
        page(Route.Playlist(Fixtures.playlistId))
        val b = bounds()
        rule.onRoot().performTouchInput { click(b.center + Offset(-b.width / 4f, -b.height / 4f)) }
        settle()
        assertTrue(ui.viewer.isOpen)
        assertEquals(0f, lift().pinch.shade, 0f)
    }

    @Test fun oneFingerDragStillScrolls() {
        page(Route.Playlist(Fixtures.playlistId))
        val b = bounds()
        rule.onRoot().performTouchInput {
            down(b.center)
            moveTo(b.center + Offset(0f, -b.height * 0.4f), 120)
            moveTo(b.center + Offset(0f, -b.height * 0.8f), 120)
            up()
        }
        settle()
        val after = bounds()
        // The fixture's list is short: it scrolls to its end, well past the touch slop.
        assertTrue("did not scroll: $b to $after", b.top - after.top > b.height * 0.3f)
        assertEquals(1f, lift().pinch.scale, 0f)
        assertEquals(0f, lift().pinch.shade, 0f)
        assertFalse(ui.viewer.isOpen)
    }
}
