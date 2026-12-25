package app.still.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BarsMath
import app.still.music.ui.NewPlaylistItem
import app.still.music.ui.Page
import app.still.music.ui.PlayingBars
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.sizeText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.abs

/**
 * The desktop's changes of December 2026 on the phone: how much room the library takes (All songs),
 * the playing bars resting as three low dots and moving while seen, the New playlist plus turning.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DeskParityTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(emptyList())
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Nav.use(NavLayout.Swipe)
    }

    private val GiB = 1024L * 1024 * 1024
    private val MiB = 1024L * 1024
    private fun sized(vararg bytes: Long?) = bytes.mapIndexed { i, b ->
        Track(JSONObject().put("id", "s$i").put("title", "S$i").put("duration", 200).also { o -> if (b != null) o.put("size", b) })
    }

    /* ------------------------------------------------------------ size */

    @Test fun sizeCountsLikeExplorerWithLocaleDecimals() {
        val lib = sized((7.1 * GiB).toLong())
        assertEquals("7.1 GB", sizeText(lib, Locale.US))
        assertEquals("7,1 GB", sizeText(lib, Locale.GERMANY))
        // 1024³, not 1000³: ten decimal gigabytes are 9.3 GB, as Explorer says.
        assertEquals("9.3 GB", sizeText(sized(10_000_000_000L), Locale.US))
        assertEquals("1 GB", sizeText(sized(GiB), Locale.US))
        assertEquals("99.9 GB", sizeText(sized((99.94 * GiB).toLong()), Locale.US))
        // Whole numbers from 100 GB, grouped as the language groups them.
        assertEquals("150 GB", sizeText(sized((150.4 * GiB).toLong()), Locale.US))
        assertEquals("1,235 GB", sizeText(sized((1234.5 * GiB).toLong()), Locale.US))
        assertEquals("1.235 GB", sizeText(sized((1234.5 * GiB).toLong()), Locale.GERMANY))
    }

    @Test fun sizeUnderOneGigabyteIsWholeMegabytes() {
        assertEquals("640 MB", sizeText(sized(640 * MiB), Locale.US))
        assertEquals("954 MB", sizeText(sized(1_000_000_000L), Locale.GERMANY))
        assertEquals("1 MB", sizeText(sized(10_000L), Locale.US))
        assertEquals("641 MB", sizeText(sized((640.5 * MiB).toLong()), Locale.US))
    }

    @Test fun unknownSizesCountNothing() {
        assertNull(sizeText(emptyList(), Locale.US))
        assertNull(sizeText(sized(null, null), Locale.US))
        assertNull(sizeText(sized(0L, -5L), Locale.US))
        assertEquals("1.5 GB", sizeText(sized(GiB, null, GiB / 2), Locale.US))
    }

    /* ------------------------------------------------------------ All songs */

    /** The fixture library, every song 640 MB when [size]: 12 songs, 7.5 GB, 42 min. */
    private fun show(size: Boolean) {
        val lib = Fixtures.load()
        if (size) lib.set(lib.now.copy(tracks = Fixtures.tracks.map { Track(JSONObject(it.raw.toString()).put("size", 640 * MiB)) }))
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(Page.Library) }
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun allSongsRowAndHeaderSayTheSize() {
        show(size = true)
        assertTrue(shown("12 songs · 7.5 GB"))
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.waitForIdle()
        assertTrue(shown("12 songs · 42 min · 7.5 GB"))
    }

    @Test
    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
    fun allSongsInGerman() {
        show(size = true)
        assertTrue(shown("12 Songs · 7,5 GB"))
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.waitForIdle()
        assertTrue(shown("12 Songs · 42 Min. · 7,5 GB"))
    }

    @Test fun noSizeWhenNoneIsKnown() {
        show(size = false)
        assertTrue(shown("12 songs"))
        assertTrue(!shown("12 songs · 0 MB"))
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.waitForIdle()
        assertTrue(shown("12 songs · 42 min"))
    }

    /* ------------------------------------------------------------ bars */

    /** Heights in pixels of the three white bars, each measured down its centre column. */
    private fun bars(img: PixelMap): List<Int> {
        val w = img.width
        val bar = w / 5f
        val gap = (w - 3 * bar) / 2f
        return (0..2).map { i ->
            val x = (i * (bar + gap) + bar / 2f).toInt()
            (0 until img.height).count { y -> img[x, y].red > 0.5f }
        }
    }

    private fun capture() = rule.onNodeWithTag("bars").captureToImage().toPixelMap()

    @Test fun pausedBarsRestAsThreeLowDotsFromAColdStart() {
        rule.setContent { Box(Modifier.background(Color.Black)) { PlayingBars(false, Color.White, Modifier.testTag("bars"), 40.dp) } }
        rule.waitForIdle()
        val img = capture()
        val h = bars(img)
        val rest = BarsMath.REST * img.height
        h.forEach { assertTrue("$h against $rest", abs(it - rest) <= 2f) }
        assertTrue("$h", h.max() - h.min() <= 1)
        // Low: the dots sit on the floor of the box, nothing above them.
        val top = (0 until img.height).first { y -> img[img.width / 10, y].red > 0.5f }
        assertTrue("dots start at $top of ${img.height}", top >= img.height * 0.74f)
    }

    @Test fun restIsTheSameWhateverTheLoopWasDoing() {
        for (p in listOf(0f, 0.13f, 0.5f, 0.77f, 42.4f)) for (i in 0..2) assertEquals(BarsMath.REST, BarsMath.height(i, p, 1f), 1e-6f)
    }

    @Test fun theLoopNeverJumps() {
        // Over the clock's wrap every bar goes on from where it was.
        for (i in 0..2) assertEquals(BarsMath.height(i, BarsMath.WRAP - 1e-4f, 0f), BarsMath.height(i, 0f, 0f), 2e-3f)
        assertEquals(0.5f, BarsMath.advance(BarsMath.WRAP - 0.5f, BarsMath.LOOP_NS), 1e-4f)
    }

    @Test fun barsInSightKeepMovingWhilePlayingAndRestWhenPaused() {
        rule.mainClock.autoAdvance = false
        var playing by mutableStateOf(true)
        rule.setContent { Box(Modifier.background(Color.Black)) { PlayingBars(playing, Color.White, Modifier.testTag("bars"), 40.dp) } }
        rule.mainClock.advanceTimeBy(400)
        val seen = mutableListOf(bars(capture()))
        repeat(4) {
            rule.mainClock.advanceTimeBy(170)
            seen += bars(capture())
        }
        // Every look finds them somewhere new: they never stand still while the song plays.
        seen.zipWithNext().forEach { (a, b) -> assertTrue("$seen", a != b) }
        playing = false
        rule.mainClock.advanceTimeBy(600)
        val a = bars(capture())
        rule.mainClock.advanceTimeBy(500)
        assertEquals(a, bars(capture()))
        val rest = BarsMath.REST * capture().height
        a.forEach { assertTrue("$a", abs(it - rest) <= 2f) }
    }

    /* ------------------------------------------------------------ New playlist */

    private fun differs(a: PixelMap, b: PixelMap): Int {
        var n = 0
        for (x in 0 until minOf(a.width, b.width)) for (y in 0 until minOf(a.height, b.height)) if (abs(a[x, y].red - b[x, y].red) > 0.35f) n++
        return n
    }

    @Test fun newPlaylistPlusTurnsAQuarterWhilePressedAndBack() {
        var chosen = 0
        rule.setContent { Box(Modifier.background(Color.Black)) { NewPlaylistItem { chosen++ } } }
        rule.waitForIdle()
        val plus = rule.onNodeWithTag("new-playlist-plus", useUnmergedTree = true)
        val still = plus.captureToImage().toPixelMap()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("New playlist").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(48)
        // Mid turn it is a slanted cross.
        assertTrue("mid turn", differs(still, plus.captureToImage().toPixelMap()) > 20)
        // A quarter on (220 ms), a plus again.
        rule.mainClock.advanceTimeBy(260)
        assertTrue("a quarter on", differs(still, plus.captureToImage().toPixelMap()) <= 6)
        // The finger leaves without choosing: it turns back.
        rule.onNodeWithText("New playlist").performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(48)
        assertTrue("turning back", differs(still, plus.captureToImage().toPixelMap()) > 20)
        rule.mainClock.advanceTimeBy(260)
        assertTrue("back home", differs(still, plus.captureToImage().toPixelMap()) <= 6)
        rule.mainClock.autoAdvance = true
        assertEquals(0, chosen)
        rule.onNodeWithText("New playlist").performClick()
        assertEquals(1, chosen)
    }

    @Test fun addToPlaylistStartsWithTheTurningPlus() {
        show(size = false)
        rule.runOnIdle { ui.menu = Fixtures.t("glass-garden") }
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Add to playlist")).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("new-playlist-plus", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("New playlist").performClick()
        rule.waitForIdle()
        assertEquals(2, ui.library.now.playlists.size)
        rule.onNodeWithText("Create").performClick()
        rule.waitForIdle()
        assertEquals(3, ui.library.now.playlists.size)
        assertEquals("Playlist 3", ui.library.now.playlists.last().name)
    }
}
