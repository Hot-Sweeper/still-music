package app.still.music

import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.ToastLook
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.queueSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
 * The toast after a queue action (December 2026: "well animated and also contain the cover art"): a row swipe
 * shows the song's cover, the verb, the title and the artist; Undo takes it back; a second action turns the toast
 * into the new one where it stands; a swipe sends it away; its time stands still under a finger; TalkBack hears it.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ToastTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val start = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }

    @Before fun setUp() {
        Toasts.dismiss()
        Sound.useHaptics(false)
        deck.currentId = "night-drive"; deck.durationMs = 214_000
        deck.upNext = start
    }

    private fun show() {
        Nav.use(NavLayout.ThreeTabs)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.select(Page.Library) }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.AllSongs) }
        settle()
    }

    private fun settle(ms: Long = 1000) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun row(title: String) = rule.onAllNodes(hasText(title))[0]
    private val live = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private fun toastNode() = rule.onNode(live)
    private fun surface() = rule.onNodeWithTag(ToastLook.TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun toastCount() = rule.onAllNodes(live).fetchSemanticsNodes().size
    private fun said() = toastNode().fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
    /** Android's clock, which the toast's time runs on. */
    private fun idle(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); rule.waitForIdle() }

    @Test fun aRowSwipeShowsTheSongsCoverAndWords() {
        show()
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        val t = Toasts.shown!!
        assertEquals("low-tide", t.song?.id)
        assertEquals(ToastMark.PlayNext, t.mark)
        assertEquals("Plays next", t.verb)
        assertEquals("Plays next: Low Tide", t.text)
        assertEquals("Undo", t.action)
        // Where the row's cover was, so it could fly from there.
        assertNotNull(t.from)
        assertEquals("Plays next, Low Tide, Neon Harbor", said())
        // The cover in the toast is the song's own: its colour left of the words, not another song's.
        val words = toastNode().fetchSemanticsNode().boundsInRoot
        val d = rule.density.density
        val img = rule.onRoot().captureToImage().toPixelMap()
        val at = img[(words.left - (12f + 20f) * d).toInt(), (words.center.y + 0f).toInt()]
        val own = Fixtures.songs.first { it.id == "low-tide" }.hue
        val other = Fixtures.songs.first { it.id == "satellites" }.hue
        fun dist(c: Int) = abs(android.graphics.Color.red(c) - (at.red * 255).toInt()) + abs(android.graphics.Color.green(c) - (at.green * 255).toInt()) + abs(android.graphics.Color.blue(c) - (at.blue * 255).toInt())
        assertTrue("cover colour ${at} is the song's own", dist(own) < dist(other))
        assertTrue("cover is not the toast's grey", at.blue > at.red + 0.1f)

        // Swiped the other way: Added to queue, in the same words.
        settle(7000)
        row("Low Tide").performTouchInput { pullRow(-1) }
        settle()
        assertEquals(ToastMark.Queue, Toasts.shown!!.mark)
        assertEquals("Added to the queue, Low Tide, Neon Harbor", said())
    }

    @Test fun undoTakesTheSongBackOut() {
        show()
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        assertEquals("low-tide", deck.upNext.first().id)
        rule.onNodeWithText("Undo").performClick()
        settle()
        assertEquals(start, deck.upNext)
        assertNull(Toasts.shown)
        assertEquals(0, toastCount())
    }

    @Test fun aSecondQueueActionTurnsTheToastIntoTheNextWhereItStands() {
        show()
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        val rest = surface()
        val first = Toasts.shown!!
        rule.mainClock.autoAdvance = false
        // The row's own action (its swipe needs a running clock to fire), so every frame of the change is seen.
        val copper = Fixtures.tracks.first { it.title == "Copper Sky" }
        rule.runOnUiThread { queueSong(deck, copper, next = false, StillMusicApp.instance.resources) }
        rule.waitForIdle()
        // Frame by frame: always one toast, never gone and never sinking or rising away from its place.
        // Watched from the swipe until 40 frames (640 ms) past the change, the whole morph.
        var after = -1
        var frames = 0
        while (after < 40 && frames < 200) {
            rule.mainClock.advanceTimeBy(16); rule.waitForIdle(); frames++
            assertEquals(1, toastCount())
            // The surface keeps its bottom edge: it changes in place, growing or shrinking upward only.
            val b = surface()
            assertTrue("bottom ${b.bottom} stays at ${rest.bottom}", abs(b.bottom - rest.bottom) < 3f * rule.density.density)
            if (after >= 0) after++ else if (Toasts.shown !== first) after = 0
        }
        assertTrue("the toast changed", after >= 40)
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals("copper-sky", Toasts.shown?.song?.id)
        assertEquals("Added to the queue, Copper Sky, Ivy Lane", said())
        // Undo now takes back the second one only.
        rule.onNodeWithText("Undo").performClick()
        settle()
        assertEquals(listOf("low-tide", "satellites", "paper-moons"), deck.upNext.map { it.id })
    }

    @Test fun aSwipeSendsItAwaySidewaysOrDown() {
        show()
        rule.runOnUiThread { Toasts.show("Playlist deleted", "Undo") {} }
        settle()
        // A short pull springs back and it stays.
        toastNode().performTouchInput { down(center); repeat(6) { moveBy(Offset(4f * density, 0f), 16) }; up() }
        settle()
        assertNotNull(Toasts.shown)
        assertEquals(1, toastCount())
        // Far enough sideways: gone.
        toastNode().performTouchInput { down(center); repeat(20) { moveBy(Offset(8f * density, 0f), 16) }; up() }
        settle()
        assertNull(Toasts.shown)
        assertEquals(0, toastCount())
        // Down: gone too.
        rule.runOnUiThread { Toasts.show("Playlist deleted", "Undo") {} }
        settle()
        toastNode().performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, 5f * density), 16) }; up() }
        settle()
        assertNull(Toasts.shown)
        // And a flick left on a song's toast.
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        toastNode().performTouchInput { down(center); repeat(5) { moveBy(Offset(-14f * density, 0f), 8) }; up() }
        settle()
        assertNull(Toasts.shown)
        // Nothing was undone by sending it away.
        assertEquals("low-tide", deck.upNext.first().id)
    }

    @Test fun itsTimeStandsStillWhileTouched() {
        show()
        rule.runOnUiThread { Toasts.show("Playlist deleted", "Undo") {} }
        rule.waitForIdle()
        idle(1000)
        toastNode().performTouchInput { down(center) }
        // Held far longer than its 6 s.
        idle(9000)
        assertNotNull(Toasts.shown)
        assertTrue(Toasts.held)
        toastNode().performTouchInput { up() }
        assertTrue(!Toasts.held)
        // Let go: it leaves 2.4 s later, as on the desktop when the pointer leaves it.
        idle(2000)
        assertNotNull(Toasts.shown)
        idle(600)
        assertNull(Toasts.shown)
        settle()
        assertEquals(0, toastCount())
        // Untouched, it goes after its 6 s.
        rule.runOnUiThread { Toasts.show("Playlist deleted", "Undo") {} }
        rule.waitForIdle()
        idle(5800)
        assertNotNull(Toasts.shown)
        idle(400)
        assertNull(Toasts.shown)
    }

    @Test fun talkBackHearsItAndCanReachUndo() {
        show()
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        val node = toastNode().fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals("Plays next, Low Tide, Neon Harbor", said())
        val undo = rule.onNodeWithText("Undo").fetchSemanticsNode()
        assertEquals(Role.Button, undo.config.getOrNull(SemanticsProperties.Role))
        assertNotNull(undo.config.getOrNull(SemanticsActions.OnClick))
        // A toast without a song is heard too.
        rule.runOnUiThread { Toasts.show("Playlist deleted", "Undo") {} }
        settle()
        assertEquals(1, toastCount())
        rule.onNodeWithText("Playlist deleted").assertExists()
    }

    /** Still's toast times (tokens.json toastMs, toastWithActionMs): 3200 ms, 6000 ms with an action, never Android's own. */
    @Test fun aToastStays3200msAndOneWithAnAction6000ms() {
        assertEquals(3200L, Toasts.lifetime(action = false))
        assertEquals(6000L, Toasts.lifetime(action = true))
        show()
        rule.runOnUiThread { Toasts.show("Saved") }
        rule.waitForIdle()
        idle(3150)
        assertNotNull(Toasts.shown)
        idle(100)
        assertNull(Toasts.shown)
        rule.runOnUiThread { Toasts.show("Removed", "Undo") {} }
        rule.waitForIdle()
        idle(5950)
        assertNotNull(Toasts.shown)
        idle(100)
        assertNull(Toasts.shown)
    }

    /** The shared toast is a true pill (half circle ends) as wide as its words, never the full width of the screen. */
    @Test fun everyToastIsATruePillAsWideAsItsWords() {
        show()
        val d = rule.density.density
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        rule.runOnUiThread { Toasts.show("Saved") }
        settle()
        val plain = surface()
        assertEquals(44f * d, plain.height, 1.5f)
        assertTrue("hugs its words: ${plain.width} of $screen", plain.width < screen * 0.5f)
        assertEquals("centred", screen / 2f, plain.center.x, 2f)
        // A song's toast too: the mini player's height, a pill, still narrower than the screen when its words are short.
        settle(7000)
        row("Low Tide").performTouchInput { pullRow(1) }
        settle()
        val song = surface()
        assertEquals(56f * d, song.height, 1.5f)
        assertTrue(song.width < screen - 32f * d)
        assertEquals(28f, ToastLook.songRadius.value, 0f)
        assertEquals(ToastLook.songHeight.value / 2f - ToastLook.inset.value, ToastLook.coverRadius.value, 0f)
    }
}
