package app.still.music.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Last in each deck's PCM chain, after the song settings, blend and space. AudioTrack
 * can be full before Home even starts watching. Keep the samples it has queued, also
 * while off screen, so the first frame back can read what is actually sounding.
 * The playback thread only downmixes and copies. The FFT runs once per visible frame.
 */
@OptIn(UnstableApi::class)
class LevelTap : BaseAudioProcessor() {
    val ring = LevelRing()
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        if (e != C.ENCODING_PCM_16BIT && e != C.ENCODING_PCM_FLOAT || inputAudioFormat.channelCount < 1) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val rate = inputAudioFormat.sampleRate
        if (rate <= 0) return
        val timeline = streamMetadata.timeline
        val uid = streamMetadata.periodUid
        val id = if (uid == null || timeline.isEmpty) null else
            timeline.getWindow(timeline.getPeriodByUid(uid, period).windowIndex, window).mediaItem.mediaId
        ring.begin(id, rate, streamMetadata.positionOffsetUs)
    }

    override fun onReset() = ring.clear()

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        ring.write(inputBuffer, inputAudioFormat.channelCount, inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
    }
}

/**
 * One writer (playback thread), one reader (display thread). Just over five seconds
 * of mono at 48 kHz. A gapless player can already be writing the next song while its
 * last one is audible. Keep both origins, keyed by song, and never reach across a seek.
 */
class LevelRing {
    private class Stream(val id: String?, val rate: Int, val startUs: Long, val first: Long) {
        @Volatile var end = first
    }

    private val pcm = FloatArray(1 shl 18)
    private val mask = pcm.lastIndex
    @Volatile private var current: Stream? = null
    @Volatile private var previous: Stream? = null
    @Volatile private var reserved = 0L

    internal fun begin(id: String?, rate: Int, startUs: Long) {
        val old = current
        if (old != null && id == old.id && rate == old.rate &&
            abs(startUs - old.startUs - (old.end - old.first) * 1_000_000L / rate) < 1000L) return
        previous = old?.takeIf { it.id != id }
        current = Stream(id, rate, startUs, reserved)
    }

    internal fun clear() { current = null; previous = null }

    internal fun write(buffer: ByteBuffer, channels: Int, float: Boolean) {
        val stream = current ?: return
        val bytes = if (float) 4 else 2
        val count = buffer.remaining() / (bytes * channels)
        var at = stream.end
        // Reserve before overwriting. Publish only once the entire block is readable.
        reserved = at + count
        var p = buffer.position()
        val gain = (if (float) 1f else 1f / 32768f) / channels
        repeat(count) {
            var sum = 0f
            repeat(channels) {
                sum += if (float) buffer.getFloat(p) else buffer.getShort(p).toFloat()
                p += bytes
            }
            pcm[at.toInt() and mask] = sum * gain
            at++
        }
        stream.end = at
    }

    /**
     * Copy the window ending at [us], oldest first. Return the sample rate or zero
     * for missing data. At the start of a stream the preceding samples are silence.
     * Only resample when two decks of different rates share the same FFT.
     */
    fun read(id: String?, us: Long, out: FloatArray, mixRate: Int = 0): Int {
        val s = current?.takeIf { it.id == id } ?: previous?.takeIf { it.id == id } ?: return 0
        if (us < s.startUs) return 0
        val end = s.first + ((us - s.startUs) * s.rate / 1e6).roundToLong()
        if (end > s.end || end <= s.first) return 0
        val rate = if (mixRate == 0) s.rate else mixRate
        val step = s.rate.toDouble() / rate
        val first = maxOf(s.first, end - kotlin.math.ceil(out.size * step).toLong())
        if (s.rate == rate) {
            val n = (end - first).toInt()
            val offset = first.toInt() and mask
            val span = minOf(n, pcm.size - offset)
            out.fill(0f, 0, out.size - n)
            pcm.copyInto(out, out.size - n, offset, offset + span)
            if (span < n) pcm.copyInto(out, out.size - n + span, 0, n - span)
        } else {
            for (i in out.indices) {
                val pos = end - (out.size - i) * step
                if (pos < first) { out[i] = 0f; continue }
                val a = pos.toLong()
                val left = pcm[a.toInt() and mask]
                val right = pcm[minOf(a + 1, end - 1).toInt() and mask]
                out[i] = left + (right - left) * (pos - a).toFloat()
            }
        }
        // A writer that lapped this read invalidates it, even mid-copy.
        return if (reserved - first <= pcm.size) rate else 0
    }
}
