package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.DeckMath
import app.still.music.ui.NowMath
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.queueRows
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Now Playing's gestures: the rules on their own, then a finger on the real screen. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowPlayingTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.previousId = "low-tide"
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water", "polaroid").mapIndexed { i, id -> QueueEntry(id, i + 1, i < 2) }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun openPlayer() {
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
    }

    /* ---------------------------------------------------------- the rules */

    @Test fun theDeckArmsAtTheMarkAndHoldsItTillTheFingerComesBack() {
        val commit = 300f; val hyst = 24f
        fun armed(was: Int, raw: Float, next: Boolean = true, prev: Boolean = true) = app.still.music.ui.deckArmed(was, raw, commit, hyst, next, prev)
        // Under the mark: not armed. At it: armed toward the song it brings (left brings the next one).
        assertEquals(0, armed(0, -299f))
        assertEquals(1, armed(0, -300f))
        assertEquals(-1, armed(0, 300f))
        // Armed, it holds just under the mark (a resting finger never flickers), and lets go past the edge.
        assertEquals(1, armed(1, -290f))
        assertEquals(1, armed(1, -276f))
        assertEquals(0, armed(1, -275f))
        // Unarmed, the same place is not armed: what the finger crossed is what counts.
        assertEquals(0, armed(0, -290f))
        // The other side never inherits it, and a side with no song never arms.
        assertEquals(0, armed(1, 290f))
        assertEquals(0, armed(0, -900f, next = false))
        assertEquals(0, armed(0, 900f, prev = false))
        // The carousel: a neighbour waits a step away, the cover's half plus the gap plus its own half at the waiting size.
        val step = DeckMath.step(1000f, 60f)
        assertEquals(1000f * (1f + DeckMath.SIDE_SCALE) / 2f + 60f, step, 1e-3f)
        // One to one while a song is that way, a soft rubber band past a whole step...
        assertEquals(-420f, DeckMath.travel(-420f, step, 140f, true), 0f)
        assertEquals(-step, DeckMath.travel(-step, step, 140f, true), 0f)
        val over = -DeckMath.travel(-step - 400f, step, 140f, true) - step
        assertTrue("$over", over > 0f && over < step * DeckMath.OVER)
        // ...and with none that way only the rubber band, never past its wall, never stuck.
        val band = DeckMath.travel(300f, step, 140f, false)
        assertTrue("$band", band > 0f && band < 140f)
        assertTrue(DeckMath.travel(50_000f, step, 140f, false) <= 140f)
        assertTrue(DeckMath.travel(10f, step, 140f, false) > 8f)
        // A carousel caught where it is goes on from the finger travel that put it there.
        for (raw in floatArrayOf(-30f, -700f, -step - 90f, 220f)) {
            val x = DeckMath.travel(raw, step, 140f, raw > -9999f)
            assertEquals(raw, DeckMath.untravel(x, step, 140f, true), 0.5f)
        }
        assertEquals(200f, DeckMath.untravel(DeckMath.travel(200f, step, 140f, false), step, 140f, false), 0.5f)
        // The titles: whole in the middle, gone by TITLE_GONE of a step, symmetric.
        assertEquals(1f, DeckMath.titleAlpha(0f), 0f)
        assertEquals(0f, DeckMath.titleAlpha(DeckMath.TITLE_GONE), 1e-4f)
        assertEquals(DeckMath.titleAlpha(0.2f), DeckMath.titleAlpha(-0.2f), 0f)
        // Even paused, or on a short phone, a neighbour waits entirely past the edge.
        for (rest in listOf(1f, app.still.music.ui.RestMath.COVER)) for (edge in listOf(560f, 690f)) {
            val scale = DeckMath.travelScale(step, 1000f, rest, edge)
            assertEquals(edge, step * scale - 500f * rest * DeckMath.SIDE_SCALE, 0.001f)
        }
    }

    /** Another Still app's music card opens Now Playing, and what it asked for over it (docs/session.md). */
    @Test fun anotherStillAppOpensThePlayerAndItsMenu() {
        val intent = android.content.Intent("app.still.music.PLAYER")
        rule.runOnUiThread { ui.showPlayer(android.content.Intent("something.else")) }
        rule.waitForIdle()
        assertEquals(0f, ui.expand.value, 0f)
        rule.runOnUiThread { ui.showPlayer(intent) }
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0f)
        assertEquals(null, ui.menu)
        rule.runOnUiThread { ui.showPlayer(intent.putExtra("panel", "menu")) }
        rule.waitForIdle()
        assertEquals("night-drive", ui.menu?.id)
        assertTrue(ui.menuFromPlayer)
        rule.runOnUiThread { ui.showPlayer(intent.putExtra("panel", "queue")) }
        rule.waitForIdle()
        assertEquals(null, ui.menu)
        assertEquals("answered once", null, ui.panelAsked)
    }

    @Test fun lettingGoGoesOnlyByTheArmedState() {
        val flick = 2400f; val minFlick = 42f
        fun d(raw: Float, v: Float, armed: Int, next: Boolean = true, prev: Boolean = true) = app.still.music.ui.deckDecision(raw, v, armed, flick, minFlick, next, prev)
        // Armed: it skips, whatever the finger does last (even thrown back).
        assertEquals(1, d(-361f, 0f, 1)); assertEquals(-1, d(361f, 0f, -1))
        assertEquals(1, d(-280f, 5000f, 1))
        // Unarmed: it falls back, however far it went...
        assertEquals(0, d(-299f, 0f, 0))
        assertEquals(0, d(-299f, -2000f, 0))
        // ...unless it is a clear flick the way it went, once it has gone a little.
        assertEquals(1, d(-100f, -3000f, 0))
        assertEquals(0, d(-100f, 3000f, 0))
        assertEquals(0, d(-10f, -3000f, 0))
        assertEquals(0, d(-900f, -3000f, 0, next = false))
        assertEquals(0, d(900f, 3000f, 0, prev = false))
    }

    @Test fun queueOpensPastHalfwayOrOnAFlick() {
        assertTrue(NowMath.panelOpens(0.5f, 0f))
        assertFalse(NowMath.panelOpens(0.49f, 0f))
        assertTrue(NowMath.panelOpens(0.1f, 2f))
        assertFalse(NowMath.panelOpens(0.9f, -2f))
        assertTrue(NowMath.panelOpens(0.7f, -1f))
    }

    @Test fun reorderTradesWithTheRowUnderItsMiddle() {
        val slots = listOf(NowMath.Slot("a", 0, 100), NowMath.Slot("b", 100, 100), NowMath.Slot("c", 200, 100))
        assertNull(NowMath.swapTarget(50f, slots, "a"))
        assertEquals("b", NowMath.swapTarget(150f, slots, "a"))
        assertEquals("c", NowMath.swapTarget(299f, slots, "a"))
        assertNull(NowMath.swapTarget(300f, slots, "a"))
        assertEquals("a", NowMath.swapTarget(0f, slots, "c"))
    }

    @Test fun rowKeysSurviveMovesAndRepeats() {
        val a = queueRows(listOf(QueueEntry("x", 1, false), QueueEntry("y", 2, false), QueueEntry("x", 3, false)))
        assertEquals(listOf("q:x#1", "q:y#1", "q:x#2"), a.map { it.key })
        // After the player moves y to the front its key stays.
        val b = queueRows(listOf(QueueEntry("y", 1, false), QueueEntry("x", 2, false), QueueEntry("x", 3, false)))
        assertEquals(a[1].key, b[0].key)
    }

    @Test fun edgeScrollEasesInAndIsFastestAtTheEdge() {
        assertEquals(0f, NowMath.edgeSpeed(0f, 100f), 0f)
        assertEquals(100f, NowMath.edgeSpeed(1f, 100f), 0.001f)
        assertEquals(100f, NowMath.edgeSpeed(3f, 100f), 0.001f)
        assertTrue(NowMath.edgeSpeed(0.25f, 100f) < 25f)
        var last = -1f
        for (i in 0..20) { val v = NowMath.edgeSpeed(i / 20f, 100f); assertTrue(v >= last); last = v }
    }

    @Test fun scrubMovesWithTheFingerNeverToIt() {
        // From where the song was when taken, by the finger's travel since, along the line's width.
        assertEquals(0.3f, NowMath.scrubFrom(0.2f, 50f, 500f), 0.0001f)
        assertEquals(1f, NowMath.scrubFrom(0.9f, 400f, 500f), 0f)
        assertEquals(0f, NowMath.scrubFrom(0.1f, -400f, 500f), 0f)
        // Run past the end and back, the finger meets the song where it left it: no offset is kept.
        assertEquals(0.9f, NowMath.scrubFrom(0.9f, 0f, 500f), 0f)
    }

    @Test fun rhythmFillsTallAndShortPhonesWithoutADeadGap() {
        // Pixel 10 Pro XL: 412 x 915 dp, 52 dp status bar, 24 dp gesture bar (dp = 1 here).
        val tall = app.still.music.ui.NowLayout.of(412f, 915f, 52f, 24f, 1f)
        assertEquals(364f, tall.cover, 0.01f)
        assertTrue("${tall.coverTop}", tall.coverTop - 52f - 56f in 30f..70f)
        assertTrue("${tall.gapBelow}", tall.gapBelow in 50f..100f)
        // Everything adds up to the screen exactly.
        val stack = tall.coverTop + tall.cover + 20f + 60f + 16f + 48f + 96f + tall.gapBelow + 64f + 24f
        assertEquals(915f, stack, 0.01f)
        // A short phone: the cover gives way, the gaps stay small but never negative.
        val short = app.still.music.ui.NowLayout.of(360f, 700f, 24f, 48f, 1f)
        assertTrue("${short.cover}", short.cover < 312f)
        assertTrue(short.gapBelow >= 0f && short.coverTop >= 24f + 56f)
        assertEquals(700f, short.coverTop + short.cover + 240f + short.gapBelow + 64f + 48f, 0.01f)
    }

    /* ---------------------------------------------------- with a finger */

    @Test fun scrubberMovesFromWhereTheSongIsWhereverItIsTaken() {
        openPlayer()
        val bar = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot
        val cy = bar.center.y
        val line = bar.width - 2 * 12 * dp
        // Taken 26 dp above the line, far right of where the song is (0:00): the song does not jump there.
        rule.onRoot().performTouchInput { down(Offset(bar.left + bar.width * 0.8f, cy - 26 * dp)); up() }
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), deck.calls.none { it.startsWith("seek:") })
        // Moved 40 % of the line's width to the right, near it: the song moves 40 % from its place, once, on lifting.
        rule.onRoot().performTouchInput {
            down(Offset(bar.left + bar.width * 0.5f, cy - 26 * dp))
            repeat(10) { moveBy(Offset(line * 0.04f, 0f), 16) }
            up()
        }
        rule.waitForIdle()
        val seeks = deck.calls.filter { it.startsWith("seek:") }
        assertEquals(deck.calls.toString(), 1, seeks.size)
        val ms = seeks[0].removePrefix("seek:").toLong()
        // (Not 0.5 + 0.4 of the line, where the finger ended: that would be the jump to the finger.)
        assertTrue("$ms", ms in 72_000L..92_000L)
        // Far below the line (160 dp) it keeps the finger, still one to one; the player stays open.
        deck.calls.clear()
        rule.onRoot().performTouchInput {
            down(Offset(bar.left + bar.width * 0.2f, cy))
            moveBy(Offset(0f, 160 * dp), 16)
            repeat(10) { moveBy(Offset(line * 0.04f, 0f), 16) }
            up()
        }
        rule.waitForIdle()
        val more = deck.calls.last { it.startsWith("seek:") }.removePrefix("seek:").toLong() - ms
        assertTrue("$more", more in 72_000L..92_000L)
        assertEquals(1f, ui.expand.value, 0.001f)
    }

    @Test fun aLongScrubBackAndForthEndsExactlyWhereTheFingerSays() {
        openPlayer()
        val bar = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot
        val cy = bar.center.y
        val line = bar.width - 2 * 12 * dp
        val dur = deck.durationMs
        val from = deck.positionMs().toFloat() / dur
        val x0 = bar.left + bar.width * 0.3f
        var x = x0
        var taken = 0f
        val slop = rule.onRoot().fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        rule.onRoot().performTouchInput {
            down(Offset(x0, cy))
            // Past the slop: from the slop's edge on, the song follows the finger.
            x += 20 * dp; moveTo(Offset(x, cy), 16); taken = x0 + slop
            val rnd = java.util.Random(7)
            // Forty sweeps left and right, some well past either end, the thumb wobbling up and down as a thumb does (up to 90 dp).
            repeat(40) { i ->
                val target = bar.left + bar.width * (if (i % 7 == 3) 1.3f else if (i % 9 == 5) -0.3f else 0.1f + 0.8f * rnd.nextFloat())
                val steps = 6 + rnd.nextInt(10)
                val dx = (target - x) / steps
                repeat(steps) {
                    x += dx
                    val wobble = (rnd.nextFloat() * 2f - 1f) * 90f * dp
                    moveTo(Offset(x + rnd.nextFloat() * 0.6f - 0.3f, cy + wobble), 16)
                }
            }
            // And back to a known place, near the line.
            x = bar.left + bar.width * 0.62f
            moveTo(Offset(x, cy + 3 * dp), 16)
            up()
        }
        rule.waitForIdle()
        val seeks = deck.calls.filter { it.startsWith("seek:") }
        assertEquals(deck.calls.toString(), 1, seeks.size)
        val ms = seeks[0].removePrefix("seek:").toLong()
        val expected = ((from + (x - taken) / line).coerceIn(0f, 1f) * dur).toLong()
        // Within a pixel of the line: one pixel is this much of the song.
        val px = dur / line
        assertTrue("$ms vs $expected (1 px = $px ms)", kotlin.math.abs(ms - expected) <= px + 1)
    }

    @Test fun coverPullSkipsAndShortPullSettlesBack() {
        openPlayer()
        val w = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
        val y = rule.onRoot().fetchSemanticsNode().size.height * 0.3f
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.6f, y), Offset(w * 0.45f, y), 400) }
        rule.waitForIdle()
        assertFalse(deck.calls.toString(), "next" in deck.calls)
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.9f, y), Offset(w * 0.05f, y), 250) }
        rule.mainClock.advanceTimeBy(2500)
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "next" in deck.calls)
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.1f, y), Offset(w * 0.95f, y), 250) }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), "previousSong" in deck.calls)
        // Neither closed the player.
        assertEquals(1f, ui.expand.value, 0.001f)
    }

    @Test fun pullUpRaisesTheQueueAndDownLowersIt() {
        openPlayer()
        val h = rule.onRoot().fetchSemanticsNode().size.height.toFloat()
        val w = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
        rule.onRoot().performTouchInput { swipe(Offset(w / 2, h * 0.6f), Offset(w / 2, h * 0.2f), 300) }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertTrue(rule.onAllNodesWithContentDescriptionSafe("Drag to move").isNotEmpty())
        // Down on the header lowers it again; the player stays open.
        rule.onRoot().performTouchInput { swipe(Offset(w * 0.6f, h * 0.12f), Offset(w * 0.6f, h * 0.55f), 300) }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        // Down in the big view still closes the player.
        rule.onRoot().performTouchInput { swipe(Offset(w / 2, h * 0.3f), Offset(w / 2, h * 0.9f), 250) }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        assertEquals(0f, ui.expand.value, 0.001f)
    }

    @Test fun draggingARowByItsGripTwoPlacesDownMovesItOnce() {
        openPlayer()
        rule.openPanel("Queue")
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        val rows = rule.onAllNodesWithContentDescriptionSafe("Drag to move")
        val first = rows[0].fetchSemanticsNode().boundsInRoot
        val rowH = 60 * 2.625f
        // The grip: 24 dp in from the right edge (the merged row node spans the whole row).
        val x = rule.onRoot().fetchSemanticsNode().size.width - 36 * 2.625f
        // The hold that lifts a row needs real time between events, which this harness does not give a held finger
        // (its moves after a clock jump never arrive); the hold itself is checked on the emulator. The grip lifts at once.
        rule.onRoot().performTouchInput { swipe(Offset(x, first.center.y), Offset(x, first.center.y + rowH * 2f), 600) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val moves = deck.calls.filter { it.startsWith("move:") }
        assertEquals(deck.calls.toString(), listOf("move:satellites:1"), moves)
        assertFalse(deck.calls.toString(), deck.calls.any { it.startsWith("jump:") })
    }

    @Test fun aFastDragIntoTheHeaderStillMeansPlayThisOneNext() {
        deck.upNext = deck.upNext.map { it.copy(queued = false) }
        openPlayer()
        rule.openPanel("Queue")
        settle()
        val rows = rule.onAllNodesWithContentDescriptionSafe("Drag to move")
        val from = rows[3].fetchSemanticsNode().boundsInRoot.center.y
        val top = rows[0].fetchSemanticsNode().boundsInRoot.top - 20 * dp
        val x = size().width - 28 * dp
        rule.onRoot().performTouchInput {
            down(Offset(x, from))
            moveBy(Offset(0f, top - from), 16)
            up()
        }
        settle()
        assertEquals(listOf("move:open-water:-3"), deck.calls.filter { it.startsWith("move:") })
    }

    @Test fun liftingAtTheBottomAndMovingInwardDoesNotScrollTheListAway() {
        deck.upNext = List(25) { QueueEntry(deck.upNext[it % 5].id, it + 1, false) }
        openPlayer()
        rule.openPanel("Queue")
        settle()
        rule.mainClock.autoAdvance = false
        fun rows() = rule.onAllNodesWithContentDescriptionSafe("Drag to move").map { it.fetchSemanticsNode() }
        val visible = rows()
        val first = visible.first()
        val firstTop = first.boundsInRoot.top
        val grip = visible.last { it.boundsInRoot.height >= 35 * dp }
        val from = Offset(size().width - 28 * dp, grip.boundsInRoot.center.y)
        rule.onRoot().performTouchInput { down(from) }
        rule.onRoot().performTouchInput { moveBy(Offset(0f, -12 * dp), 16) }
        rule.mainClock.advanceTimeBy(600)
        val after = rows().first()
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(first.id, after.id)
        assertEquals(firstTop, after.boundsInRoot.top, 1f)
        assertTrue(deck.calls.toString(), deck.calls.isEmpty())
    }

    /* ------------------------------------------- one gesture, one owner */

    private val dp get() = rule.density.density
    private fun size() = rule.onRoot().fetchSemanticsNode().size
    /** A point on the big cover. */
    private fun onCover() = Offset(size().width * 0.5f, size().height * 0.3f)

    /** Moves the finger by (dx, dy) dp in small steps, a frame apart, as a hand does. */
    private fun androidx.compose.ui.test.TouchInjectionScope.walk(dx: Float, dy: Float, steps: Int = 12, pointer: Int = 0) {
        repeat(steps) { moveBy(pointer, Offset(dx * dp / steps, dy * dp / steps), 16) }
    }

    private fun settle() { rule.mainClock.advanceTimeBy(2500); rule.waitForIdle() }

    /** At rest: the player all the way open or closed, never in between. */
    private fun assertAtRest() {
        val e = ui.expand.value
        assertTrue("expand $e", e == 0f || e == 1f)
    }

    /** Still alive: a plain swipe down closes the player. */
    private fun assertStillAnswers() {
        if (ui.expand.value < 1f) { openPlayer() }
        val s = size()
        rule.onRoot().performTouchInput { swipe(Offset(s.width / 2f, s.height * 0.3f), Offset(s.width / 2f, s.height * 0.9f), 250) }
        settle()
        assertEquals(0f, ui.expand.value, 0.001f)
    }

    @Test fun sidewaysThenDownThenUpStaysWithTheCover() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(-60f, 0f); walk(0f, 260f); walk(0f, -380f); up() }
        settle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertFalse(deck.calls.toString(), "next" in deck.calls)
        assertStillAnswers()
    }

    @Test fun downThenSidewaysStaysWithThePlayer() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(0f, 90f); walk(-220f, 0f); up() }
        settle()
        assertAtRest()
        assertFalse(deck.calls.toString(), "next" in deck.calls)
        assertStillAnswers()
    }

    @Test fun downThenBackUpLeavesItOpen() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(0f, 300f); walk(0f, -420f); up() }
        settle()
        assertEquals(1f, ui.expand.value, 0.001f)
        // Sideways still skips afterwards.
        val s = size()
        rule.onRoot().performTouchInput { swipe(Offset(s.width * 0.9f, s.height * 0.3f), Offset(s.width * 0.05f, s.height * 0.3f), 250) }
        settle()
        assertTrue(deck.calls.toString(), "next" in deck.calls)
    }

    @Test fun upThenSidewaysStaysWithTheQueue() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(0f, -60f); walk(200f, 0f); walk(0f, 40f); up() }
        settle()
        assertAtRest()
        assertFalse(deck.calls.toString(), "previousSong" in deck.calls)
    }

    @Test fun aCancelledSidewaysPullSettlesBack() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(-200f, 0f); cancel() }
        settle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertFalse(deck.calls.toString(), "next" in deck.calls)
        assertStillAnswers()
    }

    @Test fun aCancelledPullDownSettles() {
        openPlayer()
        rule.onRoot().performTouchInput { down(onCover()); walk(0f, 200f); cancel() }
        settle()
        assertAtRest()
        assertStillAnswers()
    }

    @Test fun aSecondFingerChangesNothing() {
        openPlayer()
        val s = size()
        rule.onRoot().performTouchInput {
            down(0, onCover()); walk(-80f, 0f)
            down(1, Offset(s.width * 0.2f, s.height * 0.5f)); walk(0f, 200f, pointer = 1); walk(-40f, 0f); up(1)
            walk(60f, 0f); up(0)
        }
        settle()
        assertAtRest()
        assertStillAnswers()
    }

    /* ------------------------------------------------- frame by frame */

    private fun rect(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    /**
     * A slide to the next song, frame by frame, in the carousel: the top cover moves only one way
     * and exactly with the finger, the next cover peeks in beside it a constant gap away and only
     * grows (never past full size), the release keeps the finger's speed, and the next cover comes
     * to rest exactly in the top cover's place, where it stays: the same picture all the way.
     */
    private fun skipFrames(prefix: String, from: Offset, a: String, b: String, steps: Int, stepDp: Float) {
        rule.mainClock.autoAdvance = false
        val start = rect("$prefix$a")!!
        val frames = mutableListOf<Pair<androidx.compose.ui.geometry.Rect?, androidx.compose.ui.geometry.Rect?>>()
        fun frame() { rule.mainClock.advanceTimeByFrame(); frames += rect("$prefix$a") to rect("$prefix$b") }
        rule.onRoot().performTouchInput { down(from) }
        frame()
        repeat(steps) { rule.onRoot().performTouchInput { moveBy(Offset(-stepDp * dp, 0f), 16) }; frame() }
        val released = frames.size
        rule.onRoot().performTouchInput { up() }
        repeat(70) { frame() }
        rule.mainClock.autoAdvance = true
        println("frames $prefix: i, a.left, a.width, b.left, b.width (start ${start.left}, ${start.width})")
        frames.forEachIndexed { i, (ra, rb) -> println("$i ${if (i == released) "release" else ""} ${ra?.left} ${ra?.width} ${rb?.left} ${rb?.width}") }
        var gap0 = -1f
        // (Frame 1 crosses the touch slop; from frame 2 on the finger has it.) The lift, coming in and given back
        // as the cover leaves, is the only thing that may change the gap.
        val lift = DeckMath.LIFT * start.width / 2f + 1.5f
        for (i in 3 until released) {
            val (ra, rb) = frames[i]; val (pa, pb) = frames[i - 1]
            // One to one: each step of the finger moves the top cover's centre exactly as far.
            assertEquals("frame $i: not one to one", -stepDp * dp, ra!!.center.x - pa!!.center.x, 1.5f)
            if (pb != null && rb != null) {
                assertTrue("frame $i: the next cover shrank", rb.width >= pb.width - 0.5f)
                assertTrue("frame $i: the next cover went back", rb.center.x <= pb.center.x + 0.5f)
                assertEquals("frame $i: the next cover moved up or down", start.center.y, rb.center.y, 1f)
                // The gap between them stays the same: they move as one strip.
                val gap = rb.left - ra.right
                if (gap0 < 0f) gap0 = gap else assertEquals("frame $i: the gap changed", gap0, gap, lift)
            }
            assertTrue("frame $i: past full size", rb == null || rb.width <= start.width + 0.5f)
        }
        assertTrue("the next cover never peeked in", gap0 > 0f)
        // The release keeps the finger's speed: no stop, no kick.
        val dragStep = frames[released - 1].second!!.center.x - frames[released - 2].second!!.center.x
        val flyStep = frames[released + 1].second!!.center.x - frames[released].second!!.center.x
        assertTrue("$dragStep -> $flyStep", flyStep < 0f && flyStep >= dragStep * 4f && flyStep <= dragStep * 0.25f)
        // The next cover only ever comes toward the middle, and rests there exactly.
        for (i in released + 1 until frames.size) {
            val rb = frames[i].second!!; val pb = frames[i - 1].second!!
            assertTrue("frame $i: it went back", rb.center.x <= pb.center.x + 0.5f || kotlin.math.abs(rb.center.x - start.center.x) < 1f)
            assertTrue("frame $i: past full size", rb.width <= start.width + 0.5f)
        }
        val last = frames.last().second!!
        assertEquals(start.left, last.left, 1f)
        assertEquals(start.width, last.width, 1f)
        // The cover that left is no longer in the middle.
        frames.last().first?.let { assertTrue("$it", it.right <= start.left + 1f) }
        assertEquals(b, deck.currentId)
    }

    @Test fun aSlideToTheNextSongNeverJumps() {
        openPlayer()
        skipFrames("big:", onCover(), "night-drive", "satellites", steps = 14, stepDp = 12f)
    }

    @Test fun theSameSongNextStillSlidesAndLandsInPlace() {
        // The queue has this very song next (played twice): the cover behind is a twin of the top one.
        deck.upNext = listOf("night-drive", "satellites").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        rule.waitForIdle()
        openPlayer()
        rule.mainClock.autoAdvance = false
        val start = rect("big:night-drive")!!
        val frames = mutableListOf<Pair<androidx.compose.ui.geometry.Rect?, androidx.compose.ui.geometry.Rect?>>()
        fun frame() { rule.mainClock.advanceTimeByFrame(); frames += rect("big:night-drive") to rect("big:night-drive@After") }
        rule.onRoot().performTouchInput { down(onCover()) }
        frame()
        repeat(14) { rule.onRoot().performTouchInput { moveBy(Offset(-12f * dp, 0f), 16) }; frame() }
        rule.onRoot().performTouchInput { up() }
        repeat(70) { frame() }
        rule.mainClock.autoAdvance = true
        assertTrue(deck.calls.toString(), "next" in deck.calls)
        val hand = (1 until frames.size).first { i -> frames[i].first!!.right > frames[i - 1].first!!.right + 1f }
        // The twin arrived at full size in the cover's place, then the top cover is back there: the same picture, no jump.
        assertEquals(start.left, frames[hand - 1].second!!.left, 1f)
        assertEquals(start.width, frames[hand - 1].second!!.width, 1f)
        assertEquals(start.left, frames[hand].first!!.left, 1f)
        assertEquals(start.width, frames[hand].first!!.width, 1f)
        for (i in hand until frames.size) assertEquals("frame $i", start.left, frames[i].first!!.left, 1f)
    }

    /**
     * The pill slides as it did: the whole content, cover and words as one, follows the finger,
     * and the next song's content comes in right beside it. Let go short of the mark, it goes
     * back; past it, the next song lands in the middle with nothing old shown again.
     */
    @Test fun thePillSlidesCoverAndWordsTogether() {
        val pill = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot
        val from = Offset(pill.left + 140 * dp, pill.center.y)
        rule.mainClock.autoAdvance = false
        val cover0 = rect("miniCover:night-drive")!!
        val words0 = rect("miniWords:night-drive")!!
        rule.onRoot().performTouchInput { down(from) }
        rule.mainClock.advanceTimeByFrame()
        var last = 0f
        var steps = 0
        repeat(16) {
            move(-3f)
            val c = rect("miniCover:night-drive")!!; val w = rect("miniWords:night-drive")!!
            val dc = cover0.right - c.right; val dw = words0.right - w.right
            // Cover and words move as one...
            assertEquals("cover $dc, words $dw", dc, dw, 1f)
            // ...with the finger once the slide is its own: each 3 dp step moves it about 3 dp (a little less as it gets heavier).
            if (last > 0f) { val step = dc - last; steps++; assertTrue("step $step", step >= 0.75f * 3 * dp && step <= 3 * dp + 0.5f) }
            last = dc
            // The next song's content right beside it.
            if (dc > 1f) assertEquals(rect("mini:night-drive")!!.right, rect("mini:satellites")!!.left, 1f)
        }
        assertTrue("it never moved", steps >= 8)
        // Short of the mark: back where it was.
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1500)
        assertEquals(cover0.right, rect("miniCover:night-drive")!!.right, 0.5f)
        assertEquals(words0.right, rect("miniWords:night-drive")!!.right, 0.5f)
        assertEquals("night-drive", deck.currentId)
        // Past the mark: the next song lands in the middle, frame by frame, never the old one back.
        val before = ticks().size
        rule.onRoot().performTouchInput { down(from) }
        rule.mainClock.advanceTimeByFrame()
        while (ticks().size == before) move(-3f)
        rule.onRoot().performTouchInput { up() }
        var prev = Float.MAX_VALUE
        var landed = false
        repeat(60) {
            rule.mainClock.advanceTimeByFrame()
            // Read by its left edge: the lane cuts its right one off while it comes in.
            val n = rect("miniWords:satellites")!!
            // Still wholly behind the lane's edge (it is shorter beside the star): nothing to read yet.
            if (n.isEmpty) return@repeat
            assertTrue("went back: ${n.left} after $prev", n.left <= prev + 0.5f)
            prev = n.left
            if (kotlin.math.abs(n.left - words0.left) < 0.5f) landed = true
            if (landed) {
                assertEquals(words0.left, n.left, 0.5f)
                val old = rect("miniWords:night-drive")
                assertTrue("the old song came back: $old", old == null || old.right <= words0.left + 1f)
            }
        }
        rule.mainClock.autoAdvance = true
        assertTrue(landed)
        assertEquals("satellites", deck.currentId)
        assertEquals(0f, ui.expand.value, 0f)
    }

    /* --------------------------------------------- the mark, felt and seen */

    private fun ticks() = org.robolectric.shadows.ShadowLog.getLogsForTag("StillHaptic").map { it.msg }.filter { it.endsWith(" deck") }
    private fun move(dx: Float, ms: Long = 16) { rule.onRoot().performTouchInput { moveBy(Offset(dx * dp, 0f), ms) }; rule.mainClock.advanceTimeByFrame() }

    /**
     * Crawls toward the next song until the carousel arms, then checks what a finger feels and
     * sees: one tick, the covers' sizes still only a matter of where they are (arming lifts the
     * incoming cover's scrim, it never jumps); a finger resting on the mark changes nothing; back
     * under it one lighter tick. Returns with the finger still down and the carousel disarmed.
     */
    private fun crossTheMarkAndBack(prefix: String, from: Offset, a: String, b: String) {
        rule.mainClock.autoAdvance = false
        val top0 = rect("$prefix$a")!!.height
        val before = ticks().size
        rule.onRoot().performTouchInput { down(from) }
        rule.mainClock.advanceTimeByFrame()
        var went = 0f
        while (ticks().size == before) { move(-2f); went += 2f; assertTrue("never armed", went < 400f) }
        val nearJustThen = rect("$prefix$b")!!.height
        assertEquals(listOf("Arm deck"), ticks().drop(before))
        rule.mainClock.advanceTimeBy(400)
        // Armed: the incoming cover is the size its place gives it, between its waiting size and the top cover's.
        val near = rect("$prefix$b")!!.height
        assertEquals(nearJustThen, near, 1.5f)
        assertTrue("$near vs $top0", near > top0 * DeckMath.SIDE_SCALE && near < top0)
        // The top cover leaves smaller, never past its lifted size.
        assertTrue(rect("$prefix$a")!!.height < top0 * (1f + DeckMath.LIFT) + 1f)
        // A finger resting on the mark (a few dp either way) neither ticks nor flickers.
        repeat(4) { move(3f); move(-3f) }
        assertEquals(1, ticks().size - before)
        assertEquals(near, rect("$prefix$b")!!.height, 1.5f)
        // Back under the mark: one lighter tick, after the row swipe's edge.
        var back = 0f
        while (ticks().size == before + 1) { move(2f); back += 2f; assertTrue("never disarmed", back < 60f) }
        assertTrue("disarmed after $back dp", back >= app.still.music.ui.RowSwipe.HYSTERESIS_DP)
        assertEquals(listOf("Arm deck", "Disarm deck"), ticks().drop(before))
        rule.mainClock.advanceTimeBy(400)
        rect("$prefix$b")?.let { assertTrue("${it.height}", it.height < near) }
    }

    @Test fun theMarkIsFeltAndSeenAndUnarmedItFallsBack() {
        openPlayer()
        crossTheMarkAndBack("big:", onCover(), "night-drive", "satellites")
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2500)
        rule.mainClock.autoAdvance = true
        assertEquals("night-drive", deck.currentId)
        assertFalse(deck.calls.toString(), "next" in deck.calls)
    }

    @Test fun armedItSkipsEvenThrownBack() {
        openPlayer()
        rule.mainClock.autoAdvance = false
        val before = ticks().size
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        while (ticks().size == before) move(-2f)
        // A fast flick back that stays inside the edge: still armed, so it skips.
        rule.onRoot().performTouchInput { moveBy(Offset(3f * dp, 0f), 4); moveBy(Offset(3f * dp, 0f), 4) }
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2500)
        rule.mainClock.autoAdvance = true
        assertEquals(listOf("Arm deck"), ticks().drop(before))
        assertEquals("satellites", deck.currentId)
    }

    @Test fun aClearFlickArmsAsItLetsGo() {
        openPlayer()
        rule.mainClock.autoAdvance = false
        val before = ticks().size
        rule.onRoot().performTouchInput { down(onCover()); repeat(4) { moveBy(Offset(-18f * dp, 0f), 8) } }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(0, ticks().size - before)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2500)
        rule.mainClock.autoAdvance = true
        // One tick for the skip, as if it had crossed the mark.
        assertEquals(listOf("Arm deck"), ticks().drop(before))
        assertEquals("satellites", deck.currentId)
    }

    @Test fun thePillHasTheSameMark() {
        val pill = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot
        val from = Offset(pill.left + 140 * dp, pill.center.y)
        // One tick at the mark, none for a finger resting on it, a lighter one back under it after the edge.
        rule.mainClock.autoAdvance = false
        val t0 = ticks().size
        rule.onRoot().performTouchInput { down(from) }
        rule.mainClock.advanceTimeByFrame()
        while (ticks().size == t0) move(-2f)
        repeat(4) { move(3f); move(-3f) }
        assertEquals(listOf("Arm deck"), ticks().drop(t0))
        var back = 0f
        while (ticks().size == t0 + 1) { move(2f); back += 2f; assertTrue("never disarmed", back < 60f) }
        assertTrue("disarmed after $back dp", back >= app.still.music.ui.RowSwipe.HYSTERESIS_DP)
        assertEquals(listOf("Arm deck", "Disarm deck"), ticks().drop(t0))
        // Unarmed, it falls back.
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2500)
        assertEquals("night-drive", deck.currentId)
        // And armed, it skips.
        val before = ticks().size
        rule.onRoot().performTouchInput { down(from) }
        rule.mainClock.advanceTimeByFrame()
        while (ticks().size == before) move(-2f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2500)
        rule.mainClock.autoAdvance = true
        assertEquals("satellites", deck.currentId)
        assertEquals(0f, ui.expand.value, 0f)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionSafe(s: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(s)).let { all -> List(all.fetchSemanticsNodes().size) { all[it] } }
}
