package app.still.music.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Room acoustics measures for the reverb tests: decay time (Schroeder), echo
 * density (Abel and Huang), tail spectrum, interaural correlation. Plain
 * arrays, double sums.
 */
object Acoustics {
    fun energy(x: FloatArray, from: Int = 0, to: Int = x.size): Double { var e = 0.0; for (i in from until to) e += x[i].toDouble() * x[i]; return e }

    fun db(p: Double) = 10 * log10(max(p, 1e-30))

    /**
     * RT60 from the Schroeder backward integral of both channels' energy: a
     * straight line fitted from -5 to -35 dB (T30), extrapolated to 60 dB.
     */
    fun rt60(l: FloatArray, r: FloatArray, fs: Int, from: Double = -5.0, to: Double = -35.0): Double {
        val n = l.size
        val edc = DoubleArray(n)
        var acc = 0.0
        for (i in n - 1 downTo 0) { acc += l[i].toDouble() * l[i] + r[i].toDouble() * r[i]; edc[i] = acc }
        val top = edc[0]
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0; var k = 0
        for (i in 0 until n) {
            val d = 10 * log10(edc[i] / top)
            if (d > from) continue
            if (d < to) break
            val t = i.toDouble() / fs
            sx += t; sy += d; sxx += t * t; sxy += t * d; k++
        }
        val slope = (k * sxy - sx * sy) / (k * sxx - sx * sx)
        return -60 / slope
    }

    /**
     * Abel and Huang's normalized echo density at time `t` (s): the share of
     * samples in a 20 ms Hann window further than one standard deviation from
     * zero, over what Gaussian noise gives (erfc(1 / sqrt 2) = 0.3173). About 1
     * once the response sounds like noise, far under 1 for separate echoes.
     */
    fun echoDensity(x: FloatArray, fs: Int, t: Double, win: Double = 0.02): Double {
        val half = (win * fs / 2).toInt()
        val c = (t * fs).toInt()
        var wsum = 0.0; var e = 0.0
        for (i in -half..half) {
            val j = c + i
            if (j < 0 || j >= x.size) continue
            val w = 0.5 + 0.5 * cos(PI * i / half)
            wsum += w; e += w * x[j] * x[j]
        }
        val sd = sqrt(e / wsum)
        var out = 0.0
        for (i in -half..half) {
            val j = c + i
            if (j < 0 || j >= x.size) continue
            val w = 0.5 + 0.5 * cos(PI * i / half)
            if (abs(x[j]) > sd) out += w
        }
        return out / wsum / 0.3173105
    }

    /** Correlation of the two sides over [from, to) seconds, at lag 0. */
    fun correlation(l: FloatArray, r: FloatArray, fs: Int, from: Double, to: Double): Double {
        val a = (from * fs).toInt(); val b = min((to * fs).toInt(), l.size)
        var lr = 0.0; var ll = 0.0; var rr = 0.0
        for (i in a until b) { lr += l[i].toDouble() * r[i]; ll += l[i].toDouble() * l[i]; rr += r[i].toDouble() * r[i] }
        return lr / sqrt(ll * rr)
    }

    /** The largest |correlation| within +-1 ms (an echo of one side in the other would show here). */
    fun maxCorrelation(l: FloatArray, r: FloatArray, fs: Int, from: Double, to: Double): Double {
        val a = (from * fs).toInt(); val b = min((to * fs).toInt(), l.size)
        val lag = fs / 1000
        var best = 0.0
        for (k in -lag..lag) {
            var lr = 0.0; var ll = 0.0; var rr = 0.0
            for (i in a until b) { val j = i + k; if (j < 0 || j >= l.size) continue; lr += l[i].toDouble() * r[j]; ll += l[i].toDouble() * l[i]; rr += r[j].toDouble() * r[j] }
            best = max(best, abs(lr / sqrt(ll * rr)))
        }
        return best
    }

    /**
     * Flutter: the largest |autocorrelation| of the decay compensated tail over
     * [from, to) seconds at lags from 5 to 150 ms (a loop that comes round audibly
     * shows here), and its lag in seconds. Noise gives about 3 / sqrt(samples).
     */
    fun flutter(x: FloatArray, fs: Int, from: Double, to: Double, decay: Double): Pair<Double, Double> {
        val a = (from * fs).toInt(); val b = min((to * fs).toInt(), x.size)
        val y = DoubleArray(b - a) { x[a + it] * exp(6.91 * (a + it).toDouble() / fs / decay) }
        val e = y.sumOf { it * it }
        var best = 0.0; var at = 0.0
        for (lag in (0.005 * fs).toInt()..(0.15 * fs).toInt()) {
            var s = 0.0
            for (i in 0 until y.size - lag) s += y[i] * y[i + lag]
            val r = abs(s / e)
            if (r > best) { best = r; at = lag.toDouble() / fs }
        }
        return best to at
    }

    /** In-place radix 2 FFT. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Welch power spectrum (Hann, 50 % overlap) of both sides over [from, to)
     * seconds, with the decay taken out first (times exp(6.91 t / decay)) so the
     * late tail is one steady noise. Bin k is k * fs / seg Hz.
     */
    fun tailSpectrum(l: FloatArray, r: FloatArray, fs: Int, from: Double, to: Double, decay: Double, seg: Int = 4096): DoubleArray {
        val a = (from * fs).toInt(); val b = min((to * fs).toInt(), l.size)
        val p = DoubleArray(seg / 2 + 1)
        val re = DoubleArray(seg); val im = DoubleArray(seg)
        var s = a
        var count = 0
        while (s + seg <= b) {
            for (x in arrayOf(l, r)) {
                for (i in 0 until seg) {
                    val t = (s + i).toDouble() / fs
                    val w = 0.5 - 0.5 * cos(2 * PI * i / seg)
                    re[i] = x[s + i] * w * exp(6.91 * t / decay); im[i] = 0.0
                }
                fft(re, im)
                for (k in p.indices) p[k] += re[k] * re[k] + im[k] * im[k]
                count++
            }
            s += seg / 2
        }
        for (k in p.indices) p[k] /= count
        return p
    }

    /** The spectrum smoothed over a third of an octave (power mean). */
    fun smooth(p: DoubleArray, frac: Double = 1.0 / 3): DoubleArray {
        val out = DoubleArray(p.size)
        val f = 2.0.pow(frac / 2)
        for (k in 1 until p.size) {
            val lo = max(1, (k / f).toInt()); val hi = min(p.size - 1, (k * f).toInt() + 1)
            var s = 0.0
            for (j in lo..hi) s += p[j]
            out[k] = s / (hi - lo + 1)
        }
        return out
    }

    class Tail(val peakDb: Double, val peakHz: Double, val flatness: Double, val roughDb: Double)

    /**
     * Ringing in the tail: within [lo, hi] Hz, the largest narrow peak over the
     * third octave smoothed spectrum (dB), the spectral flatness of the ratio
     * (geometric over arithmetic mean, 1 is perfectly even) and the standard
     * deviation of the ratio in dB.
     */
    fun tail(p: DoubleArray, fs: Int, seg: Int, lo: Double, hi: Double): Tail {
        val s = smooth(p)
        val a = (lo * seg / fs).toInt(); val b = (hi * seg / fs).toInt()
        var peak = -1e9; var at = 0.0; var lg = 0.0; var ar = 0.0; var d2 = 0.0; var dm = 0.0
        for (k in a..b) {
            val r = p[k] / s[k]
            val d = 10 * log10(r)
            if (d > peak) { peak = d; at = k.toDouble() * fs / seg }
            lg += ln(r); ar += r; dm += d; d2 += d * d
        }
        val n = (b - a + 1).toDouble()
        return Tail(peak, at, exp(lg / n) / (ar / n), sqrt(d2 / n - (dm / n) * (dm / n)))
    }

    /** Spectral centroid (Hz) of both sides over [from, to) seconds. */
    fun centroid(l: FloatArray, r: FloatArray, fs: Int, from: Double, to: Double, seg: Int = 4096): Double {
        val p = tailSpectrum(l, r, fs, from, to, 1e9, seg)
        var num = 0.0; var den = 0.0
        for (k in 1 until p.size) { num += p[k] * k * fs / seg; den += p[k] }
        return num / den
    }

    /**
     * The desktop's impulse response (app/chain.js plateResponse), sample for
     * sample with its seeded noise: the reference for a smooth tail.
     */
    fun desktopPlate(fs: Int, decay: Double): Pair<FloatArray, FloatArray> {
        val pre = Math.round(fs * 0.012).toInt()
        val n = pre + Math.ceil(fs * decay * 1.1).toInt()
        val out = Array(2) { FloatArray(n) }
        for (c in 0..1) {
            val d = out[c]
            var seed = if (c == 1) 0x9e3779b9.toInt() else 0x2545f491
            var lp = 0.0; var e = 0.0
            for (i in pre until n) {
                val t = (i - pre).toDouble() / fs
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val wn = (seed.toLong() and 0xffffffffL).toDouble() / 2147483648.0 - 1
                val a = exp(-2 * PI * (1500 + 7500 * exp(-t / (decay * .25))) / fs)
                lp = (1 - a) * wn + a * lp
                d[i] = (lp * exp(-6.91 * t / decay) * min(1.0, t / .006)).toFloat()
                e += d[i].toDouble() * d[i]
            }
            val k = 1 / sqrt(if (e == 0.0) 1.0 else e)
            for (i in pre until n) d[i] = (d[i] * k).toFloat()
        }
        return out[0] to out[1]
    }
}
