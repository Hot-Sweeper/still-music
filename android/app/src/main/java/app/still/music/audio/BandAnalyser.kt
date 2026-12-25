package app.still.music.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The desktop's analyser on the phone (app/chain.js and app/app.js, "the bars"): the
 * same Web Audio AnalyserNode worked out by hand, so a song moves the phone's bars as
 * it moves the computer's.
 *
 * The desktop's node: fftSize 2048, smoothingTimeConstant .5, -90 to -20 dB, fed the
 * mono sum at the end of the chain, read with getByteFrequencyData once per display
 * frame. At the same cadence here: the last 2048 mono samples
 * through a Blackman window, an FFT scaled by 1/N, each bin's magnitude smoothed with
 * the one before (.5), in dB, mapped to a byte over -90 to -20 dB as the node does,
 * then each band's bins averaged as app.js does (bins `round(lo / hz)` up to
 * `round(hi / hz)`, the first at least 1). [levels] holds the eight bands, 0..1.
 *
 * Shared by the visible drawings. Nothing is allocated after it is made.
 */
class BandAnalyser(val sampleRate: Int) {
    /** The eight bands now (0..1): three for the playing bars, five for the mark. */
    val levels = FloatArray(BANDS.size)

    private val window = FloatArray(N) { i -> (0.42 - 0.5 * cos(2 * PI * i / N) + 0.08 * cos(4 * PI * i / N)).toFloat() }
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val cosT = FloatArray(N / 2) { cos(2 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { (-sin(2 * PI * it / N)).toFloat() }
    private val rev = IntArray(N) { Integer.reverse(it) ushr (32 - BITS) }
    private val smooth = FloatArray(N / 2)
    private val bytes = IntArray(N / 2)
    private val lo = IntArray(BANDS.size)
    private val hi = IntArray(BANDS.size)
    /** Bins above this are in no band and never worked out. */
    private val top: Int

    init {
        val hz = sampleRate.toDouble() / N
        for (b in BANDS.indices) {
            val a = maxOf(1, jsRound(BANDS[b][0] / hz))
            lo[b] = minOf(a, N / 2 - 1)
            hi[b] = minOf(maxOf(a + 1, jsRound(BANDS[b][1] / hz)), N / 2).coerceAtLeast(lo[b] + 1)
        }
        top = hi.max()
    }

    /** Back to silence, as a fresh node. */
    fun reset() { smooth.fill(0f); levels.fill(0f) }

    fun analyse(pcm: FloatArray) {
        // The last N samples, oldest first, windowed, in bit reversed order for the FFT.
        for (i in 0 until N) {
            val j = rev[i]
            re[j] = pcm[i] * window[i]
            im[j] = 0f
        }
        var size = 2
        while (size <= N) {
            val half = size / 2
            val step = N / size
            var start = 0
            while (start < N) {
                var k = 0
                for (j in start until start + half) {
                    val c = cosT[k]; val s = sinT[k]
                    val l = j + half
                    val tr = re[l] * c - im[l] * s
                    val ti = re[l] * s + im[l] * c
                    re[l] = re[j] - tr; im[l] = im[j] - ti
                    re[j] += tr; im[j] += ti
                    k += step
                }
                start += size
            }
            size *= 2
        }
        val scale = 255f / (MAX_DB - MIN_DB)
        for (k in 0 until top) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k]) / N
            val m = SMOOTHING * smooth[k] + (1f - SMOOTHING) * mag
            smooth[k] = m
            bytes[k] = if (m <= 0f) 0 else floor(scale * (20f * log10(m) - MIN_DB)).toInt().coerceIn(0, 255)
        }
        for (b in BANDS.indices) {
            var sum = 0
            for (k in lo[b] until hi[b]) sum += bytes[k]
            levels[b] = sum.toFloat() / (hi[b] - lo[b]) / 255f
        }
    }

    companion object {
        const val N = 2048
        private const val BITS = 11
        const val SMOOTHING = 0.5f
        const val MIN_DB = -90f
        const val MAX_DB = -20f

        /** Bands in Hz, as app.js has them: bass, mids, highs for the playing bars, then five for the mark. */
        val BANDS = arrayOf(
            doubleArrayOf(35.0, 160.0), doubleArrayOf(250.0, 2000.0), doubleArrayOf(2500.0, 11000.0),
            doubleArrayOf(35.0, 110.0), doubleArrayOf(110.0, 400.0), doubleArrayOf(400.0, 1600.0), doubleArrayOf(1600.0, 5000.0), doubleArrayOf(5000.0, 14000.0),
        )

        /** JavaScript's Math.round (halves up). */
        private fun jsRound(x: Double) = floor(x + 0.5).toInt()
    }
}

/**
 * How the levels move the bars, app.js `vizFrame` line for line: each band against its
 * own recent average (so hits jump and gaps fall) with its recent peak as the range (so
 * quiet and loud songs both move), shaped by a power of 1.3, then followed with a quick
 * rise (.55) and a slow fall (.14). At rest the playing bars sink to nothing (three low
 * dots) and the mark stands at full height.
 *
 * vizFrame applies these coefficients once per animation frame, even at 120 Hz.
 * Only the paused mark's spring uses elapsed time.
 */
class LevelFollower {
    /** Where each band's drawing is now, 0..1 (bars 0..2, mark 3..7). */
    val now = FloatArray(BandAnalyser.BANDS.size) { if (it >= 3) 1f else 0f }
    private val peak = FloatArray(BandAnalyser.BANDS.size) { 0.25f }
    private val floor = FloatArray(BandAnalyser.BANDS.size) { 0.6f }

    private val velocity = FloatArray(now.size)

    /** True while a band is still on its way to where it is going. */
    var moving = false; private set

    /** One display frame with the levels heard now, or null when nothing plays. */
    fun step(v: FloatArray?, dt: Float = 1f / 60) {
        moving = false
        for (b in now.indices) {
            var target = if (b >= 3) 1f else 0f
            if (v != null) {
                val x = v[b]
                floor[b] = floor[b] * 0.95f + x * 0.05f
                peak[b] = maxOf(x, peak[b] * 0.985f, floor[b] + 0.06f)
                val base = floor[b] * 0.9f
                target = ((x - base) / (peak[b] - base)).coerceIn(0f, 1f).pow(1.3f)
            }
            val cur = now[b]
            if (v == null && b >= 3) {
                // Desktop pause: the mark returns to full height on a critically damped spring.
                val w = 13f
                velocity[b] += (-2 * w * velocity[b] - w * w * (cur - target)) * dt
                now[b] = cur + velocity[b] * dt
                if (abs(now[b] - target) > 0.002f || abs(velocity[b]) > 0.02f) moving = true
                else { now[b] = target; velocity[b] = 0f }
            } else {
                velocity[b] = 0f
                now[b] = cur + (target - cur) * (if (target > cur) 0.55f else 0.14f)
                if (abs(now[b] - target) > 0.002f) moving = true
            }
        }
    }

    /** Back to the very start (tests). */
    fun reset() {
        velocity.fill(0f)
        for (b in now.indices) { now[b] = if (b >= 3) 1f else 0f; peak[b] = 0.25f; floor[b] = 0.6f }
        moving = false
    }
}
