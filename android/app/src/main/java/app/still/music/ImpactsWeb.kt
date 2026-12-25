package app.still.music

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The desktop's own kick finder (app/impacts.js, built into the app's assets under soundart/app by the
 * soundArtAssets task) runs in a hidden page, the way SoundArtWeb.kt runs its drawing: the phone finds a
 * song's kicks with the very code the computer uses, so the cover bounces to the same kicks on both.
 * The page decodes the song with Chromium's decodeAudioData at 22050 Hz (as app.js impactsHere does),
 * folds it to one channel and hands back its kick map and band levels (assets/impacts/map.js); it runs in WebView's own
 * renderer, never on the app's main thread, one song at a time.
 *
 * The page never reaches the network: every request is answered here, its own files from the assets and
 * the song's bytes from the phone's copy or home's stream (read here, on WebView's loading thread), and
 * anything else with nothing. The page is made on first use and let go after a quiet minute.
 */
object ImpactsWeb {
    /** Where a song's sound is read from. */
    sealed class Source {
        class Local(val file: File) : Source()
        class Stream(val url: String) : Source()
        class Preview(val id: String) : Source()
    }

    private const val HOST = "impacts.still"
    private const val BASE = "https://$HOST/"
    private const val IDLE_MS = 60_000L
    /** Fetching a song from home, decoding it and finding its kicks: a few seconds; a slow line gets this long. */
    private const val TIMEOUT_MS = 120_000L
    private const val LOAD_MS = 15_000L

    private val main = Handler(Looper.getMainLooper())
    private val ids = AtomicInteger()
    private val pending = HashMap<Int, CompletableDeferred<JSONObject?>>()
    private val sources = ConcurrentHashMap<Int, Source>()
    private var view: WebView? = null
    @Volatile private var loaded = CompletableDeferred<Boolean>()
    /** The page could not be made (no WebView, or its code did not load): no kicks this run. Robolectric's WebView runs no page. */
    @Volatile var broken = android.os.Build.FINGERPRINT == "robolectric"; private set

    /** The kick map of the song at [source] (map.js songMap), or null when it could not be found. */
    suspend fun find(source: Source): JSONObject? {
        if (broken) return null
        val id = ids.incrementAndGet()
        val done = CompletableDeferred<JSONObject?>()
        synchronized(pending) { pending[id] = done }
        sources[id] = source
        val page = CompletableDeferred<CompletableDeferred<Boolean>?>()
        main.post { page.complete(open()) }
        val up = withTimeoutOrNull(LOAD_MS) { page.await()?.await() }
        if (up == null) broken = true
        val got = if (up != true) null else withTimeoutOrNull(TIMEOUT_MS) {
            main.post { view?.evaluateJavascript("stillKicks($id)", null) ?: done.complete(null) }
            done.await()
        }
        synchronized(pending) { pending.remove(id) }
        sources.remove(id)
        main.post { idleSoon() }
        return got
    }

    /** The page, made now if it is not there (main thread). */
    @SuppressLint("SetJavaScriptEnabled")
    private fun open(): CompletableDeferred<Boolean>? {
        main.removeCallbacks(close)
        if (view != null) return loaded
        val w = runCatching { WebView(StillMusicApp.instance) }.getOrElse {
            android.util.Log.w("StillMusic", "kick page", it)
            broken = true
            return null
        }
        loaded = CompletableDeferred()
        w.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            safeBrowsingEnabled = false
            mediaPlaybackRequiresUserGesture = true
        }
        w.addJavascriptInterface(Bridge(), "StillKicks")
        w.webViewClient = Client()
        w.loadUrl(BASE + "host.html")
        view = w
        return loaded
    }

    private val close = Runnable {
        if (synchronized(pending) { pending.isNotEmpty() }) return@Runnable
        view?.destroy(); view = null
        loaded.complete(false)
    }
    private fun idleSoon() { main.removeCallbacks(close); main.postDelayed(close, IDLE_MS) }

    /** The page went away (out of memory on a long song, or the system let its process go): what waits gets nothing. */
    private fun gone() {
        view?.destroy(); view = null
        loaded.complete(false)
        synchronized(pending) { pending.values.forEach { it.complete(null) } }
    }

    private class Bridge {
        @JavascriptInterface fun ready() { loaded.complete(true) }
        @JavascriptInterface fun done(id: Int, json: String) {
            synchronized(pending) { pending[id] }?.complete(runCatching { JSONObject(json) }.getOrNull())
        }
        @JavascriptInterface fun failed(id: Int, error: String) {
            android.util.Log.w("StillMusic", "kicks: $error")
            synchronized(pending) { pending[id] }?.complete(null)
        }
    }

    private class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = answer(request.url.host, request.url.path.orEmpty())

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === ImpactsWeb.view) gone() else view.destroy()
            return true
        }
    }

    /** What the page asked for: its own files and the song it is finding; nothing else, never the network. */
    internal fun answer(host: String?, path: String): WebResourceResponse {
        if (host != HOST || ".." in path) return nothing()
        val text = when (path) {
            "/host.html" -> asset("impacts/host.html") to "text/html"
            "/host.js", "/map.js", "/levels.js" -> asset("impacts" + path) to "text/javascript"
            "/app/impacts.js" -> asset("soundart/app/impacts.js") to "text/javascript"
            else -> null
        }
        if (text != null) {
            val bytes = text.first ?: return nothing()
            return WebResourceResponse(text.second, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(bytes))
        }
        if (!path.startsWith("/song/")) return nothing()
        val src = path.removePrefix("/song/").toIntOrNull()?.let { sources[it] } ?: return nothing()
        val body = runCatching { read(src) }.getOrNull() ?: return nothing()
        return WebResourceResponse("application/octet-stream", null, 200, "OK", mapOf("Cache-Control" to "no-store"), body)
    }

    /** The song's bytes as they stream in (this runs on WebView's loading thread, never the main one). */
    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun read(src: Source): InputStream? = when (src) {
        is Source.Local -> FileInputStream(src.file)
        is Source.Preview -> DataSourceInputStream(
            PreviewSource.Factory(StillMusicApp.instance).createDataSource(),
            DataSpec(PreviewSource.uri(src.id)),
        )
        is Source.Stream -> {
            val c = (URL(src.url).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 30_000 }
            if (c.responseCode == 200) c.inputStream else { c.disconnect(); null }
        }
    }

    private fun asset(name: String): ByteArray? = runCatching { StillMusicApp.instance.assets.open(name).use { it.readBytes() } }.getOrNull()
    private fun nothing() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
