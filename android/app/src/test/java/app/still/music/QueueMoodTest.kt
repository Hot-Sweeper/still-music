package app.still.music

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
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

/** Drive the real controller, service, local picker and outgoing Connect reports, without playing audio. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class QueueMoodTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: MediaController
    private val player get() = service.get().cur!!.player
    private val reports = CopyOnWriteArrayList<JSONObject>()
    private val library get() = StillMusicApp.instance.library

    private fun advance(ms: Long) {
        main.idleFor(Duration.ofMillis(ms))
        Connect.drain()
        main.idle()
    }

    private fun until(done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            main.idle()
            check(System.nanoTime() < deadline) { "Waiting for queue: ${ids()}" }
            Thread.sleep(5)
        }
    }

    private fun items() = PlaybackService.playOrder(player).map(player::getMediaItemAt)
    private fun ids() = items().map { it.mediaId }
    private fun keys() = items().map { it.mediaMetadata.extras!!.getString(PlaybackService.ENTRY_ID)!! }
    private fun item(id: String, auto: Boolean = false) =
        PlaybackService.resolve(service.get(), PlaybackService.item(id, auto = auto))!!

    @Before fun setUp() {
        Connect.reset()
        Profile.forget()
        Sync.pretend("Ares", 1284)
        Sound.hold()
        Stats.radioSeed = null
        Autoplay.use(true)
        // Two sounds, with a different component per recording to stay below radio's duplicate cutoff.
        val tracks = List(90) { i ->
            val id = if (i < 20) "A$i" else "B${i - 20}"
            Fixtures.track(Fixtures.Song(id, id, "artist $id", "album", 180, 0), i)
        }
        library.set(Snapshot(tracks = tracks))
        Listening.prepare(tracks).songs.forEachIndexed { i, t ->
            t.v = FloatArray(tracks.size + 1).apply {
                this[0] = if (t.id.startsWith("A")) .8f else -.8f
                this[i + 1] = .6f
            }
        }
        Connect.netHook = { method, _, body ->
            if (method == "PUT") reports += body
            JSONObject().put("seq", reports.size).put("at", Connect.clock())
        }
        service = Robolectric.buildService(PlaybackService::class.java).create()
        Connect.markReady()
        val session = service.get().session!!
        // Keep startHere on its real queue path without opening streams or claiming audio focus.
        session.player = object : ForwardingPlayer(session.player) {
            override fun prepare() = Unit
            override fun play() = Unit
        }
        val future = MediaController.Builder(ApplicationProvider.getApplicationContext(), session.token).buildAsync()
        until { future.isDone }
        controller = future.get()
        Playback.bind(controller)
    }

    @After fun tearDown() {
        if (Playback.freeSession != null) Playback.startHere(listOf("A0"), 0, "", free = false, shuffle = null)
        if (::controller.isInitialized) controller.release()
        service.destroy()
        main.idle()
        Connect.reset()
        Profile.forget()
        Connect.netHook = null
        Stats.radioSeed = null
        Listening.prepare(emptyList())
    }

    @Test fun oneRefreshAfterTheBurstOnlyChangesAutoplayAndPublishesTheResultOnce() {
        val playlist = listOf("A0", "A1", "A2")
        player.setMediaItems(playlist.map { item(it) }, 0, 5678)
        advance(500)
        until { player.mediaItemCount == 23 && Playback.upNext.size == 22 }
        val before = ids().drop(3)
        val original = keys().take(3)
        val oldTail = keys().drop(3)
        val first = Playback.playNext("B0")
        until { ids()[1] == "B0" }
        advance(400)
        val second = Playback.addToQueue("B1")
        until { ids()[2] == "B1" }
        advance(599)
        assertEquals(oldTail, keys().drop(5))
        advance(1)
        until { keys().last() != oldTail.last() && Playback.upNext.last().entryId == keys().last() }
        val after = ids().drop(5)
        println("Autoplay before: ${before.count { it.startsWith("A") }}/${before.size} A, after: ${after.count { it.startsWith("B") }}/${after.size} B")
        assertEquals(17, before.count { it.startsWith("A") })
        // The tail is worked out again from the mood, which ends with your list's A1 and A2 heard after your songs
        // (the songs ahead count where they will play, as on the computer, app/upnext.js); twenty of them still.
        assertEquals(20, after.size)
        assertEquals(listOf("A0", "B0", "B1", "A1", "A2"), ids().take(5))
        assertEquals(listOf(original[0], first, second, original[1], original[2]), keys().take(5))
        assertEquals(5678, player.currentPosition)
        assertEquals(second, queuedToUndo(Playback.upNext, before, "B1", second)?.entryId)

        advance(300)
        val refreshed = keys()
        val report = reports.last()
        assertEquals(JSONArray(ids()).toString(), report.getJSONArray("queue").toString())
        assertEquals(JSONArray(refreshed).toString(), report.getJSONArray("entryIds").toString())
        assertFalse(report.has("editId"))
        assertFalse(report.optBoolean("claim"))
        val count = reports.size
        Connect.hear("session", JSONObject().put("session", Connect.session))
        advance(1500)
        assertEquals(refreshed, keys())
        assertEquals(count, reports.size)
    }

    @Test fun aRemoteAdditionGetsItsReceiptWithoutStartingTheTimer() {
        // With ten songs still on the album, a refresh would synchronously drop the autoplay tail.
        player.setMediaItems(List(11) { item("A$it") } + item("A11", auto = true))
        val old = keys().drop(1)
        val edit = QueueEdit("playNext", id = "B0")
        Connect.hear("command", edit.command())
        advance(0)
        assertTrue(reports.single { it.optString("editId") == edit.editId }.getBoolean("queueOk"))
        advance(1200)
        assertEquals(listOf(edit.editId) + old, keys().drop(1))
    }

    @Test fun undoBeforeTheTimerLeavesTheOldTailAlone() {
        player.setMediaItems(List(11) { item("A$it") } + item("A11", auto = true))
        until { Playback.currentId == "A0" }
        val old = keys()
        val token = Playback.playNext("B0")
        until { keys()[1] == token && Playback.upNext.firstOrNull()?.entryId == token }
        Playback.remove(Playback.upNext.first())
        advance(600)
        assertEquals(old, keys())
    }

    @Test fun aWholeListInShuffleKeepsPlayOrderAndTheUnderlyingAlbum() {
        val album = List(12) { "A$it" }
        player.setMediaItems(album.map { item(it) } + listOf(item("A12", auto = true)))
        player.shuffleModeEnabled = true
        val order = listOf(0, 4, 2, 1, 5, 3, 10, 9, 6, 8, 11, 7, 12)
        player.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), 42))
        until { Playback.shuffle && Playback.currentId == "A0" }
        val added = listOf("B0", "B1", "B0")
        Playback.insertAll(added, next = false)
        until { player.mediaItemCount == 16 }
        val before = ids()
        advance(600)
        // Songs of your own in a shuffled list: what is left goes in the mood's order (docs/mood.md, rule 7), the same
        // songs, none lost, none added, autoplay's after them; only the play order changes, the album stays as it was.
        until { MoodTree.tree?.reorder == true }
        assertEquals(listOf("A0") + added, ids().take(4))
        assertEquals(before.drop(4).dropLast(1).sorted(), ids().drop(4).dropLast(1).sorted())
        assertEquals("A12", ids().last())
        assertEquals(album + "A12" + added, List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId })
    }

    @Test fun addingAListBeforeThePlaylistFinishesArrivingKeepsBothInOrder() {
        Playback.startHere(listOf("A0", "A1", "A2"), 1, "Playlist", free = false, shuffle = false)
        until { ids() == listOf("A1") }
        Playback.insertAll(listOf("B0", "B1"), next = true)
        until { ids() == listOf("A1", "B0", "B1") }
        advance(350)
        val expected = listOf("A0", "A1", "B0", "B1", "A2")
        until { ids() == expected }
        advance(150)
        until { ids().size == expected.size + 20 }
        assertEquals(expected, ids().take(expected.size))
        // Autoplay's songs come after the list, none of them a song already in the queue.
        assertEquals(ids().size, ids().distinct().size)
    }

    @Test fun radioContinuesAfterTheAdditionsAndExcludesThemFromTheWalk() {
        Stats.radioSeed = "A0"
        player.setMediaItems(List(15) { item("A$it") })
        until { Playback.currentId == "A0" }
        Playback.addToQueue("B1")
        Playback.playNext("B0")
        until { player.mediaItemCount == 17 }
        advance(600)
        until { ids().last().startsWith("B") }
        assertEquals(listOf("A0", "B0", "B1"), ids().take(3))
        assertEquals(17, ids().distinct().size)
        assertTrue(ids().drop(3).all { it.startsWith("B") })
    }

    @Test fun freeplayContinuesFromTheLastManualEntry() {
        // Three ahead. Still may put its own picks in their place as soon as the song begins: whichever stand there then.
        Playback.startHere(listOf("A0", "A1", "A2", "A3"), 0, "Freeplay", free = true, shuffle = false)
        until { ids().size == 4 && ids().first() == "A0" && MoodTree.tree?.entry == keys().first() }
        advance(100)
        val start = ids().drop(1)
        val old = keys().drop(1)
        Playback.addToQueue("B0")
        until { player.mediaItemCount == 5 }
        advance(400)
        Playback.addToQueue("B1")
        until { player.mediaItemCount == 6 }
        advance(599)
        assertEquals(listOf("A0", "B0", "B1") + start, ids())
        // Then Freeplay's songs after yours are picked again from where yours leave off: three ahead, all of their sound.
        advance(1)
        until { ids().size == 6 && ids().take(3) == listOf("A0", "B0", "B1") && keys().none { it in old } }
        assertTrue(ids().drop(3).all { it.startsWith("B") })
        advance(100)
        assertEquals(ids().drop(1), Playback.upNext.map { it.id })
        // Freeplay keeps three ahead as it goes on (each song heard through, then on to the one after).
        var clock = 1_000_000_000L
        Profile.elapsedRealtime = { clock }
        try {
            repeat(20) {
                clock += 181_000
                Profile.meter.at(player.currentMediaItem!!.mediaId, 181_000)
                player.seekTo(player.currentMediaItemIndex + 1, 0)
                val entry = player.currentMediaItem!!.mediaMetadata.extras!!.getString(PlaybackService.ENTRY_ID)
                until { player.mediaItemCount - player.currentMediaItemIndex - 1 >= 3 && MoodTree.tree?.entry == entry }
            }
        } finally { Profile.elapsedRealtime = android.os.SystemClock::elapsedRealtime }
        val next = ids().drop(3)
        println("Freeplay: ${next.count { it.startsWith("B") }}/${next.size} B")
        assertTrue(next.size >= 20)
        assertEquals(next.size, next.count { it.startsWith("B") })
    }
}
