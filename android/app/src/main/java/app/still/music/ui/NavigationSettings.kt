package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.still.music.Nav
import app.still.music.R

/**
 * Settings, Layout, Navigation: swipe between pages, or two or three tabs. Your own pick wins; while you never
 * picked, a pack that speaks about tabs decides, and the page says so. Once you picked, the pack can have it back.
 */
@Composable
internal fun NavigationSettings() {
    val ui = LocalUi.current
    val pack = Nav.fromPack
    if (pack != null && Nav.packDecides) Group(null) {
        SettingsRow(StillGlyph.Palette, stringResource(R.string.nav_from, pack.from), stringResource(R.string.nav_from_note, pack.from))
    }
    // While the pack decides, its layout is shown chosen and picking it makes it yours.
    Group(null) { NavPicker(Nav.layout, own = !Nav.packDecides) { ui.useLayout(it) } }
    if (pack != null && Nav.chosen != null) Group(null) {
        SettingsRow(StillGlyph.History, stringResource(R.string.nav_let_pack, pack.from), stringResource(R.string.nav_let_pack_note), chevron = false,
            tap = Tap.Confirm, onClick = { ui.forgetLayout() })
    }
}

/**
 * Settings, Layout, Gestures: what each gesture does, the person's own choice over a pack's (the kit's
 * [GesturesGroup], contracts/gestures.json), then the ones nobody changes, as on the computer (Good to know).
 */
@Composable
internal fun GestureSettings() {
    LocalPacks.current?.let { GesturesGroup(it, app.still.music.Toasts.queue) }
    Group(stringResource(R.string.page_fixed)) {
        Gesture(StillGlyph.Pointer, R.string.song_hold, R.string.song_options)
        Gesture(StillGlyph.Grip, R.string.song_drag, R.string.move_song)
        Gesture(StillGlyph.Edit, R.string.tap_name, R.string.rename_playlist)
        Hairline()
        Gesture(StillGlyph.ChevronDown, R.string.player_down, R.string.close_player)
        Hairline()
        Gesture(StillGlyph.Forward, R.string.page_right, R.string.back)
        Gesture(StillGlyph.Library, R.string.page_across, R.string.change_page)
        if (!Nav.layout.hasBar) {
            Gesture(StillGlyph.ChevronDown, R.string.home_down, R.string.tab_search)
            Gesture(StillGlyph.ChevronUp, R.string.search_up, R.string.search_close)
        }
    }
}

@Composable
private fun Gesture(icon: StillGlyph, gesture: Int, result: Int) {
    val th = LocalStill.current
    Row(Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StillIcon(icon, th.c.muted, 20.dp)
        BasicText(stringResource(gesture), Modifier.weight(1.25f).padding(start = 16.dp, end = 8.dp),
            style = ThemeType.small.copy(color = th.c.text))
        BasicText(stringResource(result), Modifier.weight(1f),
            style = ThemeType.small.copy(color = th.quiet))
    }
}
