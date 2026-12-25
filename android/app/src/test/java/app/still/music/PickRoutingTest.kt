package app.still.music

import android.media.AudioDeviceInfo.*
import android.media.AudioManager
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.AudioDeviceInfoBuilder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PickRoutingTest {
    private val here = FakeHere()
    private val sent = CopyOnWriteArrayList<JSONObject>()
    private val desk = JSONObject().put("id", "desk-123").put("run", "main").put("name", "Space Station").put("kind", "computer")
    private val audio get() = StillMusicApp.instance.getSystemService(AudioManager::class.java)
    private var now = 1_800_000_000_000L
    private var seq = 0

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.clock = { now }
        Connect.netHook = { method, _, body ->
            if (method == "POST") sent += body
            JSONObject().put("seq", ++seq).put("at", now)
        }
        Connect.attach(here)
        outputs(TYPE_BUILTIN_SPEAKER)
        devices(true)
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.clock = System::currentTimeMillis
        Connect.netHook = null
        Home.hook = null
        Toasts.dismiss()
    }

    private fun outputs(vararg types: Int) = shadowOf(audio).setOutputDevices(types.map {
        AudioDeviceInfoBuilder.newBuilder().setType(it).build()
    })

    private fun devices(open: Boolean) = Connect.hear("devices", JSONObject().put("devices", JSONArray().apply { if (open) put(desk) }))

    private fun desktop(playing: Boolean, age: Long = 120, idle: Int? = null, oldHome: Boolean = false) {
        val time = now - age * 1000
        val s = JSONObject().put("device", desk).put("track", "satellites").put("playing", playing)
            .put("at", if (oldHome) time else now).put("seq", ++seq).put("idle", idle)
        if (!playing && !oldHome) s.put("pausedAt", time)
        Connect.hear("session", JSONObject().put("now", now).put("session", s))
    }

    private fun settle(ms: Long = 0) {
        Connect.drain()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun picksPhone(): Boolean {
        var local = false
        Connect.select(listOf("night-drive"), 0, "Home", false) { local = true }
        settle()
        return local
    }

    @Test fun activeOrRecentlyPausedComputerWinsOnSpeakerButNotAfterFifteenMinutes() {
        desktop(true, age = 4000, idle = 4000)
        assertFalse(picksPhone())
        desktop(false)
        assertFalse(picksPhone())
        desktop(false, age = 899)
        assertFalse(picksPhone())
        desktop(false, age = 901)
        assertTrue(picksPhone())
        desktop(false, idle = 901)
        assertTrue(picksPhone())
        assertEquals(3, sent.size)
    }

    @Test fun olderHomeCannotRestartThePauseOnVolumeChanges() {
        desktop(false, age = 899, oldHome = true)
        assertFalse(picksPhone())
        now += 2000
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("at", now).put("volume", 0.6).put("seq", ++seq)))
        assertTrue(picksPhone())
    }

    @Test fun disconnectedOwnerIsNotAPickTargetEvenDuringTransportGrace() {
        desktop(true)
        devices(false)
        assertNotNull(Connect.remote)
        assertTrue(picksPhone())
        assertNull(Toasts.shown?.action)
        assertTrue(sent.isEmpty())
    }

    @Test fun personalAudioWinsAndIsSampledAgainOnUnplug() {
        for (type in listOf(TYPE_WIRED_HEADPHONES, TYPE_WIRED_HEADSET, TYPE_BLUETOOTH_A2DP,
            TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_USB_HEADSET, TYPE_HEARING_AID, TYPE_AUX_LINE, TYPE_BUS)) {
            outputs(TYPE_BUILTIN_SPEAKER, type)
            desktop(true)
            assertTrue("active, output $type", picksPhone())
            desktop(false)
            assertTrue("paused, output $type", picksPhone())
        }
        outputs(TYPE_BUILTIN_SPEAKER)
        assertFalse(picksPhone())
        assertEquals(1, sent.size)
    }

    @Test fun confirmedToastBringsTheSongHereAndRemembersTheChoiceForFiveMinutes() {
        desktop(false)
        assertFalse(picksPhone())
        val cmd = sent.single()
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", ++seq).put("device", desk)
            .put("playing", true).put("track", "night-drive").put("loadId", cmd.getString("loadId")).put("queue", cmd.getJSONArray("queue"))))
        settle()
        assertEquals("Playing on Space Station", Toasts.shown?.text)
        assertEquals("Play here", Toasts.shown?.action)
        Toasts.act()
        settle()
        assertTrue(here.playing)
        assertEquals("night-drive", here.queue[here.qi])
        now += 240_000
        desktop(true)
        assertTrue(picksPhone())
        now += 61_000
        assertFalse(picksPhone())
    }

    @Test fun localToastTransfersBackAndExplicitComputerOverridesHeadphones() {
        shadowOf(audio).setOutputDevices(listOf(headphones(name = "AirPods Pro")))
        desktop(false)
        Connect.select(listOf("night-drive"), 0, "Home", false) {
            Connect.startingHere("night-drive")
            here.queue = listOf("night-drive")
            here.play()
        }
        settle()
        assertEquals("Playing on AirPods Pro", Toasts.shown?.text)
        assertEquals("Play on Space Station", Toasts.shown?.action)
        Toasts.act()
        settle()
        assertEquals("transfer", sent.last().getString("action"))
        assertEquals("desk-123", sent.last().getString("to"))
        assertEquals(1, sent.last().getInt("value"))
        desktop(true)
        assertFalse(picksPhone())
        now += 301_000
        assertTrue(picksPhone())
    }

    @Test fun theFirstSessionCanArriveBeforeTheDeviceList() {
        Connect.lineLost()
        desktop(false)
        Playback.play(listOf("night-drive"), 0, "Home")
        settle(250)
        assertTrue(sent.isEmpty())
        devices(true)
        settle()
        assertEquals("load", sent.single().getString("action"))
    }

    @Test fun aRefreshOvertakingTheReceiptDoesNotStartTheSameSongOnThePhone() {
        desktop(false)
        var starts = 0
        Connect.select(listOf("night-drive"), 0, "Home", false) { starts++ }
        settle()
        val snapshot = JSONObject().put("device", desk).put("track", "night-drive")
            .put("playing", true).put("seq", ++seq).put("queue", JSONArray().put("night-drive"))
        Connect.hear("session", JSONObject().put("session", snapshot))
        assertTrue(Connect.hasSelection)
        val receipt = JSONObject(snapshot.toString()).put("loadId", sent.single().getString("loadId"))
        Connect.hear("patch", JSONObject().put("patch", receipt))
        settle(3000)
        assertEquals(0, starts)
        assertEquals("Playing on Space Station", Toasts.shown?.text)
    }

    @Test fun theNewerPickCancelsAnUnsentPreview() {
        val slow = CountDownLatch(1)
        val warming = CountDownLatch(1)
        val finished = CountDownLatch(1)
        Home.hook = { _, _, _ ->
            warming.countDown()
            slow.await(5, TimeUnit.SECONDS)
            finished.countDown()
            JSONObject()
        }
        desktop(false)
        Previews.remember("yt:cold", "Cold", "Artist", null)
        try {
            Connect.select(listOf("yt:cold"), 0, "Home", false) { fail("old preview started here") }
            assertTrue(warming.await(2, TimeUnit.SECONDS))
            settle(600)
            assertEquals("Play here", Toasts.shown?.action)
            assertFalse(picksPhone())
        } finally { slow.countDown() }
        assertTrue(finished.await(2, TimeUnit.SECONDS))
        settle(3000)
        settle()
        assertEquals("night-drive", sent.single().getJSONArray("queue").getString(0))
    }

    @Test fun delayedPreviewDoesNotSpendTheDesktopsStartBudget() {
        val release = CountDownLatch(1)
        val warming = CountDownLatch(1)
        Home.hook = { path, method, _ ->
            if (method == "HEAD" && path == "/api/web/stream/cold") {
                warming.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            JSONObject()
        }
        desktop(false)
        Previews.remember("yt:cold", "Cold", "Artist", null)
        var local = false
        try {
            Connect.select(listOf("yt:cold"), 0, "Home", false) { local = true }
            assertTrue(warming.await(2, TimeUnit.SECONDS))
            settle(3000)
            assertFalse(local)
            assertTrue(sent.isEmpty())
        } finally { release.countDown() }
        repeat(100) { if (sent.isEmpty()) { Thread.sleep(5); settle() } }
        assertEquals("load", sent.single().getString("action"))
        settle(2499)
        assertFalse(local)
        settle(1)
        assertTrue(local)
    }
}
