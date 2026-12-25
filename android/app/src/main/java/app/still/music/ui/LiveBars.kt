package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.still.music.Connect
import app.still.music.Kicks
import app.still.music.LiveLevels
import app.still.music.R
import app.still.music.StillMusicApp
import app.still.music.track

/**
 * The playing song's bars, moved by the music itself as on the computer (app.js, "the
 * bars"): the left bar follows the bass, the middle one the mids, the right one the
 * highs, each with a quick rise and a slow fall against the song's own recent levels
 * (LiveLevels). Paused, they sink to rest as three low dots and ask for no more frames.
 *
 * With another device playing, sample its song at Still Connect's audible
 * position. Keep [PlayingBars]' gentle loop until the song is available, with
 * the setting off, and when the system asks for less motion.
 */
@Composable
fun LiveBars(playing: Boolean, color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp, here: Boolean = true) {
    val live = LiveLevels.rows && !reducedMotion() && (!here || LiveLevels.decks > 0 || !playing)
    val frame = if (live) rememberLiveFrame(playing, here) else null
    if (frame == null) { PlayingBars(playing, color, modifier, size); return }
    Canvas(modifier.size(size)) {
        frame.value // drawn again each frame the levels move, nothing composed
        val h0 = LiveLevels.bar(0); val h1 = LiveLevels.bar(1); val h2 = LiveLevels.bar(2)
        LiveSeen.bars[0] = h0; LiveSeen.bars[1] = h1; LiveSeen.bars[2] = h2
        drawLiveBars(color, h0, h1, h2)
    }
}

/** Three bars at shares [h0], [h1], [h2] of the box, bottom aligned (PlayingBars' shape: a fifth of the width each, round ends). */
internal fun DrawScope.drawLiveBars(color: Color, h0: Float, h1: Float, h2: Float) {
    val w = size.width
    val bar = (w / 5f).coerceAtLeast(1.5f)
    val gap = (w - 3 * bar) / 2f
    for (i in 0..2) {
        val h = size.height * (if (i == 0) h0 else if (i == 1) h1 else h2)
        drawRoundRect(color, Offset(i * (bar + gap), size.height - h), Size(bar, h), CornerRadius(bar / 2f))
    }
}

/**
 * The frame clock for drawings that follow the music (these bars, and the mark): while
 * [active] and on screen it ticks once a frame, steps LiveLevels at the
 * audible song position. Read its value in drawing to be drawn again each frame. Once [active]
 * ends it ticks on only until the levels have come to rest, then asks for nothing. Out
 * of sight (the app in the background, the screen off: the lifecycle below started) it
 * stops at once, and so does the FFT.
 */
@Composable
internal fun rememberLiveFrame(active: Boolean, here: Boolean): State<Long>? {
    val shown = lifecycleShown()
    val remote = if (here) {
        // A static Settings icon must never step the phone's silent deck over a remote frame.
        if (!active && Connect.remote != null) return null
        null
    } else {
        if (Connect.remote == null || (!active && Connect.remotePlaying)) return null
        val track = StillMusicApp.instance.library.now.track(Connect.remoteTrackId()) ?: return null
        LaunchedEffect(track.id, track.size, active, shown) {
            if (active && shown) Kicks.wantLevels(track)
        }
        remember(track.id, track.size, Kicks.arrived) { Kicks.of(track)?.levels } ?: return null
    }
    val tick = remember { mutableLongStateOf(0L) }
    val view = LocalView.current
    LaunchedEffect(active, shown, view, remote) {
        if (!shown) return@LaunchedEffect
        if (active) LiveLevels.watch(view.display?.refreshRate ?: 60f)
        try {
            while (true) {
                val t = withFrameNanos { it }
                val position = if (remote != null && active) Connect.remotePos() else Double.NaN
                LiveLevels.frame(t, remote, position)
                tick.longValue = t
                if (!active && (LiveLevels.playing || !LiveLevels.moving)) break
            }
        } finally {
            if (active) LiveLevels.unwatch()
        }
    }
    return tick
}

/** Whether the screen this is on can be seen: its lifecycle at least started. */
@Composable
private fun lifecycleShown(): Boolean {
    val owner = LocalLifecycleOwner.current
    var shown by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, _ -> shown = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    return shown
}

/** What the live bars last drew, for tests: each bar's share of its box. */
internal object LiveSeen { val bars = FloatArray(3) { -1f } }

/** Settings: Bars that move with the music, as the desktop's Playback has it (`live-bars`, on). */
@Composable
fun LiveBarsSwitch() {
    val th = LocalStill.current
    SettingsRow({ BarsIcon(th.c.muted) }, stringResource(R.string.live_bars), stringResource(R.string.live_bars_note),
        onClick = { LiveLevels.useRows(!LiveLevels.rows) }, switch = LiveLevels.rows) { StillSwitch(LiveLevels.rows) }
}

/** The playing bars themselves, standing still, as the row's icon. */
@Composable
private fun BarsIcon(color: Color) = Canvas(Modifier.size(20.dp)) {
    val s = 0.75f
    val box = Size(size.width * s, size.height * s)
    val o = Offset((size.width - box.width) / 2f, (size.height - box.height) / 2f)
    val bar = box.width / 5f
    val gap = (box.width - 3 * bar) / 2f
    val hs = floatArrayOf(0.55f, 1f, 0.75f)
    for (i in 0..2) {
        val h = box.height * hs[i]
        drawRoundRect(color, Offset(o.x + i * (bar + gap), o.y + box.height - h), Size(bar, h), CornerRadius(bar / 2f))
    }
}

/**
 * Settings: Logo that moves with the music, the desktop's second switch beside the bars (`mark-live`, on): Home's
 * mark follows the music; off, it stands still, without the gentle loop either.
 */
@Composable
fun LiveMarkSwitch() {
    val th = LocalStill.current
    SettingsRow({ StillMark(false, th.c.muted, height = 14.dp) }, stringResource(R.string.mark_live), stringResource(R.string.mark_live_note),
        onClick = { LiveLevels.useMark(!LiveLevels.markLive) }, switch = LiveLevels.markLive) { StillSwitch(LiveLevels.markLive) }
}
