package app.still.music.ui

import app.still.kit.*
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.nativeCanvas
import app.still.music.ArtCovers
import app.still.music.Covers
import app.still.music.Playlist
import app.still.music.PlaylistArt
import app.still.music.Sound
import app.still.music.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * Settings, Cover light, Pages: a playlist's, album's, artist's or mix's page is lit by its header's art the way
 * Now Playing is lit by its cover (NowBackdrop.kt), so the two are one light: the art zoomed as far, blurred until
 * only its light is left, toned by the same rules (BackdropMath.picture: Deep's darker, richer light where the player
 * is Deep, so OLED by default), in Deep's shape, an ellipse round the cover that falls on a long eased curve into the
 * canvas and runs on softly behind the first songs.
 *
 * It is one mood (GlowStyle.Mood): a mosaic's first cover leads, and the light's colours are drawn toward that
 * cover's strongest one at their own lightness, so blurring never makes brown and four covers never a rainbow.
 *
 * It is drawn in the page's ground, under the page (TabStack), as one scene with the pages beside it: swiping
 * between pages, the light trails its page and fades with it, with no edge at the seam ([drawPageGround]). A page
 * sliding in over another in its own stack still carries its light alone, so it never lights the one under it; it
 * runs on under the status bar (the page's own cover there, Screens.kt). It scrolls with the
 * header. The picture is made once per page and look, off the main thread, small, and stretched when drawn, so
 * nothing is blurred while drawing and a still page costs nothing. A fine noise is laid into it so its long dark
 * fall never shows bands.
 */

/**
 * Which light a page gets: an internal choice, not a setting. Mood is Still Music's; the others stay for comparing
 * (PageGlowShotsTest) and were judged against it in December 2026, with a colour mesh and a slow drift (DESIGN.md).
 */
internal enum class GlowStyle {
    /** All of the header's art as it sits (a mosaic's four covers two by two), zoomed over the page: a mosaic blurs into a rainbow. */
    Deep,
    /** One cover leads (a mosaic's first, unless it is grey), as it is: two hues in one cover still blur into brown. */
    Lead,
    /** Lead, its colours drawn toward its strongest one at the same light: one mood, never the brown of two hues blurred together. */
    Mood,
}

/** The glow's numbers and its pure rules, on plain pixels and plain numbers so they are tested as such. */
internal object GlowMath {
    /** The art is drawn into this many pixels a side (four covers two by two) before the picture is made. */
    const val SHEET = 48
    /** Then averaged down to this and blurred hard: about Now Playing's blur at the size it is drawn. */
    const val SMALL = 32
    const val BLUR_SMALL = 3
    const val BLUR_SMALL_PASSES = 3
    /** Then grown to this and blurred once more, so stretching it over a page shows no crease. */
    const val SIZE = 96
    const val BLUR_SMOOTH = 3
    const val BLUR_SMOOTH_PASSES = 2
    /** The picture's side against the page's width, centred on the header's cover: zoomed in as far as Now Playing's. */
    const val ZOOM = 2.2f

    /**
     * Its shape, Now Playing Deep's: an ellipse round the cover's middle, whole inside [CORE] of it, then a long eased
     * fall (smoothstep, to the power [FALL]: more black below). [RX] page widths to each side, so at the page's sides
     * it is still well lit and the page's edge is its only edge; [UP_DP] up; down to [TAIL_DP] under the header's bottom.
     */
    const val RX = 1.1f
    const val UP_DP = 380f
    const val TAIL_DP = 260f
    const val CORE = 0.22f
    const val FALL = 1.6f

    /** Light theme: the glow at this much (app.css --glow-k). */
    const val LIGHT_K = 0.45f
    /** Grey, black or white art glows this much, neutral and faint; colourful art fully. */
    const val NEUTRAL = 0.5f
    /** It rises this long (app.css transition: --glow-a 900ms ease-out); reduced motion 200 ms. */
    const val RISE_MS = 900
    const val RISE_REDUCED_MS = 200

    /** Mood: how far each colour is drawn toward the art's strongest one. */
    const val MOOD = 0.7f

    /** The noise: this many pixels a side, tiled, at most this many steps of 255 either way. */
    const val NOISE = 64

    fun smooth(a: Float, b: Float, x: Float): Float = BackdropMath.smooth(a, b, x)

    /** The light at [r] (1 = the ellipse's rim). */
    fun fall(r: Float): Float = (1f - smooth(CORE, 1f, r)).pow(FALL)

    /** The light at [u] across the page (0 its left side, 1 its right), [dy] dp below the cover's middle, the songs starting [rows] dp below it. */
    fun mask(u: Float, dy: Float, rows: Float): Float {
        val x = (u - 0.5f) / RX
        val y = dy / if (dy < 0f) UP_DP else rows + TAIL_DP
        return fall(kotlin.math.sqrt(x * x + y * y))
    }

    /** The mask's picture: a quarter of the ellipse is enough, it is mirrored when drawn; [n] a side, white with the light as alpha. */
    fun maskPixels(n: Int): IntArray = IntArray(n * n) { i ->
        val x = (i % n + 0.5f) / n; val y = (i / n + 0.5f) / n
        ((fall(kotlin.math.sqrt(x * x + y * y)) * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
    }

    /** Toned as Now Playing's backdrop for [th] and the player's light [player]: Deep's darker light where the player is Deep. */
    fun look(th: StillTheme, player: String): BackdropMath.Look =
        if (!th.dark) BackdropMath.look(th) else BackdropMath.look(th, deep = BackdropMath.variant(th, player) == "deep")

    /**
     * How much of the light may show under the songs' quiet lines (the theme's muted colour, which the header's
     * words do not use on the light: they take Now Playing's), so they keep 4.5:1 on its brightest part with Now
     * Playing's margin; in light, half.
     */
    fun hold(th: StillTheme, look: BackdropMath.Look): Float {
        if (!look.dark || look.limit <= 0f) return 0.5f
        val quiet = BackdropMath.ceiling(listOf(th.c.muted))
        return (BackdropMath.srgb(quiet) / BackdropMath.srgb(look.limit)).coerceIn(0f, 1f)
    }

    /** Up to four covers' pixels ([sides] square each) in one [SHEET] square: one fills it, four sit two by two (as the mosaic). */
    fun sheet(covers: List<IntArray>, sides: List<Int>): IntArray {
        val n = SHEET
        val out = IntArray(n * n)
        val per = if (covers.size >= 4) 2 else 1
        val cell = n / per
        for (i in 0 until min(covers.size, per * per)) {
            val src = covers[i]; val s = sides[i]
            val ox = (i % per) * cell; val oy = (i / per) * cell
            for (y in 0 until cell) for (x in 0 until cell) out[(oy + y) * n + ox + x] = src[(y * s / cell) * s + x * s / cell]
        }
        return out
    }

    /** The glow's picture from a [sheet]: [SIZE] by [SIZE] ARGB pixels, opaque, toned for [look]. */
    fun picture(sheet: IntArray, look: BackdropMath.Look): IntArray =
        BackdropMath.picture(sheet, SHEET, SHEET, look, SMALL, BLUR_SMALL, BLUR_SMALL_PASSES, SIZE, BLUR_SMOOTH, BLUR_SMOOTH_PASSES)

    /** How colourful [px] is: its mean chroma (0 grey, 1 pure colour everywhere). */
    fun chroma(px: IntArray): Float {
        var sum = 0f
        for (p in px) {
            val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
            sum += (max(r, max(g, b)) - min(r, min(g, b))) / 255f
        }
        return sum / max(px.size, 1)
    }

    /** How much the art glows: [NEUTRAL] for grey, black or white art, 1 for colourful art. */
    fun strength(sheet: IntArray): Float = NEUTRAL + (1f - NEUTRAL) * smooth(0.04f, 0.16f, chroma(sheet))

    /** Which of [covers] leads: the first (the list's own first art), unless it is nearly grey and another has colour. */
    fun lead(covers: List<IntArray>): Int {
        if (covers.size <= 1) return 0
        val c = covers.map { chroma(it) }
        val best = c.indices.maxBy { c[it] }
        return if (c[0] < 0.08f && c[best] > 2f * c[0]) best else 0
    }

    /** A colour of the art and how much of it there is (its share among those picked). */
    class Swatch(val r: Float, val g: Float, val b: Float, val weight: Float)

    /**
     * Up to [k] of [px]'s own colours: by hue, each pixel counting as much as it is colourful and bright, dark and
     * grey ones not at all; neighbouring hues (40 degrees) count as one. The strongest first.
     */
    fun palette(px: IntArray, k: Int = 1): List<Swatch> {
        val bins = 18
        val w = FloatArray(bins); val sr = FloatArray(bins); val sg = FloatArray(bins); val sb = FloatArray(bins)
        for (p in px) {
            val r = ((p shr 16) and 255) / 255f; val g = ((p shr 8) and 255) / 255f; val b = (p and 255) / 255f
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val c = hi - lo
            if (hi < 0.2f || c < 0.18f) continue
            val hue = ((atan2(1.7320508f * (g - b), 2f * r - g - b) / (2f * PI.toFloat()) + 1f) % 1f)
            val i = (hue * bins).toInt().coerceIn(0, bins - 1)
            val wt = c * hi
            w[i] += wt; sr[i] += r * wt; sg[i] += g * wt; sb[i] += b * wt
        }
        val total = w.sum()
        if (total <= 0f) return emptyList()
        val left = w.copyOf()
        val out = ArrayList<Swatch>()
        while (out.size < k) {
            val i = left.indices.maxBy { j -> left[j] + 0.5f * (left[(j + bins - 1) % bins] + left[(j + 1) % bins]) }
            val around = listOf((i + bins - 1) % bins, i, (i + 1) % bins)
            val wt = around.sumOf { left[it].toDouble() }.toFloat()
            if (wt <= 0f || (out.isNotEmpty() && wt < 0.08f * total)) break
            val ww = around.sumOf { w[it].toDouble() }.toFloat()
            out += Swatch(around.sumOf { sr[it].toDouble() }.toFloat() / ww, around.sumOf { sg[it].toDouble() }.toFloat() / ww, around.sumOf { sb[it].toDouble() }.toFloat() / ww, wt / total)
            for (d in -2..2) left[(i + d + bins) % bins] = 0f
        }
        return out
    }

    private fun byte(v: Float): Int = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    /**
     * Mood: [pic]'s colours ([SIZE] square, toned) drawn [MOOD] of the way toward [lead]'s colour made as rich as the
     * picture ([saturate]) and as light as each pixel, so the light keeps its shape and level and takes one hue.
     */
    fun mood(pic: IntArray, lead: Swatch, saturate: Float): IntArray {
        val (wr, wg, wb) = warm(lead.r, lead.g, lead.b)
        var lr = BackdropMath.linear(wr); var lg = BackdropMath.linear(wg); var lb = BackdropMath.linear(wb)
        val l0 = BackdropMath.luminance(lr, lg, lb)
        lr = (l0 + (lr - l0) * saturate).coerceIn(0f, 1f); lg = (l0 + (lg - l0) * saturate).coerceIn(0f, 1f); lb = (l0 + (lb - l0) * saturate).coerceIn(0f, 1f)
        val ll = max(BackdropMath.luminance(lr, lg, lb), 1e-4f)
        return IntArray(pic.size) { i ->
            val p = pic[i]
            val r = BackdropMath.linear(((p shr 16) and 255) / 255f); val g = BackdropMath.linear(((p shr 8) and 255) / 255f); val b = BackdropMath.linear((p and 255) / 255f)
            val l = BackdropMath.luminance(r, g, b)
            val k = l / ll
            val tr = min(lr * k, 1f); val tg = min(lg * k, 1f); val tb = min(lb * k, 1f)
            fun ch(a: Float, t: Float) = byte(BackdropMath.srgb(a + (t - a) * MOOD))
            (255 shl 24) or (ch(r, tr) shl 16) or (ch(g, tg) shl 8) or ch(b, tb)
        }
    }

    /** Yellow darkened is olive: a yellow ([YELLOW_FROM] to [YELLOW_TO] degrees) leans toward amber, as gold does in shade. */
    const val YELLOW_FROM = 38f
    const val YELLOW_TO = 78f
    const val AMBER = 0.85f

    fun warm(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val c = hi - lo
        if (c <= 0.0001f) return Triple(r, g, b)
        var h = 60f * when (hi) { r -> ((g - b) / c).mod(6f); g -> (b - r) / c + 2f; else -> (r - g) / c + 4f }
        if (h !in YELLOW_FROM..YELLOW_TO) return Triple(r, g, b)
        // Most at a pure yellow, nothing at either end of the range, so no hue ever jumps.
        h -= AMBER * (h - YELLOW_FROM) * (1f - smooth(YELLOW_TO - 18f, YELLOW_TO, h))
        // Back from hue, chroma and value (lo stays).
        val x = c * (1f - kotlin.math.abs((h / 60f).mod(2f) - 1f))
        val (r1, g1, b1) = when ((h / 60f).toInt()) { 0 -> Triple(c, x, 0f); else -> Triple(x, c, 0f) }
        return Triple(r1 + lo, g1 + lo, b1 + lo)
    }

    /** The noise's tile: white or black at 0 to 2 steps of 255, laid over the light only where it is (SrcAtop). */
    fun noise(): IntArray {
        val px = IntArray(NOISE * NOISE)
        var x = 0x2545F491
        for (i in px.indices) {
            x = x xor (x shl 13); x = x xor (x ushr 17); x = x xor (x shl 5)
            val v = (x ushr 8) and 0xFF
            val a = v % 3
            px[i] = (a shl 24) or (if (v >= 128) 0xFFFFFF else 0)
        }
        return px
    }
}

/** The pictures, one per page art, look and style (the latest pages), and how much each glows. */
internal object PageGlows {
    class Entry(val image: ImageBitmap?, val strength: Float)
    private val entries = LruCache<String, Entry>(96)
    private val making = HashSet<String>()
    /** Bumped when a picture arrives, so the page waiting for it draws. */
    var version by mutableIntStateOf(0); private set
    /** The light pages get (an internal choice; tests and the comparison shots set it). */
    var style = GlowStyle.Mood

    val mask: ImageBitmap by lazy { Bitmap.createBitmap(GlowMath.maskPixels(MASK), MASK, MASK, Bitmap.Config.ARGB_8888).asImageBitmap() }
    private const val MASK = 256
    val noise: ImageBitmap by lazy { Bitmap.createBitmap(GlowMath.noise(), GlowMath.NOISE, GlowMath.NOISE, Bitmap.Config.ARGB_8888).asImageBitmap() }

    fun known(key: String) = entries.get(key) != null
    fun get(key: String): Entry? = entries.get(key)

    /** Makes [key]'s picture for [look] from the header's [pictures], unless it is there. */
    suspend fun load(key: String, look: BackdropMath.Look, style: GlowStyle, pictures: suspend () -> List<ImageBitmap>) {
        if (known(key) || !synchronized(making) { making.add(key) }) return
        try {
            val pics = pictures()
            val entry = withContext(Dispatchers.Default) {
                runCatching { make(pics, look, style) }.onFailure { android.util.Log.w("StillMusic", "page glow", it) }.getOrNull()
            } ?: Entry(null, 0f)
            entries.put(key, entry)
            version++
        } finally { synchronized(making) { making.remove(key) } }
    }

    fun make(pics: List<ImageBitmap>, look: BackdropMath.Look, style: GlowStyle): Entry? {
        val shown = if (pics.size >= 4) pics.take(4) else pics.take(1)
        if (shown.isEmpty()) return null
        val n = GlowMath.SHEET
        val cells = shown.map { small(it, n) }
        val all = if (cells.size == 4) GlowMath.sheet(cells, cells.map { n }) else cells[0]
        val out = when (style) {
            GlowStyle.Deep -> GlowMath.picture(all, look)
            GlowStyle.Lead -> GlowMath.picture(cells[GlowMath.lead(cells)], look)
            GlowStyle.Mood -> {
                val lead = cells[GlowMath.lead(cells)]
                val pic = GlowMath.picture(lead, look)
                GlowMath.palette(lead).firstOrNull()?.let { GlowMath.mood(pic, it, look.saturate) } ?: pic
            }
        }
        val lit = if (style == GlowStyle.Deep) all else cells[GlowMath.lead(cells)]
        return Entry(Covers.ready(Bitmap.createBitmap(out, GlowMath.SIZE, GlowMath.SIZE, Bitmap.Config.ARGB_8888)), GlowMath.strength(lit))
    }

    private fun small(img: ImageBitmap, n: Int): IntArray {
        var bmp = img.asAndroidBitmap()
        if (bmp.config == Bitmap.Config.HARDWARE) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
        val s = Bitmap.createScaledBitmap(bmp, n, n, true)
        val px = IntArray(n * n)
        s.getPixels(px, 0, n, 0, 0, n, n)
        return px
    }

    /** Tests start clean. */
    internal fun clear() { entries.evictAll(); version++ }

    /** The covers a page shows in its header: the playlist's own picture, else up to four of its songs' covers (the mosaic), else the first. */
    fun keyOf(tracks: List<Track>, playlist: Playlist? = null): String? {
        playlist?.let { pl -> PlaylistArt.source(pl)?.let { return "pl:" + PlaylistArt.key(pl) } }
        val shown = mosaic(tracks)
        return if (shown.isEmpty()) null else "t:" + shown.joinToString(",") { it.id }
    }

    fun mosaic(tracks: List<Track>): List<Track> {
        val withArt = tracks.asSequence().filter { it.hasCover || app.still.music.Mirror.coverFile(it.id) != null }
            .distinctBy { it.album.ifBlank { it.id } }.take(4).toList()
        return if (withArt.size >= 4) withArt else listOfNotNull(withArt.firstOrNull() ?: tracks.firstOrNull())
    }

    suspend fun pictures(tracks: List<Track>, playlist: Playlist?): List<ImageBitmap> {
        playlist?.let { pl -> PlaylistArt.source(pl)?.let { src -> Covers.load(PlaylistArt.key(pl), src, 160)?.let { return listOf(it) } } }
        // The mosaic's four, in its order, or none of them: three would fill the wrong corners.
        val covers = mosaic(tracks).map { coverOf(it) }
        return if (covers.size >= 4 && covers.any { it == null }) listOfNotNull(covers.firstOrNull { it != null }) else covers.filterNotNull()
    }

    private suspend fun coverOf(t: Track): ImageBitmap? {
        Covers.cached(Covers.keyOf(t), 160)?.let { return it }
        Covers.sourceOf(t)?.let { s -> Covers.load(Covers.keyOf(t), s, 160)?.let { return it } }
        ArtCovers.cached(t, 160)?.let { return it }
        return ArtCovers.load(t, 160)
    }
}

/**
 * Where a page's header is, for its light: the list's [state], the header's top when not scrolled ([pad] px under
 * the page's top), its cover's middle [cover] px under that, and its own height (set as it is measured).
 */
@Stable
class PageHead(private val state: LazyListState, pad: Float, cover: Float) {
    var height by mutableIntStateOf(0)
    /** Set anew as the window changes (a phone turned): the light follows without making a new head. */
    var pad by androidx.compose.runtime.mutableFloatStateOf(pad)
    var cover by androidx.compose.runtime.mutableFloatStateOf(cover)
    /** The cover's middle across the page, px from its left; below 0 the page's middle (the header centred). */
    var coverX by androidx.compose.runtime.mutableFloatStateOf(-1f)

    /** The header's top now, px under the page's top (scrolled away: past it by the rows above the first one shown, each as tall as that one). */
    fun top(): Float {
        val first = state.firstVisibleItemIndex
        val off = state.firstVisibleItemScrollOffset
        if (first == 0) return pad - off
        val row = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
        return pad - height - (first - 1) * row - off
    }
}

/** Whether a page with this art is lit at all (Cover light, Pages), so its header's words take the lit colours from the start. */
fun pageLit(tracks: List<Track>?, playlist: Playlist?): Boolean =
    tracks != null && Sound.pageLight != "off" && (PageGlows.keyOf(tracks, playlist) != null)

/**
 * A page's light once its picture is made: the header's art as [PageGlows.style] makes it, placed on the header's
 * cover ([head]) and scrolling with it, rising from nothing. Drawn in the page's ground under everything on it, and
 * in the grounds of the pages beside it while they share the screen, and again in the page's own cover under the
 * status bar (Screens.kt CollectionPage), all from the page's top.
 */
@Stable
class PageLight internal constructor(private val img: ImageBitmap, private val strength: Float, private val head: PageHead, private val rise: Animatable<Float, *>) {
    private val shader = ImageShader(img, TileMode.Clamp, TileMode.Clamp)
    private val picture = ShaderBrush(shader)
    private val noise = ShaderBrush(ImageShader(PageGlows.noise, TileMode.Repeated, TileMode.Repeated))
    private var w = -1f
    private var headHeight = -1
    private var headX = -2f
    private var end = 0f
    private var up = 0
    private var rx = 0
    private var cx = 0

    /** Placed for a page [width] wide and the header as tall as it is now (once each, not every frame). */
    private fun prepare(width: Float, dp: Float) {
        if (width == w && head.height == headHeight && head.coverX == headX) return
        w = width; headHeight = head.height; headX = head.coverX
        // The songs start where the header ends; the light is gone a tail further down.
        end = ((head.height - head.cover) / dp + GlowMath.TAIL_DP) * dp
        up = (GlowMath.UP_DP * dp).toInt()
        rx = (GlowMath.RX * w).toInt()
        // Centred on the cover: the page's middle, or (a wide window's header beside its songs) the cover's own.
        val mid = if (head.coverX >= 0f) head.coverX else w / 2f
        cx = mid.toInt()
        // The picture, zoomed over the page and centred on the cover (y = 0 is the cover's middle below).
        val side = GlowMath.ZOOM * w
        shader.setLocalMatrix(android.graphics.Matrix().apply { setScale(side / img.width, side / img.height); postTranslate(mid - side / 2f, -side / 2f) })
    }

    /**
     * Draws it into [scope], whose top is the page's top, down to [limit] px at most, moved [dx] px across and at [k]
     * of its light (the pager's scene, [drawPageGround]); [paint] composites it (the second of two lights adds).
     */
    fun draw(scope: DrawScope, limit: Float, dx: Float = 0f, k: Float = 1f, paint: android.graphics.Paint? = null) = with(scope) {
        val a = rise.value * strength * k
        if (a <= 0.001f || head.height == 0) return@with
        prepare(size.width, density)
        val cy = head.top() + head.cover
        val bottom = min(limit, cy + end.toInt())
        if (bottom <= 0f) return@with
        // Across, the ellipse's own width within what is drawn into: past its rim no picture is left unmasked.
        val x0 = max((cx - rx).toFloat(), -dx)
        val x1 = min((cx + rx).toFloat(), size.width - dx)
        if (x1 <= x0) return@with
        val m = PageGlows.mask
        clipRect(0f, 0f, size.width, limit) {
          translate(dx, 0f) {
            val canvas = drawContext.canvas.nativeCanvas
            val c = canvas.saveLayer(x0, 0f, x1, bottom, paint)
            translate(0f, cy) {
                val at = Offset(x0, -cy); val sz = Size(x1 - x0, bottom)
                drawRect(picture, at, sz, alpha = a)
                // The ellipse: its quarter mirrored into the four round the cover's middle, stretched to its radii.
                for (q in 0 until 4) {
                    val lower = q >= 2
                    scale(if (q % 2 == 0) 1f else -1f, if (lower) 1f else -1f, Offset(cx.toFloat(), 0f)) {
                        drawImage(m, IntOffset.Zero, IntSize(m.width, m.height), IntOffset(cx, 0), IntSize(rx, if (lower) end.toInt() else up), blendMode = BlendMode.DstIn, filterQuality = FilterQuality.Low)
                    }
                }
                // Above the ellipse nothing, and nothing below it either: the mask ends on a whole pixel, the layer
                // may end a fraction later, and that sliver of unmasked picture showed as a line under the songs.
                if (cy > up) drawRect(Color.Black, at, Size(x1 - x0, cy - up), blendMode = BlendMode.Clear)
                val maskEnd = end.toInt().toFloat()
                drawRect(Color.Black, Offset(x0, maskEnd - 0.5f), Size(x1 - x0, bottom - cy - maskEnd + 2f), blendMode = BlendMode.Clear)
                // A step of 255 up or down here and there, only where the light is: no bands in its long fall.
                drawRect(noise, at, sz, blendMode = BlendMode.SrcAtop)
            }
            canvas.restoreToCount(c)
          }
        }
    }
}

/** The page's light for the header's art ([tracks]' covers, or [playlist]'s own picture), placed by [head]; none while it is off or being made. */
@Composable
fun rememberPageLight(tracks: List<Track>?, playlist: Playlist?, head: PageHead): PageLight? {
    if (tracks == null || Sound.pageLight == "off") return null
    val page = remember(tracks, playlist) { PageGlows.keyOf(tracks, playlist) } ?: return null
    val th = LocalStill.current
    val ui = LocalUi.current
    val player = Sound.playerLight
    val style = PageGlows.style
    val look = remember(th, player) { GlowMath.look(th, player) }
    val key = page + "|" + look.key + "|" + style.name
    LaunchedEffect(key) { PageGlows.load(key, look, style) { PageGlows.pictures(tracks, playlist) } }
    @Suppress("UNUSED_VARIABLE") val v = PageGlows.version
    // A reordered mosaic changes the light's key. Keep the current light until its replacement
    // is ready, without replaying the entrance from a black canvas.
    val owner = playlist?.id ?: page
    val previous = remember(owner, look.key, style) { mutableStateOf<PageGlows.Entry?>(null) }
    val ready = PageGlows.get(key)
    if (ready != null) SideEffect { previous.value = ready }
    val glow = ready ?: previous.value ?: return null
    val img = glow.image ?: return null
    val rise = remember(owner) { Animatable(0f) }
    LaunchedEffect(owner, img) { rise.animateTo(1f, tween(if (ui.reduced) GlowMath.RISE_REDUCED_MS else GlowMath.RISE_MS, easing = StillTokens.easeOut)) }
    val strength = glow.strength * if (th.dark) 1f else GlowMath.LIGHT_K
    return remember(img, head, strength) { PageLight(img, strength, head, rise) }
}

/*
 * The pages' light as one scene (December 2026: swiping between pages, a playlist's light stopped in a hard
 * line at the page's edge, two pictures sliding side by side). Every page's ground (TabStack's canvas behind each
 * route, and the covers under the status bar) draws the canvas and then the same light, placed by the pager in the
 * window, not in the page: each page's light at as much as that page is on screen, drifting [PageScene.PARALLAX] as
 * fast as its page, so it trails the page, fades as it leaves and two lit pages cross-fade. Both pages at a seam
 * draw the same pixels there, so the seam is gone; a page sliding in over another in its own stack still carries
 * its light on its own (it lies over the other, as a sheet does). Read in drawing only: a swipe recomposes nothing.
 */

/** Which page and which of its routes a screen is drawn in (TabStack gives each its own), so its light is found by the others. */
@androidx.compose.runtime.Immutable
class LightSlot(val page: Page, val route: Route) {
    val key: String = keyOf(page, route)
    companion object { fun keyOf(page: Page, route: Route) = page.name + "/" + route.key }
}

val LocalLightSlot = androidx.compose.runtime.staticCompositionLocalOf<LightSlot?> { null }

internal object PageScene {
    /** A page's light moves this much as fast as its page: it trails the page and drifts, never slides with its edge. */
    const val PARALLAX = 0.4f
}

/** The lit pages now, by [LightSlot.key]: put by the pages as their light is made, read by every ground as it draws. */
@Stable
class PageLights {
    private val lit = androidx.compose.runtime.mutableStateMapOf<String, PageLight>()
    operator fun get(key: String): PageLight? = lit[key]
    fun put(key: String, light: PageLight) { lit[key] = light }
    fun drop(key: String, light: PageLight) { if (lit[key] === light) lit.remove(key) }
}

/** Puts [light] into the scene for the screen's slot while it is there (nothing outside a page's stack: it draws its own). */
@Composable
fun ShowPageLight(light: PageLight?) {
    val slot = LocalLightSlot.current ?: return
    val ui = LocalUi.current
    androidx.compose.runtime.DisposableEffect(slot.key, light) {
        if (light != null) ui.lights.put(slot.key, light)
        onDispose { if (light != null) ui.lights.drop(slot.key, light) }
    }
}

private val plus = android.graphics.Paint().apply { blendMode = android.graphics.BlendMode.PLUS }

/**
 * A page's ground for [slot]: the [canvas], then the scene's light as it falls here now, down to [limit]. Outside a
 * stack (no slot) the page's [own] light alone, as before.
 */
fun DrawScope.drawPageGround(ui: Ui, slot: LightSlot?, canvas: Color, own: PageLight? = null, limit: Float = size.height) {
    drawRect(canvas)
    if (slot == null) { own?.draw(this, limit); return }
    val mine = ui.lights[slot.key]
    val pages = ui.pages
    val k = pages.indexOf(slot.page)
    if (k < 0) { mine?.draw(this, limit); return }
    // Where the pager is: between page j and j + 1, f of the way.
    val pos = ui.tabs.currentPage + ui.tabs.currentPageOffsetFraction
    val j = kotlin.math.floor(pos).toInt()
    val f = pos - j
    fun lightOf(i: Int): PageLight? =
        if (i == k) mine else pages.getOrNull(i)?.let { p -> ui.stacks[p]?.lastOrNull()?.let { ui.lights[LightSlot.keyOf(p, it)] } }
    // Page i's light sits PARALLAX of the way to where its page is, seen from this page.
    fun dx(i: Int) = ((i - pos) * PageScene.PARALLAX - (k - pos)) * size.width
    val a = if (f < 0.999f) lightOf(j) else null
    val b = if (f > 0.001f) lightOf(j + 1) else null
    if (a != null && b != null) {
        // Two lights cross-fade: added in a layer of their own, then laid on the canvas as one.
        val c = drawContext.canvas.nativeCanvas.saveLayer(0f, 0f, size.width, limit, null)
        a.draw(this, limit, dx(j), 1f - f)
        b.draw(this, limit, dx(j + 1), f, plus)
        drawContext.canvas.nativeCanvas.restoreToCount(c)
    } else {
        a?.draw(this, limit, dx(j), 1f - f)
        b?.draw(this, limit, dx(j + 1), f)
    }
}

/** A route's ground in its stack: the canvas and the scene's light, drawn in a layer of its own under the page, which is a layer too. */
fun Modifier.pageGround(ui: Ui, slot: LightSlot, canvas: Color): Modifier =
    drawBehind { drawPageGround(ui, slot, canvas) }.graphicsLayer { }
