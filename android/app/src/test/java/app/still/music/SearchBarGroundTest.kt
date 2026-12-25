package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Search over a page with its field at the top: the results never show through the field
 * (on a Pixel, December 2026: a found song's cover, title and download arrow drawn through the translucent bar).
 * The bar stands on its own ground; the list starts below it.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchBarGroundTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() {
        Toasts.dismiss()
        // Twenty rows: more than a screen.
        Recent.set(
            Fixtures.songs.map { Recent.Entry.song(it.id) } +
                listOf("Neon Harbor", "Ivy Lane", "The Quiet Hours", "Mara Vale", "Juno Park", "Solenne").map { Recent.Entry.artist(it) } +
                listOf(Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.album("Orbit|Mara Vale")),
        )
        deck.currentId = "night-drive"; deck.playing = true; deck.durationMs = 214_000; deck.position = 74_000
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        // A status bar as tall as a Pixel's, which Robolectric does not have.
        TestInsets.top = 48.dp
    }

    @After fun tearDown() { TestInsets.top = null }

    private fun show() {
        Nav.use(NavLayout.Swipe)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.openSearch(SearchAt.Top) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    /** The bar: from the screen's top edge to the field's pill (its one control is inside it). */
    private fun barBottom(): Float = maxOf(
        rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.bottom,
        rule.onNode(hasTestTag("searchField")).fetchSemanticsNode().boundsInRoot.bottom,
    )

    private fun width() = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
    private fun height() = rule.onRoot().fetchSemanticsNode().size.height.toFloat()

    /** Pixels above [bottom] px that differ between two pictures of the screen (a blinking cursor is a few dozen). */
    private fun differing(a: ImageBitmap, b: ImageBitmap, bottom: Int): Int {
        val pa = a.toPixelMap(); val pb = b.toPixelMap()
        var n = 0
        for (y in 0 until bottom) for (x in 0 until a.width) if (pa[x, y] != pb[x, y]) n++
        return n
    }

    @Test fun theFirstRowStartsBelowTheField() {
        show()
        val bar = barBottom()
        val recent = rule.onNode(hasText("Recent")).fetchSemanticsNode().boundsInRoot
        assertTrue("Recent at ${recent.top}, bar ends at $bar", recent.top >= bar)
        // Typed: the first result too.
        rule.onNode(hasSetTextAction()).performTextInput("neon")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val first = rule.onAllNodes(hasText("Neon Harbor")).fetchSemanticsNodes().filter { it.boundsInRoot.top > 0f }.minOf { it.boundsInRoot.top }
        assertTrue("first result at $first, bar ends at $bar", first >= barBottom())
    }

    @Test fun rowsScrolledUnderTheBarNeverShowThroughIt() {
        show()
        val bar = barBottom().toInt()
        val before = rule.onRoot().captureToImage()
        // Up a little, from mid list: the rows go under the bar.
        val w = width() / 2f
        rule.onRoot().performTouchInput { swipe(Offset(w, height() * 0.75f), Offset(w, height() * 0.75f - 400f * 3f), 1500) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        val scrolled = rule.onAllNodes(hasText("Satellites")).fetchSemanticsNodes().first().boundsInRoot.top
        assertTrue("the list did not scroll under the bar ($scrolled)", scrolled < bar)
        val after = rule.onRoot().captureToImage()
        // The bar looks exactly as before: the rows under it are covered by its ground, not seen through the glass.
        val changed = differing(before, after, bar)
        assertTrue("$changed pixels of the bar changed", changed < 400)
        assertEquals(1f, ui.searchK.value, 0.001f)
    }

    @Test fun shotResultsScrolledUnderTheBar() {
        show()
        // One letter: every song, artist and album with an e, more than a screen.
        rule.onNode(hasSetTextAction()).performTextInput("e")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val w = width() / 2f
        rule.onRoot().performTouchInput { swipe(Offset(w, height() * 0.7f), Offset(w, height() * 0.7f - 250f * 3f), 1200) }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/swipeup/c-13-results-scrolled-under-the-bar.png")
    }
}
