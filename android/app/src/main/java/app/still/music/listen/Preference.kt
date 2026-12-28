package app.still.music.listen

import app.still.music.SongMatch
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

    /**
     * How many songs a row of suggestions is given: Home's row runs on past the window's edge, and the widest
     * tablet shows about sixteen tiles (148 dp and a 14 dp gap); the rest is room for songs that drop out
     * (archived, shown less).
     */
    const val PICKS = 24

    /** A song as [pickSongs] sees it; an empty title is never taken for another song's version. */
    class Pick(val id: String, val title: String, val artist: String?)

    /**
     * app/recommend.js pickSongs: the best songs in their order, one version of each song, none that is only
     * another version of a song you know ([known]), two by one artist. A small library has not enough of those
     * for a full row: then an artist may come more often, and at the very end another version of a known song.
     * Never one song twice.
     */
    fun pickSongs(ranked: List<Pick>, known: List<Pick> = emptyList(), n: Int = PICKS): List<String> {
        val heard = SongMatch.songsSeen(known.filter { it.title.isNotEmpty() }, { it.title }, { it.artist })
        val seen = SongMatch.Seen()
        val counts = HashMap<String, Int>()
        val picks = ArrayList<String>()
        val taken = HashSet<String>()
        for ((cap, again) in listOf(2 to false, 4 to false, Int.MAX_VALUE to false, Int.MAX_VALUE to true)) {
            for (t in ranked) {
                if (picks.size >= n) return picks
                val artist = t.artist?.trim()?.lowercase().orEmpty()
                val by = counts[artist] ?: 0
                if (t.id in taken || (artist.isNotEmpty() && by >= cap)) continue
                if (t.title.isNotEmpty() && (seen.has(t.title, t.artist) || (!again && heard.has(t.title, t.artist)))) continue
                if (t.title.isNotEmpty()) seen.add(t.title, t.artist)
                taken += t.id
                counts[artist] = by + 1
                picks += t.id
            }
        }
        return picks
    }

    /** [rank] with each song's vote given whole (the listening profile's weight on top of likes, plays and skips). */
    fun rankBy(songs: List<SoundSpace.Song>, previewsOnly: Boolean = false,
               interest: Map<String, Double> = emptyMap(), signal: (SoundSpace.Song) -> Signal): Result {
        val sum = DoubleArray(songs.firstNotNullOfOrNull { it.v?.size } ?: return Result())
        val artists = mutableMapOf<String, Double>()
        val fresh = mutableSetOf<String>()
        val known = mutableListOf<SoundSpace.Song>()
        val liked = mutableListOf<Reference>()
        val skipped = mutableListOf<Reference>()
        var positive = false
        for (song in songs) {
            val t = signal(song)
            // A song you know, sound or not: its other versions come last (pickSongs).
            if (!t.fresh && t.weight != 0.0) known.add(song)
            val v = song.v ?: continue
            if (v.size != sum.size) continue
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
        val picks = pickSongs(pool.sortedByDescending { scores[it.id] }.map { Pick(it.id, it.title, it.artist) }, known.map { Pick(it.id, it.title, it.artist) })
        return Result(scores, picks)
    }
}
