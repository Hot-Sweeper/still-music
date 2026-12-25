package app.still.music.audio

import app.still.music.audio.Acoustics.db
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The plate: its level against the desktop's, its decay times, and the
 * numbers behind "smooth, wide, never metallic" (echo density, the late
 * tail's spectrum, the correlation of the sides), printed per setting.
 */
class PlateTest {
    private fun f(x: Double, k: Int = 2) = String.format(Locale.ROOT, "%.${k}f", x)

    /** The response to an impulse of `l` on the left and `r` on the right, `seconds` long. */
    private fun ir(fs: Int, p: Plate.Params, seconds: Double, l: Float, r: Float, filters: Boolean): Pair<FloatArray, FloatArray> {
        val plate = Plate(fs)
        plate.set(p); plate.clear()
        val n = (seconds * fs).toInt()
        val outL = FloatArray(n); val outR = FloatArray(n)
        val blk = 512
        val a = FloatArray(blk); val b = FloatArray(blk); val x = FloatArray(blk); val y = FloatArray(blk)
        var done = 0
        a[0] = l; b[0] = r
        while (done < n) {
            val m = min(blk, n - done)
            plate.run(a, b, x, y, m, filters)
            a[0] = 0f; b[0] = 0f
            x.copyInto(outL, done, 0, m); y.copyInto(outR, done, 0, m)
            done += m
        }
        return outL to outR
    }

    private val settings = listOf(
        "crossfade subtle" to Plate.Params.crossfade("subtle"),
        "crossfade medium" to Plate.Params.crossfade("medium"),
        "crossfade strong" to Plate.Params.crossfade("strong"),
        "space 30 %" to Plate.Params.space(0.3),
        "space 60 %" to Plate.Params.space(0.6),
        "space 100 %" to Plate.Params.space(1.0),
    )

    @Test fun levelMatchesTheDesktop() {
        // An impulse into one side: energy 0.5 on each side before the wet cuts (the desktop's IR has 1 per side, L to L).
        for (fs in intArrayOf(44100, 48000)) for (amount in listOf("subtle", "medium", "strong")) {
            val p = Plate.Params.crossfade(amount)
            val len = p.decay * 1.4 + 0.3
            val (ll, lr) = ir(fs, p, len, 1f, 0f, filters = false)
            val (rl, rr) = ir(fs, p, len, 0f, 1f, filters = false)
            val e = listOf(ll, lr, rl, rr).map { db(Acoustics.energy(it) / 0.5) }
            println("level $amount at $fs Hz: L>L ${f(e[0])} dB, L>R ${f(e[1])} dB, R>L ${f(e[2])} dB, R>R ${f(e[3])} dB (re 0.5)")
            for (x in e) assertEquals(0.0, x, 0.5)
        }
    }

    @Test fun decayTimesMatch() {
        for (fs in intArrayOf(44100, 48000)) for ((name, p) in settings) {
            val len = p.decay * 1.4 + 0.3
            val (l, r) = ir(fs, p, len, sqrt(0.5f), sqrt(0.5f), filters = true)
            val (rl, rr) = ir(fs, p, len, sqrt(0.5f), sqrt(0.5f), filters = false)
            val wet = Acoustics.rt60(l, r, fs); val raw = Acoustics.rt60(rl, rr, fs)
            println("RT60 $name at $fs Hz: ${f(wet)} s with the cuts, ${f(raw)} s before them, for ${f(p.decay)} s (${f(100 * (wet / p.decay - 1), 1)} %)")
            assertEquals(name, p.decay, wet, p.decay * 0.1)
            assertEquals(name, p.decay, raw, p.decay * 0.1)
        }
    }

    @Test fun tailIsDenseSmoothAndWide() {
        val fs = 48000
        println("Per setting at 48 kHz. Echo density (Abel and Huang, 20 ms window, mean of the 4 side to side responses, 1 = like noise) at ms after the pre-delay;")
        println("tail: 1/3 octave smoothed spectrum of the decay compensated tail (0.25 to 0.75 of the decay, before the cuts, 200 Hz to 5 kHz): largest narrow peak over it, flatness of the ratio, its sd;")
        println("corr: left against right after 50 ms (centred impulse, with the cuts), and the largest within +-1 ms.")
        val times = listOf(5, 10, 20, 30, 50, 75, 100, 150, 200, 300)
        for ((name, p) in settings) {
            val len = p.decay * 1.4 + 0.3
            val (ll, lr) = ir(fs, p, len, 1f, 0f, filters = false)
            val (rl, rr) = ir(fs, p, len, 0f, 1f, filters = false)
            val (cl, cr) = ir(fs, p, len, sqrt(0.5f), sqrt(0.5f), filters = true)
            val (rawL, rawR) = ir(fs, p, len, sqrt(0.5f), sqrt(0.5f), filters = false)
            val dens = times.map { ms -> listOf(ll, lr, rl, rr).map { Acoustics.echoDensity(it, fs, p.preDelay + ms / 1000.0) }.average() }
            val seg = 4096
            val spec = Acoustics.tailSpectrum(rawL, rawR, fs, 0.25 * p.decay, 0.75 * p.decay, p.decay, seg)
            val tail = Acoustics.tail(spec, fs, seg, 200.0, 5000.0)
            val corr = Acoustics.correlation(cl, cr, fs, p.preDelay + 0.05, len)
            val corrMax = Acoustics.maxCorrelation(cl, cr, fs, p.preDelay + 0.05, len)
            val cen = listOf(0.05, 0.25, 0.5).map { Acoustics.centroid(cl, cr, fs, p.preDelay + it * p.decay, p.preDelay + it * p.decay + 0.1).roundToInt() }
            val flutter = Acoustics.flutter(rawL, fs, 0.25 * p.decay, 0.75 * p.decay, p.decay)
            val bands = listOf(250.0, 1000.0, 4000.0).map { hz -> Acoustics.rt60(band(rawL, fs, hz), band(rawR, fs, hz), fs) }
            println("$name: RT60 ${f(Acoustics.rt60(cl, cr, fs))} s (octaves 250 Hz ${f(bands[0])}, 1 kHz ${f(bands[1])}, 4 kHz ${f(bands[2])} s)")
            println("   density " + times.zip(dens).joinToString(" ") { (t, d) -> "$t:${f(d)}" })
            println("   tail peak ${f(tail.peakDb)} dB at ${tail.peakHz.roundToInt()} Hz, flatness ${f(tail.flatness, 3)}, sd ${f(tail.roughDb)} dB; corr ${f(corr, 3)}, within 1 ms ${f(corrMax, 3)}; centroid with cuts at 5/25/50 % of the decay ${cen.joinToString("/")} Hz")
            println("   flutter: largest autocorrelation of the late tail at 5 to 150 ms ${f(flutter.first, 3)} at ${f(flutter.second * 1000, 1)} ms")
            assertTrue("$name density at 100 ms", dens[times.indexOf(100)] > 0.85)
            assertTrue("$name density at 50 ms", dens[times.indexOf(50)] > 0.75)
            assertTrue("$name tail peak", tail.peakDb < 4.5)
            assertTrue("$name tail flatness", tail.flatness > 0.95)
            assertTrue("$name correlation", abs(corr) < 0.1 && corrMax < 0.15)
            assertTrue("$name flutter", flutter.first < 0.1)
        }
        // The desktop's noise IR, measured the same way: an ideal smooth tail to compare against.
        for (decay in listOf(1.6, 2.5)) {
            val (l, r) = Acoustics.desktopPlate(fs, decay)
            val seg = 4096
            val tail = Acoustics.tail(Acoustics.tailSpectrum(l, r, fs, 0.25 * decay, 0.75 * decay, decay, seg), fs, seg, 200.0, 5000.0)
            val flutter = Acoustics.flutter(l, fs, 0.25 * decay, 0.75 * decay, decay)
            println("desktop noise IR $decay s (reference): flutter ${f(flutter.first, 3)}, RT60 ${f(Acoustics.rt60(l, r, fs))} s, tail peak ${f(tail.peakDb)} dB, flatness ${f(tail.flatness, 3)}, sd ${f(tail.roughDb)} dB, corr ${f(Acoustics.correlation(l, r, fs, 0.06, decay), 3)}")
        }
    }

    /** About an octave around `hz` (two second order high and low passes). */
    private fun band(x: FloatArray, fs: Int, hz: Double): FloatArray {
        val a = Biquad(); val b = Biquad(); val c = Biquad(); val d = Biquad()
        a.highpass(fs.toDouble(), hz / 1.414, 0.0); b.highpass(fs.toDouble(), hz / 1.414, 0.0)
        c.lowpass(fs.toDouble(), hz * 1.414, 0.0); d.lowpass(fs.toDouble(), hz * 1.414, 0.0)
        return FloatArray(x.size) { d.process(c.process(b.process(a.process(x[it], 0), 0), 0), 0) }
    }

    @Test fun quietAfterTheTail() {
        val fs = 48000
        val plate = Plate(fs)
        plate.set(Plate.Params.crossfade("strong"))
        assertTrue(plate.quiet)
        val n = 480
        val a = FloatArray(n); val b = FloatArray(n); val x = FloatArray(n); val y = FloatArray(n)
        a[0] = 0.9f; b[0] = 0.9f
        plate.process(a, b, x, y, n)
        a[0] = 0f; b[0] = 0f
        assertFalse(plate.quiet)
        var blocks = 0
        val peaks = ArrayList<Float>()
        while (!plate.quiet) {
            plate.process(a, b, x, y, n); blocks++
            peaks.add(max(Signals.peak(x), Signals.peak(y)))
            assertTrue("never quiet", blocks < 1000)
        }
        // The response starts near -43 dBFS (the energy spread over seconds), so -100 dBFS comes
        // about 57 dB later; then the network is swept once more to be sure.
        val s = blocks * n / fs.toDouble()
        val late = peaks.takeLast(fs / 4 / n).max()
        println("quiet ${f(s)} s after an impulse of 0.9 (decay 2.5 s, loudest at ${f(20 * kotlin.math.log10(peaks.max().toDouble()))} dBFS, last 0.25 s at ${f(20 * kotlin.math.log10(late.toDouble()))} dBFS)")
        assertTrue(s in 2.5..6.0)
        assertTrue(late < 2e-5f)
        plate.process(a, b, x, y, n)
        for (i in 0 until n) { assertEquals(0f, x[i], 0f); assertEquals(0f, y[i], 0f) }
        // Clear silences at once.
        a[0] = 0.9f
        plate.process(a, b, x, y, n)
        assertFalse(plate.quiet)
        plate.clear()
        assertTrue(plate.quiet)
    }

    @Test fun noSubnormalsInALongSilence() {
        val fs = 44100
        val plate = Plate(fs)
        plate.set(Plate.Params.space(1.0))
        val n = 441
        val a = FloatArray(n); val b = FloatArray(n); val x = FloatArray(n); val y = FloatArray(n)
        a[0] = 1f
        var bad = 0
        // 40 s straight through the network (run, not process, so the quiet shortcut does not hide it).
        repeat(4000) {
            plate.run(a, b, x, y, n, filters = true)
            a[0] = 0f
            for (i in 0 until n) for (v in floatArrayOf(x[i], y[i])) if (v != 0f && abs(v) < java.lang.Float.MIN_NORMAL) bad++
        }
        assertEquals(0, bad)
    }

    @Test fun changesWhileRingingDoNotClick() {
        val fs = 48000
        val plate = Plate(fs)
        plate.set(Plate.Params.crossfade("subtle"))
        val rnd = Random(3)
        val n = fs * 2
        val outL = FloatArray(n); val outR = FloatArray(n)
        val blk = 64
        val a = FloatArray(blk); val b = FloatArray(blk); val x = FloatArray(blk); val y = FloatArray(blk)
        var at = 0
        while (at < n) {
            for (i in 0 until blk) { val loud = at + i < fs / 2; a[i] = if (loud) rnd.nextGaussian().toFloat() * 0.2f else 0f; b[i] = if (loud) rnd.nextGaussian().toFloat() * 0.2f else 0f }
            // At 1 s, mid-tail: everything changes at once.
            if (at == fs) plate.set(Plate.Params.space(1.0))
            plate.process(a, b, x, y, blk)
            x.copyInto(outL, at); y.copyInto(outR, at)
            at += blk
        }
        fun steps(from: Int, to: Int): Float { var m = 0f; for (i in from + 1 until to) m = max(m, max(abs(outL[i] - outL[i - 1]), abs(outR[i] - outR[i - 1]))); return m }
        fun rms(from: Int, to: Int): Double = sqrt((Acoustics.energy(outL, from, to) + Acoustics.energy(outR, from, to)) / (2 * (to - from)))
        val before = steps(fs - fs / 50, fs); val after = steps(fs, fs + fs / 50)
        println("change mid-tail: largest step ${"%.5f".format(before)} before, ${"%.5f".format(after)} after; level ${f(db(rms(fs - fs / 50, fs).let { it * it }))} / ${f(db(rms(fs, fs + fs / 50).let { it * it }))} dB")
        assertTrue(after < before * 1.6f)
    }

    @Test fun cost() {
        for (fs in intArrayOf(48000, 44100)) {
            val plate = Plate(fs)
            plate.set(Plate.Params.space(1.0))
            val n = 480
            val rnd = Random(1)
            val a = FloatArray(n) { rnd.nextGaussian().toFloat() * 0.1f }; val b = FloatArray(n) { rnd.nextGaussian().toFloat() * 0.1f }
            val x = FloatArray(n); val y = FloatArray(n)
            repeat(4000) { plate.process(a, b, x, y, n) }
            var best = Double.MAX_VALUE
            repeat(5) {
                val t0 = System.nanoTime()
                repeat(2000) { plate.process(a, b, x, y, n) }
                best = min(best, (System.nanoTime() - t0).toDouble() / (2000 * n))
            }
            val t0 = System.nanoTime(); Plate.calibration(fs + 1); val cal = (System.nanoTime() - t0) / 1e6
            println("cost at $fs Hz: ${f(best, 1)} ns per stereo frame (best of 5 after warmup), ${f(best * fs / 1e7, 2)} % of this core; calibrating a new rate ${f(cal, 1)} ms")
            assertTrue(best < 2000)
        }
    }
}
