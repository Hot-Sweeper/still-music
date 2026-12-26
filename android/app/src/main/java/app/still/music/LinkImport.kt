package app.still.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI

/** The links home (server/links.mjs) and LinkReader.kt understand. Reading one is theirs: nothing is asked for here. */
internal data class MusicLink(val url: String, val source: String, val kind: Kind) {
    enum class Kind { Playlist, Album, Song, Profile }

    private val place by lazy { checkNotNull(placeOf(url)) }
    val id: String get() = place.id
    /** The name a playlist's `imports` keep a link by, the same as at home. */
    val ref: String get() = "$source:$id"
    /** Its page over https, at the one host each service reads best from. */
    val page: String get() = place.page

    private class Place(val source: String, val kind: Kind, val id: String, val page: String)

    companion object {
        private val host = Regex("""(?:https?://)?(?:www\.)?(?:(?:open|play)\.spotify\.com|spotify\.link|(?:geo\.)?music\.apple\.com|itunes\.apple\.com)(?:/.*)?""", RegexOption.IGNORE_CASE)
        private val spotifyUri = Regex("""spotify:(track|album|playlist|user):([^\s:]+)""", RegexOption.IGNORE_CASE)
        private val anyLink = Regex("""(?:open|play)\.spotify\.com/|(?:music|itunes)\.apple\.com/|spotify:(?:user|playlist|album|track):""", RegexOption.IGNORE_CASE)
        private val spotifyId = Regex("[A-Za-z0-9]{10,40}")
        private val applePlaylist = Regex("""pl\.[\w-]+""")
        private val digits = Regex("[0-9]+")
        private val words = Regex("""[^\s<>"]+""")

        fun looksLikeLink(text: String) = text.trim().let { host.matches(it) || spotifyUri.matches(it) }

        /** Does this text, however long, hold a link somewhere? */
        fun holdsLink(text: CharSequence?) = text != null && anyLink.containsMatchIn(text)

        fun parse(text: String): MusicLink? {
            val typed = text.trim()
            if (typed.length > 8192 || !looksLikeLink(typed)) return null
            // A link copied as a spotify: address: older homes know only the web's.
            val url = spotifyUri.matchEntire(typed)?.let { "https://open.spotify.com/${it.groupValues[1].lowercase()}/${it.groupValues[2]}" } ?: typed
            val at = placeOf(url) ?: return null
            return MusicLink(url, at.source, at.kind)
        }

        private fun decode(part: String) = runCatching { java.net.URLDecoder.decode(part.replace("+", "%2B"), "UTF-8") }.getOrDefault(part)

        private fun placeOf(url: String): Place? {
            val absolute = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
            val uri = runCatching { URI(absolute) }.getOrNull() ?: return null
            val parts = uri.rawPath.orEmpty().split('/').filter(String::isNotEmpty).map(::decode)
            when (uri.host?.lowercase()?.removePrefix("www.")) {
                "open.spotify.com", "play.spotify.com" -> {
                    val at = parts.indexOfFirst { it == "playlist" || it == "album" || it == "track" }
                    if (at < 0) {
                        val id = parts.getOrNull(parts.indexOf("user").takeIf { it >= 0 }?.plus(1) ?: return null) ?: return null
                        return Place("Spotify", Kind.Profile, id, "https://open.spotify.com/user/${Home.enc(id)}")
                    }
                    val id = parts.getOrNull(at + 1).orEmpty()
                    if (!spotifyId.matches(id)) return null
                    return Place("Spotify", when (parts[at]) {
                        "track" -> Kind.Song
                        "album" -> Kind.Album
                        else -> Kind.Playlist
                    }, id, "https://open.spotify.com/${parts[at]}/$id")
                }
                "music.apple.com", "geo.music.apple.com", "itunes.apple.com" -> {
                    val kind = parts.firstOrNull { it == "playlist" || it == "album" || it == "song" } ?: return null
                    val id = parts.last()
                    val format = if (kind == "playlist") applePlaylist else digits
                    if (!format.matches(id)) return null
                    val song = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("i=") }?.drop(2)?.takeIf { kind == "album" && digits.matches(it) }
                    return Place("Apple Music", when {
                        kind == "playlist" -> Kind.Playlist
                        kind == "song" || song != null -> Kind.Song
                        else -> Kind.Album
                    }, song ?: id, "https://music.apple.com${uri.rawPath}" + if (song != null) "?i=$song" else "")
                }
                else -> return null
            }
        }

        /** Every link in a text, in its order, each once. */
        fun all(text: CharSequence?): Sequence<MusicLink> = words.findAll(text ?: "")
            .mapNotNull { parse(it.value.trim('(', ')', ',', '.')) }.distinctBy { it.kind to it.ref }

        /** Shares can include a title and a message. Never send that text to home. */
        fun shared(text: CharSequence?): MusicLink? = all(text).firstOrNull()

        /**
         * Whether a text belongs on the page for bringing music over: a whole profile, several links at once, and
         * without a home any list (there a single song has nowhere to go).
         */
        fun needsPage(text: CharSequence?, connected: Boolean): Boolean {
            if (!holdsLink(text)) return false
            val first = all(text).take(2).toList()
            return first.size > 1 || first.any { it.kind == Kind.Profile || (!connected && it.kind != Kind.Song) }
        }
    }
}

internal data class ImportJob(
    val id: String, val playlistId: String, val name: String, val active: Boolean,
    val ready: Int, val total: Int, val retryable: Boolean,
) {
    companion object {
        fun read(job: JSONObject): ImportJob {
            fun count(key: String) = job.optJSONArray(key)?.length() ?: job.optInt(key)
            return ImportJob(job.getString("id"), job.optString("playlistId"), job.optString("name"),
                job.optString("state") != "done", job.optInt("have") + job.optInt("saved"), job.optInt("total"),
                count("skipped") > 0 || count("failed") > 0)
        }
    }
}

/** Capture the pairing once. A reply from a previous home must never land in the current library. */
internal class ImportHome private constructor(private val base: String, private val token: String) {
    companion object {
        fun paired(): ImportHome? {
            return ImportHome(Sync.base ?: return null, Sync.token ?: return null)
        }
    }

    val current get() = base == Sync.base && token == Sync.token

    suspend fun start(link: MusicLink) = withContext(Dispatchers.IO) {
        val reply = Home.request(base, "/api/import", token, "POST", JSONObject().put("url", link.url)) as JSONObject
        ImportJob.read(reply.getJSONObject("job")) to reply.optJSONObject("playlist")
    }

    /** What links offer to bring over. Throws HomeError: 404 from a home that is older than this. */
    suspend fun look(links: List<MusicLink>): BringOffer = withContext(Dispatchers.IO) {
        val text = links.joinToString("\n") { it.url }
        BringOffer.from(Home.request(base, "/api/import/look", token, "POST", JSONObject().put("text", text), read = 300_000) as JSONObject)
    }

    /** Made at home: its playlist, there at once, or null for a single song. */
    suspend fun bring(want: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        (Home.request(base, "/api/import", token, "POST", want, read = 300_000) as JSONObject).optJSONObject("playlist")
    }

    /** Whether a source at home can save songs; null when home does not say. */
    suspend fun canSave(): Boolean? = withContext(Dispatchers.IO) {
        val sources = (Home.request(base, "/api/web/sources", token) as JSONObject).optJSONArray("sources") ?: return@withContext null
        (0 until sources.length()).any { i ->
            val caps = sources.optJSONObject(i)?.optJSONArray("capabilities") ?: return@any false
            (0 until caps.length()).any { caps.optString(it) == "save" }
        }
    }

    suspend fun jobs(playlistId: String) = withContext(Dispatchers.IO) {
        val jobs = (Home.request(base, "/api/import", token) as JSONObject).getJSONArray("jobs")
        (0 until jobs.length()).mapNotNull { i ->
            val job = jobs.getJSONObject(i)
            if (job.optString("playlistId") == playlistId) ImportJob.read(job) else null
        }
    }

    suspend fun retry(job: ImportJob) = withContext(Dispatchers.IO) {
        val reply = Home.request(base, "/api/import/${Home.enc(job.id)}/retry", token, "POST") as JSONObject
        ImportJob.read(reply.getJSONObject("job"))
    }
}
