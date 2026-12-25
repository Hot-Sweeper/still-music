package app.still.music.ui

import app.still.kit.*
import app.still.kit.StillGlyph

internal val app.still.music.Device.deviceGlyph: StillGlyph
    get() = deviceGlyph(kind, out, id, name)

/** The base glyph a missing one falls back to: a laptop or desktop is a computer, a tablet a phone. */
private val glyphBase = mapOf("laptop" to "computer", "desktop" to "computer", "computer" to "computer",
    "tablet" to "phone", "phone" to "phone", "watch" to "watch")

/**
 * A device's glyph (December 2026: as exact as can be; app/connect-sync.js deviceIcon). What it plays through
 * wins when that is anything but its own speaker (AirPods, wired headphones, a Bluetooth speaker, a TV) and the
 * shared set has it, else what the device is (phone, tablet, laptop, desktop, watch). Older homes return "computer"
 * even for the watch: its id and name together identify the remote.
 */
internal fun deviceGlyph(kind: String, out: String?, id: String = "", name: String = ""): StillGlyph {
    out?.takeIf { it != "speaker" }?.let(StillGlyph::of)?.let { return it }
    val legacyWatch = (kind.isBlank() || kind == "computer") && id.startsWith("watch-") && name == "Still Watch · Remote"
    val k = if (kind == "watch" || legacyWatch) "watch" else if (kind in glyphBase) kind else "computer"
    return StillGlyph.of(k) ?: StillGlyph.of(glyphBase.getValue(k)) ?: StillGlyph.Computer
}
