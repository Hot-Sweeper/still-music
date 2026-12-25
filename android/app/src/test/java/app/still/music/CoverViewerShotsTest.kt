package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The cover viewer as pictures for a person to look at: a mosaic's top right picture flying up (five frames),
 * pinched in, and flying back (five frames), in OLED and light; an artist's round face opening. Strips are the
 * frames side by side at half size. STILL_MUSIC_SHOTS names the folder (else build/shots).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverViewerShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    @Before fun setUp() { lib = Fixtures.load(); Covers.putFull("", null) }

    private fun show(theme: String) {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
    }

    private fun frame(): Bitmap = rule.onRoot().captureToImage().asAndroidBitmap()

    private fun strip(name: String, frames: List<Bitmap>) {
        val w = frames[0].width / 2; val h = frames[0].height / 2; val gap = 12
        val out = Bitmap.createBitmap(frames.size * w + (frames.size - 1) * gap, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.rgb(128, 128, 128))
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        frames.forEachIndexed { i, b -> c.drawBitmap(b, null, android.graphics.Rect(i * (w + gap), 0, i * (w + gap) + w, h), p) }
        out.captureRoboImage("$dir/$name.png")
    }

    /** Frames at these steps of 16 ms from the tap (0: the first frame, still in its place). */
    private fun frames(at: List<Int>): List<Bitmap> {
        val out = ArrayList<Bitmap>()
        var n = 0
        for (k in at) {
            while (n < k) { rule.mainClock.advanceTimeByFrame(); n++ }
            rule.waitForIdle()
            out += frame()
        }
        return out
    }

    private fun mosaic(theme: String) {
        show(theme); ui.select(Page.Library); rule.waitForIdle(); ui.push(Route.Playlist(Fixtures.playlistId))
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onAllNodesWithContentDescription("Cover")[1].performClick()
        rule.mainClock.advanceTimeByFrame()
        strip("viewer-open-$theme", frames(listOf(0, 3, 6, 10, 40)))
        // Pinched in round a point right of the middle: 1.9x.
        val f = ui.viewer.frame!!
        val c = Offset(f.width / 2f + 80f, f.height / 2f)
        rule.onRoot().performTouchInput { down(0, c + Offset(-120f, 0f)); down(1, c + Offset(120f, 0f)) }
        for (s in 1..10) rule.onRoot().performTouchInput { updatePointerTo(0, c + Offset(-120f - 11f * s, 0f)); updatePointerTo(1, c + Offset(120f + 11f * s, 0f)); move(16) }
        rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        frame().captureRoboImage("$dir/viewer-pinched-$theme.png")
        rule.onRoot().performTouchInput { up(1); up(0) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        assertTrue(ui.viewer.z > 1.5f)
        // A double tap back to fit.
        rule.onRoot().performTouchInput { down(0, c); up(0); advanceEventTime(80); down(0, c); up(0) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        if (theme == "oled") {
            val img = rule.onRoot().captureToImage().toPixelMap()
            val f2 = ui.viewer.frame!!
            val r = 14 * rule.activity.resources.displayMetrics.density
            fun bright(x: Float, y: Float) = img[x.toInt(), y.toInt()].let { maxOf(it.red, it.green, it.blue) }
            // Its corners look 14 dp at rest: 0.15 r in from both edges is still the dimmed page (as just outside the
            // picture), 0.6 r in is the picture.
            val page = bright(f2.left - 6f, f2.top + 0.15f * r)
            assertTrue("outside the round corner: ${bright(f2.left + 0.15f * r, f2.top + 0.15f * r)} vs $page", abs(bright(f2.left + 0.15f * r, f2.top + 0.15f * r) - page) < 0.03f)
            assertTrue("inside the round corner: ${bright(f2.left + 0.6f * r, f2.top + 0.6f * r)} vs $page", bright(f2.left + 0.6f * r, f2.top + 0.6f * r) > page + 0.1f)
        }
        rule.onRoot().performTouchInput { down(0, c + Offset(-150f, 0f)); down(1, c + Offset(150f, 0f)) }
        for (s in 1..10) rule.onRoot().performTouchInput { updatePointerTo(0, c + Offset(-150f - 12f * s, 0f)); updatePointerTo(1, c + Offset(150f + 12f * s, 0f)); move(16) }
        rule.onRoot().performTouchInput { up(1); up(0) }
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        rule.runOnUiThread { ui.viewer.close() }
        strip("viewer-close-$theme", frames(listOf(0, 3, 6, 10, 40)))
        assertTrue(ui.viewer.shown == null)
    }

    @Test fun mosaicOled() = mosaic("oled")
    @Test fun mosaicLight() = mosaic("light")

    @Test fun artistOled() {
        show("oled"); ui.push(Route.Artist("Mara Vale"))
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onAllNodesWithContentDescription("Cover")[0].performClick()
        rule.mainClock.advanceTimeByFrame()
        strip("viewer-artist-open-oled", frames(listOf(0, 3, 6, 10, 40)))
    }
}
