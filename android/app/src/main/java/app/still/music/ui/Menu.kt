package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Playlist
import app.still.music.Previews
import app.still.music.R
import app.still.music.Toasts
import app.still.music.ToastMark
import app.still.music.Track
import app.still.music.Web
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * The kit's one sheet (app.still.kit.Sheet: grab handle, follows a finger down from anywhere, closes at 35 % or
 * 900 dp/s, predictive back), as wide as this window's sheet ([Frame.sheet]: never into the safe sides).
 * [swipeToClose]: a swipe to the right takes it away too (What's new, a shared link).
 */
@Composable
fun Sheet(open: Boolean, onDismiss: () -> Unit, footer: (@Composable () -> Unit)? = null, swipeToClose: Boolean = false, content: @Composable ColumnScope.() -> Unit) =
    app.still.kit.Sheet(open, onDismiss, maxWidth = LocalFrame.current.sheet, swipeAside = swipeToClose, footer = footer, content = content)

@Composable
fun MenuItem(glyph: @Composable () -> Unit, label: String, color: Color? = null, press: StillPress = MenuPress, say: String? = null, onClick: () -> Unit) {
    val th = LocalStill.current
    Row(
        Modifier.fillMaxWidth().height(54.dp).clickable(remember { MutableInteractionSource() }, press, role = Role.Button, onClick = onClick)
            .then(if (say != null) Modifier.semantics { contentDescription = say } else Modifier).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { glyph() }
        Spacer(Modifier.width(18.dp))
        BasicText(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = color ?: th.c.text, fontSize = 16.sp))
    }
}

/** Both song menus share one sheet and its playlist picker. */
@Composable
fun SongMenuHost(ui: Ui) {
    val shown = ui.menu
    val last = remember { mutableStateOf<Track?>(null) }
    if (shown != null) last.value = shown
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (shown != null) { picking = ui.menuPicks; ui.menuPicks = false; editing = false } }
    Sheet(open = shown != null, onDismiss = { ui.menu = null }) {
        val t = last.value ?: return@Sheet
        if (picking) PlaylistPicker(ui, t) { picking = false }
        else if (editing) EditDetails(ui, t) { editing = false }
        else SongMenu(ui, t, ui.menuFromPlayer, edit = { editing = true }) { picking = true }
    }
    val choices = ui.artistChoices
    Sheet(open = choices != null, onDismiss = { ui.artistChoices = null }) {
        ArtistItems(ui, lastOf(choices) ?: return@Sheet) { ui.artistChoices = null }
    }
    Sheet(open = ui.creatingPlaylist || ui.adding, onDismiss = { ui.creatingPlaylist = false; ui.adding = false }) {
        if (ui.creatingPlaylist) PlaylistName(ui) else AddChoices(ui)
    }
    PlaylistMenuHost(ui)
    AlbumMenuHost(ui)
    SortSheetHost(ui)
    SoundSheetHost(ui)
}

/** The chooser for a shared credit opened by Now Playing's byline. */
@Composable
private fun ArtistItems(ui: Ui, names: List<String>, dismiss: () -> Unit) {
    val th = LocalStill.current
    for (name in names) {
        MenuItem({ GlyphIcon(StillGlyph.Artist, th.c.text) }, name) {
            dismiss()
            ui.open(Route.Artist(name))
        }
    }
}

/** Archive (or Unarchive) and Delete song, both with Undo in the toast: the end of both song menus. */
@Composable
internal fun ArchiveDeleteItems(ui: Ui, t: Track, press: StillPress = MenuPress, done: () -> Unit) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val lib = ui.library
    val undo = stringResource(R.string.undo)
    val isArchived = lib.now.isArchived(t.id)
    val archivedSay = stringResource(if (isArchived) R.string.unarchived_song else R.string.archived_song, t.title)
    MenuItem({ GlyphIcon(if (isArchived) StillGlyph.Unarchive else StillGlyph.Archive, th.c.text) }, stringResource(if (isArchived) R.string.unarchive else R.string.archive), press = press) {
        lib.setArchived(t.id, !isArchived); done()
        val view = if (isArchived) null else ({ ui.open(Route.Archived) })
        Toasts.show(archivedSay, undo, view = view) { lib.setArchived(t.id, isArchived) }
    }
    val gone = stringResource(R.string.song_gone, t.title)
    MenuItem({ GlyphIcon(StillGlyph.Trash, th.danger, 22.dp) }, stringResource(R.string.delete_song), th.danger, press) {
        feel?.play(Tap.Confirm); lib.deleteSong(t); done()
        Toasts.show(gone, undo) { lib.undeleteSong(t) }
    }
}

/** What "Less like this" does for [t], or null while it is not offered. */
@Composable
internal fun lessLikeThis(t: Track): (() -> Unit)? {
    val profile = app.still.music.Profile
    @Suppress("UNUSED_VARIABLE") val v = profile.changes
    val rec = app.still.music.Recommendations
    if (rec.enabled && profile.blocked(t.id)) return null
    val needsLearning = stringResource(R.string.less_off)
    val turnOn = stringResource(R.string.turn_on)
    val said = stringResource(R.string.less_said)
    val undo = stringResource(R.string.undo)
    fun record() {
        val back = profile.less(t.id, t.artist.ifBlank { null })
        if (back != null) Toasts.show(said, undo) { back() }
    }
    return {
        if (rec.enabled) record()
        else Toasts.show(needsLearning, turnOn) {
            if (!rec.enabled) rec.configure(on = true)
            record()
        }
    }
}

/** Add to playlist, in the same sheet. Both the back row and Android Back return to the tiles. */
@Composable
private fun PlaylistPicker(ui: Ui, t: Track, back: () -> Unit) {
    val th = LocalStill.current
    val lib = ui.library
    var naming by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = ui.menu != null) { if (naming) naming = false else back() }
    if (naming) {
        PlaylistName(ui, song = t)
        return
    }
    MenuItem({ GlyphIcon(StillGlyph.Back, th.c.muted, 22.dp) }, stringResource(R.string.add_to), th.c.muted, say = stringResource(R.string.back), onClick = back)
    MenuSeparator()
    val undo = stringResource(R.string.undo)
    NewPlaylistItem { naming = true }
    lib.now.playlists.forEach { pl ->
        val added = stringResource(R.string.added_to, pl.name)
        Row(
            Modifier.fillMaxWidth().playlistFold(ui, pl.id).height(60.dp)
                .combinedClickable(remember { MutableInteractionSource() }, PickerPress, role = Role.Button,
                    onLongClick = { ui.menu = null; ui.playlistMenu = pl }) {
                    val addition = lib.addToPlaylist(pl.id, t) ?: return@combinedClickable
                    Toasts.song(t, added, ToastMark.Added, added, undo, open = { ui.open(Route.Playlist(pl.id)) }, run = addition.undo)
                    ui.menu = null
                }.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistCover(pl, lib.now.resolve(pl).mapNotNull { it.track }, 42.dp, radius = Corners.SMALL)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                BasicText(pl.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 15.5.sp, fontWeight = FontWeight(540)))
                BasicText(songsText(pl.items.size), style = ThemeType.small.copy(color = th.c.muted))
            }
        }
    }
}

/**
 * New playlist, first in Add to playlist. Its plus turns a quarter while the finger is on the row and
 * back when it leaves, as the computer's turns on hover (220 ms, Still's strong ease out); read in
 * drawing only. With reduced motion it stays put.
 */
@Composable
internal fun NewPlaylistItem(onClick: () -> Unit) {
    val th = LocalStill.current
    var held by remember { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (held && !reducedMotion()) 90f else 0f, tween(220, easing = StillTokens.easeOutStrong), label = "plus")
    Box(Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false); held = true
            waitForUpOrCancellation(); held = false
        }
    }) {
        MenuItem({ GlyphIcon(StillGlyph.Plus, th.c.text, modifier = Modifier.testTag("new-playlist-plus").graphicsLayer { rotationZ = turn }) }, stringResource(R.string.new_playlist), th.c.text, onClick = onClick)
    }
}

/**
 * Play on (Still Connect): this phone, then every other device with Still
 * Music open. The one that plays sits in Still's soul with a check; a tap
 * moves the music there from exactly where it is: the row lights with a light
 * tick at once and the check goes with it (the music follows within a moment,
 * and a firmer confirm says it is there, DeviceMorph.kt).
 */
@Composable
fun DeviceSheetHost(ui: Ui) {
    HandoffConfirm(ui.deck)
    if (ui.devices) DisposableEffect(ui.deck, ui.deck.playingOn, ui.deck.currentId) {
        onDispose(ui.deck.openingDevices())
    }
    Sheet(open = ui.devices, onDismiss = { ui.devices = false }) {
        val th = LocalStill.current
        val deck = ui.deck
        val on = deck.shownOn
        BasicText(stringResource(R.string.play_on), Modifier.padding(horizontal = 22.dp, vertical = 10.dp), style = ThemeType.label.copy(color = th.c.text, fontSize = 17.sp))
        fun pick(d: app.still.music.Device?) { deck.playOn(d); ui.devices = false }
        val local = app.still.music.PhoneOutput.current
        val shown = local.product ?: stringResource(local.kind.label)
        // The glyph says what the sound goes through; spoken too, unless the name already says it ("AirPods Max").
        val localSpoken = stringResource(local.kind.spoken).takeIf { local.kind != app.still.music.PhoneOutput.Kind.Phone && !shown.contains(it, ignoreCase = true) }
        DeviceRow(null, shown, localSpoken, current = on == null) { pick(null) }
        deck.otherDevices.forEach { d -> DeviceRow(d, d.name, d.outLabel(), current = on?.id == d.id) { pick(d) } }
        if (deck.otherDevices.isEmpty()) Note(stringResource(R.string.only_here), Modifier.padding(top = 4.dp, bottom = 8.dp, start = 2.dp))
    }
}

@Composable
private fun DeviceRow(device: app.still.music.Device?, name: String, output: String?, current: Boolean, onClick: () -> Unit) {
    val th = LocalStill.current
    // Concentric with the 40 dp tile (10 dp corners, 12 dp in): 10 + 12.
    val shape = RoundedCornerShape(22.dp)
    // The row the music plays on, or goes to, is lit; a tap lights it at once (the menu's own pace) and ticks.
    val lit by androidx.compose.animation.core.animateFloatAsState(if (current) 1f else 0f,
        tween(StillTokens.menuMs, easing = StillTokens.easeOut), label = "deviceRow")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp).height(60.dp).clip(shape)
            .drawBehind { if (lit > 0f) drawRect(th.c.text.copy(alpha = 0.08f * lit)) }
            .clickable(role = Role.Button, tap = Tap.Tick, onClick = onClick).semantics { selected = current }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(rounded(10.dp)).background(th.c.text.copy(alpha = 0.08f))
            .then(if (output != null) Modifier.semantics { contentDescription = output } else Modifier), contentAlignment = Alignment.Center) {
            OutputIcon(device, th.c.text, 22.dp)
        }
        Spacer(Modifier.width(14.dp))
        BasicText(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = ThemeType.body.copy(color = th.c.text, fontSize = 16.sp, fontWeight = FontWeight(if (current) 640 else 480)))
        if (current) GlyphIcon(StillGlyph.Check, th.c.text, 22.dp)
    }
}

/** A hold shows Play and Delete. Its own page also has the queue, missing songs and Rename. */
@Composable
private fun PlaylistMenuHost(ui: Ui) {
    val shown = ui.playlistMenu
    val last = remember { mutableStateOf<Playlist?>(null) }
    // Opened over its own page (the ⋯ by Play): held while the sheet leaves, so a delete that closes the page
    // does not change the menu on its way out.
    val onPage = remember { mutableStateOf(false) }
    if (shown != null) { last.value = shown; onPage.value = ui.stack().lastOrNull() == Route.Playlist(shown.id) }
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (shown != null) naming = false }
    Sheet(open = shown != null, onDismiss = { ui.playlistMenu = null }) {
        val pl = last.value ?: return@Sheet
        // Renamed or moved meanwhile: the newest copy.
        val now = ui.library.now.playlists.firstOrNull { it.id == pl.id } ?: pl
        if (naming) PlaylistName(ui, rename = now) else PlaylistMenu(ui, now, onPage.value) { naming = true }
    }
}

@Composable
private fun PlaylistMenu(ui: Ui, pl: Playlist, onPage: Boolean, rename: () -> Unit) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val lib = ui.library
    val resolved = lib.now.resolve(pl)
    val tracks = resolved.mapNotNull { it.track }
    fun done() { ui.playlistMenu = null }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        PlaylistCover(pl, tracks, 52.dp, radius = Corners.HEAD)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(pl.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = ThemeType.label.copy(color = th.c.text, fontSize = 16.sp))
            BasicText(songsText(pl.items.size), maxLines = 1, style = ThemeType.small.copy(color = th.quiet, fontSize = 13.sp))
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(th.c.text.copy(alpha = 0.07f)))
    if (onPage) {
        // Its missing songs, from a music source (the download arrow beside Play until December 2026), while
        // none of them is being got; the rows show each one coming in and the toast says how many came.
        val missing = resolved.filter { it.track == null }.map { it.item }
        val busy = ui.imports.getting == pl.id || missing.any { Web.getting[Web.wantKey(it)] == true }
        // A link import that left songs behind tries its own sources again (it was a pill under Play).
        val again = ui.imports.shown?.takeIf { it.playlistId == pl.id && it.canRetry }
        if (again != null) {
            MenuItem({ GlyphIcon(StillGlyph.Get, th.c.text) }, stringResource(R.string.link_retry)) {
                done()
                again.retry(ui.scope)
            }
        } else if (missing.isNotEmpty() && !busy && app.still.music.Sources.canKeep) {
            MenuItem({ GlyphIcon(StillGlyph.Get, th.c.text) }, pluralStringResource(R.plurals.get_all, missing.size, missing.size)) {
                done()
                Web.getAll(missing) { n -> feel?.play(if (n > 0) Tap.Confirm else Tap.Reject); Toasts.show(text(R.string.got_all, n, missing.size)) }
            }
        }
    } else if (tracks.isNotEmpty()) {
        MenuItem({ GlyphIcon(StillGlyph.Play, th.c.text, 20.dp) }, stringResource(R.string.play)) { app.still.music.ListSort.notePlayed(pl.id); app.still.music.ShuffleMemory.mark(pl.name, "playlist:${pl.id}"); ui.deck.playAll(tracks.ids(), 0, pl.name); done() }
    }
    if (onPage && tracks.isNotEmpty()) {
        val queued = stringResource(R.string.queued, pl.name)
        MenuItem({ GlyphIcon(StillGlyph.AddToQueue, th.c.text) }, stringResource(R.string.add_queue)) { queueAll(ui.deck, tracks, pl.name, queued); done() }
    }
    // Rename lives on the title itself (tap it), never in this menu.
    val gone = stringResource(R.string.playlist_deleted)
    val undo = stringResource(R.string.undo)
    // Keep the destructive action apart.
    if (onPage || tracks.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(th.c.text.copy(alpha = 0.07f)))
    // The base danger colour is too dark for small text on the lifted dark surfaces.
    val danger = if (th.dark) androidx.compose.ui.graphics.lerp(th.danger, th.c.text, 0.35f) else th.danger
    MenuItem({ GlyphIcon(StillGlyph.Trash, danger, 22.dp) }, stringResource(R.string.delete_playlist), danger) {
        feel?.play(Tap.Confirm)
        done()
        deletePlaylistWithUndo(ui, pl.id, gone, undo)
    }
}

/** What an album page's ⋯ shows: the page hands it over, and keeps it current while it is open. */
data class AlbumMenu(
    val key: String, val name: String, val artist: String, val cover: Track?, val tracks: List<Track>,
    /** Its songs from a music source not in the library yet, and the key their Get runs under (Web.batches). */
    val getKey: String, val missing: List<Track>, val getting: Boolean,
)

/**
 * An album's ⋯ (beside Play on its page), as a playlist's: its name and cover on top, then Get n songs while
 * some are only found (the wide pill under the header until December 2026: "the get missing songs should be
 * part of the three dots menu"), Play next, Add to queue and its artist. While the songs come in Get leaves the
 * menu: the rows show each one saving, the line under the name counts them, and the toast says how many came.
 */
@Composable
private fun AlbumMenuHost(ui: Ui) {
    val shown = ui.albumMenu
    val last = lastOf(shown)
    Sheet(open = shown != null, onDismiss = { ui.albumMenu = null }) {
        val m = last ?: return@Sheet
        val feel = LocalFeel.current
        val th = LocalStill.current
        fun done() { ui.albumMenu = null }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SongCover(m.cover, 52.dp, radius = Corners.HEAD)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                BasicText(m.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = ThemeType.label.copy(color = th.c.text, fontSize = 16.sp))
                val count = if (m.getting) stringResource(R.string.of_have, m.tracks.size - m.missing.size, m.tracks.size) else songsText(m.tracks.size)
                BasicText(listOf(m.artist, count).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.small.copy(color = th.quiet, fontSize = 13.sp))
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(th.c.text.copy(alpha = 0.07f)))
        if (m.missing.isNotEmpty() && !m.getting && app.still.music.Sources.canKeep) {
            MenuItem({ GlyphIcon(StillGlyph.Get, th.c.text) }, pluralStringResource(R.plurals.get_all, m.missing.size, m.missing.size)) {
                done()
                // Pressed again after some failed: what is still missing, those too.
                val songs = m.missing.mapNotNull { Previews.song(it.id) }
                Web.getSongs(m.getKey, songs) { n -> feel?.play(if (n > 0) Tap.Confirm else Tap.Reject); Toasts.show(text(R.string.got_all, n, songs.size)) }
            }
        }
        if (m.tracks.isNotEmpty()) {
            val next = stringResource(R.string.plays_next, m.name)
            val queued = stringResource(R.string.queued, m.name)
            MenuItem({ GlyphIcon(StillGlyph.PlayNext, th.c.text) }, stringResource(R.string.play_next)) { done(); queueAll(ui.deck, m.tracks, m.name, next, next = true) }
            MenuItem({ GlyphIcon(StillGlyph.AddToQueue, th.c.text) }, stringResource(R.string.add_queue)) { done(); queueAll(ui.deck, m.tracks, m.name, queued) }
        }
        val names = app.still.music.splitArtists(m.artist).filter { it.isNotBlank() }
        for (name in names) {
            MenuItem({ GlyphIcon(StillGlyph.Artist, th.c.text) }, if (names.size == 1) stringResource(R.string.go_artist) else name) {
                done()
                val song = m.tracks.firstOrNull { name in it.artistNames }
                val local = ui.library.now.artists.firstOrNull { it.name == name }
                ui.push(if (song == null) Route.Artist(name) else Route.Artist.fromSong(name, song, local))
            }
        }
    }
}

/** Both creation paths and Rename share a single focused field above the keyboard. */
@Composable
private fun PlaylistName(ui: Ui, rename: Playlist? = null, song: Track? = null) {
    val th = LocalStill.current
    val initial = rename?.name.orEmpty()
    val hint = stringResource(R.string.playlist_name_hint)
    val fallback = stringResource(R.string.playlist_name, ui.library.now.playlists.size + 1)
    val undo = stringResource(R.string.undo)
    var submitted by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(0, initial.length))) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun save() {
        if (submitted) return
        submitted = true
        keyboard?.hide()
        val lib = ui.library
        val name = field.text.trim().ifEmpty { fallback }
        if (rename != null) {
            lib.renamePlaylist(rename.id, field.text)
            ui.playlistMenu = null
        } else if (song == null) {
            ui.creatingPlaylist = false
            ui.open(Route.Playlist(lib.newPlaylist(name)))
        } else {
            ui.menu = null
            val (created, remove) = lib.addToPlaylist(null, song, name) ?: return
            val route = Route.Playlist(created)
            ui.open(route)
            val added = text(R.string.added_to, name)
            Toasts.song(song, added, ToastMark.Added, added, undo) {
                remove()
                if (ui.stack().last() == route && lib.now.playlists.none { it.id == created }) ui.pop()
            }
        }
    }
    LaunchedEffect(Unit) {
        // After the sheet's own opening has put any keyboard away.
        androidx.compose.runtime.withFrameNanos { }
        focus.requestFocus(); keyboard?.show()
    }
    BasicText(stringResource(if (rename == null) R.string.new_playlist else R.string.rename_playlist), Modifier.padding(horizontal = 22.dp, vertical = 10.dp), style = ThemeType.label.copy(color = th.c.text, fontSize = 17.sp))
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        // A pill, like every field in Still; a focused field gets the quiet hairline.
        Box(
            Modifier.weight(1f).height(48.dp).clip(pillShape()).background(th.c.text.copy(alpha = 0.07f))
                .border(1.dp, th.c.text.copy(alpha = 0.16f), pillShape()).padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (field.text.isEmpty()) BasicText(hint, style = ThemeType.body.copy(color = th.c.accent, fontSize = 16.sp))
            androidx.compose.foundation.text.BasicTextField(
                field, { field = it }, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }, singleLine = true,
                textStyle = ThemeType.body.copy(color = th.c.text, fontSize = 16.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(th.c.text),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
            )
        }
        Spacer(Modifier.width(8.dp))
        ActionPill(stringResource(if (rename == null) R.string.create else R.string.save), { save() }, filled = true, modifier = Modifier.then(if (rename != null && field.text.isBlank()) Modifier.graphicsLayer { alpha = 0.4f } else Modifier))
    }
}

/** Sort playlists (Library's Playlists heading): the desktop's four choices, the chosen one with a check. */
@Composable
private fun SortSheetHost(ui: Ui) {
    Sheet(open = Arrange.sorting, onDismiss = { Arrange.sorting = false }) {
        val th = LocalStill.current
        val sort = app.still.music.ListSort
        BasicText(stringResource(R.string.sort_lists), Modifier.padding(horizontal = 22.dp, vertical = 10.dp), style = ThemeType.label.copy(color = th.c.text, fontSize = 17.sp))
        app.still.music.ListSort.By.entries.forEach { k ->
            val on = sort.by == k
            Row(
                Modifier.fillMaxWidth().height(54.dp).clickable(remember { MutableInteractionSource() }, MenuPress, role = Role.RadioButton) {
                    sort.choose(k, ui.library.now.playlists); Arrange.sorting = false
                }.semantics { selected = on }.padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    when (k) {
                        app.still.music.ListSort.By.Played -> GlyphIcon(StillGlyph.History, th.c.text, 22.dp)
                        app.still.music.ListSort.By.Added -> GlyphIcon(StillGlyph.Clock, th.c.text)
                        app.still.music.ListSort.By.Name -> GlyphIcon(StillGlyph.ChevronsUpDown, th.c.text)
                        app.still.music.ListSort.By.Custom -> GlyphIcon(StillGlyph.Grip, th.c.text)
                    }
                }
                Spacer(Modifier.width(18.dp))
                BasicText(sortLabel(k), Modifier.weight(1f), maxLines = 1, style = ThemeType.body.copy(color = th.c.text, fontSize = 16.sp, fontWeight = FontWeight(if (on) 640 else 480)))
                if (on) GlyphIcon(StillGlyph.Check, th.c.text, 22.dp)
            }
        }
        if (ui.library.now.playlists.size > 1) {
            MenuSeparator()
            MenuItem({ GlyphIcon(StillGlyph.Grip, th.c.text) }, stringResource(R.string.rearrange)) {
                sort.choose(app.still.music.ListSort.By.Custom, ui.library.now.playlists)
                Arrange.sorting = false
                Arrange.on = true
            }
        }
    }
}

/** The Library's + : a new playlist (named in the same sheet), one imported from a link, or songs from this phone. */
@Composable
private fun AddChoices(ui: Ui) {
    val th = LocalStill.current
    val context = androidx.compose.ui.platform.LocalContext.current
    MenuItem({ GlyphIcon(StillGlyph.Plus, th.c.text) }, stringResource(R.string.new_playlist)) {
        ui.creatingPlaylist = true
        ui.adding = false
    }
    MenuItem({ StillIcon(StillGlyph.Link, th.c.text) }, stringResource(R.string.import_link)) {
        ui.adding = false
        ui.imports.ask(context)
    }
    MenuItem({ StillIcon(StillGlyph.Phone, th.c.text) }, stringResource(R.string.add_from_phone)) {
        ui.adding = false
        ui.pickSongs?.invoke()
    }
}
