package app.still.music

import app.still.kit.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.ToastLook
import app.still.music.listen.ListenMeter
import app.still.music.ui.queueSong
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Frame strips of the toast (STILL_MUSIC_SHOTS/toast): it rising with a song's cover flying in from its row, one
 * toast turning into the next, a swipe sending it away, and it leaving, in OLED and light. Each frame is labelled
 * with its time since the action.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ToastShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/toast"

    @Before fun setUp() {
        Toasts.dismiss()
        Sound.useHaptics(false)
        deck.currentId = "night-drive"; deck.durationMs = 214_000; deck.playing = true
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        File(dir).mkdirs()
    }

    private fun show(theme: String) {
        Nav.use(NavLayout.ThreeTabs)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.AllSongs) }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
    }

    private fun exploring(lang: String, theme: String, message: String, undo: String) {
        show(theme)
        Stats.endExploring()
        var refreshed = false
        rule.runOnUiThread {
            repeat(2) { i ->
                val meter = ListenMeter { 0L }
                meter.begin("known-$lang-$i", 0, false, null, true)
                meter.at(meter.id, 1000)
                Stats.count(meter.finish()!!, 180.0, liked = true)
            }
            check(Stats.exploring)
            exploringToast { refreshed = true }
        }
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
        rule.onNodeWithText(message).assertExists()
        rule.onNodeWithTag(ToastLook.TAG, useUnmergedTree = true).captureRoboImage("$dir/exploring-$lang.png")
        rule.onNodeWithText(undo).performClick()
        rule.runOnIdle { check(refreshed && !Stats.exploring && Toasts.shown == null) }
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun exploringEnglish() = exploring("en", "oled", "Something new for a while", "Undo")

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun exploringGerman() = exploring("de", "light", "Eine Weile mehr Neues", "Rückgängig")

    /** Queues [title] the way its row's swipe does, its cover's place included. */
    private fun queue(title: String, next: Boolean) {
        val row = rule.onAllNodes(hasText(title))[0].fetchSemanticsNode().boundsInRoot
        val d = rule.density.density
        val cover = Rect(Offset(row.left + 16f * d, row.center.y - 24f * d), androidx.compose.ui.geometry.Size(48f * d, 48f * d))
        val t = Fixtures.tracks.first { it.title == title }
        rule.runOnUiThread { queueSong(deck, t, next, StillMusicApp.instance.resources, cover) }
    }

    /** Frames at [times] ms after now, cropped to [crop] (fractions of the screen) and scaled by [scale], [cols] a row. */
    private fun strip(name: String, times: List<Long>, crop: android.graphics.RectF = android.graphics.RectF(0f, 0.6f, 1f, 1f), scale: Float = 0.5f, cols: Int = 5) {
        val frames = mutableListOf<Bitmap>()
        var at = 0L
        rule.waitForIdle()
        for (t in times) {
            if (t > at) { rule.mainClock.advanceTimeBy(t - at); at = t }
            val full = rule.onRoot().captureToImage().asAndroidBitmap()
            val x = (crop.left * full.width).toInt(); val y = (crop.top * full.height).toInt()
            val w = (crop.width() * full.width).toInt(); val h = (crop.height() * full.height).toInt()
            val part = Bitmap.createBitmap(full, x, y, w, h)
            frames += Bitmap.createScaledBitmap(part, (w * scale).toInt(), (h * scale).toInt(), true)
        }
        val fw = frames[0].width; val fh = frames[0].height
        val rows = (frames.size + cols - 1) / cols
        val gap = 6
        val out = Bitmap.createBitmap(cols * fw + (cols + 1) * gap, rows * fh + (rows + 1) * gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFF7A7A7A.toInt())
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; color = 0xFFFF3B6B.toInt(); isFakeBoldText = true }
        frames.forEachIndexed { i, f ->
            val fx = gap + (i % cols) * (fw + gap).toFloat(); val fy = gap + (i / cols) * (fh + gap).toFloat()
            c.drawBitmap(f, fx, fy, null)
            c.drawText("${times[i]} ms", fx + 8f, fy + 26f, label)
        }
        out.captureRoboImage("$dir/$name.png")
    }

    private val enter = listOf(0L, 16, 33, 50, 66, 83, 100, 133, 166, 200, 250, 300, 360, 420, 480, 560, 700, 1000)

    private fun enterWithFlight(theme: String) {
        show(theme)
        rule.mainClock.autoAdvance = false
        queue("Low Tide", next = true)
        strip("enter-$theme", enter, android.graphics.RectF(0f, 0.12f, 1f, 1f), 0.34f, 6)
        rule.onRoot().captureRoboImage("$dir/rest-$theme.png")
    }

    @Test fun enterOled() = enterWithFlight("oled")
    @Test fun enterLight() = enterWithFlight("light")

    private fun morph(theme: String) {
        show(theme)
        queue("Low Tide", next = true)
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        queue("Copper Sky", next = false)
        strip("morph-$theme", listOf(0L, 16, 33, 50, 66, 83, 100, 133, 166, 200, 250, 300, 360, 420, 500, 600, 800, 1000, 1200, 1500), android.graphics.RectF(0f, 0.1f, 1f, 1f), 0.34f, 5)
        // A plain toast turning into a song's, and back.
        rule.mainClock.autoAdvance = true
        rule.runOnUiThread { Toasts.show(StillMusicApp.text(R.string.playlist_deleted), StillMusicApp.text(R.string.undo)) {} }
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        queue("Satellites", next = true)
        strip("morph-plain-to-song-$theme", listOf(0L, 33, 66, 100, 133, 166, 200, 250, 300, 400, 600, 900))
    }

    @Test fun morphOled() = morph("oled")
    @Test fun morphLight() = morph("light")

    private fun exit(theme: String) {
        show(theme)
        queue("Low Tide", next = false)
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { Toasts.dismiss() }
        strip("exit-$theme", listOf(0L, 16, 33, 50, 66, 83, 100, 133, 166, 200, 250, 300))
    }

    @Test fun exitOled() = exit("oled")
    @Test fun exitLight() = exit("light")

    private fun swipeAway(theme: String) {
        show(theme)
        queue("Low Tide", next = true)
        rule.mainClock.advanceTimeBy(1200); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val live = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val frames = mutableListOf<Long>()
        rule.onNode(live).performTouchInput { down(center); repeat(6) { moveBy(Offset(10f * density, 0f), 16) } }
        rule.mainClock.advanceTimeBy(16)
        rule.onRoot().captureRoboImage("$dir/swipe-held-$theme.png")
        rule.onNode(live).performTouchInput { repeat(4) { moveBy(Offset(14f * density, 0f), 16) }; up() }
        frames += listOf(0L, 16, 33, 50, 66, 100, 133, 166, 200, 300)
        strip("swipe-away-$theme", frames)
    }

    @Test fun swipeAwayOled() = swipeAway("oled")
    @Test fun swipeAwayLight() = swipeAway("light")
}
