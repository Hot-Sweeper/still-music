package app.still.music

import app.still.kit.*
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile.Type
import app.still.music.ui.GemPlay
import app.still.music.ui.Route
import app.still.music.ui.SoundSheet
import app.still.music.ui.ToastLook
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One song sheet, reached from Now Playing, lists and search. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PlayerMenuTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots")
    private val dp get() = rule.density.density
    private val song = "night-drive"

    @Before fun setUp() {
        lib = Fixtures.load()
        Toasts.dismiss()
        Recommendations.configure(on = false)
        Profile.forget()
        Recommendations.configure(on = true)
        deck.currentId = song
        deck.playing = true
        deck.from = "Road trip"
        deck.durationMs = 214_000
        deck.position = 74_000
        deck.upNext = listOf("satellites", "paper-moons").mapIndexed { i, id -> QueueEntry(id, i + 1, i == 0) }
        hear(true)
    }

    @After fun tearDown() {
        // Robolectric drops the main looper's queue between tests, so a toast's hide timer never fires: take it down here.
        Toasts.dismiss()
        Recommendations.configure(on = false)
        SoundSheet.song = null
        hear(false)
    }

    /** Radio is offered once some device has heard the song: made up vectors, or none. */
    private fun hear(on: Boolean) {
        Listening.prepare(lib.now.tracks.mapIndexed { i, t ->
            if (!on) t else {
                val v = Listening.pack(FloatArray(8) { k -> if (k == i % 8) 1f else 0.2f })
                Track(JSONObject(t.raw.toString()).put("clap", v).put("eg", v))
            }
        })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun show(theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.waitForIdle()
    }

    private fun settle() { rule.mainClock.advanceTimeBy(700); rule.waitForIdle() }
    private fun open() { rule.onNodeWithContentDescription("More").performClick(); settle() }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle() }
    private fun said(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    private fun tile(say: String): SemanticsNodeInteraction = rule.onNodeWithContentDescription(say)
    private fun bounds(say: String): Rect = tile(say).fetchSemanticsNode().boundsInRoot
    private fun tap(say: String) { tile(say).performClick(); settle() }
    private val tiles = listOf("Add to playlist", "Start radio", "Song settings", "Less like this")

    @Test fun onlyNowPlayingHasAGemAboveTheFourTiles() {
        show(); open()
        // Go to album: added in December 2026, under the artists.
        for (word in listOf("Playlist", "Radio", "Song settings", "Less like this", "Go to album", "Archive", "Delete song")) assertTrue("$word missing", said(word))
        for (gone in listOf("Play next", "Add to queue", "Lyrics", "Go to artist", "Start radio", "Similar songs", "Sound settings",
            "Add to Liked songs", "Remove from Liked songs", "Add to playlist")) assertTrue("$gone still there", !said(gone))
        val all = tiles.map(::bounds)
        for (r in all) { assertEquals("as wide", all[0].width, r.width, 1.5f); assertEquals("in one row", all[0].top, r.top, 0.5f); assertEquals("as tall", all[0].height, r.height, 0.5f) }
        assertEquals("in this order", all.map { it.left }.sorted(), all.map { it.left })
        assertTrue("Archive under the tiles", rule.onNodeWithText("Archive").fetchSemanticsNode().boundsInRoot.top > all[0].bottom)
        val g = bounds("Remove from Liked songs")
        assertEquals(48 * dp, g.width, 1f); assertEquals(48 * dp, g.height, 1f)
    }

    @Test fun lessIsAvailableWithLearningOffAndRadioDependsOnAnalysis() {
        Recommendations.configure(on = false)
        show(); open()
        assertTrue(said("Less like this"))
        val four = tiles.map(::bounds)
        for (r in four) assertEquals(four[0].width, r.width, 1.5f)
        back()
        rule.runOnUiThread { hear(false) }; settle()
        open()
        assertTrue(!said("Radio"))
        assertEquals(bounds("Add to playlist").width, bounds("Song settings").width, 1.5f)
    }

    private fun row(t: Track, theme: String = "oled") {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.runOnIdle { ui.menu = t }
        settle()
    }

    @Test fun learningActionStaysAboveNowPlaying() {
        Recommendations.configure(on = false)
        show("dark"); open()
        tap("Less like this")
        assertTrue(!Recommendations.enabled)
        shot("less-learning-dark")
        rule.onNodeWithText("Turn on").performClick()
        settle()
        assertTrue(Recommendations.enabled)
        assertTrue(Profile.blocked(song))
    }

    @Test @Config(qualifiers = "de-w360dp-h780dp-xxhdpi")
    fun germanLearningOff() {
        Recommendations.configure(on = false)
        row(lib.now.byId.getValue(song), "light")
        rule.onNodeWithText("Weniger davon").performClick(); settle()
        rule.onNodeWithText("Dafür muss Still deinen Geschmack kennenlernen.").assertExists()
        shot("less-learning-de-light")
        rule.onNodeWithText("Einschalten").performClick(); settle()
        assertTrue(Profile.blocked(song))
    }

    @Test fun editDetailsOnlyForAnUploadedFile() {
        val own = lib.now.byId.getValue(song)
        row(Track(JSONObject(own.raw.toString()).put("sid", "source-id")))
        assertTrue(!said("Edit details"))
        rule.runOnIdle { ui.openPlayerMenu(Track(JSONObject(own.raw.toString()).put("yt", "legacy"))) }
        settle()
        assertTrue(!said("Edit details"))
        rule.runOnIdle { ui.menu = own }
        settle()
        rule.onNodeWithText("Edit details").performClick()
        settle()
        rule.onNode(hasSetTextAction() and hasContentDescription("Artist")).performTextReplacement("New artist")
        rule.onNodeWithText("Save").performClick()
        settle()
        assertEquals("New artist", lib.now.byId.getValue(song).artist)
        assertEquals("New artist", lib.detailLog().getJSONObject(song).getString("artist"))
    }

    @Test fun holdInPlaylistPickerOpensMenuWithoutAdding() {
        val before = lib.now.playlists.first().raw.toString()
        row(lib.now.byId.getValue(song))
        tap("Add to playlist")
        rule.onAllNodes(hasText("Road trip")).onLast().performTouchInput { longClick() }
        settle()
        assertEquals(Fixtures.playlistId, ui.playlistMenu?.id)
        assertTrue(said("Delete playlist"))
        assertEquals(before, lib.now.playlists.first().raw.toString())
    }

    @Test fun nameNewPlaylistFromSongAndOpenIt() {
        row(lib.now.byId.getValue(song))
        tap("Add to playlist")
        rule.onNodeWithText("New playlist").performClick(); settle()
        rule.onNode(hasSetTextAction()).performTextReplacement("  Late trains  ")
        rule.onNodeWithText("Create").performClick(); settle()
        val made = lib.now.playlists.last()
        assertEquals("Late trains", made.name)
        assertEquals(song, made.items.single().trackId)
        assertEquals(Route.Playlist(made.id), ui.stack().last())
    }

    /** the "Added to Road trip" toast is a way there: a tap on it opens the playlist, Undo still only undoes. */
    @Test fun tappingTheAddedToastOpensThePlaylist() {
        val road = lib.now.playlists.first { it.id == Fixtures.playlistId }
        val other = lib.now.tracks.first { t -> road.items.none { it.trackId == t.id } }
        row(other)
        fun add() {
            rule.runOnIdle { ui.menu = other }; settle()
            tap("Add to playlist")
            rule.onAllNodes(hasText("Road trip")).onLast().performClick(); settle()
            assertEquals("Added to Road trip", Toasts.shown?.text)
        }
        add()
        // Undo is a button of its own: it takes the song out and goes nowhere.
        rule.onNodeWithText("Undo").performClick(); settle()
        assertTrue(lib.now.playlists.first { it.id == Fixtures.playlistId }.items.none { it.trackId == other.id })
        assertTrue(ui.stack().last() != Route.Playlist(Fixtures.playlistId))
        add()
        rule.onNodeWithTag(ToastLook.TAG).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.3f, height / 2f)) }
        settle()
        assertEquals(Route.Playlist(Fixtures.playlistId), ui.stack().last())
        assertNull(Toasts.shown)
        assertTrue(lib.now.playlists.first { it.id == Fixtures.playlistId }.items.any { it.trackId == other.id })
    }

    @Test fun theGemLikesAndTheSheetStays() {
        row(Fixtures.t(song))
        rule.onNodeWithText("Liked").performClick(); settle()
        assertTrue(!lib.isLiked(song))
        assertEquals(song, ui.menu?.id)
        rule.onNodeWithText("Like").performClick(); settle()
        assertTrue(lib.isLiked(song))
        assertEquals(song, lib.now.likedTracks().first().id)
        assertEquals(listOf(Type.Unlike, Type.Like), Profile.core.events().filter { it.id == song }.map { it.type })
    }

    @Test fun addToPlaylistOpensInTheSameSheetWithAWayBack() {
        show(); open()
        tap("Add to playlist")
        assertTrue(said("New playlist") && said("Road trip") && !said("Delete song"))
        tap("Back")
        assertTrue(said("Delete song") && !said("New playlist"))
        // The system's back gesture too, one step at a time.
        tap("Add to playlist")
        back()
        assertEquals(song, ui.menu?.id)
        assertTrue(said("Delete song"))
        back()
        assertNull(ui.menu)
    }

    @Test fun radioStartsFromThisSong() {
        show(); open()
        tile("Start radio").performClick()
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); deck.calls.any { it.startsWith("play:$song") } }
        assertNull(ui.menu)
    }

    @Test fun songSettingsOpensTheSongsSound() {
        show(); open()
        tap("Song settings")
        assertNull(ui.menu)
        assertEquals(song, SoundSheet.song)
    }

    @Test fun archiveFromPlayerOffersUndoAndView() {
        show()
        open()
        rule.onNodeWithText("Archive").performClick()
        settle()
        assertTrue(lib.now.isArchived(song))
        rule.onNodeWithText("Undo").performClick()
        settle()
        assertTrue(!lib.now.isArchived(song))
        open()
        rule.onNodeWithText("Archive").performClick()
        settle()
        shot("player-archive-toast-oled")
        rule.onNodeWithText("View").performTouchInput { click() }
        settle()
        assertEquals(Route.Archived, ui.stack().last())
        assertTrue(lib.now.isArchived(song))
        assertNull(Toasts.shown)
    }

    @Test fun deleteSongKeepsItsUndo() {
        show(); open()
        rule.onNodeWithText("Delete song").performClick(); settle()
        assertNull(ui.menu)
        assertTrue(song !in lib.now.byId)
        assertEquals(StillMusicApp.text(R.string.undo), Toasts.shown?.action)
        rule.runOnUiThread { Toasts.act() }; settle()
        assertTrue(song in lib.now.byId)
    }

    @Test fun libraryRowTilesAndBack() {
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle { ui.push(Route.AllSongs) }
        settle()
        rule.onNode(hasContentDescription("More") and hasAnyAncestor(hasText("Glass Garden"))).performClick()
        settle()
        for (word in listOf("Play next", "Queue", "Playlist", "Liked", "The Quiet Hours", "Less like this", "Archive", "Delete song")) assertTrue("$word missing", said(word))
        for (word in listOf("Go to album", "Sound settings", "Start radio", "Similar songs", "Save to your library")) assertTrue(word, !said(word))
        val actions = listOf("Play next", "Add to queue", "Add to playlist", "Remove from Liked songs").map {
            rule.onNode(hasContentDescription(it) and hasAnyAncestor(hasTestTag("playerMenuTiles"))).fetchSemanticsNode().boundsInRoot
        }
        for (r in actions) assertEquals(actions.first().top, r.top, 1f)
        shot("song-menu-library-oled")
        tap("Add to playlist")
        rule.onNode(hasText("Add to playlist") and hasContentDescription("Back")).performClick()
        settle()
        assertTrue(said("Delete song"))
        tap("Play next")
        assertTrue("playNext:glass-garden" in deck.calls)
    }

    @Test @Config(qualifiers = "de-w360dp-h780dp-xxhdpi")
    fun germanRow() {
        row(Fixtures.t(song))
        shot("song-menu-de-narrow")
        rule.onNodeWithText("Archivieren").performClick()
        settle()
        shot("song-archive-toast-de-narrow")
        assertTrue(said("Ansehen") && said("Rückgängig"))
    }

    @Test fun webSongFillsItsOwnRowAndUndoLeavesTheOtherCopy() {
        val x = Fixtures.found()[1]
        val preview = Previews.track(Previews.idOf(x))!!
        val kept = Track(JSONObject(preview.raw.toString()).put("id", "kept").put("artist", "Updated credit"))
        val finish = java.util.concurrent.CountDownLatch(1)
        Web.keepHook = { request ->
            check(request == x && finish.await(10, java.util.concurrent.TimeUnit.SECONDS))
            kept
        }
        fun road() = lib.now.playlists.first { it.id == Fixtures.playlistId }
        val count = road().items.size
        try {
            Web.searchHook = { listOf(x) }
            Web.warmHook = {}
            rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
            rule.runOnIdle { ui.openSearch() }
            settle()
            rule.onNode(hasSetTextAction()).performTextInput("nightfall")
            settle()
            rule.waitUntil(5000) { said(x.title) }
            rule.onNodeWithText(x.title).performTouchInput { longClick() }
            settle()
            for (word in listOf("Play next", "Queue", "Playlist", "Like", "Save to your library", "Less like this")) assertTrue(word, said(word))
            for (word in listOf("Archive", "Delete song", "Go to artist")) assertTrue(word, !said(word))
            shot("song-menu-web-oled")
            tap("Add to playlist")
            rule.onAllNodes(hasText("Road trip")).onLast().performClick(); settle()
            assertEquals(count + 1, road().items.size)
            assertNull(road().items.last().trackId)
            assertNull(lib.now.resolve(road()).last().track)
            assertEquals("Undo", Toasts.shown?.action)
            rule.runOnIdle {
                lib.addToPlaylist(road().id, preview)
                lib.movePlaylistSong(road(), count, 0)
                lib.edit { it.copy(tracks = it.tracks + kept) }
            }
            finish.countDown()
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); !Web.getting.containsKey(preview.id) }
            assertEquals("kept", lib.now.resolve(road()).first().track?.id)
            assertEquals("kept", road().items.last().trackId)
            rule.runOnIdle { Toasts.act() }
            assertEquals(count + 1, road().items.size)
            assertEquals(song, road().items.first().trackId)
            assertEquals("kept", road().items.last().trackId)
        } finally {
            finish.countDown()
            Web.keepHook = null
            Web.searchHook = null
            Web.warmHook = null
        }
    }

    @Test fun webActionRetriesTheOnlySourceAfterAnEarlierConnectionFailure() {
        Home.failed(java.net.ConnectException())
        try { webAction("now playing", from = MusicFrom.HomeThenPhone) } finally { Home.reached() }
    }

    @Test fun webActionSheetLikesAtTheTap() = webAction("menu")
    @Test fun webActionPlayerLikesAtTheTap() = webAction("now playing")
    @Test fun webActionSaveReportsProgressAndLikes() = webAction("save")
    @Test fun webActionWithdrawLikeWhileSaving() = webAction("now playing", withdraw = true)
    @Test fun webActionSheetRefusalIsVisible() = webAction("menu", refuse = true)
    @Test fun webActionRefusalSettlesTheGemAndExplainsWhy() = webAction("now playing", refuse = true)

    /** The plain toast can have text in semantics even when the player fades its layer to zero. */
    private fun visibleToast() {
        val words = rule.onNodeWithText(Toasts.shown!!.text).fetchSemanticsNode().boundsInRoot
        if (ui.menu != null) assertTrue("toast above the sheet", words.bottom < bounds("Play next").top)
        val pixels = rule.onRoot().captureToImage().toPixelMap()
        var ink = 0
        for (x in words.left.toInt() until (words.left + 100 * dp).toInt()) {
            for (y in words.top.toInt() until words.bottom.toInt()) {
                val c = pixels[x, y]
                if (minOf(c.red, c.green, c.blue) > 0.8f) ink++
            }
        }
        assertTrue("toast text must be visible over the player or sheet, got $ink bright pixels", ink > 50)
    }

    /** Hold the actual /get response back until the visible controls and Liked songs have reacted. */
    private fun webAction(where: String, refuse: Boolean = false, withdraw: Boolean = false, from: MusicFrom = MusicFrom.Home) {
        Sources.use(from)
        val x = Fixtures.found()[1]
        val id = Previews.idOf(x)
        val preview = Previews.track(id)!!
        val kept = "saved-nightfall"
        val release = java.util.concurrent.CountDownLatch(1)
        val gets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        val played = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        GemPlay.onPlay = { song, place, on -> if (song == id && place == where) played += on }
        Home.hook = { route, method, data ->
            when {
                route == "/api/web/get" -> {
                    gets += "$method " + (data as JSONObject).getJSONObject("song").getString("id")
                    release.await(15, java.util.concurrent.TimeUnit.SECONDS)
                    if (refuse) throw HomeError(404, "No source can save songs")
                    JSONObject().put("track", JSONObject(preview.raw.toString()).put("id", kept))
                }
                route == "/api/changes" -> {
                    sent += (data as JSONObject).getJSONObject("likes")
                    JSONObject()
                }
                route.startsWith("/api/library?") -> JSONObject().put("rev", 19)
                else -> JSONObject()
            }
        }
        try {
            deck.currentId = id
            show()
            when (where) {
                "menu" -> {
                    rule.runOnIdle { ui.menu = preview }
                    settle()
                    rule.onNodeWithText("Like").performClick()
                }
                "save" -> { open(); tile("Save to your library").performClick() }
                else -> {
                    // Now Playing has Add to library in the gem's place for a song only listened to; a double tap
                    // on the cover likes it, and the gem is there at once, filled, while the song is saved.
                    rule.onNodeWithTag("addToLibrary").assertExists()
                    tile("Add to Liked songs").assertDoesNotExist()
                    rule.onNodeWithTag("big:$id", useUnmergedTree = true).performTouchInput { doubleClick() }
                }
            }
            settle()
            rule.waitUntil(5000) { gets.isNotEmpty() }
            assertEquals(listOf("POST " + x.id), gets.toList())
            if (where == "save") assertTrue("Saving toast", Toasts.shown?.text?.contains("Saving") == true)
            else assertEquals(listOf(true), played.toList())
            assertTrue(lib.isLiked(id))
            assertEquals(id, lib.now.likedTracks().first().id)
            assertTrue(!lib.likeLog().has(id))
            if (where == "menu") assertTrue(said("Liked"))
            else tile("Remove from Liked songs").assertExists()
            // No words about the save under the title any more (the toast or the gem says it).
            if (where != "menu") assertTrue(rule.onAllNodes(hasText("Saving to your library", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            if (where == "now playing") rule.onNodeWithTag("addToLibrary").assertDoesNotExist()
            if (where == "menu") shot("preview-like-pending")
            if (where == "save") { shot("preview-saving"); visibleToast() }
            if (withdraw) {
                tap("Remove from Liked songs")
                assertTrue(!lib.isLiked(id))
                assertEquals(listOf(true, false), played.toList())
            }
            release.countDown()
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); id !in Web.getting && !Sync.busy }
            settle()
            val actions = Profile.core.events().filter { it.type == Type.Like || it.type == Type.Unlike }
            assertEquals(if (withdraw || refuse) emptyList() else listOf(kept to Type.Like), actions.map { it.id to it.type })
            if (withdraw) {
                assertEquals(kept, Previews.idOf(x))
                assertTrue(!lib.isLiked(kept) && !lib.isLiked(id))
                assertTrue(sent.none { it.has(kept) || it.has(id) })
                tile("Add to Liked songs").assertExists()
            } else if (refuse) {
                shot(if (where == "menu") "preview-refused-menu" else "preview-refused-player")
                visibleToast()
                assertTrue(!lib.isLiked(id) && lib.now.likedTracks().none { it.id == id })
                assertTrue(Toasts.shown?.text?.contains("No source can save songs") == true)
                assertEquals(listOf(true, false), played.toList())
                if (where == "menu") assertTrue(said("Like"))
                // Not saved after all: Add to library again in Now Playing.
                else rule.onNodeWithTag("addToLibrary").assertExists()
            } else {
                assertEquals(kept, Previews.idOf(x))
                assertEquals(listOf(kept), lib.now.likedTracks().map { it.id }.filter { it == kept || it == id })
                assertTrue(sent.any { it.optJSONObject(kept)?.optBoolean("on") == true })
                assertTrue(sent.none { it.has(id) })
                if (where == "menu") assertEquals(kept, ui.menu?.id)
                else tile("Remove from Liked songs").assertExists()
                if (where == "save") assertTrue(Toasts.shown?.text?.contains("in your library") == true)
                else assertEquals(listOf(true), played.toList())
                if (where == "now playing") {
                    tap("Remove from Liked songs")
                    assertTrue(!lib.isLiked(kept))
                    assertEquals(Type.Unlike, Profile.core.events().last { it.id == kept }.type)
                    assertEquals(listOf(true, false), played.toList())
                    assertEquals(1, gets.size)
                }
            }
        } finally {
            release.countDown()
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); id !in Web.getting && !Sync.busy }
            GemPlay.onPlay = null
            Home.hook = null
        }
    }

    @Test fun likeOnAPreviewKeepsTheSheetOpenOnTheSavedSong() {
        val x = Fixtures.found()[2]
        val preview = Previews.track(Previews.idOf(x))!!
        val kept = Fixtures.t("paper-moons")
        Web.keepHook = { kept }
        // The mini player behind the sheet has a gem of its own beside the star.
        ShuffleMemory.useButton(false)
        try {
            row(preview)
            tap("Add to Liked songs")
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); ui.menu?.id == kept.id }
            assertTrue(lib.isLiked(kept.id))
            tap("Remove from Liked songs")
            assertTrue(!lib.isLiked(kept.id))
            assertEquals(kept, ui.menu)
        } finally {
            Web.keepHook = null
            ShuffleMemory.useButton(true)
        }
    }

    @Test fun failedSaveLeavesARetryableMissingSong() {
        val x = Fixtures.found()[3]
        val preview = Previews.track(Previews.idOf(x))!!
        Web.keepHook = { null }
        try {
            row(preview)
            tap("Add to playlist")
            rule.onNodeWithText("New playlist").performClick(); settle()
            rule.onNodeWithText("Create").performClick(); settle()
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); !Web.getting.containsKey(preview.id) }
            assertTrue(lib.now.missing.any { it.title == x.title && it.trackId == null })
            assertEquals("Undo", Toasts.shown?.action)
            rule.runOnIdle { Toasts.act() }
            assertTrue(lib.now.missing.none { it.title == x.title })
        } finally {
            Web.keepHook = null
        }
    }

    @Test fun undoNewWebPlaylistBeforeSaveFinishes() {
        val x = Fixtures.found()[2]
        val preview = Previews.track(Previews.idOf(x))!!
        val finish = java.util.concurrent.CountDownLatch(1)
        val before = lib.now.playlists.map { it.id }
        Web.keepHook = {
            finish.await(10, java.util.concurrent.TimeUnit.SECONDS)
            Fixtures.t(song)
        }
        try {
            row(preview)
            tap("Add to playlist")
            rule.onNodeWithText("New playlist").performClick(); settle()
            rule.onNodeWithText("Create").performClick(); settle()
            assertEquals(before.size + 1, lib.now.playlists.size)
            rule.runOnIdle { Toasts.act() }
            finish.countDown()
            rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); !Web.getting.containsKey(preview.id) }
            assertEquals(before, lib.now.playlists.map { it.id })
        } finally {
            finish.countDown()
            Web.keepHook = null
        }
    }

    /* -------------------------------------------------------------- pictures */

    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/$name.png")
    private fun pictures(name: String, theme: String) {
        show(theme); open()
        shot("player-menu-$name")
    }

    @Test fun shotOled() = pictures("oled", "oled")
    @Test fun shotDark() = pictures("dark", "dark")
    @Test fun shotLight() = pictures("light", "light")

    @Test @Config(qualifiers = "de-w360dp-h780dp-xxhdpi")
    fun shotGermanNarrow() {
        show(); rule.runOnUiThread { ui.openPlayerMenu(lib.now.byId.getValue(song)) }; settle()
        shot("player-menu-de-narrow")
    }

    @Test fun shotPlaylist() {
        show(); open(); tap("Add to playlist")
        shot("player-menu-playlist")
    }
}
