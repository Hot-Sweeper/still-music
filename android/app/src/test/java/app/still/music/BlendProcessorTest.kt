package app.still.music

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import app.still.music.audio.BlendJob
import app.still.music.audio.BlendProcessor
import app.still.music.audio.FxAmount
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One deck's half of a blend (audio/BlendProcessor.kt), fed a song's samples the way the sink feeds it:
 * a sine through the old song's low pass is attenuated as the Web Audio filter would, the bass swap cuts
 * the lows, the curves are followed by song time, and outside a blend (and after the handover) every
 * sample comes out exactly as it went in.
 */
class BlendProcessorTest {
    private val fs = 44100

    private fun processor(song: String = "a", at: Double = 0.0): BlendProcessor {
        val p = BlendProcessor()
        p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
        val tl = SinglePeriodTimeline(600_000_000L, true, false, false, null, MediaItem.Builder().setMediaId(song).build())
        p.flush(AudioProcessor.StreamMetadata.Builder().setTimeline(tl).setPeriodUid(tl.getUidOfPeriod(0)).setPositionOffsetUs((at * 1e6).toLong()).build())
        return p
    }

    private fun sine(hz: Double, seconds: Double, amp: Double = 0.5, from: Int = 0): ShortArray {
        val n = (seconds * fs).toInt()
        return ShortArray(n * 2) { i -> val t = (from + i / 2) / fs.toDouble(); (amp * 32767 * sin(2 * PI * hz * t)).toInt().toShort() }
    }

    /** Runs `x` through in 1024 frame buffers; returns what came out. */
    private fun run(p: BlendProcessor, x: ShortArray): ShortArray {
        val out = ArrayList<Short>(x.size)
        var i = 0
        while (i < x.size) {
            val n = minOf(2048, x.size - i)
            val b = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            for (k in 0 until n) b.putShort(x[i + k])
            b.flip()
            p.queueInput(b)
            val o = p.output
            while (o.hasRemaining()) out += o.short
            i += n
        }
        return out.toShortArray()
    }

    private fun rmsDb(x: ShortArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += (x[i] / 32768.0).pow(2)
        return 10 * log10(s / (to - from))
    }

    private fun flat(dur: Double, g: Float = 1f) = FloatArray(10) { g }

    @Test fun withoutABlendEverySampleIsTheSame() {
        val p = processor()
        val x = sine(440.0, 1.0)
        assertArrayEquals(x, run(p, x))
    }

    @Test fun beforeTheBlendNothingChanges() {
        val p = processor()
        p.job = BlendJob(BlendJob.Role.OUT, "a", 5.0, 1.0, FloatArray(96) { 1f - it / 95f }, 3.0, null)
        val x = sine(440.0, 2.0)
        assertArrayEquals(x, run(p, x))
    }

    @Test fun anotherSongPassesTheNewDeckBy() {
        val p = processor(song = "b")
        p.job = BlendJob(BlendJob.Role.IN, "a", 0.0, 1.0, FloatArray(96) { 0f }, 1.0, null)
        val x = sine(440.0, 1.0)
        assertArrayEquals(x, run(p, x))
    }

    @Test fun afterTheHandoverTheOldDeckSoundsOnlyItsOwnSong() {
        // The old deck's queue runs on into the next song (or repeats): once its part is live, that is silent.
        var done: BlendJob? = null
        val p = BlendProcessor { done = it }
        p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
        val ta = SinglePeriodTimeline(600_000_000L, true, false, false, null, MediaItem.Builder().setMediaId("a").build())
        p.flush(AudioProcessor.StreamMetadata.Builder().setTimeline(ta).setPeriodUid(ta.getUidOfPeriod(0)).setPositionOffsetUs(30_000_000L).build())
        val job = BlendJob(BlendJob.Role.OUT, "a", 30.0, 1.0, flat(10.0), 10.0, null)
        job.live = true
        p.job = job
        run(p, sine(440.0, 0.5))
        val tl = SinglePeriodTimeline(600_000_000L, true, false, false, null, MediaItem.Builder().setMediaId("b").build())
        p.flush(AudioProcessor.StreamMetadata.Builder().setTimeline(tl).setPeriodUid(tl.getUidOfPeriod(0)).setPositionOffsetUs(0).build())
        val y = run(p, sine(440.0, 0.5))
        assertTrue(y.all { it == 0.toShort() })
        assertTrue(job.done)
        assertTrue(done === job)
    }

    @Test fun aCuedOldDeckIsSilentOverTheNextSongItReadsAhead() {
        // Before the handover the player already reads the next song for gapless: the new deck plays that one.
        val p = processor(song = "b")
        val job = BlendJob(BlendJob.Role.OUT, "a", 30.0, 1.0, flat(10.0), 10.0, null)
        p.job = job
        val y = run(p, sine(440.0, 0.5))
        assertTrue(y.all { it == 0.toShort() })
        assertTrue(p.silenced)
        assertTrue(!job.done)
    }

    @Test fun theOldSongClosesThroughItsLowPass() {
        // Subtle: from 20 kHz down to 650 Hz with a resonance of 1 dB over 4 s; a 4 kHz tone at the end sits in the stop band.
        val p = processor()
        val a = FxAmount.of("subtle")
        p.job = BlendJob(BlendJob.Role.OUT, "a", 0.0, 1.0, flat(8.0), 8.0, null, BlendJob.Fx(filter = true, reverb = false, dur = 4.0, lead = 0.0, amount = a))
        val x = sine(4000.0, 5.0)
        val y = run(p, x)
        val inDb = rmsDb(x, 2 * (4.3 * fs).toInt(), 2 * (4.9 * fs).toInt())
        val outDb = rmsDb(y, 2 * (4.3 * fs).toInt(), 2 * (4.9 * fs).toInt())
        val want = lowpassDb(4000.0, 650.0, 1.0)
        assertEquals("4 kHz through the closed low pass", want, outDb - inDb, 0.5)
        // At the start the filter is wide open: nothing heard changes.
        assertEquals(0.0, rmsDb(y, 2 * (0.05 * fs).toInt(), 2 * (0.2 * fs).toInt()) - rmsDb(x, 2 * (0.05 * fs).toInt(), 2 * (0.2 * fs).toInt()), 0.1)
    }

    @Test fun theBassSwapCutsTheOldSongsLowsOnTheBeat() {
        val p = processor()
        p.job = BlendJob(BlendJob.Role.OUT, "a", 0.0, 1.0, flat(3.0), 3.0, swap = 1.0)
        val x = sine(60.0, 3.0)
        val y = run(p, x)
        val before = rmsDb(y, 2 * (0.3 * fs).toInt(), 2 * (0.9 * fs).toInt()) - rmsDb(x, 2 * (0.3 * fs).toInt(), 2 * (0.9 * fs).toInt())
        val after = rmsDb(y, 2 * (1.5 * fs).toInt(), 2 * (2.5 * fs).toInt()) - rmsDb(x, 2 * (1.5 * fs).toInt(), 2 * (2.5 * fs).toInt())
        assertEquals(0.0, before, 0.2)
        assertEquals(highpassDb(60.0, 220.0, -3.0103), after, 0.5)
    }

    @Test fun theNewSongFollowsItsCurveByItsOwnTimeThenComesOutUntouched() {
        // A new song cued at 10 s, at speed 0.8: its curve (0 to 1 over 2 wall s) spans 1.6 song s.
        val p = processor(song = "b", at = 10.0)
        val job = BlendJob(BlendJob.Role.IN, "b", 10.0, 0.8, FloatArray(96) { it / 95f }, 2.0, null)
        job.live = true
        p.job = job
        val x = sine(440.0, 3.0, from = 10 * fs)
        val y = run(p, x)
        // Halfway through the curve (1 wall s = 0.8 song s in): gain 0.5, -6 dB.
        val mid = (0.8 * fs).toInt()
        assertEquals(-6.02, rmsDb(y, 2 * (mid - 400), 2 * (mid + 400)) - rmsDb(x, 2 * (mid - 400), 2 * (mid + 400)), 0.3)
        // After the curve, 0.1 s and the 40 ms settle: bit for bit the song.
        val after = (2.0 * 0.8 + 0.1 * 0.8 + 0.04 * 0.8 + 0.01) * fs
        val from = 2 * after.toInt()
        assertArrayEquals(x.copyOfRange(from, x.size), y.copyOfRange(from, y.size))
        assertTrue(job.done)
    }

    @Test fun theNewSongsHighPassOpensAndItsBassWaitsForTheSwap() {
        val p = processor(song = "b")
        val a = FxAmount.of("strong")
        val job = BlendJob(BlendJob.Role.IN, "b", 0.0, 1.0, flat(4.0), 4.0, swap = 2.0, fx = BlendJob.Fx(true, false, 4.0, 0.0, a))
        p.job = job
        val x = sine(80.0, 5.0)
        val y = run(p, x)
        // The incoming filter holds the lows out until the 90 ms lead into the beat.
        val before = rmsDb(y, 2 * (1.5 * fs).toInt(), 2 * (1.9 * fs).toInt()) - rmsDb(x, 2 * (1.5 * fs).toInt(), 2 * (1.9 * fs).toInt())
        val after = rmsDb(y, 2 * (3.0 * fs).toInt(), 2 * (3.9 * fs).toInt()) - rmsDb(x, 2 * (3.0 * fs).toInt(), 2 * (3.9 * fs).toInt())
        assertTrue("held out before the swap: $before dB", before < -20)
        assertEquals(0.0, after, 0.3)
    }

    @Test fun bassHasAlreadyArrivedOnTheFirstBeatAtDifferentPlaybackSpeeds() {
        for (speed in listOf(0.8, 1.0, 1.25)) {
            val p = processor(song = "b")
            val fx = BlendJob.Fx(true, false, 4.0, 0.0, FxAmount.of("strong"))
            p.job = BlendJob(BlendJob.Role.IN, "b", 0.0, speed, flat(4.0), 4.0, swap = 1.0, fx = fx)
            val x = sine(80.0, 1.6)
            val y = run(p, x)
            val start = 2 * (speed * fs).toInt()
            val end = start + 2 * (fs / 80) // first cycle
            assertEquals("attack at speed $speed", 0.0, rmsDb(y, start, end) - rmsDb(x, start, end), 0.75)
        }
    }

    @Test fun interruptedIncomingFilterReturnsToDryEvenAfterItHasStarted() {
        val p = processor(song = "b")
        val fx = BlendJob.Fx(true, false, 4.0, 0.0, FxAmount.of("strong"))
        val job = BlendJob(BlendJob.Role.IN, "b", 0.0, 1.0, flat(4.0), 4.0, swap = 2.0, fx = fx)
        job.live = true
        p.job = job
        run(p, sine(80.0, 1.0))
        job.quick = true
        val x = sine(80.0, 0.2, from = fs)
        val y = run(p, x)
        val start = 2 * (0.1 * fs).toInt()
        assertArrayEquals(x.copyOfRange(start, x.size), y.copyOfRange(start, y.size))
        assertTrue(job.done)
    }

    @Test fun anInterruptionEndsTheOldSongIn40Ms() {
        val p = processor()
        val job = BlendJob(BlendJob.Role.OUT, "a", 0.0, 1.0, flat(10.0), 10.0, null)
        p.job = job
        run(p, sine(440.0, 1.0))
        job.quick = true
        val y = run(p, sine(440.0, 0.5, from = fs))
        assertTrue(rmsDb(y, 2 * (0.06 * fs).toInt(), y.size) < -90)
    }

    @Test fun aSeekToTheEndingPicksTheQuickWay() {
        val r = BlendJob.Rule(at = 194.0, end = 200.0, speed = 1.0)
        assertEquals(BlendJob.Mode.FULL, r.mode(null))
        assertEquals(BlendJob.Mode.FULL, r.mode(190.0))
        assertEquals(BlendJob.Mode.QUICK, r.mode(190.5))
        assertEquals(BlendJob.Mode.QUICK, r.mode(199.8))
        assertEquals(BlendJob.Mode.NONE, r.mode(199.95))
        // At 0.8x the 4 s are wall seconds: 3.2 song s.
        assertEquals(BlendJob.Mode.FULL, BlendJob.Rule(194.0, 200.0, 0.8).mode(190.7))
    }

    companion object {
        /** Chromium's biquad magnitude at `f` for a low pass at `fc` with Q in dB (RBJ cookbook, alpha from 10^(Q/20)). */
        fun lowpassDb(f: Double, fc: Double, qDb: Double, fs: Double = 44100.0) = biquadDb(f, fc, qDb, fs, low = true)
        fun highpassDb(f: Double, fc: Double, qDb: Double, fs: Double = 44100.0) = biquadDb(f, fc, qDb, fs, low = false)
        private fun biquadDb(f: Double, fc: Double, qDb: Double, fs: Double, low: Boolean): Double {
            val w0 = 2 * PI * fc / fs
            val alpha = sin(w0) / (2 * 10.0.pow(qDb / 20))
            val c = kotlin.math.cos(w0)
            val b0 = if (low) (1 - c) / 2 else (1 + c) / 2
            val b1 = if (low) 1 - c else -(1 + c)
            val a0 = 1 + alpha; val a1 = -2 * c; val a2 = 1 - alpha
            val w = 2 * PI * f / fs
            fun mag(re: Double, im: Double) = sqrt(re * re + im * im)
            val num = mag(b0 + b1 * kotlin.math.cos(w) + b0 * kotlin.math.cos(2 * w), -(b1 * sin(w) + b0 * sin(2 * w)))
            val den = mag(a0 + a1 * kotlin.math.cos(w) + a2 * kotlin.math.cos(2 * w), -(a1 * sin(w) + a2 * sin(2 * w)))
            return 20 * log10(num / den)
        }
    }
}
