package app.still.music

import app.still.kit.*
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress

/** A real chunked HTTP stream, with Node in place of Robolectric's JS-free WebView. */
internal fun withSongStream(checks: (List<String>) -> Unit) {
    val script = listOf(File("../tools/impacts-fixtures.mjs"), File("tools/impacts-fixtures.mjs")).first { it.exists() }
    fun fixture(mode: String, data: ByteArray? = null): ByteArray {
        val process = ProcessBuilder("node", script.path, mode).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        process.outputStream.use { if (data != null) it.write(data) }
        val result = process.inputStream.use { it.readBytes() }
        check(process.waitFor() == 0)
        return result
    }
    val bytes = fixture("--preview-wav")
    val requests = java.util.Collections.synchronizedList(ArrayList<String>())
    val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    home.createContext("/") { exchange ->
        requests += exchange.requestURI.toString()
        exchange.responseHeaders.add("Content-Type", "audio/wav")
        exchange.sendResponseHeaders(200, 0) // length unknown while the plugin streams
        exchange.responseBody.use { it.write(bytes) }
    }
    home.start()
    val mode = Sources.from
    val finder = Kicks.finder
    try {
        Home.reached()
        Sources.use(MusicFrom.Home)
        Sync.pretend("Preview", 0, "http://127.0.0.1:${home.address.port}", "test+key")
        // Robolectric has no JS engine. Feed the page's actual songMap
        // the PCM read by Android from the authenticated stream.
        Kicks.finder = { src ->
            runCatching {
                val wav = ImpactsWeb.read(src)!!.use { it.readBytes() }
                JSONObject(fixture("--preview-map", wav).decodeToString())
            }.onFailure { it.printStackTrace() }.getOrThrow()
        }
        checks(requests)
    } finally {
        Kicks.finder = finder
        home.stop(0)
        Sources.use(mode)
        Sync.pretend("Ares", 1284)
    }
}
