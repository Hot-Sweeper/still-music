package app.still.music.listen

import app.still.kit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Suppress("UNCHECKED_CAST")
    private val moments = (ref["moments"] as List<Map<String, Any?>>).map { m ->
        Goosebumps.Moment((m["path"] as List<Map<String, Any?>>).map { e ->
            Mood.Event(e["id"] as String, when (e["how"]) { "picked" -> Mood.How.Picked; "skipped" -> Mood.How.Skipped; else -> Mood.How.Heard }, (e["at"] as Double).toLong())
        }, m["to"] as String)
    }

    /** What goosebumps moments teach is the same on the phone as on the computer: where a session stands and every song's gain. */
    @Suppress("UNCHECKED_CAST")
    @Test fun goosebumpsMatch() {
        var said = 0
        for ((name, x) in ref["goosebumps"] as Map<String, Map<String, Any?>>) {
            val events = lists.getValue(name)
            val arc = x["arc"] as Map<String, Any?>?
            val a = Goosebumps.arcOf(events, byId::get)
            assertEquals("arc $name", arc == null, a == null)
            if (arc != null && a != null) {
                assertEquals("level $name", arc["level"] as Double? ?: -1.0, a.level ?: -1.0, 1e-9)
                assertEquals("rise $name", arc["rise"] as Double, a.rise, 1e-9)
                assertEquals("run $name", (arc["run"] as Double).toInt(), a.run)
            }
            val want = x["learned"] as Map<String, Any?>?
            val got = Goosebumps.Learned.of(events, moments, byId::get)
            assertEquals("learned $name", want == null, got == null)
            if (want == null || got == null) continue
            said++
            assertEquals("fit $name", want["fit"] as Double, got.fit, 1e-6)
            for ((id, g) in want["gain"] as Map<String, Double>) assertEquals("gain $name $id", g, got.gain(byId.getValue(id)), 1e-6)
        }
        assertTrue("some list stands like a moment", said > 1)
    }

    @Test fun radioWithAMoodMatches() {
        @Suppress("UNCHECKED_CAST") val stats = ref["stats"] as Map<String, Map<String, Any?>>
        val taste: (SoundSpace.Song) -> SoundSpace.Taste? = { t ->
            stats[t.id]?.let { SoundSpace.Taste((it["plays"] as Double).toInt(), (it["skips"] as Double).toInt(), (it["last"] as Double).toLong(), it["liked"] as Boolean, listed = it["listed"] == true) }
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
                mix = (w["mix"] as Map<String, Double>?)?.let { m -> SoundSpace.Mix(m.getValue("n").toInt(), m.getValue("liked").toInt(), m.getValue("new").toInt(), m.getValue("gem").toInt()) } ?: SoundSpace.Mix(),
                gain = if (w["goosebumps"] == true) Goosebumps.Learned.of(lists.getValue(name), moments, byId::get)?.let { g -> { t -> Goosebumps.GAIN * g.gain(t) } } else null,
            )
            assertEquals("radio after $name", w["ids"], got.map { it.id })
        }
    }
}
