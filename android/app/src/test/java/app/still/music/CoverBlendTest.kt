package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BackdropMath
import app.still.music.ui.Backdrops
import app.still.music.ui.samePlayerCover
import app.still.music.ui.StillMusicUi
import app.still.kit.StillTokens
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket

/** Inspect the actual pixels in the player, with the Compose clock stopped. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverBlendTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var lib: Library
    private lateinit var ui: Ui
    private val first = "night-drive"
    private val second = "paper-moons"
    private val half = StillTokens.segmentSlideMs / 2L
    private val dir = System.getProperty("still.shots")
    private val studio = JSONObject().put("id", "desk-1234").put("name", "Studio").put("kind", "computer")

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Connect.reset()
        Backdrops.clear()
        Sound.useCoverBehind(true)
    }

    @After fun reset() { Connect.reset() }

    private fun show(deck: Deck, open: Boolean = true, theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        if (open) rule.runOnIdle { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.mainClock.advanceTimeBy(1600)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    private fun session(track: String, seq: Int) {
        val now = System.currentTimeMillis()
        val s = JSONObject().put("v", 1).put("device", studio).put("track", track).put("seq", seq)
            .put("queue", JSONArray(listOf(first, second))).put("qi", if (track == first) 0 else 1)
            .put("playing", true).put("pos", 22).put("dur", Fixtures.t(track).duration).put("at", now)
            .put("ctx", JSONObject().put("name", "Road trip"))
        Connect.hear("session", JSONObject().put("session", s).put("now", now))
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun pixel(at: Offset): Int = rule.onRoot().captureToImage().asAndroidBitmap().getPixel(at.x.toInt(), at.y.toInt())
    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/cover-blend-$name.png")

    private fun nextFrame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun assertBlend(old: Int, middle: Int, new: Int, alpha: Float = StillTokens.easeOut.transform(0.5f)) {
        assertTrue("blue to orange", Color.blue(old) > Color.red(old) && Color.red(new) > Color.blue(new))
        for (shift in listOf(16, 8, 0)) {
            fun channel(pixel: Int) = pixel shr shift and 255
            val want = channel(old) * (1f - alpha) + channel(new) * alpha
            assertEquals("Both covers contribute at half time ($old, $middle, $new)", want, channel(middle).toFloat(), 15f)
        }
    }

    @Test fun desktopSessionBlendsBothCoversAndTheirLight() {
        Connect.hear("devices", JSONObject().put("devices", JSONArray().put(studio)))
        session(first, 1)
        show(Playback)
        assertEquals("Studio", Playback.playingOn?.name)
        rule.waitUntil(5000) { Backdrops.get(first) != null && Backdrops.get(second) != null }
        rule.mainClock.advanceTimeBy(800)
        val rect = bounds("big:$first")
        val light = Offset(rect.center.x, rect.top - 10 * rule.density.density)
        val before = pixel(rect.center)
        val glow = pixel(light)
        shot("remote-before")
        rule.runOnUiThread { session(second, 2) }
        nextFrame()
        assertEquals(second, Playback.currentId)
        assertEquals(before, pixel(rect.center))
        nextFrame()
        // The separate light transition starts in draw. Draw this frame before
        // advancing the clock, as a phone would between frames.
        pixel(light)
        rule.mainClock.advanceTimeBy(half)
        val middle = pixel(rect.center)
        shot("remote-half")
        rule.mainClock.advanceTimeBy(80)
        val glowMiddle = pixel(light)
        rule.mainClock.advanceTimeBy(BackdropMath.FADE_MS.toLong())
        shot("remote-after")
        assertBlend(before, middle, pixel(rect.center))
        assertBlend(glow, glowMiddle, pixel(light), StillTokens.ease.transform((half + 80f) / BackdropMath.FADE_MS))
    }

    @Test fun pillBlendsWhenTheNextButtonChangesTheSong() {
        val deck = FakeDeck().apply { play(listOf(first, second), 0, "Road trip") }
        show(deck, open = false, theme = "light")
        val at = bounds("miniCover:$first").center
        val before = pixel(at)
        rule.runOnUiThread { deck.next() }
        nextFrame()
        nextFrame()
        rule.mainClock.advanceTimeBy(half)
        val middle = pixel(at)
        shot("pill-half")
        rule.mainClock.advanceTimeBy(StillTokens.sheetEnterMs.toLong())
        assertBlend(before, middle, pixel(at))
    }

    @Test fun changingDevicesKeepsTheSongAndPickingOutsideTheQueueBlends() {
        val deck = FakeDeck().apply { play(listOf(first), 0, "Road trip") }
        show(deck)
        val at = bounds("big:$first").center
        val before = pixel(at)
        rule.runOnUiThread { deck.playOn(Device("desk", "Studio", "computer")) }
        nextFrame()
        rule.mainClock.advanceTimeBy(half)
        assertEquals(before, pixel(at))
        rule.runOnUiThread { deck.play(listOf(second), 0, "Road trip") }
        nextFrame()
        assertEquals(before, pixel(at))
        nextFrame()
        rule.mainClock.advanceTimeBy(half)
        val middle = pixel(at)
        rule.mainClock.advanceTimeBy(StillTokens.sheetEnterMs.toLong())
        assertBlend(before, middle, pixel(at))
    }

    @Test fun swipeBringsInOnlyTheNeighbourEvenWhenThePlayerAnswersLate() {
        val deck = FakeDeck().apply { play(listOf(first, second), 0, "Road trip"); lag = true }
        show(deck, theme = "dark")
        val rect = bounds("big:$first")
        rule.onRoot().performTouchInput {
            down(rect.center)
            repeat(10) { moveBy(Offset(-rect.width * 0.045f, 0f), 16) }
            advanceEventTime(150)
            up()
        }
        rule.mainClock.advanceTimeBy(48)
        assertTrue("the incoming cover is still sliding", bounds("big:$second").center.x > rect.center.x + 10)
        shot("swipe")
        // Once the orange cover reaches the centre, none of the blue picture can come
        // back over it, including on the frame the strip rebases and the player catches up.
        rule.mainClock.advanceTimeBy(96)
        repeat(15) {
            if (it == 10) rule.runOnUiThread { deck.catchUp() }
            rule.mainClock.advanceTimeBy(64)
            val color = pixel(rect.center)
            assertTrue("blue returned at step $it", Color.red(color) > Color.blue(color) + 60)
        }
        assertEquals(second, deck.currentId)
    }

    private fun preview(id: String, art: String) = Track(JSONObject().put("id", id).put("title", id).put("art", art))

    @Test fun aColdCoverWaitsForTheDecodedPictureBeforeStartingTheClock() {
        val deck = FakeDeck().apply { currentId = first }
        show(deck)
        val at = bounds("big:$first").center
        val before = pixel(at)
        val bytes = ByteArrayOutputStream().apply {
            Covers.cached(second, 1080)!!.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        // The small picture (also used by the light) is warm, but the player's request
        // is held open for longer than a whole blend.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val song = preview("yt:cold", "http://127.0.0.1:${server.localPort}/art")
            for (px in listOf(160, 400)) Covers.put(song.id, px, Covers.cached(second, px)!!)
            rule.runOnUiThread {
                lib.set(lib.now.copy(tracks = lib.now.tracks + song))
                deck.currentId = song.id
            }
            rule.mainClock.advanceTimeBy(500)
            assertEquals(before, pixel(at))
            server.accept().use { socket ->
                socket.soTimeout = 5000
                val request = socket.getInputStream().bufferedReader()
                while (!request.readLine().isNullOrEmpty()) { }
                val out = socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
            }
            rule.waitUntil(5000) { Covers.cached(song.id, 1080) != null }
            nextFrame()
            nextFrame()
            rule.mainClock.advanceTimeBy(half)
            val middle = pixel(at)
            rule.mainClock.advanceTimeBy(StillTokens.sheetEnterMs.toLong())
            assertBlend(before, middle, pixel(at))
        }
    }

    @Test fun theAlbumAndLeadCreditIdentifyRealArtworkOnly() {
        fun song(artist: String, album: String = "  COASTLINE ", art: Boolean = true) =
            Track(JSONObject().put("id", "other").put("artist", artist).put("album", album).put("hasCover", art))
        val original = Fixtures.t(first)
        for (guest in listOf(", Guest", " & Guest", " Feat. Guest", " ft Guest")) {
            assertTrue(samePlayerCover(original, song("neon harbor$guest")))
        }
        assertTrue(!samePlayerCover(original, song("Neon Harbor", art = false)))
        assertTrue(!samePlayerCover(original, song("Neon Harbor", album = "")))
        assertTrue(!samePlayerCover(original, song("Neon Harbor with Guest")))
        assertTrue(!samePlayerCover(original, song("Other artist")))
    }

    @Test fun anotherSongOnTheAlbumKeepsTheSleeveStill() {
        val deck = FakeDeck().apply { currentId = first }
        show(deck)
        val at = bounds("big:$first").center
        rule.runOnUiThread { deck.currentId = "low-tide" }
        nextFrame()
        nextFrame()
        val changed = pixel(at)
        rule.mainClock.advanceTimeBy(500)
        assertEquals(pixel(at), changed)
    }

    @Test fun anotherIdWithTheSameCoverAddressSkipsTheFade() {
        val a = preview("yt:first", "file:/same-cover")
        val b = preview("yt:second", a.art!!)
        lib.set(lib.now.copy(tracks = lib.now.tracks + listOf(a, b)))
        // Distinct pixels under the two cache keys make an accidental fade visible.
        for (px in listOf(160, 400, 1080)) {
            Covers.put(a.id, px, Covers.cached(first, px)!!)
            Covers.put(b.id, px, Covers.cached(second, px)!!)
        }
        val deck = FakeDeck().apply { currentId = a.id }
        show(deck)
        val at = bounds("big:${a.id}").center
        rule.runOnUiThread { deck.currentId = b.id }
        nextFrame()
        nextFrame()
        val changed = pixel(at)
        rule.mainClock.advanceTimeBy(500)
        assertTrue("expected orange: $changed, final ${pixel(at)}", Color.red(changed) > Color.blue(changed))
        assertEquals(pixel(at), changed)
    }

    @Test fun reducedMotionShowsTheDecodedPictureAtOnce() {
        Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val deck = FakeDeck().apply { play(listOf(first, second), 0, "Road trip") }
        show(deck)
        val at = bounds("big:$first").center
        rule.runOnUiThread { deck.next() }
        nextFrame()
        nextFrame()
        val changed = pixel(at)
        rule.mainClock.advanceTimeBy(500)
        assertTrue("expected orange: $changed, final ${pixel(at)}", Color.red(changed) > Color.blue(changed))
        assertEquals(pixel(at), changed)
    }
}
