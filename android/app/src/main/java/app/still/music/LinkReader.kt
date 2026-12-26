// Reads public Spotify and Apple Music links on the phone itself, for a library without a home: server/links.mjs,
// ported. Nobody signs in anywhere, only names, lengths and covers are read, no audio. With a home, home reads.
package app.still.music

import app.still.music.MusicLink.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicInteger

/** One list to pick. [by]: whose it is when it is not the profile's own (maybe without a name); null for the own ones. */
internal data class BringList(val ref: String, val url: String, val source: String, val name: String, val cover: String?, val total: Int?, val by: String? = null)

/** What pasted links offer. [profile]: one of them was a profile. [songs]: ids of single Spotify songs. */
internal data class BringOffer(val profile: Boolean, val name: String, val lists: List<BringList>, val songs: List<String>) {
    companion object {
        /** Home's answer (POST /api/import/look). */
        fun from(o: JSONObject): BringOffer {
            val songs = o.optJSONArray("songs")
            return BringOffer(o.optBoolean("profile"), o.str("name"), o.optJSONArray("lists").objects().mapNotNull { l ->
                BringList(l.str("ref").ifEmpty { return@mapNotNull null }, l.str("url"), l.str("source"), l.str("name"),
                    l.str("cover").takeIf(LinkReader::coverOk), if (l.isNull("total")) null else l.optInt("total"), if (l.isNull("by")) null else l.optString("by"))
            }, (0 until (songs?.length() ?: 0)).map { songs!!.optString(it) })
        }
    }
}

/** A list with its songs, each as a playlist keeps it (title, artist, album, seconds). */
internal class ReadList(val name: String, val cover: String?, val items: List<JSONObject>)

/** Why nothing could be read, for the page to say. */
internal class ReadError(val why: Why, message: String, val status: Int = 0) : IOException(message) {
    enum class Why { NoLink, NoProfile, NotPublic, Away }
}

private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
/** The object some keys down, or null. */
private fun JSONObject.at(vararg keys: String): JSONObject? = keys.fold(this as JSONObject?) { o, k -> o?.optJSONObject(k) }

internal object LinkReader {
    /** The only places read from, always over https; a redirect to anywhere else ends the read. */
    private val HOSTS = setOf("open.spotify.com", "api.spotify.com", "api-partner.spotify.com", "spclient.wg.spotify.com", "music.apple.com")
    private val COVERS = Regex("""https://(?:[\w-]+\.)*(?:scdn\.co|spotifycdn\.com|mzstatic\.com)/.*""")
    // A plain browser, as home reads: it names neither this phone nor the app.
    private const val AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
    private const val FETCH_PLAYLIST = "19ff1327c29e99c208c86d7a9d8f1929cfdf3d3202a0ff4253c821f1901aa94d"
    /** Any public playlist's page carries a visitor's token: Spotify's own Today's Top Hits. */
    private const val ANY_PLAYLIST = "37i9dQZF1DXcBWIGoYBM5M"
    private const val MOST_SONGS = 20_000
    private const val MOST_LISTS = 1000
    private const val PAGE_MAX = 16 * 1024 * 1024
    private const val COVER_MAX = 6 * 1024 * 1024

    /** Tests answer here, with no network: (address, authorization) to the body, or a ReadError with its status. */
    @Volatile internal var hook: ((String, String?) -> String)? = null
    /** Between tries at a busy server (tests wait less). */
    internal var patience = 400L

    fun coverOk(url: String) = COVERS.matches(url)

    /* ------------------------------------------------------------ reading */

    /** What these links offer to bring over. A profile gives the playlists it shows, the others what they name. */
    suspend fun look(links: List<MusicLink>): BringOffer = withContext(Dispatchers.IO) {
        if (links.isEmpty()) throw ReadError(ReadError.Why.NoLink, "no link")
        val songs = links.filter { it.source == "Spotify" && it.kind == Kind.Song }.map { it.id }.take(MOST_SONGS)
        val lists = LinkedHashMap<String, BringList>()
        var name = ""
        val profiles = links.filter { it.kind == Kind.Profile }
        for (l in profiles) {
            val (whose, theirs) = profile(l.id)
            name = name.ifEmpty { whose }
            for (x in theirs) lists[x.ref] = x
        }
        val rest = links.filter { it.kind == Kind.Playlist || it.kind == Kind.Album || (it.kind == Kind.Song && it.source != "Spotify") }.take(MOST_LISTS)
        inTurn(rest, 4) { l -> try { l to read(l) } catch (_: IOException) { null } }.filterNotNull()
            .forEach { (l, got) -> lists[l.ref] = BringList(l.ref, l.page, l.source, got.name, got.cover, got.items.size) }
        if (profiles.isEmpty() && lists.isEmpty() && songs.isEmpty()) throw ReadError(ReadError.Why.NotPublic, "not readable")
        BringOffer(profiles.isNotEmpty(), name, lists.values.toList(), songs)
    }

    /** Every song a playlist, album or song link holds. */
    suspend fun read(link: MusicLink): ReadList = withContext(Dispatchers.IO) {
        val got = answered { if (link.source == "Spotify") spotify(link) else apple(link) }
        val items = got.items.filter { it.str("title").isNotEmpty() }
        if (items.isEmpty()) throw ReadError(ReadError.Why.NotPublic, "no songs")
        ReadList(got.name, got.cover?.takeIf(::coverOk), items)
    }

    /** A page that changed its shape reads as one that did not answer, never as a crash. */
    private inline fun <T> answered(block: () -> T): T = try { block() } catch (e: org.json.JSONException) { throw ReadError(ReadError.Why.Away, e.message.orEmpty()) }

    /** [job] for each of [list], [n] at a time, the answers in the list's order. */
    private suspend fun <T, R> inTurn(list: List<T>, n: Int, job: suspend (T) -> R): List<R?> {
        val out = arrayOfNulls<Any?>(list.size)
        val next = AtomicInteger()
        coroutineScope {
            repeat(minOf(n, list.size)) {
                launch { while (true) { val i = next.getAndIncrement(); if (i >= list.size) break; ensureActive(); out[i] = job(list[i]) } }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return out.map { it as R? }
    }

    private fun nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).trim()
    private fun song(title: String, artist: String, album: String, ms: Double) = JSONObject()
        .put("title", nfc(title)).put("artist", nfc(artist)).put("album", nfc(album)).apply { if (ms > 0) put("seconds", ms / 1000) }

    /* ------------------------------------------------------------ network */

    private fun get(url: String, token: String? = null): String {
        hook?.let { return it(url, token) }
        return String(bytes(url, token, PAGE_MAX) { it in HOSTS }, Charsets.UTF_8)
    }

    /** A cover's picture, or null when there is none to have. */
    suspend fun cover(url: String): ByteArray? = withContext(Dispatchers.IO) {
        if (hook != null || !coverOk(url)) return@withContext null
        try { bytes(url, null, COVER_MAX) { host -> coverOk("https://$host/") } } catch (_: IOException) { null }
    }

    /** One page, at most [most] bytes of it. Redirects are followed by hand: each stop has to be https and [allowed]. */
    private fun bytes(from: String, token: String?, most: Int, allowed: (String) -> Boolean): ByteArray {
        var url = URL(from)
        repeat(4) {
            if (url.protocol != "https" || url.port != -1 || !allowed(url.host)) throw ReadError(ReadError.Why.Away, "not read from ${url.host}")
            val c = url.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 12_000; c.readTimeout = 20_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", AGENT)
                c.setRequestProperty("Accept-Language", "en")
                if (token != null) {
                    c.setRequestProperty("Authorization", "Bearer $token")
                    c.setRequestProperty("App-Platform", "WebPlayer")
                    c.setRequestProperty("Accept", "application/json")
                }
                val status = c.responseCode
                if (status in 300..399) {
                    // The token is this host's alone.
                    if (token != null) throw ReadError(ReadError.Why.Away, "redirected", status)
                    url = URL(url, c.getHeaderField("Location") ?: throw ReadError(ReadError.Why.Away, "redirected nowhere"))
                    return@repeat
                }
                if (status != 200) throw ReadError(ReadError.Why.Away, "${url.host} said $status", status)
                val out = ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > most) throw ReadError(ReadError.Why.Away, "too big")
                        out.write(buf, 0, n)
                    }
                }
                return out.toByteArray()
            } finally {
                c.disconnect()
            }
        }
        throw ReadError(ReadError.Why.Away, "too many redirects")
    }

    /** What a page's script tag holds. Looked for by hand: pages are megabytes, a pattern would crawl. */
    private fun script(html: String, id: String): JSONObject? {
        val tag = html.indexOf("id=\"$id\"").takeIf { it >= 0 } ?: return null
        val from = html.indexOf('>', tag) + 1
        val to = html.indexOf("</script>", from)
        return if (from <= 0 || to < 0) null else JSONObject(html.substring(from, to))
    }

    /* ------------------------------------------------------------ Spotify */

    private class Token(val text: String, val until: Long)
    @Volatile private var token: Token? = null
    private val signing = Mutex()

    /** Tests start as a visitor never seen before. */
    internal fun forget() { token = null }

    /** The embed page's state: what it shows, and the token every visitor of it gets. */
    private fun embed(kind: String, id: String): JSONObject? {
        val state = script(get("https://open.spotify.com/embed/$kind/$id"), "__NEXT_DATA__")?.at("props", "pageProps", "state")
        val session = state?.at("settings", "session")
        session?.str("accessToken")?.takeIf { it.isNotEmpty() }?.let {
            token = Token(it, session.optLong("accessTokenExpirationTimestampMs", System.currentTimeMillis() + 30 * 60_000) - 60_000)
        }
        return state
    }

    private suspend fun visitor(): String {
        fun fresh() = token?.takeIf { System.currentTimeMillis() < it.until }?.text
        return fresh() ?: signing.withLock { fresh() ?: run { embed("playlist", ANY_PLAYLIST); fresh() } } ?: throw ReadError(ReadError.Why.Away, "no answer")
    }

    /** Spotify's own answers, asked as a visitor who is not signed in; a busy one gets a moment. */
    private suspend fun api(url: String): JSONObject {
        var tries = 0
        while (true) {
            val with = visitor()
            try {
                return JSONObject(get(url, with))
            } catch (e: IOException) {
                val status = (e as? ReadError)?.status ?: 0
                if (status == 401 && token?.text == with) token = null
                if (tries >= 3 || (status != 0 && status != 401 && status != 429 && status < 500)) throw e
                var wait = patience
                repeat(tries++) { wait *= 3 }
                delay(wait)
            }
        }
    }

    private fun biggest(pictures: JSONArray?): String? = pictures.objects().maxByOrNull { maxOf(it.optInt("width"), it.optInt("maxWidth")) }?.str("url")?.takeIf(::coverOk)

    /** The playlists a profile shows to everyone, the person's own first, and the person's name. */
    private suspend fun profile(id: String): Pair<String, List<BringList>> = answered {
        val lists = ArrayList<BringList>()
        var name = ""
        var offset = 0
        while (offset < MOST_LISTS) {
            val page = try {
                api("https://api.spotify.com/v1/users/${Home.enc(id).replace("+", "%20")}/playlists?limit=50&offset=$offset")
            } catch (e: IOException) {
                if ((e as? ReadError)?.status == 404) throw ReadError(ReadError.Why.NoProfile, "unknown profile", 404)
                if (offset == 0) throw e
                break // the first pages are still worth having
            }
            val items = page.optJSONArray("items").objects()
            for (p in items) {
                val pid = p.str("id").ifEmpty { continue }
                val owner = p.optJSONObject("owner")
                val own = owner?.str("id") == id
                if (own) name = name.ifEmpty { owner.str("display_name") }
                val size = (p.optJSONObject("items") ?: p.optJSONObject("tracks"))?.takeIf { it.has("total") }?.optInt("total")
                lists += BringList("Spotify:$pid", "https://open.spotify.com/playlist/$pid", "Spotify", nfc(p.str("name")).ifEmpty { "Playlist" },
                    biggest(p.optJSONArray("images")), size, if (own) null else nfc(owner?.str("display_name").orEmpty()))
            }
            if (page.isNull("next") || page.optJSONArray("items")?.length() == 0) break
            offset += 50
        }
        nfc(name) to lists.distinctBy { it.ref }.sortedBy { it.by != null }
    }

    private const val B62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private val SONG_ID = Regex("[A-Za-z0-9]{22}")
    private val RADIX = BigInteger.valueOf(62)
    /** A song's id as the metadata service writes it. */
    internal fun gid(id: String): String = id.fold(BigInteger.ZERO) { n, c -> n * RADIX + BigInteger.valueOf(B62.indexOf(c).toLong()) }.toString(16).padStart(32, '0')

    /** Songs by their Spotify ids, in that order; ones Spotify no longer knows are left out. */
    suspend fun songs(ids: List<String>, name: String): ReadList = withContext(Dispatchers.IO) {
        val good = ids.filter(SONG_ID::matches).take(MOST_SONGS)
        val items = inTurn(good, 8) { id ->
            try {
                answered {
                    val t = api("https://spclient.wg.spotify.com/metadata/4/track/${gid(id)}?market=from_token")
                    song(t.str("name"), t.optJSONArray("artist").objects().joinToString(", ") { it.str("name") }, t.optJSONObject("album")?.str("name").orEmpty(), t.optDouble("duration", 0.0))
                        .takeIf { it.str("title").isNotEmpty() }
                }
            } catch (_: IOException) { null }
        }.filterNotNull()
        if (items.isEmpty()) throw ReadError(ReadError.Why.Away, "no answer")
        ReadList(name, null, items)
    }

    private suspend fun spotify(link: MusicLink): ReadList {
        val kind = if (link.kind == Kind.Song) "track" else if (link.kind == Kind.Album) "album" else "playlist"
        val state = embed(kind, link.id)
        val e = state?.at("data", "entity") ?: throw ReadError(ReadError.Why.NotPublic, "not shown")
        val name = nfc(e.str("name"))
        val cover = biggest(e.at("coverArt")?.optJSONArray("sources")) ?: biggest(e.at("visualIdentity")?.optJSONArray("image"))
        if (link.kind == Kind.Song) {
            val artist = e.optJSONArray("artists").objects().joinToString(", ") { it.str("name") }.ifEmpty { e.str("subtitle") }
            return ReadList(name, cover, listOf(song(name, artist, "", e.optDouble("duration", 0.0))))
        }
        val album = if (link.kind == Kind.Album) name else ""
        // The page itself shows the first hundred.
        val shown = e.optJSONArray("trackList").objects().map { song(it.str("title"), it.str("subtitle").replace(' ', ' '), album, it.optDouble("duration", 0.0)) }
        if (link.kind == Kind.Album) return ReadList(name, cover, shown)
        val whole = try { wholePlaylist(link.id) } catch (_: IOException) { null } catch (_: org.json.JSONException) { null }
        if (whole == null || whole.items.size < shown.size) return ReadList(name, cover, shown)
        return ReadList(whole.name.ifEmpty { name }, whole.cover ?: cover, whole.items)
    }

    /** A playlist of any length with its albums, a hundred songs at a time. */
    private suspend fun wholePlaylist(id: String): ReadList {
        val items = ArrayList<JSONObject>()
        var name = ""
        var cover: String? = null
        var offset = 0
        do {
            val variables = JSONObject().put("uri", "spotify:playlist:$id").put("offset", offset).put("limit", 100)
            val extensions = JSONObject().put("persistedQuery", JSONObject().put("version", 1).put("sha256Hash", FETCH_PLAYLIST))
            val list = api("https://api-partner.spotify.com/pathfinder/v1/query?operationName=fetchPlaylist&variables=${Home.enc(variables.toString())}&extensions=${Home.enc(extensions.toString())}")
                .at("data", "playlistV2")
            val content = list?.optJSONObject("content") ?: throw ReadError(ReadError.Why.Away, "no playlist")
            name = nfc(list.str("name")).ifEmpty { name }
            cover = biggest(list.at("images")?.optJSONArray("items").objects().firstOrNull()?.optJSONArray("sources")) ?: cover
            val page = content.optJSONArray("items").objects()
            for (it in page) {
                val t = it.at("itemV2", "data") ?: continue
                if (t.str("__typename") != "Track") continue // podcasts and local files have no match anywhere
                val artist = t.at("artists")?.optJSONArray("items").objects().mapNotNull { a -> a.at("profile")?.str("name")?.ifEmpty { null } }.joinToString(", ")
                items += song(t.str("name"), artist, t.at("albumOfTrack")?.str("name").orEmpty(), t.at("trackDuration")?.optDouble("totalMilliseconds", 0.0) ?: 0.0)
            }
            offset += 100
        } while (page.isNotEmpty() && offset < content.optInt("totalCount") && offset < MOST_SONGS)
        return ReadList(name, cover, items)
    }

    /* -------------------------------------------------------- Apple Music */

    /** Apple's artwork at 1000 px, sharp on any phone. */
    private fun appleArt(head: JSONObject?): String? {
        val a = head?.at("artwork", "dictionary") ?: return null
        val px = minOf(1000, a.optInt("width", 1000), a.optInt("height", 1000)).coerceAtLeast(1)
        return a.str("url").replace("{w}x{h}", "${px}x$px").replace("{f}", "jpg").replace("{c}", "bb").takeIf(::coverOk)
    }

    /** The track list as the page itself carries it. */
    private fun apple(link: MusicLink): ReadList {
        val page = script(get(link.page), "serialized-server-data") ?: throw ReadError(ReadError.Why.NotPublic, "not shown")
        val sections = page.optJSONArray("data").objects().firstOrNull()?.at("data")?.optJSONArray("sections").objects()
        fun of(kind: String) = sections.filter { it.str("itemKind") == kind }.flatMap { it.optJSONArray("items").objects() }
        val head = of("containerDetailHeaderLockup").firstOrNull()
        val title = nfc(head?.str("title").orEmpty())
        val songs = of("trackLockup")
            .filter { link.kind != Kind.Song || it.at("contentDescriptor", "identifiers")?.str("storeAdamID") == link.id }
            .map { t ->
                val album = t.optJSONArray("tertiaryLinks").objects().firstOrNull()?.str("title").orEmpty().ifEmpty { if (link.kind == Kind.Album) title else "" }
                song(t.str("title"), t.optJSONArray("subtitleLinks").objects().joinToString(", ") { it.str("title") }.ifEmpty { t.str("artistName") }, album, t.optDouble("duration", 0.0))
            }.let { if (link.kind == Kind.Song) it.take(1) else it }
        return ReadList(if (link.kind == Kind.Song) songs.firstOrNull()?.str("title").orEmpty() else title, appleArt(head), songs)
    }
}
