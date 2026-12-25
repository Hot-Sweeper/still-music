package app.still.music

import app.still.kit.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Enter each page from the real index. Keep the pictures independent of ordering and lazy composition. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsShotsTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private lateinit var ui: Ui
    private val list get() = rule.onNodeWithTag("settings-list")
    private fun row(title: String) = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(title) and hasClickAction())

    @After fun resetTheme() { Sound.useTheme("oled") }

    private fun show(theme: String = "oled", page: SettingsPage? = null) {
        val deck = FakeDeck()
        val lib = Fixtures.load()
        Sound.useTheme(theme)
        rule.setContent { StillMusicUi(deck, lib, Sound.theme) { ui = it } }
        rule.runOnIdle { ui.push(Route.Settings) }
        if (page != null) {
            val title = StillMusicApp.text(page.title)
            row(title).performScrollTo().performClick()
            rule.runOnIdle { assertEquals(Route.Preferences(page), ui.stack().last()) }
        }
    }

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/settings-$name.png")
    }

    @Test fun oled() {
        show()
        SettingsPage.entries.forEach {
            val target = row(StillMusicApp.text(it.title)).fetchSemanticsNode()
            assertTrue(target.size.height >= 48 * rule.density.density)
            assertEquals(2, target.config[SemanticsProperties.Text].size)
        }
        row("Learn what I like").assertDoesNotExist()
        shot("oled")
    }

    @Test fun standalone() {
        val deck = FakeDeck()
        val app = StillMusicApp.instance
        rule.setContent { StillMusicUi(deck, app.library, "oled") { ui = it } }
        rule.runOnIdle { ui.push(Route.Settings) }
        val devices = row("Home").fetchSemanticsNode()
        assertTrue(devices.boundsInRoot.top < row("Cover light").fetchSemanticsNode().boundsInRoot.top)
        row("Library").performClick()
        row("Albums in your library").assertExists()
        row("Keep every song on this phone").assertDoesNotExist()
    }

    @Test fun hapticsSitOnTheIndex() {
        val was = Sound.haptics
        try {
            show()
            row("Haptics").performScrollTo().performClick()
            rule.runOnIdle { assertEquals(!was, Sound.haptics) }
        } finally { Sound.useHaptics(was) }
    }

    @Test fun light() { show("light"); shot("light") }

    @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    @Test fun germanDark() { show("dark"); shot("de-dark") }

    @Test fun appearance() {
        show(page = SettingsPage.Appearance)
        row("Minimal").assertExists()
        shot("appearance")
        row("More").performClick()
        list.performScrollToNode(hasText("Cover bounce"))
        shot("appearance-more")
    }

    @Test fun navigation() {
        show(page = SettingsPage.Navigation)
        row("Haptics").assertDoesNotExist()
        shot("navigation-oled")
    }

    @Test fun arrange() {
        show(page = SettingsPage.Arrange)
        list.performScrollToNode(hasText("Where the tabs sit"))
        rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText("Tabs")).assertExists()
        list.performScrollToIndex(0)
        shot("arrange")
    }

    /** The gestures a pack or you may change (the kit's rows), then the ones nobody changes. */
    @Test fun gestures() {
        show(page = SettingsPage.Gestures)
        row("Swipe a row right").assertExists()
        row("Double tap the cover").assertExists()
        list.performScrollToNode(hasText("Good to know"))
        list.performScrollToNode(hasText("Close search"))
        shot("gestures")
    }

    /** Settings in the kit's order: Music's own, Layout, Theme with Packs, Haptics, More with Language, Updates. */
    @Test fun order() {
        show()
        val top = { t: String -> rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText(t)).performScrollTo().fetchSemanticsNode().boundsInRoot.top }
        val tops = listOf("Sound", "What sits where", "Packs", "Haptics", "More").map(top)
        assertEquals(tops.sorted(), tops)
    }

    @Test fun sound() {
        show(page = SettingsPage.Sound)
        row("Smart crossfade").assertExists()
        shot("sound")
        row("More").performScrollTo().performClick()
        list.performScrollToNode(hasText("Keep pitch"))
        list.performScrollToIndex(2)
        shot("sound-more")
    }

    @Test fun library() {
        show(page = SettingsPage.Library)
        row("Keep every song on this phone").assertExists()
        shot("library")
        row("More").performClick()
        row("Missing songs in your library").assertExists()
        shot("library-more")
    }

    @Test fun sources() {
        show(page = SettingsPage.Sources)
        row("Only this phone").assertExists()
        shot("sources")
    }

    @Test fun devices() {
        show(page = SettingsPage.Devices)
        row("Sync now").assertExists()
        shot("devices")
        row("Disconnect").assertDoesNotExist()
        row("More").performClick()
        row("Disconnect").assertExists()
    }

    @Test fun recommendations() {
        Home.hook = { _, _, _ -> throw HomeError(404, "Older home") }
        rule.runOnUiThread { Recommendations.configure(on = true) }
        try {
            show(page = SettingsPage.Recommendations)
            row("At home and on this phone").assertExists()
            row("At home only").assertExists()
            shot("recommendations")
            row("More").performClick()
            row("Explore similar artists").assertExists()
        } finally {
            rule.runOnUiThread { Recommendations.configure(on = false) }
            Fixtures.awaitProfileIdle()
            Home.hook = null
        }
    }

    private fun eq(theme: String, name: String) {
        Sound.useGains(floatArrayOf(4f, 2f, -1.5f, 0f, 3f, 5f))
        try {
            show(theme, SettingsPage.Sound)
            list.performScrollToNode(hasText("Custom"))
            shot(name)
        } finally { Sound.useGains(FloatArray(6)) }
    }

    @Test fun eqOled() = eq("oled", "eq")
    @Test fun eqLight() = eq("light", "eq-light")

    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi", fontScale = 2.0f)
    @Test fun germanLargestFont() {
        show(page = SettingsPage.Appearance)
        list.performScrollToNode(hasText("Nirgends Coverlicht", substring = true))
        shot("de-largest")
    }

    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi", fontScale = 2.0f)
    @Test fun germanLargestFontLower() {
        show()
        list.performScrollToIndex(list.fetchSemanticsNode().config[SemanticsProperties.CollectionInfo].rowCount - 1)
        shot("de-largest-2")
    }
}
