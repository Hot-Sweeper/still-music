package app.still.music

import app.still.kit.*
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin

/**
 * Offline first (December 2026: a song somebody had downloaded loaded forever on 5G): a stored copy plays
 * from its file with home unreachable, a half-fetched copy is never played, a song that cannot load stops
 * waiting with a toast, streams load the whole song ahead, and what was streamed is kept.
 */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [PlaybackMarkTest.Speaker::class])
class OfflineFirstTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private val app get() = StillMusicApp.instance
    private val localCopy = Streaming.localCopy
    private val streamUrl = Streaming.streamUrl
    private val servers = ArrayList<HttpServer>()
    private val unblock = CountDownLatch(1)

    private val stored = "stored-song-01"
    private val missing = "missing-song-01"
    private val other = "other-song-01"
    private val damaged = "damaged-song-01"

    @Before fun init() {
        Fixtures.load()
        Connect.reset()
        LiveLevels.resetForTest()
        ShadowAudioTrack.setMinBufferSize(12000)
    }

    @After fun reset() {
        unblock.countDown()
        servers.forEach { it.stop(0) }
        Streaming.localCopy = localCopy
        Streaming.streamUrl = streamUrl
        StreamCache.release()
        Connect.reset()
        LiveLevels.resetForTest()
        Toasts.dismiss()
    }

    /* ------------------------------------------------------------ fixtures */

    private fun wav(seconds: Int = 3): ByteArray {
        val rate = 48000
        val bytes = rate * seconds * 4
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        repeat(rate * seconds) { i -> val v = (8000 * sin(2 * PI * 220 * i / rate)).toInt().toShort(); b.putShort(v).putShort(v) }
        return b.array()
    }

    private fun track(id: String, size: Long) = Track(JSONObject().put("id", id).put("file", "$id.wav").put("title", id).put("size", size).put("duration", 3))

    private fun library(vararg tracks: Track) {
        app.library.set(app.library.now.copy(tracks = app.library.now.tracks + tracks))
    }

    /** A home that takes the connection and then never answers (5G through a stalled tunnel). */
    private fun stalledHome(asked: AtomicInteger): String {
        val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        home.executor = java.util.concurrent.Executors.newCachedThreadPool()
        home.createContext("/") { ex -> asked.incrementAndGet(); unblock.await(); ex.close() }
        home.start()
        servers += home
        return "http://127.0.0.1:${home.address.port}"
    }

    /** A home that serves [bytes] for every song, with ranges. */
    private fun servingHome(bytes: ByteArray, asked: AtomicInteger): String {
        val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        home.createContext("/") { ex ->
            asked.incrementAndGet()
            val from = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
            ex.responseHeaders.add("Content-Type", "audio/wav")
            if (from > 0) ex.responseHeaders.add("Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
            ex.sendResponseHeaders(if (from > 0) 206 else 200, (bytes.size - from).toLong())
            ex.responseBody.use { it.write(bytes, from, bytes.size - from) }
        }
        home.start()
        servers += home
        return "http://127.0.0.1:${home.address.port}"
    }

    /** An upstream that counts what it is asked and serves [bytes] (or fails, with nothing to serve). */
    private class Upstream(val bytes: ByteArray?) : DataSource.Factory {
        val opened = ArrayList<DataSpec>()
        override fun createDataSource(): DataSource = object : DataSource {
            private var inner: ByteArrayDataSource? = null
            override fun addTransferListener(transferListener: TransferListener) = Unit
            override fun open(dataSpec: DataSpec): Long {
                synchronized(opened) { opened += dataSpec }
                val b = bytes ?: throw IOException("no network")
                return ByteArrayDataSource(b).also { inner = it }.open(dataSpec)
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = inner!!.read(buffer, offset, length)
            override fun getUri(): Uri? = inner?.uri
            override fun close() { inner?.close(); inner = null }
        }
    }

    private fun readAll(s: DataSource, spec: DataSpec): ByteArray {
        val out = ByteArrayOutputStream()
        try {
            s.open(spec)
            val b = ByteArray(8192)
            while (true) { val n = s.read(b, 0, b.size); if (n == C.RESULT_END_OF_INPUT) break; out.write(b, 0, n) }
        } finally { s.close() }
        return out.toByteArray()
    }

    private fun homeSpec(id: String, base: String = "https://home.invalid:4747") = DataSpec(Uri.parse("$base/api/songs/$id?t=old"))

    private fun item(id: String, uri: String) = MediaItem.Builder().setMediaId(id).setUri(uri)
        .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(id).build()).build()

    /** Runs the service's decks; [until] is asked between short steps of simulated and real time. */
    private fun withService(test: (PlaybackService) -> Unit) {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            main.idle()
            test(service.get())
        } finally {
            service.destroy()
        }
    }

    /**
     * Steps simulated time ([maxMs] in [stepMs] steps) until [done]; the player's own threads run in real
     * time, so it also keeps going (sleeping, without moving the clock) until at least [realMs] really passed.
     */
    private fun waitFor(maxMs: Long, stepMs: Long = 20, realMs: Long = 6_000, done: () -> Boolean): Boolean {
        var t = 0L
        val start = System.nanoTime()
        while (true) {
            if (done()) return true
            if (t < maxMs) { main.idleFor(Duration.ofMillis(stepMs)); t += stepMs }
            else if ((System.nanoTime() - start) / 1_000_000 >= realMs) return done()
            else main.idle()
            Thread.sleep(5)
        }
    }

    /* ------------------------------------------------------------ a stored copy */

    @Test fun aStoredCopyIsReadFromItsFileWithoutTouchingTheNetwork() {
        val song = wav()
        val file = File(app.cacheDir, "stored.wav").apply { writeBytes(song) }
        Streaming.localCopy = { if (it == stored) file else null }
        val up = Upstream(null)
        val got = readAll(HomeSource(app, up), homeSpec(stored))
        assertArrayEquals(song, got)
        assertTrue("the network was asked: ${up.opened}", up.opened.isEmpty())
        // From the middle too (a seek): the file's own bytes at that place.
        val part = readAll(HomeSource(app, up), homeSpec(stored).subrange(1000, 500))
        assertArrayEquals(song.copyOfRange(1000, 1500), part)
        assertTrue(up.opened.isEmpty())
    }

    @Test fun aStoredSongPlaysAtOnceWhileHomeHangs() = withService { svc ->
        val song = wav()
        val file = File(app.cacheDir, "stored.wav").apply { writeBytes(song) }
        val asked = AtomicInteger()
        val home = stalledHome(asked)
        library(track(stored, song.size.toLong()))
        Streaming.localCopy = { if (it == stored) file else null }
        Streaming.streamUrl = { "$home/api/songs/$it?t=x" }
        val p = svc.cur!!.player
        // Queued while the copy was still on its way: the entry holds home's address.
        p.setMediaItem(item(stored, "$home/api/songs/$stored?t=x"))
        p.prepare()
        p.play()
        assertTrue("never ready: state ${p.playbackState}, error ${p.playerError}", waitFor(1500) { p.playbackState == Player.STATE_READY })
        assertNull(p.playerError)
        assertEquals("home was asked for a song stored here", 0, asked.get())
    }

    /* ------------------------------------------------------------ a partial copy */

    @Test fun aHalfFetchedCopyIsNeverPlayed() {
        Sync.pretend("Ares", 1284, "https://home.invalid:4747", "key")
        val song = wav()
        library(track(missing, song.size.toLong()))
        // The mirror stopped halfway: only the .part is there.
        File(Mirror.songs, "$missing.wav.part").writeBytes(song.copyOf(song.size / 2))
        try {
            assertNull(Streaming.local(missing))
            val resolved = PlaybackService.resolve(app, PlaybackService.item(missing))!!
            assertEquals("https", resolved.localConfiguration!!.uri.scheme)
            // Opened, it comes whole from home, never from the half file.
            Streaming.streamUrl = { "https://home.invalid:4747/api/songs/$it?t=new" }
            val up = Upstream(song)
            assertArrayEquals(song, readAll(HomeSource(app, up), homeSpec(missing)))
            assertEquals(1, up.opened.size)
            assertEquals("new", up.opened[0].uri.getQueryParameter("t"))
        } finally {
            File(Mirror.songs, "$missing.wav.part").delete()
        }
    }

    @Test fun aDamagedStoredCopyFallsBackToHomeAtOnce() = withService { svc ->
        val song = wav()
        val asked = AtomicInteger()
        val home = servingHome(song, asked)
        library(track(damaged, song.size.toLong()))
        val broken = File(app.cacheDir, "broken.wav").apply { writeBytes(ByteArray(song.size) { 7 }) }
        Streaming.localCopy = { if (it == damaged) broken else null }
        Streaming.streamUrl = { "$home/api/songs/$it?t=x" }
        val p = svc.cur!!.player
        p.setMediaItem(item(damaged, Uri.fromFile(broken).toString()))
        p.prepare()
        p.play()
        // Alone it recovers in about a second; a full suite under heavy load starves the player's own threads,
        // so the real-time bound is wide. A stuck recovery still fails here.
        assertTrue("never recovered: state ${p.playbackState}, error ${p.playerError}", waitFor(3000, realMs = 20_000) { p.playbackState == Player.STATE_READY })
        assertTrue(asked.get() > 0)
        assertEquals("http", p.currentMediaItem!!.localConfiguration!!.uri.scheme)
        // Streamed whole, the good copy replaces the damaged one on the phone, and it is trusted again.
        try {
            assertTrue("not kept", waitFor(3000) { Streaming.trusted(damaged) && Mirror.localFile(damaged, "wav") != null })
            assertArrayEquals(song, Mirror.localFile(damaged, "wav")!!.readBytes())
        } finally {
            File(Mirror.songs, "$damaged.wav").delete()
        }
    }

    /* ------------------------------------------------------------ never hang */

    @Test fun aSongHomeCannotSendStopsLoadingAndTheNextOneOnThePhonePlays() = withService { svc ->
        val song = wav()
        val file = File(app.cacheDir, "other.wav").apply { writeBytes(song) }
        val asked = AtomicInteger()
        val home = stalledHome(asked)
        library(track(missing, song.size.toLong()), track(other, song.size.toLong()))
        Streaming.localCopy = { if (it == other) file else null }
        Streaming.streamUrl = { "$home/api/songs/$it?t=x" }
        val p = svc.cur!!.player
        p.setMediaItems(listOf(item(missing, "$home/api/songs/$missing?t=x"), item(other, Uri.fromFile(file).toString())))
        p.prepare()
        p.play()
        assertTrue(waitFor(2000) { asked.get() > 0 })
        assertEquals(Player.STATE_BUFFERING, p.playbackState)
        // Within the patience the song still waits; after it, never.
        assertFalse(waitFor(Streaming.SILENT_MS - 3_000, 250, realMs = 0) { p.currentMediaItemIndex == 1 })
        assertTrue("still loading: index ${p.currentMediaItemIndex}, state ${p.playbackState}",
            waitFor(6_000, 250) { p.currentMediaItemIndex == 1 && p.playbackState == Player.STATE_READY })
        assertTrue(p.playWhenReady)
        assertEquals(StillMusicApp.text(R.string.cant_reach_next, missing), Toasts.shown?.text)
    }

    @Test fun withNothingOnThePhoneTheSongPausesWithTryAgain() = withService { svc ->
        val asked = AtomicInteger()
        val home = stalledHome(asked)
        library(track(missing, 1000))
        Streaming.localCopy = { null }
        Streaming.streamUrl = { "$home/api/songs/$it?t=x" }
        val p = svc.cur!!.player
        p.setMediaItem(item(missing, "$home/api/songs/$missing?t=x"))
        p.prepare()
        p.play()
        assertTrue(waitFor(2000) { asked.get() > 0 })
        assertTrue("spinner still running: state ${p.playbackState}, playWhenReady ${p.playWhenReady}",
            waitFor(Streaming.SILENT_MS + 4_000, 250) { !p.playWhenReady && p.playbackState == Player.STATE_IDLE })
        val toast = Toasts.shown!!
        assertEquals(StillMusicApp.text(R.string.cant_reach, missing), toast.text)
        assertEquals(StillMusicApp.text(R.string.try_again), toast.action)
        assertEquals(missing, p.currentMediaItem?.mediaId)
    }

    @Test fun aTrickleStillEndsAfterThePatience() {
        val w = LoadWatch(silentMs = 12_000, patienceMs = 25_000)
        var bytes = 0L
        assertFalse(w.check(0, waiting = true, loaded = bytes))
        for (t in 1_000L..24_000L step 1_000) { bytes += 10; assertFalse("gave up at $t", w.check(t, true, bytes)) }
        assertTrue(w.check(25_000, true, bytes + 10))
        // Silence alone ends it sooner; playing (not waiting) clears the clock.
        val s = LoadWatch(silentMs = 12_000, patienceMs = 25_000)
        assertFalse(s.check(0, true, 5)); assertFalse(s.check(11_000, true, 5)); assertTrue(s.check(12_000, true, 5))
        assertFalse(s.check(13_000, false, 5)); assertFalse(s.check(14_000, true, 5)); assertFalse(s.check(25_000, true, 5)); assertTrue(s.check(26_000, true, 5))
    }

    /* ------------------------------------------------------------ streaming */

    @Test fun streamsLoadTheWholeSongAheadAndRetryQuickly() {
        assertTrue(Streaming.AHEAD_MS >= 5 * 60_000)
        assertTrue(Streaming.START_MS in 1_000..2_500)
        assertTrue(Streaming.RESUME_MS >= 4_000)
        assertTrue(Streaming.READ_MS in 5_000..15_000)
        assertTrue(Streaming.SILENT_MS < Streaming.PATIENCE_MS)
        assertTrue(Playback.SETTLE_MS > Streaming.PATIENCE_MS)
        val retry = Streaming.Retry()
        assertEquals(Streaming.RETRIES, retry.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))
        fun delay(n: Int) = retry.getRetryDelayMsFor(LoadErrorHandlingPolicy.LoadErrorInfo(
            LoadEventInfo(0, DataSpec(Uri.EMPTY), 0), MediaLoadData(C.DATA_TYPE_MEDIA), IOException("blip"), n))
        assertEquals(500L, delay(1)); assertEquals(1_000L, delay(2)); assertEquals(2_000L, delay(4)); assertEquals(2_000L, delay(20))
        // The load control keeps loading far past the 50 s Media3 stops at by default.
        val lc = Streaming.loadControl()
        assertNotNull(lc)
    }

    @Test fun wiFiStaysAtFullPowerOnlyWhileASongStreamsOrAnotherDeviceWatches() {
        val file = File(app.cacheDir, "stored.wav").apply { writeBytes(wav()) }
        Streaming.localCopy = { if (it == stored) file else null }
        val home = "http://127.0.0.1:9/api/songs"
        val kept = item(stored, "$home/$stored?t=x")
        val streamed = item(other, "$home/$other?t=x")
        val copied = item(other, Uri.fromFile(file).toString())
        assertEquals(C.WAKE_MODE_LOCAL, PlaybackService.wakeMode(kept, copied, watched = false))
        assertEquals(C.WAKE_MODE_LOCAL, PlaybackService.wakeMode(kept, null, watched = false))
        // The next song streams: its first bytes must not wait for Wi-Fi to wake.
        assertEquals(C.WAKE_MODE_NETWORK, PlaybackService.wakeMode(kept, streamed, watched = false))
        assertEquals(C.WAKE_MODE_NETWORK, PlaybackService.wakeMode(streamed, null, watched = false))
        // A desk or the other phone is open: its taps land at once.
        assertEquals(C.WAKE_MODE_NETWORK, PlaybackService.wakeMode(kept, copied, watched = true))
    }

    @Test fun aBigStreamLoadsInBurstsNotATrickle() {
        var wifi = true
        val lc = Streaming.loadControl { wifi }
        val id = androidx.media3.exoplayer.analytics.PlayerId("deck")
        lc.onPrepared(id)
        val alloc = lc.getAllocator(id)
        val held = ArrayDeque<androidx.media3.exoplayer.upstream.Allocation>()
        fun fill(bytes: Long) { while (alloc.totalBytesAllocated < bytes) held.addLast(alloc.allocate()) }
        fun drop(bytes: Long) { while (alloc.totalBytesAllocated > bytes) alloc.release(held.removeFirst()) }
        // A song streamed from home (a file would use Media3's local buffer rules).
        val tl = androidx.media3.exoplayer.source.SinglePeriodTimeline(600_000_000L, true, false, false, null, MediaItem.fromUri("https://home.invalid:4747/api/songs/song-1234"))
        val period = androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(tl.getUidOfPeriod(0))
        fun asks(aheadS: Long, rebuffering: Boolean = false) = lc.shouldContinueLoading(androidx.media3.exoplayer.LoadControl.Parameters(
            id, tl, period, 0L, aheadS * 1_000_000L, 1f, true, rebuffering, C.TIME_UNSET, C.TIME_UNSET))
        // A song that fits loads on as before.
        fill(5L shl 20)
        assertTrue(asks(120))
        // A big one: full by size, it rests ...
        fill(Streaming.AHEAD_BYTES.toLong())
        assertFalse(asks(60))
        // ... while the player uses some (Media3 alone would load again here, a little at a time) ...
        drop(Streaming.AHEAD_BYTES * 3L / 4)
        assertFalse(asks(45))
        drop((Streaming.AHEAD_BYTES * 0.4).toLong())
        assertFalse(asks(40))
        // ... until a quarter is left, then fills up in one go.
        drop((Streaming.AHEAD_BYTES * Streaming.REFILL_SHARE).toLong() - 1)
        assertTrue(asks(30 + 5))
        fill(Streaming.AHEAD_BYTES * 3L / 4)
        assertTrue(asks(50))
        fill(Streaming.AHEAD_BYTES.toLong())
        assertFalse(asks(60))
        // Little sound left (a very dense file) or running dry: it loads at once.
        drop(Streaming.AHEAD_BYTES * 3L / 4)
        assertTrue(asks(Streaming.REFILL_MS / 1000 - 1))
        assertTrue(asks(40, rebuffering = true))
        // Resting when the phone leaves the Wi-Fi: it fills up at once, and on mobile data the buffer is kept full.
        fill(Streaming.AHEAD_BYTES.toLong())
        assertFalse(asks(60))
        drop(Streaming.AHEAD_BYTES * 3L / 4)
        assertFalse(asks(45))
        wifi = false
        android.os.SystemClock.sleep(Streaming.STEADY_EVERY)
        assertTrue(asks(45))
        fill(Streaming.AHEAD_BYTES.toLong())
        assertFalse(asks(60))
        drop(Streaming.AHEAD_BYTES * 3L / 4)
        assertTrue(asks(45))
        while (held.isNotEmpty()) alloc.release(held.removeFirst())
        lc.onReleased(id)
    }

    @Test fun aStreamedSongIsReadFromTheCacheAgainAndKeptWhenWhole() {
        val song = wav(2)
        library(track(missing, song.size.toLong()))
        Streaming.localCopy = { id -> app.library.now.track(id)?.let { Mirror.localFile(it.id, it.ext) } }
        Streaming.streamUrl = { "https://home.invalid:4747/api/songs/$it?t=new" }
        val up = Upstream(song)
        File(Mirror.songs, "$missing.wav").delete()
        try {
            assertArrayEquals(song, readAll(HomeSource(app, up), homeSpec(missing)))
            assertEquals(1, up.opened.size)
            // Again, and with another token: from the cache, home not asked.
            assertArrayEquals(song, readAll(HomeSource(app, up), homeSpec(missing)))
            assertArrayEquals(song.copyOfRange(4000, 9000), readAll(HomeSource(app, up), homeSpec(missing).subrange(4000, 5000)))
            assertEquals(1, up.opened.size)
            assertEquals(song.size.toLong(), StreamCache.whole(app, missing))
            // Heard whole: stored like a downloaded song, then read from that file.
            assertTrue(Streaming.keep(app, missing))
            val kept = Mirror.localFile(missing, "wav")
            assertNotNull(kept)
            assertArrayEquals(song, kept!!.readBytes())
            assertEquals(-1L, StreamCache.whole(app, missing))
            assertArrayEquals(song, readAll(HomeSource(app, Upstream(null)), homeSpec(missing)))
        } finally {
            File(Mirror.songs, "$missing.wav").delete()
        }
    }

    @Test fun aSongNotHeardWholeIsNotKept() {
        val song = wav(2)
        library(track(missing, song.size.toLong()))
        Streaming.localCopy = { null }
        Streaming.streamUrl = { "https://home.invalid:4747/api/songs/$it?t=new" }
        readAll(HomeSource(app, Upstream(song)), homeSpec(missing).subrange(0, 10_000))
        assertEquals(-1L, StreamCache.whole(app, missing))
        assertFalse(Streaming.keep(app, missing))
        assertNull(Mirror.localFile(missing, "wav"))
    }

    @Test fun onlyHomeSongAddressesAreTakenForSongs() {
        assertEquals("5d21dc41-45b9-4644-8d6d-93e07935b44c", Streaming.songId(Uri.parse("https://ares.tail1234.ts.net:4747/api/songs/5d21dc41-45b9-4644-8d6d-93e07935b44c?t=abc")))
        assertNull(Streaming.songId(Uri.parse("https://home/api/songs/5d21dc41-45b9/cover?t=abc")))
        assertNull(Streaming.songId(Uri.parse("file:///data/songs/5d21dc41-45b9.opus")))
        assertNull(Streaming.songId(Uri.parse("still-preview://song/abc:def")))
    }
}
