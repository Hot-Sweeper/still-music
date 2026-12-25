package app.still.music

import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
import android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
import android.media.AudioManager
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What this phone plays through reaches the other devices (December 2026: Play on shows each device as exactly
 * as it can): `kind` and `out` on the live line when it opens, then PUT /api/device when the output changes, once it
 * has settled. A fake home on this computer; an older one that answers 404 changes nothing.
 */
@RunWith(AndroidJUnit4::class)
class ConnectOutTest {
    private lateinit var server: HttpServer
    private val lives = CopyOnWriteArrayList<Map<String, String>>()
    private val puts = CopyOnWriteArrayList<JSONObject>()
    private var deviceStatus = 200
    private val hangUp = CountDownLatch(1)
    private val audio get() = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
    private val speaker = headphones(TYPE_BUILTIN_SPEAKER, "Pixel")

    private fun answer(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.netHook = null
        audio.setOutputDevices(listOf(speaker))
        Connect.refreshOutput()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/live") { ex ->
            lives += ex.requestURI.rawQuery.split("&").associate { p ->
                p.substringBefore("=") to URLDecoder.decode(p.substringAfter("="), "UTF-8")
            }
            ex.responseHeaders.add("content-type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            val out = ex.responseBody
            out.write("event: hello\ndata: {\"you\":\"x\"}\n\n".toByteArray())
            out.flush()
            hangUp.await(20, TimeUnit.SECONDS)
            runCatching { out.close() }
        }
        server.createContext("/api/device") { ex ->
            puts += JSONObject(ex.requestBody.bufferedReader().readText())
            answer(ex, deviceStatus, if (deviceStatus == 200) "{}" else "That device is not open.")
        }
        server.createContext("/api/") { ex -> answer(ex, 200, "{\"session\":null,\"devices\":[]}") }
        server.start()
        Sync.pretend("Test", 0, "http://127.0.0.1:${server.address.port}", "secret")
    }

    @After fun tearDown() {
        hangUp.countDown()
        Connect.reset()
        server.stop(0)
        audio.setOutputDevices(listOf(speaker))
        Connect.refreshOutput()
        Sync.pretend("Test", 0)
    }

    private fun until(what: String, ms: Long = 5000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ok()) return
            Thread.sleep(20)
        }
        throw AssertionError("timed out waiting for: $what")
    }

    private fun connect() {
        Connect.hold("test")
        until("the live line opens") { lives.isNotEmpty() }
        // The hello is heard on the main thread.
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun plugIn(type: Int, name: String) {
        audio.setOutputDevices(listOf(speaker, headphones(type, name)))
        Connect.refreshOutput()
    }

    @Test fun theOutputGoesWithTheLineAndEveryChangeAfterIt() {
        plugIn(TYPE_BLUETOOTH_A2DP, "AirPods Max")
        connect()
        val live = lives.single()
        assertEquals("phone", live["kind"])
        assertEquals(JSONObject().put("kind", "airpods-max").put("name", "AirPods Max").toString(), live["out"])
        assertTrue("nothing to send yet: $puts", puts.isEmpty())

        // Unplugged and plugged again within the settling time: one PUT, with where it ends.
        plugIn(TYPE_WIRED_HEADPHONES, "Pixel")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        audio.setOutputDevices(listOf(speaker))
        Connect.refreshOutput()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        plugIn(TYPE_WIRED_HEADPHONES, "Pixel")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Connect.OUT_SETTLE_MS - 100))
        Thread.sleep(150)
        assertTrue("not before it settles: $puts", puts.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150))
        until("the change reaches the home") { puts.size == 1 }
        val put = puts.single()
        assertEquals(Connect.id, put.getString("id"))
        assertEquals(Connect.run, put.getString("run"))
        assertEquals("headphones-wired", put.getJSONObject("out").getString("kind"))
        assertTrue(!put.getJSONObject("out").has("name"))

        // Back on its own speaker: out is null.
        audio.setOutputDevices(listOf(speaker))
        Connect.refreshOutput()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Connect.OUT_SETTLE_MS + 50))
        until("the speaker reaches the home") { puts.size == 2 }
        assertTrue(puts[1].isNull("out"))
    }

    @Test fun theOwnSpeakerSendsNoOutAndAnOldHomeIsFine() {
        deviceStatus = 404
        connect()
        assertNull(lives.single()["out"])
        plugIn(TYPE_BLUETOOTH_A2DP, "AirPods Pro")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Connect.OUT_SETTLE_MS + 50))
        until("the home is asked") { puts.size == 1 }
        Thread.sleep(150)
        shadowOf(Looper.getMainLooper()).idle()
        // The 404 is quiet: no toast, the line stays, nothing else is sent.
        assertNull(Toasts.shown)
        assertEquals(1, lives.size)
        assertEquals("airpods", puts.single().getJSONObject("out").getString("kind"))
    }

    @Test fun aTabletSaysSo() {
        Connect.kind = "tablet"
        try {
            connect()
            assertEquals("tablet", lives.single()["kind"])
        } finally {
            Connect.kind = "phone"
        }
    }
}
