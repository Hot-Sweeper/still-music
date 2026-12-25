package app.still.music

import app.still.music.audio.LevelRing
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualClockTest {
    @After fun clear() = LiveLevels.resetForTest()

    @Test fun onePlayerReadingDrivesSixtyFramesOfTheCoverMarkAndRows() {
        val clock = VisualClock()
        clock.renderedAtMs = 5000
        var now = 5000L
        val ring = LevelRing()
        // Alternate quiet and loud in bursts so a repeated analysis cannot pass by settling slowly.
        ring.tone(70, startUs = 10_000_000L) { frame -> frame / 800 % 30 in 12..17 }
        LiveLevels.add(LiveLevels.Source(ring, { true }, { clock.positionMs(10_000, 1f, now) }, { "song" }))
        val bars = mutableListOf<Float>()
        val mark = mutableListOf<Float>()
        for (i in 0 until 60) {
            now = 5000L + (i * 1000 + 59) / 60
            LiveLevels.frame(now * 1_000_000)
            assertEquals(10_000L + now - 5000, LiveLevels.coverPositionMs("song"))
            bars += LiveLevels.bar(0)
            mark += LiveLevels.mark(0)
        }
        for (heights in listOf(bars, mark)) {
            for (i in 0 until 60 step 30) assertTrue("$heights", heights[i + 17] > heights[i + 11] + 0.3f)
        }
    }

    @Test fun openingLateSpeedChangesCorrectionsAndSeeks() {
        val clock = VisualClock()
        clock.renderedAtMs = 1000
        assertEquals(2750L, clock.positionMs(2000, 1.5f, 1500))
        assertEquals(2800L, clock.positionMs(2000, 0.5f, 1600))
        // The next sample is a little behind. Never rewind, then continue from the new anchor.
        clock.renderedAtMs = 1610
        assertEquals(2800L, clock.positionMs(2795, 1f, 1610))
        assertEquals(2811L, clock.positionMs(2795, 1f, 1626))
        // A genuine backward seek and a resume must not count time since the old render.
        clock.reset(1700)
        assertEquals(500L, clock.positionMs(500, 1f, 1700))
        clock.reset(9000)
        assertEquals(516L, clock.positionMs(500, 1f, 9016))
    }

    @Test fun aNewPositionBeforeItsRenderTimestampDoesNotCountTheSameSecondTwice() {
        val clock = VisualClock()
        clock.renderedAtMs = 1000
        assertEquals(5000L, clock.positionMs(5000, 1f, 1000))
        assertEquals(6000L, clock.positionMs(6000, 1f, 2000))
        clock.renderedAtMs = 2000
        assertEquals(6016L, clock.positionMs(6000, 1f, 2016))
    }

    @Test fun aSeekWaitsForOutputBeforeCountingTimeAtTheNewRate() {
        val clock = VisualClock()
        clock.reset(6000, waitingAt = 12000)
        clock.renderedAtMs = 6100
        assertEquals(12000L, clock.positionMs(12000, 1.25f, 6210))
        assertEquals(12000L, clock.positionMs(12000, 1.25f, 6410))
        clock.renderedAtMs = 6420
        assertEquals(12030L, clock.positionMs(12005, 1.25f, 6440))
        assertEquals(12280L, clock.positionMs(12005, 1.25f, 6640))
    }

    @Test fun onlyThePlayingForegroundDeckDrivesTheMatchingCover() {
        var playing = true
        LiveLevels.add(LiveLevels.Source(LevelRing(), { true }, { 8000 }))
        LiveLevels.add(LiveLevels.Source(LevelRing(), { playing }, { 500 }, { "new" }))
        assertNull(LiveLevels.coverPositionMs("old"))
        assertEquals(500L, LiveLevels.coverPositionMs("new"))
        playing = false
        assertNull(LiveLevels.coverPositionMs("new"))
    }
}
