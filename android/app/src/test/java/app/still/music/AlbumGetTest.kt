package app.still.music

import android.os.Looper
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Release
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * An album from a music source that is not in the library: Get N songs in its ⋯ (December 2026: "the get
 * missing songs should be part of the three dots menu"; a wide pill under the header before) keeps the whole
 * album, the line under its name says how far it is, it ends with "3 of 4 songs are in your library now."; a song
 * that fails stays listed with a quiet Download failed and a Get again tries it. And Now Playing's ⋯ goes to the
 * song's album, a found song's too. Shots: STILL_MUSIC_SHOTS/album-get.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class AlbumGetTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/album-get"
    private val titles = listOf("Night Drive", "Low Tide Waves", "Open Water Song", "Salt Air", "Last Light")
    private val release = Release("coast", "Coastline", "Neon Harbor")
    private val gate = CountDownLatch(1)

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Web.failed.clear(); Web.batches.clear()
        Sound.useHaptics(false)
        Nav.use(NavLayout.Swipe)
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        gate.countDown()
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); Web.batches.isEmpty() && Web.getting.isEmpty() }
        Web.keepHook = null
        Web.failed.clear()
        Toasts.dismiss()
    }

    private fun settle(ms: Long = 900) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun said(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun showAlbum() {
        val songs = titles.mapIndexed { i, title ->
            JSONObject().put("id", "getx$i").put("title", title).put("artist", release.artist)
                .put("album", release.title).put("duration", 200).apply { if (i == 0) put("have", "night-drive") }
        }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle {
            ui.releases.fetchAlbum = { JSONObject().put("tracks", JSONArray(songs)) }
            ui.releases.fetchArtist = { null }
            ui.push(Route.Album("Coastline|Neon Harbor", release = release))
        }
        settle()
    }

    /** The source keeps each song as asked once the test lets it, all but [fails]. */
    private fun keepAll(fails: Set<String> = emptySet(), wait: Boolean = false) {
        Web.keepHook = { x ->
            if (wait) check(gate.await(10, TimeUnit.SECONDS))
            if (x.id in fails) throw java.io.IOException("Video unavailable")
            val kept = Track(JSONObject().put("id", "kept-${x.id}").put("title", x.title).put("artist", x.artist).put("album", x.album)
                .put("duration", 200).put("file", "${x.artist} - ${x.title}.m4a").put(x.prefix, x.id))
            val l = CountDownLatch(1)
            StillMusicApp.instance.main.post { lib.edit { s -> s.copy(tracks = Library.sortTracks(s.tracks + kept)) }; l.countDown() }
            l.await()
            kept
        }
    }

    private fun waitDone() {
        rule.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); Web.batches.isEmpty() }
        settle()
    }

    /** The head's ⋯: the first "More" on the page (the rows come after it). */
    private fun openMenu() {
        rule.onAllNodesWithContentDescription(StillMusicApp.text(R.string.more))[0].performClick()
        settle(600)
    }

    private fun closeMenu() {
        rule.runOnIdle { ui.albumMenu = null }
        settle(600)
    }

    private fun row(title: String) = hasAnyAncestor(hasClickAction() and hasAnyDescendant(hasText(title)) and hasAnyDescendant(hasTestTag("trackNumber")))

    @Test fun getTheWholeAlbumAndRetryWhatFailed() {
        keepAll(fails = setOf("getx3"), wait = true)
        showAlbum()
        // No pill under the header: the ⋯ beside Play holds it.
        rule.onNodeWithTag("getAlbum").assertDoesNotExist()
        assertFalse(said("Get 4 songs"))
        assertTrue(rule.onAllNodesWithContentDescription(StillMusicApp.text(R.string.add_queue)).fetchSemanticsNodes().isEmpty())
        rule.onRoot().captureRoboImage("$dir/album-en-oled.png")
        // Four of five are only found songs: one Get for them, first in the menu.
        openMenu()
        rule.onNodeWithText("Get 4 songs").assertExists()
        rule.onNodeWithText("Add to queue").assertExists()
        rule.onRoot().captureRoboImage("$dir/album-menu-en-oled.png")
        rule.onNodeWithText("Get 4 songs").performClick()
        settle(300)
        assertNull(ui.albumMenu)
        // Two at a time, each row saying so; the line under the name counts what the library has.
        assertTrue(said("Neon Harbor · 1 of 5 in your library"))
        assertEquals(2, rule.onAllNodes(hasText("Saving to your library", substring = true)).fetchSemanticsNodes().size)
        rule.onRoot().captureRoboImage("$dir/album-en-oled-getting.png")
        // Meanwhile the menu has no Get, and its line counts too.
        openMenu()
        assertFalse(said("Get 4 songs"))
        rule.onNodeWithText("Add to queue").assertExists()
        rule.onRoot().captureRoboImage("$dir/album-menu-en-oled-getting.png")
        closeMenu()
        gate.countDown()
        waitDone()
        assertTrue(said("3 of 4 songs are in your library now."))
        // The one that failed: still listed, a quiet line under it, never in the way of the rest.
        rule.onNode(hasText("Neon Harbor · Download failed") and row("Salt Air"), useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$dir/album-en-oled-got.png")
        openMenu()
        rule.onNodeWithText("Get 1 song").assertExists()
        // Again: it is tried again and comes in; nothing is left to get.
        keepAll()
        rule.onNodeWithText("Get 1 song").performClick()
        waitDone()
        assertTrue(said("1 of 1 songs are in your library now."))
        openMenu()
        assertFalse(said("Get 1 song"))
        rule.onNodeWithText("Add to queue").assertExists()
        assertTrue(Web.failed.isEmpty())
    }

    @Test @Config(qualifiers = "de-rDE-w412dp-h915dp-xxhdpi")
    fun germanAlbumAndItsMenu() {
        showAlbum()
        assertFalse(said("4 Songs holen"))
        rule.onRoot().captureRoboImage("$dir/album-de-oled.png")
        openMenu()
        rule.onNodeWithText("4 Songs holen").assertExists()
        rule.onNodeWithText("Als Nächstes abspielen").assertExists()
        rule.onNodeWithText("Zur Warteschlange").assertExists()
        rule.onRoot().captureRoboImage("$dir/album-menu-de-oled.png")
    }

    @Test fun aRowsMenuStaysWithoutIt() {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle { ui.menu = Fixtures.t("night-drive") }
        settle()
        rule.onNodeWithText("Go to album").assertDoesNotExist()
    }

    @Test fun anAlbumInTheLibraryHasNoGet() {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle { ui.push(Route.Album("Coastline|Neon Harbor")) }
        settle()
        openMenu()
        rule.onNodeWithText("Add to queue").assertExists()
        for (n in 1..5) assertFalse(said(StillMusicApp.instance.resources.getQuantityString(R.plurals.get_all, n, n)))
    }

    private fun nowPlaying(id: String) {
        deck.currentId = id; deck.playing = true; deck.durationMs = 214_000; deck.position = 60_000
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        settle()
        rule.onNodeWithContentDescription(StillMusicApp.text(R.string.more)).performClick()
        settle()
    }

    @Test fun nowPlayingGoesToTheAlbum() {
        nowPlaying("night-drive")
        rule.onNodeWithText("Go to album").assertExists()
        rule.onRoot().captureRoboImage("$dir/menu-en-oled.png")
        rule.onNodeWithText("Go to album").performClick()
        settle()
        val top = ui.stack().last()
        assertTrue("$top", top is Route.Album && top.albumKey == "Coastline|Neon Harbor" && top.web == null)
        assertEquals(0f, ui.expand.value, 0.001f)
        assertTrue(said("Coastline"))
    }

    @Test fun aFoundSongGoesToItsSourceAlbum() {
        val x = Fixtures.found()[1]
        nowPlaying(Previews.idOf(x))
        rule.onNodeWithText("Go to album").performClick()
        settle()
        val top = ui.stack().last() as Route.Album
        assertEquals("Northern Songs|Aurora Fields", top.albumKey)
        assertNotNull(top.web)
    }

    @Test @Config(qualifiers = "de-rDE-w412dp-h915dp-xxhdpi")
    fun german() {
        nowPlaying("night-drive")
        rule.onNodeWithText("Zum Album").assertExists()
        rule.onRoot().captureRoboImage("$dir/menu-de-oled.png")
    }

    @Test fun cantPlaySaysTheSourcesReason() {
        assertEquals("Video unavailable. This video is private.", PlayFailure.clean("Could not reach this song: ERROR: [site] AbC-123_xyz: Video unavailable. This video is private"))
        assertEquals("No source can play this.", PlayFailure.clean("Could not reach this song: No source can play this"))
        assertEquals(null, PlayFailure.clean("  "))
        assertEquals(null, PlayFailure.clean("<html>bad gateway</html>"))
        assertTrue(PlayFailure.clean("x".repeat(400))!!.length <= 141)
    }
}
