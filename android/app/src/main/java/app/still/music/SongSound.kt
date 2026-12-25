package app.still.music

import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * A song's own sound (DESIGN.md, Per song sound), the same on every device:
 * balance, stereo width, blend ears (crossfeed), left and right swapped,
 * volume and its own equalizer. Kept with the song in the library (`adjust`), sent home in
 * `POST /api/changes` and taken back from `GET /api/library`; the newest
 * change (`at`) wins everywhere. Absent fields are the defaults. The shared
 * contract is app/adjust.js: the same clamps, the same "changes nothing"
 * test, the same newest wins rule, the same math.
 */
@Immutable
data class Adjust(
    /** -1..1, 0 is the centre. */
    val pan: Float = 0f,
    /** 0..2: 0 is mono on both ears, 1 as recorded, 2 twice as wide. */
    val width: Float = 1f,
    /** 0..1, blend ears: each ear also hears a low passed, slightly late copy of the other side, as from speakers. */
    val feed: Float = 0f,
    val swap: Boolean = false,
    /** dB, -12..+6. */
    val gain: Float = 0f,
    /** When it was last changed (ms), by the device that changed it. */
    val at: Long = 0L,
    /** The song's own equalizer, on top of the global one: six gains in dB (-12..+12, [Eq.BANDS]); empty when flat. */
    val eq: List<Float> = emptyList(),
) {
    /** Changes nothing (adjust.js plainAdjust). */
    val isDefault: Boolean get() = pan == 0f && width == 1f && feed == 0f && !swap && gain == 0f && Eq.flat(eq)

    /** The same sound, whenever it was set. */
    fun sounds(o: Adjust) = pan == o.pan && width == o.width && feed == o.feed && swap == o.swap && gain == o.gain && Eq.same(eq, o.eq)

    /** The six gains, flat as zeros. */
    val gains: FloatArray get() = if (Eq.flat(eq)) FloatArray(Eq.BANDS.size) else eq.toFloatArray()

    /** With these gains (flat ones are left out). */
    fun withEq(g: FloatArray): Adjust = copy(eq = Eq.clean(g.toList()))

    /**
     * Each number as it reads (0.3, not 0.30000001192092896). Written over `base`, the song's stored
     * adjust, so fields this phone does not know yet (from a newer desktop) go along unchanged.
     */
    fun toJson(base: JSONObject? = null): JSONObject = (base?.let { JSONObject(it, it.keys().asSequence().toList().toTypedArray()) } ?: JSONObject())
        .put("pan", dec(pan)).put("width", dec(width)).put("feed", dec(feed)).put("swap", swap).put("gain", dec(gain)).put("at", at)
        .also { o -> if (Eq.flat(eq)) o.remove("eq") else o.put("eq", JSONArray().apply { eq.forEach { put(dec(it)) } }) }

    companion object {
        val NONE = Adjust()
        private fun dec(v: Float) = v.toString().toDouble()
        private fun num(o: JSONObject, k: String, d: Float) = (o.opt(k) as? Number)?.toDouble()?.takeIf { it.isFinite() }?.toFloat() ?: d

        /**
         * Read from a song's `adjust`, held to the contract's ranges (adjust.js cleanAdjust): null when
         * there is none or it has no valid `at` (a positive time, rounded to whole ms), as home ignores those.
         */
        fun from(o: JSONObject?): Adjust? {
            if (o == null) return null
            val at = (o.opt("at") as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return null
            return Adjust(num(o, "pan", 0f).coerceIn(-1f, 1f), num(o, "width", 1f).coerceIn(0f, 2f), num(o, "feed", 0f).coerceIn(0f, 1f),
                o.opt("swap") == true, num(o, "gain", 0f).coerceIn(-12f, 6f), Math.round(at), Eq.read(o.optJSONArray("eq")))
        }

        /**
         * The gains around the feed, in the contract's order (adjust.js adjustMatrix): swap and width as
         * a 2x2 matrix before it (M = (L + R) / 2, S = (L - R) / 2, L' = M + w S, R' = M - w S;
         * L1 = k[0] L + k[1] R, R1 = k[2] L + k[3] R), then after it balance (the far side turned down)
         * times the trim: L3 = k[4] L2, R3 = k[5] R2.
         */
        fun matrix(a: Adjust): FloatArray {
            var ll = 1f; var lr = 0f; var rl = 0f; var rr = 1f
            if (a.swap) { ll = 0f; lr = 1f; rl = 1f; rr = 0f }
            val p = (1f + a.width) / 2f; val q = (1f - a.width) / 2f
            val g = 10.0.pow(a.gain / 20.0).toFloat()
            val gl = (if (a.pan > 0f) 1f - a.pan else 1f) * g
            val gr = (if (a.pan < 0f) 1f + a.pan else 1f) * g
            return floatArrayOf(p * ll + q * rl, p * lr + q * rr, q * ll + p * rl, q * lr + p * rr, gl, gr)
        }

        /**
         * The feed's levels (adjust.js adjustFeed): `c`, the cross level, and `a`, how much the own side
         * is lowered, both in the lows. [feedPole] and [feedDelay] are its low pass (700 Hz) and delay (0.25 ms).
         */
        fun feedLevels(feed: Float): Pair<Double, Double> {
            val f = feed.toDouble().coerceIn(0.0, 1.0)
            val r = f * 10.0.pow(-FEED_DB / 20.0)
            val d = ((1 + r * r) * (1 + r).pow(2)).pow(-0.25)
            return (r * d) to (1 - d)
        }
        fun feedPole(fs: Int) = kotlin.math.exp(-2 * Math.PI * FEED_CUT / fs)
        fun feedDelay(fs: Int) = Math.round(FEED_DELAY * fs).toInt()
        const val FEED_CUT = 700.0
        const val FEED_DELAY = 0.00025
        const val FEED_DB = 6.0

        /** Newest wins (adjust.js newerAdjust): theirs replaces mine only when it is newer; an equal time keeps what is here. */
        fun newest(mine: Adjust?, theirs: Adjust?): Adjust? = when {
            mine == null -> theirs
            theirs == null -> mine
            theirs.at > mine.at -> theirs
            else -> mine
        }
    }
}

/**
 * A song's own equalizer (adjust.js, THE EQ): the global equalizer's six
 * bands (app/chain.js BANDS), each a biquad as the Web Audio spec defines
 * BiquadFilterNode, after a headroom of 60 % of the largest boost.
 */
object Eq {
    val BANDS = doubleArrayOf(60.0, 150.0, 400.0, 1000.0, 2400.0, 15000.0)
    const val Q = 1.05
    const val RANGE = 12f
    const val HEADROOM = 0.6

    fun flat(g: List<Float>) = g.isEmpty() || g.all { it == 0f }
    fun flat(g: FloatArray) = g.all { it == 0f }
    fun same(a: List<Float>, b: List<Float>) = if (flat(a)) flat(b) else a == b

    /** Six gains clamped to the range; empty when flat or not six numbers (adjust.js cleanEq). */
    fun clean(g: List<Float>): List<Float> {
        if (g.size != BANDS.size || g.any { !it.isFinite() }) return emptyList()
        val out = g.map { it.coerceIn(-RANGE, RANGE) + 0f }
        return if (flat(out)) emptyList() else out
    }

    fun read(a: JSONArray?): List<Float> {
        if (a == null || a.length() != BANDS.size) return emptyList()
        val g = (0 until a.length()).map { (a.opt(it) as? Number)?.toFloat() ?: return emptyList() }
        return clean(g)
    }

    /** The linear gain before the bands: down by 60 % of the largest boost (adjust.js eqHeadroom). */
    fun headroom(g: FloatArray): Double = 10.0.pow(-HEADROOM * maxOf(0f, g.maxOrNull() ?: 0f) / 20.0)

    /** The global presets by name (Sound.PRESETS), or "custom". */
    fun presetOf(g: FloatArray): String = Sound.PRESETS.entries.firstOrNull { (_, v) -> v.contentEquals(g) }?.key ?: "custom"

    /**
     * Band [i]'s biquad at gain [db] and rate [fs], normalised (a0 = 1), into
     * [out] at [o]: b0, b1, b2, a1, a2 (adjust.js eqBand). 0 dB is b = a.
     */
    fun band(i: Int, db: Double, fs: Int, out: DoubleArray, o: Int) {
        val w0 = 2 * Math.PI * BANDS[i] / fs
        val cw = kotlin.math.cos(w0); val sw = kotlin.math.sin(w0)
        val a = 10.0.pow(db / 40)
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        if (i == 0 || i == BANDS.size - 1) {
            val k = 2 * kotlin.math.sqrt(a) * (sw / 2 * kotlin.math.sqrt(2.0))
            if (i == 0) {
                b0 = a * ((a + 1) - (a - 1) * cw + k); b1 = 2 * a * ((a - 1) - (a + 1) * cw); b2 = a * ((a + 1) - (a - 1) * cw - k)
                a0 = (a + 1) + (a - 1) * cw + k; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - k
            } else {
                b0 = a * ((a + 1) + (a - 1) * cw + k); b1 = -2 * a * ((a - 1) + (a + 1) * cw); b2 = a * ((a + 1) + (a - 1) * cw - k)
                a0 = (a + 1) - (a - 1) * cw + k; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - k
            }
        } else {
            val al = sw / (2 * Q)
            b0 = 1 + al * a; b1 = -2 * cw; b2 = 1 - al * a; a0 = 1 + al / a; a1 = -2 * cw; a2 = 1 - al / a
        }
        out[o] = b0 / a0; out[o + 1] = b1 / a0; out[o + 2] = b2 / a0; out[o + 3] = a1 / a0; out[o + 4] = a2 / a0
    }

    /** The rate [response] works at by default (adjust.js eqResponse). */
    const val CURVE_RATE = 48000

    /** The six bands' biquads for gains [g] at [fs] into [c] (30 numbers, b0 b1 b2 a1 a2 per band). */
    fun coefficients(g: FloatArray, c: DoubleArray, fs: Int = CURVE_RATE) { for (i in BANDS.indices) band(i, g[i].toDouble(), fs, c, i * 5) }

    /**
     * What the six bands in [c] do together at [hz], in dB (adjust.js eqResponse): the shape the
     * ear hears, without the headroom, which only turns the whole song down. Allocates nothing.
     */
    fun response(c: DoubleArray, hz: Double, fs: Int = CURVE_RATE): Double {
        val w = 2 * Math.PI * hz / fs
        val c1 = kotlin.math.cos(w); val c2 = kotlin.math.cos(2 * w)
        var db = 0.0
        for (k in BANDS.indices) {
            val o = k * 5
            val b0 = c[o]; val b1 = c[o + 1]; val b2 = c[o + 2]; val a1 = c[o + 3]; val a2 = c[o + 4]
            val num = b0 * b0 + b1 * b1 + b2 * b2 + 2 * (b0 * b1 + b1 * b2) * c1 + 2 * b0 * b2 * c2
            val den = 1 + a1 * a1 + a2 * a2 + 2 * (a1 + a1 * a2) * c1 + 2 * a2 * c2
            db += 10 * kotlin.math.log10(num / den)
        }
        return db
    }

    /** The reference on one channel (adjust.js eqSamples): headroom, then the six bands from silence. */
    fun samples(x: FloatArray, g: FloatArray, fs: Int): FloatArray {
        if (flat(g)) return x.copyOf()
        val c = DoubleArray(BANDS.size * 5)
        for (i in BANDS.indices) band(i, g[i].toDouble(), fs, c, i * 5)
        val z = DoubleArray(BANDS.size * 2)
        val h = headroom(g)
        return FloatArray(x.size) { n ->
            var v = x[n] * h
            for (k in BANDS.indices) {
                val o = k * 5
                val y = c[o] * v + z[k * 2]
                z[k * 2] = c[o + 1] * v - c[o + 3] * y + z[k * 2 + 1]
                z[k * 2 + 1] = c[o + 2] * v - c[o + 4] * y
                v = y
            }
            v.toFloat()
        }
    }
}

/** Every song's sound as the player reads it, from any thread. */
object SongSound {
    @Volatile private var all: Map<String, Adjust> = emptyMap()
    /** The song a slider is moving right now, heard before it is kept. */
    @Volatile private var live: Pair<String, Adjust>? = null

    fun of(id: String): Adjust? = live?.takeIf { it.first == id }?.second ?: all[id]

    /** The library's songs changed: read their sounds again (cheap, each song parses its own once). */
    fun index(tracks: List<Track>) {
        val m = HashMap<String, Adjust>()
        for (t in tracks) t.adjust?.let { m[t.id] = it }
        all = m
    }

    /** While a finger moves a slider: heard at once, kept when it lets go. */
    /** Its sound moved by hand (the sound sheet here, or another device's): for the song that plays, a touch once a listen. */
    fun live(id: String, a: Adjust) { live = id to a; Touches.tuned(id) }
    fun settle() { live = null }

    /** What goes home in POST /api/changes: `tracks: [{ id, adjust }]`. */
    fun changes(log: JSONObject): JSONArray {
        val out = JSONArray()
        for (id in log.keys()) log.optJSONObject(id)?.let { out.put(JSONObject().put("id", id).put("adjust", it)) }
        return out
    }

    /** The /api/changes answer says home keeps `adjust` (a home from before per song sound does not). */
    fun kept(said: Any?): Boolean = (said as? JSONObject)?.optJSONArray("fields")?.let { f -> (0 until f.length()).any { f.optString(it) == "adjust" } } == true

    /**
     * A song from home meets this phone's copy (`mine`, its stored `adjust`): the newer sound goes into
     * its raw song (changed in place), whole, with any fields this phone does not know. True when this
     * phone's unsent word is now settled: home has it, or something newer.
     */
    fun merge(raw: JSONObject, mine: JSONObject?, pending: JSONObject?): Boolean {
        val theirs = Adjust.from(raw.optJSONObject("adjust"))
        val my = Adjust.from(mine)
        if (my != null && Adjust.newest(my, theirs) === my) raw.put("adjust", JSONObject(mine, mine!!.keys().asSequence().toList().toTypedArray()))
        return pending != null && theirs != null && pending.optLong("at") <= theirs.at
    }
}

/**
 * The player's half: ExoPlayer hands every song's sound through this on its
 * way to the speaker (PlaybackService adds it to the audio sink). Each frame
 * goes through the song's own equalizer while it has one (six biquads per
 * side after a headroom, [Eq]), a 2x2 matrix (swap, width), the feed when it
 * is on (a one pole low pass and a 0.25 ms delay per side, adjust.js
 * feedSamples), and one gain per side (balance and volume), so it costs next
 * to nothing; at the defaults the sound is copied through untouched. The
 * audio sink drains and flushes its processors at every new song, gapless
 * ones too, with that song's place in the timeline, so a song's sound starts
 * exactly on its first sample. Every buffer asks for the song's sound anew,
 * so a slider is heard while it moves; changes glide over 50 ms (the
 * equalizer's bands are worked out anew every 32 frames of the glide), so a
 * slider never clicks.
 *
 * The song's level is one static gain in the same place: Even out loudness
 * and the global equalizer's headroom ([level], read at the song's start and
 * again only when a setting changes, [relevel]) with the song's own Volume,
 * turned up no further than its loudest sample allows (Leveling.songGain).
 * Nothing here follows the music's loudness: no compressor, no limiter, no
 * envelope; a loud bar after a quiet one passes at the very same gain. When
 * gain, width, the feed or an equalizer boost could still push past full
 * scale, a soft knee above -0.5 dBFS bends just those samples under it, sample
 * by sample, as a last guard against clipping.
 */
@OptIn(UnstableApi::class)
class SongSoundProcessor(
    private val level: (String) -> SongLevel = { SongLevel.NONE },
    private val lookup: (String) -> Adjust? = SongSound::of,
) : BaseAudioProcessor() {
    /** The song whose sound is passing through now. */
    @Volatile internal var song: String? = null
    private var target: Adjust = Adjust.NONE
    /** The song's level, read at every flush; its peak only when the song starts, so one measured meanwhile counts from its next start. */
    private var lev = SongLevel.NONE
    /** The gain (dB) [target] was aimed with. */
    private var aimedGain = 0f
    @Volatile private var relevelAsked = false
    /** Now and where it glides to: matrix (4), gain per side (2), the feed's cross `c` and own side `a` (2). */
    private val cur = coefficients(Adjust.NONE)
    private var to = coefficients(Adjust.NONE)
    private val step = FloatArray(K)
    private var left = 0
    private var jump = true
    private var limit = false
    // The feed: its low pass's pole, delay in frames, filter state per side and the delay lines.
    private var pole = 0.0
    private var delay = 0
    private var yl = 0.0; private var yr = 0.0
    private var dl = DoubleArray(1); private var dr = DoubleArray(1)
    private var dpos = 0
    /** Frames the feed keeps running after it reaches off, so what is still in its filter and delay plays out. */
    private var tail = 0
    // The equalizer: gains now, where they glide to and by how much a frame; the bands' coefficients
    // (b0, b1, b2, a1, a2 each) and the headroom for the gains now, and each side's filter state.
    private val eqNow = DoubleArray(Eq.BANDS.size)
    private val eqTo = DoubleArray(Eq.BANDS.size)
    private val eqStep = DoubleArray(Eq.BANDS.size)
    private val eqC = DoubleArray(Eq.BANDS.size * 5)
    private var eqH = 1.0
    private val zl = DoubleArray(Eq.BANDS.size * 2)
    private val zr = DoubleArray(Eq.BANDS.size * 2)
    private var eqOn = false
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        // 16 bit and float, stereo and mono (which leaves as stereo, so balance works on it too); anything else passes by.
        if (e != C.ENCODING_PCM_16BIT && e != C.ENCODING_PCM_FLOAT || inputAudioFormat.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, e)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // A flush comes with each new song (and each seek): which one it is, from the player's own timeline.
        val uid = streamMetadata.periodUid
        val tl = streamMetadata.timeline
        val id = if (uid == null || tl.isEmpty) null else runCatching {
            val w = tl.getPeriodByUid(uid, period).windowIndex
            tl.getWindow(w, window).mediaItem.mediaId
        }.getOrNull()
        // The level is read anew; its peak only when the song starts from its beginning or another song comes.
        // The sink also flushes mid song (seeks, timing checks): a peak measured meanwhile waits for the next start.
        val fresh = id != song || streamMetadata.positionOffsetUs <= 0L
        id?.let { song = it }
        val now = levelOf(song)
        lev = if (fresh) now else now.copy(peak = lev.peak)
        relevelAsked = false
        if (BuildConfig.DEBUG) android.util.Log.d("StillSound", "flush: $song ${song?.let(lookup)} $lev")
        val fs = inputAudioFormat.sampleRate
        if (fs > 0) {
            pole = Adjust.feedPole(fs)
            delay = Adjust.feedDelay(fs)
            if (dl.size != maxOf(delay, 1)) { dl = DoubleArray(maxOf(delay, 1)); dr = DoubleArray(maxOf(delay, 1)) }
        }
        clearFeed()
        clearEq()
        jump = true
    }

    override fun onReset() { song = null; lev = SongLevel.NONE; jump = true; clearFeed(); clearEq() }

    /** A setting changed (Even out loudness, its level, the equalizer): the song's level is read again and glided to. Its peak stays as it was at its start. */
    fun relevel() { relevelAsked = true }

    private fun levelOf(id: String?): SongLevel = id?.let { runCatching { level(it) }.getOrNull() } ?: SongLevel.NONE

    /** The feed starts from silence, as feedSamples does at a song's start. */
    private fun clearFeed() { yl = 0.0; yr = 0.0; dl.fill(0.0); dr.fill(0.0); dpos = 0; tail = 0 }
    /** So does the equalizer (eqSamples). */
    private fun clearEq() { zl.fill(0.0); zr.fill(0.0) }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val start = inputBuffer.position()
        val end = inputBuffer.limit()
        if (start == end) return
        val relevel = relevelAsked
        if (relevel) { relevelAsked = false; lev = levelOf(song).copy(peak = lev.peak) }
        val a = song?.let(lookup) ?: Adjust.NONE
        val changed = jump || !a.sounds(target)
        if (changed || relevel) {
            val g = Leveling.songGain(lev, a).toFloat()
            if (changed || g != aimedGain) aim(a, g, glide = !jump)
        }
        jump = false
        val inCh = inputAudioFormat.channelCount
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytes = if (float) 4 else 2
        val frames = (end - start) / (bytes * inCh)
        val out = replaceOutputBuffer(frames * bytes * 2)
        if (inCh == 2 && left == 0 && tail == 0 && !eqOn && plain(cur)) { out.put(inputBuffer); out.flip(); if (BuildConfig.DEBUG) meter(out, float); return }
        var m0 = cur[0]; var m1 = cur[1]; var m2 = cur[2]; var m3 = cur[3]; var gl = cur[4]; var gr = cur[5]; var c = cur[6]; var lo = cur[7]
        val feeding = c != 0f || lo != 0f || to[6] != 0f || to[7] != 0f || tail > 0
        val x = pole; val x1 = 1 - pole; val n = delay
        val eq = eqOn
        val nb = Eq.BANDS.size
        val fs = inputAudioFormat.sampleRate
        for (i in 0 until frames) {
            if (left > 0) {
                left--
                if (left == 0) { m0 = to[0]; m1 = to[1]; m2 = to[2]; m3 = to[3]; gl = to[4]; gr = to[5]; c = to[6]; lo = to[7] }
                else { m0 += step[0]; m1 += step[1]; m2 += step[2]; m3 += step[3]; gl += step[4]; gr += step[5]; c += step[6]; lo += step[7] }
                if (eq) {
                    if (left == 0) eqTo.copyInto(eqNow) else for (k in 0 until nb) eqNow[k] += eqStep[k]
                    if (left == 0 || left % EQ_EVERY == 0) eqCoefficients(fs)
                }
            }
            var l: Float; var r: Float
            if (float) { l = inputBuffer.getFloat(); r = if (inCh == 2) inputBuffer.getFloat() else l }
            else { l = inputBuffer.getShort() / 32768f; r = if (inCh == 2) inputBuffer.getShort() / 32768f else l }
            if (eq) { l = biquads(l, zl); r = if (inCh == 2) biquads(r, zr) else l }
            var ol = m0 * l + m1 * r
            var or = m2 * l + m3 * r
            if (feeding) {
                // adjust.js feedSamples: each side's low passed mix of the other side less its own, 0.25 ms late.
                yl = x1 * (c * or - lo * ol) + x * yl
                yr = x1 * (c * ol - lo * or) + x * yr
                val pl: Double; val pr: Double
                if (n == 0) { pl = yl; pr = yr } else { pl = dl[dpos]; pr = dr[dpos]; dl[dpos] = yl; dr[dpos] = yr; dpos = if (dpos + 1 == n) 0 else dpos + 1 }
                ol = (ol + pl).toFloat(); or = (or + pr).toFloat()
                if (c == 0f && lo == 0f) { if (tail > 0) tail-- } else tail = TAIL
            }
            ol *= gl; or *= gr
            if (limit) { ol = soft(ol); or = soft(or) }
            if (float) { out.putFloat(ol); out.putFloat(or) } else { out.putShort(pcm16(ol)); out.putShort(pcm16(or)) }
        }
        cur[0] = m0; cur[1] = m1; cur[2] = m2; cur[3] = m3; cur[4] = gl; cur[5] = gr; cur[6] = c; cur[7] = lo
        if (tail == 0 && c == 0f && lo == 0f) { yl = 0.0; yr = 0.0; dl.fill(0.0); dr.fill(0.0); dpos = 0 }
        // Flat again and settled: the equalizer leaves (a band at 0 dB passed the sound as it was), from silence next time.
        if (eqOn && left == 0 && eqNow.all { it == 0.0 }) { eqOn = false; clearEq() }
        if (left == 0 && tail == 0 && !louder(cur) && !boosts(eqNow)) limit = false
        inputBuffer.position(end)
        out.flip()
        if (BuildConfig.DEBUG) meter(out, float)
    }

    /** One sample of one side through the headroom and the six bands (direct form II transposed, adjust.js eqSamples). */
    private fun biquads(s: Float, z: DoubleArray): Float {
        var v = s * eqH
        var o = 0
        for (k in 0 until Eq.BANDS.size) {
            val y = eqC[o] * v + z[k * 2]
            z[k * 2] = eqC[o + 1] * v - eqC[o + 3] * y + z[k * 2 + 1]
            z[k * 2 + 1] = eqC[o + 2] * v - eqC[o + 4] * y
            v = y
            o += 5
        }
        return v.toFloat()
    }

    private fun eqCoefficients(fs: Int) {
        val g = FloatArray(eqNow.size) { eqNow[it].toFloat() }
        for (k in eqNow.indices) Eq.band(k, eqNow[k], fs, eqC, k * 5)
        eqH = Eq.headroom(g)
    }

    /* Test builds only: each second's level per side and how alike the sides are, in the log (StillSound), to check the sound on a device. */
    private var mFrames = 0; private var mL = 0.0; private var mR = 0.0; private var mLR = 0.0

    private fun meter(out: ByteBuffer, float: Boolean) {
        val n = out.remaining() / (if (float) 8 else 4)
        for (i in 0 until n) {
            val l: Float; val r: Float
            if (float) { l = out.getFloat(i * 8); r = out.getFloat(i * 8 + 4) } else { l = out.getShort(i * 4) / 32768f; r = out.getShort(i * 4 + 2) / 32768f }
            mL += l * l; mR += r * r; mLR += l * r
        }
        mFrames += n
        if (mFrames < inputAudioFormat.sampleRate) return
        fun db(x: Double) = if (x <= 1e-12) "-inf" else String.format(java.util.Locale.ROOT, "%.1f", 10 * kotlin.math.log10(x / mFrames))
        val corr = if (mL > 0 && mR > 0) mLR / kotlin.math.sqrt(mL * mR) else 0.0
        android.util.Log.d("StillSound", "meter $song L ${db(mL)} dB R ${db(mR)} dB corr ${String.format(java.util.Locale.ROOT, "%.2f", corr)} ${if (plain(cur) && !eqOn) "plain" else "k ${cur.joinToString(",") { String.format(java.util.Locale.ROOT, "%.3f", it) }}${if (eqOn) " eq ${eqNow.joinToString(",")}" else ""}"}")
        mFrames = 0; mL = 0.0; mR = 0.0; mLR = 0.0
    }

    /** Toward a new sound, `gain` dB its whole gain: at once on a new song or a seek, else over 50 ms. */
    private fun aim(a: Adjust, gain: Float, glide: Boolean) {
        target = a
        aimedGain = gain
        to = coefficients(a.copy(gain = gain))
        val g = a.gains
        for (k in eqTo.indices) eqTo[k] = g[k].toDouble()
        val fs = inputAudioFormat.sampleRate
        val n = if (glide) (fs * RAMP_S).roundToInt().coerceAtLeast(1) else 0
        val eqMoves = !eqTo.contentEquals(eqNow)
        if (n == 0) {
            to.copyInto(cur); left = 0
            eqTo.copyInto(eqNow)
            eqOn = !Eq.flat(g)
            if (eqOn) eqCoefficients(fs) else clearEq()
        } else {
            for (k in 0 until K) step[k] = (to[k] - cur[k]) / n
            for (k in eqTo.indices) eqStep[k] = (eqTo[k] - eqNow[k]) / n
            left = n
            // A band starting at 0 dB from silence passes the sound as it is, so the equalizer can come in mid song.
            if (eqMoves && !eqOn) { eqOn = true; clearEq(); eqCoefficients(fs) }
        }
        if (to[6] != 0f || to[7] != 0f) tail = TAIL
        limit = louder(cur) || louder(to) || boosts(eqNow) || boosts(eqTo)
    }

    companion object {
        const val RAMP_S = 0.05
        private const val K = 8
        /** While the equalizer glides its bands are worked out anew this often (frames). */
        private const val EQ_EVERY = 32
        /** Long enough for the low pass to fade under 16 bit at any rate up to 192 kHz, plus the delay. */
        private const val TAIL = 4096
        /** As in chain.js, a peak raised exactly to the cap passes untouched. */
        private val KNEE = 10.0.pow(-Leveling.MARGIN / 20).toFloat()

        private fun coefficients(a: Adjust): FloatArray {
            val k = FloatArray(K)
            Adjust.matrix(a).copyInto(k)
            val (c, lo) = Adjust.feedLevels(a.feed)
            k[6] = c.toFloat(); k[7] = lo.toFloat()
            return k
        }

        private fun plain(k: FloatArray) = k[0] == 1f && k[1] == 0f && k[2] == 0f && k[3] == 1f && k[4] == 1f && k[5] == 1f && k[6] == 0f && k[7] == 0f
        /** Could this make a full scale input louder than full scale? The feed can (adjust.js boostsAdjust). */
        private fun louder(k: FloatArray) = k[6] != 0f || k[7] != 0f ||
            (abs(k[0]) + abs(k[1])) * abs(k[4]) > 1.0001f || (abs(k[2]) + abs(k[3])) * abs(k[5]) > 1.0001f
        /** An equalizer boost can too (the headroom takes back only 60 % of it). */
        private fun boosts(g: DoubleArray) = g.any { it > 0.0 }

        fun soft(x: Float): Float {
            val a = abs(x)
            if (a <= KNEE) return x
            val y = KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE))
            return if (x < 0) -y else y
        }

        private fun pcm16(x: Float): Short = Math.round(x * 32768f).coerceIn(-32768, 32767).toShort()
    }
}
