package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.util.lerp
import app.still.music.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.exp

// app/app.js sameCover. Library URLs belong to songs, even when they share an album sleeve.
// Deliberately narrower than splitArtists: "with" and "x" stay in the lead credit here.
private val guest = Regex(""",|&| (?:feat|ft)\.? """, RegexOption.IGNORE_CASE)
internal fun samePlayerCover(a: Track, b: Track): Boolean {
    if (a.preview || b.preview) return a.art != null && a.art == b.art
    fun lead(t: Track) = t.artist.split(guest, limit = 2).first().trim().lowercase()
    return a.hasCover && b.hasCover && a.album.isNotBlank() &&
        a.album.trim().lowercase() == b.album.trim().lowercase() && lead(a) == lead(b)
}

/** The pill and Now Playing share one clock outside the cards keyed by song. Only a
 * decoded picture can replace the last one, even after its card leaves the queue. */
@Stable
internal class CoverBlend(private val scope: CoroutineScope, private val reduced: Boolean) {
    private class Layer(
        val song: Track, val image: ImageBitmap, val drawn: Boolean, val direction: Float,
        val same: Boolean, animate: Boolean,
    ) {
        val time = Animatable(if (animate) 0f else StillTokens.sheetEnterMs.toFloat())
    }

    private val outline = Path()
    var corner: () -> Float = { 0f }
    private var layers by mutableStateOf(emptyList<Layer>())
    val showing: String? get() = layers.lastOrNull()?.song?.id
    val same: Boolean get() = layers.lastOrNull()?.same == true

    // A skip may land before the player answers, or after it. Only that destination has
    // already made its entrance, including a swipe in the other half of the player.
    private var slidingTo: String? = null
    fun slideTo(id: String) { slidingTo = id }

    fun show(song: Track, image: ImageBitmap, drawn: Boolean, deck: CoverDeck) {
        val last = layers.lastOrNull()
        if (last?.song?.id == song.id && last.image === image) return
        val slide = slidingTo == song.id
        val changed = last != null && last.song.id != song.id
        if (changed || slide) slidingTo = null
        val same = changed && !drawn && !last.drawn && samePlayerCover(last.song, song)
        val animate = changed && !slide && !reduced && !same
        val backward = animate && deck.around(song.id).second == last.song.id
        val next = Layer(song, image, drawn, if (backward) -1f else 1f, same, animate)
        if (!animate) {
            layers = listOf(next)
            return
        }

        // As in app/change.js, at most two pictures leave at once during rapid skips.
        layers = layers.takeLast(2) + next
        scope.launch {
            val duration = StillTokens.sheetEnterMs
            next.time.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
            val index = layers.indexOf(next)
            if (index > 0) layers = layers.drop(index)
        }
    }

    /** app/change.js coverIn. The new picture settles on Still's critically damped strip
     * spring. The old one holds its opacity for the first 30% of its exit. The player's
     * own scale (pinch, rest, beat and opening) stays on the frame around both. */
    fun draw(scope: DrawScope, deck: CoverDeck, id: String, image: ImageBitmap?, onScreen: Float) = with(scope) {
        // A waiting card can become the centre before composition catches up (CoverDeck.lookInto).
        if (image != null && (deck.topId() != id || slidingTo == id)) {
            drawCover(image, onScreen)
            return@with
        }
        val pictures = layers
        if (pictures.size == 1) {
            drawCover(pictures.first().image, onScreen)
            return@with
        }
        // Each picture keeps the corner of the moving frame, including the circle in the pill.
        val pill = deck.strip
        val radius = if (pill) size.minDimension / 2f else corner()
        outline.rewind()
        outline.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius)))
        for (i in pictures.indices) {
            val layer = pictures[i]
            val incoming = layer.time.value
            val next = pictures.getOrNull(i + 1)
            val outgoing = (next?.time?.value ?: 0f) / StillTokens.sheetEnterMs
            val enter = if (i == 0) 1f else StillTokens.easeOut.transform((incoming / StillTokens.segmentSlideMs).coerceAtMost(1f))
            val leave = StillTokens.ease.transform(((outgoing - 0.3f) / 0.7f).coerceAtLeast(0f))
            val alpha = enter * (1f - leave)
            if (alpha <= 0f) continue
            val w = StillTokens.stripSpring.omega * incoming / 1000f
            val remaining = if (w >= 7.5f) 0f else (1f + w) * exp(-w)
            val sink = StillTokens.ease.transform(outgoing)
            val zoom = lerp(1f - (if (pill) 0.10f else 0.04f) * remaining, if (pill) 0.94f else 0.97f, sink)
            val dx = if (pill) 0f else size.width * 0.03f * (layer.direction * remaining - (next?.direction ?: 0f) * 0.7f * sink)
            withTransform({ translate(dx, 0f); scale(zoom, zoom) }) {
                clipPath(outline) { drawCover(layer.image, onScreen * zoom, alpha) }
            }
        }
    }
}
