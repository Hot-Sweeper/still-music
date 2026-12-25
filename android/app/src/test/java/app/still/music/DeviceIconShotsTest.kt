package app.still.music

import app.still.kit.*
import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Play on and the device control with each device drawn as exactly as can be (December 2026): this phone on
 * AirPods Max, a laptop, a desktop on wired headphones, a tablet; Now Playing's control on AirPods.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DeviceIconShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private val audio get() = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
    private val laptop = Device("mac-1", "MacBook Air", "laptop")
    private val desktop = Device("desk-1", "Space Station", "desktop", out = "headphones-wired")
    private val tablet = Device("tab-1", "Pixel Tablet", "tablet")

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"; deck.playing = true; deck.from = "Road trip"
        deck.durationMs = 214_000; deck.position = 74_000
        deck.otherDevices = listOf(laptop, desktop, tablet)
        File(dir).mkdirs()
        Connect.attach(FakeHere())
    }

    @After fun tearDown() {
        audio.setOutputDevices(listOf(headphones(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Pixel")))
        Connect.refreshOutput()
        Connect.reset()
    }

    private fun show(theme: String) {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
    }

    private fun on(name: String) {
        rule.runOnIdle { audio.addOutputDevice(headphones(TYPE_BLUETOOTH_A2DP, name), true) }
        rule.mainClock.advanceTimeBy(600)
    }

    private fun playOnSheet(theme: String) {
        show(theme)
        on("AirPods Max")
        rule.onNodeWithTag("deviceControl").performClick()
        rule.mainClock.advanceTimeBy(800)
        assertEquals(2, rule.onAllNodes(hasText("AirPods Max")).fetchSemanticsNodes().size)
        // A desktop on wired headphones says so to TalkBack too.
        rule.onNode(hasContentDescription("Wired headphones"), useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$dir/device-icons-play-on-$theme.png")
    }

    @Test fun playOnOled() = playOnSheet("oled")
    @Test fun playOnLight() = playOnSheet("light")

    @Test fun nowPlayingOnAirPods() {
        show("oled")
        on("AirPods Pro")
        val label = rule.onNodeWithTag("deviceControl").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertEquals("Playing on AirPods Pro", label)
        rule.onNodeWithTag("deviceControl").captureRoboImage("$dir/device-icons-chip-airpods.png")
        rule.onRoot().captureRoboImage("$dir/device-icons-now-playing-airpods.png")
        // A laptop that plays through AirPods Max: its glyph is the AirPods Max, its label says so.
        rule.runOnIdle { deck.playingOn = laptop.copy(out = "airpods-max", outName = "AirPods Max") }
        rule.mainClock.advanceTimeBy(800)
        val remote = rule.onNodeWithTag("deviceControl").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertEquals("Playing on MacBook Air, AirPods Max", remote)
        rule.onNodeWithTag("deviceControl").captureRoboImage("$dir/device-icons-chip-laptop-airpods-max.png")
    }
}
