package app.still.music

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList

/** The phone's shuffle memory (ShuffleMemory.kt): rounds per list, plays, goosebumps moments, and what goes home and back. */
@RunWith(AndroidJUnit4::class)
class ShuffleMemoryTest {
    private lateinit var lib: Library
    private val h = 3_600_000L
    private val now = 1_800_000_000_000L
    private val prefs get() = StillMusicApp.instance.getSharedPreferences("still", 0)
    private val sent = CopyOnWriteArrayList<JSONObject>()
    /** What home answers to /api/library beside the songs; null fields are left out, as an older home does. */
    @Volatile private var memory: JSONObject? = null

    @Before fun setUp() {
        lib = Fixtures.load()
        ShuffleMemory.reset()
        ShuffleMemory.clock = { now }
        Toasts.dismiss()
        prefs.edit().putLong("home-rev", 30L).apply()
        Home.hook = { route, _, data ->
            when {
                route == "/api/changes" -> { sent += JSONObject((data as JSONObject).toString()); JSONObject().put("rev", 31) }
                route.startsWith("/api/library?") -> JSONObject().put("rev", 31).put("likes", JSONObject()).apply {
                    memory?.let { m -> for (k in m.keys()) put(k, m.get(k)) }
                }
                else -> JSONObject()
            }
        }
    }

    @After fun tearDown() {
        Home.hook = null
        ShuffleMemory.reset()
        Toasts.dismiss()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun sync() {
        Sync.now()
        val until = System.currentTimeMillis() + 5000
        do { idle(); Thread.sleep(5) } while (Sync.busy && System.currentTimeMillis() < until)
        idle()
        assertFalse(Sync.busy)
        assertNull(Sync.problem)
    }

    private val artist = { id: String -> lib.now.byId[id]?.artist }

    @Test fun aListsRoundIsKeptAndToldHome() {
        val ids = listOf("night-drive", "paper-moons", "glass-garden", "low-tide")
        for (id in ids) { ShuffleMemory.arrived(id); ShuffleMemory.markPlayed(id, lib.now) }
        ShuffleMemory.clock = { now + 20 * h }
        val order = ShuffleMemory.order(ids, "playlist:road", artistOf = artist)
        assertEquals(ids.toSet(), order.toSet())
        // Every song had its turn, so the round began again now, and home hears of it.
        assertEquals(now + 20 * h, ShuffleMemory.roundOf("playlist:road"))
        assertEquals(now + 20 * h, ShuffleMemory.outgoing()!!.rounds["playlist:road"])
        // A list without a key of its own keeps no round.
        ShuffleMemory.order(ids, null, artistOf = artist)
        assertEquals(setOf("playlist:road"), ShuffleMemory.outgoing()!!.rounds.keys)
    }

    @Test fun theRoundGoesOnWhereItLeftOff() {
        val ids = listOf("night-drive", "paper-moons", "glass-garden", "low-tide", "satellites")
        // All of them heard two days ago: shuffling now begins a new round.
        ShuffleMemory.clock = { now - 50 * h }
        for (id in ids) ShuffleMemory.markPlayed(id, lib.now)
        ShuffleMemory.clock = { now }
        ShuffleMemory.order(ids, "album:Coastline|Neon Harbor", artistOf = artist)
        val round = ShuffleMemory.roundOf("album:Coastline|Neon Harbor")
        assertEquals(now, round)
        // Two of them played since (a day ago): they wait for the other three.
        ShuffleMemory.clock = { now + 24 * h }
        for (id in listOf("night-drive", "paper-moons")) ShuffleMemory.markPlayed(id, lib.now)
        ShuffleMemory.clock = { now + 48 * h }
        repeat(10) {
            val order = ShuffleMemory.order(ids, "album:Coastline|Neon Harbor", artistOf = artist)
            assertEquals(setOf("glass-garden", "low-tide", "satellites"), order.take(3).toSet())
        }
        assertEquals(round, ShuffleMemory.roundOf("album:Coastline|Neon Harbor"))
    }

    @Test fun aTappedSongPlaysFirst() {
        val ids = listOf("night-drive", "paper-moons", "glass-garden", "low-tide", "satellites")
        repeat(10) { assertEquals("low-tide", ShuffleMemory.order(ids, "liked", first = "low-tide", artistOf = artist).first()) }
    }

    @Test fun offItIsAPlainShuffleThatKeepsNoRound() {
        ShuffleMemory.useRemembers(false)
        assertEquals(false, Packs.engine()!!.setting("shuffle.memory"))
        val ids = listOf("night-drive", "paper-moons", "glass-garden", "low-tide")
        val order = ShuffleMemory.order(ids, "all", first = "glass-garden", artistOf = artist)
        assertEquals("glass-garden", order.first())
        assertEquals(ids.toSet(), order.toSet())
        assertEquals(0L, ShuffleMemory.roundOf("all"))
        assertNull(ShuffleMemory.outgoing())
    }

    @Test fun settingsAreOnAndOffByDefaultAndKept() {
        assertTrue(ShuffleMemory.remembers)
        assertFalse(ShuffleMemory.button)
        ShuffleMemory.useButton(true)
        assertEquals(true, Packs.engine()!!.setting("player.goosebumps"))
    }

    @Test fun aLocalClockBehindHomeDoesNotRollBackPlaysOrRounds() {
        val later = now + h
        ShuffleMemory.merge(JSONObject()
            .put("played", JSONObject().put("night-drive", later))
            .put("rounds", JSONObject().put("liked", later)))
        ShuffleMemory.markPlayed("night-drive", lib.now)
        ShuffleMemory.order(listOf("night-drive"), "liked", artistOf = artist)
        assertEquals(later, ShuffleMemory.playedTimes()["night-drive"])
        assertEquals(later, ShuffleMemory.roundOf("liked"))
        assertNull(ShuffleMemory.outgoing())
    }

    @Test fun onlyLibrarySongsCountAsPlayed() {
        ShuffleMemory.arrived("night-drive")
        assertEquals("night-drive", ShuffleMemory.unheard)
        ShuffleMemory.markPlayed("night-drive", lib.now)
        assertNull(ShuffleMemory.unheard)
        ShuffleMemory.markPlayed("not-here", lib.now)
        assertEquals(mapOf("night-drive" to now), ShuffleMemory.outgoing()!!.played)
        assertEquals(now, ShuffleMemory.playedTimes()["night-drive"])
    }

    @Test fun theStarKeepsTheSongBeforeAndTheOneNow() {
        ShuffleMemory.arrived("night-drive")
        ShuffleMemory.arrived("satellites")
        val m = ShuffleMemory.moment("satellites", lib.now)!!
        assertEquals("night-drive", m.from?.id)
        assertEquals("night-drive>satellites", m.key)
        val before = ShuffleMemory.version
        ShuffleMemory.toggle(m)
        idle()
        assertTrue(ShuffleMemory.isOn(m.key))
        assertNotEquals(before, ShuffleMemory.version)
        assertEquals(listOf(Hit("night-drive", "satellites")), ShuffleMemory.hitsOn())
        val toast = Toasts.shown!!
        assertEquals("Goosebumps saved. \"Satellites\" will follow \"Night Drive\" again", toast.text)
        assertEquals("Goosebumps after \"Night Drive\"", toast.verb)
        assertEquals(ToastMark.Goosebumps, toast.mark)
        assertEquals("satellites", toast.song?.id)
        assertEquals("Undo", toast.action)
        // Undo takes the moment back, and home hears the later word.
        Toasts.act()
        assertFalse(ShuffleMemory.isOn(m.key))
        assertEquals(false, ShuffleMemory.outgoing()!!.hits.getValue(m.key).on)
        // Pressed again it keeps it; pressed once more it takes it back, without a toast.
        ShuffleMemory.toggle(m); idle()
        Toasts.dismiss()
        ShuffleMemory.toggle(m); idle()
        assertFalse(ShuffleMemory.isOn(m.key))
        assertNull(Toasts.shown)
    }

    @Test fun undoDoesNotReplaceANewerSaveFromAnotherDevice() {
        val m = ShuffleMemory.Moment(Fixtures.t("satellites"), Fixtures.t("night-drive"))
        ShuffleMemory.toggle(m)
        idle()
        ShuffleMemory.sent(ShuffleMemory.outgoing()!!)
        val newer = JSONObject().put("on", true).put("at", now + h)
        ShuffleMemory.merge(JSONObject().put("hits", JSONObject().put(m.key, newer)))
        Toasts.act()
        assertTrue(ShuffleMemory.isOn(m.key))
        assertNull(ShuffleMemory.outgoing())
    }

    @Test fun theFirstSongHasAMomentOfItsOwn() {
        ShuffleMemory.arrived("satellites")
        val m = ShuffleMemory.moment("satellites", lib.now)!!
        assertNull(m.from)
        assertEquals(">satellites", m.key)
        ShuffleMemory.toggle(m); idle()
        assertEquals("Goosebumps saved for \"Satellites\"", Toasts.shown!!.text)
        // A song that is not in the library has no moment.
        assertNull(ShuffleMemory.moment("not-here", lib.now))
    }

    @Test fun autoplayPutsARestedSecondSongNext() {
        ShuffleMemory.setHit("night-drive>polaroid", true)
        assertEquals("polaroid", ShuffleMemory.after("night-drive", lib.now, emptySet()))
        assertNull(ShuffleMemory.after("night-drive", lib.now, setOf("polaroid")))
        assertNull(ShuffleMemory.after("low-tide", lib.now, emptySet()))
        ShuffleMemory.clock = { now - 2 * h }
        ShuffleMemory.markPlayed("polaroid", lib.now)
        ShuffleMemory.clock = { now }
        assertNull(ShuffleMemory.after("night-drive", lib.now, emptySet()))
        ShuffleMemory.clock = { now + 11 * h }
        assertEquals("polaroid", ShuffleMemory.after("night-drive", lib.now, emptySet()))
        lib.setArchived("polaroid", true)
        assertNull(ShuffleMemory.after("night-drive", lib.now, emptySet()))
        lib.setArchived("polaroid", false)
    }

    @Test fun shuffleKeepsAPairTogether() {
        ShuffleMemory.setHit("low-tide>first-light", true)
        val ids = listOf("night-drive", "paper-moons", "glass-garden", "low-tide", "satellites", "copper-sky", "first-light")
        repeat(20) {
            val order = ShuffleMemory.order(ids, "all", artistOf = artist)
            val i = order.indexOf("low-tide"); val j = order.indexOf("first-light")
            assertTrue("$order", j == i + 1 || j < i)
        }
    }

    @Test fun theMemoryIsKeptOnThePhone() {
        ShuffleMemory.markPlayed("night-drive", lib.now)
        ShuffleMemory.setHit("night-drive>satellites", true)
        // Written at once for a moment; read back after the app starts again.
        val file = java.io.File(StillMusicApp.instance.filesDir, "shuffle-memory.json")
        val until = System.currentTimeMillis() + 3000
        while (!file.exists() && System.currentTimeMillis() < until) Thread.sleep(10)
        val j = JSONObject(file.readText())
        assertTrue(j.getJSONObject("mem").getJSONObject("hits").getJSONObject("night-drive>satellites").getBoolean("on"))
        assertEquals(now, j.getJSONObject("out").getJSONObject("played").getLong("night-drive"))
    }

    @Test fun syncSendsOnlyWhatHomeHasNotHadAndJoinsWhatComesBack() {
        ShuffleMemory.markPlayed("night-drive", lib.now)
        // A list whose every song had its turn: its round begins now (one with fresh songs left keeps no new round).
        ShuffleMemory.order(listOf("night-drive"), "playlist:road", artistOf = artist)
        ShuffleMemory.setHit("night-drive>satellites", true)
        // Another device kept a moment and heard a song; home also knows an older play of this one.
        memory = JSONObject()
            .put("played", JSONObject().put("polaroid", now - 3 * h).put("night-drive", now - 50 * h))
            .put("rounds", JSONObject().put("liked", now - 10 * h))
            .put("hits", JSONObject().put("polaroid>open-water", JSONObject().put("on", true).put("at", now - h)))
        sync()
        val body = sent.single()
        assertEquals(now, body.getJSONObject("played").getLong("night-drive"))
        assertEquals(1, body.getJSONObject("played").length())
        assertTrue(body.getJSONObject("rounds").has("playlist:road"))
        val hit = body.getJSONObject("hits").getJSONObject("night-drive>satellites")
        assertTrue(hit.getBoolean("on"))
        assertTrue(hit.getLong("at") >= now)
        // Settled: nothing is sent again, and home's memory joined this phone's (the latest time wins).
        assertNull(ShuffleMemory.outgoing())
        assertEquals(now, ShuffleMemory.playedTimes()["night-drive"])
        assertEquals(now - 3 * h, ShuffleMemory.playedTimes()["polaroid"])
        assertEquals(now - 10 * h, ShuffleMemory.roundOf("liked"))
        assertTrue(ShuffleMemory.isOn("polaroid>open-water"))
        sent.clear()
        sync()
        // Nothing new: no POST at all.
        assertTrue(sent.isEmpty())
    }

    @Test fun aChangeDuringTheSyncGoesWithTheNextOne() {
        memory = JSONObject().put("played", JSONObject()).put("rounds", JSONObject()).put("hits", JSONObject())
        ShuffleMemory.setHit("night-drive>satellites", true)
        val hook = Home.hook!!
        Home.hook = { route, method, data ->
            // The moment is taken back while the first exchange is on its way.
            if (route == "/api/changes") ShuffleMemory.setHit("night-drive>satellites", false)
            hook(route, method, data)
        }
        sync()
        assertEquals(false, ShuffleMemory.outgoing()!!.hits.getValue("night-drive>satellites").on)
    }

    @Test fun anOlderHomeLeavesTheMemoryOnThePhone() {
        ShuffleMemory.setHit("night-drive>satellites", true)
        memory = null
        sync()
        assertTrue(ShuffleMemory.isOn("night-drive>satellites"))
        assertTrue(ShuffleMemory.outgoing()!!.hits.getValue("night-drive>satellites").on)
        // The same home after an upgrade takes the pending moment once.
        memory = JSONObject().put("played", JSONObject()).put("rounds", JSONObject()).put("hits", JSONObject())
        sync()
        assertEquals(2, sent.size)
        assertNull(ShuffleMemory.outgoing())
        sync()
        assertEquals(2, sent.size)
        assertFalse(ShuffleMemory.merge(JSONObject().put("rev", 3)))
    }

    @Test fun theChangesPayloadHasTheDesktopsShape() {
        val m = ShuffleMem(mutableMapOf("night-drive" to 5L), mutableMapOf("playlist:road" to 6L), mutableMapOf(">satellites" to HitWord(true, 7)))
        val body = Sync.changes(JSONObject(), m)
        assertEquals("""{"played":{"night-drive":5},"rounds":{"playlist:road":6},"hits":{">satellites":{"on":true,"at":7}}}""", body.toString())
    }

    @Test fun listKeysFollowTheTapThatPlaysThem() {
        ShuffleMemory.mark("Road trip", "playlist:road")
        assertEquals("playlist:road", ShuffleMemory.keyFor("Road trip"))
        assertNotNull(Connect.ctxFor("Road trip"))
        assertEquals("playlist:road", Connect.ctxFor("Road trip")!!.optString("key"))
        // The same name played from a page without a list of its own forgets it.
        ShuffleMemory.mark("Road trip", null)
        assertNull(ShuffleMemory.keyFor("Road trip"))
        assertFalse(Connect.ctxFor("Road trip")!!.has("key"))
    }
}
