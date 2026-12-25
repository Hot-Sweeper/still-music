package app.still.music

import android.graphics.Bitmap
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.still.kit.packs.PackColors
import app.still.music.listen.Listening
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** One local WebP per song. A real album cover or the paired home's master
 * takes precedence. Every surface decodes the same pixels at its own size. */
object ArtCovers {
    private const val MASTER = 960
    private val memory = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = CoverLevels.bytes(value)
    }
    private val locks = HashMap<String, Mutex>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val drawing = Dispatchers.Default.limitedParallelism(2)

    fun bucket(px: Int) = when { px <= 168 -> 160; px <= 420 -> 400; else -> 720 }

    /** True once the sound space is worked out (or there is nothing to work out), so the picture drawn is the final one. */
    fun ready(): Boolean = Listening.space.songs.isNotEmpty() || StillMusicApp.instance.library.now.shown.none { !it.preview }

    private val born = android.os.SystemClock.elapsedRealtime()
    /** How much longer to wait for the sound space before drawing with what is known, so a cover never waits forever. */
    fun patience(): Long = (4000L - (android.os.SystemClock.elapsedRealtime() - born)).coerceAtLeast(0L)

    /**
     * How a pack or you want covers drawn (covers.style, covers.colors; the computer's LOOKART, app.js), or null for
     * Still's own way. Such pictures have keys and files of their own: home keeps and gets only Still's own ones.
     */
    class Look(val tag: String, val json: JSONObject)
    var look by mutableStateOf<Look?>(null); private set

    /** Reads the look again (Packed.follow): what is on screen is drawn anew only when it became another one. */
    fun takeLook() {
        val style = Packed.text("covers.style", "every").takeIf { it in STYLES } ?: "every"
        val json = JSONObject()
        if (style != "every") json.put("style", style)
        if (Packed.text("covers.colors", "song") == "pack") colours()?.let { json.put("colours", it) }
        val tag = if (json.length() == 0) "" else digest(json.toString()).take(10)
        if (tag != look?.tag.orEmpty()) look = if (tag.isEmpty()) null else Look(tag, json)
    }
    val STYLES = listOf("every", "shapes", "clay", "paper", "nature", "night", "screen", "silk")

    /** The colours of the pack in use for the drawing (app.js packColours), the same in OLED, dark and light. */
    private fun colours(): JSONObject? = runCatching {
        val worn = Packs.engine()?.resolved?.look ?: return null
        val out = JSONObject()
        for ((k, at) in listOf("ground" to ("dark" to "still-canvas"), "text" to ("dark" to "still-text"), "accent" to ("dark" to "still-accent"),
            "second" to ("light" to "still-accent"), "paper" to ("light" to "still-canvas"), "ink" to ("light" to "still-text"))) {
            val c = PackColors.parse(worn.color(at.first, at.second)) ?: continue
            out.put(k, "#" + (0..2).joinToString("") { "%02x".format(java.util.Locale.ROOT, Math.round(c[it]).toInt()) })
        }
        out
    }.getOrNull()

    fun key(t: Track) = look?.let { "${t.id}|look:${it.tag}" } ?: plainKey(t)
    private fun plainKey(t: Track) = "${t.id}|master"

    // Only used to carry an existing drawing forward on the first upgrade.
    private fun legacyKey(t: Track): String {
        val s = Listening.space.byId[t.id]
        val kind = when { s?.clap?.size == 512 -> if (s.eg?.size == 768) "v" else "h"; else -> "s" }
        val peaks = (t.raw.optJSONArray("peaks")?.length() ?: 0) > 4
        return "${t.id}|$kind${if (t.loud != null) "l" else ""}${if (peaks) "p" else ""}${if (bpm(t) != null) "b" else ""}${if (Inspire.kept(t.id) != null) "i" else ""}"
    }

    private fun bpm(t: Track) = t.raw.optDouble("bpm").takeIf { it.isFinite() && it > 0 }

    fun cached(t: Track, px: Int): ImageBitmap? = memoryKey(t, px).let { k -> OnScreen.get(k) ?: memory.get(k.removePrefix("art:")) }

    /** The key the song's picture at [px] is held under while it shows (OnScreen, Covers.kt). */
    fun memoryKey(t: Track, px: Int) = "art:${key(t)}@${bucket(px)}"

    suspend fun load(t: Track, px: Int): ImageBitmap? {
        val size = bucket(px)
        val how = look
        val k = "${key(t)}@$size"
        memory.get(k)?.let { return it }
        return withContext(drawing) {
            runCatching { Covers.decode(master(t, look = how), size) }
                .onFailure { android.util.Log.w("StillMusic", "sound art", it) }
                .getOrNull()?.also {
                    if (size >= CoverLevels.FROM) CoverLevels.make(it)
                    memory.put(k, it)
                }
        }
    }

    /** Serialize by song, so a thumbnail and the player cannot start two drawings. */
    private suspend fun master(t: Track, clap: FloatArray? = null, eg: FloatArray? = null, look: Look? = null): ByteArray {
        val key = look?.let { "${t.id}|look:${it.tag}" } ?: plainKey(t)
        val lock = synchronized(locks) { locks.getOrPut(key) { Mutex() } }
        return lock.withLock {
            // Another look's pictures can always be drawn again: in the cache, which the phone empties when it needs room.
            val file = if (look == null) masterFile(key) else File(File(StillMusicApp.instance.cacheDir, "song-art-looks").apply { mkdirs() }, "${digest(key)}.webp")
            if (file.isFile) return@withLock file.readBytes()
            val old = legacyKey(t)
            val stored = if (look != null) null else listOf(720, 400, 160).firstNotNullOfOrNull { size ->
                File(StillMusicApp.instance.cacheDir, "soundart-3/${digest("3|$old")}-$size.webp").takeIf { it.isFile }
            }
            val bytes = stored?.readBytes() ?: run {
                val d = SoundArtWeb.draw(input(t, clap, eg).apply { look?.let { put("look", it.json) } }, MASTER)
                if (d != null) {
                    d.inspire?.let { Inspire.keep(t.id, it) }
                    d.webp
                } else {
                    val bitmap = SoundArt.paint(features(t), MASTER).bitmap
                    try {
                        java.io.ByteArrayOutputStream().use {
                            check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it))
                            it.toByteArray()
                        }
                    } finally { bitmap.recycle() }
                }
            }
            // Previews are transient and never become permanent artwork.
            if (!t.preview && !t.hasCover) {
                val tmp = File(file.path + ".tmp")
                tmp.writeBytes(bytes)
                check(tmp.renameTo(file))
            }
            bytes
        }
    }

    /** Called on the idle listening job, after both embeddings have been stored. */
    suspend fun indexed(t: Track, clap: FloatArray, eg: FloatArray) {
        if (t.hasCover || t.preview || t.raw.has("drawn") || Mirror.coverFile(t.id) != null) return
        val bytes = master(t, clap, eg)
        val base = Sync.base ?: return
        val token = Sync.token ?: return
        if (t.id in OwnSongs.unsent() || Home.away()) return
        val body = JSONObject().put("key", plainKey(t)).put("v", 4)
            .put("image", Base64.encodeToString(bytes, Base64.NO_WRAP))
        Home.request(base, "/api/songs/${Home.enc(t.id)}/drawn", token, "POST", body)
        StillMusicApp.instance.main.post { Sync.soon() }
    }

    /** What the desktop's worker gets for the song (app.js soundFeatures): the song, and its kept colours or the neighbours to find them from. */
    fun input(t: Track, clap: FloatArray? = null, eg: FloatArray? = null): JSONObject {
        val s = Listening.space.byId[t.id]
        val song = songInput(t, clap ?: s?.clap, eg ?: s?.eg)
        val out = JSONObject().put("song", song)
        val kept = Inspire.kept(t.id)
        if (kept != null) song.put("inspire", kept)
        else if (Sync.connected) {
            val near = neighbours(Near(t.id, clap ?: s?.clap, added(t)), candidates())
            if (near.isNotEmpty()) out.put("inspireFrom", JSONArray(near.map { (id, sim) -> JSONObject().put("url", "https://soundart.still/cover/$id").put("sim", sim) }))
        }
        return out
    }

    /** The song as app.js songArt hands it to the drawing (its vectors packed as home sends them, unpacked by the page). */
    fun songInput(t: Track, clap: FloatArray?, eg: FloatArray?): JSONObject {
        val song = JSONObject().put("id", t.id)
        clap?.let { song.put("clap", Listening.pack(it)) }
        eg?.let { song.put("eg", Listening.pack(it)) }
        t.loud?.let { song.put("loud", it) }
        t.raw.optJSONArray("peaks")?.let { song.put("peaks", it) }
        bpm(t)?.let { song.put("bpm", it) }
        t.raw.optJSONObject("feel")?.takeIf { it.optDouble("bpm", 0.0) > 0 }?.let { song.put("feel", it) }
        return song
    }

    /** A song as the neighbours are picked from it: its id, sound vector and when it came home. */
    class Near(val id: String, val clap: FloatArray?, val added: Double)

    private fun added(t: Track) = t.raw.optDouble("added", 0.0).takeIf { it.isFinite() } ?: 0.0

    /** The songs at home with artwork (app.js inspireOf: home, hasCover, not a preview), with their sound. */
    private fun candidates(): List<Near> {
        val unsent = OwnSongs.unsent()
        val space = Listening.space.byId
        return StillMusicApp.instance.library.now.tracks.mapNotNull { x ->
            if (!x.hasCover || x.preview || x.id in unsent) null else space[x.id]?.clap?.let { Near(x.id, it, added(x)) }
        }
    }

    /** Two files of one recording: only one of them lends its colours (soundart-near.js SAME). */
    private const val SAME = 0.97

    /**
     * The songs whose real covers lend [song] its colours: app/soundart-near.js inspireNeighbours,
     * line for line (the same sums in the same order, so the same choice): the [n] that sound most
     * like it among [songs] that came before it (added, then id). Returns (id, sim), closest first.
     */
    fun neighbours(song: Near, songs: List<Near>, n: Int = 3): List<Pair<String, Double>> {
        val me = SoundArt.clapUnit(song.clap) ?: return emptyList()
        class R(val id: String, val u: DoubleArray, val sim: Double)
        val ranked = ArrayList<R>()
        for (t in songs) {
            if (t.id == song.id) continue
            if (t.added > song.added || (t.added == song.added && t.id >= song.id)) continue
            val u = SoundArt.clapUnit(t.clap) ?: continue
            ranked += R(t.id, u, dot(me, u))
        }
        ranked.sortWith { x, y -> if (y.sim != x.sim) y.sim.compareTo(x.sim) else x.id.compareTo(y.id) }
        val out = ArrayList<R>()
        for (r in ranked) {
            if (r.sim > SAME || out.any { dot(it.u, r.u) > SAME }) continue
            out += r
            if (out.size >= n) break
        }
        return out.map { it.id to maxOf(0.05, it.sim) }
    }

    private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    /** A neighbour's cover for the page: home's 128 px copy, as the desktop reads it (app.js inspireOf). */
    init { SoundArtWeb.cover = { id -> if (Sync.connected) Covers.homeBytes(id, 128) else null } }

    private fun digest(key: String) = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    internal fun masterFile(key: String): File =
        File(File(StillMusicApp.instance.filesDir, "song-art").apply { mkdirs() }, "${digest(key)}.webp")

    /** What the old drawing (SoundArt.kt) draws the song from, the last resort. */
    fun features(t: Track): SoundArt.Features {
        val s = Listening.space.byId[t.id]
        val peaks = t.raw.optJSONArray("peaks")?.let { a -> DoubleArray(a.length()) { a.optDouble(it) } }
        return SoundArt.songFeatures(t.id, s?.clap, s?.eg, t.loud, peaks, bpm(t), t.title)
    }

    /**
     * A song's colours from its neighbours' covers, found once and kept with the song (app.js
     * 'art-inspire-2'), so they are read once, not each time a size is drawn.
     */
    internal object Inspire {
        private var saved: JSONObject? = null
        private val file get() = File(StillMusicApp.instance.filesDir, "art-inspire.json")
        private fun all(): JSONObject = saved ?: (runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()).also { saved = it }
        fun kept(id: String): JSONArray? = synchronized(this) { all().optJSONArray(id) }
        fun keep(id: String, colours: JSONArray) = synchronized(this) {
            val o = all()
            if (o.has(id)) return@synchronized
            o.put(id, colours)
            runCatching { val tmp = File(file.path + ".tmp"); tmp.writeText(o.toString()); tmp.renameTo(file) }
        }
    }
}
