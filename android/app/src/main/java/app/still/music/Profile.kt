package app.still.music

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.ListenMeter
import app.still.music.listen.ListeningProfile
import app.still.music.listen.Signals
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * What this phone learns from listening (app/listening-profile.js, app.js noteListen, noteSave, noteQueue),
 * on top of likes, plays and skips. Only while "Learn what I like" is on (Recommendations.enabled); turning
 * that off clears it, while likes and play counts stay. Kept in files/listening-profile.json, bounded and
 * decaying ([ListeningProfile]); written on a background thread, a second after the last change.
 *
 * Every signal is taken when the person acts (a tap, a drag, a save), before anything reaches the
 * network: Playback, Library and Web call in here first. The song that plays is measured by the time
 * actually heard ([ListenMeter]), which PlaybackService feeds from the player.
 */
object Profile {
    internal var clock: () -> Long = System::currentTimeMillis
    internal var elapsedRealtime: () -> Long = SystemClock::elapsedRealtime
    internal val file get() = File(StillMusicApp.instance.filesDir, "listening-profile.json")

    private val writer by lazy { Handler(HandlerThread("profile").apply { priority = Thread.MIN_PRIORITY; start() }.looper) }
    @Volatile private var pending: List<ListeningProfile.Event>? = null
    private val write = Runnable {
        val list = pending ?: return@Runnable
        runCatching { File(file.path + ".tmp").apply { writeText(ListeningProfile.encode(list)); renameTo(file) } }
    }

    private val store = object : ListeningProfile.Store {
        override fun load(): List<ListeningProfile.Event> = if (file.exists()) ListeningProfile.decode(file.readText()) else emptyList()
        override fun save(events: List<ListeningProfile.Event>?) {
            if (events != null) SharedProfile.changed()
            pending = events
            writer.removeCallbacks(write)
            // Only saves are debounced. A clear must run after any in-flight save, even if learning resumes.
            if (events == null) writer.post { file.delete() } else writer.postDelayed(write, 1000)
        }
    }

    @Volatile private var made: ListeningProfile? = null
    /** Read from its file once, on first use (Recommendations warms it off the main thread). */
    val core: ListeningProfile
        get() = made ?: synchronized(this) { made ?: ListeningProfile(store, { Recommendations.enabled }, { clock() }).also { made = it } }

    /** Tests: written at once, and read again from the file on next use. */
    internal fun flush() {
        writer.removeCallbacks(write)
        // Use the same queue so a save or deletion already underway finishes before the test reads the file.
        val flush = FutureTask(write, Unit)
        check(writer.post(flush))
        flush.get(5, TimeUnit.SECONDS)
    }
    internal fun reload() { synchronized(this) { made = null } }

    /** "Learn what I like" went off: the profile goes, on the phone and in memory. */
    fun clear() {
        core.clear()
        meter.forget()
        intent = null
        synchronized(lately) { lately.clear() }
        ShuffleMemory.forgetSaves()
        SignalLog.forget()
        // What fits which song goes with it (it waits stored only behind its own switch, not behind learning).
        FitsFile.fits.forget()
        Speed.fitsChanged()
    }

    /* ------------------------------------------------------------ the song that plays */

    internal val meter = ListenMeter { elapsedRealtime() }

    /** What a tap asked to play, until it arrives: (song, when, start it over). */
    private class Intent(val id: String, val at: Long, val restart: Boolean)
    @Volatile private var intent: Intent? = null

    /** A song picked on purpose (a row, a tile, the queue, back): the listen that follows is a deliberate one. */
    fun chose(id: String?) { if (id != null) intent = Intent(id, elapsedRealtime(), false) }

    /** Back to the start of the song that plays: once it was heard enough, a deliberate replay (app.js prev). */
    fun replay(id: String?) { if (id != null) intent = Intent(id, elapsedRealtime(), true) }

    private fun chosen(id: String, restart: Boolean = false): Boolean {
        val i = intent ?: return false
        if (i.id != id || i.restart != restart || elapsedRealtime() - i.at > 60_000) return false
        intent = null
        return true
    }

    /**
     * A new song plays here (PlaybackService). The one before is counted (Stats) and learned from (the
     * profile); true when it was a skip, so a radio can steer away. [queued]: put in by hand, so not
     * from the list it plays from; [from]: "Playing from"; [positionMs]: where the new one starts; [still]: Still chose it.
     */
    fun arrived(id: String?, positionMs: Long, queued: Boolean, from: String, durationOf: (String) -> Double, still: Boolean = false): Boolean {
        // Another song chosen while this one played: it gave way to it, not a plain no (signals.js other).
        val i = intent
        if (id != null && i != null && i.id == id && !i.restart && elapsedRealtime() - i.at <= 60_000) Touches.gaveWay(id)
        val skip = finish(durationOf, next = id)
        Touches.begin(id, still)
        if (id != null) {
            Diary.note("start", id, mapOf("by" to (if (chosenNow(id) || MoodSession.wasPicked(id)) "me" else if (still) "still" else "list"),
                "from" to (if (queued) "queue" else if (from.isNotEmpty()) "list" else null), "page" to Touches.page, "sh" to if (Playback.shuffle) 1 else 0))
            val snap = StillMusicApp.instance.library.now
            // Played from a playlist, not queued by hand: playlist use teaches what its saves are worth.
            val list = if (queued || from.isEmpty()) null
                else snap.playlists.firstOrNull { pl -> pl.name == from && pl.items.any { it.trackId == id } }?.id
            meter.begin(id, positionMs, chosen(id), list, id in snap.liked)
            // Saved earlier in this session: an early exit now is still a save (both counters).
            if (savedLately(id)) meter.saved(id)
        }
        return skip
    }

    /** Songs saved in the last half hour, for both skip counters; whether or not learning is on, in memory only. */
    private val lately = LinkedHashMap<String, Long>()
    private fun savedLately(id: String): Boolean = synchronized(lately) {
        val now = clock()
        lately.entries.removeAll { now - it.value >= ListeningProfile.SESSION || it.value > now }
        id in lately
    }

    /** The place of the song that plays, read now and then (a pause, a jump, every few seconds). */
    fun at(id: String?, positionMs: Long, durationMs: Long = 0) = meter.at(id, positionMs, durationMs)

    /**
     * A seek within the song. Back to its start right after a Back press: once heard enough, that listen
     * ends and a deliberate replay begins; true when it did. Otherwise only the jump is left out.
     */
    fun seeked(id: String?, fromMs: Long, toMs: Long, durationOf: (String) -> Double): Boolean {
        if (id == null || id != meter.id) return false
        if (toMs < 1000 && chosen(id, restart = true)) {
            meter.at(id, fromMs)
            val d = durationOf(id).takeIf { it > 0 } ?: 120.0
            if (meter.heardNow(id, fromMs) >= min(30.0, d / 2)) {
                val liked = id in StillMusicApp.instance.library.now.liked
                val still = Touches.stillFor(id)
                finish(durationOf, next = id)
                Touches.begin(id, still)
                meter.begin(id, toMs, true, null, liked)
                return true
            }
        }
        meter.seek(id, fromMs, toMs)
        return false
    }

    fun paused(id: String?, paused: Boolean) = meter.paused(id, paused)

    fun failed(id: String?) = meter.failed(id)

    /** Music another device plays: nothing here to count. */
    fun forget() = meter.forget()

    /** Whether a tap asked for [id] in the last minute (for the diary's start row, without taking the tap). */
    private fun chosenNow(id: String) = intent?.let { it.id == id && !it.restart && elapsedRealtime() - it.at <= 60_000 } == true

    /** [next]: the song that plays now (the same one again: what a hand set on it stays set, Fits). */
    private fun finish(durationOf: (String) -> Double, next: String? = null): Boolean {
        val liked = meter.id in StillMusicApp.instance.library.now.liked
        val h = meter.finish(liked) ?: return false
        ShuffleMemory.heard(h.id, h.seconds)
        val d = durationOf(h.id).takeIf { it > 0 } ?: (h.durationMs / 1000.0)
        // Did it fit the mood as it was (before this leave counts)? Then a known song's skip may mean "something new".
        val fits = MoodSession.fits(h.id)
        // What was done while it played gives its end a strength (docs/signals.md), and the log hears how it ended.
        val done = Touches.doneFor(h.id)
        val picked = MoodSession.wasPicked(h.id)
        val end = MoodSession.leave(h, d, done)
        val still = Touches.finish(h.id)
        val mine = StillMusicApp.instance.library.now.byId[h.id] != null
        // How it sounded to the end: the volume, the speed and the reverb, and where the last two came from.
        val fx = Speed.from(h.id)
        if (mine && h.seconds > .5) FitsFile.fits.ended(h.id, h.seconds, d, ran = d > 0 && h.seconds >= d * .66 && !h.failed, from = fx, again = next == h.id)
        val by = if (picked) "me" else if (still) "still" else "list"
        val at = Math.round(h.seconds + h.startMs / 1000.0).toInt()
        val more = linkedMapOf<String, Any?>("by" to by, "s" to at, "d" to Math.round(d), "v" to Touches.volumeNow(),
            "sp" to fx.speed, "sf" to fx.speedFrom, "rv" to fx.reverb, "rf" to fx.reverbFrom)
        if (end != null && mine)
            SignalLog.add(Signals.Row(clock(), "end", h.id, end.how.wire, end.w, by, at), linkedMapOf<String, Any?>("how" to end.how.wire, "w" to end.w) + more)
        else if (end == null && mine && h.seconds > .5) Diary.note("left", h.id, more)
        // A short listen left after a long pause says nothing, including for radio steering.
        if (h.rested && h.seconds < Stats.playThreshold(d)) return false
        val result = Stats.count(h, d, liked, fits, back = done.back)
        core.listen(h.id, h.seconds, d, h.chosen, h.list, h.failed, h.saved, h.sought, known = result == Stats.Result.Known,
            touch = Signals.touched(Signals.quiet(done.touches), done.trust))
        Recommendations.refresh()
        return result == Stats.Result.Skip
    }

    /* ------------------------------------------------------------ what the person does */

    /**
     * Kept or put on a playlist ([list]: its id), at the tap. A save while the song plays makes its skip
     * neutral for both counters; one within its first 30 s heard is a quick save.
     */
    fun saved(id: String, list: String? = null, positionMs: () -> Long = { Playback.positionMs() }): (() -> Unit)? {
        val playing = meter.id == id
        if (playing) meter.saved(id)
        synchronized(lately) { lately.remove(id); lately[id] = clock(); if (lately.size > 200) lately.remove(lately.keys.first()) }
        if (!Recommendations.enabled) return null
        val heard = if (playing) meter.heardNow(id, positionMs()) else 0.0
        val undo = core.save(id, list, quick = playing && heard > .5 && heard <= 30) ?: return null
        // Into a playlist, or goosebumps (a save without a list): a touch of the song that plays (app.js noteSave).
        val kind = if (list != null) "save" else "hit"
        Touches.touch(kind, id)
        Recommendations.refresh()
        return { undo(); Touches.untouch(kind, id); Recommendations.refresh() }
    }

    /** Play next, Add to queue, or moved up the queue. */
    fun queued(id: String) {
        if (!Recommendations.enabled) return
        core.queue(id)
        Recommendations.refresh()
    }

    fun lookedAt(artist: String) {
        if (Recommendations.enabled && core.look(artist)) Recommendations.refresh()
    }

    /** Counts "Less like this" and its undos, so Home hides or shows the song in the same frame. */
    var changes by mutableIntStateOf(0); private set

    /** "Less like this": with an Undo for the toast. Null when learning is off. */
    fun less(id: String, artist: String?): (() -> Unit)? {
        val undo = core.less(id, artist) ?: return null
        changes++
        Touches.touch("less", id)
        Recommendations.refresh()
        return { undo(); changes++; Touches.untouch("less", id); Recommendations.refresh() }
    }

    /** Found songs as Home shows them (app.js recommendations): none rested or set aside, artists set aside last. */
    fun shown(found: List<WebSong>): List<WebSong> {
        if (!Recommendations.enabled) return found
        return found.filter { x -> (x.prefix + ":" + x.id).let { !blocked(it) && !restPreview(it) } }.sortedBy { downranked(it.artist) }
    }

    /** A found song was kept: what was learned of it under its preview id goes with it. */
    fun kept(from: String, to: String) { if (from != to) { core.rename(from, to); FitsFile.fits.rename(from, to) } }

    fun blocked(id: String) = core.blocked(id)
    fun restPreview(id: String) = core.restPreview(id)
    fun downranked(artist: String?): Boolean {
        if (!Recommendations.enabled || artist == null) return false
        if (core.downranked(artist)) return true
        val lessAt = SharedProfile.peers.artists[artist.trim().lowercase()]?.lessAt ?: return false
        return lessAt > 0 && clock() - lessAt < 30 * ListeningProfile.DAY
    }
}
