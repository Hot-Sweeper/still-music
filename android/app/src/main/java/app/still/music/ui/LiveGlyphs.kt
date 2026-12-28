// Glyphs that live, as on the computer (app/glyphs.js): shuffle, repeat and the sort chevrons drawn in their
// parts so the parts can move, a check that is drawn in, and the small nudge of an arrow under the finger.
// Every motion follows the motion language (one part leads, small way, overlap, leaving quicker): the numbers are
// in GlyphMotion, pure, so the tests read them. Parts are drawn from a clock read only while drawing, so a press
// never recomposes anything. While a pack draws one of these icons its own shows whole, without our parts.
// Less motion: states change or fade, nothing travels or turns.
package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * The numbers of every living glyph, in ms and in the icons' 24 unit grid. Pure, for the tests.
 */
internal object GlyphMotion {
    /** [ms] into a part that starts at [from] and lasts [len], eased: 0 before, 1 after. */
    fun part(ms: Float, from: Float, len: Float, ease: Easing = LinearEasing): Float =
        ease.transform(((ms - from) / len).coerceIn(0f, 1f))

    // ---- Round buttons open by their radius: a filled state grows from the centre on the tear spring (about 3 %
    // past and back, at rest in about 300 ms) and closes back to it in this; with less motion a fade of [FADE_MS].

    const val DISC_CLOSE_MS = 120
    const val FADE_MS = 150

    // ---- Shuffle (the computer's parts: the long strand, the short one to the crossing, the short one beyond, two tips)

    /** How far each strand is drawn (0..1 of its length), how far the tips stand off their place (units, + is the way they point), and their opacity. */
    data class Shuffle(val a: Float, val b: Float, val c: Float, val tipX: Float, val tipAlpha: Float)
    val SHUFFLE_REST = Shuffle(1f, 1f, 1f, 0f, 1f)

    /** Shuffle on: everything at rest within this (ms). */
    const val SHUFFLE_ON_MS = 430
    /** Shuffle off: the tips give and settle. */
    const val SHUFFLE_OFF_MS = 220
    /** The tips come in from this far behind their place (units). */
    const val TIP_FROM = -3f
    /** ...land this far past it, then pull back over the last [TIP_BACK_MS]: half a unit, under 1.5 px on a phone. */
    const val TIP_PAST = 0.5f
    const val TIP_BACK_MS = 90f
    /** Off: the tips draw back this far first (units), then settle. */
    const val TIP_GIVE = -1.2f

    /**
     * Shuffle turned on, [ms] in. The long strand leads (from a fifth already there, so the glyph never shows
     * empty), the short one reaches the crossing 40 ms behind it, the one beyond follows once the long one is
     * well on its way; the tips slide in the way they point, faded in within the first third, land half a unit
     * past and pull back.
     */
    fun shuffleOn(ms: Float): Shuffle {
        val a = 0.2f + 0.8f * part(ms, 0f, 300f, StillTokens.ease)
        val b = 0.4f + 0.6f * part(ms, 40f, 150f, StillTokens.easeOutStrong)
        val c = part(ms, 120f, 240f, StillTokens.ease)
        val tipStart = 150f
        val tipLen = SHUFFLE_ON_MS - tipStart
        val land = tipLen - TIP_BACK_MS
        val x = if (ms < tipStart + land) TIP_FROM + (TIP_PAST - TIP_FROM) * part(ms, tipStart, land, StillTokens.easeOutStrong)
            else TIP_PAST * (1f - part(ms, tipStart + land, TIP_BACK_MS, StillTokens.ease))
        return Shuffle(a, b, c, x, part(ms, tipStart, tipLen / 3f, StillTokens.easeOut))
    }

    /**
     * Shuffle turned off, [ms] in, from what showed when it was pressed ([from], the rest unless a turn on was
     * still drawing): what was not drawn yet is drawn quickly, the tips draw back a little first and settle.
     */
    fun shuffleOff(ms: Float, from: Shuffle = SHUFFLE_REST): Shuffle {
        val k = part(ms, 0f, 160f, StillTokens.easeOutStrong)
        fun to1(v: Float) = v + (1f - v) * k
        val give = 60f
        val x = if (ms < give) from.tipX + (TIP_GIVE - from.tipX) * part(ms, 0f, give, StillTokens.easeOut)
            // (+ 0f: at rest it is a plain zero, never a negative one.)
            else TIP_GIVE * (1f - part(ms, give, SHUFFLE_OFF_MS - give, StillTokens.easeOutStrong)) + 0f
        return Shuffle(to1(from.a), to1(from.b), to1(from.c), x, from.tipAlpha + (1f - from.tipAlpha) * part(ms, 0f, 60f))
    }

    // ---- Repeat: the glyph is the same under half a turn, so each change turns it on by half a turn.

    const val REPEAT_OFF = 0
    const val REPEAT_ALL = 1
    const val REPEAT_ONE = 2

    /** Repeat's next angle: every change of state turns it on by half a turn; the same state stays. */
    fun turnTo(deg: Float, was: Int?, now: Int): Float = if (was == null || was == now) deg else deg + 180f

    /** The 1 is written in once the turn is well on its way, and goes with the others, quicker. */
    const val ONE_DELAY_MS = 140f
    const val ONE_DRAW_MS = 260f
    const val ONE_OUT_MS = 110f

    /** The 1 coming, [ms] in: how much of it is drawn (0..1) and its opacity (done in the first third). */
    fun oneIn(ms: Float): Pair<Float, Float> =
        part(ms, ONE_DELAY_MS, ONE_DRAW_MS, StillTokens.ease) to part(ms, ONE_DELAY_MS, ONE_DRAW_MS / 3f, StillTokens.easeOut)

    /** The 1 going, [ms] in: its opacity only, no way back. */
    fun oneOut(ms: Float): Float = 1f - part(ms, 0f, ONE_OUT_MS, StillTokens.easeOut)

    // ---- A line drawn in runs a little past its end and pulls back.

    /** A drawn line's run past its end: 4 % of its length, at most [maxUnits] (1.5 px in the glyph's units). */
    fun past(length: Float, maxUnits: Float): Float = min(length * 0.04f, maxUnits)

    /** The check drawn in: it runs to its end and past it in this, then pulls back in [CHECK_BACK_MS]. */
    const val CHECK_DRAW_MS = 200f
    const val CHECK_BACK_MS = 80f

    /** The check, [ms] in, for a line [length] long with a run of [over]: how far along it is drawn (may pass the length), and its opacity. */
    fun check(ms: Float, length: Float, over: Float): Pair<Float, Float> {
        val drawn = if (ms < CHECK_DRAW_MS) (length + over) * part(ms, 0f, CHECK_DRAW_MS, StillTokens.ease)
            else length + over * (1f - part(ms, CHECK_DRAW_MS, CHECK_BACK_MS, StillTokens.ease))
        return drawn to part(ms, 0f, CHECK_DRAW_MS / 3f, StillTokens.easeOut)
    }

    // ---- The sort button's chevrons part while its choices are open.

    /** How far each chevron moves away from the middle while open (units). */
    const val CHEVRONS_PART = 1.2f
    const val CHEVRONS_OPEN_MS = 240
    const val CHEVRONS_CLOSE_MS = 120

    // ---- The seek line runs to a new place instead of blinking there.

    /** Longer than this without a look at the place (ms), and the line is simply right. */
    const val SEEK_QUIET_MS = 600L

    /**
     * Whether the song's place moved by more than playing could explain: [last] and [now] are 0..1 of a song
     * [durMs] long, [elapsedMs] between them, on a line [widthPx] wide. Back by more than a quarter second, or on
     * by more than two and a half times the time passed and half a second, is a jump (another song, a skip,
     * another device's seek); a jump under 2 px is not worth a run, and after a long quiet gap (the player was
     * closed, nothing was watching) the line is simply right.
     */
    fun seekJumped(last: Float, now: Float, durMs: Long, elapsedMs: Long, widthPx: Float): Boolean {
        if (elapsedMs > SEEK_QUIET_MS || abs(now - last) * widthPx < 2f) return false
        val moved = (now - last) * durMs
        return moved < -250f || moved > elapsedMs * 2.5f + 500f
    }
}

/** A path from the shared set's notation, parsed once. */
private val partParsed = HashMap<String, Path>()
private fun partPath(d: String): Path = partParsed.getOrPut(d) { PathParser().parsePathString(d).toPath() }

private val SHUFFLE_A = "M4 7.5h3c4.2 0 5.8 9 10 9h3"
private val SHUFFLE_B = "M4 16.5h3c1.5 0 2.6-1.1 3.5-2.6"
private val SHUFFLE_C = "M13.5 10.1C14.4 8.6 15.5 7.5 17 7.5h3"
private val SHUFFLE_TA = "M17.5 5 20 7.5 17.5 10"
private val SHUFFLE_TB = "M17.5 14 20 16.5 17.5 19"
private val REPEAT_TURN = "M5 11.5V10a2.5 2.5 0 0 1 2.5-2.5H19 M16.5 5 19 7.5 16.5 10 M19 12.5V14a2.5 2.5 0 0 1-2.5 2.5H5 M7.5 19 5 16.5 7.5 14"
private val REPEAT_ONE = "M11.3 10.8l1.2-.8v4"
private val CHEVRON_UP = "M8.5 9.5 12 6l3.5 3.5"
private val CHEVRON_DOWN = "M8.5 14.5 12 18l3.5-3.5"

/** One part scaled to the glyph's size, with its measure, so a frame only cuts a piece out of it. */
private class Part(d: String, scale: Matrix) {
    val path = Path().apply { addPath(partPath(d)); transform(scale) }
    private val measure = PathMeasure().apply { setPath(path, false) }
    val length = measure.length
    private val piece = Path()

    /** The first [k] (0..1) of the part; the whole of it at 1, without cutting. */
    fun upTo(k: Float): Path {
        if (k >= 0.999f) return path
        piece.reset()
        if (k > 0f) measure.getSegment(0f, length * k, piece, true)
        return piece
    }
}

/** One clock per glyph: which motion runs and how far in, read only while drawing. */
@Stable
internal class GlyphClock {
    val ms = Animatable(Float.MAX_VALUE)
    var kind by mutableIntStateOf(0)
}

private const val SHUFFLE_ON = 1
private const val SHUFFLE_OFF = 2

/**
 * Shuffle, drawn in its parts, in the [color] read while drawing: on, the strands draw anew from the left through each other and the tips land on
 * them; off, the tips give a little and settle. The first paint moves nothing. A pack's own shuffle shows whole.
 */
@Composable
internal fun ShuffleGlyph(on: Boolean, color: () -> Color, size: Dp, reduced: Boolean, modifier: Modifier = Modifier) {
    if (StillGlyph.Shuffle.id in LocalStillIcons.current) { GlyphIcon(StillGlyph.Shuffle, color(), size, modifier); return }
    val clock = remember { GlyphClock() }
    val was = remember { booleanArrayOf(on) }
    val from = remember { arrayOf(GlyphMotion.SHUFFLE_REST) }
    LaunchedEffect(on, reduced) {
        if (was[0] == on) return@LaunchedEffect
        was[0] = on
        if (reduced) { clock.kind = 0; return@LaunchedEffect }
        // Mid way in a turn on, a turn off goes on from what shows.
        from[0] = if (clock.kind == SHUFFLE_ON && clock.ms.value < GlyphMotion.SHUFFLE_ON_MS) GlyphMotion.shuffleOn(clock.ms.value) else GlyphMotion.SHUFFLE_REST
        clock.kind = if (on) SHUFFLE_ON else SHUFFLE_OFF
        val end = (if (on) GlyphMotion.SHUFFLE_ON_MS else GlyphMotion.SHUFFLE_OFF_MS).toFloat()
        clock.ms.snapTo(0f)
        clock.ms.animateTo(end, tween(end.toInt(), easing = LinearEasing))
        clock.kind = 0
    }
    Spacer(modifier.size(size).drawWithCache {
        val u = this.size.width / 24f
        val m = Matrix().apply { scale(u, u) }
        val a = Part(SHUFFLE_A, m); val b = Part(SHUFFLE_B, m); val c = Part(SHUFFLE_C, m)
        val ta = Part(SHUFFLE_TA, m); val tb = Part(SHUFFLE_TB, m)
        val stroke = Stroke(StillGlyph.Shuffle.stroke * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            val color = color()
            val f = when (clock.kind) {
                SHUFFLE_ON -> GlyphMotion.shuffleOn(clock.ms.value)
                SHUFFLE_OFF -> GlyphMotion.shuffleOff(clock.ms.value, from[0])
                else -> GlyphMotion.SHUFFLE_REST
            }
            drawPath(a.upTo(f.a), color, style = stroke)
            drawPath(b.upTo(f.b), color, style = stroke)
            if (f.c > 0f) drawPath(c.upTo(f.c), color, style = stroke)
            if (f.tipAlpha > 0f) translate(left = f.tipX * u) {
                drawPath(ta.path, color, alpha = f.tipAlpha, style = stroke)
                drawPath(tb.path, color, alpha = f.tipAlpha, style = stroke)
            }
        }
    })
}

/**
 * Repeat (off, all, one), drawn in its parts: each change turns the arrows on by half a turn on the strip spring,
 * so it lands on its own shape and fast presses carry on from the angle it shows; the 1 is written in and stays
 * upright. A pack's own repeat and repeat one fade into each other.
 */
@Composable
internal fun RepeatGlyph(mode: Int, color: () -> Color, size: Dp, reduced: Boolean, modifier: Modifier = Modifier) {
    val icons = LocalStillIcons.current
    if (StillGlyph.Repeat.id in icons || StillGlyph.RepeatOne.id in icons) {
        val one by animateFloatAsState(if (mode == GlyphMotion.REPEAT_ONE) 1f else 0f, tween(if (reduced) 150 else StillTokens.sendPopMs, easing = StillTokens.easeOut), label = "repeatOne")
        Box(modifier.size(size)) {
            GlyphIcon(StillGlyph.Repeat, color(), size, Modifier.graphicsLayer { alpha = 1f - one })
            GlyphIcon(StillGlyph.RepeatOne, color(), size, Modifier.graphicsLayer { alpha = one })
        }
        return
    }
    val turn = remember { Animatable(0f) }
    val shown = remember { intArrayOf(mode) }
    val one = remember { GlyphClock().also { it.kind = if (mode == GlyphMotion.REPEAT_ONE) 1 else 0 } }
    val target = remember { floatArrayOf(0f) }
    LaunchedEffect(mode, reduced) {
        val was = shown[0]
        if (was == mode) return@LaunchedEffect
        shown[0] = mode
        val oneNow = mode == GlyphMotion.REPEAT_ONE
        val oneWas = was == GlyphMotion.REPEAT_ONE
        if (oneNow != oneWas) launch {
            one.kind = if (oneNow) 1 else 2
            one.ms.snapTo(if (reduced) Float.MAX_VALUE else 0f)
            if (!reduced) {
                val end = if (oneNow) GlyphMotion.ONE_DELAY_MS + GlyphMotion.ONE_DRAW_MS else GlyphMotion.ONE_OUT_MS
                one.ms.animateTo(end, tween(end.toInt(), easing = LinearEasing))
            }
            if (!oneNow) one.kind = 0
        }
        target[0] = GlyphMotion.turnTo(target[0], was, mode)
        if (reduced) turn.snapTo(target[0]) else turn.animateTo(target[0], StillTokens.stripSpring.spec())
    }
    Spacer(modifier.size(size).drawWithCache {
        val u = this.size.width / 24f
        val m = Matrix().apply { scale(u, u) }
        val arrows = Part(REPEAT_TURN, m)
        val digit = Part(REPEAT_ONE, m)
        val stroke = Stroke(StillGlyph.Repeat.stroke * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            val color = color()
            rotate(turn.value % 360f, Offset(12f * u, 12f * u)) { drawPath(arrows.path, color, style = stroke) }
            when (one.kind) {
                1 -> { val (k, a) = GlyphMotion.oneIn(one.ms.value); if (a > 0f) drawPath(digit.upTo(k), color, alpha = a, style = stroke) }
                2 -> { val a = GlyphMotion.oneOut(one.ms.value); if (a > 0f) drawPath(digit.path, color, alpha = a, style = stroke) }
            }
        }
    })
}

/** Repeat's mode from the player's (Player.REPEAT_MODE_OFF, _ONE, _ALL). */
internal fun repeatMode(playerMode: Int): Int = when (playerMode) {
    androidx.media3.common.Player.REPEAT_MODE_ONE -> GlyphMotion.REPEAT_ONE
    androidx.media3.common.Player.REPEAT_MODE_ALL -> GlyphMotion.REPEAT_ALL
    else -> GlyphMotion.REPEAT_OFF
}

/**
 * The sort button's two chevrons: they part a little while its choices are [open] and close again, quicker.
 * A pack's own drawing shows whole and stays.
 */
@Composable
internal fun SortChevrons(open: Boolean, color: Color, size: Dp, modifier: Modifier = Modifier) {
    if (StillGlyph.ChevronsUpDown.id in LocalStillIcons.current) { GlyphIcon(StillGlyph.ChevronsUpDown, color, size, modifier); return }
    val reduced = reducedMotion()
    val k = animateFloatAsState(if (open && !reduced) 1f else 0f,
        if (open) tween(GlyphMotion.CHEVRONS_OPEN_MS, easing = StillTokens.easeOutStrong) else tween(GlyphMotion.CHEVRONS_CLOSE_MS, easing = StillTokens.easeOut), label = "chevrons")
    Spacer(modifier.size(size).drawWithCache {
        val u = this.size.width / 24f
        val m = Matrix().apply { scale(u, u) }
        val up = Part(CHEVRON_UP, m); val down = Part(CHEVRON_DOWN, m)
        val stroke = Stroke(StillGlyph.ChevronsUpDown.stroke * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            val d = GlyphMotion.CHEVRONS_PART * u * k.value
            translate(top = -d) { drawPath(up.path, color, style = stroke) }
            translate(top = d) { drawPath(down.path, color, style = stroke) }
        }
    })
}

/**
 * A check that is drawn in when it [arrives] (a song just kept): along its stroke, a little past its end and back.
 * Shown from the start, or with less motion, it is simply there. A pack's own check shows whole.
 */
@Composable
internal fun DrawnCheck(arrives: Boolean, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val reduced = reducedMotion()
    if (!arrives || reduced || StillGlyph.Check.id in LocalStillIcons.current) { GlyphIcon(StillGlyph.Check, color, size, modifier); return }
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val end = GlyphMotion.CHECK_DRAW_MS + GlyphMotion.CHECK_BACK_MS
        clock.animateTo(end, tween(end.toInt(), easing = LinearEasing))
    }
    Spacer(modifier.size(size).drawWithCache {
        val u = this.size.width / 24f
        // The check's two strokes as points, the last one stretched by the run so it can pass its end.
        val pts = floatArrayOf(6.5f, 12.5f, 10f, 16f, 17.5f, 8f)
        val l1 = hypot(pts[2] - pts[0], pts[3] - pts[1])
        val l2 = hypot(pts[4] - pts[2], pts[5] - pts[3])
        val over = GlyphMotion.past(l1 + l2, 1.5f / u)
        val piece = Path()
        val stroke = Stroke(StillGlyph.Check.stroke * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            val (drawn, alpha) = GlyphMotion.check(clock.value, l1 + l2, over)
            piece.reset()
            piece.moveTo(pts[0] * u, pts[1] * u)
            if (drawn <= l1) {
                val k = drawn / l1
                piece.lineTo((pts[0] + (pts[2] - pts[0]) * k) * u, (pts[1] + (pts[3] - pts[1]) * k) * u)
            } else {
                piece.lineTo(pts[2] * u, pts[3] * u)
                val k = (drawn - l1) / l2
                piece.lineTo((pts[2] + (pts[4] - pts[2]) * k) * u, (pts[3] + (pts[5] - pts[3]) * k) * u)
            }
            drawPath(piece, color, alpha = alpha, style = stroke)
        }
    })
}

/** A brief direction cue per press. Holding, hovering and release all end at the centre. */
@Composable
internal fun Modifier.pressNudge(source: InteractionSource, x: Dp = 0.dp, y: Dp = 0.dp): Modifier {
    val reduced = reducedMotion()
    val k = remember { Animatable(0f) }
    LaunchedEffect(source, reduced) {
        k.snapTo(0f)
        if (reduced) return@LaunchedEffect
        // Release must not cancel the return; each new press replaces the whole gesture.
        source.interactions.filterIsInstance<PressInteraction.Press>().collectLatest {
            k.snapTo(0f)
            k.animateTo(1f, tween(80, easing = StillTokens.easeOut))
            k.animateTo(0f, tween(160, easing = StillTokens.easeOutStrong))
        }
    }
    return graphicsLayer {
        translationX = x.value.coerceIn(-1.5f, 1.5f).dp.toPx() * k.value
        translationY = y.value.coerceIn(-1.5f, 1.5f).dp.toPx() * k.value
    }
}
