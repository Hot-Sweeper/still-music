package app.still.music

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.io.File
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Updates (Updater.kt), against a throwaway home on this computer: up to date, Checking for at least
 * 600 ms, Update ready with What's new, damaged and foreign builds refused, installing by itself only when
 * nobody is using the app, the release source without a home, what a check sends, and the .part file
 * surviving a check.
 */
@RunWith(AndroidJUnit4::class)
@LooperMode(LooperMode.Mode.PAUSED)
class UpdaterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val current = BuildConfig.VERSION_CODE
    private lateinit var home: TestHome
    private lateinit var platform: FakePlatform

    /** A home serving a manifest and an APK, remembering every request. */
    class TestHome(root: String = "/app") : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<Pair<String, Map<String, List<String>>>>()
        @Volatile var manifest = "{}"
        @Volatile var apk = ByteArray(0)
        /** When set, the APK stops half way until it opens. */
        @Volatile var gate: CountDownLatch? = null
        val halfSent = CountDownLatch(1)
        /** Anything else it serves, by path (What's new and its pictures). */
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        /** Paths among [files] sent without their size up front (chunked). */
        val chunked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        init {
            server.createContext("/") { ex ->
                requests += ex.requestURI.toString() to ex.requestHeaders.toMap()
                when (ex.requestURI.path) {
                    "$root/still-music.json" -> {
                        val body = manifest.toByteArray()
                        ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
                    }
                    "$root/still-music.apk" -> {
                        ex.sendResponseHeaders(200, apk.size.toLong())
                        ex.responseBody.use { out ->
                            val half = apk.size / 2
                            out.write(apk, 0, half); out.flush()
                            halfSent.countDown()
                            gate?.await(10, TimeUnit.SECONDS)
                            out.write(apk, half, apk.size - half)
                        }
                    }
                    else -> files[ex.requestURI.path]?.let { body ->
                        ex.sendResponseHeaders(200, if (ex.requestURI.path in chunked) 0 else body.size.toLong()); ex.responseBody.use { it.write(body) }
                    } ?: run { ex.sendResponseHeaders(404, -1); ex.close() }
                }
            }
            server.executor = Executors.newCachedThreadPool()
            server.start()
        }

        val base get() = "http://127.0.0.1:${server.address.port}"
        override fun close() = server.stop(0)
    }

    class FakePlatform(private val pkg: String) : UpdatePlatform {
        var signers = setOf("still-key")
        var own = setOf("still-key")
        var allowed = true
        var unmetered = true
        var asked = 0
        val installed = mutableListOf<Release>()
        var apkCode = 0L
        override fun inspect(apk: File) = ApkFacts(pkg, apkCode, signers)
        override fun ownSigners() = own
        override fun canInstall() = allowed
        override fun askToAllow() { asked++ }
        override fun unmetered() = unmetered
        override fun ownApk(): File? = null
        override fun install(release: Release, file: File) { installed += release }
    }

    private val apkBytes = ByteArray(200_000) { (it * 31).toByte() }
    private val apkHash = Updates.sha256(apkBytes)

    private fun manifest(code: Int, notes: Any? = null, sha: String = apkHash, extra: JSONObject.() -> Unit = {}) =
        JSONObject().put("versionCode", code).put("versionName", "0.$code.0").put("sha256", sha).put("size", apkBytes.size)
            .apply { if (notes != null) put("notes", if (notes is List<*>) org.json.JSONArray(notes) else notes) }.apply(extra).toString()

    private fun updater(source: () -> String? = { "${home.base}/app/still-music.json" }, io: (() -> Unit) -> Unit = { it() }) =
        Updater(context, platform, io, source)

    private fun idle(ms: Long = 0) {
        val looper = shadowOf(Looper.getMainLooper())
        if (ms > 0) looper.idleFor(Duration.ofMillis(ms)) else looper.idle()
    }

    @Before fun setUp() {
        home = TestHome()
        home.apk = apkBytes
        platform = FakePlatform(context.packageName).apply { apkCode = (current + 1).toLong() }
        context.getSharedPreferences("still", Context.MODE_PRIVATE).edit().clear().commit()
        context.cacheDir.listFiles { f -> f.name.startsWith("update") }?.forEach { it.delete() }
        File(context.filesDir, "updates").deleteRecursively()
        File(context.filesDir, "whatsnew").deleteRecursively()
    }

    @After fun tearDown() = home.close()

    @Test fun upToDateAfterCheckingForAtLeast600ms() {
        home.manifest = manifest(current)
        val up = updater()
        assertTrue("Update by itself is on by default", up.auto)
        assertFalse("nothing checked at start", up.checked)
        up.checkNow()
        assertTrue("checking at once", up.checking)
        idle(599)
        assertTrue("Checking holds at least 600 ms", up.checking)
        assertFalse("not checked while it asks", up.checked)
        idle(1)
        assertFalse(up.checking)
        assertNull(up.available)
        assertFalse(up.unreachable)
        assertTrue("a check that answered: up to date", up.checked)
    }

    @Test fun unreachableSaysSo() {
        val up = updater(source = { "http://127.0.0.1:9/app/still-music.json" })
        up.checkNow()
        idle(600)
        assertFalse(up.checking)
        assertTrue(up.unreachable)
        assertNull(up.available)
        assertFalse("a check that failed never counts", up.checked)
    }

    @Test fun aQuietCheckCountsAsChecked() {
        home.manifest = manifest(current)
        val up = updater()
        assertFalse(up.checked)
        up.check()
        idle()
        assertTrue(up.checked)
    }

    @Test fun updateReadyWithWhatsNewThreeLinesAtMost() {
        home.manifest = manifest(current + 1, org.json.JSONArray(listOf("Crossfades follow the beat", "- Settings has one Updates group", "Faster search", "A fourth line", "")))
        val up = updater()
        up.useAuto(false)
        up.checkNow()
        idle(600)
        val r = up.available
        assertNotNull(r)
        assertEquals(current + 1, r!!.versionCode)
        assertEquals(listOf("Crossfades follow the beat", "Settings has one Updates group", "Faster search"), r.notes)
        assertEquals("${home.base}/app/still-music.apk", r.apk)
    }

    @Test fun notesAsOneTextAndOldManifestsWithoutNotes() {
        assertEquals(listOf("One", "Two"), Updates.notes(JSONObject().put("notes", "One\n\nTwo\n")))
        // The manifests homes publish today: versionCode, versionName, sha256, size, published. No notes, no apk.
        val old = JSONObject("""{"versionCode": ${current + 1}, "versionName": "0.7.1", "sha256": "AB12", "size": 5, "published": "2026-12-15T12:34:45+00:00"}""")
        val r = Updates.parse(old, current, "https://home.example:4747/app/still-music.json")!!
        assertEquals(emptyList<String>(), r.notes)
        assertEquals("https://home.example:4747/app/still-music.apk", r.apk)
        assertEquals("ab12", r.sha256)
        assertNull(Updates.parse(old, current + 1, "https://home.example:4747/app/still-music.json"))
        // A manifest may name its APK elsewhere, relative to itself.
        assertEquals("https://rel.example/b/still-music-15.apk", Updates.parse(JSONObject(old.toString()).put("apk", "b/still-music-15.apk"), current, "https://rel.example/still-music.json")!!.apk)
    }

    @Test fun downloadsQuietlyVerifiesAndWaitsWhileInUse() {
        home.manifest = manifest(current + 1, listOf("New"))
        val up = updater()
        up.cameToFront()
        up.check()
        idle()
        assertEquals(current + 1, up.ready?.versionCode)
        assertTrue(File(context.cacheDir, "update-${current + 1}.apk").isFile)
        assertEquals("never while the app is in front", 0, platform.installed.size)
    }

    @Test fun installsWhenLeftAndNothingPlays() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.cameToFront()
        up.check(); idle()
        up.left()
        assertEquals(1, platform.installed.size)
    }

    @Test fun waitsForTheMusicToStopThenAQuietWhile() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.cameToFront()
        up.playingChanged(true)
        up.check(); idle()
        up.left()
        assertEquals("never mid playback", 0, platform.installed.size)
        up.playingChanged(false)
        idle(Updates.QUIET_MS - 1000)
        assertEquals("a pause is not yet the end of listening", 0, platform.installed.size)
        up.playingChanged(true)
        idle(Updates.QUIET_MS)
        assertEquals("playing again cancels it", 0, platform.installed.size)
        up.playingChanged(false)
        idle(Updates.QUIET_MS)
        assertEquals(1, platform.installed.size)
    }

    @Test fun comingBackCancelsTheQuietInstall() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.cameToFront()
        up.check(); idle()
        up.playingChanged(true)
        up.left()
        up.playingChanged(false)
        up.cameToFront()
        idle(Updates.QUIET_MS * 2)
        assertEquals(0, platform.installed.size)
    }

    @Test fun inTheBackgroundCheckItInstallsAtOnceWhenQuiet() {
        // The app is not open (the background job): a verified build goes on right away.
        home.manifest = manifest(current + 1)
        val up = updater()
        up.check(); idle()
        assertEquals(1, platform.installed.size)
    }

    private fun whatsNewJson(version: String) = JSONObject().put("version", version).put("summary", "Better")
        .put("new", org.json.JSONArray().put(JSONObject().put("title", "Deck").put("line", "Covers lift").put("media", JSONObject().put("src", "whatsnew/deck.jpg").put("kind", "image").put("alt", "Deck"))))
        .put("changed", org.json.JSONArray().put(JSONObject().put("title", "Settings").put("was", "Old").put("now", "New")))
        .put("removed", org.json.JSONArray().put(JSONObject().put("title", "Line").put("line", "Gone"))).toString()

    @Test fun whatsNewComesWithTheUpdateAndStays() {
        home.manifest = manifest(current + 1)
        home.files["/app/whatsnew.json"] = whatsNewJson("0.${current + 1}.0").toByteArray()
        home.files["/app/whatsnew/deck.jpg"] = byteArrayOf(1, 2, 3)
        val up = updater()
        up.cameToFront()
        up.check(); idle()
        assertNotNull(up.ready)
        val dir = WhatsNew.dir(context, current + 1)
        assertTrue(File(dir, "whatsnew.json").isFile)
        assertTrue("its picture is kept beside it", File(dir, "deck.jpg").isFile)
        val notes = WhatsNew.current(context, current + 1)!!
        assertEquals("Deck", notes.new.single().title)
        assertEquals(File(dir, "deck.jpg"), notes.new.single().media?.file)
    }

    /** A home that does not say a picture's size up front cannot fill the phone with it: past 8 MB nothing is kept. */
    @Test fun whatsNewKeepsNoMoreThanItsLimit() {
        home.manifest = manifest(current + 1)
        home.files["/app/whatsnew.json"] = whatsNewJson("0.${current + 1}.0").toByteArray()
        home.files["/app/whatsnew/deck.jpg"] = ByteArray(9 * 1024 * 1024)
        home.chunked += "/app/whatsnew/deck.jpg"
        val up = updater()
        up.cameToFront()
        up.check(); idle()
        assertNotNull("the update goes on", up.ready)
        val dir = WhatsNew.dir(context, current + 1)
        assertFalse(File(dir, "deck.jpg").exists())
        assertFalse(File(dir.path + ".tmp", "deck.jpg").exists())
    }

    @Test fun aReleaseWithoutOrWithBrokenWhatsNewStillUpdates() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.cameToFront()
        up.check(); idle()
        assertNotNull("no whatsnew.json: the update goes on", up.ready)
        assertFalse(WhatsNew.dir(context, current + 1).exists())
        context.cacheDir.listFiles { f -> f.name.startsWith("update") }?.forEach { it.delete() }
        home.files["/app/whatsnew.json"] = "{ not json".toByteArray()
        val again = updater()
        again.cameToFront()
        again.check(); idle()
        assertNotNull("broken whatsnew.json: the update goes on", again.ready)
        assertNull(WhatsNew.current(context, current + 1))
        // Notes written for another version are left out.
        home.files["/app/whatsnew.json"] = whatsNewJson("9.9.9").toByteArray()
        again.keepWhatsNew(again.available!!)
        assertNull(WhatsNew.current(context, current + 1))
    }

    @Test fun theRuleItself() {
        assertTrue(Updates.mayInstall(auto = true, ready = true, inFront = false, playing = false))
        assertFalse(Updates.mayInstall(auto = true, ready = true, inFront = true, playing = false))
        assertFalse(Updates.mayInstall(auto = true, ready = true, inFront = false, playing = true))
        assertFalse(Updates.mayInstall(auto = false, ready = true, inFront = false, playing = false))
        assertFalse(Updates.mayInstall(auto = true, ready = false, inFront = false, playing = false))
    }

    @Test fun updateBySelfOffNeverDownloadsOrInstalls() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.useAuto(false)
        up.check(); idle()
        assertNotNull(up.available)
        assertNull(up.ready)
        up.left(); idle(Updates.QUIET_MS)
        assertEquals(0, platform.installed.size)
        assertTrue(home.requests.none { it.first.endsWith(".apk") })
        assertFalse("the switch is kept", updater().auto)
    }

    @Test fun meteredNetworkWaits() {
        platform.unmetered = false
        home.manifest = manifest(current + 1)
        val up = updater()
        up.check(); idle()
        assertNull(up.ready)
        assertTrue(home.requests.none { it.first.endsWith(".apk") })
    }

    @Test fun sha256MismatchIsRefused() {
        home.manifest = manifest(current + 1, sha = "0".repeat(64))
        val up = updater()
        up.check(); idle()
        assertEquals(UpdateProblem.Damaged, up.problem)
        assertNull(up.ready)
        assertFalse(File(context.cacheDir, "update-${current + 1}.apk").exists())
        assertFalse(File(context.cacheDir, "update-${current + 1}.apk.part").exists())
        up.left()
        assertEquals(0, platform.installed.size)
    }

    @Test fun signingKeyMismatchIsRefused() {
        platform.signers = setOf("someone-else")
        home.manifest = manifest(current + 1)
        val up = updater()
        up.check(); idle()
        assertEquals(UpdateProblem.WrongKey, up.problem)
        assertNull(up.ready)
        assertFalse(File(context.cacheDir, "update-${current + 1}.apk").exists())
        up.left()
        assertEquals(0, platform.installed.size)
        // A build that says it is another version than offered is refused the same way.
        platform.signers = setOf("still-key"); platform.apkCode = (current + 5).toLong()
        val again = updater()
        again.check(); idle()
        assertEquals(UpdateProblem.WrongKey, again.problem)
    }

    @Test fun signerRules() {
        assertTrue(Updates.sameSigner(setOf("a"), setOf("a")))
        assertTrue("a rotated key keeps the old one in its lineage", Updates.sameSigner(setOf("a"), setOf("a", "b")))
        assertFalse(Updates.sameSigner(setOf("a"), setOf("b")))
        assertFalse(Updates.sameSigner(setOf("a"), null))
        assertFalse(Updates.sameSigner(emptySet(), setOf("a")))
    }

    @Test fun installButtonAsksOnceForPermission() {
        platform.allowed = false
        home.manifest = manifest(current + 1)
        val up = updater()
        up.useAuto(false)
        up.check(); idle()
        up.installNow(); idle()
        assertEquals(UpdateProblem.Allow, up.problem)
        assertEquals(1, platform.asked)
        assertEquals(0, platform.installed.size)
        platform.allowed = true
        up.installNow(); idle()
        assertEquals(1, platform.installed.size)
    }

    @Test fun releaseSourceWithoutAHomeAndTheHomeWhenPaired() {
        val release = "https://ares.example.ts.net:4747/app/still-music.json"
        assertEquals(release, Updates.manifestUrl(paired = false, homeBase = null, release = release))
        assertEquals("a home seen once but not paired is not asked", release, Updates.manifestUrl(paired = false, homeBase = "https://old.example:4747", release = release))
        assertEquals("https://mine.example:4747/app/still-music.json", Updates.manifestUrl(paired = true, homeBase = "https://mine.example:4747/", release = release))
        assertNull(Updates.manifestUrl(paired = false, homeBase = null, release = ""))
        // An app without a home updates from its release source: here a second server, the home is never asked.
        TestHome("/rel").use { rel ->
            rel.manifest = manifest(current + 1); rel.apk = apkBytes
            val up = updater(source = { Updates.manifestUrl(false, home.base, "${rel.base}/rel/still-music.json") })
            up.check(); idle()
            assertEquals(current + 1, up.ready?.versionCode)
            assertTrue(rel.requests.any { it.first == "/rel/still-music.apk" })
            assertTrue(home.requests.isEmpty())
        }
        // Paired: the home.
        home.manifest = manifest(current + 1)
        val paired = updater(source = { Updates.manifestUrl(true, home.base, "http://127.0.0.1:9/never.json") })
        paired.checkNow(); idle(600)
        assertFalse(paired.unreachable)
        assertEquals(current + 1, paired.available?.versionCode)
    }

    @Test fun aCheckSendsNothingButNameAndVersion() {
        home.manifest = manifest(current + 1)
        val up = updater()
        up.check(); idle()
        assertTrue(home.requests.size >= 2)
        for ((uri, headers) in home.requests) {
            assertFalse("no query: $uri", uri.contains('?'))
            val names = headers.keys.map { it.lowercase() }.toSet()
            assertEquals("StillMusic/${BuildConfig.VERSION_NAME}", headers.entries.first { it.key.equals("User-Agent", true) }.value.single())
            assertTrue("only plain transport headers: $names", names.all { it in setOf("user-agent", "accept", "host", "connection", "accept-encoding", "cache-control", "pragma") })
        }
    }

    @Test fun thePartFileSurvivesACheck() {
        home.manifest = manifest(current + 1)
        home.gate = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        val up = updater(io = { pool.execute(it) })
        up.check()
        // The check's own work, then the quiet download it starts.
        val part = File(context.cacheDir, "update-${current + 1}.apk.part")
        val deadline = System.currentTimeMillis() + 10_000
        while (!home.halfSent.await(10, TimeUnit.MILLISECONDS) && System.currentTimeMillis() < deadline) idle()
        while (!part.exists() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("downloading into the part file", part.exists())
        // A check while the download runs (the app coming back to front) must leave it alone.
        updater().fetch("${home.base}/app/still-music.json")
        assertTrue("the .part survives a check", part.exists())
        home.gate!!.countDown()
        while (up.ready == null && System.currentTimeMillis() < deadline) { idle(); Thread.sleep(10) }
        assertEquals(current + 1, up.ready?.versionCode)
        assertTrue(File(context.cacheDir, "update-${current + 1}.apk").isFile)
        pool.shutdownNow()
    }

    @Test fun oldDownloadsAreTidiedWhenNothingRuns() {
        val stale = File(context.cacheDir, "update-3.apk").apply { writeText("old") }
        home.manifest = manifest(current)
        updater().fetch("${home.base}/app/still-music.json")
        assertFalse(stale.exists())
    }

    @Test fun thePreviousBuildIsKeptAndShown() {
        val kept = File(context.filesDir, "updates").apply { mkdirs() }
        File(kept, "previous.apk").writeBytes(apkBytes)
        File(kept, "previous.json").writeText(JSONObject().put("versionCode", current - 1).put("versionName", "0.6.9").toString())
        assertEquals(KeptBuild(current - 1, "0.6.9"), updater().previous)
        // A copy made for an update that never installed is this build, not a previous one.
        File(kept, "previous.json").writeText(JSONObject().put("versionCode", current).put("versionName", BuildConfig.VERSION_NAME).toString())
        assertNull(updater().previous)
    }
}
