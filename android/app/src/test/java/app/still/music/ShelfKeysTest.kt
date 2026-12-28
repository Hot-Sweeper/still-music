package app.still.music

import app.still.music.ui.shelfKey
import app.still.music.ui.shelfAtStart
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ShelfKeysTest {
    @Test fun reorderKeepsIdentity() {
        val first = listOf(Artist("A", emptyList()), Artist("B", emptyList()), Artist("C", emptyList()))
        val next = listOf(first[2], first[0], first[1])
        assertEquals(listOf("artist:C", "artist:A", "artist:B"), next.map(::shelfKey))
        assertEquals(first.map(::shelfKey).toSet(), next.map(::shelfKey).toSet())
    }
    @Test fun startShowsTheNewFirstSongButScrolledRowsKeepTheirPlace() {
        val first = listOf("a", "b", "c")
        val next = listOf("c", "a", "b")
        assertTrue(shelfAtStart(next, first, 0, 0))
        assertFalse(shelfAtStart(next, first, 0, 16))
        assertFalse(shelfAtStart(next, first, 2, 0))
        assertFalse(shelfAtStart(first, first, 0, 0))
    }
    @Test fun typesDoNotCollide() {
        assertNotEquals(shelfKey(Artist("a", emptyList())), shelfKey(Album("a", "A", "", emptyList())))
        assertEquals("mix:a", shelfKey(Mix("a", "A", emptyList())))
    }
    @Test fun travelStartsSoftlyAndCarriesVelocity() {
        assertEquals(420, app.still.music.ui.shelfTravelDuration(1))
        assertEquals(480, app.still.music.ui.shelfTravelDuration(4))
        assertEquals(520, app.still.music.ui.shelfTravelDuration(9))
        assertTrue(720f - app.still.music.ui.shelfTravelSample(720f, 0f, .04f, 480).x < 30f)
        assertTrue(1620f - app.still.music.ui.shelfTravelSample(1620f, 0f, .04f, 520).x < 50f)
        val first = app.still.music.ui.shelfTravelSample(720f, -1400f, 0f, 480)
        assertEquals(720f, first.x, .001f)
        assertEquals(-1400f, first.velocity, .001f)
        assertEquals(0f, app.still.music.ui.shelfTravelSample(720f, 0f, .48f, 480).x, .001f)
    }
    @Test fun neighboursOpenSpaceFromTheCoverTowardsTheFront() {
        val first = listOf("a", "b", "c", "d", "e")
        val plan = app.still.music.ui.shelfMovePlan(first, listOf("e", "a", "b", "c", "d"))
        assertTrue(plan.getValue("e").travel)
        assertEquals(480, plan.getValue("e").duration)
        val delays = listOf("d", "c", "b", "a").map { plan.getValue(it).delay }
        assertTrue(delays.zipWithNext().all { (a,b) -> a <= b })
        assertTrue(delays.all { it in 60..220 })
        assertTrue(plan.filterKeys { it != "e" }.values.none { it.travel })
    }
}
