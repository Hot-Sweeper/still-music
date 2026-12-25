package app.still.music

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Real Media3 timeline, never prepared. A refresh must never change playback or drop a manual addition. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class QueuePicksTest {
    private lateinit var player: ExoPlayer
    private fun song(id: String, manual: Boolean = false, auto: Boolean = false) =
        PlaybackService.item(id, queued = manual, auto = auto).buildUpon().setUri("file:///$id.mp3").build()
    private fun order() = PlaybackService.playOrder(player).map { player.getMediaItemAt(it).mediaId }

    @Before fun setUp() {
        player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        player.setMediaItems(listOf(song("past"), song("now"), song("manual", true),
            song("list"), song("a", auto = true), song("manual", true), song("b", auto = true)), 1, 5678)
    }

    @After fun tearDown() {
        player.release()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Wait only for the off-thread walk. The test player never prepares or opens a stream. */
    private fun awaitWalk(done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline) { "Still waiting for the queue: ${order()}" }
            Thread.sleep(5)
        }
    }

    private fun library() {
        val lib = Fixtures.load()
        Connect.reset()
        Stats.radioSeed = null
        val space = Listening.prepare(lib.now.tracks)
        space.songs.forEachIndexed { i, t -> t.v = FloatArray(space.songs.size).apply { this[i] = 1f } }
    }

    @Test fun aRadioCanKeepItsFirstPairWhenTheRestOfTheListArrives() {
        library()
        ShuffleMemory.reset()
        val picks = QueuePicks { player }
        try {
            ShuffleMemory.setHit("night-drive>paper-moons", true)
            Stats.radioSeed = "night-drive"
            player.setMediaItem(song("night-drive"))
            picks.arrived(skipped = false, startedExploring = false)
            assertEquals(listOf("night-drive"), order())
            player.addMediaItems(listOf(song("satellites"), song("paper-moons")))
            val entry = player.getMediaItemAt(2)
            picks.keepPair()
            assertEquals(listOf("night-drive", "paper-moons", "satellites"), order())
            assertEquals(entry, player.getMediaItemAt(1))
        } finally {
            picks.close()
            Stats.radioSeed = null
            ShuffleMemory.reset()
            Listening.prepare(emptyList())
        }
    }

    @Test fun autoplayUsesAPairOnlyInItsOwnSlot() {
        library()
        ShuffleMemory.reset()
        val picks = QueuePicks { player }
        try {
            ShuffleMemory.setHit("night-drive>paper-moons", true)
            Autoplay.use(true)
            picks.start()
            player.setMediaItem(song("night-drive"))
            picks.arrived(skipped = false, startedExploring = false)
            assertEquals(1, player.mediaItemCount)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(501))
            assertEquals("paper-moons", order()[1])
            assertTrue(player.getMediaItemAt(1).mediaMetadata.extras!!.getBoolean(PlaybackService.AUTO))
            Autoplay.use(false)
            assertEquals(listOf("night-drive"), order())
            Autoplay.use(true)
            fun checkNext(manual: Boolean, auto: Boolean, shuffle: Boolean) {
                player.setMediaItems(listOf(song("night-drive"), song("satellites", auto = auto), song("low-tide", manual)))
                player.shuffleModeEnabled = shuffle
                picks.keepPair()
                assertEquals("satellites", player.getMediaItemAt(1).mediaId)
                assertEquals(3, player.mediaItemCount)
            }
            checkNext(manual = false, auto = false, shuffle = false)
            checkNext(manual = true, auto = true, shuffle = false)
            checkNext(manual = false, auto = true, shuffle = true)
        } finally {
            picks.close()
            ShuffleMemory.reset()
            Listening.prepare(emptyList())
        }
    }

    @Test fun radioRefreshKeepsTheManualEntryAndAutoplayBoundary() {
        library()
        Stats.radioSeed = "night-drive"
        player.setMediaItems(listOf(song("night-drive"), song("satellites"), song("paper-moons", true),
            song("old1"), song("old2"), song("auto", auto = true)), 1, 5678)
        val picks = QueuePicks { player }
        try {
            picks.start()
            picks.arrived(skipped = false, startedExploring = true)
            awaitWalk { "old1" !in order() }
            assertEquals(listOf("night-drive", "satellites", "paper-moons"), order().take(3))
            // The radio's own two songs are steered; autoplay's tail after them may come with the same plan now.
            assertEquals(5, (0 until player.mediaItemCount).count { player.getMediaItemAt(it).mediaMetadata.extras?.getBoolean(PlaybackService.AUTO) != true })
            Autoplay.use(false)
            assertEquals(5, order().size)
            assertEquals(5678, player.currentPosition)
        } finally {
            picks.close()
            Toasts.dismiss()
            Autoplay.use(true)
            Stats.radioSeed = null
            Listening.prepare(emptyList())
        }
    }

    @Test fun autoplayRefreshAndUndoKeepTheListAndTurningItOffTakesBackOnlyItsPicks() {
        library()
        val list = listOf("night-drive", "satellites", "paper-moons")
        player.setMediaItems(list.map { song(it, manual = it == "satellites") }, 0, 5678)
        val picks = QueuePicks { player }
        fun key() = player.getMediaItemAt(list.size).mediaMetadata.extras!!.getString(PlaybackService.ENTRY_ID)
        try {
            Autoplay.use(true)
            picks.start()
            picks.arrived(skipped = false, startedExploring = false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(501))
            awaitWalk { player.mediaItemCount > list.size }
            val first = key()
            assertTrue(player.getMediaItemAt(list.size).mediaMetadata.extras!!.getBoolean(PlaybackService.AUTO))
            // Exploring starts: autoplay's songs are picked again (the same ones stay where they are).
            val before = picks.settled
            picks.arrived(skipped = false, startedExploring = true)
            awaitWalk { picks.settled > before }
            assertEquals(list, order().take(list.size))
            val again = picks.settled
            Toasts.act()
            awaitWalk { picks.settled > again }
            assertEquals(list, order().take(list.size))
            assertNotNull(first)
            Autoplay.use(false)
            assertEquals(list, order())
            assertEquals(5678, player.currentPosition)
        } finally {
            picks.close()
            Toasts.dismiss()
            Autoplay.use(true)
            Listening.prepare(emptyList())
        }
    }

    @Test fun autoplayKeepsTheOriginalListAndBothManualEntries() {
        val q = PickQueue(player)
        val remove = q.replaceable(autoplayOnly = true)
        assertEquals(listOf("past", "now", "manual", "list", "manual"), q.kept(remove))
        assertTrue(q.apply(remove, listOf(song("new", auto = true))))
        assertEquals(q.kept(remove) + "new", order())
        assertEquals("now", player.currentMediaItem!!.mediaId)
        assertEquals(5678, player.currentPosition)
        val undo = PickQueue(player)
        assertTrue(undo.apply(undo.replaceable(true), listOf(song("other", auto = true))))
        assertEquals(q.kept(remove) + "other", order())
    }

    @Test fun radioAndFreeplayReplaceOnlyTheirOwnFutureEntries() {
        val q = PickQueue(player)
        assertTrue(q.apply(q.replaceable(false), listOf(song("new"))))
        assertEquals(listOf("past", "now", "manual", "manual", "new"), order())
    }

    @Test fun shuffleKeepsPlayedSongsAndManualAdditionsInPlayOrder() {
        player.setShuffleOrder(DefaultShuffleOrder(intArrayOf(4, 1, 3, 5, 6, 2, 0), 42L))
        player.shuffleModeEnabled = true
        val q = PickQueue(player)
        assertTrue(q.apply(q.replaceable(false), listOf(song("new"))))
        assertEquals(listOf("a", "now", "manual", "manual", "new"), order())
        assertEquals(5678, player.currentPosition)
    }

    @Test fun addingOrChangingAManualEntryWhilePickingCancelsTheRefresh() {
        val q = PickQueue(player)
        player.replaceMediaItem(2, song("manual", true))
        assertFalse(q.apply(q.replaceable(false), listOf(song("new"))))
        val next = PickQueue(player)
        player.addMediaItem(song("last", true))
        assertFalse(next.apply(next.replaceable(false), listOf(song("new"))))
        assertEquals("last", order().last())
    }

    @Test fun toppingUpLeavesEveryExistingEntryInPlace() {
        val before = order()
        assertTrue(PickQueue(player).apply(emptyList(), listOf(song("new", auto = true))))
        assertEquals(before + "new", order())
        val q = PickQueue(player)
        assertTrue(q.apply(q.replaceable(true), emptyList()))
        assertEquals(listOf("past", "now", "manual", "list", "manual"), order())
    }
}
