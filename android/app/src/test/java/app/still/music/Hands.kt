package app.still.music

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import kotlin.math.max
import kotlin.math.min

/**
 * Sideways swipes the way hands make them, as synthetic profiles: the finger's speed over time (dp/s), sampled
 * every [Hand.dt] ms the way a touch screen reports it. Used to tune and hold the row swipe's read of intent
 * (RowSwipe.claim and RowSwipe.toPages): a flick is lifted while still fast and often lands already moving; a
 * deliberate swipe starts from rest, reaches its pace and eases off; a pull holds still at the end.
 */
class Hand(val name: String, val dt: Long, val steps: List<Offset>) {
    /** How far it went across, in dp. */
    val across: Float get() = steps.sumOf { it.x.toDouble() }.toFloat()

    companion object {
        private fun smooth(u: Float): Float { val x = u.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

        /** Integrates a speed (dp/s, from ms since landing and dp so far) until [dist] dp, then holds for [hold] ms. */
        private fun run(name: String, dist: Float, dt: Long, hold: Long = 0, slope: Float = 0f, speed: (Long, Float) -> Float): Hand {
            val out = ArrayList<Offset>()
            var t = 0L
            var x = 0f
            while (x < dist && t < 3000) {
                t += dt
                val d = min(speed(t, x) * dt / 1000f, dist - x + 0.001f)
                x += d
                out += Offset(d, d * slope)
            }
            var h = 0L
            while (h < hold) { h += dt; out += Offset(0.3f * dt / 16f, 0f) }
            return Hand(name, dt, out)
        }

        /** A page flick: lands moving at [landing] of its [peak] speed, reaches the peak over [ramp] ms and is lifted at full speed after [dist] dp. */
        fun flick(peak: Float, dist: Float, landing: Float = 0.3f, ramp: Long = 50, dt: Long = 8) =
            run("flick ${peak.toInt()} dp/s, ${dist.toInt()} dp, lands at ${(landing * 100).toInt()} %", dist, dt) { t, _ ->
                peak * landing + peak * (1f - landing) * smooth(t.toFloat() / ramp)
            }

        /** A brisk deliberate swipe: from rest to [peak] over [ramp] ms, eased off over its last [ease] dp to 15 % of it, lifted at [dist] dp. */
        fun brisk(peak: Float, dist: Float = 130f, ramp: Long = 60, ease: Float = 45f, landing: Float = 0f, dt: Long = 8) =
            run("brisk ${peak.toInt()} dp/s, ${dist.toInt()} dp", dist, dt) { t, x ->
                val v = peak * landing + peak * (1f - landing) * smooth(t.toFloat() / ramp)
                if (x > dist - ease) v * max(0.15f, 1f - (x - (dist - ease)) / ease * 0.85f) else v
            }

        /** A bell shaped deliberate swipe (minimum jerk): [dist] dp in [ms], its peak 1.875 times its mean. */
        fun bell(dist: Float, ms: Long, dt: Long = 8) =
            run("bell ${dist.toInt()} dp in $ms ms (mean ${(dist * 1000 / ms).toInt()} dp/s)", dist, dt) { t, _ ->
                val s = min(t.toFloat() / ms, 0.999f)
                max(30f, dist / ms * 1000f * 30f * s * s * (1f - s) * (1f - s))
            }

        /** A slow pull at [peak] that holds still past the trigger for [hold] ms. */
        fun pull(peak: Float, dist: Float = 140f, hold: Long = 150, dt: Long = 8) =
            run("pull ${peak.toInt()} dp/s, held $hold ms", dist, dt, hold) { t, x ->
                val v = peak * smooth(t / 80f)
                if (x > dist - 30f) v * max(0.15f, 1f - (x - (dist - 30f)) / 30f * 0.85f) else v
            }

        /** A pull let go while still moving at [peak], just past the trigger. */
        fun letGo(peak: Float, dist: Float = 110f, dt: Long = 8) =
            run("pull let go at ${peak.toInt()} dp/s, ${dist.toInt()} dp", dist, dt) { t, _ -> peak * smooth(t / 60f) }

        /** A slanted swipe: [down] dp down for every dp across, at [peak]. */
        fun slant(peak: Float, dist: Float, down: Float, dt: Long = 8) =
            run("slant 1:${"%.2f".format(down)} at ${peak.toInt()} dp/s", dist, dt, slope = down) { t, _ -> peak * smooth(t / 60f) }
    }
}

/** Plays [h] from [at], going [dir] (1 right, -1 left), then lets go. Vertical moves go up the screen (a scroll). */
internal fun TouchInjectionScope.hand(h: Hand, dir: Int, at: Offset = center) {
    down(at)
    for (s in h.steps) moveBy(Offset(dir * s.x * density, -s.y * density), h.dt)
    up()
}
