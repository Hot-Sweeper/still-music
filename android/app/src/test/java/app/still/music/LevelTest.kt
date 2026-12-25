package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.log10

/** Even out loudness, including the numeric cases from desktop/test/no-duck.test.mjs. */
class LevelTest {
    private fun near(want: Double, got: Double) = assertEquals(want, got, 1e-9)

    @Test fun requestedGainIsWithinTwelveDecibelsEitherWay() {
        near(6.0, Leveling.gain(-20.0))
        near(10.0, Leveling.gain(-24.0))
        near(12.0, Leveling.gain(-30.0))
        near(0.0, Leveling.gain(-14.0))
        near(-2.8, Leveling.gain(-11.2))
        near(-12.0, Leveling.gain(1.5))
        near(0.0, Leveling.gain(null))
    }

    @Test fun theLevelsMatchTheComputer() {
        near(-14.0, Sound.TARGET)
        near(Sound.TARGET, Blend.TARGET)
        assertEquals(listOf("quiet", "normal", "loud"), Leveling.LEVELS.keys.toList())
        val ref = Leveling.Reference(-11.2, 16.8)
        near(-15.2, ref.target("quiet"))
        near(-11.2, ref.target("normal"))
        near(-8.2, ref.target("loud"))
        near(0.0, Leveling.gain(ref.mid, ref.target("normal")))
    }

    @Test fun turningDownIsUnrestrictedAndTurningUpStopsAtThePeak() {
        fun gain(loud: Double?, peak: Double?, crest: Double = Leveling.CREST) =
            Leveling.cap(Leveling.gain(loud), peak, loud?.plus(crest))
        near(-6.0, gain(-8.0, -0.1))
        near(9.5, gain(-30.0, -10.0))
        near(6.0, gain(-20.0, -20.0))
        near(2.5, gain(-20.0, null))
        near(2.7, gain(-20.0, null, 16.8))
        near(-6.0, gain(-8.0, null))
        near(0.0, gain(-30.0, Double.NaN))
        near(0.0, gain(-30.0, 0.4))
        near(0.0, gain(null, -20.0))
        near(2.5, Leveling.room(-3.0))
    }

    @Test fun manualBoostsReserveTheSameHeadroomAsOnDesktop() {
        near(0.0, Leveling.songUp(Adjust.NONE))
        near(0.0, Leveling.songUp(Adjust(gain = -4f, width = .5f)))
        near(3.0, Leveling.songUp(Adjust(gain = 3f)))
        near(2.0, Leveling.songUp(Adjust(eq = listOf(5f, 0f, 0f, 0f, 0f, -2f))))
        near(.6 * 20 * log10(2.0), Leveling.songUp(Adjust(width = 2f)))
        near(.78, Leveling.songUp(Adjust(feed = 1f)))
        // A negative trim comes after the peak cap, even when the song wanted more.
        near(1.5, Leveling.songGain(SongLevel(8.0, -6.0), Adjust(gain = -4f)))
        // Global boost +6: reserve 2.4 in the cap, then take off the 3.6 preamp.
        near(-3.5, Leveling.songGain(SongLevel(8.0, -3.0, 6.0), Adjust.NONE))
        // An estimate caps automatic levelling only. Manual Volume and the global preamp still apply.
        near(2.5 + 2.0 - 3.6, Leveling.songGain(SongLevel(8.0, null, 6.0, estimate = -3.0), Adjust(gain = 2f)))
        // createChain.levelDb() = -8.302359947967775 with these settings, plus Volume and global preamp.
        val song = Adjust(width = 2f, feed = .5f, gain = 2f, eq = listOf(6f, 0f, 0f, 0f, 0f, 0f))
        near(-9.902359947967774, Leveling.songGain(SongLevel(8.0, -3.0, 6.0), song))
    }
}
