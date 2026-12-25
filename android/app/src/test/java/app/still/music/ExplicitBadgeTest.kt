package app.still.music

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.isExplicit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Library rows carry the explicit "E" (home sends `explicit` for library songs), as search and the computer do. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ExplicitBadgeTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val marked = Fixtures.t("low-tide")

    @After fun tearDown() { marked.raw.remove("explicit") }

    private fun allSongs() {
        val lib = Fixtures.load()
        Toasts.dismiss()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(Route.AllSongs, Page.Home) }
        rule.waitForIdle()
    }

    private fun badges(title: String? = null) = rule.onAllNodes(hasContentDescription("Explicit").let { if (title != null) it and hasText(title) else it })
        .fetchSemanticsNodes().size

    @Test fun theFlagIsReadFromTheSong() {
        assertFalse(marked.isExplicit)
        marked.raw.put("explicit", true)
        assertTrue(marked.isExplicit)
        marked.raw.put("explicit", false)
        assertFalse(marked.isExplicit)
    }

    @Test fun anExplicitSongsRowShowsTheE() {
        marked.raw.put("explicit", true)
        allSongs()
        assertTrue("Low Tide is in the list", rule.onAllNodes(hasText("Low Tide")).fetchSemanticsNodes().isNotEmpty())
        assertEquals("its row says Explicit", 1, badges("Low Tide"))
        assertEquals("and no other row does", 1, badges())
    }

    @Test fun noFlagNoE() {
        allSongs()
        assertTrue(rule.onAllNodes(hasText("Low Tide")).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, badges())
    }
}
