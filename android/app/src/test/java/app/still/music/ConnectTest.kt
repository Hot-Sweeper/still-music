package app.still.music

import android.content.Intent
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** This phone's player as Still Connect sees it, without ExoPlayer: it only remembers. */
class FakeHere : Here {
    var queue = listOf<String>()
    var qi = 0
    var pos = 0.0
    var playing = false
    var shuffle = false
    var repeat = false
    var ready = false
    val calls = mutableListOf<String>()
    var followed: Pair<ConnectQueue, Boolean>? = null

    override fun state() = if (queue.isEmpty()) null else HereState(queue, qi, null, pos, 200.0, playing, shuffle, repeat)
    override fun follow(q: ConnectQueue, posSec: Double, ready: Boolean) {
        calls += "follow:${q.ids.getOrNull(q.qi)}:$ready"
        followed = q to ready
        if (playing) return
        queue = q.ids; qi = q.qi; pos = posSec; shuffle = q.shuffle; repeat = q.repeat; this.ready = ready
    }
    // As PlaybackService's listener does: starting and pausing reach Connect.
    override fun play() { calls += "play"; playing = true; Connect.started() }
    override fun pause() { calls += "pause"; playing = false; Connect.changed(force = true) }
    override fun toggle() = if (playing) pause() else play()
    override fun shuffle(on: Boolean) { shuffle = on; Connect.changed(force = true) }
    override fun repeat(on: Boolean) { repeat = on; Connect.changed(force = true) }
    override fun next() { calls += "next"; qi++; Connect.changed() }
    override fun prev() { calls += "prev" }
    override fun seek(sec: Double) { calls += "seek:$sec"; pos = sec; Connect.changed(force = true) }
}

/** Still Connect's rules on the phone, against a pretend home (requests answered in the test). */
@RunWith(AndroidJUnit4::class)
class ConnectTest {
    private val here = FakeHere()
    private val sent = mutableListOf<Triple<String, String, JSONObject>>()
    private var now = 1_000_000L
    // The home's count of changes only grows: past the 7 of the sessions heard here.
    private var seq = 1000

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.clock = { now }
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            if (route == "/api/session") JSONObject().put("seq", ++seq).put("at", now).put("now", now) else JSONObject().put("ok", true)
        }
        Connect.attach(here)
        // As after the home's first word (or 6 s without one).
        Connect.markReady()
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.netHook = null
        Connect.clock = { System.currentTimeMillis() }
    }

    private fun settle() { Connect.drain(); shadowOf(Looper.getMainLooper()).idle() }
    private fun desk(id: String = "desk-1234", name: String = "Studio") = JSONObject().put("id", id).put("name", name).put("kind", "computer")
    private fun devices(vararg d: JSONObject) = Connect.hear("devices", JSONObject().put("devices", JSONArray(listOf(JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone")) + d.toList())).put("now", now))
    private fun session(playing: Boolean, track: String = "satellites", qi: Int = 1, pos: Double = 30.0, at: Long = now) = JSONObject()
        .put("v", 1).put("track", track).put("qi", qi).put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons")))
        .put("pos", pos).put("dur", 228).put("playing", playing).put("at", at).put("shuffle", false).put("repeat", true)
        .put("ctx", JSONObject().put("name", "Road trip").put("key", "playlist:pl-roadtrip")).put("device", desk()).put("seq", 7)
    private fun hearSession(s: JSONObject) = Connect.hear("session", JSONObject().put("session", s).put("now", now))
    private fun last(route: String) = synchronized(sent) { sent.last { it.second == route }.third }

    @Test fun movingTheSecondCopySurvivesAStaleReportUntilTheOwnerAnswers() {
        val owner = desk().put("run", "main")
        devices(owner)
        val queue = listOf("night-drive", "paper-moons", "satellites", "paper-moons")
        val keys = listOf("play", "copy1", "other", "copy2")
        val old = session(true, queue.first(), 0).put("device", owner).put("repeat", false)
            .put("queue", JSONArray(queue)).put("entryIds", JSONArray(keys))
        hearSession(old)
        val (first, middle, second) = Playback.upNext
        Playback.move(second, -2)
        settle()
        val command = sent.singleOrNull { it.second == "/api/command" }?.third
        assertEquals("queue", command?.optString("action"))
        assertEquals("main", command!!.getString("run"))
        assertEquals("move", command.getString("op"))
        assertEquals("copy2", command.getString("entry"))
        assertTrue(command.has("after") && command.isNull("after"))
        val moved = listOf(second, first, middle)
        fun keysOf(rows: List<QueueEntry>) = app.still.music.ui.queueRows(rows).map { it.key }
        assertEquals(keysOf(moved), keysOf(Playback.upNext))
        assertEquals(listOf("paper-moons", "paper-moons", "satellites"), Playback.upNext.map { it.id })
        val optimistic = keysOf(Playback.upNext)
        assertTrue(Playback.queuePending)
        hearSession(JSONObject(old.toString()).put("seq", 8).put("pos", 45.0))
        assertEquals(optimistic, keysOf(Playback.upNext))
        assertEquals(queue, here.queue)
        val report = JSONObject().put("device", owner).put("seq", 9).put("editId", command.getString("editId")).put("queueOk", true)
            .put("queue", JSONArray(listOf(queue[0], queue[3], queue[1], queue[2])))
            .put("entryIds", JSONArray(listOf("play", "copy2", "copy1", "other")))
        Connect.hear("patch", JSONObject().put("patch", report))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2600))
        assertEquals(optimistic, keysOf(Playback.upNext))
        assertFalse(Playback.queuePending)
        assertFalse(Connect.session!!.has("editId"))
        assertEquals("satellites", here.queue.last())
        assertFalse(here.playing)
    }

    @Test fun remoteEditsDoNotTouchThePhoneAndRollBackOnRejectionOrSilence() {
        devices(desk())
        hearSession(session(false).put("repeat", false).put("entryIds", JSONArray(listOf("prev", "play", "next"))))
        Toasts.dismiss()
        Playback.remove(Playback.upNext.single())
        assertTrue(Playback.upNext.isEmpty())
        settle()
        assertEquals("remove", last("/api/command").getString("op"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2400))
        assertTrue(Playback.upNext.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals("paper-moons", Playback.upNext.single().id)
        assertNotNull(Toasts.shown)
        Toasts.dismiss()
        Connect.netHook = { _, _, _ -> throw HomeError(400, "unknown command") }
        Playback.playNext("blue-hour")
        assertEquals("blue-hour", Playback.upNext.first().id)
        settle()
        assertEquals("paper-moons", Playback.upNext.single().id)
        assertNotNull(Toasts.shown)
        assertFalse(here.playing)
        assertTrue(sent.none { it.first == "PUT" })
    }

    @Test fun theFirstReceiptDoesNotUndoASecondDragAndChangingRunsCancelsItsTimer() {
        val owner = desk().put("run", "main")
        devices(owner)
        val old = session(true, "night-drive", 0).put("device", owner)
            .put("entryIds", JSONArray(listOf("play", "sat1", "moon")))
        hearSession(old)
        Toasts.dismiss()
        Playback.playNext("blue-hour")
        val blue = Playback.upNext.first()
        Playback.move(blue, 2)
        settle()
        val (insert, move) = sent.filter { it.first == "POST" }.map { it.third }
        assertEquals(insert.getString("editId"), move.getString("entry"))
        assertEquals("moon", move.getString("after"))
        val report = JSONObject().put("device", owner).put("seq", 8).put("editId", insert.getString("editId"))
            .put("queueOk", true).put("queue", JSONArray(listOf("night-drive", "blue-hour", "satellites", "paper-moons")))
            .put("entryIds", JSONArray(listOf("play", blue.entryId, "sat1", "moon")))
        Connect.hear("patch", JSONObject().put("patch", report))
        assertEquals(listOf("satellites", "paper-moons", "blue-hour"), Playback.upNext.map { it.id })
        assertTrue(Playback.queuePending)
        hearSession(old.put("seq", 9).put("device", desk().put("run", "copy")))
        assertFalse(Playback.queuePending)
        assertEquals(listOf("satellites", "paper-moons"), Playback.upNext.map { it.id })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2600))
        assertNull(Toasts.shown)
    }

    @Test fun aDragStartedBeforeTransferCannotChangeTheNewOwnersQueue() {
        devices(desk())
        val original = session(true, "night-drive", 0).put("entryIds", JSONArray(listOf("play", "sat1", "moon")))
        hearSession(original.put("device", desk().put("run", "main")))
        val held = Playback.upNext.last()
        hearSession(JSONObject(original.toString()).put("seq", 8).put("device", desk().put("run", "copy")))
        Playback.moveAfter(held, null, -1)
        settle()
        assertTrue(sent.none { it.first == "POST" })
        assertFalse(Playback.queuePending)
        assertEquals("satellites", Playback.upNext.first().id)
    }

    @Test fun aDropAfterTheSongThatJustStartedStillMeansNext() {
        devices(desk())
        val old = session(true, "night-drive", 0).put("repeat", false)
            .put("queue", JSONArray(listOf("night-drive", "satellites", "blue-hour", "paper-moons")))
            .put("entryIds", JSONArray(listOf("play", "sat1", "blue", "moon")))
        hearSession(old)
        val held = Playback.upNext.last()
        val neighbour = Playback.upNext.first()
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("device", desk()).put("seq", 8)
            .put("track", "satellites").put("qi", 1)))
        Playback.moveAfter(held, neighbour, -1)
        settle()
        assertTrue(Playback.queuePending)
        assertEquals("paper-moons", Playback.upNext.first().id)
        assertEquals("sat1", last("/api/command").getString("after"))
    }

    @Test fun explicitEditRejectionImmediatelyRestoresTheLastReport() {
        devices(desk())
        hearSession(session(true, "night-drive", 0).put("entryIds", JSONArray(listOf("play", "sat1", "moon"))))
        Toasts.dismiss()
        Playback.move(Playback.upNext.last(), -1)
        settle()
        val edit = last("/api/command").getString("editId")
        assertEquals("paper-moons", Playback.upNext.first().id)
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("device", desk()).put("seq", 8)
            .put("editId", edit).put("queueOk", false)))
        assertFalse(Playback.queuePending)
        assertEquals("satellites", Playback.upNext.first().id)
        shadowOf(Looper.getMainLooper()).idle() // Toasts posts its note to the main thread.
        assertEquals(StillMusicApp.text(R.string.queue_failed), Toasts.shown?.text)
    }

    @Test fun aStalePlayCallbackCannotClaimTheSession() {
        devices(desk())
        hearSession(session(playing = false))
        here.play()
        settle()
        assertFalse(here.playing)
        assertTrue(sent.none { it.first == "PUT" })
        assertEquals("Studio", Connect.remote?.name)
    }

    @Test fun explicitlyPlayingHereClaimsTheSession() {
        devices(desk())
        hearSession(session(playing = false))
        here.calls.clear()
        Connect.startingHere()
        here.queue = listOf("glass-garden", "blue-hour"); here.qi = 0; here.pos = 3.0
        here.play()
        settle()
        val b = last("/api/session")
        assertEquals(true, b.optBoolean("claim"))
        assertEquals("glass-garden", b.optString("track"))
        assertEquals(true, b.optBoolean("playing"))
        assertEquals("phone", b.optString("kind"))
        assertEquals(2, b.optJSONArray("queue")!!.length())
        // Now the session is this phone's: no remote, and later reports go without a claim.
        assertTrue(Connect.mine())
        assertNull(Connect.remote)
        here.seek(40.0)
        settle()
        assertFalse(last("/api/session").has("claim"))
        assertEquals(40.0, last("/api/session").optDouble("pos"), 0.01)
    }

    @Test fun anotherDeviceClaimingQuietsThePhoneAndItFollows() {
        devices(desk())
        here.queue = listOf("glass-garden"); here.playing = true
        hearSession(JSONObject().put("track", "glass-garden").put("qi", 0).put("queue", JSONArray(listOf("glass-garden"))).put("playing", true).put("at", now).put("pos", 0).put("device", JSONObject().put("id", Connect.id).put("name", "Pixel").put("kind", "phone")))
        here.calls.clear()
        hearSession(session(playing = true))
        assertEquals(listOf("pause", "follow:satellites:false"), here.calls)
        assertFalse(here.playing)
        assertEquals(listOf("night-drive", "satellites", "paper-moons"), here.queue)
        assertTrue(here.repeat)
        assertEquals("Studio", Connect.remote?.name)
        assertEquals("Studio", Playback.playingOn?.name)
        assertEquals("Road trip", Playback.from)
        // The phone said nothing while going quiet.
        settle()
        assertTrue(sent.none { it.second == "/api/session" })
    }

    @Test fun thePlaceFollowsTheOtherDevicesClock() {
        devices(desk())
        hearSession(session(playing = true, pos = 30.0, at = now))
        now += 12_500
        assertEquals(42.5, Connect.remotePos(), 0.001)
        assertEquals(42_500L, Playback.positionMs())
        assertTrue(Playback.playing)
        assertEquals(228_000L, Playback.durationMs)
        // A pause reported there stops the clock.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("playing", false).put("pos", 43.0).put("at", now).put("device", desk())).put("now", now))
        now += 60_000
        assertEquals(43.0, Connect.remotePos(), 0.001)
        assertFalse(Playback.playing)
        // The home's clock runs ahead of this phone's: positions still come out right.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("playing", true).put("pos", 10.0).put("at", now + 5000).put("device", desk())).put("now", now + 5000))
        now += 1000
        assertEquals(11.0, Connect.remotePos(), 0.001)
    }

    @Test fun thePhonesControlsBecomeARemote() {
        devices(desk())
        hearSession(session(playing = true))
        here.calls.clear()
        Playback.toggle()
        settle()
        assertEquals("pause", last("/api/command").optString("action"))
        assertEquals("desk-1234", last("/api/command").optString("to"))
        assertEquals(Connect.id, last("/api/command").optString("from"))
        assertFalse(Playback.playing) // shown at once
        Playback.next(); settle()
        assertEquals("next", last("/api/command").optString("action"))
        Playback.previous(); settle()
        assertEquals("prev", last("/api/command").optString("action"))
        Playback.seek(95_000); settle()
        assertEquals("seek", last("/api/command").optString("action"))
        assertEquals(95.0, last("/api/command").optDouble("value"), 0.001)
        assertEquals(95.0, Connect.remotePos(), 0.001)
        assertTrue(here.calls.isEmpty())
    }

    @Test fun commandsForThisPhoneAreObeyed() {
        devices(desk())
        here.queue = listOf("glass-garden", "blue-hour"); here.qi = 0
        here.play(); settle()
        here.calls.clear()
        Connect.hear("command", JSONObject().put("action", "pause").put("from", "desk-1234"))
        Connect.hear("command", JSONObject().put("action", "seek").put("value", 61.5))
        Connect.hear("command", JSONObject().put("action", "next"))
        Connect.hear("command", JSONObject().put("action", "toggle"))
        assertEquals(listOf("pause", "seek:61.5", "next", "play"), here.calls)
    }

    private val audio get() = StillMusicApp.instance.getSystemService(AudioManager::class.java)
    private fun volume(key: String, n: Any) = Connect.hear("command", JSONObject().put("action", "volume").put(key, n))
    private fun waitForVolume() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        settle()
    }

    @Test fun phoneReportsMediaVolumeAndAnswersTheWatchWhilePaused() {
        shadowOf(audio).setStreamMaxVolume(7)
        audio.setStreamVolume(STREAM_MUSIC, 1, 0)
        here.queue = listOf("glass-garden")
        here.pos = 11.0
        Connect.report()
        settle()
        assertEquals(1.0 / 7, last("/api/session").getDouble("volume"), 0.0001)
        sent.clear()

        volume("value", 0.5)
        waitForVolume()
        assertEquals(4, audio.getStreamVolume(STREAM_MUSIC))
        val half = sent.single().third
        assertEquals(4.0 / 7, half.getDouble("volume"), 0.0001)
        assertFalse(half.has("queue"))
        assertFalse(half.has("claim"))
        assertFalse(half.getBoolean("playing"))
        assertEquals(11.0, half.getDouble("pos"), 0.0)

        volume("step", 1.0 / 16)
        waitForVolume()
        assertEquals(5, audio.getStreamVolume(STREAM_MUSIC))
        assertEquals(5.0 / 7, last("/api/session").getDouble("volume"), 0.0001)
        volume("step", -1.0 / 16)
        waitForVolume()
        assertEquals(4, audio.getStreamVolume(STREAM_MUSIC))
        volume("value", 0)
        waitForVolume()
        assertEquals(0.0, last("/api/session").getDouble("volume"), 0.0)
        sent.clear()
        volume("step", -0.5)
        waitForVolume()
        assertEquals(0.0, sent.single().third.getDouble("volume"), 0.0)
        assertTrue(here.calls.isEmpty())
    }

    @Test fun volumeNeedsAnOwnerAndNeverFollowsATransfer() {
        audio.setStreamVolume(STREAM_MUSIC, 2, 0)
        here.queue = listOf("glass-garden")
        volume("value", 0)
        waitForVolume()
        assertEquals(2, audio.getStreamVolume(STREAM_MUSIC))
        assertTrue(sent.isEmpty())
        Connect.report()
        settle()
        sent.clear()
        volume("value", "0")
        waitForVolume()
        assertEquals(2, audio.getStreamVolume(STREAM_MUSIC))
        assertTrue(sent.isEmpty())
        volume("step", 0.01)
        assertEquals(3, audio.getStreamVolume(STREAM_MUSIC))
        hearSession(session(playing = false))
        volume("value", 0)
        waitForVolume()
        assertEquals(3, audio.getStreamVolume(STREAM_MUSIC))
        assertTrue(sent.isEmpty())
    }

    @Test fun hardwareChangesSendOneSettledMediaLevel() {
        shadowOf(audio).setStreamMaxVolume(10)
        audio.setStreamVolume(STREAM_MUSIC, 2, 0)
        here.queue = listOf("glass-garden")
        here.play()
        settle()
        sent.clear()
        for (index in 3..5) {
            audio.setStreamVolume(STREAM_MUSIC, index, 0)
            StillMusicApp.instance.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION"))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
        }
        waitForVolume()
        assertEquals(0.5, sent.single().third.getDouble("volume"), 0.0)
        shadowOf(audio).setIsStreamMute(STREAM_MUSIC, true)
        StillMusicApp.instance.sendBroadcast(Intent("android.media.STREAM_MUTE_CHANGED_ACTION"))
        waitForVolume()
        assertEquals(0.0, last("/api/session").getDouble("volume"), 0.0)
    }

    @Test fun playOnAnotherDeviceSendsThePlaceFirst() {
        devices(desk())
        here.queue = listOf("glass-garden", "blue-hour"); here.qi = 1; here.pos = 77.0
        here.play(); settle()
        sent.clear()
        here.pos = 80.0
        Playback.playOn(Device("desk-1234", "Studio", "computer"))
        settle()
        assertEquals(listOf("/api/session", "/api/command"), sent.map { it.second })
        assertEquals(80.0, sent[0].third.optDouble("pos"), 0.01)
        assertEquals("transfer", sent[1].third.optString("action"))
        assertEquals("desk-1234", sent[1].third.optString("to"))
    }

    @Test fun playOnThisPhoneTakesOverFromTheRemotesPlace() {
        devices(desk())
        hearSession(session(playing = true, pos = 30.0))
        now += 4000
        here.calls.clear()
        Playback.playOn(null)
        hearSession(session(playing = true, pos = 34.0)) // queued just before the home processes the claim
        assertTrue(here.playing)
        assertNull(Connect.remote)
        settle()
        // Readied a little ahead (the time readying takes), then started where the other device's sound is by the
        // time this phone's comes out; it claims once heard (a player that is ready at once is heard at once).
        assertEquals("follow:satellites:true", here.calls.first())
        assertEquals("play", here.calls.last())
        assertEquals(34.0 + Connect.START_LATENCY_S, here.pos, 0.001)
        val b = last("/api/session")
        assertTrue(b.optBoolean("claim"))
        assertEquals("satellites", b.optString("track"))
        // Its own claim came back over the line: no remote any more.
        hearSession(JSONObject(b.toString()).put("device", JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone")).put("at", now))
        assertNull(Connect.remote)
        assertNull(Playback.playingOn)
    }

    /** Seconds pass for the home's clock and the phone's timers together. */
    private fun pass(ms: Long) { var left = ms; while (left > 0) { val step = minOf(1000L, left); now += step; after(step); left -= step } }
    private fun puts() = synchronized(sent) { sent.count { it.second == "/api/session" } }
    /** These tests let minutes pass: what earlier test classes left on the main looper runs out first, then a fresh start. */
    private fun fresh() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(15))
        Connect.reset()
        Connect.clock = { now }
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            if (route == "/api/session") JSONObject().put("seq", ++seq).put("at", now).put("now", now) else JSONObject().put("ok", true)
        }
        Connect.attach(here)
        Connect.markReady()
    }
    private fun probes() = synchronized(sent) { sent.count { it.second == "/api/clock" } }

    @Test fun aloneThePhoneSendsNoTicksAndCatchesUpTheMomentADeviceOpens() {
        fresh()
        here.queue = listOf("night-drive", "satellites"); here.qi = 1; here.pos = 12.0; here.playing = true
        devices()
        Connect.playing(true)
        Connect.changed(force = true)
        settle()
        synchronized(sent) { sent.clear() }
        // A minute of music with nobody else open: not one report, not one clock probe.
        pass(60_000)
        assertEquals(0, puts())
        assertEquals(0, probes())
        // A song change still reaches the home at once.
        here.qi = 0; Connect.changed(force = true); settle()
        assertEquals(1, puts())
        // The computer opens: the place goes at once, then every 10 s as before.
        pass(2_000)
        devices(desk())
        settle()
        assertEquals(2, puts())
        assertTrue(last("/api/session").optBoolean("playing"))
        // (The tick 8 s after that report has nothing new to say: the usual 9 s rule.)
        pass(30_500)
        assertEquals(4, puts())
        // It closes again: quiet.
        devices()
        pass(40_000)
        assertEquals(4, puts())
    }

    @Test fun aReportTheHomeNeverHeardGoesAgainLessOftenWhileAlone() {
        fresh()
        here.queue = listOf("night-drive", "satellites"); here.qi = 1; here.playing = true
        devices()
        Connect.playing(true)
        settle()
        var down = true
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            if (down) throw java.io.IOException("home unreachable")
            JSONObject().put("seq", ++seq).put("at", now).put("now", now)
        }
        synchronized(sent) { sent.clear() }
        Connect.changed(force = true); settle()
        assertEquals(1, puts())
        // Tries again after 10 s, then 20 s, then 40 s ...
        pass(10_500); assertEquals(2, puts())
        pass(10_000); assertEquals(2, puts())
        pass(10_000); assertEquals(3, puts())
        pass(39_000); assertEquals(3, puts())
        // The home is back: the next try lands, and then the phone is quiet again.
        down = false
        pass(2_000); assertEquals(4, puts())
        pass(120_000); assertEquals(4, puts())
    }

    @Test fun whenThePlayingDeviceClosesThePhoneStandsReadyAtItsPlace() {
        devices(desk())
        hearSession(session(playing = true, pos = 30.0))
        assertEquals(false, here.followed?.second)
        now += 10_000
        // The home pauses the session where it got to and says who is left.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("pos", 40.0).put("at", now).put("playing", false).put("seq", 9).put("device", desk())).put("now", now))
        devices()
        assertEquals("Studio", Connect.remote?.name)
        after(Connect.ABSENT_MS)
        assertNull(Connect.remote)
        assertEquals(true, here.followed?.second)
        assertEquals(40.0, here.pos, 0.001)
        assertEquals("satellites", here.queue[here.qi])
        assertFalse(Playback.playing)
        // Play here goes on from there, and claims the session.
        here.calls.clear()
        Connect.hear("command", JSONObject().put("action", "play"))
        settle()
        assertTrue(last("/api/session").optBoolean("claim"))
    }

    @Test fun aNewerSavedQueueCannotTakeAPausedSessionAtStartup() {
        Connect.reset(); Connect.attach(here)
        here.queue = listOf("glass-garden"); here.pos = 12.0
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().putString("queue", JSONObject().put("at", now).toString()).commit()
        hearSession(session(playing = false, at = now - 60_000))
        settle()
        assertTrue(sent.isEmpty())
        assertEquals("Studio", Connect.remote?.name)
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().remove("queue").commit()
    }

    @Test fun anOlderPlaceRememberedHereFollowsTheHome() {
        Connect.reset(); Connect.attach(here)
        here.queue = listOf("glass-garden"); here.pos = 12.0
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().putString("queue", JSONObject().put("at", now - 60_000).toString()).commit()
        hearSession(session(playing = false, at = now))
        settle()
        assertTrue(sent.isEmpty())
        assertEquals("satellites", here.queue[here.qi])
        assertEquals(false, here.followed?.second)
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().remove("queue").commit()
    }

    @Test fun previewsInTheQueueTravelAlong() {
        devices(desk())
        val s = session(playing = true).put("queue", JSONArray(listOf("yt:Zz1", "satellites"))).put("track", "yt:Zz1").put("qi", 0)
            .put("web", JSONObject().put("yt:Zz1", JSONObject().put("yt", "Zz1").put("title", "Far Song").put("artist", "Someone").put("album", "Far").put("duration", 181).put("art", "https://x/a=w544-h544")))
        hearSession(s)
        val t = Previews.track("yt:Zz1")
        assertNotNull(t)
        assertEquals("Far Song", t!!.title)
        assertEquals(181.0, t.duration, 0.01)
        // And back: a report from here describes them too.
        Playback.playOn(null); settle()
        val web = last("/api/session").optJSONObject("web")!!
        assertEquals("Far Song", web.optJSONObject("yt:Zz1")?.optString("title"))
    }

    @Test fun reportsWhileAnotherDeviceHoldsTheSessionAreKeptBack() {
        devices(desk())
        hearSession(session(playing = false))
        here.queue = listOf("satellites"); here.pos = 5.0
        Connect.changed(force = true)
        settle()
        assertTrue(sent.isEmpty())
    }

    /* Play and pause always do what you press (app.js toggle, tell, takeHere, openLive's fresh; eb0cf22). */

    private fun after(ms: Long) { Connect.drain(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)) }
    private fun commands() = synchronized(sent) { sent.filter { it.second == "/api/command" } }

    @Test fun pauseThenPlayStaysOnTheComputerEvenWithoutAService() {
        devices(desk())
        hearSession(session(playing = true))
        Playback.toggle()
        hearSession(session(playing = false))
        here.calls.clear()
        Connect.detach(here)
        Playback.toggle()
        settle()
        assertEquals(listOf("pause", "play"), commands().map { it.third.getString("action") })
        assertTrue(commands().all { it.third.getString("to") == "desk-1234" })
        assertTrue(here.calls.isEmpty())
        assertFalse(here.playing)
        assertTrue(sent.none { it.first == "PUT" })
    }

    @Test fun aBreakInTheLineAndTheFirstSessionBeforeDevicesKeepTheOwner() {
        devices(desk())
        hearSession(session(playing = false))
        Connect.lineLost()
        after(3500)
        Playback.toggle()
        Connect.hear("hello", JSONObject())
        hearSession(session(playing = false))
        Playback.toggle()
        devices(desk())
        settle()
        assertEquals(listOf("play", "play"), commands().map { it.third.getString("action") })
        assertFalse(here.playing)
        assertTrue(sent.none { it.first == "PUT" })
        devices()
        after(1000)
        devices(desk())
        after(Connect.ABSENT_MS)
        assertEquals("Studio", Connect.remote?.name)
    }

    @Test fun aNewListStartingWithTheSameSongStillReplacesTheQueue() {
        val owner = desk().put("run", "desk-run")
        devices(owner)
        hearSession(session(true).put("device", owner).put("shuffle", true))
        Playback.playAll(listOf("satellites", "night-drive"), 0, "Radio")
        settle()
        val cmd = last("/api/command")
        assertEquals("load", cmd.getString("action"))
        assertEquals("desk-run", cmd.getString("run"))
        assertTrue(cmd.getBoolean("shuffle"))
        assertTrue(cmd.getBoolean("play"))
        assertEquals("Radio", cmd.getJSONObject("ctx").getString("name"))
        assertEquals(2, cmd.getJSONArray("queue").length())
        assertFalse(here.playing)
        Connect.hear("patch", JSONObject().put("patch", JSONObject(cmd.toString()).put("seq", 8)
            .put("track", "satellites").put("playing", true).put("device", owner)))
        after(3000)
        assertEquals("Radio", Playback.from)
        assertEquals("Studio", Playback.playingOn?.name)
        assertFalse(here.playing)
        assertFalse(sent.any { it.first == "PUT" })
    }

    @Test fun onlyTheLatestSelectionCanFallBack() {
        devices(desk())
        hearSession(session(false))
        var local = ""
        Connect.select(listOf("night-drive"), 0, "First", false) { local = "first" }
        after(1000)
        val old = last("/api/command").getString("loadId")
        Connect.select(listOf("paper-moons"), 0, "Second", false) { local = "second" }
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", 8).put("device", desk())
            .put("loadId", old).put("playing", false)))
        after(1600)
        assertEquals("", local)
        after(900)
        assertEquals("second", local)
        Toasts.dismiss()
    }

    @Test fun modesAreOptimisticAndUseTheOwnersRun() {
        devices(desk())
        hearSession(session(false).put("device", desk().put("run", "desk-run")))
        Playback.shuffleTo(true)
        Playback.cycleRepeat()
        assertTrue(Playback.shuffle)
        assertFalse(Connect.remoteRepeat())
        settle()
        assertEquals(listOf("shuffle", "repeat"), commands().map { it.third.getString("action") })
        assertEquals(listOf(1, 0), commands().map { it.third.getInt("value") })
        assertTrue(commands().all { it.third.getString("run") == "desk-run" && it.third.getString("to") == "desk-1234" })
        hearSession(session(false))
        assertFalse(Playback.shuffle)
        assertTrue(Connect.remoteRepeat())
    }

    @Test fun anOlderHomeLeavesModesOnThisScreenWithoutAWarning() {
        devices(desk())
        hearSession(session(false))
        Toasts.dismiss()
        Connect.netHook = { _, _, _ -> throw HomeError(400, "Unknown command.") }
        Playback.shuffleTo(true)
        Playback.cycleRepeat()
        after(3500)
        assertNull(Toasts.shown)
        assertTrue(Playback.shuffle)
        assertFalse(Connect.remoteRepeat())
        assertNull(Connect.silent)
        assertEquals("Studio", Connect.remote?.name)
    }

    @Test fun incomingModesChangeTheLocalQueueAndAreReported() {
        here.queue = listOf("satellites", "night-drive")
        for (on in listOf(true, false)) {
            for (action in listOf("shuffle", "repeat")) {
                Connect.hear("command", JSONObject().put("action", action).put("value", if (on) 1 else 0))
            }
            settle()
            assertEquals(on, here.shuffle)
            assertEquals(on, here.repeat)
            assertEquals(on, last("/api/session").getBoolean("shuffle"))
            assertEquals(on, last("/api/session").getBoolean("repeat"))
        }
    }

    @Test fun onlyANewerLibraryRevisionTriggersSync() {
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().putLong("home-rev", 18).apply()
        var count = 0
        for (rev in listOf(17L, 18L, 19L)) Sync.checkRevision(rev) { count++ }
        assertEquals(1, count)
    }

    @Test fun pauseWhileTheOtherDevicePlaysPausesItThere() {
        devices(desk())
        hearSession(session(playing = true))
        here.calls.clear()
        Playback.toggle(); settle()
        assertEquals("pause", last("/api/command").optString("action"))
        assertTrue(here.calls.isEmpty())
        assertEquals("Studio", Connect.remote?.name)
    }

    @Test fun aSlowAnswerDoesNotChangeSpeakers() {
        devices(desk())
        hearSession(session(playing = true))
        Playback.toggle()
        after(3100)
        assertEquals("Studio", Connect.remote?.name)
        assertEquals("desk-1234", Connect.silent)
        assertEquals("Studio did not answer", Toasts.shown?.text)
        Playback.toggle(); settle()
        assertEquals("play", last("/api/command").getString("action"))
        assertFalse(here.playing)
    }

    @Test fun anAnswerInTimeKeepsTheRemote() {
        devices(desk())
        hearSession(session(playing = true))
        Playback.next()
        after(1000)
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("track", "paper-moons").put("qi", 2).put("pos", 0.0).put("at", now).put("device", desk())).put("now", now))
        after(5000)
        assertEquals("Studio", Connect.remote?.name)
        assertNull(Connect.silent)
    }

    @Test fun aSilentDeviceThatReportsAgainIsTheRemoteAgain() {
        devices(desk())
        hearSession(session(playing = false))
        Playback.seek(10_000)
        after(3100)
        assertEquals("Studio", Connect.remote?.name)
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("pos", 12.0).put("at", now).put("playing", true).put("device", desk())).put("now", now))
        assertEquals("Studio", Connect.remote?.name)
        assertNull(Connect.silent)
    }

    @Test fun commandsMoreThanFourSecondsLateAreDropped() {
        devices(desk())
        here.queue = listOf("glass-garden", "blue-hour"); here.qi = 0
        // The home's clock is 2 s ahead of this phone's.
        hearSession(JSONObject().put("track", "glass-garden").put("qi", 0).put("queue", JSONArray(listOf("glass-garden", "blue-hour"))).put("playing", false).put("at", now).put("pos", 0)
            .put("device", JSONObject().put("id", Connect.id).put("name", "Pixel").put("kind", "phone")))
        Connect.hear("hello", JSONObject().put("now", now + 2000))
        assertEquals(2000L, Connect.skew)
        here.calls.clear()
        // Sent 5 s ago on the home's clock (the phone slept in Doze): old news.
        Connect.hear("command", JSONObject().put("action", "play").put("from", "desk-1234").put("now", now + 2000 - 5000))
        assertTrue(here.calls.isEmpty())
        assertFalse(here.playing)
        // Exactly 4 s: still too late.
        Connect.hear("command", JSONObject().put("action", "play").put("now", now + 2000 - 4000))
        assertTrue(here.calls.isEmpty())
        // 3 s on the way: done; and a command never moves the clock.
        Connect.hear("command", JSONObject().put("action", "play").put("now", now + 2000 - 3000))
        assertEquals(listOf("play"), here.calls)
        assertEquals(2000L, Connect.skew)
        Connect.hear("command", JSONObject().put("action", "pause").put("now", now + 60_000))
        assertEquals(listOf("play", "pause"), here.calls)
        assertEquals(2000L, Connect.skew)
    }

    @Test fun aTapThatWaitedForABusyScreenDoesNotUndoTheOneBefore() {
        here.queue = listOf("glass-garden"); here.qi = 0
        // Taps carry when they were made; the first is handled late (the main thread was busy for 2 s).
        Playback.toggle() // Establish the guard on this test’s uptime clock.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) // Clear the last press’s 50 ms guard.
        val t0 = android.os.SystemClock.uptimeMillis()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000))
        val n = Playback.toggles
        Playback.toggle(t0)
        Playback.toggle(t0 + 300) // made during the same stall
        assertEquals(n + 1, Playback.toggles)
        // A tap made after the first was handled counts.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        Playback.toggle(android.os.SystemClock.uptimeMillis())
        assertEquals(n + 2, Playback.toggles)
    }

    @Test fun aRemotesSoundIsSentToThePlayingDeviceLatestOnly() {
        devices(desk())
        hearSession(session(playing = true))
        Connect.shareSound("satellites", Adjust(pan = -0.5f), live = true)
        Connect.shareSound("satellites", Adjust(pan = -1f), live = true)
        Connect.shareSound("satellites", Adjust(pan = -1f, eq = listOf(0f, 0f, 0f, 3f, 0f, 0f), at = 77L), live = false)
        settle(); settle() // The first reply schedules the final value on the network executor.
        val b = last("/api/command")
        assertEquals("sound", b.optString("action"))
        assertEquals("desk-1234", b.optString("to"))
        assertEquals("satellites", b.optString("song"))
        assertFalse(b.optBoolean("live"))
        assertEquals(-1.0, b.getJSONObject("adjust").optDouble("pan"), 1e-6)
        assertEquals(3.0, b.getJSONObject("adjust").getJSONArray("eq").getDouble(3), 1e-6)
        // The middle move was overtaken while the first was on its way.
        val sounds = synchronized(sent) { sent.filter { it.second == "/api/command" && it.third.optString("action") == "sound" } }
        assertTrue(sounds.size <= 2)
    }

    @Test fun aSoundForThisPhoneIsHeardAtOnce() {
        devices(desk())
        val a = Adjust(pan = 1f, eq = listOf(6f, 0f, 0f, 0f, 0f, 0f), at = 5L)
        Connect.hear("command", JSONObject().put("action", "sound").put("song", "blue-hour").put("adjust", a.toJson()).put("live", true).put("from", "desk-1234"))
        assertEquals(1f, SongSound.of("blue-hour")!!.pan, 0f)
        assertEquals(6f, SongSound.of("blue-hour")!!.eq[0], 0f)
        // The live remote EQ reserves 40% of its boost against this song's 1.5 dB of room.
        val level = SongLevel(Leveling.gain(-26.0), -2.0)
        assertEquals(-.9, Leveling.songGain(level, SongSound.of("blue-hour")!!), 1e-6)
        Connect.hear("command", JSONObject().put("action", "sound").put("song", "blue-hour").put("adjust", a.toJson()).put("live", false).put("from", "desk-1234"))
        SongSound.settle()
    }

    @Test fun aRemoteWithNothingPlayingElsewhereSendsNoSound() {
        devices(desk())
        Connect.shareSound("satellites", Adjust(pan = -1f), live = true)
        settle()
        assertTrue(synchronized(sent) { sent.none { it.third.optString("action") == "sound" } })
    }
}
