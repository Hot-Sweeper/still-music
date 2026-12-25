package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.audio.LevelRing
import app.still.music.ui.BounceMath
import app.still.music.ui.CoverBounceRow
import app.still.music.ui.CoverBounceSetting
import app.still.music.ui.RestMath
import app.still.music.ui.SongClock
import app.still.music.ui.StillMusicUi
import app.still.kit.StillThemed
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * The cover bounces to the song's kicks as on the desktop (December 2026): the kick map the page
 * finds with the desktop's own impacts.js (fixtures from android/tools/impacts-fixtures.mjs), read the way
 * impacts.js pulseAt reads it, followed by the peak-aligned spring; on the screen it follows the song's place,
 * this phone's or another device's, and stays still paused, Off, or with less motion.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverBounceTest {
    @get:Rule val rule = createComposeRule()
    private val fixtures = JSONObject(File("src/test/resources/impacts-fixtures.json").readText()).getJSONArray("cases")
    private fun case(i: Int) = fixtures.getJSONObject(i)
    private fun map(i: Int) = KickMap.parse(case(i).getJSONObject("map"))!!
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/bounce"

    @Before fun setUp() { Kicks.reset(); Toasts.dismiss(); CoverBounceSetting.use(1f) }
    @After fun tearDown() {
        Kicks.reset(); CoverBounceSetting.use(1f)
        android.provider.Settings.Global.putFloat(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    /* ------------------------------------------------------ the desktop's numbers */

    @Test fun theDesktopFindsAKickEveryHalfSecondAt120Bpm() {
        val c = case(0)
        val kicks = c.getJSONArray("kicks")
        assertEquals(32, kicks.length())
        // Kicks every 500 ms from 0.25 s (the desktop's own times, within its 12 ms frames).
        for (i in 0 until kicks.length()) assertEquals("kick $i", 0.25 + 0.5 * i, kicks.getDouble(i), 0.012)
        assertEquals(120.0, c.getDouble("bpm"), 0.05)
        val m = map(0)
        assertEquals(32, m.hits)
        assertEquals(120.0, m.bpm!!, 0.05)
        assertEquals(60.0, m.w, 0.0)
        // A song without kicks: nothing to follow, the cover stays still.
        val none = map(1)
        assertEquals(0, none.hits)
        for (t in listOf(0.0, 1.0, 5.25)) assertEquals(0.0, none.pulseAt(t), 0.0)
    }

    @Test fun theCurveIsTheDesktopsPulseAt() {
        val pulse = case(0).getJSONArray("pulse")
        val m = map(0)
        var worst = 0.0
        // In order, as the frames ask...
        for (i in 0 until pulse.length()) {
            val p = pulse.getJSONArray(i)
            worst = maxOf(worst, abs(m.pulseAt(p.getDouble(0)) - p.getDouble(1)))
        }
        // ...and in any order (seeks): the same values.
        val rnd = java.util.Random(4)
        repeat(400) {
            val p = pulse.getJSONArray(rnd.nextInt(pulse.length()))
            worst = maxOf(worst, abs(m.pulseAt(p.getDouble(0)) - p.getDouble(1)))
        }
        println("pulseAt, largest difference to the desktop: $worst")
        assertTrue("pulseAt off by $worst", worst < 2e-3)
        // It peaks just after each kick, near the top, and winds up just before it.
        val peak = (0..20).map { 3.25 + it * 0.005 }.maxBy { m.pulseAt(it) }
        assertTrue("peak at $peak", peak in 3.26..3.33)
        assertTrue(m.pulseAt(peak) > 0.8)
        assertTrue(m.pulseAt(3.23) < 0.0)
    }

    @Test fun theSpringMatchesTheJavascriptClockReference() {
        val c = case(0)
        val m = map(0)
        val rows = c.getJSONArray("spring")
        val s = BounceMath.Spring()
        var worstX = 0.0; var worstK = 0.0
        for (i in 0 until rows.length()) {
            val r = rows.getJSONArray(i)
            val playing = i < 120
            BounceMath.step(s, m, r.getDouble(0), 1 / 60.0, playing)
            worstX = maxOf(worstX, abs(s.x - r.getDouble(1)))
            worstK = maxOf(worstK, abs(s.k - r.getDouble(2)))
        }
        println("spring, largest difference to the JavaScript reference: x $worstX, k $worstK")
        assertTrue("x off by $worstX", worstX < 2e-3)
        assertTrue("k off by $worstK", worstK < 1e-6)
        // The scale: 1 + x * 0.095 at 100 %, twice the motion at Strong, none at Off.
        assertEquals(1.095f, BounceMath.scale(1.0, 1f), 1e-6f)
        assertEquals(1.19f, BounceMath.scale(1.0, 2f), 1e-6f)
        assertEquals(1f, BounceMath.scale(0.8, 0f), 0f)
    }

    @Test fun theClockRunsOnAndEasesOntoEachReading() {
        val c = SongClock()
        assertEquals(10.0, c.at(10.0, 0.016, true), 0.0)
        // Readings that come in steps (a report now and then): it runs on smoothly by itself.
        var t = 0.0
        repeat(30) { t = c.at(10.0, 0.016, true) }
        assertTrue("at $t", t > 10.0 && t < 10.0 + 30 * 0.016)
        val c2 = SongClock()
        c2.at(20.0, 0.016, true)
        // A reading 40 ms off: no jump, it eases there.
        val a = c2.at(20.016 + 0.04, 0.016, true)
        assertTrue("moved ${a - 20.0}", a - 20.0 < 0.03)
        repeat(60) { c2.at(20.056 + (it + 1) * 0.016, 0.016, true) }
        assertEquals(20.056 + 61 * 0.016, c2.at(20.056 + 61 * 0.016, 0.016, true), 0.003)
        // A seek: at once.
        assertEquals(80.0, c2.at(80.0, 0.016, true), 0.0)
        // Paused: the reading as it is.
        assertEquals(81.0, c2.at(81.0, 0.016, false), 0.0)
    }

    /** Each song is found once, the playing one first, then the next; kept as small JSON by id and file, read back from there. */
    @Test fun eachSongIsFoundOnceAndKept() {
        val lib = Fixtures.load()
        val a = lib.now.track("night-drive")!!
        val b = lib.now.track("satellites")!!
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        Kicks.finder = { src -> asked += (src as ImpactsWeb.Source.Stream).url; case(0).getJSONObject("map") }
        Kicks.want(listOf(a, b))
        val until = System.currentTimeMillis() + 5000
        while ((Kicks.of(a) == null || Kicks.of(b) == null) && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(listOf(Sync.songUrl(a.id), Sync.songUrl(b.id)), asked.toList())
        assertEquals(32, Kicks.of(a)!!.hits)
        val kept = Kicks.cached(a)!!
        assertEquals(case(0).getJSONObject("map").getInt("v"), kept.getInt("v"))
        val bytes = kept.toString().length
        println("kept: $bytes bytes for ${kept.getInt("n")} hits")
        assertTrue(bytes < 32 * 120)
        // Forgotten in memory, it comes back from the cache without being found again.
        Kicks.put(a, null)
        Kicks.want(listOf(a))
        val until2 = System.currentTimeMillis() + 5000
        while (Kicks.of(a) == null && System.currentTimeMillis() < until2) Thread.sleep(10)
        assertNotNull(Kicks.of(a))
        assertEquals(2, asked.size)
    }

    /* ---------------------------------------------------------- on the screen */

    private val local = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library

    /** Another device plays: the same deck, but its place and play come from the session. */
    private class Remote(val d: FakeDeck) : Deck by d { override val playingOn = Device("desk-1", "Desk", "computer") }

    private fun show(deck: Deck = local, playing: Boolean = true, at: Long = 1000, preview: Boolean = false) {
        lib = Fixtures.load()
        local.currentId = if (preview) Previews.idOf(Fixtures.found()[2]) else "night-drive"
        local.durationMs = 214_000
        local.position = at
        local.previousId = "low-tide"
        local.playing = playing
        local.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        Kicks.put(lib.now.track("night-drive")!!, map(0))
        // Frames only as the test gives them: a playing bounce asks for one every frame, so Compose is never idle by itself.
        rule.mainClock.autoAdvance = false
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.mainClock.advanceTimeBy(32)
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.mainClock.advanceTimeBy(32)
        rule.waitForIdle()
    }

    private fun rect(): Rect = rule.onAllNodes(hasTestTag("big:${local.currentId}")).fetchSemanticsNodes().first().boundsInRoot

    /** Frames of 16 ms, the song's place moving with them while it plays; the cover's width each frame, with the place. */
    private fun run(ms: Long): List<Pair<Long, Float>> {
        val out = ArrayList<Pair<Long, Float>>()
        repeat((ms / 16).toInt()) {
            if (local.playing) local.position += 16
            rule.mainClock.advanceTimeBy(16)
            rule.waitForIdle()
            out += local.position to rect().width
        }
        return out
    }

    /** The cover's width at rest, as laid out (no bounce). */
    private fun restWidth(): Float {
        val r = rect()
        return r.width
    }

    private fun assertBouncesOnTheKicks(frames: List<Pair<Long, Float>>, rest: Float) {
        val peak = frames.maxBy { it.second }
        val ratio = peak.second / rest
        println("peak ${"%.4f".format(ratio)} at ${peak.first} ms")
        assertTrue("peaked at $ratio", ratio > 1.06 && ratio < 1.1)
        // Peak within one 16 ms display frame of the click (0.25 s + n * 0.5 s).
        val afterKick = (peak.first % 500) - 250
        assertTrue("peak $afterKick ms after its kick", afterKick in -16..16)
        // Before each kick it winds up below rest.
        assertTrue(frames.minOf { it.second } < rest - 0.5f)
    }

    @Test fun aPluginPreviewBouncesFromItsStreamWithoutBeingKept() {
        CoverBounceSetting.use(0f)
        show(preview = true)
        val preview = lib.now.track(local.currentId)!!
        assertTrue(preview.preview)
        withSongStream { requests ->
            local.upNext = emptyList()
            run(200)
            val rest = restWidth()
            CoverBounceSetting.use(1f)
            run(32)
            val until = System.currentTimeMillis() + 5000
            while (Kicks.of(preview) == null && System.currentTimeMillis() < until) Thread.sleep(10)
            assertEquals(listOf("/api/web/stream/Qwerty01234?t=test%2Bkey"), requests.toList())
            assertEquals(32, Kicks.of(preview)!!.hits)
            assertTrue(Kicks.cached(preview) == null)
            assertTrue(preview.id !in lib.now.byId && preview.id !in lib.now.history)
            run(1500)
            captureStrip("preview-bounce-strip")
            assertBouncesOnTheKicks(run(1000), rest)
        }
    }

    @Test fun playingHereItBouncesOnTheKicksAndPausedItSettles() {
        CoverBounceSetting.use(0f)
        show()
        run(200)
        val rest = restWidth()
        CoverBounceSetting.use(1f)
        rule.waitForIdle()
        // It comes in over about half a second, then follows the kicks.
        run(1500)
        assertBouncesOnTheKicks(run(1000), rest)
        // Paused: the motion eases out and the cover rests (NowRest: 0.91), then nothing moves.
        local.playing = false
        run(2000)
        assertEquals(rest * RestMath.COVER, rect().width, 0.6f)
        val still = run(500).map { it.second }
        assertTrue(still.all { abs(it - still[0]) < 0.01f })
    }

    @Test fun theCoverUsesTheOutputClockEvenWhenTheControllerIsStale() {
        val controller = object : Deck by local { override fun positionMs() = 1000L }
        val clock = VisualClock()
        val source = LiveLevels.Source(LevelRing(), { local.playing }, {
            // The renderer reports just once a second. The test advances local.position every frame.
            val report = local.position / 1000 * 1000
            clock.renderedAtMs = report
            clock.positionMs(report, 1f, local.position)
        }, { local.currentId })
        LiveLevels.add(source)
        try {
            CoverBounceSetting.use(0f)
            show(controller)
            run(200)
            val rest = restWidth()
            CoverBounceSetting.use(1f)
            rule.waitForIdle()
            run(1500)
            assertBouncesOnTheKicks(run(1000), rest)
        } finally {
            LiveLevels.remove(source)
        }
    }

    @Test fun anotherDevicePlayingItBouncesToThatDevicesPlace() {
        CoverBounceSetting.use(0f)
        show(Remote(local))
        run(200)
        val rest = restWidth()
        CoverBounceSetting.use(1f)
        rule.waitForIdle()
        run(1500)
        assertBouncesOnTheKicks(run(1000), rest)
        // A report a little off (40 ms) never makes it jump: no frame moves more than the bounce itself does.
        val before = run(200)
        local.position += 40
        val after = run(200)
        val steps = (before + after).zipWithNext { a, b -> abs(b.second - a.second) }
        val biggest = before.zipWithNext { a, b -> abs(b.second - a.second) }.max()
        assertTrue("a step of ${steps.max()} against ${biggest}", steps.max() <= biggest * 1.25f + 0.5f)
    }

    @Test fun offItStaysStill() {
        CoverBounceSetting.use(0f)
        show()
        val w = run(2500).map { it.second }
        assertTrue(w.all { abs(it - w[0]) < 0.01f })
    }

    @Test fun lessMotionItStaysStill() {
        android.provider.Settings.Global.putFloat(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        val w = run(2500).map { it.second }
        assertTrue(w.all { abs(it - w[0]) < 0.01f })
    }

    @Test fun noKicksFoundItStaysStill() {
        show()
        rule.runOnUiThread { Kicks.put(lib.now.track("night-drive")!!, map(1)) }
        val w = run(2500).map { it.second }
        assertTrue(w.all { abs(it - w[0]) < 0.01f })
    }

    /* ------------------------------------------------------------ pictures */

    /** The cover over one kick (at 3.25 s): the wind-up, the hit, the release. One strip, left to right. */
    @Test fun shotStripOverOneKick() {
        show(at = 1500)
        run(1500) // to 3.0 s, the motion fully in
        captureStrip("cover-bounce-strip")
    }

    private fun captureStrip(name: String) {
        val rest = rect()
        val pad = rest.width * 0.08f
        val box = android.graphics.Rect((rest.left - pad).toInt(), (rest.top - pad).toInt(), (rest.right + pad).toInt(), (rest.bottom + pad).toInt())
        val at = listOf(3150L, 3214L, 3246L, 3278L, 3310L, 3358L, 3438L, 3550L)
        val shots = ArrayList<Bitmap>()
        for (t in at) {
            while (local.position < t) run(16)
            val img = rule.onRoot().captureToImage().asAndroidBitmap()
            // The cover and room round it for the bounce, within the screen.
            val l = box.left.coerceAtLeast(0); val t0 = box.top.coerceAtLeast(0)
            shots += Bitmap.createBitmap(img, l, t0, minOf(box.right, img.width) - l, minOf(box.bottom, img.height) - t0)
        }
        val scale = 0.4f
        val w = (shots[0].width * scale).toInt(); val h = (shots[0].height * scale).toInt()
        val strip = Bitmap.createBitmap(w * shots.size, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(strip)
        shots.forEachIndexed { i, b -> c.drawBitmap(Bitmap.createScaledBitmap(b, w, h, true), (i * w).toFloat(), 0f, null) }
        File(dir).mkdirs()
        strip.captureRoboImage("$dir/$name.png")
        println("strip at ${at.joinToString()} ms: ${File(dir, "$name.png").absolutePath}")
        // The middle frames are the bigger ones.
        assertNotNull(strip)
    }

    @Test fun shotSettingsRow() {
        rule.setContent { StillThemed("oled") { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(app.still.kit.LocalStill.current.canvas)) { CoverBounceRow() } } }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/settings-row-oled.png")
    }
}
