package app.still.music.listen

import app.still.kit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The phone's mood is the desktop's: Mood and SoundSpace.radio with a mood against app/mood.js and app/sound.js on
 * a made up library (tools/mood-reference.mjs wrote src/test/resources/mood-parity.json): which events make a
 * session, the mood's energy and line, its word on every song, and radio walks with it and a dice.
 */
class MoodParityTest {
    @Suppress("UNCHECKED_CAST")
    private val ref: Map<String, Any?> by lazy {
        JsonPull(javaClass.classLoader!!.getResourceAsStream("mood-parity.json")!!.reader()).nextValue() as Map<String, Any?>
    }

    private fun floats(v: Any?) = (v as List<Double>?)?.map { it.toFloat() }?.toFloatArray()

    private fun mulberry(seed0: Int): () -> Double {
        var s = seed0
        return {
            s += 0x6d2b79f5
            var t = (s xor (s ushr 15)) * (1 or s)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
        }
    }

    @Suppress("UNCHECKED_CAST")
    private val songs: List<SoundSpace.Song> by lazy {
        (ref["tracks"] as List<Map<String, Any?>>).map { t ->
            val f = t["feel"] as Map<String, Any?>?
            SoundSpace.Song(
                t["id"] as String, floats(t["clap"]), floats(t["eg"]), floats(t["name"]),
                artist = t["artist"] as String, title = t["title"] as String, loud = t["loud"] as Double?,
                feel = f?.let { SoundSpace.Feel((it["v"] as Double).toInt(), it["bpm"] as Double, it["beat"] as Double, it["pulse"] as Double?, it["punch"] as Double?, it["bright"] as Double?) },
            )
        }.also { SoundSpace.prepare(it, null); SoundSpace.prepareFeel(it) }
    }
    private val byId by lazy { songs.associateBy { it.id } }

    @Suppress("UNCHECKED_CAST")
    private fun events(v: Any?) = (v as List<Map<String, Any?>>).map { Mood.Event(it["id"] as String, Mood.How.of(it["how"] as String)!!, (it["at"] as Double).toLong()) }
    @Suppress("UNCHECKED_CAST")
    private val lists: Map<String, List<Mood.Event>> by lazy { (ref["lists"] as Map<String, Any?>).mapValues { events(it.value) } }

    @Test fun sameSessionGap() = assertEquals((ref["gap"] as Double).toLong(), MoodNumbers.SESSION_GAP)

    @Test fun sessionsEndAfterAPause() {
        @Suppress("UNCHECKED_CAST")
        for (s in ref["sessions"] as List<Map<String, Any?>>) {
            val all = events(s["events"])
            val got = Mood.session(all, (s["now"] as Double).toLong())
            assertEquals("session of $all", (s["from"] as Double).toInt(), all.size - got.size)
        }
    }

    @Test fun moodMatches() {
        @Suppress("UNCHECKED_CAST") val moods = ref["moods"] as Map<String, Map<String, Any?>?>
        for ((name, want) in moods) {
            val got = Mood.of(lists.getValue(name), byId::get)
            if (want == null) { assertNull(name, got); continue }
            got!!
            assertEquals("$name energy", want["energy"] as Double?, got.energy)
            assertEquals("$name hi", want["hi"] as Double, got.hi, 0.0)
            assertEquals("$name lo", want["lo"] as Double, got.lo, 0.0)
            @Suppress("UNCHECKED_CAST")
            for ((id, x) in want["each"] as Map<String, List<Double>>) {
                val t = byId.getValue(id)
                assertEquals("$name near $id", x[0], got.near(t.v!!), 1e-12)
                assertEquals("$name away $id", x[1], got.away(t.v!!), 1e-12)
                assertEquals("$name tier $id", x[2].toInt(), got.tier(t))
                assertEquals("$name score $id", x[3], got.score(t), 1e-12)
            }
        }
    }

    @Test fun radioWithAMoodMatches() {
        @Suppress("UNCHECKED_CAST") val stats = ref["stats"] as Map<String, Map<String, Any?>>
        val taste: (SoundSpace.Song) -> SoundSpace.Taste? = { t ->
            stats[t.id]?.let { SoundSpace.Taste((it["plays"] as Double).toInt(), (it["skips"] as Double).toInt(), (it["last"] as Double).toLong(), it["liked"] as Boolean) }
        }
        @Suppress("UNCHECKED_CAST") val affinity = (ref["affinity"] as Map<String, Double>)
        val now = (ref["now"] as Double).toLong()
        @Suppress("UNCHECKED_CAST")
        for (w in ref["walks"] as List<Map<String, Any?>>) {
            val name = w["events"] as String
            val mood = Mood.of(lists.getValue(name), byId::get)
            val got = SoundSpace.radio(
                byId.getValue(w["seed"] as String), songs, (w["n"] as Double).toInt(), (w["skip"] as List<String>).toSet(), taste,
                (w["avoid"] as List<String>).map { byId.getValue(it) }, (w["hour"] as Double).toInt(), now, mulberry((w["randomSeed"] as Double).toInt()),
                affinity, explore = w["explore"] == true, mood = mood, dice = w["dice"] as Double,
            )
            assertEquals("radio after $name", w["ids"], got.map { it.id })
        }
    }
}
