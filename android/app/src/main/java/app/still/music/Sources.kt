package app.still.music

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginError
import app.still.music.plugins.PluginHost
import org.json.JSONArray
import org.json.JSONObject

/** Where music comes from (Settings): the home, the home then this phone, or only this phone. */
enum class MusicFrom(val key: String) {
    Home("home"), HomeThenPhone("home-phone"), Phone("phone");
    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } ?: HomeThenPhone }
}

/** One place a call can go: the home, or a plugin on this phone. */
sealed class Hop<out P> {
    data object AtHome : Hop<Nothing>()
    data class OnPhone<P>(val plugin: P) : Hop<P>()
}

/** An answer and where it came from. */
class Got<T, P>(val value: T, val hop: Hop<P>)

/**
 * The plan, plain Kotlin so it is tested on the computer (SourcesTest).
 *
 * Home: only the home. Home, then this phone: the home when it is linked and
 * was not just found away, then this phone's plugins in their order. Only
 * this phone: never the home.
 */
object Plan {
    fun <P> hops(from: MusicFrom, homeLinked: Boolean, homeAway: Boolean, phone: List<P>): List<Hop<P>> = when (from) {
        MusicFrom.Home -> if (homeLinked) listOf(Hop.AtHome) else emptyList()
        MusicFrom.HomeThenPhone -> (if (homeLinked && !homeAway) listOf<Hop<P>>(Hop.AtHome) else emptyList()) + phone.map { Hop.OnPhone(it) }
        MusicFrom.Phone -> phone.map { Hop.OnPhone(it) }
    }

    /**
     * Asks each hop in turn: the first answer wins. A hop that cannot answer
     * (unreachable, failed, or nothing to say: null) hands over to the next at
     * once; only when every hop failed does the last failure come back.
     */
    fun <P, T> first(hops: List<Hop<P>>, home: (fast: Boolean) -> T?, phone: (P) -> T?): Got<T, P>? {
        var failed: Exception? = null
        for ((i, hop) in hops.withIndex()) {
            try {
                val v = when (hop) {
                    is Hop.AtHome -> home(i < hops.size - 1)
                    is Hop.OnPhone -> phone(hop.plugin)
                }
                if (v != null) return Got(v, hop)
            } catch (e: Exception) {
                failed = e
            }
        }
        failed?.let { throw it }
        return null
    }
}

/** Search's answer: the songs and the name of the source that gave them. */
class Found(val songs: List<WebSong>, val source: String?)

/**
 * Music from somewhere else than the library (SPEC.md, Android runtime, Which
 * runs): search, albums and artists, artist pictures, lyrics, listening
 * before keeping and keeping. Everything goes through here, to the home or a
 * plugin on this phone as the setting says, so the phone works the same with
 * a home, without one, and when its home is away.
 */
object Sources {
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("still", Context.MODE_PRIVATE)

    var from by mutableStateOf(MusicFrom.HomeThenPhone); private set
    /** Where the last search was answered: what Settings tells as "right now". */
    var lastHop by mutableStateOf<Hop<PhonePlugin>?>(null); private set

    fun init(context: Context) {
        app = context.applicationContext
        from = MusicFrom.of(prefs.getString("music-from", null))
        PluginHost.init(app)
        StillMusicApp.io { PluginHost.refresh() }
    }

    fun use(f: MusicFrom) {
        from = f
        prefs.edit().putString("music-from", f.key).apply()
    }

    /** Where a call for `cap` goes right now, in order. */
    fun hops(cap: String, ignoreAway: Boolean = false): List<Hop<PhonePlugin>> =
        Plan.hops(from, Sync.connected, !ignoreAway && Home.away(), PluginHost.usable(cap))

    /** Whether there is anywhere to find songs (Compose reads it: the mode, the home link and the plugins are state). */
    val canFind: Boolean get() = hops("search", ignoreAway = true).isNotEmpty()
    val canKeep: Boolean get() = hops("save", ignoreAway = true).isNotEmpty()

    /** For a song a source found: the phone plugins that know its ids (same prefix), else none. */
    private fun forSong(cap: String, x: WebSong): List<Hop<PhonePlugin>> {
        val prefix = x.prefix
        val phone = PluginHost.usable(cap).filter { it.prefix == prefix }.sortedByDescending { it.id == x.source }
        // An explicit save should retry the only source even if a recent cover request failed.
        val skipHome = Home.away() && (cap != "save" || phone.isNotEmpty())
        return Plan.hops(from, Sync.connected, skipHome, phone)
    }

    private fun base() = Sync.base ?: throw HomeError(0, "not connected")
    /** The home's answer, quick to give up when a phone plugin could answer instead. */
    private fun home(route: String, fast: Boolean, method: String = "GET", body: Any? = null, read: Int = 30_000): JSONObject =
        Home.request(base(), route, Sync.token, method, body, timeout = if (fast) 3_000 else 15_000, read = read) as JSONObject

    internal fun songsOf(a: JSONArray?, plugin: PhonePlugin?): List<WebSong> {
        a ?: return emptyList()
        val lib = StillMusicApp.instance.library.now
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (!SONG_ID.matches(id)) return@mapNotNull null
            if (plugin != null) {
                o.put("prefix", plugin.prefix).put("source", plugin.id).put("via", "phone")
                if (o.isNull("have") || o.optString("have").isBlank()) haveOf(lib, plugin.prefix, o)?.let { o.put("have", it) }
            }
            WebSong.from(o)
        }
    }

    /** Which kept song a found one already is: the same source id, or the same title, version and artist. */
    private fun haveOf(lib: Snapshot, prefix: String, o: JSONObject): String? {
        val id = o.optString("id")
        lib.tracks.firstOrNull { prefix.isNotEmpty() && it.raw.optString(prefix) == id }?.let { return it.id }
        val key = SongMatch.songKey(o.optString("title"), o.optString("artist"))
        return lib.tracks.firstOrNull { SongMatch.songKey(it.title, it.artist) == key }?.id
    }

    private fun call(p: PhonePlugin, method: String, args: JSONObject, progress: ((JSONObject) -> Unit)? = null): Any? {
        val text = PluginHost.call(p, method, args, progress = progress)
        return runCatching { org.json.JSONTokener(text).nextValue() }.getOrNull()
    }

    /* ------------------------------------------------------------ finding */

    /** [background]: discovery's own lookups (Discover). Home warms no previews for them, and Settings' "right now" stays. */
    fun search(q: String, n: Int = 24, background: Boolean = false): Found {
        val got = Plan.first(hops("search"),
            home = { fast ->
                val r = home("/api/web/search?q=${Home.enc(q)}" + (if (background) "&background=1" else ""), fast, read = 25_000)
                // A home with no music source has nothing to say: the next hop answers.
                if (r.optInt("sources", 1) == 0) null
                else Found(songsOf(r.optJSONArray("songs"), null).take(n), r.optJSONObject("source")?.optString("name")?.ifBlank { null } ?: Sync.name)
            },
            phone = { p -> Found(songsOf(call(p, "search", JSONObject().put("q", q.take(200)).put("n", n)) as? JSONArray, p), p.name) },
        )
        if (!background) StillMusicApp.instance.main.post { lastHop = got?.hop }
        return got?.value ?: Found(emptyList(), null)
    }

    /** An album: { id, title, artist, cover, year, type, tracks, versions } or null. */
    fun album(id: String?, title: String = "", artist: String = "", source: String? = null, background: Boolean = false): JSONObject? = Plan.first(hops("album"),
        home = { fast ->
            val q = listOfNotNull(id?.let { "id=${Home.enc(it)}" }, "title=${Home.enc(title)}", "artist=${Home.enc(artist)}", source?.let { "source=${Home.enc(it)}" },
                if (background) "background=1" else null).joinToString("&")
            home("/api/web/album?$q", fast).optJSONObject("album")
        },
        phone = { p ->
            (call(p, "album", JSONObject().put("id", id ?: JSONObject.NULL).put("title", title).put("artist", artist)) as? JSONObject)
                ?.also { a -> a.put("source", p.id); a.put("tracks", JSONArray(songsOf(a.optJSONArray("tracks"), p).map { it.raw })) }
        },
    )?.value

    /** An artist: { id, name, image, about, top, albums, singles, similar } or null. */
    fun artist(id: String?, name: String = "", source: String? = null, background: Boolean = false): JSONObject? = Plan.first(hops("artist"),
        home = { fast ->
            val q = listOfNotNull(id?.let { "id=${Home.enc(it)}" }, "name=${Home.enc(name)}", source?.let { "source=${Home.enc(it)}" },
                if (background) "background=1" else null).joinToString("&")
            home("/api/web/artist?$q", fast).optJSONObject("artist")
        },
        phone = { p ->
            (call(p, "artist", JSONObject().put("id", id ?: JSONObject.NULL).put("name", name)) as? JSONObject)
                ?.also { a -> a.put("source", p.id); a.put("top", JSONArray(songsOf(a.optJSONArray("top"), p).map { it.raw })) }
        },
    )?.value

    /** Artists' pictures, in order: { id, name, image } or null for each. */
    fun faces(names: List<String>): List<JSONObject?> {
        val list = names.take(16)
        val a = Plan.first(hops("faces"),
            home = { fast -> home("/api/web/faces?names=${Home.enc(list.joinToString("|"))}", fast).optJSONArray("faces") },
            phone = { p -> call(p, "faces", JSONObject().put("names", JSONArray(list))) as? JSONArray },
        )?.value
        return list.indices.map { a?.optJSONObject(it) }
    }

    /** A found song's words, from where it was found (kept songs carry them in their file). */
    fun lyrics(x: WebSong): String? = Plan.first(forSong("lyrics", x).filter { it !is Hop.AtHome },
        home = { null },
        phone = { p -> (call(p, "lyrics", JSONObject().put("id", x.id)) as? String)?.takeIf { it.isNotBlank() } },
    )?.value

    /** Songs likely to be played next start arriving now; nothing waits for it. */
    fun warm(x: WebSong) {
        val hops = forSong("stream", x)
        StillMusicApp.io {
            runCatching {
                Plan.first(hops,
                    home = { fast -> home("/api/web/stream/${Home.enc(x.id)}", fast, "POST", JSONObject()) },
                    phone = { p -> call(p, "warm", JSONObject().put("ids", JSONArray(listOf(x.id)))); true },
                )
            }
        }
    }

    /** Whether a preview could play at all (the home may be away just now; it is tried again when played). */
    fun canPlay(x: WebSong): Boolean = Plan.hops(from, Sync.connected, false, PluginHost.usable("stream").filter { it.prefix == x.prefix }).isNotEmpty()

    /** Where a preview plays from, in order (PreviewSource opens them). */
    fun streamHops(x: WebSong): List<Hop<PhonePlugin>> = forSong("stream", x)

    /* --------------------------------------------------------------- keeping */

    /**
     * Keeps a found song (blocking): at home, which then reaches this phone
     * like any other song, or with a plugin on this phone straight into this
     * phone's library (OwnSongs), sent home later when there is one.
     */
    fun keep(x: WebSong, progress: (String, Double) -> Unit = { _, _ -> }): Track? = Plan.first(forSong("save", x),
        home = { fast -> keepAtHome(x, fast) },
        phone = { p ->
            // A stale account would keep the song in lower sound: asked first, fetched again from home if need be.
            Accounts.recheck(p)
            val got = call(p, "save", JSONObject().put("song", x.raw).put("low", false)) { e -> progress(e.optString("phase"), e.optDouble("p", 0.0)) } as? JSONObject
                ?: throw PluginError("${p.name} saved nothing")
            OwnSongs.keep(p, x, got)
        },
    )?.value

    /**
     * A song a list wants (Missing songs, Get all): found with the strict rules of app/match.js over one source's
     * search, albums and artists (an upload read as songs too: SongMatch.readings). The song and where it was found
     * ("home" or the plugin's id), or null when nothing fits. Blocking; throws when no source can be reached.
     * [background]: Missing songs' look-ahead (MissingLookup): home warms no previews for it.
     */
    fun matchWanted(item: PlaylistItem, background: Boolean = false): Pair<WebSong, String>? {
        val want = SongMatch.Want(item.title, item.artist, item.seconds, item.album)
        val bg = if (background) "&background=1" else ""
        fun cands(songs: List<WebSong>) = songs.map {
            SongMatch.Cand(it.id, it.title, it.artist, it.duration, it.album, it.raw.optString("albumId").ifBlank { null }, it,
                video = it.raw.optBoolean("video"), upload = it.raw.optString("upload").ifBlank { null }, channel = it.raw.optString("channel").ifBlank { null })
        }
        fun releases(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i)?.let { r -> SongMatch.Release(r.optString("id"), r.optString("title")) } } }.orEmpty()
        fun catalogue(artistOf: (String) -> JSONObject?, albumOf: (String) -> JSONObject?) = object : SongMatch.Catalogue<WebSong> {
            override fun artist(name: String) = artistOf(name)?.let { a ->
                SongMatch.Page(releases(a.optJSONArray("albums")), releases(a.optJSONArray("singles")), cands(songsOf(a.optJSONArray("top"), null)))
            }
            override fun album(id: String) = albumOf(id)?.let { cands(songsOf(it.optJSONArray("tracks"), null)) }
        }
        val got = Plan.first(hops("search"),
            home = { fast ->
                val search = { q: String, n: Int ->
                    val r = home("/api/web/search?q=${Home.enc(q)}$bg", fast, read = 25_000)
                    if (r.optInt("sources", 1) == 0) throw HomeError(404, "no source at home")
                    cands(songsOf(r.optJSONArray("songs"), null).take(n))
                }
                SongMatch.match(want, search, catalogue(
                    { name -> home("/api/web/artist?name=${Home.enc(name)}$bg", fast).optJSONObject("artist") },
                    { id -> home("/api/web/album?id=${Home.enc(id)}$bg", fast).optJSONObject("album") }))
            },
            phone = { p ->
                val search = { q: String, n: Int -> cands(songsOf(call(p, "search", JSONObject().put("q", q).put("n", n)) as? JSONArray, p)) }
                val cat = catalogue(
                    { name -> if (p.can("artist")) (call(p, "artist", JSONObject().put("id", JSONObject.NULL).put("name", name)) as? JSONObject)?.also { a -> a.put("top", JSONArray(songsOf(a.optJSONArray("top"), p).map { it.raw })) } else null },
                    { id -> if (p.can("album")) (call(p, "album", JSONObject().put("id", id).put("title", "").put("artist", "")) as? JSONObject)?.also { a -> a.put("tracks", JSONArray(songsOf(a.optJSONArray("tracks"), p).map { it.raw })) } else null })
                SongMatch.match(want, search, cat)
            },
        ) ?: return null
        val found = got.value as? SongMatch.Result.Found<WebSong> ?: return null
        return found.song.item to when (val hop = got.hop) { is Hop.AtHome -> "home"; is Hop.OnPhone -> hop.plugin.id }
    }

    /**
     * Keeps a song a list wants (blocking): the match found ahead ([known], MissingLookup) when its source is still
     * there, else a new match. [matched] hears the song before it is kept; null when nothing fits.
     */
    fun keepWanted(item: PlaylistItem, known: Pair<WebSong, String>? = null, matched: (WebSong, String) -> Unit = { _, _ -> }): Track? {
        val (x, where) = known?.takeIf { hopOf(it.second) != null } ?: matchWanted(item) ?: return null
        matched(x, where)
        val song = asListed(x, item)
        // Kept from where it was found, so the id means the same thing there.
        return when (val hop = hopOf(where) ?: return null) {
            is Hop.AtHome -> keepAtHome(song, false)
            is Hop.OnPhone -> {
                Accounts.recheck(hop.plugin)
                val o = call(hop.plugin, "save", JSONObject().put("song", song.raw).put("low", true)) as? JSONObject ?: return null
                OwnSongs.keep(hop.plugin, song, o)
            }
        }
    }

    /** Where a song found earlier can be kept now: "home" or a plugin's id, as Settings allows (Music from). */
    private fun hopOf(where: String): Hop<PhonePlugin>? = hops("save", ignoreAway = true).firstOrNull { h ->
        when (h) { is Hop.AtHome -> where == "home"; is Hop.OnPhone -> h.plugin.id == where }
    }

    /** An upload is kept under the list's own names ("SCROOM" by KHAOS), not the video's ("Scroom - Khaos" by YIPPEE). */
    internal fun asListed(x: WebSong, item: PlaylistItem): WebSong {
        if (!x.raw.optBoolean("video")) return x
        return WebSong.from(JSONObject(x.raw.toString()).put("title", item.title).put("artist", item.artist).put("album", item.album))
    }

    private fun keepAtHome(x: WebSong, fast: Boolean): Track? {
        val o = home("/api/web/get", fast, "POST", JSONObject().put("song", x.raw), read = 20 * 60_000)
        val raw = o.optJSONObject("track") ?: return null
        val box = arrayOfNulls<Track>(1)
        val l = java.util.concurrent.CountDownLatch(1)
        StillMusicApp.instance.main.post { box[0] = Sync.adopt(raw); l.countDown() }
        l.await()
        return box[0]
    }

    private val SONG_ID = Regex("^[\\w.~-]{1,80}$")
}
