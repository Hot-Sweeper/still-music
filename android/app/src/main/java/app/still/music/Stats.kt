package app.still.music

import app.still.music.listen.Goosebumps
import app.still.music.listen.ListenMeter
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile.Companion.DAY
import app.still.music.listen.SoundSpace
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.min

/**
 * How each song is listened to on this phone (app.js STATS): plays, skips, when it last played.
 * A song heard past half (or a minute) is a play; one left within its first 30 s (or first half,
 * if shorter) is a skip, counted by the time actually heard (Profile's meter), never after a save
 * or a seek, or when left with Previous. Kept whether or not "Learn what I like" is on. Radio uses it, and songs skipped this session steer the rest of a radio
 * away from them. Kept per device (files/stats.json), as on the desktop; only counts and derived votes sync when learning is enabled.
 */
object Stats {
    private val file get() = File(StillMusicApp.instance.filesDir, "stats.json")
    /** id to [plays, skips, last played ms]. */
    private val all by lazy { load(file, 3) }
    /** Local like stats, separate so older versions still understand stats.json. id to [at, count]. */
    private val tiredFile get() = File(StillMusicApp.instance.filesDir, "tired.json")
    private val tired by lazy { load(tiredFile, 2) }
    private val lock = Any()

    /** Songs skipped this session, oldest first (app.js S.skipped). */
    private val skipped = ArrayList<Pair<String, Long>>()

    /** The radio playing here: its seed, the first song of the queue. Null for any other queue. */
    @Volatile var radioSeed: String? = null

    private fun load(file: File, width: Int): HashMap<String, LongArray> = runCatching {
        val o = JSONObject(file.readText())
        HashMap<String, LongArray>().apply {
            for (k in o.keys()) o.optJSONArray(k)?.let { a -> put(k, LongArray(width) { a.optLong(it) }) }
        }
    }.getOrElse { HashMap() }

    private val saver = android.os.Handler(android.os.HandlerThread("stats").apply { priority = Thread.MIN_PRIORITY; start() }.looper)
    private fun save(file: File, rows: Map<String, LongArray>) {
        val text = synchronized(lock) { JSONObject().apply { for ((k, v) in rows) put(k, JSONArray(v.toList())) }.toString() }
        runCatching { File(file.path + ".tmp").apply { writeText(text); renameTo(file) } }
    }

    private val saveLater = Runnable { save(file, all) }
    private val saveRests = Runnable { save(tiredFile, tired) }

    /** When each song last played on this phone, from before the shared memory too (ShuffleMemory.playedTimes). */
    fun lastPlayed(): Map<String, Long> = synchronized(lock) {
        HashMap<String, Long>(all.size).apply { for ((id, st) in all) if (st[2] > 0) put(id, st[2]) }
    }

    fun taste(id: String, liked: Boolean, listed: Boolean = false): SoundSpace.Taste = synchronized(lock) {
        val st = all[id]
        SoundSpace.Taste((st?.get(0) ?: 0).toInt(), (st?.get(1) ?: 0).toInt(), st?.get(2) ?: 0L,
            liked, tired[id]?.get(0) ?: 0L, listed)
    }

    // Only the most recent known skip is needed to detect a pair. This session never leaves memory.
    private var lastKnown: Long? = null
    @Volatile private var exploreUntil = 0L
    val exploring get() = Profile.clock() < exploreUntil

    fun endExploring() = synchronized(lock) {
        lastKnown = null
        exploreUntil = 0L
    }

    /**
     * Two known songs skipped within ten minutes mean you look for something new, but only when both fitted the mood
     * ([fits], MoodSession.fits): a known song that did not fit was skipped because it was wrong right now, not
     * because you know it (docs/mood.md, rule 3). It still rests; it just does not count towards exploring.
     */
    private fun knownSkip(now: Long, fits: Boolean) {
        if (!fits) return
        if (lastKnown?.let { now - it < 10 * 60_000L } == true) exploreUntil = now + 30 * 60_000L
        lastKnown = now
    }

    /**
     * The walk with the mood (docs/mood.md): the same local signals, through the mood ([SoundSpace.radio] `mood`); the
     * session's skips speak through the mood's own "away", so no `avoid` here. [pool]: the songs it may pick from. [mix]
     * and [learned]: what the last songs were and what your goosebumps moments say here, for songs Still chooses.
     */
    fun moodRadio(snap: Snapshot, pool: List<SoundSpace.Song>, from: SoundSpace.Song, mood: app.still.music.listen.Mood, count: Int,
                  keep: Set<String>, dice: Double, random: () -> Double = { Math.random() },
                  mix: SoundSpace.Mix = SoundSpace.Mix(), learned: Goosebumps.Learned? = null): List<String> =
        SoundSpace.radio(from, pool, count, keep, tasteOf(snap), emptyList(), now = Profile.clock(), random = random,
            affinity = Recommendations.result.scores, explore = exploring, mood = mood, dice = dice, mix = mix,
            gain = learned?.let { l -> { t -> Goosebumps.GAIN * l.gain(t) } }).map { it.id }

    /** A walk without the mood over [pool] (a probe's: songs just off the mood's energy), with the same local signals. */
    fun plainRadio(snap: Snapshot, pool: List<SoundSpace.Song>, from: SoundSpace.Song, count: Int, keep: Set<String>): List<String> =
        SoundSpace.radio(from, pool, count, keep, tasteOf(snap), emptyList(), now = Profile.clock(),
            affinity = Recommendations.result.scores, explore = exploring).map { it.id }

    /** Starting a radio, steering it and continuing a queue all use the same local signals. */
    fun radio(space: Listening.Space, snap: Snapshot, from: SoundSpace.Song, count: Int, keep: Set<String>): List<String> =
        SoundSpace.radio(from, space.songs, count, keep, tasteOf(snap), avoid(space), now = Profile.clock(),
            affinity = Recommendations.result.scores, explore = exploring).map { it.id }.filter { it in snap.byId }

    /** radioOpts: this device's taste, and the last eight songs skipped this session. */
    fun tasteOf(lib: Snapshot): (SoundSpace.Song) -> SoundSpace.Taste = { t -> taste(t.id, t.id in lib.liked, t.id in lib.listed) }
    fun avoid(space: Listening.Space): List<SoundSpace.Song> = avoidIds().mapNotNull { space.byId[it] }
    fun avoidIds(): Set<String> = synchronized(lock) {
        val now = Profile.clock()
        skipped.filter { now - it.second in 0 until 1_800_000L }
    }.map { it.first }.toSet()

    internal fun playThreshold(duration: Double) = min(60.0, (if (duration > 0) duration else 120.0) * .5)

    enum class Result { Neutral, Known, Skip }

    /**
     * The long term count: only a real skip adds a negative vote and steers radio away, a known song skipped early rests,
     * three such skips count as one. A full listen ends a rest. What fits right now is the mood's (MoodSession), which
     * counts every early skip, these too.
     */
    fun count(h: ListenMeter.Heard, duration: Double, liked: Boolean, fits: Boolean = true, back: Boolean = false): Result {
        if (h.failed || h.seconds <= .5) return Result.Neutral
        val now = Profile.clock()
        val earlyLimit = min(30.0, (if (duration > 0) duration else 60.0) * .5)
        val result = synchronized(lock) {
            if (h.chosen && h.seconds >= earlyLimit) skipped.clear()
            val st = all.getOrPut(h.id) { LongArray(3) }
            val rest = tired[h.id]
            val result = when {
                h.seconds >= playThreshold(duration) -> {
                    st[0]++
                    st[2] = now
                    Result.Neutral
                }
                // Left with Previous: you wanted the song before, no early skip in the long run (docs/signals.md).
                h.saved || h.sought || back || h.seconds >= earlyLimit -> return Result.Neutral
                else -> {
                    val known = liked || st[0] >= 3 || (st[0] >= 1 && now - st[2] < 3 * DAY)
                    val times = if (rest != null && now - rest[0] < 30 * DAY) rest[1] + 1 else 1L
                    if (known && times < 3) {
                        tired[h.id] = longArrayOf(now, times)
                        knownSkip(now, fits)
                        Result.Known
                    } else {
                        st[1]++
                        skipped += h.id to now
                        if (skipped.size > 8) skipped.removeAt(0)
                        Result.Skip
                    }
                }
            }
            if (result != Result.Known) tired.remove(h.id)
            if (rest != null || result == Result.Known) {
                saver.removeCallbacks(saveRests)
                saver.post(saveRests)
            }
            result
        }
        if (result != Result.Known) {
            if (Recommendations.enabled) SharedProfile.changed()
            saver.removeCallbacks(saveLater)
            saver.postDelayed(saveLater, 2000)
        }
        return result
    }
}
