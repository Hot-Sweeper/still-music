package app.still.music

import app.still.kit.*
import android.content.Context
import android.provider.Settings
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.kit.SwitchTags
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SwipeBackTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private lateinit var view: View
    private val deck = FakeDeck()
    private val slide get() = ui.slides.getValue(Page.Home).value

    private fun show(route: Route = Route.Settings, theme: String = "oled") {
        Nav.use(NavLayout.Swipe)
        val library = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, library, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(route) }
        rule.waitForIdle()
    }

    private fun drag(fraction: Float) = rule.onRoot().performTouchInput {
        down(Offset(width * 0.22f, height * 0.07f))
        repeat(10) { moveBy(Offset(width * fraction / 10f, 0f), 32) }
    }

    private fun release() {
        rule.onRoot().performTouchInput { moveBy(Offset.Zero, 120); up() }
        rule.waitForIdle()
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun settingsFollowsTheFingerThenCommitsByDistance() {
        show()
        drag(0.42f)
        assertEquals(0.42f, slide, 0.002f)
        rule.onRoot().captureRoboImage("${System.getProperty("still.shots")}/settings-swipe-back-oled.png")
        release()
        assertEquals(listOf(Route.Home), ui.stack().toList())
        assertEquals(0f, slide, 0f)
    }

    @Test fun aShortFlickPopsOnlyTheTopRoute() {
        show(Route.Albums, "light")
        rule.runOnUiThread { ui.push(Route.Album("Orbit|Mara Vale")) }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.3f, height * 0.07f), Offset(width * 0.48f, height * 0.07f), 100) }
        rule.waitForIdle()
        assertEquals(listOf(Route.Home, Route.Albums), ui.stack().toList())
    }

    @Test fun broughtBackBelowTheThresholdSpringsHome() {
        Sound.useHaptics(true)
        show(theme = "dark")
        drag(0.33f)
        assertEquals(Tactile.constant(Tap.Arm), shadowOf(view).lastHapticFeedbackPerformed())
        view.performHapticFeedback(-1)
        rule.onRoot().performTouchInput { moveBy(Offset(-width * 0.08f, 0f), 80) }
        assertEquals(Tactile.constant(Tap.Arm), shadowOf(view).lastHapticFeedbackPerformed())
        assertEquals(0.25f, slide, 0.002f)
        release()
        assertEquals(Route.Settings, ui.stack().last())
        assertEquals(0f, slide, 0f)
    }

    @Test fun cancellationPastTheThresholdDoesNotPop() {
        show()
        drag(0.4f)
        rule.onRoot().performTouchInput { cancel() }
        rule.waitForIdle()
        assertEquals(Route.Settings, ui.stack().last())
        assertEquals(0f, slide, 0f)
    }

    @Test fun canCatchTheClosingSpringAndPullThePageBack() {
        show()
        drag(0.31f)
        rule.mainClock.autoAdvance = false
        release()
        rule.mainClock.advanceTimeBy(48)
        assertTrue(slide in 0.32f..0.95f)
        rule.onRoot().performTouchInput {
            down(Offset(width * 0.9f, centerY))
            moveBy(Offset(-width * 0.8f, 0f), 160)
        }
        rule.mainClock.autoAdvance = true
        release()
        assertEquals(Route.Settings, ui.stack().last())
        assertEquals(0f, slide, 0f)
    }

    @Config(qualifiers = "w412dp-h640dp-xxhdpi")
    @Test fun diagonalScrollMovesOnlyTheList() {
        show()
        val title = rule.onNodeWithText("Theme")
        val before = title.fetchSemanticsNode().boundsInRoot.top
        rule.onRoot().performTouchInput {
            down(Offset(width * 0.25f, height * 0.66f))
            repeat(12) { moveBy(Offset(width * 0.009f, -height * 0.015f), 20) }
        }
        assertEquals(0f, slide, 0f)
        assertTrue(title.fetchSemanticsNode().boundsInRoot.top < before)
        release()
        assertEquals(Route.Settings, ui.stack().last())
    }

    @Test fun knobSlidesButSwipingItsLabelGoesBack() {
        Nav.useLibAlbums(false)
        try {
            show()
            rule.onNode(hasText("Library") and hasClickAction()).performClick()
            rule.onNodeWithText("More").performClick()
            val label = rule.onNodeWithText("Albums in your library")
            label.performScrollTo()
            val albumRow = hasClickAction() and hasAnyDescendant(hasText("Albums in your library"))
            rule.onNode(hasTestTag(SwitchTags.KNOB) and hasAnyAncestor(albumRow), useUnmergedTree = true).performTouchInput {
                down(center)
                repeat(12) { moveBy(Offset(2f * density, 0f), 16) }
                up()
            }
            rule.waitForIdle()
            assertTrue(Nav.libAlbums)
            assertEquals(0f, slide, 0f)
            assertEquals(Route.Preferences(SettingsPage.Library), ui.stack().last())
            label.performTouchInput { swipe(Offset(width * 0.2f, centerY), Offset(width * 0.7f, centerY), 800) }
            rule.waitForIdle()
            assertTrue(Nav.libAlbums)
            assertEquals(Route.Settings, ui.stack().last())
        } finally { Nav.useLibAlbums(true) }
    }

    @Test fun leftStripWinsEvenForASlowPullOnASong() {
        show(Route.AllSongs)
        val y = rule.onAllNodes(hasText("Low Tide"))[0].fetchSemanticsNode().boundsInRoot.center.y
        rule.onRoot().performTouchInput { pullRow(1, Offset(20f * density, y)) }
        rule.waitForIdle()
        assertFalse(deck.calls.any { it.startsWith("playNext") })
        assertEquals(Route.Home, ui.stack().last())
    }

    @Test fun reducedMotionStillGoesBackWithoutTravel() {
        val cr = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val old = Settings.Global.getFloat(cr, scale, 1f)
        try {
            Settings.Global.putFloat(cr, scale, 0f)
            show()
            drag(0.4f)
            assertEquals(0f, slide, 0f)
            release()
            assertEquals(Route.Home, ui.stack().last())
        } finally { Settings.Global.putFloat(cr, scale, old) }
    }

    @Test fun whatsNewClosesOverSettings() {
        show()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = WhatsNew.dir(context, BuildConfig.VERSION_CODE).apply { mkdirs() }
        File(dir, "whatsnew.json").writeText(File("src/test/resources/whatsnew-0.8.0.json").readText())
        rule.runOnUiThread { WhatsNew.open(context) }
        rule.waitForIdle()
        val y = rule.onNodeWithTag("whatsnew").fetchSemanticsNode().boundsInRoot.center.y
        rule.onRoot().performTouchInput { swipe(Offset(width * 0.2f, y), Offset(width * 0.7f, y), 800) }
        rule.waitForIdle()
        assertNull(WhatsNew.shown)
        assertEquals(Route.Settings, ui.stack().last())
    }
}
