// The looks Still brings along, on the Packs page: the twin of ui/packs/test/looks.test.mjs. Two packs of the
// marketplace stand in for the real ones, made ready by the real generator (kit/pack/themes.mjs) in a folder of
// their own; skipped where the marketplace or node is not beside this kit (an app's copy).
package app.still.kit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.kit.packs.Json
import app.still.kit.packs.MemoryPackStore
import app.still.kit.packs.StillPacks
import app.still.kit.packs.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w384dp-h1500dp-xhdpi")
class LooksTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun words(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private fun many(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
    /** Its cards in the list; a tile says its name another way. */
    private fun cards(name: String) = rule.onAllNodes(hasText(name)).fetchSemanticsNodes().size
    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
    private fun tiles() = rule.onAllNodes(radio).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single()?.substringBefore('.') }
    private fun chosen() = rule.onAllNodes(radio and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single()?.substringBefore('.') }
    private fun press(name: String) { rule.onAllNodes(radio and hasContentDescription(name, substring = true)).onFirst().performScrollTo().performClick() }
    private lateinit var toasts: StillToasts
    /** What comes from another thread lands on the main one, which only runs when the test lets it. */
    private fun until(done: () -> Boolean) = rule.waitUntil(20_000) { rule.waitForIdle(); done() }

    /** Reads never happen on the main thread: a look is a whole pack, checked. */
    private fun from(dir: File, first: (String) -> Unit = {}) = LookFiles { name ->
        assertNotEquals("off the main thread", Looper.getMainLooper(), Looper.myLooper())
        first(name)
        File(dir, name).takeIf { it.isFile }?.readBytes()
    }
    private fun packs(files: LookFiles, lang: String = "en") = PacksState(StillPacks("still-test", form = "phone", lang = lang), rule.activity).apply { looks.dispose(); looks = BundledLooks(this, files) }

    private fun page(packs: PacksState) {
        rule.setContent {
            StillThemed("oled", packs.look, packs.font, packs) {
                toasts = rememberStillToasts()
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PacksPage(packs, toasts, market = null) }
            }
        }
        until { packs.looks.list != null }
        rule.waitForIdle()
    }
    private fun wear(packs: PacksState, name: String, id: String?) {
        press(name)
        until {
            toasts.shown?.text?.takeIf { it.startsWith(words(R.string.still_looks_failed, name)) }?.let { throw AssertionError(it) }
            packs.engine.firstOn(::isLook) == id && packs.looks.chosen() == id
        }
        rule.waitForIdle()
    }

    @Test fun aPressPutsOneOnInThePlaceOfTheOneBefore() {
        val packs = packs(from(made))
        fun order() = packs.engine.list().map { it.name }
        assertTrue(packs.engine.addManifest(Json.parse("""{"format":1,"id":"org.test.moss","name":"Moss","version":"1.0.0","author":"Example","look":[{"motion":{"hover":120}}]}""").obj()).ok)
        page(packs)
        assertEquals("Still first, and it is the one in use", listOf("Still", "Ember", "Ink") to listOf("Still"), tiles() to chosen())
        assertEquals("nothing of them in the list yet", listOf("Moss", "Base", "Still"), order())
        val accent = packs.look.oled.accent

        wear(packs, "Ember", "still.theme.ember")
        assertEquals(listOf("Ember"), chosen())
        assertNotEquals("the page has its colours", accent, packs.look.oled.accent)
        assertEquals("the one in use has its card, with its options", 1, cards("Ember"))
        packs.engine.setOption("still.theme.ember", "corners", 1.0)
        rule.runOnUiThread { packs.engine.move("still.theme.ember", 1) }
        rule.waitForIdle()

        wear(packs, "Ink", "still.theme.ink")
        assertEquals(listOf("Ink"), chosen())
        assertEquals("in its place", listOf("Moss", "Ink", "Ember", "Base", "Still"), order())
        assertEquals("the one before is a tile again and no second card", 0 to 1, cards("Ember") to cards("Ink"))

        wear(packs, "Still", null)
        assertEquals(listOf("Still"), chosen())
        assertEquals(0 to 0, cards("Ember") to cards("Ink"))
        assertEquals(accent, packs.look.oled.accent)

        wear(packs, "Ember", "still.theme.ember")
        assertEquals("with the person's own choices", 1.0, packs.engine.options("still.theme.ember").first { it.key == "corners" }.value)
    }

    @Test fun aNewerOneThatCameWithTheAppTakesItsPlaceQuietly() {
        val packs = packs(from(made))
        page(packs)
        wear(packs, "Ember", "still.theme.ember")
        packs.engine.setOption("still.theme.ember", "corners", 1.25)
        assertEquals("1.0.1", packs.engine.row("still.theme.ember")!!.version)
        rule.runOnUiThread { toasts.dismiss(); packs.looks.dispose(); packs.looks = BundledLooks(packs, from(newer)); packs.looks.load() }
        until { packs.looks.list != null }
        // The page asks by itself when it opens; asked twice it is still put on once.
        rule.runOnUiThread { packs.looks.freshen(); packs.looks.freshen() }
        until { packs.engine.row("still.theme.ember")!!.version == "9.0.0" }
        rule.waitForIdle()
        assertEquals(listOf("Ember"), chosen())
        assertEquals("their choices stay", 1.25, packs.engine.options("still.theme.ember").first { it.key == "corners" }.value)
        assertNull("without a word", toasts.shown)
        assertEquals("the other stays away", null, packs.engine.row("still.theme.ink"))
    }

    @Test fun oneThatCannotBeReadSaysSoAndTheLastPressCounts() {
        val slow = CountDownLatch(1)
        var broken = true
        val packs = packs(LookFiles { name -> if (name == "ember.stillpack") { if (broken) return@LookFiles byteArrayOf(1, 2, 3); slow.await(20, TimeUnit.SECONDS) }; File(made, name).takeIf { it.isFile }?.readBytes() })
        page(packs)
        press("Ember")
        until { toasts.shown != null }
        rule.waitForIdle()
        assertTrue(toasts.shown!!.text, toasts.shown!!.text.startsWith(words(R.string.still_looks_failed, "Ember") + ". "))
        assertEquals("nothing changed", listOf("Still") to null, chosen() to packs.engine.row("still.theme.ember"))
        // Two presses in one breath: the second one stays, whichever comes first.
        broken = false
        press("Ember")
        rule.waitForIdle()
        assertEquals("the ring is there at once", listOf("Ember"), chosen())
        wear(packs, "Ink", "still.theme.ink")
        slow.countDown()
        Thread.sleep(500)
        rule.waitForIdle()
        assertEquals(listOf("Ink") to null, chosen() to packs.engine.row("still.theme.ember"))
    }

    /** Pressed, another one, and the first again, while it still comes: its file is kept, so it is there after the next start too. */
    @Test fun pressedTwiceWithAnotherBetweenItStays() {
        val slow = CountDownLatch(1)
        val store = MemoryPackStore()
        val packs = PacksState(StillPacks("still-test", form = "phone", store = store), rule.activity)
        packs.looks.dispose()
        packs.looks = BundledLooks(packs, from(made) { if (it == "ember.stillpack") slow.await(20, TimeUnit.SECONDS) })
        page(packs)
        for (name in listOf("Ember", "Ink", "Ember")) { press(name); rule.waitForIdle() }
        slow.countDown()
        until { packs.engine.firstOn(::isLook) == "still.theme.ember" }
        Thread.sleep(300)
        rule.waitForIdle()
        assertEquals(listOf("Ember"), chosen())
        assertNull("no word about the one nobody wanted", toasts.shown)
        assertEquals("only its file is kept", setOf(packs.engine.row("still.theme.ember")!!.fingerprint), store.packs.keys.toSet())
        assertEquals("after the next start", "still.theme.ember", StillPacks("still-test", form = "phone", store = store).firstOn(::isLook))
    }

    /** What somebody does while a newer version is on its way stays done. */
    private fun whileANewerOneComes(what: (StillPacks) -> Unit): PacksState {
        val slow = CountDownLatch(1)
        val packs = packs(from(made))
        page(packs)
        wear(packs, "Ember", "still.theme.ember")
        rule.runOnUiThread { packs.looks.dispose(); packs.looks = BundledLooks(packs, from(newer) { if (it == "ember.stillpack") slow.await(20, TimeUnit.SECONDS) }); packs.looks.load() }
        until { packs.looks.list != null }
        rule.runOnUiThread { packs.looks.freshen(); what(packs.engine) }
        slow.countDown()
        Thread.sleep(500)
        rule.waitForIdle()
        assertNull(packs.engine.firstOn(::isLook))
        assertEquals(listOf("Still"), chosen())
        assertNull(toasts.shown)
        return packs
    }
    @Test fun takenAwayWhileANewerOneComesItStaysAway() { assertNull(whileANewerOneComes { it.remove("still.theme.ember") }.engine.row("still.theme.ember")) }
    @Test fun takenOffWhileANewerOneComesItStaysOff() { assertEquals("1.0.1", whileANewerOneComes { it.setOn("still.theme.ember", false) }.engine.row("still.theme.ember")!!.version) }

    @Test fun oneThatHasNoTileHereHasItsCard() {
        val packs = packs(from(made))
        assertTrue(packs.engine.addManifest(Json.parse("""{"format":1,"id":"still.theme.later","name":"Later","version":"1.0.0","author":"Example","look":[{"motion":{"hover":120}}]}""").obj()).ok)
        packs.engine.setOn("still.theme.later", false)
        page(packs)
        assertEquals(1 to listOf("Still", "Ember", "Ink"), cards("Later") to tiles())
    }

    /** One that is off stands between two packs of the list, seen only as a tile: the cards still go where they are moved. */
    @Test fun theListMovesPastALookThatIsOff() {
        val packs = packs(from(made))
        val e = packs.engine
        fun add(id: String, name: String) = assertTrue(e.addManifest(Json.parse("""{"format":1,"id":"$id","name":"$name","version":"1.0.0","author":"Example","look":[{"motion":{"hover":120}}]}""").obj()).ok)
        add("org.test.c", "Dusk"); add("still.theme.ember", "Ember"); add("org.test.a", "Moss")
        e.setOn("still.theme.ember", false)
        page(packs)
        assertEquals(listOf("Moss", "Ember", "Dusk", "Base", "Still"), e.list().map { it.name })
        val down = words(R.string.still_packs_move_down)
        rule.onAllNodes(SemanticsMatcher("can move") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == down } }, useUnmergedTree = true)
            .fetchSemanticsNodes().first().config[SemanticsActions.CustomActions].first { it.label == down }.let { a -> rule.runOnUiThread { a.action() } }
        rule.waitForIdle()
        assertEquals("below the next card", listOf("Ember", "Dusk", "Moss", "Base", "Still"), e.list().map { it.name })
        assertEquals(1, many(words(R.string.still_packs_moved, "Moss", 2, 2)))
    }

    @Test fun anAppWithoutThemHasNoGroupAndTheirPacksAreCards() {
        val packs = packs(LookFiles { null })
        assertTrue(packs.engine.addManifest(Json.parse("""{"format":1,"id":"still.theme.ember","name":"Ember","version":"1.0.0","author":"Example","look":[{"motion":{"hover":120}}]}""").obj()).ok)
        packs.engine.setOn("still.theme.ember", false)
        page(packs)
        assertEquals(0 to 1, many(words(R.string.still_looks)) to cards("Ember"))
    }

    @Test fun twoTilesOrMoreBesideEachOther() {
        assertEquals(listOf(2, 2, 2, 3, 4), listOf(200.dp, 344.dp, 423.dp, 424.dp, 570.dp).map(::lookColumns))
        val word = LookWord(Path(), 10f, 500f, 1000f)
        fun near(what: String, scale: Float, x: Float, got: Pair<Float, Float>) { assertEquals(what, scale, got.first, 1e-4f); assertEquals(what, x, got.second, 1e-3f) }
        near("from its own left edge", 0.02f, -0.2f, word.place(20f, 100f, false))
        near("right to left it ends at the right one", 0.02f, 100f - 10.2f, word.place(20f, 100f, true))
        assertEquals("too long: as wide as there is room", 0.01f, word.place(20f, 5f, false).first)
    }

    /** What the app really brings (none until the designers' packs are there): each is whole, nothing in it is left out. */
    @Test fun theRealOnesAreWhole() {
        val packs = PacksState(StillPacks("still-test", form = "phone"), rule.activity)
        page(packs)
        val looks = packs.looks.list!!
        assumeTrue("no looks in this kit yet", looks.isNotEmpty())
        for (l in looks.filter { it.id != null }) {
            val r = packs.engine.add(rule.activity.assets.open("still-themes/${l.file}.stillpack").use { it.readBytes() }, "still")
            assertEquals(l.name, listOf(l.id, l.version, emptyList<String>()), listOf(r.id, packs.engine.row(l.id!!)!!.version, r.left.map { it.reason }))
            assertEquals("its tile shows what it does", packs.engine.look().let { StillLook.of(it) }.oled.canvas, l.look.oled.canvas)
            packs.engine.remove(l.id)
        }
    }

    /* ----- pictures, for a person to look at */
    private fun pictures(name: String, lang: String = "en") {
        val packs = packs(from(made), lang)
        var theme by mutableStateOf("oled")
        val rtl = "ar" in name
        rule.setContent {
            StillThemed(theme, packs.look, packs.font, packs) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    val t = LocalStill.current
                    Box(Modifier.fillMaxSize().background(t.canvas)) { Column(Modifier.verticalScroll(rememberScrollState())) { PacksPage(packs, rememberStillToasts(), market = null) } }
                }
            }
        }
        until { packs.looks.list != null }
        for (t in listOf("oled", "dark", "light")) {
            rule.runOnUiThread { theme = t }
            rule.waitForIdle()
            rule.runOnUiThread { shoot(rule.activity, "looks-$name-$t") }
        }
        press("Ink")
        until { packs.engine.firstOn(::isLook) != null }
        rule.waitForIdle()
        rule.runOnUiThread { shoot(rule.activity, "looks-$name-ink") }
    }
    @Test fun inEnglish() = pictures("en")
    @Test @Config(qualifiers = "+de") fun inGermanAndLargeLetters() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.6f)
        pictures("de", "de")
    }
    @Test fun fromRightToLeft() = pictures("ar")
    @Test @Config(sdk = [36], qualifiers = "w840dp-h1100dp-xhdpi") fun onAWideScreen() = pictures("wide")

    companion object {
        private val root = File(System.getProperty("still.fixtures") ?: ".").resolve("../../..").normalize()
        private val made by lazy { generate("1.0.1") }
        private val newer by lazy { generate("9.0.0") }

        private fun generate(version: String): File {
            val market = root.resolve("marketplace/packs")
            val maker = root.resolve("kit/pack/themes.mjs")
            assumeTrue("the marketplace is not beside this kit", market.resolve("ember").isDirectory && market.resolve("ink").isDirectory && maker.isFile)
            assumeTrue("node is not on this computer", try { ProcessBuilder("node", "--version").start().waitFor() == 0 } catch (_: Exception) { false })
            val tmp = Files.createTempDirectory("still-looks").toFile()
            Runtime.getRuntime().addShutdownHook(Thread { tmp.deleteRecursively() })
            val themes = tmp.resolve("themes")
            val out = tmp.resolve("out").apply { mkdirs() }
            for (name in listOf("ember", "ink")) {
                market.resolve(name).copyRecursively(themes.resolve(name))
                val file = themes.resolve(name).resolve("still-pack.json")
                val m = Json.parse(file.readText()).obj()
                m["id"] = "still.theme.$name"
                m["version"] = version
                // Ember's titles in a font of its own, so its name is drawn from outlines; Ink's in Inter.
                if (name == "ember") {
                    themes.resolve("ember/fonts").mkdirs()
                    root.resolve("android-kit/src/main/res/font/still_inter.ttf").copyTo(themes.resolve("ember/fonts/title.ttf"))
                    m["look"] = (m["look"] as List<*>) + mapOf("type" to mapOf("font" to "fonts/title.ttf"))
                }
                file.writeText(Json.stringify(m))
            }
            val script = "import fs from 'node:fs'; const { themeFiles } = await import(process.argv[1]); for (const [name, body] of themeFiles(process.argv[2], 'android')) if (name.startsWith('android/')) fs.writeFileSync(process.argv[3] + name.slice(7), body);"
            val run = ProcessBuilder("node", "--input-type=module", "-e", script, maker.toURI().toString(), themes.path, out.path).redirectErrorStream(true).start()
            val said = run.inputStream.bufferedReader().readText()
            assertEquals(said, 0, run.waitFor())
            assertEquals(said, setOf("index.json", "ember.stillpack", "ink.stillpack"), out.list()!!.toSet())
            return out
        }
    }
}
