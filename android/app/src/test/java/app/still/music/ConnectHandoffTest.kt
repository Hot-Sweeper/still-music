package app.still.music

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * This phone's player for a handoff, taking its time as a real one does: readied [readyMs] after it is asked, heard
 * [heardMs] after it starts (its place stands until then), fading out over the time it is given.
 */
class SlowHere(private val now: () -> Long) : Here {
    var queue = listOf<String>()
    var qi = 0
    var playing = false
    /** Its sound comes out (a start is heard only after [heardMs]). */
    var sounding = false
    var shuffle = false
    var repeat = false
    var readyMs = 250L
    var heardMs = 150L
    /** It can play the session's song (synced, home there). */
    var has = true
    /** It never gets heard (a stream that does not come). */
    var mute = false
    val calls = mutableListOf<String>()
    private var at = 0.0
    private var setAt = 0L
    private val main = Handler(Looper.getMainLooper())

    fun pos(): Double = at + if (playing && sounding) (now() - setAt) / 1000.0 else 0.0
    private fun place(sec: Double) { at = sec; setAt = now() }

    override fun state() = if (queue.isEmpty()) null else HereState(queue, qi, null, pos(), 228.0, playing, shuffle, repeat)
    override fun follow(q: ConnectQueue, posSec: Double, ready: Boolean) {
        calls += "follow"
        if (playing) return
        queue = q.ids; qi = q.qi; shuffle = q.shuffle; repeat = q.repeat; place(posSec)
    }
    override fun play() { calls += "play"; place(pos()); playing = true; sounding = true; Connect.started() }
    override fun pause() { calls += "pause"; place(pos()); playing = false; sounding = false; Connect.changed(force = true) }
    override fun toggle() = if (playing) pause() else play()
    override fun next() { calls += "next" }
    override fun prev() { calls += "prev" }
    override fun seek(sec: Double) { calls += "seek"; place(sec); Connect.changed(force = true) }

    override fun preload(q: ConnectQueue, posSec: Double, immediate: Boolean, ready: () -> Unit): Boolean {
        calls += "preload"
        if (!has) return false
        follow(q, posSec, ready = true)
        main.postDelayed({ ready() }, readyMs)
        return true
    }
    override fun startMuted(posSec: Double, rate: Double, moving: () -> Unit) {
        calls += "start"
        place(posSec)
        playing = true
        sounding = false
        Connect.started()
        if (mute) return
        main.postDelayed({ place(pos()); sounding = true; moving() }, heardMs)
    }
    override fun fadeIn(ms: Int) { calls += "fadeIn:$ms" }
    var armed: Long? = null
    var startedMuted = false
    private var generation = 0

    override fun prime(posSec: Double, rate: Double, moving: () -> Unit) {
        val token = ++generation
        calls += "prime"
        startedMuted = true
        place(posSec)
        playing = true
        sounding = false
        Connect.started()
        if (!mute) main.postDelayed({
            if (generation == token) {
                place(posSec)
                sounding = true
                moving()
            }
        }, heardMs)
    }

    override fun fadeAt(startMs: Long, incoming: Boolean, done: () -> Unit) {
        armed = startMs
        calls += "fadeAt:$incoming"
        main.postDelayed({
            if (!incoming) pause()
            done()
        }, (startMs + Connect.OVERLAP_MS - now()).coerceAtLeast(0))
    }
    override fun fadeOut(ms: Int, done: () -> Unit) {
        calls += "fadeOut:$ms"
        main.postDelayed({ pause(); done() }, ms.toLong())
    }
    override fun cancel() {
        calls += "cancel"
        generation++
        if (startedMuted) { playing = false; sounding = false }
    }
}

/**
 * Moving the music between devices without a gap (December 2026), against a pretend home and a pretend
 * computer (the peer): the device the music goes to claims only once it is heard, catching up first when it started
 * behind; the device it leaves plays on until that claim and then fades out over 350 ms; paused stays paused; a
 * switch nobody claims gives up after 4.5 s with a quiet toast; the place on screen never steps back.
 * The same rules as the desktop's (app.js takeHere, handTo, takeSession; a3f68a9).
 */
@RunWith(AndroidJUnit4::class)
class ConnectHandoffTest {
    private var now = 2_000_000L
    private val here = SlowHere { now }
    private val sent = mutableListOf<Triple<String, String, JSONObject>>()
    private var seq = 2000
    private val studio = Peer("desk-1234", "Studio")
    private val ares = Peer("desk-ares", "Ares")

    /** Another device with Still Music open, as the home passes its words on. */
    inner class Peer(val id: String, val name: String) {
        fun json() = JSONObject().put("id", id).put("name", name).put("kind", "computer").put("run", "r-$id")
        fun device() = Device(id, name, "computer", "r-$id")
        /** It plays (or holds) the session: its whole word, as at a start of the line or a claim. */
        fun holds(playing: Boolean, pos: Double, track: String = "satellites") = Connect.hear("session", JSONObject().put("session", session(json(), playing, pos, track)).put("now", now))
        /** A short report or claim from it (a patch). */
        fun says(playing: Boolean, pos: Double) = Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", ++seq).put("device", json())
            .put("playing", playing).put("pos", pos).put("at", now)).put("now", now))
    }

    private fun session(device: JSONObject, playing: Boolean, pos: Double, track: String = "satellites") = JSONObject()
        .put("v", 1).put("track", track).put("qi", 1).put("queue", JSONArray(listOf("night-drive", "satellites", "paper-moons")))
        .put("pos", pos).put("dur", 228).put("playing", playing).put("at", now).put("shuffle", true).put("repeat", true)
        .put("order", JSONArray(listOf("paper-moons", "night-drive", "satellites")))
        .put("ctx", JSONObject().put("name", "Road trip")).put("device", device).put("seq", ++seq)
    private fun me() = JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone").put("run", Connect.run)

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Toasts.dismiss()
        Connect.clock = { now }
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            if (route == "/api/session") JSONObject().put("seq", ++seq).put("at", now).put("now", now) else JSONObject().put("ok", true)
        }
        Connect.attach(here)
        Connect.markReady()
        Connect.hear("devices", JSONObject().put("devices", JSONArray(listOf(me(), studio.json(), ares.json()))).put("now", now))
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.netHook = null
        Connect.clock = { System.currentTimeMillis() }
        Toasts.dismiss()
    }

    /** Time passes, a frame at a time, for this phone's clock and its main thread alike. */
    private fun pass(ms: Long, frame: (() -> Unit)? = null) {
        var left = ms
        while (left > 0) {
            val step = minOf(16L, left)
            now += step
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            Connect.drain(); shadowOf(Looper.getMainLooper()).idle()
            frame?.invoke()
            left -= step
        }
    }
    private fun settle() { Connect.drain(); shadowOf(Looper.getMainLooper()).idle() }
    private fun claims() = synchronized(sent) { sent.filter { it.second == "/api/session" && it.third.optBoolean("claim") }.map { it.third } }
    private fun commands() = synchronized(sent) { sent.filter { it.second == "/api/command" }.map { it.third } }
    private fun transfer(value: Double?) = Connect.hear("command", JSONObject().put("action", "transfer").put("from", studio.id).apply { if (value != null) put("value", value) }.put("now", now))
    /** This phone holds the music and plays it (its own claim came back over the line). */
    private fun playingHere(pos: Double = 50.0, playing: Boolean = true) {
        here.queue = listOf("night-drive", "satellites", "paper-moons"); here.qi = 1
        here.seek(pos)
        if (playing) here.play()
        Connect.hear("session", JSONObject().put("session", session(me(), playing, pos)).put("now", now))
        settle()
        here.calls.clear()
        synchronized(sent) { sent.clear() }
    }

    /* --------------------------------------------- the music comes to this phone */

    private fun timedPeer(playing: Boolean) {
        val s = session(studio.json(), playing, 30.0).put("handoffV", 1)
        Connect.hear("session", JSONObject().put("session", s).put("now", now))
        Connect.netHook = { method, route, body ->
            synchronized(sent) { sent += Triple(method, route, body) }
            JSONObject().put("seq", ++seq).put("at", body.optLong("posAt")).put("now", now)
                .put("handoff", body.optJSONObject("handoff"))
        }
    }

    private fun planned(playing: Boolean = true) {
        timedPeer(playing)
        val plan = FadePlan("plan-1", studio.id, studio.device().run, now + 600, 30.6)
        Connect.hear("command", JSONObject().put("action", "transfer").put("from", studio.id).put("value", if (playing) 1 else 0)
            .put("handoff", if (playing) plan.json() else null).put("now", now))
    }

    @Test fun theFreshHeadsetGestureUsesTheNegotiatedFadeAndOnlyThenConfirms() {
        timedPeer(true)
        val start = now
        shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java)).addOutputDevice(headphones(), true)
        settle()
        assertTrue(Connect.headsetButton(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
        pass(100)
        assertTrue(claims().isEmpty())
        assertTrue(Connect.remotePlaying)
        assertNotEquals("Playing on AirPods", Toasts.shown?.text)
        pass(1800)
        val plan = requireNotNull(FadePlan.read(claims().single()))
        assertEquals(plan.at, here.armed)
        assertEquals(30.0 + (plan.at - start) / 1000.0, plan.pos, .001)
        assertEquals(1, here.calls.count { it == "fadeAt:true" })
        assertNull(Connect.remote)
        assertEquals("Playing on AirPods", Toasts.shown?.text)
        assertEquals("Play on Studio", Toasts.shown?.action)
    }

    @Test fun aWarmReturnUsesTheMeasuredRouteDelayButStillChecksTheOutput() {
        here.readyMs = 16
        here.heardMs = 180
        // The 12 ms alignment check needs a clock finer than pass()'s normal 16 ms ticks.
        fun advance(ms: Int) = repeat(ms / 4) { pass(4) }
        planned()
        advance(1800)
        assertTrue(here.calls.count { it == "prime" } >= 2)
        studio.holds(playing = true, pos = 40.0)
        advance(400)
        here.calls.clear()
        timedPeer(true)
        Playback.playOn(null)
        assertTrue("preload starts in the tap", "preload" in here.calls)
        advance(800)
        assertEquals(1, here.calls.count { it == "prime" })
        assertEquals(1, here.calls.count { it == "fadeAt:true" })
        assertNull(Connect.remote)
    }

    @Test fun aSlowAdvisoryResponseCannotHoldTheClaimBehindIt() {
        timedPeer(true)
        Connect.hear("hello", JSONObject().put("now", now))
        repeat(4) { settle() }
        val home = Connect.netHook!!
        val arrived = CountDownLatch(1)
        val reply = CountDownLatch(1)
        val claim = CountDownLatch(1)
        Connect.netHook = { method, route, body ->
            if (body.optString("action") == "handoff") {
                arrived.countDown()
                reply.await(4, TimeUnit.SECONDS)
            }
            if (method == "PUT" && body.has("handoff")) claim.countDown()
            home(method, route, body)
        }
        try {
            Playback.playOn(null)
            assertTrue("preparing on tap", "preload" in here.calls)
            assertTrue(arrived.await(1, TimeUnit.SECONDS))
            // Let the output run, leaving the timing estimate unanswered.
            repeat(250) {
                now += 4
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(4))
            }
            assertTrue("claim did not wait for advisory reply", claim.await(1, TimeUnit.SECONDS))
        } finally {
            reply.countDown()
            settle()
        }
        assertEquals(1, here.calls.count { it == "fadeAt:true" })
    }

    @Test fun delayedDecoderRevisesTheEstimateAndMeasuresItsOutputBeforeClaiming() {
        here.readyMs = 1100
        here.heardMs = 240
        val start = now
        planned()
        pass(1000)
        assertTrue(claims().isEmpty())
        assertNull(here.armed)
        val change = commands().first { it.getString("action") == "handoff" }
        assertEquals(studio.id, change.getString("to"))
        assertEquals("plan-1", FadePlan.read(change)!!.id)
        pass(1400)
        val claim = claims().single()
        val h = FadePlan.read(claim)!!
        assertEquals("plan-1", h.id)
        assertEquals(h.at, here.armed)
        assertTrue(here.startedMuted)
        assertTrue(here.calls.count { it == "prime" } >= 2)
        assertEquals(30.0 + (h.at - start) / 1000.0, h.pos, .001)
        assertEquals(30.0 + (now - start) / 1000.0, here.pos(), .020)
        assertEquals(1, here.calls.count { it == "fadeAt:true" })
    }

    @Test fun aRejectedStartNeverArmsAndTheRetryUsesANewTime() {
        here.heardMs = 80
        planned()
        val home = Connect.netHook!!
        var first = true
        Connect.netHook = { method, route, body ->
            val response = home(method, route, body)
            if (method == "PUT" && first) {
                first = false
                throw HomeError(409, "late claim")
            }
            response
        }
        pass(1500)
        val times = claims().map { FadePlan.read(it)!!.at }
        assertEquals(2, times.size)
        assertTrue(times[1] > times[0])
        assertEquals(times[1], here.armed)
        assertEquals(1, here.calls.count { it == "fadeAt:true" })
    }

    @Test fun stalledOutputCannotClaimOrArmEitherFade() {
        here.mute = true
        planned()
        pass(Connect.SWITCH_MS + 100)
        assertEquals(Handoff.State.Failed, Connect.handoff?.state)
        assertFalse(here.playing)
        assertNull(here.armed)
        assertTrue(claims().isEmpty())
        assertEquals(studio.id, Connect.remote?.id)
    }

    @Test fun aPausedTimedPeerMovesWithoutArmingOrStarting() {
        planned(false)
        settle()
        val claim = claims().single()
        assertFalse(claim.has("handoff"))
        assertFalse(claim.getBoolean("playing"))
        assertFalse(here.startedMuted)
        assertNull(here.armed)
    }

    @Test fun aDifferentOwnerWhileBufferingCancelsTheMutedStart() {
        planned()
        pass(400)
        ares.holds(playing = true, pos = 42.0)
        pass(2000)
        assertFalse(here.playing)
        assertTrue(claims().isEmpty())
        assertNull(here.armed)
        assertEquals(ares.id, Connect.remote?.id)
    }

    @Test fun aTransferHereClaimsOnlyOnceThePhoneIsHeard() {
        studio.holds(playing = true, pos = 30.0)
        here.calls.clear()
        transfer(1.0)
        settle()
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
        assertNull("this phone", Connect.handoff?.to)
        assertEquals(listOf("preload", "follow"), here.calls)
        // Readying and starting: the computer still holds the music, nothing is claimed.
        pass(here.readyMs + here.heardMs - 32)
        assertTrue(here.playing)
        assertFalse("not heard yet", here.sounding)
        assertTrue(claims().isEmpty())
        assertEquals("Studio", Connect.remote?.name)
        // Heard: claimed, playing, at the place the computer has reached.
        pass(48)
        val c = claims().single()
        assertTrue(c.optBoolean("playing"))
        assertEquals("satellites", c.optString("track"))
        assertEquals(Connect.remotePos(), c.optDouble("pos"), 0.15)
        assertEquals(Handoff.State.Done, Connect.handoff?.state)
        assertNull(Connect.remote)
        assertTrue(Playback.playing)
        // The queue, shuffle and repeat came along.
        assertEquals(listOf("night-drive", "satellites", "paper-moons"), c.optJSONArray("queue")!!.let { a -> (0 until a.length()).map(a::getString) })
        assertTrue(c.optBoolean("shuffle"))
        assertTrue(c.optBoolean("repeat"))
    }

    @Test fun aTransferWithValueZeroTakesTheMusicOverPausedAtOnce() {
        studio.holds(playing = false, pos = 81.0)
        transfer(0.0)
        settle()
        val c = claims().single()
        assertFalse(c.optBoolean("playing"))
        assertEquals(81.0, c.optDouble("pos"), 0.01)
        assertFalse(here.playing)
        assertFalse(here.calls.contains("play"))
        assertEquals(Handoff.State.Done, Connect.handoff?.state)
        assertNull(Connect.remote)
        assertFalse(Playback.playing)
    }

    @Test fun aTransferWithoutAValueFromAnOlderDevicePlays() {
        studio.holds(playing = true, pos = 12.0)
        transfer(null)
        pass(here.readyMs + here.heardMs + 32)
        assertTrue(claims().single().optBoolean("playing"))
        assertTrue(here.playing)
    }

    @Test fun startedBehindItCatchesUpFirstThenClaims() {
        studio.holds(playing = true, pos = 30.0)
        here.heardMs = 650
        transfer(1.0)
        pass(here.readyMs + 16)
        here.heardMs = 80
        pass(650)
        assertEquals(2, here.calls.count { it == "start" })
        assertTrue("still seeking", claims().isEmpty())
        assertFalse(here.calls.any { it.startsWith("fadeIn:") })
        pass(100)
        assertEquals(1, here.calls.count { it == "fadeIn:${Connect.FADE_IN_MS}" })
        val c = claims().single()
        assertEquals(Connect.remotePos(), here.pos(), 0.1)
        assertTrue("never behind by more than 0.3 s at the claim", Connect.remotePos() - c.optDouble("pos") < Connect.CATCH_UP_S)
    }

    @Test fun startedCloseEnoughItClaimsWithoutASeek() {
        studio.holds(playing = true, pos = 30.0)
        here.heardMs = 200
        transfer(1.0)
        pass(here.readyMs + here.heardMs + 32)
        assertEquals(1, here.calls.count { it == "start" })
        assertEquals(1, here.calls.count { it == "fadeIn:${Connect.FADE_IN_MS}" })
        assertEquals(1, claims().size)
    }

    @Test fun aTransferNeverHeardGivesUpAfterFourAndAHalfSecondsAndTheComputerPlaysOn() {
        studio.holds(playing = true, pos = 30.0)
        here.mute = true
        transfer(1.0)
        pass(Connect.SWITCH_MS - 100)
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
        assertNull(Toasts.shown)
        pass(200)
        assertEquals(Handoff.State.Failed, Connect.handoff?.state)
        assertTrue("never claimed", claims().isEmpty())
        assertEquals("Studio", Connect.remote?.name)
        // The start here goes quiet again (fading), and the toast says where the music is.
        assertTrue(here.calls.contains("fadeOut:${Connect.FADE_OUT_MS}"))
        pass(Connect.FADE_OUT_MS.toLong() + 32)
        assertFalse(here.playing)
        assertEquals("Could not move the music to this phone, so it plays where it was", Toasts.shown?.text)
    }

    @Test fun aSongThisPhoneCannotPlayStaysWhereItWas() {
        studio.holds(playing = true, pos = 30.0)
        here.has = false
        transfer(1.0)
        settle()
        assertEquals(Handoff.State.Failed, Connect.handoff?.state)
        assertTrue(claims().isEmpty())
        assertFalse(here.playing)
        assertEquals("Studio", Connect.remote?.name)
    }

    /* ----------------------------------------------- the music leaves this phone */

    @Test fun playOnSendsThePlaceThenTransferOneAndKeepsPlayingUntilTheClaim() {
        playingHere(pos = 50.0)
        Playback.playOn(studio.device())
        settle()
        // The whole picture first (so the computer starts exactly here), then the move, value 1: play.
        assertEquals(listOf("/api/session", "/api/command"), sent.map { it.second })
        assertEquals(50.0, sent[0].third.optDouble("pos"), 0.05)
        assertTrue(sent[0].third.has("queue"))
        val t = commands().single()
        assertEquals("transfer", t.optString("action"))
        assertEquals(1.0, t.optDouble("value"), 0.0)
        assertEquals(studio.id, t.optString("to"))
        // The control names Studio at once, while the music plays on here: no cut on the command itself.
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
        assertEquals("Studio", Connect.handoff?.to?.name)
        pass(900)
        assertTrue(here.playing)
        assertTrue("nothing quieted: ${here.calls}", here.calls.none { it == "pause" || it.startsWith("fadeOut") })
        // Studio is heard there and claims: only now does this phone fade out, over 350 ms, then pause.
        studio.holds(playing = true, pos = 50.9)
        assertEquals(listOf("fadeOut:${Connect.FADE_OUT_MS}"), here.calls.filter { it == "pause" || it.startsWith("fadeOut") })
        assertTrue("still sounding while it fades", here.playing)
        assertEquals(Handoff.State.Done, Connect.handoff?.state)
        pass(Connect.FADE_OUT_MS.toLong() + 32)
        assertFalse(here.playing)
        assertEquals("Studio", Connect.remote?.name)
        // Gone quiet, it said nothing about it to the home (the session is Studio's).
        assertTrue(claims().isEmpty())
    }

    @Test fun aDesktopEstimateDoesNotFadeThePhoneAndTheAcceptedWindowRunsOnce() {
        playingHere()
        Playback.playOn(studio.device())
        settle()
        val estimate = FadePlan("go", Connect.id, Connect.run, now + 600, 50.6)
        Connect.hear("command", JSONObject().put("action", "handoff").put("from", studio.id)
            .put("handoff", estimate.json()).put("now", now))
        pass(850)
        assertTrue(here.sounding)
        assertNull(here.armed)
        val accepted = estimate.copy(at = now + 300, pos = 51.15)
        val message = JSONObject().put("session", session(studio.json(), true, 50.85))
            .put("handoff", accepted.json()).put("now", now)
        repeat(2) { Connect.hear("session", message) }
        assertEquals(accepted.at, here.armed)
        assertEquals(1, here.calls.count { it == "fadeAt:false" })
        pass(300L + Connect.OVERLAP_MS - 1)
        assertTrue(here.sounding)
        pass(1)
        assertFalse(here.playing)
    }

    @Test fun playOnWhilePausedSendsValueZero() {
        playingHere(pos = 50.0, playing = false)
        Playback.playOn(studio.device())
        settle()
        assertEquals(0.0, commands().single().optDouble("value"), 0.0)
        studio.holds(playing = false, pos = 50.0)
        assertEquals(Handoff.State.Done, Connect.handoff?.state)
        assertTrue(here.calls.none { it == "play" || it.startsWith("fadeOut") })
        assertFalse(Playback.playing)
    }

    @Test fun theHomesWordAboutThisPhonesOwnSessionLeavesItPlaying() {
        playingHere(pos = 50.0)
        Playback.playOn(studio.device())
        settle()
        // Before Studio claims, the session is still this phone's: news about it quiets nothing.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", ++seq).put("pos", 50.5).put("at", now).put("device", me())).put("now", now))
        pass(200)
        assertTrue(here.playing)
        assertTrue(here.calls.none { it.startsWith("fadeOut") || it == "pause" })
    }

    @Test fun nobodyClaimingInFourAndAHalfSecondsKeepsTheMusicHereWithAQuietToast() {
        playingHere(pos = 50.0)
        Playback.playOn(studio.device())
        pass(Connect.SWITCH_MS + 50)
        assertEquals(Handoff.State.Failed, Connect.handoff?.state)
        assertTrue(here.playing)
        assertTrue(here.calls.none { it.startsWith("fadeOut") || it == "pause" })
        assertEquals("Could not move the music to Studio, so it plays where it was", Toasts.shown?.text)
        assertNull(Connect.remote)
        // A while later the switch is forgotten and the control names this phone as before.
        pass(3000)
        assertNull(Connect.handoff)
    }

    /* ------------------------------------------- two other devices, this phone watching */

    @Test fun movingTheMusicBetweenTwoOtherDevicesFromThePhone() {
        studio.holds(playing = true, pos = 30.0)
        Playback.playOn(ares.device())
        settle()
        val t = commands().single()
        assertEquals(ares.id, t.optString("to"))
        assertEquals(1.0, t.optDouble("value"), 0.0)
        assertEquals("Ares", Connect.handoff?.to?.name)
        assertEquals("Studio", Connect.remote?.name)
        // Studio's own reports while Ares readies change nothing.
        pass(300)
        studio.says(playing = true, pos = 30.3)
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
        ares.says(playing = true, pos = 30.5)
        assertEquals(Handoff.State.Done, Connect.handoff?.state)
        assertEquals("Ares", Connect.remote?.name)
        assertTrue(here.calls.none { it == "play" })
    }

    /* ---------------------------------------------------------- the place on screen */

    @Test fun theClockNeverStepsBackWhenTheMusicMovesBetweenOtherDevices() {
        studio.holds(playing = true, pos = 30.0)
        val seen = mutableListOf<Long>()
        val read = { seen += Playback.positionMs() }
        pass(1000, read)
        // Ares claims a quarter second behind Studio's line (it started a little late, within the 0.3 s it may).
        ares.holds(playing = true, pos = Connect.remotePos() - 0.25)
        pass(1500, read)
        // A report a little behind again, from the same device.
        ares.says(playing = true, pos = Connect.remotePos() - 0.12)
        pass(1500, read)
        for (i in 1 until seen.size) assertTrue("frame $i went back: ${seen[i - 1]} -> ${seen[i]}", seen[i] >= seen[i - 1])
        // And it ends on Ares's own place, not drifting off.
        assertEquals(Connect.remotePos() * 1000, seen.last().toDouble(), 40.0)
    }

    @Test fun theClockNeverStepsBackWhenTheMusicComesHere() {
        studio.holds(playing = true, pos = 30.0)
        val seen = mutableListOf<Double>()
        // While Studio plays, the screens read its place; once the phone plays, its own player's word, which a
        // controller in another process gives a moment late (here 150 ms behind).
        val read = { seen += if (Connect.remote != null) Connect.remotePosition().sec else Connect.placeHere("satellites", here.pos() - 0.15, true) }
        pass(500, read)
        transfer(1.0)
        pass(here.readyMs + here.heardMs + 1500, read)
        assertNull(Connect.remote)
        for (i in 1 until seen.size) assertTrue("frame $i went back: ${seen[i - 1]} -> ${seen[i]}", seen[i] >= seen[i - 1] - 1e-9)
    }

    @Test fun theFadesAreEqualPowerSoTheTwoDevicesNeverDipTogether() {
        for (i in 0..20) {
            val k = i / 20f
            val rise = HandoffCurve.gain(0f, 1f, k)
            val fall = HandoffCurve.gain(1f, 0f, k)
            assertEquals("at $k", 1.0, (rise * rise + fall * fall).toDouble(), 1e-5)
        }
        assertEquals(0f, HandoffCurve.gain(0f, 1f, 0f), 0f)
        assertEquals(1f, HandoffCurve.gain(0f, 1f, 1f), 1e-6f)
        assertEquals(0f, HandoffCurve.gain(1f, 0f, 1f), 1e-6f)
    }

    @Test fun remotePlaceGivesThePlaceWithItsTime() {
        studio.holds(playing = true, pos = 30.0)
        pass(400)
        val p = Connect.remotePlace()
        assertEquals(now, p.at)
        assertEquals(30.4, p.sec, 0.001)
        assertTrue(p.playing)
        assertEquals("satellites", p.track)
        // Run on by its own clock, as the cover's bounce reads it between frames.
        assertEquals(30.5, p.secAt(now + 100), 0.001)
        studio.says(playing = false, pos = 31.0)
        assertEquals(31.0, Connect.remotePlace().secAt(now + 5000), 0.001)
    }
}
