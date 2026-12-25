package app.still.music.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** The reverb slider as the player runs it: bit exact at 0, glides, loudness, ring out, flushes, and a rendered beat. */
@RunWith(AndroidJUnit4::class)
class SpaceProcessorTest {
    private val fs = 48000
    @Volatile private var amount = 0f

    private fun f(x: Double, k: Int = 2) = String.format(Locale.ROOT, "%.${k}f", x)

    private fun processor(encoding: Int = C.ENCODING_PCM_16BIT, channels: Int = 2, meta: AudioProcessor.StreamMetadata = AudioProcessor.StreamMetadata.DEFAULT): SpaceProcessor {
        val p = SpaceProcessor { amount }
        val out = p.configure(AudioProcessor.AudioFormat(fs, channels, encoding))
        assertEquals(2, out.channelCount)
        p.flush(meta)
        return p
    }

    private fun buffer(l: FloatArray, r: FloatArray?, from: Int, n: Int, encoding: Int): ByteBuffer {
        val ch = if (r == null) 1 else 2
        val bytes = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val b = ByteBuffer.allocateDirect(n * ch * bytes).order(ByteOrder.nativeOrder())
        for (i in from until from + n) for (c in 0 until ch) {
            val v = if (c == 0) l[i] else r!![i]
            if (encoding == C.ENCODING_PCM_FLOAT) b.putFloat(v) else b.putShort(Math.round(v * 32768f).coerceIn(-32768, 32767).toShort())
        }
        b.flip()
        return b
    }

    /** Runs l (and r) through in buffers of `blk` frames; `each` may change the amount before every buffer. */
    private fun run(p: SpaceProcessor, l: FloatArray, r: FloatArray?, encoding: Int = C.ENCODING_PCM_16BIT, blk: Int = 1024, each: (Int) -> Unit = {}): Pair<FloatArray, FloatArray> {
        val outL = ArrayList<Float>(l.size); val outR = ArrayList<Float>(l.size)
        var at = 0
        while (at < l.size) {
            val n = minOf(blk, l.size - at)
            each(at)
            p.queueInput(buffer(l, r, at, n, encoding))
            read(p.output, encoding, outL, outR)
            at += n
        }
        return outL.toFloatArray() to outR.toFloatArray()
    }

    private fun read(out: ByteBuffer, encoding: Int, l: MutableList<Float>, r: MutableList<Float>) {
        while (out.hasRemaining()) {
            if (encoding == C.ENCODING_PCM_FLOAT) { l.add(out.getFloat()); r.add(out.getFloat()) }
            else { l.add(out.getShort() / 32768f); r.add(out.getShort() / 32768f) }
        }
    }

    private fun sine(n: Int, hz: Double, amp: Double) = FloatArray(n) { (amp * sin(2 * PI * hz * it / fs)).toFloat() }
    private fun pink(n: Int, seed: Long) = Signals.Pink(seed).let { g -> FloatArray(n) { g.next() } }
    private fun rmsDb(l: FloatArray, r: FloatArray, from: Int, to: Int) = 10 * log10((Acoustics.energy(l, from, to) + Acoustics.energy(r, from, to)) / (2.0 * (to - from)))

    @Test fun atZeroTheSoundIsCopiedBitForBit() {
        for (encoding in intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            amount = 0f
            val p = processor(encoding)
            val l = pink(fs, 1); val r = pink(fs, 2)
            for (at in 0 until fs step 4800) {
                val input = buffer(l, r, at, 4800, encoding)
                val copy = ByteArray(input.remaining()).also { input.duplicate().get(it) }
                p.queueInput(input)
                val out = p.output
                assertArrayEquals(copy, ByteArray(out.remaining()).also { out.get(it) })
            }
            assertEquals("no reverb runs at 0", 0L, p.wetFrames)
        }
        // Mono comes out on both sides, sample for sample.
        val p = processor(C.ENCODING_PCM_16BIT, channels = 1)
        val x = pink(4800, 3)
        val input = buffer(x, null, 0, 4800, C.ENCODING_PCM_16BIT)
        val copy = input.duplicate().order(ByteOrder.nativeOrder())
        p.queueInput(input)
        val out = p.output
        for (i in 0 until 4800) { val s = copy.getShort(); assertEquals(s, out.getShort()); assertEquals(s, out.getShort()) }
    }

    @Test fun backToZeroIsBitExactOnceTheTailIsGone() {
        amount = 1f
        val p = processor(C.ENCODING_PCM_FLOAT)
        val l = pink(fs * 12, 4); val r = pink(fs * 12, 5)
        // 2 s at 100 %, then 0: the space goes with the slider (its 80 ms glide), then it is a plain copy again.
        var copiedFrom = -1
        var at = 0
        val blk = 4800
        while (at < l.size) {
            if (at == 2 * fs) amount = 0f
            val input = buffer(l, r, at, blk, C.ENCODING_PCM_FLOAT)
            val copy = ByteArray(input.remaining()).also { input.duplicate().get(it) }
            val ran = p.wetFrames
            p.queueInput(input)
            val out = p.output
            val same = copy.contentEquals(ByteArray(out.remaining()).also { out.get(it) })
            if (same && p.wetFrames == ran && copiedFrom < 0) copiedFrom = at
            if (copiedFrom >= 0) { assertTrue("copy from ${copiedFrom / fs.toDouble()} s on", same); assertEquals(ran, p.wetFrames) }
            at += blk
        }
        val s = copiedFrom / fs.toDouble()
        println("back to 0 at 2 s: bit exact again from ${f(s)} s")
        // Not seconds of tail any more (December 2026): within a block or two of the glide.
        assertTrue(s > 2.0 && s < 2.3)
    }

    @Test fun glideHasNoClick() {
        // A quiet 220 Hz tone; the slider jumps from 0 to 1 and glides there. A click is a step: the
        // output may grow (the space adds to the tone) but never moves faster from one sample to the
        // next than a 220 Hz tone of its own peak level does, and nothing appears above 5 kHz.
        amount = 0f
        val p = processor(C.ENCODING_PCM_FLOAT)
        val x = sine(fs * 2, 220.0, 0.05)
        val (l, r) = run(p, x, x, C.ENCODING_PCM_FLOAT, blk = 480) { at -> if (at == fs / 2) amount = 1f }
        var own = 0f
        for (i in 1 until x.size) own = max(own, abs(x[i] - x[i - 1]))
        val from = fs / 2; val to = fs / 2 + fs / 5
        var worst = 0f; var peak = 0f
        for (i in from + 1 until to) {
            worst = max(worst, max(abs(l[i] - l[i - 1]), abs(r[i] - r[i - 1])))
            peak = max(peak, max(abs(l[i]), abs(r[i])))
        }
        val allowed = peak * 2 * sin(PI * 220 / fs).toFloat()
        // And no high frequencies: what is above 5 kHz (fourth order) during the glide, against the tone.
        val hp = Biquad().apply { highpass(fs.toDouble(), 5000.0, 0.0) }
        val hp2 = Biquad().apply { highpass(fs.toDouble(), 5000.0, 0.0) }
        var hf = 0.0
        for (i in fs / 2 - 4800 until to) { val v = hp2.process(hp.process(l[i], 0), 0); if (i >= from) hf = max(hf, abs(v).toDouble()) }
        println("glide 0 to 1 on a 220 Hz tone at -26 dBFS: largest step ${"%.5f".format(worst)}, the input's own ${"%.5f".format(own)}, a 220 Hz tone at the output's peak ${"%.5f".format(allowed)}; above 5 kHz peaks at ${f(20 * log10(hf / 0.05 + 1e-12), 1)} dB re the tone")
        assertTrue(worst <= allowed * 1.02f)
        assertTrue(hf < 0.05 * 0.001)
        // While the dry eases down and the wet has not yet arrived (the first 20 ms, the pre-delay), the input's own step holds.
        var early = 0f
        for (i in from + 1 until from + fs / 50) early = max(early, max(abs(l[i] - l[i - 1]), abs(r[i] - r[i - 1])))
        assertTrue(early <= own)
    }

    @Test fun loudnessStaysEven() {
        val n = fs * 8
        val l = pink(n, 11); val r = pink(n, 12)
        val levels = listOf(0f, 0.3f, 0.6f, 1f).map { a ->
            amount = a
            val p = processor(C.ENCODING_PCM_FLOAT)
            val (ol, or) = run(p, l, r, C.ENCODING_PCM_FLOAT)
            rmsDb(ol, or, 3 * fs, n)
        }
        val inDb = rmsDb(l, r, 3 * fs, n)
        println("pink noise in at ${f(inDb)} dBFS; out at 0/30/60/100 %: " + levels.joinToString(" / ") { f(it) } + " dBFS; dry gain at 100 % ${f(20 * log10(SpaceProcessor.dryGain(1.0).toDouble()))} dB")
        for (x in levels) assertEquals(levels[0], x, 1.0)
    }

    @Test fun ringsOutAfterTheEndOnlyWhenAsked() {
        for (ring in listOf(false, true)) {
            amount = 1f
            val p = processor(C.ENCODING_PCM_16BIT)
            p.ringOut = ring
            val l = pink(fs, 21); val r = pink(fs, 22)
            run(p, l, r)
            p.queueEndOfStream()
            val tl = ArrayList<Float>(); val tr = ArrayList<Float>()
            var calls = 0
            while (!p.isEnded) { read(p.output, C.ENCODING_PCM_16BIT, tl, tr); calls++; assertTrue("never ends", calls < 100000) }
            val s = tl.size / fs.toDouble()
            if (!ring) { assertEquals(0, tl.size); continue }
            val tailL = tl.toFloatArray(); val tailR = tr.toFloatArray()
            val first = rmsDb(tailL, tailR, 0, fs / 10); val last = rmsDb(tailL, tailR, tailL.size - fs / 10, tailL.size)
            println("ring out: ${f(s)} s of tail after the end, first 100 ms ${f(first)} dBFS, last 100 ms ${f(last)} dBFS")
            assertTrue(s > 3.0 && s < 10.0)
            assertTrue(first > -40)
            assertTrue(last < -90)
        }
    }

    @Test fun flushClearsTheTailUnlessTheStreamGoesOn() {
        amount = 1f
        val uid = Any()
        val meta = AudioProcessor.StreamMetadata.Builder().setPeriodUid(uid).setPositionOffsetUs(5_000_000L).build()
        for (goesOn in listOf(true, false)) {
            val p = processor(C.ENCODING_PCM_FLOAT, meta = meta)
            run(p, pink(fs, 31), pink(fs, 32), C.ENCODING_PCM_FLOAT)
            // 1 s later in the same song: where the input stopped, or a seek elsewhere.
            val at = if (goesOn) 6_000_000L else 30_000_000L
            p.flush(AudioProcessor.StreamMetadata.Builder().setPeriodUid(uid).setPositionOffsetUs(at).build())
            val (l, r) = run(p, FloatArray(fs / 2), FloatArray(fs / 2), C.ENCODING_PCM_FLOAT)
            val level = rmsDb(l, r, 0, l.size)
            println("flush ${if (goesOn) "where the stream stopped" else "elsewhere"}: tail after it ${f(level)} dBFS")
            if (goesOn) assertTrue(level > -40) else assertEquals(0.0, Signals.peak(l).toDouble() + Signals.peak(r), 0.0)
        }
        // Another song (another period) at the same position clears it too.
        val p = processor(C.ENCODING_PCM_FLOAT, meta = meta)
        run(p, pink(fs, 33), pink(fs, 34), C.ENCODING_PCM_FLOAT)
        p.flush(AudioProcessor.StreamMetadata.Builder().setPeriodUid(Any()).setPositionOffsetUs(6_000_000L).build())
        val (l, _) = run(p, FloatArray(fs / 4), FloatArray(fs / 4), C.ENCODING_PCM_FLOAT)
        assertEquals(0f, Signals.peak(l), 0f)
    }

    @Test fun rendersABeat() {
        // A few seconds of music at 0, 30, 60 and 100 %: peaks, and WAVs when STILL_REVERB_OUT names a folder.
        val dir = System.getenv("STILL_REVERB_OUT") ?: System.getProperty("STILL_REVERB_OUT")
        val (l, r) = Signals.music(fs, 5.1, 8.0)
        println("beat: peak in ${f(20 * log10(max(Signals.peak(l), Signals.peak(r)).toDouble()))} dBFS")
        for (a in listOf(0f, 0.3f, 0.6f, 1f)) {
            amount = a
            val p = processor(C.ENCODING_PCM_16BIT)
            val (ol, or) = run(p, l, r, C.ENCODING_PCM_16BIT, blk = 941)
            val peak = max(Signals.peak(ol), Signals.peak(or))
            var over = 0
            for (i in ol.indices) if (abs(ol[i]) > 0.891f || abs(or[i]) > 0.891f) over++
            val pct = (a * 100).toInt()
            println("beat at $pct %: peak ${f(20 * log10(peak.toDouble()))} dBFS, ${over} frames in the soft knee, music ${f(rmsDb(ol, or, 0, (5.1 * fs).toInt()))} dBFS RMS, tail after it ${f(rmsDb(ol, or, (5.3 * fs).toInt(), (5.8 * fs).toInt()))} dBFS")
            assertTrue(peak < 1f)
            if (dir != null) Signals.wav(File(dir, "beat-reverb-%03d.wav".format(pct)), ol, or, fs)
        }
    }

    @Test fun cost() {
        amount = 1f
        val p = processor(C.ENCODING_PCM_16BIT)
        val l = pink(fs, 41); val r = pink(fs, 42)
        val input = buffer(l, r, 0, 1024, C.ENCODING_PCM_16BIT)
        repeat(3000) { input.rewind(); p.queueInput(input); p.output }
        var best = Double.MAX_VALUE
        repeat(5) {
            val t0 = System.nanoTime()
            repeat(1000) { input.rewind(); p.queueInput(input); p.output }
            best = minOf(best, (System.nanoTime() - t0).toDouble() / (1000 * 1024))
        }
        amount = 0f
        val q = processor(C.ENCODING_PCM_16BIT)
        repeat(3000) { input.rewind(); q.queueInput(input); q.output }
        val t0 = System.nanoTime()
        repeat(5000) { input.rewind(); q.queueInput(input); q.output }
        val zero = (System.nanoTime() - t0).toDouble() / (5000 * 1024)
        println("SpaceProcessor at 48 kHz, 16 bit: ${f(best, 1)} ns per frame at 100 % (${f(best * fs / 1e7, 2)} % of this core), ${f(zero, 2)} ns at 0")
        assertFalse(best > 3000)
    }
}
