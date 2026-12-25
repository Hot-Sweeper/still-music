package app.still.music

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Pull down to search, the way a finger does it (DESIGN.md, Phone app, Search). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchPullTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        Recent.set(emptyList())
        // The Search tab's own pull (three tabs); Home's pull with two pages is in TwoPageTest.
        Nav.use(NavLayout.ThreeTabs)
        rule.setContent { StillMusicUi(FakeDeck(), lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(Page.Search) }
        rule.waitForIdle()
        // Picking Search focuses the field; dragging the page up puts the keyboard away again.
        field().assertIsFocused()
        browse().performTouchInput { swipeUp(startY = centerY, endY = centerY - 200f, durationMillis = 300) }
        rule.waitForIdle()
        field().assertIsNotFocused()
    }

    private fun field() = rule.onNode(hasSetTextAction())

    /** Search settled on screen, the field not focused: a finger pulls only the page it can see. */
    private fun showSearch() {
        rule.runOnIdle { ui.scope.launch { ui.tabs.scrollToPage(1) } }
        rule.waitForIdle()
        field().assertIsNotFocused()
    }
    private fun browse() = rule.onNodeWithText("What you play or open from search shows up here.")

    /** xxhdpi: 3 px a dp. The page must come 44 dp down, which takes about 75 dp of finger (and the touch slop). */
    private fun pull(dp: Float, ms: Long = 600) =
        browse().performTouchInput { swipeDown(startY = centerY, endY = centerY + dp * 3f, durationMillis = ms) }

    @Test fun pullPastTheThresholdFocusesTheField() {
        showSearch()
        pull(150f)
        rule.waitForIdle()
        field().assertIsFocused()
    }

    @Test fun shortPullSpringsBackWithoutFocus() {
        showSearch()
        pull(70f)
        rule.waitForIdle()
        field().assertIsNotFocused()
    }

    @Test fun headingAndFieldPullToo() {
        showSearch()
        rule.onNode(isHeading() and hasText("Search")).performTouchInput { swipeDown(startY = centerY, endY = centerY + 150f * 3f, durationMillis = 600) }
        rule.waitForIdle()
        field().assertIsFocused()
    }

    @Test fun swipingToAnotherTabPutsTheKeyboardAway() {
        showSearch()
        pull(150f)
        rule.waitForIdle()
        field().assertIsFocused()
        browse().performTouchInput { swipeLeft(startX = centerX + 300f, endX = centerX - 300f, durationMillis = 300) }
        rule.waitForIdle()
        field().assertIsNotFocused()
        rule.runOnIdle { assert(ui.tabs.settledPage == 2) { "landed on ${ui.tabs.settledPage}" } }
    }

    @Test fun aSongMenuOverTheKeyboardPutsItAwayFirst() {
        showSearch()
        pull(150f)
        rule.waitForIdle()
        field().assertIsFocused()
        // What holding a song does: its menu opens.
        rule.runOnIdle { ui.menu = ui.library.now.shown.first() }
        rule.waitForIdle()
        field().assertIsNotFocused()
    }
}
