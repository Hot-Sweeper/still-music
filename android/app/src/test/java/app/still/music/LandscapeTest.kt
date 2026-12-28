package app.still.music

import app.still.kit.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Frame
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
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

/**
 * A phone on its side (a Pixel 10 Pro XL, 915 by 412 dp, the camera's cutout on the left) and a tablet: nothing
 * off screen, under the cutout or on top of something else, Now Playing in two columns, the pill beside the bar,
 * the pulls and swipes still within reach of a short screen, sheets that scroll, and nothing lost when the phone
 * turns (the activity takes the turn itself: the same composition, a new size).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
class LandscapeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val cutout = 44.dp

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.song("paper-moons")))
        deck.currentId = "night-drive"
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Sound.usePlayerLight("off")
        TestInsets.left = cutout
    }

    @After fun tearDown() {
        TestInsets.left = null; TestInsets.right = null; TestInsets.top = null
        Nav.use(NavLayout.Swipe)
    }

    private val dp get() = rule.density.density

    private fun show(layout: NavLayout = NavLayout.ThreeTabs, theme: String = "oled") {
        Nav.use(layout)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun settle() { repeat(10) { rule.mainClock.advanceTimeBy(100) }; rule.waitForIdle() }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    private fun window(): Rect { val s = rule.onRoot().fetchSemanticsNode().size; return Rect(0f, 0f, s.width.toFloat(), s.height.toFloat()) }

    /** Every node on screen that can be tapped or read, outside side-scrolling shelves (their cards run on past the edge by design). */
    private fun reachable(root: SemanticsNode = rule.onRoot(useUnmergedTree = false).fetchSemanticsNode()): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            if (n.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null) return
            val shown = n.config.contains(SemanticsActions.OnClick) || n.config.getOrNull(SemanticsProperties.Text) != null || n.config.getOrNull(SemanticsProperties.ContentDescription) != null
            if (shown && n.boundsInRoot.width > 0f && n.boundsInRoot.height > 0f) out += n
            n.children.forEach { walk(it) }
        }
        walk(root)
        return out
    }

    private fun label(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.ContentDescription) ?: n.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: listOf("?")).joinToString()

    /** Nothing that can be read or tapped leaves the window or lies under the camera's cutout. */
    private fun assertAllOnScreen(what: String, nodes: List<SemanticsNode> = reachable()) {
        val w = window()
        val left = cutout.value * dp
        assertTrue("$what: nothing found", nodes.isNotEmpty())
        for (n in nodes) {
            val b = n.boundsInRoot
            // The pager makes the pages either side too: only what is on this page counts.
            if (b.left >= w.right || b.right <= 0f) continue
            assertTrue("$what: ${label(n)} at $b leaves the window $w", b.left >= -0.5f && b.right <= w.right + 0.5f && b.bottom <= w.bottom + 0.5f)
            assertTrue("$what: ${label(n)} at $b lies under the cutout (left $left)", b.left >= left - 0.5f)
        }
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun boundsOf(desc: String) = rule.onNodeWithContentDescription(desc, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun Rect.overlapsWith(o: Rect) = left < o.right - 0.5f && o.left < right - 0.5f && top < o.bottom - 0.5f && o.top < bottom - 0.5f

    /* ------------------------------------------------------------------ the main screens */

    @Test fun homeLibraryAndSettingsStayOnScreen() {
        show()
        assertAllOnScreen("home")
        ui.select(Page.Library); settle()
        assertAllOnScreen("library")
        ui.push(Route.Settings); settle()
        assertAllOnScreen("settings")
    }

    @Test fun aPlaylistShowsItsHeaderBesideItsSongs() {
        show()
        ui.push(Route.Playlist(Fixtures.playlistId)); settle()
        assertAllOnScreen("playlist")
        // The header on the left, the songs beside it, both on screen at once (no header that fills the screen first).
        // Road trip is what plays, so its Play reads Pause.
        val play = rule.onNodeWithText("Pause").fetchSemanticsNode().boundsInRoot
        val song = rule.onAllNodesWithText("Satellites").fetchSemanticsNodes().map { it.boundsInRoot }.first { it.left > play.right }
        assertTrue("songs right of the header: $play, $song", song.left > play.right)
        assertTrue("the first songs show at once: $song", song.bottom < window().bottom * 0.6f)
    }

    @Test fun searchKeepsItsFieldAndResultsOnScreen() {
        show()
        ui.select(Page.Search); settle()
        rule.onNode(hasSetTextAction()).performTextInput("night"); settle()
        assertAllOnScreen("search")
        // The name and the field share a row: the results start high enough to be seen over a keyboard.
        val field = rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("field in the first row: $field", field.bottom < 100f * dp)
    }

    /* ------------------------------------------------------------------ the bottom chrome */

    @Test fun thePillStandsBesideTheBarCappedAndCentred() {
        show()
        val pill = boundsOf("Night Drive, Neon Harbor")
        val home = boundsOf("Home")
        val library = boundsOf("Library")
        val w = window()
        // One row: the pill and the tabs at the same height, side by side, never on top of each other.
        assertTrue("same row: $pill, $home", kotlin.math.abs(pill.center.y - home.center.y) < 8f * dp)
        assertFalse("pill and tabs apart", pill.overlapsWith(home) || pill.overlapsWith(library))
        assertTrue("pill left of the tabs", pill.right <= home.left)
        // The row is centred and no wider than Frame.ROW_MAX, so the pill is far from the full width.
        val rowL = pill.left
        val rowR = library.right
        assertTrue("row width ${(rowR - rowL) / dp} dp", rowR - rowL <= Frame.ROW_MAX.value * dp + 1f)
        assertEquals("centred", w.width - rowR, rowL, 30f * dp)
        assertTrue("pill capped: ${pill.width / dp} dp", pill.width < w.width * 0.6f)
    }

    @Test fun withoutABarThePillIsCentredAndCapped() {
        show(NavLayout.Swipe)
        val area = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot
        val w = window()
        // Its touch area leaves 196 dp for the star, the gem, play and next at its end: the pill is that much wider.
        val pillW = area.width + 196f * dp
        assertTrue("pill ${pillW / dp} dp", pillW <= Frame.MINI_ALONE.value * dp + 1f)
        assertEquals("centred", w.width / 2f, area.left + pillW / 2f, 2f * dp)
    }

    /* ------------------------------------------------------------------ Now Playing */

    @Test fun nowPlayingTakesTwoColumns() {
        show()
        onUi { ui.expand.snapTo(1f) }; settle()
        val cover = bounds("big:night-drive")
        val column = bounds("nowColumn")
        val w = window()
        assertTrue("cover left of the column: $cover, $column", cover.right <= column.left + 0.5f)
        assertTrue("cover square and large: $cover", kotlin.math.abs(cover.width - cover.height) < 2f && cover.height > w.height * 0.7f)
        assertTrue("cover inside the window, clear of the cutout: $cover", cover.left >= cutout.value * dp && cover.top >= 0f && cover.bottom <= w.bottom)
        assertTrue("column inside the window: $column", column.right <= w.right && column.bottom <= w.bottom + 0.5f)
        // Everything in the column inside it, on screen, and nothing tapped on top of another.
        val inside = reachable(rule.onNodeWithTag("nowColumn", useUnmergedTree = true).fetchSemanticsNode())
        assertAllOnScreen("now playing", inside)
        val taps = inside.filter { it.config.contains(SemanticsActions.OnClick) }
        for (a in taps) {
            assertTrue("${label(a)} inside the column", a.boundsInRoot.left >= column.left - 0.5f && a.boundsInRoot.right <= column.right + 0.5f)
            for (b in taps) if (a.id < b.id) assertFalse("${label(a)} ${a.boundsInRoot} over ${label(b)} ${b.boundsInRoot}", a.boundsInRoot.overlapsWith(b.boundsInRoot))
        }
        for (name in listOf("Pause", "Next", "Previous", "Shuffle off", "Play on another device", "Close the player")) {
            val n = inside.firstOrNull { label(it) == name }
            assertTrue("$name in the column: ${inside.map { label(it) }}", n != null && n.boundsInRoot.height > 0f)
        }
    }

    @Test fun theQueueTakesTheColumnAndTheCoverStays() {
        show()
        onUi { ui.expand.snapTo(1f) }; settle()
        val before = bounds("big:night-drive")
        rule.openPanel("Queue"); settle()
        assertEquals(before, bounds("big:night-drive"))
        val column = bounds("nowColumn")
        val song = rule.onAllNodesWithText("Paper Moons").fetchSemanticsNodes().map { it.boundsInRoot }.firstOrNull { it.left >= column.left && it.right <= column.right && it.top >= 0f }
        assertTrue("the queue in the column", song != null)
    }

    @Test fun aDragDownStillClosesThePlayer() {
        show()
        onUi { ui.expand.snapTo(1f) }; settle()
        val c = bounds("big:night-drive").center
        rule.onRoot().performTouchInput { swipe(c, c + Offset(0f, 220f * dp), 300) }
        settle()
        assertEquals(0f, ui.expand.value)
        // And up on the pill opens it again, with the short window's way.
        val pill = boundsOf("Night Drive, Neon Harbor").center
        rule.onRoot().performTouchInput { swipe(pill, pill - Offset(0f, 200f * dp), 300) }
        settle()
        assertEquals(1f, ui.expand.value)
    }

    /* ------------------------------------------------------------------ search's pulls */

    @Test fun pullDownOnHomeStillOpensSearch() {
        show(NavLayout.Swipe)
        rule.onNodeWithText("Recently played").performTouchInput { swipeDown(startY = centerY, endY = centerY + 150f * dp, durationMillis = 600) }
        settle()
        assertTrue("search open", ui.searching)
        rule.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test fun swipeUpStillClosesSearch() {
        show(NavLayout.Swipe)
        ui.openSearch(); settle()
        assertTrue(ui.searching)
        val f = rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { swipe(f, f - Offset(0f, 150f * dp), 600) }
        settle()
        assertFalse("search closed", ui.searching)
    }

    @Test fun theRoundSearchButtonOpensSearchAtTheTop() {
        show(NavLayout.TwoTabs)
        // The round button in the bar (Home's pill is called Search too, higher up).
        rule.onAllNodesWithContentDescription("Search").fetchSemanticsNodes().maxBy { it.boundsInRoot.top }.let { n ->
            rule.onNode(androidx.compose.ui.test.SemanticsMatcher("orb") { it.id == n.id }).performClick()
        }
        settle()
        assertTrue(ui.searching)
        assertEquals(app.still.music.ui.SearchAt.Top, ui.searchAt)
        val field = rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue("field at the top: $field", field.top < window().height / 3f)
    }

    /* ------------------------------------------------------------------ sheets */

    @Test fun sheetsAreCappedCentredAndScroll() {
        show()
        rule.runOnUiThread { ui.menu = Fixtures.t("satellites") }
        settle()
        val w = window()
        val first = rule.onNodeWithTag("songArtists").fetchSemanticsNode().boundsInRoot
        // The menu is taller than a phone on its side: its last item is below, reached by scrolling the sheet.
        val scroller = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNodes().first { n -> n.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f && n.boundsInRoot.contains(first.center) }
        assertTrue("the sheet scrolls", scroller.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f)
        val last = rule.onNodeWithText("Delete song")
        last.performScrollTo().assertIsDisplayed()
        assertTrue("then on screen", last.fetchSemanticsNode().boundsInRoot.bottom <= w.bottom)
        // As wide as a sheet reads, centred.
        assertTrue("sheet row width ${first.width / dp}", first.width <= Frame.SHEET.value * dp + 1f)
        val mid = (first.left + first.right) / 2f
        assertTrue("centred: $first", kotlin.math.abs(mid - w.width / 2f) < first.width / 2f)
    }

    /* ------------------------------------------------------------------ a tablet */

    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    @Test fun aTabletGetsTheWideLayoutToo() {
        TestInsets.left = null
        show()
        assertAllOnScreen("tablet home")
        onUi { ui.expand.snapTo(1f) }; settle()
        assertTrue(bounds("big:night-drive").right <= bounds("nowColumn").left + 0.5f)
    }

    /* ------------------------------------------------------------------ turning the phone */

    /** The window's size now: the phone upright first. */
    private var size by mutableStateOf(DpSize(412.dp, 915.dp))

    /**
     * What a turn does to this activity (it takes orientation and size changes itself): the same composition gets
     * a new configuration and a new window size. Robolectric's setQualifiers would recreate the test's host
     * activity (it does not take the change itself), so the configuration is handed in here instead.
     */
    @androidx.compose.runtime.Composable
    private fun Turnable(content: @androidx.compose.runtime.Composable () -> Unit) {
        val base = androidx.compose.ui.platform.LocalConfiguration.current
        val s = size
        val conf = android.content.res.Configuration(base).apply {
            screenWidthDp = s.width.value.toInt(); screenHeightDp = s.height.value.toInt()
            orientation = if (s.width > s.height) android.content.res.Configuration.ORIENTATION_LANDSCAPE else android.content.res.Configuration.ORIENTATION_PORTRAIT
        }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides conf) {
            Box(Modifier.requiredSize(s.width, s.height)) { content() }
        }
    }

    private fun turn(to: DpSize) {
        rule.runOnUiThread { size = to }
        settle()
    }

    /**
     * The phone turns while the player is open, search holds typed words, a list is scrolled and music plays:
     * the activity takes the turn itself (AndroidManifest configChanges), so the composition stays and only the
     * size changes. Everything is as it was, laid out for the new shape, and the player is asked nothing.
     */
    @Config(qualifiers = "w915dp-h915dp-xxhdpi")
    @Test fun turningKeepsEverything() {
        TestInsets.left = null
        Nav.use(NavLayout.ThreeTabs)
        rule.setContent { Turnable { StillMusicUi(deck, lib, "oled") { ui = it } } }
        rule.waitForIdle()
        // Library, scrolled, a playlist opened from it; search typed into; then the player opened.
        ui.select(Page.Search); settle()
        rule.onNode(hasSetTextAction()).performTextInput("paper"); settle()
        ui.select(Page.Library); settle()
        ui.push(Route.Playlist(Fixtures.playlistId)); settle()
        onUi { ui.expand.snapTo(1f) }; settle()
        val calls = deck.calls.size
        turn(DpSize(915.dp, 412.dp))
        assertEquals("player still open", 1f, ui.expand.value)
        assertTrue("two columns now", bounds("big:night-drive").right <= bounds("nowColumn").left + 0.5f)
        assertEquals("typed words kept", "paper", ui.query)
        assertEquals(Page.Library, ui.page)
        assertEquals(Route.Playlist(Fixtures.playlistId), ui.stack().last())
        assertTrue("still playing", deck.playing)
        assertEquals("the player was asked nothing", calls, deck.calls.size)
        // Back upright, the same.
        turn(DpSize(412.dp, 915.dp))
        assertEquals(1f, ui.expand.value)
        assertEquals("paper", ui.query)
        assertEquals(Route.Playlist(Fixtures.playlistId), ui.stack().last())
        assertEquals(calls, deck.calls.size)
    }

    @Config(qualifiers = "w915dp-h915dp-xxhdpi")
    @Test fun turningWithSearchOpenInTheBarMovesItToTheTopWithItsWords() {
        TestInsets.left = null
        Nav.use(NavLayout.TwoTabs)
        rule.setContent { Turnable { StillMusicUi(deck, lib, "oled") { ui = it } } }
        rule.waitForIdle()
        ui.openSearch(app.still.music.ui.SearchAt.Bar); settle()
        rule.onNode(hasSetTextAction()).performTextInput("night"); settle()
        rule.onNode(hasSetTextAction()).assertIsFocused()
        turn(DpSize(915.dp, 412.dp))
        assertTrue("still searching", ui.searching)
        assertEquals(app.still.music.ui.SearchAt.Top, ui.searchAt)
        assertEquals("night", ui.query)
        rule.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Config(qualifiers = "w915dp-h915dp-xxhdpi")
    @Test fun turningWithASheetOpenKeepsIt() {
        TestInsets.left = null
        Nav.use(NavLayout.ThreeTabs)
        rule.setContent { Turnable { StillMusicUi(deck, lib, "oled") { ui = it } } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.menu = Fixtures.t("satellites") }; settle()
        turn(DpSize(915.dp, 412.dp))
        assertEquals("satellites", ui.menu?.id)
        rule.onNodeWithText("Play next").assertIsDisplayed()
        val row = rule.onNodeWithText("Play next").fetchSemanticsNode().boundsInRoot
        assertTrue("capped on the wide window", row.width <= Frame.SHEET.value * dp + 1f)
    }
}
