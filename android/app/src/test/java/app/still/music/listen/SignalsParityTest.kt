package app.still.music.listen

import app.still.kit.*
import app.still.music.listen.Mood.How
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The phone's signals are the desktop's: Signals and Mood against app/signals.js and app/mood.js on made up data
 * (tools/signals-reference.mjs wrote src/test/resources/signals-parity.json): every touch's worth, what a move in a song
 * is, what a song's end says with its strength, what the log learns, how a session begins like an earlier one, and the
 * mood with strengths, its fit and its end.
 */
@Suppress("UNCHECKED_CAST")
class SignalsParityTest {
    private val ref: Map<String, Any?> by lazy {
        JsonPull(javaClass.classLoader!!.getResourceAsStream("signals-parity.json")!!.reader()).nextValue() as Map<String, Any?>
    }
    private fun num(x: Any?) = (x as Number).toDouble()
    private fun counts(x: Any?): Map<String, Int>? = (x as Map<String, Any?>?)?.mapValues { num(it.value).toInt() }
    private fun trust(x: Any?): Map<String, Double> = (x as Map<String, Any?>).mapValues { num(it.value) }
    private fun row(x: Any?): Signals.Row {
        val r = x as List<Any?>
        val e = r.getOrNull(3) as Map<String, Any?>?
        return Signals.Row(num(r[0]).toLong(), r[1] as String, r[2] as String, e?.get("how") as String?, e?.get("w")?.let(::num), e?.get("by") as String?, e?.get("s")?.let { num(it).toInt() })
    }
    private fun list(key: String) = ref[key] as List<Map<String, Any?>>

    @Test fun theSameWorths() {
        assertEquals((ref["touch"] as Map<String, Any?>).mapValues { num(it.value) }, Signals.TOUCH)
        for (c in list("touched")) assertEquals("$c", num(c["out"]), Signals.touched(counts(c["touches"]), trust(c["trust"])), 1e-12)
    }

    @Test fun theSameMoves() {
        for (c in list("seek")) assertEquals("$c", c["out"], Signals.seekKind(num(c["from"]), num(c["to"]), num(c["duration"]), num(c["heard"])))
    }

    @Test fun theSameEnds() {
        for (c in list("end")) {
            val l = c["l"] as Map<String, Any?>
            fun b(k: String) = l[k] as Boolean
            val got = Signals.endWith(Signals.Listen(num(l["heard"]), num(l["duration"]), b("picked"), b("failed"), b("sought"), b("saved"), b("rested"), b("byNext"),
                counts(l["touches"]), b("back"), b("other"), num(l["aheadAt"]), num(l["search"]).toInt()), trust(c["trust"]))
            val want = c["out"] as Map<String, Any?>?
            if (want == null) { assertNull("$c", got); continue }
            assertEquals("$c", How.of(want["how"] as String), got?.how)
            assertEquals("$c", num(want["w"]), got!!.w, 1e-12)
        }
    }

    @Test fun theLogLearnsTheSame() {
        val logs = list("trust").map { c -> (c["rows"] as List<Any?>).map(::row) }
        for ((i, c) in list("trust").withIndex()) assertEquals("log $i", trust(c["out"]), Signals.trustOf(logs[i]))
        for (c in list("hits")) {
            val out = c["out"] as Map<String, Any?>
            assertEquals("$c", num(out["n"]).toInt() to num(out["kept"]).toInt(), Signals.hitRate(logs[num(c["log"]).toInt()], num(c["now"]).toLong()))
        }
    }

    @Test fun sessionsBeginTheSame() {
        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try {
            val ends = (ref["ends"] as List<List<Map<String, Any?>>>).map { rows -> rows.map { Signals.Ended(it["id"] as String, num(it["at"]).toLong(), How.of(it["how"] as String)!!) } }
            for (c in list("open")) {
                val r = num(c["r"])
                assertEquals("$c", c["out"], Signals.openingOf(ends[num(c["ends"]).toInt()], num(c["now"]).toLong()) { r }.map { it.id })
            }
        } finally { TimeZone.setDefault(zone) }
    }

    @Test fun theMoodHearsStrengthsAndEndsTheSame() {
        val songs = (ref["songs"] as List<Map<String, Any?>>).map { t ->
            SoundSpace.Song(t["id"] as String, null, null, null).also { s ->
                s.v = (t["v"] as List<Any?>).map { num(it).toFloat() }.toFloatArray()
                s.energy = num(t["energy"])
            }
        }
        val byId = songs.associateBy { it.id }
        for ((i, c) in list("moods").withIndex()) {
            val events = (c["events"] as List<Map<String, Any?>>).map {
                Mood.Event(it["id"] as String, How.of(it["how"] as String)!!, 0L, it["w"]?.let(::num) ?: 1.0, it["probe"] == true)
            }
            assertEquals("over $i $events", num(c["over"]).toInt(), Mood.overAt(events, byId::get))
            assertEquals("run $i $events", num(c["run"]).toInt(), Mood.searchRun(events))
            val want = c["mood"] as Map<String, Any?>?
            val got = Mood.of(events, byId::get)
            if (want == null) { assertNull("$i", got); continue }
            got!!
            assertEquals("energy $i", want["energy"]?.let(::num), got.energy)
            assertEquals("hi $i", num(want["hi"]), got.hi, 0.0)
            assertEquals("lo $i", num(want["lo"]), got.lo, 0.0)
            for ((id, x) in want["each"] as Map<String, List<Any?>>) {
                val t = byId.getValue(id)
                assertEquals("$i near $id", num(x[0]), got.near(t.v!!), 1e-12)
                assertEquals("$i away $id", num(x[1]), got.away(t.v!!), 1e-12)
                assertEquals("$i tier $id", num(x[2]).toInt(), got.tier(t))
                assertEquals("$i score $id", num(x[3]), got.score(t), 1e-12)
                assertEquals("$i fits $id", x[4] as Boolean, got.fits(t))
            }
        }
    }
}
