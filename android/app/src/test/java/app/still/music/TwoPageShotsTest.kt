package app.still.music

import app.still.kit.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two page layouts as pictures (Roborazzi), for a person to look at: no bar, two tabs, their search, the setting. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class TwoPageShotsTest {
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
    }

    private fun show(layout: NavLayout, theme: String = "oled") {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/twopage/$name.png")
    }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    @Test fun noBarHome() { show(NavLayout.Swipe); rule.mainClock.advanceTimeBy(300); rule.onRoot().captureRoboImage("$dir/twopage/c-01-home-dots.png"); rule.mainClock.advanceTimeBy(3000); shot("c-02-home") }

    @Test fun noBarHomeLight() { show(NavLayout.Swipe, "light"); shot("c-02-home-light") }

    @Test fun noBarMidPull() {
        show(NavLayout.Swipe)
        rule.mainClock.autoAdvance = false
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(start); for (i in 1..20) { advanceEventTime(16); moveTo(start + Offset(0f, i * 14f)) } }
        rule.mainClock.advanceTimeBy(100)
        rule.onRoot().captureRoboImage("$dir/twopage/c-03-mid-pull.png")
        rule.onRoot().performTouchInput { up() }
    }

    @Test fun noBarSearchOpening() {
        show(NavLayout.Swipe)
        rule.runOnUiThread { ui.openSearch(SearchAt.Top) }
        rule.mainClock.autoAdvance = false
        onUi { ui.searchK.snapTo(0.45f) }
        rule.mainClock.advanceTimeBy(16)
        rule.onRoot().captureRoboImage("$dir/twopage/c-04-search-opening.png")
    }

    @Test fun noBarSearchOpen() { show(NavLayout.Swipe); rule.runOnUiThread { ui.openSearch() }; shot("c-05-search-open") }

    @Test fun noBarSearchTyped() {
        show(NavLayout.Swipe); rule.runOnUiThread { ui.openSearch() }; rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Night Swim")).fetchSemanticsNodes().isNotEmpty() }
        shot("c-06-search-typed")
    }

    @Test fun noBarSearchOpenLight() { show(NavLayout.Swipe, "light"); rule.runOnUiThread { ui.openSearch() }; shot("c-05-search-open-light") }

    @Test fun noBarLibrary() { show(NavLayout.Swipe); rule.runOnUiThread { ui.select(Page.Library) }; shot("c-07-library") }

    @Test fun noBarNothingPlaying() { deck.currentId = null; show(NavLayout.Swipe); rule.mainClock.advanceTimeBy(300); rule.onRoot().captureRoboImage("$dir/twopage/c-08-home-nothing-playing.png") }

    @Test fun noBarPlayerHalfway() { show(NavLayout.Swipe); onUi { ui.expand.snapTo(0.42f) }; shot("c-09-player-opening") }

    @Test fun twoTabsHome() { show(NavLayout.TwoTabs); shot("b-01-home") }

    @Test fun twoTabsHomeLight() { show(NavLayout.TwoTabs, "light"); shot("b-01-home-light") }

    @Test fun twoTabsSearchOpening() {
        show(NavLayout.TwoTabs)
        rule.runOnUiThread { ui.openSearch(SearchAt.Bar) }
        rule.mainClock.autoAdvance = false
        onUi { ui.searchK.snapTo(0.5f) }
        rule.mainClock.advanceTimeBy(16)
        rule.onRoot().captureRoboImage("$dir/twopage/b-02-search-opening.png")
    }

    @Test fun twoTabsSearchOpen() { show(NavLayout.TwoTabs); rule.runOnUiThread { ui.openSearch(SearchAt.Bar) }; shot("b-03-search-open") }

    @Test fun twoTabsSearchOpenLight() { show(NavLayout.TwoTabs, "light"); rule.runOnUiThread { ui.openSearch(SearchAt.Bar) }; shot("b-03-search-open-light") }

    @Test fun twoTabsLibrary() { show(NavLayout.TwoTabs); rule.runOnUiThread { ui.select(Page.Library) }; shot("b-04-library") }

    @Test fun threeTabsHome() { show(NavLayout.ThreeTabs); shot("a-01-home") }

    private fun settings(theme: String, name: String) {
        show(NavLayout.Swipe, theme)
        rule.runOnUiThread { ui.push(Route.Settings) }
        rule.waitForIdle()
        rule.onNodeWithText("Navigation").performClick()
        shot(name)
    }

    @Test fun settingsOled() = settings("oled", "settings-navigation")

    @Test fun settingsLight() = settings("light", "settings-navigation-light")
}
