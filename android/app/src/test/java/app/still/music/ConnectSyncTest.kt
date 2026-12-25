package app.still.music

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * The phone's view of another device never drifts from what that device plays (Connect.kt, Playback.kt).
 * The case behind it: the phone showed "MONTAGEM SPOOKY", playing from Sounds like "drill", shuffle off,
 * with the right place and length, while the computer played "VIRA FESTA" from Peak with shuffle on. The
 * session had the right song but an older queue; the phone showed the queue's first song and its own
 * player's shuffle and list.
 */
@RunWith(AndroidJUnit4::class)
class ConnectSyncTest {
    private val here = FakeHere()
    private val sent = mutableListOf<Triple<String, String, JSONObject>>()
    private var now = 1_000_000L
    private var seq = 100
    /** What GET /api/session answers (the home's whole session). */
    private var homeSession: JSONObject? = null
    private var need: String? = null

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.clock = { now }
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            when {
                route == "/api/session" && method == "GET" -> JSONObject().put("session", homeSession ?: JSONObject.NULL).put("now", now)
                route == "/api/session" -> JSONObject().put("seq", ++seq).put("at", now).put("now", now).apply { need?.let { put("need", it) }; need = null }
                else -> JSONObject().put("ok", true)
            }
        }
        Connect.attach(here)
        Connect.markReady()
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.netHook = null
        Connect.clock = { System.currentTimeMillis() }
    }

    private fun settle() { Connect.drain(); shadowOf(Looper.getMainLooper()).idle() }
    private fun desk() = JSONObject().put("id", "desk-1234").put("name", "Spacestation").put("kind", "computer")
    private fun devices() = Connect.hear("devices", JSONObject().put("devices", JSONArray(listOf(JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone"), desk()))).put("now", now))
    private val drill = JSONObject().put("name", "Sounds like “drill”").put("key", "sound:drill")
    private val peak = JSONObject().put("name", "Peak").put("key", "playlist:peak")
    private fun drillSession(s: Int = 7) = JSONObject().put("v", 1).put("track", "night-drive").put("qi", 0)
        .put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons"))).put("ctx", drill)
        .put("pos", 10.0).put("dur", 214).put("playing", true).put("at", now).put("shuffle", false).put("repeat", false).put("device", desk()).put("seq", s)
    private fun hearSession(s: JSONObject) = Connect.hear("session", JSONObject().put("session", s).put("now", now))
    private fun patch(p: JSONObject) = Connect.hear("patch", JSONObject().put("patch", p.put("device", desk()).put("at", now)).put("now", now))
    private fun gets() = synchronized(sent) { sent.count { it.first == "GET" && it.second == "/api/session" } }
    private fun puts() = synchronized(sent) { sent.filter { it.first == "PUT" && it.second == "/api/session" }.map { it.third } }
    private val lib get() = StillMusicApp.instance.library.now
    private val vira = JSONObject().put("id", "vira-festa").put("title", "VIRA FESTA").put("artist", "Sayfalse, Aditya Sharma, TRXSHBXY").put("album", "").put("duration", 138.02).put("hasCover", true)

    @Test fun theRemotesSongListAndShuffleShowWhateverThePhonesPlayerDoes() {
        devices()
        hearSession(drillSession())
        assertEquals("night-drive", Playback.currentId)
        assertEquals("Sounds like “drill”", Playback.from)
        // The computer goes on to the next song by itself (a short report: the place, the song, its index).
        patch(JSONObject().put("track", "satellites").put("qi", 1).put("pos", 0.0).put("dur", 228).put("playing", true).put("shuffle", false).put("repeat", false).put("seq", 8))
        assertEquals("satellites", Playback.currentId)
        assertEquals(listOf("paper-moons"), Playback.upNext.map { it.id })
        assertEquals(listOf("night-drive"), Playback.earlier)
        // Then plays a playlist with shuffle on: everything it shows changes with it.
        patch(JSONObject().put("track", "blue-hour").put("qi", 0).put("queue", JSONArray(listOf("blue-hour", "copper-sky", "polaroid"))).put("ctx", peak)
            .put("pos", 0.0).put("dur", 262).put("playing", true).put("shuffle", true).put("repeat", true).put("seq", 9))
        assertEquals("blue-hour", Playback.currentId)
        assertEquals("Blue Hour", lib.track(Playback.currentId)?.title)
        assertEquals("Peak", Playback.from)
        assertTrue(Playback.shuffle)
        assertNotEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, Playback.repeat)
        assertEquals(listOf("copper-sky", "polaroid"), Playback.upNext.map { it.id })
        assertEquals(262_000L, Playback.durationMs)
    }

    @Test fun aSongNotInTheQueueThatCameWithItShowsItselfNeverTheQueuesFirst() {
        devices()
        hearSession(drillSession())
        here.calls.clear()
        // The incident: the song and its place arrive, the queue and list kept at home are still the old ones.
        patch(JSONObject().put("track", "vira-festa").put("meta", vira).put("qi", 0).put("pos", 52.0).put("dur", 138.02).put("playing", true).put("shuffle", true).put("repeat", false).put("seq", 8))
        assertEquals("vira-festa", Playback.currentId)
        val t = lib.track(Playback.currentId)
        assertEquals("VIRA FESTA", t?.title)
        assertEquals("Sayfalse, Aditya Sharma, TRXSHBXY", t?.artist)
        assertTrue(t!!.hasCover)
        assertEquals("", Playback.from) // not "Sounds like drill"
        assertTrue(Playback.shuffle)
        assertEquals(138_020L, Playback.durationMs)
        assertTrue(Playback.upNext.isEmpty())
        // The phone's player rests with that song, not the old list's first (Play here plays the right one).
        assertEquals(listOf("vira-festa"), Connect.remoteQueue()?.ids)
        assertEquals("follow:vira-festa:false", here.calls.last())
        // And it asks the home for the whole session at once.
        settle()
        assertEquals(1, gets())
    }

    @Test fun anUnknownSongWithoutItsDescriptionIsNeverShownAsTheSongBefore() {
        // An older home passes no `meta`: the song is still the one that plays, and the library is asked for it.
        devices()
        hearSession(drillSession())
        patch(JSONObject().put("track", "not-synced-yet").put("qi", 0).put("queue", JSONArray(listOf("not-synced-yet", "satellites"))).put("ctx", peak)
            .put("pos", 3.0).put("dur", 140).put("playing", true).put("shuffle", false).put("repeat", false).put("seq", 8))
        assertEquals("not-synced-yet", Playback.currentId)
        val t = lib.track(Playback.currentId)
        assertEquals("not-synced-yet", t?.id)
        assertNotEquals("Night Drive", t?.title)
        assertEquals(140.0, t!!.duration, 0.01)
        assertEquals("Peak", Playback.from)
    }

    @Test fun olderChangesAreDroppedAndAMissedOneFetchesTheWholeSession() {
        devices()
        hearSession(drillSession(7))
        patch(JSONObject().put("track", "satellites").put("qi", 1).put("pos", 0.0).put("seq", 8))
        assertEquals("satellites", Playback.currentId)
        // A change older than what the phone has is dropped.
        patch(JSONObject().put("track", "night-drive").put("qi", 0).put("pos", 99.0).put("seq", 8))
        patch(JSONObject().put("track", "night-drive").put("qi", 0).put("pos", 99.0).put("seq", 5))
        assertEquals("satellites", Playback.currentId)
        settle()
        assertEquals(0, gets())
        // One skipped (10 after 8): the whole session from the home replaces what the phone pieced together.
        homeSession = drillSession(11).put("track", "copper-sky").put("qi", 0).put("queue", JSONArray(listOf("copper-sky", "low-tide"))).put("ctx", peak).put("shuffle", true)
        patch(JSONObject().put("track", "paper-moons").put("qi", 2).put("pos", 0.0).put("seq", 10))
        settle()
        assertEquals(1, gets())
        assertEquals("copper-sky", Playback.currentId)
        assertEquals("Peak", Playback.from)
        assertTrue(Playback.shuffle)
        assertEquals(listOf("low-tide"), Playback.upNext.map { it.id })
    }

    @Test fun aNewLineReplacesTheSessionNothingOldIsKept() {
        devices()
        hearSession(drillSession(7).put("track", "vira-festa").put("queue", JSONArray(listOf("vira-festa"))).put("meta", vira))
        assertEquals("VIRA FESTA", lib.track(Playback.currentId)?.title)
        // Back on the line (reconnect, screen on): the home's whole session, which knows nothing of that song.
        hearSession(drillSession(20).put("track", "low-tide").put("queue", JSONArray(listOf("low-tide"))).put("ctx", JSONObject.NULL))
        assertEquals("low-tide", Playback.currentId)
        assertEquals("Low Tide", lib.track(Playback.currentId)?.title)
        assertNull(Connect.trackOf("vira-festa"))
        assertEquals("", Playback.from)
    }

    @Test fun backOnScreenThePhoneChecksTheSessionAtOnce() {
        devices()
        hearSession(drillSession(7))
        settle()
        val before = gets()
        homeSession = drillSession(9).put("track", "polaroid").put("queue", JSONArray(listOf("polaroid")))
        Connect.hold("app")
        settle()
        assertEquals(before + 1, gets())
        assertEquals("polaroid", Playback.currentId)
        Connect.release("app")
    }

    @Test fun whileThePhonePlaysEveryNewSongAndEveryHalfMinuteCarryTheWholePicture() {
        here.queue = listOf("glass-garden", "blue-hour", "polaroid"); here.qi = 0
        here.play(); settle()
        assertTrue(puts().last().has("queue"))
        assertEquals("Glass Garden", puts().last().optJSONObject("meta")?.optString("title"))
        // Only the place: a short report.
        now += 10_000; here.pos = 10.0; Connect.report(force = true); settle()
        assertFalse(puts().last().has("queue"))
        // The next song: everything again, though the queue is the same.
        now += 5_000; here.next(); Connect.report(force = true); settle()
        assertTrue(puts().last().has("queue"))
        assertEquals("blue-hour", puts().last().optString("track"))
        assertEquals("Blue Hour", puts().last().optJSONObject("meta")?.optString("title"))
        now += 10_000; Connect.report(force = true); settle()
        assertFalse(puts().last().has("queue"))
        // Half a minute without the whole picture: it goes again.
        now += 30_000; Connect.report(force = true); settle()
        assertTrue(puts().last().has("queue"))
        // The home kept another queue than a short report counted on: the next one carries everything.
        val before = puts().size
        now += 1_000; need = "full"; Connect.report(force = true); settle()
        // The reply on the main looper queued a second PUT on the network executor.
        settle()
        val retry = puts().drop(before)
        assertEquals(2, retry.size)
        assertFalse(retry.first().has("queue"))
        assertTrue(retry.last().has("queue"))
    }

    @Test fun aSongStartedHereWhileTheComputerPlaysTakesTheMusicAtOnce() {
        devices()
        hearSession(drillSession())
        assertEquals("night-drive", Playback.currentId)
        // Playback.play calls this before the service has started anything.
        Connect.startingHere()
        assertNull(Connect.remote)
        assertTrue(Connect.mine())
        // The player starts (PlaybackService's listener): its first report claims the music at home.
        here.queue = listOf("glass-garden", "blue-hour"); here.qi = 0
        here.play(); settle()
        assertTrue(puts().last().optBoolean("claim"))
        assertEquals("glass-garden", puts().last().optString("track"))
    }

    @Test fun twoCopiesOfTheComputerAreTwoDevicesAndCommandsGoToTheOneThatPlays() {
        // A copied profile ran next to the real app under one id; the home names each start (its run).
        devices()
        hearSession(drillSession().put("device", desk().put("run", "run-real")))
        Playback.toggle(); settle()
        val cmd = synchronized(sent) { sent.last { it.second == "/api/command" }.third }
        assertEquals("desk-1234", cmd.optString("to"))
        assertEquals("run-real", cmd.optString("run"))
    }

    @Test fun thePhonesPreviousStartIsNotARemote() {
        Connect.hear("hello", JSONObject().put("resumedRun", "old-run"))
        hearSession(drillSession().put("device", JSONObject().put("id", Connect.id).put("run", "old-run")))
        devices()
        assertTrue(Connect.mine())
        assertNull(Connect.remote)
    }

    @Test fun anotherCopyOfThisPhoneIsAnotherDevice() {
        here.queue = listOf("glass-garden"); here.qi = 0
        Connect.hear("devices", JSONObject().put("devices", JSONArray(listOf(JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone")))).put("now", now))
        // The session is this phone's id, but another start of it (its run is not this one's): not this phone's music.
        hearSession(drillSession().put("device", JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone").put("run", "someone-else")))
        assertFalse(Connect.mine())
        assertEquals("night-drive", Playback.currentId)
        // Its own reports name its run, and the session it keeps from them is its own.
        Connect.takeHere(); settle()
        assertEquals(Connect.run, puts().last().optString("run"))
        assertTrue(puts().last().optBoolean("claim"))
        assertTrue(Connect.mine())
    }
}
