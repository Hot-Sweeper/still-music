package app.still.music

import app.still.kit.*
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.PageGlows
import app.still.music.ui.Backdrops
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens on a phone on its side (a Pixel 10 Pro XL, 915 by 412 dp, the camera's cutout on the left) and on a
 * tablet, kept as pictures for a person to look at: every main screen, Now Playing in two columns, the sheets.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
class LandscapeShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/landscape"

    @Before fun setUp() {
        lib = Fixtures.load()
        PageGlows.clear()
        Backdrops.clear()
        Toasts.dismiss()
        Sound.usePageLight("glow")
        Sound.usePlayerLight("")
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.artist("Neon Harbor"), Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.song("paper-moons")))
        deck.currentId = "night-drive"
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water").mapIndexed { i, id -> QueueEntry(id, i + 1, i == 0) }
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        // The phone's camera on the left, as a Pixel held with its top to the left has it.
        TestInsets.left = 44.dp
        TestInsets.top = 28.dp
    }

    @After fun tearDown() {
        TestInsets.left = null; TestInsets.right = null; TestInsets.top = null
        Nav.use(NavLayout.Swipe)
    }

    private fun show(theme: String = "oled", layout: NavLayout = NavLayout.ThreeTabs) {
        Nav.use(layout)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun settle() { repeat(12) { rule.mainClock.advanceTimeBy(100) }; rule.waitForIdle() }

    private fun shot(name: String) {
        settle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    /** Waits for a page's light (made off the main thread). */
    private fun glow() { val v = PageGlows.version; rule.waitUntil(5000) { PageGlows.version != v }; settle() }

    @Test fun home() { show(); shot("01-home") }
    @Test fun homeTwoTabs() { show(layout = NavLayout.TwoTabs); shot("01b-home-two-tabs") }
    @Test fun homeSwipe() { show(layout = NavLayout.Swipe); shot("01c-home-swipe") }
    @Test fun homeLight() { show("light"); shot("02-home-light") }
    @Test fun library() { show(); ui.select(Page.Library); shot("03-library") }

    @Test fun playlist() {
        show(); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glow(); shot("04-playlist")
    }
    @Test fun playlistLight() {
        show("light"); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glow(); shot("04b-playlist-light")
    }
    @Test fun album() { show(); ui.push(Route.Album("Coastline|Neon Harbor")); glow(); shot("05-album") }
    @Test fun albums() { show(); ui.push(Route.Albums); shot("05b-albums") }

    @Test fun search() {
        show(); ui.select(Page.Search); settle()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Songs").fetchSemanticsNodes().isNotEmpty() }
        shot("06-search")
    }
    @Test fun searchOverPage() {
        show(layout = NavLayout.TwoTabs); ui.openSearch(); settle()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Songs").fetchSemanticsNodes().isNotEmpty() }
        shot("06b-search-over-page")
    }

    @Test fun nowPlayingDeep() { Sound.usePlayerLight("deep"); show(); onUi { ui.expand.snapTo(1f) }; rule.waitUntil(5000) { Backdrops.get("night-drive") != null }; shot("07-now-playing-deep") }
    @Test fun nowPlayingGlow() { Sound.usePlayerLight("glow"); show(); onUi { ui.expand.snapTo(1f) }; rule.waitUntil(5000) { Backdrops.get("night-drive") != null }; shot("07b-now-playing-glow") }
    @Test fun nowPlayingOff() { Sound.usePlayerLight("off"); show(); onUi { ui.expand.snapTo(1f) }; shot("07c-now-playing-off") }
    @Test fun nowPlayingLight() { show("light"); onUi { ui.expand.snapTo(1f) }; rule.waitUntil(5000) { Backdrops.get("night-drive") != null }; shot("07d-now-playing-light") }
    @Test fun playerOpening() { Sound.usePlayerLight("off"); show(); onUi { ui.expand.snapTo(0.45f) }; shot("08-player-opening") }

    @Test fun queue() {
        Sound.usePlayerLight("deep"); show(); onUi { ui.expand.snapTo(1f) }
        rule.openPanel("Queue")
        shot("09-queue")
    }
    @Test fun lyrics() {
        LyricsReader.put("night-drive", Lyrics.of(Fixtures.LRC))
        Sound.usePlayerLight("deep"); show(); onUi { ui.expand.snapTo(1f) }
        rule.openPanel("Lyrics")
        shot("09b-lyrics")
    }

    @Test fun soundSheet() {
        lib.setAdjust("night-drive", Adjust(pan = -0.4f, feed = 0.74f, gain = 6f, eq = listOf(3f, 1.5f, 0f, -1f, -2f, -3f), at = 5))
        show()
        rule.runOnUiThread { app.still.music.ui.SoundSheet.open("night-drive") }
        shot("10-sound-sheet")
        rule.runOnUiThread { app.still.music.ui.SoundSheet.song = null }
        lib.setAdjust("night-drive", Adjust(at = 6))
    }
    @Test fun songMenu() { show(); rule.runOnUiThread { ui.menu = Fixtures.t("satellites") }; shot("10b-song-menu") }

    @Test fun settings() { show(); ui.push(Route.Settings); shot("11-settings") }
    @Test fun settingsLight() { show("light"); ui.push(Route.Settings); shot("11b-settings-light") }

    @Test fun toast() { show(); rule.runOnUiThread { Toasts.show("Satellites plays next") }; shot("12-toast") }

    /* ------------------------------------------------------------------ a tablet */

    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    @Test fun tabletHome() { TestInsets.left = null; show(); shot("20-tablet-home") }
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    @Test fun tabletPlaylist() { TestInsets.left = null; show(); ui.push(Route.Playlist(Fixtures.playlistId)); glow(); shot("21-tablet-playlist") }
    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    @Test fun tabletNowPlaying() { TestInsets.left = null; show(); onUi { ui.expand.snapTo(1f) }; rule.waitUntil(5000) { Backdrops.get("night-drive") != null }; shot("22-tablet-now-playing") }
    @Config(qualifiers = "w800dp-h1280dp-port-xhdpi")
    @Test fun tabletUpright() { TestInsets.left = null; show(); shot("23-tablet-upright") }
    @Config(qualifiers = "w800dp-h1280dp-port-xhdpi")
    @Test fun tabletUprightPlayer() { TestInsets.left = null; show(); onUi { ui.expand.snapTo(1f) }; rule.waitUntil(5000) { Backdrops.get("night-drive") != null }; shot("24-tablet-upright-player") }
}
