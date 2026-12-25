package app.still.music

import app.still.kit.*
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.DevicePill
import app.still.music.ui.StillMusicUi
import app.still.kit.StillTokens
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.math.abs

/**
 * Now Playing's bottom row holds only the device control: plain words at rest, Still's pill while Play on is open,
 * easing back out after. Lyrics and the queue have no buttons: a swipe up reaches the queue (TalkBack: the
 * title's actions reach both), back closes them.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class NowBottomRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots")
    private val studio = Device("desk-studio", "Studio", "computer")
    private val dp = 2.625f

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons", "blue-hour", "open-water").mapIndexed { i, id -> QueueEntry(id, i + 1, i == 0) }
        deck.otherDevices = listOf(studio)
    }

    private fun show(theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
    }

    private fun pill() = rule.onNodeWithTag("deviceControl").fetchSemanticsNode().config[DevicePill]
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/$name.png")

    @Test fun theBottomRowHasNoLyricsOrQueueButtonOnlyTheDeviceInTheMiddle() {
        show()
        val row = rule.onNodeWithTag("nowBottomRow", useUnmergedTree = true).fetchSemanticsNode()
        val inRow = buildList { fun walk(n: androidx.compose.ui.semantics.SemanticsNode) { add(n); n.children.forEach(::walk) }; walk(row) }
        val names = inRow.mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }
        assertEquals(listOf("Play on another device"), names)
        // Nowhere in Now Playing is there a Lyrics or Queue button any more.
        for (gone in listOf("Lyrics", "Queue", "Hide lyrics"))
            assertTrue("$gone button", rule.onAllNodes(hasContentDescription(gone)).fetchSemanticsNodes().none { it.config.contains(SemanticsActions.OnClick) })
        // The device control: centred, a whole touch target, its words visible ("This phone").
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val dev = rule.onNodeWithTag("deviceControl").fetchSemanticsNode().boundsInRoot
        assertEquals(root.center.x, dev.center.x, 1.5f)
        assertTrue("48 dp tall: $dev", dev.height >= 48 * dp - 0.5f && dev.width >= 48 * dp - 0.5f)
        assertTrue(rule.onAllNodes(hasText("This phone"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun anotherDevicePlayingShowsItsNameAsWordsToo() {
        deck.playingOn = studio
        show()
        assertTrue(rule.onAllNodes(hasText("Studio"), useUnmergedTree = true).fetchSemanticsNodes().any {
            rule.onNodeWithTag("deviceControl").fetchSemanticsNode().boundsInRoot.contains(it.boundsInRoot.center)
        })
        rule.onNodeWithContentDescription("Playing on Studio").assertExists()
        assertEquals(0f, pill(), 0f)
    }

    private fun nameX(name: String) = rule.onNodeWithText(name, useUnmergedTree = true)
        .getUnclippedBoundsInRoot().left.value

    private fun percent() = rule.onNodeWithTag("deviceVolume", useUnmergedTree = true)
        .fetchSemanticsNode().config[SemanticsProperties.Text].single().text.filter { it.isDigit() }.toInt()

    private fun volumeShot(name: String) = rule.onNodeWithTag("nowBottomRow", useUnmergedTree = true)
        .captureRoboImage("$dir/volume-$name.png")

    @Test fun theNameGlidesAsVolumeAppearsCountsAndLeaves() {
        val computer = studio.copy(name = "Space Station")
        deck.playingOn = computer
        Connect.netHook = { _, _, _ -> JSONObject() }
        try {
            show()
            rule.mainClock.autoAdvance = false
            val start = nameX(computer.name)
            volumeShot("0-rest")
            var previous = start
            fun frames(phase: String, ms: Int, sample: () -> Unit = {}): List<Float> {
                val xs = mutableListOf(previous, nameX(computer.name))
                repeat(ms / 16 + 4) { i ->
                    rule.mainClock.advanceTimeByFrame()
                    xs += nameX(computer.name)
                    sample()
                    if (i == 5 || i == 9) volumeShot("$phase-${i + 1}")
                }
                val step = xs.zipWithNext { a, b -> abs(a - b) }.max()
                println("$phase: largest step $step dp, name from ${xs.first()} to ${xs.last()} dp")
                assertTrue("$phase jumped $step dp: $xs", step <= 3f)
                previous = xs.last()
                return xs
            }
            rule.runOnUiThread {
                RemoteVolume.sync(computer, JSONObject().put("volume", .4))
                RemoteVolume.set(40)
            }
            val entering = frames("1-appear", StillTokens.slideMs)
            assertTrue(entering.last() < start - 10f)
            assertTrue(entering.zipWithNext().all { (a, b) -> b <= a })
            assertEquals(40, percent())
            volumeShot("2-forty")
            rule.runOnUiThread { RemoteVolume.set(55) }
            val readings = mutableListOf<Int>()
            val steady = frames("3-count", StillTokens.menuMs) { readings += percent() }
            assertTrue("the name moved during counting: $steady", steady.all { it == entering.last() })
            assertTrue("no intermediate readings: $readings", readings.distinct().size >= 6)
            assertTrue("the count jumped: $readings", (listOf(40) + readings).zipWithNext().all { (a, b) -> b - a in 0..3 })
            assertEquals(55, readings.last())
            rule.onNodeWithContentDescription("Playing on Space Station, Volume 55%").assertExists()
            volumeShot("4-fifty-five")
            // Expire the real hint while the Compose clock stays at the last full frame.
            repeat(2) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
                Connect.drain()
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(VOLUME_HINT_MS + 1))
            assertEquals(null, RemoteVolume.hint)
            val leaving = frames("5-disappear", StillTokens.slideMs)
            assertTrue(leaving.zipWithNext().all { (a, b) -> b >= a })
            assertEquals(start, leaving.last(), 0.01f)
            rule.onNodeWithTag("deviceVolume", useUnmergedTree = true).assertDoesNotExist()
            volumeShot("6-rest")
        } finally {
            rule.mainClock.autoAdvance = true
            RemoteVolume.sync(null, null)
            Connect.netHook = null
        }
    }

    @Test @Config(qualifiers = "w320dp-h740dp-xxhdpi")
    fun aLongNameLeavesRoomForAllThreeDigitsDuringRepeatedPresses() {
        val computer = studio.copy(name = "Space Station in the living room")
        deck.playingOn = computer
        Connect.netHook = { _, _, _ -> JSONObject() }
        try {
            show("dark")
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread {
                RemoteVolume.sync(computer, null)
                RemoteVolume.set(9)
            }
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(StillTokens.slideMs + 64L)
            rule.onNodeWithContentDescription("Playing on ${computer.name}, Volume 9%").assertExists()
            assertEquals(9, percent())
            val number = rule.onNodeWithTag("deviceVolume", useUnmergedTree = true)
            val bounds = number.getUnclippedBoundsInRoot()
            rule.runOnUiThread { RemoteVolume.set(65) }
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(80)
            assertTrue(percent() in 10..64)
            rule.runOnUiThread { RemoteVolume.set(100) }
            rule.waitForIdle()
            repeat(18) {
                rule.mainClock.advanceTimeByFrame()
                assertEquals(bounds, number.getUnclippedBoundsInRoot())
            }
            assertEquals(100, percent())
            assertTrue(rule.onNodeWithText(computer.name, useUnmergedTree = true)
                .getUnclippedBoundsInRoot().right < bounds.left)
            volumeShot("narrow-100")
        } finally {
            rule.mainClock.autoAdvance = true
            RemoteVolume.sync(null, null)
            Connect.netHook = null
        }
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun reducedMotionKeepsAirPodsStillAndShowsTheActualMediaLevelWithoutCounting() {
        val cr = rule.activity.contentResolver
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val old = Settings.Global.getFloat(cr, scale, 1f)
        val app = StillMusicApp.instance
        val audio = app.getSystemService(AudioManager::class.java)
        val pods = headphones(name = "AirPods Pro")
        fun adjust(level: Int) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
            app.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION"))
            shadowOf(Looper.getMainLooper()).idle()
            rule.mainClock.advanceTimeBy(32)
        }
        try {
            Settings.Global.putFloat(cr, scale, 0f)
            shadowOf(audio).setOutputDevices(listOf(pods))
            shadowOf(audio).setStreamMaxVolume(20)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 4, 0)
            Connect.attach(FakeHere())
            show("light")
            rule.mainClock.autoAdvance = false
            val start = nameX("AirPods Pro")
            adjust(8)
            assertEquals(40, percent())
            rule.mainClock.advanceTimeBy(32)
            volumeShot("airpods-fade")
            assertEquals(start, nameX("AirPods Pro"), 0.01f)
            rule.mainClock.advanceTimeBy(StillTokens.sendHideMs.toLong())
            adjust(11)
            assertEquals(55, percent())
            assertEquals(start, nameX("AirPods Pro"), 0.01f)
            rule.onNodeWithContentDescription("Läuft auf AirPods Pro, Lautstärke 55 %").assertExists()
            volumeShot("airpods-55")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(VOLUME_HINT_MS + 1))
            rule.mainClock.advanceTimeBy(StillTokens.sendHideMs + 64L)
            assertEquals(start, nameX("AirPods Pro"), 0.01f)
            rule.onNodeWithContentDescription("Läuft auf AirPods Pro").assertExists()
        } finally {
            rule.mainClock.autoAdvance = true
            Settings.Global.putFloat(cr, scale, old)
            Connect.reset()
        }
    }

    @Test fun thePillGrowsWhilePlayOnIsOpenAndEasesOutAfter() {
        show()
        assertEquals("plain words at rest", 0f, pill(), 0f)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("deviceControl").performClick()
        rule.mainClock.advanceTimeBy(600)
        assertTrue(ui.devices)
        assertEquals("the whole pill while Play on is open", 1f, pill(), 0.01f)
        // Closed: the pill waits for the sheet to go, then fades over a few hundred ms, never at once.
        rule.runOnUiThread { ui.devices = false }
        rule.mainClock.advanceTimeBy(150)
        assertEquals("held while the sheet leaves", 1f, pill(), 0.01f)
        rule.mainClock.advanceTimeBy(250)
        val mid = pill()
        assertTrue("half way out: $mid", mid > 0.05f && mid < 0.95f)
        rule.mainClock.advanceTimeBy(1000)
        assertEquals("plain words again", 0f, pill(), 0f)
        rule.mainClock.autoAdvance = true
    }

    @Test fun talkBackReachesTheLyricsAndBackClosesThem() {
        LyricsReader.put("night-drive", Lyrics.of(Fixtures.LRC))
        show()
        fun shown() = rule.onAllNodes(hasText("Headlights on the empty road")).fetchSemanticsNodes().isNotEmpty()
        assertFalse(shown())
        // Not collected yet, so no button and no menu row: the title's action; back closes them and the player stays open.
        rule.openPanel("Lyrics")
        rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        assertTrue(shown())
        back(); rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        assertFalse(shown())
        assertEquals(1f, ui.expand.value, 0.001f)
    }

    @Test fun theQueueRisesWithASwipeOrTalkBackAndBackLowersIt() {
        show()
        val root = rule.onRoot().fetchSemanticsNode().size
        rule.onRoot().performTouchInput { swipe(Offset(root.width / 2f, root.height * 0.6f), Offset(root.width / 2f, root.height * 0.2f), 300) }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasContentDescription("Drag to move")).fetchSemanticsNodes().isNotEmpty())
        back(); rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasContentDescription("Drag to move")).fetchSemanticsNodes().isEmpty())
        assertEquals(1f, ui.expand.value, 0.001f)
        rule.openPanel("Queue")
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasContentDescription("Drag to move")).fetchSemanticsNodes().isNotEmpty())
    }

    /* -------------------------------------------------------------- pictures */

    private fun motionShots(theme: String) {
        show(theme)
        rule.mainClock.autoAdvance = false
        shot("$theme-1-rest")
        rule.onNodeWithTag("deviceControl").performClick()
        rule.mainClock.advanceTimeBy(120)
        shot("$theme-2-opening")
        rule.mainClock.advanceTimeBy(600)
        shot("$theme-3-open")
        rule.runOnUiThread { ui.devices = false }
        rule.mainClock.advanceTimeBy(260)
        shot("$theme-4-closed-pill")
        rule.mainClock.advanceTimeBy(200)
        shot("$theme-5-fading")
        rule.mainClock.advanceTimeBy(1000)
        shot("$theme-6-rest-again")
        rule.mainClock.autoAdvance = true
    }

    @Test fun shotsOled() = motionShots("oled")
    @Test fun shotsLight() = motionShots("light")

    @Test fun shotsElsewhere() {
        deck.playingOn = studio
        show()
        shot("oled-7-studio-rest")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("deviceControl").performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.runOnUiThread { ui.devices = false }
        rule.mainClock.advanceTimeBy(260)
        shot("oled-8-studio-closed-pill")
        rule.mainClock.autoAdvance = true
    }

}
