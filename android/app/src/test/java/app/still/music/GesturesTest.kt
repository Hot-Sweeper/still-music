package app.still.music

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Taps and swipes the way a finger does them, on the JVM. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class GesturesTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val warmed = mutableListOf<String>()

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { warmed += it }
        // The island's tabs and pill: three tabs, as they always were (TwoPageTest has the other layouts).
        Nav.use(NavLayout.ThreeTabs)
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    /** All songs, where "Low Tide" is the fourth row and the only node with that text. */
    private fun row(title: String = "Low Tide"): SemanticsNodeInteraction {
        if (ui.stack(Page.Home).last() != Route.AllSongs) { ui.push(Route.AllSongs); rule.waitForIdle() }
        return rule.onAllNodes(hasText(title))[0]
    }

    private fun mini() = rule.onNodeWithContentDescription("Night Drive, Neon Harbor")

    @Test fun tapPlaysTheListFromThatSong() {
        row().performClick()
        val call = deck.calls.last()
        assertTrue(call, call.startsWith("play:") && call.endsWith("@3"))
        assertEquals("low-tide", deck.currentId)
    }

    // A deliberate pull (RowSwipeGestureTest.pullRow): a swipe that sets off at full speed is a page swipe, not the row's.
    @Test fun swipeRightPlaysNext() {
        row().performTouchInput { pullRow(1) }
        assertTrue(deck.calls.toString(), "playNext:low-tide" in deck.calls)
    }

    @Test fun swipeLeftAddsToQueue() {
        row().performTouchInput { pullRow(-1) }
        assertTrue(deck.calls.toString(), "addToQueue:low-tide" in deck.calls)
    }

    @Test fun shortSwipeDoesNothing() {
        row().performTouchInput { swipeRight(startX = centerX, endX = centerX + 60f, durationMillis = 400) }
        assertTrue(deck.calls.toString(), deck.calls.none { it.startsWith("playNext") || it.startsWith("play:") })
    }

    @Test fun holdOpensTheMenu() {
        row().performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("low-tide", ui.menu?.id)
        rule.onNodeWithContentDescription("Add to playlist").assertExists()
    }

    @Test fun tapOnMiniPlayerOpensThePlayer() {
        mini().performClick()
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
    }

    @Test fun pullUpOpensAndPullDownCloses() {
        mini().performTouchInput { swipeUp(startY = centerY, endY = centerY - 900f, durationMillis = 250) }
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        rule.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f, durationMillis = 250) }
        rule.waitForIdle()
        assertEquals(0f, ui.expand.value, 0.001f)
    }

    @Test fun smallPullSettlesBack() {
        mini().performTouchInput { swipeUp(startY = centerY, endY = centerY - 120f, durationMillis = 900) }
        rule.waitForIdle()
        assertEquals(0f, ui.expand.value, 0.001f)
    }

    @Test fun sidewaysOnMiniPlayerSkips() {
        deck.previousId = "low-tide"
        mini().performTouchInput { swipeLeft(startX = centerX + 150f, endX = centerX - 350f, durationMillis = 200) }
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "next" in deck.calls)
        // The player moved on: the pill holds the next song, and the one that played is now the one before.
        assertEquals("satellites", deck.currentId)
        rule.onNodeWithContentDescription("Satellites, Mara Vale").performTouchInput { swipeRight(startX = centerX - 150f, endX = centerX + 350f, durationMillis = 200) }
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "previousSong" in deck.calls)
        assertEquals("night-drive", deck.currentId)
    }

    @Test fun noSongBeforeMeansNoSkipBack() {
        deck.previousId = null
        mini().performTouchInput { swipeRight(startX = centerX - 150f, endX = centerX + 350f, durationMillis = 200) }
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "previousSong" !in deck.calls)
    }

    @Test fun shortSlideOnMiniPlayerSpringsBack() {
        mini().performTouchInput { swipeLeft(startX = centerX + 50f, endX = centerX - 60f, durationMillis = 600) }
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "next" !in deck.calls)
    }

    @Test fun draggingTheTabPillMovesToTheTabWhereItIsLetGo() {
        val island = rule.onNodeWithContentDescription("Home")
        // From Home across Search to Library, along the island.
        rule.onRoot().performTouchInput {
            val y = island.fetchSemanticsNode().boundsInRoot.center.y
            val x0 = island.fetchSemanticsNode().boundsInRoot.center.x
            down(Offset(x0, y))
            for (i in 1..30) { advanceEventTime(16); moveTo(Offset(x0 + i * (width * 0.62f) / 30f, y)) }
            advanceEventTime(120)
            up()
        }
        rule.waitForIdle()
        assertEquals(2, ui.tabs.currentPage)
        // A plain tap still picks a tab.
        rule.onNodeWithContentDescription("Search").performClick()
        rule.waitForIdle()
        assertEquals(1, ui.tabs.currentPage)
    }

    @Test fun holdingThePillAndLettingGoPicksTheTabUnderIt() {
        rule.onNodeWithContentDescription("Library").performTouchInput {
            down(center)
            advanceEventTime(400)
            up()
        }
        rule.waitForIdle()
        assertEquals(2, ui.tabs.currentPage)
    }

    @Test fun swipingThePagesChangesTabs() {
        // On the page titles (the rows keep sideways swipes for themselves).
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.9f, height * 0.07f), Offset(width * 0.1f, height * 0.07f), 200) }
        rule.waitForIdle()
        assertEquals(1, ui.tabs.currentPage)
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.9f, height * 0.07f), Offset(width * 0.1f, height * 0.07f), 200) }
        rule.waitForIdle()
        assertEquals(2, ui.tabs.currentPage)
    }

    @Test fun backLeavesAPage() {
        ui.push(Route.Albums)
        rule.waitForIdle()
        assertEquals(2, ui.stack(Page.Home).size)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertEquals(1, ui.stack(Page.Home).size)
    }

    @Test fun foundSongWarmsOnTouchAndPlaysWithoutSaving() {
        ui.select(Page.Search)
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Night Swim").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Night Swim"))[0].performClick()
        assertTrue(warmed.toString(), "Qwerty01234" in warmed)
        val call = deck.calls.last()
        // The whole result list is queued from the tapped one; the one already kept plays from the library.
        assertEquals("play:night-drive,yt:ZyXwVu98765,yt:Qwerty01234,yt:Asdfgh56789@2", call)
        assertTrue(Previews.isPreview(deck.currentId))
        // Listening keeps nothing: no new song, no history entry.
        assertTrue(StillMusicApp.instance.library.now.byId["yt:Qwerty01234"] == null)
    }

    @Test fun likingAfterOpenToggles() {
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
        val before = "night-drive" in StillMusicApp.instance.library.now.liked
        rule.onNodeWithContentDescription(if (before) "Remove from Liked songs" else "Add to Liked songs").performClick()
        assertEquals(!before, "night-drive" in StillMusicApp.instance.library.now.liked)
    }
}
