package app.still.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Covers in a look's own way (ArtCovers.look): its own keys, home's drawing not shown, and Still's own back untouched. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArtLookTest {
    private val song = Track(JSONObject().put("id", "a").put("title", "Ember").put("drawn", JSONObject().put("at", 7)))

    @After fun reset() { Packed.set("covers.style", null); Packed.set("covers.colors", null) }

    @Test fun aLookHasItsOwnPictures() {
        assertNull(ArtCovers.look)
        assertEquals("a|master", ArtCovers.key(song))
        assertEquals("a~7", Covers.keyOf(song))
        Packed.set("covers.style", "clay")
        val clay = ArtCovers.key(song)
        assertEquals("clay", ArtCovers.look!!.json.getString("style"))
        assertNotEquals("a|master", clay)
        assertEquals("a", Covers.keyOf(song))
        assertNull(Covers.sourceOf(song))
        Packed.set("covers.colors", "pack")
        assertNotEquals(clay, ArtCovers.key(song))
        val colours = ArtCovers.look!!.json.getJSONObject("colours")
        assertEquals(setOf("ground", "text", "accent", "second", "paper", "ink"), colours.keys().asSequence().toSet())
        for (k in colours.keys()) assert(Regex("#[0-9a-f]{6}").matches(colours.getString(k))) { k }
        Packed.set("covers.style", null); Packed.set("covers.colors", null)
        assertEquals("a|master", ArtCovers.key(song))
        assertEquals("a~7", Covers.keyOf(song))
    }
}
