package app.still.music

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val credit = "NTLXSQ?, ?VLNS?, RONVXER & TRXSHBXY"
private val names = listOf("NTLXSQ?", "?VLNS?", "RONVXER", "TRXSHBXY")

class ArtistCreditsTest {
    @Test fun desktopDisplaySeparatorsPreserveSpelling() {
        assertEquals(names, splitArtists(credit))
        assertEquals(listOf("A", "B", "C", "D"), splitArtists("A, B, C & D"))
        assertEquals(listOf("DJ Á", "The B", "c", "D", "E", "F", "G"),
            splitArtists(" DJ Á X The B feat. c FT D with E Ft. F Feat G ,, "))
        assertEquals(listOf("A", "B"), splitArtists("A\u00a0with\u00a0B"))
        assertEquals(emptyList<String>(), splitArtists(" , & "))
    }

    @Test fun desktopHasNoAmpersandExceptionsOrMatchingOnlySeparators() {
        assertEquals(listOf("A", "B"), splitArtists("A&B"))
        for (one in listOf("Years and Years", "AC/DC", "A; B", "X Ambassadors", "With You", "A wıth B", "A featuring B", "A vs. B", "A · B")) {
            assertEquals(listOf(one), splitArtists(one))
        }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ArtistCreditsUiTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private fun song(i: Int, by: String) = Fixtures.track(Fixtures.songs[i].copy(artist = by), i)
    private val shared get() = song(0, credit)
    private val solo get() = song(1, "RONVXER")

    @After fun reset() { Web.searchHook = null }

    @Test fun eachPageGetsTheSongOnceAndOnlyWhenVisible() {
        val snap = Snapshot(tracks = listOf(shared, solo, song(2, "RONVXER feat. RONVXER"),
            song(3, "RONVXER"), song(4, "")), archived = setOf("low-tide"), likes = listOf(shared.id))
        val pages = snap.artists.associate { it.name to it.tracks.map(Track::id) }
        assertEquals(names.toSet() + "", pages.keys)
        assertEquals(listOf("night-drive", "paper-moons", "glass-garden"), pages["RONVXER"])
        for (other in names - "RONVXER") assertEquals(listOf("night-drive"), pages[other])
        assertEquals(listOf("satellites"), pages[""])
        assertEquals(names, SharedProfile.summary(snap).artists)
        val preview = Fixtures.track(Fixtures.songs[0].copy(id = "yt:preview", artist = "RONVXER & Guest"), 0)
        assertEquals(listOf("RONVXER"), snap.linkedArtists(preview))
    }

    private fun show(playing: Track? = null) {
        val lib = Fixtures.load()
        lib.set(Snapshot(tracks = listOf(shared, solo, song(2, "The Quiet Hours ft. RONVXER"), song(3, "Neon Harbor"))))
        deck.currentId = playing?.id
        deck.durationMs = 214_000
        Web.searchHook = { emptyList() }
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        if (playing != null) rule.runOnIdle { ui.openPlayer() }
        settle()
    }

    private fun settle() {
        rule.mainClock.advanceTimeBy(1200)
        rule.waitForIdle()
    }

    private fun tapByline(text: String) {
        rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag("nowTitles"))).performClick()
        settle()
    }

    @Test fun choosingAnArtistInNowPlayingOpensAllTheirSongs() {
        show(shared)
        tapByline(credit)
        for (name in names) rule.onNodeWithText(name).assertIsDisplayed()
        rule.onRoot().captureRoboImage("$dir/artist-chooser-oled.png")
        rule.onNode(hasText("RONVXER") and hasClickAction()).performClick()
        settle()
        assertNull(ui.artistChoices)
        assertEquals(Route.Artist("RONVXER"), ui.stack().last())
        rule.onNodeWithText("Glass Garden").assertIsDisplayed()
        rule.onNodeWithText("Paper Moons").assertIsDisplayed()
        rule.onNodeWithText("Low Tide").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$dir/artist-page-oled.png")
    }

    @Test fun soloCreditOpensDirectly() {
        show(solo)
        tapByline(solo.artist)
        assertNull(ui.artistChoices)
        assertEquals(Route.Artist(solo.artist), ui.stack().last())
    }

    @Test fun libraryListsIndividualArtists() {
        show()
        rule.runOnIdle { ui.push(Route.Artists) }
        settle()
        rule.onNodeWithText(credit).assertDoesNotExist()
        for (name in names) rule.onNodeWithText(name).assertIsDisplayed()
        rule.onNodeWithText("?VLNS?").performClick()
        settle()
        assertEquals(Route.Artist("?VLNS?"), ui.stack().last())
        rule.onNodeWithText("Night Drive").assertIsDisplayed()
    }

    private fun chip(name: String) = rule.onNode(hasText(name) and hasAnyAncestor(hasTestTag("songArtists")) and hasClickAction())

    @Test fun songSheetListsEachArtistAndOpensTheirPageDirectly() {
        show()
        rule.runOnIdle {
            val lib = ui.library
            lib.set(Snapshot(tracks = names.mapIndexed { i, name -> song(i + 1, name) } + shared))
            ui.menu = shared
        }
        settle()
        rule.onNodeWithText("Go to artist").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$dir/song-artists-oled.png")
        for (name in names) chip(name).performScrollTo().assertIsDisplayed()
        for (name in names) {
            chip(name).performScrollTo().performClick()
            settle()
            assertNull(ui.menu)
            assertNull(ui.artistChoices)
            assertEquals(Route.Artist(name), ui.stack().last())
            rule.onNodeWithText("Night Drive").assertIsDisplayed()
            if (name != names.last()) {
                rule.runOnIdle { ui.pop() }
                settle()
                rule.runOnIdle { ui.menu = shared }
                settle()
            }
        }
    }

    @Test @Config(qualifiers = "w320dp-h720dp-xxhdpi")
    fun playerSheetScrollsToTheLastCredit() {
        show(shared)
        rule.runOnIdle { ui.openPlayerMenu(shared) }
        settle()
        chip(names.last()).performScrollTo().assertIsDisplayed().performClick()
        settle()
        assertNull(ui.artistChoices)
        assertEquals(Route.Artist(names.last()), ui.stack().last())
        assertEquals(0f, ui.expand.value, 0.001f)
        rule.onNode(hasText(names.last()) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertIsDisplayed()
    }

    @Test fun previewOpensAnArtistOutsideTheLibraryAndBlankCreditsAreOmitted() {
        show()
        val preview = Previews.track(Previews.idOf(Fixtures.found()[1]))!!
        rule.runOnIdle { ui.menu = song(3, "") }
        settle()
        rule.onNode(hasTestTag("songArtists")).assertDoesNotExist()
        rule.runOnIdle { ui.menu = preview }
        settle()
        chip(preview.artist).performClick()
        settle()
        assertEquals(preview.artist, (ui.stack().last() as Route.Artist).name)
        rule.onNodeWithText(preview.title).assertIsDisplayed()
    }

    @Test fun searchFindsTheGuestAndTheirSharedSongs() {
        show()
        rule.runOnIdle { ui.openSearch() }
        settle()
        rule.onNode(hasSetTextAction()).performTextInput("ronvxer")
        settle()
        rule.onNodeWithText("Night Drive").performClick()
        rule.runOnIdle { assertEquals("play:night-drive,paper-moons,glass-garden@0", deck.calls.single()) }
        rule.onNode(hasText("RONVXER") and hasClickAction()).performClick()
        settle()
        assertEquals(Route.Artist("RONVXER"), ui.stack().last())
    }
}
