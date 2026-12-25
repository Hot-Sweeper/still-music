package app.still.music

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * How a home song reaches the player, offline first.
 *
 * - A song with a stored copy (Mirror) is read from that file, whatever address its queue entry holds:
 *   no network, no wait. An entry queued while the copy was still on its way picks the file up when
 *   it opens ([HomeSource]).
 * - Otherwise it streams from home through a cache keyed by the song ([StreamCache]); a song heard
 *   whole is kept like a downloaded one ([keep]), so it plays offline from then on.
 * - A stream loads the whole song ahead in one go ([loadControl]), retries quickly after a blip
 *   ([Retry]), and the service gives up on a load that stays silent ([LoadWatch]), so the spinner
 *   never runs forever.
 */
@OptIn(UnstableApi::class)
object Streaming {
    /** Sound needed before a song starts, and before it goes on after running dry (a longer cushion, so a blip does not stutter). */
    const val START_MS = 1_500
    const val RESUME_MS = 5_000
    /** Loads on without stopping until this much is ahead (all of nearly any song), so the line never sits idle mid-song. */
    const val AHEAD_MS = 10 * 60_000
    /** At most this much of a song in memory per deck (a long FLAC streams the rest through the open line and the cache). */
    const val AHEAD_BYTES = 24 shl 20
    const val CONNECT_MS = 8_000
    const val READ_MS = 10_000
    /** The player itself almost never gives up; [LoadWatch] does, by time. */
    const val RETRIES = 30
    /** A load that gets no byte for this long, or waits this long in all, is given up. */
    const val SILENT_MS = 12_000L
    const val PATIENCE_MS = 25_000L

    fun loadControl(steady: () -> Boolean = ::steadyNetwork): LoadControl = Bursts(DefaultLoadControl.Builder()
        .setBufferDurationsMs(AHEAD_MS, AHEAD_MS, START_MS, RESUME_MS)
        .setTargetBufferBytes(AHEAD_BYTES)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build(), steady)

    /** Home Wi-Fi and the like. On mobile data a dead spot can come any time, so there the buffer is always kept full. */
    private fun steadyNetwork() = runCatching {
        StillMusicApp.instance.getSystemService(android.net.ConnectivityManager::class.java).let { it.activeNetwork != null && !it.isActiveNetworkMetered }
    }.getOrDefault(false)
    /** How often a resting stream looks whether it is still on such a network (ms). */
    const val STEADY_EVERY = 2_000L

    /** A full buffer of a big song (over [AHEAD_BYTES]) waits until it is down to this share of it before loading on. */
    const val REFILL_SHARE = 0.25
    /** ... or to this much sound ahead (ms of the song), whichever comes first. */
    const val REFILL_MS = 30_000L

    /**
     * Loads in bursts. Media3 alone, once a song bigger than [AHEAD_BYTES] (a long hi-res FLAC) has filled the buffer,
     * loads a little again every time the player has used a little: the stream trickles in for the whole song and the
     * radio never rests (measured: 2 to 4 MB every 4 to 17 s for a 24 bit 96 kHz FLAC). Here a full buffer waits until a
     * quarter is left (or [REFILL_MS] of sound), then fills up again in one go: a gap of about a minute for such a
     * file, about three for a CD quality FLAC. Songs that fit in the buffer (nearly all) load exactly as before; the sound never waits for it.
     * Only on an unmetered network ([steady]): on mobile data every bit of buffer counts when the signal goes, so it loads as Media3 does,
     * and a stream that was resting fills up at once when the phone leaves the Wi-Fi.
     */
    internal class Bursts(private val inner: DefaultLoadControl, private val steady: () -> Boolean) : LoadControl {
        private var steadyAt = 0L
        private var steadyWas = false
        /** Asked by the player many times a second, looked up every [STEADY_EVERY]. */
        private fun steadyNow(): Boolean {
            val now = android.os.SystemClock.elapsedRealtime()
            if (steadyAt == 0L || now - steadyAt >= STEADY_EVERY) { steadyAt = now; steadyWas = steady() }
            return steadyWas
        }
        private val resting = java.util.Collections.newSetFromMap(ConcurrentHashMap<PlayerId, Boolean>())
        override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
            val id = parameters.playerId
            val more = inner.shouldContinueLoading(parameters)
            if (id !in resting) {
                // Full by size (not by time): rest from here.
                if (!more && parameters.bufferedDurationUs < AHEAD_MS * 1000L * parameters.playbackSpeed && !parameters.rebuffering && steadyNow()) resting += id
                return more
            }
            val bytes = inner.getAllocator(id).totalBytesAllocated
            val low = bytes <= AHEAD_BYTES * REFILL_SHARE || parameters.bufferedDurationUs <= REFILL_MS * 1000L * parameters.playbackSpeed
            if (!low && !parameters.rebuffering && steadyNow()) return false
            resting -= id
            return more
        }
        override fun onPrepared(playerId: PlayerId) { resting -= playerId; inner.onPrepared(playerId) }
        override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection>) =
            inner.onTracksSelected(parameters, trackGroups, trackSelections)
        override fun onStopped(playerId: PlayerId) { resting -= playerId; inner.onStopped(playerId) }
        override fun onReleased(playerId: PlayerId) { resting -= playerId; inner.onReleased(playerId) }
        override fun getAllocator(playerId: PlayerId): Allocator = inner.getAllocator(playerId)
        override fun getBackBufferDurationUs(playerId: PlayerId): Long = inner.getBackBufferDurationUs(playerId)
        override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = inner.retainBackBufferFromKeyframe(playerId)
        override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean = inner.shouldStartPlayback(parameters)
        override fun shouldContinuePreloading(playerId: PlayerId, timeline: androidx.media3.common.Timeline, mediaPeriodId: androidx.media3.exoplayer.source.MediaSource.MediaPeriodId, bufferedDurationUs: Long): Boolean =
            inner.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
    }

    /** Retries after half a second, then one, then every two: a blip costs a moment, not the song. */
    class Retry : DefaultLoadErrorHandlingPolicy(RETRIES) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val usual = super.getRetryDelayMsFor(loadErrorInfo)
            return if (usual == C.TIME_UNSET) usual else minOf(loadErrorInfo.errorCount * 500L, 2_000L)
        }
    }

    fun http(): DataSource.Factory = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(CONNECT_MS)
        .setReadTimeoutMs(READ_MS)

    /** What the player reads with: files as they are, home songs through [HomeSource]; every byte counted in [counter]. */
    fun sources(context: Context, counter: AtomicLong? = null): DataSource.Factory =
        DefaultDataSource.Factory(context, HomeSource.Factory(context)).apply {
            if (counter != null) setTransferListener(Counter(counter))
        }

    private class Counter(val n: AtomicLong) : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) { n.addAndGet(bytesTransferred.toLong()) }
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }

    private val SAFE = Regex("[\\w-]{6,64}")

    /** The song a home address plays (…/api/songs/<id>), or null for any other address. */
    fun songId(uri: Uri?): String? {
        if (uri == null || (uri.scheme != "http" && uri.scheme != "https")) return null
        val s = uri.pathSegments
        if (s.size < 3 || s[s.size - 3] != "api" || s[s.size - 2] != "songs") return null
        return s.last().takeIf { it.matches(SAFE) }
    }

    fun fromFile(item: MediaItem?) = item?.localConfiguration?.uri?.scheme == "file"
    fun fromHome(item: MediaItem?) = songId(item?.localConfiguration?.uri) != null

    /** Seams (tests): the stored copy of a song, and home's address for it now (fresh token). */
    @Volatile internal var localCopy: (String) -> File? = { id -> StillMusicApp.instance.library.now.track(id)?.let { Mirror.localFile(it.id, it.ext) } }
    @Volatile internal var streamUrl: (String) -> String? = { id -> if (Sync.connected) Sync.songUrl(id) else null }

    /** Songs whose stored copy would not play: streamed from home until a whole copy replaces it. */
    private val distrusted: MutableSet<String> = ConcurrentHashMap.newKeySet()
    fun distrust(id: String) { distrusted += id }
    fun trusted(id: String) = id !in distrusted
    fun local(id: String): File? = if (id in distrusted) null else localCopy(id)

    /** Whether the song can sound without home: a stored copy, or an entry that already plays from a file. */
    fun onPhone(item: MediaItem): Boolean = fromFile(item) || songId(item.localConfiguration?.uri)?.let(::local) != null

    /** The next song in play order (after the current one) that is on this phone, or null. */
    fun nextOnPhone(p: Player): Int? {
        val tl = p.currentTimeline
        if (tl.isEmpty || p.currentMediaItemIndex !in 0 until tl.windowCount) return null
        var i = tl.getNextWindowIndex(p.currentMediaItemIndex, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
        while (i != C.INDEX_UNSET) {
            if (onPhone(p.getMediaItemAt(i))) return i
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
        }
        return null
    }

    private val keeper = Executors.newSingleThreadExecutor { r -> Thread(r, "stream-keep").apply { isDaemon = true } }

    /** After a load finished: the song, if it is now whole in the cache, becomes a stored copy (off the main thread). */
    fun keepSoon(context: Context, id: String) { keeper.execute { runCatching { keep(context, id) } } }

    /** A song streamed whole becomes a stored copy, as if the mirror had fetched it; true when it is stored now. */
    internal fun keep(context: Context, id: String): Boolean {
        val t = StillMusicApp.instance.library.now.track(id) ?: return false
        if (t.preview || !Mirror.on) return false
        if (local(id) != null) { StreamCache.forget(context, id); return true }
        val len = StreamCache.whole(context, id)
        if (len <= 0 || (t.size > 0 && t.size != len)) return false
        val tmp = File(File(context.filesDir, "keep-tmp").apply { mkdirs() }, id)
        try {
            if (!StreamCache.copy(context, id, tmp) || tmp.length() != len) return false
            if (!Mirror.adopt(t.id, t.ext, tmp)) return false
        } finally {
            tmp.delete()
        }
        distrusted -= id
        StreamCache.forget(context, id)
        return true
    }
}

/**
 * Where the player reads a home song: the stored copy when there is one (never the network), else
 * home's stream at its current address through [StreamCache]. Every other address reads as usual.
 */
@OptIn(UnstableApi::class)
class HomeSource(private val context: Context, private val upstream: DataSource.Factory) : DataSource {
    class Factory(private val context: Context, private val upstream: DataSource.Factory = Streaming.http()) : DataSource.Factory {
        override fun createDataSource(): DataSource = HomeSource(context, upstream)
    }

    private val listeners = ArrayList<TransferListener>()
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) { listeners += transferListener }
    private fun take(s: DataSource): DataSource { listeners.forEach(s::addTransferListener); current = s; return s }

    override fun open(dataSpec: DataSpec): Long {
        val id = Streaming.songId(dataSpec.uri) ?: return take(upstream.createDataSource()).open(dataSpec)
        Streaming.local(id)?.let { file ->
            return take(FileDataSource()).open(dataSpec.buildUpon().setUri(Uri.fromFile(file)).build())
        }
        val at = Streaming.streamUrl(id)?.let(Uri::parse) ?: dataSpec.uri
        val s = StreamCache.source(context, upstream) ?: upstream.createDataSource()
        return take(s).open(dataSpec.buildUpon().setUri(at).setKey(id).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    override fun getUri(): Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { try { current?.close() } finally { current = null } }
}

/**
 * What the player streamed from home, kept on the phone by song (the cache dir, at most [LIMIT]):
 * a replay or a seek back reads it again instead of fetching it, and a song heard whole is moved
 * into the stored songs (Streaming.keep).
 */
@OptIn(UnstableApi::class)
object StreamCache {
    const val LIMIT = 512L shl 20
    private var cache: SimpleCache? = null

    @Synchronized fun of(context: Context): Cache? = cache ?: runCatching {
        SimpleCache(File(context.cacheDir, "streams"), LeastRecentlyUsedCacheEvictor(LIMIT), StandaloneDatabaseProvider(context))
    }.getOrNull()?.also { cache = it }

    /** Tests: lets go of the folder. */
    @Synchronized internal fun release() { runCatching { cache?.release() }; cache = null }

    /** Reads through the cache, writing what comes from home; a broken cache never stops the song. */
    fun source(context: Context, upstream: DataSource.Factory): DataSource? = of(context)?.let {
        CacheDataSource.Factory().setCache(it).setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
    }

    /**
     * The first [bytes] of a home song written into the cache ahead (the mood's skip path, QueuePicks.ready), so a
     * skip to it starts from here at once and the rest streams on as usual. Nothing when they are here already or
     * home is away. Off the main thread.
     */
    fun ready(context: Context, id: String, bytes: Long): Boolean {
        val c = of(context) ?: return false
        if (c.isCached(id, 0, bytes)) return true
        val url = Streaming.streamUrl(id) ?: return false
        val source = CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory(Streaming.http())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSource()
        androidx.media3.datasource.cache.CacheWriter(source, DataSpec.Builder().setUri(Uri.parse(url)).setKey(id).setPosition(0).setLength(bytes).build(), null, null).cache()
        return true
    }

    /** The song's length when every byte of it is here, else -1. */
    fun whole(context: Context, id: String): Long {
        val c = of(context) ?: return -1
        val len = ContentMetadata.getContentLength(c.getContentMetadata(id))
        return if (len > 0 && c.isCached(id, 0, len)) len else -1
    }

    /** Writes the whole song from the cache into [to] (never the network). */
    fun copy(context: Context, id: String, to: File): Boolean {
        val c = of(context) ?: return false
        val s = CacheDataSource(c, PlaceholderDataSource.INSTANCE)
        try {
            s.open(DataSpec.Builder().setUri(Uri.parse("still-cache://song/$id")).setKey(id).build())
            FileOutputStream(to).use { out ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(b, 0, b.size)
                    if (n == C.RESULT_END_OF_INPUT) break
                    out.write(b, 0, n)
                }
            }
            return true
        } catch (e: Exception) {
            return false
        } finally {
            runCatching { s.close() }
        }
    }

    fun forget(context: Context, id: String) { runCatching { of(context)?.removeResource(id) } }
}

/**
 * When to give up on a song that will not load: no byte for [silentMs], or still waiting after
 * [patienceMs] (a trickle that never fills the buffer). [check] is asked about once a second.
 */
class LoadWatch(private val silentMs: Long = Streaming.SILENT_MS, private val patienceMs: Long = Streaming.PATIENCE_MS) {
    private var since = -1L
    private var bytes = 0L
    private var byteAt = 0L

    fun reset() { since = -1L }

    /** True when it is time to give up; [waiting] is whether the song should sound and does not. */
    fun check(now: Long, waiting: Boolean, loaded: Long): Boolean {
        if (!waiting) { since = -1L; return false }
        if (since < 0) { since = now; bytes = loaded; byteAt = now; return false }
        if (loaded != bytes) { bytes = loaded; byteAt = now }
        return now - byteAt >= silentMs || now - since >= patienceMs
    }
}
