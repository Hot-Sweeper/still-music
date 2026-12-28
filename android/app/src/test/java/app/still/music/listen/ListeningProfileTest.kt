package app.still.music.listen

import app.still.kit.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.ListeningProfile.Companion.DAY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.tanh

/**
 * The phone's listening profile against the desktop's own cases (server/test/listening-profile.test.mjs),
 * ported one by one, plus its bounds and decay. A fake clock; a sound tag is a song id's first letter.
 */
@RunWith(AndroidJUnit4::class)
class ListeningProfileTest {
    private class Setup {
        var now = 21000 * DAY
        var on = true
        var saved: List<ListeningProfile.Event>? = null
        var writes = 0
        val store = object : ListeningProfile.Store {
            override fun load() = saved ?: emptyList()
            override fun save(events: List<ListeningProfile.Event>?) { saved = events; writes++ }
        }
        val profile = ListeningProfile(store, { on }, { now })
        fun play(id: String, heard: Double = 170.0, chosen: Boolean = true, list: String? = null, failed: Boolean = false, sought: Boolean = false, saved: Boolean = false) =
            profile.listen(id, heard, 180.0, chosen, list, failed, saved, sought)
        fun advance(days: Double) { now += (days * DAY).toLong() }
        fun model() = profile.model { it.take(1) }
        fun weight(id: String) = profile.model { null }.weight(id, 0.0)
        fun scores(vararg pairs: Pair<String, Double>) = linkedMapOf(*pairs)
    }

    @Test fun artistLooksFadeOverTwoWeeksAndShareTheLatestLess() {
        val s = Setup()
        val p = s.profile
        assertTrue(p.look("KHAOS"))
        assertFalse(p.look(" khaos "))
        assertEquals(mapOf("khaos" to ListeningProfile.ArtistSignal(.5)), p.artists())
        s.advance(14.0)
        assertEquals(mapOf("khaos" to ListeningProfile.ArtistSignal(.25)), p.artists())
        repeat(20) { s.now += 11 * 60_000; assertTrue(p.look("KHAOS")) }
        assertEquals(3.0, p.artists().getValue("khaos").interest, 0.0)
        p.less("song-1", "Moby")
        assertEquals(ListeningProfile.ArtistSignal(lessAt = s.now), p.artists()["moby"])
        assertFalse(p.look("  "))
        p.less("song-2", "KHAOS")
        s.advance(1.0)
        p.less("song-3", "khaos")
        assertEquals(ListeningProfile.ArtistSignal(3.0, s.now), p.artists()["khaos"])
        s.advance(30.0)
        assertFalse("moby" in p.artists())
        assertEquals(0L, p.artists().getValue("khaos").lessAt)
    }

    @Test fun artistCooldownIsPerNameAndSurvivesATripToDisk() {
        val s = Setup()
        assertTrue(s.profile.look("A"))
        assertTrue(s.profile.look("B"))
        s.saved = ListeningProfile.decode(ListeningProfile.encode(s.saved!!))
        val p = ListeningProfile(s.store, { s.on }, { s.now })
        s.now += 10 * 60_000 - 1
        assertFalse(p.look("a"))
        s.now++
        assertTrue(p.look("a"))
        assertEquals(1.0, p.artists().getValue("a").interest, 0.0)
        s.on = false
        assertFalse(p.look("C"))
        assertTrue(p.artists().isEmpty())
    }

    @Test fun seeksPlaybackFailuresAndSavingWhileSkimmingAreNotRejections() {
        val s = Setup()
        s.play("a", heard = 8.0, failed = true)
        s.play("a", heard = 8.0, sought = true)
        assertNull(s.saved)
        assertEquals(0, s.writes)
        s.profile.save("a", quick = true)
        // Saved, then left early: a save, counted once.
        s.play("a", heard = 8.0)
        assertEquals(1, s.saved!!.size)
        assertTrue(s.weight("a") > 0)
        // One early skip is neutral, a second one on another occasion pushes down.
        s.play("b", heard = 8.0)
        assertEquals(0.0, s.weight("b"), 0.0)
        s.play("b", heard = 8.0)
        assertTrue(s.weight("b") < 0)
    }

    @Test fun intentionalReturnsPlaylistUseAcrossDaysAndBoundedQueueNudges() {
        val s = Setup()
        repeat(4) { s.play("a", list = "daily"); s.advance(1.0) }
        s.profile.save("b", "daily", quick = true)
        s.profile.save("c", "other", quick = true)
        s.profile.save("d", "other")
        assertTrue(s.weight("b") > s.weight("c") && s.weight("c") > s.weight("d"))
        s.play("x"); s.play("y", chosen = false)
        assertTrue(s.weight("x") > s.weight("y"))
        val before = s.weight("x")
        // A deliberate replay within the session.
        s.play("x")
        assertTrue(s.weight("x") > before)
        s.profile.queue("f")
        s.profile.queue("f")
        assertEquals(.25, s.weight("f"), 1e-9)
        s.profile.rename("f", "g")
        assertEquals(.25, s.weight("g"), 1e-9)
        s.advance(91.0)
        assertEquals(0.0, s.weight("g"), 0.0)
    }

    @Test fun aLikeCountsNowARelikeCountsMoreAndAnUnlikeTakesItBack() {
        val s = Setup()
        s.profile.like("a", true)
        assertEquals(.6 + .4 * tanh(.6), s.weight("a"), 1e-9)
        s.profile.like("b", true)
        s.profile.like("b", false)
        s.advance(.001)
        s.profile.like("b", true)
        assertTrue(s.weight("a") > 0)
        assertTrue(s.weight("b") > s.weight("a"))
        assertEquals(1.2 + .4 * tanh(1.5), s.weight("b"), 1e-9)
        s.profile.like("c", true)
        s.profile.like("c", false)
        assertEquals(0.0, s.weight("c"), 0.0)
        s.profile.like("d", true)
        s.profile.like("d", false)
        s.advance(3.0)
        s.profile.like("d", true)
        assertTrue(abs(s.weight("d") - s.weight("a")) < .6 && s.weight("d") < s.weight("b"))
        val now = s.weight("b")
        s.advance(60.0)
        assertTrue(s.weight("b") < now / 4)
    }

    @Test fun aRelikeLeansThePicksTowardsItsSoundForAFewDays() {
        val s = Setup()
        s.play("xa"); s.play("yb")
        s.advance(.5)
        s.profile.like("yc", true); s.profile.like("yc", false); s.profile.like("yc", true)
        val scores = s.scores("x1" to .1, "y1" to .1)
        val rows = scores.keys.map { ListeningProfile.Row(it, null, false, 0.0) }
        s.model().adjust(rows, scores, emptyList())
        assertTrue(scores.getValue("y1") > scores.getValue("x1"))
    }

    @Test fun aLikeSoftensOlderSkipsAndExactlyADayIsAnOrdinaryLike() {
        val s = Setup()
        repeat(2) { s.play("a", heard = 5.0) }
        s.profile.like("a", false)
        s.advance(1.0)
        s.profile.like("a", true)
        // Two older skips now count as at most one. A deliberate return also halves the negative base.
        val skipRate = 4.0 / 12
        assertEquals(-2 * (1 - skipRate) * .5 + .6 + .4 * tanh(.6), s.model().weight("a", -2.0), 1e-9)
        s.profile.like("a", false)
        assertTrue(s.weight("a") < 0)
    }

    @Test fun laterDeliberatePlaysCalibrateQueueHintsNoResponseIsNeutral() {
        val s = Setup()
        repeat(10) { s.profile.queue("q$it") }
        s.advance(1.0)
        s.profile.queue("before")
        assertEquals(.25, s.weight("before"), 1e-9)
        repeat(10) { s.play("q$it") }
        assertTrue(s.weight("before") > .25)
        // Queued songs skipped on their next encounter teach the opposite.
        val t = Setup()
        repeat(10) { t.profile.queue("q$it") }
        t.advance(1.0)
        repeat(10) { t.play("q$it", heard = 5.0) }
        t.profile.queue("after")
        assertTrue(t.weight("after") < .25)
    }

    @Test fun learnTransitionsBetweenSoundGroupsAndCoolTheRecording() {
        val s = Setup()
        repeat(4) { s.play("a1"); s.play("b1"); s.advance(.1) }
        s.play("a1"); s.play("a1")
        val scores = s.scores("b2" to .3, "a1" to .3, "c2" to .3, "a2" to .3)
        val rows = scores.keys.map { ListeningProfile.Row(it, it, false, 0.0) }
        s.model().adjust(rows, scores, listOf("c2", "b2"))
        // What tends to follow: b after a.
        assertTrue(scores.getValue("b2") > scores.getValue("c2"))
        // Overplayed: this recording rests, songs that sound like it do not.
        assertTrue(scores.getValue("a1") < scores.getValue("a2"))
        s.advance(12.0)
        scores["a1"] = .3
        s.model().adjust(rows, scores, emptyList())
        assertTrue(scores.getValue("a1") >= .3)
    }

    @Test fun cooldownGrowsWithHeavyRotationAndIsBounded() {
        fun after(plays: Int): Double {
            val t = Setup()
            repeat(plays) { t.play("hot") }
            val scores = t.scores("hot" to 1.0)
            t.profile.model { null }.adjust(listOf(ListeningProfile.Row("hot", "x", false, 0.0)), scores, emptyList())
            return scores.getValue("hot")
        }
        assertEquals(1.0, after(1), 1e-9)
        assertTrue(after(3) < 1.0)
        assertTrue(after(6) < after(3))
        // Never more than 0.65 off, however often.
        assertEquals(1.0 - .65, after(40), 1e-9)
    }

    @Test fun lessCanBeUndoneAndExpiresConsistently() {
        val s = Setup()
        val undo = s.profile.less("a", "A")!!
        assertTrue(s.profile.blocked("a"))
        assertTrue(s.model().weight("a", 2.0) < 0)
        assertTrue(s.profile.downranked("A"))
        assertTrue(s.profile.downranked(" a "))
        undo()
        assertFalse(s.profile.blocked("a"))
        assertFalse(s.profile.downranked("A"))
        s.profile.less("a")
        s.advance(31.0)
        assertFalse(s.profile.blocked("a"))
        assertEquals(2.0, s.model().weight("a", 2.0), 0.0)
        val scores = s.scores("a" to .6)
        s.model().adjust(listOf(ListeningProfile.Row("a", null, false, 0.0)), scores, listOf("a"))
        assertEquals(.6, scores.getValue("a"), 1e-12)
    }

    @Test fun oldFavouritesRotateFairlyEvenForAPoolOfThree() {
        val s = Setup()
        s.profile.queue("seed")
        val rows = listOf("a", "b", "c").map { ListeningProfile.Row(it, it, false, 1.0, 20900 * DAY) }
        val seen = HashSet<String>()
        repeat(3) {
            val picks = s.model().adjust(rows, LinkedHashMap(rows.associate { it.id to .6 }), emptyList())
            seen += picks[0]
            s.advance(3.0)
        }
        assertEquals(setOf("a", "b", "c"), seen)
    }

    @Test fun anOldFavouriteSkippedSinceOrPlayedRecentlyIsNotRevisited() {
        val s = Setup()
        s.profile.queue("seed")
        // Day 21000 is a revisit day.
        val rows = listOf(ListeningProfile.Row("recent", "r", false, 1.0, s.now - 3 * DAY), ListeningProfile.Row("weak", "w", false, .5, 20900 * DAY))
        assertTrue(s.model().adjust(rows, LinkedHashMap(rows.associate { it.id to .6 }), emptyList()).isEmpty())
    }

    @Test fun twoSkipsRestAnUnkeptPreviewUntilItIsChosenSavedOrAWeekPasses() {
        val s = Setup()
        for (id in listOf("one", "two", "three")) {
            s.play(id, heard = 5.0)
            assertFalse(s.profile.restPreview(id))
            s.play(id, heard = 5.0)
            assertTrue(s.profile.restPreview(id))
        }
        s.play("one")
        s.profile.save("two")
        assertFalse(s.profile.restPreview("one"))
        assertFalse(s.profile.restPreview("two"))
        s.advance(8.0)
        assertFalse(s.profile.restPreview("three"))
    }

    @Test fun afterASessionBreakRecentPreferenceShiftsWithoutAFalseTransition() {
        val s = Setup()
        val rows = listOf("a2", "b2").map { ListeningProfile.Row(it, it, true, 0.0) }
        fun order() = s.model().adjust(rows, s.scores("a2" to .5, "b2" to .5), listOf("a2", "b2"))
        s.play("a1")
        assertEquals("a2", order()[0])
        s.advance(7.0)
        s.play("b1")
        assertEquals("b2", order()[0])
        s.advance(7.0)
        s.play("a1")
        assertEquals("a2", order()[0])
    }

    @Test fun oneExploratoryPickRotatesWithoutPromotingAnArtistPastTheCap() {
        val s = Setup()
        s.profile.queue("known")
        val rows = (0 until 18).map { ListeningProfile.Row("$it", if (it < 3) "same" else "$it", true, 0.0) }
        val selected = rows.take(13).filter { it.id != "2" }.map { it.id }
        val seen = HashSet<String>()
        repeat(9) {
            s.advance(1.0)
            val scores = LinkedHashMap(rows.withIndex().associate { (j, t) -> t.id to .8 - j * .01 })
            val out = s.model().adjust(rows, scores, selected)
            // The whole row is filled; its first dozen keeps to two songs by one artist.
            assertEquals(18, out.size)
            assertEquals(18, out.toSet().size)
            assertFalse("2" in out.take(12))
            val extra = out.take(12).filter { it !in selected }
            assertTrue(extra.size <= 1)
            extra.firstOrNull()?.let { seen += it; assertEquals(4, out.indexOf(it)) }
        }
        assertEquals(5, seen.size)
    }

    @Test fun theRowBringsOneVersionOfEachSong() {
        val s = Setup()
        s.profile.queue("known")
        val rows = listOf(
            ListeningProfile.Row("a", "x", true, 0.0, title = "FUNK RYZEN"),
            ListeningProfile.Row("a2", "x", true, 0.0, title = "FUNK RYZEN (Super Slowed)"),
            ListeningProfile.Row("b", "y", true, 0.0, title = "Hands Up (Sped Up)"),
            ListeningProfile.Row("k", "z", false, 2.0, title = "Impacto Fantasma"),
            ListeningProfile.Row("k2", "z", true, 0.0, title = "Impacto Fantasma - Sped Up"),
            ListeningProfile.Row("c", "w", true, 0.0, title = "X - Part 2"),
        ) + (0 until 30).map { ListeningProfile.Row("f$it", "f$it", true, 0.0, title = "Fresh $it") }
        repeat(6) {
            s.advance(1.0)
            val scores = LinkedHashMap(rows.withIndex().associate { (j, t) -> t.id to .9 - j * .01 })
            val out = s.model().adjust(rows, scores, rows.take(3).map { it.id })
            // Never two versions of one song, the alternative at the fifth place included; none of a known song's.
            assertFalse("a2" in out)
            assertFalse("k2" in out)
            assertEquals(out.size, out.toSet().size)
            assertEquals(Preference.PICKS, out.size)
        }
    }

    @Test fun withoutHistoryTheRankingIsLeftAlone() {
        val s = Setup()
        val scores = s.scores("a" to .5, "b" to .4)
        assertEquals(listOf("b", "a"), s.model().adjust(listOf(ListeningProfile.Row("a", "a", true, 0.0)), scores, listOf("b", "a")))
        assertEquals(mapOf("a" to .5, "b" to .4), scores)
        assertEquals(1.5, s.model().weight("a", 1.5), 0.0)
    }

    /* ---------------------------------------------------------------- bounds, decay, storage */

    @Test fun boundedTo1500EventsAnd90Days() {
        val s = Setup()
        repeat(2000) { s.profile.queue("song$it") }
        assertEquals(ListeningProfile.MAX_EVENTS, s.profile.events().size)
        assertEquals("song500", s.profile.events().first().id)
        s.advance(91.0)
        s.profile.queue("late")
        assertEquals(listOf("late"), s.profile.events().map { it.id })
    }

    @Test fun evidenceDecaysAndIsClampedToFour() {
        val s = Setup()
        s.profile.save("kept", "list")
        val fresh = s.weight("kept")
        s.advance(21.0)
        // A save is worth half after three weeks.
        assertEquals(fresh / 2, s.weight("kept"), 1e-9)
        repeat(30) { s.play("loved"); s.advance(.01) }
        assertEquals(4.0, s.profile.model { null }.weight("loved", 3.5), 0.0)
        s.profile.less("gone")
        assertEquals(-4.0, s.profile.model { null }.weight("gone", -3.0), 0.0)
    }

    @Test fun savedSmallAndReadBack() {
        val s = Setup()
        repeat(1500) { s.play("a-fairly-long-song-id-$it", list = "a-playlist-id-0123456789") }
        val text = ListeningProfile.encode(s.profile.events())
        assertTrue("${text.length} bytes", text.length <= ListeningProfile.MAX_BYTES)
        assertEquals(s.profile.events(), ListeningProfile.decode(text))
        // Past the hard cap the oldest go.
        val huge = (0 until 4000).map { ListeningProfile.Event(ListeningProfile.Type.Save, "x".repeat(100) + it, it.toLong(), list = "y".repeat(50)) }
        val capped = ListeningProfile.decode(ListeningProfile.encode(huge))
        assertTrue(ListeningProfile.encode(huge).length <= ListeningProfile.MAX_BYTES)
        assertEquals(huge.last(), capped.last())
        assertTrue(capped.size < huge.size)
        // Damage is dropped, not trusted.
        assertEquals(1, ListeningProfile.decode("""[{"type":"listen","id":"a","at":1},{"type":"what","id":"b","at":2},{"id":"c"},7]""").size)
    }

    @Test fun offRecordsNothingAndAnOldUndoBringsNothingBack() {
        val s = Setup()
        val undo = s.profile.save("a")!!
        s.on = false
        s.profile.clear()
        undo()
        assertNull(s.saved)
        assertNull(s.profile.queue("b"))
        assertFalse(s.profile.blocked("a"))
        assertTrue(s.profile.events().isEmpty())
        // Turned on again, it starts empty.
        s.on = true
        assertTrue(ListeningProfile(s.store, { true }, { s.now }).events().isEmpty())
    }

    /* ---------------------------------------------------------------- the meter */

    @Test fun meterCountsTimeHeardNotPositionJumps() {
        var up = 0L
        val m = ListenMeter { up }
        m.begin("s", 0, chosen = true, list = null, liked = false)
        up += 20_000; m.at("s", 20_000)
        // A seek forward: what played before it counts, the jump does not.
        m.seek("s", 20_000, 150_000)
        up += 5_000; m.at("s", 155_000)
        // A reading further than the clock allows (a jump the player did not report) does not count either.
        up += 1_000; m.at("s", 175_000)
        up += 2_000; m.at("s", 177_000)
        // Another song's reading is not this one's.
        m.at("other", 400_000)
        val h = m.finish()!!
        assertEquals(27.0, h.seconds, 1e-9)
        assertTrue(h.sought && h.chosen && !h.saved)
        assertNull(m.finish())
    }

    @Test fun meterIgnoresThePlayersOwnSmallCorrectionsAndPauses() {
        var up = 0L
        val m = ListenMeter { up }
        m.begin("s", 0, chosen = false, list = null, liked = false)
        up += 10_000; m.at("s", 10_000)
        m.seek("s", 10_000, 10_200)
        // Paused for ten minutes: nothing plays, nothing counts.
        up += 600_000; m.at("s", 10_200)
        up += 4_000; m.at("s", 14_200)
        val h = m.finish()!!
        assertEquals(14.0, h.seconds, 1e-9)
        assertFalse(h.sought)
    }

    @Test fun aLikeWhilePlayingMakesTheListenASave() {
        var up = 0L
        val m = ListenMeter { up }
        m.begin("s", 0, chosen = false, list = null, liked = false)
        up += 5_000; m.at("s", 5_000)
        assertTrue(m.finish(likedNow = true)!!.saved)
        m.begin("t", 0, chosen = false, list = null, liked = true)
        assertFalse(m.finish(likedNow = true)!!.saved)
    }

    @Test fun outOfPlaceSkipsRestOnlyInThatSound() {
        val s = Setup()
        s.play("a1"); s.play("b1", 4.0); s.play("a2"); s.play("b1", 6.0)
        fun picks() = s.model().adjust(listOf(ListeningProfile.Row("b1", null, true, 0.0)),
            s.scores("b1" to .8), listOf("b1"))
        assertEquals(2.0, s.model().weight("b1", 2.0), 0.0)
        assertTrue(s.model().deferred("b1"))
        assertTrue(picks().isEmpty())
        s.play("b2")
        assertEquals(listOf("b1"), picks())
        s.advance(1.0); s.play("b1", 5.0); s.play("b1", 5.0)
        assertTrue(s.model().weight("b1", 0.0) < 0)
    }

    @Test fun aRepeatOrBreakCannotEstablishContext() {
        val s = Setup()
        s.play("a1"); s.play("a1"); s.play("b1", 3.0)
        assertFalse(s.model().deferred("b1"))
        s.advance(1.0); s.play("a2"); s.play("b2", 4.0)
        assertFalse(s.model().deferred("b2"))
        s.play("a3")
        assertFalse(s.profile.model { null }.deferred("b2"))
        s.advance(30.0 / 1440)
        assertEquals(listOf("b2"), s.model().adjust(listOf(ListeningProfile.Row("b2", null, true, 0.0)),
            s.scores("b2" to .6), listOf("b2")))
    }
}
