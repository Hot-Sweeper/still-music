package app.still.music.listen

import app.still.music.listen.Mood.How
import app.still.music.listen.Signals.End
import app.still.music.listen.Signals.Listen
import app.still.music.listen.Signals.Row
import java.util.Calendar
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

/**
 * Every touch says something (docs/signals.md; December 2026: "every micro interaction of the user can mean
 * things"): desktop/test/signals.test.mjs case for case, on the same made up songs (the same generator and seed):
 * what a touch is worth, what a song's end becomes, the mood with strengths and its end, the log.
 */
class SignalsTest {
    private val MIN = 60_000L
    private val DAY = 86_400_000L

    /** The desktop's rng: doubles, as JavaScript computes it (the product loses its low bits there too). */
    private fun rng(seed0: Int): () -> Double {
        var seed = seed0.toDouble()
        return { seed = (seed * 1103515245.0 + 12345.0) % 2147483648.0; seed / 2147483648.0 }
    }

    private val tracks: List<SoundSpace.Song> = run {
        val r = rng(11)
        val out = ArrayList<SoundSpace.Song>()
        for ((name, ax) in listOf("calm" to (0 to .2), "soft" to (2 to .28), "loud" to (3 to .88), "mid" to (5 to .55))) for (i in 0 until 14) {
            val v = FloatArray(8)
            v[ax.first] = 1f
            for (k in 0 until 8) v[k] = (v[k] + (r() - .5) * .6).toFloat()
            val n = sqrt(v.sumOf { it.toDouble() * it })
            for (k in 0 until 8) v[k] = (v[k] / n).toFloat()
            out += SoundSpace.Song("$name$i", null, null, null, artist = "$name artist ${i % 5}", title = "$name song $i",
                feel = SoundSpace.Feel(2, 90.0 + i, 0.0, null, null, null)).also { it.v = v; it.energy = ax.second + (r() - .5) * .06 }
        }
        out
    }
    private val byId = tracks.associateBy { it.id }
    private val song: (String) -> SoundSpace.Song? = { byId[it] }
    private fun kind(id: String?) = id?.trimEnd { it.isDigit() }
    private val taste: (SoundSpace.Song) -> SoundSpace.Taste = { t -> SoundSpace.Taste(if (Regex("[1-6]$").containsMatchIn(t.id)) 4 else 0, 0, 0L, false, 0L) }
    private fun ev(vararg list: Triple<String, How, Double?>) = list.map { (id, how, w) -> Mood.Event(id, how, 0L, w ?: 1.0) }
    private fun e(id: String, how: How, w: Double? = null) = Triple(id, how, w)
    private fun L(heard: Double = 200.0, duration: Double = 200.0, picked: Boolean = false, touches: Map<String, Int>? = null,
                  byNext: Boolean = false, back: Boolean = false, other: Boolean = false, sought: Boolean = false,
                  aheadAt: Double = 0.0, failed: Boolean = false, search: Int = 0) =
        Listen(heard, duration, picked, failed, sought, byNext = byNext, touches = touches, back = back, other = other, aheadAt = aheadAt, search = search)

    /** upnext.js pickBy on this library (pool: every song; recent songs wait for seven in ten of it). */
    private fun pickBy(events: List<Mood.Event>, n: Int, random: () -> Double): List<String> {
        val mood = Mood.of(events, song)!!
        val seed = events.lastOrNull { it.how != How.Skipped && song(it.id)?.v != null }?.let { song(it.id) }!!
        val recent = events.map { it.id }.reversed().distinct()
        val skip = recent.take((tracks.size * .7).toInt()).toSet()
        return MoodPick.pick(events, n, mood, seed, tracks, MoodPick.Lib(song, taste, now = 0L), skip, setOfNotNull(recent.firstOrNull()), false, false, random).first
    }

    @Test fun aSongLetRunCountsMoreWithWhatYouDidInItLessWithAJumpAhead() {
        assertEquals(End(How.Heard, 1.0), Signals.endWith(L()))
        // A song nothing was done in.
        assertEquals(End(How.Heard, 1.0), Signals.endWith(L(touches = null)))
        assertEquals(End(How.Skipped, 1.0), Signals.endWith(L(touches = null, heard = 4.0, byNext = true)))
        assertTrue(Signals.endWith(L(touches = mapOf("louder" to 1)))!!.w > 1)
        assertTrue(Signals.endWith(L(touches = mapOf("replay" to 2)))!!.w > Signals.endWith(L(touches = mapOf("louder" to 1)))!!.w)
        assertTrue(Signals.endWith(L(touches = mapOf("ahead" to 1)))!!.w < 1)
        // Two of a kind count, more do not; the whole stays within bounds.
        assertEquals(Signals.touched(mapOf("replay" to 2)), Signals.touched(mapOf("replay" to 9)), 0.0)
        assertTrue(Signals.endWith(L(touches = mapOf("hit" to 2, "save" to 2, "like" to 2)))!!.w <= 1.8)
        // Turned down is hardly anything: somebody may only be talking.
        assertTrue(Signals.endWith(L(touches = mapOf("softer" to 1)))!!.w >= .9)
    }

    @Test fun aSkipIsClearestAtTheStartAndFadesToTwoThirds() {
        fun at(heard: Double, touches: Map<String, Int>? = null, back: Boolean = false, other: Boolean = false) =
            Signals.endWith(L(heard = heard, byNext = true, touches = touches, back = back, other = other))
        assertEquals(End(How.Skipped, 1.0), at(5.0))
        assertTrue(at(60.0)!!.w < 1 && at(60.0)!!.w > at(120.0)!!.w && at(120.0)!!.w >= .6)
        assertEquals(How.Heard, at(140.0)!!.how)
        // Left for the song before, or for one you chose: it only gave way.
        assertTrue(at(5.0, back = true)!!.w <= .4)
        assertTrue(at(5.0, other = true)!!.w < 1)
        // A skip after you turned it up is a milder one; after goosebumps it is none.
        assertTrue(at(20.0, mapOf("louder" to 1))!!.w < 1)
        assertEquals(How.Heard, at(20.0, mapOf("hit" to 1))!!.how)
        // Asked for less of it, or put away: a no even when it ran to its end.
        assertEquals(End(How.Skipped, 1.0), Signals.endWith(L(touches = mapOf("less" to 1))))
        assertEquals(End(How.Skipped, 1.0), Signals.endWith(L(picked = true, touches = mapOf("gone" to 1))))
        assertNull(Signals.endWith(L(failed = true, touches = mapOf("like" to 1))))
    }

    @Test fun aMoveInTheSongAgainAPartAgainAheadToTheEndingOrByThePlayerItselfNothing() {
        assertEquals("again", Signals.seekKind(120.0, 1.0, 200.0, 100.0))
        assertEquals("replay", Signals.seekKind(10.0, 0.0, 200.0, 10.0))
        assertEquals("replay", Signals.seekKind(90.0, 60.0, 200.0, 60.0))
        assertEquals("ahead", Signals.seekKind(20.0, 80.0, 200.0, 20.0))
        assertNull(Signals.seekKind(20.0, 190.0, 200.0, 20.0))
        assertNull(Signals.seekKind(20.0, 25.0, 200.0, 20.0))
        assertNull("a handover or a retry starts in the middle", Signals.seekKind(0.0, 80.0, 200.0, .4))
        // Jumped into it and left soon after: tried, not taken. Listened on for a while: nothing is said.
        assertEquals(End(How.Skipped, .6), Signals.endWith(L(heard = 25.0, sought = true, touches = mapOf("ahead" to 1), aheadAt = 18.0)))
        assertNull(Signals.endWith(L(heard = 60.0, sought = true, touches = mapOf("ahead" to 1), aheadAt = 18.0)))
        assertNull(Signals.endWith(L(heard = 25.0, sought = true, touches = mapOf("ahead" to 1, "replay" to 1), aheadAt = 18.0)))
        assertNull(Signals.endWith(L(heard = 25.0, sought = true)))
        assertEquals(How.Heard, Signals.endWith(L(heard = 60.0, sought = true, touches = mapOf("replay" to 1)))!!.how)
    }

    @Test fun lookingForASongTheOneYouStayOnAfterTwoSkipsOrMoreIsWhatYouWanted() {
        val events = ev(e("calm0", How.Heard), e("loud1", How.Skipped), e("loud2", How.Skipped))
        assertEquals(2, Mood.searchRun(events))
        assertTrue(Signals.endWith(L(search = 2))!!.w >= 1.5)
        assertEquals(1.0, Signals.endWith(L(search = 1))!!.w, 0.0)
        // Songs jumped over do not make a run.
        assertEquals(0, Mood.searchRun(ev(e("calm0", How.Heard), e("loud1", How.Skipped, Signals.PASSED), e("loud2", How.Skipped, Signals.PASSED))))
        // Back to a skipped song: the skip was a slip.
        assertEquals(listOf("calm0", "loud1"), Signals.takeBack(events, "loud2").map { it.id })
        assertSame(events, Signals.takeBack(events, "calm0"))
    }

    @Test fun theMoodHearsTheStrengths() {
        fun energy(w: Double) = Mood.of(ev(e("calm0", How.Heard), e("loud1", How.Heard, w), e("calm2", How.Heard)), song)!!.energy!!
        assertTrue(energy(1.8) > energy(1.0) && energy(1.0) > energy(.4))
        // Taken out of Up next: nothing like it next. Only jumped over: far milder.
        fun away(w: Double) = Mood.of(ev(e("mid0", How.Heard), e("loud1", How.Skipped, w)), song)!!.away(byId.getValue("loud2").v!!)
        assertTrue(away(Signals.REMOVED) > away(Signals.PASSED) * 1.5)
        // Without strengths everything is as before.
        val plain = Mood.of(ev(e("calm0", How.Heard), e("loud1", How.Skipped)), song)!!
        val one = Mood.of(ev(e("calm0", How.Heard), e("loud1", How.Skipped, 1.0)), song)!!
        assertEquals(plain.score(byId.getValue("calm3")), one.score(byId.getValue("calm3")), 0.0)
    }

    @Test fun threeSkippedSongsThatFittedEndAMoodSongsThatDidNotFitNeverDo() {
        val calm = ev(e("calm0", How.Picked), e("calm1", How.Picked), e("calm2", How.Heard))
        // His drive.
        val drive = calm + ev(e("loud1", How.Skipped), e("loud2", How.Skipped), e("loud3", How.Skipped))
        assertEquals(-1, Mood.overAt(drive, song))
        for (s in 1 until 30) for (id in pickBy(drive, 3, rng(s))) assertNotEquals("loud", kind(id))
        assertEquals("calm", kind(pickBy(drive, 1, rng(4))[0]))
        // Calm songs skipped three times: something else, a song you know, and nothing clearly louder.
        val done = calm + ev(e("calm4", How.Skipped), e("calm5", How.Skipped), e("calm6", How.Skipped))
        assertEquals(3, Mood.overAt(done, song))
        assertEquals("two are not enough", -1, Mood.overAt(done.dropLast(1), song))
        // One that did not fit among them only puts it off by a song.
        assertEquals(-1, Mood.overAt(calm + ev(e("calm4", How.Skipped), e("loud5", How.Skipped), e("calm5", How.Skipped)), song))
        assertEquals(3, Mood.overAt(calm + ev(e("calm4", How.Skipped), e("loud5", How.Skipped), e("calm5", How.Skipped), e("calm6", How.Skipped)), song))
        // An earlier skip of the same sort does not hide it.
        assertEquals(2, Mood.overAt(ev(e("calm9", How.Skipped), e("calm0", How.Heard), e("calm4", How.Skipped), e("calm5", How.Skipped), e("calm6", How.Skipped)), song))
        for (s in 1 until 30) {
            val first = pickBy(done, 3, rng(s))[0]
            assertEquals(first, "soft", kind(first))
            assertTrue(taste(byId.getValue(first)).plays > 0)
        }
        // Let run, it is the new mood; what was before hardly counts.
        val next = pickBy(done + ev(e("soft1", How.Heard, 1.6)), 4, rng(8))
        assertTrue(next.joinToString(), next.count { kind(it) == "soft" } >= 3)
        // Weak words (jumped over, went back) and probes never end a mood.
        assertEquals(-1, Mood.overAt(calm + ev(e("calm4", How.Skipped, .35), e("calm5", How.Skipped, .35), e("calm6", How.Skipped, .4)), song))
        assertEquals(-1, Mood.overAt(calm + listOf(Mood.Event("calm4", How.Skipped, 0L, probe = true), Mood.Event("calm5", How.Skipped, 0L, probe = true),
            Mood.Event("calm6", How.Skipped, 0L, probe = true)), song))
    }

    @Test fun twoMissesInARowTheNextIsNoLongerLeftToChance() {
        val events = ev(e("calm0", How.Picked), e("calm1", How.Heard), e("loud1", How.Skipped), e("loud2", How.Skipped))
        val first = HashSet<String>()
        for (s in 1 until 25) first += pickBy(events, 1, rng(s))[0]
        assertEquals(first.toString(), 1, first.size)
    }

    /** upnext.js plan: the heard path reads the playing song with its strength (QueuePicks does the same). */
    @Test fun whatYouDoInASongMovesTheHeardPath() {
        fun share(w: Double): Int {
            val events = ev(e("calm0", How.Heard), e("calm1", How.Heard)) + Mood.Event("mid1", How.Heard, 0L, w)
            return pickBy(events, 6, rng(5)).count { kind(it) == "mid" }
        }
        assertTrue("${share(1.8)} ${share(.3)}", share(1.8) >= share(.3))
    }

    @Test fun theLogStaysSmallAndLearnsWhichTouchesMeanSomething() {
        var log = emptyList<Row>()
        val now = 1_000_000_000_000L
        for (i in 0 until Signals.LOG_KEPT + 50) log = Signals.logged(log, Row(now + i, "look", "x"), now + i)
        assertEquals(Signals.LOG_KEPT, log.size)
        assertEquals(1, Signals.logged(listOf(Row(now - 91 * DAY, "like", "a")), Row(now, "like", "b"), now).size)
        assertEquals(emptyMap<String, Double>(), Signals.trustOf(emptyList()))
        // 20 songs turned up and let run the next day, 20 looked up and skipped the next day, 20 untouched half and half.
        val rows = ArrayList<Row>()
        for (i in 0 until 20) {
            rows += Row(now, "louder", "u$i"); rows += Row(now, "look", "l$i")
            rows += Row(now + DAY, "end", "u$i", "heard"); rows += Row(now + DAY, "end", "l$i", "skipped")
            rows += Row(now + DAY, "end", "n$i", if (i % 2 == 1) "heard" else "skipped")
        }
        val t = Signals.trustOf(rows)
        assertTrue("louder ${t["louder"]}", t.getValue("louder") > 1.2 && t.getValue("louder") <= 1.6)
        assertTrue("look ${t["look"]}", t.getValue("look") < .8 && t.getValue("look") >= .4)
        // One case hardly moves it, and the same session says nothing.
        val one = Signals.trustOf(listOf(Row(now, "louder", "a"), Row(now + DAY, "end", "a", "skipped"))).getValue("louder")
        assertTrue("one $one", one > .75 && one < 1)
        assertNull(Signals.trustOf(listOf(Row(now, "louder", "a"), Row(now + 5 * MIN, "end", "a", "heard")))["louder"])
        assertTrue(Signals.endWith(L(touches = mapOf("louder" to 1)), mapOf("louder" to 1.6))!!.w > Signals.endWith(L(touches = mapOf("louder" to 1)))!!.w)
        for (k in t.keys) assertTrue(k in Signals.TOUCH)
    }

    @Test fun howOftenASongStillChoseWasLetRunOnlyItsOwnChoicesOnlyThatWeek() {
        val now = 1_000_000_000_000L
        fun end(days: Double, by: String, how: String) = Row(now - (days * DAY).toLong(), "end", "a", how, by = by)
        val log = listOf(end(9.0, "still", "heard"), end(8.0, "still", "skipped"), end(2.0, "me", "heard"), end(2.0, "list", "skipped"),
            end(1.0, "still", "heard"), end(1.0, "still", "heard"), end(.5, "still", "skipped"))
        assertEquals(3 to 2, Signals.hitRate(log, now))
        assertEquals(2 to 1, Signals.hitRate(log, now - 7 * DAY))
    }

    @Test fun aSessionBeginsLikeAnEarlierOneAtThisHourNeverLikeOneAtAnother() {
        fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = Calendar.getInstance().apply { clear(); set(y, m, d, h, min, 0) }.timeInMillis
        val night = at(2026, 11, 15, 23, 0)
        val noon = at(2026, 11, 16, 12, 0)
        val now = at(2026, 11, 17, 22, 30)
        val rows = listOf("calm0", "calm1", "calm2", "calm3", "calm4").mapIndexed { i, id -> Signals.Ended(id, night + i * 3 * MIN, if (i == 1) How.Skipped else How.Heard) } +
            listOf("loud0", "loud1", "loud2").mapIndexed { i, id -> Signals.Ended(id, noon + i * 3 * MIN, How.Heard) }
        for (s in 1 until 20) {
            val open = Signals.openingOf(rows, now, rng(s))
            assertEquals(listOf("calm4", "calm3", "calm2", "calm0"), open.map { it.id })
            assertEquals("calm", kind(pickBy(open, 1, rng(s))[0]))
        }
        assertEquals(emptyList<Mood.Event>(), Signals.openingOf(rows, at(2026, 11, 17, 6, 0)))
        assertEquals(emptyList<Mood.Event>(), Signals.openingOf(emptyList(), now))
    }

    @Test fun inTheLongRunATouchedListenCountsMoreAndOnlyWithLearningOn() {
        var on = true
        var kept: List<ListeningProfile.Event> = emptyList()
        val store = object : ListeningProfile.Store {
            override fun load() = kept
            override fun save(events: List<ListeningProfile.Event>?) { kept = events ?: emptyList() }
        }
        val now = 1_000_000_000_000L
        fun weight(touch: Double): Double {
            kept = emptyList()
            val p = ListeningProfile(store, { on }, { now })
            p.listen("a", 100.0, 200.0, false, touch = touch)
            return p.model { null }.weight("a", 0.0)
        }
        assertTrue(weight(.5) > weight(0.0))
        assertEquals("a touch against it is for the moment only", weight(0.0), weight(-1.0), 0.0)
        kept = emptyList()
        val p = ListeningProfile(store, { on }, { now })
        p.listen("a", 100.0, 200.0, false)
        assertEquals(listOf(Signals.Ended("a", now, How.Heard)), p.ends())
        on = false
        assertEquals(emptyList<Signals.Ended>(), p.ends())
        // At most 1.2 is kept (its form in the file: SignalsPlayerTest).
        on = true
        val q = ListeningProfile(store, { on }, { now })
        q.listen("b", 100.0, 200.0, false, touch = 2.0)
        assertEquals(1.2, kept.last().touch, 0.0)
    }

    @Test fun theSoundIsKnownWithoutTheMoodWords() {
        fun vec(n: Int, s: Int) = FloatArray(n) { kotlin.math.sin(it * s.toDouble()).toFloat() }
        val songs = (1..3).map { SoundSpace.Song("s$it", vec(512, it), vec(768, it), null) }
        SoundSpace.prepare(songs, null)
        assertTrue(songs.all { it.v != null })
        assertTrue(songs.all { it.z == null })
    }

    @Test fun oneTitleByTwoNamesThatSoundsTheSameIsOneSong() {
        // The same upload credited twice (another artist, the same title and sound): never both in one walk.
        val base = tracks.filter { kind(it.id) == "calm" }
        val twin = SoundSpace.Song("twin", null, null, null, artist = "someone else", title = base[3].title, feel = base[3].feel)
            .also { t -> t.v = base[3].v!!.copyOf().also { it[7] = (it[7] + .05f) }; t.energy = base[3].energy }
        val pool = base + twin
        for (s in 1 until 20) {
            val walk = SoundSpace.radio(base[0], pool, 12, emptySet(), random = rng(s)).map { it.id }
            assertFalse(walk.joinToString(), "twin" in walk && base[3].id in walk)
        }
    }

    @Test fun stillConnectKeepsAStrengthOnlyWhenItIsOne() {
        for (w in listOf<Any?>(99.0, -1.0, 0.0, Double.NaN, "1.5", null, 1.0)) assertEquals("$w", 1.0, Signals.strength(w), 0.0)
        assertEquals(1.5, Signals.strength(1.5), 0.0)
        assertEquals(.25, Signals.strength(.25), 0.0)
        assertEquals(1.8, Signals.strength(1.8), 0.0)
    }
}
