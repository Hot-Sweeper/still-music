package app.still.music

import app.still.kit.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.ToastLook
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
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
import java.io.File

/**
 * Settings, Playback's two rows and the goosebumps star (STILL_MUSIC_SHOTS/goosebumps): the star beside the gem in the
 * mini player and Now Playing, off, on and filled, and the toast it says itself in.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class GoosebumpsShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/goosebumps"

    @Before fun setUp() {
        ShuffleMemory.reset()
        Toasts.dismiss()
        Sound.useHaptics(false)
        deck.currentId = "satellites"; deck.durationMs = 228_000; deck.position = 61_000; deck.playing = true
        deck.from = "Road trip"
        deck.upNext = listOf("paper-moons", "blue-hour").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        // Night Drive played, then Satellites: the moment the star keeps.
        ShuffleMemory.arrived("night-drive")
        ShuffleMemory.arrived("satellites")
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        ShuffleMemory.reset()
        Toasts.dismiss()
        Sound.useTheme("oled")
    }

    private fun show(theme: String = "oled", open: Boolean = false) {
        val lib = Fixtures.load()
        Sound.useTheme(theme)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        if (open) {
            rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
            rule.waitForIdle()
        }
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    @Test fun miniPlayer() {
        ShuffleMemory.useButton(false)
        show()
        rule.onNodeWithTag("star:mini").assertDoesNotExist()
        shot("mini-off")
        rule.runOnUiThread { ShuffleMemory.useButton(true) }
        rule.waitForIdle()
        val star = rule.onNodeWithTag("star:mini")
        star.assertIsNotSelected()
        val s = star.fetchSemanticsNode().boundsInRoot
        val gem = rule.onAllNodes(hasContentDescription(StillMusicApp.text(R.string.unlike))).fetchSemanticsNodes()
            .minBy { kotlin.math.abs(it.boundsInRoot.center.y - s.center.y) }.boundsInRoot
        assertEquals(gem.height, s.height, 1f)
        assertEquals(gem.center.y, s.center.y, 1f)
        assertEquals(gem.left, s.right, 1f)
        assertEquals(48f * rule.density.density, s.width, 1f)
        shot("mini-on")
        star.performTouchInput { click() }
        rule.waitForIdle()
        // The press is the star's: the pill's own touch area (open the player) leaves it free.
        assertEquals(0f, ui.expand.value)
        star.assertIsSelected()
        assertTrue(ShuffleMemory.isOn("night-drive>satellites"))
        Toasts.dismiss()
        shot("mini-filled")
    }

    @Test fun nowPlaying() {
        ShuffleMemory.useButton(false)
        show(open = true)
        rule.onNodeWithTag("star:now playing").assertDoesNotExist()
        shot("now-off")
        rule.runOnUiThread { ShuffleMemory.useButton(true) }
        rule.waitForIdle()
        val star = rule.onNodeWithTag("star:now playing")
        star.assertIsNotSelected()
        // Beside the gem: the same size, on the same line, just before it.
        val s = star.fetchSemanticsNode().boundsInRoot
        val gem = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(StillMusicApp.text(R.string.unlike))).fetchSemanticsNodes()
            .map { it.boundsInRoot }.minBy { kotlin.math.abs(it.center.y - s.center.y) }
        assertEquals(gem.height, s.height, 1f)
        assertEquals(gem.center.y, s.center.y, 1f)
        assertTrue(s.right <= gem.left + 1f)
        shot("now-on")
        star.performClick()
        rule.waitForIdle()
        star.assertIsSelected()
        Toasts.dismiss()
        shot("now-filled")
        // Pressed again, the moment is taken back.
        star.performClick()
        rule.waitForIdle()
        star.assertIsNotSelected()
        assertFalse(ShuffleMemory.isOn("night-drive>satellites"))
    }

    @Test fun keepsThePairOfTheDeviceThatPlays() {
        show()
        rule.runOnUiThread { deck.playingOn = Device("desk-studio", "Studio", "computer"); deck.previousId = "blue-hour" }
        rule.waitForIdle()
        rule.onNodeWithTag("star:mini").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("star:mini").assertIsSelected()
        assertTrue(ShuffleMemory.isOn("blue-hour>satellites"))
        assertFalse(ShuffleMemory.isOn("night-drive>satellites"))
    }

    private fun toast(theme: String, lang: String, words: String) {
        ShuffleMemory.useButton(true)
        show(theme)
        rule.onNodeWithTag("star:mini").performClick()
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        assertEquals(words, Toasts.shown?.text)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(words), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertTrue(it(layouts))
        }
        val text = layouts.single()
        assertFalse(text.isLineEllipsized(text.lineCount - 1))
        rule.onNodeWithTag(ToastLook.TAG, useUnmergedTree = true).captureRoboImage("$dir/toast-$lang-$theme.png")
        rule.onRoot().captureRoboImage("$dir/toast-$lang-$theme-screen.png")
        // Undo takes the moment back.
        rule.onNode(hasText(StillMusicApp.text(R.string.undo)) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertFalse(ShuffleMemory.isOn("night-drive>satellites"))
        rule.onNodeWithTag("star:mini").assertIsNotSelected()
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun toastEnglish() = toast("oled", "en", "Goosebumps saved. \"Satellites\" will follow \"Night Drive\" again")

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun toastLight() = toast("light", "en", "Goosebumps saved. \"Satellites\" will follow \"Night Drive\" again")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun toastGerman() = toast("dark", "de", "Gänsehaut gespeichert. „Satellites“ folgt wieder auf „Night Drive“")

    private fun row(title: String) = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(title) and hasClickAction())

    private fun settings(theme: String, lang: String, remembers: String, button: String) {
        show(theme)
        rule.runOnIdle { ui.push(Route.Settings) }
        row(StillMusicApp.text(SettingsPage.Sound.title)).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(Route.Preferences(SettingsPage.Sound), ui.stack().last()) }
        row(remembers).performScrollTo()
        row(button).performScrollTo()
        // Scrolled into the list's view the row still sits under the mini player: on up past it, as a finger would.
        rule.onNode(hasTestTag("settings-list")).performTouchInput { swipeUp(startY = centerY + 120f * density, endY = centerY - 120f * density, durationMillis = 800) }
        rule.waitForIdle()
        val mini = rule.onAllNodes(hasContentDescription("Satellites, Mara Vale") and hasClickAction()).fetchSemanticsNodes().single().boundsInRoot
        assertTrue(row(button).fetchSemanticsNode().boundsInRoot.bottom <= mini.top)
        assertTrue(row(remembers).fetchSemanticsNode().boundsInRoot.top >= 0f)
        assertTrue(ShuffleMemory.remembers)
        assertTrue(ShuffleMemory.button)
        shot("settings-$lang-$theme")
        // The whole row is the switch.
        row(button).performClick()
        rule.runOnIdle { assertFalse(ShuffleMemory.button) }
        row(remembers).performClick()
        rule.runOnIdle { assertFalse(ShuffleMemory.remembers) }
        shot("settings-$lang-$theme-flipped")
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun settingsEnglish() = settings("oled", "en", "Shuffle remembers", "Goosebumps button")

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun settingsLight() = settings("light", "en", "Shuffle remembers", "Goosebumps button")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun settingsGerman() = settings("dark", "de", "Zufall merkt sich, was lief", "Gänsehaut-Taste")
}
