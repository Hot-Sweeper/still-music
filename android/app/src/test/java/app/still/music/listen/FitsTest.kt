package app.still.music.listen

import app.still.music.Speed
import org.junit.After
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import kotlin.math.sqrt

/**
 * What speed and reverb fit a song (listen/Fits.kt with Speed, as desktop/test/fits.test.mjs tests app/fits.js with
 * app/speed.js, the same cases): what a hand sets and leaves alone comes back with the song, a skipped try does not, and
 * a guess for a new song only where it would have been right before. The same made up library from the same random
 * numbers, used in the same order (the desktop's tests share one seed in file order, so these run in name order).
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FitsTest {
    /** The desktop test's box: what is stored is a copy (structuredClone), so a test can compare before and after. */
    private class Box : Fits.Store {
        var kept: Fits.State? = null
        override fun load() = kept?.let(::copy)
        override fun save(state: Fits.State?) { kept = state?.let(::copy) }
        fun song(id: String) = kept?.songs?.get(id)?.let { "${it.s} ${it.r} ${it.c} ${it.o} ${it.at}" }
        companion object {
            fun copy(v: Fits.State) = Fits.State(v.use, LinkedHashMap(v.songs.mapValues { (_, f) -> Fits.Entry(f.s, f.r, f.c, f.o, f.at) }))
        }
    }

    private class Lib(val songs: LinkedHashMap<String, SoundSpace.Song>, val kind: Map<String, Int>)

    /** One listener's phone: Fits beside Speed, the hand going to both as the app wires them (StillMusicApp). */
    private inner class P(val songs: LinkedHashMap<String, SoundSpace.Song> = library(60).songs, val store: Box = Box(), on: () -> Boolean = { true }, perSong: Boolean = false) {
        val said = ArrayList<List<Any?>>()
        var heard = 0.0
        var clock = 1_000L
        val fits = Fits(store, on, { songs[it] }, { clock++ })
        init {
            Speed.resetForTest(shown = true, perSong = perSong)
            Speed.fitsOf = { fits }
            Speed.heardOf = { heard }
            Speed.handsHere = { true }
            Speed.hand = { k, id, to, was -> said += listOf(k, id, was, to) }
        }
        /** A listen: [set] maps seconds heard to (key, value); it ends after [s] seconds of 200. */
        fun listen(id: String, s: Int, set: Map<Int, Pair<Char, Float>> = emptyMap()) {
            for ((at, kv) in set) { heard = at.toDouble(); if (kv.first == 's') Speed.set(id, kv.second) else Speed.setReverb(id, kv.second) }
            fits.ended(id, s.toDouble(), 200.0, ran = s >= 132, from = Speed.from(id))
            heard = 0.0
        }
    }

    @After fun tearDown() { Speed.fitsOf = null; Speed.hand = null; Speed.heardOf = { 0.0 }; Speed.resetForTest(shown = false) }

    private fun from(id: String) = Speed.speedFrom(id) to Speed.reverbFrom(id)

    @Test fun t01ASpeedSetByHandAndLeftAloneFor30sComesBackWithItsSongWhateverAllSongsPlayAt() {
        val p = P()
        p.listen("s1", 90, mapOf(20 to ('s' to .85f)))
        assertEquals(listOf(listOf('s', "s1", 1f, .85f)), p.said)
        p.listen("s2", 60, mapOf(5 to ('s' to 1.1f)))
        assertEquals(1.1f, Speed.global)
        assertEquals(.85f to "song", Speed.speedFrom("s1"))
        assertEquals("a song never set still plays at the speed for all", 1.1f to "all", Speed.speedFrom("s9"))
        Speed.newQueue()
        assertEquals("also in the next queue", .85f, Speed.of("s1"))
        // And after a restart.
        val again = Fits(p.store, { true }, { p.songs[it] })
        Speed.fitsOf = { again }
        assertEquals(.85f, Speed.of("s1"))
    }

    @Test fun t02ATryThatWasLeftSoonIsNotKeptAndTheSettingBeforeItReturns() {
        val p = P()
        p.listen("s1", 90, mapOf(1 to ('s' to .85f)))
        p.listen("s1", 40, mapOf(25 to ('s' to 1.3f)))
        Speed.set(null, 1f)
        assertEquals(.85f, Speed.of("s1"))
        // Only the last place the slider rests at counts, from when it came to rest.
        p.listen("s2", 100, mapOf(1 to ('s' to .6f), 90 to ('s' to .7f)))
        assertNull(p.fits.of("s2", 's'))
    }

    @Test fun t03BackToNormalByHandIsASettingToo() {
        val p = P()
        p.listen("s1", 90, mapOf(1 to ('s' to 1f)))
        Speed.set(null, .8f)
        assertEquals(1f to "song", Speed.speedFrom("s1"))
    }

    @Test fun t04SpeedAndReverbAreKeptApart() {
        val p = P()
        p.listen("s1", 120, mapOf(10 to ('s' to .8f), 100 to ('r' to .4f)))
        Speed.set(null, 1f); Speed.setReverb(null, 0f)
        assertEquals(.8f, Speed.of("s1"))
        assertEquals("the reverb was left alone for 20 s only", 0f, Speed.reverbOf("s1"))
        p.listen("s1", 120, mapOf(50 to ('r' to .4f)))
        Speed.setReverb(null, 0f)
        assertEquals(app.still.music.Fx(.8f, .4f), Speed.fxOf("s1"))
    }

    @Test fun t05ASpeedForAllSongsBecomesASongsOwnAfterThreeListensToTheEnd() {
        val p = P()
        Speed.set(null, .9f)
        repeat(2) { p.listen("s4", 200) }
        p.listen("s4", 20) // a skip counts for nothing
        assertNull(p.fits.of("s4", 's'))
        p.listen("s4", 200)
        Speed.set(null, 1f)
        assertEquals(.9f, Speed.of("s4"))
    }

    @Test fun t06WithANewSpeedForEverySongTheLearnedOneGoesBeforeTheDrawnOne() {
        val p = P(perSong = true)
        p.listen("s1", 90, mapOf(1 to ('s' to .75f)))
        Speed.newQueue()
        assertEquals(.75f to "song", Speed.speedFrom("s1"))
        assertEquals("drawn", Speed.speedFrom("s2").second)
        repeat(4) { p.listen("s2", 200) }
        assertNull("a drawn speed teaches nothing", p.fits.of("s2", 's'))
    }

    /** Songs of kind 0 slowed to .8 with reverb, the others heard as recorded. */
    private fun taught(p: P, n: Int = 45, rule: (SoundSpace.Song, Int) -> Boolean = { t, _ -> kinds.getValue(t.id) == 0 }) {
        var i = 0
        for ((id, t) in p.songs) {
            if (i++ >= n) break
            if (rule(t, i)) p.listen(id, 190, linkedMapOf(1 to ('s' to .8f), 2 to ('r' to .3f)))
            else { Speed.set(null, 1f); Speed.setReverb(null, 0f); repeat(3) { p.listen(id, 200) } }
        }
        Speed.set(null, 1f); Speed.setReverb(null, 0f)
        Speed.newQueue()
    }

    @Test fun t07ANewSongFollowsTheSongsThatSoundLikeItOnceThatProvedRight() {
        val p = P()
        taught(p)
        for ((id, _) in p.songs.entries.drop(45)) {
            val (s, r) = from(id)
            if (kinds.getValue(id) == 0) {
                assertEquals(id, "guess", s.second)
                assertTrue("${s.first}", s.first <= .85f && s.first >= .8f)
                assertEquals(id, "guess", r.second)
            } else assertEquals(id, (1f to "all") to (0f to "all"), s to r)
        }
        // A guess let run is no evidence, and a hand on it is.
        val was = p.store.song("s45")
        p.listen("s45", 200)
        assertEquals(was, p.store.song("s45"))
        p.listen("s45", 200, mapOf(3 to ('s' to 1f)))
        assertEquals(1f to "song", Speed.speedFrom("s45"))
        // The speed for all songs, or the sliders put away: nothing is guessed.
        Speed.set(null, 1.1f)
        assertEquals(1.1f to "all", Speed.speedFrom("s48"))
        Speed.set(null, 1f); Speed.useHidden(true)
        assertEquals(1f to "all", Speed.speedFrom("s48"))
    }

    @Test fun t08WithoutAPatternOrWithFewSongsSetNothingIsGuessed() {
        val p = P()
        taught(p, 45) { _, _ -> rnd() < .33 }
        for ((id, _) in p.songs.entries.drop(45)) assertEquals(id, "all", Speed.speedFrom(id).second)
        val q = P()
        taught(q, 18)
        for ((id, _) in q.songs.entries.drop(45)) assertEquals(id, "all", Speed.speedFrom(id).second)
    }

    @Test fun t09ASlowedVersionIsNeverSlowedAgainOnAGuess() {
        val lib = library(60)
        val old = lib.songs.getValue("s48")
        lib.songs["s48"] = SoundSpace.Song("s48", null, null, null, title = "Song (Super Slowed)").also { it.v = old.v }
        val p = P(lib.songs)
        taught(p)
        assertEquals(1f, Speed.of("s48"))
        assertNotEquals(1f, Speed.of("s51"))
    }

    @Test fun t10AGuessStaysTheSameForTheLengthOfAQueueWhateverIsLearnedMeanwhile() {
        val p = P()
        taught(p)
        val was = Speed.of("s48")
        for (i in 0 until 40) p.listen("s" + (i - i % 3), 190, mapOf(1 to ('s' to .6f)))
        Speed.set(null, 1f)
        assertEquals(was, Speed.of("s48"))
    }

    @Test fun t11LearningOffNothingIsKeptOrUsedAndWhatWasLearnedIsGone() {
        var on = true
        val p = P(on = { on })
        p.listen("s1", 90, mapOf(1 to ('s' to .85f)))
        Speed.set(null, 1f)
        on = false
        assertEquals(1f, Speed.of("s1"))
        p.fits.forget()
        p.listen("s2", 90, mapOf(1 to ('s' to .85f)))
        on = true
        assertEquals(.85f, Speed.global)
        assertEquals(0, p.fits.count)
        assertNull(p.store.kept)
        // Its own switch keeps what was learned but does not use it.
        p.listen("s1", 90, mapOf(1 to ('s' to .7f)))
        Speed.set(null, 1f)
        p.fits.setUse(false)
        assertEquals(1f, Speed.of("s1"))
        p.fits.setUse(true)
        assertEquals(.7f, Speed.of("s1"))
    }

    @Test fun t12ASongOnRepeatKeepsWhatTheHandSetAndAFoundSongTakesItAlongWhenItIsKept() {
        val p = P()
        Speed.set("s1", .85f)
        p.fits.ended("s1", 5.0, 200.0, again = true, from = Speed.from("s1"))
        assertEquals(.85f to "hand", Speed.speedFrom("s1"))
        p.fits.ended("s1", 190.0, 200.0, ran = true, from = Speed.from("s1"))
        p.fits.rename("s1", "n1")
        assertEquals(.85, p.fits.of("n1", 's')!!.first, 0.0)
        assertNull(p.fits.of("s1", 's'))
    }

    /* The phone's own cases (not in the desktop's file). */

    @Test fun t13OffMeansAsRecordedForEverySongAndTheSlidersAreForgottenButWhatFitsStays() {
        val p = P()
        p.listen("s1", 90, mapOf(1 to ('s' to .85f), 2 to ('r' to .4f)))
        Speed.set(null, .7f); Speed.setReverb(null, .5f)
        Speed.useShown(false)
        for (id in listOf("s1", "s2", null)) { assertEquals(1f to "off", Speed.speedFrom(id)); assertEquals(0f to "off", Speed.reverbFrom(id)) }
        assertEquals("what the sliders were at is forgotten", 1f, Speed.global)
        assertEquals(0f, Speed.reverb)
        assertEquals("what was learned stays stored", .85, p.fits.of("s1", 's')!!.first, 0.0)
        Speed.useShown(true)
        assertEquals(.85f to "song", Speed.speedFrom("s1"))
        assertEquals(1f to "all", Speed.speedFrom("s2"))
    }

    @Test fun t14NoHandsWhileAnotherDevicePlays() {
        val p = P()
        Speed.handsHere = { false }
        Speed.set("s1", .7f); Speed.setReverb("s1", .5f)
        assertEquals(1f, Speed.global)
        assertTrue(p.said.isEmpty())
        p.listen("s1", 120)
        assertNull(p.fits.of("s1", 's'))
    }

    @Test fun t15AReverbAndReverbGaveASongPlaysNoMoreWithAndReverbOff() {
        P(perSong = true)
        // Only the slider's own value here (a hand is a try for Fits too, which would answer first).
        Speed.fitsOf = null
        Speed.usePerSongReverb(true)
        Speed.setReverb("s1", .6f)
        assertEquals(.6f to "hand", Speed.reverbFrom("s1"))
        Speed.usePerSongReverb(false)
        assertEquals(0f to "all", Speed.reverbFrom("s1"))
    }

    @Test fun t16TheNumbersAreTheDesktops() {
        assertEquals(.85, Fits.grid(.8374, .05), 0.0)
        assertEquals(.3, Fits.grid(.25, .1), 0.0)
        assertEquals(.8, Fits.grid(.8125, .05), 0.0)
        assertTrue(Fits.MADE.containsMatchIn("Night Drive (Slowed + Reverb)"))
        assertTrue(Fits.MADE.containsMatchIn("tide sped up"))
        assertFalse(Fits.MADE.containsMatchIn("Slow Tide"))
    }

    companion object {
        /** desktop/test/fits.test.mjs rnd: the same numbers, in doubles as JS computes them. */
        private var seed = 7.0
        private fun rnd(): Double { seed = (seed * 1103515245.0 + 12345.0) % 2147483648.0; return seed / 2147483648.0 }
        private val kinds = HashMap<String, Int>()
        /** A made up sound: one of three kinds, with some of its own (Float32Array as the desktop keeps it). */
        private fun sound(kind: Int): FloatArray {
            val v = FloatArray(24) { i -> ((rnd() - .5) * .5 + (if (i % 3 == kind) 1.0 else -.5)).toFloat() }
            var sum = 0.0
            for (x in v) sum += x.toDouble() * x
            val l = sqrt(sum)
            return FloatArray(24) { (v[it] / l).toFloat() }
        }
        private fun library(n: Int): Lib {
            val songs = LinkedHashMap<String, SoundSpace.Song>()
            for (i in 0 until n) {
                val s = SoundSpace.Song("s$i", null, null, null, title = "Song $i")
                s.v = sound(i % 3)
                songs[s.id] = s
                kinds[s.id] = i % 3
            }
            return Lib(songs, kinds)
        }
    }
}
