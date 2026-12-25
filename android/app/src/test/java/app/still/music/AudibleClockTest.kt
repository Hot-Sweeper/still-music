package app.still.music

import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BounceMath
import app.still.music.ui.CoverBounce
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
@Config(shadows = [PlaybackMarkTest.Speaker::class])
class AudibleClockTest {
    private val map = KickMap.parse(JSONObject(File("src/test/resources/clock-clicks.json").readText()))!!
    private val hits = 250..5750 step 500
    private val main get() = shadowOf(Looper.getMainLooper())

    @Before fun init() {
        Fixtures.load()
        Connect.reset()
        LiveLevels.resetForTest()
    }

    @After fun reset() {
        Connect.reset()
        Connect.netHook = null
        Connect.clock = { System.currentTimeMillis() }
        LiveLevels.resetForTest()
    }

    // Same 6 s track as android/tools/impacts-fixtures.mjs, stereo at the device rate.
    private fun clicks(): File {
        val rate = 48000
        val bytes = rate * 6 * 4
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        for (hit in hits) {
            b.position(44 + hit * 48 * 4)
            var phase = 0.0
            repeat(rate / 10) { i ->
                val u = i.toDouble() / rate
                phase += 2 * PI * (50 + 100 * exp(-u / .03)) / rate
                val v = (26000 * exp(-u / .025) * sin(phase)).roundToInt().toShort()
                b.putShort(v).putShort(v)
            }
        }
        return File(StillMusicApp.instance.cacheDir, "clock.wav").apply { writeBytes(b.array()) }
    }

    private fun peaks(name: String, frames: Map<Int, Float>, tolerance: Int) {
        val errors = hits.dropWhile { it < frames.keys.first() }.takeWhile { it + 200 <= frames.keys.last() }.mapIndexed { index, hit ->
            val peak = frames.filterKeys { abs(it - hit) <= 200 }.maxBy { it.value }
            // The first hit can fall during the fade from rest. Require a clear
            // peak there and the full excursion once the cover has settled in.
            val minimum = if (index == 0) 1.01f else if (index == 1) 1.04f else 1.06f
            assertTrue("missing peak at $hit: $peak", peak.value > minimum)
            peak.key - hit
        }
        println("$name peak minus audible click (ms) $errors")
        assertTrue("$name $errors", errors.size >= 6 && errors.all { abs(it) <= tolerance })
    }

    @Test fun audibleClicksDriveCoverAndReportsThroughThePlaybackService() {
        val bytes = ByteArrayOutputStream()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ -> bytes.write(data) }
        PlaybackMarkTest.Speaker.head = 0
        PlaybackMarkTest.Speaker.timestamps = 0
        ShadowAudioTrack.addAudioDataListener(listener)
        ShadowAudioTrack.setMinBufferSize(12000)
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val p = service.get().cur!!.player
            val here = PlayerHere(service.get(), p)
            val deck = FakeDeck().apply { currentId = "clicks" }
            val bounce = CoverBounce()
            val frames = linkedMapOf<Int, Float>()
            val errors = mutableListOf<Int>()
            val reports = mutableListOf<JSONObject>()
            val off = 7340L
            Connect.clock = { SystemClock.elapsedRealtime() + 3_000_000L }
            Connect.netHook = { method, _, body ->
                if (method == "PUT") reports += body
                JSONObject().put("seq", reports.size).put("at", body.optLong("posAt")).put("now", Connect.clock() + off)
            }
            Connect.hear("hello", JSONObject().put("now", Connect.clock() + off))
            repeat(4) { Connect.drain(); main.idle() }
            Connect.markReady()
            main.idle()
            p.setMediaItem(MediaItem.Builder().setMediaId("clicks").setUri(Uri.fromFile(clicks())).build())
            p.prepare()
            p.play()
            for (step in 0..500) {
                main.idleFor(Duration.ofMillis(8))
                Thread.sleep(3)
                p.playerError?.let { throw it }
                if (p.isPlaying && bytes.size() >= 28800 * 4) break
            }
            // The output queue holds 600 ms. Its head stays parked another 180 ms at start.
            assertTrue(p.isPlaying && bytes.size() >= 28800 * 4)
            val started = System.nanoTime()
            val startMs = SystemClock.elapsedRealtime()
            PlaybackMarkTest.Speaker.startMs = startMs + 180
            for (ms in 0..3900 step 8) {
                Thread.sleep((ms - (System.nanoTime() - started) / 1000000).coerceAtLeast(0))
                val audible = (ms - 180).coerceAtLeast(0)
                main.idleFor(Duration.ofMillis(startMs + ms - SystemClock.elapsedRealtime()))
                bounce.frame(map, deck, .008, true, true, 1f)
                frames[audible] = bounce.scale
                if (ms < 180) assertEquals(0L, LiveLevels.coverPositionMs("clicks"))
                if (ms > 400 && ms % 320 == 0) Connect.report(force = true)
                if (audible > 200 && ms % 40 == 0) errors += (here.state()!!.posSec * 1000).roundToInt() - audible
            }
            Connect.drain()
            assertTrue("Media3 must sample the hardware timestamp", PlaybackMarkTest.Speaker.timestamps > 1)
            val sourceStart = startMs + 180 + off + 3_000_000L
            val samples = reports.filter { it.optBoolean("playing") }
            val wireErrors = samples.map {
                val at = it.getLong("posAt") - sourceStart
                (1000 * it.getDouble("pos")).roundToInt() - at
            }
            println("Connect sample errors (ms) $wireErrors")
            assertTrue("sample errors $wireErrors", wireErrors.size >= 8 && wireErrors.all { abs(it) <= 15 })
            // Replay the actual PUT samples on a second display opening 500 ms
            // into the song. Each report spends 90 ms on the way there.
            val remote = linkedMapOf<Int, Float>()
            val spring = BounceMath.Spring()
            for (ms in 500..3700 step 8) {
                val home = sourceStart + ms
                val sample = samples.last { it.getLong("posAt") + 90 <= home }
                val rate = sample.getDouble("rate")
                val time = sample.getDouble("pos") + (home - sample.getLong("posAt")) * rate / 1000
                BounceMath.step(spring, map, time, .008, true, rate = rate)
                remote[ms] = BounceMath.scale(spring.x, 1f)
            }
            peaks("phone reports on a second display", remote, 20)
            val pcm = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            for (hit in hits.take(7)) {
                assertTrue((hit * 48 until (hit + 10) * 48).any { abs(pcm.getShort(it * 4).toInt()) > 12000 })
                assertTrue(((hit - 20) * 48 until hit * 48).all { pcm.getShort(it * 4).toInt() == 0 })
            }
            println("PlayerHere position errors (ms) ${errors.min()}..${errors.max()}")
            peaks("local", frames, 15)
            assertTrue("reported position $errors", errors.all { abs(it) <= 15 })
        } finally {
            service.destroy()
            PlaybackMarkTest.Speaker.startMs = null
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    @Test fun remoteBounceTracksSourceAcrossSkewAndEventDelay() {
        var now = 3_000_000L
        val off = 7340L
        Connect.clock = { now }
        var trips = 0
        Connect.netHook = { _, route, _ ->
            check(route == "/api/clock")
            // Cold connection, symmetric warm probe, then a late response.
            val outbound = if (trips == 0) 84 else 20
            val inbound = if (trips == 2) 102 else 20
            trips++
            now += outbound
            JSONObject().put("now", now + off).also { now += inbound }
        }
        Connect.hear("hello", JSONObject().put("now", now + off - 90))
        repeat(4) { Connect.drain(); main.idle() }
        assertEquals(3, trips)
        val sent = now + off
        val desk = JSONObject().put("id", "desk-1234").put("name", "Studio").put("kind", "computer")
        val session = JSONObject().put("seq", 1).put("device", desk).put("track", "night-drive")
            .put("queue", JSONArray(listOf("night-drive"))).put("qi", 0).put("dur", 6.0)
            .put("pos", 0.0).put("at", sent).put("playing", true)
        now += 90
        Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desk)).put("now", sent))
        Connect.hear("session", JSONObject().put("session", session).put("now", sent))
        repeat(4) { Connect.drain(); main.idle() }
        assertEquals("desk-1234", Playback.playingOn?.id)
        val frames = linkedMapOf<Int, Float>()
        val bounce = CoverBounce()
        while (now + off - sent < 5900) {
            val audible = (now + off - sent).toInt()
            if (frames.size == 200) {
                val patch = JSONObject().put("seq", 2).put("pos", 1.25).put("at", sent + 1250)
                Connect.hear("patch", JSONObject().put("now", now + off - 185).put("patch", patch))
            }
            bounce.frame(map, Playback, .008, true, true, 1f)
            frames[audible] = bounce.scale
            now += 8
        }
        peaks("remote", frames, 20)
        assertEquals(off, Connect.skew)

        // A phone can also be the source. Its 0.8x setting changes the
        // media seconds per elapsed second, independent of this phone's speed.
        val changed = now + off
        val slower = JSONObject().put("seq", 3).put("pos", 0.0).put("at", changed).put("rate", .8)
        Connect.hear("patch", JSONObject().put("now", changed).put("patch", slower))
        bounce.reset()
        frames.clear()
        repeat(930) {
            bounce.frame(map, Playback, .008, true, true, 1f)
            frames[((now + off - changed) * .8).roundToInt()] = bounce.scale
            now += 8
        }
        peaks("remote at 0.8x (song time)", frames, 16)
        assertEquals(5.952, Connect.remotePos(), .001)
    }

    @Test fun bestRecentRoundTripSurvivesDelayedEventsAndExpiresWithoutAStepBack() {
        val c = ConnectClock()
        c.event(1000, 5000)
        assertEquals(-4000, c.offset)
        c.roundTrip(1500, 5400, 5420)
        assertEquals(-3910, c.offset)
        c.roundTrip(2000, 5900, 6170)
        c.event(2200, 6400)
        assertEquals(-3910, c.offset)
        c.roundTrip(31500, 35398, 35430)
        c.event(62000, 66100)
        assertEquals(-3914, c.offset)
        c.roundTrip(10, 66200, 72300)
        assertEquals(-3914, c.offset)
    }
}
