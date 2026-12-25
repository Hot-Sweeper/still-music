package app.still.music.listen

import app.still.kit.*
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.Home
import app.still.music.Toasts
import app.still.music.R
import app.still.music.ArtCovers
import app.still.music.Mirror
import app.still.music.Peaks
import app.still.music.Sound
import app.still.music.StillMusicApp
import app.still.music.Sync
import app.still.music.Track
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Listening on the phone, with no computer and no home needed: the models
 * live in the app's storage, every stored song without vectors is heard here
 * (ListenJob: only while charging and idle, one song at a time, at the lowest
 * priority), and what the phone heard goes to home like the desktop's
 * (POST /api/changes, the HEARD fields), so every device gains. Vectors from
 * any device count: home's first, then the phone's own (files/heard.json).
 * Mixes, radio, similar songs, the vibe words and search by description all
 * run here (SoundSpace). Nothing about the library leaves the phone except
 * to your own home.
 */
object Listening {
    private val app get() = StillMusicApp.instance
    val dir: File get() = File(app.filesDir, "models")
    private val heardFile get() = File(app.filesDir, "heard.json")
    private val wordsFile get() = File(app.filesDir, "vibe-words.json")

    /** All model work, one thing at a time: hearing a song, reading names, a search. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "still-listen").apply { priority = Thread.MIN_PRIORITY } }
    private var ears: Ears? = null
    private val main get() = app.main
    private val drop = Runnable { worker.execute { ears?.close(); ears = null } }

    /* What Settings shows. */
    var on by mutableStateOf(false); private set
    /** "missing", "getting", "ready" or "problem". */
    var models by mutableStateOf("missing"); private set
    var modelBytes by mutableLongStateOf(0L); private set
    var heard by mutableIntStateOf(0); private set
    var songs by mutableIntStateOf(0); private set
    var hearing by mutableStateOf(""); private set
    /** Bumped when vectors change, so screens recompute. */
    var version by mutableIntStateOf(0); private set

    private val files = Any()
    var removing by mutableStateOf(false); private set
    private var removal = 0
    private val local = HashMap<String, JSONObject>()
    @Volatile private var words: SoundSpace.Words? = null
    @Volatile var space: Space = Space(emptyList()); private set

    /** The prepared library: songs by id, ready for similar, radio and search. */
    class Space(val songs: List<SoundSpace.Song>) {
        val byId = songs.associateBy { it.id }
        val ready get() = songs.any { it.v != null }
    }

    // Wakes on first use: the first recluster after start, Settings, or a job.
    init {
        val rec = app.getSharedPreferences("recommend", Context.MODE_PRIVATE)
        val legacyLocal = app.getSharedPreferences("listen", Context.MODE_PRIVATE).getBoolean("on", true)
        on = rec.getBoolean("on", false) && !rec.getBoolean("whereHome", rec.getBoolean("home", false) || !legacyLocal)
        runCatching { JSONObject(heardFile.readText()) }.getOrNull()?.let { j -> synchronized(local) { for (k in j.keys()) local[k] = j.getJSONObject(k) } }
        words = readWords()
        worker.execute { updateFiles() }
        if (on) schedule() else { ListenJob.cancel(app); ModelsJob.cancel(app) }
    }

    fun use(value: Boolean) {
        on = value
        if (value) {
            removal++
            removing = false
            schedule()
        } else {
            ListenJob.cancel(app)
            ModelsJob.cancel(app)
            drop.run()
            worker.execute { synchronized(files) { updateFiles() } }
        }
    }

    private fun schedule() {
        ModelsJob.schedule(app, Mirror.mobile)
        ListenJob.schedule(app)
    }

    /* ---------------------------------------------------------- vectors */

    internal fun unpack(raw: Any?): FloatArray? {
        val s = raw as? String ?: return null
        val bytes = runCatching { Base64.decode(s, Base64.DEFAULT) }.getOrNull() ?: return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }.takeIf { it.isNotEmpty() }
    }
    /** home.js packVec: little endian float32 as base64. */
    fun pack(v: FloatArray): String {
        val b = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.asFloatBuffer().put(v)
        return Base64.encodeToString(b.array(), Base64.NO_WRAP)
    }

    private fun field(t: Track, k: String): FloatArray? = unpack(t.raw.opt(k)) ?: synchronized(local) { local[t.id] }?.let { unpack(it.opt(k)) }
    private fun failed(t: Track) = t.raw.optBoolean("heardFailed") || synchronized(local) { local[t.id]?.optBoolean("heardFailed") } == true
    fun needsHearing(t: Track) = !t.preview && !failed(t) && (field(t, "clap") == null || field(t, "eg") == null)
    fun needsName(t: Track) = !t.preview && field(t, "name") == null

    /** Every song as sound, prepared against the vibe words (sound.js prepare). Off the main thread. */
    fun prepare(tracks: List<Track>): Space {
        val list = tracks.filter { !it.preview }.map {
            SoundSpace.Song(it.id, field(it, "clap"), field(it, "eg"), field(it, "name"),
                artist = it.artist, title = it.raw.optString("title"), loud = it.loud, feel = SoundSpace.Feel.of(it.raw.optJSONObject("feel")))
        }
        SoundSpace.prepare(list, words)
        // Energy against the whole library, for radio (sound.js prepareFeel).
        SoundSpace.prepareFeel(list)
        val s = Space(list)
        space = s
        val h = list.count { it.clap != null && it.eg != null }
        main.post { heard = h; songs = list.size; version++ }
        return s
    }

    private fun keep(id: String, update: (JSONObject) -> Unit) {
        val snapshot = synchronized(local) {
            update(local.getOrPut(id) { JSONObject() })
            JSONObject().apply { for ((k, v) in local) put(k, v) }.toString()
        }
        val tmp = File(heardFile.path + ".tmp")
        tmp.writeText(snapshot)
        tmp.renameTo(heardFile)
    }

    /* --------------------------------------------------------- the ears */

    private fun ears(): Ears {
        main.removeCallbacks(drop)
        return ears ?: Ears(dir, threads = 2).also { ears = it }
    }
    /** The models leave memory a while after the last use. */
    private fun release(afterMs: Long = 90_000) { main.removeCallbacks(drop); main.postDelayed(drop, afterMs) }

    private fun docText(t: Track): String {
        val title = t.raw.optString("title").ifBlank { "none" }
        val rest = listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "song" }
        return "title: $title | text: $rest"
    }

    /**
     * One step of listening, on the worker: the next song this phone has
     * stored and nobody has heard, else the next 16 names. False when there
     * is nothing left to do (or the models are not here).
     */
    private fun step(stop: () -> Boolean): Boolean {
        if (!on || !Models.allReady(dir)) return false
        val tracks = app.library.now.tracks
        val next = tracks.firstOrNull { needsHearing(it) && Mirror.localFile(it.id, it.ext) != null }
        if (next != null) {
            main.post { hearing = next.title }
            try {
                val meter = if (EdgeMeter.needed(next.raw)) EdgeMeter(next.loud) else null
                val clips = Decode.clips(Mirror.localFile(next.id, next.ext)!!, stop, meter)
                if (meter != null && !stop()) Peaks.listened(next, meter)
                if (stop()) return true
                val e = ears()
                val clap = field(next, "clap") ?: e.clap(clips.clap)
                val eg = field(next, "eg") ?: e.gemmaAudio(clips.eg)
                keep(next.id) { it.put("clap", pack(clap)).put("eg", pack(eg)).remove("sent") }
                // A failed drawing or upload must never mark good audio as unplayable.
                if (!stop()) runCatching { kotlinx.coroutines.runBlocking { ArtCovers.indexed(next, clap, eg) } }
                    .onFailure { android.util.Log.w("StillMusic", "cover indexing", it) }
            } catch (err: Exception) {
                if (stop()) return true
                android.util.Log.w("StillMusic", "listening failed: ${next.title}", err)
                // This phone could not hear it (a format its decoders lack); another device may.
                keep(next.id) { it.put("heardFailed", true) }
            }
            main.post { hearing = "" }
            return true
        }
        val names = tracks.filter { needsName(it) }.take(16)
        if (names.isNotEmpty()) {
            val vecs = ears().gemma(names.map(::docText), query = false)
            names.forEachIndexed { i, t -> keep(t.id) { it.put("name", pack(vecs[i])).remove("sent") } }
            return true
        }
        return false
    }

    /** A listening pass: song after song until done or stopped, then share and recluster. Blocks; the job's thread. */
    fun pass(stop: () -> Boolean) {
        var did = false
        try {
            while (on && !stop()) {
                val more = worker.submit<Boolean> { step { !on || stop() } }.get()
                if (!more) break
                did = true
            }
        } finally {
            main.post { hearing = "" }
            worker.execute { release(5_000) }
        }
        if (did) refresh()
        runCatching { share() }
    }

    /** The vibe words as vectors, made here once and kept (sound.js vibeWords). */
    private fun readWords(): SoundSpace.Words? = runCatching {
        val j = JSONObject(wordsFile.readText())
        if (j.optString("sig") != SoundSpace.SIGNATURE) return null
        fun list(k: String) = j.getJSONArray(k).let { a -> (0 until a.length()).map { unpack(a.getString(it))!! } }
        SoundSpace.Words(list("clap"), list("eg"))
    }.getOrNull()

    val needsWords get() = words == null

    /** Precomputed text vectors give home-only phones the same sound descriptions. */
    fun acceptWords(j: JSONObject) {
        if (j.optString("sig") != SoundSpace.SIGNATURE) return
        worker.execute {
            if (words != null) return@execute
            runCatching {
                fun list(key: String, size: Int) = j.getJSONArray(key).let { a ->
                    require(a.length() == SoundSpace.VIBES.size)
                    List(a.length()) { unpack(a.getString(it))!!.also { v -> require(v.size == size && v.all(Float::isFinite)) } }
                }
                val accepted = SoundSpace.Words(list("clap", 512), list("eg", 768))
                wordsFile.writeText(j.toString())
                words = accepted
                main.post { Sound.libraryChanged(app.library) }
            }
        }
    }

    private fun makeWords(): SoundSpace.Words {
        words?.let { return it }
        val e = ears()
        val clap = e.clapText(SoundSpace.VIBES.map(SoundSpace::clapPrompt))
        val eg = e.gemma(SoundSpace.VIBES.map(SoundSpace::gemmaPrompt), query = true)
        val j = JSONObject().put("sig", SoundSpace.SIGNATURE)
            .put("clap", JSONArray(clap.map(::pack))).put("eg", JSONArray(eg.map(::pack)))
        wordsFile.writeText(j.toString())
        return SoundSpace.Words(clap, eg).also { words = it }
    }

    /** Makes the vibe words if needed, then has the library reclustered. */
    fun refresh() {
        worker.execute {
            if (on && words == null && Models.allReady(dir)) runCatching { makeWords() }.onFailure { android.util.Log.w("StillMusic", "vibe words failed", it) }
            release()
            main.post { Sound.libraryChanged(app.library) }
        }
    }

    /**
     * Search by description ("soft female vocals", "kpop"): the words heard
     * by both models here, songs ranked by sound and name (sound.js
     * byDescription). Answers on the main thread; empty without models.
     */
    fun describe(q: String, done: (List<String>) -> Unit) {
        if (!on || models != "ready" || q.isBlank()) { done(emptyList()); return }
        worker.execute {
            val ids = runCatching {
                check(on)
                val e = ears()
                val c = e.clapText(listOf("$q music"))[0]
                val g = e.gemma(listOf(q), query = true)[0]
                SoundSpace.byDescription(space.songs, c, g).map { it.id }
            }.getOrDefault(emptyList())
            release()
            main.post { done(ids) }
        }
    }

    /* ---------------------------------------------------- home, if any */

    /** What this phone heard that home lacks goes there, like the desktop's (POST /api/changes tracks). */
    fun share() {
        val base = Sync.base ?: return
        val token = Sync.token ?: return
        val byId = app.library.now.byId
        val out = JSONArray()
        val sent = ArrayList<String>()
        synchronized(local) {
            for ((id, h) in local) {
                val t = byId[id] ?: continue
                if (h.optBoolean("sent")) continue
                val o = JSONObject().put("id", id)
                for (k in listOf("clap", "eg", "name")) if (h.has(k) && !t.raw.has(k)) o.put(k, h.getString(k))
                if (o.length() > 1) { out.put(o); sent += id }
            }
        }
        if (out.length() == 0) return
        Home.request(base, "/api/changes", token, "POST", JSONObject().put("tracks", out))
        sent.forEach { id -> keep(id) { it.put("sent", true) } }
        main.post { Sync.soon() }
    }

    /* ---------------------------------------------------------- models */

    private fun updateFiles(problem: Boolean = false) {
        val ready = Models.allReady(dir)
        val bytes = Models.have(dir)
        main.post {
            modelBytes = bytes
            models = when { ready -> "ready"; problem -> "problem"; else -> "missing" }
        }
    }

    /** Only the charging job may download. Serialise deletion with an interrupted transfer. */
    fun fetch(stop: () -> Boolean): Boolean = synchronized(files) {
        fun stopped() = !on || stop() || !app.getSystemService(android.os.BatteryManager::class.java).isCharging
        if (stopped()) return false
        main.post { if (on) models = "getting" }
        val ok = runCatching {
            Models.fetch(dir, Sync.base, Sync.token, ::stopped) { b -> main.post { modelBytes = b } }
        }.getOrDefault(false)
        updateFiles(!ok && !stopped())
        if (ok && on) refresh()
        ok
    }

    /** Keep the files until Undo actually expires, including TalkBack and held toasts. */
    fun offerRemoval() {
        if (on || removing || modelBytes == 0L) return
        val ticket = ++removal
        removing = true
        Toasts.undoable(app.getString(R.string.models_removing),
            undo = { if (ticket == removal) { removal++; removing = false } },
            commit = {
                if (!on && ticket == removal) worker.execute {
                    synchronized(files) {
                        if (!on && ticket == removal) {
                            ears?.close()
                            ears = null
                            Models.remove(dir)
                            updateFiles()
                        }
                    }
                    main.post {
                        if (ticket == removal) removing = false
                        if (on) schedule()
                    }
                }
            })
    }
}

/**
 * Listening in the background: only while charging and idle, at the lowest
 * priority, one song at a time. Stopped by the system, it stops after the
 * song in hand and resumes next time where it left off.
 */
class ListenJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Thread {
            runCatching { Listening.pass { stopped } }
            jobFinished(params, false)
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { stopped = true; return true }

    companion object {
        private const val ID = 4748

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return
            val b = JobInfo.Builder(ID, ComponentName(context, ListenJob::class.java))
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .setPeriodic(TimeUnit.HOURS.toMillis(1))
                .setPersisted(true)
            if (Build.VERSION.SDK_INT >= 33) b.setPriority(JobInfo.PRIORITY_MIN)
            jobs.schedule(b.build())
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}

/** The models, fetched in the background once: on Wi-Fi unless Settings allows mobile data, resuming where a try stopped. */
class ModelsJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Thread {
            val ok = runCatching { Listening.fetch { stopped } }.getOrDefault(false)
            jobFinished(params, !ok && !stopped)
        }.apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { stopped = true; return true }

    companion object {
        private const val ID = 4749

        fun schedule(context: Context, mobile: Boolean) {
            if (Models.allReady(File(context.filesDir, "models"))) return
            val jobs = context.getSystemService(JobScheduler::class.java)
            val network = if (mobile) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED
            @Suppress("DEPRECATION")
            if (jobs.getPendingJob(ID)?.let { it.networkType == network && it.isRequireCharging } == true) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, ModelsJob::class.java))
                    .setRequiredNetworkType(network)
                    .setRequiresCharging(true)
                    .setRequiresStorageNotLow(true)
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(10), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build()
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
