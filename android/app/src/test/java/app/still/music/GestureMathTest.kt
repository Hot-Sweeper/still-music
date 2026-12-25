package app.still.music

import app.still.music.ui.Axis
import app.still.music.ui.Glide
import app.still.music.ui.PillOverreach
import app.still.music.ui.decideAxis
import app.still.music.ui.expandArmed
import app.still.music.ui.expandTarget
import app.still.music.ui.PLAYER_FLING_DP
import app.still.music.ui.PlayerCommit
import app.still.music.ui.SHEET_CLOSE_AT
import app.still.music.ui.SHEET_FLING_DP
import app.still.music.ui.pillGrabReach
import app.still.music.ui.pillPlace
import app.still.music.ui.pillTabsAt
import app.still.music.ui.pillTabsVelocity
import app.still.music.ui.pillTarget
import app.still.music.ui.resist
import app.still.music.ui.resistVelocity
import app.still.music.ui.skipDecision
import app.still.music.ui.unresist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The island's gesture rules and physics (Gestures.kt), without a screen. */
class GestureMathTest {
    @Test fun axisWaitsForTheSlopThenPicksTheClearerWay() {
        assertNull(decideAxis(3f, 4f, 8f))
        assertEquals(Axis.Sideways, decideAxis(9f, 2f, 8f))
        assertEquals(Axis.Upright, decideAxis(2f, -9f, 8f))
        // A diagonal pull stays a pull: sideways must be clearly more sideways.
        assertEquals(Axis.Upright, decideAxis(7f, -6.5f, 8f))
        assertEquals(Axis.Sideways, decideAxis(-9f, 6f, 8f))
    }

    @Test fun resistanceStartsOneToOneAndNeverPassesItsLimit() {
        assertEquals(0.5f, resist(0.5f, 100f), 0.01f)
        assertTrue(resist(300f, 100f) < 100f)
        assertTrue(resist(300f, 100f) > resist(200f, 100f))
        assertEquals(-resist(50f, 100f), resist(-50f, 100f), 1e-4f)
        // Heavier further out: the same finger speed moves it less.
        assertTrue(resistVelocity(200f, 1000f, 100f) < resistVelocity(20f, 1000f, 100f))
        for (raw in listOf(-150f, -10f, 0f, 30f, 120f)) assertEquals(raw, unresist(resist(raw, 100f), 100f), 0.05f)
    }

    /** The full player is one of Still's sheets: it closes past 35 % of its travel or on a 900 dp/s flick, like every sheet. */
    @Test fun thePlayerClosesLikeEverySheet() {
        assertEquals(0.35f, PlayerCommit, 0f)
        assertEquals(SHEET_CLOSE_AT, PlayerCommit, 0f)
        assertEquals(900f, PLAYER_FLING_DP, 0f)
        assertEquals(SHEET_FLING_DP, PLAYER_FLING_DP, 0f)
        val flick = 0.5f
        // Pulled 34 % and let go still: it springs back open; 36 %: it closes.
        assertEquals(1f, expandTarget(0.66f, 0f, startedOpen = true, flick = flick))
        assertEquals(0f, expandTarget(0.64f, 0f, startedOpen = true, flick = flick))
        // A slow pull short of the line stays, however long it took; a flick under the line closes.
        assertEquals(1f, expandTarget(0.70f, -0.49f, startedOpen = true, flick = flick))
        assertEquals(0f, expandTarget(0.95f, -0.5f, startedOpen = true, flick = flick))
        // A flick back up past the line keeps it open.
        assertEquals(1f, expandTarget(0.4f, 0.5f, startedOpen = true, flick = flick))
    }

    @Test fun playerOpensPastTheCommitOrOnAFlick() {
        val flick = 0.15f
        assertEquals(0f, expandTarget(0.2f, 0f, startedOpen = false, flick = flick))
        assertEquals(1f, expandTarget(0.36f, 0f, startedOpen = false, flick = flick))
        assertEquals(1f, expandTarget(0.05f, 0.5f, startedOpen = false, flick = flick))
        assertEquals(0f, expandTarget(0.6f, -0.5f, startedOpen = false, flick = flick))
        assertEquals(1f, expandTarget(0.8f, 0f, startedOpen = true, flick = flick))
        assertEquals(0f, expandTarget(0.6f, 0f, startedOpen = true, flick = flick))
        // The haptic mark and a still release agree.
        for (e in listOf(0.1f, 0.34f, 0.36f, 0.64f, 0.66f, 0.9f)) for (open in listOf(true, false)) {
            val changes = (expandTarget(e, 0f, open, flick) == 1f) != open
            assertEquals("e=$e open=$open", changes, expandArmed(e, open))
        }
    }

    /** Runs a glide at 120 Hz and returns its values. */
    private fun run(g: Glide): List<Float> {
        val out = mutableListOf(g.value)
        var n = 0
        while (!g.step(1f / 120f) && n++ < 600) out += g.value
        out += g.value
        return out
    }

    @Test fun glideEasesInFromRestAndNeverPassesTheTarget() {
        val v = run(Glide(0f, 0f, 1f))
        // Lands within a believable time (about half a second), on the target.
        assertTrue("frames ${v.size}", v.size in 40..110)
        assertEquals(1f, v.last(), 0f)
        // Eases in: the second frame's step is bigger than the first (no full push at once).
        assertTrue(v[2] - v[1] > v[1] - v[0])
        assertTrue(v[1] - v[0] < 0.01f)
        // Monotonic, never past the target, and the last steps are tiny (no hard stop).
        for (i in 1 until v.size) assertTrue(v[i] >= v[i - 1] - 1e-6f && v[i] <= 1f)
        assertTrue(v[v.size - 2] > 0.995f)
    }

    @Test fun glideCarriesTheFingersSpeed() {
        // A flick up at 4 travels a second from a third of the way: the first frame moves at that speed.
        val g = Glide(0.3f, 4f, 1f)
        g.step(1f / 120f)
        assertEquals(4f / 120f, g.value - 0.3f, 0.004f)
        val v = run(g)
        for (i in 1 until v.size) assertTrue(v[i] >= v[i - 1] - 1e-6f && v[i] <= 1f)
        // A hard flick near the end does not bounce either.
        val near = run(Glide(0.97f, 8f, 1f))
        assertTrue(near.all { it <= 1f })
        val down = run(Glide(0.9f, -5f, 0f))
        assertTrue(down.all { it >= 0f })
        for (i in 1 until down.size) assertTrue(down[i] <= down[i - 1] + 1e-6f)
    }

    @Test fun skipsPastTheCommitOrOnAFlickWhenThereIsASong() {
        val page = 800f
        fun d(raw: Float, v: Float = 0f, next: Boolean = true, prev: Boolean = true) = skipDecision(raw, v, page, next, prev, 1300f, 40f)
        assertEquals(0, d(-200f))
        assertEquals(1, d(-260f))
        assertEquals(-1, d(260f))
        assertEquals(1, d(-60f, -2000f))
        // Too short for a flick, nothing that way.
        assertEquals(0, d(-20f, -2000f))
        // Past the mark it is armed, and armed it skips even thrown back.
        assertEquals(1, d(-300f, 2000f))
        assertEquals(0, d(-400f, next = false))
        assertEquals(0, d(400f, prev = false))
    }

    @Test fun pillRubberBandsPastTheEndsAndSettlesOnTheNearestTab() {
        assertEquals(1.3f, pillPlace(1.3f, 2), 0f)
        assertTrue(pillPlace(-1f, 2) > -PillOverreach)
        assertTrue(pillPlace(3f, 2) < 2f + PillOverreach)
        assertEquals(1, pillTarget(1.3f, 0f, 2))
        assertEquals(2, pillTarget(1.45f, 3f, 2))
        assertEquals(0, pillTarget(-0.08f, -4f, 2))
        assertEquals(2, pillTarget(2.08f, 4f, 2))
    }

    /** An island 1000 px wide with 20 px insets: three tabs of 320 px, centres at 180, 500 and 820. */
    @Test fun theLensFollowsTheFingerTheSameWayOneToOne() {
        assertEquals(0f, pillTabsAt(180f, 1000f, 20f, 3, rtl = false), 1e-5f)
        assertEquals(1f, pillTabsAt(500f, 1000f, 20f, 3, rtl = false), 1e-5f)
        assertEquals(2f, pillTabsAt(820f, 1000f, 20f, 3, rtl = false), 1e-5f)
        // Every px to the right is the same share of a tab further on: no step, no reversal anywhere along the island.
        var last = pillTabsAt(0f, 1000f, 20f, 3, rtl = false)
        for (x in 1..1000) {
            val now = pillTabsAt(x.toFloat(), 1000f, 20f, 3, rtl = false)
            assertEquals(1f / 320f, now - last, 1e-4f)
            last = now
        }
        // And the speed says the same: moving right is moving on.
        assertEquals(2f, pillTabsVelocity(640f, 320f, rtl = false), 1e-5f)
    }

    @Test fun rightToLeftTheFirstTabIsOnTheRight() {
        assertEquals(0f, pillTabsAt(820f, 1000f, 20f, 3, rtl = true), 1e-5f)
        assertEquals(1f, pillTabsAt(500f, 1000f, 20f, 3, rtl = true), 1e-5f)
        assertEquals(2f, pillTabsAt(180f, 1000f, 20f, 3, rtl = true), 1e-5f)
        // There moving left is moving on.
        assertEquals(1f, pillTabsVelocity(-320f, 320f, rtl = true), 1e-5f)
    }

    @Test fun theLensTakenWhereItIsNeverJumps() {
        // Taken a little right of its centre: it keeps that distance, so where it shows is where it was.
        val reach = pillGrabReach(from = 0f, finger = 0.3f)!!
        assertEquals(0f, pillPlace(0.3f + reach, 2), 1e-5f)
        // Then a finger 0.4 tabs on carries it 0.4 tabs on, the same way.
        assertEquals(0.4f, pillPlace(0.7f + reach, 2), 1e-5f)
        assertEquals(0.5f, pillGrabReach(from = 1f, finger = 0.5f)!!, 1e-5f)
        // Taken on another tab: it glides over to the finger instead.
        assertNull(pillGrabReach(from = 0f, finger = 1.1f))
        assertNull(pillGrabReach(from = 2f, finger = 0.9f))
    }
}
