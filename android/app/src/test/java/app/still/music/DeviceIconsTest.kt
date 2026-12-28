package app.still.music

import android.os.Looper
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.kit.StillGlyph
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import app.still.music.ui.deviceGlyph
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

/** An icon of your own for a device, as on the computer (server/test/device-icons.test.mjs): the same names, the home's word, the picker. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DeviceIconsTest {
    @get:Rule val rule = createComposeRule()

    /** The sync a pick starts ends before the next test: Sync is one for all of them. */
    @After fun back() {
        val until = System.currentTimeMillis() + 5000
        do { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) } while (Sync.busy && System.currentTimeMillis() < until)
        Home.hook = null
        DeviceIcons.clear()
    }

    private fun said(vararg p: Pair<String, String>) = JSONObject().apply { for ((k, icon) in p) put(k, JSONObject().put("icon", icon).put("at", 5)) }

    @Test fun oneDeviceHoweverItsNameIsWritten() {
        for (n in listOf("space-station", "Space Station", "SPACE_STATION.local", " space  station ")) assertEquals("space station", DeviceIcons.key(n))
        assertEquals("home", DeviceIcons.key("*home"))
    }

    @Test fun everyIconCanBeDrawn() {
        for (id in DeviceIcons.ICONS) assertNotNull(id, StillGlyph.of(id))
        assertEquals(24, DeviceIcons.ICONS.toSet().size)
    }

    @Test fun thePickWinsAndAnUnknownOneIsAsNone() {
        DeviceIcons.take(said("studio" to "castle", "pixel 9" to "rocket", "den" to ""), null)
        assertEquals(StillGlyph.of("castle"), deviceGlyph("laptop", "airpods", "x", "Studio"))
        assertEquals(StillGlyph.of("phone"), deviceGlyph("phone", null, "y", "Pixel 9"))
        assertNull(DeviceIcons.of("Den"))
    }

    @Test fun anOlderHomeTakesNothingFromWhatWaits() {
        Home.hook = { _, _, _ -> throw HomeError(0, "away") }
        DeviceIcons.pick("studio", "car")
        val sent = DeviceIcons.outgoing()
        assertEquals("car", sent!!.getJSONObject("studio").getString("icon"))
        DeviceIcons.take(null, sent)
        assertNotNull("goes again", DeviceIcons.outgoing())
        // The home has an older word for it while the pick is on its way: the pick stays.
        DeviceIcons.take(said("studio" to "bike"), null)
        assertEquals("car", DeviceIcons.of("Studio"))
        DeviceIcons.take(said("studio" to "car"), sent)
        assertNull(DeviceIcons.outgoing())
        DeviceIcons.take(said("studio" to "tv"), null)
        assertEquals("tv", DeviceIcons.of("Studio"))
    }

    @Test fun eachDeviceOnce() {
        val paired = JSONArray("""[{"device":"SM-S1","name":"Pocket","you":true},{"device":"desk","name":"Desk","kind":"computer"},{"device":"Old phone","name":"Old phone","kind":null}]""")
        val rows = DeviceIcons.rows("Attic", Device("me", "Pocket", "phone"), paired, listOf(Device("d", "Desk", "laptop"), Device("me", "Pocket", "phone")))
        assertEquals(listOf("*home", "pocket", "desk", "old phone"), rows.map { it.key })
        assertEquals("laptop", rows[2].kind)
        assertEquals("", rows[3].kind)
    }

    @Test fun pickedInSettingsItGoesHome() {
        val bodies = CopyOnWriteArrayList<JSONObject>()
        Home.hook = { route, _, body ->
            when {
                route == "/api/devices" -> JSONObject().put("devices", JSONArray("""[{"device":"desk","name":"Desk","kind":"computer"}]"""))
                route == "/api/changes" -> { bodies += JSONObject(body.toString()); JSONObject() }
                route.startsWith("/api/library") -> JSONObject().put("rev", 1).put("icons", bodies.lastOrNull()?.optJSONObject("icons") ?: JSONObject())
                else -> JSONObject()
            }
        }
        var ui: Ui? = null
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(FakeDeck(), lib, Sound.theme) { ui = it } }
        rule.runOnIdle { ui!!.push(Route.Settings); ui!!.push(Route.Preferences(SettingsPage.Devices)) }
        rule.waitUntil(5000) { rule.waitForIdle(); runCatching { rule.onNodeWithTag("settings-list").performScrollToNode(hasText("Desk")) }.isSuccess }
        val row = rule.onNode(hasAnyAncestor(hasTestTag("settings-list")) and hasText("Desk") and hasClickAction())
        row.performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodes(isRoot()).fetchSemanticsNodes().indices.last().let { rule.onAllNodes(isRoot())[it].captureRoboImage("${System.getProperty("still.shots") ?: "build/shots"}/device-icons-pick.png") }
        rule.onNodeWithContentDescription(StillMusicApp.text(R.string.icons_castle)).performClick()
        rule.waitUntil(5000) { rule.waitForIdle(); bodies.any { it.optJSONObject("icons")?.optJSONObject("desk")?.optString("icon") == "castle" } }
        assertEquals("castle", DeviceIcons.of("Desk"))
        rule.waitUntil(5000) { rule.waitForIdle(); DeviceIcons.outgoing() == null }
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodes(isRoot())[0].captureRoboImage("${System.getProperty("still.shots") ?: "build/shots"}/device-icons-rows.png")
        assertTrue(rule.onAllNodes(hasText("Desk")).fetchSemanticsNodes().isNotEmpty())
    }
}
