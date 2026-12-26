package app.still.music

import app.still.kit.*
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A home answered: where, its name and how many songs it keeps. */
data class HomeFound(val base: String, val name: String, val songs: Int)

/** Home said no (status) or could not be reached (status 0). */
class HomeError(val status: Int, message: String) : IOException(message)

/**
 * Still Music home over the tailnet (server/home.mjs). Requests are plain
 * native HTTP: no browser Origin, so pairing works, as on the computer.
 * Moved here from the 0.2 bridge (Bridge.kt) unchanged in behaviour.
 */
object Home {
    private fun open(url: String, timeout: Int) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeout
        readTimeout = timeout.coerceAtLeast(30000)
        instanceFollowRedirects = true
    }

    fun hello(base: String): HomeFound? = reach(base) ?: fullName(base)?.let(::reach)

    /**
     * "ares" typed on the phone: the home's certificate is for its full
     * tailnet name (ares.<tailnet>.ts.net), so a short name fails the TLS
     * check. Its certificate names the full name; only that is read here,
     * nothing is sent, and the real request then checks it as usual.
     */
    private fun fullName(base: String): String? = runCatching {
        val u = URL(base)
        if (u.protocol != "https" || u.host.contains('.')) return null
        val port = if (u.port > 0) u.port else 443
        val trustAny = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers() = arrayOf<java.security.cert.X509Certificate>()
        }
        val tls = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAny), null) }
        (tls.socketFactory.createSocket() as javax.net.ssl.SSLSocket).use { socket ->
            socket.connect(java.net.InetSocketAddress(u.host, port), 4000)
            socket.soTimeout = 4000
            socket.startHandshake()
            val cert = socket.session.peerCertificates.firstOrNull() as? java.security.cert.X509Certificate ?: return null
            val name = tailnetName(u.host, cert.subjectAlternativeNames?.mapNotNull { if (it[0] == 2) it[1] as? String else null }.orEmpty()) ?: return null
            "https://$name:$port"
        }
    }.getOrNull()

    /**
     * The full name a short one stands for, from a certificate nobody checked yet: only a Tailscale name
     * (`ares.<tailnet>.ts.net`). Anyone on the network could answer "ares" with a certificate for
     * ares.their-domain.com, a name they can get a real certificate for, and the phone would pair with them.
     */
    internal fun tailnetName(host: String, names: List<String>): String? {
        val short = host.lowercase()
        return names.map { it.lowercase().trimEnd('.') }.firstOrNull { it.startsWith("$short.") && it.endsWith(".ts.net") && it.count { c -> c == '.' } == 3 }
    }

    private fun reach(base: String): HomeFound? = runCatching {
        val c = open("$base/api/hello", 4000)
        c.readTimeout = 4000
        try {
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            if (j.optString("app") != "still-music-home") return null
            HomeFound(base, j.optString("name"), j.optInt("songs"))
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    private val JOIN = Regex("""https://((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+ts\.net)(?::([1-9][0-9]{0,4}))?""")

    /**
     * The address in a code the computer shows (stillmusic://join?home=), or null. Any page can open such a link, so
     * only a Tailscale name over https counts, bare: no user, no path, nothing after it.
     */
    fun joinAddress(home: String?): String? {
        val m = JOIN.matchEntire(home?.takeIf { it.length < 300 }?.lowercase(java.util.Locale.ROOT) ?: return null) ?: return null
        val port = m.groupValues[2].ifEmpty { "443" }.toInt()
        if (port > 65535) return null
        return "https://${m.groupValues[1]}" + if (port == 443) "" else ":$port"
    }

    /** Who answers at [base]: like [hello], but a no says why (HomeError: 403 another login, 0 out of reach). */
    fun knock(base: String): HomeFound {
        val j = request(base, "/api/hello", null, timeout = 8000, read = 8000, quiet = true) as? JSONObject
        if (j?.optString("app") != "still-music-home") throw HomeError(0, "no home there")
        return HomeFound(base, j.optString("name"), j.optInt("songs"))
    }

    /** An address as typed: "ares", "ares.tail….ts.net", with or without port (app/home.js bases). */
    fun bases(text: String): List<String> {
        val t = text.trim().trimEnd('/')
        if (t.startsWith("http://") || t.startsWith("https://")) return listOf(t)
        val host = if (t.contains(':')) t else "$t:4747"
        return listOf("https://$host", "http://$host")
    }

    fun findAt(text: String): HomeFound? = bases(text).firstNotNullOfOrNull { hello(it) }

    /** On the phone there is no `tailscale status`: the homes used before, then the one this build came from. */
    fun find(remembered: List<String>): List<HomeFound> {
        val names = mutableSetOf<String>()
        return (remembered + BuildConfig.HOME).filter { it.isNotBlank() }.distinct()
            .mapNotNull { hello(it) }.filter { names.add(it.name) }
    }

    fun pair(found: HomeFound): String {
        val r = request(found.base, "/api/pair", null, "POST", JSONObject().put("device", Build.MODEL ?: "Android")) as JSONObject
        return r.optString("token").ifBlank { throw HomeError(500, "no token") }
    }

    /** Until when home is taken as away: the last try could not reach it. Covers and search do not wait on it meanwhile. */
    @Volatile private var awayUntil = 0L
    fun away(): Boolean = android.os.SystemClock.elapsedRealtime() < awayUntil
    /** A connection that could not be made (not a slow answer): home is away for the next 30 s. */
    fun failed(e: Throwable) {
        val unreachable = e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.NoRouteToHostException ||
            (e is java.net.SocketTimeoutException && e.message.orEmpty().contains("connect", ignoreCase = true))
        if (unreachable) awayUntil = android.os.SystemClock.elapsedRealtime() + 30_000
    }
    fun reached() { awayUntil = 0L }

    /** Tests answer home's routes here, with no network: (route, method, body) to the answer, or a HomeError thrown. */
    @Volatile internal var hook: ((String, String, Any?) -> Any)? = null

    /** JSON in, JSON out; throws HomeError with the status (0 when unreachable). */
    /** [quiet]: a call on the way out (Disconnect) whose failure says nothing about whether home is away. */
    fun request(base: String, route: String, token: String?, method: String = "GET", body: Any? = null, timeout: Int = 15000, read: Int = 120000, quiet: Boolean = false): Any {
        hook?.let { return it(route, method, body) }
        val c = try { open("$base$route", timeout) } catch (e: Exception) { throw HomeError(0, e.message ?: "away") }
        c.readTimeout = read
        try {
            c.requestMethod = method
            token?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                val bytes = body.toString().toByteArray()
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val status = try { c.responseCode } catch (e: Exception) { if (!quiet) failed(e); throw HomeError(0, e.message ?: "away") }
            if (!quiet) reached()
            val text = (if (status >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status >= 400) throw HomeError(status, text.take(200).ifBlank { "home said $status" })
            return runCatching { org.json.JSONTokener(text).nextValue() }.getOrNull()?.takeIf { it is JSONObject || it is JSONArray } ?: JSONObject()
        } catch (e: HomeError) {
            throw e
        } catch (e: Exception) {
            if (!quiet) failed(e)
            throw HomeError(0, e.message ?: "away")
        } finally {
            c.disconnect()
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
