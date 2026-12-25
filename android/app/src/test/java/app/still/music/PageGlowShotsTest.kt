package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.still.music.ui.TestInsets
import org.junit.Assert.assertTrue
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Backdrops
import app.still.music.ui.GlowStyle
import app.still.music.ui.Page
import app.still.music.ui.PageGlows
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/**
 * The page light (PageGlow.kt) as pictures for a person to look at: a playlist whose header is four busy,
 * colourful covers two by two, an album with one cover, in OLED, dark and light, a page sliding in over
 * another, scrolled, under a status bar, a row swiped, the lights it was chosen from, and Now Playing beside
 * them to compare the two lights. A few of them also hold what must be true (no light off its page, clear rows). STILL_MUSIC_GLOW_COVERS may name a folder
 * with 1.png to 4.png to use real covers instead of the painted ones.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PageGlowShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private var base = 0
    private val dp get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density

    /** The playlist's mosaic, in order (Fixtures' Road trip: four albums). */
    private val mosaic = listOf("night-drive", "satellites", "paper-moons", "blue-hour")

    @Before fun setUp() {
        lib = Fixtures.load()
        PageGlows.clear()
        Backdrops.clear()
        base = PageGlows.version
        Sound.usePageLight("glow")
        Sound.usePlayerLight("")
        val real = System.getenv("STILL_MUSIC_GLOW_COVERS")?.let { File(it) }?.takeIf { File(it, "1.png").exists() }
        mosaic.forEachIndexed { i, id ->
            val bmp = real?.let { BitmapFactory.decodeFile(File(it, "${i + 1}.png").path) } ?: busy(i)
            for (px in listOf(160, 400, 1080)) Covers.put(id, px, Bitmap.createScaledBitmap(bmp, minOf(px, 360), minOf(px, 360), true).asImageBitmap())
            // The yellow cover leads an album of its own too (Greenhouse), for the hardest hue to darken.
            if (i == 3) for (px in listOf(160, 400, 1080)) Covers.put("glass-garden", px, Bitmap.createScaledBitmap(bmp, minOf(px, 360), minOf(px, 360), true).asImageBitmap())
        }
        deck.currentId = "night-drive"
        deck.playing = true
        deck.durationMs = 214_000
        deck.position = 74_000
    }

    /** A busy cover: a dark ground, one bright figure and scattered light in its colours (orange, green, purple, yellow). */
    private fun busy(i: Int): Bitmap {
        val main = listOf(0xFFFF6A00, 0xFF2FD045, 0xFFB040FF, 0xFFFFD000)[i].toInt()
        val second = listOf(0xFFFF2000, 0xFF8A1030, 0xFFFF40C0, 0xFFFF9000)[i].toInt()
        val n = 360
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val ground = android.graphics.Color.argb(255, android.graphics.Color.red(main) / 6, android.graphics.Color.green(main) / 6, android.graphics.Color.blue(main) / 6)
        c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, n.toFloat(), ground, android.graphics.Color.BLACK, Shader.TileMode.CLAMP) })
        val rnd = Random(i)
        repeat(40) {
            val x = rnd.nextFloat() * n; val y = rnd.nextFloat() * n; val r = 6f + rnd.nextFloat() * 40f
            c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (it % 3 == 0) second else main; alpha = 120 + rnd.nextInt(130) })
        }
        c.drawCircle(n * 0.5f, n * 0.55f, n * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(n * 0.45f, n * 0.45f, n * 0.3f, android.graphics.Color.WHITE, main, Shader.TileMode.CLAMP) })
        c.drawRect(n * 0.1f, n * 0.82f, n * 0.9f, n * 0.9f, Paint().apply { color = second })
        return b
    }

    private fun show(theme: String) {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    /** Waits for [n] glow pictures to be made off the main thread, then for the rise. */
    private fun glows(n: Int) {
        rule.waitUntil(10_000) { PageGlows.version >= base + n }
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun playlist(theme: String) {
        show(theme); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glows(1); shot("glow-playlist-$theme")
    }

    private fun album(theme: String) {
        show(theme); ui.push(Route.Album("Orbit|Mara Vale")); glows(1); shot("glow-album-$theme")
    }

    @Test fun playlistOled() = playlist("oled")
    @Test fun playlistDark() = playlist("dark")
    @Test fun playlistLight() = playlist("light")
    @Test fun albumOled() = album("oled")
    @Test fun albumDark() = album("dark")
    @Test fun albumLight() = album("light")

    @Test fun playlistOledPlayerGlow() { Sound.usePlayerLight("glow"); show("oled"); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glows(1); shot("glow-playlist-oled-player-glow") }

    @Test fun slidingOverAnotherPage() {
        // The album open, the playlist sliding in over it, held halfway: neither lights the other.
        show("oled"); ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Album("Orbit|Mara Vale")); glows(1)
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(2)
        onUi { ui.slides.getValue(ui.page).snapTo(0.45f) }
        shot("glow-sliding-oled")
    }

    @Test fun lightStaysOnItsOwnPageWhileItSlides() {
        // The playlist sliding in over the library (which has no light), held halfway: the light ends at its page's edge.
        show("oled"); ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        onUi { ui.slides.getValue(ui.page).snapTo(0.45f) }
        val img = rule.onRoot().captureToImage().toPixelMap()
        val edge = (img.width * 0.45f).toInt()
        fun light(x: Int, y: Int) = img[x, y].let { maxOf(it.red, it.green, it.blue) }
        // Beside the cover, just inside the sliding page: lit; just outside it, on the library: nothing.
        val y = (180 * dp).toInt()
        assertTrue("lit inside: ${img[edge + 12, y]}", light(edge + 12, y) > 0.08f)
        for (x in edge - 24 until edge - 1) assertTrue("dark outside at $x: ${img[x, y]}", light(x, y) < 0.02f)
        shot("glow-sliding-over-library-oled")
    }

    @Test fun scrolledHalfway() {
        show("oled"); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        // A slow drag up by 240 dp, held still before letting go, so nothing flings.
        rule.onRoot().performTouchInput {
            down(Offset(centerX, centerY + 200 * dp))
            repeat(24) { moveBy(Offset(0f, -10 * dp), 16) }
            repeat(10) { moveBy(Offset.Zero, 16) }
            up()
        }
        rule.mainClock.advanceTimeBy(1000)
        shot("glow-scrolled-oled")
    }

    @Test fun underTheStatusBar() {
        // A phone's 48 dp status bar: the light runs on under it, as Now Playing's does.
        TestInsets.top = 48.dp
        try {
            show("oled"); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
            val img = rule.onRoot().captureToImage().toPixelMap()
            val c = img[img.width / 2, (24 * dp).toInt()]
            assertTrue("lit under the clock: $c", maxOf(c.red, c.green, c.blue) > 0.08f)
            shot("glow-status-bar-oled")
        } finally { TestInsets.top = null }
    }

    @Test fun rowsAreClearAtRestAndSwipeWithTheirFill() {
        show("oled"); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        val row = rule.onAllNodesWithText("Neon Harbor · Coastline")[0].fetchSemanticsNode().boundsInRoot
        val y = row.top.toInt()
        // At rest the first row is clear: the light shows through it, beside its words.
        var img = rule.onRoot().captureToImage().toPixelMap()
        val w = img.width
        val rest = img[(w * 0.8f).toInt(), y]
        assertTrue("light through the row at rest: $rest", rest.red > 0.04f)
        // Pulled right past the trigger and held: the gap turns over to the text colour, the row's words go with it.
        rule.onRoot().performTouchInput {
            down(Offset(w * 0.3f, row.center.y))
            // A deliberate pull: eases off sideways first (a start at full speed is a page swipe), then held.
            repeat(8) { moveBy(Offset(2 * dp, 0f), 16) }
            repeat(16) { moveBy(Offset(10 * dp, 0f), 16) }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        img = rule.onRoot().captureToImage().toPixelMap()
        val fill = img[(4 * dp).toInt(), row.center.y.toInt()]
        assertTrue("the gap's fill is the text colour: $fill", fill.red > 0.85f && fill.green > 0.85f && fill.blue > 0.85f)
        shot("glow-row-swiped-oled")
        // Brought back under the trigger before letting go: it springs home and nothing runs (no toast in other shots).
        rule.onRoot().performTouchInput { repeat(16) { moveBy(Offset(-10 * dp, 0f), 16) }; up() }
        rule.mainClock.advanceTimeBy(1500)
        assertTrue(deck.calls.toString(), deck.calls.none { it.startsWith("next") })
    }

    /* The lights it was chosen from (GlowStyle), for comparing. */
    private fun variant(style: GlowStyle, scene: String, theme: String) {
        PageGlows.style = style
        try {
            show(theme)
            when (scene) {
                "playlist" -> { ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)) }
                "yellow" -> ui.push(Route.Album("Greenhouse|The Quiet Hours"))
                "purple" -> ui.push(Route.Album("Paper Moons|Ivy Lane"))
                else -> ui.push(Route.Album("Orbit|Mara Vale"))
            }
            glows(1)
            shot("v-${style.name.lowercase()}-$scene-$theme")
        } finally { PageGlows.style = GlowStyle.Mood }
    }

    @Test fun vDeepPlaylistOled() = variant(GlowStyle.Deep, "playlist", "oled")
    @Test fun vLeadPlaylistOled() = variant(GlowStyle.Lead, "playlist", "oled")
    @Test fun vLeadAlbumOled() = variant(GlowStyle.Lead, "album", "oled")
    @Test fun vLeadYellowOled() = variant(GlowStyle.Lead, "yellow", "oled")
    @Test fun vLeadPurpleOled() = variant(GlowStyle.Lead, "purple", "oled")
    @Test fun moodYellowOled() = variant(GlowStyle.Mood, "yellow", "oled")
    @Test fun moodPurpleOled() = variant(GlowStyle.Mood, "purple", "oled")

    @Test fun nowPlayingOledToCompare() {
        show("oled"); onUi { ui.expand.snapTo(1f) }
        rule.waitUntil(10_000) { Backdrops.get("night-drive") != null }
        rule.mainClock.advanceTimeBy(2000)
        shot("glow-compare-now-playing-oled")
    }
}
