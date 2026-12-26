package app.still.music

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** The code a computer shows: it asks, whoever sent it, and connects only after a yes. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w412dp-h915dp-xxhdpi")
class JoinHomeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var hello: () -> Any = { JSONObject().put("app", "still-music-home").put("name", "Studio").put("songs", 1284) }
    @Volatile private var pair: () -> Any = { JSONObject().put("token", "new") }
    private val studio = "https://studio.tail1234.ts.net:4747"
    private var controller: ActivityController<MainActivity>? = null

    private fun code(home: String) = Intent(Intent.ACTION_VIEW, Uri.parse("stillmusic://join?home=" + Uri.encode(home))).addCategory(Intent.CATEGORY_BROWSABLE)

    @Before fun setUp() {
        Toasts.dismiss()
        Sound.useHaptics(false)
        Fixtures.load()
        val app = StillMusicApp.instance
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        Home.hook = { path, method, _ ->
            asked += "$method $path"
            when {
                path == "/api/hello" -> hello()
                path == "/api/pair" && method == "POST" -> pair()
                else -> throw HomeError(0, "away")
            }
        }
    }

    @After fun tearDown() { controller?.close(); Home.hook = null; Toasts.dismiss() }

    private fun open(intent: Intent) {
        controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        rule.waitForIdle()
    }
    private fun expect(text: String) {
        rule.waitUntil(8000) { shadowOf(Looper.getMainLooper()).idle(); rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(700); rule.waitForIdle()
        rule.onNodeWithText(text).assertIsDisplayed()
    }
    private fun shot(name: String) = rule.onAllNodes(isRoot()).onLast().captureRoboImage(File(File(System.getProperty("still.shots"), "join").apply { mkdirs() }, "$name.png").path)
    private val pairs get() = asked.count { it == "POST /api/pair" }

    @Test fun onlyABareTailscaleAddressCounts() {
        assertEquals(studio, Home.joinAddress(studio))
        assertEquals("https://studio.tail1234.ts.net", Home.joinAddress("https://studio.tail1234.ts.net"))
        assertEquals("https://studio.tail1234.ts.net", Home.joinAddress("https://studio.tail1234.ts.net:443"))
        assertEquals(studio, Home.joinAddress("HTTPS://Studio.Tail1234.TS.net:4747"))
        for (no in listOf(null, "", "studio.tail1234.ts.net", "http://studio.tail1234.ts.net", "https://example.com", "https://ts.net", "https://.ts.net",
            "https://evil.com/.ts.net", "https://evil.com?.ts.net", "https://evil.com#.ts.net", "https://evil.com\\.ts.net", "https://evilts.net", "https://a.ts.net.evil.com",
            "https://user@studio.tail1234.ts.net", "https://user:pw@studio.tail1234.ts.net", "https://studio.tail1234.ts.net@evil.com",
            "$studio/", "$studio/path", "$studio?x=1", "$studio#x", " $studio", "$studio\n", "https://studio.tail1234.ts.net:", "https://studio.tail1234.ts.net:0",
            "https://studio.tail1234.ts.net:99999", "https://studio..ts.net", "https://-a.ts.net", "https://stüdio.ts.net", "https://a%2eb.ts.net"))
            assertNull("$no", Home.joinAddress(no))
    }

    @Test fun aCodeAsksFirstAndConnectsAfterAYes() {
        Sync.leave()
        open(code(studio))
        expect("Connect to Studio?")
        rule.onNodeWithText("studio.tail1234.ts.net:4747, 1284 songs").assertIsDisplayed()
        assertEquals(0, pairs)
        assertFalse(Sync.connected)
        shot("ask")
        rule.onNodeWithText("Connect").performClick()
        rule.waitUntil(8000) { shadowOf(Looper.getMainLooper()).idle(); Sync.connected }
        assertEquals(studio, Sync.base)
        assertEquals("Studio", Sync.name)
        assertEquals(1, pairs)
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.onNodeWithText("Connect to Studio?").assertDoesNotExist()
    }

    @Test fun notNowChangesNothing() {
        Sync.leave()
        open(code(studio))
        expect("Connect to Studio?")
        rule.onNodeWithText("Not now").performClick()
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        rule.onNodeWithText("Connect to Studio?").assertDoesNotExist()
        assertEquals(0, pairs)
        assertFalse(Sync.connected)
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    fun nichtErreichbarUndNochEinmal() {
        Sync.leave()
        val well = hello
        hello = { throw HomeError(0, "away") }
        open(code(studio))
        expect("Dein Computer ist nicht erreichbar")
        // No Tailscale app on this phone: no button that leads nowhere.
        rule.onNodeWithText("Tailscale öffnen").assertDoesNotExist()
        shot("away-de")
        hello = well
        rule.onNodeWithText("Erneut versuchen").performClick()
        expect("Mit Studio verbinden?")
    }

    @Test fun anotherLoginIsSaid() {
        Sync.leave()
        hello = { throw HomeError(403, "no") }
        open(code(studio))
        expect("That home belongs to another Tailscale login")
        assertEquals(0, pairs)
    }

    @Test fun theSameHomeIsJustSaid() {
        Sync.pretend("Studio", 7, studio)
        open(code(studio.uppercase()))
        expect("Already connected to Studio")
        assertEquals(0, pairs)
        assertEquals("test", Sync.token)
    }

    @Test fun anotherHomeIsReplacedOnlyOnceTheNewOneSaysYes() {
        Sync.pretend("Ares", 7, "https://ares.tail1234.ts.net:4747")
        open(Intent(Intent.ACTION_MAIN))
        controller!!.newIntent(code(studio))
        expect("Connect to Studio?")
        rule.onNodeWithText("It replaces Ares: what came from there leaves this phone.").assertIsDisplayed()
        shot("replace")
        val yes = pair
        pair = { throw HomeError(403, "no") }
        rule.onNodeWithText("Connect").performClick()
        expect("That home belongs to another Tailscale login")
        assertEquals("Ares", Sync.name)
        assertEquals("https://ares.tail1234.ts.net:4747", Sync.base)
        assertNull(Sync.problem)
        assertTrue(StillMusicApp.instance.library.now.tracks.isNotEmpty())
        rule.onNodeWithText("Good").performClick()
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        pair = yes
        controller!!.newIntent(code(studio))
        expect("Connect to Studio?")
        rule.onNodeWithText("Connect").performClick()
        rule.waitUntil(8000) { shadowOf(Looper.getMainLooper()).idle(); Sync.base == studio }
        assertTrue("DELETE /api/pair" in asked || run { rule.waitUntil(3000) { "DELETE /api/pair" in asked }; true })
    }

    @Test fun aLinkFromAnywhereElseAsksNothing() {
        Sync.leave()
        open(code("https://evil.example.com/.ts.net"))
        rule.mainClock.advanceTimeBy(900); rule.waitForIdle()
        assertFalse("GET /api/hello" in asked)
        rule.onNodeWithText("Not now").assertDoesNotExist()
    }

    @Test fun openedFromTheRecentsItIsNotAskedAgain() {
        Sync.leave()
        open(code(studio).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        rule.mainClock.advanceTimeBy(900); rule.waitForIdle()
        assertFalse("GET /api/hello" in asked)
    }
}
