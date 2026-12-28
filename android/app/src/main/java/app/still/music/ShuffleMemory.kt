package app.still.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.Goosebumps
import app.still.music.listen.Mood
import app.still.music.listen.Signals
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What this phone remembers for shuffle and goosebumps (docs/shuffle-memory.md, app.js MEM): when songs last
 * played on any device, when each list's round began, and the moments that gave goosebumps. Kept in
 * files/shuffle-memory.json, so it works without a home and against a home from before the memory; joined
 * with home's at every sync ([merge]), with only what home has not had yet going there ([outgoing], [sent]).
 *
 * Settings, Playback: Shuffle remembers (on) and Goosebumps button (on), kept under the desktop's own names.
 */
object ShuffleMemory {
    private val file get() = File(StillMusicApp.instance.filesDir, "shuffle-memory.json")
    internal var clock: () -> Long = System::currentTimeMillis
    internal var random: () -> Double = Math::random

    /** Settings, Playback, Shuffle remembers. Off: plain shuffle, one artist's songs still spread apart. */
    var remembers by mutableStateOf(true); private set
    /** Settings, Playback, Goosebumps button: the star beside the gem. */
    var button by mutableStateOf(true); private set

    // Kept by the packs engine (Packed): a pack may change them, your own choice wins.
    init { Packed.follow("ShuffleMemory") { remembers = Packed.bool("shuffle.memory", true); button = Packed.bool("player.goosebumps", true) } }
    /** Moves whenever a moment is kept or taken back here or elsewhere: the star follows it. */
    var version by mutableIntStateOf(0); private set
    /** The same said to the media session, which draws nothing itself (SessionCard). */
    @Volatile internal var onChange: (() -> Unit)? = null
    private fun changed() { version++; onChange?.invoke() }

    fun useRemembers(on: Boolean) { remembers = on; Packed.set("shuffle.memory", on) }
    fun useButton(on: Boolean) { button = on; Packed.set("player.goosebumps", on); onChange?.invoke() }

    /* ------------------------------------------------------------ the memory */

    private val lock = Any()
    private var mem = ShuffleMem()
    /** What home has not had yet. */
    private var out = ShuffleMem()
    private var loaded = false

    private fun <T> held(block: () -> T): T = synchronized(lock) {
        if (!loaded) {
            loaded = true
            runCatching { JSONObject(file.readText()) }.getOrNull()?.let { j ->
                mem = read(j.optJSONObject("mem"))
                out = read(j.optJSONObject("out"))
            }
        }
        block()
    }

    private val saver by lazy { android.os.Handler(android.os.HandlerThread("shuffle-memory").apply { priority = Thread.MIN_PRIORITY; start() }.looper) }
    private val saveLater = Runnable {
        // Read under the lock on the saver's thread: the played times can be thousands of songs.
        val text = held { JSONObject().put("mem", write(mem)).put("out", write(out)).toString() }
        runCatching { File(file.path + ".tmp").apply { writeText(text); renameTo(file) } }
    }

    /** Written a moment after the last change ([now]: at once, a moment someone just kept must outlast a closed app). */
    private fun save(now: Boolean = false) {
        saver.removeCallbacks(saveLater)
        if (now) saver.post(saveLater) else saver.postDelayed(saveLater, 1500)
    }

    /** When each song last played: shared times, and this phone's own plays from before the memory (Stats). */
    fun playedTimes(): Map<String, Long> {
        val m = held { HashMap(mem.played) }
        for ((id, t) in Stats.lastPlayed()) if (t > (m[id] ?: 0L)) m[id] = t
        return m
    }

    fun hitsOn(): List<Hit> = held { mem.hits.filterValues { it.on }.keys.map(Shuffle::hitOf) }

    /** Ways worked out for moments from before they were kept, by moment and time. */
    private val heardTo = HashMap<String, List<String>>()
    /**
     * What your goosebumps moments teach the picks (app.js moments): each with the songs that led to it. A moment without
     * them takes what was heard here just before it, else only its first song. Off the main thread.
     */
    fun moments(): List<Goosebumps.Moment> {
        val hits = held { mem.hits.filterValues { it.on }.toList() }.sortedByDescending { it.second.at }.take(200)
        var ends: List<Signals.Ended>? = null
        return hits.mapNotNull { (key, h) ->
            val (from, to) = Shuffle.hitOf(key)
            val path = h.path ?: synchronized(heardTo) { heardTo.getOrPut("$key@${h.at}") {
                val all = ends ?: Profile.core.ends().also { ends = it }
                val before = Mood.session(all.filter { it.at < h.at && it.id != to }.map { Mood.Event(it.id, it.how, it.at) }, h.at)
                if (from != null && before.lastOrNull()?.id == from) Goosebumps.pathOf(before, to) else listOfNotNull(from?.let { "h:$it" })
            } }
            if (path.isEmpty()) null else Goosebumps.Moment(Goosebumps.eventsOf(path), to)
        }
    }

    /** The way to the moment [key] as the session stands, ending with its first song (app.js setHit). */
    private fun wayTo(key: String): List<String>? {
        val (from, to) = Shuffle.hitOf(key)
        val way = Goosebumps.pathOf(MoodSession.now(), to)
        val full = if (from != null && way.lastOrNull()?.substring(2) != from) way + "h:$from" else way
        return Goosebumps.goodPath(full)
    }

    /** The moment [key]'s word: kept or not. */
    fun isOn(key: String) = held { mem.hits[key]?.on == true }

    internal fun roundOf(key: String): Long = held { mem.rounds[key] ?: 0L }

    /* ------------------------------------------------------------ lists */

    /**
     * The list each "Playing from" name came from, by the desktop's keys (`playlist:<id>`, `album:<album>|<artist>`,
     * `artist:<name>`, `liked`, `all`), noted at the tap that plays it, so the phone and the computers share rounds.
     */
    private val marks = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 24
    }

    fun mark(from: String, key: String?) {
        synchronized(marks) { if (key.isNullOrBlank()) marks.remove(from) else marks[from] = key }
    }

    fun keyFor(from: String): String? = synchronized(marks) { marks[from] }

    /**
     * The order [ids] play in on shuffle, for the list [key] (null: a list without a round of its own). [first], a song
     * chosen to start, plays first. Off ([remembers]), a plain shuffle. A round that began now is kept and told home.
     */
    fun order(ids: List<String>, key: String?, first: String? = null, artistOf: (String) -> String?): List<String> {
        val spread = { a: MutableList<String> -> app.still.music.listen.SoundSpace.spreadArtists(a, artistOf) }
        if (!remembers) {
            val rest = ids.toMutableList()
            if (first != null) rest.indexOf(first).takeIf { it >= 0 }?.let(rest::removeAt)
            val mixed = spread(rest.shuffled().toMutableList())
            return if (first == null) mixed else listOf(first) + mixed
        }
        val was = key?.let(::roundOf) ?: 0L
        val r = Shuffle.smartShuffle(ids, playedTimes(), was, hitsOn(), first, clock(), random, spread)
        if (key != null && r.roundAt > was && key.length <= 300) {
            held { mem.rounds[key] = r.roundAt; out.rounds[key] = r.roundAt }
            save()
        }
        return r.order
    }

    /* ------------------------------------------------------------ the song that plays */

    /** The song before the one playing and the one playing, as they arrived here (app.js HIT). */
    @Volatile private var before: String? = null
    @Volatile private var last: String? = null
    /** The song arrived that has not counted as played yet (3 s heard). */
    @Volatile var unheard: String? = null; private set

    /** A song starts playing here (PlaybackService). */
    fun arrived(id: String?) {
        unheard = id
        if (id == null || id == last) return
        before = last; last = id
        changed()
    }

    /** Checked both during playback and when a skip falls between two timer ticks. */
    fun heard(id: String, seconds: Double) {
        if (unheard == id && seconds >= 3.0) markPlayed(id, StillMusicApp.instance.library.now)
    }

    /** A song heard for a few seconds counts as played (a skip too: it had its turn this round). */
    fun markPlayed(id: String, snap: Snapshot) {
        if (unheard == id) unheard = null
        val t = snap.byId[id] ?: return
        if (!Shuffle.goodId(id) || t.preview) return
        val now = clock()
        held {
            if (now > (mem.played[id] ?: 0L)) {
                mem.played[id] = now
                out.played[id] = now
            }
        }
        save()
    }

    /** What the star keeps: the song playing ([t]) and the one that played before it ([from], when it is in the library). */
    data class Moment(val t: Track, val from: Track?) { val key get() = Shuffle.hitKey(from?.id, t.id) }

    /** [there]: another device plays, and [beforeThere] is the song before in its queue. */
    fun moment(currentId: String?, snap: Snapshot, there: Boolean = false, beforeThere: String? = null): Moment? {
        // A song found and kept while it plays still plays under its preview id: the moment is the kept song's.
        val t = (snap.byId[currentId ?: return null] ?: snap.keptPreview(currentId))?.takeIf { !it.preview && Shuffle.goodId(it.id) } ?: return null
        val from = (if (there) beforeThere else if (last == t.id || last == currentId) before else last)?.takeIf { it != t.id && Shuffle.goodId(it) }?.let(snap.byId::get)
        return Moment(t, from)
    }

    fun setHit(key: String, on: Boolean): HitWord {
        val way = if (on) wayTo(key) else null
        val word = held {
            val next = HitWord(on, maxOf(clock(), (mem.hits[key]?.at ?: 0L) + 1), way)
            mem.hits[key] = next
            out.hits[key] = next
            next
        }
        changed()
        save(now = true)
        Sync.soon()
        return word
    }

    // Each tap can undo only the save it made, even after another pair has been kept.
    private val undoSaves = mutableMapOf<String, () -> Unit>()
    internal fun forgetSaves() = undoSaves.clear()

    /**
     * The star: keeps the moment, or takes it back when it was kept. Kept, it counts as a save for what you like
     * (Profile) and says so in a toast with Undo.
     */
    fun toggle(m: Moment) {
        val key = m.key
        val word = setHit(key, !isOn(key))
        if (!word.on) {
            undoSaves.remove(m.key)?.invoke()
            val toast = Toasts.shown
            if (toast?.mark == ToastMark.Goosebumps && toast.song?.id == m.t.id) Toasts.dismiss()
            return
        }
        Profile.saved(m.t.id)?.let { undoSaves[m.key] = it }
        val text = if (m.from != null) StillMusicApp.text(R.string.hit_saved, m.t.title, m.from.title) else StillMusicApp.text(R.string.hit_saved_one, m.t.title)
        val verb = if (m.from != null) StillMusicApp.text(R.string.hit_after, m.from.title) else StillMusicApp.text(R.string.hit_verb)
        Toasts.song(m.t, verb, ToastMark.Goosebumps, text, StillMusicApp.text(R.string.undo)) {
            // An edit on another device can arrive while the toast is visible.
            if (held { mem.hits[key] != word }) return@song
            setHit(key, false)
            undoSaves.remove(key)?.invoke()
        }
    }

    /**
     * Autoplay, a radio or Freeplay: the song a moment puts after [id], when it is in the library, kept, not
     * archived, not among [skip] and has not played in the last twelve hours; else null.
     */
    fun after(id: String, snap: Snapshot, skip: Set<String>): String? {
        val hits = hitsOn()
        if (hits.none { it.from == id }) return null
        val have = { x: String -> snap.byId[x]?.let { !it.preview && !snap.isArchived(x) } == true }
        return Shuffle.hitAfter(id, hits, playedTimes(), clock(), have, skip, random)
    }

    /* ------------------------------------------------------------ home */

    /** What home has not had yet, as copies (null when there is nothing), for POST /api/changes. */
    fun outgoing(): ShuffleMem? = held {
        if (out.isEmpty()) null else ShuffleMem(HashMap(out.played), HashMap(out.rounds), HashMap(out.hits))
    }

    fun toJson(m: ShuffleMem): Triple<JSONObject, JSONObject, JSONObject> = write(m).let { Triple(it.getJSONObject("played"), it.getJSONObject("rounds"), it.getJSONObject("hits")) }

    /** Home took what was sent: settled, unless it changed again meanwhile. */
    fun sent(m: ShuffleMem) {
        held {
            for ((id, t) in m.played) if (out.played[id] == t) out.played.remove(id)
            for ((k, t) in m.rounds) if (out.rounds[k] == t) out.rounds.remove(k)
            for ((k, h) in m.hits) if (out.hits[k]?.at == h.at) out.hits.remove(k)
        }
        save()
    }

    /** Home's memory (GET /api/library: played, rounds, hits; none from an older home) joined with this phone's. */
    fun merge(lib: JSONObject): Boolean {
        if (!lib.has("played") && !lib.has("rounds") && !lib.has("hits")) return false
        val theirs = read(lib)
        val hitsBefore = held { HashMap(mem.hits) }
        val changed = held { Shuffle.merge(mem, theirs) }
        if (!changed) return false
        if (held { mem.hits != hitsBefore }) {
            undoSaves.keys.removeAll { key -> held { mem.hits[key] != hitsBefore[key] } }
            changed()
        }
        save()
        return true
    }

    private fun read(j: JSONObject?): ShuffleMem {
        val m = ShuffleMem()
        if (j == null) return m
        fun times(o: JSONObject?, into: MutableMap<String, Long>) {
            o ?: return
            for (k in o.keys()) { val t = o.optLong(k); if (t > 0) into[k] = t }
        }
        times(j.optJSONObject("played"), m.played)
        times(j.optJSONObject("rounds"), m.rounds)
        j.optJSONObject("hits")?.let { o ->
            for (k in o.keys()) o.optJSONObject(k)?.let { h -> m.hits[k] = HitWord(h.optBoolean("on"), h.optLong("at"),
                Goosebumps.goodPath(h.optJSONArray("path")?.let { a -> (0 until a.length()).map(a::optString) })) }
        }
        return m
    }

    private fun write(m: ShuffleMem): JSONObject {
        val hits = JSONObject()
        for ((k, h) in m.hits) hits.put(k, JSONObject().put("on", h.on).put("at", h.at).apply { h.path?.let { put("path", JSONArray(it)) } })
        return JSONObject().put("played", JSONObject(m.played as Map<*, *>)).put("rounds", JSONObject(m.rounds as Map<*, *>)).put("hits", hits)
    }

    /** Tests: a phone that never remembered anything. */
    internal fun reset() {
        saver.removeCallbacks(saveLater)
        synchronized(lock) { mem = ShuffleMem(); out = ShuffleMem(); loaded = true }
        synchronized(marks) { marks.clear() }
        before = null; last = null; unheard = null; undoSaves.clear()
        clock = System::currentTimeMillis; random = Math::random
        useRemembers(true); useButton(true)
        changed()
        runCatching { file.delete() }
    }
}
