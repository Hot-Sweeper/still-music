package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A finger on the real queue, with reports through the same path as the live line. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class QueueGestureTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() {
        Connect.reset()
        Connect.netHook = null
    }

    @Test fun aReportDuringAGripDragLeavesEveryRowInPlaceAndTheDropNamesTheHeldRowAndItsNeighbour() {
        val lib = Fixtures.load()
        Connect.reset()
        val commands = mutableListOf<JSONObject>()
        Connect.netHook = { method, _, body ->
            if (method == "POST") commands += body
            JSONObject().put("ok", true)
        }
        val desktop = JSONObject().put("id", "desk-123").put("run", "desk-run").put("name", "Studio").put("kind", "computer")
        val songs = listOf("night-drive", "satellites", "paper-moons", "blue-hour", "open-water", "polaroid")
        fun report(seq: Int, queue: List<String>) = JSONObject().put("seq", seq).put("device", desktop)
            .put("track", songs.first()).put("qi", 0).put("queue", JSONArray(queue)).put("pos", seq * 10)
            .put("entryIds", JSONArray(queue.map { "slot-$it" })).put("playing", false)
        Connect.hear("session", JSONObject().put("session", report(1, songs)))
        Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desktop)))
        lateinit var ui: Ui
        rule.setContent { StillMusicUi(Playback, lib, "oled") { ui = it } }
        rule.waitForIdle()
        ui.scope.launch { ui.expand.snapTo(1f) }
        rule.waitForIdle()
        rule.openPanel("Queue")
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fun positions() = rule.onAllNodes(hasContentDescription("Drag to move")).fetchSemanticsNodes()
            .associate { it.id to it.boundsInRoot.center.y }
        val before = positions()
        assertEquals(5, before.size)
        val dp = rule.density.density
        val start = Offset(rule.onRoot().fetchSemanticsNode().size.width - 28 * dp, before.values.elementAt(3))
        rule.onRoot().performTouchInput { down(start) }
        rule.onRoot().performTouchInput { moveBy(Offset(0f, -60 * dp), 16) }
        rule.mainClock.advanceTimeBy(800)
        val held = positions()
        assertTrue(held != before)
        val inserted = songs.toMutableList().apply { add(3, "low-tide") }
        Connect.hear("patch", JSONObject().put("patch", report(2, inserted)))
        rule.mainClock.advanceTimeBy(500)
        assertEquals(held, positions())
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(200)
        Connect.drain()
        val edit = commands.single()
        assertEquals("slot-open-water", edit.getString("entry"))
        assertEquals("slot-paper-moons", edit.getString("after"))
        val moved = listOf("night-drive", "satellites", "paper-moons", "open-water", "low-tide", "blue-hour", "polaroid")
        Connect.hear("patch", JSONObject().put("patch", report(3, inserted)))
        rule.mainClock.advanceTimeBy(300)
        assertEquals(moved.drop(1), Playback.upNext.map { it.id })
        assertTrue(Playback.queuePending)
        rule.onNodeWithText(StillMusicApp.text(R.string.queue_pending)).assertExists()
        Connect.hear("patch", JSONObject().put("patch", report(4, moved)
            .put("editId", edit.getString("editId")).put("queueOk", true)))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertFalse(Playback.queuePending)
        rule.onNodeWithText(StillMusicApp.text(R.string.queue_pending)).assertDoesNotExist()
        assertEquals(moved.drop(1), Playback.upNext.map { it.id })
    }
}
