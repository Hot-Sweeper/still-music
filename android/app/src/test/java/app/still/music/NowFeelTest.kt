package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.DeckMath
import app.still.music.ui.MarqueeMath
import app.still.music.ui.PressFeel
import app.still.music.ui.RollCurve
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Now Playing's feel (December 2026): the cover carousel's rubber band and spring back, the transport row
 * that swipes like the cover while its taps stay taps, the play button's press in the hand, and the marquee's
 * eased glide.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowFeelTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        Sound.useHaptics(true)
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.previousId = "low-tide"
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
    }

    private val dp get() = rule.density.density
    private fun size() = rule.onRoot().fetchSemanticsNode().size
    private fun onCover() = Offset(size().width * 0.5f, size().height * 0.3f)
    private fun rect(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    /** The play glyph, inside the button's merged node. */
    private fun glyph() = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("playGlyph"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    private fun haptics() = org.robolectric.shadows.ShadowLog.getLogsForTag("StillHaptic").map { it.msg.substringBefore(" performed") }
    private fun move(dx: Float) { rule.onRoot().performTouchInput { moveBy(Offset(dx * dp, 0f), 16) }; rule.mainClock.advanceTimeByFrame() }

    /* ------------------------------------------------------------ the cover */

    @Test fun aShortCoverSwipeSpringsBackCleanly() {
        rule.mainClock.autoAdvance = false
        val start = rect("big:night-drive")!!
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        repeat(8) { move(-6f) }
        val held = rect("big:night-drive")!!
        assertTrue("it never moved: ${held.left} vs ${start.left}", held.left < start.left - 20 * dp)
        rule.onRoot().performTouchInput { up() }
        // Back to rest, never past it the other way (critically damped), and exactly in place.
        var min = Float.MAX_VALUE
        repeat(90) { rule.mainClock.advanceTimeByFrame(); val r = rect("big:night-drive")!!; min = minOf(min, start.left - r.left); assertTrue("overshot: ${r.left}", r.left <= start.left + 0.5f) }
        rule.mainClock.autoAdvance = true
        assertEquals(start.left, rect("big:night-drive")!!.left, 0.5f)
        assertFalse(deck.calls.toString(), "next" in deck.calls)
    }

    @Test fun withNoSongBeforeTheCoverRubberBandsAndComesBack() {
        deck.previousId = null
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val start = rect("big:night-drive")!!
        val step = DeckMath.step(start.width, DeckMath.GAP_DP * dp)
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        var last = 0f
        val went = mutableListOf<Float>()
        repeat(30) { move(10f); val d = rect("big:night-drive")!!.left - start.left; went += d; assertTrue("went back", d >= last - 0.5f); last = d }
        // It gives, a little less for every step the finger takes, never past the band's wall (a share of a step).
        assertTrue("it never gave: $last", last > 8 * dp)
        assertTrue("past the wall: $last vs ${DeckMath.WALL * step}", last <= DeckMath.WALL * step + 1f)
        assertTrue("not a rubber band: ${went[1] - went[0]} then ${went[29] - went[28]}", went[29] - went[28] < (went[1] - went[0]) * 0.6f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2000)
        rule.mainClock.autoAdvance = true
        assertEquals(start.left, rect("big:night-drive")!!.left, 0.5f)
        assertFalse(deck.calls.toString(), "previousSong" in deck.calls)
        assertEquals("night-drive", deck.currentId)
    }

    @Test fun pastTheThresholdItTicksAndSkipsAtOnce() {
        rule.mainClock.autoAdvance = false
        val before = haptics().size
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        while (haptics().drop(before).none { it == "Arm deck" }) move(-4f)
        rule.onRoot().performTouchInput { up() }
        // The music changes at once, before the carousel has landed.
        rule.mainClock.advanceTimeByFrame()
        assertTrue(deck.calls.toString(), "next" in deck.calls)
        rule.mainClock.advanceTimeBy(2000)
        rule.mainClock.autoAdvance = true
        assertEquals("satellites", deck.currentId)
    }

    /* ------------------------------------------------------- the transport */

    @Test fun aSwipeOnTheTransportRowSkipsAndTheCoverFollows() {
        val row = rect("transport")!!
        val start = rect("big:night-drive")!!
        rule.mainClock.autoAdvance = false
        // From the play button itself, leftward: the carousel moves with the finger.
        rule.onRoot().performTouchInput { down(row.center) }
        rule.mainClock.advanceTimeByFrame()
        repeat(6) { move(-8f) }
        val moved = rect("big:night-drive")!!.left - start.left
        assertTrue("the cover did not follow: $moved", moved < -20 * dp)
        repeat(14) { move(-8f) }
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(2000)
        rule.mainClock.autoAdvance = true
        assertTrue(deck.calls.toString(), "next" in deck.calls)
        // A swipe that starts on play is no tap.
        assertFalse(deck.calls.toString(), "toggle" in deck.calls)
        // And rightward from next: back to the song before.
        val n = rect("nextButton")!!
        rule.onRoot().performTouchInput { swipe(n.center, Offset(n.center.x + 260 * dp, n.center.y), 250) }
        rule.mainClock.advanceTimeBy(2000)
        assertTrue(deck.calls.toString(), "previousSong" in deck.calls)
        assertFalse(deck.calls.toString(), "toggle" in deck.calls)
    }

    @Test fun aTapOnPlayStillTogglesAndUpOrDownIsThePlayers() {
        rule.onNodeWithTag("playButton").performClick()
        rule.waitForIdle()
        assertEquals(listOf("toggle"), deck.calls.filter { it == "toggle" || it == "next" || it == "previousSong" })
        // A tiny wobble under the touch slop is still a tap.
        val p = rect("playButton")!!
        rule.onRoot().performTouchInput { down(p.center); moveBy(Offset(2f, 1f)); up() }
        rule.waitForIdle()
        assertEquals(2, deck.calls.count { it == "toggle" })
        assertFalse("next" in deck.calls)
        // Previous and next taps are taps too.
        rule.onNodeWithTag("nextButton").performClick()
        rule.waitForIdle()
        assertEquals(1, deck.calls.count { it == "next" })
    }

    /* --------------------------------------------------------- the press */

    @Test fun pressingPlayTicksOnDownAndConfirmsOnRelease() {
        val p = rect("playButton")!!
        val glyph0 = glyph()!!.width
        val before = haptics().size
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(p.center) }
        rule.mainClock.advanceTimeBy(200)
        // Down: a crisp tick at once, nothing confirmed yet, and the disc squashed.
        assertEquals(listOf("Tick"), haptics().drop(before))
        // (Read on its glyph: the disc's own bounds are its place, the squash is drawn.)
        val g = glyph0
        assertEquals(g * PressFeel.SQUASH, glyph()!!.width, 1f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(listOf("Tick", "Confirm"), haptics().drop(before))
        // Back with a slight overshoot past full size, then exactly at rest.
        var widest = 0f
        repeat(40) { rule.mainClock.advanceTimeByFrame(); widest = maxOf(widest, glyph()!!.width) }
        rule.mainClock.autoAdvance = true
        assertTrue("no overshoot: $widest vs $glyph0", widest > glyph0 + 0.1f && widest < glyph0 * 1.03f)
        assertEquals(glyph0, glyph()!!.width, 0.3f)
        assertTrue(deck.calls.toString(), "toggle" in deck.calls)
    }

    @Test fun skipButtonsPressAndNudgeTheirWay() {
        val n = rect("nextButton")!!
        val before = haptics().size
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(n.center) }
        rule.mainClock.advanceTimeBy(150)
        assertEquals(listOf("Tick"), haptics().drop(before))
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(300)
        rule.mainClock.autoAdvance = true
        // The press spoke as the finger landed; lifting adds nothing (still-ecosystem DESIGN.md: a tap on press).
        assertEquals(listOf("Tick"), haptics().drop(before))
        assertEquals(2.5f, PressFeel.NUDGE_DP, 0f)
        assertTrue(PressFeel.SQUASH_SMALL < 1f && PressFeel.SQUASH_SMALL > 0.8f)
    }

    /* ------------------------------------------------------- the marquee */

    @Test fun theMarqueeEasesIntoAndOutOfItsEvenSpeed() {
        // The desktop's numbers: about one letter height a second, 28 to 64 dp/s (Now Playing's 22 sp title: the floor).
        assertEquals(28f, MarqueeMath.speedDp(22f), 0f)
        val speed = MarqueeMath.speedDp(40f)
        assertEquals(44f, speed, 1e-3f)
        assertEquals(28f, MarqueeMath.speedDp(12f), 0f)
        assertEquals(64f, MarqueeMath.speedDp(80f), 0f)
        for (distance in floatArrayOf(10f, 40f, 335f, 2000f)) {
            val c = RollCurve.of(distance, speed)
            val run = distance / speed
            val ramp = minOf(0.9f, 0.8f * run)
            // Exact: it lasts the run plus one ramp, and goes exactly the distance.
            assertEquals(run + ramp, c.total, 1e-4f)
            assertEquals(run + ramp, MarqueeMath.glideS(distance, speed), 1e-4f)
            assertEquals(0f, c.transform(0f), 0f)
            assertEquals(1f, c.transform(1f), 1e-6f)
            assertEquals(run, c.x(c.total), 1e-5f)
            // It starts and ends at rest, at the even speed in the middle.
            assertEquals(0f, c.v(0f), 0f)
            assertEquals(0f, c.v(c.total), 0f)
            assertEquals(0f, c.v(1e-4f), 1e-3f)
            assertEquals(0f, c.v(c.total - 1e-4f), 1e-3f)
            if (run > 2 * ramp) assertEquals(1f, c.v(c.total / 2f), 0f)
            // The speed is continuous (no jump anywhere, the ramps' ends included) and the place agrees with it.
            val n = (c.total / 1e-3f).toInt().coerceAtLeast(400)
            val dt = c.total / n
            var lastV = c.v(0f)
            var lastX = c.x(0f)
            for (i in 1..n) {
                val t = i * dt
                val v = c.v(t)
                assertTrue("speed jumps at $t: $lastV -> $v", abs(v - lastV) < 0.02f)
                val dx = c.x(t) - lastX
                assertTrue("place does not follow the speed at $t: ${dx / dt} vs $v", abs(dx / dt - (v + lastV) / 2f) < 0.01f)
                assertTrue("goes back at $t", dx >= -1e-6f)
                lastV = v; lastX = c.x(t)
            }
            // The ramp's place, as the desktop gives it.
            val t = ramp * 0.5f
            assertEquals((t - ramp / Math.PI.toFloat() * kotlin.math.sin(Math.PI.toFloat() * t / ramp)) / 2f, c.x(t), 1e-5f)
        }
    }
}

/** Less motion (the system's animator scale at 0): the play button does not squash, the hand still feels it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowFeelReducedTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        android.provider.Settings.Global.putFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val lib = Fixtures.load()
        Toasts.dismiss()
        Sound.useHaptics(true)
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
    }

    @org.junit.After fun tearDown() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        android.provider.Settings.Global.putFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun rect(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    /** The play glyph, inside the button's merged node. */
    private fun glyph() = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("playGlyph"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    private fun haptics() = org.robolectric.shadows.ShadowLog.getLogsForTag("StillHaptic").map { it.msg.substringBefore(" performed") }

    @Test fun reducedMotionSkipsWithoutMovingTheCovers() {
        val start = rect("big:night-drive")!!
        val before = haptics().size
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start.center) }
        repeat(12) {
            rule.onRoot().performTouchInput { moveBy(Offset(-start.width / 28f, 0f), 16) }
            rule.mainClock.advanceTimeByFrame()
            assertEquals(start, rect("big:night-drive"))
        }
        rule.onRoot().performTouchInput { up() }
        repeat(30) {
            rule.mainClock.advanceTimeByFrame()
            assertEquals(start, rect("big:satellites"))
        }
        rule.mainClock.autoAdvance = true
        assertEquals("satellites", deck.currentId)
        assertEquals(1, haptics().drop(before).count { it == "Arm deck" })
    }

    @Test fun reducedMotionKeepsTheHapticsButNotTheSquash() {
        val p = rect("playButton")!!
        val glyph0 = glyph()!!.width
        val before = haptics().size
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(p.center) }
        rule.mainClock.advanceTimeBy(200)
        assertEquals(glyph0, glyph()!!.width, 0.3f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        rule.mainClock.autoAdvance = true
        assertEquals(listOf("Tick", "Confirm"), haptics().drop(before))
        assertTrue(deck.calls.toString(), "toggle" in deck.calls)
    }
}
