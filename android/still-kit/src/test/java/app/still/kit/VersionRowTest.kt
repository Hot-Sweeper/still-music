package app.still.kit

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The version's row says "up to date" only once a check has worked (DESIGN.md, The Settings page). The twin of the updates part of ui/sync/test/settings-page.test.mjs. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w384dp-h832dp-xhdpi")
class VersionRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun upToDateOnlyAfterACheckThatWorked() {
        val none = UpdateInfo("Still Test", "1.2.0")
        var info by mutableStateOf(none)
        rule.setContent { StillThemed("oled", packs = null) { VersionRow(info) {} } }
        fun words(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
        fun many(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
        fun now(i: UpdateInfo): List<Int> {
            rule.runOnUiThread { info = i }
            repeat(2) { rule.mainClock.advanceTimeBy(1000); rule.waitForIdle() }
            return listOf(words(R.string.still_app_version, "Still Test", "1.2.0"), words(R.string.still_app_up_to_date, "Still Test", "1.2.0"), words(R.string.still_update_checking), words(R.string.still_update_unreachable)).map(::many)
        }
        assertEquals("nothing checked: only the version", listOf(1, 0, 0, 0), now(none))
        assertEquals(listOf(1, 0, 1, 0), now(none.copy(checking = true)))
        assertEquals("the check did not work", listOf(1, 0, 0, 1), now(none.copy(unreachable = true)))
        assertEquals("a check worked", listOf(0, 1, 0, 0), now(none.copy(checked = true)))
    }

    private fun words(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private fun many(text: String, part: Boolean = false) = rule.onAllNodes(hasText(text, substring = part), useUnmergedTree = true).fetchSemanticsNodes().size
    private fun top(text: String) = rule.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    /** The states of DESIGN.md's table (The update row's states), as a phone has them. */
    @Test fun theUpdateRowSaysWhatTheSharedTableSays() {
        var checks = 0
        var installs = 0
        val none = UpdateInfo("Still Test", "1.2.0")
        var info by mutableStateOf(none)
        rule.setContent { StillThemed("oled", packs = null) { UpdatesGroup(info, { checks++ }, { installs++ }, {}, {}) } }
        fun now(i: UpdateInfo) { rule.runOnUiThread { info = i }; repeat(2) { rule.mainClock.advanceTimeBy(1000); rule.waitForIdle() } }

        now(none.copy(checked = true, checkedAt = System.currentTimeMillis()))
        val time = rule.onAllNodes(hasText("Checked ", substring = true), useUnmergedTree = true).fetchSemanticsNodes().single().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")
        assertTrue("today: the time, $time", Regex("""Checked \d{1,2}:\d{2}([\s\u202f]?[AP]M)?""").matches(time))
        now(none.copy(checked = true, checkedAt = java.util.GregorianCalendar(2020, 11, 24, 12, 0).timeInMillis))
        assertEquals("another day: the day", 1, many("Checked December 24"))

        now(none.copy(unreachable = true, checkedAt = System.currentTimeMillis()))
        assertEquals(1 to 0, many("Couldn't check for updates") to many("Checked", true))
        rule.onNodeWithText(words(R.string.still_app_version, "Still Test", "1.2.0")).assert(hasNoClickAction())
        rule.onNodeWithText("Try again").performClick()
        assertEquals("Try again looks again", 1, checks)
        now(none.copy(unreachable = true, checking = true))
        assertEquals("looking: no button", 1 to 0, many("Checking") to many("Try again"))

        val offer = none.copy(offer = UpdateOffer("1.3.0", listOf("One", "Two")))
        now(offer.copy(waits = true))
        assertEquals(listOf(1, 1, 1), listOf(many("Update ready, 1.3.0"), many("Installs when you leave Still Test"), many("Install")))
        now(offer.copy(waits = true, problem = "The download stopped."))
        assertEquals("failed", listOf(1, 0, 0, 1), listOf(many("Couldn't finish the update. The download stopped."), many("Installs when you leave", true), many("Install"), many("Try again")))
        rule.onNodeWithText("Try again").performClick()
        assertEquals(1, installs)
        now(offer.copy(problem = ""))
        assertEquals("no reason known", 1, many("Couldn't finish the update"))
        now(offer.copy(problem = "x", progress = 0.38f))
        assertEquals("trying again: it says how far it is", listOf(1, 0, 1), listOf(many("Downloading, 38 %"), many("Couldn't finish", true), many("Install")))
    }

    @Test fun updateByItselfThenWhatsNewThenGoBack() {
        rule.setContent { StillThemed("oled", packs = null) { UpdatesGroup(UpdateInfo("Still Test", "1.2.0", whatsNew = true, previous = "1.1.9"), {}, {}, {}, {}) } }
        val rows = listOf("Still Test 1.2.0", "Update by itself", "What's new", "What changed in 1.2.0", "Go back to the previous version", "1.1.9 is kept on this device")
        assertEquals(rows, rows.sortedBy(::top))
    }

    @Test @Config(qualifiers = "+de")
    fun inGermanToo() {
        var info by mutableStateOf(UpdateInfo("Still Test", "1.2.0", whatsNew = true, previous = "1.1.9", checked = true, checkedAt = java.util.GregorianCalendar(2020, 11, 24, 12, 0).timeInMillis))
        rule.setContent { StillThemed("oled", packs = null) { UpdatesGroup(info, {}, {}, {}, {}) } }
        rule.waitForIdle()
        for (t in listOf("Geprüft 24. Dezember", "Was ist neu", "Was sich in 1.2.0 geändert hat", "1.1.9 ist auf diesem Gerät aufgehoben")) assertEquals(t, 1, many(t))
        rule.runOnUiThread { info = info.copy(checked = false, unreachable = true) }
        rule.waitForIdle()
        for (t in listOf("Konnte nicht nach Updates suchen", "Nochmal versuchen")) assertEquals(t, 1, many(t))
    }

    @Test fun anAppThatCanGoBackShowsItsOwnRowInsteadOfTheFold() {
        rule.setContent { StillThemed("oled", packs = null) { UpdatesGroup(UpdateInfo("Still Test", "1.2.0", previous = "1.1.9"), {}, {}, {}, {}) { SettingsRow(StillGlyph.History, "Really back", null) } } }
        assertEquals(listOf(1, 0), listOf(many("Really back"), many("Go back to the previous version")))
    }
}
