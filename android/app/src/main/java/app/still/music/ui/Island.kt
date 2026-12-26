package app.still.music.ui

import app.still.kit.*
import androidx.compose.ui.platform.testTag
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.LaunchedEffect
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.still.music.R
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.sin

/*
 * The bottom island: the pages' tabs (Home, Search and Library with three
 * tabs; Home and Library with two, a round search button beside them) on one
 * floating, fully round surface, with the mini player's pill floating just
 * above it at the same width. With no bar (Settings, Navigation) there is no
 * island: two small dots above the mini player say there is a second page. The chosen tab is its glyph and name at full text colour (the house
 * filled, the other two drawn a little heavier) over a soft borderless pill
 * that glides between the tabs and follows the finger while the pages are
 * swiped, stretching a little on the way like something liquid. No outline,
 * no colour. Content scrolls under the island and fades into the canvas
 * before it reaches it, so words never run into the chrome.
 */

/** Where the island's lower edge sits: just above the gesture bar. */
@Composable
fun islandBottom(): Dp {
    val l = baseLayout()
    // What lies lowest: Base's tabs and a mini player as a bar rest on the gesture bar, Still's island and pill float.
    val tabs = l.bar(LocalUi.current.layout) && !l.tabsTop
    val flush = if (tabs) l.base else l.miniBar
    return WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (flush) 0.dp else Chrome.islandFloat
}

/**
 * The island's surface: its fill, then a hairline in the dark themes (where a
 * shadow would not show) or one soft low shadow in light (never both).
 */
fun DrawScope.drawIsland(th: StillTheme, topLeft: Offset, size: Size, radius: Float, fill: Color = th.island, lift: Float = 1f) {
    if (!th.dark && lift > 0.001f) drawIntoCanvas { c ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fill.copy(alpha = 1f).toArgb()
            setShadowLayer(18.dp.toPx(), 0f, 5.dp.toPx(), Color.Black.copy(alpha = 0.10f * lift).toArgb())
        }
        c.nativeCanvas.drawRoundRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height, radius, radius, paint)
    }
    drawRoundRect(fill, topLeft, size, CornerRadius(radius))
    if (th.islandEdge.alpha > 0f && lift > 0.001f) {
        val w = 1.dp.toPx() * 0.75f
        drawRoundRect(th.islandEdge.copy(alpha = th.islandEdge.alpha * lift), topLeft + Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(radius - w / 2),
            style = Stroke(w))
    }
}

/** The space above the bottom controls where the page fades into the canvas. */
val FadeRoom = 44.dp

@Composable
fun ChromeScrim(ui: Ui, modifier: Modifier) {
    val canvas = LocalStill.current.canvas
    val frame = LocalFrame.current
    val room = glideDp(islandBottom() + chromePlace(ui).height, frame.width to frame.height)
    Box(modifier.fillMaxSize().drawWithCache {
        val fade = FadeRoom.toPx()
        val gradient = Brush.verticalGradient(
            0f to canvas.copy(alpha = 0f), 0.5f to canvas.copy(alpha = 0.55f), 1f to canvas,
            endY = fade,
        )
        val area = Size(size.width, size.height + fade)
        onDrawBehind {
            // A page with its own bar down here has its own fade under it (BringPage.kt).
            if (ui.bring.foot) return@onDrawBehind
            // Follow the same top edge as PlayerLayer. The gradient clamps to solid canvas
            // below it, across the full width including the side gaps and rounded corners.
            val top = lerp(size.height - room.toPx(), 0f, ui.expand.value)
            translate(top = top - fade) { drawRect(gradient, size = area) }
        }
    })
}

/**
 * The tab pill in the finger's hand. Held (press and hold, or a sideways drag
 * on the island) it lifts into a slightly larger, brighter lens that follows
 * the finger across the tabs; let go, it settles on the nearest tab and the
 * pages follow. The pages place it the rest of the time.
 */
@Stable
private class PillGrab {
    /** 0: the pages place the pill. 1: the finger holds it. 2: it settles from the finger. */
    var mode by mutableIntStateOf(0)
    /** The finger's place in tabs (0 at the first tab's centre). */
    var finger by mutableFloatStateOf(0f)
    /** The way from where the pill was to under the finger, gliding to nothing once it is taken. */
    val reach = Animatable(0f)
    /** Its place while it settles after the finger lets go. */
    val settle = Animatable(0f)
    /** 0 resting, 1 lifted: larger and brighter, the tab under it a little bigger. */
    val lift = Animatable(0f)
    /** How fast the finger carries it (-1..1, smoothed): the lens stretches that way, its leading edge ahead. */
    val stretch = Animatable(0f)
    /** Each grab's number, so a settle that is overtaken by a new grab leaves the pill to it. */
    var gen = 0
}

/** How long a still finger rests on the island before the pill lifts under it. */
private const val PillHoldMs = 170L

@Composable
fun Island(ui: Ui, modifier: Modifier, fold: () -> Float = { 0f }, active: Boolean = true) {
    val t = LocalStill.current
    val base = baseLayout()
    val view = LocalView.current
    val pages = ui.pages
    val n = pages.size
    val last = n - 1
    val names = pages.map { stringResource(when (it) { Page.Home -> R.string.tab_home; Page.Search -> R.string.tab_search; Page.Library -> R.string.tab_library; Page.Settings -> R.string.settings }) }
    val reduced = ui.reduced
    val grab = remember { PillGrab() }
    // Where the pill is, in tabs: from the finger while it is held or settles, else from the pages. Read in drawing only.
    val pillAt: () -> Float = remember(grab, last) {
        {
            when (grab.mode) {
                1 -> pillPlace(grab.finger + grab.reach.value, last)
                2 -> grab.settle.value
                else -> (ui.tabs.currentPage + ui.tabs.currentPageOffsetFraction).coerceIn(0f, last.toFloat())
            }
        }
    }
    val shadow = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    // Right to left the row puts Home on the right: the finger's place, its speed and the lens are all counted from there.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .drawBehind {
                // Two tabs folding away for search: the island shrinks toward its start, under the search pill.
                val k = fold()
                val w = lerp(size.width, size.height, k)
                // Base: a flat bar on the canvas with a hairline over it; at the top, only the pills.
                if (base.base) { if (!base.tabsTop) { drawRect(t.canvas); drawRect(t.c.text.copy(alpha = 0.08f), size = Size(size.width, 1.dp.toPx())) } }
                else drawIsland(t, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f, 0f), Size(w, size.height), t.pillRadius(size.height / 2f))
            }
            .pointerInput(grab, rtl, last, active) {
                if (!active) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val inset = Chrome.islandInset.toPx()
                    val cell = (size.width - 2 * inset) / n
                    fun tabsAt(x: Float) = pillTabsAt(x, size.width.toFloat(), inset, n, rtl)
                    val slop = viewConfiguration.touchSlop
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    // A tap stays the tab's own click; a still hold lifts the pill under the finger; a sideways drag lifts it and it follows.
                    var verdict = 0 // 0 undecided (a hold once the time is up), 1 a sideways drag, -1 not the pill's
                    var moved = false
                    var x = down.position.x
                    withTimeoutOrNull(PillHoldMs) {
                        while (verdict == 0) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed || ch.isConsumed) { verdict = -1; break }
                            tracker.addPosition(ch.uptimeMillis, ch.position)
                            x = ch.position.x
                            val d = ch.position - down.position
                            when (decideAxis(d.x, d.y, slop)) {
                                Axis.Sideways -> { ch.consume(); moved = true; verdict = 1 }
                                Axis.Upright -> verdict = -1
                                null -> Unit
                            }
                        }
                    }
                    if (verdict < 0) return@awaitEachGesture

                    // Lifted. Taken on the lens, it stays exactly where it is and moves with the finger one to one from here,
                    // the same way and the same distance (no jump to centre it). Taken on another tab, it glides over to the finger first.
                    val my = ++grab.gen
                    ui.pillHeld = true
                    val from = pillAt()
                    grab.finger = tabsAt(x)
                    val kept = pillGrabReach(from, grab.finger)
                    ui.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        grab.reach.snapTo(from - grab.finger)
                        grab.mode = 1
                        if (kept == null) { if (reduced) grab.reach.snapTo(0f) else grab.reach.animateTo(0f, StillTokens.dropSpring.spec()) }
                    }
                    ui.scope.launch { if (reduced) grab.lift.snapTo(1f) else grab.lift.animateTo(1f, StillTokens.roomSpring.spec()) }
                    Gestures.feel(view, Touch.Lift)
                    var tab = from.roundToInt().coerceIn(0, last)
                    while (true) {
                        // Ahead of the tabs' own clicks, so a lifted pill is never also a tap.
                        val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        tracker.addPosition(ch.uptimeMillis, ch.position)
                        ch.consume()
                        if (!ch.pressed) break
                        if (abs(ch.position.x - down.position.x) > slop) moved = true
                        grab.finger = tabsAt(ch.position.x)
                        val speed = (pillTabsVelocity(tracker.calculateVelocity().x, cell, rtl) / 6f).coerceIn(-1f, 1f)
                        val smooth = grab.stretch.value + (speed - grab.stretch.value) * 0.35f
                        ui.scope.launch(start = CoroutineStart.UNDISPATCHED) { grab.stretch.snapTo(if (reduced) 0f else smooth) }
                        val now = pillPlace(grab.finger + grab.reach.value, last).roundToInt().coerceIn(0, last)
                        if (now != tab) { tab = now; Gestures.feel(view, Touch.Segment) }
                    }

                    // Let go: onto the nearest tab on a soft spring, the pages after it.
                    val v = pillTabsVelocity(tracker.calculateVelocity().x, cell, rtl)
                    val at = pillAt()
                    // The nearest tab to where the lens is (not the finger: taken off centre, the lens is what the eye follows).
                    val target = pillTarget(at, v, last)
                    val changes = target != ui.tabs.currentPage
                    ui.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        grab.settle.snapTo(at)
                        grab.mode = 2
                        launch { if (reduced) grab.lift.snapTo(0f) else grab.lift.animateTo(0f, StillTokens.ringSpring.spec()) }
                        launch { grab.stretch.animateTo(0f, StillTokens.ringSpring.spec()) }
                        // A hold let go where it began is a tap (the chosen tab again goes back to its first page).
                        if (changes || !moved) ui.select(pages[target])
                        if (reduced) grab.settle.snapTo(target.toFloat())
                        else grab.settle.animateTo(target.toFloat(), calmSpring(target - at, v, StillTokens.ringSpring.omega), initialVelocity = v)
                        snapshotFlow { ui.tabs.isScrollInProgress }.first { !it }
                        if (grab.gen == my) { grab.mode = 0; ui.pillHeld = false }
                    }
                }
            }
            .padding(Chrome.islandInset),
    ) {
        // The tabs fade and draw in as the island folds away.
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer {
            val k = fold()
            alpha = (1f - k * 2.2f).coerceIn(0f, 1f)
            val s = 1f - 0.12f * k
            scaleX = s; scaleY = s
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
        }) {
            val cell = maxWidth / n
            // The lit pill: concentric with the island (its radius is the island's less the inset). Lifted, a lens.
            Canvas(Modifier.fillMaxSize()) {
                val at = pillAt()
                val lift = grab.lift.value
                val c = size.width / n
                val inset = Chrome.islandInset.toPx()
                val f = (at - floor(at)).coerceIn(0f, 1f)
                val bump = if (reduced) 0f else sin(PI.toFloat() * f) * (1f - 0.6f * lift)
                var w = c * (1f + 0.14f * bump + 0.08f * lift)
                var h = size.height * (1f - 0.08f * bump) * (1f + 0.19f * lift)
                var x = c * at + (c - w) / 2f
                // Carried fast, it stretches along the way it goes, a little more ahead than behind.
                val st = grab.stretch.value
                if (st != 0f) {
                    val extra = c * 0.10f * abs(st)
                    w += extra
                    h *= 1f - 0.05f * abs(st)
                    x += -extra / 2f + sign(st) * extra * 0.3f
                }
                // Against the island's ends the pill squeezes instead of leaving it.
                val lo = lerp(0f, -inset + 1.dp.toPx(), lift)
                val hi = size.width - lo
                if (x < lo) { val k = lo - x; x = lo; w -= k; h += k * 0.35f }
                if (x + w > hi) { val k = x + w - hi; w -= k; h += k * 0.35f }
                h = h.coerceAtMost(size.height + 2 * inset)
                // Right to left: the same lens, mirrored (the first tab is on the right).
                if (layoutDirection == LayoutDirection.Rtl) x = size.width - x - w
                val top = (size.height - h) / 2f
                if (lift > 0.01f && !t.dark) drawIntoCanvas { cv ->
                    // Light: the lens is clear glass on one soft shadow.
                    shadow.color = Color.White.toArgb()
                    shadow.setShadowLayer(10.dp.toPx(), 0f, 3.dp.toPx(), Color.Black.copy(alpha = 0.13f * lift).toArgb())
                    cv.nativeCanvas.drawRoundRect(x, top, x + w, top + h, t.pillRadius(h / 2f), t.pillRadius(h / 2f), shadow)
                }
                val fill = if (t.dark) t.islandLit.copy(alpha = t.islandLit.alpha * (1f + 0.7f * lift)) else t.islandLit.mix(Color.White, lift)
                drawRoundRect(fill, Offset(x, top), Size(w, h), CornerRadius(t.pillRadius(h / 2f)))
                if (lift > 0.01f) {
                    // A rim of light along the glass, brightest on top.
                    val rim = 1.dp.toPx()
                    val k = if (t.dark) 1f else 0.5f
                    drawRoundRect(
                        Brush.verticalGradient(listOf(t.c.text.copy(alpha = 0.20f * k * lift), t.c.text.copy(alpha = 0.04f * k * lift)), startY = top, endY = top + h),
                        Offset(x + rim / 2f, top + rim / 2f), Size(w - rim, h - rim), CornerRadius((t.pillRadius(h / 2f) - rim / 2f).coerceAtLeast(0f)), style = Stroke(rim),
                    )
                }
            }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Start) {
                names.forEachIndexed { i, name ->
                    val source = remember { MutableInteractionSource() }
                    // How much this tab is the chosen one, following the pill: 1 chosen, 0 not.
                    val lit = remember(pillAt) { { (1f - abs(pillAt() - i)).coerceIn(0f, 1f) } }
                    Box(
                        Modifier.width(cell).fillMaxHeight()
                            .clickable(source, null, enabled = active, role = Role.Tab) { ui.select(pages[i]) }
                            .semantics { selected = ui.tabs.currentPage == i; contentDescription = name; role = Role.Tab },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.pressable(source, 0.96f).graphicsLayer {
                                // Under the lifted lens the tab grows a little, the way glass magnifies.
                                val s = 1f + 0.08f * grab.lift.value * lit()
                                scaleX = s; scaleY = s
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            TabGlyph(pages[i], lit, t)
                            Spacer(Modifier.height(3.dp))
                            TabName(name, lit, t)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabName(name: String, lit: () -> Float, t: StillTheme) {
    // The colour follows the pill in drawing; the weight changes only when the tab passes half lit.
    val heavy by remember(lit) { derivedStateOf { lit() > 0.5f } }
    // A long name ("Einstellungen" among four tabs at a large system font) steps down a little before it is cut.
    BasicText(name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { t.c.muted.mix(t.c.text, lit()) },
        style = ThemeType.small.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight(if (heavy) 620 else 520)),
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 11.sp, stepSize = 0.5.sp))
}

private val tabOutlines = HashMap<Page, Path>()
/** The tabs' glyphs: the shared set's home, search and library (StillIcons.kt), drawn here so the chosen one can fill and thicken. */
private fun tabOutline(page: Page) = tabOutlines.getOrPut(page) {
    PathParser().parsePathString(
        when (page) { Page.Home -> StillGlyph.Home.path; Page.Search -> StillGlyph.Search.path; Page.Library -> StillGlyph.Library.path; Page.Settings -> StillGlyph.Settings.path },
    ).toPath()
}

/**
 * The tab's glyph: muted at rest; chosen, full text colour, the house filled and the strokes a little heavier.
 * A pack's own icon for the tab (icons/home and the others) is drawn as it is, in the same colours.
 */
@Composable
private fun TabGlyph(page: Page, lit: () -> Float, t: StillTheme) {
    val glyph = when (page) { Page.Home -> StillGlyph.Home; Page.Search -> StillGlyph.Search; Page.Library -> StillGlyph.Library; Page.Settings -> StillGlyph.Settings }
    val art = LocalStillIcons.current[glyph.id]
    if (art != null) { Canvas(Modifier.size(24.dp)) { art.draw(this, t.c.muted.mix(t.c.text, lit())) }; return }
    Canvas(Modifier.size(24.dp)) {
        val k = lit()
        val u = size.width / 24f
        val color = t.c.muted.mix(t.c.text, k)
        val stroke = Stroke((1.8f + 0.45f * k) * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply { addPath(tabOutline(page)) }
        p.transform(Matrix().apply { scale(u, u) })
        if (page == Page.Home && k > 0.01f) drawPath(p, color.copy(alpha = color.alpha * k), style = Fill)
        drawPath(p, color, style = stroke)
    }
}

/* ------------------------------------------------------------------ the bar, the search button, the dots */

/**
 * The bar at the bottom: the island, and with two tabs the round search button beside it. Tapped, the
 * button stretches back over the tabs into the full width search pill while the island folds away under it,
 * and the bar rides up on the keyboard; closing (the pill's own Close, back, a swipe down) runs it all backwards. Search opened
 * at the top instead (Home's pill) sends the bar down out of the way. The player opening takes it down too.
 */
@Composable
fun BottomBar(ui: Ui, modifier: Modifier) {
    val two = ui.layout == app.still.music.NavLayout.TwoTabs
    // Search in the bar (the round button's): 0 closed, 1 open, read in drawing only.
    val barK: () -> Float = remember(ui, two) { { if (two && ui.searchAt == SearchAt.Bar) ui.searchK.value else 0f } }
    // Search at the top: the bar steps away.
    val awayK: () -> Float = remember(ui) { { if (ui.searchAt == SearchAt.Top) ui.searchK.value else 0f } }
    val inBar = two && ui.searching && ui.searchAt == SearchAt.Bar
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    // Upright the bar is as wide as the window less its sides; on a wide window it stands beside the pill (Frame.kt).
    val frame = LocalFrame.current
    val place = chromePlace(ui)
    val window = frame.width to frame.height
    val left = glideDp(place.barLeft, window)
    val right = glideDp(frame.width - place.barRight, window)
    // Turned wide with search open in the bar: the bar is beside the pill now, too narrow for a field, so search
    // moves to the top (where the round button opens it on a wide window), its words and the keyboard kept.
    LaunchedEffect(place.beside, inBar) {
        if (place.beside && inBar) {
            val typing = ui.fieldFocused
            ui.searchFromPill = false
            ui.searchAt = SearchAt.Top
            if (typing) ui.wantFocus = true
        }
    }
    // Search in the bar swipes down to close, the way it came up (Search.kt, SearchClose).
    val close = rememberSearchClose(ui, up = false)
    val base = baseLayout()
    if (base.tabsTop) {
        // Base with the tabs at the top: a row of pills under the status bar; the player opening takes them up.
        Box(
            modifier.fillMaxWidth()
                .graphicsLayer { translationY = -size.height * ui.expand.value; alpha = 1f - awayK() }
                .padding(top = TestInsets.top ?: WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(BaseChrome.topTabs - 8.dp),
        ) {
            Island(ui, Modifier.fillMaxSize().padding(end = if (two) BaseChrome.topTabs - 8.dp + Chrome.miniGap else 0.dp), active = !inBar)
        }
        return
    }
    Box(
        modifier.fillMaxWidth()
            // Outside the layer, so the finger's way is measured where the bar rests.
            .searchCloseDrag(close, enabled = inBar)
            .graphicsLayer {
                val away = maxOf(ui.expand.value, awayK())
                translationY = size.height * away
                alpha = 1f - awayK()
                // Search in the bar sits on the keyboard, the island's own float above it. Its place at rest is the bottom, so a finger
                // swiping it closed moves the results, not the bar (it would only have to come back up): it goes down with the keyboard.
                if (two && ui.searchAt == SearchAt.Bar) translationY -= (ime.getBottom(this) - nav.getBottom(this)).coerceAtLeast(0) * ui.searchK.value.coerceIn(0f, 1f)
            }
            .padding(start = left, end = right, bottom = islandBottom())
            .height(Chrome.island),
    ) {
        // Folding away under the search field as it stretches over it (alpha per drawing, so light's shadow is never cut off).
        Island(ui, Modifier.fillMaxSize().padding(end = if (two) Chrome.island + Chrome.miniGap else 0.dp)
            .graphicsLayer { alpha = (1f - barK() * 1.5f).coerceIn(0f, 1f); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha },
            fold = barK, active = !inBar)
        if (two) SearchOrb(ui, barK, inBar, at = if (place.beside) SearchAt.Top else SearchAt.Bar)
    }
}

/**
 * Two tabs' round search button, and the search field it stretches into: back over the folding island into the
 * search pill (the mini player's, 56 dp, its glass where the cover sits), full width, its one control at the end
 * (Clear with words, Close when empty; [SearchFieldText]). Nothing else stands beside it.
 */
@Composable
private fun SearchOrb(ui: Ui, k: () -> Float, open: Boolean, at: SearchAt) {
    val t = LocalStill.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val searchName = stringResource(R.string.tab_search)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        val wPx = with(d) { maxWidth.toPx() }
        val hPx = with(d) { Chrome.island.toPx() }
        val fieldPx = with(d) { SEARCH_FIELD_H.toPx() }
        // Where the glass ends up: the search pill's glass slot, where the mini player's cover sits.
        val glassAt = with(d) { (SEARCH_GLASS_START + SEARCH_GLASS_SLOT / 2).toPx() }
        Canvas(Modifier.fillMaxSize()) {
            val e = k()
            // From the round button at the end to the whole width, and from the island's height to the pill's.
            val start = lerp(size.width - size.height, 0f, e)
            val h = lerp(size.height, fieldPx, e)
            val w = size.width - start
            drawIsland(t, Offset(if (rtl) 0f else start, (size.height - h) / 2f), Size(w, h), t.pillRadius(h / 2f))
        }
        // The glass glides from the button's centre to the pill's glass slot.
        Box(Modifier.align(Alignment.CenterEnd).size(Chrome.island).graphicsLayer {
            val move = glassAt - (wPx - hPx / 2f)
            translationX = (if (rtl) -move else move) * k()
        }, contentAlignment = Alignment.Center) { GlyphIcon(StillGlyph.Search, t.c.text, 22.dp) }
        if (!open) {
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier.align(Alignment.CenterEnd).size(Chrome.island).pressable(source, StillTokens.pressScale)
                    .clickable(source, null, role = Role.Button) { ui.searchLift = 0f; ui.searchPulled = false; ui.searchFromPill = ui.page == Page.Home; ui.openSearch(at) }
                    .semantics { contentDescription = searchName },
            )
        } else {
            // The field, in its final place, coming up as the button reaches it; its control at the end closes search when empty.
            Box(
                Modifier.fillMaxSize().padding(start = SEARCH_TEXT_START, end = 4.dp)
                    .graphicsLayer { alpha = ((k() - 0.6f) / 0.4f).coerceIn(0f, 1f) }
                    .testTag("searchField"),
                contentAlignment = Alignment.CenterStart,
            ) { SearchFieldText(ui, Modifier.fillMaxWidth(), close = { ui.closeSearch() }, k = k) }
        }
    }
}

/** Between the dots and the mini player above which they sit. */
private val DotsGap = 9.dp

/**
 * With no bar, two small dots above the mini player: the page you are on lit, the other quiet. They show
 * while you really turn a page and for a moment after the app starts or the page changes, then fade, so
 * the second page is never a secret and never in the way. Small nudges while scrolling show nothing.
 */
/** How far a drag must have carried the page (of its width) before the dots count it as a page change. */
private const val PageTurn = 0.18f
/** How long the dots stay once the page has settled (ms). */
private const val DotsStay = 700L

@Composable
fun PageDots(ui: Ui, modifier: Modifier) {
    val t = LocalStill.current
    val hasPlayer = ui.deck.currentId != null
    val shown = remember { Animatable(0f) }
    // -1: the first page the app shows counts as a change, so the dots say once that there is a second page.
    var lastPage by remember { mutableIntStateOf(-1) }
    LaunchedEffect(ui) {
        // Only a real page change shows them: a drag that has moved a good part of the way to the
        // next page, or the page actually changing. A small nudge while scrolling or tapping shows
        // nothing and never holds them on screen. Once the page settles they leave soon after.
        snapshotFlow {
            val turning = ui.tabs.isScrollInProgress && abs(ui.tabs.currentPageOffsetFraction) > PageTurn
            turning to ui.tabs.settledPage
        }.distinctUntilChanged().collectLatest { (turning, page) ->
            if (turning) { shown.animateTo(1f, tween(140, easing = StillTokens.easeOut)); return@collectLatest }
            if (page != lastPage) { lastPage = page; shown.animateTo(1f, tween(140, easing = StillTokens.easeOut)) }
            if (shown.value == 0f) return@collectLatest
            kotlinx.coroutines.delay(DotsStay)
            shown.animateTo(0f, tween(450, easing = StillTokens.easeOut))
        }
    }
    val lift = islandBottom() + (if (hasPlayer) Chrome.mini + DotsGap else 6.dp)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(
        modifier.fillMaxWidth().padding(bottom = lift).height(6.dp)
            .graphicsLayer { alpha = shown.value * (1f - ui.expand.value) * (1f - ui.searchK.value).coerceIn(0f, 1f) },
    ) {
        val n = ui.pages.size
        val r = 2.5.dp.toPx()
        val step = 9.dp.toPx()
        val at = ui.tabs.currentPage + ui.tabs.currentPageOffsetFraction
        val first = center.x - step * (n - 1) / 2f
        for (i in 0 until n) {
            val lit = (1f - abs(at - i)).coerceIn(0f, 1f)
            val x = first + step * (if (rtl) n - 1 - i else i)
            drawCircle(t.c.muted.copy(alpha = 0.45f).mix(t.c.text, lit), r * (1f + 0.15f * lit), Offset(x, center.y))
        }
    }
}
