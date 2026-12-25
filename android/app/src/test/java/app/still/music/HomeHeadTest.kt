package app.still.music

import app.still.kit.*
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.ui.MarkSeen
import app.still.music.audio.LevelRing
import app.still.music.ui.Page
import app.still.music.ui.Route
import app.still.music.ui.SearchSeen
import app.still.music.ui.StillMusicUi
import app.still.kit.Tactile
import app.still.kit.Tap
import app.still.music.ui.TestInsets
import app.still.music.ui.Ui
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun hasRole(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)
/** The mark beside the name: 36 dp of name, the mark 48/56 of it tall and 30/22 as wide as tall. */
private const val MARK_W = 36f * 48f / 56f * 30f / 22f

/**
 * Home's head (DESIGN.md, Phone app, Home), the computer's: Still Music's mark and name centred, the search pill with
 * Freeplay at its end under them, the gear quiet in the top corner, and the pull down that opens search out of the pill,
 * the way a finger does it, frame by frame on the test's clock. With STILL_MUSIC_SHOTS and Roborazzi's record switch,
 * the head at rest, Freeplay pressed, mid pull and every frame of a pull and of a tap are kept as pictures (homehead/).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class HomeHeadTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val deck = FakeDeck()
    private lateinit var ui: Ui
    private lateinit var view: View
    private val dir = System.getProperty("still.shots") ?: "build/shots"
    private val dp = 3f // xxhdpi

    @Before fun setUp() {
        Toasts.dismiss()
        Recent.set(listOf(Recent.Entry.song("satellites"), Recent.Entry.artist("Neon Harbor")))
        Web.searchHook = { Fixtures.found() }
        Web.warmHook = { }
        Sound.useHaptics(true)
        deck.currentId = "night-drive"; deck.durationMs = 214_000; deck.position = 74_000
        TestInsets.top = 48.dp
        LiveLevels.resetForTest()
        if (!LiveLevels.markLive) LiveLevels.useMark(true)
    }

    @After fun tearDown() { TestInsets.top = null; rule.mainClock.autoAdvance = true; LiveLevels.resetForTest(); if (!LiveLevels.markLive) LiveLevels.useMark(true) }

    private fun show(theme: String = "oled", layout: NavLayout = NavLayout.Swipe) {
        Nav.use(layout)
        val lib = Fixtures.load()
        rule.setContent { view = LocalView.current; StillMusicUi(deck, lib, theme) { ui = it } }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(3000) // the page dots fade
        rule.waitForIdle()
    }

    private fun draw() { rule.onRoot().captureToImage().width }
    private fun frame() { rule.mainClock.advanceTimeByFrame(); draw() }
    private fun name() = rule.onNode(isHeading() and hasText("Still Music"))
    private fun pill() = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot
    private fun heldMark() = MarkSeen.scales.toList()

    /* ------------------------------------------------------------------ the head */

    private fun width() = rule.onRoot().fetchSemanticsNode().size.width.toFloat()
    private fun freeplay() = rule.onNode(hasText("Freeplay") and hasRole(Role.Button))
    private fun gear() = rule.onNode(hasContentDescription("Settings") and hasRole(Role.Button))

    @Test fun homeIsHeadedByTheMarkAndStillMusicCentred() {
        show()
        // The name is the page's name: a heading, where "Home" was.
        val title = name().fetchSemanticsNode().boundsInRoot
        rule.onAllNodes(hasText("Home") and isHeading()).fetchSemanticsNodes().let { assertTrue("no Home heading: $it", it.isEmpty()) }
        // Mark and name centred together: the mark (42 dp and its 12 dp gap) before the name, so the name sits that much right of the middle.
        val brandLeft = title.left - (MARK_W + 12f) * dp
        assertEquals("brand centred: ${brandLeft / dp} .. ${title.right / dp} dp", width() / 2f, (brandLeft + title.right) / 2f, 3f * dp)
        // The logo is centred in a 52 dp row with 16 dp on either side vertically.
        assertEquals((48f + 16f + 26f) * dp, title.center.y, 1f)
        // The pill under it, 52 dp tall, the page's width less 16 dp a side.
        val p = pill()
        assertEquals((26f + 16f) * dp, p.top - title.center.y, 1f)
        assertEquals(52f * dp, p.height, 1f)
        assertEquals(16f * dp, p.left, 1f)
        assertEquals(width() - 16f * dp, p.right, 1f)
        // Freeplay at the pill's end: inside it, 36 dp, 8 dp from its right end, centred on its line.
        val f = freeplay().fetchSemanticsNode().boundsInRoot
        assertEquals(36f * dp, f.height, 1f)
        assertEquals(p.right - 8f * dp, f.right, 1f)
        assertEquals(p.center.y, f.center.y, 1f)
        // The shelves begin above the fold, well up the page.
        assertEquals(24f * dp, rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.top - p.bottom, 1f)
        // Drawn: five bars.
        draw()
        assertTrue(MarkSeen.scales.all { it > 0f })
    }

    @Config(qualifiers = "w320dp-h720dp-xxhdpi")
    @Test fun narrowPhoneKeepsTheGearClearOfTheName() {
        show()
        val title = name().fetchSemanticsNode().boundsInRoot
        assertFalse(gear().fetchSemanticsNode().boundsInRoot.overlaps(title))
        assertTrue(pill().top > title.bottom)
        shot("homehead-narrow-oled")
    }

    @Test fun theGearStaysReachableInTheTopCorner() {
        show()
        val title = name().fetchSemanticsNode().boundsInRoot
        val g = gear().fetchSemanticsNode().boundsInRoot
        // In the corner: at the right edge, under the status bar, above the name's line, never over the name.
        assertTrue("gear at the right: ${g.right / dp}", g.right > width() - 10f * dp)
        assertTrue("under the status bar: ${g.top / dp}", g.top >= 48f * dp - 1f)
        assertTrue("above the name's middle", g.center.y < title.center.y)
        assertFalse("clear of the name", g.overlaps(title))
        assertTrue("a 44 dp target", g.width >= 44f * dp - 1f)
        gear().performClick()
        rule.waitForIdle()
        assertEquals(Route.Settings, ui.stack(Page.Home).last())
    }

    @Test fun freeplayInThePillPlaysAndNeverOpensSearch() {
        show()
        val before = Playback.request
        freeplay().performClick()
        rule.waitUntil(3000) { deck.from == "Freeplay" || Toasts.shown != null }
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue("Freeplay started", Playback.request > before)
        assertEquals("Freeplay", deck.from)
        assertFalse("search stayed shut", ui.searching)
        assertEquals(0f, ui.searchK.value, 0.001f)
        assertEquals(listOf<Route>(Route.Home), ui.stack(Page.Home).toList())
    }

    @Test fun aTapOnThePillOpensSearchWithTheGlide() {
        show()
        val rest = pill()
        rule.mainClock.autoAdvance = false
        // On the words, away from Freeplay.
        rule.onRoot().performTouchInput { click(Offset(rest.left + 90f * dp, rest.center.y)) }
        val fields = mutableListOf<Float>(); val ks = mutableListOf<Float>(); val free = mutableListOf<Float>()
        for (i in 0 until 60) {
            frame()
            ks += ui.searchK.value
            fields += rule.onAllNodes(androidx.compose.ui.test.hasTestTag("searchField")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: Float.NaN
            free += SearchSeen.freeplay
            if (ui.searchK.value >= 1f && i > 3) break
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        println("tap frames: " + ks.indices.joinToString(" | ") { "k %.3f f %.1f fp %.2f".format(ks[it], fields[it], free[it]) })
        assertTrue(ui.searching)
        // One motion: the field leaves from the pill's own place and only rises, to just under the status bar.
        val first = fields.first { !it.isNaN() }
        assertEquals("starts on the pill", rest.top, first, 3f * dp)
        assertOneWay("field", fields, up = true)
        assertOneWay("progress", ks, up = false)
        assertEquals((48f + 6f) * dp, fields.last { !it.isNaN() }, 1f)
        // The field is the pill all the way: as wide and as tall. Freeplay goes along and fades out as it opens.
        val f = rule.onNode(androidx.compose.ui.test.hasTestTag("searchField")).fetchSemanticsNode().boundsInRoot
        assertEquals(rest.width, f.width, 1f)
        assertEquals(rest.height, f.height, 1f)
        assertTrue("Freeplay there at the start: $free", free.first { it >= 0f } > 0.5f)
        assertEquals(0f, free.last(), 0.001f)
        rule.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test fun talkBackReadsTheHead() {
        show()
        // The name is the page's heading; the pill is one button, Search, saying what it does; Freeplay its own button; the gear Settings.
        name().assertExists()
        val p = rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().minBy { it.boundsInRoot.top }
        val words = p.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text }
        assertTrue("the pill says what it is for: $words", words.contains("Search music"))
        assertTrue("Freeplay is not merged into the pill: $words", !words.contains("Freeplay"))
        freeplay().assertExists()
        gear().assertExists()
        // The picture of Freeplay the field carries is never read.
        assertEquals(1, rule.onAllNodes(hasText("Freeplay"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theMarkRestsAsTheLogoWhilePaused() {
        deck.playing = false
        show()
        draw()
        heldMark().forEach { assertEquals("paused: the logo itself", 1f, it, 0.001f) }
        // Time passes: still the logo, nothing moves.
        rule.mainClock.advanceTimeBy(2000); draw()
        heldMark().forEach { assertEquals(1f, it, 0.001f) }
    }

    @Test fun missingDeckOrMissingRemoteSessionKeepsTheWholeLogo() {
        deck.playing = false
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { deck.playing = true }
        repeat(30) {
            frame()
            heldMark().forEach { assertEquals(1f, it, 0f) }
        }
        rule.runOnUiThread {
            deck.playingOn = Device("desk", "Desk", "computer")
            songPcm()
        }
        repeat(30) {
            frame()
            heldMark().forEach { assertEquals(1f, it, 0f) }
        }
        assertEquals(0, LiveLevels.watching)
    }

    @Test fun reducedMotionKeepsTheWholeMarkEvenWithLiveAudio() {
        val cr = rule.activity.contentResolver
        val scale = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val before = android.provider.Settings.Global.getFloat(cr, scale, 1f)
        android.provider.Settings.Global.putFloat(cr, scale, 0f)
        try {
            deck.playing = false
            val step = songPcm()
            show()
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread { deck.playing = true }
            repeat(30) {
                step(); frame()
                heldMark().forEach { assertEquals(1f, it, 0f) }
            }
            assertEquals(0, LiveLevels.watching)
        } finally {
            android.provider.Settings.Global.putFloat(cr, scale, before)
        }
    }

    /** Bass and midrange in the actual PCM. */
    private fun songPcm(): () -> Unit {
        val ring = LevelRing()
        ring.tone(70, *(480..1520 step 80).toList().toIntArray())
        var pos = 0L
        LiveLevels.add(LiveLevels.Source(ring, { deck.playing }, { pos }))
        return { pos += 16 }
    }

    @Test fun theMarkFollowsTheMusicsLevels() {
        val step = songPcm()
        deck.playing = false
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { deck.playing = true }
        repeat(40) { step(); frame() }
        // Playing here: the mark asks for frames and each bar follows its band (loud bars tall, quiet ones down toward 40 %).
        assertEquals(1, LiveLevels.watching)
        val s = heldMark()
        assertTrue("loud bars tall, quiet ones low: $s", minOf(s[0], s[2]) > maxOf(s[1], s[3], s[4]) + 0.2f)
        s.forEach { assertTrue("within .4 and 1: $s", it >= 0.399f && it <= 1.001f) }
        // Paused: the mark settles into the logo, whole, nobody listens and the frames stop.
        rule.runOnUiThread { deck.playing = false }
        repeat(150) { frame() }
        heldMark().forEach { assertEquals("whole at rest", 1f, it, 0.01f) }
        assertEquals(0, LiveLevels.watching)
        val f = LiveLevels.frames
        rule.mainClock.advanceTimeBy(1000); draw()
        assertEquals("no frames at rest", f, LiveLevels.frames)
    }

    @Test fun logoThatMovesWithTheMusicOffStandsStill() {
        val step = songPcm()
        LiveLevels.useMark(false)
        deck.playing = false
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { deck.playing = true }
        repeat(60) { step(); frame() }
        // Off: neither the music nor the gentle loop moves it (the desktop's mark-still), and it listens to nothing.
        heldMark().forEach { assertEquals(1f, it, 0.001f) }
        assertEquals(0, LiveLevels.watching)
    }

    @Test fun twoTabsAndThreeTabsKeepTheHead() {
        show(layout = NavLayout.TwoTabs)
        name().assertExists()
        freeplay().assertExists()
        assertTrue(pill().top > name().fetchSemanticsNode().boundsInRoot.bottom)
        rule.runOnUiThread { ui.useLayout(NavLayout.ThreeTabs) }
        rule.waitForIdle()
        // With three tabs search is its own tab: no pill on Home, the name alone, centred, and Freeplay on its own under it.
        val title = name().fetchSemanticsNode().boundsInRoot
        assertEquals(width() / 2f, (title.left - (MARK_W + 12f) * dp + title.right) / 2f, 3f * dp)
        assertTrue(rule.onAllNodes(hasContentDescription("Search") and hasRole(Role.Button)).fetchSemanticsNodes().none { it.boundsInRoot.top < 300f * dp })
        val f = freeplay().fetchSemanticsNode().boundsInRoot
        assertEquals("Freeplay centred", width() / 2f, f.center.x, 2f * dp)
        assertTrue(f.top > title.bottom)
        gear().assertExists()
        val before = Playback.request
        freeplay().performClick()
        rule.waitForIdle()
        assertTrue(Playback.request > before)
    }

    /* ------------------------------------------------------------------ the pull */

    /** One frame of a pull as drawn: the page's offset, the pill's top on screen, the head's alpha, search's progress and field. */
    private data class Pulled(val page: Float, val pill: Float, val head: Float, val k: Float, val field: Float, val under: Float, val results: Float)

    private fun sample(): Pulled {
        draw()
        val f = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("searchField")).fetchSemanticsNodes().firstOrNull()
        return Pulled(SearchSeen.page, pillRest + SearchSeen.pill, SearchSeen.head, ui.searchK.value, f?.boundsInRoot?.top ?: Float.NaN, SearchSeen.under, SearchSeen.results)
    }
    private var pillRest = 0f

    private fun assertOneWay(what: String, values: List<Float>, up: Boolean) {
        val v = values.filter { !it.isNaN() }
        for (i in 1 until v.size) {
            val d = v[i] - v[i - 1]
            assertTrue("$what turned back at frame $i: ${v[i - 1]} -> ${v[i]} (all: ${v.map { "%.1f".format(it) }})", if (up) d <= 0.5f else d >= -0.5f)
        }
    }

    @Test fun thePullFollowsTheFingerArmsOnceAndOpensInOneMotion() {
        show()
        pillRest = pill().top
        val arm = Tactile.constant(Tap.Arm)
        val disarm = Tactile.constant(Tap.Disarm)
        var arms = 0; var disarms = 0
        fun look() {
            when (shadowOf(view).lastHapticFeedbackPerformed()) { arm -> arms++; disarm -> disarms++ }
            view.performHapticFeedback(-1)
        }
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        val frames = mutableListOf<Pulled>()
        val finger = mutableListOf<Float>()
        rule.onRoot().performTouchInput { down(start) }
        frames += sample(); finger += 0f
        // 10 dp a frame, slowly enough to be a drag (600 dp/s), to 100 dp: past the threshold (44 dp of page, 75 of finger).
        for (i in 1..10) {
            rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, 10f * dp * i)) }
            frame(); look()
            frames += sample(); finger += 10f * dp * i
        }
        val lift = frames.size - 1
        rule.onRoot().performTouchInput { advanceEventTime(16); up() }
        for (i in 0 until 60) { frame(); look(); frames += sample(); if (frames.last().k >= 1f) break }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        println("pull frames: " + frames.joinToString(" | ") { "p %.1f pill %.1f h %.2f k %.3f f %.1f u %.1f r %.1f".format(it.page, it.pill, it.head, it.k, it.field, it.under, it.results) })

        // The page follows the finger from its first step past the touch slop: three quarters of each step at first (the
        // rubber band's c), heavier on, never ahead of it.
        val pulled = frames.subList(0, lift + 1)
        val moved = pulled.indexOfFirst { it.page > 0f }
        assertTrue("page moves with the first step (a frame later at most): $moved", moved in 1..2)
        val step = pulled[moved + 1].page - pulled[moved].page
        assertTrue("follows at first: ${step / dp} dp for 10", step >= 0.6f * 10f * dp && step <= 10f * dp)
        pulled.forEachIndexed { i, f -> assertTrue("never ahead of the finger", f.page <= finger[i] + 1f) }
        assertOneWay("page pulled", pulled.map { it.page }, up = false)
        // The pill rises toward the field's place while the head steps aside.
        assertOneWay("pill rising", pulled.map { it.pill }, up = true)
        assertTrue("pill rose: ${(pillRest - pulled.last().pill) / dp} dp", pillRest - pulled.last().pill > 15f * dp)
        assertOneWay("head stepping aside", pulled.map { it.head }, up = true)
        assertEquals("head gone at the threshold", 0f, pulled.last().head, 0.01f)
        // One tick on the way (Android's threshold tick), none back, none on the release.
        assertEquals(1, arms)
        assertEquals(0, disarms)

        // Let go: one motion on. The field rises out of the pill from where it was, the results rise into place, the page
        // under search only goes on down (it never springs back up while it can be seen).
        val after = frames.subList(lift + 1, frames.size)
        assertTrue(ui.searching)
        assertEquals(1f, ui.searchK.value, 0.001f)
        rule.onNode(hasSetTextAction()).assertIsFocused()
        assertOneWay("progress", after.map { it.k }, up = false)
        assertOneWay("field opening", after.map { it.field }, up = true)
        assertOneWay("results opening", after.map { it.results }, up = true)
        assertOneWay("page under search", after.filter { it.k < 0.999f }.map { it.page + it.under }, up = false)
        val first = after.first { !it.field.isNaN() }
        assertEquals("field starts on the pill", pulled.last().pill, first.field, 4f * dp)
        // It lands just under the status bar (48 dp here), 6 dp down.
        assertEquals((48f + 6f) * dp, after.last().field, 1f)
    }

    @Test fun aShortPullGoesBackWithoutATick() {
        show()
        pillRest = pill().top
        val arm = Tactile.constant(Tap.Arm)
        var arms = 0
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        for (i in 1..6) {
            rule.onRoot().performTouchInput { advanceEventTime(40); moveTo(start + Offset(0f, 10f * dp * i)) }
            frame(); if (shadowOf(view).lastHapticFeedbackPerformed() == arm) arms++
        }
        rule.onRoot().performTouchInput { advanceEventTime(40); up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        draw()
        assertEquals(0, arms)
        assertFalse(ui.searching)
        assertEquals(0f, SearchSeen.page, 0.5f)
        assertEquals(1f, SearchSeen.head, 0.001f)
        assertEquals(pillRest, pill().top, 0.5f)
    }

    @Test fun aFlickDownOpensShortOfTheThreshold() {
        show()
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        // 40 dp in 40 ms, leaving at 1200 dp/s: short of the threshold, fast enough to open.
        rule.onRoot().performTouchInput { swipeWithVelocity(start, start + Offset(0f, 40f * dp), endVelocity = 1200f * dp, durationMillis = 40) }
        rule.waitForIdle()
        assertTrue(ui.searching)
    }

    /* ------------------------------------------------------------------ scrolling stays scrolling */

    private fun homeList() = rule.onNodeWithText("Recently played")

    @Test fun aScrollOfHomeNeverOpensSearch() {
        show()
        val h = rule.onRoot().fetchSemanticsNode().size.height.toFloat()
        // Down the page first.
        rule.onRoot().performTouchInput { swipe(Offset(centerX, h * 0.7f), Offset(centerX, h * 0.2f), 500) }
        rule.waitForIdle()
        assertTrue("scrolled away from the top", rule.onAllNodes(isHeading() and hasText("Still Music")).fetchSemanticsNodes().isEmpty() || name().fetchSemanticsNode().boundsInRoot.top < 0f)
        // One long slow drag back up the list, well past the top: it scrolls to the top and stops there.
        rule.mainClock.autoAdvance = false
        var most = 0f
        val from = Offset(rule.onRoot().fetchSemanticsNode().size.width / 2f, h * 0.25f)
        rule.onRoot().performTouchInput { down(from) }
        for (i in 1..50) {
            rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(from + Offset(0f, i * 12f * dp)) }
            frame(); most = maxOf(most, SearchSeen.page)
        }
        rule.onRoot().performTouchInput { advanceEventTime(16); up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("the page never pulled", 0f, most, 0.5f)
        assertFalse(ui.searching)
        name().assertExists()
        // A fling down the list that hits the top: no pull either.
        rule.onRoot().performTouchInput { swipe(Offset(centerX, h * 0.7f), Offset(centerX, h * 0.2f), 500) }
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipeWithVelocity(Offset(centerX, h * 0.3f), Offset(centerX, h * 0.7f), endVelocity = 4000f * dp, durationMillis = 80) }
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        assertFalse(ui.searching)
        // From the top, a new touch pulls as always.
        homeList().performTouchInput { swipe(center, center + Offset(0f, 150f * dp), 600) }
        rule.waitForIdle()
        assertTrue(ui.searching)
        assertEquals(listOf<Route>(Route.Home, Route.Find), ui.stack(Page.Home).toList())
    }

    /* ------------------------------------------------------------------ pictures */

    private fun shot(name: String) = rule.onRoot().captureRoboImage("$dir/homehead/$name.png")

    private fun midPull(theme: String) {
        deck.playing = true
        show(theme)
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(start) }
        for (i in 1..6) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, 9f * dp * i)) }; frame() }
        rule.mainClock.advanceTimeBy(64)
        shot("homehead-mid-pull-$theme")
        for (i in 7..11) { rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, 9f * dp * i)) }; frame() }
        rule.mainClock.advanceTimeBy(250)
        shot("homehead-armed-$theme")
        rule.onRoot().performTouchInput { up() }
    }

    @Config(qualifiers = "w915dp-h412dp-xxhdpi")
    @Test fun landscapeKeepsTheHeadCentredAndTheShelvesInSight() {
        deck.playing = false
        show("oled")
        val title = name().fetchSemanticsNode().boundsInRoot
        val p = pill()
        // Less air on a short window, the pill centred and capped at the computer's 600 dp, the first shelf still in sight.
        assertTrue("air above: ${(title.top / dp) - 48f} dp", title.top < (48f + 20f) * dp)
        assertEquals(width() / 2f, p.center.x, 2f * dp)
        assertEquals(600f * dp, p.width, 1f)
        assertTrue(rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.bottom < 412f * dp)
        gear().assertExists()
        shot("homehead-landscape-oled")
    }

    @Test fun shotRestOled() { deck.playing = false; show("oled"); shot("homehead-rest-oled") }
    @Test fun shotRestDark() { deck.playing = false; show("dark"); shot("homehead-rest-dark") }
    @Test fun shotRestLight() { deck.playing = false; show("light"); shot("homehead-rest-light") }
    @Test fun shotThreeTabsOled() { deck.playing = false; show("oled", NavLayout.ThreeTabs); shot("homehead-threetabs-oled") }

    /** Freeplay held down: turned over, the text colour filled, the words in the page's colour. Let go off it, so nothing plays. */
    private fun freeplayPressed(theme: String) {
        deck.playing = false
        show(theme)
        val at = freeplay().fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(at) }
        for (i in 0 until 20) frame()
        assertEquals("turned over", 1f, app.still.music.ui.FreeplaySeen.turn, 0.01f)
        shot("homehead-freeplay-pressed-$theme")
        rule.onRoot().performTouchInput { cancel() }
        rule.mainClock.autoAdvance = true
    }
    @Test fun shotFreeplayPressedOled() = freeplayPressed("oled")
    @Test fun shotFreeplayPressedLight() = freeplayPressed("light")

    /** Every other frame of a tap on the pill gliding into search, for a strip. */
    @Test fun shotTapStrip() {
        deck.playing = false
        show("oled")
        val rest = pill()
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { click(Offset(rest.left + 90f * dp, rest.center.y)) }
        for (i in 0 until 26) { frame(); if (i % 2 == 0) shot("tapstrip/%02d".format(i / 2)) }
        rule.mainClock.autoAdvance = true
    }
    @Test fun shotPlayingOled() {
        deck.playing = false
        show("oled")
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { deck.playing = true }
        for (i in 0 until 50) frame()
        shot("homehead-playing-oled")
    }
    @Test fun shotMidPullOled() = midPull("oled")
    @Test fun shotMidPullLight() = midPull("light")

    /** Every other frame of a pull and its release, for a strip (put together outside the test). */
    @Test fun shotPullStrip() {
        deck.playing = false
        show("oled")
        val start = rule.onNodeWithText("Recently played").fetchSemanticsNode().boundsInRoot.center
        rule.mainClock.autoAdvance = false
        var n = 0
        rule.onRoot().performTouchInput { down(start) }
        frame(); shot("strip/%02d".format(n++))
        for (i in 1..10) {
            rule.onRoot().performTouchInput { advanceEventTime(16); moveTo(start + Offset(0f, 10f * dp * i)) }
            frame(); if (i % 2 == 0) shot("strip/%02d".format(n++))
        }
        rule.onRoot().performTouchInput { advanceEventTime(16); up() }
        for (i in 0 until 24) { frame(); if (i % 3 == 0) shot("strip/%02d".format(n++)) }
        rule.mainClock.autoAdvance = true
    }
}
