package app.still.music.ui

import app.still.kit.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.MusicLink
import app.still.music.Previews
import app.still.music.Recent
import app.still.music.R
import app.still.music.Toasts
import app.still.music.Track
import app.still.music.Web
import app.still.music.WebSong
import app.still.music.track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Lowercase, without accents, so "beyonce" finds "Beyoncé". */
private fun fold(s: String): String = app.still.music.Snapshot.fold(s)

private class WebFound(val q: String, val songs: List<WebSong>?, val failed: Boolean, val source: String? = null)

/**
 * Search: before typing, what was opened or played from here lately
 * (Recent); while typing, the library first, then what a music source finds.
 * A found song plays at once without being kept; its arrow keeps it.
 *
 * With three tabs this is the Search tab ([SearchScreen]); with two pages it
 * opens over the page ([SearchOverPage]), its field at the top or in the bar.
 * Both show the same [SearchResults] for the same words ([Ui.query]).
 */
@Composable
fun SearchScreen() {
    val ui = LocalUi.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(ui.tabs) {
        // Landing on another tab puts the keyboard away (Search is the tabs' page 1). Changes only: the page this
        // screen first composes on (mid way to Search) must not take the focus picking Search gave.
        snapshotFlow { ui.tabs.settledPage }.drop(1).collect {
            if (ui.pages.getOrNull(it) != Page.Search) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
        }
    }

    val list = rememberLazyListState()

    // Pull down to search: the page follows the finger with growing weight, a tick at the threshold, the field takes focus on release.
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val pull = remember(density) {
        SearchPull(
            scope, with(density) { PULL_THRESHOLD.toPx() }, with(density) { PULL_REACH.toPx() }, with(density) { SHEET_FLING_DP.dp.toPx() }, with(density) { PULL_FLICK.toPx() },
            holds = false,
            arm = { on -> Tactile.play(view, if (on) Tap.Arm else Tap.Disarm) },
            fire = { ui.wantFocus = true },
            scrolled = { focusManager.clearFocus() },
        )
    }
    val frame = LocalFrame.current
    Column(
        Modifier.fillMaxSize()
            // Moved in drawing only: the lists' touch keeps its place under the finger (a moved layer would feed the pull back into itself).
            // The page inside is its own layer, so a frame of the pull redraws nothing but this one translation.
            .searchPull(pull)
            .padding(top = topRoom()),
    ) {
        // The heading and the field can be pulled too, not only the list.
        Column(Modifier.padding(horizontal = frame.side).draggable(rememberDraggableState { pull.drag(it) }, Orientation.Vertical, onDragStopped = { v -> pull.release(v) })) {
            // The field: one pill, a clear button only while there is something to clear. While pulled it brightens a little towards the threshold.
            val field = @Composable { m: Modifier ->
                SearchPill(m, lit = { 0.6f * pull.progress + 0.4f * pull.armedness }, glow = { pull.armedness }) { SearchFieldText(ui, Modifier.weight(1f)) }
            }
            if (frame.wide) {
                // Wide (a phone on its side): the name and the field share one row, so the keyboard leaves the results room.
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(stringResource(R.string.tab_search), Modifier.padding(start = 20.dp, end = 20.dp).semantics { heading() },
                        style = ThemeType.heading.copy(color = LocalStill.current.c.text, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(700), letterSpacing = (-0.9).sp))
                    field(Modifier.weight(1f).padding(end = 16.dp))
                }
            } else {
                PageTitle(stringResource(R.string.tab_search))
                field(Modifier.padding(horizontal = 16.dp))
            }
            Spacer(Modifier.height(6.dp))
        }
        SearchResults(ui, list, Modifier.fillMaxSize())
    }
}

/**
 * Search over a page (two pages, no Search tab). Its ground fades in over the page as it opens; with the
 * field at the top, the field grows out of Home's pill (from where the pull left it) and settles under the
 * status bar, the same pill at the same width, while the results come up under it. Closed, the field goes
 * back into the pill (its words fading on the way) and the page is as it was. With the field in the bar,
 * only the results are here.
 */
@Composable
fun SearchOverPage() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val atTop = ui.searchAt == SearchAt.Top
    val list = rememberLazyListState()
    // A finger on the results puts the keyboard away, to see more of them.
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) ui.hideKeyboard() }
    val density = LocalDensity.current
    val rise = with(density) { RESULTS_RISE.toPx() }
    // Closing, the results leave the way the finger sends them (up at the top, down in the bar), this far per whole opening.
    val leave = with(density) { (if (atTop) -CLOSE_THRESHOLD else CLOSE_THRESHOLD_BAR).toPx() / CLOSE_SPAN }
    val fieldTop = searchFieldTop()
    // Where the bar at the top ends (status bar, field, gap): the results start here and its ground covers everything above it.
    // One value for both, from the status bar's own inset and the field's fixed height, so they can never disagree.
    val barBottom = fieldTop + HOME_PILL_H + BAR_GAP
    val barBottomPx = with(density) { barBottom.toPx() }
    val fadePx = with(density) { BAR_FADE.toPx() }
    val ground = th.canvas
    // Swipe up to close, the pull that opened it backwards: on the field, or on results that are already at their end.
    val close = rememberSearchClose(ui, up = true) { list.showsItsEnd() }
    Box(
        Modifier.fillMaxSize()
            // Opening, the ground comes up ahead of the results, so the page under it is gone before they arrive; closing,
            // it thins as the results lift off it, so the page shows through as they go.
            .drawBehind { drawRect(th.canvas.copy(alpha = SearchMotion.ground(ui.searchK.value, ui.searchOpenPath).also { SearchSeen.ground = it })) }
            // Touches stay with search while it is open, never the page under it. Each first finger tells the
            // close whether the results were at their end when it came down.
            .pointerInput(close) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.any { it.changedToDownIgnoreConsumed() } && e.changes.count { it.pressed } == 1) close.touched()
                        if (e.changes.none { it.pressed }) close.lifted()
                    }
                }
            },
    ) {
        SearchResults(
            ui, list,
            Modifier.fillMaxSize()
                .then(if (atTop) Modifier.nestedScroll(close) else Modifier)
                .graphicsLayer { alpha = SearchMotion.results(ui.searchK.value) }
                // Moved in drawing only, so a finger on the results keeps its place on them while they follow it.
                .drawWithContent {
                    val y = SearchMotion.shift(ui.searchK.value, ui.searchOpenPath, rise, leave)
                    SearchSeen.results = y
                    translate(top = y) { this@drawWithContent.drawContent() }
                    // The bar's own ground, over the rows and under the field: solid canvas from the top to below the field, then a
                    // short soft fade, so rows scrolling up go under it cleanly and never show through the field. In the
                    // results' layer, so it comes and goes with them and covers them whole at every opening.
                    if (atTop) {
                        val h = barBottomPx + fadePx
                        val solid = barBottomPx / h
                        drawRect(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                0f to ground, solid to ground, (solid + 1f) / 2f to ground.copy(alpha = 0.6f), 1f to ground.copy(alpha = 0f),
                                startY = 0f, endY = h,
                            ),
                            size = androidx.compose.ui.geometry.Size(size.width, h),
                        )
                    }
                }
                .graphicsLayer {},
            top = if (atTop) barBottom else topRoom() + 8.dp,
            // Closing puts the keyboard away: the room kept for it stays, so the rows never sink back as it goes.
            holdIme = { ui.searchClosing },
        )
        if (atTop) SearchFieldAtTop(ui, fieldTop, close)
    }
}

/** The list shows its last row (the room under it) whole: dragged further up, it would only show empty room. */
private fun androidx.compose.foundation.lazy.LazyListState.showsItsEnd(): Boolean {
    val info = layoutInfo
    val end = info.visibleItemsInfo.firstOrNull { it.key == "end" } ?: return false
    return end.offset + end.size <= info.viewportEndOffset + 1
}

/**
 * The field at the top of search over a page, grown out of Home's pill: it travels from there and back, the same pill all
 * the way (the desktop's glidePill). Home's Freeplay goes along as a picture, fading as the field opens and back as it
 * lands, so the field arrives in Home's pill looking exactly like it.
 */
@Composable
private fun SearchFieldAtTop(ui: Ui, fieldTop: androidx.compose.ui.unit.Dp, close: SearchClose) {
    val density = LocalDensity.current
    val topPx = with(density) { fieldTop.toPx() }
    val k = remember(ui) { { ui.searchK.value } }
    // Opened by a pull, the pill was lit at the threshold: its glass and ring stay lit and its fill fades from the pull's glow.
    // Closing, glass and ring dim with the motion, so it lands as Home's quiet pill.
    val pulled = { ui.searchPulled }
    val open = { ui.searchOpenPath }
    val lit = { val kk = ui.searchK.value.coerceIn(0f, 1f); if (pulled()) open() + (1f - open()) * kk else kk }
    val songs = ui.library.now.shown.isNotEmpty()
    Box(Modifier.fillMaxWidth().padding(top = fieldTop).padding(horizontal = 16.dp + LocalFrame.current.side), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier.widthIn(max = HOME_PILL_MAX).fillMaxWidth().height(HOME_PILL_H)
                // Dragged up, the field and everything under it close (outside the layer, so the finger's way is measured where it rests).
                .searchCloseDrag(close)
                .graphicsLayer {
                    val k = ui.searchK.value.coerceIn(0f, 1f)
                    val w = ui.searchOpenPath
                    val from = if (ui.searchFromPill) ui.searchFrom else null
                    // Between the pill's place (opening, where the pull had lifted it to) and here, along the one progress, never back:
                    // slow out of the top, so a finger moving the results leaves it about where it is, then it settles into the pill.
                    translationY = if (from != null) (from.top + ui.searchLift * w - topPx) * SearchMotion.field(1f - k) else -topPx * 0.25f * (1f - k)
                    SearchSeen.field = translationY
                    if (from == null) alpha = k
                },
        ) {
            SearchPill(
                Modifier.testTag("searchField"),
                flat = true,
                lit = lit,
                glow = { if (pulled()) open() * (1f - ui.searchK.value).coerceIn(0f, 1f) else 0f },
                ring = lit,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    SearchFieldText(ui, Modifier.fillMaxWidth(), close = { ui.closeSearch() }, k = k)
                    if (songs) FreeplayChip(null, Modifier.graphicsLayer { alpha = hintAlpha(ui.searchK.value).also { SearchSeen.freeplay = it } })
                }
            }
        }
    }
}

/** Where the field of search over a page stands, open at the top: just under the status bar. Home's pill rises to here. */
@Composable
internal fun searchFieldTop() = topRoom() + 6.dp

/** Between the field at the top and the first result; then the bar's ground fades out over [BAR_FADE]. */
internal val BAR_GAP = 10.dp
internal val BAR_FADE = 16.dp

/** A search pill's height in the bar and the Search tab: the mini player's, so the two read as one family. */
val SEARCH_FIELD_H = Chrome.mini
/**
 * Home's pill and the field it opens into at the top (the desktop's `.home-search`): 52 dp, fully round, as wide as
 * the page's column up to 600 dp, flat on the page (the text colour at 7 % over it, 10 % pressed or lit by a pull),
 * an inset 1 dp ring in the accent at 55 % while it is search's open field.
 */
val HOME_PILL_H = 52.dp
val HOME_PILL_MAX = 600.dp
/** The flat pill's glass: 20 dp, 18 dp in, the words 12 dp after it. */
internal val HOME_GLASS_START = 18.dp
internal val HOME_GLASS = 20.dp
internal val HOME_TEXT_START = HOME_GLASS_START + HOME_GLASS + 12.dp

/** The flat pill's fill: the text colour at 7 % over the page, up to 10 % as [g] (pressed, or lit by a pull) goes to 1. */
internal fun homePillFill(th: StillTheme, g: Float) = srgbMix(th.canvas, th.c.text, 0.07f + 0.03f * g.coerceIn(0f, 1f))

/** [a] with [t] of [b] mixed in, channel by channel in sRGB (CSS color-mix(in srgb)), opaque. Compose's lerp mixes in Oklab, where 7 % white on black is nearly black. */
internal fun srgbMix(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k, 1f)
}

/** Set inside a flat pill (Home's, the field at the top): its words are 16 sp and its clear disc is cut in its fill. */
internal val LocalFlatPill = androidx.compose.runtime.staticCompositionLocalOf<Color?> { null }
/** The glass's place at the pill's start: where the mini player's round cover sits (8 dp in, 40 dp), concentric with the round end. */
internal val SEARCH_GLASS_START = 8.dp
internal val SEARCH_GLASS_SLOT = Chrome.mini - 16.dp
/** Where the words start in every search pill: where the mini player's title starts. */
internal val SEARCH_TEXT_START = SEARCH_GLASS_START + SEARCH_GLASS_SLOT + 12.dp

/** The words' style in a search pill: the mini player's title line (typed) and its quiet line's colour (the hint). */
@Composable
internal fun searchTyped() = ThemeType.body.copy(color = LocalStill.current.c.text, fontSize = searchSize(), lineHeight = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(580))
@Composable
internal fun searchHint() = ThemeType.body.copy(color = LocalStill.current.c.muted, fontSize = searchSize(), lineHeight = 20.sp)
/** 16 sp in a flat pill (the desktop's field), 15 sp in the island's (the mini player's title). */
@Composable
private fun searchSize() = if (LocalFlatPill.current != null) 16.sp else 15.sp

/**
 * Search's pill, the mini player's sibling: the island's surface (its fill, the hairline in the dark themes or one
 * soft shadow in light), 56 dp, fully round, the glass where the mini player's cover sits and the words where its
 * title starts. [lit] how lit its glass is (0 muted, 1 full), [glow] how much a pull has lit its surface (brighter in the
 * dark themes, lifted on a deeper shadow in light);
 * both read in drawing. [inner] goes on the surface inside its drawing (a click and its ripple, clipped to the pill).
 */
@Composable
fun SearchPill(
    modifier: Modifier = Modifier,
    lit: () -> Float,
    glow: () -> Float = { 0f },
    inner: Modifier = Modifier,
    /** The desktop's flat pill ([HOME_PILL_H]): Home's, and the field at the top it opens into. */
    flat: Boolean = false,
    /** How much of the flat pill's accent ring shows (search's open field has it whole). */
    ring: () -> Float = { 0f },
    glyph: StillGlyph = StillGlyph.Search,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val th = LocalStill.current
    Row(
        modifier.fillMaxWidth().height(if (flat) HOME_PILL_H else SEARCH_FIELD_H)
            // Its own layer: the light changing while pulled redraws the field alone, not the page around it.
            .graphicsLayer {}
            .drawBehind {
                val r = th.pillRadius(size.height / 2f)
                val g = glow()
                if (flat) {
                    drawRoundRect(homePillFill(th, g), cornerRadius = CornerRadius(r))
                    val a = ring().coerceIn(0f, 1f)
                    if (a > 0.001f) {
                        val w = 1.dp.toPx()
                        drawRoundRect(
                            th.c.accent.copy(alpha = 0.55f * a), Offset(w / 2f, w / 2f), androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                            CornerRadius(r - w / 2f), style = androidx.compose.ui.graphics.drawscope.Stroke(w),
                        )
                    }
                    return@drawBehind
                }
                // Lit: a step brighter in the dark themes; in light, where white can't brighten, its shadow deepens (lifted) instead of greying it.
                drawIsland(th, Offset.Zero, size, r, lift = if (th.dark) 1f else 1f + 1.2f * g)
                if (th.dark && g > 0.001f) drawRoundRect(th.c.text.copy(alpha = 0.06f * g), cornerRadius = CornerRadius(r))
            }
            .then(inner)
            .padding(start = if (flat) HOME_GLASS_START else SEARCH_GLASS_START, end = if (flat) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val glass = if (flat) HOME_GLASS else 22.dp
        Box(Modifier.size(if (flat) HOME_GLASS else SEARCH_GLASS_SLOT), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, th.c.muted, glass)
            GlyphIcon(glyph, th.c.text, glass, Modifier.graphicsLayer { alpha = lit() })
        }
        Spacer(Modifier.width(if (flat) HOME_TEXT_START - HOME_GLASS_START - HOME_GLASS else SEARCH_TEXT_START - SEARCH_GLASS_START - SEARCH_GLASS_SLOT))
        if (flat) androidx.compose.runtime.CompositionLocalProvider(LocalFlatPill provides homePillFill(th, 0f)) { content() } else content()
    }
}

/** How much of the typed words shows while search over a page is [k] open: whole from 0.8, gone by 0.4, so closing takes them along. */
internal fun typedAlpha(k: Float) = ((k - 0.4f) / 0.4f).coerceIn(0f, 1f)
/** The hint coming back in their place: from 0.45 down, whole by 0.15, so the field lands in Home's pill as the pill itself. */
internal fun hintAlpha(k: Float) = ((0.45f - k) / 0.3f).coerceIn(0f, 1f)
/** The trailing control: whole from 0.8, gone by 0.3 (Home's pill has none). */
internal fun trailingAlpha(k: Float) = ((k - 0.3f) / 0.5f).coerceIn(0f, 1f)

/** What a search field last drew, for tests: the typed words', the hint's and the control's alpha, and how much the control is Clear (1) rather than Close (0). */
internal object SearchFieldSeen { var typed = -1f; var hint = -1f; var control = -1f; var clearness = -1f; var ghost = -1f }

/**
 * The words being searched and the one control at the pill's end. Takes the focus (and asks for the keyboard)
 * when search wants it ([Ui.wantFocus]). Every search field is this one.
 *
 * The control: with words in the field it clears them (a small filled disc with a cross, the way fields clear
 * everywhere), the words fading out quickly where they stood while the field is already empty, so typing on is
 * never held up. Empty, it morphs into a plain cross that closes search ([close]; none in the Search tab, where it
 * fades away). A tap on it while a clear still fades does nothing, so a double tap on Clear never closes search.
 * [k]: how open search over a page is; closing takes the words along with it and brings the hint back, so the
 * field lands in Home's pill looking exactly like it.
 */
@Composable
fun SearchFieldText(ui: Ui, modifier: Modifier = Modifier, close: (() -> Unit)? = null, k: (() -> Float)? = null) {
    val th = LocalStill.current
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    // Focus alone does nothing when the field kept its focus after the keyboard was put away (back): ask for the keyboard too.
    LaunchedEffect(ui.wantFocus) {
        if (!ui.wantFocus) return@LaunchedEffect
        if (runCatching { focus.requestFocus() }.isFailure) { androidx.compose.runtime.withFrameNanos { }; runCatching { focus.requestFocus() } }
        keyboard?.show()
        ui.wantFocus = false
    }
    val q = ui.query
    val typedStyle = searchTyped()
    val hintStyle = searchHint()
    // The words a clear took away, fading where they stood (1 whole, 0 gone); the field itself is empty at once.
    var ghost by remember { mutableStateOf("") }
    var ghostEnd by remember { mutableStateOf(false) }
    val ghostK = remember { androidx.compose.animation.core.Animatable(0f) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    var boxW by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // 1 while there are words (the control clears), 0 empty (it closes): a quick morph between the two.
    val clearT = remember { androidx.compose.animation.core.Animatable(if (q.isNotEmpty()) 1f else 0f) }
    LaunchedEffect(q.isNotEmpty()) { clearT.animateTo(if (q.isNotEmpty()) 1f else 0f, androidx.compose.animation.core.tween(180, easing = StillTokens.easeOut)) }
    val typed = { k?.let { typedAlpha(it()) } ?: 1f }

    fun clear() {
        val old = ui.query
        ghostEnd = measurer.measure(old, typedStyle, maxLines = 1, softWrap = false).size.width > boxW
        ghost = old
        ui.query = ""
        runCatching { focus.requestFocus() }
        scope.launch {
            ghostK.snapTo(1f)
            ghostK.animateTo(0f, androidx.compose.animation.core.tween(260, easing = StillTokens.easeOut))
            ghost = ""
        }
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).onSizeChanged { boxW = it.width }, contentAlignment = Alignment.CenterStart) {
            // The hint: there while empty (coming in as a clear's words go), and over a page always, coming in as closing takes the words.
            if (q.isEmpty() || k != null) BasicText(
                stringResource(R.string.search_hint),
                Modifier.graphicsLayer {
                    val a = if (ui.query.isEmpty()) ((0.45f - ghostK.value) / 0.45f).coerceIn(0f, 1f) else k?.let { hintAlpha(it()) } ?: 0f
                    alpha = a; SearchFieldSeen.hint = a
                },
                maxLines = 1, style = hintStyle,
            )
            if (ghost.isNotEmpty()) BasicText(
                ghost,
                Modifier.fillMaxWidth().clipToBounds()
                    .wrapContentWidth(if (ghostEnd) Alignment.End else Alignment.Start, unbounded = true)
                    .graphicsLayer {
                        val a = ((ghostK.value - 0.35f) / 0.65f).coerceIn(0f, 1f) * typed()
                        alpha = a; SearchFieldSeen.ghost = a
                    },
                maxLines = 1, softWrap = false, style = typedStyle,
            )
            BasicTextField(
                q,
                {
                    // Pasted in one go: a profile, a pile of links, or without a home any list, has its own page.
                    if (ui.imports.tookPaste(ui.query, it)) return@BasicTextField
                    if (it != ui.query) app.still.music.Perf.start("search")
                    // Typing on while a clear's words still fade: they go at once.
                    if (ghost.isNotEmpty() && it.isNotEmpty()) { ghost = ""; scope.launch { ghostK.snapTo(0f) } }
                    ui.query = it
                },
                Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { ui.fieldFocused = it.isFocused }.graphicsLayer { val a = typed(); alpha = a; SearchFieldSeen.typed = a },
                singleLine = true,
                textStyle = typedStyle,
                cursorBrush = SolidColor(th.c.text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); ui.imports.submit() }),
            )
        }
        val clears = q.isNotEmpty()
        SearchTrailing(
            clearness = { clearT.value * typed() },
            alpha = { (k?.let { trailingAlpha(it()) } ?: 1f) * (if (close == null) clearT.value else 1f) },
            description = stringResource(if (clears || close == null) R.string.clear_search else R.string.search_close),
            enabled = clears || close != null,
        ) {
            when {
                ui.query.isNotEmpty() -> clear()
                // A second tap of a double tap on Clear: the clear is still fading, search stays open.
                ghostK.isRunning -> Unit
                else -> close?.invoke()
            }
        }
    }
}

/**
 * The one control at a search pill's end, 48 dp like the mini player's buttons: [clearness] 1 is Clear (a small
 * muted disc with a cross cut into it), 0 Close (a plain cross in the text colour), morphing in between. Read in drawing.
 */
@Composable
private fun SearchTrailing(clearness: () -> Float, alpha: () -> Float, description: String, enabled: Boolean, onClick: () -> Unit) {
    val th = LocalStill.current
    val cut = LocalFlatPill.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp)
            .graphicsLayer { val a = alpha(); this.alpha = a; SearchFieldSeen.control = a }
            .pressable(source, StillTokens.pressScale).clip(CircleShape)
            .then(
                if (enabled) Modifier.clickable(source, StillRipple, role = Role.Button, onClick = onClick).semantics { contentDescription = description }
                else Modifier.clearAndSetSemantics { },
            ),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
            val c = clearness().coerceIn(0f, 1f)
            SearchFieldSeen.clearness = c
            if (c > 0.001f) drawCircle(th.c.muted.copy(alpha = th.c.muted.alpha * c), radius = (6.dp + 3.dp * c).toPx())
            val half = (5.5.dp + (3.25f - 5.5f).dp * c).toPx()
            val stroke = (1.8.dp + (1.6f - 1.8f).dp * c).toPx()
            val color = th.c.text.mix(cut ?: th.island.copy(alpha = 1f), c)
            val o = center
            drawLine(color, o + Offset(-half, -half), o + Offset(half, half), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, o + Offset(half, -half), o + Offset(-half, half), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}


/** What search shows for [Ui.query]: Recent before typing; artists, albums, songs, songs that sound like it, then what a source finds. */
@Composable
fun SearchResults(ui: Ui, list: androidx.compose.foundation.lazy.LazyListState, modifier: Modifier = Modifier, top: androidx.compose.ui.unit.Dp = 0.dp, holdIme: () -> Boolean = { false }) {
    val snap = ui.library.now
    val deck = ui.deck
    val q = ui.query

    // Keep music links out of ordinary search, including searches through third party plugins.
    if (MusicLink.looksLikeLink(q)) {
        val link = remember(q) { MusicLink.parse(q) }
        val side = LocalFrame.current.side
        LazyColumn(modifier, list, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = side, end = side, top = top)) {
            item(key = "import") {
                if (link != null) ImportCard(ui.imports, link)
                else {
                    SectionHeader(stringResource(R.string.bring_title))
                    Note(stringResource(linkHint(q)))
                }
            }
            item(key = "end") { EndRoom() }
            item(key = "ime") { ImeRoom(holdIme) }
        }
        return
    }

    fun keep(e: Recent.Entry) = Recent.opened(e)

    val words = remember(q) { fold(q).split(' ').filter { it.isNotBlank() } }
    // The library's folded text is worked out once (Snapshot.searchText, warmed at start); a keystroke only looks through it.
    val local = remember(words, snap) {
        if (words.isEmpty()) emptyList() else {
            val text = snap.searchText
            val first = ArrayList<Track>(); val rest = ArrayList<Track>()
            for (i in text.indices) {
                val (h, title) = text[i]
                if (words.all { it in h }) (if (title.startsWith(words[0])) first else rest) += snap.shown[i]
                if (first.size >= 30) break
            }
            (first + rest).take(30)
        }
    }
    val artists = remember(words, snap) {
        if (words.isEmpty()) emptyList() else snap.artists.asSequence().filter { a -> a.name.isNotBlank() && words.all { it in a.folded } }.take(3).toList()
    }
    // Albums by their name and artist, folded once a library.
    val albumText = remember(snap) { lazy { snap.albums.map { fold(it.name + " " + it.artist) } } }
    val albums = remember(words, snap) {
        if (words.isEmpty()) emptyList() else {
            val text = albumText.value
            snap.albums.indices.asSequence().filter { i -> snap.albums[i].name.isNotBlank() && words.all { it in text[i] } }.map { snap.albums[it] }.take(3).toList()
        }
    }
    val heard = rememberSoundHits(q, local)
    var web by remember { mutableStateOf<WebFound?>(null) }
    // Found by the home or a plugin on this phone, as Settings, Where music comes from says (Sources).
    val canFind = app.still.music.Sources.canFind
    LaunchedEffect(q, canFind) {
        val text = q.trim()
        if (text.length < 2 || !canFind) { web = null; return@LaunchedEffect }
        delay(420)
        web = WebFound(text, null, false, web?.source)
        val r = withContext(Dispatchers.IO) { runCatching { Web.find(text) } }
        web = WebFound(text, r.getOrNull()?.songs, r.isFailure, r.getOrNull()?.source ?: web?.source)
    }

    val recent = rememberRecent()

    app.still.music.DrawnMark("search", q)
    val searchName = stringResource(R.string.search_results)

    val side = LocalFrame.current.side
    LazyColumn(modifier, list, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = side, end = side, top = top)) {
        if (words.isEmpty()) {
            recentRows(recent, ui)
        } else {
            if (artists.isNotEmpty()) items(artists, key = { "a:" + it.name }) { a ->
                val cover = a.cover
                NavRow(a.name, "${stringResource(R.string.artist)} · ${songsText(a.tracks.size)}", { keep(Recent.Entry.artist(a.name)); ui.push(Route.Artist(a.name)) }, press = RowPress) { SongCover(cover, 48.dp, shape = CircleShape) }
            }
            if (albums.isNotEmpty()) items(albums, key = { "al:" + it.key }) { al ->
                val cover = al.tracks.firstOrNull { it.hasCover } ?: al.tracks[0]
                NavRow(al.name, listOf(stringResource(R.string.album), al.artist).filter { it.isNotBlank() }.joinToString(" · "), { keep(Recent.Entry.album(al.key)); ui.push(Route.Album(al.key)) }, press = RowPress) { SongCover(cover, 48.dp, radius = Corners.ROW) }
            }
            if (local.isNotEmpty()) {
                item(key = "local-h") { SectionHeader(stringResource(R.string.songs)) }
                itemsIndexed(local, key = { _, t -> "l:" + t.id }, contentType = { _, _ -> "song" }) { i, t -> SongRow(t, { keep(Recent.Entry.song(t.id)); deck.play(local.ids(), i, searchName) }) }
            }
            soundHitRows(q, heard, { t -> keep(Recent.Entry.song(t.id)) }, ui)
            val w = web
            item(key = "web-h") { SectionHeader(w?.source?.let { stringResource(R.string.web_from, it) } ?: stringResource(R.string.web_found)) }
            when {
                // Nowhere to find songs (once this phone's plugins were looked for): say how to get some.
                !canFind && app.still.music.plugins.PluginHost.looked -> item(key = "web-off") { Note(stringResource(R.string.web_no_source)) }
                // Looking: rows like the ones to come, in skeleton; the found songs fade in over them.
                w == null || w.q != q.trim() || (w.songs == null && !w.failed) -> items(4, key = { "web-looking:$it" }) { i ->
                    val looking = stringResource(R.string.web_looking)
                    SongRowSkeleton(i, Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = androidx.compose.animation.core.tween(180, easing = StillTokens.easeOut))
                        .semantics { if (i == 0) contentDescription = looking })
                }
                w.failed -> item(key = "web-down") { Note(stringResource(R.string.web_not_answering)) }
                w.songs.isNullOrEmpty() -> item(key = "web-none") { Note(stringResource(R.string.no_results)) }
                else -> items(w.songs, key = { "w:" + it.id }) { x ->
                    Box(Modifier.animateItem(fadeInSpec = androidx.compose.animation.core.tween(240, easing = StillTokens.easeOut), placementSpec = null, fadeOutSpec = null)) { WebRow(x, w.songs, w.source) { keep(Recent.Entry.found(x)) } }
                }
            }
        }
        item(key = "end") { EndRoom() }
        // Over a page the keyboard may stand over the last rows: room to scroll them above it.
        item(key = "ime") { ImeRoom(holdIme) }
    }
}

/**
 * Room for the keyboard under the last row, as tall as the keyboard stands. While [hold] it only grows: the keyboard
 * going away then leaves the list as it was, instead of shrinking it under rows scrolled to their end.
 */
@Composable
private fun ImeRoom(hold: () -> Boolean) {
    val ime = androidx.compose.foundation.layout.WindowInsets.ime
    val held = remember { IntArray(1) }
    Spacer(
        Modifier.fillMaxWidth().layout { m, c ->
            val now = ime.getBottom(this)
            val h = if (hold()) maxOf(held[0], now) else now
            held[0] = h
            val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, h))
            layout(p.width, p.height) { p.place(0, 0) }
        },
    )
}

/** A song a music source found: tap listens (streamed while it arrives, not kept), the arrow keeps it. */
@Composable
internal fun WebRow(x: WebSong, found: List<WebSong>, source: String?, searched: () -> Unit) {
    val feel = LocalFeel.current
    val ui = LocalUi.current
    val th = LocalStill.current
    val snap = ui.library.now
    val id = remember(x, snap) { Previews.idOf(x) }
    val t: Track = snap.track(id) ?: return
    val kept = !t.preview
    // Kept while this row shows: its check is drawn in; kept from the start it is simply there.
    val keptBefore = remember(id) { kept }
    val busy = Web.getting[id] == true
    val got = stringResource(R.string.web_got, x.title)
    val failed = stringResource(R.string.web_failed, x.title)
    SongRow(
        t,
        onPlay = { searched(); Web.play(found, x, ui.deck, source) },
        onDown = { if (!kept) Web.warm(x) },
        subtitle = listOfNotNull(x.artist.ifBlank { null }, x.album.ifBlank { null }).joinToString(" · "),
        explicit = x.explicit,
        trailing = {
            when {
                kept -> {
                    val inLib = stringResource(R.string.in_library)
                    Box(Modifier.size(48.dp).semantics { contentDescription = inLib }, contentAlignment = Alignment.Center) { DrawnCheck(!keptBefore, th.c.muted, 20.dp) }
                }
                busy -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner(th.c.muted, 20.dp) }
                else -> IconButton(stringResource(R.string.get_song), { searched(); Web.get(x) { r -> feel?.play(if (r != null) Tap.Confirm else Tap.Reject); Toasts.show(if (r != null) got else failed) } }, size = 48.dp, nudgeY = 2.dp) {
                    GlyphIcon(StillGlyph.Get, th.c.text, 21.dp)
                }
            }
        },
    )
}

/* ------------------------------------------------------------------ pull down to search */

/**
 * A page that a pull down at its top searches from: it follows the pull in drawing only (the lists' touch
 * keeps its place under the finger; a moved layer would feed the pull back into itself), as its own layer,
 * so a frame of the pull redraws nothing but this one translation. Each first finger tells the pull a new
 * touch began, so a scroll that runs into the top on its way never turns into a pull.
 */
internal fun Modifier.searchPull(pull: SearchPull): Modifier = this
    .drawWithContent { SearchSeen.page = pull.offset; translate(top = pull.offset) { this@drawWithContent.drawContent() } }
    .graphicsLayer {}
    .nestedScroll(pull)
    .pointerInput(pull) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.any { it.changedToDownIgnoreConsumed() } && e.changes.count { it.pressed } == 1) pull.touched()
                // A finger lifted with the page still pulled and no fling to settle it (a drag cancelled by the system): let it go here.
                if (e.changes.none { it.pressed }) pull.lifted()
            }
        }
    }

/**
 * How much of its way to the field's place at the top Home's pill has risen at the threshold (a little more past
 * it, on the pull's weight, up to half again). The rest of the way it travels once let go, the same way on.
 */
internal const val PILL_RISE = 0.35f

/** How far Home's pill has risen (px) with the page [reached] of the threshold down, its whole way to the field's place being [way] px. */
internal fun homePillRise(way: Float, reached: Float) = way.coerceAtLeast(0f) * PILL_RISE * reached

/**
 * Home's pull to search (two pages). While pulled, the page under Home's head follows the finger, the pill rises
 * toward where the field will stand and the head steps aside; past the threshold and let go (or flicked down), search
 * opens out of the pill from where it rose to, at the speed it was rising, and the page stays where the pull left
 * it, under search's ground, until search covers it.
 */
@Composable
internal fun rememberHomePull(ui: Ui): SearchPull {
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val fieldTop = androidx.compose.runtime.rememberUpdatedState(with(density) { searchFieldTop().toPx() })
    val pull = remember(density) {
        val holder = arrayOfNulls<SearchPull>(1)
        val threshold = with(density) { PULL_THRESHOLD.toPx() }
        SearchPull(
            scope, threshold, with(density) { PULL_REACH.toPx() }, with(density) { SHEET_FLING_DP.dp.toPx() }, with(density) { PULL_FLICK.toPx() },
            holds = true,
            arm = { on -> Tactile.play(view, if (on) Tap.Arm else Tap.Disarm) },
            fire = { pageSpeed ->
                val p = holder[0]
                val way = (ui.searchFrom?.top ?: fieldTop.value) - fieldTop.value
                val rise = homePillRise(way, p?.reached ?: 0f)
                ui.searchLift = -rise
                ui.searchPulled = true
                ui.searchFromPill = true
                // The field carries on at the speed the pill was rising: its way is the square of what is left of the
                // opening, so at the start it covers twice what is left per whole opening.
                val left = way - rise
                val rising = if ((p?.reached ?: 0f) < 1.5f) pageSpeed * way.coerceAtLeast(0f) * PILL_RISE / threshold else 0f
                ui.openSearch(SearchAt.Top, if (left > 1f) rising / (2f * left) else 0f)
            },
            scrolled = { },
        ).also { holder[0] = it }
    }
    // The page held where the pull left it: back in place once search covers it (unseen), or back up with a close begun before that.
    LaunchedEffect(pull) {
        snapshotFlow { (ui.searchK.value >= 0.999f) to (ui.searchClosing || !ui.searching) }.collect { (covered, leaving) ->
            if (covered) pull.drop() else if (leaving) pull.letGo()
        }
    }
    return pull
}

/** How visible Home's head is with search over Home [k] open: it steps aside for the field rising into its place, gone by half open (and back from there closing). */
internal fun headAlpha(k: Float) = 1f - (k / 0.5f).coerceIn(0f, 1f)

/** How visible Home's head is [progress] of the way to the pull's threshold: gone by 60 %, so the tick finds the pill alone. */
internal fun headPullAlpha(progress: Float) = 1f - (progress / 0.6f).coerceIn(0f, 1f)

/**
 * Home's head (two pages): pulled, it keeps out of the page's way and goes up with the pill, the same distance above
 * it, fading as it goes (so the two never overlap); it is gone before the threshold. Search opening, it stays
 * aside for the field rising into its place ([headAlpha]). [fieldTop]: where the field stands open (root px).
 */
internal fun Modifier.homeHeadPull(ui: Ui, pull: SearchPull?, fieldTop: Float): Modifier = if (pull == null) this else graphicsLayer {
    val way = (ui.searchFrom?.top ?: fieldTop) - fieldTop
    translationY = -pull.offset - homePillRise(way, pull.reached)
    val k = if (ui.searchAt == SearchAt.Top) ui.searchK.value.coerceIn(0f, 1f) else 0f
    alpha = headPullAlpha(pull.progress) * headAlpha(k)
    SearchSeen.head = alpha
}

/**
 * Home's search pill (two pages), the desktop's: the glass, "Search music" and Freeplay at its end. Pulled, it keeps out
 * of the page's way and rises toward the field's place at the top, its glass lighting as the pull goes on and the whole
 * pill lighting up at the threshold (its fill a step up, the field's accent ring), with the tick; tapped or let go past
 * it, search opens out of it ([SearchOverPage]). Freeplay is its own button: a tap there plays and never opens search.
 * While search is open over Home the pill is search's own field, so this one steps aside.
 */
@Composable
internal fun HomeSearchPill(ui: Ui, pull: SearchPull, freeplay: (() -> Unit)?, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 1f else 0f, androidx.compose.animation.core.tween(if (pressed) StillTokens.pressInMs else StillTokens.pressOutMs, easing = StillTokens.easeOutStrong), label = "pill",
    )
    val name = stringResource(R.string.tab_search)
    val fieldTop = with(LocalDensity.current) { searchFieldTop().toPx() }
    SearchPill(
        modifier.widthIn(max = HOME_PILL_MAX)
            .onGloballyPositioned { c -> ui.searchFrom = androidx.compose.ui.geometry.Rect(c.positionInRoot(), c.size.toSize()) }
            .graphicsLayer {
                val way = (ui.searchFrom?.top ?: fieldTop) - fieldTop
                translationY = -pull.offset - homePillRise(way, pull.reached)
                SearchSeen.pill = translationY + pull.offset
                alpha = if (ui.searchAt == SearchAt.Top && ui.searching) 0f else 1f
            }
            .pressable(source, StillTokens.rowPressScale)
            .testTag("searchPill"),
        flat = true,
        lit = { 0.6f * pull.progress + 0.4f * pull.armedness },
        glow = { maxOf(pull.armedness, press) },
        ring = { pull.armedness },
        // Clipped inside the surface's drawing, so the ripple keeps to the pill.
        inner = Modifier.clip(pillShape())
            .clickable(source, StillRipple, role = Role.Button) { ui.searchLift = 0f; ui.searchPulled = false; ui.searchFromPill = true; ui.openSearch(SearchAt.Top) }
            .semantics { contentDescription = name },
    ) {
        BasicText(stringResource(R.string.search_hint), Modifier.weight(1f), maxLines = 1, style = searchHint())
        if (freeplay != null) FreeplayChip(freeplay)
    }
}

/**
 * Freeplay at the end of Home's pill (the desktop's `.home-search .pill.freeplay`): 36 dp, fully round, the text colour
 * at 9 % with the words in the text colour, a 14 dp play mark; pressed it turns over (the text colour filled, the words
 * in the page's colour). [onClick] null: only its picture (the field at the top carries it as it lands), no button.
 */
@Composable
internal fun FreeplayChip(onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val turn by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 1f else 0f, androidx.compose.animation.core.tween(if (pressed) StillTokens.pressInMs else StillTokens.pressOutMs, easing = StillTokens.easeOutStrong), label = "freeplay",
    )
    FreeplaySeen.turn = turn
    val text = th.c.text.copy(alpha = 1f)
    val fg = srgbMix(text, th.canvas, turn)
    Row(
        modifier.height(36.dp)
            .then(if (onClick != null) Modifier.pressable(source, StillTokens.pressScale) else Modifier)
            .clip(pillShape())
            .drawBehind { drawRect(text.copy(alpha = 0.09f + 0.91f * turn)) }
            .then(
                if (onClick != null) Modifier.clickable(source, null, role = Role.Button, onClick = onClick).testTag("freeplay")
                else Modifier.clearAndSetSemantics { },
            )
            .padding(start = 12.dp, end = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayMark(fg, 14.dp)
        Spacer(Modifier.width(6.dp))
        BasicText("Freeplay", maxLines = 1, style = ThemeType.label.copy(color = fg, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(600)))
    }
}

/** How far the last Freeplay drawn had turned over (1 pressed), for tests. */
internal object FreeplaySeen { var turn = -1f }

/** A filled play triangle with soft corners (Still's play glyph, filled): Freeplay's mark. */
@Composable
internal fun PlayMark(color: Color, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val u = this.size.width / 24f
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(8.5f * u, 5.5f * u); lineTo(8.5f * u, 18.5f * u); lineTo(18.5f * u, 12f * u); close() }
        drawPath(p, color)
        drawPath(p, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2.4f * u, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/**
 * How far the page must come down (after the pull's weight) to open search: 44 dp, about 75 dp of finger (it was
 * 56 dp, about 104 dp, which felt like work). And how far it could ever go.
 */
internal val PULL_THRESHOLD = 44.dp
internal val PULL_REACH = 200.dp
/** A flick down at the sheets' fling speed opens search short of the threshold, once the page has come this far. */
internal val PULL_FLICK = 12.dp
/** The pull's give: 1 at the start, so it follows the finger, then heavier (iOS's rubber band, c = 0.75). */
private const val PULL_GIVE = 0.75f
/** The pull's rubber band: how far the page has come for [x] px of finger, never past [reach]. */
private fun pullBand(x: Float, reach: Float) = reach * (1f - 1f / (x * PULL_GIVE / reach + 1f))
/** The finger's way for a page [y] px along the band. */
private fun pullUnband(y: Float, reach: Float) = if (y <= 0f) 0f else (reach / PULL_GIVE) * (1f / (1f - (y / reach).coerceAtMost(0.98f)) - 1f)
/** How much the page moves for each px of finger at this point of the pull. */
private fun pullGive(x: Float, reach: Float) = PULL_GIVE / ((x * PULL_GIVE / reach + 1f).let { it * it })
/** Settling back: critically damped, slow enough to be seen (ω 18, about 0.35 s), started at the finger's speed. */
private val pullSpring = spring<Float>(dampingRatio = 1f, stiffness = 18f * 18f, visibilityThreshold = 0.5f)
/** The pill lighting up at the threshold: Still's drop spring (ω 24, critically damped), so the tick is seen as well as felt. */
private val armSpring = spring<Float>(dampingRatio = 1f, stiffness = StillTokens.dropSpring.stiffness, visibilityThreshold = 0.002f)

/**
 * Pull down to search (like iOS's Spotlight and Apple Music): at the top of the list, a pull down moves the page
 * with growing weight. Only a touch that began with the list at its top pulls: a drag that scrolls the list on its
 * way to the top stays a scroll, and so does a fling. Past the threshold it ticks once (and once more, softly, if
 * you go back above it) and [armedness] springs to 1; let go there, or flick down, and it fires. Short of it the
 * page springs back from the finger's speed. With [holds] (Home), fired, the page stays where it is for search to
 * cover ([drop] puts it back unseen, [letGo] brings it back up); without (the Search tab), it springs back too.
 * Upward drags and any real scrolling put the keyboard away, as before.
 *
 * Everything the pull moves is read in drawing only (translation, the field's light), so it never recomposes the page.
 */
@androidx.compose.runtime.Stable
internal class SearchPull(
    private val scope: CoroutineScope,
    private val threshold: Float,
    private val reach: Float,
    private val flingPx: Float,
    private val flickPx: Float,
    private val holds: Boolean,
    private val arm: (Boolean) -> Unit,
    /** Fired, with the page's speed down at the release (px/s). */
    private val fire: (Float) -> Unit,
    private val scrolled: () -> Unit,
) : NestedScrollConnection {
    private var shown by mutableFloatStateOf(0f)
    /** How far the page is down now, px. */
    val offset: Float get() = shown
    /** 0 at rest, 1 at the threshold. */
    val progress: Float get() = (shown / threshold).coerceIn(0f, 1f)
    /** Like [progress], going on a little past the threshold with the pull's weight (at most 1.5). */
    val reached: Float get() = (shown / threshold).coerceIn(0f, 1.5f)
    private val lit = androidx.compose.animation.core.Animatable(0f)
    /** 0 short of the threshold, 1 past it: springs over at the tick. */
    val armedness: Float get() = lit.value

    private var raw = 0f // how far the finger has pulled, before the weight
    private var armed = false
    private var settle: Job? = null
    /** Fired and holding the page for search to cover. */
    private var held = false
    /** The list scrolled during this touch: it stays a scroll. */
    private var scrolledThisTouch = false

    private fun band(x: Float) = pullBand(x, reach)
    private fun unband(y: Float) = pullUnband(y, reach)
    private fun give(x: Float) = pullGive(x, reach)

    private val pulling get() = raw > 0f

    private fun setArmed(on: Boolean) {
        armed = on
        arm(on)
        scope.launch { lit.animateTo(if (on) 1f else 0f, armSpring) }
    }

    /** A first finger came down: a new touch, which may pull if the list is at its top. */
    fun touched() { scrolledThisTouch = false }

    /** The finger moves by dy (down is positive); returns what the pull took. */
    fun drag(dy: Float): Float {
        if (held) return 0f
        if (settle?.isActive == true) { settle?.cancel(); raw = unband(shown) } // caught while settling: carry on from where it is
        if (dy < 0f) scrolled()
        if (dy < 0f && !pulling) return 0f
        val before = raw
        raw = (raw + dy).coerceAtLeast(0f)
        shown = band(raw)
        if (!armed && shown >= threshold) setArmed(true)
        else if (armed && shown < threshold * 0.88f) setArmed(false)
        return raw - before
    }

    /** The finger let go at velocity v (px/s, down is positive). */
    fun release(v: Float) {
        if (!pulling && shown == 0f || held) return
        val speed = v * give(raw)
        val go = armed || (v > flingPx && shown >= flickPx)
        val from = shown
        raw = 0f
        armed = false
        settle?.cancel()
        if (go && holds) {
            // Search takes it from here: the pill is search's field now, the page stays put under its ground.
            held = true
            scope.launch { lit.snapTo(0f) }
            fire(speed.coerceAtLeast(0f))
            return
        }
        if (go) fire(speed)
        scope.launch { lit.animateTo(0f, armSpring) }
        // Fired, the page goes back up from where it is, never further down first.
        settle = scope.launch { animate(from, 0f, if (go) 0f else speed, pullSpring) { value, _ -> shown = value } }
    }

    /** Held for search: back in place at once (search covers the page). */
    fun drop() {
        if (!held) return
        held = false
        shown = 0f
    }

    /** Held for search, which is closing before it covered the page: the page comes back up into place. */
    fun letGo() {
        if (!held) return
        held = false
        settle?.cancel()
        settle = scope.launch { animate(shown, 0f, 0f, pullSpring) { value, _ -> shown = value } }
    }

    /** Every finger is up: a pull nobody released (no fling came) settles now. */
    fun lifted() {
        if (!pulling) return
        // The fling that normally ends a drag comes a moment after the finger lifts; only a pull still held after that is let go here.
        scope.launch { kotlinx.coroutines.delay(80); if (pulling) release(0f) }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (available.y < 0f) {
            scrolled()
            if (pulling || settle?.isActive == true) return Offset(0f, drag(available.y))
        }
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f) { scrolled(); if (source == NestedScrollSource.UserInput) scrolledThisTouch = true }
        if (source == NestedScrollSource.UserInput && available.y > 0f && !scrolledThisTouch) return Offset(0f, drag(available.y))
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulling) return Velocity.Zero
        release(available.y)
        return available // the list does not fling while the page settles
    }
}

/* ------------------------------------------------------------------ swipe search closed */

/**
 * How far search must be moved away (after the band's weight) to close: less than the pull's 56 dp, since the field
 * sits under the clock with little room above it (36 dp is about 58 dp of finger), and the bar at the bottom with less
 * below it (28 dp, about 43 dp). A flick closes from anywhere.
 */
internal val CLOSE_THRESHOLD = 36.dp
internal val CLOSE_THRESHOLD_BAR = 28.dp
/** How much of the opening a finger gives up per threshold of travel, at first (the results follow it 1:1 at this scale). */
internal const val CLOSE_SPAN = 0.25f
/** The most a finger alone takes search toward closed: its give grows heavier on the way there. */
private const val CLOSE_MOST = 0.5f
/** How much of the opening the back gesture takes along while it is held. */
internal const val BACK_SPAN = 0.3f
/** Opening, the results come up from this far below their place. */
internal val RESULTS_RISE = 24.dp
/** The page under search settles this far as search goes (rising into place under search at the top, sinking under the bar's). */
internal val UNDER_SETTLE = 12.dp

/**
 * Search's motion, all of it from one progress ([Ui.searchK], 0 closed, 1 open) and the path it takes
 * ([Ui.searchOpenPath], 1 opening, 0 closing). Every part moves one way only on either path, so a release, a
 * flick or the X button only carries on along the curve the finger was on.
 *
 * Opening: the ground covers the page, the results rise into place under it, the field rises out of Home's pill.
 * Closing: the results lift off the way the finger sends them and fade, the ground thins, the field settles down
 * into Home's pill (slow out of the top, so a finger moving the results leaves it about where it is), and the
 * page rises the last [UNDER_SETTLE] into place underneath.
 */
internal object SearchMotion {
    /** The field's share of its way to the pill, closed by [u] (0 open, 1 closed). */
    fun field(u: Float): Float { val x = u.coerceIn(0f, 1f); return x * x }
    /** The results' alpha: they fade in late opening and are gone well before closed. */
    fun results(k: Float) = ((k - 0.45f) / 0.55f).coerceIn(0f, 1f)
    /** The ground's alpha: ahead of the results opening; closing, only a hint of the page while a finger holds it at the threshold (0.8 open), the page whole by 0.1. */
    fun ground(k: Float, open: Float) = open * (k / 0.55f).coerceIn(0f, 1f) + (1f - open) * ((k - 0.1f) / 0.75f).coerceIn(0f, 1f)
    /** Where the results are drawn (px, down positive): [rise] below opening, [leave] per opening away closing. */
    fun shift(k: Float, open: Float, rise: Float, leave: Float): Float {
        val u = 1f - k.coerceIn(0f, 1f)
        return open * rise * u + (1f - open) * leave * u
    }
}

/** Where search's parts were last drawn (px), for tests that follow them frame by frame. */
internal object SearchSeen { var field = 0f; var results = 0f; var under = 0f; var ground = 0f; var page = 0f; var head = 1f; var pill = 0f; var freeplay = -1f }

/**
 * The page under search settles into place as search goes ([UNDER_SETTLE]). Moved in drawing only, so its places
 * (Home's pill, where the field goes back to) stay where they rest; its content is its own layer, so a frame redraws nothing else.
 */
internal fun Modifier.searchUnder(ui: Ui): Modifier = this
    .drawWithContent {
        val y = (if (ui.searchAt == SearchAt.Top) 1f else -1f) * UNDER_SETTLE.toPx() * ui.searchK.value.coerceIn(0f, 1f)
        SearchSeen.under = y
        translate(top = y) { this@drawWithContent.drawContent() }
    }
    .graphicsLayer {}

/**
 * Swipe up to close search (down for the field in the bar): the pull that opened it, backwards. The finger takes
 * search's progress itself ([Ui.searchK]) through the pull's rubber band, so the results follow it 1:1 at first and
 * heavier on, and everything else is wherever that progress puts it ([SearchMotion]); the keyboard goes as soon as
 * the finger moves. At [CLOSE_THRESHOLD] it ticks once (once more, softly, if you go back); let go there, or flick
 * that way at the sheets' 900 dp/s, and the same progress carries on closed at the finger's speed. Short of it, it
 * springs back open along the same path.
 *
 * A finger on the field drags it always ([searchCloseDrag]). On the results it scrolls them as before; only when
 * they already showed their end as the finger came down ([touched], [atEnd]) does an upward drag close instead (a
 * short Recent, results scrolled to the bottom, the empty room under short content). A drag or fling that reaches
 * the end on its way never closes, so reading down a long list can't close it by accident.
 */
@androidx.compose.runtime.Stable
internal class SearchClose(
    private val ui: Ui,
    private val scope: CoroutineScope,
    /** -1: closes upward (the field at the top), 1: downward (the field in the bar). */
    private val dir: Float,
    private val threshold: Float,
    private val reach: Float,
    private val flingPx: Float,
    private val arm: (Boolean) -> Unit,
    private val atEnd: () -> Boolean,
) : NestedScrollConnection {
    private var raw = 0f // the finger's way toward closing, before the weight
    private var armed = false
    private var k0 = 1f // the opening the finger took search at
    private var fromEnd = false
    /** px of the results' way per whole opening, at first. */
    private val span = threshold / CLOSE_SPAN

    /** A finger is moving search away. */
    val holding: Boolean get() = raw > 0f

    /** How much less open search is with the finger's way [shown] px (after the band): 1:1 with the results at first, never past [CLOSE_MOST]. */
    private fun drop(shown: Float) = CLOSE_MOST * (1f - kotlin.math.exp(-shown / (CLOSE_MOST * span)))
    /** How much less open per px of [shown], here. */
    private fun dropRate(shown: Float) = kotlin.math.exp(-shown / (CLOSE_MOST * span)) / span
    /** Armed at or under this opening (the threshold's), disarmed again over the other (a little short of it). */
    private val armAt = 1f - drop(threshold)
    private val disarmAt = 1f - drop(threshold * 0.88f)

    /** The first finger came down on search: whether the results show their end decides what an upward drag on them does. */
    fun touched() { fromEnd = atEnd() }

    /** The finger moves by dy px (down is positive); returns what the close took. */
    fun drag(dy: Float): Float {
        if (!ui.searching) return 0f
        val d = dy * dir // toward closing is positive
        if (!holding) {
            if (d <= 0f) return 0f
            // Taken from rest, or caught on its way: it carries on from where it is, on the closing path.
            ui.holdSearch()
            k0 = ui.searchK.value
            ui.closePath()
            armed = k0 <= armAt
            ui.hideKeyboard()
            ui.wantFocus = false
        }
        val before = raw
        raw = (raw + d).coerceAtLeast(0f)
        val k = (k0 - drop(pullBand(raw, reach))).coerceIn(0f, 1f)
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { ui.searchK.snapTo(k) }
        if (!armed && k <= armAt) { armed = true; arm(true) }
        else if (armed && k > disarmAt) { armed = false; arm(false) }
        if (raw == 0f) ui.glideSearch(1f) // back where it started: open again
        return (raw - before) * dir
    }

    /** The finger let go at velocity v (px/s, down is positive). */
    fun release(v: Float) {
        if (!holding) return
        val toward = v * dir
        val close = toward > flingPx || (armed && toward > -flingPx)
        // The finger's speed as opening per second (closing negative), the same rate the drag moved it at, so the progress
        // goes on at the speed it had; the glide keeps it to what lands without passing.
        val kv = -toward * pullGive(raw, reach) * dropRate(pullBand(raw, reach))
        raw = 0f; armed = false
        if (close) ui.closeSearch(kv) else ui.glideSearch(1f, kv)
    }

    /** Every finger is up: a close nobody released (no fling came, a drag cancelled by the system) settles now. */
    fun lifted() {
        fromEnd = false
        if (!holding) return
        scope.launch { kotlinx.coroutines.delay(80); if (holding) release(0f) }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        // Held: the close takes the finger both ways until it lets go or comes back to rest.
        // From the end: the results have nothing more to show that way, so the close takes it before they do.
        if (holding || (fromEnd && available.y * dir > 0f)) return Offset(0f, drag(available.y))
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!holding) return Velocity.Zero
        release(available.y)
        return available // the results do not fling while search closes or settles
    }
}

/** A close for open search: [up] for the field at the top, else down for the field in the bar. [atEnd]: the results show their end. */
@Composable
internal fun rememberSearchClose(ui: Ui, up: Boolean, atEnd: () -> Boolean = { false }): SearchClose {
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val end by androidx.compose.runtime.rememberUpdatedState(atEnd)
    return remember(density, up) {
        SearchClose(
            ui, scope, if (up) -1f else 1f,
            with(density) { (if (up) CLOSE_THRESHOLD else CLOSE_THRESHOLD_BAR).toPx() }, with(density) { PULL_REACH.toPx() }, with(density) { SHEET_FLING_DP.dp.toPx() },
            arm = { on -> Tactile.play(view, if (on) Tap.Arm else Tap.Disarm) },
            atEnd = { end() },
        )
    }
}

/** Dragging this part of search closes it, whatever is under it (the field, the bar). Outside any layer that moves with it. */
internal fun Modifier.searchCloseDrag(close: SearchClose, enabled: Boolean = true): Modifier = composed {
    draggable(rememberDraggableState { close.drag(it) }, Orientation.Vertical, enabled = enabled, onDragStopped = { v -> close.release(v) })
}
