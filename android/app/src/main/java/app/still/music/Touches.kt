package app.still.music

import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.still.music.listen.Signals
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What you do while a song plays on this phone (docs/signals.md, app.js touch; 25 December 2026: "every micro
 * interaction of the user can mean things"). Each touch is counted on the listen of the song that plays here and goes
 * into its one event at the end, with a strength (MoodSession.leave); both paths on are worked out again with it, a
 * moment after the last touch. Every control reaches it through one place, so the app, the notification, the lock
 * screen, headset keys and a command from another device count the same:
 *   volume       PhoneVolume (the media stream, whoever moved it), settled 0.9 s, only while Still plays here, never
 *                around a change of output (headphones, a car)
 *   a seek       the player's seek (PlaybackService), a drag once, from where it began
 *   Previous     the session's player and Still Connect's prev (PlaybackService.leavingBack)
 *   Up next      a song chosen further down (the session's seekTo) or taken out (the queue's edit)
 *   the rest     Library (like, archive, delete), Profile (goosebumps, a playlist, Less like this), the player's
 *                repeat, an artist or album page opened, SongSound (its sound set by hand)
 * Not touches (the phone's judgement): a pause of any kind (a call, audio focus lost, headphones pulled out, a car gone),
 * a cover peeked at and let go, what another device plays. Only the main thread calls in.
 */
object Touches {
    /** The listen the touches belong to (Profile: the song the meter hears), and what was done in it. */
    private var id: String? = null
    private var still = false
    private var counts: HashMap<String, Int>? = null
    private var back = false
    private var other = false
    private var aheadAt = 0.0
    /** Its end was counted: what comes after says nothing about it. */
    private var done = false
    /** Still plays here now (the current deck is playing, not held back by a call or lost focus). */
    @Volatile var playing = false
    /** QueuePicks plans both paths again this many ms later (its service sets it). */
    internal var replan: ((Long) -> Unit)? = null
    private val main by lazy { Handler(android.os.Looper.getMainLooper()) }
    private var elapsed: () -> Long = { Profile.elapsedRealtime() }

    /** A new listen begins here (Profile.arrived): [still]: Still chose this song (Freeplay, a radio, autoplay). */
    fun begin(id: String?, still: Boolean) {
        this.id = id; this.still = still
        counts = null; back = false; other = false; aheadAt = 0.0; done = false
        seek = null; main.removeCallbacks(seekSettle)
        pausedAt = 0L
    }

    /** What was done in the listen of [forId], for MoodSession (with what each kind proved for this listener). */
    fun doneFor(forId: String?): MoodSession.Done =
        if (forId == null || forId != id) MoodSession.Done(trust = SignalLog.trust)
        else MoodSession.Done(counts?.let { HashMap(it) }, back, other, aheadAt, SignalLog.trust)

    /** Whether Still chose the song of the listen now (a replay of it keeps that). */
    fun stillFor(forId: String): Boolean = forId == id && still

    /** The listen ended and its end is counted (Profile.finish): it takes no more touches. Whether Still chose it. */
    fun finish(forId: String): Boolean { val s = forId == id && still; if (forId == id) done = true; return s }

    /** The touches of the listen now, for its long term record (only the quiet ones count there). */
    fun quiet(forId: String?): Map<String, Int> = if (forId != null && forId == id) Signals.quiet(counts) else emptyMap()

    /** You did [kind] while [forId] plays here. Both continuations are worked out again with it. */
    fun touch(kind: String, forId: String? = id) {
        if (Signals.TOUCH[kind] == null) return
        // Not about the song that plays here: written down, it says nothing about the moment.
        if (forId == null || forId != id || done || Connect.remote != null) { Diary.note(kind, forId); return }
        val c = counts ?: HashMap<String, Int>().also { counts = it }
        c[kind] = (c[kind] ?: 0) + 1
        SignalLog.add(Signals.Row(Profile.clock(), kind, forId))
        replan?.invoke(600)
    }

    /** Taken back (Undo, or the button pressed again). */
    fun untouch(kind: String, forId: String? = id) {
        Diary.note("undo", forId, kind)
        val c = counts ?: return
        if (forId == null || forId != id || (c[kind] ?: 0) <= 0) return
        c[kind] = c.getValue(kind) - 1
        replan?.invoke(600)
    }

    /** Its own sound set by hand: once a listen. */
    fun tuned(forId: String) { if (forId == id && (counts?.get("tuned") ?: 0) == 0) touch("tuned", forId) }

    /** A page opened: the artist or the album of the song that plays is a touch of it. */
    fun looked(route: Any) {
        val songId = id ?: return
        val t = StillMusicApp.instance.library.now.track(songId) ?: return
        val hit = when (route) {
            is app.still.music.ui.Route.Artist -> route.name.trim().lowercase().let { n -> n.isNotEmpty() && (t.artist.trim().lowercase() == n || t.artistNames.any { it.trim().lowercase() == n }) }
            is app.still.music.ui.Route.Album -> t.album.isNotBlank() && route.albumKey == "${t.album}|${t.artist}"
            else -> false
        }
        if (hit) touch("look", songId)
    }

    /** Left with Previous for the song before: hardly a word against this one. */
    fun back() { if (id != null && !done && Connect.remote == null) back = true }

    /** Left because you chose another song ([to]): it only gave way. */
    fun gaveWay(to: String) { if (id != null && to != id && !done && !back) other = true }

    /**
     * A song that did not play was turned down (docs/signals.md): jumped over in Up next ([Signals.PASSED], "passed")
     * or taken out of it ([Signals.REMOVED], "removed"). Only Still's songs; never part of a run, never the long term.
     */
    fun passedOver(songId: String, w: Double, kind: String) {
        if (Connect.remote != null) return
        MoodSession.passed(songId, w)
        SignalLog.add(Signals.Row(Profile.clock(), kind, songId))
    }

    /* ------------------------------------------------------------ Still's songs in the queue */

    /**
     * Whether a song in this phone's queue is one Still chose: in Freeplay or a radio every song you did not queue (a
     * radio's seed aside), else autoplay's. Songs you chose this session are yours wherever they are.
     */
    fun stills(item: MediaItem, first: String?): Boolean {
        val x = item.mediaMetadata.extras
        if (x?.getBoolean(PlaybackService.QUEUED) == true || MoodSession.wasPicked(item.mediaId)) return false
        if (x?.getBoolean(PlaybackService.AUTO) == true || Playback.freeSession != null) return true
        val seed = Stats.radioSeed
        return seed != null && first == seed && item.mediaId != seed
    }

    /** A song further down Up next was chosen ([index] in the player): Still's songs before it were seen and passed over (the next five). */
    fun jumping(p: Player, index: Int): List<String> {
        if (Connect.remote != null || id == null || p.mediaItemCount == 0) return emptyList()
        val order = PlaybackService.playOrder(p)
        val at = order.indexOf(p.currentMediaItemIndex)
        val to = order.indexOf(index)
        if (at < 0 || to <= at + 1) return emptyList()
        val first = p.getMediaItemAt(0).mediaId
        val past = ArrayList<String>()
        for (k in at + 1 until to) { val item = p.getMediaItemAt(order[k]); if (stills(item, first)) past += item.mediaId; if (past.size >= 5) break }
        return past
    }
    /** After the jump: each of them a mild no, and the paths on worked out again at once. */
    fun passed(ids: List<String>) {
        if (ids.isEmpty()) return
        for (s in ids) passedOver(s, Signals.PASSED, "passed")
        replan?.invoke(0)
    }

    /** A song taken out of Up next: one of Still's is a no for the moment (a list's or yours says nothing). */
    fun removing(p: Player, index: Int) {
        if (Connect.remote != null || index !in 0 until p.mediaItemCount) return
        val item = p.getMediaItemAt(index)
        if (!stills(item, p.getMediaItemAt(0).mediaId)) return
        passedOver(item.mediaId, Signals.REMOVED, "removed")
        replan?.invoke(0)
    }

    /* ------------------------------------------------------------ repeat */

    private var repeat = Player.REPEAT_MODE_OFF
    /** The player's repeat changed (from any control): turned on while a song plays is a touch, off takes it back. */
    fun repeatChanged(mode: Int) {
        val was = repeat
        repeat = mode
        if (was == Player.REPEAT_MODE_OFF && mode != Player.REPEAT_MODE_OFF) touch("repeat")
        else if (mode == Player.REPEAT_MODE_OFF && was != Player.REPEAT_MODE_OFF) untouch("repeat")
    }

    /* ------------------------------------------------------------ the place in the song */

    private class Seek(val id: String, val from: Double, var to: Double)
    private var seek: Seek? = null
    private val seekSettle = Runnable { seekDone() }

    /** The player moved within [songId] from [fromMs] to [toMs] (any control). A drag counts once, from where it began. */
    fun seeked(songId: String?, fromMs: Long, toMs: Long) {
        if (songId == null || songId != id || done || Connect.remote != null) return
        val s = seek
        if (s == null || s.id != songId) {
            // The player's own first steps (a handover, a retry) say nothing.
            if (heard() <= 1) return
            seek = Seek(songId, fromMs / 1000.0, toMs / 1000.0)
        } else s.to = toMs / 1000.0
        main.removeCallbacks(seekSettle)
        main.postDelayed(seekSettle, 500)
    }

    private fun seekDone() {
        val s = seek ?: return
        seek = null
        if (s.id != id || done) return
        val heard = heard()
        Diary.note("seek", s.id, listOf(Math.round(s.from), Math.round(s.to)))
        val kind = Signals.seekKind(s.from, s.to, duration(), heard) ?: return
        if (kind == "ahead") aheadAt = heard
        touch(kind)
    }

    private fun heard() = Profile.meter.heardNow(id, Playback.positionMs())
    private fun duration(): Double = id?.let { StillMusicApp.instance.library.now.track(it)?.duration } ?: 0.0

    /* ------------------------------------------------------------ the volume */

    private var volFrom: Double? = null
    private var volAt = 0L
    private var volTo: Double? = null
    private var volRoute: PhoneOutput? = null
    private val volSettle = Runnable { volumeDone() }
    /** A change of output this close to a change of level made it (Android restores each output's own level). */
    private const val ROUTE_MS = 3_000L

    /**
     * The media stream's level moved from [before] to [after] (0 to 1; PhoneVolume, whoever moved it: the keys, a
     * command from another device). Settled 0.9 s, clearly up or down says something about the song that plays here.
     */
    fun volume(before: Double?, after: Double?) {
        if (!playing || id == null || done || Connect.remote != null) { volFrom = null; return }
        if (volFrom == null) { volFrom = before; volAt = elapsed(); volRoute = PhoneOutput.current }
        volTo = after
        main.removeCallbacks(volSettle)
        main.postDelayed(volSettle, 900)
    }

    private fun volumeDone() {
        val from = volFrom
        val to = volTo
        volFrom = null
        if (from != null && to != null && from != to) Diary.note("volume", id, listOf(round2(from), round2(to)))
        // Muted or from mute, nothing playing here now, or the song only just began.
        if (from == null || to == null || from == 0.0 || to == 0.0 || !playing || done || heard() <= 1) return
        // Headphones or a car came or went: Android set that output's own level, nobody turned it.
        runCatching { Connect.refreshOutput() }
        if (PhoneOutput.current != volRoute || PhoneOutput.changedAt >= volAt - ROUTE_MS) return
        if (to - from >= .08) touch("louder") else if (from - to >= .12) touch("softer")
    }

    private fun round2(x: Double) = Math.round(x * 100) / 100.0

    /* ------------------------------------------------------------ speed and reverb */

    private class FxMove(val id: String?, val was: Float, var to: Float)
    private val fx = LinkedHashMap<Char, FxMove>()
    private val fxSettle = Runnable { fxDone() }

    /**
     * A hand set the speed ([key] 's') or the reverb ('r') of [songId] from [was] to [to] (Speed.set, the one place every
     * hand on them goes through). Once it rests (0.9 s), one row from where it began; making it fit the song that plays
     * is a touch of it (`tuned`), putting it back as recorded is none (app.js fxTouched).
     */
    fun fx(key: Char, songId: String?, was: Float, to: Float) {
        val f = fx[key]
        if (f == null || f.id != songId) fx[key] = FxMove(songId, was, to) else f.to = to
        main.removeCallbacks(fxSettle)
        main.postDelayed(fxSettle, 900)
    }

    private fun fxDone() {
        val all = ArrayList(fx.entries)
        fx.clear()
        for ((k, m) in all) {
            if (kotlin.math.abs(m.to - m.was) < .005f) continue
            val kind = if (k == 's') "speed" else "reverb"
            val x = listOf(round2(m.was.toDouble()), round2(m.to.toDouble()))
            val songId = m.id
            if (songId == null) Diary.note(kind, null, x) else SignalLog.add(Signals.Row(Profile.clock(), kind, songId, to = round2(m.to.toDouble())), x)
            val plain = if (k == 's') 1f else 0f
            if (songId != null && kotlin.math.abs(m.to - plain) > .001f) tuned(songId)
        }
    }

    /* ------------------------------------------------------------ where a command came from */

    private var viaWhat: String? = null
    private var viaAt = 0L

    /** The next command comes from [what] (the cover swiped, the pill, a headset key): said just before it is sent. */
    fun via(what: String) { viaWhat = what; viaAt = elapsed() }

    /**
     * A control reached the player ([a]: "play", "pause", "next", "prev"; [by]: who sent it, as PlaybackService tells
     * apart: "app", "notification", "lock", "car", "other device", ...). A word from [via] in the last 1.5 s says more.
     * Written down only: what it means is counted elsewhere (a skip at the song's end, Previous in [back]).
     */
    fun did(a: String, by: String?) {
        val hint = viaWhat?.takeIf { elapsed() - viaAt <= 1_500 }
        viaWhat = null
        Diary.note("do", id, mapOf("a" to a, "by" to (hint ?: by ?: "app")))
    }

    private var pausedAt = 0L

    /** Still paused or went on here (any cause: a hand, a call, focus lost): written down, never a touch. */
    fun paused(songId: String?, paused: Boolean, positionMs: Long) {
        if (songId == null || songId != id) return
        if (paused) { if (pausedAt == 0L) { pausedAt = elapsed(); Diary.note("paused", songId, positionMs / 1000) } }
        else if (pausedAt != 0L) { Diary.note("resumed", songId, (elapsed() - pausedAt) / 1000); pausedAt = 0L }
    }

    /** The page in sight (App.push): its kind only, never what was typed in search. */
    @Volatile var page: String? = null

    /** A page was opened. */
    fun opened(route: Any) {
        page = route::class.simpleName?.lowercase()
        Diary.note("page", null, page)
        looked(route)
    }

    /** The media stream's level now (0 to 1), for a song's end row. */
    fun volumeNow(): Double? = runCatching {
        val a = StillMusicApp.instance.getSystemService(android.media.AudioManager::class.java)
        val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        if (max <= 0) null else round2(a.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toDouble() / max)
    }.getOrNull()

    /** The phone plays through another output now: only its kind, never a device's name. */
    internal fun output(kind: PhoneOutput.Kind) {
        val what = when (kind) {
            PhoneOutput.Kind.Phone -> "speaker"
            PhoneOutput.Kind.Car -> "car"
            PhoneOutput.Kind.AirPods, PhoneOutput.Kind.AirPodsMax, PhoneOutput.Kind.Earbuds, PhoneOutput.Kind.Headphones, PhoneOutput.Kind.WiredHeadphones -> "headphones"
            else -> "bluetooth"
        }
        Diary.note("output", id, what)
    }

    /**
     * The app went to the background: what was set and left alone long enough now belongs to the song (Fits), and the
     * diary is written at once (app.js pagehide).
     */
    fun left() {
        val songId = id
        if (songId != null && !done && Speed.shown) {
            val heard = heard()
            FitsFile.fits.settle(songId, heard, duration())
        }
        Diary.flush()
    }

    /** Tests: everything as at a start. */
    internal fun reset() {
        begin(null, false); playing = false; replan = null; repeat = Player.REPEAT_MODE_OFF
        volFrom = null; main.removeCallbacks(volSettle)
        fx.clear(); main.removeCallbacks(fxSettle); viaWhat = null
    }
}

/**
 * The part of the diary that is learned from (docs/signals.md, app.js SIG.log): every touch, every song's end and every
 * speed or reverb set, the last [Signals.LOG_DAYS] days and at most [Signals.LOG_KEPT] rows, newest last, in memory. Read
 * from the diary once when the player starts, on [Quiet], so the first touch never waits for it. It learns which
 * touches mean something for this listener ([trust]) and how often a song Still chose was let run (What Still noticed).
 */
object SignalLog {
    /** The rows as they are now (replaced, never changed in place). */
    @Volatile private var rows: List<Signals.Row> = emptyList()
    @Volatile private var loaded = false
    /** What each kind of touch has proved for this listener (Signals.trustOf), worked out a moment after the last row. */
    @Volatile var trust: Map<String, Double> = emptyMap(); private set
    private var owner: StillMusicApp? = null
    private val learn = Runnable { trust = Signals.trustOf(rows) }

    private fun loadHere() {
        val app = StillMusicApp.instance
        if (owner !== app) { owner = app; rows = emptyList(); trust = emptyMap(); loaded = false }
        if (loaded) return
        loaded = true
        // The log of an earlier build of this branch: the diary holds it now.
        runCatching { File(app.filesDir, "signals.json").delete() }
        Diary.tidy()
        if (!Recommendations.enabled) return
        val now = Profile.clock()
        val old = Diary.since(now - Signals.LOG_DAYS * 86_400_000L, Signals.LEARNED, Signals.LOG_KEPT).mapNotNull(::rowOf)
        // What happened while the diary opened is in both.
        val first = rows.firstOrNull()?.at ?: Long.MAX_VALUE
        rows = (old.filter { it.at < first } + rows).takeLast(Signals.LOG_KEPT)
        trust = Signals.trustOf(rows)
    }

    /** Read from the diary on its thread (the service starts it). */
    fun warm() { Quiet.handler.post { loadHere() } }

    /** One more row, into the diary too with [x], its details (only while learning is on). */
    fun add(row: Signals.Row, x: Any? = null) {
        if (!Recommendations.enabled) return
        Diary.note(row.kind, row.id, x)
        Quiet.handler.post {
            loadHere()
            if (!Recommendations.enabled) return@post
            rows = Signals.logged(rows, row, Profile.clock())
            Quiet.handler.removeCallbacks(learn)
            Quiet.handler.postDelayed(learn, 2_000)
        }
    }

    /** The rows now, oldest first (What Still noticed reads them; empty with learning off). */
    fun rows(): List<Signals.Row> = if (Recommendations.enabled && loaded && owner === StillMusicApp.instance) rows else emptyList()

    /** Learning was turned off: the log and the diary go with it. */
    fun forget() {
        Quiet.handler.removeCallbacks(learn)
        rows = emptyList(); trust = emptyMap()
        Quiet.handler.post { rows = emptyList(); trust = emptyMap() }
        Diary.forget()
    }

    /** Everything written and learned now, waited for (tests). */
    internal fun flush() {
        Quiet.handler.removeCallbacks(learn)
        Quiet.wait { loadHere(); learn.run() }
        Diary.flushNow()
    }

    /** Written soon, without waiting (the service goes away, the app goes to the background). */
    fun soon() = Diary.flush()

    /** Tests: read again from the diary on next use. */
    internal fun reload() { Quiet.wait { loaded = false; owner = null } }

    /** A diary row as the log reads it: an end's how, w, by and s; a speed or reverb's new value. */
    internal fun rowOf(d: Diary.Row): Signals.Row? {
        val id = d.id ?: return null
        val x = d.x
        return when {
            d.kind == "end" && x != null -> runCatching { JSONObject(x) }.getOrNull()?.let { o ->
                Signals.Row(d.at, d.kind, id, o.optString("how").ifEmpty { null }, o.takeIf { it.has("w") }?.optDouble("w"),
                    o.optString("by").ifEmpty { null }, o.takeIf { it.has("s") }?.optInt("s"))
            }
            (d.kind == "speed" || d.kind == "reverb") && x != null -> Signals.Row(d.at, d.kind, id, to = runCatching { JSONArray(x).optDouble(1) }.getOrNull())
            else -> Signals.Row(d.at, d.kind, id)
        }
    }
}
