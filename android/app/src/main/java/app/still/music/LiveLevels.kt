package app.still.music

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.audio.BandAnalyser
import app.still.music.audio.LevelEnvelope
import app.still.music.audio.LevelFollower
import app.still.music.audio.LevelRing
import kotlin.math.roundToInt

/**
 * The music's levels for everything that moves with it: the playing song's three bars
 * (bass, mids, highs) and Still Music's five-bar mark, as on the desktop (app.js, "the
 * bars"). One shared source, worked out once a frame however many drawings read it.
 *
 * Each deck keeps a short history of the PCM it sent to the output, including
 * anything already buffered when Home opens. While on screen, read the last 2048
 * samples at each player's audible position, sum both decks, then run one analyser
 * and follower per display frame, as on the desktop. When another device
 * plays, read the same eight heights from its song's precomputed envelope.
 */
object LiveLevels {
    /** One deck. The cover uses only the foreground ID. The mix needs both audio IDs. */
    class Source(
        val ring: LevelRing,
        val playing: () -> Boolean,
        val positionMs: () -> Long,
        val currentId: () -> String? = { null },
        val audioId: () -> String? = { null },
        val gain: () -> Float = { 1f },
        val speed: () -> Float = { 1f },
    )

    private val sources = ArrayList<Source>(2)
    /** How many decks can be heard (0 without the player, in tests or before it starts). */
    var decks by mutableIntStateOf(0); private set

    // Same cadence for all visible drawings.
    var analysisHz = 0; private set
    var watching = 0; private set
    private var candidateHz = 0
    private var consecutive = 0

    fun watch(refreshRate: Float) {
        if (watching++ == 0) {
            analysisHz = refreshRate.roundToInt().coerceIn(30, 240)
            consecutive = 0
        }
    }

    fun unwatch() {
        if (watching > 0 && --watching == 0) analysisHz = 0
    }

    // Android can change refresh rate during playback. Follow sustained changes, ignoring
    // isolated dropped frames. No display queries or listeners while the bars are hidden.
    private fun trackCadence(elapsed: Long) {
        if (watching == 0 || elapsed <= 0) return
        val hz = (1e9 / elapsed).roundToInt()
        if (hz == analysisHz || hz !in 30..240) { consecutive = 0; return }
        if (hz != candidateHz) { candidateHz = hz; consecutive = 0 }
        if (++consecutive == 3) analysisHz = hz
    }

    private var prefs: SharedPreferences? = null
    /** The playing song's bars follow the music (Settings; off, they keep their gentle loop). */
    var rows by mutableStateOf(true); private set
    /** The mark follows the music (Settings; off, it stands still, without the loop either). */
    var markLive by mutableStateOf(true); private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        Packed.follow("LiveLevels") {
            rows = Packed.bool("rows.live", true)
            markLive = Packed.bool("logo.live", true)
        }
    }

    fun useRows(on: Boolean) { rows = on; Packed.set("rows.live", on) }
    fun useMark(on: Boolean) { markLive = on; Packed.set("logo.live", on) }

    /** Main thread. */
    fun add(s: Source) { sources += s; decks = sources.size }
    fun remove(s: Source) { sources -= s; decks = sources.size }

    /** Connect and the cover use the foreground output. The fading deck still contributes to the bars. */
    internal fun foreground(id: String?): Source? =
        if (id == null) null else sources.firstOrNull { it.playing() && it.currentId() == id }

    internal fun coverPositionMs(id: String?) = foreground(id)?.positionMs?.invoke()

    private val follow = LevelFollower()
    private var analyser = BandAnalyser(48000)
    private val mix = FloatArray(BandAnalyser.N)
    private val one = FloatArray(BandAnalyser.N)
    private var last = -1L
    private var usingRemote = false

    /** Frames worked out so far (tests: none while nobody draws). */
    var frames = 0L; private set
    /** Still on the way somewhere after the last frame (a drawing keeps asking for frames until it is not). */
    val moving: Boolean get() = follow.moving
    /** A local or remote source played at the last frame. */
    var playing = false; private set

    /**
     * Steps the levels to the frame at [nanos] (a frame clock's time), once per frame
     * however many drawings ask. Main thread.
     */
    internal fun frame(nanos: Long, remote: LevelEnvelope? = null, position: Double = Double.NaN) {
        if (usingRemote != (remote != null)) {
            usingRemote = remote != null
            analyser.reset()
            follow.reset()
            last = -1L
        }
        if (nanos == last) return
        if (last >= 0) trackCadence(nanos - last)
        val dt = if (last < 0) 1f / 60 else ((nanos - last) / 1e9f).coerceIn(0f, 0.034f)
        last = nanos
        frames++
        if (remote != null) {
            // The envelope includes the attack, release and recent peak at this
            // precise song time. A second follower here would make seeks drift.
            if (position.isFinite()) {
                if (!playing) follow.reset() // clear any remaining pause spring velocity
                remote.read(position, follow.now)
                playing = true
            } else {
                follow.step(null, dt)
                playing = false
            }
            return
        }
        mix.fill(0f)
        var rate = 0
        for (s in sources) {
            if (!s.playing()) continue
            val ms = s.positionMs()
            // The player truncates to milliseconds. Include a display hop within
            // that millisecond (e.g. 8.333 ms at 120 Hz), never a future buffer.
            val hz = analysisHz
            val us = if (hz == 0) ms * 1000L else {
                val hop = ((ms + 1) * hz - 1) / 1000
                val boundary = hop * 1_000_000L / hz
                // Between hops follow the actual clock, including slow or fast playback.
                if (boundary >= (ms - 1) * 1000L) boundary else ms * 1000L
            }
            val r = s.ring.read(s.audioId(), us, one, rate)
            if (r == 0) continue
            rate = r
            val gain = s.gain()
            for (i in mix.indices) mix[i] += one[i] * gain
        }
        playing = rate != 0
        if (playing) {
            if (analyser.sampleRate != rate) analyser = BandAnalyser(rate)
            analyser.analyse(mix)
            follow.step(analyser.levels, dt)
        } else {
            analyser.reset()
            follow.step(null, dt)
        }
    }

    /** The playing bar [i] (0 bass, 1 mids, 2 highs) as a share of its box: .22 at rest (three low dots), whole at the loudest. */
    fun bar(i: Int): Float = REST + (1f - REST) * follow.now[i]

    /** The mark's bar [i] (0..4) as a share of its own height: whole at rest, down to .4, as the desktop's scaleY. */
    fun mark(i: Int): Float = 0.4f + 0.6f * follow.now[3 + i]

    /** The playing bars at rest: 78 % down, as on the computer (app.css `.eq`). */
    const val REST = app.still.music.ui.BarsMath.REST

    /** Back to the start (tests). */
    internal fun resetForTest() {
        sources.clear(); decks = 0; watching = 0; analysisHz = 0; consecutive = 0
        analyser.reset(); follow.reset(); last = -1L; frames = 0; playing = false; usingRemote = false
    }
}
