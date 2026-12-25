package app.still.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI

/** Only links home understands (server/links.mjs). No redirects or requests to either service here. */
internal data class MusicLink(val url: String, val source: String, val kind: Kind) {
    enum class Kind { Playlist, Album, Song }

    companion object {
        private val host = Regex("""(?:https?://)?(?:www\.)?(?:(?:open|play)\.spotify\.com|spotify\.link|(?:geo\.)?music\.apple\.com|itunes\.apple\.com)(?:/.*)?""", RegexOption.IGNORE_CASE)
        private val spotifyId = Regex("[A-Za-z0-9]{10,40}")
        private val applePlaylist = Regex("""pl\.[\w-]+""")
        private val digits = Regex("[0-9]+")
        private val words = Regex("""\S+""")

        fun looksLikeLink(text: String) = host.matches(text.trim())

        fun parse(text: String): MusicLink? {
            val url = text.trim()
            if (!looksLikeLink(url) || url.length > 8192) return null
            val absolute = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
            val uri = runCatching { URI(absolute) }.getOrNull() ?: return null
            val parts = uri.path.split('/').filter(String::isNotEmpty)
            when (uri.host?.lowercase()?.removePrefix("www.")) {
                "open.spotify.com", "play.spotify.com" -> {
                    val at = parts.indexOfFirst { it == "playlist" || it == "album" || it == "track" }
                    if (at < 0 || !spotifyId.matches(parts.getOrNull(at + 1).orEmpty())) return null
                    return MusicLink(url, "Spotify", when (parts[at]) {
                        "track" -> Kind.Song
                        "album" -> Kind.Album
                        else -> Kind.Playlist
                    })
                }
                "music.apple.com", "geo.music.apple.com", "itunes.apple.com" -> {
                    val kind = parts.firstOrNull { it == "playlist" || it == "album" || it == "song" } ?: return null
                    val id = parts.last()
                    val format = if (kind == "playlist") applePlaylist else digits
                    if (!format.matches(id)) return null
                    val song = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("i=") }?.drop(2)
                    return MusicLink(url, "Apple Music", when {
                        kind == "playlist" -> Kind.Playlist
                        kind == "song" || digits.matches(song.orEmpty()) -> Kind.Song
                        else -> Kind.Album
                    })
                }
                else -> return null
            }
        }

        /** Shares can include a title and a message. Never send that text to home. */
        fun shared(text: CharSequence?): MusicLink? = words.findAll(text ?: "").firstNotNullOfOrNull {
            parse(it.value.trim('(', ')', '<', '>', '"', ',', '.'))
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
