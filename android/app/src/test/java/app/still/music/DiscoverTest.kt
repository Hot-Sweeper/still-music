package app.still.music

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.util.Collections

/** Discovery in the background (Discover.kt, Recommendations.kt): bounds, throttle, cancelling, routing, dates, dedupe, ranking. */
@RunWith(AndroidJUnit4::class)
class DiscoverTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val now = today.toEpochDay() * 86_400_000L + 12 * 3_600_000L
    private fun daysAgo(d: Long) = today.minusDays(d).toString()

    private fun song(id: String, title: String, artist: String, put: JSONObject.() -> Unit = {}): WebSong =
        WebSong.from(JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", "").put("have", JSONObject.NULL).apply(put))

    private fun songs(vararg x: WebSong) = JSONArray(x.map { it.raw })

    /** Answers everything, generously, and notes every request. */
    private class FakeCatalog : Discover.Catalog {
        val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var artistPage: (String) -> JSONObject? = { null }
        var albumPage: (JSONObject, String) -> JSONObject? = { _, _ -> null }
        var found: (String) -> List<WebSong> = { emptyList() }
        var home: (JSONObject) -> JSONObject? = { throw HomeError(404, "nothing here") }
        override fun artist(name: String): JSONObject? { calls += "artist:$name"; return artistPage(name) }
        override fun album(release: JSONObject, artist: String): JSONObject? { calls += "album:${release.optString("id")}"; return albumPage(release, artist) }
        override fun search(q: String): List<WebSong> { calls += "search:$q"; return found(q) }
        override fun atHome(body: JSONObject): JSONObject? { calls += "home"; return home(body) }
    }

    private fun seeds(n: Int = 12, kept: List<Pair<String, String>> = emptyList(), avoid: Set<String> = emptySet()) =
        Discover.Seeds((1..n).map { "Artist $it" to (n + 1 - it).toDouble() }, avoid, SongMatch.songsSeen(kept, { it.first }, { it.second }),
            JSONArray().put(JSONArray().put("night-drive").put(2.0).put(false)).put(JSONArray().put("satellites").put(0.0).put(true)))

    /** An artist page with plenty in it: more releases and similar artists than any run may look at. */
    private fun page(name: String) = JSONObject()
        .put("top", songs(*Array(10) { song("${name.hashCode().toUInt()}t$it", "$name hit $it", name) }))
        .put("albums", JSONArray((0 until 10).map { JSONObject().put("id", "${name.replace(' ', '_')}-a$it").put("title", "$name album $it").put("date", daysAgo(10L + it)) }))
        .put("singles", JSONArray((0 until 10).map { JSONObject().put("id", "${name.replace(' ', '_')}-s$it").put("title", "$name single $it").put("year", "2026") }))
        .put("similar", JSONArray((0 until 10).map { JSONObject().put("name", "Like $name $it") }))

    private fun generous() = FakeCatalog().apply {
        artistPage = { page(it) }
        albumPage = { r, a -> JSONObject().put("tracks", songs(*Array(12) { song(r.optString("id") + "x$it", "${r.optString("title")} track $it", a) })) }
        found = { q -> (0 until 20).map { song("${q.hashCode().toUInt()}q$it", "$q song $it", if (q.startsWith("Like ")) q else "Someone $it") } }
    }

    private fun run(seeds: Discover.Seeds, cat: Discover.Catalog, turn: Int = 0, home: Boolean = false, rank: (List<WebSong>) -> Set<Int>? = { null }) =
        runBlocking { Discover.run(seeds, cat, now, turn, Discover.Budget(spacing = 0), home, rank) }

    private val originalMetered = Recommendations.metered

    @Before fun setUp() {
        // Advancing the looper also runs ranking and profile sync. Keep them off the real network.
        Home.hook = { _, _, _ -> throw HomeError(404, "nothing here") }
        Home.reached()
        Fixtures.load()
        Recommendations.configure(on = false)
        Recommendations.catalog = Discover.FromSources
        Recommendations.spacing = 0
        Recommendations.clock = { now }
        Recommendations.metered = { false }
        Sources.use(MusicFrom.HomeThenPhone)
        Recommendations.cacheFile.delete()
    }

    @After fun tearDown() {
        val job = Recommendations.running
        Recommendations.configure(on = false)
        runBlocking { job?.join() }
        Fixtures.awaitProfileIdle()
        Home.hook = null
        Recommendations.metered = originalMetered
        Recommendations.catalog = Discover.FromSources
        Recommendations.spacing = Discover.SPACING_MS
        Recommendations.clock = System::currentTimeMillis
        Sources.use(MusicFrom.HomeThenPhone)
        Recommendations.cacheFile.delete()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /* ---------------------------------------------------------------- rotation bounds */

    @Test fun aRunStaysWithinItsBudgetAndEachKind() {
        val cat = generous()
        val haul = run(seeds(), cat)
        assertTrue("${cat.calls.size} requests", cat.calls.size <= Discover.MAX_REQUESTS)
        assertEquals(cat.calls.size, haul.requests)
        assertEquals(Discover.ARTISTS, cat.calls.count { it.startsWith("artist:") })
        assertEquals(Discover.ALBUMS, cat.calls.count { it.startsWith("album:") })
        assertEquals(Discover.SIMILAR, cat.calls.count { it.startsWith("search:") })
        // A smaller budget is never overrun, whatever the pages offer.
        val tight = generous()
        val few = runBlocking { Discover.run(seeds(), tight, now, 0, Discover.Budget(max = 5, spacing = 0), false) { null } }
        assertEquals(5, tight.calls.size)
        assertEquals(5, few.requests)
    }

    @Test fun theRotationUsesOnlyArtists() {
        val asked = (0 until 3).map { turn -> generous().also { run(seeds(), it, turn) }.calls }
        val artists = asked.map { c -> c.filter { it.startsWith("artist:") }.toSet() }
        assertEquals(setOf("artist:Artist 1", "artist:Artist 2", "artist:Artist 3", "artist:Artist 4"), artists[0])
        assertEquals(setOf("artist:Artist 5", "artist:Artist 6", "artist:Artist 7", "artist:Artist 8"), artists[1])
        // Three turns have seen all twelve of the pool, none twice.
        assertEquals(12, artists.flatten().toSet().size)
        assertTrue(asked.flatten().filter { it.startsWith("search:") }.all { it.startsWith("search:Like") })
        // Fewer artists than a turn takes: each once.
        assertEquals(listOf("Artist 1", "Artist 2"), Discover.rotate(listOf("Artist 1", "Artist 2"), 7, Discover.ARTISTS))
    }

    @Test fun nothingLikedNothingAsked() {
        val cat = generous()
        val haul = run(Discover.Seeds(emptyList(), emptySet(), SongMatch.Seen(), JSONArray()), cat)
        assertTrue(cat.calls.isEmpty())
        assertTrue(haul.releases.isEmpty() && haul.suggestions.isEmpty())
    }

    @Test fun seedsIgnoreGenreAndPersonalTags() {
        fun t(id: String, artist: String, genre: String) = Track(JSONObject().put("id", id).put("title", id).put("artist", artist).put("genre", genre).put("file", "$id.opus"))
        val snap = Snapshot(tracks = listOf(t("a", "Neon Harbor & Friend", "House"), t("b", "Mara Vale", "my secret mood"), t("c", "Skipped Band", "Techno")), likes = listOf("a", "b"))
        val s = Discover.seeds(snap) { tr ->
            if (tr.id == "c") app.still.music.listen.SoundSpace.Taste(0, 6, 0, false) else app.still.music.listen.SoundSpace.Taste(0, 0, 0, tr.id in snap.liked)
        }
        assertEquals(listOf("Neon Harbor", "Mara Vale"), s.artists.map { it.first })
        assertEquals(setOf(Match.firstArtist("Skipped Band")), s.avoid)
        assertEquals(3, s.signals.length())
        assertTrue(s.kept.has("a", "Neon Harbor") && s.kept.has("a (Sped Up)", "Neon Harbor"))
        assertFalse(s.kept.has("a", "Someone Else"))
    }

    /* ---------------------------------------------------------------- throttle */

    @Test fun throttle() {
        val h = 3_600_000L
        assertTrue(Discover.due(Discover.Cache(), now, forced = false))
        val ran = Discover.Cache(at = now, tried = now)
        assertFalse(Discover.due(ran, now + 3 * h, false))
        assertTrue(Discover.due(ran, now + 4 * h, false))
        // A run cut short: half an hour before the next try.
        val cut = Discover.Cache(at = now - 10 * h, tried = now)
        assertFalse(Discover.due(cut, now + 20 * 60_000L, false))
        assertTrue(Discover.due(cut, now + 30 * 60_000L, false))
        // Turned on just now: at once, but never twice in ten minutes.
        assertFalse(Discover.due(ran, now + 5 * 60_000L, forced = true))
        assertTrue(Discover.due(ran, now + 10 * 60_000L, forced = true))
        // A clock set back does not lock discovery out.
        assertTrue(Discover.due(ran, now - h, false))
    }

    @Test fun theAppRunsAtMostOnceInFourHours() {
        val cat = generous()
        Recommendations.catalog = cat
        Recommendations.configure(on = true, sources = true)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        val first = cat.calls.size
        assertTrue(first > 0)
        idle()
        assertTrue(Recommendations.suggestions.isNotEmpty())
        // Plays, library changes and coming back to the app all ask again: nothing goes out.
        for (i in 0 until 3) { Recommendations.discoverIfDue(); runBlocking { Recommendations.running?.join() } }
        assertEquals(first, cat.calls.size)
        val cache = Discover.load(Recommendations.cacheFile)
        assertEquals(now, cache.at)
        assertEquals(1, cache.turn)
        assertTrue("small: ${Recommendations.cacheFile.length()} bytes", Recommendations.cacheFile.length() < 64 * 1024)
        // Four hours on: the next turn.
        Recommendations.clock = { now + Discover.EVERY_MS }
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        assertTrue(cat.calls.size > first)
        assertEquals(2, Discover.load(Recommendations.cacheFile).turn)
    }

    /* ---------------------------------------------------------------- cancelling */

    @Test fun aCancelledRunAsksNothingMore() {
        val cat = generous()
        val scope = CoroutineScope(Dispatchers.IO)
        val job = scope.launch { Discover.run(seeds(), cat, now, 0, Discover.Budget(spacing = 1_500), false) { null } }
        waitFor { cat.calls.size == 1 }
        job.cancel()
        runBlocking { job.join() }
        Thread.sleep(1_800)
        assertEquals(1, cat.calls.size)
    }

    @Test fun aStuckRequestIsInterrupted() {
        val cat = generous().apply { artistPage = { Thread.sleep(30_000); null } }
        val job = CoroutineScope(Dispatchers.IO).launch { Discover.run(seeds(), cat, now, 0, Discover.Budget(spacing = 0), false) { null } }
        waitFor { cat.calls.size == 1 }
        val t0 = System.currentTimeMillis()
        job.cancel()
        runBlocking { withTimeout(3_000) { job.join() } }
        assertTrue(System.currentTimeMillis() - t0 < 3_000)
    }

    @Test fun turningItOffStopsARunAndForgetsWhatWasFound() {
        val cat = generous()
        Recommendations.catalog = cat
        Recommendations.spacing = 1_500
        Recommendations.configure(on = true, sources = true)
        Recommendations.discoverIfDue()
        waitFor { cat.calls.size == 1 }
        val job = Recommendations.running!!
        Recommendations.configure(sources = false)
        runBlocking { job.join() }
        Thread.sleep(1_800)
        idle()
        assertEquals(1, cat.calls.size)
        assertTrue(Recommendations.releases.isEmpty() && Recommendations.suggestions.isEmpty())
        assertFalse(Recommendations.cacheFile.exists())
    }

    @Test fun leavingTheAppForAMinuteStopsARun() {
        val cat = generous()
        Recommendations.catalog = cat
        Recommendations.spacing = 1_500
        Recommendations.configure(on = true, sources = true)
        Recommendations.discoverIfDue()
        waitFor { cat.calls.size == 1 }
        Recommendations.left()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(61))
        runBlocking { Recommendations.running?.join() }
        val after = cat.calls.size
        Thread.sleep(1_800)
        assertEquals(after, cat.calls.size)
        assertTrue(after < 5)
        assertFalse(Recommendations.mayDiscover())
        Recommendations.cameToFront()
        assertTrue(Recommendations.mayDiscover())
    }

    /* ---------------------------------------------------------------- nothing goes out when off */

    @Test fun noNetworkWhenTheOptInOrTheSourceIsOff() {
        val routes = Collections.synchronizedList(mutableListOf<String>())
        Home.hook = { route, _, _ -> routes += route; JSONObject() }
        // Learn what I like on, Explore off.
        Recommendations.configure(on = true, sources = false)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running?.join() }
        // Explore on, but no source: music from this phone only, with no plugin.
        Sources.use(MusicFrom.Phone)
        Recommendations.configure(on = true, sources = true)
        assertFalse(Recommendations.mayDiscover())
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running?.join() }
        // Everything off.
        Sources.use(MusicFrom.HomeThenPhone)
        Recommendations.configure(on = false, sources = true)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running?.join() }
        // On mobile data it asks, as songs download over it too (on unless switched off, Mirror.mobile)...
        Recommendations.metered = { true }
        Recommendations.configure(on = true, sources = true)
        assertTrue(Mirror.mobile)
        assertTrue(Recommendations.mayDiscover())
        // ...and with that switched off it waits for Wi-Fi.
        StillMusicApp.instance.getSharedPreferences("mirror", android.content.Context.MODE_PRIVATE).edit().putBoolean("mobile", false).commit()
        assertFalse(Recommendations.mayDiscover())
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running?.join() }
        idle()
        assertTrue("asked $routes", routes.none { it.startsWith("/api/web/") || it.startsWith("/api/discover") })
        // And the control: on, with a source, it does ask.
        Recommendations.metered = { false }
        Recommendations.configure(on = true, sources = true)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        assertTrue(routes.any { it.startsWith("/api/web/artist") })
    }

    /* ---------------------------------------------------------------- dates */

    @Test fun onlyAFullRecentDateIsNew() {
        fun d(v: Any) = Discover.dateOf(JSONObject().put("date", v))
        assertEquals(LocalDate.of(2026, 11, 30).toEpochDay() * 86_400_000L, d("2026-11-30"))
        assertEquals(LocalDate.of(2026, 11, 30).toEpochDay() * 86_400_000L, Discover.dateOf(JSONObject().put("releaseDate", "2026-11-30T00:00:00Z")))
        assertNull(d("2026"))
        assertNull(d(2026))
        assertNull(d(""))
        assertNull(d("2026-13-40"))
        assertNull(d("30.11.2026"))
        assertNull(Discover.dateOf(JSONObject().put("year", "2026")))
        assertTrue(Discover.isNew(d(daysAgo(89)), now))
        assertFalse(Discover.isNew(d(daysAgo(91)), now))
        assertFalse(Discover.isNew(d(today.plusDays(3).toString()), now))
        assertFalse(Discover.isNew(null, now))
    }

    @Test fun aYearAloneIsASuggestionNeverANewRelease() {
        val cat = FakeCatalog().apply {
            artistPage = { name ->
                JSONObject().put("singles", JSONArray()
                    .put(JSONObject().put("id", "dated").put("title", "Dated").put("date", daysAgo(20)))
                    .put(JSONObject().put("id", "yearly").put("title", "Yearly").put("year", "2026"))
                    .put(JSONObject().put("id", "old").put("title", "Old").put("date", daysAgo(200)))
                    .put(JSONObject().put("id", "bare").put("title", "Bare")))
            }
            albumPage = { r, a -> JSONObject().put("tracks", songs(song(r.optString("id") + "1", r.optString("title") + " song", a))) }
        }
        val haul = run(seeds(1), cat)
        // The old and the undated ones are not even opened.
        assertEquals(listOf("artist:Artist 1", "album:dated", "album:yearly"), cat.calls)
        assertEquals(listOf("Dated song"), haul.releases.map { it.song.title })
        assertTrue(haul.suggestions.any { it.song.title == "Yearly song" })
        assertTrue(haul.releases.none { it.song.title == "Yearly song" })
        // A song that says its own full date counts; one with only a year does not.
        val top = FakeCatalog().apply {
            artistPage = { JSONObject().put("top", songs(song("a1", "Fresh", "Artist 1") { put("released", daysAgo(5)) }, song("a2", "This year", "Artist 1") { put("year", 2026) })) }
        }
        val h2 = run(seeds(1), top)
        assertEquals(listOf("Fresh"), h2.releases.map { it.song.title })
        assertEquals(listOf("This year"), h2.suggestions.map { it.song.title })
    }

    /* ---------------------------------------------------------------- dedupe */

    @Test fun keptSongsVersionsAndRepeatsAppearOnce() {
        val kept = listOf("Night Drive" to "Artist 1")
        val cat = FakeCatalog().apply {
            artistPage = {
                JSONObject().put("top", songs(
                    song("k1", "Night Drive (Remix)", "Artist 1"),
                    song("k2", "Night Drive - Live Version", "Artist 1"),
                    song("h1", "Have it", "Artist 1") { put("have", "some-id") },
                    song("s1", "Sunrise", "Artist 1"),
                    song("s2", "Sunrise (Slowed)", "Artist 1"),
                    song("s3", "SUNRISE", "Artist 1 feat. Someone"),
                )).put("similar", JSONArray().put(JSONObject().put("name", "Twin")))
            }
            found = { q -> listOf(song("t1", "Echo", "Twin"), song("t2", "Echo (Extended Mix)", "Twin"), song("s4", "Sunrise", "Artist 1")) }
        }
        val haul = run(seeds(1, kept = kept), cat)
        val titles = (haul.releases + haul.suggestions).map { Match.key(it.song.title, it.song.artist) }
        assertEquals(titles.distinct(), titles)
        assertEquals(setOf(Match.key("Sunrise", "Artist 1"), Match.key("Echo", "Twin")), titles.toSet())
        // Two by one artist; a row still short takes up to twice as many of theirs, never more.
        val many = FakeCatalog().apply { artistPage = { JSONObject().put("top", songs(*Array(8) { song("m$it", "Song $it", "Artist 1") })) } }
        assertEquals(2 * Discover.PER_ARTIST, run(seeds(1), many).suggestions.size)
    }

    @Test fun oneVersionOfEachSongByOneOfItsArtists() {
        val vec = vectors()
        val cat = FakeCatalog().apply {
            artistPage = {
                JSONObject().put("top", songs(
                    song("f1", "Impacto Fantasma - Sped Up", "Artist 1"),
                    song("f2", "Impacto Fantasma", "Artist 1, Holly"),
                    song("r1", "FUNK RYZEN (Super Slowed)", "Artist 1") { put("clap", vec.first).put("eg", vec.second) },
                    song("r2", "FUNK RYZEN", "Artist 1"),
                    song("p1", "X - Part 2", "Artist 1"),
                    song("p2", "X", "Artist 1"),
                )).put("similar", JSONArray().put(JSONObject().put("name", "Stranger")))
            }
            // Someone else's song of the same name is another song.
            found = { listOf(song("o1", "Impacto Fantasma", "Stranger")) }
        }
        val haul = run(seeds(1), cat) { list -> list.indices.toSet() }
        val got = haul.suggestions.map { it.song.id }.toSet()
        // The plain song rather than its version; sound vectors before both.
        assertEquals(setOf("f2", "r1", "p1", "p2", "o1"), got)
    }

    @Test fun aShortRowTakesMoreByOneArtist() {
        val wide = FakeCatalog().apply {
            artistPage = { name -> JSONObject().put("top", songs(*Array(10) { song("${name.replace(' ', '_')}-$it", "$name song $it", name) })) }
        }
        // Two artists only: two apiece first, then up to four each, never more.
        val narrow = run(seeds(2), wide).suggestions.map { Match.firstArtist(it.song.artist) }
        assertEquals(4 * Discover.PER_ARTIST, narrow.size)
        assertEquals(setOf(2), narrow.take(4).groupingBy { it }.eachCount().values.toSet())
        assertTrue(Discover.MAX_SUGGESTIONS >= app.still.music.listen.Preference.PICKS)
    }

    @Test fun earlierFindsKeepTheRowFull() {
        fun pick(id: String, title: String, artist: String = "Artist $id", released: Long? = null) = Discover.Pick(song(id, title, artist), 1.0, released)
        val d = { days: Long -> Discover.dateOf(JSONObject().put("date", daysAgo(days))) }
        val old = Discover.Cache(
            releases = listOf(pick("r-old", "Old release", released = d(200)), pick("r-fresh", "Still new", released = d(30))),
            suggestions = listOf(pick("a", "Night Drive (Slowed)", "Artist 1"), pick("k", "Kept now", "Artist 9")) + (0 until 30).map { pick("o$it", "Old find $it") },
        )
        val kept = SongMatch.songsSeen(listOf("Kept now" to "Artist 9"), { it.first }, { it.second })
        val (r, s) = Discover.merged(listOf(pick("r-new", "Brand new", released = d(2))), listOf(pick("n1", "Night Drive", "Artist 1"), pick("n2", "Fresh find")), old, kept, now)
        assertEquals(listOf("r-new", "r-fresh"), r.map { it.song.id })
        // The new ones first, then earlier ones: no second version of a song, nothing kept since, no more than a row.
        assertEquals(listOf("n1", "n2"), s.take(2).map { it.song.id })
        assertTrue(s.none { it.song.id == "a" || it.song.id == "k" })
        assertEquals(Discover.MAX_SUGGESTIONS, s.size)
        // What Home shows from a cache: one song once, across both rows.
        val twice = Discover.Cache(releases = listOf(pick("x1", "Hands Up", "Artist 1", d(3))), suggestions = listOf(pick("x2", "Hands Up (Sped Up)", "Artist 1"), pick("x3", "Other")))
        val (sr, ss) = Discover.shown(twice, SongMatch.Seen(), now)
        assertEquals(listOf("x1"), sr.map { it.id })
        assertEquals(listOf("x3"), ss.map { it.id })
    }

    /* ---------------------------------------------------------------- ranking */

    @Test fun poorMatchesAreDropped() {
        val vec = vectors()
        val cat = FakeCatalog().apply {
            artistPage = { JSONObject().put("top", songs(
                song("v1", "Fits", "Artist 1") { put("clap", vec.first).put("eg", vec.second) },
                song("v2", "Does not fit", "Artist 1") { put("clap", vec.first).put("eg", vec.second) },
            )) }
            found = { q -> (0 until 10).map { song("g$it", "Genre $it", "Stranger $it") } + song("bad", "Skipped", "Disliked") }
        }
        val haul = run(seeds(1, avoid = setOf(Match.firstArtist("Disliked"))), cat) { list -> setOf(list.indexOfFirst { it.title == "Fits" }) }
        val titles = haul.suggestions.map { it.song.title }
        assertTrue(titles.contains("Fits"))
        assertFalse(cat.calls.any { it.startsWith("search:") })
        assertFalse(titles.contains("Does not fit"))
        assertFalse(titles.contains("Skipped"))
        assertTrue(haul.suggestions.all { it.score >= Discover.MIN_SCORE })
        // The sound vectors never stay in what is kept and shown.
        assertTrue(haul.suggestions.none { it.song.raw.has("clap") || it.song.raw.has("eg") })
        // No profile to compare with (nothing heard yet): the artist decides.
        val unranked = run(seeds(1), cat) { null }
        assertTrue(unranked.suggestions.map { it.song.title }.containsAll(listOf("Fits", "Does not fit")))
    }

    /** Two short vectors in the library's packing, enough for hasVectors. */
    private fun vectors() = app.still.music.listen.Listening.pack(FloatArray(4) { 0.5f }) to app.still.music.listen.Listening.pack(FloatArray(4) { 0.25f })

    /* ---------------------------------------------------------------- /api/discover and routing */

    @Test fun homeDiscoverGetsOnlyVotesThenFallsBackOn404() {
        val asked = Collections.synchronizedList(mutableListOf<Pair<String, Any?>>())
        Home.hook = { route, method, body ->
            asked += "$method $route" to body
            when {
                route == "/api/discover" -> throw HomeError(404, "nothing here")
                route.startsWith("/api/web/artist") -> JSONObject().put("artist", page("Artist 1"))
                route.startsWith("/api/web/album") -> JSONObject().put("album", JSONObject().put("tracks", songs(song("al1", "From the album", "Artist 1"))))
                route.startsWith("/api/web/search") -> JSONObject().put("songs", songs(song("se1", "Found", "Someone"))).put("sources", 1)
                else -> JSONObject()
            }
        }
        val s = seeds(2)
        val haul = run(s, Discover.FromSources, home = true)
        val (first, body) = asked.first()
        assertEquals("POST /api/discover", first)
        body as JSONObject
        assertEquals(setOf("signals"), body.keys().asSequence().toSet())
        val signal = body.getJSONArray("signals").getJSONArray(0)
        assertEquals(3, signal.length())
        assertTrue(signal.get(0) is String && signal.get(1) is Number && signal.get(2) is Boolean)
        // 404: this home has no discovery of its own. The phone's own lookups follow, and the home is spared it for a day.
        assertTrue(haul.homeLacks)
        assertFalse(haul.atHome)
        assertTrue(asked.drop(1).any { it.first.startsWith("GET /api/web/artist") })
        assertTrue(haul.suggestions.isNotEmpty() || haul.releases.isNotEmpty())
        // Every background call to home's web routes says so, so home warms no previews for it.
        val web = asked.map { it.first }.filter { it.startsWith("GET /api/web/search") || it.startsWith("GET /api/web/album") || it.startsWith("GET /api/web/artist") }
        assertTrue(web.isNotEmpty())
        assertTrue("$web", web.all { it.contains("background=1") })
        assertTrue(web.any { it.startsWith("GET /api/web/album") } && web.any { it.startsWith("GET /api/web/search") })
    }

    @Test fun anUnknownRouteAnswerAlsoFallsBack() {
        val cat = generous().apply { home = { throw HomeError(404, "unknown route") } }
        val haul = run(seeds(2), cat, home = true)
        assertEquals("home", cat.calls.first())
        assertTrue(haul.homeLacks)
        assertTrue(cat.calls.size > 1)
        // Home away or failing: local discovery too, and the home is asked again next time.
        val away = generous().apply { home = { throw HomeError(0, "away") } }
        val h2 = run(seeds(2), away, home = true)
        assertFalse(h2.homeLacks)
        assertTrue(away.calls.size > 1)
    }

    @Test fun homeAnswersAndThePhoneAsksNoSource() {
        val cat = generous().apply {
            home = { JSONObject()
                .put("releases", songs(song("r1", "New one", "Artist 1"), song("r2", "Old dated", "Artist 1") { put("date", daysAgo(200)) }))
                .put("suggestions", songs(song("p1", "Maybe", "Other"), song("p2", "Maybe (Remix)", "Other"), song("p3", "Kept already", "Artist 2"))) }
        }
        val haul = run(seeds(2, kept = listOf("Kept already (Slowed)" to "Artist 2")), cat, home = true)
        assertEquals(listOf("home"), cat.calls)
        assertTrue(haul.atHome)
        assertEquals(listOf("New one"), haul.releases.map { it.song.title })
        assertEquals(setOf("Old dated", "Maybe"), haul.suggestions.map { it.song.title }.toSet())
    }

    @Test fun phoneOnlyNeverAsksTheHome() {
        val routes = Collections.synchronizedList(mutableListOf<String>())
        Home.hook = { route, _, _ -> routes += route; JSONObject() }
        Recommendations.configure(on = true, home = true, sources = true)
        Sources.use(MusicFrom.Phone)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running?.join() }
        assertTrue("asked $routes", routes.isEmpty())
    }

    @Test fun withHomeRankingOffTheVotesStayOnThePhone() {
        val routes = Collections.synchronizedList(mutableListOf<String>())
        Home.hook = { route, _, _ -> routes += route; if (route.startsWith("/api/web/artist")) JSONObject().put("artist", page("Neon Harbor")) else JSONObject() }
        Recommendations.configure(on = true, home = false, sources = true)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        assertTrue(routes.isNotEmpty())
        assertTrue("asked $routes", routes.none { it.startsWith("/api/discover") || it.startsWith("/api/recommend") })
    }

    @Test fun aHomeWithoutDiscoveryIsSkippedForADay() {
        val routes = Collections.synchronizedList(mutableListOf<String>())
        Home.hook = { route, _, _ -> routes += route; if (route == "/api/discover") throw HomeError(404, "nothing here") else JSONObject() }
        Recommendations.configure(on = true, home = true, sources = true)
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        assertEquals(1, routes.count { it == "/api/discover" })
        assertTrue(Discover.load(Recommendations.cacheFile).noHomeUntil > now)
        Recommendations.clock = { now + Discover.EVERY_MS }
        Recommendations.discoverIfDue()
        runBlocking { Recommendations.running!!.join() }
        assertEquals(1, routes.count { it == "/api/discover" })
    }

    private fun waitFor(ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!ok()) { check(System.currentTimeMillis() < until) { "timed out" }; Thread.sleep(10) }
    }
}
