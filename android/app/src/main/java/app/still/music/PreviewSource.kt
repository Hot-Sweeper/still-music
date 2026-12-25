package app.still.music

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginError
import app.still.music.plugins.PluginHost
import org.json.JSONObject
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Where the player reads a preview (a found song only listened to) from:
 * "still-preview://song/<prefix>:<id>". Opened, it asks Sources where to go:
 * the home's preview cache over HTTP (which serves while it arrives), or a
 * plugin on this phone, whose file it reads while the plugin still writes it.
 * When the home cannot be reached it goes on to the phone at once. Every
 * other address goes to the player's usual sources.
 */
@OptIn(UnstableApi::class)
class PreviewSource(private val context: Context, private val usual: DataSource) : DataSource {
    /** [usual] reads every other address: files, and home songs offline first (Streaming.sources). */
    class Factory(private val context: Context, private val usual: DataSource.Factory = Streaming.sources(context)) : DataSource.Factory {
        override fun createDataSource(): DataSource = PreviewSource(context, usual.createDataSource())
    }

    companion object {
        const val SCHEME = "still-preview"
        fun uri(id: String): Uri = Uri.Builder().scheme(SCHEME).authority("song").appendPath(id).build()
    }

    private val listeners = ArrayList<TransferListener>()
    private var current: DataSource? = null
    private var phone: PhoneRead? = null
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        usual.addTransferListener(transferListener)
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        if (dataSpec.uri.scheme != SCHEME) { current = usual; return usual.open(dataSpec) }
        val id = dataSpec.uri.lastPathSegment ?: throw IOException("which song?")
        val x = Previews.song(id) ?: throw IOException("this song is not known here any more")
        val hops = Sources.streamHops(x)
        var failed: Exception? = null
        for ((i, hop) in hops.withIndex()) {
            try {
                when (hop) {
                    is Hop.AtHome -> {
                        val fast = i < hops.size - 1
                        val http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(if (fast) 3_000 else 8_000).setReadTimeoutMs(30_000).createDataSource()
                        listeners.forEach(http::addTransferListener)
                        val n = http.open(dataSpec.buildUpon().setUri(Uri.parse(Previews.streamUrl(id))).build())
                        Home.reached()
                        current = http
                        return n
                    }
                    is Hop.OnPhone -> {
                        val r = PhoneRead(context, PhoneStreams.of(hop.plugin, x), dataSpec)
                        phone = r
                        return r.open()
                    }
                }
            } catch (e: Exception) {
                failed = e
                if (hop is Hop.AtHome) Home.failed(e.cause ?: e)
            }
        }
        throw (failed as? IOException) ?: IOException(failed?.message ?: "nowhere to play this from", failed)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        phone?.read(buffer, offset, length) ?: current?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        try { current?.close() } finally {
            current = null
            phone?.close(); phone = null
        }
    }
}

/**
 * A preview a plugin on this phone fetches: its file, how big it will be and
 * whether it is complete. The plugin tells this with events while the stream
 * call runs ({ uri, size, done }) and with its answer; when it answered
 * before the file was complete, it is asked again while the player waits.
 */
internal object PhoneStreams {
    class Stream(val plugin: PhonePlugin, val song: WebSong) {
        @Volatile var uri: Uri? = null
        @Volatile var size = 0L
        @Volatile var done = false
        @Volatile var failed: String? = null
        @Volatile var running = false
        @Volatile var askedAt = 0L
        val ready = CountDownLatch(1)

        fun take(o: JSONObject) {
            o.optString("uri").ifBlank { o.optString("file") }.ifBlank { null }?.let { uri = Uri.parse(it) }
            if (o.optLong("size") > 0) size = o.optLong("size")
            if (o.optBoolean("done")) done = true
            if (o.optBoolean("failed")) { failed = "${plugin.name} could not fetch this song"; done = true }
            if (uri != null || failed != null) ready.countDown()
        }
    }

    private val streams = object : LinkedHashMap<String, Stream>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Stream>?) = size > 24
    }
    /** Calls that may stay open until a whole song is here: their own threads, never the app's small pool. */
    private val calls = Executors.newCachedThreadPool { r -> Thread(r, "plugin-stream").apply { isDaemon = true } }

    fun of(p: PhonePlugin, x: WebSong): Stream = synchronized(streams) {
        val key = p.pkg + "|" + x.id
        streams[key]?.takeIf { it.failed == null } ?: Stream(p, x).also { streams[key] = it; ask(it) }
    }

    /** One stream call; its events and its answer fill in the stream. */
    fun ask(s: Stream) {
        if (s.running) return
        s.running = true
        s.askedAt = System.currentTimeMillis()
        calls.execute {
            try {
                val text = PluginHost.call(s.plugin, "stream", JSONObject().put("id", s.song.id), timeoutMs = 20 * 60_000L) { e -> s.take(e) }
                runCatching { JSONObject(text) }.getOrNull()?.let(s::take) ?: run { s.failed = "${s.plugin.name} gave no file"; s.ready.countDown() }
            } catch (e: Exception) {
                if (s.uri == null || !s.done) { s.failed = e.message ?: "${s.plugin.name} stopped"; s.ready.countDown() }
            } finally { s.running = false }
        }
    }
}

/** Reads a stream's file from where the player wants, waiting at its end while the plugin still writes it. */
@OptIn(UnstableApi::class)
internal class PhoneRead(private val context: Context, private val s: PhoneStreams.Stream, private val spec: DataSpec) {
    private var fd: ParcelFileDescriptor? = null
    private var input: FileInputStream? = null
    private var seekable = false
    private var pos = 0L
    private var left = C.LENGTH_UNSET.toLong()

    fun open(): Long {
        if (!s.ready.await(150, TimeUnit.SECONDS)) throw PluginError("${s.plugin.name} took too long")
        s.failed?.let { throw PluginError(it) }
        val uri = s.uri ?: throw PluginError("${s.plugin.name} gave no file")
        if (uri.scheme != "content" || context.packageManager.resolveContentProvider(uri.authority ?: "", 0)?.packageName != s.plugin.pkg)
            throw PluginError("${s.plugin.name} pointed at another app's files")
        val f = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("nothing there")
        fd = f
        input = FileInputStream(f.fileDescriptor)
        seekable = runCatching { android.system.OsConstants.S_ISREG(android.system.Os.fstat(f.fileDescriptor).st_mode) }.getOrDefault(false)
        pos = spec.position
        if (!seekable) skip(spec.position)
        left = when {
            spec.length != C.LENGTH_UNSET.toLong() -> spec.length
            s.done && s.size > 0 -> (s.size - pos).coerceAtLeast(0)
            else -> C.LENGTH_UNSET.toLong()
        }
        return left
    }

    private fun skip(n: Long) {
        var todo = n
        val buf = ByteArray(64 * 1024)
        while (todo > 0) {
            val r = read(buf, 0, minOf(buf.size.toLong(), todo).toInt())
            if (r == C.RESULT_END_OF_INPUT) throw IOException("the song is shorter")
            todo -= r
        }
        pos = n
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val want = if (left > 0) minOf(length.toLong(), left).toInt() else length
        var idle = 0
        while (true) {
            val n = if (seekable) input!!.channel.read(ByteBuffer.wrap(buffer, offset, want), pos) else input!!.read(buffer, offset, want)
            if (n > 0) {
                pos += n
                if (left > 0) left -= n
                return n
            }
            if (!seekable && n < 0) return C.RESULT_END_OF_INPUT
            s.failed?.let { throw PluginError(it) }
            // At the end of what is there: done means done, else wait for more (a minute without any is the end).
            val have = if (seekable) runCatching { input!!.channel.size() }.getOrDefault(0L) else 0L
            if (s.done && (!seekable || pos >= have || (s.size in 1..pos))) return C.RESULT_END_OF_INPUT
            if (!s.running && System.currentTimeMillis() - s.askedAt > 1000) PhoneStreams.ask(s)
            if (++idle > 600) return C.RESULT_END_OF_INPUT
            try { Thread.sleep(100) } catch (e: InterruptedException) { throw java.io.InterruptedIOException() }
        }
    }

    fun close() {
        runCatching { input?.close() }
        runCatching { fd?.close() }
        input = null; fd = null
    }
}
