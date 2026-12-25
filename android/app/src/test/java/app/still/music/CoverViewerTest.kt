package app.still.music

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.CoverViewer
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.ViewerMath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The cover viewer (ui/CoverViewer.kt) under injected fingers: the pinch keeps the picture's point under the
 * fingers' middle, a finger lifting or landing moves nothing, it springs back within bounds, a flick carries on
 * by its speed times 0.12, taps and double taps, Back, and corners that look what they should at every frame.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverViewerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dp get() = rule.activity.resources.displayMetrics.density
    private val v: CoverViewer get() = ui.viewer

    @Before fun setUp() {
        lib = Fixtures.load()
        // The big picture is "loaded" at once, without a home to ask.
        Covers.putFull("", null)
    }

    @After fun tearDown() {
        android.provider.Settings.Global.putFloat(rule.activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun show() {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun settle(ms: Long = 1500) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    private fun playlist() { show(); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); settle() }
    private fun album() { show(); ui.push(Route.Album("Orbit|Mara Vale")); settle() }

    private fun covers() = rule.onAllNodesWithContentDescription("Cover")

    /** Opens the [i]th cover of the header and lets it land. */
    private fun open(i: Int = 0, land: Boolean = true) {
        covers()[i].performClick()
        // Its first frame: the view is there, the picture still in its place on the page.
        if (land) settle() else { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
    }

    private fun centre() = Offset(v.frame!!.width / 2f, v.frame!!.height / 2f)
    private fun near(a: Offset, b: Offset, tol: Float = 1f) = abs(a.x - b.x) <= tol && abs(a.y - b.y) <= tol

    /** The radius the picture's layer has at corner [i] (its own px). */
    private fun layerRadius(i: Int): Float {
        val f = v.frame!!
        val o = v.outline(Size(f.w, f.h)) as Outline.Rounded
        return when (i) { 0 -> o.roundRect.topLeftCornerRadius.x; 1 -> o.roundRect.topRightCornerRadius.x; 2 -> o.roundRect.bottomRightCornerRadius.x; else -> o.roundRect.bottomLeftCornerRadius.x }
    }

    /* ------------------------------------------------------------ open */

    @Test fun opensFromTheHeaderAndLandsAtFit() {
        album()
        open()
        assertTrue(v.isOpen)
        val f = v.frame!!
        // 48 dp free on each side of the phone's width, centred.
        assertEquals(48 * dp, f.left, 1f)
        assertEquals(f.width - 2 * 48 * dp, f.w, 1f)
        assertEquals((f.height - f.h) / 2f, f.top, 1f)
        assertEquals(1f, v.p, 0f); assertEquals(1f, v.z, 0f); assertEquals(1f, v.scale(), 1e-4f)
    }

    @Test fun cornersLookTheirSizeAtEveryFrame() {
        album()
        rule.mainClock.autoAdvance = false
        open(land = false)
        val r16 = 16 * dp; val r14 = 14 * dp
        // Before the first step: the page's own corners (Corners.BIG), on a layer scaled down to the page's size.
        for (i in 0..3) assertEquals(r16, v.look(i), 0.01f)
        // The 232 dp cover against the 316 dp big place.
        assertEquals(232f / 316f, v.scale(), 0.01f)
        var frames = 0
        var lastScale = v.scale()
        while (frames < 60) {
            val s = v.scale()
            for (i in 0..3) assertEquals("corner $i at frame $frames", v.look(i), layerRadius(i) * s, 0.01f)
            rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
            frames++
            lastScale = v.scale()
        }
        assertEquals(1f, lastScale, 1e-4f)
        for (i in 0..3) { assertEquals(r14, v.look(i), 0.01f); assertEquals(r14, layerRadius(i), 0.01f) }
        // Zoomed in, they still look 14 dp: the layer's radius is 14 dp over the zoom.
        rule.mainClock.autoAdvance = true
        doubleTap(centre())
        settle()
        assertEquals(2.5f, v.z, 1e-3f)
        for (i in 0..3) { assertEquals(r14, layerRadius(i) * v.scale(), 0.01f); assertEquals(r14 / 2.5f, layerRadius(i), 0.01f) }
    }

    @Test fun aMosaicPictureStartsWithOnlyItsSharedCornerRound() {
        playlist()
        rule.mainClock.autoAdvance = false
        val r16 = 16 * dp
        // The four in order: top left, top right, bottom left, bottom right; corners are tl, tr, br, bl.
        val shared = listOf(0, 1, 3, 2)
        for (q in 0..3) {
            open(q, land = false)
            for (c in 0..3) assertEquals("picture $q corner $c", if (c == shared[q]) r16 else 0f, v.look(c), 0.01f)
            // It starts where it is on the page: the quarter of the 232 dp cover.
            assertEquals(116 * dp, v.scale() * minOf(v.frame!!.w, v.frame!!.h), 2f)
            repeat(60) { rule.mainClock.advanceTimeByFrame() }
            rule.waitForIdle()
            for (c in 0..3) assertEquals(14 * dp, v.look(c), 0.01f)
            rule.runOnUiThread { v.close() }
            repeat(60) { rule.mainClock.advanceTimeByFrame() }
            rule.waitForIdle()
            assertNull(v.shown)
        }
    }

    /* ------------------------------------------------------------ pinch */

    private fun pinchTo(a: Offset, b: Offset, steps: Int, from: Pair<Offset, Offset>, check: (Offset) -> Unit = {}) {
        for (s in 1..steps) {
            val k = s.toFloat() / steps
            val p0 = from.first + (a - from.first) * k
            val p1 = from.second + (b - from.second) * k
            rule.onRoot().performTouchInput { updatePointerTo(0, p0); updatePointerTo(1, p1); move(16) }
            check((p0 + p1) / 2f)
        }
    }

    @Test fun pinchKeepsThePointUnderTheFingers() {
        album(); open()
        val c = centre()
        val a0 = c + Offset(-100f, 30f); val b0 = c + Offset(100f, -30f)
        rule.onRoot().performTouchInput { down(0, a0); down(1, b0) }
        val u = v.toPicture((a0 + b0) / 2f)
        var worst = 0f
        val log = StringBuilder()
        val check = { m: Offset -> val at = v.toScreen(u); worst = maxOf(worst, abs(at.x - m.x), abs(at.y - m.y)); log.append("\n z ${v.z} x ${v.x} y ${v.y} at $at m $m"); Unit }
        // Apart to 3.5 times the spread round the middle, then apart again while the middle drifts right and down
        // (once zoomed in far enough that the picture can move that way at all).
        val a1 = c + Offset(-350f, 105f); val b1 = c + Offset(350f, -105f)
        pinchTo(a1, b1, 20, a0 to b0, check)
        assertEquals(3.5f, v.z, 1e-3f)
        val drift = Offset(60f, 40f)
        pinchTo(c + drift + Offset(-450f, 135f), c + drift + Offset(450f, -135f), 20, a1 to b1, check)
        assertEquals(4.5f, v.z, 1e-3f)
        assertTrue("the point drifted $worst px from the fingers' middle$log", worst <= 1f)
        rule.onRoot().performTouchInput { up(1); up(0) }
        settle()
        assertTrue(v.isOpen)
        assertEquals(4.5f, v.z, 1e-3f)
    }

    @Test fun liftingAFingerMovesNothing() {
        album(); open()
        val c = centre()
        val a0 = c + Offset(-90f, 0f); val b0 = c + Offset(90f, 0f)
        rule.onRoot().performTouchInput { down(0, a0); down(1, b0) }
        pinchTo(c + Offset(-300f, 40f), c + Offset(300f, 40f), 12, a0 to b0)
        val before = floatArrayOf(v.z, v.x, v.y)
        rule.onRoot().performTouchInput { up(1) }
        assertEquals(before[0], v.z, 1e-4f); assertEquals(before[1], v.x, 0.5f); assertEquals(before[2], v.y, 0.5f)
        // The finger left carries on alone, the point under it staying there.
        val f0 = c + Offset(-300f, 40f)
        val u = v.toPicture(f0)
        for (s in 1..10) {
            val at = f0 + Offset(8f * s, -5f * s)
            rule.onRoot().performTouchInput { moveTo(0, at, 16) }
            assertTrue("one finger: ${v.toScreen(u)} vs $at", near(v.toScreen(u), at))
        }
        // A second finger landing again: nothing moves either.
        val again = floatArrayOf(v.z, v.x, v.y)
        rule.onRoot().performTouchInput { down(1, c + Offset(200f, 300f)) }
        assertEquals(again[0], v.z, 1e-4f); assertEquals(again[1], v.x, 0.5f); assertEquals(again[2], v.y, 0.5f)
        rule.onRoot().performTouchInput { up(1); up(0) }
        settle()
    }

    @Test fun liftingAFingerInTheRubberBandMovesNothing() {
        album(); open()
        val c = centre()
        val a0 = c + Offset(-200f, 0f); val b0 = c + Offset(200f, 0f)
        rule.onRoot().performTouchInput { down(0, a0); down(1, b0) }
        // Pinched in under 1x, and pulled aside: zoom and place both in their rubber bands.
        pinchTo(c + Offset(-40f, 200f), c + Offset(80f, 200f), 12, a0 to b0)
        assertTrue("under 1x: ${v.z}", v.z < 1f)
        val before = floatArrayOf(v.z, v.x, v.y)
        rule.onRoot().performTouchInput { up(1) }
        assertEquals(before[0], v.z, 1e-4f); assertEquals(before[1], v.x, 0.5f); assertEquals(before[2], v.y, 0.5f)
        rule.onRoot().performTouchInput { moveBy(0, Offset(0f, 1f), 16) }
        assertEquals(before[2], v.y, 1f)
        rule.onRoot().performTouchInput { up(0) }
        settle()
        assertEquals(1f, v.z, 1e-3f); assertEquals(0f, v.x, 0.5f); assertEquals(0f, v.y, 0.5f)
    }

    /* ------------------------------------------------------------ one finger */

    @Test fun pullsGiveAndSpringBackWithinBounds() {
        album(); open()
        val c = centre()
        // At fit a pull gives a third of the way (0.35) and comes back to the middle.
        rule.onRoot().performTouchInput { down(c); repeat(30) { moveBy(Offset(10f, 0f), 16) }; repeat(8) { moveBy(Offset.Zero, 16) } }
        val slop = android.view.ViewConfiguration.get(rule.activity).scaledTouchSlop
        assertEquals((300f - slop) * ViewerMath.EDGE, v.x, 12f)
        rule.onRoot().performTouchInput { up() }
        settle()
        assertEquals(0f, v.x, 0.5f); assertEquals(0f, v.y, 0.5f)
        // Zoomed, pulled far past the left edge: it springs back with no gap at that edge.
        doubleTap(c); settle()
        rule.onRoot().performTouchInput { down(c); repeat(60) { moveBy(Offset(20f, 0f), 16) }; repeat(10) { moveBy(Offset.Zero, 16) }; up() }
        settle()
        val f = v.frame!!
        assertEquals(f.rangeX(v.z).endInclusive, v.x, 0.5f)
        assertEquals(0f, f.left + v.x, 0.5f) // the picture's left edge on the screen's
    }

    @Test fun aFlickCarriesOnByItsSpeed() {
        album(); open()
        val c = centre()
        doubleTap(c); settle()
        val f = v.frame!!
        rule.onRoot().performTouchInput { down(c); repeat(4) { moveBy(Offset(0f, 0f), 8) }; repeat(8) { moveBy(Offset(20f, -10f), 8) } }
        val x = v.x; val y = v.y
        rule.onRoot().performTouchInput { up() }
        // 20 px and 10 px every 8 ms: 2500 and 1250 px/s.
        assertEquals(2500f, v.lastFlick.x, 200f)
        // Up and down the picture fits at 2.5x, so that way it only gave (0.35 of the finger's way).
        assertEquals(-1250f * ViewerMath.EDGE, v.lastFlick.y, 50f)
        assertEquals((x + v.lastFlick.x * ViewerMath.FLICK).coerceIn(f.rangeX(v.z)), v.gx, 0.5f)
        assertEquals((y + v.lastFlick.y * ViewerMath.FLICK).coerceIn(f.rangeY(v.z)), v.gy, 0.5f)
        assertTrue("it carries on: ${v.gx} from $x", v.gx > x + 100f)
        settle()
        assertEquals(v.gx, v.x, 0.5f)
    }

    /* ------------------------------------------------------------ taps */

    private fun doubleTap(at: Offset) {
        rule.onRoot().performTouchInput { down(at); up(); advanceEventTime(90); down(at); up() }
    }

    @Test fun doubleTapZoomsThereAndBack() {
        album(); open()
        val at = centre() + Offset(60f, -40f)
        val u = v.toPicture(at)
        doubleTap(at); settle()
        assertEquals(2.5f, v.z, 1e-3f)
        // Across it stays under the tap; up and down a picture that fits the screen's height at 2.5x is centred.
        assertEquals(at.x, v.toScreen(u).x, 1f)
        assertEquals(v.frame!!.rangeY(2.5f).start, v.y, 0.5f)
        doubleTap(at); settle()
        assertEquals(1f, v.z, 1e-3f); assertEquals(0f, v.x, 0.5f); assertEquals(0f, v.y, 0.5f)
        assertTrue(v.isOpen)
    }

    @Test fun aSingleTapAtFitCloses() {
        album(); open()
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { click(centre()) }
        // It waits only for a double tap's time.
        rule.mainClock.advanceTimeBy(200); rule.waitForIdle()
        assertTrue(v.isOpen)
        rule.mainClock.advanceTimeBy(150); rule.waitForIdle()
        assertTrue(v.closing)
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        assertNull(v.shown)
        rule.mainClock.autoAdvance = true
        // Its place on the page shows the cover again, and a tap opens it again.
        open()
        assertTrue(v.isOpen)
    }

    @Test fun aSingleTapZoomedZoomsOut() {
        album(); open()
        doubleTap(centre()); settle()
        rule.onRoot().performTouchInput { click(centre()) }
        settle()
        assertEquals(1f, v.z, 1e-3f)
        assertTrue(v.isOpen)
    }

    @Test fun backCloses() {
        album(); open()
        doubleTap(centre()); settle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertTrue(v.closing)
        rule.mainClock.autoAdvance = true
        settle()
        assertNull(v.shown)
        // The page is still there (Back closed the cover, not the page).
        assertTrue(ui.stack().size > 1)
    }

    @Test fun talkBackHasCloseAndADescription() {
        album(); open()
        val node = rule.onAllNodesWithContentDescription("Cover of Orbit")[0].fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertTrue(actions.any { it.label == "Close" })
        assertNotNull(node.config.getOrNull(SemanticsProperties.PaneTitle))
        rule.runOnUiThread { actions.first { it.label == "Close" }.action() }
        settle()
        assertNull(v.shown)
    }

    @Test fun theBigPictureTakesOver() {
        val big = Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888).asImageBitmap()
        // Orbit's cover is Satellites'.
        Covers.putFull("satellites", big)
        album(); open()
        rule.waitUntil(5000) { v.shown?.big != null }
        assertTrue(v.shown!!.big === big)
        Covers.putFull("satellites", null)
    }

    @Test fun reducedMotionFadesAndStillPinches() {
        android.provider.Settings.Global.putFloat(rule.activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        album()
        rule.mainClock.autoAdvance = false
        open(land = false)
        // No flight: it is in its big place at once and fades in.
        assertEquals(1f, v.p, 0f)
        assertEquals(1f, v.scale(), 1e-4f)
        assertEquals(0f, v.fade, 0.01f)
        rule.mainClock.advanceTimeBy(80); rule.waitForIdle()
        assertTrue("fading in: ${v.fade}", v.fade in 0.2f..0.8f)
        rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        assertEquals(1f, v.fade, 0f)
        rule.mainClock.autoAdvance = true
        val c = centre()
        val a0 = c + Offset(-100f, 0f); val b0 = c + Offset(100f, 0f)
        rule.onRoot().performTouchInput { down(0, a0); down(1, b0) }
        val u = v.toPicture(c)
        pinchTo(c + Offset(-250f, 0f), c + Offset(250f, 0f), 10, a0 to b0)
        assertEquals(2.5f, v.z, 1e-3f)
        assertTrue(near(v.toScreen(u), c))
        rule.onRoot().performTouchInput { up(1); up(0) }
        rule.waitForIdle()
        assertFalse(v.closing)
    }
}
