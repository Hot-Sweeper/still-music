package app.still.music

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Search before typing shows Recent: what was opened or played from it, newest first (Recent.kt, ui/RecentRows.kt). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class RecentTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(emptyList())
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
    }

    private fun show() {
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.select(Page.Search) }
        rule.waitForIdle()
    }

    /* ------------------------------------------------------------ the rules */

    @Test fun newestFirstWithoutDoublesAndAtMostTwenty() {
        var l = emptyList<Recent.Entry>()
        for (i in 1..25) l = Recent.put(l, Recent.Entry.song("s$i"))
        assertEquals(20, l.size)
        assertEquals("s25", l.first().id)
        l = Recent.put(l, Recent.Entry.song("s10"))
        assertEquals("s10", l.first().id)
        assertEquals(1, l.count { it.id == "s10" })
        assertEquals(20, l.size)
        // An artist and a song may share a name: they are different entries.
        l = Recent.put(l, Recent.Entry.artist("s10"))
        assertEquals(listOf("artist:s10", "song:s10"), l.take(2).map { it.key })
    }

    @Test fun readsBackWhatItWroteAndSkipsWhatItCannotRead() {
        val x = Fixtures.found()[0]
        val l = listOf(Recent.Entry.found(x), Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.song("night-drive"))
        val back = Recent.decode(Recent.encode(l))
        assertEquals(l.map { it.key }, back.map { it.key })
        // A found song keeps what its source said, minus what the library had then (it may be gone since).
        assertEquals("Night Drive", back[0].raw!!.optString("title"))
        assertFalse(back[0].raw!!.has("have"))
        assertEquals("yt", back[0].raw!!.optString("prefix"))

        val broken = JSONArray().put(JSONObject().put("k", "song").put("id", "a")).put("junk").put(JSONObject().put("k", "planet").put("id", "x"))
            .put(JSONObject().put("k", "found").put("id", "yt:1")).put(JSONObject().put("k", "song").put("id", "a")).toString()
        assertEquals(listOf("song:a"), Recent.decode(broken).map { it.key })
        assertTrue(Recent.decode("not json").isEmpty())
        assertTrue(Recent.decode(null).isEmpty())
    }

    @Test fun removedComesBackWhereItWas() {
        Recent.set(listOf(Recent.Entry.song("a"), Recent.Entry.song("b"), Recent.Entry.song("c")))
        val b = Recent.Entry.song("b")
        assertEquals(1, Recent.remove(b))
        assertEquals(listOf("a", "c"), Recent.items.map { it.id })
        Recent.restore(b, 1)
        assertEquals(listOf("a", "b", "c"), Recent.items.map { it.id })
        assertEquals(-1, Recent.remove(Recent.Entry.song("zzz")))
    }

    /* ------------------------------------------------------------ on the screen */

    @Test fun nothingYetIsOneQuietLineAndNoTiles() {
        show()
        rule.onNode(hasText("Recent")).assertExists()
        rule.onNodeWithText("What you play or open from search shows up here.").assertExists()
        assertTrue(rule.onAllNodesWithText("Browse").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Liked").fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("Clear").fetchSemanticsNodes().isEmpty())
    }

    @Test fun playedFromSearchShowsUpFirstAndPlaysFromThere() {
        show()
        rule.onNode(hasSetTextAction()).performTextInput("night")
        rule.mainClock.advanceTimeBy(1000)
        rule.waitUntil(5000) { rule.onAllNodesWithText("Night Swim").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Night Swim"))[0].performClick()
        rule.waitForIdle()
        assertEquals("found:yt:Qwerty01234", Recent.items.first().key)

        // Back to an empty field: Recent shows it as a song row, and a tap plays it from Recent.
        rule.onNode(hasContentDescription("Clear the search")).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("What you play or open from search shows up here.").assertDoesNotExist()
        deck.currentId = null
        rule.onAllNodes(hasText("Night Swim"))[0].performClick()
        rule.waitForIdle()
        assertEquals("play:yt:Qwerty01234@0", deck.calls.last())
    }

    @Test fun crossRemovesOneAndClearRemovesAllWithUndo() {
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.artist("Neon Harbor"), Recent.Entry.album("Coastline|Neon Harbor"), Recent.Entry.song("gone-song")))
        show()
        // The song the library no longer has is not shown, but not forgotten either.
        assertEquals(3, rule.onAllNodesWithContentDescription("Remove from Recent").fetchSemanticsNodes().size)
        rule.onAllNodesWithContentDescription("Remove from Recent")[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf("artist:Neon Harbor", "album:Coastline|Neon Harbor", "song:gone-song"), Recent.items.map { it.key })
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals("song:satellites", Recent.items.first().key)

        rule.onNodeWithText("Clear").performClick()
        rule.waitForIdle()
        assertTrue(Recent.items.isEmpty())
        rule.onNodeWithText("What you play or open from search shows up here.").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(4, Recent.items.size)
    }
}
