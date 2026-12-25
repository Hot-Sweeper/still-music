package app.still.music

import app.still.kit.*
import android.view.View
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.EqCurve
import app.still.music.ui.EqCurveCache
import app.still.music.ui.EqPlot
import app.still.music.ui.LocalFeel
import app.still.kit.Segmented
import app.still.music.ui.SoundSlider
import app.still.kit.StillThemed
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.eqStep
import app.still.kit.rememberFeel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** The equalizer's curve (EqCurve): dots that move in steps, scrolling past dots, a line through every dot; and Eq.response, the bands' real sound. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class EqCurveTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var view: View
    private lateinit var list: LazyListState
    private var gains by mutableStateOf(FloatArray(6))
    private val moves = mutableListOf<FloatArray>()
    private var dones = 0

    @After fun flat() { Sound.useGains(FloatArray(6)) }

    private fun show(start: FloatArray = FloatArray(6)) {
        Sound.useHaptics(true)
        gains = start
        rule.setContent {
            view = LocalView.current
            StillThemed("oled") {
                CompositionLocalProvider(LocalFeel provides rememberFeel()) {
                    list = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxWidth(), state = list) {
                        item { EqCurve(gains, Color.Black, onMove = { moves += it; gains = it }, onDone = { dones++ }) }
                        item { Spacer(Modifier.height(1500.dp)) }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun holdDot(i: Int) {
        rule.onRoot().performTouchInput {
            val y = (68f - gains[i] * 116f / 24f) * density
            down(Offset(EqPlot.x(Eq.BANDS[i]) * width, y))
        }
        rule.mainClock.advanceTimeBy(200)
        assertEquals(Tactile.constant(Tap.Arm), shadowOf(view).lastHapticFeedbackPerformed())
        assertTrue(moves.isEmpty())
    }

    private fun assertScrolledWithoutEditing(start: FloatArray) {
        rule.waitForIdle()
        assertTrue("the page scrolled", list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
        assertTrue("no transient sound changes", moves.isEmpty())
        assertArrayEquals(start, gains, 0f)
        assertEquals(0, dones)
    }

    @Test fun fastSwipeOnADotScrollsWithoutChangingAnyBand() {
        val start = floatArrayOf(4f, -3f, 0f, -2f, 0f, 5f)
        show(start.copyOf())
        rule.onNodeWithContentDescription("1k Hz band").performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, -15f * density), 12) }
            up()
        }
        assertScrolledWithoutEditing(start)
    }

    @Test fun pausingMidScrollNeverGrabsTheDot() {
        val start = floatArrayOf(2f, 0f, 0f, 0f, 0f, -3f)
        show(start.copyOf())
        val slop = rule.onRoot().fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        rule.onNodeWithContentDescription("1k Hz band").performTouchInput {
            down(center)
            moveBy(Offset(0f, -slop * 1.5f))
            moveBy(Offset(0f, -5f * density))
            advanceEventTime(250)
            repeat(3) { moveBy(Offset(0f, -6f * density)) }
            up()
        }
        assertScrolledWithoutEditing(start)
    }

    @Test fun releasingAHoldWithoutDraggingSavesNothing() {
        show()
        holdDot(3)
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(moves.isEmpty())
        assertEquals(0, dones)
    }

    @Test fun holdThenDragTracksTheFingerFromTheFirstMoveAndKeepsThePageStill() {
        show()
        holdDot(3)
        rule.onRoot().performTouchInput {
            // One quarter of the 116 dp gain range. Drift across a neighbouring column too.
            repeat(10) { moveBy(Offset(7f * density, -2.9f * density)) }
            up()
        }
        rule.waitForIdle()
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 6f, 0f, 0f), gains, 0f)
        for (g in moves) {
            for (k in 0 until 6) if (k != 3) assertEquals("band $k stays", 0f, g[k], 0f)
            assertEquals("a step of half a dB", g[3], eqStep(g[3]), 0f)
        }
        assertEquals(0, list.firstVisibleItemIndex)
        assertEquals(0, list.firstVisibleItemScrollOffset)
        assertEquals(1, dones)
    }

    @Test fun slowDragFromEmptySpaceScrollsEvenAfterAHold() {
        val start = floatArrayOf(0f, 0f, 0f, 0f, 6f, 0f)
        show(start.copyOf())
        rule.onRoot().performTouchInput { down(Offset(EqPlot.x(Eq.BANDS[4]) * width, 122f * density)) }
        rule.mainClock.advanceTimeBy(250)
        rule.onRoot().performTouchInput {
            repeat(24) { moveBy(Offset(0f, -3f * density), 32) }
            up()
        }
        assertScrolledWithoutEditing(start)
    }

    @Test fun steepSwipeAcrossCoverBounceAndCrossfadeScrolls() {
        var edits = 0
        rule.setContent {
            StillThemed("oled") {
                list = rememberLazyListState()
                LazyColumn(state = list) {
                    item { Spacer(Modifier.height(150.dp)) }
                    item {
                        SoundSlider("Bounce", "", 1f, 0f, 2f, 0f, listOf(0f, 1f), 10,
                            onMove = { edits++ }, onDone = { edits++ }, bare = true)
                    }
                    item { Segmented(listOf("Smooth", "Filter", "Both"), 0, { edits++ }, Modifier.fillMaxWidth()) }
                    item { Spacer(Modifier.height(1500.dp)) }
                }
            }
        }
        val slop = rule.onRoot().fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        for (label in listOf("Bounce", "Filter")) {
            val before = list.firstVisibleItemScrollOffset
            rule.onNodeWithContentDescription(label).performTouchInput {
                down(center)
                moveBy(Offset(1.2f * slop, -2f * slop), 40)
                repeat(2) { moveBy(Offset(5f * density, -12f * density), 40) }
                moveBy(Offset.Zero, 150)
                up()
            }
            rule.waitForIdle()
            assertTrue("$label scrolled", list.firstVisibleItemScrollOffset > before)
            assertEquals("no $label edits", 0, edits)
        }
    }

    @Test fun horizontalDragStillSelectsACrossfadeOption() {
        var selected by mutableStateOf(0)
        rule.setContent {
            StillThemed("oled") {
                list = rememberLazyListState()
                LazyColumn(state = list) {
                    item { Segmented(listOf("Smooth", "Filter", "Both"), selected, { selected = it }, Modifier.fillMaxWidth()) }
                    item { Spacer(Modifier.height(1500.dp)) }
                }
            }
        }
        rule.onNodeWithContentDescription("Smooth").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(width / 10f, -1f * density), 30) }
            moveBy(Offset.Zero, 150)
            up()
        }
        rule.waitForIdle()
        assertEquals(1, selected)
        assertEquals(0, list.firstVisibleItemScrollOffset)
    }

    @Test fun columnsSplitHalfwayBetweenTheDots() {
        for (i in Eq.BANDS.indices) assertEquals(i, EqPlot.band(EqPlot.x(Eq.BANDS[i])))
        assertEquals(0, EqPlot.band(0f))
        assertEquals(5, EqPlot.band(1f))
        val mid = (EqPlot.x(Eq.BANDS[2]) + EqPlot.x(Eq.BANDS[3])) / 2
        assertEquals(2, EqPlot.band(mid - 0.001f))
        assertEquals(3, EqPlot.band(mid + 0.001f))
    }

    @Test fun aDragMovesInHalfDecibelStepsAndFlatIsSticky() {
        val span = 1000f
        assertEquals(0f, EqPlot.drag(0f, -20f, span), 0f) // 0.48 dB: still flat
        assertEquals(1f, EqPlot.drag(0f, -40f, span), 0f)
        assertEquals(-3.5f, EqPlot.drag(-2f, 62f, span), 0f)
        assertEquals(Eq.RANGE, EqPlot.drag(0f, -5000f, span), 0f)
    }

    @Test fun ticksEachDecibelAndLandsFirmAtZero() {
        show(floatArrayOf(0f, 0f, 3f, 0f, 0f, 0f))
        view.performHapticFeedback(-1)
        holdDot(2)
        rule.onRoot().performTouchInput {
            repeat(8) { moveBy(Offset(0f, -136f * density / 60f)) }
        }
        rule.waitForIdle()
        assertTrue(gains[2] > 3f)
        assertEquals(Tactile.constant(Tap.Tick), shadowOf(view).lastHapticFeedbackPerformed())
        // Back down, a little at a time: landing on flat is the firmer one.
        var landed = false
        for (n in 0 until 80) {
            rule.onRoot().performTouchInput { moveBy(Offset(0f, 136f * density / 120f)) }
            rule.waitForIdle()
            if (gains[2] == 0f) { assertEquals(Tactile.constant(Tap.Arm), shadowOf(view).lastHapticFeedbackPerformed()); landed = true; break }
        }
        assertTrue("reached flat", landed)
        rule.onRoot().performTouchInput { up() }
    }

    @Test fun doubleTapFlattensThatBand() {
        show(floatArrayOf(4f, -3f, 0f, 2f, 0f, 5f))
        rule.onRoot().performTouchInput { doubleClick(Offset(EqPlot.x(Eq.BANDS[1]) * width, 108f * density)) }
        rule.waitForIdle()
        assertArrayEquals(floatArrayOf(4f, 0f, 0f, 2f, 0f, 5f), gains, 0f)
        assertTrue(dones >= 1)
    }

    @Test fun eachDotIsAnAdjustableNodeWithItsBandAndValue() {
        show(floatArrayOf(0f, 0f, 0f, 3f, 0f, 0f))
        val dot = rule.onNodeWithContentDescription("1k Hz band")
        val c = dot.fetchSemanticsNode().config
        assertEquals("+3 dB", c[SemanticsProperties.StateDescription])
        assertEquals(3f, c[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        dot.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(5.2f)) }
        rule.waitForIdle()
        assertEquals(5f, gains[3], 0f)
        val flatten = dot.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Flatten this band", flatten.label)
        rule.runOnUiThread { flatten.action() }
        rule.waitForIdle()
        assertEquals(0f, gains[3], 0f)
        dot.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(-0.5f)) }
        rule.waitForIdle()
        assertEquals(-1f, gains[3], 0f)
    }

    @Test fun arrowKeysCanLeaveFlatAndAdjustTheFocusedBand() {
        show()
        val dot = rule.onNodeWithContentDescription("1k Hz band")
        dot.performSemanticsAction(SemanticsActions.RequestFocus)
        dot.performKeyInput { pressKey(Key.DirectionUp) }
        rule.waitForIdle()
        assertEquals(1f, gains[3], 0f)
        dot.performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        assertEquals(0f, gains[3], 0f)
    }

    @Test fun aSingleBandsResponsePeaksAtItsGainAtItsCentre() {
        val c = DoubleArray(30)
        for (i in 1..4) for (g in listOf(6f, -4.5f, 12f)) {
            val gs = FloatArray(6).also { it[i] = g }
            Eq.coefficients(gs, c)
            assertEquals("band $i at $g dB", g.toDouble(), Eq.response(c, Eq.BANDS[i]), 0.05)
            // And it falls away from there: an octave and a half off, less than half of it.
            assertTrue(abs(Eq.response(c, Eq.BANDS[i] * 2.83)) < abs(g) / 2)
        }
        // The shelves: half the gain at the corner, all of it out past it (Web Audio's shelves).
        for ((i, far) in listOf(0 to 20.0, 5 to 22000.0)) {
            val gs = FloatArray(6).also { it[i] = 8f }
            Eq.coefficients(gs, c)
            assertEquals(4.0, Eq.response(c, Eq.BANDS[i]), 0.1)
            assertTrue("shelf $i reaches most of its gain", Eq.response(c, far) > 6.5)
        }
    }

    @Test fun theResponseIsWhatTheSoundDoes() {
        // A sine through the song's own equalizer (Eq.samples, the audio path's reference) gains what Eq.response says.
        val g = floatArrayOf(5f, -3f, 2f, 4f, -6f, 3f)
        val c = DoubleArray(30)
        Eq.coefficients(g, c)
        val fs = Eq.CURVE_RATE
        for (f in listOf(45.0, 250.0, 700.0, 1700.0, 5000.0)) {
            val x = FloatArray(fs) { (0.2 * sin(2 * PI * f * it / fs)).toFloat() }
            val y = Eq.samples(x, g, fs)
            fun rms(a: FloatArray) = sqrt((fs / 2 until fs).sumOf { (a[it] * a[it]).toDouble() } / (fs / 2))
            val heard = 20 * log10(rms(y) / rms(x)) - 20 * log10(Eq.headroom(g))
            assertEquals("at $f Hz", Eq.response(c, f), heard, 0.1)
        }
    }

    @Test fun flatGainsDrawAFlatLine() {
        val cache = EqCurveCache()
        assertTrue(cache.build(FloatArray(6), 1080f, 400f, 30f))
        assertEquals(200f, cache.zero, 0.001f)
        for (x in 0..1080 step 5) assertEquals("at $x px", cache.zero, cache.yAt(x.toFloat()), 0.001f)
        // Built once: the same gains and size again change nothing (nothing is worked out per frame).
        assertTrue(!cache.build(FloatArray(6), 1080f, 400f, 30f))
    }

    @Test fun theLinePassesThroughEveryDot() {
        val cache = EqCurveCache()
        val w = 1080f; val h = 400f; val inset = 30f
        for (g in listOf(floatArrayOf(4f, 2f, -1.5f, 0f, 3f, 5f), floatArrayOf(3f, 1.5f, 0f, -1f, -2f, -3f), floatArrayOf(-12f, 12f, -12f, 12f, -12f, 12f), Sound.PRESETS.getValue("bass"))) {
            cache.build(g, w, h, inset)
            for (i in g.indices) {
                val x = EqPlot.x(Eq.BANDS[i]) * w
                assertEquals("dot $i of ${g.toList()}", cache.y(g[i]), cache.yAt(x), 0.5f)
                // Where the path's segments end, too: the knots are the dots.
                assertEquals(x, cache.kx[i + 1], 0.001f); assertEquals(cache.y(g[i]), cache.ky[i + 1], 0.001f)
            }
            // Flat out from the end dots to the edges.
            assertEquals(cache.y(g[0]), cache.yAt(0f), 0.5f)
            assertEquals(cache.y(g[5]), cache.yAt(w), 0.5f)
        }
    }

    @Test fun neverOvershootsBetweenTheDots() {
        val cache = EqCurveCache()
        val w = 1080f
        // Two equal neighbours (400 Hz and 1 kHz at +2): level between them, not a bump.
        val g = floatArrayOf(5f, -3f, 2f, 2f, -6f, 3f)
        cache.build(g, w, 400f, 30f)
        val a = EqPlot.x(Eq.BANDS[2]) * w; val b = EqPlot.x(Eq.BANDS[3]) * w
        var x = a
        while (x <= b) { assertEquals("at $x px", cache.y(2f), cache.yAt(x), 0.5f); x += 2f }
        // And between any two dots the line stays between their heights.
        for (i in 0 until 5) {
            val x0 = EqPlot.x(Eq.BANDS[i]) * w; val x1 = EqPlot.x(Eq.BANDS[i + 1]) * w
            val lo = minOf(cache.y(g[i]), cache.y(g[i + 1])); val hi = maxOf(cache.y(g[i]), cache.y(g[i + 1]))
            var t = x0
            while (t <= x1) { val y = cache.yAt(t); assertTrue("between $i and ${i + 1} at $t: $y", y >= lo - 0.5f && y <= hi + 0.5f); t += 2f }
        }
        // A boost lifts the line above the 0 dB line there.
        cache.build(floatArrayOf(0f, 0f, 0f, 6f, 0f, 0f), w, 400f, 30f)
        assertTrue(cache.yAt(EqPlot.x(1000.0) * w) < cache.zero - 40f)
    }

    @Test fun theGlobalEqualizerKeepsItsOwnDots() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Sound.init(ctx)
        Sound.usePreset("bass")
        assertEquals("bass", Sound.preset)
        assertArrayEquals(Sound.PRESETS["bass"], Sound.gains, 0f)
        // Moving a dot: heard, not kept, until it lets go.
        Sound.useGains(floatArrayOf(6f, 4f, 1f, 2.5f, 0f, 0f), keep = false)
        assertEquals("custom", Sound.preset)
        Sound.init(ctx)
        assertEquals("bass", Sound.preset)
        Sound.useGains(floatArrayOf(6f, 4f, 1f, 2.5f, 0f, 0f))
        Sound.init(ctx)
        assertEquals("custom", Sound.preset)
        assertArrayEquals(floatArrayOf(6f, 4f, 1f, 2.5f, 0f, 0f), Sound.gains, 0f)
        assertEquals(2.5f, Sound.gainAt(1000f), 0.001f)
        Sound.usePreset("flat")
        Sound.init(ctx)
        assertEquals("flat", Sound.preset)
    }
}
