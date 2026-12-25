package app.still.music

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A song's own sound: the processor's math on a tone only on the left, its glides and song changes, and the sync rule. */
@RunWith(AndroidJUnit4::class)
class SongSoundTest {
    private val rate = 44100
    private val sounds = HashMap<String, Adjust>()

    private fun processor(encoding: Int = C.ENCODING_PCM_16BIT, channels: Int = 2, song: String = "s", fs: Int = rate): SongSoundProcessor {
        val p = SongSoundProcessor { sounds[it] }
        val out = p.configure(AudioProcessor.AudioFormat(fs, channels, encoding))
        assertEquals(2, out.channelCount)
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        p.song = song
        return p
    }

    /** n frames of a 1 kHz tone at `amp` on the left (and `right` times it on the right). */
    private fun tone(n: Int, amp: Float = 0.5f, right: Float = 0f, encoding: Int = C.ENCODING_PCM_16BIT, channels: Int = 2): ByteBuffer {
        val bytes = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val b = ByteBuffer.allocateDirect(n * channels * bytes).order(ByteOrder.nativeOrder())
        for (i in 0 until n) {
            val x = amp * sin(2 * PI * 1000 * i / rate).toFloat()
            for (c in 0 until channels) {
                val v = if (c == 0) x else x * right
                if (encoding == C.ENCODING_PCM_FLOAT) b.putFloat(v) else b.putShort(Math.round(v * 32768f).coerceIn(-32768, 32767).toShort())
            }
        }
        b.flip()
        return b
    }

    /** Runs a buffer through and reads it back as left and right floats. */
    private fun run(p: SongSoundProcessor, input: ByteBuffer, encoding: Int = C.ENCODING_PCM_16BIT): Pair<FloatArray, FloatArray> {
        p.queueInput(input)
        val out = p.output
        val float = encoding == C.ENCODING_PCM_FLOAT
        val n = out.remaining() / (if (float) 8 else 4)
        val l = FloatArray(n); val r = FloatArray(n)
        for (i in 0 until n) {
            if (float) { l[i] = out.getFloat(); r[i] = out.getFloat() } else { l[i] = out.getShort() / 32768f; r[i] = out.getShort() / 32768f }
        }
        return l to r
    }

    private fun rms(x: FloatArray, from: Int = 0) = sqrt(x.drop(from).sumOf { (it * it).toDouble() } / (x.size - from)).toFloat()
    private fun peak(x: FloatArray) = x.maxOf { abs(it) }
    /** Correlation sign of two channels: +1 in phase, -1 inverted. */
    private fun phase(a: FloatArray, b: FloatArray) = Math.signum(a.indices.sumOf { (a[it] * b[it]).toDouble() }).toFloat()

    private val leftRms = 0.5f / sqrt(2f)

    @Test fun defaultsPassTheSoundThroughUntouched() {
        val p = processor()
        val input = tone(4410, right = 0.3f)
        val copy = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        p.queueInput(input)
        val out = p.output
        val got = ByteArray(out.remaining()).also { out.get(it) }
        assertArrayEquals(copy, got)
    }

    @Test fun leftOnlyToneWithBalance() {
        sounds["s"] = Adjust(pan = 0.5f)
        val (l, r) = run(processor(), tone(4410))
        assertEquals(leftRms * 0.5f, rms(l), 0.002f)
        assertEquals(0f, peak(r), 0.0001f)
        sounds["s"] = Adjust(pan = 1f)
        val (l2, _) = run(processor(), tone(4410))
        assertEquals(0f, peak(l2), 0.0001f)
        // Panned left, the left side stays as it is.
        sounds["s"] = Adjust(pan = -1f)
        val (l3, r3) = run(processor(), tone(4410))
        assertEquals(leftRms, rms(l3), 0.002f)
        assertEquals(0f, peak(r3), 0.0001f)
    }

    @Test fun leftOnlyToneInMonoReachesBothEars() {
        sounds["s"] = Adjust(width = 0f)
        val (l, r) = run(processor(), tone(4410))
        assertEquals(leftRms / 2, rms(l), 0.002f)
        assertEquals(leftRms / 2, rms(r), 0.002f)
        assertEquals(1f, phase(l, r))
        for (i in l.indices) assertEquals(l[i], r[i], 0.0001f)
    }

    @Test fun leftOnlyToneSwapped() {
        sounds["s"] = Adjust(swap = true)
        val (l, r) = run(processor(), tone(4410))
        assertEquals(0f, peak(l), 0.0001f)
        assertEquals(leftRms, rms(r), 0.002f)
    }

    @Test fun leftOnlyToneTwiceAsWide() {
        // L' = M + 2S = 1.5 L, R' = M - 2S = -0.5 L.
        sounds["s"] = Adjust(width = 2f)
        val (l, r) = run(processor(), tone(4410))
        assertEquals(leftRms * 1.5f, rms(l), 0.003f)
        assertEquals(leftRms * 0.5f, rms(r), 0.002f)
        assertEquals(-1f, phase(l, r))
    }

    @Test fun gainInDecibelsAndASoftCeiling() {
        sounds["s"] = Adjust(gain = -6f)
        val (l, _) = run(processor(), tone(4410))
        assertEquals(leftRms * 10f.pow(-6f / 20f), rms(l), 0.002f)
        // +6 dB on a tone at -6 dBFS lands right at full scale: the knee keeps it under, and nothing wraps around.
        sounds["s"] = Adjust(gain = 6f)
        val (l2, _) = run(processor(), tone(4410))
        assertTrue("peak ${peak(l2)}", peak(l2) < 1f && peak(l2) > 0.93f)
        sounds["s"] = Adjust(gain = 6f, width = 2f)
        val (l3, r3) = run(processor(), tone(4410, amp = 0.9f, right = -0.9f))
        // Full scale at most (-32768 reads as exactly -1), and never wrapped around to the other sign.
        assertTrue(peak(l3) <= 1f && peak(r3) <= 1f && peak(l3) > 0.99f)
        val (inL, _) = tone(4410, amp = 0.9f, right = -0.9f).let { b -> FloatArray(4410) { b.getShort(it * 4) / 32768f } to 0 }
        for (i in l3.indices) assertTrue(l3[i] * inL[i] >= 0f)
    }

    @Test fun floatAndMonoWorkToo() {
        sounds["s"] = Adjust(pan = 0.5f, width = 0f)
        val p = processor(C.ENCODING_PCM_FLOAT)
        val (l, r) = run(p, tone(4410, encoding = C.ENCODING_PCM_FLOAT), C.ENCODING_PCM_FLOAT)
        assertEquals(leftRms / 2 * 0.5f, rms(l), 0.002f)
        assertEquals(leftRms / 2, rms(r), 0.002f)
        // A mono song leaves as stereo, so balance works on it.
        sounds["s"] = Adjust(pan = -0.5f)
        val m = processor(channels = 1)
        val (ml, mr) = run(m, tone(4410, channels = 1))
        assertEquals(leftRms, rms(ml), 0.002f)
        assertEquals(leftRms * 0.5f, rms(mr), 0.002f)
    }

    @Test fun aChangeWhilePlayingGlidesOver50ms() {
        val p = processor()
        val dc = { n: Int -> ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).apply { repeat(n) { putShort(16384); putShort(16384) }; flip() } }
        run(p, dc(4410))
        sounds["s"] = Adjust(gain = -12f)
        val (l, _) = run(p, dc(4410))
        val target = 0.5f * 10f.pow(-12f / 20f)
        val ramp = (rate * 0.05).toInt()
        // No jump at the start, a straight glide, and there at 50 ms.
        assertEquals(0.5f, l[0], 0.001f)
        var biggest = 0f
        for (i in 1 until l.size) biggest = maxOf(biggest, abs(l[i] - l[i - 1]))
        assertTrue("step $biggest", biggest < (0.5f - target) / ramp * 2 + 1f / 32768f)
        assertEquals(target, l[ramp], 0.0005f)
        assertEquals(target, l.last(), 0.0005f)
    }

    @Test fun aNewSongStartsWithItsOwnSoundOnItsFirstSample() {
        sounds["a"] = Adjust(pan = 1f)
        sounds["b"] = Adjust(swap = true)
        val p = processor(song = "a")
        run(p, tone(2000))
        // The audio sink drains and flushes its processors at each new song, with its place in the player's timeline.
        val tl = SinglePeriodTimeline(1_000_000, true, false, false, null, MediaItem.Builder().setMediaId("b").build())
        p.queueEndOfStream()
        p.flush(AudioProcessor.StreamMetadata.Builder().setTimeline(tl).setPeriodUid(tl.getUidOfPeriod(0)).build())
        assertEquals("b", p.song)
        val (l, r) = run(p, tone(2000))
        assertEquals(0f, peak(l), 0.0001f)
        assertEquals(leftRms, rms(r), 0.002f)
        // From the very first frames: the first samples of the right side carry the tone at once.
        assertEquals(0.5f * sin(2 * PI * 1000 * 3 / rate).toFloat(), r[3], 0.001f)
    }

    @Test fun matrixFollowsTheContract() {
        val rnd = java.util.Random(7)
        repeat(200) {
            val a = Adjust(pan = rnd.nextFloat() * 2 - 1, width = rnd.nextFloat() * 2, swap = rnd.nextBoolean(), gain = rnd.nextFloat() * 18 - 12)
            val l = rnd.nextFloat() * 2 - 1; val r = rnd.nextFloat() * 2 - 1
            // The contract, step by step: swap, width, (the feed, off here), balance, gain.
            var x = l; var y = r
            if (a.swap) { val t = x; x = y; y = t }
            val m = (x + y) / 2; val s = (x - y) / 2
            x = m + a.width * s; y = m - a.width * s
            x *= if (a.pan > 0) 1 - a.pan else 1f; y *= if (a.pan < 0) 1 + a.pan else 1f
            val g = 10f.pow(a.gain / 20f); x *= g; y *= g
            val k = Adjust.matrix(a)
            assertEquals(x, (k[0] * l + k[1] * r) * k[4], 1e-4f)
            assertEquals(y, (k[2] * l + k[3] * r) * k[5], 1e-4f)
        }
    }

    /** The test signal of the feed's reference values: 200 Hz and 3 kHz on the left, 450 Hz on the right. */
    private fun feedInput(fs: Int, n: Int): Pair<FloatArray, FloatArray> {
        val l = FloatArray(n) { (0.5 * sin(2 * PI * 200 * it / fs) + 0.2 * sin(2 * PI * 3000 * it / fs)).toFloat() }
        val r = FloatArray(n) { (0.3 * sin(2 * PI * 450 * it / fs)).toFloat() }
        return l to r
    }

    /** Float stereo through the processor in uneven pieces, so the feed's filter and delay carry across buffers. */
    private fun runFloat(p: SongSoundProcessor, l: FloatArray, r: FloatArray, piece: Int = 300): Pair<FloatArray, FloatArray> {
        val ol = FloatArray(l.size); val or = FloatArray(l.size)
        var at = 0
        while (at < l.size) {
            val n = minOf(piece, l.size - at)
            val b = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until n) { b.putFloat(l[at + i]); b.putFloat(r[at + i]) }
            b.flip()
            val (bl, br) = run(p, b, C.ENCODING_PCM_FLOAT)
            bl.copyInto(ol, at); br.copyInto(or, at)
            at += n
        }
        return ol to or
    }

    /** adjust.js adjustSamples, line by line (swap and width, feedSamples, balance and gain), for every sample. */
    private fun contract(l: FloatArray, r: FloatArray, a: Adjust, fs: Int): Pair<FloatArray, FloatArray> {
        val k = Adjust.matrix(a)
        val n = l.size
        val x1 = FloatArray(n) { k[0] * l[it] + k[1] * r[it] }; val y1 = FloatArray(n) { k[2] * l[it] + k[3] * r[it] }
        val (c, lo) = Adjust.feedLevels(a.feed)
        val x = exp(-2 * PI * 700 / fs); val d = Math.round(0.00025 * fs).toInt()
        val pl = DoubleArray(n); val pr = DoubleArray(n)
        var yl = 0.0; var yr = 0.0
        for (i in 0 until n) {
            yl = (1 - x) * (c * y1[i] - lo * x1[i]) + x * yl
            yr = (1 - x) * (c * x1[i] - lo * y1[i]) + x * yr
            pl[i] = yl; pr[i] = yr
        }
        val ol = FloatArray(n) { if (it >= d) (x1[it] + pl[it - d]).toFloat() else x1[it] }
        val or = FloatArray(n) { if (it >= d) (y1[it] + pr[it - d]).toFloat() else y1[it] }
        return FloatArray(n) { ol[it] * k[4] } to FloatArray(n) { or[it] * k[5] }
    }

    @Test fun blendEarsMatchesTheContract() {
        val at = intArrayOf(0, 5, 10, 11, 12, 13, 50, 100, 500, 1000, 2047)
        // Printed by app/adjust.js adjustSamples(L, R, a, fs) for this same signal (node, December 2026).
        val cases = listOf(
            Triple(44100, Adjust(pan = 0.3f, width = 1.4f, feed = 0.8f, gain = -3f), listOf(
                floatArrayOf(0.00000000f, 0.133216396f, -0.0419011824f, -0.0465215631f, -0.0306692589f, 0.00411403645f, 0.362234831f, -0.126744881f, 0.192725018f, -0.0992304608f, 0.309162706f),
                floatArrayOf(0.00000000f, 0.0463596508f, 0.158176899f, 0.171695262f, 0.181884527f, 0.188473314f, -0.0382902883f, 0.186993912f, 0.246335447f, 0.312181801f, -0.0662127733f))),
            Triple(48000, Adjust(pan = -0.2f, width = 0.6f, feed = 1f, swap = true), listOf(
                floatArrayOf(0.00000000f, 0.119676128f, 0.130934492f, 0.136299774f, 0.146769226f, 0.164673448f, 0.242062882f, 0.148866847f, -0.129709601f, 0.284756899f, 0.240637735f),
                floatArrayOf(0.00000000f, 0.173958629f, 0.0189797971f, 0.00159901625f, 0.00205894466f, 0.0214951597f, 0.431631088f, 0.176854819f, 0.246188566f, 0.342025697f, -0.0810860917f))),
        )
        for ((fs, a, want) in cases) {
            sounds["s"] = a
            val (l, r) = feedInput(fs, 2048)
            val (ol, or) = runFloat(processor(C.ENCODING_PCM_FLOAT, fs = fs), l, r)
            for ((j, i) in at.withIndex()) {
                assertEquals("L[$i] at $fs", want[0][j], ol[i], 2e-5f)
                assertEquals("R[$i] at $fs", want[1][j], or[i], 2e-5f)
            }
            // And every sample, against the contract written out here.
            val (cl, cr) = contract(l, r, a, fs)
            for (i in l.indices) { assertEquals(cl[i], ol[i], 2e-5f); assertEquals(cr[i], or[i], 2e-5f) }
        }
        // The delay is 11 frames at 44.1 kHz and 12 at 48 kHz.
        assertEquals(11, Adjust.feedDelay(44100)); assertEquals(12, Adjust.feedDelay(48000))
    }

    @Test fun aLeftOnlySongReachesTheRightEarLateAndLow() {
        sounds["s"] = Adjust(feed = 1f)
        val p = processor()
        val (l, r) = run(p, tone(4410))
        // Nothing reaches the right ear before the delay, then the left side's 1 kHz, low passed and lowered.
        for (i in 0 until 11) assertEquals(0f, r[i], 0.0001f)
        val cross = rms(r, 2000) / rms(l, 2000)
        assertTrue("cross $cross", cross > 0.1f && cross < 0.4f)
        // The own side moves little at 1 kHz (the contract: under 1.1 dB from 200 Hz up; here within 1.5 dB).
        val own = rms(l, 2000) / leftRms
        assertTrue("own $own", own > 0.84f && own < 1.19f)
    }

    @Test fun blendTurnedOffPlaysOutAndPassesThroughAgain() {
        sounds["s"] = Adjust(feed = 0.6f)
        val p = processor()
        run(p, tone(4410))
        sounds["s"] = Adjust.NONE
        // The glide, then what is still in the filter and the delay plays out, then the song is untouched again.
        run(p, tone(8820, right = 0.3f))
        val input = tone(4410, right = 0.3f)
        val copy = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        p.queueInput(input)
        val out = p.output
        assertArrayEquals(copy, ByteArray(out.remaining()).also { out.get(it) })
    }

    /* ------------------------------------------------------------ sync */

    @Test fun readAndWrittenAsTheContractSays() {
        val a = Adjust.from(JSONObject().put("pan", -0.25).put("at", 5))!!
        assertEquals(Adjust(pan = -0.25f, at = 5), a)
        // app/adjust.js cleanAdjust: clamped, unknown values are the defaults, `at` rounded to whole ms.
        assertEquals(Adjust(pan = 1f, width = 2f, gain = -12f, at = 13), Adjust.from(JSONObject().put("pan", 3).put("width", 9).put("gain", -40).put("at", 12.6)))
        assertEquals(Adjust(at = 5), Adjust.from(JSONObject().put("pan", "left").put("swap", "yes").put("at", 5)))
        // Without a valid `at` it is no adjust at all (home ignores those too).
        assertNull(Adjust.from(JSONObject().put("pan", 0.5)))
        assertNull(Adjust.from(JSONObject().put("pan", 0.5).put("at", 0)))
        assertNull(Adjust.from(JSONObject().put("pan", 0.5).put("at", "soon")))
        assertNull(Adjust.from(null))
        val o = Adjust(0.33f, 1.5f, 0.45f, true, 2.5f, 99).toJson()
        assertEquals("{\"pan\":0.33,\"width\":1.5,\"feed\":0.45,\"swap\":true,\"gain\":2.5,\"at\":99}", o.toString())
        assertEquals(Adjust(feed = 1f, at = 3), Adjust.from(JSONObject().put("feed", 3).put("at", 3)))
        // An adjust from before the feed existed has feed 0.
        assertEquals(0f, Adjust.from(JSONObject().put("pan", 0.1).put("at", 3))!!.feed)
        assertFalse(Adjust(feed = 0.05f).isDefault)
        // adjust.js plainAdjust: exactly the defaults.
        assertTrue(Adjust(at = 1).isDefault)
        assertFalse(Adjust(pan = 0.01f).isDefault)
    }

    @Test fun changesGoHomeAsTracksWithTheirAdjust() {
        val log = JSONObject().put("song1", Adjust(pan = 0.5f, at = 10).toJson())
        val tracks: JSONArray = SongSound.changes(log)
        assertEquals(1, tracks.length())
        assertEquals("song1", tracks.getJSONObject(0).getString("id"))
        assertEquals(0.5, tracks.getJSONObject(0).getJSONObject("adjust").getDouble("pan"), 1e-9)
        assertEquals(10L, tracks.getJSONObject(0).getJSONObject("adjust").getLong("at"))
        // Only a home that says it keeps `adjust` settles them; an older one answers with its other fields.
        assertTrue(SongSound.kept(JSONObject().put("fields", JSONArray(listOf("loud", "adjust")))))
        assertFalse(SongSound.kept(JSONObject().put("fields", JSONArray(listOf("loud", "feel")))))
        assertFalse(SongSound.kept(null))
    }

    @Test fun newestChangeWins() {
        val mine = Adjust(pan = 0.5f, at = 200)
        // Home's is older: this phone's stays and is still to be sent.
        val older = JSONObject().put("id", "x").put("adjust", Adjust(pan = -1f, at = 100).toJson())
        assertFalse(SongSound.merge(older, mine.toJson(), mine.toJson()))
        assertEquals(mine, Adjust.from(older.getJSONObject("adjust")))
        // Home has none yet (a home from before per song sound): this phone's stays.
        val none = JSONObject().put("id", "x")
        assertFalse(SongSound.merge(none, mine.toJson(), mine.toJson()))
        assertEquals(mine, Adjust.from(none.getJSONObject("adjust")))
        // Home's is newer (another device): it wins, and what waited here is settled.
        val newer = JSONObject().put("id", "x").put("adjust", Adjust(width = 0f, at = 300).toJson())
        assertTrue(SongSound.merge(newer, mine.toJson(), mine.toJson()))
        assertEquals(Adjust(width = 0f, at = 300), Adjust.from(newer.getJSONObject("adjust")))
        // Home has this phone's own: settled.
        val same = JSONObject().put("id", "x").put("adjust", mine.toJson())
        assertTrue(SongSound.merge(same, mine.toJson(), mine.toJson()))
        // The same time keeps what is here (adjust.js newerAdjust: only a newer one replaces).
        val tie = JSONObject().put("id", "x").put("adjust", Adjust(pan = -0.2f, at = 200).toJson())
        SongSound.merge(tie, mine.toJson(), null)
        assertEquals(mine, Adjust.from(tie.getJSONObject("adjust")))
        // A reset is a change too: all defaults with a newer time beat an older setting.
        val reset = JSONObject().put("id", "x").put("adjust", Adjust(at = 400).toJson())
        SongSound.merge(reset, mine.toJson(), null)
        assertTrue(Adjust.from(reset.getJSONObject("adjust"))!!.isDefault)
        assertEquals(Adjust.newest(Adjust(at = 1), Adjust(pan = 1f, at = 2)), Adjust(pan = 1f, at = 2))
        // This phone's newer one goes back whole, with fields it does not know.
        val stored = mine.toJson().put("later", "kept")
        val old = JSONObject().put("id", "x").put("adjust", Adjust(at = 50).toJson())
        SongSound.merge(old, stored, null)
        assertEquals("kept", old.getJSONObject("adjust").getString("later"))
    }

    @Test fun aChangeHereKeepsFieldsThisPhoneDoesNotKnow() {
        val dir = kotlin.io.path.createTempDirectory("lib").toFile()
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("sound-test-2", 0)
        val lib = Library(dir, prefs)
        val stored = JSONObject().put("pan", 0).put("width", 1).put("feed", 0.4).put("swap", false).put("gain", 0).put("at", 5).put("later", 2)
        lib.set(Snapshot(listOf(Track(JSONObject().put("id", "t1").put("title", "One").put("adjust", stored)))))
        assertEquals(0.4f, lib.now.byId["t1"]!!.adjust!!.feed)
        lib.setAdjust("t1", lib.now.byId["t1"]!!.adjust!!.copy(pan = 0.2f, at = 9))
        val sent = SongSound.changes(lib.adjustLog()).getJSONObject(0).getJSONObject("adjust")
        assertEquals(0.4, sent.getDouble("feed"), 1e-6)
        assertEquals(0.2, sent.getDouble("pan"), 1e-6)
        assertEquals(2, sent.getInt("later"))
        assertEquals(9L, sent.getLong("at"))
        assertEquals(2, lib.now.byId["t1"]!!.raw.getJSONObject("adjust").getInt("later"))
    }

    @Test fun theLibraryKeepsItAndThePlayerHearsIt() {
        val dir = kotlin.io.path.createTempDirectory("lib").toFile()
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("sound-test", 0)
        val lib = Library(dir, prefs)
        lib.set(Snapshot(listOf(Track(JSONObject().put("id", "t1").put("title", "One")))))
        lib.setAdjust("t1", Adjust(pan = -0.4f, at = 7))
        assertEquals(Adjust(pan = -0.4f, at = 7), lib.now.byId["t1"]!!.adjust)
        assertEquals(Adjust(pan = -0.4f, at = 7), SongSound.of("t1"))
        assertEquals(7L, lib.adjustLog().getJSONObject("t1").getLong("at"))
        // While a slider moves, the player hears it before it is kept.
        SongSound.live("t1", Adjust(pan = 1f))
        assertEquals(1f, SongSound.of("t1")!!.pan)
        SongSound.settle()
        assertEquals(-0.4f, SongSound.of("t1")!!.pan)
    }
}
