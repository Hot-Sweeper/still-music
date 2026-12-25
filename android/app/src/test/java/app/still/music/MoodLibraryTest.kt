package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.Mood.How
import app.still.music.listen.MoodNumbers
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The mood on a real library, only on the machine that holds one (a private folder outside the repository, never
 * committed): the desktop's numbers for a real drive (tools in that folder), the picks that followed, and how long one
 * plan takes on about 1,900 songs. Skipped everywhere else. No song names here: the events are ids from that folder.
 */
@RunWith(AndroidJUnit4::class)
class MoodLibraryTest {
    private val root = File(System.getenv("STILL_MOOD_DATA") ?: "build/mood-data")
    private val library = File(root, "mood/data/library.json")
    private val drive = File(root, "mood-android/private/drive.json")

    @After fun tearDown() { Listening.prepare(emptyList()) }

    @Test fun hisDriveOnHisLibrary() {
        assumeTrue("needs the private library", library.isFile && drive.isFile)
        val lib = JSONObject(library.readText())
        val archived = lib.optJSONObject("archived")
        val all = lib.getJSONObject("tracks")
        val tracks = all.keys().asSequence().filter { archived?.has(it) != true }.map { Track(all.getJSONObject(it)) }.toList()
        Sync.pretend("Ares", 1284)
        Sound.hold()
        StillMusicApp.instance.library.set(Snapshot(tracks = tracks))
        val space = Listening.prepare(tracks)
        val d = JSONObject(drive.readText())
        val sample = d.getJSONArray("sample").let { a -> List(a.length()) { a.getString(it) } }
        val cases = d.getJSONObject("cases")
        var off = 0
        var compared = 0
        for (name in cases.keys()) {
            val c = cases.getJSONObject(name)
            val ev = c.getJSONArray("events")
            val events = List(ev.length()) { i -> ev.getJSONArray(i).let { Mood.Event(it.getString(0), How.of(it.getString(1))!!, 0) } }
            val mood = Mood.of(events) { space.byId[it] }!!
            assertEquals("$name energy", c.getDouble("energy"), mood.energy!!, 1e-6)
            assertEquals("$name hi", c.getDouble("hi"), mood.hi, 1e-6)
            assertEquals("$name lo", c.getDouble("lo"), mood.lo, 1e-6)
            sample.forEachIndexed { i, id ->
                val t = space.byId.getValue(id)
                assertEquals("$name near", c.getJSONArray("near").getDouble(i), mood.near(t.v!!), 1e-5)
                assertEquals("$name away", c.getJSONArray("away").getDouble(i), mood.away(t.v!!), 1e-5)
                compared++
                if (c.getJSONArray("tier").getInt(i) != mood.tier(t)) off++
            }
            val tiers = c.getJSONObject("tierOf")
            for (id in tiers.keys()) assertEquals("$name tier", tiers.getInt(id), mood.tier(space.byId.getValue(id)))
        }
        assertEquals("tiers the desktop gives differently", 0, off)

        // after the calm songs ended: what Still plays next fits, never the song somebody complained about, never two misses.
        val snap = StillMusicApp.instance.library.now
        val pool = space.songs.filter { it.v != null }
        val e1 = cases.getJSONObject("e1").getJSONArray("events").let { a -> List(a.length()) { i -> a.getJSONArray(i).let { Mood.Event(it.getString(0), How.of(it.getString(1))!!, 0) } } }
        val mood = Mood.of(e1) { space.byId[it] }!!
        val dem = d.getString("dem")
        val seed = space.byId.getValue(e1.last().id)
        val skip = e1.map { it.id }.toSet()
        val firsts = HashMap<String, Int>()
        repeat(20) {
            val next = Stats.moodRadio(snap, pool, seed, mood, 5, skip, MoodNumbers.DICE)
            assertEquals(5, next.size)
            assertTrue("every pick fits", next.all { mood.tier(space.byId.getValue(it)) == 0 })
            assertFalse("never the song somebody skipped that day", dem in next)
            firsts.merge(next.first(), 1, Int::plus)
        }
        // Had it come anyway and been skipped: nothing of its sort next.
        val after = Mood.of(e1 + Mood.Event(dem, How.Skipped, 0)) { space.byId[it] }!!
        repeat(10) {
            val next = Stats.moodRadio(snap, pool, seed, after, 5, skip + dem, MoodNumbers.DICE)
            assertTrue(next.none { after.tier(space.byId.getValue(it)) == 2 })
        }

        // One plan as the phone makes it (QueuePicks: both paths, ten songs each), timed.
        val times = (1..12).map {
            val t0 = System.nanoTime()
            val heard = Mood.of(e1) { space.byId[it] }!!
            Stats.moodRadio(snap, pool, seed, heard, 10, skip, MoodNumbers.DICE)
            val skipped = Mood.of(e1 + Mood.Event(dem, How.Skipped, 0)) { space.byId[it] }!!
            Stats.moodRadio(snap, pool, seed, skipped, 10, skip + dem, MoodNumbers.DICE)
            (System.nanoTime() - t0) / 1e6
        }.drop(2).sorted()
        println("Mood on a real library: ${tracks.size} songs, $compared song checks, firsts ${firsts.size} different; one plan (two paths of ten) median ${"%.0f".format(times[times.size / 2])} ms, slowest ${"%.0f".format(times.last())} ms (JVM)")

        // The same plan the way Next asks it now (QueuePicks.walk through MoodPick), and once more after three fitting
        // songs were skipped (the mood ends: a turn first, then the walk), timed.
        val moodLib = app.still.music.listen.MoodPick.Lib({ space.byId[it] }, Stats.tasteOf(snap))
        val fitting = pool.filter { it.id !in skip && it.id != dem && mood.fits(it) }.take(3)
        val over = e1 + fitting.map { Mood.Event(it.id, How.Skipped, 0) }
        assertTrue("three fitting skips end the mood", Mood.overAt(over) { space.byId[it] } >= 0)
        val overMood = Mood.of(over) { space.byId[it] }!!
        val turned = app.still.music.listen.Signals.turn(over, pool.filter { it.id !in skip }, overMood, { space.byId[it] }, moodLib::known, emptyMap()) { .5 }
        fun plan(evs: List<Mood.Event>, extra: Set<String>): Double {
            val t0 = System.nanoTime()
            val m = Mood.of(evs) { space.byId[it] }!!
            val got = app.still.music.listen.MoodPick.pick(evs, 10, m, space.byId.getValue(evs.last().id), pool, moodLib, skip + extra, setOf(seed.id), false, false).first
            assertEquals(10, got.size)
            return (System.nanoTime() - t0) / 1e6
        }
        val picks = (1..12).map { plan(e1, emptySet()) + plan(e1 + Mood.Event(dem, How.Skipped, 0), setOf(dem)) }.drop(2).sorted()
        val turns = (1..12).map { plan(over, fitting.map { it.id }.toSet() + dem) }.drop(2).sorted()
        println("Next on a real library (MoodPick): one plan median ${"%.0f".format(picks[picks.size / 2])} ms, slowest ${"%.0f".format(picks.last())} ms; after three fitting skips (${if (turned != null) "a turn first" else "no known song to turn to"}) median ${"%.0f".format(turns[turns.size / 2])} ms (JVM)")
    }
}
