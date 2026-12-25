package app.still.music

import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.RowSwipe
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The row swipe's read of intent over a corpus of hands (Hands.kt), on the pure rules: where a page lies that
 * way, a flick is the pages' (at the slop, or handed over before the trigger), a deliberate swipe the row's.
 * This walks RowSwipe.claim and RowSwipe.toPages the way Modifier.rowSwipe does, at density 1.
 */
class SwipeIntentTest {
    private val m = RowSwipe.Metrics(1f)
    private val slop = 8f

    /**
     * "pages", "row" (reached the trigger as the row's), "scroll" (too steep), or "short". [lean]: how far toward a
     * row's edge it landed (RowSwipe.lean), which counts only where a page lies that way, as in the gesture.
     */
    private fun read(h: Hand, contested: Boolean = true, lean: Float = 0f): String {
        val m = this.m.leaning(if (contested) lean else 0f)
        val t = RowSwipe.Trail()
        t.reset(0, 0f, 0f)
        var x = 0f; var y = 0f; var now = 0L
        var takeX = Float.NaN; var start = 0f; var slopAt = 0L; var prev = 0f
        for (s in h.steps) {
            now += h.dt; x += s.x; y -= s.y
            t.add(now, x, y)
            if (takeX.isNaN()) {
                when (RowSwipe.claim(x, y, t.speed(now, RowSwipe.START_MS), slop, m, contested = contested)) {
                    RowSwipe.Claim.Wait -> {}
                    RowSwipe.Claim.Pass -> return if (abs(x) < abs(y) * RowSwipe.AXIS_RATIO) "scroll" else "pages"
                    RowSwipe.Claim.Take -> { takeX = x; start = t.speedX(now, RowSwipe.START_MS); slopAt = now; prev = x }
                }
                continue
            }
            // As the gesture does: the trial ends once the gap has reached the trigger (finger REACH_DP past the take).
            if (abs(prev - takeX) >= m.reach) return "row"
            if (contested && RowSwipe.toPages(t.speedX(now, RowSwipe.TREND_MS), start, now - slopAt, m)) return "pages"
            prev = x
        }
        return if (!takeX.isNaN() && abs(x - takeX) >= m.reach) "row" else "short"
    }

    private fun all(dt: Long) = buildList {
        for (peak in listOf(1200f, 1500f, 1800f, 2500f)) for (dist in listOf(150f, 220f, 300f))
            for (landing in listOf(0f, 0.3f, 0.6f)) for (ramp in listOf(40L, 70L)) add(Hand.flick(peak, dist, landing, ramp, dt) to "pages")
        for (peak in listOf(500f, 650f, 800f, 900f)) for (dist in listOf(110f, 140f, 170f))
            for (ramp in listOf(50L, 80L)) for (landing in listOf(0f, 0.4f)) add(Hand.brisk(peak, dist, ramp, landing = landing, dt = dt) to "row")
        for ((dist, ms) in listOf(110f to 260L, 130f to 280L, 150f to 320L)) add(Hand.bell(dist, ms, dt) to "row")
        for (peak in listOf(200f, 300f, 400f)) add(Hand.pull(peak, dt = dt) to "row")
        for (peak in listOf(500f, 600f, 700f)) for (dist in listOf(110f, 130f)) add(Hand.letGo(peak, dist, dt) to "row")
    }

    @Test fun whereAPageLiesThatWayFlicksArePageSwipesAndDeliberateSwipesTheRows() {
        // Touch screens report every 8 ms (120 Hz) to 16 ms (60 Hz); the read holds at both and in between.
        for (dt in listOf(8L, 12L, 16L)) {
            val wrong = all(dt).filter { (h, want) -> read(h) != want }.map { (h, want) -> "${h.name} at $dt ms: ${read(h)}, wanted $want" }
            assertEquals(emptyList<String>(), wrong)
        }
    }

    @Test fun whereNoPageLiesThatWayEverySidewaysSwipeIsTheRows() {
        for (dt in listOf(8L, 16L)) {
            val wrong = all(dt).filter { (h, _) -> read(h, contested = false) != "row" }.map { (h, _) -> "${h.name} at $dt ms: ${read(h, false)}" }
            assertEquals(emptyList<String>(), wrong)
        }
    }

    @Test fun diagonalsAndDriftingScrollsAreNeverTheRows() {
        for (contested in listOf(true, false)) {
            assertEquals("scroll", read(Hand.slant(600f, 150f, 1f), contested))
            assertEquals("scroll", read(Hand.slant(900f, 150f, 0.6f), contested))
            assertEquals("scroll", read(Hand.slant(500f, 70f, 3.14f), contested))
        }
        // Up to 2 to 1 (about 27 degrees) is still sideways.
        assertEquals("row", read(Hand.slant(500f, 150f, 0.45f)))
    }

    @Test fun whereTheLineSits() {
        // A deliberate swipe peaking under PAGE_DPS stays the row's; a bell shaped one whose mean is over about
        // 560 dp/s peaks past it on the way and reads as a flick (the cost of a simple, explainable line).
        assertEquals("row", read(Hand.brisk(1000f, 140f)))
        assertEquals("row", read(Hand.bell(120f, 240)))
        assertEquals("pages", read(Hand.bell(120f, 180)))
        // A flick that never gets past PAGE_DPS is a quick pull.
        assertEquals("row", read(Hand.flick(1000f, 200f, landing = 0f)))
        // A cold start (slow at the slop) that whips past PAGE_DPS: the row took it, then hands it on.
        assertEquals("pages", read(Hand.flick(1500f, 220f, landing = 0f, ramp = 70)))
    }

    /* -------------------------------------------- between two rows (December 2026) */

    /** A 64 dp song row: how far it leans for a finger landing [d] dp from its nearer edge. */
    private fun edge(d: Float) = RowSwipe.lean(d, 64f)

    @Test fun theLeanIsSmoothAndOnlyNearTheEdges() {
        assertEquals(1f, edge(0f), 0f)
        assertEquals(0.5f, edge(12f), 1e-4f)
        assertEquals(0f, edge(24f), 0f)
        assertEquals(0f, edge(32f), 0f)
        // The same from the bottom edge, and it only ever grows toward an edge.
        assertEquals(RowSwipe.lean(4f, 64f), RowSwipe.lean(60f, 64f), 1e-6f)
        var last = 2f
        for (d in 0..32) { val w = edge(d.toFloat()); assertTrue("at $d dp", w <= last); last = w }
        // At the edge: a page swipe from 650 dp/s, the trigger 16 dp further out; nothing leans: this very object.
        val e = m.leaning(1f)
        assertEquals(650f, e.page, 1e-3f)
        assertEquals(m.trigger + 16f, e.trigger, 1e-3f)
        assertEquals(m.trigger + 16f, RowSwipe.resist(e.reach, e), 1e-3f)
        assertTrue(m.leaning(0f) === m)
    }

    @Test fun flicksBetweenTwoRowsFrom700DpsAreThePages() {
        val wrong = mutableListOf<String>()
        for (dt in listOf(8L, 12L, 16L)) for (d in listOf(0f, 2f, 4f))
            for (peak in listOf(700f, 800f, 900f)) for (dist in listOf(150f, 220f)) for (landing in listOf(0f, 0.3f)) for (ramp in listOf(40L, 70L)) {
                val h = Hand.flick(peak, dist, landing, ramp, dt)
                val got = read(h, lean = edge(d))
                if (got != "pages") wrong += "${h.name} at $dt ms, $d dp from the edge: $got"
                // The same flicks in the row's middle stay the row's, as before.
                if (read(h, lean = edge(32f)) != "row") wrong += "${h.name} at $dt ms, middle: ${read(h)}"
            }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun slowPullsAtTheEdgeStillQueue() {
        val wrong = mutableListOf<String>()
        for (dt in listOf(8L, 12L, 16L)) for (d in listOf(0f, 2f, 4f)) {
            val hands = listOf(200f, 300f, 400f).flatMap { p -> listOf(140f, 170f).map { Hand.pull(p, it, dt = dt) } } +
                listOf(140f, 170f).map { Hand.brisk(500f, it, dt = dt) }
            for (h in hands) read(h, lean = edge(d)).let { if (it != "row") wrong += "${h.name} at $dt ms, $d dp from the edge: $it" }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun fromTheMiddleOutToTwentyDpEverySwipeReadsAsBefore() {
        for (dt in listOf(8L, 12L, 16L)) for (d in listOf(20f, 24f, 28f, 32f)) {
            val wrong = all(dt).filter { (h, _) -> read(h, lean = edge(d)) != read(h) }.map { (h, _) -> "${h.name} at $dt ms, $d dp: ${read(h, lean = edge(d))}, was ${read(h)}" }
            assertEquals(emptyList<String>(), wrong)
        }
    }

    @Test fun whereTheEdgeLineSits() {
        // 16 dp from the edge (lean 0.26, a page swipe from about 980 dp/s): only the briskest deliberate swipes go.
        assertEquals("row", read(Hand.brisk(800f, 140f), lean = edge(16f)))
        assertEquals("pages", read(Hand.brisk(900f, 140f, landing = 0.4f, dt = 16), lean = edge(16f)))
        // 8 dp (0.74, about 770 dp/s): an 800 dp/s swipe is a flick, a 700 one not yet.
        assertEquals("pages", read(Hand.flick(800f, 150f), lean = edge(8f)))
        assertEquals("row", read(Hand.flick(700f, 150f, ramp = 70), lean = edge(8f)))
        // On the edge a casual short swipe is caught as neither: the trigger is further out, it springs back.
        assertEquals("short", read(Hand.brisk(500f, 110f), lean = edge(0f)))
        assertEquals("row", read(Hand.brisk(500f, 110f), lean = edge(32f)))
    }

    @Test fun betweenTwoRowsWithNoPageThatWayEverySwipeIsStillTheRows() {
        for (dt in listOf(8L, 16L)) {
            val edgeFlicks = listOf(700f, 900f, 1500f).map { Hand.flick(it, 180f, dt = dt) to "row" }
            val wrong = (all(dt) + edgeFlicks).filter { (h, _) -> read(h, contested = false, lean = 1f) != "row" }.map { (h, _) -> "${h.name} at $dt ms" }
            assertEquals(emptyList<String>(), wrong)
        }
    }
}

/**
 * The corpus in the app: Home and Library in all three layouts, both ways. On Home a swipe right, on Library a
 * swipe left has no page to go to, so it is the row's at any speed; the other way flicks change the page and
 * deliberate swipes queue. Each gesture does exactly one thing (or, for a scroll, never queues).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SwipeIntentAppTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View
    private val start = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }

    @Before fun setUp() {
        Toasts.dismiss()
        deck.currentId = "night-drive"; deck.durationMs = 214_000
        deck.upNext = start
    }

    private fun show(layout: NavLayout) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
    }

    private fun settle() { rule.mainClock.advanceTimeBy(900); rule.waitForIdle() }

    /** On [page] with All songs open there. */
    private fun at(page: Page) {
        if (ui.page != page) { rule.runOnUiThread { ui.select(page) }; settle() }
        if (ui.stack(page).last() != Route.AllSongs) { rule.runOnUiThread { ui.push(Route.AllSongs) }; settle() }
    }

    /** Where "Low Tide" is on screen, its middle's height. */
    private fun rowY(): Float {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        return rule.onAllNodes(hasText("Low Tide")).fetchSemanticsNodes().map { it.boundsInRoot }
            .first { it.width > 0f && it.left >= root.left - 1f && it.right <= root.right + 1f }.center.y
    }

    private fun play(page: Page, h: Hand, dir: Int): String {
        at(page)
        val before = deck.calls.size
        val y = rowY()
        rule.onRoot().performTouchInput { hand(h, dir, Offset(width * if (dir > 0) 0.15f else 0.7f, y)) }
        settle()
        val queued = deck.calls.drop(before).any { it.startsWith("playNext") || it.startsWith("addToQueue") }
        val moved = ui.page != page || ui.stack().last() != Route.AllSongs
        deck.upNext = start; Toasts.dismiss()
        return when {
            queued && moved -> "both"
            queued -> "queued"
            moved -> "page"
            else -> "neither"
        }
    }

    private val flicks = listOf(Hand.flick(1500f, 220f, 0.3f), Hand.flick(1200f, 180f, 0f, ramp = 70), Hand.flick(2500f, 250f, 0.6f))
    private val deliberate = listOf(Hand.brisk(900f, 140f), Hand.brisk(650f, 120f), Hand.bell(120f, 260), Hand.pull(300f), Hand.letGo(650f))
    private val scrolls = listOf(Hand.slant(600f, 150f, 1f), Hand.slant(900f, 150f, 0.6f), Hand.slant(500f, 70f, 3.14f))

    private fun corpus(layout: NavLayout) {
        show(layout)
        val table = StringBuilder()
        val wrong = mutableListOf<String>()
        for (page in listOf(Page.Home, Page.Library)) for (dir in listOf(1, -1)) {
            // Right can always go back from All songs. Left on Library still belongs to the row.
            val free = page == Page.Library && dir < 0
            val way = if (dir > 0) "right" else "left"
            fun check(h: Hand, want: String?) {
                val got = play(page, h, dir)
                table.append("$layout | $page | $way${if (free) " (no page)" else ""} | ${h.name} | $got\n")
                val ok = if (want == null) got == "neither" || got == "page" else got == want
                if (!ok) wrong += "$layout $page $way ${h.name}: $got, wanted ${want ?: "no queue"}"
            }
            flicks.forEach { check(it, if (free) "queued" else "page") }
            deliberate.forEach { check(it, "queued") }
            scrolls.forEach { check(it, null) }
        }
        println(table)
        assertEquals(emptyList<String>(), wrong)
    }

    /** The row's top edge on screen, and its height (px). */
    private fun rowTop(): Pair<Float, Float> {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val b = rule.onAllNodes(hasText("Low Tide")).fetchSemanticsNodes().map { it.boundsInRoot }
            .first { it.width > 0f && it.left >= root.left - 1f && it.right <= root.right + 1f }
        return b.top to b.height
    }

    /** Plays [h] on Home going [dir], landing [d] dp below the row's top edge. */
    private fun playAt(h: Hand, dir: Int, d: Float): String {
        at(Page.Home)
        val (top, tall) = rowTop()
        assertEquals(64f, tall / rule.density.density, 1f)
        val before = deck.calls.size
        rule.onRoot().performTouchInput { hand(h, dir, Offset(width * if (dir > 0) 0.15f else 0.7f, top + d * density)) }
        settle()
        val queued = deck.calls.drop(before).any { it.startsWith("playNext") || it.startsWith("addToQueue") }
        val moved = ui.page != Page.Home || ui.stack().last() != Route.AllSongs
        deck.upNext = start; Toasts.dismiss()
        if (ui.page != Page.Home) { rule.runOnUiThread { ui.select(Page.Home) }; settle() }
        return when { queued && moved -> "both"; queued -> "queued"; moved -> "page"; else -> "neither" }
    }

    /**
     * Between two rows (December 2026): on Home a swipe left lands near a row's edge. A 750 to 850 dp/s flick
     * there changes the page; the same in the row's middle queues; a slow pull there still queues. Right on All songs
     * the same edge flick goes back to Home.
     */
    @Test fun betweenTwoRowsAFlickLeansToThePages() {
        show(NavLayout.Swipe)
        val flick = Hand.flick(800f, 200f, 0.3f)
        assertEquals("page", playAt(flick, -1, 2f))
        assertEquals("page", playAt(Hand.flick(750f, 200f, 0f), -1, 1f))
        assertEquals("queued", playAt(flick, -1, 32f))
        assertEquals("queued", playAt(Hand.pull(300f), -1, 2f))
        assertEquals("page", playAt(flick, 1, 2f))
        assertEquals(listOf(Route.Home), ui.stack().toList())
    }

    @Test fun swipeLayout() = corpus(NavLayout.Swipe)
    @Test fun twoTabs() = corpus(NavLayout.TwoTabs)
    @Test fun threeTabs() = corpus(NavLayout.ThreeTabs)
}
