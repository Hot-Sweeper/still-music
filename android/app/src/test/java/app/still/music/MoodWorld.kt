package app.still.music

import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.SoundSpace

/**
 * A made up library for the mood's tests (no one's music): four sorts of songs, each its own sound and energy. Calm
 * in two kinds (soft "c", airy "a": alike as calm songs, more alike within a kind), a middle "m" and a loud "l". Every
 * song lasts three minutes, so leaving within 30 s is early. A sort's songs are alike but never the same recording.
 */
object MoodWorld {
    val sorts = listOf("c", "a", "m", "l")
    private val energy = mapOf("c" to .12, "a" to .16, "m" to .5, "l" to .85)
    fun ids(per: Int = 16): List<String> = sorts.flatMap { k -> (0 until per).map { "$k$it" } }
    fun sortOf(id: String) = id.takeWhile { it.isLetter() }
    fun calm(id: String) = sortOf(id) == "c" || sortOf(id) == "a"
    fun loud(id: String) = sortOf(id) == "l"

    /** The library in place of the app's (Sync and Sound as the other queue tests have them), with its sound. */
    fun load(per: Int = 16, liked: List<String> = emptyList()): List<Track> {
        Sync.pretend("Ares", 1284)
        Sound.hold()
        val tracks = ids(per).mapIndexed { i, id -> Fixtures.track(Fixtures.Song(id, id, "artist $id", "album ${sortOf(id)}", 180, 0), i) }
        StillMusicApp.instance.library.set(Snapshot(tracks = tracks, likes = liked))
        val axes = sorts.size + 1
        Listening.prepare(tracks).songs.forEachIndexed { i, t ->
            val sort = sortOf(t.id)
            val v = FloatArray(axes + tracks.size)
            if (calm(t.id)) { v[0] = .62f; v[1 + sorts.indexOf(sort)] = .5f } else v[1 + sorts.indexOf(sort)] = .8f
            v[axes + i] = .6f
            val n = kotlin.math.sqrt(v.sumOf { it.toDouble() * it }).toFloat()
            for (k in v.indices) v[k] /= n
            t.v = v
            t.energy = energy.getValue(sort) + (i % per) * .003
        }
        return tracks
    }

    fun song(id: String): SoundSpace.Song = Listening.space.byId.getValue(id)
    fun mood(vararg e: Pair<String, Mood.How>, now: Long = 1_766_600_000_000L): Mood? =
        Mood.of(e.mapIndexed { i, (id, how) -> Mood.Event(id, how, now - (e.size - i) * 200_000L) }) { Listening.space.byId[it] }
}
