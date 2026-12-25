package app.still.music

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.LocalUi
import app.still.music.ui.Route
import app.still.music.ui.SongTile
import app.still.music.ui.Ui
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SongTileTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui

    private fun show(
        album: String = "Arrival", web: WebSong? = null, archived: Boolean = false,
        credit: String = "Luna feat. Sol & Sky", compare: Boolean = false,
    ) {
        val lib = Fixtures.load()
        val t = Track(JSONObject().put("id", "single").put("title", "Landing")
            .put("album", album).put("artist", credit))
        lib.set(Snapshot(tracks = listOf(t), archived = if (archived) setOf(t.id) else emptySet()))
        rule.setContent {
            val scope = rememberCoroutineScope()
            val pager = rememberPagerState { 3 }
            ui = remember { Ui(scope, pager, deck, lib) }
            CompositionLocalProvider(LocalUi provides ui) {
                Row {
                    Box(Modifier.testTag("tile")) {
                        SongTile(t, web) { deck.play(listOf("before", t.id), 1, "Home") }
                    }
                    if (compare) Box(Modifier.testTag("solo")) {
                        SongTile(Fixtures.tracks.first()) {}
                    }
                }
            }
        }
    }

    @Test fun titleOpensAlbumWithoutPlaying() {
        show()
        val title = rule.onNodeWithText("Landing", useUnmergedTree = true)
        val cover = rule.onNodeWithContentDescription(rule.activity.getString(R.string.cover_of, "Landing"), useUnmergedTree = true)
        val credit = rule.onNodeWithText("Luna feat. Sol & Sky", useUnmergedTree = true)
        val bounds = title.getUnclippedBoundsInRoot()
        assertEquals(8.dp, bounds.top - cover.getUnclippedBoundsInRoot().bottom)
        assertEquals(2.dp, credit.getUnclippedBoundsInRoot().top - bounds.bottom)
        title.performTouchInput { click() }
        rule.runOnIdle { assertEquals("Arrival|Luna feat. Sol & Sky", (ui.stack().last() as Route.Album).albumKey) }
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun coverOpensAlbumWithoutPlaying() {
        show()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.cover_of, "Landing"), useUnmergedTree = true).performTouchInput { click() }
        rule.runOnIdle { assertEquals("Arrival|Luna feat. Sol & Sky", (ui.stack().last() as Route.Album).albumKey) }
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun eachCreditOpensItsOwnArtist() {
        show()
        for (name in listOf("Luna", "Sol", "Sky")) {
            rule.onNodeWithContentDescription(name).assertHeightIsAtLeast(44.dp).performTouchInput { click() }
            rule.runOnIdle { assertEquals(Route.Artist(name), ui.stack().last()) }
        }
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun fiveArtistsTakeOneLineAndVisibleNamesStayTappable() {
        val credit = Fixtures.longCredit
        show(credit = credit, compare = true)
        val solo = rule.onNodeWithTag("solo").fetchSemanticsNode().size
        assertEquals(solo.height, rule.onNodeWithTag("tile").fetchSemanticsNode().size.height)
        val line = rule.onNodeWithText(credit, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        line.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertEquals(1, layout.lineCount)
        assertTrue(layout.isLineEllipsized(0))
        for (name in listOf("MXZI", "DJ Samir")) {
            val letter = layout.getBoundingBox(credit.indexOf(name) + 1)
            line.performTouchInput { click(letter.center) }
            rule.runOnIdle { assertEquals(Route.Artist(name), ui.stack().last()) }
            rule.onNodeWithContentDescription(name).assertHeightIsEqualTo(44.dp)
        }
        rule.onNodeWithContentDescription("MXZI").performTouchInput { click(bottomCenter) }
        rule.runOnIdle { assertEquals(Route.Artist("MXZI"), ui.stack().last()) }
        rule.onNodeWithContentDescription("Polychrome").assertDoesNotExist()
        rule.onNodeWithText("Landing", useUnmergedTree = true).performTouchInput { click() }
        rule.runOnIdle { assertEquals("Arrival|$credit", (ui.stack().last() as Route.Album).albumKey) }
        rule.onNodeWithContentDescription("DJ Samir").performTouchInput { longClick() }
        rule.runOnIdle { assertEquals("single", ui.menu?.id) }
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun missingCreditStillReservesOneLine() {
        show(credit = "", compare = true)
        val solo = rule.onNodeWithTag("solo").fetchSemanticsNode().size
        assertEquals(solo.height, rule.onNodeWithTag("tile").fetchSemanticsNode().size.height)
    }

    @Test fun archivedCreditCarriesTheSongToTheArtistPage() {
        show(archived = true)
        rule.onNodeWithContentDescription("Sol").performTouchInput { click() }
        rule.runOnIdle {
            val route = ui.stack().last() as Route.Artist
            assertEquals(Route.Artist("Sol", "single"), route)
            assertTrue(route.name in ui.library.now.track(route.sourceId)!!.artistNames)
            assertTrue(deck.calls.isEmpty())
        }
    }

    @Test fun noOverlayAndHoldingTheTitleOpensTheSongMenu() {
        show()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.play), useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Landing").assertHasClickAction().assertHeightIsAtLeast(148.dp)
        rule.onNodeWithText("Landing", useUnmergedTree = true).performTouchInput { longClick() }
        rule.runOnIdle {
            assertEquals("single", ui.menu?.id)
            assertNotNull(ui.playFromShelf)
            assertTrue(deck.calls.isEmpty())
            assertEquals(1, ui.stack().size)
        }
    }

    @Test fun singleUsesTitleWhenThereIsNoAlbum() {
        show("")
        rule.onNodeWithText("Landing").performClick()
        rule.runOnIdle { assertEquals("Landing|Luna feat. Sol & Sky", (ui.stack().last() as Route.Album).albumKey) }
        assertTrue(deck.calls.isEmpty())
    }

    @Test fun webTitleUsesReleaseId() {
        show(web = WebSong.from(JSONObject().put("title", "Landing").put("albumId", "record")))
        rule.onNodeWithText("Landing").performClick()
        rule.runOnIdle { assertEquals("release:record", ui.stack().last().key) }
        assertTrue(deck.calls.isEmpty())
    }
}
