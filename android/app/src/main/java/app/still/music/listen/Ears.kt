package app.still.music.listen

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.sqrt

/**
 * The phone's own ears: the desktop's two models (desktop/embed-worker.mjs),
 * the same ONNX files run by ONNX Runtime, fed by the same preprocessing
 * (Features.kt, Tokenizers.kt). Vectors land in the same space as the
 * computer's, so songs heard anywhere compare with each other.
 *  - CLAP: audio windows averaged into one 512 vector, and text.
 *  - EmbeddingGemma 2: a 30 s clip or text into one 768 vector.
 * Each model loads on first use and stays until close(); one call at a time.
 */
class Ears(private val dir: File, private val threads: Int = 2) : Closeable {
    private val env = OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
    private var clapAudio: OrtSession? = null
    private var clapText: OrtSession? = null
    private var gemmaAudio: OrtSession? = null
    private var gemmaText: OrtSession? = null
    private var clapTok: ClapTokenizer? = null
    private var gemmaTok: GemmaTokenizer? = null

    private fun open(path: String): OrtSession {
        val o = OrtSession.SessionOptions()
        o.setIntraOpNumThreads(threads)
        o.setInterOpNumThreads(1)
        return env.createSession(File(dir, path).path, o)
    }
    private fun clapAudio() = clapAudio ?: open(Models.CLAP_AUDIO).also { clapAudio = it }
    private fun clapText() = clapText ?: open(Models.CLAP_TEXT).also { clapText = it }
    private fun gemmaAudio() = gemmaAudio ?: open(Models.GEMMA_AUDIO).also { gemmaAudio = it }
    private fun gemmaText() = gemmaText ?: open(Models.GEMMA_TEXT).also { gemmaText = it }
    private fun clapTok() = clapTok ?: ClapTokenizer(TokenizerFile.read(File(dir, Models.CLAP_TOKENIZER))).also { clapTok = it }
    private fun gemmaTok() = gemmaTok ?: GemmaTokenizer(TokenizerFile.read(File(dir, Models.GEMMA_TOKENIZER))).also { gemmaTok = it }

    /** CLAP on 48 kHz windows: each window's vector, normalized, summed, normalized. */
    fun clap(windows: List<FloatArray>): FloatArray {
        val sum = FloatArray(512)
        for (w in windows) {
            val (features, frames) = ClapFeatures.of(w)
            val v = OnnxTensor.createTensor(env, FloatBuffer.wrap(features), longArrayOf(1, 1, frames.toLong(), 64)).use { x ->
                clapAudio().run(mapOf("input_features" to x)).use { r -> floats(r, "audio_embeds") }
            }
            val n = normalize(v)
            for (i in sum.indices) sum[i] += n[i]
        }
        return normalize(sum)
    }

    /** CLAP on words, padded as one batch like the desktop's. */
    fun clapText(texts: List<String>): List<FloatArray> {
        val t = clapTok().encode(texts)
        val out = tensor(t.ids).use { ids -> clapText().run(mapOf("input_ids" to ids)).use { r -> floats(r, "text_embeds") } }
        return rows(out, texts.size)
    }

    /** EmbeddingGemma 2 on words; queries get the search prefix, documents none. */
    fun gemma(texts: List<String>, query: Boolean): List<FloatArray> {
        val t = gemmaTok().encode(texts.map { (if (query) QUERY else "") + it })
        val out = run(t.ids, t.mask, null)
        return rows(out, texts.size)
    }

    /** EmbeddingGemma 2 hearing one clip of 16 kHz mono, no prefix: the same space as words. */
    fun gemmaAudio(pcm: FloatArray): FloatArray {
        val f = GemmaFeatures.of(pcm)
        val n = f.tokens
        val audio = OnnxTensor.createTensor(env, FloatBuffer.wrap(f.features), longArrayOf(1, f.frames.toLong(), 128)).use { x ->
            OnnxTensor.createTensor(env, arrayOf(f.mask)).use { m ->
                gemmaAudio().run(mapOf("input_features" to x, "input_features_mask" to m)).use { r -> floats(r, "audio_features") }
            }
        }
        require(audio.size == n * 512) { "audio tokens ${audio.size / 512}, expected $n" }
        val tok = gemmaTok()
        // "<|audio|>" expanded to its soft tokens: <bos> <|audio> <|audio|> x n <audio|> <eos>.
        val ids = ArrayList<Long>()
        ids += tok.bos.toLong(); ids += tok.id("<|audio>").toLong()
        val a = tok.id("<|audio|>").toLong(); repeat(n) { ids += a }
        ids += tok.id("<audio|>").toLong(); ids += tok.eos.toLong()
        val row = ids.toLongArray()
        return normalize(run(arrayOf(row), arrayOf(LongArray(row.size) { 1 }), audio))
    }

    private fun run(ids: Array<LongArray>, mask: Array<LongArray>, audio: FloatArray?): FloatArray {
        val none = { OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(0, 512)) }
        return tensor(ids).use { i ->
            tensor(mask).use { m ->
                none().use { img ->
                    none().use { vid ->
                        (audio?.let { OnnxTensor.createTensor(env, FloatBuffer.wrap(it), longArrayOf((it.size / 512).toLong(), 512)) } ?: none()).use { au ->
                            gemmaText().run(mapOf("input_ids" to i, "attention_mask" to m, "image_features" to img, "video_features" to vid, "audio_features" to au))
                                .use { r -> floats(r, "sentence_embedding") }
                        }
                    }
                }
            }
        }
    }

    private fun tensor(rows: Array<LongArray>): OnnxTensor {
        val cols = rows.firstOrNull()?.size ?: 0
        val b = LongBuffer.allocate(rows.size * cols)
        rows.forEach { b.put(it) }
        b.rewind()
        return OnnxTensor.createTensor(env, b, longArrayOf(rows.size.toLong(), cols.toLong()))
    }

    private fun floats(r: OrtSession.Result, name: String): FloatArray {
        val t = r.get(name).get() as OnnxTensor
        val b = t.floatBuffer
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    private fun rows(flat: FloatArray, n: Int): List<FloatArray> {
        val d = flat.size / n
        return List(n) { normalize(flat.copyOfRange(it * d, (it + 1) * d)) }
    }

    /** Lets go of the text models only (searching keeps them; listening needs the audio side). */
    fun closeAudio() { clapAudio?.close(); clapAudio = null; gemmaAudio?.close(); gemmaAudio = null }

    override fun close() {
        listOf(clapAudio, clapText, gemmaAudio, gemmaText).forEach { it?.close() }
        clapAudio = null; clapText = null; gemmaAudio = null; gemmaText = null
        clapTok = null; gemmaTok = null
    }

    companion object {
        const val QUERY = "task: search result | query: "

        fun normalize(v: FloatArray): FloatArray {
            var n = 0.0
            for (x in v) n += x.toDouble() * x
            val d = sqrt(n).takeIf { it > 0 } ?: 1.0
            return FloatArray(v.size) { (v[it] / d).toFloat() }
        }
    }
}

/**
 * app/sound.js clipsOf, from a song's left channel at 48 kHz: up to three
 * 10 s windows for CLAP (at 20, 50 and 80 %), one 30 s clip around 40 %
 * brought to 16 kHz by averaging threes for EmbeddingGemma 2.
 */
class Clips(val clap: List<FloatArray>, val eg: FloatArray) {
    companion object {
        fun of(ch: FloatArray): Clips {
            val win = 480000
            val clap = if (ch.size <= win) listOf(ch.copyOf())
            else doubleArrayOf(0.2, 0.5, 0.8).map { at -> maxOf(0, minOf(ch.size - win, kotlin.math.floor(ch.size * at - win / 2.0).toInt())) }
                .distinct().map { s -> ch.copyOfRange(s, s + win) }
            val len = minOf(ch.size, 48000 * 30)
            val start = maxOf(0, minOf(ch.size - len, kotlin.math.floor(ch.size * 0.4 - len / 2.0).toInt()))
            val eg = FloatArray(len / 3)
            for (i in eg.indices) { val j = start + i * 3; eg[i] = ((ch[j].toDouble() + ch[j + 1] + ch[j + 2]) / 3).toFloat() }
            return Clips(clap, eg)
        }
    }
}
