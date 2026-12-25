package app.still.music

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ReleaseTileTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private var requests = 0
    private val artist = "Neon Harbor"
    private val credit = Fixtures.longCredit
    private val title = "After the Rain"
    private fun s(id: Int) = StillMusicApp.text(id)
    private fun settle() { rule.mainClock.advanceTimeBy(850); rule.waitForIdle() }
    private fun release(id: String, name: String, year: Int) =
        JSONObject().put("id", id).put("title", name).put("sub", year.toString())

    private fun show(missing: Boolean = false) {
        Toasts.dismiss()
        val lib = Fixtures.load()
        val albums = JSONArray().put(release("rain", title, 2026))
            .put(release("light", "Last Light", 2024).put("sub", credit).put("artist", credit))
            .put(release("north", "True North", 2022))
        val singles = JSONArray().put(release("echo", "Echo", 2025))
            .put(release("air", "Salt Air", 2023).put("sub", credit).put("artist", credit))
        val page = JSONObject().put("albums", albums).put("singles", singles)
        listOf("rain", "light", "north", "echo", "air").forEachIndexed { i, id ->
            Fixtures.paint("release::$id", Fixtures.songs[i + 2].hue, i)
        }
        val songs = Fixtures.found().take(2).map { it.raw.put("artist", artist).put("album", title) }
        songs[1].put("id", "release001x").remove("cover")
        Fixtures.paint("yt:release001x", Fixtures.songs[3].hue, 2)
        val album = release("rain", title, 2026).put("artist", artist).put("tracks", JSONArray(songs))
            .put("versions", JSONArray().put(release("deluxe", "Deluxe", 2026)))
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle {
            ui.releases.fetchArtist = { page }
            ui.releases.fetchAlbum = { requests++; if (missing) null else album }
            ui.push(Route.Artist(artist))
        }
        settle()
        rule.onNodeWithText(title).performScrollTo()
        settle()
    }

    @After fun reset() { Toasts.dismiss() }

    private fun button(label: Int) = rule.onNode(hasContentDescription(s(label)) and
        hasAnyAncestor(hasTestTag("release:rain")), useUnmergedTree = true)
    private fun hold() {
        rule.onNodeWithTag("release:rain", useUnmergedTree = true).performTouchInput { longClick() }
        settle()
    }

    @Test fun titleOpensThePageAndOnlyItsPlayStartsTheRelease() {
        show()
        assertEquals(0, requests)
        button(R.string.play).assertDoesNotExist()
        button(R.string.pause).assertDoesNotExist()
        rule.onNodeWithText(title, useUnmergedTree = true).performTouchInput { click() }
        settle()
        assertEquals("release:rain", ui.stack().last().key)
        assertTrue(deck.calls.isEmpty())
        rule.onNodeWithText(s(R.string.play)).performClick()
        settle()
        assertEquals(title, deck.from)
        rule.onNodeWithText(s(R.string.pause)).performClick()
        settle()
        assertEquals(listOf("play:night-drive,yt:release001x@0", "toggle"), deck.calls)
        assertEquals(1, requests)
        rule.onNodeWithText("Deluxe").performScrollTo()
        rule.onNodeWithText("Last Light").performScrollTo()
        settle()
        rule.onRoot().captureRoboImage(System.getProperty("still.shots") + "/album-releases-oled.png")
    }

    @Test fun longPressPlaysQueuesAndOpensAlbumAndArtist() {
        show()
        hold()
        rule.onNodeWithText(s(R.string.go_artist)).assertDoesNotExist()
        rule.onAllNodesWithText(s(R.string.play)).onLast().performClick()
        settle()
        assertEquals(title, deck.from)
        hold()
        rule.onNodeWithText(s(R.string.add_queue)).performClick()
        settle()
        assertEquals(listOf("addToQueue:night-drive", "addToQueue:yt:release001x"), deck.calls.takeLast(2))
        rule.runOnIdle { Toasts.dismiss() }
        settle()
        hold()
        rule.onNodeWithText(s(R.string.go_artist)).performClick()
        settle()
        assertNull(ui.releases.menu)
        assertEquals(Route.Artist(artist), ui.stack().last())
        hold()
        rule.onNodeWithText(s(R.string.go_album)).performClick()
        settle()
        assertEquals("release:rain", ui.stack().last().key)
        assertEquals(1, requests)
    }

    @Test fun missingReleaseShowsNothingFoundAndDoesNotNavigate() {
        show(missing = true)
        hold()
        rule.onAllNodesWithText(s(R.string.play)).onLast().performClick()
        rule.waitForIdle()
        assertEquals(s(R.string.no_results), Toasts.shown?.text)
        assertTrue(deck.calls.isEmpty())
        assertEquals(Route.Artist(artist), ui.stack().last())
    }

    @Test fun coldCoverOpensTheReleaseWithoutPlaying() {
        show()
        rule.onNodeWithTag("release:rain", useUnmergedTree = true).performTouchInput { click() }
        settle()
        assertEquals("release:rain", ui.stack().last().key)
        assertEquals(1, requests)
        assertTrue(deck.calls.isEmpty())
        rule.onNodeWithText("Nightfall").assertIsDisplayed()
    }

    @Test fun oledArtistShelves() {
        show()
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.2f) }
        settle()
        val solo = rule.onNodeWithText(title).fetchSemanticsNode().size
        val cards = rule.onAllNodesWithText(credit).assertCountEquals(2)
        for (i in 0..1) assertEquals(solo.height, cards[i].assertIsDisplayed().fetchSemanticsNode().size.height)
        rule.onRoot().captureRoboImage(System.getProperty("still.shots") + "/artist-releases-oled.png")
    }
}
