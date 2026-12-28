package app.still.music

import app.still.music.listen.Preference
import app.still.music.listen.SoundSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

/**
 * Discovery in the background, for Home's "New from your artists" and "Songs you might like"
 * (Recommendations runs it, Explore similar artists turns it on).
 *
 * One run is a bounded rotation: a few of the artists you like (their pages: popular songs,
 * albums and singles, artists like them), their recent releases, songs of those similar
 * artists. Every request goes where
 * Settings, Get music from says (Sources: the home, then this phone, or this phone only),
 * one at a time and spaced out, never more than [MAX_REQUESTS]. Mix names and listening context stay local. With home ranking on, a home that has its own discovery
 * (POST /api/discover) does the lookups instead; a home without it is skipped for a day.
 *
 * Candidates are deduplicated against the library and among themselves (a song's slowed, sped
 * up and other versions are one song, by one of its artists: SongMatch.songName), scored by how close their artist is to what you like, and checked
 * against your sound profile where the source gave sound vectors. Low scores are dropped.
 * A release counts as new only with a full date within [NEW_DAYS] days; a year alone never
 * does (such songs can still be suggestions). Nothing is ever saved or downloaded here.
 */
object Discover {
    /** At most one full run every four hours. */
    const val EVERY_MS = 4 * 3_600_000L
    /** A run that was cut short (the app left, the network changed) is tried again after half an hour. */
    const val RETRY_MS = 30 * 60_000L
    /** A setting just turned on runs at once, but never twice within ten minutes. */
    const val FORCED_MS = 10 * 60_000L
    /** Source requests in one run, one at a time, this far apart. */
    const val MAX_REQUESTS = 24
    const val SPACING_MS = 2_500L
    /** Per run: artist pages, albums opened, similar artists searched. */
    const val ARTISTS = 4
    const val ALBUMS = 4
    const val SIMILAR = 5
    /** The liked artists the rotation goes through, strongest first. */
    const val SEED_POOL = 12
    const val NEW_DAYS = 90L
    const val MIN_SCORE = 0.3
    const val MAX_RELEASES = 8
    /** As many as Home's row of picks (Preference.PICKS): the row is full on the widest tablet too. */
    const val MAX_SUGGESTIONS = Preference.PICKS
    /** Two by one artist; a suggestions row still short takes up to twice as many of theirs. */
    const val PER_ARTIST = 2
    /** A home without /api/discover is not asked again for a day. */
    const val NO_HOME_MS = 24 * 3_600_000L
    private const val DAY = 86_400_000L

    /** Where a run asks. [FromSources] in the app; tests fake it. */
    interface Catalog {
        /** An artist page: { top, albums, singles, similar, source } or null. */
        fun artist(name: String): JSONObject?
        /** One release of an artist page, whole: { tracks, date or year } or null. */
        fun album(release: JSONObject, artist: String): JSONObject?
        fun search(q: String): List<WebSong>
        /** Home's own discovery: { releases, suggestions }. Throws HomeError (404 when this home has none). */
        fun atHome(body: JSONObject): JSONObject?
    }

    /** Through Sources, so a run goes exactly where Settings says; home's web calls say background=1 (no previews warmed). */
    object FromSources : Catalog {
        override fun artist(name: String) = Sources.artist(null, name, background = true)
        override fun album(release: JSONObject, artist: String) =
            Sources.album(release.optString("id").ifBlank { null }, release.optString("title"), artist, release.optString("source").ifBlank { null }, background = true)
        override fun search(q: String) = Sources.search(q, 12, background = true).songs
        override fun atHome(body: JSONObject): JSONObject? {
            val base = Sync.base ?: return null
            return Home.request(base, "/api/discover", Sync.token, "POST", body, read = 90_000) as? JSONObject
        }
    }

    /* ------------------------------------------------------------ dates */

    private val FULL_DATE = Regex("^(\\d{4})-(\\d\\d)-(\\d\\d)(?:T.*)?$")

    /** A full release date (releaseDate, released or date: YYYY-MM-DD), as UTC ms; null for a year alone, nothing or nonsense. */
    fun dateOf(o: JSONObject?): Long? {
        o ?: return null
        for (k in listOf("releaseDate", "released", "date")) {
            val m = FULL_DATE.matchEntire(o.optString(k).trim()) ?: continue
            val d = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: continue
            return d.toEpochDay() * DAY
        }
        return null
    }

    private fun yearOf(o: JSONObject): Int? = o.optString("year").take(4).toIntOrNull()

    /** Out within the last 90 days, and not in the future. */
    fun isNew(released: Long?, now: Long) = released != null && released <= now && now - released <= NEW_DAYS * DAY

    /* ------------------------------------------------------------ what a run starts from */

    class Seeds(
        /** Artists you like, strongest first: their name as written and their summed vote. */
        val artists: List<Pair<String, Double>>,
        /** Artists skipped far more than played (Match.firstArtist): never suggested. */
        val avoid: Set<String>,
        /** Every kept song, archived ones too, in any version. */
        val kept: SongMatch.Seen,
        /** The same votes as /api/recommend: [id, weight, fresh]. */
        val signals: JSONArray,
    )

    /** The library's songs in any version: none of them is suggested. */
    fun keys(snap: Snapshot): SongMatch.Seen = SongMatch.songsSeen(snap.tracks.filter { !it.preview }, { it.title }, { it.artist })

    fun isKept(x: WebSong, kept: SongMatch.Seen) = x.have != null || kept.has(x.title, x.artist)

    private fun firstName(artist: String) = artist.split(Match.artistSplit)[0].trim()

    /** [votes]: the listening profile's votes (Recommendations.votes); without one, likes, plays and skips alone. */
    fun seeds(snap: Snapshot, votes: Map<String, Recommendations.Vote> = emptyMap(), taste: (Track) -> SoundSpace.Taste): Seeds {
        val weight = HashMap<String, Double>()
        val names = HashMap<String, String>()
        val signals = JSONArray()
        for (t in snap.shown) {
            if (t.preview) continue
            val v = votes[t.id]
            val ta = if (v == null) taste(t) else null
            val w = v?.weight ?: Preference.vote(ta!!)
            signals.put(JSONArray().put(t.id).put(w).put(v?.fresh ?: Preference.fresh(ta!!)))
            if (w == 0.0) continue
            val key = Match.firstArtist(t.artist)
            if (key.isNotEmpty() && key != "unknown artist") {
                weight[key] = (weight[key] ?: 0.0) + w
                names.getOrPut(key) { firstName(t.artist) }
            }
        }
        val artists = weight.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { names.getValue(it.key) to it.value }
        val avoid = weight.filterValues { it <= -1.0 }.keys
        return Seeds(artists, avoid, keys(snap), signals)
    }

    /** This turn's slice of a list, going round: each run looks at the next ones. */
    fun <T> rotate(list: List<T>, turn: Int, n: Int): List<T> {
        if (list.size <= n) return list
        return (0 until n).map { list[((turn.toLong() * n + it) % list.size).toInt()] }
    }

    /* ------------------------------------------------------------ a run */

    /**
     * A run's requests: one at a time, [spacing] apart, at most [max]. Stops at once when the run is
     * cancelled or no longer [allowed] (turned off, no source, the app left). A request that fails is null.
     */
    class Budget(val max: Int = MAX_REQUESTS, val spacing: Long = SPACING_MS, val allowed: () -> Boolean = { true }) {
        @Volatile var used = 0; private set
        suspend fun <T> ask(block: () -> T?): T? {
            if (used >= max) return null
            if (used > 0) delay(spacing)
            coroutineContext.ensureActive()
            if (!allowed()) throw CancellationException("discovery is not allowed now")
            used++
            return try { runInterruptible { block() } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    class Pick(val song: WebSong, val score: Double, val released: Long?)
    class Haul(val releases: List<Pick>, val suggestions: List<Pick>, val requests: Int, val atHome: Boolean = false, val homeLacks: Boolean = false)

    private class Cand(var song: WebSong, var score: Double, var released: Long?)
    private class Release(val raw: JSONObject, val artist: String, val w: Double, val date: Long?, val year: Int?)
    private class Similar(val name: String) { var w = 0.0; var count = 0 }

    private val SONG_ID = Regex("^[\\w.~-]{1,80}$")
    private fun songsOf(a: JSONArray?): List<WebSong> = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
        .filter { SONG_ID.matches(it.optString("id")) }.map(WebSong::from)
    private fun objectsOf(a: JSONArray?): List<JSONObject> = a?.let { (0 until minOf(it.length(), 40)).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()

    fun hasVectors(x: WebSong): Boolean {
        val clap = x.raw.opt("clap") as? String ?: return false
        val eg = x.raw.opt("eg") as? String ?: return false
        return clap.length <= 4200 && eg.length <= 4200
    }

    /** Lower in a list of results, a little less likely. */
    private fun decay(i: Int) = maxOf(0.5, 1.0 - 0.05 * i)

    /**
     * One run. [home]: ask home's /api/discover first (home ranking is on and the routing allows the home).
     * [rank]: of songs with sound vectors, the indices that fit your profile; null when there is no profile.
     */
    suspend fun run(seeds: Seeds, catalog: Catalog, now: Long, turn: Int, budget: Budget, home: Boolean, rank: (List<WebSong>) -> Set<Int>?): Haul {
        if (seeds.artists.isEmpty()) return Haul(emptyList(), emptyList(), 0)
        var lacks = false
        if (home) {
            val body = JSONObject().put("signals", seeds.signals)
            val reply = budget.ask {
                try { catalog.atHome(body) } catch (e: HomeError) { if (e.status == 404 || e.status == 405 || e.status == 501) lacks = true; throw e }
            }
            if (reply != null && (reply.has("releases") || reply.has("suggestions"))) return fromHome(reply, seeds, now, budget.used)
        }
        // One place per song: its slowed, sped up and other versions by one of its artists share it.
        val pool = ArrayList<Cand>()
        val byName = HashMap<String, MutableList<Cand>>()
        fun add(x: WebSong, score: Double, released: Long?) {
            if (x.have != null || x.title.isBlank() || x.artist.isBlank()) return
            if (seeds.kept.has(x.title, x.artist) || Match.firstArtist(x.artist) in seeds.avoid) return
            val who = SongMatch.artistsOf(x.artist)
            val others = byName.getOrPut(SongMatch.songName(x.title)) { ArrayList() }
            val c = others.firstOrNull { o -> SongMatch.artistsOf(o.song.artist).any { it in who } }
                ?: return Cand(x, score, released).let { pool += it; others += it }
            c.score = maxOf(c.score, score)
            if (c.released == null) c.released = released
            if (better(x, c.song)) c.song = x
        }
        val top = seeds.artists.first().second
        val mine = seeds.artists.associate { Match.firstArtist(it.first) to it.second / top }
        val releases = mutableListOf<Release>()
        val similar = LinkedHashMap<String, Similar>()

        // Artists you like: their popular songs, their releases, the artists like them.
        for ((name, weight) in rotate(seeds.artists.take(SEED_POOL), turn, ARTISTS)) {
            val page = budget.ask { catalog.artist(name) } ?: continue
            val w = (weight / top).coerceIn(0.0, 1.0)
            val me = Match.firstArtist(name)
            songsOf(page.optJSONArray("top")).filter { Match.firstArtist(it.artist) == me }.take(10)
                .forEachIndexed { i, x -> add(x, (0.55 + 0.35 * w) * decay(i), dateOf(x.raw)) }
            for (k in listOf("singles", "albums")) for (r in objectsOf(page.optJSONArray(k))) {
                if (r.optString("id").isBlank() && r.optString("title").isBlank()) continue
                val raw = JSONObject(r.toString())
                if (raw.optString("source").isBlank() && page.optString("source").isNotBlank()) raw.put("source", page.optString("source"))
                releases += Release(raw, name, w, dateOf(r), yearOf(r))
            }
            for (s in objectsOf(page.optJSONArray("similar"))) {
                val n = s.optString("name").trim().take(150)
                val key = Match.firstArtist(n)
                if (key.isEmpty() || key in mine || key in seeds.avoid) continue
                similar.getOrPut(key) { Similar(n) }.let { it.count++; it.w = maxOf(it.w, w) }
            }
        }

        // Their releases: dated ones from the last 90 days first, then a year-only one from this year
        // (its full page may carry the date; if not, its songs can still be suggestions).
        val today = LocalDate.ofEpochDay(now / DAY)
        val sinceYear = if (today.dayOfYear <= NEW_DAYS) today.year - 1 else today.year
        val dated = releases.filter { isNew(it.date, now) }.sortedByDescending { it.date }
        val maybe = releases.filter { it.date == null && (it.year ?: 0) >= sinceYear }.sortedByDescending { it.year }.take(2)
        for (r in (dated + maybe).distinctBy { it.raw.optString("id").ifBlank { it.raw.optString("title") } }.take(ALBUMS)) {
            val detail = budget.ask { catalog.album(r.raw, r.artist) } ?: continue
            val date = dateOf(detail) ?: r.date
            val me = Match.firstArtist(r.artist)
            songsOf(detail.optJSONArray("tracks")).filter { Match.firstArtist(it.artist) == me }.take(12)
                .forEachIndexed { i, x -> add(x, (0.6 + 0.35 * r.w) * decay(i), dateOf(x.raw) ?: date) }
        }

        // Artists like them: those named by more of your artists first.
        for (s in similar.values.sortedWith(compareByDescending<Similar> { it.count }.thenByDescending { it.w }).take(SIMILAR)) {
            val found = budget.ask { catalog.search(s.name) } ?: continue
            val me = Match.firstArtist(s.name)
            found.filter { Match.firstArtist(it.artist) == me }.take(6)
                .forEachIndexed { i, x -> add(x, (0.35 + 0.25 * s.w + 0.05 * minOf(3, s.count - 1)) * decay(i), null) }
        }

        // Your sound profile has the last word where the source gave sound vectors.
        val cands = pool.toList()
        val heard = cands.filter { hasVectors(it.song) }.take(24)
        if (heard.isNotEmpty()) {
            coroutineContext.ensureActive()
            val fits = try { runInterruptible { rank(heard.map { it.song }) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (fits != null) heard.forEachIndexed { i, c -> if (i in fits) c.score += 0.3 else c.score = -1.0 }
        }
        coroutineContext.ensureActive()
        return choose(cands, now, budget.used, lacks)
    }

    /** Of two versions of one song: the one with sound vectors (it can be checked against your profile), then the song itself. */
    private fun better(x: WebSong, than: WebSong): Boolean {
        val heard = hasVectors(x).compareTo(hasVectors(than))
        return if (heard != 0) heard > 0 else !SongMatch.isVersion(x.title) && SongMatch.isVersion(than.title)
    }

    private fun choose(cands: List<Cand>, now: Long, used: Int, lacks: Boolean): Haul {
        // Two by one artist; only a row still short of songs takes more of theirs.
        fun capped(list: List<Cand>, max: Int, caps: List<Int>): List<Cand> {
            val per = HashMap<String, Int>()
            val ids = HashSet<String>()
            val out = ArrayList<Cand>()
            for (cap in caps) for (c in list) {
                if (out.size >= max) return out
                val a = Match.firstArtist(c.song.artist)
                val n = per[a] ?: 0
                if (n >= cap || !ids.add(c.song.prefix + ":" + c.song.id)) continue
                per[a] = n + 1
                out += c
            }
            return out
        }
        val releases = capped(cands.filter { it.score > 0 && isNew(it.released, now) }
            .sortedWith(compareByDescending<Cand> { it.released }.thenByDescending { it.score }), MAX_RELEASES, listOf(PER_ARTIST))
        val taken = releases.mapTo(HashSet()) { it.song.prefix + ":" + it.song.id }
        val suggestions = capped(cands.filter { it.score >= MIN_SCORE && (it.song.prefix + ":" + it.song.id) !in taken }
            .sortedByDescending { it.score }, MAX_SUGGESTIONS, listOf(PER_ARTIST, 2 * PER_ARTIST))
        return Haul(releases.map { pick(it) }, suggestions.map { pick(it) }, used, homeLacks = lacks)
    }

    /** Without its sound vectors: what is kept and shown stays small. */
    private fun pick(c: Cand) = Pick(lean(c.song), c.score, c.released)
    private fun lean(x: WebSong) = WebSong.from(JSONObject(x.raw.toString()).apply { remove("clap"); remove("eg") })

    /**
     * Home's answer: its releases (home checked their dates; one that carries a date older than 90 days
     * moves to suggestions) and suggestions, deduplicated and capped like the phone's own.
     */
    private fun fromHome(reply: JSONObject, seeds: Seeds, now: Long, used: Int): Haul {
        val cands = ArrayList<Cand>()
        val seen = SongMatch.Seen()
        fun take(a: JSONArray?, release: Boolean) = songsOf(a).forEachIndexed { i, x ->
            if (x.have != null || x.title.isBlank() || seeds.kept.has(x.title, x.artist) || Match.firstArtist(x.artist) in seeds.avoid || !seen.add(x.title, x.artist)) return@forEachIndexed
            val date = dateOf(x.raw)
            val released = if (release && (date == null || isNew(date, now))) date ?: now else null
            cands += Cand(x, 1.0 - 0.01 * i, released)
        }
        take(reply.optJSONArray("releases"), true)
        take(reply.optJSONArray("suggestions"), false)
        return choose(cands, now, used, false).let { Haul(it.releases, it.suggestions, used, atHome = true) }
    }

    /* ------------------------------------------------------------ throttle and cache */

    /** What the last runs left (files/discover.json): when, where the rotation is, and the songs found. */
    data class Cache(
        val at: Long = 0, val tried: Long = 0, val turn: Int = 0, val noHomeUntil: Long = 0,
        val releases: List<Pick> = emptyList(), val suggestions: List<Pick> = emptyList(),
    )

    /** Whether a run may start now: four hours after the last full one, half an hour after one cut short; forced, ten minutes. */
    fun due(c: Cache, now: Long, forced: Boolean): Boolean {
        if (c.tried > now || c.at > now) return true
        return if (forced) now - c.tried >= FORCED_MS else now - c.at >= EVERY_MS && now - c.tried >= RETRY_MS
    }

    fun load(file: File): Cache = runCatching {
        val j = JSONObject(file.readText())
        fun picks(a: JSONArray?) = objectsOf(a).mapNotNull { o ->
            val s = o.optJSONObject("song") ?: return@mapNotNull null
            if (!SONG_ID.matches(s.optString("id"))) return@mapNotNull null
            Pick(WebSong.from(s), o.optDouble("score", 0.0), if (o.has("released")) o.optLong("released") else null)
        }
        Cache(j.optLong("at"), j.optLong("tried"), j.optInt("turn"), j.optLong("noHomeUntil"), picks(j.optJSONArray("releases")), picks(j.optJSONArray("suggestions")))
    }.getOrElse { Cache() }

    fun save(file: File, c: Cache) {
        fun picks(l: List<Pick>) = JSONArray(l.map { p -> JSONObject().put("song", p.song.raw).put("score", p.score).apply { p.released?.let { put("released", it) } } })
        val text = JSONObject().put("v", 1).put("at", c.at).put("tried", c.tried).put("turn", c.turn).put("noHomeUntil", c.noHomeUntil)
            .put("releases", picks(c.releases)).put("suggestions", picks(c.suggestions)).toString()
        // A few dozen songs: far below this; a source sending huge fields is not kept.
        if (text.length > 256 * 1024) return
        runCatching { File(file.path + ".tmp").apply { writeText(text); renameTo(file) } }
    }

    /**
     * What a run found, topped up with what earlier runs found and is still valid (app/discovery.js mergeFound):
     * the rows stay full when sources answer little. Releases only while new, nothing kept since, one song once.
     */
    fun merged(releases: List<Pick>, suggestions: List<Pick>, old: Cache?, kept: SongMatch.Seen, now: Long): Pair<List<Pick>, List<Pick>> {
        val seen = SongMatch.Seen()
        fun take(out: MutableList<Pick>, n: Int, list: List<Pick>, ok: (Pick) -> Boolean = { true }) {
            for (p in list) {
                if (out.size >= n) return
                if (p.song.title.isBlank() || isKept(p.song, kept) || !ok(p) || seen.has(p.song.title, p.song.artist)) continue
                seen.add(p.song.title, p.song.artist)
                out += p
            }
        }
        val r = ArrayList<Pick>(); val s = ArrayList<Pick>()
        take(r, MAX_RELEASES, releases)
        take(r, MAX_RELEASES, old?.releases.orEmpty()) { isNew(it.released, now) }
        take(s, MAX_SUGGESTIONS, suggestions)
        take(s, MAX_SUGGESTIONS, old?.suggestions.orEmpty())
        return r to s
    }

    /** What Home shows from a cache: releases still new, nothing kept since, one song once. */
    fun shown(c: Cache, kept: SongMatch.Seen, now: Long): Pair<List<WebSong>, List<WebSong>> =
        merged(c.releases.filter { isNew(it.released, now) }, c.suggestions, null, kept, now).let { (r, s) -> r.map { it.song } to s.map { it.song } }
}
