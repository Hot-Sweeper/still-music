// Bring your music over: the page. A pill for the link, then the lists it offers as covers to pick from, and a bar
// in reach of the thumb that brings them (Bring.kt does the work; app/bring.js is the computer's page).
package app.still.music.ui

import app.still.kit.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.BringList
import app.still.music.MusicLink
import app.still.music.R
import app.still.music.Sources

/** A cover left out steps back this far, as on the computer. */
private const val LEFT_OUT = 0.38f

@Composable
fun BringScreen() {
    val ui = LocalUi.current
    val bring = ui.bring
    val feel = LocalFeel.current
    val title = stringResource(R.string.bring_title)
    // Which links are playlists here already, worked out once per library, not per tile.
    val playlists = ui.library.now.playlists
    val here = remember(playlists) { buildMap { for (pl in playlists) for (ref in pl.importedFrom) putIfAbsent(ref, pl.id) } }
    // The hand hears how it went, on this page or on none.
    var ran by remember { mutableStateOf(bring.running) }
    LaunchedEffect(bring.running) {
        if (ran && !bring.running) feel?.play(if (bring.marks.values.any { it.state == BringMark.State.Failed }) Tap.Reject else Tap.Confirm)
        ran = bring.running
    }
    val grid = rememberLazyGridState()
    var barHeight by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = LocalFrame.current.side
        val room = maxWidth - 40.dp - side * 2
        // Two on a phone, more where there is room, as Library's covers.
        val columns = ((room + 16.dp) / (148.dp + 16.dp)).toInt().coerceAtLeast(2)
        val cell = (room - 16.dp * (columns - 1)) / columns
        val foot = if (bring.hasBar) with(LocalDensity.current) { barHeight.toDp() } + FOOT_GAP else 0.dp
        val own = bring.lists.filter { it.by == null }
        val theirs = bring.lists.filter { it.by != null }
        LazyVerticalGrid(
            GridCells.Fixed(columns), Modifier.fillMaxSize().testTag("bringGrid"), grid,
            contentPadding = PaddingValues(start = 20.dp + side, end = 20.dp + side, top = topRoom() + 52.dp, bottom = bottomRoom() + foot),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            wide("head") { Head(title, bring) }
            if (bring.found) {
                val mine = (if (bring.songs.isNotEmpty()) listOfNotNull(bring.listFor(Bring.SONGS)?.let { Bring.SONGS to it }) else emptyList()) + own.map { it.ref to it }
                lists("own", mine, bring, here, cell) { if (bring.name.isNotEmpty()) stringResource(R.string.bring_of, bring.name) else stringResource(R.string.bring_yours) }
                lists("follow", theirs.map { it.ref to it }, bring, here, cell) { stringResource(R.string.bring_follow) }
                // What a profile never shows: how the liked songs come too.
                if (bring.songs.isEmpty() && bring.marks.isEmpty()) wide("liked") { HowTo(StillGlyph.Gem, stringResource(R.string.bring_howLiked), stringResource(R.string.bring_liked_how)) }
            }
        }
        val shown by remember { derivedStateOf { if (grid.firstVisibleItemIndex > 0) 1f else 0f } }
        BackBar(title, shown)
        if (bring.hasBar) Foot(ui, bring, Modifier.align(Alignment.BottomCenter)) { barHeight = it }
    }
}

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

/** The page's name, the pill for a link, what came of it, and until something is found how to get one. */
@Composable
private fun Head(title: String, bring: Bring) {
    val th = LocalStill.current
    val ui = LocalUi.current
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        BasicText(title, Modifier.semantics { heading() }, style = ThemeType.heading.copy(color = th.c.text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight(700)))
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.bring_note), Modifier.widthIn(max = HOME_PILL_MAX), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
        Spacer(Modifier.height(18.dp))
        LinkField(bring)
        val says = bring.says
        val line = if (says != null) stringResource(says) else if (bring.busy) stringResource(R.string.bring_looking) else null
        if (line != null) BasicText(line, Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
        if (bring.profile && bring.lists.isEmpty()) BasicText(stringResource(R.string.bring_empty), Modifier.padding(top = 14.dp).widthIn(max = HOME_PILL_MAX),
            style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
        if (!bring.found) {
            Spacer(Modifier.height(14.dp))
            // Back from the other app with a link: one tap, and only this tap reads the clipboard.
            ActionPill(stringResource(R.string.bring_paste), { ui.imports.clip(context).let { if (it != null) bring.look(it.toString()) else bring.look("?") } },
                Modifier.widthIn(max = HOME_PILL_MAX).fillMaxWidth(), filled = true, glyph = StillGlyph.Link, busy = bring.busy, wraps = true)
            Spacer(Modifier.height(20.dp))
            HowTo(StillGlyph.Playlist, stringResource(R.string.bring_howLists), stringResource(R.string.bring_lists_how))
            HowTo(StillGlyph.Gem, stringResource(R.string.bring_howLiked), stringResource(R.string.bring_liked_how))
        }
    }
}

@Composable
private fun HowTo(glyph: StillGlyph, title: String, note: String) {
    val th = LocalStill.current
    Row(Modifier.widthIn(max = HOME_PILL_MAX).fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) { }) {
        GlyphIcon(glyph, th.c.muted, 20.dp, Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(600)))
            Spacer(Modifier.height(2.dp))
            BasicText(note, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp, lineHeight = 19.sp))
        }
    }
}

/** Search's pill with a link in it. A paste is looked at at once and never lands in the field: it can be a megabyte. */
@Composable
private fun LinkField(bring: Bring) {
    val th = LocalStill.current
    var focused by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.bring_place)
    SearchPill(Modifier.widthIn(max = HOME_PILL_MAX), lit = { if (focused) 1f else 0f }, flat = true, ring = { if (focused) 1f else 0f }, glyph = StillGlyph.Link) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (bring.field.isEmpty()) BasicText(hint, maxLines = 1, overflow = TextOverflow.Ellipsis, style = searchHint())
            BasicTextField(
                bring.field,
                { now ->
                    val pasted = now.length >= bring.field.length + 8
                    if (pasted && MusicLink.holdsLink(now)) { bring.field = MusicLink.shared(now)?.url.orEmpty(); bring.look(now) }
                    else bring.field = now.take(8192)
                },
                Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = hint },
                singleLine = true,
                textStyle = searchTyped(),
                cursorBrush = SolidColor(th.c.text),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { bring.look(bring.field) }),
            )
        }
        // Typed by hand: the way on, as the keyboard's own Go.
        if (bring.busy) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Spinner(th.c.muted, 20.dp) }
        else if (bring.field.isNotEmpty()) IconButton(stringResource(R.string.bring_look), { bring.look(bring.field) }) { GlyphIcon(StillGlyph.ArrowRight, th.c.text, 20.dp) }
    }
}

/* ------------------------------------------------------------------ lists */

private fun LazyGridScope.lists(key: String, rows: List<Pair<String, BringList>>, bring: Bring, here: Map<String, String>, cell: Dp, title: @Composable () -> String) {
    if (rows.isEmpty()) return
    wide("$key-h") {
        val th = LocalStill.current
        // What is brought already has nothing left to pick.
        val open = rows.map { it.first }.filter { bring.marks[it]?.state != BringMark.State.Here }
        val all = open.all(bring::isPicked)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(title(), Modifier.weight(1f).semantics { heading() },
                style = ThemeType.heading.copy(color = th.c.text, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight(680), letterSpacing = (-0.4).sp))
            if (open.size > 1 && !bring.running) {
                Spacer(Modifier.width(12.dp))
                ActionPill(stringResource(if (all) R.string.bring_none else R.string.bring_all), { bring.pick(open, !all) }, Modifier.widthIn(max = 200.dp), height = 36.dp, compact = true, wraps = true)
            }
        }
    }
    items(rows, key = { "$key:${it.first}" }, contentType = { "tile" }) { (ref, l) -> BringTile(ref, l, bring, here[l.ref], cell) }
}

/**
 * One list: the whole tile picks it. Picked, its cover is whole with a check on its corner, else it steps back; on its
 * way the check turns into a spinner; brought over, the tile opens the playlist it is now.
 */
@Composable
private fun BringTile(ref: String, l: BringList, bring: Bring, hereId: String?, size: Dp) {
    val th = LocalStill.current
    val ui = LocalUi.current
    val reduced = reducedMotion()
    val mark = bring.marks[ref]
    val picked = bring.isPicked(ref)
    val done = mark?.state == BringMark.State.Here
    val count = l.total?.let { songsText(it) }
    val says = when (mark?.state) {
        BringMark.State.Failed -> stringResource(R.string.bring_failed)
        BringMark.State.Coming -> stringResource(R.string.bring_coming)
        BringMark.State.Waiting -> stringResource(R.string.bring_waiting)
        else -> if (!done && hereId != null && !picked) stringResource(R.string.bring_here)
            else listOfNotNull(count, l.by?.ifBlank { null }?.let { stringResource(R.string.bring_by, it) }).joinToString(", ")
    }
    val full = done || mark?.state == BringMark.State.Coming || (picked && mark?.state != BringMark.State.Waiting)
    val light by animateFloatAsState(if (full) 1f else LEFT_OUT, tween(if (reduced) 0 else 240, easing = StillTokens.easeOut), label = "cover")
    val check by animateFloatAsState(if (full) 1f else 0f, tween(if (reduced) 0 else 200, easing = StillTokens.easeOut), label = "check")
    val source = remember { MutableInteractionSource() }
    val press = if (done) mark.id?.let { id -> { ui.push(Route.Playlist(id)) } } else if (bring.running) null else ({ bring.pick(listOf(ref), !picked) })
    Column(
        Modifier.width(size).pressable(source, 0.97f).clip(rounded(Corners.TILE))
            .clickable(source, StillRipple, enabled = press != null, role = if (done) Role.Button else Role.Checkbox, tap = if (done) Tap.Press else Tap.Segment) { press?.invoke() }
            .then(if (done) Modifier else Modifier.semantics { toggleableState = ToggleableState(picked) }),
    ) {
        Box {
            Box(Modifier.graphicsLayer { alpha = light }) { ListCover(ref, l, size) }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(10.dp).size(30.dp)
                    .graphicsLayer { alpha = check; val s = 0.8f + 0.2f * check; scaleX = s; scaleY = s }
                    .clip(CircleShape).background(th.c.text),
                contentAlignment = Alignment.Center,
            ) { if (mark?.state == BringMark.State.Coming) Spinner(th.canvas, 18.dp) else GlyphIcon(StillGlyph.Check, th.canvas, 18.dp) }
        }
        Spacer(Modifier.height(ShelfSpacing.caption))
        BasicText(l.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text, fontSize = 14.sp, fontWeight = FontWeight(560)))
        Spacer(Modifier.height(ShelfSpacing.credit))
        BasicText(says, Modifier.padding(bottom = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = ThemeType.small.copy(color = if (mark?.state == BringMark.State.Failed) th.dangerWords else th.quiet, fontSize = 12.5.sp))
    }
}

@Composable
private fun ListCover(ref: String, l: BringList, size: Dp) {
    val th = LocalStill.current
    if (ref == Bring.SONGS) return GlyphTile(StillGlyph.GemFilled, size, radius = Corners.TILE, fill = th.c.text.copy(alpha = 0.16f), tint = th.c.text)
    val cover = rememberCoverState("bring:" + l.ref, l.cover, size)
    val image = cover.image
    when {
        image != null -> {
            val shown = remember(image) { androidx.compose.animation.core.Animatable(if (cover.arrived) 0f else 1f) }
            LaunchedEffect(image) { shown.animateTo(1f, tween(220, easing = StillTokens.easeOut)) }
            Spacer(Modifier.size(size).clip(rounded(Corners.TILE)).background(th.c.text.copy(alpha = 0.07f)).drawBehind { drawCover(image, alpha = shown.value) })
        }
        cover.waiting -> Box(Modifier.size(size).skeleton(rounded(Corners.TILE)))
        else -> GlyphTile(StillGlyph.Playlist, size, radius = Corners.TILE)
    }
}

/* -------------------------------------------------------------------- bar */

/** The bar's distance to the player's pill and the tabs under it. */
private val FOOT_GAP = 8.dp

/** The bar over the page's end, with the page fading out under it and under the chrome below. */
@Composable
private fun Foot(ui: Ui, bring: Bring, modifier: Modifier, onHeight: (Int) -> Unit) {
    val th = LocalStill.current
    val frame = LocalFrame.current
    val below = glideDp(islandBottom() + chromePlace(ui).height, frame.width to frame.height)
    val canvas = th.canvas
    Box(
        modifier.fillMaxWidth().drawBehind {
            // Its own fade, from above the bar down: solid behind it, as the chrome's scrim is behind the chrome.
            val fade = FadeRoom.toPx()
            drawRect(Brush.verticalGradient(0f to canvas.copy(alpha = 0f), 0.5f to canvas.copy(alpha = 0.55f), 1f to canvas, startY = 0f, endY = fade))
        }.padding(top = FadeRoom, start = 12.dp + frame.side, end = 12.dp + frame.side, bottom = below + FOOT_GAP),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.widthIn(max = HOME_PILL_MAX).fillMaxWidth().onSizeChanged { onHeight(it.height) }
                .drawBehind { drawIsland(th, Offset.Zero, size, th.corner(24.dp).toPx()) }.padding(12.dp),
        ) { Bar(ui, bring) }
    }
}

/** What happens with the picked lists: the switch and the button, then how far it is, then how it went. */
@Composable
private fun Bar(ui: Ui, bring: Bring) {
    val picks = bring.picks
    val here = bring.brought
    when {
        bring.running -> Lines(stringResource(R.string.bring_running, "$here", "${bring.marks.size}"), stringResource(R.string.bring_runningNote))
        picks.isNotEmpty() -> {
            val again = picks.all { bring.marks[it]?.state == BringMark.State.Failed }
            val words = if (again) stringResource(R.string.bring_again, "${picks.size}") else pluralStringResource(R.plurals.bring_go, picks.size, "${picks.size}")
            Halves({
                if (bring.canGet) SwitchRow(StillGlyph.Download, stringResource(R.string.bring_get), stringResource(if (bring.get) R.string.bring_getNote else R.string.bring_getOff), bring.get) { bring.get = it }
                else Lines(null, stringResource(R.string.bring_missing))
            }) { ActionPill(words, { bring.go() }, it.testTag("bringGo"), filled = true, wraps = true) }
        }
        here > 0 -> {
            val snap = ui.library.now
            // How many of the songs that came over can play already.
            val (n, have) = remember(snap, bring.marks.toMap()) {
                val ids = bring.marks.values.mapNotNull { it.id }.toSet()
                val songs = snap.playlists.filter { it.id in ids }.flatMap { snap.resolve(it) }
                songs.size to songs.count { it.track != null }
            }
            Halves({ Lines(pluralStringResource(R.plurals.bring_done, here, "$here"), if (have == n) songsText(n) else stringResource(R.string.bring_songs, "$n", "$have") + " " + stringResource(if (bring.canGet && bring.get) R.string.bring_rest else R.string.bring_missing)) }) {
                // Nothing to play and nowhere to get it from: the first songs come from this phone.
                if (have == 0 && !bring.canGet && !Sources.canKeep) ActionPill(stringResource(R.string.add_from_phone), { ui.pickSongs?.invoke() }, it, filled = true, wraps = true)
                else ActionPill(stringResource(R.string.bring_home), { ui.leaveBring() }, it, filled = true, wraps = true)
            }
        }
    }
}

/** Home, from whichever page this was opened on; that page is back at its start. */
private fun Ui.leaveBring() {
    val from = page
    select(Page.Home)
    if (from != Page.Home) stack(from).let { s -> while (s.size > 1) s.removeAt(s.lastIndex) }
}

/** The words over the button; on a wide window beside it, so a phone on its side keeps its page. */
@Composable
private fun Halves(words: @Composable () -> Unit, button: @Composable (Modifier) -> Unit) {
    if (LocalFrame.current.wide) Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { words() }
        Spacer(Modifier.width(12.dp))
        button(Modifier.widthIn(max = 260.dp))
    } else Column {
        words()
        Spacer(Modifier.height(10.dp))
        button(Modifier.fillMaxWidth())
    }
}

@Composable
private fun Lines(title: String?, note: String) {
    val th = LocalStill.current
    Column(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 4.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.Center) {
        if (title != null) BasicText(title, style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(600)))
        BasicText(note, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
    }
}
