package app.still.music

import app.still.music.ui.RowSwipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules of a song row's sideways swipe (ui/RowSwipe.kt), at density 1 so pixels are dp. */
class RowSwipeTest {
    private val m = RowSwipe.Metrics(1f)
    private val slop = 8f

    @Test fun aClearlySidewaysStartIsTheRowsUnlessItIsAQuickOneThePagesCouldTake() {
        val slow = 150f
        // Not gone the slop yet: nobody decides.
        assertEquals(RowSwipe.Claim.Wait, RowSwipe.claim(5f, 1f, slow, slop, m))
        // Clearly sideways (2 to 1 or flatter) and slow: the row's, either way.
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(9f, 1f, slow, slop, m))
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(-9f, 4.5f, slow, slop, m))
        // Steeper than 2 to 1 (a scroll with drift, a diagonal): never the row, decided once, whatever the pages.
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(9f, 5f, slow, slop, m))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(7f, 7f, slow, slop, m))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(2f, 9f, slow, slop, m))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(9f, 5f, slow, slop, m, contested = false))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(2f, 9f, 3000f, slop, m, contested = false))
        // Sideways but quick where a page lies that way (a page swipe): the pages'.
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(9f, 0f, RowSwipe.PAGE_DPS - 1f, slop, m))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(9f, 0f, RowSwipe.PAGE_DPS, slop, m))
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(-12f, 0f, 1500f, slop, m))
        // No page that way: the row's, however quick.
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(12f, 0f, 1500f, slop, m, contested = false))
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(-12f, 3f, 4000f, slop, m, contested = false))
        // A side the row does not have is never its own, page or no page.
        val delete = RowSwipe.Look.delete(androidx.compose.ui.graphics.Color.Red)
        assertEquals(RowSwipe.Claim.Pass, RowSwipe.claim(12f, 0f, slow, slop, m, delete, contested = false))
        assertEquals(RowSwipe.Claim.Take, RowSwipe.claim(-12f, 0f, 3000f, slop, m, delete, contested = false))
    }

    @Test fun onTrialAFingerThatTurnsQuickIsAPageSwipe() {
        // Faster than PAGE_DPS over the last TREND_MS: the pages', whenever it happens before the trigger.
        assertTrue(RowSwipe.toPages(RowSwipe.PAGE_DPS, 200f, 10, m))
        assertTrue(RowSwipe.toPages(1500f, 300f, 200, m))
        assertTrue(!RowSwipe.toPages(RowSwipe.PAGE_DPS - 1f, 300f, 40, m))
        // A slow start (a pull) is judged on its speed alone, however it speeds up.
        assertTrue(!RowSwipe.toPages(1000f, RowSwipe.PULL_DPS, 32, m))
        // A start that could be either: still speeding up hard in its first HOLD_MS is a flick on its way.
        // 700 at the slop, 1000 after 24 ms: 12.5 dp/s every ms, 1200 by AHEAD_MS on.
        assertTrue(RowSwipe.toPages(1000f, 700f, 24, m))
        // The same speed holding steady (a brisk pull at its pace): the row's.
        assertTrue(!RowSwipe.toPages(1000f, 950f, 24, m))
        // Too soon to read an acceleration, or past the hold: speed alone.
        assertTrue(!RowSwipe.toPages(1000f, 700f, RowSwipe.AHEAD_MS - 1, m))
        assertTrue(!RowSwipe.toPages(1000f, 700f, RowSwipe.HOLD_MS + 1, m))
    }

    @Test fun theTrailTellsAPullFromAThrow() {
        val t = RowSwipe.Trail()
        // Lands, then eases off: 2 dp every 16 ms (125 dp/s).
        t.reset(1000, 0f, 0f)
        for (i in 1..4) t.add(1000L + 16 * i, 2f * i, 0f)
        assertEquals(125f, t.speed(1064, RowSwipe.START_MS), 1f)
        // Speed since landing when that is shorter than the window: 12 dp in 16 ms.
        val f = RowSwipe.Trail()
        f.reset(0, 0f, 0f); f.add(16, 12f, 0f)
        assertEquals(750f, f.speed(16, RowSwipe.START_MS), 1f)
        // Sideways way over the last 100 ms, read between samples; held still, nothing.
        val h = RowSwipe.Trail()
        h.reset(0, 0f, 0f); h.add(100, 100f, 0f); h.add(200, 130f, 0f)
        assertEquals(30f, h.movedX(200, 100), 0.01f)
        assertEquals(65f, h.movedX(150, 100), 0.01f)
        assertEquals(0f, h.movedX(400, 100), 0f)
        // Before the first sample it counts from where the finger landed.
        assertEquals(130f, h.movedX(200, 500), 0f)
        // Sideways speed only: a drift down does not make a swipe quicker.
        val d = RowSwipe.Trail()
        d.reset(0, 0f, 0f); d.add(16, 8f, 20f); d.add(32, 16f, 40f)
        assertEquals(500f, d.speedX(32, RowSwipe.TREND_MS), 0.5f)
        assertEquals(500f, d.speedX(32, 16), 0.5f)
    }

    @Test fun oneToOneThenHeavierThenARubberBand() {
        assertEquals(40f, RowSwipe.resist(40f, m), 0.001f)
        assertEquals(-56f, RowSwipe.resist(-56f, m), 0.001f)
        // The finger pulls REACH_DP to open the gap to the trigger: it takes more than the gap shows.
        assertEquals(m.trigger, RowSwipe.resist(m.reach, m), 0.01f)
        assertEquals(-m.trigger, RowSwipe.resist(-m.reach, m), 0.01f)
        assertTrue(RowSwipe.resist(100f, m) < 100f)
        val a = RowSwipe.resist(150f, m)
        val b = RowSwipe.resist(400f, m)
        val c = RowSwipe.resist(4000f, m)
        assertTrue(a > m.trigger && a < 150f)
        assertTrue(b > a && b - a < 400f - 150f)
        assertTrue(c < m.trigger + m.stretch)
        assertEquals(-a, RowSwipe.resist(-150f, m), 0.001f)
        // Heavier and heavier, without a step anywhere: the slope only falls.
        var last = 2f
        for (raw in 0..600 step 4) {
            val g = RowSwipe.give(raw.toFloat(), m)
            assertTrue("give at $raw", g <= last + 1e-4f)
            last = g
        }
        assertEquals(RowSwipe.STRETCH_GIVE, RowSwipe.give(m.reach, m), 0.001f)
        assertEquals(RowSwipe.STRETCH_GIVE, RowSwipe.give(m.reach + 0.01f, m), 0.001f)
    }

    @Test fun resistBackwardsCatchesAMovingRow() {
        for (raw in listOf(-500f, -110f, -90f, -10f, 0f, 30f, 56f, 80f, 104f, 119f, 121f, 150f, 600f)) {
            val off = RowSwipe.resist(raw, m)
            assertEquals("raw $raw", raw, RowSwipe.unresist(off, m), 0.05f + abs(raw) * 1e-4f)
        }
    }

    @Test fun giveIsTheSlope() {
        assertEquals(1f, RowSwipe.give(40f, m), 0f)
        for (at in listOf(80f, 110f, 150f)) {
            val slope = (RowSwipe.resist(at + 0.5f, m) - RowSwipe.resist(at - 0.5f, m))
            assertEquals("at $at", slope, RowSwipe.give(at, m), 0.01f)
        }
    }

    @Test fun armsAtTheTriggerOnceSettledAndHoldsItALittleUnder() {
        assertEquals(0, RowSwipe.armedAfter(0, 79f, m.trigger, m.hysteresis))
        assertEquals(1, RowSwipe.armedAfter(0, 80f, m.trigger, m.hysteresis))
        assertEquals(-1, RowSwipe.armedAfter(0, -95f, m.trigger, m.hysteresis))
        assertEquals(1, RowSwipe.armedAfter(1, 74f, m.trigger, m.hysteresis))
        assertEquals(0, RowSwipe.armedAfter(1, 71f, m.trigger, m.hysteresis))
        // Over to the other side in one drag: the other action, never the old one.
        assertEquals(0, RowSwipe.armedAfter(1, -10f, m.trigger, m.hysteresis))
        assertEquals(-1, RowSwipe.armedAfter(1, -85f, m.trigger, m.hysteresis))
        // Past the trigger while the finger still moves fast: not yet. Armed stays armed while it moves on.
        assertEquals(0, RowSwipe.armedAfter(0, 150f, m.trigger, m.hysteresis, settled = false))
        assertEquals(0, RowSwipe.armedAfter(0, -150f, m.trigger, m.hysteresis, settled = false))
        assertEquals(1, RowSwipe.armedAfter(1, 150f, m.trigger, m.hysteresis, settled = false))
        assertEquals(1, RowSwipe.armedAfter(1, 76f, m.trigger, m.hysteresis, settled = false))
    }

    @Test fun lettingGo() {
        // Armed: runs, unless thrown back hard.
        assertEquals(1, RowSwipe.onRelease(90f, 0f, 1, m))
        assertEquals(-1, RowSwipe.onRelease(-90f, -300f, -1, m))
        assertEquals(1, RowSwipe.onRelease(74f, 0f, 1, m))
        assertEquals(0, RowSwipe.onRelease(90f, -800f, 1, m))
        // Never armed: nothing, however fast or far the flick was.
        assertEquals(0, RowSwipe.onRelease(40f, 900f, 0, m))
        assertEquals(0, RowSwipe.onRelease(-40f, -900f, 0, m))
        assertEquals(0, RowSwipe.onRelease(20f, 2000f, 0, m))
        assertEquals(0, RowSwipe.onRelease(79f, 6000f, 0, m))
        assertEquals(0, RowSwipe.onRelease(60f, 300f, 0, m))
        assertEquals(0, RowSwipe.onRelease(60f, -900f, 0, m))
        assertEquals(0, RowSwipe.onRelease(0f, 900f, 0, m))
    }

    /** A whole swipe: each move through armedAfter (settled unless the offset is marked fast), then letting go. */
    private fun swipe(vararg offsets: Float, velocity: Float = 0f, fast: Set<Float> = emptySet()): Int {
        var armed = 0
        for (o in offsets) armed = RowSwipe.armedAfter(armed, o, m.trigger, m.hysteresis, settled = o !in fast)
        return RowSwipe.onRelease(offsets.last(), velocity, armed, m)
    }

    @Test fun letGoPastTheTriggerBeforeItArmedStillRunsUnlessThrown() {
        // December 2026: a plain pull let go a moment before it armed did nothing.
        val slow = 900f * m.settle / RowSwipe.SETTLE_DP
        assertEquals(1, RowSwipe.onRelease(m.trigger + 4f, 300f, 0, m, finger = slow))
        assertEquals(-1, RowSwipe.onRelease(-(m.trigger + 4f), -300f, 0, m, finger = -slow))
        // A throw (finger faster than RELEASE_DPS) or short of the trigger: nothing.
        assertEquals(0, RowSwipe.onRelease(m.trigger + 4f, 300f, 0, m, finger = m.releaseMax + 1f))
        assertEquals(0, RowSwipe.onRelease(m.trigger - 1f, 0f, 0, m, finger = 0f))
        // No page that way: a throw past the trigger could only mean the row, and runs. Short of it, still nothing.
        assertEquals(1, RowSwipe.onRelease(m.trigger + 4f, 3000f, 0, m, finger = 4000f, contested = false))
        assertEquals(-1, RowSwipe.onRelease(-(m.trigger + 40f), -3000f, 0, m, finger = -4000f, contested = false))
        assertEquals(0, RowSwipe.onRelease(m.trigger - 1f, 3000f, 0, m, finger = 4000f, contested = false))
    }

    @Test fun onlyAnArmedSwipeRuns() {
        // A short quick flick: springs back, nothing is added.
        assertEquals(0, swipe(6f, 18f, 30f, velocity = 1500f))
        assertEquals(0, swipe(-6f, -18f, -30f, velocity = -1500f))
        assertEquals(0, swipe(20f, 50f, 79f, velocity = 4000f))
        // Past the tick, settled, and let go: it runs, either way.
        assertEquals(1, swipe(30f, 60f, 109f))
        assertEquals(-1, swipe(-30f, -60f, -109f, -114f))
        // Thrown through the trigger and let go while still fast: never settled, nothing.
        assertEquals(0, swipe(30f, 80f, 112f, 125f, velocity = 2500f, fast = setOf(80f, 112f, 125f)))
        assertEquals(0, swipe(-30f, -80f, -112f, velocity = -2500f, fast = setOf(-80f, -112f)))
        // The same pull slowing down past the trigger: it arms, and runs.
        assertEquals(1, swipe(30f, 80f, 112f, 118f, 119f, fast = setOf(80f, 112f)))
        // Armed, then a little back (inside the hysteresis): still armed, still runs.
        assertEquals(1, swipe(40f, 109f, 99f))
        // Armed, then back under the threshold before letting go: nothing.
        assertEquals(0, swipe(40f, 109f, 60f))
        assertEquals(0, swipe(-40f, -109f, -50f, velocity = -2000f))
        // Armed one way, then over to the other side short of its trigger: nothing.
        assertEquals(0, swipe(109f, 10f, -40f))
    }

    @Test fun undoTakesBackExactlyThatSong() {
        val q = listOf(QueueEntry("a", 1, true), QueueEntry("b", 2, false), QueueEntry("c", 3, false))
        val before = q.map { it.id }
        // Play next put "x" first; Undo finds that one.
        val next = listOf(QueueEntry("x", 9, true)) + q
        assertEquals(QueueEntry("x", 9, true), queuedToUndo(next, before, "x"))
        // Add to queue put it after the hand queued "a"; the same song further on is left alone.
        val added = listOf(q[0], QueueEntry("b", 9, true)) + q.drop(1)
        assertEquals(QueueEntry("b", 9, true), queuedToUndo(added, before, "b"))
        // A song played since: what is left of the queue still matches.
        assertEquals(QueueEntry("x", 9, true), queuedToUndo(next.filter { it.id != "a" }, before, "x"))
        // The queue changed some other way, or the song plays already: Undo touches nothing.
        assertEquals(null, queuedToUndo(next.filter { it.id != "b" }.plus(QueueEntry("z", 7, false)), before, "x"))
        assertEquals(null, queuedToUndo(q, before, "x"))
    }

    @Test fun theFillGrowsOutOfTheGlyphToTheWholeGap() {
        val h = 64f
        for (gap in listOf(80f, 100f, 176f)) {
            val c = RowSwipe.iconCenter(gap, m.pin)
            // Nothing at rest, nothing below 0 or past full.
            assertEquals(0f, RowSwipe.fillRadius(0f, gap, c, h), 0f)
            assertEquals(0f, RowSwipe.fillRadius(-0.2f, gap, c, h), 0f)
            val full = RowSwipe.fillRadius(1f, gap, c, h)
            assertEquals(full, RowSwipe.fillRadius(1.3f, gap, c, h), 0f)
            // Full reaches every corner of the gap from the glyph's centre (gap from 0 to gap, rows 0 to h).
            for (x in listOf(0f, gap)) for (y in listOf(0f, h)) {
                assertTrue("gap $gap corner $x,$y", kotlin.math.hypot(x - c, y - h / 2f) <= full + 0.001f)
            }
            // And no further than the farthest one: the circle grows over the gap, not past it for nothing.
            assertEquals(kotlin.math.hypot(gap - c, h / 2f), full, 0.001f)
            // Grows steadily, half way is half the reach.
            assertEquals(full / 2f, RowSwipe.fillRadius(0.5f, gap, c, h), 0.001f)
        }
        // A glyph in the middle of the gap: both sides are equally far.
        assertEquals(kotlin.math.hypot(30f, 32f), RowSwipe.fillRadius(1f, 60f, 30f, 64f), 0.001f)
    }

    @Test fun theGlyphIsNeverCutAndGrowsToFull() {
        for (gap in 0..200) {
            val g = gap.toFloat()
            val w = m.icon * RowSwipe.iconScale(g, m)
            val c = RowSwipe.iconCenter(g, m.pin)
            // Whole inside the gap.
            assertTrue("gap $g", c - w / 2f >= -0.001f && c + w / 2f <= g + 0.001f)
        }
        assertEquals(1f, RowSwipe.iconScale(m.trigger, m), 0.001f)
        assertEquals(m.pin, RowSwipe.iconCenter(m.trigger, m.pin), 0f)
        // Short pulls already show it, about 0.6 to 0.8 of its size.
        val s32 = RowSwipe.iconScale(32f, m)
        assertTrue(s32 in 0.6f..0.85f)
        assertTrue(RowSwipe.iconAlpha(32f, m) > 0.5f)
        assertEquals(0f, RowSwipe.iconAlpha(8f, m), 0f)
        assertEquals(1f, RowSwipe.iconAlpha(60f, m), 0f)
    }

    private fun abs(x: Float) = kotlin.math.abs(x)
}
