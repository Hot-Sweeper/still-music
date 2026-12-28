package app.still.music

import app.still.music.ui.GlyphMotion
import app.still.music.ui.TakenMotion
import app.still.music.ui.WordMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The living glyphs' and words' motion: who leads, how long, how far past (the motion language). */
class LiveGlyphsTest {
    @Test fun shuffleOnDrawsFromTheLeftAndTheTipsLandPastAndBack() {
        val start = GlyphMotion.shuffleOn(0f)
        // Never empty: the long strand starts a fifth drawn, the short one two fifths, the tips are not there yet.
        assertEquals(0.2f, start.a, 1e-4f)
        assertEquals(0.4f, start.b, 1e-4f)
        assertEquals(0f, start.c, 0f)
        assertEquals(0f, start.tipAlpha, 0f)
        assertEquals(GlyphMotion.TIP_FROM, start.tipX, 1e-4f)
        // The long strand leads: ahead of the strand beyond the crossing all the way.
        for (ms in 0..300 step 10) { val f = GlyphMotion.shuffleOn(ms.toFloat()); assertTrue("$ms", f.a >= f.c) }
        // The tips fade in within the first third of their way, then land past their place by at most half a unit...
        assertEquals(1f, GlyphMotion.shuffleOn(150f + 280f / 3f).tipAlpha, 1e-4f)
        val most = (0..GlyphMotion.SHUFFLE_ON_MS).maxOf { GlyphMotion.shuffleOn(it.toFloat()).tipX }
        assertTrue(most > 0f && most <= GlyphMotion.TIP_PAST + 1e-4f)
        // ...and pull back: at rest on the last frame, everything drawn, within the 600 ms of a changed state.
        assertEquals(GlyphMotion.SHUFFLE_REST, GlyphMotion.shuffleOn(GlyphMotion.SHUFFLE_ON_MS.toFloat()))
        assertTrue(GlyphMotion.SHUFFLE_ON_MS <= 600)
    }

    @Test fun shuffleOffGivesALittleAndGoesOnFromWhatShows() {
        val give = (0..GlyphMotion.SHUFFLE_OFF_MS).minOf { GlyphMotion.shuffleOff(it.toFloat()).tipX }
        assertEquals(GlyphMotion.TIP_GIVE, give, 1e-3f)
        assertEquals(GlyphMotion.SHUFFLE_REST, GlyphMotion.shuffleOff(GlyphMotion.SHUFFLE_OFF_MS.toFloat()))
        // Pressed again half way through turning on: starts from that frame, no jump.
        val mid = GlyphMotion.shuffleOn(100f)
        val first = GlyphMotion.shuffleOff(0f, mid)
        assertEquals(mid.a, first.a, 1e-4f)
        assertEquals(mid.c, first.c, 1e-4f)
        assertEquals(mid.tipX, first.tipX, 1e-4f)
        assertEquals(GlyphMotion.SHUFFLE_REST, GlyphMotion.shuffleOff(GlyphMotion.SHUFFLE_OFF_MS.toFloat(), mid))
    }

    @Test fun repeatTurnsHalfATurnOnEveryChange() {
        assertEquals(0f, GlyphMotion.turnTo(0f, null, GlyphMotion.REPEAT_ALL), 0f)
        assertEquals(0f, GlyphMotion.turnTo(0f, GlyphMotion.REPEAT_ALL, GlyphMotion.REPEAT_ALL), 0f)
        var deg = 0f
        var was = GlyphMotion.REPEAT_OFF
        for (now in listOf(GlyphMotion.REPEAT_ALL, GlyphMotion.REPEAT_ONE, GlyphMotion.REPEAT_OFF, GlyphMotion.REPEAT_ALL)) {
            deg = GlyphMotion.turnTo(deg, was, now); was = now
        }
        // Four changes, always on the same way round: fast presses never turn it back.
        assertEquals(720f, deg, 0f)
        // The 1 follows the turn, fades in within its first third, and goes quicker than it came.
        assertEquals(0f to 0f, GlyphMotion.oneIn(GlyphMotion.ONE_DELAY_MS))
        assertEquals(1f, GlyphMotion.oneIn(GlyphMotion.ONE_DELAY_MS + GlyphMotion.ONE_DRAW_MS / 3f).second, 1e-4f)
        assertEquals(1f to 1f, GlyphMotion.oneIn(GlyphMotion.ONE_DELAY_MS + GlyphMotion.ONE_DRAW_MS))
        assertTrue(GlyphMotion.ONE_DELAY_MS + GlyphMotion.ONE_DRAW_MS <= 600f)
        assertEquals(0f, GlyphMotion.oneOut(GlyphMotion.ONE_OUT_MS), 0f)
        assertTrue(GlyphMotion.ONE_OUT_MS in 90f..130f)
    }

    @Test fun aDrawnCheckRunsPastItsEndAndPullsBack() {
        val length = 15.9f
        val over = GlyphMotion.past(length, 0.5f)
        assertEquals(0.5f, over, 0f)
        assertEquals(length * 0.04f, GlyphMotion.past(length, 5f), 1e-5f)
        val most = (0..300).maxOf { GlyphMotion.check(it.toFloat(), length, over).first }
        assertEquals(length + over, most, 1e-3f)
        val end = GlyphMotion.check(GlyphMotion.CHECK_DRAW_MS + GlyphMotion.CHECK_BACK_MS, length, over)
        assertEquals(length, end.first, 1e-4f)
        assertEquals(1f, end.second, 0f)
        // The pull back is the last 60 to 90 ms.
        assertTrue(GlyphMotion.CHECK_BACK_MS in 60f..90f)
    }

    @Test fun theSeekLineRunsOnlyOnARealJump() {
        val width = 900f
        val dur = 200_000L
        // Playing on, frame by frame: never a run.
        assertFalse(GlyphMotion.seekJumped(0.5f, 0.5f + 16f / dur, dur, 16, width))
        // Another song: back to its start.
        assertTrue(GlyphMotion.seekJumped(0.7f, 0f, dur, 16, width))
        // Another device jumped on by a minute.
        assertTrue(GlyphMotion.seekJumped(0.2f, 0.5f, dur, 16, width))
        // Paused, nothing played meanwhile, so even a short jump on is one.
        assertTrue(GlyphMotion.seekJumped(0.2f, 0.21f, dur, 0, width))
        // Under two pixels it is not worth a run.
        assertFalse(GlyphMotion.seekJumped(0.5f, 0.5015f, dur, 0, width))
        // After a long quiet gap (frames stopped) the line is simply right.
        assertFalse(GlyphMotion.seekJumped(0.2f, 0.5f, dur, GlyphMotion.SEEK_QUIET_MS + 1, width))
    }

    @Test fun countsRollTheWayTheyChanged() {
        assertEquals(1, WordMotion.way("12 songs", "13 songs"))
        assertEquals(-1, WordMotion.way("13 songs", "12 songs"))
        assertEquals(-1, WordMotion.way("1,663 songs · 7.1 GB", "1,662 songs · 7.1 GB"))
        assertEquals(1, WordMotion.way("999 Songs", "1.000 Songs"))
        assertEquals(1, WordMotion.way("Liked", "Saved"))
        assertNull(WordMotion.number("Songs"))
        assertEquals(1663L, WordMotion.number("1 663 Titel"))
    }

    @Test fun oldWordsLeaveQuickerAndShorterThanTheNewOnesCome() {
        // Leaving: all at once, 90 to 130 ms, half the way.
        assertTrue(WordMotion.OUT_MS in 90f..130f)
        assertTrue(WordMotion.OUT_DP < WordMotion.IN_DP)
        val gone = WordMotion.out(WordMotion.OUT_MS, 1)
        assertEquals(0f, gone.first, 0f)
        assertEquals(-WordMotion.OUT_DP, gone.second, 1e-4f)
        // Coming: overlapped, faded in within its first third, blur gone within 160 ms, at rest within 400 ms.
        assertTrue(WordMotion.IN_DELAY_MS < WordMotion.OUT_MS)
        assertEquals(1f, WordMotion.into(WordMotion.IN_DELAY_MS + WordMotion.IN_MS / 3f, 1).first, 1e-4f)
        assertEquals(0f, WordMotion.into(WordMotion.IN_DELAY_MS + WordMotion.BLUR_MS, 1).third, 1e-4f)
        assertTrue(WordMotion.BLUR_PX in 2f..6f)
        val rest = WordMotion.into(WordMotion.ROLL_MS, -1)
        assertEquals(Triple(1f, 0f, 0f), rest)
        assertTrue(WordMotion.ROLL_MS <= 400f)
        // From above when a count shrank.
        assertTrue(WordMotion.into(WordMotion.IN_DELAY_MS, -1).second < 0f)
    }

    @Test fun roundButtonsAndTheTakenLikeKeepToTheLanguage() {
        assertTrue(GlyphMotion.DISC_CLOSE_MS in 90..130)
        assertEquals(150, GlyphMotion.FADE_MS)
        // The tear spring is the calm one: a few percent past, one swing.
        val z = app.still.kit.StillTokens.tearSpring.zeta.toDouble()
        val over = Math.exp(-Math.PI * z / Math.sqrt(1 - z * z))
        assertTrue("$over", over in 0.02..0.04)
        assertTrue(TakenMotion.SCALE <= 1.1f)
        assertTrue(WordMotion.SHIMMER_MS in 1600..2000)
        assertEquals(0.4f, WordMotion.SHIMMER_BAND, 0f)
    }
}
