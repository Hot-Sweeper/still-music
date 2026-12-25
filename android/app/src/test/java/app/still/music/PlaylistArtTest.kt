package app.still.music

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** A playlist shows its own picture when home keeps one, else the mosaic of its songs. */
@RunWith(AndroidJUnit4::class)
class PlaylistArtTest {
    private fun list(cover: Boolean, updated: Long = 5, id: String = "peak-library") =
        Playlist(JSONObject().put("id", id).put("name", "Peak Library").put("updated", updated).apply { if (cover) put("hasCover", true) })

    @Test fun ownPictureWhenHomeKeepsOne() {
        val src = PlaylistArt.source(list(true), "http://home:8080", "tok en")
        assertEquals("http://home:8080/api/playlists/peak-library/cover?u=5&t=tok+en", src)
    }

    @Test fun mosaicWithoutAnOwnPicture() {
        assertNull(PlaylistArt.source(list(false), "http://home:8080", "tok"))
    }

    @Test fun mosaicOnlyThisPhone() {
        assertNull(PlaylistArt.source(list(true), null, null))
        assertNull(PlaylistArt.source(list(true), "http://home:8080", null))
    }

    @Test fun hasCoverAndUpdatedAreParsed() {
        val pl = list(true, 42)
        assertTrue(pl.hasCover); assertEquals(42L, pl.updated)
        assertTrue(!list(false).hasCover)
    }

    @Test fun newPictureIsFetchedAnew() {
        assertNotEquals(PlaylistArt.key(list(true, 1)), PlaylistArt.key(list(true, 2)))
        assertNotEquals(PlaylistArt.source(list(true, 1), "http://h", "t"), PlaylistArt.source(list(true, 2), "http://h", "t"))
    }
}
