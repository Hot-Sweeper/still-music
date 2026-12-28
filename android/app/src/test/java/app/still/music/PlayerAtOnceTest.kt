package app.still.music

import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Another Still app's card grows into Now Playing (docs/session.md): it is there without its motion, and says when it is drawn. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class PlayerAtOnceTest {
    @get:Rule val rule = createComposeRule()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private val atOnce get() = Intent("app.still.music.PLAYER").putExtra("at_once", true)

    @Before fun setUp() { PlayerShown.open = false; deck.currentId = "night-drive"; deck.durationMs = 214_000 }
    @After fun tearDown() { PlayerShown.open = false }

    private fun start(open: Boolean) {
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, "oled", open) { ui = it } }
    }

    @Test fun aColdStartHasItInTheFirstFrame() {
        rule.mainClock.autoAdvance = false
        start(true)
        assertEquals(1f, ui.expand.value, 0f)
        rule.mainClock.autoAdvance = true
        rule.waitUntil(10_000) { PlayerShown.open }
    }

    @Test fun withNoSongThereIsNoEmptyPlayer() {
        deck.currentId = "not-in-the-library"
        start(true)
        rule.runOnUiThread { ui.showPlayer(atOnce) }
        rule.waitForIdle()
        assertEquals(0f, ui.expand.value, 0f)
        assertFalse(PlayerShown.open)
    }

    @Test fun aRunningAppJumpsThereAndSaysWhenItIsOpenAndWhenNot() {
        start(false)
        rule.waitForIdle()
        assertFalse(PlayerShown.open)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { ui.showPlayer(Intent("app.still.music.PLAYER")) }
        assertEquals("without it, the usual motion", true, ui.expand.value < 1f)
        // Asked for again on the way: there now, and the motion does not go on.
        rule.runOnUiThread { ui.showPlayer(atOnce) }
        assertEquals(1f, ui.expand.value, 0f)
        rule.mainClock.autoAdvance = true
        rule.waitUntil(10_000) { PlayerShown.open }
        assertEquals(1f, ui.expand.value, 0f)
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(0.98f) } }
        rule.waitUntil(10_000) { !PlayerShown.open }
    }
}
