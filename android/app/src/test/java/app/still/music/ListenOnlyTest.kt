package app.still.music

import app.still.kit.*
import android.os.Looper
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * A song from search that plays without being kept: Now Playing has Add to library where the gem sits (Search's
 * arrow, the gem's size and press) and no words about it under the title; the tap keeps it by Web.get, busy while
 * it comes, and the gem takes the button's place. Shots: STILL_MUSIC_SHOTS/listen-only.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class ListenOnlyTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/listen-only"
    private lateinit var x: WebSong
    private lateinit var preview: String
    private val release = CountDownLatch(1)

    @Before fun setUp() {
        lib = Fixtures.load()
        x = Fixtures.found()[1]
        Toasts.dismiss()
        ShuffleMemory.reset()
        Sound.useHaptics(false)
        preview = Previews.idOf(x)
        deck.currentId = preview; deck.durationMs = 200_000; deck.position = 42_000; deck.playing = true
        deck.from = "Search"
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        release.countDown()
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); preview !in Web.getting }
        Web.keepHook = null
        ShuffleMemory.reset()
        Toasts.dismiss()
        Sound.useTheme("oled")
    }

    private fun show(theme: String = "oled") {
        Sound.useTheme(theme)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        settle()
    }

    private fun settle(ms: Long = 1200) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun said(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun count(description: String) = rule.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().size

    /** The source keeps the song once the test lets it: a new library song, as Sources.keep adds one. */
    private fun keepOnRelease(): Track {
        val kept = Track(JSONObject().put("id", "kept-nightfall").put("title", x.title).put("artist", x.artist).put("album", x.album).put("duration", 200)
            .put("file", "${x.artist} - ${x.title}.m4a").put(x.prefix, x.id))
        Web.keepHook = {
            check(release.await(10, TimeUnit.SECONDS))
            val l = CountDownLatch(1)
            StillMusicApp.instance.main.post { lib.edit { s -> s.copy(tracks = Library.sortTracks(s.tracks + kept)) }; l.countDown() }
            l.await()
            kept
        }
        return kept
    }

    private fun listenOnly(theme: String, lang: String, add: String) {
        ShuffleMemory.useButton(true)
        show(theme)
        // The button in the gem's place, its label saying what the song is; no gem, no star, no words under the title.
        rule.onNodeWithTag("addToLibrary").assertExists()
        assertEquals(1, count(add))
        assertEquals(0, count(StillMusicApp.text(R.string.like)))
        rule.onNodeWithTag("star:now playing").assertDoesNotExist()
        rule.onNodeWithTag("star:mini").assertDoesNotExist()
        assertTrue(rule.onAllNodes(hasText(x.artist)).fetchSemanticsNodes().isNotEmpty())
        assertFalse(said("Listening only") || said("not saved") || said("Nur angehört"))
        rule.onRoot().captureRoboImage("$dir/now-$lang-$theme.png")
    }

    @Test fun listenOnlyShowsAddToLibrary() = listenOnly("oled", "en", "Add to library")

    @Test fun listenOnlyLight() = listenOnly("light", "en", "Add to library")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun listenOnlyGerman() = listenOnly("dark", "de", "Zur Mediathek hinzufügen")

    @Test fun aTapKeepsTheSongAndTheGemTakesItsPlace() {
        val kept = keepOnRelease()
        ShuffleMemory.useButton(true)
        show()
        rule.onNodeWithTag("addToLibrary").performClick()
        settle(300)
        // Busy while the source fetches it: the label says so and a second tap does nothing.
        assertTrue(Web.getting[preview] == true)
        rule.onNodeWithContentDescription("Saving to your library").assertIsNotEnabled()
        assertFalse(said("Saving to your library"))
        rule.onRoot().captureRoboImage("$dir/now-en-oled-saving.png")
        release.countDown()
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); preview !in Web.getting }
        settle()
        // Kept, not liked: the gem (empty) and the star are back, the button is gone.
        assertTrue(lib.now.byId.containsKey(kept.id))
        assertEquals(kept.id, lib.now.keptPreview(preview)?.id)
        rule.onNodeWithTag("addToLibrary").assertDoesNotExist()
        assertEquals(1, count(StillMusicApp.text(R.string.like)))
        assertFalse(lib.isLiked(preview))
        rule.onNodeWithTag("star:now playing").assertExists()
        assertEquals("“Nightfall” is in your library.", Toasts.shown?.text)
        Toasts.dismiss()
        settle()
        rule.onRoot().captureRoboImage("$dir/now-en-oled-saved.png")
    }

    @Test fun aFailedKeepLeavesTheButton() {
        Web.keepHook = { null }
        show()
        rule.onNodeWithTag("addToLibrary").performClick()
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); preview !in Web.getting }
        settle()
        rule.onNodeWithTag("addToLibrary").assertExists()
        assertEquals("Could not get “Nightfall”.", Toasts.shown?.text)
    }
}
