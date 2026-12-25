package app.still.kit

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.file.Files

/** What's new names the app and always has something on top: the version's own picture, else the app's mark (DESIGN.md, What's new). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w384dp-h832dp-xhdpi")
class WhatsNewTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun many(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun theMarkStandsWhereAVersionBringsNoPicture() {
        val dir = Files.createTempDirectory("still-whatsnew").toFile()
        try {
            dir.resolve("a.png").outputStream().use { Bitmap.createBitmap(16, 10, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            fun notes(more: String) = WhatsNewNotes.parse("""{"version":"0.9.24","summary":"Smaller repairs"$more}""", dir)!!
            val plain = notes(""","new":[{"title":"Moods","line":"One line"}]""")
            var shown by mutableStateOf<WhatsNewNotes?>(plain)
            var named by mutableStateOf(true)
            rule.setContent { StillThemed("oled", packs = null) { if (named) WhatsNewSheet(shown, "Still Test", { Box(Modifier.size(72.dp)) }) {} else WhatsNewSheet(shown) {} } }
            fun now(n: WhatsNewNotes) { rule.runOnUiThread { shown = n }; rule.waitForIdle() }
            // TalkBack passes the mark by, so it is looked for by its place.
            fun place() = rule.onAllNodes(hasTestTag("wn-mark"), useUnmergedTree = true).fetchSemanticsNodes().size
            now(plain)
            assertEquals(1 to 1, place() to many("Still Test 0.9.24"))
            now(notes(""))
            assertEquals("only a summary", 1, place())
            now(notes(""","new":[{"title":"Moods","line":"One line","media":{"src":"a.png","alt":"Moods"}}]"""))
            assertEquals("its own picture", 0, place())
            now(notes(""","new":[{"title":"Moods","line":"One line","demo":"switch"}]"""))
            assertEquals("something to try", 0, place())
            rule.runOnUiThread { named = false; shown = plain }
            rule.waitForIdle()
            assertEquals("an app that gives neither", 0 to 1, place() to many("0.9.24"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun sinceInWords() {
        val now = 1_800_000_000_000L
        var ago by mutableStateOf(0L)
        rule.setContent { StillThemed("oled", packs = null) { InfoRow(null, since(now - ago, now) ?: "", since(null, now) ?: "never") } }
        fun said(ms: Long): String { rule.runOnUiThread { ago = ms }; rule.waitForIdle(); return listOf("just now", "2 min ago", "5 h ago", "yesterday", "3 days ago").single { many(it) == 1 } }
        val hour = 3_600_000L
        assertEquals(listOf("just now", "2 min ago", "5 h ago", "yesterday", "3 days ago"), listOf(0L, hour / 30, 5 * hour, 24 * hour, 72 * hour).map(::said))
        assertTrue(many("never") == 1)
    }
}
