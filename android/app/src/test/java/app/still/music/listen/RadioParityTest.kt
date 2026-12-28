package app.still.music.listen

import app.still.kit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The phone's radio is the desktop's: SoundSpace against app/sound.js on the same made up library
 * (tools/radio-reference.mjs wrote src/test/resources/radio-parity.json). Energy from feel, radio
 * walks at four hours with taste, skips and a seeded random, and shuffles spread by artist.
 */
class RadioParityTest {
    @Suppress("UNCHECKED_CAST")
    private val ref: Map<String, Any?> by lazy {
        JsonPull(javaClass.classLoader!!.getResourceAsStream("radio-parity.json")!!.reader()).nextValue() as Map<String, Any?>
    }

    private fun floats(v: Any?) = (v as List<Double>).map { it.toFloat() }.toFloatArray()

    /** sound.js rng (mulberry32), as in the reference. */
    private fun mulberry(seed0: Int): () -> Double {
        var s = seed0
        return {
            s += 0x6d2b79f5
            var t = (s xor (s ushr 15)) * (1 or s)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            ((t xor (t ushr 14)).toLong() and 0xffffffffL) / 4294967296.0
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun songs(): List<SoundSpace.Song> = (ref["tracks"] as List<Map<String, Any?>>).map { t ->
        val f = t["feel"] as Map<String, Any?>?
        SoundSpace.Song(
            t["id"] as String, floats(t["clap"]), floats(t["eg"]), t["name"]?.let(::floats),
            artist = t["artist"] as String, title = t["title"] as String, loud = t["loud"] as Double?,
            feel = f?.let { SoundSpace.Feel((it["v"] as Double).toInt(), it["bpm"] as Double, it["beat"] as Double, it["pulse"] as Double?, it["punch"] as Double?, it["bright"] as Double?) },
        )
    }

    @Test fun energyMatches() {
        val list = songs()
        SoundSpace.prepare(list, null)
        SoundSpace.prepareFeel(list)
        @Suppress("UNCHECKED_CAST")
        (ref["tracks"] as List<Map<String, Any?>>).forEachIndexed { i, t ->
            val want = t["energy"] as Double?
            if (want == null) assertEquals("energy of ${t["id"]}", null, list[i].energy)
            else assertEquals("energy of ${t["id"]}", want, list[i].energy!!, 1e-12)
        }
    }

    @Test fun radioMatches() {
        val list = songs()
        SoundSpace.prepare(list, null)
        SoundSpace.prepareFeel(list)
        val byId = list.associateBy { it.id }
        @Suppress("UNCHECKED_CAST") val stats = ref["stats"] as Map<String, Map<String, Any?>>
        val taste: (SoundSpace.Song) -> SoundSpace.Taste? = { t ->
            stats[t.id]?.let { SoundSpace.Taste((it["plays"] as Double).toInt(), (it["skips"] as Double).toInt(), (it["last"] as Double).toLong(), it["liked"] as Boolean) }
        }
        val now = (ref["now"] as Double).toLong()
        @Suppress("UNCHECKED_CAST")
        for (w in ref["walks"] as List<Map<String, Any?>>) {
            val seed = byId.getValue(w["seed"] as String)
            val hour = (w["hour"] as Double).toInt()
            val random = mulberry((w["randomSeed"] as Double).toInt())
            val skip = (w["skip"] as List<String>).toSet()
            val want = w["ids"] as List<String>
            val got = if (w["plain"] == true) SoundSpace.radio(seed, list, want.size, skip, hour = hour, now = now, random = random)
                else SoundSpace.radio(seed, list, 30, skip, taste, (w["avoid"] as List<String>).map { byId.getValue(it) }, hour, now, random)
            assertEquals("radio from ${seed.id} at $hour:00", want, got.map { it.id })
        }
    }

    @Test fun similarMatches() {
        val list = songs()
        SoundSpace.prepare(list, null)
        val byId = list.associateBy { it.id }
        @Suppress("UNCHECKED_CAST")
        val similars = ref["similars"] as List<Map<String, Any?>>
        for (s in similars) {
            val seed = byId.getValue(s["seed"] as String)
            assertEquals("similar to ${seed.id}", s["ids"] as List<*>, SoundSpace.similar(seed, list, 8).map { it.id })
        }
        // The seed's sped up version sounds apart, yet never comes as a similar song.
        for (id in listOf("s012", "s033")) assertTrue(SoundSpace.similar(byId.getValue(id), list, 40).none { it.id == id + "s" })
        assertTrue(similars.size == 5)
    }

    /**
     * On a real library, when given one: STILL_RADIO_LIB, home's /api/library?since=0, and STILL_RADIO_WALKS,
     * sound.js's walks on it (40 seeds at 15:00, seeded random). Same energies, same walks.
     */
    @Test fun realLibraryMatches() {
        val libFile = System.getenv("STILL_RADIO_LIB")?.let { java.io.File(it) }; val walksFile = System.getenv("STILL_RADIO_WALKS")?.let { java.io.File(it) }
        assumeTrue(libFile?.isFile == true && walksFile?.isFile == true)
        fun vec(s: Any?): FloatArray? = (s as? String)?.let { java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(it)).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { a -> b.get(a) } } }
        @Suppress("UNCHECKED_CAST") val lib = JsonPull(libFile!!.reader()).nextValue() as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") val list = (lib["tracks"] as List<Map<String, Any?>>).map { t ->
            val f = t["feel"] as Map<String, Any?>?
            val bpm = (f?.get("bpm") as Double?)?.takeIf { it != 0.0 }
            SoundSpace.Song(t["id"] as String, vec(t["clap"]), vec(t["eg"]), vec(t["name"]),
                artist = t["artist"] as String? ?: "", title = t["title"] as String? ?: "", loud = t["loud"] as Double?,
                feel = if (f != null && bpm != null) SoundSpace.Feel((f["v"] as Double? ?: 0.0).toInt(), bpm, f["beat"] as Double? ?: 0.0, f["pulse"] as Double?, f["punch"] as Double?, f["bright"] as Double?) else null)
        }
        SoundSpace.prepare(list, null)
        SoundSpace.prepareFeel(list)
        val byId = list.associateBy { it.id }
        @Suppress("UNCHECKED_CAST") val ref = JsonPull(walksFile!!.reader()).nextValue() as Map<String, Any?>
        @Suppress("UNCHECKED_CAST") (ref["energy"] as Map<String, Double>).forEach { (id, e) -> assertEquals("energy of $id", e, byId.getValue(id).energy!!, 1e-12) }
        @Suppress("UNCHECKED_CAST") val walks = ref["walks"] as List<Map<String, Any?>>
        walks.forEachIndexed { i, w ->
            val got = SoundSpace.radio(byId.getValue(w["seed"] as String), list, 20, emptySet(), hour = 15, now = 0, random = mulberry(i + 1))
            assertEquals("radio from ${w["seed"]}", w["ids"], got.map { it.id })
        }
        println("real library: ${list.size} songs, ${walks.size} radios the same as sound.js")
    }

    @Test fun shuffleSpreadsLikeTheDesktop() {
        @Suppress("UNCHECKED_CAST") val artist = (ref["tracks"] as List<Map<String, Any?>>).associate { it["id"] as String to it["artist"] as String }
        @Suppress("UNCHECKED_CAST")
        for (s in ref["shuffles"] as List<Map<String, Any?>>) {
            val got = SoundSpace.spreadArtists((s["in"] as List<String>).toMutableList()) { artist[it] }
            assertEquals(s["out"], got)
        }
    }
}
