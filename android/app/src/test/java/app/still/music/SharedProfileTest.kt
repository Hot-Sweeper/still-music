package app.still.music

import app.still.kit.*
import android.app.job.JobScheduler
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile
import app.still.music.listen.Models
import app.still.music.listen.SoundSpace
import app.still.music.ui.Route
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class SharedProfileTest {
    @get:Rule val rule = createComposeRule()
    private val dir = System.getProperty("still.shots")
    private val requests = CopyOnWriteArrayList<JSONObject>()
    private val rankings = CopyOnWriteArrayList<JSONObject>()
    private val now = System.currentTimeMillis()
    @Volatile private var interest = 1.5
    private lateinit var ui: Ui
    private val jobs get() = StillMusicApp.instance.getSystemService(JobScheduler::class.java)

    private fun awaitMain(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "Requests: ${requests.size}, waiting: ${SharedProfile.waiting}" }
            Thread.sleep(10)
        }
    }

    private fun start(): Library {
        val lib = Fixtures.load()
        android.provider.Settings.Global.putString(StillMusicApp.instance.contentResolver,
            android.provider.Settings.Global.DEVICE_NAME, "Pixel 10 Pro XL")
        Connect.init(StillMusicApp.instance)
        Home.hook = { route, _, data ->
            when (route) {
                "/api/profile" -> {
                    val body = data as JSONObject
                    requests += body
                    JSONObject().put("seq", body.getLong("seq"))
                        .put("profile", "K7QX-2MPD")
                        .put("devices", JSONArray("""[
                            {"here":true,"name":"${body.getString("name")}","at":$now,"learns":true},
                            {"here":false,"name":"Space Station","at":${now - 5 * 60_000},"learns":true},
                            {"here":false,"name":"Black Pearl","at":${now - 3 * 3_600_000},"learns":false}
                        ]"""))
                        .put("artists", JSONArray("""[["ivy lane",$interest,0],["moby",0,$now],["bad","x",0],["",1,0]]"""))
                        .put("others", JSONArray("""[["night-drive",82,5,7,0.2,true],["paper-moons",46,9,3,0.3,true]]"""))
                }
                "/api/recommend" -> {
                    rankings += data as JSONObject
                    JSONObject().put("scores", JSONArray()).put("picks", JSONArray())
                }
                else -> JSONObject()
            }
        }
        Recommendations.configure(on = true, home = true)
        Profile.saved("satellites", "private-list") { 0 }
        Listening.prepare(lib.now.tracks).byId.getValue("night-drive").z = FloatArray(SoundSpace.VIBES.size).apply {
            this[3] = 2f
            this[18] = 1.5f
        }
        SharedProfile.sync()
        awaitMain { SharedProfile.peers.names.contains("Space Station") }
        return lib
    }

    @After fun reset() {
        Recommendations.configure(on = false)
        SharedProfile.clear(withdraw = false)
        Fixtures.awaitProfileIdle()
        Home.hook = null
        Profile.clock = System::currentTimeMillis
        Toasts.dismiss()
    }

    @Test fun onlyLocalSignalsLeaveAndPeersChangeTheRanking() {
        val lib = start()
        val votes = Recommendations.votes(lib.now)
        assertFalse(votes.byId.getValue("paper-moons").fresh)
        assertTrue(votes.byId.getValue("paper-moons").weight > 1)
        val localPlays = votes.list.sumOf { it.local.plays }
        assertEquals(localPlays + 128, SharedProfile.summary(lib.now).plays)
        val before = requests.size
        SharedProfile.sync()
        awaitMain { requests.size > before }
        val rows = requests.last().getJSONArray("rows")
        val sent = rows.toString()
        assertEquals(localPlays, (0 until rows.length()).sumOf { rows.getJSONArray(it).getInt(1) })
        assertFalse(sent.contains("private-list"))
        assertTrue(sent.contains("satellites"))
        Home.hook = { _, _, _ -> throw HomeError(0, "offline") }
        SharedProfile.sync()
        awaitMain { SharedProfile.waiting }
        assertEquals("K7QX-2MPD", SharedProfile.peers.profile)
        assertEquals(1.5, SharedProfile.peers.artists.getValue("ivy lane").interest, 0.0)
        assertEquals(localPlays + 128, SharedProfile.summary(lib.now).plays)
        Recommendations.configure(on = false)
        assertTrue(SharedProfile.peers.rows.isEmpty())
    }

    @Test fun artistPageAndLiveProfileMergeWithoutEchoingTheDesktop() {
        Profile.clock = { now }
        val lib = start()
        assertEquals("K7QX-2MPD", SharedProfile.peers.profile)
        assertEquals(listOf("Space Station"), SharedProfile.peers.names)
        assertEquals(setOf("ivy lane", "moby"), SharedProfile.peers.artists.keys)
        assertTrue(Profile.downranked(" Moby "))
        assertEquals(0, requests.first().getJSONArray("artists").length())
        val deck = FakeDeck()
        rule.setContent { StillMusicUi(deck, lib, "oled") { ui = it } }
        rule.runOnIdle { ui.push(Route.Artist("Ivy Lane")) }
        rule.waitForIdle()
        assertEquals(.5, Profile.core.artists().getValue("ivy lane").interest, 0.0)

        // No library change and no advance to the 2.5 s timer. Only the peer's looks changed.
        val before = requests.size
        val revision = Recommendations.revision
        interest = 2.0
        Connect.hear("profile", JSONObject())
        awaitMain { SharedProfile.peers.artists["ivy lane"]?.interest == 2.0 }
        assertEquals(before + 1, requests.size)
        assertTrue(Recommendations.revision > revision)
        assertEquals("""[["ivy lane",0.5,0]]""", requests.last().getJSONArray("artists").toString())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
        awaitMain { rankings.any { body ->
            val rows = body.getJSONArray("artists")
            (0 until rows.length()).any {
                val row = rows.getJSONArray(it)
                row.getString(0) == "ivy lane" && row.getDouble(1) == 2.5 && row.length() == 2
            }
        } }

        rule.runOnIdle { ui.push(Route.Settings) }
        rule.onNodeWithText("Recommendations").performClick()
        rule.onNodeWithText("Profile K7QX-2MPD").assertIsDisplayed()
        rule.onNodeWithText("One profile with Space Station.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Pixel 10 Pro XL (this phone), just now", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Space Station, 5 min ago", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Black Pearl, not learning, 3 h ago", substring = true).assertIsDisplayed()
        Profile.clock = { now + 30 * ListeningProfile.DAY }
        assertFalse(Profile.downranked("Moby"))
        rule.onNodeWithText("Learn what I like").performClick()
        rule.onNodeWithText("Profile K7QX-2MPD").assertDoesNotExist()
        assertTrue(SharedProfile.peers.artists.isEmpty())
        assertTrue(Profile.core.events().isEmpty())
    }

    @Test fun lessIsLocalToTheUploaderAndDisablingWithdrawsEverything() {
        Profile.clock = { now }
        start()
        Profile.less("paper-moons", "Ivy Lane")
        SharedProfile.sync()
        awaitMain { requests.last().getJSONArray("artists").length() > 0 }
        assertEquals("""[["ivy lane",0,$now]]""", requests.last().getJSONArray("artists").toString())
        Recommendations.configure(on = false)
        SharedProfile.sync()
        awaitMain { !requests.last().getBoolean("learn") }
        val withdrawal = requests.last()
        assertEquals(0, withdrawal.getJSONArray("rows").length())
        assertEquals(0, withdrawal.getJSONArray("artists").length())
        assertTrue(SharedProfile.peers.devices.isEmpty())
        assertTrue(SharedProfile.peers.profile.isEmpty())
    }

    @Test fun jobsRequireChargingAndUndoKeepsTheActualBytes() {
        val part = File(Listening.dir, Models.ALL.first().local + ".part")
        part.parentFile!!.mkdirs()
        part.writeText("resume")
        start()
        assertNull(jobs.getPendingJob(4749))
        Recommendations.configure(home = false)
        assertTrue(requireNotNull(jobs.getPendingJob(4749)).isRequireCharging)
        Recommendations.configure(home = true)
        assertNull(jobs.getPendingJob(4749))
        assertFalse(Listening.fetch { false })
        awaitMain { Listening.modelBytes > 0 }
        Listening.offerRemoval()
        awaitMain { Toasts.shown?.action != null }
        Toasts.act()
        assertFalse(Listening.removing)
        assertEquals("resume", part.readText())
        Listening.offerRemoval()
        awaitMain { Toasts.shown?.action != null }
        Toasts.dismiss()
        awaitMain { !part.exists() && Listening.modelBytes == 0L }
    }

    private fun capture(theme: String, language: String = "en") {
        val lib = start()
        val deck = FakeDeck()
        rule.setContent { StillMusicUi(deck, lib, theme) { ui = it } }
        rule.runOnIdle { ui.push(Route.Settings) }
        rule.waitForIdle()
        rule.onNodeWithText(StillMusicApp.text(R.string.taste_title)).performClick()
        rule.mainClock.advanceTimeBy(800)
        rule.onNodeWithText(StillMusicApp.text(R.string.profile_code, "K7QX-2MPD")).assertIsDisplayed()
        rule.onNodeWithText(StillMusicApp.text(R.string.profile_device_list)).assertIsDisplayed()
        rule.onNodeWithText(StillMusicApp.text(R.string.profile_device_off, "Black Pearl"), substring = true).assertIsDisplayed()
        if (language == "de") {
            rule.onRoot().captureRoboImage("$dir/learning-de-$theme.png")
            return
        }
        rule.onNodeWithText("At home and on this phone").performClick()
        rule.runOnIdle { assertTrue(Listening.on) }
        rule.onNodeWithText("At home only").performClick()
        rule.runOnIdle { assertFalse(Listening.on) }
        rule.mainClock.advanceTimeBy(800)
        rule.onRoot().captureRoboImage("$dir/learning-$theme.png")
        rule.onNodeWithText("Your profile").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("Top artists")).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(900)
        rule.onRoot().captureRoboImage("$dir/profile-$theme.png")
    }

    @Config(qualifiers = "de-w360dp-h800dp-xxhdpi")
    @Test fun german() = capture("oled", "de")

    @Test fun oled() = capture("oled")
    @Test fun dark() = capture("dark")
    @Test fun light() = capture("light")
}
