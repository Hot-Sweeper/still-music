package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Eq
import app.still.music.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * The equalizer as a curve you hold (app.js eqCard, songsound.js eqHtml): one
 * Still dot per band on a graph from 28 Hz to 22 kHz, and a smooth line that
 * passes through every dot (a monotone cubic, as the desktop's) with a soft
 * fill to the 0 dB line. A brief hold lifts a dot, then
 * the finger moves it up or down, half a dB a step, a tick each whole
 * dB and a firmer one at 0 dB and the ends; sideways never changes the band.
 * A double tap flattens it. The phone's song sheet and Settings use the same one.
 */

/** Where things sit on the graph, as the desktop's (app.js eqX, eqY). */
internal object EqPlot {
    private val LO = ln(28.0)
    private val HI = ln(22000.0)

    /** How far across (0..1) [hz] sits, on a log scale. */
    fun x(hz: Double): Float = ((ln(hz) - LO) / (HI - LO)).toFloat()

    /** The frequency at [x] (0..1 across). */
    fun hz(x: Float): Double = exp(LO + x * (HI - LO))

    /** The band whose column holds [x] (0..1 across): the nearest dot, so a thumb never has to hit it exactly. */
    fun band(x: Float): Int {
        var best = 0
        var d = Float.MAX_VALUE
        for (i in Eq.BANDS.indices) {
            val e = abs(x(Eq.BANDS[i]) - x)
            if (e < d) { d = e; best = i }
        }
        return best
    }

    /** The gain a drag leads to: from [start], [dy] px down a range [span] px tall (the whole -12..+12), in [eqStep] steps. */
    fun drag(start: Float, dy: Float, span: Float): Float = eqStep(start - dy / span.coerceAtLeast(1f) * 2 * Eq.RANGE)
}

/** Where a value sits, 0 (top, +12 dB) to 1 (bottom, -12 dB). */
internal fun eqY(v: Float) = (Eq.RANGE - v.coerceIn(-Eq.RANGE, Eq.RANGE)) / (2 * Eq.RANGE)

/** Half a dB a step, flat a little sticky (as the desktop's curve). */
internal fun eqStep(v: Float): Float {
    val s = ((v * 2).roundToInt() / 2f).coerceIn(-Eq.RANGE, Eq.RANGE)
    return if (abs(s) < 0.75f) 0f else s
}

/** A half-step request from TalkBack or the keyboard must be able to leave sticky zero. */
private fun adjustedGain(from: Float, target: Float): Float =
    if (from == 0f && abs(target) == 0.5f) target * 2 else eqStep(target)

/** "60", "2.4k", "15k". */
internal fun eqHz(f: Double) = if (f >= 1000) "${(f / 1000).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }}k" else f.toInt().toString()

/**
 * The line and its fill, kept between frames: a monotone cubic through the
 * dots (Fritsch and Carlson, app.js / adjust.js eqCurve), flat out to both
 * edges from the end dots, so it passes exactly through every dot and never
 * swings past one or below a flat band. Worked out anew only when the gains
 * or the size change, into the same arrays and paths: drawing allocates nothing.
 */
internal class EqCurveCache {
    private val built = FloatArray(Eq.BANDS.size) { Float.NaN }
    private var w = -1f
    private var h = -1f
    private var inset = -1f
    /** The knots: the left edge, the six dots, the right edge (px), and the line's slope at each. */
    val kx = FloatArray(Eq.BANDS.size + 2)
    val ky = FloatArray(Eq.BANDS.size + 2)
    private val km = FloatArray(Eq.BANDS.size + 2)
    private val sec = FloatArray(Eq.BANDS.size + 1)
    val line = Path()
    val fill = Path()
    var zero = 0f; private set

    /** The y of [db] on a graph [height] px tall whose ±12 dB sit [inset] px in from its edges. */
    fun y(db: Float, height: Float = h, inset: Float = this.inset) = inset + eqY(db) * (height - 2 * inset)

    /** Where the line is at [x] px across (the same cubic the path draws). */
    fun yAt(x: Float): Float {
        val n = kx.size
        if (x <= kx[0]) return ky[0]
        if (x >= kx[n - 1]) return ky[n - 1]
        var i = 0
        while (x > kx[i + 1]) i++
        val dx = kx[i + 1] - kx[i]
        val t = (x - kx[i]) / dx
        val t2 = t * t; val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * ky[i] + (t3 - 2 * t2 + t) * dx * km[i] + (-2 * t3 + 3 * t2) * ky[i + 1] + (t3 - t2) * dx * km[i + 1]
    }

    /** Brings the line up to gains [g] on a [width] x [height] graph. True when anything changed. */
    fun build(g: FloatArray, width: Float, height: Float, inset: Float): Boolean {
        if (width == w && height == h && inset == this.inset && g.indices.all { g[it] == built[it] }) return false
        w = width; h = height; this.inset = inset
        g.copyInto(built)
        zero = y(0f)
        val n = kx.size
        kx[0] = 0f; ky[0] = y(g[0])
        for (i in g.indices) { kx[i + 1] = EqPlot.x(Eq.BANDS[i]) * width; ky[i + 1] = y(g[i]) }
        kx[n - 1] = width; ky[n - 1] = y(g[g.size - 1])
        for (i in 0 until n - 1) sec[i] = (ky[i + 1] - ky[i]) / (kx[i + 1] - kx[i])
        // Flat at the edges and wherever the line turns; elsewhere the harmonic mean of the slopes either side.
        for (i in 0 until n) km[i] = if (i == 0 || i == n - 1 || sec[i - 1] * sec[i] <= 0f) 0f else 2f / (1f / sec[i - 1] + 1f / sec[i])
        line.rewind(); fill.rewind()
        line.moveTo(kx[0], ky[0])
        fill.moveTo(kx[0], zero); fill.lineTo(kx[0], ky[0])
        for (i in 0 until n - 1) {
            val d = (kx[i + 1] - kx[i]) / 3
            val x1 = kx[i] + d; val y1 = ky[i] + km[i] * d
            val x2 = kx[i + 1] - d; val y2 = ky[i + 1] - km[i + 1] * d
            line.cubicTo(x1, y1, x2, y2, kx[i + 1], ky[i + 1])
            fill.cubicTo(x1, y1, x2, y2, kx[i + 1], ky[i + 1])
        }
        fill.lineTo(kx[n - 1], zero)
        fill.close()
        return true
    }
}

/** The graph's height (the dots' area); the frequencies sit under it. */
private val PLOT_H = 136.dp
/** A dot's radius at rest, as the desktop's 14 px dot. */
private val DOT_R = 7.dp
private val DOT_HIT_RADIUS = 20.dp
private const val DOT_HOLD_MS = 180L
/** A held dot grows this much (app.css .eq-dot.held). */
private const val DOT_HELD = 1.35f
/** The ±12 dB lines sit this far in from the graph's edges, so a held dot at an end stays whole. */
private val PLOT_INSET = 10.dp
/** How long a preset's curve takes to glide to its new shape (Still's sheet enter, as Auto's glide). */
private const val GLIDE_MS = 380

/**
 * Gain and scroll share an axis. Leave all movement to the page unless the
 * same finger stays within slop for the whole hold. Start from its position
 * at lift so small movements during the hold never change the sound.
 */
private suspend fun AwaitPointerEventScope.awaitDotHold(down: PointerInputChange): Offset? {
    var anchor = down.position
    val cancelled = withTimeoutOrNull(DOT_HOLD_MS) {
        while (true) {
            val c = awaitPointerEvent().changes.singleOrNull() ?: break
            if (c.id != down.id || !c.pressed || c.isConsumed) break
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            anchor = c.position
            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
        }
    }
    return if (cancelled == null) anchor else null
}

/**
 * The equalizer's graph for six [gains]. [onMove] hears every step while a
 * finger holds a dot (the new six gains), [onDone] when it lets go. New gains
 * from outside (a preset, Reset, a double tap) glide there, or jump with
 * reduced motion. [surface] is what the graph sits on: a dot's centre is
 * filled with it, so the line stops at the ring.
 */
@Composable
internal fun EqCurve(gains: FloatArray, surface: Color, onMove: (FloatArray) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    val scope = rememberCoroutineScope()
    val reduced = reducedMotion()
    val density = LocalDensity.current
    val g by rememberUpdatedState(gains)
    val move by rememberUpdatedState(onMove)
    val done by rememberUpdatedState(onDone)
    val nb = Eq.BANDS.size

    // What is drawn: the gains themselves while a dot is held, a glide between gains otherwise. Changed in place,
    // with `frame` counting the changes so drawing and the dots' places follow without a recomposition.
    val shown = remember { gains.copyOf() }
    var frame by remember { mutableIntStateOf(0) }
    var focused by remember { mutableIntStateOf(-1) }
    var held by remember { mutableIntStateOf(-1) }
    var grown by remember { mutableIntStateOf(-1) }
    val grow = remember { Animatable(1f) }
    val cache = remember { EqCurveCache() }
    val dash = remember(density) { with(density) { PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())) } }

    LaunchedEffect(gains.contentHashCode()) {
        if (shown.contentEquals(gains)) return@LaunchedEffect
        if (held >= 0 || reduced) { gains.copyInto(shown); frame++; return@LaunchedEffect }
        val from = shown.copyOf(); val to = gains.copyOf()
        var t0 = -1L
        while (true) {
            val k = withFrameNanos { now ->
                if (t0 < 0) t0 = now
                ((now - t0) / 1e6f / GLIDE_MS).coerceAtMost(1f)
            }
            val e = StillTokens.ease.transform(k)
            for (i in 0 until nb) shown[i] = from[i] + (to[i] - from[i]) * e
            frame++
            if (k >= 1f) break
        }
    }

    fun go(i: Int, v: Float) {
        val felt = shown[i]
        if (v == 0f || abs(v) == Eq.RANGE) feel?.play(Tap.Arm)
        else if (floor(v) != floor(felt) || floor(-v) != floor(-felt)) feel?.play(Tap.Tick)
        val next = g.copyOf().also { it[i] = v }
        next.copyInto(shown)
        frame++
        move(next)
    }
    fun release(changed: Boolean) {
        held = -1
        scope.launch { grow.animateTo(1f, tween(StillTokens.pressOutMs, easing = StillTokens.easeOutStrong)) }
        if (changed) done()
    }
    /** A double tap, arrow key or TalkBack adjustment glides to its new value. */
    fun set(i: Int, v: Float) {
        if (v == g[i]) { done(); return }
        if (v == 0f) feel?.play(Tap.Arm)
        move(g.copyOf().also { it[i] = v })
        done()
    }

    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(PLOT_H)
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { at -> set(EqPlot.band(at.x / size.width), 0f) }) }
                .pointerInput(Unit) {
                    val inset = PLOT_INSET.toPx()
                    val radius = DOT_HIT_RADIUS.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val i = EqPlot.band(down.position.x / size.width)
                        val dot = Offset(EqPlot.x(Eq.BANDS[i]) * size.width, cache.y(shown[i], size.height.toFloat(), inset))
                        if ((down.position - dot).getDistance() > radius) return@awaitEachGesture

                        val anchor = awaitDotHold(down) ?: return@awaitEachGesture

                        val start = shown[i]
                        val span = size.height - 2 * inset
                        var changed = false
                        held = i; grown = i
                        feel?.play(Tap.Arm)
                        scope.launch { grow.animateTo(DOT_HELD, tween(if (reduced) 0 else 260, easing = StillTokens.easeOvershoot)) }
                        try {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (c.isConsumed) break
                                c.consume()
                                if (!c.pressed) break
                                val v = EqPlot.drag(start, c.position.y - anchor.y, span)
                                if (v != shown[i]) {
                                    changed = true
                                    go(i, v)
                                }
                            }
                        } finally {
                            release(changed)
                        }
                    }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                frame // drawn again whenever the shown gains change
                val inset = PLOT_INSET.toPx()
                cache.build(shown, size.width, size.height, inset)
                val z = cache.zero
                drawLine(th.c.text.copy(alpha = 0.16f), Offset(0f, z), Offset(size.width, z), 1.dp.toPx(), pathEffect = dash)
                drawPath(cache.fill, th.c.text.copy(alpha = if (th.dark) 0.08f else 0.06f))
                drawPath(cache.line, th.c.text, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val r = DOT_R.toPx()
                val ring = 2.dp.toPx()
                for (i in 0 until nb) {
                    val big = if (i == grown) grow.value else 1f
                    val c = Offset(EqPlot.x(Eq.BANDS[i]) * size.width, cache.y(shown[i]))
                    if (i == focused) drawCircle(th.c.text, 13.dp.toPx(), c, style = Stroke(1.dp.toPx()))
                    val rr = r * big
                    // Held, the dot fills in (app.css .eq-dot.held): the fill grows with it.
                    val filled = if (i == grown) ((big - 1f) / (DOT_HELD - 1f)).coerceIn(0f, 1f) else 0f
                    drawCircle(surface, rr, c)
                    if (filled > 0f) drawCircle(th.c.text.copy(alpha = filled), rr, c)
                    drawCircle(th.c.text, rr - ring / 2, c, style = Stroke(ring))
                }
            }
            // A node per dot for TalkBack, where the dot is: its band, its value, adjustable, and Flatten.
            val flatten = stringResource(R.string.eq_flatten)
            for (i in 0 until nb) {
                val name = stringResource(R.string.sound_eq_band, "${eqHz(Eq.BANDS[i])} Hz")
                val value = stringResource(R.string.sound_db, decibels(gains[i]))
                Box(
                    Modifier
                        .layout { m, c ->
                            val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                            layout(p.width, p.height) {
                                frame
                                val x = EqPlot.x(Eq.BANDS[i]) * c.maxWidth
                                val y = cache.y(shown[i], c.maxHeight.toFloat(), PLOT_INSET.toPx())
                                p.place((x - p.width / 2).roundToInt(), (y - p.height / 2).roundToInt())
                            }
                        }
                        .size(DOT_HIT_RADIUS * 2)
                        .onFocusChanged {
                            if (it.isFocused) focused = i else if (focused == i) focused = -1
                        }
                        .onKeyEvent { event ->
                            val direction = when (event.key) {
                                Key.DirectionUp -> 1
                                Key.DirectionDown -> -1
                                else -> return@onKeyEvent false
                            }
                            if (event.type == KeyEventType.KeyDown) {
                                set(i, adjustedGain(g[i], g[i] + direction * 0.5f))
                            }
                            true
                        }
                        .focusable()
                        .semantics {
                            contentDescription = name
                            stateDescription = value
                            progressBarRangeInfo = ProgressBarRangeInfo(gains[i], -Eq.RANGE..Eq.RANGE, steps = (4 * Eq.RANGE).toInt() - 1)
                            setProgress { v -> set(i, adjustedGain(g[i], v)); true }
                            customActions = listOf(CustomAccessibilityAction(flatten) { set(i, 0f); true })
                        },
                )
            }
            // The held dot's value, just above it (beside it near the top, where there is no room).
            val shownAlpha by animateFloatAsState(if (held >= 0) 1f else 0f, tween(if (held >= 0) StillTokens.pressInMs else StillTokens.hoverMs, easing = StillTokens.easeOut), label = "eqValue")
            if (shownAlpha > 0f && grown >= 0) {
                val b = grown
                val label by remember(b) { derivedStateOf { frame; decibels(shown[b]) } }
                BasicText(
                    stringResource(R.string.sound_db, label),
                    Modifier
                        .layout { m, c ->
                            val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                            layout(p.width, p.height) {
                                frame
                                val inset = PLOT_INSET.toPx()
                                val x = EqPlot.x(Eq.BANDS[b]) * c.maxWidth
                                val y = cache.y(shown[b], c.maxHeight.toFloat(), inset)
                                val gap = DOT_R.toPx() * DOT_HELD + 6.dp.toPx()
                                val above = y - gap - p.height
                                if (above >= -inset) {
                                    val left = (x - p.width / 2).coerceIn(0f, (c.maxWidth - p.width).toFloat())
                                    p.place(left.roundToInt(), above.roundToInt())
                                } else {
                                    // Near the top there is no room above: beside the dot, on the side with room.
                                    val right = x + gap
                                    val left = if (right + p.width <= c.maxWidth) right else x - gap - p.width
                                    p.place(left.roundToInt(), (y - p.height / 2f).roundToInt())
                                }
                            }
                        }
                        .graphicsLayer { alpha = shownAlpha }
                        .clip(rounded(7.dp)).background(th.c.text).padding(horizontal = 7.dp, vertical = 3.dp),
                    style = ThemeType.small.copy(color = th.canvas, fontSize = 11.5.sp, fontWeight = FontWeight(650), fontFeatureSettings = "tnum"),
                )
            }
        }
        // The frequencies, each under its dot.
        Layout(
            content = { for (f in Eq.BANDS) BasicText(eqHz(f), style = ThemeType.small.copy(color = th.c.muted, fontSize = 11.sp, fontFeatureSettings = "tnum")) },
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        ) { ms, c ->
            val ps = ms.map { it.measure(c.copy(minWidth = 0)) }
            val h = ps.maxOf { it.height }
            layout(c.maxWidth, h) {
                ps.forEachIndexed { i, p ->
                    val x = EqPlot.x(Eq.BANDS[i]) * c.maxWidth - p.width / 2f
                    p.place(x.coerceIn(0f, (c.maxWidth - p.width).toFloat()).roundToInt(), 0)
                }
            }
        }
    }
}

