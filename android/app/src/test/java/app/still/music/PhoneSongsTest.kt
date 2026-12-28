package app.still.music

import app.still.kit.*
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.Page
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin

/**
 * Add songs from this phone (Library, +; PhoneSongs, OwnSongs.addFile): the third item in the + sheet opens the
 * system's picker for audio, and each picked file joins the library with its tags, is kept for the home and is
 * sent there by the same PUT /api/songs/<id> as a song a plugin kept. Shots: STILL_MUSIC_SHOTS/phone-songs.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
class PhoneSongsTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var ui: Ui
    private lateinit var lib: Library
    private val app get() = StillMusicApp.instance
    private val dir = (System.getProperty("still.shots") ?: "build/shots") + "/phone-songs"
    private val picked = File(System.getProperty("java.io.tmpdir"), "still-picked-${System.nanoTime()}")

    /** Stands in for the system: records what was launched, answers with what a test picks. */
    private val launched = CopyOnWriteArrayList<Intent>()
    private var request = -1
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            launched += contract.createIntent(app, input)
            request = requestCode
        }
    }

    @Before fun setUp() {
        lib = Fixtures.load()
        OwnSongs.reset()
        OwnSongs.tagsOf = { OwnSongs.FileTags() }
        Toasts.dismiss()
        Sound.useHaptics(false)
        picked.mkdirs()
        File(dir).mkdirs()
    }

    @After fun tearDown() {
        OwnSongs.tagsOf = { OwnSongs.FileTags() }
        OwnSongs.reset()
        Toasts.dismiss()
        Sound.useTheme("oled")
        picked.deleteRecursively()
    }

    /* ------------------------------------------------------------ fixtures */

    /** A small real WAV: 16-bit mono at 8 kHz, a sine at [hz] (each pitch a different file) lasting [seconds]. */
    private fun wav(name: String, seconds: Double = 2.0, hz: Double = 440.0): Uri {
        val rate = 8000
        val n = (rate * seconds).toInt()
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort((sin(2 * PI * hz * i / rate) * 8000).toInt().toShort())
        val f = File(picked, name).apply { writeBytes(b.array()) }
        return Uri.fromFile(f)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Runs a pick through PhoneSongs to its end, as the picker's answer would. */
    private fun add(vararg uris: Uri): Int {
        var added = -1
        PhoneSongs.add(uris.toList()) { added = it }
        val until = System.currentTimeMillis() + 10_000
        do { idle(); Thread.sleep(5) } while (PhoneSongs.busy && System.currentTimeMillis() < until)
        idle()
        assertFalse(PhoneSongs.busy)
        return added
    }

    private fun track(title: String) = lib.now.tracks.firstOrNull { it.title == title }

    /* ------------------------------------------------------------ the import */

    @Test fun aPickedSongJoinsTheLibraryWithItsTags() {
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4)
        OwnSongs.tagsOf = { OwnSongs.FileTags("Harbor Lights", "Mara Vale", "Low Tide Sessions", 0.0, cover) }
        val before = lib.now.tracks.size
        assertEquals(1, add(wav("harbor.wav")))
        assertEquals(before + 1, lib.now.tracks.size)
        val t = track("Harbor Lights")!!
        assertEquals("Mara Vale", t.artist)
        assertEquals("Low Tide Sessions", t.album)
        // A WAV's length comes from its header when the tags give none.
        assertEquals(2.0, t.duration, 0.01)
        assertEquals("WAV", t.format)
        assertEquals("Mara Vale - Harbor Lights.wav", t.file)
        assertTrue(t.hasCover)
        assertArrayEquals(cover, File(Mirror.covers, t.id).readBytes())
        // The file is in the phone's own library, kept for the home.
        assertNotNull(Mirror.localFile(t.id, t.ext))
        assertTrue(OwnSongs.has(t.id))
        assertEquals(setOf(t.id), OwnSongs.unsent())
        // Nothing is left half copied.
        assertTrue(File(app.filesDir, "own-tmp").listFiles().isNullOrEmpty())
        assertEquals("Added 1 song", Toasts.shown?.text)
    }

    @Test fun withoutTagsTheFileNameIsTheTitle() {
        assertEquals(1, add(wav("Rain on the window.wav", hz = 523.0)))
        val t = track("Rain on the window")
        assertNotNull(t)
        assertEquals("", t!!.artist)
        assertEquals("Rain on the window.wav", t.file)
        assertFalse(t.hasCover)
    }

    @Test fun aSongTheLibraryHasIsSkippedAndCounted() {
        // The same file twice in one pick, and a song the library has (Night Drive, 3:34) under other bytes.
        val first = wav("song.wav", hz = 330.0)
        OwnSongs.tagsOf = { f -> if (f.length() > 40_000) OwnSongs.FileTags("Night Drive", "Neon Harbor", "Coastline", 214.5) else OwnSongs.FileTags("Glass Bells", "Juno Park") }
        val nightDrive = wav("night drive.wav", seconds = 3.0, hz = 262.0)
        val before = lib.now.tracks.size
        assertEquals(1, add(first, first, nightDrive))
        assertEquals(before + 1, lib.now.tracks.size)
        assertNotNull(track("Glass Bells"))
        assertEquals(1, lib.now.tracks.count { it.title == "Night Drive" })
        assertEquals("Added 1 song. 2 were already in your library", Toasts.shown?.text)
        // Picked again later: still the one copy.
        assertEquals(0, add(wav("song again.wav", hz = 330.0)))
        assertEquals("No songs added. 1 was already in your library", Toasts.shown?.text)
    }

    @Test fun theSameTitleAtAnotherLengthIsAnotherRecording() {
        val fixture = lib.now.byId.getValue("night-drive")
        assertTrue(OwnSongs.sameSong(fixture, "Night Drive", "Neon Harbor", 213.0))
        assertFalse(OwnSongs.sameSong(fixture, "Night Drive", "Neon Harbor", 290.0))
        assertFalse(OwnSongs.sameSong(fixture, "Night Drive (Live)", "Neon Harbor", 214.0))
        assertFalse(OwnSongs.sameSong(fixture, "Night Drive", "", 0.0))
    }

    @Test fun aFileThatIsNoSongIsCountedAndLeftOut() {
        val text = Uri.fromFile(File(picked, "notes.mp3").apply { writeText("Not a song at all, only words in a file.") })
        val empty = Uri.fromFile(File(picked, "empty.wav").apply { writeBytes(ByteArray(0)) })
        val gone = Uri.fromFile(File(picked, "never there.flac"))
        val before = lib.now.tracks.size
        assertEquals(1, add(text, wav("ok.wav", hz = 600.0), empty, gone))
        assertEquals(before + 1, lib.now.tracks.size)
        assertEquals("Added 1 song. 3 are not song files Still can play", Toasts.shown?.text)
        assertTrue(File(app.filesDir, "own-tmp").listFiles().isNullOrEmpty())
        assertEquals(1, Mirror.songs.listFiles()!!.count { OwnSongs.has(it.name.substringBefore('.')) })
    }

    @Test fun theToastSaysWhatHappened() {
        assertEquals("Added 3 songs. 1 was already in your library. 1 is not a song file Still can play",
            PhoneSongs.summary(3, 1, 1, home = true))
        // No home yet: the songs stay here and go there later (OwnSongs.send after the first sync).
        assertEquals("Added 2 songs. They stay on this phone and go to your home once you connect one", PhoneSongs.summary(2, 0, 0, home = false))
        assertEquals("Added 1 song. It stays on this phone and goes to your home once you connect one", PhoneSongs.summary(1, 0, 0, home = false))
        assertEquals("No songs added. 2 are not song files Still can play", PhoneSongs.summary(0, 0, 2, home = false))
    }

    @Test @Config(qualifiers = "de-rDE-w412dp-h915dp-xxhdpi")
    fun theToastInGerman() {
        assertEquals("3 Songs hinzugefügt. 1 war schon in deiner Mediathek. 1 ist keine Musikdatei, die Still abspielen kann",
            PhoneSongs.summary(3, 1, 1, home = true))
        assertEquals("1 Song hinzugefügt. Er bleibt auf diesem Handy und kommt zu deinem Zuhause, sobald du eins verbindest",
            PhoneSongs.summary(1, 0, 0, home = false))
    }

    @Test fun aPickedSongGoesHomeByTheUsualUpload() {
        OwnSongs.tagsOf = { OwnSongs.FileTags("Harbor Lights", "Mara Vale", "Low Tide Sessions") }
        add(wav("harbor.wav"))
        val t = track("Harbor Lights")!!
        // A home that takes the song, as server/home.mjs does: PUT /api/songs/<id>, the file as the body, its words in X-Still-Meta.
        val got = CopyOnWriteArrayList<Triple<String, JSONObject, Int>>()
        val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        home.createContext("/api/songs/") { x ->
            val body = x.requestBody.readBytes()
            val meta = JSONObject(String(java.util.Base64.getDecoder().decode(x.requestHeaders.getFirst("X-Still-Meta"))))
            got += Triple("${x.requestMethod} ${x.requestURI.path} ${x.requestHeaders.getFirst("Authorization")}", meta, body.size)
            val answer = """{"id":"${t.id}"}""".toByteArray()
            x.sendResponseHeaders(201, answer.size.toLong()); x.responseBody.use { it.write(answer) }
        }
        home.start()
        try {
            OwnSongs.send("http://127.0.0.1:${home.address.port}", "secret")
            val until = System.currentTimeMillis() + 10_000
            while (OwnSongs.unsent().isNotEmpty() && System.currentTimeMillis() < until) { idle(); Thread.sleep(10) }
            assertEquals(emptySet<String>(), OwnSongs.unsent())
        } finally { home.stop(0) }
        val (call, meta, size) = got.single()
        assertEquals("PUT /api/songs/${t.id} Bearer secret", call)
        assertEquals("Harbor Lights", meta.getString("title"))
        assertEquals("Mara Vale", meta.getString("artist"))
        assertEquals("Low Tide Sessions", meta.getString("album"))
        assertEquals("Mara Vale - Harbor Lights.wav", meta.getString("file"))
        assertEquals(2.0, meta.getDouble("duration"), 0.01)
        // A file of its own: no source id for the home to match it by.
        assertFalse(meta.has("prefix"))
        assertEquals(File(Mirror.songs, "${t.id}.wav").length().toInt(), size)
        // Sent, it is still this phone's own (the mirror never deletes it) and still in the library.
        assertTrue(OwnSongs.has(t.id))
        assertNotNull(lib.now.byId[t.id])
    }

    /* ------------------------------------------------------------ the sheet */

    private fun show(theme: String = "oled") {
        Sound.useTheme(theme)
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }) { StillMusicUi(FakeDeck(), lib, theme) { ui = it } }
        }
        settle()
        rule.runOnIdle { ui.select(Page.Library) }
        settle()
    }

    private fun settle(ms: Long = 900) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun sheet(theme: String, lang: String, plus: String, items: List<String>) {
        show(theme)
        rule.onNodeWithContentDescription(plus).performClick()
        settle()
        for (item in items) rule.onNodeWithText(item).assertIsDisplayed()
        rule.onRoot().captureRoboImage("$dir/sheet-$lang-$theme.png")
    }

    @Test fun theSheetOffersSongsFromThisPhone() {
        sheet("oled", "en", "Add playlists or songs", listOf("New playlist", "Bring your music over", "Add songs from this phone"))
        OwnSongs.tagsOf = { OwnSongs.FileTags("Harbor Lights", "Mara Vale") }
        rule.onNodeWithText("Add songs from this phone").performClick()
        settle()
        // The system's picker: documents, audio only, several at once; the sheet has gone.
        val asked = launched.single()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.action)
        assertEquals(listOf("audio/*"), asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.toList())
        assertTrue(asked.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertFalse(ui.adding)
        // The person picks a song: it joins the library and a toast counts it.
        rule.runOnIdle { registry.dispatchResult(request, listOf(wav("harbor.wav"))) }
        val until = System.currentTimeMillis() + 10_000
        while (PhoneSongs.busy && System.currentTimeMillis() < until) { settle(50); Thread.sleep(5) }
        settle()
        assertNotNull(track("Harbor Lights"))
        assertEquals("Added 1 song", Toasts.shown?.text)
        rule.onRoot().captureRoboImage("$dir/added-en-oled.png")
    }

    @Test fun aClosedPickerAddsNothing() {
        show()
        rule.onNodeWithContentDescription("Add playlists or songs").performClick()
        settle()
        rule.onNodeWithText("Add songs from this phone").performClick()
        settle()
        val before = lib.now.tracks.size
        rule.runOnIdle { registry.dispatchResult(request, emptyList<Uri>()) }
        settle()
        assertFalse(PhoneSongs.busy)
        assertEquals(before, lib.now.tracks.size)
        assertNull(Toasts.shown)
    }

    @Test fun theSheetLight() = sheet("light", "en", "Add playlists or songs", listOf("New playlist", "Bring your music over", "Add songs from this phone"))

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xxhdpi")
    fun theSheetGerman() = sheet("dark", "de", "Playlists oder Songs hinzufügen", listOf("Neue Playlist", "Hol deine Musik rüber", "Songs vom Handy hinzufügen"))
}
