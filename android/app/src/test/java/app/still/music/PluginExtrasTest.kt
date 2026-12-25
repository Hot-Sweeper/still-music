package app.still.music

import app.still.kit.*
import app.still.music.plugins.PluginManifest
import app.still.kit.theme
import app.still.music.ui.island
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginExtrasTest {
    private val colors = """{"oled":{"canvas":"#000000","surface":"#111111","text":"#ffffff","muted":"#aaaaaa","accent":"#ffccff"}}"""
    @Test fun extensionNeedsNoSongPrefix() {
        val raw = JSONObject("""{"id":"test.colors","kind":"music-extension","name":"Colors","app":"still-music","version":"1.0.0","capabilities":["theme"],"theme":$colors}""")
        assertNull(PluginManifest.parse(raw).problem)
        val palette = Contributions.palettes(raw.getJSONObject("theme"))!!.getValue("oled")
        val base = theme("oled", true)
        val applied = palette.apply(base)
        assertEquals(base.canvas, applied.canvas)
        assertEquals(palette.accent, applied.c.accent)
        assertEquals(palette.surface, applied.island)
        raw.getJSONObject("theme").getJSONObject("oled").put("muted","#222222")
        assertNotNull(PluginManifest.parse(raw).problem)
        assertNull(Contributions.palettes(JSONObject(colors.replace("#000000", "#020202"))))
    }
    @Test fun onlyUniqueMatchesCount() {
        val row = JSONObject("""{"title":"  Foo ","artist":"Me","duration":180,"url":"private"}""")
        val reply = JSONObject().put("sounds",org.json.JSONArray().put(row).put(row))
        val saved = Contributions.sounds(reply)
        fun track(id: String, seconds: Int) = Track(JSONObject("""{"id":"$id","title":"foo","artist":"me","duration":$seconds}"""))
        assertEquals(setOf("a"), Contributions.matches(listOf(track("a",182),track("b",60)),saved))
        assertTrue(Contributions.matches(listOf(track("a",182),track("b",180)),saved).isEmpty())
        row.put("duration","180")
        assertTrue(Contributions.sounds(reply).isEmpty())
    }
}
