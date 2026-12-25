package app.still.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.audio.LevelRing
import app.still.music.ui.BarsMath
import app.still.music.ui.LiveBars
import app.still.music.ui.LiveSeen
import app.still.music.ui.drawLiveBars
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The playing bars on screen: they draw what the deck's levels say at the position the
 * player hears, ask for frames (and keep the taps listening) only while the song plays
 * in sight, sink to the three low dots when paused, and stop at once when hidden.
 * A missing remote session or the switch off brings back the gentle loop. And a strip
 * of pictures at a few levels.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBarsTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots") ?: "build/shots"

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    private var playing = false
    private var positionMs = 0L
    private val ring = LevelRing()

    /** What the bars show now: drawn once (a picture forces the drawing), then their shares of the box. */
    private fun seen(): List<Float> { rule.onRoot().captureToImage(); return LiveSeen.bars.toList() }

    /** A change made here reaches the screen once Compose has taken it in (idle), then [ms] of frames pass. */
    private fun after(ms: Long) { rule.waitForIdle(); rule.mainClock.advanceTimeBy(ms) }

    @Before fun setUp() {
        LiveLevels.resetForTest()
        if (!LiveLevels.rows) LiveLevels.useRows(true)
        ring.tone(70)
        LiveLevels.add(LiveLevels.Source(ring, { playing }, { positionMs }))
    }

    @After fun tearDown() = LiveLevels.resetForTest()

    @Test fun barsReadTheLevelsAndRestWhenPausedOrHidden() {
        rule.mainClock.autoAdvance = false
        val owner = Owner()
        var shownPlaying by mutableStateOf(true)
        playing = true
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.background(Color.Black)) { LiveBars(shownPlaying, Color.White, size = 40.dp) }
            }
        }
        // Playing: the bass bar stands tall, mids and highs stay low; the taps are asked to listen.
        repeat(30) { positionMs += 16; rule.mainClock.advanceTimeBy(16) }
        assertEquals(1, LiveLevels.watching)
        seen().let { assertTrue("$it", it[0] > 0.6f && it[1] < 0.3f && it[2] < 0.3f) }
        // Where the levels go, the bars go: past the song's four seconds nothing is heard and they sink.
        positionMs = 20_000L
        after(1500)
        seen().let { assertTrue("$it", it[0] < 0.3f) }
        positionMs = 1000L

        // Paused: nobody listens, the bars sink to the dots and the frames stop.
        playing = false; shownPlaying = false
        after(3000)
        assertEquals(0, LiveLevels.watching)
        seen().forEach { assertEquals(BarsMath.REST, it, 0.01f) }
        val paused = LiveLevels.frames
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(paused, LiveLevels.frames)

        // Playing again, then out of sight (the screen off): nothing listens and no frame is worked out.
        playing = true; shownPlaying = true
        after(200)
        assertEquals(1, LiveLevels.watching)
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        after(100)
        assertEquals(0, LiveLevels.watching)
        val hidden = LiveLevels.frames
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(hidden, LiveLevels.frames)
        // Back in sight: they follow the music again.
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        after(100)
        assertEquals(1, LiveLevels.watching)
        assertTrue(LiveLevels.frames > hidden)
    }

    @Test fun missingSessionOrSwitchOffKeepsTheGentleLoop() {
        rule.mainClock.autoAdvance = false
        var here by mutableStateOf(false)
        playing = false
        rule.setContent { Box(Modifier.background(Color.Black)) { LiveBars(true, Color.White, size = 40.dp, here = here) } }
        rule.mainClock.advanceTimeBy(500)
        // The route is remote but no session has arrived yet.
        assertEquals(0, LiveLevels.watching)
        assertEquals(0L, LiveLevels.frames)
        here = true
        after(100)
        assertEquals(1, LiveLevels.watching)
        rule.runOnUiThread { LiveLevels.useRows(false) }
        after(100)
        assertEquals(0, LiveLevels.watching)
        rule.runOnUiThread { LiveLevels.useRows(true) }
    }

    /** The bars at a few levels, as they are drawn on a playing row's cover (18 dp) and larger (32 dp). */
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun strip() {
        val sets = listOf(
            floatArrayOf(0f, 0f, 0f), // rest: the three low dots
            floatArrayOf(1f, 0.25f, 0.1f), // a kick
            floatArrayOf(0.3f, 0.9f, 0.35f), // a voice
            floatArrayOf(0.15f, 0.4f, 1f), // a hi-hat
            floatArrayOf(0.8f, 0.7f, 0.6f), // everything
            floatArrayOf(0.45f, 0.2f, 0.65f), // falling back
        )
        rule.setContent {
            Column(Modifier.background(Color(0xFF000000)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // As on a playing row (18 dp bars on its 48 dp cover), then larger to see their shape.
                for ((box, cover) in listOf(18.dp to 48.dp, 32.dp to 52.dp)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (lv in sets) Box(Modifier.size(cover).clip(RoundedCornerShape(7.dp)).background(Color(0xFF3A4A5C)), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(cover).background(Color.Black.copy(alpha = 0.45f)))
                        Canvas(Modifier.size(box)) {
                            val r = LiveLevels.REST
                            drawLiveBars(Color.White, r + (1 - r) * lv[0], r + (1 - r) * lv[1], r + (1 - r) * lv[2])
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/livebars-strip.png")
    }
}
