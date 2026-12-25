package app.still.music

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.NowLayout
import app.still.music.ui.NowWide
import app.still.music.ui.SLIDER
import app.still.music.ui.SPEED_ROW
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Speed and reverb in Now Playing: one under the other, each as wide as the scrubber's line, the name left and
 * the value right above the track; on a small phone too, clear of the controls and the device line. On a phone
 * on its side, too short for two lines, they sit side by side. Shots: STILL_MUSIC_SHOTS/speed-stack.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class SpeedStackTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/speed-stack"

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        Speed.usePerSong(false); Speed.usePerSongReverb(false)
        Speed.set(null, 0.85f); Speed.setReverb(null, 0.3f)
        Speed.useShown(true)
        deck.currentId = "night-drive"; deck.durationMs = 214_000; deck.position = 74_000; deck.playing = true
        deck.from = "Road trip"
        File(dir).mkdirs()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        settle()
    }

    @After fun tearDown() {
        Speed.useShown(false); Speed.set(null, 1f); Speed.setReverb(null, 0f)
    }

    private val dp get() = rule.density.density
    private fun settle() { repeat(12) { rule.mainClock.advanceTimeBy(100) }; rule.waitForIdle() }
    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/$name.png")

    /** The scrubber's line: its touch band reaches 12 dp past the line on each side. */
    private fun line(): Rect = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot.let { Rect(it.left + 12 * dp, it.top, it.right - 12 * dp, it.bottom) }

    private fun assertStacked(what: String) {
        val speed = bounds("speedSlider"); val reverb = bounds("reverbSlider"); val line = line()
        // Speed first, reverb under it, each edge to edge with the line.
        assertTrue("$what: speed $speed above reverb $reverb", speed.bottom <= reverb.top + 0.5f)
        for ((name, b) in listOf("speed" to speed, "reverb" to reverb)) {
            assertEquals("$what: $name left", line.left, b.left, 1f)
            assertEquals("$what: $name right", line.right, b.right, 1f)
            // The whole slider is its touch band: never under 30 dp.
            assertTrue("$what: $name band ${b.height / dp} dp", b.height / dp >= 30f - 0.5f)
        }
        // Clear of the controls above and the device line below, and on the screen.
        assertTrue("$what: controls ${bounds("transport")} over speed $speed", bounds("transport").bottom <= speed.top + 0.5f)
        assertTrue("$what: reverb $reverb over the bottom row ${bounds("nowBottomRow")}", reverb.bottom <= bounds("nowBottomRow").top + 0.5f)
        assertTrue("$what: device line", reverb.bottom <= bounds("deviceControl").top + 0.5f)
    }

    @Test fun oneUnderTheOtherAsWideAsTheLine() {
        assertStacked("default")
        assertEquals(SPEED_ROW, bounds("speedRow").height / dp, 0.5f)
        // Name left, value right, above the track.
        rule.onNodeWithTag("speedSlider", useUnmergedTree = true).fetchSemanticsNode().let { n ->
            assertEquals("Speed. Double tap for normal speed", n.config[SemanticsProperties.ContentDescription].single())
            assertEquals("0.85x", n.config[SemanticsProperties.StateDescription])
            assertTrue(n.config.contains(SemanticsActions.SetProgress))
        }
        rule.onNodeWithTag("reverbSlider", useUnmergedTree = true).fetchSemanticsNode().let { n ->
            assertEquals("Reverb. Double tap for no reverb", n.config[SemanticsProperties.ContentDescription].single())
            assertEquals("30%", n.config[SemanticsProperties.StateDescription])
        }
        // TalkBack reads the slider once: its name and value are not read again as words of their own.
        for (words in listOf("Speed", "0.85x", "Reverb", "30%"))
            assertTrue(words, rule.onAllNodes(hasAnyAncestor(hasTestTag("speedRow")) and hasText(words)).fetchSemanticsNodes().isEmpty())
        shot("now-default")
    }

    @Test fun theSlidersStillMoveAndReset() {
        // A double tap anywhere on the band: back to the default.
        rule.onNodeWithTag("reverbSlider").performTouchInput { doubleClick(center) }
        settle()
        assertEquals(0f, Speed.reverbOf("night-drive"))
        // Over to the left end of the speed line, from its name: the whole slider is the band.
        rule.onNodeWithTag("speedSlider").performTouchInput { swipeLeft(startX = centerX, endX = left - 40f, durationMillis = 300) }
        settle()
        assertEquals(0.5f, Speed.of("night-drive"))
        rule.onNodeWithTag("speedSlider").performTouchInput { doubleClick(center) }
        settle()
        assertEquals(1f, Speed.of("night-drive"))
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h740dp-xxhdpi")
    fun aSmallPhone() {
        assertStacked("w320dp-h740dp")
        // The cover gives way, not the rows: still a real cover.
        assertTrue("cover ${bounds("big:night-drive").width / dp} dp", bounds("big:night-drive").width / dp >= 160f)
        shot("now-w320dp-h740dp")
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h740dp-xxhdpi")
    fun aSmallPhoneHeld() {
        // Held: the track thickens, the value shows, nothing moves.
        val before = bounds("reverbSlider")
        rule.onNodeWithTag("speedSlider").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(30f * dp, 0f)) }
        settle()
        shot("now-w320dp-h740dp-held")
        rule.onNodeWithTag("speedSlider").performTouchInput { up() }
        assertEquals(before, bounds("reverbSlider"))
    }

    @Test @Config(qualifiers = "en-rUS-w915dp-h412dp-land-xxhdpi")
    fun aPhoneOnItsSideHasThemSideBySide() {
        val speed = bounds("speedSlider"); val reverb = bounds("reverbSlider")
        assertEquals(speed.top, reverb.top, 0.5f)
        assertTrue(speed.right <= reverb.left)
        assertTrue("bands ${speed.height / dp}", speed.height / dp >= 30f - 0.5f)
        assertTrue(reverb.bottom <= bounds("nowBottomRow").top + 0.5f)
        assertTrue(bounds("transport").bottom <= speed.top + 0.5f)
        shot("now-land")
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h800dp-land-xhdpi")
    fun aTabletHasThemStacked() {
        assertStacked("tablet")
        shot("now-tablet")
    }

    @Test fun theLayoutsLeaveRoom() {
        // Upright, at 320 x 740 dp: the rows all fit with a real cover.
        val small = NowLayout.of(320f, 740f, 24f, 48f, 1f, extra = SPEED_ROW)
        assertTrue("${small.cover}", small.cover >= 160f)
        assertEquals(80f, SPEED_ROW, 0f)
        assertEquals(40f, SLIDER, 0f)
        // Wide: stacked when the controls stay whole, side by side on a phone on its side.
        assertTrue(NowWide.of(1280f, 800f, 24f, 0f, 0f, 1f, speed = true).stacked)
        assertFalse(NowWide.of(915f, 412f, 24f, 0f, 44f, 1f, speed = true).stacked)
        assertTrue(NowWide.of(915f, 412f, 24f, 0f, 44f, 1f, speed = true).controls >= NowWide.CONTROLS_MIN)
    }
}
