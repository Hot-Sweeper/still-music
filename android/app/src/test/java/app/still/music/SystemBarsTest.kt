package app.still.music

import android.content.res.Configuration
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.kit.darkIconsOn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The status and navigation bar icons follow what lies under them, and stay that way: after the theme changes, after
 * a configuration change the activity handles itself (font size, a turn), and after coming back from another app.
 * The bars are the kit's (SystemBars in app.still.kit, called once in ui/App.kt); this checks them in Still Music.
 */
@RunWith(AndroidJUnit4::class)
class SystemBarsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var view: View

    @After fun reset() { Sound.useTheme("oled") }

    private fun bars() = WindowCompat.getInsetsController(rule.activity.window, view)
    /** The clock is driven by hand: the app never stands still (it breathes). */
    private fun idle() { rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
    /** Dark icons on both bars (status, navigation), a few frames on: a change lands over several. */
    private fun icons(): Pair<Boolean, Boolean> { repeat(3) { idle() }; return rule.runOnIdle { bars().isAppearanceLightStatusBars to bars().isAppearanceLightNavigationBars } }
    private fun wipe(light: Boolean) = rule.runOnIdle { bars().isAppearanceLightStatusBars = light; bars().isAppearanceLightNavigationBars = light }

    @Test fun darkIconsOnALightPageOnly() {
        assertTrue("Light", darkIconsOn(Color(0xFFF2F2EE)))
        assertFalse("Dark", darkIconsOn(Color(0xFF050605)))
        assertFalse("OLED", darkIconsOn(Color.Black))
        // A pack's light page in Dark counts too, and Base's sheet dims the light page under it (Player.kt).
        assertTrue("pale pack page", darkIconsOn(Color(0xFFFFE7B0)))
        assertFalse("light page under the sheet", darkIconsOn(Color.Black.copy(alpha = 0.55f).compositeOver(Color(0xFFF2F2EE))))
    }

    @Test fun theBarsFollowTheThemeAndComeBackAfterEveryChange() {
        Sound.useTheme("light")
        rule.mainClock.autoAdvance = false
        rule.setContent { view = LocalView.current; StillMusicUi(FakeDeck(), Fixtures.load(), Sound.theme) {} }
        assertEquals("Light", true to true, icons())

        rule.runOnIdle { Sound.useTheme("oled") }
        assertEquals("OLED", false to false, icons())
        rule.runOnIdle { Sound.useTheme("light") }
        assertEquals("back to Light", true to true, icons())

        // A bigger font, handled by the activity itself: whatever the bars were left as, they are set again.
        wipe(false)
        rule.runOnIdle { view.dispatchConfigurationChanged(Configuration(view.resources.configuration).apply { fontScale = 1.3f }) }
        assertEquals("after a font size change", true to true, icons())

        // Another app or window left its own bars behind; coming back sets them again.
        wipe(false)
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals("after coming back", true to true, icons())
    }
}
