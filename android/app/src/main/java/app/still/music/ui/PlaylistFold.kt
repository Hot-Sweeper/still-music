package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.util.lerp
import app.still.music.Toasts
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Keep the content at its measured size while its slot closes, including the space around it. */
internal fun Modifier.playlistFold(ui: Ui, id: String, tile: Boolean = false): Modifier {
    val fold = ui.playlistFolds[id] ?: return this
    return clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val fraction = fold.value
        val w = if (tile) (child.width * fraction).roundToInt() else child.width
        val h = (child.height * fraction).roundToInt()
        layout(w, h) { child.place((w - child.width) / 2, (h - child.height) / 2) }
    }.graphicsLayer {
        alpha = fold.value
        scaleX = lerp(0.94f, 1f, fold.value)
        scaleY = scaleX
    }
}

/** The host owns the animation so dismissing the sheet or scrolling the row away cannot cancel deletion. */
internal fun deletePlaylistWithUndo(ui: Ui, id: String, said: String, undo: String) {
    val folds = ui.playlistFolds
    if (id in folds) return
    val fold = Animatable(1f)
    folds[id] = fold
    ui.scope.launch {
        try {
            if (!ui.reduced) fold.animateTo(0f, tween(StillTokens.slideMs, easing = StillTokens.easeOutStrong))
            val lib = ui.library
            val removed = lib.deletePlaylist(id) ?: return@launch
            val tracks = lib.now.resolve(removed).mapNotNull { it.track }
            if (ui.stack().lastOrNull() == Route.Playlist(id)) ui.pop()
            Toasts.deleted(removed, tracks, said, undo) {
                lib.restorePlaylist(removed)
                if (!ui.reduced) {
                    folds[id] = fold
                    ui.scope.launch {
                        try {
                            fold.animateTo(1f, tween(StillTokens.peekEnterMs, easing = StillTokens.easeOutStrong))
                        } finally { folds.remove(id) }
                    }
                }
            }
        } finally { folds.remove(id) }
    }
}
