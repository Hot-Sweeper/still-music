package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The parts under the screens: matching playlist songs, reading lyrics tags, previews. */
@RunWith(AndroidJUnit4::class)
class CoreTest {
    private fun track(id: String, title: String, artist: String) = Track(JSONObject().put("id", id).put("title", title).put("artist", artist))

    @Test fun matchFindsTheSameSongWrittenDifferently() {
        val ts = listOf(track("a1b2c3", "Beyoncé Song", "Ivy Lane feat. Mara Vale"), track("d4e5f6", "Other", "Someone"))
        val index = Match.index(ts)
        val item = PlaylistItem.from(JSONObject().put("title", "beyonce song").put("artist", "IVY LANE"))
        assertEquals("a1b2c3", Match.find(item, index)?.id)
        assertNull(Match.find(PlaylistItem.from(JSONObject().put("title", "Missing").put("artist", "Nobody")), index))
    }

    @Test fun timedLyricsAreRecognised() {
        val l = Lyrics.of(Fixtures.LRC)
        assertNotNull(l.timed)
        assertEquals(12_000L, l.timed!![0].first)
        assertEquals("Headlights on the empty road", l.timed!![0].second)
        assertNull(Lyrics.of("Just words\nno times\nat all").timed)
    }

    private fun vorbisComments(vararg kv: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun int(n: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array())
        val vendor = "test".toByteArray(); int(vendor.size); out.write(vendor)
        int(kv.size)
        kv.forEach { val b = it.toByteArray(); int(b.size); out.write(b) }
        return out.toByteArray()
    }

    @Test fun flacLyrics() {
        val c = vorbisComments("TITLE=x", "LYRICS=Line one\nLine two")
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray())
        out.write(byteArrayOf(0, 0, 0, 34)); out.write(ByteArray(34)) // STREAMINFO
        out.write(byteArrayOf((0x80 or 4).toByte(), (c.size shr 16).toByte(), (c.size shr 8).toByte(), c.size.toByte())); out.write(c)
        assertEquals("Line one\nLine two", LyricsReader.parse(out.toByteArray()))
    }

    @Test fun opusLyrics() {
        fun page(packet: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("OggS".toByteArray()); out.write(ByteArray(22))
            val segs = mutableListOf<Int>(); var left = packet.size
            while (left >= 255) { segs += 255; left -= 255 }; segs += left
            out.write(segs.size); segs.forEach { out.write(it) }; out.write(packet)
            return out.toByteArray()
        }
        val head = "OpusHead".toByteArray() + ByteArray(11)
        val tags = "OpusTags".toByteArray() + vorbisComments("ARTIST=x", "LYRICS=" + "la ".repeat(200))
        val r = LyricsReader.parse(page(head) + page(tags))
        assertEquals("la ".repeat(200), r)
    }

    @Test fun id3Lyrics() {
        val text = "Words here"
        val body = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) + text.toByteArray()
        val frame = "USLT".toByteArray() + ByteBuffer.allocate(4).putInt(body.size).array() + byteArrayOf(0, 0) + body
        val size = frame.size
        val header = "ID3".toByteArray() + byteArrayOf(3, 0, 0, ((size shr 21) and 0x7f).toByte(), ((size shr 14) and 0x7f).toByte(), ((size shr 7) and 0x7f).toByte(), (size and 0x7f).toByte())
        assertEquals(text, LyricsReader.parse(header + frame))
    }

    @Test fun archivedSongsLeaveTheLibraryButStayKept() {
        val lib = Fixtures.load()
        lib.setArchived("low-tide", true)
        val s = lib.now
        assertTrue("low-tide" !in s.shown.map { it.id })
        assertTrue(s.albums.first { it.name == "Coastline" }.tracks.none { it.id == "low-tide" })
        assertTrue(s.recentlyPlayed().none { it.id == "low-tide" })
        // Still kept: playable by id, in its playlists and on the Archived page.
        assertNotNull(s.byId["low-tide"])
        assertEquals(listOf("low-tide"), s.archivedTracks().map { it.id })
        assertTrue(lib.archiveLog().getJSONObject("low-tide").getBoolean("on"))
        lib.setArchived("low-tide", false)
        assertTrue("low-tide" in lib.now.shown.map { it.id })
        assertTrue(!lib.archiveLog().getJSONObject("low-tide").getBoolean("on"))
        lib.setArchiveLog(JSONObject())
    }

    @Test fun previewsAreNotKeptOrRemembered() {
        val lib = Fixtures.load()
        val x = Fixtures.found()[2]
        val id = Previews.idOf(x)
        assertEquals("yt:Qwerty01234", id)
        assertTrue(lib.now.track(id)!!.preview)
        lib.played(id)
        assertTrue(id !in lib.now.history)
        // A found song that is already kept plays as the kept one.
        assertEquals("night-drive", Previews.idOf(Fixtures.found()[0]))
        assertTrue(Previews.streamUrl(id).endsWith("/api/web/stream/Qwerty01234?t=test"))
    }
}
