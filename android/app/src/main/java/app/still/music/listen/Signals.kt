package app.still.music.listen

import app.still.music.listen.Mood.How
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * What every touch says (app/signals.js on the phone, the same names and numbers; docs/signals.md; 25 December
 * 2026: "every micro interaction of the user can mean things: track all the user's interactions, skips etc."). Three
 * steps, all pure:
 *   1. while a song plays its touches are counted (turned up, heard a part again, saved, looked up ...);
 *   2. its end becomes one event of the session with a strength ([End], [Mood.Event.w]);
 *   3. a short log on this device learns which touches really mean something for this listener ([trustOf]), and
 *      how often a song Still chose was let run ([hitRate]).
 * Change a number here and in signals.js together; SignalsParityTest says whether both still agree.
 */
object Signals {
    private const val MIN = 60_000L
    private const val DAY = 86_400_000L

    /** What one touch adds to (or takes from) the song it happens in. A kind counts at most twice a song. */
    val TOUCH: Map<String, Double> = linkedMapOf(
        "hit" to .7,      // goosebumps
        "save" to .5,     // into a playlist
        "like" to .5,
        "repeat" to .5,   // repeat turned on while it plays
        "again" to .5,    // back to its start after half of it
        "replay" to .3,   // a part heard again
        "louder" to .2,
        "look" to .15,    // its artist or album opened
        "tuned" to .15,   // its own sound set
        "softer" to -.1,  // often only somebody talking: hardly anything
        "ahead" to -.15,  // jumped ahead in it
        "unlike" to -.6,
        "less" to -1.2,   // Less like this
        "gone" to -1.2,   // archived or deleted while it plays
    )
    /** What is said about a song that did not play: jumped over in Up next, taken out of it. */
    const val PASSED = .35
    const val REMOVED = .7
    /** Where a session's strengths may lie. */
    const val LOW = .25
    const val HIGH = 1.8
    /** The log: at most this many rows, none older than this many days. */
    const val LOG_KEPT = 2500
    const val LOG_DAYS = 90
    /** The touches the long term profile does not hear another way (a like, a save, less are recorded there themselves). */
    val QUIET = listOf("again", "replay", "louder", "look", "tuned", "repeat")

    private fun clamp(x: Double, a: Double, b: Double) = min(b, max(a, x))
    /** Math.round(x * 100) / 100 as JavaScript rounds (halves up). */
    private fun round(x: Double) = Math.floor(x * 100 + .5) / 100

    /** The touches of one song together: at most two of a kind, each as strong as it proved for this listener. */
    fun touched(touches: Map<String, Int>?, trust: Map<String, Double> = emptyMap()): Double {
        var s = 0.0
        if (touches != null) for ((k, n) in touches) { val v = TOUCH[k] ?: continue; if (n > 0) s += v * min(2, n) * (trust[k] ?: 1.0) }
        return clamp(s, -1.5, 1.2)
    }

    /** The touches [QUIET] keeps, for the long term profile. */
    fun quiet(touches: Map<String, Int>?): Map<String, Int> = touches.orEmpty().filter { (k, n) -> k in QUIET && n > 0 }

    /** What a move of the place in a song is: "again", "replay", "ahead", or null (small, or to the ending). */
    fun seekKind(from: Double, to: Double, duration: Double, heard: Double): String? {
        if (!(heard > 1)) return null // the player's own first steps, not a hand
        val start = min(30.0, (if (duration > 0) duration else 60.0) * .5)
        val ending = (if (duration > 0) duration else Double.POSITIVE_INFINITY) * .8
        if (to < 3 && from > start) return "again"
        if (to < from - 4) return "replay"
        if (to > from + 15 && to < ending) return "ahead"
        return null
    }

    /**
     * A listen as [endOf] and [endWith] take it (upnext.js endOf, signals.js endWith): seconds [heard], the song's
     * [duration] (0 unknown), whether you chose it ([picked]), it [failed], a seek was made ([sought]), it was saved
     * while it played ([saved]), a pause of three minutes or more came before its end ([rested]), it was left with a
     * press of Next ([byNext]), and
     *   touches  counts of the kinds in [TOUCH]
     *   back     left with Previous: you wanted the song before, hardly a word against this one
     *   other    left because you chose another song: that one was wanted, this one only gave way
     *   aheadAt  seconds heard when you last jumped ahead
     *   search   how many songs in a row were skipped before it (Mood.searchRun): the one you stay on is what you looked for
     */
    data class Listen(
        val heard: Double, val duration: Double, val picked: Boolean = false, val failed: Boolean = false,
        val sought: Boolean = false, val saved: Boolean = false, val rested: Boolean = false, val byNext: Boolean = false,
        val touches: Map<String, Int>? = null, val back: Boolean = false, val other: Boolean = false,
        val aheadAt: Double = 0.0, val search: Int = 0,
    )
    /** What a song's end says: how, and how strongly. */
    data class End(val how: How, val w: Double)

    /** Heard less than this, the song was left (upnext.js leftLimit): yours within 30 s (half of a short one), Still's before two thirds. */
    fun leftLimit(durationS: Double, picked: Boolean): Double =
        if (picked) min(MoodNumbers.EARLY_S, (if (durationS > 0) durationS else MoodNumbers.PICKED_UNKNOWN_S) * .5)
        else (if (durationS > 0) durationS else MoodNumbers.STILL_UNKNOWN_S) * MoodNumbers.LET_RUN

    /**
     * What the end of a listen says about the moment, before any touch (upnext.js endOf): skipped, picked (a song you
     * chose, heard), heard (Still's, heard), or null. Not a skip, and no yes either: a seek, a song that failed, one saved
     * while it played, one left after a pause of three minutes or more. A press of Next within the first half second
     * still is one; any other change that early says nothing.
     */
    fun endOf(l: Listen): How? {
        if (l.failed) return null
        if (l.heard <= MoodNumbers.TOO_SOON_S && !l.byNext) return null
        if (l.rested && l.heard < min(MoodNumbers.RESTED_S, (if (l.duration > 0) l.duration else MoodNumbers.RESTED_UNKNOWN_S) * .5)) return null
        if (!l.rested && !l.saved && l.heard < leftLimit(l.duration, l.picked)) return if (l.sought) null else How.Skipped
        return if (l.picked) How.Picked else How.Heard
    }

    /** What the end of a listen says about the moment, with what was done in it: [End] or null (signals.js endWith). */
    fun endWith(l: Listen, trust: Map<String, Double> = emptyMap()): End? {
        val t = touched(l.touches, trust)
        if (l.failed) return null
        if (t <= -.6 && l.heard > .5) return End(How.Skipped, 1.0)
        val how = endOf(l)
        val yes = if (l.picked) How.Picked else How.Heard
        if (how == null) {
            if (l.rested || !(l.heard > .5)) return null
            // Jumped in to try it and left soon: tried and not taken. A part heard again and then left: heard.
            if (t >= .3) return End(yes, 1.0)
            val tt = l.touches
            if (l.sought && (tt?.get("ahead") ?: 0) > 0 && (tt?.get("replay") ?: 0) <= 0 && l.heard - l.aheadAt < 15) return End(How.Skipped, .6)
            return null
        }
        if (how == How.Skipped) {
            // Left in the first 30 s: a clear no. Later it fades to a mild one at two thirds.
            val limit = leftLimit(l.duration, l.picked)
            val late = clamp((l.heard - 30) / max(1.0, limit - 30), 0.0, 1.0)
            var w = 1 - .4 * late
            if (l.back) w *= .4 else if (l.other) w *= .7
            if (t >= .5) return End(yes, 1.0)
            w -= max(0.0, t)
            return if (w < LOW) null else End(how, round(w))
        }
        return End(how, round(clamp(1 + t + (if (how == How.Heard && l.search >= 2) .6 else 0.0), LOW, HIGH)))
    }

    /** Back to a song you had skipped: the skip was a slip, it says nothing any more (signals.js takeBack). */
    fun takeBack(events: List<Mood.Event>, id: String): List<Mood.Event> {
        val i = events.indexOfLast { it.id == id }
        return if (i >= 0 && events[i].how == How.Skipped && events.size - i <= 5) events.filterIndexed { k, _ -> k != i } else events
    }

    /* ------------------------------------------------------------- the log */

    /**
     * One row of the log, newest last, on this device only and only while Learn what I like is on: every touch, and
     * "end" with [how], [w], [by] ("still" chose it, "list", "me") and [s] (seconds heard). signals.js keeps
     * [at, kind, id, x]; the file keeps the same.
     */
    /** A row of the log: [how], [w], [by] and [s] for an end, [to] where a speed or reverb was set to. */
    data class Row(val at: Long, val kind: String, val id: String, val how: String? = null, val w: Double? = null, val by: String? = null, val s: Int? = null, val to: Double? = null)

    /** The kinds the log learns from (signals.js LEARNED): the rest of the diary is only written down. */
    val LEARNED: Set<String> = TOUCH.keys + setOf("end", "passed", "removed", "speed", "reverb")

    fun logged(log: List<Row>, row: Row, now: Long): List<Row> {
        val out = ArrayList<Row>(min(log.size + 1, LOG_KEPT + 1))
        for (r in log) if (now - r.at < LOG_DAYS * DAY && r.at <= now) out += r
        out += row
        return if (out.size > LOG_KEPT) out.subList(out.size - LOG_KEPT, out.size).toList() else out
    }

    /**
     * How much each kind of touch has proved for this listener: 1 as assumed, up to 1.6 when songs with it were let run
     * more often than others the next time, down to .4 when it made no difference. Only a later session counts (30
     * minutes on, within 30 days). Few cases hardly move it.
     */
    fun trustOf(log: List<Row>): Map<String, Double> {
        val ends = HashMap<String, ArrayList<Row>>()
        var kept = 0
        var all = 0
        for (r in log) if (r.kind == "end") {
            ends.getOrPut(r.id) { ArrayList() } += r
            all++
            if (r.how != "skipped") kept++
        }
        val base = (kept + 8.0) / (all + 10.0)
        val sum = LinkedHashMap<String, IntArray>()
        val seen = HashSet<String>()
        for (r in log) {
            if (TOUCH[r.kind] == null) continue
            val next = ends[r.id]?.firstOrNull { it.at - r.at > 30 * MIN && it.at - r.at < 30 * DAY } ?: continue
            // Two touches of one kind before the same later listen are one case.
            if (!seen.add("${r.kind}|${r.id}|${next.at}")) continue
            val s = sum.getOrPut(r.kind) { IntArray(2) }
            s[0]++
            if (next.how != "skipped") s[1]++
        }
        val out = LinkedHashMap<String, Double>()
        for ((kind, s) in sum) {
            val n = s[0]; val yes = s[1]
            val good = TOUCH.getValue(kind) > 0
            val b = if (good) base else 1 - base
            val hits = if (good) yes else n - yes
            // The part of the way from the usual rate to certain (or to never) this touch stands for.
            val lift = (hits + 12 * b) / (n + 12) - b
            out[kind] = round(clamp(1 + 2.4 * lift / max(.15, if (lift > 0) 1 - b else b), .4, 1.6))
        }
        return out
    }

    /** How often a song Still chose was let run in the [days] up to [now]: n, kept. Heard counts, skipped does not. */
    fun hitRate(log: List<Row>, now: Long, days: Int = 7): Pair<Int, Int> {
        var n = 0
        var kept = 0
        for (r in log) {
            if (r.kind != "end" || r.by != "still" || r.at > now || now - r.at >= days * DAY) continue
            n++
            if (r.how != "skipped") kept++
        }
        return n to kept
    }

    /** One end of a listen in the long term profile (ListeningProfile.ends), oldest first. */
    data class Ended(val id: String, val at: Long, val how: How)

    /**
     * How a session starts when nothing is known about the moment: the songs you let run at the start of an earlier
     * session like this one (the same time of day, weekend or not, not long ago). [rows]: ends, oldest first. Gives
     * events for the picks only, empty when there is no such session (signals.js openingOf).
     */
    fun openingOf(rows: List<Ended>, now: Long, random: () -> Double = { Math.random() }): List<Mood.Event> {
        class S(val at: Long) { val ids = ArrayList<String>() }
        val sessions = ArrayList<S>()
        var cur: S? = null
        var last = 0L
        for (r in rows) {
            if (cur == null || r.at - last > 45 * MIN) cur = S(r.at).also { sessions += it }
            last = r.at
            if (r.how != How.Skipped && r.id !in cur.ids) cur.ids += r.id
        }
        val cal = Calendar.getInstance()
        fun hour(t: Long): Double { cal.timeInMillis = t; return cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0 }
        fun free(t: Long): Boolean { cal.timeInMillis = t; val d = cal.get(Calendar.DAY_OF_WEEK); return d == Calendar.SATURDAY || d == Calendar.SUNDAY }
        val h = hour(now)
        val weekend = free(now)
        val like = sessions.filter { it.ids.size >= 3 && now - it.at > 45 * MIN }.map { s ->
            val off = abs(hour(s.at) - h)
            val gap = min(off, 24 - off)
            s to (if (gap > 3) 0.0 else 1 - gap / 3) * (if (free(s.at) == weekend) 1.0 else .6) * 2.0.pow(-(now - s.at).toDouble() / (21 * DAY))
        }.filter { it.second > .1 }.sortedByDescending { it.second }.take(3)
        if (like.isEmpty()) return emptyList()
        var r = random() * like.sumOf { it.second }
        val one = like.firstOrNull { r -= it.second; r <= 0 } ?: like[0]
        // The first song weighs most: it is what such a session began with.
        return one.first.ids.take(4).reversed().map { Mood.Event(it, How.Heard, now) }
    }

    /* ------------------------------------------------------------- the tree goes on */

    /**
     * The first song of another mood (upnext.js turn): one you know that is as unlike what you just skipped as your
     * taste allows, never far over the energy of the mood (what gets louder is your move, not Still's). Null when there
     * is none. [pool]: songs it may pick (with sound, none of those to leave out).
     */
    fun turn(
        events: List<Mood.Event>, pool: List<SoundSpace.Song>, mood: Mood, song: (String) -> SoundSpace.Song?,
        known: (SoundSpace.Song) -> Boolean, affinity: Map<String, Double>, random: () -> Double,
    ): SoundSpace.Song? {
        val run = ArrayList<FloatArray>()
        var i = events.size
        while (i-- > 0 && events[i].how == How.Skipped) song(events[i].id)?.v?.let { run += it }
        val top = mood.energy?.let { it + MoodNumbers.TURN_UP } ?: 1.0
        val quiet = pool.filter { t -> t.energy.let { it == null || it <= top } }
        val mine = quiet.filter(known)
        var best: SoundSpace.Song? = null
        var most = Double.NEGATIVE_INFINITY
        for (t in mine.ifEmpty { quiet }) {
            var like = -1.0
            for (v in run) like = max(like, SoundSpace.dot(v, t.v!!))
            // Not the far end of the library: past "clearly something else" being even less alike earns nothing.
            val s = -max(MoodNumbers.TURN_FLOOR, like) + .5 * (affinity[t.id] ?: 0.0) + (random() - .5) * MoodNumbers.DICE
            if (s > most) { most = s; best = t }
        }
        return best
    }

    /* ------------------------------------------------------------- Still Connect */

    /** A strength another device sent: kept only when it is one (.25 to 1.8, never 1), else 1 (server/connect.mjs cleanMood). */
    fun strength(w: Any?): Double {
        val x = (w as? Number)?.toDouble() ?: return 1.0
        return if (x.isFinite() && x >= LOW && x <= HIGH) x else 1.0
    }
}
