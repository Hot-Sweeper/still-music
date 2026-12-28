package app.still.music.ui

import app.still.kit.*
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import app.still.music.Deck
import app.still.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * Now Playing's transport, made to be pressed (December 2026: "make the play button more addictive to
 * press, and haptic feedback"). The play button is a physical thing: a finger landing on it squashes it to
 * 0.92 on a fast spring and it sinks a little into the page (its rim shades, the disc dims a touch; no ripple,
 * no glow), with a crisp tick in the hand. Lifting, it springs back with a slight overshoot, the hand feels a
 * firmer confirm, and play folds into pause (the desktop's one glyph, two halves of the triangle becoming the
 * two bars) in the same frame, before the player has answered. Previous and next press the same way, smaller,
 * their glyph nudging back or forward. A finger that slides off into a swipe (the row is the cover's carousel
 * too) is no press: the button springs back calmly and nothing is confirmed. Less motion: nothing squashes,
 * overshoots or nudges, the shade and the hand stay.
 */

/** The numbers of the press. */
internal object PressFeel {
    /** Pressed, the play disc is this big. */
    const val SQUASH = 0.92f
    /** Previous and next: their glyph is this big pressed (no disc), and nudges this far (dp) on a tap. */
    const val SQUASH_SMALL = 0.86f
    const val NUDGE_DP = 1.5f
    /** ...and springs back on this (a small swing, under a pixel at its size). */
    const val NUDGE_DAMPING = 0.55f
    const val NUDGE_OMEGA = 24f
    /** Down: a fast critically damped spring, at the squash within about 60 ms. */
    val DOWN = StillSpring(75f, 1f)
    /** Up: springy, a slight overshoot past full size (about 1 %), at rest in about 0.4 s. */
    val UP = StillSpring(26f, 0.5f)
    /** A press that became a swipe goes back calmly: no overshoot. */
    val BACK = StillTokens.roomSpring
    /** Pressed, the rim shades this much (black at the disc's edge, nothing in its middle) and the disc dims this much toward the page. */
    const val RIM = 0.14f
    const val DIM = 0.06f
    /** The morph between play and pause, critically damped (about 0.25 s). */
    val MORPH = StillTokens.dropSpring
    /** The glyph says the new state at once; should the player not follow within this, it shows the player's again (ms). */
    const val WISH_MS = 900L

    /** The disc's scale for a press [k] (0 rest, 1 pressed; below 0 the overshoot). */
    fun scale(k: Float, squash: Float = SQUASH): Float = 1f - (1f - squash) * k
}

/** What a transport button's press is doing, read in drawing only. */
@Stable
internal class Press(private val scope: CoroutineScope) {
    /** 0 at rest, 1 pressed; past 0 (negative) while it overshoots on the way back. */
    val k = Animatable(0f)
    /** Previous and next: the glyph's nudge, 0..1. */
    val nudge = Animatable(0f)
    var reduced = false
    private var job: Job? = null

    fun down(view: View) {
        Tactile.play(view, Tap.Tick)
        job?.cancel()
        job = scope.launch { if (reduced) k.animateTo(1f, tween(StillTokens.pressInMs, easing = StillTokens.easeOut)) else k.animateTo(1f, PressFeel.DOWN.spec()) }
    }

    /** Let go: [pressed] a real press (it springs back past rest), else a press taken away (it only goes back). */
    fun up(pressed: Boolean) {
        val before = job
        job = scope.launch {
            // A quick tap is seen whole: it reaches the squash before it lets go.
            if (pressed && k.value < 0.9f) before?.join()
            when {
                reduced -> k.animateTo(0f, tween(StillTokens.pressOutMs, easing = StillTokens.easeOutStrong))
                pressed -> k.animateTo(0f, PressFeel.UP.spec())
                else -> k.animateTo(0f, PressFeel.BACK.spec())
            }
        }
    }

    private var nudgeJob: Job? = null

    fun nudge() {
        if (reduced) return
        nudgeJob?.cancel()
        nudgeJob = scope.launch {
            nudge.snapTo(0f)
            nudge.animateTo(1f, tween(80, easing = StillTokens.easeOut))
            nudge.animateTo(0f, tween(160, easing = StillTokens.easeOutStrong))
        }
    }
}

/**
 * The press as a finger gives it: down at once (before anything else sees the touch), then up as the finger
 * lifts. A touch another handler takes (the row's swipe consumes it) or one that leaves the button is no press.
 */
private fun Modifier.pressFeel(press: Press, view: View, enabled: Boolean): Modifier = if (!enabled) this else pointerInput(press) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        press.down(view)
        var pressed = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Final)
            val c = e.changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) { pressed = true; break }
            // Taken by the row's swipe (it consumes the movement; the button's own tap consumes the down, which is no
            // taking away), or slid off the button: no press.
            if (c.isConsumed && c.position != c.previousPosition) break
            val p = c.position
            if (p.x < 0f || p.y < 0f || p.x > size.width || p.y > size.height) break
        }
        press.up(pressed)
    }
}

/**
 * The big play button: a disc in the text colour with the play or pause glyph, pressed as a physical button
 * (see above). Playing, the glyph is pause; tapped, it morphs at once, the player follows.
 */
@Composable
internal fun PlayButton(deck: Deck, reduced: Boolean, size: Dp = 76.dp) {
    val th = LocalStill.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val press = remember { Press(scope) }
    press.reduced = reduced
    // What the hand asked for, shown before the player answers; let go once it does (or after a while).
    var wish by remember { mutableStateOf<Boolean?>(null) }
    val playing = wish ?: deck.playing
    LaunchedEffect(deck.playing, wish) {
        if (wish == null) return@LaunchedEffect
        if (wish == deck.playing) { wish = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(PressFeel.WISH_MS)
        wish = null
    }
    val morph = remember { Animatable(if (playing) 1f else 0f) }
    LaunchedEffect(playing, reduced) {
        val to = if (playing) 1f else 0f
        if (reduced) morph.snapTo(to) else morph.animateTo(to, spring(PressFeel.MORPH.zeta, PressFeel.MORPH.stiffness, 0.001f))
    }
    val tapped = remember { LongArray(1) }
    val source = remember { MutableInteractionSource() }
    val canvas = th.canvas
    val disc = th.c.text
    val label = stringResource(if (playing) R.string.pause else R.string.play)
    Box(
        Modifier.size(size)
            .graphicsLayer {
                val s = if (reduced) 1f else PressFeel.scale(press.k.value)
                scaleX = s; scaleY = s
            }
            .testTag("playButton")
            .drawBehind {
                val k = press.k.value.coerceIn(0f, 1f)
                val r = this.size.minDimension / 2f
                drawCircle(androidx.compose.ui.graphics.lerp(disc, canvas, PressFeel.DIM * k).copy(alpha = 1f), r)
                // Sunk into the page: the rim shades, the middle keeps its light.
                if (k > 0.001f) drawCircle(
                    Brush.radialGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = PressFeel.RIM * k), center = center, radius = r),
                    r,
                )
            }
            .pressFeel(press, view, true)
            .tapTime(tapped)
            .clip(CircleShape)
            .clickable(source, null, role = Role.Button, tap = Tap.None) {
                Tactile.play(view, Tap.Confirm)
                wish = !playing
                deck.toggle(tapped[0])
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size * 32f / 76f).testTag("playGlyph")) { playPause(morph.value, canvas) }
        if (deck.loading) Spinner(canvas, size * 64f / 76f)
    }
}

/** Previous ([dir] -1) or next (1): pressed the same way as play, smaller, the glyph nudging its way on a tap. */
@Composable
internal fun SkipButton(description: String, dir: Int, enabled: Boolean, reduced: Boolean, onClick: () -> Unit) {
    val th = LocalStill.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val press = remember { Press(scope) }
    press.reduced = reduced
    val source = remember { MutableInteractionSource() }
    val nudge = with(androidx.compose.ui.platform.LocalDensity.current) { PressFeel.NUDGE_DP.dp.toPx() }
    Box(
        Modifier.size(60.dp).testTag(if (dir > 0) "nextButton" else "previousButton")
            .pressFeel(press, view, enabled)
            .clip(CircleShape)
            // The hand already felt the press as the finger landed (Press.down); lifting only nudges.
            .clickable(source, StillRipple, enabled = enabled, role = Role.Button, tap = Tap.None) {
                press.nudge()
                onClick()
            }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(if (dir > 0) StillGlyph.SkipNext else StillGlyph.SkipPrevious, th.c.text, 32.dp, Modifier
            .graphicsLayer {
                val s = if (reduced) 1f else PressFeel.scale(press.k.value, PressFeel.SQUASH_SMALL)
                scaleX = s; scaleY = s
                translationX = dir * nudge * press.nudge.value
            }
            .quieter(!enabled))
    }
}
