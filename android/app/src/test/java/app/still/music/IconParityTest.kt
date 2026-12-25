package app.still.music

import app.still.kit.*
import app.still.music.ui.PAUSE_QUADS
import app.still.music.ui.PLAY_QUADS
import app.still.kit.StillGlyph
import app.still.music.ui.deviceGlyph
import app.still.music.ui.glyphShare
import app.still.music.ui.tileStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The phone's glyphs are the desktop's (December 2026: the same note, the same Missing songs, everywhere).
 * Read from the desktop's own files, so neither side can drift: app/index.html's inlined sprite (the shared set,
 * still-ecosystem ui/icons) and app/app.css.
 */
class IconParityTest {
    private data class Shape(val d: String, val fill: Boolean, val stroke: Float)

    private val css = File("../../app/app.css").readText()

    private val desktop: Map<String, Shape> by lazy {
        val html = File("../../app/index.html").readText()
        Regex("<symbol id=\"i-([a-z0-9-]+)\" viewBox=\"0 0 24 24\">(.*?)</symbol>").findAll(html).associate { m ->
            val (name, body) = m.destructured
            val path = Regex("<path[^>]*/>").find(body)!!.value
            fun attr(a: String) = Regex(" $a=\"([^\"]*)\"").find(path)?.groupValues?.get(1)
            val stroke = if (attr("stroke") == "none") 0f else attr("stroke-width")?.toFloat() ?: 1.8f
            name to Shape(attr("d")!!, attr("fill") == "currentColor", stroke)
        }.also { assertTrue("the desktop's sprite was read", it.size > 90) }
    }

    private fun same(what: String, name: String, phone: Shape) = assertEquals("$what is the desktop's $name", desktop.getValue(name), phone)

    @Test fun connectedWatchesUseTheWatchGlyphOnBothNewAndOldHomes() {
        val legacy = Device("watch-123", "Still Watch · Remote", "computer")
        assertEquals(StillGlyph.Watch, Device("abc", "Watch", "watch").deviceGlyph)
        assertEquals(StillGlyph.Watch, legacy.deviceGlyph)
        assertEquals(StillGlyph.Computer, legacy.copy(id = "desktop").deviceGlyph)
        assertEquals(StillGlyph.Computer, legacy.copy(name = "Desk").deviceGlyph)
        assertEquals(StillGlyph.Phone, legacy.copy(kind = "phone").deviceGlyph)
    }

    /**
     * The phone draws only the shared set (StillIcons.kt), and the desktop's sprite is the same set: a glyph both
     * have is drawn alike. (A glyph newer than the desktop's last sync of the library is only on the phone so far.)
     */
    @Test fun everySharedGlyphIsTheDesktops() {
        var both = 0
        for (g in StillGlyph.entries) {
            if (g.fillPath != null || g.id !in desktop) continue
            same("$g", g.id, Shape(g.path, g.fill, g.stroke))
            both++
        }
        assertTrue("the two sets were compared", both > 90)
    }

    /** No icon set of the app's own: no glyph enum besides the shared one, no hand-written icon path in a ui file. */
    @Test fun theAppHasNoIconSetOfItsOwn() {
        val own = Regex("enum class (MusicGlyph|Glyph)\\b|fun (MusicIcon|PlayPause)\\(|parsePathString\\(\"M")
        val at = File("src/main/java").walk().filter { it.extension == "kt" && it.name != "StillIcons.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (own.containsMatchIn(l)) "${f.name}:${i + 1}" else null }
        }.toList()
        assertEquals(emptyList<String>(), at)
    }

    @Test fun playAndPauseFoldBetweenTheDesktopsShapes() {
        fun d(q: List<Pair<Float, Float>>) = q.mapIndexed { i, (x, y) -> "${if (i == 0) "M" else "L"}${n(x)} ${n(y)}" }.joinToString("") + "Z"
        fun css(rule: String) = Regex(Regex.escape(rule) + " \\{ d: path\\(\"([^\"]*)\"\\); \\}").find(css)!!.groupValues[1]
        assertEquals(css(".pp .pp-a"), d(PLAY_QUADS[0]))
        assertEquals(css(".pp .pp-b"), d(PLAY_QUADS[1]))
        assertEquals(css(".on > .pp .pp-a"), d(PAUSE_QUADS[0]))
        assertEquals(css(".on > .pp .pp-b"), d(PAUSE_QUADS[1]))
    }

    private fun n(v: Float) = if (v == v.toInt().toFloat()) "${v.toInt()}" else "$v"

    @Test fun theNotificationAndMediaSessionDrawablesAreTheDesktops() {
        // The system draws these (notification, media session), so they stay drawables: the shared paths, kept equal.
        for ((file, name) in listOf("ic_gem" to "gem", "ic_gem_filled" to "gem-filled", "ic_download" to "download")) {
            val xml = File("src/main/res/drawable/$file.xml").readText()
            assertEquals("$file is one path", 1, Regex("<path ").findAll(xml).count())
            assertEquals(file, desktop.getValue(name).d, Regex("android:pathData=\"([^\"]*)\"").find(xml)!!.groupValues[1])
            assertEquals("$file filled", desktop.getValue(name).fill, "android:fillColor" in xml)
        }
    }

    @Test fun tilesDrawTheirGlyphAsTheDesktopsCovers() {
        fun rule(selector: String) = Regex("(?m)^" + Regex.escape(selector) + " \\{([^}]*)\\}").find(css)!!.groupValues[1]
        fun value(rule: String, key: String) = Regex("$key: ([0-9.]+)").find(rule)!!.groupValues[1].toFloat()
        val tile = rule(".cover.icon .ic")
        val liked = rule(".cover.icon.liked .ic")
        for (g in listOf(StillGlyph.Songs, StillGlyph.Archive, StillGlyph.Album, StillGlyph.Artist)) {
            assertEquals("$g share", value(tile, "width") / 100f, glyphShare(g))
            assertEquals("$g stroke", value(tile, "stroke-width"), tileStroke(g))
        }
        assertEquals(value(liked, "width") / 100f, glyphShare(StillGlyph.GemFilled))
        assertEquals(value(liked, "stroke-width"), tileStroke(StillGlyph.GemFilled))
        // Missing songs' own stroke (on its path in the sprite) wins over the tile's, on both.
        assertEquals(value(tile, "width") / 100f, glyphShare(StillGlyph.Missing))
        assertEquals(desktop.getValue("missing").stroke, tileStroke(StillGlyph.Missing))
    }

    /** The fallback for a song or list without a picture is the filled note; the outline note and the old bookmark stand in nowhere.
     *  A settings row's icon is no stand-in: Cover bounce wears the note there. */
    @Test fun noPlaceStillShowsTheOutlineNoteOrTheBookmark() {
        val used = Regex("StillGlyph\\.(Note|Wanted)\\b")
        val at = File("src/main/java").walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (used.containsMatchIn(l) && "SettingsRow(" !in l) "${f.name}:${i + 1}" else null }
        }.toList()
        assertEquals(emptyList<String>(), at)
    }
}
