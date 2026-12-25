package app.still.music

import app.still.kit.*
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** A song a music source found (the home's /api/web/search, or a plugin on this phone). */
data class WebSong(val id: String, val title: String, val artist: String, val album: String, val duration: Double, val cover: String?, val explicit: Boolean, val have: String?, val raw: JSONObject) {
    /** Some sources' covers come at any size: a small one for rows. */
    val smallCover get() = cover?.replace(Regex("=w\\d+-h\\d+[^&?#]*$"), "=w180-h180-l90-rj")
    /** The source's idPrefix: its songs are "<prefix>:<id>" in queues, kept songs keep the id under it. */
    val prefix: String get() = raw.optString("prefix").ifBlank { "yt" }
    /** The plugin that found it (its manifest id), when known. */
    val source: String? get() = raw.optString("source").ifBlank { null }
    companion object {
        fun from(o: JSONObject) = WebSong(o.optString("id"), o.optString("title"), o.optString("artist"), o.optString("album"),
            o.optDouble("duration", 0.0).takeIf { it.isFinite() } ?: 0.0, o.optString("cover").ifBlank { null }, o.optBoolean("explicit"), o.optString("have").ifBlank { null }.takeIf { !o.isNull("have") }, o)
    }
}

/**
 * Any song there is: a music source (Sources: the home's plugins, or a plugin
 * on this phone) finds it and, on a tap, keeps it in the library with its
 * cover, credits and lyrics (app.js getSong, getWanted, getAll). From there it
 * reaches every device like any other song.
 */
object Web {
    private val main = Handler(Looper.getMainLooper())
    /** What is being fetched right now, by key (a song id, or "want:" + match key). */
    val getting = mutableStateMapOf<String, Boolean>()

    /** Tests answer searches and see warm-ups without a home. */
    internal var searchHook: ((String) -> List<WebSong>)? = null
    internal var keepHook: ((WebSong) -> Track?)? = null
    internal var warmHook: ((String) -> Unit)? = null

    fun search(q: String): List<WebSong> = find(q).songs

    /** Search with the name of the source that answered (shown over the songs). Blocking. */
    fun find(q: String): Found {
        searchHook?.let { return Found(it(q), null) }
        if (!Sources.canFind) throw HomeError(0, "no source")
        return Sources.search(q)
    }

    // A second playlist or a Like can join a save that is already in flight.
    private class Save {
        val callbacks = mutableListOf<(Track?) -> Unit>()
        var like: ((Track?, Throwable?) -> Unit)? = null
    }
    private val waiting = mutableMapOf<String, Save>()

    /** Keeps a found song; calls back on the main thread with the track (null if it failed). */
    fun get(x: WebSong, done: (Track?) -> Unit) {
        // Source ids are unique only within their own plugin.
        val key = Previews.idOf(x)
        val mine = StillMusicApp.instance.library.now.byId[key]
        if (mine != null) { done(mine); return }
        request(x, key).callbacks += done
    }

    private fun request(x: WebSong, key: String): Save {
        waiting[key]?.let { return it }
        val save = Save()
        waiting[key] = save
        getting[key] = true
        // A save, taken at the tap under the song's preview id; it follows the kept song, or goes if keeping fails.
        val undo = Profile.saved(key)
        StillMusicApp.io {
            val keep = keepHook
            val r = runCatching { if (keep == null) Sources.keep(x) else keep(x) }.onFailure { android.util.Log.w("StillMusic", "keep ${x.id}", it) }
            main.post {
                getting.remove(key)
                r.getOrNull()?.let {
                    Previews.kept(key, it.id)
                    Profile.kept(key, it.id)
                } ?: undo?.invoke()
                waiting.remove(key)
                save.like?.invoke(r.getOrNull(), r.exceptionOrNull())
                save.callbacks.forEach { it(r.getOrNull()) }
            }
        }
        return save
    }

    /**
     * A missing song (from a playlist): the song that fits by app/match.js' strict rules, kept. The match found
     * ahead is used when there is one (MissingLookup), and what happened is noted for the row's line.
     */
    fun getWanted(item: PlaylistItem, done: (Track?) -> Unit) {
        val key = wantKey(item)
        if (getting[key] == true) { done(null); return }
        getting[key] = true
        val known = MissingLookup.known(item)
        StillMusicApp.io {
            var found: Pair<WebSong, String>? = null
            val r = runCatching { Sources.keepWanted(item, known) { x, where -> found = x to where } }.onFailure { android.util.Log.w("StillMusic", "wanted ${item.title}", it) }
            main.post {
                getting.remove(key)
                MissingLookup.afterGet(item, r.getOrNull(), found, r.exceptionOrNull())
                done(r.getOrNull())
            }
        }
    }

    /** Every missing song of a list, two at a time so the source stays quick. */
    fun getAll(items: List<PlaylistItem>, done: (got: Int) -> Unit) {
        if (items.isEmpty()) { done(0); return }
        val todo = ArrayDeque(items)
        var got = 0; var running = 0
        fun next() {
            val it = todo.removeFirstOrNull()
            if (it == null) { if (running == 0) done(got); return }
            running++
            getWanted(it) { t -> running--; if (t != null) got++; next() }
        }
        repeat(2) { next() }
    }

    fun wantKey(item: PlaylistItem) = "want:" + Match.key(item.title, item.artist)

    /** An album page's Get N songs while it runs: how many are done and how many came in, of [total]. */
    class Batch(val total: Int) {
        var done by mutableIntStateOf(0)
        var got by mutableIntStateOf(0)
    }
    /** Albums being got, by their page's key. */
    val batches = mutableStateMapOf<String, Batch>()
    /** Songs (preview ids) a Get could not keep: their row says so, a Get again tries them again. */
    val failed = mutableStateMapOf<String, Boolean>()

    /**
     * Every song of an album that is not in the library, kept as found (the source's own ids, no matching), two
     * at a time; one that fails is noted and never stops the rest. [done] gets how many came in.
     */
    fun getSongs(key: String, songs: List<WebSong>, done: (got: Int) -> Unit) {
        if (key in batches) return
        if (songs.isEmpty()) { done(0); return }
        val batch = Batch(songs.size)
        batches[key] = batch
        val todo = ArrayDeque(songs)
        var running = 0
        fun next() {
            val x = todo.removeFirstOrNull()
            if (x == null) { if (running == 0) { batches.remove(key); done(batch.got) }; return }
            running++
            val id = "${x.prefix}:${x.id}"
            failed.remove(id)
            get(x) { t ->
                running--
                batch.done++
                if (t != null) batch.got++ else failed[id] = true
                next()
            }
        }
        repeat(2) { next() }
    }

    /* ------------------------------------------------ listening before keeping */

    private val warmed = HashSet<String>()

    /** A finger lands on a found song: its source starts fetching it, so the tap plays at once (app.js warmFound). */
    fun warm(x: WebSong) {
        warmHook?.let { it(x.id); return }
        if (!synchronized(warmed) { warmed.add(x.prefix + ":" + x.id) }) return
        Sources.warm(x)
    }

    /** Tap on a found song: it plays at once, streamed while it arrives; the arrow keeps it (app.js playFound). */
    fun play(found: List<WebSong>, at: WebSong, deck: Deck, from: String? = null) {
        val ids = found.map { Previews.idOf(it) }
        val start = found.indexOf(at).coerceAtLeast(0)
        if (deck.currentId == ids[start]) return deck.toggle()
        deck.play(ids, start, from?.let { StillMusicApp.text(R.string.web_from, it) } ?: StillMusicApp.text(R.string.web_found))
    }

    /** A second tap can withdraw the like without cancelling a save shared with a playlist. */
    fun likePreview(t: Track, onlyOn: Boolean = false, save: Boolean = false, done: (Track?) -> Unit = {}) {
        val lib = StillMusicApp.instance.library
        val id = t.id
        val pending = id in lib.now.liked
        if (pending && !save) {
            if (!onlyOn) lib.pendingLike(t, false)
            return
        }
        lib.now.keptPreview(id)?.let { kept ->
            if (!(onlyOn || save) || !lib.isLiked(kept.id)) lib.toggleLike(kept.id)
            done(kept)
            return
        }
        val x = Previews.song(id) ?: return Toasts.previewSave(StillMusicApp.text(R.string.web_failed, t.title))
        if (save) Toasts.previewSave(StillMusicApp.text(R.string.web_saving, t.title))
        if (!pending) lib.pendingLike(t, true)
        request(x, id).like = { kept, error ->
            lib.finishPreviewLike(id, kept)
            val message = when {
                kept == null -> failure(t.title, error)
                save || !lib.isLiked(kept.id) -> StillMusicApp.text(R.string.web_got, t.title)
                else -> StillMusicApp.text(R.string.liked_saved, t.title)
            }
            Toasts.previewSave(message)
            done(kept)
        }
    }

    private fun failure(title: String, error: Throwable?): String {
        val reason = when {
            error is HomeError && error.status == 0 -> StillMusicApp.text(R.string.home_away)
            error != null && MissingLookup.adult(error) -> StillMusicApp.text(R.string.want_adult)
            else -> error?.message?.take(200)?.trim().orEmpty().ifBlank { StillMusicApp.text(R.string.web_no_source) }
        }
        return StillMusicApp.text(R.string.web_failed, title) + " " + reason
    }
}

/**
 * Songs from a music source that are only listened to, not kept: id
 * "<prefix>:<source id>" ("yt:<video id>"). They play while their source
 * fetches them (PreviewSource: the home's preview cache, or a plugin on this
 * phone) and stay out of the history and the library.
 */
object Previews {
    private val songs = LinkedHashMap<String, WebSong>()
    private val tracks = HashMap<String, Track>()
    /** Kept songs' ids are UUIDs and never hold a colon; a preview's is "<prefix>:<id>". */
    private val PREVIEW = Regex("^[a-z0-9]{2,8}:.+")

    fun isPreview(id: String?) = id != null && PREVIEW.matches(id)

    /** The kept song when the library has it, else a preview id. */
    fun idOf(x: WebSong): String {
        val id = "${x.prefix}:${x.id}"
        StillMusicApp.instance.library.now.keptPreview(id, x)?.let { return it.id }
        synchronized(songs) {
            songs[id] = x
            if (songs.size > 200) songs.keys.firstOrNull { it != id }?.let { songs.remove(it); tracks.remove(it) }
        }
        return id
    }

    /** Keep the returned id even when home matched a recording from another source. */
    internal fun kept(id: String, libraryId: String) = synchronized(songs) {
        songs[id]?.let { songs[id] = it.copy(have = libraryId) }
    }

    fun song(id: String): WebSong? = synchronized(songs) { songs[id] }

    /** A preview as a Track for the screens: title, artist, the source's cover. */
    fun track(id: String): Track? = synchronized(songs) {
        tracks[id] ?: songs[id]?.let { x ->
            Track(JSONObject().put("id", id).put("title", x.title).put("artist", x.artist).put("album", x.album)
                .put("duration", x.duration).put(x.prefix, x.id).put("art", x.cover?.replace(Regex("=w\\d+-h\\d+[^&?#]*$"), "=w544-h544-l90-rj") ?: ""))
                .also { tracks[id] = it }
        }
    }

    /** After a restart the queue brings its previews back from what it saved. */
    fun remember(id: String, title: String, artist: String, cover: String?, album: String = "", duration: Double = 0.0, source: String? = null, via: String? = null) {
        synchronized(songs) {
            if (songs.containsKey(id)) return
            val prefix = id.substringBefore(':')
            val sid = id.substringAfter(':')
            songs[id] = WebSong(sid, title, artist, album, duration, cover, false, null,
                JSONObject().put("id", sid).put("title", title).put("artist", artist).put("album", album).put("duration", duration).put("cover", cover ?: "")
                    .put("prefix", prefix).apply { source?.let { put("source", it) }; via?.let { put("via", it) } })
        }
    }

    /** The home's preview of a song, while it arrives (Range works). */
    fun streamUrl(id: String) = "${Sync.base}/api/web/stream/${Home.enc(id.substringAfter(':'))}?t=${Home.enc(Sync.token.orEmpty())}"
}
