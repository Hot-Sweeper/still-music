package app.still.music

import android.media.AudioManager
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import app.still.music.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.concurrent.CopyOnWriteArrayList

/** Real Home, lists and search, using Playback and the same paused session as on the live line. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PickEntryTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private val loads = CopyOnWriteArrayList<JSONObject>()
    private val here = FakeHere()
    private val desk = JSONObject().put("id", "desk-123").put("run", "main").put("name", "Space Station").put("kind", "computer")

    @Before fun setUp() {
        val lib = Fixtures.load()
        val found = Fixtures.found()[1]
        Recommendations.pretend(emptyList(), listOf(found))
        Web.searchHook = { emptyList() }
        Web.warmHook = {}
        Home.hook = { _, _, _ -> JSONObject() }
        Connect.reset()
        Connect.attach(here)
        Connect.netHook = { method, _, body ->
            if (method == "POST") loads.add(body)
            JSONObject()
        }
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", desk).put("seq", 1)
            .put("track", "satellites").put("playing", false).put("pausedAt", System.currentTimeMillis() - 120_000)))
        Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desk)))
        rule.setContent { StillMusicUi(Playback, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.releases.fetchAlbum = { null }
        ui.releases.fetchArtist = { null }
    }

    @After fun reset() {
        Connect.reset()
        Connect.netHook = null
        Home.hook = null
        Web.searchHook = null
        Web.warmHook = null
        Recommendations.pretend(emptyList(), emptyList())
        Toasts.dismiss()
    }

    private fun load(id: String? = null): JSONObject {
        rule.waitUntil(5000) {
            // Preview preparation posts delivery to Android's main looper outside Compose's clock.
            shadowOf(Looper.getMainLooper()).idle()
            loads.isNotEmpty()
        }
        val command = loads.single()
        assertEquals("load", command.getString("action"))
        assertEquals("desk-123", command.getString("to"))
        assertEquals("main", command.getString("run"))
        if (id != null) assertEquals(id, command.getJSONArray("queue").getString(command.getInt("qi")))
        assertFalse(here.playing)
        return command
    }

    @Test fun homeSuggestionMenuPlaysThePreviewOnThePausedComputer() {
        rule.onNodeWithContentDescription("Cover of Nightfall", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithText("Play").performClick()
        val cmd = load("yt:ZyXwVu98765")
        assertEquals("Nightfall", cmd.getJSONObject("web").getJSONObject("yt:ZyXwVu98765").getString("title"))
        assertEquals("Songs you might like", cmd.getJSONObject("ctx").getString("name"))
    }

    @Test fun homeSuggestionOpensAlbumAndPlayUsesTheSamePlayer() {
        rule.onNodeWithText("Nightfall", useUnmergedTree = true).performTouchInput { click() }
        rule.onNodeWithText("Play").performClick()
        load("yt:ZyXwVu98765")
    }

    private fun captureToast(name: String) {
        val dir = System.getenv("STILL_MUSIC_SHOTS") ?: return
        rule.onNodeWithTag(ToastLook.TAG, useUnmergedTree = true).captureRoboImage("$dir/$name.png")
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rowAndTheConfirmedToastsActionUseTheSelectedSong() {
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.onNodeWithText("Paper Moons").performClick()
        val cmd = load("paper-moons")
        rule.runOnIdle {
            Connect.hear("patch", JSONObject().put("patch", JSONObject(cmd.toString()).put("seq", 2)
                .put("device", desk).put("playing", true).put("track", "paper-moons")))
        }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Play here").assertIsDisplayed()
        captureToast("playing-on-computer")
        rule.onNodeWithText("Play here").performClick()
        rule.runOnIdle {
            assertTrue(here.playing)
            assertEquals("paper-moons", here.queue[here.qi])
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun phoneToastOffersTheComputerInGerman() {
        rule.runOnIdle {
            Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", 2).put("idle", 950)))
            Connect.select(listOf("paper-moons"), 0, "Home", false) {
                Connect.startingHere("paper-moons")
                here.queue = listOf("paper-moons")
                here.play()
            }
        }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Läuft auf diesem Handy").assertIsDisplayed()
        rule.onNodeWithText("Auf Space Station abspielen").assertIsDisplayed()
        captureToast("playing-on-phone-de")
        rule.onNodeWithText("Auf Space Station abspielen").performClick()
        Connect.drain()
        assertEquals("transfer", loads.single().getString("action"))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun headphoneOfferMovesTheSongAndLetsMeSwitchBack() = headphoneOffer("en")

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun headphoneOfferFitsANarrowPhoneInGerman() = headphoneOffer("de")

    private fun headphoneOffer(language: String) {
        rule.runOnIdle {
            Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", 2)
                .put("playing", true).put("at", System.currentTimeMillis()).put("pos", 22.375)))
            shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
                .addOutputDevice(headphones(), true)
        }
        rule.mainClock.advanceTimeBy(700)
        val german = language == "de"
        rule.onNodeWithText(if (german) "AirPods verbunden" else "AirPods connected").assertIsDisplayed()
        val take = rule.onNodeWithText(if (german) "Hier weiterhören" else "Continue here")
        take.assertIsDisplayed()
        captureToast("headphones-connected-$language")
        take.performClick()
        rule.mainClock.advanceTimeBy(700)
        rule.runOnIdle {
            assertTrue(here.playing)
            assertEquals("satellites", here.queue[here.qi])
            assertNull(Connect.remote)
        }
        rule.onNodeWithText(if (german) "Läuft auf AirPods" else "Playing on AirPods").assertIsDisplayed()
        val back = rule.onNodeWithText(if (german) "Auf Space Station abspielen" else "Play on Space Station")
        back.assertIsDisplayed()
        captureToast("headphones-playing-$language")
        back.performClick()
        Connect.drain()
        assertEquals("transfer", loads.single().getString("action"))
    }

    @Test fun playlistPlaySendsTheList() {
        rule.runOnIdle { ui.push(Route.Playlist("pl-sunday")) }
        rule.onNodeWithText("Play").performClick()
        assertEquals(4, load("glass-garden").getJSONArray("queue").length())
    }

    @Test fun searchResult() {
        rule.runOnIdle { ui.openSearch(SearchAt.Top) }
        rule.mainClock.advanceTimeBy(800)
        rule.onNode(hasSetTextAction()).performTextInput("polaroid")
        rule.mainClock.advanceTimeBy(1600)
        rule.onNodeWithText("Polaroid").performClick()
        load("polaroid")
    }

    @Test fun radio() {
        Listening.prepare(ui.library.now.tracks.mapIndexed { i, t ->
            val vector = Listening.pack(FloatArray(8) { k -> if (k == i % 8) 1f else 0.2f })
            Track(JSONObject(t.raw.toString()).put("clap", vector).put("eg", vector))
        })
        rule.runOnIdle { startRadio(ui, Fixtures.t("night-drive"), "Radio") }
        load("night-drive")
    }

    @Test fun freeplay() {
        rule.onNodeWithTag("freeplay").performClick()
        assertEquals("freeplay", load().getJSONObject("ctx").getString("key"))
    }
}
