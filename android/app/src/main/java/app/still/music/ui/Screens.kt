package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Mix
import app.still.music.PlaylistItem
import app.still.music.R
import app.still.music.Sync
import app.still.music.Toasts
import app.still.music.Track
import app.still.music.track
import app.still.music.Previews
import app.still.music.Web
import app.still.music.WebSong
import app.still.music.followMix
import app.still.music.uniqueKeys

/* =================================================================== Home */

@Composable
fun HomeScreen() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val snap = ui.library.now
    val deck = ui.deck
    val recentName = stringResource(R.string.recently_played)
    val picksName = stringResource(R.string.taste_picks)
    val newName = stringResource(R.string.new_arrivals)
    val mixesName = stringResource(R.string.mixes)
    val mixesSub = stringResource(R.string.mixes_sub)
    val listsName = stringResource(R.string.playlists)
    val releasesName = stringResource(R.string.taste_releases)
    val maybeName = stringResource(R.string.taste_might_like)
    val albumsName = stringResource(R.string.albums)
    val artistsName = stringResource(R.string.artists)
    val wantedName = stringResource(R.string.wanted)
    val order = baseHome()
    if (snap.shown.isNotEmpty() && !app.still.music.Perf.firstFrame) {
        val activity = androidx.activity.compose.LocalActivity.current
        androidx.compose.runtime.LaunchedEffect(Unit) {
            androidx.compose.runtime.withFrameNanos { }
            if (!app.still.music.Perf.firstFrame) {
                app.still.music.Perf.firstFrame = true
                app.still.music.Perf.log("first-library-frame ${app.still.music.Perf.sinceStart()}ms")
                activity?.reportFullyDrawn()
            }
        }
    }
    // With two pages, search starts here: its pill at the top, and a pull down from the top opens it.
    val pull = if (ui.layout != app.still.music.NavLayout.ThreeTabs) rememberHomePull(ui) else null
    // On a wide window the words and rows keep to the page's column; the shelves still run to the window's edges.
    val side = LocalFrame.current.side
    val col = Modifier.padding(horizontal = side)
    val air = homeAir(LocalFrame.current)
    val free: (() -> Unit)? = if (snap.shown.isNotEmpty()) ({ startFreeplay(ui) }) else null
    LazyColumn(Modifier.fillMaxSize().then(if (pull != null) Modifier.searchPull(pull) else Modifier), contentPadding = PaddingValues(top = topRoom())) {
        // Home's head, the computer's: the live mark and Still Music centred, the search pill with Freeplay at its end under
        // them, air above and below; the gear quietly in the top corner. Pulled, the head rises with the pill and fades, for search.
        item(key = "title") {
            val fieldTop = with(LocalDensity.current) { searchFieldTop().toPx() }
            HomeHead(ui, col.homeHeadPull(ui, pull, fieldTop), air)
        }
        if (pull != null) item(key = "search") {
            Box(col.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                HomeSearchPill(ui, pull, free, Modifier.padding(start = 16.dp, end = 16.dp, top = air.gap, bottom = ShelfSpacing.section))
            }
        } else if (free != null) item(key = "freeplay") {
            // Three tabs: search is its own tab, so Home's head is the name alone, and Freeplay stands under it on its own (the desktop's narrow Home).
            Box(col.fillMaxWidth().padding(top = air.gap, bottom = ShelfSpacing.section), contentAlignment = Alignment.TopCenter) { FreeplayAlone(free) }
        }
        if (snap.shown.isEmpty()) {
            item(key = "empty") { Box(col) { if (!Sync.connected && !app.still.music.Sources.canFind) ConnectCard() else EmptyCard() } }
        }
        val rec = app.still.music.Recommendations
        val profile = app.still.music.Profile
        @Suppress("UNUSED_VARIABLE") val lessened = profile.changes
        val picks = rec.result.picks.mapNotNull { snap.byId[it] }.filter { it.id !in snap.archived && !profile.blocked(it.id) }
        // Found in the background (Discover): only listened to until kept (the menu keeps or likes one).
        val releases = profile.shown(rec.releases)
        val maybe = profile.shown(rec.suggestions)
        val recent = snap.recentlyPlayed().take(14)
        val newest = snap.shown.take(8)
        // The sections in the order a pack or you chose (Layout, Home), those left out hidden; nothing chosen, the phone's own.
        for (section in order) when (section) {
            "foryou" -> if (picks.isNotEmpty()) {
                val name = picksName
                item(key = "taste-h") { Box(col) { HomeHeading(name) } }
                item(key = "taste") {
                    Shelf(picks) { i, t ->
                        SongTile(t) { deck.play(picks.ids(), i, name) }
                    }
                }
            }
            "releases" -> if (releases.isNotEmpty()) {
                item(key = "releases-h") { Box(col) { HomeHeading(releasesName) } }
                item(key = "releases") { FoundShelf(releases, releasesName) }
            }
            "discover" -> if (maybe.isNotEmpty()) {
                item(key = "might-h") { Box(col) { HomeHeading(maybeName) } }
                item(key = "might") { FoundShelf(maybe, maybeName) }
            }
            "recent" -> if (recent.isNotEmpty()) {
                item(key = "recent-h") { Box(col) { HomeHeading(recentName) } }
                item(key = "recent") {
                    Shelf(recent) { i, t ->
                        SongTile(t) { deck.play(recent.ids(), i, recentName) }
                    }
                }
            }
            "mixes" -> if (snap.mixes.isNotEmpty() || app.still.music.Sound.mixing) {
                item(key = "mixes-h") { Box(col) { HomeHeading(mixesName, mixesSub) } }
                item(key = "mixes") {
                    // While the first mixes are worked out, their shelf as a skeleton; then the real one fades in in its place.
                    androidx.compose.animation.Crossfade(snap.mixes.isNotEmpty(), Modifier.padding(bottom = ShelfSpacing.section), animationSpec = androidx.compose.animation.core.tween(240, easing = StillTokens.easeOut), label = "mixes") { ready ->
                        if (!ready) Box(col) { ShelfSkeleton() }
                        else Shelf(ui.library.now.mixes) { _, m ->
                            ShelfCard(m.name, songsText(m.tracks.size), onClick = { ui.push(Route.Mix(m.id)) }) { CollageCover(m.tracks, it, radius = Corners.TILE, glyph = StillGlyph.Mix) }
                        }
                    }
                }
            }
            "playlists" -> if (snap.playlists.isNotEmpty()) {
                item(key = "lists-h") { Box(col) { HomeHeading(listsName, onMore = { ui.select(Page.Library) }) } }
                item(key = "lists") {
                    Shelf(snap.playlists, Modifier.padding(bottom = ShelfSpacing.section)) { _, pl ->
                        val ts = remember(pl, snap) { snap.resolve(pl).mapNotNull { it.track } }
                        Box(Modifier.playlistFold(ui, pl.id, tile = true)) {
                            ShelfCard(pl.name, songsText(pl.items.size), onClick = { ui.push(Route.Playlist(pl.id)) }, onLongClick = { ui.playlistMenu = pl }) { PlaylistCover(pl, ts, it, radius = Corners.TILE) }
                        }
                    }
                }
            }
            // Shortcuts, Albums, Artists and Wanted: on Home only when a pack or you put them there.
            "shortcuts" -> if (snap.shown.isNotEmpty()) item(key = "shortcuts") { Box(col) { HomeShortcuts(ui, snap) } }
            "albums" -> if (snap.albums.isNotEmpty()) {
                item(key = "albums-h") { Box(col) { HomeHeading(albumsName, onMore = { ui.push(Route.Albums) }) } }
                item(key = "albums") {
                    Shelf(snap.albums.take(16)) { _, a ->
                        ShelfCard(a.name, a.artist.ifBlank { null }, onClick = { ui.push(Route.Album(a.key)) }) { SongCover(a.tracks.firstOrNull { it.hasCover } ?: a.tracks[0], it, radius = Corners.TILE) }
                    }
                }
            }
            "artists" -> if (snap.artists.isNotEmpty()) {
                item(key = "artists-h") { Box(col) { HomeHeading(artistsName, onMore = { ui.push(Route.Artists) }) } }
                item(key = "artists") {
                    Shelf(snap.artists.take(16)) { _, a ->
                        ShelfCard(a.name, songsText(a.tracks.size), onClick = { ui.push(Route.Artist(a.name)) }) { SongCover(a.tracks.firstOrNull { it.hasCover } ?: a.tracks[0], it, shape = CircleShape) }
                    }
                }
            }
            "missing" -> if (snap.missing.isNotEmpty()) item(key = "missing") {
                Box(col.padding(bottom = ShelfSpacing.section)) {
                    NavRow(wantedName, songsText(snap.missing.size), { ui.push(Route.Wanted) }, press = RowPress) { GlyphTile(StillGlyph.Missing, 52.dp, radius = Corners.LIBRARY) }
                }
            }
            "added" -> if (newest.isNotEmpty()) {
                item(key = "new-h") { Box(col) { HomeHeading(newName, onMore = { ui.push(Route.AllSongs) }) } }
                itemsIndexed(newest, key = { _, t -> "new:" + t.id }, contentType = { _, _ -> "song" }) { i, t -> SongRow(t, { deck.play(snap.shown.take(100).ids(), i, newName) }, col) }
            }
        }
        item(key = "end") { EndRoom() }
    }
}

/**
 * Home's sections on the phone, in order (contracts/layouts.json home.sections): a pack's or your own, or the
 * phone's own order when nobody chose one (Shortcuts, Wanted, Albums and Artists only when chosen).
 */
@Composable
private fun baseHome(): List<String> = LocalPackLayout.current.home ?: HOME_PHONE

/** The phone's own order of Home (as it always was). */
private val HOME_PHONE = listOf("foryou", "releases", "discover", "recent", "mixes", "playlists", "added")

/**
 * Home's shortcuts, as on the phone's web app: Liked, the first mixes and playlists and All songs as small tiles,
 * two to a row, eight at most. A tap opens it.
 */
@Composable
private fun HomeShortcuts(ui: Ui, snap: app.still.music.Snapshot) {
    val th = LocalStill.current
    class Quick(val key: String, val name: String, val open: Route, val cover: @Composable (androidx.compose.ui.unit.Dp) -> Unit)
    val liked = stringResource(R.string.liked)
    val all = stringResource(R.string.all_songs)
    val quicks = buildList {
        add(Quick("liked", liked, Route.Liked) { GlyphTile(StillGlyph.GemFilled, it, radius = Corners.ROW) })
        snap.mixes.take(3).forEach { m -> add(Quick("mix:" + m.id, m.name, Route.Mix(m.id)) { CollageCover(m.tracks, it, radius = Corners.ROW, glyph = StillGlyph.Mix) }) }
        snap.playlists.take(7).forEach { pl -> add(Quick("playlist:" + pl.id, pl.name, Route.Playlist(pl.id)) { PlaylistCover(pl, snap.resolve(pl).mapNotNull { r -> r.track }, it, radius = Corners.ROW) }) }
        add(Quick("all", all, Route.AllSongs) { GlyphTile(StillGlyph.Songs, it, radius = Corners.ROW) })
    }.take(8)
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = ShelfSpacing.section), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        quicks.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { q ->
                    key(q.key) {
                        Row(Modifier.weight(1f).clip(rounded(Corners.ROW)).background(th.c.text.copy(alpha = th.shape.emptySlotFill))
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { ui.push(q.open) },
                            verticalAlignment = Alignment.CenterVertically) {
                            q.cover(52.dp)
                            BasicText(q.name, Modifier.padding(horizontal = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                // A long German word ("Lieblingssongs" at a large system font) breaks at a syllable, with a hyphen.
                                style = ThemeType.small.copy(color = th.c.text, fontWeight = FontWeight(600),
                                    hyphens = androidx.compose.ui.text.style.Hyphens.Auto, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph))
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// The previous block supplies the space. On song shelves it belongs to the artist touch targets.
@Composable
private fun HomeHeading(title: String, sub: String? = null, onMore: (() -> Unit)? = null) {
    SectionHeader(title, sub, onMore, top = 0.dp)
}

private data class HomeAir(val above: Dp, val gap: Dp)

private fun homeAir(frame: Frame): HomeAir {
    val space = if (frame.wide) ShelfSpacing.compact else ShelfSpacing.brand
    // Keep the centred name clear of the settings button on narrow phones.
    return HomeAir(if (frame.width - frame.side * 2 < 340.dp) ShelfSpacing.gearClearance else space, space)
}

/**
 * The wordmark's size and the mark beside it: the desktop's 66 by 48 mark to its 56 px name, gap 18, scaled to a
 * 36 dp name. In dp, not sp: it is the logo, not words to read (TalkBack reads the name), so a larger font size never
 * pushes it off a narrow phone.
 */
internal val BRAND_SIZE = 36.dp
internal val BRAND_GAP = 12.dp

/**
 * Home's head: Still Music's live mark and name, centred, the page's name for TalkBack; the gear in the top corner, quiet
 * (muted, nothing beside it), out of the centred head so the name and the pill stand alone as on the computer.
 */
@Composable
private fun HomeHead(ui: Ui, modifier: Modifier, air: HomeAir) {
    val th = LocalStill.current
    Box(modifier.fillMaxWidth()) {
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = air.above, start = 16.dp, end = 16.dp).height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeMark(ui)
            BasicText(
                stringResource(R.string.app_name), Modifier.semantics { heading() }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                style = BrandType.copy(color = th.c.text, fontSize = with(LocalDensity.current) { BRAND_SIZE.toSp() }, lineHeight = with(LocalDensity.current) { (BRAND_SIZE + 6.dp).toSp() }),
            )
        }
        // In the air above the name, at the page's right edge: where settings sit in every app, the name's line left to it alone.
        IconButton(stringResource(R.string.settings), { ui.openSettings() }, Modifier.align(Alignment.TopEnd).padding(end = 6.dp).testTag("homeGear"), size = 44.dp) {
            GlyphIcon(StillGlyph.Settings, th.c.muted, 20.dp)
        }
    }
}

/**
 * Home's mark follows the sound on this phone while the full player is closed.
 * The desktop's proportions, 6/7 of the name's size with [BRAND_GAP] before it.
 */
@Composable
private fun HomeMark(ui: Ui) {
    val h = BRAND_SIZE * (48f / 56f)
    StillMark(ui.deck.playing && ui.playerClosed, LocalStill.current.c.text, Modifier.padding(end = BRAND_GAP), height = h, here = ui.deck.playingOn == null)
}

/** Freeplay on its own under the name (three tabs, no pill): the desktop's narrow Home, the text colour filled, 44 dp. */
@Composable
private fun FreeplayAlone(onClick: () -> Unit) {
    val th = LocalStill.current
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.height(44.dp).pressable(source, StillTokens.pressScale).clip(pillShape()).background(th.c.text)
            .clickable(source, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).testTag("freeplay")
            .padding(start = 16.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayMark(th.canvas, 16.dp)
        Spacer(Modifier.width(7.dp))
        BasicText("Freeplay", maxLines = 1, style = ThemeType.label.copy(color = th.canvas, fontSize = 14.sp, lineHeight = 18.sp))
    }
}

/** Songs a music source found, as a shelf: hold to keep or like one. */
@Composable
private fun FoundShelf(list: List<app.still.music.WebSong>, name: String) {
    val ui = LocalUi.current
    val snap = ui.library.now
    val ids = remember(list, snap) { list.map { app.still.music.Previews.idOf(it) } }
    Shelf(list) { i, x ->
        val t = snap.track(ids[i]) ?: return@Shelf
        SongTile(t, x) { ui.deck.play(ids, i, name) }
    }
}

/** Stable identity is shared by placement, arrival and scroll anchoring. */
internal fun shelfKey(x: Any?): String = when (x) {
    is Track -> "song:" + x.id
    is app.still.music.WebSong -> "found:" + x.id
    is app.still.music.Playlist -> "playlist:" + x.id
    is app.still.music.Mix -> "mix:" + x.id
    is app.still.music.Album -> "album:" + x.key
    is app.still.music.Artist -> "artist:" + x.name
    else -> error("A shelf needs a stable key")
}

internal fun shelfAtStart(keys: List<String>, previous: List<String>, index: Int, offset: Int): Boolean =
    keys != previous && index == 0 && offset == 0

@Composable
private fun <T> Shelf(list: List<T>, modifier: Modifier = Modifier, card: @Composable (Int, T) -> Unit) {
    val side = LocalFrame.current.side
    val reduced = reducedMotion()
    val state = rememberLazyListState()
    // The same thing twice in a row is drawn twice: LazyRow stops the app on a repeated key.
    val seen = HashMap<String, Int>()
    val keys = list.map { x -> shelfKey(x).let { k -> val n = seen.merge(k, 1, Int::plus)!!; if (n == 1) k else "$k#$n" } }
    val previous = remember { mutableStateOf(keys) }
    val moves = remember(keys) { shelfMovePlan(previous.value, keys) }
    // Capture before the parent SideEffect: LazyRow composes children later, during measure.
    val incomingKeys = remember(keys) {
        val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        keys.filterIndexed { i, k -> k !in previous.value && i in state.firstVisibleItemIndex..(last + 1) }.toSet()
    }
    // LazyRow normally anchors by key, which hides a new first song. At the start we anchor
    // by position instead, before measurement; an intentionally scrolled row keeps its key.
    if (shelfAtStart(keys, previous.value, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)) state.requestScrollToItem(0)
    androidx.compose.runtime.SideEffect {
        previous.value = keys
    }
    LazyRow(modifier, state = state, contentPadding = PaddingValues(horizontal = 20.dp + side), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(list, key = { i, _ -> keys[i] }) { i, x ->
            val incoming = remember { keys[i] in incomingKeys }
            val flight = remember { ShelfFlight() }
            val move = moves[keys[i]]
            val placement = remember(keys, reduced) { if (reduced) null else ShelfPlacement(move ?: ShelfMove(false, 341, 0), flight) }
            val caption = remember(keys) {
                if (reduced || move?.travel != true && flight.wordAlpha >= .999f) null
                else ShelfCaption({ 0f }, flight, if (move != null) maxOf(move.duration * .84f + 40f, 430f) else 0f,
                    flight.wordAlpha, flight.captionX, flight.captionY, move != null)
            }
            val captionClock = remember(keys) { androidx.compose.animation.core.Animatable(0f) }
            var captionDone by remember(keys) { mutableStateOf(caption == null) }
            androidx.compose.runtime.LaunchedEffect(keys) {
                if (caption != null) {
                    val end = (caption.returnAt + 100f).toInt()
                    captionClock.animateTo(end.toFloat(), androidx.compose.animation.core.tween(end, easing = androidx.compose.animation.core.LinearEasing))
                    captionDone = true
                }
            }
            val appear = remember { androidx.compose.animation.core.Animatable(if (incoming) 0f else 1f) }
            var finished by remember { mutableStateOf(!incoming) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (incoming) {
                    appear.animateTo(1f, androidx.compose.animation.core.tween(if (reduced) 150 else 430, easing = androidx.compose.animation.core.LinearEasing))
                    finished = true
                }
            }
            Box(Modifier.animateItem(fadeInSpec = null, placementSpec = placement, fadeOutSpec = androidx.compose.animation.core.tween(150))
                .zIndex(if (i == 0) 1f else 0f)) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalShelfArrival provides if (finished) null else ShelfArrival({ appear.value }, reduced),
                    LocalShelfCaption provides if (captionDone || caption == null) null else ShelfCaption({ captionClock.value }, flight, caption.returnAt, caption.fromAlpha, caption.fromX, caption.fromY, caption.fadeOut),
                ) { card(i, x) }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val th = LocalStill.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).clip(rounded(20.dp)).background(th.c.text.copy(alpha = 0.05f))
            .border(1.dp, th.c.text.copy(alpha = 0.07f), rounded(20.dp)).padding(20.dp),
    ) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectCard() = Column {
    val th = LocalStill.current
    val ui = LocalUi.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Card {
        BasicText(stringResource(R.string.bring_title), style = ThemeType.heading.copy(color = th.c.text, fontSize = 20.sp, lineHeight = 25.sp))
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.bring_or), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
        Spacer(Modifier.height(16.dp))
        ActionPill(stringResource(R.string.bring_start), { ui.imports.ask(context) }, filled = true, glyph = StillGlyph.Import, wraps = true)
    }
    Card {
        BasicText(stringResource(R.string.connect_title), style = ThemeType.heading.copy(color = th.c.text, fontSize = 20.sp, lineHeight = 25.sp))
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.connect_text), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.pair_how), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
        Spacer(Modifier.height(16.dp))
        if (Sync.finding) Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner(th.c.muted, 18.dp); Spacer(Modifier.width(10.dp)); BasicText(stringResource(R.string.connecting), Modifier.shimmer(true), style = ThemeType.small.copy(color = th.c.muted, fontSize = 14.sp))
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionPill(stringResource(R.string.open_settings), { ui.openSettings() })
            // Without a home the phone is enough on its own: the first songs come from here.
            ActionPill(stringResource(R.string.add_from_phone), { ui.pickSongs?.invoke() })
        }
    }
}

@Composable
private fun EmptyCard() {
    val th = LocalStill.current
    Card {
        BasicText(stringResource(R.string.empty_title), style = ThemeType.heading.copy(color = th.c.text, fontSize = 20.sp, lineHeight = 25.sp))
        Spacer(Modifier.height(8.dp))
        BasicText(stringResource(R.string.empty_text), style = ThemeType.body.copy(color = th.c.muted, fontSize = 14.5.sp))
    }
}

/* ================================================================ Library */

/** Library's playlists with their grips out, from the sort sheet's Rearrange; a hold and drag moves them any time. */
object Arrange {
    var on by mutableStateOf(false)
    /** The sort sheet (Library's Playlists heading). */
    var sorting by mutableStateOf(false)
}

/** What a collection page's Play and Shuffle also say (a playlist notes that it was played, ListSort). */
internal val LocalOnPlayed = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/** A playlist in Library's list, with a key that stays the same when it moves. */
internal data class ListRow(val key: String, val pl: app.still.music.Playlist)

@Composable
fun LibraryScreen() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val snap = ui.library.now
    val side = LocalFrame.current.side
    val d = LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    // Held, a playlist lifts (Android's drag start); moved, it is rearranged; let go where it was, its sheet opens.
    val reorder = remember(state) { ListReorder<ListRow>(state, ui.scope, view) { it.key }.also { it.liftTap = Tap.Lift } }
    reorder.edgeZone = with(d) { NowMath.EDGE_ZONE_DP.dp.toPx() }
    reorder.edgeSpeed = with(d) { NowMath.EDGE_SPEED_DP.dp.toPx() }
    reorder.coverTop = with(d) { topRoom().toPx() }
    reorder.coverBottom = with(d) { bottomRoom().toPx() }
    // Keys unique whatever the ids are: a repeated key would throw, and take the whole tab with it.
    // In the order chosen (ListSort: Recently played, Recently added, A to Z or Your order, as on the desktop).
    val sort = app.still.music.ListSort
    val fromLibrary = remember(snap.playlists, sort.by, sort.order, sort.played) {
        val lists = sort.sorted(snap.playlists)
        val keys = uniqueKeys(lists.map { "pl:" + it.id })
        lists.mapIndexed { i, pl -> ListRow(keys[i], pl) }
    }
    androidx.compose.runtime.LaunchedEffect(fromLibrary) { reorder.sourceChanged() }
    val rows = reorder.local ?: fromLibrary
    reorder.shown(rows, listOf(rows.map { it.key }))
    val arranging = Arrange.on && rows.size > 1
    androidx.activity.compose.BackHandler(enabled = arranging && ui.page == Page.Library) { Arrange.on = false }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Arrange.on = false } }
    val placement = remember { androidx.compose.animation.core.spring(NowMath.SETTLE.dampingRatio, NowMath.SETTLE.stiffness, androidx.compose.ui.unit.IntOffset(1, 1)) }
    val fadeIn = remember { androidx.compose.animation.core.tween<Float>(220, easing = StillTokens.easeOut) }
    // A pack or you may show the playlists as a grid of covers (Layout, Library shows as); held, each opens its sheet.
    val grid = LocalPackLayout.current.libraryGrid
    val width = LocalFrame.current.width - side * 2 - 40.dp
    val columns = ((width + 16.dp) / (148.dp + 16.dp)).toInt().coerceAtLeast(2)
    val cell = (width - 16.dp * (columns - 1)) / columns
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = side, end = side, top = topRoom())) {
        item(key = "title") {
            PageTitle(stringResource(R.string.tab_library)) {
                if (arranging) ActionPill(stringResource(R.string.done), { Arrange.on = false }, height = 40.dp)
                else {
                    // One + for everything that adds a playlist: new, or brought over from elsewhere.
                    IconButton(stringResource(R.string.add_playlist), { ui.adding = true }, size = 48.dp) {
                        GlyphIcon(StillGlyph.Plus, th.c.text, 24.dp)
                    }
                }
            }
        }
        item(key = "liked") {
            NavRow(stringResource(R.string.liked), songsText(snap.likedTracks().size), { ui.push(Route.Liked) }) {
                GlyphTile(StillGlyph.GemFilled, 58.dp, radius = Corners.LIBRARY, fill = th.c.text.copy(alpha = 0.16f), tint = th.c.text, glyphModifier = Modifier.takesLikes(ui.library))
            }
        }
        item(key = "all") { NavRow(stringResource(R.string.all_songs), allSongsLine(snap.shown), { ui.push(Route.AllSongs) }) { GlyphTile(StillGlyph.Songs, 58.dp, radius = Corners.LIBRARY) } }
        // A deleted song can leave its synced archive flag behind. Count only songs we can open.
        val archivedCount = snap.tracks.size - snap.shown.size
        if (archivedCount > 0) item(key = "archived") {
            NavRow(stringResource(R.string.archived), songsText(archivedCount), { ui.push(Route.Archived) }) { GlyphTile(StillGlyph.Archive, 58.dp, radius = Corners.LIBRARY) }
        }
        // Settings, Navigation can take these two away (Nav.kt); the pages still open from a song or a search.
        if (app.still.music.Nav.libAlbums) item(key = "albums") { NavRow(stringResource(R.string.albums), "${snap.albums.size}", { ui.push(Route.Albums) }) { GlyphTile(StillGlyph.Album, 58.dp, radius = Corners.LIBRARY) } }
        if (app.still.music.Nav.libArtists) item(key = "artists") { NavRow(stringResource(R.string.artists), "${snap.artists.size}", { ui.push(Route.Artists) }) { GlyphTile(StillGlyph.Artist, 58.dp, radius = Corners.LIBRARY) } }
        if (app.still.music.Nav.showMissing(snap)) item(key = "wanted") {
            NavRow(stringResource(R.string.wanted), songsText(snap.missing.size), { ui.push(Route.Wanted) }) { GlyphTile(StillGlyph.Missing, 58.dp, radius = Corners.LIBRARY) }
        }
        // The first pull from home under way: the lists to come as skeletons, not an empty page.
        if (snap.shown.isEmpty() && Sync.connected && Sync.syncedAt == 0L) items(4, key = { "sk:$it" }, contentType = { "list" }) { ListRowSkeleton(it) }
        if (rows.isNotEmpty()) item(key = "lists-h") { SectionHeader(stringResource(R.string.playlists), trailing = { SortButton() }) }
        // Sound mixes are Home's (its shelf) and search's; Library keeps to what you made and kept.
        if (grid) items(rows.chunked(columns), key = { "grid:" + it.first().key }, contentType = { "grid" }) { line ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = ShelfSpacing.section), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (r in line) key(r.key) {
                    val ts = remember(r.pl, snap) { snap.resolve(r.pl).mapNotNull { it.track } }
                    Box(Modifier.playlistFold(ui, r.pl.id, tile = true)) {
                        ShelfCard(r.pl.name, songsText(r.pl.items.size), cell, onClick = { ui.push(Route.Playlist(r.pl.id)) }, onLongClick = { ui.playlistMenu = r.pl }) { PlaylistCover(r.pl, ts, it, radius = Corners.TILE) }
                    }
                }
            }
        }
        else items(rows, key = { it.key }, contentType = { "list" }) { r ->
            val held = r.key == reorder.lifted || r.key == reorder.settling
            PlaylistRow(ui, r, reorder, arranging,
                Modifier.animateItem(if (r.pl.id in ui.playlistFolds) null else fadeIn, if (held) null else placement, null).playlistFold(ui, r.pl.id).zIndex(if (held) 1f else 0f))
        }
        item(key = "end") { EndRoom() }
    }
}

/**
 * A playlist in Library. Tap opens it. Hold: it lifts; let go where it was and its sheet opens (play, delete); move it instead and it is rearranged, the others making room, and the order shown becomes
 * Your order (ListSort, as the desktop's library). With Rearrange from the sort sheet, its grip moves it at once. Swiped
 * left (RowSwipe's deliberate pull) it is deleted, with Undo in the toast.
 */
@Composable
private fun PlaylistRow(ui: Ui, r: ListRow, reorder: ListReorder<ListRow>, arranging: Boolean, modifier: Modifier) {
    val th = LocalStill.current
    val snap = ui.library.now
    val pl = r.pl
    val id = pl.id
    // A list that cannot be matched against the library shows plainly, without its covers.
    val ts = remember(pl, snap) { runCatching { snap.resolve(pl).mapNotNull { it.track } }.getOrDefault(emptyList()) }
    val lib = ui.library
    // Found by its id when they run, since the gesture outlives this composition.
    val pick = { reorder.pick(r.key, scroll = false) }
    val sort = app.still.music.ListSort
    fun at(): Int = sort.sorted(lib.now.playlists).indexOfFirst { it.id == id }
    val drop = { reorder.dropIt { _, places -> at().takeIf { it >= 0 }?.let { sort.move(lib.now.playlists, it, it + places) } } }
    val sheet = { lib.now.playlists.firstOrNull { it.id == id }?.let { ui.playlistMenu = it }; Unit }
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val more = stringResource(R.string.more)
    fun step(by: Int): Boolean {
        val from = at()
        if (from < 0 || from + by !in lib.now.playlists.indices) return false
        sort.move(lib.now.playlists, from, from + by); return true
    }
    // Swiped left: deleted, with Undo in the toast (RowSwipe, Still's red); right is the pages' (back to Home).
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val density = LocalDensity.current.density
    val metrics = remember(density) { RowSwipe.Metrics(density) }
    val reduced = reducedMotion()
    val view = androidx.compose.ui.platform.LocalView.current
    val feel = LocalFeel.current
    val danger = th.danger
    val swipe = remember(metrics, danger) { RowSwipeState(scope, metrics, reduced, RowSwipe.Look.delete(danger)).also { s -> s.onArm = { RowSwipe.hapticArm(view, it) } } }
    val gone = stringResource(R.string.playlist_deleted)
    val undo = stringResource(R.string.undo)
    val deleteLabel = stringResource(R.string.delete_playlist)
    fun delete() { feel?.play(Tap.Confirm); deletePlaylistWithUndo(ui, id, gone, undo) }
    // The lifted layer is the whole row; the swipe moves the row inside it, over its gap.
    Box(modifier
        .graphicsLayer {
            translationY = reorder.offsetOf(r.key)
            val l = reorder.liftOf(r.key)
            val s = 1f + NowMath.LIFT_SCALE * l
            scaleX = s; scaleY = s
        }
        .drawBehind {
            val l = reorder.liftOf(r.key)
            if (l > 0f) RowLift.draw(this, th.c.text, l, LibraryPress)
            drawRowSwipe(swipe, metrics, th.c.text, th.c.muted, th.canvas)
        }) {
        NavRow(pl.name, songsText(pl.items.size), { if (!arranging) ui.push(Route.Playlist(id)) },
            trailing = if (!arranging) null else ({
                val gripLabel = stringResource(R.string.drag_to_move)
                Box(Modifier.size(48.dp).semantics { contentDescription = gripLabel }.then(reorder.gripModifier(r.key, { reorder.pick(r.key) }, drop)), contentAlignment = Alignment.Center) {
                    GlyphIcon(StillGlyph.Grip, th.c.muted, 22.dp)
                }
            }),
            modifier = Modifier
                .graphicsLayer { translationX = swipe.offset }
                .rowSwipe(swipe, LocalPages.current) { if (it < 0) delete() }
                .semantics {
                    customActions = listOf(
                        androidx.compose.ui.semantics.CustomAccessibilityAction(more) { sheet(); true },
                        androidx.compose.ui.semantics.CustomAccessibilityAction(up) { step(-1) },
                        androidx.compose.ui.semantics.CustomAccessibilityAction(down) { step(1) },
                        androidx.compose.ui.semantics.CustomAccessibilityAction(deleteLabel) { delete(); true },
                    )
                },
            hold = reorder.holdModifier(r.key, pick, drop, onStill = sheet),
        ) { PlaylistCover(pl, ts, 58.dp, radius = Corners.LIBRARY) }
    }
}

/** How the playlists are sorted, in the Playlists heading: its name and the glyph; a tap opens the choices. */
@Composable
private fun SortButton() {
    val th = LocalStill.current
    val label = sortLabel(app.still.music.ListSort.by)
    val what = stringResource(R.string.sort_lists)
    Row(
        Modifier.height(36.dp).clip(pillShape()).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = what) { Arrange.sorting = true }
            // One node, read as "Sort playlists: Recently played" (the label alone is no heading of Home's).
            .clearAndSetSemantics { contentDescription = "$what: $label" }
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(label, style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
        Spacer(Modifier.width(4.dp))
        SortChevrons(Arrange.sorting, th.c.muted, 18.dp)
    }
}

@Composable
internal fun sortLabel(by: app.still.music.ListSort.By): String = stringResource(when (by) {
    app.still.music.ListSort.By.Played -> R.string.sort_played
    app.still.music.ListSort.By.Added -> R.string.sort_added
    app.still.music.ListSort.By.Name -> R.string.sort_name
    app.still.music.ListSort.By.Custom -> R.string.sort_custom
})

/** A list row's skeleton (NavRow: 68 dp, a 52 dp cover, its name and a line under it). */
@Composable
private fun ListRowSkeleton(i: Int) {
    Row(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).skeleton(rounded(Corners.LIBRARY)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            SkeletonLine(listOf(132, 104, 156, 118)[i % 4].dp, ThemeType.body.copy(fontSize = 16.sp))
            SkeletonLine(72.dp, ThemeType.small.copy(fontSize = 13.sp))
        }
    }
}

/* ============================================================ collections */

/**
 * A list of songs with a big cover, its name, Play and Shuffle. The bar's
 * back button stays; the name moves into the bar once the heading scrolls
 * away. No word saying what kind of list it is: the page shows that itself
 * (December 2026, as on the desktop).
 */
@Composable
private fun CollectionPage(
    title: String,
    line: String?,
    tracks: List<Track>,
    cover: @Composable (Dp) -> Unit,
    onMore: (() -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    /** The header glows with these songs' covers (or [glowPlaylist]'s own picture); none, no glow (PageGlow.kt). */
    glow: List<Track>? = null,
    glowPlaylist: app.still.music.Playlist? = null,
    state: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    side: (@Composable () -> Unit)? = null,
    rows: LazyListScope.() -> Unit,
) {
    // A wide window: the header stays on the left, the songs scroll beside it.
    if (LocalFrame.current.wide) return CollectionPageWide(title, line, tracks, cover, onMore, below, glow, glowPlaylist, state, side, rows)
    val th = LocalStill.current
    val px = with(LocalDensity.current) { 300.dp.toPx() }
    val shown by remember { derivedStateOf { if (state.firstVisibleItemIndex > 0) 1f else ((state.firstVisibleItemScrollOffset - px) / (px * 0.2f)).coerceIn(0f, 1f) } }
    val density = LocalDensity.current
    val pad = topRoom() + 52.dp
    val head = remember(state, density) { with(density) { PageHead(state, pad.toPx(), (8.dp + 116.dp).toPx()) } }
    head.pad = with(density) { pad.toPx() }
    head.cover = with(density) { (8.dp + 116.dp).toPx() }
    head.coverX = -1f
    // Settings, Cover light, Pages: the header's art lights the whole page (PageGlow.kt), on under the status bar too;
    // on it the quiet words take Now Playing's colour on its light, a step toward the text's.
    val lit = pageLit(glow, glowPlaylist)
    val light = rememberPageLight(glow, glowPlaylist, head)
    val quiet = if (lit) BackdropMath.muted(th.c.text, th.c.muted) else th.c.muted
    val band = LocalStatusBand.current
    if (band != null) androidx.compose.runtime.SideEffect { band.own = lit }
    // The light is drawn in the page's ground (TabStack), one scene with the pages beside it; outside a stack, here.
    ShowPageLight(light)
    val slot = LocalLightSlot.current
    val ui = LocalUi.current
    val sides = LocalFrame.current.side
    Box(Modifier.fillMaxSize().drawBehind { if (slot == null) light?.draw(this, size.height) }) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = sides, end = sides, top = pad)) {
            item(key = "head") {
                Column(Modifier.fillMaxWidth().onSizeChanged { head.height = it.height }.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    StackedHead(title, line, tracks, cover, below, side, quiet)
                }
            }
            rows()
            item(key = "end") { EndRoom() }
        }
        // The page's own cover under the status bar: the canvas, and the light where it reaches (the songs never show there).
        if (lit) Box(Modifier.fillMaxWidth().height(topRoom()).drawBehind { drawPageGround(ui, slot, th.canvas, light) })
        BackBar(title, shown, onMore)
    }
}

/** The header as a phone held upright has it: the big cover, the name and its line centred under it, then the actions. */
@Composable
private fun StackedHead(title: String, line: String?, tracks: List<Track>, cover: @Composable (Dp) -> Unit, below: (@Composable () -> Unit)?, side: (@Composable () -> Unit)?, quiet: androidx.compose.ui.graphics.Color, play: Dp = 184.dp) {
    val th = LocalStill.current
    Spacer(Modifier.height(8.dp))
    ViewableCovers(title) { cover(232.dp) }
    // The desktop's phone hero: the name 22 under the cover (its 18 gap and the name's 4), no kind above it.
    Spacer(Modifier.height(22.dp))
    CollectionTitle(title, maxLines = 2,
        style = ThemeType.heading.copy(color = th.c.text, textAlign = TextAlign.Center, fontSize = 25.sp, lineHeight = 30.sp))
    if (line != null) {
        Spacer(Modifier.height(4.dp))
        BasicText(line, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = quiet, fontSize = 13.5.sp, textAlign = TextAlign.Center))
    }
    Spacer(Modifier.height(20.dp))
    // Shuffle round on the left, a wide Play in the middle, one round action on the right (a playlist's ⋯, else queue it all).
    if (tracks.isNotEmpty() || side != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        HeadActions(title, tracks, side, Modifier.width(play))
    }
    below?.invoke()
    Spacer(Modifier.height(12.dp))
}

/**
 * Shuffle, Play (as wide as [play] says) and the round action on the right. While this list is the one
 * playing, Play shows Pause (the glyph folds into the bars) and pauses it; this list but paused, it plays on
 * (app.js hero and its click: the play button of what already plays pauses and resumes it).
 */
@Composable
private fun HeadActions(title: String, tracks: List<Track>, side: (@Composable () -> Unit)?, play: Modifier) {
    val ui = LocalUi.current
    val deck = ui.deck
    val played = LocalOnPlayed.current
    val mine = deck.playingFrom(title, tracks)
    val on = mine && deck.playing
    val key = LocalListKey.current
    // The list's own round (ShuffleMemory): songs not heard since it began come first, on every device.
    RoundAction(stringResource(R.string.shuffle_play), { if (tracks.isNotEmpty()) { played?.invoke(); app.still.music.ShuffleMemory.mark(title, key); deck.playAll(shuffleOf(tracks, key), 0, title) } }) { GlyphIcon(StillGlyph.Shuffle, it, 22.dp) }
    ActionPill(stringResource(if (on) R.string.pause else R.string.play), {
        if (mine) deck.toggle() else if (tracks.isNotEmpty()) { played?.invoke(); app.still.music.ShuffleMemory.mark(title, key); deck.playAll(tracks.ids(), 0, title) }
    }, play, filled = true, playGlyph = true, playing = on, height = 54.dp, big = true)
    if (side != null) side() else QueueAllButton(tracks, title)
}

/**
 * A list's page on a wide window (a phone on its side, a tablet): the header stays on the left, where the light
 * comes from, and the songs scroll beside it, so a turned phone shows the list at once instead of a header
 * that fills the screen. On a short window the cover sits beside the name with the actions under both; with
 * room (a tablet) the header is the upright one. The songs start under the bar and fade in under it.
 */
@Composable
private fun CollectionPageWide(
    title: String, line: String?, tracks: List<Track>, cover: @Composable (Dp) -> Unit, onMore: (() -> Unit)?,
    below: (@Composable () -> Unit)?, glow: List<Track>?, glowPlaylist: app.still.music.Playlist?, state: androidx.compose.foundation.lazy.LazyListState, side: (@Composable () -> Unit)?, rows: LazyListScope.() -> Unit,
) {
    val th = LocalStill.current
    val ui = LocalUi.current
    val frame = LocalFrame.current
    val density = LocalDensity.current
    val pad = topRoom() + 52.dp
    // Above the bottom chrome: what the header has before the pill and the bar.
    val room = frame.height - pad - islandBottom() - chromePlace(ui).height - 16.dp
    val tall = room >= 460.dp
    val coverSize = if (tall) 232.dp else 128.dp
    val paneW = if (tall) 340.dp else 300.dp
    // The header never scrolls: its light stays where it is.
    val still = remember { androidx.compose.foundation.lazy.LazyListState() }
    val head = remember(still, density) { PageHead(still, 0f, 0f) }
    with(density) {
        head.pad = pad.toPx()
        head.cover = (8.dp + coverSize / 2).toPx()
        head.coverX = (frame.side + if (tall) paneW / 2 else coverSize / 2).toPx()
    }
    val lit = pageLit(glow, glowPlaylist)
    val light = rememberPageLight(glow, glowPlaylist, head)
    val quiet = if (lit) BackdropMath.muted(th.c.text, th.c.muted) else th.c.muted
    val band = LocalStatusBand.current
    if (band != null) androidx.compose.runtime.SideEffect { band.own = lit }
    ShowPageLight(light)
    val slot = LocalLightSlot.current
    val fade = with(density) { 20.dp.toPx() }
    Box(Modifier.fillMaxSize().drawBehind { if (slot == null) light?.draw(this, size.height) }) {
        Row(Modifier.fillMaxSize().padding(start = frame.side, end = frame.side)) {
            Column(Modifier.width(paneW).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = pad)) {
                if (tall) Column(Modifier.fillMaxWidth().onSizeChanged { head.height = it.height }.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    StackedHead(title, line, tracks, cover, below, side, quiet, play = 164.dp)
                } else Column(Modifier.fillMaxWidth().onSizeChanged { head.height = it.height }.padding(horizontal = 20.dp)) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ViewableCovers(title) { cover(coverSize) }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            CollectionTitle(title, maxLines = 3,
                                style = ThemeType.heading.copy(color = th.c.text, fontSize = 21.sp, lineHeight = 25.sp))
                            if (line != null) {
                                Spacer(Modifier.height(4.dp))
                                BasicText(line, maxLines = 2, overflow = TextOverflow.Ellipsis, style = ThemeType.small.copy(color = quiet, fontSize = 13.sp))
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    if (tracks.isNotEmpty() || side != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        HeadActions(title, tracks, side, Modifier.weight(1f))
                    }
                    below?.invoke()
                    Spacer(Modifier.height(12.dp))
                }
                Spacer(Modifier.height(bottomRoom()))
            }
            Spacer(Modifier.width(12.dp))
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight().padding(top = pad)
                    // Scrolled, the songs fade in under the bar instead of meeting it at a line.
                    .graphicsLayer { compositingStrategy = if (state.canScrollBackward) androidx.compose.ui.graphics.CompositingStrategy.Offscreen else androidx.compose.ui.graphics.CompositingStrategy.Auto }
                    .drawWithContent {
                        drawContent()
                        if (state.canScrollBackward) drawRect(
                            androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.Transparent, fade to androidx.compose.ui.graphics.Color.Black, startY = 0f, endY = fade),
                            size = androidx.compose.ui.geometry.Size(size.width, fade), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                        )
                    },
                state,
            ) {
                rows()
                item(key = "end") { EndRoom() }
            }
        }
        if (lit) Box(Modifier.fillMaxWidth().height(topRoom()).drawBehind { drawPageGround(ui, slot, th.canvas, light) })
        // The name stays in the header, so the bar keeps only back and the menu.
        BackBar(title, 0f, onMore)
    }
}

/**
 * Songs of a list, each playing the list from itself. Keyed by the song (a repeat gets its own key), so on a page
 * already showing a song that goes fades out while the rest glide up, and one that comes or moves glides in
 * (songGlide); with less motion they are simply in their places.
 */
private fun LazyListScope.songRows(tracks: List<Track>, from: String, numbered: Boolean = false, note: (@Composable (Track) -> String?)? = null, deck: () -> app.still.music.Deck) {
    val keys = app.still.music.uniqueKeys(tracks.map { it.id })
    itemsIndexed(tracks, key = { i, _ -> "s:" + keys[i] }, contentType = { _, _ -> "song" }) { i, t ->
        val list = LocalListKey.current
        SongRow(t, { app.still.music.ShuffleMemory.mark(from, list); deck().play(tracks.ids(), i, from) }, number = if (numbered) i + 1 else null, subtitle = note?.invoke(t),
            modifier = Modifier.songGlide(this))
    }
}

@Composable
fun LikedScreen() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val snap = ui.library.now
    val ts = snap.likedTracks()
    val name = stringResource(R.string.liked)
    CollectionPage(name, songsText(ts.size), ts, { GlyphTile(StillGlyph.GemFilled, it, radius = Corners.BIG, fill = th.c.text.copy(alpha = 0.16f), tint = th.c.text) }) {
        if (ts.isEmpty()) item(key = "none") { Note(stringResource(R.string.liked_empty)) }
        songRows(ts, name) { ui.deck }
    }
}

@Composable
fun AllSongsScreen() {
    val ui = LocalUi.current
    val ts = ui.library.now.shown
    val name = stringResource(R.string.all_songs)
    app.still.music.DrawnMark("open:all")
    CollectionPage(name, listOfNotNull(songsText(ts.size), lengthText(ts.sumOf { it.duration }), sizeText(ts)).joinToString(" · "), ts, { CollageCover(ts.take(40), it, radius = Corners.BIG) }, glow = ts) {
        songRows(ts, name) { ui.deck }
    }
}

/** Songs tucked away: kept and in their playlists, out of everything else. Their menu says Unarchive. */
@Composable
fun ArchivedScreen() {
    val ui = LocalUi.current
    val ts = ui.library.now.archivedTracks()
    val name = stringResource(R.string.archived)
    CollectionPage(name, if (ts.isEmpty()) null else "${songsText(ts.size)} · ${lengthText(ts.sumOf { it.duration })}", ts, { GlyphTile(StillGlyph.Archive, it, radius = Corners.BIG) },
        below = {
            BasicText(stringResource(if (ts.isEmpty()) R.string.archived_empty else R.string.archived_note), Modifier.padding(top = 16.dp, start = 8.dp, end = 8.dp),
                style = ThemeType.small.copy(color = LocalStill.current.c.muted, fontSize = 13.5.sp, lineHeight = 19.sp, textAlign = TextAlign.Center))
        }) {
        songRows(ts, name) { ui.deck }
    }
}

@Composable
fun MixScreen(id: String) {
    val ui = LocalUi.current
    // A sound mix, or the songs like one song (Similar songs in its menu, ui/Listen.kt).
    val similar = similarMix(id)
    // The library is clustered anew after a sync or as songs are heard, and the mixes get new ids: the page
    // follows its songs into the mix that holds them now, and shows what it showed while there is none.
    var seen by rememberSaveable(id) { mutableStateOf("") } // its name, then its songs' ids, a line each
    val seenName = seen.substringBefore('\n')
    val seenIds = remember(seen) { seen.split('\n').drop(1).filter { it.isNotEmpty() }.toSet() }
    val snap = ui.library.now
    val m = similar ?: followMix(snap.mixes, id, seenIds)
        ?: seenIds.mapNotNull(snap.byId::get).takeIf { it.isNotEmpty() }?.let { Mix(id, seenName, it) }
        ?: return Gone(stringResource(R.string.mix))
    if (similar == null) androidx.compose.runtime.SideEffect {
        val now = m.name + "\n" + m.tracks.joinToString("\n") { it.id }
        if (now != seen) seen = now
    }
    app.still.music.DrawnMark("open:mix")
    val line = listOfNotNull(if (similar == null) m.sub else null, songsText(m.tracks.size), lengthText(m.tracks.sumOf { it.duration })).joinToString(" · ")
    CollectionPage(m.name, line, m.tracks, { CollageCover(m.tracks, it, radius = Corners.BIG, glyph = StillGlyph.Mix) }, glow = m.tracks) {
        songRows(m.tracks, m.name) { ui.deck }
    }
}

@Composable
fun AlbumScreen(key: String, seed: Track? = null, web: WebSong? = null, release: Release? = null) {
    val ui = LocalUi.current
    val snap = ui.library.now
    val local = lastOf(snap.albums.firstOrNull { it.key == key })
    val initial = seed?.let {
        val title = (web?.album ?: it.album).ifBlank { web?.title ?: it.title }
        app.still.music.Album(key, title, web?.artist ?: it.artist, listOf(it))
    }
    val request = release ?: when {
        web != null && initial != null -> Release(web.releaseId, initial.name, initial.artist, web.source)
        local != null -> Release(null, local.name, local.artist)
        else -> null
    }
    val catalog = ui.releases
    var data by remember(request) { mutableStateOf(request?.let { catalog.cached(it) }) }
    var failed by remember(request) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(request) {
        if (request != null) data = catalog.load(request)
        if (release != null && data == null) {
            failed = true
            Toasts.show(app.still.music.StillMusicApp.text(R.string.no_results))
        }
    }
    val page = remember(data, snap) { request?.let { r -> data?.let { catalog.page(r, it) } } }
    val a = if (release != null || web?.releaseId != null) page?.album ?: initial else local ?: page?.album ?: initial
    if (a == null) {
        if (release == null || failed || data != null) return Gone(stringResource(R.string.album))
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.padding(top = topRoom() + 64.dp)) { repeat(6) { SongRowSkeleton(it) } }
            BackBar(release.title, 1f)
        }
        return
    }
    val by = app.still.music.splitArtists(a.artist).firstOrNull().orEmpty()
    val artist = artistReleases(by)
    val more = remember(artist, a.name) {
        (artist?.releases("albums", by).orEmpty() + artist?.releases("singles", by).orEmpty())
            .filter { it.id != request?.id && !it.title.equals(a.name, ignoreCase = true) }.distinctBy { it.key }.take(12)
    }
    val moreLabel = stringResource(R.string.more_by, by)
    val versionsLabel = stringResource(R.string.other_versions)
    val cover = a.tracks.firstOrNull { it.hasCover } ?: a.tracks.firstOrNull()
    app.still.music.DrawnMark("open:album")
    // Songs of an album from a music source that the library does not have yet: one Get for all of them, in its ⋯.
    val missing = a.tracks.filter { Previews.isPreview(it.id) && Previews.song(it.id) != null }
    val getKey = request?.key ?: a.key
    val getting = Web.batches[getKey] != null
    // While they come in, the line under the name counts what the library has (the Get pill did until December 2026).
    val count = if (getting) stringResource(R.string.of_have, a.tracks.size - missing.size, a.tracks.size) else null
    val line = listOf(a.artist, count ?: songsText(a.tracks.size), if (count == null) lengthText(a.tracks.sumOf { it.duration }) else "")
        .filter { it.isNotBlank() }.joinToString(" · ")
    val menu = AlbumMenu(key, a.name, a.artist, cover, a.tracks, getKey, missing, getting)
    // Open: it follows the page, so a song that comes in meanwhile counts.
    androidx.compose.runtime.SideEffect { if (ui.albumMenu?.key == key && ui.albumMenu != menu) ui.albumMenu = menu }
    CollectionPage(a.name, line, a.tracks, { SongCover(cover, it, radius = Corners.BIG) }, glow = listOfNotNull(cover),
        side = { HeadMore { ui.albumMenu = menu } }) {
        songRows(a.tracks, a.name, numbered = true, note = { t -> albumSongNote(t) }) { ui.deck }
        releaseShelf(versionsLabel, page?.versions.orEmpty())
        releaseShelf(moreLabel, more)
    }
}

@Composable
fun ArtistScreen(name: String, sourceId: String? = null) {
    val ui = LocalUi.current
    val snap = ui.library.now
    // A credit may only be known from the preview or archived song that opened this page.
    val artist = snap.artists.firstOrNull { it.name == name }
        ?: sourceId?.let { snap.track(it) }?.takeIf { name in it.artistNames }?.let { app.still.music.Artist(name, listOf(it)) }
    val a = lastOf(artist) ?: return Gone(stringResource(R.string.artist))
    val catalog = artistReleases(name)
    val albums = stringResource(R.string.albums)
    val singles = stringResource(R.string.singles)
    val cover = a.cover
    val shown = a.name.ifBlank { stringResource(R.string.unknown_artist) }
    app.still.music.DrawnMark("open:artist")
    CollectionPage(shown, songsText(a.tracks.size), a.tracks, { SongCover(cover, it, shape = CircleShape) }, glow = listOfNotNull(cover)) {
        songRows(a.tracks, shown) { ui.deck }
        releaseShelf(albums, catalog?.releases("albums", name).orEmpty())
        releaseShelf(singles, catalog?.releases("singles", name).orEmpty())
    }
}

@Composable
fun PlaylistScreen(id: String) {
    val ui = LocalUi.current
    val snap = ui.library.now
    val state = rememberLazyListState()
    val reorder = rememberSongReorder(id, state)
    // Keep the entire page, including its mosaic and play order, on the version the finger picked
    // up. On release the library rejects stale indices and the latest order takes over.
    val pl = reorder.local?.firstOrNull()?.playlist ?: snap.playlists.firstOrNull { it.id == id }
        ?: return Gone(stringResource(R.string.playlist))
    app.still.music.DrawnMark("open:playlist")
    val resolved = remember(pl, snap) { snap.resolve(pl) }
    val present = resolved.mapNotNull { it.track }
    val missing = resolved.filter { it.track == null }.map { it.item }
    val progress = playlistImport(ui, pl)
    if (progress?.active != true) LookAhead(missing)
    val line = progress?.line(present.size, pl.items.size) ?: if (missing.isEmpty()) {
        "${songsText(pl.items.size)} · ${lengthText(present.sumOf { it.duration })}"
    } else stringResource(R.string.of_have, present.size, pl.items.size)
    val songs = rememberPlaylistSongs(pl, resolved, reorder)
    // Played from its page: the most recently played (Library's default order, ListSort).
    androidx.compose.runtime.CompositionLocalProvider(LocalOnPlayed provides { app.still.music.ListSort.notePlayed(pl.id) }) {
        PlaylistTitleScope(pl.id) {
            CollectionPage(pl.name, line, present, { PlaylistCover(pl, present, it, radius = Corners.BIG) },
                side = { HeadMore { ui.playlistMenu = pl } }, glow = present, glowPlaylist = pl, state = state) {
                playlistSongs(songs, present)
            }
        }
    }
}

@Composable
private fun GetAllPill(missing: List<PlaylistItem>) {
    val feel = LocalFeel.current
    val busy = missing.any { Web.getting[Web.wantKey(it)] == true }
    Spacer(Modifier.height(12.dp))
    ActionPill(pluralStringResource(R.plurals.get_all, missing.size, missing.size), {
        Web.getAll(missing) { n -> feel?.play(if (n > 0) Tap.Confirm else Tap.Reject); Toasts.show(text(R.string.got_all, n, missing.size)) }
    }, Modifier.fillMaxWidth(), glyph = StillGlyph.Get, busy = busy)
}

/** Under an album song's name while its album is got: saving, or that it could not be got (quiet, it stays listed). */
@Composable
private fun albumSongNote(t: Track): String? = when {
    Web.getting[t.id] == true -> stringResource(R.string.getting_song)
    Web.failed[t.id] == true -> listOf(t.artist, stringResource(R.string.want_failed)).filter { it.isNotBlank() }.joinToString(" · ")
    else -> null
}

/** A page's ⋯ right of Play (a playlist's, an album's): its menu holds what the page can do besides playing. */
@Composable
private fun HeadMore(open: () -> Unit) {
    RoundAction(stringResource(R.string.more), open) { GlyphIcon(StillGlyph.More, it, 22.dp) }
}

/** Adds the whole list to the queue: the round button right of Play on a mix's or artist's page. */
@Composable
private fun QueueAllButton(tracks: List<Track>, title: String) {
    val ui = LocalUi.current
    val feel = LocalFeel.current
    val done = stringResource(R.string.queued, title)
    RoundAction(stringResource(R.string.add_queue), {
        if (tracks.isNotEmpty()) { feel?.play(Tap.Confirm); queueAll(ui.deck, tracks, title, done) }
    }) { GlyphIcon(StillGlyph.AddToQueue, it, 22.dp) }
}

/**
 * The whole list after the songs you queued yourself, before the rest of what plays, with
 * one toast for all of it (app.js queueAll). Nothing playing: the list simply plays.
 */
fun queueAll(deck: app.still.music.Deck, tracks: List<Track>, from: String, said: String, next: Boolean = false) {
    if (tracks.isEmpty()) return
    if (deck.currentId == null) return deck.playAll(tracks.ids(), 0, from)
    deck.insertAll(tracks.ids(), next = next)
    Toasts.show(said)
}

/**
 * A playlist song that is not in the library: dim, with one button that keeps it from a music source (strict
 * matching, SongMatch). Under its name, once looked up (MissingLookup): Found (with the E when explicit), Not
 * found, Age-restricted, sign in once, or Download failed; until then "Not in your library".
 */
@Composable
fun MissingRow(item: PlaylistItem) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val busy = Web.getting[Web.wantKey(item)] == true
    val note = app.still.music.MissingLookup.note(item)
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // No cover: the desktop's filled note, taking the share of its tile a glyph takes there (50 %).
        GlyphTile(StillGlyph.Songs, 48.dp, Modifier.testTag("missing-cover"), radius = Corners.ROW, fill = th.c.text.copy(alpha = 0.05f), tint = th.c.muted.copy(alpha = 0.6f))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = ThemeType.body.copy(color = th.c.text.copy(alpha = 0.55f), fontSize = 15.5.sp))
            val answer = when (note?.answer) {
                null -> R.string.not_in
                app.still.music.MissingLookup.Answer.Found -> R.string.want_found
                app.still.music.MissingLookup.Answer.None -> R.string.want_none
                app.still.music.MissingLookup.Answer.Adult -> R.string.want_adult
                app.still.music.MissingLookup.Answer.Failed -> R.string.want_failed
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (note?.explicit == true) ExplicitBadge()
                BasicText(listOf(item.artist, stringResource(answer)).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = ThemeType.small.copy(color = th.c.muted.copy(alpha = 0.8f), fontSize = 13.sp))
            }
        }
        if (app.still.music.Sources.canKeep) {
            val ok = stringResource(R.string.web_got, item.title)
            val none = stringResource(R.string.web_no_match, item.title)
            val failed = stringResource(R.string.web_failed, item.title)
            if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner(th.c.muted, 20.dp) }
            else IconButton(stringResource(R.string.get_song), { Web.getWanted(item) { t ->
                feel?.play(if (t != null) Tap.Confirm else Tap.Reject)
                // Found but not kept says so; nothing found says that.
                Toasts.show(if (t != null) ok else if (app.still.music.MissingLookup.note(item)?.song != null) failed else none)
            } }, size = 48.dp) {
                // As the desktop's row (app.js getButton): get, and after an age wall or a failed download, try again.
                val retry = note?.answer == app.still.music.MissingLookup.Answer.Failed || note?.answer == app.still.music.MissingLookup.Answer.Adult
                GlyphIcon(if (retry) StillGlyph.Sync else StillGlyph.Get, th.c.text, 21.dp)
            }
        }
    }
}

/** While a page with missing songs is open, they are looked up ahead, one at a time (MissingLookup). */
@Composable
private fun LookAhead(missing: List<PlaylistItem>) {
    val owner = remember { Any() }
    androidx.compose.runtime.LaunchedEffect(missing) { app.still.music.MissingLookup.lookAhead(owner, missing) }
    androidx.compose.runtime.DisposableEffect(owner) { onDispose { app.still.music.MissingLookup.stop(owner) } }
}

@Composable
fun WantedScreen() {
    val ui = LocalUi.current
    val missing = ui.library.now.missing
    LookAhead(missing)
    val name = stringResource(R.string.wanted)
    CollectionPage(name, songsText(missing.size), emptyList(), { GlyphTile(StillGlyph.Missing, it, radius = Corners.BIG) },
        below = { Note(stringResource(R.string.wanted_text)); if (missing.isNotEmpty() && app.still.music.Sources.canKeep) GetAllPill(missing) }) {
        items(missing, key = { "w:" + Web.wantKey(it) }) { MissingRow(it) }
    }
}

@Composable
fun AlbumsScreen() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val albums = ui.library.now.albums
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // The cards' width, worked out once for the grid (as GridCells.Adaptive(156.dp) would), not measured per card.
        val side = LocalFrame.current.side
        val room = maxWidth - 40.dp - side * 2
        val columns = ((room + 16.dp) / (156.dp + 16.dp)).toInt().coerceAtLeast(1)
        val cell = (room - 16.dp * (columns - 1)) / columns
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp + side, end = 20.dp + side, top = topRoom() + 52.dp, bottom = bottomRoom()),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "title") {
                BasicText(stringResource(R.string.albums), Modifier.semantics { heading() }, style = ThemeType.heading.copy(color = th.c.text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight(700)))
            }
            gridItemsIndexed(albums, key = { _, a -> a.key }, contentType = { _, _ -> "album" }) { _, a ->
                val cover = a.tracks.firstOrNull { it.hasCover } ?: a.tracks[0]
                ShelfCard(a.name, a.artist.ifBlank { null }, width = cell, onClick = { ui.push(Route.Album(a.key)) }) { SongCover(cover, it, radius = Corners.TILE) }
            }
        }
        BackBar(stringResource(R.string.albums), 1f)
    }
}

@Composable
fun ArtistsScreen() {
    val ui = LocalUi.current
    val artists = ui.library.now.artists
    val unknown = stringResource(R.string.unknown_artist)
    val name = stringResource(R.string.artists)
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        val side = LocalFrame.current.side
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = side, end = side, top = topRoom() + 52.dp)) {
            item(key = "title") { PageTitle(name) }
            items(artists, key = { "a:" + it.name }, contentType = { "artist" }) { a ->
                val cover = a.cover
                NavRow(a.name.ifBlank { unknown }, songsText(a.tracks.size), { ui.push(Route.Artist(a.name)) }, press = RowPress) { SongCover(cover, 52.dp, shape = CircleShape) }
            }
            item(key = "end") { EndRoom() }
        }
        val shown by remember { derivedStateOf { if (state.firstVisibleItemIndex > 0) 1f else 0f } }
        BackBar(name, shown)
    }
}

/** What a page showed last, kept while what it shows is worked out anew (a sync), so it never goes blank under the finger. */
@Composable
internal fun <T : Any> lastOf(now: T?): T? {
    val kept = remember { arrayOfNulls<Any>(1) }
    if (now != null) kept[0] = now
    @Suppress("UNCHECKED_CAST")
    return kept[0] as T?
}

/** A page whose list went away (deleted or renamed on another device): it says so, plainly, and back leads out. */
@Composable
private fun Gone(kind: String) {
    val th = LocalStill.current
    val side = LocalFrame.current.side
    Column(Modifier.fillMaxSize().padding(top = topRoom() + 52.dp + 96.dp, start = 36.dp + side, end = 36.dp + side), horizontalAlignment = Alignment.CenterHorizontally) {
        GlyphTile(StillGlyph.Songs, 72.dp, radius = Corners.BIG)
        Spacer(Modifier.height(18.dp))
        BasicText(stringResource(R.string.page_gone), style = ThemeType.body.copy(color = th.c.muted, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center))
    }
    BackBar(kind, 1f)
}
