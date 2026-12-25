package app.still.music

import app.still.kit.*
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import app.still.music.ui.Group
import app.still.kit.LocalStill
import app.still.kit.SettingsTags
import app.still.kit.StillThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Settings, Updates, as a person sees it: up to date, an update ready with What's new, the Go back fold, German. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdatesShotsTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val home = UpdaterTest.TestHome()
    private lateinit var ui: Ui
    private val apk = ByteArray(4096) { it.toByte() }

    @After fun tearDown() = home.close()

    private fun prepare(newer: Boolean, kept: Boolean, notes: List<String>) {
        context.getSharedPreferences("still", Context.MODE_PRIVATE).edit().remove("update-auto").commit()
        context.cacheDir.listFiles { f -> f.name.startsWith("update") }?.forEach { it.delete() }
        val keptDir = File(context.filesDir, "updates").apply { deleteRecursively() }
        File(context.filesDir, "whatsnew").deleteRecursively()
        WhatsNew.close()
        if (kept) {
            keptDir.mkdirs()
            File(keptDir, "previous.apk").writeBytes(apk)
            File(keptDir, "previous.json").writeText(JSONObject().put("versionCode", BuildConfig.VERSION_CODE - 1).put("versionName", "0.6.9").toString())
        }
        val code = BuildConfig.VERSION_CODE + if (newer) 1 else 0
        home.apk = apk
        home.manifest = JSONObject().put("versionCode", code).put("versionName", "0.8.0").put("sha256", Updates.sha256(apk)).put("size", apk.size)
            .apply { if (notes.isNotEmpty()) put("notes", JSONArray(notes)) }.toString()
        val platform = UpdaterTest.FakePlatform(context.packageName).apply { apkCode = code.toLong() }
        val up = Updater(context, platform, { it() }, { "${home.base}/app/still-music.json" })
        StillMusicApp.instance.updater = up
        up.cameToFront()
        up.check()
    }

    private fun show(theme: String, name: String, head: String = "Theme", fold: String? = null) {
        rule.setContent { StillMusicUi(FakeDeck(), Fixtures.load(), theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.Settings) }
        rule.waitForIdle()
        val list = { rule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and (hasAnyDescendant(hasText(head, substring = true)) or hasAnyDescendant(hasText("Updates")))).onLast() }
        val toEnd = { list().performScrollToIndex(list().fetchSemanticsNode().config[SemanticsProperties.CollectionInfo].rowCount - 1) }
        toEnd()
        if (fold != null) {
            rule.onAllNodes(hasText(fold)).onLast().performClick()
            rule.mainClock.advanceTimeBy(600)
            rule.waitForIdle()
            toEnd()
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    /** This version's What's new as an update would have kept it: the 0.8.0 notes (a fixed copy) and the release.s pictures. */
    private fun keepReleaseNotes() {
        val dir = WhatsNew.dir(context, BuildConfig.VERSION_CODE).apply { deleteRecursively(); mkdirs() }
        File("src/test/resources/whatsnew-0.8.0.json").copyTo(File(dir, "whatsnew.json"))
        File("../../release/whatsnew").listFiles()!!.forEach { it.copyTo(File(dir, it.name)) }
        context.getSharedPreferences("still", Context.MODE_PRIVATE).edit().putInt("whatsnew-seen", BuildConfig.VERSION_CODE).commit()
    }

    private fun sheet(theme: String, name: String, scrollTo: String? = null) {
        prepare(newer = false, kept = false, notes = emptyList())
        keepReleaseNotes()
        rule.setContent { StillMusicUi(FakeDeck(), Fixtures.load(), theme) { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { WhatsNew.open(context) }
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        if (scrollTo != null) rule.onNode(androidx.compose.ui.test.hasTestTag(scrollTo)).performScrollTo()
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
        rule.runOnUiThread { WhatsNew.close() }
    }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun whatsNewOled() = sheet("oled", "whatsnew-1-oled")

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun whatsNewOledGroups() = sheet("oled", "whatsnew-2-oled-groups", scrollTo = "wn-changed")

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun whatsNewLight() = sheet("light", "whatsnew-3-light")

    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
    @Test fun whatsNewGerman() = sheet("oled", "whatsnew-4-de", scrollTo = "wn-removed")

    /** The Updates row opens it again, and all three groups are there. */
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun opensFromTheUpdatesRow() {
        prepare(newer = false, kept = false, notes = emptyList())
        keepReleaseNotes()
        rule.setContent { StillMusicUi(FakeDeck(), Fixtures.load(), "oled") { ui = it } }
        rule.waitForIdle()
        rule.runOnUiThread { ui.push(Route.Settings) }
        rule.waitForIdle()
        val list = { rule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and (hasAnyDescendant(hasText("Theme")) or hasAnyDescendant(hasText("Updates")))).onLast() }
        list().performScrollToIndex(list().fetchSemanticsNode().config[SemanticsProperties.CollectionInfo].rowCount - 1)
        org.junit.Assert.assertNull(WhatsNew.shown)
        // The row names the installed version (the kit's Updates group): notes are kept per installed version.
        rule.onAllNodes(hasText("What changed in ${BuildConfig.VERSION_NAME}")).onLast().performClick()
        rule.mainClock.advanceTimeBy(1500)
        rule.waitForIdle()
        org.junit.Assert.assertNotNull(WhatsNew.shown)
        for (tag in listOf("wn-new", "wn-changed", "wn-removed")) rule.onNode(androidx.compose.ui.test.hasTestTag(tag)).assertExists()
        rule.onNode(hasText("Continue")).assertExists()
        rule.onNode(hasText("Continue")).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        org.junit.Assert.assertNull(WhatsNew.shown)
    }

    private fun checkInstall(progress: Float?, notes: List<String>, name: String) {
        var taps = 0
        rule.setContent {
            StillThemed("oled") {
                Box(Modifier.background(LocalStill.current.canvas)) {
                    Group(StillMusicApp.text(R.string.updates)) {
                        UpdateReadyRow(UpdateInfo("Still Music", BuildConfig.VERSION_NAME, progress = progress), UpdateOffer("0.9.10", notes)) { taps++ }
                    }
                }
            }
        }
        val words = rule.onNodeWithTag(SettingsTags.WORDS, true).fetchSemanticsNode().boundsInRoot
        val pill = rule.onNodeWithTag(SettingsTags.CONTROL, true).fetchSemanticsNode().boundsInRoot
        assertTrue(words.right < pill.left)
        assertEquals(words.center.y, pill.center.y, 1f)
        assertTrue(pill.height <= 40 * rule.density.density)
        if (progress != null) rule.onNode(hasText(StillMusicApp.text(R.string.update_getting, 38), substring = true)).assertExists()
        rule.onRoot().captureRoboImage("$dir/$name.png")
        if (progress == null) {
            rule.onNode(hasText(StillMusicApp.text(R.string.update_install))).performClick()
            assertEquals(1, taps)
        }
    }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun downloading() = checkInstall(.38f, emptyList(), "updates-downloading-oled")

    @Config(qualifiers = "de-w360dp-h780dp-xxhdpi")
    @Test fun narrowDownload() = checkInstall(.38f, listOf("Überblendungen folgen dem Takt"), "updates-downloading-de")

    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    @Test fun longNotes() = checkInstall(null, whatsNew, "updates-long-notes")

    private val whatsNew = listOf("Crossfades follow the beat", "One Updates group, like every Still app", "Search finds live versions")

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun upToDate() { prepare(newer = false, kept = false, notes = emptyList()); show("oled", "updates-1-up-to-date") }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun updateReady() { prepare(newer = true, kept = false, notes = whatsNew); show("oled", "updates-2-ready") }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun updateReadyLight() { prepare(newer = true, kept = true, notes = whatsNew); show("light", "updates-3-ready-light") }

    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun goBackFold() { prepare(newer = false, kept = true, notes = emptyList()); show("oled", "updates-4-go-back", fold = "Go back to the previous version") }

    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
    @Test fun german() {
        prepare(newer = true, kept = true, notes = listOf("Überblendungen folgen dem Takt", "Eine Gruppe für Updates, wie in jeder Still App", "Die Suche findet Live Versionen"))
        show("oled", "updates-5-de", head = "Design", fold = "Zur vorherigen Version zurück")
    }
}
