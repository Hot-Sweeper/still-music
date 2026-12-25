package app.still.music

import app.still.kit.*
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A deliberate pull on a song row, the way a hand does it: lands, eases off sideways (2 dp a frame),
 * pulls [dp] more at a steady 500 dp/s, then holds still past the trigger for [hold] ms and lets go.
 */
internal fun TouchInjectionScope.pullRow(dir: Int, at: Offset = center, dp: Float = 150f, hold: Long = 160, lift: Boolean = true) {
    down(at)
    repeat(8) { moveBy(Offset(dir * 2f * density, 0f), 16) }
    repeat((dp / 8f).toInt()) { moveBy(Offset(dir * 8f * density, 0f), 16) }
    var t = 0L
    while (t < hold) { moveBy(Offset(dir * 0.3f * density, 0f), 16); t += 16 }
    if (lift) up()
}

/**
 * Where accidental queueing came from, as gestures: a quick page swipe that starts on a row, a scroll that
 * drifts, a throw toward a page, and a pull brought back. A deliberate pull queues, and its toast can undo it;
 * the corpus of hands across layouts is SwipeIntentTest.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class RowSwipeGestureTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View
    private val start = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }

    @Before fun setUp() {
        Toasts.dismiss()
        Sound.useHaptics(true)
        deck.currentId = "night-drive"; deck.durationMs = 214_000
        deck.upNext = start
    }

    /** [layout], on [page], with All songs open there. */
    private fun show(layout: NavLayout, page: Page) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.select(page) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.AllSongs) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
    }

    private fun row() = rule.onAllNodes(hasText("Low Tide"))[0]
    private fun rowY() = row().fetchSemanticsNode().boundsInRoot.center.y
    private fun queued() = deck.calls.filter { it.startsWith("playNext") || it.startsWith("addToQueue") }
    private fun settle() { rule.mainClock.advanceTimeBy(1000); rule.waitForIdle() }
    private fun haptic() = shadowOf(view).lastHapticFeedbackPerformed()
    private fun clearHaptic() { view.performHapticFeedback(-1) }

    @Test fun aQuickSwipeRightOverARowGoesBackAndQueuesNothing() {
        show(NavLayout.Swipe, Page.Library)
        val y = rowY()
        // 250 dp in 160 ms, starting on the row: back to Library.
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), 160) }
        settle()
        assertEquals(Page.Library, ui.page)
        assertEquals(listOf(Route.Library), ui.stack().toList())
        assertEquals(emptyList<String>(), queued())
        assertEquals(start, deck.upNext)
    }

    @Test fun aQuickPageSwipeOverARowOnHomeGoesToLibrary() {
        show(NavLayout.Swipe, Page.Home)
        val y = rowY()
        // Starts left of the options button so the row is what the finger lands on.
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.7f, y), Offset(width * 0.1f, y), 160) }
        settle()
        assertEquals(Page.Library, ui.page)
        assertEquals(emptyList<String>(), queued())
    }

    @Test fun twoTabsPageSwipeOverARowToo() {
        show(NavLayout.TwoTabs, Page.Library)
        val y = rowY()
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), 160) }
        settle()
        assertEquals(Page.Library, ui.page)
        assertEquals(listOf(Route.Library), ui.stack().toList())
        assertEquals(emptyList<String>(), queued())
    }

    @Test fun aDiagonalOrDriftingScrollNeverQueues() {
        show(NavLayout.ThreeTabs, Page.Library)
        val y = rowY()
        // A flat diagonal (34 degrees) and a scroll that drifts sideways, both slow enough to be pulls.
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.2f, y), Offset(width * 0.2f + 150f * density, y - 100f * density), 600) }
        settle()
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.3f, y), Offset(width * 0.3f + 70f * density, y - 220f * density), 500) }
        settle()
        assertEquals(emptyList<String>(), queued())
    }

    @Test fun aDeliberatePullQueuesEitherWay() {
        show(NavLayout.Swipe, Page.Library)
        row().performTouchInput { pullRow(1) }
        settle()
        assertEquals(listOf("playNext:low-tide"), queued())
        // And it is not the pages that moved.
        assertEquals(Page.Library, ui.page)
        row().performTouchInput { pullRow(-1) }
        settle()
        assertEquals(listOf("playNext:low-tide", "addToQueue:low-tide"), queued())
    }

    @Test fun aSlowStartThatTurnsIntoAThrowGoesToThePages() {
        // Eases off like a pull (so the row takes it), then thrown at about 1900 dp/s before the trigger: a page
        // swipe after all (December 2026). The row hands it to the pages, which go back to Library; nothing is queued.
        // (Until then the row kept it and it only sprang back.)
        show(NavLayout.ThreeTabs, Page.Library)
        row().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(2f * density, 0f), 16) }
            repeat(6) { moveBy(Offset(30f * density, 0f), 16) }
            up()
        }
        settle()
        assertEquals(emptyList<String>(), queued())
        assertEquals(Page.Library, ui.page)
        assertEquals(listOf(Route.Library), ui.stack().toList())
    }

    @Test fun aThrowWithNoPageThatWayRuns() {
        // Library is the last page: a throw left can only mean the row, so it queues even let go at full speed.
        show(NavLayout.ThreeTabs, Page.Library)
        row().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-2f * density, 0f), 16) }
            repeat(6) { moveBy(Offset(-30f * density, 0f), 16) }
            up()
        }
        settle()
        assertEquals(listOf("addToQueue:low-tide"), queued())
        assertEquals(Page.Library, ui.page)
    }

    @Test fun anOrdinaryBriskSwipeOnARowQueues() {
        // The way a hand swipes without thinking (December 2026): about 690 dp/s across, easing off at the end,
        // no hold. Toward Home, where the pages could take it too: the row keeps it, it arms as it slows, and it
        // queues; the pages stay where they are.
        show(NavLayout.Swipe, Page.Library)
        row().performTouchInput {
            down(center)
            repeat(15) { moveBy(Offset(11f * density, 0f), 16) }
            repeat(4) { moveBy(Offset(3f * density, 0f), 16) }
            up()
        }
        settle()
        assertEquals(listOf("playNext:low-tide"), queued())
        assertEquals(Page.Library, ui.page)
    }

    @Test fun aPullLetGoWhileStillMovingQueues() {
        // Past the trigger and let go mid pull at about 700 dp/s, never slowing: still a pull, it queues.
        show(NavLayout.Swipe, Page.Library)
        row().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(2f * density, 0f), 16) }
            repeat(12) { moveBy(Offset(11f * density, 0f), 16) }
            up()
        }
        settle()
        assertEquals(listOf("playNext:low-tide"), queued())
        assertEquals(Page.Library, ui.page)
    }

    @Test fun armedThenBroughtBackDisarmsAndDoesNothing() {
        show(NavLayout.ThreeTabs, Page.Library)
        clearHaptic()
        // Touch input is sent when each block ends, so each step is its own block.
        row().performTouchInput { pullRow(1, lift = false) }
        // Armed: the threshold tap, once, however long it is held there or pulled on.
        assertEquals(Tactile.constant(Tap.Arm), haptic())
        clearHaptic()
        row().performTouchInput { repeat(10) { moveBy(Offset(1f * density, 0f), 16) } }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(-1, haptic())
        // Back under the trigger: the release tap.
        row().performTouchInput { repeat(12) { moveBy(Offset(-8f * density, 0f), 16) } }
        assertEquals(Tactile.constant(Tap.Disarm), haptic())
        row().performTouchInput { repeat(8) { moveBy(Offset(0f, 0f), 16) }; up() }
        settle()
        assertEquals(emptyList<String>(), queued())
    }

    @Test fun holdingStillPastTheTriggerArms() {
        // No moves at all while held (some phones send none): it still arms, then runs. Left on Library, where no
        // page lies, so the quick way there stays the row's (toward a page it would be a flick, handed to the pages).
        show(NavLayout.ThreeTabs, Page.Library)
        clearHaptic()
        row().performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(-2f * density, 0f), 16) }
            repeat(6) { moveBy(Offset(-30f * density, 0f), 16) }
        }
        // Still moving fast (about 1900 dp/s) a moment ago: not armed yet.
        assertTrue(haptic() != Tactile.constant(Tap.Arm))
        rule.mainClock.advanceTimeBy(200)
        assertEquals(Tactile.constant(Tap.Arm), haptic())
        row().performTouchInput { up() }
        settle()
        assertEquals(listOf("addToQueue:low-tide"), queued())
    }

    @Test fun undoPutsTheQueueBackExactly() {
        show(NavLayout.ThreeTabs, Page.Library)
        // A song already queued by hand, then Play next.
        deck.upNext = listOf(QueueEntry("glass-garden", 7, true)) + start
        val was = deck.upNext
        row().performTouchInput { pullRow(1) }
        settle()
        assertEquals("low-tide", deck.upNext.first().id)
        val toast = Toasts.shown!!
        assertEquals("Undo", toast.action)
        rule.runOnUiThread { Toasts.act() }
        assertEquals(was, deck.upNext)
        // Add to queue goes after the hand queued song; Undo takes out that one only.
        row().performTouchInput { pullRow(-1) }
        settle()
        assertEquals(listOf("glass-garden", "low-tide", "satellites", "paper-moons"), deck.upNext.map { it.id })
        rule.runOnUiThread { Toasts.act() }
        assertEquals(was, deck.upNext)
    }
}
