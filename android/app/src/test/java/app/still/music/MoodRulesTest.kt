package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.MoodWorld.calm
import app.still.music.MoodWorld.loud
import app.still.music.MoodWorld.sortOf
import app.still.music.listen.ListenMeter
import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.Mood.How
import app.still.music.listen.MoodNumbers
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The nine rules of docs/mood.md, one by one, on a made up library ([MoodWorld]). The queue's part is in MoodTreeTest. */
@RunWith(AndroidJUnit4::class)
class MoodRulesTest {
    private var now = 1_766_600_000_000L
    private val library get() = StillMusicApp.instance.library

    private fun heard(id: String, seconds: Double, saved: Boolean = false, sought: Boolean = false, rested: Boolean = false,
                      failed: Boolean = false, startMs: Long = 0) =
        ListenMeter.Heard(id, seconds, false, null, failed, saved, sought, false, 180_000, rested, startMs)

    /** A song plays and leaves after [seconds], [MoodSession] counts it as the app does (Profile.finish). */
    private fun play(id: String, seconds: Double, probe: Boolean = false): How? {
        MoodSession.began(id, probe)
        now += (seconds * 1000).toLong()
        return MoodSession.leave(heard(id, seconds), 180.0)?.how
    }
    private fun pick(id: String) { now += 1000; MoodSession.picked(id) }

    @Before fun setUp() {
        MoodWorld.load(liked = listOf("l0"))
        Profile.clock = { now }
        MoodSession.clock = { now }
        MoodSession.reset()
        Stats.endExploring()
    }

    @After fun tearDown() {
        MoodSession.reset()
        MoodSession.clock = { Profile.clock() }
        Profile.clock = System::currentTimeMillis
        Stats.endExploring()
        Listening.prepare(emptyList())
    }

    // 1. One mood, everywhere: Freeplay's next songs come from it too, not from long term taste.
    @Test fun freeplayFollowsTheMood() {
        play("l3", 180.0)
        pick("c0"); pick("a1"); pick("c2")
        repeat(20) {
            val next = Freeplay.batch(library.now)
            assertTrue("calm after calm songs: $next", next.isNotEmpty() && next.all(::calm))
        }
    }

    // 2. Your hand sets the mood, also after the songs played; what ran before two of them counts a quarter.
    @Test fun songsYouPickedSetTheMoodAfterTheyPlayed() {
        repeat(5) { play("l$it", 180.0) }
        pick("c0"); pick("c1")
        assertEquals(How.Picked, play("c0", 180.0))
        assertEquals(How.Picked, play("c1", 180.0))
        val events = MoodSession.now()
        assertEquals(listOf("c0:picked", "c1:picked"), events.takeLast(2).map { it.toString() })
        val mood = MoodSession.mood()!!
        println("Mood after five loud songs heard and two calm ones picked: energy ${"%.3f".format(mood.energy)}")
        assertTrue(mood.energy!! < .3)
        // Heard songs only (Still's choice) count .6 each: the same five songs alone are simply loud.
        assertTrue(MoodWorld.mood(*Array(5) { "l$it" to How.Heard })!!.energy!! > .8)
    }

    // 3. Any early skip is a "not now", liked songs included; exploring starts only when both skipped songs fitted.
    @Test fun anEarlySkipOfALikedSongIsANotNow() {
        pick("c0"); play("c0", 180.0); pick("c1")
        assertFalse(MoodSession.fits("l0"))
        assertEquals(How.Skipped, play("l0", 8.0))
        assertEquals(2, MoodSession.mood()!!.tier(MoodWorld.song("l1")))
        // Long term: the liked song only rests, and two such skips that did not fit start nothing new.
        assertEquals(Stats.Result.Known, Stats.count(heard("l0", 8.0), 180.0, liked = true, fits = false))
        now += 60_000
        assertEquals(Stats.Result.Known, Stats.count(heard("l0", 6.0), 180.0, liked = true, fits = false))
        assertFalse(Stats.exploring)
        // Two that fitted the mood did: then it was about knowing them.
        assertEquals(Stats.Result.Known, Stats.count(heard("c0", 8.0), 180.0, liked = true, fits = true))
        now += 60_000
        assertEquals(Stats.Result.Known, Stats.count(heard("c1", 8.0), 180.0, liked = true, fits = true))
        assertTrue(Stats.exploring)
    }

    // When leaving counts as a skip (app/upnext.js endOf): not let run. Still's songs before two thirds, yours within 30 s.
    @Test fun aSongNotLetRunIsASkip() {
        fun c(seconds: Double, picked: Boolean = false, byNext: Boolean = true, d: Double = 180.0, saved: Boolean = false, sought: Boolean = false,
              rested: Boolean = false, failed: Boolean = false, startMs: Long = 0) =
            MoodSession.classify(heard("x", seconds, saved, sought, rested, failed, startMs), d, picked, byNext)
        assertEquals(How.Skipped, c(8.0))
        assertEquals(How.Skipped, c(8.0, picked = true))
        // Still's song left after 40 s or two minutes was not let run; two thirds of it is.
        assertEquals(How.Skipped, c(40.0))
        assertEquals(How.Skipped, c(119.0))
        assertEquals(How.Heard, c(121.0))
        assertEquals(How.Picked, c(40.0, picked = true))
        assertEquals(How.Skipped, c(29.0, picked = true))
        // Length unknown: 90 s for Still's (so a minute), 60 s for yours (so 30 s).
        assertEquals(How.Skipped, c(59.0, d = 0.0))
        assertEquals(How.Heard, c(61.0, d = 0.0))
        assertEquals(How.Picked, c(31.0, picked = true, d = 0.0))
        // A short song of yours: its first half.
        assertEquals(How.Skipped, c(20.0, picked = true, d = 50.0))
        assertEquals(How.Picked, c(26.0, picked = true, d = 50.0))
        // The first half second: only a press of Next counts.
        assertEquals(How.Skipped, c(.2))
        assertNull(c(.2, byNext = false))
        // Says nothing: a seek, a failed song, a pause of three minutes or more, before the limit. Saved: kept.
        assertNull(c(8.0, sought = true))
        assertEquals(How.Heard, c(150.0, sought = true))
        assertNull(c(8.0, failed = true))
        assertEquals(How.Heard, c(8.0, saved = true))
        assertNull(c(8.0, rested = true))
        assertEquals(How.Heard, c(70.0, rested = true))
        // Begun part way (a restart, a handoff): what played before counts as heard.
        assertEquals(How.Heard, c(4.0, startMs = 125_000))
        assertEquals(How.Skipped, c(4.0, startMs = 95_000))
        assertEquals(How.Picked, c(4.0, picked = true, startMs = 95_000))
        // A leave that says nothing leaves no event.
        MoodSession.began("c0", false)
        assertNull(MoodSession.leave(heard("c0", 5.0, sought = true), 180.0)?.how)
        assertTrue(MoodSession.now().isEmpty())
        // The long term counts keep their own 30 s: a song of Still's left at 40 s is no skip there.
        assertEquals(Stats.Result.Neutral, Stats.count(heard("m3", 40.0), 180.0, liked = false))
    }

    // 4. Every skip changes what comes next, at once: never two of the skipped sort in a row while anything else is left.
    @Test fun neverTwoOfTheSkippedSortInARow() {
        pick("c0"); pick("a0"); pick("c1")
        listOf("c0", "a0", "c1").forEach { play(it, 180.0) }
        play("a2", 180.0)
        assertEquals(How.Skipped, play("l4", 5.0))
        val mood = MoodSession.mood()!!
        val pool = Listening.space.songs.filter { it.v != null }
        repeat(30) {
            val next = Stats.moodRadio(library.now, pool, MoodWorld.song("a2"), mood, 8, setOf("c0", "a0", "c1", "a2", "l4"), MoodNumbers.DICE)
            assertTrue("no loud song after a loud one was skipped: $next", next.none(::loud))
        }
        // Even from a middle mood, with nothing calm said: the loud sort stays away after its skip.
        MoodSession.reset()
        repeat(3) { play("m$it", 180.0) }
        play("l5", 4.0)
        val after = MoodSession.mood()!!
        assertTrue(Listening.space.songs.filter(::isLoud).all { after.tier(it) == 2 })
        val walk = Stats.moodRadio(library.now, pool, MoodWorld.song("m2"), after, 12, setOf("m0", "m1", "m2", "l5"), MoodNumbers.DICE)
        assertTrue(walk.isNotEmpty() && walk.none(::loud))
    }
    private fun isLoud(s: app.still.music.listen.SoundSpace.Song) = loud(s.id)

    // 4, when nothing else is left: the pool holds only the skipped sort, the walk still goes on.
    @Test fun theSkippedSortWhenNothingElseIsLeft() {
        repeat(3) { play("m$it", 180.0) }
        play("l0", 4.0)
        val mood = MoodSession.mood()!!
        val pool = Listening.space.songs.filter { loud(it.id) }
        val next = Stats.moodRadio(library.now, pool, MoodWorld.song("m2"), mood, 3, setOf("l0"), MoodNumbers.DICE)
        assertEquals(3, next.size)
    }

    // 6. Something risky only after three songs heard through, never right after your own, never twice in a row.
    @Test fun probesWaitTheirTurn() {
        pick("c0")
        fun withCurrent(id: String) = MoodSession.now() + Mood.Event(id, How.Heard, now)
        play("c0", 180.0)
        play("c1", 180.0)
        assertFalse("not yet three", MoodSession.probeAllowed(withCurrent("c2").takeLast(2), false))
        assertFalse("right after your own song", MoodSession.probeAllowed(MoodSession.now() + Mood.Event("c2", How.Picked, now), false))
        assertTrue("three not skipped, the last Still's", MoodSession.probeAllowed(withCurrent("c2"), false))
        play("c2", 180.0)
        assertTrue(MoodSession.probeAllowed(withCurrent("c3"), false))
        assertFalse("never right after a skip", MoodSession.probeAllowed(MoodSession.now() + Mood.Event("a9", How.Skipped, now) + Mood.Event("c3", How.Heard, now), false))
        assertFalse("never twice in a row", MoodSession.probeAllowed(withCurrent("c3"), true))
        // A skipped probe: the safest pick next, and no probe for the next eight songs.
        MoodSession.began("m0", true)
        assertTrue(MoodSession.safest)
        now += 5_000
        assertEquals(How.Skipped, MoodSession.leave(heard("m0", 5.0), 180.0)?.how)
        val allowed = (1..10).map { i ->
            play("a$i", 180.0)
            MoodSession.probeAllowed(withCurrent("c${i + 3}"), false)
        }
        // Each check is the plan made while the next song plays, for the one after it: the probe's next eight songs
        // come without one (the first, right after it, is the safest pick), the ninth may be one again.
        assertEquals(listOf(false, false, false, false, false, false, true, true, true, true), allowed)
    }

    // A probe comes from just off the mood's energy (tier 1), never far over it, never like what was skipped.
    @Test fun aProbeIsJustOffTheMood() {
        repeat(4) { play("m$it", 180.0) }
        val mood = MoodSession.mood()!!
        assertEquals(0, mood.tier(MoodWorld.song("m6")))
        assertEquals("calm under a middle mood: only if nothing fits, so a probe may try it", 1, mood.tier(MoodWorld.song("c4")))
        assertEquals("far over: never", 2, mood.tier(MoodWorld.song("l4")))
        play("a3", 4.0)
        assertEquals("like a skipped song: never", 2, MoodSession.mood()!!.tier(MoodWorld.song("a4")))
    }

    // 8. A session ends after 45 minutes without music.
    @Test fun aSessionEndsAfterAPause() {
        pick("l0"); play("l0", 180.0)
        now += MoodNumbers.SESSION_GAP - 1
        assertEquals(1, MoodSession.now().size)
        now += 2
        assertTrue(MoodSession.now().isEmpty())
        assertNull(MoodSession.mood())
        // A long session goes on as long as the music does.
        repeat(30) { play("c${it % 16}", 180.0) }
        assertTrue(MoodSession.now().size >= 30)
    }

    // 9. On the device, across a restart for the length of a session: one small file.
    @Test fun theSessionOutlivesTheProcessForItsLength() {
        pick("c0"); play("c0", 180.0); play("l1", 3.0)
        repeat(70) { play("a${it % 16}", 180.0) }
        MoodSession.flush()
        val file = File(StillMusicApp.instance.filesDir, "mood.json")
        assertTrue(file.isFile)
        println("mood.json: ${file.length()} bytes for ${MoodSession.now().size} events")
        assertTrue(file.length() < 4_000)
        val before = MoodSession.now().map { it.toString() to it.at }
        MoodSession.reload()
        assertEquals(before, MoodSession.now().map { it.toString() to it.at })
        // Back after the session ended: nothing.
        MoodSession.reload()
        now += MoodNumbers.SESSION_GAP + 1
        assertTrue(MoodSession.now().isEmpty())
    }

    // Still Connect: the last events go along, tolerated when missing or odd.
    @Test fun theSessionGoesAlongToAnotherDevice() {
        pick("c0"); play("c0", 180.0); play("l1", 3.0)
        repeat(30) { play("a${it % 16}", 180.0) }
        val wire = MoodSession.wire()!!
        assertEquals(MoodNumbers.SENT, wire.length())
        assertEquals("heard", wire.getJSONObject(wire.length() - 1).getString("how"))
        MoodSession.reset()
        assertNull(MoodSession.wire())
        MoodSession.adopt(null)
        MoodSession.adopt(org.json.JSONArray())
        assertTrue(MoodSession.now().isEmpty())
        val odd = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", "c3").put("how", "picked"))
            .put(org.json.JSONObject().put("id", "l2").put("how", "skipped").put("at", now + 999_999))
            .put(org.json.JSONObject().put("id", "x").put("how", "loved"))
            .put("nonsense")
        MoodSession.adopt(odd)
        assertEquals(listOf("c3:picked", "l2:skipped"), MoodSession.now().map { it.toString() })
        assertTrue(MoodSession.now().all { it.at <= now })
    }
}
