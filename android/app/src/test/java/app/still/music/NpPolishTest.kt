package app.still.music

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BackdropArrival
import app.still.music.ui.BackdropMath
import app.still.kit.StillGlyph
import app.still.music.ui.GlowMath
import app.still.kit.LocalStill
import app.still.music.ui.RowLift
import app.still.music.ui.RowPress
import app.still.kit.SettingsGap
import app.still.kit.SettingsRow
import app.still.kit.SettingsTags
import app.still.kit.StillSwitch
import app.still.kit.SwitchRow
import app.still.kit.clickable
import app.still.kit.theme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The polish pass on the phone: one press, settings words that wrap before their control, the light's arrival, Deep. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
class NpPolishTest {
    @get:Rule val rule = createComposeRule()

    /* ------------------------------------------------------- settings rows */

    @Test fun settingsWordsEndBeforeTheirControlAtTheLargestFontInGerman() {
        // Android's largest font size is 200 %; German says the most.
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 2f), LocalStill provides theme("oled", true)) {
                Column(Modifier.width(380.dp)) {
                    SwitchRow(StillGlyph.Image, stringResource(R.string.light_minimal), stringResource(R.string.light_minimal_note), true) {}
                    SwitchRow(StillGlyph.Phone, stringResource(R.string.haptics), stringResource(R.string.haptics_note), false) {}
                    SwitchRow(StillGlyph.Storage, stringResource(R.string.mirror_phone), stringResource(R.string.home_sync_note), true) {}
                    SettingsRow(StillGlyph.Computer, stringResource(R.string.from_both), stringResource(R.string.from_both_note), onClick = {})
                    SettingsRow(StillGlyph.Computer, stringResource(R.string.from_both), stringResource(R.string.light_pages_glow)) { StillSwitch(true) }
                }
            }
        }
        rule.waitForIdle()
        val words = rule.onAllNodesWithTag(SettingsTags.WORDS, useUnmergedTree = true).fetchSemanticsNodes()
        val controls = rule.onAllNodesWithTag(SettingsTags.CONTROL, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(5, words.size)
        assertEquals(5, controls.size)
        val gap = SettingsGap.value * rule.density.density
        for (i in words.indices) {
            val w = words[i].boundsInRoot; val c = controls[i].boundsInRoot
            assertTrue("row $i: the words end at ${w.right}, before the control at ${c.left} with the gap", w.right <= c.left - gap + 0.5f)
            assertTrue("row $i: the words take the room there is", w.width > 100f)
        }
    }

    /* --------------------------------------------------------------- press */

    @Test fun aPressedRowDrawsOneRoundedHighlightAtTheRowInset() {
        val source = MutableInteractionSource()
        rule.mainClock.autoAdvance = false
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        rule.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalStill provides theme("oled", true), LocalDensity provides Density(1f)) {
                Box(Modifier.testTag("row").size(200.dp, 60.dp).background(Color.Black).clickable(source, RowPress) {})
            }
        }
        rule.runOnIdle { scope.launch { source.emit(PressInteraction.Press(Offset(30f, 30f))) } }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        val px = rule.onNodeWithTag("row").captureToImage().toPixelMap()
        val black = Color.Black.toArgb()
        val lit = px[100, 30].toArgb()
        assertTrue("the middle is lit", lit != black)
        // Outside the row's inset (8 dp at the sides, 2 dp top and bottom): nothing.
        for (x in 0 until 7) assertEquals("x=$x", black, px[x, 30].toArgb())
        for (x in 193 until 200) assertEquals("x=$x", black, px[x, 30].toArgb())
        assertEquals(black, px[100, 0].toArgb())
        assertEquals(black, px[100, 59].toArgb())
        // Inside it, one even fill: no second shape, no light growing from the finger.
        val seen = HashSet<Int>()
        for (y in 14 until 46) for (x in 20 until 180) seen += px[x, y].toArgb()
        assertEquals("one layer", setOf(lit), seen)
        // Corners are rounded: the inset's corner pixel stays dark. Concentric with the 48 dp cover's 8 dp
        // corners and the 8 dp around it (ConcentricTest): 16 dp.
        assertEquals(black, px[8, 2].toArgb())
        assertEquals(black, px[11, 5].toArgb())
        assertEquals(16f, RowPress.radius.value)
        // The text colour at Still's press fill, 10 %.
        val expected = (theme("oled", true).c.text.red * 0.10f * 255f).toInt()
        assertTrue("about 10 % of the text colour, got ${Color(lit).red * 255f}", abs(Color(lit).red * 255f - expected) <= 2f)
    }

    @Test fun aLiftedQueueRowOnlyGetsBrighterInThePressShape() {
        val size = Size(400f, 120f)
        val outline = RowLift.shape.createOutline(size, LayoutDirection.Ltr, Density(2f)) as Outline.Rounded
        assertEquals(RowPress.rect(400f, 120f, 2f), outline.roundRect)
        // Brighter than a press, never a solid slot.
        assertTrue(RowLift.LIGHT > 0.10f && RowLift.LIGHT < 0.3f)
    }

    /* ------------------------------------------------------- the light, Deep */

    /** Cover light's shared default (still-ecosystem DESIGN.md, Shared settings): Player glow in every theme, until one is chosen. */
    @Test fun everyThemeGlowsUntilOneIsChosen() {
        val oled = theme("oled", true); val dark = theme("dark", true); val light = theme("light", false)
        assertEquals("glow", BackdropMath.variant(oled, ""))
        assertEquals("deep", BackdropMath.variant(oled, "deep"))
        assertEquals("glow", BackdropMath.variant(dark, ""))
        assertEquals("glow", BackdropMath.variant(light, ""))
        assertEquals("glow", BackdropMath.variant(oled, "glow"))
        assertEquals("deep", BackdropMath.variant(dark, "deep"))
        assertEquals("light keeps its lighter look", "glow", BackdropMath.variant(light, "deep"))
        for (th in listOf(oled, dark, light)) assertEquals("off", BackdropMath.variant(th, "off"))
        assertTrue(BackdropMath.look(oled, deep = true).deep)
        assertTrue("Deep is darker than Glow", BackdropMath.look(oled, deep = true).limit < BackdropMath.look(oled).limit)
    }

    private fun lum(p: Int) = BackdropMath.luminance(BackdropMath.linear(((p shr 16) and 255) / 255f), BackdropMath.linear(((p shr 8) and 255) / 255f), BackdropMath.linear((p and 255) / 255f))

    @Test fun deepKeepsTheTitleAt7To1AndTheRestAt4point5To1OnAnyCover() {
        val covers = listOf(0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF00FF, 0xFFF5E6C8).map { it.toInt() }
        for (name in listOf("oled", "dark")) {
            val th = theme(name, true)
            val look = BackdropMath.look(th, deep = true)
            val title = BackdropMath.luminance(th.c.text)
            val rest = BackdropMath.luminance(BackdropMath.muted(th.c.text, th.c.muted))
            for (c in covers) {
                val pic = BackdropMath.picture(IntArray(64 * 64) { c }, 64, 64, look)
                val l = pic.maxOf { lum(it) }
                assertTrue("$name ${Integer.toHexString(c)}: title ${BackdropMath.contrast(title, l)}", BackdropMath.contrast(title, l) >= 7f)
                assertTrue("$name ${Integer.toHexString(c)}: rest ${BackdropMath.contrast(rest, l)}", BackdropMath.contrast(rest, l) >= 4.5f)
            }
        }
        // Richer: a muted cover comes out more coloured in Deep than in Glow, for the light it has.
        val th = theme("oled", true)
        val muted = IntArray(64 * 64) { 0xFF8C6A5A.toInt() }
        fun chroma(p: Int): Float { val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255; return (maxOf(r, g, b) - minOf(r, g, b)) / (maxOf(r, g, b).coerceAtLeast(1)).toFloat() }
        val deep = BackdropMath.picture(muted, 64, 64, BackdropMath.look(th, true))[2080]
        val glow = BackdropMath.picture(muted, 64, 64, BackdropMath.look(th))[2080]
        assertTrue("deep ${chroma(deep)} vs glow ${chroma(glow)}", chroma(deep) > chroma(glow))
        // Deep's light falls off: whole by the cover, nothing at its rim.
        assertEquals(1f, BackdropMath.deepMask(0.1f))
        assertEquals(0f, BackdropMath.deepMask(1f))
        assertEquals(1f, BackdropMath.bloomMask(0.3f))
    }

    @Test fun theLightBloomsOnPlayDimsOnPauseAndBloomsBack() {
        lateinit var a: BackdropArrival
        rule.mainClock.autoAdvance = false
        rule.setContent { val scope = rememberCoroutineScope(); a = remember { BackdropArrival(scope) } }
        rule.waitForIdle()
        // The player opens on a playing song: the light blooms out from nothing.
        rule.runOnIdle { a.state(open = true, playing = true) }
        rule.mainClock.advanceTimeBy(100); rule.waitForIdle()
        assertTrue("blooming", a.blooming)
        assertEquals(0f, a.base)
        assertEquals(0f, a.shownAtEdges)
        rule.mainClock.advanceTimeBy(BackdropMath.BLOOM_MS + 100L); rule.waitForIdle()
        assertFalse(a.blooming)
        assertEquals(1f, a.level.value)
        // Paused: it dims gently, no bloom.
        rule.runOnIdle { a.state(open = true, playing = false) }
        rule.mainClock.advanceTimeBy(200); rule.waitForIdle()
        assertTrue("on its way down", a.level.value < 1f && a.level.value > BackdropMath.DIM)
        rule.mainClock.advanceTimeBy(BackdropMath.DIM_MS.toLong()); rule.waitForIdle()
        assertEquals(BackdropMath.DIM, a.level.value, 0.01f)
        assertFalse(a.blooming)
        // Playing again: what showed stays and the rest blooms back from the cover.
        rule.runOnIdle { a.state(open = true, playing = true) }
        rule.mainClock.advanceTimeBy(100); rule.waitForIdle()
        assertTrue(a.blooming)
        assertEquals(BackdropMath.DIM, a.base, 0.01f)
        assertEquals("the edges still show what was there", BackdropMath.DIM, a.shownAtEdges, 0.01f)
        rule.mainClock.advanceTimeBy(BackdropMath.BLOOM_MS + 100L); rule.waitForIdle()
        assertEquals(1f, a.shownAtEdges)
        // Closed and opened again while paused: a bloom up to the dim light.
        rule.runOnIdle { a.state(open = false, playing = false); a.state(open = true, playing = false) }
        rule.mainClock.advanceTimeBy(BackdropMath.BLOOM_MS + 100L); rule.waitForIdle()
        assertEquals(BackdropMath.DIM, a.level.value, 0.01f)
        // Reduced motion: the same states, a shorter plain fade.
        a.reduced = true
        rule.runOnIdle { a.state(open = true, playing = true) }
        rule.mainClock.advanceTimeBy(BackdropMath.BLOOM_REDUCED_MS + 50L); rule.waitForIdle()
        assertFalse(a.blooming)
        assertEquals(1f, a.level.value)
    }

    /* --------------------------------------------------------- page glow */

    private fun rgb(p: Int) = Triple((p shr 16) and 255, (p shr 8) and 255, p and 255)

    @Test fun pageGlowIsTheHeadersCoversBlurredEachColourWhereItsCoverSits() {
        // The vaino page: orange, green, purple and yellow covers, two by two as the header's mosaic.
        val colours = listOf(0xFFE8590C, 0xFF2F9E44, 0xFF7048E8, 0xFFF2C200).map { it.toInt() }
        val side = 24
        val sheet = GlowMath.sheet(colours.map { c -> IntArray(side * side) { c } }, List(4) { side })
        assertEquals(colours[0], sheet[0])
        assertEquals(colours[3], sheet[GlowMath.SHEET * GlowMath.SHEET - 1])
        val pic = GlowMath.picture(sheet, BackdropMath.look(theme("oled", true), deep = true))
        assertEquals(GlowMath.SIZE * GlowMath.SIZE, pic.size)
        val n = GlowMath.SIZE
        fun at(fx: Float, fy: Float) = rgb(pic[(fy * n).toInt() * n + (fx * n).toInt()])
        // Its left-top is the first cover's orange (red over green over blue), its right-top green, left-bottom purple.
        val (r0, g0, b0) = at(0.1f, 0.1f)
        assertTrue("orange left-top: $r0 $g0 $b0", r0 > g0 && g0 >= b0 && r0 > 2 * b0)
        val (r1, g1, b1) = at(0.9f, 0.1f)
        assertTrue("green right-top: $r1 $g1 $b1", g1 > r1 && g1 > b1)
        val (r2, g2, b2) = at(0.1f, 0.9f)
        assertTrue("purple left-bottom: $r2 $g2 $b2", b2 > g2 && r2 > g2)
        // Blurred hard: no step anywhere, even across the covers' seams. Along every row each colour changes over many
        // pixels, never more than a sixth of its whole change in one (the covers drawn as they are would do it in one).
        for (y in 0 until n) for (shift in listOf(16, 8, 0)) {
            var lo = 255; var hi = 0; var steepest = 0
            for (x in 0 until n) {
                val v = (pic[y * n + x] shr shift) and 255
                lo = minOf(lo, v); hi = maxOf(hi, v)
                if (x > 0) steepest = maxOf(steepest, abs(v - ((pic[y * n + x - 1] shr shift) and 255)))
            }
            assertTrue("row $y: steepest $steepest of ${hi - lo}", steepest <= (hi - lo) / 6 + 2)
        }
        // Colourful art glows fully, grey art faintly.
        assertEquals(1f, GlowMath.strength(sheet), 0.001f)
        assertEquals(GlowMath.NEUTRAL, GlowMath.strength(IntArray(48 * 48) { 0xFF808080.toInt() }), 0.001f)
    }

    @Test fun pageGlowFillsThePageAndFallsLongAndSmoothIntoTheCanvas() {
        // The header (Screens.kt CollectionPage): the songs start about 288 dp under the cover's middle.
        val rows = 288f
        // The page's own edge is its only edge: at its sides beside the cover still well lit, and lit up to its top
        // corners, darker there as Now Playing Deep's: a pool round the cover, never a column.
        for (u in listOf(0f, 1f)) for (dy in listOf(-60f, 0f, 60f)) assertTrue("side $u at $dy", GlowMath.mask(u, dy, rows) > 0.4f)
        for (u in listOf(0f, 1f)) assertTrue("top corner $u", GlowMath.mask(u, -180f, rows) in 0.12f..0.5f)
        // Whole round the cover, nothing a tail below the header's end.
        assertEquals(1f, GlowMath.mask(0.5f, 0f, rows), 0.0001f)
        assertEquals(1f, GlowMath.mask(0.5f, 100f, rows), 0.0001f)
        assertEquals(0f, GlowMath.mask(0.5f, rows + GlowMath.TAIL_DP, rows), 0.0001f)
        assertTrue("runs on behind the first songs", GlowMath.mask(0.5f, rows + 60f, rows) > 0.08f)
        // No seam: down the middle and across, it only ever falls away from the cover, a little per dp.
        var last = 1f; var steepest = 0f
        for (i in 0..800) {
            val m = GlowMath.mask(0.5f, i.toFloat(), rows)
            assertTrue(m <= last + 0.00001f)
            steepest = maxOf(steepest, last - m); last = m
        }
        assertTrue("steepest $steepest a dp down", steepest < 0.006f)
        last = GlowMath.mask(0.5f, -100f, rows); steepest = 0f
        for (i in 0..206) { val m = GlowMath.mask(0.5f + i / 412f, -100f, rows); assertTrue(m <= last + 0.00001f); steepest = maxOf(steepest, last - m); last = m }
        assertTrue("steepest $steepest a dp across", steepest < 0.006f)
        // Its picture agrees with the rule (a quarter, from the middle out).
        val n = 64
        val px = GlowMath.maskPixels(n)
        assertEquals(255, px[0] ushr 24)
        assertEquals(0, px[n * n - 1] ushr 24)
    }

    @Test fun pageGlowMoodIsOneHueAtTheArtsOwnLight() {
        // Lead's picture of a cover half green, half red: blurred together the middle goes brown. Mood keeps every
        // pixel's light and draws its colour toward the cover's strongest one, so nothing is brown.
        val n = GlowMath.SHEET
        val cover = IntArray(n * n) { i -> if (i % n < n * 3 / 5) 0xFF20D040.toInt() else 0xFFC02020.toInt() }
        val look = BackdropMath.look(theme("oled", true), deep = true)
        val pic = GlowMath.picture(cover, look)
        val lead = GlowMath.palette(cover).first()
        assertTrue("green leads: ${lead.r} ${lead.g} ${lead.b}", lead.g > lead.r)
        val mood = GlowMath.mood(pic, lead, look.saturate)
        fun lum(p: Int) = rgb(p).let { (r, g, b) -> BackdropMath.luminance(BackdropMath.linear(r / 255f), BackdropMath.linear(g / 255f), BackdropMath.linear(b / 255f)) }
        // Where the two halves meet the plain light is brown (red and green about even); Mood's is plainly green.
        val mid = (n / 2) * GlowMath.SIZE / n * GlowMath.SIZE + GlowMath.SIZE * 3 / 5
        val (pr, pg, _) = rgb(pic[mid]); val (mr, mg, _) = rgb(mood[mid])
        assertTrue("brown before: ${rgb(pic[mid])}, green after: ${rgb(mood[mid])}", pg < pr && mg > 1.5f * mr)
        for (i in pic.indices step 37) {
            // Its light stays (so its contrast stays), within a step of rounding.
            assertEquals(lum(pic[i]), lum(mood[i]), 0.004f)
            // And it leans further toward green than the cover's own light, wherever there is light.
            val (r, g, _) = rgb(mood[i]); val (r0, g0, _) = rgb(pic[i])
            if (lum(pic[i]) > 0.005f) assertTrue("greener at $i: ${rgb(mood[i])} from ${rgb(pic[i])}", g - r >= g0 - r0)
        }
        // A yellow lead leans toward amber, a pure yellow most, the range's ends not at all, never a jump.
        val (yr, yg, _) = GlowMath.warm(1f, 1f, 0f)
        assertTrue("amber: $yr $yg", yr == 1f && yg < 0.8f)
        val (or0, og0, ob0) = GlowMath.warm(1f, 0.5f, 0f)
        assertEquals(1f, or0); assertEquals(0.5f, og0, 0.06f); assertEquals(0f, ob0)
        val (gr, gg, _) = GlowMath.warm(0.5f, 1f, 0f)
        assertEquals(0.5f, gr, 0.0001f); assertEquals(1f, gg)
        var last = GlowMath.warm(1f, 0f, 0f).second
        for (i in 1..100) { val g = GlowMath.warm(1f, i / 100f, 0f).second; assertTrue("$i", g >= last - 0.0001f && g - last < 0.05f); last = g }
    }

    @Test fun pageGlowKeepsTheWordsReadable() {
        // The header's words sit on the whole light: the title in the text colour, the quiet ones (kind, line) in Now
        // Playing's quiet colour on light. The songs below keep the theme's muted colour: where they start the light
        // must have fallen far enough for it.
        val covers = listOf(0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF00FF).map { it.toInt() }
        fun shownOver(canvas: Color, p: Int, m: Float): Float {
            // The picture at the mask's alpha over the canvas, as it is drawn (sRGB blending).
            val (r, g, b) = rgb(p)
            fun ch(v: Int, c: Float) = BackdropMath.linear(m * v / 255f + (1f - m) * c)
            return BackdropMath.luminance(ch(r, canvas.red), ch(g, canvas.green), ch(b, canvas.blue))
        }
        val rows = 288f
        for (name in listOf("oled", "dark")) for (player in listOf("", "glow", "deep")) {
            val th = theme(name, true)
            val look = GlowMath.look(th, player)
            val hold = GlowMath.hold(th, look)
            val quiet = BackdropMath.muted(th.c.text, th.c.muted)
            for (c in covers) {
                val pic = GlowMath.picture(IntArray(48 * 48) { c }, look)
                val whole = pic.maxOf { shownOver(th.canvas, it, 1f) }
                assertTrue("$name/$player ${Integer.toHexString(c)}: title", BackdropMath.contrast(BackdropMath.luminance(th.c.text), whole) >= 4.5f)
                assertTrue("$name/$player ${Integer.toHexString(c)}: header's quiet words", BackdropMath.contrast(BackdropMath.luminance(quiet), whole) >= 4.5f)
                for (dy in rows.toInt()..(rows + GlowMath.TAIL_DP).toInt() step 4) {
                    val l = pic.maxOf { shownOver(th.canvas, it, GlowMath.mask(0.5f, dy.toFloat(), rows)) }
                    val q = BackdropMath.contrast(BackdropMath.luminance(th.c.muted), l)
                    assertTrue("$name/$player ${Integer.toHexString(c)} at $dy: songs' quiet lines $q (hold $hold, mask ${GlowMath.mask(0.5f, dy.toFloat(), rows)})", q >= 4.5f)
                }
            }
        }
        // Light: the title keeps 4.5:1 on the whole light, the songs' quiet lines 90 % of their contrast on the bare canvas.
        val light = theme("light", false)
        val look = GlowMath.look(light, "")
        val bare = BackdropMath.contrast(BackdropMath.luminance(light.c.muted), BackdropMath.luminance(light.canvas))
        for (c in covers + 0xFF101040.toInt()) {
            val pic = GlowMath.picture(IntArray(48 * 48) { c }, look)
            val under = pic.minOf { shownOver(light.canvas, it, GlowMath.LIGHT_K * GlowMath.mask(0.5f, rows, rows)) }
            assertTrue("light ${Integer.toHexString(c)}: quiet lines", BackdropMath.contrast(BackdropMath.luminance(light.c.muted), under) >= 0.9f * bare)
            val whole = pic.minOf { shownOver(light.canvas, it, GlowMath.LIGHT_K) }
            assertTrue("light ${Integer.toHexString(c)}: title", BackdropMath.contrast(BackdropMath.luminance(light.c.text), whole) >= 4.5f)
            val quiet = BackdropMath.muted(light.c.text, light.c.muted)
            assertTrue("light ${Integer.toHexString(c)}: header's quiet words", BackdropMath.contrast(BackdropMath.luminance(quiet), whole) >= 4.5f)
        }
    }
}
