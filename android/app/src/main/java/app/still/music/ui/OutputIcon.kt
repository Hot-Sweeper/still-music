package app.still.music.ui

import app.still.kit.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import app.still.music.Connect
import app.still.music.Device
import app.still.music.PhoneOutput

/** This phone's own output: what it plays through (its kind is the shared glyph's id), else the phone or tablet itself. */
internal fun PhoneOutput.Kind.glyph(deviceKind: String = Connect.kind): StillGlyph =
    if (this == PhoneOutput.Kind.Phone) deviceGlyph(deviceKind, null) else StillGlyph.of(out) ?: deviceGlyph(deviceKind, null)

/** What a device plays through, spoken ("AirPods Max"): its product name, else the kind's word; null for its own speaker. */
internal fun Device.outLabel(): String? = outName ?: PhoneOutput.Kind.entries.firstOrNull { it.out == out && it != PhoneOutput.Kind.Phone }
    ?.let { app.still.music.StillMusicApp.text(it.spoken) }

/** Where the sound goes: a connected device's glyph, else the phone's own output, all from the shared set (StillIcons.kt). */
@Composable
internal fun OutputIcon(device: Device?, color: Color, size: Dp, modifier: Modifier = Modifier) {
    GlyphIcon(device?.deviceGlyph ?: PhoneOutput.current.kind.glyph(), color, size, modifier)
}
