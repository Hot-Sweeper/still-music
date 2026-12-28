package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.PredictiveBackHandler
import android.view.View
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.testTag
import androidx.media3.common.Player
import app.still.music.Connect
import app.still.music.Deck
import app.still.music.Device
import app.still.music.RemoteVolume
import app.still.music.Lyrics
import app.still.music.LyricsReader
import app.still.music.QueueEntry
import app.still.music.R
import app.still.music.MediaControls
import app.still.music.Toasts
import app.still.music.Covers
import app.still.music.Previews
import app.still.music.Snapshot
import app.still.music.Track
import androidx.lifecycle.repeatOnLifecycle
import app.still.music.Web
import app.still.music.track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

private enum class Panel { None, Queue, Lyrics }

/**
 * Says when Now Playing is really on the screen (PlayerShown, docs/session.md): fully open, the activity in front, its
 * cover there (a slow one is not waited for long) and a frame with all of it handed to the screen.
 */
@Composable
private fun ShownPlayer(full: Boolean, t: Track, px: Int, view: View) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val song by androidx.compose.runtime.rememberUpdatedState(t)
    LaunchedEffect(full, lifecycle) {
        // Again after every pause, also the short one a new intent brings.
        if (full) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { try {
            kotlinx.coroutines.withTimeoutOrNull(400) { preloadCovers(listOf(song), px) }
            // One frame takes the picture in; the next one that reaches the screen has it.
            androidx.compose.runtime.withFrameNanos { }
            kotlinx.coroutines.withTimeoutOrNull(100) {
                kotlinx.coroutines.suspendCancellableCoroutine { c ->
                    val done = Runnable { view.post { if (c.isActive) c.resumeWith(Result.success(Unit)) } }
                    view.viewTreeObserver.registerFrameCommitCallback(done)
                    c.invokeOnCancellation { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.unregisterFrameCommitCallback(done) }
                    view.invalidate()
                }
            }
            app.still.music.PlayerShown.open = true
            kotlinx.coroutines.awaitCancellation()
        } finally { app.still.music.PlayerShown.open = false } }
    }
}

/** Now Playing held upright is at most this wide (dp), centred: a tablet held upright gets a phone's player, not a stretched one. */
private const val UPRIGHT_MAX = 560f

/**
 * The player, one surface in two sizes. Small, it sits above the tab bar
 * (or, with no bar, at the bottom on its own: the mini player); pulled up or tapped it grows into Now Playing, the
 * cover growing out of the mini player's cover, all of it following the
 * finger and released with the finger's speed. Pulled down it shrinks
 * back. Sideways on the cover, small or big, skips: the cover slides off
 * the deck and the next (or previous) one, waiting behind it, arrives
 * (CoverDeck.kt).
 */
@Composable
fun PlayerLayer(ui: Ui) {
    val deck = ui.deck
    val snap = ui.library.now
    val cur = snap.track(deck.currentId) ?: return
    val th = LocalStill.current
    val feel = LocalFeel.current
    val d = LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val islandBottomPx = with(d) { islandBottom().toPx() }
    // Where the pill sits (stacked over the bar, or beside it on a wide window) and whether Now Playing takes two columns (Frame.kt).
    val frame = LocalFrame.current
    val place = chromePlace(ui, player = true)
    // Base (a pack's layout): the pill flush on the tabs opens into a sheet over the dimmed page, or the whole screen.
    val base = baseLayout()
    val sheet = base.playerSheet
    val wide = frame.wide
    val view = androidx.compose.ui.platform.LocalView.current
    val displayCorner = remember(view) {
        view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
    }
    var panel by remember { mutableStateOf(Panel.None) }
    val panelK = remember { Animatable(0f) }
    // The queue rises under the finger (NowPlayingGestures.kt); buttons and back glide on the same spring.
    val motion = remember { PanelMotion(panelK, ui.scope, view) }
    motion.onOpen = { open -> panel = if (open) Panel.Queue else Panel.None }
    LaunchedEffect(panel) { motion.glideTo(if (panel == Panel.None) 0f else 1f) }
    LaunchedEffect(ui.panelAsked) {
        val asked = ui.panelAsked ?: return@LaunchedEffect
        when (asked) {
            "queue" -> panel = Panel.Queue
            "lyrics" -> panel = Panel.Lyrics
            else -> { panel = Panel.None; if (asked == "menu") ui.openPlayerMenu(cur) else if (asked == "device" && deck.canConnect) ui.devices = true }
        }
        ui.panelAsked = null
    }
    // Sliding the cover skips: a deck of covers in Now Playing and another in the mini player's pill (CoverDeck.kt).
    val blend = remember { CoverBlend(ui.scope, ui.reduced) }
    val bigDeck = remember { CoverDeck(ui.scope, view, blend) }
    val pinch = remember(cur.id) { CoverPinch(ui.scope) }
    // Speed and reverb under the controls: 1 in, 0 away. Hidden or shown from the menu, the row folds on the room spring.
    // Away while another device plays: they would change nothing here (app.js speedShows).
    val speedWanted = app.still.music.Speed.visible && app.still.music.Connect.remote == null
    val speedIn = remember { Animatable(if (speedWanted) 1f else 0f) }
    LaunchedEffect(speedWanted) {
        val goal = if (speedWanted) 1f else 0f
        if (ui.reduced || ui.expand.value <= 0f) speedIn.snapTo(goal) else speedIn.animateTo(goal, StillTokens.roomSpring.spec())
    }
    // The cover's double tap likes (a pack or you may choose otherwise, or nothing); a hold does nothing unless chosen (PackGestures).
    LocalPacks.current?.version
    val twice = PackGestures.of("cover.doubleTap", "like")
    val hold = PackGestures.of("cover.longPress", null)
    val coverRes = androidx.compose.ui.platform.LocalContext.current.resources
    val coverGestures = Modifier.pointerInput(pinch) { pinch.watch(this, { ui.reduced }) { ui.expand.value >= 1f } }
        .pointerInput(cur.id, twice, hold) {
            // A second tap undoes the immediate pause or play and does the double tap's action instead.
            coverTaps(
                onTap = { if (ui.expand.value >= 1f) { ui.deck.toggle(); feel?.play(Tap.Press) } },
                onDoubleTap = twice?.let { a -> { if (ui.expand.value >= 1f) { ui.deck.toggle(); PackGestures.run(ui, cur, a, coverRes, likeOnly = true); feel?.play(Tap.Confirm) } } },
                onLongPress = hold?.let { a -> { if (ui.expand.value >= 1f) { feel?.play(Tap.Long); PackGestures.run(ui, cur, a, coverRes) } } })
        }
        .semantics { customActions = listOfNotNull(twice, hold).distinct().map { a -> CustomAccessibilityAction(PackGestures.title(a)) { PackGestures.run(ui, cur, a, coverRes); true } } }
    val miniDeck = remember { CoverDeck(ui.scope, view, blend) }
    // What each side does: the next song and the one before, unless a pack or you chose otherwise (PackGestures).
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    LocalPacks.current?.version
    for ((dk, place) in listOf(bigDeck to "cover", miniDeck to "mini")) {
        dk.current = { deck.currentId }
        dk.sideAction = { side ->
            val trigger = when (place) {
                "cover" -> if (side > 0) "cover.swipeLeft" else "cover.swipeRight"
                else -> if (side > 0) "mini.swipeLeft" else "mini.swipeRight"
            }
            PackGestures.of(trigger, if (side > 0) "next" else "previous")
        }
        dk.around = { id -> deck.around(id).let { (b, a) -> sideSong(dk, -1, b, a) to sideSong(dk, 1, b, a) } }
        dk.onSkip = { dir ->
            // Said before the command, so the diary knows the cover was swiped (Touches.did).
            app.still.music.Touches.via(if (place == "cover") "cover" else "pill")
            if (dk.sideAction(dir) == "previous") deck.previousSong() else deck.next(expect = dk.skipTo)
        }
        dk.onAction = { name -> ui.library.now.track(deck.currentId)?.let { PackGestures.run(ui, it, name, res) } }
        dk.reduced = ui.reduced
    }
    miniDeck.omega = SkipOmega
    // The pill slides as a strip (cover and words together), giving up to 0.7 of a lane, as it always did.
    miniDeck.strip = true
    miniDeck.reach = 0.7f
    bigDeck.partner = miniDeck
    miniDeck.partner = bigDeck
    // Settings, Cover light, Player: the song's cover, blurred, behind Now Playing, as Glow or Deep (NowBackdrop.kt).
    val variant = BackdropMath.variant(th, app.still.music.Sound.playerLight)
    val behind = variant != "off"
    val deep = variant == "deep"
    // On the cover backdrop the deck's shadow is darker, so it reads on colour.
    bigDeck.dark = behind
    val backdrop = remember { NowBackdrop(ui.scope) }
    val look = remember(th, deep) { BackdropMath.look(th, deep) }
    val npTheme = remember(th, behind) { if (behind) th.copy(c = th.c.copy(muted = BackdropMath.muted(th.c.text, th.c.muted))) else th }
    val open by remember { derivedStateOf { ui.expand.value > 0f } }
    val full by remember { derivedStateOf { ui.expand.value >= 1f } }

    // Position, read every frame while the big player shows.
    var pos by remember { mutableLongStateOf(deck.positionMs()) }
    // Every frame only while it plays; paused, a quiet look now and then (a seek), so a still screen draws nothing.
    LaunchedEffect(open, deck.currentId, deck.playing) {
        pos = deck.positionMs()
        if (!open) return@LaunchedEffect
        if (deck.playing) while (isActive) { withInfiniteAnimationFrameMillis { }; pos = deck.positionMs() }
        else while (isActive) { kotlinx.coroutines.delay(150); pos = deck.positionMs() }
    }

    // The light blooms from behind the cover as the music starts or the player opens on it; paused, it dims.
    // Waiting for sound is playing, so a seek never dims the light or shrinks the cover for a moment.
    val wantsToPlay = deck.playing || deck.loading
    backdrop.arrival.reduced = ui.reduced
    LaunchedEffect(open, wantsToPlay) { backdrop.arrival.state(open, wantsToPlay) }
    // Paused, Now Playing rests: the big cover a little smaller, the light behind it quieter (NowRest.kt).
    val rest = remember { NowRest(ui.scope) }
    rest.reduced = ui.reduced
    androidx.compose.runtime.SideEffect { rest.state(wantsToPlay) }

    // The player itself moved on (the next song played out, a button, another device): the decks follow it.
    LaunchedEffect(deck.currentId) { bigDeck.playerMoved(); miniDeck.playerMoved() }
    // Open, up and down anywhere on the player move the whole player (Now Playing's own wrapper, below); sideways belongs to the cover's deck.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        with(d) {
            // The pill's ends across the window: upright the window's width less the island's sides.
            val miniL = place.miniLeft.toPx()
            val miniR = place.miniRight.toPx()
            val miniH = Chrome.mini.toPx()
            // Above the bar when there is one (beside it on a wide window), else on its own just above the gesture bar.
            val miniTop = h - islandBottomPx - (place.miniLift + Chrome.mini).toPx()
            // Where the open player's top is: the screen's, or a sheet's a little under the status bar; and its height.
            val sheetTop = if (sheet) (status + BaseChrome.sheetGap).toPx() else 0f
            val hh = h - sheetTop
            // The display's own corner: the pill's round ends open out to it, so the full player meets the glass exactly.
            val screenR = displayCorner.toFloat()
            val travel = (miniTop - sheetTop).coerceAtLeast(1f)
            // Now Playing's layout, worked out once so the cover knows where it is going.
            val bar = 56.dp.toPx()
            // One vertical rhythm for cover, title, scrubber and controls (NowLayout, NowPlayingGestures.kt).
            // Speed and reverb fold away (or come back) from the menu: their room goes to the cover as they go (speedIn).
            val speedK = speedIn.value
            val extra = SPEED_ROW * speedK
            // Upright, never wider than a phone's player reads (a tablet held upright): one column, centred.
            val inset = ((w - UPRIGHT_MAX.dp.toPx()) / 2f).coerceAtLeast(0f)
            val now = NowLayout.of(w - 2 * inset, hh, status.toPx(), nav.toPx(), density, extra = extra).let { it.copy(coverX = it.coverX + inset) }
            // Wide: two columns, the cover on the left (NowWide); it stays there with the lyrics or the queue, which take the column.
            val two = if (wide) NowWide.ofSpeed(w, h, status.toPx(), nav.toPx(), maxOf(frame.left, frame.right).toPx(), density, speedK) else null
            val titleRow = now.titleRow
            val big = two?.cover ?: now.cover
            val bigX = two?.coverX ?: now.coverX
            val bigY = two?.coverTop ?: now.coverTop
            val small = if (two != null) big else 64.dp.toPx()
            val smallX = if (two != null) bigX else inset + 20.dp.toPx()
            val smallY = if (two != null) bigY else status.toPx() + bar + 6.dp.toPx()
            val miniArt = (Chrome.mini - 16.dp).toPx()

            fun topAt(e: Float) = lerp(miniTop, sheetTop, e)
            // The surface's corners: Still's round ends opening out to the display's own corner; Base's flat bar
            // rounding into the sheet's top corners (or the display's).
            val sheetR = BaseChrome.sheetCorner.toPx()
            fun cornerAt(tall: Float, e: Float) = if (base.miniBar) lerp(0f, if (sheet) sheetR else screenR, e) else minOf(th.pillRadius(tall / 2f), lerp(64.dp.toPx(), screenR, e))
            // The cover's corner radius (px, at its full size): round in the pill, 12 dp big, 6 dp in the queue's header.
            val cornerBig = th.corner(15.dp).toPx(); val cornerSmall = if (two != null) cornerBig else th.corner(7.dp).toPx()
            fun coverCorner(e: Float, p: Float): Float = lerp(0.5f, lerp(cornerBig, cornerSmall, p) / lerp(big, small, p), e) * big

            blend.corner = { coverCorner(ui.expand.value, panelK.value) }

            // Gestures: up and down move the whole player; sideways changes the song.
            val drags = remember(travel, w) { PlayerDrags(ui, travel, PLAYER_FLING_DP.dp.toPx() / travel, view) }
            val miniSkip = remember(w) { MiniSkip(miniDeck, 0.75f, 14.dp.toPx(), 22.dp.toPx()) { deckSongs(ui, miniDeck) } }

            // The covers a slide can uncover next are made ahead, so none is ever new when it shows. One picture per
            // song serves both places: the pill draws Now Playing's own, smaller (SongCover's picture), so the cover
            // that flies between them on opening and closing is the same picture from the first frame to the last.
            val bigPx = with(d) { big.toDp().roundToPx() }
            LaunchedEffect(deck.currentId, deck.upNext.firstOrNull()?.id, deck.upNext.getOrNull(1)?.id, deck.previousId, deck.altNext, bigPx) {
                val now = ui.library.now
                val near = listOfNotNull(now.track(deck.currentId), deck.upNext.firstOrNull()?.let { now.track(it.id) }, now.track(deck.previousId), deck.upNext.getOrNull(1)?.let { now.track(it.id) }, now.track(deck.altNext))
                preloadCovers(near, bigPx)
            }
            ShownPlayer(full, cur, bigPx, view)
            // The backdrop's pictures: the playing song's and the ones a slide can uncover, made once each.
            if (behind) LaunchedEffect(look, deck.currentId, deck.upNext.firstOrNull()?.id, deck.previousId, deck.altNext, bigPx, app.still.music.listen.Listening.version) {
                val now = ui.library.now
                // Each on its own, so a drawn cover still waiting for the sound space never holds up the others.
                for (t in listOfNotNull(now.track(deck.currentId), deck.upNext.firstOrNull()?.let { now.track(it.id) }, now.track(deck.previousId), now.track(deck.altNext))) launch { Backdrops.load(t, look, bigPx) }
            }

            // The surface: the mini player's pill growing into the whole screen, its round ends opening out to the display's corners.
            Canvas(Modifier.fillMaxSize()) {
                val e = ui.expand.value
                if (e > 0f) drawRect(Color.Black.copy(alpha = 0.55f * e))
                val left = lerp(miniL, 0f, e)
                val right = lerp(miniR, w, e)
                val top = topAt(e)
                // Round ends for as long as the surface is short, then a soft corner that settles on the display's own.
                val r = cornerAt(lerp(miniH, hh, e), e)
                drawIsland(th, Offset(left, top), Size(right - left, lerp(miniH, hh, e)), r,
                    fill = lerp(th.island, th.canvas, (e * 1.6f).coerceAtMost(1f)), lift = (1f - e / 0.15f).coerceIn(0f, 1f))
                // The cover's light comes up with the surface, placed for the whole screen so it never stretches as it grows.
                if (behind && e > 0f) backdrop.draw(this, blend.showing ?: bigDeck.topId(), bigDeck.sideId(-1), bigDeck.sideId(1), bigDeck.uncovered(-1), bigDeck.uncovered(1),
                    Offset(left, top), Size(right - left, lerp(miniH, hh, e)), r, Size(w, h), top, ((e - 0.1f) / 0.5f).coerceIn(0f, 1f), th.canvas,
                    Offset(bigX + big / 2f, bigY + big / 2f), big, deep, rest.lightFilter(th.dark), same = blend.same)
            }

            // A pack's picture behind Now Playing (background/playing) comes up with the surface, in its shape.
            if (hasPackGround("playing")) Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val e = ui.expand.value
                    val tall = lerp(miniH, hh, e)
                    alpha = ((e - 0.1f) / 0.5f).coerceIn(0f, 1f)
                    shape = SurfaceHit(lerp(miniL, 0f, e), topAt(e), lerp(miniR, w, e), tall, cornerAt(tall, e), 0f)
                    clip = true
                },
            ) { StillBackground("playing", Modifier.fillMaxSize()) {} }

            // Up and down on the player move the whole player. Open, that is anywhere; while it opens or closes, only a
            // touch that lands on the surface as it is on screen in that frame (and HIT_SLOP round it) takes it, mid
            // flight as well. Every other touch goes straight to the page under it, so a scroll right after a close
            // scrolls (December 2026: an upward scroll while the player shrank into the pill grabbed it and
            // opened it again, as this touch area was the whole screen until the close had landed). The clip only
            // decides where a touch lands: Now Playing inside is clipped to the surface itself.
            val hitSlop = HIT_SLOP.dp.toPx()
            if (open) Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val e = ui.expand.value
                        if (e < 1f) {
                            val tall = lerp(miniH, hh, e)
                            shape = SurfaceHit(lerp(miniL, 0f, e), topAt(e), lerp(miniR, w, e), tall, cornerAt(tall, e), hitSlop)
                            clip = true
                        } else clip = false
                    }
                    .then(drags.modifier(allowSideways = { false }))
            ) {
            // Now Playing, sliding up with the surface (as tall as the sheet in Base's sheet).
            Box(
                Modifier.fillMaxWidth().height(hh.toDp())
                    .graphicsLayer {
                        val e = ui.expand.value
                        translationY = topAt(e)
                        alpha = ((e - 0.3f) / 0.7f).coerceIn(0f, 1f)
                        // Masked into the surface while it is smaller than the screen, so the scrubber and the
                        // buttons never hang out under its edge on opening and closing.
                        if (e < 1f) {
                            val left = lerp(miniL, 0f, e)
                            val right = lerp(miniR, w, e)
                            val tall = lerp(miniH, hh, e)
                            shape = SurfaceShape(left, right, tall, cornerAt(tall, e))
                            clip = true
                        } else clip = false
                    }
            ) {
                // On the backdrop the quiet words come a little toward the main colour, so they stay readable on any cover.
                androidx.compose.runtime.CompositionLocalProvider(LocalStill provides npTheme) {
                    if (two != null) FullPlayerWide(ui, cur, { pos }, panel, { panel = it }, motion, bigDeck, coverGestures, two, titleRow, h, speedK)
                    else Box(Modifier.padding(horizontal = inset.toDp())) { FullPlayer(ui, cur, { pos }, panel, { panel = it }, motion, bigDeck, coverGestures, big, bigY - status.toPx() - bar, titleRow, now.gapBelow, speedK) }
                }
            }
            }

            // A hold on the pill does nothing unless a pack or you chose something (PackGestures, mini.longPress).
            val miniHold = PackGestures.of("mini.longPress", null)
            // The mini player's words and buttons; its own touch area stays put while it moves.
            val miniStart = place.miniLeft
            val miniEnd = frame.width - place.miniRight
            if (!full) Box(
                Modifier.offset { IntOffset(0, miniTop.roundToInt()) }.fillMaxWidth().height(Chrome.mini).padding(start = miniStart, end = miniEnd)
                    .graphicsLayer {
                        val e = ui.expand.value
                        alpha = (1f - e * 6f).coerceIn(0f, 1f)
                        // Faded out it is out of reach too: its unseen star, gem and buttons never take the finger that catches the growing player.
                        translationY = if (alpha == 0f) frame.height.toPx() * 2 else topAt(e) - miniTop
                    }
            ) {
                MiniPlayer(ui, cur, miniDeck, open, with(d) { big.toDp() })
            }
            // The touch area that opens the player stops before the buttons at the pill's end: play, next and the optional star and gem.
            if (!full) Box(
                Modifier.offset { IntOffset(0, miniTop.roundToInt()) }.fillMaxWidth().height(Chrome.mini).padding(start = miniStart, end = miniEnd + 100.dp + (if (starShown(ui)) 96.dp else 0.dp))
                    .then(drags.modifier(allowSideways = { true }, skip = miniSkip, clamp = 0.999f,
                        up = { PackGestures.of("mini.swipeUp", "open") }, onUp = { a -> PackGestures.run(ui, cur, a, res) }))
                    // A tap opens it with the kit's tap (its haptic at once); a hold does something only when chosen.
                    .then(if (miniHold == null) Modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClickLabel = stringResource(R.string.open_player)) { ui.openPlayer() }
                        else Modifier.combinedClickable(remember { MutableInteractionSource() }, null, role = Role.Button,
                            onLongClick = { PackGestures.run(ui, cur, miniHold, res) }) { ui.openPlayer() })
                    .semantics {
                        contentDescription = "${cur.title}, ${cur.artist}"
                        customActions = listOfNotNull(miniHold, PackGestures.of("mini.swipeUp", "open")?.takeIf { it != "open" }).distinct()
                            .map { a -> CustomAccessibilityAction(PackGestures.title(a)) { PackGestures.run(ui, cur, a, res); true } }
                    }
            )

            // The covers: the playing one moves between the two places (pill and Now Playing); in Now Playing the
            // songs either side wait right behind it (CoverDeck.kt). Each song keeps its own picture, keyed, so the one
            // a slide brings in is the very picture that waited behind. Their touches (double tap, the slide) are taken
            // by the cover's place in FullPlayer, which stays still while the pictures move.
            // A carousel: the neighbours wait a step away (the cover, a 24 dp gap, the neighbour at its waiting size).
            bigDeck.exit = DeckMath.step(big, DeckMath.GAP_DP.dp.toPx())
            bigDeck.flick = DeckMath.BIG_FLICK_DP.dp.toPx()
            val snapNow = ui.library.now
            val top = bigDeck.top(cur) { snapNow.track(it) } ?: cur
            val scrim = if (th.dark) Color.Black else th.canvas
            val cards = if (!open) listOf(CoverDeck.Card(CoverDeck.Role.Top, top, top.id, false)) else bigDeck.cards(top) { snapNow.track(it) }
            // Paused, the big cover rests a little smaller (NowRest.kt): only in its big place, so the pill's cover and
            // the small one by the queue's or the lyrics' title keep their size, and it eases in with the opening and the
            // queue's rise. On a wide window the cover keeps its place with the lyrics and the queue, so it rests there too.
            fun restWeight(): Float = rest.cover.value * ui.expand.value * (if (two != null) 1f else 1f - panelK.value)
            fun restOf(): Float = RestMath.cover(restWeight())
            fun zoom(card: CoverDeck.Card) = if (card.role == CoverDeck.Role.Top) pinch.scale else 1f
            // How much a card is scaled on screen: its size between pill and Now Playing, its place in the deck, at rest.
            fun scaleOf(card: CoverDeck.Card, into: CoverDeck.Look): Float {
                val e = ui.expand.value
                val s = lerp(miniArt, lerp(big, small, panelK.value), e)
                return s / big * bigDeck.lookInto(card, into).scale * restOf() * zoom(card)
            }
            // Wide, the column stands right of the cover: a cover sliding that way fades out before it reaches the words.
            val zone = two?.let { it.coverX + it.cover + 4.dp.toPx() } ?: 0f
            val fadeTo = two?.let { it.colX + 20.dp.toPx() } ?: 0f
            // A whole step takes even a paused cover past the glass (or the wide layout's mask).
            val centre = bigX + big / 2f
            val edge = maxOf(centre, (if (two == null) w else fadeTo) - centre)
            bigDeck.unit = { DeckMath.travelScale(bigDeck.exit, big, restOf(), edge) }
            bigDeck.onGrab = {
                // Extra travel belongs to the strip alone. Keep the original finger distances
                // for the haptic, the flick and the rubber band at either end of the queue.
                val ratio = restOf() / bigDeck.unit()
                bigDeck.commit = bigDeck.exit * DeckMath.BIG_COMMIT * ratio
                bigDeck.wall = bigDeck.exit * DeckMath.WALL * ratio
                bigDeck.minFlick = DeckMath.BIG_FLICK_MIN_DP.dp.toPx() * ratio
                bigDeck.hysteresis = RowSwipe.HYSTERESIS_DP.dp.toPx() * ratio
            }
            val enlarged by remember(pinch) { derivedStateOf { pinch.scale > 1f } }
            fun maskDeck() = pinch.shade == 0f && (bigDeck.x.value != 0f || bigDeck.leaving != null)
            Box(Modifier.fillMaxSize().drawBehind {
                if (pinch.shade > 0f) drawRect(Color.Black, alpha = 0.22f * pinch.shade)
            }.then(if (two == null) Modifier else Modifier
                .graphicsLayer { compositingStrategy = if (maskDeck()) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
                .drawWithContent {
                    drawContent()
                    if (maskDeck()) drawRect(
                        Brush.horizontalGradient(0f to Color.Black, zone / size.width to Color.Black, fadeTo / size.width to Color.Transparent, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                })) {
            for (card in cards) key(card.key) {
                val song = card.track
                val lk = remember { CoverDeck.Look() }
                Box(
                    Modifier.size(with(d) { big.toDp() })
                        .graphicsLayer {
                            val e = ui.expand.value
                            val p = panelK.value
                            val tx = lerp(bigX, smallX, p)
                            val ty = lerp(bigY, smallY, p) + topAt(e)
                            val ts = lerp(big, small, p)
                            // In the pill the cover is a circle, concentric with the pill's round end.
                            val mx = miniL + (miniH - miniArt) / 2f
                            val my = topAt(e) + (miniH - miniArt) / 2f
                            val x = lerp(mx, tx, e)
                            val y = lerp(my, ty, e)
                            val s = lerp(miniArt, ts, e)
                            // Its place in the deck: lifted under the finger, or behind (smaller, darker, off to its side);
                            // times its rest (paused), round its own centre like the rest.
                            val l = bigDeck.lookInto(card, lk)
                            val m = l.scale * restOf() * zoom(card)
                            val pan = if (card.role == CoverDeck.Role.Top) pinch.pan else Offset.Zero
                            val k = s / big * m
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = pan.x + x + l.x * e * bigDeck.unit() + s * (1f - m) / 2f
                            translationY = pan.y + y + s * (1f - m) / 2f
                            scaleX = k; scaleY = k
                            // Closed, the mini player's own deck draws the cover (inside the pill, so a slide stays in it); from the first pixel open, this one.
                            alpha = if (e == 0f) 0f else if (card.role == CoverDeck.Role.Top) l.alpha * pinch.opacity else l.alpha
                        }
                        // The playing song's cover bounces to its kicks once landed, never under a slide or the queue (CoverBounce.kt).
                        .coverBounce(ui, card.role == CoverDeck.Role.Top) { pinch.shade == 0f && bigDeck.x.value == 0f && bigDeck.leaving == null && (two != null || panelK.value == 0f) }
                        // A soft shadow under it (CoverDeck.kt), deeper as it lifts, less as it shrinks into the queue's header.
                        .drawBehind {
                            val e = ui.expand.value
                            val p = panelK.value
                            val l = bigDeck.lookInto(card, lk)
                            bigDeck.shadow.draw(this, l.shadow * e * e / maxOf(1f, zoom(card)) * (if (two != null) 1f else lerp(1f, 0.2f, p)) * RestMath.shadow(restWeight()), coverCorner(e, p) * l.corner, bigDeck.dark)
                        }
                        .graphicsLayer {
                            // The circle opens into the big cover's corner in proportion to its size, so it stays round while it is small;
                            // the corner follows the queue's rise smoothly (15 dp big, 7 dp small). A cover behind has softer ones.
                            shape = RoundedCornerShape((coverCorner(ui.expand.value, panelK.value) * bigDeck.lookInto(card, lk).corner).coerceAtLeast(0f))
                            clip = true
                        }
                        // A cover waiting at the side recedes: a scrim over it, never see-through. In the dark themes it darkens;
                        // in light it fades toward the page (black on a light page read as muddy, December 2026).
                        .drawWithContent {
                            drawContent()
                            val dim = bigDeck.lookInto(card, lk).dim
                            if (dim > 0f) drawRect(scrim, alpha = if (th.dark) dim else dim * LIGHT_SCRIM)
                        }
                        .testTag("big:${card.key}")
                ) {
                    // Keep the displayed picture until the same original used by CoverViewer is ready.
                    val detail = if (card.role == CoverDeck.Role.Top && enlarged) {
                        val original by produceState<ImageBitmap?>(null, song.id) {
                            value = Covers.full(Covers.keyOf(song), Covers.sourceOf(song))
                        }
                        Modifier.drawWithContent {
                            val image = original
                            if (image == null) drawContent() else drawCover(image, scaleOf(card, lk))
                        }
                    } else Modifier
                    SongCover(song, with(d) { big.toDp() }, modifier = detail, shape = RectangleShape, onScreen = { scaleOf(card, lk) },
                        deck = bigDeck, current = open && card.role == CoverDeck.Role.Top)
                    if (card.role == CoverDeck.Role.Top && deck.loading && full && panel == Panel.None) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) { Spinner(Color.White, 44.dp) }
                }
            }
            }
        }
    }

    // Back: the lyrics or queue first, then the player shrinks under the gesture.
    PredictiveBackHandler(enabled = full || (open && panel != Panel.None)) { progress ->
        if (panel != Panel.None) {
            // The queue or lyrics follow the back swipe down toward the big view; a short pull springs back.
            try {
                progress.collect { panelK.snapTo(1f - it.progress * 0.25f) }
                panel = Panel.None
            } catch (c: CancellationException) {
                ui.scope.launch { panelK.animateTo(1f, spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, 0.001f)) }
                throw c
            }
            return@PredictiveBackHandler
        }
        try {
            progress.collect { ui.holdExpand(); ui.expand.snapTo(1f - it.progress * 0.25f) }
            ui.glideExpand(0f)
        } catch (c: CancellationException) {
            ui.glideExpand(1f)
            throw c
        }
    }
}

/** What a sideways drag on the mini player does: its deck of covers. (Now Playing's cover takes its own slides, deckSwipe.) */
private interface Skipper {
    fun start(): Boolean
    fun drag(dx: Float)
    /** [vx]: the finger's speed as it lets go, px per second; [cancelled]: the system took the gesture away. */
    fun release(vx: Float, cancelled: Boolean)
}

/**
 * Up and down drags that open and close the player, sideways ones that skip.
 * The axis is decided once, from the first few dp, and kept until the finger
 * lifts. Up and down the player follows the finger one to one, ticks as it
 * passes the point where letting go would open (or close) it, and glides on
 * from the finger's own speed. However the gesture ends (lifted, cancelled by
 * the system, or this handler taken away mid-drag) the player glides to rest
 * open or closed; it is never left in between.
 */
private class PlayerDrags(val ui: Ui, val travel: Float, val flick: Float, val view: View) {
    /**
     * [up]: what a swipe up on the closed pill does (PackGestures, mini.swipeUp): "open" (or none given) opens the
     * player under the finger; another action arms past [UP_ARM_DP] with a firmer tap and runs as the finger lets
     * go ([onUp]); null leaves the swipe alone.
     */
    fun modifier(allowSideways: () -> Boolean, skip: Skipper? = null, clamp: Float = 1f, up: (() -> String?)? = null, onUp: (String) -> Unit = {}): Modifier = Modifier.pointerInput(this, skip) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val slop = viewConfiguration.touchSlop
            var axis: Axis? = null
            var over = Offset.Zero
            while (axis == null) {
                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!ch.pressed || ch.isConsumed) return@awaitEachGesture
                tracker.addPosition(ch.uptimeMillis, ch.position)
                val d = ch.position - down.position
                val a = decideAxis(d.x, d.y, slop) ?: continue
                if (a == Axis.Sideways && (skip == null || !allowSideways())) return@awaitEachGesture
                axis = a
                // Only what lies beyond the slop moves things, so the start never jumps.
                over = d * (1f - slop / d.getDistance())
                ch.consume()
            }
            val upright = axis == Axis.Upright
            var e = ui.expand.value
            val startedOpen = e > 0.5f
            val upAction = if (upright && !startedOpen && up != null) up() else "open"
            if (upAction != "open") {
                if (upAction == null || over.y >= 0f) return@awaitEachGesture
                // Another action than opening: it arms on the way up and runs as the finger lets go.
                var dy = over.y
                var on = false
                val arm = UP_ARM_DP * density
                var lifted = false
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) { lifted = !ch.isConsumed; ch.consume(); break }
                    if (ch.isConsumed) break
                    tracker.addPosition(ch.uptimeMillis, ch.position)
                    dy += ch.positionChange().y
                    ch.consume()
                    val past = -dy >= arm
                    if (past != on) { on = past; Tactile.play(view, if (past) Tap.Arm else Tap.Disarm) }
                }
                if (lifted && (on || tracker.calculateVelocity().y < -flick * travel)) { Tactile.play(view, Tap.Confirm); onUp(upAction) }
                return@awaitEachGesture
            }
            var armed = false
            val margin = RowSwipe.HYSTERESIS_DP * density / travel
            if (upright) ui.holdExpand() else if (skip?.start() != true) return@awaitEachGesture
            fun move(delta: Offset) {
                if (!upright) { skip?.drag(delta.x); return }
                e = (e - delta.y / travel).coerceIn(0f, clamp)
                ui.scope.launch(start = CoroutineStart.UNDISPATCHED) { ui.expand.snapTo(e) }
                val now = expandArmedStep(e, startedOpen, armed, margin)
                if (now != armed) { armed = now; Tactile.play(view, if (now) Tap.Arm else Tap.Disarm) }
            }
            var lifted = false
            try {
                move(over)
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    // A lift that arrives already used is the system taking the gesture away (or another handler's).
                    if (!ch.pressed) { lifted = !ch.isConsumed; ch.consume(); break }
                    if (ch.isConsumed) break
                    tracker.addPosition(ch.uptimeMillis, ch.position)
                    move(ch.positionChange())
                    ch.consume()
                }
            } finally {
                val v = if (lifted) tracker.calculateVelocity() else Velocity.Zero
                if (upright) {
                    // Taken away: back where it started.
                    if (lifted) settle(e, -v.y / travel, startedOpen, armed)
                    else ui.glideExpand(if (startedOpen) 1f else 0f)
                } else skip?.release(v.x, cancelled = !lifted)
            }
        }
    }

    private fun settle(e: Float, velocity: Float, startedOpen: Boolean, armed: Boolean) {
        val target = expandTarget(e, velocity, startedOpen, flick)
        val changed = (target == 1f) != startedOpen
        // A fling that opens or closes without ever arming ticks as the motion starts; arriving is silent.
        if (changed && !armed) Tactile.play(view, Tap.Tick)
        ui.glideExpand(target, velocity)
    }
}

/**
 * Sliding the mini player: its deck of covers, at the pill's scale. Only the
 * cover moves (inside the pill); the words stay and change with the music.
 */
private class MiniSkip(
    val deck: CoverDeck,
    /** A flick's speed in lane widths per second (Still's .75), the least px a flick must have gone, the pull allowed when there is no song that way. */
    val flick: Float, val minFlick: Float, val stuck: Float,
    val songs: () -> Triple<Track?, Track, Track?>?,
) : Skipper {
    override fun start(): Boolean {
        deck.flick = flick * deck.commit / SkipCommit
        deck.minFlick = minFlick
        deck.wall = stuck
        return deck.start(songs)
    }
    override fun drag(dx: Float) = deck.drag(dx)
    override fun release(vx: Float, cancelled: Boolean) = deck.release(vx, cancelled)
}

/**
 * The songs either side of the song on [d]'s top, from the queue as the player has it: also when the deck
 * is a skip or two ahead of the player (a second slide right after the first), so it goes on from there.
 */
private fun deckSongs(ui: Ui, d: CoverDeck): Triple<Track?, Track, Track?>? {
    val now = ui.library.now
    val deck = ui.deck
    val top = d.top(now.track(deck.currentId)) { now.track(it) } ?: return null
    val (before, after) = deck.around(top.id)
    return Triple(sideSong(d, -1, before, after)?.let { now.track(it) }, top, sideSong(d, 1, before, after)?.let { now.track(it) })
}

/** The song waiting on a [side] of [d]: the one that side brings in (next or previous), none when it does something else. */
private fun <T> sideSong(d: CoverDeck, side: Int, before: T?, after: T?): T? = when (d.sideAction(side)) {
    "next" -> after
    "previous" -> before
    else -> null
}

/** How far up the closed pill a swipe arms when it does something other than opening the player. */
private const val UP_ARM_DP = 40f

/** The skip springs: Still's ring spring (critically damped, stiffness 361), stiffened only to keep a faster finger's speed. */
private val SkipOmega = StillTokens.ringSpring.omega

/** Likes the song; a preview is liked while it is saved. */
private fun like(ui: Ui, t: Track, onlyOn: Boolean = false) = MediaControls.like(ui.library, t, onlyOn)

/* ------------------------------------------------------------- mini player */

/**
 * The mini player's pill: the cover as a circle at its round left end, title
 * and artist, play or pause and next at the right end; no progress line (the
 * time is one tap away, in Now Playing). Cover and words are one slot on a
 * strip with the songs before and after (CoverDeck.kt, strip): sliding moves
 * the whole slot with the finger, the next song's comes in from its side,
 * both kept inside the pill and fading just before the buttons.
 */
@Composable
private fun MiniPlayer(ui: Ui, t: Track, covers: CoverDeck, open: Boolean, picture: Dp) {
    val th = LocalStill.current
    val deck = ui.deck
    val snap = ui.library.now
    val d = LocalDensity.current
    val art = Chrome.mini - 16.dp
    val artStart = 8.dp
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(50))) {
        Row(Modifier.fillMaxSize().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // The lane: from the pill's round end to the buttons. Cover and words slide together inside it.
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .onSizeChanged { covers.exit = it.width.toFloat(); covers.commit = it.width * SkipCommit }
                    .graphicsLayer {
                        clip = true
                        // Only while it slides: an offscreen layer for the soft edge by the buttons.
                        compositingStrategy = if (covers.x.value != 0f || covers.leaving != null) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    }
                    .drawWithContent {
                        drawContent()
                        if (covers.x.value != 0f || covers.leaving != null) {
                            // Soft at both ends: words leaving by the round end or arriving by the buttons fade rather than being cut.
                            val edge = 22.dp.toPx() / size.width
                            val start = 12.dp.toPx() / size.width
                            drawRect(Brush.horizontalGradient(0f to Color.Transparent, start to Color.Black, (1f - edge) to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                        }
                    },
            ) {
                val top = covers.top(t) { snap.track(it) } ?: t
                // The songs either side are made ahead (and drawn only while it slides), so a slide's first frame makes nothing new.
                val cards = covers.cards(top) { snap.track(it) }
                for (card in cards) key(card.key) {
                    val lk = remember { CoverDeck.Look() }
                    MiniSlot(ui, card, covers, lk, art, picture, artStart, !open && card.role == CoverDeck.Role.Top, live = card.track.id == deck.currentId)
                }
            }
            if (starShown(ui)) {
                StarButton(ui, th.c.text, icon = 22.dp, where = "mini")
                val gem = rememberGemPlay(t.id, ui.library, "mini")
                GemButton(ui.library.isLiked(t.id), gem, { like(ui, t) }, th.c.text, icon = 22.dp)
            }
            val tapped = remember { LongArray(1) }
            IconButton(stringResource(if (deck.playing) R.string.pause else R.string.play), { deck.toggle(tapped[0]) }, size = 48.dp, modifier = Modifier.tapTime(tapped)) {
                if (deck.loading) Spinner(th.c.text, 34.dp)
                StillPlayPause(deck.playing, th.c.text, 24.dp)
            }
            IconButton(stringResource(R.string.next), { deck.next() }, size = 48.dp, enabled = deck.upNext.isNotEmpty()) {
                GlyphIcon(StillGlyph.SkipNext, th.c.text.copy(alpha = if (deck.upNext.isNotEmpty()) 1f else 0.35f), 24.dp)
            }
        }
    }
}

/**
 * One song in the pill's strip: its cover (a circle concentric with the pill's round end),
 * title and artist, all moving as one where the deck puts it ([CoverDeck.strip]).
 */
@Composable
private fun MiniSlot(ui: Ui, card: CoverDeck.Card, covers: CoverDeck, lk: CoverDeck.Look, art: Dp, picture: Dp, artStart: Dp, current: Boolean, live: Boolean) {
    val th = LocalStill.current
    val deck = ui.deck
    val song = card.track
    Row(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val l = covers.lookInto(card, lk)
                translationX = l.x
                alpha = l.alpha
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .testTag("mini:${card.key}")
            .padding(start = artStart),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The playing cover hands over to Now Playing's own the moment the player starts to open (they sit on the same spot then).
        // Now Playing's own picture, drawn small (picture): opening and closing never change it.
        SongCover(song, art, shape = CircleShape, picture = picture, deck = covers, current = current, onScreen = { covers.lookInto(card, lk).scale },
            modifier = Modifier.graphicsLayer { alpha = if (ui.expand.value == 0f) 1f else 0f }.testTag("miniCover:${card.key}"))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).testTag("miniWords:${card.key}")) {
            // As Now Playing: never an ellipsis, a line too long runs by itself on the desktop's curve (MarqueeLine);
            // only the playing card runs, the ones peeking in beside it stay at their start.
            val still = !live || reducedMotion()
            MarqueeLine(song.id, still) {
                BasicText(song.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, style = ThemeType.body.copy(color = th.c.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight(580)))
            }
            val on = deck.playingOn
            if (live && on != null) PlayingOn(on, 13.sp)
            else MarqueeLine(song.id, still) {
                // While a song arrives the line says so, with a soft light running through it.
                BasicText(if (live && deck.loading) stringResource(R.string.loading) else song.artist.ifBlank { stringResource(R.string.unknown_artist) }, Modifier.shimmer(live && deck.loading), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                    style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp, lineHeight = 17.sp))
            }
        }
    }
}

/* ---------------------------------------------------------- Still Connect */

/** "Playing on Studio": the device's glyph and its name, quiet, the name a little heavier. */
@Composable
fun PlayingOn(d: Device, size: TextUnit, modifier: Modifier = Modifier) {
    val th = LocalStill.current
    val words = stringResource(R.string.playing_on, "\u0000").split("\u0000")
    val text = buildAnnotatedString {
        append(words.first())
        withStyle(SpanStyle(color = th.c.text, fontWeight = FontWeight(600))) { append(d.name) }
        append(words.getOrElse(1) { "" })
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(d.deviceGlyph, th.c.text, (size.value + 2).dp)
        Spacer(Modifier.width(5.dp))
        BasicText(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.muted, fontSize = size))
    }
}

/** How lit Now Playing's device control is, 0 plain words to 1 the whole pill (for tests). */
internal val DevicePill = androidx.compose.ui.semantics.SemanticsPropertyKey<Float>("DevicePill")

/**
 * Now Playing's device control, alone in the middle of the bottom row. At rest only words, muted: "This phone", or
 * the device that plays with its glyph, its name a little heavier (the cue the soft pill used to give). A tap opens
 * Play on and Still's pill grows in behind the words (fading and scaling in on the room spring) while they brighten;
 * when Play on closes, the pill waits for the sheet to go, then fades out calmly and the words go quiet again.
 * Moving the music (DeviceMorph.kt): the words name the device it goes to at once, coming in anew, and breathe until
 * it plays there. Reduced motion: the pill and the words only fade.
 */
@Composable
private fun DeviceControl(ui: Ui) {
    val th = LocalStill.current
    val on = ui.deck.shownOn
    val picking = ui.devices
    val lit = remember { Animatable(if (picking) 1f else 0f) }
    LaunchedEffect(picking) {
        val to = if (picking) 1f else 0f
        if (lit.value == to) return@LaunchedEffect
        when {
            ui.reduced -> lit.animateTo(to, tween(StillTokens.segmentSlideMs, easing = StillTokens.easeOut))
            picking -> lit.animateTo(to, StillTokens.roomSpring.spec())
            else -> {
                // The sheet leaves first; then the pill eases out, a fill change on Still's ease out.
                delay(StillTokens.sheetExitMs.toLong())
                lit.animateTo(to, tween(StillTokens.barEntranceMs, easing = StillTokens.easeOut))
            }
        }
    }
    // Picked in Play on: the words come in anew as the sheet uncovers them, not under it.
    val local = app.still.music.PhoneOutput.current
    val outputName = on?.name ?: local.product ?: stringResource(local.kind.label)
    val morph = rememberDeviceMorph(on ?: local, ui.deck.switching, ui.reduced) {
        if (lit.value > 0f) StillTokens.sheetExitMs / 2 else 0
    }
    val k = lit.value
    val reduced = ui.reduced
    // At rest "This phone" is barely there (December 2026: fade it more); another device playing keeps the muted tone, its cue.
    val rest = if (on == null) th.c.text.copy(alpha = if (deviceRestBefore) 0.36f else if (th.dark) DEVICE_REST_ALPHA else DEVICE_REST_ALPHA_LIGHT) else th.c.muted
    val volume = when {
        on != ui.deck.playingOn -> null
        on != null -> RemoteVolume.hint
        else -> Connect.localVolumeHint
    }
    // While the volume shows, the name lights up with it, then fades back with the number (December 2026).
    val heard by androidx.compose.animation.core.animateFloatAsState(if (volume != null) 1f else 0f,
        tween(StillTokens.slideMs, easing = StillTokens.easeOut), label = "deviceHeard")
    val lift = maxOf(k, heard)
    val words = lerp(rest, th.c.text, lift)
    val destination = if (on == null && local.kind == app.still.music.PhoneOutput.Kind.Phone) stringResource(R.string.play_elsewhere)
        else stringResource(R.string.playing_on, outputName)
    val label = destination + (on?.outLabel()?.let { ", $it" } ?: "") + (volume?.let { ", " + stringResource(R.string.remote_volume, it) } ?: "")
    val locale = LocalConfiguration.current.locales[0]
    val percent = remember(locale) { java.text.NumberFormat.getPercentInstance(locale) }
    val measure = rememberTextMeasurer(1)
    val density = LocalDensity.current
    val numberStyle = volumeStyle
    val slot = remember(measure, density, percent, numberStyle) {
        with(density) { measure.measure(percent.format(1.0), numberStyle, maxLines = 1).size.width.toDp() + 8.dp }
    }
    // With less motion the number just fades beside the stationary, centred name.
    val balance = if (reduced) slot else 0.dp
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.height(48.dp).widthIn(min = 48.dp, max = 240.dp + balance).testTag("deviceControl")
            .pressable(source, StillTokens.pressScale)
            .drawBehind {
                if (k <= 0f) return@drawBehind
                // A true pill, 38 dp tall inside the 48 dp touch band, growing from 86 % round its centre.
                val ph = size.height - 10.dp.toPx()
                val s = if (reduced) 1f else lerp(0.86f, 1f, k)
                val w = size.width * s
                val h = ph * s
                drawRoundRect(th.c.text.copy(alpha = 0.10f * k), topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                    size = Size(w, h), cornerRadius = CornerRadius(h / 2f))
            }
            .clickable(source, PillPress, role = Role.Button) { ui.devices = true }
            .semantics { contentDescription = label; this[DevicePill] = k }
            .deviceMorphSemantics(morph)
            .padding(start = 13.dp + balance, end = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Here: "This phone". Another device plays: its glyph and name, the name a little heavier (the cue the soft pill gave).
        // Here the glyph is smaller and lighter than the words, so the row reads as a quiet line, not a button.
        val glyphMorph = Modifier.deviceMorph(morph, 0)
        if (on == null && !deviceRestBefore) OutputIcon(null, words.copy(alpha = words.alpha * lerp(DEVICE_GLYPH_REST, 1f, lift)), lerp(DEVICE_GLYPH_DP, 17f, k).dp, glyphMorph)
        else OutputIcon(on, words, 17.dp, glyphMorph)
        Spacer(Modifier.width(if (on == null && !deviceRestBefore) 5.dp else 6.dp))
        // Handing over to another device, its name carries a soft light until the music is there.
        BasicText(outputName, Modifier.weight(1f, fill = false).deviceMorph(morph, DEVICE_MORPH_LAG_MS).shimmer(ui.deck.switching), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = ThemeType.label.copy(color = words, fontSize = 14.sp, fontWeight = FontWeight(if (on == null) 500 else 600)))
        key(on ?: local) { DeviceVolume(volume, percent, slot, th.c.text, reduced) }
    }
}

private val volumeStyle: TextStyle @Composable @ReadOnlyComposable get() = ThemeType.label.copy(fontSize = 14.sp, fontFeatureSettings = "tnum", textAlign = TextAlign.Center)

/** The centred row grows by one slot, independent of the number of digits.
 * Keep the last reading through the exit. A press during either animation
 * picks up at the current position and count, without replaying the entrance. */
@Composable
private fun DeviceVolume(value: Int?, percent: java.text.NumberFormat, slot: Dp, color: Color, reduced: Boolean) {
    val reveal = remember { Animatable(0f) }
    val count = remember { Animatable(value?.toFloat() ?: 0f) }
    val visible = value != null
    LaunchedEffect(visible, reduced) {
        val target = if (visible) 1f else 0f
        if (reveal.value == target) return@LaunchedEffect
        val duration = if (reduced) StillTokens.sendHideMs else StillTokens.slideMs
        reveal.animateTo(target, tween(duration, easing = StillTokens.easeOut))
    }
    LaunchedEffect(value, reduced) {
        if (value == null) return@LaunchedEffect
        if (reduced || reveal.value == 0f) count.snapTo(value.toFloat())
        else count.animateTo(value.toFloat(), tween(StillTokens.menuMs, easing = StillTokens.easeOut))
    }
    val hidden by remember { derivedStateOf { reveal.value == 0f } }
    if (!visible && hidden) {
        if (reduced) Spacer(Modifier.width(slot))
        return
    }
    val reading by remember { derivedStateOf { count.value.roundToInt() } }
    // The control announces the target once. Keep intermediate digits out of TalkBack.
    Box(Modifier.clearAndSetSemantics { }.layout { measurable, constraints ->
        val text = measurable.measure(constraints)
        val fraction = if (reduced) 1f else reveal.value
        layout((text.width * fraction).roundToInt(), text.height) {
            text.placeRelativeWithLayer(((1f - fraction) * 8.dp.toPx()).roundToInt(), 0) {
                alpha = reveal.value
            }
        }
    }.width(slot).padding(start = 8.dp)) {
        BasicText(percent.format(reading / 100.0),
            Modifier.fillMaxWidth().testTag("deviceVolume"), maxLines = 1, style = volumeStyle.copy(color = color))
    }
}

/** The scrubber's first look at the place after it opens is never a run (ms). */
private const val SEEK_SETTLE_MS = 250L

/** In the light theme a waiting cover fades toward the page by this share of the dark themes' scrim. */
private const val LIGHT_SCRIM = 0.8f

/** "This phone" at rest, in the dark themes: the text colour at this much (December 2026: still too loud at .36). */
internal const val DEVICE_REST_ALPHA = 0.26f
/** The light theme's: dark words on a light page need a little more for the same contrast (about 2:1 in every theme). */
internal const val DEVICE_REST_ALPHA_LIGHT = 0.34f
/** "This phone"'s glyph at rest: this share of the words' alpha, and this big (dp); lit, it is the words' own at 17 dp. */
internal const val DEVICE_GLYPH_REST = 0.8f
internal const val DEVICE_GLYPH_DP = 15f
/** For the before and after shots only (NowFeelShotsTest): "This phone" drawn as it was before December 2026. */
@androidx.annotation.VisibleForTesting internal var deviceRestBefore = false

/** The device control's press: the pill's own shape, so a touch lights where the pill will grow. */
private val PillPress = StillPress(insetV = 5.dp, radius = 19.dp)

/**
 * The queue and the lyrics have no buttons: the queue rises with a swipe up, the lyrics come from the song menu.
 * TalkBack reaches both from the big title's actions; back closes either.
 */
@Composable
private fun panelActions(setPanel: (Panel) -> Unit): List<CustomAccessibilityAction> {
    val queue = stringResource(R.string.queue)
    val lyrics = stringResource(R.string.lyrics)
    val set by androidx.compose.runtime.rememberUpdatedState(setPanel)
    return remember(queue, lyrics) { listOf(CustomAccessibilityAction(queue) { set(Panel.Queue); true }, CustomAccessibilityAction(lyrics) { set(Panel.Lyrics); true }) }
}

/* ------------------------------------------------------------- Now Playing */

@Composable
private fun FullPlayer(ui: Ui, t: Track, pos: () -> Long, panel: Panel, setPanel: (Panel) -> Unit, motion: PanelMotion, covers: CoverDeck, coverGestures: Modifier, bigPx: Float, bigTopPx: Float, titleRowPx: Float, gapBelowPx: Float, speedK: Float) {
    val th = LocalStill.current
    val deck = ui.deck
    val d = LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // The panel last asked for stays drawn while it slides away; how far it is open is read in layers only.
    val last = remember { arrayOf(Panel.None) }
    if (panel != Panel.None) last[0] = panel
    val shown = if (panel != Panel.None) panel else last[0]
    val k = motion.k
    val panelUp by remember { derivedStateOf { k.value > 0f } }
    val panelFull by remember { derivedStateOf { k.value >= 1f } }
    val queue = shown == Panel.Queue
    // Gestures read these when they happen, not when they were set up.
    val panelNow by androidx.compose.runtime.rememberUpdatedState(panel)
    val shownNow by androidx.compose.runtime.rememberUpdatedState(shown)
    motion.distance = with(d) { NowMath.PANEL_TRAVEL_DP.dp.toPx() }
    val big = with(d) { bigPx.toDp() }
    val panelActions = panelActions(setPanel)
    val snap = ui.library.now
    Column(Modifier.fillMaxSize().padding(top = status, bottom = nav)
        .then(motion.modifier(
            canOpen = { ui.expand.value >= 1f && panelNow != Panel.Lyrics && k.value < 1f },
            canClose = { panelNow == Panel.Queue || (shownNow == Panel.Queue && k.value > 0f) },
        ))) {
        NowBar(ui, t)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.fillMaxSize()) {
                // Above the big controls in touch order, so the scrubber's taller band only takes the empty room above it.
                Box(Modifier.fillMaxWidth().weight(1f).zIndex(1f)) {
                    // Big: the cover (drawn by PlayerLayer) and the title under it; sideways there slides the cover to skip.
                    if (!panelFull) Column(Modifier.fillMaxSize().graphicsLayer {
                        val p = k.value
                        alpha = if (queue) (1f - p * 2.2f).coerceIn(0f, 1f) else 1f - p
                        translationY = if (queue) -p * 24.dp.toPx() else 0f
                    }) {
                        Spacer(Modifier.height(with(d) { bigTopPx.toDp() }))
                        Box(Modifier.fillMaxWidth().height(big + NowLayout.COVER_TITLE.dp + with(d) { titleRowPx.toDp() })
                            .deckSwipe(covers, enabled = { panelNow == Panel.None && ui.expand.value >= 1f }) { deckSongs(ui, covers) }) {
                            // The cover's own place (the picture itself is drawn above by PlayerLayer): a tap pauses or plays, a double tap likes.
                            Box(Modifier.align(Alignment.TopCenter).size(big).then(coverGestures))
                            // The title slides with the carousel, the next one coming in from its side (DeckTitles).
                            DeckTitles(ui, covers, t, Modifier.align(Alignment.BottomStart).padding(horizontal = 24.dp).height(with(d) { titleRowPx.toDp() }), panelActions)
                        }
                    }
                    // With the lyrics: a small cover and the title beside it, the words under them.
                    if (panelUp && shown == Panel.Lyrics) Column(Modifier.fillMaxSize().graphicsLayer { alpha = k.value; translationY = (1f - k.value) * 40.dp.toPx() }) {
                        Row(Modifier.fillMaxWidth().height(76.dp).padding(start = 20.dp + 64.dp + 14.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TitleRow(ui, t, Modifier.weight(1f), small = true)
                        }
                        Box(Modifier.fillMaxWidth().weight(1f)) { LyricsPanel(t, pos, deck) }
                    }
                }
                // The big controls; with the queue they fade and sink as it rises, and rest once it is up.
                Column(Modifier.graphicsLayer {
                    if (queue) { val p = k.value; alpha = (1f - p * 1.8f).coerceIn(0f, 1f); translationY = p * 28.dp.toPx() }
                }) {
                    if (queue && panelFull) Spacer(Modifier.fillMaxWidth().height((NowLayout.SCRUB + NowLayout.CONTROLS + SPEED_ROW * speedK).dp))
                    else { Scrubber(deck, t, pos); Controls(ui, covers); FoldingSpeedRow(deck, speedK, SPEED_ROW) }
                }
                // What the rhythm leaves below the controls, above the bottom row.
                Spacer(Modifier.height(with(d) { gapBelowPx.toDp() }))
            }
            // The queue: a compact header (the small cover is PlayerLayer's) and the list rising from below, one with the finger.
            if (queue && panelUp) QueueSheet(ui, t, motion)
        }
        NowBottomRow(ui)
    }
}

/** Now Playing's bar: one way down, where it plays from, the song's menu. */
@Composable
private fun NowBar(ui: Ui, t: Track) {
    val th = LocalStill.current
    val deck = ui.deck
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(stringResource(R.string.close_player), { ui.closePlayer() }, size = 48.dp) { GlyphIcon(StillGlyph.ChevronDown, th.c.text, 26.dp) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (deck.from.isNotBlank() || t.preview) {
                BasicText(stringResource(R.string.playing_from_label), maxLines = 1, style = ThemeType.small.copy(color = th.c.muted, fontSize = 11.5.sp, letterSpacing = 0.4.sp))
                BasicText(if (t.preview && deck.from.isBlank()) stringResource(R.string.web_title) else deck.from, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.label.copy(color = th.c.text, fontSize = 14.sp))
            }
        }
        IconButton(stringResource(R.string.more), { ui.openPlayerMenu(t) }, size = 48.dp) { GlyphIcon(StillGlyph.More, th.c.text, 24.dp) }
    }
}

/**
 * Now Playing's bottom row: only the device control, in the middle. The queue comes from a swipe up and TalkBack
 * reaches it and the lyrics (not collected yet, so no button or menu row) from the title's actions; back closes either.
 */
@Composable
private fun NowBottomRow(ui: Ui) {
    Box(Modifier.fillMaxWidth().height(64.dp).testTag("nowBottomRow"), contentAlignment = Alignment.Center) {
        if (ui.deck.canConnect) DeviceControl(ui)
    }
}

/**
 * Now Playing on a wide window ([NowWide]): the cover's place on the left (the picture itself is PlayerLayer's),
 * the column on the right with the bar, the song, the scrubber, the controls and the bottom row. The lyrics and the
 * queue take the column, under a compact head with the song, play and next, while the cover stays where it is.
 */
@Composable
private fun FullPlayerWide(ui: Ui, t: Track, pos: () -> Long, panel: Panel, setPanel: (Panel) -> Unit, motion: PanelMotion, covers: CoverDeck, coverGestures: Modifier, l: NowWide, titleRowPx: Float, heightPx: Float, speedK: Float) {
    val deck = ui.deck
    val d = LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val last = remember { arrayOf(Panel.None) }
    if (panel != Panel.None) last[0] = panel
    val shown = if (panel != Panel.None) panel else last[0]
    val k = motion.k
    val panelUp by remember { derivedStateOf { k.value > 0f } }
    val panelFull by remember { derivedStateOf { k.value >= 1f } }
    val panelNow by androidx.compose.runtime.rememberUpdatedState(panel)
    val shownNow by androidx.compose.runtime.rememberUpdatedState(shown)
    // The queue's whole way: Now Playing's, less on a short window so a finger still reaches it.
    motion.distance = with(d) { minOf(NowMath.PANEL_TRAVEL_DP.dp.toPx(), heightPx * 0.55f) }
    val panelActions = panelActions(setPanel)
    val snap = ui.library.now
    val cover = with(d) { l.cover.toDp() }
    Box(Modifier.fillMaxSize().then(motion.modifier(
        canOpen = { ui.expand.value >= 1f && panelNow != Panel.Lyrics && k.value < 1f },
        canClose = { panelNow == Panel.Queue || (shownNow == Panel.Queue && k.value > 0f) },
    ))) {
        // The cover's place: sideways there slides it to skip, a tap pauses or plays, a double tap likes.
        Box(Modifier.width(with(d) { l.coverZone.toDp() }).fillMaxHeight()
            .deckSwipe(covers, enabled = { panelNow == Panel.None && ui.expand.value >= 1f }) { deckSongs(ui, covers) }) {
            Box(Modifier.offset { IntOffset(l.coverX.roundToInt(), l.coverTop.roundToInt()) }.size(cover).then(coverGestures))
        }
        Column(Modifier.offset { IntOffset(l.colX.roundToInt(), 0) }.width(with(d) { l.colW.toDp() }).fillMaxHeight().padding(top = status, bottom = nav).testTag("nowColumn")) {
            NowBar(ui, t)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                // The song, the scrubber and the controls in the middle of the room; they fade and sink as a panel comes up.
                if (!panelFull) Column(Modifier.fillMaxSize().graphicsLayer {
                    val p = k.value
                    alpha = (1f - p * 2.2f).coerceIn(0f, 1f)
                    translationY = p * 24.dp.toPx()
                }) {
                    Spacer(Modifier.height(with(d) { l.gapAbove.toDp() }))
                    DeckTitles(ui, covers, t, Modifier.padding(horizontal = 24.dp).height(with(d) { titleRowPx.toDp() }), panelActions)
                    Spacer(Modifier.height(NowLayout.TITLE_SCRUB.dp))
                    Scrubber(deck, t, pos)
                    Controls(ui, covers, with(d) { l.controls.toDp() })
                    FoldingSpeedRow(deck, speedK, if (l.stacked) SPEED_ROW else SPEED_PAIR, stacked = l.stacked)
                }
                // Lyrics or the queue, in the column.
                if (panelUp) {
                    if (shown == Panel.Queue) QueueSheet(ui, t, motion, headStart = 24.dp)
                    else Column(Modifier.fillMaxSize().graphicsLayer { alpha = k.value; translationY = (1f - k.value) * 40.dp.toPx() }) {
                        PanelHead(ui, t, { 1f }, start = 24.dp)
                        Box(Modifier.fillMaxWidth().weight(1f)) { LyricsPanel(t, pos, deck) }
                    }
                }
            }
            NowBottomRow(ui)
        }
    }
}

@Composable
private fun TitleRow(ui: Ui, t: Track, modifier: Modifier, small: Boolean = false, actions: List<CustomAccessibilityAction> = emptyList()) {
    val th = LocalStill.current
    val snap = ui.library.now
    val liked = ui.library.isLiked(t.id)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // One line each, never an ellipsis: a line too long runs by itself (MarqueeLine, as the desktop's marquee.js).
            MarqueeLine(t.id, reducedMotion(), if (actions.isEmpty()) Modifier else Modifier.semantics { customActions = actions }) {
                BasicText(t.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, style = titleStyle(th, small))
            }
            val artist = t.artist.ifBlank { stringResource(R.string.unknown_artist) }
            // The whole scrolling line is one stable touch target, even while a name is off screen.
            val names = remember(t, snap) { snap.linkedArtists(t) }
            val artistLink = if (names.isEmpty()) Modifier else Modifier.clip(rounded(6.dp)).clickable(role = Role.Button) {
                if (t.artistNames.size == 1) ui.open(Route.Artist(names.single())) else ui.artistChoices = names
            }
            MarqueeLine(t.id, reducedMotion(), artistLink) {
                BasicText(artist, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, style = artistStyle(th, small))
            }
        }
        val gem = rememberGemPlay(t.id, ui.library, "now playing")
        // A song only listened to has Add to library in the gem's place, and no star: there is no moment to keep
        // with a song the library does not have. Kept, the gem settles in where the button was. Liked on the way
        // (a double tap on the cover, the song sheet), it is the gem already, filled while the song is saved.
        val only = listenOnly(snap, t.id) && !liked
        var wasOnly by remember(t.id) { mutableStateOf(only) }
        val reduced = reducedMotion()
        LaunchedEffect(only) {
            if (wasOnly && !only && !reduced) gem.play(false)
            wasOnly = only
        }
        if (only) AddToLibraryButton(ui, t, gem, th.c.text)
        else {
            StarButton(ui, th.c.text)
            GemButton(liked, gem, { like(ui, t) }, th.c.text)
        }
    }
}

/** A song from a music source that is only listened to: not in the library, and not on its way there by a keep that is done. */
internal fun listenOnly(snap: Snapshot, id: String?): Boolean = Previews.isPreview(id) && snap.keptPreview(id!!) == null

/**
 * Add to library, in the gem's place while the song playing is only listened to: the arrow that keeps a found song
 * (Search's Get, Web.get), at the gem's size and with its press. While the song is fetched it turns busy; kept,
 * the gem takes its place. Its label says what the song is: not in the library yet.
 */
@Composable
private fun AddToLibraryButton(ui: Ui, t: Track, play: GemPlay, color: Color, size: Dp = 48.dp, icon: Dp = 26.dp) {
    val feel = LocalFeel.current
    val busy = Web.getting[t.id] == true
    val source = remember { MutableInteractionSource() }
    GemPress(play, source)
    val label = stringResource(if (busy) R.string.getting_song else R.string.add_to_library)
    Box(
        Modifier.size(size).clip(CircleShape)
            .clickable(source, StillRipple, enabled = !busy, role = Role.Button) {
                val x = Previews.song(t.id) ?: return@clickable Toasts.previewSave(app.still.music.StillMusicApp.text(R.string.web_failed, t.title))
                Web.get(x) { kept ->
                    feel?.play(if (kept != null) Tap.Confirm else Tap.Reject)
                    // Above the player: it is open.
                    Toasts.previewSave(app.still.music.StillMusicApp.text(if (kept != null) R.string.web_got else R.string.web_failed, t.title))
                }
            }
            .semantics { contentDescription = label }
            .testTag("addToLibrary"),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) Spinner(color, 22.dp)
        else GlyphIcon(StillGlyph.Get, color, icon, Modifier.graphicsLayer {
            val f = play.frame()
            scaleX = f.scale; scaleY = f.scale
        })
    }
}

private fun titleStyle(th: StillTheme, small: Boolean) =
    th.type.heading.copy(color = th.c.text, fontSize = if (small) 17.sp else 22.sp, lineHeight = if (small) 22.sp else 28.sp, fontWeight = FontWeight(680), letterSpacing = (-0.4).sp)
private fun artistStyle(th: StillTheme, small: Boolean) = th.type.body.copy(color = th.c.muted, fontSize = if (small) 14.sp else 17.sp)

/**
 * A neighbour's title and artist while the carousel moves (DeckTitles): [TitleRow]'s look, place for place, as
 * plain words, so nothing in it takes a touch and its line never runs; it becomes the real row as it lands.
 */
@Composable
private fun TitleWords(t: Track, liked: Boolean, star: Boolean, modifier: Modifier) {
    val th = LocalStill.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            MarqueeLine(t.id, true) { BasicText(t.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, style = titleStyle(th, false)) }
            val artist = t.artist.ifBlank { stringResource(R.string.unknown_artist) }
            MarqueeLine(t.id, true) {
                BasicText(artist, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, style = artistStyle(th, false))
            }
        }
        // As the real row: a song only listened to shows the arrow and no star. The star keeps its place while the
        // words slide, empty: a neighbour's moment is not known yet.
        if (t.preview && !liked) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { GlyphIcon(StillGlyph.Get, th.c.text, 26.dp) }
        else {
            if (star) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { GlyphIcon(StillGlyph.Star, th.c.text, 26.dp) }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { GlyphIcon(if (liked) StillGlyph.GemFilled else StillGlyph.Gem, th.c.text, 26.dp) }
        }
    }
}

/**
 * The song's time: a thin line with a tall touch band (56 dp, centred on it, reaching into the empty room above
 * and over the time labels). Grabbed anywhere in the band it follows the finger's x, however far the finger
 * drifts up or down; held, the line thickens a little and a thumb grows from its end, and the clock shows where
 * it will go. The line itself is drawn from the position in drawing only; the labels change once a second.
 */
@Composable
private fun Scrubber(deck: Deck, t: Track, pos: () -> Long) {
    val th = LocalStill.current
    val view = androidx.compose.ui.platform.LocalView.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val scrub = remember { Scrub() }
    // Before the player knows the length (a song not started yet), the library's: both times always show.
    val known = deck.durationMs.takeIf { it > 0 } ?: (t.duration * 1000).toLong()
    val dur = known.coerceAtLeast(1L)
    // Under the finger, its place; let go, still there until the player reports it is (no step back to where the
    // song was, then on); then the player's, meeting it on a short ease if it played on meanwhile.
    val song by androidx.compose.runtime.rememberUpdatedState(t.id)
    val k = { scrub.at ?: scrub.held?.takeIf { scrub.heldFor == song } ?: (pos().toFloat() / dur + scrub.meet.value).coerceIn(0f, 1f) }
    val at by remember(dur) { derivedStateOf { (k() * dur).toLong() / 1000L * 1000L } }
    val held by remember { derivedStateOf { scrub.at != null } }
    val label = stringResource(R.string.position)
    val currentDur by androidx.compose.runtime.rememberUpdatedState(dur)
    val kNow by androidx.compose.runtime.rememberUpdatedState(k)
    // The song moves there; the knob and the clock stay where they were let go.
    val seekTo = { f: Float ->
        scrub.heldFrom = pos()
        scrub.heldFor = song
        scrub.held = f
        deck.seek((f * currentDur).toLong())
    }
    // Another song, a skip or another device's jump: the line runs from where it showed to its new place on the
    // strip spring instead of blinking there (as on the computer). Under the finger and after a seek of its own it
    // stays as it is; with less motion it is simply there. Only the line's drawing reads the run.
    val reducedNow = reducedMotion()
    val lineWidth = remember { floatArrayOf(0f) }
    LaunchedEffect(reducedNow) {
        var last = -1f
        var lastAt = 0L
        val started = android.os.SystemClock.uptimeMillis()
        androidx.compose.runtime.snapshotFlow { pos().toFloat() / currentDur }.collect { raw ->
            val now = raw.coerceIn(0f, 1f)
            val at = android.os.SystemClock.uptimeMillis()
            // Paused, the place is looked at only when it changes: nothing could have played meanwhile.
            val played = if (deck.playing) at - lastAt else 0L
            val jumped = last >= 0f && at - started > SEEK_SETTLE_MS && scrub.at == null && scrub.held == null &&
                GlyphMotion.seekJumped(last, now, currentDur, played, lineWidth[0])
            if (jumped && reducedNow) { if (scrub.meet.value != 0f) scrub.meet.snapTo(0f) }
            else if (jumped) {
                val shown = (last + scrub.meet.value).coerceIn(0f, 1f)
                scope.launch {
                    scrub.meet.snapTo(shown - now)
                    scrub.meet.animateTo(0f, StillTokens.stripSpring.spec())
                }
            }
            last = now
            lastAt = at
        }
    }
    LaunchedEffect(scrub.held, t.id) {
        val target = scrub.held ?: return@LaunchedEffect
        // Another song meanwhile (the next one came in, a crossfade handed over): its own place, at once.
        if (scrub.heldFor != t.id) { scrub.held = null; return@LaunchedEffect }
        val targetMs = (target * dur).toLong()
        val t0 = androidx.compose.runtime.withFrameMillis { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameMillis { it }
            if (now - t0 >= NowMath.SEEK_HOLD_MS || NowMath.seekArrived(pos(), targetMs, scrub.heldFrom, now - t0)) break
        }
        // From the place let go to the player's in one short ease, never a step.
        // (The gap is in place before the hold ends, in the same frame.)
        scrub.meet.snapTo(target - (pos().toFloat() / dur).coerceIn(0f, 1f))
        scrub.held = null
        scope.launch { scrub.meet.animateTo(0f, tween(NowMath.SEEK_MEET_MS, easing = StillTokens.easeOut)) }
    }
    val sidePx = with(LocalDensity.current) { NowMath.SCRUB_SIDE_DP.dp.toPx() }
    Column(Modifier.fillMaxWidth().height(NowLayout.SCRUB.dp).padding(horizontal = 24.dp)) {
        Box(Modifier.fillMaxWidth().height(24.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val h = scrub.hold.value
                lineWidth[0] = size.width
                val line = lerp(NowMath.SCRUB_LINE_DP, NowMath.SCRUB_LINE_HELD_DP, h).dp.toPx()
                val y = (size.height - line) / 2f
                val r = CornerRadius(line / 2f)
                val x = size.width * k()
                drawRoundRect(th.c.text.copy(alpha = 0.18f), Offset(0f, y), Size(size.width, line), r)
                // What has played always ends in a whole round cap (a dot of the line's radius at the start), never a sliver.
                drawRoundRect(th.c.text, Offset(0f, y), Size(x.coerceIn(line, size.width), line), r)
                // The thumb grows out of the line's end while it is held.
                if (h > 0f) drawCircle(th.c.text, lerp(line / 2f, NowMath.SCRUB_THUMB_HELD_DP.dp.toPx() / 2f, h), Offset(x.coerceIn(line / 2f, size.width - line / 2f), size.height / 2f))
            }
            // The touch band: taller than the bar and a little wider, centred on it.
            Box(
                Modifier
                    .layout { m, c ->
                        val bandH = NowMath.SCRUB_BAND_DP.dp.roundToPx()
                        val side = NowMath.SCRUB_SIDE_DP.dp.roundToPx()
                        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth + 2 * side, bandH))
                        layout(c.maxWidth, c.maxHeight) { p.place(-side, (c.maxHeight - bandH) / 2) }
                    }
                    .scrubBand(scrub, scope, view, sidePx, current = { kNow() }, durationMs = { currentDur }) { f -> seekTo(f) }
                    .semantics {
                        contentDescription = label
                        progressBarRangeInfo = ProgressBarRangeInfo(k(), 0f..1f)
                        setProgress { v -> seekTo(v); true }
                    },
            )
        }
        Row(Modifier.fillMaxWidth()) {
            val tone = if (held) th.c.text else th.c.muted
            BasicText(clock(at), style = ThemeType.small.copy(color = tone, fontSize = 12.sp))
            Spacer(Modifier.weight(1f))
            if (deck.loading) BasicText(stringResource(R.string.loading), Modifier.shimmer(true), style = ThemeType.small.copy(color = th.c.muted, fontSize = 12.sp))
            else SpeedCue(deck)
            Spacer(Modifier.weight(1f))
            BasicText(if (known > 0) "-" + clock((known - at).coerceAtLeast(0L)) else "", style = ThemeType.small.copy(color = tone, fontSize = 12.sp))
        }
    }
}

/**
 * Speed and reverb under the controls, [k] of the way in: the row is as tall as [k] of its [height] and fades with it,
 * cut at its foot while it folds, so its place and the cover's give way together. Away (0), it is not there at all.
 */
@Composable
private fun FoldingSpeedRow(deck: Deck, k: Float, height: Float, stacked: Boolean = true) {
    if (k <= 0f) return
    if (k >= 1f) return SpeedRow(deck, stacked)
    Box(Modifier.fillMaxWidth().height((height * k).dp).clipToBounds().graphicsLayer { alpha = k }) {
        Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) { SpeedRow(deck, stacked) }
    }
}

/**
 * With the sliders put away, a quiet word between the times while an effect still plays: the speed ("0.85x") when it
 * is not 1.00x, "Reverb" when there is any, both as "0.85x · Reverb". Muted like the times, no chip, no dot: the
 * value itself, where Loading shows. Nothing while the sliders are there or nothing is changed.
 */
@Composable
private fun SpeedCue(deck: Deck) {
    val sp = app.still.music.Speed
    if (!sp.shown || !sp.hidden) return
    @Suppress("UNUSED_VARIABLE") val v = sp.version
    val speed = sp.of(deck.currentId)
    val reverb = sp.reverbOf(deck.currentId)
    val words = listOfNotNull(sp.label(speed).takeIf { !sp.isOne(speed) }, stringResource(R.string.reverb).takeIf { reverb > 0f })
    if (words.isEmpty()) return
    BasicText(words.joinToString(" · "), Modifier.testTag("speedCue"), style = ThemeType.small.copy(color = LocalStill.current.c.muted, fontSize = 12.sp, fontFeatureSettings = "tnum"))
}

/**
 * Shuffle, previous, play, next, repeat (NowTransport.kt: the press, the morph, the hand). A sideways swipe anywhere
 * on the row is the cover's: the carousel follows it and skips (December 2026: "so I can swipe there as well");
 * the axis is decided past the touch slop, so a tap is still a tap and up or down still moves the player.
 */
@Composable
private fun Controls(ui: Ui, covers: CoverDeck, height: Dp = NowLayout.CONTROLS.dp) {
    val deck = ui.deck
    // The system's own setting, read here (ui.reduced is set by the island, which may compose after this).
    val reduced = reducedMotion()
    Row(Modifier.fillMaxWidth().height(height).testTag("transport")
        .deckSwipe(covers, enabled = { ui.expand.value >= 1f }) { deckSongs(ui, covers) }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        ModeButton(stringResource(R.string.shuffle), deck.shuffle, reduced, { c -> ShuffleGlyph(deck.shuffle, c, 22.dp, reduced) }) { deck.shuffleTo(!deck.shuffle) }
        SkipButton(stringResource(R.string.previous), -1, true, reduced) { deck.previous() }
        PlayButton(deck, reduced)
        val canNext = canSkip(deck)
        SkipButton(stringResource(R.string.next), 1, canNext, reduced) { deck.next() }
        val one = deck.repeat == Player.REPEAT_MODE_ONE
        ModeButton(stringResource(if (one) R.string.repeat_one else R.string.repeat), deck.repeat != Player.REPEAT_MODE_OFF, reduced,
            { c -> RepeatGlyph(repeatMode(deck.repeat), c, 22.dp, reduced) }) { deck.cycleRepeat() }
    }
}

// Keep the full touch target, but give the press and the selected fill the same circular edge.
private val modeTarget = 52.dp
private val modeDisc = 40.dp
private val modeInset = (modeTarget - modeDisc) / 2
private val modePress = StillPress(modeInset, modeInset, modeDisc / 2)

/**
 * Shuffle or repeat: turned on, its disc opens from the centre as a circle whose radius grows (solid from the
 * start, a few percent past and back on the tear spring), and the glyph lights with the edge; turned off, the
 * radius closes back to the centre in 120 ms. The glyph moves on its own ([glyph], ShuffleGlyph and RepeatGlyph).
 * The radius and the glyph's colour are read while drawing, so nothing recomposes per frame. Less motion: a fade.
 */
@Composable
private fun ModeButton(name: String, on: Boolean, reduced: Boolean, glyph: @Composable (() -> Color) -> Unit, click: () -> Unit) {
    val th = LocalStill.current
    val c = th.c
    val disc = remember { Animatable(if (on) 1f else 0f) }
    LaunchedEffect(on, reduced) {
        val to = if (on) 1f else 0f
        when {
            reduced -> disc.animateTo(to, tween(GlyphMotion.FADE_MS, easing = StillTokens.easeOut))
            on -> disc.animateTo(to, StillTokens.tearSpring.spec())
            else -> disc.animateTo(to, tween(GlyphMotion.DISC_CLOSE_MS, easing = StillTokens.easeOut))
        }
    }
    IconButton(stringResource(if (on) R.string.mode_on else R.string.mode_off, name), click, size = modeTarget, press = modePress) {
        Box(Modifier.size(modeDisc).drawBehind {
            val k = disc.value
            if (k <= 0f) return@drawBehind
            if (reduced) drawCircle(MusicFill.press(th.dark), radius = size.minDimension * 0.5f, alpha = k.coerceIn(0f, 1f))
            else drawCircle(MusicFill.press(th.dark), radius = size.minDimension * 0.5f * k)
        }, contentAlignment = Alignment.Center) {
            glyph { lerp(c.muted, c.text, disc.value.coerceIn(0f, 1f)) }
        }
    }
}

/**
 * Now Playing's title and artist, sliding with the cover's carousel: while a finger has it (or a skip lands) the
 * songs either side have their words beside it, a share of a step away ([DeckMath.TITLE_TRAVEL_DP]), and each is
 * there only near the middle, so the words slide out and the next ones slide in, in step with the covers. At rest
 * a song that changes by itself (a button, the music moving on) crossfades as before; one that slid in is simply
 * there. Positions and alphas are read in the layer only. Less motion: the crossfade only.
 */
@Composable
private fun DeckTitles(ui: Ui, covers: CoverDeck, t: Track, modifier: Modifier, actions: List<CustomAccessibilityAction>) {
    val snap = ui.library.now
    val travel = with(LocalDensity.current) { DeckMath.TITLE_TRAVEL_DP.dp.toPx() }
    val reduced = reducedMotion()
    val engaged = covers.held != null && !reduced
    val top = (if (reduced) covers.arriving else null) ?: covers.top(t) { snap.track(it) } ?: t
    fun Modifier.slid(id: String) = graphicsLayer {
        // The last drag composition may still draw after land() cleared held. Resolve it by
        // live role too, or every old row resets to full opacity at the origin for a frame.
        if (!engaged && covers.held == null) return@graphicsLayer
        val p = covers.titleAt(id)
        if (p == null) { alpha = 0f; return@graphicsLayer }
        translationX = p * travel * covers.unit()
        alpha = DeckMath.titleAlpha(p)
    }
    Box(modifier.testTag("nowTitles")) {
        // The songs either side, words only (nothing in them takes a touch), under the one in the middle.
        if (engaged) for (side in intArrayOf(-1, 1)) {
            val id = covers.sideId(side) ?: continue
            val song = snap.keptPreview(id) ?: snap.track(id) ?: continue
            if (id == top.id) continue
            key(id) { TitleWords(song, ui.library.isLiked(id), app.still.music.ShuffleMemory.button, Modifier.fillMaxSize().slid(id).clearAndSetSemantics { }) }
        }
        // A swipe has already animated both rows. Discard its outgoing transition entirely,
        // keeping AnimatedContent's crossfade for buttons, autoplay and reduced motion.
        key(covers.titleEpoch) {
            androidx.compose.animation.AnimatedContent(
                top, Modifier.fillMaxSize(),
                transitionSpec = {
                    androidx.compose.animation.fadeIn(tween(StillTokens.segmentSlideMs, easing = StillTokens.easeOut)) togetherWith
                        androidx.compose.animation.fadeOut(tween(StillTokens.segmentSlideMs, easing = StillTokens.easeOut)) using null
                },
                contentKey = { it.id },
                label = "title",
            ) { song -> TitleRow(ui, song, Modifier.fillMaxSize().slid(song.id), actions = actions) }
        }
    }
}

/* ------------------------------------------------------------------ queue */

/**
 * The queue over Now Playing: a compact header (title, artist, play and next; the small cover is PlayerLayer's)
 * fading in as the big controls fade out, and the list rising from below with the finger. It takes every touch
 * in its place, so the faded controls under it never get one.
 */
@Composable
private fun QueueSheet(ui: Ui, t: Track, motion: PanelMotion, headStart: Dp = 20.dp + 64.dp + 14.dp) {
    val k = motion.k
    Column(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }) {
        PanelHead(ui, t, { ((k.value - 0.45f) / 0.55f).coerceIn(0f, 1f) }, headStart, rise = { (1f - k.value) * 16.dp.toPx() })
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            QueuePanel(ui, motion, Modifier.graphicsLayer {
                val p = k.value
                translationY = (1f - p) * motion.distance
                // It shows once the big title has mostly gone, so the two never read through each other.
                alpha = ((p - 0.3f) / 0.4f).coerceIn(0f, 1f)
            })
        }
    }
}

/**
 * The queue's compact head (and the lyrics' on a wide window): the song's title and artist, play and next. The small
 * cover beside it is PlayerLayer's, upright; [start] leaves room for it. [fade] and [rise] are read in drawing.
 */
@Composable
private fun PanelHead(ui: Ui, t: Track, fade: androidx.compose.ui.unit.Density.() -> Float, start: Dp, rise: androidx.compose.ui.unit.Density.() -> Float = { 0f }) {
    val th = LocalStill.current
    val deck = ui.deck
    Row(
        Modifier.fillMaxWidth().height(76.dp)
            .graphicsLayer { alpha = fade(); translationY = rise() }
            .padding(start = start, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = ThemeType.heading.copy(color = th.c.text, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight(680), letterSpacing = (-0.4).sp))
            BasicText(t.artist.ifBlank { stringResource(R.string.unknown_artist) }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.sp))
        }
        val tapped = remember { LongArray(1) }
        IconButton(stringResource(if (deck.playing) R.string.pause else R.string.play), { deck.toggle(tapped[0]) }, size = 48.dp, modifier = Modifier.tapTime(tapped)) {
            if (deck.loading) Spinner(th.c.text, 34.dp)
            StillPlayPause(deck.playing, th.c.text, 24.dp)
        }
        val canNext = canSkip(deck)
        IconButton(stringResource(R.string.next), { deck.next() }, size = 48.dp, enabled = canNext) {
            GlyphIcon(StillGlyph.SkipNext, th.c.text, 24.dp, Modifier.quieter(!canNext))
        }
    }
}

/**
 * What plays next: songs queued by hand first, then the rest of the list.
 * Tap jumps there, swipe left removes, hold (or the grip) lifts a song: the
 * others glide out of its way, the list scrolls by itself near its edges,
 * and the new place is told to the player once, on drop. Pulled down at its
 * top, the list lowers the queue back into the big view.
 */
@Composable
private fun QueuePanel(ui: Ui, motion: PanelMotion, modifier: Modifier = Modifier) {
    val th = LocalStill.current
    val deck = ui.deck
    val snap = ui.library.now
    val d = LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val state = rememberLazyListState()
    val reorder = remember(state) { QueueReorder(state, ui.scope, view) { it.key } }
    reorder.edgeZone = with(d) { NowMath.EDGE_ZONE_DP.dp.toPx() }
    reorder.edgeSpeed = with(d) { NowMath.EDGE_SPEED_DP.dp.toPx() }
    val upcoming = deck.upNext
    // Resolve visibility before lifting. A preview or library refresh cannot insert or
    // remove a row under the finger, and an invisible entry cannot become the drop anchor.
    val fromDeck = remember(upcoming, snap) {
        queueRows(upcoming).mapNotNull { row -> snap.track(row.entry.id)?.let { row.copy(track = it) } }
    }
    LaunchedEffect(fromDeck) { reorder.sourceChanged() }
    val rows = reorder.local ?: fromDeck
    val queued = rows.filter { it.entry.queued }
    val rest = rows.filterNot { it.entry.queued }.take(200)
    reorder.shown(rows, listOf(queued.map { it.key }, rest.map { it.key }))
    val lifted = reorder.lifted
    val settling = reorder.settling
    val queuedTitle = stringResource(R.string.next_in_queue)
    val pending = deck.queuePending
    val showPending by produceState(false, pending) {
        if (pending) kotlinx.coroutines.delay(300)
        value = pending
    }
    val restTitle = when {
        showPending -> stringResource(R.string.queue_pending)
        deck.from.isNotBlank() -> stringResource(R.string.next_from, deck.from)
        else -> stringResource(R.string.up_next)
    }
    val placement = remember { spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, IntOffset(1, 1)) }
    val fadeIn = remember { tween<Float>(220, easing = StillTokens.easeOut) }
    val fadeOut = remember { tween<Float>(180, easing = StillTokens.easeOut) }
    // However the list's own drag ends (a lift without a fling, the system taking it), the queue settles open or closed.
    val watchLift = Modifier.pointerInput(motion) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final) } while (e.changes.any { it.pressed })
            motion.listLifted()
        }
    }
    LazyColumn(modifier.fillMaxSize().then(watchLift).nestedScroll(motion.nested), state, contentPadding = PaddingValues(bottom = 12.dp)) {
        if (queued.isEmpty() && rest.isEmpty()) item(key = "none") { Note(stringResource(if (showPending) R.string.queue_pending else R.string.nothing_next)) }
        listOf(queued to queuedTitle, rest to restTitle).forEach { (list, title) ->
            if (list.isEmpty()) return@forEach
            item(key = "h:${if (list === queued) "queued" else "rest"}") {
                BasicText(title, Modifier.animateItem(fadeIn, placement, fadeOut).padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.label.copy(color = th.c.text, fontSize = 15.sp))
            }
            items(list, key = { it.key }) { r ->
                val t = r.track ?: return@items
                val held = r.key == lifted || r.key == settling
                val pick = { reorder.pick(r.key) }
                val drop = {
                    reorder.dropIt(immediate = deck.playingOn != null) { heldRow, places ->
                        // Read the landing neighbour from the frozen order, never from a later report.
                        val landed = reorder.local.orEmpty()
                        val at = landed.indexOfFirst { it.key == heldRow.key }
                        deck.moveAfter(heldRow.entry, landed.getOrNull(at - 1)?.entry, places)
                    }
                }
                QueueRow(ui, t, r.entry,
                    Modifier.animateItem(fadeIn, if (held) null else placement, fadeOut)
                        .zIndex(if (held) 1f else 0f)
                        .graphicsLayer {
                            translationY = reorder.offsetOf(r.key)
                            val l = reorder.liftOf(r.key)
                            val s = 1f + NowMath.LIFT_SCALE * l
                            scaleX = s; scaleY = s
                        },
                    // At rest a row is clear, so the backdrop shows through; lifted, it lights up (RowLift).
                    fill = { if (app.still.music.Sound.coverBehind) Color.Transparent else th.canvas },
                    lift = { reorder.liftOf(r.key) },
                    hold = reorder.holdModifier(r.key, pick, drop),
                    grip = reorder.gripModifier(r.key, pick, drop))
            }
        }
    }
}

@Composable
private fun QueueRow(ui: Ui, t: Track, e: QueueEntry, modifier: Modifier, fill: () -> Color, lift: () -> Float, hold: Modifier, grip: Modifier) {
    val th = LocalStill.current
    val feel = LocalFeel.current
    val deck = ui.deck
    val remove = stringResource(R.string.remove_from_queue)
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val swipe = remember { Animatable(0f) }
    val arm = with(LocalDensity.current) { 90.dp.toPx() }
    Box(modifier.fillMaxWidth().height(60.dp)) {
        // The red only where the row has moved away (a clear row on the backdrop must not be tinted by it).
        if (swipe.value < 0f) Row(Modifier.fillMaxSize().drawBehind {
                drawRect(th.danger.copy(alpha = if (swipe.value < -arm) 0.85f else 0.25f), Offset(size.width + swipe.value, 0f), Size(-swipe.value, size.height))
            }.padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(StillGlyph.Trash, Color.White, 20.dp)
        }
        Row(
            Modifier.fillMaxSize().graphicsLayer { translationX = swipe.value }.drawBehind {
                    drawRect(fill())
                    // Lifted: it only gets brighter, the press light a little stronger (RowLift).
                    val l = lift()
                    if (l > 0f) RowLift.draw(this, th.c.text, l, QueuePress)
                }
                .pointerInput(e) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (swipe.value < -arm) { feel?.play(Tap.Confirm); deck.remove(e) }
                            ui.scope.launch { swipe.animateTo(0f, StillTokens.dropSpring.spec()) }
                        },
                        onDragCancel = { ui.scope.launch { swipe.animateTo(0f, StillTokens.dropSpring.spec()) } },
                    ) { c, dx ->
                        c.consume()
                        val before = swipe.value
                        val next = (before + dx).coerceAtMost(0f)
                        if ((before < -arm) != (next < -arm)) feel?.play(if (next < -arm) Tap.Arm else Tap.Disarm)
                        ui.scope.launch { swipe.snapTo(next) }
                    }
                }
                .clickable(remember { MutableInteractionSource() }, QueuePress, role = Role.Button) { deck.jump(e) }
                // After the click, so a held row never also plays.
                .then(hold)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(remove) { deck.remove(e); true },
                        CustomAccessibilityAction(up) { deck.move(e, -1); true },
                        CustomAccessibilityAction(down) { deck.move(e, 1); true },
                    )
                }
                .padding(start = 20.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SongCover(t, 44.dp, radius = Corners.SMALL)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BasicText(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 15.sp, fontWeight = FontWeight(520)))
                BasicText(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
            }
            val gripLabel = stringResource(R.string.drag_to_move)
            Box(Modifier.size(48.dp).semantics { contentDescription = gripLabel }.then(grip), contentAlignment = Alignment.Center) {
                GlyphIcon(StillGlyph.Grip, th.c.muted, 22.dp)
            }
        }
    }
}

/* ----------------------------------------------------------------- lyrics */

/** The words from the song's own file; timed lines follow the song and a tap jumps there. */
@Composable
private fun LyricsPanel(t: Track, pos: () -> Long, deck: Deck) {
    val th = LocalStill.current
    val ly by produceState(LyricsReader.cached(t.id) to LyricsReader.known(t.id), t.id) {
        if (value.second || t.preview) { value = value.first to true; return@produceState }
        val r = withContext(Dispatchers.IO) { runCatching { LyricsReader.read(t) }.getOrNull() }
        value = r to true
    }
    // Still reading: big skeleton lines where the words will be; the words fade in over them.
    androidx.compose.animation.Crossfade(ly.second, animationSpec = tween(240, easing = StillTokens.easeOut), label = "lyrics") { known ->
        val lyrics = ly.first
        when {
            !known -> {
                val reading = stringResource(R.string.lyrics_loading)
                Box(Modifier.semantics { contentDescription = reading }) { LyricsSkeleton() }
            }
            lyrics == null || lyrics.text.isBlank() -> Note(stringResource(R.string.no_lyrics), Modifier.padding(top = 12.dp))
            lyrics.timed != null -> TimedLyrics(lyrics, pos, deck)
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp)) {
                BasicText(lyrics.text, style = ThemeType.heading.copy(color = th.c.text.copy(alpha = 0.9f), fontSize = 21.sp, lineHeight = 30.sp, fontWeight = FontWeight(620), letterSpacing = (-0.3).sp))
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TimedLyrics(lyrics: Lyrics, pos: () -> Long, deck: Deck) {
    val th = LocalStill.current
    val lines = lyrics.timed ?: return
    val at by remember(lines) { derivedStateOf { lines.indexOfLast { it.first <= pos() + 250 }.coerceAtLeast(0) } }
    val state = rememberLazyListState()
    val dragged by remember { derivedStateOf { state.isScrollInProgress } }
    var lastTouch by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { if (dragged) lastTouch = System.currentTimeMillis() }
    LaunchedEffect(at) {
        if (System.currentTimeMillis() - lastTouch > 3000) state.animateScrollToItem(at.coerceAtLeast(0), -state.layoutInfo.viewportSize.height / 3)
    }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
        itemsIndexed(lines, key = { i, _ -> i }) { i, (ms, line) ->
            val lit = i == at
            BasicText(line.ifBlank { "♪" },
                Modifier.fillMaxWidth().clip(rounded(8.dp)).clickable(role = Role.Button) { deck.seek(ms) }.padding(vertical = 7.dp),
                style = ThemeType.heading.copy(color = th.c.text.copy(alpha = if (lit) 1f else 0.32f), fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight(680), letterSpacing = (-0.3).sp))
        }
    }
}

/** Round the moving surface, this much (dp) still takes a touch, so a finger that lands just on its edge catches it. */
internal const val HIT_SLOP = 8f

/** Where a touch takes the moving player: the surface on screen ([left], [top], [right], [tall], rounded by [r]), [slop] larger all round. */
private class SurfaceHit(private val left: Float, private val top: Float, private val right: Float, private val tall: Float, private val r: Float, private val slop: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(left - slop, top - slop, right + slop, top + tall + slop, CornerRadius(r + slop)))
    override fun equals(other: Any?) = other is SurfaceHit && other.left == left && other.top == top && other.right == right && other.tall == tall && other.r == r && other.slop == slop
    override fun hashCode() = ((((left.hashCode() * 31 + top.hashCode()) * 31 + right.hashCode()) * 31 + tall.hashCode()) * 31 + r.hashCode()) * 31 + slop.hashCode()
}

/** The player's surface in the Now Playing layer's own space: inset by left on both sides, tall from the top, rounded by r. */
private class SurfaceShape(private val left: Float, private val right: Float, private val tall: Float, private val r: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(left, 0f, right.coerceAtMost(size.width), tall.coerceAtMost(size.height), CornerRadius(r)))
    override fun equals(other: Any?) = other is SurfaceShape && other.left == left && other.right == right && other.tall == tall && other.r == r
    override fun hashCode() = ((left.hashCode() * 31 + right.hashCode()) * 31 + tall.hashCode()) * 31 + r.hashCode()
}

/**
 * Taps on the big cover without waiting: the first tap acts at once (no double-tap delay),
 * and a second tap within the double-tap timeout calls [onDoubleTap] instead of a second [onTap]
 * (none: every tap is a tap). With [onLongPress], a finger held still that long does it instead of a tap.
 * A drag (skip or close) is consumed by the deck and never counts as a tap.
 */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.coverTaps(onTap: () -> Unit, onDoubleTap: (() -> Unit)?, onLongPress: (() -> Unit)? = null) {
    var last = 0L
    awaitEachGesture {
        awaitFirstDown()
        val waited: Any? = if (onLongPress == null) waitForUpOrCancellation()
            else withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() ?: Unit }
        if (onLongPress != null && waited == null) {
            // Held: the rest of this touch is the hold's.
            last = 0L
            onLongPress()
            while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.none { it.pressed }) break }
            return@awaitEachGesture
        }
        val up = waited as? androidx.compose.ui.input.pointer.PointerInputChange ?: return@awaitEachGesture
        val now = up.uptimeMillis
        if (onDoubleTap != null && last != 0L && now - last <= viewConfiguration.doubleTapTimeoutMillis) { last = 0L; onDoubleTap() }
        else { last = now; onTap() }
    }
}
