package app.still.music

import app.still.kit.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.centerX
import androidx.compose.ui.test.centerY
import androidx.compose.ui.semantics.Role
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.kit.StillGlyph
import app.still.music.ui.LocalFeel
import app.still.music.ui.NowMath
import app.still.kit.PillButton
import app.still.music.ui.Route
import app.still.kit.Segmented
import app.still.music.ui.SoundSlider
import app.still.music.ui.StillMusicUi
import app.still.kit.StillThemed
import app.still.kit.SwitchRow
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import app.still.music.ui.expandArmed
import app.still.music.ui.expandArmedStep
import app.still.kit.rememberFeel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every control answers in the hand: the shared components click through to the view's own haptic constants. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class HapticsTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var view: View
    private lateinit var ui: Ui
    private val deck = FakeDeck()

    private fun last() = shadowOf(view).lastHapticFeedbackPerformed()
    private fun clear() { view.performHapticFeedback(-1) }

    @Before fun setUp() { Sound.useHaptics(true) }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            view = LocalView.current
            StillThemed("oled") { CompositionLocalProvider(LocalFeel provides rememberFeel()) { content() } }
        }
        rule.waitForIdle()
        clear()
    }

    @Test fun buttonPressIsALightTap() {
        show { PillButton("Go", {}) }
        rule.onNodeWithText("Go").performClick()
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, last())
    }

/** DESIGN.md, Haptics: "Button and row tap: a light tap on press". The finger landing taps; lifting adds nothing. */
    @Test fun aButtonTapsAsTheFingerLandsNotAsItLifts() {
        var clicks = 0
        show { PillButton("Go", { clicks++ }) }
        rule.onNodeWithText("Go").performTouchInput { down(center) }
        rule.waitForIdle()
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, last())
        assertEquals(0, clicks)
        clear()
        rule.onNodeWithText("Go").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(1, clicks)
        assertEquals(-1, last())
    }

    @Test fun switchTicksWhenItFlips() {
        var on by mutableStateOf(false)
        show { SwitchRow(StillGlyph.Settings, "Loud", null, on) { on = it } }
        rule.onNodeWithText("Loud").performClick()
        assertTrue(on)
        assertEquals(HapticFeedbackConstants.TOGGLE_ON, last())
        clear()
        rule.onNodeWithText("Loud").performClick()
        assertFalse(on)
        assertEquals(HapticFeedbackConstants.TOGGLE_OFF, last())
    }

    @Test fun segmentTicksOnAChangeAndStaysQuietOnTheChosenOne() {
        var chosen by mutableStateOf(0)
        show { Segmented(listOf("One", "Two"), chosen, { chosen = it }) }
        rule.onNodeWithContentDescription("One").performClick()
        assertEquals(-1, last())
        rule.onNodeWithContentDescription("Two").performClick()
        assertEquals(1, chosen)
        assertEquals(Tactile.constant(Tap.Segment), last())
        if (Build.VERSION.SDK_INT >= 34) assertEquals(HapticFeedbackConstants.SEGMENT_TICK, last())
    }

    @Test fun sliderTicksAlongTheTrackAndLandsFirmAtItsEnd() {
        var v by mutableStateOf(0.5f)
        show { SoundSlider("Feed", "x", v, 0f, 1f, origin = 0f, detents = listOf(0f), perUnit = 100, onMove = { v = it }, onDone = {}) }
        // A step along the track: a plain tick.
        rule.onNodeWithContentDescription("Feed").performTouchInput { swipeRight(startX = centerX, endX = centerX + width * 0.2f, durationMillis = 200) }
        assertEquals(HapticFeedbackConstants.SEGMENT_TICK, last())
        // Dragged to the end: firmer.
        clear()
        rule.onNodeWithContentDescription("Feed").performTouchInput { swipeRight(startX = centerX, endX = width.toFloat(), durationMillis = 200) }
        assertEquals(1f, v, 0f)
        assertEquals(Tactile.constant(Tap.Arm), last())
    }

    @Test fun nothingWhenFeelYourSwipesIsOff() {
        Sound.useHaptics(false)
        show { PillButton("Go", {}) }
        rule.onNodeWithText("Go").performClick()
        assertEquals(-1, last())
    }

    @Test fun constantsFollowTheRuleOnEveryAndroid() {
        assertEquals(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE, Tactile.constant(Tap.Arm, 34))
        assertEquals(HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE, Tactile.constant(Tap.Disarm, 34))
        assertEquals(HapticFeedbackConstants.SEGMENT_TICK, Tactile.constant(Tap.Segment, 34))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Tactile.constant(Tap.Segment, 31))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, Tactile.constant(Tap.Long, 31))
        assertEquals(HapticFeedbackConstants.CONFIRM, Tactile.constant(Tap.Confirm, 31))
        assertEquals(HapticFeedbackConstants.REJECT, Tactile.constant(Tap.Reject, 31))
        assertEquals(Tap.On, Tactile.forRole(Role.Switch))
        assertEquals(Tap.On, Tactile.flip(true))
        assertEquals(Tap.Off, Tactile.flip(false))
        assertEquals(Tap.Segment, Tactile.forRole(Role.RadioButton))
        assertEquals(Tap.Press, Tactile.forRole(Role.Button))
    }

    /** CLOCK_TICK is a texture tick from Android 14, faint or silent on many phones: no control may use it. */
    @Test fun nothingIsAClockTickOnAnyAndroid() {
        for (sdk in 31..37) for (tap in Tap.entries) {
            assertTrue("$tap on $sdk", Tactile.constant(tap, sdk) != HapticFeedbackConstants.CLOCK_TICK)
            assertTrue("$tap on $sdk", Tactile.constant(tap, sdk) != HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
        }
    }

    @Test fun switchesFlipWithAndroidsToggleHaptics() {
        assertEquals(HapticFeedbackConstants.TOGGLE_ON, Tactile.constant(Tap.On, 34))
        assertEquals(HapticFeedbackConstants.TOGGLE_OFF, Tactile.constant(Tap.Off, 34))
        assertEquals(HapticFeedbackConstants.TOGGLE_ON, Tactile.constant(Tap.On, 36))
        assertEquals(HapticFeedbackConstants.TOGGLE_OFF, Tactile.constant(Tap.Off, 36))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Tactile.constant(Tap.On, 33))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Tactile.constant(Tap.Off, 31))
    }

    @Test fun theLightOnesAreFeltOnEveryAndroid() {
        for (tap in listOf(Tap.Tick, Tap.Segment)) {
            assertEquals(HapticFeedbackConstants.SEGMENT_TICK, Tactile.constant(tap, 34))
            assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Tactile.constant(tap, 33))
        }
        assertEquals(HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE, Tactile.constant(Tap.Disarm, 34))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Tactile.constant(Tap.Disarm, 31))
        assertEquals(HapticFeedbackConstants.DRAG_START, Tactile.constant(Tap.Lift, 34))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, Tactile.constant(Tap.Lift, 33))
    }

    @Test fun seekTicksOnlyOnTenSecondMarks() {
        val d = 200_000L
        assertFalse(NowMath.seekMarkCrossed(0.101f, 0.102f, d))
        assertTrue(NowMath.seekMarkCrossed(0.049f, 0.051f, d))
        assertTrue(NowMath.seekMarkCrossed(0.01f, 0f, d))
        assertTrue(NowMath.seekMarkCrossed(0.99f, 1f, d))
        assertFalse(NowMath.seekMarkCrossed(0.5f, 0.5f, d))
    }

    @Test fun openingThresholdKeepsEightDpOfMargin() {
        val m = 0.05f
        val c = app.still.music.ui.PlayerCommit
        // Opening: armed past the commit line, and only disarmed once back under it by the margin.
        assertTrue(expandArmedStep(c + 0.01f, false, false, m))
        assertTrue(expandArmedStep(c - 0.02f, false, true, m))
        assertFalse(expandArmedStep(c - 0.06f, false, true, m))
        assertFalse(expandArmedStep(c - 0.01f, false, false, m))
        // Closing mirrors it.
        assertTrue(expandArmedStep(1f - c - 0.01f, true, false, m))
        assertTrue(expandArmedStep(1f - c + 0.02f, true, true, m))
        assertFalse(expandArmedStep(1f - c + 0.06f, true, true, m))
        assertEquals(expandArmed(0.5f, false), expandArmedStep(0.5f, false, false, m))
    }

    /** The big view: the haptic is at the start of the motion, never as it lands. */
    private fun showApp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        clear()
    }

    private fun mini() = rule.onNodeWithContentDescription("Night Drive, Neon Harbor")

    @Test fun tappingThePillTapsAtOnceNotAtTheEnd() {
        showApp()
        rule.mainClock.autoAdvance = false
        mini().performClick()
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, last())
        assertTrue("still on its way", ui.expand.value < 1f)
        clear()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertEquals("nothing as it lands", -1, last())
    }

    @Test fun pullingUpArmsOnceAndSilentWhenItLands() {
        showApp()
        rule.mainClock.autoAdvance = false
        // Past the sheets' 35 % of the travel (about 900 px here), slowly.
        mini().performTouchInput { swipeUp(startY = centerY, endY = centerY - 1200f, durationMillis = 1000) }
        assertEquals(Tactile.constant(Tap.Arm), last())
        clear()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertEquals("nothing as it lands", -1, last())
    }

    @Test fun aFlingThatNeverArmsTicksAsItLetsGo() {
        showApp()
        rule.mainClock.autoAdvance = false
        mini().performTouchInput { swipeUp(startY = centerY, endY = centerY - 140f, durationMillis = 30) }
        assertEquals(Tactile.constant(Tap.Tick), last())
        clear()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1f, ui.expand.value, 0.001f)
        assertEquals(-1, last())
    }
}
