package app.still.music.listen

import app.still.music.Freeplay
import app.still.music.listen.SoundSpace.Song
import app.still.music.listen.SoundSpace.Taste
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

/** The same library, seeds and score ranges as server/test/liked-share.test.mjs. */
class LikedShareTest {
    private fun unit(v: DoubleArray): FloatArray {
        val n = sqrt(v.sumOf { it * it })
        return FloatArray(v.size) { (v[it] / n).toFloat() }
    }

    private class Library(val songs: List<Song>, val stats: Map<String, Taste>, val affinity: Map<String, Double>)

    private fun library(seed: Int): Library {
        var s = seed.toDouble()
        fun rnd(): Double {
            // JS multiplies as a double before keeping the low 31 bits.
            s = (s * 1103515245 + 12345) % 2147483648.0
            return s / 0x7fffffff
        }
        val stats = mutableMapOf<String, Taste>()
        val affinity = mutableMapOf<String, Double>()
        val songs = List(300) { i ->
            val v = unit(DoubleArray(16) { rnd() - .5 + (if (i % 3 == 0) .3 else 0.0) })
            val energy = .3 + .4 * rnd()
            val liked = i % 5 == 0
            val plays = if (liked) 4 + i % 7 else if (i % 4 == 1) 2 else 0
            val id = "s$i"
            stats[id] = Taste(plays, 0, 0, liked)
            affinity[id] = if (liked) .85 + .1 * rnd() else .25 + .3 * rnd()
            Song(id, null, null, null, "artist ${i % 60}", "t$i").also {
                it.v = v
                it.energy = energy
            }
        }
        return Library(songs, stats, affinity)
    }

    private fun random(start: Long, k: Int = 0): () -> Double {
        var r = start
        return {
            r = (r * 9301 + 49297 + k) % 233280
            r / 233280.0
        }
    }

    private fun assertShare(ids: List<String>, lib: Library) {
        val liked = ids.count { lib.stats.getValue(it).liked }
        val share = liked.toDouble() / ids.size
        println("Liked $liked of ${ids.size} ($share)")
        assertTrue("liked share $share", share > .15 && share < .4)
    }

    @Test fun likedRoomAllowsTheFirstAndRoundsTheShareForTheNextPick() {
        assertTrue(SoundSpace.likedRoom(0, 0))
        assertTrue(SoundSpace.likedRoom(0, 1))
        assertFalse(SoundSpace.likedRoom(1, 1))
        assertFalse(SoundSpace.likedRoom(1, 2))
        assertFalse(SoundSpace.likedRoom(1, 3))
        assertTrue(SoundSpace.likedRoom(1, 4))
        assertFalse(SoundSpace.likedRoom(2, 4))
    }

    @Test fun radioMixesLikedSongsWithOthers() {
        val lib = library(7)
        val played = mutableListOf<String>()
        repeat(12) { k ->
            val picks = SoundSpace.radio(lib.songs[k * 7], lib.songs, 20, taste = { lib.stats[it.id] },
                affinity = lib.affinity, hour = 15, now = 10_000_000_000_000L, random = random(0, k))
            played.addAll(picks.map { it.id })
        }
        assertEquals(240, played.size)
        assertShare(played, lib)
    }

    @Test fun freeplayMixesLikedSongsAcrossBatches() {
        val lib = library(11)
        val tracks = lib.songs.map { t ->
            val me = lib.stats.getValue(t.id)
            Freeplay.Pick(t.id, t.artist, t.v, lib.affinity.getValue(t.id), me.liked, me.plays)
        }
        val random = random(1)
        val played = mutableListOf<String>()
        repeat(30) {
            played.addAll(Freeplay.choose(tracks, played.asReversed(), 3, emptySet(), random = random))
        }
        assertEquals(90, played.size)
        assertShare(played, lib)
    }

    @Test fun freeplayCountsRepeatedPlaysAndDropsTheOldestAsItPicks() {
        fun pick(id: String, liked: Boolean) = Freeplay.Pick(id, id, null, 0.0, liked, 0)
        val tracks = listOf(pick("x", false), pick("y", true), pick("a", true), pick("b", false), pick("c", false))
        // Three likes fill the window. Picking b pushes one y out, making room for a.
        val history = List(7) { "x" } + List(3) { "y" }
        assertEquals(listOf("b", "a"), Freeplay.choose(tracks, history, 2, emptySet()) { 0.0 })
    }

    @Test fun likedSongsStillWinWhenTheyAreByFarTheClosest() {
        fun song(id: String, vararg v: Double) = Song(id, null, null, null, "by $id", id).apply {
            this.v = unit(v)
            energy = .5
        }
        val seed = song("seed", 1.0, 0.0, 0.0, 0.0)
        val close = listOf(song("a", 1.0, .6, 0.0, 0.0), song("b", 1.0, 0.0, .6, 0.0), song("c", 1.0, -.6, 0.0, 0.0))
        val far = listOf("x", "y", "z").mapIndexed { i, id -> song(id, 0.0, 1.0, 0.0, .2 * i) }
        val out = SoundSpace.radio(seed, listOf(seed) + far + close, 3,
            taste = { if (it in close) Taste(5, 0, 0, true) else Taste(1, 0, 0, false) },
            hour = 15, now = 10_000_000_000_000L, random = { .5 })
        assertEquals(listOf("a", "b", "c"), out.map { it.id }.sorted())
    }
}
