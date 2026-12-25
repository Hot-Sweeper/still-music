package app.still.music

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Corners
import app.still.kit.GlyphIcon
import app.still.music.ui.GlyphTile
import app.still.kit.LocalStill
import app.still.kit.StillGlyph
import app.still.music.ui.Page
import app.still.kit.StillPlayPause
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.kit.theme
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the glyphs show: Library's top rows, missing rows, rows without a cover, a menu, and every glyph on one sheet. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class IconShotsTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/icons"

    private fun bare(id: String, title: String, artist: String, peaks: Boolean = false) = Track(
        JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", "Unsorted").put("duration", 184)
            .put("hasCover", false).put("added", 1_770_000_000_000L).put("file", "$id.opus")
            .also { o -> if (peaks) o.put("peaks", JSONArray(List(48) { 0.2 + 0.8 * ((it * 7) % 11) / 10.0 })) },
    )

    private val noCover = bare("no-cover", "Quiet Static", "Solenne")
    private val waveOnly = bare("wave-only", "Harbour Fog", "Juno Park", peaks = true)

    @Before fun setUp() {
        lib = Fixtures.load()
        lib.deadLists(JSONObject())
        val road = Fixtures.playlist().raw
        val items = road.getJSONArray("items")
        val shorter = JSONArray().put(items.get(0)).put(PlaylistItem.of(noCover).raw).put(PlaylistItem.of(waveOnly).raw).put(items.get(3)).put(items.get(4))
        road.put("items", shorter)
        val now = lib.now
        lib.set(Snapshot(tracks = listOf(noCover, waveOnly) + now.tracks, playlists = listOf(Playlist(road), Fixtures.playlist2()), likes = now.likes.toList(), mixes = now.mixes))
        Toasts.dismiss()
        Web.getting.clear()
        MissingLookup.reset()
    }

    @After fun tearDown() { Web.getting.clear(); Toasts.dismiss(); MissingLookup.reset(); lib.deadLists(JSONObject()) }

    private fun settle() {
        rule.mainClock.advanceTimeBy(900)
        rule.waitForIdle()
    }

    private fun screen(theme: String, then: () -> Unit) {
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle(then)
        settle()
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/$name.png")

    private fun missing(theme: String) {
        screen(theme) { ui.push(Route.Playlist(Fixtures.playlistId)) }
        assertEquals(2, rule.onAllNodesWithTag("missing-cover", useUnmergedTree = true).fetchSemanticsNodes().size)
        // The second one failed to download: its button tries again (the desktop's sync).
        val failed = lib.now.resolve(lib.now.playlists.first { it.id == Fixtures.playlistId }).filter { it.track == null }[1].item
        rule.runOnIdle { MissingLookup.notes[Web.wantKey(failed)] = MissingLookup.Note(System.currentTimeMillis(), why = MissingLookup.FAILED) }
        settle()
        shot("playlist-missing-$theme")
    }

    private fun library(theme: String) {
        screen(theme) { ui.select(Page.Library) }
        shot("library-$theme")
    }

    private fun bareRows(theme: String) {
        screen(theme) { ui.push(Route.AllSongs) }
        // Both songs without a cover are in sight.
        rule.onNodeWithText(noCover.title).assertIsDisplayed()
        rule.onNodeWithText(waveOnly.title).assertIsDisplayed()
        shot("rows-no-cover-$theme")
    }

    private fun wanted(theme: String) {
        screen(theme) { ui.push(Route.Wanted) }
        shot("missing-songs-$theme")
    }

    private fun songMenu(theme: String) {
        screen(theme) { ui.menu = Fixtures.t("night-drive") }
        shot("song-menu-$theme")
    }

    private fun sheet(theme: String) {
        rule.setContent {
            CompositionLocalProvider(LocalStill provides theme(theme, theme != "light")) {
                val th = LocalStill.current
                @androidx.compose.runtime.Composable
                fun cell(name: String, icon: @androidx.compose.runtime.Composable () -> Unit) {
                    Column(Modifier.width(68.dp).height(50.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { icon() }
                        BasicText(name, maxLines = 1, style = TextStyle(color = th.c.muted, fontSize = 9.sp))
                    }
                }
                val cells: List<@androidx.compose.runtime.Composable () -> Unit> =
                    StillGlyph.entries.map<StillGlyph, @androidx.compose.runtime.Composable () -> Unit> { g -> { cell(g.id) { GlyphIcon(g, th.c.text, 26.dp) } } } +
                        listOf<@androidx.compose.runtime.Composable () -> Unit>(
                            { cell("PlayPause 0") { StillPlayPause(false, th.c.text, 26.dp) } },
                            { cell("PlayPause 1") { StillPlayPause(true, th.c.text, 26.dp) } },
                        )
                Column(Modifier.background(th.canvas).padding(2.dp)) {
                    Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlyphTile(StillGlyph.GemFilled, 58.dp, radius = Corners.LIBRARY, fill = th.c.text.copy(alpha = 0.16f), tint = th.c.text)
                        for (g in listOf(StillGlyph.Songs, StillGlyph.Missing, StillGlyph.Archive)) GlyphTile(g, 58.dp, radius = Corners.LIBRARY)
                        Spacer(Modifier.width(8.dp))
                        GlyphTile(StillGlyph.Songs, 48.dp, radius = Corners.ROW, fill = th.c.text.copy(alpha = 0.05f), tint = th.c.muted.copy(alpha = 0.6f))
                    }
                    for (line in cells.chunked(6)) Row { for (c in line) c() }
                }
            }
        }
        rule.waitForIdle()
        shot("all-icons-$theme")
    }

    @Test fun missingRowsOled() = missing("oled")
    @Test fun missingRowsLight() = missing("light")
    @Test fun libraryOled() = library("oled")
    @Test fun libraryLight() = library("light")
    @Test fun rowsWithoutACoverOled() = bareRows("oled")
    @Test fun rowsWithoutACoverLight() = bareRows("light")
    @Test fun missingSongsOled() = wanted("oled")
    @Test fun missingSongsLight() = wanted("light")
    @Test fun songMenuOled() = songMenu("oled")
    @Test fun songMenuLight() = songMenu("light")
    @Test fun everyGlyphOled() = sheet("oled")
    @Test fun everyGlyphLight() = sheet("light")
}
