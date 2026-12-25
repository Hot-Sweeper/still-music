package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Backdrops
import app.still.music.ui.Page
import app.still.music.ui.PageGlows
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/**
 * The pages' light is one scene while the pages are swiped (December 2026: "transition doesnt feel like swiping
 * between 2 images"): held part way between Home (no light) and a lit playlist, and between two lit pages, the light
 * changes gradually across the pages' seam, never in a step; at rest Home's black stays black. Frames go to
 * still.shots/pagelight, with a strip of five across each swipe.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PageLightSwipeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/pagelight"
    private val record = System.getProperty("roborazzi.test.record") == "true"
    private var base = 0
    private val dp get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density
    private val mosaic = listOf("night-drive", "satellites", "paper-moons", "blue-hour")

    @Before fun setUp() {
        lib = Fixtures.load()
        PageGlows.clear()
        Backdrops.clear()
        base = PageGlows.version
        Sound.usePageLight("glow")
        Sound.usePlayerLight("")
        // Deep red covers, as one real playlist: one mood of red. Satellites (the album Orbit's cover) is blue, so two lit
        // pages side by side are two colours.
        mosaic.forEachIndexed { i, id -> for (px in listOf(160, 400, 1080)) Covers.put(id, px, cover(i, blue = id == "satellites").asImageBitmap()) }
        deck.currentId = "night-drive"; deck.playing = true; deck.durationMs = 214_000; deck.position = 74_000
        // A phone's status bar, so the light's run under the clock is seen across the seam too.
        TestInsets.top = 40.dp
    }

    @After fun tearDown() { TestInsets.top = null; TestInsets.left = null; Nav.use(NavLayout.Swipe) }

    private fun cover(i: Int, blue: Boolean): Bitmap {
        fun rgb(r: Int, g: Int, b: Int) = if (blue) android.graphics.Color.rgb(b, g + r / 6, r) else android.graphics.Color.rgb(r, g, b)
        val n = 240
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(rgb(40, 4, 6))
        val rnd = Random(i)
        repeat(20) { c.drawCircle(rnd.nextFloat() * n, rnd.nextFloat() * n, 10f + rnd.nextFloat() * 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = rgb(200 + rnd.nextInt(55), 10, 20 + rnd.nextInt(30)) }) }
        c.drawCircle(n * 0.5f, n * 0.5f, n * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(n * 0.5f, n * 0.5f, n * 0.3f, rgb(255, 120, 110), rgb(220, 20, 30), Shader.TileMode.CLAMP) })
        return b
    }

    private fun show(theme: String, layout: NavLayout = NavLayout.Swipe) {
        Nav.use(layout)
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun onUi(block: suspend () -> Unit) {
        rule.runOnUiThread { ui.scope.launch { block() } }
        rule.waitForIdle()
    }

    private fun glows(n: Int) {
        rule.waitUntil(10_000) { PageGlows.version >= base + n }
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
    }

    /** The pager held at [pos] (1.5: half way from the second page to the third). */
    private fun at(pos: Float) {
        val page = kotlin.math.round(pos).toInt()
        onUi { ui.tabs.scrollToPage(page, pos - page) }
    }

    private fun frame(name: String): ImageBitmap {
        rule.waitForIdle()
        if (record) rule.onRoot().captureRoboImage("$dir/$name.png")
        return rule.onRoot().captureToImage()
    }

    private fun strip(name: String, frames: List<ImageBitmap>) {
        if (!record) return
        val w = frames[0].width; val h = frames[0].height; val gap = 12
        val out = Bitmap.createBitmap(frames.size * w + (frames.size - 1) * gap, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.rgb(90, 90, 90))
        frames.forEachIndexed { i, f -> c.drawBitmap(f.asAndroidBitmap(), (i * (w + gap)).toFloat(), 0f, null) }
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun lum(img: PixelMap, x: Int, y: Int) = img[x, y].let { maxOf(it.red, it.green, it.blue) }

    /**
     * Across the seam at [seam] (the right page's first column), along two lines through the light where both pages
     * show only their ground (under the status bar, and between the back button's row and the cover): no colour
     * changes by more than [step] from one column to the next, the noise's steps included.
     */
    private fun noStep(img: PixelMap, seam: Int, what: String, step: Float = 6f / 255f) {
        for (y in listOf((20 * dp).toInt(), (96 * dp).toInt())) {
            var worst = 0f; var worstAt = 0
            for (x in (seam - 24).coerceAtLeast(1)..(seam + 24).coerceAtMost(img.width - 1)) {
                val a = img[x, y]; val b = img[x - 1, y]
                val d = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
                if (d > worst) { worst = d; worstAt = x }
            }
            println("$what: y $y, seam $seam, steepest column step ${"%.4f".format(worst)} at $worstAt, light ${img[seam - 1, y]} | ${img[seam, y]}")
            assertTrue("$what: a step of ${"%.3f".format(worst)} at x=$worstAt, y=$y (seam $seam)", worst <= step)
        }
    }

    private fun swipeHomeToPlaylist(theme: String) {
        show(theme)
        ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        val frames = ArrayList<ImageBitmap>()
        for (pos in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            at(pos)
            val f = frame("home-to-playlist-$theme-${(pos * 100).toInt()}")
            frames += f
            val img = f.toPixelMap()
            if (pos == 0f) {
                // At rest on Home: its black is the canvas, untouched by the playlist beside it.
                if (theme == "oled") for (y in 0 until img.height - (200 * dp).toInt() step 8) for (x in listOf(0, 2, img.width / 2)) {
                    val p = img[x, y]
                    // In the middle only under the status bar: Home's own pill and shelves are below it.
                    if (x == img.width / 2 && y >= (40 * dp).toInt()) continue
                    assertTrue("Home is black at rest at $x,$y: $p", p.red == 0f && p.green == 0f && p.blue == 0f)
                }
            } else if (pos < 1f) {
                noStep(img, kotlin.math.round((1f - pos) * img.width).toInt(), "$theme home to playlist at $pos")
            }
        }
        // Lit at all along the way, and fully on the playlist.
        val mid = frames[2].toPixelMap(); val end = frames[4].toPixelMap()
        // What the old seam was: the playlist's light at its own left edge, against Home's canvas, in one column.
        println("$theme: the light at the playlist's left edge at rest (the old seam's step) ${"%.3f".format(lum(end, 0, (20 * dp).toInt()))}, Home's canvas ${"%.3f".format(lum(frames[0].toPixelMap(), 0, (20 * dp).toInt()))}")
        assertTrue("lit half way", lum(mid, mid.width / 2, (20 * dp).toInt()) > 0.01f)
        assertTrue("lit on the playlist", lum(end, end.width / 2, (20 * dp).toInt()) > lum(mid, mid.width / 2, (20 * dp).toInt()))
        strip("strip-home-to-playlist-$theme", frames)
    }

    @Test fun homeToPlaylistOled() = swipeHomeToPlaylist("oled")
    @Test fun homeToPlaylistDark() = swipeHomeToPlaylist("dark")
    @Test fun homeToPlaylistLight() = swipeHomeToPlaylist("light")

    @Test fun betweenTwoLitPages() {
        show("oled")
        // Home has an album open (its own light, blue), Library the playlist (red).
        ui.push(Route.Album("Orbit|Mara Vale")); glows(1)
        ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(2)
        val frames = ArrayList<ImageBitmap>()
        for (pos in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            at(pos)
            val f = frame("two-lit-${(pos * 100).toInt()}")
            frames += f
            if (pos > 0f && pos < 1f) noStep(f.toPixelMap(), kotlin.math.round((1f - pos) * f.width).toInt(), "two lit pages at $pos")
        }
        strip("strip-two-lit-oled", frames)
    }

    @Test fun threeTabsPassingSearch() {
        // Three tabs: Home, Search, Library (lit). The light comes in only as Library does.
        show("oled", NavLayout.ThreeTabs)
        ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        val frames = ArrayList<ImageBitmap>()
        for (pos in listOf(0.5f, 1f, 1.25f, 1.5f, 1.75f)) {
            at(pos)
            val f = frame("three-tabs-${(pos * 100).toInt()}")
            frames += f
            val img = f.toPixelMap()
            if (pos <= 1f) assertEquals("no light before Library comes in ($pos)", 0f, lum(img, img.width / 2, (20 * dp).toInt()), 0f)
            if (pos > 1f) noStep(img, kotlin.math.round((2f - pos) * img.width).toInt(), "three tabs at $pos")
        }
        strip("strip-three-tabs-oled", frames)
    }

    @Test fun searchOverALitPage() {
        show("oled", NavLayout.TwoTabs)
        ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.openSearch() }
        rule.mainClock.advanceTimeBy(80); rule.waitForIdle()
        frame("search-opening")
        rule.mainClock.advanceTimeBy(1200)
        rule.mainClock.autoAdvance = true
        val open = frame("search-open").toPixelMap()
        // Open, search's own ground covers the light.
        assertTrue("search covers the light", lum(open, open.width / 2, (300 * dp).toInt()) < 0.02f)
    }

    @Test @Config(qualifiers = "w915dp-h412dp-land-xxhdpi") fun landscape() {
        TestInsets.left = 44.dp; TestInsets.top = 28.dp
        show("oled", NavLayout.ThreeTabs)
        ui.select(Page.Library); rule.waitForIdle()
        ui.push(Route.Playlist(Fixtures.playlistId)); glows(1)
        val frames = ArrayList<ImageBitmap>()
        for (pos in listOf(1f, 1.25f, 1.5f, 1.75f, 2f)) {
            at(pos)
            val f = frame("landscape-${(pos * 100).toInt()}")
            frames += f
            if (pos > 1f && pos < 2f) noStep(f.toPixelMap(), kotlin.math.round((2f - pos) * f.width).toInt(), "landscape at $pos")
        }
        strip("strip-landscape-oled", frames)
    }
}
