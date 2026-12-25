package app.still.music

import app.still.kit.*
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Backdrops
import app.still.music.ui.Page
import app.still.music.ui.PageGlows
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The page light ends without a line (on a Pixel, December 2026: a 1 px strip of unmasked light under the songs,
 * where the light's end fell between two pixels). On the Pixel's own density (420 dpi, 2.625 px a dp), down the
 * page's left edge, where only the light is drawn, it only ever gets darker below the cover.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h915dp-420dpi")
class PageGlowEdgeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private var base = 0

    @Before fun setUp() {
        lib = Fixtures.load()
        PageGlows.clear()
        Backdrops.clear()
        base = PageGlows.version
        Sound.usePageLight("glow")
        Sound.usePlayerLight("")
        deck.currentId = "night-drive"; deck.durationMs = 214_000
    }

    private fun glowOf(theme: String, open: () -> Unit) {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        open()
        rule.waitUntil(10_000) { PageGlows.version >= base + 1 }
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        val img = rule.onRoot().captureToImage().toPixelMap()
        val density = img.width / 411f
        fun light(y: Int) = (0 until 3).maxOf { x -> img[x, y].let { maxOf(it.red, it.green, it.blue) } }
        // From a little below the top (the back button's row) to above the mini player.
        val from = (120 * density).toInt()
        val to = img.height - (140 * density).toInt()
        var peak = 0f
        var peakAt = from
        for (y in from until to) { val l = light(y); if (l > peak) { peak = l; peakAt = y } }
        assertTrue("the page is lit at all ($theme): $peak", peak > 0.02f)
        var last = light(peakAt)
        for (y in peakAt + 1 until to) {
            val l = light(y)
            // A step of the dither (1/255) is fine; a line is not.
            assertTrue("$theme: brighter again at y=$y (${"%.3f".format(l)} after ${"%.3f".format(last)})", l <= last + 3f / 255f)
            last = minOf(last, l)
        }
    }

    @Test fun aPlaylistsLightEndsWithoutALineOled() = glowOf("oled") { ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)) }
    @Test fun aPlaylistsLightEndsWithoutALineDark() = glowOf("dark") { ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId)) }
    @Test fun anAlbumsLightEndsWithoutALine() = glowOf("oled") { ui.push(Route.Album("Orbit|Mara Vale")) }
}
