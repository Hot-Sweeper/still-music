// Right to left (both phone apps say they can): the parts that place themselves by hand are turned round, for the eye and for the finger.
package app.still.kit

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w384dp-h832dp-xhdpi")
class RightToLeftTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    /** How far the knob's middle is along its track, from the left. */
    private fun knob(): Float { rule.waitForIdle(); val t = bounds(SwitchTags.TRACK); val k = bounds(SwitchTags.KNOB); return (k.center.x - t.left) / t.width }

    @Test fun aSwitchIsOnAtTheLeft() {
        var on by mutableStateOf(true)
        var way by mutableStateOf(LayoutDirection.Ltr)
        rule.setContent { StillThemed("oled", packs = null) { CompositionLocalProvider(LocalLayoutDirection provides way) { Column { StillSwitch(on, { on = it }) } } } }
        assertTrue("left to right: on is at the right", knob() > 0.6f)
        rule.runOnUiThread { way = LayoutDirection.Rtl }
        assertTrue("right to left: at the left, ${knob()}", knob() in 0.2f..0.4f)
        rule.runOnUiThread { on = false }
        assertTrue("and off at the right, ${knob()}", knob() in 0.6f..0.8f)
        // The knob follows the finger: to the left turns it on.
        rule.onNodeWithTag(SwitchTags.TRACK, useUnmergedTree = true).performTouchInput { down(Offset(width * 0.7f, centerY)); repeat(12) { moveBy(Offset(-6f, 0f)) }; up() }
        assertTrue("slid on", on && knob() in 0.2f..0.4f)
    }

    @Test fun aSliderStartsAtTheRight() {
        var at by mutableStateOf(5f)
        rule.setContent { StillThemed("oled", packs = null) { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { SliderRow(null, "Speed", null, at, 0f, 10f, 1f) { at = it } } } }
        val track = rule.onNode(hasContentDescription("Speed"))
        track.performTouchInput { down(Offset(width * 0.1f, centerY)); up() }
        rule.waitForIdle()
        assertEquals("a tap near the left end is near the most", 9f, at)
        track.performTouchInput { down(Offset(width * 0.1f, centerY)); repeat(20) { moveBy(Offset(width * 0.03f, 0f)) }; up() }
        rule.waitForIdle()
        assertTrue("to the right it gets less, $at", at in 2f..4f)
    }
}
