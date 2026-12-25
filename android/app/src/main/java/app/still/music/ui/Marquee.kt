package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * One line titles, as the desktop's marquee.js (December 2026: "MONTAGEM EMPI..." looked broken). Now
 * Playing's title and artist always take exactly one line and never end in an ellipsis. A line that fits is just
 * the words. A line too long ends in a soft fade at its edge (longer than the desktop's, see END_FADE_EM); it rests 2.5 s at its start, glides left until a
 * copy of it, one gap behind, stands where it began, and rests again. The glide eases into an even speed (about one
 * letter height a second) and out of it again on half sine ramps of 0.9 s (less on a short run), so it never starts
 * or stops abruptly (December 2026; the desktop's rollCurve, marquee.js). While it moves its start fades too. A new song starts again from the start. Less motion: it never runs,
 * the fade stays. The offset is read in drawing only, so nothing recomposes while it runs; the line is measured
 * again whenever its words, its font or its room change (Compose measures it anew when a font arrives).
 */

/** The desktop's numbers (marquee.js, app.css .mq). */
internal object MarqueeMath {
    /** The rest at the start, before each run (ms). */
    const val REST_MS = 2500L
    /** Speed: the font size times this a second, within [SPEED_MIN]..[SPEED_MAX] dp a second. */
    const val SPEED_PER_EM = 1.1f
    const val SPEED_MIN = 28f
    const val SPEED_MAX = 64f
    /** The gap before the copy: 1.6 em, at least 28 dp. */
    const val GAP_EM = 1.6f
    const val GAP_MIN = 28f
    /** The fades: 0.4 em, between 6 and 24 dp. */
    const val FADE_EM = 0.4f
    const val FADE_MIN = 6f
    const val FADE_MAX = 24f

    /** The ramps: the speed rises from 0 and falls back to 0 on a half sine over this long at most (s), and never over more than this share of the run at the even speed. */
    const val RAMP_S = 0.9f
    const val RAMP_SHARE = 0.8f

    fun speedDp(fontDp: Float) = (fontDp * SPEED_PER_EM).coerceIn(SPEED_MIN, SPEED_MAX)
    fun gapDp(fontDp: Float) = maxOf(GAP_MIN, fontDp * GAP_EM)
    fun fadeDp(fontDp: Float) = (fontDp * FADE_EM).coerceIn(FADE_MIN, FADE_MAX)
    /**
     * The end's fade on the phone is longer than the desktop's (December 2026: at 0.4 em the cut line read as a hard
     * stop on a narrow screen): 1.4 em, 16 to 36 dp, so a line too long visibly trails off instead of ending in "...".
     */
    const val END_FADE_EM = 1.4f
    const val END_FADE_MIN = 16f
    const val END_FADE_MAX = 36f
    fun endFadeDp(fontDp: Float) = (fontDp * END_FADE_EM).coerceIn(END_FADE_MIN, END_FADE_MAX)
    /** The ramp (s) for a glide of [distance] at [speed] (any unit a second). */
    fun rampS(distance: Float, speed: Float): Float = minOf(RAMP_S, RAMP_SHARE * distance / speed)
    /** How long a glide takes (s): the run at the even speed, and each ramp loses half its time. */
    fun glideS(distance: Float, speed: Float): Float = distance / speed + rampS(distance, speed)
    /** How long one glide takes (ms) for a line [lineDp] wide in a font [fontDp] big: the copy one gap behind comes to the start. */
    fun runMs(lineDp: Float, fontDp: Float): Int = (glideS(lineDp + gapDp(fontDp), speedDp(fontDp)) * 1000f).toInt()
    /**
     * Compose's tests stop endless motion (InfiniteAnimationPolicy), so a line never runs there unless a test that
     * steps the clock by hand asks for it.
     */
    @Volatile var runInTests = false

    /** The start's fade while it runs: in over the first fade's width of the way and out over the last, so it never jumps. */
    fun leadFade(shift: Float, distance: Float, fade: Float): Float = if (fade <= 0f) 0f else minOf(1f, shift / fade, (distance - shift) / fade).coerceAtLeast(0f)
}

/**
 * The glide's place over its time, as the desktop's rollCurve (marquee.js): [run] seconds at the even speed and
 * [ramp] seconds of half sine ramp at each end, so the speed is speed * (1 - cos(pi t / ramp)) / 2 on the way up,
 * even in the middle and the mirror image on the way down; the glide lasts run + ramp. As an [Easing] it maps the
 * share of that time to the share of the distance, exactly (no table, no sampling).
 */
internal class RollCurve(private val run: Float, private val ramp: Float) : Easing {
    /** The whole glide (s). */
    val total: Float = run + ramp

    /** Where it is (in seconds at the even speed, so [run] at the end) [t] seconds in. */
    fun x(t: Float): Float {
        if (ramp <= 0f) return t.coerceIn(0f, run)
        fun ramped(u: Float) = (u - ramp / PI.toFloat() * sin(PI.toFloat() * u / ramp)) / 2f
        return when {
            t <= 0f -> 0f
            t >= total -> run
            t <= ramp -> ramped(t)
            t >= total - ramp -> run - ramped(total - t)
            else -> ramp / 2f + (t - ramp)
        }
    }

    /** Its speed [t] seconds in, as a share of the even speed. */
    fun v(t: Float): Float {
        if (ramp <= 0f) return if (t in 0f..run) 1f else 0f
        return when {
            t <= 0f || t >= total -> 0f
            t <= ramp -> (1f - cos(PI.toFloat() * t / ramp)) / 2f
            t >= total - ramp -> (1f - cos(PI.toFloat() * (total - t) / ramp)) / 2f
            else -> 1f
        }
    }

    override fun transform(fraction: Float): Float = if (run <= 0f) fraction else x(fraction * total) / run

    companion object {
        /** The curve for a glide of [distance] at [speed] (the same unit a second). */
        fun of(distance: Float, speed: Float): RollCurve = RollCurve(distance / speed, MarqueeMath.rampS(distance, speed))
    }
}

/** Whether a line is too long for its room, for tests. */
internal val MarqueeOver = SemanticsPropertyKey<Boolean>("MarqueeOver")
/** A line too long: how long its glide takes (ms), for tests and shots. */
internal val MarqueeGlideMs = SemanticsPropertyKey<Int>("MarqueeGlideMs")

/**
 * One line that never ends in an ellipsis ([content] is one line of text, laid out as wide as it wants). It is as
 * wide as its words up to the room it has. [restart]: a new value (a new song) starts the run again; [still]: it
 * never runs (less motion, or a line shown only in passing).
 */
@Composable
fun MarqueeLine(restart: Any?, still: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    // The words' own width and the room (px), from layout; they change only when the words, font or room do.
    var wide by remember { mutableIntStateOf(0) }
    var room by remember { mutableIntStateOf(0) }
    var font by remember { mutableIntStateOf(0) }
    val over = wide > room + 1 && room > 0
    val shift = remember { Animatable(0f) }
    val fontDp = with(density) { font.toDp().value }.coerceAtLeast(12f)
    val gap = with(density) { MarqueeMath.gapDp(fontDp) * this.density }
    val fade = with(density) { MarqueeMath.fadeDp(fontDp) * this.density }
    val endFade = with(density) { MarqueeMath.endFadeDp(fontDp) * this.density }
    val distance = wide + gap
    // The glide eases in and out (RollCurve, worked out in dp); one Animatable run per cycle, then back to the start
    // (where the copy stands, so it looks the same) for the next.
    val curve = if (over) RollCurve.of(with(density) { distance.toDp().value }, MarqueeMath.speedDp(fontDp)) else null
    val glideMs = curve?.let { (it.total * 1000f).toInt() } ?: 0
    LaunchedEffect(restart, over, still, wide, room, font) {
        shift.snapTo(0f)
        if (curve == null || still) return@LaunchedEffect
        val ms = glideMs
        val loop: suspend () -> Unit = {
            while (true) {
                delay(MarqueeMath.REST_MS)
                shift.animateTo(distance, tween(ms, easing = curve))
                shift.snapTo(0f)
            }
        }
        val policy = kotlin.coroutines.coroutineContext[androidx.compose.ui.platform.InfiniteAnimationPolicy]
        if (policy == null || MarqueeMath.runInTests) loop() else policy.onInfiniteOperation { loop() }
    }
    Box(
        modifier
            // Drawn at the line's own width (outside the layout below), so the clip and the fade are at its edge.
            .semantics { this[MarqueeOver] = over; if (over) this[MarqueeGlideMs] = glideMs }
            .graphicsLayer { compositingStrategy = if (over) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithContent {
                if (!over) { drawContent(); return@drawWithContent }
                val s = shift.value
                clipRect(0f, -size.height, size.width, size.height * 2f) {
                    translate(-s) { this@drawWithContent.drawContent() }
                    if (s > 0f) translate(distance - s) { this@drawWithContent.drawContent() }
                }
                // The edge always fades; the start only while it runs.
                val f = (fade / size.width).coerceIn(0f, 0.5f)
                val e = (endFade / size.width).coerceIn(0f, 0.5f)
                val lead = MarqueeMath.leadFade(s, distance, fade)
                drawRect(
                    Brush.horizontalGradient(0f to Color.Black.copy(alpha = 1f - lead), f to Color.Black, 1f - e to Color.Black, 1f to Color.Transparent),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, -size.height), size = androidx.compose.ui.geometry.Size(size.width, size.height * 3f),
                    blendMode = BlendMode.DstIn,
                )
            }
            .layout { m, c ->
                // The words as wide as they want; the line as wide as they are, up to its room.
                val p = m.measure(Constraints(0, Constraints.Infinity, c.minHeight, c.maxHeight))
                if (p.width != wide) wide = p.width
                if (c.maxWidth != room && c.hasBoundedWidth) room = c.maxWidth
                // The em: about the line's own height over 1.27 (Inter's line height), close enough for speed and gaps.
                val em = (p.height / 1.27f).toInt()
                if (em != font) font = em
                layout(minOf(p.width, c.maxWidth).coerceAtLeast(c.minWidth), p.height) { p.place(0, 0) }
            },
    ) { content() }
}

