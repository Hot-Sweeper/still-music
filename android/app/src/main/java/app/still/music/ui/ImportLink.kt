package app.still.music.ui

import app.still.kit.*
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.still.music.HomeError
import app.still.music.ImportHome
import app.still.music.ImportJob
import app.still.music.MusicLink
import app.still.music.MusicLink.Kind
import app.still.music.Playlist
import app.still.music.R
import app.still.music.StillMusicApp.Companion.text
import app.still.music.Sync
import app.still.music.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun importError(e: Exception) {
    Toasts.show(if (e is HomeError && e.status != 0) e.message.orEmpty() else text(R.string.mirror_away))
}

internal fun linkHint(input: String) =
    if (input.contains("spotify.link/", ignoreCase = true)) R.string.link_short else R.string.link_invalid

internal class LinkImports(private val ui: Ui) {
    var shared by mutableStateOf<MusicLink?>(null)
    var busy by mutableStateOf(false)
        private set
    /** The playlist menu must not offer to get the same songs a second time. */
    var getting by mutableStateOf<String?>(null)
    var started by mutableStateOf<PlaylistImport?>(null)
        private set
    /** The import of the playlist page in view, for its ⋯ menu. */
    var shown by mutableStateOf<PlaylistImport?>(null)

    fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val content = intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.clipData?.getItemAt(0)?.text
        if (MusicLink.needsPage(content, Sync.connected)) {
            uncover()
            shared = null
            ui.bring.open(content)
            return
        }
        val link = MusicLink.shared(content)
        if (link == null) {
            shared = null
            Toasts.show(text(linkHint(content?.toString().orEmpty())))
            return
        }
        uncover()
        shared = link
    }

    /** A share may arrive while a different sheet or the player is still open. */
    fun uncover() {
        ui.menu = null
        ui.playlistMenu = null
        ui.creatingPlaylist = false
        ui.devices = false
        if (ui.viewer.isOpen) ui.viewer.close()
        if (!ui.playerClosed) ui.closePlayer()
    }

    /** The first start's card and the + sheet: the page for it, with what the clipboard holds. */
    fun ask(context: Context) = ui.bring.open(clip(context))

    /** Only an explicit action reads the clipboard. An unrelated clip stays private: only a link is looked at. */
    fun clip(context: Context): CharSequence? = runCatching {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text
    }.getOrNull()?.takeIf(MusicLink::holdsLink)

    /** Whether [now] is a paste into search that belongs on the page for bringing music over; it is open then. */
    fun tookPaste(before: String, now: String): Boolean {
        if (now.length < before.length + 8 || !MusicLink.needsPage(now, Sync.connected)) return false
        toPage(now)
        return true
    }

    fun toPage(text: String) {
        shared = null
        ui.query = ""
        ui.bring.open(text)
    }

    fun submit() {
        val link = MusicLink.parse(ui.query)
        if (MusicLink.needsPage(ui.query, Sync.connected)) toPage(ui.query)
        else if (link != null) start(link)
        else if (MusicLink.looksLikeLink(ui.query)) Toasts.show(text(linkHint(ui.query)))
    }

    fun start(link: MusicLink) {
        if (busy) return
        val home = ImportHome.paired() ?: return Toasts.show(text(R.string.link_connect))
        ui.hideKeyboard()
        busy = true
        val fromShare = shared
        ui.scope.launch {
            try {
                val (job, playlist) = home.start(link)
                if (!home.current) return@launch
                if (playlist != null) {
                    Sync.acceptImport(ui.library, playlist)
                    started = PlaylistImport(home, job.playlistId, job)
                }
                Sync.soon()
                // If the user dismissed the sheet or moved on, leave them where they are.
                if (fromShare != null) {
                    if (shared !== fromShare) return@launch
                    shared = null
                } else {
                    val page = ui.stack().last()
                    if (ui.query.trim() != link.url || (page != Route.Search && page != Route.Find)) return@launch
                    ui.query = ""
                    if (playlist == null && ui.searching) ui.closeSearch()
                }
                if (playlist == null) Toasts.show(text(R.string.link_song_getting, job.name))
                else if (ui.library.now.playlists.any { it.id == job.playlistId }) ui.open(Route.Playlist(job.playlistId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (home.current) importError(e)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun LinkSheet(imports: LinkImports) {
    val link = imports.shared
    var last by remember { mutableStateOf<MusicLink?>(null) }
    if (link != null) last = link
    Sheet(open = link != null, onDismiss = { imports.shared = null }, swipeToClose = true) {
        last?.let { ImportCard(imports, it) }
    }
}

/** Shared with search. Nothing is sent until the button or keyboard action is pressed. */
@Composable
internal fun ImportCard(imports: LinkImports, link: MusicLink) {
    val th = LocalStill.current
    val (title, action) = when (link.kind) {
        Kind.Playlist -> R.string.link_playlist to R.string.import_playlist
        Kind.Album -> R.string.link_album to R.string.import_album
        Kind.Song -> R.string.link_song to R.string.import_song
        Kind.Profile -> R.string.link_profile to R.string.bring_look
    }
    // Typed rather than pasted (Ui.imports.tookPaste): the button opens the page it belongs on.
    val page = link.kind == Kind.Profile || (!Sync.connected && link.kind != Kind.Song)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
        BasicText(stringResource(title, link.source), Modifier.semantics { heading() }, style = ThemeType.heading.copy(color = th.c.text))
        Spacer(Modifier.height(8.dp))
        val note = when {
            page -> R.string.link_page_note
            !Sync.connected -> R.string.link_connect
            link.kind == Kind.Song -> R.string.link_song_note
            else -> R.string.link_note
        }
        BasicText(stringResource(note), style = ThemeType.body.copy(color = th.c.muted))
        if (Sync.connected || page) {
            Spacer(Modifier.height(20.dp))
            ActionPill(stringResource(if (page) R.string.bring_look else action), { if (page) imports.toPage(link.url) else imports.start(link) }, Modifier.fillMaxWidth(),
                filled = true, glyph = StillGlyph.Get, busy = imports.busy)
        }
    }
}

internal class PlaylistImport(private val home: ImportHome, val playlistId: String, initial: ImportJob? = null) {
    val current get() = home.current
    private var jobs by mutableStateOf(listOfNotNull(initial))
    val active get() = jobs.any { it.active }
    var retrying by mutableStateOf(false)
        private set

    /** Merged links can contain the same songs. Only the playlist itself knows its unique count. */
    @Composable
    fun line(have: Int, total: Int): String? {
        if (!active) return null
        val one = jobs.singleOrNull()
        return stringResource(R.string.link_getting, one?.ready ?: have, one?.total ?: total)
    }

    suspend fun watch() {
        while (home.current) {
            val next = try {
                home.jobs(playlistId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A background refresh must not interrupt listening, even if home drops out.
                delay(20_000)
                continue
            }
            if (!home.current) return
            if (next != jobs && (active || next.any { it.active })) Sync.soon()
            jobs = next
            if (!active) return
            delay(4_000)
        }
    }

    /** Offered in the playlist's ⋯ menu once a finished import left songs it can try again. */
    val canRetry get() = !retrying && jobs.any { it.retryable }

    fun retry(scope: kotlinx.coroutines.CoroutineScope) {
        if (retrying) return
        retrying = true
        scope.launch {
            try {
                for (job in jobs.filter { it.retryable }) {
                    if (!home.current) break
                    val updated = home.retry(job)
                    jobs = jobs.map { if (it.id == job.id) updated else it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (home.current) importError(e)
            } finally {
                retrying = false
            }
        }
    }
}

@Composable
internal fun playlistImport(ui: Ui, playlist: Playlist): PlaylistImport? {
    val home = remember(Sync.base, Sync.token) { ImportHome.paired() } ?: return null
    val started = ui.imports.started?.takeIf { it.playlistId == playlist.id && it.current }
    if (started == null && !playlist.raw.has("imports") &&
        !playlist.source.contains("Spotify") && !playlist.source.contains("Apple Music")) return null
    val progress = started ?: remember(home, playlist.id) { PlaylistImport(home, playlist.id) }
    val owner = LocalLifecycleOwner.current
    // A neighbouring page can stay composed in the pager. Only the visible playlist polls.
    if (ui.stack().last() == Route.Playlist(playlist.id)) DisposableEffect(progress) {
        ui.imports.shown = progress
        onDispose { if (ui.imports.shown === progress) ui.imports.shown = null }
    }
    if (ui.stack().last() == Route.Playlist(playlist.id) && ui.playerClosed) {
        if (progress.active || progress.retrying) DisposableEffect(playlist.id) {
            ui.imports.getting = playlist.id
            onDispose { ui.imports.getting = null }
        }
        if (!progress.retrying) LaunchedEffect(owner, progress, playlist.updated) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { progress.watch() }
        }
    }
    return progress
}
