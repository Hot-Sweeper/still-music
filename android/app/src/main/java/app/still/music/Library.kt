package app.still.music

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Collator
import java.text.Normalizer

// app/app.js splitArtists, for display only. In particular every & separates names, but "and" does not.
// JS whitespace includes nonbreaking spaces and the byte order mark, unlike the JVM's default regex.
private const val SPACE = """[\p{Z}\t-\r\uFEFF]"""
// x, feat., ft. or with. Match ASCII case as in JS /i (Kotlin IGNORE_CASE also accepts "wıth").
private const val JOIN_WORD = """[xX]|[fF](?:[eE][aA])?[tT]\.?|[wW][iI][tT][hH]"""
private val artistJoin = Regex("""$SPACE*(?:,|&|$SPACE(?:$JOIN_WORD)$SPACE)$SPACE*""")

internal fun splitArtists(credit: String): List<String> = credit.split(artistJoin)
    .map { it.trim { c -> c in '\t'..'\r' || Character.isSpaceChar(c) || c == '\uFEFF' } }
    .filter { it.isNotEmpty() }

/**
 * A song as home describes it (server/home.mjs publicTrack). The raw JSON is
 * kept whole, so fields this app does not read (what the computer heard:
 * vectors, edges) survive untouched.
 */
@Immutable
class Track(val raw: JSONObject) {
    val id: String = raw.optString("id")
    val file: String = raw.optString("file")
    val title: String = raw.optString("title").ifBlank { file.substringBeforeLast('.').ifBlank { "Unknown" } }
    val artist: String = raw.optString("artist")
    /** One entry per artist, even if a name is repeated in a credit. Keep [artist] intact for song labels and matching. */
    val artistNames by lazy { splitArtists(artist).distinct() }
    val album: String = raw.optString("album")
    val format: String = raw.optString("format")
    val quality: String = raw.optString("quality")
    val size: Long = raw.optLong("size")
    val added: Long = raw.optLong("added")
    val hasCover: Boolean = raw.optBoolean("hasCover")
    /** Seconds; 0 when nobody has measured it yet. */
    val duration: Double = raw.optDouble("duration", 0.0).takeIf { it.isFinite() } ?: 0.0
    /** Loudness in dB, measured on the computer (app/chain.js); null when not yet. */
    val loud: Double? = if (raw.has("loud") && !raw.isNull("loud")) raw.optDouble("loud").takeIf { it.isFinite() } else null
    /** Absolute peak from home, unlike the waveform below which is relative to its own maximum. */
    val peakDb: Double? = raw.optDouble("peakDb").takeIf { it.isFinite() }
    /** The song's loudness over time, for a cover drawn from its own waveform. */
    val peaks: FloatArray? by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.optJSONArray("peaks")?.let { a -> FloatArray(a.length()) { a.optDouble(it).toFloat() } } }
    val yt: String? = raw.optString("yt").ifBlank { null }
    /** A song from a music source only listened to, not kept (Previews). */
    val preview: Boolean = Previews.isPreview(id)
    /** Kept source songs carry their original id under the plugin's prefix. */
    val canEditDetails: Boolean get() {
        fun has(key: String) = key.isNotBlank() && !raw.isNull(key) && raw.optString(key).isNotBlank()
        return !preview && !has("sid") && !has("yt") && !has(raw.optString("prefix")) &&
            !Sync.sourcePrefixes.any(::has) && app.still.music.plugins.PluginHost.all.none { has(it.prefix) } &&
            !OwnSongs.has(id)
    }
    /** A preview's cover comes from its source. */
    val art: String? = raw.optString("art").ifBlank { null }
    /** The song's own sound (SongSound.kt): balance, width, blend ears, swap, volume; null when never set. */
    val adjust: Adjust? by lazy(LazyThreadSafetyMode.PUBLICATION) { Adjust.from(raw.optJSONObject("adjust")) }
    /** Local copy name in the mirror: <id>.<ext>. */
    val ext: String = file.substringAfterLast('.', "").lowercase().takeIf { it.matches(EXT) } ?: "bin"
    override fun equals(other: Any?) = other is Track && other.id == id && other.raw === raw
    override fun hashCode() = id.hashCode()
    private companion object { val EXT = Regex("[a-z0-9]{1,5}") }
}

data class PlaylistItem(val title: String, val artist: String, val album: String, val seconds: Double, val trackId: String?, val raw: JSONObject) {
    companion object {
        fun of(t: Track) = JSONObject().put("title", t.title).put("artist", t.artist).put("album", t.album)
            .put("seconds", t.duration).put("trackId", t.id).let(::from)
        fun from(o: JSONObject) = PlaylistItem(o.optString("title"), o.optString("artist"), o.optString("album"),
            o.optDouble("seconds", 0.0).takeIf { it.isFinite() } ?: 0.0, o.optString("trackId").ifBlank { null }, o)
    }
}

/** One recording: a list's song and a library song within 12 s of each other, or either length unknown (app.js sameLength). */
fun sameLength(item: PlaylistItem, t: Track) = item.seconds <= 0 || t.duration <= 0 || Math.abs(item.seconds - t.duration) <= 12

@Immutable
class Playlist(val raw: JSONObject) {
    val id: String = raw.optString("id")
    val name: String = raw.optString("name").ifBlank { "Playlist" }
    val source: String = raw.optString("source")
    val created: Long = raw.optLong("created")
    val updated: Long = raw.optLong("updated")
    val pushed: Long = raw.optLong("pushed")
    /** Home keeps this list's own picture (an import's, Peak Library's): GET /api/playlists/<id>/cover. */
    val hasCover: Boolean = raw.optBoolean("hasCover")
    val items: List<PlaylistItem> = raw.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(PlaylistItem::from) } }.orEmpty()

    /** The links this list came from, as `imports` keeps them ("Spotify:<id>"). */
    val importedFrom: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        raw.optJSONArray("imports")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("ref")?.ifBlank { null } }.toSet() }.orEmpty()
    }

    /** A shallow copy for changing metadata or replacing the items array. The items stay read-only. */
    internal fun copyFields() = JSONObject().also { copy -> raw.keys().forEach { copy.put(it, raw.get(it)) } }
}

/** A playlist row: the item and the song it is in this library, or null (missing, "Wanted"). */
data class Resolved(val item: PlaylistItem, val track: Track?)

data class Album(val key: String, val name: String, val artist: String, val tracks: List<Track>)
data class Artist(val name: String, val tracks: List<Track>) {
    /** The same round picture in the artist list, on the page and in song menus. */
    val cover: Track get() = tracks.firstOrNull { it.hasCover } ?: tracks.first()
    /** The name folded for search. */
    val folded: String by lazy { Snapshot.fold(name) }
}

/**
 * Keys for a lazy list that stay unique when two items share an id: a repeat
 * gets "#2", "#3". A lazy list throws on a repeated key, and one such row would
 * take its whole page (the Library tab) down with it.
 */
fun uniqueKeys(ids: List<String>): List<String> {
    val used = HashSet<String>(ids.size * 2)
    return ids.map { id -> var k = id; var n = 1; while (!used.add(k)) k = "$id#${++n}"; k }
}

/** A song by id: one in the library, a preview from search, or one another device plays that is not here yet (Connect). */
fun Snapshot.track(id: String?): Track? = id?.let { byId[it] ?: Previews.track(it) ?: Connect.trackOf(it) }

/** Everything the screens show, as one consistent picture. */
@Immutable
data class Snapshot(
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val likes: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val mixes: List<Mix> = emptyList(),
    /** Songs tucked away (DESIGN.md, Archive): kept, synced and mirrored, but out of the library, home, mixes and search. */
    val archived: Set<String> = emptySet(),
    /** Visible at the tap, but never written to disk or sent to home under a source id. */
    val pendingLikes: List<Track> = emptyList(),
) {
    /*
     * What is worked out from the songs, playlists and archive is shared by every snapshot with the same ones
     * (a copy with new mixes, likes or history keeps them), so a small change never redoes it on the main thread.
     */
    private val d: Derived = Derived.of(tracks, playlists, archived)
    /** Every kept song (sync, mirror, playback, playlists and Liked songs use these)... */
    val byId: Map<String, Track> get() = d.byId
    /** ...and the ones the library shows: every song but the archived ones (app.js S.every and S.tracks). */
    val shown: List<Track> get() = d.shown
    /** Median and crest for playback and crossfades, ready before the first song. */
    val levelReference: Leveling.Reference get() = d.levelReference
    val liked: Set<String> = likes.toMutableSet().apply { pendingLikes.mapTo(this) { it.id } }
    /** A player can keep streaming the original preview after the library copy arrives. */
    fun keptPreview(id: String, source: WebSong? = null): Track? {
        if (':' !in id || !Previews.isPreview(id)) return null
        return (source ?: Previews.song(id))?.have?.let(byId::get)
            ?: d.fromSource(id.substringBefore(':'), id.substringAfter(':'))
    }
    /** Each shown song's title, artist and album folded for search (lower case, no accents), and its folded title. */
    val searchText: List<Pair<String, String>> get() = d.searchText
    fun resolve(pl: Playlist): List<Resolved> = d.resolve(pl)
    /** The songs in your playlists: not liked and long not heard, they are old gems to Still's picks (SoundSpace.kindOf). */
    val listed: Set<String> get() = d.listed
    fun likedTracks() = pendingLikes + likes.mapNotNull(byId::get)
    fun recentlyPlayed() = history.filter { it !in archived }.mapNotNull(byId::get)
    fun newest() = shown.sortedByDescending { it.added }
    fun isArchived(id: String) = id in archived
    fun archivedTracks() = tracks.filter { it.id in archived }
    val albums: List<Album> get() = d.albums
    val artists: List<Artist> get() = d.artists

    /** A preview or archived song can link to artists who have other songs in this library. */
    fun linkedArtists(track: Track): List<String> {
        if (byId[track.id] === track && !isArchived(track.id)) return track.artistNames
        return track.artistNames.filter { name -> artists.any { it.name == name } }
    }

    /** Every song of every imported playlist that is not in the library, once. */
    val missing: List<PlaylistItem> get() = d.missing

    private class Derived(
        val tracks: List<Track>, val playlists: List<Playlist>, val archived: Set<String>,
        val levelReference: Leveling.Reference,
    ) {
        val byId: Map<String, Track> by lazy { tracks.associateBy { it.id } }
        val shown: List<Track> by lazy { if (archived.isEmpty()) tracks else tracks.filter { it.id !in archived } }
        val searchText: List<Pair<String, String>> by lazy { shown.map { fold("${it.title} ${it.artist} ${it.album}") to fold(it.title) } }
        private val sources = java.util.concurrent.ConcurrentHashMap<String, Map<String, Track>>()
        fun fromSource(prefix: String, id: String): Track? = sources.computeIfAbsent(prefix) {
            buildMap {
                for (track in tracks) {
                    val sourceId = track.raw.optString(prefix)
                    if (sourceId.isNotBlank()) putIfAbsent(sourceId, track)
                }
            }
        }[id]
        private val index by lazy { Match.index(tracks) }
        private val resolved = java.util.Collections.synchronizedMap(java.util.IdentityHashMap<Playlist, List<Resolved>>())
        /** A list's song and a library song are one recording only at about the same length (12 s, as SongMatch allows):
         *  a source's 11 s cut of a 2:15 song leaves the list's song missing (December 2026; app.js sameLength). */
        val listed: Set<String> by lazy { playlists.flatMapTo(HashSet()) { pl -> resolve(pl).mapNotNull { it.track?.id } } }
        fun resolve(pl: Playlist): List<Resolved> = resolved[pl] ?: pl.items.map { item ->
            Resolved(item, sequenceOf({ item.trackId?.let(byId::get) }, { Match.find(item, index) }).map { it() }.firstOrNull { it != null && sameLength(item, it) })
        }.also { resolved[pl] = it }
        val albums: List<Album> by lazy {
            shown.filter { it.album.isNotBlank() }.groupBy { "${it.album}|${it.artist}" }
                .map { (k, ts) -> Album(k, ts[0].album, ts[0].artist, ts) }
                .sortedBy { collator.getCollationKey(it.name) }
        }
        val artists: List<Artist> by lazy {
            val byArtist = mutableMapOf<String, MutableList<Track>>()
            for (track in shown) for (name in track.artistNames.ifEmpty { listOf("") }) {
                byArtist.getOrPut(name) { mutableListOf() }.add(track)
            }
            byArtist.map { (name, tracks) -> Artist(name, tracks) }.sortedBy { collator.getCollationKey(it.name) }
        }
        val missing: List<PlaylistItem> by lazy {
            val seen = LinkedHashMap<String, PlaylistItem>()
            for (pl in playlists) for (r in resolve(pl)) if (r.track == null) seen.putIfAbsent(Match.key(r.item.title, r.item.artist), r.item)
            seen.values.toList()
        }
        companion object {
            @Volatile private var last: Derived? = null
            fun of(tracks: List<Track>, playlists: List<Playlist>, archived: Set<String>): Derived {
                val sameSongs = last?.takeIf { it.tracks === tracks }
                if (sameSongs != null && sameSongs.playlists === playlists && sameSongs.archived === archived) return sameSongs
                val levels = sameSongs?.levelReference ?: Leveling.reference(tracks)
                return Derived(tracks, playlists, archived, levels).also { last = it }
            }
        }
    }

    /** The slow parts, worked out ahead off the main thread (each is computed once, whoever asks first). */
    fun warm() { byId; shown; albums; artists; searchText; artists.forEach { it.folded }; missing; playlists.forEach { resolve(it) } }

    companion object {
        private val collator: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        private val marks = Regex("\\p{M}+")
        /** Lower case without accents, for search. */
        fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD).replace(marks, "")
    }
}

/**
 * The library on this phone: songs, playlists and likes from home, plus what
 * only this phone knows (what it played). Kept in files/library.json and
 * changed only on the main thread, so every screen sees one picture.
 */
/** Every visible gem plays the change. Only a touch on this phone gets a haptic tick. */
data class LikeMoment(val id: String, val on: Boolean, val remote: Boolean = false)

class Library(private val dir: File, private val prefs: SharedPreferences?) {
    private val state = mutableStateOf(Snapshot())
    /** Open until the library on disk is read: whoever asks before then waits for it, so nobody sees an empty library. */
    private val loaded = java.util.concurrent.CountDownLatch(1)
    var now: Snapshot
        get() { if (loaded.count > 0) loaded.await(); return state.value }
        private set(v) { state.value = v }

    /** Reads the library on its own thread while the app starts; `after` runs there once it is read. */
    fun loadInBackground(after: () -> Unit = {}) {
        Thread({
            val read = try { Perf.time("library.load") { load() } } catch (e: Exception) { android.util.Log.w("StillMusic", "library", e); false } finally { loaded.countDown() }
            // Nothing on disk yet (first start, tests): nothing to work out; the first sync does it.
            if (read) runCatching(after).onFailure { android.util.Log.w("StillMusic", "after load", it) }
        }, "library").apply { priority = Thread.MAX_PRIORITY }.start()
    }

    private val file get() = File(dir, "library.json")

    /** Reads files/library.json; false when there is none. */
    fun load(): Boolean {
        val j = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return false.also { loaded.countDown() }
        fun arr(k: String) = j.optJSONArray(k) ?: JSONArray()
        val edits = detailLog()
        val tracks = arr("tracks").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { raw -> Track(withDetails(raw, edits)) } } }
        val lists = arr("playlists").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::Playlist) } }
        val likes = arr("likes").let { a -> (0 until a.length()).map { a.optString(it) } }
        val history = arr("history").let { a -> (0 until a.length()).map { a.optString(it) } }
        val archived = arr("archived").let { a -> (0 until a.length()).map { a.optString(it) } }.toSet()
        // A playlist deleted just before the app was closed (its undo window cut short) stays deleted.
        val dead = deadLists()
        now = Snapshot(sortTracks(tracks), sortLists(lists.filter { !dead.has(it.id) }), likes, history, archived = archived)
        SongSound.index(tracks)
        loaded.countDown()
        return true
    }

    /** Replaces the picture and keeps it (written off the main thread). */
    fun set(next: Snapshot) {
        loaded.countDown()
        val before = state.value
        now = next
        // The player reads each song's sound from SongSound, on its own thread.
        if (next.tracks !== before.tracks) SongSound.index(next.tracks)
        val copy = next
        StillMusicApp.io { copy.warm() }
        // Written once changes settle (a song start, a like): the whole library is big, and one write covers a burst.
        pending = copy
        saver.removeCallbacks(saveLater); saver.postDelayed(saveLater, 800)
        listeners.forEach { runCatching(it) }
    }

    fun edit(block: (Snapshot) -> Snapshot) = set(block(now))

    /** Whoever must follow the library outside the screens (the media notification's gem and cover): told after every change. */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }

    @Volatile private var pending: Snapshot? = null
    private val saver by lazy { android.os.Handler(android.os.HandlerThread("library-save").apply { priority = Thread.MIN_PRIORITY; start() }.looper) }
    private val saveLater = Runnable { pending?.let { pending = null; save(it) } }

    /** Written now rather than once changes settle: an undo must be on disk before the app can be closed. */
    private fun saveNow() { saver.removeCallbacks(saveLater); saver.post(saveLater) }

    @Synchronized
    private fun save(s: Snapshot) {
        val j = JSONObject()
            .put("tracks", JSONArray().apply { s.tracks.forEach { put(it.raw) } })
            .put("playlists", JSONArray().apply { s.playlists.forEach { put(it.raw) } })
            .put("likes", JSONArray(s.likes))
            .put("history", JSONArray(s.history))
            .put("archived", JSONArray(s.archived.toList()))
        val tmp = File(dir, "library.json.tmp")
        tmp.writeText(j.toString())
        tmp.renameTo(file)
    }

    fun withTracks(tracks: List<Track>) = now.copy(tracks = sortTracks(tracks))
    fun withLists(lists: List<Playlist>) = now.copy(playlists = sortLists(lists))

    /* ------------------------------------------------------------ likes */

    fun isLiked(id: String): Boolean {
        val s = now
        return id in s.liked || s.keptPreview(id)?.id in s.liked
    }

    /** Local actions and changes from home share a timeline on all visible gems (ui/Gem.kt). */
    val likeMoments = kotlinx.coroutines.flow.MutableSharedFlow<LikeMoment>(extraBufferCapacity = 64)

    internal fun pendingLike(t: Track, on: Boolean) {
        edit { s -> s.copy(pendingLikes = if (on) listOf(t) + s.pendingLikes else s.pendingLikes.filterNot { it.id == t.id }) }
        likeMoments.tryEmit(LikeMoment(t.id, on))
    }

    /** Move the provisional like in one update. The preview has already played the gem motion. */
    internal fun finishPreviewLike(id: String, kept: Track?) {
        val s = now
        if (s.pendingLikes.none { it.id == id }) return // unliked while saving
        val add = kept != null && kept.id !in s.liked
        set(s.copy(pendingLikes = s.pendingLikes.filterNot { it.id == id },
            likes = if (add) listOf(kept.id) + s.likes else s.likes))
        if (kept == null) likeMoments.tryEmit(LikeMoment(id, false))
        else if (add) sendLike(kept.id, true)
    }

    fun toggleLike(id: String) {
        val on = !isLiked(id)
        edit { it.copy(likes = if (on) listOf(id) + it.likes else it.likes - id) }
        likeMoments.tryEmit(LikeMoment(id, on))
        sendLike(id, on)
    }

    private var lastLikeAt = 0L

    private fun sendLike(id: String, on: Boolean) {
        // Home accepts strictly newer edits. Keep even two taps in one millisecond in order.
        val log = likeLog()
        lastLikeAt = maxOf(Profile.clock(), lastLikeAt + 1, (log.optJSONObject(id)?.optLong("at") ?: 0L) + 1)
        log.put(id, JSONObject().put("on", on).put("at", lastLikeAt))
        setLikeLog(log)
        // Every local gem, menu and Save comes through here. A preview counts once, only
        // after it was kept and under its library id, just like desktop's toggleLike.
        if (Recommendations.enabled) Profile.core.like(id, on, lastLikeAt)
        // The song that plays, liked or its like taken back: a touch of it (docs/signals.md), the other one taken back.
        if (on) { Touches.untouch("unlike", id); Touches.touch("like", id) } else { Touches.untouch("like", id); Touches.touch("unlike", id) }
        Recommendations.refresh()
        Sync.now()
    }

    /** Liked elsewhere before, the newest first: liked here too, under every tap made here. A like taken back here stays so. */
    internal fun likeBrought(ids: List<String>) {
        val log = likeLog()
        val fresh = ids.distinct().filter { it !in now.liked && log.optJSONObject(it)?.optBoolean("on", true) != false }
        if (fresh.isEmpty()) return
        val at = System.currentTimeMillis() - 1000
        fresh.forEachIndexed { i, id -> log.put(id, JSONObject().put("on", true).put("at", at - i)) }
        setLikeLog(log)
        edit { it.copy(likes = fresh + it.likes) }
        Sync.soon()
    }

    fun likeLog(): JSONObject = runCatching { JSONObject(prefs?.getString("like-log", "{}") ?: "{}") }.getOrDefault(JSONObject())
    fun setLikeLog(o: JSONObject) { prefs?.edit()?.putString("like-log", o.toString())?.apply() }

    /* --------------------------------------------------------- archive */

    /** Archive or bring back a song: out of sight here at once, on every device after the next sync (latest word wins, like likes). */
    fun setArchived(id: String, on: Boolean) {
        edit { it.copy(archived = if (on) it.archived + id else it.archived - id) }
        // Put away while it plays: a no even when it runs to its end; brought back (Undo) takes it back.
        if (on) Touches.touch("gone", id) else Touches.untouch("gone", id)
        val log = archiveLog()
        log.put(id, JSONObject().put("on", on).put("at", System.currentTimeMillis()))
        setArchiveLog(log)
        Sound.libraryChanged(this)
        Sync.soon()
    }

    fun archiveLog(): JSONObject = runCatching { JSONObject(prefs?.getString("archive-log", "{}") ?: "{}") }.getOrDefault(JSONObject())
    fun setArchiveLog(o: JSONObject) { prefs?.edit()?.putString("archive-log", o.toString())?.apply() }

    /** The same three fields as the desktop. Keep pending edits through an offline restart or a pull in flight. */
    internal fun detailLog() = runCatching { JSONObject(prefs?.getString("edit-log", "{}") ?: "{}") }.getOrDefault(JSONObject())
    internal fun setDetailLog(log: JSONObject) { prefs?.edit()?.putString("edit-log", log.toString())?.apply() }

    internal fun withDetails(raw: JSONObject, edits: JSONObject): JSONObject {
        val fields = edits.optJSONObject(raw.optString("id")) ?: return raw
        for (key in listOf("title", "artist", "album")) raw.put(key, fields.getString(key))
        return raw
    }

    internal fun saveDetails(id: String, title: String, artist: String, album: String): Boolean {
        val track = now.byId[id]?.takeIf { it.canEditDetails } ?: return false
        val name = title.trim().ifEmpty { track.title }
        if (name == track.title && artist.trim() == track.artist && album.trim() == track.album) return false
        val fields = JSONObject().put("title", name).put("artist", artist.trim()).put("album", album.trim())
        val edits = detailLog().put(id, fields)
        setDetailLog(edits)
        val next = Track(withDetails(JSONObject(track.raw.toString()), edits))
        edit { s -> s.copy(tracks = sortTracks(s.tracks.map { if (it.id == id) next else it })) }
        Sync.soon()
        return true
    }

    /* ------------------------------------------------------- song sound */

    /**
     * A song's own sound, kept with the song (DESIGN.md, Per song sound): here at
     * once, on every device after the next sync (newest change wins, like likes).
     * It stays in the log until a home that keeps `adjust` has it.
     */
    fun setAdjust(id: String, a: Adjust) {
        val t = now.byId[id] ?: return
        // Over the stored one, so fields this phone does not know yet (from a newer desktop) are kept and sent along.
        val json = a.toJson(t.raw.optJSONObject("adjust"))
        val raw = JSONObject(t.raw, t.raw.keys().asSequence().toList().toTypedArray()).put("adjust", json)
        val next = Track(raw)
        edit { s -> s.copy(tracks = s.tracks.map { if (it.id == id) next else it }) }
        SongSound.settle()
        if (Leveling.songUp(a) > 0) Peaks.want(listOf(next), always = true)
        val log = adjustLog()
        log.put(id, JSONObject(json.toString()))
        setAdjustLog(log)
        Sync.soon()
    }

    /**
     * Another device's change of a song's sound, heard here at once (Still Connect's `sound`): kept
     * when it is newer than this phone's, whole with any fields this phone does not know, but not
     * logged, as the device that made it sends it home itself.
     */
    fun takeAdjust(id: String, json: JSONObject) {
        val t = now.byId[id] ?: return
        val theirs = Adjust.from(json) ?: return
        if (Adjust.newest(t.adjust, theirs) !== theirs || t.adjust?.at == theirs.at) return
        val raw = JSONObject(t.raw, t.raw.keys().asSequence().toList().toTypedArray()).put("adjust", JSONObject(json.toString()))
        val next = Track(raw)
        edit { s -> s.copy(tracks = s.tracks.map { if (it.id == id) next else it }) }
        if (Leveling.songUp(theirs) > 0) Peaks.want(listOf(next), always = true)
    }

    fun adjustLog(): JSONObject = runCatching { JSONObject(prefs?.getString("adjust-log", "{}") ?: "{}") }.getOrDefault(JSONObject())
    fun setAdjustLog(o: JSONObject) { prefs?.edit()?.putString("adjust-log", o.toString())?.apply() }

    /* --------------------------------------------------------- history */

    fun played(id: String) {
        // Songs only listened to from search stay out of the history.
        if (Previews.isPreview(id) || now.history.firstOrNull() == id) return
        edit { it.copy(history = (listOf(id) + it.history.filter { h -> h != id }).take(60)) }
    }

    /* ------------------------------------------------------- playlists */

    fun savePlaylist(raw: JSONObject) = storePlaylist(raw).also { Sync.soon() }

    private fun storePlaylist(raw: JSONObject): Playlist {
        raw.put("updated", maxOf(System.currentTimeMillis(), raw.optLong("updated") + 1))
        val pl = Playlist(raw)
        edit { s -> s.copy(playlists = sortLists(s.playlists.filter { it.id != pl.id } + pl)) }
        return pl
    }

    /** Move one occurrence, keeping missing songs, duplicates and the source's extra fields intact.
     * A drop or Undo from an older order must never overwrite a change that came in meanwhile. */
    fun movePlaylistSong(expected: Playlist, from: Int, to: Int): Playlist? {
        val pl = now.playlists.firstOrNull { it.id == expected.id } ?: return null
        if (from == to || from !in pl.items.indices || to !in pl.items.indices) return null
        val old = pl.raw.getJSONArray("items")
        val picked = expected.raw.optJSONArray("items")
        if (old !== picked && old.toString() != picked.toString()) return null
        // Reorder references, without encoding and parsing the whole playlist under the finger.
        // The indices on screen omit malformed entries. Keep those slots where they were.
        val ordered = pl.items.toMutableList()
        ordered.add(to, ordered.removeAt(from))
        val items = JSONArray()
        var index = 0
        for (i in 0 until old.length()) items.put(if (old.optJSONObject(i) == null) old.opt(i) else ordered[index++].raw)
        return storePlaylist(pl.copyFields().put("items", items)).also(Sync::playlistMoved)
    }

    private fun emptyPlaylist(name: String) = JSONObject()
        .put("id", java.util.UUID.randomUUID().toString()).put("name", name).put("source", "Still Music")
        .put("items", JSONArray()).put("created", System.currentTimeMillis())

    /** The playlist a link was brought over into before, if it is still here. */
    internal fun broughtFrom(ref: String): Playlist? = now.playlists.firstOrNull { ref in it.importedFrom }

    /**
     * A list read on this phone (LinkReader), kept as home would keep it: into [old], the playlist the same link made
     * before, or a new one, no song twice. Only works it out, off the main thread; [savePlaylist] keeps it.
     */
    internal fun brought(old: Playlist?, ref: String, source: String, url: String, name: String, songs: List<JSONObject>): JSONObject {
        val raw = old?.copyFields() ?: emptyPlaylist(name).put("source", source)
            .put("imports", JSONArray().put(JSONObject().put("ref", ref).put("source", source).put("url", url).put("name", name).put("at", System.currentTimeMillis())))
        val items = JSONArray()
        val have = HashSet<String>()
        old?.raw?.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) items.put(a.get(i)) }
        old?.items?.forEach { have += SongMatch.songKey(it.title, it.artist) }
        for (s in songs) if (have.add(SongMatch.songKey(s.optString("title"), s.optString("artist")))) items.put(s)
        return raw.put("items", items)
    }

    fun newPlaylist(name: String): String = savePlaylist(emptyPlaylist(name)).id

    data class PlaylistAddition(val id: String, val undo: () -> Unit)

    /**
     * Append before keeping a preview. Its metadata is an ordinary missing song until the source answers.
     * Identify the occurrence, not its position or recording: a reorder, a duplicate or Undo can race the save.
     * Null listId creates a playlist with the song in a single edit.
     */
    fun addToPlaylist(listId: String?, t: Track, newName: String = ""): PlaylistAddition? {
        val raw = if (listId == null) emptyPlaylist(newName) else {
            val pl = now.playlists.firstOrNull { it.id == listId } ?: return null
            JSONObject(pl.raw.toString())
        }
        val id = raw.getString("id")
        val entry = java.util.UUID.randomUUID().toString()
        val item = PlaylistItem.of(t).raw.put("entryId", entry)
        if (t.preview) item.remove("trackId")
        val items = raw.optJSONArray("items") ?: JSONArray().also { raw.put("items", it) }
        items.put(item)
        savePlaylist(raw)
        val forget = Profile.saved(t.id, id)

        fun change(kept: Track?) {
            val current = now.playlists.firstOrNull { it.id == id } ?: return
            val copy = JSONObject(current.raw.toString())
            val rows = copy.optJSONArray("items") ?: return
            val slot = (0 until rows.length()).firstOrNull { rows.optJSONObject(it)?.optString("entryId") == entry } ?: return
            if (kept != null) rows.put(slot, PlaylistItem.of(kept).raw.put("entryId", entry))
            else {
                rows.remove(slot)
                if (listId == null && rows.length() == 0 && current.name == newName && !current.hasCover) {
                    deletePlaylist(id)
                    return
                }
            }
            savePlaylist(copy)
        }
        // Failure leaves a retryable missing row. Never overwrite the Undo toast with a second toast.
        if (t.preview) Previews.song(t.id)?.let { song -> Web.get(song) { kept -> if (kept != null) change(kept) } }
        return PlaylistAddition(id) { change(null); forget?.invoke() }
    }

    /** Renamed here at once, everywhere after the next sync (the newest change wins). */
    fun renamePlaylist(id: String, name: String) {
        val pl = now.playlists.firstOrNull { it.id == id } ?: return
        val n = name.trim()
        if (n.isEmpty() || n == pl.name) return
        savePlaylist(JSONObject(pl.raw.toString()).put("name", n))
    }

    /**
     * Deleted here at once. Home (and so every device) hears of it only once the undo has had its time
     * ([UNDO_HOLD_MS], Sync): an undo meanwhile was never anywhere but this phone. The delete is kept in the
     * preferences at once, so it stands and still reaches home if the app is closed in between.
     */
    fun deletePlaylist(id: String): Playlist? {
        val pl = now.playlists.firstOrNull { it.id == id } ?: return null
        edit { s -> s.copy(playlists = s.playlists.filter { it.id != id }) }
        deadLists(deadLists().put(id, System.currentTimeMillis()))
        Sync.later(UNDO_HOLD_MS + 500)
        return pl
    }

    /**
     * Undo: the playlist exactly as it was (name, songs and their order, cover; its place in Library comes from
     * ListSort, which keeps its id while it is gone). Still held
     * here, nothing has to travel. Should home have heard of the delete already (the toast outlived the hold, the
     * phone asleep), it comes back as a newer change with the same id, which brings it back on every device.
     */
    fun restorePlaylist(pl: Playlist) {
        val dead = deadLists()
        // Past the hold, a request can already be on its way even while the local marker still exists.
        val held = dead.has(pl.id) && System.currentTimeMillis() - dead.optLong(pl.id) < UNDO_HOLD_MS
        val raw = JSONObject(pl.raw.toString())
        if (!held) raw.put("updated", System.currentTimeMillis())
        edit { s -> s.copy(playlists = sortLists(s.playlists.filter { it.id != pl.id } + Playlist(raw))) }
        saveNow()
        dead.remove(pl.id); deadLists(dead)
        if (!held) Sync.soon()
    }

    fun deadLists(): JSONObject = runCatching { JSONObject(prefs?.getString("dead-lists", "{}") ?: "{}") }.getOrDefault(JSONObject())
    fun deadLists(o: JSONObject) { prefs?.edit()?.putString("dead-lists", o.toString())?.apply() }

    /* ----------------------------------------------------------- songs */

    /** Deleted here: gone at once, deleted at home (and so everywhere) after the undo window. */
    fun deleteSong(t: Track) {
        edit { s -> s.copy(tracks = s.tracks.filter { it.id != t.id }) }
        Touches.touch("gone", t.id)
        deadSongs(deadSongs().put(t.id, System.currentTimeMillis()))
        Sync.later(7000)
    }

    fun undeleteSong(t: Track) {
        Touches.untouch("gone", t.id)
        val dead = deadSongs(); dead.remove(t.id); deadSongs(dead)
        edit { s -> if (s.byId.containsKey(t.id)) s else s.copy(tracks = sortTracks(s.tracks + t)) }
    }

    fun deadSongs(): JSONObject = runCatching { JSONObject(prefs?.getString("dead-songs", "{}") ?: "{}") }.getOrDefault(JSONObject())
    fun deadSongs(o: JSONObject) { prefs?.edit()?.putString("dead-songs", o.toString())?.apply() }

    fun setMixes(m: List<Mix>) { now = now.copy(mixes = m) }

    companion object {
        fun sortTracks(ts: List<Track>) = ts.sortedByDescending { it.added }
        fun sortLists(ls: List<Playlist>) = ls.sortedBy { it.created }
        /** How long a delete waits on this phone for its undo (the toast's 6 s, and a little). */
        const val UNDO_HOLD_MS = 6500L
        fun create(context: Context) = Library(context.filesDir, context.getSharedPreferences("still", Context.MODE_PRIVATE))
    }
}

/** Playlist items found in the library by artist and title (app/importers.js, same rules). */
object Match {
    class Index(val byKey: Map<String, Track>, val byTitle: Map<String, List<Track>>)

    private val accents = Regex("[\\u0300-\\u036f]")
    private val versions = Regex("\\s[-\\u2013]\\s.*(remaster|version|edit|mix|live|mono|stereo).*$", RegexOption.IGNORE_CASE)
    private val brackets = Regex("[(\\[][^)\\]]*[)\\]]")
    private val feat = Regex("\\b(feat|ft|featuring)\\.?\\s.*$")
    private val other = Regex("[^a-z0-9]+")
    internal val artistSplit = Regex(",|;|&| x | and | feat", RegexOption.IGNORE_CASE)

    fun normalize(s: String?): String = Normalizer.normalize(s ?: "", Normalizer.Form.NFKD)
        .replace(accents, "").lowercase()
        .replace(versions, "").replace(brackets, " ").replace(feat, "")
        .replace("&", " and ").replace(other, " ").trim()

    fun firstArtist(a: String?) = normalize((a ?: "").split(artistSplit)[0])
    fun key(title: String?, artist: String?) = "${firstArtist(artist)}|${normalize(title)}"

    fun index(tracks: List<Track>): Index {
        val byKey = HashMap<String, Track>()
        val byTitle = HashMap<String, MutableList<Track>>()
        for (t in tracks) {
            byKey[key(t.title, t.artist)] = t
            byTitle.getOrPut(normalize(t.title)) { mutableListOf() }.add(t)
        }
        return Index(byKey, byTitle)
    }

    fun find(item: PlaylistItem, index: Index): Track? =
        index.byKey[key(item.title, item.artist)] ?: index.byTitle[normalize(item.title)]?.firstOrNull { it.artist.isBlank() }

    /** "Song (feat. X)" and "SONG" are the same words (app.js plainWords). */
    fun plain(s: String?): String = Normalizer.normalize((s ?: "").lowercase(), Normalizer.Form.NFKD)
        .replace(Regex("\\(.*?\\)|\\[.*?\\]|feat\\..*$"), "").replace(Regex("[^\\p{L}\\p{N}]+"), "")
}
