package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass.Initial
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Temporary zoom around the centre of a cover's fixed touch area: Now Playing's big cover, and a collection
 * page's header cover ([pinchableCover]). Only drawing reads it.
 */
internal class CoverPinch(private val scope: CoroutineScope) {
    var scale by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set
    var shade by mutableFloatStateOf(0f)
        private set
    var opacity by mutableFloatStateOf(1f)
        private set
    private var returning: Job? = null

    private fun release(reduced: Boolean) {
        if (reduced) {
            scale = 1f
            pan = Offset.Zero
            // The system animation scale can be zero. Fade on the frame clock like CoverViewer.
            returning = scope.launch {
                val start = withFrameMillis { it }
                do {
                    val elapsed = withFrameMillis { it } - start
                    shade = 1f - StillTokens.easeOut.transform((elapsed.toFloat() / StillTokens.peekExitMs).coerceAtMost(1f))
                    opacity = 1f - 0.3f * shade
                } while (shade > 0f)
            }
            return
        }
        val z = scale
        val offset = pan
        val strip = StillTokens.stripSpring
        returning = scope.launch {
            val spec = spring<Float>(strip.zeta, strip.stiffness, visibilityThreshold = 0.0001f)
            animate(1f, 0f, animationSpec = spec) { progress, _ ->
                shade = progress
                scale = 1f + (z - 1f) * progress
                pan = offset * progress
            }
        }
    }

    /**
     * Observe before the tap and both parent drags. Once claimed, even the last finger's up is ours.
     * One finger alone is never claimed, so it still taps and scrolls. [ready]: whether a pinch may start now.
     */
    suspend fun watch(input: PointerInputScope, reduced: () -> Boolean, ready: () -> Boolean) = with(input) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = Initial)
            if (!ready()) return@awaitEachGesture
            var claimed = false
            var holding = false
            val grip = Grip()
            val points = ArrayList<Offset>(2)
            try {
                do {
                    val changes = awaitPointerEvent(Initial).changes
                    points.clear()
                    for (c in changes) if (c.pressed) points.add(c.position)
                    if (points.size >= 2) {
                        val mid = CoverViewer.mid(points)
                        val spread = CoverViewer.spread(points, mid)
                        val centre = mid - Offset(size.width / 2f, size.height / 2f)
                        if (!holding || grip.spread == 0f || changes.any { it.pressed != it.previousPressed }) {
                            returning?.cancel()
                            claimed = true
                            holding = true
                            shade = 1f
                            opacity = 1f
                            grip.spread = spread
                            grip.z0 = ViewerMath.ungiveZ(scale)
                            grip.ux = (centre.x - pan.x) / scale
                            grip.uy = (centre.y - pan.y) / scale
                        } else {
                            scale = ViewerMath.giveZ((grip.z0 * spread / grip.spread).coerceAtMost(4f))
                            pan = centre - Offset(grip.ux, grip.uy) * scale
                        }
                    } else if (holding) {
                        holding = false
                        release(reduced())
                    }
                    if (claimed) changes.forEach { it.consume() }
                } while (points.isNotEmpty())
            } finally {
                if (holding) release(reduced())
            }
        }
    }
}

/* ------------------------------------------------------------ on a page */

/**
 * A collection page's header cover under two fingers (December 2026: "I can grab with 2 fingers and pinch
 * zoom on the cover art [in Now Playing], but can't on playlist art, there I have to click first"). Its place
 * stays on the page, so one finger still scrolls and a tap still shows it big; while the fingers hold it and it
 * springs back, its drawing is lifted over everything ([CoverLiftHost]), as Now Playing's cover is over its controls.
 */
internal class CoverLift(val pinch: CoverPinch, val layer: GraphicsLayer) {
    internal var coords: LayoutCoordinates? = null
    val lifted get() = pinch.shade > 0f
}

/** Now Playing's pinch on a cover on a page: the same zoom, shade and release (the header's, [ViewableCovers]). */
@Composable
internal fun Modifier.pinchableCover(): Modifier {
    val ui = LocalUi.current
    val pinch = remember { CoverPinch(ui.scope) }
    val layer = rememberGraphicsLayer()
    val lift = remember(layer) { CoverLift(pinch, layer) }
    DisposableEffect(lift) {
        ui.lifts.add(lift)
        onDispose { ui.lifts.remove(lift) }
    }
    return this
        .onGloballyPositioned { lift.coords = it }
        // Not while the cover is up big: the viewer has its own hands.
        .pointerInput(pinch) { pinch.watch(this, { ui.reduced }) { ui.viewer.shown == null } }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            if (!lift.lifted) { layer.alpha = 1f; drawLayer(layer) }
        }
}

/** The page covers held by two fingers, over everything with Now Playing's shade behind them (the root's layer under the viewer). */
@Composable
internal fun CoverLiftHost(ui: Ui) {
    if (ui.lifts.isEmpty()) return
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Spacer(Modifier.fillMaxSize().onGloballyPositioned { here[0] = it }.drawBehind {
        val root = here[0]?.takeIf { it.isAttached } ?: return@drawBehind
        for (l in ui.lifts) {
            val p = l.pinch
            if (p.shade == 0f) continue
            val c = l.coords?.takeIf { it.isAttached } ?: continue
            val at = root.localPositionOf(c, Offset.Zero)
            drawRect(Color.Black, alpha = 0.22f * p.shade)
            translate(at.x + p.pan.x, at.y + p.pan.y) {
                scale(p.scale, Offset(c.size.width / 2f, c.size.height / 2f)) {
                    l.layer.alpha = p.opacity
                    drawLayer(l.layer)
                }
            }
        }
    })
}
