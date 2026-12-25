package app.still.music

import app.still.kit.*
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.Listening
import app.still.music.listen.SoundSpace
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Even out loudness (app.js levelRef and chain.js levelGain), independent of Android. */
object Leveling {
    val LEVELS = linkedMapOf("quiet" to -4.0, "normal" to 0.0, "loud" to 3.0)
    const val CREST = 17.0

    data class Reference(val mid: Double = Sound.TARGET, val crest: Double = CREST) {
        fun target(choice: String) = mid + (LEVELS[choice] ?: 0.0)
    }

    /** All kept songs including archived ones. Only library peakDb contributes to the statistic:
     * the local peak cache preferentially measures quiet songs and is for individual playback. */
    fun reference(tracks: List<Track>): Reference {
        val louds = ArrayList<Double>()
        val crests = ArrayList<Double>()
        for (t in tracks) {
            val loud = t.loud ?: continue
            if (t.preview || t.raw.optBoolean("web") || t.raw.optBoolean("loudFailed")) continue
            louds.add(loud)
            t.peakDb?.let { crests.add(it - loud) }
        }
        // Desktop uses the lower observation, with no interpolation or rounding in dB.
        fun at(values: ArrayList<Double>, fraction: Double, fallback: Double): Double {
            if (values.size < 20) return fallback
            values.sort()
            return values[(fraction * (values.size - 1)).toInt()]
        }
        return Reference(at(louds, .5, Sound.TARGET), at(crests, .95, CREST))
    }

    /**
     * dB a song measured at `loud` wants to reach `target`: a quiet song up as
     * far as 12 dB, a loud one down as far as 12 dB; an unmeasured song plays
     * as it is. How far up it really goes is [cap]'s: never past its own peak.
     */
    fun gain(loud: Double?, target: Double = Sound.TARGET): Double = if (loud == null) 0.0 else (target - loud).coerceIn(-12.0, 12.0)

    /** How far under full scale a turned up song's own loudest sample stays (dB). */
    const val MARGIN = 0.5

    /** chain.js peakRoom with head = 0. Android media volume and deck fades follow the
     * processor. A song's own Volume is applied after this cap, in the same static gain. */
    fun room(peak: Double?): Double = if (peak == null || !peak.isFinite()) 0.0 else max(0.0, -peak - MARGIN)

    /** Use the estimated peak only for automatic levelling. Manual boosts require a measured peak to cap them. */
    fun cap(db: Double, peak: Double?, estimate: Double? = null): Double =
        if (db <= 0.0) db else min(db, room(peak ?: estimate))

    /** chain.js songUp: the song EQ has already reserved 60% of its largest boost. */
    fun songUp(a: Adjust): Double {
        val width = if (a.width > 1f) 20 * log10(a.width.toDouble()) else 0.0
        val eq = max(0f, a.eq.maxOrNull() ?: 0f)
        return max(0f, a.gain) + Eq.HEADROOM * (width + 1.3 * a.feed) + (1 - Eq.HEADROOM) * eq
    }

    /**
     * chain.js levelOf, including the song's volume and the global EQ preamp in our
     * single static gain. Cap levelling first, so lowering Volume still works on a
     * peak-limited song. With no peak, manual settings stay as asked.
     */
    fun songGain(level: SongLevel, a: Adjust): Double {
        val peak = level.peak
        var db = cap(level.db, peak, level.estimate)
        if (peak != null && peak.isFinite()) {
            val up = songUp(a) + (1 - Eq.HEADROOM) * level.eqTop
            db = min(db, room(peak) - up)
        }
        return db + a.gain - Eq.HEADROOM * level.eqTop
    }
}

/** Keep the estimate separate so a measurement made during playback can wait for the next start. */
data class SongLevel(val db: Double = 0.0, val peak: Double? = null, val eqTop: Double = 0.0, val estimate: Double? = null) {
    companion object { val NONE = SongLevel() }
}

/** Songs that sound alike, named after what they sound like (sound.js mixes). */
data class Mix(val id: String, val name: String, val tracks: List<Track>, val sub: String? = null)

/**
 * The mix a page shows once the library was clustered anew (a sync, songs
 * heard), which gives mixes new ids: the one with its id; else the new mix
 * holding most of the songs the page showed, if it holds at least half of
 * them; else null.
 */
fun followMix(mixes: List<Mix>, id: String, shown: Set<String>): Mix? {
    mixes.firstOrNull { it.id == id }?.let { return it }
    if (shown.isEmpty()) return null
    val best = mixes.maxByOrNull { m -> m.tracks.count { it.id in shown } } ?: return null
    return best.takeIf { m -> m.tracks.count { it.id in shown } * 2 >= shown.size }
}

/**
 * How things sound on the phone: the computer's loudness levelling and EQ
 * presets (app/chain.js), applied by PlaybackService (the level as one
 * static gain per song in SongSoundProcessor, the presets with Android's
 * Equalizer effect), and the sound mixes (app/sound.js), clustered here from the
 * vectors any device heard, this phone included (listen/).
 */
object Sound {
    /** Desktop's six bands and presets (app/chain.js BANDS, PRESETS), in dB. */
    val BANDS = floatArrayOf(60f, 150f, 400f, 1000f, 2400f, 15000f)
    val PRESETS = linkedMapOf(
        "flat" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f),
        "bass" to floatArrayOf(6f, 4f, 1f, 0f, 0f, 0f),
        "warm" to floatArrayOf(3f, 2f, 1f, 0f, -1f, -3f),
        "vocal" to floatArrayOf(-2f, -1f, 1f, 4f, 3f, 0f),
        "bright" to floatArrayOf(-1f, 0f, 0f, 1f, 3f, 5f),
        "night" to floatArrayOf(-4f, -2f, 0f, 2f, 1f, -3f),
        "loud" to floatArrayOf(5f, 2f, 0f, -1f, 1f, 4f),
    )
    /** chain.js TARGET, used until 20 songs have loudness measurements. */
    const val TARGET = -14.0

    private var prefs: SharedPreferences? = null
    private val listeners = mutableListOf<() -> Unit>()

    var level by mutableStateOf(true); private set
    /** "quiet", "normal" (the default) or "loud": a key of [Leveling.LEVELS]. */
    var levelTo by mutableStateOf("normal"); private set
    /** The chosen preset's name, or "custom" when the dots were moved off every preset. */
    var preset by mutableStateOf("flat"); private set
    /** The global equalizer's six gains in dB (-12..+12, [BANDS]): a preset's, or the dots' own. */
    var gains by mutableStateOf(FloatArray(BANDS.size)); private set
    private var hapticsOn by mutableStateOf(true)
    /** Feel your swipes: the kit's haptics switch (Tactile.enabled) follows it. */
    var haptics: Boolean
        get() = hapticsOn
        private set(on) { hapticsOn = on; app.still.kit.Tactile.enabled = on }
    /** "oled" (the default), "dark", "light" or "system". */
    var theme by mutableStateOf("oled"); private set
    /**
     * Settings, Cover light, Player: "off" (plain), "glow" (the cover's light over the whole player), "deep"
     * (the light behind the cover, falling off into true black), or "" for the default, Glow in every theme (the shared Cover light default;
     * ui/NowBackdrop.kt BackdropMath.variant). Kept on this device only.
     */
    var playerLight by mutableStateOf("glow"); private set
    /** Settings, Cover light, Pages: "glow" (the default: the cover's colour behind playlist, album, artist and mix headers) or "off". */
    var pageLight by mutableStateOf("glow"); private set
    /** The full player shows the cover's light at all (NowBackdrop.kt). */
    val coverBehind: Boolean get() = playerLight != "off"
    /** Settings, Cover light, Minimal: no cover light anywhere, plain theme colours only. */
    val minimal: Boolean get() = playerLight == "off" && pageLight == "off"
    /** The first mixes are being worked out (Home holds their place with a skeleton). */
    var mixing by mutableStateOf(false); private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        level = p.getBoolean("level", true)
        levelTo = p.getString("level-to", "normal")?.takeIf { it in Leveling.LEVELS } ?: "normal"
        val custom = p.getString("eq-gains", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.let { Eq.clean(it) }
        val named = PRESETS[p.getString("eq", "flat")] ?: PRESETS.getValue("flat")
        gains = if (p.getString("eq", "flat") == "custom" && !custom.isNullOrEmpty()) custom.toFloatArray() else named.copyOf()
        preset = Eq.presetOf(gains)
        theme = p.getString("theme", "oled") ?: "oled"
        // Haptics and Cover light are kept by the packs engine (Packed): a pack may change them, your own choice wins.
        Packed.follow("Sound") {
            haptics = Packed.bool("feel.haptics", true)
            playerLight = Packed.text("player.coverLight", "glow").takeIf { it in PLAYER_LIGHTS } ?: "glow"
            pageLight = Packed.text("pages.coverLight", "glow").takeIf { it == "glow" || it == "off" } ?: "glow"
        }
    }

    fun useLevel(on: Boolean) { level = on; prefs?.edit()?.putBoolean("level", on)?.apply(); changed() }
    fun useLevelTo(name: String) { if (name !in Leveling.LEVELS) return; levelTo = name; prefs?.edit()?.putString("level-to", name)?.apply(); changed() }
    fun usePreset(name: String) { PRESETS[name]?.let { useGains(it) } }
    /**
     * The global equalizer's gains, heard at once. [keep] false while a dot is held (Settings'
     * curve), true when it lets go: then they are stored, as a preset's name or the six numbers.
     */
    fun useGains(g: FloatArray, keep: Boolean = true) {
        if (g.size != BANDS.size) return
        gains = FloatArray(BANDS.size) { g[it].coerceIn(-Eq.RANGE, Eq.RANGE) + 0f }
        preset = Eq.presetOf(gains)
        if (keep) prefs?.edit()?.let { e ->
            e.putString("eq", preset)
            if (preset == "custom") e.putString("eq-gains", gains.joinToString(",")) else e.remove("eq-gains")
            e.apply()
        }
        changed()
    }
    fun useTheme(name: String) { theme = name; prefs?.edit()?.putString("theme", name)?.apply() }
    fun useCoverBehind(on: Boolean) = usePlayerLight(if (on) "" else "off")
    fun usePlayerLight(v: String) { val to = v.ifEmpty { "glow" }; if (to !in PLAYER_LIGHTS) return; playerLight = to; Packed.set("player.coverLight", to) }
    fun usePageLight(v: String) { if (v != "glow" && v != "off") return; pageLight = v; Packed.set("pages.coverLight", v) }
    /** Minimal on: both off, the choices kept to come back to. Off: those choices again (the defaults if there were none). */
    fun useMinimal(on: Boolean) {
        if (on == minimal) return
        if (on) {
            prefs?.edit()?.putString("light-before", "$playerLight|$pageLight")?.apply()
            usePlayerLight("off"); usePageLight("off")
        } else {
            val before = prefs?.getString("light-before", null)?.split('|')
            val pl = before?.getOrNull(0)?.takeIf { it in PLAYER_LIGHTS && it != "off" } ?: ""
            val pg = before?.getOrNull(1)?.takeIf { it == "glow" } ?: "glow"
            usePlayerLight(pl); usePageLight(pg)
        }
    }
    val PLAYER_LIGHTS = setOf("off", "glow", "deep")
    fun useHaptics(on: Boolean) { haptics = on; Packed.set("feel.haptics", on) }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun changed() = listeners.toList().forEach { it() }

    private val reference get() = StillMusicApp.instance.library.now.levelReference
    val target: Double get() = reference.target(levelTo)
    val crest: Double get() = reference.crest

    /** Peaks uses the uncapped request to decide which songs are worth measuring. */
    fun gainFor(t: Track?, ref: Leveling.Reference = reference): Double =
        if (level) Leveling.gain(t?.loud, ref.target(levelTo)) else 0.0

    fun levelFor(t: Track?, eqTop: Double = 0.0): SongLevel {
        val ref = reference
        return SongLevel(gainFor(t, ref), Peaks.of(t), eqTop, t?.loud?.plus(ref.crest))
    }

    /** The preset at any frequency: desktop's curve, read between its bands on a log scale. */
    fun gainAt(hz: Float, gains: FloatArray = this.gains): Float {
        val x = kotlin.math.ln(hz)
        val xs = BANDS.map { kotlin.math.ln(it) }
        if (x <= xs.first()) return gains.first()
        if (x >= xs.last()) return gains.last()
        val i = xs.indexOfLast { it <= x }
        val k = (x - xs[i]) / (xs[i + 1] - xs[i])
        return gains[i] + (gains[i + 1] - gains[i]) * k
    }

    /* ------------------------------------------------------------ mixes */

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var job = 0

    /** Tests keep the mixes they set: a pending recluster is dropped. */
    internal fun hold() { job++; mixing = false }

    /** Reclusters a moment after the library settles, off the main thread. */
    fun libraryChanged(lib: Library) {
        val n = ++job
        // Home shows the mixes' shelf as a skeleton until the first ones are worked out.
        if (lib.now.mixes.isEmpty() && lib.now.shown.isNotEmpty()) mixing = true
        main.postDelayed({
            if (n != job) return@postDelayed
            // Mixes come from the songs the library shows, never the archived ones.
            val tracks = lib.now.shown
            StillMusicApp.io {
                val m = runCatching { mixes(tracks) }.getOrDefault(emptyList())
                main.post { if (n == job) { lib.setMixes(m); mixing = false; Recommendations.refresh() } }
            }
        }, 1500)
    }

    /**
     * app/sound.js mixes, run here on every song's vectors, from home (any
     * device heard them) or heard by this phone (listen/Listening.kt), each
     * named after the vibe word that fits it best.
     */
    fun mixes(tracks: List<Track>): List<Mix> {
        val space = Listening.prepare(tracks)
        val byId = tracks.associateBy { it.id }
        val made = SoundSpace.mixes(space.songs).map { m ->
            val name = if (m.named) SoundSpace.titleCase(m.name) else StillMusicApp.text(R.string.mix_number, m.name.removePrefix("Mix ").toIntOrNull() ?: 1)
            // sound.js mixSub: "Sounds like dark synthwave and drum and bass".
            val sub = if (!m.named) null else if (m.also != null) StillMusicApp.text(R.string.mix_sub_two, m.name, m.also) else StillMusicApp.text(R.string.mix_sub, m.name)
            Mix(m.id, name, m.tracks.mapNotNull { byId[it.id] }, sub)
        }
        // A mix's id is the first 8 characters of its most typical song's id (sound.js), and song ids like
        // "undertow-…" or "peak-…" share those: each mix still gets an id of its own, for its page and its row.
        val ids = uniqueKeys(made.map { it.id })
        return made.mapIndexed { i, m -> if (ids[i] == m.id) m else m.copy(id = ids[i]) }
    }
}
