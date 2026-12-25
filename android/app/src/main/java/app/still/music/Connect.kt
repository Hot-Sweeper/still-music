package app.still.music

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

/**
 * A device with Still Music open, as the home's live line names it. [kind]: what it is (phone, tablet, laptop,
 * desktop, watch; computer from older ones). [out]: what it plays through when not its own speaker (airpods,
 * headphones-wired, tv, server/connect.mjs OUT_KINDS), [outName] that output's product name.
 */
data class Device(
    val id: String, val name: String, val kind: String, val run: String = "",
    val out: String? = null, val outName: String? = null,
) {
    val phone get() = kind == "phone"

    companion object {
        /** A device from the home's JSON (devices[] or session.device). */
        fun of(o: JSONObject, withRun: Boolean = true): Device {
            val out = o.optJSONObject("out")
            return Device(o.optString("id"), o.optString("name"), o.optString("kind"), if (withRun) o.optString("run") else "",
                out?.optString("kind")?.takeIf { it.isNotBlank() && it != "speaker" },
                out?.optString("name")?.takeIf { it.isNotBlank() })
        }

        /** What this device is for Still Connect: a tablet from 600 dp on its shorter side, else a phone. */
        fun kindFor(smallestWidthDp: Int) = if (smallestWidthDp >= 600) "tablet" else "phone"
    }
}

/** A queue as Still Connect passes it around: the songs in the order they play, and where it is. */
data class ConnectQueue(
    val ids: List<String>, val qi: Int, val order: List<String>?, val shuffle: Boolean, val repeat: Boolean,
    val entryIds: List<String>? = null, val autoFrom: Int? = null,
)

/**
 * The music on its way to another device (Play on): from the tap until the device it went to plays it ([State.Done])
 * or does not within [Connect.SWITCH_MS] ([State.Failed]: it stays, or goes back, where it was). [to] null is this
 * phone; [byHand]: picked on this phone (it answers in the hand), not sent here from another device.
 */
data class Handoff(
    val n: Int, val to: Device?, val from: Device?, val play: Boolean, val state: State,
    val byHand: Boolean = true, val startAt: Long? = null,
    /** A headphone move is valid only while this Android output is still connected. */
    val personalOutput: Int? = null,
) {
    enum class State { Going, Done, Failed }
}

/**
 * A song's place as the screens show it, [sec] at [at] (this phone's clock, ms): moving on while [playing], so a frame
 * drawn later reads [secAt] its own time. Read every frame it moves on smoothly (see [SmoothPlace]).
 */
data class Place(val sec: Double, val at: Long, val playing: Boolean, val track: String?, val rate: Double = 1.0) {
    fun secAt(t: Long): Double = if (playing) sec + (t - at) * rate / 1000.0 else sec
}

/**
 * A place that moves on smoothly between reports. Read often (every frame), it runs on with the clock and eases into
 * each new word about where the song is ([ease] s), at half to one and a half times the song's own speed, so it never
 * steps back while the same song plays on and never freezes; it jumps only for a real jump: another song, a pause, a
 * place more than [jump] s off (a seek), or after a second without being read.
 */
class SmoothPlace(private val ease: Double = 0.5, private val jump: Double = 2.0, private val give: Double = 0.5) {
    var sec = 0.0
        private set
    private var at = 0L
    private var fresh = true
    private var key: String? = null

    fun read(key: String?, target: Double, moving: Boolean, now: Long, smooth: Boolean = true, rate: Double = 1.0): Double {
        val dt = (now - at) / 1000.0
        sec = if (fresh || !smooth || key != this.key || !moving || dt < 0 || dt > 1.0 || abs(target - sec) > jump) target
            else (sec + dt * rate).let { free -> free + ((target - free) * min(1.0, dt / ease)).coerceIn(-give * dt * rate, give * dt * rate) }
        this.key = key
        at = now
        fresh = false
        return sec
    }

    fun reset() { fresh = true; key = null }
}

/** What this phone's player holds, for a report to the home. */
class HereState(
    val queue: List<String>, val qi: Int, val order: List<String>?, val posSec: Double, val durSec: Double,
    val playing: Boolean, val shuffle: Boolean, val repeat: Boolean, val entryIds: List<String>? = null, val rate: Double = 1.0,
) {
    val track get() = queue.getOrNull(qi)
}

/**
 * This phone's own player as Still Connect drives it: PlaybackService's
 * ExoPlayer in the app, a fake in tests. Everything runs on the main thread.
 */
interface Here {
    /** What plays here, or null when nothing is loaded. */
    fun state(): HereState?
    /**
     * Takes on the session's queue at its song and place, without playing.
     * `ready`: loaded and buffered so play starts at once (the session waits
     * here); otherwise at rest, no sound and no notification (another device
     * plays it). Leaves a player alone while it plays.
     */
    fun follow(q: ConnectQueue, posSec: Double, ready: Boolean)
    fun play()
    fun pause()
    fun toggle()
    fun next()
    fun prev()
    fun seek(sec: Double)
    fun shuffle(on: Boolean) {}
    fun repeat(on: Boolean) {}
    fun editQueue(edit: QueueEdit): Boolean = false

    /** Warm the resting decoder from a local file only. Return a release action for dismissal. */
    fun warm(track: String, posSec: Double): (() -> Unit)? = null

    /* Handing the music over without a gap (Play on): the song is readied here while the other device plays on,
     * started at that device's place, and the device that gives it up fades out. */

    /**
     * Readies the session's song here at about [posSec] while another device still plays it: loaded and buffered,
     * silent, no notification. With [immediate] a player that supports starting
     * during buffering may call [ready] as soon as the song is queued.
     */
    fun preload(q: ConnectQueue, posSec: Double, immediate: Boolean = false, ready: () -> Unit = {}): Boolean {
        follow(q, posSec, ready = true)
        if (state()?.track != q.ids.getOrNull(q.qi)) return false
        ready()
        return true
    }
    /** An older source will pause on the first playing claim. Confirm actual
     * output before raising gain or sending that claim, even after a slow seek. */
    fun startMuted(posSec: Double, rate: Double, moving: () -> Unit) { seek(posSec); play(); moving() }
    fun fadeIn(ms: Int) {}
    /** Run muted until the output head advances and the whole overlap is buffered. */
    fun prime(posSec: Double, rate: Double, moving: () -> Unit) { seek(posSec); play(); moving() }
    /** Both gains use the same local equivalent of the accepted home instant. */
    fun fadeAt(startMs: Long, incoming: Boolean, done: () -> Unit) {
        if (incoming) done() else fadeOut(Connect.OVERLAP_MS, done)
    }
    /** Fades out over [ms] and pauses, then [done]. */
    fun fadeOut(ms: Int, done: () -> Unit) { pause(); done() }
    /** A preload or start given up: nothing waits for the player any more, its sound is back at full. */
    fun cancel() {}

    /**
     * A start pressed here: [heard] once its sound comes out (the handoff's test: playing, ready, its place moving on
     * from where it started). False when this player cannot tell; the start then counts as heard at the press.
     */
    fun whenHeard(heard: () -> Unit): Boolean = false
    /** The wait of [whenHeard] given up (paused, or it took too long). */
    fun stopHeard() {}
}

/**
 * Still Connect on the phone (server/connect.mjs; app/app.js "still connect"
 * is the desktop's half and the reference). The home keeps one listening
 * session for all devices: the song, its place, the queue, shuffle, repeat
 * and which device plays. This phone keeps a live line to the home while the
 * app is open or the music plays, hears every change at once and answers
 * commands from the other devices. Playing here claims the session and the
 * device that played goes quiet by itself; when another device claims it,
 * this phone goes quiet, follows it and its controls become a remote. When
 * the playing device closes, the phone stands ready at its place.
 */
object Connect {
    private val main = Handler(Looper.getMainLooper())
    /** Reports and commands leave one at a time, so the home hears them in order. */
    private val out = Executors.newSingleThreadExecutor { Thread(it, "still-connect-out").apply { isDaemon = true } }

    lateinit var id: String
        private set
    /** This start of the app (connect.mjs `run`). */
    val run: String = UUID.randomUUID().toString().replace("-", "").take(12)
    var name = "Phone"
        private set

    private var picks = PickRouting()
    /** The session as the home has it (JSON as in connect.mjs); replaced, never changed in place, so screens see every change. */
    private var current by mutableStateOf<JSONObject?>(null)
    var session: JSONObject?
        get() = current
        private set(value) {
            val previous = deviceOf(current)
            current = value
            val owner = deviceOf(value)
            picks.observe(value, previous?.id == owner?.id && previous?.run == owner?.run)
            if (previous != owner) {
                main.removeCallbacks(expire)
                main.removeCallbacks(volumeReport)
                gone = false
                expect?.let { main.removeCallbacks(it.second) }
                expect = null
                silent = null
            }
            updateRoute()
        }
    /** Every device that has Still Music open now, this one included. */
    var devices by mutableStateOf<List<Device>>(emptyList())
        private set
    private var time = ConnectClock()
    val skew get() = time.offset
    private val probes = Executors.newSingleThreadExecutor { Thread(it, "still-connect-clock").apply { isDaemon = true } }

    /** A slow reply can warn the listener, but cannot move the music. */
    var silent by mutableStateOf<String?>(null)
        private set
    /** The command waiting for its device's answer: whom it went to, and what happens if none comes. */
    private var expect: Pair<String, Runnable>? = null

    private var here: Here? = null
    private var ready = false
    private var pendingClaim = false
    private var ctx: JSONObject? = null

    // What the home last heard from this phone: the whole picture (song, queue, list, shuffle, repeat) and when
    // (app/connect-sync.js has the same rules), the short report's signature and when. `owed`: the next report
    // takes the music here (a song started here while another device played, before the player has said so).
    private var sentPicture = ""
    private var fullAt = 0L
    private var sentSig = ""
    private var sentAt = 0L
    private var claims = 0
    private var owed = false

    // The live line.
    private var line: LiveLine? = null
    private var retry = 0
    /** When the open line's hello came (local clock), 0 before it: a home that says it has no line for this phone is believed only after that. */
    private var helloAt = 0L
    /** How long the home may stay silent on the line (seconds, `beat` on GET /api/live; an older home keeps its 20 s). */
    internal var beatS = BEAT_S
    /** Lines that ended after a long silence: something between here and the home drops quiet lines, so the home beats as often as before. */
    private var quietDrops = 0
    /** A report that did not reach the home: it goes again (on the tick while the line is up, at once when the line comes back). */
    private var unsent = false
    private var unsentTries = 0

    /**
     * Whether anyone could be watching or steering this phone: the home says another device has Still Music open.
     * With the line down, nobody can. Alone, the place needs no reports every 10 s and the
     * clock no probes every 30 s (each wakes the radio, and on a tailnet keeps it busy for most of a minute): the
     * session still hears every change, and the moment another device opens, the clock is measured and the place
     * reported again (docs/connect-clock.md).
     */
    internal val watched get() = (line != null || netHook != null) && haveDevices && devices.any { it.id != id }
    private var wasWatched = false
    /** The live line is open and the home has said hello on it: library and session changes arrive over it at once. */
    internal val lineUp get() = line != null && helloAt > 0
    /** Told when [watched] changes (PlaybackService: the Wi-Fi lock follows it). */
    internal var onWatchedChanged: ((Boolean) -> Unit)? = null
    private fun watchCheck() {
        val now = watched
        if (now == wasWatched) return
        wasWatched = now
        onWatchedChanged?.invoke(now)
        if (!now) return
        // Somebody arrived: the clock first (its answer corrects the report below when it moved), then the place
        // (unless the line's hello just did both).
        if (line != null && clock() - probedAt > 5000) probe(3)
        if (mine() && here?.state()?.playing == true && clock() - sentAt > 1000) report(force = true)
    }
    private val holds = mutableSetOf<String>()

    /** Tests answer the home's routes here (method, route, body) instead of the network. */
    internal var netHook: ((String, String, JSONObject) -> JSONObject)? = null
    /** Elapsed time keeps playing across local wall-clock corrections and sleep. */
    private val epoch = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
    internal var clock: () -> Long = { epoch + android.os.SystemClock.elapsedRealtime() }

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        id = p.getString("connect-id", null) ?: ("phone-" + UUID.randomUUID().toString().replace("-", "").take(16)).also { p.edit().putString("connect-id", it).apply() }
        // The name the owner gave the phone in Android's settings ("Pixel 10 Pro XL" until changed).
        name = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Phone"
        kind = Device.kindFor(context.resources.configuration.smallestScreenWidthDp)
        PhoneOutput.onChange = ::outputMoved
    }

    /** What this device is for the other devices: phone or tablet (Device.kindFor). */
    var kind = "phone"
        internal set

    /* ------------------------------------------------------- the output */

    /** What the home was last told this phone plays through (PhoneOutput.out as JSON, null: its own speaker). */
    private var sentOut: String? = null
    private fun outNow() = PhoneOutput.current.out?.toString()
    /** The output changed: the home hears it once it has settled for [OUT_SETTLE_MS] (a route switch fires a burst). */
    private fun outputMoved() {
        main.removeCallbacks(sendOut)
        main.postDelayed(sendOut, OUT_SETTLE_MS)
    }
    /** PUT /api/device on an open line; an older home answers 404 and simply goes on without it. */
    private val sendOut = Runnable {
        val active = line ?: return@Runnable
        val now = outNow()
        if (now == sentOut) return@Runnable
        val body = JSONObject().put("id", id).put("run", run).put("out", now?.let(::JSONObject) ?: JSONObject.NULL)
        send("PUT", "/api/device", body) { _, error -> if (error == null && active === line) sentOut = now }
    }
    internal const val OUT_SETTLE_MS = 500L

    /* ------------------------------------------------------------- the state */

    private val homeNow get() = clock() + skew

    // A listener needs round trips even when it sends no reports. Keep probes
    // independent of the command queue and discard replies from a closed line.
    private val measure = Runnable { probe(1) }
    private var probedAt = -1_000_000L
    private fun probe(left: Int) {
        probedAt = clock()
        val active = line
        val measuring = time
        send("GET", "/api/clock", JSONObject()) { r, error ->
            if (active !== line || measuring !== time) return@send
            // Older homes give the same time with the session. Fetch once
            // on connection rather than repeatedly downloading the queue.
            if (error is HomeError && error.status == 404) { refresh(); return@send }
            if (left > 1 && r?.has("now") == true) probe(left - 1)
            else if (active != null && watched) { main.removeCallbacks(measure); main.postDelayed(measure, 30_000) }
        }
    }

    private fun deviceOf(s: JSONObject?) = s?.optJSONObject("device")?.let { Device.of(it) }
    /** This phone, this start of the app (copies of one device open at once are kept apart by the run, connect.mjs). */
    private var resumedRun = ""
    private fun isMe(d: Device) = d.id == id && (d.run.isBlank() || d.run == run || d.run == resumedRun)
    private fun meJson() = JSONObject().put("id", id).put("name", name).put("kind", kind).put("run", run)

    /** True while the session is this phone's (or nobody's yet). */
    fun mine(): Boolean = deviceOf(session).let { it == null || isMe(it) }

    // The session arrives before the list of open devices. Neither that gap nor a break in
    // this phone's live line says that the computer has gone away.
    var remote by mutableStateOf<Device?>(null)
        private set
    internal var onRouteChanged: (() -> Unit)? = null
    private var gone = false
    private var haveDevices = false
    internal const val ABSENT_MS = 5000L
    private val expire = Runnable {
        gone = true
        updateRoute()
        follow()
    }

    private fun updateRoute() {
        val owner = deviceOf(session)?.takeUnless { isMe(it) || !Sync.connected }
        if (owner == null || haveDevices && devices.any { it.id == owner.id }) {
            main.removeCallbacks(expire)
            gone = false
        } else if (!gone && !main.hasCallbacks(expire)) {
            main.postDelayed(expire, if (haveDevices) ABSENT_MS else 15_000L)
        }
        val next = owner?.takeUnless { gone }
        if (next?.id != remote?.id || next?.run != remote?.run) clearEdits()
        if (next != null) clearLocalVolume.run()
        remote = next
        RemoteVolume.sync(remote, session)
        onRouteChanged?.invoke()
    }

    /** A cold media-button start may beat both the Activity and the first session event. */
    private var pendingTransport: (() -> Unit)? = null
    private val readyTimeout = Runnable { ready = true; resumeTransport() }

    internal fun whenRouted(action: () -> Unit) {
        if (ready || !Sync.connected || remote != null) return action()
        pendingTransport = action
        hold("transport")
    }

    // A cold line sends the owner before the list of connected devices. Allow the list to
    // arrive before treating a paused owner as absent. Transport controls keep their own grace.
    private var pendingPick: (() -> Unit)? = null
    private val resumePick = Runnable {
        val action = pendingPick
        pendingPick = null
        action?.invoke()
    }
    internal fun whenPickReady(action: () -> Unit) {
        main.removeCallbacks(resumePick)
        pendingPick = null
        whenRouted {
            if (remote == null || haveDevices) return@whenRouted action()
            pendingPick = action
            main.postDelayed(resumePick, 1000)
            refresh()
        }
    }

    private fun resumeTransport() {
        val action = pendingTransport ?: return
        pendingTransport = null
        release("transport")
        action()
    }

    val remotePlaying get() = remote != null && session?.optBoolean("playing") == true

    val remoteRate get() = session?.optDouble("rate", 1.0)?.takeIf { it in 0.25..4.0 } ?: 1.0

    /** Where the song is on the device that plays it, now (seconds). */
    fun remotePos(): Double {
        val s = session ?: return 0.0
        val pos = s.optDouble("pos", 0.0).takeIf { it.isFinite() } ?: 0.0
        val p = pos + if (s.optBoolean("playing")) maxOf(0L, homeNow - s.optLong("at")) * remoteRate / 1000.0 else 0.0
        val dur = s.optDouble("dur", 0.0)
        return if (dur > 0) min(p, dur) else p
    }
    fun remoteDur(): Double = session?.optDouble("dur", 0.0)?.takeIf { it.isFinite() } ?: 0.0

    /**
     * Where the song is on the device that plays it ([remotePos]) and when that was read (this phone's clock, ms):
     * the session's place run on in home time since that device reported it, never smoothed, so a reader that
     * keeps its own clock (the cover's bounce) can run it on with [Place.secAt]. Not playing elsewhere: it stands.
     */
    fun remotePlace(): Place = Place(remotePos(), clock(), session?.optBoolean("playing") == true, remoteTrackId(), remoteRate)

    /** One line for the place across reports and across the music changing device (the screens' place, [Place]). */
    private val place = SmoothPlace()

    /**
     * Where the song is on the device that plays it, as the screens show it: [remotePos] read smoothly, so a frame
     * never steps back or stutters when a report from that device lands a little behind or ahead (a device that
     * reports as it starts, then again once it sounds). For progress displays. The cover consumes remotePos directly.
     */
    fun remotePosition(): Place {
        val now = clock()
        val playing = session?.optBoolean("playing") == true
        val track = remoteTrackId()
        return Place(place.read(track, remotePos(), playing, now, rate = remoteRate), now, playing, track, remoteRate)
    }

    /**
     * This phone's own place for the screens (Playback): its player's word as it is, except just after the music
     * came here ([landed]), when it carries on the line the other device's place drew, so the moment the player
     * takes over (and its controller has not caught up yet) never steps back.
     */
    fun placeHere(track: String?, sec: Double, playing: Boolean): Double = place.read(track, sec, playing, clock(), smooth = landed())

    /** The music came to this phone a moment ago (its place is still being handed on). */
    fun landed(): Boolean = landedAt >= 0 && clock() - landedAt < SEAM_MS

    /* What the screens show while another device plays: the session's own word for every part of it (the song,
     * what it looks like, where it plays from, shuffle, repeat, the queue), never a guess from this phone's player,
     * which may not have caught up or may not have the song at all. */

    /** The song the device that plays for this phone plays now. */
    fun remoteTrackId(): String? = session?.takeIf { !it.isNull("track") }?.optString("track")?.ifBlank { null }
    /** Its queue as it can be shown: the song is always in it. */
    fun remoteQueue(): ConnectQueue? = session?.let(::queueOf)
    /** "Playing from" there; nothing while the queue that goes with the song has not come yet. */
    fun remoteFrom(): String = session?.takeIf { consistent(it) }?.optJSONObject("ctx")?.optString("name").orEmpty()
    fun remoteShuffle(): Boolean = session?.optBoolean("shuffle") == true
    fun remoteRepeat(): Boolean = session?.optBoolean("repeat") == true

    private var metaTrack: Track? = null
    private val asked: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    /**
     * A song another device plays that this phone's library does not have (yet): as that device describes it
     * (connect.mjs `meta`). A home too old to pass that on leaves its name to the library, which is asked at once.
     */
    fun trackOf(id: String): Track? {
        val s = session ?: return null
        if (remoteTrackId() != id || mine()) return null
        val m = s.optJSONObject("meta")?.takeIf { it.optString("id") == id }
        if (m == null || m.optString("title").isBlank()) if (asked.add(id)) main.post { Sync.soon() }
        val raw = JSONObject().put("id", id).put("title", m?.optString("title").orEmpty()).put("artist", m?.optString("artist").orEmpty())
            .put("album", m?.optString("album").orEmpty()).put("duration", m?.optDouble("duration", 0.0) ?: s.optDouble("dur", 0.0))
            .put("hasCover", m?.optBoolean("hasCover") == true)
        val known = metaTrack
        if (known != null && known.raw.toString() == raw.toString()) return known
        return Track(raw).also { metaTrack = it }
    }

    /** The other open devices, for Play on. */
    val others: List<Device> get() = devices.filter { it.id != id }
    val available get() = Sync.connected

    /** When this phone's own memory of what it played was written, on the home's clock as far as known (saved with the queue). */
    fun stamp(): Long {
        val s = session
        return if (s != null && !mine()) s.optLong("at") - skew else clock()
    }

    /** Where it plays from ("Playing from …"), as the home passes it on. */
    fun ctxFor(from: String): JSONObject? = ctx?.takeIf { it.optString("name") == from } ?: from.takeIf { it.isNotBlank() }?.let { name ->
        // The list's key as the desktop names it, so a list moved between devices goes on with its shuffle round.
        JSONObject().put("name", name).apply { (ShuffleMemory.keyFor(name) ?: Playback.listKey.takeIf { name == Playback.from })?.let { put("key", it) } }
    }

    /** The key another device gave the list called [from] (its `ctx`), when it did. */
    fun keyOf(from: String): String? = ctx?.takeIf { it.optString("name") == from }?.optString("key")?.ifBlank { null }

    /* -------------------------------------------------- the phone's player */

    /** PlaybackService's player arrives (and leaves with the service). */
    fun attach(h: Here) {
        here = h
        picks.watch(::outputChanged)
        if (phoneVolume == null) phoneVolume = PhoneVolume(StillMusicApp.instance, ::volumeChanged)
        if (pendingClaim) { pendingClaim = false; report(claim = true) }
        else follow()
    }
    fun detach(h: Here) {
        if (here !== h) return
        stopPreparation()
        fading = false
        here = null
        lastStart = null
        picks.stopWatching()
        phoneVolume?.close()
        phoneVolume = null
        main.removeCallbacks(clearLocalVolume)
        clearLocalVolume.run()
        main.removeCallbacks(volumeReport)
    }

    private var phoneVolume: PhoneVolume? = null
    // mine() also allows an empty session. A volume change must never claim one,
    // including while startingHere shows an optimistic owner during a transfer.
    private fun ownsVolume() = ready && !owed && takingFrom == null && deviceOf(session)?.let(::isMe) == true
    private val volumeReport = Runnable { if (ownsVolume()) report(force = true) }
    private var volumeHint by mutableStateOf<Pair<PhoneOutput, Int>?>(null)
    internal val localVolumeHint get() = volumeHint?.takeIf { it.first == PhoneOutput.current }?.second
    private val clearLocalVolume = Runnable { volumeHint = null }
    private fun volumeChanged(percent: Int?) {
        if (percent != null && remote == null) {
            volumeHint = refreshOutput() to percent
            main.removeCallbacks(clearLocalVolume)
            main.postDelayed(clearLocalVolume, VOLUME_HINT_MS)
        }
        if (!ownsVolume()) return
        main.removeCallbacks(volumeReport)
        main.postDelayed(volumeReport, 150)
    }

    /**
     * Playing started here (the phone's own controls, the lock screen, headphones or a command): the music comes to
     * this phone. The press is not yet sound: the home hears that it plays only once it is heard (or after
     * [HEARD_WAIT_MS] at most), from the place it has then, so the other devices' clocks run from its first sound,
     * not from the press. Taking the music from another device still claims at once (so that one goes quiet), and
     * says the place again once it is heard.
     */
    fun started() {
        // A takeover starting here claims once it is heard (heard()), not as the player starts.
        if (coming != 0) return
        // An old focus callback or a queued local start can outlive a change of player.
        // Explicit transfers either set coming or call startingHere before play.
        if (remote != null) {
            here?.pause()
            return
        }
        val claim = !mine() || owed
        val h = here
        if (h == null || !listen(h, quiet = !claim)) { report(claim = !mine(), force = true); return }
        if (claim) report(claim = !mine(), force = true)
    }

    /* A start waiting for its sound: `quiet` while the home has not been told it plays (its reports say not playing yet). */
    private var sounds = 0
    private var listening = false
    private var quietStart = false
    private val soundLate = Runnable { sounded(sounds) }

    private fun listen(h: Here, quiet: Boolean): Boolean {
        unlisten()
        val n = ++sounds
        listening = true
        quietStart = quiet
        main.postDelayed(soundLate, HEARD_WAIT_MS)
        if (h.whenHeard { sounded(n) }) return true
        unlisten()
        return false
    }

    private fun sounded(n: Int) {
        if (n != sounds || !listening) return
        unlisten()
        report(force = true)
    }

    private fun unlisten() {
        if (!listening) return
        listening = false
        quietStart = false
        sounds++
        main.removeCallbacks(soundLate)
        here?.stopHeard()
    }
    /** Paused, sought, or the song or queue changed here. */
    /** Changes come in bursts (a long list arriving in parts): the home hears the settled state once. */
    fun changed(force: Boolean = false) {
        main.removeCallbacks(changedSoon)
        if (force) report(force = true) else main.postDelayed(changedSoon, 300)
    }
    private val changedSoon = Runnable { report() }
    /** While the phone plays, the line stays open and the home hears the place every 10 s. */
    fun playing(on: Boolean) {
        main.removeCallbacks(tick)
        // A queue change or buffering alone cannot confirm a load. Wait for
        // ExoPlayer's isPlaying callback for the selected song.
        val incoming = receiving
        if (on && incoming != null && here?.state()?.track == incoming.second) {
            receiving = null
            unlisten()
            report(force = true, loadId = incoming.first)
        }
        if (on) { hold("play"); main.postDelayed(tick, 10_000) } else release("play")
    }
    private val tick = object : Runnable {
        override fun run() {
            main.postDelayed(this, 10_000)
            if (watched) report(force = unsent)
            // Alone: only a report that got lost goes again, less often each time (10 s, 20 s, 40 s ... 5 min), and only while the line is up.
            else if (unsent && (line != null || netHook != null) && ++unsentTicks >= (1 shl unsentTries.coerceAtMost(5)).coerceAtMost(30)) { unsentTicks = 0; unsentTries++; report(force = true) }
        }
    }
    private var unsentTicks = 0

    /* ---------------------------------------------------------- reporting */

    /** [posAt]: when [st]'s place was read, on the home's clock (ms). [playing]: what the home is told (a start not heard yet is not). */
    private fun bodyOf(st: HereState, full: Boolean, posAt: Long, playing: Boolean): JSONObject {
        val b = JSONObject().put("id", id).put("run", run).put("name", name).put("kind", kind).put("handoffV", 1)
            .put("track", st.track).put("meta", metaOf(st.track) ?: JSONObject.NULL).put("qi", st.qi)
            .put("pos", Math.round(st.posSec * 1000) / 1000.0).put("rate", st.rate).put("dur", Math.round(st.durSec * 100) / 100.0)
            .put("posAt", posAt).put("playing", playing).put("shuffle", st.shuffle).put("repeat", st.repeat)
            .put("volume", phoneVolume?.snapshot() ?: JSONObject.NULL)
        if (full) {
            b.put("queue", JSONArray(st.queue)).put("ctx", ctxFor(Playback.from) ?: JSONObject.NULL)
                .put("entryIds", st.entryIds?.let(::JSONArray) ?: JSONObject.NULL)
                .put("order", st.order?.let(::JSONArray) ?: JSONObject.NULL).put("autoFrom", JSONObject.NULL).put("web", webOf(st.queue))
            // The mood goes along (docs/mood.md): the last events of this session, so a device that takes over goes on with it
            // (null once the session ended, so an old one does not stay behind).
            b.put("mood", MoodSession.wire() ?: JSONObject.NULL)
        }
        return b
    }

    /** The song as the other devices show it, whether or not their library has it (connect.mjs cleanMeta). */
    private fun metaOf(track: String?): JSONObject? {
        val t = track?.let { runCatching { StillMusicApp.instance.library.now.byId[it] }.getOrNull() ?: Previews.track(it) } ?: return null
        return JSONObject().put("id", t.id).put("title", t.title).put("artist", t.artist).put("album", t.album).put("duration", t.duration).put("hasCover", t.hasCover)
    }

    /** Songs only listened to travel along, so the other devices can play them too. */
    private fun webOf(ids: List<String>): JSONObject {
        val w = JSONObject()
        for (i in ids) {
            if (!Previews.isPreview(i) || w.has(i)) continue
            val x = Previews.song(i) ?: continue
            w.put(i, JSONObject().put(i.substringBefore(':'), x.id).put("title", x.title).put("artist", x.artist).put("album", x.album).put("duration", x.duration)
                .put("art", x.cover?.replace(Regex("=w\\d+-h\\d+[^&?#]*$"), "=w544-h544-l90-rj") ?: JSONObject.NULL))
        }
        return w
    }

    /** Tells the home what plays here. `claim` takes the session to this phone; `force` sends even when only the place changed. */
    fun report(claim: Boolean = false, force: Boolean = false, loadId: String? = null, editId: String? = null, queueOk: Boolean = false) {
        if (!ready || !Sync.connected) return
        if (!claim && !mine()) return
        val st = here?.state()
        // Changing modes can report the old, paused queue before Media3 loads the selection.
        if (owed && takingTrack != null && (st?.playing != true || st.track != takingTrack)) return
        // The place is read now: the other devices run it on from this moment (posAt), not from when the report lands.
        val provisional = !time.calibrated
        val offset = skew
        val posAt = clock() + offset
        // Paused (or stopped) before it was heard: nothing waits for its sound any more.
        if (st?.playing != true) unlisten()
        if (st?.track == null) { if (claim && here == null) pendingClaim = true; return }
        val playing = st.playing && !(listening && quietStart)
        // The whole picture whenever more than the place changed, and every half minute: whatever got lost on the
        // way, the home and the devices watching are right again with the next report.
        val picture = listOf(st.track, st.qi, st.shuffle, st.repeat, st.queue.joinToString(","), st.entryIds?.joinToString(",").orEmpty(), ctxFor(Playback.from)?.toString().orEmpty(), st.order?.joinToString(",").orEmpty()).joinToString("\u0001")
        val claiming = claim || owed
        val full = claiming || loadId != null || editId != null || picture != sentPicture || clock() - fullAt >= FULL_EVERY
        val body = bodyOf(st, full, posAt, playing)
        if (loadId != null) body.put("loadId", loadId)
        if (editId != null && !claiming) body.put("editId", editId).put("queueOk", queueOk)
        if (claiming) body.put("claim", true)
        val sig = listOf(st.track, st.qi, playing, st.shuffle, st.repeat, st.rate, body.opt("volume")).joinToString("|")
        if (!claiming && !force && !full && sig == sentSig && clock() - sentAt < 9000) return
        main.removeCallbacks(volumeReport)
        sentSig = sig
        sentAt = clock()
        owed = false
        if (claiming) claims++
        val atClaim = claims
        val at = clock()
        val lineThen = line
        val heardAt = helloAt
        send("PUT", "/api/session", body) { r, e ->
            if (claiming && atClaim == claims && !owed) endTake.run()
            // Turned away (409) is an answer; no answer at all, or a proxy's 502 while the home is down, means the home never heard it.
            if (r != null || (e is HomeError && e.status in 1..499)) { unsent = false; unsentTries = 0; unsentTicks = 0 } else if (e != null) unsent = true
            // The home has no line from this phone, though this phone still waits on one (the home restarted while the
            // line was quiet): a fresh line now, so commands and the other devices reach this phone again.
            if (r != null && r.has("line") && !r.optBoolean("line") && lineThen != null && lineThen === line && heardAt > 0 && at - heardAt > 3000) {
                lineThen.close()
                ended(lineThen, 0, silentMs = 0)
            }
            if (r == null) return@send // 409: another device took the music meanwhile; its session comes over the line.
            if (full) { sentPicture = picture; fullAt = at }
            // An answer older than what the line brought meanwhile changes nothing.
            if (!(session?.optLong("seq", -1L)?.let { it > r.optLong("seq") } ?: false)) {
                val s = JSONObject((session ?: JSONObject()).toString())
                for (k in body.keys()) if (k !in setOf("id", "run", "name", "kind", "claim", "posAt", "loadId", "editId", "queueOk")) s.put(k, body.get(k))
                s.put("device", meJson()).put("at", r.optLong("at")).put("seq", r.optLong("seq"))
                session = s
                // A first PUT can beat the clock probes. Correct that anchor as
                // soon as the reply calibrates it, without waiting for the tick.
                if (playing && provisional && abs(offset - skew) > 5 && r.optString("need") != "full") {
                    sentSig = ""
                    changed()
                }
            }
            // The home kept another queue than this report counted on: everything again.
            if (r.optString("need") == "full") { sentPicture = ""; main.post { report(force = true) } }
            if (e != null) android.util.Log.w("StillConnect", "report", e)
        }
    }

    // Until the queue reaches Media3 and the claim returns, an old report from the
    // previous player must not put the controller back into remote-only mode.
    private var takingFrom: Device? = null
    private var takingTrack: String? = null
    private val endTake = Runnable { takingFrom = null; takingTrack = null }

    /**
     * A song starts here from this phone's own screen while another device plays: the music is here from this
     * moment (the screens show it at once) and the report the player makes when it starts takes it over at home.
     */
    fun startingHere(track: String? = null, play: Boolean = true) {
        cancelLoad()
        if (takingFrom != null) takingTrack = track
        val s = session ?: return
        if (mine()) return
        takingFrom = deviceOf(s)
        takingTrack = track
        main.removeCallbacks(endTake)
        main.postDelayed(endTake, SWITCH_MS)
        owed = true
        session = JSONObject(s.toString()).put("device", meJson()).put("playing", play)
            .put("volume", phoneVolume?.snapshot() ?: JSONObject.NULL)
    }

    /* ---------------------------------------------------- following others */

    /** Any news from the home: the whole session, or the patch that changed it. */
    private fun take(s: JSONObject?, patch: JSONObject?, plan: FadePlan? = null) {
        val previous = deviceOf(session)
        val owner = deviceOf(s)
        val incoming = preparing
        if (incoming != null) {
            val sameSong = s?.optBoolean("playing") == true && s.optString("track") == incoming.track
            when {
                sameSong && owner != null && isMe(owner) && incoming.claim != null &&
                    (plan == null || plan == incoming.claim) -> accept(incoming)
                !sameSong || owner != incoming.from -> {
                    stopPreparation()
                    finish(Handoff.State.Failed)
                }
            }
        }
        if (takingFrom != null && owner == takingFrom) return
        endTake.run()
        if (load != null && owner != load?.owner) cancelLoad()
        if (owner != null && !isMe(owner)) receiving = null
        // Anything from a device is its answer, and shows it is awake.
        val from = deviceOf(patch ?: s)?.id
        if (from != null && expect?.first == from) { main.removeCallbacks(expect!!.second); expect = null }
        if (from != null && silent == from) silent = null
        ready = true
        main.removeCallbacks(readyTimeout)
        // The session on a re-opened line is newer evidence than an expired offline timer.
        if (patch == null && !haveDevices) gone = false
        session = s
        if (patch != null && patch.has("editId")) {
            pendingEdits.firstOrNull { it.editId == patch.optString("editId") }?.let {
                finishEdit(it, patch.optBoolean("queueOk") && patch.has("queue"))
            }
        }
        if (pendingTransport != null) main.post { resumeTransport() }
        if (s == null) return
        val d = deviceOf(s)
        if (d == null || isMe(d)) {
            // Ours. Back on the line while playing here: the home may have paused it meanwhile, so say again what plays.
            if (patch == null && !s.optBoolean("playing") && here?.state()?.playing == true) report(force = true)
            return
        }
        owed = false
        if (patch != null && receivedPick(patch)) return
        // The music was being moved there, and that device has it now (it claims only once it is heard): done.
        handoff?.let { h -> if (h.state == Handoff.State.Going && h.to?.id == d.id) finish(Handoff.State.Done) }
        // This phone is taking the music over and is not heard yet: the other device plays on meanwhile.
        if (coming != 0) { adopt(patch ?: s); return }
        // A saved queue alone is never permission to take a paused session.
        adopt(patch ?: s)
        if (here?.state()?.playing == true) {
            quiet(plan?.takeIf { previous != null && isMe(previous) && it.matches(previous) && s.optBoolean("playing") })
            return
        }
        follow()
    }

    /** Takes on what the other device says about the queue's songs and where it plays from. */
    private fun adopt(p: JSONObject) {
        p.optJSONObject("web")?.let { w ->
            for (k in w.keys()) w.optJSONObject(k)?.let { o ->
                Previews.remember(k, o.optString("title"), o.optString("artist"), o.optString("art").takeIf { it.isNotBlank() && it != "null" }, o.optString("album"), o.optDouble("duration", 0.0))
            }
        }
        if (p.has("ctx")) {
            ctx = p.optJSONObject("ctx")
            Playback.adoptFrom(ctx?.optString("name").orEmpty())
        }
        // What that device's session was (optional, older devices send none): taking over goes on with its mood,
        // while that session lasts (playing, or paused less than 45 minutes ago by the home's clock).
        val pausedAt = p.optLong("pausedAt", 0L)
        val over = !p.optBoolean("playing") && pausedAt > 0 && clock() + skew - pausedAt >= app.still.music.listen.MoodNumbers.SESSION_GAP
        if (!over) MoodSession.adopt(p.optJSONArray("mood"))
    }

    fun queueOf(s: JSONObject): ConnectQueue? {
        val track = s.optString("track").takeIf { it.isNotBlank() && !s.isNull("track") } ?: return null
        val ids = s.optJSONArray("queue")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.takeIf { it.isNotEmpty() } ?: listOf(track)
        var qi = s.optInt("qi", 0)
        if (ids.getOrNull(qi) != track) qi = ids.indexOf(track)
        // A song not in the queue that came with it (the rest is on its way): that song alone, never another one.
        if (qi < 0) return ConnectQueue(listOf(track), 0, null, s.optBoolean("shuffle"), s.optBoolean("repeat"))
        val order = s.optJSONArray("order")?.let { a -> (0 until a.length()).map { a.optString(it) } }
        val entries = s.optJSONArray("entryIds")?.takeIf { it.length() == ids.size }
            ?.let { a -> List(a.length()) { a.optString(it) } }
            ?.takeIf { it.none(String::isBlank) && it.toSet().size == it.size }
        return ConnectQueue(ids, qi, order, s.optBoolean("shuffle"), s.optBoolean("repeat"), entries,
            s.optInt("autoFrom", -1).takeIf { it in 0..ids.size })
    }

    /** Follows the device that plays (at rest), or stands ready at its place when it has gone. */
    private fun follow() {
        val s = session ?: return
        val h = here ?: return
        // The song is being readied here to take over: left as it is.
        if (coming != 0) return
        if (deviceOf(s).let { it == null || isMe(it) }) return
        val q = queueOf(s) ?: return
        h.follow(q, remotePos(), ready = remote == null)
    }

    /* ------------------------------------------------------------ commands */

    /** Plays here, from where the other device is. */
    fun takeHere(): Boolean {
        val h = here ?: return false
        val s = session
        val elsewhere = s != null && !mine()
        if (elsewhere) {
            // Following tolerates small seeks and unavailable tracks. Taking over must
            // verify the exact song and position before claiming it, just like a fade.
            val queue = queueOf(s) ?: return false
            if (!h.preload(queue, remotePos())) return false
            startingHere()
        }
        val sent = claims
        // Starting the player claims the session by itself (started()); if it was already starting, claim it here.
        h.play()
        if (elsewhere) {
            if (claims == sent) report(claim = true, force = true)
            land(true)
        }
        return true
    }

    /** PlaybackService's player is here (it plays for takeHere). */
    val attached get() = here != null

    fun toggleRemote() = setRemotePlaying(!remotePlaying)

    /** Phone controls only. Commands received from another owner never come through here. */
    internal fun setRemotePlaying(play: Boolean) {
        val owner = remote ?: return
        val output = if (play && !remotePlaying) picks.resumeOutput(owner, clock()) else null
        if (output == null) return tell(if (play) "play" else "pause")
        if (load != null) return playSelectionHere()
        val ticket = Playback.request
        Playback.whenAttached {
            if (ticket != Playback.request || owner != remote || remotePlaying ||
                picks.resumeOutput(owner, clock()) != output) return@whenAttached
            bringHere(play = true, byHand = true, personalOutput = output)
        }
    }

    internal fun refreshOutput() = picks.refreshOutput()

    private fun outputChanged(output: PickRouting.Connection?) {
        val move = handoff
        if (move?.personalOutput != null && move.state == Handoff.State.Going && !picks.connected(move.personalOutput)) {
            giveUp()
        }
        val owner = remote ?: return
        if (!remotePlaying || output == null || load != null || coming != 0 || !picks.offered(owner, output, clock())) return
        val ticket = Playback.request
        val message = StillMusicApp.text(R.string.output_connected, output.destination.name)
        Toasts.show(message, StillMusicApp.text(R.string.continue_here)) {
            if (ticket != Playback.request || load != null || coming != 0 || remote != owner || !remotePlaying ||
                !picks.offered(owner, output, clock())) return@show
            picks.choose(id, clock())
            bringHere(play = true, byHand = true, personalOutput = output.id)
        }
    }

    /** Intercept only the fresh headset gesture, before Media3 converts it into an ordinary pause. */
    internal fun headsetButton(key: KeyEvent): Boolean {
        val owner = remote ?: return false
        if (!remotePlaying || load != null) return false
        val output = picks.headset(owner, key, clock()) ?: return false
        if (coming == 0) bringHere(play = true, byHand = true, personalOutput = output.id)
        return true
    }

    private fun obey(action: String, value: Double?) {
        val h = here ?: return
        // A command still in flight when another device claimed must not take it back.
        if (remote != null) return
        when (action) {
            "play" -> if (!mine()) takeHere() else h.play()
            "pause" -> h.pause()
            "toggle" -> if (!mine() && session?.optBoolean("playing") != true) takeHere() else h.toggle()
            "shuffle" -> if (value == 1.0 || value == 0.0) h.shuffle(value == 1.0)
            "repeat" -> if (value == 1.0 || value == 0.0) h.repeat(value == 1.0)
            "next" -> h.next()
            "prev" -> h.prev()
            "seek" -> if (value != null && value.isFinite()) h.seek(value)
        }
    }

    private class Selection(val id: String, val owner: Device, val track: String, val start: () -> Unit)
    @Volatile private var load: Selection? = null
    internal val hasSelection get() = load != null
    private val loadLate = Runnable { playSelectionHere() }
    internal const val LOAD_MS = 2500L

    private val previewNotice = Runnable {
        val pick = load ?: return@Runnable
        Toasts.show(StillMusicApp.text(R.string.preparing_on, pick.owner.name), StillMusicApp.text(R.string.play_here)) {
            if (load === pick) playOn(null)
        }
    }

    private fun cancelLoad() {
        main.removeCallbacks(previewNotice)
        main.removeCallbacks(loadLate)
        load = null
    }

    /** True when a refusal switched playback here and we must stop following the old owner. */
    private fun receivedPick(patch: JSONObject): Boolean {
        val pick = load ?: return false
        if (patch.optString("loadId") != pick.id || deviceOf(session) != pick.owner) return false
        if (!patch.optBoolean("playing") || patch.optString("track") != pick.track) {
            playSelectionHere()
            return true
        }
        cancelLoad()
        announcePick(pick.owner, pick.track)
        return false
    }

    private fun playSelectionHere() {
        val choice = load ?: return
        cancelLoad()
        choice.start()
    }

    /** Corrections move the current queue at its place, just like the device picker. */
    private fun announcePick(player: Device?, track: String, other: Device? = null) {
        val ticket = Playback.request
        val message = if (player == null) refreshOutput().playing
            else StillMusicApp.text(R.string.playing_on, player.name)
        val action = when {
            player != null -> StillMusicApp.text(R.string.play_here)
            other != null -> StillMusicApp.text(R.string.play_on_device, other.name)
            else -> null
        }
        Toasts.show(message, action) {
            if (ticket != Playback.request || load != null || player != remote) return@show
            val currentTrack = if (player != null) remoteTrackId() else here?.state()?.track
            if (currentTrack != track) return@show
            if (other != null && others.none { it.id == other.id }) {
                Toasts.show(StillMusicApp.text(R.string.device_gone, other.name))
            } else Playback.playOn(other)
        }
    }

    /** The POST only means delivered. Wait for this selection's actual playback report. */
    internal fun select(ids: List<String>, at: Int, from: String, free: Boolean, start: () -> Unit) {
        cancelLoad()
        clearEdits()
        receiving = null
        val owner = remote
        val track = ids[at]
        val local = {
            val open = others
            val other = open.firstOrNull { it.id == owner?.id } ?: open.firstOrNull { it.kind == "computer" } ?: open.firstOrNull()
            start()
            announcePick(null, track, other)
        }
        val to = picks.target(owner, devices, session, homeNow, clock()) ?: return local()
        val choice = Selection(UUID.randomUUID().toString(), to, track, local)
        load = choice
        val context = if (free) JSONObject().put("name", from).put("key", "freeplay") else ctxFor(from)
        val body = JSONObject().put("action", "load").put("loadId", choice.id).put("to", to.id).put("from", id)
            .put("queue", JSONArray(ids)).put("qi", at).put("ctx", context ?: JSONObject.NULL)
            .put("shuffle", !free && remoteShuffle()).put("play", true).put("web", webOf(ids))
        if (to.run.isNotBlank()) body.put("run", to.run)
        fun deliver() {
            if (load !== choice) return
            main.removeCallbacks(loadLate)
            main.postDelayed(loadLate, LOAD_MS)
            send("POST", "/api/command", body) { r, _ ->
                if (load === choice && r == null) playSelectionHere()
            }
        }
        val base = Sync.base
        if (!Previews.isPreview(track) || base == null) return deliver()
        // The desktop gives up after 2350 ms. HEAD waits for the selected stream to be ready
        // without downloading audio or blocking the command sender. Older homes may refuse HEAD.
        val token = Sync.token
        main.postDelayed(previewNotice, 500)
        main.postDelayed(loadLate, PREVIEW_MS)
        StillMusicApp.io {
            try {
                Home.request(base, "/api/web/stream/${Home.enc(track.substringAfter(':'))}", token,
                    method = "HEAD", timeout = LOAD_MS.toInt(), read = PREVIEW_MS.toInt())
            } catch (_: HomeError) {
                // A failed warm-up does not decide whether the player can start the song.
            }
            main.post { deliver() }
        }
    }

    private const val PREVIEW_MS = 12_000L

    private var receiving: Pair<String, String>? = null

    private fun receiveLoad(d: JSONObject) {
        if (!mine() || !d.optBoolean("play") || d.optString("loadId").isBlank()) return
        if (d.has("now") && homeNow - d.optLong("now") >= LOAD_MS) return
        val a = d.optJSONArray("queue") ?: return
        val ids = List(a.length()) { a.optString(it) }
        val at = d.optInt("qi", -1)
        val track = ids.getOrNull(at) ?: return
        adopt(d)
        if (StillMusicApp.instance.library.now.track(track) == null) return
        Stats.radioSeed = null
        receiving = d.getString("loadId") to track
        Playback.startHere(ids, at, d.optJSONObject("ctx")?.optString("name").orEmpty(),
            d.optJSONObject("ctx")?.optString("key") == "freeplay", d.optBoolean("shuffle"))
    }

    /** The session stays authoritative for following and handoff. Only the displayed queue
     * includes pending edits. Each has its own receipt and timeout, including quick corrections. */
    internal var pendingEdits by mutableStateOf<List<QueueEdit>>(emptyList())
        private set

    private fun clearEdits() {
        pendingEdits.forEach { main.removeCallbacksAndMessages(it) }
        pendingEdits = emptyList()
    }

    private fun finishEdit(edit: QueueEdit, accepted: Boolean) {
        if (edit !in pendingEdits) return
        main.removeCallbacksAndMessages(edit)
        pendingEdits = pendingEdits - edit
        if (!accepted) queueFailed()
    }

    internal fun queueFailed() = Toasts.show(StillMusicApp.text(R.string.queue_failed))

    internal fun editQueue(edit: QueueEdit) {
        val owner = remote ?: return
        val body = edit.command().put("to", owner.id).put("from", id)
        if (owner.run.isNotBlank()) body.put("run", owner.run)
        edit.id?.let { body.put("web", webOf(listOf(it))) }
        pendingEdits = pendingEdits + edit
        main.postDelayed({ finishEdit(edit, false) }, edit, LOAD_MS)
        send("POST", "/api/command", body) { result, _ ->
            if (result == null) finishEdit(edit, false)
        }
    }

    internal fun editHere(edit: QueueEdit): Boolean = remote == null && here?.editQueue(edit) == true

    private fun receiveEdit(d: JSONObject) {
        if (!mine() || d.has("now") && homeNow - d.optLong("now") >= LOAD_MS) return
        val edit = runCatching { QueueEdit.read(d) }.getOrNull() ?: return
        adopt(d)
        val accepted = editHere(edit)
        report(force = true, editId = edit.editId, queueOk = accepted)
    }

    /** Asks the device that plays to do something; this phone is its remote. */
    fun tell(action: String, value: Double? = null, to: String? = deviceOf(session)?.id) {
        to ?: return
        val who = devices.firstOrNull { it.id == to }?.name ?: deviceOf(session)?.name.orEmpty()
        val s = session
        // Shown at once; the device's own report confirms it a moment later.
        if (s != null && to == deviceOf(s)?.id) {
            when (action) {
                "play", "pause" -> session = JSONObject(s.toString()).put("pos", remotePos()).put("at", homeNow).put("playing", action == "play")
                "shuffle", "repeat" -> session = JSONObject(s.toString()).put(action, value == 1.0)
                "seek" -> if (value != null) session = JSONObject(s.toString()).put("pos", value).put("at", homeNow)
            }
        }
        val body = JSONObject().put("to", to).put("action", action).put("from", id)
        // To the copy of that device that plays (connect.mjs: one profile open twice).
        deviceOf(s)?.takeIf { it.id == to && it.run.isNotBlank() }?.let { body.put("run", it.run) }
        if (value != null) body.put("value", value)
        // The wait starts now: a quick device can answer before the home's reply to this request is back.
        val mode = action == "shuffle" || action == "repeat"
        val wait = action != "transfer" && !mode
        if (wait) expectAnswer(to, who)
        send("POST", "/api/command", body) { r, error ->
            // Older homes have no mode commands. Keep the choice on this screen until the next report.
            if (r != null || mode && (error as? HomeError)?.status == 400) return@send
            if (wait && expect?.first == to) { main.removeCallbacks(expect!!.second); expect = null }
            Toasts.show(StillMusicApp.text(R.string.device_gone, who))
        }
    }

    /* A song's own sound moved on the remote (connect.mjs `sound`): heard on the device that plays while the
     * control moves, so a phone in the hand changes the sound of the computer that plays at once, and back. */

    private var soundBusy = false
    private var soundNext: JSONObject? = null

    /**
     * This phone's sound sheet moved song [song]'s sound while another device plays: it goes there now,
     * [live] while a finger still moves, once more when it is kept. One request at a time, the newest
     * waiting one replacing older ones, so a drag sends where it has got to, never a backlog. A home or
     * device that does not know `sound` is no error: the change still reaches it with the next sync.
     */
    fun shareSound(song: String, a: Adjust, live: Boolean) {
        val to = remote?.id ?: return
        val adjust = a.copy(at = if (a.at > 0) a.at else clock()).toJson()
        soundNext = JSONObject().put("to", to).put("action", "sound").put("song", song).put("adjust", adjust).put("live", live).put("from", id)
        if (!soundBusy) sendSound()
    }

    private fun sendSound() {
        val body = soundNext ?: run { soundBusy = false; return }
        soundNext = null
        soundBusy = true
        send("POST", "/api/command", body) { _, _ -> sendSound() }
    }

    /** Another device's remote moved a song's sound: heard here at once while it moves, kept when it is let go. */
    private fun soundHeard(d: JSONObject) {
        val song = d.optString("song").ifBlank { return }
        val json = d.optJSONObject("adjust") ?: return
        val a = Adjust.from(json) ?: return
        if (d.optBoolean("live")) { SongSound.live(song, a); return }
        runCatching { StillMusicApp.instance.library }.getOrNull()?.takeAdjust(song, json)
        SongSound.settle()
    }

    /**
     * A timeout is not a disconnect. Keep the route until the device actually goes away.
     */
    private fun expectAnswer(to: String, who: String) {
        expect?.let { main.removeCallbacks(it.second) }
        val r = Runnable {
            if (expect?.first != to) return@Runnable
            expect = null
            silent = to
            Toasts.show(StillMusicApp.text(R.string.device_silent, who))
        }
        expect = to to r
        main.postDelayed(r, ANSWER_MS)
    }
    private const val ANSWER_MS = 3000L
    /** The longest a switch waits for the device it went to to claim the music (ms, app.js HAND_WAIT); then it stays where it was. */
    const val SWITCH_MS = 4500L
    const val OVERLAP_MS = 1200
    /** Untimed claims from older players keep their original, short fade. */
    const val FADE_OUT_MS = 350
    /** A start here heard further behind the other device than this (s) catches up before it claims (app.js takeHere). */
    const val CATCH_UP_S = 0.3
    /** This phone fades in over this as it takes the music over (ms). */
    const val FADE_IN_MS = 350
    /** First muted attempt only. The output head measures the correction before a planned fade. */
    const val START_LATENCY_S = 0.08
    // Allow time for the source to receive the claim and schedule its output.
    // Preparation has already finished and should never be charged a second time.
    private val fadeLeadMs get() = (260L + 2 * time.roundTripMs).coerceAtMost(800L)
    /** The longest a start here waits for its sound before the home hears that it plays (ms). */
    const val HEARD_WAIT_MS = 1500L
    /** How long the place is carried on across the music arriving here (ms). */
    private const val SEAM_MS = 3000L
    /** How long the screens read a start here as playing before the player has said so (ms). */
    private const val LANDING_MS = 1500L
    /** How long a finished switch stays readable, and a failed one says so (ms). */
    private const val DONE_SHOWN_MS = 1200L
    private const val FAILED_SHOWN_MS = 2600L
    /** The longest the home goes without the whole picture from this phone while it plays (ms; connect-sync.js FULL_EVERY). */
    private const val FULL_EVERY = 30_000L
    /** A command older than this when it arrives (the phone was asleep) is old news: whoever sent it has moved on. */
    private const val STALE_MS = 4000L
    /** The live line's beat this phone asks for (s): longer than a tailnet keeps its radio busy after a packet (45 s). */
    internal const val BEAT_S = 120
    /** What every home did before (connect.mjs). */
    internal const val BEAT_OLD_S = 20

    /** Opening the picker gives the decoder a head start without opening
     * a stream, taking focus or changing ownership. The tap still samples
     * the live song position, and takes over any pending preparation. */
    internal fun openingDevices(): () -> Unit {
        val player = here
        val track = remoteTrackId()
        val release = if (remotePlaying && track != null && coming == 0 && !fading)
            player?.warm(track, startPosition()) else null
        return {
            if (here === player && coming == 0 && remote != null) release?.invoke()
        }
    }

    /**
     * Play on: moves the music to `d` from exactly where it is (null or this phone: here), playing or paused as it
     * is (`transfer` with value 1 or 0, as the desktop sends it). Nothing stops here before the other device is
     * heard: its claim says so, and only then does this phone fade out (see [take]).
     */
    fun playOn(d: Device?) {
        picks.choose(d?.id ?: id, clock())
        if (load != null && (d == null || d.id == id)) return playSelectionHere()
        cancelLoad()
        val on = remote?.id ?: id
        if (d == null || d.id == id) { if (remote != null) bringHere(play = remotePlaying, byHand = true); return }
        if (d.id == on) return
        val play = if (mine()) here?.state()?.playing == true else remotePlaying
        begin(d, remote, play, byHand = true)
        // The place (and the whole picture: queue, shuffle, repeat) reaches the home first, so the other device starts exactly here.
        if (mine()) { sentPicture = ""; report(force = true) }
        tell("transfer", if (play) 1.0 else 0.0, d.id)
    }

    /* -------------------------------------------------------------- handoff */

    /** The switch in flight, or the one that just ended (for a moment, so the screens can answer it). */
    var handoff by mutableStateOf<Handoff?>(null)
        private set
    private var handoffs = 0
    // Reuse only a measured, aligned start on the same local route. Still
    // verify every move against the live output, even on a warm return.
    private var lastStart: Pair<PhoneOutput, Double>? = null
    private val measuredLead get() = lastStart?.takeIf { it.first == PhoneOutput.current }?.second
    /** The switch whose song is being readied or started here and is not heard yet (its number), 0 for none. */
    private var coming = 0
    @Volatile private var preparing: Preparation? = null
    /** This phone is fading out, giving the music up. */
    private var fading = false
    /** When the music last came to this phone (its clock): the screens carry the place on across the change. */
    private var landedAt = -1L
    /**
     * The music has just started here and the player has not said so yet: the screens read it as playing, so the
     * light, the cover's size and the play button never dip for the frames in between.
     */
    var landing by mutableStateOf(false)
        private set

    private val handoffLate = Runnable { giveUp() }
    private val handoffForget = Runnable { if (handoff?.state != Handoff.State.Going) handoff = null }
    private val landed = Runnable { landing = false }

    private fun begin(to: Device?, from: Device?, play: Boolean, byHand: Boolean, personalOutput: Int? = null) {
        main.removeCallbacks(handoffLate)
        main.removeCallbacks(handoffForget)
        // A song readied for an earlier switch here is let go.
        if (coming != 0) stopPreparation()
        handoff = Handoff(++handoffs, to, from, play, Handoff.State.Going, byHand, personalOutput = personalOutput)
        main.postDelayed(handoffLate, SWITCH_MS)
    }

    private fun finish(state: Handoff.State) {
        val h = handoff ?: return
        if (h.state != Handoff.State.Going) return
        main.removeCallbacks(handoffLate)
        handoff = h.copy(state = state)
        if (state == Handoff.State.Done && h.personalOutput != null) {
            here?.state()?.track?.let { announcePick(null, it, h.from) }
        }
        main.postDelayed(handoffForget, if (state == Handoff.State.Done) DONE_SHOWN_MS else FAILED_SHOWN_MS)
    }

    /**
     * No claim in time (app.js HAND_WAIT): the music stays where it was, which never stopped, and a quiet toast says
     * so. A start here that is not heard yet fades back out; a song only readied is let go.
     */
    private fun giveUp() {
        val h = handoff ?: return
        if (h.state != Handoff.State.Going) return
        if (h.to == null && coming != 0) {
            val p = here
            stopPreparation()
            if (p?.state()?.playing == true) quiet() else follow()
        }
        finish(Handoff.State.Failed)
        val target = h.to?.name ?: refreshOutput().takeUnless { it.kind == PhoneOutput.Kind.Phone }?.name
        Toasts.show(if (target == null) StillMusicApp.text(R.string.switch_failed_phone)
            else StillMusicApp.text(R.string.switch_failed, target))
    }

    /** Another device plays now (claimed): this phone fades out over it, then rests at that device's place. */
    private fun quiet(plan: FadePlan? = null) {
        val h = here ?: return
        if (fading) return
        fading = true
        val done = { fading = false; follow() }
        if (plan != null) h.fadeAt(plan.at - skew, incoming = false, done)
        else h.fadeOut(FADE_OUT_MS, done)
    }

    /** Paused moves are immediate. For a playing move only a synchronized,
     * already advancing output may claim a planned overlap. */
    private fun bringHere(play: Boolean, byHand: Boolean, suggestion: FadePlan? = null, personalOutput: Int? = null) {
        val h = here ?: return
        val s = session
        if (s == null || mine()) { if (play) h.play(); return }
        val q = queueOf(s) ?: return
        begin(null, remote ?: deviceOf(s), play, byHand, personalOutput)
        // Nothing sounds there (paused, or an older device's transfer while paused): nothing to hand over, so it
        // plays here and claims at once (app.js takeHere).
        if (play && !s.optBoolean("playing")) {
            if (takeHere()) finish(Handoff.State.Done) else giveUp()
            return
        }
        val n = handoffs
        coming = n
        if (play && s.optInt("handoffV") == 1) {
            val from = deviceOf(s) ?: return giveUp()
            val proposed = suggestion?.takeIf { it.matches(from) }
            val prep = Preparation(from, s.getString("track"), proposed?.id ?: UUID.randomUUID().toString())
            preparing = prep
            // Fetch and decode at the first playable seek point, in parallel with
            // clock calibration and the advisory notice. Reuse that buffer on a fast start.
            val rate = remoteRate
            val previous = measuredLead
            val lead = previous ?: START_LATENCY_S
            val target = seekPoint(remotePos() + rate * lead)
            val loaded = h.preload(q, target) {
                if (preparing !== prep) return@preload
                if (previous == null && remoteRate == rate && remotePos() <= target) primeAt(prep, target, rate)
                else align(prep, lead)
            }
            if (preparing !== prep) return
            if (!loaded) return giveUp()
            if (!time.calibrated) probe(3)
            if (prep.claim == null) {
                if (proposed == null) revise() else waitUntil(proposed.at)
            }
            return
        }
        val ok = h.preload(q, if (play) startPosition() else remotePos(), immediate = play) { if (play && coming == n) startHere(n, q) }
        // This phone cannot play that song (not synced, home away): nothing changes, and the toast says so.
        if (!ok) { if (coming == n) giveUp(); return }
        // Paused: nothing to hear, so it is claimed at once, standing at the other device's place.
        if (!play) heard(n, play = false)
    }

    private fun stopPreparation() {
        main.removeCallbacks(reviseLate)
        preparing = null
        coming = 0
        here?.cancel()
    }

    private val reviseLate = Runnable { revise() }

    private fun waitUntil(at: Long) {
        handoff = handoff?.copy(startAt = at)
        main.removeCallbacks(reviseLate)
        main.postDelayed(reviseLate, (at - homeNow - 100).coerceAtLeast(0))
    }

    // Estimates never arm a fade. Keep the sender informed during a slow
    // decode or seek, even if it is the receiver that initiated the move.
    private fun revise() {
        val prep = preparing ?: return
        val plan = prep.plan(homeNow, remotePos(), remoteRate, 800)
        val request = JSONObject().put("action", "handoff").put("from", id).put("to", prep.from.id)
            .put("run", prep.from.run).put("handoff", plan.json())
        send("POST", "/api/command", request) { _, _ -> }
        waitUntil(plan.at)
    }

    private fun seekPoint(sec: Double) = kotlin.math.ceil(sec * 10) / 10

    // Start the decoder before T, at zero gain. The first moving sample
    // measures the whole output path, including any time spent seeking.
    private fun align(prep: Preparation, lead: Double) {
        // Use a reproducible seek point. Decoders can trim to a packet
        // boundary, which would otherwise change the measured delay each try.
        val rate = remoteRate
        val earliest = remotePos() + lead * rate
        val target = seekPoint(earliest)
        val wait = Math.round((target - earliest) * 1000 / rate)
        main.postDelayed({
            if (preparing === prep) primeAt(prep, target, rate)
        }, wait)
    }

    private fun primeAt(prep: Preparation, target: Double, rate: Double) {
        val h = here ?: return
        val lead = (target - remotePos()) / rate
        h.prime(target, rate) {
            if (preparing !== prep) return@prime
            val state = h.state()
            if (state == null || state.track != prep.track || !state.playing || !remotePlaying) {
                giveUp()
                return@prime
            }
            val pos = remotePos()
            val now = homeNow
            val error = pos - state.posSec
            if (abs(error) > .012 || abs(state.rate - remoteRate) > .0001 || !time.calibrated) {
                val measured = (lead + error / rate).coerceIn(0.0, 1.5)
                align(prep, measured)
                return@prime
            }
            lastStart = PhoneOutput.current to (lead + error / rate).coerceIn(0.0, 1.5)
            val plan = prep.plan(now, pos, rate, fadeLeadMs)
            if (remoteDur() > 0 && plan.pos + OVERLAP_MS * rate / 1000 >= remoteDur()) {
                giveUp()
                return@prime
            }
            commitFade(prep, plan, state, now, lead)
        }
    }

    private fun commitFade(prep: Preparation, plan: FadePlan, state: HereState, now: Long, lead: Double) {
        main.removeCallbacks(reviseLate)
        prep.claim = plan
        handoff = handoff?.copy(startAt = plan.at)
        val body = bodyOf(state, true, now, true).put("claim", true).put("handoff", plan.json())
        // The live event and the HTTP acknowledgement race. Either can
        // arm the receiver, exactly once. No optimistic owner while muted.
        send("PUT", "/api/session", body) { r, error ->
            if (preparing !== prep || prep.claim !== plan) return@send
            if (r == null) {
                if ((error as? HomeError)?.status == 409) {
                    prep.claim = null
                    revise()
                    main.postDelayed({ if (preparing === prep) align(prep, lead) }, 64)
                } else refresh()
                return@send
            }
            if (FadePlan.read(r) != plan) { giveUp(); return@send }
            val accepted = JSONObject(body.toString()).put("device", meJson()).put("at", r.getLong("at")).put("seq", r.getLong("seq"))
            for (key in listOf("claim", "handoff", "posAt", "id", "run", "name", "kind")) accepted.remove(key)
            take(accepted, null, plan)
        }
    }

    private fun accept(prep: Preparation) {
        val plan = prep.claim ?: return
        preparing = null
        coming = 0
        main.removeCallbacks(reviseLate)
        sentPicture = ""
        here?.fadeAt(plan.at - skew, incoming = true) {}
        land(true)
        finish(Handoff.State.Done)
    }

    private fun startPosition() = remotePos() + remoteRate * (measuredLead ?: START_LATENCY_S)

    // On older desktops the playing claim itself is the fade-and-pause signal.
    // Send it at first sound. A separate pause would risk cutting off a stalled move.
    private fun startHere(n: Int, q: ConnectQueue) {
        val h = here ?: return
        val s = session ?: return
        // Moved on to another song there meanwhile: that one is readied instead (the switch's own wait still runs).
        val now = queueOf(s)
        if (!mine() && now != null && now.ids.getOrNull(now.qi) != q.ids.getOrNull(q.qi)) {
            if (!h.preload(now, startPosition(), immediate = true) { if (coming == n) startHere(n, now) }) giveUp()
            return
        }
        fun start(corrected: Boolean) {
            val rate = remoteRate
            h.startMuted(startPosition(), rate) {
                if (coming != n) return@startMuted
                val state = h.state()
                if (state == null || !state.playing || state.track != remoteTrackId() ||
                    !remotePlaying || remote != handoff?.from) return@startMuted giveUp()
                // If the initial network read was slow, catch up while silent.
                // Keep the source playing until the new seek has produced sound.
                if (!corrected && remotePos() - state.posSec > CATCH_UP_S) {
                    start(corrected = true)
                    return@startMuted
                }
                h.fadeIn(FADE_IN_MS)
                heard(n, play = true)
            }
        }
        start(corrected = false)
    }

    /** The music is here (heard, or taken paused): this phone claims the session, and the switch is done. */
    private fun heard(n: Int, play: Boolean) {
        if (coming != n) return
        coming = 0
        land(play)
        startingHere(play = play)
        report(claim = true, force = true)
        finish(Handoff.State.Done)
    }

    private fun land(play: Boolean) {
        landedAt = clock()
        main.removeCallbacks(landed)
        landing = play
        if (play) main.postDelayed(landed, LANDING_MS)
    }

    /* ------------------------------------------------------------- network */

    /** Commands and reports stay ordered. A timing estimate is advisory and
     * must never hold the final claim behind a slow command acknowledgement. */
    internal fun send(method: String, route: String, body: JSONObject, done: (JSONObject?, Exception?) -> Unit) {
        val hook = netHook
        val base = Sync.base
        val token = Sync.token
        val editId = body.optString("editId").takeIf { body.optString("action") == "queue" }
        val transfer = preparing.takeIf { body.has("handoff") }
        val loading = body.optString("action") == "load" || editId != null || transfer != null
        val probing = route == "/api/clock"
        val executor = if (probing || body.optString("action") == "handoff") probes else out
        val sampled = time
        val active = line
        executor.execute {
            // An earlier request can occupy the serial sender beyond this gesture's entire deadline.
            if (editId != null && pendingEdits.none { it.editId == editId }) return@execute
            if (transfer != null && preparing !== transfer) return@execute
            // Exclude the send queue and main-thread delivery from the round trip.
            val sent = clock()
            val r = try {
                if (body.optString("action") == "load" && load?.id != body.optString("loadId")) return@execute
                val result = hook?.invoke(method, route, body) ?: Home.request(
                    base ?: throw HomeError(0, "no home"), route, token, method, body.takeIf { method != "GET" },
                    timeout = if (probing) 3000 else if (loading) LOAD_MS.toInt() else 8000,
                    read = if (probing) 3000 else if (loading) LOAD_MS.toInt() else 120000,
                ) as JSONObject
                result to null
            } catch (e: Exception) { null to e }
            val got = clock()
            main.post {
                val now = r.first?.optLong("now")
                if (now != null && now > 0 && sampled === time && (!probing || active === line)) {
                    val previous = skew
                    time.roundTrip(now, sent, got)
                    // The initial report may have used only the one-way estimate.
                    if (probing && abs(previous - skew) > 5 && mine() && session?.optBoolean("playing") == true)
                        report(force = true)
                }
                done(r.first, r.second)
            }
        }
    }

    /** Keeps the live line open while `why` holds (the app shown, the music playing). Let go, it closes after half a minute. */
    fun hold(why: String) {
        holds += why
        main.removeCallbacks(letGo)
        // The screen is back (with the line still open, or opening again): what it shows is checked against the home at once.
        if (why == "app" && ready) refresh()
        open()
        // Without an answer from the home, reports wait no longer than this.
        if (!ready && !main.hasCallbacks(readyTimeout)) main.postDelayed(readyTimeout, 6000)
    }
    fun release(why: String) {
        holds -= why
        if (holds.isEmpty()) { main.removeCallbacks(letGo); main.postDelayed(letGo, 30_000) }
    }
    private val letGo = Runnable { if (holds.isEmpty()) close() }

    /** The home changed (connected, disconnected, another one): a fresh line. */
    fun homeChanged() {
        close()
        if (coming != 0) stopPreparation()
        cancelLoad()
        endTake.run()
        receiving = null
        pendingTransport = null
        pendingPick = null
        holds.remove("transport")
        main.removeCallbacks(readyTimeout)
        resumedRun = ""
        picks.stopWatching()
        picks = PickRouting()
        if (attached) picks.watch(::outputChanged)
        session = null
        ready = false
        sentPicture = ""; fullAt = 0; sentSig = ""; owed = false; time = ConnectClock()
        if (!Sync.connected) ready = true
        open()
    }

    private fun open() {
        if (line != null || holds.isEmpty() || !Sync.connected || netHook != null) return
        val base = Sync.base ?: return
        val token = Sync.token ?: return
        sentOut = outNow()
        line = LiveLine(base, token, id, name, kind, run, sentOut, beatS, { l, event, data -> main.post { heard(l, event, data) } }, { l, status, silent -> main.post { ended(l, status, silent) } }).also { it.start() }
        watchCheck()
    }

    private fun close() {
        main.removeCallbacks(measure)
        line?.close()
        line = null
        main.removeCallbacks(reopen)
        lineLost()
        ready = false
        main.removeCallbacks(readyTimeout)
    }

    internal fun lineLost() {
        haveDevices = false
        devices = emptyList()
        helloAt = 0L
        watchCheck()
        updateRoute()
    }

    private val reopen = Runnable { open() }

    private fun ended(l: LiveLine, status: Int, silentMs: Long) {
        if (l !== line) return
        main.removeCallbacks(measure)
        line = null
        lineLost()
        // A line that was open and quiet for most of a minute, then went: twice, and the home is asked to beat as before.
        if (status == 200 && beatS > BEAT_OLD_S && silentMs >= 50_000L && ++quietDrops >= 2) beatS = BEAT_OLD_S
        // Away from the screen nobody waits for the line: the home is tried less often while it stays unreachable.
        val most = if ("app" in holds) 60_000L else 180_000L
        val wait = if (status == 401 || status == 403) 60_000L else min(most, 3000L shl retry.coerceAtMost(6))
        retry++
        main.removeCallbacks(reopen)
        main.postDelayed(reopen, wait)
    }

    private fun heard(l: LiveLine, event: String, data: String) {
        if (l !== line) return
        val d = runCatching { JSONObject(data) }.getOrNull() ?: return
        hear(event, d)
    }

    /** One event from the live line (tests call it directly). */
    internal fun hear(event: String, d: JSONObject) {
        // A command is judged by the clock as it was before it (its own time is the late part), and never sets it.
        if (event == "command") {
            if (d.has("now") && clock() + skew - d.optLong("now") >= STALE_MS) return
            if (d.optString("action") == "handoff") {
                val plan = FadePlan.read(d) ?: return
                val h = handoff ?: return
                if (mine() && h.state == Handoff.State.Going && h.to?.id == d.optString("from") &&
                    plan.from == id && (plan.run == run || plan.run == resumedRun)) handoff = h.copy(startAt = plan.at)
                return
            }
            if (d.optString("action") == "transfer") {
                val suggestion = FadePlan.read(d)
                if (suggestion != null && deviceOf(session)?.let { suggestion.matches(it) } != true) return
                bringHere(d.optDouble("value", 1.0) != 0.0, byHand = false, suggestion)
                return
            }
            if (d.optString("action") == "queue") return receiveEdit(d)
            if (d.optString("action") == "load") return receiveLoad(d)
            if (d.optString("action") == "volume") {
                if (ownsVolume()) phoneVolume?.command(d)
                return
            }
            if (d.optString("action") == "sound") { soundHeard(d); return }
            obey(d.optString("action"), if (d.has("value") && !d.isNull("value")) d.optDouble("value") else null)
            return
        }
        if (d.has("now")) time.event(d.optLong("now"), clock())
        when (event) {
            "hello" -> {
                retry = 0
                helloAt = clock()
                // The home paused this phone's music when its line went: playing here, it hears the place again at once.
                main.post { if (mine() && here?.state()?.playing == true) report(force = true) }
                resumedRun = d.optString("resumedRun")
                if (d.has("now")) probe(3)
                // The output can change between opening the line and the home knowing it.
                if (outNow() != sentOut) outputMoved()
            }
            "library" -> Sync.checkRevision(d.optLong("rev"))
            "profile" -> if (Recommendations.enabled) SharedProfile.sync()
            "session" -> take(d.optJSONObject("session"), null, FadePlan.read(d))
            "patch" -> {
                val p = d.optJSONObject("patch") ?: return
                // In order (app/connect-sync.js applyPatch): an older change is dropped; a missed one, or one whose
                // song is not in its queue, fetches the whole session.
                val old = session
                val have = old?.optLong("seq", -1L) ?: -1L
                val seq = p.optLong("seq", -1L)
                if (old != null && have >= 0 && seq >= 0 && seq <= have) {
                    // A concurrent GET can already contain this very update, but only the live
                    // patch carries its receipt. Never replay the state or an older selection.
                    if (seq == have && p.has("loadId")) receivedPick(p)
                    return
                }
                val s = JSONObject((old ?: JSONObject()).toString())
                for (k in p.keys()) if (k !in setOf("loadId", "editId", "queueOk")) s.put(k, p.get(k))
                if (p.has("queue") && !p.has("entryIds")) s.remove("entryIds")
                take(s, p)
                if (old == null || (have >= 0 && seq > have + 1) || !consistent(s)) refresh()
            }
            "devices" -> {
                haveDevices = true
                val a = d.optJSONArray("devices") ?: JSONArray()
                devices = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Device.of(it, withRun = false) }
                watchCheck()
                updateRoute()
                follow()
                if (load != null && devices.none { it.id == load?.owner?.id }) playSelectionHere()
                resumePick.run()
            }
        }
    }

    /** The song is in the queue that came with it (or there is no queue). */
    internal fun consistent(s: JSONObject): Boolean {
        val track = s.optString("track").takeIf { it.isNotBlank() && !s.isNull("track") } ?: return true
        val q = s.optJSONArray("queue") ?: return true
        if (q.length() == 0) return true
        for (i in 0 until q.length()) if (q.optString(i) == track) return true
        return false
    }

    private var refreshing = false
    /** The whole session again from the home: a change was missed or does not fit, or the screen came back. */
    fun refresh() {
        if (refreshing || !Sync.connected) return
        refreshing = true
        send("GET", "/api/session", JSONObject()) { r, _ ->
            refreshing = false
            val s = r?.optJSONObject("session") ?: return@send
            val have = session?.optLong("seq", -1L) ?: -1L
            if (have > s.optLong("seq", -1L)) return@send
            take(s, null)
            if (!haveDevices && r.has("devices")) hear("devices", r)
        }
    }

    /** Back to the start (tests). */
    internal fun reset() {
        close()
        here?.let(::detach)
        onRouteChanged = null
        onWatchedChanged = null
        cancelLoad()
        endTake.run()
        receiving = null
        pendingTransport = null
        pendingPick = null
        picks = PickRouting()
        holds.clear()
        main.removeCallbacksAndMessages(null)
        resumedRun = ""
        session = null; devices = emptyList(); time = ConnectClock(); here = null; ready = false; pendingClaim = false; ctx = null; silent = null; expect = null
        handoff = null; coming = 0; fading = false; landedAt = -1L; landing = false; place.reset()
        sentPicture = ""; fullAt = 0; sentSig = ""; sentAt = 0; retry = 0; owed = false; refreshing = false; metaTrack = null; asked.clear()
        sentOut = null
        listening = false; quietStart = false; sounds++
        helloAt = 0L; probedAt = -1_000_000L; beatS = BEAT_S; quietDrops = 0; unsent = false; unsentTries = 0; unsentTicks = 0; wasWatched = false
    }
    internal fun markReady() { ready = true; resumeTransport() }
    /** Waits until every request sent so far has been answered (tests). */
    internal fun drain() { probes.submit { }.get(); out.submit { }.get() }
}

/**
 * The live line: server-sent events from GET /api/live, read on its own
 * thread. The home writes a comment every [beatS] seconds (asked with `beat`;
 * an older home every 20 s), so a line silent for that and a minute more is
 * dead and gets closed.
 */
class LiveLine(
    private val base: String, private val token: String, private val id: String, private val name: String, private val kind: String, private val run: String,
    /** What the device plays through (JSON, Device.out), or null for its own speaker. */
    private val out: String?,
    private val beatS: Int,
    private val onEvent: (LiveLine, String, String) -> Unit,
    /** The status, and how long the line had been silent when it ended (ms). */
    private val onEnd: (LiveLine, Int, Long) -> Unit,
) {
    @Volatile private var lastAt = android.os.SystemClock.elapsedRealtime()
    @Volatile private var conn: HttpURLConnection? = null
    @Volatile private var closed = false

    fun start() { Thread({ run() }, "still-connect-line").apply { isDaemon = true }.start() }

    private fun run() {
        var status = 0
        try {
            val url = "$base/api/live?t=${Home.enc(token)}&id=${Home.enc(id)}&name=${Home.enc(name)}&kind=${Home.enc(kind)}&run=${Home.enc(run)}" +
                (out?.let { "&out=${Home.enc(it)}" } ?: "") + "&beat=$beatS"
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = beatS * 1000 + 65_000
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("Cache-Control", "no-cache")
            }
            conn = c
            status = c.responseCode
            if (status != 200) return
            c.inputStream.bufferedReader().use { r ->
                var event = "message"
                val data = StringBuilder()
                while (!closed) {
                    val ln = r.readLine() ?: break
                    lastAt = android.os.SystemClock.elapsedRealtime()
                    when {
                        ln.isEmpty() -> { if (data.isNotEmpty()) onEvent(this, event, data.toString()); event = "message"; data.setLength(0) }
                        ln.startsWith(":") -> Unit
                        ln.startsWith("event:") -> event = ln.substring(6).trim()
                        ln.startsWith("data:") -> { if (data.isNotEmpty()) data.append('\n'); data.append(ln.substring(5).removePrefix(" ")) }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { conn?.disconnect() }
            if (!closed) onEnd(this, status, android.os.SystemClock.elapsedRealtime() - lastAt)
        }
    }

    fun close() {
        closed = true
        val c = conn
        Thread { runCatching { c?.disconnect() } }.start()
    }
}
