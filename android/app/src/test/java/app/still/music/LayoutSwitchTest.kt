package app.still.music

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchAt
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.pagesOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings, Navigation: every layout to every other, from Home's Settings, from Library with a page open on it,
 * and with search open. A phone can lay the pager out between the new layout and the next composition (a
 * layout pass in the same frame as the tap): the pager then counts the new layout's pages, so its keys and
 * pages must come from the same layout. Three tabs from two pages crashed there ("Key Home was already used").
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class LayoutSwitchTest(private val from: NavLayout, private val to: NavLayout, private val where: String) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} to {1}, {2}")
        fun params(): List<Array<Any>> = NavLayout.entries.flatMap { a ->
            NavLayout.entries.filter { it != a }.flatMap { b -> listOf("settings", "library", "search").map { arrayOf<Any>(a, b, it) } }
        }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View

    /** A layout pass now, before anything recomposes: what a phone's frame can do right after the tap. */
    private fun layoutNow() {
        view.requestLayout()
        view.measure(View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(view.height, View.MeasureSpec.EXACTLY))
        view.layout(view.left, view.top, view.right, view.bottom)
    }

    @Test fun aLayoutPassBeforeTheNextCompositionKeepsEveryPageItsOwn() {
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.artist("Neon Harbor")))
        deck.currentId = "night-drive"; deck.durationMs = 214_000
        Nav.use(from)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread {
            when (where) {
                "settings" -> ui.push(Route.Settings)
                "library" -> ui.select(Page.Library)
                "search" -> ui.openSearch(SearchAt.Top)
            }
        }
        rule.waitForIdle()
        if (where == "library") { rule.runOnUiThread { ui.push(Route.AllSongs) }; rule.waitForIdle() }
        val was = ui.page

        rule.runOnUiThread {
            ui.useLayout(to)
            layoutNow()
        }
        rule.waitForIdle()
        assertEquals(to, Nav.layout)
        assertEquals(pagesOf(to), ui.pages)
        // The same page stays on screen when the new layout has it (search over a page closes).
        assertEquals(if (was in pagesOf(to)) was else Page.Home, ui.page)
        for (p in ui.tabs.layoutInfo.visiblePagesInfo) assertEquals(pagesOf(to)[p.index], p.key)

        // And back again, then forward: no state from the way there is left over.
        rule.runOnUiThread { ui.useLayout(from); layoutNow() }
        rule.waitForIdle()
        rule.runOnUiThread { ui.useLayout(to); layoutNow() }
        rule.waitForIdle()
        assertEquals(pagesOf(to), ui.pages)
    }
}
