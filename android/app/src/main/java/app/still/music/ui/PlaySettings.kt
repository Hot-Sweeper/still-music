package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Autoplay
import app.still.music.R
import app.still.music.ShuffleMemory
import app.still.music.Speed
import app.still.music.Xfade
import kotlin.math.roundToInt

/** A settings switch row with music's own glyphs: Still's SettingsRow and StillSwitch, the whole row the control. */
@Composable
private fun MusicSwitchRow(glyph: StillGlyph?, title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    val th = LocalStill.current
    SettingsRow({ if (glyph != null) GlyphIcon(glyph, th.c.muted, 20.dp) }, title, detail, onClick = { onChange(!on) }, tap = Tap.Tick, switch = on) { StillSwitch(on) }
}

/** Settings, Playback, Goosebumps button: the star beside the gem, drawn as the star itself. */
@Composable
private fun GoosebumpsRow() {
    val th = LocalStill.current
    val on = ShuffleMemory.button
    SettingsRow({ GlyphIcon(StillGlyph.Star, th.c.muted, 20.dp) }, stringResource(R.string.hits_button), stringResource(R.string.hits_button_note),
        onClick = { ShuffleMemory.useButton(!on) }, tap = Tap.Tick, switch = on) { StillSwitch(on) }
}

/** A few choices: the row's words (the note says what the chosen one gives), Still's segmented control under them (as ChoiceRow). */
@Composable
private fun MusicChoiceRow(glyph: StillGlyph?, title: String, detail: String?, keys: List<String>, names: Map<String, Int>, chosen: String, onPick: (String) -> Unit) {
    val th = LocalStill.current
    Column(Modifier.fillMaxWidth()) {
        SettingsRow({ if (glyph != null) GlyphIcon(glyph, th.c.muted, 20.dp) }, title, detail)
        Segmented(keys.map { stringResource(names.getValue(it)) }, keys.indexOf(chosen).coerceAtLeast(0), { if (keys[it] != chosen) onPick(keys[it]) },
            Modifier.fillMaxWidth().underWords().padding(end = 14.dp, bottom = 14.dp))
    }
}

@Composable
internal fun PlaybackSettings() {
    Group(null) {
        MusicSwitchRow(StillGlyph.Mix, stringResource(R.string.xfade), stringResource(R.string.xfade_note), Xfade.on) { Xfade.useOn(it) }
        Hairline()
        MusicSwitchRow(StillGlyph.Radio, stringResource(R.string.autoplay), stringResource(R.string.autoplay_note), Autoplay.on, Autoplay::use)
        Hairline()
        MusicSwitchRow(StillGlyph.Shuffle, stringResource(R.string.shuffle_remembers), stringResource(R.string.shuffle_remembers_note), ShuffleMemory.remembers, ShuffleMemory::useRemembers)
        Hairline()
        GoosebumpsRow()
        Hairline()
        MoreSettings(stringResource(if (Xfade.on) R.string.playback_more else R.string.speed_section)) {
            if (Xfade.on) {
                MusicChoiceRow(null, stringResource(R.string.xfade_style), stringResource(STYLE_NOTES.getValue(Xfade.style)),
                    app.still.music.Crossfade.STYLES, STYLE_NAMES, Xfade.style) { Xfade.useStyle(it) }
                if (Xfade.style != "smooth") {
                    Hairline()
                    MusicChoiceRow(null, stringResource(R.string.xfade_amount), null, app.still.music.Crossfade.AMOUNTS, AMOUNT_NAMES, Xfade.amount) { Xfade.useAmount(it) }
                }
                Hairline()
            }
            SpeedRows()
        }
    }
}

private val STYLE_NAMES = mapOf("smooth" to R.string.xfade_smooth, "filter" to R.string.xfade_filter, "reverb" to R.string.xfade_reverb, "both" to R.string.xfade_both)
private val STYLE_NOTES = mapOf("smooth" to R.string.xfade_smooth_note, "filter" to R.string.xfade_filter_note, "reverb" to R.string.xfade_reverb_note, "both" to R.string.xfade_both_note)
private val AMOUNT_NAMES = mapOf("subtle" to R.string.xfade_subtle, "medium" to R.string.xfade_medium, "strong" to R.string.xfade_strong)

/**
 * Speed and reverb: the row in the player, Keep pitch, and New speed for every song with its range (two
 * steppers, each on the 0.05 grid, the low one never above the high one), "and reverb" with its own range
 * the same way (on the 5 % grid, shown only while it is on), and Smooth FX transition.
 */
@Composable
private fun SpeedRows() {
    MusicSwitchRow(StillGlyph.Clock, stringResource(R.string.speed_shown), stringResource(if (Speed.hidden && Speed.shown) R.string.speed_hidden_note else R.string.speed_shown_note), Speed.shown) { Speed.useShown(it) }
    Hairline()
    // What you set and leave alone comes back with the song (listen/Fits.kt): there while Learn what I like is on.
    if (app.still.music.Recommendations.enabled) {
        @Suppress("UNUSED_VARIABLE") val v = Speed.version // the count after a song, the switch
        val fits = app.still.music.FitsFile.fits
        val n = fits.count
        MusicSwitchRow(null, stringResource(R.string.speed_fit), if (n > 0) stringResource(R.string.speed_fit_count, n) else stringResource(R.string.speed_fit_note), fits.use) {
            fits.setUse(it); Speed.fitsChanged()
        }
        Hairline()
    }
    MusicSwitchRow(null, stringResource(R.string.speed_pitch), stringResource(R.string.speed_pitch_note), Speed.keepPitch) { Speed.useKeepPitch(it) }
    Hairline()
    MusicSwitchRow(StillGlyph.Shuffle, stringResource(R.string.speed_per_song),
        stringResource(R.string.speed_per_song_note, Speed.label(Speed.low), Speed.label(Speed.high)), Speed.perSong) { Speed.usePerSong(it) }
    if (Speed.perSong) {
        Hairline()
        Stepper(stringResource(R.string.speed_low), Speed.low, Speed.MIN, Speed.high) { Speed.useRange(it, Speed.high) }
        Stepper(stringResource(R.string.speed_high), Speed.high, Speed.low, Speed.MAX) { Speed.useRange(Speed.low, it) }
        Hairline()
        val from = stringResource(R.string.reverb_value, (Speed.reverbLow * 100).roundToInt())
        val to = stringResource(R.string.reverb_value, (Speed.reverbHigh * 100).roundToInt())
        MusicSwitchRow(null, stringResource(R.string.speed_and_reverb), stringResource(R.string.speed_and_reverb_note, from, to), Speed.perSongReverb) { Speed.usePerSongReverb(it) }
        if (Speed.perSongReverb) {
            Hairline()
            ReverbStepper(stringResource(R.string.reverb_low), Speed.reverbLow, 0f, Speed.reverbHigh) { Speed.useReverbRange(it, Speed.reverbHigh) }
            ReverbStepper(stringResource(R.string.reverb_high), Speed.reverbHigh, Speed.reverbLow, 1f) { Speed.useReverbRange(Speed.reverbLow, it) }
        }
        Hairline()
        MusicSwitchRow(null, stringResource(R.string.speed_smooth_fx), stringResource(R.string.speed_smooth_fx_note), Speed.smoothFx) { Speed.useSmoothFx(it) }
    }
}

/** A speed of the range: 0.05x a step. */
@Composable
private fun Stepper(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) =
    Stepper(label, value, min, max, Speed.STEP, Speed::snap, Speed.label(value), stringResource(R.string.speed_slower), stringResource(R.string.speed_faster), onChange)

/** A reverb of the range: 5 % a step. */
@Composable
private fun ReverbStepper(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) =
    Stepper(label, value, min, max, Speed.REVERB_STEP, Speed::snapReverb, stringResource(R.string.reverb_value, (value * 100).roundToInt()),
        stringResource(R.string.reverb_less), stringResource(R.string.reverb_more), onChange)

/** A value with minus and plus pills, a tick per step and a firmer one at either end. */
@Composable
private fun Stepper(
    label: String, value: Float, min: Float, max: Float, stepSize: Float, snap: (Float) -> Float, shown: String,
    less: String, more: String, onChange: (Float) -> Unit,
) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    fun step(d: Int) {
        val v = snap(value + d * stepSize).coerceIn(min, max)
        if (v == value) { feel?.play(Tap.Reject); return }
        feel?.play(if (v == min || v == max) Tap.Arm else Tap.Tick)
        onChange(v)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).underWords().padding(end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, Modifier.weight(1f), style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(560)))
        Spacer(Modifier.width(SettingsGap))
        StepButton("−", less, value > min) { step(-1) }
        BasicText(shown, Modifier.widthIn(min = 64.dp).padding(horizontal = 8.dp),
            style = ThemeType.label.copy(color = th.c.text, fontSize = 15.sp, fontFeatureSettings = "tnum", textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        StepButton("+", more, value < max) { step(1) }
    }
}

@Composable
private fun StepButton(sign: String, spoken: String, enabled: Boolean, onClick: () -> Unit) {
    val th = LocalStill.current
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(th.c.text.copy(alpha = if (enabled) 0.08f else 0.04f))
            .clickable(role = Role.Button, tap = Tap.None) { onClick() }.semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) { BasicText(sign, style = ThemeType.label.copy(color = if (enabled) th.c.text else th.c.muted, fontSize = 20.sp)) }
}
