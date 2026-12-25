package app.still.music

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import org.robolectric.ParameterizedRobolectricTestRunner
import app.still.music.ui.Chrome
import app.still.music.ui.FadeRoom
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** At the end of a scrolling page the last row rests above where the chrome's fade begins, in every layout (no bar, two tabs, three). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ScrollEndTest(private val layout: NavLayout) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun layouts() = NavLayout.entries.map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        Toasts.dismiss()
        deck.currentId = "night-drive"; deck.playing = true; deck.durationMs = 214_000
        Nav.use(layout)
    }

    private fun show() {
        rule.setContent { StillMusicUi(deck, Fixtures.load(), "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun scrollToEnd() {
        repeat(25) { rule.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.2f, durationMillis = 120) }; rule.waitForIdle() }
    }

    /** Where the scrim's fade begins, from the top of the root (no system bars in the test). */
    private fun fadeStart(player: Boolean = true): Float {
        val h = rule.onRoot().getUnclippedBoundsInRoot().let { it.bottom - it.top }.value
        return h - (Chrome.islandFloat + Chrome.height(layout.hasBar, player) + FadeRoom).value
    }

    /** The mini player rests on the bar, or with no bar just above the gesture bar, and comes back there after the player opens and closes. */
    @Test fun miniPlayerSitsOnTheBarOrAtTheBottom() {
        show()
        val h = rule.onRoot().getUnclippedBoundsInRoot().let { it.bottom - it.top }.value
        val mini = rule.onNodeWithContentDescription("Night Drive, Neon Harbor")
        val want = h - (Chrome.islandFloat + (if (layout.hasBar) Chrome.island + Chrome.miniGap else 0.dp)).value
        assertEquals(want, mini.getUnclippedBoundsInRoot().bottom.value, 0.6f)
        rule.runOnUiThread { ui.openPlayer() }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.runOnUiThread { ui.closePlayer() }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        assertEquals(want, mini.getUnclippedBoundsInRoot().bottom.value, 0.6f)
    }

    @Test fun settingsLastCardClearsTheFade() {
        show(); ui.push(Route.Settings); rule.waitForIdle()
        scrollToEnd()
        val last = rule.onNodeWithText(BuildConfig.VERSION_NAME, substring = true).getUnclippedBoundsInRoot()
        assertTrue("last row ${last.bottom} must end above fade ${fadeStart()}", last.bottom.value <= fadeStart())
    }

    @Test fun libraryListLastRowClearsTheFade() {
        deck.currentId = null  // the mini player's own title would match a song row
        show(); ui.push(Route.AllSongs); rule.waitForIdle()
        scrollToEnd()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        val tracks = Fixtures.load().now.tracks
        val bottoms = tracks.flatMap { t -> rule.onAllNodesWithText(t.title).fetchSemanticsNodes().map { it.boundsInRoot.bottom } }
        val dens = rule.density.density
        assertTrue(bottoms.isNotEmpty())
        assertTrue("rows end at ${bottoms.max().div(dens)} over fade ${fadeStart()}", bottoms.max().div(dens) <= fadeStart(false))
    }
}
