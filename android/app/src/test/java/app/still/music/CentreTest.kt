package app.still.music

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.pressNudge
import app.still.music.ui.InkLetter
import app.still.music.ui.StillMusicThemed
import app.still.music.ui.ThemeType
import app.still.kit.Chip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Actual Canvas pixels, an odd rounded dp size, a held press, and a second press during the first cue. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CentreTest {
    @get:Rule val rule = createComposeRule()

    @Test fun heldAndRepeatedPressesReturnToTheDiscCentre() {
        val source = MutableInteractionSource()
        lateinit var scope: CoroutineScope
        rule.setContent {
            scope = rememberCoroutineScope()
            Box(Modifier.size(43.dp).background(Color.Black, CircleShape).testTag("disc"), contentAlignment = Alignment.Center) {
                Box(Modifier.pressNudge(source, x = 3.dp).size(20.dp).background(Color.White, CircleShape))
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fun centred() {
            val p = rule.onNodeWithTag("disc").captureToImage().toPixelMap()
            var mass = 0.0; var x = 0.0; var y = 0.0
            for (j in 0 until p.height) for (i in 0 until p.width) {
                val w = p[i, j].red * p[i, j].alpha
                mass += w; x += (i + 0.5) * w; y += (j + 0.5) * w
            }
            assertTrue("the glyph is drawn", mass > 10)
            assertTrue("x ${x / mass}, disc ${p.width / 2.0}", abs(x / mass - p.width / 2.0) <= 0.5)
            assertTrue("y ${y / mass}, disc ${p.height / 2.0}", abs(y / mass - p.height / 2.0) <= 0.5)
        }
        centred()
        val first = PressInteraction.Press(Offset.Zero)
        rule.runOnIdle { scope.launch { source.emit(first) } }
        rule.mainClock.advanceTimeBy(320)
        centred() // still held, no Release has occurred
        rule.runOnIdle { scope.launch { source.emit(PressInteraction.Release(first)); source.emit(PressInteraction.Press(Offset.Zero)) } }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle { scope.launch { source.emit(PressInteraction.Press(Offset.Zero)) } }
        rule.mainClock.advanceTimeBy(320)
        centred()
    }
    @Test fun coverCapitalsUseTheirInkRatherThanFontLeading() {
        val letter = mutableStateOf("A")
        rule.setContent {
            StillMusicThemed("oled") {
                Box(Modifier.size(43.dp).background(Color.Black).testTag("letter"), contentAlignment = Alignment.Center) {
                    InkLetter(letter.value, ThemeType.heading.copy(fontSize = 18.sp, color = Color.White))
                }
            }
        }
        for (text in listOf("A", "M", "O", "L", "Ö")) {
            rule.runOnIdle { letter.value = text }; rule.waitForIdle()
            val p = rule.onNodeWithTag("letter").captureToImage().toPixelMap()
            var l = p.width; var r = 0; var top = p.height; var bottom = 0
            for (y in 0 until p.height) for (x in 0 until p.width) if (p[x, y].red > .1f) {
                l = minOf(l, x); r = maxOf(r, x + 1); top = minOf(top, y); bottom = maxOf(bottom, y + 1)
            }
            assertTrue("$text horizontal ink", abs((l + r - p.width) / 2.0) <= .5)
            assertTrue("$text vertical ink", abs((top + bottom - p.height) / 2.0) <= .5)
        }
    }

    @Test fun pillWordsUseCapHeightWithoutMovingTheirBaselineForDescenders() {
        val word = mutableStateOf("Albums")
        rule.setContent {
            StillMusicThemed("oled") {
                Box(Modifier.background(Color.Black).testTag("pill")) { Chip(word.value, on = false, onClick = {}) }
            }
        }
        for (text in listOf("Albums", "Medium", "12")) {
            rule.runOnIdle { word.value = text }; rule.waitForIdle()
            val p = rule.onNodeWithTag("pill").captureToImage().toPixelMap()
            var l = p.width; var r = 0; var top = p.height; var bottom = 0
            for (y in 0 until p.height) for (x in 0 until p.width) if (p[x, y].red > .8f) {
                l = minOf(l, x); r = maxOf(r, x + 1); top = minOf(top, y); bottom = maxOf(bottom, y + 1)
            }
            assertTrue("$text horizontal ink", abs((l + r - p.width) / 2.0) <= .5)
            assertTrue("$text cap middle", abs((top + bottom - p.height) / 2.0) <= .5)
        }
    }

}
