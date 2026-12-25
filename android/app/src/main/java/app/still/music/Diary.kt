package app.still.music

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.HandlerThread
import app.still.music.listen.Fits
import app.still.music.listen.Listening
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** The one low priority thread the diary, the log and what fits each song are read and written on. */
internal object Quiet {
    val handler by lazy { Handler(HandlerThread("signals").apply { priority = Thread.MIN_PRIORITY; start() }.looper) }

    /** Runs [f] on the thread and waits for it (tests, and a write that must be done before the app is left). */
    fun <T> wait(f: () -> T): T? {
        if (Thread.currentThread() === handler.looper.thread) return f()
        val task = FutureTask(f)
        handler.post(task)
        return runCatching { task.get(5, TimeUnit.SECONDS) }.getOrNull()
    }
}

/**
 * Every touch, kept (docs/signals.md "The diary", app/diary.js; 25 December 2026: "it should really collect data,
 * every single small interaction"). One row a touch, [at, kind, song or null, details or null], also those nothing is
 * learned from yet. On this phone only, written only while Learn what I like is on and deleted when it is turned off;
 * never sent anywhere. At most [DAYS] days and [ROWS] rows.
 *
 * Its own small SQLite file (`diary.db`), not a file appended to: old rows go by a range of time or of row ids without
 * rewriting what stays (a file of 300,000 rows would be written anew each time it is trimmed), the last 90 days of the
 * kinds that are learned from are read at a start with an index, and a batch is one transaction. The library's own
 * files are left alone. Rows wait in memory and go in together: at most one write in [WAIT_MS] while something happens,
 * none while nothing does (no timer runs then), and at once when the app goes to the background. Never on the main
 * thread, no wakeups of its own.
 */
object Diary {
    const val DAYS = 400
    const val ROWS = 300_000
    /** How long rows wait to go in together. */
    const val WAIT_MS = 4_000L
    private const val DAY = 86_400_000L
    private const val NAME = "diary.db"

    /** A row as written: [x] the details as JSON text. */
    class Row(val at: Long, val kind: String, val id: String?, val x: String?)

    private class Helper(context: Context) : SQLiteOpenHelper(context, NAME, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE rows (at INTEGER NOT NULL, kind TEXT NOT NULL, id TEXT, x TEXT)")
            db.execSQL("CREATE INDEX rows_at ON rows (at)")
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit
    }

    private var helper: Helper? = null
    private var owner: StillMusicApp? = null
    private val waiting = ArrayList<Row>()
    private var due = false
    @Volatile private var count = 0
    /** Batches written, for tests and the battery check. */
    @Volatile internal var writes = 0; private set

    /** Only on [Quiet]: the database of this app instance (tests start a new one each). */
    private fun db(): SQLiteDatabase {
        val app = StillMusicApp.instance
        if (owner !== app) { runCatching { helper?.close() }; helper = Helper(app); owner = app; count = 0 }
        return helper!!.writableDatabase
    }

    /** One touch: [kind], the song it was about, and [x], a few plain values (a map, a list, a number or a word). */
    fun note(kind: String, id: String? = null, x: Any? = null) {
        if (!Recommendations.enabled) return
        val row = Row(Profile.clock(), kind, id, x?.let(::json))
        synchronized(waiting) {
            waiting += row
            if (!due) { due = true; Quiet.handler.postDelayed(write, WAIT_MS) }
        }
    }

    private val write = Runnable { writeNow() }

    private fun writeNow() {
        val rows = synchronized(waiting) { due = false; ArrayList(waiting).also { waiting.clear() } }
        if (rows.isEmpty() || !Recommendations.enabled) return
        runCatching {
            val db = db()
            db.beginTransaction()
            try {
                val v = ContentValues(4)
                for (r in rows) {
                    v.clear(); v.put("at", r.at); v.put("kind", r.kind); v.put("id", r.id); v.put("x", r.x)
                    db.insert("rows", null, v)
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            count += rows.size
            writes++
        }
    }

    /** Written now, without waiting (the app goes to the background, the player goes away). */
    fun flush() {
        synchronized(waiting) { if (!due && waiting.isEmpty()) return; Quiet.handler.removeCallbacks(write); due = false }
        Quiet.handler.post(write)
    }

    /** Written now and waited for (tests). */
    internal fun flushNow() { Quiet.handler.removeCallbacks(write); Quiet.wait { writeNow() } }

    /** Once a start, on [Quiet]: old rows go, and the count is known. */
    internal fun tidy() {
        runCatching {
            val db = db()
            db.delete("rows", "at < ?", arrayOf((Profile.clock() - DAYS * DAY).toString()))
            count = android.database.DatabaseUtils.queryNumEntries(db, "rows").toInt()
            if (count > ROWS) {
                db.execSQL("DELETE FROM rows WHERE rowid IN (SELECT rowid FROM rows ORDER BY rowid LIMIT ${count - ROWS})")
                count = ROWS
            }
        }
    }

    /** On [Quiet]: the rows since [at], oldest first, only [kinds] when given, at most the last [limit]. */
    internal fun since(at: Long, kinds: Set<String>? = null, limit: Int = Int.MAX_VALUE): List<Row> {
        val out = ArrayList<Row>()
        runCatching {
            val where = StringBuilder("at >= ?")
            val args = arrayListOf(at.toString())
            if (kinds != null) { where.append(" AND kind IN (").append(kinds.joinToString(",") { "?" }).append(")"); args += kinds }
            db().query("rows", arrayOf("at", "kind", "id", "x"), where.toString(), args.toTypedArray(), null, null, "rowid DESC", limit.takeIf { it < Int.MAX_VALUE }?.toString()).use { c ->
                while (c.moveToNext()) out += Row(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))
            }
        }
        out.reverse()
        return out
    }

    /** Rows kept, those waiting included. */
    val rows get() = count + synchronized(waiting) { waiting.size }

    /** Learning was turned off: nothing stays, the file goes too. */
    fun forget() {
        synchronized(waiting) { waiting.clear(); due = false }
        Quiet.handler.removeCallbacks(write)
        count = 0
        Quiet.handler.post {
            runCatching { helper?.close() }
            helper = null; owner = null; count = 0
            runCatching { StillMusicApp.instance.deleteDatabase(NAME) }
        }
    }

    /** The size of the file now (tests and the size check). */
    internal fun bytes(): Long = Quiet.wait { File(StillMusicApp.instance.getDatabasePath(NAME).path).length() } ?: 0L

    /** Small plain data as JSON text. */
    internal fun json(x: Any): String = when (x) {
        is Map<*, *> -> JSONObject(x.filterValues { it != null }).toString()
        is List<*> -> JSONArray(x).toString()
        is String -> JSONObject.quote(x)
        is Float -> num(x.toDouble())
        is Double -> num(x)
        else -> x.toString()
    }
    private fun num(d: Double): String = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
}

/**
 * What fits each song, kept as the desktop keeps its store key `fits` (docs/signals.md): `{ use, songs: { id: { s, r,
 * c, o, at } } }` in `files/fits.json`. Read once, the first time a song's speed is asked while Speed and reverb in the
 * player is on (before that it costs nothing); written on [Quiet] after a song ended with something new.
 */
internal object FitsFile : Fits.Store {
    private val file get() = File(StillMusicApp.instance.filesDir, "fits.json")
    private var made: Fits? = null
    private var owner: StillMusicApp? = null

    /** The phone's Fits, made on first use with what the file holds. */
    val fits: Fits get() = synchronized(this) {
        val app = StillMusicApp.instance
        if (made == null || owner !== app) {
            owner = app
            made = Fits(this, { Recommendations.enabled }, { Listening.space.byId[it] }, { Profile.clock() })
        }
        made!!
    }

    override fun load(): Fits.State? = runCatching { if (file.isFile) decode(file.readText()) else null }.getOrNull()

    override fun save(state: Fits.State?) {
        val text = state?.let(::encode)
        Quiet.handler.post {
            runCatching {
                if (text == null) file.delete()
                else File(file.path + ".tmp").apply { writeText(text); renameTo(file) }
            }
        }
    }

    /** Tests: written and read again on next use. */
    internal fun reload() { Quiet.wait { }; synchronized(this) { made = null } }

    internal fun encode(v: Fits.State): String {
        val songs = JSONObject()
        for ((id, f) in v.songs) songs.put(id, JSONObject().apply {
            f.s?.let { put("s", JSONArray().put(it.first).put(it.second)) }
            f.r?.let { put("r", JSONArray().put(it.first).put(it.second)) }
            f.c?.let { put("c", JSONArray().put(it.first).put(it.second).put(it.third)) }
            if (f.o > 0) put("o", f.o)
            put("at", f.at)
        })
        return JSONObject().put("use", v.use).put("songs", songs).toString()
    }

    internal fun decode(text: String): Fits.State {
        val o = JSONObject(text)
        val state = Fits.State(o.optBoolean("use", true))
        val songs = o.optJSONObject("songs") ?: return state
        fun pair(a: JSONArray?) = a?.takeIf { it.length() >= 2 }?.let { it.optDouble(0) to it.optLong(1) }
        for (id in songs.keys()) {
            val f = songs.optJSONObject(id) ?: continue
            state.songs[id] = Fits.Entry(pair(f.optJSONArray("s")), pair(f.optJSONArray("r")),
                f.optJSONArray("c")?.takeIf { it.length() >= 3 }?.let { Triple(it.optDouble(0), it.optDouble(1), it.optInt(2)) },
                f.optInt("o", 0), f.optLong("at", 0))
        }
        return state
    }
}
