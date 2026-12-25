package app.still.music.listen

import app.still.music.Freeplay
import app.still.music.listen.ListeningProfile.Companion.DAY
import app.still.music.listen.SoundSpace.Song
import app.still.music.listen.SoundSpace.Taste
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

/** The four cases, library and random sequences in server/test/known-skip.test.mjs. */
class KnownSkipTest {
    @Test fun onlyOrdinarySkipsReduceWeight() {
        var now = 21000 * DAY
        val profile = ListeningProfile(object : ListeningProfile.Store {
            override fun load() = emptyList<ListeningProfile.Event>()
            override fun save(events: List<ListeningProfile.Event>?) {}
        }, { true }, { now })
        fun weight(id: String) = profile.model { null }.weight(id, 2.0)
        for (id in listOf("known", "same", "new")) profile.listen(id, 170.0, 180.0, true)
        now += DAY
        val before = weight("new")
        repeat(3) {
            now += 60_000
            profile.listen("known", 5.0, 180.0, false, known = true)
            profile.listen("new", 5.0, 180.0, false)
        }
        assertEquals(weight("same"), weight("known"), 0.0)
        assertTrue(weight("new") < before)
        assertFalse(profile.model { if (it == "known") "b" else "a" }.deferred("known"))
    }

    private val now = 10_000_000_000_000L
    private fun song(id: String, artist: String, v: DoubleArray, title: String = id): Song {
        val n = sqrt(v.sumOf { it * it })
        return Song(id, null, null, null, artist, title).also { t ->
            t.v = FloatArray(v.size) { (v[it] / n).toFloat() }
            t.energy = .5
        }
    }

    private val stats = mutableMapOf<String, Taste>()
    private fun library(): List<Song> {
        var s = 5.0
        fun rnd(): Double {
            s = (s * 1103515245 + 12345) % 2147483648.0
            return s / 0x7fffffff
        }
        return List(240) { i ->
            stats["s$i"] = Taste(if (i % 3 == 0) 0 else 3 + i % 5, 0, 0, i % 5 == 1)
            song("s$i", "a${i % 50}", DoubleArray(12) { rnd() - .5 }, "t$i")
        }
    }

    private fun random(seed: Int): () -> Double {
        var r = seed.toLong()
        return { r = (r * 9301 + 49297) % 233280; r / 233280.0 }
    }

    private fun share(ids: List<String>): Double {
        val n = ids.count { stats.getValue(it).run { plays == 0 && !liked } }
        println("Barely heard $n of ${ids.size}")
        return n.toDouble() / ids.size
    }

    @Test fun exploringRadioAndAutoplay() {
        val tracks = library()
        fun run(explore: Boolean) = share((0 until 8).flatMap { k ->
            SoundSpace.radio(tracks[k * 9], tracks, 20, taste = { stats[it.id] }, hour = 15, now = now,
                random = random(k), explore = explore).map { it.id }.also { assertEquals(20, it.size) }
        })
        val calm = run(false)
        val keen = run(true)
        println("Radio and autoplay $calm to $keen")
        assertTrue(calm < .45)
        assertTrue(keen > .5 && keen > 2 * calm)
    }

    private fun Song.pick(me: Taste, affinity: Double = 0.0) =
        Freeplay.Pick(id, artist, v, affinity, me.liked, me.plays, me.tired)

    @Test fun exploringFreeplay() {
        val tracks = library().map { it.pick(stats.getValue(it.id)) }
        fun run(explore: Boolean): Double {
            val random = random(3)
            val played = mutableListOf<String>()
            repeat(12) {
                played += Freeplay.choose(tracks, played.asReversed(), 3, emptySet(), explore, now, random)
            }
            assertEquals(36, played.size)
            return share(played)
        }
        val calm = run(false)
        val keen = run(true)
        println("Freeplay $calm to $keen")
        assertTrue(keen > .6 && keen > calm + .2)
    }

    @Test fun restFadesInRadioAndFreeplay() {
        val seed = song("seed", "s", doubleArrayOf(1.0, 0.0, 0.0))
        val tracks = listOf(seed, song("fav", "f", doubleArrayOf(1.0, .5, 0.0)), song("other", "o", doubleArrayOf(1.0, .5, .5)))
        val affinity = mapOf("fav" to .3)
        fun check(tired: Long, expected: String) {
            fun taste(t: Song) = Taste(5, 0, 0, t.id == "fav", if (t.id == "fav") tired else 0)
            assertEquals(expected, SoundSpace.radio(seed, tracks, 1, taste = ::taste, hour = 15, now = now,
                affinity = affinity, random = { .5 }).single().id)
            val choices = tracks.map { it.pick(taste(it), affinity[it.id] ?: 0.0) }
            assertEquals(expected, Freeplay.choose(choices, listOf("seed"), 1, emptySet(), now = now) { .5 }.single())
        }
        check(0, "fav")
        check(now - 3_600_000, "other")
        check(now - 8 * DAY, "fav")
        assertEquals(.5, SoundSpace.tiredFor(now - 7 * DAY / 2, now), 0.0)
    }
}
