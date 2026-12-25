package app.still.music

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A library as it grew on 15 December 2026: songs from a game and Peak
 * Studio whose ids share their first characters ("undertow-…", "peak-…"), so
 * two sound mixes can get the same id; mixes clustered anew while one is open;
 * playlist items not linked to any song. None of it may blank a page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class LibraryRobustTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private lateinit var lib: Library

    @Before fun setUp() { lib = Fixtures.load() }

    private fun song(id: String, title: String) = Track(
        JSONObject().put("id", id).put("title", title).put("artist", "UNDERTOW").put("album", "").put("duration", 120)
            .put("hasCover", false).put("added", 1_797_000_000_000L).put("file", "$id.ogg")
    )

    private val undertow = (1..8).map { song("undertow-%05d".format(it), "Deep $it") }

    private fun show() {
        rule.setContent { StillMusicUi(FakeDeck(), lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** On the page on screen (the pager keeps its neighbour composed beside it). */
    private fun seen(text: String): Boolean {
        val w = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        return rule.onAllNodesWithText(text).fetchSemanticsNodes().any { it.boundsInRoot.width > 0f && it.boundsInRoot.left >= 0f && it.boundsInRoot.left < w }
    }

    @Test fun keysNeverRepeat() {
        val keys = uniqueKeys(listOf("mix:undertow", "mix:6701efb2", "mix:undertow", "mix:undertow#2", "mix:undertow"))
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("mix:undertow", keys[0])
        assertEquals("mix:6701efb2", keys[1])
    }

    @Test fun mixPageFollowsItsSongs() {
        val a = Mix("undertow", "Mix 6", undertow.take(5))
        val b = Mix("b27c4313", "Mix 7", Fixtures.tracks.take(4))
        val seen = a.tracks.map { it.id }.toSet()
        // Clustered anew: the same songs now sit in a mix with another id.
        val moved = Mix("0a663fb2", "Dark ambient", undertow.take(4) + Fixtures.tracks.take(1))
        assertEquals(moved, followMix(listOf(b, moved), "undertow", seen))
        assertEquals(a, followMix(listOf(b, a), "undertow", emptySet()))
        // Under half of its songs anywhere: none.
        assertNull(followMix(listOf(b), "undertow", seen))
    }

    /** Two mixes with one id and a playlist with items no song matches: Home and Library draw all of it. */
    @Test fun libraryWithRepeatedMixIdsAndUnlinkedItems() {
        val items = JSONArray()
            .put(PlaylistItem.of(undertow[0]).raw)
            .put(JSONObject().put("title", "Only Wanted").put("artist", "Nobody"))
            .put(JSONObject().put("title", "").put("artist", "").put("seconds", JSONObject.NULL))
            .put(JSONObject())
        val liked = Playlist(JSONObject().put("id", "spotify-liked").put("name", "Spotify Liked Songs").put("source", "Spotify").put("created", 3).put("items", items))
        lib.set(lib.now.copy(tracks = Library.sortTracks(lib.now.tracks + undertow), playlists = lib.now.playlists + liked))
        lib.setMixes(listOf(Mix("undertow", "Deep water", undertow.take(4)), Mix("undertow", "Low drones", undertow.drop(4)), Mix("mix-1", "Neon", Fixtures.tracks.take(4))))
        show()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        assertTrue(shown("Spotify Liked Songs"))
        // The mixes are Home's alone (its shelf, where a repeated id is drawn too); Library keeps to playlists.
        assertTrue(!seen("Deep water") && !seen("Low drones"))
        rule.runOnUiThread { ui.select(Page.Home) }
        rule.waitForIdle()
        assertTrue(shown("Deep water"))
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        // The list's page: its songs, the ones not in the library as Wanted rows.
        rule.runOnUiThread { ui.push(Route.Playlist("spotify-liked"), Page.Library) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(shown("Deep 1"))
        assertTrue(shown("Only Wanted"))
    }

    /** A mix open in Library while the library is clustered anew: the page keeps its songs, never a black page. */
    @Test fun openMixSurvivesRecluster() {
        lib.setMixes(listOf(Mix("undertow", "Deep water", Fixtures.tracks.take(5))))
        show()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.Mix("undertow"), Page.Library) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(shown("Deep water"))
        // Being worked out again: no mixes for a moment.
        rule.runOnUiThread { lib.setMixes(emptyList()) }
        rule.waitForIdle()
        assertTrue(shown("Deep water"))
        assertTrue(shown(Fixtures.tracks[0].title))
        // Done: the same songs, a new id and a new name.
        rule.runOnUiThread { lib.setMixes(listOf(Mix("6701efb2", "Night drive", Fixtures.tracks.take(4)))) }
        rule.waitForIdle()
        assertTrue(shown("Night drive"))
        assertTrue(!shown(StillMusicApp.text(R.string.page_gone)))
    }

    /** A page whose album went away says so; it is never a blank page. */
    @Test fun goneAlbumSaysSo() {
        show()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.Album("No such album|Nobody"), Page.Library) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(shown(StillMusicApp.text(R.string.page_gone)))
    }
}
