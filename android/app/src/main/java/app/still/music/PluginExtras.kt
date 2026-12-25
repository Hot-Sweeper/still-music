package app.still.music

import app.still.kit.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginHost
import app.still.kit.StillTheme
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.*
import org.json.JSONObject

/** Same data-only contract as app/plugin-extras.js. */
internal object Contributions {
    data class Palette(val canvas: Color, val surface: Color, val text: Color, val muted: Color, val accent: Color) {
        fun apply(base: StillTheme) = base.copy(canvas = canvas, scrim = surface,
            c = base.c.copy(canvas = canvas, text = text, muted = muted, accent = accent,
                titleLit = text, titleRest = muted, pill = surface, pillStrong = surface, soulFill = surface))
    }
    private fun light(c: Int): Double {
        fun channel(bit: Int): Double {
            val x = ((c shr bit) and 255) / 255.0
            return if (x <= .04045) x / 12.92 else ((x + .055) / 1.055).pow(2.4)
        }
        return .05 + .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
    }
    fun palettes(theme: JSONObject?): Map<String, Palette>? {
        if (theme == null || theme.length() == 0) return null
        val out = mutableMapOf<String, Palette>()
        for (mode in theme.keys()) {
            if (mode !in listOf("light","oled","dark")) return null
            val obj = theme.optJSONObject(mode) ?: return null
            if (obj.length() != 5) return null
            val colors = listOf("canvas","surface","text","muted","accent").map {
                val value = obj.optString(it)
                if (!value.matches(Regex("#[0-9a-fA-F]{6}"))) return null
                value.drop(1).toInt(16)
            }
            if (mode == "oled" && colors.first() != 0) return null
            for (bg in colors.take(2)) for (fg in colors.drop(2)) {
                if ((if (mode == "light") light(bg)/light(fg) else light(fg)/light(bg)) < 4.5) return null
            }
            val c = colors.map { Color(0xff000000.toInt() or it) }
            out[mode] = Palette(c[0],c[1],c[2],c[3],c[4])
        }
        return out
    }

    private fun key(title: String, artist: String) = listOf(title, artist).joinToString("\n") {
        Normalizer.normalize(it.trim(), Normalizer.Form.NFKC).lowercase().replace(Regex("(?U)\\s+"), " ")
    }
    fun sounds(reply: JSONObject): Map<String,Double?> {
        val a = reply.optJSONArray("sounds") ?: return emptyMap()
        if (a.length() > 200) return emptyMap()
        val out = mutableMapOf<String,Double?>()
        for (i in 0 until a.length()) {
            val row = a.optJSONObject(i) ?: continue
            fun clean(k: String) = (row.opt(k) as? String)?.takeIf { it.isNotBlank() && it.length <= 160 && it.none { ch -> ch.code < 32 } }
            val k = key(clean("title") ?: continue, clean("artist") ?: continue)
            val d = if (row.isNull("duration")) null else (row.opt("duration") as? Number)?.toDouble()?.takeIf { it > 0 && it <= 86400 } ?: continue
            if (k !in out) out[k] = d
        }
        return out
    }
    fun matches(tracks: List<Track>, sounds: Map<String,Double?>): Set<String> {
        if (sounds.isEmpty()) return emptySet()
        val found = mutableMapOf<String,String?>()
        for (t in tracks) {
            if (t.preview || t.artist.isBlank()) continue
            val k = key(t.title, t.artist)
            if (k !in sounds || sounds[k]?.let { abs(t.duration - it) > 5 } == true) continue
            found[k] = if (k in found) null else t.id
        }
        return found.values.filterNotNull().toSet()
    }
}

internal object PluginExtras {
    data class Offer(val key: String, val manifest: JSONObject, val phone: PhonePlugin? = null) {
        val colors = Contributions.palettes(manifest.optJSONObject("theme"))
        fun has(cap: String): Boolean {
            val a = manifest.optJSONArray("capabilities") ?: return false
            return (0 until a.length()).any { a.optString(it) == cap } && (cap != "theme" || colors != null)
        }
    }
    fun phone(p: PhonePlugin): Offer? {
        if (!p.trusted || !p.on || p.pkg in PluginHost.outdated) return null
        return Offer("phone:${p.pkg}:${p.seen.cert}:${p.seen.version}", p.manifest?.raw ?: return null, p)
    }
    fun home(base: String, p: JSONObject): Offer? {
        if (!p.optBoolean("enabled") || p.optString("state") in listOf("changed","broken","off") ||
            !p.optString("id").matches(Regex("[a-z0-9.-]{3,64}")) || p.optString("sha256").isBlank()) return null
        return Offer("home:$base:${p.optString("id")}:${p.optString("sha256")}", p)
    }
    private val prefs get() = StillMusicApp.instance.getSharedPreferences("plugin-extras", 0)
    private var style by mutableStateOf(prefs.getString("theme", null))
    private var context by mutableStateOf(prefs.getString("context", null))
    private var colors by mutableStateOf<Map<String, Contributions.Palette>?>(null)
    @Volatile private var sounds = emptyMap<String,Double?>()
    fun matches(tracks: List<Track>) = Contributions.matches(tracks, sounds)
    fun themed(base: StillTheme): StillTheme {
        val mode = if (base.name == "oled") "oled" else if (base.dark) "dark" else "light"
        return colors?.get(mode)?.apply(base) ?: base
    }
    fun selected(cap: String) = if (cap == "theme") style else context
    fun choose(cap: String, key: String?) {
        if (cap == "theme") { style = key; colors = null }
        else { context = key; update(emptyMap()) }
        prefs.edit().putString(cap, key).apply()
    }
    private fun update(next: Map<String,Double?>) {
        if (sounds == next) return
        sounds = next
        Recommendations.refresh()
    }
    private var remote by mutableStateOf<List<Offer>?>(null)
    private var request = 0
    fun accept(base: String, list: List<JSONObject>) {
        if (Sync.base != base) return
        request++
        remote = list.mapNotNull { home(base, it) }
    }
    private suspend fun reload(base: String, token: String?) {
        val ticket = ++request
        val list = withContext(Dispatchers.IO) {
            runCatching {
                val r = Home.request(base, "/api/plugins", token, timeout = 4000, read = 8000) as JSONObject
                val a = r.getJSONArray("plugins")
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { obj -> home(base, obj) } }
            }.getOrNull()
        }
        if (ticket == request && Sync.base == base && Sync.token == token) remote = list
    }
    @Composable fun Observe() {
        val base = Sync.base.takeIf { Sync.connected }
        val token = Sync.token
        val needHome = listOf(style, context).any { it?.startsWith("home:") == true }
        LaunchedEffect(base, token, needHome) {
            remote = null
            if (base != null && needHome) while (true) {
                reload(base, token)
                delay(3600000)
            }
        }
        val phones = remember(PluginHost.all, PluginHost.outdated) { PluginHost.all.mapNotNull(::phone) }
        val offers = phones + remote.orEmpty().filter { base != null && it.key.startsWith("home:$base:") }
        fun pick(cap: String) = offers.find { it.key == selected(cap) && it.has(cap) }
        val palette = pick("theme")
        val provider = pick("context")
        val learn = Recommendations.enabled
        val allowHome = Sources.from != MusicFrom.Phone
        LaunchedEffect(style, context, remote, PluginHost.looked, PluginHost.all, base, learn, PluginHost.outdated) {
            for (cap in listOf("theme","context")) {
                val key = selected(cap) ?: continue
                val known = if (key.startsWith("phone:")) PluginHost.looked else remote != null || base == null || !key.startsWith("home:$base:")
                if ((known && pick(cap) == null) || (cap == "context" && !learn)) choose(cap, null)
            }
            colors = palette?.colors
        }
        LaunchedEffect(provider?.key, token, learn, allowHome) {
            update(emptyMap())
            if (provider == null || !learn || (provider.phone == null && !allowHome)) return@LaunchedEffect
            while (true) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val p = provider.manifest
                        val data = if (provider.phone != null) JSONObject(PluginHost.call(provider.phone, "context", JSONObject().put("limit", 200), 8000L))
                        else Home.request(base!!, "/api/plugins/${p.getString("id")}/context", token, "POST",
                            JSONObject().put("sha256", p.getString("sha256")), 4000, 12000) as JSONObject
                        Contributions.sounds(data)
                    }.getOrNull()
                }
                if (context != provider.key || !Recommendations.enabled ||
                    (provider.phone == null && (Sync.base != base || Sync.token != token || Sources.from == MusicFrom.Phone))) break
                update(result.orEmpty())
                delay(if (result == null) 300000 else 3600000)
            }
        }
    }
}
