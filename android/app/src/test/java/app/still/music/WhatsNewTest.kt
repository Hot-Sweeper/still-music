package app.still.music

import app.still.kit.*
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What's new (WhatsNew.kt): once per version and not again, nothing when a version has none or a broken one. */
@RunWith(AndroidJUnit4::class)
class WhatsNewTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val code = BuildConfig.VERSION_CODE

    @Before fun setUp() {
        context.getSharedPreferences("still", Context.MODE_PRIVATE).edit().remove("whatsnew-seen").commit()
        File(context.filesDir, "whatsnew").deleteRecursively()
        WhatsNew.close()
    }

    private fun keep(text: String, version: Int = code) = WhatsNew.dir(context, version).apply { mkdirs() }.let { File(it, "whatsnew.json").writeText(text) }

    @Test fun showsOncePerVersionAndNotAgain() {
        keep(File("src/test/resources/whatsnew-0.8.0.json").readText())
        assertTrue(WhatsNew.showIfDue(context))
        val notes = WhatsNew.shown
        assertNotNull(notes)
        assertEquals("0.8.0", notes!!.version)
        assertTrue(notes.new.isNotEmpty() && notes.changed.isNotEmpty() && notes.removed.isNotEmpty())
        WhatsNew.close()
        assertFalse("not a second time", WhatsNew.showIfDue(context))
        assertNull(WhatsNew.shown)
        // Opened again from Settings, Updates.
        WhatsNew.open(context)
        assertNotNull(WhatsNew.shown)
    }

    @Test fun aVersionWithoutNotesShowsNothing() {
        assertFalse(WhatsNew.showIfDue(context))
        assertNull(WhatsNew.shown)
        WhatsNew.open(context)
        assertNull(WhatsNew.shown)
    }

    @Test fun brokenOrEmptyNotesShowNothing() {
        keep("{ not json")
        assertFalse(WhatsNew.showIfDue(context))
        context.getSharedPreferences("still", Context.MODE_PRIVATE).edit().remove("whatsnew-seen").commit()
        keep("""{"version":"0.8.0","new":[{"line":"no title"}],"changed":"nonsense"}""")
        assertFalse(WhatsNew.showIfDue(context))
        assertNull(WhatsNew.shown)
    }

    @Test fun olderNotesGoOnceANewVersionShowsItsOwn() {
        keep(File("src/test/resources/whatsnew-0.8.0.json").readText())
        keep(File("src/test/resources/whatsnew-0.8.0.json").readText(), code - 1)
        assertTrue(WhatsNew.showIfDue(context))
        assertFalse(WhatsNew.dir(context, code - 1).exists())
    }

    @Test fun mediaNamesStayInTheirFolder() {
        assertEquals("deck.jpg", WhatsNewNotes.mediaName("whatsnew/deck.jpg"))
        for (bad in listOf("../x.jpg", "whatsnew/x.exe", "whatsnew/", "whatsnew/.hidden.jpg")) assertNull(bad, WhatsNewNotes.mediaName(bad))
        // A picture missing on disk leaves the item as a row.
        val notes = WhatsNewNotes.parse("""{"version":"1","new":[{"title":"A","media":{"src":"whatsnew/none.jpg"}}]}""", File(context.filesDir, "nowhere"))!!
        assertNull(notes.new.single().media)
    }

    @Test fun theReleaseNotesForThisVersionAreWhole() {
        // release/whatsnew.json, as the release step publishes it: every picture it names is there, 16:10.
        val json = File("../../release/whatsnew.json").readText()
        val dir = File("../../release/whatsnew")
        for (src in WhatsNewNotes.mediaSources(json)) {
            val f = File(dir, WhatsNewNotes.mediaName(src)!!)
            assertTrue("$src is there", f.isFile)
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth > 0) assertEquals("$src is 16:10", 1.6, o.outWidth.toDouble() / o.outHeight, 0.02)
        }
        assertTrue("pictures stay small", dir.listFiles()!!.sumOf { it.length() } < 600_000)
    }
}
