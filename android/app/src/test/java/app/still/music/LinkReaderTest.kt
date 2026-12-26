package app.still.music

import app.still.music.ReadError.Why
import app.still.music.ui.firstPicks
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList

/** A playlist's embed page: a visitor's token and the first songs. */
internal fun embedPage(name: String, songs: List<Pair<String, String>>, token: String = "visitor"): String {
    val entity = JSONObject().put("name", name)
        .put("coverArt", JSONObject().put("sources", JSONArray().put(JSONObject().put("url", "https://i.scdn.co/image/small").put("width", 64)).put(JSONObject().put("url", "https://i.scdn.co/image/big").put("width", 640))))
        .put("trackList", JSONArray(songs.map { JSONObject().put("title", it.first).put("subtitle", it.second).put("duration", 200_000) }))
    val state = JSONObject().put("data", JSONObject().put("entity", entity))
        .put("settings", JSONObject().put("session", JSONObject().put("accessToken", token).put("accessTokenExpirationTimestampMs", System.currentTimeMillis() + 3_600_000)))
    return "<html><script id=\"__NEXT_DATA__\" type=\"application/json\">" + JSONObject().put("props", JSONObject().put("pageProps", JSONObject().put("state", state))) + "</script></html>"
}

/** One playlist as a profile lists it. */
internal fun profileList(id: String, name: String, owner: String, total: Int = 12, cover: String = "https://i.scdn.co/image/$id") = JSONObject()
    .put("id", id).put("name", name).put("owner", JSONObject().put("id", owner).put("display_name", if (owner == "me") "Robin Lake" else "Someone Else"))
    .put("images", JSONArray().put(JSONObject().put("url", cover))).put("tracks", JSONObject().put("total", total))

/** LinkReader against canned answers: nothing here goes near a network. */
@RunWith(AndroidJUnit4::class)
class LinkReaderTest {
    private val asked = CopyOnWriteArrayList<String>()
    private val profile = MusicLink.parse("https://open.spotify.com/user/me")!!
    private val playlist = MusicLink.parse("https://open.spotify.com/playlist/37i9dQZF1DX4WYpdgoIcn6")!!

    @Before fun setUp() { LinkReader.forget(); LinkReader.patience = 1 }
    @After fun tearDown() { LinkReader.hook = null; LinkReader.forget(); LinkReader.patience = 400 }

    private fun answer(block: (String, String?) -> String) {
        LinkReader.hook = { url, token ->
            asked += url
            assertTrue(url, url.startsWith("https://"))
            if (url.endsWith("/embed/playlist/37i9dQZF1DXcBWIGoYBM5M")) embedPage("Any", emptyList()) else {
                // The token goes to the services that ask for it, never to a page.
                assertEquals(url, !url.startsWith("https://open.spotify.com/") && "apple" !in url, token != null)
                block(url, token)
            }
        }
    }
    private fun page(items: List<JSONObject>, more: Boolean) = JSONObject().put("items", JSONArray(items)).put("next", if (more) "https://api.spotify.com/x" else JSONObject.NULL).toString()
    private fun fails(status: Int): Nothing = throw ReadError(Why.Away, "said $status", status)
    private fun why(block: suspend () -> Unit): Why? = runBlocking { try { block(); null } catch (e: ReadError) { e.why } }

    @Test fun aProfileGivesAllItsListsOwnOnesFirst() = runBlocking {
        val all = (0 until 73).map { profileList("list%018d".format(it), "List $it", if (it % 10 == 0) "other" else "me") } + profileList("list%018d".format(1), "List 1", "me")
        var busy = 2
        answer { url, _ ->
            if (busy-- > 0) fails(429)
            val at = url.substringAfter("offset=").toInt()
            page(all.drop(at).take(50), at + 50 < all.size)
        }
        val got = LinkReader.look(listOf(profile))
        assertTrue(got.profile)
        assertEquals("Robin Lake", got.name)
        assertEquals(73, got.lists.size)
        assertEquals(65, got.lists.takeWhile { it.by == null }.size)
        assertEquals("Someone Else", got.lists.last().by)
        assertEquals(BringList("Spotify:list000000000000000001", "https://open.spotify.com/playlist/list000000000000000001", "Spotify", "List 1", "https://i.scdn.co/image/list000000000000000001", 12), got.lists[0])
    }

    @Test fun whatAProfileCanAnswerInstead() {
        answer { _, _ -> fails(404) }
        assertEquals(Why.NoProfile, why { LinkReader.look(listOf(profile)) })
        answer { _, _ -> fails(503) }
        assertEquals(Why.Away, why { LinkReader.look(listOf(profile)) })
        answer { _, _ -> page(emptyList(), false) }
        runBlocking { assertTrue(LinkReader.look(listOf(profile)).run { this.profile && lists.isEmpty() }) }
        answer { _, _ -> "<html>changed</html>" }
        assertEquals(Why.Away, why { LinkReader.look(listOf(profile)) })
        assertEquals(Why.NoLink, why { LinkReader.look(emptyList()) })
    }

    @Test fun aCoverFromAnywhereElseIsLeftOut() = runBlocking {
        answer { _, _ -> page(listOf(profileList("list000000000000000001", "A", "me", cover = "https://example.org/x.jpg")), false) }
        assertNull(LinkReader.look(listOf(profile)).lists[0].cover)
        for (ok in listOf("https://i.scdn.co/a", "https://mosaic.scdn.co/a", "https://image-cdn-ak.spotifycdn.com/a", "https://is1-ssl.mzstatic.com/a.jpg")) assertTrue(ok, LinkReader.coverOk(ok))
        for (no in listOf("http://i.scdn.co/a", "https://scdn.co.example.org/a", "https://evilscdn.co/a", "https://a@example.org/i.scdn.co/a", "", "file:///i.scdn.co/a")) assertFalse(no, LinkReader.coverOk(no))
    }

    @Test fun aLongPlaylistIsReadWhole() = runBlocking {
        fun track(i: Int) = JSONObject().put("itemV2", JSONObject().put("data", JSONObject().put("__typename", if (i == 7) "Episode" else "Track").put("name", "Song $i")
            .put("artists", JSONObject().put("items", JSONArray().put(JSONObject().put("profile", JSONObject().put("name", "Ada"))).put(JSONObject().put("profile", JSONObject().put("name", "Bo")))))
            .put("albumOfTrack", JSONObject().put("name", "Album")).put("trackDuration", JSONObject().put("totalMilliseconds", 61_000))))
        answer { url, _ ->
            if ("/embed/" in url) embedPage("Short name", (0 until 100).map { "Song $it" to "Ada, Bo" })
            else {
                val at = JSONObject(URLDecoder.decode(url.substringAfter("variables=").substringBefore('&'), "UTF-8")).getInt("offset")
                JSONObject().put("data", JSONObject().put("playlistV2", JSONObject().put("name", "Whole").put("content",
                    JSONObject().put("totalCount", 230).put("items", JSONArray((at until minOf(at + 100, 230)).map(::track)))))).toString()
            }
        }
        val got = LinkReader.read(playlist)
        assertEquals("Whole", got.name)
        assertEquals("https://i.scdn.co/image/big", got.cover)
        assertEquals(229, got.items.size) // the podcast is no song
        got.items[0].run { assertEquals("Ada, Bo", getString("artist")); assertEquals("Album", getString("album")); assertEquals(61.0, getDouble("seconds"), 0.0) }
    }

    @Test fun theFirstHundredWhenNothingMoreAnswers() = runBlocking {
        answer { url, _ -> if ("/embed/" in url) embedPage("Mix", listOf("One" to "Ada", "" to "Nobody")) else fails(400) }
        val got = LinkReader.read(playlist)
        assertEquals(listOf("One"), got.items.map { it.getString("title") })
        // One link that cannot be read does not cost the others.
        answer { url, _ -> if ("/embed/album/" in url) "<html></html>" else if ("/embed/" in url) embedPage("Mix", listOf("One" to "Ada")) else fails(400) }
        val look = LinkReader.look(listOf(MusicLink.parse("https://open.spotify.com/album/0123456789")!!, playlist))
        assertEquals(listOf("Mix"), look.lists.map { it.name })
        assertFalse(look.profile)
        assertEquals(Why.NotPublic, why { LinkReader.look(listOf(MusicLink.parse("https://open.spotify.com/album/0123456789")!!)) })
    }

    @Test fun copiedSongsKeepTheirOrder() = runBlocking {
        val ids = (0 until 40).map { "s%021d".format(it) }
        val at = ids.associateBy(LinkReader::gid)
        answer { url, _ ->
            val id = at.getValue(url.substringAfter("/track/").substringBefore('?'))
            if (id == ids[3]) fails(404)
            JSONObject().put("name", "Song ${ids.indexOf(id)}").put("artist", JSONArray().put(JSONObject().put("name", "Ada"))).put("album", JSONObject().put("name", "Album")).put("duration", 1000).toString()
        }
        val got = LinkReader.songs(ids + "no id", "Liked")
        assertEquals((0 until 40).filter { it != 3 }.map { "Song $it" }, got.items.map { it.getString("title") })
        assertEquals("00000000000000000000000000000001", LinkReader.gid("0000000000000000000001"))
    }

    @Test fun anApplePlaylistIsReadFromItsPage() = runBlocking {
        val song = JSONObject().put("title", "Paper Moons").put("artistName", "Ada").put("duration", 181_000).put("tertiaryLinks", JSONArray().put(JSONObject().put("title", "Album")))
        val sections = JSONArray()
            .put(JSONObject().put("itemKind", "containerDetailHeaderLockup").put("items", JSONArray().put(JSONObject().put("title", "Chill").put("artwork",
                JSONObject().put("dictionary", JSONObject().put("url", "https://is1-ssl.mzstatic.com/a/{w}x{h}{c}.{f}").put("width", 3000).put("height", 3000))))))
            .put(JSONObject().put("itemKind", "trackLockup").put("items", JSONArray().put(song)))
        answer { _, _ -> "<script type=\"application/json\" id=\"serialized-server-data\">" + JSONObject().put("data", JSONArray().put(JSONObject().put("data", JSONObject().put("sections", sections)))) + "</script>" }
        val got = LinkReader.read(MusicLink.parse("https://geo.music.apple.com/de/playlist/chill/pl.64ad66f4-123?l=de")!!)
        assertEquals("Chill", got.name)
        assertEquals("https://is1-ssl.mzstatic.com/a/1000x1000bb.jpg", got.cover)
        got.items.single().run { assertEquals("Paper Moons", getString("title")); assertEquals("Ada", getString("artist")); assertEquals("Album", getString("album")) }
        assertEquals(listOf("https://music.apple.com/de/playlist/chill/pl.64ad66f4-123"), asked.toList())
    }

    @Test fun homesAnswerIsReadTheSame() {
        val got = BringOffer.from(JSONObject("""{"profile":true,"name":"Robin","songs":["a","b"],"lists":[
            {"ref":"Spotify:1","url":"https://open.spotify.com/playlist/1","source":"Spotify","name":"Mine","cover":"https://i.scdn.co/a","total":3},
            {"ref":"Spotify:2","url":"u","source":"Spotify","name":"Theirs","cover":"https://example.org/a","total":null,"by":""}]}"""))
        assertEquals(listOf("a", "b"), got.songs)
        assertEquals(3, got.lists[0].total); assertNull(got.lists[0].by)
        assertNull(got.lists[1].total); assertNull(got.lists[1].cover); assertEquals("", got.lists[1].by)
    }

    @Test fun ownListsThatAreNotHereAreThePicks() {
        fun l(ref: String, by: String? = null) = BringList(ref, "", "Spotify", ref, null, 1, by)
        assertEquals(listOf("mine"), firstPicks(listOf(l("mine"), l("here"), l("theirs", "Bo"), l("nameless", ""))) { it == "here" })
    }

    @Test fun theSameLinkTwiceAddsOnlyWhatIsNew() {
        val lib = Fixtures.load()
        fun s(title: String, artist: String) = JSONObject().put("title", title).put("artist", artist)
        val first = lib.savePlaylist(lib.brought(null, "Spotify:x", "Spotify", "https://open.spotify.com/playlist/x", "Road", listOf(s("One", "Ada"), s("One", "Ada"), s("Two", "Bo"))))
        assertEquals(listOf("One", "Two"), first.items.map { it.title })
        val entry = first.raw.getJSONArray("imports").getJSONObject(0)
        assertEquals(setOf("ref", "source", "url", "name", "at"), entry.keys().asSequence().toSet())
        val again = lib.savePlaylist(lib.brought(lib.broughtFrom("Spotify:x"), "Spotify:x", "Spotify", "https://open.spotify.com/playlist/x", "Renamed", listOf(s("two", "Bo"), s("Three", "Cy"))))
        assertEquals(first.id, again.id)
        assertEquals("Road", again.name)
        assertEquals(listOf("One", "Two", "Three"), again.items.map { it.title })
        assertEquals(1, again.raw.getJSONArray("imports").length())
        assertEquals(1, lib.now.playlists.count { "Spotify:x" in it.importedFrom })
    }

    @Test fun aCoverKeptHereIsNeverPartOfThePlaylist() {
        val lib = Fixtures.load()
        val made = lib.savePlaylist(lib.brought(null, "Spotify:y", "Spotify", "u", "Road", listOf(JSONObject().put("title", "One").put("artist", "Ada"))))
        val before = made.raw.toString()
        assertNull(PlaylistArt.source(made))
        PlaylistArt.keep(made.id, byteArrayOf(1, 2, 3))
        assertTrue(PlaylistArt.source(made)!!.startsWith("file:"))
        assertEquals(before, lib.now.playlists.single { it.id == made.id }.raw.toString())
        assertFalse(made.raw.has("hasCover"))
        PlaylistArt.sweep(emptySet())
        assertNull(PlaylistArt.source(made))
    }
}
