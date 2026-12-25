package app.still.music.listen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The phone hears what the computer hears: the same songs and words through
 * the phone's code (Clips, Features, Tokenizers, Ears) and through the
 * desktop's transformers.js worker (tools/listen-reference.mjs) must give the
 * same vectors, cosine 0.99 or better. Needs the model files and a reference
 * made by tools/listen-parity.sh (STILL_LISTEN_MODELS, STILL_LISTEN_REF);
 * skipped without them.
 */
class ListenParityTest {
    private val models = System.getenv("STILL_LISTEN_MODELS")?.let(::File)
    private val refDir = System.getenv("STILL_LISTEN_REF")?.let(::File)

    @Suppress("UNCHECKED_CAST")
    private fun ref(): Map<String, Any?> = JsonPull(File(refDir, "ref.json").reader()).nextValue() as Map<String, Any?>

    private fun f32(file: File): FloatArray {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun vec(v: Any?) = (v as List<Double>).map { it.toFloat() }.toFloatArray()
    @Suppress("UNCHECKED_CAST")
    private fun vecs(v: Any?) = (v as List<Any?>).map(::vec)
    @Suppress("UNCHECKED_CAST")
    private fun ints(v: Any?) = (v as List<Double>).map { it.toLong() }.toLongArray()

    private fun cos(a: FloatArray, b: FloatArray): Double {
        var d = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { d += a[i] * b[i].toDouble(); na += a[i] * a[i].toDouble(); nb += b[i] * b[i].toDouble() }
        return d / sqrt(na * nb)
    }

    private val lines = mutableListOf<String>()
    private fun report(what: String, c: Double) { lines += "%-34s %.5f".format(what, c) }

    private fun ready() = models != null && refDir != null && File(refDir, "ref.json").isFile && File(models, Models.GEMMA_TEXT).isFile

    @Test fun tokensMatch() {
        assumeTrue(ready())
        val r = ref()
        @Suppress("UNCHECKED_CAST") val tokens = r["tokens"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val input = (r["texts"] as Map<String, Any?>)["input"] as Map<String, List<String>>
        val clap = ClapTokenizer(TokenizerFile.read(File(models, Models.CLAP_TOKENIZER)))
        val gemma = GemmaTokenizer(TokenizerFile.read(File(models, Models.GEMMA_TOKENIZER)))
        fun same(name: String, want: Any?, got: Tokens) {
            @Suppress("UNCHECKED_CAST") val rows = (want as List<Any?>).map(::ints)
            assertEquals(name, rows.size, got.rows)
            rows.forEachIndexed { i, w -> assertArrayEquals("$name row $i", w, got.ids[i]) }
        }
        same("clap vibes", tokens["clapVibes"], clap.encode(input.getValue("clapVibes")))
        input.getValue("queries").forEachIndexed { i, q ->
            same("clap query $q", listOf((tokens["clapQueries"] as List<*>)[i]), clap.encode(listOf("$q music")))
            same("gemma query $q", listOf((tokens["gemmaQueries"] as List<*>)[i]), gemma.encode(listOf(Ears.QUERY + q)))
        }
        same("gemma vibes", tokens["gemmaVibes"], gemma.encode(input.getValue("gemmaVibes").map { Ears.QUERY + it }))
        same("gemma docs", tokens["gemmaDocs"], gemma.encode(input.getValue("docs")))
    }

    @Test fun featuresMatch() {
        assumeTrue(ready())
        val r = ref()
        val clips = Clips.of(f32(File(refDir, "0.f32")))
        val (mel, frames) = ClapFeatures.of(clips.clap[0])
        val want = f32(File(refDir, "clap-mel.f32"))
        assertEquals(want.size, mel.size); assertEquals(1001, frames)
        var worst = 0.0
        for (i in want.indices) worst = max(worst, abs(want[i] - mel[i]).toDouble())
        println("CLAP mel: worst difference %.6f dB over %d values".format(worst, want.size))
        assertTrue("CLAP mel differs by $worst dB", worst < 0.05)

        val g = GemmaFeatures.of(clips.eg)
        val gw = f32(File(refDir, "gemma-features.f32"))
        assertEquals(gw.size, g.features.size)
        var gworst = 0.0
        for (i in gw.indices) gworst = max(gworst, abs(gw[i] - g.features[i]).toDouble())
        println("Gemma features: worst difference %.6f over %d values".format(gworst, gw.size))
        assertTrue("Gemma features differ by $gworst", gworst < 0.01)
        assertArrayEquals(ints(r["gemmaMask"]).map { it != 0L }.toBooleanArray(), g.mask)
        assertEquals(ints(r["gemmaIds"]).count { it == 258881L }, g.tokens)
    }

    /** sound.js and SoundSpace on the same made up library: the same mixes, neighbours, walks, words and finds. */
    @Test fun soundMatches() {
        assumeTrue(refDir != null && File(refDir, "ref.json").isFile)
        val r = ref()
        @Suppress("UNCHECKED_CAST") val sound = r["sound"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val texts = r["texts"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val songs = (sound["tracks"] as List<Map<String, Any?>>).map { t ->
            SoundSpace.Song(t["id"] as String, vec(t["clap"]), vec(t["eg"]), t["name"]?.let(::vec))
        }
        SoundSpace.prepare(songs, SoundSpace.Words(vecs(texts["clapVibes"]), vecs(texts["gemmaVibes"])))
        val byId = songs.associateBy { it.id }
        fun ids(l: List<SoundSpace.Song>) = l.map { it.id }
        @Suppress("UNCHECKED_CAST")
        val mixes = (sound["mixes"] as List<Map<String, Any?>>)
        val got = SoundSpace.mixes(songs)
        assertEquals(mixes.map { it["name"] }, got.map { it.name })
        assertEquals(mixes.map { it["also"] }, got.map { it.also })
        assertEquals(mixes.map { it["id"] }, got.map { it.id })
        assertEquals(mixes.map { it["ids"] }, got.map { ids(it.tracks) })
        @Suppress("UNCHECKED_CAST")
        (sound["similar"] as Map<String, List<String>>).forEach { (id, want) -> assertEquals("similar to $id", want, ids(SoundSpace.similar(byId[id], songs))) }
        @Suppress("UNCHECKED_CAST")
        (sound["radio"] as Map<String, List<String>>).forEach { (id, want) -> assertEquals("radio from $id", want, ids(SoundSpace.radio(byId[id], songs, 30, setOf(songs[20].id), hour = 12, now = 0, random = { .5 }))) }
        @Suppress("UNCHECKED_CAST")
        (sound["vibes"] as Map<String, List<String>>).forEach { (id, want) -> assertEquals("words of $id", want, SoundSpace.vibesOf(byId[id], 3)) }
        assertEquals(sound["top"], SoundSpace.topVibes(songs))
        @Suppress("UNCHECKED_CAST")
        (sound["described"] as List<List<String>>).forEachIndexed { i, want ->
            assertEquals("described $i", want, ids(SoundSpace.byDescription(songs, vecs(texts["clapQueries"])[i], vecs(texts["gemmaQueries"])[i])))
        }
        println("sound.js and SoundSpace agree: ${got.size} mixes (${got.joinToString { SoundSpace.titleCase(it.name) }}), similar, radio, words, search")
    }

    @Test fun vectorsMatch() {
        assumeTrue(ready())
        val r = ref()
        @Suppress("UNCHECKED_CAST") val songs = r["songs"] as List<Map<String, Any?>>
        @Suppress("UNCHECKED_CAST") val texts = r["texts"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val input = texts["input"] as Map<String, List<String>>
        val rt = Runtime.getRuntime()
        Ears(models!!, threads = 4).use { ears ->
            for (s in songs) {
                val pcm = f32(File(refDir, s["file"] as String))
                val t0 = System.nanoTime()
                val clips = Clips.of(pcm)
                assertEquals((s["windows"] as Double).toInt(), clips.clap.size)
                assertEquals((s["egLength"] as Double).toInt(), clips.eg.size)
                val clap = ears.clap(clips.clap)
                val t1 = System.nanoTime()
                val eg = ears.gemmaAudio(clips.eg)
                val t2 = System.nanoTime()
                report("song ${s["name"]} clap", cos(clap, vec(s["clap"])))
                report("song ${s["name"]} eg", cos(eg, vec(s["eg"])))
                lines += "  heard in %.1f s (CLAP %.1f s, EmbeddingGemma 2 %.1f s), JVM heap %d MB".format((t2 - t0) / 1e9, (t1 - t0) / 1e9, (t2 - t1) / 1e9, (rt.totalMemory() - rt.freeMemory()) shr 20)
            }
            fun each(name: String, want: List<FloatArray>, got: List<FloatArray>) = want.indices.forEach { report("$name ${it + 1}", cos(got[it], want[it])) }
            each("clap vibe", vecs(texts["clapVibes"]), ears.clapText(input.getValue("clapVibes")))
            each("gemma vibe", vecs(texts["gemmaVibes"]), ears.gemma(input.getValue("gemmaVibes"), query = true))
            each("gemma name", vecs(texts["docs"]), ears.gemma(input.getValue("docs"), query = false))
            input.getValue("queries").forEachIndexed { i, q ->
                report("clap query '$q'", cos(ears.clapText(listOf("$q music"))[0], vecs(texts["clapQueries"])[i]))
                report("gemma query '$q'", cos(ears.gemma(listOf(q), query = true)[0], vecs(texts["gemmaQueries"])[i]))
            }
        }
        println(lines.joinToString("\n"))
        val scores = lines.mapNotNull { it.trim().substringAfterLast(' ').toDoubleOrNull()?.takeIf { _ -> !it.startsWith("  ") } }
        println("worst cosine %.5f of %d vectors".format(scores.min(), scores.size))
        File(refDir, "parity.txt").writeText(lines.joinToString("\n") + "\nworst cosine %.5f of %d vectors\n".format(scores.min(), scores.size))
        assertTrue("a vector is off: ${scores.min()}", scores.min() >= 0.99)
    }
}
