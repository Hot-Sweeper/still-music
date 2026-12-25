package app.still.music

import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioDeviceInfo.*
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.session.PlaybackPendingIntentBuilder
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

internal fun headphones(type: Int = TYPE_BLUETOOTH_A2DP, name: String = "AirPods"): AudioDeviceInfo {
    val device = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
    // The builder gives every port id 0 and doesn't expose the product name.
    val port = ReflectionHelpers.getField<Any>(device, "mPort")
    ReflectionHelpers.setField(port, "mName", name)
    ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", type)
    return device
}

@RunWith(AndroidJUnit4::class)
class HeadphoneRoutingTest {
    private lateinit var controller: ServiceController<PlaybackService>
    private val service get() = controller.get()
    private val session get() = service.session!!
    private val audio get() = shadowOf(StillMusicApp.instance.getSystemService(AudioManager::class.java))
    private val desk = JSONObject().put("id", "desk-123").put("run", "main").put("name", "Space Station").put("kind", "computer")
    private val commands = CopyOnWriteArrayList<String>()
    private val reports = CopyOnWriteArrayList<JSONObject>()
    private var now = 1_800_000_000_000L

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Toasts.dismiss()
        Connect.clock = { now }
        Connect.netHook = { method, _, body ->
            if (method == "POST") commands += body.getString("action")
            if (method == "PUT") reports += body
            JSONObject().put("seq", reports.size + 10).put("at", now).put("now", now)
        }
        audio.setOutputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(TYPE_BUILTIN_SPEAKER).build()))
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        settle()
    }

    @After fun tearDown() {
        controller.destroy()
        settle()
        Connect.reset()
        Connect.clock = System::currentTimeMillis
        Connect.netHook = null
        Toasts.dismiss()
    }

    private fun desktop(playing: Boolean) {
        Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desk)))
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", desk).put("track", "satellites")
            .put("queue", JSONArray(listOf("night-drive", "satellites"))).put("qi", 1)
            .put("playing", playing).put("pos", 22.375).put("at", now).put("dur", 200)).put("now", now))
    }

    private fun settle(ms: Long = 0) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        Connect.drain()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun button(code: Int = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
        service.onStartCommand(Intent(Intent.ACTION_MEDIA_BUTTON)
            .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code)), 0, 1)
        settle(400)
    }

    private fun assertPlayingHere(output: String = "AirPods") {
        settle()
        assertTrue("Unexpected commands: $commands", commands.isEmpty())
        assertNull(Connect.remote)
        assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, session.player.deviceInfo.playbackType)
        assertTrue(service.cur!!.player.playWhenReady)
        assertEquals("satellites", session.player.currentMediaItem?.mediaId)
        assertEquals(22_375L, session.player.currentPosition)
        assertEquals(2, session.player.mediaItemCount)
        assertTrue(reports.any { it.optBoolean("claim") && it.optBoolean("playing") })
        assertEquals("Playing on $output", Toasts.shown?.text)
        assertEquals("Play on Space Station", Toasts.shown?.action)
    }

    @Test fun lockScreenPlayResumesThePausedQueueInAirPods() {
        desktop(false)
        audio.addOutputDevice(headphones(), true)
        session.player.play()
        assertPlayingHere()
        Toasts.act()
        settle()
        assertEquals(listOf("transfer"), commands)
    }

    @Test fun theLastShortSeekIsRespectedEvenWhenTheRestingDeckIsClose() {
        desktop(false)
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", 2).put("pos", 22.875)))
        audio.addOutputDevice(headphones(), true)
        session.player.play()
        settle()
        assertEquals(22_875L, session.player.currentPosition)
        assertTrue(service.cur!!.player.playWhenReady)
    }

    @Test fun noOtherSongStartsIfThePhoneCannotPlayTheRemoteSong() {
        desktop(false)
        // An unknown library ID can still stream from home. This preview has no source.
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("seq", 2).put("track", "yt:unavailable")
            .put("queue", JSONArray(listOf("night-drive", "yt:unavailable")))))
        assertNull(PlaybackService.resolve(service, PlaybackService.item("yt:unavailable")))
        audio.addOutputDevice(headphones(), true)
        session.player.play()
        settle()
        assertFalse(service.cur!!.player.playWhenReady)
        assertEquals("Space Station", Connect.remote?.name)
        assertTrue(commands.isEmpty())
        assertTrue(reports.none { it.optBoolean("claim") })
    }

    @Test fun headsetButtonResumesThePausedQueueOnLeAudio() {
        desktop(false)
        audio.addOutputDevice(headphones(TYPE_BLE_HEADSET), true)
        button()
        assertPlayingHere()
    }

    @Test fun appPlayResumesHereWithWiredHeadphones() {
        desktop(false)
        audio.addOutputDevice(headphones(TYPE_WIRED_HEADSET), true)
        Playback.toggle()
        assertPlayingHere("Headphones")
    }

    @Test fun aColdNotificationWaitsForTheOwnerAndUsesTheCurrentOutput() {
        session.player.play()
        audio.addOutputDevice(headphones(), true)
        desktop(false)
        assertPlayingHere()
    }

    @Test fun connectingOffersThePlayingQueueWithoutMovingItUntilTapped() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        settle()
        assertTrue(Connect.remotePlaying)
        assertTrue(commands.isEmpty())
        assertNull(Connect.handoff)
        assertEquals("AirPods connected", Toasts.shown?.text)
        assertEquals("Continue here", Toasts.shown?.action)
        Toasts.act()
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
        assertNull(Connect.handoff?.to)
    }

    @Test fun aFreshHeadsetToggleTakesThePlayingQueueInsteadOfPausing() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        settle()
        now += 59_000
        button()
        assertTrue("Unexpected commands: $commands", commands.isEmpty())
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
    }

    @Test fun theHeadsetKeyCanBeatTheDeviceCallback() {
        desktop(true)
        audio.addOutputDevice(headphones(), false)
        button(KeyEvent.KEYCODE_MEDIA_PLAY)
        assertTrue(commands.isEmpty())
        assertEquals(Handoff.State.Going, Connect.handoff?.state)
    }

    @Test fun aNewManualChoiceInvalidatesTheConnectionOffer() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        settle()
        val action = requireNotNull(Toasts.shown?.run)
        Connect.playOn(Connect.remote)
        action()
        assertNull(Connect.handoff)
        assertTrue(Connect.remotePlaying)
    }

    @Test fun aHearingAidResumesHereOnceTheExplicitChoiceExpires() {
        desktop(false)
        Connect.playOn(Connect.remote)
        audio.addOutputDevice(headphones(TYPE_HEARING_AID, ""), true)
        now += 300_000
        session.player.play()
        assertPlayingHere("Hearing aid")
    }

    @Test fun theNotificationToggleIsNotMistakenForAHeadsetGesture() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        val toggle = PlaybackPendingIntentBuilder.createMediaButtonIntent(
            service, Player.COMMAND_PLAY_PAUSE, Bundle.EMPTY, session.id, PlaybackService::class.java,
        )
        service.onStartCommand(toggle, 0, 1)
        settle(400)
        assertEquals(listOf("pause"), commands)
        assertNull(Connect.handoff)
        commands.clear()
        desktop(false)
        service.onStartCommand(toggle, 0, 2)
        settle(400)
        assertPlayingHere()
    }

    @Test fun aNormalPauseInTheFirstMinuteStillPausesTheComputer() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        session.player.pause()
        settle()
        assertEquals(listOf("pause"), commands)
        assertNull(Connect.handoff)
    }

    @Test fun aHeadsetToggleAfterAMinutePausesTheComputer() {
        desktop(true)
        audio.addOutputDevice(headphones(), true)
        settle()
        now += 60_001
        button()
        assertEquals(listOf("pause"), commands)
        assertNull(Connect.handoff)
    }

    @Test fun existingHeadphonesAreNotANewConnectionWhenTheServiceStarts() {
        controller.destroy()
        audio.addOutputDevice(headphones(), true)
        desktop(true)
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        settle()
        assertNull(Toasts.shown)
        button()
        assertEquals(listOf("pause"), commands)
    }

    @Test fun unpluggingInvalidatesTheOfferAndTheHeadsetShortcut() {
        desktop(true)
        val output = headphones()
        audio.addOutputDevice(output, true)
        settle()
        val action = requireNotNull(Toasts.shown?.run)
        audio.removeOutputDevice(output, true)
        settle()
        action()
        assertNull(Connect.handoff)
        button()
        assertEquals(listOf("pause"), commands)
    }

    @Test fun unpluggingWhileThePhoneBuffersCancelsTheHandoff() {
        desktop(true)
        val output = headphones()
        audio.addOutputDevice(output, true)
        settle()
        Toasts.act()
        audio.removeOutputDevice(output, true)
        settle()
        assertEquals(Handoff.State.Failed, Connect.handoff?.state)
        assertTrue(Connect.remotePlaying)
        assertFalse(service.cur!!.player.playWhenReady)
        assertFalse(service.cur!!.priming)
        assertEquals(1f, service.cur!!.player.volume, 0f)
        assertTrue(reports.none { it.optBoolean("claim") })
    }

    @Test fun removingHeadphonesPausesHereAndNeverTransfersBack() {
        desktop(false)
        val output = headphones(TYPE_WIRED_HEADSET)
        audio.addOutputDevice(output, true)
        session.player.play()
        assertPlayingHere("Headphones")
        audio.removeOutputDevice(output, true)
        service.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        settle()
        assertFalse(service.cur!!.player.playWhenReady)
        assertNull(Connect.remote)
        assertTrue(commands.isEmpty())
    }

    @Test fun theRecentComputerChoiceWins() {
        desktop(true)
        Connect.playOn(Connect.remote)
        audio.addOutputDevice(headphones(), true)
        settle()
        assertNull(Toasts.shown)
        button()
        desktop(false)
        now += 299_000
        session.player.play()
        settle()
        assertNull(Connect.handoff)
        assertEquals(listOf("pause", "play"), commands)
    }

    @Test fun theSpeakerStillControlsTheComputer() {
        desktop(false)
        session.player.play()
        settle()
        assertEquals(listOf("play"), commands)
        assertFalse(service.cur!!.player.playWhenReady)
    }
}
