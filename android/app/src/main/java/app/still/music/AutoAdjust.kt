package app.still.music

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Auto (DESIGN.md, Per song sound): listens to a song once and finds the
 * balance, width and blend it needs. A line by line port of
 * app/autoadjust.js, the reference, where THE RULES are written out: the same
 * windows, filters, gates and thresholds, both channels at 22050 Hz, the same
 * float and double steps, so the same song gets the same settings on the
 * phone and the computer (AutoAdjustParityTest checks it against fixtures made
 * from the JS by android/tools/autoadjust-fixtures.mjs). Pure: no Android.
 */
object AutoAdjust {
    const val RATE = 22050
    private const val WIN = 0.1
    private const val LEVEL_CUT = 100.0
    private const val LOW_CUT = 1000.0
    private const val GATE_ABS = -60.0
    private const val GATE_REL = -20.0
    private const val MIN_WINDOWS = 10
    private const val ONE_SIDE = 25.0
    private const val PHASE = 1.5
    private const val MIN_WIDTH = 0.5
    private const val RHO_NONE = 0.6
    private const val RHO_FULL = 0.15
    private const val ONE_DB = 10.0
    private const val ONE_FULL = 0.4
    private const val MIN_FEED = 0.15
    private const val PAN_MIN = 1.0
    private const val PAN_MAX = 6.0
    private const val TINY = 1e-12

    /** What Auto found, so the sheet can say it in words (autoadjust.js `found`). */
    data class Found(val windows: Int = 0, val diff: Double = 0.0, val rho: Double = 1.0, val one: Double = 0.0, val side: Double = 0.0, val only: String? = null)
    data class Result(val pan: Double, val width: Double, val feed: Double, val found: Found)

    private fun pole(f: Double, rate: Int) = exp(-2 * Math.PI * f / rate)
    /** JS Math.round: halves go up. */
    private fun jsRound(x: Double) = floor(x + 0.5)

    /** The analysis. [l] and [r] are one length (mono: the same array twice). */
    fun analyse(l: FloatArray, r: FloatArray, rate: Int): Result {
        val len = min(l.size, r.size)
        val w = max(1, jsRound(WIN * rate).toInt())
        val nw = len / w
        val plain = { f: Found -> Result(0.0, 1.0, 0.0, f) }
        if (nw < MIN_WINDOWS) return plain(Found())
        // 1. The two filtered signals, and their sums per window.
        val hL = FloatArray(len); val hR = FloatArray(len)
        val xh = pole(LEVEL_CUT, rate); val xl = pole(LOW_CUT, rate)
        val lev = DoubleArray(nw * 3); val low = DoubleArray(nw * 3)
        var yhl = 0.0; var yhr = 0.0; var yll = 0.0; var ylr = 0.0
        for (k in 0 until nw) {
            var a = 0.0; var b = 0.0; var c = 0.0; var d = 0.0; var e = 0.0; var f = 0.0
            var i = k * w
            val end = i + w
            while (i < end) {
                val sl = l[i].toDouble(); val sr = r[i].toDouble()
                yhl = (1 - xh) * sl + xh * yhl; yhr = (1 - xh) * sr + xh * yhr
                val hl = sl - yhl; val hr = sr - yhr
                hL[i] = hl.toFloat(); hR[i] = hr.toFloat()
                a += hl * hl; b += hr * hr; c += hl * hr
                yll = (1 - xl) * sl + xl * yll; ylr = (1 - xl) * sr + xl * ylr
                d += yll * yll; e += ylr * ylr; f += yll * ylr
                i++
            }
            lev[k * 3] = a; lev[k * 3 + 1] = b; lev[k * 3 + 2] = c
            low[k * 3] = d; low[k * 3 + 1] = e; low[k * 3 + 2] = f
        }
        // 2. The windows that count.
        fun pow(k: Int) = (lev[k * 3] + lev[k * 3 + 1]) / (2 * w)
        val absGate = 10.0.pow(GATE_ABS / 10)
        var sum = 0.0; var n = 0
        for (k in 0 until nw) if (pow(k) > absGate) { sum += pow(k); n++ }
        if (n < MIN_WINDOWS) return plain(Found())
        val gate = max(absGate, (sum / n) * 10.0.pow(GATE_REL / 10))
        val keep = (0 until nw).filter { pow(it) > gate }
        if (keep.size < MIN_WINDOWS) return plain(Found(windows = keep.size))
        var LL = 0.0; var RR = 0.0; var LR = 0.0
        for (k in keep) { LL += lev[k * 3]; RR += lev[k * 3 + 1]; LR += lev[k * 3 + 2] }
        // 3. One side only.
        if (min(LL, RR) <= max(LL, RR) * 10.0.pow(-ONE_SIDE / 10)) {
            val only = if (LL > RR) "left" else "right"
            return Result(0.0, 0.0, 0.0, Found(windows = keep.size, diff = 10 * log10((LL + TINY) / (RR + TINY)), only = only))
        }
        // 4. Phase.
        val em = (LL + RR + 2 * LR) / 4; val es = (LL + RR - 2 * LR) / 4
        val side = es / max(em, TINY)
        var width = 1.0
        if (es > PHASE * em) width = max(MIN_WIDTH, floor(sqrt(max(em, 0.0) / es) * 20 + 1e-9) / 20)
        // 5. Feed.
        var we = 0.0; var wr = 0.0; var one = 0.0
        for (k in keep) {
            val ll = low[k * 3]; val rr = low[k * 3 + 1]; val lr = low[k * 3 + 2]
            val m = max(0.0, (ll + rr + 2 * lr) / 4); val s = width * width * max(0.0, (ll + rr - 2 * lr) / 4); val e = m + s
            if (e <= TINY) continue
            we += e; wr += abs(m - s)
            val ratio = (ll + TINY) / (rr + TINY)
            if (ratio >= 10.0.pow(ONE_DB / 10) || ratio <= 10.0.pow(-ONE_DB / 10)) one += e
        }
        val rho = if (we != 0.0) wr / we else 1.0
        val oneShare = if (we != 0.0) one / we else 0.0
        var feed = max((RHO_NONE - rho) / (RHO_NONE - RHO_FULL), oneShare / ONE_FULL)
        feed = jsRound(min(1.0, max(0.0, feed)) * 20) / 20
        if (feed < MIN_FEED) feed = 0.0
        // 6. Balance, on what the ears get.
        var eL = hL; var eR = hR
        if (width != 1.0) {
            val same = (1 + width) / 2; val other = (1 - width) / 2
            eL = FloatArray(len) { (same * hL[it] + other * hR[it]).toFloat() }
            eR = FloatArray(len) { (other * hL[it] + same * hR[it]).toFloat() }
        }
        if (feed != 0.0) { val (fl, fr) = feedSamples(eL, eR, feed, rate); eL = fl; eR = fr }
        var sL = 0.0; var sR = 0.0
        for (k in keep) { var i = k * w; val end = i + w; while (i < end) { sL += eL[i].toDouble() * eL[i]; sR += eR[i].toDouble() * eR[i]; i++ } }
        val diff = 10 * log10((sL + TINY) / (sR + TINY))
        var pan = 0.0
        if (abs(diff) >= PAN_MIN) pan = sign(diff) * jsRound((1 - 10.0.pow(-min(abs(diff) * (1 - feed / 2), PAN_MAX) / 20)) * 100) / 100
        return Result(pan, width, feed, Found(keep.size, diff, rho, oneShare, side, null))
    }

    /** adjust.js feedSamples in doubles (the feed amount as JS has it, not rounded to a Float). */
    internal fun feedSamples(l: FloatArray, r: FloatArray, feed: Double, fs: Int): Pair<FloatArray, FloatArray> {
        val f = min(1.0, max(0.0, feed))
        val rr = f * 10.0.pow(-Adjust.FEED_DB / 20)
        val d = ((1 + rr * rr) * (1 + rr).pow(2)).pow(-0.25)
        val lo = 1 - d; val c = rr * d
        val x = exp(-2 * Math.PI * Adjust.FEED_CUT / fs)
        val n = jsRound(Adjust.FEED_DELAY * fs).toInt()
        val len = l.size
        val oL = l.copyOf(); val oR = r.copyOf()
        if (c == 0.0) return oL to oR
        val pL = DoubleArray(len); val pR = DoubleArray(len)
        var yl = 0.0; var yr = 0.0
        for (i in 0 until len) {
            yl = (1 - x) * (c * r[i] - lo * l[i]) + x * yl
            yr = (1 - x) * (c * l[i] - lo * r[i]) + x * yr
            pL[i] = yl; pR[i] = yr
        }
        for (i in n until len) { oL[i] = (l[i] + pL[i - n]).toFloat(); oR[i] = (r[i] + pR[i - n]).toFloat() }
        return oL to oR
    }
}
