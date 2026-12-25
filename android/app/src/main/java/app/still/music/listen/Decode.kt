package app.still.music.listen

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * A song file to the clips the models hear (sound.js clipsOf): the left
 * channel, as the desktop's decodeAudioData gives it, at 48 kHz. Decoded
 * twice with Android's own decoders: once to know its exact length, once to
 * keep only the samples the clips are cut from.
 */
internal object Decode {
    fun clips(file: File, stop: () -> Boolean = { false }, meter: EdgeMeter? = null): Clips {
        var rate = 0
        var frames = 0L
        each(file.path, stop) { r, left, right, n ->
            rate = r
            frames += n
            meter?.push(r, left, right, n)
        }
        if (rate <= 0 || frames <= 0) throw IOException("no audio in ${file.name}")
        val plan = Resample.Plan(Resample.outLength(frames, rate, 48000).toInt())
        // The source frames each part needs, collected in one more pass.
        val need = plan.ranges.distinct().map { it to Resample.sourceRange(it.first.toLong(), it.last + 1L, rate, 48000) }
        val bufs = need.map { (_, src) -> FloatArray((src.last - src.first + 1).toInt()) }
        var at = 0L
        each(file.path, stop) { _, chunk, _, n ->
            need.forEachIndexed { k, (_, src) ->
                val from = maxOf(at, src.first); val to = minOf(at + n, src.last + 1)
                for (i in from until to) bufs[k][(i - src.first).toInt()] = chunk[(i - at).toInt()]
            }
            at += n
        }
        return Resample.clips(plan) { range ->
            val k = need.indexOfFirst { it.first == range }
            Resample.range(bufs[k], need[k].second.first, frames, rate, 48000, range.first.toLong(), range.last - range.first + 1)
        }
    }

    /**
     * Both channels of a song at [to] Hz (a mono song gives the same samples twice), for Auto
     * (AutoAdjust, 22050 Hz like the desktop). [source] is a file's path or a URL. On the way down each
     * side passes a 4th order low pass at 0.45 of the new rate (two Butterworth biquads) and is read
     * between samples in straight lines: plenty for the levels Auto measures, and quick.
     */
    fun stereo(source: String, to: Int, stop: () -> Boolean = { false }): Pair<FloatArray, FloatArray> {
        var outL = FloatArray(1 shl 20); var outR = FloatArray(1 shl 20); var count = 0
        var down: Down? = null
        each(source, stop) { rate, l, r, n ->
            val d = down?.takeIf { it.from == rate } ?: Down(rate, to).also { down = it }
            d.push(l, r, n) { a, b ->
                if (count == outL.size) { outL = outL.copyOf(count * 2); outR = outR.copyOf(count * 2) }
                outL[count] = a; outR[count] = b; count++
            }
        }
        if (count == 0) throw IOException("no audio")
        return outL.copyOf(count) to outR.copyOf(count)
    }

    /**
     * A song's loudest sample on either side (0..1 and more, as the decoder gives it), at its own rate,
     * for how far it may be turned up (Peaks). [source] is a file's path or a URL.
     */
    fun peak(source: String, stop: () -> Boolean = { false }, meter: EdgeMeter? = null): Float {
        var top = 0f
        var any = false
        each(source, stop) { rate, l, r, n ->
            any = true
            meter?.push(rate, l, r, n)
            for (i in 0 until n) { val a = abs(l[i]); val b = abs(r[i]); if (a > top) top = a; if (b > top) top = b }
        }
        if (!any) throw IOException("no audio")
        return top
    }

    /** A stream at [from] Hz to [to] Hz (see [stereo]). */
    private class Down(val from: Int, val to: Int) {
        private val step = from.toDouble() / to
        private val pass = from > to
        // b0, b1, b2, a1, a2 of each of the two biquads, and the state per side and biquad.
        private val c = DoubleArray(10)
        private val z = DoubleArray(8)
        private var pl = 0.0; private var pr = 0.0
        private var at = 0L
        private var next = 0.0

        init {
            if (pass) for ((k, q) in doubleArrayOf(0.5411961, 1.3065630).withIndex()) {
                val w0 = 2 * Math.PI * (0.45 * to) / from
                val al = kotlin.math.sin(w0) / (2 * q); val cw = kotlin.math.cos(w0); val a0 = 1 + al
                c[k * 5] = (1 - cw) / 2 / a0; c[k * 5 + 1] = (1 - cw) / a0; c[k * 5 + 2] = (1 - cw) / 2 / a0
                c[k * 5 + 3] = -2 * cw / a0; c[k * 5 + 4] = (1 - al) / a0
            }
        }

        private fun lp(x: Double, side: Int): Double {
            var v = x
            for (k in 0..1) {
                val o = k * 5; val s = side * 4 + k * 2
                val y = c[o] * v + z[s]
                z[s] = c[o + 1] * v - c[o + 3] * y + z[s + 1]
                z[s + 1] = c[o + 2] * v - c[o + 4] * y
                v = y
            }
            return v
        }

        fun push(l: FloatArray, r: FloatArray, n: Int, emit: (Float, Float) -> Unit) {
            for (i in 0 until n) {
                val xl = if (pass) lp(l[i].toDouble(), 0) else l[i].toDouble()
                val xr = if (pass) lp(r[i].toDouble(), 1) else r[i].toDouble()
                // Output samples that fall between the last source sample and this one.
                while (next <= at) {
                    val k = 1 - (at - next)
                    emit((pl + (xl - pl) * k).toFloat(), (pr + (xr - pr) * k).toFloat())
                    next += step
                }
                pl = xl; pr = xr; at++
            }
        }
    }

    /** Every decoded block of the first audio track: rate, left and right channel samples (the same for mono), frame count. */
    private fun each(source: String, stop: () -> Boolean, block: (Int, FloatArray, FloatArray, Int) -> Unit) {
        val ex = MediaExtractor()
        ex.setDataSource(source)
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?: run { ex.release(); throw IOException("no audio track") }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var float = false
            var chunk = FloatArray(0)
            var right = FloatArray(0)
            while (true) {
                if (stop()) throw IOException("stopped")
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val frames = info.size / (channels * if (float) 4 else 2)
                    if (chunk.size < frames) { chunk = FloatArray(frames); right = FloatArray(frames) }
                    val rc = if (channels > 1) 1 else 0
                    if (float) { val fb = buf.asFloatBuffer(); for (k in 0 until frames) { chunk[k] = fb.get(k * channels); right[k] = fb.get(k * channels + rc) } }
                    else { val sb = buf.asShortBuffer(); for (k in 0 until frames) { chunk[k] = sb.get(k * channels) / 32768f; right[k] = sb.get(k * channels + rc) / 32768f } }
                    if (frames > 0) block(rate, chunk, right, frames)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            ex.release()
        }
    }
}
