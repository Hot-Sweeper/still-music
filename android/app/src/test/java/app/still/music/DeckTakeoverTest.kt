package app.still.music

import android.view.View
import androidx.compose.runtime.BroadcastFrameClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.CoverDeck
import app.still.music.ui.DeckMath
import app.still.music.ui.RestMath
import app.still.music.ui.around
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.CoroutineContext

/**
 * The deck on a phone's own clock: a stopped motion lets go of its value only a moment later
 * (its coroutine is resumed on the main thread's queue), so the finger taking the deck must
 * not wait for that. Driven here with a queue that runs only when told and a frame clock.
 */
@RunWith(AndroidJUnit4::class)
class DeckTakeoverTest {
    /** The main thread's queue: what is dispatched waits until [run]. */
    private class Queue : CoroutineDispatcher() {
        val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun run() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }

    private val queue = Queue()
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(queue + clock + Job())
    private var now = 0L
    private fun frame() { queue.run(); now += 16_666_667L; clock.sendFrame(now); queue.run() }

    @After fun tearDown() = scope.cancel()

    @Test fun bothSidesSlidePastTheEdgeWithoutAFade() {
        val lib = Fixtures.load()
        val a = lib.now.track("night-drive")!!
        val b = lib.now.track("satellites")!!
        val d = CoverDeck(scope, View(ApplicationProvider.getApplicationContext()))
        val width = 364f
        val edge = 206f
        val rest = RestMath.COVER
        d.exit = DeckMath.step(width, DeckMath.GAP_DP)
        d.unit = { DeckMath.travelScale(d.exit, width, rest, edge) }
        d.commit = d.exit * DeckMath.BIG_COMMIT
        for (dir in listOf(1, -1)) {
            val from = if (dir > 0) a else b
            val to = if (dir > 0) b else a
            val side = if (dir > 0) CoverDeck.Role.After else CoverDeck.Role.Before
            d.current = { from.id }
            d.onSkip = { d.current = { to.id } }
            assertTrue(d.start { if (dir > 0) Triple(null, a, b) else Triple(a, b, null) })
            d.drag(-dir.toFloat())
            val entering = d.look(side, CoverDeck.Look())
            assertEquals(1f, entering.alpha, 0f)
            assertEquals(edge, dir * entering.x * d.unit() - width * rest * entering.scale / 2f, 2f)
            d.drag(-dir * edge)
            d.release(0f)
            var remaining = edge
            repeat(80) {
                frame()
                assertTrue("a second animation started", d.flights.isEmpty())
                if (d.held != null) {
                    val leaving = d.look(CoverDeck.Role.Top, CoverDeck.Look())
                    assertEquals(1f, leaving.alpha, 0f)
                    val previous = remaining
                    remaining = edge + dir * leaving.x * d.unit() + width * rest * leaving.scale / 2f
                    assertTrue("reversed near the edge", remaining <= previous)
                }
            }
            assertEquals(0f, remaining, 1f)
            assertEquals(to.id, d.topId())
        }
    }

    @Test fun takenMidLandingTheArrivingCoverStaysExactlyWhereItIs() {
        val lib = Fixtures.load()
        val deck = FakeDeck().apply {
            currentId = "night-drive"; previousId = "low-tide"
            upNext = listOf("satellites", "paper-moons", "blue-hour").mapIndexed { i, id -> QueueEntry(id, i + 1, false) }
            lag = true
        }
        val find = { id: String -> lib.now.track(id) }
        val d = CoverDeck(scope, View(ApplicationProvider.getApplicationContext()))
        d.exit = 1000f; d.commit = 360f; d.flick = 3000f; d.minFlick = 40f; d.wall = 70f
        d.current = { deck.currentId }
        d.around = { deck.around(it) }
        d.onSkip = { if (it > 0) deck.next() else deck.previousSong() }
        fun songs(): Triple<Track?, Track, Track?>? {
            val top = d.top(find(deck.currentId!!), find) ?: return null
            val (b, a) = deck.around(top.id)
            return Triple(b?.let(find), top, a?.let(find))
        }
        // A slide past the mark, let go: the next song's cover is on its way in.
        assertTrue(d.start(::songs))
        frame()
        d.drag(-500f)
        frame(); frame()
        d.release(-2500f)
        repeat(4) { frame() }
        val arriving = CoverDeck.Card(CoverDeck.Role.After, find("satellites")!!, "satellites", false)
        val was = d.lookOf(arriving)
        assertTrue("still landing: ${was.x}", was.x > 1f && d.x.value < -1f)
        // Taken again before the stopped landing has let go (nothing runs in between): it is exactly where it was...
        assertTrue(d.start(::songs))
        val taken = d.lookOf(arriving)
        assertEquals(was.x, taken.x, 1f)
        assertEquals(was.scale, taken.scale, 0.002f)
        // ...and moves with the finger from there.
        d.drag(-2f)
        assertEquals(was.x - 2f, d.lookOf(arriving).x, 1f)
        frame()
        d.drag(-30f)
        val a = d.lookOf(arriving).x
        // The next song is there to go on to, though the player has not moved yet.
        assertEquals("paper-moons", d.sideId(1))
        // (Taken right of the middle, the carousel goes by where it is: on past its own mark, 36 % left of the middle.)
        d.drag(-700f)
        d.release(-2500f)
        repeat(120) { frame() }
        assertTrue(a < was.x)
        assertEquals(listOf("next", "next"), deck.calls)
        assertEquals("paper-moons", d.topId())
        deck.catchUp()
        d.playerMoved()
        assertEquals("paper-moons", deck.currentId)
        assertEquals("paper-moons", d.topId())
        // Nothing left in flight, nothing held.
        assertTrue(d.flights.isEmpty())
        assertEquals(0f, d.x.value, 0f)
    }
}
