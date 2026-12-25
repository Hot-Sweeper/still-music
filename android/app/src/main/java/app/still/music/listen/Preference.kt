package app.still.music.listen

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sqrt
import kotlin.math.tanh

/** The same signed profile as app/recommend.js. No preference file or second history. */
object Preference {
    data class Result(val scores: Map<String, Double> = emptyMap(), val picks: List<String> = emptyList())

    fun vote(t: SoundSpace.Taste, includeSkips: Boolean = true): Double =
        (if (t.liked) 2.0 else 0.0) + minOf(2.0, log2(1.0 + t.plays) * .6) -
            if (!includeSkips) 0.0 else minOf(3.0, log2(maxOf(1, t.skips).toDouble())) * t.skips / maxOf(1.0, t.plays.toDouble() + t.skips)

    private val artistSeparator = Regex("""[,;&]|\bfeat\.?|\bft\.""")
    fun artistNames(artist: String): List<String> =
        artist.lowercase().split(artistSeparator).map { it.trim() }.filter { it.isNotEmpty() }

    fun artistLean(sum: Double) = .12 * tanh(sum / 4)

    fun fresh(t: SoundSpace.Taste) = !t.liked && t.plays == 0 && t.skips == 0

    fun rank(songs: List<SoundSpace.Song>, previewsOnly: Boolean = false, taste: (SoundSpace.Song) -> SoundSpace.Taste): Result =
        rankBy(songs, previewsOnly) { taste(it).let { t -> Signal(vote(t), fresh(t)) } }

    /** A song's vote as it is sent and ranked (app/for-you.js rows): [weight] within ±4, [fresh] never heard or rated here. */
    class Signal(val weight: Double, val fresh: Boolean)

    // Same bounded audio references as recommend.js. Labels play no part in ranking.
    private class Reference(val id: String, val v: FloatArray, val strength: Double)
    private fun references(votes: List<Reference>, limit: Int): List<Reference> {
        val chosen = mutableListOf<Reference>()
        for (vote in votes.sortedWith(compareByDescending<Reference> { it.strength }.thenBy { it.id })) {
            if (SoundSpace.dot(vote.v, vote.v) < .5 || chosen.any { SoundSpace.dot(it.v, vote.v) > .65 }) continue
            chosen.add(vote)
            if (chosen.size == limit) break
        }
        return chosen
    }

    private fun closest(v: FloatArray, refs: List<Reference>): Double {
        var best = 0.0
        for (x in refs) best = maxOf(best, SoundSpace.dot(v, x.v) * minOf(1.0, x.strength / 2))
        return best
    }

    /** [rank] with each song's vote given whole (the listening profile's weight on top of likes, plays and skips). */
    fun rankBy(songs: List<SoundSpace.Song>, previewsOnly: Boolean = false,
               interest: Map<String, Double> = emptyMap(), signal: (SoundSpace.Song) -> Signal): Result {
        val sum = DoubleArray(songs.firstNotNullOfOrNull { it.v?.size } ?: return Result())
        val artists = mutableMapOf<String, Double>()
        val fresh = mutableSetOf<String>()
        val liked = mutableListOf<Reference>()
        val skipped = mutableListOf<Reference>()
        var positive = false
        for (song in songs) {
            val v = song.v ?: continue
            if (v.size != sum.size) continue
            val t = signal(song)
            if (t.fresh && (!previewsOnly || song.id.startsWith("preview:"))) fresh.add(song.id)
            val w = t.weight
            if (w == 0.0) continue
            if (w > 0) positive = true
            if (w >= 1.0) liked.add(Reference(song.id, v, w))
            if (w <= -1.0) skipped.add(Reference(song.id, v, -w))
            for (i in v.indices) sum[i] += v[i] * w
            for (name in artistNames(song.artist)) artists[name] = (artists[name] ?: 0.0) + w
        }
        val norm = sqrt(sum.sumOf { it * it })
        val seeds = references(liked, 8)
        val avoid = references(skipped, 4)
        if (!positive || (seeds.size < 2 && norm <= 1e-8)) return Result()
        val scores = mutableMapOf<String, Double>()
        val pool = mutableListOf<SoundSpace.Song>()
        for (song in songs) {
            val v = song.v ?: continue
            if (v.size != sum.size) continue
            var dot = 0.0
            for (i in v.indices) dot += sum[i] * v[i]
            val overall = if (norm > 1e-8) dot / norm else 0.0
            var similarity = overall
            if (seeds.size >= 2) {
                val match = closest(v, seeds)
                if (match > .25) similarity = maxOf(overall, .75 * match + .25 * overall - .7 * closest(v, avoid))
            }
            // Every credit gets the full vote. Only the strongest signed lean applies to a song.
            var lean = 0.0
            for (name in artistNames(song.artist)) {
                val a = artistLean((artists[name] ?: 0.0) + (interest[name] ?: 0.0))
                if (abs(a) > abs(lean)) lean = a
            }
            val score = similarity + lean
            if (!score.isFinite()) continue
            scores[song.id] = score
            if (song.id in fresh && similarity > .02) pool.add(song)
        }
        val counts = mutableMapOf<String, Int>()
        val picks = pool.sortedByDescending { scores[it.id] }.filter {
            val key = it.artist.trim().lowercase()
            val n = counts[key] ?: 0
            counts[key] = n + 1
            key.isEmpty() || n < 2
        }.take(12).map { it.id }
        return Result(scores, picks)
    }
}
