package app.still.music

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.Role
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.PackGestures
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Still packs on the phone (still-ecosystem plans/ACCEPTANCE.md, How deep a pack reaches): the loud test pack
 * (desktop/test/fixtures/carnival, the very same folder the computer's tests add, modules and their code included)
 * changes every item the contract offers the phone, the person's own choice wins over it, Settings and the way back
 * stay in reach, and taking it away leaves the app as it was. Its modules are made for the computer: here the pack is
 * added whole and its parts stay the app's own.
 */
private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PacksTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private lateinit var ui: Ui
    private val engine get() = Packs.state!!.engine

    private fun files(): Map<String, ByteArray> {
        val root = File(System.getProperty("still.loud") ?: "../../desktop/test/fixtures/carnival")
        return root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readBytes() }
    }

    /** [layout]: the Navigation the person picked, or null for none (untouched, as on a new phone). */
    private fun show(theme: String = "oled", layout: NavLayout? = NavLayout.ThreeTabs) {
        Sound.useTheme(theme)
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(FakeDeck(), lib, Sound.theme) { ui = it } }
        if (layout != null) rule.runOnIdle { ui.useLayout(layout) }
        rule.waitForIdle()
    }

    private fun idle() { rule.mainClock.advanceTimeBy(1000); rule.waitForIdle() }

    private fun addLoud(): String {
        var id = ""
        rule.runOnIdle {
            val r = engine.addFolder(files())
            assertTrue(r.reason ?: "not added", r.ok)
            id = r.id!!
            if (engine.row(id)?.on != true) engine.setOn(id, true)
            assertTrue(engine.row(id)!!.on)
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        return id
    }

    private fun shot(name: String) {
        // A pack's pictures are decoded off the main thread (StillBackground): give them time to arrive and fade in.
        repeat(4) {
            rule.mainClock.advanceTimeBy(500)
            rule.waitForIdle()
            Thread.sleep(250)
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/packs-$name.png")
    }

    @After fun reset() {
        runCatching {
            rule.runOnIdle {
                Packs.state?.engine?.let { e ->
                    e.list().filter { !it.builtin }.forEach { e.remove(it.id) }
                    e.setUserLayout(null)
                }
            }
        }
        Sound.useTheme("oled")
    }

    /** Every item the phone offers, from the pack: tabs, mini player, player, Library, Home, settings and gestures. */
    @Test fun theLoudPackReachesEveryPart() {
        show()
        addLoud()
        rule.runOnIdle {
            // Tabs: Settings, Library, Search, Home in that order, at the top.
            assertEquals(listOf(Page.Settings, Page.Library, Page.Search, Page.Home), ui.pages)
            val layout = PackLayout.of(engine)
            assertTrue(layout.tabsTop)
            assertTrue(layout.miniBar)
            assertTrue(layout.playerSheet)
            assertTrue(layout.libraryGrid)
            assertEquals(listOf("mixes", "albums", "artists", "shortcuts", "recent"), layout.home)
            // Settings.
            assertFalse(Sound.haptics)
            assertEquals("deep", Sound.playerLight)
            assertEquals("off", Sound.pageLight)
            assertFalse(Autoplay.on)
            // Gestures.
            assertEquals("like", PackGestures.of("row.swipeRight", "playNext"))
            assertEquals("playNext", PackGestures.of("row.swipeLeft", "queue"))
            assertEquals("radio", PackGestures.of("cover.doubleTap", "like"))
            assertEquals("menu", PackGestures.of("cover.longPress", null))
            assertEquals("queue", PackGestures.of("cover.swipeLeft", "next"))
            assertEquals("play", PackGestures.of("mini.swipeUp", "open"))
            assertEquals("menu", PackGestures.of("mini.longPress", null))
        }
        shot("carnival-home")
        rule.runOnIdle { ui.select(Page.Library) }
        shot("carnival-library")
    }

    /** Your own choice wins over the pack's, and goes back to it when you take it back. */
    @Test fun yourChoiceWins() {
        show()
        addLoud()
        rule.runOnIdle {
            Sound.useHaptics(true)
            assertTrue(Sound.haptics)
            assertTrue(Packed.yours("feel.haptics"))
            engine.setUserGesture("row.swipeRight", "queue")
            assertEquals("queue", PackGestures.of("row.swipeRight", "playNext"))
            Packed.set("feel.haptics", null)
            assertFalse(Sound.haptics)
        }
    }

    /** Settings stays in reach with the pack's tabs, and taking the pack away leaves the app exactly as it was. */
    @Test fun settingsStayInReachAndThePackGoesCleanly() {
        show()
        val before = rule.runOnIdle { Triple(ui.pages, Sound.haptics, Sound.playerLight) }
        val id = addLoud()
        rule.runOnIdle { ui.openSettings() }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(Page.Settings, ui.page) }
        rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText("Packs") and hasClickAction()).performScrollTo()
        shot("carnival-settings")
        rule.runOnIdle { engine.remove(id) }
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(before, Triple(ui.pages, Sound.haptics, Sound.playerLight))
            assertNull(PackGestures.of("cover.longPress", null))
            assertEquals(PackLayout.Still, PackLayout.of(engine))
        }
    }

    /** The pack turned off from its own Packs page, open in the Settings tab it brought: the page stays, over Home. */
    @Test fun thePacksPageStaysWhenItsTabGoes() {
        show()
        val id = addLoud()
        rule.runOnIdle { ui.openSettings() }
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(Page.Settings, ui.page); ui.push(Route.Preferences(SettingsPage.Packs), Page.Settings) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle { engine.setOn(id, false) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(Page.Settings in ui.pages)
            assertEquals(Page.Home, ui.page)
            assertEquals(Route.Preferences(SettingsPage.Packs), ui.stacks.getValue(Page.Home).last())
            assertEquals(listOf(Page.Settings.root), ui.stacks.getValue(Page.Settings).toList())
        }
        // The tab comes back: Settings goes back to it, still on Packs, and Home is Home again.
        rule.runOnIdle { engine.setOn(id, true) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue(Page.Settings in ui.pages)
            assertEquals(Page.Settings, ui.page)
            assertEquals(Route.Preferences(SettingsPage.Packs), ui.stacks.getValue(Page.Settings).last())
            assertEquals(listOf(Page.Home.root), ui.stacks.getValue(Page.Home).toList())
        }
    }

    /** No pack, nothing picked: Swipe, as always. A pack that speaks about tabs gets them while you never picked. */
    @Test fun aPacksTabsShowWhileYouNeverPicked() {
        show(layout = null)
        rule.runOnIdle {
            assertNull(Nav.chosen)
            assertEquals(NavLayout.Swipe, Nav.layout)
            assertNull(Nav.fromPack)
            assertEquals(listOf(Page.Home, Page.Library), ui.pages)
        }
        val id = addLoud()
        rule.runOnIdle {
            assertTrue(Nav.packDecides)
            assertEquals(NavLayout.ThreeTabs, Nav.layout)
            assertEquals("Carnival Music", Nav.fromPack!!.from)
            assertEquals(listOf(Page.Settings, Page.Library, Page.Search, Page.Home), ui.pages)
            assertEquals(Page.Home, ui.page)
            assertTrue(PackLayout.of(engine).bar(Nav.layout))
        }
        // Settings says who decides, and picking makes it yours.
        rule.runOnIdle { ui.openSettings() }
        idle()
        rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText("Three tabs, from Carnival Music")).assertExists()
        rule.runOnIdle { ui.push(Route.Preferences(SettingsPage.Navigation), Page.Settings) }
        idle()
        rule.onNodeWithText("From Carnival Music").assertExists()
        shot("nav-from-pack")
        // The pack's own layout, picked: now yours (no longer the pack's).
        rule.onNode(hasContentDescription("Three tabs") and hasRole(Role.RadioButton)).performClick()
        idle()
        rule.runOnIdle { assertEquals(NavLayout.ThreeTabs, Nav.chosen); assertFalse(Nav.packDecides) }
        rule.onNode(hasContentDescription("Swipe") and hasRole(Role.RadioButton)).performClick()
        idle()
        rule.runOnIdle {
            assertEquals(NavLayout.Swipe, Nav.chosen)
            assertEquals(NavLayout.Swipe, Nav.layout)
            assertFalse(PackLayout.of(engine).bar(Nav.layout))
        }
        rule.onNodeWithText("Let Carnival Music decide").assertExists().performClick()
        idle()
        rule.runOnIdle {
            assertNull(Nav.chosen)
            assertEquals(NavLayout.ThreeTabs, Nav.layout)
        }
        // The pack goes: Swipe again, as before it came.
        rule.runOnIdle { engine.remove(id) }
        idle()
        rule.runOnIdle {
            assertNull(Nav.fromPack)
            assertEquals(NavLayout.Swipe, Nav.layout)
            assertEquals(listOf(Page.Home, Page.Library), ui.pages)
        }
    }

    /** Swipe, two or three tabs picked in Settings stay whatever a pack says, before it comes and after. */
    @Test fun yourNavigationStays() {
        show(layout = NavLayout.Swipe)
        val id = addLoud()
        rule.runOnIdle { assertEquals(NavLayout.Swipe, Nav.layout); assertEquals(listOf(Page.Home, Page.Library), ui.pages) }
        for (picked in NavLayout.entries) {
            rule.runOnIdle { ui.useLayout(picked) }
            idle()
            rule.runOnIdle {
                assertEquals(picked, Nav.layout)
                assertFalse(Nav.packDecides)
                assertEquals(picked.hasBar, PackLayout.of(engine).bar(Nav.layout))
            }
        }
        rule.runOnIdle { ui.useLayout(NavLayout.Swipe); engine.setOn(id, false) }
        idle()
        rule.runOnIdle { engine.setOn(id, true) }
        idle()
        rule.runOnIdle { assertEquals(NavLayout.Swipe, Nav.layout) }
    }

    /** A Navigation an older version stored counts as picked. */
    @Test fun anOlderPickCounts() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("still", android.content.Context.MODE_PRIVATE).edit().putString("nav-layout", "swipe").commit()
        Nav.init(context)
        show(layout = null)
        addLoud()
        rule.runOnIdle {
            assertEquals(NavLayout.Swipe, Nav.chosen)
            assertEquals(NavLayout.Swipe, Nav.layout)
            assertEquals(listOf(Page.Home, Page.Library), ui.pages)
        }
    }

    /** Base speaks about tabs (they always show there): it gets them while you never picked. */
    @Test fun baseGetsItsTabs() {
        show(layout = null)
        rule.runOnIdle { engine.setOn(app.still.kit.packs.Look.BASE_ID, true) }
        idle()
        rule.runOnIdle {
            assertTrue(PackLayout.of(engine).base)
            assertEquals("Base", Nav.fromPack!!.from)
            assertEquals(NavLayout.ThreeTabs, Nav.layout)
            assertEquals(listOf(Page.Home, Page.Search, Page.Library), ui.pages)
            engine.setOn(app.still.kit.packs.Look.BASE_ID, false)
        }
        idle()
        rule.runOnIdle { assertEquals(NavLayout.Swipe, Nav.layout) }
    }

    /** While Swipe hides the tabs, What sits where keeps its Tabs rows and each says why it waits (the kit's waiting). */
    @Test fun whatSitsWhereSaysSwipeHidesTheTabs() {
        show(layout = NavLayout.Swipe)
        addLoud()
        rule.runOnIdle { ui.push(Route.Settings); ui.push(Route.Preferences(SettingsPage.Arrange)) }
        idle()
        val waiting = rule.onAllNodesWithText("Swipe hides the tabs").fetchSemanticsNodes().size
        assertEquals("tabs.shown and tabs.position wait", 2, waiting)
        shot("arrange-swipe")
        rule.runOnIdle { ui.useLayout(NavLayout.ThreeTabs) }
        idle()
        rule.onNodeWithText("Swipe hides the tabs").assertDoesNotExist()
        shot("arrange-tabs")
    }

    /** Base (a layout between Apple Music and Spotify), alone and with the loud pack over it. */
    @Test fun base() {
        show()
        rule.runOnIdle { engine.setUserLayout("base") }
        rule.waitForIdle()
        rule.runOnIdle {
            val layout = PackLayout.of(engine)
            assertTrue(layout.base)
            assertTrue(layout.playerSheet)
            assertTrue(layout.miniBar)
            assertNull(layout.home)
        }
        shot("base")
        addLoud()
        rule.runOnIdle {
            // Your own choice of Base wins over the pack's layout; the pack's options are for its own layout, so
            // Base keeps its own arrangement and wears the pack's look, settings and gestures.
            val layout = PackLayout.of(engine)
            assertTrue(layout.base)
            assertTrue(layout.miniBar)
            assertTrue(layout.playerSheet)
            assertFalse(layout.tabsTop)
            assertEquals(Page.Home, ui.pages.first())
            assertFalse(Sound.haptics)
            assertEquals("like", PackGestures.of("row.swipeRight", "playNext"))
        }
        shot("base-carnival")
    }

    @Test fun carnivalDark() { show("dark"); addLoud(); shot("carnival-dark") }
    @Test fun carnivalLight() { show("light"); addLoud(); shot("carnival-light") }

    /** The pack's modules wait for a later Still here: its values apply, its parts stay the app's own. */
    @Test fun modulesWait() {
        show()
        val id = addLoud()
        rule.runOnIdle {
            val row = engine.row(id)!!
            assertTrue(row.on)
            assertTrue(row.notes.joinToString() + row.summary, (row.notes + row.summary).any { "module" in it.lowercase() })
        }
        rule.runOnIdle { ui.push(Route.Preferences(SettingsPage.Packs)) }
        shot("packs-page")
    }
}
