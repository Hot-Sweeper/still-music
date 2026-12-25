package app.still.music

import app.still.kit.*
import android.content.Context
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Arrange
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Library's playlists (December 2026: "rearrange the playlists, hold for more options like delete"):
 * no sound mixes there any more (Home has them); a hold lifts a playlist, let go in place its sheet opens,
 * moved it is rearranged into Your order, kept on this device as the desktop keeps it (ListSort: `lib-sort`,
 * `lib-order`, `list-played`); the header's sort button picks the order as the desktop's menu does; delete (from the sheet, or a deliberate pull left) is undone from the toast, and home hears of it only
 * once the undo has had its time.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PlaylistEditTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View
    private lateinit var lib: Library
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun list(id: String, name: String, created: Long, vararg songs: String): Playlist {
        val items = JSONArray()
        songs.forEach { items.put(PlaylistItem.of(Fixtures.t(it)).raw) }
        return Playlist(JSONObject().put("id", id).put("name", name).put("source", "Still Music").put("created", created).put("items", items))
    }

    @Before fun setUp() {
        lib = Fixtures.load()
        lib.deadLists(JSONObject())
        Toasts.dismiss()
        Arrange.on = false
        Arrange.sorting = false
        ListSort.reset()
        lib.set(lib.now.copy(playlists = Library.sortLists(lib.now.playlists + listOf(
            list("pl-gym", "Gym", 3, "slow-motion", "first-light", "static-hearts"),
            list("pl-late", "Late night", 4, "low-tide", "polaroid"),
            list("pl-focus", "Focus", 5, "copper-sky", "glass-garden", "open-water", "satellites"),
        ))))
    }

    @After fun tearDown() { server?.stop(0); server = null; lib.deadLists(JSONObject()); Arrange.on = false; Arrange.sorting = false; ListSort.reset() }

    /** The playlists as Library has them (made order). */
    private fun names() = lib.now.playlists.map { it.name }

    /** The playlists in the order Library shows them. */
    private fun shownOrder() = ListSort.sorted(lib.now.playlists).map { it.name }

    /** Newest first: the default (Recently played) while none has been played. */
    private val newestFirst = listOf("Focus", "Late night", "Gym", "Sunday morning", "Road trip")

    /** Where [name]'s row is on screen, top to bottom, among the playlists. */
    private fun onScreenOrder() = lib.now.playlists.map { it.name }.sortedBy { row(it).top }

    private fun show(page: Page = Page.Library, theme: String = "oled") {
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(page) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun shown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().any { onScreen(it.boundsInRoot) }

    private fun onScreen(r: Rect): Boolean {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        return r.width > 0 && r.left >= root.left - 1 && r.right <= root.right + 1 && r.bottom > root.top && r.top < root.bottom
    }

    /** The row of a playlist on the page on screen. */
    private fun row(name: String): Rect = rule.onAllNodesWithText(name).fetchSemanticsNodes().map { it.boundsInRoot }.first { onScreen(it) }

    private val dp get() = rule.density.density

    /** A finger held on [name]'s row for longer than a long press, then moved [dy] dp in small steps (not let go). */
    private fun hold(name: String, dy: Float = 0f) {
        val at = row(name).center
        // While a row is held the list watches its edges every frame: the clock is moved by hand.
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(at) }
        rule.mainClock.advanceTimeBy(700)
        rule.onRoot().performTouchInput { moveBy(Offset(0f, 0.5f), 16) }
        rule.mainClock.advanceTimeBy(100)
        val steps = (kotlin.math.abs(dy) / 8f).toInt()
        repeat(steps) {
            rule.onRoot().performTouchInput { moveBy(Offset(0f, 8f * dp * kotlin.math.sign(dy)), 16) }
            rule.mainClock.advanceTimeBy(16)
        }
        rule.mainClock.advanceTimeBy(64)
    }

    private fun letGo() {
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(800)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    /* ------------------------------------------------------------- mixes */

    @Test fun libraryHasNoMixesHomeKeepsThem() {
        show()
        assertTrue(shown("Road trip"))
        assertFalse(shown(StillMusicApp.text(R.string.mixes)))
        lib.now.mixes.forEach { assertFalse(it.name, shown(it.name)) }
        rule.runOnIdle { ui.select(Page.Home) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(shown(StillMusicApp.text(R.string.mixes)))
        assertTrue(shown(lib.now.mixes[0].name))
        // A mix still opens from Home.
        val nodes = rule.onAllNodesWithText(lib.now.mixes[0].name)
        nodes[nodes.fetchSemanticsNodes().indexOfFirst { onScreen(it.boundsInRoot) }].performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertEquals(app.still.music.ui.Route.Mix(lib.now.mixes[0].id), ui.stack().last())
    }

    /* ------------------------------------------------------- hold, sheet */

    @Test fun holdAndLetGoInPlaceOpensTheSheet() {
        show()
        hold("Gym")
        assertNull(ui.playlistMenu)
        letGo()
        assertEquals("pl-gym", ui.playlistMenu?.id)
        assertTrue(shown(StillMusicApp.text(R.string.play)))
        assertFalse(shown(StillMusicApp.text(R.string.rename)))
        assertTrue(shown(StillMusicApp.text(R.string.delete_playlist)))
        assertFalse(shown(StillMusicApp.text(R.string.rearrange)))
        // Nothing moved, nothing opened, the sort as it was.
        assertEquals(newestFirst, shownOrder())
        assertEquals(ListSort.By.Played, ListSort.by)
        assertEquals(1, ui.stack(Page.Library).size)
    }

    @Test fun holdingAHomeTileOffersPlayAndDeleteThenUndoRestoresTheTile() {
        lib.set(lib.now.copy(history = emptyList(), mixes = emptyList()))
        show(Page.Home)
        rowNode("Road trip").performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(600)
        assertEquals(Fixtures.playlistId, ui.playlistMenu?.id)
        assertTrue(shown("Play"))
        rule.onNodeWithText("Delete playlist").performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertFalse("Road trip" in names())
        rule.onNodeWithText("Undo").performClick()
        rule.mainClock.advanceTimeBy(600)
        assertTrue(shown("Road trip"))
    }

    @Test fun holdAndMoveRearrangesWithoutTheSheet() {
        show()
        assertEquals(newestFirst, onScreenOrder())
        val before = lib.now.playlists.map { it.raw.toString() }
        val step = row("Late night").top - row("Focus").top
        hold("Focus", dy = 1.0f * step / dp)
        letGo()
        assertNull(ui.playlistMenu)
        val once = listOf("Late night", "Focus", "Gym", "Sunday morning", "Road trip")
        assertEquals(once, shownOrder())
        assertEquals(once, onScreenOrder())
        // As the desktop does: the order shown, with the moved one in its place, is Your order.
        assertEquals(ListSort.By.Custom, ListSort.by)
        assertEquals(listOf("pl-late", "pl-focus", "pl-gym", "pl-sunday", "pl-roadtrip"), ListSort.order)
        // The playlists themselves are untouched (nothing to send home).
        assertEquals(before, lib.now.playlists.map { it.raw.toString() })
        // Up again, past two.
        hold("Gym", dy = -2.0f * step / dp)
        letGo()
        assertEquals(listOf("Gym", "Late night", "Focus", "Sunday morning", "Road trip"), shownOrder())
        assertEquals(1, ui.stack(Page.Library).size)
    }

    @Test fun theSortsAreTheDesktops() {
        val ls = lib.now.playlists
        assertEquals(newestFirst, ListSort.sorted(ls).map { it.name })
        assertEquals(newestFirst, ListSort.sorted(ls, ListSort.By.Added).map { it.name })
        assertEquals(listOf("Focus", "Gym", "Late night", "Road trip", "Sunday morning"), ListSort.sorted(ls, ListSort.By.Name).map { it.name })
        // Recently played: the last started first, the never played after them, newest first.
        ListSort.notePlayed("pl-roadtrip")
        Thread.sleep(2)
        ListSort.notePlayed("pl-gym")
        assertEquals(listOf("Gym", "Road trip", "Focus", "Late night", "Sunday morning"), ListSort.sorted(ls).map { it.name })
        // A to Z as localeCompare(base, numeric) has it: case and accents aside, numbers by value.
        val names = listOf("mix 10", "Mix 2", "Ärger", "apple", "Zed", "Mix 02b")
        assertEquals(listOf("apple", "Ärger", "Mix 2", "Mix 02b", "mix 10", "Zed"), names.sortedWith(ListSort.byName))
    }

    @Test fun yourOrderPutsNewListsFirstAndIsKeptWithTheDesktopsKeys() {
        ListSort.move(lib.now.playlists, 4, 0)
        val mine = listOf("Road trip", "Focus", "Late night", "Gym", "Sunday morning")
        assertEquals(mine, shownOrder())
        // A playlist made since comes first, newest on top (as on the desktop).
        lib.newPlaylist("Brand new")
        assertEquals(listOf("Brand new") + mine, shownOrder())
        // Kept where the desktop keeps it, in the same shape: the sort's key, and the ids in order.
        val prefs = ctx.getSharedPreferences("still", Context.MODE_PRIVATE)
        assertEquals("custom", prefs.getString("lib-sort", null))
        assertEquals(listOf("pl-roadtrip", "pl-focus", "pl-late", "pl-gym", "pl-sunday"), JSONArray(prefs.getString("lib-order", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } })
        ListSort.notePlayed("pl-gym")
        assertTrue(JSONObject(prefs.getString("list-played", "{}")!!).optLong("pl-gym") > 0)
        // And read back after the app is gone.
        ListSort.init(ctx)
        assertEquals(ListSort.By.Custom, ListSort.by)
        assertEquals(listOf("Brand new") + mine, shownOrder())
        // Choosing another sort keeps Your order for later; choosing it again starts from what is shown.
        ListSort.choose(ListSort.By.Name, lib.now.playlists)
        assertEquals("name", Packs.engine()!!.setting("library.sort"))
        ListSort.choose(ListSort.By.Custom, lib.now.playlists)
        assertEquals(listOf("Brand new", "Focus", "Gym", "Late night", "Road trip", "Sunday morning"), shownOrder())
    }

    @Test fun theSortButtonPicksTheOrder() {
        show()
        rule.onNodeWithContentDescription(StillMusicApp.text(R.string.sort_lists), substring = true).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertTrue(Arrange.sorting)
        assertTrue(shown(StillMusicApp.text(R.string.sort_custom)))
        rule.onNodeWithText(StillMusicApp.text(R.string.sort_name)).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertFalse(Arrange.sorting)
        assertEquals(ListSort.By.Name, ListSort.by)
        assertEquals(listOf("Focus", "Gym", "Late night", "Road trip", "Sunday morning"), onScreenOrder())
        // The heading's button says how the list is sorted, as one node.
        rule.onNodeWithContentDescription("${StillMusicApp.text(R.string.sort_lists)}: ${StillMusicApp.text(R.string.sort_name)}").assertExists()
    }

    @Test fun nameAndCreateFromLibrary() {
        show()
        rule.onNodeWithContentDescription("Add playlists or songs").performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.onRoot().captureRoboImage("$dir/libpl-add-oled.png")
        rule.onNodeWithText("New playlist").performClick()
        rule.mainClock.advanceTimeBy(600)
        val field = rule.onNode(hasSetTextAction()).assertIsFocused()
        assertEquals(5, names().size)
        field.performTextReplacement("After hours")
        rule.onRoot().captureRoboImage("$dir/libpl-name-oled.png")
        field.performImeAction()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        val made = lib.now.playlists.last()
        assertEquals("After hours", made.name)
        assertTrue(made.items.isEmpty())
        assertEquals(app.still.music.ui.Route.Playlist(made.id), ui.stack().last())
    }

    private fun openGymMenu() {
        rule.runOnIdle { ui.push(app.still.music.ui.Route.Playlist("pl-gym")) }
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle { ui.playlistMenu = lib.now.playlists.first { it.id == "pl-gym" } }
        rule.mainClock.advanceTimeBy(600)
    }

    @Test fun rearrangeFromTheSheetShowsGrips() {
        show()
        rule.runOnIdle { Arrange.sorting = true }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText(StillMusicApp.text(R.string.rearrange)).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(Arrange.on)
        // Rearranging is Your order, starting from the order shown.
        assertEquals(ListSort.By.Custom, ListSort.by)
        assertEquals(newestFirst, shownOrder())
        assertEquals(5, rule.onAllNodesWithContentDescription(StillMusicApp.text(R.string.drag_to_move)).fetchSemanticsNodes().size)
        rule.onNodeWithText(StillMusicApp.text(R.string.done)).performClick()
        rule.waitForIdle()
        assertFalse(Arrange.on)
    }

    private fun openRoad(theme: String = "oled") {
        Sound.useHaptics(true)
        show(theme = theme)
        rule.runOnIdle { ui.push(app.still.music.ui.Route.Playlist(Fixtures.playlistId)) }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun road() = lib.now.playlists.first { it.id == Fixtures.playlistId }

    @Test fun songHoldOpensMenuOnlyOnRelease() {
        openRoad()
        hold("Night Drive")
        assertEquals(HapticFeedbackConstants.LONG_PRESS, shadowOf(view).lastHapticFeedbackPerformed())
        assertNull(ui.menu)
        letGo()
        assertEquals("night-drive", ui.menu?.id)
        rule.onNodeWithContentDescription("Add to playlist").assertExists()
        rule.onNodeWithText("Delete song").assertExists()
        assertTrue(deck.calls.isEmpty())
        assertEquals(0L, road().updated)
    }

    private fun tiles(): List<Int> {
        val places = rule.onAllNodesWithContentDescription("Cover").fetchSemanticsNodes()
            .map { it.boundsInRoot }.filter { onScreen(it) }.sortedWith(compareBy({ it.top }, { it.left }))
        assertEquals(4, places.size)
        val frame = rule.onRoot().captureToImage().asAndroidBitmap()
        return places.flatMap { r ->
            listOf(-40, 0, 40).map { frame.getPixel(r.center.x.toInt() + it, r.center.y.toInt()) }
        }
    }

    /** Exercise the live event and the real HTTP merge. Put the third song first on the computer. */
    private fun desktopMove() {
        val id = Fixtures.playlistId
        val before = road()
        val latest = synchronized(home) {
            val pl = home.getValue(id)
            val items = before.items.map { it.raw }.toMutableList().apply { add(0, removeAt(2)) }
            pl.put("items", JSONArray(items)).put("updated", before.updated + 1).put("rev", ++rev)
            rev
        }
        val start = System.nanoTime()
        rule.runOnUiThread { Connect.hear("library", JSONObject().put("rev", latest)) }
        val loop = shadowOf(Looper.getMainLooper())
        while (road() === before && System.nanoTime() - start < 3_000_000_000L) { Thread.yield(); loop.idle() }
        val ms = (System.nanoTime() - start) / 1e6
        println("Live event to playlist publication: $ms ms")
        assertEquals("paper-moons", road().items.first().trackId)
    }

    @Test fun liveMoveGlidesIntoPlaceBeforeAStalledSyncFinishes() {
        startHome()
        openRoad()
        rule.mainClock.autoAdvance = false
        val before = tiles().chunked(3)
        val release = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        // The slow request has already taken its snapshot. The live read must pass it.
        Home.hook = { route, _, _ ->
            if (route.startsWith("/api/library?")) {
                val old = JSONObject().put("rev", rev)
                waiting.countDown()
                release.await(10, TimeUnit.SECONDS)
                old
            } else JSONObject()
        }
        try {
            rule.runOnUiThread { Sync.now() }
            assertTrue(waiting.await(3, TimeUnit.SECONDS))
            Home.hook = null
            rule.onRoot().captureRoboImage("$dir/playlist-live-before.png")
            desktopMove()
            assertEquals(rev - 1, ctx.getSharedPreferences("still", 0).getLong("home-rev", 0))
            rule.mainClock.advanceTimeByFrame()
            rule.onRoot().captureRoboImage("$dir/playlist-live-first.png")
            val light = rule.onRoot().captureToImage().asAndroidBitmap().getPixel((48 * dp).toInt(), (160 * dp).toInt())
            assertTrue("The light around the cover must not flash black", light != android.graphics.Color.BLACK)
            assertEquals(listOf(before[2], before[0], before[1], before[3]), tiles().chunked(3))
            rule.mainClock.advanceTimeBy(80)
            rule.onRoot().captureRoboImage("$dir/playlist-live-glide.png")
            rule.mainClock.advanceTimeBy(600)
            assertTrue(row("Paper Moons").top < row("Night Drive").top)
            assertTrue(Sync.busy)
            rule.onRoot().captureRoboImage("$dir/playlist-live-settled.png")
        } finally {
            Home.hook = null
            release.countDown()
            rule.mainClock.autoAdvance = true
        }
        awaitSync()
        assertEquals("paper-moons", road().items.first().trackId)
        assertEquals(rev, ctx.getSharedPreferences("still", 0).getLong("home-rev", 0))
    }

    @Test fun aRemoteMoveWaitsForTheFingerAndAStaleDropCannotOverwriteIt() {
        startHome()
        openRoad("light")
        hold("Night Drive", dy = 80f)
        val at = row("Night Drive")
        val mosaic = tiles()
        desktopMove()
        rule.mainClock.advanceTimeBy(400)
        assertEquals(at.center.y, row("Night Drive").center.y, 1f)
        assertTrue(row("Paper Moons").top > row("Satellites").top)
        assertEquals(mosaic, tiles())
        rule.onRoot().captureRoboImage("$dir/playlist-live-held.png")
        letGo()
        awaitSync()
        assertTrue(row("Paper Moons").top < row("Night Drive").top)
        assertTrue(row("Night Drive").top < row("Satellites").top)
        assertTrue(sent.isEmpty())
        assertNull(Toasts.shown)
    }

    @Test fun theFirstFrameAfterDropKeepsAllFourTilesEvenWhenOneIsCold() {
        lib.set(lib.now.copy(playlists = listOf(list(Fixtures.playlistId, "Road trip", 1,
            "night-drive", "satellites", "paper-moons", "blue-hour", "first-light"))))
        startHome()
        val release = CountDownLatch(1)
        val art = Covers.cached("first-light", 400)!!.asAndroidBitmap()
        server!!.createContext("/api/songs/first-light/cover") { ex ->
            release.await(10, TimeUnit.SECONDS)
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { art.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        try {
            openRoad("dark")
            rule.mainClock.autoAdvance = false
            val before = tiles().chunked(3)
            rule.onRoot().captureRoboImage("$dir/playlist-mosaic-before.png")
            Covers.forget("first-light", 400)
            assertNull(Covers.cached("first-light", 400))
            rule.runOnUiThread { lib.movePlaylistSong(road(), 4, 0) }
            rule.mainClock.advanceTimeByFrame()
            rule.onRoot().captureRoboImage("$dir/playlist-mosaic-first.png")
            assertEquals(before, tiles().chunked(3))
            rule.mainClock.advanceTimeBy(80)
            rule.onRoot().captureRoboImage("$dir/playlist-mosaic-waiting.png")
            assertEquals(before, tiles().chunked(3))
            release.countDown()
            rule.waitUntil(5000) {
                rule.mainClock.advanceTimeByFrame()
                Covers.cached("first-light", 400) != null
            }
            rule.mainClock.advanceTimeBy(700)
            val after = tiles().chunked(3)
            assertTrue(after[0] !in before)
            assertEquals(before.take(3), after.drop(1))
            rule.onRoot().captureRoboImage("$dir/playlist-mosaic-ready.png")
        } finally {
            release.countDown()
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun anImportedCoverStaysOnTopUntilANewerPictureIsAvailable() {
        val original = Playlist(JSONObject(road().raw.toString()).put("hasCover", true).put("updated", 1))
        lib.edit { it.copy(playlists = listOf(original)) }
        Fixtures.paint(PlaylistArt.key(original), Fixtures.songs.last().hue, 2)
        openRoad()
        val point = rule.onNodeWithContentDescription("Cover").fetchSemanticsNode().boundsInRoot.center
        fun pixel() = rule.onRoot().captureToImage().asAndroidBitmap().getPixel(point.x.toInt(), point.y.toInt())
        val before = pixel()
        // A new order versions the cover URL, even when the picture itself hasn't changed.
        val items = original.items.map { it.raw }.toMutableList().apply { add(0, removeAt(1)) }
        val moved = Playlist(original.copyFields().put("items", JSONArray(items)).put("updated", 2))
        Home.failed(java.net.ConnectException())
        try {
            rule.runOnIdle { lib.edit { it.copy(playlists = listOf(moved)) } }
            rule.waitForIdle()
            assertTrue(row("Satellites").top < row("Night Drive").top)
            rule.onRoot().captureRoboImage("$dir/playlist-imported-waiting.png")
            rule.onNodeWithContentDescription("Cover").assertExists()
            assertEquals(before, pixel())
        } finally { Home.reached() }
        val replacement = Playlist(moved.copyFields().put("updated", 3))
        Fixtures.paint(PlaylistArt.key(replacement), Fixtures.songs.first().hue, 0)
        rule.runOnIdle { lib.edit { it.copy(playlists = listOf(replacement)) } }
        rule.waitForIdle()
        assertTrue(before != pixel())
    }

    @Test fun songDropSavesAndUndoSyncsTheOriginalOrder() {
        startHome()
        openRoad()
        val before = road().items.map { it.raw.toString() }
        hold("Night Drive", dy = 88f)
        assertEquals(HapticFeedbackConstants.SEGMENT_TICK, shadowOf(view).lastHapticFeedbackPerformed())
        assertNull(ui.menu)
        assertEquals(before, road().items.map { it.raw.toString() })
        rule.onRoot().captureRoboImage("$dir/playlist-drag-oled.png")
        val pictures = tiles().chunked(3)
        val drop = System.nanoTime()
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeByFrame()
        rule.onRoot().captureRoboImage("$dir/playlist-drop-first.png")
        assertEquals(listOf(pictures[1], pictures[0], pictures[2], pictures[3]), tiles().chunked(3))
        rule.mainClock.advanceTimeBy(800)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(HapticFeedbackConstants.CONFIRM, shadowOf(view).lastHapticFeedbackPerformed())
        val after = before.toMutableList().apply { add(1, removeAt(0)) }
        assertEquals(after, road().items.map { it.raw.toString() })
        assertTrue(row("Night Drive").top > row("Satellites").top)
        assertTrue(deck.calls.isEmpty())
        assertNull(ui.menu)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        awaitSync()
        val ms = (receivedAt - drop) / 1e6
        println("Finger release to loopback HTTP server: $ms ms")
        assertTrue("POST after $ms ms", ms > 0 && ms < 500)
        fun atHome() = Playlist(home.getValue(Fixtures.playlistId)).items.map { it.raw.toString() }
        assertEquals(after, atHome())
        rule.runOnIdle { Toasts.act() }
        rule.waitForIdle()
        assertEquals(before, road().items.map { it.raw.toString() })
        assertTrue(row("Night Drive").top < row("Satellites").top)
        awaitSync()
        assertEquals(before, atHome())
    }

    @Test fun songUndoWhileTheFirstRequestIsInFlightStillReachesHome() {
        startHome()
        val before = road()
        val moved = lib.movePlaylistSong(before, 0, 1)!!
        assertTrue(Sync.busy)
        val restored = lib.movePlaylistSong(moved, 1, 0)!!
        awaitSync()
        assertEquals(setOf(moved.updated, restored.updated), sent.map { it.getLong("updated") }.toSet())
        assertEquals(restored.updated, home.getValue(before.id).getLong("updated"))
        assertEquals(restored.updated, road().pushed)
        assertEquals(before.items.map { it.title }, Playlist(home.getValue(before.id)).items.map { it.title })
    }

    @Test fun songSwipesStillPlayNextAndQueue() {
        openRoad("dark")
        for (dir in listOf(1, -1)) {
            val at = row("Satellites").center
            rule.onRoot().performTouchInput { pullRow(dir, at) }
            rule.mainClock.advanceTimeBy(600)
            rule.waitForIdle()
        }
        assertEquals(listOf("playNext:satellites", "addToQueue:satellites"), deck.calls)
        assertNull(ui.menu)
        assertEquals(0L, road().updated)
    }

    @Test fun songDragUpAndCancelledDrag() {
        openRoad("light")
        hold("Paper Moons", dy = -128f)
        rule.onRoot().performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(800)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(ui.menu)
        assertEquals(0L, road().updated)
        hold("Paper Moons", dy = -128f)
        letGo()
        assertEquals("paper-moons", road().items.first().trackId)
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun songDragScrollsPastTheVisibleRowsAtTheBottom() {
        val long = list(Fixtures.playlistId, "Long drive", 1, "night-drive", *Array(24) { "low-tide" })
        lib.set(lib.now.copy(playlists = listOf(long)))
        openRoad()
        hold("Night Drive", dy = 320f)
        rule.mainClock.advanceTimeBy(600)
        letGo()
        // The finger never travelled more than five slots. Only edge scrolling can carry it farther.
        val to = road().items.indexOfFirst { it.trackId == "night-drive" }
        assertTrue("dropped at $to", to > 5)
        assertNull(ui.menu)
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun songMoveKeepsDuplicateOccurrencesMissingRowsAndLaterEdits() {
        lib.addToPlaylist(Fixtures.playlistId, Fixtures.t("night-drive"))
        val before = road()
        val last = before.items.lastIndex
        val moved = lib.movePlaylistSong(before, last, 3)!!
        assertEquals(before.items.map { it.title }.toMutableList().apply { add(3, removeAt(last)) }, moved.items.map { it.title })
        lib.renamePlaylist(before.id, "Sunday drive")
        lib.movePlaylistSong(moved, 3, last)
        assertEquals("Sunday drive", road().name)
        assertEquals(before.items.map { it.raw.toString() }, road().items.map { it.raw.toString() })
        // A stale gesture cannot overwrite a different order.
        assertNull(lib.movePlaylistSong(moved, 1, 0))
    }

    /* ------------------------------------------------------- delete, undo */

    @Test fun deleteThenUndoRestoresItExactly() {
        val before = lib.now.playlists.first { it.id == "pl-late" }.raw.toString()
        show()
        rule.runOnIdle { ui.playlistMenu = lib.now.playlists.first { it.id == "pl-late" } }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText(StillMusicApp.text(R.string.delete_playlist)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertEquals(listOf("Road trip", "Sunday morning", "Gym", "Focus"), names())
        assertEquals(StillMusicApp.text(R.string.playlist_deleted), Toasts.shown?.text)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        assertEquals(ToastMark.Deleted, Toasts.shown?.mark)
        assertEquals("Late night", Toasts.shown?.playlist?.name)
        assertEquals(listOf("low-tide", "polaroid"), Toasts.shown?.tracks?.map { it.id })
        assertTrue(lib.deadLists().has("pl-late"))
        rule.onNodeWithText(StillMusicApp.text(R.string.undo)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertEquals(listOf("Road trip", "Sunday morning", "Gym", "Late night", "Focus"), names())
        assertEquals(before, lib.now.playlists.first { it.id == "pl-late" }.raw.toString())
        assertFalse(lib.deadLists().has("pl-late"))
    }

    @Test fun rowFoldsBeforeDeletionAndReopensOnUndo() {
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { app.still.music.ui.deletePlaylistWithUndo(ui, "pl-late", "Playlist deleted", "Undo") }
        rule.mainClock.advanceTimeBy(96)
        assertTrue(ui.playlistFolds.getValue("pl-late").value in 0.001f..0.999f)
        assertTrue("Late night" in names())
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        assertFalse("Late night" in names())
        rule.runOnUiThread { Toasts.act() }
        rule.mainClock.advanceTimeBy(96)
        assertTrue(ui.playlistFolds.getValue("pl-late").value in 0.001f..0.999f)
        assertTrue("Late night" in names())
        rule.mainClock.advanceTimeBy(500)
        assertTrue(ui.playlistFolds.isEmpty())
    }

    @Test fun reducedMotionDoesNotWaitForTheFold() {
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread {
            ui.reduced = true
            app.still.music.ui.deletePlaylistWithUndo(ui, "pl-late", "Playlist deleted", "Undo")
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        assertFalse("Late night" in names())
        assertTrue(ui.playlistFolds.isEmpty())
        rule.runOnUiThread { Toasts.act() }
        assertTrue("Late night" in names())
        assertTrue(ui.playlistFolds.isEmpty())
    }

    @Test fun anUndoneDeleteComesBackToItsPlaceInYourOrder() {
        ListSort.move(lib.now.playlists, 4, 1)
        val mine = shownOrder()
        val removed = lib.deletePlaylist("pl-gym")!!
        assertEquals(mine - "Gym", shownOrder())
        lib.restorePlaylist(removed)
        assertEquals(mine, shownOrder())
    }

    @Test fun aDeleteCutShortByTheAppClosingStaysDeleted() {
        val dir = java.io.File(ctx.filesDir, "libtest").apply { deleteRecursively(); mkdirs() }
        val prefs = ctx.getSharedPreferences("still", Context.MODE_PRIVATE)
        val j = JSONObject().put("tracks", JSONArray()).put("playlists", JSONArray().apply { lib.now.playlists.forEach { put(it.raw) } })
        java.io.File(dir, "library.json").writeText(j.toString())
        // Deleted, and the app gone before the library was written again.
        lib.deadLists(JSONObject().put("pl-gym", System.currentTimeMillis()))
        val again = Library(dir, prefs)
        assertTrue(again.load())
        assertFalse(again.now.playlists.any { it.id == "pl-gym" })
        assertEquals(4, again.now.playlists.size)
    }

    /* ------------------------------------------------------ swipe to delete */

    /** The row of [name] on screen, as a node to touch. */
    private fun rowNode(name: String) = rule.onAllNodesWithText(name).let { n -> n[n.fetchSemanticsNodes().indexOfFirst { onScreen(it.boundsInRoot) }] }

    @Test fun aDeliberatePullLeftDeletesWithUndo() {
        show()
        rowNode("Gym").performTouchInput { pullRow(-1) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("Road trip", "Sunday morning", "Late night", "Focus"), names())
        assertEquals(StillMusicApp.text(R.string.playlist_deleted), Toasts.shown?.text)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        assertNull(ui.playlistMenu)
        rule.onNodeWithText(StillMusicApp.text(R.string.undo)).performClick()
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertEquals(listOf("Road trip", "Sunday morning", "Gym", "Late night", "Focus"), names())
    }

    @Test fun aFlickRightGoesHomeAndNeverDeletes() {
        // Right is the pages' on a playlist (it has no right side): a quick swipe goes back to Home.
        Nav.use(NavLayout.Swipe)
        show()
        val y = row("Gym").center.y
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), 160) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        assertEquals(Page.Home, ui.page)
        assertEquals(5, lib.now.playlists.size)
        assertNull(Toasts.shown)
    }

    @Test fun aFlickLeftOnLibraryDeletesWithUndo() {
        // Library is the last page: no page lies to the left, so a quick swipe left can only mean the row (December 2026).
        show()
        val y = row("Gym").center.y
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), 160) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        assertEquals(Page.Library, ui.page)
        assertEquals(4, lib.now.playlists.size)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        rule.onNodeWithText(StillMusicApp.text(R.string.undo)).performClick()
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        assertEquals(5, lib.now.playlists.size)
    }

    @Test fun aShortFlickLeftShortOfTheTriggerNeverDeletes() {
        show()
        rowNode("Gym").performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX - 60f * density, centerY), 50) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        assertEquals(5, lib.now.playlists.size)
        assertNull(Toasts.shown)
    }

    /**
     * The corpus of hands (Hands.kt) on a playlist row in [layout]: Library is the last page, so left is the row's
     * alone (it deletes, whatever the speed); right is the pages' (a flick goes there, nothing is ever deleted).
     */
    private fun playlistHands(layout: NavLayout) {
        Nav.use(layout)
        show()
        val wrong = mutableListOf<String>()
        fun play(h: Hand, dir: Int): String {
            if (ui.page != Page.Library) { rule.runOnIdle { ui.select(Page.Library) }; rule.mainClock.advanceTimeBy(900); rule.waitForIdle() }
            val y = row("Gym").center.y
            rule.onRoot().performTouchInput { hand(h, dir, Offset(width * if (dir > 0) 0.15f else 0.7f, y)) }
            rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
            val deleted = lib.now.playlists.none { it.id == "pl-gym" }
            if (deleted) { rule.runOnIdle { Toasts.act() }; rule.mainClock.advanceTimeBy(600); rule.waitForIdle() }
            Toasts.dismiss()
            val moved = ui.page != Page.Library
            return if (deleted && moved) "both" else if (deleted) "deleted" else if (moved) "page" else "neither"
        }
        for (h in listOf(Hand.flick(1500f, 220f, 0.3f), Hand.flick(2500f, 250f, 0.6f), Hand.brisk(900f, 140f), Hand.pull(300f))) {
            val got = play(h, -1)
            if (got != "deleted") wrong += "$layout left ${h.name}: $got"
        }
        for (h in listOf(Hand.flick(1500f, 220f, 0.3f), Hand.flick(1200f, 180f, 0f, ramp = 70))) {
            val got = play(h, 1)
            if (got != "page") wrong += "$layout right ${h.name}: $got"
        }
        for (h in listOf(Hand.brisk(900f, 140f), Hand.pull(300f), Hand.slant(600f, 150f, 1f))) {
            val got = play(h, 1)
            if (got == "deleted" || got == "both") wrong += "$layout right ${h.name}: $got"
        }
        assertEquals(emptyList<String>(), wrong)
        assertEquals(5, lib.now.playlists.size)
    }

    @Test fun playlistHandsSwipe() = playlistHands(NavLayout.Swipe)
    @Test fun playlistHandsTwoTabs() = playlistHands(NavLayout.TwoTabs)
    @Test fun playlistHandsThreeTabs() = playlistHands(NavLayout.ThreeTabs)

    @Test fun aOneSidedRowLeavesTheOtherSideToThePages() {
        val m = app.still.music.ui.RowSwipe.Metrics(3f)
        val look = app.still.music.ui.RowSwipe.Look.delete(androidx.compose.ui.graphics.Color.Red)
        assertEquals(app.still.music.ui.RowSwipe.Claim.Take, app.still.music.ui.RowSwipe.claim(-30f, 2f, 100f, 24f, m, look))
        assertEquals(app.still.music.ui.RowSwipe.Claim.Pass, app.still.music.ui.RowSwipe.claim(30f, 2f, 100f, 24f, m, look))
        // A song row keeps both.
        assertEquals(app.still.music.ui.RowSwipe.Claim.Take, app.still.music.ui.RowSwipe.claim(30f, 2f, 100f, 24f, m))
    }

    @Test fun aPullRightLeavesThePlaylistAlone() {
        show()
        rowNode("Gym").performTouchInput { pullRow(1) }
        rule.mainClock.advanceTimeBy(1000); rule.waitForIdle()
        assertEquals(5, lib.now.playlists.size)
        assertNull(Toasts.shown)
    }

    @Test fun shotSwipeOled() = swipeShot("oled")
    @Test fun shotSwipeLight() = swipeShot("light")

    private fun swipeShot(theme: String) {
        show(theme = theme)
        rule.mainClock.autoAdvance = false
        rowNode("Gym").performTouchInput { pullRow(-1, lift = false) }
        rule.mainClock.advanceTimeBy(400)
        rule.onRoot().captureRoboImage("$dir/libpl-swipe-$theme.png")
        rowNode("Gym").performTouchInput { moveBy(Offset(60f * density, 0f), 16); moveBy(Offset(60f * density, 0f), 16); up() }
        rule.mainClock.advanceTimeBy(1000)
        rule.mainClock.autoAdvance = true
    }

    /* ---------------------------------------------------------- with home */

    private var server: HttpServer? = null
    /** Home's playlists (server/home.mjs: the newest change wins, a delete is a tombstone) and what it was sent. */
    private val home = LinkedHashMap<String, JSONObject>()
    private val sent = mutableListOf<JSONObject>()
    private val sentTracks = mutableListOf<JSONObject>()
    private var rev = 0L
    @Volatile private var receivedAt = 0L

    private fun startHome() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/api/changes") { ex ->
            receivedAt = System.nanoTime()
            val body = JSONObject(ex.requestBody.readBytes().decodeToString())
            synchronized(home) {
                val tracks = body.optJSONArray("tracks") ?: JSONArray()
                for (i in 0 until tracks.length()) sentTracks += tracks.getJSONObject(i)
                val pls = body.optJSONArray("playlists") ?: JSONArray()
                for (i in 0 until pls.length()) {
                    val pl = pls.getJSONObject(i)
                    sent += pl
                    val have = home[pl.getString("id")]
                    if (have != null && have.optLong("updated") >= pl.optLong("updated")) continue
                    home[pl.getString("id")] = JSONObject(pl.toString()).put("rev", ++rev)
                }
            }
            val out = "{}".toByteArray(); ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.createContext("/api/library") { ex ->
            val since = ex.requestURI.query?.substringAfter("since=")?.toLongOrNull() ?: 0
            val out = synchronized(home) {
                JSONObject().put("rev", rev).put("tracks", JSONArray()).put("likes", JSONObject()).put("archived", JSONObject())
                    .put("playlists", JSONArray().apply { home.values.filter { it.optLong("rev") > since }.forEach { put(JSONObject(it.toString()).apply { remove("rev") }) } })
            }.toString().toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.createContext("/") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        s.start()
        server = s
        // Home knows the lists as they are; this phone has sent them all.
        synchronized(home) { lib.now.playlists.forEach { home[it.id] = JSONObject(it.raw.toString()).put("updated", it.created).put("rev", ++rev) } }
        lib.set(lib.now.copy(playlists = lib.now.playlists.map { Playlist(JSONObject(it.raw.toString()).put("updated", it.created).put("pushed", it.created)) }))
        Sync.pretend("Test home", 0, at = "http://127.0.0.1:${s.address.port}")
        ctx.getSharedPreferences("still", Context.MODE_PRIVATE).edit().putLong("home-rev", rev).commit()
    }

    private fun sync() {
        Sync.now()
        awaitSync()
    }

    private fun awaitSync() {
        val until = System.currentTimeMillis() + 10_000
        do { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) } while (Sync.busy && System.currentTimeMillis() < until)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Sync.busy)
    }

    private fun age(id: String) = lib.deadLists(lib.deadLists().put(id, System.currentTimeMillis() - Library.UNDO_HOLD_MS - 100))

    @Test fun editsTravelAsTrackFieldsAndAreAcknowledged() {
        startHome()
        assertTrue(lib.saveDetails("night-drive", "New title", "  New artist  ", ""))
        sync()
        val sent = sentTracks.single { it.getString("id") == "night-drive" }
        assertEquals("New title", sent.getString("title"))
        assertEquals("New artist", sent.getString("artist"))
        assertEquals("", sent.getString("album"))
        assertFalse(lib.detailLog().has("night-drive"))
    }

    @Test fun homeHearsOfADeleteOnlyAfterItsUndoWindow() {
        startHome()
        rule.runOnIdle { lib.deletePlaylist("pl-late") }
        // A sync inside the window: nothing said, and home's copy (still there) does not bring it back.
        rule.runOnIdle { synchronized(home) { home["pl-late"]!!.put("rev", ++rev) } }
        sync()
        assertTrue(sent.none { it.optString("id") == "pl-late" })
        assertFalse(lib.now.playlists.any { it.id == "pl-late" })
        assertTrue(lib.deadLists().has("pl-late"))
        // The window over: the delete goes home, and is settled here.
        age("pl-late")
        sync()
        assertTrue(sent.any { it.optString("id") == "pl-late" && it.optBoolean("deleted") })
        assertTrue(home["pl-late"]!!.optBoolean("deleted"))
        assertFalse(lib.deadLists().has("pl-late"))
        assertFalse(lib.now.playlists.any { it.id == "pl-late" })
    }

    @Test fun anUndoInTheWindowNeverReachesHome() {
        startHome()
        val removed = lib.deletePlaylist("pl-late")!!
        sync()
        lib.restorePlaylist(removed)
        sync()
        assertTrue(sent.none { it.optString("id") == "pl-late" })
        assertFalse(home["pl-late"]!!.optBoolean("deleted"))
        assertEquals(listOf("Road trip", "Sunday morning", "Gym", "Late night", "Focus"), names())
    }

    @Test fun undoWhileTheDeleteIsInFlightWins() {
        startHome()
        val removed = lib.deletePlaylist("pl-late")!!
        age("pl-late")
        rule.runOnUiThread {
            Sync.now()
            lib.restorePlaylist(removed)
        }
        sync()
        sync()
        assertTrue("Late night" in names())
        assertFalse(home.getValue("pl-late").optBoolean("deleted"))
    }

    @Test fun anUndoAfterHomeHeardBringsItBackEverywhere() {
        startHome()
        val removed = lib.deletePlaylist("pl-late")!!
        age("pl-late")
        sync()
        assertTrue(home["pl-late"]!!.optBoolean("deleted"))
        // The toast outlived the hold (the phone asleep): Undo still works, as a newer change with the same id.
        lib.restorePlaylist(removed)
        assertEquals(listOf("Road trip", "Sunday morning", "Gym", "Late night", "Focus"), names())
        sync()
        val back = home["pl-late"]!!
        assertFalse(back.optBoolean("deleted"))
        assertEquals("Late night", back.optString("name"))
        assertEquals(2, back.optJSONArray("items")!!.length())
        assertTrue(lib.now.playlists.any { it.id == "pl-late" })
    }

    @Test fun aMoveStaysOnThisDevice() {
        startHome()
        ListSort.move(lib.now.playlists, 0, 4)
        sync()
        // Like the desktop's: nothing goes home for an order.
        assertTrue(sent.isEmpty())
        assertTrue(home.values.none { it.has("order") })
    }

    /* ------------------------------------------------------------ pictures */

    @Test fun shotLibraryOled() { show(); rule.onRoot().captureRoboImage("$dir/libpl-library-oled.png") }

    @Test fun shotLibraryLight() { show(theme = "light"); rule.onRoot().captureRoboImage("$dir/libpl-library-light.png") }

    @Test fun shotLiftedOled() = lifted("oled")
    @Test fun shotLiftedLight() = lifted("light")

    private fun lifted(theme: String) {
        show(theme = theme)
        val step = row("Gym").top - row("Sunday morning").top
        hold("Sunday morning", dy = 0.6f * step / dp)
        rule.onRoot().captureRoboImage("$dir/libpl-lifted-$theme.png")
        letGo()
    }

    @Test fun shotSheetOled() = sheet("oled")
    @Test fun shotSheetLight() = sheet("light")

    private fun sheet(theme: String) {
        show(theme = theme)
        hold("Gym"); letGo()
        rule.onRoot().captureRoboImage("$dir/libpl-sheet-$theme.png")
    }

    @Test fun shotToastOled() = toast("oled")
    @Test fun shotToastLight() = toast("light")

    private fun toast(theme: String) {
        show(theme = theme)
        rule.runOnIdle { ui.playlistMenu = lib.now.playlists.first { it.id == "pl-late" } }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText(StillMusicApp.text(R.string.delete_playlist)).performClick()
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/libpl-toast-$theme.png")
    }

    @Test fun shotSortOled() = sortShot("oled")
    @Test fun shotSortLight() = sortShot("light")

    private fun sortShot(theme: String) {
        show(theme = theme)
        rule.runOnIdle { Arrange.sorting = true }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/libpl-sort-$theme.png")
    }

    @Test fun shotArrangeOled() {
        show()
        rule.runOnIdle { Arrange.on = true }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/libpl-arrange-oled.png")
    }
}
