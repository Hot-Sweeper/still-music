package app.still.music.listen

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the models are fed, ported from transformers.js 4.3 (utils/audio.js
 * spectrogram, mel_filter_bank, window_function; ClapFeatureExtractor;
 * Gemma3n/Gemma4AudioFeatureExtractor) with the settings in the models'
 * preprocessor_config.json. Same steps in the same order, so a song gives the
 * same numbers on the phone as on the computer.
 */
internal object Audio {
    /** Radix 2 FFT of a real frame (power of two length): re, im of bins 0..n/2. */
    class Fft(private val n: Int) {
        private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
        private val sinT = DoubleArray(n / 2) { -sin(2 * PI * it / n) }
        private val rev = IntArray(n).also { r -> val bits = Integer.numberOfTrailingZeros(n); for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits) }
        private val re = DoubleArray(n); private val im = DoubleArray(n)
        init { require(n > 1 && n and (n - 1) == 0) { "fft length must be a power of two" } }

        /** |X[k]|^2 for k in 0..n/2 into power. */
        fun power(input: DoubleArray, power: DoubleArray) {
            for (i in 0 until n) { re[rev[i]] = input[i]; im[rev[i]] = 0.0 }
            var size = 2
            while (size <= n) {
                val half = size / 2; val step = n / size
                var i = 0
                while (i < n) {
                    var k = 0
                    for (j in i until i + half) {
                        val c = cosT[k]; val s = sinT[k]
                        val tr = re[j + half] * c - im[j + half] * s
                        val ti = re[j + half] * s + im[j + half] * c
                        re[j + half] = re[j] - tr; im[j + half] = im[j] - ti
                        re[j] += tr; im[j] += ti
                        k += step
                    }
                    i += size
                }
                size *= 2
            }
            for (k in 0..n / 2) power[k] = re[k] * re[k] + im[k] * im[k]
        }
    }

    /** Periodic Hann (window_function(n, 'hann')). */
    fun hann(n: Int): DoubleArray { val m = n + 1; return DoubleArray(n) { 0.5 - 0.5 * cos(it * (2 * PI) / (m - 1)) } }

    private fun hzToMel(f: Double, scale: String) = when (scale) {
        "htk" -> 2595.0 * log10(1.0 + f / 700.0)
        else -> if (f >= 1000.0) 15.0 + ln(f / 1000.0) * (27.0 / ln(6.4)) else 3.0 * f / 200.0
    }
    private fun melToHz(m: Double, scale: String) = when (scale) {
        "htk" -> 700.0 * (10.0.pow(m / 2595.0) - 1.0)
        else -> if (m >= 15.0) 1000.0 * exp(ln(6.4) / 27.0 * (m - 15.0)) else 200.0 * m / 3.0
    }
    private fun linspace(a: Double, b: Double, n: Int): DoubleArray { val step = (b - a) / (n - 1); return DoubleArray(n) { a + step * it } }

    /** mel_filter_bank: [mel][frequency bin], as float32 like the tensor it becomes. */
    fun melFilters(bins: Int, mels: Int, fMin: Double, fMax: Double, rate: Int, slaneyNorm: Boolean, scale: String): Array<FloatArray> {
        val melFreqs = linspace(hzToMel(fMin, scale), hzToMel(fMax, scale), mels + 2)
        val filterFreqs = DoubleArray(melFreqs.size) { melToHz(melFreqs[it], scale) }
        val fftFreqs = linspace(0.0, floor(rate / 2.0), bins)
        val diff = DoubleArray(filterFreqs.size - 1) { filterFreqs[it + 1] - filterFreqs[it] }
        return Array(mels) { i ->
            val enorm = if (slaneyNorm) 2.0 / (filterFreqs[i + 2] - filterFreqs[i]) else 1.0
            FloatArray(bins) { j ->
                val down = -(filterFreqs[i] - fftFreqs[j]) / diff[i]
                val up = (filterFreqs[i + 2] - fftFreqs[j]) / diff[i + 1]
                (max(0.0, min(down, up)) * enorm).toFloat()
            }
        }
    }

    /**
     * spectrogram() for the two ways the models use it. Returns [frames][mels]
     * (transpose: true). The power per bin is kept as float32 and the mel sum
     * done in float32 order of size, as transformers.js does.
     */
    fun logMel(
        wave: DoubleArray, window: DoubleArray, frameLength: Int, hop: Int, fftLength: Int, filters: Array<FloatArray>,
        power: Double, center: String?, logMode: String, melFloor: Double, floorAdd: Boolean, maxFrames: Int?, doPad: Boolean,
    ): Array<FloatArray> {
        val x: DoubleArray = when (center) {
            "reflect" -> { val p = frameLength / 2; val w = wave.size - 1; DoubleArray(wave.size + 2 * p) { i -> val k = i - p; when { k < 0 -> wave[reflect(-k, w)]; k > w -> wave[reflect(w - (k - w), w)]; else -> wave[k] } } }
            "semicausal" -> { val p = frameLength / 2; DoubleArray(wave.size + p) { if (it < p) 0.0 else wave[it - p] } }
            else -> wave
        }
        val numFrames = 1 + floor((x.size - frameLength).toDouble() / hop).toInt()
        var d1 = numFrames; var d1Max = numFrames
        if (maxFrames != null) { if (maxFrames > numFrames) { if (doPad) d1Max = maxFrames } else { d1 = maxFrames; d1Max = maxFrames } }
        val bins = fftLength / 2 + 1
        val fft = Fft(fftLength)
        val buf = DoubleArray(fftLength); val pw = DoubleArray(bins)
        val mag = FloatArray(bins)
        val out = Array(d1Max) { FloatArray(filters.size) }
        for (i in 0 until d1) {
            val off = i * hop
            val size = min(x.size - off, frameLength)
            java.util.Arrays.fill(buf, 0.0)
            for (j in 0 until size) buf[j] = x[off + j]
            for (j in window.indices) buf[j] *= window[j]
            fft.power(buf, pw)
            for (k in 0 until bins) mag[k] = if (power == 2.0) pw[k].toFloat() else pw[k].toFloat().toDouble().pow(power / 2).toFloat()
            val row = out[i]
            for (m in filters.indices) {
                val f = filters[m]
                var s = 0.0
                for (k in 0 until bins) s += f[k] * mag[k]
                row[m] = s.toFloat()
            }
        }
        // Floor, then log over the real frames only (padded frames keep the floor).
        for (i in 0 until d1Max) {
            val row = out[i]
            for (m in row.indices) {
                val v = if (floorAdd) (row[m] + melFloor).toFloat() else max(melFloor, row[m].toDouble()).toFloat()
                row[m] = if (i >= d1) v else when (logMode) {
                    "log" -> ln(v.toDouble()).toFloat()
                    // power_to_db with reference 1 and min_value 1e-10: 10 log10(max(1e-10, x)).
                    "dB" -> (10.0 * log10(max(1e-10, v.toDouble()))).toFloat()
                    else -> v
                }
            }
        }
        return out
    }

    /** core.js calculateReflectOffset. */
    private fun reflect(i: Int, w: Int): Int = kotlin.math.abs(((i + w) % (2 * w)) - w)
}

/** ClapFeatureExtractor: 48 kHz, 10 s, 64 slaney mels in dB, repeatpad, random crop of longer clips. */
internal object ClapFeatures {
    const val RATE = 48000
    const val MAX = 480000
    private val window = Audio.hann(1024)
    private val filters = Audio.melFilters(513, 64, 50.0, 14000.0, RATE, slaneyNorm = true, scale = "slaney")

    /** [1, 1, frames, 64] flattened, and its frame count. */
    fun of(clip: FloatArray, random: () -> Double = Math::random): Pair<FloatArray, Int> {
        var wave: DoubleArray
        val diff = clip.size - MAX
        if (diff > 0) {
            val idx = floor(random() * (diff + 1)).toInt()
            wave = DoubleArray(MAX) { clip[idx + it].toDouble() }
        } else {
            wave = DoubleArray(MAX)
            for (i in clip.indices) wave[i] = clip[i].toDouble()
            if (diff < 0) {
                // repeatpad, as written there: copies of the clip while they start before -diff, the rest stays silent.
                var i = clip.size
                while (clip.isNotEmpty() && i < -diff) { for (j in clip.indices) wave[i + j] = clip[j].toDouble(); i += clip.size }
            }
        }
        val mel = Audio.logMel(wave, window, 1024, 480, 1024, filters, power = 2.0, center = "reflect", logMode = "dB",
            melFloor = 1e-10, floorAdd = false, maxFrames = MAX, doPad = false)
        val out = FloatArray(mel.size * 64)
        mel.forEachIndexed { i, r -> System.arraycopy(r, 0, out, i * 64, 64) }
        return out to mel.size
    }
}

/** Gemma4AudioFeatureExtractor: 16 kHz, 128 htk mels, natural log, a frame mask, at most 30 s. */
internal object GemmaFeatures {
    const val RATE = 16000
    private val window = Audio.hann(320)
    private val filters = Audio.melFilters(257, 128, 0.0, 8000.0, RATE, slaneyNorm = false, scale = "htk")

    class Out(val features: FloatArray, val frames: Int, val mask: BooleanArray) {
        /** Soft tokens for the text model: every 4th frame that is real audio. */
        val tokens: Int get() { var n = 0; var i = 0; while (i < mask.size) { if (mask[i]) n++; i += 4 }; return n }
    }

    fun of(clip0: FloatArray): Out {
        // The mask counts the clip as given; longer clips are cut to 30 s first (Gemma3n truncation).
        val original = clip0.size
        val clip = if (clip0.size > 480_000) clip0.copyOf(480_000) else clip0
        val padded = if (clip.size % 128 != 0) clip.size + 128 - clip.size % 128 else clip.size
        val wave = DoubleArray(padded) { if (it < clip.size) clip[it].toDouble() else 0.0 }
        val padLeft = 160
        val frames = floor((wave.size + padLeft - 321).toDouble() / 160).toInt() + 1
        val mel = Audio.logMel(wave, window, 320, 160, 512, filters, power = 1.0, center = "semicausal", logMode = "log",
            melFloor = 0.001, floorAdd = true, maxFrames = frames, doPad = true)
        val n = mel.size
        // A frame counts when all its samples are real audio; the others are zeroed.
        val sampleMask = BooleanArray(original + padLeft + 128) { it in padLeft until padLeft + original }
        val mask = BooleanArray(n) { sampleMask.getOrElse(it * 160 + 320) { false } }
        val out = FloatArray(n * 128)
        for (i in 0 until n) if (mask[i]) System.arraycopy(mel[i], 0, out, i * 128, 128)
        return Out(out, n, mask)
    }
}
