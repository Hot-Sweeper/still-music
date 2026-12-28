// The goosebumps star and the list a page plays from (docs/shuffle-memory.md, ShuffleMemory.kt).
package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.still.music.R
import app.still.music.ShuffleMemory
import kotlinx.coroutines.launch

/**
 * The list the page shows, by the desktop's keys (`playlist:<id>`, `album:<album>|<artist>`, `artist:<name>`,
 * `liked`, `all`), null for any other page. Whatever plays from the page plays as that list, so its shuffle goes
 * on with the round the other devices began.
 */
val LocalListKey = staticCompositionLocalOf<String?> { null }

/** The key of the list a route shows (see [LocalListKey]). */
internal fun listKeyOf(r: Route): String? = when (r) {
    is Route.Playlist -> "playlist:${r.id}"
    is Route.Album -> if (r.release == null && r.web == null && r.seed == null) "album:${r.albumKey}" else null
    is Route.Artist -> if (r.sourceId == null) "artist:${r.name}" else null
    Route.Liked -> "liked"
    Route.AllSongs -> "all"
    else -> null
}

/**
 * The goosebumps star (Settings, Playback, Goosebumps button): beside the gem in the mini player and Now Playing,
 * the gem's size, press and motion. A press keeps the moment, the song that played before and the one playing now,
 * which shuffle and autoplay play together again; pressed again, the moment is taken back. While
 * another device plays, the pair is the one in its queue (as on the desktop).
 */
@Composable
fun StarButton(ui: Ui, color: Color, modifier: Modifier = Modifier, size: Dp = 48.dp, icon: Dp = 26.dp, where: String = "now playing") {
    if (!starShown(ui)) return
    // Read so the star follows a moment kept anywhere, and the song before changing.
    @Suppress("UNUSED_VARIABLE") val version = ShuffleMemory.version
    val m = ShuffleMemory.moment(ui.deck.currentId, ui.library.now, there = ui.deck.playingOn != null, beforeThere = ui.deck.previousId)
    val on = m != null && ShuffleMemory.isOn(m.key)
    val reduced = reducedMotion()
    val play = remember(m?.key, reduced) { GemPlay() }
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    GemPress(play, source)
    val label = stringResource(R.string.goosebumps)
    Box(
        modifier.size(size).gemRing(play, color).clip(CircleShape)
            .clickable(source, StillRipple, enabled = m != null, role = Role.Button, tap = if (on) Tap.Off else Tap.On) {
                val moment = m ?: return@clickable
                val keep = !ShuffleMemory.isOn(moment.key)
                ShuffleMemory.toggle(moment)
                if (!reduced) scope.launch { play.play(keep) }
            }
            .semantics { contentDescription = label; selected = on }
            .testTag("star:$where"),
        contentAlignment = Alignment.Center,
    ) { StarGlyph(on, if (m == null) color.copy(alpha = 0.35f) else color, icon, play) }
}

/**
 * Whether the star is there: the setting is on and the song is in the library (a song only
 * listened to has no moment to keep). The mini player leaves it room to be pressed.
 */
fun starShown(ui: Ui): Boolean = ShuffleMemory.button && !listenOnly(ui.library.now, ui.deck.currentId)

/** The star itself, filled when the moment is kept, moving as [play] says (read in its layer, never composed). */
@Composable
fun StarGlyph(on: Boolean, color: Color, size: Dp, play: GemPlay, modifier: Modifier = Modifier) {
    GlyphIcon(if (on) StillGlyph.StarFilled else StillGlyph.Star, color, size, modifier.graphicsLayer {
        val frame = play.frame()
        scaleX = frame.scaleX
        scaleY = frame.scale
        rotationZ = frame.rotationZ
    })
}
