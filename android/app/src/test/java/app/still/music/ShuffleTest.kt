package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** server/test/shuffle-memory.test.mjs, against the Kotlin twin of app/shuffle.js (Shuffle.kt), plus the edges around it. */
class ShuffleTest {
    private val h = 3_600_000L
    private val now = 1_800_000_000_000L
    /** The reference tests' seeded numbers (Park and Miller), so both sides draw the same sequence. */
    private fun seeded(start: Long): () -> Double { var seed = start; return { seed = (seed * 16807) % 2147483647; seed / 2147483647.0 } }
    private val list = listOf("song-a", "song-b", "song-c", "song-d", "song-e", "song-f")

    @Test fun songsNotYetHeardThisRoundComeFirstHeardOnesLastOldestOfThemFirst() {
        val played = mapOf("song-a" to now - 2 * h, "song-b" to now - 30 * h, "song-c" to now - 40 * h)
        val r = Shuffle.smartShuffle(list, played, roundAt = now - 50 * h, now = now, random = seeded(7))
        assertEquals(now - 50 * h, r.roundAt)
        assertEquals(setOf("song-d", "song-e", "song-f"), r.order.take(3).toSet())
        assertEquals("the one heard two hours ago waits longest", "song-a", r.order.last())
        assertEquals(list.size, r.order.size)
    }

    @Test fun songsPlayedBeforeTheRoundBeganAreFreshAgain() {
        // Heard 40 hours ago, but the round began 30 hours ago: its turn in this round is still to come.
        val played = mapOf("song-a" to now - 40 * h, "song-b" to now - 20 * h)
        val r = Shuffle.smartShuffle(list, played, roundAt = now - 30 * h, now = now, random = seeded(3))
        assertEquals(now - 30 * h, r.roundAt)
        assertEquals("song-b", r.order.last())
        assertTrue(r.order.indexOf("song-a") < 5)
    }

    @Test fun aRoundEndsWhenEverySongHadItsTurnSongsFromTheLast12HoursStillWait() {
        val played = list.mapIndexed { i, id -> id to now - (20 + i) * h }.toMap().toMutableMap()
        played["song-c"] = now - h
        val r = Shuffle.smartShuffle(list, played, roundAt = now - 100 * h, now = now, random = seeded(3))
        assertEquals(now, r.roundAt)
        assertEquals("song-c", r.order.last())
        assertEquals(list.size, r.order.toSet().size)
    }

    @Test fun twelveHoursIsTheLine() {
        // A new round: exactly twelve hours ago is rested again and can come anywhere; a millisecond less still waits.
        val three = listOf("song-a", "song-b", "song-c")
        fun played(a: Long) = mapOf("song-a" to a, "song-b" to now - 30 * h, "song-c" to now - 30 * h)
        val places = (1L..30L).map { seed ->
            val r = Shuffle.smartShuffle(three, played(now - Shuffle.RECENT), roundAt = now - 40 * h, now = now, random = seeded(seed * 7_654_321L))
            assertEquals(now, r.roundAt)
            r.order.indexOf("song-a")
        }.toSet()
        assertTrue(places.size > 1)
        for (seed in 1L..30L) {
            val waits = Shuffle.smartShuffle(three, played(now - Shuffle.RECENT + 1), roundAt = now - 40 * h, now = now, random = seeded(seed * 7_654_321L))
            assertEquals(now, waits.roundAt)
            assertEquals("song-a", waits.order.last())
        }
    }

    @Test fun recentSongsComeVeryLastTheLatestLastOfAll() {
        val played = mapOf("song-a" to now - 3 * h, "song-b" to now - h, "song-c" to now - 2 * h)
        val r = Shuffle.smartShuffle(list, played, roundAt = 0, now = now, random = seeded(9))
        assertEquals(listOf("song-a", "song-c", "song-b"), r.order.takeLast(3))
    }

    @Test fun heardSongsGoLongestAgoFirstInShuffledGroups() {
        val ids = (1..12).map { "song-%02d".format(it) }
        // All heard this round, longest ago first by number; round began before all of them.
        val played = ids.mapIndexed { i, id -> id to now - (100 - i) * h }.toMap() + ("fresh-one" to 0L)
        val r = Shuffle.smartShuffle(ids + "fresh-one", played, roundAt = now - 200 * h, now = now, random = seeded(13))
        assertEquals("fresh-one", r.order.first())
        // Groups of max(3, a quarter): three songs each, every group shuffled within itself only.
        val tail = r.order.drop(1)
        for (g in 0 until 4) assertEquals(ids.subList(g * 3, g * 3 + 3).toSet(), tail.subList(g * 3, g * 3 + 3).toSet())
    }

    @Test fun aNewRoundBeginsWhenNothingIsFresh() {
        val played = list.associateWith { now - 30 * h }
        val r = Shuffle.smartShuffle(list, played, roundAt = now - 40 * h, now = now, random = seeded(2))
        assertEquals(now, r.roundAt)
        assertEquals(list.toSet(), r.order.toSet())
        // Nothing fresh and an empty list: no round.
        assertEquals(5L, Shuffle.smartShuffle(emptyList(), roundAt = 5, now = now).roundAt)
    }

    @Test fun aChosenSongPlaysFirstAndIsNotRepeated() {
        val r = Shuffle.smartShuffle(list, first = "song-e", now = now, random = seeded(11))
        assertEquals("song-e", r.order[0])
        assertEquals(1, r.order.count { it == "song-e" })
        assertEquals(list.size, r.order.size)
    }

    @Test fun aChosenSongPlaysFirstEvenWhenItPlayedLately() {
        val r = Shuffle.smartShuffle(list, mapOf("song-b" to now - h), first = "song-b", now = now, random = seeded(4))
        assertEquals("song-b", r.order[0])
        assertEquals(list.size, r.order.size)
    }

    @Test fun aSongInAListTwiceKeepsBothPlaces() {
        val ids = list + "song-a"
        val r = Shuffle.smartShuffle(ids, now = now, random = seeded(5))
        assertEquals(2, r.order.count { it == "song-a" })
        assertEquals(ids.size, r.order.size)
    }

    @Test fun spreadIsAppliedToTheFreshPart() {
        val seen = mutableListOf<List<String>>()
        Shuffle.smartShuffle(list, now = now, random = seeded(5), spread = { seen += it.toList(); it })
        assertEquals(list.toSet(), seen.single().toSet())
    }

    @Test fun aGoosebumpsMomentKeepsItsPairTogetherUnlessTheSecondPlayedLately() {
        val hits = listOf(Hit("song-b", "song-f"))
        for (seed in 1L until 30L) {
            val order = Shuffle.smartShuffle(list, hits = hits, now = now, random = seeded(seed)).order
            val i = order.indexOf("song-b"); val j = order.indexOf("song-f")
            assertTrue("seed $seed: $order", j == i + 1 || j < i)
        }
        val lately = Shuffle.keepPairs(listOf("song-b", "song-a", "song-f"), hits, recent = { it == "song-f" })
        assertEquals(listOf("song-b", "song-a", "song-f"), lately)
    }

    @Test fun keepPairsMovesTheSecondUpOnlyWhenItComesLater() {
        val hits = listOf(Hit("song-c", "song-a"))
        assertEquals(listOf("song-a", "song-b", "song-c"), Shuffle.keepPairs(listOf("song-a", "song-b", "song-c"), hits))
        assertEquals(listOf("song-c", "song-a", "song-b"), Shuffle.keepPairs(listOf("song-c", "song-b", "song-a"), hits))
        // A moment with nothing before it, or onto itself, moves nothing.
        assertEquals(listOf("song-c", "song-b", "song-a"), Shuffle.keepPairs(listOf("song-c", "song-b", "song-a"), listOf(Hit(null, "song-a"), Hit("song-c", "song-c"))))
    }

    @Test fun keepPairsChainsAndPicksOneOfSeveral() {
        val hits = listOf(Hit("song-a", "song-b"), Hit("song-b", "song-c"))
        assertEquals(listOf("song-a", "song-b", "song-c", "song-d"), Shuffle.keepPairs(listOf("song-a", "song-d", "song-c", "song-b"), hits))
        val two = listOf(Hit("song-a", "song-b"), Hit("song-a", "song-c"))
        val picked = (1L..20L).map { Shuffle.keepPairs(listOf("song-a", "song-d", "song-b", "song-c"), two, random = seeded(it * 123_456_789L))[1] }.toSet()
        assertEquals(setOf("song-b", "song-c"), picked)
    }

    @Test fun shuffleKeepsAChosenSongsMomentRightAfterIt() {
        val order = Shuffle.smartShuffle(list, hits = listOf(Hit("song-a", "song-d")), first = "song-a", now = now, random = seeded(8)).order
        assertEquals(listOf("song-a", "song-d"), order.take(2))
    }

    @Test fun autoplayPicksAMomentsSecondSongOnlyWhenItIsHereAndRested() {
        val hits = listOf(Hit("song-a", "song-b"))
        assertEquals("song-b", Shuffle.hitAfter("song-a", hits, now = now))
        assertNull(Shuffle.hitAfter("song-a", hits, mapOf("song-b" to now - h), now = now))
        assertEquals("song-b", Shuffle.hitAfter("song-a", hits, mapOf("song-b" to now - Shuffle.RECENT - 1), now = now))
        assertNull(Shuffle.hitAfter("song-a", hits, now = now, have = { false }))
        assertNull(Shuffle.hitAfter("song-c", hits, now = now))
        assertNull(Shuffle.hitAfter("song-a", hits, now = now, skip = setOf("song-b")))
        assertNull(Shuffle.hitAfter("song-a", listOf(Hit("song-a", "song-a")), now = now))
    }

    @Test fun memoriesFromTwoDevicesJoinLatestTimeWinsLatestWordOnAMomentWins() {
        val into = ShuffleMem(mutableMapOf("song-a" to 5L), mutableMapOf("playlist:x" to 9L), mutableMapOf(Shuffle.hitKey("song-a", "song-b") to HitWord(true, 10)))
        val changed = Shuffle.merge(into, ShuffleMem(
            mutableMapOf("song-a" to 3L, "song-b" to 7L), mutableMapOf("playlist:x" to 12L),
            mutableMapOf(Shuffle.hitKey("song-a", "song-b") to HitWord(false, 11), Shuffle.hitKey(null, "song-c") to HitWord(true, 4), "bad key" to HitWord(true, 5)),
        ))
        assertTrue(changed)
        assertEquals(mapOf("song-a" to 5L, "song-b" to 7L), into.played)
        assertEquals(12L, into.rounds["playlist:x"])
        assertFalse(into.hits.getValue("song-a>song-b").on)
        assertTrue(into.hits.getValue(">song-c").on)
        assertNull(into.hits["bad key"])
        assertFalse(Shuffle.merge(into, ShuffleMem(mutableMapOf("song-a" to 1L))))
        // An older word, or the same time, changes nothing; a word without a time is not one.
        assertFalse(Shuffle.merge(into, ShuffleMem(hits = mutableMapOf("song-a>song-b" to HitWord(true, 11)))))
        assertFalse(Shuffle.merge(into, ShuffleMem(hits = mutableMapOf("song-d>song-e" to HitWord(true, 0)))))
        assertEquals(Hit(null, "song-c"), Shuffle.hitOf(">song-c"))
        assertTrue(Shuffle.goodHitKey("song-a>song-b") && !Shuffle.goodHitKey("a>b>c"))
        assertFalse(Shuffle.goodHitKey("song-a>b"))
        assertFalse(Shuffle.goodHitKey("song-a>song b"))
    }
}
