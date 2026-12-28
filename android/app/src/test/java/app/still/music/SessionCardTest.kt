package app.still.music

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.security.MessageDigest

/** Still Music's player in another Still app (docs/session.md): what the session tells, its commands, and who may use them. */
@RunWith(AndroidJUnit4::class)
class SessionCardTest {
    private lateinit var controller: ServiceController<PlaybackService>
    private lateinit var service: PlaybackService
    private lateinit var c: MediaController
    private val lib get() = StillMusicApp.instance.library
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val told get() = service.session!!.sessionExtras

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) { idle(); if (ok()) return; Thread.sleep(25) }
        assertTrue(what, ok())
    }

    private fun play(vararg ids: String) {
        service.cur!!.player.setMediaItems(ids.map { PlaybackService.resolve(service, PlaybackService.item(it))!! })
        idle()
    }

    private fun ask(command: String, args: Bundle = Bundle.EMPTY): Int {
        val r = c.sendCustomCommand(SessionCommand(command, Bundle.EMPTY), args)
        until("$command answered") { r.isDone }
        idle()
        return r.get().resultCode
    }

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        ShuffleMemory.reset()
        lib.set(lib.now.copy(likes = listOf("satellites")))
        controller = Robolectric.buildService(PlaybackService::class.java).create()
        service = controller.get()
        idle()
        val future = MediaController.Builder(app, service.session!!.token).buildAsync()
        until("controller connects") { future.isDone }
        c = future.get()
    }

    @After fun tearDown() {
        c.release()
        controller.destroy()
        idle()
        Connect.reset()
        Connect.netHook = null
        ShuffleMemory.reset()
        PlayerShown.open = false
        Toasts.dismiss()
    }

    @Test fun theSessionTellsTheSongItsGemItsStarAndTheSongsEitherSide() {
        play("paper-moons", "satellites", "night-drive")
        assertEquals(SessionCard.VERSION, told.getInt("app.still.music.CONTRACT"))
        assertEquals("paper-moons", told.getString("app.still.music.SONG"))
        assertEquals(1, told.getInt("app.still.music.LIKE"))
        assertEquals(1, told.getInt("app.still.music.GOOSEBUMPS"))
        assertEquals(1, told.getInt("app.still.music.SHUFFLE"))
        assertEquals(1, told.getInt("app.still.music.REPEAT"))
        assertNull(told.getString("app.still.music.DEVICE"))
        assertNull(told.getBundle("previous"))
        assertEquals("satellites", told.getString("app.still.music.NEXT"))
        assertFalse(told.containsKey("app.still.music.PREVIOUS"))
        assertEquals(Sound.playerLight, told.getString("app.still.music.LIGHT"))
        assertEquals("satellites", told.getBundle("next")!!.getString("id"))
        assertEquals("its gem before it comes", 2, told.getBundle("next")!!.getInt("liked"))
        assertEquals("night-drive", told.getBundle("afterNext")!!.getString("id"))
        assertEquals(1, told.getBundle("afterNext")!!.getInt("liked"))
        assertEquals(lib.now.track("satellites")!!.title, told.getBundle("next")!!.getString("title"))
        service.cur!!.player.seekToNextMediaItem(); idle()
        assertEquals("satellites", told.getString("app.still.music.SONG"))
        assertEquals(2, told.getInt("app.still.music.LIKE"))
        assertEquals("paper-moons", told.getBundle("previous")!!.getString("id"))
        assertEquals("paper-moons", told.getString("app.still.music.PREVIOUS"))
        assertEquals("night-drive", told.getBundle("next")!!.getString("id"))
        // No address with home's token in anything told.
        val all = listOf(told, told.getBundle("next")!!, told.getBundle("previous")!!).flatMap { b -> b.keySet().mapNotNull(b::getString) }
        assertTrue(all.none { it.contains("t=") || it.startsWith("http") })
    }

    @Test fun itTellsWhetherNowPlayingIsOpenOnTheScreen() {
        play("paper-moons", "night-drive")
        assertEquals(0, told.getInt("app.still.music.OPEN", -1))
        PlayerShown.open = true; idle()
        assertEquals(1, told.getInt("app.still.music.OPEN", -1))
        PlayerShown.open = false; idle()
        assertEquals(0, told.getInt("app.still.music.OPEN", -1))
    }

    @Test fun theStarKeepsTheMomentAndTheAppsOwnStarShowsAtOnce() {
        play("paper-moons", "night-drive")
        service.cur!!.player.seekToNextMediaItem(); idle()
        assertEquals(SessionResult.RESULT_SUCCESS, ask(SessionCard.GOOSEBUMPS))
        assertTrue(ShuffleMemory.isOn(Shuffle.hitKey("paper-moons", "night-drive")))
        assertEquals(2, told.getInt("app.still.music.GOOSEBUMPS"))
        // Said twice it stays; taken back in the app it empties here too.
        ask(SessionCard.GOOSEBUMPS, Bundle().apply { putBoolean("on", true) })
        assertEquals(2, told.getInt("app.still.music.GOOSEBUMPS"))
        ShuffleMemory.toggle(ShuffleMemory.moment("night-drive", lib.now)!!); idle()
        assertEquals(1, told.getInt("app.still.music.GOOSEBUMPS"))
        // Switched off in Settings: no star, and none to press.
        ShuffleMemory.useButton(false); idle()
        assertFalse(told.getInt("app.still.music.GOOSEBUMPS") != 0)
        assertEquals(SessionResult.RESULT_ERROR_INVALID_STATE, ask(SessionCard.GOOSEBUMPS))
    }

    @Test fun aPressForASongThatIsGoneDoesNothing() {
        play("paper-moons", "night-drive")
        val old = Bundle().apply { putString("id", "night-drive") }
        assertEquals(SessionResult.RESULT_ERROR_INVALID_STATE, ask(SessionCard.GOOSEBUMPS, old))
        assertEquals(1, told.getInt("app.still.music.GOOSEBUMPS"))
        // The gem likes the very song the hand saw.
        assertEquals(SessionResult.RESULT_SUCCESS, ask(MediaControls.LIKE, old))
        assertFalse(lib.isLiked("paper-moons")); assertTrue(lib.isLiked("night-drive"))
        assertEquals(2, told.getBundle("next")!!.getInt("liked"))
        assertEquals(SessionResult.RESULT_ERROR_BAD_VALUE, ask(MediaControls.LIKE, Bundle().apply { putString("id", "missing") }))
        assertEquals(SessionResult.RESULT_SUCCESS, ask(MediaControls.LIKE, Bundle().apply { putString("id", "paper-moons"); putBoolean("onlyOn", true) }))
        assertTrue(lib.isLiked("paper-moons"))
        assertEquals(2, told.getInt("app.still.music.LIKE"))
        ask(MediaControls.LIKE, Bundle().apply { putBoolean("onlyOn", true) })
        assertTrue("a double tap never takes a like back", lib.isLiked("paper-moons"))
    }

    @Test fun shuffleRepeatAndTheSongBefore() {
        play("paper-moons", "satellites", "night-drive")
        val p = service.cur!!.player
        for ((mode, sign) in listOf(Player.REPEAT_MODE_ALL to 2, Player.REPEAT_MODE_ONE to 3, Player.REPEAT_MODE_OFF to 1)) {
            ask(SessionCard.REPEAT)
            assertEquals(mode, p.repeatMode)
            assertEquals(sign, told.getInt("app.still.music.REPEAT"))
        }
        p.seekTo(1, 90_000); idle()
        ask(SessionCard.PREVIOUS)
        assertEquals("the song before, also from the middle", "paper-moons", p.currentMediaItem!!.mediaId)
        ask(SessionCard.SHUFFLE)
        assertTrue(p.shuffleModeEnabled)
        assertEquals(2, told.getInt("app.still.music.SHUFFLE"))
        ask(SessionCard.SHUFFLE, Bundle().apply { putBoolean("on", false) })
        assertFalse(p.shuffleModeEnabled)
    }

    @Test fun whileAnotherDevicePlaysTheCardShowsAndWorksThatOne() {
        play("paper-moons", "night-drive")
        val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        Connect.netHook = { method, _, body -> if (method == "POST") sent += body; JSONObject().put("ok", true) }
        val desk = JSONObject().put("id", "desk-123").put("run", "run-123").put("kind", "computer").put("name", "Studio")
        Connect.hear("session", JSONObject().put("session", JSONObject().put("device", desk).put("track", "satellites")
            .put("playing", true).put("volume", .4).put("pos", 22).put("at", System.currentTimeMillis()).put("dur", 200)))
        Connect.hear("devices", JSONObject().put("devices", org.json.JSONArray().put(desk)))
        until("the card follows") { told.getString("app.still.music.DEVICE") == "Studio" }
        assertEquals("satellites", told.getString("app.still.music.SONG"))
        assertEquals(2, told.getInt("app.still.music.LIKE"))
        assertEquals(1, told.getInt("app.still.music.GOOSEBUMPS"))
        assertEquals(SessionResult.RESULT_SUCCESS, ask(SessionCard.PREVIOUS))
        Connect.drain()
        assertEquals("prev", sent.last().getString("action"))
        ask(SessionCard.GOOSEBUMPS)
        assertEquals(2, told.getInt("app.still.music.GOOSEBUMPS"))
    }

    private val callback get() = service.callback
    private fun stranger(pkg: String, uid: Int) = MediaSession.ControllerInfo.createTestOnlyControllerInfo(pkg, 1, uid, 1, 1, false, Bundle.EMPTY, true)

    @Test fun anyOtherAppGetsThePlayerAndTheGemOnly() {
        play("paper-moons", "night-drive")
        for (who in listOf("com.example.watch", "app.still.control")) {
            shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = who })
            shadowOf(app.packageManager).setPackagesForUid(10_555, who)
            val info = stranger(who, 10_555)
            val got = callback.onConnect(service.session!!, info)
            assertTrue(got.availableSessionCommands.contains(MediaControls.likeCommand))
            assertTrue(got.availablePlayerCommands.contains(Player.COMMAND_SEEK_TO_NEXT))
            for (x in SessionCard.sessionCommands) assertFalse("$who may not ${x.customAction}", got.availableSessionCommands.contains(x))
            assertEquals(SessionResult.RESULT_ERROR_NOT_SUPPORTED, callback.onCustomCommand(service.session!!, info, SessionCard.sessionCommands[0], Bundle.EMPTY).get().resultCode)
            assertEquals("only the song playing", SessionResult.RESULT_ERROR_INVALID_STATE,
                callback.onCustomCommand(service.session!!, info, MediaControls.likeCommand, Bundle().apply { putString("id", "night-drive") }).get().resultCode)
        }
        assertFalse(ShuffleMemory.isOn(Shuffle.hitKey(null, "paper-moons")))
    }

    @Test fun aNameAloneIsNotTrusted() {
        val cert = byteArrayOf(1, 2, 3, 4)
        val key = MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
        val pm = shadowOf(app.packageManager)
        val info = SigningInfo()
        shadowOf(info).setSignatures(arrayOf(Signature(cert)))
        pm.installPackage(PackageInfo().apply { packageName = "app.still.control"; signingInfo = info })
        pm.setPackagesForUid(10_777, "app.still.control")
        assertTrue(StillApps.trusted(app, "app.still.control", 10_777, mapOf("app.still.control" to key)))
        assertFalse("another uid", StillApps.trusted(app, "app.still.control", 10_778, mapOf("app.still.control" to key)))
        assertFalse("another key", StillApps.trusted(app, "app.still.control", 10_777))
        assertFalse("not on the list", StillApps.trusted(app, "app.still.control", 10_777, emptyMap()))
        assertTrue("this app", StillApps.trusted(app, app.packageName, android.os.Process.myUid()))
        assertFalse(StillApps.trusted(app, null, 10_777))
    }

    @Test fun theLargeCoverComesFromTheProviderForStillAppsOnly() {
        val t = lib.now.track("paper-moons")!!
        val px = 1500
        Covers.putFull(Covers.keyOf(t), android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap())
        play("paper-moons")
        val uri = android.net.Uri.parse(told.getString("app.still.music.ARTWORK"))
        assertEquals("content", uri.scheme)
        assertEquals(app.packageName + ".covers", uri.authority)
        val provider = Robolectric.buildContentProvider(CoverProvider::class.java).create(uri.authority!!).get()
        shadowOf(provider).setCallingPackage(app.packageName)
        val got = BitmapFactory.decodeStream(java.io.FileInputStream(provider.openFile(uri, "r").fileDescriptor))
        assertEquals("the big picture, not the session's 512 px", px, got.width)
        for (bad in listOf("song/missing", "file/x", "song/..", "")) try { provider.openFile(uri.buildUpon().path(bad).build(), "r"); fail(bad) } catch (_: java.io.FileNotFoundException) { }
        try { provider.openFile(uri, "w"); fail("written") } catch (_: java.io.FileNotFoundException) { }
        shadowOf(provider).setCallingPackage("com.example.watch")
        try { provider.openFile(uri, "r"); fail("a stranger read it") } catch (_: SecurityException) { }
    }
}
