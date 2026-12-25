package app.still.music

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile
import app.still.music.listen.Mood.How
import app.still.music.listen.Signals
import java.io.File
import java.time.Duration
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

/**
 * Every touch says something (docs/signals.md), through the real controller, service, picker and PhoneVolume, without
 * playing audio. On the desktop an empty touch broke every Next and no unit test saw it, only the real player did; so
 * here: Next with nothing touched, after a volume change, after a seek, Previous right after a skip, a tap further down
 * Up next, and what never is a touch (a change of output, a pause, a peek at the cover). Then the log: only with Learn
 * what I like, gone when it is turned off; the strength along Still Connect; the sound known without the mood words.
 *
 * The harness's player never really plays (prepare and play do nothing), so "Still plays here" is set by hand where the
 * volume needs it (the service sets it from the player's isPlaying).
 */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class SignalsPlayerTest {
    private val main get() = shadowOf(Looper.getMainLooper())
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var controller: MediaController
    private val player get() = service.get().cur!!.player
    private var elapsed = 10_000_000L
    private var heardAt = 0L
    private var heardEntry: String? = null
    private val app get() = ApplicationProvider.getApplicationContext<Context>()
    private val audio get() = app.getSystemService(AudioManager::class.java)

    private fun advance(ms: Long) { main.idleFor(Duration.ofMillis(ms)); Connect.drain(); main.idle() }
    private fun until(what: String = "", done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            main.idle()
            check(System.nanoTime() < deadline) { "Waiting for $what: ${ids()} ${MoodSession.now()}" }
            Thread.sleep(5)
        }
    }
    private fun ids() = PlaybackService.playOrder(player).map { player.getMediaItemAt(it).mediaId }
    private fun ahead() = ids().drop(PlaybackService.playOrder(player).indexOf(player.currentMediaItemIndex) + 1)
    private fun entry() = player.currentMediaItem?.mediaMetadata?.extras?.getString(PlaybackService.ENTRY_ID)
    private val current get() = player.currentMediaItem?.mediaId

    /** The song plays on for [s] seconds (the meter reads its place as the service would). */
    private fun listen(s: Int) {
        val e = entry()
        if (e != heardEntry) { heardEntry = e; heardAt = player.currentPosition }
        elapsed += s * 1000L
        heardAt += s * 1000L
        Profile.meter.at(current, heardAt)
    }
    private fun ready() {
        until("the paths") { MoodTree.tree?.entry == entry() && ahead().isNotEmpty() }
        advance(50)
        until("the paths") { MoodTree.tree?.entry == entry() }
    }
    private fun freeplay(first: String) {
        Playback.startHere(listOf(first), 0, "Freeplay", free = true, shuffle = false)
        until("freeplay") { current == first && ahead().isNotEmpty() }
        ready()
    }
    private fun last(id: String) = MoodSession.now().lastOrNull { it.id == id }
    private fun touches(id: String?) = Touches.doneFor(id).touches.orEmpty().filterValues { it > 0 }
    /** The media stream moves from [from] to [to] of its steps, as the keys or another device would move it. */
    private fun volume(from: Int, to: Int) {
        // The level it starts from, seen while nothing plays (so that step is no touch itself).
        val playing = Touches.playing
        Touches.playing = false
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, from, 0)
        app.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION"))
        main.idle()
        Touches.playing = playing
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0)
        app.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION"))
        main.idle()
    }

    @Before fun setUp() {
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = { elapsed }
        MoodSession.reset()
        Touches.reset()
        Stats.radioSeed = null
        Stats.endExploring()
        Autoplay.use(true)
        Recommendations.configure(on = true)
        MoodWorld.load(liked = listOf("l3"))
        Connect.netHook = { _, _, _ -> JSONObject().put("seq", 1).put("at", Connect.clock()) }
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        service = Robolectric.buildService(PlaybackService::class.java).create()
        Connect.markReady()
        val session = service.get().session!!
        session.player = object : ForwardingPlayer(session.player) {
            override fun prepare() = Unit
            override fun play() = Unit
        }
        val future = MediaController.Builder(app, session.token).buildAsync()
        until("the controller") { future.isDone }
        controller = future.get()
        Playback.bind(controller)
    }

    @After fun tearDown() {
        if (Playback.freeSession != null) Playback.startHere(listOf("c0"), 0, "", free = false, shuffle = null)
        if (::controller.isInitialized) controller.release()
        service.destroy()
        main.idle()
        Recommendations.configure(on = false)
        Connect.reset()
        Profile.forget()
        Profile.elapsedRealtime = android.os.SystemClock::elapsedRealtime
        Connect.netHook = null
        Stats.radioSeed = null
        Stats.endExploring()
        MoodSession.reset()
        Touches.reset()
        Listening.prepare(emptyList())
    }

    @Test fun nextWithNothingTouchedTakesTheSkipPathAndCountsAPlainSkip() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(4)
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        val skip = MoodTree.tree!!.first!!
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
        assertEquals(skip, current)
        assertEquals(How.Skipped, last("c0")!!.how)
        assertEquals(1.0, last("c0")!!.w, 0.0)
        // The next song's listen starts clean, and the paths on from it are laid again.
        assertEquals(emptyMap<String, Int>(), touches(current))
        ready()
        SignalLog.flush()
        assertEquals(listOf("end"), SignalLog.rows().map { it.kind })
        assertEquals("me", SignalLog.rows().last().by)
    }

    @Test fun nextAfterTheVolumeWentUpIsAMilderSkipAndThePathsWereLaidAgain() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(10)
        Touches.playing = true
        volume(5, 9)
        advance(899)
        assertEquals("settled first", emptyMap<String, Int>(), touches("c0"))
        advance(1)
        assertEquals(mapOf("louder" to 1), touches("c0"))
        // Both paths on are worked out again 0.6 s after the touch.
        advance(650)
        ready()
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
        assertEquals(How.Skipped, last("c0")!!.how)
        assertEquals(.8, last("c0")!!.w, 1e-9)
        SignalLog.flush()
        assertEquals(listOf("louder", "end"), SignalLog.rows().map { it.kind })
    }

    @Test fun aChangeOfOutputOrNothingPlayingIsNeverAVolumeTouch() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(10)
        // Headphones came in: Android set their own level.
        Touches.playing = true
        PhoneOutput.changedAt = elapsed
        volume(5, 12)
        advance(1000)
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        // Paused (a call, focus lost, headphones out): nothing playing, nothing said.
        PhoneOutput.changedAt = Long.MIN_VALUE / 2
        elapsed += 10_000
        Touches.playing = false
        volume(5, 12)
        advance(1000)
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        // From mute, or a small step: nothing either; turned clearly down: softer.
        Touches.playing = true
        volume(0, 9)
        advance(1000)
        volume(9, 8)
        advance(1000)
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        volume(9, 5)
        advance(1000)
        assertEquals(mapOf("softer" to 1), touches("c0"))
    }

    @Test fun nextAfterAJumpAheadIsTriedAndNotTaken() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(10)
        // The player's own seek (a controller needs a prepared song to offer one; the harness never prepares): the
        // service hears it where it hears every seek, whichever control made it.
        player.seekTo(80_000)
        until("the seek") { player.currentPosition == 80_000L }
        // A drag: the place moves again before it settles, once from where it began.
        player.seekTo(90_000)
        until("the seek") { player.currentPosition == 90_000L }
        advance(499)
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        advance(1)
        assertEquals(mapOf("ahead" to 1), touches("c0"))
        heardAt = 90_000; heardEntry = entry()
        listen(2)
        ready()
        val skip = MoodTree.tree!!.first!!
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
        assertEquals("left soon after jumping in: the skip path", skip, current)
        assertEquals(How.Skipped, last("c0")!!.how)
        assertEquals(.6, last("c0")!!.w, 1e-9)
    }

    @Test fun previousRightAfterASkipTakesTheSkipBack() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(4)
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
        val skipped = current!!
        assertEquals(How.Skipped, last("c0")!!.how)
        ready()
        listen(2)
        controller.seekToPrevious()
        until("back") { current == "c0" }
        // Back to the song just skipped: that skip was a slip. The one left for it only gave way.
        assertTrue(MoodSession.now().toString(), MoodSession.now().none { it.id == "c0" && it.how == How.Skipped })
        assertEquals(How.Skipped, last(skipped)!!.how)
        assertEquals(.4, last(skipped)!!.w, 1e-9)
        assertEquals("a weak word is not a miss", 0, MoodSession.searchRun())
        ready()
        // Next still works from here.
        listen(4)
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
    }

    @Test fun aSongTappedFurtherDownUpNextPassesOverStillsSongsBeforeIt() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(4)
        until("three ahead") { Playback.upNext.size >= 3 }
        val over = Playback.upNext.take(2).map { it.id }
        val to = Playback.upNext[2]
        Playback.jump(to)
        until("the jump") { current == to.id }
        for (id in over) {
            assertEquals(How.Skipped, last(id)!!.how)
            assertEquals(Signals.PASSED, last(id)!!.w, 0.0)
        }
        // Left because you chose another song: it only gave way.
        assertEquals(How.Skipped, last("c0")!!.how)
        assertEquals(.7, last("c0")!!.w, 1e-9)
        assertEquals("songs jumped over are no part of a run (only the song left is)", 1, MoodSession.searchRun())
        ready()
        SignalLog.flush()
        assertEquals(listOf("end", "passed", "passed"), SignalLog.rows().map { it.kind })
    }

    @Test fun aStillSongTakenOutOfUpNextIsANoForNow() {
        MoodSession.picked("c0")
        freeplay("c0")
        val out = Playback.upNext[1]
        Playback.remove(out)
        until("removed") { out.id !in ahead() }
        assertEquals(How.Skipped, last(out.id)!!.how)
        assertEquals(Signals.REMOVED, last(out.id)!!.w, 0.0)
    }

    @Test fun goosebumpsRepeatAndLessLikeThisAreTouchesAndUndoTakesThemBack() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(10)
        val undo = Profile.saved("c0")!!
        assertEquals(mapOf("hit" to 1), touches("c0"))
        undo()
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        controller.repeatMode = Player.REPEAT_MODE_ALL
        until("repeat") { player.repeatMode == Player.REPEAT_MODE_ALL }
        assertEquals(mapOf("repeat" to 1), touches("c0"))
        controller.repeatMode = Player.REPEAT_MODE_OFF
        until("repeat off") { player.repeatMode == Player.REPEAT_MODE_OFF }
        // A peek at the cover, let go, is not a touch.
        Playback.skipNext()
        assertEquals(emptyMap<String, Int>(), touches("c0"))
        // Less like this: a skip even when it runs to its end, so the heard path reads it as one too.
        val less = Profile.less("c0", "artist c0")!!
        assertEquals(mapOf("less" to 1), touches("c0"))
        listen(170)
        assertEquals(How.Skipped, MoodSession.pressNow(Profile.meter, "c0", heardAt, 180.0, false, Touches.doneFor("c0")))
        less()
        assertEquals(How.Picked, MoodSession.pressNow(Profile.meter, "c0", heardAt, 180.0, false, Touches.doneFor("c0")))
    }

    @Test fun theLogIsKeptOnlyWithLearningOnAndGoesWhenItIsTurnedOff() {
        MoodSession.picked("c0")
        freeplay("c0")
        listen(4)
        controller.seekToNextMediaItem()
        until("the skip") { current != "c0" }
        SignalLog.flush()
        // In the diary (its own file), with everything about how it ended; the log learns from the same row.
        val file = app.getDatabasePath("diary.db")
        assertTrue(file.isFile)
        val end = Quiet.wait { Diary.since(0) }!!.last { it.kind == "end" }
        val x = JSONObject(end.x!!)
        assertEquals("skipped", x.getString("how"))
        assertEquals("me", x.getString("by"))
        assertEquals(4, x.getInt("s"))
        assertEquals("off", x.getString("sf"))
        assertEquals(1.0, x.getDouble("sp"), 0.0)
        assertTrue(Quiet.wait { Diary.since(0) }!!.any { it.kind == "do" && JSONObject(it.x!!).getString("a") == "next" && JSONObject(it.x!!).getString("by") == "app" })
        Recommendations.configure(on = false)
        advance(50)
        SignalLog.flush()
        assertFalse(file.exists())
        assertEquals(0, Diary.rows)
        assertEquals(emptyList<Signals.Row>(), SignalLog.rows())
        // With learning off nothing is written, though the mood goes on (turning it off forgot the listen that played).
        ready()
        controller.seekToNextMediaItem()
        until("on") { MoodTree.tree?.entry != null && MoodTree.tree?.entry == entry() }
        ready()
        listen(4)
        val now = current
        controller.seekToNextMediaItem()
        until("the skip") { current != now }
        assertEquals(How.Skipped, last(now!!)!!.how)
        SignalLog.flush()
        assertFalse(file.exists())
        assertEquals(0, Diary.rows)
    }

    @Test fun stillConnectCarriesTheStrength() {
        MoodSession.reset()
        MoodSession.passed("c1", Signals.PASSED)
        MoodSession.picked("c2")
        val sent = MoodSession.wire()!!
        assertEquals(.35, sent.getJSONObject(0).getDouble("w"), 0.0)
        assertFalse("1 is left out", sent.getJSONObject(1).has("w"))
        val came = JSONArray()
        for (w in listOf<Any?>(1.5, 99, -1, 0, "1.5", JSONObject.NULL)) came.put(JSONObject().put("id", "c3").put("how", "heard").put("w", w))
        MoodSession.adopt(came)
        assertEquals(listOf(1.5, 1.0, 1.0, 1.0, 1.0, 1.0), MoodSession.now().map { it.w })
        // Kept across a restart too.
        MoodSession.flush()
        MoodSession.reload()
        assertEquals(1.5, MoodSession.now().first().w, 0.0)
    }

    @Test fun aTouchedListenGoesIntoTheProfileInTheDesktopsForm() {
        val e = ListeningProfile.Event(ListeningProfile.Type.Listen, "b", 1L, touch = 1.2)
        val text = ListeningProfile.encode(listOf(e))
        assertTrue(text, text.contains("\"touch\":1.2"))
        assertEquals(1.2, ListeningProfile.decode(text).single().touch, 0.0)
        // The diary's details in the desktop's form, and the log's row read from them.
        assertEquals("""{"how":"heard","w":1.2,"by":"still","s":181}""", Diary.json(linkedMapOf("how" to "heard", "w" to 1.2, "by" to "still", "s" to 181)))
        assertEquals("[0.85,1]", Diary.json(listOf(.85, 1.0)))
        assertEquals("\"next\"", Diary.json("next"))
        assertEquals(Signals.Row(6L, "end", "a", "heard", 1.2, "still", 181), SignalLog.rowOf(Diary.Row(6L, "end", "a", """{"how":"heard","w":1.2,"by":"still","s":181,"sp":0.85,"sf":"song"}""")))
        assertEquals(Signals.Row(7L, "speed", "a", to = .85), SignalLog.rowOf(Diary.Row(7L, "speed", "a", "[1,0.85]")))
        assertEquals(Signals.Row(8L, "louder", "a"), SignalLog.rowOf(Diary.Row(8L, "louder", "a", null)))
        assertNull(SignalLog.rowOf(Diary.Row(9L, "page", null, "\"artist\"")))
    }

    @Test fun theSoundIsKnownWithoutTheMoodWords() {
        // A phone without the listening files whose home has not sent the words yet: songs still have their sound.
        assertTrue(Listening.needsWords)
        fun vec(n: Int, s: Int) = FloatArray(n) { kotlin.math.sin(it * s.toDouble()).toFloat() }
        val tracks = (1..4).map { i ->
            Track(JSONObject().put("id", "w$i").put("title", "w$i").put("artist", "a").put("duration", 180)
                .put("clap", Listening.pack(vec(512, i))).put("eg", Listening.pack(vec(768, i))))
        }
        StillMusicApp.instance.library.set(Snapshot(tracks = tracks))
        Sound.mixes(tracks)
        assertTrue(Listening.space.songs.all { it.v != null })
        assertTrue(Listening.space.songs.all { it.z == null })
    }
}
