package app.still.music.ui

import app.still.kit.*
import app.still.music.LiveLevels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.pointerInput
import app.still.music.ArtCovers
import app.still.music.listen.Listening
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.still.music.CoverLevels
import app.still.music.Covers
import app.still.music.OnScreen
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import app.still.music.Mirror
import app.still.music.Playlist
import app.still.music.PlaylistArt
import app.still.music.Track
import kotlinx.coroutines.launch
import kotlin.math.max

/* ------------------------------------------------------------------ touch */

/**
 * Cover corners, a touch rounder since December 2026 (the computer's are 7, 9, 12 and 16 px). The highlights
 * around them follow from these (concentric corners, below).
 */
object Corners {
    /** 48 dp covers in song rows and list rows (Recent, search), the sound sheet's 44 dp head. */
    val ROW = 8.dp
    /** The queue's 44 dp and Add to playlist's 42 dp covers (the computer's row covers). */
    val SMALL = 7.dp
    /** The 52 dp cover at the head of a song's or a playlist's menu. */
    val HEAD = 9.dp
    /** Library's 58 dp tiles and playlist covers. */
    val LIBRARY = 12.dp
    /** Covers on shelf cards. */
    val TILE = 12.dp
    /** A collection page's big cover. */
    val BIG = 16.dp
}

/*
 * Concentric corners (December 2026, as on the computer): a highlight that holds a cover is rounded by the
 * cover's radius plus the gap between the cover's edge and the highlight's, so the two curves run parallel. The gap
 * is the one on the cover's side (the computer's library rows take their 8 px there, too); where the sides differed
 * a lot, the inset moved so the gap is even (only the highlight moves, never the content). ConcentricTest has the
 * numbers of every surface.
 */
/**
 * A full-width row's press and lift (SongRow; NavRow with a 48 dp cover): 8 dp in from the sides, 2 dp from top
 * and bottom; the 48 dp cover (16 dp in) leaves 8 dp, so its 8 dp corners plus 8.
 */
val RowPress = StillPress(8.dp, 2.dp, Corners.ROW + 8.dp)
/** Library's rows (NavRow's default): the 58 dp tile's corners plus the same 8 dp gap. */
val LibraryPress = StillPress(8.dp, 2.dp, Corners.LIBRARY + 8.dp)
/** The queue's rows (60 dp, the 44 dp cover 20 dp in): 14 dp in, so the gap is 6 dp all round. */
val QueuePress = StillPress(14.dp, 2.dp, Corners.SMALL + 6.dp)
/** Add to playlist's rows (60 dp, the 42 dp cover 20 dp in): 13 dp in, so the gap is 7 dp all round. */
val PickerPress = StillPress(13.dp, 2.dp, Corners.SMALL + 7.dp)
/** A pill row (Archive and Delete song under Now Playing's menu tiles): [MenuPress]'s inset, the ends half circles. */
val MenuPillPress = StillPress(8.dp, 2.dp, 27.dp)


/**
 * A row held to be moved (the queue, Library's playlists): it only gets brighter, the press light grown a little
 * stronger in [RowPress]'s shape, so the press and the lift are one look (December 2026: the grey slot with
 * its edge and shadow did not fit). No slot, no edge, no shadow.
 */
object RowLift {
    /** The text colour at this much, where a press has StillPress.ALPHA (10 %). */
    const val LIGHT = 0.16f
    val shape: Shape = pressShape(RowPress)
    private val path = Path()
    private var pathFor = Size.Unspecified
    private var pathDensity = 0f
    private var pathPress: StillPress? = null

    /** Lit in [press]'s shape: the row's own press (the queue's, Library's), so press and lift stay one look. */
    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, light: Color, l: Float, press: StillPress = RowPress) = with(scope) {
        if (pathFor != size || pathDensity != density || pathPress != press) { path.reset(); path.addRoundRect(press.rect(size.width, size.height, density)); pathFor = size; pathDensity = density; pathPress = press }
        drawPath(path, light, alpha = LIGHT * l.coerceIn(0f, 1f))
    }
}

/* ------------------------------------------------------------------ glyphs */

/**
 * A see-through colour on a glyph that is both filled and stroked would paint where the two overlap twice: a
 * darker rim that reads as an outline, not a solid glyph. Such a glyph is drawn solid and faded as a whole.
 */
private fun glyphFade(color: Color, overlaps: Boolean) = if (overlaps && color.alpha < 1f) color.alpha else 1f
private fun Modifier.faded(alpha: Float) = if (alpha < 1f) graphicsLayer { this.alpha = alpha } else this

/** Play's halves (optically centred: the box sits right of centre) and pause's bars, corner for corner (app.css .pp). */
internal val PLAY_QUADS = listOf(
    listOf(7.6f to 5.2f, 13.1f to 8.7f, 13.1f to 15.3f, 7.6f to 18.8f),
    listOf(13.1f to 8.7f, 18.6f to 12f, 18.6f to 12f, 13.1f to 15.3f),
)
internal val PAUSE_QUADS = listOf(
    listOf(6.6f to 5.4f, 10.2f to 5.4f, 10.2f to 18.6f, 6.6f to 18.6f),
    listOf(13.8f to 5.4f, 17.4f to 5.4f, 17.4f to 18.6f, 13.8f to 18.6f),
)

/**
 * The play and pause glyph at [k] (0 play, 1 pause), filling this DrawScope's width: the two halves of the
 * rounded triangle ([PLAY_QUADS]), each a quad whose corners travel to a bar's ([PAUSE_QUADS]) (DESIGN.md, Play
 * and pause; app.css .pp). Now Playing's play button draws it too (NowTransport.kt).
 */
fun DrawScope.playPause(k: Float, color: Color) {
    val u = size.width / 24f
    for (h in 0..1) {
        val p = Path()
        for (i in 0..3) {
            val x = lerp(PLAY_QUADS[h][i].first, PAUSE_QUADS[h][i].first, k) * u
            val y = lerp(PLAY_QUADS[h][i].second, PAUSE_QUADS[h][i].second, k) * u
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        drawPath(p, color, style = Fill)
        drawPath(p, color, style = Stroke(1.6f * u, join = StrokeJoin.Round))
    }
}

/**
 * The playing song shows it on itself: three bars that move while it plays
 * and rest while it is paused. Never a status dot.
 *
 * Paused, they always rest as three equal low dots, 78 % down, as on the computer: also right after
 * the app starts, before anything played, and never a loop stopped midway (December 2026: that
 * read as frozen). Pausing glides them down into the dots; their clock runs only while they play or
 * settle. Bars that can be seen keep moving while the song plays; the pages under the open player
 * are not drawn at all (App.kt), so only what it covers rests. Moved in drawing only, never per frame
 * composition.
 */
@Composable
fun PlayingBars(playing: Boolean, color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val phase = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val still = remember { Animatable(if (playing) 0f else 1f) }
    LaunchedEffect(playing) { still.animateTo(if (playing) 0f else 1f, tween(260, easing = StillTokens.easeOut)) }
    LaunchedEffect(playing) {
        var last = -1L
        while (playing || still.value < 1f) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { t ->
            if (last >= 0) phase.floatValue = BarsMath.advance(phase.floatValue, t - last)
            last = t
        }
    }
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val bar = (w / 5f).coerceAtLeast(1.5f)
        val gap = (w - 3 * bar) / 2f
        for (i in 0..2) {
            val h = this.size.height * BarsMath.height(i, phase.floatValue, still.value)
            drawRoundRect(color, Offset(i * (bar + gap), this.size.height - h), Size(bar, h), CornerRadius(bar / 2f))
        }
    }
}

/**
 * The five centred bars from the desktop's mark. At rest the logo stays whole. A pack's logo (contracts/images.json,
 * logo) lies in its place, in the mark's own box and colour, as on the computer.
 */
@Composable
fun StillMark(playing: Boolean, color: Color, modifier: Modifier = Modifier, height: Dp = 25.dp, here: Boolean = true) {
    val packs = LocalPacks.current
    val logo = remember(packs, packs?.version) { packs?.engine?.image("logo") }
    if (logo != null) {
        PackPicture(logo, color, modifier.size(height * (MARK_W / MARK_H), height), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        return
    }
    val live = LiveLevels.markLive && !reducedMotion() && (!here || LiveLevels.decks > 0)
    val frame = if (live) rememberLiveFrame(playing, here) else null
    Canvas(modifier.size(height * (MARK_W / MARK_H), height)) {
        frame?.value
        for (i in 0..4) drawMarkBar(i, color, if (frame != null) LiveLevels.mark(i) else 1f)
    }
}

/** Bar [i] of the mark at [s] of its own height, about the middle line. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMarkBar(i: Int, color: Color, s: Float) {
    val u = size.height / MARK_H
    MarkSeen.scales[i] = s
    val h = MARK_BARS[i] * u * s
    drawRoundRect(color, Offset(i * 6.5f * u, (size.height - h) / 2f), Size(4f * u, h), CornerRadius(2f * u, 2f * u * s))
}

/** The mark's drawing: 30 by 22, five 4 wide bars 6.5 apart, all centred on its middle line. */
private const val MARK_W = 30f
private const val MARK_H = 22f
private val MARK_BARS = floatArrayOf(8f, 16f, 22f, 16f, 8f)

/** What the last mark drew: each bar's height as a share of the logo's (1 is the logo itself), for tests. */
internal object MarkSeen { val scales = FloatArray(5) { -1f } }

/** The playing bars' shapes: how tall each bar is, as a share of the box. */
internal object BarsMath {
    /** One loop, as before: 1.1 s. */
    const val LOOP_NS = 1_100_000_000L
    /** At rest every bar is this share of the box: the computer's 78 % down (app.css `.eq`), three equal low dots. */
    const val REST = 0.22f

    /**
     * The clock wraps after 100 loops, where every bar's wave (1, 1.31 and 1.62 turns a loop) is back
     * exactly where it began, so no bar ever jumps (wrapping after one loop made two of them jump).
     */
    const val WRAP = 100f

    fun advance(phase: Float, ns: Long): Float = (phase + ns.toFloat() / LOOP_NS) % WRAP

    /** Bar [i] at [phase] of its loop, [still] of the way to rest (1 paused). */
    fun height(i: Int, phase: Float, still: Float): Float {
        val wave = 0.5f + 0.5f * kotlin.math.sin(((phase + i * 0.29f) * 2f * Math.PI).toFloat() * (1f + i * 0.31f))
        return lerp(0.25f + 0.75f * wave, REST, still)
    }
}

/* ------------------------------------------------------------------ covers */

/** A picture from Covers at the size it is drawn; nothing until it is there. */
@Composable
fun rememberCover(key: String, source: String?, size: Dp): ImageBitmap? = rememberCoverState(key, source, size).image

/**
 * A cover on its way: the picture once it is there, whether it is still coming, whether it came
 * from memory (shown at once) or arrived (faded in), and the key it is kept under ([OnScreen]).
 */
class CoverState(val image: ImageBitmap?, val waiting: Boolean, val arrived: Boolean, val key: String? = null)

/** One cover at two keys: the same place (id, or playlist), whichever of home's drawings (`~at`, Covers.keyOf) and size. */
private fun sameCover(a: String?, b: String) = a?.substringBeforeLast('@')?.substringBefore('~') == b.substringBeforeLast('@').substringBefore('~')

@Composable
fun rememberCoverState(key: String, source: String?, size: Dp): CoverState {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val stored = Mirror.stored // a stored copy arriving brings its cover
    val mem = Covers.memoryKey(key, px)
    val state by produceState(Covers.cached(key, px).let { CoverState(it, it == null && source != null, false, mem) }, key, source, px, stored) {
        val now = Covers.cached(key, px)
        if (now != null) { value = CoverState(now, false, false, mem); return@produceState }
        // A picture already showing stays until its replacement is there (a new address for the same
        // cover, home gone away): never back to a skeleton, never a drawn stand-in for a frame.
        val had = value.image.takeIf { sameCover(value.key, mem) }
        if (source == null) { value = CoverState(had, false, false, mem); return@produceState }
        value = CoverState(had, had == null, false, mem)
        val got = Covers.load(key, source, px)
        value = CoverState(got ?: had, false, got != null && had == null, mem)
    }
    // Another cover than the one remembered (the place shows a new song): never the old picture for a frame.
    if (!sameCover(state.key, mem)) return Covers.cached(key, px)?.let { CoverState(it, false, false, mem) } ?: CoverState(null, source != null, false, mem)
    return state
}

/** A song's picture drawn from its sound; waiting until the sound space is worked out, so the first picture is the final one. */
@Composable
fun rememberSoundArt(t: Track, size: Dp): CoverState {
    val px = with(LocalDensity.current) { size.roundToPx() }
    @Suppress("UNUSED_VARIABLE") val heard = Listening.version // new vectors or words: a new key, a new picture
    val ready = ArtCovers.ready()
    val key = ArtCovers.key(t)
    val mem = ArtCovers.memoryKey(t, px)
    val state by produceState(ArtCovers.cached(t, px)?.let { CoverState(it, false, false, mem) } ?: CoverState(null, true, false, mem), key, px, ready) {
        // Until the sound space is worked out, wait a moment (a new key or readiness restarts this); then draw with what is known.
        if (!ready) kotlinx.coroutines.delay(ArtCovers.patience())
        ArtCovers.cached(t, px)?.let { value = CoverState(it, false, false, mem); return@produceState }
        // The song's earlier drawing stays until the new one is there.
        val had = value.image.takeIf { value.key?.substringBefore('|') == mem.substringBefore('|') }
        value = CoverState(had, had == null, false, mem)
        val drawn = ArtCovers.load(t, px)
        value = CoverState(drawn ?: had, false, drawn != null && had == null, mem)
    }
    if (state.key?.substringBefore('|') != mem.substringBefore('|')) return ArtCovers.cached(t, px)?.let { CoverState(it, false, false, mem) } ?: CoverState(null, true, false, mem)
    return state
}

/**
 * A cover's picture filling the place (cropped to it, round its centre), drawn from the level of
 * it that suits its size on screen ([scale]: how much the place is scaled beyond its layout), so
 * a big picture drawn small stays smooth and is still the same picture (CoverLevels, Covers.kt).
 */
fun DrawScope.drawCover(image: ImageBitmap, scale: Float = 1f, alpha: Float = 1f) {
    val pic = CoverLevels.pick(image, size.minDimension * scale)
    val k = max(size.width / pic.width, size.height / pic.height)
    val sw = (size.width / k).roundToInt().coerceIn(1, pic.width)
    val sh = (size.height / k).roundToInt().coerceIn(1, pic.height)
    drawImage(pic, IntOffset((pic.width - sw) / 2, (pic.height - sh) / 2), IntSize(sw, sh), IntOffset.Zero,
        IntSize(kotlin.math.ceil(size.width).toInt(), kotlin.math.ceil(size.height).toInt()), alpha = alpha, filterQuality = FilterQuality.Medium)
}

/**
 * A song's cover; while it is still coming, a skeleton of its shape; without
 * artwork, a picture drawn from the song's own sound (ArtCovers, as on the
 * desktop); should drawing fail, its waveform or first letter. A cover that
 * arrives where nothing was fades in over the skeleton; one that replaces a
 * picture of the same cover simply is there.
 *
 * [picture]: the size the picture is made at, when it is not the place's own.
 * The mini player's pill shows Now Playing's very picture (made at its size and
 * drawn smaller), so the cover that flies between the two is one picture from
 * the first frame to the last. [onScreen]: how much the place is scaled on
 * screen (Now Playing's cover on its way into the pill), read while drawing.
 */
@Composable
internal fun SongCover(
    t: Track?, size: Dp, modifier: Modifier = Modifier, radius: Dp = 7.dp, shape: Shape = rounded(radius),
    picture: Dp = size, onScreen: (() -> Float)? = null, deck: CoverDeck? = null, current: Boolean = false,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val th = LocalStill.current
    val source = t?.let { Covers.sourceOf(it) }
    val art = t?.let { rememberCoverState(Covers.keyOf(it), source, picture) }
    // No artwork: the picture drawn from the song's own sound (ArtCovers), held by a skeleton while it is drawn.
    // While home's drawing of it comes, the phone's own (the same picture) stays rather than a skeleton.
    // A pack's default cover (contracts/images.json, cover) stands in for the one drawn from the sound, as on the computer.
    val packs = LocalPacks.current
    val packCover = remember(packs, packs?.version) { packs?.engine?.resolved?.images?.containsKey("cover") == true }
    val packed = packCover && t != null && art != null && art.image == null && !art.waiting
    val drawnHere = !packed && t != null && art != null && art.image == null &&
        (!art.waiting || ArtCovers.cached(t, with(LocalDensity.current) { picture.roundToPx() }) != null)
    val cover = if (drawnHere) rememberSoundArt(t, picture) else art
    val image = cover?.image
    // While it shows, the picture is held: another place showing this cover gets this very one (OnScreen).
    val held = cover?.key
    if (image != null && held != null) DisposableEffect(held, image) {
        OnScreen.hold(held, image)
        onDispose { OnScreen.release(held, image) }
    }
    // The top card passes on only real pictures. A cold neighbour also borrows the
    // last picture during a slide, so a late decode never reveals a skeleton.
    val blend = deck?.blend
    if (blend != null && current && t != null && image != null) {
        SideEffect { blend.show(t, image, drawnHere, deck) }
    }
    // A pack's cover is drawn as itself: the player's last picture (drawn from the sound before the pack came) never stays.
    val usePlayer = !packed && blend != null && t != null && (image != null || blend.showing != null)
    // In a collection page's header a tap shows it big (CoverViewer.kt), from the biggest picture there is.
    val viewable = Modifier.viewableCover(if (shape == CircleShape) size / 2 else th.corner(radius), { cover?.image }, t?.takeIf { !drawnHere }?.let { s -> { Covers.full(Covers.keyOf(s), Covers.sourceOf(s)) } })
    Box(modifier.size(size).then(viewable).clip(shape).then(if (!usePlayer && cover?.waiting == true) Modifier.skeleton(RectangleShape) else Modifier.background(th.c.text.copy(alpha = 0.07f))),
        contentAlignment = Alignment.Center) {
        if (usePlayer) {
            Spacer(Modifier.fillMaxSize().drawBehind {
                blend.draw(this, deck, t.id, image, onScreen?.invoke() ?: 1f)
            })
        } else if (image != null) {
            val shown = remember(image) { Animatable(if (cover.arrived) 0f else 1f) }
            LaunchedEffect(image) { shown.animateTo(1f, tween(220, easing = StillTokens.easeOut)) }
            Spacer(Modifier.fillMaxSize().drawBehind { drawCover(image, onScreen?.invoke() ?: 1f, shown.value) })
        } else if (packed) {
            StillCover(Modifier.fillMaxSize()) {}
        } else if (cover?.waiting == true) {
            // The skeleton itself (the modifier above) holds the place.
        } else if (t?.peaks?.isNotEmpty() == true) {
            Waveform(t.peaks!!, th.c.text.copy(alpha = 0.55f), Modifier.fillMaxSize())
        } else {
            InkLetter((t?.title ?: "").trim().take(1).uppercase(), style = ThemeType.heading.copy(color = th.c.muted, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight(600)))
        }
        overlay()
    }
}

@Composable
fun Waveform(peaks: FloatArray, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val bars = 12
        val pad = size.width * 0.16f
        val w = (size.width - 2 * pad) / (bars * 1.6f - 0.6f)
        val top = peaks.maxOrNull()?.takeIf { it > 0f } ?: 1f
        for (i in 0 until bars) {
            val from = (i * peaks.size / bars)
            val to = ((i + 1) * peaks.size / bars).coerceAtLeast(from + 1)
            val v = (from until to.coerceAtMost(peaks.size)).maxOfOrNull { peaks[it] } ?: 0f
            val h = (size.height - 2 * pad) * (0.12f + 0.88f * (v / top))
            drawRoundRect(color, Offset(pad + i * w * 1.6f, (size.height - h) / 2f), Size(w, h), CornerRadius(w / 2f))
        }
    }
}

/** A list's cover: four different covers in a square, or one, or a glyph. */
@Composable
fun CollageCover(tracks: List<Track>, size: Dp, modifier: Modifier = Modifier, radius: Dp = 7.dp, glyph: StillGlyph = StillGlyph.Songs) {
    CoverTiles(remember(tracks) { PageGlows.mosaic(tracks) }, size, modifier, radius, glyph)
}

@Composable
private fun CoverTiles(withArt: List<Track>, size: Dp, modifier: Modifier, radius: Dp, glyph: StillGlyph) {
    when {
        withArt.size >= 4 -> Box(modifier.size(size).clip(rounded(radius))) {
            val half = size / 2
            withArt.forEachIndexed { i, t ->
                // Seen big, only the corner it shares with the cover starts round (top left, top right, bottom right, bottom left).
                val look = List(4) { c -> if (c == listOf(0, 1, 3, 2)[i]) radius else 0.dp }
                key(t.id) {
                    CompositionLocalProvider(LocalViewLook provides look) {
                        SongCover(t, half, Modifier.align(if (i == 0) Alignment.TopStart else if (i == 1) Alignment.TopEnd else if (i == 2) Alignment.BottomStart else Alignment.BottomEnd), radius = 0.dp)
                    }
                }
            }
        }
        withArt.isNotEmpty() -> SongCover(withArt.first(), size, modifier, radius)
        else -> GlyphTile(glyph, size, modifier, radius)
    }
}

/** The visible tiles hold their decoded bitmaps in OnScreen. Reuse those immediately, and
 * if a move brings a cold fifth picture into the square, keep the old square until it loads. */
@Composable
private fun playlistTiles(id: String, tracks: List<Track>, size: Dp): List<Track> {
    val wanted = remember(tracks) { PageGlows.mosaic(tracks) }
    val shown = remember(id) { mutableStateOf(wanted) }
    if (shown.value == wanted) return wanted
    val tile = if (wanted.size == 4) size / 2 else size
    var waiting = false
    for (t in wanted) key(t.id) {
        val art = rememberCoverState(Covers.keyOf(t), Covers.sourceOf(t), tile)
        if (art.waiting) waiting = true
    }
    if (waiting) return shown.value
    SideEffect { shown.value = wanted }
    return wanted
}

/**
 * A playlist's cover: its own picture when home keeps one (shown over the mosaic as it arrives,
 * kept on disk for offline), else the mosaic of its songs (CollageCover).
 */
@Composable
fun PlaylistCover(pl: Playlist, tracks: List<Track>, size: Dp, modifier: Modifier = Modifier, radius: Dp = 7.dp, glyph: StillGlyph = StillGlyph.Songs) {
    val source = PlaylistArt.source(pl)
    val own = if (source != null) rememberCoverState(PlaylistArt.key(pl), source, size) else null
    Box(modifier.size(size)) {
        val image = own?.image
        // Under its own picture the mosaic is not what a tap shows big.
        CompositionLocalProvider(LocalCoverView provides LocalCoverView.current?.takeIf { image == null }) {
            CoverTiles(playlistTiles(pl.id, tracks, size), size, Modifier, radius, glyph)
        }
        if (image != null) {
            val shown = remember(image) { Animatable(if (own.arrived) 0f else 1f) }
            LaunchedEffect(image) { shown.animateTo(1f, tween(220, easing = StillTokens.easeOut)) }
            androidx.compose.foundation.Image(image, null, Modifier.fillMaxSize().viewableCover(radius, { own.image }, { app.still.music.Covers.full(PlaylistArt.key(pl), source) })
                .clip(rounded(radius)).graphicsLayer { alpha = shown.value }, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        }
    }
}

/** A quiet tile with a glyph: Liked songs, All songs, Albums. */
@Composable
fun GlyphTile(glyph: StillGlyph, size: Dp, modifier: Modifier = Modifier, radius: Dp = 7.dp, fill: Color? = null, tint: Color? = null,
    /** Around the glyph alone (Liked songs' gem taking a like in). */
    glyphModifier: Modifier = Modifier) {
    val th = LocalStill.current
    Box(modifier.size(size).clip(rounded(radius)).background(fill ?: th.c.text.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        TileGlyph(glyph, tint ?: th.c.text, size * glyphShare(glyph), glyphModifier)
    }
}

private val tileParsed = HashMap<StillGlyph, Path>()

/**
 * A shared icon (StillIcons.kt, its own path and fill) drawn with the tile's stroke ([tileStroke]), as the computer's
 * covers draw it (app.css `.cover.icon .ic`). The shared StillIcon has no stroke of its own to pass, so only the
 * stroke width is the tile's; the glyph is the shared one.
 */
@Composable
private fun TileGlyph(glyph: StillGlyph, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val stroke = tileStroke(glyph)
    val fade = glyphFade(color, glyph.fill && stroke > 0f)
    val ink = if (fade < 1f) color.copy(alpha = 1f) else color
    Spacer(
        modifier.size(size).faded(fade).drawWithCache {
            val u = this.size.width / 24f
            val p = Path().apply {
                addPath(tileParsed.getOrPut(glyph) { PathParser().parsePathString(glyph.path).toPath() })
                transform(androidx.compose.ui.graphics.Matrix().apply { scale(u, u) })
            }
            val line = Stroke(stroke * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                if (glyph.fill) drawPath(p, ink, style = Fill)
                if (stroke > 0f) drawPath(p, ink, style = line)
            }
        },
    )
}

/**
 * How much of a [GlyphTile] its glyph takes: 50 %, the Liked songs gem 52 % (December 2026, as on the
 * computer: the solid stone read small; 42 % before). Its round-joined stroke keeps the stone's corners soft.
 */
internal fun glyphShare(glyph: StillGlyph) = if (glyph == StillGlyph.GemFilled) 0.52f else 0.50f

/** A tile glyph's stroke, as the computer's (app.css `.cover.icon .ic`): 1.7, the Liked songs gem 1.2; the question mark keeps its own 3. */
internal fun tileStroke(glyph: StillGlyph) = when (glyph) {
    StillGlyph.GemFilled -> 1.2f
    StillGlyph.Missing -> glyph.stroke
    else -> 1.7f
}

/* ------------------------------------------------------------------ buttons */

/** A round icon button: clipped round so its touch light is round, presses to 0.93. */
@Composable
fun IconButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp, enabled: Boolean = true, press: StillPress = StillRipple,
    /** The glyph travels briefly this way per press, then returns even while held (back left, the save arrow down). */
    nudgeX: Dp = 0.dp, nudgeY: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(size).pressable(source, StillTokens.pressScale).clip(CircleShape)
            .clickable(source, press, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (nudgeX == 0.dp && nudgeY == 0.dp) content()
        else Box(Modifier.pressNudge(source, nudgeX, nudgeY), contentAlignment = Alignment.Center, content = content)
    }
}

/**
 * Keeps when the finger last lifted here (uptime ms, MotionEvent's clock), seen before the click itself
 * fires, so a press can tell how long it waited for a busy main thread.
 */
fun Modifier.tapTime(into: LongArray): Modifier = pointerInput(into) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            e.changes.forEach { if (!it.pressed && it.previousPressed) into[0] = it.uptimeMillis }
        }
    }
}

fun Color.mix(other: Color, k: Float) = lerp(this, other, k)
