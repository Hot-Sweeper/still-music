package app.still.music

import app.still.kit.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w412dp-h915dp-xxhdpi")
class LinkImportTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private val url = "https://open.spotify.com/playlist/37i9dQZF1DX4WYpdgoIcn6?si=123"
    private val playlistId = "imported-road"
    private val posted = CopyOnWriteArrayList<String>()
    private val looked = CopyOnWriteArrayList<String>()
    private val got = CopyOnWriteArrayList<Boolean>()
    private val retries = AtomicInteger()
    private val polls = AtomicInteger()
    @Volatile private var failure: HomeError? = null
    @Volatile private var ready = 5
    @Volatile private var finished = false
    private val context get() = StillMusicApp.instance
    private fun share(text: String = "Give this a listen\n$url") =
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)

    private fun job() = JSONObject().put("id", "job-road").put("playlistId", playlistId).put("name", "Night roads")
        .put("state", if (finished) "done" else "getting").put("total", 7).put("have", 3).put("saved", ready - 3)
        .put("skipped", if (finished) JSONArray().put(JSONObject()) else JSONArray()).put("failed", JSONArray())

    @Before fun setUp() {
        Toasts.dismiss()
        Nav.use(NavLayout.Swipe)
        Sound.useHaptics(false)
        Web.searchHook = { emptyList() }
        Home.hook = { path, method, data ->
            when {
                path == "/api/import" && method == "POST" -> {
                    val link = (data as JSONObject).getString("url")
                    got.add(data.optBoolean("get", true))
                    posted.add(link)
                    failure?.let { throw it }
                    if ("?i=" in link) JSONObject().put("job", job().put("name", "Paper Moons").put("playlistId", JSONObject.NULL))
                        .put("playlist", JSONObject.NULL)
                    else JSONObject().put("job", job()).put("rev", 9).put("playlist",
                        Fixtures.playlist().raw.put("id", playlistId).put("name", "Night roads").put("updated", 42))
                }
                path == "/api/import/look" -> {
                    looked.add((data as JSONObject).getString("text"))
                    JSONObject().put("profile", false).put("name", "").put("songs", JSONArray()).put("lists", JSONArray().put(
                        JSONObject().put("ref", "Apple Music:424242").put("url", data.getString("text")).put("kind", "album")
                            .put("source", "Apple Music").put("name", "Afterglow").put("cover", JSONObject.NULL).put("total", 7)))
                }
                path == "/api/import" && method == "GET" -> {
                    polls.incrementAndGet()
                    JSONObject().put("jobs", JSONArray().put(job()))
                }
                path == "/api/import/job-road/retry" && method == "POST" -> {
                    retries.incrementAndGet()
                    finished = false
                    JSONObject().put("job", job())
                }
                else -> JSONObject()
            }
        }
    }

    @After fun tearDown() {
        Home.hook = null
        LinkReader.hook = null
        Web.searchHook = null
        Toasts.dismiss()
    }

    private fun show(intent: Intent? = null, theme: String = "oled") {
        val lib = Fixtures.load()
        val deck = FakeDeck()
        rule.setContent {
            StillMusicUi(deck, lib, theme) {
                ui = it
                if (intent != null) ui.imports.receive(intent)
            }
        }
        settle()
    }

    private fun settle(ms: Long = 900) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun expect(text: String) {
        rule.waitUntil(5000) { shadowOf(Looper.getMainLooper()).idle(); rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        settle(500)
        rule.onNodeWithText(text).assertIsDisplayed()
    }

    private fun shot(name: String) {
        val dir = File(System.getProperty("still.shots"), "link-import").apply { mkdirs() }
        rule.onRoot().captureRoboImage(File(dir, "$name.png").path)
    }

    private fun shareToPlaylist(german: Boolean) {
        val language = if (german) "de" else "en"
        val intent = share()
        @Suppress("DEPRECATION")
        assertTrue(context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == MainActivity::class.java.name })
        show(intent)
        expect(if (german) "Playlist von Spotify" else "Spotify playlist")
        assertTrue(posted.isEmpty())
        shot("share-$language")
        rule.onNodeWithText(if (german) "Playlist importieren" else "Import playlist").performClick()
        expect(if (german) "Hole 5 von 7 Songs" else "Getting 5 of 7 songs")
        rule.runOnIdle {
            assertEquals(listOf(url), posted)
            assertNull(ui.imports.shared)
            assertEquals(Route.Playlist(playlistId), ui.stack().last())
            val playlist = ui.library.now.playlists.single { it.id == playlistId }
            assertEquals(42L, playlist.pushed)
            assertEquals(7, playlist.items.size)
        }
        shot("playlist-$language")
    }

    @Test fun shareAndOpen() = shareToPlaylist(false)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun teilenUndOeffnen() = shareToPlaylist(true)

    @Test fun playlistFromAnotherDeviceUpdatesAndRetries() {
        show(theme = "dark")
        rule.runOnIdle {
            Sync.acceptImport(ui.library, Fixtures.playlist().raw.put("id", playlistId).put("updated", 42))
            ui.open(Route.Playlist(playlistId))
        }
        expect("Getting 5 of 7 songs")
        ready = 6
        settle(4200)
        expect("Getting 6 of 7 songs")
        finished = true
        settle(4200)
        rule.onNodeWithText("Getting 6 of 7 songs").assertDoesNotExist()
        // Not a pill under Play any more: it waits in the playlist's ⋯ menu.
        rule.onNodeWithText("Retry missing songs").assertDoesNotExist()
        rule.onAllNodesWithContentDescription("More")[0].performClick()
        expect("Retry missing songs")
        rule.onNodeWithText("Retry missing songs").performClick()
        expect("Getting 6 of 7 songs")
        assertEquals(1, retries.get())
        rule.runOnIdle { ui.pop() }
        settle()
        val last = polls.get()
        settle(9000)
        assertEquals(last, polls.get())
    }

    @Test fun playlistMenuDoesNotOfferToDownloadTheSameSongsTwice() {
        show(share())
        rule.onNodeWithText("Import playlist").performClick()
        expect("Getting 5 of 7 songs")
        rule.onAllNodesWithContentDescription("More")[0].performClick()
        expect("Delete playlist")
        rule.onNodeWithText("Get 2 songs").assertDoesNotExist()
    }

    @Test fun shareFailureIsVisibleAboveTheSheetAndAllowsRetry() {
        show(theme = "light")
        failure = HomeError(403, "This playlist is private.")
        rule.runOnIdle { ui.imports.receive(share()) }
        expect("Spotify playlist")
        rule.onNodeWithText("Import playlist").performClick()
        expect("This playlist is private.")
        failure = HomeError(0, "connection refused")
        rule.onNodeWithText("Import playlist").performClick()
        expect(context.getString(R.string.mirror_away))
        assertEquals(2, posted.size)
        assertEquals(Route.Home, ui.stack().last())
    }

    @Test @Config(qualifiers = "de-w915dp-h412dp-xhdpi")
    fun aSecondTapInTheSameFrameDoesNotSubmitTwice() {
        val cr = context.contentResolver
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val old = Settings.Global.getFloat(cr, scale, 1f)
        try {
            Settings.Global.putFloat(cr, scale, 0f)
            show(share(), theme = "light")
            rule.onNodeWithText("Playlist importieren").assertIsDisplayed()
            rule.runOnIdle {
                val link = checkNotNull(ui.imports.shared)
                ui.imports.start(link)
                ui.imports.start(link)
            }
            expect("Hole 5 von 7 Songs")
            assertEquals(listOf(url), posted)
        } finally {
            Settings.Global.putFloat(cr, scale, old)
        }
    }

    @Test fun withoutAHomeAShareIsReadHereAndNothingIsSent() {
        LinkReader.hook = { address, _ -> if ("/embed/playlist/" in address) embedPage("Night roads", listOf("One" to "Ada", "Two" to "Bo")) else throw ReadError(ReadError.Why.Away, "busy", 400) }
        show()
        rule.runOnIdle {
            Sync.leave()
            ui.imports.receive(share())
        }
        expect("Night roads")
        rule.onNodeWithText("Import playlist").assertDoesNotExist()
        assertEquals(Route.Bring, ui.stack().last())
        rule.onNodeWithText("Bring 1 playlist over").performClick()
        expect("1 playlist is here")
        rule.runOnIdle {
            val made = ui.library.now.playlists.single { "Spotify:37i9dQZF1DX4WYpdgoIcn6" in it.importedFrom }
            assertEquals(listOf("One", "Two"), made.items.map { it.title })
        }
        assertTrue(posted.isEmpty())
        assertTrue(looked.isEmpty())
    }

    @Test fun unsupportedShareDoesNotStartAnImport() {
        show(share("https://spotify.link/example"))
        expect(context.getString(R.string.link_short))
        assertNull(ui.imports.shared)
        assertTrue(posted.isEmpty())
    }

    @Test fun libraryReadsOnlyAMusicLinkAndOffersItsList() {
        Nav.use(NavLayout.ThreeTabs)
        val album = "https://music.apple.com/de/album/afterglow/424242"
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("album", album))
        show()
        rule.runOnIdle {
            ui.stack(Page.Search).add(Route.AllSongs)
            ui.select(Page.Library)
        }
        settle()
        // The Library has one +: it offers a new playlist or music from elsewhere.
        rule.onNodeWithContentDescription("Add playlists or songs").performClick()
        settle()
        rule.onNodeWithText("New playlist").assertIsDisplayed()
        rule.onNodeWithText("Bring your music over").performClick()
        expect("Afterglow")
        assertEquals("", ui.query)
        assertEquals(Page.Library, ui.page)
        assertEquals(Route.Bring, ui.stack().last())
        assertEquals(listOf(album), looked)
        rule.onNodeWithText("Bring 1 playlist over").performClick()
        expect("1 playlist is here")
        assertEquals(listOf(album), posted)
        assertEquals(listOf(true), got)
        rule.runOnIdle { assertTrue(ui.library.now.playlists.any { it.id == playlistId }) }
    }

    @Test fun unrelatedClipLeavesTheFieldEmptyAndAPasteCanImportOneSong() {
        val song = "https://music.apple.com/us/album/paper-moons/1234?i=5678"
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("note", "keep this private"))
        show()
        rule.runOnIdle { ui.select(Page.Library) }
        settle()
        // The Library has one +: it offers a new playlist or music from elsewhere.
        rule.onNodeWithContentDescription("Add playlists or songs").performClick()
        settle()
        rule.onNodeWithText("New playlist").assertIsDisplayed()
        rule.onNodeWithText("Bring your music over").performClick()
        settle()
        assertEquals("", ui.bring.field)
        assertTrue(looked.isEmpty())
        rule.onNodeWithText("Paste your Spotify profile link").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput(song)
        expect("Apple Music song")
        rule.onNodeWithText("Get song").assertIsDisplayed()
        assertEquals("", ui.bring.field)
        rule.onNodeWithText("Get song").performClick()
        expect("Getting “Paper Moons”.")
        assertEquals(listOf(song), posted)
        assertTrue(looked.isEmpty())
        assertEquals(Route.Bring, ui.stack().last())
    }

    @Test fun ordinarySearchRecognizesALinkWithoutCallingSongSearch() {
        val found = CopyOnWriteArrayList<String>()
        Web.searchHook = { found.add(it); emptyList() }
        show()
        rule.runOnIdle { ui.openSearch() }
        settle()
        rule.onNode(hasSetTextAction()).performTextInput(url)
        expect("Spotify playlist")
        rule.onNodeWithText("Import playlist").performClick()
        expect("Getting 5 of 7 songs")
        assertEquals(listOf(url), posted)
        assertTrue(found.isEmpty())
    }

    @Test fun theKeyboardImportsALinkTypedIntoSearch() {
        show()
        rule.runOnIdle { ui.openSearch() }
        settle()
        rule.onNode(hasSetTextAction()).performTextInput(url)
        expect("Spotify playlist")
        rule.onNode(hasSetTextAction()).performImeAction()
        expect("Getting 5 of 7 songs")
        assertEquals(listOf(url), posted)
    }
}
