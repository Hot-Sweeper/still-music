package app.still.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** A song's own equalizer (adjust.js, THE EQ) in the processor: flat is untouched, each band lifts its own, changes glide. */
@RunWith(AndroidJUnit4::class)
class SongEqTest {
    private val rate = 48000
    private val sounds = HashMap<String, Adjust>()

    private fun processor(): SongSoundProcessor {
        val p = SongSoundProcessor { sounds[it] }
        p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        p.song = "s"
        return p
    }

    private fun sine(f: Double, n: Int, amp: Float = 0.25f, from: Int = 0) = FloatArray(n) { (amp * sin(2 * PI * f * (from + it) / rate)).toFloat() }

    private fun run(p: SongSoundProcessor, l: FloatArray, r: FloatArray = l): Pair<FloatArray, FloatArray> {
        val b = ByteBuffer.allocateDirect(l.size * 8).order(ByteOrder.nativeOrder())
        for (i in l.indices) { b.putFloat(l[i]); b.putFloat(r[i]) }
        b.flip()
        p.queueInput(b)
        val out = p.output
        val n = out.remaining() / 8
        val ol = FloatArray(n); val or = FloatArray(n)
        for (i in 0 until n) { ol[i] = out.getFloat(); or[i] = out.getFloat() }
        return ol to or
    }

    private fun rms(x: FloatArray, from: Int = 0) = sqrt((from until x.size).sumOf { (x[it] * x[it]).toDouble() } / (x.size - from))

    @Test fun flatIsLeftOutAndPassesEverySampleBitForBit() {
        assertTrue(Adjust(eq = Eq.clean(listOf(0f, 0f, 0f, 0f, 0f, 0f))).isDefault)
        sounds["s"] = Adjust(gain = 0f, eq = Eq.clean(listOf(0f, 0f, 0f, 0f, 0f, 0f)), at = 3)
        val p = processor()
        val x = sine(1000.0, 4800); val y = sine(220.0, 4800, 0.4f)
        val (l, r) = run(p, x, y)
        assertArrayEquals(x, l, 0f); assertArrayEquals(y, r, 0f)
        // And after an equalizer went back to flat and settled, untouched again.
        sounds["s"] = Adjust(eq = listOf(0f, 3f, 0f, -4f, 0f, 2f), at = 4)
        run(p, x, y)
        sounds["s"] = Adjust(at = 5)
        run(p, x, y)
        val (l2, r2) = run(p, x, y)
        assertArrayEquals(x, l2, 0f); assertArrayEquals(y, r2, 0f)
    }

    @Test fun aSineAtABandsCentreGainsWhatTheBandIsSetTo() {
        for ((i, f) in listOf(1 to 150.0, 2 to 400.0, 3 to 1000.0, 4 to 2400.0)) for (g in listOf(6f, -6f, 9.5f)) {
            val eq = MutableList(6) { 0f }.also { it[i] = g }
            sounds["s"] = Adjust(eq = eq, at = 1)
            val p = processor()
            val x = sine(f, rate)
            val (l, _) = run(p, x)
            val got = 20 * log10(rms(l, rate / 2) / rms(x, rate / 2))
            // The band's gain, less the headroom (60 % of a boost).
            val want = g - 0.6 * maxOf(0f, g)
            assertEquals("band $f Hz at $g dB", want, got, 0.05)
        }
    }

    @Test fun theShelvesLiftWhatLiesBeyondThem() {
        sounds["s"] = Adjust(eq = listOf(6f, 0f, 0f, 0f, 0f, 0f), at = 1)
        val low = run(processor(), sine(25.0, rate * 2)).first
        assertEquals(6 - 3.6, 20 * log10(rms(low, rate) / rms(sine(25.0, rate * 2), rate)), 0.8)
        sounds["s"] = Adjust(eq = listOf(0f, 0f, 0f, 0f, 0f, -6f), at = 1)
        val high = run(processor(), sine(20000.0, rate)).first
        assertEquals(-6.0, 20 * log10(rms(high, rate / 2) / rms(sine(20000.0, rate), rate / 2)), 0.8)
    }

    @Test fun theProcessorIsTheReference() {
        val g = floatArrayOf(4f, -2f, 1.5f, 3f, -6f, 2f)
        sounds["s"] = Adjust(eq = g.toList(), at = 1)
        val x = FloatArray(9600) { (0.3 * sin(2 * PI * 97 * it / rate) + 0.2 * sin(2 * PI * 3100 * it / rate)).toFloat() }
        val (l, _) = run(processor(), x)
        val ref = Eq.samples(x, g, rate)
        // The soft knee is above -1 dBFS; nothing here gets near it.
        for (i in x.indices) assertEquals("sample $i", ref[i], l[i], 1e-6f)
    }

    @Test fun aChangeGlidesWithoutAClick() {
        val p = processor()
        sounds["s"] = Adjust()
        val n = 4800
        run(p, sine(1000.0, n))
        sounds["s"] = Adjust(eq = listOf(0f, 0f, 0f, 12f, 0f, 0f), at = 2)
        val (l, _) = run(p, sine(1000.0, n, from = n))
        // From as it was to 12 dB (less headroom 7.2: 4.8 dB) over 50 ms, never a jump bigger than the tone's own steps allow.
        var biggest = 0f
        for (i in 1 until l.size) biggest = maxOf(biggest, abs(l[i] - l[i - 1]))
        val toneStep = (0.25 * 2 * PI * 1000 / rate * 10.0.pow(4.8 / 20)).toFloat()
        assertTrue("biggest step $biggest", biggest < toneStep * 1.2f)
        assertEquals(4.8, 20 * log10(rms(l, 2400 + 600) / (0.25 / sqrt(2.0))), 0.1)
    }

    @Test fun aBoostBringsTheSoftKnee() {
        sounds["s"] = Adjust(eq = listOf(0f, 0f, 0f, 12f, 0f, 0f), at = 2)
        val (l, _) = run(processor(), sine(1000.0, rate, amp = 0.99f))
        assertTrue(l.all { abs(it) <= 1f })
    }

    @Test fun readAndWrittenWithTheEqAndWhatThisPhoneDoesNotKnow() {
        val from = JSONObject().put("pan", 0.2).put("eq", JSONArray(listOf(3, -20, 0, 0.5, 0, 14))).put("at", 7).put("speed", 1.1)
        val a = Adjust.from(from)!!
        assertEquals(listOf(3f, -12f, 0f, 0.5f, 0f, 12f), a.eq)
        val out = a.copy(gain = -2f, at = 9).toJson(from)
        assertEquals(1.1, out.getDouble("speed"), 0.0)
        assertEquals(6, out.getJSONArray("eq").length())
        assertEquals(-12.0, out.getJSONArray("eq").getDouble(1), 0.0)
        // Back to flat: the eq leaves the song's adjust.
        assertFalse(a.copy(eq = emptyList()).toJson(from).has("eq"))
        assertTrue(Adjust.from(JSONObject().put("eq", JSONArray(listOf(1, 2))).put("at", 3))!!.eq.isEmpty())
        assertFalse(a.sounds(a.copy(eq = emptyList())))
        assertTrue(Adjust().sounds(Adjust(eq = emptyList())))
    }

    private fun Double.pow(x: Double) = Math.pow(this, x)
}
