// What a screen reader and a keyboard get from the kit: sheets with a name and a way to close, headings
// to jump between, and a ring that shows whole, on a filled pill too.
package app.still.kit

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w384dp-h832dp-xhdpi")
class SpokenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private fun headings() = rule.onAllNodes(heading, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    @Test fun aSheetHasANameAndTwoWaysToClose() {
        var open by mutableStateOf(true)
        rule.setContent { StillThemed("oled", packs = null) { Sheet(open, { open = false }, title = "Colour") { BasicText("In it") } } }
        fun named() = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Colour"), useUnmergedTree = true).fetchSemanticsNodes().size
        rule.waitForIdle()
        assertEquals(1, named())
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Colour"), useUnmergedTree = true).performSemanticsAction(SemanticsActions.Dismiss)
        rule.waitForIdle()
        assertFalse("Dismiss, from the actions menu", open)
        assertEquals(0, named())
        rule.runOnUiThread { open = true }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.still_close)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertFalse("the dim area says Close", open)
    }

    @Test fun groupsAndSheetsHaveHeadings() {
        var open by mutableStateOf(false)
        rule.setContent {
            StillThemed("oled", packs = null) {
                SettingsGroup("Updates") { InfoRow(null, "A row") }
                ColorSheet(open, "Accent", null, "#e05a47", null, {}, {})
            }
        }
        rule.waitForIdle()
        assertEquals(listOf("Updates"), headings())
        rule.runOnUiThread { open = true }
        rule.waitForIdle()
        assertEquals(listOf("Updates", "Accent"), headings())
    }

    /** On the edge, half way down: the ring is two dp of the accent at 70 % over the pill, and on a filled pill the ground's colour. */
    @Test fun theKeyboardsRingShowsWholeAlsoOnAFilledPill() {
        var on by mutableStateOf(false)
        lateinit var mode: InputModeManager
        rule.setContent {
            StillThemed("oled", packs = null) {
                mode = LocalInputModeManager.current
                // With a keyboard the first one has the focus from the start.
                Column(Modifier.background(Color.Black).padding(20.dp)) { Chip("First", false) {}; Column(Modifier.testTag("chip")) { Chip("Warm", on) { on = !on } } }
            }
        }
        rule.runOnUiThread { mode.requestInputMode(InputMode.Keyboard) }
        rule.waitForIdle()
        fun edge(): Color {
            val b = rule.onNodeWithTag("chip").captureToImage().asAndroidBitmap()
            return Color(b.getPixel(1, b.height / 2))
        }
        fun near(want: Color, got: Color) = assertTrue("$want $got", abs(want.red - got.red) < .05f && abs(want.green - got.green) < .05f && abs(want.blue - got.blue) < .05f)
        val t = theme("oled", true)
        fun over(top: Color, a: Float, under: Color) = Color(top.red * a + under.red * (1 - a), top.green * a + under.green * (1 - a), top.blue * a + under.blue * (1 - a))
        val rest = over(t.c.text, 0.08f, Color.Black)
        near(rest, edge())
        rule.onNodeWithText("Warm").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        near(over(t.c.accent, StillPress.RING, rest), edge())
        rule.runOnUiThread { on = true }
        rule.waitForIdle()
        near(over(Color.Black, StillPress.RING, t.c.text), edge())
    }

    @Test fun theRingStaysInsideItsShape() {
        val pill = PillPress.rect(200f, 80f, 2f, within = 2f)
        assertEquals(listOf(2f, 2f, 198f, 78f, 38f), listOf(pill.left, pill.top, pill.right, pill.bottom, pill.topLeftCornerRadius.x))
        val row = SettingsPress.rect(400f, 112f, 2f, within = 2f)
        assertEquals("concentric in the row", listOf(10f, 6f, 22f), listOf(row.left, row.top, row.topLeftCornerRadius.x))
        assertEquals("square with a square look", 0f, PillPress.rect(200f, 80f, 2f, 0f).topLeftCornerRadius.x)
    }
}
