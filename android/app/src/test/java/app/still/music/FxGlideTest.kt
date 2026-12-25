package app.still.music

import app.still.music.audio.BlendJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

/**
 * Smooth FX transition (FxGlide): the glide's schedule with a blend and without one, the setting off keeping
 * today's jump, a hand on the slider during a glide, and a seek. The blend side runs on fake decks with a
 * fake clock, as CrossfadeTest.
 */
class FxGlideTest {
    @After fun tearDown() {
        Speed.usePerSong(false); Speed.usePerSongReverb(false); Speed.useSmoothFx(false)
    }

    /* ------------------------------------------------------------ the schedule */

    private val slow = Fx(0.8f, 0.5f)
    private val fast = Fx(1.2f, 0f)

    @Test fun withABlendTheGlideLastsTheBlend() {
        val g = FxGlide.of(true, slow, fast, 1000, blendS = 6.0)!!
        assertEquals(6000L, g.durMs)
        // It leaves from what was heard, passes the middle halfway and lands exactly on the new song's own.
        assertEquals(slow, g.at(1000))
        assertEquals(1.0f, g.at(4000).speed, 0.001f)
        assertEquals(0.25f, g.at(4000).reverb, 0.001f)
        assertEquals(fast, g.at(7000))
        assertTrue(g.done(7000))
        assertFalse(g.done(6999))
        // A long blend glides the whole way; a short one never faster than a change with no blend.
        assertEquals(12_000L, FxGlide.of(true, slow, fast, 0, blendS = 12.0)!!.durMs)
        assertEquals(FxGlide.PLAIN_MS, FxGlide.of(true, slow, fast, 0, blendS = 0.3)!!.durMs)
    }

    @Test fun withoutABlendTheGlideLastsThreeSeconds() {
        val g = FxGlide.of(true, slow, fast, 0, blendS = null)!!
        assertEquals(3000L, g.durMs)
        assertEquals(1.0f, g.at(1500).speed, 0.001f)
        assertEquals(fast, g.at(3000))
    }

    @Test fun everyStepIsSmallAndGoesOneWay() {
        // The widest glide there is (0.50x to 1.50x) over the shortest time: one frame's step stays a few cents.
        val g = FxGlide.of(true, Fx(0.5f, 0f), Fx(1.5f, 1f), 0, blendS = null)!!
        var last = g.at(0)
        var most = 0.0
        var t = 0L
        while (t < g.durMs) {
            t += FxGlide.STEP_MS
            val v = g.at(t)
            assertTrue(v.speed >= last.speed && v.reverb >= last.reverb)
            // Cents between two speeds, against the lower one (pitch follows speed unless Keep pitch).
            most = maxOf(most, 1200 * ln(v.speed.toDouble() / last.speed) / ln(2.0))
            last = v
        }
        assertEquals(Fx(1.5f, 1f), last)
        assertTrue("largest step $most cents", most < 30)
        // It leaves and lands softly: the first and last frames barely move.
        assertTrue(g.at(FxGlide.STEP_MS).speed - 0.5f < 0.002f)
        assertTrue(1.5f - g.at(g.durMs - FxGlide.STEP_MS).speed < 0.002f)
        // On the 0.001 grid along the way.
        val milli = g.at(777).speed * 1000
        assertEquals(Math.round(milli).toFloat(), milli, 1e-2f)
    }

    @Test fun settingOffKeepsTheJump() {
        assertNull(FxGlide.of(false, slow, fast, 0, blendS = 6.0))
        assertNull(FxGlide.of(false, slow, fast, 0, blendS = null))
        // Default off, and only with New speed for every song.
        assertFalse(Speed.smoothFx)
        assertFalse(Speed.glides())
        Speed.useSmoothFx(true)
        assertFalse(Speed.glides())
        Speed.usePerSong(true)
        assertTrue(Speed.glides())
        // On, a blend cues the new song at its own speed only when the setting is off.
        assertEquals(1.2, FxGlide.inSpeed(false, 0.8, 1.2), 0.0)
        assertEquals(0.8, FxGlide.inSpeed(true, 0.8, 1.2), 0.0)
    }

    @Test fun nothingGlidesWhenTheSongsSoundAlike() {
        assertNull(FxGlide.of(true, slow, slow, 0, blendS = 6.0))
        assertNull(FxGlide.of(true, slow, Fx(0.8004f, 0.5004f), 0, blendS = null))
        // Only the reverb differs: it still glides.
        assertNotNull(FxGlide.of(true, slow, Fx(0.8f, 0f), 0, blendS = null))
    }

    /* ------------------------------------------------------------ the glide on the decks */

    private class Host : FxGlider.Host<String> {
        var clock = 0L
        val timers = ArrayList<Pair<Long, Runnable>>()
        val heard = HashMap<String, Fx>()
        val held = mutableSetOf("new", "old")
        var landed = 0
        override fun now() = clock
        override fun post(r: Runnable, delayMs: Long) { timers += (clock + delayMs) to r }
        override fun cancel(r: Runnable) { timers.removeAll { it.second === r } }
        override fun apply(deck: String, fx: Fx) { heard[deck] = fx }
        override fun holds(deck: String) = deck in held
        override fun landed() { landed++ }
        fun advance(ms: Long) {
            val end = clock + ms
            while (true) {
                val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
                timers.remove(next); clock = next.first; next.second.run()
            }
            clock = end
        }
    }

    @Test fun bothDecksOfABlendShareOneGlide() {
        val h = Host()
        val x = FxGlider(h)
        x.start(FxGlide.of(true, slow, fast, 0, blendS = 6.0)!!, listOf("new", "old"))
        assertEquals(slow, h.heard["new"])
        for (t in 0 until 6000 step 250) {
            h.advance(250)
            assertEquals(h.heard["new"], h.heard["old"])
        }
        assertEquals(fast, h.heard["new"])
        assertFalse(x.running)
        assertEquals(1, h.landed)
        assertTrue(h.timers.isEmpty())
    }

    @Test fun theOldDeckLetGoLeavesTheNewOneGliding() {
        val h = Host()
        val x = FxGlider(h)
        x.start(FxGlide.of(true, slow, fast, 0, blendS = 6.0)!!, listOf("new", "old"))
        h.advance(2000)
        val left = h.heard["old"]
        h.held -= "old"
        h.advance(4000)
        assertEquals(left, h.heard["old"])
        assertEquals(fast, h.heard["new"])
    }

    @Test fun aHandOnTheSliderWins() {
        val h = Host()
        val x = FxGlider(h)
        x.start(FxGlide.of(true, slow, fast, 0, blendS = null)!!, listOf("new"))
        h.advance(1000)
        // Another setting (Keep pitch, the row in the player): the glide goes on.
        assertFalse(x.settingsChanged(fast, on = true))
        assertTrue(x.running)
        // The slider moved: the song's own speed is now another. The glide gives way where it is.
        val there = h.heard["new"]!!
        assertTrue(x.settingsChanged(Fx(0.9f, 0f), on = true))
        assertFalse(x.running)
        assertTrue(h.timers.isEmpty())
        h.advance(3000)
        // Nothing of the glide comes back over the hand (the slider's own 160 ms glide takes it from here).
        assertEquals(there, h.heard["new"])
        assertEquals(0, h.landed)
    }

    @Test fun turningTheSettingOffEndsAGlide() {
        val h = Host()
        val x = FxGlider(h)
        x.start(FxGlide.of(true, slow, fast, 0, blendS = null)!!, listOf("new"))
        h.advance(500)
        assertTrue(x.settingsChanged(fast, on = false))
        assertFalse(x.running)
    }

    @Test fun aSeekEndsTheGlideAtTheSongsOwn() {
        val h = Host()
        val x = FxGlider(h)
        x.start(FxGlide.of(true, slow, fast, 0, blendS = 6.0)!!, listOf("new", "old"))
        h.advance(1500)
        assertTrue(abs(h.heard["new"]!!.speed - 0.8f) > 0.01f)
        x.seeked()
        assertFalse(x.running)
        assertEquals(fast, h.heard["new"])
        assertTrue(h.timers.isEmpty())
        // A seek with no glide running changes nothing (as today).
        h.heard.clear()
        x.seeked()
        assertTrue(h.heard.isEmpty())
    }

    /* ------------------------------------------------------------ the blend cues the new song at the old one's speed */

    private class Decks(val on: Boolean) : XfDecks {
        var clock = 0L
        val timers = ArrayList<Pair<Long, Runnable>>()
        val queue = listOf("a", "b")
        val speeds = mapOf("a" to 0.8, "b" to 1.2)
        var index = 0
        var base = 0.0
        var since = 0L
        val cueSpeeds = ArrayList<Double>()
        var drops = 0
        val dur = 200.0
        fun advance(ms: Long) {
            val end = clock + ms
            while (true) {
                val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
                timers.remove(next); clock = next.first; next.second.run()
            }
            clock = end
        }
        val speed get() = speeds.getValue(queue[index])
        fun pos() = base + (clock - since) / 1000.0 * speed
        fun seekTo(s: Double) { base = s; since = clock }
        override fun post(delayMs: Long, r: Runnable) { timers += (clock + delayMs) to r }
        override fun cancel(r: Runnable) { timers.removeAll { it.second === r } }
        private var fire: Runnable? = null
        override fun fireAt(at: Double, r: Runnable) { cancelFire(); fire = r; post(((at - pos()) / speed * 1000).toLong().coerceAtLeast(0), r) }
        override fun cancelFire() { fire?.let { cancel(it) }; fire = null }
        override fun playing() = true
        override fun currentKey() = "$index:${queue[index]}"
        override fun currentId() = queue[index]
        override fun position() = pos()
        override fun duration() = dur
        override fun speedNow() = speed
        override fun speedOf(id: String) = speeds.getValue(id)
        override fun inSpeed(a: String, b: String) = FxGlide.inSpeed(on, speedOf(a), speedOf(b))
        override fun nextIndex() = if (index + 1 < queue.size) index + 1 else -1
        override fun idAt(index: Int) = queue.getOrNull(index)
        override fun song(id: String) = Blend.Song(-14.0, dur, null, null)
        override fun crossfades(a: String, b: String) = true
        override fun level() = true
        override fun target() = Sound.TARGET
        override fun crest() = Leveling.CREST
        override fun style() = "both" to "subtle"
        override fun latency() = 0.05
        override fun setOut(job: BlendJob?) {}
        override fun cue(index: Int, id: String, offset: Double, job: BlendJob, speed: Double): Boolean { cueSpeeds += speed; return true }
        override fun recue(job: BlendJob) {}
        override fun dropCue() { drops++ }
        override fun cueReady() = true
        override fun start() { index++; seekTo(0.0) }
        override fun stopOld(quick: Boolean) {}
    }

    @Test fun onTheNewSongIsCuedAtTheOldSongsSpeed() {
        val d = Decks(on = true)
        val x = Crossfade(d)
        x.tick()
        d.advance(250_000)
        assertEquals(listOf(0.8), d.cueSpeeds)
        // Both decks planned at one speed: the new song's part of the blend runs on the old song's clock.
        assertEquals(0.8, x.live!!.into.speed, 0.0)
        assertEquals(x.live!!.out.speed, x.live!!.into.speed, 0.0)
    }

    @Test fun offTheNewSongIsCuedAtItsOwnSpeedAsToday() {
        val d = Decks(on = false)
        val x = Crossfade(d)
        x.tick()
        d.advance(250_000)
        assertEquals(listOf(1.2), d.cueSpeeds)
        assertEquals(1.2, x.live!!.into.speed, 0.0)
    }

    @Test fun aSeekBeforeTheBlendCuesAgainAtTheSameSpeed() {
        val d = Decks(on = true)
        val x = Crossfade(d)
        x.tick()
        // Within 30 s (wall) of the end: planned and cued.
        d.advance(((200 - 30 * 0.8) / 0.8 * 1000).toLong() + 1000)
        val c = x.cued!!
        assertEquals(listOf(0.8), d.cueSpeeds)
        // A seek into the silence after the end: no blend, the cue is dropped.
        d.seekTo(c.plan.end + 0.5); x.jumped(d.currentKey(), d.pos(), bySeek = true)
        assertEquals(BlendJob.Mode.NONE, x.cued!!.mode)
        assertEquals(1, d.drops)
        // Back well before the blend: cued again, still at the old song's speed.
        d.seekTo(100.0); x.jumped(d.currentKey(), d.pos(), bySeek = true)
        assertEquals(BlendJob.Mode.FULL, x.cued!!.mode)
        assertEquals(listOf(0.8, 0.8), d.cueSpeeds)
    }
}
