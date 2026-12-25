package app.still.music

import app.still.music.listen.EdgeMeter
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class EdgeMeterTest {
    // Measured with chain.js loudnessOf and edgesOf v3 on this same gated
    // sine: quiet pickup, full body and an exponential fade into padding.
    @Test fun desktopParityAcrossChunkSizesAndRates() {
        for (rate in listOf(22050, 48000)) for (chunk in listOf(127, 4096)) {
            val meter = EdgeMeter(null)
            val samples = (rate * 6.037).roundToInt()
            for (at in 0 until samples step chunk) {
                val audio = FloatArray(minOf(chunk, samples - at)) { i ->
                    val t = (at + i).toDouble() / rate
                    val db = when {
                        t < .517 -> -88.0
                        t < 1.6 -> -59.0
                        t < 3 -> -12.0
                        else -> maxOf(-85.0, -12 - (t - 3) * 20)
                    }
                    (sqrt(2.0) * sin(2 * PI * 330 * t) * 10.0.pow(db / 20)).toFloat()
                }
                meter.push(rate, audio, audio, audio.size)
            }
            val result = meter.finish()!!
            assertEquals(if (rate == 22050) -13.5 else -13.4, result.loud!!, .0001)
            assertEquals(.51, result.start, .0001)
            assertEquals(.71, result.rise, .0001)
            assertEquals(if (rate == 22050) 3.49 else 3.48, result.out, .0001)
            assertEquals(5.6, result.end, .0001)
            assertEquals(3.68, result.last, .0001)
            assertArrayEquals(doubleArrayOf(-45.5,-45.5,-45.5,-45.5,-.5,1.5,1.5,1.5,1.5,1.5,-1.0,-6.0,-11.0,-16.0,-21.0,-26.0,-31.0,-36.0,-41.0,-46.0), result.head, .0001)
            assertArrayEquals(doubleArrayOf(-45.5,-45.5,-45.5,-45.5,1.5,1.5,1.5,1.5,1.5,1.0,-3.0,-8.0,-13.0,-18.0,-23.0,-28.0,-33.0,-38.0,-43.0,-48.0), result.tail, .0001)
        }
    }

    @Test fun rightOnlyAndOppositePhaseSectionsRemainAudible() {
        val left = FloatArray(24000)
        val right = FloatArray(24000)
        right.fill(.2f,4000,20000)
        left.fill(-.2f,8000,16000)
        val meter = EdgeMeter(-14.0)
        meter.push(8000,left,right,left.size)
        val result = meter.finish()!!
        assertEquals(.49,result.start,.0001)
        assertEquals(2.5,result.end,.0001)
        assertEquals(.2f,meter.peak,.0001f)
        assertTrue(result.head.all { it > -1 })
    }

    @Test fun noFalsePlanForPaddingWithStrayClicks() {
        val meter = EdgeMeter(-12.0)
        val audio = FloatArray(48000)
        audio.fill(1f,4797,4803)
        meter.push(48000,audio,audio,audio.size)
        assertNull(meter.finish())
    }

    @Test fun standaloneBeatGridNeedsARepeatablePulse() {
        val rate = 8000
        fun measure(audio: FloatArray): EdgeMeter.Grid? {
            val meter = EdgeMeter(-18.0)
            meter.push(rate, audio, audio, audio.size)
            return meter.finish()!!.grid
        }
        val pad = FloatArray(24*rate) { .04f }
        assertNull(measure(pad))
        for (bpm in listOf(90, 120, 137)) {
            val beat = FloatArray(pad.size) { i ->
                val t = i.toDouble()/rate - .2
                if (t >= 0 && t % (60.0/bpm) < .05) .5f else pad[i]
            }
            val grid = measure(beat)!!
            assertEquals(bpm.toDouble(), grid.bpm, .15)
            assertEquals(.2, grid.beat, .02)
        }
    }
}
