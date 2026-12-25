package app.still.music

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Every song at home, stored on the phone: the app's own storage
 * (files/songs/<id>.<ext>, covers in files/covers/<id>), so songs play
 * offline. Home's light list (/api/files) says what belongs here; what is
 * missing downloads one song at a time, resuming from a .part file, and what
 * home deleted goes away. It runs while the app is open (after every sync)
 * and in the background as a periodic job (MirrorJob), on mobile data too
 * unless Settings keeps it to Wi-Fi; a pass that waits for Wi-Fi runs again the
 * moment it is back (MirrorJob.soon). The newest songs come
 * first. The player plays a stored song from its file (Streaming,
 * PlaybackService), else it streams from home, and a song streamed whole is
 * kept here too (adopt).
 */
object Mirror {
    private val app get() = StillMusicApp.instance
    private val prefs get() = app.getSharedPreferences("mirror", Context.MODE_PRIVATE)
    val songs: File get() = File(app.filesDir, "songs").apply { mkdirs() }
    val covers: File get() = File(app.filesDir, "covers").apply { mkdirs() }
    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    /** Kept free on the phone besides the song itself. */
    private const val KEEP_FREE = 1L shl 30

    @Volatile private var done = 0
    @Volatile private var total = 0
    @Volatile private var title = ""
    @Volatile private var problem = ""

    /** What the screens show: how many songs are here, what is coming, why it waits. */
    var shownDone by mutableIntStateOf(0); private set
    var shownTotal by mutableIntStateOf(0); private set
    var shownTitle by mutableStateOf(""); private set
    var shownProblem by mutableStateOf(""); private set
    /** Bumped whenever a song file arrives or leaves, so players pick the local copy. */
    var stored by mutableIntStateOf(0); private set
    val on get() = prefs.getBoolean("on", true)
    /** On unless switched off: new songs reach the phone at once, on mobile data too. Stored only when changed. */
    val mobile get() = prefs.getBoolean("mobile", true)

    /** Home, the switches: what to keep. Unset arguments stay as they are. */
    fun configure(base: String? = null, token: String? = null, on: Boolean? = null, mobile: Boolean? = null) {
        prefs.edit().apply {
            if (base != null) putString("base", base)
            if (token != null) HomeToken.write(this, "token", token)
            if (on != null) putBoolean("on", on)
            if (mobile != null) putBoolean("mobile", mobile)
            if (on == false && base == null) { remove("base"); HomeToken.write(this, "token", null) }
        }.apply()
        if (this.on) {
            MirrorJob.schedule(app, this.mobile)
            kick()
        } else {
            MirrorJob.cancel(app)
            worker.execute { synchronized(lock) { clear() } }
        }
        tell()
    }

    /** A pass now, on the mirror's own thread. */
    fun kick() {
        worker.execute { runCatching { pass { false } } }
    }

    /** One pass; true when every song is here. The job calls it on its own thread. */
    fun pass(stop: () -> Boolean): Boolean = synchronized(lock) { once(stop) }

    private fun tell(changed: Boolean = false) {
        val d = done; val t = total; val ti = title; val p = problem
        app.main.post {
            shownDone = d; shownTotal = t; shownTitle = ti; shownProblem = p
            if (changed) stored++
        }
    }

    /**
     * A song the player streamed whole (Streaming.keep), kept like one the mirror fetched. [whole] is
     * moved in only complete, so the player never reads a song cut short.
     */
    fun adopt(id: String, ext: String, whole: File): Boolean {
        if (!on || !id.matches(safeId) || !ext.matches(Regex("[a-z0-9]{1,5}"))) return false
        val dest = File(songs, "$id.$ext")
        if (!whole.renameTo(dest)) return false
        tell(true)
        return true
    }

    /** The stored copy of a song, when it is here. */
    private val safeId = Regex("[\\w-]{6,64}")
    fun localFile(id: String, ext: String): File? = if (!id.matches(safeId)) null else File(songs, "$id.$ext").takeIf { it.isFile }

    private fun clear() {
        songs.listFiles()?.forEach { if (!OwnSongs.has(it.name.substringBefore('.'))) it.delete() }
        covers.listFiles()?.forEach { if (!OwnSongs.has(it.name)) it.delete() }
        coversChanged()
        done = 0; total = 0; title = ""; problem = ""
        tell(true)
    }

    private data class Song(val id: String, val name: String, val title: String, val size: Long, val cover: Boolean)

    private fun once(stop: () -> Boolean): Boolean {
        if (!prefs.getBoolean("on", true)) return true
        val base = prefs.getString("base", null) ?: return true
        val token = HomeToken.read(prefs, "token") ?: return true
        problem = ""

        val list = try {
            fetchList(base, token)
        } catch (e: Exception) {
            problem = "away"
            tell()
            return false
        }
        val want = list.associateBy { it.id }

        // What home no longer has (or what the page keeps itself) goes.
        var removed = false
        songs.listFiles()?.forEach { f ->
            val id = f.name.substringBefore('.')
            // Songs this phone kept itself are never the mirror's to delete (OwnSongs).
            val keep = OwnSongs.has(id) || (want[id]?.let { f.name == it.name || f.name == it.name + ".part" } ?: false)
            if (!keep) { f.delete(); removed = true }
        }
        covers.listFiles()?.forEach { f -> if (want[f.name]?.cover != true && !OwnSongs.has(f.name)) f.delete() }
        coversChanged()

        // Newest first: a song just added is on the phone before the old ones still missing.
        val snap = runCatching { app.library.now }.getOrNull()
        val missing = want.values.filter { !File(songs, it.name).exists() }.sortedByDescending { snap?.track(it.id)?.added ?: 0L }
        total = want.size
        done = total - missing.size
        tell(removed)

        for (song in missing) {
            if (stop()) break
            // Kept from the player meanwhile (adopt): nothing to fetch.
            if (File(songs, song.name).exists()) { done++; tell(true); continue }
            if (metered() && !mobile) { problem = "wifi"; break }
            if (songs.usableSpace < song.size + KEEP_FREE) { problem = "full"; break }
            title = song.title.ifBlank { song.name }
            tell()
            try {
                val coverFile = File(covers, song.id)
                if (song.cover && !coverFile.exists()) runCatching { get("$base/api/songs/${enc(song.id)}/cover", token, coverFile, 0, stop) }.also { coversChanged() }
                if (get("$base/api/songs/${enc(song.id)}", token, File(songs, song.name), song.size, stop)) {
                    done++
                    tell(true)
                }
            } catch (e: Exception) {
                if (!stop()) { problem = "away"; break }
            }
        }
        title = ""
        tell()
        // Waiting for Wi-Fi: again the moment it is back, not at the next hourly round.
        if (problem == "wifi") runCatching { MirrorJob.soon(app) }
        return problem.isEmpty() && done >= total
    }

    private fun fetchList(base: String, token: String): List<Song> {
        val c = open("$base/api/files", token)
        try {
            if (c.responseCode != 200) throw IOException("home answered ${c.responseCode}")
            val a = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("files")
            return (0 until a.length()).map { i ->
                val f = a.getJSONObject(i)
                val id = f.getString("id")
                val ext = f.optString("file").substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "bin"
                Song(id, "$id.$ext", f.optString("title"), f.optLong("size"), f.optBoolean("hasCover"))
            }.filter { it.id.matches(Regex("[\\w-]{6,64}")) }
        } finally {
            c.disconnect()
        }
    }

    /** Downloads into file, resuming a .part; false when home no longer has it. */
    private fun get(url: String, token: String, file: File, size: Long, stop: () -> Boolean): Boolean {
        val part = File(file.path + ".part")
        var have = if (part.exists()) part.length() else 0L
        if (size in 1 until have) { part.delete(); have = 0 }
        val c = open(url, token)
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        try {
            val code = c.responseCode
            if (code == 404) return false
            if (code == 416) { part.delete(); throw IOException("range") }
            if (code != 200 && code != 206) throw IOException("home answered $code")
            FileOutputStream(part, code == 206).use { out ->
                c.inputStream.use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (stop()) throw IOException("stopped")
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (size > 0 && part.length() != size) throw IOException("got ${part.length()} of $size bytes")
        if (!part.renameTo(file)) throw IOException("could not keep ${file.name}")
        return true
    }

    private fun open(url: String, token: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 60000
        setRequestProperty("Authorization", "Bearer $token")
        // Whole bytes, so Range and the size check mean what they say.
        setRequestProperty("Accept-Encoding", "identity")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun metered() = runCatching { app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true)

    /**
     * The stored covers' names, read from disk once and kept: covers are asked for while
     * screens are made, where even a quick look at the disk per row adds up.
     */
    @Volatile private var coverIndex: Set<String>? = null
    private fun coverIds(): Set<String> = coverIndex ?: (covers.list()?.toHashSet() ?: hashSetOf<String>()).also { coverIndex = it }
    /** Read the covers' names now (off the main thread), before a screen asks. */
    fun warmCovers() { coverIds() }
    internal fun coversChanged() { coverIndex = null }

    fun coverFile(id: String): File? = if (id !in coverIds() || !id.matches(safeId)) null else File(covers, id)
}

/** The mirror in the background: hourly, when the network allows, also with the app closed. */
class MirrorJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        Thread {
            runCatching { Mirror.pass { stopped } }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return true
    }

    companion object {
        private const val ID = 4747
        private const val SOON = 4751

        fun schedule(context: Context, mobile: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val network = if (mobile) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED
            @Suppress("DEPRECATION")
            if (jobs.getPendingJob(ID)?.networkType == network) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, MirrorJob::class.java))
                    .setRequiredNetworkType(network)
                    .setPeriodic(TimeUnit.HOURS.toMillis(1))
                    .setPersisted(true)
                    .build()
            )
        }

        /** One pass as soon as there is Wi-Fi (a pass stopped to wait for it). */
        fun soon(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(SOON) != null) return
            jobs.schedule(
                JobInfo.Builder(SOON, ComponentName(context, MirrorJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .build()
            )
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).run { cancel(ID); cancel(SOON) }
    }
}
