package app.still.music

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/*
 * Shuffle that remembers and goosebumps (docs/shuffle-memory.md), the Kotlin twin of app/shuffle.js: the
 * same rules and numbers, so a list shuffled on the phone goes on with the round a computer began.
 *
 * Each list goes round like a deck: a song played in it waits until the rest of the list has had its turn,
 * across days and devices. `played` is when a song last played anywhere (any device, any list); `roundAt`
 * is when this list's round began. A song is fresh when it has not played since the round began and not in
 * the last twelve hours. Fresh songs come first, shuffled; then the others, those heard longest ago first.
 * When nothing is fresh, a new round begins.
 *
 * A goosebumps moment is a pair: the song that played, then the one that hit. Shuffle keeps the pair together
 * when both are in the list (the second right after the first), unless the second played in the last twelve
 * hours. Autoplay plays the second after the first the same way.
 */

/** A goosebumps moment: the song before ([from], null when nothing played before it) and the song that hit. */
data class Hit(val from: String?, val to: String)

/**
 * What one device says about a moment: kept ([on]) or taken back, and when ([at], ms). The latest word wins. [path]: the
 * songs that led to it (listen/Goosebumps.kt), when the device that kept it knew them.
 */
data class HitWord(val on: Boolean, val at: Long, val path: List<String>? = null)

/** The three maps every device keeps and home joins (shuffle.js mergeMemory). */
class ShuffleMem(
    val played: MutableMap<String, Long> = HashMap(),
    val rounds: MutableMap<String, Long> = HashMap(),
    val hits: MutableMap<String, HitWord> = HashMap(),
) {
    fun isEmpty() = played.isEmpty() && rounds.isEmpty() && hits.isEmpty()
}

object Shuffle {
    /** Twelve hours: a song heard this lately waits, in any list. */
    const val RECENT = 12 * 3_600_000L

    private val ID = Regex("^[A-Za-z0-9_-]{4,64}$")

    /** A song id the memory keeps (as home checks them). */
    fun goodId(id: String?) = id != null && ID.matches(id)

    /** The key of a moment: the song before (or nothing) and the song that hit, `from>to`. */
    fun hitKey(from: String?, to: String) = "${from.orEmpty()}>$to"

    fun hitOf(key: String): Hit {
        val parts = key.split('>')
        return Hit(parts[0].ifEmpty { null }, parts.getOrElse(1) { "" })
    }

    fun goodHitKey(key: String): Boolean {
        val (from, to) = hitOf(key)
        return goodId(to) && (from == null || goodId(from)) && key.split('>').size == 2
    }

    private fun <T> shuffled(a: MutableList<T>, random: () -> Double): MutableList<T> {
        for (i in a.size - 1 downTo 1) {
            val j = floor(random() * (i + 1)).toInt()
            val x = a[i]; a[i] = a[j]; a[j] = x
        }
        return a
    }

    /** The order and the list's round: [roundAt] is new when a round began now. */
    data class Order(val order: List<String>, val roundAt: Long)

    /**
     * The order a list plays in on shuffle. [ids] the list's songs (one may be in it twice), [first] a song chosen
     * to start (kept first, played once). [hits] the moments that are on. [spread] keeps one artist from playing
     * twice in a row (SoundSpace.spreadArtists).
     */
    fun smartShuffle(
        ids: List<String>,
        played: Map<String, Long> = emptyMap(),
        roundAt: Long = 0,
        hits: List<Hit> = emptyList(),
        first: String? = null,
        now: Long = System.currentTimeMillis(),
        random: () -> Double = Math::random,
        spread: (MutableList<String>) -> List<String> = { it },
    ): Order {
        fun at(id: String) = played[id] ?: 0L
        val recent = { id: String -> now - at(id) < RECENT }
        val rest = ids.toMutableList()
        if (first != null) rest.indexOf(first).takeIf { it >= 0 }?.let(rest::removeAt)
        var round = roundAt
        var fresh = rest.filter { at(it) <= round && !recent(it) }
        if (fresh.isEmpty() && rest.isNotEmpty()) {
            round = now
            fresh = rest.filter { !recent(it) }
        }
        val freshSet = fresh.toHashSet()
        // Heard ones, longest ago first, shuffled in small groups so the end is not the same every time.
        // Songs from the last twelve hours come very last, the latest last of all.
        val heard = rest.filter { it !in freshSet }.sortedBy(::at)
        val older = heard.filter { !recent(it) }
        val size = max(3, ceil(older.size / 4.0).toInt())
        val tail = ArrayList<String>(heard.size)
        var i = 0
        while (i < older.size) {
            tail += spread(shuffled(older.subList(i, minOf(i + size, older.size)).toMutableList(), random))
            i += size
        }
        tail += heard.filter(recent)
        val order = ArrayList<String>(ids.size)
        if (first != null) order += first
        order += spread(shuffled(fresh.toMutableList(), random))
        order += tail
        return Order(keepPairs(order, hits, recent, random), round)
    }

    /** Each moment's second song moves right after its first, when it comes later and has not played lately. */
    fun keepPairs(order: List<String>, hits: List<Hit>, recent: (String) -> Boolean = { false }, random: () -> Double = Math::random): List<String> {
        val next = HashMap<String, MutableList<String>>()
        for (h in hits) if (h.from != null && h.to != h.from) next.getOrPut(h.from) { mutableListOf() } += h.to
        if (next.isEmpty()) return order
        val out = order.toMutableList()
        for (i in 0 until out.size - 1) {
            val wants = next[out[i]] ?: continue
            val can = wants.map { to -> indexFrom(out, to, i + 1) }.filter { j -> j > i + 1 && !recent(out[j]) }
            if (can.isEmpty()) continue
            val j = can[floor(random() * can.size).toInt()]
            val to = out.removeAt(j)
            out.add(i + 1, to)
        }
        return out
    }

    private fun indexFrom(list: List<String>, id: String, from: Int): Int {
        for (k in from until list.size) if (list[k] == id) return k
        return -1
    }

    /** The song autoplay plays after [id] for a moment, or null: one that has not played lately, is [have] and not in [skip]. */
    fun hitAfter(
        id: String, hits: List<Hit>,
        played: Map<String, Long> = emptyMap(), now: Long = System.currentTimeMillis(),
        have: (String) -> Boolean = { true }, skip: Set<String> = emptySet(), random: () -> Double = Math::random,
    ): String? {
        val can = hits.filter { it.from == id && it.to != id && have(it.to) && it.to !in skip && now - (played[it.to] ?: 0L) >= RECENT }
        return if (can.isEmpty()) null else can[floor(random() * can.size).toInt()].to
    }

    /** Two copies of the memory joined: the latest time wins for played and rounds, the latest word for moments. */
    fun merge(into: ShuffleMem, from: ShuffleMem): Boolean {
        var changed = false
        for ((mine, theirs) in listOf(into.played to from.played, into.rounds to from.rounds)) {
            for ((id, t) in theirs) if (t > (mine[id] ?: 0L)) { mine[id] = t; changed = true }
        }
        for ((key, h) in from.hits) {
            if (!goodHitKey(key) || h.at <= 0) continue
            val have = into.hits[key]
            if (have != null && have.at >= h.at) continue
            into.hits[key] = h
            changed = true
        }
        return changed
    }
}
