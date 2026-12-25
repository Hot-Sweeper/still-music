package app.still.music.ui

import app.still.kit.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import app.still.music.Deck
import app.still.music.QueueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/*
 * Now Playing's own gestures: the scrubber's tall touch band, the queue that
 * rises out of the big view (the cover's slide to skip is CoverDeck.kt)
 * under the finger, and the queue's rows lifted and moved by hand. The numbers
 * and the pure rules live in NowMath so tests can hold them; everything that
 * moves per frame is read in layout or drawing only.
 */

/** Haptics from Android's own constants, newest first, a plain tick on older phones. Feel your swipes off: none. */
internal object NowHaptics {
    /** A threshold crossed: let go now and it happens. */
    fun arm(v: View) = Tactile.play(v, Tap.Arm)
    /** Back under the threshold. */
    fun disarm(v: View) = Tactile.play(v, Tap.Disarm)
    /** One place passed in a list being reordered. */
    fun step(v: View) = Tactile.play(v, Tap.Segment)
    /** A seek mark (every 10 s), or the start or the end. */
    fun tick(v: View) = Tactile.play(v, Tap.Tick)
    /** Something settled or happened. */
    fun confirm(v: View) = Tactile.play(v, Tap.Confirm)
    /** A row lifted off the list. */
    fun lift(v: View) = Tactile.play(v, Tap.Long)
}

/** The numbers and the pure rules, in one place. Distances in dp unless named px. */
internal object NowMath {
    const val SEEK_MARK_MS = 10_000L

    /** Whether the seek bar moving from [from] to [to] (0..1 of [durationMs]) passed a 10 s mark, or reached the start or the end. */
    fun seekMarkCrossed(from: Float, to: Float, durationMs: Long): Boolean {
        if (from == to) return false
        if (to == 0f || to == 1f) return true
        if (durationMs <= 0L) return false
        return (from * durationMs / SEEK_MARK_MS).toLong().let { a -> (to * durationMs / SEEK_MARK_MS).toLong() != a }
    }

    /** The scrubber's touch band: this tall, centred on the 4 dp line. */
    const val SCRUB_BAND_DP = 56f
    /** ...and this much wider than the line on each side, so the very start and end are easy to take. */
    const val SCRUB_SIDE_DP = 12f
    const val SCRUB_LINE_DP = 4f
    const val SCRUB_LINE_HELD_DP = 8f
    const val SCRUB_THUMB_HELD_DP = 16f

    /** The queue's rise: finger travel for the whole way (1:1 with the list), and the speed that decides on its own (progress per second). */
    const val PANEL_TRAVEL_DP = 340f
    const val PANEL_FLICK = 1.6f

    /** A lifted row: Still's lift scale (1.035); it lights up (RowLift), no shadow. */
    val LIFT_SCALE = StillTokens.liftScale - 1f
    /** Auto scroll while a row is held near an edge of the queue: the zone and the fastest speed (dp/s). */
    const val EDGE_ZONE_DP = 72f
    const val EDGE_SPEED_DP = 1400f

    /** Every release hands the finger's speed to Still's critically damped drop spring (ω24), as the player's own open and close do. */
    val SETTLE = StillTokens.dropSpring

    /** Where the queue goes when let go at `progress` (0 big view, 1 queue) moving at `velocity` progress per second. */
    fun panelOpens(progress: Float, velocity: Float): Boolean = when {
        velocity >= PANEL_FLICK -> true
        velocity <= -PANEL_FLICK -> false
        else -> progress >= 0.5f
    }

    /** One row of the queue as the list knows it: its key, where it starts and how tall it is (px). */
    data class Slot(val key: Any, val offset: Int, val size: Int)

    /** The row the lifted one should trade places with: the one under the lifted row's middle, if any. */
    fun swapTarget(middle: Float, slots: List<Slot>, lifted: Any): Any? =
        slots.firstOrNull { it.key != lifted && middle >= it.offset && middle < it.offset + it.size }?.key

    /** Auto scroll speed for a row `depth` (0 at the zone's start, 1 at the edge or past it) into an edge zone: eases in, never jumps. */
    fun edgeSpeed(depth: Float, max: Float): Float {
        val t = depth.coerceIn(0f, 1f)
        return max * t * t * (3f - 2f * t)
    }

    /** Where on the song a finger at `x` points, along a line from `start` that is `width` long. */
    fun scrubAt(x: Float, start: Float, width: Float): Float = if (width <= 0f) 0f else ((x - start) / width).coerceIn(0f, 1f)

    /**
     * The scrub under the finger: where the song was when the finger took it ([from], 0..1),
     * moved by how far the finger is now from where it took it ([dx] px) along a line [width] px
     * long, one to one. Worked out from the grab every time, never added up step by step, so a
     * long drag back and forth never drifts, and a finger run past an end and back meets the
     * song exactly where it left it. Never a jump to the finger.
     */
    fun scrubFrom(from: Float, dx: Float, width: Float): Float = if (width <= 0f) from else (from + dx / width).coerceIn(0f, 1f)

    /** Let go, the scrubber waits this long at most for the player to say it is there (ms), then follows it whatever it says. */
    const val SEEK_HOLD_MS = 1200L
    /** A place reported this near the one let go at (ms) is the player being there. */
    const val SEEK_NEAR_MS = 250L
    /** How long the scrubber takes to meet the player once it is there (it played on meanwhile), ms. */
    const val SEEK_MEET_MS = 160

    /**
     * Whether the player, reporting [pos] [heldMs] after a scrub let go at [target] (it was at
     * [old] before), is there: near the place, or a little past it as far as it can have played
     * since, and nearer to it than it was before (a place reported from before the seek is not it,
     * even when the seek was a short one).
     */
    fun seekArrived(pos: Long, target: Long, old: Long, heldMs: Long): Boolean {
        val d = pos - target
        if (d < -SEEK_NEAR_MS || d > 2 * heldMs + SEEK_NEAR_MS) return false
        val was = abs(old - target)
        return was <= SEEK_NEAR_MS || abs(d) < was
    }
}

/* ------------------------------------------------------------------ layout */

/**
 * Now Playing's vertical rhythm, in dp. One stack on an 8 dp grid: the cover,
 * 20 to the title block (60), 16 to the scrubber (48: the line 12 down, then
 * both times), the controls (96), then the bottom row (64) above the gesture
 * bar. The cover takes the width less 24 each side unless the screen is short;
 * what is left over goes 40 % above the cover and 60 % between the controls
 * and the bottom row, so nothing leaves a dead gap between the title and the
 * line, and the controls sit where the thumb is.
 */
internal data class NowLayout(val cover: Float, val coverX: Float, val coverTop: Float, val gapBelow: Float, val titleRow: Float) {
    companion object {
        const val BAR = 56f
        const val COVER_TITLE = 20f
        const val TITLE = 60f
        const val TITLE_SCRUB = 16f
        const val SCRUB = 48f
        const val CONTROLS = 96f
        const val BOTTOM = 64f
        const val SIDE = 24f
        const val MIN_GAPS = 24f
        const val ABOVE_SHARE = 0.4f

        /** Everything in px; `top` is the status bar's height, `bottom` the gesture bar's. Cover top is from the screen's top. */
        /** `extra`: a row under the controls (Speed and reverb in the player), in dp. */
        fun of(width: Float, height: Float, top: Float, bottom: Float, dp: Float, extra: Float = 0f): NowLayout {
            val avail = height - top - bottom - (BAR + BOTTOM + extra) * dp
            val rest = (COVER_TITLE + TITLE + TITLE_SCRUB + SCRUB + CONTROLS) * dp
            val cover = minOf(width - 2 * SIDE * dp, avail - rest - MIN_GAPS * dp).coerceAtLeast(120f * dp)
            val left = (avail - rest - cover).coerceAtLeast(0f)
            val above = left * ABOVE_SHARE
            return NowLayout(cover, (width - cover) / 2f, top + BAR * dp + above, left - above, TITLE * dp)
        }
    }
}

/**
 * Now Playing on a wide window (a phone on its side, a tablet; [Frame.wide]): two columns, one block centred
 * in the window. The cover on the left, as large as the height allows (never so large the column gets narrow),
 * centred top to bottom; on the right the column, as tall as the window less its bars: the bar at its top, the
 * bottom row at its foot, and between them the title, the scrubber and the controls, one group in the middle of
 * the room left. On a phone on its side that room is short: the controls give up to a quarter of their height
 * before anything leaves the screen. Everything in px; [side] the room the window's sides need (cutout, bars).
 */
internal data class NowWide(
    val cover: Float, val coverX: Float, val coverTop: Float,
    /** The column: where it starts, how wide it is. */
    val colX: Float, val colW: Float,
    /** Above and below the middle group, and the controls' row (96 dp, less when the window is short). */
    val gapAbove: Float, val gapBelow: Float, val controls: Float,
    /** Speed and reverb one under the other ([SPEED_ROW]); false: side by side ([SPEED_PAIR]), the column too short for both lines. */
    val stacked: Boolean = true,
) {
    /** The cover's own place (its touch) reaches this far right: halfway into the gap. */
    val coverZone: Float get() = (colX + coverX + cover) / 2f

    companion object {
        const val EDGE = 24f
        /** Between the cover and the column; the column's words keep their own 24 dp inside it. */
        const val GAP = 16f
        const val COL_MIN = 300f
        const val COL_MAX = 440f
        const val CONTROLS_MIN = 72f
        /** A tablet's cover at most: beyond it the cover only crowds the column, never shows more. */
        const val COVER_MAX = 520f

        /**
         * With speed and reverb shown ([speed]): one under the other as upright when the column has room for them with
         * the controls whole; else side by side, so a phone on its side keeps every row on the screen.
         */
        fun of(width: Float, height: Float, top: Float, bottom: Float, side: Float, dp: Float, speed: Boolean): NowWide =
            ofSpeed(width, height, top, bottom, side, dp, if (speed) 1f else 0f)

        /** [speed]: how far the row is in (0..1) while it folds away or comes back; its place gives way with it. */
        fun ofSpeed(width: Float, height: Float, top: Float, bottom: Float, side: Float, dp: Float, speed: Float): NowWide {
            if (speed <= 0f) return of(width, height, top, bottom, side, dp, 0f)
            val rows = (NowLayout.BAR + NowLayout.TITLE + NowLayout.TITLE_SCRUB + NowLayout.SCRUB + NowLayout.BOTTOM + NowLayout.CONTROLS + SPEED_ROW) * dp
            return if (height - top - bottom >= rows) of(width, height, top, bottom, side, dp, SPEED_ROW * speed)
            else of(width, height, top, bottom, side, dp, SPEED_PAIR * speed).copy(stacked = false)
        }

        fun of(width: Float, height: Float, top: Float, bottom: Float, side: Float, dp: Float, extra: Float = 0f): NowWide {
            val avail = height - top - bottom
            val rows = (NowLayout.BAR + NowLayout.TITLE + NowLayout.TITLE_SCRUB + NowLayout.SCRUB + NowLayout.BOTTOM + extra) * dp
            val controls = (avail - rows).coerceIn(CONTROLS_MIN * dp, NowLayout.CONTROLS * dp)
            val inner = width - 2 * (side + EDGE * dp)
            val cover = minOf(avail - 2 * EDGE * dp, inner - GAP * dp - COL_MIN * dp, COVER_MAX * dp).coerceAtLeast(120f * dp)
            val colW = (inner - GAP * dp - cover).coerceAtMost(COL_MAX * dp)
            val coverX = (width - (cover + GAP * dp + colW)) / 2f
            val middle = (NowLayout.TITLE + NowLayout.TITLE_SCRUB + NowLayout.SCRUB + extra) * dp + controls
            val room = (avail - (NowLayout.BAR + NowLayout.BOTTOM) * dp - middle).coerceAtLeast(0f)
            return NowWide(cover, coverX, top + (avail - cover) / 2f, coverX + cover + GAP * dp, colW, room / 2f, room / 2f, controls)
        }
    }
}

/* ------------------------------------------------------------------ scrubber */

/** The scrubber held under the finger: where (0..1) and how far it has grown (0..1). */
@Stable
internal class Scrub {
    /** Under the finger: the place it shows (0..1). */
    var at by mutableStateOf<Float?>(null)
    /** Let go there (0..1), on the song [heldFor]: shown there until the player reports it is (Scrubber in Player.kt). */
    var held by mutableStateOf<Float?>(null)
    var heldFor: String? = null
    /** Where the player said it was as the finger let go (ms). */
    var heldFrom = 0L
    /** Once the player is there: the little way still between the knob and its place, eased away (0..1 of the song). */
    val meet = Animatable(0f)
    val hold = Animatable(0f)
}

/**
 * The scrubber's touch band, as on Apple Music: wherever the finger lands in
 * the band, the song's place does not jump to it. The line thickens at once;
 * once the finger moves, the place moves with it, exactly one to one along the
 * line's width from where it was, however far the finger drifts up or down
 * (only its sideways travel counts). The song moves there once, when it lifts.
 * A tap that does not move does nothing.
 */
internal fun Modifier.scrubBand(scrub: Scrub, scope: CoroutineScope, view: View, sidePx: Float, current: () -> Float, durationMs: () -> Long = { 0L }, onSeek: (Float) -> Unit): Modifier = pointerInput(scrub) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        val width = size.width - 2 * sidePx
        val slop = viewConfiguration.touchSlop
        val from = current().coerceIn(0f, 1f)
        var at = from
        var moved = false
        // Where the finger took it: the place is worked out from here (drift-free).
        var x0 = down.position.x
        scrub.at = at
        scope.launch { scrub.hold.animateTo(1f, tween(StillTokens.pressInMs, easing = StillTokens.easeOutStrong)) }
        var lifted = false
        try {
            while (true) {
                val e = awaitPointerEvent()
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) { lifted = !c.isConsumed; c.consume(); break }
                // Past the slop it starts from the slop's edge, so it moves on smoothly from there, never a jump.
                if (!moved && abs(c.position.x - down.position.x) > slop) { moved = true; x0 = down.position.x + sign(c.position.x - down.position.x) * slop }
                if (moved) {
                    val next = NowMath.scrubFrom(from, c.position.x - x0, width)
                    // Ticks only on the marks: every 10 s passed, the very start and the very end. Never a buzz between.
                    if (NowMath.seekMarkCrossed(at, next, durationMs())) NowHaptics.tick(view)
                    at = next
                    scrub.at = next
                }
                c.consume()
            }
        } finally {
            if (lifted && moved) onSeek(at)
            scrub.at = null
            scope.launch { scrub.hold.animateTo(0f, tween(StillTokens.pressOutMs, easing = StillTokens.easeOutStrong)) }
        }
    }
}

/* ------------------------------------------------------------- queue rising */

/**
 * Big view to queue and back, one progress value `k` (0 big, 1 queue) that
 * the finger drives one to one; let go, it finishes on a critically damped
 * spring with the finger's speed. Buttons and back glide on the same spring.
 */
@Stable
internal class PanelMotion(val k: Animatable<Float, AnimationVector1D>, private val scope: CoroutineScope, private val view: View) {
    /** Finger travel for the whole way (px). */
    var distance = 1f
    /** The panel to show: true the queue, false the big view (Player.kt sets its Panel). */
    var onOpen: (Boolean) -> Unit = {}
    var dragging = false
        private set
    private var target: Float? = null
    private var p = 0f
    private var fromOpen = false
    private var armed = false

    /** Buttons and back: glide there, unless the finger has it or it is already on its way. */
    suspend fun glideTo(to: Float) {
        if (dragging || target == to) return
        target = to
        k.animateTo(to, spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, 0.001f))
    }

    fun begin() {
        dragging = true
        target = null
        p = k.value
        fromOpen = p >= 0.5f
        armed = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) { k.stop() }
        if (!fromOpen) onOpen(true)
    }

    /** Moves by a finger travel (px, down positive); returns the part it used. */
    fun dragBy(dy: Float): Float {
        val before = p
        p = (p - dy / distance).coerceIn(0f, 1f)
        // A tick at the midpoint, the other kind going back under it.
        val past = if (fromOpen) p < 0.5f else p >= 0.5f
        if (past != armed) { armed = past; if (past) NowHaptics.arm(view) else NowHaptics.disarm(view) }
        val now = p
        scope.launch(start = CoroutineStart.UNDISPATCHED) { k.snapTo(now) }
        return (before - p) * distance
    }

    /** Let go with the finger's speed (px/s, down positive). */
    fun release(vy: Float) {
        if (!dragging) return
        dragging = false
        val v = -vy / distance
        val open = NowMath.panelOpens(p, v)
        val to = if (open) 1f else 0f
        target = to
        onOpen(open)
        scope.launch {
            var settled = false
            k.animateTo(to, spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, 0.001f), initialVelocity = v) {
                if (!settled && abs(value - to) < 0.02f) { settled = true; NowHaptics.confirm(view) }
            }
        }
    }

    /**
     * Up and down on Now Playing outside lists: up from the big view raises
     * the queue, down from the queue lowers it. Anything else is left alone,
     * so a down drag in the big view still closes the player.
     */
    fun modifier(canOpen: () -> Boolean, canClose: () -> Boolean): Modifier = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val slop = viewConfiguration.touchSlop
            // The axis by the same rule and distance as the cover's deck and the player's own drags: one owner per gesture.
            var over: Offset? = null
            while (over == null) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!c.pressed || c.isConsumed) return@awaitEachGesture
                tracker.addPosition(c.uptimeMillis, c.position)
                val d = c.position - down.position
                val a = decideAxis(d.x, d.y, slop) ?: continue
                if (a != Axis.Upright || !((d.y < 0f && canOpen()) || (d.y > 0f && canClose()))) return@awaitEachGesture
                over = d * (1f - slop / d.getDistance())
                c.consume()
            }
            begin()
            var vy = 0f
            try {
                dragBy(over.y)
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) { if (!c.isConsumed) vy = tracker.calculateVelocity().y; c.consume(); break }
                    tracker.addPosition(c.uptimeMillis, c.position)
                    dragBy(c.positionChange().y)
                    c.consume()
                }
            } finally { release(vy) }
        }
    }

    /** The list's own drag ended without a fling (or was taken away): the queue still settles, never left half-way. */
    fun listLifted() {
        if (!dragging) return
        scope.launch {
            // A fling arriving now (it follows the lift at once) settles it with its speed instead.
            kotlinx.coroutines.delay(80)
            if (dragging) release(0f)
        }
    }

    /**
     * The queue's list: a down drag scrolls it first; at its top the rest of
     * the drag lowers the queue toward the big view, and back up raises it
     * again before the list scrolls.
     */
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!dragging || source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
            return Offset(0f, dragBy(available.y))
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (!dragging) {
                if (available.y <= 0f || k.value < 1f) return Offset.Zero
                begin()
            }
            return Offset(0f, dragBy(available.y))
        }
        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!dragging) return Velocity.Zero
            release(available.y)
            return available
        }
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (dragging) release(available.y)
            return Velocity.Zero
        }
    }
}

/* ------------------------------------------------------------ rows moved by hand */

/** One row of the queue, with a key that stays the same when the row moves. */
internal data class QRow(val key: String, val entry: QueueEntry, val track: app.still.music.Track? = null)

/** The player names each copy. Fall back to occurrence numbers only for older players. */
internal fun queueRows(entries: List<QueueEntry>): List<QRow> {
    val seen = HashMap<String, Int>()
    return entries.map { e ->
        if (e.entryId != null) return@map QRow("entry:${e.entryId}", e)
        val n = seen.merge(e.id, 1, Int::plus)!!
        QRow("q:${e.id}#$n", e)
    }
}

/** The queue's rows, moved by hand. */
internal typealias QueueReorder = ListReorder<QRow>

/**
 * Rows lifted and moved by hand: queue entries, playlists and their songs. While
 * a row is held the list shows a local order (the rows it passes trade places
 * with it, gliding on their own item springs); the lifted row follows the
 * finger, read in its layer only. On drop the new place is told once
 * (`commit(row, places)`) and the row glides into its slot.
 */
@Stable
internal class ListReorder<R>(private val list: LazyListState, private val scope: CoroutineScope, private val view: View, private val keyOf: (R) -> String) {
    var lifted by mutableStateOf<String?>(null); private set
    var settling by mutableStateOf<String?>(null); private set
    /** The order shown while a row is held or just dropped; null: the source's. */
    var local by mutableStateOf<List<R>?>(null); private set
    val lift = Animatable(0f)
    private val drop = Animatable(0f)
    private var startOffset = 0f
    private var delta by mutableFloatStateOf(0f)
    private var section: Set<String> = emptySet()
    private var startIndex = 0
    private var committed = false
    private var fallback: Job? = null
    private var direction = 0f
    private var scroller: Job? = null
    var edgeZone = 1f
    var edgeSpeed = 1f
    /** What covers the list's own edges (px): a status bar over its top, the island and mini player over its foot. The held row stays clear of them and auto scroll starts where rows stop being seen. */
    var coverTop = 0f
    var coverBottom = 0f
    /** What the hand feels as a row lifts. */
    var liftTap = Tap.Long

    private fun top(li: androidx.compose.foundation.lazy.LazyListLayoutInfo) = li.viewportStartOffset + coverTop
    private fun bottom(li: androidx.compose.foundation.lazy.LazyListLayoutInfo) = li.viewportEndOffset - coverBottom

    /** Where the held row is drawn, in the list's viewport (px), kept inside what is seen of it. */
    private fun shownTop(size: Int): Float {
        val li = list.layoutInfo
        // Picking a partially clipped row must not snap it back inside the viewport.
        return (startOffset + delta).coerceIn(minOf(startOffset, top(li) - size * 0.3f),
            maxOf(startOffset, bottom(li) - size * 0.7f))
    }

    /** The row's offset from its slot, for its layer. */
    fun offsetOf(key: String): Float = when (key) {
        lifted -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.let { shownTop(it.size) - it.offset } ?: 0f
        settling -> drop.value
        else -> 0f
    }

    fun liftOf(key: String): Float = if (key == lifted || key == settling) lift.value else 0f

    /** The source's list changed: once it carries the dropped order, the local one goes. */
    fun sourceChanged() { if (committed && lifted == null) { local = null; committed = false } }

    private var rowsNow: List<R> = emptyList()
    private var sectionsNow: List<List<String>> = emptyList()

    /** What the list shows now: all its rows and, per section, the keys a row may move among. */
    fun shown(rows: List<R>, sections: List<List<String>>) { rowsNow = rows; sectionsNow = sections }

    /** Lifts the row; [scroll]: auto scroll near the edges from now on (else from [moving]). */
    fun pick(key: String, scroll: Boolean = true) {
        if (lifted != null) return
        val info = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val sectionKeys = sectionsNow.firstOrNull { key in it } ?: return
        settling = null
        fallback?.cancel()
        direction = 0f
        local = rowsNow
        section = sectionKeys.toSet()
        startIndex = sectionKeys.indexOf(key)
        startOffset = info.offset.toFloat()
        delta = 0f
        committed = false
        lifted = key
        Tactile.play(view, liftTap)
        scope.launch { drop.snapTo(0f); lift.animateTo(1f, tween(StillTokens.liftMs, easing = StillTokens.ease)) }
        scroller?.cancel()
        if (scroll) moving()
    }

    /** The held row is on its way: near an edge the list scrolls under it. */
    fun moving() {
        if (lifted == null || scroller?.isActive == true) return
        scroller = scope.launch { autoScroll() }
    }

    /** The finger moved `dy` px in the row's own (scaled) layer. */
    fun moveBy(dy: Float) {
        if (lifted == null) return
        if (dy != 0f) direction = dy
        delta += dy * (1f + NowMath.LIFT_SCALE * lift.value)
        swapIfPassed()
    }

    private var blocked: Any? = null

    private fun swapIfPassed() {
        val key = lifted ?: return
        val li = list.layoutInfo
        // One trade per layout: until the list has placed the rows anew, its old places would trade them straight back.
        if (li === blocked) return
        val items = li.visibleItemsInfo
        val me = items.firstOrNull { it.key == key } ?: return
        val middle = shownTop(me.size) + me.size / 2f
        val slots = items.filter { it.key in section }.map { NowMath.Slot(it.key, it.offset, it.size) }
        // A fast move may cross the whole first row and end over its heading in a single frame.
        // The first and last visible slots own the space beyond them, within this section only.
        val first = slots.firstOrNull() ?: return
        val last = slots.last()
        val at = middle.coerceIn(first.offset.toFloat(), (last.offset + last.size - 1).toFloat())
        val target = NowMath.swapTarget(at, slots, key) as? String ?: return
        val rows = local?.toMutableList() ?: return
        val from = rows.indexOfFirst { keyOf(it) == key }
        val to = rows.indexOfFirst { keyOf(it) == target }
        if (from < 0 || to < 0) return
        rows.add(to, rows.removeAt(from))
        // Keep the list where it is by place, not by the moved row's key.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        local = rows
        blocked = li
        repeat(abs(to - from)) { NowHaptics.step(view) }
    }

    private suspend fun autoScroll() {
        var last = withFrameNanos { it }
        while (lifted != null) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            val li = list.layoutInfo
            val me = li.visibleItemsInfo.firstOrNull { it.key == lifted } ?: continue
            val top = shownTop(me.size)
            val bottom = top + me.size
            val end = bottom(li)
            val start = top(li)
            val speed = when {
                direction > 0 && delta > 0 && bottom > end - edgeZone -> NowMath.edgeSpeed((bottom - (end - edgeZone)) / edgeZone, edgeSpeed)
                direction < 0 && delta < 0 && top < start + edgeZone -> -NowMath.edgeSpeed(((start + edgeZone) - top) / edgeZone, edgeSpeed)
                else -> 0f
            }
            if (speed != 0f && list.dispatchRawDelta(speed * dt) != 0f) swapIfPassed()
        }
    }

    /** Let go: commit the new place once (`commit(row, places)`), glide into the slot. [quiet]: no word to the hand (the row only goes back). */
    fun dropIt(quiet: Boolean = false, cancelled: Boolean = false, immediate: Boolean = false, commit: (R, Int) -> Unit) {
        val key = lifted ?: return
        val off = offsetOf(key)
        val rows = local.orEmpty()
        val sectionNow = rows.filter { keyOf(it) in section }
        val to = sectionNow.indexOfFirst { keyOf(it) == key }
        val row = rows.firstOrNull { keyOf(it) == key }
        scroller?.cancel()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { drop.snapTo(off) }
        lifted = null
        settling = key
        val places = if (!cancelled && to >= 0) to - startIndex else 0
        if (!quiet || places != 0) NowHaptics.confirm(view)
        if (row != null && places != 0) {
            committed = true
            commit(row, places)
            // Remote edits already have a synchronous preview and their own receipt timer.
            // A timer belonging to an earlier gesture must never release the next one.
            if (immediate) sourceChanged()
            else fallback = scope.launch { kotlinx.coroutines.delay(2000); sourceChanged() }
        } else local = null
        scope.launch { lift.animateTo(0f, tween(StillTokens.liftMs, easing = StillTokens.ease)) }
        scope.launch {
            drop.animateTo(0f, spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, 0.5f))
            if (settling == key) settling = null
        }
    }

    /**
     * Long press anywhere on the row lifts it; it follows the finger until it lifts. Must sit after the row's
     * click so the lifting press never plays or opens it. With [onStill], a row held and let go without moving
     * past the touch slop goes back and [onStill] runs (its options); moved, it is being rearranged instead.
     * The gesture is kept across recompositions by [key] alone, so the callbacks must find what they act on by it.
     */
    fun holdModifier(key: String, onPick: () -> Unit, onDrop: () -> Unit, onStill: (() -> Unit)? = null, verticalOnly: Boolean = false): Modifier = Modifier.pointerInput(this, key, onStill != null, verticalOnly) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val long = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            onPick()
            long.consume()
            if (onStill == null) { follow(long.id, onDrop); return@awaitEachGesture }
            val slop = viewConfiguration.touchSlop
            var moved = false
            var went = Offset.Zero
            val released = try {
                drag(long.id) { c ->
                    val d = c.positionChange()
                    went += d
                    c.consume()
                    if (moved) moveBy(d.y)
                    else if ((if (verticalOnly) abs(went.y) else went.getDistance()) > slop) {
                        moved = true
                        moving()
                        moveBy(went.y)
                    }
                }
            } catch (c: CancellationException) {
                dropIt(quiet = true, cancelled = true) { _, _ -> }
                throw c
            }
            currentEvent.changes.forEach { it.consume() }
            when {
                !released -> dropIt(quiet = true, cancelled = true) { _, _ -> }
                moved -> onDrop()
                else -> { dropIt(quiet = true) { _, _ -> }; onStill() }
            }
        }
    }

    /** The grip: a drag moves the row at once, no hold needed. */
    fun gripModifier(key: String, onPick: () -> Unit, onDrop: () -> Unit): Modifier = Modifier.pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Already lifted by a hold on the grip: the hold keeps it.
            val first = awaitTouchSlopOrCancellation(down.id) { c, _ -> if (lifted == null) c.consume() } ?: return@awaitEachGesture
            onPick()
            moveBy(first.position.y - down.position.y)
            follow(first.id, onDrop)
        }
    }

    private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.follow(id: androidx.compose.ui.input.pointer.PointerId, onDrop: () -> Unit) {
        try {
            val released = drag(id) { c -> moveBy(c.positionChange().y); c.consume() }
            // The lifting press must not also count as a tap.
            currentEvent.changes.forEach { it.consume() }
            if (!released) return dropIt(quiet = true, cancelled = true) { _, _ -> }
        } catch (c: CancellationException) {
            dropIt(quiet = true, cancelled = true) { _, _ -> }
            throw c
        }
        onDrop()
    }
}

/* ------------------------------------------------------------------ controls */

/** Next does something: a song after this one, or repeat all (which starts the list again). */
internal fun canSkip(deck: Deck): Boolean = deck.upNext.isNotEmpty() || deck.repeat == androidx.media3.common.Player.REPEAT_MODE_ALL

/**
 * A disabled glyph: the whole icon drawn once, then made quieter, so shapes
 * that overlap (the skip glyph's two triangles, each filled and stroked) stay
 * one clean shape instead of showing their seams through each other.
 */
internal fun Modifier.quieter(on: Boolean): Modifier = if (!on) this else graphicsLayer {
    alpha = 0.35f
    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
}
