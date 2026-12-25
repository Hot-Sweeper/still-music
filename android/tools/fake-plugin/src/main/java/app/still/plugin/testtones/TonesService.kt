package app.still.plugin.testtones

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import app.still.plugin.IStillPlugin
import app.still.plugin.IStillPluginCallback
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * A music source plugin for tests (contract 1, still-ecosystem/plugins/SPEC.md):
 * eight made up songs from its assets. A preview is written into its cache a
 * little at a time (about four seconds for a song), so Still Music has to
 * play it while it grows; progress events carry { uri, size, done }, the
 * answer comes when it is complete. Saving hands over a tagged file and a
 * cover. Files go out as content:// URIs of its own provider, readable by
 * the caller only (granted per call).
 */
class TonesService : Service() {
    private val work = Executors.newFixedThreadPool(4)
    private val running = ConcurrentHashMap<String, Future<*>>()
    /** Previews being written, by song id, so warm and stream share one copy. */
    private val writing = ConcurrentHashMap<String, Future<*>>()

    private data class Song(val id: String, val title: String, val seconds: Double)
    private val songs = listOf(
        Song("tone01", "Morning Tone", 34.0), Song("tone02", "Glass Steps", 34.0), Song("tone03", "Low Tide", 34.0),
        Song("tone04", "Paper Lanterns", 34.0), Song("tone05", "Night Bus", 34.0), Song("tone06", "Slow Orbit", 34.0),
        Song("tone07", "Morning Tone (Slowed)", 41.0), Song("tone08", "Copper Rain", 34.0),
    )
    private fun json(s: Song) = JSONObject().put("id", s.id).put("title", s.title).put("artist", "Test Tones").put("album", "Tones for Testing")
        .put("albumId", "tones-album").put("duration", s.seconds).put("explicit", false)

    private fun uriOf(kind: String, name: String): Uri = Uri.parse("content://$packageName.files/$kind/$name")

    override fun onBind(intent: Intent?): IBinder = object : IStillPlugin.Stub() {
        override fun hello(): String = JSONObject().put("contract", 1)
            .put("manifest", JSONObject(assets.open("still-plugin.json").bufferedReader().use { it.readText() })).toString()

        override fun call(id: String, method: String, json: String, cb: IStillPluginCallback) {
            // Who asked: files go to that app only.
            val caller = packageManager.getPackagesForUid(Binder.getCallingUid())?.firstOrNull() ?: return cb.error(id, "who is asking?")
            running[id] = work.submit {
                try {
                    val args = JSONObject(json)
                    val answer: Any? = when (method) {
                        "search" -> {
                            val words = args.optString("q").lowercase().split(Regex("\\s+")).filter { it.length > 1 && it != "test" && it != "tones" }
                            JSONArray(songs.filter { s -> words.isEmpty() || words.any { s.title.lowercase().contains(it) } }.take(args.optInt("n", 24)).map(::json))
                        }
                        "album" -> JSONObject().put("id", "tones-album").put("title", "Tones for Testing").put("artist", "Test Tones").put("year", "2026")
                            .put("type", "Album").put("cover", "").put("tracks", JSONArray(songs.map(::json))).put("versions", JSONArray())
                        "artist" -> JSONObject().put("id", "tones-artist").put("name", "Test Tones").put("image", "").put("about", "Made up for tests")
                            .put("top", JSONArray(songs.take(5).map(::json)))
                            .put("albums", JSONArray().put(JSONObject().put("id", "tones-album").put("title", "Tones for Testing")))
                            .put("singles", JSONArray()).put("similar", JSONArray())
                        "faces" -> JSONArray(List(args.optJSONArray("names")?.length() ?: 0) { JSONObject.NULL })
                        "lyrics" -> lyricsOf(args.optString("id"))
                        "warm" -> { args.optJSONArray("ids")?.let { a -> for (i in 0 until a.length()) preview(a.optString(i), null) }; true }
                        "stream" -> {
                            val sid = args.optString("id")
                            val f = preview(sid, null)
                            val uri = uriOf("stream", "$sid.opus")
                            grantUriPermission(caller, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            val size = assetSize(sid)
                            cb.progress(id, JSONObject().put("uri", uri.toString()).put("size", size).put("done", false).toString())
                            writing[sid]?.get()
                            JSONObject().put("uri", uri.toString()).put("size", f.length()).put("type", "audio/ogg").put("done", true)
                        }
                        "save" -> {
                            val song = args.getJSONObject("song")
                            val sid = song.optString("id")
                            val s = songs.firstOrNull { it.id == sid } ?: throw IllegalArgumentException("not-found")
                            for (p in listOf(0.0, 0.4, 0.8)) { cb.progress(id, JSONObject().put("phase", if (p == 0.0) "finding" else "downloading").put("p", p).toString()); Thread.sleep(250) }
                            val out = File(filesDir, "saved").apply { mkdirs() }.let { File(it, "$sid.opus") }
                            assets.open("songs/$sid.opus").use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                            val uri = uriOf("saved", "$sid.opus")
                            val cover = uriOf("cover", "cover.png")
                            grantUriPermission(caller, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            grantUriPermission(caller, cover, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            cb.progress(id, JSONObject().put("phase", "saving").put("p", 1.0).toString())
                            JSONObject().put("uri", uri.toString()).put("cover", cover.toString()).put("title", s.title).put("artist", "Test Tones")
                                .put("album", "Tones for Testing").put("format", "OPUS").put("quality", "24 kbps").put("lyrics", s.id == "tone01")
                        }
                        else -> throw IllegalArgumentException("unknown method $method")
                    }
                    cb.result(id, when (answer) { null -> "null"; is String -> JSONObject.quote(answer); else -> answer.toString() })
                } catch (e: InterruptedException) {
                    // Cancelled: nobody waits for an answer.
                } catch (e: Exception) {
                    val code = if (e.message == "not-found") "not-found" else null
                    runCatching { cb.error(id, JSONObject().put("message", e.message ?: "failed").apply { code?.let { put("code", it) } }.toString()) }
                } finally {
                    running.remove(id)
                }
            }
        }

        override fun cancel(id: String) { running.remove(id)?.cancel(true) }
    }

    private fun assetSize(sid: String): Long = assets.openFd("songs/$sid.opus").use { it.length }

    /** The preview file, written a little at a time on its own (once per song). */
    private fun preview(sid: String, done: (() -> Unit)?): File {
        if (songs.none { it.id == sid }) throw IllegalArgumentException("not-found")
        val f = File(cacheDir, "stream").apply { mkdirs() }.let { File(it, "$sid.opus") }
        writing.computeIfAbsent(sid) {
            if (f.length() == assetSize(sid)) return@computeIfAbsent work.submit { }
            f.delete()
            work.submit {
                assets.open("songs/$sid.opus").use { i ->
                    f.outputStream().use { o ->
                        val buf = ByteArray(8 * 1024)
                        while (true) {
                            val n = i.read(buf); if (n < 0) break
                            o.write(buf, 0, n); o.flush()
                            Thread.sleep(250)
                        }
                    }
                }
            }
        }
        // The file is there (maybe still empty) before anyone is told about it.
        while (!f.exists()) Thread.sleep(20)
        return f
    }

    private fun lyricsOf(sid: String): String = if (sid == "tone01") "[00:01.00] First light on the window\n[00:06.00] A tone that hums along\n[00:11.00] Nothing here but morning\n[00:16.00] And a short, small song\n[00:22.00] First light on the window\n[00:28.00] Hum it, then it's gone" else ""
}
