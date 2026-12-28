package app.still.music

import app.still.kit.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.MarqueeGlideMs
import app.still.music.ui.MarqueeMath
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONObject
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
 * Shots of Now Playing's feel (December 2026), frame by frame: the cover carousel in every theme, paused and
 * playing; the play button's press; "This phone" before and after; a long title resting and mid run, and one whole
 * marquee cycle. Frames land in frames/ under the shots folder, to be put side by side.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowFeelShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots")
    private val longId = "montagem-empire"

    @Before fun setUp() {
        lib = Fixtures.load()
        // A song whose title and artist never fit one line.
        val long = Track(
            JSONObject().put("id", longId).put("title", "MONTAGEM EMPIRE OF THE NIGHT EXTENDED").put("artist", "DJ Silva Beats, MC Luanzinho do Recreio")
                .put("album", "Funk Nights").put("duration", 187).put("hasCover", true).put("added", 1_760_000_000_000L).put("file", "$longId.opus")
        )
        lib.set(lib.now.copy(tracks = lib.now.tracks + long))
        Fixtures.paint(longId, 0xFFC2255C.toInt(), 4)
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.from = "Road trip"
        deck.previousId = "low-tide"
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
    }

    @After fun tearDown() {
        MarqueeMath.runInTests = false
        app.still.music.ui.deviceRestBefore = false
    }

    private fun show(theme: String, playing: Boolean) {
        deck.playing = playing
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
        // The cover's rest (paused, it sinks to .91) and the backdrop's light settle.
        rule.mainClock.advanceTimeBy(3000)
        rule.waitForIdle()
    }

    private val dp get() = rule.density.density
    private fun size() = rule.onRoot().fetchSemanticsNode().size
    private fun onCover() = Offset(size().width * 0.5f, size().height * 0.3f)
    @Test fun shuffleAndRepeatOn() {
        deck.shuffle = true
        deck.repeat = androidx.media3.common.Player.REPEAT_MODE_ALL
        show("oled", playing = true)
        frame("shuffle-repeat-oled")
    }

    @Test fun shuffleAndRepeatHeld() {
        deck.shuffle = true
        deck.repeat = androidx.media3.common.Player.REPEAT_MODE_ALL
        show("oled", playing = true)
        rule.mainClock.autoAdvance = false
        for ((label, name) in listOf(R.string.shuffle to "shuffle", R.string.repeat to "repeat")) {
            val description = StillMusicApp.text(R.string.mode_on, StillMusicApp.text(label))
            val button = rule.onNodeWithContentDescription(description)
            val center = button.fetchSemanticsNode().boundsInRoot.center
            fun sample(radius: Int): Int {
                val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
                return android.graphics.Color.green(bitmap.getPixel(center.x.toInt(), (center.y - radius * dp).toInt()))
            }
            val inside = sample(16)
            val outside = sample(22)
            button.performTouchInput { down(this.center) }
            rule.mainClock.advanceTimeBy(160)
            frame("$name-held-oled")
            // At 93 % press scale, the 40 dp fill ends at 18.6 dp. No second edge at 24.2 dp.
            assertTrue(sample(16) > inside)
            assertEquals(outside, sample(22))
            button.performTouchInput { cancel() }
            rule.mainClock.advanceTimeBy(500)
        }
        rule.mainClock.autoAdvance = true
    }

    private fun frame(name: String) = rule.onRoot().captureRoboImage("$dir/frames/$name.png")
    private fun node(tag: String, name: String) = rule.onNodeWithTag(tag).captureRoboImage("$dir/frames/$name.png")
    private fun move(dx: Float, steps: Int) = repeat(steps) {
        rule.onRoot().performTouchInput { moveBy(Offset(dx * dp, 0f), 16) }
        rule.mainClock.advanceTimeByFrame()
    }

    /** The carousel: at rest, peeking, half way, armed, let go, landing, landed. */
    private fun coverStrip(theme: String, playing: Boolean) {
        show(theme, playing)
        val tag = "cover-$theme-${if (playing) "playing" else "paused"}"
        rule.mainClock.autoAdvance = false
        frame("$tag-0-rest")
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        move(-6f, 8)
        rule.mainClock.advanceTimeBy(120)
        frame("$tag-1-peek")
        move(-6f, 12)
        frame("$tag-2-third")
        move(-6f, 14)
        frame("$tag-3-half")
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        frame("$tag-4-letgo")
        rule.mainClock.advanceTimeBy(120)
        frame("$tag-5-landing")
        rule.mainClock.advanceTimeBy(400)
        frame("$tag-6-settling")
        rule.mainClock.advanceTimeBy(1500)
        frame("$tag-7-landed")
        rule.mainClock.autoAdvance = true
        assertTrue(deck.calls.toString(), "next" in deck.calls)
    }

    @Test fun coverSwipeOledPaused() = coverStrip("oled", false)
    @Test fun coverSwipeDarkPlaying() = coverStrip("dark", true)
    @Test fun coverSwipeLightPlaying() = coverStrip("light", true)

    /** Measure the rendered words, including any parent transition, even when the player answers late. */
    @Test fun swipeShowsTheNewWordsOnceAndNeverDimsThemAgain() = checkSwipeWords(lag = false)
    @Test fun latePlayerUpdateNeverBringsBackTheOldWords() = checkSwipeWords(lag = true)

    private fun checkSwipeWords(lag: Boolean) {
        // Indent the incoming words so their ink never touches the outgoing words. On black, the
        // brightest green channel in each half measures the actual composite alpha of that line.
        val next = lib.now.track("satellites")!!
        val indented = Track(JSONObject(next.raw.toString())
            .put("title", "\u2003".repeat(7) + next.title)
            .put("artist", "\u2003".repeat(9) + next.artist))
        lib.set(lib.now.copy(tracks = lib.now.tracks.map { if (it.id == next.id) indented else it }))
        deck.lag = lag
        val light = Sound.playerLight
        Sound.usePlayerLight("off")
        // The star stands where the incoming words are measured.
        ShuffleMemory.useButton(false)
        try {
            show("oled", false)
            rule.mainClock.autoAdvance = false
            data class Ink(val old: Int, val new: Int)
            val titles = mutableListOf<Ink>()
            val artists = mutableListOf<Ink>()
            fun sample() {
                val image = rule.onNodeWithTag("nowTitles").captureToImage().asAndroidBitmap()
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                fun line(rows: IntRange): Ink {
                    var old = 0
                    var new = 0
                    for (y in rows) for (x in 0 until (285 * dp).toInt()) {
                        val green = android.graphics.Color.green(pixels[y * image.width + x])
                        if (x < 140 * dp) old = maxOf(old, green) else new = maxOf(new, green)
                    }
                    return Ink(old, new)
                }
                titles += line(0 until image.height / 2)
                artists += line(image.height / 2 until image.height)
            }
            sample()
            rule.onRoot().performTouchInput { down(onCover()) }
            repeat(17) { move(-12f, 1); sample() }
            rule.onRoot().performTouchInput { up() }
            repeat(90) { i ->
                if (lag && i == 55) rule.runOnUiThread { deck.catchUp() }
                rule.mainClock.advanceTimeByFrame()
                sample()
            }
            for ((label, frames) in listOf("title" to titles, "artist" to artists)) {
                val shown = frames.map {
                    when {
                        it.old == 0 && it.new == 0 -> "blank"
                        it.old > it.new -> "night-drive"
                        else -> "satellites"
                    }
                }
                val change = shown.indexOf("satellites")
                assertEquals("$label $frames", "night-drive", shown.first())
                assertEquals("$label $frames", "satellites", shown.last())
                assertEquals("$label $frames", 1, shown.zipWithNext().count { it.first != it.second })
                frames.drop(change).zipWithNext().forEachIndexed { i, (a, b) ->
                    assertTrue("$label frame ${change + i}: $a to $b", b.new >= a.new - 1 && b.old <= a.old + 1)
                }
            }
        } finally {
            rule.mainClock.autoAdvance = true
            Sound.usePlayerLight(light)
            ShuffleMemory.useButton(true)
        }
    }

    /** No song before: the rubber band at its furthest, then back. */
    @Test fun coverRubberBandOled() {
        deck.previousId = null
        show("oled", true)
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        move(10f, 30)
        frame("band-oled-1-held")
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1500)
        frame("band-oled-2-back")
        rule.mainClock.autoAdvance = true
    }

    /** The play button: at rest, pressed, just let go (folding into pause), overshooting, at rest. */
    private fun pressStrip(theme: String) {
        show(theme, false)
        val p = rule.onNodeWithTag("playButton").fetchSemanticsNode().boundsInRoot
        rule.mainClock.autoAdvance = false
        node("transport", "press-$theme-0-rest")
        rule.onRoot().performTouchInput { down(p.center) }
        rule.mainClock.advanceTimeBy(160)
        node("transport", "press-$theme-1-down")
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(64)
        node("transport", "press-$theme-2-up64ms")
        rule.mainClock.advanceTimeBy(80)
        node("transport", "press-$theme-3-up144ms")
        rule.mainClock.advanceTimeBy(600)
        node("transport", "press-$theme-4-rest")
        rule.mainClock.autoAdvance = true
    }

    @Test fun playPressOled() = pressStrip("oled")
    @Test fun playPressLight() = pressStrip("light")

    /** "This phone": as it was (.36, a 17 dp glyph at full strength) and as it is now, in every theme. */
    private fun device(theme: String, before: Boolean) {
        app.still.music.ui.deviceRestBefore = before
        show(theme, true)
        rule.onRoot().captureRoboImage("$dir/frames/device-$theme-${if (before) "0-before" else "1-after"}.png")
    }

    @Test fun deviceOledBefore() = device("oled", true)
    @Test fun deviceOledAfter() = device("oled", false)
    @Test fun deviceDarkBefore() = device("dark", true)
    @Test fun deviceDarkAfter() = device("dark", false)
    @Test fun deviceLightBefore() = device("light", true)
    @Test fun deviceLightAfter() = device("light", false)

    /** A long title: resting (the fade at its end, no ellipsis), mid run, and one whole cycle, in OLED and light. */
    private fun longTitle(theme: String) {
        MarqueeMath.runInTests = true
        rule.mainClock.autoAdvance = false
        show(theme, true)
        // The long song comes on now, so its cycle is seen whole from its start.
        deck.currentId = longId
        rule.mainClock.advanceTimeBy(600)
        val glide = rule.onAllNodes(SemanticsMatcher.keyIsDefined(MarqueeGlideMs)).fetchSemanticsNodes().first().config[MarqueeGlideMs]
        println("long title glide $glide ms")
        assertTrue("$glide", glide > 3000)
        frame("title-$theme-0-resting")
        node("nowTitles", "cycle-$theme-00-t0")
        val rest = MarqueeMath.REST_MS
        var t = 600L
        fun at(ms: Long, name: String) { rule.mainClock.advanceTimeBy(ms - t); t = ms; node("nowTitles", "cycle-$theme-$name") }
        at(rest, "01-glide-start")
        at(rest + 300, "02-ramp-300ms")
        at(rest + 600, "03-ramp-600ms")
        at(rest + 900, "04-even-speed")
        at(rest + glide / 2, "05-mid")
        rule.mainClock.advanceTimeBy(0)
        frame("title-$theme-1-midrun")
        at(rest + glide - 900, "06-easing-out")
        at(rest + glide - 300, "07-almost")
        at(rest + glide, "08-home")
        at(rest + glide + 1200, "09-resting-again")
        // Stop the endless run before the clock runs by itself again (it would never be idle).
        MarqueeMath.runInTests = false
        deck.currentId = "night-drive"
        rule.mainClock.advanceTimeBy(1500)
        rule.mainClock.autoAdvance = true
    }

    @Test fun longTitleOled() = longTitle("oled")
    @Test fun longTitleLight() = longTitle("light")
}
