package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Deck
import app.still.music.R
import app.still.music.Speed
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The speed and reverb sliders' steps and what the hand feels (pure, so it is tested): speed on the 0.05
 * grid from 0.50x to 1.50x with a tick per step and a firmer detent at 1.00x and both ends; reverb smooth
 * in hundredths with a tick every 5 % and firm at 0 and 100 %.
 */
object SliderMath {
    fun speedAt(fraction: Float): Float = Speed.snap(Speed.MIN + fraction.coerceIn(0f, 1f) * (Speed.MAX - Speed.MIN))
    fun speedFraction(v: Float): Float = ((v - Speed.MIN) / (Speed.MAX - Speed.MIN)).coerceIn(0f, 1f)
    fun speedTap(from: Float, to: Float): Tap = when {
        to == from -> Tap.None
        Speed.isOne(to) || to <= Speed.MIN || to >= Speed.MAX -> Tap.Arm
        else -> Tap.Tick
    }

    fun reverbAt(fraction: Float): Float {
        val v = (fraction.coerceIn(0f, 1f) * 100).roundToInt() / 100f
        // The ends catch the knob, so off is easy to land on.
        return if (v < 0.02f) 0f else if (v > 0.98f) 1f else v
    }
    fun reverbTap(from: Float, to: Float): Tap = when {
        to == from -> Tap.None
        to <= 0f || to >= 1f -> Tap.Arm
        floor(to * 20 + 1e-4f) != floor(from * 20 + 1e-4f) -> Tap.Tick
        else -> Tap.None
    }
}

/**
 * Under the controls: speed, and reverb under it, for the song playing. Each spans the scrubber's line edge to
 * edge (24 dp in from the sides, as [Scrubber]), its name on the left and its value on the right above the track
 * (December 2026). Where the column is too short for two lines (a phone on its side, [NowWide.stacked]),
 * the two sit side by side at half the width instead.
 */
@Composable
internal fun SpeedRow(deck: Deck, stacked: Boolean = true) {
    @Suppress("UNUSED_VARIABLE") val v = Speed.version // read again on every change
    val id = deck.currentId
    val speed = Speed.of(id)
    val reverb = Speed.reverbOf(id)
    @Composable fun SpeedSlider(m: Modifier) = PlayerSlider(
        stringResource(R.string.speed), speed, SliderMath.speedFraction(speed), Speed.label(speed), quiet = Speed.isOne(speed),
        hint = stringResource(R.string.speed_reset_hint), m.testTag("speedSlider"), defaultFraction = SliderMath.speedFraction(1f),
        at = SliderMath::speedAt, tap = SliderMath::speedTap, onMove = { Speed.set(id, it) }, onReset = { Speed.set(id, 1f) },
    )
    @Composable fun ReverbSlider(m: Modifier) = PlayerSlider(
        stringResource(R.string.reverb), reverb, reverb, stringResource(R.string.reverb_value, (reverb * 100).roundToInt()), quiet = reverb == 0f,
        hint = stringResource(R.string.reverb_reset_hint), m.testTag("reverbSlider"), defaultFraction = 0f,
        at = SliderMath::reverbAt, tap = SliderMath::reverbTap, onMove = { Speed.setReverb(id, it) }, onReset = { Speed.setReverb(id, 0f) },
    )
    if (stacked) Column(Modifier.fillMaxWidth().height(SPEED_ROW.dp).padding(horizontal = 24.dp).testTag("speedRow")) {
        SpeedSlider(Modifier.fillMaxWidth())
        ReverbSlider(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth().height(SPEED_PAIR.dp).padding(horizontal = 24.dp).testTag("speedRow"), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
        SpeedSlider(Modifier.weight(1f))
        ReverbSlider(Modifier.weight(1f))
    }
}

/** One slider: its name and value on a 15 dp line, the track centred 25 dp down. The whole of it is the touch band. */
const val SLIDER = 40f

/** Height of the two sliders, one under the other, in the Now Playing layout (dp). */
const val SPEED_ROW = 2 * SLIDER

/** Height of the two side by side, on a column too short for both lines (dp). */
const val SPEED_PAIR = 48f

/**
 * A slider of the player: the scrubber's look (4 dp, 10 dp while held), filled from its default to the
 * knob. The finger sets the value where it is; the knob glides to a new value on Still's room spring
 * (a double tap back to the default, a new song with its own speed). The value shows only while held or
 * away from the default, calm and small.
 */
@Composable
private fun PlayerSlider(
    label: String, value: Float, fraction: Float, valueText: String, quiet: Boolean, hint: String, modifier: Modifier,
    defaultFraction: Float, at: (Float) -> Float, tap: (Float, Float) -> Tap, onMove: (Float) -> Unit, onReset: () -> Unit,
) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf(false) }
    val knobAt = remember { Animatable(fraction) }
    val now by rememberUpdatedState(value)
    // Moved from elsewhere (a reset, another song): the knob springs there; under the finger it follows at once.
    LaunchedEffect(fraction) { if (!held) knobAt.animateTo(fraction, StillTokens.roomSpring.spec()) else knobAt.snapTo(fraction) }
    val thick by animateDpAsState(if (held) 10.dp else 4.dp, tween(if (held) StillTokens.pressInMs else 260, easing = StillTokens.easeOutStrong), label = "thick")
    val knob by animateDpAsState(if (held) 9.dp else 7.dp, tween(if (held) StillTokens.pressInMs else 260, easing = StillTokens.easeOutStrong), label = "knob")
    val showValue by animateFloatAsState(if (held || !quiet) 1f else 0f, tween(StillTokens.slideMs, easing = StillTokens.easeOut), label = "value")
    fun go(f: Float) {
        val v = at(f)
        val t = tap(now, v)
        if (t != Tap.None) feel?.play(t)
        if (v != now) onMove(v)
    }
    // The name and the value say what the band itself says to TalkBack (its description and state), so they stay quiet.
    Box(
        modifier.height(SLIDER.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { held = true; scope.launch { knobAt.stop() }; go(it.x / size.width) },
                    onDragEnd = { held = false },
                    onDragCancel = { held = false },
                ) { change, _ -> change.consume(); go(change.position.x / size.width) }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (tap(now, at(defaultFraction)) != Tap.None) feel?.play(Tap.Arm)
                    onReset()
                })
            }
            .semantics {
                contentDescription = "$label. $hint"
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { f -> onMove(at(f)); true }
            },
    ) {
        Row(Modifier.fillMaxWidth().height(15.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f), style = ThemeType.small.copy(color = th.c.muted, fontSize = 12.sp, lineHeight = 15.sp))
            BasicText(valueText, Modifier.graphicsLayer { alpha = showValue }, style = ThemeType.small.copy(color = th.c.muted, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = "tnum"))
        }
        Box(Modifier.fillMaxWidth().padding(top = 14.dp).height(22.dp)) {
            Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                val h = thick.toPx()
                val y = size.height / 2
                val r = knob.toPx()
                fun x(f: Float) = r + f * (size.width - 2 * r)
                // The default's place, a quiet tick on the track.
                if (defaultFraction > 0f) drawLine(th.c.text.copy(alpha = 0.3f), Offset(x(defaultFraction), y - 8.dp.toPx()), Offset(x(defaultFraction), y + 8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                drawRoundRect(th.c.text.copy(alpha = 0.18f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
                // From an end the fill starts at the track's own edge, never a knob's width in (December 2026).
                val (a, b) = sliderFill(size.width, r, 0f, 1f, defaultFraction, knobAt.value)
                if (a != b) drawRoundRect(th.c.text, Offset(minOf(a, b), y - h / 2), Size(kotlin.math.abs(b - a), h), CornerRadius(h / 2))
                drawCircle(th.c.text, r, Offset(x(knobAt.value), y))
            }
        }
    }
}
