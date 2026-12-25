package app.still.music.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import app.still.music.LiveLevels
import app.still.music.tone
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * The live bars' sound side, without a phone: the desktop's analyser worked out by hand
 * (BandAnalyser) lights the right bands for pure tones and nothing for silence, the
 * follower moves exactly as app.js's does, and the tap on each deck lets every sample
 * through bit for bit while it keeps a window by song time.
 */
class LiveLevelsMathTest {
    /** Runs a sine at [hz] (amplitude [amp]) through a fresh analyser; the last levels. */
    private fun tone(hz: Double, fs: Int = 44100, amp: Double = 0.5): FloatArray {
        val a = BandAnalyser(fs)
        val pcm = FloatArray(BandAnalyser.N) { (amp * sin(2 * PI * hz * it / fs)).toFloat() }
        repeat(30) { a.analyse(pcm) }
        return a.levels.copyOf()
    }

    @Test fun theWindowFollowsFractionalFrameTimes() {
        for (rate in listOf(44100, 48000)) for (hz in listOf(60, 90, 120, 144)) {
            val ring = LevelRing()
            val block = ByteBuffer.allocate(rate * 4).order(ByteOrder.nativeOrder())
            repeat(rate) { block.putFloat((it + 1).toFloat()) }
            ring.begin(null, rate, 0)
            block.flip()
            ring.write(block, 1, true)
            val pcm = FloatArray(BandAnalyser.N)
            for (i in 1..hz) {
                assertEquals(rate, ring.read(null, i * 1_000_000L / hz, pcm))
                assertEquals(i * rate.toFloat() / hz, pcm.last(), .55f)
            }
        }
    }

    @Test fun bassLightsOnlyTheBass() {
        for (fs in listOf(44100, 48000)) {
            val v = tone(60.0, fs)
            assertTrue("bass ${v.toList()}", v[0] > 0.5f)
            assertTrue("mids ${v.toList()}", v[1] < 0.02f)
            assertTrue("highs ${v.toList()}", v[2] < 0.02f)
            // The mark's lowest bar too, and nothing above 400 Hz.
            assertTrue("mark ${v.toList()}", v[3] > 0.5f)
            for (b in 5..7) assertTrue("mark $b ${v.toList()}", v[b] < 0.02f)
        }
    }

    @Test fun oneKilohertzLightsOnlyTheMids() {
        // A pure tone fills a few of a wide band's bins, and a band is their average (as on the desktop):
        // small, but the follower measures each band against its own recent levels. The others hear nothing.
        val v = tone(1000.0)
        assertTrue("${v.toList()}", v[1] > 0.03f && v[5] > 0.03f)
        for (b in listOf(0, 2, 3, 4, 6, 7)) assertEquals("${v.toList()}", 0f, v[b], 1e-3f)
    }

    @Test fun eightKilohertzLightsOnlyTheHighs() {
        val v = tone(8000.0)
        assertTrue("${v.toList()}", v[2] > 0.005f && v[7] > 0.005f)
        for (b in listOf(0, 1, 3, 4, 5, 6)) assertEquals("${v.toList()}", 0f, v[b], 1e-3f)
    }

    @Test fun louderIsHigherOnTheDesktopsDecibelScale() {
        // -90 to -20 dB over the byte: a tone 20 dB down sits 20/70 of the scale lower in its peak bins.
        val loud = tone(1000.0, amp = 0.5)[1]
        val soft = tone(1000.0, amp = 0.05)[1]
        assertTrue("$loud $soft", loud > soft && soft > 0f)
    }

    @Test fun silenceRests() {
        val a = BandAnalyser(44100)
        a.analyse(FloatArray(BandAnalyser.N))
        assertArrayEquals(FloatArray(8), a.levels, 0f)
        // Played silence lowers the bars. Pausing restores the full mark.
        val f = LevelFollower()
        repeat(120) { f.step(a.levels) }
        for (b in 0..2) assertEquals(0f, f.now[b], 1e-3f)
        for (b in 3..7) assertTrue("${f.now.toList()}", f.now[b] < 0.01f)
        repeat(120) { f.step(null) }
        for (b in 3..7) assertEquals(1f, f.now[b], 1e-3f)
        assertTrue(!f.moving)
    }

    /** app.js vizFrame run in node on the same levels (android/tools/livebars-reference.mjs), five places. */
    @Test fun followsTheDesktopFrameForFrame() {
        val seq = floatArrayOf(0.2f, 0.8f, 0.8f, 0.1f, 0.5f, 0f, 0f, 0.9f, 0.9f, 0.9f, 0.3f, 0.6f)
        val bar = floatArrayOf(0f, 0.55f, 0.7975f, 0.68585f, 0.58983f, 0.50725f, 0.43624f, 0.74631f, 0.88584f, 0.94863f, 0.81582f, 0.7016f)
        val mark = floatArrayOf(0.86f, 0.937f, 0.97165f, 0.83562f, 0.71863f, 0.61802f, 0.5315f, 0.78918f, 0.90513f, 0.95731f, 0.95931f, 0.96236f)
        val f = LevelFollower()
        for ((n, x) in seq.withIndex()) {
            // The last two frames are paused: the bar sinks, the mark rises to stand.
            f.step(if (n < 10) FloatArray(8) { x } else null)
            assertEquals("bar at $n", bar[n], f.now[0], 2e-4f)
            assertEquals("mark at $n", mark[n], f.now[3], 2e-4f)
        }
    }

    @Test fun cadenceFollowsRefreshChangesOnlyWhileVisible() {
        LiveLevels.resetForTest()
        LiveLevels.watch(120f)
        LiveLevels.watch(120f)
        LiveLevels.frame(0)
        LiveLevels.frame(16_666_667)
        assertEquals(120, LiveLevels.analysisHz)
        LiveLevels.unwatch()
        LiveLevels.frame(33_333_333)
        LiveLevels.frame(50_000_000)
        assertEquals(60, LiveLevels.analysisHz)
        LiveLevels.unwatch()
        assertEquals(0, LiveLevels.analysisHz)
    }

    @Test fun barHeightsMapAsTheDesktopsTransform() {
        // --y = (1 - lv) * .78 down, so a bar shows .22 + .78 lv of its box; the mark scaleY(.4 + .6 lv).
        LiveLevels.resetForTest()
        for (i in 0..2) assertEquals(0.22f, LiveLevels.bar(i), 1e-6f)
        for (i in 0..4) assertEquals(1f, LiveLevels.mark(i), 1e-6f)
    }

    /* ------------------------------------------------------------ the tap */

    private fun tap(encoding: Int = C.ENCODING_PCM_16BIT, channels: Int = 2, atUs: Long = 0L): LevelTap {
        val t = LevelTap()
        t.configure(AudioProcessor.AudioFormat(44100, channels, encoding))
        t.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(atUs).build())
        return t
    }

    private fun through(t: LevelTap, bytes: ByteArray, chunk: Int = 4096): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val n = minOf(chunk, bytes.size - i)
            val b = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
            b.put(bytes, i, n).flip()
            t.queueInput(b)
            assertEquals(0, b.remaining())
            val o = t.output
            val got = ByteArray(o.remaining()); o.get(got); out.write(got)
            i += n
        }
        return out.toByteArray()
    }

    @Test fun everySampleLeavesExactlyAsItCame() {
        val rnd = Random(7)
        for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) for (ch in 1..2) {
            val frame = ch * (if (enc == C.ENCODING_PCM_FLOAT) 4 else 2)
            val bytes = ByteArray(frame * 44100 / 2)
            if (enc == C.ENCODING_PCM_FLOAT) {
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
                while (bb.hasRemaining()) bb.putFloat(rnd.nextFloat() * 2f - 1f)
            } else rnd.nextBytes(bytes)
            val t = tap(enc, ch)
            assertTrue(t.isActive)
            assertArrayEquals("enc $enc, $ch channels", bytes, through(t, bytes, chunk = frame * 1000))
        }
    }

    private fun sine16(hz: Double, seconds: Double, amp: Double = 0.5): ByteArray {
        val n = (seconds * 44100).toInt()
        val bb = ByteBuffer.allocate(n * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until n) { val s = (amp * 32767 * sin(2 * PI * hz * i / 44100)).toInt().toShort(); bb.putShort(s); bb.putShort(s) }
        return bb.array()
    }

    @Test fun openingLateReadsQueuedSamplesButNeverAFutureOrStaleWindow() {
        val t = tap(atUs = 10_000_000L)
        through(t, sine16(60.0, 1.0))
        val out = FloatArray(BandAnalyser.N)
        assertEquals(44100, t.ring.read(null, 10_500_000L, out))
        val a = BandAnalyser(44100)
        a.analyse(out)
        assertTrue(a.levels[0] > 0.5f && a.levels[1] < 0.02f)
        assertEquals(0, t.ring.read(null, 9_900_000L, out))
        assertEquals(0, t.ring.read(null, 11_050_000L, out))
    }

    @Test fun aSeekDropsOldSamplesAndWrapNeverReturnsOverwrittenAudio() {
        val t = tap(atUs = 100_000_000L)
        through(t, sine16(60.0, 1.0))
        t.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(30_000_000L).build())
        through(t, sine16(8000.0, 0.5))
        val out = FloatArray(BandAnalyser.N)
        assertEquals(44100, t.ring.read(null, 30_300_000L, out))
        val a = BandAnalyser(44100)
        a.analyse(out)
        assertTrue(a.levels[2] > 0.005f && a.levels[0] < 0.001f)
        assertEquals(0, t.ring.read(null, 100_500_000L, out))
        through(t, sine16(60.0, 6.0))
        assertEquals(0, t.ring.read(null, 30_300_000L, out))
        assertEquals(44100, t.ring.read(null, 36_300_000L, out))
    }

    @Test fun gaplessReadAheadKeepsTwoSongsAtTheSameTimeDistinct() {
        val ring = LevelRing()
        for ((id, value) in listOf("first" to 0.25f, "second" to 0.75f)) {
            ring.begin(id, 48000, 0)
            val b = ByteBuffer.allocate(4800 * 4).order(ByteOrder.nativeOrder())
            repeat(4800) { b.putFloat(value) }
            b.flip()
            ring.write(b, 1, true)
        }
        val out = FloatArray(BandAnalyser.N)
        assertEquals(48000, ring.read("first", 90000, out))
        assertEquals(.25f, out.last(), 0f)
        assertEquals(48000, ring.read("second", 90000, out))
        assertEquals(.75f, out.last(), 0f)
        assertEquals(0, ring.read("third", 90000, out))
    }

    @Test fun blendingDifferentRatesReadsTheSameTimeOnBothDecks() {
        val t = tap()
        through(t, sine16(70.0, 1.0))
        val out = FloatArray(BandAnalyser.N)
        assertEquals(48000, t.ring.read(null, 500_000L, out, 48000))
        for (i in out.indices) {
            val time = .5 - (out.size - i) / 48000.0
            assertEquals(.5 * sin(2 * PI * 70 * time), out[i].toDouble(), .001)
        }
    }

    @Test fun twoDecksMixBeforeAnalysisAndMissingAudioRests() {
        LiveLevels.resetForTest()
        var ms = 0L
        // Two equal sines of opposite polarity cancel in the mix. Taking the
        // louder deck per band, as the previous analyser did, would show a hit.
        val first = LevelRing().apply { tone(70) }
        val second = LevelRing().apply { tone(-70) }
        LiveLevels.add(LiveLevels.Source(first, { true }, { ms }))
        LiveLevels.add(LiveLevels.Source(second, { true }, { ms }))
        repeat(60) { ms += 16; LiveLevels.frame(ms * 1_000_000) }
        assertEquals(.4f, LiveLevels.mark(0), .001f)
        ms = 3000
        repeat(90) { ms += 16; LiveLevels.frame(ms * 1_000_000) }
        for (i in 0..4) assertEquals(1f, LiveLevels.mark(i), .001f)
        LiveLevels.resetForTest()
    }
}
