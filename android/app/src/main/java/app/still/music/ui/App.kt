package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.still.music.Deck
import app.still.music.Library
import app.still.music.Nav
import app.still.music.NavLayout
import app.still.music.R
import app.still.music.Track
import app.still.music.track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** Where a page in a tab's stack leads. Keys keep each page's scroll and state. */
sealed class Route(val key: String) {
    data object Home : Route("home")
    data object Search : Route("search")
    /** Search opened over a page (two pages, no Search tab): pulled or tapped on Home, or the bar's round button. */
    data object Find : Route("find")
    data object Library : Route("library")
    data object Profile : Route("profile")
    data object Settings : Route("settings")
    data class Preferences(val page: SettingsPage) : Route("settings:${page.name}")
    data object Liked : Route("liked")
    data object AllSongs : Route("all")
    data object Albums : Route("albums")
    data object Artists : Route("artists")
    data object Wanted : Route("wanted")
    data object Archived : Route("archived")
    /** Bring your music over (BringPage.kt): lists from a link, to pick from. */
    data object Bring : Route("bring")
    data class Playlist(val id: String) : Route("playlist:$id")
    data class Album(val albumKey: String, val seed: Track? = null, val web: app.still.music.WebSong? = null,
                     val release: Release? = null) : Route((release?.id ?: web?.releaseId)?.let { "release:$it" } ?: "album:$albumKey")
    data class Artist(val name: String, val sourceId: String? = null) :
        Route(if (sourceId == null) "artist:$name" else "artist:$name:$sourceId") {
        companion object {
            fun fromSong(name: String, song: Track, artist: app.still.music.Artist?) =
                Artist(name, if (artist == null) song.id else null)
        }
    }
    data class Mix(val id: String) : Route("mix:$id")
}

/**
 * The app's pages, side by side in the pager, each with its own stack. Search is a page only with three tabs;
 * Settings only when a pack or you put it among the tabs (Layout, Tabs).
 */
enum class Page(val root: Route, val key: String) {
    Home(Route.Home, "home"), Search(Route.Search, "search"), Library(Route.Library, "library"), Settings(Route.Settings, "settings");

    companion object { fun of(key: String): Page? = entries.firstOrNull { it.key == key } }
}

/**
 * The pages a layout shows, left to right: the tabs a pack or you chose, in their order (Home, Search, Library by
 * default). Search is a page of its own only with three tabs; otherwise it opens over the page.
 */
fun pagesOf(layout: NavLayout, tabs: List<String> = Nav.tabs): List<Page> {
    // Swipe hides the tabs, and with them what a pack says about them: the app's own pages.
    val all = (if (layout.hasBar) tabs else app.still.music.PackLayout.DEFAULT_TABS).mapNotNull { Page.of(it) }.distinct().let { if (Page.Home in it) it else listOf(Page.Home) + it }
    return if (layout == NavLayout.ThreeTabs) all else all.filter { it != Page.Search }
}

/** Where an open search keeps its field: at the top (pulled or tapped on Home) or in the bar (the round button). */
enum class SearchAt { Top, Bar }

/** Sizes the chrome shares, so lists end clear of the player and the island. */
object Chrome {
    /** The floating island with the tabs: fully round. */
    val island = 62.dp
    /** Its padding round the lit pill (the pill's radius is the island's less this). */
    val islandInset = 5.dp
    /** Room on either side of the island and the mini player's pill. */
    val islandSide = 16.dp
    /** How far the island (or, with no bar, the mini player) floats above the gesture bar. */
    val islandFloat = 6.dp
    /** The mini player's pill. */
    val mini = 56.dp
    /** Between the pill and the island, and between the island and the round search button. */
    val miniGap = 8.dp

    /** What stands above [islandBottom]: the bar, the mini player, and the gap between them when both show. */
    fun height(bar: Boolean, player: Boolean): Dp =
        (if (bar) island else 0.dp) + (if (player) mini else 0.dp) + (if (bar && player) miniGap else 0.dp)
}

/** The app's navigation and overlays: pages, a stack per page, search, the player, the song menu. */
@Stable
class Ui(val scope: CoroutineScope, val tabs: PagerState, val deck: Deck, val library: Library, open: Boolean = false) {
    /** Settings, Appearance, Navigation: no bar, two tabs or three (Nav.kt). */
    val layout: NavLayout get() = Nav.layout
    /** Navigation's own bar (not with Swipe). Base shows the tabs whatever this says: read [barShown] to place things. */
    val hasBar: Boolean get() = Nav.layout.hasBar
    /** The pages in the pager now, left to right. */
    val pages: List<Page> get() = pagesOf(Nav.layout)
    val stacks: Map<Page, SnapshotStateList<Route>> = Page.entries.associateWith { mutableStateListOf(it.root) }
    /** How far each page's top route has slid away (0 in place, 1 gone): pushes, pops and the back gesture. */
    val slides: Map<Page, Animatable<Float, AnimationVector1D>> = Page.entries.associateWith { backSlide() }
    /** The lit pages' lights, drawn as one scene across the pager (PageGlow.kt). */
    val lights = PageLights()
    /** 0: the mini player, 1: the full player. Follows the finger. */
    val expand = Animatable(if (open && library.now.track(deck.currentId) != null) 1f else 0f)
    /** The player is down: a yes or no that changes twice per open, for composition to read instead of every frame's value. */
    val playerClosed by derivedStateOf { expand.value == 0f }
    internal val releases = ReleaseCatalog(this)
    private var menuSong by mutableStateOf<Track?>(null)
    /** The song whose menu is open: a row's (or a tile's), unless [openPlayerMenu] opened it. */
    var menu: Track?
        get() = menuSong?.let { library.now.keptPreview(it.id) ?: it }
        set(t) { if (t != null) menuFromPlayer = false; playFromShelf = null; menuSong = t }
    /** Only shelf songs need a Play action in the sheet. Rows already play on tap. */
    internal var playFromShelf by mutableStateOf<(() -> Unit)?>(null)
        private set
    internal fun openTileMenu(t: Track, play: () -> Unit) { menu = t; playFromShelf = play }
    /** Now Playing's ⋯ opened the menu: it has its own tiles (PlayerMenu.kt). Kept while the sheet leaves. */
    var menuFromPlayer by mutableStateOf(false)
        private set
    fun openPlayerMenu(t: Track) { menu = t; menuFromPlayer = true }
    /** The song menu opened straight on its playlist picker (a gesture's Add to a playlist). */
    var menuPicks by mutableStateOf(false)
    fun pickPlaylist(t: Track) { menu = t; menuPicks = true }
    var artistChoices by mutableStateOf<List<String>?>(null)
    /** Play on: the sheet that moves the music between devices (Still Connect). */
    var devices by mutableStateOf(false)
    internal val imports = LinkImports(this)
    internal val join = Join(this)
    internal val bring = Bring(this)
    var creatingPlaylist by mutableStateOf(false)
    /** The Library's + : new playlist, music from elsewhere, or songs from this phone. */
    var adding by mutableStateOf(false)
    /** Opens the system's file picker for songs (PhoneSongsHost); null until it is there. */
    internal var pickSongs: (() -> Unit)? = null
    internal val playlistFolds = androidx.compose.runtime.mutableStateMapOf<String, Animatable<Float, AnimationVector1D>>()
    var playlistMenu by mutableStateOf<app.still.music.Playlist?>(null)
    /** An album page's ⋯ (Menu.kt AlbumMenuHost); the page keeps it current while it is open. */
    var albumMenu by mutableStateOf<AlbumMenu?>(null)
    /** A collection page's cover seen big (CoverViewer.kt). */
    val viewer = CoverViewer(scope)
    /** Collection header covers that two fingers can zoom where they are (CoverPinch.kt). */
    internal val lifts = androidx.compose.runtime.mutableStateListOf<CoverLift>()
    /** The system asks for less motion, including when there is no island. */
    var reduced = false
    /** The tab pill is in the finger's hand (or settling from it): it ticks for itself, the pages' own tick stays quiet. */
    var pillHeld = false

    /** What is typed into search, shared by every place its field can be (Search.kt). */
    var query by mutableStateOf("")
    /** A search field should take the focus (and the keyboard) as soon as it can: set by opening search, taken by the field. */
    var wantFocus by mutableStateOf(false)
    /** How open search is over its page (0 closed, 1 open): the pill's morph into the field, the bar's into the search field. */
    val searchK = Animatable(0f, visibilityThreshold = 0.001f)
    /** Where the open search's field is. */
    var searchAt by mutableStateOf(SearchAt.Top)
    /** Home's search pill on screen when search opened from it (root px): the field grows out of it and goes back into it. */
    var searchFrom: androidx.compose.ui.geometry.Rect? = null
    /** The field at the top grows out of Home's pill ([searchFrom]); opened elsewhere (the round button on a wide window) it comes in on its own. */
    var searchFromPill = true
    /** A search field has the focus now (so a field that moves elsewhere, a window turning wide, takes it along). */
    var fieldFocused = false
    /** How far the pull had carried the pill from [searchFrom] (px, up negative) when it let go into search, and whether a pull opened it (the pill was lit). */
    var searchLift = 0f
    var searchPulled = false
    /** Puts the keyboard away and takes the focus from whatever field has it (set by the root). */
    var hideKeyboard: () -> Unit = {}

    // Which way search's parts travel (SearchMotion in Search.kt): opening, they rise into place out of the page; closing,
    // the results leave the way the finger sends them while the field settles into the pill. One progress ([searchK])
    // drives both, so a release only carries on along the same curve.
    /** Search is on its way closed (a close begun, a finger moving it away, or settling back from one). */
    var searchClosing by mutableStateOf(false)
        private set
    private var closingFrom by androidx.compose.runtime.mutableFloatStateOf(1f)
    /**
     * How much of the opening's path search still follows (1 opening, 0 closing), read in drawing. A close begun
     * mid opening hands over from one path to the other along the way, so nothing jumps.
     */
    val searchOpenPath: Float get() {
        if (!searchClosing) return 1f
        val at = closingFrom
        if (at >= 0.999f || at <= 0.001f) return 0f
        val k = searchK.value
        return if (k <= at) (k / at).coerceIn(0f, 1f) else ((1f - k) / (1f - at)).coerceIn(0f, 1f)
    }
    /** From here search travels the closing way (a close, the back gesture, a finger moving it away). */
    fun closePath() {
        val k = searchK.value
        if (searchClosing && k < 0.999f) return
        closingFrom = k
        searchClosing = true
    }

    private var glide: kotlinx.coroutines.Job? = null
    private var searchGlide: kotlinx.coroutines.Job? = null

    /**
     * Moves the player to [target] (1 open, 0 the mini player) on its glide,
     * starting at [velocity] (travels per second, positive opening): see
     * [Glide]. [onArrive] runs as it lands.
     */
    fun glideExpand(target: Float, velocity: Float = 0f, onArrive: (() -> Unit)? = null) {
        glide?.cancel()
        glide = scope.launch {
            val g = Glide(expand.value, velocity, target)
            if (reduced) { expand.snapTo(target); onArrive?.invoke(); return@launch }
            var last = androidx.compose.runtime.withFrameNanos { it }
            var landed = false
            while (true) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val done = g.step((now - last) / 1e9f)
                last = now
                expand.snapTo(g.value)
                if (!landed && g.arrived) { landed = true; onArrive?.invoke() }
                if (done) break
            }
        }
    }

    /** A finger takes the player: whatever glide was under way stops where it is. */
    fun holdExpand() { glide?.cancel(); glide = null }

    /** The page on screen (the one the pager counts as current). */
    val page: Page get() = pages.getOrElse(tabs.currentPage) { Page.Home }
    fun indexOf(p: Page): Int = pages.indexOf(p)
    /** A page's stack (the current page's by default). */
    fun stack(p: Page = page): SnapshotStateList<Route> = stacks.getValue(p)
    /** Search is open over the current page (its field in the bar or at the top), maybe under a page opened from it. */
    val searching: Boolean get() = Route.Find in stack()

    fun push(route: Route, page: Page = this.page) {
        val s = stack(page)
        if (s.last() == route) return
        // A page opening never leaves the keyboard up behind it.
        hideKeyboard()
        if (route == Route.Find) { openSearch(); return }
        app.still.music.Perf.start("open:" + route.key.substringBefore(':'))
        val slide = slides.getValue(page)
        scope.launch {
            s.add(route)
            if (route is Route.Artist) app.still.music.Profile.lookedAt(route.name)
            // The artist or album of the song that plays, opened: it is looked up (docs/signals.md).
            app.still.music.Touches.opened(route)
            if (reduced) return@launch
            slide.snapTo(1f)
            // The page is made in this frame, still off screen; the slide starts after it, so its first step is not a long one.
            androidx.compose.runtime.withFrameNanos { }
            slide.animateTo(0f, tween(360, easing = StillTokens.ease))
        }
    }

    fun pop(page: Page = this.page) {
        val s = stack(page)
        if (s.size < 2) return
        if (s.last() == Route.Find) { closeSearch(); return }
        val slide = slides.getValue(page)
        scope.launch {
            if (!reduced) slide.animateTo(1f, tween(260, easing = StillTokens.easeOut))
            s.removeAt(s.lastIndex)
            slide.snapTo(0f)
        }
    }

    fun select(page: Page) {
        val i = indexOf(page)
        // Search is no page of its own here: it opens over the page.
        if (i < 0) { if (page == Page.Search) openSearch(); return }
        if (tabs.currentPage == i) {
            // The chosen tab again: back to its first page.
            val s = stack(page)
            val slide = slides.getValue(page)
            if (s.size > 1) scope.launch {
                hideKeyboard()
                if (!reduced) slide.animateTo(1f, tween(260, easing = StillTokens.easeOut))
                while (s.size > 1) s.removeAt(s.lastIndex)
                slide.snapTo(0f)
                if (Route.Find !in stack()) { searchK.snapTo(0f); query = "" }
            }
            else if (page == Page.Search) wantFocus = true
            return
        }
        scope.launch {
            if (reduced) tabs.scrollToPage(i)
            else tabs.animateScrollToPage(i, animationSpec = androidx.compose.animation.core.spring(1f, StillTokens.roomSpring.stiffness))
        }
        if (page == Page.Search && stack(page).size == 1) wantFocus = true
    }

    /**
     * Opens search: the Search tab with three tabs; otherwise over the page, its field at the top (grown out
     * of Home's pill) or in the bar ([SearchAt.Bar], the round button). [velocity] carries a pull's speed
     * into the opening (opens per second).
     */
    fun openSearch(at: SearchAt = SearchAt.Top, velocity: Float = 0f) {
        if (layout == NavLayout.ThreeTabs) { select(Page.Search); return }
        val s = stack()
        wantFocus = true
        if (s.last() != Route.Find) {
            // Fresh from the page (closed, so both ways agree): it rises along the opening's path.
            searchClosing = false
            // Opened again under a page opened from it: back to it.
            if (Route.Find in s) { while (s.last() != Route.Find) s.removeAt(s.lastIndex); return }
            searchAt = at
            s.add(Route.Find)
        }
        glideSearch(1f, velocity)
    }

    /**
     * Closes search over the page: the field goes back where it came from, the page under it is as it was.
     * [velocity] carries a swipe's speed into the closing (opens per second, negative closing).
     */
    fun closeSearch(velocity: Float = 0f) {
        val s = stack()
        if (s.lastOrNull() != Route.Find) return
        hideKeyboard()
        wantFocus = false
        closePath()
        glideSearch(0f, velocity) {
            if (s.lastOrNull() == Route.Find) s.removeAt(s.lastIndex)
            query = ""
        }
    }

    /**
     * Search's opening to [target] on the drop spring; interrupted by the next call, it carries on from where it is.
     * [velocity] (opens per second) is kept to what the critically damped spring can take without passing the target
     * or turning back: a finger's speed away from the target is dropped, one past ω times the way left is capped,
     * so every part lands without going there and back.
     */
    fun glideSearch(target: Float, velocity: Float = 0f, onArrive: (() -> Unit)? = null) {
        searchGlide?.cancel()
        val left = target - searchK.value
        val most = StillTokens.dropSpring.omega * kotlin.math.abs(left)
        val v = if (left >= 0f) velocity.coerceIn(0f, most) else velocity.coerceIn(-most, 0f)
        searchGlide = scope.launch {
            if (reduced) searchK.snapTo(target)
            // Settled to a hair, so the field is on the pill to the pixel in the last frame before it becomes the pill.
            else searchK.animateTo(target, androidx.compose.animation.core.spring(1f, StillTokens.dropSpring.stiffness, 0.0005f), initialVelocity = v)
            onArrive?.invoke()
        }
    }

    /** A finger takes search: whatever glide was under way stops where it is. */
    fun holdSearch() { searchGlide?.cancel(); searchGlide = null }

    /** Settings: its tab when it is among the tabs, else over the page. */
    fun openSettings() = if (Page.Settings in pages) select(Page.Settings) else push(Route.Settings)

    /**
     * The layout a pack or you chose (Layout, What sits where): its tabs in their order, and the tabs it asks for
     * while you never picked a Navigation ([Nav.fromPack]).
     */
    fun follow(l: app.still.music.PackLayout) {
        val nav = l.tabsFrom?.let { app.still.music.PackNav(NavLayout.forTabs(l.tabs), it) }
        if (l.tabs == Nav.tabs && nav == Nav.fromPack) return
        regroup { Nav.tabs = l.tabs; Nav.fromPack = nav }
    }

    /** Your own Navigation from Settings: it stays, whatever a pack says. */
    fun useLayout(next: NavLayout) {
        if (next == Nav.chosen) return
        regroup { Nav.use(next) }
    }

    /** Takes your own Navigation back: the pack's tabs come, or Swipe. */
    fun forgetLayout() {
        if (Nav.chosen == null) return
        regroup { Nav.forget() }
    }

    /**
     * The pages change ([change]): the same page stays on screen when it is still there, else Home. A new layout
     * closes search over a page. Settings open in a tab that goes (a pack turned off from its own Packs page) stay
     * open, over Home.
     */
    private fun regroup(change: () -> Unit) {
        val was = page
        val before = Nav.layout
        change()
        val i = pagesOf(Nav.layout).indexOf(was)
        if (Nav.layout != before) {
            hideKeyboard()
            stacks.values.forEach { s -> val at = s.indexOf(Route.Find); if (at >= 0) while (s.size > at) s.removeAt(s.lastIndex) }
            scope.launch { searchK.snapTo(0f) }
            query = ""
        } else if (i < 0) {
            stacks.values.forEach { s -> val at = s.indexOf(Route.Find); if (at >= 0) while (s.size > at) s.removeAt(s.lastIndex) }
            query = ""
        }
        if (i < 0 && was == Page.Settings) {
            val s = stack(Page.Settings)
            stack(Page.Home).addAll(s.toList())
            s.removeRange(1, s.size)
        }
        // The Settings tab is back while Settings is open over Home: it goes back to its own tab, open where it was.
        val settingsAt = pagesOf(Nav.layout).indexOf(Page.Settings)
        val home = stack(Page.Home)
        val opened = home.indexOf(Route.Settings)
        if (was == Page.Home && settingsAt >= 0 && opened >= 0) {
            val s = stack(Page.Settings)
            s.removeRange(1, s.size)
            s.addAll(home.subList(opened + 1, home.size).toList())
            home.removeRange(opened, home.size)
            tabs.requestScrollToPage(settingsAt)
            return
        }
        tabs.requestScrollToPage(i.coerceAtLeast(0))
    }

    /** Opens a page from anywhere (the player too): it closes, the page comes up in Library or the current tab. */
    fun open(route: Route) {
        if (expand.value > 0f) glideExpand(0f)
        push(route)
    }

    fun openPlayer() = glideExpand(1f)

    /** What another Still app's music card asked to see over Now Playing, until it is there (PlayerLayer). */
    internal var panelAsked by mutableStateOf<String?>(null)
    /**
     * Now Playing asked for from outside (docs/session.md): `app.still.music.PLAYER`, with `panel` its queue, lyrics, menu
     * or device list. `at_once`: there without its opening motion, for a card that already grew into it.
     */
    internal fun showPlayer(intent: android.content.Intent) {
        if (intent.action != PLAYER || library.now.track(deck.currentId) == null) return
        menu = null; devices = false
        panelAsked = intent.getStringExtra("panel") ?: ""
        if (!playerAtOnce(intent)) return openPlayer()
        holdExpand()
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { expand.snapTo(1f) }
    }
    fun closePlayer() = glideExpand(0f)
}

/** Opens Now Playing from another app (Ui.showPlayer). */
const val PLAYER = "app.still.music.PLAYER"
internal fun playerAtOnce(intent: android.content.Intent) = intent.action == PLAYER && intent.getBooleanExtra("at_once", false)

val LocalUi = staticCompositionLocalOf<Ui> { error("no Ui") }
val LocalFeel = staticCompositionLocalOf<Feel?> { null }
/** The stack or pager available to a row. Outside the pages, every way counts as contested. */
val LocalPages = staticCompositionLocalOf<RowSwipe.Pages?> { null }

/**
 * The pager as a row's swipe sees it. A page lies the way the finger goes when the pager could scroll there and
 * paging is on (the player closed, no search over the page). A swipe the row hands over drives the pager the way
 * its own drag does: in one user scroll, then the pager's own fling, so it lands like any page swipe.
 */
private class PagerPages(private val ui: Ui, private val fling: androidx.compose.foundation.gestures.FlingBehavior, private val rtl: () -> Boolean) : RowSwipe.Pages {
    override fun canGo(dir: Float): Boolean {
        if (!ui.playerClosed || ui.searching || dir == 0f) return false
        // A finger going right pulls in the page before (in a left to right layout).
        return if ((dir > 0f) != rtl()) ui.tabs.canScrollBackward else ui.tabs.canScrollForward
    }

    override fun takeOver(dx: Float): RowSwipe.Swipe {
        val way = if (rtl()) 1f else -1f
        val moves = kotlinx.coroutines.channels.Channel<Float>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var thrown = 0f
        moves.trySend(dx)
        ui.scope.launch {
            ui.tabs.scroll(androidx.compose.foundation.MutatePriority.UserInput) {
                for (d in moves) scrollBy(d * way)
                with(fling) { performFling(thrown * way) }
            }
        }
        return object : RowSwipe.Swipe {
            override fun move(dx: Float) { moves.trySend(dx) }
            override fun end(velocity: Float) { thrown = velocity; moves.close() }
        }
    }
}

@Composable
fun StillMusicUi(deck: Deck, library: Library, theme: String, open: Boolean = false, onUi: (Ui) -> Unit = {}) {
    app.still.music.PluginExtras.Observe()
    // Still packs (Packs.kt): the look, the layout and a few defaults, read through the kit's engine.
    val context = androidx.compose.ui.platform.LocalContext.current
    val contract = remember { app.still.music.Packs.contract(context) }
    val packs = rememberStillPacks("still-music", stringResource(R.string.app_name), "phone", contract)
    androidx.compose.runtime.DisposableEffect(packs) {
        app.still.music.Packs.state = packs
        // Settings read through the engine (Packed) follow every change: a pack on or off, your own choice, sync.
        app.still.music.Packed.changed()
        val off = packs.engine.on { app.still.music.Packed.changed() }
        onDispose { off(); if (app.still.music.Packs.state === packs) app.still.music.Packs.state = null }
    }
    // Sync with the person's own devices (PeerSync.kt): packs and the contract's settings, beside Music's own home.
    val sync = rememberPhoneSync("still-music", stringResource(R.string.app_name), packs)
    StillMusicThemed(theme, packs.look, packs.font, packs) {
        val scope = rememberCoroutineScope()
        val layout = remember(packs.version) { app.still.music.PackLayout.of(packs) }
        // The first frame already has the pack's tabs, and opens on Home wherever it sits among them.
        val home = remember {
            Nav.tabs = layout.tabs
            Nav.fromPack = layout.tabsFrom?.let { app.still.music.PackNav(NavLayout.forTabs(layout.tabs), it) }
            pagesOf(Nav.layout).indexOf(Page.Home).coerceAtLeast(0)
        }
        val tabs = rememberPagerState(initialPage = home) { pagesOf(Nav.layout).size }
        val ui = remember { Ui(scope, tabs, deck, library, open).also(onUi) }
        val feel = rememberFeel()
        // The tabs a pack or you chose, and the tabs it asks for while you never picked a Navigation: the page on screen stays (or Home when it went).
        LaunchedEffect(layout) { ui.follow(layout) }
        CompositionLocalProvider(LocalUi provides ui, LocalIndication provides StillRipple, LocalFeel provides feel, app.still.music.LocalPhoneSync provides sync, LocalPackLayout provides layout) {
            Root(ui)
        }
    }
}

@Composable
private fun Root(ui: Ui) {
    ui.reduced = reducedMotion()
    val t = LocalStill.current
    val feel = LocalFeel.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    ui.hideKeyboard = { focusManager.clearFocus(); keyboard?.hide() }
    // The system's icons over what lies under them: the page, or with Base's sheet open the page it dims at the top
    // (Player.kt) and the sheet at the bottom, whose backdrop follows the theme like the page.
    val sheet = baseLayout().playerSheet
    val open by remember { derivedStateOf { ui.expand.value > 0.5f } }
    SystemBars(top = if (open && sheet) Color.Black.copy(alpha = 0.55f).compositeOver(t.canvas) else t.canvas, bottom = t.canvas)
    // A swipe across the pages ticks as each one takes over.
    LaunchedEffect(ui.tabs) {
        var last = ui.tabs.currentPage
        snapshotFlow { ui.tabs.currentPage }.collect { p -> if (p != last && ui.tabs.isScrollInProgress && !ui.pillHeld) feel?.play(Tap.Segment); last = p }
    }
    // A local like ticks in the hand as its gems turn (ui/Gem.kt), once however many of them are on screen.
    LaunchedEffect(ui.library) { ui.library.likeMoments.collect { m -> if (m.on && !m.remote) feel?.play(Tap.Tick) } }
    // A finger on the pages puts the keyboard away at once (a search field in the bar or over the page included).
    val paged by ui.tabs.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(paged) { if (paged) ui.hideKeyboard() }
    // The first frame is only the page on screen; the others are made right after, ready before a swipe.
    var others by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }; others = 2 }
    // A yes or no here, so the player's motion never recomposes the whole app; frames read the value itself.
    val closed = ui.playerClosed
    // The window's shape decides the layout (Frame.kt): measured here, so a split screen or a tablet gets theirs too.
    BoxWithConstraints(Modifier.fillMaxSize().background(t.canvas)) {
        CompositionLocalProvider(LocalFrame provides frameOf(maxWidth, maxHeight)) {
            // The pager's own fling, shared with a swipe a row hands over (PagerPages), so both land the same way.
            val fling = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(ui.tabs)
            val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
            val rtl by androidx.compose.runtime.rememberUpdatedState(layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl)
            val pages = remember(ui, fling) { PagerPages(ui, fling) { rtl } }
            HorizontalPager(
                ui.tabs,
                // Under the open player the pages are not drawn at all.
                Modifier.fillMaxSize().graphicsLayer { alpha = if (ui.expand.value >= 1f) 0f else 1f },
                beyondViewportPageCount = others,
                // Search over a page holds it: close it (or go back) to change pages.
                userScrollEnabled = closed && !ui.searching,
                // The pages are read live here, from the same layout as the pager's page count, never from a list
                // kept since the last composition: a layout pass between a new layout (Settings) and the next
                // composition would otherwise count three pages against two keys, and the third would be Home again.
                key = { ui.pages.getOrNull(it) ?: it },
                flingBehavior = fling,
            ) { i -> ui.pages.getOrNull(i)?.let { CompositionLocalProvider(LocalPages provides pages) { TabStack(ui, it) } } }

            ChromeScrim(ui, Modifier.align(Alignment.BottomCenter))
            if (barShown(ui)) BottomBar(ui, Modifier.align(if (baseLayout().tabsTop) Alignment.TopCenter else Alignment.BottomCenter))
            else PageDots(ui, Modifier.align(Alignment.BottomCenter))
            // Save feedback can reach an open song sheet. Other toasts stay under it.
            Box {
                ToastHost(ui)
                PlayerLayer(ui)
                // These sheets draw here, not in the kit's full-screen layer (StillThemed), so that toast can rise above them.
                Box(Modifier.zIndex(2f)) {
                    CompositionLocalProvider(app.still.kit.LocalSheetLayer provides null) {
                        SongMenuHost(ui)
                        LinkSheet(ui.imports)
                        JoinSheet(ui.join)
                    }
                }
            }
            ReleaseMenuHost(ui)
            DeviceSheetHost(ui)
            PhoneSongsHost(ui)
            PluginSheetHost()
            // What's new after an update, once (WhatsNew.kt).
            WhatsNewHost()
            // A header cover zoomed by two fingers where it is, over everything (CoverPinch.kt).
            CoverLiftHost(ui)
            // A cover seen big, over everything (CoverViewer.kt).
            CoverViewerHost(ui)
        }
    }
    // Back: the player first (PlayerLayer), menus (their own), then the page's stack, then Home.
    PredictiveBackHandler(enabled = ui.stack().size == 1 && ui.page != Page.Home && closed && ui.menu == null && ui.playlistMenu == null && ui.albumMenu == null && !ui.creatingPlaylist && !ui.adding) { progress ->
        try { progress.collect { } ; ui.select(Page.Home) } catch (_: CancellationException) { }
    }
}

/** A page's routes: the top one, and while it slides, the one under it (under search over the page, always). */
@Composable
private fun TabStack(ui: Ui, page: Page) {
    val holder = rememberSaveableStateHolder()
    val stack = ui.stack(page)
    val slide = ui.slides.getValue(page)
    val t = LocalStill.current
    // Whether a slide is under way, not how far: the slide's own frames only move layers.
    val sliding by remember(slide) { derivedStateOf { slide.value > 0f } }
    val top = stack.last()
    if (top == Route.Wanted && !sliding && !Nav.showMissing(ui.library.now)) {
        LaunchedEffect(page) { ui.pop(page) }
    }
    val canBack = stack.size > 1 && ui.page == page && ui.playerClosed && ui.menu == null && ui.playlistMenu == null && ui.albumMenu == null && !ui.creatingPlaylist && !ui.adding
    val back = if (stack.size > 1 && top != Route.Find) key(top) {
        rememberSwipeBack(slide) {
            if (stack.last() == top) {
                stack.removeAt(stack.lastIndex)
                slide.snapTo(0f)
            }
        }
    } else null
    BoxWithConstraints(Modifier.fillMaxSize().then(PageHold).swipeBack(if (canBack) back else null)) {
        val w = constraints.maxWidth.toFloat()
        val under = stack.getOrNull(stack.size - 2)
        // Search over the page keeps the page under it, as it was, for the field to grow out of and go back into.
        val over = top == Route.Find
        // Covered by open search, the page under it is out of reach of touch and of a screen reader too.
        val covered by remember(ui) { derivedStateOf { ui.searchK.value >= 1f } }
        val visible = if (under != null && (sliding || over)) listOf(under, top) else listOf(top)
        visible.forEach { r ->
            key(r.key) {
                val isTop = r == top
                // Each page covers the status bar with the canvas itself (sliding with it), unless it draws its own there (StatusBand).
                val band = remember { StatusBand() }
                // Its place in the pages' light (PageGlow.kt): its ground draws the canvas and the light on screen there.
                val slot = remember(page, r) { LightSlot(page, r) }
                if (over && isTop) {
                    // Search draws its own ground, fading in over the page as it opens.
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalStatusBand provides band, LocalLightSlot provides slot) { holder.SaveableStateProvider(r.key) { Screen(r) } }
                        if (!band.own) StatusCover(ui, Modifier.align(Alignment.TopCenter), slot)
                    }
                } else Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        if (over) { translationX = 0f; alpha = if (ui.searchK.value >= 1f) 0f else 1f }
                        else translationX = if (isTop) slide.value * w else -(1f - slide.value) * w * 0.28f
                    }.pageGround(ui, slot, t.canvas).then(if (over) Modifier.searchUnder(ui) else Modifier).then(if (over && covered) Modifier.clearAndSetSemantics { } else Modifier)
                ) {
                    CompositionLocalProvider(
                        LocalStatusBand provides band, LocalLightSlot provides slot,
                        LocalPages provides (if (isTop && back != null) back else LocalPages.current),
                        // A page that swipes back sideways leaves the switch track to that swipe; only the knob slides.
                        LocalSwitchKnobOnly provides (back != null || LocalSwitchKnobOnly.current),
                    ) { holder.SaveableStateProvider(r.key) { Screen(r) } }
                    if (!band.own) StatusCover(ui, Modifier.align(Alignment.TopCenter), slot)
                    // The page underneath dims, the way a sheet lifts off it.
                    if (!isTop && !over) Box(Modifier.fillMaxSize().drawBehind { drawRect(t.canvas.copy(alpha = 0.45f * (1f - slide.value))) })
                }
            }
        }
    }
    // The back gesture pulls the page away under the finger; let go early and it settles back.
    // Over search, it folds search back into where it came from the same way.
    PredictiveBackHandler(enabled = canBack) { progress ->
        if (stack.last() == Route.Find) {
            try {
                // Along the close's own path, from wherever search is: the results start to leave, the field to settle.
                ui.holdSearch()
                ui.closePath()
                val k0 = ui.searchK.value
                progress.collect { e -> ui.searchK.snapTo(k0 * (1f - e.progress * BACK_SPAN)) }
                ui.closeSearch()
            } catch (c: CancellationException) {
                ui.glideSearch(1f)
                throw c
            }
            return@PredictiveBackHandler
        }
        back?.catchSpring()
        try {
            progress.collect { e -> if (!ui.reduced) slide.snapTo(e.progress * 0.85f) }
            back?.settle(true)
        } catch (c: CancellationException) {
            back?.settle(false)
            throw c
        }
    }
}

/**
 * A page's own business never moves the pager: a route sliding in from the right lies, for a moment, where
 * the next page would be, and anything in it asking to be brought into view (focus, a text field) would
 * scroll the pager over there. Such a request ends at its page.
 */
private object PageHold : ModifierNodeElement<PageHoldNode>() {
    override fun create() = PageHoldNode()
    override fun update(node: PageHoldNode) {}
    override fun hashCode() = 0
    override fun equals(other: Any?) = other === this
}

private class PageHoldNode : Modifier.Node(), androidx.compose.ui.relocation.BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: androidx.compose.ui.layout.LayoutCoordinates, boundsProvider: () -> androidx.compose.ui.geometry.Rect?) {}
}

@Composable
private fun Screen(r: Route) = androidx.compose.runtime.CompositionLocalProvider(LocalListKey provides listKeyOf(r)) {
    when (r) {
        Route.Home -> PackGround("home") { HomeScreen() }
        Route.Search -> PackGround("search") { SearchScreen() }
        Route.Find -> PackGround("search") { SearchOverPage() }
        Route.Library -> PackGround("library") { LibraryScreen() }
        Route.Settings -> SettingsScreen()
        is Route.Preferences -> SettingsScreen(r.page)
        Route.Profile -> ProfileScreen()
        Route.Liked -> LikedScreen()
        Route.AllSongs -> AllSongsScreen()
        Route.Albums -> AlbumsScreen()
        Route.Artists -> ArtistsScreen()
        Route.Wanted -> WantedScreen()
        Route.Archived -> ArchivedScreen()
        Route.Bring -> BringScreen()
        is Route.Playlist -> PlaylistScreen(r.id)
        is Route.Album -> AlbumScreen(r.albumKey, r.seed, r.web, r.release)
        is Route.Artist -> ArtistScreen(r.name, r.sourceId)
        is Route.Mix -> MixScreen(r.id)
    }
}

/**
 * A pack's picture behind a page (contracts/images.json, background/home, search, library, playing; the kit's
 * StillBackground, which keeps the words readable on it). Without one for this theme the page is left exactly as
 * it is, its own ground and the cover's light included.
 */
@Composable
internal fun PackGround(place: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (hasPackGround(place)) StillBackground(place, modifier) { content() } else content()
}

/** Whether a pack brings a picture for [place] in this theme (OLED only when the pack made one for OLED). */
@Composable
internal fun hasPackGround(place: String): Boolean {
    val packs = LocalPacks.current ?: return false
    val th = LocalStill.current
    val cx = when { th.name == "oled" -> "oled"; th.dark -> "dark"; else -> "light" }
    return remember(packs, packs.version, place, cx) { packs.engine.background(place, cx) != null }
}

/* ------------------------------------------------------------------ toasts: ToastHost.kt */

/** Space the content leaves at its end: the bar (when there is one), the mini player and the scrim's fade, so the last row rests fully clear of the fade. */
@Composable
fun bottomRoom(): Dp = islandBottom() + chromePlace(LocalUi.current, player = true).height + FadeRoom

@Composable
fun topRoom(): Dp = (TestInsets.top ?: WindowInsets.statusBars.asPaddingValues().calculateTopPadding()) +
    // Base with the tabs at the top: the pages start under them.
    baseLayout().let { if (it.tabsTop && it.bar(Nav.layout)) BaseChrome.topTabs else 0.dp }

/** Tests: a status bar this tall where Robolectric has none, to see what a phone shows under it. */
internal object TestInsets {
    var top: Dp? = null
    /** The safe sides (a cutout, a side navigation bar) as a phone on its side has them. */
    var left: Dp? = null
    var right: Dp? = null
}

/** Whether a page draws its own cover under the status bar (a lit page's light runs on under the clock, Screens.kt CollectionPage). */
@Stable
class StatusBand { var own by mutableStateOf(false) }

/** The page's StatusBand (TabStack gives each page its own). */
val LocalStatusBand = androidx.compose.runtime.staticCompositionLocalOf<StatusBand?> { null }

/** The canvas over the status bar on every page, so rows scrolling up never show through behind the clock; with the pages' light where it falls ([slot]). */
@Composable
fun StatusCover(ui: Ui, modifier: Modifier = Modifier, slot: LightSlot? = null) {
    val t = LocalStill.current
    Box(modifier.fillMaxWidth().height(topRoom()).graphicsLayer { alpha = 1f - ui.expand.value }.drawBehind { drawPageGround(ui, slot, t.canvas) })
}
