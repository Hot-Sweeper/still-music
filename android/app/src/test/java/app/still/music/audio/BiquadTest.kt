package app.still.music.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** The Web Audio biquads: Chromium's coefficients, Q in dB, and what they do to a tone. */
class BiquadTest {
    private val fs = 48000.0

    /** The analytic magnitude (dB) of b0..a2 at `hz`. */
    private fun responseDb(f: Biquad, hz: Double): Double {
        val w = 2 * PI * hz / fs
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = f.b0 + f.b1 * c1 + f.b2 * c2; val ni = -(f.b1 * s1 + f.b2 * s2)
        val dr = 1 + f.a1 * c1 + f.a2 * c2; val di = -(f.a1 * s1 + f.a2 * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    /** RMS gain (dB) of a steady tone through the filter on both channels, after it has settled. */
    private fun toneDb(f: Biquad, hz: Double): Pair<Double, Double> {
        val n = 48000
        var ein = 0.0; val eout = DoubleArray(2)
        for (i in 0 until n) {
            val x = (0.5 * sin(2 * PI * hz * i / fs)).toFloat()
            val y0 = f.process(x, 0); val y1 = f.process(x, 1)
            if (i >= n / 2) { ein += x * x; eout[0] += y0 * y0; eout[1] += y1 * y1 }
        }
        return 10 * log10(eout[0] / ein) to 10 * log10(eout[1] / ein)
    }

    /** The RBJ cookbook written out on its own, with Web Audio's Q in dB: what Chromium computes. */
    private fun cookbook(low: Boolean, hz: Double, qDb: Double): DoubleArray {
        val w0 = 2 * PI * hz / fs
        val q = 10.0.pow(qDb / 20)
        val alpha = sin(w0) / (2 * q)
        val c = cos(w0)
        val a0 = 1 + alpha
        val b1 = if (low) 1 - c else -(1 + c)
        val b0 = if (low) (1 - c) / 2 else (1 + c) / 2
        return doubleArrayOf(b0 / a0, b1 / a0, b0 / a0, -2 * c / a0, (1 - alpha) / a0)
    }

    private fun coefficients(f: Biquad) = doubleArrayOf(f.b0, f.b1, f.b2, f.a1, f.a2)

    @Test fun coefficientsAreChromiums() {
        for ((low, hz, q) in listOf(Triple(true, 650.0, 1.0), Triple(true, 4500.0, 0.5), Triple(true, 20000.0, 0.7071), Triple(false, 220.0, 0.7), Triple(false, 180.0, 0.5), Triple(false, 12.0, 0.7))) {
            val f = Biquad()
            if (low) f.lowpass(fs, hz, q) else f.highpass(fs, hz, q)
            val want = cookbook(low, hz, q)
            val got = coefficients(f)
            for (k in want.indices) assertEquals("${if (low) "lowpass" else "highpass"} $hz Hz Q $q dB coefficient $k", want[k], got[k], 1e-12 * maxOf(1.0, kotlin.math.abs(want[k])))
        }
    }

    @Test fun lowpassAt650AttenuatesA4kTone() {
        val f = Biquad().apply { lowpass(fs, 650.0, 1.0) }
        val want = responseDb(f, 4000.0)
        // Second order: about 12 dB per octave past 650 Hz, 2.6 octaves (worked out on its own in Python).
        assertEquals(-31.83, want, 0.05)
        val (l, r) = toneDb(f, 4000.0)
        println("lowpass 650 Hz Q 1 dB at 4 kHz: analytic ${"%.2f".format(want)} dB, measured ${"%.2f".format(l)} / ${"%.2f".format(r)} dB")
        assertEquals(want, l, 0.2)
        assertEquals(want, r, 0.2)
        // The peak at the cutoff: Q 1 dB is 1 dB at the corner.
        assertEquals(1.0, responseDb(f, 650.0), 0.05)
    }

    @Test fun highpassAt220Cuts60Hz() {
        val f = Biquad().apply { highpass(fs, 220.0, 0.7) }
        val want = responseDb(f, 60.0)
        assertEquals(-22.21, want, 0.05)
        val (l, r) = toneDb(f, 60.0)
        println("highpass 220 Hz Q 0.7 dB at 60 Hz: analytic ${"%.2f".format(want)} dB, measured ${"%.2f".format(l)} / ${"%.2f".format(r)} dB")
        assertEquals(want, l, 0.2)
        assertEquals(want, r, 0.2)
        assertEquals(0.0, responseDb(f, 5000.0), 0.05)
    }

    @Test fun cutoffAtNyquistAsChromium() {
        val lp = Biquad().apply { lowpass(fs, 24000.0, 0.5) }
        val hp = Biquad().apply { highpass(fs, 30000.0, 0.5) }
        for (i in 0 until 100) {
            val x = sin(i * 0.7).toFloat()
            assertEquals(x, lp.process(x, 0), 0f)
            assertEquals(0f, hp.process(x, 1), 0f)
        }
        val hp0 = Biquad().apply { highpass(fs, 0.0, 0.5) }
        assertEquals(0.3f, hp0.process(0.3f, 0), 0f)
    }

    @Test fun sweepKeepsState() {
        // Sweeping the cutoff while a tone plays: no jump bigger than the tone's own steps times the
        // filter's largest gain at the tone on the way (at the end, 650 Hz Q 1 dB lifts 300 Hz a little).
        val f = Biquad()
        var last = 0f; var worst = 0f
        val step = (2 * PI * 300 / fs).toFloat() * 0.5f
        for (i in 0 until 48000) {
            f.lowpass(fs, 20000.0 * (650.0 / 20000).pow(i / 48000.0), 1.0)
            val y = f.process((0.5 * sin(2 * PI * 300 * i / fs)).toFloat(), 0)
            if (i > 480) worst = maxOf(worst, kotlin.math.abs(y - last)) // past the tone's own onset
            last = y
        }
        val lift = 10.0.pow(responseDb(f, 300.0) / 20).toFloat()
        println("sweep 20 kHz to 650 Hz on a 300 Hz tone: largest step ${"%.5f".format(worst)}, the tone's own ${"%.5f".format(step)} times the end gain ${"%.3f".format(lift)}")
        assertTrue(worst < step * lift * 1.02f)
        f.reset()
        assertEquals(0f, f.process(0f, 0), 0f)
    }
}
