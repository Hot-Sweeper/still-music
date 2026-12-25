package app.still.music

import app.still.kit.*
import android.content.Context
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.BackdropMath
import app.still.music.ui.Backdrops
import app.still.music.ui.NowBackdrop
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.kit.theme
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings, "Cover behind the player": the switch, the pictures and what Now Playing draws. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowBackdropTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() { Backdrops.clear() }
    @After fun tearDown() { Sound.useCoverBehind(false); Backdrops.clear() }

    /* ------------------------------------------------------------ the setting */

    @Test fun onByDefaultAndKeptOnceChosen() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ctx.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        Sound.init(ctx)
        // Cover light: on by default, Glow in every theme (the contract's default, player.coverLight).
        assertTrue("the cover's light by default", Sound.coverBehind)
        assertEquals("glow", Sound.playerLight)
        Sound.useCoverBehind(false)
        assertFalse(Sound.coverBehind)
        // A new start reads it back.
        Sound.init(ctx)
        assertFalse(Sound.coverBehind)
        assertEquals("off", app.still.music.Packs.engine()!!.setting("player.coverLight"))
        Sound.useCoverBehind(true)
        Sound.init(ctx)
        assertTrue(Sound.coverBehind)
        // A phone that had turned the old switch off keeps it off (moved once into the packs engine, Packed.move).
        app.still.music.Packed.set("player.coverLight", null)
        prefs.edit().clear().putBoolean("np-cover", false).commit()
        app.still.music.Packed.move(prefs)
        Sound.init(ctx)
        assertFalse(Sound.coverBehind)
        app.still.music.Packed.set("player.coverLight", null)
        prefs.edit().clear().putBoolean("np-cover", true).commit()
        app.still.music.Packed.move(prefs)
        Sound.init(ctx)
        assertTrue(Sound.coverBehind)
    }

    /* --------------------------------------------------------- the pictures */

    private fun flat(c: Int, n: Int = 64) = IntArray(n * n) { c }

    private fun lum(p: Int) = BackdropMath.luminance(BackdropMath.linear(((p shr 16) and 255) / 255f), BackdropMath.linear(((p shr 8) and 255) / 255f), BackdropMath.linear((p and 255) / 255f))

    @Test fun theWordsKeepTheirContrastOnAnyCoverInEveryTheme() {
        val covers = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF00FF, 0xFF808080, 0xFFF5E6C8).map { it.toInt() }
        // A busy cover too: half white, half black stripes.
        val stripes = IntArray(64 * 64) { if ((it % 64) / 8 % 2 == 0) -1 else 0xFF000000.toInt() }
        for (name in listOf("oled", "dark", "light")) {
            val th = theme(name, true)
            val look = BackdropMath.look(th)
            val muted = BackdropMath.muted(th.c.text, th.c.muted)
            for (px in covers.map { flat(it) } + listOf(stripes)) {
                for (p in BackdropMath.picture(px, 64, 64, look)) {
                    val l = lum(p)
                    for (word in listOf(th.c.text, muted)) {
                        val c = BackdropMath.contrast(l, BackdropMath.luminance(word))
                        assertTrue("$name: ${"%.2f".format(c)}:1 on ${Integer.toHexString(p)}", c >= 4.5f)
                    }
                }
            }
        }
    }

    @Test fun colourStaysAndTheEdgesHaveNoRim() {
        val look = BackdropMath.look(theme("oled", true))
        // A bright red cover stays red (deep, not grey).
        val red = BackdropMath.picture(flat(0xFFFF2020.toInt()), 64, 64, look)
        val p = red[red.size / 2]
        assertTrue(((p shr 16) and 255) > 3 * ((p shr 8) and 255) + 20)
        // A flat cover is flat to the very edge: no dark band where the blur meets the border.
        val mid = (p shr 16) and 255
        for (i in listOf(0, BackdropMath.SIZE - 1, red.size - 1, red.size - BackdropMath.SIZE)) assertTrue(kotlin.math.abs(((red[i] shr 16) and 255) - mid) <= 2)
        // Black stays black in OLED.
        assertTrue(BackdropMath.picture(flat(0xFF000000.toInt()), 64, 64, look).all { (it and 0xFFFFFF) <= 0x010101 })
    }

    /** The average colour of an image's middle. */
    private fun ImageBitmap.middle(): Triple<Int, Int, Int> {
        val m = toPixelMap()
        var r = 0; var g = 0; var b = 0; var n = 0
        for (y in height / 3 until height * 2 / 3 step 4) for (x in width / 3 until width * 2 / 3 step 4) {
            val c = m[x, y]; r += (c.red * 255).toInt(); g += (c.green * 255).toInt(); b += (c.blue * 255).toInt(); n++
        }
        return Triple(r / n, g / n, b / n)
    }

    @Test fun eachSongGetsItsOwnCoversLight() {
        Fixtures.load()
        val look = BackdropMath.look(theme("oled", true))
        runBlocking {
            Backdrops.load(Fixtures.t("night-drive"), look, 1080)
            Backdrops.load(Fixtures.t("paper-moons"), look, 1080)
        }
        // Night Drive's cover is blue, Paper Moons' orange: so are their backdrops.
        val (r1, _, b1) = Backdrops.get("night-drive")!!.image!!.middle()
        val (r2, _, b2) = Backdrops.get("paper-moons")!!.image!!.middle()
        assertTrue("blue: $r1/$b1", b1 > r1)
        assertTrue("orange: $r2/$b2", r2 > b2)
        // Made once: asking again keeps the same picture.
        val first = Backdrops.get("night-drive")
        runBlocking { Backdrops.load(Fixtures.t("night-drive"), look, 1080) }
        assertTrue(first === Backdrops.get("night-drive"))
        // Another look (the light theme) makes it anew.
        runBlocking { Backdrops.load(Fixtures.t("night-drive"), BackdropMath.look(theme("light", false)), 1080) }
        assertFalse(first === Backdrops.get("night-drive"))
    }

    /* ------------------------------------------------------- Now Playing */

    private val deck = FakeDeck()
    private lateinit var ui: Ui

    private fun showPlayer() {
        val lib = Fixtures.load()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.previousId = "low-tide"
        deck.upNext = listOf("paper-moons", "satellites").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
    }

    /** The pictures are made off the main thread: wait for them. */
    private fun waitFor(id: String) = rule.waitUntil(5000) { Backdrops.get(id) != null }

    @Test fun offNothingIsMade() {
        Sound.useCoverBehind(false)
        showPlayer()
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        assertNull(Backdrops.get("night-drive"))
    }

    @Test fun onThePlayingSongAndItsNeighboursAreMade() {
        Sound.useCoverBehind(true)
        showPlayer()
        for (id in listOf("night-drive", "paper-moons", "low-tide")) waitFor(id)
        // The music moves on: the song after it is made too, ready before it can be uncovered.
        deck.next()
        rule.waitForIdle()
        waitFor("satellites")
        assertNotNull(Backdrops.get("satellites"))
    }

    /** One frame of [b] into a small picture: what the screen would show at its middle. */
    private fun frame(b: NowBackdrop, top: String, before: String?, after: String?, revealBefore: Float = 0f, revealAfter: Float = 0f): Triple<Int, Int, Int> {
        val img = ImageBitmap(60, 120)
        var out: Triple<Int, Int, Int>? = null
        rule.runOnIdle {
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(60f, 120f)) {
                drawRect(Color.Black)
                b.draw(this, top, before, after, revealBefore, revealAfter, Offset.Zero, Size(60f, 120f), 0f, Size(60f, 120f), 0f, 1f, Color.Black)
            }
            out = img.middle()
        }
        return out!!
    }

    private fun close(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>, tol: Int = 3) =
        kotlin.math.abs(a.first - b.first) <= tol && kotlin.math.abs(a.second - b.second) <= tol && kotlin.math.abs(a.third - b.third) <= tol

    @Test fun aSlideCarriesTheLightOverWithoutABlackOrOldFrame() {
        Fixtures.load()
        val look = BackdropMath.look(theme("oled", true))
        runBlocking { for (id in listOf("night-drive", "paper-moons")) Backdrops.load(Fixtures.t(id), look, 1080) }
        lateinit var b: NowBackdrop
        rule.mainClock.autoAdvance = false
        rule.setContent { val scope = rememberCoroutineScope(); b = androidx.compose.runtime.remember { NowBackdrop(scope) } }
        rule.waitForIdle()
        // At rest: the playing song's light, at once.
        val blue = frame(b, "night-drive", null, "paper-moons")
        assertEquals("night-drive", b.showing)
        val (r, _, bl) = blue
        assertTrue(bl > r)
        // Slid all the way: the next song glows in over it, partly.
        val slid = frame(b, "night-drive", null, "paper-moons", revealAfter = 1f)
        assertFalse(close(slid, blue))
        // It lands: the very next frame looks the same (no black, not the old song alone), then fades on.
        val landed = frame(b, "paper-moons", "night-drive", null)
        assertTrue("$slid then $landed", close(landed, slid))
        assertEquals("paper-moons", b.arriving)
        rule.mainClock.advanceTimeBy(BackdropMath.FADE_MS + 200L)
        rule.waitForIdle()
        val orange = frame(b, "paper-moons", "night-drive", null)
        assertEquals("paper-moons", b.showing)
        assertTrue(orange.first > orange.third)
        // A song whose picture is not made yet: the last light stays until it is.
        val waiting = frame(b, "satellites", "paper-moons", null)
        assertTrue(close(waiting, orange))
    }
}
