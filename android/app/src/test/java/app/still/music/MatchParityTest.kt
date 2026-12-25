package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone matches wanted songs exactly like app/match.js (SongMatch.kt):
 * every case in match-cases.tsv (written by tools/match-reference.mjs from
 * the JavaScript itself) must come out the same, to the last digit.
 */
class MatchParityTest {
    private val rows = javaClass.classLoader!!.getResourceAsStream("match-cases.tsv")!!.bufferedReader().readLines().map { it.split('\t') }

    @Test fun fitIsTheSame() {
        var n = 0
        for (r in rows.filter { it[0] == "fit" }) {
            val want = SongMatch.Want(r[1], r[2], r[3].toDouble())
            val got = SongMatch.fit(want, r[4], r[5], r[6].toDouble())
            assertEquals("fit(${r[1]} / ${r[2]} / ${r[3]}  vs  ${r[4]} / ${r[5]} / ${r[6]})", r[7].toDouble(), got, 1e-12)
            n++
        }
        assertTrue(n > 1000)
    }

    @Test fun keysWordsAndArtistsAreTheSame() {
        for (r in rows) when (r[0]) {
            "key" -> assertEquals("songKey(${r[1]}, ${r[2]})", r[3], SongMatch.songKey(r[1], r[2]))
            "words" -> {
                assertEquals("titleWords(${r[1]})", r[2], SongMatch.titleWords(r[1]).joinToString(" "))
                assertEquals("featuring(${r[1]})", r.getOrElse(3) { "" }, SongMatch.featuring(r[1]).joinToString(" "))
            }
            "artists" -> assertEquals("artistsOf(${r[1]})", r.getOrElse(2) { "" }, SongMatch.artistsOf(r[1]).joinToString(" "))
        }
    }

    private fun c(id: String, title: String, artist: String, s: Double, albumId: String? = null, album: String = "") = SongMatch.Cand(id, title, artist, s, album, albumId, Unit)

    @Test fun wrongVersionsAreNeverTaken() {
        val want = SongMatch.Want("Past Lives", "sapientdream", 153.0)
        val found = listOf(
            c("a", "Past Lives (Slowed + Reverb)", "sapientdream", 190.0),
            c("b", "Past Lives", "Someone Else", 152.0),
            c("c", "Past Lives - Sped Up", "sapientdream", 120.0),
        )
        val r = SongMatch.match(want, { _, _ -> found }, null)
        assertTrue(r is SongMatch.Result.Skip && !r.none)
    }

    @Test fun theRightOneIsFoundOnTheArtistsReleases() {
        val want = SongMatch.Want("Past Lives", "sapientdream", 153.0)
        // Search shows only the album cut, 20 s longer; the single is on the artist's page.
        val search = listOf(c("album-cut", "Past Lives", "sapientdream", 173.0, "alb1", "Pasts"))
        val catalogue = object : SongMatch.Catalogue<Unit> {
            override fun artist(name: String) = SongMatch.Page(listOf(SongMatch.Release("alb1", "Pasts")), listOf(SongMatch.Release("single1", "Past Lives")), emptyList<SongMatch.Cand<Unit>>())
            override fun album(id: String) = when (id) {
                "single1" -> listOf(c("single", "Past Lives", "sapientdream", 153.0))
                else -> listOf(c("album-cut", "Past Lives", "sapientdream", 173.0))
            }
        }
        val r = SongMatch.match(want, { _, _ -> search }, catalogue)
        assertTrue(r is SongMatch.Result.Found && r.song.id == "single")
    }

    @Test fun nothingFoundSaysSo() {
        val r = SongMatch.match(SongMatch.Want("Nothing", "Nobody"), { _, _ -> emptyList<SongMatch.Cand<Unit>>() }, null)
        assertTrue(r is SongMatch.Result.Skip && r.none)
    }
}
