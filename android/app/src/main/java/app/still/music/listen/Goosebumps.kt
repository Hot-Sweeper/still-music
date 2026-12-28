package app.still.music.listen

import app.still.music.listen.Mood.How
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What a goosebumps moment teaches (app/goosebumps.js on the phone, same names and numbers; docs/shuffle-memory.md): not
 * only "after this song, that song", but where the session stood (its sound and energy, whether it rose, how long it had
 * been so) and what the song that hit did there. Where a session stands alike, songs that do the same are worth more,
 * and now and then one may leave the mood for it.
 */
object Goosebumps {
    /** Songs before the moment that are kept with it. */
    const val PATH = 8
    const val ARC = 6
    const val ARC_FADE = .75
    const val LEAP_FROM = .6
    const val LEAP_CHANCE = .4
    const val GAIN = .2

    /** A moment: the way that led to it, oldest first, and the song that hit. */
    class Moment(val path: List<Mood.Event>, val to: String)

    private fun bell(d: Double, w: Double) = exp(-((d / w) * (d / w)))
    private fun clamp01(x: Double) = max(0.0, min(1.0, x))

    private val STEP = Regex("^[phs]:[A-Za-z0-9_-]{4,64}$")
    private fun short(h: How) = when (h) { How.Picked -> "p"; How.Heard -> "h"; How.Skipped -> "s" }

    /** The way to a moment as it is kept and sent: the last songs before it, oldest first, `h:<id>`. */
    fun pathOf(events: List<Mood.Event>, id: String): List<String> = events.filter { it.id != id }.takeLast(PATH).map { "${short(it.how)}:${it.id}" }
    /** A path from another device: only what is one, else null. */
    fun goodPath(p: List<String>?): List<String>? = p?.filter(STEP::matches)?.takeLast(PATH)?.ifEmpty { null }
    fun eventsOf(path: List<String>): List<Mood.Event> = path.map {
        Mood.Event(it.substring(2), when (it[0]) { 'p' -> How.Picked; 's' -> How.Skipped; else -> How.Heard }, 0)
    }

    class Arc(val v: FloatArray, val level: Double?, val rise: Double, val run: Int)

    /** Where a session stands after [events], or null when nothing let run has a sound. */
    fun arcOf(events: List<Mood.Event>, song: (String) -> SoundSpace.Song?): Arc? {
        val run = ArrayList<SoundSpace.Song>(ARC)
        for (e in events.asReversed()) {
            if (run.size >= ARC) break
            if (e.how == How.Skipped) continue
            song(e.id)?.takeIf { it.v != null }?.let(run::add)
        }
        if (run.isEmpty()) return null
        val v = FloatArray(run[0].v!!.size)
        var w = 1.0
        var we = 0.0
        var level = 0.0
        for (t in run) {
            val tv = t.v!!
            for (i in v.indices) v[i] = (v[i] + w * tv[i]).toFloat()
            t.energy?.let { level += w * it; we += w }
            w *= ARC_FADE
        }
        val n = sqrt(SoundSpace.dot(v, v)).let { if (it == 0.0) 1.0 else it }
        for (i in v.indices) v[i] = (v[i] / n).toFloat()
        if (we == 0.0) return Arc(v, null, 0.0, run.size)
        level /= we
        val e = run.mapNotNull { it.energy }
        val rise = if (e.size > 1) e[0] - e.drop(1).sum() / (e.size - 1) else 0.0
        return Arc(v, level, rise, e.takeWhile { abs(it - level) <= .15 }.size)
    }

    /** How alike two situations are, 0 to 1: the energy first, then the sound, the direction and how long it had been so. */
    fun alike(a: Arc, b: Arc): Double {
        val level = if (a.level == null || b.level == null) .5 else bell(a.level - b.level, .16)
        return level * (.4 + .3 * clamp01(SoundSpace.dot(a.v, b.v) / .6) + .15 * bell(a.rise - b.rise, .2) + .15 * (1 - abs(a.run - b.run) / ARC.toDouble()))
    }

    private class Known(val s: Double, val v: FloatArray, val step: Double?, val turn: Double)

    /** What the moments say here: [fit], how much this stands like the best of them, and [gain], 0 to 1 for a song. */
    class Learned private constructor(val fit: Double, private val here: Arc, private val known: List<Known>) {
        private val kept = HashMap<String, Double>()
        fun gain(t: SoundSpace.Song): Double {
            val v = t.v ?: return 0.0
            return kept.getOrPut(t.id) {
                val e = t.energy
                val step = if (e == null || here.level == null) null else e - here.level
                val turn = SoundSpace.dot(v, here.v)
                var not = 1.0
                for (m in known) {
                    val same = (if (step == null || m.step == null) .5 else bell(step - m.step, .14)) *
                        (.35 * bell(turn - m.turn, .25) + .65 * clamp01(SoundSpace.dot(v, m.v) / .6))
                    not *= 1 - .9 * m.s * same
                }
                1 - not
            }
        }

        companion object {
            /** Null: nothing to say about the next song after [events]. */
            fun of(events: List<Mood.Event>, moments: List<Moment>, song: (String) -> SoundSpace.Song?): Learned? {
                if (moments.isEmpty()) return null
                val here = arcOf(events, song) ?: return null
                val known = ArrayList<Known>()
                var fit = 0.0
                for (m in moments) {
                    val hit = song(m.to) ?: continue
                    val v = hit.v ?: continue
                    val there = arcOf(m.path, song) ?: continue
                    val s = alike(here, there)
                    if (s < .2) continue
                    fit = max(fit, s)
                    val e = hit.energy
                    known += Known(s, v, if (e == null || there.level == null) null else e - there.level, SoundSpace.dot(v, there.v))
                }
                return if (known.isEmpty()) null else Learned(fit, here, known)
            }
        }
    }

    /** The song that best does here what your goosebumps songs did, or null when none comes near it (upnext.js leap). */
    fun leap(pool: List<SoundSpace.Song>, lib: MoodPick.Lib, mood: Mood, learned: Learned, seed: SoundSpace.Song, mix: SoundSpace.Mix, random: () -> Double): SoundSpace.Song? {
        var best: SoundSpace.Song? = null
        var most = .25
        for (t in pool) {
            val v = t.v ?: continue
            val a = mood.away(v)
            if ((a > MoodNumbers.NEARBY && a > mood.near(v)) || SoundSpace.dot(v, seed.v!!) > .93) continue
            val s = learned.gain(t) + .1 * (lib.affinity[t.id] ?: 0.0) - (if (lib.taste(t)?.liked == true && mix.liked >= 3) .15 else 0.0) + (random() - .5) * MoodNumbers.DICE
            if (s > most) { most = s; best = t }
        }
        return best
    }
}
