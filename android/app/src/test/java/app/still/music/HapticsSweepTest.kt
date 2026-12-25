package app.still.music

import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Every control in Settings answers in the hand (still-ecosystem DESIGN.md, Haptics): each row, switch, choice and
 * slider on every page asks for a haptic. A row taps as the finger lands (pressed and let go without a click here, so
 * nothing opens); a switch or a choice ticks when it changes (flipped and flipped back); a slider ticks along its track.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h2400dp-xxhdpi")
class HapticsSweepTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var view: View
    private lateinit var ui: Ui

    private fun last() = shadowOf(view).lastHapticFeedbackPerformed()
    /** Also moves the system clock on: the kit drops a tap within 30 ms of the last one (Pulse), and Robolectric's clock stands still. */
    private fun clear() { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(500)); view.performHapticFeedback(-1) }
    /** The clock is driven by hand: a held press may animate for as long as it is held. A list shows a press after its tap timeout (100 ms). */
    private fun idle(ms: Long = 400) { rule.mainClock.advanceTimeBy(ms); rule.waitForIdle() }

    @Before fun setUp() { Sound.useHaptics(true) }
    @After fun reset() { Sound.useHaptics(true) }

    private fun label(n: SemanticsNode): String {
        val c = n.config
        val own = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
            ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        val inner = n.children.firstNotNullOfOrNull { ch ->
            ch.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") ?: ch.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        }
        return own ?: inner ?: "node ${n.id}"
    }

    private fun open(page: SettingsPage?) {
        rule.runOnIdle { ui.push(Route.Settings); if (page != null) ui.push(Route.Preferences(page)) }
        idle()
    }

    /** What stays quiet on [page]: "page: label (how)". */
    private fun sweep(page: SettingsPage?): List<String> {
        val silent = mutableListOf<String>()
        open(page)
        val where = page?.name ?: "Settings"
        val matcher = hasClickAction() and !hasSetTextAction()
        val count = rule.onAllNodes(matcher).fetchSemanticsNodes().size
        for (i in 0 until count) {
            val all = rule.onAllNodes(matcher)
            val nodes = all.fetchSemanticsNodes()
            if (i >= nodes.size) break
            val n = nodes[i]
            val node: SemanticsNodeInteraction = all[i]
            val role = n.config.getOrNull(SemanticsProperties.Role)
            val toggles = role == Role.Switch || role == Role.Checkbox || n.config.getOrNull(SemanticsProperties.ToggleableState) != null
            val name = label(n)
            if (n.boundsInRoot.isEmpty || n.config.getOrNull(SemanticsProperties.Disabled) != null) continue
            clear()
            when {
                toggles -> {
                    // Flipped and flipped back: Haptics itself answers only as it comes on (hapticsAnswersOnlyAsItComesOn).
                    node.performClick(); idle()
                    val first = last()
                    clear(); runCatching { rule.onAllNodes(matcher)[i].performClick() }; idle()
                    if (first == -1 && last() == -1) silent += "$where: $name (switch)"
                }
                role == Role.RadioButton || role == Role.Tab -> {
                    // A choice already chosen stays quiet on purpose; another one ticks when it changes.
                    if (n.config.getOrNull(SemanticsProperties.Selected) == true) continue
                    node.performTouchInput { down(center) }; idle(200)
                    val pressed = last()
                    node.performTouchInput { cancel() }; idle()
                    if (pressed == -1) {
                        clear(); node.performClick(); idle()
                        if (last() == -1) silent += "$where: $name (choice)"
                        open(page)
                    }
                }
                else -> {
                    node.performTouchInput { down(center) }; idle(200)
                    val pressed = last()
                    runCatching { node.performTouchInput { cancel() } }; idle()
                    if (pressed == -1) {
                        // Some rows answer on the click instead (a confirm, a tick that opens a list).
                        clear(); node.performClick(); idle()
                        if (last() == -1) silent += "$where: $name (press and click)"
                        open(page)
                    }
                }
            }
        }
        // Sliders: a step along the track.
        val sliders = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNodes().size
        for (i in 0 until sliders) {
            val s = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))[i]
            val name = label(s.fetchSemanticsNode())
            // The equaliser's bands answer on the curve, a dot held then dragged: EqCurveTest feels those.
            if (name.endsWith(" band")) continue
            clear()
            s.performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(width * 0.15f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(width * 0.15f, 0f)); up() }
            idle()
            if (last() == -1) silent += "$where: $name (slider)"
        }
        return silent
    }

    /** Turning Haptics on answers with one buzz, the proof that it works; turning it off stays silent. */
    @Test fun hapticsAnswersOnlyAsItComesOn() {
        rule.mainClock.autoAdvance = false
        rule.setContent { view = LocalView.current; StillMusicUi(FakeDeck(), Fixtures.load(), Sound.theme) { ui = it } }
        idle(1000)
        open(null)
        val row = rule.onNode(androidx.compose.ui.test.hasText(StillMusicApp.text(R.string.haptics)) and hasClickAction())
        clear()
        row.performClick(); idle()
        assertFalse(Sound.haptics)
        assertEquals("off: silent", -1, last())
        clear()
        row.performClick(); idle()
        assertTrue(Sound.haptics)
        assertEquals("on: one buzz", app.still.kit.Tactile.constant(app.still.kit.Tap.On), last())
    }

    @Test fun everyControlInSettingsAsksForAHaptic() {
        rule.mainClock.autoAdvance = false
        rule.setContent { view = LocalView.current; StillMusicUi(FakeDeck(), Fixtures.load(), Sound.theme) { ui = it } }
        idle(1000)
        val silent = (listOf<SettingsPage?>(null) + SettingsPage.entries).flatMap { page ->
            runCatching { sweep(page) }.getOrElse { listOf("${page?.name ?: "Settings"}: sweep failed (${it.message?.take(120)})") }
        }
        println("HapticsSweep silent:\n" + silent.joinToString("\n"))
        assertTrue("Silent controls:\n" + silent.joinToString("\n"), silent.isEmpty())
    }
}
