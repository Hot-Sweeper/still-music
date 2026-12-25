package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import app.still.music.Deck
import app.still.music.Device
import app.still.music.Handoff

/*
 * Moving the music between devices, as the screens show it (December 2026: "insanely satisfyingly switch from
 * device to device seamlessly"; app.css dev-morph and dev-wait, app.js paintConnect). The device control names the
 * device the music goes to the moment it is picked, its glyph and name coming in anew, and breathes quietly until
 * that device is heard; a row in Play on lights and ticks under the finger, and a firmer confirm comes once the
 * music really plays there.
 */

/** How long the glyph and the name take to come in anew (ms, app.css dev-morph); the name follows [DEVICE_MORPH_LAG_MS] later. */
internal const val DEVICE_MORPH_MS = 420
internal const val DEVICE_MORPH_LAG_MS = 40
/** One breath while the music is on its way (ms, app.css dev-wait), down to [DEVICE_WAIT_ALPHA] of its tone and back. */
internal const val DEVICE_WAIT_MS = 1400
internal const val DEVICE_WAIT_ALPHA = 0.45f

/** How far the device control's words have come in after a change, 0 just changed to 1 settled (for tests). */
internal val DeviceMorphKey = SemanticsPropertyKey<Float>("DeviceMorph")
/** The device control's breath while a switch waits, 1 full to [DEVICE_WAIT_ALPHA] (for tests). */
internal val DeviceWaitKey = SemanticsPropertyKey<Float>("DeviceWait")

/**
 * The device the music plays on as the screens name it: while a switch is on its way, already the device it goes to
 * (null: this phone), so the control and the check in Play on answer the tap at once; otherwise the one that plays.
 */
internal val Deck.shownOn: Device?
    get() {
        val h = handoff
        return if (h?.state == Handoff.State.Going) h.to else playingOn
    }

/** A switch Play on started is on its way and not heard yet. */
internal val Deck.switching: Boolean get() = handoff?.state == Handoff.State.Going

/** The words' coming in anew and their breath, read in drawing only (nothing recomposes per frame). */
@Stable
internal class DeviceMorph(val reduced: Boolean) {
    /** Time since the last change, 0 to 1 over the morph and its lag (linear; each part eases on its own). */
    val t = Animatable(1f)
    /** The breath, 1 at rest. */
    val breath = Animatable(1f)

    /** Where one part stands, [lagMs] behind the glyph: 0 just changed, 1 settled, overshooting a little in between. */
    fun part(lagMs: Int): Float {
        val total = (DEVICE_MORPH_MS + DEVICE_MORPH_LAG_MS).toFloat()
        val k = ((t.value * total - lagMs) / DEVICE_MORPH_MS).coerceIn(0f, 1f)
        return if (reduced) StillTokens.easeOut.transform(k) else StillTokens.easeOvershoot.transform(k)
    }
}

/**
 * Remembers the device control's motion for the device shown ([key]): a change after the first frame brings the glyph
 * and the name in anew, [holdMs] later when something covers them as it happens; [waiting] breathes. Reduced
 * motion: the words only fade in, and nothing breathes.
 */
@Composable
internal fun rememberDeviceMorph(key: Any?, waiting: Boolean, reduced: Boolean, holdMs: () -> Int = { 0 }): DeviceMorph {
    val m = remember(reduced) { DeviceMorph(reduced) }
    val last = remember { arrayOf(key) }
    LaunchedEffect(key) {
        if (last[0] == key) return@LaunchedEffect
        last[0] = key
        m.t.snapTo(0f)
        // Something still covers the words (Play on leaving): they wait, unseen, and come in as they show.
        holdMs().takeIf { it > 0 }?.let { delay(it.toLong()) }
        m.t.animateTo(1f, tween(DEVICE_MORPH_MS + DEVICE_MORPH_LAG_MS, easing = LinearEasing))
    }
    LaunchedEffect(waiting, reduced) {
        if (!waiting || reduced) { m.breath.animateTo(1f, tween(StillTokens.barEntranceMs, easing = StillTokens.ease)); return@LaunchedEffect }
        m.breath.animateTo(DEVICE_WAIT_ALPHA, infiniteRepeatable(tween(DEVICE_WAIT_MS, easing = StillTokens.ease), RepeatMode.Reverse))
    }
    return m
}

/**
 * One part of the device control's words coming in (app.css dev-morph: from nothing, 70 % and a 3 px blur, on the
 * overshoot curve), [lagMs] after the glyph, and breathing with the rest. Reduced motion: a fade only.
 */
internal fun Modifier.deviceMorph(m: DeviceMorph, lagMs: Int): Modifier = graphicsLayer {
    val k = m.part(lagMs)
    alpha = k.coerceIn(0f, 1f) * m.breath.value
    if (m.reduced) return@graphicsLayer
    val s = 0.7f + 0.3f * k
    scaleX = s; scaleY = s
    transformOrigin = TransformOrigin.Center
    val blur = (1f - k).coerceAtLeast(0f) * 3.dp.toPx()
    renderEffect = if (blur > 0.01f) BlurEffect(blur, blur) else null
}

/** The device control's motion for tests: how far it has come in, and its breath. */
internal fun Modifier.deviceMorphSemantics(m: DeviceMorph): Modifier = semantics {
    this[DeviceMorphKey] = m.part(DEVICE_MORPH_LAG_MS)
    this[DeviceWaitKey] = m.breath.value
}

/**
 * The firmer confirm once a switch picked on this phone really happened (the device it went to is heard there, or
 * this phone plays it): a tap picks, this says it is done. A switch sent here from elsewhere, or one that did not
 * happen, stays silent (its toast says so).
 */
@Composable
internal fun HandoffConfirm(deck: Deck) {
    val view = LocalView.current
    val h = deck.handoff
    LaunchedEffect(h?.n, h?.state) {
        if (h != null && h.byHand && h.state == Handoff.State.Done) Tactile.play(view, Tap.Confirm)
    }
}
