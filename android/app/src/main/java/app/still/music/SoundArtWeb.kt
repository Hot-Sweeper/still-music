package app.still.music

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * The desktop's own cover drawing (app/soundart.js and app/art, built into the app's assets
 * under soundart/app by the soundArtAssets task) run in a hidden page, so the phone draws a song
 * exactly as the computer does: the same code, the same choices, the same canvas (Chromium on
 * both). One engine, never two that drift apart (SoundArt.kt, a port of an older drawing, had:
 * the phone drew orange cubes where the computer drew a purple wire mesh).
 *
 * The page never reaches the network: every request is answered here, the drawing files from
 * the assets, a neighbour's cover (for the colours, app/soundart-near.js) through [cover], and
 * anything else with nothing. The page is made on first use and let go after a quiet minute.
 */
object SoundArtWeb {
    /** A drawing: the picture (WEBP), its family, and the colours found from the neighbours' covers (null when none were read). */
    class Drawn(val webp: ByteArray, val style: String, val inspire: JSONArray?, val inspired: Boolean)

    /** A neighbour's cover, as home's 128 px copy (ArtCovers sets it); null when it cannot be read now. */
    @Volatile var cover: (String) -> ByteArray? = { null }

    private const val HOST = "soundart.still"
    private const val BASE = "https://$HOST/"
    private const val IDLE_MS = 60_000L
    private const val TIMEOUT_MS = 30_000L
    private const val LOAD_MS = 15_000L

    private val main = Handler(Looper.getMainLooper())
    private val ids = AtomicInteger()
    private val pending = HashMap<Int, CompletableDeferred<Drawn?>>()
    private var view: WebView? = null
    @Volatile private var loaded = CompletableDeferred<Boolean>()
    /**
     * The page could not be made at all (no WebView on this phone): drawn the old way from then on.
     * Tests on the computer (Robolectric) have a WebView that never runs a page: the same from the start.
     */
    @Volatile var broken = android.os.Build.FINGERPRINT == "robolectric"; private set

    /** Draws [song] (app.js songArt: id, clap, eg packed, loud, peaks, bpm, feel; plus inspireFrom) at [size] px; null when the page could not. */
    suspend fun draw(input: JSONObject, size: Int): Drawn? {
        if (broken) return null
        val id = ids.incrementAndGet()
        val done = CompletableDeferred<Drawn?>()
        synchronized(pending) { pending[id] = done }
        val page = CompletableDeferred<CompletableDeferred<Boolean>?>()
        main.post { page.complete(open()) }
        // A page that never says it is ready (its code did not load) is not asked again this run.
        val up = withTimeoutOrNull(LOAD_MS) { page.await()?.await() }
        if (up == null) broken = true
        val got = if (up != true) null else withTimeoutOrNull(TIMEOUT_MS) {
            val json = JSONObject.quote(input.toString())
            main.post { view?.evaluateJavascript("stillDraw($id, $json, $size)", null) ?: done.complete(null) }
            done.await()
        }
        synchronized(pending) { pending.remove(id) }
        main.post { idleSoon() }
        return got
    }

    /** The page, made now if it is not there (main thread). */
    @SuppressLint("SetJavaScriptEnabled")
    private fun open(): CompletableDeferred<Boolean>? {
        main.removeCallbacks(close)
        if (view != null) return loaded
        val w = runCatching { WebView(StillMusicApp.instance) }.getOrElse {
            android.util.Log.w("StillMusic", "sound art page", it)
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
        w.addJavascriptInterface(Bridge(), "StillArt")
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

    /** The page went away (the system let its process go): what waits gets nothing, the next drawing makes it again. */
    private fun gone() {
        view?.destroy(); view = null
        loaded.complete(false)
        synchronized(pending) { pending.values.forEach { it.complete(null) } }
    }

    private class Bridge {
        @JavascriptInterface fun ready() { loaded.complete(true) }
        @JavascriptInterface fun done(id: Int, webp: String, meta: String) {
            val d = synchronized(pending) { pending[id] } ?: return
            d.complete(runCatching {
                val m = JSONObject(meta)
                Drawn(Base64.decode(webp, Base64.DEFAULT), m.optString("style"), m.optJSONArray("inspire"), m.optBoolean("inspired"))
            }.getOrNull())
        }
        @JavascriptInterface fun failed(id: Int, error: String) {
            android.util.Log.w("StillMusic", "sound art: $error")
            synchronized(pending) { pending[id] }?.complete(null)
        }
    }

    private class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = answer(request.url.host, request.url.path.orEmpty())

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === SoundArtWeb.view) gone() else view.destroy()
            return true
        }
    }

    /** What the page asked for: only this page's own files and the neighbours' covers; nothing else, never the network. */
    internal fun answer(host: String?, path: String): WebResourceResponse {
        if (host != HOST || ".." in path) return nothing()
        val bytes: ByteArray?
        val type: String
        when {
            path.startsWith("/cover/") -> { bytes = runCatching { cover(path.removePrefix("/cover/")) }.getOrNull(); type = "image/jpeg" }
            path == "/host.html" -> { bytes = asset("soundart/host.html"); type = "text/html" }
            path == "/host.js" || (path.startsWith("/app/") && path.endsWith(".js")) -> { bytes = asset("soundart" + path); type = "text/javascript" }
            else -> return nothing()
        }
        bytes ?: return nothing()
        return WebResourceResponse(type, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(bytes))
    }

    private fun asset(name: String): ByteArray? = runCatching { StillMusicApp.instance.assets.open(name).use { it.readBytes() } }.getOrNull()
    private fun nothing() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
