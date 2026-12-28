package app.still.music

import app.still.kit.*
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.SoundSpace
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile
import app.still.music.listen.Preference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Device preference. A new request supersedes every older response, including after turning off. */
object Recommendations {
    private val prefs get() = StillMusicApp.instance.getSharedPreferences("recommend", 0)
    var enabled by mutableStateOf(prefs.getBoolean("on", false)); private set
    // Existing installs keep their choice. Newly paired phones start without a download.
    private val preferredHome get() = prefs.getBoolean("whereHome", prefs.getBoolean("home", false) ||
        !StillMusicApp.instance.getSharedPreferences("listen", 0).getBoolean("on", enabled))
    var remote by mutableStateOf(enabled && preferredHome && Sync.connected); private set
    var revision by androidx.compose.runtime.mutableIntStateOf(0); private set
    var explore by mutableStateOf(prefs.getBoolean("explore", false)); private set
    var result by mutableStateOf(Preference.Result()); private set
    /** Home, Songs you might like: found by discovery (Discover), only listened to until you keep one. */
    var suggestions by mutableStateOf(emptyList<WebSong>()); private set
    /** Home, New from your artists: releases with a verified date in the last 90 days, newest first. */
    var releases by mutableStateOf(emptyList<WebSong>()); private set
    var unavailable by mutableStateOf(false); private set
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0

    // Discovery: one run at a time, off the main thread, cancelled when it is turned off or the app stays away.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var running: Job? = null; private set
    internal var catalog: Discover.Catalog = Discover.FromSources
    internal var spacing = Discover.SPACING_MS
    internal var clock: () -> Long = System::currentTimeMillis
    /** On a metered network discovery waits, unless songs may download over mobile data too (Mirror's switch). */
    internal var metered: () -> Boolean = {
        runCatching { StillMusicApp.instance.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true)
    }
    internal val cacheFile get() = File(StillMusicApp.instance.filesDir, "discover.json")
    /** In front, or left less than [AWAY_MS] ago. */
    @Volatile private var front = true
    /** The next run starts at once (a setting was just turned on). */
    private var forced = false
    private const val AWAY_MS = 60_000L
    private val away = Runnable { front = false; running?.cancel() }

    init {
        // The listening profile is read from its file off the main thread.
        if (enabled) StillMusicApp.io { Profile.core }
        // What the last run found shows at once; a new run comes when one is due.
        if (explore) StillMusicApp.io {
            val c = Discover.load(cacheFile)
            val (r, s) = Discover.shown(c, Discover.keys(StillMusicApp.instance.library.now), clock())
            main.post { if (explore && releases.isEmpty() && suggestions.isEmpty()) { releases = r; suggestions = s } }
        }
    }

    fun configure(on: Boolean = enabled, home: Boolean = if (enabled) remote else Sync.connected && preferredHome, sources: Boolean = explore) {
        val wasOn = enabled
        enabled = on
        remote = on && home
        explore = on && sources
        prefs.edit().putBoolean("on", on).putBoolean("home", remote).putBoolean("explore", explore).apply()
        if (on && Sync.connected) prefs.edit().putBoolean("whereHome", home).apply()
        Listening.use(on && !remote)
        if (!on && wasOn) SharedProfile.clear(withdraw = true)
        if (on && !wasOn) SharedProfile.changed()
        // Off: the extra listening profile goes. Likes and play counts stay (app/for-you.js configure).
        if (!on) Profile.clear()
        result = Preference.Result()
        unavailable = false
        running?.cancel()
        running = null
        if (explore) forced = true
        else {
            // Off: what was found goes, from the screen and the phone.
            releases = emptyList()
            suggestions = emptyList()
            cacheFile.delete()
        }
        refresh()
    }

    /** The app came to the front: discovery may go on. */
    fun cameToFront() {
        main.removeCallbacks(away)
        front = true
        if (enabled && explore) discoverIfDue()
    }

    /** The app left: a run going on stops if it stays away for a minute. */
    fun left() {
        main.removeCallbacks(away)
        main.postDelayed(away, AWAY_MS)
    }

    private val refreshTask = Runnable { compute(generation) }
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { refresh() }; return }
        generation++
        revision++
        main.removeCallbacks(refreshTask)
        if (enabled) main.postDelayed(refreshTask, 800)
    }

    /**
     * One song's vote (app/for-you.js compute rows): likes, plays and skips, with what the listening
     * profile learned on top, within ±4. [fresh]: never liked, played, skipped or otherwise noticed here.
     */
    class Vote(val id: String, val weight: Double, val fresh: Boolean, val last: Long, val artist: String,
               val local: Contribution, val total: Contribution, val title: String = "")

    /** The votes of every song shown, as both rankers and home's discovery get them. */
    class Votes(val list: List<Vote>, val model: ListeningProfile.Model) {
        val byId = list.associateBy { it.id }
        /** The song rows for /api/recommend and /api/discover: [id, weight, fresh]. */
        fun signals(): JSONArray = JSONArray().apply { for (v in list) put(JSONArray().put(v.id).put(v.weight).put(v.fresh)) }
        fun rows() = list.map { ListeningProfile.Row(it.id, it.artist, it.fresh, it.weight, it.last, it.title) }
    }

    /** A song's sound tag for the profile: the id of the sound mix it is in (nothing shown, nothing sent). */
    fun sounds(snap: Snapshot): (String) -> String? {
        val tags = HashMap<String, String>()
        for (m in snap.mixes) for (t in m.tracks) tags[t.id] = m.id
        return { tags[it] }
    }

    fun votes(snap: Snapshot): Votes {
        val model = Profile.core.model(sounds(snap))
        val saved = PluginExtras.matches(snap.shown)
        val cutoff = Profile.clock() - 90 * ListeningProfile.DAY
        val saves = Profile.core.events().filter { it.type == ListeningProfile.Type.Save && it.at >= cutoff }
            .groupingBy { it.id }.eachCount()
        val others = SharedProfile.peers.rows
        return Votes(snap.shown.filter { !it.preview }.map { t ->
            val taste = Stats.taste(t.id, t.id in snap.liked)
            val base = Preference.vote(taste, includeSkips = false)
            val learned = ListeningProfile.clamp(model.weight(t.id, base))
            val w = if (t.id in saved && taste.skips == 0 && learned >= 0) minOf(4.0, learned + .6) else learned
            val local = Contribution(taste.plays, taste.skips, saves[t.id] ?: 0, w - base,
                taste.plays > 0 || (taste.skips > 0 && !model.deferred(t.id)) || w != base || t.id in saves)
            val total = local.combine(others[t.id])
            val weight = total.weight(taste.liked)
            Vote(t.id, weight, !taste.liked && !total.noticed && weight == 0.0, taste.last,
                t.artist.trim().lowercase(), local, total, t.title)
        }, model)
    }

    /** Where songs are ranked: the phone's own sound space, or the paired home. */
    private class Ranking(val snap: Snapshot, val space: Listening.Space, val server: Boolean, val base: String?, val token: String?) {
        val votes by lazy { votes(snap) }
        // Only looks enter here. Each ranker adds the combined votes for an artist's songs.
        val interest by lazy {
            val looks = Profile.core.artists().mapValuesTo(mutableMapOf()) { it.value.interest }
            for ((name, signal) in SharedProfile.peers.artists) {
                looks[name] = (looks[name] ?: 0.0) + signal.interest
            }
            looks
        }
    }

    private fun rank(r: Ranking, candidates: List<WebSong>): Preference.Result {
        val snap = r.snap
        val votes = r.votes
        if (!r.server) {
            val songs = r.space.songs.filter { it.id !in snap.archived }
            fun signal(t: SoundSpace.Song): Preference.Signal {
                votes.byId[t.id]?.let { return Preference.Signal(it.weight, it.fresh) }
                val taste = Stats.taste(t.id, t.id in snap.liked)
                return Preference.Signal(ListeningProfile.clamp(votes.model.weight(t.id, Preference.vote(taste, includeSkips = false))), Preference.fresh(taste))
            }
            if (candidates.isEmpty()) return Preference.rankBy(songs, interest = r.interest, signal = ::signal)
            // Never mutate the vectors that are playing. Compare a bounded preview batch in a private copy.
            val batch = songs.map { SoundSpace.Song(it.id, it.clap, it.eg, null, it.artist, it.title) }.toMutableList()
            for ((i, x) in candidates.withIndex()) {
                val clap = Listening.unpack(x.raw.opt("clap")) ?: continue
                val eg = Listening.unpack(x.raw.opt("eg")) ?: continue
                if (clap.size != 512 || eg.size != 768 || !clap.all { it.isFinite() } || !eg.all { it.isFinite() }) continue
                batch.add(SoundSpace.Song("preview:$i", clap, eg, null))
            }
            SoundSpace.prepare(batch, null)
            return Preference.rankBy(batch, previewsOnly = true, interest = r.interest) { t ->
                if (t.id.startsWith("preview:")) Preference.Signal(0.0, true) else signal(t)
            }
        }
        val body = JSONObject().put("signals", votes.signals()).put("artists", JSONArray().apply {
            for ((name, interest) in r.interest) put(JSONArray().put(name).put(interest))
        })
        if (candidates.isNotEmpty()) body.put("candidates", JSONArray(candidates.map {
            JSONArray().put(it.raw.getString("clap")).put(it.raw.getString("eg"))
        }))
        check(r.base != null && r.token != null)
        val reply = Home.request(r.base, "/api/recommend", r.token, "POST", body, read = 30000) as JSONObject
        val scores = reply.getJSONArray("scores")
        val picks = reply.getJSONArray("picks")
        return Preference.Result((0 until scores.length()).associate {
            val row = scores.getJSONArray(it)
            row.getString(0) to row.getDouble(1)
        }, (0 until picks.length()).map { picks.getString(it) })
    }

    private fun compute(ticket: Int) {
        val r = Ranking(StillMusicApp.instance.library.now, Listening.space, remote, Sync.base, Sync.token)
        val found = releases.isNotEmpty() || suggestions.isNotEmpty()
        StillMusicApp.io {
            if (ticket != generation) return@io
            val ranked = runCatching {
                val plain = rank(r, emptyList())
                check(ticket == generation)
                // The rerank on top (ListeningProfile.Model.adjust): a rest for overplayed songs, recent sound and what
                // tends to follow it, and one alternative among the picks (an old favourite, or a song never heard here).
                val scores = LinkedHashMap(plain.scores)
                val picks = r.votes.model.adjust(r.votes.rows(), scores, plain.picks)
                Preference.Result(scores, picks)
            }.getOrNull()
            // A song kept since it was found leaves the found ones.
            val kept = if (found) Discover.keys(r.snap) else null
            main.post {
                if (ticket != generation) return@post
                unavailable = r.server && ranked == null
                result = ranked ?: Preference.Result()
                if (kept != null) {
                    releases = releases.filterNot { Discover.isKept(it, kept) }
                    suggestions = suggestions.filterNot { Discover.isKept(it, kept) }
                }
                discoverIfDue()
            }
        }
    }

    /** Everything that must hold for discovery to ask anything at all. */
    fun mayDiscover(): Boolean = enabled && explore && front && Sources.canFind && (!metered() || Mirror.mobile)

    /**
     * Starts a discovery run when one is due and allowed (main thread). Throttled (Discover.due), bounded
     * (Discover.Budget), and cancelled when it is turned off, the source goes or the app stays away.
     */
    fun discoverIfDue() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { discoverIfDue() }; return }
        if (!mayDiscover() || running?.isActive == true) return
        val force = forced
        forced = false
        val snap = StillMusicApp.instance.library.now
        val ranking = Ranking(snap, Listening.space, remote, Sync.base, Sync.token)
        // Home's own discovery gets your votes: only with home ranking on, and never when music comes from this phone only.
        val home = remote && Sources.from != MusicFrom.Phone && Sync.connected && !Home.away()
        val job = scope.launch {
            val cache = Discover.load(cacheFile)
            val now = clock()
            if (!Discover.due(cache, now, force)) return@launch
            Discover.save(cacheFile, cache.copy(tried = now))
            val seeds = Discover.seeds(snap, ranking.votes.byId) { Stats.taste(it.id, it.id in snap.liked) }
            val haul = Discover.run(seeds, catalog, now, cache.turn, Discover.Budget(spacing = spacing, allowed = ::mayDiscover), home && now >= cache.noHomeUntil) { songs ->
                val fit = rank(ranking, songs)
                if (fit.scores.isEmpty()) null else fit.picks.mapNotNull { it.removePrefix("preview:").toIntOrNull() }.toSet()
            }
            ensureActive()
            // Earlier finds still valid stay behind the new ones: a run that finds little leaves the rows full.
            val (news, finds) = Discover.merged(haul.releases, haul.suggestions, cache, seeds.kept, now)
            val next = Discover.Cache(now, now, cache.turn + 1, if (haul.homeLacks) now + Discover.NO_HOME_MS else cache.noHomeUntil, news, finds)
            Discover.save(cacheFile, next)
            val (r, s) = Discover.shown(next, seeds.kept, now)
            val me = coroutineContext[Job]
            main.post { if (explore && me?.isCancelled != true) { releases = r; suggestions = s } }
        }
        running = job
    }

    /** For screenshot tests: populate the recommendation shelves without a run. */
    internal fun pretend(releases: List<WebSong>, suggestions: List<WebSong>, picks: List<String> = emptyList()) {
        result = Preference.Result(picks = picks)
        this.releases = releases
        this.suggestions = suggestions
    }
}
