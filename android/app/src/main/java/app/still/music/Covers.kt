package app.still.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Covers: the stored one when the song is on the phone (Mirror.kt), else
 * home's, else a music source's for search results; without artwork,
 * home's drawn cover. Decoded at the size
 * they are shown, kept in memory, and remote ones on disk (cache/art) so
 * scrolling back never fetches twice.
 */
object Covers {
    private val memory = object : LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = CoverLevels.bytes(value)
    }
    private val locks = HashMap<String, Mutex>()
    /** Songs whose cover home does not have: asked once per run. */
    private val missing = HashSet<String>()

    /** Where a song's cover comes from, or null when it has none. */
    fun sourceOf(t: Track): String? = when {
        t.preview -> t.art
        else -> Mirror.coverFile(t.id)?.let { "file:" + it.path } ?: if (t.hasCover && Sync.connected) Sync.coverUrl(t.id) else drawn(t)
    }

    /**
     * No artwork: the picture home keeps for the song (drawn once from its sound by a computer),
     * so the phone shows the same one as every other device. Until it is there, or with home
     * away, the phone draws it itself (ArtCovers).
     */
    /**
     * The key a song's picture is kept under: its id, and for home's drawing also which drawing
     * (its `at`), so a newer one home takes (a newer engine, drawn from more of the song) replaces
     * the one in memory and on screen at once instead of waiting for the app to start again.
     */
    fun keyOf(t: Track): String = t.raw.optJSONObject("drawn")?.takeIf { ArtCovers.look == null && !t.hasCover && Mirror.coverFile(t.id) == null }?.let { "${t.id}~${it.optLong("at")}" } ?: t.id

    /** A song's artwork as home's small copy (for a drawn cover's colours, ArtCovers), from disk when it was read before. */
    fun homeBytes(id: String, px: Int): ByteArray? = runCatching { bytes(id, Sync.coverUrl(id), px) }.getOrNull()

    private fun drawn(t: Track): String? {
        if (ArtCovers.look != null) return null // drawn in another look, on the phone itself (ArtCovers)
        val d = t.raw.optJSONObject("drawn") ?: return null
        return if (Sync.connected) Sync.drawnUrl(t.id, d.optLong("at")) else null
    }

    fun cached(key: String, px: Int): ImageBitmap? = "$key@${bucket(px)}".let { k -> OnScreen.get(k) ?: memory.get(k) }

    /** The key a picture of [key] at [px] is kept under (OnScreen holds it by this key while it shows). */
    fun memoryKey(key: String, px: Int) = "$key@${bucket(px)}"

    /** Tests and previews hand in pictures directly. */
    fun put(key: String, px: Int, image: ImageBitmap) {
        if (bucket(px) >= CoverLevels.FROM) CoverLevels.make(image)
        memory.put("$key@${bucket(px)}", image)
    }

    /** Tests: memory lets a picture go (as it does when it is full). */
    fun forget(key: String, px: Int) { memory.remove("$key@${bucket(px)}") }

    private fun bucket(px: Int) = when { px <= 160 -> 160; px <= 400 -> 400; else -> 1080 }

    suspend fun load(key: String, source: String, px: Int): ImageBitmap? {
        val k = "$key@${bucket(px)}"
        memory.get(k)?.let { return it }
        if (key in missing) return null
        val lock = synchronized(locks) { locks.getOrPut(k) { Mutex() } }
        return lock.withLock {
            memory.get(k) ?: withContext(Dispatchers.IO) {
                val t0 = android.os.SystemClock.uptimeMillis()
                runCatching { small(key, source, bucket(px)) ?: decode(bytes(key, source, px) ?: return@runCatching null, bucket(px))?.also { keepSmall(key, source, bucket(px), it) } }.getOrNull()
                    ?.also { if (bucket(px) >= CoverLevels.FROM) CoverLevels.make(it); stat(source, android.os.SystemClock.uptimeMillis() - t0) }
            }?.also { memory.put(k, it) }
        }
    }

    /*
     * A stored song's cover is the full picture from its file; drawing it small means decoding all of it.
     * Row and card sizes are kept once as small WEBP copies (cache/thumbs), each newer than its picture.
     */
    private fun smallFile(key: String, source: String, b: Int): Pair<File, File>? {
        if (!source.startsWith("file:") || b > 400) return null
        val name = key.replace(Regex("[^\\w-]"), "_").take(80)
        return File(source.removePrefix("file:")) to File(File(StillMusicApp.instance.cacheDir, "thumbs").apply { mkdirs() }, "$name-$b.webp")
    }

    /** Small copies are written by one quiet thread of their own, never in anyone's way. */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "cover-copies").apply { priority = Thread.MIN_PRIORITY } }

    private fun small(key: String, source: String, b: Int): ImageBitmap? {
        val (src, f) = smallFile(key, source, b) ?: return null
        if (!f.isFile || f.lastModified() < src.lastModified()) return null
        return BitmapFactory.decodeFile(f.path)?.let { ready(it) }
    }

    private fun keepSmall(key: String, source: String, b: Int, image: ImageBitmap) {
        val (_, f) = smallFile(key, source, b) ?: return
        writer.execute {
            runCatching {
                val tmp = File(f.path + ".tmp")
                tmp.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
                tmp.renameTo(f)
            }
        }
    }

    /**
     * A cover as big as it comes, for the cover viewer (ui/CoverViewer.kt) to zoom into: home's original
     * (asked with no size, as the desktop's `data-big`), a stored song's own file, a source's as it is;
     * at most [FULL] px on its shorter side, mip-mapped so it also draws clean at fit. Only the last one is
     * kept: the viewer shows one picture at a time.
     */
    suspend fun full(key: String, source: String?): ImageBitmap? {
        synchronized(this) { lastFull?.takeIf { it.first == key }?.let { return it.second } }
        if (source == null || key in missing) return null
        val got = withContext(Dispatchers.IO) {
            runCatching { bytes(key, source, 0)?.let { decode(it, FULL) } }.getOrNull()
        } ?: return null
        runCatching { got.asAndroidBitmap().setHasMipMap(true) }
        synchronized(this) { lastFull = key to got }
        return got
    }

    /** Tests hand in the big picture directly. */
    fun putFull(key: String, image: ImageBitmap?) = synchronized(this) { lastFull = image?.let { key to it } }

    const val FULL = 2048
    private var lastFull: Pair<String, ImageBitmap>? = null

    private fun bytes(key: String, source: String, px: Int): ByteArray? {
        if (source.startsWith("file:")) return File(source.removePrefix("file:")).takeIf { it.isFile }?.readBytes()
        // Home's covers come at the size they are shown (home keeps small copies); a source's as they are.
        // px 0: the original (the cover viewer).
        val home = source.contains("/api/")
        val master = source.contains("/drawn?")
        val sized = px > 0 && !master && source.contains("/api/songs/")
        val url = if (sized) "$source&s=$px" else source
        val disk = File(StillMusicApp.instance.cacheDir, "art").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-1").digest((source.replace(Regex("[?&]t=[^&]*"), "") + if (sized) "|s=$px" else "").toByteArray()).joinToString("") { "%02x".format(it) }
        val f = if (master) ArtCovers.masterFile("home:$key") else File(disk, name)
        if (f.isFile) return f.readBytes()
        // Home away (offline first): no waiting on it; the song's drawn cover stands in until it is back.
        if (home && Home.away()) return null
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 15000
        try {
            val code = try { c.responseCode } catch (e: java.io.IOException) {
                if (home) Home.failed(e)
                throw e
            }
            if (home) Home.reached()
            if (code == 404) { synchronized(missing) { missing += key }; return null }
            if (code != 200) return null
            val b = c.inputStream.use { it.readBytes() }
            File.createTempFile("cover-", ".tmp", f.parentFile).apply {
                try { writeBytes(b); renameTo(f) } finally { delete() }
            }
            return b
        } finally { c.disconnect() }
    }

    private var loads = 0; private var spent = 0L
    private fun stat(source: String, ms: Long) = synchronized(this) {
        loads++; spent += ms
        if (loads % 40 == 0) Perf.log("covers $loads loaded, ${spent / loads}ms each (last from ${source.substringBefore(':')})")
    }

    internal fun decode(b: ByteArray, px: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
        val raw: Bitmap = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // Down to the size shown (sampling only halves): less memory, more covers kept, quicker to draw.
        val side = minOf(raw.width, raw.height)
        val bmp = if (side > px * 1.2f) {
            val k = px.toFloat() / side
            Bitmap.createScaledBitmap(raw, (raw.width * k).toInt().coerceAtLeast(1), (raw.height * k).toInt().coerceAtLeast(1), true).also { if (it !== raw) raw.recycle() }
        } else raw
        return ready(bmp)
    }

    /**
     * Immutable before it is drawn: the GPU keeps an immutable picture's texture, a mutable one
     * (createScaledBitmap's, and on some decodes) is uploaded again in every frame it shows.
     */
    fun ready(b: Bitmap): ImageBitmap {
        val fixed = if (b.isMutable) (b.copy(b.config ?: Bitmap.Config.ARGB_8888, false) ?: b).also { if (it !== b) b.recycle() } else b
        return fixed.asImageBitmap().also { it.prepareToDraw() }
    }
}

/**
 * Pictures on screen now, by the key memory keeps them under: found even after memory has let
 * them go. A second place that shows the same cover (the mini player's pill as Now Playing
 * closes into it) gets the very picture already on screen, at once: never a new decode
 * arriving after the eye has got there, never a skeleton or a stand-in for a frame.
 */
object OnScreen {
    private val held = HashMap<String, Pair<ImageBitmap, Int>>()

    fun get(key: String): ImageBitmap? = synchronized(held) { held[key]?.first }

    fun hold(key: String, image: ImageBitmap) = synchronized(held) {
        val h = held[key]
        held[key] = if (h != null && h.first === image) h.first to h.second + 1 else image to 1
    }

    fun release(key: String, image: ImageBitmap) = synchronized(held) {
        val h = held[key] ?: return@synchronized
        if (h.first !== image) return@synchronized
        if (h.second <= 1) held.remove(key) else held[key] = h.first to h.second - 1
    }
}

/**
 * A big picture made smaller ahead of time, halving by halving (each step averages four
 * pixels), like a texture's mipmaps: a cover drawn much smaller than its picture (Now Playing's
 * cover on its way into the pill, the pill's own) is drawn from the level just above its size
 * on screen, so it is as smooth as a picture made at that size, and it is still the very same
 * picture at every size. The pill and Now Playing share one picture per song: from the first
 * frame of a close to rest, the cover is drawn from the same pixels, whatever size it has.
 */
object CoverLevels {
    /** Pictures at least this big (Covers' and ArtCovers' largest buckets) get their levels. */
    const val FROM = 720
    /** The smallest level made. */
    private const val LEAST = 64
    private val levels = java.util.WeakHashMap<ImageBitmap, List<ImageBitmap>>()

    /** Makes [image]'s levels (off the main thread: a few milliseconds); once per picture. */
    fun make(image: ImageBitmap) {
        if (synchronized(levels) { levels.containsKey(image) }) return
        val out = ArrayList<ImageBitmap>()
        var b = image.asAndroidBitmap()
        while (minOf(b.width, b.height) / 2 >= LEAST) {
            b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
            out += Covers.ready(b)
            b = (out.last()).asAndroidBitmap()
        }
        synchronized(levels) { levels[image] = out }
    }

    /** What [image] and its levels take in memory. */
    fun bytes(image: ImageBitmap): Int = image.width * image.height * 4 + (synchronized(levels) { levels[image] }?.sumOf { it.width * it.height * 4 } ?: 0)

    /** The picture to draw [image] from at [px] on screen: the smallest level still at least that big. */
    fun pick(image: ImageBitmap, px: Float): ImageBitmap {
        val l = synchronized(levels) { levels[image] } ?: return image
        var best = image
        for (x in l) if (minOf(x.width, x.height) >= px) best = x else break
        return best
    }
}

/**
 * A playlist's own picture (an import's, Peak Library's), as on the desktop (app.js listCover):
 * when home keeps one (`hasCover`) it is shown, else the mosaic of the songs. `updated` is in the
 * address and the key, so a new picture is fetched anew; an old one stays on disk (cache/art)
 * and shows with home away.
 */
object PlaylistArt {
    /** The picture's address, or null: no own picture, or no home paired ("Only this phone"): the mosaic. */
    fun source(pl: Playlist, base: String?, token: String?): String? =
        if (pl.hasCover && !base.isNullOrBlank() && !token.isNullOrBlank()) "$base/api/playlists/${Home.enc(pl.id)}/cover?u=${pl.updated}&t=${Home.enc(token)}" else null

    // As with drawn covers, ~ marks a new version of the same picture. Keep the old one until it arrives.
    fun key(pl: Playlist) = "plcover:${pl.id}~" + if (source(pl)?.startsWith("file:") == true) "here" else "${pl.updated}"

    fun source(pl: Playlist): String? = source(pl, Sync.base, Sync.token) ?: if (pl.id in here) "file:" + file(pl.id).path else null

    /*
     * Pictures of lists this phone brought over by itself. Only the files say they are there: nothing about them
     * is in the playlist, so a home it syncs to later is never told of a picture it does not have.
     */
    private val dir get() = File(StillMusicApp.instance.filesDir, "playlist-covers")
    private fun file(id: String) = File(dir, id)
    private var here by androidx.compose.runtime.mutableStateOf(dir.list().orEmpty().toSet())

    /** Keeps [picture] as this list's own, off the main thread. */
    internal fun keep(id: String, picture: ByteArray) {
        if (!Regex("[\\w-]+").matches(id)) return
        dir.mkdirs()
        val tmp = File(StillMusicApp.instance.cacheDir, "plcover-$id.tmp")
        try { tmp.writeBytes(picture); if (!tmp.renameTo(file(id))) return } finally { tmp.delete() }
        synchronized(this) { here = here + id }
    }

    /** Pictures whose lists are gone go too, once at start (until then a delete can be undone). */
    internal fun sweep(lists: Set<String>) {
        val gone = synchronized(this) { (here - lists).also { here = here - it } }
        gone.forEach { file(it).delete() }
    }
}
