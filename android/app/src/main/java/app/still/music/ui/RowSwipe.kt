package app.still.music.ui

import app.still.kit.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A row's sideways swipe. A song row (SongRow in Rows.kt): right plays next, left
 * adds to the queue. A playlist in Library: left deletes it, right is the pages'
 * ([RowSwipe.Look]: which sides a row has and what each shows). Only a glyph shows in the opening gap, near the edge it
 * opens from, so a short pull already shows it whole. It grows and fades in
 * as the pull nears the trigger. When the action arms it pops with a tick and
 * the gap turns over: the text colour grows out of the glyph as a circle until
 * it fills the gap, and the glyph takes the canvas colour. Let go past the
 * trigger and the action runs (unless it was a throw toward a page); the glyph
 * nods while the row springs home. Which swipes are the row's and which the
 * pages' (direction first, then speed, then a short trial, leaning to the pages
 * near the row's edge): [claim], [toPages], [lean].
 *
 * The rules are plain functions on pixels so tests can hold them; Metrics
 * turns the dp values into pixels once per density.
 */
object RowSwipe {
    /** Where the action arms: how far the row has moved aside (the gap it opens). */
    const val TRIGGER_DP = 80f
    /** How far the finger pulls, after the row took the swipe, to open the gap to TRIGGER_DP: it gets heavier on the way. */
    const val REACH_DP = 88f
    /** Up to here the row follows the finger one to one; then each dp of finger moves it less, down to STRETCH_GIVE at the trigger. */
    const val SOFT_DP = 56f
    /** Coming back this far under the trigger disarms it again (no flicker at the edge). */
    const val HYSTERESIS_DP = 8f
    /** Past the trigger the row gives less and less, never more than this much further. */
    const val STRETCH_DP = 96f
    /** How much of the finger the row follows at the trigger and right past it (then less). */
    const val STRETCH_GIVE = 0.5f
    /** The row takes the gesture only when it starts at least this much more sideways than up or down (about 27 degrees). */
    const val AXIS_RATIO = 2f
    /**
     * Where the pages could take a swipe too (a page lies that way), a finger faster than this is a page swipe:
     * at the touch slop (over START_MS) the pages take it themselves; later, while the row holds it on trial
     * (over TREND_MS, until the gap reaches the trigger), the row hands it to them. Where no page lies that way
     * the row takes any sideways swipe, whatever its speed (December 2026: a quick swipe switches pages,
     * a deliberate one queues; 900 dp/s at the slop only, and 300 before that).
     */
    const val PAGE_DPS = 1100f
    /** The window the start speed is measured over, at the touch slop. */
    const val START_MS = 48L
    /** The window the speed is measured over while the swipe is on trial. */
    const val TREND_MS = 32L
    /**
     * A start between this and PAGE_DPS could be either: for its first HOLD_MS the row also looks AHEAD_MS ahead
     * at the finger's acceleration (since the slop), so a flick that is still speeding up goes to the pages sooner.
     * A slower start is plainly a pull and is judged on its speed alone.
     */
    const val PULL_DPS = 600f
    const val HOLD_MS = 64L
    const val AHEAD_MS = 16L
    /**
     * Past the trigger the action arms only once the finger has slowed down: it moved less than
     * SETTLE_DP in the last SETTLE_MS (under 700 dp/s, or held still): a pull arms as it gets there,
     * a throw through the trigger does not (a pull let go before it armed still runs, RELEASE_DPS).
     */
    const val SETTLE_MS = 100L
    const val SETTLE_DP = 70f
    /**
     * Let go past the trigger before it armed, with the finger slower than this: it runs anyway (the intent was
     * plain, December 2026: pulls let go a moment early did nothing). Faster is a throw and springs back.
     */
    const val RELEASE_DPS = 1500f
    /** An armed swipe thrown back this fast is called off. */
    const val CANCEL_DPS = 700f
    /** The glyph's box, and where its centre stays once the gap is wide enough. */
    const val ICON_DP = 24f
    const val ICON_PIN_DP = 36f
    /** Room kept around the glyph in a narrow gap, so it is never cut. */
    const val ICON_MARGIN_DP = 6f
    /** The glyph fades in from this gap over FADE_SPAN_DP. */
    const val FADE_FROM_DP = 10f
    const val FADE_SPAN_DP = 34f
    /** Scale at rest and the pop when it arms. */
    const val SCALE_MIN = 0.6f
    const val POP = 0.15f
    /** The way home after letting go: critically damped, soft enough that the glyph's nod is seen. */
    const val HOME_STIFFNESS = 200f
    /** The revealed area: text colour at this alpha, deeper once armed (under the fill, seen while it grows and shrinks). */
    const val TINT_REST = 0.06f
    const val TINT_ARMED = 0.13f

    /**
     * A swipe that lands near the line between two rows leans toward the pages (December 2026: a finger between
     * two songs more likely means the next page; not extremely easy, just more likely). How much it leans ([lean], 0
     * to 1) grows smoothly toward the row's top and bottom edges from EDGE_ZONE of the row's height in (24 dp of a
     * 64 dp song row); the middle 16 dp of it are not touched at all. At the very edge PAGE_DPS (and with it
     * PULL_DPS, in proportion) comes down to EDGE_PAGE_DPS, at the slop and on trial alike, and the row's trigger
     * moves out by EDGE_TRIGGER_DP, so a casual swipe there is not caught as a queue. Only where a page lies that
     * way: elsewhere the row takes every swipe as before. The rows abut (no gap), so their edges are the line.
     */
    const val EDGE_ZONE = 0.375f
    const val EDGE_PAGE_DPS = 650f
    const val EDGE_TRIGGER_DP = 16f

    /** How much a swipe landing at [y] in a row [height] tall leans toward the pages: 1 on its edge, 0 from EDGE_ZONE of the height in, smoothstep between. */
    fun lean(y: Float, height: Float): Float {
        if (height <= 0f) return 0f
        val d = min(y, height - y).coerceAtLeast(0f)
        val u = (1f - d / (EDGE_ZONE * height)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    /** The numbers in px for one density; with [lean] (see lean), those of a swipe that landed near a row's edge. */
    class Metrics(val density: Float, val lean: Float = 0f) {
        /** How far the trigger (and the one to one part before it) moves out, and how much slower a page swipe may be. */
        private val out = lean * EDGE_TRIGGER_DP * density
        private val slower = 1f - lean * (1f - EDGE_PAGE_DPS / PAGE_DPS)
        val trigger = TRIGGER_DP * density + out
        val reach = REACH_DP * density + out
        val soft = SOFT_DP * density + out
        val hysteresis = HYSTERESIS_DP * density
        val stretch = STRETCH_DP * density
        val page = PAGE_DPS * density * slower
        val pull = PULL_DPS * density * slower
        val settle = SETTLE_DP * density
        val cancel = CANCEL_DPS * density
        val releaseMax = RELEASE_DPS * density
        val icon = ICON_DP * density
        val pin = ICON_PIN_DP * density
        val margin = ICON_MARGIN_DP * density
        val fadeFrom = FADE_FROM_DP * density
        val fadeSpan = FADE_SPAN_DP * density
        /** The bend between SOFT and the trigger: offset = soft + u - bend * u * u (u: finger past soft). */
        internal val bend = (1f - STRETCH_GIVE) / (2f * (reach - soft))

        /** These numbers for a swipe leaning [w] toward the pages (this very object when it does not lean). */
        fun leaning(w: Float): Metrics = if (w <= 0f) this else Metrics(density, w)
    }

    /** What the row does with a gesture so far: not sure yet, take it, or leave it to the list and the pages. */
    enum class Claim { Wait, Take, Pass }

    /**
     * The pages a row sits on, as far as its swipe needs them (App.kt gives the pager's): whether they could take
     * a swipe going the finger's way, and the way to hand them one the row took first.
     */
    interface Pages {
        /** A page lies the way a finger going [dir] (over 0: right) would pull in, and the pages can be swiped now. */
        fun canGo(dir: Float): Boolean
        /** Goes on with a swipe as a page swipe, [dx] px already travelled (the row's own offset, so nothing jumps under the finger). */
        fun takeOver(dx: Float): Swipe
    }

    /** A swipe handed to the pages: each sideways move in px, then the finger's velocity as it lets go (0 if lost). */
    interface Swipe {
        fun move(dx: Float)
        fun end(velocity: Float)
        fun cancel() = end(0f)
    }

    /** A side's glyph, drawn on a 24 unit box ([u] px a unit) with [stroke], nodding as [nod] goes from 0 back to 1 after its action ran. */
    fun interface Glyph { fun DrawScope.draw(color: Color, u: Float, stroke: Float, nod: Float) }

    /**
     * One side of a row's swipe: the glyph waiting in the gap, the colour the gap turns to once armed ([fill],
     * from the row's text, muted and canvas colours) and the glyph's colour on that fill ([onFill], from canvas).
     */
    class Side(val glyph: Glyph, val fill: (text: Color, muted: Color, canvas: Color) -> Color, val onFill: (canvas: Color) -> Color = { it })

    /** Which sides a row can be swiped to (null: none; a start that way is left to the pages) and what each shows. */
    class Look(val right: Side?, val left: Side?) {
        fun has(dir: Float): Boolean = if (dir > 0f) right != null else if (dir < 0f) left != null else true
        companion object {
            /** A song: right plays next (the text colour fills), left adds to the queue (a deeper grey, so the two read apart). */
            val Queue = Look(right = Side(PlayNextGlyph, fill = { text, _, _ -> text }), left = Side(AddQueueGlyph, fill = { _, muted, canvas -> lerp(muted, canvas, QUEUE_FILL_DEEP) }))
            /** A side for each thing a pack or you may give a row's swipe (contracts/gestures.json row.*); null: nothing that way. */
            fun side(action: String?): Side? = when (action) {
                "playNext" -> Queue.right
                "queue" -> Queue.left
                "like" -> Side(pathGlyph(StillGlyph.Gem.path), fill = { text, _, _ -> text })
                "playlist" -> Side(pathGlyph(StillGlyph.Playlist.path), fill = { _, muted, canvas -> lerp(muted, canvas, QUEUE_FILL_DEEP) })
                "radio" -> Side(pathGlyph(StillGlyph.Radio.path), fill = { _, muted, canvas -> lerp(muted, canvas, QUEUE_FILL_DEEP) })
                else -> null
            }
            /** A song with [right] and [left] (action names): play next and add to queue unless a pack or you chose others. */
            fun song(right: String?, left: String?): Look =
                if (right == "playNext" && left == "queue") Queue else Look(side(right), side(left))
            /** A playlist: left deletes it, on Still's danger red with the glyph in white; right is the pages'. */
            fun delete(danger: Color) = Look(right = null, left = Side(TrashGlyph, fill = { _, _, _ -> danger }, onFill = { Color.White }))
        }
    }

    /**
     * Whose a gesture is once it has moved ([dx], [dy]) from where it landed at [speed] px/s (over START_MS):
     * decided at the touch slop, where the list and the pages decide too. Only a clearly sideways start toward a
     * side the row has is the row's; where the pages could take it too ([contested]: a page lies that way), only
     * if it is not quick. A row that takes a contested swipe still holds it on trial ([toPages]).
     */
    fun claim(dx: Float, dy: Float, speed: Float, slop: Float, m: Metrics, look: Look = Look.Queue, contested: Boolean = true): Claim {
        if (hypot(dx, dy) < slop) return Claim.Wait
        if (abs(dx) < abs(dy) * AXIS_RATIO || !look.has(dx)) return Claim.Pass
        return if (contested && speed >= m.page) Claim.Pass else Claim.Take
    }

    /**
     * Whether a contested swipe the row took is a page swipe after all: asked on every move until the gap reaches
     * the trigger. [v] is the finger's sideways speed over the last TREND_MS, [start] its speed at the slop and
     * [since] the ms since then. Faster than PAGE_DPS: the pages'. A start that could be either (over PULL_DPS)
     * for its first HOLD_MS: also where its speed is headed AHEAD_MS on, at the acceleration it has had since the slop.
     */
    fun toPages(v: Float, start: Float, since: Long, m: Metrics): Boolean {
        if (v >= m.page) return true
        if (start <= m.pull || since < AHEAD_MS || since > HOLD_MS) return false
        return v + (v - start) / since * AHEAD_MS >= m.page
    }

    /** Where the row sits for a finger that has moved [raw]: one to one, heavier toward the trigger, then a rubber band. */
    fun resist(raw: Float, m: Metrics): Float {
        val a = abs(raw)
        if (a <= m.soft) return raw
        if (a <= m.reach) {
            val u = a - m.soft
            return sign(raw) * (m.soft + u - m.bend * u * u)
        }
        val x = a - m.reach
        return sign(raw) * (m.trigger + m.stretch * (1f - 1f / (x * STRETCH_GIVE / m.stretch + 1f)))
    }

    /** The finger's travel that puts the row at [offset] (resist backwards), to catch a row that is still moving. */
    fun unresist(offset: Float, m: Metrics): Float {
        val a = abs(offset)
        if (a <= m.soft) return offset
        if (a <= m.trigger) {
            val o = a - m.soft
            val u = (1f - sqrt(max(0f, 1f - 4f * m.bend * o))) / (2f * m.bend)
            return sign(offset) * (m.soft + u)
        }
        val f = ((a - m.trigger) / m.stretch).coerceAtMost(0.999f)
        return sign(offset) * (m.reach + (1f / (1f - f) - 1f) * m.stretch / STRETCH_GIVE)
    }

    /** How fast the row moves for the finger's speed at [raw] (the slope of resist). */
    fun give(raw: Float, m: Metrics): Float {
        val a = abs(raw)
        if (a <= m.soft) return 1f
        if (a <= m.reach) return 1f - 2f * m.bend * (a - m.soft)
        val d = (a - m.reach) * STRETCH_GIVE / m.stretch + 1f
        return STRETCH_GIVE / (d * d)
    }

    /**
     * Which action is armed (+1 play next, -1 add to queue, 0 none) at [offset], given what was armed.
     * It arms past the trigger only when the finger has [settled] there; once armed it holds a little under it.
     */
    fun armedAfter(armed: Int, offset: Float, trigger: Float, hysteresis: Float, settled: Boolean = true): Int {
        val s = sign(offset).toInt()
        val a = abs(offset)
        return when {
            s != 0 && armed == s && a >= trigger - hysteresis -> armed
            s != 0 && a >= trigger && settled -> s
            else -> 0
        }
    }

    /**
     * What letting go does: +1 play next, -1 add to queue, 0 nothing. [velocity] is the row's, in px/s, [finger] the finger's.
     * An armed swipe runs (the tick was felt), and one let go past the trigger before it armed, unless it was a throw
     * that the pages could have meant ([contested]); a short quick flick only springs back.
     */
    fun onRelease(offset: Float, velocity: Float, armed: Int, m: Metrics, finger: Float = Float.POSITIVE_INFINITY, contested: Boolean = true): Int {
        val s = sign(offset).toInt()
        if (s == 0) return 0
        // Past the trigger but not armed yet (let go while still moving): a pull, not a throw, still runs.
        // Where no page lies that way a throw runs too: it can only have meant the row.
        if (armed == 0 && abs(offset) >= m.trigger && (!contested || abs(finger) < m.releaseMax)) return s
        if (armed != s) return 0
        return if (velocity * s <= -m.cancel) 0 else s
    }

    /**
     * The finger's way since it landed, as (time, x, y) samples, to tell a pull from a throw:
     * how fast it started and whether it has slowed down. Times are uptime ms, as input events carry them.
     */
    class Trail {
        private val t = LongArray(CAP)
        private val x = FloatArray(CAP)
        private val y = FloatArray(CAP)
        private var n = 0
        private var head = 0

        fun reset(time: Long, px: Float, py: Float) { n = 0; head = 0; add(time, px, py) }

        fun add(time: Long, px: Float, py: Float) {
            val i = (head + n) % CAP
            t[i] = time; x[i] = px; y[i] = py
            if (n < CAP) n++ else head = (head + 1) % CAP
        }

        private fun idx(k: Int) = (head + k) % CAP

        /** Where the finger was at [time] (between samples a straight line; before the first, the first). */
        private fun at(time: Long): Pair<Float, Float> {
            if (n == 0) return 0f to 0f
            if (time <= t[idx(0)]) return x[idx(0)] to y[idx(0)]
            for (k in n - 1 downTo 0) {
                val i = idx(k)
                if (t[i] <= time) {
                    if (k == n - 1) return x[i] to y[i]
                    val j = idx(k + 1)
                    val f = if (t[j] == t[i]) 1f else (time - t[i]).toFloat() / (t[j] - t[i])
                    return (x[i] + (x[j] - x[i]) * f) to (y[i] + (y[j] - y[i]) * f)
                }
            }
            return x[idx(0)] to y[idx(0)]
        }

        /** How far sideways the finger moved over the [window] ms before [now] (from where it landed, if that was later). */
        fun movedX(now: Long, window: Long): Float {
            if (n == 0) return 0f
            return abs(at(now).first - at(now - window).first)
        }

        /** Its speed in px/s over the [window] ms before [now], or since it landed if that is shorter (8 ms at least). */
        fun speed(now: Long, window: Long): Float {
            if (n == 0) return 0f
            val from = max(now - window, t[idx(0)])
            val ms = max(8L, now - from)
            val (x0, y0) = at(from)
            val (x1, y1) = at(now)
            return hypot(x1 - x0, y1 - y0) * 1000f / ms
        }

        /** Its sideways speed in px/s over the [window] ms before [now], or since it landed if that is shorter (8 ms at least). */
        fun speedX(now: Long, window: Long): Float {
            if (n == 0) return 0f
            val from = max(now - window, t[idx(0)])
            val ms = max(8L, now - from)
            return abs(at(now).first - at(from).first) * 1000f / ms
        }

        private companion object { const val CAP = 64 }
    }

    /**
     * The armed fill's radius at [progress] (0 to 1): a circle from the glyph's
     * centre, [center] in from the edge the gap opens at, that at 1 reaches the
     * gap's farthest corner, so the whole gap is covered.
     */
    fun fillRadius(progress: Float, gap: Float, center: Float, height: Float): Float =
        progress.coerceIn(0f, 1f) * hypot(max(center, gap - center), height / 2f)

    /** The glyph's centre, from the edge the gap opens at: the middle of the gap, then pinned. */
    fun iconCenter(gap: Float, pin: Float): Float = min(gap / 2f, pin)

    /** The glyph's scale before any pop: 0.6 growing to 1 at the trigger, and never wider than the gap allows. */
    fun iconScale(gap: Float, m: Metrics): Float {
        val p = (gap / m.trigger).coerceIn(0f, 1f)
        val eased = 1f - (1f - p) * (1f - p)
        val wanted = SCALE_MIN + (1f - SCALE_MIN) * eased
        val room = ((gap - 2f * m.margin) / m.icon).coerceAtLeast(0f)
        return min(wanted, room)
    }

    /** The glyph's alpha before arming: in from FADE_FROM_DP over FADE_SPAN_DP, eased. */
    fun iconAlpha(gap: Float, m: Metrics): Float {
        val p = ((gap - m.fadeFrom) / m.fadeSpan).coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }

    /** The light tick when the action arms; Android 14's threshold feel when the phone has it. */
    fun hapticArm(view: View, on: Boolean) {
        Tactile.play(view, if (on) Tap.Arm else Tap.Disarm)
    }
}

/**
 * One row's swipe while it moves. Everything that changes per frame is read
 * in drawing and layer lambdas only, so a swipe never recomposes the row.
 */
@Stable
class RowSwipeState(private val scope: CoroutineScope, val m: RowSwipe.Metrics, private val reduced: Boolean, val look: RowSwipe.Look = RowSwipe.Look.Queue) {
    /** The numbers of the swipe under way: [m], or leaning toward the pages when it landed near the row's edge with a page that way. */
    var g: RowSwipe.Metrics = m
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    /** The finger's travel in the row's terms (what resist turns into [offset]). */
    private var raw = 0f
    private var startX = 0f
    private var base = 0f
    private var armed = 0
    /** 0 at rest, 1 armed: how far the fill has grown out of the glyph (and the deeper tint under it). */
    val arm = Animatable(0f)
    /** The fill's circle while it grows or shrinks, made once and reset per frame (the glyph is clipped to it). */
    internal val fillPath = Path()
    /** The pop's extra scale. */
    val pop = Animatable(0f)
    /** The nod after the action runs, 0 to 1 (1 = still). */
    val nod = Animatable(1f)
    private var home: Job? = null
    private var popJob: Job? = null
    /** The tick, set by the row (it needs the view). */
    var onArm: (Boolean) -> Unit = {}
    /** The finger's way since it landed. */
    internal val trail = RowSwipe.Trail()

    /** Past the trigger and not armed yet: waiting for the finger to slow down (the gesture looks again without new moves). */
    val waiting: Boolean get() = armed == 0 && abs(offset) >= g.trigger
    /** Armed, or the gap has reached the trigger: the swipe is the row's for good (no longer on trial). */
    val reached: Boolean get() = armed != 0 || abs(offset) >= g.trigger

    /** The finger takes the row (also one still springing home), at sideways position [fingerX], with [metrics] for this swipe. */
    fun take(fingerX: Float, now: Long, metrics: RowSwipe.Metrics = m) {
        home?.cancel(); home = null
        g = metrics
        base = RowSwipe.unresist(offset, g)
        startX = fingerX
        raw = sided(base)
        update(now)
    }

    /** The finger is at [fingerX] at [now] (uptime ms). */
    fun follow(fingerX: Float, now: Long) {
        raw = sided(base + (fingerX - startX))
        update(now)
    }

    /** A row with one side stops at rest when the finger goes back past where it started. */
    private fun sided(x: Float): Float = when {
        x > 0f && look.right == null -> 0f
        x < 0f && look.left == null -> 0f
        else -> x
    }

    /** No new move, but time went by: a finger held still past the trigger arms. */
    fun idle(now: Long) { if (waiting) update(now) }

    private fun update(now: Long) {
        offset = RowSwipe.resist(raw, g)
        val settled = trail.movedX(now, RowSwipe.SETTLE_MS) < g.settle
        val now2 = RowSwipe.armedAfter(armed, offset, g.trigger, g.hysteresis, settled)
        if (now2 == armed) return
        val was = armed
        armed = now2
        if (now2 != 0) {
            onArm(true)
            fill(1f)
            if (!reduced) {
                popJob?.cancel()
                popJob = scope.launch {
                    pop.animateTo(RowSwipe.POP, tween(85, easing = FastOutSlowInEasing))
                    pop.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 520f))
                }
            }
        } else {
            if (was != 0) onArm(false)
            fill(0f)
            popJob?.cancel()
            popJob = scope.launch { pop.animateTo(0f, spring(dampingRatio = 1f, stiffness = 600f)) }
        }
    }

    /**
     * The fill grows out of the glyph (or back into it) on Still's room spring
     * (critically damped, about 180 ms), carrying its speed when it turns round
     * mid way; less motion swaps it at once.
     */
    private fun fill(to: Float) {
        scope.launch { if (reduced) arm.snapTo(to) else arm.animateTo(to, StillTokens.roomSpring.spec()) }
    }

    /**
     * The swipe went to the pages: the row lets go of it at once, in the same frame as the page takes its offset
     * over, so the row stays under the finger and only the rest of the page catches up. Never armed here.
     */
    fun handOff() {
        home?.cancel(); home = null
        armed = 0; raw = 0f; base = 0f
        offset = 0f
        popJob?.cancel()
        scope.launch { arm.snapTo(0f); pop.snapTo(0f) }
    }

    /** The finger lets go moving at [fingerVelocity] px/s; returns the action to run (see RowSwipe.onRelease). Cancelled: nothing runs. */
    fun release(fingerVelocity: Float, cancelled: Boolean = false, contested: Boolean = true): Int {
        val v = (fingerVelocity * RowSwipe.give(raw, g)).coerceIn(-6000f, 6000f)
        val dir = if (cancelled) 0 else RowSwipe.onRelease(offset, v, armed, g, fingerVelocity, contested)
        if (dir != 0 && armed == 0) onArm(true)
        armed = 0; raw = 0f; base = 0f
        if (dir != 0 && !reduced) scope.launch { nod.snapTo(0f); nod.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
        // Running: the gap stays filled while it closes. Called off: the fill goes back into the glyph.
        if (dir == 0) fill(0f) else scope.launch { arm.snapTo(1f) }
        val side = sign(offset)
        home = scope.launch {
            // Velocity aware and critically damped: a flick carries a little further, then it settles without a stop.
            animate(offset, 0f, v, spring(dampingRatio = 1f, stiffness = RowSwipe.HOME_STIFFNESS)) { x, _ -> offset = if (x * side < 0f) 0f else x }
            offset = 0f
            arm.snapTo(0f); pop.snapTo(0f)
        }
        return dir
    }
}

private fun bump(t: Float): Float = if (t <= 0f || t >= 1f) 0f else sin(PI.toFloat() * t)

/**
 * The revealed area under a swiped row: a quiet tint and one glyph, drawn
 * straight to the canvas (no paths made per frame). Armed, the gap turns
 * over: [text] fills it, growing as a circle out of the glyph, and the glyph
 * takes [canvas], the row's own colour. While the circle is smaller than the
 * gap the glyph is drawn twice, clipped inside and outside it, so the part
 * under the fill is always the canvas colour and the rest the plain one.
 */
/** Add to queue's fill: the muted grey, leaning this far further toward the row's own colour, so it reads well apart from play next's. */
private const val QUEUE_FILL_DEEP = 0.2f

fun DrawScope.drawRowSwipe(s: RowSwipeState, m: RowSwipe.Metrics, text: Color, muted: Color, canvas: Color) {
    val off = s.offset
    if (off == 0f) return
    val gap = abs(off)
    val right = off > 0f
    val side = (if (right) s.look.right else s.look.left) ?: return
    val w = size.width
    val h = size.height
    val arm = s.arm.value.coerceIn(0f, 1f)
    val left = if (right) 0f else w - gap
    val tint = text.copy(alpha = RowSwipe.TINT_REST + (RowSwipe.TINT_ARMED - RowSwipe.TINT_REST) * arm)
    drawRect(tint, topLeft = Offset(left, 0f), size = Size(gap, h))

    val c = RowSwipe.iconCenter(gap, m.pin)
    val cx = if (right) c else w - c
    val cy = h / 2f
    // The fill fades with the glyph as a run swipe closes, so no bright sliver lingers at the edge on the spring's tail.
    val alpha = RowSwipe.iconAlpha(gap, m)
    // The side's own fill: play next the text colour, add to queue a deeper grey, delete Still's red.
    val fillBase = side.fill(text, muted, canvas)
    val fill = fillBase.copy(alpha = fillBase.alpha * alpha)
    val full = arm >= 0.999f
    val radius = if (full) 0f else RowSwipe.fillRadius(arm, gap, c, h)
    if (alpha > 0f) {
        if (full) drawRect(fill, topLeft = Offset(left, 0f), size = Size(gap, h))
        else if (radius > 0f) clipRect(left, 0f, left + gap, h) { drawCircle(fill, radius, Offset(cx, cy)) }
    }

    // Grows to full size at this swipe's own trigger (further out for one that landed near the row's edge).
    val scale = RowSwipe.iconScale(gap, s.g) * (1f + s.pop.value)
    if (alpha <= 0f || scale <= 0f) return
    val plain = lerp(muted, text, arm).copy(alpha = alpha)
    val turned = side.onFill(canvas).copy(alpha = alpha)
    when {
        full -> drawRowGlyph(s, m, side, cx, cy, scale, turned)
        radius <= 0f -> drawRowGlyph(s, m, side, cx, cy, scale, plain)
        else -> {
            val path = s.fillPath
            path.rewind()
            path.addOval(Rect(Offset(cx, cy), radius))
            clipPath(path, ClipOp.Difference) { drawRowGlyph(s, m, side, cx, cy, scale, plain) }
            clipPath(path) { drawRowGlyph(s, m, side, cx, cy, scale, turned) }
        }
    }
}

/** The side's glyph centred at ([cx], [cy]). */
private fun DrawScope.drawRowGlyph(s: RowSwipeState, m: RowSwipe.Metrics, side: RowSwipe.Side, cx: Float, cy: Float, scale: Float, color: Color) {
    val u = m.icon / 24f
    withTransform({
        translate(cx - m.icon / 2f, cy - m.icon / 2f)
        scale(scale, scale, Offset(m.icon / 2f, m.icon / 2f))
    }) { with(side.glyph) { draw(color, u, 1.9f * u, s.nod.value) } }
}

private fun DrawScope.glyphLine(color: Color, u: Float, stroke: Float, x1: Float, y1: Float, x2: Float, y2: Float, dy: Float = 0f) =
    drawLine(color, Offset(x1 * u, (y1 + dy) * u), Offset(x2 * u, (y2 + dy) * u), stroke, StrokeCap.Round)

/** One of Still's glyphs as a side's glyph, pressing in a little once after its action ran. */
private fun pathGlyph(path: String): RowSwipe.Glyph {
    val outline = androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toPath()
    return RowSwipe.Glyph { color, u, stroke, nod ->
        val k = 1f - 0.12f * bump(nod)
        withTransform({ scale(k, k, Offset(12f * u, 12f * u)); scale(u, u, Offset.Zero) }) {
            drawPath(outline, color, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke / u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

/** Play next (Kit.kt StillGlyph.PlayNext): three lines and an arrow up that nods upwards once. */
private val PlayNextGlyph = RowSwipe.Glyph { color, u, stroke, nod ->
    val up = -3.2f * bump(nod)
    glyphLine(color, u, stroke, 4f, 6.5f, 13f, 6.5f); glyphLine(color, u, stroke, 4f, 11.5f, 10f, 11.5f); glyphLine(color, u, stroke, 4f, 16.5f, 10f, 16.5f)
    glyphLine(color, u, stroke, 17f, 19.5f, 17f, 10f, up); glyphLine(color, u, stroke, 13.6f, 13.4f, 17f, 10f, up); glyphLine(color, u, stroke, 17f, 10f, 20.4f, 13.4f, up)
}

/** Add to queue (Kit.kt StillGlyph.AddToQueue): the lines settle one on another, bottom first, and the plus turns. */
private val AddQueueGlyph = RowSwipe.Glyph { color, u, stroke, nod ->
    glyphLine(color, u, stroke, 4f, 6.5f, 20f, 6.5f, 2f * bump((nod - 0.30f) / 0.55f))
    glyphLine(color, u, stroke, 4f, 11.5f, 13f, 11.5f, 2f * bump((nod - 0.15f) / 0.55f))
    glyphLine(color, u, stroke, 4f, 16.5f, 13f, 16.5f, 2f * bump(nod / 0.55f))
    rotate(90f * if (nod >= 1f) 0f else FastOutSlowInEasing.transform(nod), Offset(17f * u, 16.5f * u)) {
        glyphLine(color, u, stroke, 17f, 13f, 17f, 20f); glyphLine(color, u, stroke, 13.5f, 16.5f, 20.5f, 16.5f)
    }
}

/** Delete (Controls.kt StillGlyph.Trash): a bin whose lid tips open once, hinged at its left end. */
private val TrashGlyph = RowSwipe.Glyph { color, u, stroke, nod ->
    rotate(-24f * bump(nod), Offset(4.5f * u, 6.75f * u)) {
        glyphLine(color, u, stroke, 4.5f, 6.75f, 19.5f, 6.75f)
        glyphLine(color, u, stroke, 9.25f, 6.75f, 9.25f, 4.5f); glyphLine(color, u, stroke, 9.25f, 4.5f, 14.75f, 4.5f); glyphLine(color, u, stroke, 14.75f, 4.5f, 14.75f, 6.75f)
    }
    glyphLine(color, u, stroke, 6.5f, 6.75f, 7.6f, 19.5f); glyphLine(color, u, stroke, 7.6f, 19.5f, 16.4f, 19.5f); glyphLine(color, u, stroke, 16.4f, 19.5f, 17.5f, 6.75f)
    glyphLine(color, u, stroke, 10.25f, 10.5f, 10.25f, 15.75f)
    glyphLine(color, u, stroke, 13.75f, 10.5f, 13.75f, 15.75f)
}

/**
 * The row's gesture. Until the touch slop it only watches (nothing consumed),
 * so the list and the pages see every move as if the row were not there. At
 * the slop it decides (RowSwipe.claim): a clearly sideways start is the row's
 * where no page lies that way ([pages] cannot go there), and where one does
 * only if it is not quick; from then on the row consumes it (the list and the
 * pages let it be). A contested swipe stays on trial until its gap reaches the
 * trigger: a finger that turns out to be flicking (RowSwipe.toPages) is handed
 * to the pages, which carry on from where the row was. Anything else is left
 * to the list and the pages; one of them that took the gesture first (still
 * moving from a fling) keeps it. Holding still past the trigger arms too: the
 * gesture looks again every frame while it waits. Without [pages] (no pager
 * around) every way is taken as contested and nothing is handed on. A contested
 * swipe that lands near the row's top or bottom edge leans toward the pages
 * (RowSwipe.lean): a slower finger already counts as a flick there, and the
 * trigger sits a little further out.
 */
fun Modifier.rowSwipe(s: RowSwipeState, pages: RowSwipe.Pages? = null, onAction: (Int) -> Unit): Modifier =
    pointerInput(s, pages) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Landed near the row's top or bottom edge (between two rows): where a page lies that way, it leans to the pages.
            val leaned = s.m.leaning(RowSwipe.lean(down.position.y, size.height.toFloat()))
            // The finger's way from where it landed, summed from each move: the row moves under the
            // finger (and may still be springing home), so its own positions are no measure.
            var fx = 0f
            var fy = 0f
            s.trail.reset(down.uptimeMillis, 0f, 0f)
            // Whose is it? Watched, never consumed, until it has gone the slop.
            var c: PointerInputChange
            var contested: Boolean
            while (true) {
                val e = awaitPointerEvent()
                c = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!c.pressed || c.isConsumed) return@awaitEachGesture
                fx += c.position.x - c.previousPosition.x
                fy += c.position.y - c.previousPosition.y
                s.trail.add(c.uptimeMillis, fx, fy)
                contested = pages?.canGo(fx) ?: true
                when (RowSwipe.claim(fx, fy, s.trail.speed(c.uptimeMillis, RowSwipe.START_MS), slop, if (contested) leaned else s.m, s.look, contested)) {
                    RowSwipe.Claim.Pass -> return@awaitEachGesture
                    RowSwipe.Claim.Take -> break
                    RowSwipe.Claim.Wait -> {
                        // Someone further out took it already (a list or the pages caught mid fling): theirs.
                        val f = awaitPointerEvent(PointerEventPass.Final)
                        if (f.changes.any { it.id == down.id && it.isConsumed }) return@awaitEachGesture
                    }
                }
            }
            // The row's: consumed from here on, so nobody else starts with it.
            c.consume()
            val velocity = VelocityTracker()
            velocity.addPosition(c.uptimeMillis, Offset(fx, fy))
            s.take(fx, c.uptimeMillis, if (contested) leaned else s.m)
            val slopAt = c.uptimeMillis
            val start = s.trail.speedX(slopAt, RowSwipe.START_MS)
            // On trial while the pages could still want it: until the gap reaches the trigger.
            var trial = contested && pages != null
            var handed: RowSwipe.Swipe? = null
            var last = c.uptimeMillis
            var done = false
            try {
                while (true) {
                    val e = if (s.waiting) withTimeoutOrNull(IDLE_MS) { awaitPointerEvent() } else awaitPointerEvent()
                    if (e == null) { last += IDLE_MS; s.idle(last); continue }
                    val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                    last = ch.uptimeMillis
                    val dx = ch.position.x - ch.previousPosition.x
                    fx += dx
                    fy += ch.position.y - ch.previousPosition.y
                    s.trail.add(last, fx, fy)
                    velocity.addPosition(last, Offset(fx, fy))
                    ch.consume()
                    if (handed == null && trial) {
                        if (s.reached) trial = false
                        else if (RowSwipe.toPages(s.trail.speedX(last, RowSwipe.TREND_MS), start, last - slopAt, s.g)) {
                            // A flick after all: the pages take it from where the row was.
                            handed = pages!!.takeOver(s.offset + dx)
                            s.handOff()
                            if (!ch.pressed) { done = true; handed.end(velocity.calculateVelocity().x); break }
                            continue
                        }
                    }
                    if (handed != null) {
                        if (ch.pressed) { handed.move(dx); continue }
                        done = true
                        handed.end(velocity.calculateVelocity().x)
                        break
                    }
                    if (!ch.pressed) {
                        // The lift counts too: a finger that stopped just before it arms now.
                        s.follow(fx, last)
                        done = true
                        val dir = s.release(velocity.calculateVelocity().x, contested = contested)
                        if (dir != 0) onAction(dir)
                        break
                    }
                    s.follow(fx, last)
                }
            } finally {
                // Lost the finger (cancelled, or the pointer went away): springs home, nothing runs; a page swipe settles.
                if (!done) { if (handed != null) handed.cancel() else s.release(0f, cancelled = true) }
            }
        }
    }

/** How often a finger held still past the trigger is looked at again. */
private const val IDLE_MS = 16L
