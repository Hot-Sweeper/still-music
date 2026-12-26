package app.still.music

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * The icon you pick for a device, app/device-icons.js in Kotlin: it belongs to the device, the home keeps them all
 * and every device shows the same one. [now] is the home's word with what was picked here on top, [out] what was
 * picked here and the home has not shown yet.
 */
object DeviceIcons {
    /** The home's own key. */
    const val HOME = "*home"

    /** What can be picked, by the shared set's names (device-icons.js ICONS). */
    val ICONS = listOf("home", "house", "village", "castle", "storage", "computer", "desktop", "laptop", "tablet", "phone", "watch", "tv",
        "speaker", "speaker-bluetooth", "headphones", "radio", "car", "bike", "train", "cafe", "mountain", "star", "heart", "gem")

    /** A device to pick for. [kind] is blank while nobody said what it is. */
    data class Row(val key: String, val name: String, val kind: String, val id: String = "", val home: Boolean = false, val here: Boolean = false)

    var now by mutableStateOf<Map<String, String>>(emptyMap()); private set
    private var out = JSONObject()
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        fun read(key: String) = runCatching { JSONObject(prefs?.getString(key, null) ?: "{}") }.getOrElse { JSONObject() }
        out = read("device-icons-out")
        now = names(read("device-icons"))
    }

    private val ends = Regex("\\.(local|lan|home)$")
    private val gaps = Regex("[-_\\s]+")
    private val edges = Regex("^[\\s*]+|\\s+$")

    /** A device by its name, however it is written (device-icons.js iconKey). */
    fun key(name: String): String = name.lowercase(java.util.Locale.ROOT).replace(ends, "").replace(gaps, " ").replace(edges, "").take(60)

    /** The icon picked for a device of this name, null when none was. */
    fun of(name: String): String? = now[key(name)]

    /** Shown here at once, everywhere else after the sync this starts. "": automatic again. */
    fun pick(key: String, icon: String) {
        out.put(key, JSONObject().put("icon", icon).put("at", System.currentTimeMillis()))
        now = if (icon.isEmpty()) now - key else now + (key to icon)
        save()
        Sync.now()
    }

    /** What goes home with the next sync: a copy, so a pick made meanwhile is not taken for sent. */
    internal fun outgoing(): JSONObject? = if (out.length() == 0) null else JSONObject(out.toString())

    /** The home's icons after a sync. An older home has none to say: what was picked waits for one that does. */
    internal fun take(theirs: JSONObject?, sent: JSONObject?) {
        if (theirs == null) return
        sent?.keys()?.forEach { k -> if (out.optJSONObject(k)?.optLong("at") == sent.optJSONObject(k)?.optLong("at")) out.remove(k) }
        val next = JSONObject(theirs.toString())
        for (k in out.keys()) next.put(k, out.get(k))
        now = names(next)
        save()
    }

    /** They belong to the home: they go with it. */
    internal fun clear() { out = JSONObject(); now = emptyMap(); save() }

    private fun names(o: JSONObject): Map<String, String> =
        o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.optString("icon")?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()

    private fun save() {
        val all = JSONObject()
        for ((k, icon) in now) all.put(k, JSONObject().put("icon", icon))
        prefs?.edit()?.putString("device-icons", all.toString())?.putString("device-icons-out", out.toString())?.apply()
    }

    /** Each device once: the home, this phone, then the others by name (device-icons.js iconDevices). */
    fun rows(home: String, me: Device, paired: JSONArray?, open: List<Device>): List<Row> {
        val here = Row(key(me.name), me.name, me.kind, me.id, here = true)
        val others = LinkedHashMap<String, Row>()
        for (d in open) if (d.id != me.id) others[key(d.name)] = Row(key(d.name), d.name, d.kind, d.id)
        for (i in 0 until (paired?.length() ?: 0)) {
            val d = paired!!.optJSONObject(i) ?: continue
            val name = d.optString("name").ifBlank { d.optString("device") }
            if (d.optBoolean("you")) continue
            others.getOrPut(key(name)) { Row(key(name), name, if (d.isNull("kind")) "" else d.optString("kind")) }
        }
        return listOf(Row(HOME, home, "", home = true)) + listOf(here).filter { it.key.isNotEmpty() } +
            others.values.filter { it.key.isNotEmpty() && it.key != here.key }.sortedBy { it.name.lowercase() }
    }
}
