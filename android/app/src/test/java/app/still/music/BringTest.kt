package app.still.music

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Bring
import app.still.music.ui.BringMark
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

/** Bring your music over, from the pasted profile to the playlists, with a home and without. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w412dp-h915dp-xxhdpi")
class BringTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private val profile = "https://open.spotify.com/user/me?si=1"
    private val sent = CopyOnWriteArrayList<JSONObject>()
    private var lookFails: HomeError? = null
    private val lists = listOf(
        profileList("list000000000000000001", "Late night drives", "me", 48),
        profileList("list000000000000000002", "Songs for the very long way home through the rain", "me", 1),
        profileList("list000000000000000003", "Broken", "me", 9),
        profileList("list000000000000000004", "Kitchen", "other", 120),
    )

    @Before fun setUp() {
        Toasts.dismiss()
        Nav.use(NavLayout.Swipe)
        Sound.useHaptics(false)
        Web.searchHook = { emptyList() }
        LinkReader.forget(); LinkReader.patience = 1
        LinkReader.hook = { url, _ ->
            when {
                "/users/me/" in url -> JSONObject().put("items", JSONArray(lists)).put("next", JSONObject.NULL).toString()
                "/embed/playlist/list000000000000000003" in url -> "<html></html>"
                "/embed/playlist/list" in url -> embedPage("Read name", listOf(Fixtures.songs[0].title to Fixtures.songs[0].artist, "Not here" to "Nobody"))
                "/embed/" in url -> embedPage("Any", emptyList())
                "/metadata/4/track/" in url -> JSONObject().put("name", Fixtures.songs[1].title).put("artist", JSONArray().put(JSONObject().put("name", Fixtures.songs[1].artist))).toString()
                else -> throw ReadError(ReadError.Why.Away, "no", 400)
            }
        }
        Home.hook = { path, method, data ->
            when {
                path == "/api/import/look" -> {
                    lookFails?.let { throw it }
                    JSONObject().put("profile", true).put("name", "Robin Lake").put("songs", JSONArray()).put("lists", JSONArray(lists.map {
                        val id = it.getString("id")
                        JSONObject().put("ref", "Spotify:$id").put("url", "https://open.spotify.com/playlist/$id").put("kind", "playlist").put("source", "Spotify")
                            .put("name", it.getString("name")).put("cover", JSONObject.NULL).put("total", it.getJSONObject("tracks").getInt("total"))
                            .apply { if (it.getJSONObject("owner").getString("id") != "me") put("by", "Someone Else") }
                    }))
                }
                path == "/api/import" && method == "POST" -> {
                    sent += data as JSONObject
                    val id = data.optString("url").substringAfterLast('/').ifEmpty { "liked" }
                    if (id.endsWith("3")) throw HomeError(422, """{"error":"gone"}""")
                    JSONObject().put("job", JSONObject().put("id", "j")).put("playlist", Fixtures.playlist().raw.put("id", "home-$id").put("name", data.optString("name", "Brought"))
                        .put("updated", 42).put("imports", JSONArray().put(JSONObject().put("ref", "Spotify:$id"))))
                }
                path == "/api/import" -> JSONObject().put("jobs", JSONArray())
                else -> JSONObject()
            }
        }
    }

    @After fun tearDown() {
        Home.hook = null; LinkReader.hook = null; LinkReader.patience = 400; LinkReader.forget()
        Web.searchHook = null
        Toasts.dismiss()
    }

    private fun show(theme: String = "oled", home: Boolean = true, text: String? = null) {
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(FakeDeck(), lib, theme) { ui = it } }
        settle()
        rule.runOnIdle {
            // Leaving takes home's songs along; here they are this phone's own.
            if (!home) { val songs = lib.now; Sync.leave(); lib.set(songs) }
            ui.bring.open(text)
        }
        settle()
    }

    private fun settle(ms: Long = 900) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }
    private fun until(done: () -> Boolean) { rule.waitUntil(8000) { shadowOf(Looper.getMainLooper()).idle(); done() }; settle() }
    private fun str(id: Int, vararg a: Any) = StillMusicApp.instance.getString(id, *a)
    private fun ref(n: Int) = "Spotify:list%018d".format(n)

    private fun shot(name: String) {
        val dir = File(System.getProperty("still.shots"), "bring").apply { mkdirs() }
        rule.onRoot().captureRoboImage(File(dir, "$name.png").path)
    }

    @Test fun aProfileBecomesPlaylistsAtHome() {
        show()
        rule.onNodeWithText(str(R.string.bring_howLists)).assertIsDisplayed()
        shot("start")
        rule.onNode(hasSetTextAction()).performTextInput(profile)
        until { ui.bring.found }
        assertEquals("", ui.bring.field)
        assertEquals(listOf(ref(1), ref(2), ref(3)), ui.bring.picks)
        shot("lists")
        // The whole tile is the control.
        rule.onNodeWithText("Late night drives").assertIsOn().performClick().assertIsOff()
        rule.onNodeWithText("Late night drives").performClick().assertIsOn()
        rule.onNodeWithText(str(R.string.bring_none)).performClick()
        assertTrue(ui.bring.picks.isEmpty())
        rule.onNodeWithText(str(R.string.bring_all)).performClick()
        rule.onNodeWithText(str(R.string.bring_get)).performClick()
        rule.onNodeWithText("Bring 3 playlists over").performClick()
        until { !ui.bring.running }
        assertEquals(3, sent.size)
        assertTrue(sent.none { it.getBoolean("get") })
        assertTrue(ui.library.now.playlists.any { it.id == "home-list000000000000000001" })
        // What did not come stays picked, for one more try.
        assertEquals(listOf(ref(3)), ui.bring.picks)
        rule.onNodeWithText("Try 1 again").assertIsDisplayed()
        shot("failed")
        rule.runOnIdle { ui.bring.pick(listOf(ref(3)), false) }
        settle()
        rule.onNodeWithText("2 playlists are here").assertIsDisplayed()
        shot("done")
        rule.onNodeWithText("Late night drives").performClick()
        settle()
        assertEquals(Route.Playlist("home-list000000000000000001"), ui.stack().last())
        rule.runOnIdle { ui.pop() }
        settle()
        assertEquals(Route.Bring, ui.stack().last())
        rule.runOnIdle { ui.bring.open() }
        settle()
        shot("again")
        rule.onAllNodesWithText(str(R.string.bring_here))[0].assertIsDisplayed()
        assertTrue(ui.bring.picks.isEmpty())
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun ohneZuhauseKommtAllesAufsHandy() {
        show("dark", home = false, text = profile)
        until { ui.bring.found }
        shot("handy-de")
        rule.onNodeWithTag("bringGo").performClick()
        until { !ui.bring.running }
        assertTrue(sent.isEmpty())
        assertEquals(BringMark.State.Here, ui.bring.marks[ref(1)]?.state)
        val made = ui.library.now.playlists.single { ref(1) in it.importedFrom }
        assertEquals("Read name", made.name)
        assertEquals(listOf(Fixtures.songs[0].title, "Not here"), made.items.map { it.title })
        assertEquals(listOf(ref(3)), ui.bring.picks)
        shot("handy-fertig-de")
    }

    @Test fun aHomeFromBeforeStillTakesTheLinks() {
        lookFails = HomeError(404, "not found")
        show(text = profile)
        until { ui.bring.found }
        rule.runOnIdle { ui.bring.go() }
        until { !ui.bring.running }
        assertEquals(3, sent.size)
        assertEquals(setOf("https://open.spotify.com/playlist/list000000000000000001", "https://open.spotify.com/playlist/list000000000000000002", "https://open.spotify.com/playlist/list000000000000000003"), sent.map { it.getString("url") }.toSet())
    }

    @Test fun copiedSongsBecomeLikedOnSpotify() {
        val paste = (1..3).joinToString("\n") { "https://open.spotify.com/track/s%021d".format(it) }
        show("light", home = false, text = paste)
        until { ui.bring.found }
        assertEquals(listOf(Bring.SONGS), ui.bring.picks)
        rule.onNodeWithText("Liked on Spotify").assertIsOn()
        shot("liked-light")
        rule.runOnIdle { ui.bring.go() }
        until { !ui.bring.running }
        val made = ui.library.now.playlists.single { it.name == "Liked on Spotify" }
        assertEquals(1, made.items.size) // three copies of one song
        assertTrue(Fixtures.songs[1].id in ui.library.now.likes)
        shot("liked-done-light")
    }

    @Test fun whatWentWrongIsSaid() {
        show()
        rule.runOnIdle { ui.bring.look("hello") }
        settle()
        rule.onNodeWithText(str(R.string.bring_noLink)).assertIsDisplayed()
        rule.runOnIdle { ui.bring.look("https://spotify.link/abc") }
        settle()
        rule.onNodeWithText(str(R.string.bring_short)).assertIsDisplayed()
        lookFails = HomeError(422, """{"error":"x","code":"no-profile"}""")
        rule.runOnIdle { ui.bring.look(profile) }
        until { !ui.bring.busy }
        rule.onNodeWithText(str(R.string.bring_noProfile)).assertIsDisplayed()
        shot("wrong")
    }

    @Test @Config(qualifiers = "de-w360dp-h740dp-xxhdpi", fontScale = 2f)
    fun grosseSchrift() {
        show("oled", text = profile)
        until { ui.bring.found }
        shot("gross-de")
        rule.onNodeWithTag("bringGrid").performScrollToNode(hasText("Kitchen"))
        settle()
        shot("gross-unten-de")
    }

    @Test @Config(qualifiers = "de-w915dp-h412dp-xhdpi")
    fun querformat() {
        show("light", text = profile)
        until { ui.bring.found }
        shot("quer-de")
    }

    /** Hundreds of lists: only what is on screen is built, and the last is within reach over the bar. */
    @Test fun aLongProfileScrollsToItsEnd() {
        val many = (0 until 350).map { profileList("many%018d".format(it), "List $it", "me") }
        LinkReader.hook = { url, _ ->
            if ("/users/me/" in url) url.substringAfter("offset=").toInt().let { at -> JSONObject().put("items", JSONArray(many.drop(at).take(50))).put("next", if (at < 300) "more" else JSONObject.NULL).toString() }
            else embedPage("Any", emptyList())
        }
        show(home = false, text = profile)
        until { ui.bring.found }
        assertEquals(350, ui.bring.picks.size)
        rule.onNodeWithText("List 349").assertDoesNotExist()
        rule.onNodeWithTag("bringGrid").performScrollToNode(hasText("List 349"))
        settle()
        shot("end")
    }

    @Test fun aProfileInSearchOpensThePage() {
        show()
        rule.runOnIdle { ui.pop(); ui.openSearch() }
        settle()
        rule.onNode(hasSetTextAction()).performTextInput(profile)
        until { ui.bring.found }
        assertEquals(Route.Bring, ui.stack().last())
        assertEquals("", ui.query)
    }

    @Test @Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
    fun theFirstStartLeadsWithIt() {
        val empty = Fixtures.load().apply { set(Snapshot()) }
        rule.setContent { StillMusicUi(FakeDeck(), empty, "oled") { ui = it } }
        rule.runOnIdle { Sync.leave() }
        settle()
        shot("first-start-de")
        rule.onNodeWithText(str(R.string.open_settings)).assertExists()
        rule.onNodeWithText(str(R.string.bring_start)).performClick()
        settle()
        assertEquals(Route.Bring, ui.stack().last())
    }
}
