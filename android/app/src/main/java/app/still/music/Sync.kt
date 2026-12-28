package app.still.music

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.EdgeMeter
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Why syncing stopped: home cannot be reached, or it no longer knows this phone. */
enum class SyncProblem { Away, Lost, NotYours }

/**
 * The link to Still Music home and the sync with it, ported from
 * app/app.js (syncHome) and app/home.js so the phone and the computers stay
 * one library: likes and playlists by newest change, songs deleted after the
 * undo window, then whatever home has that this phone does not. Runs on
 * start, on likes, song moves and live revisions, every 3 minutes while open and 2.5 s after other edits.
 * Then every song comes to the phone too (Mirror.kt).
 */
object Sync {
    // Connection, as the screens show it.
    var base by mutableStateOf<String?>(null); private set
    var name by mutableStateOf(""); private set
    var token by mutableStateOf<String?>(null); private set
    private var exchanging by mutableStateOf(false)
    private var pulling by mutableStateOf(false)
    private var sending by mutableStateOf(0)
    val busy get() = exchanging || pulling || sending > 0
    var problem by mutableStateOf<SyncProblem?>(null); private set
    var syncedAt by mutableStateOf(0L); private set
    var homeSongs by mutableStateOf(0); private set
    var finding by mutableStateOf(false); private set
    var found by mutableStateOf<List<HomeFound>?>(null); private set

    val connected get() = token != null && base != null

    internal var sourcePrefixes by mutableStateOf(emptySet<String>()); private set
    private var checkedSources: String? = null
    private var prefs: SharedPreferences? = null
    private var library: Library? = null
    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { now() }
    private val every = object : Runnable { override fun run() { now(); main.postDelayed(this, 3 * 60_000L) } }

    fun init(context: Context, lib: Library) {
        library = lib
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        sourcePrefixes = p.getStringSet("source-prefixes", emptySet()).orEmpty()
        base = p.getString("home-base", null)
        name = p.getString("home-name", "") ?: ""
        token = HomeToken.read(p, "home-token")
        syncedAt = p.getLong("home-at", 0)
        DeviceIcons.init(context)
        // 0.2 kept its home in the page; the mirror kept a copy of it: carry it over, no new pairing.
        if (token == null && !p.getBoolean("home-left", false)) {
            val m = context.getSharedPreferences("mirror", Context.MODE_PRIVATE)
            val b = m.getString("base", null); val t = HomeToken.read(m, "token")
            if (b != null && t != null) keep(b, b.substringAfter("://").substringBefore('.').substringBefore(':').replaceFirstChar { it.uppercase() }, t, 0)
        }
    }

    private fun rev() = prefs?.getLong("home-rev", 0) ?: 0
    private fun keep(b: String, n: String, t: String, rev: Long) {
        base = b; name = n; token = t
        prefs?.edit()?.putString("home-base", b)?.putString("home-name", n)?.also { HomeToken.write(it, "home-token", t) }?.putLong("home-rev", rev)?.apply()
    }

    // The live line normally gets there first. Keep polling for older homes and interrupted lines.
    // A read and a drop can pass each other, even when file transfers occupy the app's IO pool.
    private val live = Executors.newFixedThreadPool(2) { Thread(it, "still-live-sync").apply { isDaemon = true } }
    private var pendingRevision = 0L
    private var again = false
    private var foreground = false
    private var checking = false
    private val revisions = object : Runnable {
        override fun run() {
            if (!foreground) return
            // With the live line up (its hello heard), a change at home arrives over it at once: the check is only a
            // fallback then, once a minute; without it (an older home, the line down), every 10 s as before.
            main.postDelayed(this, if (Connect.lineUp) 60_000 else 10_000)
            val b = base ?: return
            val key = token ?: return
            if (checking) return
            checking = true
            StillMusicApp.io {
                val revision = runCatching {
                    (Home.request(b, "/api/hello", null, timeout = 4000, read = 4000) as JSONObject).optLong("rev")
                }.getOrNull()
                main.post {
                    checking = false
                    if (foreground && base == b && token == key && revision != null) checkRevision(revision)
                }
            }
        }
    }

    internal fun checkRevision(revision: Long, sync: () -> Unit = { pullLive(revision) }) {
        if (revision > rev()) sync()
    }

    /** Fetch a live change even during a slow upload. Only the complete merge advances the cursor.
     * Coalesce bursts, including the echo of this phone's own POST. */
    private fun pullLive(revision: Long) {
        val b = base ?: return
        val t = token ?: return
        val since = rev()
        if (since == 0L) { now(); return } // first sync also seeds unlogged likes
        if (pulling) { pendingRevision = maxOf(pendingRevision, revision); return }
        pulling = true
        live.execute {
            val result = runCatching { Home.request(b, "/api/library?since=$since", t) as JSONObject }
            main.post {
                val delta = result.getOrNull()
                val fresh = b == base && t == token && delta != null && delta.optLong("rev") > rev()
                // Give Compose a frame with the new order before merging tracks, likes and the rest.
                if (fresh && publishOrders(delta)) {
                    Choreographer.getInstance().postFrameCallback { main.post { finishLive(b, t, result) } }
                } else finishLive(b, t, result)
            }
        }
    }

    private fun finishLive(b: String, t: String, result: Result<JSONObject>) {
        pulling = false
        if (b == base && t == token) {
            result.onSuccess { delta ->
                val received = delta.optLong("rev")
                if (received <= rev()) return@onSuccess
                // A full exchange owns the logs. Catch up only if its reply was older.
                val wanted = pendingRevision
                pendingRevision = if (exchanging) received else 0L
                if (!exchanging) {
                    problem = null
                    apply(Pulled(delta))
                    SharedProfile.sync()
                }
                // A second move during the read deserves the same head start.
                if (wanted > received) checkRevision(wanted)
            }.onFailure(::failed)
        }
        followUp()
    }

    private fun followUp() {
        if (busy) return
        val wanted = pendingRevision
        pendingRevision = 0L
        if (again) { again = false; now() }
        else checkRevision(wanted)
    }

    private fun failed(e: Throwable) {
        problem = when ((e as? HomeError)?.status) { 401 -> SyncProblem.Lost; 403 -> SyncProblem.NotYours; else -> SyncProblem.Away }
        if (problem == SyncProblem.Lost) StillMusicApp.io { if (Accounts.any()) Accounts.forget() }
    }

    private val Playlist.version get() = if (updated > 0) updated else created

    private fun forHome(p: Playlist) = p.copyFields().apply {
        remove("pushed")
        put("updated", p.version)
    }

    /** Drops and Undo go straight to home, even while another request is in flight. Home accepts
     * only newer versions. A failed POST leaves the optimistic version dirty for the next sync. */
    internal fun playlistMoved(pl: Playlist) {
        val b = base ?: return
        val t = token ?: return
        sending++
        live.execute {
            val result = runCatching {
                val body = JSONObject().put("playlists", JSONArray().put(forHome(pl)))
                Home.request(b, "/api/changes", t, "POST", body) as JSONObject
            }
            main.post {
                sending--
                if (b == base && t == token) {
                    result.onSuccess { reply ->
                        problem = null
                        acknowledge(pl.id, pl.updated)
                        checkRevision(reply.optLong("rev"))
                    }.onFailure { error ->
                        // An older request may fail after Undo or another move succeeded.
                        val latest = library?.now?.playlists?.firstOrNull { it.id == pl.id }
                        if (latest?.updated == pl.updated && latest.pushed < pl.updated) {
                            failed(error)
                            if (problem == SyncProblem.Away) soon()
                        }
                    }
                }
                followUp()
            }
        }
    }

    fun resume() {
        pause()
        foreground = true
        main.post(revisions)
        main.postDelayed(every, 3 * 60_000L)
    }

    fun pause() {
        foreground = false
        main.removeCallbacks(revisions)
        main.removeCallbacks(every)
    }

    fun soon() = later(2500)
    fun later(ms: Long) { if (!connected) return; main.removeCallbacks(tick); main.postDelayed(tick, ms) }

    /** The first start connects by itself when exactly one home answers. */
    fun autoConnect() {
        if (connected) { if (problem != null || System.currentTimeMillis() - syncedAt >= 180_000L) now(); return }
        if (prefs?.getBoolean("home-left", false) == true) return
        StillMusicApp.io {
            val homes = runCatching { Home.find(remembered()) }.getOrDefault(emptyList())
            main.post {
                if (homes.size == 1 && !connected) connect(homes[0]) else found = homes
            }
        }
    }

    private fun remembered(): List<String> = runCatching { JSONArray(prefs?.getString("home-last", "[]")) }.getOrDefault(JSONArray())
        .let { a -> (0 until a.length()).map { a.optString(it) } }

    fun findHomes() {
        finding = true; found = null
        StillMusicApp.io {
            val homes = runCatching { Home.find(remembered()) }.getOrDefault(emptyList())
            main.post { finding = false; found = homes }
        }
    }

    /** An address typed by hand ("ares" works). */
    fun connectTo(text: String, done: (Boolean) -> Unit) {
        finding = true
        StillMusicApp.io {
            val h = runCatching { Home.findAt(text) }.getOrNull()
            main.post { finding = false; if (h != null) connect(h); done(h != null) }
        }
    }

    /** Another home connected until now is left only once the new one said yes. [done] hears how it went. */
    fun connect(h: HomeFound, done: (SyncProblem?) -> Unit = {}) {
        if (!connected) problem = null
        StillMusicApp.io {
            val r = runCatching { Home.pair(h) }
            main.post {
                r.onSuccess { t ->
                    if (connected && base != h.base) leave()
                    keep(h.base, h.name, t, 0)
                    prefs?.edit()?.putBoolean("home-left", false)
                        ?.putString("home-last", JSONArray((listOf(h.base) + remembered().filter { it != h.base }).take(4)).toString())?.apply()
                    found = null
                    Connect.homeChanged()
                    Toasts.show(StillMusicApp.text(R.string.home_joined, h.name))
                    now()
                    StillMusicApp.instance.checkUpdate()
                    done(null)
                }.onFailure { e ->
                    val why = if ((e as? HomeError)?.status == 403) SyncProblem.NotYours else SyncProblem.Away
                    if (!connected) problem = why
                    done(why)
                }
            }
        }
    }

    /** Disconnect: songs from home leave this phone; the next start waits to be asked. */
    fun leave() {
        if (Recommendations.remote || Recommendations.explore) Recommendations.configure(on = false)
        // The token stops working at home too (a home from before 0.9.26 does not know this and keeps it).
        val was = base?.let { b -> token?.let { b to it } }
        if (was != null) StillMusicApp.io { runCatching { Home.request(was.first, "/api/pair", was.second, "DELETE", timeout = 5000, read = 5000, quiet = true) } }
        prefs?.edit()?.also { HomeToken.write(it, "home-token", null) }?.remove("home-base")?.putLong("home-rev", 0)?.putBoolean("home-left", true)?.apply()
        SharedProfile.clear(withdraw = false)
        DeviceIcons.clear()
        token = null; base = null; problem = null
        Connect.homeChanged()
        Mirror.configure(on = false)
        // Accounts from home leave with it, from this phone and its plugins.
        StillMusicApp.io { Accounts.forget() }
        // Songs this phone kept itself stay: they are its own.
        library?.let { l -> l.set(Snapshot(tracks = l.now.tracks.filter { OwnSongs.has(it.id) })) }
    }

    fun now() {
        val lib = library ?: return
        val b = base ?: return
        val t = token ?: return
        // A second local tap during the exchange must send its own log as soon as this one finishes.
        if (busy) { again = true; return }
        exchanging = true
        problem = null
        // What this phone knows that home does not, read on the main thread.
        val snap = lib.now
        val likeLog = lib.likeLog()
        if (rev() == 0L) {
            // Seed older, unlogged likes in their existing order, behind any pending taps.
            var at = likeLog.keys().asSequence().mapNotNull { likeLog.optJSONObject(it)?.optLong("at") }
                .minOrNull()?.minus(1) ?: System.currentTimeMillis()
            for (id in snap.likes) if (!likeLog.has(id)) likeLog.put(id, JSONObject().put("on", true).put("at", at--))
        }
        val archiveLog = lib.archiveLog()
        if (rev() == 0L) for (id in snap.archived) if (!archiveLog.has(id)) archiveLog.put(id, JSONObject().put("on", true).put("at", System.currentTimeMillis()))
        val lists = snap.playlists.filter { it.version > it.pushed }
        val dead = lib.deadLists()
        val deadSongs = lib.deadSongs()
        val adjustLog = lib.adjustLog()
        val edits = lib.detailLog()
        // Shuffle memory (ShuffleMemory.kt): what played, rounds begun, goosebumps moments, only what home has not had.
        val memory = ShuffleMemory.outgoing()
        val icons = DeviceIcons.outgoing()
        StillMusicApp.io {
            val result = runCatching { exchange(b, t, likeLog, archiveLog, adjustLog, edits, lists, dead, deadSongs, memory, icons) }
            main.post {
                exchanging = false
                if (b == base && t == token) {
                    result.onSuccess { apply(it); SharedProfile.sync() }.onFailure { failed(it) }
                }
                followUp()
            }
        }
    }

    private class Pulled(val lib: JSONObject, val sentLikes: JSONObject = JSONObject(), val sentArchive: JSONObject = JSONObject(),
                         val sentLists: Map<String, Long> = emptyMap(), val sentDead: Map<String, Long> = emptyMap(),
                         val goneSongs: Set<String> = emptySet(), val waiting: Boolean = false,
                         val sentAdjust: JSONObject = JSONObject(), val adjustKept: Boolean = false, val edits: JSONObject = JSONObject(),
                         val sentMemory: ShuffleMem? = null, val sentIcons: JSONObject? = null)

    /** The network half, off the main thread. */
    private fun exchange(b: String, t: String, likeLog: JSONObject, archiveLog: JSONObject, adjustLog: JSONObject, edits: JSONObject, lists: List<Playlist>, dead: JSONObject, deadSongs: JSONObject, memory: ShuffleMem? = null, icons: JSONObject? = null): Pulled {
        val body = JSONObject()
        val pl = JSONArray()
        for (p in lists) pl.put(forHome(p))
        // Playlists deleted here go home once their undo has had its time (Library.deletePlaylist).
        val sentDead = mutableMapOf<String, Long>()
        var waiting = false
        for (id in dead.keys()) {
            if (System.currentTimeMillis() - dead.optLong(id) < Library.UNDO_HOLD_MS) { waiting = true; continue }
            pl.put(JSONObject().put("id", id).put("deleted", true).put("updated", dead.optLong(id)))
            sentDead[id] = dead.optLong(id)
        }
        // Songs' own sound (SongSound.kt): `tracks: [{ id, adjust }]`.
        val tracks = SongSound.changes(adjustLog)
        for (id in edits.keys()) tracks.put(JSONObject(edits.getJSONObject(id).toString()).put("id", id))
        body.put("playlists", pl).put("likes", likeLog).put("archived", archiveLog).put("tracks", tracks)
        if (memory != null) changes(body, memory)
        if (icons != null) body.put("icons", icons)
        val said = if (memory != null || icons != null || pl.length() > 0 || likeLog.length() > 0 || archiveLog.length() > 0 || tracks.length() > 0) Home.request(b, "/api/changes", t, "POST", body) else null

        // Songs deleted here go at home once the undo has had its time.
        val gone = mutableSetOf<String>()
        for (id in deadSongs.keys()) {
            if (System.currentTimeMillis() - deadSongs.optLong(id) < 6500) { waiting = true; continue }
            Home.request(b, "/api/songs/${Home.enc(id)}", t, "DELETE")
            gone += id
        }
        val lib = Home.request(b, "/api/library?since=${rev()}", t) as JSONObject
        return Pulled(lib, likeLog, archiveLog, lists.associate { it.id to it.version }, sentDead, gone, waiting, adjustLog, SongSound.kept(said), edits,
            memory.takeIf { said != null }, icons)
    }

    /** The shuffle memory's part of POST /api/changes: `played` and `rounds` (id or list to ms), `hits` (moment to { on, at }). */
    internal fun changes(body: JSONObject, memory: ShuffleMem): JSONObject {
        val (played, rounds, hits) = ShuffleMemory.toJson(memory)
        return body.put("played", played).put("rounds", rounds).put("hits", hits)
    }

    private fun acknowledge(id: String, sent: Long) {
        val lib = library ?: return
        val current = lib.now.playlists.firstOrNull { it.id == id } ?: return
        if (current.updated != sent || current.pushed >= sent) return
        val kept = Playlist(current.copyFields().put("pushed", sent))
        lib.edit { s -> s.copy(playlists = s.playlists.map { if (it === current) kept else it }) }
    }

    /** Only existing songs change places early. New lists, additions and removals arrive with
     * their tracks, so a new song is never shown as missing for a frame. */
    private fun publishOrders(delta: JSONObject): Boolean {
        val lib = library ?: return false
        if ((delta.optJSONArray("playlists")?.length() ?: 0) == 0) return false
        val lists = mergedLists(lib, delta, lib.deadLists(), emptyMap(), ordersOnly = true)
        if (lists == lib.now.playlists) return false
        lib.edit { it.copy(playlists = lists) }
        return true
    }

    private fun Playlist.songCounts() = items.groupingBy { it.trackId ?: it.raw.toString() }.eachCount()

    /** A link import has already been saved at home. Respect newer edits and pending deletes,
     * and leave the revision cursor alone until the whole delta comes in. */
    internal fun acceptImport(lib: Library, playlist: JSONObject) {
        val delta = JSONObject().put("playlists", JSONArray().put(playlist))
        val lists = mergedLists(lib, delta, lib.deadLists(), emptyMap())
        if (lists != lib.now.playlists) lib.edit { it.copy(playlists = lists) }
    }

    private fun mergedLists(lib: Library, j: JSONObject, dl: JSONObject, sentLists: Map<String, Long>, ordersOnly: Boolean = false): List<Playlist> {
        val lists = lib.now.playlists.associateByTo(LinkedHashMap()) { it.id }
        j.optJSONArray("playlists")?.let { a ->
            for (i in 0 until a.length()) {
                val raw = a.optJSONObject(i) ?: continue
                val id = raw.optString("id")
                val mine = lists[id]
                val updated = raw.optLong("updated")
                // Deleted elsewhere, unless an Undo here was newer.
                if (raw.optBoolean("deleted")) {
                    if (!ordersOnly && mine != null && updated >= mine.version) lists.remove(id)
                    continue
                }
                // A delete still in its undo window must not be brought back by home.
                if (dl.has(id) || (mine != null && updated <= mine.version)) continue
                val next = Playlist(raw.put("pushed", updated))
                if (ordersOnly && (mine == null || next.songCounts() != mine.songCounts())) continue
                lists[id] = next
            }
        }
        // A drop can be undone while its request is in flight. Only acknowledge the version sent.
        for ((id, sent) in sentLists) lists[id]?.let { pl ->
            if (pl.pushed < sent) lists[id] = Playlist(pl.copyFields().put("pushed", sent))
        }

        return Library.sortLists(lists.values.toList())
    }

    /** The library half, on the main thread. */
    private fun apply(p: Pulled) {
        val lib = library ?: return
        // What was sent is settled, unless it changed again meanwhile.
        val log = lib.likeLog()
        for (id in p.sentLikes.keys()) {
            val current = log.optJSONObject(id) ?: continue
            val sent = p.sentLikes.getJSONObject(id)
            if (current.optLong("at") == sent.optLong("at") && current.optBoolean("on") == sent.optBoolean("on")) log.remove(id)
        }
        lib.setLikeLog(log)
        val dl = lib.deadLists()
        for ((id, at) in p.sentDead) if (dl.optLong(id) == at) dl.remove(id)
        lib.deadLists(dl)
        val ds = lib.deadSongs(); p.goneSongs.forEach { ds.remove(it) }; lib.deadSongs(ds)
        if (p.waiting) later(7000)

        // Songs' own sound: what was sent is settled once home says it keeps `adjust`. A home from before
        // per song sound ignores it, so it stays and goes again with every sync.
        val adlog = lib.adjustLog()
        if (p.adjustKept) for (id in p.sentAdjust.keys()) if (adlog.optJSONObject(id)?.optLong("at") == p.sentAdjust.optJSONObject(id)?.optLong("at")) adlog.remove(id)

        val edits = lib.detailLog()
        for (id in p.edits.keys()) {
            if (edits.optJSONObject(id)?.toString() == p.edits.getJSONObject(id).toString()) edits.remove(id)
        }
        lib.setDetailLog(edits)
        val j = p.lib
        // Older homes accept the POST but ignore the memory. Keep those changes for the upgrade.
        if (j.has("played") && j.has("rounds") && j.has("hits")) p.sentMemory?.let(ShuffleMemory::sent)
        ShuffleMemory.merge(j)
        DeviceIcons.take(j.optJSONObject("icons"), p.sentIcons)
        val removed = j.optJSONArray("removed")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
        val tracks = LinkedHashMap<String, Track>()
        for (t in lib.now.tracks) if (t.id !in removed) tracks[t.id] = t
        j.optJSONArray("tracks")?.let { a ->
            for (i in 0 until a.length()) {
                val raw = a.optJSONObject(i) ?: continue
                val id = raw.optString("id")
                if (ds.has(id)) continue
                // The newer sound stays: this phone's when home has none or an older one.
                if (SongSound.merge(raw, tracks[id]?.raw?.optJSONObject("adjust"), adlog.optJSONObject(id))) adlog.remove(id)
                EdgeMeter.preserve(raw, tracks[id]?.raw)
                tracks[id] = Track(lib.withDetails(raw, edits))
            }
        }
        lib.setAdjustLog(adlog)
        // A full pull names every song home has: the rest left while this phone was away.
        // Songs this phone kept itself and has not sent yet are not there yet: they stay (OwnSongs).
        j.optJSONArray("ids")?.let { a -> val there = (0 until a.length()).map { a.optString(it) }.toSet() + OwnSongs.unsent(); tracks.keys.retainAll(there) }

        val lists = mergedLists(lib, j, dl, p.sentLists)

        // Likes: home's word, except where this phone changed its mind since.
        val before = lib.now
        val likes = before.likes.toMutableList()
        val firstPull = rev() == 0L
        val flips = mutableListOf<LikeMoment>()
        j.optJSONObject("likes")?.let { home ->
            for (id in home.keys()) {
                if (log.has(id)) continue
                val on = home.optJSONObject(id)?.optBoolean("on") == true
                if (on == (id in before.liked)) continue
                if (on) likes.add(0, id) else likes.remove(id)
                if (!firstPull && flips.size < 5) flips += LikeMoment(id, on, remote = true)
            }
            // Even a delta pull includes every like. Both taps on the computer can land between
            // pulls, leaving "on" unchanged but a newer time. Keep unsent phone edits in place.
            likes.sortByDescending { id -> if (log.has(id)) Long.MAX_VALUE else home.optJSONObject(id)?.optLong("at") ?: 0L }
            // SharedProfile already brings the other device's vote. Retire a local boost if that
            // device took the like back or replaced it, without learning it again on this phone.
            val replaced = Recommendations.enabled && Profile.core.forgetSupersededLikes { id, version ->
                val edit = home.optJSONObject(id)
                !log.has(id) && edit != null && (!edit.optBoolean("on") || edit.optLong("at") > version)
            }
            if (replaced) Recommendations.refresh()
        }
        // Archived songs: the same rule. A home from before archiving has no word on them, so what was sent
        // stays in the log until a home that knows about archiving takes it.
        val alog = lib.archiveLog()
        val archived = lib.now.archived.toMutableSet()
        j.optJSONObject("archived")?.let { home ->
            for (id in p.sentArchive.keys()) if (alog.optJSONObject(id)?.optLong("at") == p.sentArchive.optJSONObject(id)?.optLong("at")) alog.remove(id)
            lib.setArchiveLog(alog)
            for (id in home.keys()) {
                if (alog.has(id)) continue
                if (home.optJSONObject(id)?.optBoolean("on") == true) archived += id else archived -= id
            }
        }
        // Nothing new (the usual sync every few minutes): the library stays as it is, nothing redrawn or reclustered.
        val changed = (j.optJSONArray("tracks")?.length() ?: 0) > 0 || removed.isNotEmpty() || tracks.size != before.tracks.size ||
            lists != before.playlists ||
            likes != before.likes || archived != before.archived
        if (changed) lib.set(before.copy(tracks = Library.sortTracks(tracks.values.toList()), playlists = lists, likes = likes, archived = archived))
        // Publish the full state first. Limit the animations only, never the changes.
        for (flip in flips) lib.likeMoments.tryEmit(flip)
        homeSongs = tracks.size
        val rev = j.optLong("rev")
        syncedAt = System.currentTimeMillis()
        prefs?.edit()?.putLong("home-rev", rev)?.putLong("home-at", syncedAt)?.apply()
        if (changed || lib.now.mixes.isEmpty()) Sound.libraryChanged(lib)
        else if (Recommendations.unavailable) Recommendations.refresh()
        // Then every song from home comes to this phone too.
        Mirror.configure(base = base, token = token)
        // Accounts the home keeps for its sources (a sign-in) reach this phone's plugins.
        val b = base; val t = token
        if (b != null && t != null) { val accounts = j.optJSONObject("accounts"); StillMusicApp.io { Accounts.follow(b, t, accounts) } }
        // Source ids use the plugin's own key, even for plugins installed only at home.
        if (b != null && t != null && (checkedSources != b || (j.optJSONArray("tracks")?.length() ?: 0) > 0)) StillMusicApp.io {
            val sources = runCatching { (Home.request(b, "/api/web/sources", t) as JSONObject).getJSONArray("sources") }.getOrNull()
            if (sources != null) main.post {
                if (b != base || t != token) return@post
                checkedSources = b
                sourcePrefixes = sourcePrefixes + (0 until sources.length()).mapNotNull { sources.optJSONObject(it)?.optString("prefix") }
                prefs?.edit()?.putStringSet("source-prefixes", sourcePrefixes)?.apply()
            }
        }
        // And what this phone kept itself goes home.
        OwnSongs.send(base ?: return, token ?: return)
    }

    /** A song saved from search: into the library at once, before the next sync. */
    fun adopt(raw: JSONObject): Track {
        val lib = library!!
        EdgeMeter.preserve(raw, lib.now.byId[raw.optString("id")]?.raw)
        val t = Track(raw)
        lib.edit { s -> s.copy(tracks = Library.sortTracks(s.tracks.filter { it.id != t.id } + t)) }
        Mirror.kick()
        return t
    }

    fun songUrl(id: String) = "${base}/api/songs/${Home.enc(id)}?t=${Home.enc(token.orEmpty())}"
    fun coverUrl(id: String) = "${base}/api/songs/${Home.enc(id)}/cover?t=${Home.enc(token.orEmpty())}"
    /** A song's drawn cover at home (no artwork: drawn once by a computer, the same picture on every device); `at` names the drawing, so a new one is fetched anew. */
    fun drawnUrl(id: String, at: Long) = "${base}/api/songs/${Home.enc(id)}/drawn?a=$at&t=${Home.enc(token.orEmpty())}"

    /**
     * For tests: a connected home without any network, with nothing in flight. A request an earlier test left
     * open never answers (its reply went to a main looper that was reset), so it must not keep this one busy.
     */
    fun pretend(n: String, songs: Int, at: String = "https://home.invalid", key: String = "test") {
        base = at; name = n; token = key; homeSongs = songs; syncedAt = System.currentTimeMillis() - 120_000
        exchanging = false; pulling = false; sending = 0; again = false; pendingRevision = 0L
    }
}
