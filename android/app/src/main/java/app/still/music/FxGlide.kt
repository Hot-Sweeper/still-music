package app.still.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What a deck sounds at: its speed and its reverb (0..1). */
data class Fx(val speed: Float, val reverb: Float) {
    fun near(o: Fx) = abs(speed - o.speed) < 0.001f && abs(reverb - o.reverb) < 0.001f
}

/**
 * Smooth FX transition (Settings, Playback, with New speed for every song): speed and reverb glide from one
 * song's into the next song's instead of jumping.
 *
 * With a blend, the new song is cued at the old song's speed and reverb, and from the start of the blend both
 * decks follow one and the same glide to the new song's values. Two decks on one speed are the planned blend
 * played a little faster or slower as a whole: every relation in the plan (curves, beats, the bass swap, the
 * echo) stays as worked out, and the two tempos never pull apart while both are heard. The glide lasts the
 * blend, never less than [PLAIN_MS].
 *
 * Without a blend (gapless, or a skip while playing) the new song starts at what was heard and glides over
 * [PLAIN_MS].
 *
 * The curve is a half cosine: it leaves and lands with no jolt, and its steepest rate is only 1.57 times the
 * average, the lowest of any such curve, so every 16 ms step of pitch stays a few cents at most.
 */
class FxGlide(val from: Fx, val to: Fx, val startMs: Long, val durMs: Long) {
    /** Where the glide is at `nowMs`: speed on a 0.001 grid (no call to the output for a change nobody hears), exact at the end. */
    fun at(nowMs: Long): Fx {
        val k = progress(nowMs)
        if (k >= 1.0) return to
        val e = ease(k)
        val s = from.speed + (to.speed - from.speed) * e
        val r = from.reverb + (to.reverb - from.reverb) * e
        return Fx((s * 1000).roundToInt() / 1000f, r.toFloat())
    }

    fun progress(nowMs: Long): Double = if (durMs <= 0) 1.0 else ((nowMs - startMs).toDouble() / durMs).coerceIn(0.0, 1.0)
    fun done(nowMs: Long) = progress(nowMs) >= 1.0

    companion object {
        /** A change of song with no blend glides over 3 s: about a bar and a half at most tempos, heard as a glide, and settled well inside the intro. */
        const val PLAIN_MS = 3000L
        /** One step a frame, as the slider's own glide. */
        const val STEP_MS = 16L

        /** The half cosine, 0 to 1. */
        fun ease(k: Double): Double = 0.5 - 0.5 * cos(PI * k.coerceIn(0.0, 1.0))

        /** How long a glide lasts: the blend (wall s), never shorter than a change with no blend. */
        fun lengthMs(blendS: Double?): Long = if (blendS == null || !blendS.isFinite()) PLAIN_MS else max(PLAIN_MS, (blendS * 1000).roundToLong())

        /** The speed the next song is cued at for a blend: the old song's while the glide is on, its own otherwise. */
        fun inSpeed(on: Boolean, a: Double, b: Double): Double = if (on) a else b

        /** The glide for a change of song from what is heard to the new song's own, or null: the setting is off or nothing differs. */
        fun of(on: Boolean, from: Fx, to: Fx, nowMs: Long, blendS: Double?): FxGlide? =
            if (!on || from.near(to)) null else FxGlide(from, to, nowMs, lengthMs(blendS))
    }
}

/**
 * The glide under way on the decks (PlaybackService drives it; tests fake the [Host]). It steps every frame
 * and puts the same values on every deck it holds: the new song's and, in a blend, the old one's. A hand on
 * the slider (the current song's own values change) or the setting turned off ends it where it is, and the
 * slider's own short glide takes over; a seek ends it at the song's own values at once.
 */
class FxGlider<D>(private val host: Host<D>) {
    interface Host<D> {
        fun now(): Long
        fun post(r: Runnable, delayMs: Long)
        fun cancel(r: Runnable)
        fun apply(deck: D, fx: Fx)
        /** Whether the deck still plays its part (the old deck is let go when its curve is over). */
        fun holds(deck: D): Boolean
        /** The glide reached its end. */
        fun landed() {}
    }

    var glide: FxGlide? = null; private set
    var decks: List<D> = emptyList(); private set
    private val step = Runnable { step() }

    val running get() = glide != null

    /** Starts `g` on `decks` (the new song's first), at once. */
    fun start(g: FxGlide, decks: List<D>) {
        stop()
        glide = g
        this.decks = decks
        step()
    }

    private fun step() {
        val g = glide ?: return
        val now = host.now()
        val v = g.at(now)
        decks = decks.filter(host::holds)
        decks.forEach { host.apply(it, v) }
        if (g.done(now) || decks.isEmpty()) { glide = null; decks = emptyList(); host.landed() }
        else host.post(step, FxGlide.STEP_MS)
    }

    /**
     * Speed's settings changed. `target` is the current song's own values now, `on` the setting. True when the
     * glide gave way (a hand on the slider, or Smooth FX transition off); false when it goes on (another
     * setting) or none runs.
     */
    fun settingsChanged(target: Fx, on: Boolean): Boolean {
        val g = glide ?: return false
        if (on && g.to.near(target)) return false
        stop()
        return true
    }

    /** A seek on the current song: the glide ends at the song's own values. */
    fun seeked() {
        val g = glide ?: return
        val held = decks.filter(host::holds)
        stop()
        held.forEach { host.apply(it, g.to) }
    }

    fun stop() {
        host.cancel(step)
        glide = null
        decks = emptyList()
    }
}
