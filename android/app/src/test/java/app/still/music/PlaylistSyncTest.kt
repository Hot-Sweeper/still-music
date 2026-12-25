package app.still.music

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Measure real time at the HTTP boundary. The paused looper never runs a debounce by accident. */
@RunWith(AndroidJUnit4::class)
class PlaylistSyncTest {
    private lateinit var lib: Library
    private val playlist get() = lib.now.playlists.first { it.id == Fixtures.playlistId }
    private val main get() = shadowOf(Looper.getMainLooper())
    private val posts = LinkedBlockingQueue<Pair<Long, Playlist>>()
    private val release = CountDownLatch(1)
    private val received = CountDownLatch(1)
    @Volatile private var fail = false
    @Volatile private var blocked = false

    @Before fun setUp() {
        lib = Fixtures.load()
        StillMusicApp.instance.getSharedPreferences("still", 0).edit().putLong("home-rev", 18).apply()
        lib.edit { s -> s.copy(playlists = s.playlists.map { Playlist(JSONObject(it.raw.toString()).put("pushed", it.created)) }) }
        Home.hook = { route, method, data ->
            when {
                route == "/api/changes" && method == "POST" -> {
                    val at = System.nanoTime()
                    val raw = (data as JSONObject).getJSONArray("playlists").getJSONObject(0)
                    posts.add(at to Playlist(raw))
                    if (fail) throw HomeError(0, "offline")
                    JSONObject().put("rev", 19)
                }
                route.startsWith("/api/library?") -> {
                    if (blocked) {
                        received.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    }
                    JSONObject().put("rev", 19)
                }
                else -> JSONObject()
            }
        }
    }

    @After fun tearDown() {
        release.countDown()
        Home.hook = null
    }

    private fun settle() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (Sync.busy && System.nanoTime() < deadline) { main.idle(); Thread.sleep(1) }
        assertFalse(Sync.busy)
    }

    private fun drop(from: Int, to: Int): Playlist {
        val before = System.nanoTime()
        val moved = lib.movePlaylistSong(playlist, from, to)!!
        val (at, sent) = posts.poll(1, TimeUnit.SECONDS) ?: error("No POST on release")
        val ms = (at - before) / 1e6
        println("Drop to /api/changes (${moved.items.size} rows): $ms ms")
        assertTrue("POST after $ms ms", ms < 100)
        assertEquals(moved.updated, sent.updated)
        assertEquals(moved.items.map { it.title }, sent.items.map { it.title })
        assertFalse(sent.raw.has("pushed"))
        return moved
    }

    @Test fun movingThroughALongPlaylistDoesNotWaitForTheDebounce() {
        val songs = playlist.items
        val items = JSONArray().apply { repeat(1000) { put(songs[it % songs.size].raw) } }
        lib.edit { s -> s.copy(playlists = listOf(Playlist(JSONObject(playlist.raw.toString()).put("items", items)))) }
        val moved = drop(0, 999)
        settle()
        assertEquals(moved.updated, playlist.pushed)
    }

    @Test fun dropAndUndoGoHomeEvenWhileThePreviousSyncIsStalled() {
        blocked = true
        Sync.now()
        assertTrue(received.await(3, TimeUnit.SECONDS))
        // Fill the other three ordinary IO workers too. The live requests must not wait on files.
        val occupied = CountDownLatch(3)
        repeat(3) { StillMusicApp.io { occupied.countDown(); release.await(5, TimeUnit.SECONDS) } }
        assertTrue(occupied.await(3, TimeUnit.SECONDS))
        val moved = drop(0, 1)
        val restored = drop(1, 0)
        assertTrue(restored.updated > moved.updated)
        release.countDown()
        settle()
        assertEquals(restored.updated, playlist.pushed)
        assertEquals(0, posts.size)
    }

    @Test fun aFailedSendRetriesTheSameOrderWithoutRollingBack() {
        val seen = mutableListOf<String>()
        lib.listen { seen += playlist.items.first().title }
        fail = true
        val moved = drop(0, 1)
        settle()
        assertEquals(SyncProblem.Away, Sync.problem)
        assertTrue(playlist.pushed < moved.updated)
        fail = false
        main.idleFor(Duration.ofMillis(2600))
        settle()
        assertEquals(moved.updated, posts.remove().second.updated)
        assertEquals(moved.updated, playlist.pushed)
        assertEquals(setOf("Satellites"), seen.toSet())
        assertNull(Sync.problem)
    }
}
