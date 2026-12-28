package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.R
import app.still.music.StillMusicApp
import app.still.music.Toasts
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import app.still.music.Track

/* ------------------------------------------------------------------ words */

@Composable
fun songsText(n: Int) = pluralStringResource(R.plurals.songs_count, n, n)

/** "42 min" or "1 h 12 min" for a list's length. */
@Composable
fun lengthText(seconds: Double): String {
    val min = (seconds / 60).toInt()
    return if (min >= 60) stringResource(R.string.hours, min / 60, min % 60) else stringResource(R.string.minutes, min.coerceAtLeast(1))
}

/**
 * How much room songs take, counted as Windows Explorer counts it (GB of 1024³), as on the computer
 * (app.js bytes): "7.1 GB" ("7,1 GB" in German), whole GB from 100 GB, whole MB under 1 GB. Null when
 * no song's size is known (December 2026).
 */
fun sizeText(tracks: List<Track>, locale: java.util.Locale): String? {
    val b = tracks.sumOf { it.size.coerceAtLeast(0L) }
    if (b == 0L) return null
    val gb = b / 1024.0 / 1024.0 / 1024.0
    val mb = b / 1024.0 / 1024.0
    fun n(v: Double, digits: Int) = java.text.NumberFormat.getNumberInstance(locale).apply {
        maximumFractionDigits = digits; minimumFractionDigits = 0; roundingMode = java.math.RoundingMode.HALF_UP
    }.format(v)
    return if (gb >= 1) "${n(gb, if (gb < 100) 1 else 0)} GB" else "${n(kotlin.math.max(1.0, mb), 0)} MB"
}

/** The size in the phone's language, or null when unknown. */
@Composable
fun sizeText(tracks: List<Track>): String? {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return remember(tracks, locale) { sizeText(tracks, locale) }
}

/** All songs' line in Library: "1663 songs · 7.1 GB", the size only when known. */
@Composable
fun allSongsLine(tracks: List<Track>) = listOfNotNull(songsText(tracks.size), sizeText(tracks)).joinToString(" · ")

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/* ------------------------------------------------------------------ headings */

/** A tab's first page: its name, large, and at most one button beside it. */
@Composable
fun PageTitle(title: String, lead: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val t = LocalStill.current
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 6.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        lead?.invoke()
        BasicText(title, Modifier.weight(1f).semantics { heading() }, maxLines = 1, style = ThemeType.heading.copy(color = t.c.text, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight(700), letterSpacing = (-0.9).sp))
        trailing?.invoke()
    }
}

/** A section on a page; the whole heading opens more when there is more. */
@Composable
fun SectionHeader(title: String, sub: String? = null, onMore: (() -> Unit)? = null, top: Dp = 22.dp, trailing: (@Composable () -> Unit)? = null) {
    val t = LocalStill.current
    val more = stringResource(R.string.show_all)
    Row(
        Modifier.fillMaxWidth().padding(top = top, bottom = ShelfSpacing.caption).padding(horizontal = 8.dp).clip(rounded(12.dp))
            .then(if (onMore != null) Modifier.clickable(role = Role.Button, onClickLabel = more, onClick = onMore) else Modifier)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, Modifier.semantics { heading() }, style = ThemeType.heading.copy(color = t.c.text, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight(680), letterSpacing = (-0.4).sp))
            if (sub != null) BasicText(sub, style = ThemeType.small.copy(color = t.c.muted, fontSize = 13.sp))
        }
        if (onMore != null) GlyphIcon(StillGlyph.ChevronRight, t.c.muted, 18.dp)
        trailing?.invoke()
    }
}

/** A pushed page's bar: one back button, and the page's name once its own heading scrolls away. */
@Composable
fun BackBar(title: String, shown: Float, onMore: (() -> Unit)? = null, back: Boolean = true) {
    val t = LocalStill.current
    val ui = LocalUi.current
    val editor = LocalPlaylistTitle.current
    Box(Modifier.fillMaxWidth().background(t.canvas.copy(alpha = shown.coerceIn(0f, 1f))).padding(top = topRoom())) {
        // Back and the menu stand at the page column's edges (a wide window), clear of the camera's cutout.
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp + LocalFrame.current.side), verticalAlignment = Alignment.CenterVertically) {
            // A tab's own first page (Settings among the tabs) has nothing to go back to.
            if (back) IconButton(stringResource(R.string.back), { if (editor?.draft != null) editor.finish(false) else ui.pop() }, size = 48.dp, nudgeX = -PressFeel.NUDGE_DP.dp) { GlyphIcon(StillGlyph.Back, t.c.text, 22.dp) }
            else Spacer(Modifier.width(16.dp))
            BasicText(title, Modifier.weight(1f).graphicsLayer { alpha = shown.coerceIn(0f, 1f) }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = ThemeType.label.copy(color = t.c.text, fontSize = 16.sp))
            if (onMore != null) IconButton(stringResource(R.string.more), onMore, size = 48.dp) { GlyphIcon(StillGlyph.More, t.c.text, 22.dp) }
            else Spacer(Modifier.width(48.dp))
        }
        if (shown >= 1f) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp).background(t.c.text.copy(alpha = 0.06f)))
    }
}

/* ------------------------------------------------------------------ loading */

/** A quiet turning arc: something is on its way (a cold song from home, a save). */
@Composable
fun Spinner(color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val angle = if (reducedMotion()) null else rememberInfiniteTransition(label = "spin")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(modifier.size(size)) {
        val w = this.size.minDimension * 0.11f
        drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w))
        drawArc(color, angle?.value ?: 0f, 100f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/* ------------------------------------------------------------------ songs */

/**
 * Play next (or Add to queue) with its toast (the song's cover, and [from]: where that cover is on screen, so it
 * flies into the toast), and Undo in the toast that takes exactly that song
 * back out (queuedToUndo), so a swipe that was not meant costs one tap. No Undo when nothing
 * played yet (the song simply starts) or another device plays (its queue is that device's).
 */
fun queueSong(deck: app.still.music.Deck, t: Track, next: Boolean, res: android.content.res.Resources, from: androidx.compose.ui.geometry.Rect? = null) {
    val canUndo = deck.currentId != null && deck.playingOn == null
    val before = deck.upNext.map { it.id }
    val entryId = if (next) deck.playNext(t.id) else deck.addToQueue(t.id)
    val text = res.getString(if (next) R.string.plays_next else R.string.queued, t.title)
    val verb = res.getString(if (next) R.string.toast_plays_next else R.string.toast_queued)
    val mark = if (next) app.still.music.ToastMark.PlayNext else app.still.music.ToastMark.Queue
    if (!canUndo) return Toasts.song(t, verb, mark, text, from = from)
    Toasts.song(t, verb, mark, text, res.getString(R.string.undo), from) { app.still.music.queuedToUndo(deck.upNext, before, t.id, entryId)?.let(deck::remove) }
}

/**
 * A song. Tap plays, hold (or the one options button) opens everything
 * else. Swipe right to play it next, left to add it to the queue: the row
 * follows the finger and only a glyph shows in the gap (RowSwipe.kt). A
 * clearly sideways swipe is the row's where no page lies that way; where one
 * does, a quick one (a flick) goes to the pages, also when it turns quick
 * after the row took it. It gets heavier toward the trigger and arms with a tick and a
 * pop once the finger slows past it; let go and it runs, with Undo in the
 * toast. Then the row springs home (Apple Music's leading and trailing
 * swipes, Mail's feel).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    t: Track,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onPress: (() -> Unit)? = null,
    /** A finger lands on it: found songs start fetching at home before the tap ends. */
    onDown: (() -> Unit)? = null,
    /** The explicit mark before the artist; home sends `explicit` for library songs. */
    explicit: Boolean = t.isExplicit,
    /** Reorderable playlist rows own the long press, including the menu on release. */
    hold: Modifier? = null,
    moveActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val ui = LocalUi.current
    val th = LocalStill.current
    val feel = LocalFeel.current
    val deck = ui.deck
    val current = deck.currentId == t.id
    val loading = current && deck.loading
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val metrics = remember(density) { RowSwipe.Metrics(density) }
    val reduced = reducedMotion()
    val view = LocalView.current
    // What each swipe does: play next and add to queue, unless a pack or you chose others (PackGestures).
    LocalPacks.current?.version
    val right = PackGestures.of("row.swipeRight", "playNext")
    val left = PackGestures.of("row.swipeLeft", "queue")
    val look = remember(right, left) { RowSwipe.Look.song(right, left) }
    val swipe = remember(metrics, look) { RowSwipeState(scope, metrics, reduced, look).also { s -> s.onArm = { RowSwipe.hapticArm(view, it) } } }
    val nextLabel = right?.let { if (it == "playNext") stringResource(R.string.play_next) else PackGestures.title(it) }
    val queueLabel = left?.let { if (it == "queue") stringResource(R.string.add_queue) else PackGestures.title(it) }
    val moreLabel = stringResource(R.string.more)
    val res = androidx.compose.ui.platform.LocalContext.current.resources

    // Where the cover is (read only when a swipe queues it, so it can fly from there into the toast).
    val coverAt = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    fun act(dir: Int) = (if (dir > 0) right else left)?.let { PackGestures.run(ui, t, it, res, coverAt[0]?.takeIf { c -> c.isAttached }?.let { c -> androidx.compose.ui.geometry.Rect(c.positionInWindow(), c.size.toSize()) }) }
    val onAct by rememberUpdatedState<(Int) -> Unit> { act(it) }
    // Presses to .98 like every row in Still (DESIGN.md, Touch).
    val press = remember { MutableInteractionSource() }

    Box(modifier.fillMaxWidth().height(64.dp).drawBehind { drawRowSwipe(swipe, metrics, th.c.text, th.c.muted, th.canvas) }) {
        Row(
            Modifier.fillMaxSize().graphicsLayer { translationX = swipe.offset }.pressable(press, 0.98f)
                .then(if (onDown != null) Modifier.pointerInput(onDown) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); onDown() } } else Modifier)
                .rowSwipe(swipe, LocalPages.current) { onAct(it) }
                .combinedClickable(press, RowPress, onClick = { onPress?.invoke(); onPlay() }, onLongClick = if (hold == null) ({ ui.menu = t }) else null, role = Role.Button)
                .then(hold ?: Modifier)
                .semantics {
                    customActions = listOfNotNull(
                        nextLabel?.let { CustomAccessibilityAction(it) { act(1); true } },
                        queueLabel?.let { CustomAccessibilityAction(it) { act(-1); true } },
                        CustomAccessibilityAction(moreLabel) { ui.menu = t; true },
                    ) + moveActions
                }
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (number != null) {
                TrackNumber(number, current, loading, deck.playing, deck.playingOn == null, reduced)
            } else {
                SongCover(t, 48.dp, Modifier.onPlaced { coverAt[0] = it }, radius = Corners.ROW) {
                    if (loading || current) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                        if (loading) Spinner(Color.White, 22.dp) else LiveBars(deck.playing, Color.White, size = 18.dp, here = deck.playingOn == null)
                    }
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                BasicText(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 15.5.sp, fontWeight = FontWeight(if (current) 650 else 520)))
                val sub = if (loading) stringResource(R.string.loading) else subtitle ?: listOf(t.artist.ifBlank { stringResource(R.string.unknown_artist) }, t.album).filter { it.isNotBlank() }.joinToString(" · ")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (explicit && !loading) ExplicitBadge()
                    BasicText(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
                }
            }
            RowGem(t.id)
            if (trailing != null) trailing()
            else IconButton(moreLabel, { ui.menu = t }, size = 48.dp) { GlyphIcon(StillGlyph.More, th.c.muted, 20.dp) }
        }
    }
}

/**
 * A numbered row's slot (an album's track number, 30 dp): the playing song shows the three bars where its number
 * was, as rows with a cover show them over the cover, and the spinner while it loads; the number fades back once
 * it is no longer the current song. TalkBack hears the number either way.
 */
@Composable
private fun TrackNumber(number: Int, current: Boolean, loading: Boolean, playing: Boolean, here: Boolean, reduced: Boolean) {
    val th = LocalStill.current
    val shows = if (loading) 2 else if (current) 1 else 0
    Box(Modifier.width(30.dp).height(20.dp).testTag("trackNumber").semantics { if (shows != 0) contentDescription = "$number" }, contentAlignment = Alignment.CenterStart) {
        androidx.compose.animation.Crossfade(shows, animationSpec = tween(if (reduced) 0 else 200, easing = StillTokens.easeOut), label = "number") { s ->
            Box(Modifier.fillMaxSize().testTag(if (s == 2) "trackLoading" else if (s == 1) "trackBars" else "trackDigits"), contentAlignment = Alignment.CenterStart) {
                when (s) {
                    2 -> Spinner(th.c.text, 16.dp)
                    1 -> LiveBars(playing, th.c.text, size = 16.dp, here = here)
                    else -> BasicText("$number", style = ThemeType.small.copy(color = th.c.muted, fontSize = 14.sp))
                }
            }
        }
    }
}

/** Whether home (or the source it came from) marks the song explicit. */
val Track.isExplicit: Boolean get() = raw.optBoolean("explicit")

/**
 * The explicit mark, as on the computer (app.css .xp): a small "E" plate in the muted colour before the artist,
 * the letter in the canvas colour. Screen readers hear "Explicit".
 */
@Composable
fun ExplicitBadge(modifier: Modifier = Modifier) {
    val th = LocalStill.current
    val label = stringResource(R.string.explicit)
    Box(
        modifier.padding(end = 6.dp).height(15.dp).widthIn(min = 15.dp).clip(RoundedCornerShape(3.dp)).background(th.c.muted)
            .clearAndSetSemantics { contentDescription = label }.padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText("E", style = ThemeType.small.copy(color = th.canvas, fontSize = 9.5.sp, lineHeight = 9.5.sp, fontWeight = FontWeight(700)))
    }
}

/** A row that leads somewhere: a tile or cover, a name, a line under it. */
@Composable
fun NavRow(
    title: String, subtitle: String?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null,
    /** Around the row (its layer when lifted). */
    modifier: Modifier = Modifier,
    /** After the click: a hold that lifts the row takes the press, so it never also opens it. */
    hold: Modifier = Modifier,
    /** Concentric with the leading cover: Library's 58 dp tiles by default, [RowPress] around a 48 dp cover. */
    press: StillPress = LibraryPress,
    leading: @Composable () -> Unit,
) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = 68.dp).pressable(source, 0.98f).clickable(source, press, role = Role.Button, onClick = onClick).then(hold).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 16.sp, fontWeight = FontWeight(560)))
            // A count that changes (a like, a song kept or deleted) rolls in anew instead of blinking.
            if (subtitle != null) RollText(subtitle, ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
        }
        // The chevron leans the way the row leads while the finger is on it.
        if (trailing != null) trailing() else GlyphIcon(StillGlyph.ChevronRight, th.c.muted.copy(alpha = 0.7f), 18.dp, Modifier.pressNudge(source, x = 2.dp))
    }
}

/** A card on a shelf: a square picture and two lines. */
@Composable
fun ShelfCard(title: String, subtitle: String?, width: Dp = 148.dp, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, cover: @Composable (Dp) -> Unit) {
    ShelfTile(title, width, onClick, onLongClick, cover) {
        if (subtitle != null) {
            val th = LocalStill.current
            BasicText(subtitle, Modifier.padding(bottom = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = ThemeType.small.copy(color = th.quiet, fontSize = 12.5.sp))
        }
    }
}

@Composable
internal fun ShelfTile(
    title: String, width: Dp, onClick: () -> Unit, onLongClick: (() -> Unit)?,
    cover: @Composable (Dp) -> Unit, credit: @Composable () -> Unit,
) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier.width(width).pressable(source, 0.97f).clip(rounded(Corners.TILE))
            .combinedClickableCompat(source, onClick, onLongClick),
    ) {
        Box(Modifier.shelfArrival()) { cover(width) }
        Spacer(Modifier.height(ShelfSpacing.caption))
        Column(Modifier.shelfArrival(words = true)) {
        BasicText(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 14.sp, fontWeight = FontWeight(560)))
        Spacer(Modifier.height(ShelfSpacing.credit))
        credit()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.combinedClickableCompat(source: MutableInteractionSource, onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier {
    return combinedClickable(source, StillRipple, role = Role.Button, onLongClick = onLongClick, onClick = onClick)
}

/** A round pill button with a glyph and a word: Play, Shuffle, Get songs. [playing]: a big Play's glyph folds into pause. */
@Composable
fun ActionPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = false, glyph: StillGlyph? = null, playGlyph: Boolean = false, busy: Boolean = false, height: Dp = 48.dp, big: Boolean = false, playing: Boolean = false, compact: Boolean = false,
    /** Long words at a large font take a second line instead of running out of the pill. */
    wraps: Boolean = false) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    val fg = if (filled) th.canvas else th.c.text
    Row(
        modifier.then(if (wraps) Modifier.heightIn(min = height) else Modifier.height(height)).pressable(source, if (reducedMotion()) 1f else StillTokens.pressScale).clip(pillShape())
            .background(if (filled) th.c.text else th.c.text.copy(alpha = 0.09f))
            .clickable(source, StillRipple, enabled = !busy, role = Role.Button, onClick = onClick).padding(horizontal = if (compact) 12.dp else 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            busy -> Spinner(fg, 18.dp)
            playGlyph -> if (big) StillPlayPause(playing, fg, 22.dp) else GlyphIcon(StillGlyph.Play, fg, 18.dp)
            glyph != null -> GlyphIcon(glyph, fg, 18.dp)
        }
        if (busy || playGlyph || glyph != null) Spacer(Modifier.width(if (big) 10.dp else 8.dp))
        BasicText(text, if (wraps) Modifier.padding(vertical = 6.dp) else Modifier, maxLines = if (wraps) 3 else 1,
            style = ThemeType.label.copy(color = fg, fontSize = if (big) 18.sp else if (compact) 14.sp else 15.sp, textAlign = if (wraps) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Unspecified))
    }
}

/** A round button beside a page's Play pill (shuffle, queue, get): the quiet pill's tone, one glyph. */
@Composable
fun RoundAction(description: String, onClick: () -> Unit, size: Dp = 54.dp, busy: Boolean = false, icon: @Composable (Color) -> Unit) {
    val th = LocalStill.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(size).pressable(source, StillTokens.pressScale).clip(CircleShape).background(th.c.text.copy(alpha = 0.09f))
            .clickable(source, StillRipple, enabled = !busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { if (busy) Spinner(th.c.muted, 20.dp) else icon(th.c.text) }
}

/** Plain words in a page, for empty states and notes. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    val th = LocalStill.current
    BasicText(text, modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
}

/** Room under a page's last row, clear of the mini player and the tab bar. */
@Composable
fun EndRoom() = Spacer(Modifier.height(bottomRoom()))

/** Song ids of present tracks, to hand to the deck. */
fun List<Track>.ids() = map { it.id }

/** Shuffled, with one artist's songs spread apart when that can be done (app.js shuffleInPlace). */
/** A list's Shuffle: its round goes on where it left off (ShuffleMemory, [key] the list's), one artist's songs apart. */
fun shuffleOf(ts: List<Track>, key: String? = null): List<String> {
    val artists = ts.associate { it.id to it.artist }
    return app.still.music.ShuffleMemory.order(ts.ids(), key) { artists[it] }
}

fun text(id: Int, vararg a: Any) = StillMusicApp.text(id, *a)
