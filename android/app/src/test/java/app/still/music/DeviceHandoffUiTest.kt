package app.still.music

import app.still.kit.*
import android.media.AudioManager
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.DeviceMorphKey
import app.still.music.ui.DeviceWaitKey
import app.still.music.ui.DEVICE_WAIT_ALPHA
import app.still.music.ui.StillMusicUi
import app.still.kit.StillTokens
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Moving the music as the hand feels and the eye sees it (DeviceMorph.kt): a row in Play on lights with a light tick
 * at once, the device control names the device the music goes to at once (its glyph and name coming in anew within
 * 420 ms) and breathes until the music plays there, then a firmer confirm. Reduced motion: fades only, no breath.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DeviceHandoffUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private lateinit var view: View
    private val dir = (System.getProperty("still.shots") ?: "build/shots")
    private val studio = Device("desk-studio", "Studio", "computer")

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Sound.useHaptics(true)
        deck.currentId = "night-drive"
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.otherDevices = listOf(studio)
        deck.switching = true
    }

    private fun show(theme: String = "oled") {
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
    }

    private fun control(): SemanticsNodeInteraction = rule.onNodeWithTag("deviceControl")
    private fun morph() = control().fetchSemanticsNode().config[DeviceMorphKey]
    private fun breath() = control().fetchSemanticsNode().config[DeviceWaitKey]
    private fun label() = control().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
    private fun haptic() = shadowOf(view).lastHapticFeedbackPerformed()
    private fun clearHaptic() { view.performHapticFeedback(-1) }

    /** Play on open, then a tap on Studio's row (the clock held, so each frame can be looked at). */
    private fun pickStudio(before: (() -> Unit)? = null) {
        rule.mainClock.autoAdvance = false
        control().performClick()
        rule.mainClock.advanceTimeBy(600)
        before?.invoke()
        clearHaptic()
        rule.onNode(hasText("Studio")).performClick()
        rule.mainClock.advanceTimeBy(16)
    }

    @Test fun aTapOnARowLightsItAndTicksAtOnce() {
        show()
        pickStudio()
        assertEquals("a light tick under the finger", Tactile.constant(Tap.Tick), haptic())
        // The row and its check go with the tap, before the music has moved.
        assertTrue(rule.onAllNodes(hasText("Studio") and isSelected()).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodes(hasText("This phone") and isSelected()).fetchSemanticsNodes().isEmpty())
        assertEquals(listOf("playOn:Studio"), deck.calls.filter { it.startsWith("playOn") })
        rule.mainClock.autoAdvance = true
    }

    @Test fun theControlNamesTheTargetAtOnceComesInAnewAndBreathesUntilItPlaysThere() {
        show()
        pickStudio()
        // Named at once, the words just starting to come in.
        assertEquals("Playing on Studio", label())
        assertTrue("just changed: ${morph()}", morph() < 0.4f)
        // They wait while the sheet uncovers them (half its exit), then come in within 420 ms (and the name's 40 ms lag).
        rule.mainClock.advanceTimeBy(StillTokens.sheetExitMs / 2 + 470L)
        assertEquals(1f, morph(), 0.001f)
        // Waiting for Studio: a soft breath, down towards 45 % and back.
        rule.mainClock.advanceTimeBy(700)
        val low = breath()
        assertTrue("breathing: $low", low < 0.8f && low >= DEVICE_WAIT_ALPHA - 0.001f)
        assertTrue("no confirm before it plays there", haptic() != Tactile.constant(Tap.Confirm))
        // Studio plays it: the firmer confirm, the breath settles, the words stay (no second morph).
        rule.runOnUiThread { deck.land() }
        rule.mainClock.advanceTimeBy(16)
        assertEquals(Tactile.constant(Tap.Confirm), haptic())
        rule.mainClock.advanceTimeBy(600)
        assertEquals(1f, breath(), 0.001f)
        assertEquals(1f, morph(), 0.001f)
        assertEquals("Playing on Studio", label())
        rule.mainClock.autoAdvance = true
    }

    @Test fun aSwitchThatDidNotHappenGoesBackQuietlyWithoutAConfirm() {
        show()
        pickStudio()
        rule.mainClock.advanceTimeBy(1500)
        clearHaptic()
        rule.runOnUiThread { deck.land(app.still.music.Handoff.State.Failed) }
        rule.mainClock.advanceTimeBy(16)
        assertEquals("back where it plays", "Play on another device", label())
        assertTrue("came in anew: ${morph()}", morph() < 0.4f)
        rule.mainClock.advanceTimeBy(600)
        assertEquals(1f, breath(), 0.001f)
        assertTrue(haptic() != Tactile.constant(Tap.Confirm))
        rule.mainClock.autoAdvance = true
    }

    @Test fun reducedMotionOnlyFadesAndNeverBreathes() {
        val cr = rule.activity.contentResolver
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val old = Settings.Global.getFloat(cr, scale, 1f)
        try {
            Settings.Global.putFloat(cr, scale, 0f)
            show()
            pickStudio()
            assertEquals("Playing on Studio", label())
            assertTrue("the fade starts at the tap", morph() < 0.4f)
            for (i in 1..12) {
                rule.mainClock.advanceTimeBy(100)
                assertEquals("no breath at ${i * 100} ms", 1f, breath(), 0.001f)
            }
            assertEquals(1f, morph(), 0.001f)
        } finally {
            rule.mainClock.autoAdvance = true
            Settings.Global.putFloat(cr, scale, old)
        }
    }

    /* -------------------------------------------------------------- pictures */

    private fun pill(name: String) = control().captureRoboImage("$dir/handoff-pill-$name.png")
    private fun screen(name: String) = rule.onRoot().captureRoboImage("$dir/handoff-row-$name.png")

    @Test fun airPodsPickerEnglish() = airPodsPicker("en", "oled")

    @Test @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun airPodsPickerGerman() = airPodsPicker("de", "light")

    @Test fun airPodsPickerDark() = airPodsPicker("en", "dark")

    private fun airPodsPicker(language: String, theme: String) {
        val audio = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
        val pods = headphones(name = "AirPods Pro")
        val computer = studio.copy(name = "Space Station")
        val phone = if (language == "de") "Dieses Handy" else "This phone"
        deck.otherDevices = listOf(computer)
        Connect.attach(FakeHere())
        try {
            show(theme)
            rule.runOnIdle { audio.addOutputDevice(pods, true) }
            rule.mainClock.advanceTimeBy(600)
            assertEquals(if (language == "de") "Läuft auf AirPods Pro" else "Playing on AirPods Pro", label())
            rule.runOnIdle { deck.playingOn = computer }
            rule.mainClock.advanceTimeBy(600)
            control().performClick()
            rule.mainClock.advanceTimeBy(600)
            rule.onNode(hasText("AirPods Pro")).assertIsDisplayed()
            rule.onNode(hasText(computer.name) and isSelected()).assertIsDisplayed()
            screen("airpods-$language-$theme")
            rule.runOnIdle { audio.removeOutputDevice(pods, true) }
            rule.mainClock.advanceTimeBy(600)
            rule.onNode(hasText(phone)).assertIsDisplayed()
            rule.onNode(hasText("AirPods Pro")).assertDoesNotExist()
        } finally {
            Connect.reset()
        }
    }

    @Test fun shotsPillMorph() {
        show()
        rule.mainClock.autoAdvance = false
        pill("0-rest")
        control().performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.runOnUiThread { ui.devices = false; deck.playOn(studio) }
        // The sheet goes; the pill names Studio at once and its words come in.
        var at = 0L
        for (t in listOf(16L, 100L, 160L, 220L, 300L, 420L, 600L)) {
            rule.mainClock.advanceTimeBy(t - at); at = t
            pill("1-morph-${t}ms")
        }
        rule.mainClock.advanceTimeBy(1500 - at)
        pill("2-breath-low")
        rule.runOnUiThread { deck.land() }
        rule.mainClock.advanceTimeBy(1500)
        pill("3-there")
        rule.mainClock.autoAdvance = true
    }

    @Test fun shotsRowTap() {
        show()
        rule.mainClock.autoAdvance = false
        control().performClick()
        rule.mainClock.advanceTimeBy(600)
        screen("0-open")
        rule.onNode(hasText("Studio")).performClick()
        var at = 0L
        for (t in listOf(16L, 60L, 120L, 200L, 400L)) {
            rule.mainClock.advanceTimeBy(t - at); at = t
            screen("1-tap-${t}ms")
        }
        rule.mainClock.autoAdvance = true
    }
}
