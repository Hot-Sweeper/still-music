package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Album
import app.still.music.Artist
import app.still.music.Previews
import app.still.music.R
import app.still.music.Recent
import app.still.music.Toasts
import app.still.music.Track
import app.still.music.Web
import app.still.music.WebSong
import app.still.music.track

/** One Recent entry as it can be shown now: its song, artist or album (entries the library lost are left out, not forgotten). */
@Immutable
class RecentShown(val entry: Recent.Entry, val track: Track? = null, val found: WebSong? = null, val artist: Artist? = null, val album: Album? = null)

/** Recent, resolved against this library (a found song that was kept since shows as the kept one). */
@Composable
fun rememberRecent(): List<RecentShown> {
    val snap = LocalUi.current.library.now
    val entries = Recent.items.toList()
    return remember(entries, snap) {
        val seen = HashSet<String>()
        entries.mapNotNull { e ->
            when (e.kind) {
                Recent.Entry.SONG -> snap.byId[e.id]?.let { RecentShown(e, track = it) }
                Recent.Entry.FOUND -> e.raw?.let { raw ->
                    val x = WebSong.from(raw)
                    snap.track(Previews.idOf(x))?.let { RecentShown(e, track = it, found = x) }
                }
                Recent.Entry.ARTIST -> snap.artists.firstOrNull { it.name == e.id }?.let { RecentShown(e, artist = it) }
                Recent.Entry.ALBUM -> snap.albums.firstOrNull { it.key == e.id }?.let { RecentShown(e, album = it) }
                else -> null
            }
        }.filter { r -> seen.add(r.track?.id ?: r.entry.key) }
    }
}

/**
 * Search before typing: what was opened or played from it lately, newest
 * first, each a normal row. Its cross takes one away, Clear all of them,
 * both with Undo. Nothing yet: one quiet line.
 */
fun LazyListScope.recentRows(shown: List<RecentShown>, ui: Ui) {
    item(key = "recent-h") { RecentHeader(shown.isNotEmpty()) }
    if (shown.isEmpty()) {
        item(key = "recent-none") { Note(stringResource(R.string.recent_none)) }
        return
    }
    val songs = shown.mapNotNull { it.track }
    items(shown, key = { "r:" + it.entry.key }, contentType = { if (it.track != null) "song" else "nav" }) { r ->
        Box(Modifier.animateItem(fadeInSpec = null)) { RecentRow(r, songs, ui) }
    }
}

@Composable
private fun RecentHeader(clearable: Boolean) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val cleared = stringResource(R.string.recent_cleared)
    val undo = stringResource(R.string.undo)
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            stringResource(R.string.recent), Modifier.weight(1f).semantics { heading() },
            style = ThemeType.heading.copy(color = th.c.text, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight(680)),
        )
        if (clearable) Box(
            Modifier.clip(pillShape()).clickable(role = Role.Button) {
                feel?.play(Tap.Confirm)
                val was = Recent.items.toList()
                Recent.set(emptyList())
                Toasts.show(cleared, undo) { Recent.set(was) }
            }.padding(horizontal = 14.dp, vertical = 12.dp),
        ) { BasicText(stringResource(R.string.clear), style = ThemeType.label.copy(color = th.c.text, fontSize = 14.5.sp)) }
    }
}

@Composable
private fun RecentRow(r: RecentShown, songs: List<Track>, ui: Ui) {
    val remove: @Composable () -> Unit = { RemoveButton(r.entry) }
    val t = r.track
    when {
        t != null -> {
            val from = stringResource(R.string.recent)
            SongRow(
                t,
                onPlay = { if (ui.deck.currentId == t.id) ui.deck.toggle() else ui.deck.play(songs.ids(), songs.indexOf(t).coerceAtLeast(0), from) },
                onDown = r.found?.let { x -> { if (t.preview) Web.warm(x) } },
                trailing = remove,
            )
        }
        r.artist != null -> {
            val a = r.artist
            val cover = a.cover
            NavRow(a.name, "${stringResource(R.string.artist)} · ${songsText(a.tracks.size)}", { ui.push(Route.Artist(a.name)) }, trailing = remove, press = RowPress) {
                SongCover(cover, 48.dp, shape = CircleShape)
            }
        }
        r.album != null -> {
            val al = r.album
            val cover = al.tracks.firstOrNull { it.hasCover } ?: al.tracks[0]
            NavRow(al.name, listOf(stringResource(R.string.album), al.artist).filter { it.isNotBlank() }.joinToString(" · "), { ui.push(Route.Album(al.key)) }, trailing = remove, press = RowPress) {
                SongCover(cover, 48.dp, radius = Corners.ROW)
            }
        }
    }
}

/** The row's cross: gone from Recent at once, with Undo. */
@Composable
private fun RemoveButton(e: Recent.Entry) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val removed = stringResource(R.string.recent_removed)
    val undo = stringResource(R.string.undo)
    IconButton(stringResource(R.string.recent_remove), {
        feel?.play(Tap.Confirm)
        val at = Recent.remove(e)
        if (at >= 0) Toasts.show(removed, undo) { Recent.restore(e, at) }
    }, size = 48.dp) { GlyphIcon(StillGlyph.Close, th.c.muted, 16.dp) }
}
