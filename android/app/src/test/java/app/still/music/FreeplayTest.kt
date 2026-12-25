package app.still.music

import org.junit.Assert.*
import org.junit.Test

class FreeplayTest {
    private fun song(id: String, score: Double = 0.0, vec: FloatArray? = null) =
        Freeplay.Pick(id, id, vec, score, false, 0)
    private val songs = listOf(song("a"), song("b", .9), song("c"), song("d"))
    @Test fun startsFromTasteAndLeavesRoomForSkips() {
        assertEquals("b", Freeplay.choose(songs, emptyList(), 1, emptySet()) { 0.0 }.first())
        assertNotEquals("b", Freeplay.choose(songs, emptyList(), 1, setOf("b")) { 0.0 }.first())
        assertEquals("c", Freeplay.choose(songs, listOf("a", "b"), 1, emptySet()) { 0.0 }.first())
    }
    @Test fun usesTheCurrentSound() {
        val x = floatArrayOf(1f, 0f)
        val rows = listOf(song("a", vec = x), song("b", vec = floatArrayOf(0f,1f)), song("c", vec = x))
        assertEquals("c", Freeplay.choose(rows, listOf("a"), 1, emptySet()) { 0.0 }.single())
    }
    @Test fun smallLibraryKeepsGoingWithoutAdjacentRepeats() {
        val played = mutableListOf<String>()
        repeat(12) {
            val more = Freeplay.choose(songs.take(2), played.asReversed(), 3, emptySet()) { 0.0 }
            assertTrue(more.isNotEmpty())
            played.addAll(more)
        }
        assertTrue(played.zipWithNext().all { it.first != it.second })
        assertTrue(Freeplay.choose(songs.take(1), listOf("a"), 3, emptySet()).isEmpty())
    }
}
