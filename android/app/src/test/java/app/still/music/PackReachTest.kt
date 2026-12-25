package app.still.music

import app.still.kit.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicThemed
import app.still.music.ui.ThemeType
import app.still.music.ui.pillShape
import app.still.music.ui.pillRadius
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A pack reaches every word and every corner (friend test, December 2026, the Kiln pack): its font and text size
 * on every style the app draws with, and its corners on chips, fields, buttons and tiles, square at 0. With no pack
 * nothing changes: Inter, Still's sizes, Still's pills.
 */
@RunWith(AndroidJUnit4::class)
class PackReachTest {
    @get:Rule val rule = createComposeRule()

    private fun look(radius: Float, type: Float = 1f) = StillLook.Still.copy(shape = StillLook.Still.shape.copy(radius = radius), typeScale = type)

    @Test fun packFontAndSizeReachTheAppsType() {
        var family: FontFamily? = null; var heading: FontFamily? = null; var scale = 0f; var base = 0f
        rule.setContent {
            base = LocalDensity.current.fontScale
            StillMusicThemed("oled", look(1f, 1.1f), FontFamily.Serif) {
                family = ThemeType.body.fontFamily; heading = ThemeType.heading.fontFamily; scale = LocalDensity.current.fontScale
            }
        }
        rule.waitForIdle()
        assertEquals(FontFamily.Serif, family); assertEquals(FontFamily.Serif, heading)
        assertEquals(base * 1.1f, scale, 1e-4f)
    }

    @Test fun noPackKeepsInter() {
        var family: FontFamily? = null; var scale = 0f; var base = 0f
        rule.setContent {
            base = LocalDensity.current.fontScale
            StillMusicThemed("oled") { family = ThemeType.label.fontFamily; scale = LocalDensity.current.fontScale }
        }
        rule.waitForIdle()
        assertEquals(Inter, family); assertEquals(base, scale, 0f)
    }

    private fun corner(s: Shape, w: Float = 100f, h: Float = 40f): Float {
        val o = s.createOutline(Size(w, h), LayoutDirection.Ltr, Density(1f))
        return when (o) { is Outline.Rounded -> o.roundRect.topLeftCornerRadius.x; is Outline.Rectangle -> 0f; else -> error("odd outline $o") }
    }

    @Test fun cornersFollowThePack() {
        val shapes = mutableMapOf<Float, Pair<Shape, Shape>>()
        rule.setContent {
            for (r in listOf(1f, 0.5f, 0f)) StillMusicThemed("oled", look(r)) { shapes[r] = pillShape() to rounded(12.dp) }
        }
        rule.waitForIdle()
        assertSame("Still's pill is the circle shape itself", CircleShape, shapes.getValue(1f).first)
        assertEquals(12f, corner(shapes.getValue(1f).second), 1e-3f)
        assertEquals(10f, corner(shapes.getValue(0.5f).first), 1e-3f)
        assertEquals(6f, corner(shapes.getValue(0.5f).second), 1e-3f)
        assertEquals(0f, corner(shapes.getValue(0f).first), 0f)
        assertEquals(0f, corner(shapes.getValue(0f).second), 0f)
    }

    /** The island, the tab's lit pill and the mini player's ends: Still's half height at 1, square at 0. */
    @Test fun drawnPillsFollowThePack() {
        fun th(r: Float) = theme("oled", true, look(r))
        assertEquals(30f, th(1f).pillRadius(30f), 0f)
        assertEquals(30f, th(1.5f).pillRadius(30f), 0f)
        assertEquals(9f, th(0.3f).pillRadius(30f), 1e-4f)
        assertEquals(0f, th(0f).pillRadius(30f), 0f)
    }

    /** The kit's static `Type` is Inter whatever the pack says, so no screen of the app draws with it. */
    @Test fun noScreenUsesTheKitsFixedType() {
        val use = Regex("""(?<![A-Za-z0-9_.])Type\.(title|body|small|heading|sheetTitle|label|section|code|brand)\b""")
        val hits = File("src/main/java/app/still/music").walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { use.containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1}" }
        }.toList()
        assertTrue("kit Type used at $hits", hits.isEmpty())
    }
}
