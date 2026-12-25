package app.still.music

import app.still.kit.*
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.ListeningProfile
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Collections

/**
 * The listening profile in the app (Profile.kt): the time heard of the song that plays, the signals taken
 * at the tap, both skip counters, clearing with the opt-in, what reaches the home, and "Less like this".
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ProfileTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var lib: Library
    private var up = 1_000_000L
    private var now = 21000 * ListeningProfile.DAY
    /** Each test its own song ids: the play counts are kept for good, as in the app. */
    private val run = "p" + System.nanoTime().toString(36)
    private fun id(name: String) = "$run-$name"
    private val seconds = 200.0
    private val duration: (String) -> Double = { seconds }

    @Before fun setUp() {
        lib = Fixtures.load()
        Home.hook = null
        Toasts.dismiss()
        Profile.elapsedRealtime = { up }
        Profile.clock = { now }
        Stats.endExploring()
        Recommendations.clock = { now }
        Recommendations.configure(on = false)
        Profile.forget()
        Recommendations.configure(on = true)
    }

    @After fun tearDown() {
        Recommendations.configure(on = false)
        Home.hook = null
        Profile.elapsedRealtime = android.os.SystemClock::elapsedRealtime
        Stats.endExploring()
        Profile.clock = System::currentTimeMillis
        Recommendations.clock = System::currentTimeMillis
    }

    /** [song] plays for [heardMs] from the start, then the next one starts. */
    private fun listen(song: String, heardMs: Long, chosen: Boolean = false, before: () -> Unit = {}): Boolean {
        if (chosen) Profile.chose(song)
        Profile.arrived(song, 0, queued = false, from = "", durationOf = duration)
        up += heardMs; Profile.at(song, heardMs)
        before()
        return Profile.arrived(null, 0, false, "", duration)
    }

    private fun events(id: String) = Profile.core.events().filter { it.id == id }

    /** A library song of its own with this id (a copy of a fixture). */
    private fun track(id: String, like: String = "low-tide") = Track(JSONObject(Fixtures.t(like).raw.toString()).put("id", id))

    private fun pauseAfter(song: String, heardMs: Long) {
        Profile.arrived(song, 0, false, "", duration)
        up += heardMs
        Profile.at(song, heardMs)
        Profile.paused(song, true)
    }

    @Test fun shuffleCountsASkipBetweenTicksAtThreeSecondsAndOnlyOnce() {
        ShuffleMemory.reset()
        try {
            fun skip(id: String, ms: Long) {
                ShuffleMemory.arrived(id)
                listen(id, ms)
            }
            skip("night-drive", 2999)
            assertNull(ShuffleMemory.outgoing())
            skip("paper-moons", 3000)
            assertEquals(setOf("paper-moons"), ShuffleMemory.outgoing()!!.played.keys)
            ShuffleMemory.arrived("satellites")
            ShuffleMemory.clock = { now }
            listen("satellites", 3800) {
                ShuffleMemory.heard("satellites", 3.0)
                now += 800
            }
            assertEquals(now - 800, ShuffleMemory.outgoing()!!.played["satellites"])
        } finally {
            ShuffleMemory.reset()
        }
    }

    @Test fun takingBackAnOlderPairKeepsTheNewerProfileSave() {
        ShuffleMemory.reset()
        try {
            val a = ShuffleMemory.Moment(Fixtures.t("satellites"), Fixtures.t("night-drive"))
            val b = ShuffleMemory.Moment(Fixtures.t("paper-moons"), Fixtures.t("satellites"))
            ShuffleMemory.toggle(a)
            ShuffleMemory.toggle(b)
            assertEquals(ListeningProfile.Type.Save, events(a.t.id).single().type)
            ShuffleMemory.toggle(a)
            assertTrue(events(a.t.id).isEmpty())
            assertEquals(ListeningProfile.Type.Save, events(b.t.id).single().type)
            shadowOf(Looper.getMainLooper()).idle()
            Toasts.act()
            assertTrue(events(b.t.id).isEmpty())
        } finally {
            ShuffleMemory.reset()
            Toasts.dismiss()
        }
    }

    @Test fun threeMinutesPausedThenAnotherSongSaysNothingEvenToRadio() {
        val song = id("rest")
        pauseAfter(song, 8_000)
        up += 120_000
        Profile.paused(song, true) // a second pause signal must not restart the timer
        up += 60_000
        assertFalse(Profile.arrived(id("next"), 0, false, "", duration))
        assertEquals(0, Stats.taste(song, false).plays)
        assertEquals(0, Stats.taste(song, false).skips)
        assertTrue(events(song).isEmpty())
        assertFalse(song in Stats.avoidIds())
        // The next song has its own session.
        up += 8_000
        Profile.at(id("next"), 8_000)
        assertTrue(Profile.arrived(null, 0, false, "", duration))
    }

    @Test fun resumingKeepsTheRestEvenBetweenTheSkipAndPlayThresholds() {
        for (heard in listOf(8_000L, 45_000L)) {
            val song = id("resume-$heard")
            pauseAfter(song, heard)
            up += 180_000
            Profile.paused(song, false)
            up += 2_000
            Profile.at(song, heard + 2_000)
            assertFalse(Profile.arrived(null, 0, false, "", duration))
            assertTrue(events(song).isEmpty())
            assertEquals(0, Stats.taste(song, false).plays)
            assertEquals(0, Stats.taste(song, false).skips)
            assertFalse(song in Stats.avoidIds())
        }
    }

    @Test fun aLongPauseKeepsAPlayAtOneMinuteOrHalfAShortSong() {
        for ((length, heard) in listOf(200.0 to 60_000L, 40.0 to 20_000L)) {
            val song = id("play-$length")
            pauseAfter(song, heard)
            up += 240_000
            assertFalse(Profile.arrived(null, 0, false, "", durationOf = { length }))
            assertEquals(1, Stats.taste(song, false).plays)
            assertEquals(0, Stats.taste(song, false).skips)
            assertEquals(listOf(ListeningProfile.Type.Listen), events(song).map { it.type })
        }
    }

    @Test fun aShortPauseStillCountsAnEarlySkip() {
        val song = id("short")
        pauseAfter(song, 8_000)
        up += 179_999
        assertTrue(Profile.arrived(null, 0, false, "", duration))
        assertEquals(1, Stats.taste(song, false).skips)
        assertEquals(listOf(ListeningProfile.Type.Skip), events(song).map { it.type })
        assertTrue(song in Stats.avoidIds())
    }

    @Test fun seekingAroundIsNotListening() {
        val song = id("seek")
        Profile.arrived(song, 0, false, "", duration)
        up += 5_000; Profile.at(song, 5_000)
        // Jumped to near the end, heard a moment, left: no skip, no play, nothing learned.
        assertFalse(Profile.seeked(song, 5_000, 190_000, duration))
        up += 3_000; Profile.at(song, 193_000)
        assertFalse(Profile.arrived(null, 0, false, "", duration))
        assertEquals(0, Stats.taste(song, false).skips)
        assertEquals(0, Stats.taste(song, false).plays)
        assertTrue(events(song).isEmpty())
        // The same 8 s without the seek: a skip on both counters.
        val other = id("plain")
        assertTrue(listen(other, 8_000))
        assertEquals(1, Stats.taste(other, false).skips)
        assertEquals(listOf(ListeningProfile.Type.Skip), events(other).map { it.type })
    }

    @Test fun aRealListenCountsAsAPlayAndAChosenOneMoreThanAutoplay() {
        val picked = id("picked")
        val auto = id("auto")
        listen(picked, 150_000, chosen = true)
        listen(auto, 150_000)
        assertEquals(1, Stats.taste(picked, false).plays)
        assertEquals(1, Stats.taste(auto, false).plays)
        assertTrue(events(picked).single().chosen)
        assertFalse(events(auto).single().chosen)
        val v = Recommendations.votes(lib.now.copy(tracks = lib.now.tracks + track(picked) + track(auto)))
        assertTrue(v.byId.getValue(picked).weight > v.byId.getValue(auto).weight)
    }

    @Test fun saveThenSkipIsNeutralForBothSkipCounters() {
        val song = id("saved")
        Profile.arrived(song, 0, false, "", duration)
        up += 10_000; Profile.at(song, 10_000)
        // Saved at the tap, 10 s in: a quick save to that playlist.
        Profile.saved(song, "pl-private") { 10_000 }
        assertFalse(Profile.arrived(null, 0, false, "", duration))
        assertEquals(0, Stats.taste(song, false).skips)
        val e = events(song).single()
        assertEquals(ListeningProfile.Type.Save, e.type)
        assertTrue(e.quick)
        // A like while it plays is a save too.
        val liked = id("liked")
        lib.set(lib.now.copy(tracks = lib.now.tracks + track(liked)))
        assertFalse(listen(liked, 9_000) { lib.toggleLike(liked) })
        assertEquals(0, Stats.taste(liked, false).skips)
        // Saved earlier in the session, skipped now: still a save, on both counters.
        val earlier = id("earlier")
        Profile.saved(earlier, "pl-other") { 0 }
        assertFalse(listen(earlier, 6_000))
        assertEquals(0, Stats.taste(earlier, false).skips)
        assertEquals(listOf(ListeningProfile.Type.Save), events(earlier).map { it.type })
    }

    @Test fun likedSongRestsTwiceThenSteersAndOnlyTheRealSkipIsShared() {
        val song = id("favourite")
        lib.set(lib.now.copy(tracks = lib.now.tracks + track(song), likes = lib.now.likes + song))
        repeat(2) {
            assertFalse(listen(song, 5_000))
            assertEquals(now, Stats.taste(song, true).tired)
            assertFalse(song in Stats.avoidIds())
            assertEquals(0, Recommendations.votes(lib.now).byId.getValue(song).local.skips)
            now += 60_000
        }
        assertTrue(Stats.exploring)
        assertTrue(listen(song, 5_000))
        assertTrue(song in Stats.avoidIds())
        assertEquals(0L, Stats.taste(song, true).tired)
        assertEquals(1, Recommendations.votes(lib.now).byId.getValue(song).local.skips)
        Profile.flush()
        Profile.reload()
        val skips = events(song)
        assertEquals(listOf(true, true, false), skips.map { it.known })
        assertTrue(skips.all { it.type == ListeningProfile.Type.Skip })
        val json = JSONArray(ListeningProfile.encode(skips))
        assertTrue(json.getJSONObject(0).getBoolean("known"))
        assertFalse(json.getJSONObject(2).has("known"))
    }

    @Test fun onlyRecentOrFrequentPlaysCountAndALongPauseDoesNotStartExploring() {
        val song = id("recent")
        listen(song, 60_000)
        now += 3 * ListeningProfile.DAY - 1
        assertFalse(listen(song, 5_000))
        pauseAfter(song, 5_000)
        up += 180_000
        assertFalse(Profile.arrived(null, 0, false, "", duration))
        assertFalse(Stats.exploring)
        assertEquals(2, events(song).size)
        now++
        assertTrue(listen(song, 5_000))
        repeat(2) { listen(song, 60_000) }
        now += 10 * ListeningProfile.DAY
        assertFalse(listen(song, 5_000))
        assertFalse(Stats.exploring)
        assertFalse(listen(song, 5_000))
        assertTrue(Stats.exploring)
        listen(song, 60_000)
        assertEquals(0L, Stats.taste(song, false).tired)
        assertFalse(listen(song, 5_000))
        assertEquals(1, Stats.taste(song, false).skips)
    }

    @Test fun exploringAndRestHaveSeparateClocksEvenWithLearningOff() {
        Recommendations.configure(on = false)
        val song = id("frequent")
        repeat(3) { listen(song, 60_000) }
        assertFalse(listen(song, 5_000))
        now += 10 * 60_000
        assertFalse(listen(song, 5_000))
        assertFalse(Stats.exploring)
        now += 30 * ListeningProfile.DAY
        assertFalse(listen(song, 5_000))
        now += 9 * 60_000
        assertFalse(listen(song, 5_000))
        assertTrue(Stats.exploring)
        now += 9 * 60_000
        listen(song, 60_000)
        assertFalse(listen(song, 5_000))
        now += 30 * 60_000 - 1
        assertTrue(Stats.exploring)
        now++
        assertFalse(Stats.exploring)
        assertTrue(events(song).isEmpty())
    }

    @Test fun repeatedEarlySkipsPushASongDown() {
        val song = id("skipped")
        val snap = lib.now.copy(tracks = lib.now.tracks + track(song))
        listen(song, 7_000)
        // One early skip on its own says nothing.
        assertEquals(0.0, Recommendations.votes(snap).byId.getValue(song).weight, 0.0)
        now += ListeningProfile.DAY
        listen(song, 4_000)
        now += ListeningProfile.DAY
        listen(song, 9_000)
        assertEquals(3, Stats.taste(song, false).skips)
        assertTrue(Recommendations.votes(snap).byId.getValue(song).weight < 0)
        assertFalse(Recommendations.votes(snap).byId.getValue(song).fresh)
    }

    @Test fun replayAfterBackAndMovingUpTheQueueCount() {
        val song = id("again")
        Profile.chose(song)
        Profile.arrived(song, 0, false, "", duration)
        up += 120_000; Profile.at(song, 120_000)
        // Back, 2 minutes in: that listen ends, a deliberate replay begins.
        Profile.replay(song)
        assertTrue(Profile.seeked(song, 120_000, 0, duration))
        up += 150_000; Profile.at(song, 150_000)
        Profile.arrived(null, 0, false, "", duration)
        assertEquals(2, Stats.taste(song, false).plays)
        assertEquals(listOf(true, true), events(song).map { it.chosen })
        // Back right at the start of a song barely heard is an ordinary seek.
        val brief = id("brief")
        Profile.arrived(brief, 0, false, "", duration)
        up += 10_000; Profile.at(brief, 10_000)
        Profile.replay(brief)
        assertFalse(Profile.seeked(brief, 10_000, 0, duration))

        // Moved up the queue (at the drag, before the player hears of it); moved down says nothing.
        val queued = id("queued")
        Playback.move(QueueEntry(queued, 4, false), -2)
        Playback.move(QueueEntry(queued, 2, false), -1)
        assertEquals(listOf(ListeningProfile.Type.Queue), events(queued).map { it.type })
        val down = id("down")
        Playback.move(QueueEntry(down, 2, false), 3)
        assertTrue(events(down).isEmpty())
    }

    @Test fun aSongPlayedFromAPlaylistTeachesThatPlaylistsUse() {
        val pl = lib.now.playlists.first()
        val song = pl.items.first().trackId!!
        Profile.arrived(song, 0, queued = false, from = pl.name, durationOf = duration)
        up += 150_000; Profile.at(song, 150_000)
        Profile.arrived(null, 0, false, "", duration)
        assertEquals(pl.id, events(song).last().list)
        // Queued by hand: not the playlist's.
        Profile.arrived(song, 0, queued = true, from = pl.name, durationOf = duration)
        up += 150_000; Profile.at(song, 150_000)
        Profile.arrived(null, 0, false, "", duration)
        assertNull(events(song).last().list)
    }

    @Test fun turningLearningOffClearsTheProfileButKeepsLikesAndPlayCounts() {
        val song = id("kept")
        listen(song, 150_000, chosen = true)
        val undo = Profile.saved(song, "pl-x") { 0 }
        Profile.queued(song)
        Profile.flush()
        assertTrue(Profile.file.exists())
        val likes = lib.now.likes
        val plays = Stats.taste(song, false).plays
        Recommendations.configure(on = false)
        Profile.flush()
        assertFalse(Profile.file.exists())
        assertTrue(Profile.core.events().isEmpty())
        // An old Undo brings nothing back, and nothing is learned while off.
        undo!!()
        Profile.queued(song)
        assertNull(Profile.less(song, "Someone"))
        listen(song, 150_000, chosen = true)
        assertTrue(Profile.core.events().isEmpty())
        Profile.flush()
        assertFalse(Profile.file.exists())
        assertEquals(likes, lib.now.likes)
        // Normal play counts go on.
        assertEquals(plays + 1, Stats.taste(song, false).plays)
        // On again: it starts empty, also when read back from the file.
        Recommendations.configure(on = true)
        Profile.reload()
        assertTrue(Profile.core.events().isEmpty())
    }

    @Test fun keptOnThePhoneSmallAndReadBack() {
        val song = id("file")
        Profile.saved(song, null) { 0 }
        Profile.flush()
        val text = Profile.file.readText()
        assertTrue(text.contains(song))
        Profile.reload()
        assertEquals(1, events(song).size)
        assertTrue(Profile.file.length() < ListeningProfile.MAX_BYTES)
    }

    @Test fun homeGetsBoundedSongVotesAndArtistInterestWithoutTheTimeline() {
        val loved = id("loved")
        val disliked = id("down")
        lib.set(lib.now.copy(tracks = lib.now.tracks + track(loved) + track(disliked, "paper-moons"), likes = lib.now.likes + loved))
        // Liked, played a lot and chosen again and again: past four before the clamp.
        repeat(12) { listen(loved, 200_000, chosen = true) }
        Profile.saved(loved, "pl-secret-list") { 0 }
        // Skipped many times, then Less like this. Since contextual skips the vote leaves skips to the profile,
        // and Less like this sets it to min(0, base) - 3, as on the desktop (listening-profile.js weight).
        repeat(12) { listen(disliked, 3_000); now += ListeningProfile.DAY / 4 }
        Profile.less(disliked, "Ivy Lane")
        Profile.lookedAt("KHAOS")
        val bodies = Collections.synchronizedList(mutableListOf<JSONObject>())
        Home.hook = { route, _, body ->
            if (route == "/api/recommend") bodies += body as JSONObject
            JSONObject().put("scores", JSONArray()).put("picks", JSONArray())
        }
        Recommendations.configure(on = true, home = true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val until = System.currentTimeMillis() + 10_000
        while (bodies.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
        val body = bodies.first()
        assertEquals(setOf("signals", "artists"), body.keys().asSequence().toSet())
        val artists = body.getJSONArray("artists")
        assertEquals(2, artists.length())
        assertEquals(mapOf("ivy lane" to 0.0, "khaos" to .5), (0 until artists.length()).associate {
            val artist = artists.getJSONArray(it)
            assertEquals(2, artist.length())
            artist.getString(0) to artist.getDouble(1)
        })
        val signals = body.getJSONArray("signals")
        val byId = HashMap<String, JSONArray>()
        for (i in 0 until signals.length()) {
            val s = signals.getJSONArray(i)
            assertEquals(3, s.length())
            assertTrue(s.get(0) is String && s.get(1) is Number && s.get(2) is Boolean)
            assertTrue(Math.abs(s.getDouble(1)) <= 4.0)
            byId[s.getString(0)] = s
        }
        assertEquals(4.0, byId.getValue(loved).getDouble(1), 0.0)
        assertEquals(-3.0, byId.getValue(disliked).getDouble(1), 0.0)
        assertFalse(byId.getValue(loved).getBoolean(2))
        // No playlist id, time or listening history in the ranking request.
        val text = body.toString()
        assertFalse(text.contains("pl-secret-list"))
        assertFalse(text.contains(now.toString()))
        assertFalse(text.contains("\"listen\"") || text.contains("\"skip\"") || text.contains("chosen"))
    }

    /* ---------------------------------------------------------------- the song menu */

    private lateinit var ui: Ui

    private fun showMenu(t: Track) {
        rule.setContent { StillMusicUi(FakeDeck(), lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.menu = t }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    @Test fun lessLikeThisWithUndoAndNothingElse() {
        val t = Fixtures.t("copper-sky")
        val less = StillMusicApp.text(R.string.less_like_this)
        showMenu(t)
        rule.onNodeWithText(less).performClick()
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(Profile.blocked(t.id))
        assertTrue(Profile.downranked("Ivy Lane"))
        assertEquals(StillMusicApp.text(R.string.less_said), Toasts.shown?.text)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        // Set aside: the menu no longer offers it, Home's For you leaves it out.
        rule.runOnIdle { ui.menu = t }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText(less).fetchSemanticsNodes().isEmpty())
        Toasts.act()
        rule.waitForIdle()
        assertFalse(Profile.blocked(t.id))
        assertFalse(Profile.downranked("Ivy Lane"))
        assertTrue(rule.onAllNodesWithText(less).fetchSemanticsNodes().isNotEmpty())
        // Deliberately the only feedback: no More like this, no Why.
        for (word in listOf("More like this", "Why", "Mehr davon", "Warum")) assertTrue(rule.onAllNodesWithText(word, substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun lessLikeThisOffersToEnableLearningAndRecordsOnConsent() {
        Recommendations.configure(on = false)
        showMenu(Fixtures.t("polaroid"))
        rule.onNodeWithText("Less like this").performClick()
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Recommendations.enabled)
        assertFalse(Profile.blocked("polaroid"))
        assertEquals("For this, Still needs to learn what you like.", Toasts.shown?.text)
        assertEquals("Turn on", Toasts.shown?.action)
        rule.runOnIdle { Toasts.act() }
        rule.waitForIdle()
        assertTrue(Recommendations.enabled)
        assertTrue(Profile.blocked("polaroid"))
        assertEquals("Undo", Toasts.shown?.action)
    }

    @Test fun foundSongsSetAsideOrSkippedTwiceStayOffHome() {
        fun song(id: String, artist: String) = WebSong.from(JSONObject().put("id", id).put("title", id).put("artist", artist).put("prefix", "yt"))
        val a = song("$run-a", "Kept Band")
        val b = song("$run-b", "Set Aside")
        val c = song("$run-c", "Skipped")
        val d = song("$run-d", "Fine")
        Profile.less("other-song", "Set Aside")
        listen("yt:${c.id}", 5_000); listen("yt:${c.id}", 5_000)
        Profile.less("yt:${a.id}", null)
        assertEquals(listOf(d, b), Profile.shown(listOf(a, b, c, d)))
        // Off: shown as found.
        Recommendations.configure(on = false)
        assertEquals(listOf(a, b, c, d), Profile.shown(listOf(a, b, c, d)))
    }

    /* ---------------------------------------------------------------- words */

    @Test fun noStringNamesAFeeling() {
        val words = Regex("\\b(sad|sadness|happy|happiness|mood|moods|emotion|emotions|emotional|feeling|feelings|angry|anger|lonely|depressed|depression|anxious|anxiety|stressed|upset|cheer up|traurig|glücklich|stimmung|gefühl|gefühle|emotionen|wütend|einsam|deprimiert|ängstlich|gestresst|laune)\\b", RegexOption.IGNORE_CASE)
        val res = File("src/main/res")
        val files = listOf("values", "values-de").flatMap { File(res, it).listFiles { f -> f.name.startsWith("strings") }!!.toList() }
        assertTrue(files.size >= 2)
        val hits = files.flatMap { f -> Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>").findAll(f.readText()).filter { words.containsMatchIn(it.groupValues[2]) }.map { "${f.parentFile!!.name}/${it.groupValues[1]}" }.toList() }
        assertEquals(emptyList<String>(), hits)
        // The new words have no em or en dashes either.
        for (key in listOf(R.string.less_like_this, R.string.less_said, R.string.taste_note)) assertFalse(Regex("[\u2013\u2014]").containsMatchIn(StillMusicApp.text(key)))
    }
}
