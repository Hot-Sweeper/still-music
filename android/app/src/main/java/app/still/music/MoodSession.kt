package app.still.music

import app.still.music.listen.ListenMeter
import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.Mood.How
import app.still.music.listen.MoodNumbers
import app.still.music.listen.Signals
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What happened since you started listening on this phone, newest last: the events the mood is read from
 * (docs/mood.md, [Mood]). A song counts as picked when you tapped it, queued it (here or from another device
 * into this phone's queue) or started a radio from it, also after it played; a song that plays on by itself and
 * is not left early is heard; a song left early is skipped, liked or known songs too, a skip in its first
 * seconds as well. Seeking, a song that failed, a pause of three minutes or more and what another device plays
 * are no skips. A session ends after 45 minutes without music.
 *
 * Worked out on the phone and kept in memory, and in files/mood.json for the length of a session (one small file,
 * written a few seconds after a song leaves), so a restart in the middle of one goes on with it. It never becomes
 * a profile, a label or a setting and is never sent home; another device that takes the music over gets the last
 * [MoodNumbers.SENT] events with the session (Still Connect, [wire]), and this phone takes theirs ([adopt]).
 */
object MoodSession {
    internal var clock: () -> Long = { Profile.clock() }
    private val file get() = File(StillMusicApp.instance.filesDir, "mood.json")
    private val lock = Any()
    private val events = ArrayList<Mood.Event>()
    private var loaded = false
    /** Songs to go before something risky may come again (a probe was skipped). */
    private var rest = 0
    /** The song playing now and whether it is a probe (set as it arrives, read as it leaves). */
    private var playing: Pair<String, Boolean>? = null
    /** How the song playing now leaves, when a press already said so (the skip path or the heard one): song, how. */
    private var decided: Pair<String, How?>? = null

    /**
     * How an earlier session at this hour began (Signals.openingOf), set when Freeplay starts with nothing known about
     * the moment: its first songs stand in for the mood until this session has three events of its own. In memory only.
     */
    @Volatile var opening: List<Mood.Event> = emptyList()

    /** The events Freeplay's picks read: the opening in front while this session has fewer than three of its own (app.js planEvents). */
    fun freeplayEvents(own: List<Mood.Event> = now()): List<Mood.Event> = if (own.size < 3 && opening.isNotEmpty()) opening + own else own

    /** Counts every change, so a pick worked out on an older session can tell. */
    @Volatile var version = 0L; private set

    /** The app the session belongs to: a new one (a test's) starts from its own file. */
    private var owner: StillMusicApp? = null

    private fun loadLocked() {
        val app = StillMusicApp.instance
        if (owner !== app) { owner = app; events.clear(); rest = 0; playing = null; decided = null; loaded = false; opening = emptyList() }
        if (loaded) return
        loaded = true
        runCatching {
            val o = if (file.isFile) JSONObject(file.readText()) else null
            val a = o?.optJSONArray("events")
            if (o != null && a != null) {
                for (i in 0 until a.length()) {
                    val e = a.optJSONArray(i) ?: continue
                    val how = How.of(e.optString(1)) ?: continue
                    val id = e.optString(0)
                    if (id.isNotBlank()) events += Mood.Event(id, how, e.optLong(2), Signals.strength(e.opt(3)), e.optBoolean(4))
                }
                rest = o.optInt("rest")
            }
        }
        pruneLocked()
    }

    private fun pruneLocked() {
        val keep = Mood.session(events, clock())
        if (keep.size == events.size && events.size <= MoodNumbers.KEPT) return
        val last = keep.takeLast(MoodNumbers.KEPT)
        events.clear(); events.addAll(last)
        if (events.isEmpty()) rest = 0
    }

    private fun <T> held(block: () -> T): T = synchronized(lock) { loadLocked(); block() }

    /** This session's events, oldest first. */
    fun now(): List<Mood.Event> = held { pruneLocked(); ArrayList(events) }

    /** The mood now, from the songs as this phone hears them (null while nothing says anything about it). */
    fun mood(extra: Mood.Event? = null): Mood? {
        val space = Listening.space
        return Mood.of(if (extra == null) now() else now() + extra) { space.byId[it] }
    }

    /** Whether a song fits the mood as it is (no mood yet: it does). Stats asks before a known song's skip counts towards exploring. */
    fun fits(id: String): Boolean {
        val t = Listening.space.byId[id]?.takeIf { it.v != null } ?: return true
        return (mood() ?: return true).tier(t) == 0
    }

    private fun changed() {
        version++
        saver.removeCallbacks(write)
        saver.postDelayed(write, 3_000)
    }

    /** A song chosen by hand: a tap, Play next, Add to queue, moved up, a radio's seed. Never while another device plays. */
    fun picked(id: String) {
        if (Connect.remote != null) return
        held {
            val now = clock()
            pruneLocked()
            // Back to a song you had skipped (Previous right after it, or chosen again): that skip was a slip.
            val left = Signals.takeBack(events, id)
            if (left.size != events.size) { events.clear(); events.addAll(left); changed() }
            val last = events.lastOrNull()
            // A tap that also queues it (or the same song twice in a burst) is one choice.
            if (last != null && last.id == id && last.how == How.Picked && now - last.at < 5_000) return@held
            events += Mood.Event(id, How.Picked, now)
            changed()
        }
    }

    fun wasPicked(id: String): Boolean = held { events.any { it.id == id && it.how == How.Picked } }
    fun pickedIds(): Set<String> = held { events.filter { it.how == How.Picked }.mapTo(HashSet()) { it.id } }

    /** A song started here; [probe]: something risky Still tried (rule 6). */
    fun began(id: String?, probe: Boolean) = held { playing = id?.let { it to probe } }
    val playingProbe: Boolean get() = held { playing?.second == true }

    /** A press decided how the song playing now leaves (the path it took): that is how it counts. */
    fun decide(id: String, how: How?) = held { decided = id to how }

    /** What was done while the song played, for [listenOf]: none, when nothing was (Touches keeps the real ones). */
    class Done(
        val touches: Map<String, Int>? = null, val back: Boolean = false, val other: Boolean = false, val aheadAt: Double = 0.0,
        val trust: Map<String, Double> = emptyMap(),
    ) { companion object { val NONE = Done() } }

    /**
     * A listen as the mood reads it (signals.js endWith, upnext.js endOf): what was heard, whether you chose it, how it
     * was left and what was done in it. A song that began part way (a restart, a handoff) counts what played before as heard.
     */
    internal fun listenOf(h: ListenMeter.Heard, durationS: Double, picked: Boolean, byNext: Boolean, done: Done, search: Int) = Signals.Listen(
        heard = h.seconds + h.startMs / 1000.0, duration = durationS, picked = picked, failed = h.failed, sought = h.sought,
        saved = h.saved, rested = h.rested, byNext = byNext, touches = done.touches, back = done.back, other = done.other,
        aheadAt = done.aheadAt, search = search,
    )

    /**
     * How a song that leaves counts for the mood, before any touch (app/upnext.js endOf): skipped when it was not let
     * run ([leftLimit]), picked or heard when it was, null when it says nothing (a song that failed, a change in its
     * first half second that was no press of Next, a seek or a pause of three minutes before the limit). Saved while it played: kept.
     */
    internal fun classify(h: ListenMeter.Heard, durationS: Double, picked: Boolean, byNext: Boolean): How? =
        Signals.endOf(listenOf(h, durationS, picked, byNext, Done.NONE, 0))

    /** Heard less than this, the song was left (upnext.js leftLimit): yours within 30 s (half of a short one), Still's before two thirds. */
    fun leftLimit(durationS: Double, picked: Boolean): Double = Signals.leftLimit(durationS, picked)

    /**
     * A press of Next now: is the song playing left (the skip path), let run (the heard path), or does it say nothing
     * (null)? With what was done in it ([done]): goosebumps make it heard, Less like this a skip (signals.js listenEnd).
     */
    fun pressNow(meter: ListenMeter, id: String?, positionMs: Long, durationS: Double, liked: Boolean, done: Done = Done.NONE): How? {
        val h = meter.peek(id, positionMs, liked) ?: return null
        return Signals.endWith(listenOf(h, durationS, wasPicked(h.id), byNext = true, done, searchRun()), done.trust)?.how
    }

    /** Skips in a row at the end of this session (Mood.searchRun). */
    fun searchRun(): Int = Mood.searchRun(now())

    /**
     * How strongly the song playing counts if you hear it through, with what you did in it so far (app.js heardWith):
     * the heard path's word for it. [picked]: you chose it.
     */
    fun heardWith(picked: Boolean, done: Done, search: Int): Signals.End =
        Signals.endWith(Signals.Listen(heard = 1e4, duration = 1.0, picked = picked, touches = done.touches, search = search), done.trust)
            ?: Signals.End(if (picked) How.Picked else How.Heard, 1.0)

    /**
     * A song left (Profile.finish): counted here as the press decided, else from what was heard, with how strongly
     * (signals.js endWith; [done]: what was done while it played). The end as it was counted, or null.
     */
    fun leave(h: ListenMeter.Heard, durationS: Double, done: Done = Done.NONE): Signals.End? = held {
        val said = decided?.takeIf { it.first == h.id }
        decided = null
        val probe = playing?.takeIf { it.first == h.id }?.second == true
        val picked = events.any { it.id == h.id && it.how == How.Picked }
        pruneLocked()
        val run = Mood.searchRun(events)
        val end = Signals.endWith(listenOf(h, durationS, picked, byNext = said != null, done, run), done.trust)
        val yes = if (picked) How.Picked else How.Heard
        // The press decided which path it took; how strongly comes from what was heard and done.
        val counted = if (said == null) end else said.second?.let { how ->
            val wanted = if (how == How.Skipped) How.Skipped else yes
            Signals.End(wanted, end?.takeIf { it.how == wanted }?.w ?: 1.0)
        }
        val how = counted?.how
        if (probe && how == How.Skipped) rest = MoodNumbers.PROBE_REST else if (rest > 0) rest--
        if (counted == null || how == null) { changed(); return@held null }
        // Skipped: it was not wanted after all. Picked and heard: it counts fully from now, where it played.
        if (how != How.Heard) events.removeAll { it.id == h.id && it.how == How.Picked }
        events += Mood.Event(h.id, how, clock(), counted.w, probe)
        changed()
        counted
    }

    /**
     * A song that did not play was turned down (docs/signals.md): jumped over in Up next ([Signals.PASSED]) or taken out
     * of it ([Signals.REMOVED]). A weak skip: never part of a run, and the long term counts never hear of it.
     */
    fun passed(id: String, w: Double) {
        if (Connect.remote != null) return
        held {
            pruneLocked()
            events += Mood.Event(id, How.Skipped, clock(), w)
            changed()
        }
    }

    /** Back to a song you had skipped (among the last five): that skip was a slip and is taken out (signals.js takeBack). */
    fun takeBack(id: String) = held {
        val left = Signals.takeBack(events, id)
        if (left.size != events.size) { events.clear(); events.addAll(left); changed() }
    }

    /**
     * Whether the heard path may try something risky next (rule 6, app/upnext.js probeMay), with the song playing now
     * counted as it would leave heard through ([withCurrent]): the last [MoodNumbers.PROBE_AFTER] not skipped, the
     * last one Still's (never right after songs you added) and no probe, and no probe skipped among the last
     * [MoodNumbers.PROBE_REST] (counted as songs since).
     */
    fun probeAllowed(withCurrent: List<Mood.Event>, currentProbe: Boolean): Boolean = held {
        val last = withCurrent.takeLast(MoodNumbers.PROBE_AFTER)
        if (currentProbe || rest > 1 || last.size < MoodNumbers.PROBE_AFTER || last.any { it.how == How.Skipped }) return@held false
        last.last().how == How.Heard
    }
    /** After a probe was skipped, the skip path is the safest pick: no chance at all. */
    val safest: Boolean get() = held { playing?.second == true }

    /* ---------------------------------------------------------- Still Connect */

    /**
     * The last events of this session for the device that takes over, oldest first: [{id, how, w?}] (the desktop's
     * form; w how strongly, left out for 1), null when there are none.
     */
    fun wire(): JSONArray? {
        val list = now().takeLast(MoodNumbers.SENT)
        if (list.isEmpty()) return null
        return JSONArray().apply { for (e in list) put(JSONObject().put("id", e.id).put("how", e.how.wire).apply { if (e.w != 1.0) put("w", e.w) }) }
    }

    /** Another device plays and says what its session was: that is the session now (missing or empty: ours stays). */
    fun adopt(a: JSONArray?) {
        if (a == null || a.length() == 0) return
        val now = clock()
        val list = ArrayList<Mood.Event>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() && it.length <= 200 } ?: continue
            val how = How.of(o.optString("how")) ?: continue
            // The session's form has no times: in their order, just now (a time, if one comes, is kept; never in the future).
            val at = o.optLong("at", 0L).takeIf { it in 1..now } ?: (now - (a.length() - i))
            // How strongly: a number from .25 to 1.8; anything else (an older device sends none) counts as usual.
            list += Mood.Event(id, how, at, Signals.strength(o.opt("w")))
        }
        if (list.isEmpty()) return
        list.sortBy { it.at }
        held {
            if (events.map { it.toString() to it.at } == list.map { it.toString() to it.at }) return@held
            events.clear(); events.addAll(list.takeLast(MoodNumbers.KEPT))
            rest = 0; decided = null
            changed()
        }
    }

    /* ---------------------------------------------------------- the file */

    private val saver by lazy { android.os.Handler(android.os.HandlerThread("mood").apply { priority = Thread.MIN_PRIORITY; start() }.looper) }
    private val write = Runnable { writeNow() }
    private fun writeNow() {
        val text = held {
            pruneLocked()
            if (events.isEmpty()) null
            else JSONObject().put("v", 1).put("rest", rest)
                .put("events", JSONArray().apply {
                    for (e in events) put(JSONArray().put(e.id).put(e.how.wire).put(e.at).apply { if (e.w != 1.0 || e.probe) { put(e.w); if (e.probe) put(true) } })
                }).toString()
        }
        runCatching {
            if (text == null) file.delete()
            else File(file.path + ".tmp").apply { writeText(text); renameTo(file) }
        }
    }

    /** Written now (the service goes away, tests). */
    fun flush() {
        saver.removeCallbacks(write)
        val done = java.util.concurrent.FutureTask(write, Unit)
        saver.post(done)
        runCatching { done.get(3, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** Tests: forgotten, in memory and on disk; read again from the file on next use with [reload]. */
    internal fun reset() {
        synchronized(lock) { owner = StillMusicApp.instance; events.clear(); rest = 0; playing = null; decided = null; loaded = true; opening = emptyList(); version++ }
        saver.removeCallbacks(write)
        runCatching { file.delete() }
    }
    internal fun reload() = synchronized(lock) { events.clear(); rest = 0; playing = null; decided = null; loaded = false }
}
