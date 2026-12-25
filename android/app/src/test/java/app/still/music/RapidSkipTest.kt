package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.NowMath
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Skips as fast as a thumb: slides one after another, each taken while the one before still
 * lands (and, with a player slow to answer, before it has even moved on), frame by frame, in
 * Now Playing and in the pill. And the scrubber let go: it stays where it was let go until the
 * player is there.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class RapidSkipTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val order = listOf("night-drive", "satellites", "paper-moons", "blue-hour", "open-water", "polaroid")
    private val titles = mapOf("night-drive" to "Night Drive", "satellites" to "Satellites", "paper-moons" to "Paper Moons", "blue-hour" to "Blue Hour", "low-tide" to "Low Tide")

    @Before fun setUp() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        deck.currentId = "night-drive"
        deck.durationMs = 214_000
        deck.previousId = "low-tide"
        deck.upNext = order.drop(1).mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private val dp get() = rule.density.density
    private fun size() = rule.onRoot().fetchSemanticsNode().size
    private fun onCover() = Offset(size().width * 0.5f, size().height * 0.3f)
    private fun openPlayer() { ui.scope.launch { ui.expand.snapTo(1f) }; rule.waitForIdle() }
    private fun settle() { rule.mainClock.advanceTimeBy(2500); rule.waitForIdle() }

    private fun tagged(prefix: String) = rule.onAllNodes(SemanticsMatcher("tag $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true })
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) to it.boundsInRoot }
    private fun rect(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
    private fun atPlace(r: Rect, place: Rect) = abs(r.left - place.left) <= 1f && abs(r.width - place.width) <= 1f
    private fun texts(within: Rect? = null) = rule.onAllNodes(SemanticsMatcher("text") { it.config.getOrNull(SemanticsProperties.Text) != null })
        .fetchSemanticsNodes().filter { within == null || within.contains(it.boundsInRoot.center) }.flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
    /** Now Playing's title row: right under the cover. */
    private fun titleRow(cover: Rect) = Rect(0f, cover.bottom, size().width.toFloat(), cover.bottom + 110 * dp)

    /**
     * Three slides [dir] (−1 toward the next song), each started [apartMs] after the one before,
     * checked every frame: the song that was skipped past never shows in the cover's place again,
     * the cover under the finger always moves with it (never a still picture), and a cover is
     * always there. [lag]: the player answers only once all three were let go.
     */
    private fun threeQuickSkips(prefix: String, from: () -> Offset, songs: List<String>, dir: Int, lag: Boolean, moveDp: Float, apartMs: Long = 150) {
        deck.lag = lag
        rule.mainClock.autoAdvance = false
        val place = rect("$prefix${songs[0]}")!!
        val words = rect("miniWords:${songs[0]}")
        var committed = 0
        var frames = 0
        fun check(where: String) {
            val all = tagged(prefix)
            for ((key, r) in all) {
                val id = key.substringBefore('@')
                // Skipped past: never back in the cover's place.
                val stale = songs.take(committed).contains(id) && id != songs[committed]
                assertFalse("$where: ${songs.take(committed)} skipped, but $key is in the cover's place ($r)", stale && atPlace(r, place))
            }
            // (The pill's lane clips its slots, so there the ones in it add up to a whole one.)
            assertTrue("$where: no cover at all", if (prefix == "mini:") all.sumOf { (_, r) -> r.width.toDouble() } >= place.width * 0.85f else all.any { (_, r) -> r.width >= place.width * 0.85f })
        }
        fun frame(where: String) { rule.mainClock.advanceTimeByFrame(); frames++; check(where) }
        // Where the cover is: in the pill the lane cuts a slot off at its ends, so read by the edge that is inside it.
        fun lead(r: Rect) = if (prefix == "big:") r.center.x else if (r.left > place.left + 0.5f) r.left else r.right - place.width
        for (k in 0 until 3) {
            val t0 = rule.mainClock.currentTime
            val top = songs[k]
            rule.onRoot().performTouchInput { down(from()) }
            frame("swipe $k down")
            var last = lead(rect("$prefix$top")!!)
            repeat(6) { m ->
                // (Injected a frame on: the clock moves to the event's time, then it is handled.)
                rule.onRoot().performTouchInput { moveBy(Offset(dir * moveDp * dp, 0f), 16) }
                rule.waitForIdle()
                check("swipe $k move $m")
                // The cover under the finger goes with it, every frame.
                val now = rect("$prefix$top")
                assertNotNull("swipe $k move $m: $top is not drawn", now)
                val step = (lead(now!!) - last) * dir
                assertTrue("swipe $k move $m: $top stood still or went back (moved ${step / dp} dp)", step >= 0.3f * moveDp * dp)
                last = lead(now)
            }
            rule.onRoot().performTouchInput { up() }
            committed = k + 1
            while (rule.mainClock.currentTime - t0 < apartMs) frame("after swipe $k")
        }
        repeat(150) { frame("landing") }
        // Three skips asked of the player, one per slide.
        val asked = deck.calls.count { it == (if (dir < 0) "next" else "previousSong") }
        assertEquals(deck.calls.toString(), 3, asked)
        // Ahead of the player or not, the deck lands on the third song, in place, with its words.
        val r = rect("$prefix${songs[3]}")
        assertNotNull(r)
        assertTrue("${songs[3]} at $r, the cover's place is $place", atPlace(r!!, place))
        if (prefix == "big:") assertTrue(texts(titleRow(place)).toString(), titles[songs[3]] in texts(titleRow(place)))
        if (lag) {
            // The player catches up: nothing moves, nothing flickers.
            deck.catchUp()
            repeat(20) { frame("caught up"); assertTrue(atPlace(rect("$prefix${songs[3]}")!!, place)) }
        }
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals(songs[3], deck.currentId)
        assertTrue(atPlace(rect("$prefix${songs[3]}")!!, place))
        if (prefix == "big:") {
            val shown = texts(titleRow(place))
            assertTrue(shown.toString(), titles[songs[3]] in shown)
            for (old in songs.take(3)) assertFalse("$old still named: $shown", titles[old] in shown)
            assertEquals(1f, ui.expand.value, 0f)
        } else {
            assertEquals(words!!.left, rect("miniWords:${songs[3]}")!!.left, 1f)
            assertEquals(0f, ui.expand.value, 0f)
        }
    }

    private fun pillFrom(song: String = "Night Drive, Neon Harbor"): Offset {
        val pill = rule.onNodeWithContentDescription(song).fetchSemanticsNode().boundsInRoot
        return Offset(pill.left + 140 * dp, pill.center.y)
    }

    @Test fun threeQuickSlidesInNowPlayingLandThreeSongsOn() {
        openPlayer()
        threeQuickSkips("big:", { onCover() }, order, -1, lag = false, moveDp = 40f)
    }

    @Test fun threeQuickSlidesInNowPlayingGoOnBeforeThePlayerHasMoved() {
        openPlayer()
        threeQuickSkips("big:", { onCover() }, order, -1, lag = true, moveDp = 40f)
    }

    @Test fun threeQuickSlidesBackInNowPlaying() {
        repeat(3) { deck.next() }
        deck.calls.clear()
        rule.waitForIdle()
        openPlayer()
        threeQuickSkips("big:", { onCover() }, order.take(4).reversed() + "low-tide", 1, lag = true, moveDp = 40f)
    }

    @Test fun threeQuickSlidesInThePillLandThreeSongsOn() {
        val from = pillFrom()
        threeQuickSkips("mini:", { from }, order, -1, lag = false, moveDp = 25f)
    }

    @Test fun threeQuickSlidesInThePillGoOnBeforeThePlayerHasMoved() {
        val from = pillFrom()
        threeQuickSkips("mini:", { from }, order, -1, lag = true, moveDp = 25f)
    }

    @Test fun threeQuickSlidesBackInThePill() {
        repeat(3) { deck.next() }
        deck.calls.clear()
        rule.waitForIdle()
        val from = pillFrom("Blue Hour, The Quiet Hours")
        threeQuickSkips("mini:", { from }, order.take(4).reversed() + "low-tide", 1, lag = true, moveDp = 25f)
    }

    /**
     * A slide let go, then the finger takes the deck again while the cover still lands: the
     * arriving cover is taken exactly where it is. The finger goes just past the slop, so the
     * only move is its own couple of pixels; no frame passes in between.
     */
    private fun takenMidLanding(prefix: String, from: () -> Offset, moveDp: Float) {
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(from()) }
        rule.mainClock.advanceTimeByFrame()
        repeat(6) { rule.onRoot().performTouchInput { moveBy(Offset(-moveDp * dp, 0f), 16) }; rule.mainClock.advanceTimeByFrame() }
        rule.onRoot().performTouchInput { up() }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        val before = rect("${prefix}satellites")!!
        val slop = rule.onRoot().fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        rule.onRoot().performTouchInput { down(from()); moveBy(Offset(-(slop + 2f), 0f), 0) }
        rule.waitForIdle()
        val after = rect("${prefix}satellites")!!
        assertEquals("taken at ${before.left}, now ${after.left} (the finger went 2 px past the slop)", before.left - 2f, after.left, 1f)
        // (The pill's lane cuts a slot off at its end, so there only its left edge says where it is.)
        if (prefix == "big:") assertEquals(before.width, after.width, 1f)
        // And from there on, one to one with the finger (in Now Playing read by its centre: the carousel's cover grows as it comes in).
        rule.onRoot().performTouchInput { moveBy(Offset(-10f * dp, 0f), 0) }
        rule.waitForIdle()
        if (prefix == "big:") assertEquals(after.center.x - 10f * dp, rect("${prefix}satellites")!!.center.x, 1.5f)
        else assertEquals(after.left - 10f * dp, rect("${prefix}satellites")!!.left, 1.5f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        settle()
    }

    @Test fun aSlideTakenWhileTheCoverStillLandsStartsFromWhereItIs() {
        openPlayer()
        takenMidLanding("big:", { onCover() }, 40f)
    }

    @Test fun thePillTakenWhileItStillLandsStartsFromWhereItIs() {
        val from = pillFrom()
        takenMidLanding("mini:", { from }, 25f)
    }

    /** A flick while the first skip is still on its way (and the player has not moved yet) is a second skip. */
    @Test fun aFlickDuringAPendingSkipQueuesTheNextOne() {
        openPlayer()
        deck.lag = true
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(onCover()) }
        rule.mainClock.advanceTimeByFrame()
        repeat(6) { rule.onRoot().performTouchInput { moveBy(Offset(-40f * dp, 0f), 16) }; rule.mainClock.advanceTimeByFrame() }
        rule.onRoot().performTouchInput { up() }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        // A short quick flick, far short of the mark.
        rule.onRoot().performTouchInput { down(onCover()); repeat(4) { moveBy(Offset(-18f * dp, 0f), 8) }; up() }
        repeat(120) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(deck.calls.toString(), 2, deck.calls.count { it == "next" })
        deck.catchUp()
        rule.mainClock.autoAdvance = true
        settle()
        assertEquals("paper-moons", deck.currentId)
        val row = titleRow(rect("big:paper-moons")!!)
        assertTrue(texts(row).toString(), "Paper Moons" in texts(row))
        assertFalse(texts(row).toString(), "Satellites" in texts(row))
    }

    /* ---------------------------------------------------------- the scrubber let go */

    /** One frame, with what happened since handed over first (Robolectric's paused looper does that only when idle; a phone always). */
    private fun frame() { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    private fun progress() = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
    private val clockText = Regex("^\\d+:\\d\\d$")
    private fun elapsed(): String {
        val bar = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot
        return texts(Rect(0f, bar.top, size().width / 2f, bar.bottom + 40 * dp)).first { clockText.matches(it) }
    }

    /**
     * Scrubbed and let go while the player still says the old place for 300 ms: every frame the
     * knob and the clock stay exactly where the finger left them; then the player is there and
     * the knob goes on from it, never a step back.
     */
    private fun scrubLetGo(playing: Boolean) {
        deck.position = 30_000
        // (Playing, the player's place is read every frame, which a test's clock never runs; here it is read
        // as when paused, every 150 ms, while the song moves on, which is the harder case: it lags more.)
        openPlayer()
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        assertEquals(30_000f / deck.durationMs, progress(), 1e-4f)
        val bar = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot
        val line = bar.width - 2 * 12 * dp
        val cy = bar.center.y
        deck.lag = true
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(Offset(bar.left + bar.width * 0.3f, cy)) }
        frame()
        repeat(10) { rule.onRoot().performTouchInput { moveBy(Offset(line * 0.04f, 0f), 16) }; frame() }
        frame()
        val let = progress()
        val label = elapsed()
        rule.onRoot().performTouchInput { up() }
        val seek = deck.calls.last { it.startsWith("seek:") }.removePrefix("seek:").toLong()
        assertEquals(let * deck.durationMs, seek.toFloat(), deck.durationMs / line)
        // 300 ms of the player still at the old place (playing on from it, if it plays).
        val t0 = rule.mainClock.currentTime
        while (rule.mainClock.currentTime - t0 < 300) {
            if (playing) deck.position += 16
            frame()
            assertEquals("frame at ${rule.mainClock.currentTime - t0} ms", let, progress(), 1e-4f)
            assertEquals(label, elapsed())
        }
        // The player is there now, and plays on from it.
        deck.catchUp()
        var last = progress()
        repeat(40) {
            if (playing) deck.position += 16
            frame()
            val p = progress()
            assertTrue("went back: $p after $last", p >= last - 0.5f / line)
            assertTrue("jumped: $p after $last", p - last <= 2f / line + 16f / deck.durationMs)
            last = p
        }
        assertEquals(deck.position.toFloat() / deck.durationMs, progress(), 1f / line)
        rule.mainClock.autoAdvance = true
        deck.lag = false
    }

    @Test fun theScrubberStaysWhereItWasLetGoUntilThePlayerIsThere() = scrubLetGo(playing = true)

    @Test fun pausedTooTheScrubberStaysWhereItWasLetGo() = scrubLetGo(playing = false)

    /** Let go, and then the song changes (it ended, a crossfade handed over): the knob shows the new song's place at once. */
    @Test fun anotherSongWhileTheScrubberWaitsShowsItsOwnPlace() {
        openPlayer()
        deck.position = 30_000
        rule.waitForIdle()
        val bar = rule.onNodeWithContentDescription("Position").fetchSemanticsNode().boundsInRoot
        val line = bar.width - 2 * 12 * dp
        deck.lag = true
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(Offset(bar.left + bar.width * 0.3f, bar.center.y)); repeat(10) { moveBy(Offset(line * 0.04f, 0f), 16) }; up() }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertTrue(progress() > 0.3f)
        // The next song takes over (the seek the old song was waiting for never comes).
        deck.lag = false
        deck.position = 2_000
        deck.next()
        repeat(12) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(2_000f / deck.durationMs, progress(), 1f / line)
        rule.mainClock.autoAdvance = true
    }

    @Test fun thePlayerIsThereOnlyWhenItSaysAPlaceNearTheOneLetGo() {
        // A long way forward: the old place (or the old place playing on) is not it; near the new one is.
        assertFalse(NowMath.seekArrived(30_000, 90_000, 30_000, 100))
        assertFalse(NowMath.seekArrived(30_300, 90_000, 30_000, 300))
        assertTrue(NowMath.seekArrived(90_000, 90_000, 30_000, 50))
        assertTrue(NowMath.seekArrived(90_200, 90_000, 30_000, 300))
        // A short way back: the old place playing on is farther, never mistaken for it.
        assertFalse(NowMath.seekArrived(31_000, 30_000, 31_000, 50))
        assertFalse(NowMath.seekArrived(31_050, 30_000, 31_000, 100))
        assertTrue(NowMath.seekArrived(30_040, 30_000, 31_000, 100))
        // Far past where it could have played to: not it either.
        assertFalse(NowMath.seekArrived(95_000, 90_000, 30_000, 300))
    }
}
