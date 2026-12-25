package app.still.music

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import kotlin.math.abs

/**
 * A player whose sound comes [soundMs] after play is pressed, as a real one's does (loading, the audio output's
 * buffer); its place stands until then. It tells when it is heard the way PlayerHere does: looked at every frame,
 * playing and its place moving on from where it started.
 */
class EarHere(private val now: () -> Long) : Here {
    var queue = listOf("night-drive", "satellites", "paper-moons")
    var qi = 1
    var playing = false
    var soundMs = 220L
    /** It never sounds (a stream that does not come). */
    var mute = false
    /** When [state] last read the place (this phone's clock). */
    var readAt = -1L
    private var at = 0.0
    private var setAt = 0L
    private var soundAt = Long.MAX_VALUE
    private var check: Runnable? = null
    private val main = Handler(Looper.getMainLooper())

    /** Where the song is as it is heard now. */
    fun pos(): Double = at + if (playing && now() >= soundAt) (now() - maxOf(setAt, soundAt)) / 1000.0 else 0.0
    private fun place(sec: Double) { at = sec; setAt = now() }

    override fun state(): HereState { readAt = now(); return HereState(queue, qi, null, pos(), 228.0, playing, false, false) }
    override fun follow(q: ConnectQueue, posSec: Double, ready: Boolean) {}
    override fun play() {
        place(pos()); playing = true
        soundAt = if (mute) Long.MAX_VALUE else now() + soundMs
        Connect.started()
    }
    override fun pause() { place(pos()); playing = false; soundAt = Long.MAX_VALUE; Connect.changed(force = true) }
    override fun toggle() = if (playing) pause() else play()
    override fun next() {}
    override fun prev() {}
    override fun seek(sec: Double) { place(sec); Connect.changed(force = true) }

    override fun whenHeard(heard: () -> Unit): Boolean {
        stopHeard()
        var from = pos()
        var last = from
        val r = object : Runnable {
            override fun run() {
                val at = pos()
                val jumped = abs(at - last) > 0.5
                last = at
                if (jumped) from = at
                if (!jumped && playing && at > from) { check = null; heard() } else main.postDelayed(this, 16)
            }
        }
        check = r
        main.post(r)
        return true
    }
    override fun stopHeard() { check?.let(main::removeCallbacks); check = null }
}

/**
 * The place this phone reports over Still Connect, precise enough for the other devices to run it on (December
 * 2026): each report says when its place was read on the home's clock (`posAt`), a play is reported when it is
 * heard (1.5 s at most), pause and seek at once. A desktop running the place on as app.js remotePos does lands
 * within 10 ms of where the phone really is, through 150 ms on the way each way.
 */
@RunWith(AndroidJUnit4::class)
class ConnectPlaceTest {
    /** This phone's clock; the pretend home moves it on while a request is on its way (on the sending thread). */
    @Volatile private var now = 3_000_000L
    private val here = EarHere { now }
    /** The home's clock runs this far ahead of the phone's. */
    private val off = 7_340L
    /** On the way, each way (ms); 0 unless a test says so. */
    private var delay = 0L
    /** The home keeps the reported posAt as the session's `at` (the server change); else `at` is when the report landed. */
    private var keepsPosAt = true
    private var seq = 5000

    private class Put(val body: JSONObject, val sentAt: Long, val arrived: Long, val at: Long)
    private val puts = mutableListOf<Put>()

    private fun homeNow(phone: Long) = phone + off

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.clock = { now }
        Connect.netHook = { method, route, body ->
            // Runs while the test waits in drain(): the time on the way passes for the phone too.
            val sent = now
            now += delay
            val arrived = homeNow(now)
            if (route == "/api/session" && method == "PUT") {
                val posAt = body.optLong("posAt", Long.MIN_VALUE)
                // connect.mjs with the one-line change: the reported posAt when it is within a sane window of the home's clock.
                val at = if (keepsPosAt && posAt > arrived - 5000 && posAt < arrived + 1000) posAt else arrived
                synchronized(puts) { puts += Put(body, sent, arrived, at) }
                val r = JSONObject().put("seq", ++seq).put("at", at).put("now", arrived)
                now += delay
                r
            } else { now += delay; JSONObject().put("ok", true).put("now", arrived) }
        }
        Connect.attach(here)
        Connect.markReady()
        // This phone holds the session.
        Connect.hear("session", JSONObject().put("session", JSONObject().put("v", 1).put("track", "satellites").put("qi", 1)
            .put("queue", JSONArray(here.queue)).put("pos", 30.0).put("dur", 228).put("playing", false).put("at", homeNow(now))
            .put("device", JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone").put("run", Connect.run)).put("seq", ++seq))
            .put("now", homeNow(now)))
        here.seek(30.0)
        settle()
        synchronized(puts) { puts.clear() }
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.netHook = null
        Connect.clock = { System.currentTimeMillis() }
    }

    /** Every request answered, and those the answers set off too, before the clock moves on. */
    private fun settle() { repeat(2) { Connect.drain(); shadowOf(Looper.getMainLooper()).idle() } }
    /** Time passes, a frame at a time, for this phone's clock and its main thread alike. */
    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(16L, left)
            now += step
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            settle()
            left -= step
        }
    }
    private fun reports() = synchronized(puts) { puts.toList() }
    private fun last() = reports().last()
    /** Plays and waits until the home has heard it. */
    private fun playing() { here.play(); pass(here.soundMs + 40); synchronized(puts) { puts.clear() } }
    /** Where a desktop puts the song at home time [t], from the session the home passes on (app.js remotePos). */
    private fun desktop(p: Put, t: Long) = p.body.optDouble("pos") + if (p.body.optBoolean("playing")) (t - p.at) / 1000.0 else 0.0

    @Test fun eachReportSaysWhenItsPlaceWasReadOnTheHomesClock() {
        // The first answer from the home sets the clock: posAt is the moment the place was read, in home time.
        here.seek(42.0)
        settle()
        assertEquals(off, Connect.skew)
        here.seek(61.5)
        val read = here.readAt
        settle()
        assertEquals(61.5, last().body.optDouble("pos"), 0.0)
        assertEquals(homeNow(read), last().body.optLong("posAt"))
        // Millisecond precision and the rate at this position.
        playing()
        pass(1003)
        here.seek(70.123456)
        settle()
        assertEquals(70.123, last().body.optDouble("pos"), 0.0)
        assertEquals(1.0, last().body.getDouble("rate"), 0.0)
        assertEquals(homeNow(here.readAt), last().body.optLong("posAt"))
    }

    @Test fun posAtIsTheReadingNotTheArrival() {
        delay = 150
        here.seek(40.0)
        settle()
        // A round trip of 300 ms: the middle of it is when the home said `now`, so the clock comes out exact.
        assertEquals(off, Connect.skew)
        here.seek(50.0)
        val read = here.readAt
        settle()
        val p = last()
        assertEquals(homeNow(read), p.body.optLong("posAt"))
        assertEquals("the home heard it 150 ms later", homeNow(read) + 150, p.arrived)
        assertEquals(p.body.optLong("posAt"), p.at)
    }

    @Test fun aPlayIsReportedAtItsFirstSoundNotAtThePress() {
        here.soundMs = 220
        here.play()
        settle()
        assertTrue("nothing at the press", reports().none { it.body.optBoolean("playing") })
        pass(200)
        assertTrue("nothing before it sounds", reports().none { it.body.optBoolean("playing") })
        pass(40)
        val p = reports().single { it.body.optBoolean("playing") }
        // Reported in the frame it was heard, from the place it had then (just past where it started).
        assertEquals(homeNow(here.readAt), p.body.optLong("posAt"))
        assertEquals(here.pos(), p.body.optDouble("pos") + (now - here.readAt) / 1000.0, 0.006)
        assertTrue(p.body.optDouble("pos") in 30.0..30.03)
    }

    @Test fun aPlayNeverHeardIsReportedAfterASecondAndAHalf() {
        here.mute = true
        here.play()
        pass(Connect.HEARD_WAIT_MS - 16)
        assertTrue(reports().none { it.body.optBoolean("playing") })
        pass(32)
        val p = reports().single { it.body.optBoolean("playing") }
        assertEquals(30.0, p.body.optDouble("pos"), 0.0)
        assertEquals(homeNow(here.readAt), p.body.optLong("posAt"))
    }

    @Test fun pauseAndSeekAreReportedAtOnce() {
        playing()
        pass(2000)
        val expected = here.pos()
        here.pause()
        val paused = here.readAt
        settle()
        assertEquals(1, reports().size)
        assertFalse(last().body.optBoolean("playing"))
        assertEquals(homeNow(paused), last().body.optLong("posAt"))
        assertEquals(expected, last().body.optDouble("pos"), 0.005)
        // A seek while playing: at once too, from the place it was sent to.
        playing()
        here.seek(120.0)
        val sought = here.readAt
        settle()
        assertEquals(1, reports().size)
        assertEquals(120.0, last().body.optDouble("pos"), 0.0)
        assertTrue(last().body.optBoolean("playing"))
        assertEquals(homeNow(sought), last().body.optLong("posAt"))
    }

    @Test fun pausedBeforeItSoundsIsReportedAtOnceAndNoPlayFollows() {
        here.soundMs = 600
        here.play()
        pass(100)
        here.pause()
        settle()
        assertEquals(1, reports().size)
        assertFalse(last().body.optBoolean("playing"))
        pass(2000)
        assertTrue(reports().none { it.body.optBoolean("playing") })
    }

    @Test fun aSeekBeforeItSoundsSaysWhereButNotYetPlaying() {
        here.soundMs = 400
        here.play()
        pass(100)
        here.seek(90.0)
        settle()
        assertEquals(90.0, last().body.optDouble("pos"), 0.0)
        assertFalse("not heard yet", last().body.optBoolean("playing"))
        pass(400)
        assertTrue(last().body.optBoolean("playing"))
        assertEquals(90.0, last().body.optDouble("pos"), 0.03)
    }

    @Test fun aDesktopRunningThePlaceOnLandsWithin10msThrough150msOnTheWay() {
        delay = 150
        // A minute without a round trip (the phone idle): the line's word on the home's clock comes 150 ms late, so
        // on its own it reads the offset 150 ms short.
        now += 61_000
        Connect.hear("devices", JSONObject().put("now", homeNow(now) - 150).put("devices", JSONArray()))
        assertEquals(off - 150, Connect.skew)
        // Any report's round trip sets it right (while it plays, one goes every 10 s).
        here.seek(30.0)
        settle()
        assertEquals(off, Connect.skew)
        // The line's late words no longer pull it back.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", seq)).put("now", homeNow(now) - 150))
        assertEquals(off, Connect.skew)

        for ((i, check) in listOf(
            { here.play() },          // the play, reported at its first sound
            { here.seek(84.37) },     // a seek while playing
            { Connect.changed(force = true) }, // a plain report mid song
        ).withIndex()) {
            synchronized(puts) { puts.clear() }
            check()
            settle()
            pass(here.soundMs + 400)
            val p = reports().last { it.body.optBoolean("playing") }
            for (later in listOf(0L, 300L, 2000L)) {
                pass(later)
                val err = desktop(p, homeNow(now)) - here.pos()
                assertTrue("report $i, ${later} ms on: ${err * 1000} ms off", abs(err) <= 0.010)
            }
        }
    }

    @Test fun firstPlayingPutRepairsItsProvisionalEventTimestamp() {
        now += 61_000
        Connect.hear("devices", JSONObject().put("now", homeNow(now) - 90).put("devices", JSONArray()))
        assertEquals(off - 90, Connect.skew)
        delay = 40
        here.play()
        pass(here.soundMs + 450)
        val sent = reports().filter { it.body.optBoolean("playing") }
        assertEquals(2, sent.size)
        assertEquals(homeNow(sent.first().sentAt) - 90, sent.first().at)
        assertEquals(homeNow(sent.last().sentAt), sent.last().at)
        assertEquals(here.pos(), desktop(sent.last(), homeNow(now)), .001)
    }

    @Test fun aHomeThatStampsOnArrivalRunsBehindByTheWay() {
        // A legacy home uses arrival time and puts the desktop 150 ms behind.
        keepsPosAt = false
        delay = 150
        here.seek(30.0)
        settle()
        playing()
        here.seek(60.0)
        settle()
        pass(500)
        val err = desktop(last(), homeNow(now)) - here.pos()
        assertEquals(-0.150, err, 0.006)
    }

    @Test fun takingTheMusicFromAnotherDeviceClaimsAtOnceAndSaysThePlaceAgainWhenHeard() {
        val desk = JSONObject().put("id", "desk-1234").put("name", "Studio").put("kind", "computer").put("run", "r-desk")
        Connect.hear("session", JSONObject().put("session", JSONObject().put("v", 1).put("track", "satellites").put("qi", 1)
            .put("queue", JSONArray(here.queue)).put("pos", 30.0).put("dur", 228).put("playing", false).put("at", homeNow(now))
            .put("device", desk).put("seq", ++seq)).put("now", homeNow(now)))
        settle()
        synchronized(puts) { puts.clear() }
        Connect.startingHere()
        here.play()
        settle()
        assertTrue("claimed at the press", reports().single().body.optBoolean("claim"))
        pass(here.soundMs + 40)
        assertEquals(2, reports().size)
        val p = last()
        assertFalse(p.body.optBoolean("claim"))
        assertTrue(p.body.optBoolean("playing"))
        assertEquals(homeNow(here.readAt), p.body.optLong("posAt"))
    }
}
