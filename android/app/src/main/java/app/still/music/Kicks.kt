package app.still.music

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.still.music.audio.LevelEnvelope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * What Now Playing's cover bounces to (ui/CoverBounce.kt): a song's kicks as the desktop finds them,
 * shaped the way the desktop shapes them. The desktop's own app/impacts.js finds them in a hidden page
 * (ImpactsWeb.kt) from the song's sound, so a song bounces alike on the phone and the computer: the
 * same kicks, tempo and punch. The page hands back bounceOf's prepared hits, and [pulseAt] here reads
 * the curve off them exactly as impacts.js pulseAt does.
 */
class KickMap(
    /** The spring that follows the curve (ω, per second): 60 for a hard song, down to 26 for a soft one. */
    val w: Double,
    val bpm: Double?,
    val punch: Double?,
    private val ht: DoubleArray, private val hs: DoubleArray, private val hw: DoubleArray, private val hr: DoubleArray,
    private val hp: DoubleArray, private val hq2: DoubleArray, private val hq: DoubleArray, private val hd: DoubleArray,
    private val before: Double, private val after: Double,
) {
    internal var levels: LevelEnvelope? = null
        private set

    /** How many hits the cover follows (none: it stays still). */
    val hits get() = ht.size
    /**
     * The curve itself rises past the hit, then the spring keeps moving.
     * Measure both once on the song's strongest isolated kernel. Running
     * the spring in song seconds makes this independent of playback rate.
     */
    internal val peakLead = run {
        val j = hs.indices.maxByOrNull { hs[it] }
        var x = 0.0
        var v = 0.0
        var lead = 0.0
        if (j != null) {
            var peak = 0.0
            // prepare() bounds the wind-up plus attack and the time to peak.
            for (i in -75..75) {
                val t = i * STEP
                val y = limit(kernel(j, t))
                v += (w * w * (y - x) - 2 * w * v) * STEP
                x += v * STEP
                if (x > peak) { peak = x; lead = t }
            }
        }
        lead
    }

    /** The hit the last call started from: sequential calls cost O(1), a seek one binary search (impacts.js pulseAt). */
    private var last = 0

    /** The bounce at song time [t] (s): about -0.25 to 0.97, below 0 the wind-up, the top just after a strong hit. */
    fun pulseAt(t: Double): Double {
        val n = ht.size
        if (n == 0 || !t.isFinite()) return 0.0
        // the first hit whose kernel may still be running: ht >= t - after
        val from = t - after
        var i = last
        if (i > 0 && ht[i - 1] >= from) i = 0 // moved backwards: search again
        if (i == 0 || i >= n || ht[i] < from - 2) {
            var lo = 0; var hi = n
            while (lo < hi) { val m = (lo + hi) ushr 1; if (ht[m] < from) lo = m + 1 else hi = m }
            i = lo
        } else {
            while (i < n && ht[i] < from) i++
        }
        last = i
        var x = 0.0
        var j = i
        while (j < n && ht[j] < t + before) { x += kernel(j, t - ht[j]); j++ }
        return if (x >= 0) limit(x) else x
    }

    private fun kernel(j: Int, tau: Double): Double {
        val pre = hp[j]; val rise = hq2[j]; val w = hw[j]; val r = hr[j]; val s = hs[j]; val q = hq[j]
        if (tau <= -pre - w || tau >= rise + r) return 0.0
        val dip = hd[j] * s * sqrt(w / WINDUP)
        if (tau < -pre) return -dip * smooth((tau + pre + w) / w)
        if (tau < rise) {
            val u = (tau + pre) / (pre + rise)
            return -dip + (s + dip) * (easeAttack(u) * (1 - q) + smooth(u) * q)
        }
        val u = (tau - rise) / r
        return s * (1 - (easeRelease(u) * (1 - q) + smooth(u) * q))
    }

    companion object {
        // impacts.js, the pulse
        internal const val STEP = 0.004
        private const val WINDUP = 0.15
        private const val KNEE = 0.82
        private fun smooth(u: Double) = u * u * (3 - 2 * u)
        private fun easeAttack(u: Double): Double { val v = 1 - u; return 1 - v * v * v * (1 + 3 * u) }
        private fun easeRelease(u: Double): Double { val v = 1 - u; return 1 - v * v * v * v * (1 + 4 * u) }
        private fun limit(x: Double): Double = if (x <= KNEE) x else KNEE + (1 - KNEE) * tanh((x - KNEE) / (1 - KNEE))

        /** The page's answer (assets/impacts/map.js kickMap); null when it is not one. */
        fun parse(j: JSONObject): KickMap? = runCatching {
            val idx = j.optJSONObject("idx")
            fun arr(name: String): DoubleArray {
                val a = idx?.optJSONArray(name) ?: return DoubleArray(0)
                return DoubleArray(a.length()) { a.getDouble(it) }
            }
            val ht = arr("ht")
            val all = listOf(arr("hs"), arr("hw"), arr("hr"), arr("hp"), arr("hq2"), arr("hq"), arr("hd"))
            if (all.any { it.size != ht.size }) return null
            KickMap(
                j.optDouble("W", 60.0).takeIf { it > 0 } ?: 60.0,
                j.optDouble("bpm").takeIf { it.isFinite() },
                j.optDouble("punch").takeIf { it.isFinite() },
                ht, all[0], all[1], all[2], all[3], all[4], all[5], all[6],
                idx?.optDouble("before", 0.0) ?: 0.0, idx?.optDouble("after", 0.0) ?: 0.0,
            ).also { it.levels = LevelEnvelope.parse(j.optString("levels60")) }
        }.getOrNull()
    }
}

/**
 * Each song's kick map: found once (ImpactsWeb.kt), kept in the app's cache (cache/kicks, a small JSON per
 * song under its id and file size, plus 480 bytes/s of band levels before Base64) and in memory for
 * the last 40. Now Playing requests the current and next cover. Home and the playing row can ask for
 * just the current song, even with cover bounce off. One worker shares the result with all three.
 */
object Kicks {
    private val known = object : LinkedHashMap<String, KickMap>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KickMap>?) = size > 40
    }
    /** Songs found to have nothing to follow (or that could not be read this run): not asked again. */
    private val none: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "kicks").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
    @Volatile private var wanted: List<Track> = emptyList()
    private val requestedLevels = AtomicReference<Track?>()
    /** Grows when a song's map arrives, so what waits for it looks again. */
    var arrived by mutableIntStateOf(0); private set

    /** Longer songs are not decoded for this (a long mix would take hundreds of MB to hold). */
    private const val LONGEST_S = 20 * 60

    /** How a song's map is found; tests hand in their own. Null: none (the page could not, or there is nothing to read). */
    @Volatile internal var finder: (ImpactsWeb.Source) -> JSONObject? = ::findHere

    private fun keyOf(t: Track) = "${t.id}:${t.size}"

    /** The song's map when it is known (memory only: cheap enough to ask every frame). */
    fun of(t: Track?): KickMap? = t?.let { synchronized(known) { known[keyOf(it)] } }

    /** Tests: a song's map as if found, or forgotten. */
    internal fun put(t: Track, map: KickMap?) {
        synchronized(known) { if (map == null) known.remove(keyOf(t)) else known[keyOf(t)] = map }
        none.remove(keyOf(t))
        arrived++
    }

    /** The songs Now Playing may show next, the first first: each is read from the cache or found, one at a time. */
    fun want(tracks: List<Track>) {
        // An unavailable preview can become playable on a later visit.
        tracks.filter { it.preview }.forEach { none.remove(keyOf(it)) }
        wanted = tracks.filter { it.id.isNotBlank() && it.duration <= LONGEST_S }
        pump()
    }

    /** Independent of the cover queue. Older kick-only cache entries are
     * still useful for covers, but must be upgraded once to follow remote audio. */
    internal fun wantLevels(t: Track) {
        requestedLevels.set(t.takeIf { it.id.isNotBlank() && it.duration <= LONGEST_S && of(it)?.levels == null })
        if (requestedLevels.get() != null) pump()
    }

    // Always check the latest playing song first. During rapid skips, don't
    // fetch a backlog of obsolete streams or wait for the next cover.
    private fun pump() {
        worker.execute {
            while (true) {
                val remote = requestedLevels.getAndSet(null)
                val t = remote ?: wanted.firstOrNull { of(it) == null && keyOf(it) !in none } ?: break
                prepare(t, levels = remote != null)
            }
        }
    }

    /** Serialized so two visible drawings never fetch or decode the same song twice. */
    private fun prepare(t: Track, levels: Boolean) {
        val key = keyOf(t)
        val current = of(t)
        if (current != null && (!levels || current.levels != null)) return
        val map = runCatching {
            val cached = current ?: load(t)
            if (cached != null && (!levels || cached.levels != null)) cached else find(t) ?: cached
        }.onFailure { android.util.Log.w("StillMusic", "kicks ${t.id}", it) }.getOrNull()
        if (map == null) { none += key; return }
        none.remove(key)
        synchronized(known) { known[key] = map }
        StillMusicApp.instance.main.post { arrived++ }
    }

    /* ------------------------------------------------------------ the cache */

    private fun dir(): File? = runCatching { File(StillMusicApp.instance.cacheDir, "kicks").apply { mkdirs() } }.getOrNull()
    // A plugin can change its stream without a file size or revision.
    // Preview maps stay in the bounded memory cache, like the watch's.
    private fun fileOf(t: Track): File? = if (t.preview) null else dir()?.let { File(it, sha1(keyOf(t)) + ".json") }
    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The engine the cached maps must come from: impacts.js VERSION as built into the app (null: any). */
    private val engine: Int? by lazy {
        runCatching {
            StillMusicApp.instance.assets.open("soundart/app/impacts.js").bufferedReader().use { r ->
                r.lineSequence().firstNotNullOfOrNull { Regex("""export const VERSION = (\d+)""").find(it)?.groupValues?.get(1)?.toInt() }
            }
        }.getOrNull()
    }

    private fun load(t: Track): KickMap? {
        val f = fileOf(t)?.takeIf { it.isFile } ?: return null
        val j = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return null
        val v = engine
        if (v != null && j.optInt("v") != v) return null
        return KickMap.parse(j)
    }

    private fun find(t: Track): KickMap? {
        val src = sourceOf(t) ?: return null
        val j = finder(src) ?: return null
        val map = KickMap.parse(j) ?: return null
        fileOf(t)?.let { f ->
            runCatching {
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(j.toString())
                tmp.renameTo(f)
            }
            trim(f.parentFile)
        }
        return map
    }

    /** At most this many songs on disk; the oldest go first. */
    private fun trim(d: File?) {
        val files = d?.listFiles { f -> f.name.endsWith(".json") } ?: return
        if (files.size <= 400) return
        files.sortedBy { it.lastModified() }.take(files.size - 400).forEach { it.delete() }
    }

    /** Use the same preview reader as the player, including a plugin on
     * this phone. A remote report may carry only metadata and the song id. */
    private fun sourceOf(t: Track): ImpactsWeb.Source? {
        if (t.preview) {
            if (Previews.song(t.id) != null) return ImpactsWeb.Source.Preview(t.id)
            return if (Sync.connected && Sources.from != MusicFrom.Phone) ImpactsWeb.Source.Stream(Previews.streamUrl(t.id)) else null
        }
        Mirror.localFile(t.id, t.ext)?.let { return ImpactsWeb.Source.Local(it) }
        return if (Sync.connected) ImpactsWeb.Source.Stream(Sync.songUrl(t.id)) else null
    }

    private fun findHere(src: ImpactsWeb.Source): JSONObject? = runBlocking { ImpactsWeb.find(src) }

    /** What the cache holds about one song (tests): the JSON as kept. */
    internal fun cached(t: Track): JSONObject? = fileOf(t)?.takeIf { it.isFile }?.let { JSONObject(it.readText()) }

    /** Back to the start (tests). */
    internal fun reset() {
        synchronized(known) { known.clear() }
        none.clear()
        wanted = emptyList()
        requestedLevels.set(null)
        finder = ::findHere
    }
}
