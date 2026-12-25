package app.still.music

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

/** One place in the queue, in the order it will play. */
data class QueueEntry(
    val id: String, val index: Int, val queued: Boolean, val entryId: String? = null, val owner: Device? = null,
)

/**
 * The toast's Undo follows the exact entry even when the automatic picks after it change.
 * A deck without entry IDs must still match the old queue (less anything already played).
 */
fun queuedToUndo(upNext: List<QueueEntry>, before: List<String>, id: String, entryId: String? = null): QueueEntry? {
    if (entryId != null) return upNext.firstOrNull { it.queued && it.entryId == entryId && it.id == id }
    for (played in 0..before.size) {
        val rest = before.drop(played)
        if (upNext.size != rest.size + 1) continue
        for (i in upNext.indices) {
            val e = upNext[i]
            if (e.id == id && e.queued && upNext.filterIndexed { j, _ -> j != i }.map { it.id } == rest) return e
        }
    }
    return null
}

/**
 * What the screens need from the player. The app's is [Playback] (a media
 * controller talking to PlaybackService); tests use their own.
 */
@Stable
interface Deck {
    val currentId: String?
    val playing: Boolean
    /** Wants to play but waits for sound (a cold preview takes 6 to 10 s while home fetches it). */
    val loading: Boolean
    /** What plays after the current song, in play order. */
    val upNext: List<QueueEntry>
    val previousId: String?
    /** What played before the current song, in play order, the nearest first ([previousId] is its first). */
    val earlier: List<String> get() = listOfNotNull(previousId)
    val shuffle: Boolean
    /** Player.REPEAT_MODE_OFF, _ALL or _ONE. */
    val repeat: Int
    /** "Playing from …": the list the queue came from. */
    val from: String
    val durationMs: Long
    fun positionMs(): Long

    /** A song picked from a list: it plays, then the rest of the list. */
    fun play(ids: List<String>, start: Int, from: String)
    /** A whole list from its Play or Shuffle button, or a radio: no one song was picked (the listening profile tells them apart). */
    fun playAll(ids: List<String>, start: Int, from: String) = play(ids, start, from)
    fun freeplay(ids: List<String>) = playAll(ids, 0, "Freeplay")
    /** Play or pause. `at`: when the tap was made (uptime ms, as input events carry it), 0 when unknown. */
    fun toggle(at: Long = 0L)
    fun next()
    /** Next as the screens showed it: [expect] is the song the cover or the pill brought in, which is what plays. */
    fun next(expect: String?) = next()
    /**
     * The song Next plays now: the skip path's first while the song is left early (docs/mood.md, rule 5), else the
     * queue's next. The cover's peek shows this one.
     */
    fun skipNext(): String? = upNext.firstOrNull()?.id
    /** On the skip path, the song after [id] (a cover a skip ahead of the player still has the next one). */
    fun skipAfter(id: String): String? = null
    /** The skip path's first song when there is one (its cover is fetched with the next one's). */
    val altNext: String? get() = null
    /** Back to the start of the song, or the one before when it just began. */
    fun previous()
    /** The song before, whatever the position (swipes). */
    fun previousSong()
    fun seek(ms: Long)
    /** One insertion in play order. Return the entries' identities for Undo, when available. */
    fun insertAll(ids: List<String>, next: Boolean): List<String>
    fun playNext(id: String) = insertAll(listOf(id), next = true).firstOrNull()
    fun addToQueue(id: String) = insertAll(listOf(id), next = false).firstOrNull()
    fun jump(entry: QueueEntry)
    fun remove(entry: QueueEntry)
    fun move(entry: QueueEntry, places: Int)
    /** A drag names both rows from the frozen list. Null means right after the current song. */
    fun moveAfter(entry: QueueEntry, after: QueueEntry?, places: Int) = move(entry, places)
    val queuePending: Boolean get() = false
    fun shuffleTo(on: Boolean)
    fun cycleRepeat()

    /** Still Connect: the device that plays for this phone now, when it is another one (its controls then work that device). */
    val playingOn: Device? get() = null
    /** The other devices with Still Music open, for Play on; empty without a home. */
    val otherDevices: List<Device> get() = emptyList()
    /** A home is connected, so the music can move between devices. */
    val canConnect: Boolean get() = false
    /** Prepares a local copy while the picker is open. Invoke the returned action on dismissal. */
    fun openingDevices(): () -> Unit = {}
    /** Moves the music to `device` from where it is; null is this phone. */
    fun playOn(device: Device?) {}
    /** The switch Play on started, from the tap until the device it went to plays (or does not); null when none. */
    val handoff: Handoff? get() = null
}

/**
 * The app's deck: a Media3 controller bound to PlaybackService. While
 * another device plays (Still Connect), everything shown is that device's
 * own word from the session: the song, where it plays from, shuffle,
 * repeat, the clock and what comes next (the phone's player rests with
 * that queue too, but it may lag behind or lack a song, so it is never
 * what the screens read). Transport controls follow that device, with
 * the personal output exception for Play in PickRouting.
 */
object Playback : Deck {
    private var controller: MediaController? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var app: Context? = null
    private val waiting = mutableListOf<(MediaController) -> Unit>()

    private var currentHere by mutableStateOf<String?>(null)
    private var playingHere by mutableStateOf(false)
    private var loadingHere by mutableStateOf(false)
    private var upNextHere by mutableStateOf<List<QueueEntry>>(emptyList())
    private var previousHere by mutableStateOf<String?>(null)
    private var earlierHere by mutableStateOf<List<String>>(emptyList())
    private var shuffleHere by mutableStateOf(false)
    private var repeatHere by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    private var fromHere by mutableStateOf("")
    private var durationHere by mutableLongStateOf(0L)

    /** The session's picture of the device that plays for this phone, worked out once per session change. */
    private class Remote(val id: String?, val upNext: List<QueueEntry>, val earlier: List<String>, val edits: List<QueueEdit>)
    private var remoteFor: org.json.JSONObject? = null
    private var remoteView: Remote? = null
    private fun remote(): Remote? {
        val owner = Connect.remote ?: return null
        val s = Connect.session ?: return null
        val edits = Connect.pendingEdits
        if (s === remoteFor && edits === remoteView?.edits) return remoteView
        val q = Connect.remoteQueue()
        // In the order it plays (the session's queue is), ahead of and behind the song; repeat wraps round.
        val ahead = q?.upcoming(owner, edits).orEmpty()
        val behind = q?.ids?.take(q.qi)?.takeLast(50)?.reversed().orEmpty()
        return Remote(Connect.remoteTrackId(), ahead, behind, edits).also { remoteFor = s; remoteView = it }
    }

    override val currentId: String? get() = remote()?.id ?: currentHere
    override val upNext: List<QueueEntry> get() = remote()?.upNext ?: upNextHere
    override val queuePending get() = Connect.pendingEdits.isNotEmpty()
    override val previousId: String? get() = remote().let { r -> if (r != null) r.earlier.firstOrNull() else previousHere }
    override val earlier: List<String> get() = remote()?.earlier ?: earlierHere
    override val shuffle: Boolean get() = if (remote() != null) Connect.remoteShuffle() else shuffleHere
    override val repeat: Int
        get() = if (remote() == null) repeatHere
            else if (!Connect.remoteRepeat()) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
    override val from: String get() = if (remote() != null) Connect.remoteFrom() else fromHere
    /**
     * The list the queue here came from by the desktop's keys (`playlist:<id>`, `album:<key>`, `artist:<name>`, `liked`,
     * `all`, `radio:<id>`, `freeplay`), null when it is none of them: its shuffle round is that list's (ShuffleMemory).
     */
    var listKey: String? = null
        private set
    private fun keepKey(key: String?) {
        listKey = key
        prefs?.edit()?.putString("from-key", key)?.apply()
    }
    private var prefs: android.content.SharedPreferences? = null

    // Just taken over here, before the player says it plays: playing all the same (Connect.landing).
    override val playing get() = if (Connect.remote != null) Connect.remotePlaying else playingHere || Connect.landing
    override val loading get() = Connect.remote == null && loadingHere
    override val durationMs: Long
        get() = if (Connect.remote != null) (Connect.remoteDur() * 1000).toLong().takeIf { it > 0 } ?: ((StillMusicApp.instance.library.now.track(currentId)?.duration ?: 0.0) * 1000).toLong()
            else durationHere.takeIf { it > 0 || seenItems } ?: ((StillMusicApp.instance.library.now.track(currentId)?.duration ?: 0.0) * 1000).toLong()
    override val playingOn get() = Connect.remote
    override val otherDevices get() = Connect.others
    override val canConnect get() = Connect.available
    override fun openingDevices() = Connect.openingDevices()
    // To this phone before its player is up (it was only a remote): the player comes up first, then the music comes.
    override fun playOn(device: Device?) {
        if ((device == null || device.id == Connect.id) && !Connect.hasSelection) whenAttached { Connect.playOn(device) }
        else Connect.playOn(device)
    }

    internal fun whenAttached(action: () -> Unit) {
        if (Connect.attached) action() else run { action() }
    }
    override val handoff get() = Connect.handoff

    /** "Playing from", as another device names it. */
    fun adoptFrom(name: String) {
        if (name == fromHere) return
        fromHere = name
        prefs?.edit()?.putString("from", name)?.apply()
        keepKey(Connect.keyOf(name))
    }

    private var connecting = false
    /** Where the last song was left, until the service answers (the pill shows it from the first frame). */
    private var leftAt = 0L

    /** The last queue's song and place, read from what the service saved, so the pill is there before the service is. */
    fun peek(context: Context) {
        if (currentHere != null || controller != null) return
        val p = context.applicationContext.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        if (fromHere.isEmpty()) { fromHere = p.getString("from", "") ?: ""; listKey = p.getString("from-key", null) }
        val q = runCatching { org.json.JSONObject(p.getString("queue", "{}")!!) }.getOrNull() ?: return
        val ids = q.optJSONArray("ids") ?: return
        val i = q.optInt("index")
        if (i !in 0 until ids.length()) return
        currentHere = ids.optString(i).ifBlank { null }
        leftAt = q.optLong("position")
    }

    /** The service has shown a queue (until then an empty player is one still being restored). */
    private var seenItems = false

    /** Binds to the service with the app's context, so a closed screen never takes the player with it. */
    fun connect(context: Context) {
        val app = context.applicationContext.also { this.app = it }
        if (controller?.isConnected == true || connecting) return
        controller = null
        connecting = true
        prefs = app.getSharedPreferences("still", Context.MODE_PRIVATE)
        if (fromHere.isEmpty()) { fromHere = prefs?.getString("from", "") ?: ""; listKey = prefs?.getString("from-key", null) }
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                // The service went away (stopped while paused, or killed): the next action binds again.
                override fun onDisconnected(controller: MediaController) { if (this@Playback.controller === controller) this@Playback.controller = null }
            })
            .buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            bind(c)
        }, ContextCompat.getMainExecutor(app))
    }

    internal fun bind(c: MediaController) {
        controller = c
        c.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = read(player)
        })
        read(c)
        waiting.toList().forEach { it(c) }
        waiting.clear()
    }

    private fun run(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null && c.isConnected) return block(c)
        waiting.add(block)
        app?.let(::connect)
    }

    private fun read(p: Player) {
        if (p.mediaItemCount > 0) seenItems = true
        // An empty player that never had a queue yet is still restoring it: the song read from what was saved stays.
        if (!seenItems && p.mediaItemCount == 0) return
        currentHere = p.currentMediaItem?.mediaId
        playingHere = p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)
        loadingHere = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        shuffleHere = p.shuffleModeEnabled
        repeatHere = p.repeatMode
        durationHere = p.duration.takeIf { it != C.TIME_UNSET } ?: p.currentMediaItem?.mediaMetadata?.durationMs ?: 0L
        val tl = p.currentTimeline
        val list = mutableListOf<QueueEntry>()
        if (!tl.isEmpty && p.currentMediaItemIndex in 0 until tl.windowCount) {
            var i = tl.getNextWindowIndex(p.currentMediaItemIndex, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            while (i != C.INDEX_UNSET && list.size < 500) {
                val item = p.getMediaItemAt(i)
                list += QueueEntry(item.mediaId, i, item.mediaMetadata.extras?.getBoolean(PlaybackService.QUEUED) == true,
                    item.mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID))
                i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            }
            // The songs before, a few of them (a slide may go back more than one before the player has moved).
            val back = mutableListOf<String>()
            var j = tl.getPreviousWindowIndex(p.currentMediaItemIndex, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            while (j != C.INDEX_UNSET && back.size < 50) {
                back += p.getMediaItemAt(j).mediaId
                j = tl.getPreviousWindowIndex(j, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            }
            previousHere = back.firstOrNull()
            if (back != earlierHere) earlierHere = back
        } else { previousHere = null; if (earlierHere.isNotEmpty()) earlierHere = emptyList() }
        upNextHere = list
    }

    /**
     * Another device's place read smoothly (Connect.remotePosition); this phone's own as its player says, carried on
     * the same line for a moment after the music came here, so a switch never steps the clock back or freezes it.
     */
    override fun positionMs(): Long {
        if (Connect.remote != null) return Math.round(Connect.remotePosition().sec * 1000)
        val c = controller?.takeIf { seenItems }
        val raw = c?.currentPosition ?: leftAt
        val shown = Connect.placeHere(currentHere, raw / 1000.0, playing)
        if (Connect.landed()) return Math.round(shown * 1000)
        return steady.at(currentHere, raw, playingHere, c?.playbackParameters?.speed ?: 1f, android.os.SystemClock.elapsedRealtime())
    }
    private val steady = SteadyPosition()

    override fun play(ids: List<String>, start: Int, from: String) {
        if (ids.isEmpty()) return
        // Taken at the tap, before anything else: the song that arrives was chosen (Profile), and sets the mood.
        Profile.chose(ids[start.coerceIn(0, ids.size - 1)])
        MoodSession.picked(ids[start.coerceIn(0, ids.size - 1)])
        start(ids, start, from)
    }

    override fun playAll(ids: List<String>, start: Int, from: String) {
        if (ids.isEmpty()) return
        // A single song is a choice however it was started (app.js playQueue).
        if (ids.size == 1) { Profile.chose(ids[0]); MoodSession.picked(ids[0]) }
        start(ids, start, from)
    }

    // A replacement queue cancels any in-flight refill, even if its first song matches.
    internal var freeSession: Any? = null
        private set
    internal var request = 0L
    /** Freeplay's queue came back after a restart (PlaybackService.restoreNow): it goes on as Freeplay. */
    internal fun resumeFree() { if (freeSession == null) freeSession = Any() }
    override fun freeplay(ids: List<String>) {
        if (ids.isNotEmpty()) start(ids, 0, "Freeplay", free = true)
    }

    private fun start(ids: List<String>, start: Int, from: String, free: Boolean = false) {
        val ticket = ++request
        Stats.radioSeed = null
        val at = start.coerceIn(ids.indices)
        Connect.whenPickReady {
            if (ticket != request) return@whenPickReady
            val shuffle = if (Connect.remote != null) Connect.remoteShuffle() else null
            Connect.select(ids, at, from, free) { startHere(ids, at, from, free, shuffle, ticket) }
        }
    }

    // Media3 delivers the new command set asynchronously after a switch back to
    // this phone. Wait for it before asking the controller to replace its queue.
    private fun withLocalQueue(block: (MediaController) -> Unit) = run { c ->
        if (Connect.remote != null) return@run
        if (c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return@run block(c)
        val ticket = request
        val listener = object : Player.Listener {
            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                if (!availableCommands.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return
                c.removeListener(this)
                if (ticket == request && controller === c && Connect.remote == null) block(c)
            }
        }
        c.addListener(listener)
        main.postDelayed({ c.removeListener(listener) }, Connect.SWITCH_MS)
    }

    internal fun startHere(ids: List<String>, at: Int, from: String, free: Boolean, shuffle: Boolean?, ticket: Long = ++request) {
        if (ticket != request) return
        freeSession = if (free) Any() else null
        Speed.newQueue()
        Perf.start("play")
        seenItems = true
        fromHere = from
        prefs?.edit()?.putString("from", from)?.apply()
        keepKey(if (free) "freeplay" else ShuffleMemory.keyFor(from) ?: Connect.keyOf(from))
        // Shown at once, before the service answers. Starting a song here takes the music to this phone.
        Connect.startingHere(ids[at])
        currentHere = ids[at]
        playingHere = true
        loadingHere = true
        // Shown before the player answers; if it never does (no service, nothing it could play), the spinner
        // still ends: what the player says then, or nothing loading.
        main.removeCallbacks(settleLoading)
        main.postDelayed(settleLoading, SETTLE_MS)
        if (app == null && controller?.isConnected != true) connect(StillMusicApp.instance)
        withLocalQueue { c ->
            if (ticket != request) return@withLocalQueue
            // The tapped song alone first, so it sounds at once however long the list; the songs
            // around it follow a moment later (a long list costs the service a look at every song).
            if (free) {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_OFF
                c.setMediaItems(ids.map { PlaybackService.item(it) }, 0, 0)
                c.prepare()
                c.play()
                return@withLocalQueue
            }
            if (shuffle != null) c.shuffleModeEnabled = shuffle
            c.setMediaItems(listOf(PlaybackService.item(ids[at])), 0, 0)
            c.prepare()
            c.play()
            val before = ids.subList(0, at).map { PlaybackService.item(it) }
            val after = ids.subList(at + 1, ids.size).map { PlaybackService.item(it) }
            if (before.isNotEmpty() || after.isNotEmpty()) main.postDelayed({
                if (ticket != request || controller !== c || Connect.remote != null) return@postDelayed
                // The tapped song could not be played here (not on the phone, home away): the whole list, as before.
                if (c.mediaItemCount == 0) { c.setMediaItems(ids.map { PlaybackService.item(it) }, at, 0); c.prepare(); c.play(); return@postDelayed }
                // Play next or Add to queue during these 350 ms still leaves the rest of the list due.
                if (c.currentMediaItem?.mediaId != ids[at] || c.currentMediaItemIndex != 0 ||
                    (1 until c.mediaItemCount).any { c.getMediaItemAt(it).mediaMetadata.extras?.getBoolean(PlaybackService.QUEUED) != true }) return@postDelayed
                if (after.isNotEmpty()) c.addMediaItems(after)
                if (before.isNotEmpty()) c.addMediaItems(0, before)
            }, 350)
        }
    }

    /** Longer than the service's own patience with a load (Streaming.PATIENCE_MS), which answers first. */
    internal const val SETTLE_MS = Streaming.PATIENCE_MS + 5_000
    private val settleLoading = Runnable {
        val c = controller
        if (c != null && c.isConnected) read(c) else { loadingHere = false; playingHere = false }
    }

    /** When the last play or pause was handled, on the uptime clock (input events' own clock). */
    private var toggledAt = -1L
    /** Presses acted on (tests). */
    internal var toggles = 0

    override fun toggle(at: Long) {
        // A tap made before the last play or pause was handled (it waited while the main thread was busy) was meant
        // for the state before, which it already got: two such taps would undo each other, so the later one does nothing.
        if (at > 0 && at < toggledAt) return
        toggledAt = android.os.SystemClock.uptimeMillis() + 50 // about when the change is on screen
        toggles++
        Connect.whenRouted {
            if (Connect.remote != null) Connect.toggleRemote() else toggleHere()
        }
    }

    private fun toggleHere() = run { c ->
        // The controller can bind after another device has taken over.
        if (Connect.remote != null) return@run
        if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) { if (c.playbackState == Player.STATE_ENDED) c.seekTo(0); c.prepare() }
        if (c.isPlaying || c.playWhenReady) c.pause() else c.play()
    }

    override fun next() = next(null)
    // The service decides where it goes (QueuePicks.next): the skip path, or what the screens showed ([expect]).
    override fun next(expect: String?) {
        if (Connect.remote != null) return Connect.tell("next")
        MoodTree.expect(expect)
        run { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
    }
    override fun skipNext(): String? {
        val first = upNext.firstOrNull()
        if (Connect.remote != null) return first?.id
        return MoodTree.target(currentHere, positionMs(), first?.queued == true) ?: first?.id
    }
    override fun skipAfter(id: String): String? {
        if (Connect.remote != null) return null
        val s = MoodTree.tree?.skip ?: return null
        val i = s.indexOfFirst { it.mediaId == id }
        return if (i < 0) null else s.getOrNull(i + 1)?.mediaId
    }
    override val altNext: String? get() = if (Connect.remote != null) null else MoodTree.alt
    override fun previous() {
        if (Connect.remote != null) return Connect.tell("prev")
        // Back to the start of a song heard a while is a replay; near its start, the song before is chosen (app.js prev).
        if (positionMs() > 3000 || previousId == null) Profile.replay(currentId) else { Profile.chose(previousId); previousId?.let(MoodSession::picked) }
        run { it.seekToPrevious() }
    }
    override fun previousSong() {
        if (Connect.remote != null) return Connect.tell("prev")
        if (previousId != null) { Profile.chose(previousId); previousId?.let(MoodSession::picked) } else Profile.replay(currentId)
        run { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
    }
    override fun seek(ms: Long) { if (Connect.remote != null) Connect.tell("seek", ms.coerceAtLeast(0) / 1000.0) else run { it.seekTo(ms.coerceAtLeast(0)) } }

    /** Play next goes first, Add to queue after the songs already queued by hand. */
    override fun insertAll(ids: List<String>, next: Boolean): List<String> {
        if (ids.isEmpty()) return emptyList()
        if (currentId == null) { playAll(ids, 0, ""); return emptyList() }
        ids.forEach(Profile::queued)
        ids.forEach(MoodSession::picked)
        ids.forEach { Diary.note("queued", it, if (next) "next" else "last") }
        if (Connect.remote != null) {
            // The wire accepts one entry at a time. Each Play next goes above the previous one.
            val edits = ids.map { QueueEdit(if (next) "playNext" else "add", id = it) }
            (if (next) edits.asReversed() else edits).forEach(Connect::editQueue)
            return edits.map { it.editId }
        }
        val items = ids.map { PlaybackService.item(it, queued = true, playNext = next) }
        withLocalQueue { c ->
            c.addMediaItems(PlaybackService.queueSlot(c, next), items)
        }
        return items.mapNotNull { it.mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID) }
    }

    override fun jump(entry: QueueEntry) = if (entry.index < 0) Unit else { Profile.chose(entry.id); MoodSession.picked(entry.id); jumpTo(entry) }
    private fun jumpTo(entry: QueueEntry) = run { it.seekTo(entry.index, 0); if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() }
    override fun remove(entry: QueueEntry) { Diary.note("unqueued", entry.id); edit(entry, QueueEdit("remove", entry.entryId)) }

    override fun move(entry: QueueEntry, places: Int) {
        Diary.note("moved", entry.id, places)
        if (places < 0) { Profile.queued(entry.id); MoodSession.picked(entry.id) }
        val rows = upNext.toMutableList()
        val pos = rows.indexOfFirst { it.entryId != null && it.entryId == entry.entryId }
        if (pos < 0) {
            if (Connect.remote != null) Connect.queueFailed()
            return
        }
        rows.removeAt(pos)
        val to = (pos + places).coerceIn(0, rows.size)
        if (to != pos) moveRelative(entry, rows.getOrNull(to - 1))
    }

    override fun moveAfter(entry: QueueEntry, after: QueueEntry?, places: Int) {
        Diary.note("moved", entry.id, places)
        if (places < 0) { Profile.queued(entry.id); MoodSession.picked(entry.id) }
        moveRelative(entry, after)
    }

    private fun moveRelative(entry: QueueEntry, after: QueueEntry?) {
        if (after != null && after.entryId == null) return Connect.queueFailed()
        edit(entry, QueueEdit("move", entry.entryId, after?.entryId))
    }

    private fun edit(entry: QueueEntry, change: QueueEdit) {
        // A gesture begun before a route change cannot edit the other player's queue.
        if (entry.entryId == null || entry.owner?.id != Connect.remote?.id || entry.owner?.run != Connect.remote?.run) return Connect.queueFailed()
        if (Connect.remote != null) {
            if (upNext.none { it.entryId == entry.entryId }) return Connect.queueFailed()
            Connect.editQueue(change)
        } else if (!Connect.editHere(change)) Connect.queueFailed()
    }

    override fun shuffleTo(on: Boolean) {
        if (Connect.remote != null) Connect.tell("shuffle", if (on) 1.0 else 0.0)
        else run { it.shuffleModeEnabled = on }
    }
    override fun cycleRepeat() {
        if (Connect.remote != null) Connect.tell("repeat", if (Connect.remoteRepeat()) 0.0 else 1.0)
        else repeatHere()
    }
    private fun repeatHere() = run {
        it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
    }
}

/**
 * This phone's place for the clock and the line at another speed than 1x. The controller guesses between the
 * service's reports, and away from 1x its guesses and the reports disagree by tens of ms either way, so the
 * seconds stepped back and forth and the line twitched (December 2026). Here the place runs on at the
 * song's speed, never back while playing, and leans into the reports gently; a seek, a new song, a pause or
 * a gap over [SNAP_MS] takes the report at once. At 1x the report is used as it is.
 */
internal class SteadyPosition {
    private var song: String? = null
    private var shown = 0.0
    private var atMs = -1L
    private var was = false

    fun at(id: String?, raw: Long, playing: Boolean, speed: Float, nowMs: Long): Long {
        val smooth = playing && was && id == song && atMs >= 0 && speed != 1f
        val expected = if (smooth) shown + (nowMs - atMs).coerceAtLeast(0) * speed.toDouble() else raw.toDouble()
        val off = raw - expected
        shown = when {
            !smooth || kotlin.math.abs(off) > SNAP_MS -> raw.toDouble()
            // A fifth of the difference per reading (about every frame): met within a few hundred ms, never a step.
            else -> maxOf(expected + off * LEAN, if (playing) shown else 0.0)
        }
        song = id; atMs = nowMs; was = playing
        return Math.round(shown)
    }

    companion object {
        const val SNAP_MS = 1500.0
        const val LEAN = 0.2
    }
}
