package app.still.music

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.audio.LevelEnvelope
import app.still.music.ui.CoverBounceSetting
import app.still.music.ui.LiveBars
import app.still.music.ui.LiveSeen
import app.still.music.ui.MarkSeen
import app.still.music.ui.StillMark
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Connect owns the clock. No phone player, no local PCM and no Now Playing screen. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class RemoteLevelsTest {
    @get:Rule val rule = createComposeRule()
    private var now = 1_000_000L
    private var seq = 0
    private val desk = JSONObject().put("id", "desk-1234").put("kind", "computer").put("name", "Desk")
    private val shots = ArrayList<Bitmap>()

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        Connect.clock = { now }
        Kicks.reset()
        CoverBounceSetting.use(0f)
        LiveLevels.resetForTest()
        LiveLevels.useRows(true)
        LiveLevels.useMark(true)
        rule.mainClock.autoAdvance = false
    }

    @After fun tearDown() {
        Connect.reset()
        Connect.clock = { System.currentTimeMillis() }
        Kicks.reset()
        CoverBounceSetting.use(1f)
        LiveLevels.resetForTest()
        LiveLevels.useRows(true)
        LiveLevels.useMark(true)
    }

    /** The home clock is 7340 ms ahead. The source sampled its audible position 160 ms ago. */
    private fun report(id: String, pos: Double, playing: Boolean = true) {
        val home = now + 7340
        val s = JSONObject().put("device", desk).put("seq", ++seq).put("track", id)
            .put("queue", JSONArray(listOf(id))).put("qi", 0).put("dur", 16)
            .put("meta", JSONObject().put("id", id).put("title", "Song"))
            .put("pos", pos).put("rate", 1.25).put("at", home - 160).put("playing", playing)
        rule.runOnUiThread {
            Connect.hear("devices", JSONObject().put("devices", JSONArray().put(desk)).put("now", home))
            Connect.hear("session", JSONObject().put("session", s).put("now", home))
        }
    }

    private fun draw() {
        rule.setContent {
            Column(Modifier.background(Color.Black).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                StillMark(Connect.remotePlaying, Color.White, height = 31.dp, here = false)
                LiveBars(Connect.remotePlaying, Color.White, size = 24.dp, here = false)
            }
        }
    }

    private fun loaded(id: String): Track {
        val track = StillMusicApp.instance.library.now.track(id)!!
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(48)
        assertTrue("route $id", Connect.remotePlaying && Connect.remoteTrackId() == id)
        rule.waitUntil(8000) { Kicks.of(track)?.levels != null }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(80)
        assertEquals(2, LiveLevels.watching)
        return track
    }

    /** Read actual Compose draws, including the row and mark's different rest heights. */
    private fun sample(track: Track, seconds: Double): List<Float> {
        val frames = LiveLevels.frames
        rule.mainClock.advanceTimeByFrame()
        shots += rule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals(frames + 1, LiveLevels.frames)
        assertEquals(seconds, Connect.remotePos(), 0.00001)
        val expected = FloatArray(8)
        Kicks.of(track)!!.levels!!.read(seconds, expected)
        val seen = LiveSeen.bars.toList() + MarkSeen.scales.toList()
        for (i in seen.indices) {
            val rest = if (i < 3) LiveLevels.REST else 0.4f
            assertEquals("band $i at $seconds", rest + (1f - rest) * expected[i], seen[i], 0.0001f)
        }
        println("${track.id} at $seconds s: ${seen.map { (it * 100).toInt() }}")
        return seen
    }

    @Test fun remoteStreamFollowsTheAudibleSongAcrossSeekPauseAndPreview() = withSongStream { requests ->
        val song = "night-drive"
        report(song, 1.55)
        draw()
        val track = loaded(song)
        assertEquals(0, LiveLevels.decks)
        assertEquals(32, Kicks.of(track)!!.hits)
        val before = sample(track, 1.75)
        now += 40
        val hit = sample(track, 1.80)
        for (i in hit.indices) assertTrue("drum hit in band $i", hit[i] - before[i] > 0.3f)
        // Seek backward to a kick without the snare. No settling or stale highs.
        report(song, 1.20)
        val low = sample(track, 1.40)
        assertTrue(low[0] > .85f && low[2] < .55f && low[3] > .95f && low[7] < .65f)
        now += 120
        val hat = sample(track, 1.55)
        assertTrue(hat[2] > .75f && hat[0] < .55f && hat[7] > .80f)

        report(song, 1.55, playing = false)
        rule.mainClock.advanceTimeBy(2000)
        shots += rule.onRoot().captureToImage().asAndroidBitmap()
        val rested = LiveLevels.frames
        now += 1000
        rule.mainClock.advanceTimeBy(1000)
        rule.onRoot().captureToImage()
        assertEquals(1.55, Connect.remotePos(), 0.00001)
        assertEquals(0, LiveLevels.watching)
        assertEquals(rested, LiveLevels.frames)
        LiveSeen.bars.forEach { assertEquals(LiveLevels.REST, it, .003f) }
        MarkSeen.scales.forEach { assertEquals(1f, it, .001f) }

        // No saved preview, just the Connect id and metadata.
        val preview = "yt:Remote12345"
        report(preview, 1.55)
        val web = loaded(preview)
        assertTrue(web.preview)
        assertNull(Kicks.cached(web))
        assertEquals(before, sample(web, 1.75))
        now += 40
        assertEquals(hit, sample(web, 1.80))
        // Evict the first song from memory, then change tracks without pausing.
        val disk = Kicks.cached(track)!!
        assertEquals(16 * 60 * 8, Base64.getDecoder().decode(disk.getString("levels60")).size)
        Kicks.put(track, null)
        report(song, 1.20)
        assertEquals(low, sample(loaded(song), 1.40))
        assertEquals(listOf("/api/songs/night-drive?t=test%2Bkey", "/api/web/stream/Remote12345?t=test%2Bkey"), requests.toList())
        val w = shots.first().width
        val strip = Bitmap.createBitmap(w * shots.size, shots.first().height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(strip)
        shots.forEachIndexed { i, b -> c.drawBitmap(b, (i * w).toFloat(), 0f, null) }
        val dir = File(System.getProperty("still.shots") ?: "build/shots").apply { mkdirs() }
        strip.captureRoboImage(File(dir, "remote-levels.png").absolutePath)
    }

    @Test fun switchesGateTheRemoteReaderAndShareOneAnalysisWithTheCover() = withSongStream { requests ->
        LiveLevels.useRows(false)
        LiveLevels.useMark(false)
        report("satellites", 1.6)
        draw()
        rule.mainClock.advanceTimeBy(200)
        assertEquals(0, LiveLevels.watching)
        assertTrue(requests.isEmpty())
        val track = StillMusicApp.instance.library.now.track("satellites")!!
        rule.runOnUiThread { LiveLevels.useMark(true) }
        rule.mainClock.advanceTimeBy(48)
        Kicks.want(listOf(track))
        rule.waitUntil(8000) { Kicks.of(track)?.levels != null }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(80)
        assertEquals(1, LiveLevels.watching)
        rule.onRoot().captureToImage()
        assertTrue(MarkSeen.scales.all { it > .90f && it < 1f })
        rule.runOnUiThread { LiveLevels.useMark(false); LiveLevels.useRows(true) }
        rule.mainClock.advanceTimeBy(80)
        rule.onRoot().captureToImage()
        assertEquals(1, LiveLevels.watching)
        assertTrue(LiveSeen.bars.all { it > .90f })
        assertEquals(1, requests.size)
    }

    @Test fun aRapidSkipUpgradesOnlyTheLastRemoteSongAndSkipsTheBacklog() = withSongStream { requests ->
        val lib = StillMusicApp.instance.library.now
        val first = lib.track("night-drive")!!
        val skipped = lib.track("satellites")!!
        val last = lib.track("paper-moons")!!
        val coverOnly = JSONObject(File("src/test/resources/impacts-fixtures.json").readText())
            .getJSONArray("cases").getJSONObject(0).getJSONObject("map")
        Kicks.put(last, KickMap.parse(coverOnly))
        assertNull(Kicks.of(last)!!.levels)
        val finder = Kicks.finder
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        Kicks.finder = {
            reading.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            finder(it)
        }
        try {
            Kicks.wantLevels(first)
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            Kicks.wantLevels(skipped)
            Kicks.wantLevels(last)
        } finally {
            release.countDown()
        }
        rule.waitUntil(8000) { Kicks.of(last)?.levels != null }
        assertEquals(32, Kicks.of(last)!!.hits)
        assertNull(Kicks.of(skipped))
        assertEquals(listOf("/api/songs/night-drive?t=test%2Bkey", "/api/songs/paper-moons?t=test%2Bkey"), requests.toList())
    }

    @Test fun badOrMissingLevelsLeaveTheCoverIntact() {
        assertNull(LevelEnvelope.parse(""))
        assertNull(LevelEnvelope.parse("!"))
        assertNull(LevelEnvelope.parse("AA=="))
        assertNull(KickMap.parse(JSONObject().put("levels60", "broken"))!!.levels)
        assertEquals(200, ImpactsWeb.answer("impacts.still", "/levels.js").statusCode)
    }
}
