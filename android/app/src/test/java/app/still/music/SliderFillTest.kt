package app.still.music

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.SoundSlider
import app.still.music.ui.eqStep
import app.still.music.ui.sliderFill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sound sheet's sliders fill from their resting point to the knob, and
 * out to the track's rounded end when that point (or the value) is an end
 * (DESIGN.md, Per song sound): no sliver of empty track at either end.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SliderFillTest {
    @get:Rule val rule = createComposeRule()

    @Test fun fromTheTickOrOutToTheCap() {
        val len = 1000f; val inset = 27f
        // Blend ears: resting at Off, an end, so the fill starts at the track's very end.
        assertEquals(0f to 500f, sliderFill(len, inset, 0f, 1f, 0f, 0.5f).let { it.first to Math.round(it.second).toFloat() })
        // Balance: from the centre tick.
        assertEquals(500f, sliderFill(len, inset, -1f, 1f, 0f, -0.4f).first, 0.001f)
        // Width rests at Normal (100 %), the tick in the middle, not at Mono.
        assertEquals(500f, sliderFill(len, inset, 0f, 2f, 1f, 1.5f).first, 0.001f)
        // Volume at its loudest or quietest: out to that end of the track, past the knob's inset.
        assertEquals(len, sliderFill(len, inset, -12f, 6f, 0f, 6f).second, 0f)
        assertEquals(0f, sliderFill(len, inset, -12f, 6f, 0f, -12f).second, 0f)
        // At rest nothing is filled.
        sliderFill(len, inset, -1f, 1f, 0f, 0f).let { assertEquals(it.first, it.second, 0f) }
        sliderFill(len, inset, 0f, 1f, 0f, 0f).let { assertEquals(it.first, it.second, 0f) }
        // An upright equalizer band: +12 dB at the top (0), -12 at the bottom.
        assertEquals(0f, sliderFill(len, inset, 12f, -12f, 0f, 12f).second, 0f)
        assertEquals(len, sliderFill(len, inset, 12f, -12f, 0f, -12f).second, 0f)
        assertEquals(500f, sliderFill(len, inset, 12f, -12f, 0f, 3f).first, 0.001f)
    }

    @Test fun equalizerStepsAreHalfADbWithFlatSticky() {
        assertEquals(0f, eqStep(0.6f), 0f)
        assertEquals(1f, eqStep(0.9f), 0f)
        assertEquals(-2.5f, eqStep(-2.4f), 0f)
        assertEquals(12f, eqStep(30f), 0f)
    }

    @Test fun theDrawnFillReachesTheRoundedEnd() {
        rule.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.Black)) {
                SoundSlider("Blend", "50 %", 0.5f, 0f, 1f, origin = 0f, detents = listOf(0f), perUnit = 100, onMove = {}, onDone = {})
            }
        }
        rule.waitForIdle()
        val img = rule.onNodeWithContentDescription("Blend").captureToImage().toPixelMap()
        val y = img.height / 2
        // On black: the track's first pixels (inside its rounded cap) are solid fill, as bright as its middle; past the knob only the faint track.
        val lum = { x: Int -> img[x, y].let { (it.red + it.green + it.blue) / 3f } }
        assertTrue("left end ${lum(3)}", lum(3) > 0.8f * lum(img.width / 4))
        assertTrue("right end ${lum(img.width - 4)}", lum(img.width - 4) < 0.4f)
    }
}
