package app.still.music

import app.still.music.listen.Decode
import app.still.music.listen.EdgeMeter
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.log10

/**
 * Each song's loudest sample (dBFS), for how far Even out loudness and a
 * song's own boosts may turn it up without a limiter (Leveling.cap). Prefer
 * home's peakDb for parity with the computer. For missing peaks the phone
 * decodes both channels once off the main thread at the file's own rate
 * (listen/Decode.kt), from the mirror's copy or home's stream. Kept in
 * files/peaks.json by song id and file size (a new file is measured anew).
 *
 * For level or local transition measurements, consider the song starting and the
 * next two in the queue, one at a time. Levelling uses the library crest
 * until a peak is known. A new measurement counts from the next start.
 */
object Peaks {
    // Keep the existing on-disk sentinel so a silent file is not decoded repeatedly.
    private const val SILENCE = -120.0
    private val known = ConcurrentHashMap<String, Double>()
    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var file: File? = null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "peaks").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }

    private fun key(t: Track) = "${t.id}:${t.size}"

    /** The song's loudest sample in dBFS, null for silence or while not measured. */
    fun of(t: Track?): Double? = t?.let { it.peakDb ?: known[key(it)]?.takeUnless { db -> db == SILENCE } }

    /** Reads what was measured before (files/peaks.json), off the main thread. */
    fun init(dir: File) {
        val f = File(dir, "peaks.json")
        file = f
        worker.execute {
            runCatching {
                val j = JSONObject(f.readText())
                for (k in j.keys()) j.optDouble(k).takeIf { it.isFinite() }?.let { known.putIfAbsent(k, roundPeak(it)) }
            }
        }
    }

    /** Would this song be turned up (so its peak matters)? */
    fun matters(t: Track): Boolean {
        val up = Leveling.songUp(SongSound.of(t.id) ?: Adjust.NONE)
        val eq = maxOf(0f, Sound.gains.maxOrNull() ?: 0f)
        return Sound.gainFor(t) + up + (1 - Eq.HEADROOM) * eq > 0
    }

    /** A local copy can be analysed even without the optional listening
     * models. Never open a stream just to measure a transition. */
    fun want(tracks: List<Track>, always: Boolean = false) {
        if (file == null) return
        for (t in tracks) {
            if (t.preview) continue
            val k = key(t)
            val peak = t.peakDb == null && !known.containsKey(k) && (always || matters(t))
            val trim = Xfade.on && EdgeMeter.needed(t.raw)
            if ((!peak && !trim) || !asked.add(k)) continue
            worker.execute {
                val local = Mirror.localFile(t.id, t.ext)?.path
                val src = local ?: if (peak && Sync.connected) Sync.songUrl(t.id) else null
                if (src == null) { asked.remove(k); return@execute }
                val meter = if (trim && local != null) EdgeMeter(t.loud) else null
                val p = runCatching { Decode.peak(src, meter = meter) }.getOrNull() ?: return@execute
                known[k] = dbfs(p)
                if (BuildConfig.DEBUG) android.util.Log.d("StillSound", "peak ${t.id} ${"%.2f".format(known[k])} dBFS")
                if (meter != null) keepEdges(t, meter)
                if (meter == null) asked.remove(k)
                save()
            }
        }
    }

    /** Reuse the idle listening job's first pass through the local file. */
    internal fun listened(t: Track, meter: EdgeMeter) {
        worker.execute {
            keepEdges(t, meter)
            if (known.putIfAbsent(key(t), dbfs(meter.peak)) == null) save()
        }
    }

    private fun keepEdges(t: Track, meter: EdgeMeter) {
        val result = meter.finish() ?: return
        val edges = result.json()
        val app = StillMusicApp.instance
        app.main.post {
            val library = app.library
            val live = library.now.byId[t.id] ?: return@post
            if (key(live) != key(t) || !EdgeMeter.needed(live.raw)) return@post
            val raw = JSONObject(live.raw, live.raw.keys().asSequence().toList().toTypedArray())
                .put("edges", edges)
            if (live.loud == null && result.loud != null) raw.put("loud", result.loud)
            val updated = Track(raw)
            library.edit { s -> s.copy(tracks = s.tracks.map { if (it.id == t.id) updated else it }) }
        }
    }

    /** Like chain.js peakOf and decode-worker.mjs, never round down and give a song extra room. */
    private fun roundPeak(db: Double) = ceil(db * 10) / 10
    fun dbfs(p: Float): Double = if (!p.isFinite() || p <= 0f) SILENCE else roundPeak(20 * log10(p.toDouble()))

    private fun save() {
        val f = file ?: return
        runCatching {
            val j = JSONObject()
            for ((k, v) in known) j.put(k, v)
            val tmp = File(f.parentFile, "peaks.json.tmp")
            tmp.writeText(j.toString())
            tmp.renameTo(f)
        }
    }

    /** Tests: a song's peak as if measured, or forgotten (null). */
    internal fun set(t: Track, db: Double?) { if (db == null) known.remove(key(t)) else known[key(t)] = db }
}
