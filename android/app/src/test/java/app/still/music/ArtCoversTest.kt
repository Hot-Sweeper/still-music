package app.still.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * One picture per song on every device. The phone draws with the computer's own files
 * (SoundArtWeb.kt runs app/soundart.js), so what must agree is what goes in: the neighbours whose
 * covers lend the colours, and the song as it is handed over. Both are checked against the
 * fixture the computer's test reads too (desktop/test/soundart-same.test.mjs, written by
 * scripts/soundart-fixture.mjs). And home's drawing, when it changes, replaces the one shown.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArtCoversTest {
    init { SoundArt.basis = { File("src/main/assets/soundart-basis.bin").inputStream() } }

    private val fixture = JSONObject(File("src/test/resources/soundart-fixture.json").readText())
    private val songs = fixture.getJSONArray("songs").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun unpack(s: String?): FloatArray? {
        if (s.isNullOrEmpty()) return null
        val b = ByteBuffer.wrap(Base64.getDecoder().decode(s)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }
    private fun near(o: JSONObject) = ArtCovers.Near(o.getString("id"), unpack(o.optString("clap").takeIf { !o.isNull("clap") }), o.getDouble("added"))

    @Test fun picksTheNeighboursTheComputerPicks() {
        val covered = songs.filter { it.optBoolean("hasCover") }.map(::near)
        val want = fixture.getJSONObject("neighbours")
        var some = 0
        for (s in songs) {
            val got = ArtCovers.neighbours(near(s), covered)
            val w = want.getJSONArray(s.getString("id"))
            assertEquals(s.getString("id"), (0 until w.length()).map { w.getJSONObject(it).getString("id") }, got.map { it.first })
            // The very same sums: the same closeness to the last bit, so the colours weigh the same.
            for (i in got.indices) assertEquals(w.getJSONObject(i).getDouble("sim"), got[i].second, 0.0)
            if (got.isNotEmpty()) some++
        }
        assertTrue("the fixture has songs with neighbours", some > 10)
    }

    @Test fun songsAddedLaterNeverChangeAnOlderSongsNeighbours() {
        val covered = songs.filter { it.optBoolean("hasCover") }.map(::near)
        val later = songs.mapIndexed { i, s -> ArtCovers.Near("later-$i", near(s).clap, s.getDouble("added") + 1e9) }
        for (s in songs) assertEquals(ArtCovers.neighbours(near(s), covered), ArtCovers.neighbours(near(s), covered + later))
    }

    @Test fun handsTheSongOverAsTheComputerDoes() {
        val want = fixture.getJSONObject("inputs")
        for (s in songs) {
            val raw = JSONObject(s.toString()).apply { remove("clap"); remove("eg") }
            val got = ArtCovers.songInput(Track(raw), unpack(s.optString("clap").takeIf { !s.isNull("clap") }), unpack(s.optString("eg").takeIf { !s.isNull("eg") }))
            val w = want.getJSONObject(s.getString("id"))
            assertEquals(s.getString("id"), w.keys().asSequence().toSet(), got.keys().asSequence().toSet())
            for (k in w.keys()) when (val v = w.get(k)) {
                is Number -> assertEquals("$k of ${s.getString("id")}", v.toDouble(), got.getDouble(k), 0.0)
                is JSONArray, is JSONObject -> assertEquals("$k of ${s.getString("id")}", v.toString(), got.get(k).toString())
                else -> assertEquals("$k of ${s.getString("id")}", v, got.get(k))
            }
        }
    }

    @Test fun drawsWithTheComputersOwnFiles() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val app = File("../../app")
        val files = listOf("soundart.js", "soundart-near.js", "soundart-basis.js") +
            app.resolve("art").walk().filter { it.isFile && it.name.endsWith(".js") }.map { it.relativeTo(app).path }.toList()
        assertTrue(files.size > 40)
        for (f in files) assertArrayEquals(f, app.resolve(f).readBytes(), assets.open("soundart/app/$f").use { it.readBytes() })
        assertTrue(assets.open("soundart/host.js").use { String(it.readBytes()) }.contains("from './app/soundart.js'"))
    }

    @Test fun thePageReachesNothingButItsOwnFilesAndTheNeighboursCovers() {
        SoundArtWeb.cover = { id -> if (id == "song-a0") byteArrayOf(1, 2, 3) else null }
        assertEquals(200, SoundArtWeb.answer("soundart.still", "/host.html").statusCode)
        assertEquals(200, SoundArtWeb.answer("soundart.still", "/app/art/index.js").statusCode)
        assertEquals("text/javascript", SoundArtWeb.answer("soundart.still", "/app/soundart.js").mimeType)
        assertArrayEquals(byteArrayOf(1, 2, 3), SoundArtWeb.answer("soundart.still", "/cover/song-a0").data.readBytes())
        assertEquals(404, SoundArtWeb.answer("soundart.still", "/cover/song-h1").statusCode)
        assertEquals(404, SoundArtWeb.answer("soundart.still", "/app/../../secrets.js").statusCode)
        assertEquals(404, SoundArtWeb.answer("soundart.still", "/app/soundart-basis.bin").statusCode)
        assertEquals(404, SoundArtWeb.answer("example.com", "/host.html").statusCode)
    }

    @Test fun oneMasterSurvivesRenamingMeasurementAndDifferentSizes() {
        val plain = Track(JSONObject().put("id", "stable-song").put("title", "First"))
        val measured = Track(JSONObject().put("id", plain.id).put("title", "Second").put("loud", -11).put("bpm", 120))
        assertEquals(ArtCovers.key(plain), ArtCovers.key(measured))
        val f = ArtCovers.masterFile(ArtCovers.key(plain))
        val original = android.graphics.Bitmap.createBitmap(960, 960, android.graphics.Bitmap.Config.ARGB_8888)
        f.outputStream().use { original.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val before = f.readBytes()
        kotlinx.coroutines.runBlocking {
            val small = requireNotNull(ArtCovers.load(plain, 128))
            val large = requireNotNull(ArtCovers.load(measured, 720))
            assertTrue(small.width < large.width)
        }
        assertArrayEquals(before, f.readBytes())
    }

    @Test fun homesNewerDrawingReplacesTheOneShown() {
        val plain = Track(JSONObject().put("id", "song-x"))
        val first = Track(JSONObject().put("id", "song-x").put("drawn", JSONObject().put("at", 1000).put("v", 3)))
        val newer = Track(JSONObject().put("id", "song-x").put("drawn", JSONObject().put("at", 2000).put("v", 4)))
        val artwork = Track(JSONObject().put("id", "song-x").put("hasCover", true).put("drawn", JSONObject().put("at", 2000)))
        assertEquals("song-x", Covers.keyOf(plain))
        assertEquals("song-x", Covers.keyOf(artwork))
        // A newer drawing at home is another picture in memory: never the old one from there.
        assertNotEquals(Covers.keyOf(first), Covers.keyOf(newer))
        Covers.put(Covers.keyOf(first), 400, android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).let { Covers.ready(it) })
        assertEquals(null, Covers.cached(Covers.keyOf(newer), 400))
        // Home's drawing comes first: the phone draws only while home has none (or is away).
        Sync.pretend("Ares", 10)
        assertTrue(Covers.sourceOf(newer)!!.contains("/api/songs/song-x/drawn?a=2000"))
        assertEquals(null, Covers.sourceOf(plain))
    }
}
