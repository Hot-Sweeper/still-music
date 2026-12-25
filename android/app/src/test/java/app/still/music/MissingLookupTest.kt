package app.still.music

import android.os.Looper
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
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
import java.util.Collections

/**
 * Missing songs looked up ahead (MissingLookup, app.js lookAheadWanted): one at a time while a page with them is
 * open, the answer kept three days, Get's outcome noted, nothing when no source may be used, and the row's line.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class MissingLookupTest {
    @get:Rule val rule = createComposeRule()
    private var clock = 1_765_000_000_000L
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

    private fun item(title: String, artist: String) = PlaylistItem.from(JSONObject().put("title", title).put("artist", artist).put("album", "").put("seconds", 85))
    private val scroom = item("SCROOM", "KHAOS")
    private val nowhere = item("Nowhere", "Nobody")
    private fun song(title: String, artist: String, explicit: Boolean = false, video: Boolean = false) =
        WebSong.from(JSONObject().put("id", "id-$title").put("title", title).put("artist", artist).put("duration", 84).put("explicit", explicit).put("video", video)
            .put("clap", org.json.JSONArray(listOf(1, 2, 3))))

    @Before fun setUp() {
        MissingLookup.reset()
        MissingLookup.now = { clock }
        MissingLookup.pauseMs = 0
        MissingLookup.usable = { true }
        MissingLookup.lookHook = { asked += it.title; if (it.title == "SCROOM") song("Scroom - Khaos", "YIPPEE", explicit = true, video = true) to "home" else null }
    }

    @After fun tearDown() {
        MissingLookup.reset()
        MissingLookup.lookHook = null
        MissingLookup.now = System::currentTimeMillis
        MissingLookup.usable = { Sources.canFind && Sources.canKeep }
        MissingLookup.pauseMs = 300
    }

    /** Lets the background line run and its answers land on the main thread. */
    private fun settle(until: () -> Boolean = { false }) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) return
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun eachMissingSongIsLookedUpOnceAndTheAnswerKept() {
        MissingLookup.lookAhead("page", listOf(scroom, nowhere))
        settle { MissingLookup.notes.size == 2 }
        assertEquals(listOf("SCROOM", "Nowhere"), asked.toList())
        val found = MissingLookup.note(scroom)!!
        assertEquals(MissingLookup.Answer.Found, found.answer)
        assertTrue(found.explicit)
        assertEquals("home", found.where)
        // Kept small: no sound vectors.
        assertFalse(found.song!!.raw.has("clap"))
        assertEquals(MissingLookup.Answer.None, MissingLookup.note(nowhere)!!.answer)
        assertEquals("id-Scroom - Khaos" to "home", MissingLookup.known(scroom)!!.let { it.first.id to it.second })
        // The page again: nothing asked twice within three days.
        MissingLookup.stop("page")
        MissingLookup.lookAhead("page", listOf(scroom, nowhere))
        settle()
        assertEquals(2, asked.size)
        // On this phone, in a small file.
        settle { MissingLookup.file.exists() }
        assertTrue(MissingLookup.file.readText().contains("id-Scroom - Khaos"))
    }

    @Test fun afterThreeDaysTheyAreAskedAgain() {
        MissingLookup.lookAhead("page", listOf(scroom))
        settle { MissingLookup.notes.size == 1 }
        MissingLookup.stop("page")
        clock += MissingLookup.FRESH_MS
        MissingLookup.lookAhead("page", listOf(scroom))
        settle { asked.size == 2 }
        assertEquals(listOf("SCROOM", "SCROOM"), asked.toList())
    }

    @Test fun nothingIsLookedUpWithoutAUsableSource() {
        MissingLookup.usable = { false }
        MissingLookup.lookAhead("page", listOf(scroom, nowhere))
        settle()
        assertTrue(asked.isEmpty())
        assertTrue(MissingLookup.notes.isEmpty())
    }

    @Test fun aClosedPageStopsTheLine() {
        val many = (1..6).map { item("Song $it", "A") }
        MissingLookup.lookHook = { asked += it.title; MissingLookup.stop("page"); null }
        MissingLookup.lookAhead("page", many)
        settle()
        assertEquals(listOf("Song 1"), asked.toList())
    }

    @Test fun getsOutcomeIsNotedAndAgeRestrictedOrFailedAreNotAskedAgain() {
        val x = song("SCROOM", "KHAOS")
        MissingLookup.afterGet(scroom, null, x to "home", HomeError(500, "Sign in to confirm your age. This video may be inappropriate: age-restricted"))
        assertEquals(MissingLookup.Answer.Adult, MissingLookup.note(scroom)!!.answer)
        MissingLookup.afterGet(nowhere, null, null, null)
        assertEquals(MissingLookup.Answer.None, MissingLookup.note(nowhere)!!.answer)
        val other = item("Other", "B")
        MissingLookup.afterGet(other, null, x to "home", HomeError(500, "helper exited 1"))
        assertEquals(MissingLookup.Answer.Failed, MissingLookup.note(other)!!.answer)
        clock += MissingLookup.FRESH_MS * 2
        MissingLookup.lookAhead("page", listOf(scroom, other))
        settle()
        assertTrue("a Get that went wrong is not looked up again", asked.isEmpty())
        // Kept: the answer goes.
        MissingLookup.afterGet(scroom, Fixtures.t("night-drive"), x to "home", null)
        assertNull(MissingLookup.note(scroom))
    }

    @Test fun anUploadIsKeptUnderTheListsOwnNames() {
        val up = song("Scroom - Khaos", "YIPPEE", video = true)
        val kept = Sources.asListed(up, item("SCROOM", "KHAOS"))
        assertEquals("SCROOM", kept.title)
        assertEquals("KHAOS", kept.artist)
        assertEquals("id-Scroom - Khaos", kept.id)
        // The found song itself is left as it was, and a catalogue song keeps its own names.
        assertEquals("Scroom - Khaos", up.title)
        val plain = song("SCROOM", "KHAOS")
        assertTrue(Sources.asListed(plain, item("Scroom", "Khaos")) === plain)
    }

    @Test fun theRowSaysWhatTheSourcesAnswered() {
        MissingLookup.usable = { false }
        val lib = Fixtures.load()
        // Road trip misses "Harbour Lights" by Solenne and "Long Way Home" by Juno Park.
        val harbour = lib.now.missing.first { it.title == "Harbour Lights" }
        val long = lib.now.missing.first { it.title == "Long Way Home" }
        MissingLookup.afterGet(long, null, null, null)
        MissingLookup.notes[Web.wantKey(harbour)] = MissingLookup.Note(clock, song("Harbour Lights", "Solenne", explicit = true), "home")
        lateinit var ui: Ui
        rule.setContent { StillMusicUi(FakeDeck(), lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(Page.Library); ui.push(Route.Wanted) }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasText("Solenne · Found")).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodes(hasText("Juno Park · Not found")).fetchSemanticsNodes().isNotEmpty())
        assertEquals(1, rule.onAllNodes(hasContentDescription("Explicit"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
