package app.still.music.listen

import org.junit.Assert.*
import org.junit.Test

class PreferenceTest {
    private fun song(id: String, x: Float, y: Float, artist: String = "") =
        SoundSpace.Song(id, null, null, null, artist).apply { v = floatArrayOf(x, y) }
    private fun taste(p: Int = 0, s: Int = 0, liked: Boolean = false) = SoundSpace.Taste(p, s, 0, liked)

    @Test fun eachNameGetsTheVoteAndLooksAddToIt() {
        assertEquals(listOf("khaos", "vultury"), Preference.artistNames("KHAOS, vultury"))
        assertEquals(listOf("a", "b", "c"), Preference.artistNames("A feat. B & C"))
        assertEquals(listOf("a", "b", "c"), Preference.artistNames(" A; B FT. C , "))
        assertTrue(Preference.artistLean(2.0) < Preference.artistLean(6.0))
        assertTrue(Preference.artistLean(6.0) < Preference.artistLean(12.0))
        assertTrue(Preference.artistLean(100.0) <= .12)
        fun v(id: String, x: Double, y: Double, artist: String): SoundSpace.Song {
            val n = kotlin.math.hypot(x, y)
            return song(id, (x / n).toFloat(), (y / n).toFloat(), artist)
        }
        val rows = listOf(v("l1", 1.0, 0.0, "Seed"), v("l2", 1.0, .1, "Seed"),
            v("k1", .6, .8, "KHAOS, vultury"), v("c1", .5, .5, "KHAOS"), v("c2", .5, .5, "Other"))
        fun scores(interest: Map<String, Double>) = Preference.rankBy(rows, interest = interest) {
            val w = when (it.id) { "l1", "l2" -> 3.0; "k1" -> 1.0; else -> 0.0 }
            Preference.Signal(w, w == 0.0)
        }.scores
        val plain = scores(emptyMap())
        assertTrue(plain.getValue("c1") > plain.getValue("c2"))
        val looked = scores(mapOf("other" to 3.0))
        assertTrue(looked.getValue("c2") > plain.getValue("c2"))
        assertEquals(.12 * kotlin.math.tanh(.75), looked.getValue("c2") - plain.getValue("c2"), 1e-10)
    }

    @Test fun distinctPlayedSongsAddUpAndTheStrongestSignedCreditWins() {
        val songs = listOf(song("one", 1f, 0f, "A"), song("two", 1f, 0f, "B & A"),
            song("three", 1f, 0f, "C"), song("pick", 1f, 0f, "B ft. A"), song("avoid", 1f, 0f, "A & C"))
        val scores = Preference.rank(songs) {
            when (it.id) { "one", "two" -> taste(p = 1); "three" -> taste(s = 4); else -> taste() }
        }.scores
        // Both plays (.6 each) count for A. The negative vote for C is stronger than A's.
        assertEquals(-1.0 + .12 * kotlin.math.tanh(1.2 / 4), scores.getValue("pick"), 1e-10)
        assertEquals(-1.0 + .12 * kotlin.math.tanh(-2.0 / 4), scores.getValue("avoid"), 1e-10)
    }

    @Test fun repeatedSkipsCountAndReplaysSaturate() {
        assertEquals(0.0, Preference.vote(taste(s = 1)), 0.0)
        assertTrue(Preference.vote(taste(s = 4)) < 0)
        assertTrue(Preference.vote(taste(4)) > Preference.vote(taste(1)))
        assertEquals(2.0, Preference.vote(taste(500)), 0.0)
    }

    @Test fun oppositeFavouritesStillHaveNeighbours() {
        val rows = listOf(song("a", 1f, 0f), song("b", -1f, 0f), song("left", -.98f, .2f),
            song("right", .98f, .2f), song("unrelated", 0f, 1f))
        val r = Preference.rank(rows) { taste(liked = it.id == "a" || it.id == "b") }
        assertEquals(setOf("left", "right"), r.picks.toSet())
    }

    @Test fun oneVersionOfEachSongAndTheRowFilled() {
        fun p(id: String, title: String, artist: String?) = Preference.Pick(id, title, artist)
        val ranked = listOf(
            p("a", "FUNK RYZEN", "Xan"), p("a2", "FUNK RYZEN (Super Slowed)", "Xan"), p("a3", "FUNK RYZEN - Sped Up", "Xan, Y"),
            p("o", "FUNK RYZEN", "Someone Else"), p("k2", "Impacto Fantasma - Sped Up", "Z"), p("x1", "One", "Xan"), p("x2", "Two", "Xan"),
            p("x3", "Three", "Xan"), p("u", "", null),
        )
        val known = listOf(p("k", "Impacto Fantasma", "Z"))
        // Two by one artist first, then more of theirs, then a known song's other version last; never one song twice.
        assertEquals(listOf("a", "o", "x1", "u", "x2", "x3", "k2"), Preference.pickSongs(ranked, known))
        assertEquals(listOf("a", "o", "x1"), Preference.pickSongs(ranked, known, 3))
        // Many songs: the row gets Preference.PICKS, two per artist while there are enough.
        val many = (0 until 60).map { p("s$it", "Song $it", "A${it % 20}") }
        val row = Preference.pickSongs(many)
        assertEquals(Preference.PICKS, row.size)
        assertTrue(row.groupingBy { it.removePrefix("s").toInt() % 20 }.eachCount().values.all { it <= 2 })
    }

    @Test fun rankingBringsNoSecondVersion() {
        val songs = listOf(
            SoundSpace.Song("seed", null, null, null, "S", "Seed").apply { v = floatArrayOf(1f, 0f) },
            SoundSpace.Song("seed2", null, null, null, "S", "Seed two").apply { v = floatArrayOf(.99f, .1f) },
            SoundSpace.Song("n", null, null, null, "N", "Night Drive").apply { v = floatArrayOf(.9f, .2f) },
            SoundSpace.Song("n2", null, null, null, "N", "Night Drive (Slowed)").apply { v = floatArrayOf(.95f, .1f) },
            SoundSpace.Song("v", null, null, null, "S", "Seed (Sped Up)").apply { v = floatArrayOf(.98f, .15f) },
            SoundSpace.Song("m", null, null, null, "M", "Other").apply { v = floatArrayOf(.8f, .3f) },
        )
        val r = Preference.rank(songs) { taste(liked = it.id == "seed" || it.id == "seed2") }
        assertEquals(1, r.picks.count { it == "n" || it == "n2" })
        // The known song's sped up version comes after every other song.
        assertEquals("v", r.picks.last())
        assertTrue("m" in r.picks)
    }

    @Test fun learnAcrossTracks() {
        val songs = listOf(song("liked", 1f, 0f), song("skip", 0f, 1f),
            song("near", .8f, .6f), song("match", 1f, 0f), song("other", 0f, 1f))
        val r = Preference.rank(songs) { when (it.id) {
            "liked" -> taste(liked = true)
            "skip" -> taste(s = 4)
            else -> taste()
        } }
        assertEquals(listOf("match", "near"), r.picks)
        assertEquals(1.0 / kotlin.math.sqrt(2.0), r.scores.getValue("match"), 1e-6)
        assertTrue(r.scores.getValue("other") < 0)
        assertTrue(Preference.rank(songs) { taste() }.picks.isEmpty())
    }
}
