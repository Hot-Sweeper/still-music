package app.still.music.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Test signals: pink noise, a short synthesized beat with chords, and a 16 bit WAV writer. */
object Signals {
    /** Pink noise (Paul Kellet's filter on seeded white noise), about -20 dBFS RMS. */
    class Pink(seed: Long) {
        private val r = Random(seed)
        private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0; private var b3 = 0.0; private var b4 = 0.0; private var b5 = 0.0; private var b6 = 0.0
        fun next(): Float {
            val w = r.nextGaussian()
            b0 = 0.99886 * b0 + w * 0.0555179; b1 = 0.99332 * b1 + w * 0.0750759; b2 = 0.96900 * b2 + w * 0.1538520
            b3 = 0.86650 * b3 + w * 0.3104856; b4 = 0.55000 * b4 + w * 0.5329522; b5 = -0.7616 * b5 - w * 0.0168980
            val p = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362
            b6 = w * 0.115926
            return (p * 0.05).toFloat()
        }
    }

    /**
     * `seconds` of music at 75 BPM, the same every run: kick, snare and hats
     * (the hats a little to the right), and an electric piano playing Am9 then
     * Fmaj7 (spread a little across the sides). Peaks near -3 dBFS. Silence
     * follows the music up to `total` seconds, for the tail.
     */
    fun music(fs: Int, seconds: Double, total: Double): Pair<FloatArray, FloatArray> {
        val n = (total * fs).toInt()
        val end = (seconds * fs).toInt()
        val l = FloatArray(n); val r = FloatArray(n)
        val rnd = Random(7)
        val beat = 60.0 / 75
        fun add(at: Double, len: Double, gl: Double, gr: Double, f: (Double) -> Double) {
            val a = (at * fs).toInt()
            val b = minOf(end, a + (len * fs).toInt())
            for (i in a until b) { val v = f((i - a).toDouble() / fs); l[i] += (v * gl).toFloat(); r[i] += (v * gr).toFloat() }
        }
        var t = 0.0
        var bar = 0
        while (t < seconds) {
            // Kick on 1 and the "and" of 3, snare on 2 and 4, hats on every eighth.
            for (k in listOf(0.0, 2.5)) add(t + k * beat, 0.5, 0.9, 0.9) { x -> sin(2 * PI * (45 * x + 105 * 0.04 * (1 - exp(-x / 0.04)))) * exp(-x / 0.18) * 0.8 }
            for (k in listOf(1.0, 3.0)) {
                val noise = DoubleArray((0.25 * fs).toInt()) { rnd.nextGaussian() }
                var lp = 0.0
                add(t + k * beat, 0.25, 0.75, 0.85) { x ->
                    val i = minOf(noise.size - 1, (x * fs).toInt())
                    lp += 0.45 * (noise[i] - lp)
                    (noise[i] - lp) * 0.22 * exp(-x / 0.06) + sin(2 * PI * 185 * x) * 0.35 * exp(-x / 0.05)
                }
            }
            for (k in 0 until 8) {
                val noise = DoubleArray((0.06 * fs).toInt()) { rnd.nextGaussian() }
                var prev = 0.0
                add(t + k * beat / 2, 0.06, 0.35, 0.6) { x ->
                    val i = minOf(noise.size - 1, (x * fs).toInt())
                    val hp = noise[i] - prev; prev = noise[i]
                    hp * 0.09 * exp(-x / (if (k % 2 == 0) 0.02 else 0.012))
                }
            }
            // An electric piano: a few harmonics, the upper ones dying sooner, a soft attack.
            val chord = if (bar % 2 == 0) listOf(57, 64, 67, 71, 72) else listOf(53, 60, 64, 67, 69)
            for ((j, note) in chord.withIndex()) {
                val hz = 440.0 * 2.0.pow((note - 69) / 12.0)
                val pan = 0.5 + 0.12 * (j - 2)
                add(t + j * 0.012, 4 * beat, 1 - pan + 0.5, pan + 0.5) { x ->
                    var v = 0.0
                    for (h in 1..5) v += sin(2 * PI * hz * h * x + h) / (h * h) * exp(-x * (0.6 + 0.9 * h))
                    v * 0.075 * minOf(1.0, x / 0.004)
                }
            }
            t += 4 * beat
            bar++
        }
        return l to r
    }

    fun peak(x: FloatArray): Float { var p = 0f; for (v in x) p = max(p, abs(v)); return p }

    /** A 16 bit stereo WAV. */
    fun wav(file: File, l: FloatArray, r: FloatArray, fs: Int) {
        val n = l.size
        val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(fs).putInt(fs * 4).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(n * 4)
        for (i in 0 until n) {
            b.putShort(Math.round(l[i] * 32767f).coerceIn(-32768, 32767).toShort())
            b.putShort(Math.round(r[i] * 32767f).coerceIn(-32768, 32767).toShort())
        }
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(0); it.write(b.array()) }
    }
}
