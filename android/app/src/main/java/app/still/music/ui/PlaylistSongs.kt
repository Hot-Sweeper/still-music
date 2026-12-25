package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.still.music.ListSort
import app.still.music.Playlist
import app.still.music.R
import app.still.music.Resolved
import app.still.music.Toasts
import app.still.music.Track
import app.still.music.uniqueKeys

/** A playlist position counts missing songs. Playback skips them, but counts repeated tracks. */
internal data class SongPosition(val key: String, val playlist: Playlist, val song: Resolved, val index: Int, val playIndex: Int)

internal class PlaylistSongs(
    val rows: List<SongPosition>,
    val reorder: ListReorder<SongPosition>,
    val move: (SongPosition, Int) -> Boolean,
)

@Composable
internal fun rememberSongReorder(id: String, state: LazyListState): ListReorder<SongPosition> {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val reorder = remember(state, id) { ListReorder<SongPosition>(state, scope, view) { it.key } }
    with(LocalDensity.current) {
        reorder.edgeZone = NowMath.EDGE_ZONE_DP.dp.toPx()
        reorder.edgeSpeed = NowMath.EDGE_SPEED_DP.dp.toPx()
        // Wide lists already start below Back. Upright lists run behind the entire bar.
        reorder.coverTop = if (LocalFrame.current.wide) 0f else (topRoom() + 52.dp).toPx()
        reorder.coverBottom = bottomRoom().toPx()
    }
    return reorder
}

@Composable
internal fun rememberPlaylistSongs(pl: Playlist, resolved: List<Resolved>, reorder: ListReorder<SongPosition>): PlaylistSongs {
    val ui = LocalUi.current
    val source = remember(pl, resolved) {
        val keys = uniqueKeys(resolved.map { "song:" + (it.item.trackId ?: it.item.raw.toString()) })
        var playable = 0
        resolved.mapIndexed { i, song -> SongPosition(keys[i], pl, song, i, if (song.track != null) playable++ else -1) }
    }
    val rows = reorder.local ?: source
    reorder.shown(rows, remember(rows) { listOf(rows.map { it.key }) })

    val moved = stringResource(R.string.song_moved)
    val undo = stringResource(R.string.undo)
    val lib = ui.library
    return PlaylistSongs(rows, reorder) { row, places ->
        val to = row.index + places
        val saved = lib.movePlaylistSong(row.playlist, row.index, to)
        if (saved != null) Toasts.show(moved, undo) { lib.movePlaylistSong(saved, to, row.index) }
        saved != null
    }
}

internal fun LazyListScope.playlistSongs(songs: PlaylistSongs, present: List<Track>) {
    val reorder = songs.reorder
    items(songs.rows, key = { it.key }) { row ->
        val held = row.key == reorder.lifted || row.key == reorder.settling
        val placement = remember { spring(StillTokens.stripSpring.dampingRatio, StillTokens.stripSpring.stiffness, IntOffset(1, 1)) }
        val slot = Modifier.animateItem(null, if (held || reducedMotion()) null else placement, null).zIndex(if (held) 1f else 0f)
        if (row.song.track == null) {
            androidx.compose.foundation.layout.Box(slot) { MissingRow(row.song.item) }
        } else {
            PlaylistSong(songs, row, present, if (held) slot.liftedSong(row.key, reorder) else slot)
        }
    }
}

@Composable
private fun Modifier.liftedSong(key: String, reorder: ListReorder<SongPosition>): Modifier {
    val colors = LocalStill.current.c
    val reduced = reducedMotion()
    val layer = graphicsLayer {
        translationY = reorder.offsetOf(key)
        val scale = if (reduced) 1f else 1f + NowMath.LIFT_SCALE * reorder.liftOf(key)
        scaleX = scale
        scaleY = scale
    }
    return colors.slotLiftedShadow.fold(layer) { mod, shadow ->
        mod.dropShadow(RowLift.shape) {
            radius = shadow.blur.dp.toPx()
            offset = Offset(shadow.x.dp.toPx(), shadow.y.dp.toPx())
            color = shadow.color
            alpha = reorder.liftOf(key)
        }
    }.drawBehind {
        val rect = RowPress.rect(size.width, size.height, density)
        drawRoundRect(colors.slotLifted, Offset(rect.left, rect.top), androidx.compose.ui.geometry.Size(rect.width, rect.height),
            rect.topLeftCornerRadius, alpha = reorder.liftOf(key))
    }
}

@Composable
private fun PlaylistSong(songs: PlaylistSongs, row: SongPosition, present: List<Track>, modifier: Modifier) {
    val ui = LocalUi.current
    val track = row.song.track ?: return
    val reorder = songs.reorder
    val menu by rememberUpdatedState { ui.menu = track }
    val move by rememberUpdatedState(songs.move)
    val hold = if (songs.rows.size < 2) null else reorder.holdModifier(
        row.key, onPick = { reorder.pick(row.key, scroll = false) },
        onDrop = { reorder.dropIt(immediate = true) { picked, places -> move(picked, places) } },
        onStill = { menu() }, verticalOnly = true,
    )
    val actions = buildList {
        if (row.index > 0) add(CustomAccessibilityAction(stringResource(R.string.move_up)) { move(row, -1) })
        if (row.index < songs.rows.lastIndex) add(CustomAccessibilityAction(stringResource(R.string.move_down)) { move(row, 1) })
    }
    SongRow(track, {
        ListSort.notePlayed(row.playlist.id)
        app.still.music.ShuffleMemory.mark(row.playlist.name, "playlist:${row.playlist.id}")
        ui.deck.play(present.ids(), row.playIndex, row.playlist.name)
    }, modifier, hold = hold, moveActions = actions)
}
