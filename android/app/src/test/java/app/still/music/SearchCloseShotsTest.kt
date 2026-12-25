package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Swiping search closed, held mid way, as pictures (Roborazzi) for a person to look at. OLED. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchCloseShotsTest {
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

    private fun show(layout: NavLayout, at: SearchAt) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.openSearch(at) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    /** Holds the field [dp] of finger away from where it rests (up negative), then takes the picture with the finger still down. */
    private fun hold(dp: Float, name: String) {
        val start = rule.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        val steps = 24
        rule.onRoot().performTouchInput { down(start); for (i in 1..steps) { advanceEventTime(16); moveTo(start + Offset(0f, dp * 3f * i / steps)) } }
        rule.mainClock.advanceTimeBy(100)
        rule.onRoot().captureRoboImage("$dir/swipeup/$name.png")
        rule.onRoot().performTouchInput { up() }
    }

    @Test fun midClose() { show(NavLayout.Swipe, SearchAt.Top); hold(-70f, "c-10-mid-close") }

    @Test fun midCloseArmed() { show(NavLayout.Swipe, SearchAt.Top); hold(-140f, "c-11-mid-close-past-threshold") }

    @Test fun midCloseTyped() {
        show(NavLayout.Swipe, SearchAt.Top)
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Night Swim")).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(600)
        hold(-90f, "c-12-mid-close-typed")
    }

    @Test fun twoTabsMidCloseBar() { show(NavLayout.TwoTabs, SearchAt.Bar); hold(70f, "b-05-mid-close-bar") }
}
