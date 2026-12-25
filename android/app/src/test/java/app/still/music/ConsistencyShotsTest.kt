package app.still.music

import app.still.kit.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.ToastLook
import app.still.music.ui.Ui
import app.still.music.ui.queueSong
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Still Music beside the shared Still design (still-ecosystem DESIGN.md): the toast as a true pill, Settings in the
 * shared words with Updates last, and the full player as one of Still's sheets (35 % or 900 dp/s), pictured mid drag.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ConsistencyShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() {
        Toasts.dismiss()
        Sound.useHaptics(false)
        Nav.use(NavLayout.ThreeTabs)
        deck.currentId = "night-drive"; deck.playing = true; deck.durationMs = 214_000; deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        File(dir).mkdirs()
    }

    private fun show(theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, Fixtures.load(), theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun settle(ms: Long = 1000) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun shot(name: String) { rule.waitForIdle(); rule.onRoot().captureRoboImage("$dir/$name.png") }
    private fun pill(name: String) = rule.onNodeWithTag(ToastLook.TAG, useUnmergedTree = true).captureRoboImage("$dir/$name.png")

    @Test fun toastIsATruePill() {
        show()
        rule.runOnUiThread { ui.push(Route.AllSongs) }
        settle()
        rule.runOnUiThread { Toasts.show("Removed from the queue", "Undo") {} }
        settle(1200)
        shot("consistency-toast-undo")
        pill("consistency-toast-undo-pill")
        settle(7000)
        rule.runOnUiThread { Toasts.show("Saved") }
        settle(1200)
        pill("consistency-toast-plain-pill")
        settle(4000)
        val song = Fixtures.tracks.first { it.title == "Low Tide" }
        rule.runOnUiThread { queueSong(deck, song, next = true, StillMusicApp.instance.resources) }
        settle(1500)
        shot("consistency-toast-song")
        pill("consistency-toast-song-pill")
    }

    private fun settingsTopAndBottom(lang: String, last: String) {
        show()
        rule.runOnUiThread { ui.push(Route.Settings) }
        settle(800)
        shot("consistency-settings-top-$lang")
        rule.onNodeWithTag("settings-list").performScrollToNode(hasText(last))
        settle(800)
        shot("consistency-settings-bottom-$lang")
        for (page in listOf(SettingsPage.Appearance, SettingsPage.Navigation, SettingsPage.Devices)) {
            rule.runOnUiThread { ui.push(Route.Preferences(page)) }
            settle(800)
            shot("consistency-settings-${page.name.lowercase()}-$lang")
            rule.runOnUiThread { ui.pop() }
            settle(800)
        }
    }

    @Test fun settingsEnglish() = settingsTopAndBottom("en", "Update by itself")

    @Test @Config(qualifiers = "de-rDE-w412dp-h915dp-xxhdpi")
    fun settingsGerman() = settingsTopAndBottom("de", "Von selbst aktualisieren")

    /** Pulled down slowly to 30 % it is pictured, and let go there it springs back; past 35 % it closes. */
    @Test fun playerSheetMidDragAndItsThreshold() {
        show()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        settle()
        val size = rule.onRoot().fetchSemanticsNode().size
        val dp = rule.density.density
        val from = Offset(size.width * 0.5f, size.height * 0.3f)
        fun pullTo(e: Float) {
            rule.onRoot().performTouchInput { down(from) }
            var n = 0
            // 6 dp every 50 ms: 120 dp/s, far under a flick.
            while (ui.expand.value > e && n++ < 400) rule.onRoot().performTouchInput { moveBy(Offset(0f, 6f * dp), 50) }
        }
        fun letGoStill() {
            rule.onRoot().performTouchInput { moveBy(Offset(0f, 0.5f * dp), 200); up() }
            settle(1500)
        }
        pullTo(0.70f)
        rule.waitForIdle()
        shot("consistency-player-mid-drag")
        letGoStill()
        assertEquals("pulled 30 %, it springs back open", 1f, ui.expand.value, 0f)
        pullTo(0.62f)
        letGoStill()
        assertEquals("pulled past 35 %, it closes", 0f, ui.expand.value, 0f)
    }
}
