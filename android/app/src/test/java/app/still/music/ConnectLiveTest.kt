package app.still.music

import app.still.kit.*
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Still Connect end to end, without a phone: the phone's real Connect code
 * (live line, reports, commands, following) against a real home on this
 * computer, with a scripted desktop (tools/connect-desktop.mjs) on the other
 * side. Run by tools/connect-check.sh, which starts a throwaway home; skipped
 * without one (STILL_CONNECT_HOME, STILL_CONNECT_TOKEN).
 */
@RunWith(AndroidJUnit4::class)
@LooperMode(LooperMode.Mode.PAUSED)
class ConnectLiveTest {
    private val base = System.getenv("STILL_CONNECT_HOME")
    private val token = System.getenv("STILL_CONNECT_TOKEN")
    private val here = FakeHere()
    private var desk: Process? = null
    private val heard = LinkedBlockingQueue<JSONObject>()
    private val seen = mutableListOf<JSONObject>()

    @Before fun setUp() {
        assumeTrue("needs a test home (tools/connect-check.sh)", base != null && token != null)
        Fixtures.load()
        Sync.pretend("Test", 0, base!!, token!!)
        Connect.reset()
        Connect.attach(here)
        val script = listOf(File("../tools/connect-desktop.mjs"), File("tools/connect-desktop.mjs")).first { it.exists() }
        desk = ProcessBuilder("node", script.path, base, token, "desk-test-0001", "Test Desktop").redirectErrorStream(true).start().also { p ->
            Thread {
                p.inputStream.bufferedReader().forEachLine { l -> runCatching { heard.put(JSONObject(l)) } }
            }.apply { isDaemon = true }.start()
        }
    }

    @After fun tearDown() {
        desk?.destroy()
        Connect.reset()
        Connect.clock = System::currentTimeMillis
        Toasts.dismiss()
    }

    /** Runs the phone's main thread until `ok`, for at most `ms`. */
    private fun until(what: String, ms: Long = 8000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ok()) return
            Thread.sleep(30)
        }
        throw AssertionError("timed out waiting for: $what")
    }

    /** Waits for the desktop to hear something that matches. */
    private fun deskHears(what: String, ms: Long = 8000, ok: (JSONObject) -> Boolean): JSONObject {
        val end = System.currentTimeMillis() + ms
        seen.firstOrNull(ok)?.let { seen.remove(it); return it }
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            val m = heard.poll(30, TimeUnit.MILLISECONDS) ?: continue
            if (ok(m)) return m
            seen += m
        }
        throw AssertionError("the desktop never heard: $what (heard ${seen.takeLast(6)})")
    }
    private fun deskDoes(m: JSONObject) { desk!!.outputStream.apply { write((m.toString() + "\n").toByteArray()); flush() } }
    private fun JSONObject.event() = optString("event")
    private fun JSONObject.data() = optJSONObject("data") ?: JSONObject()

    @Test fun phoneAndDesktopShareOneSession() {
        // Both lines open: each sees the other.
        deskHears("its line open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("the phone sees the desktop") { Connect.devices.any { it.name == "Test Desktop" } && Connect.devices.any { it.id == Connect.id } }
        deskHears("the phone in its devices") { it.event() == "devices" && it.data().optJSONArray("devices").toString().contains(Connect.id) }

        // 1. Playing on the phone takes the session (nobody had it, so no claim is needed); the desktop hears all of it.
        val audio = StillMusicApp.instance.getSystemService(AudioManager::class.java)
        shadowOf(audio).setStreamMaxVolume(10)
        audio.setStreamVolume(STREAM_MUSIC, 2, 0)
        Connect.startingHere()
        here.queue = listOf("night-drive", "satellites", "paper-moons"); here.qi = 0; here.pos = 10.0
        here.play()
        // A patch, or a whole session when a device from an earlier test still held it (the phone claims then).
        val claimed = deskHears("the phone's report") { it.event() in setOf("session", "patch") && it.holder() == Connect.id }
            .data().let { it.optJSONObject("session") ?: it.getJSONObject("patch") }
        assertEquals("night-drive", claimed.optString("track"))
        assertTrue(claimed.optBoolean("playing"))
        assertEquals("phone", claimed.getJSONObject("device").optString("kind"))
        assertEquals(Connect.name, claimed.getJSONObject("device").optString("name"))
        assertEquals(3, claimed.getJSONArray("queue").length())
        assertEquals(0.2, claimed.getDouble("volume"), 0.001)

        // The desktop adjusts the phone through the same command a watch sends.
        // The first clock probe can already have corrected the opening
        // report. A later receipt from the same run confirms ownership too.
        until("the phone knows it owns the session") {
            val current = session()
            current != null && current.getLong("seq") >= claimed.getLong("seq") &&
                current.getJSONObject("device").getString("run") == Connect.run && Connect.mine()
        }
        deskDoes(JSONObject().put("do", "command").put("body", JSONObject().put("to", Connect.id)
            .put("run", Connect.run).put("action", "volume").put("value", 0.5)))
        until("phone media volume at half") { audio.getStreamVolume(STREAM_MUSIC) == 5 }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
        val adjusted = deskHears("phone reports half volume") {
            it.event() == "patch" && it.holder() == Connect.id && it.data().getJSONObject("patch").optDouble("volume") == 0.5
        }.data().getJSONObject("patch")
        assertTrue(adjusted.getBoolean("playing"))
        assertEquals("night-drive", adjusted.getString("track"))

        // 2. The desktop starts playing (claims): the phone goes quiet and follows it.
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("claim", true).put("track", "satellites").put("qi", 1)
            .put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons"))).put("pos", 5.0).put("dur", 228).put("playing", true)
            .put("shuffle", false).put("repeat", false).put("ctx", JSONObject().put("name", "Road trip"))))
        until("the phone goes quiet") { !here.playing && Connect.remote?.name == "Test Desktop" }
        assertEquals("satellites", here.queue[here.qi])
        assertEquals(false, here.followed?.second)
        assertEquals("Test Desktop", Playback.playingOn?.name)
        assertTrue(Playback.playing)
        assertTrue("place follows the desktop's clock", Connect.remotePos() in 5.0..12.0)

        // 3. The phone is a remote: pause, next and seek reach the desktop.
        Playback.toggle()
        assertEquals("pause", deskHears("pause") { it.event() == "command" }.data().optString("action"))
        Playback.next()
        assertEquals("next", deskHears("next") { it.event() == "command" }.data().optString("action"))
        Playback.seek(42_000)
        val seek = deskHears("seek") { it.event() == "command" }.data()
        assertEquals("seek", seek.optString("action"))
        assertEquals(42.0, seek.optDouble("value"), 0.001)

        // 4. Play on this phone: the phone takes over from the desktop's place and claims.
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("track", "satellites").put("qi", 1).put("pos", 50.0).put("dur", 228).put("playing", true)))
        until("the desktop's place reaches the phone") { Connect.remotePos() >= 50.0 }
        Playback.playOn(null)
        until("the phone plays") { here.playing }
        assertTrue("took over at the desktop's place", here.pos in 50.0..53.0)
        deskHears("the phone's second claim") { it.event() == "session" && it.data().optJSONObject("session")?.optJSONObject("device")?.optString("id") == Connect.id }
        until("no remote") { Connect.remote == null }

        // 5. Play on the desktop: the place goes first, then the transfer.
        here.pos = 61.0
        Playback.playOn(Device("desk-test-0001", "Test Desktop", "computer"))
        deskHears("the place") { it.event() == "patch" && it.data().optJSONObject("patch")?.optDouble("pos") == 61.0 }
        val transfer = deskHears("transfer") { it.event() == "command" }.data()
        assertEquals("transfer", transfer.getString("action"))
        val plan = FadePlan.read(transfer)!!
        assertEquals(Connect.id, plan.from)
        assertEquals(Connect.run, plan.run)
        assertTrue(here.playing)

        // 6. A timed desktop claim on the real live line, then a close.
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("claim", true).put("track", "satellites").put("qi", 1)
            .put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons"))).put("pos", plan.pos - .6).put("posAt", plan.at - 600)
            .put("dur", 228).put("playing", true).put("rate", 1).put("handoffV", 1).put("handoff", plan.json())))
        val claimedThere = deskHears("the timed claim") { it.event() == "session" && it.data().has("handoff") }.data()
        assertEquals(plan, FadePlan.read(claimedThere))
        assertFalse(claimedThere.getJSONObject("session").has("handoff"))
        until("the phone follows again") { !here.playing && Connect.remote != null }
        deskDoes(JSONObject().put("do", "close"))
        until("home confirms the desktop closed") { Connect.others.isEmpty() }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(Connect.ABSENT_MS))
        until("the phone stands ready") { Connect.remote == null && here.followed?.second == true && session()?.optBoolean("playing") == false }
        assertFalse(Playback.playing)
        assertEquals("satellites", here.queue[here.qi])
        assertTrue("ready at the desktop's place", here.pos in 61.0..64.0)
        assertNull(Playback.playingOn)
    }

    private fun session() = Connect.session

    /** Who holds the session, seen by the desktop: from a full session or a patch. */
    private fun JSONObject.holder() = (data().optJSONObject("session") ?: data().optJSONObject("patch"))?.optJSONObject("device")?.optString("id")

    private fun deskPlays(pos: Double, playing: Boolean = true, claim: Boolean = true) =
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("claim", claim).put("track", "satellites").put("qi", 1)
            .put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons"))).put("pos", pos).put("dur", 228).put("playing", playing)))

    @Test fun movingAndEditingSongsChangesTheDesktopsNextSong() {
        deskHears("its line open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("the phone sees the desktop") { Connect.others.any { it.name == "Test Desktop" } }
        val original = listOf("night-drive", "satellites", "paper-moons", "blue-hour", "low-tide")
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("claim", true)
            .put("track", original.first()).put("queue", JSONArray(original)).put("qi", 0).put("autoFrom", 4)
            .put("playing", true).put("pos", 22).put("repeat", false).put("shuffle", false)))
        until("original desktop queue") { Connect.remote != null && Connect.remoteQueue()?.ids == original }

        fun checkDesktop(op: String, vararg next: String) {
            val command = deskHears(op) { it.event() == "command" && it.data().optString("op") == op }.data()
            val state = deskHears("the desktop applied $op") { it.optString("applied") == command.getString("editId") }
            val queue = listOf(original.first()) + next
            assertEquals(JSONArray(queue).toString(), state.getJSONArray("queue").toString())
            assertEquals(next.first(), state.getString("next"))
            until("the desktop confirmed $op") { Connect.remoteQueue()?.ids == queue }
            assertEquals(next.toList(), Playback.upNext.map { it.id })
            assertTrue(Connect.remotePlaying)
            assertFalse(here.playing)
        }

        Playback.move(Playback.upNext[2], -2)
        checkDesktop("move", "blue-hour", "satellites", "paper-moons", "low-tide")
        Playback.playNext("polaroid")
        checkDesktop("playNext", "polaroid", "blue-hour", "satellites", "paper-moons", "low-tide")
        Previews.remember("bc:123", "Preview", "Artist", null, duration = 180.0)
        Playback.addToQueue("bc:123")
        checkDesktop("add", "polaroid", "blue-hour", "satellites", "paper-moons", "bc:123", "low-tide")
        assertEquals("Preview", session()!!.getJSONObject("web").getJSONObject("bc:123").getString("title"))
        Playback.remove(Playback.upNext.first())
        checkDesktop("remove", "blue-hour", "satellites", "paper-moons", "bc:123", "low-tide")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2600))
        assertEquals("blue-hour", Playback.upNext.first().id)
        Playback.next()
        until("the computer actually advances to the moved song") { Playback.currentId == "blue-hour" }
        assertEquals("satellites", Playback.upNext.first().id)
        assertFalse(here.playing)
    }

    @Test fun homePickAfterTwoMinutesOfSilencePlaysOnTheComputer() {
        deskHears("desktop open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("computer online") { Connect.others.isNotEmpty() }
        val audio = StillMusicApp.instance.getSystemService(AudioManager::class.java)
        shadowOf(audio).setOutputDevices(listOf(org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder()
            .setType(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()))
        deskPlays(13.0)
        until("desktop playing") { Connect.remotePlaying && session()?.optDouble("pos") == 13.0 }
        deskPlays(15.0, playing = false, claim = false)
        until("desktop paused") { !Connect.remotePlaying && session()?.optDouble("pos") == 15.0 }
        val pausedAt = session()!!.getLong("pausedAt")
        // Exercise the real live line through six heartbeats on demand. Keep ordinary CI fast.
        if (System.getenv("STILL_CONNECT_REAL_PAUSE") == "1") Thread.sleep(120_000)
        else Connect.clock = { System.currentTimeMillis() + 120_000 }
        assertTrue(Connect.clock() + Connect.skew - pausedAt >= 119_900)
        Playback.play(listOf("night-drive", "paper-moons"), 1, "Home")
        val cmd = deskHears("Home pick") { it.event() == "command" && it.data().optString("action") == "load" }.data()
        assertEquals("paper-moons", cmd.getJSONArray("queue").getString(cmd.getInt("qi")))
        until("confirmed on desktop") { !Connect.hasSelection && Playback.currentId == "paper-moons" && Connect.remotePlaying }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000))
        assertEquals("Playing on Test Desktop", Toasts.shown?.text)
        assertFalse(here.playing)
        Toasts.act()
        until("Play here brings the same song") { here.playing && here.queue[here.qi] == "paper-moons" && Connect.mine() }
    }

    @Test fun aRefusalOrMissingHandlerFallsBackOnce() {
        deskHears("desktop open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("computer online") { Connect.others.isNotEmpty() }
        for (mode in listOf("ignore", "refuse")) {
            deskDoes(JSONObject().put("do", "loads").put("mode", mode))
            deskHears(mode) { it.optString("loads") == mode }
            deskPlays(33.0)
            until("desktop playing") { Connect.remotePlaying && session()?.optDouble("pos") == 33.0 }
            var starts = 0
            Connect.select(listOf("night-drive"), 0, "Home", false) { starts++ }
            deskHears("load") { it.event() == "command" && it.data().optString("action") == "load" }
            if (mode == "ignore") {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2499))
                assertEquals(0, starts)
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1))
            }
            until("phone fallback") { starts == 1 }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000))
            assertEquals(1, starts)
        }
    }

    @Test fun rockerAndNewQueuesReachThePausedDesktop() {
        deskHears("its line open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("the phone sees the desktop") { Connect.others.any { it.name == "Test Desktop" } }
        deskDoes(JSONObject().put("do", "report").put("body", JSONObject().put("claim", true)
            .put("track", "satellites").put("queue", JSONArray().put("satellites")).put("qi", 0)
            .put("playing", false).put("volume", 0.4).put("shuffle", false)))
        until("paused at forty percent") { Connect.remote != null && !Connect.remotePlaying && session()?.optDouble("volume") == 0.4 }
        val activity = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).get()
        repeat(2) {
            assertTrue(activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_UP)))
        }
        val volume = deskHears("rocker") { it.event() == "command" && it.data().optString("action") == "volume" }
        // Two presses are two of the panel's 16 steps: 40 % sits on step 6, so step 8 is 50 %.
        assertEquals(0.5, volume.data().getDouble("value"), 0.001)
        until("desktop reports 50 percent") { session()?.optDouble("volume") == 0.5 }
        assertFalse(Connect.remotePlaying)
        assertFalse(here.playing)

        Playback.play(listOf("paper-moons", "night-drive"), 1, "New arrivals")
        val cmd = deskHears("new queue") { it.event() == "command" && it.data().optString("action") == "load" }.data()
        assertEquals(1, cmd.getInt("qi"))
        until("desktop starts the new song") { Connect.remotePlaying && Playback.currentId == "night-drive" }
        assertEquals("New arrivals", Playback.from)
        assertFalse(here.playing)

        Previews.remember("bc:123", "Preview", "Artist", null, duration = 180.0)
        Playback.playAll(listOf("bc:123", "satellites"), 0, "Radio")
        until("desktop plays the preview") { Connect.remotePlaying && Playback.currentId == "bc:123" }
        assertEquals("Preview", session()!!.getJSONObject("web").getJSONObject("bc:123").getString("title"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3000))
        assertEquals("Test Desktop", Connect.remote?.name)
        assertEquals("Radio", Playback.from)
        assertEquals("satellites", Playback.upNext.first().id)
        assertFalse(here.playing)
    }

    @Test fun headphoneResumeClaimsThePausedQueueOnTheLiveLine() {
        deskHears("desktop open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("computer online") { Connect.others.any { it.name == "Test Desktop" } }
        deskPlays(22.375, playing = false)
        until("computer paused") { Connect.remote != null && !Connect.remotePlaying && session()?.optDouble("pos") == 22.375 }
        shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java)).addOutputDevice(headphones(), true)
        Playback.toggle()
        val claim = deskHears("phone takes the session") {
            it.event() == "command" || (it.holder() == Connect.id && it.data().optJSONObject("session")?.optBoolean("playing") == true)
        }
        assertEquals("session", claim.event())
        val s = claim.data().getJSONObject("session")
        assertEquals("satellites", s.getString("track"))
        assertEquals(22.375, s.getDouble("pos"), .05)
        assertEquals(3, s.getJSONArray("queue").length())
        assertTrue(here.playing)
        assertNull(Connect.remote)
    }

    /** Pausing, resuming and even a late answer leave the music on the desktop. */
    @Test fun thePlayButtonFollowsWhoHoldsTheMusic() {
        deskHears("its line open") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("the phone sees the desktop") { Connect.devices.any { it.name == "Test Desktop" } }

        // The desktop plays: the press here pauses it there, and nothing plays here.
        deskPlays(20.0)
        until("the phone follows the desktop") { Connect.remote?.name == "Test Desktop" && Connect.remotePlaying && !here.playing }
        Playback.toggle()
        assertEquals("pause", deskHears("pause") { it.event() == "command" }.data().optString("action"))
        assertFalse(here.playing)
        // It answers in time (paused at 22): it stays the remote, even well past the wait.
        deskPlays(22.0, playing = false, claim = false)
        until("the desktop's own word reaches the phone") { session()?.optDouble("pos") == 22.0 && !Connect.remotePlaying }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3500))
        assertNull(Connect.silent)
        assertEquals("Test Desktop", Connect.remote?.name)

        Playback.toggle()
        assertEquals("play", deskHears("resume") { it.event() == "command" }.data().optString("action"))
        assertFalse(here.playing)
        assertEquals("Test Desktop", Connect.remote?.name)
        deskPlays(40.0)
        until("the desktop confirms playback") { session()?.optDouble("pos") == 40.0 && Connect.remotePlaying && !here.playing }
        Playback.toggle()
        assertEquals("pause", deskHears("pause again") { it.event() == "command" }.data().optString("action"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3100))
        until("the late answer is noticed") { Connect.silent == "desk-test-0001" }
        assertEquals("Test Desktop", Connect.remote?.name)
        assertFalse(here.playing)
        deskPlays(60.0)
        until("the desktop is the remote again") { Connect.silent == null && Connect.remote?.name == "Test Desktop" }
    }

    @Test fun playlistMovesTravelBothWaysOnTheLiveLine() {
        val lib = StillMusicApp.instance.library
        val prefs = StillMusicApp.instance.getSharedPreferences("still", 0)
        deskHears("desktop connected") { it.optInt("open") == 200 }
        Connect.hold("test")
        until("the phone sees the desktop") { Connect.devices.any { it.name == "Test Desktop" } }
        Sync.now()
        until("initial library sync") { !Sync.busy && prefs.getLong("home-rev", 0) > 0 }
        val rev = prefs.getLong("home-rev", 0)
        fun road() = lib.now.playlists.first { it.id == Fixtures.playlistId }
        val before = road()
        val out = System.nanoTime()
        val moved = lib.movePlaylistSong(before, 0, 1)!!
        deskHears("phone drop") { it.event() == "library" && it.data().optLong("rev") > rev }
        val notified = System.nanoTime()
        deskDoes(JSONObject().put("do", "library").put("since", rev))
        val delta = deskHears("new playlist") { it.optString("reply").startsWith("/api/library?") }.getJSONObject("body")
        val kept = Playlist(delta.getJSONArray("playlists").getJSONObject(0))
        assertEquals(moved.items.map { it.title }, kept.items.map { it.title })
        println("Phone drop to desktop event: ${(notified - out) / 1e6} ms, to fetched order: ${(System.nanoTime() - out) / 1e6} ms")
        until("the phone acknowledges the drop") { !Sync.busy && road().pushed == moved.updated }

        // No poll or manual sync. Only the live line can bring the new order back.
        val restored = JSONObject(before.raw.toString()).put("updated", moved.updated + 1)
        restored.remove("pushed")
        val back = System.nanoTime()
        deskDoes(JSONObject().put("do", "changes").put("body", JSONObject().put("playlists", JSONArray().put(restored))))
        val loop = shadowOf(Looper.getMainLooper())
        while (road().updated == moved.updated && System.nanoTime() - back < 3_000_000_000L) {
            loop.idle()
            Thread.sleep(1)
        }
        println("Desktop command to phone order: ${(System.nanoTime() - back) / 1e6} ms")
        assertEquals(before.items.map { it.title }, road().items.map { it.title })
        loop.idleFor(java.time.Duration.ofMillis(50))
        until("the new revision is committed") { !Sync.busy && prefs.getLong("home-rev", 0) > delta.getLong("rev") }
    }

    /** Archiving syncs through the same home like likes (not Still Connect, but the same throwaway home). */
    @Test fun archivedSongsSyncThroughTheHome() {
        val lib = StillMusicApp.instance.library
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().putLong("home-rev", 0).commit()
        lib.setArchived("low-tide", true)
        val before = Sync.syncedAt
        Sync.now()
        until("the phone's archive reaches the home and its log clears", 15_000) { !Sync.busy && Sync.syncedAt > before }
        assertEquals(0, lib.archiveLog().length())
        assertTrue("low-tide" in lib.now.archived)
        val home = java.net.URL("$base/api/library?t=$token").readText().let(::JSONObject).getJSONObject("archived")
        assertTrue(home.getJSONObject("low-tide").getBoolean("on"))
        // Another device brings it back and archives another song: the phone follows the newer word.
        val later = System.currentTimeMillis() + 1000
        (java.net.URL("$base/api/changes").openConnection() as java.net.HttpURLConnection).run {
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Content-Type", "application/json")
            outputStream.use { it.write(JSONObject().put("archived", JSONObject().put("low-tide", JSONObject().put("on", false).put("at", later)).put("polaroid", JSONObject().put("on", true).put("at", later))).toString().toByteArray()) }
            assertEquals(200, responseCode)
        }
        Sync.resume()
        try {
            until("foreground revision check syncs the update", 15_000) { !Sync.busy && "polaroid" in lib.now.archived }
        } finally { Sync.pause() }
        assertFalse("low-tide" in lib.now.archived)
    }
}
