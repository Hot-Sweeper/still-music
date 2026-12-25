package app.still.music

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Sound-drawn covers (SoundArt, the desktop's soundart.js): each style comes
 * out where its words point, the same features always give the same
 * pictures, and every style is kept as a picture in $STILL_MUSIC_SHOTS for a
 * person to look at beside the desktop's.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SoundArtTest {
    private val dir = File(System.getProperty("still.shots") ?: "build/shots", "soundart").apply { mkdirs() }

    init { SoundArt.basis = { File("src/main/assets/soundart-basis.bin").inputStream() } }

    private val byStyle = listOf(
        "silk" to "dreamy", "blobs" to "happy upbeat", "cubes" to "house", "shards" to "aggressive", "planes" to "calm",
        "rings" to "jazz", "halftone" to "boom bap hip hop", "pixels" to "video game chiptune", "flow" to "drum and bass",
    )

    @Test fun everyStyleDrawsWhereItsWordsPoint() {
        for ((style, word) in byStyle) {
            for (n in 0 until 3) {
                val f = SoundArt.Features(seed = "song-$style-$n", words = listOf(word to 2.0, "energetic" to 0.4), energy = 0.3 + 0.2 * n)
                val t0 = System.nanoTime()
                val r = SoundArt.paint(f, 400)
                val ms = (System.nanoTime() - t0) / 1_000_000
                assertEquals(style, r.style)
                File(dir, "$style-$n-${r.family}.png").outputStream().use { r.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                println("soundart $style $n ${r.family} ${ms} ms")
            }
        }
    }

    @Test fun sameFeaturesSamePixels() {
        val f = SoundArt.Features(seed = "abc", words = listOf("late night" to 1.4))
        val a = SoundArt.paint(f, 128).bitmap; val b = SoundArt.paint(f, 128).bitmap
        val pa = IntArray(128 * 128); val pb = IntArray(128 * 128)
        a.getPixels(pa, 0, 128, 0, 0, 128, 128); b.getPixels(pb, 0, 128, 0, 0, 128, 128)
        assertTrue(pa.contentEquals(pb))
    }

    @Test fun theFixedNumbersAreTheDesktops() {
        // app/soundart-basis.js carries the same numbers as base64 (scripts/soundart-basis.mjs writes both).
        val js = File("../../app/soundart-basis.js").takeIf { it.isFile } ?: return
        val b64 = Regex("BASIS = '([^']+)'").find(js.readText())!!.groupValues[1]
        assertTrue(java.util.Base64.getDecoder().decode(b64).contentEquals(File("src/main/assets/soundart-basis.bin").readBytes()))
        val words = Regex("WORDS = (\\[[^\\]]+])").find(js.readText())!!.groupValues[1]
        assertEquals(SoundArt.WORDS, org.json.JSONArray(words).let { a -> List(a.length()) { a.getString(it) } })
    }

    @Test fun aSongReadsTheSameAsOnTheDesktop() {
        // songFeatures in app/soundart.js on the same songs, written by tools/soundart-cases.mjs (songs*.tsv),
        // each drawn as song-<id>.png to lay beside the desktop's drawing.
        val files = dir.listFiles { f -> f.name.startsWith("songs") && f.name.endsWith(".tsv") }.orEmpty()
        for (songs in files) checkSongs(songs)
    }

    private fun checkSongs(songs: File) {
        fun vec(s: String) = if (s.isEmpty()) null else java.util.Base64.getDecoder().decode(s).let { b ->
            val f = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); FloatArray(f.remaining()).also { f.get(it) } }
        var n = 0
        for (line in songs.readLines().filter { it.isNotBlank() }) {
            val c = line.split("\t")
            val f = SoundArt.songFeatures(c[0], vec(c[1]), vec(c[2]), c[3].toDoubleOrNull(),
                c[4].takeIf { it.isNotEmpty() }?.split(",")?.map { it.toDouble() }?.toDoubleArray(), c[5].toDoubleOrNull())
            val want = if (c[6].isEmpty()) emptyList() else c[6].split(",").map { it.substringBefore("=") to it.substringAfter("=").toDouble() }
            assertEquals(c[0], want.map { it.first }, f.words.map { it.first })
            for ((a, b) in want.zip(f.words)) assertEquals(c[0], a.second, b.second, 1e-8)
            assertEquals(c[0], c[7], SoundArt.describe(f))
            File(dir, "song-${c[0]}.png").outputStream().use { SoundArt.paint(f, 480).bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            n++
        }
        println("soundart: $n songs in ${songs.name} read as on the desktop")
    }

    @Test fun matchesTheDesktopsChoices() {
        // describe() in app/soundart.js on the same inputs, written by tools/soundart-cases.mjs next to the pictures.
        val cases = File(dir, "cases.tsv").takeIf { it.isFile } ?: return
        for (line in cases.readLines().filter { it.isNotBlank() }) {
            val (seed, words, expected) = line.split("\t")
            val w = if (words.isBlank()) emptyList() else words.split(",").map { it.substringBefore("=") to it.substringAfter("=").toDouble() }
            assertEquals(seed, expected, SoundArt.describe(SoundArt.Features(seed = seed, words = w)))
        }
        println("soundart: ${cases.readLines().count { it.isNotBlank() }} cases match the desktop")
    }
}
