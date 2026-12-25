package app.still.music.ui

import app.still.kit.*
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import app.still.music.ArtCovers
import app.still.music.Covers
import app.still.music.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * Settings, "Cover behind the player": Now Playing glows with the playing song's
 * cover, as on the desktop (app.js beatBackdrop, app.css .np-bg). The cover is
 * made small, blurred hard and toned once per song, off the main thread, and the
 * small picture is stretched over the screen: nothing is blurred while drawing,
 * so a still screen costs nothing and a frame draws one to three pictures.
 *
 * The toning is what keeps the words readable: in the dark themes no part of the
 * picture is brighter than the theme's words allow (4.5:1 and a little more for
 * the title, the times and the quieter icons), in light no part darker. Colour
 * stays: a bright cover keeps its hue, only its light is held back, so the screen
 * reads deep rather than grey.
 *
 * Sliding the cover, the song it uncovers glows in a little with the finger; when
 * a song arrives (a slide, a button, the music moving on) its light fades in over
 * the old one from wherever it already was, so the screen never shows black or
 * the old song alone for a frame.
 */

/** The numbers and the pure rules of the backdrop; the pictures are made from plain pixels, so they are tested as such. */
internal object BackdropMath {
    /** The cover is averaged down to this and blurred hard: about the desktop's blur(11px) on its 160 px canvas. */
    const val SMALL = 48
    const val BLUR_SMALL = 3
    const val BLUR_SMALL_PASSES = 3
    /** Then grown to this and blurred once more, so stretching it over a screen shows no crease. */
    const val SIZE = 192
    const val BLUR_SMOOTH = 4
    const val BLUR_SMOOTH_PASSES = 2
    /** Richer than the cover, as the desktop's saturate(1.5): held-back light stays colour, never taupe. */
    const val SATURATE = 1.5f
    /** How much of the cover's light comes through where it is dark (the desktop shows it at .85). */
    const val GAIN = 0.85f
    /** The words must keep this contrast on any part of it (WCAG AA is 4.5:1), with a margin for the crossfade's blend. */
    const val CONTRAST = 4.5f
    const val MARGIN = 0.3f
    /** In Now Playing on the backdrop the quiet words come this far toward the main text colour, so they stay readable on colour. */
    const val MUTED_TOWARD_TEXT = 0.5f
    /** Sliding the cover, the uncovered song's light glows in up to this much with the finger. */
    const val FOLLOW = 0.45f
    /** A new song's light fades in this long: the desktop's backdrop fade (app.css .np-bg i). */
    const val FADE_MS = 1400

    /* Arrival: the light blooms out from behind the cover when the music starts or the player opens. */
    /** How long the bloom takes to reach the edges, on Still's ease. */
    const val BLOOM_MS = 800
    /** Reduced motion: a plain fade, this long. */
    const val BLOOM_REDUCED_MS = 360
    /** Paused, the light rests at this much; playing again it blooms back. Its colour rests too (RestMath: less of it, a little darker). */
    const val DIM = 0.85f
    const val DIM_MS = 700
    /** The bloom starts this big against the cover's side and ends past the screen's far corner. */
    const val BLOOM_FROM = 0.8f
    /** The bloom mask: whole inside this share of its radius, then a soft fall to nothing at the rim. */
    const val BLOOM_CORE = 0.55f

    /* Deep: the player's darker look, made for OLED. */
    /** Richer than Glow. */
    const val DEEP_SATURATE = 1.9f
    /** And this much of Glow's light at most. */
    const val DEEP_LIGHT = 0.8f
    /** The title keeps this contrast on it (WCAG AAA); everything else [CONTRAST]. */
    const val DEEP_TITLE_CONTRAST = 7f
    /** Its light sits in an ellipse round the cover, this wide and tall against the screen, and falls into black outside. */
    const val DEEP_RX = 0.95f
    const val DEEP_RY = 0.56f
    /** Whole inside this share of the ellipse, then the fall. */
    const val DEEP_CORE = 0.22f

    /** Smooth 0..1 between [a] and [b]. */
    fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
    /** The bloom mask's light at [r] (1 = its radius). */
    fun bloomMask(r: Float): Float = 1f - smooth(BLOOM_CORE, 1f, r)
    /** Deep's light at [r] (1 = the ellipse). */
    fun deepMask(r: Float): Float = 1f - smooth(DEEP_CORE, 1f, r)

    /**
     * The player's look for [th] and the chosen [player] light ("", "off", "glow", "deep"): "off", "glow" or
     * "deep". Unchosen it is Glow (the shared Cover light default). Light keeps its own lighter
     * treatment whatever is chosen (Deep there would be a black hole on white).
     */
    fun variant(th: StillTheme, player: String): String = when {
        player == "off" -> "off"
        !th.dark -> "glow"
        player == "glow" || player == "deep" -> player
        // still-ecosystem DESIGN.md, Shared settings: Cover light is Player glow by default, in every theme.
        else -> "glow"
    }

    /** sRGB channel (0..1) to linear light. */
    fun linear(c: Float): Float = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    fun srgb(l: Float): Float = if (l <= 0.0031308f) l * 12.92f else 1.055f * l.pow(1f / 2.4f) - 0.055f
    fun luminance(r: Float, g: Float, b: Float): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b
    fun luminance(c: Color): Float = luminance(linear(c.red), linear(c.green), linear(c.blue))
    fun contrast(a: Float, b: Float): Float = (max(a, b) + 0.05f) / (min(a, b) + 0.05f)

    /** Now Playing's quiet words on the backdrop. */
    fun muted(text: Color, muted: Color): Color = lerp(muted, text, MUTED_TOWARD_TEXT)

    /** Dark themes: the brightest (luminance) any part may be, so all of [words] keep their contrast. */
    fun ceiling(words: List<Color>): Float = words.minOf { (luminance(it) + 0.05f) / (CONTRAST + MARGIN) - 0.05f }.coerceIn(0f, 1f)
    /** Light themes: the darkest any part may be. */
    fun floor(words: List<Color>): Float = words.maxOf { (CONTRAST + MARGIN) * (luminance(it) + 0.05f) - 0.05f }.coerceIn(0f, 1f)

    /** How the pictures are toned for a theme: dark with a ceiling, or light with a floor. */
    data class Look(val dark: Boolean, val limit: Float, val deep: Boolean = false) {
        val key: String get() = (if (dark) "d" else "l") + (limit * 1000).toInt() + (if (deep) "x" else "")
        val saturate: Float get() = if (deep) DEEP_SATURATE else SATURATE
    }

    fun look(th: StillTheme, deep: Boolean = false): Look {
        val words = listOf(th.c.text, muted(th.c.text, th.c.muted))
        if (!th.dark) return Look(false, floor(words))
        if (!deep) return Look(true, ceiling(words))
        // Deep: the title at 7:1 and the rest at 4.5:1 (each with the margin), then darker still.
        val title = (luminance(th.c.text) + 0.05f) / (DEEP_TITLE_CONTRAST + MARGIN) - 0.05f
        return Look(true, (min(title, ceiling(words)) * DEEP_LIGHT).coerceIn(0f, 1f), deep = true)
    }

    /** Dark: a soft shoulder that never quite reaches [limit]; below it the cover's light comes through at [GAIN]. */
    fun toneDark(l: Float, limit: Float): Float = if (limit <= 0f) 0f else limit * (1f - exp(-GAIN * l / limit))

    /**
     * The backdrop's picture from a cover's pixels (ARGB, [w] by [h]): the middle square,
     * averaged down, blurred, grown, blurred again, a little richer, toned for [look].
     * [size] by [size] ARGB pixels, opaque. The page glow (PageGlow.kt) makes its own, smaller and blurred
     * harder, with the other sizes.
     */
    fun picture(
        argb: IntArray, w: Int, h: Int, look: Look,
        small: Int = SMALL, blurSmall: Int = BLUR_SMALL, blurSmallPasses: Int = BLUR_SMALL_PASSES,
        size: Int = SIZE, blurSmooth: Int = BLUR_SMOOTH, blurSmoothPasses: Int = BLUR_SMOOTH_PASSES,
        saturate: Float = look.saturate,
    ): IntArray {
        val n = small
        val r = FloatArray(n * n); val g = FloatArray(n * n); val b = FloatArray(n * n); val count = FloatArray(n * n)
        val side = min(w, h)
        val ox = (w - side) / 2; val oy = (h - side) / 2
        for (y in 0 until side) {
            val row = (y * n / side) * n
            val src = (y + oy) * w + ox
            for (x in 0 until side) {
                val p = argb[src + x]
                val i = row + x * n / side
                // Transparent parts count as black (the cover sits on black).
                val a = (p ushr 24) / 255f
                r[i] += ((p shr 16) and 255) * a; g[i] += ((p shr 8) and 255) * a; b[i] += (p and 255) * a
                count[i] += 1f
            }
        }
        for (i in 0 until n * n) { val c = max(count[i], 1f); r[i] /= c * 255f; g[i] /= c * 255f; b[i] /= c * 255f }
        for (ch in arrayOf(r, g, b)) blur(ch, n, blurSmall, blurSmallPasses)
        val m = size
        val big = arrayOf(grow(r, n, m), grow(g, n, m), grow(b, n, m))
        for (ch in big) blur(ch, m, blurSmooth, blurSmoothPasses)
        val out = IntArray(m * m)
        for (i in 0 until m * m) {
            var lr = linear(big[0][i].coerceIn(0f, 1f)); var lg = linear(big[1][i].coerceIn(0f, 1f)); var lb = linear(big[2][i].coerceIn(0f, 1f))
            // Richer: away from its own grey, then kept in range.
            var l = luminance(lr, lg, lb)
            val sat = saturate
            lr = (l + (lr - l) * sat).coerceIn(0f, 1f); lg = (l + (lg - l) * sat).coerceIn(0f, 1f); lb = (l + (lb - l) * sat).coerceIn(0f, 1f)
            l = luminance(lr, lg, lb)
            if (look.dark) {
                // The light is held under the ceiling; the hue stays (all three channels by the same share).
                val k = if (l > 0f) toneDark(l, look.limit) / l else 0f
                lr *= k; lg *= k; lb *= k
            } else {
                // Light: nothing darker than the floor. A plain white veil would turn a dark cover grey, so half
                // of it is the cover's own hue lifted to the same light (topped up with white where it runs out).
                val f = look.limit
                val to = f + (1f - f) * l
                val vr = f + (1f - f) * lr; val vg = f + (1f - f) * lg; val vb = f + (1f - f) * lb
                var hr = vr; var hg = vg; var hb = vb
                if (l > 0.0005f) {
                    val k = to / l
                    hr = min(lr * k, 1f); hg = min(lg * k, 1f); hb = min(lb * k, 1f)
                    val got = luminance(hr, hg, hb)
                    if (got < to) { val w = (to - got) / (1f - got); hr += (1f - hr) * w; hg += (1f - hg) * w; hb += (1f - hb) * w }
                }
                lr = (vr + hr) / 2f; lg = (vg + hg) / 2f; lb = (vb + hb) / 2f
            }
            // A whisper of dither, so the stretched dark steps never show as bands.
            val d = (dither(i) - 0.5f) / 255f
            out[i] = (255 shl 24) or (byte(srgb(lr) + d) shl 16) or (byte(srgb(lg) + d) shl 8) or byte(srgb(lb) + d)
        }
        return out
    }

    private fun byte(v: Float): Int = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    /** A fixed, even scatter in 0..1 for pixel [i]. */
    private fun dither(i: Int): Float {
        var x = i * -0x61c88647
        x = x xor (x ushr 15); x *= 0x2c1b3c6d; x = x xor (x ushr 12)
        return (x ushr 8) / 16777216f
    }

    /** Box blur of radius [r], [passes] times, along both axes; the edges hold their own colour (no dark rim). */
    fun blur(ch: FloatArray, n: Int, r: Int, passes: Int) {
        val tmp = FloatArray(n)
        val span = 2f * r + 1f
        repeat(passes) {
            for (axis in 0..1) for (line in 0 until n) {
                fun at(k: Int) = if (axis == 0) line * n + k else k * n + line
                var sum = 0f
                for (k in -r..r) sum += ch[at(k.coerceIn(0, n - 1))]
                for (k in 0 until n) {
                    tmp[k] = sum / span
                    sum += ch[at(min(k + r + 1, n - 1))] - ch[at(max(k - r, 0))]
                }
                for (k in 0 until n) ch[at(k)] = tmp[k]
            }
        }
    }

    /** [n] by [n] grown to [m] by [m], bilinear. */
    fun grow(ch: FloatArray, n: Int, m: Int): FloatArray {
        val out = FloatArray(m * m)
        val s = n.toFloat() / m
        for (y in 0 until m) {
            val fy = ((y + 0.5f) * s - 0.5f).coerceIn(0f, n - 1f)
            val y0 = fy.toInt(); val y1 = min(y0 + 1, n - 1); val ty = fy - y0
            for (x in 0 until m) {
                val fx = ((x + 0.5f) * s - 0.5f).coerceIn(0f, n - 1f)
                val x0 = fx.toInt(); val x1 = min(x0 + 1, n - 1); val tx = fx - x0
                val top = ch[y0 * n + x0] * (1 - tx) + ch[y0 * n + x1] * tx
                val bottom = ch[y1 * n + x0] * (1 - tx) + ch[y1 * n + x1] * tx
                out[y * m + x] = top * (1 - ty) + bottom * ty
            }
        }
        return out
    }
}

/**
 * The backdrop pictures, one per song (the latest few), made once from the same cover the
 * deck draws: the one already in memory at the size it is shown, else the song's cover
 * source, else the picture drawn from its sound (ArtCovers).
 */
internal object Backdrops {
    class Entry(val made: String, val image: ImageBitmap?) {
        val shader = image?.let { ImageShader(it) }
        val brush = shader?.let { ShaderBrush(it) }
        // The shader's placement, set only when it changes (a new matrix is a new native shader).
        internal var k = Float.NaN; internal var tx = Float.NaN; internal var ty = Float.NaN
    }

    private val entries = LruCache<String, Entry>(16)
    private val making = HashSet<String>()

    /** Bumped when a picture arrives, so a backdrop waiting for it draws again. */
    var version by mutableIntStateOf(0); private set

    /** The picture for song [id], if made (any look; a new one replaces it when made). */
    fun get(id: String): Entry? = entries.get(id)

    /** What the picture for [t] is made from, for [look]: a new cover or a new look makes it anew. */
    fun made(t: Track, look: BackdropMath.Look): String = (Covers.sourceOf(t) ?: ("art:" + ArtCovers.key(t))) + "|" + look.key

    /** Makes [t]'s picture for [look] unless it is there; [px] is the size the deck shows covers at. */
    suspend fun load(t: Track, look: BackdropMath.Look, px: Int) {
        val made = made(t, look)
        if (entries.get(t.id)?.made == made) return
        val job = "${t.id}|$made"
        if (!synchronized(making) { making.add(job) }) return
        try {
            val cover = cover(t, px)
            val image = cover?.let { c -> withContext(Dispatchers.Default) { make(c, look) } }
            // A song with no picture at all: the plain canvas, so its light still fades away.
            entries.put(t.id, Entry(made, image))
            version++
        } finally { synchronized(making) { making.remove(job) } }
    }

    /** The cover the deck shows for [t] (SongCover's lookup), at the smallest size there is. */
    private suspend fun cover(t: Track, px: Int): ImageBitmap? {
        val key = Covers.keyOf(t)
        Covers.cached(key, 160)?.let { return it }
        Covers.cached(key, px)?.let { return it }
        Covers.sourceOf(t)?.let { s -> Covers.load(key, s, 160)?.let { return it } }
        ArtCovers.cached(t, 160)?.let { return it }
        // Now Playing's own drawn cover, already made at its size: no waiting for the sound space.
        ArtCovers.cached(t, px)?.let { return it }
        if (!ArtCovers.ready()) delay(ArtCovers.patience())
        return ArtCovers.load(t, 160)
    }

    fun make(cover: ImageBitmap, look: BackdropMath.Look): ImageBitmap? = runCatching {
        var bmp = cover.asAndroidBitmap()
        if (bmp.config == Bitmap.Config.HARDWARE) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
        // Large ones are first made smaller natively; averaging every pixel of a full size cover is wasted work.
        if (min(bmp.width, bmp.height) > 400) bmp = Bitmap.createScaledBitmap(bmp, bmp.width * 200 / min(bmp.width, bmp.height), bmp.height * 200 / min(bmp.width, bmp.height), true)
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val out = BackdropMath.picture(px, bmp.width, bmp.height, look)
        Covers.ready(Bitmap.createBitmap(out, BackdropMath.SIZE, BackdropMath.SIZE, Bitmap.Config.ARGB_8888))
    }.onFailure { android.util.Log.w("StillMusic", "backdrop", it) }.getOrNull()

    /** Tests start clean. */
    internal fun clear() { entries.evictAll(); version++ }
}

/** The soft round masks the backdrop is shaped with: made once, stretched where they are drawn. */
internal object BackdropMasks {
    const val N = 128
    val bloom: ImageBitmap by lazy { make(BackdropMath::bloomMask) }
    val deep: ImageBitmap by lazy { make(BackdropMath::deepMask) }
    private fun make(f: (Float) -> Float): ImageBitmap {
        val px = IntArray(N * N)
        val h = N / 2f
        for (y in 0 until N) for (x in 0 until N) {
            val r = kotlin.math.hypot(x + 0.5f - h, y + 0.5f - h) / h
            px[y * N + x] = (byteOf(f(r)) shl 24) or 0xFFFFFF
        }
        return Bitmap.createBitmap(px, N, N, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    private fun byteOf(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
}

/**
 * How the light arrives and rests, apart from which song it is: it blooms out from behind the cover when the
 * music starts (from paused or stopped) and when the player opens while a song plays, dims to [BackdropMath.DIM]
 * on pause and blooms back on play. Pure state, read in drawing; tests drive it straight.
 */
@Stable
internal class BackdropArrival(private val scope: CoroutineScope) {
    /** The light everywhere once a bloom is done: 1 playing, DIM paused. */
    val level = Animatable(1f, visibilityThreshold = 0.002f)
    /** A bloom's progress, 0 to 1 (1: none running). */
    val bloom = Animatable(1f, visibilityThreshold = 0.002f)
    /** What showed everywhere when the bloom began; the rest blooms out over it. */
    var base = 0f; private set
    var reduced = false
    private var open = false
    private var playing = false

    /** The player is [open] (or not) and the music [playing] (or not): what the light does about it. */
    fun state(open: Boolean, playing: Boolean) {
        val was = this.open to this.playing
        this.open = open; this.playing = playing
        if (!open) return
        when {
            !was.first -> bloomTo(0f, if (playing) 1f else BackdropMath.DIM)
            playing && !was.second -> bloomTo(level.value, 1f)
            !playing && was.second -> scope.launch { level.animateTo(BackdropMath.DIM, tween(BackdropMath.DIM_MS, easing = StillTokens.easeOut)) }
        }
    }

    private fun bloomTo(from: Float, to: Float) {
        base = from
        scope.launch { level.snapTo(to) }
        scope.launch {
            bloom.snapTo(0f)
            bloom.animateTo(1f, tween(if (reduced) BackdropMath.BLOOM_REDUCED_MS else BackdropMath.BLOOM_MS, easing = if (reduced) StillTokens.easeOut else StillTokens.ease))
        }
    }

    /** Now, all over: what shows where the bloom has reached (tests and the frame strip). */
    val shownAtEdges: Float get() = if (bloom.value >= 1f) level.value else base
    val blooming: Boolean get() = bloom.value < 1f
}

/**
 * Now Playing's backdrop as it is drawn: the songs' pictures in layers, each new one fading
 * in over the one before; drawn by the player's surface (PlayerLayer). Everything it decides
 * it decides in drawing, from the deck's state of that very frame (CoverDeck.topId).
 */
@Stable
internal class NowBackdrop(private val scope: CoroutineScope) {
    private class Layer(val id: String, start: Float) {
        val alpha = Animatable(start, visibilityThreshold = 0.002f)
    }

    /** Bottom to top; the top one is the song on top of the deck. */
    private val layers = ArrayList<Layer>(4)
    /** What the uncovered songs showed in the last frame drawn: a song that arrives goes on from there. */
    private var beforeId: String? = null
    private var beforeA = 0f
    private var afterId: String? = null
    private var afterA = 0f
    private val matrix = android.graphics.Matrix()
    /** The bloom, the pause dim and the play (BackdropArrival). */
    val arrival = BackdropArrival(scope)

    /** The song whose light shows now, fully (tests). */
    val showing: String? get() = layers.lastOrNull { it.alpha.value >= 1f }?.id
    /** The song whose light is on top, fading in or shown (tests). */
    val arriving: String? get() = layers.lastOrNull()?.id

    private fun arrive(id: String, open: Boolean, same: Boolean) {
        // Not yet seen (the player opening): simply there. Uncovered by a slide: on from how far it glowed.
        val start = when {
            !open || layers.isEmpty() || arrival.reduced || same -> 1f
            id == afterId -> afterA
            id == beforeId -> beforeA
            else -> 0f
        }
        val l = Layer(id, start)
        layers += l
        while (layers.size > 3) layers.removeAt(0)
        if (start < 1f) scope.launch {
            l.alpha.animateTo(1f, tween(BackdropMath.FADE_MS, easing = StillTokens.ease))
        }
    }

    /**
     * Draws the backdrop into the player's surface ([topLeft], [size], corner [radius]) at
     * [alpha], the pictures placed to fill the whole screen ([screen], its top at [screenTop]).
     * [top] is the song on top of the deck, [before] and [after] the ones waiting behind it,
     * uncovered [revealBefore] and [revealAfter] of the way. [cover] is the middle of the big
     * cover and [coverSize] its side, in the full player's own place (the bloom grows from
     * there, Deep's light sits round it); [deep] draws the darker look. [filter]: the pictures' colour
     * (paused, less of it: NowRest), applied as they are painted, so nothing is made anew.
     */
    fun draw(
        scope: DrawScope, top: String?, before: String?, after: String?, revealBefore: Float, revealAfter: Float,
        topLeft: Offset, size: Size, radius: Float, screen: Size, screenTop: Float, alpha: Float, plain: Color,
        cover: Offset = Offset(screen.width / 2f, screen.height / 3f), coverSize: Float = screen.width * 0.8f, deep: Boolean = false,
        filter: ColorFilter? = null, same: Boolean = false,
    ) = with(scope) {
        @Suppress("UNUSED_VARIABLE") val v = Backdrops.version // a picture arriving draws again
        // The last light stays until the current picture is ready. A late picture
        // for an already skipped song must never appear over it.
        if (top != null && top != layers.lastOrNull()?.id && Backdrops.get(top)?.image != null) {
            arrive(top, alpha >= 0.99f, same)
        }
        // Under a layer fully there nothing shows: it is let go.
        var from = 0
        for (i in layers.indices.reversed()) if (layers[i].alpha.value >= 1f) { from = i; break }
        repeat(from) { layers.removeAt(0) }
        // The songs a slide uncovers glow in with the finger.
        val b = if (before != null && before != top && Backdrops.get(before) != null) BackdropMath.FOLLOW * revealBefore else 0f
        val a = if (after != null && after != top && Backdrops.get(after) != null) BackdropMath.FOLLOW * revealAfter else 0f

        val ar = arrival
        val level = ar.level.value
        val k = ar.bloom.value
        val cx = cover.x; val cy = screenTop + cover.y
        val l = topLeft.x; val t = topLeft.y; val r = topLeft.x + size.width; val btm = topLeft.y + size.height
        // Deep falls into true black whatever the theme's canvas.
        if (deep) drawRoundRect(Color.Black, topLeft, size, CornerRadius(radius), alpha = alpha)
        val canvas = drawContext.canvas.nativeCanvas
        val deepLayer = if (deep) canvas.saveLayer(l, t, r, btm, null) else -1
        if (k >= 1f) {
            everything(alpha * level, b, a, before, after, topLeft, size, radius, screen, screenTop, plain, filter)
        } else {
            // What already showed stays; the rest of the light blooms out from behind the cover.
            if (ar.base > 0.001f) everything(alpha * ar.base, b, a, before, after, topLeft, size, radius, screen, screenTop, plain, filter)
            val more = (level - ar.base) * if (ar.reduced) k else min(1f, k * 1.6f)
            if (more > 0.001f) {
                if (ar.reduced) everything(alpha * more, b, a, before, after, topLeft, size, radius, screen, screenTop, plain, filter)
                else {
                    val c = canvas.saveLayer(l, t, r, btm, null)
                    everything(alpha * more, b, a, before, after, topLeft, size, radius, screen, screenTop, plain, filter)
                    // From against the cover's sides to past the screen's farthest corner.
                    val far = max(max(kotlin.math.hypot(cx - l, cy - t), kotlin.math.hypot(r - cx, cy - t)), max(kotlin.math.hypot(cx - l, btm - cy), kotlin.math.hypot(r - cx, btm - cy)))
                    val r0 = coverSize * 0.5f * BackdropMath.BLOOM_FROM / BackdropMath.BLOOM_CORE
                    val rad = r0 + (far / BackdropMath.BLOOM_CORE - r0) * k
                    mask(BackdropMasks.bloom, cx, cy, rad, rad, l, t, r, btm)
                    canvas.restoreToCount(c)
                }
            }
        }
        if (deep) {
            mask(BackdropMasks.deep, cx, cy, screen.width * BackdropMath.DEEP_RX, screen.height * BackdropMath.DEEP_RY, l, t, r, btm)
            canvas.restoreToCount(deepLayer)
        }
        beforeId = before; beforeA = b
        afterId = after; afterA = a
    }

    /** Every layer and the uncovered songs, all at [a]. */
    private fun DrawScope.everything(a: Float, b: Float, af: Float, before: String?, after: String?, topLeft: Offset, size: Size, radius: Float, screen: Size, screenTop: Float, plain: Color, filter: ColorFilter?) {
        for (i in layers.indices) { val l = layers[i]; paint(Backdrops.get(l.id), a * l.alpha.value, topLeft, size, radius, screen, screenTop, plain, filter) }
        if (b > 0f) paint(Backdrops.get(before!!), a * b, topLeft, size, radius, screen, screenTop, plain, filter)
        if (af > 0f) paint(Backdrops.get(after!!), a * af, topLeft, size, radius, screen, screenTop, plain, filter)
    }

    /** Keeps what is drawn only inside the soft [m] centred on [cx], [cy] (radii [rx], [ry]); outside it, within the surface, nothing. */
    private fun DrawScope.mask(m: ImageBitmap, cx: Float, cy: Float, rx: Float, ry: Float, l: Float, t: Float, r: Float, b: Float) {
        val x0 = (cx - rx).toInt(); val y0 = (cy - ry).toInt(); val x1 = (cx + rx).toInt() + 1; val y1 = (cy + ry).toInt() + 1
        drawImage(m, IntOffset.Zero, IntSize(m.width, m.height), IntOffset(x0, y0), IntSize(x1 - x0, y1 - y0), blendMode = BlendMode.DstIn, filterQuality = FilterQuality.Low)
        // Round it, the surface outside the mask's square is let go too.
        if (y0 > t) drawRect(Color.Black, Offset(l, t), Size(r - l, y0 - t), blendMode = BlendMode.Clear)
        if (y1 < b) drawRect(Color.Black, Offset(l, y1.toFloat()), Size(r - l, b - y1), blendMode = BlendMode.Clear)
        val top = max(t, y0.toFloat()); val bottom = min(b, y1.toFloat())
        if (bottom > top) {
            if (x0 > l) drawRect(Color.Black, Offset(l, top), Size(x0 - l, bottom - top), blendMode = BlendMode.Clear)
            if (x1 < r) drawRect(Color.Black, Offset(x1.toFloat(), top), Size(r - x1, bottom - top), blendMode = BlendMode.Clear)
        }
    }

    private fun DrawScope.paint(e: Backdrops.Entry?, a: Float, topLeft: Offset, size: Size, radius: Float, screen: Size, screenTop: Float, plain: Color, filter: ColorFilter?) {
        if (e == null || a <= 0.001f) return
        val brush = e.brush
        val img = e.image
        if (brush == null || img == null) { drawRoundRect(plain, topLeft, size, CornerRadius(radius), alpha = a); return }
        // Scaled to fill the screen, centred; it moves with the surface, never with the finger.
        val k = max(screen.width / img.width, screen.height / img.height)
        val tx = (screen.width - img.width * k) / 2f
        val ty = screenTop + (screen.height - img.height * k) / 2f
        if (k != e.k || tx != e.tx || ty != e.ty) {
            matrix.setScale(k, k)
            matrix.postTranslate(tx, ty)
            e.shader!!.setLocalMatrix(matrix)
            e.k = k; e.tx = tx; e.ty = ty
        }
        drawRoundRect(brush, topLeft, size, CornerRadius(radius), alpha = a.coerceAtMost(1f), colorFilter = filter)
    }
}
