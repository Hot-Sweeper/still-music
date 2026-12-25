package app.still.music

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Missing songs, looked up ahead (app.js lookAheadWanted, December 2026: "aren't they online?").
 * While Missing songs or a playlist with missing rows is open, each missing song is matched against the music
 * sources one at a time, quietly (Sources.matchWanted in the background: home warms no previews), and the answer
 * is kept on this phone for three days: Found (with the E when the source marks it explicit), Not found, or after
 * a Get that went wrong Age-restricted (sign in once) or Download failed. Get then uses the found song at once.
 * Nothing is downloaded until Get is pressed. Where music comes from (Settings) is respected: with no source that
 * can find and keep songs, nothing is looked up. A page that closes takes its songs out of the line.
 */
object MissingLookup {
    /** What the sources answered for one song: the song found and where ("home" or a plugin's id), or why not. */
    data class Note(val at: Long, val song: WebSong? = null, val where: String? = null, val why: String? = null) {
        /** The words under the name. */
        val answer: Answer get() = when {
            why == ADULT -> Answer.Adult
            why == FAILED -> Answer.Failed
            song != null -> Answer.Found
            else -> Answer.None
        }
        val explicit: Boolean get() = song?.explicit == true && answer != Answer.None

        fun toJson(): JSONObject = JSONObject().put("at", at).apply {
            song?.let { put("song", it.raw) }; where?.let { put("where", it) }; why?.let { put("why", it) }
        }

        companion object {
            fun from(o: JSONObject) = Note(o.optLong("at"), o.optJSONObject("song")?.let(WebSong::from),
                o.optString("where").ifBlank { null }, o.optString("why").ifBlank { null })
        }
    }

    enum class Answer { Found, None, Adult, Failed }

    const val NONE = "none"
    const val ADULT = "adult"
    const val FAILED = "failed"
    /** An answer stays this long; Age-restricted and Download failed stay until a Get goes well. */
    const val FRESH_MS = 3 * 86_400_000L

    /** By Web.wantKey; Compose reads it, so a row's line follows the answer. */
    val notes = mutableStateMapOf<String, Note>()

    /** Tests answer without a source, set the clock and say whether sources can be used. */
    internal var lookHook: ((PlaylistItem) -> Pair<WebSong, String>?)? = null
    internal var now: () -> Long = System::currentTimeMillis
    internal var usable: () -> Boolean = { Sources.canFind && Sources.canKeep }
    /** Between two lookups, so the source stays quick for everything else. */
    internal var pauseMs = 300L

    private val lock = Any()
    /** The open pages and their missing songs, in the order they were opened. */
    private val watching = LinkedHashMap<Any, List<PlaylistItem>>()
    /** Asked in this run (the answer reaches [notes] a moment later, on the main thread). */
    private val asked = HashSet<String>()
    private val running = AtomicBoolean(false)
    private var loaded = false

    internal val file: File get() = File(StillMusicApp.instance.filesDir, "missing-check.json")

    fun note(item: PlaylistItem): Note? { load(); return notes[Web.wantKey(item)] }

    /** The song found ahead for Get, with where it was found. */
    fun known(item: PlaylistItem): Pair<WebSong, String>? = note(item)?.let { n -> n.song?.let { s -> n.where?.let { s to it } } }

    /** A page with these missing songs is open ([owner] closes it with [stop]). */
    fun lookAhead(owner: Any, items: List<PlaylistItem>) {
        load()
        synchronized(lock) { watching[owner] = items }
        if (items.isNotEmpty()) start()
    }

    /** The page closed: its songs leave the line (a song another open page shows stays). */
    fun stop(owner: Any) { synchronized(lock) { watching.remove(owner); if (watching.isEmpty()) asked.clear() } }

    private fun needs(it: PlaylistItem, at: Long): Boolean {
        val key = Web.wantKey(it)
        if (key in asked || Web.getting[key] == true) return false
        val n = notes[key] ?: return true
        return n.why != ADULT && n.why != FAILED && at - n.at >= FRESH_MS
    }

    private fun next(): PlaylistItem? = synchronized(lock) {
        val at = now()
        watching.values.asSequence().flatten().firstOrNull { needs(it, at) }?.also { asked += Web.wantKey(it) }
    }

    private fun start() {
        if (!usable() || !running.compareAndSet(false, true)) return
        StillMusicApp.io {
            var away = false
            try {
                while (usable()) {
                    val it = next() ?: break
                    val got = try {
                        val hook = lookHook
                        if (hook != null) hook(it) else Sources.matchWanted(it, background = true)
                    } catch (e: Exception) {
                        // The home or the source is away: tried again next time a page opens.
                        android.util.Log.w("StillMusic", "look-ahead ${it.title}: ${e.message}")
                        away = true
                        break
                    }
                    val n = if (got != null) Note(now(), slim(got.first), got.second) else Note(now(), why = NONE)
                    StillMusicApp.instance.main.post { put(Web.wantKey(it), n) }
                    if (pauseMs > 0) Thread.sleep(pauseMs)
                }
            } finally { running.set(false) }
            // A page that opened just as the line ran out.
            if (!away && synchronized(lock) { val at = now(); watching.values.any { l -> l.any { needs(it, at) } } }) start()
        }
    }

    /**
     * After a Get: kept, the answer goes; nothing fitted, Not found; found but not kept, Age-restricted when the
     * source says so ("age-restricted", "signed-in account"), else Download failed (app.js getSong).
     */
    fun afterGet(item: PlaylistItem, kept: Track?, found: Pair<WebSong, String>?, error: Throwable?) {
        load()
        val key = Web.wantKey(item)
        when {
            kept != null -> put(key, null)
            found == null && error == null -> put(key, Note(now(), why = NONE))
            found != null -> put(key, Note(now(), slim(found.first), found.second, if (error != null && adult(error)) ADULT else FAILED))
        }
    }

    internal fun adult(e: Throwable) = Regex("age.restricted|signed-in account", RegexOption.IGNORE_CASE).containsMatchIn(e.message.orEmpty())

    /** A found song small enough to keep: no sound vectors. */
    private fun slim(x: WebSong): WebSong = WebSong.from(JSONObject(x.raw.toString()).apply { remove("clap"); remove("eg") })

    private fun put(key: String, n: Note?) {
        if (n == null) notes.remove(key) else notes[key] = n
        save()
    }

    private fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val f = file
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            val at = now()
            for (k in o.keys()) {
                val n = Note.from(o.getJSONObject(k))
                // Long past answers are dropped; the ones a Get left stay until a Get goes well.
                if (n.why == ADULT || n.why == FAILED || at - n.at < FRESH_MS * 4) notes[k] = n
            }
        }
    }

    private fun save() {
        val o = JSONObject()
        for ((k, n) in notes) o.put(k, n.toJson())
        val text = o.toString()
        StillMusicApp.io {
            synchronized(this) {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(text)
                tmp.renameTo(file)
            }
        }
    }

    /** Tests start clean. */
    internal fun reset() {
        synchronized(lock) { watching.clear(); asked.clear() }
        notes.clear(); loaded = true
        runCatching { file.delete() }
    }
}
