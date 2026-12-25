package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * Paused, Now Playing rests (December 2026: the cover smaller when paused and big again on
 * play, "like Apple Music, just slightly"; the blurred cover behind less saturated and darker).
 *
 * The big cover eases down a little round its own centre, its soft shadow smaller (it scales with
 * the cover) and lighter; the cover's light behind it keeps its shape but loses colour and some
 * light. Playing again, both come back. It is one value per look, 0 playing to 1 paused, read only
 * while drawing: nothing recomposes as it moves, the backdrop's pictures are never made anew (the
 * colour is a matrix on the paint), and it multiplies with everything else that sizes the cover
 * (the slide, the lift, the queue, the lyrics, the player opening), so nothing jumps whenever it
 * changes.
 *
 * Waiting for sound counts as playing (Deck.playing is the wish to play, buffering included), so a
 * seek or a cold song never shrinks the cover for a moment.
 */

/** The numbers and the pure rules of resting. */
internal object RestMath {
    /** Paused, the big cover is this big (round its centre). Apple Music's is about 0.8; Still's is quieter. */
    const val COVER = 0.91f
    /** And its shadow this strong: it already shrinks with the cover, this makes it lighter too. */
    const val SHADOW = 0.6f

    /** Paused, the light behind keeps this much of its colour. */
    const val SATURATION = 0.5f
    /** Dark themes: and this much of its light (with [BackdropMath.DIM] about 0.75 in all). */
    const val BRIGHTNESS = 0.88f
    /** Light: no darker (the words are dark on it), only less vivid. */
    const val LIGHT_SATURATION = 0.65f

    /** Pausing: calm, Still's stretch spring (critically damped, ω 17, at rest in about 0.4 s). */
    val PAUSE = StillTokens.stretchSpring
    /** Playing: a touch quicker, the strip (settle) spring (ω 22, about 0.3 s); critically damped, never past full size. */
    val PLAY = StillTokens.stripSpring
    /** Less motion: the cover simply is its size; the light still changes, this quickly. */
    const val REDUCED_MS = 200

    /** The cover's scale at [k] (0 playing, 1 paused). */
    fun cover(k: Float): Float = 1f + (COVER - 1f) * k
    fun shadow(k: Float): Float = 1f + (SHADOW - 1f) * k

    /** Rec. 709 weights: the grey a colour goes toward keeps its own lightness. */
    private const val WR = 0.2126f
    private const val WG = 0.7152f
    private const val WB = 0.0722f

    /** The light's colour matrix at [k] (4 by 5, row major, offsets in 0..255) for a [dark] or light theme. */
    fun matrix(k: Float, dark: Boolean): FloatArray {
        val s = 1f + ((if (dark) SATURATION else LIGHT_SATURATION) - 1f) * k
        val b = if (dark) 1f + (BRIGHTNESS - 1f) * k else 1f
        val i = 1f - s
        return floatArrayOf(
            b * (WR * i + s), b * WG * i, b * WB * i, 0f, 0f,
            b * WR * i, b * (WG * i + s), b * WB * i, 0f, 0f,
            b * WR * i, b * WG * i, b * (WB * i + s), 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** One pixel through [matrix] (tests). */
    fun apply(m: FloatArray, argb: Int): Int {
        val r = (argb shr 16) and 255; val g = (argb shr 8) and 255; val bl = argb and 255
        fun ch(row: Int) = (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * bl + m[row * 5 + 4]).toInt().coerceIn(0, 255)
        return (argb and -0x1000000) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
    }
}

/**
 * Now Playing at rest or playing. [state] is told whether the music wants to play; [cover] and
 * [light] (0 playing, 1 paused) are read in drawing. The first state is simply there.
 */
@Stable
internal class NowRest(private val scope: CoroutineScope) {
    val cover = Animatable(0f, visibilityThreshold = 0.0005f)
    val light = Animatable(0f, visibilityThreshold = 0.002f)
    var reduced = false
    private var paused: Boolean? = null
    private var job: Job? = null

    fun state(playing: Boolean) {
        val was = paused
        paused = !playing
        if (was == !playing) return
        val to = if (playing) 0f else 1f
        job?.cancel()
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (was == null) { cover.snapTo(to); light.snapTo(to); return@launch }
            if (reduced) {
                cover.snapTo(to)
                light.animateTo(to, tween(RestMath.REDUCED_MS, easing = StillTokens.easeOut), initialVelocity = 0f)
                return@launch
            }
            val spring = (if (playing) RestMath.PLAY else RestMath.PAUSE).spec()
            // Turned round mid way: it sets off toward the new state from where it is, never on first in the old
            // direction (a critically damped spring from rest moves one way only).
            launch { cover.animateTo(to, spring, initialVelocity = if ((to - cover.value) * cover.velocity > 0f) cover.velocity else 0f) }
            launch { light.animateTo(to, spring, initialVelocity = if ((to - light.value) * light.velocity > 0f) light.velocity else 0f) }
        }
    }

    private var filterK = Float.NaN
    private var filterDark = false
    private var filter: ColorFilter? = null

    /** The light's colour filter now (null playing); made anew only when it changes. */
    fun lightFilter(dark: Boolean): ColorFilter? {
        val k = light.value
        if (k <= 0.001f) return null
        if (k != filterK || dark != filterDark) {
            filter = ColorFilter.colorMatrix(ColorMatrix(RestMath.matrix(k, dark)))
            filterK = k; filterDark = dark
        }
        return filter
    }
}
