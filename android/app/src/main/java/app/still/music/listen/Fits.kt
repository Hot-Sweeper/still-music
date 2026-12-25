package app.still.music.listen

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What speed and reverb fit a song (app/fits.js, docs/signals.md "Speed and reverb that fit"; 25 December 2026:
 * "when I change the speed or the reverb, so it learns that this setting fits this song"). Kept on this phone, only
 * while Learn what I like is on, and used only while Speed and reverb in the player is on (Speed):
 *   1. a song you set by hand and then left alone for 30 s of the song keeps that setting and plays with it next time;
 *   2. a speed set for all songs that a song was let run at three times becomes that song's own;
 *   3. a song never set follows songs that sound like it, but only once that would have been right for the songs you
 *      did set ([proves]). A guess never counts as evidence for another guess.
 * Values only, the same numbers as the desktop: no file and no sound in here, so the JVM tests it as it is. [store]
 * keeps [State] (the phone's writes it as the desktop's `fits` JSON, FitsFile); [song] gives a song's v, energy and
 * title; [on]: learning is on.
 */
class Fits(
    private val store: Store,
    private val on: () -> Boolean = { true },
    private val song: (String) -> SoundSpace.Song? = { null },
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    /** Where [State] lives. [save] gets null when nothing may stay (learning off with the switch on). */
    interface Store {
        fun load(): State?
        fun save(state: State?)
    }

    /** [s] and [r]: the setting that fits (value, at). [c]: a value for all songs it was let run at (speed, reverb, times). [o]: let run as recorded. */
    class Entry(var s: Pair<Double, Long>? = null, var r: Pair<Double, Long>? = null, var c: Triple<Double, Double, Int>? = null, var o: Int = 0, var at: Long = 0) {
        operator fun get(key: Char) = if (key == 's') s else r
        operator fun set(key: Char, v: Pair<Double, Long>?) { if (key == 's') s = v else r = v }
    }

    /** [use]: Remember it for each song. */
    class State(var use: Boolean = true, val songs: LinkedHashMap<String, Entry> = LinkedHashMap())

    private class Tried(val v: Double, var from: Double)
    internal class Ev(val id: String, val t: SoundSpace.Song, val value: Double, val w: Double, val set: Boolean)
    /** Whether guessing would have been right for the songs whose setting is known ([made] guesses, [right] of them). */
    class Proof internal constructor(val ok: Boolean, internal val ev: List<Ev>, val made: Int, val right: Int)

    private val v: State = store.load() ?: State()
    /** Set by hand in the listen under way: id to its speed and reverb, each with the seconds heard when it was set. */
    private val tried = HashMap<String, HashMap<Char, Tried>>()
    private val guesses = HashMap<String, Double?>()
    private val proof = HashMap<Char, Proof>()
    /** How alike two songs sound, worked out once a pair: after each song only its own row is new. */
    private val pairs = HashMap<String, HashMap<String, Double>>()
    /** Bumped on every change kept, for the settings' count. */
    @Volatile var version = 0; private set

    private fun save() {
        if (v.songs.size > KEPT) v.songs.entries.sortedBy { it.value.at }.take(v.songs.size - KEPT).map { it.key }.forEach { v.songs.remove(it) }
        store.save(v)
        proof.clear()
        version++
    }
    private fun active() = v.use && on()
    private fun entry(id: String) = v.songs.getOrPut(id) { Entry() }

    private fun likeness(a: SoundSpace.Song, b: SoundSpace.Song): Double {
        pairs[a.id]?.get(b.id)?.let { return it }
        pairs[b.id]?.get(a.id)?.let { return it }
        if (pairs.size > 4 * LOOK) pairs.clear()
        val x = SoundSpace.dot(a.v!!, b.v!!)
        pairs.getOrPut(a.id) { HashMap() }[b.id] = x
        return x
    }

    /** Every song that says something about [key]: the newest first, at most [LOOK]. */
    private fun evidence(key: Char): List<Ev> {
        val plain = plain(key)
        val out = ArrayList<Ev>()
        for ((id, f) in v.songs.entries.sortedByDescending { it.value.at }) {
            val t = song(id)
            if (t?.v == null || MADE.containsMatchIn(t.title)) continue
            val k = f[key]
            if (k != null) out += Ev(id, t, k.first, 1.0, k.first != plain)
            else if (f.o > 0) out += Ev(id, t, plain, min(1.0, f.o.toDouble() / LET_RUN), false)
            if (out.size >= LOOK) break
        }
        return out
    }

    /** What the songs that sound and move like [t] say, on the grid; null when they say nothing clear. */
    private fun estimate(key: Char, t: SoundSpace.Song, ev: List<Ev>, not: String?): Double? {
        val plain = plain(key)
        val step = step(key)
        val tv = t.v ?: return null
        val near = ArrayList<Pair<Ev, Double>>()
        for (e in ev) {
            if (e.id == not || e.t.v!!.size != tv.size) continue
            val like = likeness(t, e.t)
            if (like <= ALIKE) continue
            val apart = if (t.energy != null && e.t.energy != null) (t.energy!! - e.t.energy!!) / ENERGY else 0.0
            near += e to e.w * (like - ALIKE) * exp(-apart * apart)
        }
        // JS sort is stable: equal weights keep their order (newest first).
        val asked = near.sortedByDescending { it.second }.take(ASKED)
        var all = 0.0; var slower = 0.0; var faster = 0.0
        for ((e, w) in asked) { all += w; if (e.set) { if (e.value < plain) slower += w else faster += w } }
        val most = max(slower, faster)
        val same = asked.filter { (e, _) -> e.set && (e.value < plain) == (slower > faster) }
        if (same.size < NEAR || most < AGREE * all) return null
        val x = grid(same.sumOf { (e, w) -> w * e.value } / most, step)
        return if (abs(x - plain) < step - 1e-6) null else x
    }

    /** Would guessing have been right for the songs whose setting is known? Each is guessed from the others. */
    @Synchronized fun proves(key: Char): Proof {
        proof[key]?.let { return it }
        val ev = evidence(key)
        var made = 0; var right = 0
        if (ev.count { it.set } >= SET) for (e in ev) {
            val x = estimate(key, e.t, ev, e.id) ?: continue
            made++
            if (e.set && abs(x - e.value) <= off(key) + 1e-6) right++
        }
        return Proof(made >= TRIED && right >= RIGHT * made, ev, made, right).also { proof[key] = it }
    }

    /** The switch in Settings. */
    val use get() = v.use
    /** Anything is learned or used now. */
    val active get() = active()
    @Synchronized fun setUse(x: Boolean) { v.use = x; tried.clear(); guesses.clear(); store.save(v); version++ }
    /** Songs with a setting of their own. */
    val count get() = synchronized(this) { v.songs.values.count { it.s != null || it.r != null } }

    /** (value, "hand" or "song") for a song with a setting of its own ('s' speed, 'r' reverb), or null. */
    @Synchronized fun of(id: String, key: Char): Pair<Double, String>? {
        if (!active()) return null
        tried[id]?.get(key)?.let { return it.v to "hand" }
        return v.songs[id]?.get(key)?.let { it.first to "song" }
    }

    /** What a song never set should sound at, or null. It stays the same until a new queue begins ([fresh]). */
    @Synchronized fun guess(id: String, key: Char): Double? {
        if (!active()) return null
        val k = "$key|$id"
        if (guesses.containsKey(k)) return guesses[k]
        val t = song(id)
        if (t?.v == null) return null
        var x: Double? = null
        if (!MADE.containsMatchIn(t.title)) { val p = proves(key); if (p.ok) x = estimate(key, t, p.ev, id) }
        guesses[k] = x
        return x
    }

    /** Guesses are worked out anew, for a new queue. */
    @Synchronized fun fresh() = guesses.clear()

    /** A hand set [key] of song [id], [heard] seconds into its listen. */
    @Synchronized fun hand(id: String?, key: Char, value: Double, heard: Double = 0.0) {
        if (!active() || id == null) return
        tried.getOrPut(id) { HashMap() }[key] = Tried(value, heard)
    }

    /** What was set and then left alone long enough now belongs to the song. True when something new was kept. */
    @Synchronized fun settle(id: String?, heard: Double, duration: Double): Boolean {
        val t = tried[id ?: return false] ?: return false
        if (!active()) return false
        var kept = false
        for (key in KEYS) {
            val h = t[key] ?: continue
            if (heard - h.from < min(LEFT_ALONE, (if (duration > 0) duration else 120.0) * .25)) continue
            val f = entry(id)
            if (f[key]?.first == h.v) continue
            f[key] = h.v to now()
            f.at = now()
            f.c = null
            kept = true
        }
        if (kept) save()
        return kept
    }

    /**
     * A listen of [id] ended. [ran]: it was let run (two thirds). [from]: how it sounded, speed and reverb each with
     * where it came from (Speed.from). [again]: the same song goes on from its start, what was set stays set.
     */
    @Synchronized fun ended(id: String, heard: Double = 0.0, duration: Double = 0.0, ran: Boolean = false, from: From? = null, again: Boolean = false) {
        settle(id, heard, duration)
        val hand = tried[id]
        if (again && hand != null) hand.values.forEach { it.from = 0.0 } else tried.remove(id)
        if (!active() || !ran || hand != null || from == null) return
        // Its own, a guess, drawn, or another device's: says nothing new.
        if (from.speedFrom != "all" || from.reverbFrom != "all") return
        val s = from.speed; val r = from.reverb
        val f = entry(id)
        f.at = now()
        if (s == 1.0 && r == 0.0) { f.o = min(99, f.o + 1); f.c = null } else {
            val c = f.c
            f.c = if (c != null && c.first == s && c.second == r) Triple(s, r, c.third + 1) else Triple(s, r, 1)
            if (f.c!!.third >= LET_RUN) { if (s != 1.0) f.s = s to now(); if (r != 0.0) f.r = r to now(); f.c = null }
        }
        save()
    }

    /** How a song sounded: speed and reverb, each with where it came from ("hand", "song", "guess", "drawn", "all", "off", "held"). */
    data class From(val speed: Double, val speedFrom: String, val reverb: Double, val reverbFrom: String)

    /** A found song was kept: it has another id now. */
    @Synchronized fun rename(from: String, to: String) {
        val f = v.songs[from] ?: return
        if (v.songs.containsKey(to)) return
        v.songs.remove(from); v.songs[to] = f; save()
    }

    /** Learning was turned off. */
    @Synchronized fun forget() {
        v.songs.clear(); tried.clear(); guesses.clear(); proof.clear()
        store.save(if (v.use) null else v)
        version++
    }

    /** The stored songs, for the file (read only). */
    internal fun state() = v

    companion object {
        /** Seconds a setting must be left alone to count, and how often a song is let run at the speed for all songs. */
        const val LEFT_ALONE = 30.0
        const val LET_RUN = 3
        /** Songs kept at most, and how many of them a guess looks at. */
        const val KEPT = 3000
        const val LOOK = 200
        /** The nearest songs that are asked, how unlike and how far apart in energy (0 to 1) they may be. */
        const val ASKED = 7
        const val ALIKE = .15
        const val ENERGY = .15
        /** Songs set by hand before a guess is tried, those among the nearest it needs, and the share of the nearest that must agree. */
        const val SET = 8
        const val NEAR = 3
        const val AGREE = .8
        /** A wrongly slowed song disturbs more than one left as it is: guessing waits until RIGHT of TRIED or more guesses were right. */
        const val TRIED = 6
        const val RIGHT = .85
        private val KEYS = charArrayOf('s', 'r')
        /** A version that is slowed or sped up already: never guessed at, no evidence for others. */
        val MADE = Regex("""\b(slowed|sped ?up|speed ?up|nightcore|daycore|reverb|screwed|super slow|ultra slow)\b""", RegexOption.IGNORE_CASE)

        /** As recorded, the smallest step worth a guess (the grid), and how far off a guess may be and still be right. */
        fun plain(key: Char) = if (key == 's') 1.0 else 0.0
        fun step(key: Char) = if (key == 's') .05 else .1
        fun off(key: Char) = if (key == 's') .1 else .2
        /** Math.round as JS does it (halves up). */
        private fun jsRound(x: Double) = floor(x + .5)
        fun grid(v: Double, step: Double) = jsRound(jsRound(v / step) * step * 100) / 100
    }
}
