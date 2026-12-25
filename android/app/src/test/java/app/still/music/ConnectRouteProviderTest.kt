package app.still.music

import android.content.Context
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.MediaRouter2.RoutingController
import android.media.RouteDiscoveryPreference
import android.media.MediaRoute2ProviderService.REQUEST_ID_NONE
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.time.Duration
import java.util.concurrent.Executor

/** Exercise the real provider with Android's in-process session store. No system_server in Robolectric. */
@RunWith(AndroidJUnit4::class)
class ConnectRouteProviderTest {
    private lateinit var service: ServiceController<ConnectRouteProvider>
    private val provider get() = service.get()
    private val session get() = provider.getSessionInfo(ConnectRouteProvider.SESSION)
    private val commands = mutableListOf<JSONObject>()
    private val desk = JSONObject().put("id", "desk").put("name", "Space Station").put("kind", "computer")
    private val phone = JSONObject().put("id", "other").put("name", "Pixel").put("kind", "phone")
    private val here = FakeHere()

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.netHook = { method, _, body ->
            if (method == "POST") commands += body
            JSONObject().put("ok", true)
        }
        Connect.attach(here)
        Connect.markReady()
        service = Robolectric.buildService(ConnectRouteProvider::class.java).create()
        Connect.onRouteChanged = provider::refresh
    }

    @After fun tearDown() {
        Connect.onRouteChanged = null
        service.destroy()
        Connect.reset()
        Connect.netHook = null
        Toasts.dismiss()
    }

    private fun devices() = Connect.hear("devices", JSONObject().put("devices", JSONArray()
        .put(JSONObject().put("id", Connect.id).put("name", "Here").put("kind", "phone"))
        .put(desk).put(phone).put(desk)))

    private fun owner(device: JSONObject, playing: Boolean = false) {
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", device)
            .put("track", "satellites").put("queue", JSONArray().put("satellites")).put("qi", 0)
            .put("playing", playing).put("volume", 0.5).put("pos", 3).put("dur", 200).put("at", Connect.clock())))
    }

    private fun create(id: String) = provider.onCreateSession(REQUEST_ID_NONE, provider.packageName, id, null)

    // Provide the callbacks normally delivered by system_server. Keep all route, session,
    // service and Connect code real, including the round trip of controller hints.
    @Implements(MediaRouter2::class)
    class Router {
        companion object {
            val instance: MediaRouter2 by lazy { Shadow.newInstanceOf(MediaRouter2::class.java) }
            @JvmStatic @Implementation fun getInstance(context: Context) = instance
        }
        val local: RoutingController = Shadow.newInstanceOf(RoutingController::class.java)
        val remote: RoutingController = Shadow.newInstanceOf(RoutingController::class.java)
        lateinit var transfers: MediaRouter2.TransferCallback
        lateinit var callback: MediaRouter2.RouteCallback
        lateinit var discovery: RouteDiscoveryPreference
        var hints: MediaRouter2.OnGetControllerHintsListener? = null
        var outputs = emptyList<MediaRoute2Info>()
        var choice: MediaRoute2Info? = null
        var request: Bundle? = null

        @Implementation fun getRoutes() = outputs
        @Implementation fun getSystemController() = local
        @Implementation fun registerTransferCallback(executor: Executor, cb: MediaRouter2.TransferCallback) { transfers = cb }
        @Implementation fun unregisterTransferCallback(cb: MediaRouter2.TransferCallback) {}
        @Implementation fun registerRouteCallback(executor: Executor, cb: MediaRouter2.RouteCallback, pref: RouteDiscoveryPreference) {
            callback = cb
            discovery = pref
        }
        @Implementation fun unregisterRouteCallback(cb: MediaRouter2.RouteCallback) {}
        @Implementation fun setOnGetControllerHintsListener(listener: MediaRouter2.OnGetControllerHintsListener?) { hints = listener }
        @Implementation fun transferTo(route: MediaRoute2Info) {
            choice = route
            request = hints?.onGetControllerHints(route)
        }
    }

    @Implements(RoutingController::class)
    class Controller {
        var released = false
        @Implementation fun release() { released = true }
    }

    @Config(shadows = [Router::class, Controller::class])
    @Test fun androidDiscoversTheOwnerAndChoosingTheSystemRouteBringsAPausedSongHome() {
        val router = Shadow.extract<Router>(Router.instance)
        val outputs = ConnectRouter(StillMusicApp.instance)
        Connect.onRouteChanged = outputs::refresh
        try {
            devices()
            assertTrue(MediaRoute2Info.FEATURE_LIVE_AUDIO in router.discovery.preferredFeatures)
            assertTrue(ConnectRouteProvider.FEATURE in router.discovery.preferredFeatures)
            assertFalse(router.discovery.shouldPerformActiveScan())
            owner(desk)
            assertTrue(router.discovery.shouldPerformActiveScan())
            assertNull(router.choice)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Connect.SWITCH_MS))
            assertFalse(router.discovery.shouldPerformActiveScan())
            outputs.onStart(ProcessLifecycleOwner.get())
            assertTrue(router.discovery.shouldPerformActiveScan())
            router.outputs = provider.routes
            router.callback.onRoutesUpdated(router.outputs)
            assertEquals("Space Station", router.choice!!.name)
            assertTrue(router.request!!.getBoolean(ConnectRouteProvider.MIRROR))
            provider.onCreateSession(REQUEST_ID_NONE, provider.packageName, router.choice!!.id, router.request)
            router.transfers.onTransfer(router.local, router.remote)
            assertFalse(router.discovery.shouldPerformActiveScan())
            assertEquals("Space Station", session!!.name)
            // A transfer can beat AudioDeviceCallback. The selected chip now
            // belongs to Android, with no second local route in our provider.
            val audio = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
            audio.setOutputDevices(listOf(headphones(name = "AirPods Pro")))
            router.transfers.onTransfer(router.remote, router.local)
            assertEquals("AirPods Pro", PhoneOutput.current.name)
            assertTrue(provider.routes.none { it.id == Connect.id || it.name == "AirPods Pro" })
            assertTrue(Shadow.extract<Controller>(router.remote).released)
            assertNull(Connect.remote)
            assertNull(session)
            assertEquals("satellites", here.state()!!.track)
            assertFalse(here.playing)
            Connect.drain()
            assertTrue(commands.isEmpty())
        } finally {
            Connect.detach(here)
            outputs.close()
        }
        assertTrue(provider.routes.isEmpty())
    }

    @Test fun onlyOtherPlayersAppearAndTheSelectedRouteFollowsTheOwnerEvenWhenPaused() {
        owner(desk) // The session often reaches the phone before the device list.
        assertEquals("Space Station", provider.routes.single().name)
        create("desk")
        devices()
        val routes = provider.routes
        assertEquals(listOf("desk", "other"), routes.map { it.id })
        assertEquals(MediaRoute2Info.TYPE_REMOTE_COMPUTER, routes.first().type)
        assertEquals(MediaRoute2Info.TYPE_REMOTE_SMARTPHONE, routes.last().type)
        assertEquals(MediaRoute2Info.CONNECTION_STATE_CONNECTED, routes.first().connectionState)
        assertEquals(provider.packageName, session!!.clientPackageName)
        assertEquals("Space Station", session!!.name)
        assertEquals(listOf("desk"), session!!.selectedRoutes)
        assertEquals(listOf("other"), session!!.transferableRoutes)
        assertEquals(8, session!!.volume)
        assertEquals(RemoteVolume.STEPS, session!!.volumeMax)
        owner(phone)
        assertEquals("Pixel", session!!.name)
        assertEquals(listOf("other"), session!!.selectedRoutes)
        Connect.lineLost()
        assertEquals("other", provider.routes.single().id)
        assertEquals("Pixel", session!!.name)
        Connect.hear("session", JSONObject())
        assertNull(session)
        assertTrue(provider.routes.isEmpty())
        Connect.drain()
        assertTrue(commands.isEmpty())
    }

    @Test fun systemPicksWaitForAClaimFromLocalToRemoteAndBetweenRemotes() {
        devices()
        here.queue = listOf("satellites")
        create("desk")
        Connect.drain()
        assertEquals("transfer", commands.single().getString("action"))
        assertEquals("desk", commands.single().getString("to"))
        assertEquals(0.0, commands.single().getDouble("value"), 0.0)
        assertNull(session)
        owner(desk, playing = true)
        assertEquals("Space Station", session!!.name)
        provider.onTransferToRoute(REQUEST_ID_NONE, session!!.id, "other")
        Connect.drain()
        assertEquals("transfer", commands.last().getString("action"))
        assertEquals("other", commands.last().getString("to"))
        assertEquals(1.0, commands.last().getDouble("value"), 0.0)
        assertEquals("Space Station", session!!.name)
        owner(phone, playing = true)
        assertEquals("Pixel", session!!.name)
        assertFalse(here.playing)
    }

    @Test fun staleMirrorsUnknownDevicesAndOtherPackagesCannotTransferPlayback() {
        devices()
        owner(phone)
        val hints = Bundle().apply { putBoolean(ConnectRouteProvider.MIRROR, true) }
        provider.onCreateSession(REQUEST_ID_NONE, provider.packageName, "desk", hints)
        provider.onCreateSession(REQUEST_ID_NONE, "another.app", "desk", null)
        create("gone")
        assertNull(session)
        assertFalse(provider.busy)
        Connect.drain()
        assertTrue(commands.isEmpty())
    }

    @Test fun anUnansweredSwitchDoesNotChangeTheSelectedOutput() {
        devices()
        owner(desk)
        create("desk")
        provider.onTransferToRoute(REQUEST_ID_NONE, session!!.id, "other")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Connect.SWITCH_MS))
        assertEquals("Space Station", session!!.name)
        provider.onReleaseSession(REQUEST_ID_NONE, session!!.id)
        assertFalse(provider.busy)
        assertEquals("desk", Connect.remote?.id)
        assertFalse(here.playing)
    }

    @Test fun onlyTheSelectedDeviceReceivesTheSystemSliderAndBothLevelsFollowIt() {
        devices()
        owner(desk)
        create("desk")
        provider.onSetRouteVolume(REQUEST_ID_NONE, "other", 1)
        assertEquals(8, session!!.volume)
        provider.onSetRouteVolume(REQUEST_ID_NONE, "desk", 4)
        assertEquals(4, session!!.volume)
        assertEquals(4, provider.routes.first().volume)
        shadowOf(Looper.getMainLooper()).idle()
        Connect.drain()
        assertEquals("volume", commands.single().getString("action"))
        assertEquals("desk", commands.single().getString("to"))
        assertEquals(0.25, commands.single().getDouble("value"), 0.0)
        provider.onSetSessionVolume(REQUEST_ID_NONE, session!!.id, 12)
        assertEquals(12, provider.routes.first().volume)
        assertEquals(12, session!!.volume)
    }
}
