package app.still.music

import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Release
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w444dp-h985dp-xhdpi")
class AlbumPlayerTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/album-player"
    private val titles = listOf("Night Drive", "Low Tide", "Open Water", "Salt Air", "Last Light")

    @Before fun showAlbum() {
        val lib = Fixtures.load()
        val deck = FakeDeck().apply { currentId = "night-drive" }
        val release = Release("coast", "Coastline", "Neon Harbor")
        // The first track resolves to a liked library song with hasCover. The rest are previews.
        val songs = titles.mapIndexed { i, title ->
            JSONObject().put("id", "coast$i").put("title", title).put("artist", release.artist)
                .put("album", release.title).put("duration", 200).apply { if (i == 0) put("have", "night-drive") }
        }
        val more = listOf("After the Rain", "True North", "Echo").mapIndexed { i, title ->
            Fixtures.paint("release::more$i", Fixtures.songs[i + 1].hue, i)
            JSONObject().put("id", "more$i").put("title", title)
        }
        Nav.use(NavLayout.Swipe)
        TestInsets.top = 44.dp
        Sound.usePlayerLight("off") // Isolate the page under the pill from the player's own cover light.
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle {
            ui.releases.fetchAlbum = { JSONObject().put("tracks", JSONArray(songs)) }
            ui.releases.fetchArtist = { JSONObject().put("albums", JSONArray(more)) }
            ui.push(Route.Album("Coastline|Neon Harbor", release = release))
        }
        rule.mainClock.advanceTimeBy(900)
        rule.waitForIdle()
    }

    @After fun reset() {
        TestInsets.top = null
        Sound.usePlayerLight("")
    }

    @Test fun onlyNumbersLeadAlbumRowsAndOnlyLikedSongsHaveGems() {
        rule.onRoot().captureRoboImage("$dir/album.png")
        val liked = hasContentDescription(StillMusicApp.text(R.string.liked))
        val slots = rule.onAllNodesWithTag("trackNumber", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        titles.forEachIndexed { i, title ->
            val number = (i + 1).toString()
            // The first is the song playing: the bars in place of its number, which TalkBack still hears.
            val row = rule.onNode((if (i == 0) hasContentDescription(number) else hasText(number)) and hasText(title))
            row.assert(if (i == 0) liked else !liked)
            val label = rule.onNode(hasText(title) and hasAnySibling(hasTestTag("trackNumber")) and inRow(title), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertEquals("Title directly after track $number", slots[i].right, label.left, 1f)
        }
    }

    /** Under the row of song [title] (in the unmerged tree the row's own node holds no words; they are its children's). */
    private fun inRow(title: String) = hasAnyAncestor(hasClickAction() and hasAnyDescendant(hasText(title)) and hasAnyDescendant(hasTestTag("trackNumber")))

    @Test fun thePlayingRowShowsTheBarsInPlaceOfItsNumber() {
        rule.runOnIdle { (ui.deck as FakeDeck).playing = true }
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/album-playing.png")
        val playing = rule.onNode(hasText("Night Drive") and hasClickAction())
        // Bars, no digits, the number still read out.
        playing.assert(hasContentDescription("1"))
        assertEquals(1, rule.onAllNodes(hasTestTag("trackBars"), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNode(hasTestTag("trackBars") and inRow("Night Drive"), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("1") and inRow("Night Drive"), useUnmergedTree = true).assertDoesNotExist()
        // The others keep their digits.
        titles.drop(1).forEachIndexed { i, title ->
            rule.onNode(hasText("${i + 2}") and inRow(title), useUnmergedTree = true).assertExists()
        }
        // Another song: the number comes back, the bars go with the song.
        rule.runOnIdle { (ui.deck as FakeDeck).currentId = "nothing-here" }
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        rule.onNode(hasText("1") and inRow("Night Drive"), useUnmergedTree = true).assertExists()
        assertEquals(0, rule.onAllNodes(hasTestTag("trackBars"), useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNode(hasText("Night Drive") and hasClickAction()).assert(!hasContentDescription("1"))
    }

    @Test fun aLoadingRowShowsTheSpinnerThere() {
        rule.runOnIdle { (ui.deck as FakeDeck).loading = true }
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        rule.onNode(hasTestTag("trackLoading") and inRow("Night Drive"), useUnmergedTree = true).assertExists()
        rule.onNode(hasText("Night Drive") and hasClickAction()).assert(hasContentDescription("1"))
    }

    @Test fun moreByStaysCoveredDuringBothDragsAndEverySettlingFrame() {
        val root = rule.onRoot()
        val pill = rule.onNodeWithContentDescription("Night Drive, Neon Harbor").fetchSemanticsNode().boundsInRoot
        val tile = rule.onNodeWithTag("release:more2", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val (width, height) = root.fetchSemanticsNode().size
        assertTrue("The last tile reaches the right and bottom edges", tile.right >= width - 1 && tile.bottom >= height - 1)
        rule.mainClock.autoAdvance = false

        // Report the first leak in each phase so a failure still records both directions.
        val leaks = mutableMapOf<String, String>()
        fun checkEdges(phase: String) {
            val image = root.captureToImage().asAndroidBitmap()
            val e = ui.expand.value
            val remaining = 1f - e
            // The sheet grows to the window bounds. Only count whole pixels outside its surface,
            // so its own title, controls and artwork never get counted as page content.
            val side = (pill.left * remaining).toInt()
            val below = ((height - pill.bottom) * remaining).toInt()
            val first = maxOf(tile.top.toInt(), (pill.top * remaining).toInt() + 1)
            fun black(x: Int, y: Int) {
                val color = image.getPixel(x, y)
                if (color != Color.BLACK && phase !in leaks) {
                    leaks[phase] = "$phase at $e: page visible at ($x, $y), color ${color.toUInt().toString(16)}"
                }
            }
            black(0, height - 1)
            black(width - 1, height - 1)
            for (y in first until height) for (x in 0 until side) {
                black(width - 1 - x, y)
                black(x, y)
            }
            for (y in height - below until height) for (x in 0 until width step 4) black(x, y)
            // Reach inside the sheet's bounding box at both rounded lower corners too.
            val inset = (pill.height * 0.1f * remaining).toInt()
            if (inset > 0) {
                val x = side + inset
                val y = height - 1 - below - inset
                black(x, y)
                black(width - 1 - x, y)
            }
        }

        fun grab(at: Offset, direction: Float) {
            // Cross touch slop before measuring fractions of the player's travel.
            root.performTouchInput { down(at); moveBy(Offset(0f, direction * 32.dp.toPx())) }
            rule.mainClock.advanceTimeByFrame()
            checkEdges("grab")
        }

        fun dragTo(fraction: Float, name: String) {
            val dy = (ui.expand.value - fraction) * pill.top
            root.performTouchInput { moveBy(Offset(0f, dy), 80) }
            rule.mainClock.advanceTimeByFrame()
            assertEquals(fraction, ui.expand.value, 0.001f)
            root.captureRoboImage("$dir/$name.png")
            checkEdges(name)
        }

        val marks = listOf(0.3f, 0.6f, 0.9f)
        fun settle(target: Float, phase: String, fullTravel: Boolean = false) {
            val pending = if (fullTravel) marks.toMutableSet() else mutableSetOf()
            repeat(90) {
                rule.mainClock.advanceTimeByFrame()
                checkEdges(phase)
                val e = ui.expand.value
                // Keep the first real spring frame within half a frame's travel of each mark.
                if (pending.removeAll { kotlin.math.abs(it - e) < 0.05f }) {
                    root.captureRoboImage("$dir/$phase-${(e * 100).roundToInt()}.png")
                }
                if (e == target) {
                    assertTrue("$phase missed $pending", pending.isEmpty())
                    return
                }
            }
            fail("$phase did not reach $target")
        }

        checkEdges("rest")
        grab(pill.center, -1f)
        for (f in marks) dragTo(f, "opening-${(f * 100).roundToInt()}")
        root.performTouchInput { up() }
        settle(1f, "release-open")
        grab(Offset(pill.center.x, height * 0.2f), 1f)
        for (f in marks.reversed()) dragTo(f, "closing-${(f * 100).roundToInt()}")
        root.performTouchInput { up() }
        settle(0f, "release-close")

        // Run both glides end to end as well, including the middle skipped by a long drag.
        rule.runOnUiThread { ui.openPlayer() }
        settle(1f, "settle-open", fullTravel = true)
        rule.runOnUiThread { ui.closePlayer() }
        settle(0f, "settle-close", fullTravel = true)
        rule.mainClock.autoAdvance = true
        assertTrue(leaks.values.joinToString("\n"), leaks.isEmpty())
    }
}
