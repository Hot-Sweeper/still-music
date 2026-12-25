package app.still.music.listen

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Song files arrive at their own rate (mostly 44.1 kHz); the models want
 * 48 kHz, as the desktop's browser makes it when it decodes (Blink's
 * SincResampler: 32 taps, Blackman window, cut off at 0.9 of the lower
 * Nyquist). Only the parts the clips need are resampled, so a long song never
 * sits in memory whole.
 */
internal object Resample {
    private const val TAPS = 32
    private const val HALF = TAPS / 2

    /** The output length the browser gives a decoded buffer of n source frames. */
    fun outLength(n: Long, from: Int, to: Int): Long = if (from == to) n else (n / (from.toDouble() / to)).toLong()

    /** Source frames needed for output frames [start, end): with the kernel's reach either side. */
    fun sourceRange(start: Long, end: Long, from: Int, to: Int): LongRange {
        if (from == to) return start until end
        val r = from.toDouble() / to
        return (floor(start * r).toLong() - HALF - 1).coerceAtLeast(0) until (ceil(end * r).toLong() + HALF + 1)
    }

    /**
     * Output frames [start, start + count) from source frames held in src,
     * which starts at source frame srcStart (frames outside it, and past
     * srcLength, are silence).
     */
    fun range(src: FloatArray, srcStart: Long, srcLength: Long, from: Int, to: Int, start: Long, count: Int): FloatArray {
        if (from == to) return FloatArray(count) { val i = start + it - srcStart; if (i in 0 until src.size && start + it < srcLength) src[i.toInt()] else 0f }
        val r = from.toDouble() / to
        val scale = 0.9 * (if (r > 1.0) 1.0 / r else 1.0)
        val out = FloatArray(count)
        for (o in 0 until count) {
            val x = (start + o) * r
            val c = floor(x).toLong()
            val frac = x - c
            var s = 0.0
            for (k in -HALF + 1..HALF) {
                val n = c + k
                if (n < 0 || n >= srcLength) continue
                val i = n - srcStart
                if (i < 0 || i >= src.size) continue
                val t = k - frac
                // Blackman over the kernel's width, sinc at the cutoff.
                val w = (t + HALF) / TAPS
                val win = 0.42 - 0.5 * cos(2 * PI * w) + 0.08 * cos(4 * PI * w)
                val arg = PI * scale * t
                val sinc = if (arg == 0.0) scale else scale * sin(arg) / arg
                s += src[i.toInt()] * win * sinc
            }
            out[o] = s.toFloat()
        }
        return out
    }

    /** Where clipsOf cuts, worked out from the 48 kHz length alone. */
    class Plan(val length: Int) {
        private val win = 480000
        val clapStarts: List<Int> = if (length <= win) listOf(0)
            else doubleArrayOf(0.2, 0.5, 0.8).map { at -> maxOf(0, minOf(length - win, floor(length * at - win / 2.0).toInt())) }.distinct()
        val clapLength = minOf(length, win)
        val egLength = minOf(length, 48000 * 30)
        val egStart = maxOf(0, minOf(length - egLength, floor(length * 0.4 - egLength / 2.0).toInt()))
        /** The 48 kHz ranges the clips are cut from. */
        val ranges: List<IntRange> get() = clapStarts.map { it until it + clapLength } + listOf(egStart until egStart + egLength)
    }

    /** Clips.of on a channel only partly at hand: the parts at 48 kHz, cut exactly as from the whole. */
    fun clips(plan: Plan, part: (IntRange) -> FloatArray): Clips {
        val clap = plan.clapStarts.map { part(it until it + plan.clapLength) }
        val ch = part(plan.egStart until plan.egStart + plan.egLength)
        val eg = FloatArray(plan.egLength / 3)
        for (i in eg.indices) { val j = i * 3; eg[i] = ((ch[j].toDouble() + ch[j + 1] + ch[j + 2]) / 3).toFloat() }
        return Clips(clap, eg)
    }
}
