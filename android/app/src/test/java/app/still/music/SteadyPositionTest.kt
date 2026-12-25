package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The clock at another speed: reports that jitter either way never step the seconds back or twitch the line. */
class SteadyPositionTest {
    @Test fun atThreeQuartersJitteryReportsStillRunForwardEvenly() {
        val s = SteadyPosition()
        val rnd = Random(7)
        var t = 0L
        var prev = s.at("a", 60_000, true, 0.75f, t)
        val steps = mutableListOf<Long>()
        repeat(600) { // 10 s of frames
            t += 16
            val truth = 60_000 + (t * 0.75).toLong()
            val raw = truth + rnd.nextLong(-60, 61)
            val shown = s.at("a", raw, true, 0.75f, t)
            steps += shown - prev
            assertTrue("stepped back at $t: $prev -> $shown", shown >= prev)
            prev = shown
            if (t > 1000) assertTrue("drifted at $t: $shown vs $truth", kotlin.math.abs(shown - truth) < 40)
        }
        // A frame at 0.75x is 12 ms; never a jump of a whole report's error.
        assertTrue("largest step ${steps.max()}", steps.max() <= 30)
        // Every second label appears in order, once.
        val seconds = mutableListOf<Long>()
        var t2 = 0L; val s2 = SteadyPosition(); var last = -1L
        repeat(600) { t2 += 16; val sec = s2.at("a", 60_000 + (t2 * 0.75).toLong() + rnd.nextLong(-60, 61), true, 0.75f, t2) / 1000; if (sec != last) { seconds += sec; last = sec } }
        assertEquals(seconds.sorted().distinct(), seconds)
    }

    @Test fun aSeekANewSongAndAPauseTakeTheReportAtOnce() {
        val s = SteadyPosition()
        s.at("a", 10_000, true, 1.25f, 0)
        s.at("a", 10_020, true, 1.25f, 16)
        assertEquals(40_000, s.at("a", 40_000, true, 1.25f, 32)) // seek
        assertEquals(500, s.at("b", 500, true, 1.25f, 48)) // new song, even backwards
        assertEquals(480, s.at("b", 480, false, 1.25f, 64)) // paused: the report as it is
    }

    @Test fun atNormalSpeedTheReportIsUsedAsItIs() {
        val s = SteadyPosition()
        s.at("a", 1_000, true, 1f, 0)
        assertEquals(990, s.at("a", 990, true, 1f, 16))
    }
}
