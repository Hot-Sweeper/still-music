package app.still.music

import app.still.kit.*
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BackdropMath
import app.still.music.ui.Backdrops
import app.still.music.ui.NowBackdrop
import app.still.music.ui.NowRest
import app.still.music.ui.RestMath
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.kit.theme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Paused, Now Playing rests (December 2026): the big cover a little smaller round its centre, the light
 * behind it with less colour and a little darker; playing, both come back. Buffering is playing.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowRestTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var backs: androidx.activity.OnBackPressedDispatcher
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/pausecover"

    @Before fun setUp() { Backdrops.clear(); Toasts.dismiss() }
    @After fun tearDown() { Sound.usePlayerLight(""); Backdrops.clear() }

    private fun show(theme: String = "oled", playing: Boolean = true) {
        val lib = Fixtures.load()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.previousId = "low-tide"
        deck.from = "Road trip"
        deck.playing = playing
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour").mapIndexed { i, id -> QueueEntry(id, i + 1, i == 0) }
        rule.setContent { backs = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher; StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun open() { rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }; rule.waitForIdle() }
    private fun settle() { rule.mainClock.advanceTimeBy(1500); rule.waitForIdle() }
    private fun rect(tag: String): Rect? = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    private fun cover() = rect("big:night-drive")!!

    /* ------------------------------------------------------------ the rules */

    @Test fun theNumbers() {
        assertEquals(1f, RestMath.cover(0f), 0f)
        assertEquals(RestMath.COVER, RestMath.cover(1f), 1e-6f)
        assertTrue("slight, never small", RestMath.COVER in 0.9f..0.92f)
        // Critically damped both ways (never past full size), pausing the calmer one.
        assertEquals(1f, RestMath.PAUSE.zeta, 0f)
        assertEquals(1f, RestMath.PLAY.zeta, 0f)
        assertTrue(RestMath.PAUSE.omega < RestMath.PLAY.omega)
        // Playing: the light as it is.
        val id = RestMath.matrix(0f, true)
        val red = 0xFFE02828.toInt()
        assertEquals(red, RestMath.apply(id, red))
        assertEquals(red, RestMath.apply(RestMath.matrix(0f, false), red))
    }

    private fun chroma(p: Int): Int { val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255; return max(r, max(g, b)) - min(r, min(g, b)) }
    private fun luma(p: Int): Float = 0.2126f * ((p shr 16) and 255) + 0.7152f * ((p shr 8) and 255) + 0.0722f * (p and 255)

    @Test fun pausedTheLightHasLessColourAndInTheDarkLessLight() {
        for (c in listOf(0xFFE02828, 0xFF2850E0, 0xFF30A060, 0xFF806040).map { it.toInt() }) {
            val dark = RestMath.apply(RestMath.matrix(1f, true), c)
            val chromaShare = chroma(dark) / chroma(c).toFloat()
            assertTrue("about half the colour: $chromaShare", chromaShare in 0.38f..0.52f)
            assertTrue("darker", luma(dark) < luma(c) * 0.92f)
            // Light: as light as it was (the words on it are dark), only less vivid.
            val light = RestMath.apply(RestMath.matrix(1f, false), c)
            assertTrue(chroma(light) < chroma(c) * 0.7f)
            assertEquals(luma(c), luma(light), 3f)
        }
        // Halfway is halfway between.
        val half = RestMath.apply(RestMath.matrix(0.5f, true), 0xFFE02828.toInt())
        assertTrue(chroma(half) < chroma(0xFFE02828.toInt()) && chroma(half) > chroma(RestMath.apply(RestMath.matrix(1f, true), 0xFFE02828.toInt())))
    }

    @Test fun theWordsKeepTheirContrastOnThePausedLight() {
        val covers = listOf(0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF00FF, 0xFF808080).map { it.toInt() }
        for (name in listOf("oled", "dark", "light")) {
            val th = theme(name, true)
            val look = BackdropMath.look(th)
            val m = RestMath.matrix(1f, th.dark)
            val muted = BackdropMath.muted(th.c.text, th.c.muted)
            for (c in covers) for (p in BackdropMath.picture(IntArray(64 * 64) { c }, 64, 64, look).let { listOf(it[0], it[it.size / 2]) }) {
                val q = RestMath.apply(m, p)
                val l = BackdropMath.luminance(BackdropMath.linear(((q shr 16) and 255) / 255f), BackdropMath.linear(((q shr 8) and 255) / 255f), BackdropMath.linear((q and 255) / 255f))
                for (word in listOf(th.c.text, muted)) {
                    val k = BackdropMath.contrast(l, BackdropMath.luminance(word))
                    assertTrue("$name: ${"%.2f".format(k)}:1 on ${Integer.toHexString(q)}", k >= 4.5f)
                }
            }
        }
    }

    /** The light as Now Playing draws it, with the rest's filter at [k], into a small picture: its middle's colour. */
    @Test fun theBackdropIsDrawnThroughTheFilter() {
        Fixtures.load()
        val look = BackdropMath.look(theme("oled", true))
        runBlocking { Backdrops.load(Fixtures.t("night-drive"), look, 1080) }
        lateinit var b: NowBackdrop
        lateinit var r: NowRest
        rule.setContent { val scope = rememberCoroutineScope(); b = remember { NowBackdrop(scope) }; r = remember { NowRest(scope) } }
        rule.waitForIdle()
        fun frame(): Int {
            val img = ImageBitmap(60, 120)
            var out = 0
            rule.runOnIdle {
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(60f, 120f)) {
                    drawRect(Color.Black)
                    b.draw(this, "night-drive", null, null, 0f, 0f, Offset.Zero, Size(60f, 120f), 0f, Size(60f, 120f), 0f, 1f, Color.Black, filter = r.lightFilter(true))
                }
                val m = img.toPixelMap(); val c = m[30, 60]
                out = (255 shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
            }
            return out
        }
        rule.runOnIdle { r.state(true) }
        val playing = frame()
        rule.runOnIdle { r.state(false) }
        settle()
        assertEquals(1f, r.light.value, 0.001f)
        val paused = frame()
        assertTrue("${Integer.toHexString(playing)} -> ${Integer.toHexString(paused)}", chroma(paused) < chroma(playing) * 0.65f && luma(paused) < luma(playing))
        rule.runOnIdle { r.state(true) }
        settle()
        assertEquals(playing, frame())
    }

    @Test fun lessMotionTheCoverIsSimplyItsSizeTheLightStillChanges() {
        lateinit var r: NowRest
        rule.mainClock.autoAdvance = false
        rule.setContent { val scope = rememberCoroutineScope(); r = remember { NowRest(scope) } }
        rule.waitForIdle()
        r.reduced = true
        rule.runOnIdle { r.state(true) }
        rule.runOnIdle { r.state(false) }
        rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        assertEquals(1f, r.cover.value, 0f)
        assertTrue(r.light.value < 1f)
        rule.mainClock.advanceTimeBy(RestMath.REDUCED_MS + 50L); rule.waitForIdle()
        assertEquals(1f, r.light.value, 0f)
    }

    /* ------------------------------------------------------- Now Playing */

    @Test fun pausedTheCoverRestsSmallerRoundItsCentreAndPlayingItIsFull() {
        show(playing = true); open(); settle()
        val full = cover()
        deck.playing = false
        settle()
        val rest = cover()
        assertEquals(full.width * RestMath.COVER, rest.width, 1.5f)
        assertEquals(full.height * RestMath.COVER, rest.height, 1.5f)
        assertEquals(full.center.x, rest.center.x, 1f)
        assertEquals(full.center.y, rest.center.y, 1f)
        deck.playing = true
        settle()
        assertEquals(full.width, cover().width, 0.5f)
        assertEquals(full.center.x, cover().center.x, 0.5f)
    }

    @Test fun openedWhilePausedTheCoverIsAlreadyAtRest() {
        show(playing = false); open(); settle()
        val w = cover().width
        deck.playing = true
        settle()
        assertEquals(cover().width * RestMath.COVER, w, 1.5f)
    }

    @Test fun waitingForSoundIsPlaying() {
        show(playing = true); open(); settle()
        val full = cover().width
        // A seek or a cold song: the player wants to play and waits (Playback reads that as playing and loading).
        rule.mainClock.autoAdvance = false
        deck.loading = true
        repeat(20) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); assertEquals(full, cover().width, 0.5f) }
        // Even a deck that says only loading.
        deck.playing = false
        repeat(20) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); assertEquals(full, cover().width, 0.5f) }
        deck.playing = true; deck.loading = false
        repeat(20) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); assertEquals(full, cover().width, 0.5f) }
        rule.mainClock.autoAdvance = true
    }

    /** Paused, then playing again half way: every frame moves one way, then the other, with no step bigger than the motion's own. */
    @Test fun turnedRoundMidWayItNeverJumps() {
        show(playing = true); open(); settle()
        val full = cover()
        rule.mainClock.autoAdvance = false
        val widths = ArrayList<Float>()
        val centres = ArrayList<Offset>()
        fun frame() { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); val r = cover(); widths += r.width; centres += r.center }
        deck.playing = false
        repeat(7) { frame() }
        val turned = widths.size
        assertTrue("on its way down: ${widths.last()} of ${full.width}", widths.last() < full.width - 3f && widths.last() > full.width * RestMath.COVER + 3f)
        deck.playing = true
        repeat(60) { frame() }
        rule.mainClock.autoAdvance = true
        println("rest frames: ${widths.joinToString { "%.1f".format(it) }}")
        // The frame the music turns round in is drawn before the player hears of it: it still goes the old way.
        for (i in 1..turned) assertTrue("frame $i grew while pausing", widths[i] <= widths[i - 1] + 0.01f)
        for (i in turned + 1 until widths.size) assertTrue("frame $i shrank while playing", widths[i] >= widths[i - 1] - 0.01f)
        val step = full.width * (1f - RestMath.COVER) * 0.25f
        for (i in 1 until widths.size) assertTrue("frame $i jumped ${widths[i] - widths[i - 1]}", abs(widths[i] - widths[i - 1]) < step)
        assertEquals(full.width, widths.last(), 0.5f)
        for (c in centres) { assertEquals(full.center.x, c.x, 1f); assertEquals(full.center.y, c.y, 1f) }
    }

    @Test fun theMiniPlayerAndTheSmallCoversKeepTheirSize() {
        show(playing = true)
        settle()
        val mini = rect("miniCover:night-drive")!!
        deck.playing = false
        settle()
        assertEquals(mini, rect("miniCover:night-drive")!!)
        // The queue's header and the lyrics' small cover: the same 64 dp paused or playing.
        open(); settle()
        fun small(panel: String): Rect {
            rule.openPanel(panel); settle()
            val r = cover()
            rule.runOnUiThread { backs.onBackPressed() }; rule.waitForIdle(); settle()
            return r
        }
        val queuePaused = small("Queue")
        val lyricsPaused = small("Lyrics")
        deck.playing = true; settle()
        val queuePlaying = small("Queue")
        val lyricsPlaying = small("Lyrics")
        val dp = rule.density.density
        assertEquals(64f * dp, queuePlaying.width, 1f)
        assertEquals(queuePlaying.width, queuePaused.width, 0.5f)
        assertEquals(queuePlaying.left, queuePaused.left, 0.5f)
        assertEquals(lyricsPlaying.width, lyricsPaused.width, 0.5f)
        assertEquals(lyricsPlaying.top, lyricsPaused.top, 0.5f)
        // And playing closed again, the mini player's cover is where it was.
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(0f) } }; settle()
        assertEquals(mini, rect("miniCover:night-drive")!!)
    }

    /** The colour of the light beside the cover (left of it, at its middle) on the real screen. */
    private fun beside(): Int {
        val r = cover()
        val img = rule.onRoot().captureToImage().toPixelMap()
        var rs = 0; var gs = 0; var bs = 0; var n = 0
        val y0 = r.center.y.toInt()
        for (y in y0 - 40 until y0 + 40 step 4) for (x in 4 until (r.left - 6f).toInt().coerceAtLeast(8) step 2) {
            val c = img[x, y]; rs += (c.red * 255).toInt(); gs += (c.green * 255).toInt(); bs += (c.blue * 255).toInt(); n++
        }
        return (255 shl 24) or ((rs / n) shl 16) or ((gs / n) shl 8) or (bs / n)
    }

    @Test fun pausedTheLightBehindIsQuieterOnScreen() {
        Sound.usePlayerLight("glow")
        show(playing = true); open()
        rule.waitUntil(5000) { Backdrops.get("night-drive") != null }
        settle()
        val playing = beside()
        deck.playing = false
        settle()
        val paused = beside()
        assertTrue("${Integer.toHexString(playing)} -> ${Integer.toHexString(paused)}", chroma(paused) < chroma(playing) * 0.7f && luma(paused) < luma(playing))
        deck.playing = true
        settle()
        val back = beside()
        assertTrue("${Integer.toHexString(playing)} vs ${Integer.toHexString(back)}", abs(chroma(back) - chroma(playing)) <= 3 && abs(luma(back) - luma(playing)) <= 3f)
    }

    /* ------------------------------------------------------------ pictures */

    private fun shot(theme: String, playing: Boolean, name: String) {
        show(theme, playing); open()
        rule.waitUntil(5000) { Backdrops.get("night-drive") != null }
        settle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    @Test fun shotOledPlaying() = shot("oled", true, "oled-playing")
    @Test fun shotOledPaused() = shot("oled", false, "oled-paused")
    @Test fun shotLightPlaying() = shot("light", true, "light-playing")
    @Test fun shotLightPaused() = shot("light", false, "light-paused")
    @Test fun shotDarkPlaying() = shot("dark", true, "dark-playing")
    @Test fun shotDarkPaused() = shot("dark", false, "dark-paused")
}
