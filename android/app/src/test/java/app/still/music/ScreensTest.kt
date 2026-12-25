package app.still.music

import app.still.kit.*
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens, drawn on the computer at a Pixel 10 Pro XL's size and kept as
 * pictures (Roborazzi) for a person to look at. No phone, no emulator.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.found(Fixtures.found()[1]), Recent.Entry.artist("Neon Harbor"), Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.song("paper-moons")))
        deck.currentId = "night-drive"
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water").mapIndexed { i, id -> QueueEntry(id, i + 1, i == 0) }
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
    }

    private fun show(theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    @Test fun home() { show(); shot("01-home") }

    @Test fun homeLight() { show("light"); shot("02-home-light") }

    @Test fun searchEmpty() {
        show(); ui.select(Page.Search); shot("03-search-empty")
    }

    @Test fun searchTyped() {
        deck.currentId = "yt:ZyXwVu98765"; deck.loading = true
        Previews.idOf(Fixtures.found()[1])
        show(); ui.select(Page.Search)
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Night Swim").fetchSemanticsNodes().isNotEmpty() }
        shot("04-search-results")
    }

    @Test fun library() { show(); ui.select(Page.Library); shot("05-library") }

    @Test fun playlist() {
        show(); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); shot("06-playlist")
    }

    @Test fun album() {
        show(); ui.push(Route.Album("Coastline|Neon Harbor")); shot("07-album")
    }

    @Test fun nowPlaying() {
        show(); onUi { ui.expand.snapTo(1f) }; shot("08-now-playing")
    }

    @Test fun nowPlayingHalfway() {
        show(); onUi { ui.expand.snapTo(0.42f) }; shot("09-player-opening")
    }

    // Closing: the scrubber and the buttons stay inside the shrinking surface.
    @Test fun nowPlayingClosing() {
        show(); onUi { ui.expand.snapTo(0.67f) }; shot("09b-player-closing")
    }

    @Test fun queue() {
        show(); onUi { ui.expand.snapTo(1f) }
        rule.openPanel("Queue")
        rule.mainClock.advanceTimeBy(600)
        shot("10-queue")
    }

    @Test fun lyrics() {
        LyricsReader.put("night-drive", Lyrics.of(Fixtures.LRC))
        deck.position = 31_000
        show(); onUi { ui.expand.snapTo(1f) }
        rule.openPanel("Lyrics")
        rule.mainClock.advanceTimeBy(600)
        shot("11-lyrics")
    }

    @Test fun songMenu() {
        show(); rule.runOnUiThread { ui.menu = Fixtures.t("glass-garden") }
        rule.mainClock.advanceTimeBy(600)
        shot("12-song-menu")
    }

    @Test fun rowSwipe() {
        show(); ui.push(Route.AllSongs); rule.waitForIdle()
        rule.onAllNodes(hasText("Low Tide"))[0].performTouchInput { pullRow(1, lift = false) }
        shot("13-swipe-play-next")
        rule.onAllNodes(hasText("Low Tide"))[0].performTouchInput { up() }
    }

    @Test fun settings() { show(); ui.push(Route.Settings); shot("14-settings") }

    private val studio = Device("desk-studio", "Studio", "computer")

    @Test fun connectMini() {
        // Still Connect: the computer plays, the mini player says where.
        deck.playingOn = studio; deck.otherDevices = listOf(studio)
        show(); shot("16-connect-mini")
    }

    @Test fun connectNowPlaying() {
        deck.playingOn = studio; deck.otherDevices = listOf(studio)
        show(); onUi { ui.expand.snapTo(1f) }; shot("17-connect-now-playing")
    }

    @Test fun connectNowPlayingLight() {
        deck.playingOn = studio; deck.otherDevices = listOf(studio)
        show("light"); onUi { ui.expand.snapTo(1f) }; shot("18-connect-now-playing-light")
    }

    @Test fun connectPlayOn() {
        deck.otherDevices = listOf(studio, Device("desk-office", "Office laptop", "computer"))
        show(); onUi { ui.expand.snapTo(1f) }
        rule.onNodeWithContentDescription("Play on another device").performClick()
        rule.mainClock.advanceTimeBy(600)
        shot("19-connect-play-on")
        // Choosing the computer moves the music there.
        rule.onAllNodesWithText("Studio")[0].performClick()
        assertEquals("playOn:Studio", deck.calls.last())
    }

    @Test fun connectPlayOnAlone() {
        show(); onUi { ui.expand.snapTo(1f) }
        rule.onNodeWithContentDescription("Play on another device").performClick()
        rule.mainClock.advanceTimeBy(600)
        shot("20-connect-play-on-alone")
    }

    @Test fun archived() {
        lib.setArchived("low-tide", true); lib.setArchived("polaroid", true)
        show(); ui.select(Page.Library); rule.waitForIdle()
        shot("21-library-with-archived")
        ui.push(Route.Archived); shot("22-archived")
        rule.runOnUiThread { ui.menu = Fixtures.t("low-tide") }
        rule.mainClock.advanceTimeBy(600)
        shot("23-unarchive-menu")
        lib.setArchived("low-tide", false); lib.setArchived("polaroid", false); lib.setArchiveLog(org.json.JSONObject())
    }

    @Test fun soundArtCovers() {
        // Songs without artwork: their covers are drawn from their sound (ArtCovers), as on the desktop.
        val bare = lib.now.tracks.map { if (it.album == "Coastline") Track(org.json.JSONObject(it.raw.toString()).put("id", it.id + "-bare").put("hasCover", false)) else it }
        lib.set(lib.now.copy(tracks = bare, history = lib.now.history.map { if (it in setOf("night-drive", "low-tide", "open-water")) "$it-bare" else it }))
        show()
        rule.mainClock.advanceTimeBy(6000)
        repeat(40) { rule.mainClock.advanceTimeBy(100); Thread.sleep(50) }
        shot("16-sound-art-home")
        ui.push(Route.Album("Coastline|Neon Harbor"))
        repeat(20) { rule.mainClock.advanceTimeBy(100); Thread.sleep(50) }
        shot("16-sound-art-album")
    }

    private fun soundSheet(theme: String, name: String) {
        // A song's own sound: Balance left, Blend ears at 74 %, Volume at its top, its own equalizer warm; fills reach the rounded ends.
        lib.setAdjust("night-drive", Adjust(pan = -0.4f, feed = 0.74f, gain = 6f, eq = listOf(3f, 1.5f, 0f, -1f, -2f, -3f), at = 5))
        show(theme)
        rule.runOnUiThread { app.still.music.ui.SoundSheet.open("night-drive") }
        repeat(10) { rule.mainClock.advanceTimeBy(100) }
        shot(name)
        rule.runOnUiThread { app.still.music.ui.SoundSheet.song = null }
        lib.setAdjust("night-drive", Adjust(at = 6))
    }

    @Test fun soundSheet() = soundSheet("oled", "24-sound-sheet")

    @Test fun soundSheetLight() = soundSheet("light", "24-sound-sheet-light")

    @Test fun soundSheetHeldDot() {
        // A finger on the 1 kHz dot: it grows, fills in and says its value above it; the curve follows.
        lib.setAdjust("night-drive", Adjust(eq = listOf(3f, 1.5f, 0f, -1f, -2f, -3f), at = 5))
        show()
        rule.runOnUiThread { app.still.music.ui.SoundSheet.open("night-drive") }
        repeat(10) { rule.mainClock.advanceTimeBy(100) }
        rule.onNodeWithContentDescription("1k Hz band").performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -9f * density)) }
        }
        repeat(4) { rule.mainClock.advanceTimeBy(100) }
        shot("25-sound-sheet-eq-held")
        rule.onNodeWithContentDescription("1k Hz band").performTouchInput { up() }
        rule.runOnUiThread { app.still.music.ui.SoundSheet.song = null }
        lib.setAdjust("night-drive", Adjust(at = 6))
    }

    @Test fun previewLoading() {
        // A cold song from search: the mini player says it is loading.
        val x = Fixtures.found()[1]
        deck.currentId = Previews.idOf(x); deck.loading = true; deck.from = ""
        show(); shot("15-mini-loading")
    }
}
