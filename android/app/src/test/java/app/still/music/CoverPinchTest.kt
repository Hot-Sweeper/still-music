package app.still.music

import android.graphics.Bitmap
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class CoverPinchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val song = "paper-moons"

    private fun open(): Rect {
        val library = Fixtures.load()
        deck.currentId = song
        deck.durationMs = 187_000
        deck.upNext = listOf(QueueEntry("night-drive", 1, false))
        rule.setContent { StillMusicUi(deck, library, "oled") { ui = it } }
        rule.runOnIdle { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        return bounds()
    }

    // Include the part beyond the glass so an off-centre pinch can be checked in both layouts.
    private fun bounds(): Rect {
        val c = rule.onNodeWithTag("big:$song", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.coordinates
        return Rect(c.localToRoot(Offset.Zero), c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat())))
    }

    private fun checkRest(before: Rect) {
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertTrue(deck.calls.toString(), deck.calls.isEmpty())
        assertFalse(ui.library.isLiked(song))
        assertEquals(1f, ui.expand.value, 0f)
        assertEquals(before, bounds())
    }

    private fun inspect(wide: Boolean = false, reduced: Boolean = false) {
        if (reduced) Settings.Global.putFloat(rule.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val before = open()
        val point = Offset(-0.1f, -0.07f) * before.width
        val from = before.center + point
        val to = from + (if (wide) Offset(0.35f, 0.25f) else Offset(0.25f, 0.26f)) * before.width
        val half = Offset(before.width * 0.1f, 0f)
        rule.onRoot().performTouchInput {
            down(0, from - half)
            down(1, from + half)
            updatePointerTo(0, to - half * 1.6f)
            updatePointerTo(1, to + half * 1.6f)
            move(16)
        }
        rule.mainClock.advanceTimeByFrame()
        val held = bounds()
        assertEquals(before.width * 1.6f, held.width, 2f)
        assertEquals(before.height * 1.6f, held.height, 2f)
        assertTrue("anchor moved: $held", (held.center + point * 1.6f - to).getDistance() < 2f)
        if (!reduced) {
            val dir = System.getProperty("still.shots")
            val name = if (wide) "wide" else "portrait"
            rule.onRoot().captureRoboImage("$dir/cover-pinch-$name-oled.png")
        }
        rule.onRoot().performTouchInput { up(1) }
        rule.mainClock.advanceTimeBy(80)
        val returning = bounds()
        if (reduced) assertEquals(before, returning)
        else assertTrue("returning: $returning", returning.width > before.width && returning.width < held.width)
        // The finger left behind must never pull the player down or skip.
        rule.onRoot().performTouchInput { moveTo(0, before.bottomLeft); up(0) }
        checkRest(before)
    }

    @Test fun pinchAndPanReturnOnFirstLift() = inspect()

    @Test @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun wideCoverReachesAcrossTheControls() = inspect(wide = true)

    @Test fun reducedMotionStillZoomsAndResetsWithoutTravel() = inspect(reduced = true)

    @Test fun zoomHasResistanceBelowFitAndStopsAtFourTimes() {
        val before = open()
        val side = Offset(before.width * 0.06f, 0f)
        rule.onRoot().performTouchInput {
            down(0, before.center - side)
            down(1, before.center + side)
        }
        fun spread(factor: Float): Float {
            rule.onRoot().performTouchInput {
                updatePointerTo(0, before.center - side * factor)
                updatePointerTo(1, before.center + side * factor)
                move(16)
            }
            rule.mainClock.advanceTimeByFrame()
            return bounds().width / before.width
        }
        assertEquals(0.8f, spread(0.5f), 0.01f)
        assertEquals(4f, spread(6f), 0.01f)
        rule.onRoot().performTouchInput { up(0); up(1) }
        checkRest(before)
    }

    @Test fun enlargedCoverUsesTheOriginalAndReleasesItAtRest() {
        val before = open()
        val c = before.center
        val image = Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888)
        image.eraseColor(android.graphics.Color.BLUE)
        Covers.putFull(song, image.asImageBitmap())
        fun blue() = rule.onRoot().captureToImage().toPixelMap()[c.x.toInt(), c.y.toInt()].blue
        try {
            val side = Offset(before.width * 0.1f, 0f)
            rule.onRoot().performTouchInput {
                down(0, c - side)
                down(1, c + side)
                updatePointerTo(0, c - side * 2f)
                updatePointerTo(1, c + side * 2f)
                move(16)
            }
            // The zoom draws on the first frame. The original loads after that composition.
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(100)
            assertEquals(1f, blue(), 0.01f)
            rule.onRoot().performTouchInput { up(0); up(1) }
            checkRest(before)
            assertTrue(blue() < 0.9f)
        } finally { Covers.putFull(song, null) }
    }

    @Test fun secondFingerCancelsAnArmedSkip() {
        val before = open()
        val side = Offset(before.width * 0.25f, 0f)
        rule.onRoot().performTouchInput {
            down(0, before.center + side)
            moveTo(0, before.center - side, 80)
            down(1, before.center + side)
            updatePointerTo(0, before.center - side * 1.6f)
            updatePointerTo(1, before.center + side * 1.6f)
            move(16)
        }
        rule.mainClock.advanceTimeBy(600)
        assertEquals(before.width * 1.6f, bounds().width, 2f)
        rule.onRoot().performTouchInput { up(0); up(1) }
        checkRest(before)
    }
}
