package app.still.music

import android.graphics.BitmapFactory
import android.os.Looper
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Player
import androidx.media3.common.MediaItem
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** What the system's media player gets: the picture of a song with only a drawn cover, and the heart. */
@RunWith(AndroidJUnit4::class)
class MediaControlsTest {
    private lateinit var controller: ServiceController<PlaybackService>
    private lateinit var service: PlaybackService
    private val lib get() = StillMusicApp.instance.library

    /** A song without any artwork: only the picture the app draws from its sound. */
    private val drawn = Track(JSONObject(Fixtures.t("night-drive").raw.toString()).put("id", "drawn-one").put("title", "Drawn One").put("hasCover", false).put("file", "drawn-one.opus"))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) { idle(); if (ok()) return; Thread.sleep(25) }
        idle()
        assertTrue(what, ok())
    }

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        lib.set(lib.now.copy(tracks = lib.now.tracks + drawn, likes = listOf("satellites")))
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        service = controller.get()
        idle()
    }

    @After fun tearDown() {
        controller.destroy()
        idle()
        Connect.reset()
        Connect.netHook = null
    }

    private fun desktop(playing: Boolean, volume: Double = 0.4) {
        val desk = JSONObject().put("id", "desk-123").put("run", "run-123").put("kind", "computer").put("name", "Studio")
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", desk).put("track", "satellites")
            .put("playing", playing).put("volume", volume).put("pos", 22).put("at", System.currentTimeMillis()).put("dur", 200)))
        Connect.hear("devices", JSONObject().put("devices", org.json.JSONArray().put(desk)))
    }

    private val commands = mutableListOf<JSONObject>()

    private fun listen() {
        Connect.netHook = { method, _, body ->
            if (method == "POST") commands += body
            JSONObject().put("ok", true)
        }
    }

    @Test fun movingALocalRowAfterAnInsertionStillMovesTheHeldSong() {
        listen()
        val p = service.cur!!.player
        fun item(id: String) = PlaybackService.resolve(service, PlaybackService.item(id))!!
        p.setMediaItems(listOf("night-drive", "paper-moons", "satellites", "blue-hour").map(::item), 0, 12_000)
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), service.session!!.token).buildAsync()
        until("controller connects") { future.isDone }
        val controller = future.get()
        Playback.bind(controller)
        try {
            until("controller has the queue") { Playback.upNext.size == 3 }
            val held = Playback.upNext.last()
            p.addMediaItem(1, item("low-tide"))
            until("a song is inserted during the drag") { Playback.upNext.size == 4 }
            Playback.moveAfter(held, null, -2)
            until("the move reaches the service") { p.getMediaItemAt(1).mediaId != "low-tide" }
            assertEquals("blue-hour", p.getMediaItemAt(1).mediaId)
            assertEquals("night-drive", p.currentMediaItem!!.mediaId)
            assertEquals(12_000, p.currentPosition)
            assertFalse(p.playWhenReady)
            assertTrue(commands.isEmpty())
        } finally { controller.release() }
    }

    @Test fun playOnThisPhoneStartsThePendingSongDespiteAnOldDesktopReport() = checkLocalSelection("manual")
    @Test fun anOldHomeStartsTheSelectionHereImmediately() = checkLocalSelection("400")
    @Test fun anUnconfirmedSelectionPlaysHereAfterTheDeadline() = checkLocalSelection("timeout")
    @Test fun anUnplayableSelectionStartsHereOnRejection() = checkLocalSelection("failed")

    private fun checkLocalSelection(reason: String) {
        listen()
        desktop(true)
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), service.session!!.token).buildAsync()
        until("controller connects") { future.isDone }
        val controller = future.get()
        Playback.bind(controller)
        try {
            val reports = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
            Connect.netHook = { method, _, body ->
                if (method == "POST") {
                    commands += body
                    if (reason == "400" && body.optString("action") == "load") throw HomeError(400, "old home")
                } else if (method == "PUT") reports += body
                JSONObject().put("seq", 10)
            }
            Playback.play(listOf("paper-moons", "night-drive"), 1, "Home")
            Connect.drain()
            assertEquals("load", commands.single().getString("action"))
            assertFalse(service.cur!!.player.playWhenReady)
            when (reason) {
                "manual" -> {
                    Playback.playOn(null)
                    desktop(true) // old owner reports while Media3 is switching back
                }
                "timeout" -> {
                    desktop(true, 0.6)
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2499))
                    assertFalse(service.cur!!.player.playWhenReady)
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1))
                }
                "failed" -> Connect.hear("patch", JSONObject().put("patch", JSONObject()
                    .put("loadId", commands.single().getString("loadId")).put("playing", false)))
            }
            until("new song starts") { service.cur!!.player.currentMediaItem?.mediaId == "night-drive" && service.cur!!.player.playWhenReady }
            until("new song claimed") { reports.any { it.optBoolean("claim") && it.optString("track") == "night-drive" } }
            assertEquals(null, Connect.remote)
            assertEquals(listOf("load"), commands.map { it.optString("action") })
            if (reason != "manual") assertEquals(StillMusicApp.text(R.string.playing_on_phone), Toasts.shown?.text)
        } finally {
            service.cur!!.player.pause()
            service.cur!!.player.clearMediaItems()
            idle()
            controller.release()
            Toasts.dismiss()
        }
    }

    @Test fun aLoadOnTheOwningPhoneReportsTheSelectionOnlyWhenPlaying() {
        val reports = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        Connect.netHook = { _, _, body -> reports += body; JSONObject().put("seq", reports.size) }
        Connect.hear("session", JSONObject())
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), service.session!!.token).buildAsync()
        until("controller connects") { future.isDone }
        val controller = future.get()
        Playback.bind(controller)
        try {
            Connect.hear("command", JSONObject().put("action", "load").put("loadId", "remote-pick")
                .put("queue", org.json.JSONArray().put("night-drive")).put("qi", 0).put("play", true)
                .put("ctx", JSONObject().put("name", "Radio")).put("shuffle", false))
            until("selection loaded") { service.cur!!.player.currentMediaItem?.mediaId == "night-drive" && service.cur!!.player.playWhenReady }
            Connect.drain()
            assertFalse(reports.any { it.has("loadId") })
            Connect.playing(true) // ExoPlayer's first isPlaying callback
            Connect.report(force = true)
            Connect.drain()
            val receipt = reports.single { it.has("loadId") }
            assertEquals("remote-pick", receipt.getString("loadId"))
            assertEquals("night-drive", receipt.getString("track"))
            assertEquals("Radio", receipt.getJSONObject("ctx").getString("name"))
            assertTrue(receipt.getBoolean("playing"))
            assertFalse(receipt.optBoolean("claim"))
        } finally {
            service.cur!!.player.pause()
            service.cur!!.player.clearMediaItems()
            idle()
            controller.release()
        }
    }

    @Test fun notificationPauseThroughDeepSleepDoesNotTeachASkip() = pauseThroughSleep(fromConnect = false)
    @Test fun connectPauseThroughDeepSleepDoesNotTeachASkip() = pauseThroughSleep(fromConnect = true)

    private fun pauseThroughSleep(fromConnect: Boolean) {
        listen()
        Connect.markReady()
        Home.hook = { _, _, _ -> throw HomeError(404, "offline") }
        Recommendations.configure(on = true, home = true)
        val session = service.session!!
        val player = session.player
        val song = "paper-moons"
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), session.token).buildAsync()
        until("controller connects") { future.isDone }
        val controls = future.get()
        try {
            player.setMediaItems(listOf(song, "night-drive").map { PlaybackService.resolve(service, PlaybackService.item(it))!! })
            player.play()
            until("notification can pause") { controls.playWhenReady && controls.hasNextMediaItem() }
            ShadowSystemClock.advanceBy(Duration.ofSeconds(8))
            Profile.at(song, 8_000)
            assertEquals(8.0, Profile.meter.heardNow(song, 8_000), 0.0)
            val skips = Stats.taste(song, false).skips
            if (fromConnect) Connect.hear("command", JSONObject().put("action", "pause"))
            else controls.pause()
            until("the local deck paused") { !service.cur!!.player.playWhenReady }
            ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(3))
            controls.seekToNextMediaItem()
            until("notification selected the next song") { Profile.meter.id == "night-drive" }
            assertEquals(skips, Stats.taste(song, false).skips)
            assertTrue(Profile.core.events().none { it.id == song })
            assertFalse(song in Stats.avoidIds())
        } finally {
            controls.release()
            Recommendations.configure(on = false)
            Fixtures.awaitProfileIdle()
            Home.hook = null
        }
    }

    @Test fun sessionPlayPauseAndSkipsControlOnlyTheComputer() {
        listen()
        desktop(true)
        val session = service.session!!
        val p = session.player
        assertEquals("satellites", p.currentMediaItem?.mediaId)
        assertTrue(p.isPlaying)
        p.pause()
        desktop(false)
        p.play()
        p.seekToNext()
        p.seekToPreviousMediaItem()
        p.seekTo(5000)
        Connect.drain()
        assertEquals(listOf("pause", "play", "next", "prev", "seek"), commands.map { it.getString("action") })
        assertTrue(commands.all { it.getString("to") == "desk-123" && it.getString("run") == "run-123" })
        assertFalse(service.cur!!.player.playWhenReady)
        Connect.hear("session", JSONObject())
        assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, session.player.deviceInfo.playbackType)
    }

    @Test fun anAlreadyConnectedMediaControllerChangesRoutesAndResumesThere() {
        listen()
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), service.session!!.token).buildAsync()
        until("controller connects") { future.isDone }
        val controller = future.get()
        try {
            desktop(false)
            until("remote route") { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE }
            assertEquals(ConnectRouteProvider.SESSION, controller.deviceInfo.routingControllerId)
            assertEquals(6, controller.deviceVolume) // 40 % on the 16-step panel
            controller.play()
            until("the desktop receives play") { Connect.drain(); commands.any { it.optString("action") == "play" } }
            assertFalse(service.cur!!.player.playWhenReady)
            Connect.hear("session", JSONObject())
            until("local route") { controller.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_LOCAL }
            assertEquals(null, controller.deviceInfo.routingControllerId)
            assertTrue(controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        } finally { controller.release() }
    }

    @Test fun anOlderHomeReturnsTheRockerToTheMusicStreamWithoutRetrying() {
        Connect.netHook = { _, _, body -> commands += body; throw HomeError(400, "old home") }
        desktop(false)
        val audio = service.getSystemService(android.media.AudioManager::class.java)
        val music = android.media.AudioManager.STREAM_MUSIC
        audio.setStreamVolume(music, 3, 0)
        val p = service.session!!.player
        p.increaseDeviceVolume(0)
        idle()
        Connect.drain()
        idle()
        assertTrue(RemoteVolume.unsupported)
        assertEquals(4, audio.getStreamVolume(music))
        assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, p.deviceInfo.playbackType)
        RemoteVolume.adjust(-1)
        idle()
        Connect.drain()
        assertEquals(3, audio.getStreamVolume(music))
        assertEquals(1, commands.size)
        assertEquals(null, RemoteVolume.hint)
        assertEquals(null, Toasts.shown)
        assertFalse(service.cur!!.player.playWhenReady)
    }

    @Test fun aVolumeDownWithoutAReportUsesARelativeStep() {
        listen()
        desktop(false)
        Connect.hear("patch", JSONObject().put("patch", JSONObject().put("volume", JSONObject.NULL)))
        service.session!!.player.decreaseDeviceVolume(0)
        idle()
        Connect.drain()
        assertEquals(-0.06, commands.single().getDouble("step"), 0.0001)
        assertFalse(commands.single().has("value"))
    }

    @Test fun coldSessionPlayWaitsForTheFirstWordFromHome() {
        listen()
        service.session!!.player.play()
        assertFalse(service.cur!!.player.playWhenReady)
        desktop(false)
        idle()
        Connect.drain()
        assertEquals("play", commands.single().getString("action"))
        assertFalse(service.cur!!.player.playWhenReady)
    }

    @Test fun remoteSessionVolumeFollowsReportsAndCoalescesTheRocker() {
        listen()
        desktop(false)
        val p = service.session!!.player
        assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, p.deviceInfo.playbackType)
        assertEquals(RemoteVolume.STEPS, p.deviceInfo.maxVolume)
        assertTrue(p.isCommandAvailable(Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS))
        assertTrue(p.isCommandAvailable(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
        assertEquals(6, p.deviceVolume)
        p.increaseDeviceVolume(0)
        idle()
        Connect.drain()
        idle()
        assertEquals(7, p.deviceVolume)
        p.increaseDeviceVolume(0)
        p.increaseDeviceVolume(0)
        desktop(false, 0.44)
        assertEquals(9, p.deviceVolume)
        assertEquals(1, commands.size)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(110))
        Connect.drain()
        idle()
        assertEquals(listOf(0.44, 0.56), commands.map { it.getDouble("value") })
        assertTrue(commands.all { it.getString("action") == "volume" && it.getString("run") == "run-123" })
        desktop(false, 0.56)
        desktop(false, 0.31)
        assertEquals(5, p.deviceVolume)
        p.setDeviceVolume(RemoteVolume.STEPS, 0)
        Connect.hear("session", JSONObject())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(150))
        Connect.drain()
        assertEquals(2, commands.size)
        assertEquals(null, RemoteVolume.hint)
    }

    private fun play(id: String) {
        val p = service.session!!.player
        // Songs are mirrored on this phone: a local file stands in for the stream.
        p.setMediaItem(MediaItem.Builder().setMediaId(id).setUri("file:///nonexistent/$id.opus").build())
        idle()
    }

    @Test fun aSongWithOnlyADrawnCoverGetsItsPictureInTheSession() {
        assertFalse(MediaArt.real(drawn))
        // Resolved the way the queue resolves it, the picture is made and put into the session's item.
        val p = service.session!!.player
        p.setMediaItem(PlaybackService.resolve(service, PlaybackService.item("drawn-one"))!!)
        idle()
        assertEquals(null, p.currentMediaItem!!.mediaMetadata.artworkData)
        service.refreshArt()
        until("artwork arrives") { p.currentMediaItem?.mediaMetadata?.artworkData != null }
        val data = p.currentMediaItem!!.mediaMetadata.artworkData!!
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size)
        assertNotNull(bmp)
        assertTrue(maxOf(bmp.width, bmp.height) <= 512)
        assertEquals(null, p.currentMediaItem!!.mediaMetadata.artworkUri)
        assertEquals("drawn-one", p.currentMediaItem!!.mediaId)
        // Resolving it again (a restart, a next song) carries the picture from the start.
        val again = PlaybackService.resolve(service, PlaybackService.item("drawn-one"))!!
        assertNotNull(again.mediaMetadata.artworkData)
    }

    @Test fun aRealCoverStaysAnAddressAndNeedsNoBytes() {
        assertTrue(MediaArt.real(Fixtures.t("night-drive")))
        val item = PlaybackService.resolve(service, PlaybackService.item("night-drive"))!!
        assertEquals(null, item.mediaMetadata.artworkData)
        assertNotNull(item.mediaMetadata.artworkUri)
    }

    /**
     * The session is read outside the app: the lock screen, Bluetooth, watches, any app allowed to read media
     * sessions. Home's cover goes there without its address, so the device token stays in the app.
     */
    @Test fun homesCoverReachesTheSessionWithoutTheToken() {
        Sync.pretend("Ares", 1284, key = "secret-device-token")
        val t = Fixtures.t("night-drive")
        // The cover comes from home, with the token in its address.
        assertTrue(Covers.sourceOf(t)!!.contains("secret-device-token"))
        val item = PlaybackService.resolve(service, PlaybackService.item("night-drive"))!!
        val art = item.mediaMetadata.artworkUri!!
        assertFalse(art.toString(), art.toString().contains("secret-device-token"))
        assertEquals(MediaArt.SCHEME, art.scheme)
        // Only the app's own loader turns it back into home's address.
        assertEquals(Covers.sourceOf(t), MediaArt.source(art).toString())
        // Media3 copies artworkUri into the platform session as it is (ART_URI, ALBUM_ART_URI, DISPLAY_ICON_URI).
        // Playing, the item the session holds carries no token either.
        service.session!!.player.setMediaItem(item)
        idle()
        assertFalse(service.session!!.player.mediaMetadata.artworkUri.toString().contains("secret-device-token"))
    }

    /** the lock screen showed the computer's song with a grey square. Its cover travels like the phone's own. */
    @Test fun theSongOnTheComputerCarriesItsCoverToTheLockScreen() {
        listen()
        desktop(true)
        val p = service.session!!.player
        assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, p.deviceInfo.playbackType)
        assertTrue(MediaArt.real(Fixtures.t("satellites")))
        assertNotNull(p.currentMediaItem!!.mediaMetadata.artworkUri)
        // A song with only a drawn cover: the picture is made once, then the remote item carries its bytes.
        val desk = JSONObject().put("id", "desk-123").put("run", "run-123").put("kind", "computer").put("name", "Studio")
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", desk).put("track", "drawn-one")
            .put("playing", true).put("volume", 0.4).put("pos", 3).put("at", System.currentTimeMillis()).put("dur", 200)))
        idle()
        assertEquals("drawn-one", p.currentMediaItem!!.mediaId)
        until("drawn artwork arrives") { p.currentMediaItem?.mediaMetadata?.artworkData != null }
        val data = p.currentMediaItem!!.mediaMetadata.artworkData!!
        assertNotNull(BitmapFactory.decodeByteArray(data, 0, data.size))
    }

    private fun heart() = service.session!!.mediaButtonPreferences.single()

    @Test fun theHeartFollowsTheSongAndItsLike() {
        // Liked song: filled heart, offers to remove.
        service.session!!.player.setMediaItem(PlaybackService.resolve(service, PlaybackService.item("satellites"))!!)
        idle()
        assertEquals(R.drawable.ic_gem_filled, heart().iconResId)
        assertEquals(CommandButton.ICON_HEART_FILLED, heart().icon)
        assertEquals(MediaControls.LIKE, heart().sessionCommand!!.customAction)
        assertEquals(StillMusicApp.text(R.string.unlike), heart().displayName.toString())
        // Another song, not liked: an outline.
        service.session!!.player.setMediaItem(PlaybackService.resolve(service, PlaybackService.item("paper-moons"))!!)
        idle()
        assertEquals(R.drawable.ic_gem, heart().iconResId)
        assertEquals(CommandButton.ICON_HEART_UNFILLED, heart().icon)
        assertEquals(StillMusicApp.text(R.string.like), heart().displayName.toString())
    }

    @Test fun likingInTheAppChangesTheHeart() {
        service.session!!.player.setMediaItem(PlaybackService.resolve(service, PlaybackService.item("paper-moons"))!!)
        idle()
        assertEquals(R.drawable.ic_gem, heart().iconResId)
        lib.toggleLike("paper-moons") // the Now Playing heart's path, or a sync, both end in the library
        idle()
        assertEquals(R.drawable.ic_gem_filled, heart().iconResId)
        lib.toggleLike("paper-moons")
        idle()
        assertEquals(R.drawable.ic_gem, heart().iconResId)
    }

    @Test fun theHeartCommandTogglesTheLikeAndPreviousNextStayAvailable() {
        val s = service.session!!
        s.player.setMediaItems(listOf("paper-moons", "night-drive").map { PlaybackService.resolve(service, PlaybackService.item(it))!! })
        idle()
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), s.token).buildAsync()
        until("controller connects") { future.isDone }
        val c = future.get()
        assertTrue(c.availableSessionCommands.contains(MediaControls.likeCommand))
        // The controller sees the same button.
        until("controller gets the heart") { c.mediaButtonPreferences.size == 1 }
        assertEquals(R.drawable.ic_gem, c.mediaButtonPreferences[0].iconResId)
        assertFalse(lib.isLiked("paper-moons"))
        val r = c.sendCustomCommand(MediaControls.likeCommand, android.os.Bundle.EMPTY)
        until("command answered") { r.isDone }
        assertEquals(SessionResult.RESULT_SUCCESS, r.get().resultCode)
        assertTrue(lib.isLiked("paper-moons"))
        assertEquals("paper-moons", lib.now.likes.first())
        assertEquals(R.drawable.ic_gem_filled, heart().iconResId)
        until("controller sees it") { c.mediaButtonPreferences.firstOrNull()?.iconResId == R.drawable.ic_gem_filled }
        // Again: unliked.
        until("second") { c.sendCustomCommand(MediaControls.likeCommand, android.os.Bundle.EMPTY).also { idle() }.isDone }
        assertFalse(lib.isLiked("paper-moons"))
        // Previous and next are still the player's own.
        assertTrue(c.isCommandAvailable(androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(c.isCommandAvailable(androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS))
        c.seekToNextMediaItem(); idle()
        until("next") { s.player.currentMediaItem?.mediaId == "night-drive" }
        c.release()
    }
}
