package app.still.music

import app.still.kit.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home's two shelves from discovery: there when something was found, gone when nothing was; a tap opens the release, a hold offers Play. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DiscoverHomeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var lib: Library
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    private fun web(id: String, title: String, artist: String, hue: Long, i: Int): WebSong {
        Fixtures.paint("yt:$id", hue.toInt(), i)
        return WebSong.from(JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", title).put("duration", 200)
            .put("cover", "https://lh3.googleusercontent.com/$id=w1200-h1200-l90-rj").put("have", JSONObject.NULL))
    }

    private val credit = Fixtures.longCredit
    private val releases by lazy {
        listOf(web("rel00000001", "Harbor Lights", "Neon Harbor", 0xFF1864AB, 0), web("rel00000002", "Montagem Orbital", credit, 0xFF6741D9, 1),
            web("rel00000003", "Greenhouse Sessions", "The Quiet Hours", 0xFF2B8A3E, 2))
    }
    private val maybe by lazy {
        listOf(web("may00000001", "Afterimage", "Lumen", 0xFFC92A2A, 3), web("may00000002", "Montagem Polychrome", credit, 0xFF0B7285, 4),
            web("may00000003", "Soft Static", "Palo Verde", 0xFFE67700, 5), web("may00000004", "Northbound", "Solenne", 0xFF5F3DC4, 6))
    }

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Web.warmHook = { }
    }

    @After fun tearDown() { Recommendations.pretend(emptyList(), emptyList()) }

    private fun show(theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    @Test fun oledHomeTopAndScrolled() {
        Recommendations.pretend(releases, maybe)
        show()
        rule.mainClock.advanceTimeBy(3000)
        shot("home-top")
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(hasText("Songs you might like")))
            .performScrollToKey("recent-h")
        rule.mainClock.advanceTimeBy(1000)
        shot("home-scrolled")
    }

    @Test fun bothShelvesShowWhenSomethingWasFound() {
        Recommendations.pretend(releases, maybe)
        show()
        rule.onNodeWithText("New from your artists").assertExists()
        rule.onNodeWithText("Songs you might like").assertExists()
        rule.onNodeWithText("Harbor Lights").assertExists()
        rule.onNodeWithText("Afterimage").assertExists()
        assertEquals(2, rule.onAllNodesWithText(credit).fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("Play", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle {
            ui.releases.fetchAlbum = { null }
            ui.releases.fetchArtist = { null }
        }
        rule.onNodeWithText("Afterimage", useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        assertEquals("album:Afterimage|Lumen", ui.stack().last().key)
        assertTrue(deck.calls.isEmpty())
        rule.onNodeWithText("Play").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals("yt:may00000001", deck.currentId)
    }

    @Test fun holdingASuggestionOffersQueueAndPlaysItsShelfWithoutKeepingIt() {
        Recommendations.pretend(releases, maybe)
        show()
        rule.onNodeWithContentDescription("Cover of Afterimage", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(deck.calls.isEmpty())
        rule.onNodeWithContentDescription("Add to queue").assertIsDisplayed()
        shot("discover-song-menu-oled")
        rule.onNodeWithText("Play").performClick()
        rule.waitForIdle()
        assertEquals(1, ui.stack().size)
        assertNull(ui.menu)
        assertEquals("yt:may00000001", deck.currentId)
        assertEquals("Songs you might like", deck.from)
        assertTrue(lib.now.tracks.none { it.id.startsWith("yt:") })
        assertTrue(Web.getting.isEmpty())
    }

    @Test fun longCreditsInForYouAndRecentlyPlayed() {
        val shared = Fixtures.track(Fixtures.songs.first().copy(artist = credit), 0)
        lib.set(lib.now.copy(tracks = listOf(shared) + Fixtures.tracks.drop(1)))
        Recommendations.pretend(emptyList(), emptyList(), picks = lib.now.history.take(3))
        show("dark")
        rule.onNodeWithText("For you").assertExists()
        rule.onNodeWithContentDescription("Play", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Recently played").assertExists()
        assertEquals(2, rule.onAllNodesWithText(credit).fetchSemanticsNodes().size)
        shot("home-credits-dark")
    }

    @Test fun light() {
        Recommendations.pretend(releases, maybe)
        show("light")
        shot("discover-home-light")
    }

    @Test fun onlyWhatWasFoundShows() {
        Recommendations.pretend(emptyList(), maybe)
        show()
        assertEquals(0, rule.onAllNodesWithText("New from your artists").fetchSemanticsNodes().size)
        rule.onNodeWithText("Songs you might like").assertExists()
    }

    @Test fun nothingFoundNoShelves() {
        Recommendations.pretend(emptyList(), emptyList())
        show()
        assertEquals(0, rule.onAllNodesWithText("New from your artists").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Songs you might like").fetchSemanticsNodes().size)
        rule.onNodeWithText("Recently played").assertExists()
    }
}
