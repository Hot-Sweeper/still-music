package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.roundToLong

/**
 * Auto on the phone (AutoAdjust.kt) finds what app/autoadjust.js finds:
 * test songs built from the recipes in autoadjust-fixtures.json (written by
 * android/tools/autoadjust-fixtures.mjs from the JS), the same 16 bit samples
 * here as there (checked by their checksum), the same settings out.
 */
@RunWith(AndroidJUnit4::class)
class AutoAdjustParityTest {
    private val fixtures = JSONObject(javaClass.classLoader!!.getResource("autoadjust-fixtures.json")!!.readText()).getJSONArray("cases")

    /** xorshift32 as the generator has it: a number in [-1, 1) per call. */
    private class Noise(seed: Long) {
        private var x = (seed and 0xffffffffL).let { if (it == 0L) 1L else it }
        fun next(): Double {
            x = x xor ((x shl 13) and 0xffffffffL)
            x = x xor (x ushr 17)
            x = x xor ((x shl 5) and 0xffffffffL)
            return x / 2147483648.0 - 1
        }
    }

    private fun render(c: JSONObject): Triple<FloatArray, FloatArray, Long> {
        val rate = c.getInt("rate")
        val n = Math.round(c.getDouble("secs") * rate).toInt()
        val l = DoubleArray(n); val r = DoubleArray(n)
        val parts = c.getJSONArray("parts")
        for (k in 0 until parts.length()) {
            val p = parts.getJSONObject(k)
            val rnd = if (p.has("seed")) Noise(p.getLong("seed")) else null
            for (i in 0 until n) {
                val v = when (p.getString("type")) {
                    // StrictMath: fdlibm, as V8's Math.sin.
                    "sine" -> StrictMath.sin(2 * PI * p.getDouble("f") * i / rate)
                    "noise" -> rnd!!.next()
                    else -> { val x = rnd!!.next(); if ((i.toDouble() / rate) % p.getDouble("period") < p.getDouble("on")) x else 0.0 }
                }
                l[i] += p.getDouble("l") * v; r[i] += p.getDouble("r") * v
            }
        }
        fun q(x: Double) = Math.floor(x * 32767 + 0.5).coerceIn(-32768.0, 32767.0).toInt()
        val ql = IntArray(n) { q(l[it]) }; val qr = IntArray(n) { q(r[it]) }
        var sum = 0L
        for (i in 0 until n) sum = (sum * 31 + ql[i] * 7 + qr[i]) % 2147483647L  // JS % keeps the sign, as Kotlin's does
        return Triple(FloatArray(n) { ql[it] / 32768f }, FloatArray(n) { qr[it] / 32768f }, sum)
    }

    @Test fun findsWhatTheDesktopFinds() {
        assertEquals("cases", true, fixtures.length() >= 10)
        for (k in 0 until fixtures.length()) {
            val c = fixtures.getJSONObject(k)
            val name = c.getString("name")
            val (l, r, sum) = render(c)
            assertEquals("$name: the same samples as the generator", c.getLong("sum"), sum)
            val got = AutoAdjust.analyse(l, r, c.getInt("rate"))
            val want = c.getJSONObject("want")
            assertEquals("$name pan", want.getDouble("pan"), got.pan, 0.0)
            assertEquals("$name width", want.getDouble("width"), got.width, 0.0)
            assertEquals("$name feed", want.getDouble("feed"), got.feed, 0.0)
            assertEquals("$name windows", want.getInt("windows"), got.found.windows)
            assertEquals("$name diff", want.getDouble("diff"), got.found.diff, 1e-6)
            assertEquals("$name rho", want.getDouble("rho"), got.found.rho, 1e-9)
            assertEquals("$name one", want.getDouble("one"), got.found.one, 1e-9)
            assertEquals("$name side", want.getDouble("side"), got.found.side, 1e-9)
            assertEquals("$name only", if (want.isNull("only")) null else want.getString("only"), got.found.only)
        }
    }

    @Test fun aMonoSongGivenTwiceIsLeftAlone() {
        val x = FloatArray(22050 * 2) { (0.3 * StrictMath.sin(2 * PI * 220 * it / 22050)).toFloat() }
        val got = AutoAdjust.analyse(x, x, 22050)
        assertEquals(0.0, got.pan, 0.0); assertEquals(1.0, got.width, 0.0); assertEquals(0.0, got.feed, 0.0)
    }
}
