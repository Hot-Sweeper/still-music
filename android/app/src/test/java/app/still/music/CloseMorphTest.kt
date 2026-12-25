package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import org.robolectric.ParameterizedRobolectricTestRunner
import app.still.music.ui.StillMusicUi
import app.still.kit.StillTokens
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Now Playing closing into the mini player's pill, and opening out of it, frame by frame and
 * pixel by pixel: from the first frame of the gesture to rest the cover is the playing song's
 * own picture, never a skeleton, an empty place, another song's cover or another picture of
 * the same song (a smaller copy that looks different, a drawn stand-in).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CloseMorphTest(private val layout: NavLayout) {
    companion object {
        /** The pill sits above a bar or, with none, at the bottom on its own: the morph is checked in every layout. */
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun layouts() = NavLayout.entries.map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.previousId = "low-tide"
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour").mapIndexed { i, id -> QueueEntry(id, i + 1, i < 2) }
        // The pill's own small copy of the cover is another picture (as a cover drawn from the
        // sound at the pill's size, or a small copy made apart, can be): the old way showed it
        // the moment the pill took over. Now Playing's picture is the only one that may show.
        Covers.put("night-drive", 160, flat(0xFFE8590C.toInt()))
        Covers.put("satellites", 160, flat(0xFF2F9E44.toInt()))
        Nav.use(layout)
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun flat(c: Int): ImageBitmap {
        val b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(0f, 0f, 160f, 160f, Paint().apply { color = c })
        return b.asImageBitmap()
    }

    private val dp get() = rule.density.density
    private fun size() = rule.onRoot().fetchSemanticsNode().size

    /** The average colour of the middle of [r] (35 to 65 % each way) in [img]. */
    private fun middle(img: ImageBitmap, r: Rect): IntArray {
        val m = img.toPixelMap()
        val sum = IntArray(3); var n = 0
        val x0 = (r.left + r.width * 0.35f).toInt(); val x1 = (r.left + r.width * 0.65f).toInt()
        val y0 = (r.top + r.height * 0.35f).toInt(); val y1 = (r.top + r.height * 0.65f).toInt()
        for (y in y0..y1 step 2) for (x in x0..x1 step 2) {
            if (x < 0 || y < 0 || x >= m.width || y >= m.height) continue
            val c = m[x, y]; sum[0] += (c.red * 255).toInt(); sum[1] += (c.green * 255).toInt(); sum[2] += (c.blue * 255).toInt(); n++
        }
        return IntArray(3) { sum[it] / maxOf(n, 1) }
    }

    /** What the song's own picture (Now Playing's) looks like in the middle. */
    private fun own(id: String): IntArray {
        val img = Covers.cached(id, 1080)!!
        val b = img.asAndroidBitmap()
        return middle(img, Rect(0f, 0f, b.width.toFloat(), b.height.toFloat()))
    }

    private fun far(a: IntArray, b: IntArray) = (0..2).maxOf { abs(a[it] - b[it]) }

    private fun rect(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    /** This frame: the place the playing cover is drawn (Now Playing's while it is open at all, else the pill's) and the colour there. */
    private fun look(id: String): Pair<Rect, IntArray> {
        val r = (if (ui.expand.value > 0f) rect("big:$id") else rect("miniCover:$id"))!!
        return r to middle(rule.onRoot().captureToImage(), r)
    }

    private class Frame(val time: Long, val e: Float, val song: String, val where: Rect, val colour: IntArray)

    private fun frame(frames: MutableList<Frame>) {
        rule.mainClock.advanceTimeByFrame()
        val id = deck.currentId!!
        val (r, c) = look(id)
        frames += Frame(rule.mainClock.currentTime, ui.expand.value, id, r, c)
    }

    /** Every frame shows the song's own picture: close to it, and closer to it than to any other picture there could be. */
    private fun assertOnePicture(frames: List<Frame>) {
        val others = listOf("low-tide", "satellites", "paper-moons", "night-drive").associateWith { own(it) } +
            mapOf("small copy" to intArrayOf(0xE8, 0x59, 0x0C), "small copy 2" to intArrayOf(0x2F, 0x9E, 0x44), "empty" to intArrayOf(0, 0, 0), "skeleton" to intArrayOf(30, 30, 30))
        frames.forEachIndexed { i, f ->
            val want = own(f.song)
            val d = far(f.colour, want)
            val nearest = others.minBy { far(f.colour, it.value) }.key
            println("$i e=${"%.3f".format(f.e)} ${f.song} at ${f.where.left.toInt()},${f.where.top.toInt()} ${f.where.width.toInt()}px colour ${f.colour.toList()} want ${want.toList()} off $d nearest $nearest")
            assertTrue("frame $i (e ${f.e}): ${f.colour.toList()} is not ${f.song}'s picture ${want.toList()} (nearest: $nearest)", d <= 16 && nearest == f.song)
        }
    }

    private fun openPlayer() {
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
    }

    /** Lets the player come to rest frame by frame, at most [max] frames. */
    private fun toRest(frames: MutableList<Frame>, max: Int = 150) {
        var still = 0
        repeat(max) {
            if (still >= 4) return
            val e0 = ui.expand.value
            frame(frames)
            still = if (ui.expand.value == e0 && (e0 == 0f || e0 == 1f)) still + 1 else 0
        }
    }

    @Test fun closingIntoThePillIsOnePictureEveryFrame() {
        openPlayer()
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Frame>()
        val from = Offset(size().width * 0.5f, size().height * 0.3f)
        rule.onRoot().performTouchInput { down(from) }
        frame(frames)
        repeat(16) { rule.onRoot().performTouchInput { moveBy(Offset(0f, 28f * dp), 16) }; frame(frames) }
        rule.onRoot().performTouchInput { up() }
        toRest(frames)
        rule.mainClock.autoAdvance = true
        assertEquals(0f, ui.expand.value, 0f)
        assertTrue("it went through the whole way", frames.any { it.e in 0.2f..0.8f } && frames.count { it.e == 0f } >= 3)
        assertOnePicture(frames)
    }

    @Test fun aQuickFlickDownIsOnePictureToo() {
        openPlayer()
        // Memory has let the big picture go meanwhile (it is full): the one on screen is still found.
        Covers.forget("night-drive", 1080)
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Frame>()
        val from = Offset(size().width * 0.5f, size().height * 0.3f)
        rule.onRoot().performTouchInput { down(from) }
        frame(frames)
        repeat(4) { rule.onRoot().performTouchInput { moveBy(Offset(0f, 30f * dp), 8) }; frame(frames) }
        rule.onRoot().performTouchInput { up() }
        toRest(frames)
        rule.mainClock.autoAdvance = true
        assertEquals(0f, ui.expand.value, 0f)
        assertOnePicture(frames)
    }

    @Test fun openingOutOfThePillIsOnePictureEveryFrame() {
        // The pill has been showing for a while: its picture is the one that opens out.
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Frame>()
        val pill = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput { down(Offset(pill.left + 120 * dp, pill.center.y)) }
        frame(frames)
        repeat(16) { rule.onRoot().performTouchInput { moveBy(Offset(0f, -30f * dp), 16) }; frame(frames) }
        rule.onRoot().performTouchInput { up() }
        toRest(frames)
        rule.mainClock.autoAdvance = true
        assertEquals(1f, ui.expand.value, 0f)
        assertTrue(frames.first().e == 0f && frames.any { it.e in 0.2f..0.8f })
        assertOnePicture(frames)
    }

    @Test fun theSongChangingWhileItClosesBlendsIntoThePill() {
        openPlayer()
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Frame>()
        val from = Offset(size().width * 0.5f, size().height * 0.3f)
        rule.onRoot().performTouchInput { down(from) }
        frame(frames)
        repeat(8) { rule.onRoot().performTouchInput { moveBy(Offset(0f, 30f * dp), 16) }; frame(frames) }
        // The song plays out mid gesture: the next one plays.
        val changedAt = rule.mainClock.currentTime
        deck.next()
        repeat(8) { rule.onRoot().performTouchInput { moveBy(Offset(0f, 30f * dp), 16) }; frame(frames) }
        rule.onRoot().performTouchInput { up() }
        toRest(frames)
        rule.mainClock.autoAdvance = true
        assertEquals("satellites", deck.currentId)
        assertTrue(frames.last().song == "satellites" && frames.last().e == 0f)
        val change = frames.indexOfFirst { it.song == "satellites" }
        assertOnePicture(frames.take(change))
        // The picture continues to blend as it shrinks, without a second fade or
        // a cut on reaching the pill. Check every frame against the two originals.
        val before = own("night-drive")
        val after = own("satellites")
        frames.drop(change).forEachIndexed { i, frame ->
            // Touch injection also moves the Compose clock. The first frame composes
            // the new card and the next starts the animation.
            val elapsed = frame.time - changedAt - 32L
            val t = (elapsed.toFloat() / StillTokens.segmentSlideMs).coerceIn(0f, 1f)
            val alpha = StillTokens.easeOut.transform(t)
            val out = (elapsed.toFloat() / StillTokens.sheetEnterMs).coerceIn(0f, 1f)
            val old = 1f - StillTokens.ease.transform(((out - 0.3f) / 0.7f).coerceAtLeast(0f))
            val want = IntArray(3) { (before[it] * old * (1f - alpha) + after[it] * alpha).toInt() }
            assertTrue("frame $i at $elapsed: ${frame.colour.toList()} expected ${want.toList()}", far(frame.colour, want) <= 16)
        }
        assertOnePicture(frames.takeLast(1))
    }
}
