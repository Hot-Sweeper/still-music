package app.still.music

import app.still.kit.*
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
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
 * Settings, Playback, More: with New speed for every song and And reverb, a reverb range under it in the speed
 * range's own steppers (5 % a step), shown only while And reverb is on. Each song's reverb stays tied to its
 * speed, mapped into the range; a song with its own reverb keeps it; Smooth FX glides to the mapped value.
 * Shots: STILL_MUSIC_SHOTS/reverb-range.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class ReverbRangeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/reverb-range"

    @Before fun setUp() {
        // Toasts is an object: a toast an earlier class left up (its hide timer went with that test's looper) would
        // sit over the bottom rows and take the taps meant for them.
        Toasts.dismiss()
        Sound.useHaptics(false)
        Xfade.useOn(true)
        reset()
        // What songs play at is asked below: only while Speed and reverb in the player is on does any of it apply.
        Speed.useShown(true)
        deck.currentId = null; deck.playing = false
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        reset()
        Speed.useShown(false)
        Sound.useTheme("oled")
    }

    private fun reset() {
        Speed.usePerSong(false); Speed.usePerSongReverb(false); Speed.useSmoothFx(false)
        Speed.useRange(0.8f, 1.2f); Speed.useReverbRange(Speed.REVERB_LOW, Speed.REVERB_HIGH)
        Speed.seedForTest(42L)
    }

    private fun row(title: String) = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(title) and hasClickAction())
    private fun text(title: String) = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(title))
    private fun button(spoken: String, index: Int) = rule.onAllNodes(hasAnyAncestor(hasTestTag("settings-list")) and hasContentDescription(spoken))[index]

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun open(theme: String) {
        val lib = Fixtures.load()
        Sound.useTheme(theme)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(Route.Settings) }
        row(StillMusicApp.text(SettingsPage.Sound.title)).performScrollTo().performClick()
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        row(StillMusicApp.text(R.string.playback_more)).performScrollTo().performClick()
        rule.waitForIdle()
        row(StillMusicApp.text(R.string.speed_per_song)).performScrollTo().performClick()
        rule.runOnIdle { assertTrue(Speed.perSong) }
    }

    private fun section(lang: String, theme: String) {
        open(theme)
        val least = StillMusicApp.text(R.string.reverb_low)
        // Only with And reverb.
        text(least).assertDoesNotExist()
        row(StillMusicApp.text(R.string.speed_and_reverb)).performScrollTo().performClick()
        rule.runOnIdle { assertTrue(Speed.perSongReverb) }
        text(least).performScrollTo()
        text(StillMusicApp.text(R.string.reverb_high)).performScrollTo()
        // Both ranges in view, clear of the page's bottom fade.
        rule.onNode(hasTestTag("settings-list")).performTouchInput { swipeUp(startY = centerY + 200f * density, endY = centerY - 150f * density, durationMillis = 800) }
        rule.waitForIdle()
        // The defaults: the reverb as it was, 0 % to 75 %.
        val zero = if (lang == "de") "0 %" else "0%"
        val most = if (lang == "de") "75 %" else "75%"
        text(zero).assertExists(); text(most).assertExists()
        shot("settings-$lang-$theme")
    }

    @Test fun settingsDark() = section("en", "dark")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun settingsGerman() = section("de", "dark")

    @Test fun theRowsComeAndGoWithAndReverb() {
        open("dark")
        val least = StillMusicApp.text(R.string.reverb_low)
        val and = StillMusicApp.text(R.string.speed_and_reverb)
        text(least).assertDoesNotExist()
        row(and).performScrollTo().performClick()
        text(least).performScrollTo().assertExists()
        row(and).performScrollTo().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertFalse(Speed.perSongReverb) }
        text(least).assertDoesNotExist()
    }

    @Test fun theSteppersMoveTheRangeAndTheSongsFollow() {
        open("dark")
        row(StillMusicApp.text(R.string.speed_and_reverb)).performScrollTo().performClick()
        text(StillMusicApp.text(R.string.reverb_high)).performScrollTo()
        // Least reverb up four steps: 20 %. Most down one: 70 %.
        repeat(4) { button("More reverb", 0).performClick() }
        button("Less reverb", 1).performClick()
        rule.runOnIdle {
            assertEquals(0.2f, Speed.reverbLow, 1e-6f); assertEquals(0.7f, Speed.reverbHigh, 1e-6f)
        }
        text("Slower songs get more reverb, from 20% to 70%").assertExists()
        // Every song: its own speed, and the reverb tied to it in the new range.
        for (id in listOf("night-drive", "satellites", "paper-moons", "low-tide")) {
            assertEquals(id, Speed.slowedReverb(Speed.of(id), 0.2f, 0.7f), Speed.reverbOf(id), 0f)
            assertTrue(Speed.reverbOf(id) in 0.2f - 1e-5f..0.7f + 1e-5f)
        }
        // The low end can never pass the high one.
        repeat(20) { button("More reverb", 0).performClick() }
        rule.runOnIdle { assertEquals(Speed.reverbHigh, Speed.reverbLow, 0f) }
    }

    @Test fun theSameSongTheSameReverbEveryTime() {
        Speed.usePerSong(true); Speed.usePerSongReverb(true); Speed.useRange(0.5f, 1.5f)
        Speed.useReverbRange(0.3f, 0.9f)
        val first = (0 until 40).map { Speed.reverbOf("song-$it") }
        assertEquals(first, (0 until 40).map { Speed.reverbOf("song-$it") })
        // Not one value for all: the speeds differ, so do the reverbs, all in the range.
        assertTrue(first.toSet().size > 3)
        assertTrue(first.all { it in 0.3f - 1e-5f..0.9f + 1e-5f })
        // A song with its own hand-set reverb keeps it.
        Speed.setReverb("song-1", 0.05f)
        assertEquals(0.05f, Speed.reverbOf("song-1"), 0f)
        Speed.useReverbRange(0.5f, 0.6f)
        assertEquals(0.05f, Speed.reverbOf("song-1"), 0f)
    }

    @Test fun smoothFxGlidesToTheMappedReverb() {
        Speed.usePerSong(true); Speed.usePerSongReverb(true); Speed.useSmoothFx(true)
        Speed.useRange(0.7f, 0.7f); Speed.useReverbRange(0.2f, 0.6f)
        val to = Speed.fxOf("night-drive")
        assertEquals(0.7f, to.speed, 0f)
        assertEquals(0.6f, to.reverb, 1e-5f)
        val g = FxGlide.of(Speed.glides(), Fx(1f, 0f), to, 0L, blendS = 6.0)!!
        assertEquals(to, g.to)
        assertEquals(to.reverb, g.at(g.startMs + g.durMs).reverb, 1e-5f)
    }
}
