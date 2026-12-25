package app.still.music

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Smart crossfade's settings on the phone (app/blend-settings.js): on or off, how songs blend and how
 * much. Kept by the packs engine (a pack may change them, your own choice wins), never sent to the music home. Filter and reverb, subtle,
 * by default.
 */
object Xfade {
    private var prefs: SharedPreferences? = null
    private val listeners = mutableListOf<() -> Unit>()

    var on by mutableStateOf(true); private set
    /** "smooth", "filter", "reverb" or "both" (Crossfade.STYLES). */
    var style by mutableStateOf("both"); private set
    /** "subtle", "medium" or "strong". */
    var amount by mutableStateOf("subtle"); private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        // Kept by the packs engine (Packed): a pack may change them, your own choice wins.
        Packed.follow("Xfade") {
            val o = on; val s = style; val a = amount
            on = Packed.bool("playback.crossfade", true)
            style = Packed.text("playback.crossfadeStyle", "both").takeIf { it in Crossfade.STYLES } ?: "both"
            amount = Packed.text("playback.crossfadeAmount", "subtle").takeIf { it in Crossfade.AMOUNTS } ?: "subtle"
            if (o != on || s != style || a != amount) changed()
        }
    }

    fun useOn(v: Boolean) { on = v; Packed.set("playback.crossfade", v); changed() }
    fun useStyle(v: String) { if (v !in Crossfade.STYLES) return; style = v; Packed.set("playback.crossfadeStyle", v); changed() }
    fun useAmount(v: String) { if (v !in Crossfade.AMOUNTS) return; amount = v; Packed.set("playback.crossfadeAmount", v); changed() }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it() }
}

/**
 * Speed and reverb in the player: the turntable's speed (pitch follows it unless Keep pitch is on), from
 * 0.50x to 1.50x on a 0.05 grid, and a reverb from 0 to 100 %, for slowed and sped up listening.
 * With New speed for every song each song gets its own speed in a range, drawn from a seed of the queue
 * and the song, so going back to a song plays it at the same speed; a change by hand then holds for that
 * song only. Otherwise the speed is one for all songs and stays. Kept on this phone.
 */
object Speed {
    const val MIN = 0.5f
    const val MAX = 1.5f
    const val STEP = 0.05f

    private var prefs: SharedPreferences? = null
    private val listeners = mutableListOf<() -> Unit>()

    /** Speed and reverb in the player (the row under the controls). */
    var shown by mutableStateOf(false); private set
    /**
     * The row put away from Now Playing's menu (December 2026: "a simple way to hide and unhide the reverb and
     * speed sliders"). Only the row: the speed and the reverb play on as they are. Switching the setting starts it shown.
     */
    var hidden by mutableStateOf(false); private set
    /** The sliders are under the controls now. */
    val visible get() = shown && !hidden
    var keepPitch by mutableStateOf(false); private set
    var perSong by mutableStateOf(false); private set
    /** With New speed for every song: slowed songs get reverb too, more the slower they are. */
    var perSongReverb by mutableStateOf(false); private set
    /** With New speed for every song: speed and reverb glide into the next song's instead of jumping (FxGlide). */
    var smoothFx by mutableStateOf(false); private set
    var low by mutableFloatStateOf(0.8f); private set
    var high by mutableFloatStateOf(1.2f); private set
    /**
     * With And reverb: the reverb range slowed songs are mapped into (0..1, on the 5 % grid), [reverbLow] at 1.00x
     * and faster, [reverbHigh] at 0.70x and slower. 0 % to 75 % is the reverb as it always was.
     */
    var reverbLow by mutableFloatStateOf(REVERB_LOW); private set
    var reverbHigh by mutableFloatStateOf(REVERB_HIGH); private set
    /** The speed for every song, while New speed for every song is off. */
    var global by mutableFloatStateOf(1f); private set
    /** The reverb for every song (0..1), unless a song has its own. */
    var reverb by mutableFloatStateOf(0f); private set
    /** The queue's seed: a new queue, new speeds. */
    private var seed = 0L
    /** Changes by hand for single songs of this queue: id to speed and reverb. */
    private val own = HashMap<String, Pair<Float?, Float?>>()
    /** Bumped on every change, for screens that show the current song's speed. */
    var version by mutableStateOf(0); private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        shown = p.getBoolean("speed-shown", false)
        hidden = p.getBoolean("speed-hidden", false)
        keepPitch = p.getBoolean("speed-keep-pitch", false)
        perSong = p.getBoolean("speed-per-song", false)
        perSongReverb = p.getBoolean("speed-per-song-reverb", false)
        smoothFx = p.getBoolean("speed-smooth-fx", false)
        low = snap(p.getFloat("speed-low", 0.8f)); high = snap(p.getFloat("speed-high", 1.2f)).coerceAtLeast(low)
        reverbLow = snapReverb(p.getFloat("reverb-low", REVERB_LOW)); reverbHigh = snapReverb(p.getFloat("reverb-high", REVERB_HIGH)).coerceAtLeast(reverbLow)
        global = snap(p.getFloat("speed", 1f))
        reverb = p.getFloat("reverb", 0f).coerceIn(0f, 1f)
        seed = p.getLong("speed-seed", 0L).takeIf { it != 0L } ?: newSeed()
        runCatching { JSONObject(p.getString("speed-own", "{}")!!) }.getOrNull()?.let { o ->
            for (k in o.keys()) o.optJSONObject(k)?.let { v -> own[k] = (v.optDouble("s").takeIf { it.isFinite() }?.toFloat()) to (v.optDouble("r").takeIf { it.isFinite() }?.toFloat()) }
        }
    }

    /** On the 0.05 grid, within 0.50x and 1.50x. */
    fun snap(v: Float): Float = ((v / STEP).roundToInt() * STEP).coerceIn(MIN, MAX).let { (it * 100).roundToInt() / 100f }

    /**
     * What fits a song, learned beside it (listen/Fits.kt, docs/signals.md): a song's own setting comes before the one
     * for all songs and before a drawn one, a guess only where the song would play as recorded. Set by the app.
     */
    @Volatile var fitsOf: (() -> app.still.music.listen.Fits?)? = null
    /** Asked only while the setting is on, so the file behind it is read only then. */
    private val fits get() = fitsOf?.invoke()
    /** A hand set the speed ('s') or the reverb ('r') of song `id` from `was` to `to` (Touches, the diary and Fits hear it). */
    @Volatile var hand: ((key: Char, id: String?, to: Float, was: Float) -> Unit)? = null
    /** Whether a hand on the sliders means anything here: never while another device plays (the sliders are away then). */
    @Volatile var handsHere: () -> Boolean = { true }

    /** A value of ours as Fits keeps it: the float's own few decimals, never 0.8999999761. */
    private fun keep(v: Float): Double = Math.round(v * 1000.0) / 1000.0

    /** A guess (Fits) only while the sliders are in sight. */
    private fun guess(id: String, key: Char): Float? = if (hidden) null else fits?.guess(id, key)?.toFloat()

    /**
     * The speed song `id` plays at, with where it comes from (app/speed.js speedFrom): "off" (Speed and reverb in the
     * player is off: as recorded), "hand" (changed for this song of the queue), "song" (learned), "drawn" (New speed
     * for every song: each song of a queue gets its own from the queue's seed and its id, the same every time it comes
     * back, on the 0.05 grid between `low` and `high`), "all" (the one for every song) or "guess".
     */
    fun speedFrom(id: String?): Pair<Float, String> {
        if (!shown || id == null) return 1f to "off"
        if (perSong) own[id]?.first?.let { return it to "hand" }
        fits?.of(id, 's')?.let { return it.first.toFloat() to it.second }
        if (perSong) return drawn(seed, id, low, high) to "drawn"
        if (global == 1f) guess(id, 's')?.let { return it to "guess" }
        return global to "all"
    }

    fun of(id: String?): Float = speedFrom(id).first

    /** The reverb song `id` gets (0..1), with where it comes from (app/speed.js reverbFrom). */
    fun reverbFrom(id: String?): Pair<Float, String> {
        if (!shown) return 0f to "off"
        // A song's own reverb belongs to And reverb: with it off, what it gave single songs plays no more.
        val each = perSong && perSongReverb && id != null
        if (each) own[id]?.second?.let { return it to "hand" }
        if (id != null) fits?.of(id, 'r')?.let { return it.first.toFloat() to it.second }
        if (each) return slowedReverb(of(id), reverbLow, reverbHigh) to "drawn"
        if (id != null && reverb == 0f && !perSong) guess(id, 'r')?.let { return it to "guess" }
        return reverb to "all"
    }

    fun reverbOf(id: String?): Float = reverbFrom(id).first

    /** How song `id` sounds, for Fits and the diary. */
    fun from(id: String?): app.still.music.listen.Fits.From {
        val (s, sf) = speedFrom(id); val (r, rf) = reverbFrom(id)
        return app.still.music.listen.Fits.From(keep(s), sf, keep(r), rf)
    }

    /**
     * A hand moved the speed slider (a drag, a tap on its track, the double tap back to 1.00x, a gesture: every hand
     * comes through here): the current song (New speed for every song) or every song.
     */
    fun set(id: String?, v: Float) {
        if (!handsHere()) return
        val s = snap(v)
        val was = of(id)
        fits?.hand(id, 's', keep(s), heardOf(id))
        hand?.invoke('s', id, s, was)
        if (perSong && id != null) { own[id] = s to own[id]?.second; saveOwn() }
        else { global = s; prefs?.edit()?.putFloat("speed", s)?.apply() }
        changed()
    }

    fun setReverb(id: String?, v: Float) {
        if (!handsHere()) return
        val r = v.coerceIn(0f, 1f)
        val was = reverbOf(id)
        fits?.hand(id, 'r', keep(r), heardOf(id))
        hand?.invoke('r', id, r, was)
        if (perSong && perSongReverb && id != null) { own[id] = own[id]?.first to r; saveOwn() }
        else { reverb = r; prefs?.edit()?.putFloat("reverb", r)?.apply() }
        changed()
    }

    /** Seconds of song `id` heard in its listen now (the app sets it: the listen meter), for Fits. */
    @Volatile var heardOf: (String?) -> Double = { 0.0 }

    /** Learned settings were turned on or off, or forgotten: what songs play at may differ now. */
    fun fitsChanged() = changed()

    /**
     * Speed and reverb in the player. Switched on it starts with the row in sight; off, every song plays as recorded
     * and nothing the sliders did stays behind without a control (app/speed.js use('shown')). What Fits learned stays
     * stored, unused while it is off.
     */
    fun useShown(v: Boolean) {
        shown = v; hidden = false
        val e = prefs?.edit()?.putBoolean("speed-shown", v)?.putBoolean("speed-hidden", false)
        if (!v) { global = 1f; reverb = 0f; own.clear(); e?.putFloat("speed", 1f)?.putFloat("reverb", 0f)?.putString("speed-own", "{}") }
        e?.apply()
        changed()
    }
    fun useHidden(v: Boolean) { hidden = v; prefs?.edit()?.putBoolean("speed-hidden", v)?.apply(); changed() }
    fun useKeepPitch(v: Boolean) { keepPitch = v; prefs?.edit()?.putBoolean("speed-keep-pitch", v)?.apply(); changed() }
    fun usePerSong(v: Boolean) { perSong = v; prefs?.edit()?.putBoolean("speed-per-song", v)?.apply(); changed() }
    fun usePerSongReverb(v: Boolean) { perSongReverb = v; prefs?.edit()?.putBoolean("speed-per-song-reverb", v)?.apply(); changed() }
    fun useSmoothFx(v: Boolean) { smoothFx = v; prefs?.edit()?.putBoolean("speed-smooth-fx", v)?.apply(); changed() }

    /** Songs glide into each other's speed and reverb: Smooth FX transition, which only means something with New speed for every song. */
    fun glides() = perSong && smoothFx

    /** What song `id` sounds at on its own. */
    fun fxOf(id: String?) = Fx(of(id), reverbOf(id))
    fun useRange(lo: Float, hi: Float) {
        low = snap(minOf(lo, hi)); high = snap(maxOf(lo, hi))
        prefs?.edit()?.putFloat("speed-low", low)?.putFloat("speed-high", high)?.apply(); changed()
    }

    /** The reverb range of And reverb (0..1 each, on the 5 % grid, the low end never above the high one). */
    fun useReverbRange(lo: Float, hi: Float) {
        reverbLow = snapReverb(minOf(lo, hi)); reverbHigh = snapReverb(maxOf(lo, hi))
        prefs?.edit()?.putFloat("reverb-low", reverbLow)?.putFloat("reverb-high", reverbHigh)?.apply(); changed()
    }

    /** A new queue was started here: new speeds for its songs, and changes by hand forgotten. */
    fun newQueue() {
        newSeed()
        own.clear(); saveOwn()
        fits?.fresh()
        if (perSong) changed()
    }

    private fun newSeed(): Long {
        seed = kotlin.random.Random.nextLong().let { if (it == 0L) 1L else it }
        prefs?.edit()?.putLong("speed-seed", seed)?.apply()
        return seed
    }

    private fun saveOwn() {
        val p = prefs ?: return
        val o = JSONObject()
        for ((k, v) in own) o.put(k, JSONObject().apply { v.first?.let { put("s", it.toDouble()) }; v.second?.let { put("r", it.toDouble()) } })
        p.edit().putString("speed-own", o.toString()).apply()
    }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() { version++; listeners.toList().forEach { it() } }

    /** Tests: a known seed. */
    internal fun seedForTest(s: Long) { seed = s; own.clear() }

    /** Tests: the settings as a fresh install has them, with [shown] and [perSong], and nothing stored. */
    internal fun resetForTest(shown: Boolean = true, perSong: Boolean = false, seed: Long = 42L) {
        this.shown = shown; this.perSong = perSong; hidden = false; perSongReverb = false; smoothFx = false; keepPitch = false
        global = 1f; reverb = 0f; low = 0.8f; high = 1.2f; reverbLow = REVERB_LOW; reverbHigh = REVERB_HIGH
        this.seed = seed; own.clear()
    }

    /** "0.85x", "1x" read as "1.00x". */
    fun label(v: Float): String = String.format(java.util.Locale.ROOT, "%.2fx", v)

    fun isOne(v: Float) = abs(v - 1f) < 0.001f

    /**
     * The speed drawn for song `id` in a queue seeded `seed`: a 64 bit mix of both (splitmix64), mapped onto
     * the 0.05 steps from `lo` to `hi`, each step as likely.
     */
    fun drawn(seed: Long, id: String, lo: Float, hi: Float): Float {
        val steps = ((hi - lo) / STEP).roundToInt().coerceAtLeast(0)
        var z = seed xor (id.hashCode().toLong() * -0x61c8864680b583ebL)
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        val k = java.lang.Long.remainderUnsigned(z, (steps + 1).toLong()).toInt()
        return snap(lo + k * STEP)
    }

    /** The reverb a slowed song gets with New speed for every song and reverb: none at 1.00x and above, 25 % for every 0.10x slower, at most 75 %. */
    fun slowedReverb(speed: Float): Float = ((1f - speed) * 2.5f).coerceIn(0f, SLOWED_MAX)

    /**
     * The same, mapped into the range `lo` to `hi`: `lo` at 1.00x and faster, rising evenly as the song is slower,
     * `hi` from 0.70x down. Still tied to the song's speed, so a song gets the same reverb every time its speed
     * comes back. At 0 to 0.75 it is exactly [slowedReverb] (the scale is then exactly 1).
     */
    fun slowedReverb(speed: Float, lo: Float, hi: Float): Float = lo + slowedReverb(speed) * ((hi - lo) / SLOWED_MAX)

    /** On the 5 % grid, 0 to 100 %. */
    fun snapReverb(v: Float): Float = ((v.coerceIn(0f, 1f) / REVERB_STEP).roundToInt() * REVERB_STEP).let { (it * 100).roundToInt() / 100f }

    /** The most [slowedReverb] gives, at 0.70x. */
    const val SLOWED_MAX = 0.75f
    const val REVERB_STEP = 0.05f
    /** The reverb range's defaults: the reverb as it was before the range (0 % to 75 %). */
    const val REVERB_LOW = 0f
    const val REVERB_HIGH = SLOWED_MAX
}
