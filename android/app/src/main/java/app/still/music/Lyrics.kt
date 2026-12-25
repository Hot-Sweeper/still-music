package app.still.music

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lyrics as the song file carries them; timed lines when they come as LRC ([mm:ss.xx] text). */
data class Lyrics(val text: String, val timed: List<Pair<Long, String>>?) {
    companion object {
        private val stamp = Regex("^\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]\\s?(.*)$")
        fun of(text: String): Lyrics {
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').trim().lines()
            val timed = lines.mapNotNull { l ->
                stamp.find(l.trim())?.destructured?.let { (m, s, f, rest) ->
                    val frac = f.padEnd(3, '0').take(3).toLongOrNull() ?: 0
                    (m.toLong() * 60_000 + s.toLong() * 1000 + frac) to rest
                }
            }
            return if (timed.size >= 3 && timed.size >= lines.count { it.isNotBlank() } / 2) Lyrics(timed.joinToString("\n") { it.second }, timed)
            else Lyrics(lines.joinToString("\n"), null)
        }
    }
}

/**
 * Reads the LYRICS tag the home writes into saved songs (server/web.mjs):
 * Vorbis comments in Ogg Opus and FLAC, USLT in MP3, ©lyr in M4A. From the
 * stored copy when the song is on the phone, else from the start of the
 * file at home (tags come first in all of these).
 */
object LyricsReader {
    private val cache = HashMap<String, Lyrics?>()
    private const val HEAD = 2 * 1024 * 1024

    fun cached(id: String): Lyrics? = synchronized(cache) { cache[id] }
    internal fun put(id: String, l: Lyrics?) = synchronized(cache) { cache[id] = l }
    fun known(id: String) = synchronized(cache) { cache.containsKey(id) }

    /** Blocking; call off the main thread. */
    fun read(t: Track): Lyrics? {
        synchronized(cache) { if (cache.containsKey(t.id)) return cache[t.id] }
        // A song only listened to: its words from the source that found it (the home or a plugin on this phone).
        if (t.preview) {
            val text = Previews.song(t.id)?.let { x -> runCatching { Sources.lyrics(x) }.getOrNull() }
            return text?.let(Lyrics::of)?.also { l -> synchronized(cache) { cache[t.id] = l } }
        }
        val bytes = runCatching {
            Mirror.localFile(t.id, t.ext)?.let { head(it) } ?: if (Sync.connected) fetchHead(Sync.songUrl(t.id)) else null
        }.getOrNull()
        val text = bytes?.let { runCatching { parse(it) }.getOrNull() }?.takeIf { it.isNotBlank() }
        val l = text?.let(Lyrics::of)
        if (bytes != null) synchronized(cache) { cache[t.id] = l }
        return l
    }

    private fun head(f: File): ByteArray = RandomAccessFile(f, "r").use { r ->
        val n = minOf(r.length(), HEAD.toLong()).toInt()
        ByteArray(n).also { r.readFully(it) }
    }

    private fun fetchHead(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 20000
        c.setRequestProperty("Range", "bytes=0-${HEAD - 1}")
        c.setRequestProperty("Accept-Encoding", "identity")
        try {
            if (c.responseCode != 200 && c.responseCode != 206) return null
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (out.size() < HEAD) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            }
            return out.toByteArray()
        } finally { c.disconnect() }
    }

    fun parse(b: ByteArray): String? = when {
        b.startsWith("OggS") -> ogg(b)
        b.startsWith("fLaC") -> flac(b)
        b.startsWith("ID3") -> id3(b)
        b.size > 8 && String(b, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> mp4(b, 0, b.size)
        else -> null
    }

    private fun ByteArray.startsWith(s: String) = size >= s.length && String(this, 0, s.length, Charsets.ISO_8859_1) == s

    private val KEYS = setOf("LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "LYRICS-ENG")

    /** A Vorbis comment block: vendor, then KEY=value pairs. */
    private fun comments(b: ByteArray, start: Int): String? {
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var p = start
        val vendor = buf.getInt(p); p += 4 + vendor
        val n = buf.getInt(p); p += 4
        repeat(n) {
            if (p + 4 > b.size) return null
            val len = buf.getInt(p); p += 4
            if (len < 0 || p + len > b.size) return null
            val c = String(b, p, len, Charsets.UTF_8); p += len
            val eq = c.indexOf('=')
            if (eq > 0 && c.substring(0, eq).uppercase() in KEYS) return c.substring(eq + 1)
        }
        return null
    }

    /** Ogg: the second packet holds the comments (OpusTags, or Vorbis' type 3 header). */
    private fun ogg(b: ByteArray): String? {
        var p = 0
        var packets = 0
        val packet = java.io.ByteArrayOutputStream()
        while (p + 27 <= b.size && String(b, p, 4, Charsets.ISO_8859_1) == "OggS") {
            val segs = b[p + 26].toInt() and 0xff
            var data = p + 27 + segs
            for (i in 0 until segs) {
                val len = b[p + 27 + i].toInt() and 0xff
                if (data + len > b.size) return null
                if (packets == 1) packet.write(b, data, len)
                data += len
                if (len < 255) {
                    packets++
                    if (packets == 2) {
                        val c = packet.toByteArray()
                        return when {
                            c.startsWith("OpusTags") -> comments(c, 8)
                            c.size > 7 && c[0].toInt() == 3 && String(c, 1, 6, Charsets.ISO_8859_1) == "vorbis" -> comments(c, 7)
                            else -> null
                        }
                    }
                }
            }
            p = data
        }
        return null
    }

    private fun flac(b: ByteArray): String? {
        var p = 4
        while (p + 4 <= b.size) {
            val h = b[p].toInt() and 0xff
            val len = ((b[p + 1].toInt() and 0xff) shl 16) or ((b[p + 2].toInt() and 0xff) shl 8) or (b[p + 3].toInt() and 0xff)
            if ((h and 0x7f) == 4 && p + 4 + len <= b.size) return comments(b, p + 4)
            if (h and 0x80 != 0) break
            p += 4 + len
        }
        return null
    }

    private fun id3(b: ByteArray): String? {
        val major = b[3].toInt()
        val size = syncsafe(b, 6)
        var p = 10
        val end = minOf(b.size, 10 + size)
        while (p + 10 <= end) {
            val id = String(b, p, 4, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break
            val len = if (major >= 4) syncsafe(b, p + 4) else ByteBuffer.wrap(b, p + 4, 4).int
            val body = p + 10
            if (len <= 0 || body + len > end) break
            if (id == "USLT" || id == "TXXX") {
                val enc = b[body].toInt()
                val cs = when (enc) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
                val wide = enc == 1 || enc == 2
                var q = body + 1 + if (id == "USLT") 3 else 0
                val descStart = q
                // The description ends at a zero (two in UTF-16).
                while (q < body + len) { if (wide) { if (q + 1 < body + len && b[q].toInt() == 0 && b[q + 1].toInt() == 0) break; q += 2 } else { if (b[q].toInt() == 0) break; q++ } }
                val desc = String(b, descStart, q - descStart, cs)
                q += if (wide) 2 else 1
                val text = if (q < body + len) String(b, q, body + len - q, cs).trimEnd('\u0000') else ""
                if (id == "USLT" || desc.uppercase() in KEYS) return text
            }
            p = body + len
        }
        return null
    }

    private fun syncsafe(b: ByteArray, p: Int) = ((b[p].toInt() and 0x7f) shl 21) or ((b[p + 1].toInt() and 0x7f) shl 14) or ((b[p + 2].toInt() and 0x7f) shl 7) or (b[p + 3].toInt() and 0x7f)

    /** MP4 atoms: moov > udta > meta > ilst > ©lyr > data. */
    private fun mp4(b: ByteArray, from: Int, to: Int): String? {
        var p = from
        while (p + 8 <= to) {
            var len = ByteBuffer.wrap(b, p, 4).int.toLong()
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            var head = 8
            if (len == 1L && p + 16 <= to) { len = ByteBuffer.wrap(b, p + 8, 8).long; head = 16 }
            if (len == 0L) len = (to - p).toLong()
            if (len < head || p + len > to) return null
            val end = (p + len).toInt()
            when (type) {
                "moov", "udta", "ilst" -> mp4(b, p + head, end)?.let { return it }
                "meta" -> mp4(b, p + head + 4, end)?.let { return it }
                "©lyr" -> {
                    val d = p + head
                    if (d + 16 <= end && String(b, d + 4, 4, Charsets.ISO_8859_1) == "data") return String(b, d + 16, end - d - 16, Charsets.UTF_8)
                }
            }
            p = end
        }
        return null
    }
}
