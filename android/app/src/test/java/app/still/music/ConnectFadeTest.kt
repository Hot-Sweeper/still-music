package app.still.music

import app.still.kit.*
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.PlaybackMarkTest.Speaker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/** Exercise both directions through the service. Each PCM frame carries the
 * source millisecond, so a good report cannot hide a bad seek or output lag. */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [Speaker::class])
class ConnectFadeTest {
    private val offset = 7340L
    private val now get() = Connect.clock() + offset
    private val main get() = shadowOf(Looper.getMainLooper())
    private val desktop = JSONObject().put("id", "studio-01").put("run", "studio-run").put("name", "Studio").put("kind", "computer")

    private fun track(): MediaItem {
        val n = 48000 * 12
        val b = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 4).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(48000).putInt(192000).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(n * 4)
        repeat(n) { i -> val code = (i / 48).toShort(); b.putShort(code).putShort(code) }
        val file = File(StillMusicApp.instance.cacheDir, "handoff.wav").apply { writeBytes(b.array()) }
        return MediaItem.Builder().setMediaId("satellites").setUri(Uri.fromFile(file)).build()
    }

    private fun measure(incoming: Boolean, claim: JSONObject, start: Long, sentAt: Long, frames: JSONArray) {
        val script = listOf(File("../tools/connect-desktop.mjs"), File("tools/connect-desktop.mjs")).first { it.exists() }
        val desk = ProcessBuilder("node", script.path, "--handoff").redirectErrorStream(true).start()
        val input = JSONObject().put("incoming", incoming).put("claim", claim).put("frames", frames)
            .put("start", start).put("pos", 1000).put("sentAt", sentAt)
        desk.outputStream.bufferedWriter().use { it.write(input.toString()) }
        val output = desk.inputStream.bufferedReader().readText()
        assertEquals(output, 0, desk.waitFor())
        val result = JSONObject(output)
        println("Phone ${if (incoming) "receiving" else "sending"} $result")
        assertTrue(output, result.getInt("overlap") >= 149)
        assertTrue(output, result.getDouble("low") >= -1.5 && result.getDouble("high") <= 1.5)
        assertTrue(output, result.getDouble("error") <= 20)
    }

    @Test fun fromComputerToPhoneAndBack() {
        Fixtures.load()
        Connect.reset()
        LiveLevels.resetForTest()
        Speaker.delayMs = 180
        Speaker.head = 0
        Speaker.startMs = null
        ShadowAudioTrack.setMinBufferSize(12000)
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val p = service.get().cur!!.player
            val sent = mutableListOf<JSONObject>()
            var seq = 10
            Connect.clock = { SystemClock.elapsedRealtime() + 3_000_000L }
            Connect.netHook = { method, _, body ->
                val result = JSONObject().put("now", now)
                if (method == "PUT") {
                    sent += body
                    result.put("seq", ++seq).put("at", body.getLong("posAt")).put("handoff", body.optJSONObject("handoff"))
                }
                result
            }
            Connect.hear("hello", JSONObject().put("now", now))
            repeat(4) { Connect.drain(); main.idle() }
            Connect.markReady()
            p.setMediaItem(track())
            val s = JSONObject().put("device", desktop).put("pos", 1.0).put("dur", 12.0).put("at", now).put("playing", true)
                .put("track", "satellites").put("queue", JSONArray(listOf("satellites"))).put("qi", 0).put("seq", seq)
                .put("rate", 1.0).put("handoffV", 1)
            Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desktop)).put("now", now))
            Connect.hear("session", JSONObject().put("session", s).put("now", now))
            val begin = now
            var wall = System.nanoTime()
            Playback.playOn(null)
            var firstPcm: Long? = null
            var audible: Long? = null
            fun frame(samples: JSONArray) {
                val tick = now + 8
                Thread.sleep((tick - begin - (System.nanoTime() - wall) / 1000000).coerceAtLeast(0))
                main.idleFor(Duration.ofMillis(8))
                Connect.drain()
                main.idle()
                p.playerError?.let { throw it }
                val code = Speaker.output?.code() ?: -1
                val gain = if (p.isPlaying && code >= 0) p.volume else 0f
                if (code > 0 && firstPcm == null) firstPcm = now - begin
                if (gain > 0 && audible == null) audible = now - begin
                samples.put(JSONArray().put(now).put(gain.toDouble()).put(code))
            }
            val first = JSONArray()
            while (sent.none { it.has("handoff") } && now < begin + 4600) {
                frame(first)
                assertFalse("a muted start must never play at full level", p.isPlaying && p.volume > 0)
            }
            val claim = sent.firstOrNull { it.has("handoff") }
            assertNotNull("missing claim, state=${Connect.handoff}, track=${p.currentMediaItem}, pos=${p.currentPosition}, code=${Speaker.output?.code()}, sent=$sent", claim)
            val t = claim!!.getJSONObject("handoff").getLong("at")
            assertTrue(t - claim.getLong("posAt") in 260..800)
            while (now < t + 1320) frame(first)
            assertTrue(p.isPlaying && p.volume == 1f)
            println("Tap to phone (scripted) first PCM=$firstPcm claim=${claim.getLong("posAt") - begin} audible=$audible ms")
            measure(true, claim, begin, claim.getLong("posAt"), first)

            Connect.playOn(Device("studio-01", "Studio", "computer", "studio-run"))
            Connect.drain()
            main.idle()
            val sample = sent.last()
            val at = sample.getLong("posAt")
            val pos = sample.getDouble("pos")
            val plan = FadePlan("return", Connect.id, Connect.run, at + 600, pos + .6)
            val returned = JSONObject(s.toString()).put("pos", pos).put("at", at).put("seq", ++seq)
            val second = JSONArray()
            while (now < at + 113) frame(second)
            Connect.hear("session", JSONObject().put("session", returned).put("handoff", plan.json()).put("now", now - 60))
            while (now < plan.at + 1320) {
                frame(second)
                if (now < plan.at + 1200) assertTrue("paused before the overlap ended", p.isPlaying)
            }
            assertFalse(p.playWhenReady)
            assertEquals(1f, p.volume, 0f)
            measure(false, JSONObject().put("handoff", plan.json()).put("posAt", at).put("pos", pos), begin, at, second)

            // The same output has been measured once. A return should still
            // start silent and be verified against the moving desktop.
            val back = now
            wall = System.nanoTime() - (back - begin) * 1_000_000
            audible = null
            val warm = JSONArray()
            Playback.playOn(null)
            while (audible == null && now < back + 4600) frame(warm)
            assertNotNull("No sound on return: ${Connect.handoff}", audible)
            println("Tap to phone (scripted return) audible=${audible!! + begin - back} ms")
        } finally {
            service.destroy()
            Speaker.startMs = null
            Speaker.delayMs = null
            Speaker.output = null
            Connect.reset()
            Connect.netHook = null
            Connect.clock = { System.currentTimeMillis() }
            LiveLevels.resetForTest()
        }
    }

    @Test fun timedTapWithLiveHome() = liveTap(true)
    @Test fun legacyTapWithLiveHome() = liveTap(false)
    @Test fun pickerTapWithLegacyHome() = liveTap(false, picker = true)
    @Test fun pickerTapWithTimedHome() = liveTap(true, picker = true)

    /** Run the actual decoder and PCM output against the same live peer as ConnectLiveTest.
     * Count the first nonzero gain at a moving output head, not playWhenReady or the claim. */
    private fun liveTap(timed: Boolean, picker: Boolean = false) {
        val base = System.getenv("STILL_CONNECT_HOME")
        val token = System.getenv("STILL_CONNECT_TOKEN")
        org.junit.Assume.assumeTrue("needs tools/connect-check.sh", base != null && token != null)
        Fixtures.load()
        Sync.pretend("Test", 0, base!!, token!!)
        Connect.reset()
        Connect.clock = System::currentTimeMillis
        LiveLevels.resetForTest()
        Speaker.delayMs = 180
        Speaker.head = 0
        Speaker.startMs = null
        ShadowAudioTrack.setMinBufferSize(12000)
        val script = listOf(File("../tools/connect-desktop.mjs"), File("tools/connect-desktop.mjs")).first { it.exists() }
        val desk = ProcessBuilder("node", script.path, base, token, "desk-timing", "Studio").start()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val p = service.get().cur!!.player
            val song = track()
            Connect.hold("timing")
            fun await(label: String, ok: () -> Boolean) {
                val start = System.nanoTime()
                var elapsed = 0L
                while (!ok()) {
                    Thread.sleep(4)
                    val ms = (System.nanoTime() - start) / 1_000_000
                    check(ms < 6000) { "Waiting for $label: ${Connect.handoff}, ${Connect.remote}, ${p.playerError}" }
                    main.idleFor(Duration.ofMillis(ms - elapsed))
                    elapsed = ms
                }
            }
            await("desktop") { Connect.others.any { it.id == "desk-timing" } }
            val report = JSONObject().put("claim", true).put("pos", 1.0).put("dur", 12).put("playing", true)
                .put("track", "satellites").put("queue", JSONArray(listOf("satellites"))).put("qi", 0)
                .put("rate", 1).put("handoffV", if (timed) 1 else 0)
            desk.outputStream.bufferedWriter().apply {
                write(JSONObject().put("do", "report").put("body", report).toString())
                newLine()
                flush()
            }
            await("playing") { Connect.remotePlaying && Connect.remote?.id == "desk-timing" }
            p.setMediaItem(song)
            val opened = System.nanoTime()
            val close = if (picker) Playback.openingDevices() else null
            if (picker) {
                // A fixed sheet entrance, independent of how fast the decoder is.
                await("picker") { (System.nanoTime() - opened) / 1_000_000 >= app.still.kit.StillTokens.sheetEnterMs }
                assertFalse(p.playWhenReady)
                assertTrue(Connect.remotePlaying)
            }
            val begin = System.nanoTime()
            fun elapsed() = (System.nanoTime() - begin) / 1_000_000
            Playback.playOn(null)
            close?.invoke()
            await("first PCM") { (Speaker.output?.code() ?: -1) > 0 }
            val pcm = elapsed()
            await("audible") { p.isPlaying && p.volume > 0 && (Speaker.output?.code() ?: -1) > 0 }
            val audible = elapsed()
            val firstGain = p.volume
            assertTrue("The fade ran before the output started: $firstGain", firstGain < .25f)
            await("local ownership") { Connect.remote == null && Connect.handoff?.state == Handoff.State.Done }
            println("Tap to phone (live timed=$timed picker=$picker) first PCM=$pcm audible=$audible ms gain=$firstGain")
        } finally {
            desk.destroy()
            service.destroy()
            Speaker.startMs = null
            Speaker.delayMs = null
            Speaker.output = null
            Connect.reset()
            Connect.clock = System::currentTimeMillis
            LiveLevels.resetForTest()
        }
    }
}
