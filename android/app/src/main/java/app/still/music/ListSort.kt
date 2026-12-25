package app.still.music

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator

/**
 * How Library lists the playlists: the desktop's model (app.js sortedLists, December 2026) with the same keys,
 * so a person who knows one knows the other. Recently played (the default; lists never played follow, newest
 * first), Recently added, A to Z, or Your order, which a playlist moved by hand switches to: the order shown,
 * with the moved one in its new place, becomes Your order (`lib-order`, the playlists' ids); lists made since
 * come first, newest on top. How to sort is kept by the packs engine (`library.sort`, a pack may change it); Your
 * order stays on this device (`lib-sort` custom, `lib-order`, `list-played`), as on the desktop. Home's shelf keeps the lists as
 * they were made, as the desktop's home does.
 */
object ListSort {
    enum class By(val key: String) { Played("played"), Added("added"), Name("name"), Custom("custom") }

    private var prefs: SharedPreferences? = null

    var by by mutableStateOf(By.Played); private set
    /** Your order: the ids as they were placed. Ids of deleted lists stay, so an undone delete comes back in its place. */
    var order by mutableStateOf<List<String>>(emptyList()); private set
    /** When each playlist was last started (ms), for Recently played. */
    var played by mutableStateOf<Map<String, Long>>(emptyMap()); private set

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        // Played, Added and A to Z are kept by the packs engine (`library.sort`); Your order stays with this library here.
        Packed.follow("ListSort") { by = if (p.getString("lib-sort", null) == By.Custom.key) By.Custom else By.entries.firstOrNull { it.key == Packed.text("library.sort", "played") } ?: By.Played }
        order = runCatching { JSONArray(p.getString("lib-order", "[]")) }.getOrDefault(JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } }
        played = runCatching { JSONObject(p.getString("list-played", "{}") ?: "{}") }.getOrDefault(JSONObject()).let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }
    }

    private val collator: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
    private val runs = Regex("\\d+|\\D+")

    /** A to Z as the desktop has it (localeCompare, base letters, numbers by value: "Mix 2" before "Mix 10"). */
    val byName: Comparator<String> = Comparator { a, b ->
        val x = runs.findAll(a).map { it.value }.toList()
        val y = runs.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0'))
            else collator.compare(p, q)
            if (c != 0) return@Comparator c
        }
        x.size.compareTo(y.size)
    }

    /** The playlists in the chosen order. */
    fun sorted(lists: List<Playlist>, how: By = by, ids: List<String> = order, when_: Map<String, Long> = played): List<Playlist> {
        val newest = compareByDescending<Playlist> { it.created }
        return when (how) {
            By.Added -> lists.sortedWith(newest)
            By.Name -> lists.sortedWith(compareBy(byName) { it.name })
            By.Custom -> {
                val at = ids.withIndex().associate { (i, id) -> id to i }
                // Lists made since the order was set come first, newest on top.
                lists.sortedWith(compareBy<Playlist> { if (at[it.id] == null) 0 else 1 }.thenComparator { a, b ->
                    val ia = at[a.id]; val ib = at[b.id]
                    if (ia == null || ib == null) newest.compare(a, b) else ia.compareTo(ib)
                })
            }
            By.Played -> lists.sortedWith(compareByDescending<Playlist> { when_[it.id] ?: 0L }.then(newest))
        }
    }

    /** Chooses how to sort. Your order starts from the order shown, so choosing it changes nothing until a list is moved. */
    fun choose(next: By, lists: List<Playlist>) {
        if (next == By.Custom && by != By.Custom) keepOrder(sorted(lists).map { it.id })
        by = next
        if (next == By.Custom) prefs?.edit()?.putString("lib-sort", By.Custom.key)?.apply()
        else { prefs?.edit()?.remove("lib-sort")?.apply(); Packed.set("library.sort", next.key) }
    }

    /** A playlist moved by hand from [from] to [to] in the order shown: that order becomes Your order. */
    fun move(lists: List<Playlist>, from: Int, to: Int) {
        val ids = sorted(lists).map { it.id }.toMutableList()
        if (from !in ids.indices) return
        ids.add(to.coerceIn(0, ids.size - 1), ids.removeAt(from))
        keepOrder(ids)
        by = By.Custom
        prefs?.edit()?.putString("lib-sort", By.Custom.key)?.apply()
    }

    /** A playlist started: it is the most recently played. */
    fun notePlayed(id: String) {
        played = played + (id to System.currentTimeMillis())
        prefs?.edit()?.putString("list-played", JSONObject(played as Map<*, *>).toString())?.apply()
    }

    private fun keepOrder(ids: List<String>) {
        // Ids of lists not shown (deleted, waiting for their undo) keep their place after the ones shown.
        order = ids + order.filter { it !in ids }
        prefs?.edit()?.putString("lib-order", JSONArray(order).toString())?.apply()
    }

    /** Tests: back to the default, nothing kept. */
    internal fun reset() {
        by = By.Played; order = emptyList(); played = emptyMap()
        Packed.set("library.sort", null)
        prefs?.edit()?.remove("lib-sort")?.remove("lib-order")?.remove("list-played")?.apply()
    }
}
