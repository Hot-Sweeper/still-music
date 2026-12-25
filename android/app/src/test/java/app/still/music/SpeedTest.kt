package app.still.music

import app.still.kit.*
import app.still.music.ui.SliderMath
import app.still.kit.Tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speed slider's grid and what the hand feels, and New speed for every song. */
class SpeedTest {
    @Test fun speedSnapsToTheGrid() {
        assertEquals(0.5f, Speed.snap(0.4f))
        assertEquals(1.5f, Speed.snap(1.7f))
        assertEquals(0.85f, Speed.snap(0.86f))
        assertEquals(1f, Speed.snap(1.024f))
        assertEquals(1.05f, Speed.snap(1.026f))
        // Along the whole track every value lands on a 0.05 step.
        for (i in 0..1000) {
            val v = SliderMath.speedAt(i / 1000f)
            assertEquals(0, Math.round(v * 100) % 5)
        }
        assertEquals(0.5f, SliderMath.speedAt(0f))
        assertEquals(1f, SliderMath.speedAt(0.5f))
        assertEquals(1.5f, SliderMath.speedAt(1f))
    }

    @Test fun aTickPerStepAndAFirmDetentAtNormalAndTheEnds() {
        assertEquals(Tap.Tick, SliderMath.speedTap(0.85f, 0.9f))
        assertEquals(Tap.Arm, SliderMath.speedTap(0.95f, 1f))
        assertEquals(Tap.Tick, SliderMath.speedTap(1f, 1.05f))
        assertEquals(Tap.Arm, SliderMath.speedTap(0.55f, 0.5f))
        assertEquals(Tap.Arm, SliderMath.speedTap(1.45f, 1.5f))
        assertEquals(Tap.None, SliderMath.speedTap(0.9f, 0.9f))
        // A drag over the track: one haptic per step, never more.
        var last = SliderMath.speedAt(0f); var taps = 0
        for (i in 1..2000) { val v = SliderMath.speedAt(i / 2000f); if (SliderMath.speedTap(last, v) != Tap.None) taps++; last = v }
        assertEquals(20, taps)
    }

    @Test fun reverbIsSmoothWithATickEveryFivePercent() {
        assertEquals(0f, SliderMath.reverbAt(0.012f))
        assertEquals(1f, SliderMath.reverbAt(0.99f))
        assertEquals(0.37f, SliderMath.reverbAt(0.371f))
        var last = 0f; var ticks = 0; var arms = 0
        for (i in 1..1000) {
            val v = SliderMath.reverbAt(i / 1000f)
            when (SliderMath.reverbTap(last, v)) { Tap.Tick -> ticks++; Tap.Arm -> arms++; else -> {} }
            last = v
        }
        // 5 % to 95 %: 19 ticks; 100 %: firm.
        assertEquals(19, ticks)
        assertEquals(1, arms)
        assertEquals(Tap.Arm, SliderMath.reverbTap(0.1f, 0f))
    }

    @Test fun everySongGetsItsOwnSpeedTheSameEachTime() {
        val seen = HashSet<Float>()
        for (k in 0 until 200) {
            val id = "song-$k"
            val a = Speed.drawn(42L, id, 0.8f, 1.2f)
            assertEquals(a, Speed.drawn(42L, id, 0.8f, 1.2f))
            assertTrue(a in 0.8f..1.2f)
            assertEquals(0f, ((a * 100).let { Math.round(it) } % 5).toFloat())
            seen += a
        }
        // All nine steps from 0.80x to 1.20x come up.
        assertEquals(9, seen.size)
        // Another queue, other speeds.
        assertTrue((0 until 50).any { Speed.drawn(42L, "song-$it", 0.8f, 1.2f) != Speed.drawn(43L, "song-$it", 0.8f, 1.2f) })
        assertEquals(1f, Speed.drawn(7L, "x", 1f, 1f))
    }

    @Test fun slowedSongsGetMoreReverb() {
        assertEquals(0f, Speed.slowedReverb(1f))
        assertEquals(0f, Speed.slowedReverb(1.2f))
        assertEquals(0.5f, Speed.slowedReverb(0.8f), 1e-6f)
        assertEquals(0.75f, Speed.slowedReverb(0.5f))
    }

    @Test fun theReverbRangeMapsTheSameTieIntoItsEnds() {
        // At 1.00x and faster the low end, from 0.70x down the high end, evenly between.
        assertEquals(0.2f, Speed.slowedReverb(1f, 0.2f, 0.7f), 1e-6f)
        assertEquals(0.2f, Speed.slowedReverb(1.3f, 0.2f, 0.7f), 1e-6f)
        assertEquals(0.7f, Speed.slowedReverb(0.7f, 0.2f, 0.7f), 1e-6f)
        assertEquals(0.7f, Speed.slowedReverb(0.5f, 0.2f, 0.7f), 1e-6f)
        assertEquals(0.45f, Speed.slowedReverb(0.85f, 0.2f, 0.7f), 1e-6f)
        // Slower still means more, whatever the range.
        assertTrue(Speed.slowedReverb(0.8f, 0.3f, 1f) > Speed.slowedReverb(0.9f, 0.3f, 1f))
        // One point: every song the same.
        assertEquals(0.4f, Speed.slowedReverb(0.6f, 0.4f, 0.4f), 0f)
    }

    @Test fun theDefaultRangeIsTheReverbAsItWas() {
        assertEquals(0f, Speed.REVERB_LOW, 0f)
        assertEquals(0.75f, Speed.REVERB_HIGH, 0f)
        // Bit for bit the old values, on every step of the speed grid.
        var v = Speed.MIN
        while (v <= Speed.MAX + 1e-4f) {
            val s = Speed.snap(v)
            assertEquals("$s", Speed.slowedReverb(s), Speed.slowedReverb(s, Speed.REVERB_LOW, Speed.REVERB_HIGH), 0f)
            v += Speed.STEP
        }
    }

    @Test fun theReverbRangeIsOnTheFivePercentGrid() {
        assertEquals(0.35f, Speed.snapReverb(0.36f), 0f)
        assertEquals(1f, Speed.snapReverb(1.4f), 0f)
        assertEquals(0f, Speed.snapReverb(-0.2f), 0f)
    }

    @Test fun labels() {
        assertEquals("0.85x", Speed.label(0.85f))
        assertEquals("1.00x", Speed.label(1f))
    }
}
