package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Previews
import app.still.music.Track
import app.still.music.WebSong
import app.still.music.splitArtists
import app.still.music.R

internal val WebSong.releaseId get() = (raw.opt("albumId") as? String)?.takeIf { it.isNotBlank() }

/**
 * The page of song [t]'s album: the library's when it has that album, else the music source's (by the album's
 * id when the source gave one, else by name). [orTitle]: a song without an album is its own single (a shelf's
 * tile); otherwise null, the album not known.
 */
internal fun Ui.albumOf(t: Track, web: WebSong? = Previews.song(t.id), orTitle: Boolean = false): Route.Album? {
    val credit = web?.artist ?: t.artist
    val album = (web?.album ?: t.album).ifBlank { if (orTitle) web?.title ?: t.title else "" }
    if (album.isBlank()) return null
    val key = "$album|$credit"
    val local = web == null && library.now.albums.any { it.key == key }
    return if (local) Route.Album(key) else Route.Album(key, t, web)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongTile(t: Track, web: WebSong? = Previews.song(t.id), play: () -> Unit) {
    val ui = LocalUi.current
    val th = LocalStill.current
    val title = web?.title ?: t.title
    val credit = web?.artist ?: t.artist
    val open: () -> Unit = { ui.albumOf(t, web, orTitle = true)?.let { ui.push(it) } }
    val coverLabel = stringResource(R.string.cover_of, title)

    val hold = { ui.openTileMenu(t, play) }
    ShelfTile(title, 148.dp, open, hold, cover = { size ->
        SongCover(t, size, Modifier.semantics { contentDescription = coverLabel }, radius = Corners.TILE)
    }) {
        // Measure the credit as one line. Only the visible part of each name gets a
        // full-height target, so the ellipsis never opens a hidden artist.
        var targets by remember(credit) { mutableStateOf(emptyList<Pair<String, Rect>>()) }
        Box(Modifier.fillMaxWidth().heightIn(min = ShelfSpacing.artistTarget), contentAlignment = AbsoluteAlignment.TopLeft) {
            BasicText(credit, Modifier.fillMaxWidth().padding(bottom = ShelfSpacing.compact),
                maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { targets = it.visibleArtists() },
                style = ThemeType.small.copy(color = th.quiet, fontSize = 12.5.sp))
            val density = LocalDensity.current
            Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
                for ((name, bounds) in targets) {
                    val area = with(density) {
                        Modifier.absolutePadding(left = bounds.left.toDp()).width(bounds.width.toDp()).fillMaxHeight()
                    }
                    val source = remember { MutableInteractionSource() }
                    Box(area.pressable(source, 0.97f).combinedClickable(source, StillRipple, role = Role.Button, onLongClick = hold) {
                        val artist = ui.library.now.artists.firstOrNull { it.name == name }
                        ui.push(Route.Artist.fromSong(name, t, artist))
                    }.semantics { contentDescription = name })
                }
            }
        }
    }
}

private fun TextLayoutResult.visibleArtists(): List<Pair<String, Rect>> = buildList {
    val credit = layoutInput.text.text
    val visibleEnd = getLineEnd(0, visibleEnd = true)
    var end = 0
    for (name in splitArtists(credit)) {
        val start = credit.indexOf(name, end)
        if (start >= visibleEnd) break
        end = start + name.length
        add(name to getPathForRange(start, minOf(end, visibleEnd)).getBounds())
    }
}
