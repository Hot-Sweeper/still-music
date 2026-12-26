// Joining a home from the code a computer shows: the phone's camera opens stillmusic://join?home=<address>. Any page
// can open that link too, so it never connects by itself: it asks, and says whose address it is.
package app.still.music.ui

import app.still.kit.*
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.still.music.Home
import app.still.music.HomeError
import app.still.music.HomeFound
import app.still.music.R
import app.still.music.StillMusicApp.Companion.text
import app.still.music.Sync
import app.still.music.SyncProblem
import app.still.music.Toasts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAILSCALE = "com.tailscale.ipn"

@Stable
internal class Join(private val ui: Ui) {
    /** The address asked about while the sheet is open. */
    var address by mutableStateOf<String?>(null); private set
    var home by mutableStateOf<HomeFound?>(null); private set
    var problem by mutableStateOf<SyncProblem?>(null); private set
    var joining by mutableStateOf(false); private set
    private var asking: Job? = null

    fun receive(intent: Intent) {
        val link = intent.data ?: return
        if (intent.action != Intent.ACTION_VIEW || link.scheme != "stillmusic" || link.host != "join") return
        val to = Home.joinAddress(runCatching { link.getQueryParameter("home") }.getOrNull())
        if (to == null) { Toasts.show(text(R.string.home_not_there)); return }
        // One at a time: a second link never slips under a finger on its way to Connect.
        if (joining || (address != null && address != to)) return
        ui.imports.uncover()
        ui.imports.shared = null
        address = to
        ask()
    }

    fun ask() {
        val to = address ?: return
        asking?.cancel()
        home = null; problem = null
        if (isHere(to)) return
        asking = ui.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Home.knock(to) } }
            if (address != to) return@launch
            r.onSuccess { home = it }.onFailure { problem = if ((it as? HomeError)?.status == 403) SyncProblem.NotYours else SyncProblem.Away }
        }
    }

    fun isHere(to: String) = Sync.connected && Home.joinAddress(Sync.base) == to

    fun close() { asking?.cancel(); address = null }

    fun connect() {
        val to = home ?: return
        if (joining) return
        joining = true
        Sync.connect(to) { why ->
            joining = false
            if (address != to.base) return@connect
            if (why == null) {
                // Where the songs arrive.
                close()
                ui.select(Page.Home)
            } else { home = null; problem = why }
        }
    }
}

@Composable
internal fun JoinSheet(join: Join) {
    val to = join.address
    var last by remember { mutableStateOf<String?>(null) }
    if (to != null) last = to
    Sheet(open = to != null, onDismiss = { join.close() }, swipeToClose = true) { last?.let { Question(join, it) } }
}

@Composable
private fun Question(join: Join, to: String) {
    val th = LocalStill.current
    val context = LocalContext.current
    val home = join.home
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
        when {
            // Connected meanwhile counts too; its own sheet closes a moment later.
            join.isHere(to) && !join.joining -> {
                Words(stringResource(R.string.pair_same, Sync.name), stringResource(R.string.pair_same_note))
                ActionPill(stringResource(R.string.pair_ok), { join.close() }, Modifier.fillMaxWidth(), filled = true)
            }
            home != null -> {
                val name = home.name.ifBlank { to.substringAfter("://").substringBefore('.') }
                Words(stringResource(R.string.pair_title, name), stringResource(R.string.pair_text), gap = 8.dp)
                // Its address: the name is what the other side calls itself.
                BasicText(stringResource(R.string.pair_songs, to.substringAfter("://"), home.songs), style = ThemeType.small.copy(color = th.quiet))
                if (Sync.connected) BasicText(stringResource(R.string.pair_replace, Sync.name), Modifier.padding(top = 8.dp), style = ThemeType.body.copy(color = th.c.text))
                Spacer(Modifier.height(20.dp))
                ActionPill(stringResource(R.string.home_at_go), { join.connect() }, Modifier.fillMaxWidth(), filled = true, busy = join.joining)
                Spacer(Modifier.height(10.dp))
                ActionPill(stringResource(R.string.pair_later), { join.close() }, Modifier.fillMaxWidth())
            }
            join.problem == SyncProblem.NotYours -> {
                Words(stringResource(R.string.pair_no_title), stringResource(R.string.home_not_yours))
                ActionPill(stringResource(R.string.pair_ok), { join.close() }, Modifier.fillMaxWidth(), filled = true)
            }
            join.problem != null -> {
                Words(stringResource(R.string.pair_away_title), stringResource(R.string.pair_away))
                ActionPill(stringResource(R.string.pair_again), { join.ask() }, Modifier.fillMaxWidth(), filled = true)
                val tailscale = remember { context.packageManager.getLaunchIntentForPackage(TAILSCALE) }
                if (tailscale != null) {
                    Spacer(Modifier.height(10.dp))
                    ActionPill(stringResource(R.string.pair_tailscale), { runCatching { context.startActivity(tailscale) } }, Modifier.fillMaxWidth())
                }
            }
            else -> Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                Spinner(th.c.muted, 20.dp)
                Spacer(Modifier.width(12.dp))
                BasicText(stringResource(R.string.connecting), style = ThemeType.body.copy(color = th.c.muted))
            }
        }
    }
}

@Composable
private fun Words(title: String, note: String, gap: androidx.compose.ui.unit.Dp = 20.dp) {
    val th = LocalStill.current
    BasicText(title, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, maxLines = 3, overflow = TextOverflow.Ellipsis, style = ThemeType.heading.copy(color = th.c.text))
    Spacer(Modifier.height(8.dp))
    BasicText(note, style = ThemeType.body.copy(color = th.c.muted))
    Spacer(Modifier.height(gap))
}
