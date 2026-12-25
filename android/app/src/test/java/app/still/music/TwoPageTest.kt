package app.still.music

import app.still.kit.*
import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The two page layouts (Settings, Navigation): no bar, the default, where a swipe changes the page and a
 * pull down on Home searches; and two tabs with the round search button. The way a finger does it.
 */
private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class TwoPageTest {
    /** A finger puts a phone in touch mode, before the window opens here; without it Android hands a cleared focus to the next field. */
    @get:Rule(order = 0) val finger = object : ExternalResource() {
        override fun before() = InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.artist("Neon Harbor")))
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Sound.useHaptics(true)
        deck.currentId = "night-drive"; deck.durationMs = 214_000
    }

    private fun show(layout: NavLayout? = null) {
        if (layout != null) Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun field() = rule.onNode(hasSetTextAction())
    private fun fields() = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
    private fun tabs() = rule.onAllNodes(hasRole(Role.Tab)).fetchSemanticsNodes().size
    private fun pill() = rule.onNode(hasContentDescription("Search") and hasRole(Role.Button))
    /** Home's section heading, high on the page: where a finger pulls from. */
    private fun recentlyPlayed() = rule.onNodeWithText("Recently played")
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    /** xxhdpi: 3 px a dp. Home's pull needs the page 44 dp down, about 75 dp of finger (and the touch slop). */
    private fun pull(dp: Float, ms: Long = 600) =
        recentlyPlayed().performTouchInput { swipeDown(startY = centerY, endY = centerY + dp * 3f, durationMillis = ms) }

    /* ------------------------------------------------------------ the setting */

    @Test fun noBarIsTheDefaultAndTheLayoutChangesLive() {
        assertEquals(NavLayout.Swipe, Nav.layout)
        show()
        assertEquals(listOf(Page.Home, Page.Library), ui.pages)
        assertEquals(0, tabs())
        // Three tabs, at once: the island comes, the same page stays.
        rule.runOnUiThread { ui.useLayout(NavLayout.ThreeTabs) }
        rule.waitForIdle()
        assertEquals(3, tabs())
        assertEquals(Page.Home, ui.page)
        // On Library, to two tabs: still Library, now the bar's second tab.
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.useLayout(NavLayout.TwoTabs) }
        rule.waitForIdle()
        assertEquals(2, tabs())
        assertEquals(Page.Library, ui.page)
        assertEquals(1, ui.tabs.currentPage)
        // Kept on this device.
        val kept = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("still", Context.MODE_PRIVATE).getString("nav-layout", null)
        assertEquals("two", kept)
    }

    @Test fun theSettingRowsSwitchTheLayout() {
        show()
        rule.runOnUiThread { ui.push(Route.Settings) }
        rule.waitForIdle()
        rule.onNodeWithText("Navigation").performClick()
        rule.onNode(hasContentDescription("Three tabs") and hasRole(Role.RadioButton)).performClick()
        rule.waitForIdle()
        assertEquals(NavLayout.ThreeTabs, Nav.layout)
        assertEquals(3, tabs())
        rule.onNodeWithText("Home, Search and Library in one bar").assertExists()
        rule.onNode(hasContentDescription("Swipe") and hasRole(Role.RadioButton)).performClick()
        rule.waitForIdle()
        assertEquals(NavLayout.Swipe, Nav.layout)
        assertEquals(0, tabs())
    }

    /* ------------------------------------------------------------ no bar */

    @Test fun noBarTwoPagesAndASwipeChangesThem() {
        show()
        assertEquals(2, ui.tabs.pageCount)
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.9f, height * 0.07f), Offset(width * 0.1f, height * 0.07f), 200) }
        rule.waitForIdle()
        assertEquals(Page.Library, ui.page)
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.1f, height * 0.07f), Offset(width * 0.9f, height * 0.07f), 200) }
        rule.waitForIdle()
        assertEquals(Page.Home, ui.page)
    }

    @Test fun pullPastTheThresholdOpensSearchWithFocus() {
        show()
        assertEquals(0, fields())
        pull(150f)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(SearchAt.Top, ui.searchAt)
        assertEquals(1f, ui.searchK.value, 0.001f)
        field().assertIsFocused()
        // Recent, from Search's own code.
        rule.onNodeWithText("Satellites").assertExists()
    }

    @Test fun aShortPullSpringsBack() {
        show()
        pull(70f)
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, fields())
    }

    @Test fun thePullArmsOnceAndDisarmsOnce() {
        show()
        val arm = Tactile.constant(Tap.Arm)
        val disarm = Tactile.constant(Tap.Disarm)
        var arms = 0; var disarms = 0
        fun look() {
            when (shadowOf(view).lastHapticFeedbackPerformed()) { arm -> arms++; disarm -> disarms++ }
            view.performHapticFeedback(-1)
        }
        val start = recentlyPlayed().fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(start) }
        // Down well past the threshold in small steps, then back above it: one arm, one disarm.
        for (i in 1..40) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, i * 12f)) }; rule.waitForIdle(); look() }
        for (i in 39 downTo 4) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, i * 12f)) }; rule.waitForIdle(); look() }
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, arms)
        assertEquals(1, disarms)
        assertFalse(ui.searching)
    }

    @Test fun tappingThePillOpensSearchAndClosingLeavesHomeAsItWas() {
        show()
        val before = pill().fetchSemanticsNode().boundsInRoot
        pill().performClick()
        rule.waitForIdle()
        assertTrue(ui.searching)
        field().assertIsFocused()
        field().performTextInput("night")
        rule.waitForIdle()
        // One control at the pill's end: with words it clears them and search stays open; empty, it closes.
        rule.onNodeWithContentDescription("Clear the search").performClick()
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals("", ui.query)
        rule.onNodeWithContentDescription("Close search").performClick()
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals("", ui.query)
        assertEquals(0, fields())
        assertEquals(0f, ui.searchK.value, 0.001f)
        assertEquals(before, pill().fetchSemanticsNode().boundsInRoot)
        assertEquals(listOf<Route>(Route.Home), ui.stack(Page.Home).toList())
    }

    @Test fun backClosesSearchAndTheKeyboardGoes() {
        show()
        pill().performClick()
        rule.waitForIdle()
        field().assertIsFocused()
        back()
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, fields())
    }

    @Test fun aSongMenuPutsSearchsKeyboardAway() {
        show()
        assertTrue(view.isInTouchMode)
        pill().performClick()
        rule.waitForIdle()
        field().assertIsFocused()
        rule.runOnIdle { ui.menu = ui.library.now.shown.first() }
        rule.waitForIdle()
        field().assertIsNotFocused()
    }

    @Test fun aPageOpenedFromSearchComesBackToIt() {
        show()
        pill().performClick()
        rule.waitForIdle()
        field().performTextInput("neon")
        rule.waitForIdle()
        rule.onAllNodes(hasText("Neon Harbor"))[0].performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Artist("Neon Harbor"), ui.stack(Page.Home).last())
        // The keyboard went with the page opening.
        assertEquals(0, fields())
        back()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Find, ui.stack(Page.Home).last())
        assertEquals("neon", ui.query)
        back()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertFalse(ui.searching)
    }

    @Test fun searchHoldsThePagesInPlace() {
        show()
        pill().performClick()
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.9f, height * 0.5f), Offset(width * 0.1f, height * 0.5f), 200) }
        rule.waitForIdle()
        assertEquals(Page.Home, ui.page)
        assertTrue(ui.searching)
    }

    @Test fun backStacksArePerPage() {
        show()
        rule.runOnUiThread { ui.push(Route.Albums) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.Artists) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        assertEquals(listOf(Route.Home, Route.Albums), ui.stack(Page.Home).toList())
        assertEquals(listOf(Route.Library, Route.Artists), ui.stack(Page.Library).toList())
        // Back pops Library's own page, then goes Home, where Albums still waits.
        back(); rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        assertEquals(listOf<Route>(Route.Library), ui.stack(Page.Library).toList())
        back(); rule.waitForIdle()
        assertEquals(Page.Home, ui.page)
        assertEquals(listOf(Route.Home, Route.Albums), ui.stack(Page.Home).toList())
    }

    /* ------------------------------------------------------------ two tabs */

    @Test fun twoTabsTheRoundButtonOpensSearchInTheBarAndCloses() {
        show(NavLayout.TwoTabs)
        assertEquals(2, tabs())
        // Two "Search" buttons: Home's pill and the bar's round one; the round one is the lower.
        val buttons = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes()
        assertEquals(2, buttons.size)
        val orb = buttons.maxBy { it.boundsInRoot.top }
        rule.onRoot().performTouchInput { click(orb.boundsInRoot.center) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(SearchAt.Bar, ui.searchAt)
        field().assertIsFocused()
        // The field is in the bar, at the bottom.
        assertTrue(field().fetchSemanticsNode().boundsInRoot.top > rule.onRoot().fetchSemanticsNode().size.height * 0.8f)
        rule.onNodeWithContentDescription("Close search").performClick()
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, fields())
        assertEquals(2, tabs())
    }

    @Test fun twoTabsHomesPullOpensSearchAtTheTop() {
        show(NavLayout.TwoTabs)
        pull(150f)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(SearchAt.Top, ui.searchAt)
        field().assertIsFocused()
        assertTrue(field().fetchSemanticsNode().boundsInRoot.top < rule.onRoot().fetchSemanticsNode().size.height * 0.2f)
    }

    @Test fun twoTabsSwipeAndTabsBothChangePages() {
        show(NavLayout.TwoTabs)
        rule.onNode(hasContentDescription("Library") and hasRole(Role.Tab)).performClick()
        rule.waitForIdle()
        assertEquals(Page.Library, ui.page)
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.1f, height * 0.07f), Offset(width * 0.9f, height * 0.07f), 200) }
        rule.waitForIdle()
        assertEquals(Page.Home, ui.page)
    }

    /* ------------------------------------------------------------ three tabs */

    /* ------------------------------------------------------------ Base */

    /** Base speaks about tabs: they show while you never picked a Navigation; your own Swipe hides them again. */
    @Test fun baseGetsItsTabsUntilYouPickSwipe() {
        show()
        assertEquals(NavLayout.Swipe, Nav.layout)
        assertEquals(0, tabs())
        val packs = Packs.state!!
        try {
            rule.runOnUiThread { packs.engine.setOn(app.still.kit.packs.Look.BASE_ID, true) }
            rule.waitForIdle()
            // Base on, nothing picked: Base's tabs, Home, Search and Library.
            assertEquals(NavLayout.ThreeTabs, Nav.layout)
            assertNull(Nav.chosen)
            assertEquals(3, tabs())
            // A swipe changes the page, the tabs follow, and a tab changes it back.
            rule.onRoot().performTouchInput { swipe(Offset(width * 0.9f, height * 0.07f), Offset(width * 0.1f, height * 0.07f), 200) }
            rule.waitForIdle()
            assertEquals(Page.Search, ui.page)
            rule.onNode(hasContentDescription("Home") and hasRole(Role.Tab)).performClick()
            rule.waitForIdle()
            assertEquals(Page.Home, ui.page)
            // With the tabs at the top they stay too, and the pages start under them.
            rule.runOnUiThread { packs.engine.setUserLayout("base", mapOf("tabs.position" to "top")) }
            rule.waitForIdle()
            assertEquals(3, tabs())
            assertTrue(PackLayout.of(packs).tabsTop)
            // Your own Swipe wins over Base: no bar, and the pull down on Home searches.
            rule.runOnUiThread { ui.useLayout(NavLayout.Swipe) }
            rule.waitForIdle()
            assertEquals(0, tabs())
            pull(150f)
            rule.waitForIdle()
            assertTrue(ui.searching)
            back()
            rule.waitForIdle()
            // Base off again: Swipe has no bar.
            rule.runOnUiThread { packs.engine.setUserLayout(null); packs.engine.setOn(app.still.kit.packs.Look.BASE_ID, false) }
            rule.waitForIdle()
            assertEquals(0, tabs())
        } finally {
            rule.runOnUiThread { packs.engine.setUserLayout(null); packs.engine.setOn(app.still.kit.packs.Look.BASE_ID, false) }
        }
    }

    @Test fun threeTabsKeepTheirSearchTabAndHomeHasNoPill() {
        show(NavLayout.ThreeTabs)
        assertEquals(3, tabs())
        assertEquals(0, rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().size)
        rule.runOnUiThread { ui.select(Page.Search) }
        rule.waitForIdle()
        assertEquals(1, ui.tabs.currentPage)
        field().assertIsFocused()
        assertFalse(ui.searching)
    }
}
