package app.still.music

import app.still.music.plugins.PluginManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A plugin's still-plugin.json as the phone reads it (plugins/PluginManifest.kt, SPEC.md The manifest). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginManifestTest {
    private val good = """{"id":"org.example.tube","name":"Example Tube","version":"1.0.0",
        "description":{"en":"Finds any song","de":"Findet jeden Song"},"author":"Ada","app":"still-music","kind":"music-source",
        "entry":"plugin.mjs","idPrefix":"yt","capabilities":["search","stream","save"],
        "permissions":{"network":["tube.example.org","*.media.example.org"],"programs":["ffmpeg"]}}"""

    @Test fun readsTheHomePluginsManifestAsIs() {
        val m = PluginManifest.parse(good)
        assertNull(m.problem)
        assertEquals("yt", m.idPrefix)
        assertEquals(listOf("tube.example.org", "*.media.example.org"), m.hosts)
        assertEquals("Findet jeden Song", m.description("de"))
        assertEquals("Finds any song", m.description("fr"))
    }

    @Test fun refusesWhatBreaksTheRules() {
        fun problem(change: String, to: Any) = PluginManifest.parse(org.json.JSONObject(good).put(change, to)).problem
        assertEquals("it is for another app", problem("app", "still-player"))
        assertEquals("its kind is not supported", problem("kind", "subtitle-source"))
        assertEquals("its idPrefix is not valid", problem("idPrefix", "YT!"))
        assertEquals("its id is not valid", problem("id", "Bad Id"))
        assertEquals("its version is not valid", problem("version", "one"))
        assertEquals("it offers nothing Still Music uses", problem("capabilities", org.json.JSONArray(listOf("teleport"))))
        assertEquals("a network host is not valid", problem("permissions", org.json.JSONObject().put("network", org.json.JSONArray(listOf("http://evil/")))))
        assertEquals("its homepage is not https", problem("homepage", "http://example.org"))
    }
}
