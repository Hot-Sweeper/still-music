package app.still.music

import app.still.kit.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A collection's head as the desktop has it (December 2026): no word saying what kind of
 * list it is; Shuffle, Play (Pause while this list plays) and one round button: a playlist's ⋯ (Get n songs,
 * Add to queue, then Delete playlist with Undo), an album's ⋯ (Get n songs, Play next, Add to queue, Go to
 * artist; Get in AlbumGetTest), Add to queue on a mix or an artist. One ⋯ only: the bar keeps back alone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CollectionHeadTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/hero"
    private fun s(id: Int, vararg a: Any) = StillMusicApp.text(id, *a)
    private val album = "Coastline|Neon Harbor"

    @Before fun setUp() {
        lib = Fixtures.load()
        lib.deadLists(JSONObject())
        Toasts.dismiss()
        Web.getting.clear()
    }

    @After fun tearDown() { Web.getting.clear(); Toasts.dismiss(); lib.deadLists(JSONObject()) }

    private fun show(route: Route, theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(route) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun has(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** The head's ⋯: the first "More" on the page (the head comes before the songs, each with its own). */
    private fun heroMore() = rule.onAllNodesWithContentDescription(s(R.string.more))[0]

    private fun openMenu() {
        heroMore().performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    private fun noKind() {
        for (k in listOf(R.string.playlist, R.string.album, R.string.mix, R.string.artist, R.string.similar)) {
            val word = s(k)
            assertFalse("no $word above the name", has(word.uppercase()))
            assertFalse("no $word above the name", has(word))
        }
    }

    private fun edit(name: String = "Road trip") {
        rule.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertExists()
    }

    private fun road() = lib.now.playlists.first { it.id == Fixtures.playlistId }

    @Test fun inlineRenameSavesOnDoneEnterAndTapAway() {
        show(Route.Playlist(Fixtures.playlistId))
        edit()
        shot("playlist-rename-oled")
        val field = rule.onNode(hasSetTextAction())
        field.performTextReplacement("  West coast  ")
        field.performImeAction()
        rule.waitForIdle()
        assertEquals("West coast", road().name)
        assertTrue(road().updated > road().pushed)
        edit("West coast")
        field.performTextReplacement("Coast road")
        field.performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals("Coast road", road().name)
        edit("Coast road")
        field.performTextReplacement("Coast")
        rule.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.25f)) }
        rule.waitForIdle()
        assertEquals("Coast", road().name)
        field.assertDoesNotExist()
    }

    @Test fun inlineRenameCancelsOnBackEscapeAndBlank() {
        show(Route.Playlist(Fixtures.playlistId))
        val field = rule.onNode(hasSetTextAction())
        for (cancel in listOf("back", "escape", "blank", "arrow")) {
            edit()
            field.performTextReplacement(if (cancel == "blank") "   " else "Discard me")
            when (cancel) {
                "back" -> rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
                "escape" -> field.performKeyInput { pressKey(Key.Escape) }
                "blank" -> field.performImeAction()
                "arrow" -> rule.onNodeWithContentDescription(s(R.string.back)).performTouchInput { click() }
            }
            rule.waitForIdle()
            field.assertDoesNotExist()
            assertEquals(cancel, "Road trip", road().name)
            assertEquals(Route.Playlist(Fixtures.playlistId), ui.stack().last())
        }
    }

    @Test fun noKindLabelOnAPlaylist() { show(Route.Playlist(Fixtures.playlistId)); noKind() }
    @Test fun noKindLabelOnAnAlbum() { show(Route.Album(album)); noKind() }
    @Test fun noKindLabelOnAMix() { show(Route.Mix("mix-1")); noKind() }

    @Test fun aPlaylistHasOneMoreBesidePlayAndNoneInTheBar() {
        show(Route.Playlist(Fixtures.playlistId))
        val title = rule.onAllNodesWithText("Road trip").fetchSemanticsNodes().minByOrNull { it.boundsInRoot.top }!!.boundsInRoot
        // Every ⋯ is under the name: the head's, then the songs' own; the bar has none.
        val mores = rule.onAllNodesWithContentDescription(s(R.string.more)).fetchSemanticsNodes()
        assertTrue(mores.isNotEmpty())
        assertTrue(mores.all { it.boundsInRoot.top > title.bottom })
        // The download arrow is gone: Get n songs lives in the menu.
        assertTrue(rule.onAllNodesWithContentDescription(getAll(2)).fetchSemanticsNodes().isEmpty())
    }

    @Test fun thePlaylistMenuHoldsGetQueueAndDeleteWithUndo() {
        show(Route.Playlist(Fixtures.playlistId))
        openMenu()
        val get = getAll(2)
        assertTrue(has(get))
        assertTrue(has(s(R.string.add_queue)))
        assertFalse(has(s(R.string.rename)))
        assertFalse(has(s(R.string.rearrange)))
        assertTrue(has(s(R.string.delete_playlist)))
        // Play and Shuffle are the buttons beside it, not in its menu.
        assertFalse(has(s(R.string.shuffle_play)))
        // In the desktop's order: Get, then the queue, delete last.
        fun top(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().maxByOrNull { it.boundsInRoot.top }!!.boundsInRoot.top
        assertTrue(top(get) < top(s(R.string.add_queue)))
        assertTrue(top(s(R.string.add_queue)) < top(s(R.string.delete_playlist)))
        rule.onNodeWithText(s(R.string.delete_playlist)).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertNull(lib.now.playlists.firstOrNull { it.id == Fixtures.playlistId })
        assertEquals(s(R.string.playlist_deleted), Toasts.shown?.text)
        assertEquals(s(R.string.undo), Toasts.shown?.action)
        rule.runOnIdle { Toasts.act() }
        rule.waitForIdle()
        assertTrue(lib.now.playlists.any { it.id == Fixtures.playlistId })
    }

    @Test fun getIsInTheMenuOnlyWhileSongsAreMissing() {
        show(Route.Playlist("pl-sunday"))
        openMenu()
        assertTrue(has(s(R.string.add_queue)))
        assertTrue(has(s(R.string.delete_playlist)))
        for (n in 1..5) assertFalse(has(getAll(n)))
    }

    @Test fun getLeavesTheMenuWhileTheSongsAreComing() {
        val missing = lib.now.resolve(lib.now.playlists.first { it.id == Fixtures.playlistId }).filter { it.track == null }.map { it.item }
        rule.runOnUiThread { Web.getting[Web.wantKey(missing[0])] = true }
        show(Route.Playlist(Fixtures.playlistId))
        openMenu()
        assertFalse(has(getAll(2)))
        assertTrue(has(s(R.string.add_queue)))
    }

    @Test fun thePlaylistMenuQueuesTheListWithOneToast() {
        deck.currentId = "static-hearts"; deck.playing = true; deck.from = "Elsewhere"
        show(Route.Playlist(Fixtures.playlistId))
        openMenu()
        rule.onNodeWithText(s(R.string.add_queue)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertEquals(listOf("night-drive", "satellites", "paper-moons", "blue-hour", "open-water").map { "addToQueue:$it" }, deck.calls)
        assertEquals(s(R.string.queued, "Road trip"), Toasts.shown?.text)
    }

    @Test fun anAlbumHasOneMoreBesidePlayAndNoQueueButton() {
        show(Route.Album(album))
        assertTrue(rule.onAllNodesWithContentDescription(s(R.string.add_queue)).fetchSemanticsNodes().isEmpty())
        openMenu()
        // Its name on top; all of it is in the library, so nothing to get.
        assertTrue(rule.onAllNodesWithText("Coastline").fetchSemanticsNodes().size >= 2)
        for (n in 1..5) assertFalse(has(getAll(n)))
        assertTrue(has(s(R.string.play_next)))
        assertTrue(has(s(R.string.add_queue)))
        assertTrue(has(s(R.string.go_artist)))
        assertFalse(has(s(R.string.shuffle_play)))
        fun top(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().maxByOrNull { it.boundsInRoot.top }!!.boundsInRoot.top
        assertTrue(top(s(R.string.play_next)) < top(s(R.string.add_queue)))
        assertTrue(top(s(R.string.add_queue)) < top(s(R.string.go_artist)))
    }

    @Test fun anAlbumsMenuQueuesTheWholeAlbumWithOneToast() {
        deck.currentId = "static-hearts"; deck.playing = true; deck.from = "Elsewhere"
        show(Route.Album(album))
        openMenu()
        rule.onNodeWithText(s(R.string.add_queue)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        val songs = lib.now.albums.first { it.key == album }.tracks.map { it.id }
        assertEquals(3, songs.size)
        assertEquals(songs.map { "addToQueue:$it" }, deck.calls)
        assertEquals(s(R.string.queued, "Coastline"), Toasts.shown?.text)
        assertNull(ui.albumMenu)
    }

    @Test fun anAlbumsMenuPlaysItNext() {
        deck.currentId = "static-hearts"; deck.playing = true; deck.from = "Elsewhere"
        show(Route.Album(album))
        openMenu()
        rule.onNodeWithText(s(R.string.play_next)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        val songs = lib.now.albums.first { it.key == album }.tracks.map { it.id }
        assertEquals(songs.map { "playNext:$it" }, deck.calls)
        assertEquals(s(R.string.plays_next, "Coastline"), Toasts.shown?.text)
    }

    @Test fun anAlbumQueuedWithNothingPlayingSimplyPlays() {
        show(Route.Album(album))
        openMenu()
        rule.onNodeWithText(s(R.string.add_queue)).performClick()
        rule.waitForIdle()
        val songs = lib.now.albums.first { it.key == album }.tracks.map { it.id }
        assertEquals(listOf("play:${songs.joinToString(",")}@0"), deck.calls)
    }

    @Test fun anAlbumsMenuGoesToItsArtist() {
        show(Route.Album(album))
        openMenu()
        rule.onNodeWithText(s(R.string.go_artist)).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Artist("Neon Harbor"), ui.stack().last())
    }

    @Test fun playShowsPauseWhileThisListPlays() {
        val songs = lib.now.albums.first { it.key == album }.tracks.map { it.id }
        deck.currentId = songs[1]; deck.playing = true; deck.from = "Coastline"
        show(Route.Album(album))
        assertTrue(has(s(R.string.pause)))
        assertFalse(has(s(R.string.play)))
        // Its Pause pauses this list, and then it reads Play and plays on from where it was.
        rule.onNodeWithText(s(R.string.pause)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("toggle"), deck.calls)
        assertTrue(has(s(R.string.play)))
        rule.onNodeWithText(s(R.string.play)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("toggle", "toggle"), deck.calls)
    }

    @Test fun anotherListPlayingLeavesPlayAsPlay() {
        deck.currentId = "night-drive"; deck.playing = true; deck.from = "Road trip"
        show(Route.Album(album))
        assertTrue(has(s(R.string.play)))
        assertFalse(has(s(R.string.pause)))
        rule.onNodeWithText(s(R.string.play)).performClick()
        rule.waitForIdle()
        val songs = lib.now.albums.first { it.key == album }.tracks.map { it.id }
        assertEquals(listOf("play:${songs.joinToString(",")}@0"), deck.calls)
    }

    /* ------------------------------------------------------------- pictures */

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    @Test fun shotPlaylistOled() { deck.currentId = "night-drive"; deck.playing = true; deck.from = "Road trip"; show(Route.Playlist(Fixtures.playlistId)); shot("playlist-oled") }
    @Test fun shotPlaylistLight() { show(Route.Playlist(Fixtures.playlistId), "light"); shot("playlist-light") }
    @Test fun shotAlbumOled() { show(Route.Album(album)); shot("album-oled") }
    @Test fun shotAlbumLight() { show(Route.Album(album), "light"); shot("album-light") }
    @Test fun shotAlbumMenuOled() { show(Route.Album(album)); openMenu(); shot("album-menu-oled") }
    @Test fun shotAlbumMenuLight() { show(Route.Album(album), "light"); openMenu(); shot("album-menu-light") }
    @Test fun shotPlaylistMenuOled() { show(Route.Playlist(Fixtures.playlistId)); openMenu(); shot("playlist-menu-oled") }
    @Test fun shotPlaylistMenuLight() { show(Route.Playlist(Fixtures.playlistId), "light"); openMenu(); shot("playlist-menu-light") }
}

/** "Get n songs" as the app words it. */
private fun getAll(n: Int): String = StillMusicApp.instance.resources.getQuantityString(R.plurals.get_all, n, n)
