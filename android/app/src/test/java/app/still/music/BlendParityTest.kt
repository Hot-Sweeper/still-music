package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone plans crossfades exactly like the computer (Blend.kt against
 * planBlend in app/blend.js): every case in blend-cases.json (written by
 * tools/blend-reference.mjs from the JavaScript itself) must give the same
 * kind, the same times within 1e-9 s and the same curves within 1e-5 (in
 * December 2026 all of it came out bit for bit the same: the curves are
 * stored as the shortest decimal of each float32, read back as float32).
 * Robolectric only for org.json, so the songs are read with Song.of from the
 * same JSON the home syncs, through Android's own JSONObject.
 */
@RunWith(AndroidJUnit4::class)
class BlendParityTest {
    private val ref by lazy { JSONObject(javaClass.classLoader!!.getResourceAsStream("blend-cases.json")!!.bufferedReader().readText()) }

    private fun near(what: String, want: Double, got: Double) = assertEquals(what, want, got, 1e-9)
    private fun opt(o: JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.getDouble(k)

    private fun curve(what: String, want: JSONObject, got: FloatArray?) {
        assertNotNull(what, got)
        val n = want.getInt("n")
        val step = want.getInt("step")
        val v: JSONArray = want.getJSONArray("v")
        assertEquals("$what length", n, got!!.size)
        var j = 0
        for (i in 0 until n) {
            if (i % step != 0 && i != n - 1) continue
            assertEquals("$what[$i]", v.getDouble(j++).toFloat().toDouble(), got[i].toDouble(), 1e-5)
        }
        assertEquals("$what points", v.length(), j)
    }

    private val tracks by lazy { ref.getJSONArray("songs").let { a -> List(a.length()) { Track(a.getJSONObject(it)) } } }

    @Test fun libraryChangesUseTheDesktopPercentilesAndIndependentFallbacks() {
        val lib = StillMusicApp.instance.library
        val paired = tracks.filter { it.loud != null && it.peakDb != null }
        val small = paired.take(19)
        val excluded = listOf(
            Track(JSONObject("""{"id":"failed","loud":-50,"peakDb":0,"loudFailed":true}""")),
            Track(JSONObject("""{"id":"preview","loud":-50,"peakDb":0,"web":true}""")),
            Track(JSONObject("""{"id":"unknown","peakDb":0}""")),
        )
        lib.set(Snapshot(tracks = small + excluded))
        val fallback = ref.getJSONObject("small")
        near("default crest", fallback.getDouble("crest"), Sound.crest)
        for (choice in Leveling.LEVELS.keys) {
            Sound.useLevelTo(choice)
            near(choice, fallback.getJSONObject("targets").getDouble(choice), Sound.target)
        }
        Sound.useLevelTo("normal")
        val twentieth = tracks.first { it.loud != null && it.peakDb == null }
        lib.edit { it.copy(tracks = it.tracks + twentieth, archived = setOf(twentieth.id)) }
        near("lower median including archived", (small + twentieth).map { it.loud!! }.sorted()[9], Sound.target)
        near("still 19 peaks", 17.0, Sound.crest)
        lib.edit { it.copy(tracks = it.tracks + paired[19]) }
        near("lower 95th percentile", paired.take(20).map { it.peakDb!! - it.loud!! }.sorted()[18], Sound.crest)
        val levels = lib.now.levelReference
        lib.edit { it.copy(history = listOf(twentieth.id), archived = emptySet()) }
        assertSame(levels, lib.now.levelReference)
        lib.set(Snapshot())
        near("no songs", -14.0, Sound.target)
        near("no peaks", 17.0, Sound.crest)
    }

    @Test fun everySongPlaysAtTheDesktopGainForEachLevel() {
        StillMusicApp.instance.library.set(Snapshot(tracks = tracks))
        val library = ref.getJSONObject("library")
        near("library crest", library.getDouble("crest"), Sound.crest)
        val gains = ref.getJSONArray("gains")
        assertEquals(381, tracks.size * Leveling.LEVELS.size)
        Sound.useLevel(true)
        for ((i, choice) in Leveling.LEVELS.keys.withIndex()) {
            Sound.useLevelTo(choice)
            near(choice, library.getJSONObject("targets").getDouble(choice), Sound.target)
            for ((j, track) in tracks.withIndex()) {
                val got = Leveling.songGain(Sound.levelFor(track), Adjust.NONE)
                near("song $j at $choice", gains.getJSONArray(j).getDouble(i), got)
            }
        }
        Sound.useLevel(false)
        for (track in tracks) near("off", 0.0, Leveling.songGain(Sound.levelFor(track), Adjust.NONE))
    }

    @Test fun everyCaseIsTheSame() {
        val songs = ref.getJSONArray("songs").let { a -> List(a.length()) { Blend.Song.of(a.getJSONObject(it)) } }
        val crest = Leveling.reference(tracks).crest
        val cases = ref.getJSONArray("cases")
        val kinds = HashMap<String, Int>()
        for (c in 0 until cases.length()) {
            val k = cases.getJSONObject(c)
            val what = "case $c (songs ${k.getInt("a")} into ${k.getInt("b")})"
            val got = Blend.plan(songs[k.getInt("a")], songs[k.getInt("b")], k.getBoolean("level"), k.getDouble("target"), opt(k, "duration"), crest)
            if (k.isNull("plan")) { assertNull(what, got); kinds.merge("none", 1, Int::plus); continue }
            val p = k.getJSONObject("plan")
            assertNotNull(what, got)
            got!!
            assertEquals("$what kind", p.getString("kind"), got.kind)
            kinds.merge(got.kind, 1, Int::plus)
            near("$what at", p.getDouble("at"), got.at)
            near("$what end", p.getDouble("end"), got.end)
            near("$what stop", p.getDouble("stop"), got.stop)
            near("$what land", p.getDouble("land"), got.land)
            near("$what offset", p.getDouble("offset"), got.offset)
            near("$what outDur", p.getDouble("outDur"), got.outDur)
            near("$what inDur", p.getDouble("inDur"), got.inDur)
            near("$what hold", p.getDouble("hold"), got.hold)
            val swap = opt(p, "swap")
            if (swap == null) assertNull("$what swap", got.swap) else near("$what swap", swap, got.swap!!)
            val echo = opt(p, "echoAt")
            if (echo == null) assertNull("$what echoAt", got.echoAt) else near("$what echoAt", echo, got.echoAt!!)
            val last = opt(p, "last")
            if (last == null) assertNull("$what last", got.last) else near("$what last", last, got.last!!)
            if (p.has("out")) {
                curve("$what out", p.getJSONObject("out"), got.out)
                curve("$what in", p.getJSONObject("in"), got.inn)
            } else {
                assertNull("$what out", got.out)
                assertNull("$what in", got.inn)
            }
        }
        // The reference covers every kind of ending.
        for (kind in listOf("fade", "cut", "ring", "plain", "none")) assertTrue("cases of $kind: $kinds", (kinds[kind] ?: 0) > 0)
        assertTrue(cases.length() >= 300)
    }

    @Test fun songsReadLikeTheJavaScript() {
        val s = Blend.Song.of(JSONObject("""{"loud":null,"duration":0,"edges":{"in":0,"rise":1,"out":100,"end":0},"feel":{"bpm":120,"beat":null}}"""))
        assertNull(s.loud)
        assertNull(Blend.beatOf(s)) // no pulse: no clear beat
        assertNull(Blend.plan(s, s))
        val t = Blend.Song.of(JSONObject("""{"duration":200,"feel":{"bpm":120,"beat":null,"pulse":0.5}}"""))
        assertEquals(.5, Blend.beatOf(t)!!, 0.0)
        assertEquals(1.0, Blend.nextBeat(t, .9), 0.0) // a null beat counts as 0, as in JS
        assertEquals(194.0, Blend.plan(t, t)!!.at, 0.0)
        assertEquals(94.0, Blend.plan(Blend.Song.of(JSONObject("{}")), t, duration = 100.0)!!.at, 0.0)
        assertNull(Blend.Song.of(JSONObject("""{"edges":{"in":1}}""")).edges) // no end: not measured
    }
}
