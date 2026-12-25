package app.still.music

import app.still.kit.*
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.ListeningProfile.Type
import app.still.music.ui.GemPlay
import app.still.music.ui.rememberGemPlay
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.tanh

/** From a live event through the real sync merge to each gem's collector. */
@RunWith(AndroidJUnit4::class)
class LiveLikesTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var lib: Library
    private val prefs get() = StillMusicApp.instance.getSharedPreferences("still", 0)
    private val pulls = CopyOnWriteArrayList<String>()
    private val sent = CopyOnWriteArrayList<Boolean>()
    private val sentAt = CopyOnWriteArrayList<Long>()
    private val played = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private val ids = listOf("paper-moons", "blue-hour", "low-tide", "open-water", "polaroid", "copper-sky", "first-light")
    private val likes = JSONObject()
    @Volatile private var others = JSONArray()

    @Before fun setUp() {
        lib = Fixtures.load()
        prefs.edit().putLong("home-rev", 18L).apply()
        Home.hook = { route, _, data ->
            when {
                route.startsWith("/api/library?") -> {
                    pulls += route
                    JSONObject().put("rev", 18 + pulls.size).put("likes", JSONObject(likes.toString()))
                }
                route == "/api/changes" -> {
                    val changes = (data as JSONObject).getJSONObject("likes")
                    for (id in changes.keys()) {
                        val edit = changes.getJSONObject(id)
                        if (id == ids.first()) {
                            sent += edit.getBoolean("on")
                            sentAt += edit.getLong("at")
                        }
                        if (edit.getLong("at") > (likes.optJSONObject(id)?.optLong("at") ?: 0L)) likes.put(id, edit)
                    }
                    JSONObject()
                }
                route == "/api/profile" -> JSONObject().put("seq", (data as JSONObject).getLong("seq"))
                    .put("devices", JSONArray()).put("others", others)
                else -> JSONObject()
            }
        }
        GemPlay.onPlay = { id, _, on -> played += id to on }
        rule.setContent { for (id in ids) rememberGemPlay(id, lib, "row") }
        rule.waitForIdle()
    }

    @After fun tearDown() {
        Profile.clock = System::currentTimeMillis
        Recommendations.configure(on = false)
        GemPlay.onPlay = null
        Fixtures.awaitProfileIdle()
        Home.hook = null
    }

    private fun revision(rev: Long) = Connect.hear("library", JSONObject().put("rev", rev).put("now", System.currentTimeMillis()))

    private fun settle() {
        // The network result is posted to Android's main looper, outside Compose's frame clock.
        rule.waitUntil(5000) {
            shadowOf(Looper.getMainLooper()).idle()
            !Sync.busy
        }
        rule.waitForIdle()
        assertNull(Sync.problem)
    }

    @Test fun onlyNewerRevisionsPullAndOnlyActualFlipsPlay() {
        val id = ids.first()
        likes.put(id, JSONObject().put("on", true))
        rule.runOnIdle {
            revision(17)
            revision(18)
            assertFalse(Sync.busy)
            revision(19)
            assertTrue(Sync.busy)
            revision(19) // duplicate while pulling
        }
        settle()
        assertEquals(listOf("/api/library?since=18"), pulls)
        assertTrue(lib.isLiked(id))
        assertEquals(listOf(id to true), played)
        rule.runOnIdle { revision(20) }
        settle()
        assertEquals(listOf(id to true), played)
        likes.put(id, JSONObject().put("on", false))
        rule.runOnIdle { revision(21) }
        settle()
        assertFalse(lib.isLiked(id))
        assertEquals(listOf(id to true, id to false), played)
    }

    @Test fun firstPullAppliesLikesQuietly() {
        prefs.edit().putLong("home-rev", 0L).apply()
        likes.put(ids.first(), JSONObject().put("on", true))
        rule.runOnIdle { revision(19) }
        settle()
        assertTrue(lib.isLiked(ids.first()))
        assertTrue(played.isEmpty())
    }

    @Test fun firstSyncKeepsALocalTapAheadOfTheExistingLikes() {
        prefs.edit().putLong("home-rev", 0L).apply()
        val previous = lib.now.likes
        val id = ids.first()
        rule.runOnIdle { lib.toggleLike(id) }
        settle()
        assertEquals(listOf(id) + previous, lib.now.likes)
        val times = lib.now.likes.map { likes.getJSONObject(it).getLong("at") }
        assertTrue(times.zipWithNext().all { (a, b) -> a > b })
    }

    @Test fun aComputerRelikeMovesAnAlreadyLikedSongWithoutAnotherTapOrVoteHere() {
        Recommendations.configure(on = true, home = true)
        val (a, b, c) = ids
        fun liked(id: String, at: Long) { likes.put(id, JSONObject().put("on", true).put("at", at)) }
        liked(a, 100); liked(b, 300); liked(c, 200)
        rule.runOnIdle { revision(19) }
        settle()
        assertEquals(listOf(b, c, a), lib.now.likedTracks().take(3).map { it.id })
        played.clear()
        // Home only returns the final state, in the same key order. Both taps happened since rev 19.
        liked(a, 400)
        val boost = 1.2 + .4 * tanh(1.5)
        others = JSONArray().put(Contribution(0, 0, 0, boost, true).row(a))
        rule.runOnIdle { revision(21) }
        settle()
        assertEquals(listOf(a, b, c), lib.now.likedTracks().take(3).map { it.id })
        assertTrue(played.isEmpty())
        assertTrue(Profile.core.events().isEmpty())
        rule.waitUntil(5000) {
            shadowOf(Looper.getMainLooper()).idle()
            a in SharedProfile.peers.rows
        }
        val vote = Recommendations.votes(lib.now).byId.getValue(a)
        assertEquals(0.0, vote.local.extra, 0.0)
        assertEquals(2.0 + boost, vote.weight, 1e-9)
    }

    @Test fun localRelikeLeadsThroughBothRepliesAndOnlyContributesOnce() {
        Recommendations.configure(on = true, home = true)
        val id = ids.first()
        val now = System.currentTimeMillis()
        Profile.clock = { now }
        lib.edit { it.copy(likes = it.likes + id) }
        likes.put("satellites", JSONObject().put("on", true).put("at", now - 1))
        rule.runOnIdle {
            MediaControls.like(lib, Fixtures.t(id))
            assertTrue(Sync.busy)
            MediaControls.like(lib, Fixtures.t(id))
            assertEquals(id, lib.now.likedTracks().first().id)
        }
        settle()
        assertEquals(listOf(false, true), sent)
        assertTrue(sentAt.last() > sentAt.first())
        assertEquals(id, lib.now.likedTracks().first().id)
        assertEquals(listOf(id to false, id to true), played)
        Profile.flush(); Profile.reload()
        rule.runOnIdle { revision(21) }
        settle()
        assertEquals(listOf(Type.Unlike, Type.Like), Profile.core.events().filter { it.id == id }.map { it.type })
        fun extra() = Recommendations.votes(lib.now).byId.getValue(id).local.extra
        assertEquals(1.2 + .4 * tanh(1.5), extra(), 1e-9)

        // A later pair of taps on the computer replaces the phone's boost, even if the song stays first.
        likes.put(id, JSONObject().put("on", true).put("at", now + 1000))
        rule.runOnIdle { revision(22) }
        settle()
        assertEquals(0.0, extra(), 0.0)
    }

    @Test fun anUnlikeOnTheComputerCancelsOnlyTheLocalLike() {
        Recommendations.configure(on = true, home = true)
        val id = ids.first()
        rule.runOnIdle { Profile.queued(id); lib.toggleLike(id) }
        settle()
        assertTrue(lib.isLiked(id))
        likes.put(id, JSONObject().put("on", false).put("at", sentAt.single() + 1))
        rule.runOnIdle { revision(20) }
        settle()
        assertFalse(lib.isLiked(id))
        assertEquals(listOf(Type.Queue), Profile.core.events().filter { it.id == id }.map { it.type })
    }

    @Test fun largeBatchUpdatesEverythingButPlaysFive() {
        for (id in ids) likes.put(id, JSONObject().put("on", true))
        rule.runOnIdle { revision(19) }
        settle()
        assertTrue(ids.all(lib::isLiked))
        assertEquals(5, played.distinct().size)
        assertEquals(5, played.size)
    }

    @Test fun newerEventDuringAPullFollowsItWithoutWaitingForThePoll() {
        rule.runOnIdle { revision(19); revision(20); revision(20) }
        settle()
        assertEquals(listOf("/api/library?since=18", "/api/library?since=19"), pulls)
    }

    @Test fun quickLocalReversalGoesStraightHomeWithoutAnEcho() {
        val id = ids.first()
        rule.runOnIdle {
            lib.toggleLike(id)
            assertTrue(Sync.busy)
            lib.toggleLike(id)
        }
        settle()
        assertEquals(listOf(true, false), sent)
        assertFalse(lib.isLiked(id))
        assertTrue(Profile.core.events().isEmpty())
        assertEquals(listOf(id to true, id to false), played)
    }
}
