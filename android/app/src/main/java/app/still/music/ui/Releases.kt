package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.still.music.*
import app.still.music.R
import kotlinx.coroutines.*
import org.json.JSONObject

data class Release(val id: String?, val title: String, val artist: String, val source: String? = null,
                   val cover: String? = null, val sub: String = "") {
    val key get() = "${source.orEmpty()}:${id ?: "$title|$artist"}"
}

private fun JSONObject.word(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }

internal fun JSONObject.releases(field: String, artist: String): List<Release> {
    val list = optJSONArray(field) ?: return emptyList()
    return (0 until list.length()).mapNotNull { i ->
        val item = list.optJSONObject(i) ?: return@mapNotNull null
        Release(item.word("id") ?: return@mapNotNull null, item.word("title") ?: return@mapNotNull null,
            item.word("artist") ?: artist, item.word("source") ?: word("source"), item.word("cover"), item.optString("sub"))
    }.distinctBy { it.key }
}

internal data class ReleasePage(val album: Album, val versions: List<Release>)

// Keep source replies, not preview ids: the preview registry is bounded and a song may since have been kept.
internal class ReleaseCatalog(private val ui: Ui) {
    var menu by mutableStateOf<Release?>(null)
    var fetchAlbum: suspend (Release) -> JSONObject? = { r ->
        withContext(Dispatchers.IO) { Sources.album(r.id, r.title, r.artist, r.source) }
    }
    var fetchArtist: suspend (String) -> JSONObject? = { name ->
        withContext(Dispatchers.IO) { Sources.artist(null, name, background = true) }
    }
    private val cache = mutableStateMapOf<String, JSONObject>()
    private val loading = mutableMapOf<String, Deferred<JSONObject?>>()

    private suspend fun get(key: String, fetch: suspend () -> JSONObject?): JSONObject? {
        cache[key]?.let { return it }
        return loading.getOrPut(key) {
            ui.scope.async(start = CoroutineStart.LAZY) {
                try {
                    fetch()?.also {
                        if (cache.size >= 48) cache.remove(cache.keys.first())
                        cache[key] = it
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    loading.remove(key)
                }
            }
        }.await()
    }

    suspend fun artist(name: String) = get("artist:$name") { fetchArtist(name) }

    fun cached(r: Release) = cache["album:${r.key}"]

    suspend fun load(r: Release) = get("album:${r.key}") {
        fetchAlbum(r)?.takeIf { (it.optJSONArray("tracks")?.length() ?: 0) > 0 }
    }

    fun page(r: Release, data: JSONObject): ReleasePage? {
        val snap = ui.library.now
        val tracks = Sources.songsOf(data.optJSONArray("tracks"), null).mapNotNull { snap.track(Previews.idOf(it)) }
        if (tracks.isEmpty()) return null
        val title = data.word("title") ?: r.title
        val artist = data.word("artist") ?: r.artist
        return ReleasePage(Album("$title|$artist", title, artist, tracks), data.releases("versions", artist))
    }

    private var playRequest: Job? = null
    fun play(r: Release, enqueue: Boolean = false) {
        if (!enqueue) playRequest?.cancel()
        val job = ui.scope.launch {
            val a = load(r)?.let { page(r, it) }?.album
            val deck = ui.deck
            when {
                a == null -> Toasts.show(StillMusicApp.text(R.string.no_results))
                enqueue -> queueAll(deck, a.tracks, a.name, StillMusicApp.text(R.string.queued, a.name))
                deck.playingFrom(a.name, a.tracks) -> deck.toggle()
                else -> deck.playAll(a.tracks.ids(), 0, a.name)
            }
        }
        if (!enqueue) playRequest = job
    }
}

// Android queues carry the display name and current song, including queues handed off by Connect.
internal fun Deck.playingFrom(title: String, tracks: List<Track>) =
    title.isNotEmpty() && from == title && tracks.any { it.id == currentId }

@Composable
internal fun artistReleases(name: String): JSONObject? {
    val catalog = LocalUi.current.releases
    return produceState<JSONObject?>(null, name) {
        value = if (name.isBlank()) null else catalog.artist(name)
    }.value
}

internal fun LazyListScope.releaseShelf(label: String, list: List<Release>) {
    if (list.isEmpty()) return
    item {
        Column {
            SectionHeader(label)
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(list, key = { it.key }) { ReleaseTile(it) }
            }
        }
    }
}

private fun Ui.openRelease(r: Release) = push(Route.Album("${r.title}|${r.artist}", release = r))

@Composable
private fun ReleaseTile(r: Release) {
    val ui = LocalUi.current
    val catalog = ui.releases
    ShelfCard(r.title, r.sub.ifBlank { null }, onClick = { ui.openRelease(r) }, onLongClick = { catalog.menu = r }) { size ->
        Box(Modifier.size(size).testTag("release:${r.id}")) {
            val image = rememberCover("release:${r.key}", r.cover, size)
            if (image == null) GlyphTile(StillGlyph.Album, size, radius = Corners.TILE)
            else Image(image, null, Modifier.size(size).clip(rounded(Corners.TILE)), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun ReleaseMenuHost(ui: Ui) {
    val catalog = ui.releases
    val shown = catalog.menu
    val last = lastOf(shown)
    Sheet(open = shown != null, onDismiss = { catalog.menu = null }) {
        val r = last ?: return@Sheet
        val color = LocalStill.current.c.text
        val data = catalog.cached(r)
        fun done() { catalog.menu = null }
        MenuItem({ PlayMark(color, 18.dp) }, stringResource(R.string.play)) { done(); catalog.play(r) }
        MenuItem({ GlyphIcon(StillGlyph.AddToQueue, color) }, stringResource(R.string.add_queue)) { done(); catalog.play(r, true) }
        if (data != null) {
            val names = splitArtists(data.word("artist") ?: r.artist)
            for (name in names) {
                val label = if (names.size == 1) stringResource(R.string.go_artist) else name
                MenuItem({ GlyphIcon(StillGlyph.Artist, color) }, label) {
                    done()
                    val song = catalog.page(r, data)?.album?.tracks?.firstOrNull { name in it.artistNames }
                    val local = ui.library.now.artists.firstOrNull { it.name == name }
                    ui.push(if (song == null) Route.Artist(name) else Route.Artist.fromSong(name, song, local))
                }
            }
        }
        MenuItem({ GlyphIcon(StillGlyph.Album, color) }, stringResource(R.string.go_album)) { done(); ui.openRelease(r) }
    }
}
