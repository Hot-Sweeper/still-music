package app.still.music.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The reverb slider (slowed + reverb listening), one per deck: the song is
 * sent into a [Plate] and its space is mixed back under it.
 *
 * `amount` (0..1) is read at every buffer and glided to over 80 ms. It sets
 * three things together: how much is sent into the plate (the wet level),
 * how big the plate is ([Plate.Params.space]: 1.8 s up to 4 s, darker and
 * cleaner in the lows as it grows) and how far the dry song is eased down
 * (to -2 dB at 100 %), so the whole stays as loud as the song alone (pink
 * noise within about 1 dB at any setting). Wet and dry gains glide per
 * sample, so moving the slider never clicks or zips. The amount sets the
 * plate's return, not only its feed: turning it down takes the space down
 * with the slider at once, instead of letting seconds of tail ring on
 * (December 2026: the change came seconds late). At 0 nothing more is
 * fed and what was left is let go.
 *
 * At 0, once the glide and the tail are done, the input is copied to the
 * output bit for bit and the plate does not run at all.
 *
 * 16 bit and float PCM, stereo or mono; mono comes out as stereo (the same
 * samples on both sides at 0, the plate's own width above it). Anything else
 * passes by untouched (inactive).
 *
 * A flush (a seek, a new song) clears the tail, unless the stream goes on
 * exactly where it stopped (the same period, its position within 1 ms of
 * where the last input ended): then it keeps ringing. With [ringOut] the
 * tail plays on after the end of the stream (silence in) until the plate is
 * quiet, so a deck whose song ends lets its space die away; without it the
 * stream ends at once.
 */
@OptIn(UnstableApi::class)
class SpaceProcessor(private val amount: () -> Float) : BaseAudioProcessor() {
    /** Let the tail ring out after the end of the stream (read at the end, from any thread). */
    @Volatile var ringOut = false

    private var plate: Plate? = null
    private var fs = 0
    private var mono = false
    private var float = false

    // The amount now, where it goes, and the glide between.
    private var now = 0.0
    private var aim = 0.0
    private var step = 0.0
    private var left = 0
    /** The amount the plate was last set to. */
    private var setAt = -1.0
    // The gains now (per sample) at the end of the last block.
    private var feed = 0f
    private var back = 0f
    private var dry = 1f

    private var ended = false
    // Where the stream is: its period and the position (us) its input started from, and frames since.
    private var uid: Any? = null
    private var startUs = 0L
    private var frames = 0L

    private val inL = FloatArray(BLOCK)
    private val inR = FloatArray(BLOCK)
    private val sendL = FloatArray(BLOCK)
    private val sendR = FloatArray(BLOCK)
    private val wetL = FloatArray(BLOCK)
    private val wetR = FloatArray(BLOCK)
    private val dryG = FloatArray(BLOCK)

    /** Frames the plate has run (tests: nothing runs at 0). */
    internal var wetFrames = 0L; private set

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        if (e != C.ENCODING_PCM_16BIT && e != C.ENCODING_PCM_FLOAT || inputAudioFormat.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, e)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val f = inputAudioFormat
        if (f.sampleRate <= 0) return
        mono = f.channelCount == 1
        float = f.encoding == C.ENCODING_PCM_FLOAT
        val endUs = startUs + frames * 1_000_000L / maxOf(fs, 1)
        val goesOn = streamMetadata.periodUid != null && streamMetadata.periodUid == uid && f.sampleRate == fs &&
            abs(streamMetadata.positionOffsetUs - endUs) <= 1000
        if (f.sampleRate != fs || plate == null) { fs = f.sampleRate; plate = Plate(fs) }
        if (!goesOn) {
            plate!!.clear()
            // A new place: the amount is simply where the slider is, no glide.
            now = target(); aim = now; left = 0; setAt = -1.0
            feed = feedGain(now); back = backGain(now); dry = dryGain(now)
        }
        uid = streamMetadata.periodUid
        startUs = streamMetadata.positionOffsetUs
        frames = 0
        ended = false
    }

    override fun onReset() {
        plate?.clear()
        uid = null; startUs = 0; frames = 0; ended = false
        now = 0.0; aim = 0.0; left = 0; setAt = -1.0; feed = 0f; back = 0f; dry = 1f
    }

    override fun onQueueEndOfStream() { ended = true }

    override fun getOutput(): ByteBuffer {
        if (ended && !hasPendingOutput() && ringing()) tail()
        return super.getOutput()
    }

    override fun isEnded(): Boolean = super.isEnded() && !ringing()

    private fun ringing() = ended && ringOut && plate?.quiet == false

    private fun target(): Double { val a = amount(); return if (a.isNaN()) 0.0 else a.toDouble().coerceIn(0.0, 1.0) }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val start = inputBuffer.position()
        val end = inputBuffer.limit()
        if (start == end) return
        val bytes = if (float) 4 else 2
        val ch = if (mono) 1 else 2
        val n = (end - start) / (bytes * ch)
        frames += n
        val a = target()
        if (a != aim) {
            aim = a
            left = maxOf(1, (GLIDE_S * fs).roundToInt())
            step = (aim - now) / left
        }
        val out = replaceOutputBuffer(n * bytes * 2)
        val p = plate
        if (p == null || now == 0.0 && aim == 0.0 && left == 0 && (p.quiet || back == 0f)) {
            // At 0, the glide done: the input as it is. A tail nobody hears any more is let go.
            if (p != null && !p.quiet) p.clear()
            if (!mono) out.put(inputBuffer)
            else if (float) for (i in 0 until n) { val x = inputBuffer.getFloat(); out.putFloat(x); out.putFloat(x) }
            else for (i in 0 until n) { val x = inputBuffer.getShort(); out.putShort(x); out.putShort(x) }
            out.flip()
            return
        }
        var done = 0
        while (done < n) {
            val m = minOf(BLOCK, n - done)
            for (i in 0 until m) {
                val l: Float; val r: Float
                if (float) { l = inputBuffer.getFloat(); r = if (mono) l else inputBuffer.getFloat() }
                else { l = inputBuffer.getShort() / 32768f; r = if (mono) l else inputBuffer.getShort() / 32768f }
                inL[i] = l; inR[i] = r
            }
            block(p, m, out)
            done += m
        }
        inputBuffer.position(end)
        out.flip()
    }

    /** After the end of the stream: a block of the tail, silence in. */
    private fun tail() {
        val p = plate ?: return
        val out = replaceOutputBuffer(BLOCK * 8 * (if (float) 4 else 2))
        for (k in 0 until 8) { inL.fill(0f); inR.fill(0f); block(p, BLOCK, out) }
        out.flip()
    }

    /** `m` frames (at most a block) from inL and inR through the plate and the gains, onto `out`. */
    private fun block(p: Plate, m: Int, out: ByteBuffer) {
        // Where the glide is at the end of this block; the gains ramp there sample by sample.
        if (left > 0) {
            val k = minOf(left, m)
            left -= k
            now = if (left == 0) aim else now + step * k
        }
        val f1 = feedGain(now); val b1 = backGain(now); val d1 = dryGain(now)
        val f0 = feed; val b0 = back; val d0 = dry
        if (now != setAt) { p.set(Plate.Params.space(now)); setAt = now }
        for (i in 0 until m) {
            val t = (i + 1).toFloat() / m
            val f = f0 + (f1 - f0) * t
            sendL[i] = inL[i] * f; sendR[i] = inR[i] * f
            dryG[i] = d0 + (d1 - d0) * t
        }
        feed = f1; back = b1; dry = d1
        p.process(sendL, sendR, wetL, wetR, m)
        wetFrames += m
        for (i in 0 until m) {
            val g = b0 + (b1 - b0) * (i + 1).toFloat() / m
            val l = knee(dryG[i] * inL[i] + g * wetL[i])
            val r = knee(dryG[i] * inR[i] + g * wetR[i])
            if (float) { out.putFloat(l); out.putFloat(r) } else { out.putShort(pcm16(l)); out.putShort(pcm16(r)) }
        }
    }

    companion object {
        private const val BLOCK = 32
        const val GLIDE_S = 0.08
        /** Wet over dry (power) at 100 %: the space 2.2 dB under the song. */
        private const val WET_MAX = 0.6
        /** -1 dBFS: below it nothing is touched; above it a soft knee toward full scale, never past it. */
        private const val KNEE = 0.891f

        /** Wet over dry power at amount `a`: grows a bit faster than the slider at the top, slowly at the bottom. */
        private fun ratio(a: Double) = WET_MAX * a.pow(1.6)

        /** The dry gain: with the wet added, as loud as the dry alone (they are uncorrelated). */
        fun dryGain(a: Double): Float = (1 / sqrt(1 + ratio(a))).toFloat()

        /**
         * The send: wet power ratio(a) times the dry's, over what the plate gives
         * back for pink noise at that size (its level is calibrated for an
         * impulse; its filters and darker highs leave 0.92 to 0.96 of pink noise).
         */
        fun sendGain(a: Double): Float = feedGain(a) * backGain(a)

        /** Into the plate: its pink noise level at this size made up, nothing at 0. */
        fun feedGain(a: Double): Float = if (a <= 0.0) 0f else (1 / sqrt(0.92 + 0.044 * a)).toFloat()

        /** Out of the plate: the wet share of the whole, so the slider moves what is heard at once. */
        fun backGain(a: Double): Float = if (a <= 0.0) 0f else sqrt(ratio(a) / (1 + ratio(a))).toFloat()

        private fun knee(x: Float): Float {
            val a = abs(x)
            if (a <= KNEE) return x
            val y = KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE))
            return if (x < 0) -y else y
        }

        private fun pcm16(x: Float): Short = Math.round(x * 32768f).coerceIn(-32768, 32767).toShort()
    }
}
