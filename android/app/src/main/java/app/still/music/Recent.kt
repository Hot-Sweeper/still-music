package app.still.music

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * What was opened or played from search lately, newest first: songs from the
 * library, songs a music source found (kept with what the source said about
 * them, so they show and play again without searching), artists and albums.
 * On this phone only, never synced. The same in every Where music comes from
 * setting: a found song plays from wherever finds it now (Sources).
 */
object Recent {
    const val MAX = 20

    data class Entry(val kind: String, val id: String, val raw: JSONObject? = null) {
        val key: String get() = "$kind:$id"
        override fun equals(other: Any?) = other is Entry && other.key == key
        override fun hashCode() = key.hashCode()

        companion object {
            const val SONG = "song"
            const val FOUND = "found"
            const val ARTIST = "artist"
            const val ALBUM = "album"
            private val KINDS = setOf(SONG, FOUND, ARTIST, ALBUM)
            fun song(id: String) = Entry(SONG, id)
            fun found(x: WebSong) = Entry(FOUND, "${x.prefix}:${x.id}", JSONObject(x.raw.toString()).apply { remove("have"); put("prefix", x.prefix) })
            fun artist(name: String) = Entry(ARTIST, name)
            fun album(key: String) = Entry(ALBUM, key)
            fun valid(kind: String, id: String, raw: JSONObject?) = kind in KINDS && id.isNotBlank() && id.length <= 400 && (kind != FOUND || raw != null)
        }
    }

    /* ------------------------------------------------------------ the rules */

    /** [e] first, any older copy of it gone, at most [max]. */
    fun put(list: List<Entry>, e: Entry, max: Int = MAX): List<Entry> = (listOf(e) + list.filter { it != e }).take(max)

    fun encode(list: List<Entry>): String = JSONArray().apply {
        for (e in list) put(JSONObject().put("k", e.kind).put("id", e.id).apply { e.raw?.let { put("raw", it) } })
    }.toString()

    /** What was saved, leaving out anything it cannot read (an older or broken list is never an error). */
    fun decode(text: String?): List<Entry> {
        val a = runCatching { JSONArray(text ?: "[]") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Entry>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val kind = o.optString("k"); val id = o.optString("id"); val raw = o.optJSONObject("raw")
            if (!Entry.valid(kind, id, raw)) continue
            val e = Entry(kind, id, raw)
            if (e !in out) out += e
            if (out.size == MAX) break
        }
        return out
    }

    /* ------------------------------------------------------------ on this phone */

    private val prefs get() = StillMusicApp.instance.getSharedPreferences("still", Context.MODE_PRIVATE)
    private var loaded = false
    private val list = mutableStateListOf<Entry>()

    /** Newest first, read on first use. Compose state: Search redraws when it changes. */
    val items: List<Entry> get() { load(); return list }

    private fun load() {
        if (loaded) return
        loaded = true
        list.addAll(decode(prefs.getString(KEY, null)))
    }

    private fun save() { prefs.edit().putString(KEY, encode(list)).apply() }

    /** Opened or played from search (main thread). */
    fun opened(e: Entry) { set(put(items, e)) }

    /** Gone from the list; the index it had, for undo. */
    fun remove(e: Entry): Int {
        val at = items.indexOf(e)
        if (at >= 0) { list.removeAt(at); save() }
        return at
    }

    /** Back where it was (undo). */
    fun restore(e: Entry, at: Int) {
        if (e in items) return
        list.add(at.coerceIn(0, list.size), e)
        while (list.size > MAX) list.removeAt(list.lastIndex)
        save()
    }

    fun set(entries: List<Entry>) {
        load()
        list.clear(); list.addAll(entries.distinct().take(MAX)); save()
    }

    private const val KEY = "recent-finds"
}
