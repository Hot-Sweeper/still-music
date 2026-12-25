package app.still.music

import android.app.job.JobScheduler
import android.os.Build
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.kit.sync.PhoneSync
import app.still.kit.sync.PhoneSyncHolder
import app.still.kit.sync.SecretBox
import app.still.kit.sync.StillPhoneSync
import app.still.music.ui.Route
import app.still.music.ui.SettingsPage
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * Settings, Home on the phone: Still Music's own home (the library) first, then the kit's Devices group (packs and
 * settings with the person's other devices) as "Your devices", without a second Home row (still-ecosystem
 * plans/HOME-SYNC.md, Adopting it). Home stays off until a device is connected; below Android 13 the group says
 * sync needs Android 13 and stays off.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class DevicesSettingsTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private val list get() = rule.onNodeWithTag("settings-list")
    private fun inList(title: String) = hasAnyAncestor(hasTestTag("settings-list")) and hasText(title)
    private fun kit(id: Int) = StillMusicApp.instance.getString(id)
    /** Every setting the contract offers packs, but those that stay on the device (`local`). */
    private val packable get() = org.json.JSONObject(Packs.contract(StillMusicApp.instance)!!).getJSONArray("settings").let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("local") }.map { it.getString("key") }.toSet()
    }

    /** Keys kept in plain bytes: Robolectric has no AndroidKeyStore, and these keys are thrown away. */
    private object PlainBox : SecretBox {
        override fun seal(plain: ByteArray) = plain.copyOf()
        override fun open(sealed: ByteArray) = sealed.copyOf()
    }

    private val one = StillPhoneSync::class.java.getDeclaredField("one").apply { isAccessible = true }

    /** The app's PhoneSync as StillPhoneSync.get makes it, with its keys in plain bytes in the app's no backup folder. */
    private fun phoneSync(): PhoneSync {
        one.set(StillPhoneSync, PhoneSyncHolder { c -> PhoneSync(c, PlainBox) })
        return StillPhoneSync.get(StillMusicApp.instance, "still-music", "Still Music") ?: error("no PhoneSync")
    }

    @After fun forget() { one.set(StillPhoneSync, null) }

    private fun show(page: SettingsPage? = SettingsPage.Devices) {
        val deck = FakeDeck()
        val lib = Fixtures.load()
        rule.setContent { StillMusicUi(deck, lib, Sound.theme) { ui = it } }
        rule.runOnIdle { ui.push(Route.Settings) }
        if (page != null) {
            // With a home connected Devices sits low (after Haptics, DESIGN.md's order), where the player may cover it: pressed as TalkBack would.
            rule.onNode(inList(StillMusicApp.text(page.title)) and hasClickAction()).performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            rule.runOnIdle { assertEquals(Route.Preferences(page), ui.stack().last()) }
        }
    }

    private fun top(title: String): Float {
        list.performScrollToNode(hasText(title))
        return rule.onNode(inList(title)).fetchSemanticsNode().boundsInRoot.top
    }

    @Test fun devicesSitUnderMusicsOwnHome() {
        val phone = phoneSync()
        show()
        // The root hands the kit Still Music's contract (from its packs): its settings sync, none is local.
        rule.runOnIdle { assertTrue(packable.isNotEmpty()); assertEquals(packable, phone.config.syncedSettings) }
        // Music's home first (connected in the fixtures: Home: <name>, Sync now), then Your devices with Connect a device.
        val sync = top(StillMusicApp.text(R.string.home_sync))
        val devices = top(StillMusicApp.text(R.string.your_devices))
        val connect = top(kit(app.still.kit.R.string.still_sync_connect))
        assertTrue("Your devices under Music's home rows", sync < devices)
        assertTrue("Connect a device inside Your devices", devices < connect)
        rule.onNode(inList(kit(app.still.kit.R.string.still_sync_connect)) and hasClickAction()).assertExists()
        // One Home on the page: the kit's own Home row stays out (home = false), as on the computer.
        rule.onNode(inList(kit(app.still.kit.R.string.still_sync_home_line))).assertDoesNotExist()
        rule.onNode(inList(kit(app.still.kit.R.string.still_sync_title))).assertDoesNotExist()
    }

    @Test fun homeIsOffUntilConnected() {
        val sync = phoneSync()
        // No device yet: Home is off, so the job that syncs every 6 h is not there and nothing goes on the network.
        assertFalse(sync.status.value.home)
        assertFalse(sync.homeOn)
        assertFalse(sync.status.value.job)
        assertTrue(sync.status.value.devices.isEmpty())
        val jobs = StillMusicApp.instance.getSystemService(JobScheduler::class.java)
        StillPhoneSync.schedule(StillMusicApp.instance, sync.status.value.job)
        // The kit's SyncJob (StillPhoneSync JOB_ID 0x5711) is not scheduled while Home is off.
        assertNull(jobs.getPendingJob(0x5711))
        // Music's own home is not connected either: the index offers Home first with its line, the page finds homes.
        show(page = null)
        rule.runOnIdle { Sync.leave() }
        rule.onNode(inList(StillMusicApp.text(R.string.home_line))).assertExists()
        rule.onNode(inList(StillMusicApp.text(SettingsPage.Devices.title)) and hasClickAction()).performScrollTo().performClick()
        rule.onNode(inList(StillMusicApp.text(R.string.home_find))).assertExists()
        rule.onNode(inList(StillMusicApp.text(R.string.home_sync))).assertDoesNotExist()
        // Connect a device is there to turn it on.
        top(kit(app.still.kit.R.string.still_sync_connect))
    }

    @Test fun androidTwelveSaysSyncNeedsThirteen() {
        val sdk = Build.VERSION.SDK_INT
        // Below Android 13 the kit gives no PhoneSync (Ed25519 arrived in the platform with 13).
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 32)
        try {
            assertFalse(StillPhoneSync.supported)
            assertNull(StillPhoneSync.get(StillMusicApp.instance, "still-music", "Still Music"))
            show()
            top(kit(app.still.kit.R.string.still_sync_needs_13))
            // The notice row cannot be pressed: no Connect sheet, nothing on the network.
            rule.onNode(inList(kit(app.still.kit.R.string.still_sync_connect)) and hasClickAction()).assertDoesNotExist()
            rule.onNode(inList(kit(app.still.kit.R.string.still_sync_later))).assertDoesNotExist()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
    }
}
