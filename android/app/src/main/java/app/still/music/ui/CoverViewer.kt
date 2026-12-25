package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.still.music.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * A cover seen big (December 2026: "on mobile app I want to be able to use like two-finger pinch and
 * everything and it actually has like sticking to my fingers"), the phone's own build of the desktop's
 * app/viewer.js with its numbers. A tap on a collection page's big cover (or on one of a mosaic's four)
 * lifts that picture out of its place and flies it to fit the screen, 48 dp kept free around it, on the
 * strip spring (critically damped, omega 22) over the canvas dimmed to 90 %; the full size picture takes
 * over once it has loaded. Its corners look the size they have on the page and turn into the big picture's
 * 14 dp along the way ("corner radius should satisfyingly adjust"); a mosaic's picture starts with only
 * the corner it shares with the cover rounded. Back the same way.
 *
 * Looking closer, like a free camera, one transform (zoom z, then x, y, from the picture's resting place):
 * - two fingers pinch and move it, the point of the picture under their middle staying under it
 *   (z = z at landing times their spread over the spread at landing), 1x to 8x;
 * - one finger moves it once zoomed;
 * - a finger landing or lifting takes over from where the picture is, so nothing jumps;
 * - past an edge it gives a third of the way (0.35), under 1x 0.4, past 8x a quarter, and springs back on
 *   release: centred while it fits, else no gap at an edge; a flick carries on (its speed times 0.12);
 * - a double tap zooms to 2.5x there, or back out; a single tap zooms back out, or at rest puts it back
 *   (single taps wait only for the double tap's 300 ms). Back always puts it back.
 * Reduced motion: it fades in and out where it lands and comes to rest without a glide; pinching works.
 *
 * Every frame moves layers only: the flight, the camera, the corners and the scrim are read in drawing.
 */

/** The viewer's numbers, the desktop's (app/viewer.js). */
object ViewerMath {
    /** Kept free around the big picture at rest. */
    val PAD = 48.dp
    /** The big picture's corners as they look, at any zoom. */
    val R_BIG = 14.dp
    const val Z_MAX = 8f
    /** How much a pull past an edge moves it. */
    const val EDGE = 0.35f
    /** How much a pinch under 1x zooms it. */
    const val UNDER = 0.4f
    /** How much a pinch past [Z_MAX] zooms it. */
    const val OVER = 0.25f
    /** A flick carries on by its speed (px/s) times this many seconds. */
    const val FLICK = 0.12f
    const val DOUBLE = 2.5f
    /** How the predictive back gesture shrinks it before it goes back. */
    const val BACK_SHRINK = 0.1f
    val omega: Float get() = StillTokens.stripSpring.omega

    /** Past a limit it gives way, [k] of the way (a rubber band). */
    fun give(v: Float, r: ClosedFloatingPointRange<Float>, k: Float = EDGE) =
        if (v < r.start) r.start - (r.start - v) * k else if (v > r.endInclusive) r.endInclusive + (v - r.endInclusive) * k else v
    /** Where the finger would be for a picture [give]n to [v]: so a finger landing or lifting takes over without a jump. */
    fun ungive(v: Float, r: ClosedFloatingPointRange<Float>, k: Float = EDGE) =
        if (v < r.start) r.start - (r.start - v) / k else if (v > r.endInclusive) r.endInclusive + (v - r.endInclusive) / k else v
    fun giveZ(z: Float) = if (z < 1f) 1f - (1f - z) * UNDER else if (z > Z_MAX) Z_MAX + (z - Z_MAX) * OVER else z
    fun ungiveZ(z: Float) = if (z < 1f) 1f - (1f - z) / UNDER else if (z > Z_MAX) Z_MAX + (z - Z_MAX) / OVER else z
}

/**
 * The big picture's resting place at zoom 1 in a window [width] by [height] px: as big as the window allows,
 * [pad] kept free around it, its own shape kept (whole pixels across and down).
 */
class ViewerFrame(val width: Float, val height: Float, val left: Float, val top: Float, val w: Float, val h: Float) {
    /** Where x may rest at zoom [z]: centred while the picture fits across, else no gap at either edge. */
    fun rangeX(z: Float) = range(w * z, width, left)
    fun rangeY(z: Float) = range(h * z, height, top)
    private fun range(size: Float, room: Float, at: Float) =
        if (size <= room) ((room - size) / 2f - at).let { it..it } else (room - size - at)..(-at)

    companion object {
        fun fit(width: Float, height: Float, aspect: Float, pad: Float): ViewerFrame {
            val side = max(1f, min(width - 2f * pad, height - 2f * pad))
            val w = (if (aspect > 1f) side / aspect else side).roundToInt().coerceAtLeast(1).toFloat()
            val h = (if (aspect > 1f) side else side * aspect).roundToInt().coerceAtLeast(1).toFloat()
            // Its place exactly centred (half pixels too: the layer's translation carries it), so at rest the camera is at 0, 0.
            return ViewerFrame(width, height, (width - w) / 2f, (height - h) / 2f, w, h)
        }
    }
}

/** A picture on a page that can be seen big: where it is, how its corners look there, and its pictures. */
class CoverSpot {
    internal var coords: LayoutCoordinates? = null
    /** Its corners as they look on the page, px: top left, top right, bottom right, bottom left. */
    var look = FloatArray(4)
    var image: () -> ImageBitmap? = { null }
    /** The full size picture, when there is one to load. */
    var full: (suspend () -> ImageBitmap?)? = null
    var label = ""

    /** Where it is on screen now (root px), or null once it has left the page. */
    fun place(): Rect? {
        val c = coords?.takeIf { it.isAttached } ?: return null
        val a = c.localToRoot(Offset.Zero)
        val b = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
        return Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)).takeIf { it.width > 0f && it.height > 0f }
    }
}

/** What is up big: the page's picture at once, the full size one once it is here. */
class Viewed internal constructor(val spot: CoverSpot, val small: ImageBitmap, val label: String, from: Rect) {
    var big by mutableStateOf<ImageBitmap?>(null)
    /** The place on the page it flies from and back to (root px). */
    var from: Rect = from
        internal set
    /** Its height over its width (the frame keeps it). */
    val aspect = small.height.toFloat() / small.width.coerceAtLeast(1)
}

/** One hand on the picture: where the fingers were when it last took over, and which point of the picture is under them. */
internal class Grip {
    var spread = 0f
    /** Zoom (before the rubber band) when the fingers took over. */
    var z0 = 1f
    /** The picture's point under the fingers' middle, in its own unzoomed px from its resting place. */
    var ux = 0f
    var uy = 0f
}

/**
 * The cover viewer: what is shown, the flight, the camera and their springs. One frame loop moves them all;
 * drawing reads them through [tick], so composition never runs per frame.
 */
@Stable
class CoverViewer(private val scope: CoroutineScope) {
    var shown by mutableStateOf<Viewed?>(null)
        private set
    /** The page's picture that is up here: hidden in its place until it is back. */
    internal var hidden by mutableStateOf<CoverSpot?>(null)
        private set
    /** Bumped on every change of the numbers below, for drawing to read. */
    internal var tick by mutableIntStateOf(0)
        private set
    var closing = false
        private set
    internal var reduced = false
    internal var frame: ViewerFrame? = null
    /** [ViewerMath.R_BIG] in px. */
    internal var rBig = 0f

    /** The flight's place: 0 on the page, 1 big (with the camera). */
    var p = 0f
        private set
    /** The flight's look: corners, the clip from the page's square to the whole picture, the scrim, the shadow. */
    var k = 0f
        private set
    private var pv = 0f
    private var kv = 0f
    private var pGoal = 0f
    /** With reduced motion: the whole view's opacity, and where it goes at what pace (per ms). */
    var fade = 1f
        private set
    private var fadeGoal = 1f
    private var fadeStep = 0f
    /** How far the back gesture has gone (shrinks it a little). */
    var backK = 0f
        private set

    /** The camera: zoom, then x, y (px) from the picture's resting place. */
    var z = 1f
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    private var vz = 0f
    private var vx = 0f
    private var vy = 0f
    var gz = 1f
        private set
    var gx = 0f
        private set
    var gy = 0f
        private set
    private var gliding = false
    /** The speed the last flick carried on with (px/s), for tests. */
    var lastFlick = Offset.Zero
        private set
    private var loop: Job? = null

    val isOpen get() = shown != null && !closing
    /** Where the camera is going (its goal while it glides). */
    val zoomGoal get() = if (gliding) gz else z

    /** Lifts [spot]'s picture up big; false when it is not ready to be seen (still loading) or something is up already. */
    fun open(spot: CoverSpot): Boolean {
        if (shown != null) return false
        val image = spot.image() ?: return false
        val from = spot.place() ?: return false
        val v = Viewed(spot, image, spot.label, from)
        shown = v
        hidden = spot
        closing = false
        z = 1f; x = 0f; y = 0f; vz = 0f; vx = 0f; vy = 0f; gz = 1f; gx = 0f; gy = 0f; gliding = false
        backK = 0f
        if (reduced) { p = 1f; k = 1f; pGoal = 1f; fade = 0f; fadeTo(1f, 160) }
        else { p = 0f; k = 0f; pv = 0f; kv = 0f; pGoal = 1f; fade = 1f; fadeGoal = 1f }
        bump()
        run()
        spot.full?.let { load ->
            scope.launch {
                val big = runCatching { load() }.getOrNull()
                if (big != null && shown === v) v.big = big
            }
        }
        return true
    }

    /** Puts it back where it came from, from wherever it is (zoomed, moving, still flying in). */
    fun close() {
        val v = shown ?: return
        if (closing) return
        closing = true
        gliding = false; vz = 0f; vx = 0f; vy = 0f
        val there = v.spot.place()
        if (reduced || there == null || frame == null) fadeTo(0f, 140)
        else { v.from = there; pGoal = 0f }
        bump()
        run()
    }

    /* ------------------------------------------------------------ the flight */

    /** The layer's scale and place now: the flight from the page's place (p 0) to the camera (p 1). */
    internal fun layer(out: FloatArray) {
        val f = frame; val v = shown
        if (f == null || v == null) { out[0] = 1f; out[1] = 0f; out[2] = 0f; return }
        val q = min(f.w, f.h)
        val s0 = v.from.width / q
        val tx0 = v.from.left - f.left - s0 * (f.w - q) / 2f
        val ty0 = v.from.top - f.top - s0 * (f.h - q) / 2f
        out[0] = s0 + (z - s0) * p
        out[1] = tx0 + (x - tx0) * p
        out[2] = ty0 + (y - ty0) * p
    }

    /** Each corner as it looks now (px on screen): from the page's to [rBig] as [k] goes. */
    fun look(i: Int): Float {
        val from = shown?.spot?.look?.getOrNull(i) ?: 0f
        return from + (rBig - from) * k
    }

    private val tmp = FloatArray(3)
    /** The layer's scale now (for tests and the shape). */
    fun scale(): Float { layer(tmp); return tmp[0] }

    /** The picture's outline in the layer's own px: the page's square growing into the whole picture, corners that look [look] at [scale]. */
    internal fun outline(size: Size): Outline {
        val f = frame
        val s = scale().coerceAtLeast(1e-3f)
        val q = if (f != null) min(f.w, f.h) else min(size.width, size.height)
        val ix = (size.width - q) / 2f * (1f - k)
        val iy = (size.height - q) / 2f * (1f - k)
        fun r(i: Int) = (look(i) / s).let { CornerRadius(it, it) }
        return Outline.Rounded(RoundRect(ix, iy, size.width - ix, size.height - iy, r(0), r(1), r(2), r(3)))
    }

    /** Fingers on it: whatever was moving stops where it is, and a flight still coming in hands its place to the camera. */
    internal fun grab(): Boolean {
        if (shown == null || closing) return false
        handOver()
        gliding = false; vz = 0f; vx = 0f; vy = 0f
        return true
    }

    private fun handOver() {
        if (p >= 1f) return
        layer(tmp)
        z = tmp[0]; x = tmp[1]; y = tmp[2]
        p = 1f; pv = 0f; pGoal = 1f
        bump()
    }

    /* ------------------------------------------------------------ the camera */

    /** The fingers ([pts], screen px) take over from where the picture is now. */
    internal fun anchor(g: Grip, pts: Collection<Offset>) {
        val f = frame ?: return
        val m = mid(pts)
        val zc = z.coerceIn(1f, ViewerMath.Z_MAX)
        g.spread = spread(pts, m)
        g.z0 = ViewerMath.ungiveZ(z)
        g.ux = (m.x - f.left - ViewerMath.ungive(x, f.rangeX(zc))) / z
        g.uy = (m.y - f.top - ViewerMath.ungive(y, f.rangeY(zc))) / z
    }

    /** The fingers moved: the same point of the picture stays under their middle, zoomed by their spread. */
    internal fun follow(g: Grip, pts: Collection<Offset>) {
        val f = frame ?: return
        val m = mid(pts)
        val raw = if (pts.size > 1 && g.spread > 0f) g.z0 * spread(pts, m) / g.spread else g.z0
        val nz = ViewerMath.giveZ(raw)
        val zc = nz.coerceIn(1f, ViewerMath.Z_MAX)
        z = nz
        x = ViewerMath.give(m.x - f.left - nz * g.ux, f.rangeX(zc))
        y = ViewerMath.give(m.y - f.top - nz * g.uy, f.rangeY(zc))
        bump()
    }

    /** Let go with speed ([vx0], [vy0] px/s): a flick carries on, then it rests within bounds; zoomed past a limit, it comes back round [pivot] (screen px). */
    internal fun release(vx0: Float, vy0: Float, pivot: Offset) {
        val f = frame ?: return
        var tx = x; var ty = y
        lastFlick = Offset.Zero
        if (z in 1f..ViewerMath.Z_MAX && (vx0 != 0f || vy0 != 0f)) {
            vx = vx0; vy = vy0
            lastFlick = Offset(vx0, vy0)
            tx += vx0 * ViewerMath.FLICK; ty += vy0 * ViewerMath.FLICK
        }
        val r = rest(f, z, tx, ty, pivot.x - f.left, pivot.y - f.top)
        glideTo(r[0], r[1], r[2])
    }

    /** A resting place: zoom within 1x to 8x (keeping the point at [px], [py] where it is), the picture within bounds. */
    internal fun rest(f: ViewerFrame, z: Float, x: Float, y: Float, px: Float, py: Float): FloatArray {
        val zr = z.coerceIn(1f, ViewerMath.Z_MAX)
        val k = zr / z
        val nx = px - (px - x) * k
        val ny = py - (py - y) * k
        return floatArrayOf(zr, nx.coerceIn(f.rangeX(zr)), ny.coerceIn(f.rangeY(zr)))
    }

    /** Zooms by [factor] keeping the point at [at] (screen px) where it is, within bounds. */
    fun zoomAt(at: Offset, factor: Float) {
        val f = frame ?: return
        val z0 = if (gliding) gz else z; val x0 = if (gliding) gx else x; val y0 = if (gliding) gy else y
        val nz = (z0 * factor).coerceIn(1f, ViewerMath.Z_MAX)
        val ux = (at.x - f.left - x0) / z0; val uy = (at.y - f.top - y0) / z0
        glideTo(nz, (at.x - f.left - nz * ux).coerceIn(f.rangeX(nz)), (at.y - f.top - nz * uy).coerceIn(f.rangeY(nz)))
    }

    fun fit() = glideTo(1f, 0f, 0f)

    /** A single tap: zoomed, back out; at rest, back to its place. */
    internal fun tap() { if (zoomGoal > 1.01f) fit() else close() }
    /** A double tap: zoomed, back out; at rest, 2.5x at [at]. */
    internal fun doubleTap(at: Offset) { if (zoomGoal > 1.01f) fit() else zoomAt(at, ViewerMath.DOUBLE) }

    private fun glideTo(nz: Float, nx: Float, ny: Float) {
        if (closing) return
        gz = nz; gx = nx; gy = ny
        if (reduced) { z = nz; x = nx; y = ny; vz = 0f; vx = 0f; vy = 0f; gliding = false; bump(); return }
        gliding = true
        run()
    }

    /** The window changed (turned, split): the picture fits the new one, zoomed out. */
    internal fun reframe(f: ViewerFrame) {
        val was = frame
        frame = f
        if (was == null || was === f || closing) return
        handOver()
        z = 1f; x = 0f; y = 0f; vz = 0f; vx = 0f; vy = 0f; gz = 1f; gx = 0f; gy = 0f; gliding = false
        bump()
    }

    /* ------------------------------------------------------------ back */

    internal fun backProgress(k: Float) { backK = k.coerceIn(0f, 1f); bump() }

    /** The back gesture let go: the shrink it showed becomes the camera's, and it goes back from there. */
    internal fun backCommit() {
        val f = frame
        if (f != null && backK > 0f && !closing) {
            handOver()
            val s = 1f - ViewerMath.BACK_SHRINK * backK
            val px = f.width / 2f - f.left; val py = f.height / 2f - f.top
            z *= s; x = px - (px - x) * s; y = py - (py - y) * s
        }
        backK = 0f
        close()
    }

    internal fun backCancel() {
        if (backK == 0f) return
        if (reduced) { backK = 0f; bump(); return }
        backGoal = true
        run()
    }
    private var backGoal = false
    private var backV = 0f

    /* ------------------------------------------------------------ frames */

    private fun fadeTo(goal: Float, ms: Int) { fadeGoal = goal; fadeStep = 1f / ms }

    private fun bump() { tick++ }

    private fun run() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var last = -1L
            while (true) {
                val now = withFrameNanos { it }
                val dt = if (last < 0) 0f else min(0.05f, (now - last) / 1e9f)
                last = now
                if (!step(dt)) break
            }
        }
    }

    /** One frame: every spring a step on (in steps of at most 1/240 s, as the desktop's). False once all rest. */
    private fun step(dt: Float): Boolean {
        val w = ViewerMath.omega
        val kGoal = if (closing) 0f else 1f
        var t = dt
        while (t > 0f) {
            val h = min(t, 1f / 240f)
            pv += (-2f * w * pv - w * w * (p - pGoal)) * h; p += pv * h
            kv += (-2f * w * kv - w * w * (k - kGoal)) * h; k += kv * h
            if (gliding) {
                vz += (-2f * w * vz - w * w * (z - gz)) * h; z += vz * h
                vx += (-2f * w * vx - w * w * (x - gx)) * h; x += vx * h
                vy += (-2f * w * vy - w * w * (y - gy)) * h; y += vy * h
            }
            if (backGoal) { backV += (-2f * w * backV - w * w * backK) * h; backK += backV * h }
            t -= h
        }
        var moving = false
        if (abs(p - pGoal) < 1e-3f && abs(pv) < 0.01f) { p = pGoal; pv = 0f } else moving = true
        if (abs(k - kGoal) < 1e-3f && abs(kv) < 0.01f) { k = kGoal; kv = 0f } else moving = true
        if (gliding) {
            if (abs(z - gz) < 1e-3f && abs(x - gx) < 0.3f && abs(y - gy) < 0.3f && abs(vz) < 0.01f && abs(vx) < 5f && abs(vy) < 5f) {
                z = gz; x = gx; y = gy; vz = 0f; vx = 0f; vy = 0f; gliding = false
            } else moving = true
        }
        if (backGoal) { if (abs(backK) < 1e-3f && abs(backV) < 0.01f) { backK = 0f; backV = 0f; backGoal = false } else moving = true }
        if (fade != fadeGoal) {
            val d = dt * 1000f * fadeStep
            fade = if (fade < fadeGoal) min(fadeGoal, fade + d) else max(fadeGoal, fade - d)
            moving = true
        }
        bump()
        if (closing && ((!reduced && pGoal == 0f && p == 0f && k == 0f) || (fadeGoal == 0f && fade == 0f))) { finish(); return false }
        return moving
    }

    private fun finish() {
        // The full size picture (up to 16 MB) is not kept once it is back; its file stays on disk.
        app.still.music.Covers.putFull("", null)
        shown = null
        hidden = null
        closing = false
        p = 0f; k = 0f; pv = 0f; kv = 0f; pGoal = 0f; fade = 1f; fadeGoal = 1f; backK = 0f; backGoal = false
        z = 1f; x = 0f; y = 0f; gliding = false
        frame = null
        bump()
    }

    /** The point of the picture (its own px at zoom 1) under [at] on screen, and back: for tests. */
    fun toPicture(at: Offset): Offset { val f = frame ?: return at; layer(tmp); return Offset((at.x - f.left - tmp[1]) / tmp[0], (at.y - f.top - tmp[2]) / tmp[0]) }
    fun toScreen(u: Offset): Offset { val f = frame ?: return u; layer(tmp); return Offset(f.left + tmp[1] + tmp[0] * u.x, f.top + tmp[2] + tmp[0] * u.y) }

    companion object {
        internal fun mid(pts: Collection<Offset>): Offset {
            var sx = 0f; var sy = 0f
            for (p in pts) { sx += p.x; sy += p.y }
            return Offset(sx / pts.size, sy / pts.size)
        }
        /** How far the fingers are from their middle, on average (two fingers: half their distance). */
        internal fun spread(pts: Collection<Offset>, m: Offset): Float {
            if (pts.size < 2) return 0f
            var s = 0f
            for (p in pts) s += hypot(p.x - m.x, p.y - m.y)
            return s / pts.size
        }
    }
}

/* ------------------------------------------------------------ on the page */

/** The page's title, while its header's covers can be seen big; null elsewhere. */
internal val LocalCoverView = compositionLocalOf<String?> { null }
/** A picture's own corners as they look on the page, when they are not all the same (a mosaic's: dp, tl, tr, br, bl). */
internal val LocalViewLook = compositionLocalOf<List<androidx.compose.ui.unit.Dp>?> { null }

/**
 * The covers inside can be tapped to be seen big (a collection page's header, titled [title]), and two fingers
 * zoom the whole cover (a mosaic's four together) where it is, as in Now Playing (CoverPinch.kt).
 */
@Composable
fun ViewableCovers(title: String, content: @Composable () -> Unit) = CompositionLocalProvider(LocalCoverView provides title) {
    Box(Modifier.pinchableCover()) { content() }
}

/**
 * A cover that a tap lifts up big, inside [ViewableCovers] only: it keeps track of its place, hides while
 * it is up, and opens the viewer. [radius] is how round its corners look ([LocalViewLook] for a mosaic's).
 */
@Composable
internal fun Modifier.viewableCover(radius: androidx.compose.ui.unit.Dp, image: () -> ImageBitmap?, full: (suspend () -> ImageBitmap?)?): Modifier {
    val title = LocalCoverView.current ?: return this
    val v = LocalUi.current.viewer
    val feel = LocalFeel.current
    val density = LocalDensity.current
    val reduced = reducedMotion()
    val spot = remember { CoverSpot() }
    val corners = LocalViewLook.current
    val label = stringResource(R.string.cover_of, title)
    spot.look = with(density) { FloatArray(4) { (corners?.getOrNull(it) ?: radius).toPx() } }
    spot.image = image
    spot.full = full
    spot.label = label
    val name = stringResource(R.string.cover)
    val view = stringResource(R.string.view_cover)
    return this
        .onGloballyPositioned { spot.coords = it }
        .graphicsLayer { alpha = if (v.hidden === spot) 0f else 1f }
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Image, onClickLabel = view) { v.reduced = reduced; if (v.open(spot)) feel?.play(Tap.Press) }
        .semantics { contentDescription = name }
}

/* ------------------------------------------------------------ the view */

/** The cover viewer over everything (the root's last layer). */
@Composable
fun CoverViewerHost(ui: Ui) {
    val v = ui.viewer
    val shown = v.shown ?: return
    val th = LocalStill.current
    val reduced = reducedMotion()
    SideEffect { v.reduced = reduced }
    val density = LocalDensity.current
    val closeLabel = stringResource(R.string.close)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val frame = remember(width, height, shown, density) { ViewerFrame.fit(width, height, shown.aspect, with(density) { ViewerMath.PAD.toPx() }) }
        v.reframe(frame)
        v.rBig = with(density) { ViewerMath.R_BIG.toPx() }
        val shadow = remember { DeckShadow() }
        val dark = th.dark
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { v.tick; alpha = v.fade }
                .pointerInput(v) { viewerGestures(v) }
                .semantics {
                    isTraversalGroup = true
                    traversalIndex = -1f
                    paneTitle = shown.label
                    contentDescription = shown.label
                    onClick(closeLabel) { v.close(); true }
                    customActions = listOf(CustomAccessibilityAction(closeLabel) { v.close(); true })
                },
        ) {
            // The page under it, dimmed: the canvas at 90 %, as on the computer.
            Spacer(Modifier.fillMaxSize().graphicsLayer { v.tick; alpha = v.k * (1f - 0.3f * v.backK) }.background(th.canvas.copy(alpha = 0.9f)))
            Box(Modifier.fillMaxSize().graphicsLayer { v.tick; val s = 1f - ViewerMath.BACK_SHRINK * v.backK; scaleX = s; scaleY = s }) {
                val t = FloatArray(3)
                Box(
                    Modifier
                        .layout { m, _ ->
                            val pw = frame.w.toInt(); val ph = frame.h.toInt()
                            val pl = m.measure(Constraints.fixed(pw, ph))
                            layout(pw, ph) { pl.place(0, 0) }
                        }
                        .graphicsLayer {
                            v.tick
                            v.layer(t)
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = t[0]; scaleY = t[0]; translationX = frame.left + t[1]; translationY = frame.top + t[2]
                        }
                        // A soft shadow under it as it lifts (Now Playing's, CoverDeck.kt), in the layer's own px; zoomed in it
                        // would grow with the picture into a heavy band, so it fades as the zoom grows.
                        .drawBehind { v.tick; shadow.draw(this, v.k / max(1f, v.scale()), v.rBig, dark) }
                        .graphicsLayer {
                            v.tick
                            clip = true
                            shape = ViewShape(v)
                        }
                        .drawBehind {
                            val img = shown.big ?: shown.small
                            drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset.Zero,
                                IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.High)
                        },
                )
            }
        }
        // Back puts it back; the gesture shrinks it a little on the way.
        PredictiveBackHandler { progress ->
            try {
                progress.collect { v.backProgress(it.progress) }
                v.backCommit()
            } catch (c: CancellationException) {
                v.backCancel()
                throw c
            }
        }
    }
}

/** The outline the viewer has at this moment (read while the layer is drawn). */
private class ViewShape(private val v: CoverViewer) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = v.outline(size)
}

/* ------------------------------------------------------------ hands */

/**
 * Every finger on the viewer, raw: one finger moves the picture (from the end of the touch slop), two or
 * more pinch and move it, taps wait only as long as a double tap could still come.
 */
private suspend fun PointerInputScope.viewerGestures(v: CoverViewer) {
    val near = 48.dp.toPx()
    awaitEachGesture {
        var down = awaitFirstDown(requireUnconsumed = false)
        var first: Offset? = null
        while (true) {
            val tap = drive(v, down) ?: return@awaitEachGesture
            if (first != null) { v.doubleTap(tap); return@awaitEachGesture }
            val next = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown(requireUnconsumed = false) }
            if (next == null) { v.tap(); return@awaitEachGesture }
            first = tap.takeIf { (next.position - tap).getDistance() < near }
            down = next
        }
    }
}

/** One gesture, from its first finger down to its last up; the place of a tap, or null when it moved the picture. */
private suspend fun AwaitPointerEventScope.drive(v: CoverViewer, down: PointerInputChange): Offset? {
    down.consume()
    if (!v.grab()) {
        // Going back already: the fingers do nothing until they lift.
        do { val e = awaitPointerEvent(); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
        return null
    }
    val slop = viewConfiguration.touchSlop
    val pts = LinkedHashMap<PointerId, Offset>()
    pts[down.id] = down.position
    val g = Grip()
    v.anchor(g, pts.values)
    var moved = false
    var many = false
    var lastUp = down.position
    var pivot = down.position
    // The picture's place over the last 90 ms, for a flick's speed.
    val track = ArrayDeque<FloatArray>()
    fun note(t: Long) {
        track.addLast(floatArrayOf(t.toFloat(), v.x, v.y))
        while (track.size > 2 && t - track.first()[0] > 90f) track.removeFirst()
    }
    note(down.uptimeMillis)
    while (pts.isNotEmpty()) {
        val e = awaitPointerEvent()
        val time = e.changes.maxOfOrNull { it.uptimeMillis } ?: 0L
        // The fingers already down move first, with the hand as it was...
        for (c in e.changes) if (c.id in pts) pts[c.id] = c.position
        if (moved) { v.follow(g, pts.values); note(time); pivot = CoverViewer.mid(pts.values) }
        else if (pts.size == 1 && (pts.values.first() - down.position).getDistance() > slop) {
            // ...from the end of the touch slop, so the picture never jumps by it.
            moved = true; v.anchor(g, pts.values); note(time)
        }
        // ...then a finger landing or lifting: the others take over from where the picture is.
        var changed = false
        for (c in e.changes) {
            if (!c.pressed) { if (pts.remove(c.id) != null) { changed = true; lastUp = c.position } }
            else if (c.id !in pts) { pts[c.id] = c.position; changed = true; many = true; moved = true }
            c.consume()
        }
        if (changed && pts.isNotEmpty()) { v.anchor(g, pts.values); pivot = CoverViewer.mid(pts.values) }
    }
    if (!moved && !many) {
        v.release(0f, 0f, down.position) // whatever it was doing, it comes to rest
        return lastUp
    }
    var sx = 0f; var sy = 0f
    if (track.size >= 2) {
        val a = track.first(); val b = track.last()
        val dt = (b[0] - a[0]) / 1000f
        if (dt > 0.01f) { sx = (b[1] - a[1]) / dt; sy = (b[2] - a[2]) / dt }
    }
    v.release(sx, sy, pivot)
    return null
}
