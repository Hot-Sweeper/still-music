package app.still.music

import app.still.kit.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Crossfades with each deck at its own speed (Blend.planAt): the plan is made
 * in wall clock time, so at 0.8x the blend lasts 1/0.8 as long, at 1.2x 1/1.2,
 * a landing on both songs' beats still lands on both in what is heard, and at
 * 1x it is plan() exactly. Plain JVM, no Android.
 */
class BlendSpeedTest {
    private val beatA = 60 / 120.0
    private fun song(inAt: Double, end: Double, tail: DoubleArray, head: DoubleArray, bpm: Double?, beat: Double, pulse: Double = .9, loud: Double? = -14.0) =
        Blend.Song(loud, end + 1, Blend.Edges(inAt, end, end - 1, .1, end - .5, head, tail), bpm?.let { Blend.Feel(it, beat, pulse) })

    private val hits = DoubleArray(32)
    private val cut = DoubleArray(48) { if (it == 47) -2.0 else 0.0 }
    private val ring = DoubleArray(48) { k -> val left = (48 - k) * .25; if (left > 2) 0.0 else -40 * (1 - left / 2) }
    // Full until 8 s before the end, then down to -16 dB: full ends 5 s, 12 dB down 2 s before the end.
    private val fadeOut = DoubleArray(48) { k -> val left = (48 - k) * .25; if (left > 8) 0.0 else -16 * (1 - left / 8) }
    private val slowIn = DoubleArray(32) { k -> if (k < 8) -24 + 3.0 * k else 0.0 }

    /** A at 120 bpm with a beat right before its end (a cut on the grid), B at 100 bpm. */
    private val aCut = song(.4, 180.0, cut, hits, 120.0, 180.0 - 0.01 - 359 * beatA)
    private val aRing = song(.4, 180.0, ring, hits, 120.0, .23)
    private val aFade = song(.4, 180.0, fadeOut, hits, 120.0, .23)
    private val b100 = song(.6, 200.0, cut, hits, 100.0, 1.05)
    private val b120 = song(.6, 200.0, cut, slowIn, 120.0, .71)
    private val b80 = song(.6, 200.0, cut, hits, 80.0, .95)
    private val noBeat = song(.6, 200.0, cut, slowIn, 128.0, .3, pulse = .1, loud = null)
    private val noBeatHit = song(.6, 200.0, cut, hits, 128.0, .3, pulse = .1)

    /** How far `x` (song seconds) is from the nearest beat of `t`, in wall seconds at `speed`. */
    private fun offGrid(t: Blend.Song, x: Double, speed: Double): Double {
        val p = Blend.beatOf(t)!!
        val beat = t.feel!!.beat!!
        val k = ((x - beat) / p).roundToLong()
        return abs(x - (beat + k * p)) / speed
    }

    private fun same(a: Blend.Plan, b: Blend.Plan) {
        assertEquals(a.kind, b.kind)
        for ((x, y) in listOf(a.at to b.at, a.end to b.end, a.stop to b.stop, a.land to b.land, a.offset to b.offset, a.outDur to b.outDur, a.inDur to b.inDur, a.hold to b.hold)) assertEquals(x, y, 0.0)
        assertEquals(a.swap, b.swap)
        assertEquals(a.echoAt, b.echoAt)
        assertEquals(a.last, b.last)
        assertArrayEquals(a.out, b.out, 0f)
        assertArrayEquals(a.inn, b.inn, 0f)
    }

    @Test fun atSpeedOneItIsPlan() {
        val quiet = Leveling.Reference().target("quiet")
        for (a in listOf(aCut, aRing, aFade, b120, noBeat)) for (b in listOf(b100, b120, b80, noBeat, Blend.Song(null, 100.0, null, null))) {
            same(Blend.plan(a, b, true, Sound.TARGET)!!, Blend.planAt(a, b, 1.0, 1.0, true, Sound.TARGET)!!)
            same(Blend.plan(a, b, false, quiet)!!, Blend.planAt(a, b, 1.0, 1.0, false, quiet)!!)
        }
        val found = Blend.Song(-10.0, 0.0, null, null)
        same(Blend.plan(found, b100, duration = 150.0)!!, Blend.planAt(found, b100, 1.0, 1.0, duration = 150.0)!!)
        assertSame(aCut, Blend.wall(aCut, 1.0))
    }

    @Test fun durationsScaleWithSpeed() {
        // Snapped to a beat, the times scale to the millisecond; without one they move by whole
        // envelope steps (0.25 s of wall time), as the planner reads the envelopes step by step.
        for ((a, b, tol) in listOf(Triple(aCut, b100, .005), Triple(aRing, b100, .005), Triple(aFade, b120, .005), Triple(aRing, noBeatHit, .26), Triple(aFade, noBeat, .26))) {
            val one = Blend.plan(a, b)!!
            for (speed in listOf(.8, 1.2)) {
                val p = Blend.planAt(a, b, speed, speed)!!
                val what = "${one.kind} at $speed"
                assertEquals(what, one.kind, p.kind)
                // The stretch from B's start to the landing, in wall time.
                assertEquals("$what at to land", (one.land - one.at) / speed, (p.land - p.at) / speed, tol)
                // Both curves: as long, over 1/speed; a hit's few fixed 20 to 50 ms do not scale.
                assertEquals("$what outDur", one.outDur / speed, p.outDur, tol + if (one.kind == "fade") 0.0 else .05)
                assertEquals(p.outDur, p.inDur, 0.0)
                assertEquals("$what curve points", Math.max(3, Math.round(p.outDur / .01).toInt() + 1), p.out!!.size)
                // The song times stay where they are in each song.
                assertEquals("$what end", one.end, p.end, 1e-9)
                assertEquals("$what offset", one.offset, p.offset, 1e-9)
            }
        }
    }

    @Test fun aLandingOnBothBeatsStaysOnBothInWallTime() {
        // Hit endings at any pair of speeds; a fade when both songs then play at the same tempo
        // (the same bpm at the same speed, or 120 bpm at 0.8x with 80 bpm at 1.2x: 96 bpm each).
        val pairs = listOf(
            Triple(aCut, b100, listOf(.8 to .8, 1.2 to 1.2, .8 to 1.2, 1.2 to .8, 1.0 to 1.0)),
            Triple(aRing, b100, listOf(.8 to .8, 1.2 to 1.2, .8 to 1.2, 1.2 to .8, 1.0 to 1.0)),
            Triple(aFade, b120, listOf(.8 to .8, 1.2 to 1.2, 1.0 to 1.0)),
            Triple(aFade, b80, listOf(.8 to 1.2)),
        )
        for ((a, b, speeds) in pairs) for ((sa, sb) in speeds) {
            val p = Blend.planAt(a, b, sa, sb)!!
            val what = "${p.kind} at $sa/$sb"
            val ratio = (beatA / sa) / (Blend.beatOf(b)!! / sb)
            val multiple = maxOf(ratio, 1 / ratio)
            val compatible = multiple <= 1.045 || abs(multiple - 2) <= .09
            assertEquals(what, compatible, p.swap != null)
            // Where each song is at the landing, in its own time.
            val inA = p.land
            val inB = p.offset + (p.land - p.at) / sa * sb
            assertTrue("$what: A ${offGrid(a, inA, sa)} s off its beat", offGrid(a, inA, sa) < .003)
            assertTrue("$what: B ${offGrid(b, inB, sb)} s off its beat", offGrid(b, inB, sb) < .003)
            // The bass swap is the at to land stretch in wall time.
            p.swap?.let { assertEquals(what, (p.land - p.at) / sa, it, 1e-9) }
        }
    }

    @Test fun theEnvelopesFollowTheSpeed() {
        val slow = Blend.wall(aFade, .8)
        val fast = Blend.wall(aFade, 1.25)
        val e = slow.edges!!
        val f = slow.feel!!
        // 12 s of song are 15 s of wall time at 0.8x (60 steps), 9.6 s at 1.25x (38 steps).
        assertEquals(60, e.tail!!.size)
        assertEquals(38, fast.edges!!.tail!!.size)
        assertEquals(40, e.head!!.size)
        // The fade-out (the last 8 s of song) is the last 10 s of wall time at 0.8x, anchored at the end.
        val t = e.tail
        assertEquals(0.0, t[t.size - 40], 0.0)
        assertTrue(t[t.size - 39] < 0 && t.last() < -15)
        assertEquals(180 / .8, e.end, 1e-12)
        assertEquals(120 * .8, f.bpm!!, 1e-12)
        assertEquals(.23 / .8, f.beat!!, 1e-12)
    }
}
