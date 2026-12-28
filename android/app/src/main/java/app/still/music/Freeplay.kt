package app.still.music

import app.still.music.listen.Goosebumps
import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.MoodNumbers
import app.still.music.listen.Signals
import app.still.music.listen.SoundSpace
import kotlin.math.log2

/** app/freeplay.js: the first songs of a session nothing is known about yet. Then the mood picks (QueuePicks), a few songs ahead. */
object Freeplay {
    data class Pick(val id: String, val artist: String, val vector: FloatArray?, val affinity: Double,
                    val liked: Boolean, val plays: Int, val tired: Long = 0)

    fun choose(tracks: List<Pick>, history: List<String>, count: Int, away: Set<String>,
               explore: Boolean = false, now: Long = System.currentTimeMillis(), random: () -> Double = { Math.random() }): List<String> {
        val recent = history.distinct().take(minOf(40, (tracks.size * .7).toInt())).toSet()
        val found = ArrayList<String>()
        val byId = tracks.associateBy { it.id }
        var last = history.firstOrNull()?.let(byId::get)
        repeat(count) {
            val prev = last
            val pool = tracks.filter { it.id != prev?.id && it.id !in found }
            val willing = pool.filterNot { it.id in away }
            if (willing.isEmpty() && found.isNotEmpty()) return found
            val choices = willing.ifEmpty { pool }
            val available = choices.filter { it.id !in recent }.ifEmpty { choices }
            // Count the last ten plays across batches, including repeats, newest first.
            val window = (found.asReversed().asSequence() + history.asSequence()).take(10).toList()
            val roomLiked = SoundSpace.likedRoom(window.count { byId[it]?.liked == true }, window.size, explore)
            val likedScore = if (roomLiked) .25 else -.4
            val best = available.maxByOrNull { t ->
                val a = prev?.vector
                val b = t.vector
                val fit = if (a != null && b != null && a.size == b.size && prev.id !in away) SoundSpace.dot(a, b) else 0.0
                val novelty = when {
                    !explore -> 0.0
                    t.plays == 0 && !t.liked -> .35
                    t.plays >= 3 -> -.2
                    else -> 0.0
                }
                .65 * t.affinity + .4 * fit + (if (t.liked) likedScore else 0.0) + .05 * minOf(3.0, log2(1.0 + t.plays)) -
                    (if (!prev?.artist.isNullOrEmpty() && prev.artist == t.artist) .35 else 0.0) -
                    .6 * SoundSpace.tiredFor(t.tired, now) + novelty + random() * .45
            } ?: return found
            found.add(best.id)
            last = best
        }
        return found
    }

    /** The songs Freeplay may play now: kept, not hidden by Less like this, and here or reachable at home. */
    fun eligible(snap: Snapshot): List<Track> {
        val blocked = Profile.core.blockedIds()
        val connected = Sync.connected
        return snap.shown.filter { t -> !t.preview && t.id !in blocked && (connected || Mirror.localFile(t.id, t.ext) != null) }
    }

    /**
     * Called off the main thread. No network lookup and no learning switch changed. Once anything is known about this
     * session (MoodSession: what you picked, heard and skipped), the songs come from the mood (docs/mood.md, rule 1);
     * this scoring only starts a session nothing is known about.
     */
    fun batch(snap: Snapshot, tail: List<String> = emptyList()): List<String> {
        val space = Listening.space
        val allowed = eligible(snap)
        val count = if (tail.isEmpty()) 4 else 3
        val own = MoodSession.now()
        // A start with nothing known about the moment: an earlier session at this hour says how to begin (only with
        // Learn what I like on: it reads the listening profile). Without one, the old scoring below, as before.
        if (tail.isEmpty()) MoodSession.opening = if (own.isNotEmpty()) emptyList()
            else Signals.openingOf(Profile.core.ends(), Profile.clock()).filter { space.byId[it.id]?.v != null && snap.byId[it.id] != null }
        val events = MoodSession.freeplayEvents(own)
        val mood = Mood.of(events) { space.byId[it] }
        if (mood != null) {
            val seed = events.lastOrNull { it.how != Mood.How.Skipped && space.byId[it.id]?.v != null }?.let { space.byId[it.id] }
                ?: events.lastOrNull { space.byId[it.id]?.v != null }?.let { space.byId[it.id] }
            val ok = allowed.mapTo(HashSet()) { it.id }
            val pool = space.songs.filter { it.v != null && it.id in ok }
            if (seed != null && pool.isNotEmpty()) {
                val keep = (tail.takeLast(40) + snap.history.take(20) + events.map { it.id }).toSet()
                // The shares count what ran and what already waits, so three new songs at a time do not start them over.
                val waiting = tail.toSet()
                val last = (events.map { it.id }.filter { it !in waiting } + tail).mapNotNull { space.byId[it] }
                val ids = Stats.moodRadio(snap, pool, seed, mood, count, keep, MoodNumbers.DICE,
                    mix = SoundSpace.mixOf(last, Stats.tasteOf(snap)), learned = Goosebumps.Learned.of(events, ShuffleMemory.moments()) { space.byId[it] })
                if (ids.isNotEmpty()) return ids
            }
        }
        val scores = Recommendations.result.scores
        val tracks = allowed.map { t ->
            val liked = t.id in snap.liked
            val taste = Stats.taste(t.id, liked)
            Pick(t.id, t.artist, space.byId[t.id]?.v, scores[t.id] ?: 0.0, liked, taste.plays, taste.tired)
        }
        if (tail.isEmpty() && tracks.size == 1) return listOf(tracks.single().id)
        return choose(tracks, tail.asReversed() + snap.history, count, Stats.avoidIds(), explore = Stats.exploring, now = Profile.clock())
    }
}
