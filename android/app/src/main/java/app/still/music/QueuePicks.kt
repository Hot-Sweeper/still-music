package app.still.music

import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import app.still.music.listen.Goosebumps
import app.still.music.listen.Listening
import app.still.music.listen.Mood
import app.still.music.listen.Mood.How
import app.still.music.listen.MoodNumbers
import app.still.music.listen.MoodPick
import app.still.music.listen.SoundSpace
import java.util.concurrent.Executors
import kotlin.random.Random

/** Autoplay, under the contract key the desktop uses too. */
internal object Autoplay {
    var on by mutableStateOf(true); private set
    var changed: (() -> Unit)? = null

    // Kept by the packs engine (Packed): a pack may change it, your own choice wins.
    init { Packed.follow("Autoplay") { val v = Packed.bool("playback.autoplay", true); if (v != on) { on = v; changed?.invoke() } } }

    fun use(enabled: Boolean) {
        on = enabled
        Packed.set("playback.autoplay", enabled)
        changed?.invoke()
    }
}

internal fun exploringToast(refresh: () -> Unit) {
    Toasts.show(StillMusicApp.text(R.string.exploring), StillMusicApp.text(R.string.undo)) {
        Stats.endExploring()
        refresh()
    }
}

/** A snapshot in play order. Keep the actual entries, including duplicates added by hand. */
@OptIn(UnstableApi::class)
internal class PickQueue(private val player: ExoPlayer) {
    private val shuffle = player.shuffleModeEnabled
    private val order = PlaybackService.playOrder(player)
    private val items = order.map(player::getMediaItemAt)
    private val at = order.indexOf(player.currentMediaItemIndex)
    private val future = (at + 1) until items.size
    private fun MediaItem.flag(key: String) = mediaMetadata.extras?.getBoolean(key) == true
    private fun MediaItem.key() = mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID) ?: mediaId

    val current get() = items[at].mediaId
    val currentEntry get() = items[at].key()
    val first = player.getMediaItemAt(0).mediaId
    val left get() = items.size - at - 1
    val added = future.mapNotNull { i -> items[i].takeIf { it.flag(PlaybackService.QUEUED) }?.mediaId }
    fun id(i: Int) = items[i].mediaId
    fun item(i: Int) = items[i]
    fun entry(i: Int) = items[i].key()
    /** The song a plain Next plays: the queue's next one. */
    val next: MediaItem? get() = items.getOrNull(at + 1)
    /** The first song ahead that you did not put there yourself (a list's next, or one Still picked). */
    val nextOwn: Int? get() = future.firstOrNull { !items[it].flag(PlaybackService.QUEUED) }

    /** Still's picks ahead (only autoplay's, with [autoplayOnly]), never one you queued, nor one you picked this session ([keep]). */
    fun replaceable(autoplayOnly: Boolean, keep: Set<String> = emptySet()): List<Int> = future.filter { i ->
        !items[i].flag(PlaybackService.QUEUED) && (!autoplayOnly || items[i].flag(PlaybackService.AUTO)) && items[i].mediaId !in keep
    }
    /** Everything ahead you did not queue: a list's songs and autoplay's after them, in play order. */
    fun notQueued(): List<Int> = future.filter { !items[it].flag(PlaybackService.QUEUED) }
    fun isAuto(i: Int) = items[i].flag(PlaybackService.AUTO)
    /** The songs ahead that stay where they are around [window], in play order: yours (queued or [picked]) true, your list's false. */
    fun staying(window: List<Int>, picked: Set<String>): List<Pair<String, Boolean>> {
        val w = window.toSet()
        return future.filter { it !in w }.map { items[it].mediaId to (items[it].flag(PlaybackService.QUEUED) || items[it].mediaId in picked) }
    }

    fun kept(removing: List<Int>): List<String> {
        val remove = removing.toSet()
        return items.filterIndexed { i, _ -> i !in remove }.map { it.mediaId }
    }

    private fun stale() = at < 0 || player.currentMediaItemIndex != order[at] || player.shuffleModeEnabled != shuffle ||
        player.mediaItemCount != items.size || (shuffle && PlaybackService.playOrder(player) != order) ||
        order.indices.any { player.getMediaItemAt(order[it]).key() != items[it].key() }

    /**
     * The same songs in the places [window] holds, in the order of [items] (their entries): a shuffled list only gets
     * a new play order, so the list under it stays as it was (shuffle off goes back to it). Rejected when late, as [apply].
     */
    fun reorder(window: List<Int>, items: List<MediaItem>): Boolean {
        if (!shuffle) return apply(window, items)
        if (stale()) return false
        val byEntry = window.associateBy { this.items[it].key() }
        val to = items.map { byEntry[it.key()] ?: return false }
        if (to.toSet() != window.toSet()) return false
        val next = order.toIntArray()
        window.forEachIndexed { k, slot -> next[slot] = order[to[k]] }
        player.setShuffleOrder(DefaultShuffleOrder(next, Random.nextLong()))
        return true
    }

    /** Reject a late result if someone skipped, moved, added or replaced a song during the walk. */
    fun apply(removing: List<Int>, fresh: List<MediaItem>): Boolean {
        if (stale()) return false

        val remove = removing.toSet()
        if (!shuffle) {
            val from = removing.firstOrNull() ?: items.size
            val keep = (from until items.size).filterNot { it in remove }.map(items::get)
            player.replaceMediaItems(from, items.size, keep + fresh)
        } else {
            // Keep the underlying album and the played part of the shuffle in their original order.
            val gone = removing.map { order[it] }.sortedDescending()
            for (index in gone) player.removeMediaItem(index)
            val keep = order.filterIndexed { i, _ -> i !in remove }.map { index -> index - gone.count { it < index } }
            player.addMediaItems(fresh)
            val next = keep + fresh.indices.map { it + keep.size }
            player.setShuffleOrder(DefaultShuffleOrder(next.toIntArray(), Random.nextLong()))
        }
        return true
    }
}

/**
 * The two ways on from the song that plays (docs/mood.md, rule 5): the queue holds the heard path (Up next shows it,
 * a song that runs out or blends over goes on to it), [skip] the skip path, put in place of the first [size] of
 * Still's songs ahead when the song is left early, so its first plays at once. A list in the mood's order ([reorder])
 * has the same songs either way, in the skip path's order.
 */
internal class Tree(val entry: String, val id: String, val skip: List<MediaItem>, val size: Int, val reorder: Boolean, val entries: Set<String>) {
    val first: String? get() = skip.firstOrNull()?.mediaId
}

/** What a skip plays now, for every way to skip and for the screens (the cover's peek). On the main thread. */
internal object MoodTree {
    @Volatile var tree: Tree? = null
        internal set(v) { field = v; alt = v?.first; onChange?.invoke() }
    /** The skip path changed: the media session names the song Next really brings (SessionCard). */
    @Volatile internal var onChange: (() -> Unit)? = null
    /** The skip path's first song (its cover is fetched with the next one's). */
    var alt by mutableStateOf<String?>(null); private set
    /** The song the screens showed for the press under way (a cover or the pill let go), and when. */
    @Volatile private var expect: Pair<String, Long>? = null
    fun expect(id: String?) { expect = id?.let { it to android.os.SystemClock.uptimeMillis() } }
    fun takeExpect(): String? = expect?.also { expect = null }?.takeIf { android.os.SystemClock.uptimeMillis() - it.second < 3_000 }?.first

    /**
     * The song Next plays now with the song [id] playing at [positionMs], when it is not the queue's next one: the skip
     * path's first while the song is left early (and nothing you queued comes first), else null.
     */
    fun target(id: String?, positionMs: Long, nextQueued: Boolean): String? {
        val t = tree ?: return null
        if (id == null || t.id != id || nextQueued) return null
        val snap = StillMusicApp.instance.library.now
        val d = snap.track(id)?.duration ?: 0.0
        return if (MoodSession.pressNow(Profile.meter, id, positionMs, d, id in snap.liked, Touches.doneFor(id)) == How.Skipped) t.first else null
    }
}

/**
 * One worker for the ways the phone picks songs (docs/mood.md). Freeplay, autoplay, a radio and the tail after your
 * own list all pick through the mood; while a song plays both paths on are ready ([Tree]), and every way to skip goes
 * through [next]. Never change a remote queue.
 */
@OptIn(UnstableApi::class)
internal class QueuePicks(private val current: () -> ExoPlayer?) {
    private val app get() = StillMusicApp.instance
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "radio").apply { priority = Thread.MIN_PRIORITY } }
    private val readier = Executors.newSingleThreadExecutor { r -> Thread(r, "skip-ready").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
    private var generation = 0L
    private enum class Action { TopUp, Plan, Refresh, Mood, Disable }
    private val topUp = Runnable { pick(Action.TopUp) }
    private var moodRequest = 0L
    private val mood = Runnable { if (Playback.request == moodRequest) pick(Action.Mood) }
    /** The entry a plan is being worked out for, and a press waiting for it (a skip right as a song began). */
    private var planning: String? = null
    private var planTicket = 0L
    private var waiting: Runnable? = null
    /** Songs queued by hand while this queue (Playback.request) plays: a shuffled list or a big one then goes in the mood's order. */
    private var ownFor = -1L
    /** Plans that came back from the worker, applied or too late (tests wait for one). */
    internal var settled = 0L; private set

    /**
     * Something was done in the song that plays (Touches) or a song ahead was turned down: both paths on are worked out
     * again [ms] later (a burst counts once, app.js planSoon(600)). Nothing is polled: only a touch starts it.
     */
    private val retouch = Runnable { pick(Action.Plan) }
    fun touched(ms: Long) {
        app.main.removeCallbacks(retouch)
        app.main.postDelayed(retouch, ms)
    }

    /** Only an insertion from our own controller starts the timer. A list or burst counts once. */
    fun moodSoon() {
        moodRequest = Playback.request
        ownFor = Playback.request
        app.main.removeCallbacks(mood)
        app.main.postDelayed(mood, 600)
    }

    fun start() {
        Autoplay.changed = { pick(if (Autoplay.on) Action.TopUp else Action.Disable) }
    }

    fun close() {
        generation++
        Autoplay.changed = null
        app.main.removeCallbacks(topUp)
        app.main.removeCallbacks(mood)
        app.main.removeCallbacks(retouch)
        waiting?.let { app.main.removeCallbacks(it) }
        waiting = null
        MoodTree.tree = null
        worker.shutdown()
        readier.shutdown()
    }

    private fun MediaItem.flag(key: String) = mediaMetadata.extras?.getBoolean(key) == true
    private fun MediaItem.entry() = mediaMetadata.extras?.getString(PlaybackService.ENTRY_ID) ?: mediaId

    /** Put a saved second song in Still's next slot. A tapped song starts alone, so only the
     * delayed top up may treat an empty tail as an autoplay slot (Playback.startHere). */
    fun keepPair(topUp: Boolean = false) {
        val player = current() ?: return
        if (!Connect.mine() || PlaybackService.following || player.shuffleModeEnabled || player.repeatMode == Player.REPEAT_MODE_ONE) return
        val id = player.currentMediaItem?.mediaId ?: return
        val next = player.currentMediaItemIndex + 1
        val end = player.mediaItemCount
        val free = Playback.freeSession != null
        val radio = Stats.radioSeed != null && player.getMediaItemAt(0).mediaId == Stats.radioSeed
        val auto = if (next == end) {
            if (!topUp || player.repeatMode != Player.REPEAT_MODE_OFF || (!free && !Autoplay.on)) return
            !free
        } else player.getMediaItemAt(next).mediaMetadata.extras?.getBoolean(PlaybackService.AUTO) == true
        if (!free && !radio && !auto) return
        if ((next until end).any { player.getMediaItemAt(it).mediaMetadata.extras?.getBoolean(PlaybackService.QUEUED) == true }) return
        val skip = (0 until minOf(next + 1, end)).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
        val to = ShuffleMemory.after(id, app.library.now, skip) ?: return
        // A goosebumps pair still never brings back the sort of song you just skipped.
        if (!pairFits(to)) return
        val later = (next + 1 until end).firstOrNull { player.getMediaItemAt(it).mediaId == to }
        if (later != null && (player.getMediaItemAt(later).mediaMetadata.extras?.getBoolean(PlaybackService.AUTO) == true) == auto) {
            player.moveMediaItem(later, next)
        } else {
            val item = PlaybackService.resolve(app, PlaybackService.item(to, auto = auto)) ?: return
            if (later != null) player.removeMediaItem(later)
            player.addMediaItem(next, item)
        }
    }

    private fun pairFits(id: String): Boolean {
        val t = Listening.space.byId[id]?.takeIf { it.v != null } ?: return true
        return (MoodSession.mood() ?: return true).tier(t) < 2
    }

    /**
     * A new song plays. What the one before was (picked, heard, skipped) is in the mood already (MoodSession): both
     * paths on from this one are worked out again, in every mode (rule 4). [skipped] is Stats' word (a real skip).
     */
    @Suppress("UNUSED_PARAMETER")
    fun arrived(skipped: Boolean, startedExploring: Boolean) {
        // The tree was the song before's.
        MoodTree.tree = null
        keepPair()
        if (startedExploring) {
            exploringToast { if (!worker.isShutdown) pick(Action.Refresh) }
            pick(Action.Refresh)
        } else pick(Action.Plan)
        schedule()
    }

    /** The rest of a list arrived around the song that plays (Playback.startHere): a radio's paths can be laid now. */
    fun listArrived() = pick(Action.Plan)

    private fun schedule() {
        app.main.removeCallbacks(topUp)
        // Playback.startHere sends the song first, then the rest of the list 350 ms later.
        app.main.postDelayed(topUp, if (Playback.freeSession != null) 0L else 500L)
    }

    /* ------------------------------------------------------------ the skip */

    /**
     * Every way to skip forward by hand (Next in the app, the cover, the pill, the notification, lock screen,
     * headphones, the car, Still Connect's next) comes here: a song left early goes on to the skip path's first song,
     * one heard long enough to the queue's next (the heard path); songs you queued come first either way. What the
     * screens showed for the press ([MoodTree.expect]) is what plays. False: not for us, the player skips as it would.
     */
    fun next(player: ExoPlayer): Boolean {
        if (!Connect.mine() || PlaybackService.following || !player.hasNextMediaItem()) return false
        val item = player.currentMediaItem ?: return false
        val expect = MoodTree.takeExpect()
        if (waiting != null) return true // a press already waits for this song's skip path
        val id = item.mediaId
        val snap = app.library.now
        val how = MoodSession.pressNow(Profile.meter, id, player.currentPosition, snap.track(id)?.duration ?: 0.0, id in snap.liked, Touches.doneFor(id))
        val queue = PickQueue(player)
        val nextQueued = queue.next?.flag(PlaybackService.QUEUED) == true
        val tree = MoodTree.tree?.takeIf { it.entry == item.entry() }
        // What the screens showed wins: the skip path's first, or the queue's next (then the path is the heard one).
        val shown = expect?.takeIf { !nextQueued && it != queue.next?.mediaId }
        val skipPath = !nextQueued && (shown != null || (expect == null && how == How.Skipped))
        MoodSession.decide(id, if (shown != null) How.Skipped else how)
        if (skipPath && tree == null && planning == item.entry() && shown == null) {
            // The song just began and its skip path is a moment away: the press waits for it (never long).
            val press = Runnable { waiting = null; go(player, item.entry(), null) }
            waiting = press
            app.main.postDelayed(press, MoodNumbers.WAIT_MS)
            return true
        }
        if (skipPath) go(player, item.entry(), shown) else player.seekToNextMediaItem()
        return true
    }

    /** The skip path's first song now ([shown]: this one, as the screens showed it), then on to it. */
    private fun go(player: ExoPlayer, entry: String, shown: String?) {
        if (current() !== player || player.currentMediaItem?.entry() != entry) return
        val tree = MoodTree.tree?.takeIf { it.entry == entry }
        var skip = tree?.skip.orEmpty()
        if (shown != null && skip.firstOrNull()?.mediaId != shown) {
            // A newer plan changed the skip path since the cover showed it: the one shown, then the rest.
            val first = PlaybackService.resolve(app, PlaybackService.item(shown, auto = tree?.skip?.firstOrNull()?.flag(PlaybackService.AUTO) == true))
            skip = listOfNotNull(first) + skip.filter { it.mediaId != shown }
        }
        if (skip.isNotEmpty()) {
            val queue = PickQueue(player)
            val window = windowOf(queue, tree, skip)
            if (window != null) { if (tree?.reorder == true) queue.reorder(window, skip) else queue.apply(window, skip) }
        }
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
    }

    /** Where the skip path goes in the queue as it is now: Still's songs ahead the tree was worked out for. */
    private fun windowOf(queue: PickQueue, tree: Tree?, skip: List<MediaItem>): List<Int>? {
        val free = Playback.freeSession != null
        val radio = Stats.radioSeed != null && queue.first == Stats.radioSeed
        if (tree?.reorder == true) {
            // The same songs in another order: only while every one of them is still there.
            val ahead = queue.notQueued()
            return ahead.takeIf { a -> a.map(queue::entry).toSet() == tree.entries }
        }
        val all = queue.replaceable(autoplayOnly = !free && !radio, MoodSession.pickedIds())
        val own = queue.nextOwn
        if (own == null || (!free && !radio && !queue.isAuto(own))) return null
        return all.take(maxOf(tree?.size ?: skip.size, 1))
    }

    /* ------------------------------------------------------------ the picks */

    private enum class Mode { Free, Radio, Auto, Ordered }

    private fun pick(action: Action) {
        val player = current() ?: return
        if (!Connect.mine() || PlaybackService.following || player.mediaItemCount == 0) return
        val free = Playback.freeSession
        val seed = Stats.radioSeed
        val autoplay = Autoplay.on
        val repeat = player.repeatMode
        val limit = if (free != null) 2 else 10
        if (action == Action.Disable) {
            ++generation
            app.main.removeCallbacks(topUp)
            MoodTree.tree = null
            val q = PickQueue(player)
            val auto = q.replaceable(autoplayOnly = true)
            if (auto.isNotEmpty()) q.apply(auto, emptyList())
            return
        }
        if (repeat != Player.REPEAT_MODE_OFF) { MoodTree.tree = null; return }
        if (action == Action.TopUp) {
            if (free == null && !autoplay) return
            // A plan under way tops up by itself; this one looks again a moment after it.
            if (planning != null) { app.main.removeCallbacks(topUp); app.main.postDelayed(topUp, 300); return }
            if (player.currentMediaItemIndex == player.mediaItemCount - 1) keepPair(topUp = true)
            // A long ordinary list needs no snapshot on each transition.
            if (!player.shuffleModeEnabled && player.mediaItemCount - player.currentMediaItemIndex - 1 >= limit) return
        }
        if (action == Action.Plan && free == null && ownFor != Playback.request && !player.shuffleModeEnabled &&
            !(seed != null && player.getMediaItemAt(0).mediaId == seed) && player.mediaItemCount - player.currentMediaItemIndex - 1 >= limit) {
            // In the middle of a long list of your own: Next plays its next song (rule 7), nothing to work out.
            val next = player.getMediaItemAt(player.currentMediaItemIndex + 1)
            if (!next.flag(PlaybackService.AUTO) && !next.flag(PlaybackService.QUEUED)) { MoodTree.tree = null; return }
        }
        val queue = PickQueue(player)
        val radio = seed != null && queue.first == seed
        val picked = MoodSession.pickedIds()
        val mode = when {
            free != null -> Mode.Free
            radio -> Mode.Radio
            ownFor == Playback.request && (player.shuffleModeEnabled || Playback.listKey in BIG_LISTS) && queue.notQueued().any { !queue.isAuto(it) } -> Mode.Ordered
            else -> Mode.Auto
        }
        val own = queue.nextOwn
        val all = when (mode) {
            Mode.Ordered -> queue.notQueued()
            Mode.Auto -> queue.replaceable(autoplayOnly = true, picked)
            else -> queue.replaceable(autoplayOnly = false, picked)
        }
        // Two paths only where Still chooses the next song: Freeplay, a radio, autoplay's tail, a list in the mood's order.
        val branches = action != Action.TopUp && (mode != Mode.Auto || (own != null && queue.isAuto(own)))
        // The positions the heard path fills (the skip path would fill the same), and the songs it adds at the end.
        val window = when {
            // Exploring began, or you queued songs: all Still lined up ahead is picked again from the new mood.
            action == Action.Refresh || action == Action.Mood -> all
            !branches -> emptyList()
            mode == Mode.Free || mode == Mode.Ordered -> all
            else -> all.take(MoodNumbers.AHEAD)
        }
        // A tapped song starts alone and its list follows a moment later: only the delayed top up treats an empty tail as the end.
        val alone = queue.left == 0 && action != Action.TopUp
        val extra = when {
            mode == Mode.Free -> maxOf(0, MoodNumbers.FREE_AHEAD - all.size)
            mode == Mode.Ordered || !autoplay || alone -> 0
            queue.left < limit -> 20
            else -> 0
        }
        if (window.isEmpty() && extra == 0) {
            if (!branches) MoodTree.tree = null
            return
        }
        val ticket = ++generation
        if (action != Action.TopUp) app.main.removeCallbacks(topUp)
        val radioCount = if (mode == Mode.Radio) window.count { !queue.isAuto(it) } else 0
        val kept = queue.kept(window)
        val request = Playback.request
        val snap = app.library.now
        val entry = queue.currentEntry
        val cur = queue.current
        val curProbe = MoodSession.playingProbe
        val version = MoodSession.version
        // What you did in the song so far: how strongly it counts on the heard path (app.js heardWith).
        val done = Touches.doneFor(cur)
        if (branches) { planning = entry; planTicket = ticket }
        val windowIds = window.map(queue::id)
        // The songs that play before the picks (yours, your list's): the paths go on from them, yours counted as
        // picked and your list's as heard where they will play (app/upnext.js plan).
        val ahead = queue.staying(window, picked)
        val windowItems = window.map(queue::item)
        worker.execute { try {
            val t0 = android.os.SystemClock.uptimeMillis()
            val space = Listening.space
            val all = MoodSession.now()
            // A radio reads the session from its own song on: starting it is a new moment. Freeplay's first songs read how
            // an earlier session like this one began, until this one has three of its own.
            val events = if (mode == Mode.Radio) all.indexOfLast { it.id == seed }.let { if (it >= 0) all.drop(it) else all }
                else if (mode == Mode.Free) MoodSession.freeplayEvents(all) else all
            val at = MoodSession.clock()
            val mine = ahead.filter { it.second }.mapTo(HashSet()) { it.first }
            val before = events.filterNot { it.how == How.Picked && it.id in mine }
            val then = ahead.map { (id, yours) -> Mood.Event(id, if (yours) How.Picked else How.Heard, at) }
            val with = MoodSession.heardWith(events.any { it.id == cur && it.how == How.Picked }, done, Mood.searchRun(all))
            val heardEvents = before.filterNot { with.how == How.Skipped && it.id == cur && it.how == How.Picked } +
                Mood.Event(cur, with.how, at, with.w, curProbe) + then
            val skipEvents = before.filterNot { it.id == cur && it.how == How.Picked } + Mood.Event(cur, How.Skipped, at, probe = curProbe) + then
            val pool = poolOf(snap, space, mode == Mode.Free)
            val keep = (kept.takeLast(40) + snap.history.take(30)).toSet()
            val n = window.size + extra
            val moments = if (mode == Mode.Ordered) emptyList() else ShuffleMemory.moments()
            val may = mode != Mode.Ordered && branches && ahead.isEmpty() && MoodSession.probeAllowed(heardEvents, curProbe)
            // It stands here as it stood before a moment that gave goosebumps: a song that does what that one did.
            val leap = may && moments.isNotEmpty() && Math.random() < Goosebumps.LEAP_CHANCE &&
                (Goosebumps.Learned.of(heardEvents, moments) { space.byId[it] }?.fit ?: 0.0) >= Goosebumps.LEAP_FROM
            val probe = may && !leap && Math.random() < MoodNumbers.PROBE_CHANCE
            fun path(ev: List<Mood.Event>, safest: Boolean, probe: Boolean, leap: Boolean = false): List<MediaItem> =
                if (mode == Mode.Ordered) reorder(snap, space, ev, windowItems, cur)
                else walk(snap, space, pool, ev, n, keep, cur, kept, mode, safest, probe, moments, leap).let { (ids, risky) ->
                    ids.mapIndexedNotNull { i, id ->
                        PlaybackService.resolve(app, PlaybackService.item(id, auto = (mode == Mode.Auto || (mode == Mode.Radio && i >= radioCount)), probe = i == 0 && id == risky))
                    }
                }
            val heard = path(heardEvents, safest = false, probe = probe, leap = leap)
            val skip = if (branches) path(skipEvents, safest = curProbe, probe = false) else emptyList()
            Perf.log("mood plan ${android.os.SystemClock.uptimeMillis() - t0}ms: ${pool.size} songs, $n ahead, two paths $branches")
            app.main.post {
                if (planTicket == ticket) planning = null
                settled++
                if (ticket != generation || current() !== player || !Connect.mine() || PlaybackService.following ||
                    Playback.request != request || Playback.freeSession !== free || Stats.radioSeed != seed ||
                    player.repeatMode != repeat || autoplay != Autoplay.on || MoodSession.version != version) { release(ticket); return@post }
                if (heard.isNotEmpty()) {
                    // Only what changed: the songs the queue already holds in the same places stay as they are.
                    var same = 0
                    while (same < window.size && same < heard.size && heard[same].mediaId == windowIds[same]) same++
                    val unchanged = same == window.size && heard.size == window.size
                    val done = unchanged || if (mode == Mode.Ordered) queue.reorder(window.drop(same), heard.drop(same)) else queue.apply(window.drop(same), heard.drop(same))
                    if (!done) { release(ticket); return@post }
                    // Steering a radio or refreshing autoplay can replace the very next song.
                    if (mode != Mode.Ordered) keepPair()
                }
                if (branches && skip.isNotEmpty()) {
                    val q = PickQueue(player)
                    val entries = if (mode == Mode.Ordered) q.notQueued().map(q::entry).toSet() else emptySet()
                    if (q.currentEntry == entry) {
                        MoodTree.tree = Tree(entry, cur, skip, if (mode == Mode.Free) Int.MAX_VALUE else maxOf(n, 1), mode == Mode.Ordered, entries)
                        val first = skip.first()
                        if (first.mediaId != q.next?.mediaId) ready(player, first)
                    }
                }
                release(ticket)
            }
        } catch (e: Exception) {
            android.util.Log.w("StillMood", "plan", e)
            app.main.post { if (planTicket == ticket) planning = null; settled++; release(ticket) }
        } }
    }

    /**
     * A press that waited for this song's skip path goes now. An older plan coming back while a newer one is under way
     * says nothing: the press waits for the newer one (at most [MoodNumbers.WAIT_MS] in all), never the heard path's song.
     */
    private fun release(ticket: Long) {
        if (planning != null && planTicket != ticket) return
        val w = waiting ?: return
        app.main.removeCallbacks(w)
        w.run()
    }

    /** The songs the mood may pick from: those the phone has heard, in the library (Freeplay: those it may play now). */
    private fun poolOf(snap: Snapshot, space: Listening.Space, free: Boolean): List<SoundSpace.Song> {
        val ok = if (free) Freeplay.eligible(snap).mapTo(HashSet()) { it.id } else null
        return space.songs.filter { it.v != null && snap.byId[it.id] != null && (ok == null || it.id in ok) }
    }

    /**
     * One path: the mood after [events] picks [n] songs (rule 1), from the last song you wanted (app/upnext.js pickBy).
     * [probe]: its first is something risky (rule 6): near what you like but off the mood's energy (tier 1, never like
     * what you skipped), as a plain walk would choose it. [safest]: after a skipped probe, a song you know that fits
     * best, with no chance in it. A small library heard through: songs from earlier in the session come again rather
     * than nothing. Without a mood yet (nothing known about this session), as before: Freeplay's scoring, or a plain
     * radio from the song before.
     */
    private fun walk(snap: Snapshot, space: Listening.Space, pool: List<SoundSpace.Song>, events: List<Mood.Event>, n: Int, keep: Set<String>,
                     cur: String, kept: List<String>, mode: Mode, safest: Boolean, probe: Boolean,
                     moments: List<Goosebumps.Moment>, leap: Boolean): Pair<List<String>, String?> {
        if (n <= 0) return emptyList<String>() to null
        val mood = Mood.of(events) { space.byId[it] }
        if (mood == null) {
            if (mode == Mode.Free) return Freeplay.batch(snap, kept.takeLast(40)).take(n) to null
            val from = space.byId[kept.lastOrNull() ?: cur]?.takeIf { it.v != null } ?: space.byId[cur]?.takeIf { it.v != null } ?: return emptyList<String>() to null
            return Stats.radio(space, snap, from, n, keep) to null
        }
        val seed = events.lastOrNull { it.how != How.Skipped && space.byId[it.id]?.v != null }?.let { space.byId[it.id] }
            ?: space.byId[cur]?.takeIf { it.v != null } ?: return emptyList<String>() to null
        val skip = keep + events.map { it.id } + cur
        val taste = Stats.tasteOf(snap)
        val lib = MoodPick.Lib({ space.byId[it] }, taste, Recommendations.result.scores, Stats.exploring, Profile.clock(),
            Goosebumps.Learned.of(events, moments) { space.byId[it] }, SoundSpace.mixOf(events.mapNotNull { space.byId[it.id] }, taste))
        return MoodPick.pick(events, n, mood, seed, pool, lib, skip, setOf(cur) + listOfNotNull(events.lastOrNull()?.id), safest, probe, leap = leap)
    }

    /**
     * A shuffled list (or All songs, Liked songs, New arrivals) once you queued songs of your own (rule 7): what is left
     * in the mood's order, the same songs, none lost, none added. The first [MoodNumbers.ORDER_AHEAD] by the mood, the
     * rest after them as they were; autoplay's songs stay at the end.
     */
    private fun reorder(snap: Snapshot, space: Listening.Space, events: List<Mood.Event>, items: List<MediaItem>, cur: String): List<MediaItem> {
        val list = items.filter { !it.flag(PlaybackService.AUTO) }
        val auto = items.filter { it.flag(PlaybackService.AUTO) }
        val mood = Mood.of(events) { space.byId[it] } ?: return items
        val seed = events.lastOrNull { it.how != How.Skipped && space.byId[it.id]?.v != null }?.let { space.byId[it.id] }
            ?: space.byId[cur]?.takeIf { it.v != null } ?: return items
        val pool = list.mapNotNull { space.byId[it.mediaId]?.takeIf { s -> s.v != null } }.distinctBy { it.id }
        val first = Stats.moodRadio(snap, pool, seed, mood, MoodNumbers.ORDER_AHEAD, emptySet(), MoodNumbers.DICE)
        val left = list.toMutableList()
        val out = ArrayList<MediaItem>(items.size)
        for (id in first) { val i = left.indexOfFirst { it.mediaId == id }; if (i >= 0) out += left.removeAt(i) }
        return out + left + auto
    }

    /**
     * The skip path's first song starts without a wait: on the phone already, nothing to do; streamed, its first
     * seconds ([MoodNumbers.READY_S], plus room for its tags) go into the stream cache once it differs from the queue's
     * next, a moment after the song that plays has started. One small request per song at most.
     */
    private var readied: String? = null
    private fun ready(player: ExoPlayer, item: MediaItem) {
        val id = item.mediaId
        if (id == readied || !Streaming.fromHome(item) || Streaming.local(id) != null || !Sync.connected) return
        readied = id
        val t = app.library.now.track(id) ?: return
        val rate = if (t.size > 0 && t.duration > 0) t.size / t.duration else 40_000.0
        val bytes = minOf(MoodNumbers.READY_MAX, (rate * MoodNumbers.READY_S).toLong() + MoodNumbers.READY_ROOM)
        app.main.postDelayed({
            if (readier.isShutdown || current() !== player || MoodTree.tree?.first != id) return@postDelayed
            readier.execute { runCatching { StreamCache.ready(app, id, bytes) } }
        }, 1_500)
    }

    companion object {
        /** The library's big lists, put in the mood's order like a shuffled list once you queue songs of your own. */
        val BIG_LISTS = setOf("all", "liked", "new")
    }
}
