package app.still.music.listen

import app.still.kit.*
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * app/sound.js on the phone, line for line: what the library sounds like,
 * from each song's three vectors (clap, eg, name). Similar songs, radio,
 * mixes, the vibe words and search by description all come from here, with
 * the same numbers as the desktop: Float32 where sound.js keeps Float32Array,
 * double where it does plain JavaScript arithmetic.
 */
object SoundSpace {
    /** sound.js VIBES: words a sound can be described with. */
    val VIBES = listOf(
        "wistful", "tender", "restless", "dreamy", "weightless", "hazy",
        "intimate", "lonely", "nostalgic", "bittersweet", "melancholic", "serene",
        "hopeful", "playful", "joyful", "radiant", "euphoric", "carefree",
        "warm", "brooding", "tense", "ominous", "mysterious", "fierce",
        "frantic", "defiant", "exhilarating", "hypnotic", "triumphant", "yearning",
        "tranquil", "suspended",
    )
    fun clapPrompt(v: String) = "This music feels $v."
    fun gemmaPrompt(v: String) = "Music that feels $v."
    /** What the vibe vectors were made from: when the words change, they are made again. */
    val SIGNATURE: String get() = VIBES.joinToString("\n") { "${clapPrompt(it)}|${gemmaPrompt(it)}" }

    /** The words as vectors: CLAP text and EmbeddingGemma 2 queries, one per VIBES word. */
    class Words(val clap: List<FloatArray>, val eg: List<FloatArray>)

    /** How a song moves (chain.js feelOf, measured on the computer, home's `feel`): tempo, beat grid, how clear the beat is, how hard and often the hits come, how bright. */
    class Feel(val v: Int, val bpm: Double, val beat: Double, val pulse: Double?, val punch: Double?, val bright: Double?) {
        companion object {
            /** From home's JSON; null without a tempo (sound.js: `t.feel?.bpm`). */
            fun of(o: org.json.JSONObject?): Feel? {
                o ?: return null
                fun num(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { it.isFinite() } else null
                val bpm = num("bpm")?.takeIf { it != 0.0 } ?: return null
                return Feel(o.optInt("v"), bpm, num("beat") ?: 0.0, num("pulse"), num("punch"), num("bright"))
            }
        }
    }

    /**
     * A song as sound: its id and vectors; v and z are filled by prepare, energy by prepareFeel.
     * Artist, title, loudness and feel are what radio needs besides the sound.
     */
    class Song(
        val id: String, val clap: FloatArray?, val eg: FloatArray?, val name: FloatArray?,
        val artist: String = "", val title: String = "", val loud: Double? = null, val feel: Feel? = null,
    ) {
        var v: FloatArray? = null; internal set
        var z: FloatArray? = null; internal set
        /** 0 calm to 1 intense, this song's place in the library (prepareFeel); null without a feel. */
        var energy: Double? = null; internal set
        /** songKey and firstArtist, worked out once: a radio asks for them tens of thousands of times. */
        internal val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) { "${firstArtist(artist)}|${app.still.music.SongMatch.songName(title)}" }
        internal val first: String by lazy(LazyThreadSafetyMode.PUBLICATION) { firstArtist(artist) }
        /** Its name whatever its version (sound.js songName), for [SAME_SOUND]. */
        internal val plainTitle: String by lazy(LazyThreadSafetyMode.PUBLICATION) { app.still.music.SongMatch.songName(title) }
    }

    fun dot(a: FloatArray, b: FloatArray): Double { var s = 0.0; for (i in a.indices) s += a[i].toDouble() * b[i]; return s }
    private fun normalize(v: FloatArray): FloatArray { val n = sqrt(dot(v, v)).takeIf { it != 0.0 } ?: 1.0; return FloatArray(v.size) { (v[it] / n).toFloat() } }
    private fun mean(vs: List<FloatArray>): FloatArray { val m = FloatArray(vs[0].size); for (v in vs) for (i in m.indices) m[i] = (m[i] + v[i].toDouble() / vs.size).toFloat(); return m }

    /** Removes what all songs share, joins both models into v, scores every song against every word (z). */
    fun prepare(tracks: List<Song>, words: Words?) {
        val heard = tracks.filter { it.clap != null && it.eg != null }
        if (heard.isEmpty()) return
        val mc = mean(heard.map { it.clap!! }); val me = mean(heard.map { it.eg!! })
        val k = sqrt(0.5)
        for (t in heard) {
            val c = normalize(FloatArray(t.clap!!.size) { (t.clap[it] - mc[it]) })
            val e = normalize(FloatArray(t.eg!!.size) { (t.eg[it] - me[it]) })
            t.v = FloatArray(c.size + e.size) { if (it < c.size) (c[it] * k).toFloat() else (e[it - c.size] * k).toFloat() }
        }
        if (words == null || words.clap.size != VIBES.size || words.eg.size != VIBES.size) { heard.forEach { it.z = null }; return }
        val raw = heard.map { t -> DoubleArray(VIBES.size) { j -> 0.5 * dot(t.clap!!, words.clap[j]) + 0.5 * dot(t.eg!!, words.eg[j]) } }
        for (j in VIBES.indices) {
            val m = raw.sumOf { it[j] } / raw.size
            val sd = sqrt(raw.sumOf { (it[j] - m) * (it[j] - m) } / raw.size).takeIf { it != 0.0 } ?: 1.0
            raw.forEach { it[j] = (it[j] - m) / sd }
        }
        heard.forEachIndexed { i, t -> t.z = FloatArray(VIBES.size) { raw[i][it].toFloat() } }
    }

    /** Two files of the same recording (an mp3 and a wav, a re-render). */
    private fun sameSong(a: Song, b: Song) = dot(a.v!!, b.v!!) > 0.93

    /** Closest songs, without near duplicates and other versions of one song. */
    fun similar(seed0: Song?, tracks: List<Song>, n: Int = 6): List<Song> {
        val seed = seed0 ?: return emptyList()
        val sv = seed.v ?: return emptyList()
        val ranked = tracks.filter { it.id != seed.id && it.v != null }.map { it to dot(sv, it.v!!) }.sortedByDescending { it.second }
        val out = ArrayList<Song>()
        val seen = app.still.music.SongMatch.Seen().apply { add(seed.title, seed.artist) }
        for ((t) in ranked) {
            if (seen.has(t.title, t.artist) || sameSong(t, seed) || out.any { sameSong(it, t) }) continue
            out += t
            seen.add(t.title, t.artist)
            if (out.size >= n) break
        }
        return out
    }

    /* How a song moves, against the library (sound.js prepareFeel): energy is the song's place among all
       songs in loudness, how hard and often its hits come, how bright it is, its tempo and how clear its beat is. */
    private fun foldTempo(b0: Double?): Double { var b = b0 ?: return 120.0; if (b == 0.0) return 120.0; while (b < 85) b *= 2; while (b > 170) b /= 2; return b }

    fun prepareFeel(tracks: List<Song>) {
        val list = tracks.filter { it.feel != null }
        if (list.size < 2) return
        // Float32Array ranks, as in sound.js; the sort is stable there too, so ties keep the library's order.
        fun rank(f: (Song) -> Double?): FloatArray {
            val order = list.indices.map { (f(list[it]) ?: 0.0) to it }.sortedWith(compareBy { it.first })
            val r = FloatArray(list.size)
            order.forEachIndexed { k, (_, i) -> r[i] = (k.toDouble() / (list.size - 1)).toFloat() }
            return r
        }
        val loud = rank { it.loud }; val punch = rank { it.feel!!.punch }; val bright = rank { it.feel!!.bright }
        val tempo = rank { foldTempo(it.feel!!.bpm) }; val pulse = rank { it.feel!!.pulse }
        list.forEachIndexed { i, t -> t.energy = .3 * loud[i] + .3 * punch[i] + .15 * bright[i] + .15 * tempo[i] + .1 * pulse[i] }
    }

    /** How far apart two tempos are, in octaves; half and double time count as the same. */
    fun tempoGap(a: Feel?, b: Feel?): Double {
        if (a == null || b == null) return Double.POSITIVE_INFINITY
        var r = a.bpm / b.bpm
        while (r > SQRT2) r /= 2
        while (r < SQRT1_2) r *= 2
        return abs(log2(r))
    }
    private val SQRT2 = sqrt(2.0)
    private val SQRT1_2 = sqrt(0.5)

    /** sound.js firstArtist: the first name, folded. */
    fun firstArtist(a: String?): String = app.still.music.Match.firstArtist(a)
    /** One song whatever its version: "Limousine" and "Limousine (Slowed)" are one. */
    fun songKey(t: Song) = t.key

    /** How this device listens to a song (app.js taste): plays, skips, when it last played (ms), liked, in a playlist of yours. */
    class Taste(val plays: Int, val skips: Int, val last: Long, val liked: Boolean, val tired: Long = 0, val listed: Boolean = false)

    /** What a song is to you (sound.js kindOf): never heard here, an old gem (yours, not liked, long not heard), liked or known. */
    enum class Kind { New, Gem, Liked, Known }
    private const val NEW_SHARE = .3
    private const val GEM_SHARE = .2
    private const val GEM_REST = 21 * 86_400_000L
    /** What a new song or an old gem is worth while its share is not reached. */
    private const val WANT = .12
    internal fun kindOf(me: Taste?, now: Long): Kind = when {
        me?.liked == true -> Kind.Liked
        me != null && (me.listed || me.plays > 0) -> if (now - me.last > GEM_REST) Kind.Gem else Kind.Known
        else -> Kind.New
    }
    /** What the songs before were, so the shares hold over a session and not only within one plan. */
    class Mix(val n: Int = 0, val liked: Int = 0, val new: Int = 0, val gem: Int = 0)
    /** The last ten of [songs], newest last (sound.js mixOf): taste tells it after they played, so one played once was new. */
    internal fun mixOf(songs: List<Song>, taste: (Song) -> Taste?): Mix {
        val kinds = songs.takeLast(10).map { t ->
            val me = taste(t)
            if (me?.liked == true) Kind.Liked else if ((me?.plays ?: 0) > 1) Kind.Known else if (me?.listed == true) Kind.Gem else Kind.New
        }
        return Mix(kinds.size, kinds.count { it == Kind.Liked }, kinds.count { it == Kind.New }, kinds.count { it == Kind.Gem })
    }

    // Liked songs help shape the profile. After about three in ten picks they need a far better fit to win.
    private const val LIKED_SHARE = .3
    private const val EXPLORE_LIKED = .15
    internal fun likedRoom(liked: Int, picked: Int, explore: Boolean = false): Boolean {
        val share = if (explore) EXPLORE_LIKED else LIKED_SHARE
        return liked < max(1, ((picked + 1) * share).roundToInt())
    }

    /** The rest affects just this song. It fades linearly over a week. */
    internal fun tiredFor(tired: Long, now: Long) =
        if (tired == 0L) 0.0 else max(0.0, 1 - (now - tired) / (7 * 864e5))

    /**
     * A walk through the library that starts near the seed and keeps moving (sound.js radio), built from
     * what listening research says feels good:
     *  - Continuity: each song sounds like the seed and the one before it; the seed's pull fades (4 % a song).
     *  - Small steps (the iso principle): energy follows a path from the seed's over six songs to the seed's
     *    energy nudged by the hour; neighbours rarely differ by more than 0.15; tempos that fit are preferred.
     *  - Familiar with some new: three in ten never heard here, two in ten old gems ([kindOf]); a song heard today or in
     *    the last days waits; songs skipped early often come less, liked ones a little more up to [LIKED_SHARE]. [mix]
     *    says what the last songs were, so these shares hold over a session (mostly only a plan's first song ever plays).
     *  - Variety: no other version of a song already in, the same artist not within two songs, and away from
     *    what was skipped this session.
     * `taste` gives how this device listens to a song, `avoid` the songs skipped this session.
     * With a [mood] (Mood.of, app/mood.js) the walk fits what you want to hear right now: the mood's energy is the goal
     * from the first song on, a song like what you just skipped never comes while anything else is left, and the
     * likeness to the mood leads (.7) over the song before (.3). [dice]: the chance between close picks (.03 without).
     */
    /** Likeness from which two songs of one title by different names are one song (sound.js SAME_SOUND). */
    const val SAME_SOUND = .6

    fun radio(
        seed0: Song?, tracks: List<Song>, n: Int = 30, skip: Set<String> = emptySet(),
        taste: (Song) -> Taste? = { null }, avoid: List<Song> = emptyList(),
        hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
        now: Long = System.currentTimeMillis(), random: () -> Double = { Math.random() },
        affinity: Map<String, Double> = emptyMap(), explore: Boolean = false,
        mood: Mood? = null, dice: Double? = null, mix: Mix = Mix(), gain: ((Song) -> Double)? = null,
    ): List<Song> {
        val seed = seed0 ?: return emptyList()
        val sv = seed.v ?: return emptyList()
        val pool = tracks.filter { it.v != null && it.id != seed.id && it.id !in skip }.toMutableList()
        val away = avoid.filter { it.v != null }
        // What does not change along the walk, worked out once per song (the same numbers sound.js gets each time):
        // likeness to the seed, the names' likeness, and the pushes away from this session's skips, kept in order.
        val toSeed = pool.mapTo(ArrayList(pool.size)) { dot(it.v!!, sv) }
        val byName = pool.mapTo(ArrayList(pool.size)) { if (it.name != null && seed.name != null) .06 * dot(it.name, seed.name) else null }
        val pushes = pool.mapTo(ArrayList(pool.size)) { t -> DoubleArray(away.size) { .25 * max(0.0, dot(t.v!!, away[it].v!!) - .35) } }
        // The mood's word on each song does not change along the walk either: its tier and score, from one likeness each.
        val tiers = ArrayList<Int>(if (mood != null) pool.size else 0)
        val fits = ArrayList<Double>(if (mood != null) pool.size else 0)
        if (mood != null) for (t in pool) { val n = mood.near(t.v!!); val a = mood.away(t.v!!); tiers += mood.tierOf(n, a, t.energy); fits += mood.scoreOf(n, a) }
        val noise = dice?.takeIf { it != 0.0 } ?: .03
        val clock = if (hour >= 23 || hour < 6) -.12 else if (hour < 9) -.05 else if (hour in 13..18) .04 else 0.0
        val goal = if (mood != null) mood.energy else seed.energy?.let { (it + clock).coerceIn(.05, .95) }
        val songs = hashSetOf(songKey(seed)); val artists = arrayListOf(seed.first)
        // The same title by another name is the same song when it sounds the same (one upload credited twice).
        val titles = HashMap<String, FloatArray>().apply { put(seed.plainTitle, sv) }
        val out = ArrayList<Song>()
        var prev = seed; var fresh = mix.new; var liked = mix.liked; var gems = mix.gem
        while (out.size < n && pool.isNotEmpty()) {
            val k = out.size; val pull = .6 * .96.pow(k)
            // The energy path: from the seed to the goal over six songs, then held there.
            val target = if (goal == null) null else if (mood != null) goal else seed.energy!! + (goal - seed.energy!!) * min(1.0, (k + 1) / 6.0)
            val far = mix.n + k
            val wantNew = fresh < Math.round((far + 1) * (if (explore) .7 else NEW_SHARE))
            val wantGem = gems < Math.round((far + 1) * GEM_SHARE)
            val roomLiked = likedRoom(liked, far, explore)
            val pv = prev.v!!
            var best = -1; var bestScore = Double.NEGATIVE_INFINITY; var bestTier = 3
            for (i in pool.indices) {
                val t = pool[i]
                // sameSong(t, prev) and the likeness to the song before are one dot product.
                val toPrev = dot(t.v!!, pv)
                if (toPrev > 0.93 || songKey(t) in songs) continue
                if (t.plainTitle.isNotEmpty()) { val twin = titles[t.plainTitle]; if (twin != null && dot(twin, t.v!!) > SAME_SOUND) continue }
                val tier = if (mood != null) tiers[i] else 0
                if (tier > bestTier) continue
                var s = if (mood != null) MoodNumbers.MOOD_PULL * fits[i] + MoodNumbers.PREV_PULL * toPrev else pull * toSeed[i] + (1 - pull) * toPrev
                byName[i]?.let { s += it }
                val gap = tempoGap(prev.feel, t.feel)
                if (gap != Double.POSITIVE_INFINITY) s += if (gap < .1) .06 * (1 - gap / .1) else -.03
                val te = t.energy
                if (target != null && te != null) { val off = abs(te - target); s -= .3 * off + .6 * max(0.0, off - .1) }
                val pe = prev.energy
                if (pe != null && te != null) s -= .4 * max(0.0, abs(te - pe) - .15)
                s += .20 * (affinity[t.id] ?: 0.0)
                if (gain != null) s += gain(t)
                val me = taste(t)
                val kind = kindOf(me, now)
                if (me != null) {
                    if (t.id !in affinity) s -= .2 * ((me.skips + .5) / (me.plays + me.skips + 2) - .25)
                    if (me.liked) s += if (roomLiked) .1 else -.3
                    val days = if (me.last != 0L) (now - me.last) / 864e5 else Double.POSITIVE_INFINITY
                    if (days < 1) s -= .12 else if (days < 3) s -= .05
                    s -= .3 * tiredFor(me.tired, now)
                    if (explore && me.plays >= 3) s -= .06
                }
                if (kind == Kind.New) s += if (wantNew) WANT else -.02
                else if (kind == Kind.Gem && wantGem) s += WANT
                val a = t.first
                if (a.isNotEmpty()) {
                    val back = artists.lastIndexOf(a)
                    if (back >= 0 && artists.size - back <= 2) s -= .2 else if (back >= 0 && artists.size - back <= 4) s -= .07
                }
                for (push in pushes[i]) s -= push
                s += (random() - .5) * noise
                if (tier < bestTier || s > bestScore) { bestTier = tier; bestScore = s; best = i }
            }
            if (best < 0) break
            prev = pool.removeAt(best); toSeed.removeAt(best); byName.removeAt(best); pushes.removeAt(best)
            if (mood != null) { tiers.removeAt(best); fits.removeAt(best) }
            out += prev
            songs += songKey(prev)
            if (prev.plainTitle.isNotEmpty()) titles[prev.plainTitle] = prev.v!!
            artists += prev.first
            when (kindOf(taste(prev), now)) { Kind.New -> fresh++; Kind.Gem -> gems++; Kind.Liked -> liked++; Kind.Known -> {} }
        }
        return out
    }

    /** Shuffled, then spread so one artist does not play twice in a row when it can be helped (sound.js spreadArtists). */
    fun <T> spreadArtists(list: MutableList<T>, artistOf: (T) -> String?): MutableList<T> {
        val a = list.map { firstArtist(artistOf(it) ?: "") }.toMutableList()
        for (i in 1 until list.size) {
            if (a[i].isEmpty() || a[i] != a[i - 1]) continue
            var j = -1
            for (k in i + 1 until a.size) if (a[k] != a[i - 1] && (k + 1 >= a.size || a[k + 1] != a[i]) && a[k - 1] != a[i]) { j = k; break }
            if (j < 0) continue
            list[i] = list[j].also { list[j] = list[i] }
            a[i] = a[j].also { a[j] = a[i] }
        }
        return list
    }

    /** Small seeded random numbers, so mixes come out the same every time. */
    private class Rng(var seed: Int) {
        fun next(): Double {
            seed += 0x6d2b79f5
            var t = (seed xor (seed ushr 15)) * (1 or seed)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            return ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
        }
    }

    private class Clusters(val assign: IntArray, val cents: List<FloatArray>, val cost: Double)

    /** Spherical k-means with k-means++ seeding; the best of several seeded runs. */
    private fun kmeans(vecs: List<FloatArray>, k: Int, runs: Int = 8, iters: Int = 25): Clusters {
        var best: Clusters? = null
        for (r in 0 until runs) {
            val rand = Rng(r + 1)
            val cents = mutableListOf(vecs[(rand.next() * vecs.size).toInt()])
            while (cents.size < k) {
                val d = vecs.map { v -> max(0.0, cents.minOf { c -> 1 - dot(v, c) }).let { it * it } }
                var pick = rand.next() * d.sum(); var i = 0
                while (i < d.size - 1) { pick -= d[i]; if (pick <= 0) break; i++ }
                cents += vecs[i]
            }
            var assign = IntArray(vecs.size)
            repeat(iters) {
                assign = IntArray(vecs.size) { i ->
                    // reduce((b, c, j) => dot(v, c) > dot(v, cents[b]) ? j : b, 0): the first best.
                    var b = 0; var bd = dot(vecs[i], cents[0])
                    for (j in 1 until cents.size) { val dj = dot(vecs[i], cents[j]); if (dj > bd) { b = j; bd = dj } }
                    b
                }
                for (j in 0 until k) {
                    val members = vecs.filterIndexed { i, _ -> assign[i] == j }
                    if (members.isNotEmpty()) cents[j] = normalize(mean(members))
                }
            }
            var cost = 0.0
            vecs.forEachIndexed { i, v -> cost += 1 - dot(v, cents[assign[i]]) }
            if (best == null || cost < best.cost) best = Clusters(assign, cents.toList(), cost)
        }
        return best!!
    }

    /** The words that fit these songs best, strongest first. */
    fun wordsFor(tracks: List<Song>): List<Pair<String, Double>> {
        val withZ = tracks.filter { it.z?.size == VIBES.size }
        if (withZ.isEmpty()) return emptyList()
        return VIBES.mapIndexed { j, w -> w to withZ.sumOf { it.z!![j].toDouble() } / withZ.size }.sortedByDescending { it.second }
    }

    fun vibesOf(track: Song?, n: Int = 2): List<String> {
        if (track?.z == null) return emptyList()
        return wordsFor(listOf(track)).filter { it.second > 0.8 }.take(n).map { it.first }
    }

    /** Words that describe some part of this library well, for browsing. */
    fun topVibes(tracks: List<Song>, n: Int = 14): List<String> {
        val count = LinkedHashMap<String, Int>()
        for (t in tracks) for (w in vibesOf(t, 2)) count[w] = (count[w] ?: 0) + 1
        return count.entries.sortedByDescending { it.value }.take(n).map { it.key }
    }

    class SoundMix(val id: String, val name: String, val also: String?, val tracks: List<Song>, val named: Boolean)

    /** Groups of songs that sound alike, each named after what it sounds like. */
    fun mixes(tracks: List<Song>): List<SoundMix> {
        // Sorted by id: the same library always gives the same mixes.
        val list = tracks.filter { it.v != null }.sortedWith { a, b -> if (a.id < b.id) -1 else 1 }
        if (list.size < 6) return emptyList()
        val k = max(2, min(10, sqrt(list.size.toDouble()).roundToInt()))
        val km = kmeans(list.map { it.v!! }, k)
        val groups = km.cents.mapIndexed { j, c ->
            list.filterIndexed { i, _ -> km.assign[i] == j }.sortedByDescending { dot(it.v!!, c) }
        }.filter { it.size >= max(3, (list.size * 0.04).roundToInt()) }.sortedByDescending { it.size }
        val used = HashSet<String>()
        return groups.mapIndexed { j, g ->
            val words = wordsFor(g).filter { (word, score) ->
                val index = VIBES.indexOf(word)
                word !in used && score >= 0.25 && g.count { (it.z?.getOrNull(index) ?: 0f) > 0f } > g.size / 2
            }.map { it.first }
            val name = words.getOrNull(0)
            used += name ?: "Mix ${j + 1}"
            SoundMix(g[0].id.take(8), name ?: "Mix ${j + 1}", words.getOrNull(1), g, named = name != null)
        }
    }

    /** Songs ranked against a description: by how they sound (both models) and by their names. */
    fun byDescription(tracks: List<Song>, clapQuery: FloatArray, gemmaQuery: FloatArray): List<Song> {
        val list = tracks.filter { it.clap != null && it.eg != null }
        if (list.isEmpty()) return emptyList()
        fun z(xs: List<Double>): List<Double> {
            val m = xs.sum() / xs.size
            val sd = sqrt(xs.sumOf { (it - m) * (it - m) } / xs.size).takeIf { it != 0.0 } ?: 1.0
            return xs.map { (it - m) / sd }
        }
        val a = z(list.map { dot(it.clap!!, clapQuery) })
        val e = z(list.map { dot(it.eg!!, gemmaQuery) })
        val n = z(list.map { t -> t.name?.let { dot(it, gemmaQuery) } ?: 0.0 })
        return list.indices.map { list[it] to 0.4 * a[it] + 0.4 * e[it] + 0.2 * n[it] }
            .sortedByDescending { it.second }.filter { it.second > 0.7 }.map { it.first }
    }

    /** sound.js titleCase: "late night" reads "Late Night", "r&b" reads "R&B". */
    fun titleCase(s: String): String = s.replace(Regex("(^|\\s)([a-z])")) { it.groupValues[1] + it.groupValues[2].uppercase() }.replace(Regex("\\bR&b\\b"), "R&B")
}
