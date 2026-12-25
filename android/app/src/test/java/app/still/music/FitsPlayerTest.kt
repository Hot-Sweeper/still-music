package app.still.music

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Mood
import app.still.music.listen.MoodNumbers
import app.still.music.listen.Signals
import java.io.File
import java.time.Duration
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/**
 * Speed and reverb that fit (docs/signals.md), through the real controller, service and decks: set by hand and left
 * alone for 30 s of the song, the song comes back at it (the deck is at the value, not only the number); a try left
 * sooner is not kept; Speed and reverb in the player turned off plays every song as recorded and forgets the sliders,
 * while what fits each song waits stored; while another device plays a hand on them does nothing and nothing is learned;
 * learning turned off deletes the diary and what fits. And the diary itself: one write for a batch, none without rows.
 * Made up songs only (MoodWorld).
 */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class FitsPlayerTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: MediaController
    private val player get() = service.get().cur!!.player
    private var elapsed = 10_000_000L
    private var heardAt = 0L
    private var heardEntry: String? = null
    private val app get() = ApplicationProvider.getApplicationContext<Context>()

    private fun advance(ms: Long) { main.idleFor(Duration.ofMillis(ms)); Connect.drain(); main.idle() }
    private fun until(what: String = "", done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            main.idle()
            check(System.nanoTime() < deadline) { "Waiting for $what" }
            Thread.sleep(5)
        }
    }
    private fun entry() = player.currentMediaItem?.mediaMetadata?.extras?.getString(PlaybackService.ENTRY_ID)
    private val current get() = player.currentMediaItem?.mediaId
    private val deckSpeed get() = player.playbackParameters.speed
    private val deckReverb get() = service.get().cur!!.reverb

    /** The song plays on for [s] seconds (the meter reads its place as the service would). */
    private fun listen(s: Int) {
        val e = entry()
        if (e != heardEntry) { heardEntry = e; heardAt = player.currentPosition }
        elapsed += s * 1000L
        heardAt += s * 1000L
        Profile.meter.at(current, heardAt)
    }
    private fun list(vararg ids: String) {
        Playback.startHere(ids.toList(), 0, "", free = false, shuffle = false)
        // The tapped song comes first and the rest of the list a moment later (Playback.startHere): Next has
        // somewhere to go only once the controller holds all of it, as the button is enabled only then.
        moving("the list") { current == ids.first() && player.mediaItemCount == ids.size && controller.mediaItemCount == ids.size }
        advance(1000)
    }
    /** A press may wait a moment for its path (QueuePicks): the clock moves on while it does, as it would. */
    private fun moving(what: String, done: () -> Boolean) {
        var n = 0
        while (!done()) {
            advance(50)
            check(++n < 200) {
                val s = service.get()
                "Waiting for $what: cur=${current} index=${player.currentMediaItemIndex} items=${(0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }} " +
                    "decks=${s.decks.map { it.player.currentMediaItem?.mediaId to (it === s.cur) }} state=${player.playbackState} pwr=${player.playWhenReady} " +
                    "hasNext=${player.hasNextMediaItem()} mine=${Connect.mine()} following=${PlaybackService.following} tree=${MoodTree.tree?.entry} entry=${entry()} ctrl=${controller.currentMediaItem?.mediaId}"
            }
        }
    }
    private fun next() { val was = current; controller.seekToNextMediaItem(); moving("next") { current != was }; advance(50) }
    private fun previous() { val was = current; controller.seekToPreviousMediaItem(); moving("previous") { current != was }; advance(50) }

    @Before fun setUp() {
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = { elapsed }
        MoodSession.reset()
        Touches.reset()
        Stats.radioSeed = null
        Autoplay.use(false)
        Recommendations.configure(on = true)
        MoodWorld.load(liked = listOf("l3"))
        Speed.resetForTest(shown = true)
        FitsFile.reload()
        Connect.netHook = { _, _, _ -> JSONObject().put("seq", 1).put("at", Connect.clock()) }
        service = Robolectric.buildService(PlaybackService::class.java).create()
        Connect.markReady()
        val session = service.get().session!!
        session.player = object : ForwardingPlayer(session.player) {
            override fun prepare() = Unit
            override fun play() = Unit
        }
        val future = MediaController.Builder(app, session.token).buildAsync()
        until("the controller") { future.isDone }
        controller = future.get()
        Playback.bind(controller)
    }

    @After fun tearDown() {
        if (Playback.freeSession != null) Playback.startHere(listOf("c0"), 0, "", free = false, shuffle = null)
        if (::controller.isInitialized) controller.release()
        service.destroy()
        main.idle()
        Recommendations.configure(on = false)
        advance(50)
        Quiet.wait { }
        Speed.resetForTest(shown = false)
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = android.os.SystemClock::elapsedRealtime
        Connect.netHook = null
        MoodSession.reset()
        Touches.reset()
        Autoplay.use(true)
    }

    @Test fun aSpeedSetAndLeftAloneComesBackWithItsSongOnTheDeck() {
        list("c0", "c1", "c2")
        assertEquals(1f, deckSpeed)
        listen(2)
        // The slider (SpeedRow: Speed.set with the song that plays), then 30 s of the song left alone.
        Speed.set("c0", .85f)
        advance(1000)
        assertEquals(.85f, deckSpeed, 0.001f)
        listen(31)
        next()
        // Set for every song: the next one plays at it too, until a hand puts it back.
        assertEquals("c1", current)
        assertEquals(.85f, deckSpeed, 0.001f)
        listen(2)
        Speed.set("c1", 1f)
        advance(1000)
        assertEquals(1f, deckSpeed, 0.001f)
        listen(3)
        previous()
        assertEquals("c0", current)
        // c0 kept its own speed; c1 was put back and left after 3 s: nothing kept for it.
        assertEquals(.85f to "song", Speed.speedFrom("c0"))
        assertEquals(.85f, deckSpeed, 0.001f)
        assertNull(FitsFile.fits.of("c1", 's'))
        assertEquals(1, FitsFile.fits.count)
        // The diary has the speed set, the touch it was, and how c0 sounded at its end.
        SignalLog.flush()
        val rows = Quiet.wait { Diary.since(0) }!!
        val speed = rows.first { it.kind == "speed" && it.id == "c0" }
        assertEquals("[1,0.85]", speed.x)
        assertTrue(rows.any { it.kind == "tuned" && it.id == "c0" })
        val end = JSONObject(rows.first { (it.kind == "end" || it.kind == "left") && it.id == "c0" }.x!!)
        assertEquals(.85, end.getDouble("sp"), 0.0)
        assertEquals("hand", end.getString("sf"))
        // Written to its file, read again after a restart.
        Quiet.wait { }
        assertTrue(File(app.filesDir, "fits.json").isFile)
        FitsFile.reload()
        assertEquals(.85, FitsFile.fits.of("c0", 's')!!.first, 0.0)
    }

    @Test fun offPlaysEverySongAsRecordedAndForgetsTheSlidersWhatFitsWaits() {
        list("c0", "c1", "c2")
        listen(2)
        Speed.set("c0", .8f); Speed.setReverb("c0", .4f)
        listen(31)
        next()
        previous()
        assertEquals(.8f, deckSpeed, 0.001f)
        assertEquals(.4f, deckReverb, 0.001f)
        // Off: as recorded at once, the sliders forgotten (the phone used to keep the song slowed).
        Speed.useShown(false)
        advance(500)
        assertEquals(1f, deckSpeed, 0.001f)
        assertEquals(0f, deckReverb, 0.001f)
        assertEquals(1f, Speed.global); assertEquals(0f, Speed.reverb)
        assertEquals(1f, Speed.of("c0")); assertEquals(1f, Speed.of("c1"))
        // What fits c0 stays stored, unused while it is off; back on, c0 plays at it again.
        assertEquals(.8, FitsFile.fits.of("c0", 's')!!.first, 0.0)
        Speed.useShown(true)
        advance(500)
        assertEquals(.8f, deckSpeed, 0.001f)
        assertEquals(1f to "all", Speed.speedFrom("c1"))
    }

    @Test fun whileAnotherDevicePlaysTheSlidersDoNothingAndNothingIsLearned() {
        list("c0", "c1", "c2")
        listen(2)
        val now = Connect.clock()
        val desk = JSONObject().put("id", "desk-1234").put("name", "Studio").put("kind", "computer")
        Connect.hear("devices", JSONObject().put("devices", JSONArray(listOf(JSONObject().put("id", Connect.id).put("name", Connect.name).put("kind", "phone"), desk))).put("now", now))
        Connect.hear("session", JSONObject().put("session", JSONObject().put("v", 1).put("track", "c1").put("qi", 0).put("queue", JSONArray(listOf("c1")))
            .put("pos", 10.0).put("dur", 200).put("playing", true).put("at", now).put("shuffle", false).put("repeat", false).put("device", desk).put("seq", 7)).put("now", now))
        advance(100)
        assertNotNull(Connect.remote)
        Speed.set("c0", .7f); Speed.setReverb("c0", .5f)
        advance(1000)
        listen(40)
        assertEquals(1f, Speed.global)
        assertEquals(0f, Speed.reverb)
        assertNull(FitsFile.fits.of("c0", 's'))
        SignalLog.flush()
        assertTrue(Quiet.wait { Diary.since(0) }!!.none { it.kind == "speed" || it.kind == "reverb" || it.kind == "tuned" })
    }

    private fun ahead() = PlaybackService.playOrder(player).let { o -> o.drop(o.indexOf(player.currentMediaItemIndex) + 1).map { player.getMediaItemAt(it).mediaId } }
    private fun freeplay() {
        Playback.startHere(listOf("c0"), 0, "Freeplay", free = true, shuffle = false)
        until("freeplay") { current == "c0" && ahead().isNotEmpty() }
        moving("the paths") { MoodTree.tree?.entry == entry() }
    }

    /** Pressed with no time passing: it may wait for its path at most [MoodNumbers.WAIT_MS], never longer. */
    private fun pressNext(): Long {
        val was = current
        controller.seekToNextMediaItem()
        main.idle()
        var waited = 0L
        while (current == was && waited <= MoodNumbers.WAIT_MS) { advance(50); waited += 50 }
        assertNotEquals("Next went nowhere after $waited ms", was, current)
        return waited
    }

    @Test fun nextRightAfterASliderMoveWithAReplanPendingGoesAtOnce() {
        Autoplay.use(true)
        freeplay()
        listen(40)
        // The slider moves: its touch (0.9 s on) and the speed itself (0.6 s on) each ask for a new plan.
        Speed.set("c0", .85f)
        pressNext()
        val now = current
        assertEquals(Mood.How.Skipped, MoodSession.now().last { it.id == "c0" }.how)
        // The plans asked for come and go: nothing moves on its own, and the song plays at the speed set.
        advance(3000)
        assertEquals(now, current)
        assertEquals(.85f, deckSpeed, 0.001f)
        // Once more while the new plan is under way (the touch's replan has just begun).
        moving("the paths") { MoodTree.tree?.entry == entry() }
        listen(40)
        Speed.set(now, 1.1f)
        advance(1550)
        pressNext()
        assertNotEquals(now, current)
        advance(3000)
        assertNotNull(current)
    }

    @Test fun learningOffDeletesTheDiaryAndWhatFits() {
        list("c0", "c1", "c2")
        listen(2)
        Speed.set("c0", .9f)
        listen(31)
        next()
        SignalLog.flush()
        Quiet.wait { }
        val diary = app.getDatabasePath("diary.db")
        val fits = File(app.filesDir, "fits.json")
        assertTrue(diary.isFile); assertTrue(fits.isFile)
        assertTrue(Diary.rows > 0)
        Recommendations.configure(on = false)
        advance(50)
        Quiet.wait { }
        assertFalse(diary.exists()); assertFalse(fits.exists())
        assertEquals(0, Diary.rows)
        assertEquals(0, FitsFile.fits.count)
        // Nothing of its own any more: it plays at what the slider says for every song.
        assertEquals(.9f to "all", Speed.speedFrom("c0"))
        // Nothing is written while it is off.
        Diary.note("do", "c1", mapOf("a" to "next"))
        Diary.flushNow()
        assertFalse(diary.exists())
    }

    @Test fun theDiaryWritesABatchOnceAndNothingWithoutRows() {
        Quiet.wait { Diary.tidy() }
        Diary.flushNow()
        val was = Diary.writes
        val before = Diary.rows
        Diary.note("page", null, "artist")
        Diary.note("do", "c0", mapOf("a" to "play", "by" to "notification"))
        Diary.note("output", "c0", "headphones")
        // Waiting in memory: no write yet, and they count already.
        assertEquals(was, Diary.writes)
        assertEquals(before + 3, Diary.rows)
        Diary.flushNow()
        assertEquals(was + 1, Diary.writes)
        // Nothing waiting: a flush writes nothing.
        Diary.flush(); Diary.flushNow()
        assertEquals(was + 1, Diary.writes)
        val rows = Quiet.wait { Diary.since(0) }!!.takeLast(3)
        assertEquals(listOf("page", "do", "output"), rows.map { it.kind })
        assertEquals("\"artist\"", rows[0].x)
        assertEquals("""{"a":"play","by":"notification"}""", rows[1].x)
        assertNull(rows[0].id)
    }

    /** The diary near its cap: its size per row, and what reading the learned part costs at a start. */
    @Test fun theDiaryStaysSmallAndItsLearnedPartReadsQuickly() {
        val kinds = listOf("start", "end", "do", "paused", "resumed", "seek", "volume", "louder", "page", "queued", "speed", "tuned")
        val start = Profile.clock() - 80L * 86_400_000L
        val n = 30_000
        val t0 = System.nanoTime()
        Quiet.wait {
            Diary.tidy()
            repeat(n / 1000) { b ->
                for (k in 0 until 1000) {
                    val i = b * 1000 + k
                    val id = "00000000-0000-4000-8000-%012d".format(i % 1500)
                    when (val kind = kinds[i % kinds.size]) {
                        "end" -> Diary.note(kind, id, linkedMapOf("how" to "heard", "w" to 1.2, "by" to "still", "s" to 181, "d" to 214, "v" to .53, "sp" to 1.0, "sf" to "all", "rv" to 0.0, "rf" to "all"))
                        "start" -> Diary.note(kind, id, mapOf("by" to "list", "from" to "list", "page" to "playlist", "sh" to 0))
                        "do" -> Diary.note(kind, id, mapOf("a" to "next", "by" to "notification"))
                        "seek", "volume", "speed" -> Diary.note(kind, id, listOf(42, 97))
                        else -> Diary.note(kind, id, null)
                    }
                }
                Diary.flushNow()
            }
        }
        val write = (System.nanoTime() - t0) / 1e6
        val bytes = Diary.bytes()
        val perRow = bytes.toDouble() / n
        val t1 = System.nanoTime()
        val learned = Quiet.wait { Diary.since(start, Signals.LEARNED, Signals.LOG_KEPT) }!!
        val read = (System.nanoTime() - t1) / 1e6
        println("diary: $n rows ${bytes / 1024} KB, ${"%.0f".format(perRow)} bytes a row, 300,000 rows about ${"%.0f".format(perRow * 300_000 / 1048576)} MB; " +
            "written in batches of 1000 in ${"%.0f".format(write)} ms; the learned part (${learned.size} rows) read in ${"%.0f".format(read)} ms (JVM)")
        assertEquals(Signals.LOG_KEPT, learned.size)
        assertTrue(perRow < 200)
    }
}
