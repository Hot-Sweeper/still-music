package app.still.music

import app.still.kit.*
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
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
 * Settings, Playback, More: Smooth FX transition under New speed for every song (STILL_MUSIC_SHOTS/smooth-fx),
 * shown only while that is on, off by default, the whole row the switch. Dark and light, English and German.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class FxGlideShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/smooth-fx"

    @Before fun setUp() {
        Sound.useHaptics(false)
        Xfade.useOn(true)
        Speed.usePerSong(false); Speed.usePerSongReverb(false); Speed.useSmoothFx(false)
        // Nothing playing: no mini player over the rows near the bottom.
        deck.currentId = null; deck.playing = false
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        Speed.usePerSong(false); Speed.usePerSongReverb(false); Speed.useSmoothFx(false)
        Sound.useTheme("oled")
    }

    private fun row(title: String) = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(title) and hasClickAction())

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun settings(theme: String, lang: String) {
        val lib = Fixtures.load()
        Sound.useTheme(theme)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(Route.Settings) }
        row(StillMusicApp.text(SettingsPage.Sound.title)).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(Route.Preferences(SettingsPage.Sound), ui.stack().last()) }
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        // Playback's fold, named by its note (the page before may still be leaving with a More of its own).
        row(StillMusicApp.text(R.string.playback_more)).performScrollTo().performClick()
        rule.waitForIdle()
        val smooth = StillMusicApp.text(R.string.speed_smooth_fx)
        // Only with New speed for every song.
        row(smooth).assertDoesNotExist()
        row(StillMusicApp.text(R.string.speed_per_song)).performScrollTo().performClick()
        rule.runOnIdle { assertTrue(Speed.perSong) }
        row(smooth).performScrollTo()
        // Clear of the page's bottom fade: the row and its neighbours in the middle of the screen.
        rule.onNode(hasTestTag("settings-list")).performTouchInput { swipeUp(startY = centerY + 250f * density, endY = centerY - 150f * density, durationMillis = 800) }
        rule.waitForIdle()
        assertFalse(Speed.smoothFx)
        shot("settings-$lang-$theme")
        // The whole row is the switch.
        row(smooth).performClick()
        rule.runOnIdle { assertTrue(Speed.smoothFx); assertTrue(Speed.glides()) }
        shot("settings-$lang-$theme-on")
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun settingsDark() = settings("dark", "en")

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun settingsLight() = settings("light", "en")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun settingsGerman() = settings("dark", "de")
}
