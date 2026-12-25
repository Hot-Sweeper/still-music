package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.SearchAt
import app.still.music.ui.SearchSeen
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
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

private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

/**
 * Search opening and closing frame by frame, on the test's own clock (DESIGN.md, Navigation: one motion from
 * finger down to landed). Every part travels one way only: the field, the results, the page under search. A
 * release carries on at the speed the finger had (no jump in position or speed), the field lands exactly on
 * Home's pill, and a short swipe goes back open along the same path. With STILL_MUSIC_SHOTS and Roborazzi's
 * record switch, every frame is kept as a picture (searchflow/), for strips.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchFlowTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.found(Fixtures.found()[1]), Recent.Entry.artist("Neon Harbor"), Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.song("paper-moons")))
        deck.currentId = "night-drive"; deck.playing = true; deck.durationMs = 214_000; deck.position = 74_000
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Sound.useHaptics(true)
        TestInsets.top = 48.dp
    }

    @After fun tearDown() { TestInsets.top = null; rule.mainClock.autoAdvance = true }

    private fun show(layout: NavLayout = NavLayout.Swipe) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(3000) // the page dots fade
        rule.waitForIdle()
    }

    private fun open(words: String? = "night") {
        rule.runOnUiThread { ui.openSearch(SearchAt.Top) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        if (words != null) {
            rule.onNode(hasSetTextAction()).performTextInput(words)
            rule.mainClock.advanceTimeBy(1600)
            rule.waitForIdle()
        }
    }

    /** On the field's glass, beside its words (a finger on the words themselves would be the text field's). */
    private fun glass() = rule.onNode(hasTestTag("searchField")).fetchSemanticsNode().boundsInRoot.let { Offset(it.left + 28f * 3f, it.center.y) }
    private fun pill() = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
    private fun fieldNode() = rule.onAllNodes(hasTestTag("searchField")).fetchSemanticsNodes().firstOrNull()

    /** One frame as drawn: search's progress, the field's top, the results' and the page's offsets (px), the page pulled. */
    private data class Frame(val k: Float, val searching: Boolean, val field: Float, val results: Float, val under: Float, val page: Float, val holding: Boolean)

    private var shot = 0
    private var shotName = ""

    private fun sample(holding: Boolean): Frame {
        val img = rule.onRoot().captureToImage() // draws the frame, so SearchSeen holds what it drew
        if (shotName.isNotEmpty()) rule.onRoot().captureRoboImage("$dir/searchflow/$shotName/${"%03d".format(shot++)}.png")
        img.width
        val f = fieldNode()
        return Frame(ui.searchK.value, ui.searching, f?.boundsInRoot?.top ?: Float.NaN, SearchSeen.results, SearchSeen.under, SearchSeen.page, holding)
    }

    private fun frame(holding: Boolean = false): Frame { rule.mainClock.advanceTimeByFrame(); return sample(holding) }

    /** Frames after the finger lifted, until search has landed (closed, or open and still). */
    private fun settle(out: MutableList<Frame>, max: Int = 90) {
        for (i in 0 until max) {
            val f = frame()
            out += f
            if (!f.searching) return
            if (f.k >= 1f && out.size > 2 && out[out.size - 2].k >= 1f) return
        }
    }

    /** [values] go one way only ([up]: never down the screen, else never up), within a hair. */
    private fun assertOneWay(what: String, values: List<Float>, up: Boolean) {
        val v = values.filter { !it.isNaN() }
        for (i in 1 until v.size) {
            val d = v[i] - v[i - 1]
            assertTrue("$what turned back at frame $i: ${v[i - 1]} -> ${v[i]} (all: ${v.map { "%.1f".format(it) }})", if (up) d <= 0.5f else d >= -0.5f)
        }
    }

    /** No step in [values] at [at] (the release) jumps: its speed there differs from the frame before by at most [px]. */
    private fun assertNoJump(what: String, values: List<Float>, at: Int, px: Float) {
        if (at < 2 || at + 1 >= values.size) return
        val before = values[at] - values[at - 1]
        val after = values[at + 1] - values[at]
        assertTrue("$what jumps at the release: $before then $after px a frame", kotlin.math.abs(after - before) <= px)
    }

    /** A finger on [start] moving [step] px up the screen [n] times, [ms] apart, then lifted: the frames, and where it lifted. */
    private fun swipe(start: Offset, step: Float, n: Int, ms: Long): Pair<MutableList<Frame>, Int> {
        val out = mutableListOf<Frame>()
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        out += frame(true)
        for (i in 1..n) {
            rule.onRoot().performTouchInput { advanceEventTime(ms); moveTo(start - Offset(0f, step * i)) }
            out += frame(true)
        }
        val lift = out.size - 1
        rule.onRoot().performTouchInput { advanceEventTime(ms); up() }
        settle(out)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        return out to lift
    }

    private fun log(name: String, frames: List<Frame>) {
        println("frames $name: " + frames.joinToString(" | ") { "k %.3f f %.1f r %.1f u %.1f p %.1f".format(it.k, it.field, it.results, it.under, it.page) })
    }

    private fun assertClosesOneWay(frames: List<Frame>, lift: Int, pillTop: Float) {
        log(shotName, frames)
        val moving = frames.filter { it.searching }
        assertTrue("it closed: ${frames.map { "%.2f".format(it.k) }}", !frames.last().searching)
        // The field settles down into the pill, the results leave upward, the page rises into place: each one way only.
        assertOneWay("field", moving.map { it.field }, up = false)
        assertOneWay("results", moving.map { it.results }, up = true)
        assertOneWay("page under", moving.map { it.under }, up = true)
        assertOneWay("progress", moving.map { it.k }, up = true)
        assertNoJump("results", frames.map { it.results }, lift, 6f)
        assertNoJump("field", frames.map { it.field }, lift, 6f)
        // The last frame still searching: the field exactly on the pill.
        assertEquals("field lands on the pill", pillTop, moving.last().field, 1f)
        assertFalse(ui.searching)
        assertEquals(pillTop, pill().top, 0.5f)
    }

    @Test fun aSwipeUpOnTheFieldClosesOneWay() {
        show()
        val pillTop = pill().top
        open()
        shotName = "close-swipe"
        val start = glass()
        val (frames, lift) = swipe(start, 14f, 18, 16)
        assertClosesOneWay(frames, lift, pillTop)
        // While the finger was on it, the field stayed about where it was (it does not run from the finger, nor with it).
        val held = frames.subList(0, lift + 1).map { it.field }
        assertTrue("field moved ${held.last() - held.first()} px under the finger", held.last() - held.first() < 3f * 20f)
    }

    @Test fun aSwipeUpOnTheResultsClosesOneWay() {
        show()
        val pillTop = pill().top
        open(words = null)
        val start = rule.onNodeWithText("Satellites").fetchSemanticsNode().boundsInRoot.center
        val (frames, lift) = swipe(start, 14f, 18, 16)
        assertClosesOneWay(frames, lift, pillTop)
        // The results followed the finger up while it was down.
        assertTrue(frames[lift].results < -3f * 20f)
    }

    @Test fun aFlickClosesOneWay() {
        show()
        val pillTop = pill().top
        open()
        shotName = "close-flick"
        val start = glass()
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf(sample(false))
        // 30 dp in 40 ms, leaving at 1100 dp/s: short of the threshold, fast enough to close.
        rule.onRoot().performTouchInput { swipeWithVelocity(start, start - Offset(0f, 30f * 3f), endVelocity = 1100f * 3f, durationMillis = 40) }
        settle(frames)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertClosesOneWay(frames, 0, pillTop)
    }

    @Test fun aShortSwipeGoesBackOpenTheSameWay() {
        show()
        open()
        shotName = "spring-back"
        val start = glass()
        val (frames, _) = swipe(start, 9f, 10, 40)
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        val far = frames.indices.minBy { frames[it].k }
        assertTrue("it moved away first", frames[far].k < 0.99f)
        val back = frames.subList(far, frames.size)
        assertOneWay("field going back", back.map { it.field }, up = true)
        assertOneWay("results going back", back.map { it.results }, up = false)
        assertOneWay("progress going back", back.map { it.k }, up = false)
        assertEquals(0f, back.last().results, 0.5f)
    }

    @Test fun theCloseButtonTakesTheSamePath() {
        show()
        val pillTop = pill().top
        open()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.hideKeyboard(); ui.query = "" }
        rule.runOnUiThread { ui.closeSearch() }
        val frames = mutableListOf(sample(false))
        settle(frames)
        rule.mainClock.autoAdvance = true
        assertClosesOneWay(frames, 0, pillTop)
    }

    @Test fun twoTabsSwipingTheBarDownClosesOneWay() {
        show(NavLayout.TwoTabs)
        rule.runOnUiThread { ui.openSearch(SearchAt.Bar) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        shotName = "bar-close"
        // On the bar's glass, beside the words.
        val start = rule.onNode(hasTestTag("searchField")).fetchSemanticsNode().boundsInRoot.let { Offset(it.left - 20f * 3f, it.center.y) }
        val (frames, lift) = swipe(start, -14f, 18, 16)
        log(shotName, frames)
        assertFalse(ui.searching)
        val moving = frames.filter { it.searching }
        // The results leave downward with the finger and on, the bar stays where it rests, the page settles: one way each.
        assertOneWay("results", moving.map { it.results }, up = false)
        assertOneWay("bar", moving.map { it.field }, up = false)
        assertOneWay("page under", moving.map { it.under }, up = false)
        assertOneWay("progress", moving.map { it.k }, up = true)
        assertNoJump("results", frames.map { it.results }, lift, 6f)
        assertTrue(frames[lift].results > 3f * 20f)
    }

    @Test fun thePullOpensOneWay() {
        show()
        shotName = "pull-open"
        val pillTop = pill().top
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Frame>()
        // Where Home's pill is drawn while pulled: its own place (it keeps out of the page's way and rises) and the page's pull.
        val pillDrawn = mutableListOf<Float>()
        rule.onRoot().performTouchInput { down(start) }
        frames += frame(true); pillDrawn += pill().top + SearchSeen.page
        for (i in 1..30) {
            rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, 14f * i)) }
            frames += frame(true); pillDrawn += pill().top + SearchSeen.page
        }
        val lift = frames.size - 1
        rule.onRoot().performTouchInput { advanceEventTime(16); up() }
        settle(frames)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        log("pull", frames)
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        // Pulled: the page comes down with the finger, the pill rises toward the field's place.
        assertOneWay("page pulled", frames.subList(0, lift + 1).map { it.page }, up = false)
        assertOneWay("pill pulled", pillDrawn, up = true)
        assertTrue("the pill rose", pillDrawn.last() < pillTop - 3f * 10f)
        // Let go: the field rises on out of the pill to the top, the results rise into place, and the page goes on down
        // under search's ground (it never springs back up while it shows; back in place once covered).
        val after = frames.subList(lift + 1, frames.size)
        assertOneWay("field opening", after.map { it.field }, up = true)
        assertOneWay("results opening", after.map { it.results }, up = true)
        assertOneWay("page under search", after.filter { it.k < 0.999f }.map { it.page + it.under }, up = false)
        assertEquals("page back in place once covered", 0f, after.last().page, 0.5f)
        // The field starts where the pill was drawn, a frame's travel at most away.
        val first = after.first { !it.field.isNaN() }
        assertTrue("field starts ${first.field - pillDrawn.last()} px from the pulled pill", kotlin.math.abs(first.field - pillDrawn.last()) < 3f * 12f)
        assertTrue(pillTop > first.field)
    }
}
