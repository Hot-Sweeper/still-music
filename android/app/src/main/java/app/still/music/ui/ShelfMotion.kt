package app.still.music.ui

import app.still.kit.StillTokens
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.*

internal data class ShelfSample(val x: Float, val velocity: Float)
internal fun shelfTravelSample(x: Float, velocity: Float, seconds: Float, durationMs: Int): ShelfSample {
    val duration = durationMs / 1000f
    val u = (seconds / duration).coerceIn(0f, 1f)
    val a = (u / .84f).coerceAtMost(1f)
    fun area(q: Float) = .5f * (q - .2f / PI.toFloat() * sin(PI.toFloat() * q / .2f))
    val q = when { a < .2f -> area(a) / .8f; a > .8f -> 1f - area(1f - a) / .8f; else -> (a - .1f) / .8f }
    val speed = when { a < .2f -> (1f - cos(PI.toFloat() * a / .2f)) / 1.6f; a > .8f -> (1f - cos(PI.toFloat() * (1f - a) / .2f)) / 1.6f; else -> 1.25f }
    val h = u * (1f - u).pow(3)
    val dh = (1f - u).pow(2) * (1f - 4f * u)
    val z = ((u - .84f) / .16f).coerceAtLeast(0f)
    val over = sign(x) * min(3f, abs(x) * .012f)
    val swing = if (u > .84f) over * sin(PI.toFloat() * z).pow(2) else 0f
    val swingVelocity = if (u > .84f) over * PI.toFloat() * sin(2f * PI.toFloat() * z) / (.16f * duration) else 0f
    return ShelfSample(x * (1f - q) + velocity * duration * h - swing,
        (if (u < .84f) -x * speed / (.84f * duration) else 0f) + velocity * dh - swingVelocity)
}
internal fun shelfTravelDuration(steps: Int) = min(520, 420 + max(0, steps - 1) * 20)
internal fun shelfPassingDelay(progress: Float, duration: Int): Int {
    var lo = 0f; var hi = duration * .84f
    repeat(20) {
        val middle = (lo + hi) / 2f
        if (1f - shelfTravelSample(1f, 0f, middle / 1000f, duration).x < progress) lo = middle else hi = middle
    }
    return (hi - 80f).roundToInt().coerceIn(60, 220)
}
internal data class ShelfMove(val travel: Boolean, val duration: Int, val delay: Int)
internal fun shelfMovePlan(previous: List<String>, keys: List<String>): Map<String, ShelfMove> {
    val old = previous.withIndex().associate { it.value to it.index }
    val leader = keys.withIndex().filter { (old[it.value] ?: it.index) > it.index }.maxByOrNull { (old[it.value] ?: it.index) - it.index }
    val distance = leader?.let { old.getValue(it.value) - it.index } ?: 0
    val duration = shelfTravelDuration(distance)
    return buildMap {
        keys.forEachIndexed { index, key ->
            val from = old[key] ?: return@forEachIndexed
            if (from == index) return@forEachIndexed
            val travel = key == leader?.value || abs(from - index) > 1
            val delay = if (travel || leader == null || from > index) 0 else shelfPassingDelay((old.getValue(leader.value) - from).toFloat() / distance, duration)
            put(key, ShelfMove(travel, if (travel) shelfTravelDuration(abs(from - index)) else 341, delay))
        }
    }
}

/** Placement publishes its current offset to the caption's draw layer. No geometry reads,
 * no per-frame composition: the cover travels, its old words stay still while fading. */
internal class ShelfFlight {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    var startX = 0f; var startY = 0f
    var captionX = 0f; var captionY = 0f; var wordAlpha = 1f
}
internal class ShelfPlacement(private val move: ShelfMove, private val flight: ShelfFlight) : FiniteAnimationSpec<IntOffset> {
    @Suppress("UNCHECKED_CAST")
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<IntOffset, V>): VectorizedFiniteAnimationSpec<V> {
        return object : VectorizedFiniteAnimationSpec<AnimationVector2D> {
            private var started = false
            private fun delay(v: AnimationVector2D) = if (abs(v.v1) + abs(v.v2) > 1f) 0 else move.delay
            private fun sample(x: Float, v: Float, t: Float): ShelfSample {
                if (move.travel) return shelfTravelSample(x, v, t, move.duration)
                if (t >= move.duration / 1000f) return ShelfSample(0f, 0f)
                val w = StillTokens.stripSpring.omega
                val b = v + w * x; val e = exp(-w * t)
                return ShelfSample((x + b * t) * e, (v - w * b * t) * e)
            }
            override fun getDurationNanos(initialValue: AnimationVector2D, targetValue: AnimationVector2D, initialVelocity: AnimationVector2D) = (move.duration + delay(initialVelocity)) * 1_000_000L
            override fun getValueFromNanos(playTimeNanos: Long, initialValue: AnimationVector2D, targetValue: AnimationVector2D, initialVelocity: AnimationVector2D): AnimationVector2D {
                if (!started || playTimeNanos <= 0L) { flight.startX = initialValue.v1 - targetValue.v1; flight.startY = initialValue.v2 - targetValue.v2; started = true }
                val t = ((playTimeNanos / 1_000_000f - delay(initialVelocity)) / 1000f).coerceAtLeast(0f)
                val x = sample(initialValue.v1 - targetValue.v1, initialVelocity.v1, t).x
                val y = sample(initialValue.v2 - targetValue.v2, initialVelocity.v2, t).x
                flight.x = x.roundToInt().toFloat(); flight.y = y.roundToInt().toFloat()
                return AnimationVector2D(targetValue.v1 + x, targetValue.v2 + y)
            }
            override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: AnimationVector2D, targetValue: AnimationVector2D, initialVelocity: AnimationVector2D): AnimationVector2D {
                val ms = playTimeNanos / 1_000_000f - delay(initialVelocity)
                if (ms < 0f) return AnimationVector2D(0f, 0f)
                return AnimationVector2D(sample(initialValue.v1 - targetValue.v1, initialVelocity.v1, ms / 1000f).velocity,
                    sample(initialValue.v2 - targetValue.v2, initialVelocity.v2, ms / 1000f).velocity)
            }
        } as VectorizedFiniteAnimationSpec<V>
    }
}
internal class ShelfCaption(val progress: () -> Float, val flight: ShelfFlight, val returnAt: Float, val fromAlpha: Float, val fromX: Float, val fromY: Float, val fadeOut: Boolean)
internal val LocalShelfCaption = staticCompositionLocalOf<ShelfCaption?> { null }
internal class ShelfArrival(val progress: () -> Float, val reduced: Boolean)
internal val LocalShelfArrival = staticCompositionLocalOf<ShelfArrival?> { null }

@Composable
internal fun Modifier.shelfArrival(words: Boolean = false): Modifier {
    val arrival = LocalShelfArrival.current
    val caption = if (words) LocalShelfCaption.current else null
    if (arrival == null && caption == null) return this
    return graphicsLayer {
        if (caption != null) {
            val ms = caption.progress()
            val flight = caption.flight
            alpha = if (caption.fadeOut && ms < 60f) caption.fromAlpha * (1f - StillTokens.easeOut.transform(ms / 60f))
                else if (ms < caption.returnAt) 0f
                else if (caption.fadeOut) StillTokens.easeOut.transform(((ms - caption.returnAt) / 100f).coerceIn(0f, 1f))
                else caption.fromAlpha + (1f - caption.fromAlpha) * StillTokens.easeOut.transform((ms / 100f).coerceIn(0f, 1f))
            translationX = if (caption.fadeOut && ms < 60f) caption.fromX + flight.startX - flight.x else -flight.x
            translationY = if (caption.fadeOut && ms < 60f) caption.fromY + flight.startY - flight.y else -flight.y
            val blur = if (ms >= caption.returnAt) 4.dp.toPx() * (1f - ((ms - caption.returnAt) / 100f).coerceIn(0f, 1f)) else 0f
            renderEffect = if (blur > .01f) BlurEffect(blur, blur) else null
            flight.captionX = translationX; flight.captionY = translationY; flight.wordAlpha = alpha
        } else if (arrival != null) {
            val p = arrival.progress()
            if (arrival.reduced) alpha = p else {
                val ms = p * 430f
                val start = if (words) 210f else 90f
                alpha = StillTokens.easeOut.transform(((ms - start) / 150f).coerceIn(0f, 1f))
                if (!words) {
                    val t = (ms - 90f).coerceAtLeast(0f)
                    scaleX = if (t <= 265f) .94f + .072f * StillTokens.ease.transform((t / 265f).coerceAtMost(1f)) else 1.012f - .012f * StillTokens.ease.transform(((t - 265f) / 75f).coerceAtMost(1f))
                    scaleY = scaleX
                    val blur = 6.dp.toPx() * (1f - StillTokens.easeOut.transform((t / 160f).coerceAtMost(1f)))
                    renderEffect = if (blur > .01f) BlurEffect(blur, blur) else null
                }
            }
        }
    }
}
