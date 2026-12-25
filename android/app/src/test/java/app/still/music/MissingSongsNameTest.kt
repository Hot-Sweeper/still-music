package app.still.music

import app.still.kit.*
import app.still.kit.StillGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Wanted is Missing songs since December 2026 (German Fehlende Songs; say what it is). Keys stay "wanted". */
class MissingSongsNameTest {
    private val old = Regex("\\b(Wanted|Gesucht)\\b")

    /** Every shown string in [dir] (strings.xml, strings_*.xml): name to text. */
    private fun shown(dir: String): Map<String, String> {
        val files = File("src/main/res/$dir").listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty()
        assertTrue("strings in $dir", files.isNotEmpty())
        val out = LinkedHashMap<String, String>()
        for (f in files) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            for (tag in listOf("string", "item")) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as Element
                    val key = e.getAttribute("name").ifEmpty { (e.parentNode as Element).getAttribute("name") + "/" + e.getAttribute("quantity").ifEmpty { "$i" } }
                    out["${f.name}:$key"] = e.textContent
                }
            }
        }
        return out
    }

    @Test fun noShownStringSaysWantedOrGesucht() {
        for (dir in listOf("values", "values-de")) {
            for ((key, text) in shown(dir)) assertTrue("$dir $key: $text", !old.containsMatchIn(text))
        }
    }

    @Test fun theNameIsMissingSongs() {
        assertEquals("Missing songs", shown("values")["strings.xml:wanted"])
        assertEquals("Fehlende Songs", shown("values-de")["strings.xml:wanted"])
    }

    @Test fun thePageSaysWhatThePhoneCanDo() {
        // The phone takes no files (no picker, no drop): own files are added on the computer.
        val en = shown("values")["strings.xml:wanted_text"]!!
        val de = shown("values-de")["strings.xml:wanted_text"]!!
        assertTrue(en.contains("music sources") && en.contains("on the computer") && !en.contains("drop"))
        assertTrue(de.contains("Musikquellen") && de.contains("am Computer") && !de.contains("leg"))
    }

    @Test fun allSongsIsASolidDoubleNoteMissingSongsAHeavyQuestionMark() {
        // still-ecosystem icons.json: songs is filled like gem-filled, missing has stroke 3.
        assertTrue(StillGlyph.Songs.fill && StillGlyph.GemFilled.fill)
        assertFalse(StillGlyph.Missing.fill)
        assertEquals(3f, StillGlyph.Missing.stroke)
        assertEquals(1.8f, StillGlyph.Songs.stroke)
    }
}
