package app.still.music

import app.still.kit.*
import android.content.Context
import android.net.Uri
import android.util.Base64
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginError
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Songs this phone kept itself, with a plugin on this phone: copied into the
 * phone's own library (files/songs/<id>.<ext>, the cover in files/covers/<id>,
 * like the mirror's songs) with the tags and cover the plugin wrote, so they
 * play, show and search like any other song. They belong to this phone: the
 * mirror never deletes them and they stay when the phone leaves its home.
 * When there is a home they are sent there (PUT /api/songs/<id>) and from
 * then on they are part of the one library on every device.
 */
object OwnSongs {
    private val app get() = StillMusicApp.instance
    private val prefs get() = app.getSharedPreferences("own-songs", Context.MODE_PRIVATE)
    /** id -> { sent, at }; read on any thread. */
    @Volatile private var known: JSONObject? = null
    private val lock = Any()

    private fun all(): JSONObject = known ?: synchronized(lock) {
        known ?: runCatching { JSONObject(prefs.getString("songs", "{}")!!) }.getOrDefault(JSONObject()).also { known = it }
    }
    private fun write(o: JSONObject) = synchronized(lock) { known = o; prefs.edit().putString("songs", o.toString()).apply() }

    fun has(id: String): Boolean = all().has(id)
    /** Kept here and not yet at a home: a sync's full list never drops them. */
    fun unsent(): Set<String> = all().let { o -> o.keys().asSequence().filter { o.optJSONObject(it)?.optBoolean("sent") != true }.toSet() }

    /** Largest song a plugin may hand over (a long live set in FLAC fits). */
    private const val MAX_SONG = 1L shl 30
    private const val MAX_COVER = 20L shl 20

    /**
     * Copies what a plugin saved (`got`: { uri, cover?, title, artist, album, format, quality })
     * into this phone's library and shows it there. Blocking; returns the new song.
     */
    fun keep(plugin: PhonePlugin, x: WebSong, got: JSONObject): Track {
        val uri = got.optString("uri").ifBlank { got.optString("file") }.let(Uri::parse)
        checkUri(plugin, uri)
        val id = UUID.randomUUID().toString()
        val tmp = File(app.filesDir, "own-tmp").apply { mkdirs() }
        val part = File(tmp, "$id.part")
        try {
            copy(uri, part, MAX_SONG)
            val ext = extOf(part, got.optString("format"))
            val file = File(Mirror.songs, "$id.$ext")
            if (!part.renameTo(file)) throw IOException("could not keep the song")
            // The cover: the plugin's own, else the one search showed.
            val cover = File(Mirror.covers, id)
            val hasCover = runCatching {
                val c = got.optString("cover").ifBlank { null }?.let(Uri::parse)
                if (c != null) { checkUri(plugin, c); copy(c, cover, MAX_COVER) }
                else x.cover?.takeIf { it.startsWith("https://") }?.let { fetch(it.replace(Regex("=w\\d+-h\\d+[^&?#]*$"), "=w1200-h1200-l90-rj"), cover) }
                cover.length() > 0
            }.getOrDefault(false)
            if (!hasCover) cover.delete()
            Mirror.coversChanged()
            val title = got.optString("title").ifBlank { x.title }
            val artist = got.optString("artist").ifBlank { x.artist }
            val raw = JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", got.optString("album").ifBlank { x.album })
                .put("format", got.optString("format").ifBlank { ext.uppercase() }).put("quality", got.optString("quality"))
                .put("file", safe("${artist.split(',')[0].trim()} - $title") + ".$ext").put("size", file.length()).put("added", System.currentTimeMillis())
                .put("hasCover", hasCover).put(x.prefix, x.id)
            if (x.duration > 0) raw.put("duration", x.duration)
            return adopt(raw, JSONObject().put("prefix", x.prefix).put("sid", x.id))
        } finally {
            part.delete()
        }
    }

    /** Noted as this phone's own (`about`: where it came from), then into the library on the main thread. Blocking. */
    private fun adopt(raw: JSONObject, about: JSONObject): Track {
        val id = raw.getString("id")
        val mine = all().let { JSONObject(it.toString()) }.put(id, about.put("sent", false).put("at", System.currentTimeMillis()))
        write(mine)
        val t = Track(raw)
        val l = java.util.concurrent.CountDownLatch(1)
        app.main.post {
            app.library.edit { s -> s.copy(tracks = Library.sortTracks(s.tracks.filter { it.id != id } + t)) }
            Sound.libraryChanged(app.library)
            Sync.soon()
            l.countDown()
        }
        l.await()
        return t
    }

    /* ------------------------------------------------------------ files picked on this phone */

    /** What became of one file picked with Add songs from this phone. */
    enum class Picked { ADDED, HAD, UNPLAYABLE }

    /** What a song file says about itself; null where it says nothing. */
    class FileTags(val title: String? = null, val artist: String? = null, val album: String? = null, val seconds: Double = 0.0, val cover: ByteArray? = null)

    /** Reads a file's tags (tests give their own: Robolectric's retriever reads nothing). */
    internal var tagsOf: (File) -> FileTags = ::readTags

    /** Formats the player and the home both play. */
    private val PLAYABLE = setOf("mp3", "m4a", "flac", "ogg", "opus", "wav")

    /**
     * A song file picked on this phone (Library, +, Add songs from this phone): copied into the phone's library with
     * the title, artist, album, cover and length its tags give (the file's name when it has no title), and from there
     * sent home like any song kept here ([send]), at once or as soon as there is a home. A file kept before, or a song
     * the library already has (the same title and artist, the same length when both are known), is left out. Blocking.
     */
    fun addFile(uri: Uri): Picked {
        val id = UUID.randomUUID().toString()
        val tmp = File(app.filesDir, "own-tmp").apply { mkdirs() }
        val part = File(tmp, "$id.part")
        try {
            runCatching { copy(uri, part, MAX_SONG) }.onFailure { return Picked.UNPLAYABLE }
            val ext = extOf(part, "")
            if (ext !in PLAYABLE) return Picked.UNPLAYABLE
            val sum = sha256(part)
            val o = all()
            if (o.keys().asSequence().any { o.optJSONObject(it)?.optString("sha") == sum }) return Picked.HAD
            val tags = runCatching { tagsOf(part) }.getOrNull() ?: FileTags()
            val seconds = tags.seconds.takeIf { it > 0 } ?: if (ext == "wav") wavSeconds(part) else 0.0
            val title = tags.title ?: nameOf(uri)?.substringBeforeLast('.')?.trim()?.ifBlank { null } ?: app.getString(R.string.unknown_title)
            val artist = tags.artist.orEmpty()
            if (app.library.now.tracks.any { !it.preview && sameSong(it, title, artist, seconds) }) return Picked.HAD
            val file = File(Mirror.songs, "$id.$ext")
            if (!part.renameTo(file)) return Picked.UNPLAYABLE
            val cover = File(Mirror.covers, id)
            val hasCover = tags.cover?.takeIf { it.isNotEmpty() && it.size <= MAX_COVER }?.let { runCatching { cover.writeBytes(it) }.isSuccess } == true
            if (!hasCover) cover.delete()
            Mirror.coversChanged()
            val raw = JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", tags.album.orEmpty())
                .put("format", ext.uppercase()).put("quality", "")
                .put("file", safe(if (artist.isBlank()) title else "${artist.split(',')[0].trim()} - $title") + ".$ext")
                .put("size", file.length()).put("added", System.currentTimeMillis()).put("hasCover", hasCover)
            if (seconds > 0) raw.put("duration", seconds)
            adopt(raw, JSONObject().put("sha", sum))
            return Picked.ADDED
        } finally {
            part.delete()
        }
    }

    /** The same song as [t]: title and lead artist alike (SongMatch), and the length within 3 s when both are known. */
    internal fun sameSong(t: Track, title: String, artist: String, seconds: Double): Boolean {
        if (SongMatch.songKey(t.title, t.artist) != SongMatch.songKey(title, artist)) return false
        if (seconds > 0 && t.duration > 0) return kotlin.math.abs(seconds - t.duration) <= 3
        // With no length to go by, a song with no artist is not enough to call it the same.
        return artist.isNotBlank()
    }

    private fun nameOf(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun readTags(f: File): FileTags {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            fun s(k: Int) = r.extractMetadata(k)?.trim()?.ifBlank { null }
            val ms = s(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return FileTags(
                s(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE),
                s(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: s(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                s(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                ms / 1000.0,
                r.embeddedPicture,
            )
        } finally { runCatching { r.release() } }
    }

    /** A WAV's length from its header (the retriever gives none for some). */
    internal fun wavSeconds(f: File): Double = runCatching {
        java.io.RandomAccessFile(f, "r").use { r ->
            fun le(n: Int): Long { var v = 0L; for (i in 0 until n) v = v or (r.read().toLong() shl (8 * i)); return v }
            r.seek(12)
            var rate = 0L
            while (r.filePointer + 8 <= r.length()) {
                val name = ByteArray(4).also { r.readFully(it) }.toString(Charsets.ISO_8859_1)
                val size = le(4)
                when (name) {
                    "fmt " -> { r.seek(r.filePointer + 8); rate = le(4); r.seek(r.filePointer + size - 12) }
                    "data" -> return@use if (rate > 0) minOf(size, r.length() - r.filePointer).toDouble() / rate else 0.0
                    else -> r.seek(r.filePointer + size + (size and 1))
                }
            }
            0.0
        }
    }.getOrDefault(0.0)

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(128 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** A plugin hands over only files from its own provider, never another app's. */
    private fun checkUri(plugin: PhonePlugin, uri: Uri) {
        if (uri.scheme != "content") throw PluginError("${plugin.name} gave no file")
        val owner = app.packageManager.resolveContentProvider(uri.authority ?: "", 0)?.packageName
        if (owner != plugin.pkg) throw PluginError("${plugin.name} pointed at another app's files")
    }

    private fun copy(uri: Uri, to: File, max: Long) {
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("nothing there")
        input.use { i ->
            to.outputStream().use { o ->
                val buf = ByteArray(128 * 1024)
                var n = 0L
                while (true) {
                    val r = i.read(buf)
                    if (r < 0) break
                    n += r
                    if (n > max) throw IOException("too big")
                    o.write(buf, 0, r)
                }
            }
        }
        if (to.length() == 0L) throw IOException("empty")
    }

    private fun fetch(url: String, to: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000
        try {
            if (c.responseCode != 200) return
            c.inputStream.use { i -> to.outputStream().use { o -> i.copyTo(o) } }
        } finally { c.disconnect() }
    }

    /** What the file is, by its first bytes (the format word only when they say nothing). */
    internal fun extOf(f: File, format: String): String {
        val h = ByteArray(12)
        val n = f.inputStream().use { it.read(h) }
        fun at(i: Int, s: String) = n >= i + s.length && String(h, i, s.length, Charsets.ISO_8859_1) == s
        return when {
            at(0, "OggS") -> if (format.lowercase() == "ogg") "ogg" else "opus"
            at(0, "fLaC") -> "flac"
            at(4, "ftyp") -> "m4a"
            at(0, "ID3") || (n > 1 && h[0] == 0xFF.toByte() && (h[1].toInt() and 0xE0) == 0xE0) -> "mp3"
            n >= 4 && h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() && h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte() -> "webm"
            at(0, "RIFF") -> "wav"
            else -> format.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "bin"
        }
    }

    private fun safe(s: String) = s.replace(Regex("[<>:\"/\\\\|?*\\u0000-\\u001f]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ').take(100).ifBlank { "Unknown" }

    /* ------------------------------------------------------------ to the home */

    @Volatile private var sending = false

    /** Sends the songs kept here to the home, one at a time, off the main thread. */
    fun send(base: String, token: String) {
        if (sending || unsent().isEmpty()) return
        sending = true
        StillMusicApp.io {
            try {
                for (id in unsent()) {
                    val t = app.library.now.byId[id] ?: continue
                    val f = Mirror.localFile(id, t.ext) ?: continue
                    val answer = runCatching { put(base, token, t, f) }.getOrElse { break }
                    val mine = JSONObject(all().toString())
                    mine.optJSONObject(id)?.put("sent", true)
                    write(mine)
                    val other = answer.optString("id").ifBlank { null }
                    if (other != null && other != id) app.main.post { merged(id, other) }
                }
            } finally { sending = false }
        }
    }

    private fun put(base: String, token: String, t: Track, f: File): JSONObject {
        val meta = JSONObject().put("file", t.file).put("title", t.title).put("artist", t.artist).put("album", t.album)
            .put("format", t.format).put("quality", t.quality).put("added", t.added)
        if (t.duration > 0) meta.put("duration", t.duration)
        // The source's id under its prefix, so the home knows the song when a source finds it again.
        all().optJSONObject(t.id)?.let { o -> val p = o.optString("prefix"); val sid = o.optString("sid"); if (p.isNotBlank() && sid.isNotBlank()) meta.put("prefix", p).put(p, sid) }
        val c = URL("$base/api/songs/${Home.enc(t.id)}").openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 120000
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("X-Still-Meta", Base64.encodeToString(meta.toString().toByteArray(), Base64.NO_WRAP))
            c.setRequestProperty("X-Still-Twin", "1") // the same file there under another id: that id comes back (merged)
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setFixedLengthStreamingMode(f.length())
            f.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o, 128 * 1024) } }
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 410) return JSONObject()
            if (code >= 400) throw HomeError(code, text.take(200))
            return runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        } finally { c.disconnect() }
    }

    /** The home already had this song under another id: that one is the song from now on. */
    private fun merged(old: String, other: String) {
        val lib = app.library
        if (lib.now.byId[other] == null) return
        lib.edit { s ->
            s.copy(
                tracks = s.tracks.filter { it.id != old },
                likes = s.likes.map { if (it == old) other else it }.distinct(),
                history = s.history.map { if (it == old) other else it }.distinct(),
                archived = s.archived.map { if (it == old) other else it }.toSet(),
            )
        }
        for (pl in lib.now.playlists) {
            val items = pl.raw.optJSONArray("items") ?: continue
            var changed = false
            for (i in 0 until items.length()) items.optJSONObject(i)?.let { if (it.optString("trackId") == old) { it.put("trackId", other); changed = true } }
            if (changed) lib.savePlaylist(JSONObject(pl.raw.toString()))
        }
        val t = lib.now.byId[old]
        Mirror.songs.listFiles()?.filter { it.name.startsWith("$old.") }?.forEach { it.delete() }
        File(Mirror.covers, old).delete()
        val mine = JSONObject(all().toString()); mine.remove(old); write(mine)
        if (t == null) Mirror.coversChanged()
    }

    /** Tests: a phone that never kept a song itself. */
    internal fun reset() {
        synchronized(lock) { known = null; prefs.edit().clear().commit() }
    }

    /** Songs kept here and deleted since (here after the undo window, or at home): their files go too. */
    fun sweep() {
        val dead = app.library.deadSongs()
        val now = System.currentTimeMillis()
        val lib = app.library.now
        val mine = JSONObject(all().toString())
        var changed = false
        for (id in mine.keys().asSequence().toList()) {
            if (lib.byId.containsKey(id)) continue
            // Still in its undo window, or a library that did not load: left alone.
            if ((dead.has(id) && now - dead.optLong(id) < 60_000) || lib.tracks.isEmpty()) continue
            Mirror.songs.listFiles()?.filter { it.name.startsWith("$id.") }?.forEach { it.delete() }
            File(Mirror.covers, id).delete()
            mine.remove(id); changed = true
        }
        if (changed) { write(mine); Mirror.coversChanged() }
    }
}
