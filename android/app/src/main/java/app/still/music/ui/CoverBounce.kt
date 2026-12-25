package app.still.music.ui

import app.still.kit.*
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.still.music.Connect
import app.still.music.Deck
import app.still.music.KickMap
import app.still.music.Kicks
import app.still.music.LiveLevels
import app.still.music.R
import app.still.music.Speed
import app.still.music.StillMusicApp
import app.still.music.track
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * The cover bounces to the song's kicks (December 2026: "just like it does on the desktop app when
 * you maximize the cover art"), whichever device plays the sound. The kicks are found once per song with
 * the desktop's own code (Kicks.kt). The curve from impacts.js is sampled ahead by the measured
 * time from the hit to the spring's peak (see KickMap.peakLead), followed by a critically
 * damped spring (ω W, stepped in 4 ms), brought in as the music starts and out as it stops, the cover
 * scaled by 1 + x * 0.095 times Settings, Cover bounce.
 *
 * On this phone it reads the same output clock as the live bars. For another device it follows
 * Still Connect's audible place in home time, without local output latency or progress-bar smoothing.
 *
 * It runs only while Now Playing shows (the frame clock stops with the screen), the music plays and the
 * cover sits in its big place: it starts at rest once the cover has landed, eases out when paused (the
 * cover rests, NowRest.kt) and settles quickly under a slide or when the queue or the lyrics come up.
 * Reduced motion or Off: the cover stays still. One extra scale on the cover, read in drawing: nothing
 * recomposes as it moves.
 */

/** The desktop spring with its peak aligned to the audible hit. */
internal object BounceMath {
    /** The cover's scale at the curve's top, at 100 %: 1 + x * 0.095. */
    const val SCALE = 0.095f
    /** The spring is stepped in pieces of at most this (s): one long frame would otherwise fling it past. */
    const val STEP = KickMap.STEP
    /** A frame longer than this (s) counts as this. */
    const val LONGEST = 0.05
    /** How fast `k` brings the motion in as the music starts, and takes it out as it stops (per second). */
    const val IN = 2.2
    const val OUT = 4.0
    /** The phone's own: under a slide, or with the queue or the lyrics up, it settles at once (per second). */
    const val AWAY = 12.0

    /** The motion's state: the spring's place and speed, and how far the motion is in (0 to 1). */
    class Spring { var x = 0.0; var v = 0.0; var k = 0.0; fun reset() { x = 0.0; v = 0.0; k = 0.0 } }

    /**
     * One frame. [t] is the song's place (s), [dt0] the frame (s), [playing] the music moves,
     * [here] the cover is in its place (no slide, nothing over it). Without a map the cover rests.
     */
    fun step(s: Spring, map: KickMap?, t: Double, dt0: Double, playing: Boolean, here: Boolean = true, rate: Double = 1.0) {
        val dt = min(LONGEST, maxOf(0.0, dt0))
        val w = map?.w ?: 60.0
        val on = playing && here
        s.k += ((if (on) 1.0 else 0.0) - s.k) * min(1.0, dt * (if (on) IN else if (playing) AWAY else OUT))
        if (dt <= 0) return
        // Integrate up to the audible time. Holding the final target for
        // a whole frame would advance the peak differently at 60 and 120 Hz.
        val elapsed = if (on) dt * rate else dt
        val n = ceil(elapsed / STEP).toInt()
        val h = elapsed / n
        repeat(n) { i ->
            val target = if (on && map != null) map.pulseAt(t + map.peakLead - (n - 1 - i) * h) else 0.0
            val a = w * w * (target * s.k - s.x) - 2 * w * s.v
            s.v += a * h
            s.x += s.v * h
        }
    }

    /** The cover's scale for the spring at [x] and Settings, Cover bounce at [gain] (0 to 2). */
    fun scale(x: Double, gain: Float): Float = 1f + (x * gain).toFloat() * SCALE

    fun atRest(s: Spring) = abs(s.x) < 1e-4 && abs(s.v) < 1e-3 && s.k < 1e-3
}

/**
 * The song's place as the bounce reads it: runs on by itself between readings (at the song's speed) and
 * eases onto each new reading within about a sixth of a second, so a reading that comes late or a little
 * off (the player's, or the device that plays) never makes the cover jump; a jump of more than a quarter
 * second is a seek and is taken at once.
 */
internal class SongClock {
    private var t = Double.NaN
    fun reset() { t = Double.NaN }
    fun at(reading: Double, dt: Double, moving: Boolean, rate: Double = 1.0): Double {
        if (t.isNaN() || !moving) { t = reading; return t }
        t += dt * rate
        val err = reading - t
        if (abs(err) > SEEK) t = reading else t += err * min(1.0, dt * EASE)
        return t
    }
    companion object {
        const val SEEK = 0.25
        const val EASE = 6.0
    }
}

/** Settings, Cover light, Cover bounce: 0 (Off) to 2 (Strong), 1 as made. Kept by the packs engine (`cover.bounce`), as on the desktop. */
object CoverBounceSetting {
    var gain by mutableFloatStateOf(1f)
        private set
    init { app.still.music.Packed.follow("CoverBounce") { gain = app.still.music.Packed.number("cover.bounce", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 2f) else 1f } } }
    fun use(g: Float) {
        val v = ((g * 10).roundToInt() / 10f).coerceIn(0f, 2f)
        gain = v
        app.still.music.Packed.set("cover.bounce", v.toDouble())
    }
}

/** The bounce of Now Playing's cover: [scale] is read in drawing only. */
@Stable
internal class CoverBounce {
    var scale by mutableFloatStateOf(1f); private set
    internal val spring = BounceMath.Spring()
    private val clock = SongClock()

    fun reset() { spring.reset(); clock.reset(); scale = 1f }

    fun frame(map: KickMap?, deck: Deck, dt: Double, playing: Boolean, here: Boolean, gain: Float) {
        val remote = deck.playingOn
        val foreground = if (remote == null) LiveLevels.foreground(deck.currentId) else null
        val connected = remote != null && remote == Connect.remote
        val rate = when {
            connected -> Connect.remoteRate
            remote != null -> 1.0
            else -> (foreground?.speed?.invoke() ?: Speed.of(deck.currentId)).toDouble()
        }
        val t = when {
            connected -> Connect.remotePos()
            foreground != null -> foreground.positionMs() / 1000.0
            else -> clock.at(deck.positionMs() / 1000.0, dt, playing, rate)
        }
        if (connected || foreground != null) clock.reset()
        BounceMath.step(spring, map, t, dt, playing, here, rate)
        scale = BounceMath.scale(spring.x, gain)
    }
}

/**
 * The cover's bounce while Now Playing shows. [here]: the cover sits in its big place (no slide, no queue
 * or lyrics over it); read every frame. Finding the kicks (the song, then the next) starts with it.
 */
@Composable
internal fun rememberCoverBounce(ui: Ui, deck: Deck, here: () -> Boolean): CoverBounce {
    val b = remember { CoverBounce() }
    val open by remember { derivedStateOf { ui.expand.value > 0f } }
    val on = open && CoverBounceSetting.gain > 0f && !reducedMotion()
    val id = deck.currentId
    val next = deck.upNext.firstOrNull()?.id
    val now = ui.library.now
    LaunchedEffect(on, id, next) { if (on) Kicks.want(listOfNotNull(now.track(id), now.track(next))) }
    val inPlace by rememberUpdatedState(here)
    val playing = deck.playing && !deck.loading
    val arrived = Kicks.arrived
    LaunchedEffect(on, id, playing, arrived) {
        if (!on) { b.reset(); return@LaunchedEffect }
        val track = now.track(id)
        var last = withFrameNanos { it }
        while (isActive) {
            val t = withFrameNanos { it }
            val dt = (t - last) / 1e9
            last = t
            // Opening or closing, the cover flies: the bounce settles (it opened from rest) and comes back once it has landed.
            val landed = ui.expand.value >= 1f
            val map = Kicks.of(track)
            b.frame(map, deck, dt, playing, landed && inPlace(), CoverBounceSetting.gain)
            // Paused and settled, or nothing to follow: no more frames until that changes (a map arriving starts them again).
            val settled = abs(b.spring.x) < 1e-4 && abs(b.spring.v) < 1e-3
            if ((!playing && BounceMath.atRest(b.spring)) || (map == null && settled)) { b.reset(); break }
        }
    }
    return b
}

/**
 * The bounce on Now Playing's big cover: one more scale round its centre, read in drawing. Only on the
 * playing song's cover ([on]); [here] says the cover sits in its big place (read every frame).
 */
internal fun Modifier.coverBounce(ui: Ui, on: Boolean, here: () -> Boolean): Modifier =
    if (!on) this else composed {
        val b = rememberCoverBounce(ui, ui.deck, here)
        graphicsLayer { val s = b.scale; scaleX = s; scaleY = s }
    }

/**
 * Settings, Cover light, Cover bounce: the desktop's row (app.js bounceRow): how far the cover moves with
 * the beat, from Off to Strong (0 to 200 %, steps of 10, 100 % in the middle), the note saying the value.
 * Off stops the motion and finds no kicks; reduced motion keeps the cover still whatever this says.
 */
@Composable
internal fun CoverBounceRow() {
    val th = LocalStill.current
    val g = CoverBounceSetting.gain
    val pct = (g * 100).roundToInt()
    val note = if (pct == 0) stringResource(R.string.bounce_off) else stringResource(R.string.bounce_on, pct)
    val title = stringResource(R.string.bounce_title)
    Column(Modifier.fillMaxWidth()) {
        SettingsRow({ GlyphIcon(StillGlyph.Note, th.c.muted, 20.dp) }, title, note)
        Column(Modifier.fillMaxWidth().underWords().padding(end = 14.dp, bottom = 12.dp)) {
            SoundSlider(title, note, g, 0f, 2f, origin = 0f, detents = listOf(0f, 1f), perUnit = 10, bare = true,
                onMove = { CoverBounceSetting.use(it) }, onDone = {})
            Row(Modifier.fillMaxWidth()) {
                val ends = ThemeType.small.copy(color = th.c.muted)
                BasicText(stringResource(R.string.bounce_min), style = ends)
                Spacer(Modifier.weight(1f))
                BasicText(stringResource(R.string.bounce_max), style = ends)
            }
        }
    }
}
