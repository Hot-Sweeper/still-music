package app.still.music.plugins

import app.still.kit.*
import app.still.music.Contributions
import org.json.JSONArray
import org.json.JSONObject

/**
 * A plugin's still-plugin.json as Still Music reads it on the phone (SPEC.md,
 * The manifest). `entry` and `programs` belong to the home part and are
 * ignored here. Anything that does not follow the rules makes it unusable,
 * with the reason in plain words.
 */
class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    private val description: Any?,
    val author: String,
    val homepage: String?,
    val app: String,
    val kind: String,
    val idPrefix: String,
    val capabilities: List<String>,
    val hosts: List<String>,
    val raw: JSONObject,
) {
    /** It takes the account its home keeps for it (SPEC.md, Accounts) through its `settings` method. */
    val account: Boolean get() = raw.optBoolean("account", false)

    /** The description in the phone's language, else English, else any. */
    fun description(lang: String): String = when (val d = description) {
        is String -> d
        is JSONObject -> d.optString(lang).ifBlank { d.optString("en") }.ifBlank { d.keys().asSequence().firstOrNull()?.let(d::optString).orEmpty() }
        else -> ""
    }

    /** Why it cannot be used, or null when it can. */
    val problem: String? get() = when {
        !ID.matches(id) || id.length !in 3..64 -> "its id is not valid"
        name.isBlank() || name.length > 40 -> "its name is not valid"
        !SEMVER.matches(version) -> "its version is not valid"
        app != "still-music" -> "it is for another app"
        kind !in listOf("music-source", "music-extension") -> "its kind is not supported"
        kind == "music-extension" && (idPrefix.isNotEmpty() || capabilities.any { it !in listOf("theme","context") }) -> "invalid extension"
        can("theme") && Contributions.palettes(raw.optJSONObject("theme")) == null -> "its colors are not legible"
        kind == "music-source" && !PREFIX.matches(idPrefix) -> "its idPrefix is not valid"
        capabilities.none { it in KNOWN } -> "it offers nothing Still Music uses"
        hosts.any { !HOST.matches(it) } -> "a network host is not valid"
        homepage != null && !homepage.startsWith("https://") -> "its homepage is not https"
        else -> null
    }

    fun can(cap: String) = cap in capabilities

    companion object {
        private val ID = Regex("^[a-z0-9]+([.-][a-z0-9]+)*$")
        private val SEMVER = Regex("^\\d+\\.\\d+\\.\\d+([-+][0-9A-Za-z.-]+)?$")
        private val PREFIX = Regex("^[a-z0-9]{2,8}$")
        private val HOST = Regex("^(\\*\\.)?[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
        val KNOWN = setOf("search", "album", "artist", "faces", "stream", "save", "match", "lyrics", "covers", "theme", "context")

        fun parse(text: String): PluginManifest = parse(JSONObject(text))

        fun parse(j: JSONObject): PluginManifest {
            fun list(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i) }.filter(String::isNotBlank) }.orEmpty()
            val perms = j.optJSONObject("permissions")
            return PluginManifest(
                id = j.optString("id"),
                name = j.optString("name").trim(),
                version = j.optString("version"),
                description = j.opt("description"),
                author = j.optString("author").trim(),
                homepage = j.optString("homepage").ifBlank { null },
                app = j.optString("app"),
                kind = j.optString("kind"),
                idPrefix = j.optString("idPrefix"),
                capabilities = list(j.optJSONArray("capabilities")).distinct(),
                hosts = list(perms?.optJSONArray("network")).map { it.lowercase() }.distinct(),
                raw = j,
            )
        }
    }
}
