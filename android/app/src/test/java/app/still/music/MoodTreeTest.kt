package app.still.music

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.MoodWorld.calm
import app.still.music.MoodWorld.loud
import app.still.music.listen.Listening
import app.still.music.listen.Mood.How
import app.still.music.listen.MoodNumbers
import java.time.Duration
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
 * The tree (docs/mood.md, rule 5) through the real controller, service and picker, without playing audio: every way to
 * skip lands on the skip path's first song, what the screens show is what plays, a song heard through goes on to the
 * heard path, songs you queued come first, a real drive, and a restart in the middle of a session.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class MoodTreeTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: MediaController
    private val player get() = service.get().cur!!.player
    private var elapsed = 10_000_000L
    private var heardAt = 0L
    private var heardEntry: String? = null

    private fun advance(ms: Long) { main.idleFor(Duration.ofMillis(ms)); Connect.drain(); main.idle() }
    private fun until(what: String = "", done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            main.idle()
            check(System.nanoTime() < deadline) { "Waiting for $what: ${ids()}" }
            Thread.sleep(5)
        }
    }
    private fun ids() = PlaybackService.playOrder(player).map { player.getMediaItemAt(it).mediaId }
    private fun ahead() = ids().drop(PlaybackService.playOrder(player).indexOf(player.currentMediaItemIndex) + 1)
    private fun entry() = player.currentMediaItem?.mediaMetadata?.extras?.getString(PlaybackService.ENTRY_ID)
    private val current get() = player.currentMediaItem?.mediaId

    /** The song plays on for [s] seconds (the meter reads its place as the service would). */
    private fun listen(s: Int) {
        val e = entry()
        if (e != heardEntry) { heardEntry = e; heardAt = player.currentPosition }
        elapsed += s * 1000L
        heardAt += s * 1000L
        Profile.meter.at(current, heardAt)
    }
    /** The song runs out: the player goes on by itself, as at a natural end or a crossfade. */
    private fun end() {
        listen(181)
        val from = entry()
        player.seekToNextMediaItem()
        until("the next song") { entry() != from }
    }
    /** Both paths on from the song that plays are ready. */
    private fun ready() {
        until("the paths") { MoodTree.tree?.entry == entry() && ahead().isNotEmpty() }
        advance(50)
        until("the paths") { MoodTree.tree?.entry == entry() }
    }
    private fun freeplay(first: String) {
        Playback.startHere(listOf(first), 0, "Freeplay", free = true, shuffle = false)
        until("freeplay") { current == first && ahead().isNotEmpty() }
        ready()
    }
    /** What Up next shows is what the player will play. */
    private fun shownIsPlayed() = until("Up next to match") { Playback.upNext.map { it.id } == ahead() && Playback.currentId == current }

    private fun startService() {
        service = Robolectric.buildService(PlaybackService::class.java).create()
        Connect.markReady()
        val session = service.get().session!!
        session.player = object : ForwardingPlayer(session.player) {
            override fun prepare() = Unit
            override fun play() = Unit
        }
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), session.token).buildAsync()
        until("the controller") { future.isDone }
        controller = future.get()
        Playback.bind(controller)
    }
    private fun stopService() {
        if (::controller.isInitialized) controller.release()
        service.destroy()
        main.idle()
    }

    @Before fun setUp() {
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = { elapsed }
        MoodSession.reset()
        Stats.radioSeed = null
        Stats.endExploring()
        Autoplay.use(true)
        MoodWorld.load(liked = listOf("l3"))
        Connect.netHook = { _, _, _ -> JSONObject().put("seq", 1).put("at", Connect.clock()) }
        startService()
    }

    @After fun tearDown() {
        if (Playback.freeSession != null) Playback.startHere(listOf("c0"), 0, "", free = false, shuffle = null)
        stopService()
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = android.os.SystemClock::elapsedRealtime
        Connect.netHook = null
        Stats.radioSeed = null
        Stats.endExploring()
        MoodSession.reset()
        Listening.prepare(emptyList())
    }

    private val ways: List<Pair<String, () -> Unit>> = listOf(
        "the controller's next (the app, a watch)" to { controller.seekToNextMediaItem() },
        "the controller's seekToNext (notification)" to { controller.seekToNext() },
        "the session's player (lock screen, headphones, the car)" to { service.get().session!!.player.seekToNext() },
        "Still Connect's next" to { Connect.hear("command", JSONObject().put("action", "next")) },
        "Next in the app" to { Playback.next() },
        "the cover or the pill, as it showed" to { Playback.next(Playback.skipNext()) },
    )

    @Test fun everyWayToSkipLandsOnTheSkipPath() {
        for ((name, press) in ways) {
            MoodSession.reset()
            MoodSession.picked("c0")
            freeplay("c0")
            listen(4)
            val skip = MoodTree.tree!!.first!!
            val heard = ahead().first()
            assertNotEquals("$name: the two paths differ here", heard, skip)
            assertEquals("$name: the cover's peek shows what a skip plays", skip, Playback.skipNext())
            assertEquals(skip, Playback.altNext)
            press()
            until(name) { current != "c0" }
            assertEquals(name, skip, current)
            shownIsPlayed()
            assertEquals("$name: counted as a skip", How.Skipped, MoodSession.now().last { it.id == "c0" }.how)
        }
    }

    @Test fun heardLongEnoughAPressTakesTheHeardPath() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(40)
        val heard = ahead().first()
        assertEquals("the peek shows the heard path once the song was heard", heard, Playback.skipNext())
        controller.seekToNextMediaItem()
        until { current != "c0" }
        assertEquals(heard, current)
        shownIsPlayed()
        assertEquals(How.Picked, MoodSession.now().last { it.id == "c0" }.how)
    }

    /** A song Still put on, left after 40 s: it was not let run, so the skip path; past two thirds, the heard path. */
    @Test fun stillsSongLeftAfterAMinuteIsStillASkip() {
        MoodSession.picked("c0")
        freeplay("c0")
        end()
        ready()
        listen(70)
        val skip = MoodTree.tree!!.first!!
        assertEquals(skip, Playback.skipNext())
        Playback.next()
        until { MoodSession.now().lastOrNull()?.how == How.Skipped }
        assertEquals(skip, current)
        ready()
        listen(125)
        val heard = ahead().first()
        assertEquals(heard, Playback.skipNext())
        Playback.next()
        until { current == heard }
        assertEquals(How.Heard, MoodSession.now().last().how)
    }

    @Test fun aSongThatRunsOutGoesOnToTheHeardPath() {
        MoodSession.picked("c0")
        freeplay("c0")
        val heard = ahead().first()
        end()
        assertEquals(heard, current)
        shownIsPlayed()
    }

    @Test fun songsYouQueuedComeFirstInBothPaths() {
        MoodSession.picked("c0")
        freeplay("c0")
        Playback.playNext("m5")
        until("m5 next") { ahead().first() == "m5" }
        advance(700)
        ready()
        listen(3)
        assertEquals("the peek shows the queued song", "m5", Playback.skipNext())
        controller.seekToNextMediaItem()
        until { current != "c0" }
        assertEquals("m5", current)
        shownIsPlayed()
    }

    @Test fun theCoverShowedASongANewerPlanReplacedAndThatOneStillPlays() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(4)
        val shown = Playback.skipNext()!!
        // A plan with something else first arrives between the drag and the release: what was shown plays.
        val tree = MoodTree.tree!!
        MoodTree.tree = Tree(tree.entry, tree.id, tree.skip.drop(1), tree.size, tree.reorder, tree.entries)
        Playback.next(shown)
        until { current != "c0" }
        assertEquals(shown, current)
        shownIsPlayed()
    }

    @Test fun inYourOwnListNextPlaysItsNextSong() {
        val album = List(12) { "m$it" }
        Playback.startHere(album, 0, "An album", free = false, shuffle = false)
        advance(400)
        until("the album") { ids().take(12) == album }
        advance(600)
        listen(3)
        assertEquals("m1", Playback.skipNext())
        controller.seekToNextMediaItem()
        until { current != "m0" }
        assertEquals("m1", current)
        listen(2)
        Playback.next()
        until { current != "m1" }
        assertEquals("m2", current)
        assertEquals(album.drop(3), ahead().take(9))
    }

    /** Rule 7: a list in its own order is never reordered; All songs once you queue your own goes in the mood's order. */
    @Test fun yourListsStayYours() {
        val list = (0 until 12).map { "l$it" } + (0 until 12).map { "c$it" }
        Playback.startHere(list, 0, "A playlist", free = false, shuffle = false)
        advance(400)
        until("the playlist") { ids().take(24) == list }
        Playback.playNext("a5")
        until { ahead().first() == "a5" }
        advance(800)
        assertEquals(list.drop(1), ahead().drop(1).take(23))

        ShuffleMemory.mark("All songs", "all")
        Playback.startHere(list, 0, "All songs", free = false, shuffle = false)
        advance(400)
        until("all songs") { ids().take(24) == list }
        Playback.playNext("a5")
        Playback.addToQueue("a6")
        until { ahead().take(2) == listOf("a5", "a6") }
        advance(700)
        until("the mood's order") { MoodTree.tree?.reorder == true }
        val rest = ahead().drop(2).take(23)
        println("All songs after two calm songs of your own: ${rest.joinToString()}")
        assertEquals(list.drop(1).sorted(), rest.sorted())
        assertTrue("calm first: $rest", rest.take(MoodNumbers.ORDER_AHEAD).all(::calm))
    }

    @Test fun autoplayOffStaysOff() {
        Autoplay.use(false)
        val list = listOf("m0", "m1")
        Playback.startHere(list, 0, "A playlist", free = false, shuffle = false)
        advance(400)
        until { ids() == list }
        advance(800)
        listen(3)
        controller.seekToNextMediaItem()
        until { current == "m1" }
        advance(800)
        assertEquals(list, ids())
    }

    /**
     * His drive (docs/mood.md): a loud start, three calm songs queued and heard through, then Still's own picks: calm,
     * one skipped, then a loud song somebody likes skipped early. Never a loud song after the calm ones, never two in a row.
     */
    @Test fun hisDrive() {
        freeplay("l0")
        assertTrue("a loud start goes on loud: ${ahead()}", loud(ahead().first()))
        end()
        assertTrue(loud(current!!))
        listOf("c0", "a0", "c1").forEach { Playback.addToQueue(it) }
        until("the calm songs") { ahead().take(3) == listOf("c0", "a0", "c1") }
        advance(700)
        end()
        assertEquals("c0", current)
        end()
        assertEquals("a0", current)
        end()
        assertEquals("c1", current)
        ready()
        val after = ahead().take(3)
        println("Drive: after the calm songs, Up next ${after.joinToString()}, a skip would play ${MoodTree.tree?.first}")
        assertTrue("calm after the calm songs: $after", after.all(::calm))
        assertTrue("the skip path is not loud either", !loud(MoodTree.tree!!.first!!))
        end()
        assertTrue(calm(current!!))
        ready()
        // One skip: what comes next is still not loud.
        listen(6)
        Playback.next()
        until { MoodSession.now().lastOrNull()?.how == How.Skipped }
        until { current != null && MoodTree.tree?.entry == entry() }
        assertFalse("not loud after a skip: $current", loud(current!!))
        // A loud song somebody likes comes on (queued from the car) and somebody skips it at once.
        Playback.playNext("l3")
        until { ahead().first() == "l3" }
        advance(700)
        end()
        assertEquals("l3", current)
        ready()
        listen(3)
        val skip = Playback.skipNext()!!
        controller.seekToNextMediaItem()
        until { current != "l3" }
        assertEquals(skip, current)
        assertFalse("never two loud songs in a row: $current", loud(current!!))
        assertFalse("a liked song skipped because it did not fit starts nothing new", Stats.exploring)
        val played = mutableListOf(current!!)
        repeat(8) { ready(); end(); played += current!! }
        println("Drive: after the skipped loud song ${played.joinToString()}")
        assertTrue("no loud song for the rest of the drive: $played", played.none(::loud))
        shownIsPlayed()
    }

    /** A restart in the middle of a session: the mood is still there, and Freeplay goes on as Freeplay. */
    @Test fun aRestartMidSessionKeepsTheMood() {
        listOf("c0", "a0", "c1").forEach(MoodSession::picked)
        freeplay("c0")
        end(); end()
        val before = MoodSession.now().map { it.toString() }
        stopService()
        MoodSession.reload()
        assertEquals(before, MoodSession.now().map { it.toString() })
        startService()
        Playback.startHere(listOf("a3"), 0, "Freeplay", free = true, shuffle = false)
        until { current == "a3" && ahead().isNotEmpty() }
        ready()
        assertTrue("calm after a restart too: ${ahead()}", ahead().take(3).all(::calm))
    }
}
