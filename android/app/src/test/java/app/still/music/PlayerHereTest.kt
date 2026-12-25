package app.still.music

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Still Connect's queues on a real ExoPlayer (never prepared, so no sound and no network). */
@RunWith(AndroidJUnit4::class)
class PlayerHereTest {
    private lateinit var player: ExoPlayer
    private lateinit var here: PlayerHere

    @Before fun setUp() {
        Fixtures.load()
        Connect.reset()
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        here = PlayerHere(ApplicationProvider.getApplicationContext(), player)
    }

    @After fun tearDown() { player.release(); shadowOf(Looper.getMainLooper()).idle() }

    private fun ids() = PlaybackService.playOrder(player).map { player.getMediaItemAt(it).mediaId }

    @Test fun movingWhileShuffledChangesPlayOrderAndLeavesTheUnderlyingListAlone() {
        val natural = listOf("night-drive", "satellites", "paper-moons", "blue-hour")
        val played = listOf("paper-moons", "night-drive", "blue-hour", "satellites")
        here.follow(ConnectQueue(played, 1, natural, shuffle = true, repeat = false), 12.0, ready = false)
        val keys = here.state()!!.entryIds!!
        assertTrue(here.editQueue(QueueEdit("move", keys.last())))
        assertEquals(listOf("paper-moons", "night-drive", "satellites", "blue-hour"), ids())
        assertEquals(natural, here.state()!!.order)
        assertFalse(here.editQueue(QueueEdit("remove", keys.first())))
        assertFalse(here.editQueue(QueueEdit("move", keys.last(), "gone")))
        assertEquals("night-drive", player.currentMediaItem!!.mediaId)
        assertEquals(12_000, player.currentPosition)
        assertFalse(player.playWhenReady)
    }

    @Test fun thePhoneAsOwnerReportsTheNewOrderAndRejectsAnAlreadyPlayedEntry() {
        val reports = mutableListOf<JSONObject>()
        Connect.netHook = { method, _, body ->
            if (method == "PUT") reports += body
            JSONObject().put("seq", reports.size)
        }
        try {
            here.follow(ConnectQueue(listOf("night-drive", "paper-moons", "satellites"), 0, null, false, false), 12.0, false)
            Connect.attach(here)
            Connect.markReady()
            val keys = here.state()!!.entryIds!!
            fun send(edit: QueueEdit): JSONObject {
                Connect.hear("command", edit.command())
                Connect.drain()
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(Connect.session!!.has("editId"))
                assertFalse(player.playWhenReady)
                return reports.last().also {
                    assertEquals(edit.editId, it.getString("editId"))
                    assertFalse(it.optBoolean("claim"))
                }
            }
            val moved = send(QueueEdit("move", keys.last()))
            assertTrue(moved.getBoolean("queueOk"))
            assertEquals("satellites", moved.getJSONArray("queue").getString(1))
            assertEquals(keys.last(), moved.getJSONArray("entryIds").getString(1))
            val insert = QueueEdit("playNext", id = "blue-hour")
            assertTrue(send(insert).getBoolean("queueOk"))
            assertEquals("blue-hour", ids()[1])
            assertTrue(send(QueueEdit("remove", insert.editId)).getBoolean("queueOk"))
            assertFalse(send(QueueEdit("remove", keys.first())).getBoolean("queueOk"))
            assertEquals(listOf("night-drive", "satellites", "paper-moons"), ids())
        } finally {
            Connect.reset()
            Connect.netHook = null
        }
    }

    @Test fun followsAQueueAtRest() {
        here.follow(ConnectQueue(listOf("night-drive", "satellites", "paper-moons"), 1, null, shuffle = false, repeat = true), 30.0, ready = false)
        assertEquals(listOf("night-drive", "satellites", "paper-moons"), ids())
        assertEquals("satellites", player.currentMediaItem?.mediaId)
        assertEquals(30_000L, player.currentPosition)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
        val st = here.state()!!
        assertEquals(1, st.qi)
        assertFalse(st.playing)
        assertTrue(st.repeat)
        assertNull(st.order)
        assertEquals(228.0, st.durSec, 0.01) // from the library while nothing is loaded
    }

    @Test fun aShuffledQueueKeepsItsOrderAndTheListUnderneath() {
        // The desktop shuffled "night-drive, satellites, paper-moons, blue-hour" into this order.
        val played = listOf("paper-moons", "night-drive", "blue-hour", "satellites")
        here.follow(ConnectQueue(played, 2, listOf("night-drive", "satellites", "paper-moons", "blue-hour"), shuffle = true, repeat = false), 12.0, ready = false)
        assertTrue(player.shuffleModeEnabled)
        assertEquals(played, ids())
        assertEquals("blue-hour", player.currentMediaItem?.mediaId)
        val st = here.state()!!
        assertEquals(played, st.queue)
        assertEquals(2, st.qi)
        assertEquals(listOf("night-drive", "satellites", "paper-moons", "blue-hour"), st.order)
        // Shuffle off here goes back to the list as it was.
        player.shuffleModeEnabled = false
        assertEquals(listOf("night-drive", "satellites", "paper-moons", "blue-hour"), ids())
        assertEquals("blue-hour", player.currentMediaItem?.mediaId)
    }

    @Test fun aShuffledQueueWithSongsAddedLaterStillPlaysInTheSameOrder() {
        // Autoplay added a song after shuffling: the list underneath no longer matches, the order still does.
        val played = listOf("paper-moons", "night-drive", "low-tide")
        here.follow(ConnectQueue(played, 1, listOf("night-drive", "paper-moons"), shuffle = true, repeat = false), 0.0, ready = false)
        assertEquals(played, ids())
        assertEquals("night-drive", player.currentMediaItem?.mediaId)
    }

    @Test fun songsThisPhoneDoesNotHaveAreLeftOut() {
        here.follow(ConnectQueue(listOf("night-drive", "not-synced-yet", "satellites"), 1, null, shuffle = false, repeat = false), 50.0, ready = false)
        assertEquals(listOf("night-drive", "satellites"), ids())
        // The place moves on to the next song it has.
        assertEquals("satellites", player.currentMediaItem?.mediaId)
    }

    @Test fun theSameQueueOnlyMovesThePlace() {
        val q = ConnectQueue(listOf("night-drive", "satellites", "paper-moons"), 0, null, shuffle = false, repeat = false)
        here.follow(q, 5.0, ready = false)
        val first = player.getMediaItemAt(2)
        here.follow(q.copy(qi = 2), 40.0, ready = false)
        assertTrue("not reloaded", first === player.getMediaItemAt(2))
        assertEquals(2, player.currentMediaItemIndex)
        assertEquals(40_000L, player.currentPosition)
    }

    @Test fun openingThePickerOnlyWarmsALocalSongAndDismissalReleasesIt() {
        val q = ConnectQueue(listOf("night-drive"), 0, null, shuffle = false, repeat = false)
        here.follow(q, 4.0, ready = false)
        assertNull("no speculative stream", here.warm("night-drive", 4.08))
        val item = player.currentMediaItem!!.buildUpon().setUri("file:///song.wav").build()
        player.setMediaItem(item)
        assertNull(here.warm("satellites", 4.08))
        val dismiss = requireNotNull(here.warm("night-drive", 4.08))
        assertEquals(4080L, player.currentPosition)
        assertFalse(player.playWhenReady)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        dismiss()
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertFalse(player.playWhenReady)
    }

    @Test fun aPlayingPlayerIsLeftAlone() {
        here.follow(ConnectQueue(listOf("night-drive", "satellites"), 0, null, shuffle = false, repeat = false), 0.0, ready = false)
        player.prepare(); player.play()
        here.follow(ConnectQueue(listOf("paper-moons"), 0, null, shuffle = false, repeat = false), 0.0, ready = false)
        assertEquals(listOf("night-drive", "satellites"), ids())
        assertTrue(here.state()!!.playing)
        player.stop()
    }
}
