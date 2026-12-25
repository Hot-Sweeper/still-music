package app.still.music

import app.still.music.audio.BlendJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a blend is planned, cued and started, and what pause, skip and seek do to it (app.js crossTick,
 * fireCross, toEnding), on two fake decks and a fake clock. Songs here are unmeasured, so each pair gets
 * the plain 6 s blend: it starts 6 s before the end.
 */
class CrossfadeTest {
    private class Fake : XfDecks {
        var clock = 0L
        val timers = ArrayList<Pair<Long, Runnable>>()
        var queue = mutableListOf("a", "b", "c")
        var index = 0
        var base = 0.0
        var since = 0L
        var isPlaying = true
        var speed = 1.0
        var dur = 200.0
        var album = false
        var cues = 0; var recues = 0; var drops = 0; var starts = 0
        var stopped: Boolean? = null
        var outJob: BlendJob? = null
        var cuedJob: BlendJob? = null

        fun advance(ms: Long) {
            val end = clock + ms
            while (true) {
                val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
                timers.remove(next)
                clock = next.first
                next.second.run()
            }
            clock = end
        }
        fun pos() = if (isPlaying) base + (clock - since) / 1000.0 * speed else base
        fun seekTo(s: Double) { base = s; since = clock }
        fun pause() { base = pos(); isPlaying = false }
        fun play() { since = clock; isPlaying = true }

        override fun post(delayMs: Long, r: Runnable) { timers += (clock + delayMs) to r }
        override fun cancel(r: Runnable) { timers.removeAll { it.second === r } }
        private var fire: Runnable? = null
        override fun fireAt(at: Double, r: Runnable) { cancelFire(); fire = r; post(((at - pos()) / speed * 1000).toLong().coerceAtLeast(0), r) }
        override fun cancelFire() { fire?.let { cancel(it) }; fire = null }
        override fun playing() = isPlaying
        override fun currentKey() = "$index:${queue[index]}"
        override fun currentId() = queue[index]
        override fun position() = pos()
        override fun duration() = dur
        override fun speedNow() = speed
        override fun speedOf(id: String) = speed
        override fun nextIndex() = if (index + 1 < queue.size) index + 1 else -1
        override fun idAt(index: Int) = queue.getOrNull(index)
        override fun song(id: String) = Blend.Song(-14.0, dur, null, null)
        override fun crossfades(a: String, b: String) = !album
        override fun level() = true
        override fun target() = Sound.TARGET
        override fun crest() = Leveling.CREST
        override fun style() = "both" to "subtle"
        override fun latency() = 0.05
        override fun setOut(job: BlendJob?) { outJob = job }
        override fun cue(index: Int, id: String, offset: Double, job: BlendJob, speed: Double): Boolean { cues++; cuedJob = job; return true }
        override fun recue(job: BlendJob) { recues++; cuedJob = job }
        override fun dropCue() { drops++; cuedJob = null }
        override fun cueReady() = true
        override fun start() { starts++; index++; seekTo(0.0) }
        override fun stopOld(quick: Boolean) { stopped = quick }
    }

    private fun setUp(): Pair<Fake, Crossfade> {
        val f = Fake()
        val x = Crossfade(f)
        x.tick()
        return f to x
    }

    @Test fun farFromTheEndNothingIsPlannedAndNothingRuns() {
        val (f, x) = setUp()
        assertNull(x.cued)
        // One timer, for when the song comes within 30 s of its end.
        assertEquals(1, f.timers.size)
        assertEquals(((200 - 30 - 0.0) * 1000).toLong(), f.timers[0].first)
    }

    @Test fun theNextSongIsCuedAndStartsOnTime() {
        val (f, x) = setUp()
        f.advance(171_000)
        assertNotNull(x.cued)
        assertEquals(1, f.cues)
        assertEquals("plain", x.cued!!.plan.kind)
        assertEquals(194.0, x.cued!!.plan.at, 1e-9)
        // The old deck carries its curve from now on, ahead of time.
        assertNotNull(f.outJob)
        f.advance(194_000 - 171_000 - 60)
        assertEquals(0, f.starts)
        f.advance(20)
        // Started 50 ms early, the new deck's time to sound.
        assertEquals(1, f.starts)
        assertNotNull(x.live)
        assertTrue(x.live!!.out.live)
    }

    @Test fun theSongAfterABlendGetsItsOwnBlend() {
        val (f, x) = setUp()
        f.advance(194_000)
        assertEquals(1, f.starts)
        // Both parts of the first blend finish: the new song looks ahead again by itself.
        x.live!!.out.done = true; x.outDone()
        x.live!!.into.done = true; x.inDone()
        assertNull(x.live)
        f.advance(171_000)
        assertNotNull(x.cued)
        assertEquals("c", x.cued!!.nextId)
        f.advance(23_000)
        assertEquals(2, f.starts)
    }

    @Test fun anAlbumInOrderStaysGapless() {
        val (f, x) = setUp()
        f.album = true
        f.advance(195_000)
        assertNull(x.cued)
        assertEquals(0, f.starts)
    }

    @Test fun pausingMidBlendEndsItAtOnce() {
        val (f, x) = setUp()
        f.advance(195_000)
        val l = x.live!!
        f.pause(); x.paused()
        assertNull(x.live)
        assertEquals(true, f.stopped)
        assertTrue(l.out.quick && l.into.quick)
    }

    @Test fun skippingOrSeekingMidBlendEndsItAtOnce() {
        val (f, x) = setUp()
        f.advance(195_000)
        val l = x.live!!
        f.seekTo(40.0); x.jumped(f.currentKey(), 40.0, bySeek = true)
        assertNull(x.live)
        assertEquals(true, f.stopped)
        assertTrue(l.into.quick)
        val (g, y) = setUp()
        g.advance(195_000)
        g.index++; g.seekTo(0.0); y.jumped(g.currentKey(), 0.0, bySeek = false)
        assertNull(y.live)
        assertEquals(true, g.stopped)
    }

    @Test fun aSeekToTheEndingLetsItPlayOutThenTheNextComesWhereTheSoundStops() {
        val (f, x) = setUp()
        f.advance(175_000)
        f.seekTo(192.0); x.jumped(f.currentKey(), 192.0, bySeek = true)
        assertEquals(BlendJob.Mode.QUICK, x.cued!!.mode)
        assertEquals(1, f.recues)
        assertEquals(0.05, f.cuedJob!!.curveDur, 1e-9)
        // Nothing at 194 s, where the blend would have started...
        f.advance(2_500)
        assertEquals(0, f.starts)
        // ...the next song comes where the sound stops, 50 ms before the end (less the deck's time to sound).
        f.advance(6_000)
        assertEquals(1, f.starts)
    }

    @Test fun aSeekIntoTheSilenceLeavesItToTheEndOfTheFile() {
        val (f, x) = setUp()
        f.advance(175_000)
        f.seekTo(199.95); x.jumped(f.currentKey(), 199.95, bySeek = true)
        assertEquals(BlendJob.Mode.NONE, x.cued!!.mode)
        assertEquals(1, f.drops)
        f.advance(1_000)
        assertEquals(0, f.starts)
    }

    @Test fun seekingBackEarlierBringsTheBlendBack() {
        val (f, x) = setUp()
        f.advance(175_000)
        f.seekTo(199.95); x.jumped(f.currentKey(), 199.95, bySeek = true)
        f.seekTo(180.0); x.jumped(f.currentKey(), 180.0, bySeek = true)
        assertEquals(BlendJob.Mode.FULL, x.cued!!.mode)
        assertEquals(2, f.cues)
        f.advance(14_000)
        assertEquals(1, f.starts)
    }

    @Test fun aPausedSongNeverHandsOver() {
        val (f, x) = setUp()
        f.advance(180_000)
        f.pause(); x.paused()
        f.advance(60_000)
        assertEquals(0, f.starts)
        f.play(); x.tick()
        f.advance(14_100)
        assertEquals(1, f.starts)
    }

    @Test fun jobsFollowTheStyle() {
        val p = Blend.plan(Blend.Song(-14.0, 200.0, null, null), Blend.Song(-14.0, 180.0, null, null))!!
        val (out, full, quick) = Crossfade.jobs("a", "b", p, 1.0, 1.0, "both", "medium")
        assertTrue(out.fx!!.filter && out.fx!!.reverb)
        assertEquals(450.0, out.fx!!.amount.lpEnd, 0.0)
        assertTrue(full.fx!!.filter)
        assertNull(quick.fx)
        assertEquals(6.0, out.curveDur, 1e-9)
        val (o2, _, _) = Crossfade.jobs("a", "b", p, 1.0, 1.0, "smooth", "medium")
        assertNull(o2.fx)
        assertFalse(Crossfade.sameAlbum(null, null, false))
    }
}
