package app.still.music

import app.still.kit.*
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeWithVelocity
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

/**
 * Swipe up to close search, the pull that opened it backwards (DESIGN.md, Navigation): on the field always,
 * on the results only when they were already at their end. The way a finger does it.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SearchCloseTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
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

    private fun show(layout: NavLayout = NavLayout.Swipe) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    /** Twenty rows in Recent: more than a screen. */
    private fun longRecent() = Recent.set(
        Fixtures.songs.map { Recent.Entry.song(it.id) } +
            listOf("Neon Harbor", "Ivy Lane", "The Quiet Hours", "Mara Vale", "Juno Park", "Solenne").map { Recent.Entry.artist(it) } +
            listOf(Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.album("Orbit|Mara Vale")),
    )

    private fun field() = rule.onNode(hasSetTextAction())
    private fun fields() = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
    /** Home's search pill (with two tabs the bar's round button is a Search button too, lower down). */
    private fun pillBounds() = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
    private fun fieldCenter() = field().fetchSemanticsNode().boundsInRoot.center
    /** Whether the soft keyboard is up (Robolectric's input method; focus itself comes back to the field there, not being in touch mode). */
    private fun keyboardUp() = shadowOf(rule.activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)).isSoftInputVisible
    private fun height() = rule.onRoot().fetchSemanticsNode().size.height.toFloat()

    private fun open() {
        rule.onRoot().performTouchInput { click(pillBounds().center) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        field().assertIsFocused()
    }

    /** xxhdpi: 3 px a dp. Closing needs search 36 dp away, about 58 dp of finger (the bar 28 dp, about 43). */
    private fun swipeUpFrom(start: Offset, dp: Float, ms: Long = 600) =
        rule.onRoot().performTouchInput { swipe(start, start - Offset(0f, dp * 3f), ms) }

    private fun assertHomeAsItWas(pillBefore: androidx.compose.ui.geometry.Rect) {
        assertFalse(ui.searching)
        assertEquals(0, fields())
        assertEquals(0f, ui.searchK.value, 0.001f)
        assertEquals("", ui.query)
        assertEquals(pillBefore, pillBounds())
        assertEquals(listOf<Route>(Route.Home), ui.stack(Page.Home).toList())
    }

    @Test fun swipeUpOnTheFieldCloses() {
        show()
        val before = pillBounds()
        open()
        field().performTextInput("night")
        rule.waitForIdle()
        swipeUpFrom(fieldCenter(), 150f)
        rule.waitForIdle()
        assertHomeAsItWas(before)
    }

    @Test fun afterThePullSwipingUpGoesBackHomeAsItWas() {
        show()
        val before = pillBounds()
        rule.onNodeWithText("Recently played").performTouchInput { swipeDown(startY = centerY, endY = centerY + 150f * 3f, durationMillis = 600) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(SearchAt.Top, ui.searchAt)
        // Up on Recent (two rows, nothing to scroll), well below the field.
        swipeUpFrom(Offset(rule.onRoot().fetchSemanticsNode().size.width / 2f, height() * 0.6f), 150f)
        rule.waitForIdle()
        assertHomeAsItWas(before)
    }

    @Test fun swipeUpOnAShortRecentCloses() {
        show()
        open()
        rule.onNodeWithText("Satellites").performTouchInput { swipeUp(startY = centerY, endY = centerY - 150f * 3f, durationMillis = 600) }
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, fields())
    }

    @Test fun aShortSwipeSpringsBackOpen() {
        show()
        open()
        swipeUpFrom(fieldCenter(), 30f, 800)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        rule.onNodeWithText("Satellites").assertExists()
    }

    @Test fun aQuickFlickUpClosesShortOfTheThreshold() {
        show()
        open()
        val start = rule.onNodeWithText("Satellites").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { swipeWithVelocity(start, start - Offset(0f, 30f * 3f), endVelocity = 1100f * 3f, durationMillis = 40) }
        rule.waitForIdle()
        assertFalse(ui.searching)
    }

    @Test fun aLongListScrollsInsteadOfClosing() {
        longRecent()
        show()
        open()
        val first = rule.onNodeWithText("Paper Moons")
        val top = first.fetchSemanticsNode().boundsInRoot.top
        swipeUpFrom(Offset(rule.onRoot().fetchSemanticsNode().size.width / 2f, height() * 0.7f), 150f, 800)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        assertNotEquals(top, first.fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun aDragThatReachesTheEndOnItsWayDoesNotClose() {
        longRecent()
        show()
        open()
        val w = rule.onRoot().fetchSemanticsNode().size.width / 2f
        // From the top, up the screen twice (above the mini player): the list runs into its end mid drag, and stays open.
        rule.onRoot().performTouchInput { swipe(Offset(w, height() * 0.75f), Offset(w, height() * 0.1f), 1500) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        rule.onRoot().performTouchInput { swipe(Offset(w, height() * 0.75f), Offset(w, height() * 0.1f), 1500) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        // Now at its end when the finger comes down: the next swipe up closes.
        swipeUpFrom(Offset(w, height() * 0.6f), 150f)
        rule.waitForIdle()
        assertFalse(ui.searching)
    }

    @Test fun aFlingThatHitsTheEndDoesNotClose() {
        longRecent()
        show()
        open()
        val w = rule.onRoot().fetchSemanticsNode().size.width / 2f
        rule.onRoot().performTouchInput { swipeWithVelocity(Offset(w, height() * 0.7f), Offset(w, height() * 0.3f), endVelocity = 6000f * 3f, durationMillis = 120) }
        rule.mainClock.advanceTimeBy(3000)
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
    }

    @Test fun theCloseArmsOnceAndDisarmsOnce() {
        show()
        open()
        val arm = Tactile.constant(Tap.Arm)
        val disarm = Tactile.constant(Tap.Disarm)
        var arms = 0; var disarms = 0
        fun look() {
            when (shadowOf(view).lastHapticFeedbackPerformed()) { arm -> arms++; disarm -> disarms++ }
            view.performHapticFeedback(-1)
        }
        val start = rule.onNodeWithText("Satellites").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(start) }
        // Up well past the threshold in small steps, then back under it: one arm, one disarm.
        for (i in 1..40) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start - Offset(0f, i * 12f)) }; rule.waitForIdle(); look() }
        for (i in 39 downTo 4) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start - Offset(0f, i * 12f)) }; rule.waitForIdle(); look() }
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, arms)
        assertEquals(1, disarms)
        assertTrue(ui.searching)
    }

    @Test fun theKeyboardGoesAsSoonAsTheCloseMoves() {
        show()
        open()
        assertTrue(keyboardUp())
        val start = fieldCenter()
        // Keep the finger moving at frame speed. Waiting out the page dots' fade between
        // small moves turns the touch into a long press before it clears touch slop.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        for (i in 1..12) {
            rule.onRoot().performTouchInput { moveTo(start - Offset(0f, i * 6f), 16) }
            rule.mainClock.advanceTimeByFrame()
            if (ui.searchClosing) assertFalse(keyboardUp())
        }
        // Mid swipe, short of the threshold: search follows the finger, the keyboard is already gone.
        assertTrue(ui.searching)
        assertTrue(ui.searchClosing)
        assertTrue(ui.searchK.value < 1f)
        assertFalse(keyboardUp())
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
    }

    @Test fun twoTabsSwipeDownOnTheBarCloses() {
        show(NavLayout.TwoTabs)
        val orb = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().maxBy { it.boundsInRoot.top }
        rule.onRoot().performTouchInput { click(orb.boundsInRoot.center) }
        rule.waitForIdle()
        assertEquals(SearchAt.Bar, ui.searchAt)
        field().assertIsFocused()
        val start = fieldCenter()
        // Up on the bar is not its way: nothing happens.
        swipeUpFrom(start, 150f)
        rule.waitForIdle()
        assertTrue(ui.searching)
        rule.onRoot().performTouchInput { swipe(start, start + Offset(0f, 150f * 3f), 600) }
        rule.waitForIdle()
        assertFalse(ui.searching)
        assertEquals(0, fields())
        assertEquals(2, rule.onAllNodes(hasRole(Role.Tab)).fetchSemanticsNodes().size)
    }

    @Test fun twoTabsPullOpenedSearchSwipesUpToo() {
        show(NavLayout.TwoTabs)
        val before = pillBounds()
        rule.onNodeWithText("Recently played").performTouchInput { swipeDown(startY = centerY, endY = centerY + 150f * 3f, durationMillis = 600) }
        rule.waitForIdle()
        assertEquals(SearchAt.Top, ui.searchAt)
        swipeUpFrom(fieldCenter(), 150f)
        rule.waitForIdle()
        assertHomeAsItWas(before)
    }
}
