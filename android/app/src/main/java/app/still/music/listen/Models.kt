package app.still.music.listen

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The model files, kept in the app's own storage forever once here
 * (files/models, laid out like Hugging Face and the desktop's cache). They
 * come from home when it serves them (GET /api/models/<repo>/<file>),
 * otherwise straight from Hugging Face at a fixed revision. Every file is
 * checked against its size and SHA-256 before it counts; a cut download
 * resumes from its .part. Nothing is sent but the file request itself.
 */
object Models {
    class Item(val repo: String, val rev: String, val path: String, val size: Long, val sha256: String) {
        val local get() = "$repo/$path"
    }

    private const val CLAP = "Xenova/larger_clap_music_and_speech"
    private const val CLAP_REV = "e9fd5ac1dbf3280936a7fc3ec8a020453ff184db"
    private const val GEMMA = "onnx-community/embeddinggemma-2-ONNX"
    private const val GEMMA_REV = "daa72c51243991dfcaf9f9137d2c573d8f7790c0"

    const val CLAP_AUDIO = "$CLAP/onnx/audio_model_quantized.onnx"
    const val CLAP_TEXT = "$CLAP/onnx/text_model_quantized.onnx"
    const val CLAP_TOKENIZER = "$CLAP/tokenizer.json"
    const val GEMMA_AUDIO = "$GEMMA/onnx/audio_encoder_q4.onnx"
    const val GEMMA_TEXT = "$GEMMA/onnx/model_q4.onnx"
    const val GEMMA_TOKENIZER = "$GEMMA/tokenizer.json"

    /** What the desktop loads (CLAP q8, EmbeddingGemma 2 q4 text and audio, no vision). */
    val ALL = listOf(
        Item(CLAP, CLAP_REV, "tokenizer.json", 2108774, "dc239041d98de27ffc3975473a1a23e3db4c937b23c138c38bbc66588bd247e5"),
        Item(CLAP, CLAP_REV, "onnx/audio_model_quantized.onnx", 78155433, "021dd4fb962b4ed20cc3a6730b09e0ccf9f9c49931047032118a3b64828513a6"),
        Item(CLAP, CLAP_REV, "onnx/text_model_quantized.onnx", 126603262, "8f9f29c5f6adee917553d4b3a70729c731c0d18b88efca0ae67c1a1fc278f3b6"),
        Item(GEMMA, GEMMA_REV, "tokenizer.json", 32170510, "4d777ef5bdc1aa36227abdfb77c3e49e7b9c892d16e1b6bda41c393504828be4"),
        Item(GEMMA, GEMMA_REV, "onnx/audio_encoder_q4.onnx", 245543, "c4cce3370e72262280d00293cac038896050a03a8e9a27e10b061ca97510296e"),
        Item(GEMMA, GEMMA_REV, "onnx/audio_encoder_q4.onnx_data", 189075968, "ba9328e6341360974083085b44b2bba265003bda564740f7c4c23ed9928f17e2"),
        Item(GEMMA, GEMMA_REV, "onnx/model_q4.onnx", 490742, "f9eeba97acddf139b8ee2ddf04bc30dceafa88de93fadf74d7644e0d61a477a9"),
        Item(GEMMA, GEMMA_REV, "onnx/model_q4.onnx_data", 174028800, "c3975f2d1ab7a1878ae31a7d7a9b7804a827aff3800b60dfceafce21cac3df49"),
    )
    val TOTAL: Long = ALL.sumOf { it.size }

    /** A file counts once it is whole and checked; the check is remembered in a .ok beside it. */
    fun ready(dir: File, item: Item): Boolean {
        val f = File(dir, item.local)
        if (!f.isFile || f.length() != item.size) return false
        val ok = File(f.path + ".ok")
        return ok.isFile && ok.readText() == item.sha256
    }

    fun allReady(dir: File) = ALL.all { ready(dir, it) }

    /** Bytes here so far, whole files and parts. */
    fun have(dir: File): Long = ALL.sumOf { i ->
        val f = File(dir, i.local); val p = File(f.path + ".part")
        when { ready(dir, i) -> i.size; p.isFile -> p.length().coerceAtMost(i.size); else -> 0L }
    }

    fun sources(item: Item, home: String?): List<String> = listOfNotNull(
        home?.let { "$it/api/models/${item.repo}/${item.path}" },
        "https://huggingface.co/${item.repo}/resolve/${item.rev}/${item.path}",
    )

    /**
     * Gets what is missing, one file at a time. progress gets bytes here of
     * TOTAL. Returns true when every file is here and checked. Throws when
     * no source could give a file (the next try resumes).
     */
    fun fetch(dir: File, home: String?, token: String?, stop: () -> Boolean, progress: (Long) -> Unit): Boolean {
        var base = ALL.filter { ready(dir, it) }.sumOf { it.size }
        progress(have(dir))
        for (item in ALL) {
            if (stop()) return false
            if (ready(dir, item)) continue
            val f = File(dir, item.local)
            f.parentFile?.mkdirs()
            // A file already whole (copied in, or the check was interrupted) is only checked.
            if (!(f.isFile && f.length() == item.size)) {
                var last: Exception? = null
                var got = false
                for (src in sources(item, home)) {
                    try {
                        if (get(src, if (src.startsWith(home ?: "\u0000")) token else null, f, item.size, stop) { progress(base + it) }) { got = true; break }
                    } catch (e: Exception) {
                        if (stop()) return false
                        last = e
                    }
                }
                if (!got) throw (last ?: IOException("no source has ${item.path}"))
            }
            if (sha256(f) != item.sha256) { f.delete(); throw IOException("${item.path} did not match its hash") }
            File(f.path + ".ok").writeText(item.sha256)
            base += item.size
            progress(base)
        }
        return allReady(dir)
    }

    /** Downloads into file, resuming its .part; false when the source does not have it. */
    private fun get(url: String, token: String?, file: File, size: Long, stop: () -> Boolean, progress: (Long) -> Unit): Boolean {
        val part = File(file.path + ".part")
        var have = if (part.isFile) part.length() else 0L
        if (have > size) { part.delete(); have = 0 }
        if (have < size) {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 60000; instanceFollowRedirects = true
                token?.let { setRequestProperty("Authorization", "Bearer $it") }
                setRequestProperty("Accept-Encoding", "identity")
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                val code = c.responseCode
                if (code == 404 || code == 401 || code == 403) return false
                if (code == 416) { part.delete(); throw IOException("range") }
                if (code != 200 && code != 206) throw IOException("answered $code")
                if (code == 200) have = 0
                FileOutputStream(part, code == 206).use { out ->
                    c.inputStream.use { input ->
                        val buf = ByteArray(256 * 1024)
                        var n = 0L
                        while (true) {
                            if (stop()) throw IOException("stopped")
                            val r = input.read(buf)
                            if (r < 0) break
                            out.write(buf, 0, r)
                            have += r
                            if (++n % 16 == 0L) progress(have)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
        }
        if (part.length() != size) throw IOException("got ${part.length()} of $size bytes")
        file.delete()
        if (!part.renameTo(file)) throw IOException("could not keep ${file.name}")
        return true
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val b = ByteArray(1 shl 20); while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Frees the space (Settings: remove the models). */
    fun remove(dir: File) { dir.deleteRecursively() }
}
