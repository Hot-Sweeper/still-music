package app.still.music.ui

import app.still.kit.*
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Previews
import app.still.music.R
import app.still.music.Sources
import app.still.music.Track
import app.still.music.Web
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The tiles' corners. */
private val TILE_CORNERS = 20.dp
/** The text colour at this much is a tile's ground on the sheet. */
private const val TILE_FILL = 0.09f

/** One sheet for a song, with actions for either a list or the song already playing. */
@Composable
internal fun SongMenu(ui: Ui, t: Track, fromPlayer: Boolean, edit: () -> Unit, pick: () -> Unit) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val lib = ui.library
    val res = LocalContext.current.resources
    fun done() { ui.menu = null }

    val preview = remember(t) { if (t.preview) Previews.song(t.id) else null }
    fun save() {
        Web.likePreview(t, save = true) { r -> feel?.play(if (r != null) Tap.Confirm else Tap.Reject) }
        done()
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SongCover(t, 44.dp, radius = Corners.ROW)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = ThemeType.label.copy(color = th.c.text, fontSize = 16.sp))
            BasicText(t.artist.ifBlank { stringResource(R.string.unknown_artist) },
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
        }
    }

    val radio = if (fromPlayer) radioFrom(ui, t) else null
    // Freeze the actions on dismissal so the remaining tiles don't widen as Less like this leaves.
    val offered = lessLikeThis(t)
    val actions = lastOf(ui.menu?.let { offered to ui.playFromShelf })
    val less = actions?.first
    val canKeep = !t.preview || preview != null

    if (!fromPlayer || canKeep || radio != null || less != null) Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(IntrinsicSize.Min).testTag("playerMenuTiles"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!fromPlayer) {
            Tile(stringResource(R.string.next_tile), stringResource(R.string.play_next), { GlyphIcon(StillGlyph.PlayNext, th.c.text) }) {
                queueSong(ui.deck, t, next = true, res); done()
            }
            Tile(stringResource(R.string.queue_tile), stringResource(R.string.add_queue), { GlyphIcon(StillGlyph.AddToQueue, th.c.text) }) {
                queueSong(ui.deck, t, next = false, res); done()
            }
        }
        if (canKeep) Tile(stringResource(R.string.playlist), stringResource(R.string.add_to), { GlyphIcon(StillGlyph.Playlist, th.c.text) }, onClick = pick)
        if (fromPlayer) {
            if (preview != null) Tile(stringResource(R.string.save), stringResource(R.string.get_song), { GlyphIcon(StillGlyph.Get, th.c.text) }, onClick = ::save)
            if (radio != null) Tile(stringResource(R.string.radio), stringResource(R.string.start_radio), { GlyphIcon(StillGlyph.Radio, th.c.text) }) { radio(); done() }
            if (!t.preview) stringResource(R.string.song_settings).let { label ->
                Tile(label, label, { GlyphIcon(StillGlyph.Equalizer, th.c.text) }) { done(); SoundSheet.open(t.id) }
            }
            if (less != null) stringResource(R.string.less_like_this).let { label ->
                Tile(label, label, { StillIcon(StillGlyph.LessLikeThis, th.c.text) }) { less(); done() }
            }
        } else if (canKeep) {
            val liked = lib.isLiked(t.id)
            val gem = rememberGemPlay(t.id, lib, "menu")
            Tile(stringResource(if (liked) R.string.liked_tile else R.string.like_tile), stringResource(if (liked) R.string.unlike else R.string.like), {
                GemGlyph(liked, th.c.text, 22.dp, gem, Modifier.gemRing(gem, th.c.text, box = 30.dp))
            }, gem = gem) {
                if (!t.preview) lib.toggleLike(t.id)
                else Web.likePreview(t) { kept ->
                    feel?.play(if (kept != null) Tap.Confirm else Tap.Reject)
                }
            }
        }
    }

    actions?.second?.let { start ->
        MenuItem({ PlayMark(th.c.text, 18.dp) }, stringResource(R.string.play), press = MenuPillPress) {
            done()
            start()
        }
    }
    if (t.artistNames.isNotEmpty()) ArtistChips(ui, t) { done() }
    // Now Playing: under the artists, the song's album (a found song's too, when its source names it). December 2026,
    // from the big player there was no way to the album but through the artist. Rows' menus stay without it.
    val album = if (fromPlayer) remember(t, preview) { ui.albumOf(t, preview) } else null
    if (album != null) {
        MenuItem({ GlyphIcon(StillGlyph.Album, th.c.text) }, stringResource(R.string.go_album), press = MenuPillPress) { done(); ui.open(album) }
    }
    // While Speed and reverb in the player is on, the row can be put away and brought back from here. The label says
    // what a tap does; the speed and the reverb play on either way.
    // Away while another device plays, as the row is (app.js speedItem).
    if (fromPlayer && app.still.music.Speed.shown && app.still.music.Connect.remote == null) {
        val hidden = app.still.music.Speed.hidden
        MenuItem({ GlyphIcon(StillGlyph.Clock, th.c.text) }, stringResource(if (hidden) R.string.speed_show else R.string.speed_hide), press = MenuPillPress) {
            done(); app.still.music.Speed.useHidden(!hidden)
        }
    }
    if (t.preview && (fromPlayer || (preview == null && less == null))) return
    MenuSeparator()
    if (!fromPlayer) {
        if (preview != null) MenuItem({ GlyphIcon(StillGlyph.Get, th.c.text) }, stringResource(R.string.get_song), press = MenuPillPress, onClick = ::save)
        if (less != null) MenuItem({ StillIcon(StillGlyph.LessLikeThis, th.c.text) }, stringResource(R.string.less_like_this), press = MenuPillPress) {
            less(); done()
        }
    }
    if (t.canEditDetails && t.id in lib.now.byId) {
        MenuItem({ GlyphIcon(StillGlyph.Edit, th.c.text) }, stringResource(R.string.edit_details), press = MenuPillPress, onClick = edit)
    }
    if (!t.preview) ArchiveDeleteItems(ui, t, MenuPillPress) { done() }
}

// As on desktop, ask the chosen sources for portraits in one batch. Keep the artist page's
// picture in place while they arrive, or when offline or a source has no picture.
private val portraits = LruCache<String, String>(600)
private val portraitSize = Regex("=w[0-9]+-h[0-9]+(?=-l90-rj$|$)")

@Composable
private fun ArtistChips(ui: Ui, song: Track, done: () -> Unit) {
    val th = LocalStill.current
    val names = song.artistNames
    val faces by produceState(remember(names) { names.associateWith { portraits.get(it) } }, names) {
        val missing = names.filter { portraits.get(it) == null }.take(16)
        if (missing.isNotEmpty()) {
            val found = withContext(Dispatchers.IO) { runCatching { Sources.faces(missing) }.getOrNull() }
            found?.forEachIndexed { i, face ->
                val url = face?.optString("image").orEmpty()
                if (url.startsWith("https://")) portraits.put(missing[i], url.replace(portraitSize, "=w160-h160"))
            }
        }
        value = names.associateWith { portraits.get(it) }
    }
    Row(Modifier.fillMaxWidth().testTag("songArtists").horizontalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (name in names) {
            val artist = ui.library.now.artists.firstOrNull { it.name == name }
            val source = remember { MutableInteractionSource() }
            Column(
                Modifier.widthIn(min = 80.dp, max = 156.dp)
                    .pressable(source, if (reducedMotion()) 1f else StillTokens.pressScale)
                    .clip(rounded(TILE_CORNERS))
                    .clickable(source, StillRipple, role = Role.Button, onClickLabel = stringResource(R.string.go_artist)) {
                        done()
                        ui.open(Route.Artist.fromSong(name, song, artist))
                    }.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val face = faces[name]?.let { rememberCover("portrait:$it", it, 48.dp) }
                if (face != null) Image(face, null, Modifier.size(48.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                else SongCover(artist?.cover ?: song, 48.dp, Modifier.clearAndSetSemantics { }, shape = CircleShape)
                Spacer(Modifier.height(6.dp))
                BasicText(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.small.copy(color = th.c.text, fontSize = 13.sp, fontWeight = FontWeight(540)))
            }
        }
    }
}

/** The thin line between a menu's parts. */
@Composable
internal fun MenuSeparator() {
    val th = LocalStill.current
    Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp).height(1.dp).background(th.c.text.copy(alpha = 0.07f)))
}

/** An icon over a short word, as wide as its neighbours; [say] is what TalkBack calls it. */
@Composable
private fun RowScope.Tile(label: String, say: String, glyph: @Composable () -> Unit, gem: GemPlay? = null, onClick: () -> Unit) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    if (gem != null) GemPress(gem, source)
    val tile = Modifier.weight(1f).fillMaxHeight()
    Column(
        (if (gem != null || reducedMotion()) tile else tile.pressable(source, StillTokens.pressScale))
            .clip(rounded(TILE_CORNERS)).background(th.c.text.copy(alpha = TILE_FILL))
            .clickable(source, StillRipple, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = say }
            .padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { glyph() }
        Spacer(Modifier.height(8.dp))
        BasicText(label, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = ThemeType.small.copy(color = th.c.text, fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight(540), textAlign = TextAlign.Center))
    }
}
