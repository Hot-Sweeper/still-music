package app.still.music

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The phone's old drawing, now only the last resort when the desktop's own
 * drawing cannot run here (SoundArtWeb.kt: no WebView); such a picture is
 * shown, never kept. It is a port of an older soundart.js (before app/art),
 * so it draws other pictures than the computer does today.
 *
 * Covers drawn from a song's own sound: app/soundart.js ported to Android's
 * Canvas. Same features in, same choices (style, palette, shapes):
 * the random numbers (mulberry32), the hash (FNV-1a), the projections, the
 * noise and every style's maths follow the JavaScript line for line. The
 * pixels differ a little where the two canvases filter, blur and round
 * differently.
 *
 * Nine styles: silk, blobs, cubes, shards, planes, rings, halftone, pixels,
 * flow. Thirteen palette families. See soundart.js's header for how a cover
 * is chosen. [paint] runs anywhere (no main thread needed, no Compose).
 */
object SoundArt {
    /** What a cover is drawn from: [songFeatures] makes it from a song (songFeatures in app/soundart.js). */
    class Features(
        val seed: String,
        val vec: DoubleArray? = null,
        val words: List<Pair<String, Double>> = emptyList(),
        val energy: Double? = null,
        val pulse: Double? = null,
        val bpm: Double? = null,
        val title: String = "",
    )

    class Result(val bitmap: Bitmap, val style: String, val family: String)

    private const val TAU = PI * 2
    private fun clamp(x: Double, a: Double = 0.0, b: Double = 1.0) = if (x < a) a else if (x > b) b else x
    private fun mix(a: Double, b: Double, t: Double) = a + (b - a) * t
    private fun smooth(a: Double, b: Double, x: Double): Double { val t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t) }
    private fun sig(x: Double) = 1 / (1 + exp(-1.7 * x))

    /** mulberry32, as in soundart.js (32-bit integer maths). */
    private class Mulberry(seed: Int) {
        private var a = seed
        fun next(): Double {
            a += 0x6d2b79f5
            var t = (a xor (a ushr 15)) * (1 or a)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
        }
    }

    /** FNV-1a over the string's UTF-16 units, as an unsigned 32-bit number in an Int. */
    private fun hashStr(s: String): Int {
        var h = 0x811C9DC5.toInt()
        for (ch in s) h = (h xor ch.code) * 16777619
        return h
    }

    /* ---------------------------------------------------------- vector to parameters */

    private const val NPROJ = 48
    private val DIRS: Array<FloatArray> by lazy {
        val r = Mulberry(7)
        Array(NPROJ) { FloatArray(512) { (r.next() * 2 - 1).toFloat() } }
    }
    private val DIRNORM: DoubleArray by lazy { DoubleArray(NPROJ) { k -> var n = 0.0; for (d in DIRS[k]) n += d.toDouble() * d; n } }

    private fun seedVec(seed: String): DoubleArray {
        val r = Mulberry(hashStr(seed))
        val v = DoubleArray(512)
        var n = 0.0
        for (i in 0 until 512) {
            val g = sqrt(-2 * ln(r.next() + 1e-12)) * cos(TAU * r.next())
            v[i] = g; n += g * g
        }
        n = sqrt(n)
        for (i in 0 until 512) v[i] /= n
        return v
    }

    private fun project(vec: DoubleArray): DoubleArray {
        val dim = vec.size
        var vn = 0.0
        for (x in vec) vn += x * x
        vn = sqrt(vn).takeIf { it != 0.0 } ?: 1.0
        return DoubleArray(NPROJ) { k ->
            val d = DIRS[k]
            var s = 0.0
            // n over dim entries of the 512 cycle, as the JavaScript sums it.
            var n = 0.0
            if (dim % 512 == 0) n = DIRNORM[k] * (dim / 512)
            for (i in 0 until dim) { val di = d[i and 511].toDouble(); s += vec[i] * di; if (dim % 512 != 0) n += di * di }
            (s / vn / sqrt(n)) * sqrt(dim.toDouble())
        }
    }

    /* ---------------------------------------------------------- a song, read on its own */

    /*
     * Same picture everywhere: a song's cover is read from the song alone (its two sound
     * vectors, loudness and peaks, which every device gets the same through home), measured
     * against fixed numbers (assets/soundart-basis.bin, the same numbers as the desktop's
     * soundart-basis.js), never against the library on this phone. The sums run in the same
     * order as soundart.js, in doubles, so both draw the same picture.
     */
    private class Fixed(val mc: FloatArray, val me: FloatArray, val wc: List<FloatArray>, val we: List<FloatArray>, val mu: FloatArray, val sd: FloatArray)

    /** Where the fixed numbers come from: the app's assets (tests may point it at the file). */
    @Volatile var basis: () -> java.io.InputStream = { StillMusicApp.instance.assets.open("soundart-basis.bin") }
    private val fixed: Fixed by lazy {
        val bytes = basis().use { it.readBytes() }
        val f = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        fun take(n: Int) = FloatArray(n).also { f.get(it) }
        val nw = WORDS.size
        val mc = take(512); val me = take(768)
        val wc = List(nw) { take(512) }; val we = List(nw) { take(768) }
        Fixed(mc, me, wc, we, take(nw), take(nw))
    }
    /** Fixed cover prompts, independent of the mix vocabulary. */
    internal val WORDS = listOf("energetic", "melancholic", "dreamy", "aggressive", "happy upbeat", "late night", "calm")

    private fun dotF(a: FloatArray, b: FloatArray): Double { var s = 0.0; for (i in a.indices) s += a[i].toDouble() * b[i].toDouble(); return s }
    private fun centredUnit(v: FloatArray, m: FloatArray): DoubleArray {
        val out = DoubleArray(v.size)
        var n = 0.0
        for (i in v.indices) { val x = v[i].toDouble() - m[i].toDouble(); out[i] = x; n += x * x }
        n = sqrt(n).takeIf { it != 0.0 } ?: 1.0
        for (i in v.indices) out[i] /= n
        return out
    }
    /** The song's sound vector against the fixed mean, as a unit vector (soundart-near.js clapUnit); null when it was not heard. */
    internal fun clapUnit(clap: FloatArray?): DoubleArray? = clap?.takeIf { it.size == 512 }?.let { centredUnit(it, fixed.mc) }
    private class Sound(val vec: DoubleArray?, val scores: DoubleArray?)
    private fun soundOf(clap0: FloatArray?, eg0: FloatArray?): Sound {
        val F = fixed
        val clap = clap0?.takeIf { it.size == 512 } ?: return Sound(null, null)
        val eg = eg0?.takeIf { it.size == 768 } ?: return Sound(centredUnit(clap, F.mc), null)
        val c = centredUnit(clap, F.mc); val e = centredUnit(eg, F.me)
        val k = sqrt(0.5) // Math.SQRT1_2
        val vec = DoubleArray(1280)
        for (i in 0 until 512) vec[i] = c[i] * k
        for (i in 0 until 768) vec[512 + i] = e[i] * k
        val scores = DoubleArray(WORDS.size) { j -> (0.5 * dotF(clap, F.wc[j]) + 0.5 * dotF(eg, F.we[j]) - F.mu[j]) / F.sd[j] }
        return Sound(vec, scores)
    }
    private fun topWords(scores: DoubleArray?): List<Pair<String, Double>> =
        if (scores == null) emptyList() else WORDS.mapIndexed { j, w -> w to scores[j] }.sortedByDescending { it.second }.take(8)
    private fun energyOf(loud: Double?) = loud?.takeIf { it.isFinite() }?.let { clamp((it + 30) / 20) }
    /** How much the peaks move against their mean: a busy song pulses. */
    private fun pulseOf(peaks: DoubleArray?): Double? {
        if (peaks == null || peaks.size <= 4) return null
        var sum = 0.0
        for (p in peaks) sum += p
        val mean = (sum / peaks.size).takeIf { it != 0.0 && !it.isNaN() } ?: 1.0
        var d = 0.0
        for (i in 1 until peaks.size) d += abs(peaks[i] - peaks[i - 1])
        return clamp((d / (peaks.size - 1)) / mean * 2.2)
    }

    /** A song as features, from what it carries itself (songFeatures in soundart.js). */
    fun songFeatures(id: String, clap: FloatArray?, eg: FloatArray?, loud: Double?, peaks: DoubleArray?, bpm: Double?, title: String = ""): Features {
        val s = soundOf(clap, eg)
        return Features(seed = id, vec = s.vec, words = topWords(s.scores), energy = energyOf(loud), pulse = pulseOf(peaks), bpm = bpm?.takeIf { it > 0 }, title = title)
    }

    /* ---------------------------------------------------------- noise */

    private val PERM: IntArray by lazy {
        val r = Mulberry(1234)
        val p = IntArray(256) { it }
        for (i in 255 downTo 1) { val j = floor(r.next() * (i + 1)).toInt(); val t = p[i]; p[i] = p[j]; p[j] = t }
        IntArray(512) { p[it and 255] }
    }
    private val VAL: DoubleArray by lazy { val r = Mulberry(99); DoubleArray(256) { r.next().toFloat().toDouble() } }

    private fun noise(x: Double, y: Double): Double {
        val fx = floor(x); val fy = floor(y)
        val xf = x - fx; val yf = y - fy
        val u = xf * xf * xf * (xf * (xf * 6 - 15) + 10); val v = yf * yf * yf * (yf * (yf * 6 - 15) + 10)
        val X = fx.toInt() and 255; val Y = fy.toInt() and 255
        val p = PERM; val vl = VAL
        val a = vl[p[X + p[Y]]]; val b = vl[p[X + 1 + p[Y]]]
        val c = vl[p[X + p[Y + 1]]]; val d = vl[p[X + 1 + p[Y + 1]]]
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
    }

    private fun fbm(x: Double, y: Double, oct: Int = 4): Double {
        var s = 0.0; var a = 0.5; var f = 1.0; var w = 0.0
        for (i in 0 until oct) { s += a * noise(x * f, y * f); w += a; f *= 2.03; a *= 0.5 }
        return s / w
    }

    /* ---------------------------------------------------------- words and mood */

    private val STYLES = listOf("silk", "blobs", "cubes", "shards", "planes", "rings", "halftone", "pixels", "flow")
    private val STYLE_WORDS = mapOf(
        "silk" to mapOf("dreamy" to 1.0, "late night" to 0.8, "r&b" to 0.8, "melancholic" to 0.6, "female vocals" to 0.6, "ambient pad" to 0.5, "dark synthwave" to 0.4),
        "blobs" to mapOf("happy upbeat" to 1.0, "pop vocals" to 0.8, "k-pop" to 0.7, "lo-fi chill beat" to 0.7, "reggaeton" to 0.7, "brazilian funk" to 0.6, "afrobeats" to 0.5, "r&b" to 0.4, "dreamy" to 0.3),
        "cubes" to mapOf("house" to 1.0, "techno" to 0.9, "drum loop" to 0.7, "retro synth" to 0.6, "energetic" to 0.4, "video game chiptune" to 0.3, "happy upbeat" to 0.3, "k-pop" to 0.3, "boom bap hip hop" to 0.2),
        "shards" to mapOf("aggressive" to 1.0, "drill" to 1.0, "metal" to 1.0, "phonk" to 0.9, "hard trap beat" to 0.8, "dubstep" to 0.8, "rock" to 0.6),
        "planes" to mapOf("calm" to 1.0, "orchestral cinematic" to 1.0, "ambient pad" to 0.8, "acoustic guitar" to 0.7, "piano" to 0.7, "melancholic" to 0.5),
        "rings" to mapOf("jazz" to 1.0, "dark synthwave" to 0.8, "retro synth" to 0.7, "afrobeats" to 0.6, "late night" to 0.5, "male vocals" to 0.4, "r&b" to 0.3),
        "halftone" to mapOf("boom bap hip hop" to 1.0, "rap vocals" to 0.9, "spoken voice" to 0.9, "lo-fi chill beat" to 0.5, "drum loop" to 0.4, "rock" to 0.3, "piano" to 0.2),
        "pixels" to mapOf("video game chiptune" to 1.5, "hyperpop" to 1.0, "k-pop" to 0.4, "brazilian funk" to 0.3),
        "flow" to mapOf("drum and bass" to 1.0, "energetic" to 0.8, "techno" to 0.6, "dubstep" to 0.5, "hyperpop" to 0.3),
    )
    private val STYLE_E = mapOf("silk" to -0.35, "blobs" to -0.1, "cubes" to 0.3, "shards" to 0.5, "planes" to -0.55, "rings" to 0.0, "halftone" to 0.0, "pixels" to 0.15, "flow" to 0.4)
    private val STYLE_P = mapOf("silk" to -0.2, "blobs" to 0.1, "cubes" to 0.35, "shards" to 0.05, "planes" to -0.35, "rings" to 0.2, "halftone" to 0.2, "pixels" to 0.1, "flow" to 0.25)
    private val LIGHT_OK = setOf("cubes", "planes", "halftone")

    private val CALM_W = mapOf("calm" to 1.0, "ambient pad" to 0.8, "dreamy" to 0.6, "piano" to 0.4, "acoustic guitar" to 0.4, "lo-fi chill beat" to 0.4, "melancholic" to 0.3, "orchestral cinematic" to 0.3, "jazz" to 0.2)
    private val AGGR_W = mapOf("aggressive" to 1.0, "metal" to 0.9, "drill" to 0.9, "phonk" to 0.8, "hard trap beat" to 0.7, "dubstep" to 0.7, "rock" to 0.4, "drum and bass" to 0.3, "energetic" to 0.3)
    private val BEAT_W = mapOf("drum loop" to 1.0, "house" to 0.9, "techno" to 0.9, "drum and bass" to 0.9, "energetic" to 0.7, "brazilian funk" to 0.7, "happy upbeat" to 0.5, "reggaeton" to 0.5, "afrobeats" to 0.5, "video game chiptune" to 0.4)

    private fun wordWeights(words: List<Pair<String, Double>>): LinkedHashMap<String, Double> {
        val w = LinkedHashMap<String, Double>()
        words.take(8).forEachIndexed { i, (word, s) ->
            val v = max(0.0, (if (s.isFinite()) s else 0.0) - 0.3) * 0.78.pow(i)
            if (v > 0) w[word] = v
        }
        return w
    }
    private fun affinity(w: Map<String, Double>, table: Map<String, Double>): Double { var s = 0.0; for ((word, v) in w) s += (table[word] ?: 0.0) * v; return s }

    /* ---------------------------------------------------------- colour */

    private class Family(val c: List<String>, val acc: String, val light: Boolean = false)
    private val FAMILIES = linkedMapOf(
        "night" to Family(listOf("#04070a", "#0a2630", "#12707a", "#4fd1c5", "#eafff9"), "#ff5a3c"),
        "ember" to Family(listOf("#070302", "#2a0a04", "#8a2408", "#f06a1a", "#ffdca6"), "#ffb000"),
        "seaglass" to Family(listOf("#020b0b", "#08302f", "#2f8577", "#9fdcc6", "#f1fff8"), "#e9c46a"),
        "bone" to Family(listOf("#141110", "#2d2723", "#857867", "#cfc4b0", "#efe8db"), "#b8432a", light = true),
        "acid" to Family(listOf("#040502", "#141f04", "#4b7a0a", "#b6f02a", "#f6ffd8"), "#ff4f1f"),
        "dusk" to Family(listOf("#0b0607", "#2b1015", "#7a2e35", "#e0805a", "#ffe2bd"), "#ffd166"),
        "silver" to Family(listOf("#040404", "#161616", "#5a5a5a", "#bdbdbd", "#ffffff"), "#e6e6e6"),
        "ice" to Family(listOf("#020509", "#071c33", "#155a8a", "#6cc4f0", "#effbff"), "#ffd27a"),
        "moss" to Family(listOf("#040604", "#0f2014", "#355e3b", "#a8c080", "#f4f2d8"), "#e07a3a"),
        "gold" to Family(listOf("#060504", "#231a0b", "#7a5a1c", "#d9ab52", "#fff1cf"), "#d0502e"),
        "crimson" to Family(listOf("#050102", "#220306", "#7a0a12", "#e3262c", "#fff0e8"), "#ffffff"),
        "coral" to Family(listOf("#0a0606", "#321311", "#c2473b", "#ff8a6b", "#fff1e4"), "#5fe0b8"),
        "hyper" to Family(listOf("#060507", "#2e0b20", "#c41f6e", "#ff5fa8", "#fff0f7"), "#c8ff3a"),
    )
    private val FAMILY_WORDS = mapOf(
        "night" to mapOf("late night" to 1.0, "dark synthwave" to 0.9, "techno" to 0.6, "house" to 0.6, "drum and bass" to 0.5, "r&b" to 0.3, "hard trap beat" to 0.3, "drill" to 0.3),
        "ember" to mapOf("aggressive" to 0.6, "phonk" to 0.8, "hard trap beat" to 0.7, "energetic" to 0.6, "rock" to 0.6, "brazilian funk" to 0.4, "afrobeats" to 0.4, "reggaeton" to 0.4),
        "seaglass" to mapOf("calm" to 0.9, "ambient pad" to 0.7, "dreamy" to 0.6, "lo-fi chill beat" to 0.5, "acoustic guitar" to 0.4, "happy upbeat" to 0.2, "pop vocals" to 0.2),
        "bone" to mapOf("piano" to 0.6, "spoken voice" to 0.8, "acoustic guitar" to 0.5, "boom bap hip hop" to 0.6, "jazz" to 0.4, "calm" to 0.3, "rap vocals" to 0.3),
        "acid" to mapOf("techno" to 0.6, "drum and bass" to 0.6, "dubstep" to 0.7, "hyperpop" to 0.4, "video game chiptune" to 0.6, "brazilian funk" to 0.5, "happy upbeat" to 0.3, "energetic" to 0.4),
        "dusk" to mapOf("melancholic" to 0.8, "r&b" to 0.7, "dreamy" to 0.5, "late night" to 0.4, "female vocals" to 0.5, "retro synth" to 0.6, "lo-fi chill beat" to 0.4, "pop vocals" to 0.2),
        "silver" to mapOf("melancholic" to 0.6, "piano" to 0.7, "spoken voice" to 0.4, "metal" to 0.6, "drill" to 0.7, "calm" to 0.3, "orchestral cinematic" to 0.4, "techno" to 0.3, "phonk" to 0.3),
        "ice" to mapOf("ambient pad" to 0.7, "orchestral cinematic" to 0.7, "dreamy" to 0.4, "calm" to 0.5, "drum and bass" to 0.5, "female vocals" to 0.3, "drill" to 0.3, "techno" to 0.3),
        "moss" to mapOf("acoustic guitar" to 0.8, "lo-fi chill beat" to 0.5, "jazz" to 0.4, "calm" to 0.4, "afrobeats" to 0.5, "reggaeton" to 0.3),
        "gold" to mapOf("jazz" to 1.0, "boom bap hip hop" to 0.6, "orchestral cinematic" to 0.4, "rap vocals" to 0.5, "afrobeats" to 0.5, "male vocals" to 0.4, "r&b" to 0.3, "happy upbeat" to 0.3, "k-pop" to 0.2),
        "crimson" to mapOf("drill" to 0.8, "metal" to 0.8, "aggressive" to 0.8, "phonk" to 0.6, "hard trap beat" to 0.6, "dubstep" to 0.4, "rock" to 0.5),
        "coral" to mapOf("happy upbeat" to 1.0, "pop vocals" to 0.7, "k-pop" to 0.6, "reggaeton" to 0.7, "afrobeats" to 0.5, "brazilian funk" to 0.5, "house" to 0.3),
        "hyper" to mapOf("hyperpop" to 1.0, "k-pop" to 0.7, "video game chiptune" to 0.5, "pop vocals" to 0.5, "happy upbeat" to 0.5),
    )

    /** An RGB colour with channels 0..255 as doubles. */
    private class C(val r: Double, val g: Double, val b: Double) {
        operator fun get(i: Int) = when (i) { 0 -> r; 1 -> g; else -> b }
    }
    private fun hex(h: String) = C(h.substring(1, 3).toInt(16).toDouble(), h.substring(3, 5).toInt(16).toDouble(), h.substring(5, 7).toInt(16).toDouble())
    private fun hueShift(c: C, deg: Double): C {
        val y = 0.299 * c.r + 0.587 * c.g + 0.114 * c.b
        val i = 0.596 * c.r - 0.274 * c.g - 0.322 * c.b; val q = 0.211 * c.r - 0.523 * c.g + 0.312 * c.b
        val a = deg * PI / 180; val ca = cos(a); val sa = sin(a)
        val i2 = i * ca - q * sa; val q2 = i * sa + q * ca
        return C(clamp(y + 0.956 * i2 + 0.621 * q2, 0.0, 255.0), clamp(y - 0.272 * i2 - 0.647 * q2, 0.0, 255.0), clamp(y - 1.106 * i2 + 1.703 * q2, 0.0, 255.0))
    }
    private fun mixc(a: C, b: C, t: Double) = C(mix(a.r, b.r, t), mix(a.g, b.g, t), mix(a.b, b.b, t))
    private fun u8(x: Double): Int = if (x <= 0) 0 else if (x >= 255) 255 else Math.rint(x).toInt()
    private fun argb(c: C, a: Double = 1.0) = Color.argb(u8(a * 255), u8(c.r), u8(c.g), u8(c.b))

    private class Palette(val name: String, val shift: Double, val c: List<C>, val acc: C, val lut: IntArray, val light: Boolean) {
        fun tone(t: Double): C {
            val k = Math.round((if (t < 0) 0.0 else if (t > 1) 1.0 else t) * 255).toInt() * 3
            return C(lut[k].toDouble(), lut[k + 1].toDouble(), lut[k + 2].toDouble())
        }
    }
    private fun makePalette(name: String, shift: Double): Palette {
        val f = FAMILIES.getValue(name)
        val c = f.c.map { hueShift(hex(it), shift) }
        val acc = hueShift(hex(f.acc), shift)
        val lut = IntArray(256 * 3)
        for (k in 0 until 256) {
            val t = k / 255.0 * 4; val i = min(3, floor(t).toInt()); val f2 = t - i
            for (ch in 0..2) lut[k * 3 + ch] = u8(mix(c[i][ch], c[i + 1][ch], f2))
        }
        return Palette(name, shift, c, acc, lut, f.light)
    }

    /* ---------------------------------------------------------- choosing */

    private class Mood(val E: Double, val Pu: Double, val sharp: Double, val calm: Double, val aggr: Double, val bpm: Double?)
    private class Prepared(val seed: String, val z: DoubleArray, val M: Mood, val style: String, val pal: Palette)

    private fun prepare(f: Features): Prepared {
        val seed = f.seed
        val vec = f.vec
        val z = project(if (vec != null && vec.size >= 16) vec else seedVec(seed))
        val w = wordWeights(f.words)
        val total = w.values.sum()
        val norm = if (total > 0) 1 / max(total, 0.6) else 0.0
        val calm = affinity(w, CALM_W) * norm; val aggr = affinity(w, AGGR_W) * norm; val beat = affinity(w, BEAT_W) * norm
        val guessE = clamp(0.5 + 0.55 * (aggr - calm) + 0.1 * z[30])
        val E = if (f.energy == null) guessE else clamp(0.75 * f.energy + 0.25 * guessE)
        val bpm = f.bpm?.takeIf { it > 0 }
        val guessP = clamp(0.45 + 0.5 * beat - 0.3 * calm + 0.08 * z[31])
        var Pu = if (f.pulse == null) guessP else clamp(0.75 * f.pulse + 0.25 * guessP)
        if (bpm != null) Pu = clamp(0.5 * Pu + 0.5 * clamp((bpm - 70) / 100))
        val sharp = clamp(0.5 + 0.7 * (aggr - calm) + 0.25 * (E - 0.5) + 0.06 * z[32])
        val M = Mood(E, Pu, sharp, calm, aggr, bpm)

        val tie = if (total > 0) 0.1 else 0.5
        val scores = STYLES.mapIndexed { i, s -> affinity(w, STYLE_WORDS.getValue(s)) * norm + STYLE_E.getValue(s) * (E - 0.5) + STYLE_P.getValue(s) * (Pu - 0.5) + tie * z[12 + i] }
        var si = 0
        for (i in 1 until scores.size) if (scores[i] > scores[si]) si = i
        val style = STYLES[si]

        val ftie = if (total > 0) 0.2 else 0.5
        var best = "night"; var bestScore = Double.NEGATIVE_INFINITY
        FAMILIES.keys.forEachIndexed { i, name ->
            if (FAMILIES.getValue(name).light && style !in LIGHT_OK) return@forEachIndexed
            var s = affinity(w, FAMILY_WORDS.getValue(name)) * norm + ftie * z[34 + i]
            if (name == "silver") s -= 0.06
            if (s > bestScore) { bestScore = s; best = name }
        }
        return Prepared(seed, z, M, style, makePalette(best, clamp(z[5] * 7, -12.0, 12.0)))
    }

    /* ---------------------------------------------------------- helpers */

    private fun fillPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private fun strokePaint(w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w }
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val UNIT = RectF(0f, 0f, 1f, 1f)

    /** A gradient's stops as packed colours (two-point radial gradients need longs). */
    private fun longs(colors: IntArray) = LongArray(colors.size) { Color.pack(colors[it]) }

    private fun linear(x0: Double, y0: Double, x1: Double, y1: Double, colors: IntArray, stops: FloatArray? = null) =
        LinearGradient(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat(), colors, stops, Shader.TileMode.CLAMP)

    /** canvas createRadialGradient(x0, y0, r0, x1, y1, r1). */
    private fun radial(x0: Double, y0: Double, r0: Double, x1: Double, y1: Double, r1: Double, colors: IntArray, stops: FloatArray? = null): Shader =
        if (r0 == 0.0 && x0 == x1 && y0 == y1) RadialGradient(x1.toFloat(), y1.toFloat(), max(r1, 1e-6).toFloat(), colors, stops, Shader.TileMode.CLAMP)
        else RadialGradient(x0.toFloat(), y0.toFloat(), r0.toFloat(), x1.toFloat(), y1.toFloat(), r1.toFloat(), longs(colors), stops, Shader.TileMode.CLAMP)

    private fun fillRect(cv: Canvas, shader: Shader) { cv.drawRect(UNIT, fillPaint().apply { this.shader = shader }) }
    private fun fillRect(cv: Canvas, color: Int) { cv.drawRect(UNIT, fillPaint().apply { this.color = color }) }

    private fun fillBg(cv: Canvas, top: C, bottom: C) = fillRect(cv, linear(0.0, 0.0, 0.0, 1.0, intArrayOf(argb(top), argb(bottom))))

    /** Pixel maths at a reduced resolution (at most max, at least half), then a smooth upscale onto the cover. fn(rgb, R) writes 3 doubles per pixel. */
    private fun pixelPass(cv: Canvas, N: Int, max: Int = 128, fn: (DoubleArray, Int) -> Unit) {
        val R = min(N, max(max, ceil(N / 2.0).toInt()))
        val rgb = DoubleArray(R * R * 3)
        fn(rgb, R)
        val px = IntArray(R * R) { i -> Color.rgb(u8(rgb[i * 3]), u8(rgb[i * 3 + 1]), u8(rgb[i * 3 + 2])) }
        val b = Bitmap.createBitmap(px, R, R, Bitmap.Config.ARGB_8888)
        cv.drawBitmap(b, null, UNIT, filter)
        b.recycle()
    }

    /** Halves (box filter, like a high quality downscale) until near the size. */
    private fun shrink(src: Bitmap, to: Int): Bitmap {
        var b = src
        while (b.width / 2 >= to) { val n = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true); if (b !== src) b.recycle(); b = n }
        if (b.width != to) { val n = Bitmap.createScaledBitmap(b, to, to, true); if (b !== src) b.recycle(); b = n }
        return b
    }

    /** Cheap bloom: the picture shrunk to a sixteenth, grown back, added. */
    private fun bloom(cv: Canvas, bmp: Bitmap, N: Int, strength: Double) {
        val a = max(4, (N / 4.0).roundToInt()); val bs = max(2, (N / 16.0).roundToInt())
        val small = shrink(bmp, bs)
        val mid = Bitmap.createScaledBitmap(small, a, a, true)
        if (small !== bmp) small.recycle()
        cv.drawBitmap(mid, null, UNIT, Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS; alpha = u8(strength * 255) })
        mid.recycle()
    }

    /** Vignette and fine grain. */
    private fun finish(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val edge = if (S.pal.light) Color.argb(46, 40, 30, 20) else Color.argb(115, 0, 0, 0)
        fillRect(cv, radial(0.5, 0.5, 0.3, 0.5, 0.5, 0.75, intArrayOf(Color.TRANSPARENT, edge)))
        val px = IntArray(N * N)
        bmp.getPixels(px, 0, N, 0, 0, N, N)
        var h = hashStr(S.seed) or 1
        val amp = if (N < 96) 3.0 else 6.0
        for (i in px.indices) {
            h = h xor (h shl 13); h = h xor (h ushr 17); h = h xor (h shl 5)
            val n = ((h ushr 24) / 255.0 - 0.5) * amp
            val p = px[i]
            px[i] = Color.argb(255, u8(Color.red(p) + n), u8(Color.green(p) + n), u8(Color.blue(p) + n))
        }
        bmp.setPixels(px, 0, N, 0, 0, N, N)
    }

    /* ---------------------------------------------------------- styles */

    private fun silk(cv: Canvas, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val turn = z[7] * 0.7; val ca = cos(turn); val sa = sin(turn)
        val sc = 0.7 + (1.3 + 1.6 * sig(z[3])) * 0.35
        val wp = 0.6 + (1.4 + 2.6 * mix(sig(z[2]), M.sharp, 0.5)) * 0.35
        val ox = z[0] * 1.6 + 10; val oy = z[1] * 1.6 + 10
        val bands = 2 + floor(clamp(M.Pu * 1.2 + sig(z[6]) * 0.9, 0.0, 1.99)).toInt()
        val width = 0.02 + 0.03 * (1 - M.sharp) + 0.012 * sig(z[8])
        val la = sig(z[4]) * TAU; val lx = cos(la); val ly = sin(la)
        val gain = 1 + 0.45 * M.E
        val acc = pal.acc; val accAmt = 0.18 + 0.2 * sig(z[9])
        pixelPass(cv, N) { d, R ->
            val H = DoubleArray(R * R)
            var lo = 1.0; var hi = 0.0
            for (j in 0 until R) for (i in 0 until R) {
                val u = (i + 0.5) / R - 0.5; val v = (j + 0.5) / R - 0.5
                val x = (u * ca - v * sa) * sc + ox; val y = (u * sa + v * ca) * sc + oy
                val qx = fbm(x, y, 3); val qy = fbm(x + 5.2, y + 1.3, 3)
                val rx = fbm(x + wp * qx + 1.7, y + wp * qy + 9.2, 3); val ry = fbm(x + wp * qx + 8.3, y + wp * qy + 2.8, 3)
                val f = fbm(x + wp * rx, y + wp * ry, 3)
                H[j * R + i] = f
                if (f < lo) lo = f
                if (f > hi) hi = f
            }
            val span = (hi - lo).takeIf { it != 0.0 } ?: 1.0
            for (j in 0 until R) for (i in 0 until R) {
                val k = j * R + i; val f = (H[k] - lo) / span
                val u = (i + 0.5) / R - 0.5; val v = (j + 0.5) / R - 0.5
                val side = 0.55 + 0.45 * clamp((u * lx + v * ly) * 2.2, -1.0, 1.0)
                var rib = 0.0; var halo = 0.0
                for (b in 0 until bands) {
                    val lvl = 0.3 + (0.45 * (b + 0.5)) / bands
                    val dd = (f - lvl) / width
                    rib += exp(-dd * dd) * (1 - b * 0.12)
                    halo += exp(-dd * dd / 24)
                }
                val body = max(0.0, (f - 0.4) / 0.6).pow(1.8) * 0.5
                val vig = max(0.0, 1 - (u * u + v * v) * 2.2)
                var c = (rib * 0.85 + halo * 0.16 + body) * side * (0.35 + 0.65 * vig) * gain
                c = (c / (1 + c * 0.6)) * 1.3
                val li = (Math.round(clamp(c * 0.95).pow(0.72) * 255)).toInt() * 3
                val tint = halo * side * vig * accAmt * (1 - clamp(c))
                val o = k * 3
                d[o] = pal.lut[li] + acc.r * tint
                d[o + 1] = pal.lut[li + 1] + acc.g * tint
                d[o + 2] = pal.lut[li + 2] + acc.b * tint
            }
        }
    }

    private fun blobs(cv: Canvas, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val K = 3 + Math.round(clamp(M.Pu * 3 + sig(z[9]) * 1.4, 0.0, 4.0)).toInt()
        val rnd = Mulberry(0xb10b)
        val reg = smooth(0.45, 0.85, M.Pu)
        val a0 = z[0] * 1.3; val spread = 0.22 + 0.07 * sig(z[1])
        val cx0 = 0.5 + 0.03 * tanh(z[10]); val cy0 = 0.5 + 0.03 * tanh(z[11])
        val balls = ArrayList<DoubleArray>()
        balls += doubleArrayOf(cx0, cy0, mix(0.15 + 0.05 * sig(z[2]), 0.12, reg))
        for (k in 1 until K) {
            val angO = a0 + k * 2.39996 + (rnd.next() - 0.5) * 0.8 + 0.3 * z[13]
            val angR = a0 + (k * TAU) / (K - 1)
            val rrO = spread * (0.95 + 0.4 * rnd.next()); val rrR = spread * 0.98
            val rO = (0.07 + 0.065 * rnd.next()) * (0.85 + 0.3 * sig(z[3])); val rR = (if (k % 2 == 1) 0.095 else 0.07) - 0.004 * K
            val ang = mix(angO, angR, reg); val rr = mix(rrO, rrR, reg)
            balls += doubleArrayOf(cx0 + cos(ang) * rr * 1.15, cy0 + sin(ang) * rr, mix(rO, rR, reg))
        }
        val la = -2.2 + 0.9 * tanh(z[4] * 0.6)
        val lx = cos(la) * 0.62; val ly = sin(la) * 0.62; val lz = 0.78
        val hx = lx; val hy = ly; val hz = lz + 1; val hn = sqrt(hx * hx + hy * hy + hz * hz)
        val c0 = pal.c[0]; val c1 = pal.c[1]; val c2 = pal.c[2]; val c3 = pal.c[3]; val c4 = pal.c[4]; val acc = pal.acc
        val kz = 0.16; val T = 0.2
        pixelPass(cv, N, 192) { d, R ->
            for (j in 0 until R) for (i in 0 until R) {
                val x = (i + 0.5) / R; val y = (j + 0.5) / R
                var F = 0.0; var gx = 0.0; var gy = 0.0
                for (b in balls) {
                    val RR = b[2] * b[2] * 2.7
                    val dx = x - b[0]; val dy = y - b[1]; val q = (dx * dx + dy * dy) / RR
                    if (q >= 1) continue
                    val m = 1 - q
                    F += m * m * m
                    val kk = (-6 * m * m) / RR
                    gx += kk * dx; gy += kk * dy
                }
                val t = y
                var r = mix(c0.r, mix(c0.r, c1.r, 0.55), t); var g = mix(c0.g, mix(c0.g, c1.g, 0.55), t); var bl = mix(c0.b, mix(c0.b, c1.b, 0.55), t)
                val dc = hypot(x - cx0, y - cy0)
                val glow = exp(-dc * dc / 0.09) * 0.45 + clamp(F / T).pow(2) * 0.35
                r += (c2.r * 0.5 + acc.r * 0.15) * glow; g += (c2.g * 0.5 + acc.g * 0.15) * glow; bl += (c2.b * 0.5 + acc.b * 0.15) * glow
                val fw = hypot(gx, gy) * (1.2 / R) + 1e-4
                val cover = smooth(T - fw, T + fw, F)
                if (cover > 0) {
                    val hh = clamp((F - T) / (1 - T))
                    val h = sqrt(max(hh, 0.0025))
                    val dh = 1 / (2 * h * (1 - T))
                    var nx = -gx * dh * kz; var ny = -gy * dh * kz; var nz = 1.0
                    val nn = sqrt(nx * nx + ny * ny + nz * nz); nx /= nn; ny /= nn; nz /= nn
                    val ndl = nx * lx + ny * ly + nz * lz
                    val wrap = clamp((ndl + 0.35) / 1.35)
                    val spec = clamp((nx * hx + ny * hy + nz * hz) / hn).pow(30) * 0.85
                    val fres = (1 - nz).pow(2.2)
                    val thin = 1 - clamp(hh * 1.6)
                    val back = 0.4 + 0.6 * clamp(-ndl + 0.3)
                    val sss = (thin * 0.5 + fres * 0.7) * back
                    var sr = mix(c1.r, c3.r, wrap * wrap); var sg = mix(c1.g, c3.g, wrap * wrap); var sb = mix(c1.b, c3.b, wrap * wrap)
                    sr += acc.r * sss * 0.55 + c2.r * thin * 0.25 + c4.r * spec
                    sg += acc.g * sss * 0.55 + c2.g * thin * 0.25 + c4.g * spec
                    sb += acc.b * sss * 0.55 + c2.b * thin * 0.25 + c4.b * spec
                    r = mix(r, sr, cover); g = mix(g, sg, cover); bl = mix(bl, sb, cover)
                }
                val o = (j * R + i) * 3
                d[o] = r; d[o + 1] = g; d[o + 2] = bl
            }
        }
    }

    private class Box(val gx: Int, val gy: Int, val h: Double, val v: Double) { var glow = false }

    private fun cubes(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val n = 3 + Math.round(clamp(M.Pu * 2.2 + sig(z[9]) * 1.2, 0.0, 3.0)).toInt()
        val iso = 0.5 + 0.1 * sig(z[10])
        val cw = 0.8 / (2 * n)
        val gap = 0.07 + 0.08 * sig(z[11])
        val steps = 3 + Math.round(M.E * 3).toInt()
        val hs = (0.16 + 0.22 * M.E) * (4.0 / n) * 0.55 + 0.05
        val ox = z[0] * 1.3 + 30; val oy = z[1] * 1.3 + 30; val fr = 0.35 + 0.15 * sig(z[2])
        val leftLit = z[4] > 0
        val light = pal.light
        val bg0 = if (light) pal.c[4] else pal.c[0]; val bg1 = if (light) pal.c[3] else pal.c[1]
        fillBg(cv, if (light) bg0 else mixc(bg0, bg1, 0.25), if (light) mixc(bg0, bg1, 0.5) else bg0)
        val boxes = ArrayList<Box>()
        for (gx in 0 until n) for (gy in 0 until n) {
            val cdx = gx + 0.5 - n / 2.0; val cdy = gy + 0.5 - n / 2.0
            val center = 1 - clamp(hypot(cdx, cdy) / (n * 0.6))
            var v = fbm(gx * fr + ox, gy * fr + oy, 2) * 0.8 + center * 0.45
            v = Math.round(clamp(v - 0.1) * steps).toDouble() / steps
            boxes += Box(gx, gy, 0.02 + v * hs, v)
        }
        var top = Double.POSITIVE_INFINITY; var bot = Double.NEGATIVE_INFINITY
        for (b in boxes) { top = min(top, (b.gx + b.gy) * cw * iso - b.h); bot = max(bot, (b.gx + b.gy + 2) * cw * iso) }
        val ty = 0.5 - (top + bot) / 2; val tx = 0.5
        fun P(x: Double, y: Double, h: Double) = doubleArrayOf(tx + (x - y) * cw, ty + (x + y) * cw * iso - h)
        val order = boxes.mapIndexed { i, b -> (b.h + 0.001 * ((i * 7919) % 13)) to i }.sortedByDescending { it.first }
        val glowCount = 1 + Math.round(M.Pu * 2.5 * sig(z[12])).toInt()
        order.take(glowCount + 2).forEachIndexed { k, (_, i) ->
            if (k == 0 || (k <= glowCount && Math.floorMod(i * 31 + Math.round(z[13] * 3).toInt(), 3) != 0)) boxes[i].glow = true
        }
        val g0 = P(n / 2.0, n / 2.0, 0.0)
        fillRect(cv, radial(g0[0], g0[1], 0.0, g0[0], g0[1], 0.55, intArrayOf(
            argb(if (light) pal.c[3] else mixc(pal.c[1], pal.acc, 0.25), if (light) 0.7 else 0.8), argb(if (light) pal.c[3] else pal.c[1], 0.0))))
        val fog = if (light) pal.c[3] else pal.c[0]
        val paint = fillPaint()
        fun face(pts: List<DoubleArray>, cTop: C, cBot: C, yTop: Double, yBot: Double) {
            paint.shader = linear(0.0, yTop, 0.0, if (yBot == yTop) yTop + 1e-4 else yBot, intArrayOf(argb(cTop), argb(cBot)))
            val p = Path()
            p.moveTo(pts[0][0].toFloat(), pts[0][1].toFloat())
            for (i in 1 until pts.size) p.lineTo(pts[i][0].toFloat(), pts[i][1].toFloat())
            p.close()
            cv.drawPath(p, paint)
        }
        val sorted = boxes.sortedWith(compareBy<Box> { it.gx + it.gy }.thenBy { it.gx })
        val litT = if (light) 0.62 else 0.5; val darkT = if (light) 0.3 else 0.22; val topT = if (light) 0.97 else 0.78
        val edge = strokePaint((1.2 / N).toFloat()).apply { color = argb(pal.c[4], if (light) 0.9 else 0.35) }
        for (b in sorted) {
            val x0 = b.gx + gap; val x1 = b.gx + 1 - gap; val y0 = b.gy + gap; val y1 = b.gy + 1 - gap; val h = b.h
            val tA = P(x0, y0, h); val tB = P(x1, y0, h); val tC = P(x1, y1, h); val tD = P(x0, y1, h)
            val bC = P(x1, y1, 0.0); val bD = P(x0, y1, 0.0); val bB = P(x1, y0, 0.0)
            val lt = if (leftLit) litT else darkT; val rt = if (leftLit) darkT else litT
            val depth = 0.75 + 0.25 * ((b.gx + b.gy) / (2.0 * n - 2)).let { if (it.isNaN()) 0.0 else it }
            var lc = pal.tone(lt * depth); var rc = pal.tone(rt * depth)
            if (b.glow && !light) { lc = mixc(lc, pal.acc, 0.35); rc = mixc(rc, pal.acc, 0.25) }
            face(listOf(tD, tC, bC, bD), lc, mixc(lc, fog, 0.85), tD[1], bD[1])
            face(listOf(tC, tB, bB, bC), rc, mixc(rc, fog, 0.85), tB[1], bC[1])
            val topC = if (b.glow) (if (light) pal.acc else mixc(pal.acc, pal.c[4], 0.35)) else pal.tone(topT * (0.85 + 0.15 * depth) - (1 - b.v) * 0.12)
            if (b.glow && !light) paint.setShadowLayer((N * 0.06).toFloat() / N, 0f, 0f, argb(pal.acc, 0.9))
            face(listOf(tA, tB, tC, tD), mixc(topC, pal.c[4], 0.15), topC, tA[1], tC[1])
            paint.clearShadowLayer()
            val e = Path().apply { moveTo(tD[0].toFloat(), tD[1].toFloat()); lineTo(tC[0].toFloat(), tC[1].toFloat()); lineTo(tB[0].toFloat(), tB[1].toFloat()) }
            cv.drawPath(e, edge)
        }
        if (!light) bloom(cv, bmp, N, 0.35)
    }

    private fun shards(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val G = Math.round(clamp(7 + M.Pu * 5 + M.sharp * 3 + sig(z[9]), 7.0, 15.0)).toInt()
        val rnd = Mulberry(0x5a4d)
        val ox = z[0] * 1.4 + 50; val oy = z[1] * 1.4 + 50
        val cx = 0.5 + 0.05 * tanh(z[10]); val cy = 0.52 + 0.04 * tanh(z[11])
        val ks = 3 + floor(sig(z[12]) * 3.99).toInt()
        val rot = z[13] * 0.8; val R0 = 0.3 + 0.08 * sig(z[2])
        val stretch = 1 + 0.45 * sig(z[3])
        val rug = 0.1 + 0.25 * M.sharp
        fun height(x: Double, y: Double): Double {
            val dx = x - cx; val dy = (y - cy) / stretch
            var dmax = Double.NEGATIVE_INFINITY
            for (k in 0 until ks) { val a = rot + (k * TAU) / ks; val dd = dx * cos(a) + dy * sin(a); if (dd > dmax) dmax = dd }
            val crystal = 1 - dmax / R0
            return crystal * 0.75 + (fbm(x * 3 + ox, y * 3 + oy, 2) - 0.5) * rug
        }
        val W = G + 3
        val pts = ArrayList<DoubleArray>(W * W)
        for (j in 0 until W) for (i in 0 until W) {
            val x = (i - 1.0) / G + ((rnd.next() - 0.5) * 0.75) / G
            val y = (j - 1.0) / G + ((rnd.next() - 0.5) * 0.75) / G
            pts += doubleArrayOf(x, y, max(height(x, y), -0.2) * 0.32)
        }
        val la = -2.3 + 1.0 * tanh(z[4] * 0.7)
        var L0 = cos(la) * 0.7; var L1 = sin(la) * 0.7; var L2 = 0.55
        val ln = sqrt(L0 * L0 + L1 * L1 + L2 * L2); L0 /= ln; L1 /= ln; L2 /= ln
        val contrast = 0.8 + 0.6 * M.E
        val glowA = pal.acc
        val fill = fillPaint()
        val stroke = strokePaint((0.9 / N).toFloat()).apply { strokeJoin = Paint.Join.ROUND }
        fun tri(a: DoubleArray, b: DoubleArray, c: DoubleArray) {
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]; val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            if (nz < 0) { nx = -nx; ny = -ny; nz = -nz }
            val nn = sqrt(nx * nx + ny * ny + nz * nz).takeIf { it != 0.0 } ?: 1.0; nx /= nn; ny /= nn; nz /= nn
            val ndl = nx * L0 + ny * L1 + nz * L2
            val hz = (a[2] + b[2] + c[2]) / 3 / 0.32
            val mx = (a[0] + b[0] + c[0]) / 3; val my = (a[1] + b[1] + c[1]) / 3
            val inside = smooth(-0.05, 0.12, hz)
            val spec = clamp(ndl).pow(14)
            var t = clamp(0.08 + 0.55 * clamp(ndl) * contrast + 0.28 * spec * contrast)
            t = mix(0.04 + 0.12 * clamp(ndl), t, inside)
            val halo = exp(-((mx - cx).pow(2) + ((my - cy) / stretch).pow(2)) / 0.05) * (1 - inside)
            var col = pal.tone(t + halo * 0.18)
            val rim = clamp(-ndl + 0.15) * inside * (0.5 + 0.5 * clamp(hz))
            col = mixc(col, glowA, clamp(rim * 0.9 + halo * 0.15))
            val s = argb(col)
            fill.color = s; stroke.color = s
            val p = Path().apply { moveTo(a[0].toFloat(), a[1].toFloat()); lineTo(b[0].toFloat(), b[1].toFloat()); lineTo(c[0].toFloat(), c[1].toFloat()); close() }
            cv.drawPath(p, fill); cv.drawPath(p, stroke)
        }
        for (j in 0 until W - 1) for (i in 0 until W - 1) {
            val a = pts[j * W + i]; val b = pts[j * W + i + 1]; val c = pts[(j + 1) * W + i]; val d = pts[(j + 1) * W + i + 1]
            if ((i + j + (if (z[14] > 0) 1 else 0)) % 2 == 1) { tri(a, b, d); tri(a, d, c) } else { tri(a, b, c); tri(b, d, c) }
        }
        bloom(cv, bmp, N, 0.22 + 0.2 * M.E)
    }

    private fun planes(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val L = 4 + Math.round(clamp(sig(z[9]) * 2 + M.Pu * 2, 0.0, 3.0)).toInt()
        val light = pal.light
        val hy = 0.38 + 0.14 * sig(z[5])
        val sx = 0.5 + 0.24 * tanh(z[0] * 0.6); val sr = 0.065 + 0.055 * sig(z[2])
        val sy = hy - sr * (0.3 + 1.6 * sig(z[1]))
        val ox = z[3] * 2 + 70; val oy = z[6] * 2
        val dark = pal.c[0]
        val sky0 = if (light) pal.c[4] else pal.c[0]; val sky1 = if (light) pal.c[3] else mixc(pal.c[1], pal.c[2], 0.3)
        // The sky stops at the horizon; below it the gradient's end colour continues.
        fillRect(cv, linear(0.0, 0.0, 0.0, hy, intArrayOf(argb(sky0), argb(sky1))))
        val sunC = if (light) pal.acc else mixc(pal.c[4], pal.acc, 0.3)
        fillRect(cv, radial(sx, sy, 0.0, sx, sy, 0.65, intArrayOf(
            argb(if (light) pal.acc else pal.c[3], if (light) 0.22 else 0.5), argb(if (light) pal.c[3] else pal.c[2], if (light) 0.1 else 0.22), argb(sky1, 0.0)),
            floatArrayOf(0f, 0.3f, 1f)))
        cv.drawCircle(sx.toFloat(), sy.toFloat(), (sr * 1.2).toFloat(), fillPaint().apply {
            shader = radial(sx, sy, sr * 0.7, sx, sy, sr * 1.2, intArrayOf(argb(sunC, 1.0), argb(sunC, 0.0)))
        })
        val haze = if (light) pal.c[3] else mixc(pal.c[2], pal.c[3], 0.4)
        val far = mixc(haze, sky1, if (light) 0.3 else 0.7); val near = if (light) pal.c[0] else mixc(pal.c[1], dark, 0.82)
        val scale = (0.75 + 0.5 * sig(z[4])) * (0.8 + 0.45 * M.sharp)
        fun baseOf(d: Double) = hy + 0.025 + (1 - hy) * 0.86 * d.pow(1.3)
        for (i in 0 until L) {
            val d = i.toDouble() / (L - 1)
            val base = baseOf(d); val next = if (i < L - 1) baseOf((i + 1.0) / (L - 1)) else 1.05
            val amp = mix(0.24, 0.09, d) * scale
            val freq = mix(3.4, 1.5, d) * (0.75 + 0.7 * M.sharp)
            val ys = DoubleArray(65)
            var yTop = 1.0
            for (k in 0..64) {
                val x = k / 64.0
                val nv = 0.5 + 0.5 * tanh((fbm(x * freq + ox + i * 3.7, oy + i * 1.9, 3) - 0.5) * 3.5)
                val ridged = (1 - abs(2 * fbm(x * freq * 2.3 + ox + 9.1, oy + i * 2.7, 2) - 1)).pow(2)
                val y = base - amp * (nv + M.sharp * 0.55 * (ridged - 0.4))
                ys[k] = y
                if (y < yTop) yTop = y
            }
            val col = mixc(far, near, d.pow(0.6))
            val fogC = mixc(col, haze, if (light) 0.45 else 0.28 * (1 - d) + 0.06)
            val p = Path().apply {
                moveTo(0f, 1.02f)
                for (k in 0..64) lineTo(k / 64f, ys[k].toFloat())
                lineTo(1f, 1.02f); close()
            }
            cv.drawPath(p, fillPaint().apply { shader = linear(0.0, yTop, 0.0, max(yTop + 0.02, next), intArrayOf(argb(col, 0.98), argb(fogC, 0.98))) })
            if (i < 2) {
                val rc = if (light) pal.c[4] else mixc(pal.c[4], pal.acc, 0.25)
                val ra = (if (light) 0.8 else 0.9) * (if (i != 0) 0.45 else 1.0)
                val ridge = Path().apply { moveTo(0f, ys[0].toFloat()); for (k in 1..64) lineTo(k / 64f, ys[k].toFloat()) }
                cv.drawPath(ridge, strokePaint((1.3 / N + 0.002).toFloat()).apply {
                    shader = linear(sx - 0.5, 0.0, sx + 0.5, 0.0, intArrayOf(argb(rc, 0.0), argb(rc, ra), argb(rc, 0.0)), floatArrayOf(0f, 0.5f, 1f))
                })
            }
        }
        if (!light) bloom(cv, bmp, N, 0.3)
    }

    private class Ring(val rr: Double, val w: Double, val isAcc: Boolean, val t: Double, val dash: Boolean)

    private fun rings(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val cx = 0.5 + 0.035 * tanh(z[0]); val cy = 0.5 + 0.035 * tanh(z[1])
        val r0 = 0.12 + 0.06 * sig(z[2]) - 0.015 * M.Pu
        val K = 3 + Math.round(clamp(M.Pu * 3.5 + sig(z[9]) * 1.5, 0.0, 5.0)).toInt()
        val tilt = 0.2 + 0.3 * sig(z[10]); val rot = tanh(z[11]) * 0.55
        val outer = 0.46; val spacing = (outer - r0 * 1.35) / K
        val rnd = Mulberry(0x0b17)
        val dashed = M.Pu > 0.55 || M.bpm != null
        val beats = if (M.bpm != null) max(8, Math.round(M.bpm / 8).toInt() * 2) else 8 + Math.round(M.Pu * 16).toInt()
        val la = -2.3 + 0.8 * tanh(z[4] * 0.7); val lx = cos(la); val ly = sin(la)
        fillRect(cv, argb(pal.c[0]))
        fillRect(cv, radial(cx, cy, 0.0, cx, cy, 0.62, intArrayOf(argb(mixc(pal.c[1], pal.c[2], 0.5), 0.9), argb(pal.c[0], 0.0))))
        val list = ArrayList<Ring>()
        for (k in 0 until K) {
            val rr = r0 * 1.35 + (k + 0.6) * spacing
            val w = spacing * (0.18 + 0.42 * rnd.next()) * (1.15 - 0.4 * M.sharp)
            val isAcc = k == floor(sig(z[12]) * K).toInt()
            val t = 0.45 + 0.5 * rnd.next()
            list += Ring(rr, w, isAcc, t, dashed && rnd.next() < 0.6)
        }
        fun strokeRing(ring: Ring, a0: Double, a1: Double, front: Boolean) {
            val col = if (ring.isAcc) pal.acc else pal.tone(ring.t)
            val p = strokePaint(max(ring.w, 1.4 / N).toFloat()).apply { color = argb(col, if (front) 0.95 else 0.45); strokeCap = Paint.Cap.BUTT }
            if (ring.dash) {
                val circ = TAU * ring.rr * (1 + tilt) / 2
                val seg = circ / beats
                p.pathEffect = DashPathEffect(floatArrayOf((seg * 0.55).toFloat(), (seg * 0.45).toFloat()), 0f)
            }
            if (front && ring.isAcc) p.setShadowLayer((N * 0.04).toFloat() / N, 0f, 0f, argb(pal.acc, 0.8))
            cv.save()
            cv.rotate(Math.toDegrees(rot).toFloat(), cx.toFloat(), cy.toFloat())
            val path = Path().apply {
                addArc(RectF((cx - ring.rr).toFloat(), (cy - ring.rr * tilt).toFloat(), (cx + ring.rr).toFloat(), (cy + ring.rr * tilt).toFloat()),
                    Math.toDegrees(a0).toFloat(), Math.toDegrees(a1 - a0).toFloat())
            }
            cv.drawPath(path, p)
            cv.restore()
        }
        for (ring in list) strokeRing(ring, PI, TAU, false)
        cv.drawCircle(cx.toFloat(), cy.toFloat(), r0.toFloat(), fillPaint().apply {
            shader = radial(cx + lx * r0 * 0.45, cy + ly * r0 * 0.45, r0 * 0.05, cx, cy, r0,
                intArrayOf(argb(pal.c[4]), argb(pal.c[3]), argb(pal.c[2]), argb(pal.c[1])), floatArrayOf(0f, 0.25f, 0.6f, 1f))
        })
        cv.save()
        cv.clipPath(Path().apply { addCircle(cx.toFloat(), cy.toFloat(), r0.toFloat(), Path.Direction.CW) })
        cv.drawRect(UNIT, fillPaint().apply {
            shader = radial(cx + lx * r0 * 0.35, cy + ly * r0 * 0.35, r0 * 0.75, cx + lx * r0 * 0.2, cy + ly * r0 * 0.2, r0 * 1.25, intArrayOf(argb(pal.acc, 0.0), argb(pal.acc, 0.85)))
            blendMode = BlendMode.PLUS
        })
        cv.restore()
        for (ring in list) strokeRing(ring, 0.0, PI, true)
        bloom(cv, bmp, N, 0.4)
    }

    private fun halftone(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val G = Math.round(clamp(17 + M.Pu * 9 + sig(z[9]) * 6, 16.0, 32.0)).toInt()
        val ang = (15 + 30 * sig(z[10])) * (PI / 180); val ca = cos(ang); val sa = sin(ang)
        val scx = 0.5 + 0.07 * tanh(z[0]); val scy = 0.47 + 0.06 * tanh(z[1]); val SR = 0.27 + 0.08 * sig(z[2])
        val la = -2.3 + 0.9 * tanh(z[4] * 0.7); val lx = cos(la) * 0.75; val ly = sin(la) * 0.75; val lz = 0.66
        val ox = z[3] * 2 + 90; val oy = z[6] * 2 + 90
        val waveF = 7 + 8 * sig(z[11]); val waveA = atan2(z[12], z[13])
        val wx = cos(waveA); val wy = sin(waveA)
        val light = pal.light
        fun field(x: Double, y: Double): Double {
            val dx = (x - scx) / SR; val dy = (y - scy) / SR; val r2 = dx * dx + dy * dy
            val warp = fbm(x * 2.5 + ox, y * 2.5 + oy, 2)
            var I = 0.5 + 0.5 * sin((x * wx + y * wy) * waveF * TAU * 0.25 + warp * 5)
            I *= 0.18 + 0.12 * M.E
            if (r2 < 1) {
                val nz = sqrt(1 - r2)
                val sh = clamp(dx * lx + dy * ly + nz * lz)
                val s = 0.12 + 0.88 * sh.pow(1.2)
                I = mix(I, s, smooth(1.0, 0.94, r2))
            }
            return clamp(I)
        }
        if (light) {
            fillBg(cv, pal.c[4], mixc(pal.c[4], pal.c[3], 0.6))
        } else {
            fillBg(cv, pal.c[0], mixc(pal.c[0], pal.c[1], 0.5))
            fillRect(cv, radial(scx, scy, 0.0, scx, scy, SR * 1.8, intArrayOf(argb(pal.c[1], 0.9), argb(pal.c[1], 0.0))))
        }
        val cell = 1.0 / G; val Q = 7
        fun plate(shiftX: Double, shiftY: Double, sizeOf: (Double) -> Double, colorOf: (Double) -> C, mode: BlendMode?) {
            val paths = Array(Q) { Path() }
            val used = BooleanArray(Q)
            val span = ceil(G * 0.75).toInt()
            for (j in -span..G + span) for (i in -span..G + span) {
                val gx = (i + 0.5) * cell - 0.5; val gy = (j + 0.5) * cell - 0.5
                val x = 0.5 + gx * ca - gy * sa + shiftX; val y = 0.5 + gx * sa + gy * ca + shiftY
                if (x < -cell || x > 1 + cell || y < -cell || y > 1 + cell) continue
                val I = field(x, y)
                val r = sizeOf(I) * cell * 0.62
                if (r.isNaN() || r < cell * 0.07) continue
                val q = min(Q - 1, floor(I * Q).toInt())
                paths[q].addCircle(x.toFloat(), y.toFloat(), r.toFloat(), Path.Direction.CW)
                used[q] = true
            }
            for (q in 0 until Q) if (used[q]) cv.drawPath(paths[q], fillPaint().apply { color = argb(colorOf(q / (Q - 1.0))); if (mode != null) blendMode = mode })
        }
        val off = cell * 0.28
        if (light) {
            plate(off, off * 0.6, { I -> sqrt(clamp(I - 0.45) * 1.8) * 0.8 }, { pal.acc }, BlendMode.MULTIPLY)
            plate(0.0, 0.0, { I -> sqrt(1 - I) * 1.05 }, { q -> mixc(pal.c[0], pal.c[2], q * 0.5) }, null)
        } else {
            plate(0.0, 0.0, { I -> sqrt(I) }, { q -> pal.tone(0.35 + 0.65 * q) }, null)
            plate(off, off * 0.6, { I -> sqrt(clamp(1.2 * I - 0.25)) * 0.55 * (1 - I * 0.4) }, { mixc(pal.acc, pal.c[0], 0.2) }, BlendMode.PLUS)
            bloom(cv, bmp, N, 0.25)
        }
    }

    private fun pixels(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val G = 12 + Math.round(clamp(sig(z[9]) * 4 + M.Pu * 2, 0.0, 6.0)).toInt()
        val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
        val cx = 0.5 + 0.06 * tanh(z[0]); val cy = 0.5 + 0.05 * tanh(z[1])
        val R = 0.3 + 0.08 * sig(z[2])
        val la = -2.3 + 0.9 * tanh(z[4] * 0.7); val lx = cos(la) * 0.7; val ly = sin(la) * 0.7; val lz = 0.7
        val ox = z[3] * 2 + 110; val oy = z[6] * 2 + 110
        val ringR = 1.25 + 0.25 * sig(z[10]); val ringOn = z[11] > -0.4
        val tilt = 0.3 + 0.25 * sig(z[12]); val rot = tanh(z[13]) * 0.6
        val cr = cos(rot); val srt = sin(rot)
        fillBg(cv, pal.c[0], mixc(pal.c[0], pal.c[1], 0.6))
        val cell = 1.0 / G; val gp = cell * 0.1
        val levels = arrayOf(null, pal.c[1], pal.c[2], pal.c[3], pal.c[4])
        val paint = fillPaint()
        for (j in 0 until G) for (i in 0 until G) {
            val x = (i + 0.5) * cell; val y = (j + 0.5) * cell
            val dx = (x - cx) / R; val dy = (y - cy) / R; val r2 = dx * dx + dy * dy
            var I: Double; var acc = 0
            if (r2 < 1) {
                val nz = sqrt(1 - r2)
                val sh = clamp(dx * lx + dy * ly + nz * lz)
                I = 0.2 + 0.8 * sh + (fbm(x * 4 + ox, y * 4 + oy, 2) - 0.5) * 0.25
                acc = if (clamp(1 - nz * 2.2) * clamp(-(dx * lx + dy * ly) + 0.2) > 0.12) 1 else 0
            } else {
                I = (fbm(x * 3 + ox, y * 3 + oy, 2) - 0.35) * 0.35 * M.E
            }
            if (ringOn) {
                val rx = dx * cr + dy * srt; val ry = (-dx * srt + dy * cr) / tilt
                val rd = hypot(rx, ry)
                if (abs(rd - ringR) < 0.16 / max(0.5, tilt * 2) && (ry > 0 || r2 >= 1)) { I = 0.95; acc = if (ry > 0) 0 else 1 }
            }
            val th = (BAYER[(j and 3) * 4 + (i and 3)] + 0.5) / 16
            val lv = clamp(floor(clamp(I) * 4 + th), 0.0, 4.0).toInt()
            if (lv == 0 && acc == 0) continue
            val col = if (acc == 1) pal.acc else levels[lv]!!
            paint.color = argb(col)
            cv.drawRect((i * cell + gp).toFloat(), (j * cell + gp).toFloat(), (i * cell + cell - gp).toFloat(), (j * cell + cell - gp).toFloat(), paint)
        }
        bloom(cv, bmp, N, 0.55)
    }

    private fun flow(cv: Canvas, bmp: Bitmap, N: Int, S: Prepared) {
        val z = S.z; val M = S.M; val pal = S.pal
        val count = Math.round(240 + 380 * M.Pu + 120 * M.E).toInt()
        val steps = 22 + Math.round(16 * (1 - M.sharp)).toInt()
        val step = 0.008
        val cx = 0.5 + 0.08 * tanh(z[0]); val cy = 0.5 + 0.08 * tanh(z[1])
        val swirl = (0.55 + 0.8 * sig(z[2])) * (if (z[3] > 0) 1 else -1)
        val fr = 1.4 + 1.6 * sig(z[6]) + 1.2 * M.sharp
        val ox = z[7] * 2 + 130; val oy = z[8] * 2 + 130
        val pull = 0.25 + 0.2 * sig(z[9])
        val rnd = Mulberry(0xf10f)
        fillBg(cv, pal.c[0], mixc(pal.c[0], pal.c[1], 0.45))
        fillRect(cv, radial(cx, cy, 0.0, cx, cy, 0.5, intArrayOf(argb(pal.c[2], 0.55), argb(pal.c[1], 0.35), argb(pal.c[1], 0.0)), floatArrayOf(0f, 0.4f, 1f)))
        val p = strokePaint(0f).apply { blendMode = BlendMode.PLUS; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        for (q in 0 until count) {
            var x = rnd.next() * 1.1 - 0.05; var y = rnd.next() * 1.1 - 0.05
            val isAcc = rnd.next() < 0.14
            val wid = (0.9 + 1.8 * rnd.next()) / N + 0.0015
            val d0 = hypot(x - cx, y - cy)
            val t = 0.35 + 0.6 * exp(-(d0 * d0) / 0.08) + 0.1 * rnd.next()
            val col = if (isAcc) pal.acc else pal.tone(t)
            p.color = argb(col, 0.2 + 0.4 * exp(-(d0 * d0) / 0.06))
            p.strokeWidth = wid.toFloat()
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            for (s in 0 until steps) {
                val dx = x - cx; val dy = y - cy; val d2 = dx * dx + dy * dy
                val a = (fbm(x * fr + ox, y * fr + oy, 2) - 0.5) * TAU * 1.5
                val vw = exp(-d2 / 0.09) * abs(swirl)
                val at = atan2(dy, dx) + (PI / 2) * sign(swirl) + pull
                val vx = mix(cos(a), cos(at), clamp(vw)); val vy = mix(sin(a), sin(at), clamp(vw))
                val vn = hypot(vx, vy).takeIf { it != 0.0 } ?: 1.0
                x += (vx / vn) * step; y += (vy / vn) * step
                path.lineTo(x.toFloat(), y.toFloat())
                if (d2 < 0.0004) break
            }
            cv.drawPath(path, p)
        }
        fillRect(cv, radial(cx, cy, 0.0, cx, cy, 0.09, intArrayOf(argb(pal.c[4], 0.85), argb(pal.c[3], 0.35), argb(pal.c[3], 0.0)), floatArrayOf(0f, 0.4f, 1f)))
        bloom(cv, bmp, N, 0.45)
    }

    /* ---------------------------------------------------------- public */

    /** Draws a cover for a song from its sound: size x size pixels. Takes tens to a few hundred milliseconds; call off the main thread. */
    fun paint(f: Features, size: Int = 320): Result {
        val N = max(16, size)
        val S = prepare(f)
        val bmp = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.save()
        cv.scale(N.toFloat(), N.toFloat())
        when (S.style) {
            "silk" -> silk(cv, N, S)
            "blobs" -> blobs(cv, N, S)
            "cubes" -> cubes(cv, bmp, N, S)
            "shards" -> shards(cv, bmp, N, S)
            "planes" -> planes(cv, bmp, N, S)
            "rings" -> rings(cv, bmp, N, S)
            "halftone" -> halftone(cv, bmp, N, S)
            "pixels" -> pixels(cv, bmp, N, S)
            else -> flow(cv, bmp, N, S)
        }
        // The finish works in plain pixels; the vignette still in cover units.
        finish(cv, bmp, N, S)
        cv.restore()
        return Result(bmp, S.style, S.pal.name)
    }

    /** The style and palette a song would get, without drawing it. */
    fun describe(f: Features): String { val S = prepare(f); return "${S.style} / ${S.pal.name}" }
}
