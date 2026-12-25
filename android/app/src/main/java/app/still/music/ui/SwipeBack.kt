package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One width of travel. Stop at the edge even when a fast flick would carry the spring past it. */
internal fun backSlide() = Animatable(0f, visibilityThreshold = 0.0005f).apply { updateBounds(0f, 1f) }

/** The stack and What's new share the same drag, including a flick handed over by a song row. */
@Composable
internal fun rememberSwipeBack(
    slide: Animatable<Float, AnimationVector1D>,
    onBack: suspend () -> Unit,
): SwipeBack {
    val scope = rememberCoroutineScope()
    val feel = LocalFeel.current
    val reduced = reducedMotion()
    val back by rememberUpdatedState(onBack)
    val insets = WindowInsets.systemGestures
    val pages = LocalPages.current
    return remember(slide, feel, reduced, insets, pages) {
        SwipeBack(slide, scope, feel, reduced, insets, pages) { back() }
    }
}

internal class SwipeBack(
    private val slide: Animatable<Float, AnimationVector1D>,
    private val scope: CoroutineScope,
    private val feel: Feel?,
    private val reduced: Boolean,
    val insets: WindowInsets,
    private val tabs: RowSwipe.Pages?,
    private val onBack: suspend () -> Unit,
) : RowSwipe.Pages {
    var width = 1f
    private var spring: Job? = null
    private var closing = false

    // A rightward page swipe goes one level back, even on Home. Left is still the pager's.
    override fun canGo(dir: Float) = dir > 0f || tabs?.canGo(dir) == true
    override fun takeOver(dx: Float): RowSwipe.Swipe =
        if (dx < 0 && tabs != null) tabs.takeOver(dx) else drag(dx)

    /** Stop on contact. A tap or vertical scroll resumes the interrupted spring. */
    fun catchSpring(): Boolean {
        if (spring?.isActive != true) return false
        spring?.cancel()
        return true
    }

    fun settle(commit: Boolean = closing, velocity: Float = 0f) {
        spring?.cancel()
        closing = commit
        spring = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!reduced) slide.animateTo(if (commit) 1f else 0f, StillTokens.stripSpring.spec(), initialVelocity = velocity)
            if (commit) onBack()
        }
    }

    fun drag(dx: Float): RowSwipe.Swipe = object : RowSwipe.Swipe {
        private var position = slide.value
        private var armed = position >= StillTokens.swipeCommitFraction

        init { move(dx) }

        override fun move(dx: Float) {
            position = (position + dx / width).coerceIn(0f, 1f)
            val past = position >= StillTokens.swipeCommitFraction
            if (past != armed) feel?.play(Tap.Arm)
            armed = past
            if (!reduced) scope.launch(start = CoroutineStart.UNDISPATCHED) { slide.snapTo(position) }
        }

        override fun end(velocity: Float) {
            val speed = velocity / width
            val flick = speed >= StillTokens.swipeCommitVelocity
            if (flick && !armed) feel?.play(Tap.Arm)
            settle(armed || flick, speed)
        }

        override fun cancel() = settle(false)
    }
}

/**
 * Listen on the stationary container, inside the pager. In Main the switch, slider, shelf and row
 * have already had first refusal. Only the left strip gets Initial, without excluding Android back.
 */
internal fun Modifier.swipeBack(back: SwipeBack?): Modifier = if (back == null) this else pointerInput(back) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        back.width = size.width.coerceAtLeast(1).toFloat()
        val caught = back.catchSpring()
        val edge = back.insets.getLeft(this, LayoutDirection.Ltr) + 32.dp.toPx()
        val pass = if (caught || down.position.x <= edge) PointerEventPass.Initial else PointerEventPass.Main
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var swipe: RowSwipe.Swipe? = null
        var released = false
        try {
            // Complete the down event before watching moves on Main.
            awaitPointerEvent(PointerEventPass.Final)
            while (true) {
                val event = awaitPointerEvent(pass)
                val c = event.changes.singleOrNull() ?: break
                if (c.id != down.id || c.isConsumed) break
                if (!c.pressed) {
                    if (swipe != null) {
                        c.consume()
                        if (c.uptimeMillis > c.previousUptimeMillis) tracker.addPosition(c.uptimeMillis, c.position)
                        swipe.end(tracker.calculateVelocity().x)
                        released = true
                    }
                    break
                }
                tracker.addPosition(c.uptimeMillis, c.position)
                if (swipe == null) {
                    val delta = c.position - down.position
                    val slop = viewConfiguration.touchSlop
                    // Match RowSwipe.claim's radial slop in the strip, before a row can take the move.
                    // Elsewhere let axis-specific controls reach their own horizontal slop first.
                    val waiting = if (pass == PointerEventPass.Initial) delta.getDistance() < slop
                        else abs(delta.x) <= slop && abs(delta.y) <= slop
                    if (waiting) {
                        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                        continue
                    }
                    if (abs(delta.y) >= abs(delta.x) || (delta.x < 0f && !caught)) break
                    swipe = back.drag(delta.x)
                } else swipe.move(c.position.x - c.previousPosition.x)
                c.consume()
            }
        } finally {
            if (swipe == null && caught) back.settle()
            else if (!released) swipe?.cancel()
        }
    }
}
