package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.still.kit.LocalStill
import app.still.kit.StillColors
import app.still.kit.StillLook
import app.still.kit.StillTheme
import app.still.kit.StillThemed
import app.still.kit.StillTokens
import androidx.compose.ui.text.font.FontFamily

// Still Music's own values, beside Still's kit (android/still-kit, app.still.kit): the kit's theme and tokens come
// from there, synced and never edited here; what only this app has lives here, as extensions of the kit's theme.

/**
 * The phone's own surfaces over the kit's theme: the floating bottom island and the mini player's pill (a lifted
 * surface over the content), a hairline round it where no shadow lifts it (dark themes), and the soft borderless
 * pill behind the chosen tab. Still's own colours give the values Still Music always had; a pack's or a plugin's
 * colours give the kit's derived surface (the web's --st-surface: the strong pill, opaque).
 */
private class IslandColors(val island: Color, val edge: Color, val lit: Color)

private val OLED_ISLAND = IslandColors(Color(0xFC121212), Color(0x1AFFFFFF), Color(0x17FFFFFF))
private val DARK_ISLAND = IslandColors(Color(0xFC1F2220), Color(0x14FFFFFF), Color(0x14FFFFFF))
private val LIGHT_ISLAND = IslandColors(Color(0xFFFFFFFF), Color(0x00000000), Color(0x0F000000))

private fun StillTheme.islands(): IslandColors {
    val still: StillColors = when { name == "oled" -> StillTokens.oled; dark -> StillTokens.dark; else -> StillTokens.light }
    if (c == still) return when { name == "oled" -> OLED_ISLAND; dark -> DARK_ISLAND; else -> LIGHT_ISLAND }
    return IslandColors(c.pillStrong.copy(alpha = 1f), if (dark) c.text.copy(alpha = 0.08f) else Color.Transparent, c.text.copy(alpha = if (dark) 0.08f else 0.06f))
}

/** The floating bottom island and the mini player's pill: a lifted surface over the content. */
val StillTheme.island: Color get() = islands().island
/** A hairline round the island where there is no shadow to lift it (dark themes). */
val StillTheme.islandEdge: Color get() = islands().edge
/** The soft borderless pill behind the chosen tab. */
val StillTheme.islandLit: Color get() = islands().lit

/**
 * The theme's type, for every word of Still Music: Still's styles in the theme's family, Inter or a pack's font (the
 * kit's fixed Type is always Inter). Its sizes are Still's; a pack's text size reaches them through the density
 * (StillMusicThemed), so they are never scaled twice.
 */
val ThemeType: StillType @Composable @ReadOnlyComposable get() = LocalStill.current.type

/** Still Music's wordmark: the kit's brand type (the shared .st-search-brand on desktop), in the theme's family. */
val BrandType: TextStyle @Composable @ReadOnlyComposable get() = ThemeType.brand

/**
 * The kit's theme root with what only Still Music adds: a theme plugin's palette over the look (PluginExtras.kt).
 * [look], [font] and [packs] come from the packs (rememberStillPacks); Still alone without them.
 * A pack's text size (look type scale, 0.9 to 1.2) reaches every word here, also the ones set in Type's fixed
 * sizes, by scaling the phone's own font scale once; the kit's type then stays at 1 so nothing grows twice.
 */
@Composable
fun StillMusicThemed(name: String, look: StillLook = StillLook.Still, font: FontFamily? = null, packs: PacksState? = null, content: @Composable () -> Unit) {
    val scale = look.typeScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    val d = androidx.compose.ui.platform.LocalDensity.current
    val sized = if (scale == 1f) d else androidx.compose.ui.unit.Density(d.density, d.fontScale * scale)
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides sized) {
        StillThemed(name, if (scale == 1f) look else look.copy(typeScale = 1f), font, packs) {
            val themed = app.still.music.PluginExtras.themed(LocalStill.current)
            CompositionLocalProvider(LocalStill provides themed, content = content)
        }
    }
}

/**
 * How round a pill is under a pack's corners: Still's own pill ([half] its height) at 1 and above, below 1 half its
 * height times the radius, so square at 0. Circles round by meaning (play, icon buttons) stay CircleShape.
 */
fun StillTheme.pillRadius(half: Float): Float = if (shape.radius >= 1f) half else half * shape.radius.coerceAtLeast(0f)

/** A chip's, a field's or a text button's shape under a pack's corners ([pillRadius]): CircleShape itself at Still's 1. */
@Composable
@ReadOnlyComposable
fun pillShape(): Shape = LocalStill.current.shape.radius.let { r -> if (r >= 1f) CircleShape else RoundedCornerShape(PillCorner(r.coerceAtLeast(0f))) }

/** Half the shorter side, times [round]. */
private data class PillCorner(val round: Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float = minOf(shapeSize.width, shapeSize.height) / 2f * round
}

/** The pressed fill behind Now Playing's mode buttons: the text at 9 % on dark and OLED, black at 7.5 % on light. */
internal object MusicFill {
    fun press(dark: Boolean): Color = if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.075f)
}

// Music's own motion follows app.css (gem-in, gem-out, gem-ring).
internal object GemTokens {
    const val likeMs = 820
    const val settleMs = 240
    const val pressed = 0.82f
    const val releaseMs = 300

    private val turn = CubicBezierEasing(0.2f, 0.8f, 0.25f, 1f)
    private val rock = CubicBezierEasing(0.45f, 0f, 0.35f, 1f)
    class Key(val at: Float, val rotationY: Float, val rotationZ: Float, val scale: Float, val ease: CubicBezierEasing)
    val keys = listOf(
        Key(0f, -180f, 0f, 0.85f, turn),
        Key(0.50f, 0f, 6f, 1.07f, rock),
        Key(0.72f, 0f, -2.5f, 0.99f, rock),
        Key(0.88f, 0f, 0.8f, 1.003f, rock),
        Key(1f, 0f, 0f, 1f, rock),
    )

    const val ringAtMs = 160
    const val ringMs = 520
    val ringEase = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)
    const val ringBox = 0.6f
    const val ringFrom = 0.6f
    const val ringTo = 1.5f
    const val ringAlpha = 0.55f
    const val ringLineDp = 1.5f
}

// Music's phone shelves. Keep these outside the generated Still palette and motion.
internal object ShelfSpacing {
    val credit = 2.dp
    val caption = 8.dp
    val compact = 12.dp
    val brand = 16.dp
    val section = 20.dp
    val gearClearance = 40.dp
    val artistTarget = 44.dp
}

/**
 * The phone layout the packs chose (Packs.kt, PackLayout), for the chrome: Still's own floating island and pill,
 * or Base, the layout people know from other players in Still's look: the mini player flush on the tabs as one
 * bar, the tabs at the bottom or at the top as pills under the status bar, the full player as a sheet over the
 * dimmed page or the whole screen. Only a window held upright takes Base; a wide one keeps its columns.
 */
val LocalPackLayout = androidx.compose.runtime.compositionLocalOf { app.still.music.PackLayout.Still }

/** Base's sizes. */
internal object BaseChrome {
    /** The tabs at the top: the island's own height (glyph and name, at a pack's larger text too) and 4 above and below. */
    val topTabs = 70.dp
    /** The full player as a sheet: this far below the status bar, its top corners this round. */
    val sheetGap = 12.dp
    val sheetCorner = 18.dp
}
