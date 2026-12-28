package app.still.music.listen

import app.still.music.listen.Mood.How

/**
 * One path's songs once the mood is known (app/upnext.js pickBy, the part after "nothing known"): pure, so the phone's
 * planner (QueuePicks) and the tests ask the same thing. [lib] is what the radio needs besides the songs.
 */
object MoodPick {
    class Lib(
        val song: (String) -> SoundSpace.Song?,
        val taste: (SoundSpace.Song) -> SoundSpace.Taste?,
        val affinity: Map<String, Double> = emptyMap(),
        val explore: Boolean = false,
        val now: Long = System.currentTimeMillis(),
        /** What your goosebumps moments say here ([Goosebumps.Learned]), and what the last songs were. */
        val learned: Goosebumps.Learned? = null,
        val mix: SoundSpace.Mix = SoundSpace.Mix(),
    ) {
        internal val worth: ((SoundSpace.Song) -> Double)? = learned?.let { l -> { t -> Goosebumps.GAIN * l.gain(t) } }
        /** A song you know: played here before, or liked. */
        fun known(t: SoundSpace.Song) = taste(t).let { it != null && (it.plays > 0 || it.liked) }
    }

    /**
     * [n] songs after [events] from [pool], by [mood], walking on from [seed]. [skip]: never these; [again]: a small
     * library heard through takes songs from earlier in the session again, never these. [safest]: after a skipped probe,
     * a song you know that fits best, with no chance in it; [probe]: its first may be something risky (rule 6), near what
     * you like but off the mood's energy; [leap]: instead, a song that does here what one that gave goosebumps did. Gives the songs and the probe's id (or null).
     *
     * The tree goes on (docs/signals.md): three skipped songs that fitted the mood end it, and the first song is a turn
     * to another sound ([Signals.turn]); after two misses in a row nothing is left to chance.
     */
    fun pick(
        events: List<Mood.Event>, n: Int, mood: Mood, seed: SoundSpace.Song, pool: List<SoundSpace.Song>, lib: Lib,
        skip: Set<String>, again: Set<String>, safest: Boolean, probe: Boolean, random: () -> Double = { Math.random() }, leap: Boolean = false,
    ): Pair<List<String>, String?> {
        if (n <= 0) return emptyList<String>() to null
        val run = Mood.searchRun(events)
        // A mood you are done with (three songs that fitted it, skipped in a row): a turn to another sound.
        if (run >= MoodNumbers.OVER && Mood.overAt(events, lib.song) >= 0) {
            val first = Signals.turn(events, pool.filter { it.id !in skip && it.v != null }, mood, lib.song, lib::known, lib.affinity, random)
            if (first != null) {
                if (n == 1) return listOf(first.id) to null
                val then = events + Mood.Event(first.id, How.Picked, events.last().at)
                val next = Mood.of(then, lib.song) ?: return listOf(first.id) to null
                val rest = pick(then, n - 1, next, first, pool, lib, skip + first.id, again + first.id, safest = false, probe = false, random = random).first
                return (listOf(first.id) + rest) to null
            }
        }
        // Two misses in a row: nothing left to chance until something is let run.
        val dice = if (run >= 2) MoodNumbers.NO_DICE else MoodNumbers.DICE
        val out = ArrayList<String>(n)
        var risky: String? = null
        if (safest) {
            val known = pool.filter { it.id !in skip && it.v != null && mood.tier(it) == 0 && lib.known(it) }
            out += walk(seed, known.ifEmpty { pool }, 1, skip, lib, mood, MoodNumbers.NO_DICE, random)
        } else if (leap && lib.learned != null) {
            val p = Goosebumps.leap(pool.filter { it.id !in skip && it.v != null }, lib, mood, lib.learned, seed, lib.mix, random)
            if (p != null) { out += p.id; if (mood.tier(p) != 0) risky = p.id }
        } else if (probe) {
            val off = pool.filter { it.id !in skip && it.v != null && mood.tier(it) == 1 }
            risky = SoundSpace.radio(seed, off, 1, skip, lib.taste, now = lib.now, affinity = lib.affinity, explore = lib.explore, mix = lib.mix, gain = lib.worth).firstOrNull()?.id
            if (risky != null) out += risky
        }
        out += walk(seed, pool, n - out.size, skip + out, lib, mood, dice, random)
        // A small library heard through: songs from earlier in the session come again rather than nothing.
        if (out.size < n) out += walk(seed, pool, n - out.size, again + out, lib, mood, dice, random)
        return out to risky
    }

    private fun walk(seed: SoundSpace.Song, pool: List<SoundSpace.Song>, n: Int, skip: Set<String>, lib: Lib, mood: Mood, dice: Double, random: () -> Double) =
        if (n <= 0) emptyList()
        else SoundSpace.radio(seed, pool, n, skip, lib.taste, emptyList(), now = lib.now, random = random,
            affinity = lib.affinity, explore = lib.explore, mood = mood, dice = dice, mix = lib.mix, gain = lib.worth).map { it.id }
}
