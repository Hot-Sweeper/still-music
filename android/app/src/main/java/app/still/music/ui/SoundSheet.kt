package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Adjust
import app.still.music.AutoAdjust
import app.still.music.Connect
import app.still.music.Eq
import app.still.music.Mirror
import app.still.music.R
import app.still.music.SongSound
import app.still.music.Sound
import app.still.music.Sync
import app.still.music.Track
import app.still.music.listen.Decode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Which song's sound sheet is open (a song id), or null. */
object SoundSheet {
    var song by mutableStateOf<String?>(null)
    fun open(id: String) { song = id }
}

/**
 * A song's own sound (DESIGN.md, Per song sound): Auto, Balance, Width, Blend
 * ears, Volume, Swap left and right, its own Equalizer, Reset. Heard while the
 * finger moves (on this phone, or on the device that plays when this phone is
 * its remote); kept (and sent to every device) when it lets go.
 */
@Composable
fun SoundSheetHost(ui: Ui) {
    val shown = SoundSheet.song
    val last = remember { mutableStateOf<String?>(null) }
    if (shown != null) last.value = shown
    Sheet(open = shown != null, onDismiss = { SoundSheet.song = null }) {
        val t = last.value?.let { ui.library.now.byId[it] } ?: return@Sheet
        // A fresh panel per song, so nothing from one song's sheet reaches the next.
        androidx.compose.runtime.key(t.id) { SoundPanel(ui, t) }
    }
}

/** How long Auto's sliders and sound take to reach their new values (Still's sheet enter, tokens.json). */
private const val AUTO_GLIDE_MS = 380
/** How long Auto's words stand in the title's place (a toast's time). */
private const val SAID_MS = 3200L

@Composable
private fun SoundPanel(ui: Ui, t: Track) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    val context = LocalContext.current
    val lib = ui.library
    val id = t.id
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<Adjust?>(null) }
    val a = draft ?: t.adjust ?: Adjust.NONE
    // Callbacks may outlive the composition that made them (gesture handlers keep the first ones), so they read
    // what is kept from the library at the moment they run, never from what was captured.
    fun kept() = lib.now.byId[id]?.adjust ?: Adjust.NONE
    fun current() = draft ?: kept()
    fun move(n: Adjust) { draft = n; SongSound.live(id, n); Connect.shareSound(id, n, live = true) }
    fun keep(n: Adjust) {
        draft = null
        // Back where it was: nothing new to keep or send.
        if (n.sounds(kept())) { SongSound.settle(); Connect.shareSound(id, kept(), live = false); return }
        lib.setAdjust(id, n.copy(at = System.currentTimeMillis()))
        Connect.shareSound(id, kept(), live = false)
    }

    // Auto: listening, what it said (a few words in the title's place, a sentence for TalkBack), its glide.
    var listening by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var sentence by remember { mutableStateOf("") }
    var saidKey by remember { mutableIntStateOf(0) }
    val glide = remember { arrayOfNulls<Job>(1) }
    val reduced = reducedMotion()
    LaunchedEffect(saidKey) { if (said != null) { delay(SAID_MS); said = null } }
    /** A control was touched: Auto's words go and its glide stops where the song already is. */
    fun touched() { said = null; glide[0]?.cancel(); glide[0] = null }
    val keepDraft = { draft?.let(::keep); Unit }

    val words = AutoWords(
        listening = stringResource(R.string.sound_listening), didPan = stringResource(R.string.sound_did_pan), didWidth = stringResource(R.string.sound_did_width),
        didFeed = stringResource(R.string.sound_did_feed), didOnly = stringResource(R.string.sound_did_only), didBack = stringResource(R.string.sound_did_back),
        didFine = stringResource(R.string.sound_did_fine), didSame = stringResource(R.string.sound_did_same), didFailed = stringResource(R.string.sound_did_failed),
        back = stringResource(R.string.sound_back), fine = stringResource(R.string.sound_fine), same = stringResource(R.string.sound_same), failed = stringResource(R.string.sound_failed),
    )
    fun say(w: String, s: String) { said = w.replaceFirstChar { it.uppercase() }; sentence = s.replaceFirstChar { it.uppercase() }; saidKey++ }
    fun auto() {
        if (listening) return
        touched()
        listening = true
        sentence = words.listening
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                runCatching {
                    val src = Mirror.localFile(t.id, t.ext)?.path ?: if (!t.preview && Sync.connected) Sync.songUrl(t.id) else null
                    val (l, rr) = Decode.stereo(src ?: error("nowhere to listen"), AutoAdjust.RATE)
                    AutoAdjust.analyse(l, rr, AutoAdjust.RATE)
                }.getOrNull()
            }
            listening = false
            if (r == null) { say(words.didFailed, words.failed); return@launch }
            val v = current()
            val verdict = autoVerdict(r, v) { res, arg -> context.getString(res, arg) }
            val want = verdict.want
            fun pct(x: Float) = (x * 100).roundToInt()
            val same = pct(want.pan) == pct(v.pan) && pct(want.width) == pct(v.width) && pct(want.feed) == pct(v.feed)
            if (same) { say(if (verdict.parts.isEmpty()) words.didFine else words.didSame, if (verdict.parts.isEmpty()) words.fine else words.same); return@launch }
            say(verdict.words.joinToString(", ").ifEmpty { words.didBack }, verdict.parts.joinToString(", ").ifEmpty { words.back })
            feel?.play(Tap.Tick)
            val to = v.copy(pan = want.pan, width = want.width, feed = want.feed)
            glide[0] = launch {
                if (!reduced) {
                    val k = Animatable(0f)
                    k.animateTo(1f, tween(AUTO_GLIDE_MS, easing = StillTokens.ease)) {
                        val e = value
                        move(v.copy(pan = v.pan + (to.pan - v.pan) * e, width = v.width + (to.width - v.width) * e, feed = v.feed + (to.feed - v.feed) * e))
                    }
                }
                keep(to)
            }
        }
    }

    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        SongCover(t, 44.dp, radius = Corners.ROW)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite; if (sentence.isNotEmpty()) contentDescription = sentence }) {
            // What Auto did takes the title's place for a moment, so nothing below moves.
            Crossfade(said, animationSpec = tween(if (reduced) 0 else StillTokens.slideMs, easing = StillTokens.easeOut), label = "said") { w ->
                BasicText(w ?: stringResource(R.string.sound_settings), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.label.copy(color = if (w != null) th.c.muted else th.c.text, fontSize = 16.sp))
            }
            BasicText(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
        }
        Spacer(Modifier.width(8.dp))
        AutoPill(stringResource(R.string.sound_auto), stringResource(R.string.sound_auto_hint), listening, reduced) { auto() }
    }

    val pct = (abs(a.pan) * 100).roundToInt()
    SoundSlider(
        stringResource(R.string.sound_balance),
        when { pct == 0 -> stringResource(R.string.sound_centre); a.pan < 0 -> stringResource(R.string.sound_left, pct); else -> stringResource(R.string.sound_right, pct) },
        a.pan, -1f, 1f, origin = 0f, detents = listOf(0f), perUnit = 100,
        onMove = { touched(); move(current().copy(pan = it)) }, onDone = keepDraft,
    )
    val w = (a.width * 100).roundToInt()
    SoundSlider(
        stringResource(R.string.sound_width),
        if (w == 0) stringResource(R.string.sound_mono) else stringResource(R.string.sound_percent, w),
        a.width, 0f, 2f, origin = 1f, detents = listOf(0f, 1f), perUnit = 100,
        onMove = { touched(); move(current().copy(width = it)) }, onDone = keepDraft,
    )
    val f = (a.feed * 100).roundToInt()
    SoundSlider(
        stringResource(R.string.sound_feed),
        if (f == 0) stringResource(R.string.sound_off) else stringResource(R.string.sound_percent, f),
        a.feed, 0f, 1f, origin = 0f, detents = listOf(0f), perUnit = 100,
        spoken = stringResource(R.string.sound_feed_hint),
        onMove = { touched(); move(current().copy(feed = it)) }, onDone = keepDraft,
    )
    SoundSlider(
        stringResource(R.string.sound_volume), stringResource(R.string.sound_db, decibels(a.gain)),
        a.gain, -12f, 6f, origin = 0f, detents = listOf(0f), perUnit = 2,
        onMove = { touched(); move(current().copy(gain = it)) }, onDone = keepDraft,
    )
    val swapLabel = stringResource(R.string.sound_swap)
    Row(
        Modifier.fillMaxWidth().height(48.dp).clickable(role = Role.Switch, tap = Tactile.flip(!a.swap)) { touched(); current().let { keep(it.copy(swap = !it.swap)) } }
            .semantics { contentDescription = swapLabel; toggleableState = ToggleableState(a.swap) }.padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(swapLabel, Modifier.weight(1f), style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(560)))
        StillSwitch(a.swap) { on -> touched(); current().let { if (it.swap != on) keep(it.copy(swap = on)) } }
    }
    SongEq(
        a.gains,
        onPreset = { g -> touched(); keep(current().withEq(g)) },
        onMove = { g -> touched(); move(current().withEq(g)) },
        onDone = keepDraft,
    )
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        PillButton(stringResource(R.string.sound_reset), { touched(); keep(Adjust.NONE) }, enabled = !a.isDefault)
    }
}

/** Auto's pill beside the title: while it listens the word breathes (no spinner, no dot). */
@Composable
private fun AutoPill(label: String, hint: String, listening: Boolean, reduced: Boolean, onClick: () -> Unit) {
    val th = LocalStill.current
    val breath = rememberInfiniteTransition(label = "listen")
    val alpha by breath.animateFloat(1f, 0.45f, infiniteRepeatable(tween(1200, easing = StillTokens.easeInOut), RepeatMode.Reverse), label = "breath")
    Box(
        Modifier.height(32.dp).clip(pillShape()).background(th.c.text.copy(alpha = 0.08f))
            .clickable(enabled = !listening, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$label. $hint" }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, Modifier.graphicsLayer { this.alpha = if (!listening) 1f else if (reduced) 0.6f else alpha },
            style = ThemeType.small.copy(color = th.c.text, fontSize = 13.sp, fontWeight = FontWeight(600)))
    }
}

/** Auto's words, read once per composition. */
private class AutoWords(
    val listening: String, val didPan: String, val didWidth: String, val didFeed: String, val didOnly: String, val didBack: String,
    val didFine: String, val didSame: String, val didFailed: String, val back: String, val fine: String, val same: String, val failed: String,
)

/** What Auto wants for a song set to [v] (swap on: left and right trade places), and how to say it (songsound.js verdict). */
internal class AutoVerdict(val want: Adjust, val parts: List<String>, val words: List<String>)

internal fun autoVerdict(r: AutoAdjust.Result, v: Adjust, text: (Int, Any) -> String): AutoVerdict {
    fun flip(side: String) = if (v.swap) (if (side == "left") "right" else "left") else side
    val want = Adjust(pan = (if (v.swap) -r.pan else r.pan).toFloat(), width = r.width.toFloat(), feed = r.feed.toFloat())
    val parts = mutableListOf<String>(); val words = mutableListOf<String>()
    fun word(res: Int) = text(res, "")
    val only = r.found.only
    if (only != null) {
        parts += word(if (flip(only) == "left") R.string.sound_only_left else R.string.sound_only_right); words += word(R.string.sound_did_only)
    } else {
        if (want.pan != 0f) {
            val db = String.format(java.util.Locale.getDefault(), "%.1f", abs(r.found.diff))
            parts += text(if (want.pan > 0) R.string.sound_louder_left else R.string.sound_louder_right, db); words += word(R.string.sound_did_pan)
        }
        if (want.width < 1f) { parts += text(R.string.sound_phase, (want.width * 100).roundToInt()); words += word(R.string.sound_did_width) }
        if (want.feed != 0f) { parts += text(R.string.sound_apart, (want.feed * 100).roundToInt()); words += word(R.string.sound_did_feed) }
    }
    return AutoVerdict(want, parts, words)
}

/** "+2.5", "-3", "0", with the phone's decimal mark. */
internal fun decibels(g: Float): String {
    if (abs(g) < 0.05f) return "0"
    val s = String.format(java.util.Locale.getDefault(), "%+.1f", g)
    return s.removeSuffix("0").trimEnd('.', ',')
}

/* ------------------------------------------------------------ equalizer */

private val EQ_NAMES = mapOf(
    "flat" to R.string.eq_flat, "bass" to R.string.eq_bass, "warm" to R.string.eq_warm, "vocal" to R.string.eq_vocal,
    "bright" to R.string.eq_bright, "night" to R.string.eq_night, "loud" to R.string.eq_loud,
)

/**
 * The song's own equalizer (adjust.js, THE EQ): the global presets as quiet
 * pills (the chosen one filled), then the curve with a Still dot per band
 * (EqCurve, the same as Settings'), heard while the finger moves.
 */
@Composable
private fun SongEq(gains: FloatArray, onPreset: (FloatArray) -> Unit, onMove: (FloatArray) -> Unit, onDone: () -> Unit) {
    val th = LocalStill.current
    val pick = Eq.presetOf(gains)
    val label = stringResource(R.string.sound_eq)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f).semantics { contentDescription = label }, style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(560)))
            BasicText(stringResource(EQ_NAMES[pick] ?: R.string.sound_eq_custom), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, g) in Sound.PRESETS) {
                val on = name == pick
                val word = stringResource(EQ_NAMES.getValue(name))
                Box(
                    Modifier.height(32.dp).clip(pillShape()).background(if (on) th.c.text else th.c.text.copy(alpha = 0.07f))
                        .clickable(role = Role.RadioButton) { if (!on) onPreset(g.copyOf()) }
                        .semantics { selected = on; contentDescription = word }.padding(horizontal = 13.dp),
                    contentAlignment = Alignment.Center,
                ) { BasicText(word, style = ThemeType.small.copy(color = if (on) th.canvas else th.c.text, fontSize = 13.sp, fontWeight = FontWeight(600))) }
            }
        }
        EqCurve(gains, th.c.slotLifted, onMove = onMove, onDone = onDone, modifier = Modifier.padding(horizontal = 22.dp).padding(top = 4.dp))
    }
}

/* --------------------------------------------------------------- slider */

/** A slider ticks this many times along its track. */
private const val SLIDER_STOPS = 20

/**
 * Where a slider's fill starts and ends along a track [length] px long whose
 * knob centre runs from [inset] to [length] - [inset], for [value] and the
 * resting point [origin], both between [min] (at 0) and [max] (at the far
 * end; [max] < [min] turns the line around, for an upright slider whose top is
 * the highest value). The fill runs from the origin to the knob's centre; an
 * end of the fill that is an end of the range (the origin of Blend ears, a
 * value turned all the way) runs out to the track's rounded end, so no sliver
 * of empty track shows there.
 */
internal fun sliderFill(length: Float, inset: Float, min: Float, max: Float, origin: Float, value: Float): Pair<Float, Float> {
    val lo = kotlin.math.min(min, max); val hi = kotlin.math.max(min, max)
    fun at(v: Float): Float {
        val c = v.coerceIn(lo, hi)
        if (c == min) return 0f
        if (c == max) return length
        return inset + (c - min) / (max - min) * (length - 2 * inset)
    }
    return at(origin) to at(value)
}

/**
 * A slider in the scrubber's look (4 dp, 10 dp while held), filled from its
 * origin to the knob (see [sliderFill]). Detents catch the knob as it passes
 * (with a tick): centre, mono, as recorded, off, 0 dB. No words under it: the
 * value on the right says it; TalkBack hears the label, the value and [spoken].
 */
@Composable
internal fun SoundSlider(
    label: String, valueText: String, value: Float, min: Float, max: Float, origin: Float, detents: List<Float>, perUnit: Int,
    spoken: String? = null, onMove: (Float) -> Unit, onDone: () -> Unit,
    /** Only the track: a settings row (CoverBounceRow) says the label and the value in its own words above it. */
    bare: Boolean = false,
) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    var held by remember { mutableStateOf(false) }
    val thick by animateDpAsState(if (held) 10.dp else 4.dp, tween(if (held) StillTokens.pressInMs else 260, easing = StillTokens.easeOutStrong), label = "slider")
    val knob by animateDpAsState(if (held) 9.dp else 7.dp, tween(if (held) StillTokens.pressInMs else 260, easing = StillTokens.easeOutStrong), label = "knob")
    val span = max - min
    val now by rememberUpdatedState(value)
    val move by rememberUpdatedState(onMove)
    val done by rememberUpdatedState(onDone)
    /** Whole steps (a hundredth, half a dB), so values read and sync cleanly and the detents are exact. */
    fun snap(v: Float) = ((v * perUnit).roundToInt() / perUnit.toFloat()).coerceIn(min, max)
    // The knob's centre runs between the knob's largest radius from either end, the same for the eye and the finger.
    fun at(x: Float, width: Int, inset: Float): Float {
        val v = min + ((x - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f) * span
        detents.firstOrNull { abs(v - it) < span * 0.035f }?.let { return it }
        return snap(v)
    }
    // What the hand last felt, so a burst of moves before the next frame ticks once.
    val felt = remember { floatArrayOf(Float.NaN) }
    fun go(v: Float) {
        if (v == now) return
        // A tick every twentieth of the track; the ends, and the detents (the default), land firmer.
        fun stop(x: Float) = floor((x - min) / span * SLIDER_STOPS).toInt()
        val from = if (felt[0].isNaN()) now else felt[0]
        if (v != from) when {
            v == min || v == max || v in detents -> feel?.play(Tap.Arm)
            stop(v) != stop(from) -> feel?.play(Tap.Tick)
        }
        felt[0] = v
        move(v)
    }
    Column(Modifier.fillMaxWidth().then(if (bare) Modifier else Modifier.padding(horizontal = 22.dp).padding(top = 6.dp))) {
        if (!bare) Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f), style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(560)))
            BasicText(valueText, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp, fontFeatureSettings = "tnum"))
        }
        Box(
            Modifier.fillMaxWidth().height(36.dp)
                .pointerInput(Unit) {
                    val inset = SLIDER_KNOB_MAX.toPx()
                    detectSliderDrag(
                        onDragStart = { held = true },
                        onDragEnd = { held = false; done() },
                        onDragCancel = { held = false; done() },
                    ) { change, _ -> change.consume(); go(at(change.position.x, size.width, inset)) }
                }
                .pointerInput(Unit) { val inset = SLIDER_KNOB_MAX.toPx(); detectTapGestures { go(at(it.x, size.width, inset)); done() } }
                .semantics {
                    contentDescription = if (spoken != null) "$label. $spoken" else label
                    stateDescription = valueText
                    progressBarRangeInfo = ProgressBarRangeInfo(value, min..max)
                    setProgress { v -> move(snap(v)); done(); true }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                val h = thick.toPx()
                val y = size.height / 2
                val r = knob.toPx()
                val inset = SLIDER_KNOB_MAX.toPx()
                fun x(v: Float) = inset + (v - min) / span * (size.width - 2 * inset)
                // Ticks only inside the line: at an end the track's rounded cap is the mark.
                for (d in detents) if (d != min && d != max) drawLine(th.c.text.copy(alpha = 0.3f), Offset(x(d), y - 9.dp.toPx()), Offset(x(d), y + 9.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                drawRoundRect(th.c.text.copy(alpha = 0.18f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
                val (a, b) = sliderFill(size.width, inset, min, max, origin, value)
                if (a != b) drawRoundRect(th.c.text, Offset(kotlin.math.min(a, b), y - h / 2), Size(abs(b - a), h), CornerRadius(h / 2))
                drawCircle(th.c.text, r, Offset(x(value), y))
            }
        }
    }
}

/** The knob's radius while held: its centre never comes closer to an end than this. */
private val SLIDER_KNOB_MAX = 9.dp
