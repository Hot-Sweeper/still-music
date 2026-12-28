// Every visible gem follows the song's like moments, whether from this phone or home.
package app.still.music.ui

import app.still.kit.*
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.still.music.Library
import app.still.music.R
import kotlin.math.cos
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter

/** Sample the desktop keyframes on a single clock. Only the icon turns, so the ring stays round. */
internal object GemMotion {
    data class Frame(val scale: Float, val rotationY: Float = 0f, val rotationZ: Float = 0f) {
        // Orthographic rotateY. Keep the sign so the back face is visible and mirrored, as in CSS.
        val scaleX get() = scale * cos(Math.toRadians(rotationY.toDouble())).toFloat()
    }

    private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

    fun like(ms: Float): Frame {
        val p = (ms / GemTokens.likeMs).coerceIn(0f, 1f)
        val keys = GemTokens.keys
        val i = keys.indexOfLast { it.at <= p }.coerceAtMost(keys.lastIndex - 1)
        val a = keys[i]
        val b = keys[i + 1]
        val k = a.ease.transform((p - a.at) / (b.at - a.at))
        return Frame(mix(a.scale, b.scale, k), mix(a.rotationY, b.rotationY, k), mix(a.rotationZ, b.rotationZ, k))
    }

    fun unlike(ms: Float): Frame {
        val p = (ms / GemTokens.settleMs).coerceIn(0f, 1f)
        return Frame(mix(GemTokens.pressed, 1f, StillTokens.easeOutStrong.transform(p)))
    }

    /** Scale and opacity, only during the ring's own window. */
    fun ring(ms: Float): Pair<Float, Float>? {
        val p = (ms - GemTokens.ringAtMs) / GemTokens.ringMs
        if (p < 0f || p >= 1f) return null
        val k = GemTokens.ringEase.transform(p)
        return mix(GemTokens.ringFrom, GemTokens.ringTo, k) to GemTokens.ringAlpha * (1f - k)
    }
}

/**
 * One gem's playing of the moment: a like or an unlike and how far into it, and its squash under a finger, read
 * only while drawing, so a like never recomposes the list it sits in.
 */
@Stable
class GemPlay {
    internal val ms = Animatable(0f)
    internal val press = Animatable(1f)
    internal var kind by mutableIntStateOf(NONE)

    suspend fun play(on: Boolean) {
        kind = if (on) LIKE else UNLIKE
        val end = if (on) GemTokens.likeMs else GemTokens.settleMs
        // The 300 ms press release must not resume after the shorter unlike settles.
        press.snapTo(1f)
        ms.snapTo(0f)
        ms.animateTo(end.toFloat(), tween(end, easing = LinearEasing))
        kind = NONE
    }

    /** Holds the moment still at [at] ms (frame strips). */
    suspend fun hold(on: Boolean, at: Float) { kind = if (on) LIKE else UNLIKE; ms.snapTo(at) }

    /** A like or unlike takes over from the press, as on the desktop. */
    internal fun frame() = when (kind) {
        LIKE -> GemMotion.like(ms.value)
        UNLIKE -> GemMotion.unlike(ms.value)
        else -> GemMotion.Frame(press.value)
    }

    companion object {
        const val NONE = 0
        const val LIKE = 1
        const val UNLIKE = 2

        /** Told whenever a gem starts playing a moment, with where it sits ("row", "now playing"): for tests. */
        @VisibleForTesting @Volatile var onPlay: ((id: String, where: String, on: Boolean) -> Unit)? = null
    }
}

/** A gem that plays every like moment of song [id] (nothing with reduced motion). */
@Composable
fun rememberGemPlay(id: String, library: Library, where: String): GemPlay {
    val reduced = reducedMotion()
    val play = remember(id, reduced) { GemPlay() }
    LaunchedEffect(id, library, reduced) {
        if (reduced) return@LaunchedEffect
        library.likeMoments.filter { it.id == id || library.now.keptPreview(id)?.id == it.id }.collectLatest { m ->
            GemPlay.onPlay?.invoke(id, where, m.on)
            play.play(m.on)
        }
    }
    return play
}

/** The gem itself, [size] square, filled when [liked], at the size [play] says (read in its layer, never composed). */
@Composable
fun GemGlyph(liked: Boolean, color: Color, size: Dp, play: GemPlay, modifier: Modifier = Modifier) {
    GlyphIcon(if (liked) StillGlyph.GemFilled else StillGlyph.Gem, color, size, modifier.graphicsLayer {
        val frame = play.frame()
        scaleX = frame.scaleX
        scaleY = frame.scale
        rotationZ = frame.rotationZ
    })
}

/**
 * The ring round a [box] sized square at this node's centre (the node's own size when null), drawn over it and
 * never clipped by it: put it before any clip in the chain.
 */
fun Modifier.gemRing(play: GemPlay, color: Color, box: Dp? = null): Modifier = drawWithContent {
    drawContent()
    if (play.kind != GemPlay.LIKE) return@drawWithContent
    val (scale, alpha) = GemMotion.ring(play.ms.value) ?: return@drawWithContent
    // CSS scales the whole ring, its line too, and the line sits inside the circle (an inset shadow).
    val line = GemTokens.ringLineDp.dp.toPx() * scale
    val r = GemTokens.ringBox * (box?.toPx() ?: size.minDimension) / 2f * scale - line / 2f
    drawCircle(color, r, center, alpha = alpha, style = Stroke(line))
}

/** Liked songs' gem taking a like in: a moment after the like's own gem, it grows a little and settles. */
internal object TakenMotion {
    /** The like's own gem leads; this one follows this much later (ms). */
    const val DELAY_MS = 120L
    /** It grows to this in [GROW_MS], uniformly (the gem never squashes), then settles on the tear spring. */
    const val SCALE = 1.08f
    const val GROW_MS = 120
}

/**
 * Library's Liked songs gem takes in every like given (here, from the notification or another device): a small
 * grow and settle, read in the layer. Nothing on an unlike (its count rolls down) and nothing with less motion.
 */
@Composable
fun Modifier.takesLikes(library: Library): Modifier {
    val reduced = reducedMotion()
    val k = remember { Animatable(1f) }
    LaunchedEffect(library, reduced) {
        if (reduced) return@LaunchedEffect
        library.likeMoments.filter { it.on }.collectLatest {
            kotlinx.coroutines.delay(TakenMotion.DELAY_MS)
            k.animateTo(TakenMotion.SCALE, tween(TakenMotion.GROW_MS, easing = StillTokens.easeOut))
            k.animateTo(1f, StillTokens.tearSpring.spec())
        }
    }
    return graphicsLayer { scaleX = k.value; scaleY = k.value }
}

/** Both the player button and the sheet tile press the stone itself. */
@Composable
internal fun GemPress(play: GemPlay, source: MutableInteractionSource) {
    val reduced = reducedMotion()
    LaunchedEffect(source, play, reduced) {
        if (reduced) return@LaunchedEffect
        source.interactions.collectLatest { i ->
            when (i) {
                is PressInteraction.Press -> play.press.animateTo(GemTokens.pressed, tween(StillTokens.pressInMs, easing = StillTokens.easeOutStrong))
                is PressInteraction.Release, is PressInteraction.Cancel -> play.press.animateTo(1f, tween(GemTokens.releaseMs, easing = StillTokens.easeOvershoot))
            }
        }
    }
}

/**
 * The like as a button (Now Playing's gem): round, its touch light round, the gem squashing under the finger
 * instead of the whole button pressing; its gem plays [play].
 */
@Composable
fun GemButton(liked: Boolean, play: GemPlay, onClick: () -> Unit, color: Color, modifier: Modifier = Modifier, size: Dp = 48.dp, icon: Dp = 26.dp) {
    val source = remember { MutableInteractionSource() }
    GemPress(play, source)
    val description = stringResource(if (liked) R.string.unlike else R.string.like)
    Box(
        modifier.size(size).gemRing(play, color).clip(CircleShape)
            .clickable(source, StillRipple, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { GemGlyph(liked, color, icon, play) }
}

/**
 * A song row's gem (rows carry one only while the song is liked): small and in the text colour, before the
 * options button. Liking the song from its menu, Now Playing or anywhere plays the moment here too.
 */
@Composable
fun RowGem(id: String, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val th = LocalStill.current
    val play = rememberGemPlay(id, ui.library, "row")
    // Only the gem follows the like; the row around it is not recomposed.
    val liked by remember(id, ui.library) { derivedStateOf { ui.library.isLiked(id) } }
    // Unliked, it keeps its shape and gets small to its centre (never back to a dot), then goes.
    val reduced = reducedMotion()
    val stay = remember(id) { Animatable(if (liked) 1f else 0f) }
    var gone by remember(id) { mutableStateOf(!liked) }
    LaunchedEffect(liked, reduced) {
        if (liked) { stay.snapTo(1f); gone = false; return@LaunchedEffect }
        if (!gone) stay.animateTo(0f, if (reduced) tween(GlyphMotion.FADE_MS, easing = StillTokens.easeOut) else tween(GlyphMotion.DISC_CLOSE_MS, easing = StillTokens.easeOut))
        gone = true
    }
    if (gone) return
    val label = stringResource(R.string.liked)
    Box(modifier.size(24.dp, 48.dp).gemRing(play, th.c.text, box = 30.dp).semantics { if (liked) contentDescription = label }, contentAlignment = Alignment.Center) {
        GemGlyph(true, th.c.text, 17.dp, play, Modifier.graphicsLayer {
            val k = stay.value
            if (reduced) alpha = k else { scaleX = k; scaleY = k; alpha = (k * 3f).coerceAtMost(1f) }
        })
    }
}
