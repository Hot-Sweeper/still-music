package app.still.music.listen

import app.still.music.SongMatch
import app.still.kit.*
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/**
 * The phone's listening profile: app/listening-profile.js, rule for rule, so the phone and the desktop
 * learn the same way. Device only and bounded (90 days, 1500 events, a few hundred KB at most). It
 * exists only while "Learn what I like" is on; turning that off clears it. The home sees only the
 * song counts and derived preferences, never this timeline.
 *
 * The time constants and weights are the desktop's conservative starting points, not measurements
 * (docs/listening-*.md). Nothing here names or guesses how somebody feels: a sound tag is the name of
 * a sound mix, and a shift between them is only a shift in sound.
 */
class ListeningProfile(
    private val store: Store,
    private val enabled: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Where the events are kept. [save] with null forgets them for good. */
    interface Store {
        fun load(): List<Event>
        fun save(events: List<Event>?)
    }

    enum class Type(val key: String) {
        Listen("listen"), Skip("skip"), Save("save"), Queue("queue"), Less("less"), Artist("artist"), Like("like"), Unlike("unlike");
        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
    }

    /** One thing that happened (the desktop's event object). Only Less and artist visits store a folded artist name. */
    data class Event(
        val type: Type, val id: String, val at: Long,
        val chosen: Boolean = false, val full: Boolean = false, val list: String? = null,
        val quick: Boolean = false, val artist: String? = null,
        // Home's edit timestamp can be ahead of the clock for two taps in one millisecond.
        val likeVersion: Long? = null,
        val known: Boolean = false,
        /** What was done while it played (Signals.touched of the quiet touches): turned up, a part heard again, its artist opened. */
        val touch: Double = 0.0,
    )

    private val lock = Any()
    private var events: List<Event> = if (enabled()) runCatching { store.load() }.getOrDefault(emptyList()) else emptyList()

    init { if (events.isNotEmpty()) synchronized(lock) { persist() } }

    private fun trim() {
        val now = clock()
        val cutoff = now - 90 * DAY
        events = events.filter { it.at in cutoff..now && it.id.isNotEmpty() }.takeLast(MAX_EVENTS)
    }

    private fun persist() { trim(); store.save(events) }

    /** Everything as it is now (tests, the size check). */
    fun events(): List<Event> = synchronized(lock) { events }

    /* ------------------------------------------------------------ recording */

    /**
     * A song left after [heard] seconds actually played (seeks never count). Early exits become skips,
     * unless the song was saved meanwhile, a seek was made, or it was saved within the last half hour:
     * a save followed by a skip is a save. Failed playback and under half a second say nothing.
     */
    fun listen(id: String, heard: Double, duration: Double, chosen: Boolean, list: String? = null,
               failed: Boolean = false, saved: Boolean = false, sought: Boolean = false, known: Boolean = false, touch: Double = 0.0): (() -> Unit)? {
        val length = if (duration > 0) duration else 180.0
        if (failed || !(heard > .5)) return null
        return add(id) { at, past ->
            if (heard < min(30.0, length / 2)) {
                if (saved || sought || past.any { it.id == id && it.type == Type.Save && at - it.at < SESSION }) null
                else Event(Type.Skip, id, at, known = known)
            } else Event(Type.Listen, id, at, chosen = chosen, full = heard >= length * .8, list = list,
                touch = if (touch > 0) Math.floor(min(1.2, touch) * 100 + .5) / 100 else 0.0)
        }
    }

    /** A local change to the gem. A quick reversal is meaningful, so keep both taps. */
    fun like(id: String, on: Boolean, version: Long? = null) = add(id) { at, _ ->
        Event(if (on) Type.Like else Type.Unlike, id, at, likeVersion = version?.takeIf { it != at })
    }

    /** A newer edit elsewhere replaces this phone's contribution. Never replay a peer's taps here. */
    fun forgetSupersededLikes(replaced: (id: String, version: Long) -> Boolean) = synchronized(lock) {
        val last = events.filter { it.type == Type.Like || it.type == Type.Unlike }.associateBy { it.id }
        val gone = last.filterValues { it.type == Type.Like && replaced(it.id, it.likeVersion ?: it.at) }.keys
        if (gone.isEmpty()) return@synchronized false
        events = events.filterNot { it.id in gone && (it.type == Type.Like || it.type == Type.Unlike) }
        persist()
        true
    }

    /** Kept, or put on a playlist ([list]: its id). [quick]: within the first 30 s of hearing it. */
    fun save(id: String, list: String? = null, quick: Boolean = false): (() -> Unit)? = add(id) { at, past ->
        val last = past.lastOrNull { it.id == id }
        if (last?.type == Type.Save && at - last.at < MINUTE && last.list == list) null
        else Event(Type.Save, id, at, list = list, quick = quick)
    }

    /** Moved up the queue, or Play next / Add to queue. A burst of drag corrections counts once. */
    fun queue(id: String): (() -> Unit)? = add(id) { at, past ->
        val last = past.lastOrNull { it.id == id }
        if (last?.type == Type.Queue && at - last.at < MINUTE) null else Event(Type.Queue, id, at)
    }

    /** Opening an artist is a small positive signal. Going back and forth counts once. */
    fun look(artist: String): Boolean {
        val key = artist.trim().lowercase()
        if (key.isEmpty()) return false
        val id = "artist:$key"
        return add(id) { at, past ->
            val last = past.lastOrNull { it.id == id && it.type == Type.Artist }
            if (last != null && at - last.at < 10 * MINUTE) null
            else Event(Type.Artist, id, at, artist = key)
        } != null
    }

    /** "Less like this": this song and, more gently, its artist, for 30 days. */
    fun less(id: String, artist: String? = null): (() -> Unit)? = add(id) { at, _ ->
        Event(Type.Less, id, at, artist = artist?.trim()?.lowercase()?.ifEmpty { null })
    }

    private fun add(id: String, make: (Long, List<Event>) -> Event?): (() -> Unit)? {
        if (!enabled() || id.isEmpty()) return null
        val event = synchronized(lock) {
            val e = make(clock(), events) ?: return null
            events = events + e
            persist()
            e
        }
        // Undo takes back exactly this one; once learning is off (and the profile gone) it brings nothing back.
        return {
            synchronized(lock) {
                events = events.filter { it !== event }
                if (enabled()) persist()
            }
        }
    }

    /** A song found at a source was kept: its evidence moves to the kept song's id. */
    fun rename(from: String, to: String) {
        if (!enabled()) return
        synchronized(lock) {
            events = events.map { if (it.id == from) it.copy(id = to) else it }
            persist()
        }
    }

    fun clear() = synchronized(lock) { events = emptyList(); store.save(null) }

    /** How each listen ended, oldest first: how earlier sessions began (Signals.openingOf; listening-profile.js ends). */
    fun ends(): List<Signals.Ended> {
        if (!enabled()) return emptyList()
        val now = clock()
        return synchronized(lock) { events }.filter { (it.type == Type.Listen || it.type == Type.Skip) && it.at in (now - 90 * DAY)..now }
            .map { Signals.Ended(it.id, it.at, if (it.type == Type.Skip) Mood.How.Skipped else if (it.chosen) Mood.How.Picked else Mood.How.Heard) }
    }

    /* ------------------------------------------------------------ questions */

    fun blockedIds(): Set<String> {
        if (!enabled()) return emptySet()
        val now = clock()
        return synchronized(lock) { events }.filter { it.type == Type.Less && now - it.at < 30 * DAY }.map { it.id }.toSet()
    }

    fun blocked(id: String): Boolean = enabled() && synchronized(lock) { events }.any { it.id == id && it.type == Type.Less && clock() - it.at < 30 * DAY }

    /**
     * A preview has no library sound yet. Two recent skips rest it until the listener chooses it,
     * saves it, or a week passes.
     */
    fun restPreview(id: String): Boolean {
        if (!enabled()) return false
        val cutoff = clock() - 7 * DAY
        var skips = 0
        for (e in synchronized(lock) { events }.asReversed()) {
            if (e.at < cutoff || e.id != id) continue
            if (e.type == Type.Save || (e.type == Type.Listen && e.chosen)) return false
            if (e.type == Type.Skip && ++skips >= 2) return true
        }
        return false
    }

    data class ArtistSignal(val interest: Double = 0.0, val lessAt: Long = 0)

    /** Only this phone's contribution. Plays count through song votes, never as extra looks. */
    fun artists(): Map<String, ArtistSignal> {
        if (!enabled()) return emptyMap()
        val snapshot = synchronized(lock) { trim(); events }
        val now = clock()
        val out = mutableMapOf<String, ArtistSignal>()
        for (e in snapshot) {
            val name = e.artist ?: continue
            val prev = out[name] ?: ArtistSignal()
            val age = now - e.at
            if (e.type == Type.Artist) {
                out[name] = prev.copy(interest = min(3.0, prev.interest + .5 * decay(age.toDouble(), 14.0)))
            } else if (e.type == Type.Less && age < 30 * DAY) {
                out[name] = prev.copy(lessAt = max(prev.lessAt, e.at))
            }
        }
        // Round once after summing, as in app/listening-profile.js.
        return out.mapValues { (_, a) -> a.copy(interest = floor(a.interest * 1000 + .5) / 1000) }
            .filterValues { it.interest != 0.0 || it.lessAt > 0 }
    }

    fun downranked(artist: String?): Boolean {
        val key = artist?.trim()?.lowercase()?.ifEmpty { null } ?: return false
        return enabled() && synchronized(lock) { events }.any { it.type == Type.Less && it.artist == key && clock() - it.at < 30 * DAY }
    }

    /* ------------------------------------------------------------ the model */

    /** A song as the rerank sees it: [last] when it last played here (ms, 0 for never), [weight] its vote. */
    class Row(val id: String, val artist: String?, val fresh: Boolean, val weight: Double, val last: Long = 0, val title: String = "")

    private class History {
        var evidence = 0.0; var skips = 0.0; var heat = 0.0; var recent = 0.0
        var likedAt: Long? = null; var unlikedAt: Long? = null; var reliked = false
        var miss: Pair<String, Long>? = null
        var less: Long? = null; var last = 0L; var lastSkip = 0L; var returned = 0L
    }

    private class Prev(val tag: String, val at: Long, val id: String)

    interface Model {
        /** The song's vote ([base]: likes, plays and skips) with the profile's evidence, within ±4. */
        fun weight(id: String, base: Double): Double
        fun deferred(id: String): Boolean
        /** The rerank: [scores] are adjusted in place; returns up to 12 picks. */
        fun adjust(rows: List<Row>, scores: MutableMap<String, Double>, picks: List<String>): List<String>
    }

    // Two distinct listens must agree, either both before or bracketing the skip.
    private fun mismatches(events: List<Event>, sound: (String) -> String?): Map<Event, String> {
        val result = java.util.IdentityHashMap<Event, String>()
        var older: Event? = null
        var before: Event? = null
        val pending = ArrayList<Event>()
        fun check(e: Event, other: Event?) {
            val prev = before ?: return
            if (other == null || prev.id == other.id || e.at - prev.at >= SESSION || abs(other.at - e.at) >= SESSION) return
            val tag = sound(prev.id) ?: return
            val skipped = sound(e.id) ?: return
            if (tag.isNotEmpty() && skipped.isNotEmpty() && skipped != tag && sound(other.id) == tag) result[e] = tag
        }
        for (e in events) {
            if (e.type == Type.Skip && !e.known) {
                check(e, older)
                if (e !in result) pending.add(e)
            } else if (e.type == Type.Listen) {
                for (skip in pending) check(skip, e)
                pending.clear()
                older = before
                before = e
            }
        }
        return result
    }

    /** [sound]: a song's sound tag (its sound mix's name), or null when it has none. */
    fun model(sound: (String) -> String?): Model {
        val evs = synchronized(lock) { trim(); events }
        val now = clock()
        val history = HashMap<String, History>()
        val lists = HashMap<String?, Double>()
        val paths = HashMap<String, HashMap<String, Double>>()
        val recent = HashMap<String, Double>()
        val colours = HashMap<String, String?>()
        // A listener who samples many songs before choosing one gives less evidence with an early skip. Sparse histories are smoothed.
        val off = mismatches(evs, sound)
        val evidence = evs.filterNot { it in off }
        val listens = evidence.count { it.type == Type.Listen || it.type == Type.Skip }
        // As on desktop, a known skip is an encounter, but never a negative vote.
        val skipRate = (2.0 + evidence.count { it.type == Type.Skip && !it.known }) / (10.0 + listens)
        val trust = calibration(evidence)
        val listDays = HashMap<String, Long>()
        var previous: Prev? = null
        for (e in evs) {
            val age = (now - e.at).toDouble()
            val factor = decay(age, 21.0)
            val h = history.getOrPut(e.id) { History() }
            if (e.type == Type.Less && age < 30 * DAY) h.less = now - e.at
            if (e.type == Type.Queue) h.evidence += .25 * trust("queue") * decay(age, 3.0)
            if (e.type == Type.Like) {
                h.reliked = h.unlikedAt?.let { e.at - it < DAY } == true
                h.likedAt = e.at
                h.unlikedAt = null
                continue
            }
            if (e.type == Type.Unlike) {
                h.likedAt = null
                h.unlikedAt = e.at
                continue
            }
            if (e.type == Type.Save) {
                val use = min(1.0, (lists[e.list] ?: 0.0) / 4)
                h.evidence += (.65 + .35 * use + (if (e.quick) .12 else 0.0)) * trust(if (e.quick) "quick" else "save") * factor
            }
            val mismatch = off[e]
            if (mismatch != null) {
                h.miss = mismatch to e.at
                continue
            }
            if (e.type == Type.Skip && !e.known) { h.skips += decay(age, 7.0); h.lastSkip = e.at }
            if (e.type != Type.Listen) continue
            val day = Math.floorDiv(e.at, DAY)
            if (e.list != null && listDays[e.list] != day) {
                listDays[e.list] = day
                lists[e.list] = (lists[e.list] ?: 0.0) + factor
            }
            val replay = h.last > 0 && e.at - h.last < SESSION && e.chosen
            h.evidence += factor * ((if (e.full) .15 else 0.0) + (if (e.chosen) .45 else 0.0) + (if (replay) .5 else 0.0) + .4 * e.touch)
            h.heat += decay(age, .7)
            h.recent += decay(age, 3.0) * (if (e.chosen) 1.0 else .35)
            h.last = e.at
            h.miss = null
            if (e.chosen) h.returned = e.at
            if (!colours.containsKey(e.id)) colours[e.id] = sound(e.id)
            val tag = colours[e.id]
            if (tag == null) { previous = null; continue }
            recent[tag] = (recent[tag] ?: 0.0) + decay(age, 3.0) * (if (e.chosen) 1.0 else .35)
            val p = previous
            // Only deliberate choices teach what follows what, or the player would learn its own queue.
            if (p != null && e.chosen && e.at - p.at < SESSION && e.id != p.id) {
                val to = paths.getOrPut(p.tag) { HashMap() }
                to[tag] = (to[tag] ?: 0.0) + factor
            }
            previous = Prev(tag, e.at, e.id)
        }
        // Only the last surviving like adds to the lasting vote. Like a deliberate return, it
        // softens older skips. Its sound influences the next few days of picks.
        for ((id, h) in history) {
            val at = h.likedAt ?: continue
            val age = (now - at).toDouble()
            val boost = (if (h.reliked) 1.5 else .6) * decay(age, 3.0)
            h.evidence += (if (h.reliked) 1.2 else .6) * decay(age, 21.0)
            h.recent += boost
            h.returned = max(h.returned, at)
            if (h.lastSkip > 0 && h.lastSkip < at) h.skips *= .5
            val tag = sound(id)
            if (!tag.isNullOrEmpty()) recent[tag] = (recent[tag] ?: 0.0) + boost
        }
        val current = previous?.takeIf { now - it.at < SESSION }?.tag
        val next = current?.let { paths[it] }
        val total = recent.values.sum()
        val transitions = next?.values?.sum() ?: 0.0

        return object : Model {
            override fun weight(id: String, base: Double): Double {
                val h = history[id] ?: return base
                val extra = min(1.7, h.evidence) + .4 * tanh(h.recent)
                val skips = max(0.0, h.skips - 1) * .45 * (1 - skipRate)
                var b = base
                if (b < 0 && h.skips > 0) b *= 1 - skipRate
                if (b < 0 && h.returned > 0 && h.returned > h.lastSkip) b *= .5
                h.less?.let { return clamp(min(0.0, b) - 3 * decay(it.toDouble(), 30.0)) }
                return clamp(b + extra - skips)
            }

            override fun deferred(id: String) = history[id]?.let { it.miss != null && it.lastSkip == 0L } == true

            private fun resting(h: History?) = h?.miss?.let { it.first == current && now - it.second < SESSION } == true

            override fun adjust(rows: List<Row>, scores: MutableMap<String, Double>, picks: List<String>): List<String> {
                if (history.isEmpty()) return picks
                val forgotten = ArrayList<String>()
                val untried = ArrayList<String>()
                val byId = rows.associateBy { it.id }
                for ((id, score) in scores.entries.toList()) {
                    val t = byId[id] ?: continue
                    val h = history[id]
                    val tag = sound(id)
                    val context = .12 * (tag?.let { recent[it] } ?: 0.0) / (total + 2) +
                        .18 * (tag?.let { next?.get(it) } ?: 0.0) / (transitions + 2)
                    // A recording rests after heavy rotation, without pushing down everything that sounds like it.
                    val cool = min(.65, max(0.0, (h?.heat ?: 0.0) - 1) * .2)
                    val rest = resting(h)
                    scores[id] = if (h?.less != null) -3.0 else score + context - cool - (if (rest) .25 else 0.0)
                    if (rest || h?.less != null || (h?.skips ?: 0.0) > 1 || (h?.heat ?: 0.0) > 1) continue
                    if (t.fresh && score > .08 && id !in picks) untried += id
                    val last = max(t.last, h?.last ?: 0L)
                    if (last > 0 && now - last > 28 * DAY && t.weight > .7 && score > .02 && !((h?.lastSkip ?: 0L) > last)) forgotten += id
                }
                val candidates = LinkedHashSet(picks + untried).sortedByDescending { scores[it] ?: Double.NEGATIVE_INFINITY }
                    .filter { !resting(history[it]) && history[it]?.less == null }
                    .map { id -> byId[id]?.let { Preference.Pick(id, it.title, it.artist) } ?: Preference.Pick(id, "", null) }
                // One version of each song, two by one artist while there are enough (Preference.pickSongs).
                val result = Preference.pickSongs(candidates, rows.filter { !it.fresh && it.weight != 0.0 }.map { Preference.Pick(it.id, it.title, it.artist) }).toMutableList()
                val counts = HashMap<String?, Int>()
                for (id in result.take(12)) { val a = byId[id]?.artist; counts[a] = (counts[a] ?: 0) + 1 }
                // One alternative among the reliable picks, at the fifth place: every third day an old favourite
                // not heard for four weeks, the other days a song never heard here. Each pool takes its own turns.
                // Never another version of a song already in the row.
                val day = Math.floorDiv(now, DAY)
                val revisit = day % 3 == 0L
                val pool = if (revisit) forgotten else untried
                val shown = SongMatch.songsSeen(result.mapNotNull { byId[it] }.filter { it.title.isNotEmpty() }, { it.title }, { it.artist })
                val top = result.take(12)
                val allowed = pool.filter { id ->
                    val t = byId[id]
                    id !in top && (counts[t?.artist] ?: 0) < 2 && (id in result || t == null || t.title.isEmpty() || !shown.has(t.title, t.artist))
                }
                if (allowed.isNotEmpty()) {
                    val turn = if (revisit) day / 3 else day - day / 3
                    val one = allowed[(turn % allowed.size).toInt()]
                    result.remove(one)
                    result.add(min(4, result.size), one)
                }
                return result.take(Preference.PICKS)
            }
        }
    }

    companion object {
        const val DAY = 86_400_000L
        const val SESSION = 30 * 60_000L
        const val MINUTE = 60_000L
        const val MAX_EVENTS = 1500
        /** The file never grows past this: the oldest events go first. 1500 events take about 150 KB. */
        const val MAX_BYTES = 384 * 1024
        fun decay(age: Double, days: Double) = 2.0.pow(-age / (DAY * days))
        fun clamp(x: Double) = max(-4.0, min(4.0, x))

        /** The desktop's event fields, one object per event, oldest first; within [MAX_BYTES]. */
        fun encode(events: List<Event>): String {
            val lines = events.map { e ->
                org.json.JSONObject().put("type", e.type.key).put("id", e.id).put("at", e.at).apply {
                    if (e.chosen) put("chosen", true)
                    if (e.full) put("full", true)
                    e.list?.let { put("list", it) }
                    if (e.quick) put("quick", true)
                    if (e.known) put("known", true)
                    if (e.touch > 0) put("touch", e.touch)
                    e.artist?.let { put("artist", it) }
                    e.likeVersion?.let { put("likeVersion", it) }
                }.toString()
            }
            var size = 2 + lines.sumOf { it.length + 1 }
            var from = 0
            while (size > MAX_BYTES && from < lines.size) size -= lines[from++].length + 1
            return lines.subList(from, lines.size).joinToString(",", "[", "]")
        }

        fun decode(text: String): List<Event> {
            val a = org.json.JSONArray(text)
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val type = Type.of(o.optString("type")) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotEmpty() && it.length <= 200 } ?: return@mapNotNull null
                Event(type, id, o.optLong("at"), o.optBoolean("chosen"), o.optBoolean("full"),
                    o.optString("list").ifEmpty { null }.takeIf { !o.isNull("list") }, o.optBoolean("quick"),
                    o.optString("artist").ifEmpty { null }.takeIf { !o.isNull("artist") },
                    o.optLong("likeVersion").takeIf { it > 0 }, known = type == Type.Skip && o.optBoolean("known"),
                    touch = if (type == Type.Listen) o.optDouble("touch", 0.0).takeIf { it.isFinite() && it > 0 }?.coerceAtMost(1.2) ?: 0.0 else 0.0)
            }
        }

        /**
         * Learn whether this listener comes back to a song after moving it up or saving it quickly: only the
         * next deliberate encounter in a later session (within two weeks) grades the hint. An unseen song and
         * passive playback are not failures. Starts from 4 in 8 (a trust of 1).
         */
        private fun calibration(events: List<Event>): (String) -> Double {
            val pending = HashMap<String, Event>()
            val stats = HashMap<String, IntArray>()
            for (e in events) {
                if (e.type == Type.Queue || e.type == Type.Save) { pending[e.id] = e; continue }
                val hint = pending[e.id] ?: continue
                if (e.at - hint.at < SESSION || e.at - hint.at > 14 * DAY) continue
                if (e.type != Type.Skip && !(e.type == Type.Listen && e.chosen)) continue
                val key = if (hint.quick) "quick" else hint.type.key
                val stat = stats.getOrPut(key) { intArrayOf(4, 8) }
                if (e.type == Type.Listen) stat[0]++
                stat[1]++
                pending.remove(e.id)
            }
            return { key -> stats[key]?.let { .5 + it[0].toDouble() / it[1] } ?: 1.0 }
        }
    }
}

/**
 * Time actually heard of the song that plays, from the player's position: what plays between two
 * readings counts, a jump (a seek, or a reading that moved further than the clock allows) does not
 * (app/listening-profile.js elapsed). [elapsedRealtime] includes time asleep, in ms.
 */
class ListenMeter(private val elapsedRealtime: () -> Long) {
    class Heard(
        val id: String, val seconds: Double, val chosen: Boolean, val list: String?,
        val failed: Boolean, val saved: Boolean, val sought: Boolean, val liked: Boolean, val durationMs: Long,
        val rested: Boolean,
        /** Where in the song it began (a song resumed after a restart begins where it was). */
        val startMs: Long = 0,
    )

    var id: String? = null; private set
    private var chosen = false
    private var list: String? = null
    private var liked = false
    private var heardMs = 0L
    private var seg: Long? = null
    private var segAt = 0L
    private var failed = false
    private var saved = false
    private var sought = false
    private var durationMs = 0L
    private var pausedAt: Long? = null
    private var rested = false
    private var startMs = 0L

    /** A song starts at [positionMs]. */
    fun begin(id: String, positionMs: Long, chosen: Boolean, list: String?, liked: Boolean) {
        this.id = id; this.chosen = chosen; this.list = list; this.liked = liked
        heardMs = 0; seg = positionMs.coerceAtLeast(0); segAt = elapsedRealtime(); startMs = positionMs.coerceAtLeast(0)
        failed = false; saved = false; sought = false; durationMs = 0
        pausedAt = null; rested = false
    }

    // A long pause ends this listening session. Resuming keeps the mark until the song leaves.
    private fun longPause() = pausedAt?.let { elapsedRealtime() - it >= 3 * 60_000L } == true

    fun paused(id: String?, paused: Boolean) {
        if (id == null || id != this.id) return
        if (paused) {
            if (pausedAt == null) pausedAt = elapsedRealtime()
        } else {
            if (longPause()) rested = true
            pausedAt = null
        }
    }

    /** A reading of where the song is. Forward and no further than the time passed (at up to 4x) counts. */
    fun at(id: String?, positionMs: Long, durationMs: Long = 0) {
        if (id == null || id != this.id) return
        if (durationMs > 0) this.durationMs = durationMs
        val from = seg
        val now = elapsedRealtime()
        if (from != null) {
            val delta = positionMs - from
            if (delta > 0 && delta <= (now - segAt) * 4 + 1500) {
                heardMs += delta
                if (failed) failed = false
            }
        }
        seg = positionMs.coerceAtLeast(0); segAt = now
    }

    /** A seek from [fromMs] to [toMs]: what played up to [fromMs] counts, the jump does not. */
    fun seek(id: String?, fromMs: Long, toMs: Long) {
        if (id == null || id != this.id) return
        at(id, fromMs)
        // The player's own small corrections (a deck starting over where it is) are not the listener seeking.
        if (abs(toMs - fromMs) > 1500) sought = true
        seg = toMs.coerceAtLeast(0); segAt = elapsedRealtime()
    }

    /** Heard so far, with the place it plays at now. */
    fun heardNow(id: String?, positionMs: Long): Double {
        if (id == null || id != this.id) return 0.0
        val from = seg ?: return heardMs / 1000.0
        val delta = positionMs - from
        return (heardMs + if (delta > 0 && delta <= (elapsedRealtime() - segAt) * 4 + 1500) delta else 0) / 1000.0
    }

    fun failed(id: String?) { if (id != null && id == this.id) failed = true }
    fun saved(id: String?) { if (id != null && id == this.id) saved = true }

    /** The song leaves: what was heard of it, or null when nothing played. [likedNow]: liked by the time it left (a like while it played is a save). */
    fun finish(likedNow: Boolean = liked): Heard? {
        val id = id ?: return null
        this.id = null
        return Heard(id, heardMs / 1000.0, chosen, list, failed, saved || (likedNow && !liked), sought, liked, durationMs, rested || longPause(), startMs)
    }

    /** What [finish] would say if the song left now, at [positionMs] (a press deciding where a skip goes), without ending it. */
    fun peek(id: String?, positionMs: Long, likedNow: Boolean = liked): Heard? {
        if (id == null || id != this.id) return null
        return Heard(id, heardNow(id, positionMs), chosen, list, failed, saved || (likedNow && !liked), sought, liked, durationMs, rested || longPause(), startMs)
    }

    /** Music another device plays: nothing here to count. */
    fun forget() { id = null }
}
