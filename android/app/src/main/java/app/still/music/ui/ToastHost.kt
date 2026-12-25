package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.zIndex
import app.still.music.R
import app.still.music.Toast
import app.still.music.ToastMark
import app.still.music.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The toast's sizes and motion: the kit's toast (app.still.kit.ToastLook) and what only a song's toast has (still-ecosystem DESIGN.md, Menus and sheets: toasts are true pills, as wide as what
 * they say). Every toast is a true pill: half circle ends, at the bottom centre, as wide as its words (never wider
 * than the pill under it). A toast about a song is the mini player's height with its cover 8 dp in, round, so the
 * cover and Undo are concentric with the pill's ends. Any other toast is 44 dp, Undo a quiet pill 5 dp in.
 */
internal object ToastLook {
    val plainHeight = app.still.kit.ToastLook.height
    val songHeight = 56.dp
    val cover = 40.dp
    val inset = 8.dp
    /** The cover's corners: round, concentric with the pill's end ([songHeight] / 2 less [inset]). */
    val coverRadius = 20.dp
    /** A song's pill: half its height. */
    val songRadius = 28.dp
    /** The words' inset at an end without a button; the plain toast's Undo is 34 dp tall and 5 dp in. */
    val wordsInset = app.still.kit.ToastLook.wordsInset
    val actionInset = app.still.kit.ToastLook.actionInset
    val actionHeight = app.still.kit.ToastLook.actionHeight
    /** Undo's fill: the text at 9 % over the pill (.st-toast-action). */
    const val ACTION_FILL = app.still.kit.ToastLook.ACTION_FILL
    val badge = 20.dp
    /** The ring of the toast's own surface round the badge, cutting it from the cover. */
    val badgeRing = 2.dp
    /** How far below its place it starts, behind the mini player, and the scale it grows from. */
    val rise = app.still.kit.ToastLook.rise
    const val FROM_SCALE = app.still.kit.ToastLook.FROM_SCALE
    /** How far it sinks as it leaves, and how much it shrinks. */
    val sink = app.still.kit.ToastLook.sink
    const val LEAVE_SCALE = app.still.kit.ToastLook.LEAVE_SCALE
    /** How far the words slide when one toast becomes the next. */
    val slide = 10.dp
    /** The cover drops in this long after the toast starts to rise, from this far up and this small. */
    const val COVER_DELAY_MS = 60L
    val coverDrop = 6.dp
    const val COVER_FROM = 0.82f
    /** The glyph pops on the cover's corner this long after the cover starts (280 ms after the toast, as on the desktop), then nods. */
    const val BADGE_DELAY_MS = 220L
    const val NOD_DELAY_MS = 60L
    const val NOD_MS = 300
    /** A cover flying from its row: how long, and how high its arc rises over the straight line. */
    const val FLIGHT_MS = 420
    val arc = 56.dp
    /** Swiped sideways past this share of its width, or flicked faster than AWAY_DPS that way: gone. */
    const val AWAY_SIDE = app.still.kit.ToastLook.AWAY_SIDE
    /** Pulled down past this, or flicked down: gone. */
    val awayDown = app.still.kit.ToastLook.awayDown
    const val AWAY_DPS = app.still.kit.ToastLook.AWAY_DPS
    /** Pulled up, it gives only this much of the finger (it has nowhere to go). */
    const val UP_GIVE = app.still.kit.ToastLook.UP_GIVE
    /** The toast's surface, for tests. */
    const val TAG = app.still.kit.ToastLook.TAG
}

/**
 * Everything that moves in the toast. Values are read while drawing, placing and measuring, never in
 * composition, so the motion never recomposes: only a new toast (or its end) does.
 */
@Stable
internal class ToastMotion(private val scope: CoroutineScope) {
    var reduced = false
    var density = 1f
    /** The toast showing and, while it turns into it, the one before. */
    var cur by mutableStateOf<Toast?>(null); private set
    var prev by mutableStateOf<Toast?>(null); private set
    /** The toast whose cover is on its way from its row (the cover in the toast waits for it). */
    var flying by mutableStateOf<Toast?>(null); private set

    /** 0 below its place, 1 in place (a spring, a hint past it). */
    val rise = Animatable(0f)
    val fade = Animatable(0f)
    /** 0 here, 1 sunk and faded. */
    val leave = Animatable(0f)
    /** 1: [cur] in full; from 0, [prev] turning into [cur]. */
    val morph = Animatable(1f)
    val cover = Animatable(1f)
    val badge = Animatable(1f)
    val nod = Animatable(1f)
    val flight = Animatable(1f)
    /** Where the finger has it (px). */
    var dx by mutableFloatStateOf(0f)
    var dy by mutableFloatStateOf(0f)
    /** Swiped away: -1 or 1 sideways, 2 down, with the finger's speed (px/s). */
    private var away = 0
    private var awayV = 0f
    private var out = false
    private var release: Job? = null

    /** Heights and widths (px): when the change began, and shown now (written while measuring). */
    var fromH = 0f
    var shownH = 0f
    var fromW = 0f
    var shownW = 0f
    var width = 0f
    var host: LayoutCoordinates? = null
    var toastAt: LayoutCoordinates? = null

    /** Where the toast is drawn, from its place: (x, y, scale), about its bottom middle. */
    fun ty(): Float {
        val down = if (dy < 0f) dy * ToastLook.UP_GIVE else dy
        return if (reduced) down else (1f - rise.value) * ToastLook.rise.value * density + leave.value * ToastLook.sink.value * density + down
    }
    fun scale(): Float = if (reduced) 1f else lerp(ToastLook.FROM_SCALE, 1f, rise.value) * lerp(1f, ToastLook.LEAVE_SCALE, leave.value)
    fun alpha(): Float {
        val side = if (width > 0f) (abs(dx) / width).coerceIn(0f, 1f) else 0f
        val down = (max(dy, 0f) / (ToastLook.songHeight.value * density * 1.6f)).coerceIn(0f, 1f)
        return fade.value * (1f - leave.value) * (1f - side * 0.85f) * (1f - down * 0.85f)
    }

    /** A toast came ([t]) or went (null). Runs in the host's effect: a newer one cancels it where it stands. */
    suspend fun take(t: Toast?) = coroutineScope {
        if (t == null) { if (cur != null) goAway(); return@coroutineScope }
        val playlist = t.playlist != null
        val entry = if (playlist) tween<Float>(StillTokens.peekEnterMs, easing = StillTokens.easeOutStrong) else StillTokens.pointerSpring.spec()
        val opacity = tween<Float>(StillTokens.menuMs, easing = if (playlist) StillTokens.easeOutStrong else StillTokens.easeOut)
        val fresh = cur == null || out
        if (fresh) {
            if (cur == null || away != 0) {
                rise.snapTo(0f); fade.snapTo(0f); leave.snapTo(0f); dx = 0f; dy = 0f
            }
            out = false; away = 0
            prev = null; cur = t; morph.snapTo(1f)
            if (reduced) rise.snapTo(1f) else launch { rise.animateTo(1f, entry) }
            launch { fade.animateTo(1f, opacity) }
            launch { leave.animateTo(0f, if (reduced) tween(StillTokens.menuMs) else StillTokens.roomSpring.spec()) }
        } else {
            // One toast turns into the next where it is: the words cross and slide, the height follows.
            fromH = shownH
            fromW = shownW
            prev = cur; cur = t
            morph.snapTo(0f)
            launch { morph.animateTo(1f, if (reduced) tween(StillTokens.menuMs) else StillTokens.stripSpring.spec()) }
            launch { if (!reduced) rise.animateTo(1f, entry) else rise.snapTo(1f) }
            launch { fade.animateTo(1f, opacity) }
            if (!Toasts.held) back(0f, 0f)
        }
        if (t.song != null || t.playlist != null) songIn(t)
    }

    /** The cover drops in (or lands from its row) and its glyph pops on the corner and nods. */
    private suspend fun songIn(t: Toast) = coroutineScope {
        cover.snapTo(0f); badge.snapTo(0f); nod.snapTo(0f)
        if (reduced) {
            nod.snapTo(1f)
            launch { cover.animateTo(1f, tween(StillTokens.menuMs)) }
            launch { badge.animateTo(1f, tween(StillTokens.menuMs)) }
            return@coroutineScope
        }
        // A frame first, so the toast has its place to fly to.
        if (t.from != null) withFrameNanos { }
        if (t.from != null && host?.isAttached == true && toastAt?.isAttached == true) {
            try {
                flying = t
                flight.snapTo(0f)
                flight.animateTo(1f, tween(ToastLook.FLIGHT_MS, easing = StillTokens.easeDrawer))
                cover.snapTo(1f)
            } finally { flying = null }
            if (cover.value < 1f) cover.snapTo(1f)
        } else {
            delay(ToastLook.COVER_DELAY_MS)
            launch { cover.animateTo(1f, StillTokens.dropSpring.spec()) }
            delay(ToastLook.BADGE_DELAY_MS)
        }
        launch { badge.animateTo(1f, StillTokens.tearSpring.spec()) }
        delay(ToastLook.NOD_DELAY_MS)
        nod.animateTo(1f, tween(ToastLook.NOD_MS, easing = FastOutSlowInEasing))
    }

    /** It leaves: sinking and fading, or on along the way it was swiped. */
    private suspend fun goAway() = coroutineScope {
        out = true
        release?.cancel()
        val d = density
        when {
            away == 2 -> {
                launch { animate(dy, dy + ToastLook.songHeight.value * d * 1.6f, awayV, StillTokens.roomSpring.spec()) { v, _ -> dy = v } }
                fade.animateTo(0f, tween(StillTokens.sheetExitMs, easing = StillTokens.easeOut))
            }
            away != 0 -> {
                launch { animate(dx, away * width * 1.1f, awayV, StillTokens.roomSpring.spec()) { v, _ -> dx = v } }
                fade.animateTo(0f, tween(StillTokens.sheetExitMs, easing = StillTokens.easeOut))
            }
            else -> leave.animateTo(1f, tween(StillTokens.sheetExitMs, easing = if (cur?.playlist != null) StillTokens.easeOutStrong else StillTokens.easeInOut))
        }
        cur = null; prev = null; flying = null; out = false; away = 0; dx = 0f; dy = 0f
        rise.snapTo(0f); fade.snapTo(0f); leave.snapTo(0f); morph.snapTo(1f)
    }

    /** A finger lands: what was springing back stops under it. */
    fun grab() { release?.cancel(); release = null }

    /** Let go: on along its way when it went far or fast enough, else back on a spring with the finger's speed. */
    fun letGo(axis: Int, vx: Float, vy: Float): Boolean {
        val d = density
        val fast = ToastLook.AWAY_DPS * d
        if (axis == 1 && abs(dx) > 1f && (abs(dx) > width * ToastLook.AWAY_SIDE || (abs(vx) > fast && sign(vx) == sign(dx)))) {
            away = sign(dx).toInt(); awayV = vx; Toasts.dismiss(); return true
        }
        if (axis == 2 && dy > 0f && (dy > ToastLook.awayDown.value * d || vy > fast)) {
            away = 2; awayV = vy; Toasts.dismiss(); return true
        }
        back(vx, vy)
        Toasts.hold(false)
        return false
    }

    private fun back(vx: Float, vy: Float) {
        release?.cancel()
        if (dx == 0f && dy == 0f) return
        release = scope.launch {
            launch { animate(dx, 0f, vx, StillTokens.roomSpring.spec()) { v, _ -> dx = v } }
            launch { animate(dy, 0f, vy, StillTokens.roomSpring.spec()) { v, _ -> dy = v } }
        }
    }

    /** Whether a swipe has gone past where letting go sends it away (for the arming tap). */
    fun armed(axis: Int): Boolean = when (axis) {
        1 -> abs(dx) > width * ToastLook.AWAY_SIDE
        2 -> dy > ToastLook.awayDown.value * density
        else -> false
    }

    /** The point [p] of the toast (px from its top left, untransformed) as drawn now, in the host's px. */
    fun drawnAt(p: Offset): Offset? {
        val h = host ?: return null
        val at = toastAt ?: return null
        if (!h.isAttached || !at.isAttached) return null
        val tl = h.localPositionOf(at, Offset.Zero)
        val s = scale()
        val pivot = Offset(tl.x + width / 2f, tl.y + shownH)
        val q = tl + p
        return Offset(pivot.x + (q.x - pivot.x) * s + dx, pivot.y + (q.y - pivot.y) * s + ty())
    }
}

/**
 * The toast: above the mini player and the island, a true pill as wide as what it says, never wider than the pill under it. It rises from behind the chrome on
 * a spring, growing from .96, and fades in; a song's cover drops in after it and its glyph pops on the corner. A new
 * toast while one shows turns it into the new one where it is. It follows a finger sideways or down and goes when
 * let go far or fast enough, springs back otherwise; while touched its time stands still. It leaves sinking and
 * fading. Less motion: fades only.
 */
@Composable
internal fun ToastHost(ui: Ui) {
    val th = LocalStill.current
    val scope = rememberCoroutineScope()
    val m = remember { ToastMotion(scope) }
    m.reduced = reducedMotion()
    m.density = LocalDensity.current.density
    val shown = Toasts.shown
    LaunchedEffect(shown) { m.take(shown) }
    val place = chromePlace(ui)
    val lift = islandBottom() + place.height + Chrome.miniGap
    // At most as wide as the pill under it (side by side, the row's middle), never wider than a pill can be read.
    val frame = LocalFrame.current
    val w = minOf(frame.width - maxOf(Chrome.islandSide, maxOf(frame.left, frame.right) + 8.dp) * 2, if (place.beside) Frame.MINI_ALONE else Frame.STACKED_MAX)
    val cur = m.cur
    val prev = m.prev
    val view = LocalView.current
    val openLabel = stringResource(R.string.open_playlist)
    val abovePlayer = cur?.action != null || cur?.view != null || cur?.previewSave == true
    val aboveSheet = (cur?.previewSave == true && ui.menu != null) || ui.imports.shared != null
    val layer = when { aboveSheet -> 3f; abovePlayer -> 1f; else -> 0f }
    Box(Modifier.fillMaxSize().zIndex(layer).onPlaced { m.host = it }) {
        if (cur != null) {
            val position = if (aboveSheet) Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = Chrome.miniGap)
                else Modifier.align(Alignment.BottomCenter).padding(bottom = lift)
            Layout(
                content = {
                    // Keyed, so the face going out keeps its composition (and its cover) as it turns into the old one.
                    if (prev != null) key(prev.id) { ToastFace(prev, m, th, w, live = false) }
                    key(cur.id) { ToastFace(cur, m, th, w, live = true) }
                },
                modifier = position.widthIn(max = w).testTag(ToastLook.TAG)
                    .then(cur.open?.let { go -> Modifier.semantics { onClick(openLabel) { Toasts.dismiss(); go(); true } } } ?: Modifier)
                    .onPlaced { m.toastAt = it; m.width = it.size.width.toFloat() }
                    .pointerInput(m) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (Toasts.shown == null) return@awaitEachGesture
                            Toasts.hold(true)
                            m.grab()
                            // A toast that opens something is a button: its light tap comes as the finger lands (Undo taps for itself).
                            if (Toasts.shown?.open != null && !down.isConsumed) Tactile.play(view, Tap.Press)
                            val vt = VelocityTracker()
                            vt.addPosition(down.uptimeMillis, down.position)
                            val sx = m.dx
                            val sy = m.dy
                            var tx = 0f
                            var ty = 0f
                            var axis = 0
                            var armed = false
                            var tapped = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                vt.addPosition(c.uptimeMillis, c.position)
                                // A tap that no button inside took (Undo) opens what the toast is about.
                                if (!c.pressed) { tapped = axis == 0 && !c.isConsumed; break }
                                val d = c.positionChange()
                                tx += d.x; ty += d.y
                                if (axis == 0 && hypot(tx, ty) > slop) axis = if (abs(tx) >= abs(ty)) 1 else 2
                                if (axis != 0) {
                                    c.consume()
                                    if (axis == 1) m.dx = sx + tx else m.dy = sy + ty
                                    val now = m.armed(axis)
                                    if (now != armed) { armed = now; Tactile.play(view, if (now) Tap.Arm else Tap.Disarm) }
                                }
                            }
                            val v = vt.calculateVelocity()
                            val t = Toasts.shown
                            val go = t?.open
                            if (tapped && go != null) {
                                Toasts.hold(false)
                                Toasts.dismiss()
                                go()
                                return@awaitEachGesture
                            }
                            if (Toasts.shown != null || axis != 0) m.letGo(axis, v.x, v.y) else Toasts.hold(false)
                        }
                    }
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        translationX = m.dx
                        translationY = m.ty()
                        val s = m.scale(); scaleX = s; scaleY = s
                        alpha = m.alpha() * (if (abovePlayer) 1f else 1f - ui.expand.value)
                    }
                    // A true pill at every height, also while one toast turns into the next.
                    .drawBehind { drawIsland(th, Offset.Zero, size, size.height / 2f) }
                    .clipToBounds(),
            ) { ms, c ->
                // As wide as what it says, up to the pill under it.
                val loose = Constraints(maxWidth = c.maxWidth)
                val ps = ms.map { it.measure(loose) }
                val now = ps.last()
                val before = if (ps.size > 1) ps[0] else null
                val k = m.morph.value
                val h = if (before == null || m.reduced) now.height else lerp(m.fromH, now.height.toFloat(), k).roundToInt()
                val wd = if (before == null || m.reduced) now.width else lerp(m.fromW, now.width.toFloat(), k).roundToInt()
                m.shownH = h.toFloat()
                m.shownW = wd.toFloat()
                layout(wd, h) {
                    // The old words are mostly gone (by 55 %) before the new ones come up (from 20 %), so the two never read over each other.
                    before?.placeWithLayer((wd - before.width) / 2, (h - before.height) / 2) {
                        alpha = (1f - k / 0.55f).coerceIn(0f, 1f)
                        if (!m.reduced) translationY = -k * ToastLook.slide.toPx()
                    }
                    now.placeWithLayer((wd - now.width) / 2, (h - now.height) / 2) {
                        if (before != null) {
                            alpha = ((k - 0.2f) / 0.8f).coerceIn(0f, 1f)
                            if (!m.reduced) translationY = (1f - k) * ToastLook.slide.toPx()
                        }
                    }
                }
            }
        }
        m.flying?.let { Flyer(it, m) }
    }
}

/** What one toast shows: a song's cover, verb, title and artist, or its words; Undo at the end. */
@Composable
private fun ToastFace(t: Toast, m: ToastMotion, th: StillTheme, width: androidx.compose.ui.unit.Dp, live: Boolean) {
    val song = t.song
    val words = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier.clearAndSetSemantics { }
    val playlist = t.playlist
    if (song == null && playlist == null) {
        val buttons = t.view != null || t.action != null
        Row(
            Modifier.heightIn(min = ToastLook.plainHeight).then(words)
                .padding(start = ToastLook.wordsInset, end = if (buttons) ToastLook.actionInset else ToastLook.wordsInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(t.text, Modifier.weight(1f, fill = false).padding(vertical = 5.dp), style = ThemeType.small.copy(color = th.c.text, fontSize = 14.sp))
            if (buttons) Spacer(Modifier.width(10.dp))
            if (t.view != null) ToastButton(stringResource(R.string.view_archived), th, ToastLook.actionHeight, Modifier) {
                if (Toasts.shown === t) {
                    Toasts.dismiss()
                    t.view.invoke()
                }
            }
            // A device name can make the action as long as the message. Give both room to wrap.
            if (t.action != null) ToastButton(t.action, th, ToastLook.actionHeight, Modifier.padding(start = if (t.view != null) 6.dp else 0.dp).widthIn(max = width * 0.55f))
        }
        return
    }
    val title = playlist?.name ?: song!!.title
    val artist = song?.artist.orEmpty().trim()
    val pair = t.mark == ToastMark.Goosebumps
    val gap = if (pair) ToastLook.inset else 12.dp
    Row(
        Modifier.heightIn(min = ToastLook.songHeight).then(if (live) Modifier else words)
            .padding(start = ToastLook.inset, end = if (t.action != null) ToastLook.inset else ToastLook.wordsInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(ToastLook.cover)) {
            val coverMotion = Modifier.graphicsLayer {
                // Only the toast showing now: one being replaced keeps its cover until its face goes.
                if (!live || m.cur?.id != t.id) return@graphicsLayer
                val c = m.cover.value
                alpha = if (m.flying?.id == t.id) 0f else c.coerceIn(0f, 1f)
                if (!m.reduced) {
                    val s = lerp(ToastLook.COVER_FROM, 1f, c); scaleX = s; scaleY = s
                    translationY = -(1f - c) * ToastLook.coverDrop.toPx()
                }
            }
            if (playlist != null) PlaylistCover(playlist, t.tracks, ToastLook.cover, coverMotion, radius = ToastLook.coverRadius)
            else SongCover(song!!, ToastLook.cover, coverMotion, radius = ToastLook.coverRadius)
            if (t.mark != null) Badge(t.mark, th, if (live) m else null, t.id, Modifier.align(Alignment.BottomEnd).offset(5.dp, 5.dp))
        }
        Spacer(Modifier.width(gap))
        if (pair) {
            // Both titles matter. Let the sentence wrap, especially beside the longer German action.
            BasicText(t.text, Modifier.weight(1f, fill = false).then(words).padding(vertical = 6.dp),
                maxLines = 5, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.text, fontSize = 13.sp, lineHeight = 16.sp))
        } else {
            val said = listOfNotNull(t.verb, title, artist.ifBlank { null }).joinToString(", ")
            // As on the desktop: the title, then what happened and the artist, muted.
            Column(Modifier.weight(1f, fill = false).then(if (live) Modifier.clearAndSetSemantics { contentDescription = said; liveRegion = LiveRegionMode.Polite } else Modifier)) {
                BasicText(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 14.5.sp, fontWeight = FontWeight(600), lineHeight = 19.sp))
                BasicText(listOfNotNull(t.verb, artist.ifBlank { null }).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.quiet, fontSize = 12.5.sp, lineHeight = 16.sp))
            }
        }
        if (t.action != null) ToastButton(t.action, th, ToastLook.songHeight - ToastLook.inset * 2, Modifier.padding(start = gap))
    }
}

/**
 * Undo: a quiet true pill (the text at 9 %, .st-toast-action) that presses to .93 with Still's press light and a light
 * tap; on a song's pill as tall as the pill less its inset, so its ends are concentric with the pill's.
 */
@Composable
private fun ToastButton(label: String, th: StillTheme, height: androidx.compose.ui.unit.Dp, modifier: Modifier, onClick: () -> Unit = Toasts::act) {
    val source = remember { MutableInteractionSource() }
    val pill = RoundedCornerShape(percent = 50)
    Box(
        modifier.heightIn(min = height).pressable(source, StillTokens.pressScale).clip(pill)
            .background(th.c.text.copy(alpha = ToastLook.ACTION_FILL))
            .clickable(source, StillRipple, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = ThemeType.label.copy(color = th.c.text, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/**
 * The glyph on the cover's corner: the row swipe's own for Play next and Add to queue (with the same nod as in the
 * gap a swipe opens), a gem for a like, a plus for a playlist. It pops in on a spring; [m] null: at rest.
 */
@Composable
private fun Badge(mark: ToastMark, th: StillTheme, m: ToastMotion?, id: Long, modifier: Modifier) {
    val side = when (mark) {
        ToastMark.PlayNext -> RowSwipe.Look.Queue.right
        ToastMark.Queue -> RowSwipe.Look.Queue.left
        else -> null
    }
    // The text colour with the glyph in the canvas colour, whatever happened (the desktop's badge).
    val fill = th.c.text
    val on = th.canvas
    val ring = th.island.copy(alpha = 1f)
    Box(
        modifier.size(ToastLook.badge)
            .graphicsLayer {
                if (m == null || m.cur?.id != id) return@graphicsLayer
                val b = m.badge.value
                val s = if (m.reduced) 1f else b.coerceAtLeast(0f); scaleX = s; scaleY = s
                alpha = (b * 2f).coerceIn(0f, 1f)
            }
            .drawBehind {
                drawCircle(ring, size.minDimension / 2f + ToastLook.badgeRing.toPx())
                drawCircle(fill, size.minDimension / 2f)
            },
        contentAlignment = Alignment.Center,
    ) {
        if (side != null) {
            Spacer(Modifier.size(13.dp).drawBehind {
                val u = size.width / 24f
                with(side.glyph) { draw(on, u, 2.3f * u, m?.takeIf { it.cur?.id == id }?.nod?.value ?: 1f) }
            })
        } else if (mark == ToastMark.Deleted) {
            GlyphIcon(StillGlyph.Trash, on, 13.dp)
        } else if (mark == ToastMark.Goosebumps) {
            GlyphIcon(StillGlyph.StarFilled, on, 12.dp)
        } else {
            GlyphIcon(if (mark == ToastMark.Liked) StillGlyph.GemFilled else StillGlyph.Plus, on, 12.dp)
        }
    }
}

/** A song's cover on its way from its row into the toast: an arc, from the row's size to the toast's. */
@Composable
private fun Flyer(t: Toast, m: ToastMotion) {
    val song = t.song ?: return
    val from = t.from ?: return
    SongCover(
        song, ToastLook.cover,
        Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            val h = m.host
            val end = m.drawnAt(Offset(ToastLook.inset.toPx(), (m.shownH - ToastLook.cover.toPx()) / 2f))
            if (h == null || !h.isAttached || end == null) { alpha = 0f; return@graphicsLayer }
            val a = h.windowToLocal(from.topLeft)
            val e = m.flight.value
            val lift = min(ToastLook.arc.toPx(), abs(end.y - a.y) * 0.35f + 12.dp.toPx())
            val ctrl = Offset((a.x + end.x) / 2f, min(a.y, end.y) - lift)
            val u = 1f - e
            translationX = u * u * a.x + 2f * u * e * ctrl.x + e * e * end.x
            translationY = u * u * a.y + 2f * u * e * ctrl.y + e * e * end.y
            val s = lerp(from.width / ToastLook.cover.toPx(), m.scale(), e)
            scaleX = s; scaleY = s
            // From the row's corners to the round cover in the pill on the way.
            shape = RoundedCornerShape(lerp(FLYER_FROM_RADIUS.toPx(), ToastLook.coverRadius.toPx(), e))
            clip = true
        },
        radius = FLYER_FROM_RADIUS,
    )
}

/** A row's cover corners, where a flying cover starts before it rounds into the toast's. */
private val FLYER_FROM_RADIUS = 8.dp
