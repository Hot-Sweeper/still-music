package app.still.music

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.GemButton
import app.still.music.ui.GemGlyph
import app.still.music.ui.GemPlay
import app.still.kit.LocalStill
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.gemRing
import app.still.kit.theme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The like as frame strips (the turn, rock and ring), OLED and light, and in place on the screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class GemShotsTest {
    @get:Rule val rule = createComposeRule()
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/gem"
    private val frames = listOf(0f, 120f, 410f, 590f, 820f)

    /** One moment held at [ms]: Now Playing's gem (48 dp button, 26 dp stone) or a row's (17 dp, its ring sized for 30 dp). */
    @Composable
    private fun Frame(ms: Float, row: Boolean, on: Boolean, back: Brush?) {
        val th = LocalStill.current
        val play = remember { GemPlay() }
        LaunchedEffect(ms) { play.hold(on, ms) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(62.dp).then(if (back != null) Modifier.background(back) else Modifier), contentAlignment = Alignment.Center) {
                if (row) Box(Modifier.size(24.dp, 48.dp).gemRing(play, th.c.text, box = 30.dp), contentAlignment = Alignment.Center) { GemGlyph(on, th.c.text, 17.dp, play) }
                else GemButton(on, play, {}, th.c.text)
            }
            BasicText("${ms.toInt()} ms", style = TextStyle(color = th.c.muted, fontSize = 10.sp))
        }
    }

    private fun strip(name: String, back: Brush? = null, on: Boolean = true) {
        val dark = name != "light"
        rule.setContent {
            CompositionLocalProvider(LocalStill provides theme(name, dark)) {
                val th = LocalStill.current
                Column(Modifier.background(th.canvas).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in listOf(false, true)) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        val times = if (on) frames else listOf(0f, 40f, 80f, 120f, 180f, 240f)
                        for (ms in times) Frame(ms, row, on, back)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun oled() { strip("oled"); rule.onRoot().captureRoboImage("$dir/gem-oled.png") }

    @Test fun dark() { strip("dark"); rule.onRoot().captureRoboImage("$dir/gem-dark.png") }

    @Test fun light() { strip("light"); rule.onRoot().captureRoboImage("$dir/gem-light.png") }

    /** On a colourful light like Now Playing's: the ring in the gem's own colour still reads. */
    @Test fun onCoverLight() {
        strip("oled", Brush.linearGradient(listOf(Color(0xFF7048E8), Color(0xFF1A1033), Color(0xFFE8590C))))
        rule.onRoot().captureRoboImage("$dir/gem-cover-light.png")
    }

    @Test fun unlike() { strip("oled", on = false); rule.onRoot().captureRoboImage("$dir/gem-unlike-oled.png") }

    /** The moment in place, 300 ms in: Now Playing's gem, then a row of All songs liked from elsewhere. */
    private fun inPlace(theme: String) {
        val deck = FakeDeck()
        val lib = Fixtures.load()
        deck.currentId = "paper-moons"
        deck.durationMs = 187_000
        lateinit var ui: Ui
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnIdle { ui.push(Route.AllSongs) }
        rule.waitForIdle()
        rule.runOnIdle { ui.scope.launch { ui.expand.snapTo(1f) } }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { lib.toggleLike("paper-moons") }
        rule.mainClock.advanceTimeBy(300)
        rule.onRoot().captureRoboImage("$dir/now-playing-300ms-$theme.png")
        rule.mainClock.advanceTimeBy(1500)
        rule.runOnUiThread { ui.scope.launch { ui.expand.snapTo(0f) } }
        rule.mainClock.advanceTimeBy(1500)
        rule.runOnUiThread { lib.toggleLike("copper-sky") }
        rule.mainClock.advanceTimeBy(300)
        rule.onRoot().captureRoboImage("$dir/rows-300ms-$theme.png")
        rule.mainClock.autoAdvance = true
    }

    @Test fun inPlaceOled() = inPlace("oled")

    @Test fun inPlaceLight() = inPlace("light")
}
