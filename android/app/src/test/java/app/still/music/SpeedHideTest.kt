package app.still.music

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.SPEED_ROW
import app.still.music.ui.StillMusicUi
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
 * Speed and reverb put away from Now Playing's ⋯ menu (December 2026): the item is there only while the setting
 * is on, says what a tap does, hides and shows the row (folding, the cover taking its room), keeps the speed and the
 * reverb playing, remembers itself, and starts shown when the setting is switched again. While hidden, a quiet
 * "0.85x · Reverb" sits between the times. Shots: STILL_MUSIC_SHOTS/speed-hide.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class SpeedHideTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val song = "night-drive"
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/speed-hide"
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun setUp() {
        Speed.init(context)
        Toasts.dismiss()
        Speed.usePerSong(false); Speed.usePerSongReverb(false)
        Speed.set(null, 0.85f); Speed.setReverb(null, 0.3f)
        Speed.useShown(true)
        deck.currentId = song; deck.durationMs = 214_000; deck.position = 74_000; deck.playing = true
        deck.from = "Road trip"
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        Speed.useShown(false); Speed.set(null, 1f); Speed.setReverb(null, 0f)
    }

    private fun show() {
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        settle()
    }

    private fun settle() { repeat(12) { rule.mainClock.advanceTimeBy(100) }; rule.waitForIdle() }
    private fun menu() { rule.runOnUiThread { ui.openPlayerMenu(ui.library.now.track(song)!!) }; settle() }
    private fun closeMenu() { rule.runOnUiThread { ui.menu = null }; settle() }
    private fun said(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun has(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun cover(): Rect = rule.onNodeWithTag("big:$song", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/$name.png")
    private fun saved() = context.getSharedPreferences("still", Context.MODE_PRIVATE).getBoolean("speed-hidden", false)

    @Test fun theItemIsThereOnlyWhileTheSettingIsOn() {
        show()
        menu()
        assertTrue(said("Hide speed and reverb"))
        assertFalse(said("Show speed and reverb"))
        shot("menu-hide-en")
        closeMenu()
        rule.runOnUiThread { Speed.useShown(false) }
        menu()
        assertFalse(said("Hide speed and reverb"))
        assertFalse(said("Show speed and reverb"))
    }

    @Test fun hidingFoldsTheRowKeepsTheEffectsAndShowsTheCue() {
        show()
        val withRow = cover()
        assertTrue(has("speedRow"))
        assertFalse(has("speedCue"))
        menu()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Hide speed and reverb").performClick()
        // On its way: the row partly folded, the cover partly grown.
        rule.mainClock.advanceTimeBy(64)
        rule.waitForIdle()
        val dp = rule.density.density
        val mid = rule.onNodeWithTag("speedRow", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val partly = cover()
        rule.mainClock.autoAdvance = true
        settle()
        assertFalse(has("speedRow"))
        val without = cover()
        // The row's room goes to the cover: on this phone it is already as wide as it gets, so the rhythm moves it down.
        assertTrue("cover $withRow to $without", without.top > withRow.top + 1f && without.width >= withRow.width)
        assertTrue("mid fold: cover $partly", partly.top > withRow.top && partly.top < without.top)
        assertTrue("mid fold: row clip ${mid.height / dp}", mid.height / dp > 0f && mid.height / dp <= SPEED_ROW)
        // The effects play on as they were.
        assertEquals(0.85f, Speed.of(song), 0f)
        assertEquals(0.3f, Speed.reverbOf(song), 0f)
        assertTrue(Speed.shown)
        // The quiet cue between the times.
        assertEquals("0.85x · Reverb", rule.onNodeWithTag("speedCue", useUnmergedTree = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text)
        shot("now-hidden")
        // The cover has the room it has with the setting off.
        rule.runOnUiThread { Speed.useShown(false) }
        settle()
        val off = cover()
        assertEquals(off.width, without.width, 1f)
        assertEquals(off.top, without.top, 1f)
        rule.runOnUiThread { Speed.useShown(true); Speed.useHidden(true) }
        settle()
        // Back from the same item, its label now the other way round.
        menu()
        assertTrue(said("Show speed and reverb"))
        rule.onNodeWithText("Show speed and reverb").performClick()
        settle()
        assertTrue(has("speedRow"))
        assertFalse(has("speedCue"))
        assertEquals(withRow.width, cover().width, 1f)
        assertEquals(withRow.top, cover().top, 1f)
    }

    @Test fun noCueWhenNothingIsChanged() {
        Speed.set(null, 1f); Speed.setReverb(null, 0f)
        Speed.useHidden(true)
        show()
        assertFalse(has("speedRow"))
        assertFalse(has("speedCue"))
        rule.runOnUiThread { Speed.setReverb(null, 0.2f) }
        settle()
        assertEquals("Reverb", rule.onNodeWithTag("speedCue", useUnmergedTree = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text)
    }

    @Test fun hiddenIsRememberedAndTheSettingStartsItShown() {
        Speed.useHidden(true)
        assertTrue(saved())
        // A restart reads it back.
        Speed.init(context)
        assertTrue(Speed.hidden)
        assertFalse(Speed.visible)
        assertEquals(0.85f, Speed.of(song), 0f)
        // Off and on again: shown.
        Speed.useShown(false)
        Speed.useShown(true)
        assertFalse(Speed.hidden)
        assertTrue(Speed.visible)
        assertFalse(saved())
        Speed.init(context)
        assertTrue(Speed.visible)
    }

    @Test @Config(qualifiers = "de-rDE-w412dp-h915dp-xxhdpi")
    fun germanLabels() {
        show()
        menu()
        assertTrue(said("Tempo und Hall ausblenden"))
        shot("menu-hide-de")
        rule.onNodeWithText("Tempo und Hall ausblenden").performClick()
        settle()
        menu()
        assertTrue(said("Tempo und Hall einblenden"))
        shot("menu-show-de")
    }
}
