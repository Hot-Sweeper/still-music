package app.still.music.listen

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Streaming form of chain.js edgesOf and loudnessOf. Keep 100 powers per
 * second, never the whole recording, regardless of the codec's chunk size. */
internal class EdgeMeter(private val reference: Double?) {
    private var rate = 0
    private var samples = 0L
    private var until = 0L
    private var count = 0
    private var n = 0
    private var power = 0.0
    private var magnitude = 0.0
    private var powerR = 0.0
    private var magnitudeR = 0.0
    private var frames = DoubleArray(4096)
    private var active = BooleanArray(frames.size)
    private var alpha = 0.0
    private var x0 = 0.0
    private var y0 = 0.0
    private var body = 0.0
    private var x0R = 0.0
    private var y0R = 0.0
    private var bodyR = 0.0
    private var window = 0
    private var bodySamples = 0
    private val blocks = ArrayList<Double>()
    var peak = 0f
        private set

    private fun boundary() = ((count + 1L) * rate + 50) / 100

    fun push(hz: Int, left: FloatArray, right: FloatArray, size: Int) {
        if (rate == 0) {
            rate = hz
            until = boundary()
            alpha = exp(-2 * Math.PI * 100 / rate)
            window = (rate * .4).toInt()
        }
        // A sample rate change makes these timestamps unusable. Let playback
        // continue with the normal fallback rather than saving a wrong trim.
        if (rate != hz || hz < 100) { rate = -1; return }
        for (i in 0 until size) {
            val x = left[i].toDouble()
            val r = right[i].toDouble()
            peak = maxOf(peak, abs(left[i]), abs(right[i]))
            if (reference == null) {
                val y = alpha * (y0 + x - x0)
                x0 = x
                y0 = y
                body += y * y
                val yr = alpha * (y0R + r - x0R)
                x0R = r
                y0R = yr
                bodyR += yr * yr
                if (++bodySamples == window) {
                    val level = maxOf(body, bodyR) / window
                    if (level > 1e-7) blocks.add(level)
                    bodyR = 0.0
                    body = 0.0
                    bodySamples = 0
                }
            }
            power += x * x
            magnitude += abs(x)
            powerR += r * r
            magnitudeR += abs(r)
            n++
            if (++samples == until) closeFrame()
        }
    }

    private fun closeFrame() {
        if (count == frames.size) {
            frames = frames.copyOf(count * 2)
            active = active.copyOf(count * 2)
        }
        // The louder side of each frame preserves hard-panned pickups
        // and tails, even on a recording with opposite stereo phases.
        frames[count] = maxOf(power, powerR) / n
        active[count] = if (power >= powerR) magnitude * magnitude >= power * n * .05
            else magnitudeR * magnitudeR >= powerR * n * .05
        powerR = 0.0
        magnitudeR = 0.0
        count++
        until = boundary()
        n = 0
        power = 0.0
        magnitude = 0.0
    }

    private fun db(p: Double) = 10 * log10(maxOf(1e-12, p))
    private fun loudness(): Double? {
        if (blocks.isEmpty()) return null
        val gate = blocks.average() / 10
        return floor(db(blocks.filter { it > gate }.average()) * 10 + .5) / 10
    }

    // A conservative fallback for tracks with no synced beat grid. Search
    // recurring attacks on the 10 ms power trace, then fit period and phase
    // together. A loose performance is better served by the envelopes alone.
    data class Grid(val bpm: Double, val beat: Double, val pulse: Double)

    private fun grid(start: Int, end: Int): Grid? {
        val n = end - start
        if (n !in 800..36000) return null
        val onset = DoubleArray(n)
        var energy = 0.0
        for (i in 1 until n) {
            val rise = db(frames[start+i]) - maxOf(-60.0, db(frames[start+i-1]))
            onset[i] = (rise - 3).coerceIn(0.0, 24.0)
            energy += onset[i] * onset[i]
        }
        if (energy < 64) return null
        fun correlation(lag: Int): Double {
            var sum = 0.0
            for (i in lag until n) sum += onset[i] * onset[i-lag]
            return sum / energy
        }
        // Prefer the fundamental over an equally convincing longer period.
        var lag = 0
        var strength = 0.0
        for (k in 30..109) {
            val value = correlation(k) + .5 * correlation(k*2)
            if (value > strength) { strength = value; lag = k }
        }
        if (strength < .36) return null
        var period = lag.toDouble()
        var phase = 0
        var best = 0.0
        fun fit(p: Double) {
            val bins = DoubleArray(Math.ceil(p).toInt())
            var x = 0.0
            for (i in 0 until n) {
                bins[x.toInt().coerceAtMost(bins.lastIndex)] += onset[i]
                x += 1
                if (x >= p) x -= p
            }
            for (k in bins.indices) {
                val score = bins[k] + .5 * (bins[(k+1)%bins.size] + bins[(k+bins.lastIndex)%bins.size])
                if (score > best) { best = score; phase = k; period = p }
            }
        }
        for (k in -40..40) fit(lag + k * .02)
        val coarse = period
        for (k in -10..10) fit(coarse + k * .002)
        val confidence = best / onset.sum()
        if (confidence < .3) return null
        return Grid(6000 / period, (start + phase + .5) / 100, confidence)
    }

    data class Result(val loud: Double?, val start: Double, val rise: Double, val out: Double,
                      val end: Double, val last: Double, val head: DoubleArray, val tail: DoubleArray, val grid: Grid?) {
        fun json() = JSONObject().put("v", VERSION).put("in", start).put("rise", rise).put("out", out)
            .put("end", end).put("last", last).put("head", JSONArray(head.toList())).put("tail", JSONArray(tail.toList()))
            .apply { grid?.let { put("grid", JSONObject().put("bpm", it.bpm).put("beat", it.beat).put("pulse", it.pulse)) } }
    }

    fun finish(): Result? {
        if (rate < 100) return null
        if (n > 0) closeFrame()
        val loud = reference ?: loudness()
        val ref = loud ?: -20.0
        val gate = 10.0.pow((ref - 45).coerceIn(-74.0, -64.0) / 10)
        var a = -1
        var b = -1
        var previous = -3
        val sum = DoubleArray(count + 1)
        for (i in 0 until count) {
            sum[i + 1] = sum[i] + frames[i]
            if (!active[i] || frames[i] <= gate) continue
            if (i - previous <= 2) {
                if (a < 0) a = previous
                b = i
            }
            previous = i
        }
        if (a < 0) return null
        a = maxOf(0, a - 1)
        fun sec(i: Int) = minOf(samples.toDouble() / rate, i / 100.0)
        fun mean(lo: Int, hi: Int) = db((sum[hi] - sum[lo]) / (hi - lo))
        fun avg(i: Int) = mean(maxOf(a, i - 50), minOf(b + 1, i + 50))
        var out = b
        while (out > a && avg(out) < ref - 5) out--
        var rise = a
        while (rise < b && avg(rise) < ref - 8) rise++
        var last = b
        while (last > a && db(frames[last]) < ref - 12) last--
        fun env(from: Int, steps: Int) = DoubleArray(steps) { i ->
            val lo = from + 25 * i
            maxOf(-60.0, floor((mean(lo, lo + 25) - ref) * 2 + .5) / 2)
        }
        val steps = (b + 1 - a) / 25
        val tail = minOf(48, steps)
        return Result(loud, sec(a), sec(rise - a), sec(out), sec(b + 1), sec(last + 1),
            env(a, minOf(32, steps)), env(b + 1 - 25 * tail, tail), grid(a, out))
    }

    companion object {
        const val VERSION = 3

        fun needed(raw: JSONObject) = (raw.optJSONObject("edges")?.optInt("v") ?: 0) < VERSION

        /** The home wins at equal version. A replaced file starts over. */
        fun preserve(raw: JSONObject, local: JSONObject?) {
            if (local == null || !needed(raw) || needed(local) || raw.optLong("size") != local.optLong("size")) return
            raw.put("edges", local.getJSONObject("edges"))
            if (raw.isNull("loud") && !local.isNull("loud")) raw.put("loud", local.getDouble("loud"))
        }
    }
}
