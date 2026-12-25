package app.still.music

import app.still.kit.*
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.kit.StillGlyph
import app.still.kit.LocalStill
import app.still.kit.StillSwitch
import app.still.kit.StillThemed
import app.still.kit.SwitchMath
import app.still.kit.SwitchRow
import app.still.kit.SwitchTags
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The switch you can grab (ecosystem DESIGN.md, Switches you can grab): a tap or a slide, one flip each. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SwitchTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    /** A view that keeps every haptic it is asked for, in order. */
    private class Hand(context: Context) : View(context) {
        val taps = mutableListOf<Int>()
        override fun performHapticFeedback(feedbackConstant: Int): Boolean { taps += feedbackConstant; return true }
    }

    private lateinit var hand: Hand
    private var on by mutableStateOf(false)
    private var flips = 0

    @Before fun setUp() { Sound.useHaptics(true); on = false; flips = 0 }

    private fun show(start: Boolean = false, theme: String = "oled") {
        on = start
        hand = Hand(ApplicationProvider.getApplicationContext())
        rule.setContent {
            StillThemed(theme) {
                CompositionLocalProvider(LocalView provides hand) {
                    Box(Modifier.width(412.dp).background(LocalStill.current.c.canvas).padding(16.dp)) {
                        SwitchRow(StillGlyph.Settings, "Loud", "Everything a little louder", on) { on = it; flips++ }
                    }
                }
            }
        }
        rule.waitForIdle()
        hand.taps.clear()
    }

    private fun track() = rule.onNodeWithTag(SwitchTags.TRACK, useUnmergedTree = true)
    private fun knob() = rule.onNodeWithTag(SwitchTags.KNOB, useUnmergedTree = true)
    private fun ticks() = hand.taps.count { it == HapticFeedbackConstants.SEGMENT_TICK }
    private fun dp(v: Float) = v * 3f // xxhdpi

    /** A slow slide of [by] dp from the knob's middle (2 dp a frame, about 125 dp/s), still for a moment, then let go. */
    private fun slide(by: Float, from: Float? = null) {
        track().performTouchInput {
            val x0 = from ?: if (on) width - dp(13f) else dp(13f)
            down(Offset(x0, centerY))
            val steps = (kotlin.math.abs(by) / 2f).toInt()
            repeat(steps) { moveBy(Offset(dp(2f) * kotlin.math.sign(by), 0f), 16) }
            moveBy(Offset.Zero, 80)
            up()
        }
        rule.waitForIdle()
    }

    @Test fun aTapFlipsOnceWithTheToggleHaptic() {
        show()
        rule.onNodeWithText("Loud").performClick()
        rule.waitForIdle()
        assertTrue(on)
        assertEquals(1, flips)
        assertEquals(listOf(HapticFeedbackConstants.TOGGLE_ON), hand.taps)
        hand.taps.clear()
        rule.onNodeWithText("Loud").performClick()
        rule.waitForIdle()
        assertFalse(on)
        assertEquals(2, flips)
        assertEquals(listOf(HapticFeedbackConstants.TOGGLE_OFF), hand.taps)
    }

    @Test fun aTapOnTheSwitchItselfFlipsOnce() {
        show()
        track().performClick()
        rule.waitForIdle()
        assertTrue(on)
        assertEquals(1, flips)
        assertEquals(listOf(HapticFeedbackConstants.TOGGLE_ON), hand.taps)
    }

    @Test fun slidPastTheMiddleItFlipsOnceWithOneTick() {
        show()
        slide(24f)
        assertTrue(on)
        assertEquals(1, flips)
        assertEquals(1, ticks())
        assertEquals(listOf(HapticFeedbackConstants.SEGMENT_TICK, HapticFeedbackConstants.TOGGLE_ON), hand.taps)
        // And back: off again, once.
        hand.taps.clear()
        slide(-24f)
        assertFalse(on)
        assertEquals(2, flips)
        assertEquals(listOf(HapticFeedbackConstants.SEGMENT_TICK, HapticFeedbackConstants.TOGGLE_OFF), hand.taps)
    }

    @Test fun broughtBackBeforeTheMiddleItStays() {
        show()
        track().performTouchInput {
            down(Offset(dp(13f), centerY))
            // Robolectric's touch slop is 16 dp (8 on phones): past it the knob is already over the middle, a tick.
            repeat(10) { moveBy(Offset(dp(2f), 0f), 16) }
            repeat(9) { moveBy(Offset(-dp(2f), 0f), 16) } // back to 2 dp: before the middle again, a tick
            moveBy(Offset.Zero, 80)
            up()
        }
        rule.waitForIdle()
        assertFalse(on)
        assertEquals(0, flips)
        assertEquals(listOf(HapticFeedbackConstants.SEGMENT_TICK, HapticFeedbackConstants.SEGMENT_TICK), hand.taps)
        rule.mainClock.advanceTimeBy(400)
        assertEquals("the knob is home again", 3f, knobInTrack().second, 0.2f)
    }

    @Test fun aFlickGoesWhereItIsSentEvenFromTheFarSide() {
        show(start = true)
        track().performTouchInput {
            down(Offset(width - dp(13f), centerY))
            repeat(6) { moveBy(Offset(dp(2f), 0f), 16) } // held at the on end, past it
            moveBy(Offset.Zero, 60)
            repeat(2) { moveBy(Offset(-dp(5f), 0f), 8) } // a flick back, 600 dp/s; the knob is still on the on side
            up()
        }
        rule.waitForIdle()
        assertFalse(on)
        assertEquals(1, flips)
        assertEquals(listOf(HapticFeedbackConstants.TOGGLE_OFF), hand.taps)
    }

    @Test fun aFastFlickFlips() {
        show()
        track().performTouchInput {
            down(Offset(dp(13f), centerY))
            repeat(2) { moveBy(Offset(dp(6f), 0f), 8) }
            up()
        }
        rule.waitForIdle()
        assertTrue(on)
        assertEquals(1, flips)
    }

    @Test fun theLandingRule() {
        assertTrue(SwitchMath.land(0.6f, 0f))
        assertFalse(SwitchMath.land(0.4f, 0f))
        assertFalse(SwitchMath.land(0.9f, -301f))
        assertTrue(SwitchMath.land(0.1f, 301f))
        assertTrue("a slow push does not override the nearer side", SwitchMath.land(0.6f, -250f))
        assertEquals(0.5f, SwitchMath.follow(false, 6f, 12f), 0f)
        assertEquals(1f, SwitchMath.follow(false, 40f, 12f), 0f)
        assertEquals(0f, SwitchMath.follow(true, -40f, 12f), 0f)
    }

    /** The knob's width and its distance from the track's left edge, in the track's own dp (a pressed row scales to .98). */
    private fun knobInTrack(): Pair<Float, Float> {
        val tr = track().getBoundsInRoot()
        val k = knob().getBoundsInRoot()
        val scale = (tr.right - tr.left).value / 44f
        return ((k.right - k.left).value / scale) to ((k.left - tr.left).value / scale)
    }

    @Test fun heldTheKnobWidensTowardTheMiddle() {
        show()
        val (w0, x0) = knobInTrack()
        assertEquals(20f, w0, 0.2f)
        track().performTouchInput { down(Offset(dp(13f), centerY)) }
        rule.mainClock.advanceTimeBy(300)
        val (w1, x1) = knobInTrack()
        assertEquals(26f, w1, 0.2f)
        assertEquals("it grows toward the middle, its outer edge stays", x0, x1, 0.2f)
        track().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(20f, knobInTrack().first, 0.2f)
    }

    @Test fun heldOnTheOnSideItGrowsLeft() {
        show(start = true)
        val (w0, x0) = knobInTrack()
        track().performTouchInput { down(Offset(width - dp(13f), centerY)) }
        rule.mainClock.advanceTimeBy(300)
        val (w1, x1) = knobInTrack()
        assertEquals(26f, w1, 0.2f)
        assertEquals("its outer edge stays", x0 + w0, x1 + w1, 0.2f)
        track().performTouchInput { up() }
    }

    @Test fun pressingTheRowWidensTheKnobToo() {
        show()
        rule.onNodeWithText("Loud").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(26f, knobInTrack().first, 0.2f)
        rule.onNodeWithText("Loud").performTouchInput { up() }
        rule.waitForIdle()
        assertTrue("and the tap flips it", on)
        assertEquals(1, flips)
    }

    @Test fun talkBackHearsOneSwitchWithItsState() {
        show()
        val switches = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        rule.onAllNodes(switches).assertCountEquals(1)
        rule.onNode(switches).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        rule.onNode(switches).performClick()
        rule.waitForIdle()
        rule.onNode(switches).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    @Test fun reducedMotionLandsWithoutTravel() {
        android.provider.Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<Context>().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f,
        )
        try {
            show()
            rule.mainClock.autoAdvance = false
            rule.onNodeWithText("Loud").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            assertEquals(21f, knobInTrack().second, 0.2f)
        } finally {
            android.provider.Settings.Global.putFloat(
                ApplicationProvider.getApplicationContext<Context>().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
            )
        }
    }

    @Test fun aSwitchOutsideARowSlidesThroughItsOwnChange() {
        var swap by mutableStateOf(false)
        rule.setContent { StillThemed("oled") { StillSwitch(swap) { swap = it } } }
        rule.waitForIdle()
        track().performTouchInput {
            down(Offset(dp(13f), centerY))
            repeat(10) { moveBy(Offset(dp(2f), 0f), 16) }
            moveBy(Offset.Zero, 80)
            up()
        }
        rule.waitForIdle()
        assertTrue(swap)
    }

    /* Pictures: at rest, held, mid slide (OLED), and the same row in light. */

    private fun shot(name: String) = rule.onNodeWithText("Loud").captureRoboImage("$dir/switch-$name.png")

    /** Past Robolectric's 16 dp slop and back to 7 dp along: the knob a little over the middle, the track half green. */
    private fun androidx.compose.ui.test.TouchInjectionScope.midSlide() {
        repeat(10) { moveBy(Offset(dp(2f), 0f), 16) }
        repeat(6) { moveBy(Offset(-dp(2f), 0f), 16) }
        moveBy(Offset(-dp(1f), 0f), 16)
    }

    @Test fun pictures() {
        show()
        shot("rest-off")
        rule.onNodeWithText("Loud").performClick()
        rule.mainClock.advanceTimeBy(600)
        shot("rest-on")
        on = false
        rule.mainClock.advanceTimeBy(600)
        track().performTouchInput { down(Offset(dp(13f), centerY)) }
        rule.mainClock.advanceTimeBy(300)
        shot("held")
        track().performTouchInput { midSlide() }
        rule.mainClock.advanceTimeBy(32)
        shot("mid-slide")
        track().performTouchInput { up() }
    }

    @Test fun picturesLight() {
        show(theme = "light")
        track().performTouchInput { down(Offset(dp(13f), centerY)); midSlide() }
        rule.mainClock.advanceTimeBy(32)
        shot("mid-slide-light")
        track().performTouchInput { up() }
    }
}
