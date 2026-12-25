package app.still.music.listen

import kotlin.math.max
import kotlin.math.min

/**
 * Every number of the mood in one place: the core's (app/mood.js, the same names and values, the desktop may
 * still tune them) and the phone's wiring around it (QueuePicks, MoodSession). Change one here and in mood.js
 * together; `tools/mood-reference.mjs` and MoodParityTest say whether both still agree.
 */
object MoodNumbers {
    /* app/mood.js */
    /** Each later song you wanted leaves this much of an earlier one (FADE). */
    const val FADE = .8
    /** What was before your own latest picks counts this much: your hand sets the mood (BEFORE). */
    const val BEFORE = .25
    /** How far a pick's energy may sit over and under the mood's (UP, DOWN). */
    const val UP = .15
    const val DOWN = .22
    /** Likeness from which a song counts as the same sort as a skipped one (NEARBY). */
    const val NEARBY = .25
    /** A session ends after this long without music (SESSION_GAP). */
    const val SESSION_GAP = 45 * 60_000L
    /** mood.js inline numbers, named: a skip fades by this per later song; a song Still chose and you heard counts this much. */
    const val LATER = .93
    const val HEARD = .6
    /** Older songs than this weight are not read any more. */
    const val LEAST = .02
    /** Songs from this share of the strongest weight count for the closest likeness. */
    const val CLOSE_SHARE = .3
    /** A skip this strong (or stronger) pulls the energy line in, to at least this far from the mood's energy. */
    const val PULL_FROM = .5
    const val PULL_ROOM = .06
    /** Energy this far over the line is never while anything else is left (tier 2). */
    const val FAR_OVER = .1
    /** The score: likeness to what was skipped counts against a song from here, this much. */
    const val AWAY_FREE = .15
    const val AWAY_WEIGHT = .6

    /* app/sound.js radio with a mood */
    const val MOOD_PULL = .7
    const val PREV_PULL = .3

    /* The phone's wiring (QueuePicks, MoodSession, Freeplay) */
    /** A little chance between close picks, as the desktop's picks use it (radio's `dice`). */
    const val DICE = .12
    /** Freeplay plans this many songs ahead; radio and autoplay re-pick this many of theirs when the mood changes. */
    const val FREE_AHEAD = 3
    const val AHEAD = 10
    /** A shuffled list put in the mood's order: this many of what is left, the rest after them as they were. */
    const val ORDER_AHEAD = 10
    /** Something risky (rule 6): only after this many songs in a row heard through, then this often, never for this many songs after a skipped one. */
    const val PROBE_AFTER = 3
    const val PROBE_CHANCE = .2
    const val PROBE_REST = 8
    /**
     * When leaving a song is a skip (app/upnext.js leftLimit): one you chose yourself within its first [EARLY_S]
     * (or its first half, if shorter; [PICKED_UNKNOWN_S] when its length is unknown), one Still put on before
     * [LET_RUN] of it ([STILL_UNKNOWN_S] when unknown), also after a minute: it was not let run.
     */
    const val EARLY_S = 30.0
    const val PICKED_UNKNOWN_S = 60.0
    const val LET_RUN = 2.0 / 3
    const val STILL_UNKNOWN_S = 90.0
    /** A change in the first half second says nothing, unless it was a press of Next (upnext.js endOf). */
    const val TOO_SOON_S = .5
    /** After a pause of three minutes or more, leaving before this (or the first half of the song) says nothing. */
    const val RESTED_S = 60.0
    const val RESTED_UNKNOWN_S = 120.0
    /** Three skips in a row of songs that did fit the mood: this mood is over (mood.js OVER, docs/signals.md). */
    const val OVER = 3
    /** A skip weaker than this (jumped over, went back) and a probe are not part of a run (mood.js real). */
    const val REAL = .5
    /** The turn to another mood: never more than this over the mood's energy; less alike than this earns nothing more (upnext.js turn). */
    const val TURN_UP = .25
    const val TURN_FLOOR = .05
    /** Two misses in a row: the next pick has no chance in it (upnext.js pickBy). */
    const val NO_DICE = 1e-9
    /** Kept across a restart, at most this many events; sent along to another device (Still Connect), at most this many. */
    const val KEPT = 60
    const val SENT = 20
    /** The skip path's first song, when it streams: this many seconds of it readied ahead, plus room for its tags. */
    const val READY_S = 4.0
    const val READY_ROOM = 256L shl 10
    const val READY_MAX = 1536L shl 10
    /** A press waits at most this long for the skip path of a song that just started (ms). */
    const val WAIT_MS = 400L
}

/**
 * What you want to hear right now (app/mood.js on the phone, line for line; December 2026: a calm stretch
 * somebody had queued by hand ended in an aggressive song, it was skipped, and the next one was just as aggressive).
 * Long term taste says which songs you like; this says which of them fit the moment. It is read from what
 * happened since you started listening, newest last ([Event]): picked (you chose it: a tap, Play next, Add to
 * queue, a radio's seed), heard (Still chose it and you let it play), skipped (you left it early, also a song you
 * like: right now it was the wrong one). Nothing of it is a profile, a label or a setting.
 */
class Mood private constructor(
    val energy: Double?, val hi: Double, val lo: Double,
    private val wanted: List<Weighted>, private val unwanted: List<Weighted>, private val sum: Double, private val top: Double,
) {
    enum class How(val wire: String) {
        Picked("picked"), Heard("heard"), Skipped("skipped");
        companion object { fun of(s: String?): How? = entries.firstOrNull { it.wire == s } }
    }
    /**
     * One song's end in the session. [w]: how strongly it counts (docs/signals.md: 1 as usual, .25 to 1.8, from what
     * was done while it played and how early it was left); [probe]: something risky Still tried (rule 6).
     */
    class Event(val id: String, val how: How, val at: Long, val w: Double = 1.0, val probe: Boolean = false) {
        override fun toString() = "$id:${how.wire}" + (if (w != 1.0) "@$w" else "") + (if (probe) "?" else "")
    }
    private class Weighted(val v: FloatArray, val e: Double?, val w: Double)

    fun near(v: FloatArray): Double {
        if (wanted.isEmpty()) return 0.0
        var mean = 0.0
        var best = -1.0
        for (x in wanted) {
            val d = SoundSpace.dot(v, x.v)
            mean += x.w * d
            if (x.w > MoodNumbers.CLOSE_SHARE * top) best = max(best, d)
        }
        return .5 * mean / sum + .5 * best
    }

    fun away(v: FloatArray): Double {
        var m = 0.0
        for (x in unwanted) m = max(m, x.w * SoundSpace.dot(v, x.v))
        return m
    }

    /** 0 fits, 1 only if nothing fits, 2 never while anything else is left: like what you just skipped. */
    fun tier(t: SoundSpace.Song): Int = tierOf(near(t.v!!), away(t.v!!), t.energy)
    fun score(t: SoundSpace.Song): Double = scoreOf(near(t.v!!), away(t.v!!))
    /** Sounds like what you wanted and has its energy, whatever you skipped before: skipping it says you are done with it (mood.js fits). */
    fun fits(t: SoundSpace.Song): Boolean {
        val e = t.energy
        return near(t.v!!) > MoodNumbers.NEARBY && (energy == null || e == null || (e <= energy + MoodNumbers.UP && e >= energy - MoodNumbers.DOWN))
    }

    /** [tier] and [score] from a song's likeness worked out once ([near], [away]): radio asks for them every step. */
    internal fun tierOf(n: Double, a: Double, e: Double?): Int {
        if (a > MoodNumbers.NEARBY && a > n) return 2
        if (energy != null && e != null && (e > hi || e < lo)) return if (e > hi + MoodNumbers.FAR_OVER) 2 else 1
        return 0
    }
    internal fun scoreOf(n: Double, a: Double): Double = n - MoodNumbers.AWAY_WEIGHT * max(0.0, a - MoodNumbers.AWAY_FREE)


    companion object {
        /** The events of this listening session: since the last pause of [MoodNumbers.SESSION_GAP] (mood.js session). */
        fun session(events: List<Event>, now: Long): List<Event> {
            var i = events.size
            var t = now
            while (i > 0 && t - events[i - 1].at < MoodNumbers.SESSION_GAP) t = events[--i].at
            return events.subList(i, events.size)
        }

        private fun real(e: Event) = e.how == How.Skipped && !e.probe && e.w >= MoodNumbers.REAL

        /** Skips in a row at the end of the events (mood.js searchRun): songs jumped over and probes are not part of it. */
        fun searchRun(events: List<Event>): Int {
            var n = 0
            var i = events.size
            while (i-- > 0 && events[i].how == How.Skipped) if (real(events[i])) n++
            return n
        }

        /**
         * Where the mood last ended because you skipped [MoodNumbers.OVER] songs that fitted it with nothing let run
         * between them: the index of the first of that row, or -1 (mood.js overAt). Songs that did not fit (the loud
         * ones after a calm stretch) never end it: they were wrong for the mood, not the mood for you.
         */
        fun overAt(events: List<Event>, song: (String) -> SoundSpace.Song?): Int {
            var end = events.size
            while (end > 0) {
                var from = end
                var n = 0
                while (from > 0 && events[from - 1].how == How.Skipped) { from--; if (real(events[from])) n++ }
                if (n >= MoodNumbers.OVER) {
                    val m = (if (from > 0) read(events.subList(0, from), song, -1) else null) ?: return -1
                    var fit = 0
                    for (k in from until end) { val e = events[k]; val t = song(e.id); if (real(e) && t?.v != null && m.fits(t)) fit++ }
                    return if (fit >= MoodNumbers.OVER) from else -1
                }
                end = if (from == end) end - 1 else from
            }
            return -1
        }

        /** The mood, or null while nothing says anything about it (mood.js moodOf). [song] gives a song's v and energy. */
        fun of(events: List<Event>, song: (String) -> SoundSpace.Song?): Mood? = read(events, song, overAt(events, song))

        /** [over]: where an earlier mood ended; what was wanted before it counts a quarter (mood.js read). */
        private fun read(events: List<Event>, song: (String) -> SoundSpace.Song?, over: Int): Mood? {
            val wanted = ArrayList<Weighted>()
            val unwanted = ArrayList<Weighted>()
            var w = 1.0
            var own = 0
            var mine = false
            var later = 1.0
            for (i in events.indices.reversed()) {
                val ev = events[i]
                if (i == over - 1) w *= MoodNumbers.BEFORE
                val t = song(ev.id) ?: continue
                val v = t.v ?: continue
                if (ev.how == How.Skipped) { unwanted += Weighted(v, t.energy, later * min(1.0, ev.w)); later *= MoodNumbers.LATER; continue }
                // Two songs by your hand are a direction: what played before them hardly counts any more.
                if (ev.how == How.Picked) { own++; mine = true } else if (mine) { if (own >= 2) w *= MoodNumbers.BEFORE; own = 0; mine = false }
                wanted += Weighted(v, t.energy, w * (if (ev.how == How.Picked) 1.0 else MoodNumbers.HEARD) * ev.w)
                w *= MoodNumbers.FADE
                later *= MoodNumbers.LATER
                if (w < MoodNumbers.LEAST) break
            }
            if (wanted.isEmpty() && unwanted.isEmpty()) return null
            val sum = wanted.sumOf { it.w }
            var top = 0.0
            for (x in wanted) top = max(top, x.w)
            var we = 0.0
            var wsum = 0.0
            for (x in wanted) if (x.e != null) { we += x.w; wsum += x.w * x.e }
            val energy = if (we != 0.0) wsum / we else null
            var hi = if (energy == null) 1.0 else energy + MoodNumbers.UP
            var lo = if (energy == null) 0.0 else energy - MoodNumbers.DOWN
            // Skipped songs over (or under) the mood pull the line in towards it.
            if (energy != null) for (x in unwanted) {
                val e = x.e
                if (e == null || x.w < MoodNumbers.PULL_FROM) continue
                if (e > energy + MoodNumbers.PULL_ROOM) hi = min(hi, max(energy + MoodNumbers.PULL_ROOM, (energy + e) / 2))
                if (e < energy - MoodNumbers.PULL_ROOM) lo = max(lo, min(energy - MoodNumbers.PULL_ROOM, (energy + e) / 2))
            }
            return Mood(energy, hi, lo, wanted, unwanted, sum, top)
        }
    }
}
