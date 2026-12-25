package app.still.music

import app.still.kit.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Chrome
import app.still.music.ui.SEARCH_FIELD_H
import app.still.music.ui.HOME_PILL_H
import app.still.music.ui.SearchAt
import app.still.music.ui.SearchFieldSeen
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import app.still.music.ui.hintAlpha
import app.still.music.ui.typedAlpha
import com.github.takahirom.roborazzi.captureRoboImage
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

private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

/**
 * The search pill (December 2026): the mini player's sibling in shape and size, one control at its end that
 * clears the words or, empty, closes search (no round button beside it), the words fading out as search closes so
 * the field lands in Home's pill as the pill itself, and a clear that fades them instead of cutting them.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchPillTest {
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
        TestInsets.top = 48.dp
    }

    @After fun tearDown() { TestInsets.top = null }

    private fun show(layout: NavLayout = NavLayout.Swipe, theme: String = "oled") {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(3000) // the page dots fade
        rule.waitForIdle()
    }

    private fun open(at: SearchAt = SearchAt.Top) {
        rule.runOnUiThread { ui.openSearch(at) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun type(words: String, waitFor: String = "Night Swim") {
        rule.onNode(hasSetTextAction()).performTextInput(words)
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodes(hasText(waitFor)).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun bounds(tag: String) = rule.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot
    private fun mini() = rule.onNode(hasContentDescription("Night Drive, Neon Harbor")).fetchSemanticsNode().boundsInRoot
    private fun width() = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
    private fun px(dp: Float) = dp * 3f // xxhdpi
    private fun clearCount() = rule.onAllNodes(hasContentDescription("Clear the search")).fetchSemanticsNodes().size
    private fun closeCount() = rule.onAllNodes(hasContentDescription("Close search")).fetchSemanticsNodes().size

    /** Draws the screen now (Robolectric draws only when asked), so [SearchFieldSeen] holds this frame's values. */
    private fun drawn() { rule.onRoot().captureToImage() }

    /** Frames until [until] holds (the clock is the test's own), at most [max]. */
    private fun frames(max: Int = 120, until: () -> Boolean) {
        for (i in 0 until max) { if (until()) return; rule.mainClock.advanceTimeByFrame() }
    }

    /** Pixels in [r] that differ by more than a smoothing edge between two pictures of the screen. */
    private fun differing(a: ImageBitmap, b: ImageBitmap, r: Rect): Int {
        val pa = a.toPixelMap(); val pb = b.toPixelMap()
        var n = 0
        for (y in r.top.toInt() until r.bottom.toInt()) for (x in r.left.toInt() until r.right.toInt()) {
            val ca = pa[x, y]; val cb = pb[x, y]
            val d = maxOf(kotlin.math.abs(ca.red - cb.red), kotlin.math.abs(ca.green - cb.green), kotlin.math.abs(ca.blue - cb.blue))
            if (d > 0.06f) n++
        }
        return n
    }

    /* ------------------------------------------------------------ the shape */

    @Test fun homesPillIsTheDesktopsShape() {
        show()
        // The bar's and the Search tab's field stay the mini player's height; Home's pill is the computer's, 52 dp.
        assertEquals(Chrome.mini, SEARCH_FIELD_H)
        assertEquals(52.dp, HOME_PILL_H)
        val pill = bounds("searchPill")
        val mini = mini()
        // 52 dp tall, and the mini player's 16 dp from either side of the screen.
        assertEquals(px(52f), pill.height, 0.5f)
        assertEquals(mini.left, pill.left, 0.5f)
        assertEquals(width() - px(Chrome.islandSide.value), pill.right, 0.5f)
        // Open, the field is that very pill at the top: the same size, nothing beside it.
        open()
        val field = bounds("searchField")
        assertEquals(pill.width, field.width, 0.5f)
        assertEquals(pill.height, field.height, 0.5f)
        assertTrue(field.top < pill.top)
        val close = rule.onNode(hasContentDescription("Close search")).fetchSemanticsNode().boundsInRoot
        assertTrue("the close is inside the pill: $close in $field", field.contains(close.center) && close.right <= field.right + 0.5f)
        assertEquals(px(48f), close.width, 0.5f)
    }

    /* ------------------------------------------------------------ the one control */

    @Test fun theControlIsClearWithWordsAndCloseWhenEmpty() {
        show()
        open()
        assertEquals(1, closeCount()); assertEquals(0, clearCount())
        type("night")
        assertEquals(0, closeCount()); assertEquals(1, clearCount())
        drawn()
        assertEquals(1f, SearchFieldSeen.clearness, 0.001f)
        // Clear: the words go, search stays open with the field focused.
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals("", ui.query)
        rule.onNode(hasSetTextAction()).assertIsFocused()
        assertEquals(1, closeCount()); assertEquals(0, clearCount())
        drawn()
        assertEquals(0f, SearchFieldSeen.clearness, 0.001f)
        // Close: search closes into Home's pill.
        rule.onNode(hasContentDescription("Close search")).performClick()
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, closeCount())
    }

    @Test fun aDoubleTapOnClearDoesNotClose() {
        show()
        open()
        type("night")
        rule.mainClock.autoAdvance = false
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.mainClock.advanceTimeBy(80)
        rule.onNode(hasContentDescription("Close search")).performClick()
        rule.mainClock.autoAdvance = true
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
    }

    @Test fun clearFadesTheWordsQuickly() {
        show()
        open()
        type("night")
        rule.mainClock.autoAdvance = false
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        drawn()
        // The field is empty at once (Recent is back), the words still there, fading.
        assertEquals("", ui.query)
        assertTrue("words at ${SearchFieldSeen.ghost}", SearchFieldSeen.ghost > 0f && SearchFieldSeen.ghost < 1f)
        assertTrue(rule.onAllNodes(hasText("night")).fetchSemanticsNodes().isNotEmpty())
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasText("night")).fetchSemanticsNodes().isEmpty())
        drawn()
        assertEquals(1f, SearchFieldSeen.hint, 0.001f)
    }

    @Test fun twoTabsTheBarIsOnePillWithItsControlInside() {
        show(NavLayout.TwoTabs)
        open(SearchAt.Bar)
        assertEquals(1, closeCount())
        val close = rule.onNode(hasContentDescription("Close search")).fetchSemanticsNode().boundsInRoot
        // At the bar's end, inside the full width pill (16 dp from the screen's edge, 4 dp in): nothing round beside it.
        assertEquals(width() - px(Chrome.islandSide.value + 4f), close.right, 0.5f)
        assertEquals(0, rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().count { it.boundsInRoot.top > close.top - px(20f) })
        type("night")
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.mainClock.advanceTimeBy(600)
        assertTrue(ui.searching)
        rule.onNode(hasContentDescription("Close search")).performClick()
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(2, rule.onAllNodes(hasRole(Role.Tab)).fetchSemanticsNodes().size)
    }

    /* ------------------------------------------------------------ closing takes the words along */

    @Test fun closingFadesTheWordsWithTheMotion() {
        assertEquals(1f, typedAlpha(1f), 0f); assertEquals(0f, typedAlpha(0f), 0f)
        assertEquals(0f, hintAlpha(1f), 0f); assertEquals(1f, hintAlpha(0f), 0f)
        show()
        open()
        type("night")
        drawn()
        assertEquals(1f, SearchFieldSeen.typed, 0.001f)
        rule.mainClock.autoAdvance = false
        // Back (the close button's own path): the words fade as the field travels, still there mid way.
        rule.runOnUiThread { ui.closeSearch() }
        frames { ui.searchK.value < 0.6f }
        rule.mainClock.advanceTimeByFrame()
        drawn()
        val k = ui.searchK.value
        assertTrue("k $k", k > 0.4f && k < 0.8f)
        assertEquals("night", ui.query)
        assertTrue("typed alpha ${SearchFieldSeen.typed} at k $k", SearchFieldSeen.typed > 0f && SearchFieldSeen.typed < 1f)
        assertEquals(typedAlpha(k), SearchFieldSeen.typed, 0.08f)
        // Further on, before it lands: the words are gone and the hint is whole, while the query is still the same.
        frames { ui.searchK.value < 0.1f }
        rule.mainClock.advanceTimeByFrame()
        drawn()
        if (ui.searching) {
            assertEquals(0f, SearchFieldSeen.typed, 0.001f)
            assertEquals(1f, SearchFieldSeen.hint, 0.001f)
            assertEquals(0f, SearchFieldSeen.control, 0.001f)
        }
        rule.mainClock.autoAdvance = true
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals("", ui.query)
    }

    @Test fun swipeUpClosingFadesTheWordsToo() {
        show()
        open()
        type("night")
        val start = rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { swipe(start, start - androidx.compose.ui.geometry.Offset(0f, px(150f)), 600) }
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals("", ui.query)
    }

    @Test fun theFieldLandsInHomesPillLookingExactlyLikeIt() {
        show()
        val pill = bounds("searchPill")
        // A margin round the pill for light's shadow.
        val r = Rect(0f, pill.top - px(8f), width(), pill.bottom + px(12f))
        val home = rule.onRoot().captureToImage()
        open()
        type("night")
        rule.runOnUiThread { ui.hideKeyboard() }
        rule.waitForIdle()
        // The last moment of closing, query still typed: the field at the pill's place.
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.scope.launch { ui.searchK.snapTo(0f) } }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        assertTrue(ui.searching)
        assertEquals("night", ui.query)
        val landing = rule.onRoot().captureToImage()
        val n = differing(home, landing, r)
        assertTrue("$n pixels of the pill differ from Home's at the end of closing", n < 60)
        rule.mainClock.autoAdvance = true
    }

    @Test fun theFieldLandsLikeThePillInLightToo() {
        show(theme = "light")
        val pill = bounds("searchPill")
        val r = Rect(0f, pill.top - px(8f), width(), pill.bottom + px(12f))
        val home = rule.onRoot().captureToImage()
        open()
        type("night")
        rule.runOnUiThread { ui.hideKeyboard() }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.scope.launch { ui.searchK.snapTo(0f) } }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        val n = differing(home, rule.onRoot().captureToImage(), r)
        assertTrue("$n pixels differ", n < 60)
        rule.mainClock.autoAdvance = true
    }

    /* ------------------------------------------------------------ pictures */

    private fun shot(name: String) { rule.onRoot().captureRoboImage("$dir/searchpill/$name.png") }

    private fun shots(theme: String) {
        show(theme = theme)
        shot("$theme-1-home-pill-and-mini")
        open()
        shot("$theme-2-search-open-empty")
        type("night")
        rule.runOnUiThread { ui.hideKeyboard() }
        rule.mainClock.advanceTimeBy(600)
        shot("$theme-3-search-typed")
        rule.mainClock.autoAdvance = false
        // Held at points of the close (a snap stops the glide there, the words still typed).
        rule.runOnUiThread { ui.closeSearch() }
        rule.runOnUiThread { ui.scope.launch { ui.searchK.snapTo(0.6f) } }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        shot("$theme-4-mid-close-words-fading")
        rule.runOnUiThread { ui.scope.launch { ui.searchK.snapTo(0.15f) } }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        shot("$theme-5-nearly-landed")
        rule.mainClock.autoAdvance = true
    }

    @Test fun shotsOled() = shots("oled")

    @Test fun shotsLight() = shots("light")

    private fun barShots(theme: String) {
        show(NavLayout.TwoTabs, theme)
        shot("$theme-6-two-tabs-home")
        open(SearchAt.Bar)
        shot("$theme-7-two-tabs-bar-search-empty")
        type("night")
        rule.runOnUiThread { ui.hideKeyboard() }
        rule.mainClock.advanceTimeBy(600)
        shot("$theme-8-two-tabs-bar-search-typed")
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.scope.launch { ui.searchK.snapTo(0.5f) } }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        shot("$theme-9-two-tabs-bar-half")
        rule.mainClock.autoAdvance = true
    }

    @Test fun barShotsOled() = barShots("oled")

    @Test fun barShotsLight() = barShots("light")

    @Test fun clearMidFadeShot() {
        show()
        open()
        type("night")
        rule.mainClock.autoAdvance = false
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        shot("oled-10-clear-mid-fade")
        rule.mainClock.autoAdvance = true
    }
}
