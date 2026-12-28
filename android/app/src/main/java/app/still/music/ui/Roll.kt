// Small motion for words and lists: a count or label that changes rolls in anew (from below when it grew, from
// above when it shrank) with a short blur clearing, a line of the app's own state that is busy carries a soft
// light through its letters, and the songs of a page glide when one goes, comes or moves. Everything is read in
// drawing or the layer, so nothing recomposes per frame. Less motion: plain fades, a steady line.
package app.still.music.ui

import app.still.kit.*
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** The numbers of the words' motion, pure, for the tests. */
internal object WordMotion {
    /** The old words leave in this (ms), together, a short way. */
    const val OUT_MS = 110f
    /** The new words start this much later, so the two overlap. */
    const val IN_DELAY_MS = 40f
    /** ...and are at rest after this (from their start); their fade is done in the first third. */
    const val IN_MS = 260f
    const val ROLL_MS = IN_DELAY_MS + IN_MS
    /** The new words come this far (dp) from below or above; the old ones leave half as far. */
    const val IN_DP = 4f
    const val OUT_DP = 2f
    /** The blur the new words clear from and the old ones leave with (px, Android 12 and later), gone within 160 ms. */
    const val BLUR_PX = 3f
    const val BLUR_MS = 160f

    /** A light through a busy line: one pass (ms), its width a share of the line. */
    const val SHIMMER_MS = 1800
    const val SHIMMER_BAND = 0.4f

    private val NUMBER = Regex("\\d[\\d.,   ]*")

    /** The first number in [s] (thousands written any way), or null. */
    fun number(s: String): Long? = NUMBER.find(s)?.value?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() && it.length < 18 }?.toLong()

    /** Which way a change of words rolls: 1 the new ones come from below (a count grew, or no count), -1 from above (it shrank). */
    fun way(old: String, new: String): Int {
        val a = number(old) ?: return 1
        val b = number(new) ?: return 1
        return if (b < a) -1 else 1
    }

    /** The old words, [ms] in: their opacity, offset (dp, negative is up for [way] 1) and blur (px). */
    fun out(ms: Float, way: Int): Triple<Float, Float, Float> {
        val k = GlyphMotion.part(ms, 0f, OUT_MS, StillTokens.easeOut)
        return Triple(1f - k, -way * OUT_DP * k, BLUR_PX * 0.66f * k)
    }

    /** The new words, [ms] in. */
    fun into(ms: Float, way: Int): Triple<Float, Float, Float> {
        val t = ms - IN_DELAY_MS
        val alpha = GlyphMotion.part(t, 0f, IN_MS / 3f, StillTokens.easeOut)
        val y = way * IN_DP * (1f - GlyphMotion.part(t, 0f, IN_MS, StillTokens.easeOutStrong)) + 0f
        val blur = BLUR_PX * (1f - GlyphMotion.part(t, 0f, BLUR_MS, StillTokens.easeOut))
        return Triple(alpha, y, blur)
    }
}

/** Blurs in half pixel steps, made once, so a frame never makes a new one (Android 12 and later; null before). */
internal object Blurs {
    private val made = arrayOfNulls<RenderEffect>(13)
    fun at(px: Float): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val i = (px * 2f).roundToInt().coerceIn(0, made.size - 1)
        if (i == 0) return null
        return made[i] ?: BlurEffect(i / 2f, i / 2f, TileMode.Decal).also { made[i] = it }
    }
}

/**
 * Words that change in place (a count, a label): the old ones leave up and fade, the new ones come from a few dp
 * below with a small blur clearing (from above when a count shrank). The first words are simply there.
 */
@Composable
fun RollText(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1, overflow: TextOverflow = TextOverflow.Ellipsis) {
    val reduced = reducedMotion()
    var shown by remember { mutableStateOf(text) }
    var old by remember { mutableStateOf<String?>(null) }
    var way by remember { mutableIntStateOf(1) }
    val clock = remember { Animatable(WordMotion.ROLL_MS) }
    LaunchedEffect(text) {
        if (text == shown) return@LaunchedEffect
        way = WordMotion.way(shown, text)
        old = shown
        shown = text
        clock.snapTo(0f)
        val end = if (reduced) GlyphMotion.FADE_MS.toFloat() else WordMotion.ROLL_MS
        clock.animateTo(end, tween(end.toInt(), easing = LinearEasing))
        clock.snapTo(WordMotion.ROLL_MS)
        old = null
    }
    Box(modifier) {
        val gone = old
        if (gone != null) BasicText(gone, Modifier.graphicsLayer {
            val ms = clock.value
            if (reduced) { alpha = 1f - (ms / GlyphMotion.FADE_MS).coerceIn(0f, 1f); return@graphicsLayer }
            val (a, y, b) = WordMotion.out(ms, way)
            alpha = a; translationY = y.dp.toPx(); renderEffect = Blurs.at(b)
        }, maxLines = maxLines, overflow = overflow, style = style)
        BasicText(shown, if (gone == null) Modifier else Modifier.graphicsLayer {
            val ms = clock.value
            if (reduced) { alpha = (ms / GlyphMotion.FADE_MS).coerceIn(0f, 1f); return@graphicsLayer }
            val (a, y, b) = WordMotion.into(ms, way)
            alpha = a; translationY = y.dp.toPx(); renderEffect = Blurs.at(b)
        }, maxLines = maxLines, overflow = overflow, style = style)
    }
}

/**
 * A soft light running through the letters while [active]: a line of the app's own state that is really busy
 * (a song arriving, a handover to another device, connecting). Wide and slow, it enters and leaves beyond the
 * line's ends, so the loop has no jump, and once no longer busy it finishes its pass. Colours from the text
 * tokens; it runs only while busy and shown (no frames while the screen is hidden). Less motion: a steady line.
 */
@Composable
fun Modifier.shimmer(active: Boolean): Modifier {
    val reduced = reducedMotion()
    val on = rememberUpdatedState(active && !reduced)
    val phase = remember { Animatable(-1f) }
    LaunchedEffect(phase) {
        while (true) {
            snapshotFlow { on.value }.first { it }
            do {
                // An endless light, as far as tests are concerned: they stop it here (InfiniteAnimationPolicy).
                androidx.compose.animation.core.withInfiniteAnimationFrameMillis { }
                phase.snapTo(0f)
                phase.animateTo(1f, tween(WordMotion.SHIMMER_MS, easing = LinearEasing))
            } while (on.value)
            phase.snapTo(-1f)
        }
    }
    val light = LocalStill.current.c.text
    return this
        .graphicsLayer { compositingStrategy = if (phase.value >= 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithCache {
            val band = size.width * WordMotion.SHIMMER_BAND
            val brush = Brush.horizontalGradient(0f to Color.Transparent, 0.5f to light, 1f to Color.Transparent, startX = 0f, endX = band)
            val rect = Size(band, size.height)
            onDrawWithContent {
                drawContent()
                val p = phase.value
                if (p < 0f) return@onDrawWithContent
                translate(left = -band + (size.width + band) * p) { drawRect(brush, Offset.Zero, rect, blendMode = BlendMode.SrcAtop) }
            }
        }
}

/**
 * A song row of a page that glides: one that goes fades out in 110 ms while the others close up on the drop
 * spring (as Library's playlists), one that comes fades in. Only rows near the screen take part.
 */
@Composable
fun Modifier.songGlide(scope: LazyItemScope): Modifier {
    val reduced = reducedMotion()
    val specs = remember(reduced) { GlideSpecs(reduced) }
    return with(scope) { animateItem(specs.fadeIn, specs.placement, specs.fadeOut) }
}

private class GlideSpecs(reduced: Boolean) {
    val fadeIn = tween<Float>(if (reduced) GlyphMotion.FADE_MS else 220, easing = StillTokens.easeOut)
    val fadeOut = tween<Float>(if (reduced) GlyphMotion.FADE_MS else WordMotion.OUT_MS.toInt(), easing = StillTokens.easeOut)
    val placement = if (reduced) null else androidx.compose.animation.core.spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, androidx.compose.ui.unit.IntOffset(1, 1))
}
