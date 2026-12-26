// Bring your music over: what the page (BringPage.kt) holds and does, as app/bring.js on the computer. Links are
// looked at by home, or on the phone itself without one (LinkReader.kt); the picked lists become playlists there or here.
package app.still.music.ui

import app.still.music.BringList
import app.still.music.BringOffer
import app.still.music.HomeError
import app.still.music.ImportHome
import app.still.music.LinkReader
import app.still.music.MusicLink
import app.still.music.PlaylistArt
import app.still.music.R
import app.still.music.ReadError
import app.still.music.StillMusicApp
import app.still.music.Sync
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What to pick at first: a person's own playlists that are not here yet, and links pasted one by one. */
internal fun firstPicks(lists: List<BringList>, isHere: (String) -> Boolean): List<String> =
    lists.filter { it.by == null && !isHere(it.ref) }.map { it.ref }

/** How far a picked list is. [id]: the playlist it became (a single song becomes none). */
internal data class BringMark(val state: State, val id: String? = null) {
    enum class State { Waiting, Coming, Here, Failed }
}

@Stable
internal class Bring(private val ui: Ui) {
    companion object {
        /** The pasted songs' place among the picked lists. */
        const val SONGS = "songs"
        private const val AT_ONCE = 3
    }

    /** Who reads: home, a home from before it could look (it still takes links), or this phone. */
    private enum class Reader { Home, OldHome, Phone }
    private var reader = Reader.Home

    var field by mutableStateOf("")
    var busy by mutableStateOf(false); private set
    /** Why the last look brought nothing, or null. */
    var says by mutableStateOf<Int?>(null); private set
    var name by mutableStateOf(""); private set
    var profile by mutableStateOf(false); private set
    val lists = mutableStateListOf<BringList>()
    var songs by mutableStateOf(emptyList<String>()); private set
    private val picked = mutableStateMapOf<String, Boolean>()
    val marks = mutableStateMapOf<String, BringMark>()
    var get by mutableStateOf(true)
    /** A source at home can save songs; taken as yes until home says otherwise, as on the computer. */
    private var homeSaves by mutableStateOf(true)
    val canGet get() = Sync.connected && homeSaves
    var running by mutableStateOf(false); private set

    fun isPicked(ref: String) = picked.containsKey(ref)
    fun pick(refs: List<String>, on: Boolean) { for (r in refs) if (on) picked[r] = true else picked.remove(r) }
    /** The picked lists in the page's order. */
    val picks: List<String> by derivedStateOf { (listOf(SONGS).filter { songs.isNotEmpty() } + lists.map { it.ref }).filter(::isPicked) }
    val found get() = lists.isNotEmpty() || songs.isNotEmpty()
    val brought by derivedStateOf { marks.values.count { it.state == BringMark.State.Here } }
    /** The bar at the bottom has something to say. */
    val hasBar by derivedStateOf { running || picks.isNotEmpty() || brought > 0 }
    /** The bar stands at the bottom of the page in front, with its own fade under it (ChromeScrim leaves it alone). */
    val foot by derivedStateOf { hasBar && ui.stack().last() == Route.Bring && ui.slides.getValue(ui.page).value == 0f }

    fun songsRef() = "Spotify:songs:" + StillMusicApp.text(R.string.bring_liked).lowercase()
    fun listFor(ref: String): BringList? =
        if (ref == SONGS) BringList(songsRef(), "", "Spotify", StillMusicApp.text(R.string.bring_liked), null, songs.size) else lists.firstOrNull { it.ref == ref }

    /** Opens the page, and looks at [text] right away when it holds a link. */
    fun open(text: CharSequence? = null) {
        // What came over earlier is simply here now.
        if (!running) marks.clear()
        says = null
        val stack = ui.stack()
        if (Route.Bring in stack) while (stack.last() != Route.Bring) stack.removeAt(stack.lastIndex)
        else ui.open(Route.Bring)
        val home = ImportHome.paired()
        if (home != null) ui.scope.launch {
            val saves = try { home.canSave() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (home.current && saves != null) homeSaves = saves
        }
        if (MusicLink.holdsLink(text)) look(text.toString())
    }

    /* ------------------------------------------------------------ reading */

    fun look(text: String) {
        if (busy || text.isBlank()) return
        says = null
        if (!MusicLink.holdsLink(text)) { says = if (text.contains("spotify.link/", ignoreCase = true)) R.string.bring_short else R.string.bring_noLink; return }
        busy = true
        ui.hideKeyboard()
        ui.scope.launch {
            try {
                // A pile of copied songs is a megabyte of text.
                val links = withContext(Dispatchers.Default) { MusicLink.all(text).toList() }
                // One song is no list: home takes it into the library by itself, on the card a share shows.
                val alone = links.singleOrNull()?.takeIf { it.kind == MusicLink.Kind.Song && Sync.connected }
                if (alone != null) ui.imports.shared = alone else take(ask(links))
                field = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("StillMusic", "bring over", e)
                says = why(e)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun ask(links: List<MusicLink>): BringOffer {
        val home = ImportHome.paired()
        if (home != null && links.isNotEmpty()) try {
            return home.look(links).also { reader = Reader.Home }
        } catch (e: HomeError) {
            // Not known there: a home older than this page. Out of reach: the lists are made here and go there later.
            reader = when (e.status) { 404 -> Reader.OldHome; 0 -> Reader.Phone; else -> throw e }
        } else reader = Reader.Phone
        return LinkReader.look(links)
    }

    private fun take(got: BringOffer) {
        if (got.profile) { profile = true; name = got.name.ifEmpty { name } }
        val known = lists.mapTo(HashSet()) { it.ref }
        val fresh = got.lists.filter { known.add(it.ref) }
        lists += fresh
        pick(firstPicks(fresh) { ui.library.broughtFrom(it) != null }, true)
        if (got.songs.isNotEmpty()) {
            songs = (songs + got.songs).distinct()
            marks.remove(SONGS)
            pick(listOf(SONGS), true)
        }
    }

    @StringRes private fun why(e: Exception): Int {
        val code = when (e) {
            is ReadError -> when (e.why) {
                ReadError.Why.NoLink -> "no-link"
                ReadError.Why.NoProfile -> "no-profile"
                ReadError.Why.NotPublic -> "not-public"
                ReadError.Why.Away -> "away"
            }
            is HomeError -> runCatching { JSONObject(e.message.orEmpty()).optString("code") }.getOrDefault("")
            else -> ""
        }
        return when (code) {
            "no-link" -> R.string.bring_noLink
            "no-profile" -> R.string.bring_noProfile
            "not-public" -> R.string.bring_notPublic
            else -> R.string.bring_away
        }
    }

    /* ----------------------------------------------------------- bringing */

    fun go() {
        val refs = picks
        if (running || refs.isEmpty()) return
        running = true
        for (r in refs) marks[r] = BringMark(BringMark.State.Waiting)
        val todo = ArrayDeque(refs)
        // Three lists land in the library side by side: always on the main thread, whatever the scope resumes on.
        ui.scope.launch(Dispatchers.Main.immediate) {
            try {
                coroutineScope {
                    repeat(AT_ONCE) {
                        launch {
                            while (true) {
                                val ref = todo.removeFirstOrNull() ?: break
                                marks[ref] = BringMark(BringMark.State.Coming)
                                marks[ref] = try {
                                    BringMark(BringMark.State.Here, one(ref))
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.util.Log.w("StillMusic", "bring over", e)
                                    BringMark(BringMark.State.Failed)
                                }
                            }
                        }
                    }
                }
            } finally {
                running = false
            }
            for ((ref, m) in marks.toMap()) if (m.state == BringMark.State.Here) picked.remove(ref)
            Sync.soon()
        }
    }

    /** Brings one list over; the id of the playlist it is now. */
    private suspend fun one(ref: String): String? {
        val l = checkNotNull(listFor(ref))
        val pile = ref == SONGS
        val wantsSongs = get && canGet
        val home = ImportHome.paired()
        // An older home takes a link, but no pile of songs, and it would get the songs whether wanted or not.
        if (home != null && (reader == Reader.Home || (reader == Reader.OldHome && !pile && wantsSongs))) {
            val want = JSONObject().put("get", wantsSongs)
            if (pile) want.put("songs", JSONArray(songs)).put("name", l.name).put("like", true) else want.put("url", l.url)
            val made = home.bring(want)
            check(home.current) { "another home meanwhile" }
            if (made != null) Sync.acceptImport(ui.library, made)
            return made?.optString("id")
        }
        val got = if (pile) LinkReader.songs(songs, l.name) else LinkReader.read(checkNotNull(MusicLink.parse(l.url)))
        val lib = ui.library
        while (true) {
            val old = lib.broughtFrom(l.ref)
            val raw = withContext(Dispatchers.Default) { lib.brought(old, l.ref, l.source, l.url, got.name.ifEmpty { l.name }, got.items) }
            // Changed or deleted while it was worked out: again, from what is there now.
            if (lib.broughtFrom(l.ref) !== old) continue
            val made = lib.savePlaylist(raw)
            if (pile) lib.likeBrought(lib.now.resolve(made).mapNotNull { it.track?.id })
            if (!made.hasCover && PlaylistArt.source(made) == null) (got.cover ?: l.cover)?.let { url ->
                LinkReader.cover(url)?.let { picture -> withContext(Dispatchers.IO) { PlaylistArt.keep(made.id, picture) } }
            }
            return made.id
        }
    }
}
