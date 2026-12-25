package app.still.music

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings, Library, "Albums in your library" and "Artists in your library": the two rows at the top of
 * Library can go. On by default, kept on this phone, live; off, albums and artists still open from a song's
 * menu and from search.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class LibraryRowsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(emptyList())
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Nav.use(NavLayout.Swipe)
    }

    @After fun tearDown() {
        Nav.useLibAlbums(true)
        Nav.useLibArtists(true)
        Nav.useLibMissing(true)
    }

    private fun show(page: Page = Page.Library) {
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(page) }
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun settingsList(): SemanticsMatcher {
        rule.runOnIdle { ui.push(Route.Settings) }
        rule.waitForIdle()
        rule.onNode(hasText("Library") and hasClickAction()).performClick()
        rule.onNodeWithText("More").performClick()
        return hasTestTag("settings-list")
    }

    private fun switchState(title: String): ToggleableState =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState) and hasText(title))
            .onFirst().fetchSemanticsNode().config[SemanticsProperties.ToggleableState]

    @Test fun onByDefaultWithBothRowsInLibrary() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("still", Context.MODE_PRIVATE)
        assertFalse(prefs.contains("lib-albums"))
        assertFalse(prefs.contains("lib-artists"))
        assertFalse(prefs.contains("lib-missing"))
        Nav.init(ApplicationProvider.getApplicationContext())
        assertTrue(Nav.libAlbums)
        assertTrue(Nav.libArtists)
        assertTrue(Nav.libMissing)
        show()
        assertTrue(shown("Albums"))
        assertTrue(shown("Artists"))
    }

    @Test fun offTakesEachRowAwayAtOnceAndLeavesTheRest() {
        show()
        rule.runOnIdle { Nav.useLibAlbums(false) }
        rule.waitForIdle()
        assertFalse(shown("Albums"))
        assertTrue(shown("Artists"))
        rule.runOnIdle { Nav.useLibAlbums(true); Nav.useLibArtists(false) }
        rule.waitForIdle()
        assertTrue(shown("Albums"))
        assertFalse(shown("Artists"))
        rule.runOnIdle { Nav.useLibAlbums(false) }
        rule.waitForIdle()
        assertFalse(shown("Albums"))
        assertFalse(shown("Artists"))
        // Everything else stays: Liked songs, All songs, the playlists and mixes.
        assertTrue(shown("Liked songs"))
        assertTrue(shown("All songs"))
        assertTrue(shown("Road trip"))
    }

    @Test fun missingRowFollowsPlaylistAndLeavesWhenComplete() {
        show()
        val missing = ui.library.now.missing.first()
        val complete = Fixtures.playlist2()
        rule.runOnIdle { ui.library.set(ui.library.withLists(listOf(complete))) }
        assertFalse(shown("Missing songs"))

        val raw = Fixtures.playlist2().raw
        raw.getJSONArray("items").put(missing.raw)
        rule.runOnIdle { ui.library.set(ui.library.withLists(listOf(Playlist(raw)))) }
        assertEquals(1, ui.library.now.missing.size)
        rule.onNodeWithText("Missing songs").performClick()
        rule.waitForIdle()
        assertEquals(Route.Wanted, ui.stack().last())
        rule.runOnIdle { ui.library.set(ui.library.withLists(listOf(complete))) }
        rule.waitForIdle()
        assertEquals(Route.Library, ui.stack().last())
        assertFalse(shown("Missing songs"))
    }

    @Test fun hidingMissingLeavesThePageAndKeepsPlaylistMarkers() {
        show()
        rule.onNodeWithText("Missing songs").performClick()
        rule.waitForIdle()
        rule.runOnIdle { Nav.useLibMissing(false) }
        rule.waitForIdle()
        assertEquals(Route.Library, ui.stack().last())
        assertFalse(shown("Missing songs"))
        rule.runOnIdle { ui.push(Route.Playlist(Fixtures.playlistId)) }
        rule.waitForIdle()
        assertEquals(2, rule.onAllNodesWithTag("missing-cover", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun missingSwitchPersistsOnThisPhone() {
        show()
        val title = "Missing songs in your library"
        rule.onNode(settingsList()).performScrollToNode(hasText(title))
        assertEquals(ToggleableState.On, switchState(title))
        rule.onNodeWithText(title).performClick()
        rule.waitForIdle()
        assertEquals(ToggleableState.Off, switchState(title))
        rule.runOnIdle { Nav.init(ApplicationProvider.getApplicationContext()) }
        assertFalse(Nav.libMissing)
    }

    @Test fun keptOnThisPhone() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Nav.useLibAlbums(false)
        Nav.useLibArtists(false)
        // Kept by the packs engine now (Packed): your own choice, synced like the computer's.
        assertEquals(false, Packs.engine()!!.setting("library.albums"))
        assertEquals(false, Packs.engine()!!.setting("library.artists"))
        // Read back as the app starts.
        Nav.init(context)
        assertFalse(Nav.libAlbums)
        assertFalse(Nav.libArtists)
        Nav.useLibArtists(true)
        Nav.init(context)
        assertFalse(Nav.libAlbums)
        assertTrue(Nav.libArtists)
    }

    @Test fun archiveAppearsForKeptSongsAndRestoringTheLastSongHidesIt() {
        show()
        val lib = ui.library
        rule.onNodeWithText("Archived").assertDoesNotExist()
        rule.runOnIdle {
            Nav.useLibMissing(false)
            lib.set(lib.now.copy(archived = setOf("deleted")))
        }
        rule.onNodeWithText("Archived").assertDoesNotExist()
        rule.runOnIdle { lib.setArchived("low-tide", true) }
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("Archived").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$dir/library-archived-oled.png")
        rule.onNodeWithText("Archived").performClick()
        rule.mainClock.advanceTimeBy(900)
        assertEquals(Route.Archived, ui.stack().last())
        rule.onNodeWithText("Low Tide").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$dir/archived-oled.png")
        rule.onNode(hasContentDescription("More") and hasAnyAncestor(hasText("Low Tide"))).performClick()
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Unarchive").performClick()
        rule.mainClock.advanceTimeBy(700)
        assertTrue(lib.now.shown.any { it.id == "low-tide" })
        rule.runOnIdle { ui.pop() }
        rule.mainClock.advanceTimeBy(900)
        rule.onNodeWithText("Archived").assertDoesNotExist()
    }

    @Test fun aSongsMenuStillGoesToItsArtist() {
        Nav.useLibAlbums(false)
        Nav.useLibArtists(false)
        show()
        rule.runOnIdle { ui.menu = Fixtures.t("glass-garden") }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Go to album").assertDoesNotExist()
        rule.onNode(hasText("The Quiet Hours") and hasAnyAncestor(hasTestTag("songArtists"))).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Artist("The Quiet Hours"), ui.stack().last())
    }

    @Test fun searchStillOpensAlbumsAndArtists() {
        Nav.useLibAlbums(false)
        Nav.useLibArtists(false)
        show(Page.Home)
        rule.runOnIdle { ui.openSearch(SearchAt.Top) }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("Neon Harbor")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Artist ·", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Artist ·", substring = true)).onFirst().performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Artist("Neon Harbor"), ui.stack().last())
    }

    @Test fun searchFindsAnAlbumWithTheRowOff() {
        Nav.useLibAlbums(false)
        show(Page.Home)
        rule.runOnIdle { ui.openSearch(SearchAt.Top) }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("Greenhouse")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodes(hasText("Album ·", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Album ·", substring = true)).onFirst().performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(Route.Album("Greenhouse|The Quiet Hours"), ui.stack().last())
    }

    @Test fun settingsRowsFlipTheSwitchesAndLibraryFollows() {
        show()
        val list = settingsList()
        rule.onNode(list).performScrollToNode(hasText("Artists in your library"))
        rule.waitForIdle()
        assertEquals(ToggleableState.On, switchState("Albums in your library"))
        assertEquals(ToggleableState.On, switchState("Artists in your library"))

        rule.onNodeWithText("Albums in your library").performClick()
        rule.waitForIdle()
        assertFalse(Nav.libAlbums)
        assertTrue(Nav.libArtists)
        assertEquals(ToggleableState.Off, switchState("Albums in your library"))

        rule.onNodeWithText("Artists in your library").performClick()
        rule.waitForIdle()
        assertFalse(Nav.libArtists)
        assertEquals(ToggleableState.Off, switchState("Artists in your library"))
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("still", Context.MODE_PRIVATE)
        // Kept by the packs engine now (Packed): your own choice, synced like the computer's.
        assertEquals(false, Packs.engine()!!.setting("library.albums"))
        assertEquals(false, Packs.engine()!!.setting("library.artists"))

        // Back on: a second tap.
        rule.onNodeWithText("Albums in your library").performClick()
        rule.waitForIdle()
        assertTrue(Nav.libAlbums)
        assertEquals(ToggleableState.On, switchState("Albums in your library"))
    }

    /* ------------------------------------------------------------ pictures */

    @Test fun shotLibraryWithBothOff() {
        Nav.useLibAlbums(false)
        Nav.useLibArtists(false)
        show()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/library-rows-off.png")
    }

    @Test fun shotSettingsRows() {
        Nav.useLibArtists(false)
        show()
        val list = settingsList()
        rule.onNode(list).performScrollToNode(hasText("Missing songs in your library"))
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/settings-library-rows.png")
    }
}
