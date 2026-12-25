package app.still.music.ui

import app.still.kit.*
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Recommendations
import app.still.music.SharedProfile
import app.still.music.Sync
import app.still.music.Mix
import app.still.music.R
import app.still.music.Track
import app.still.music.listen.Listening
import app.still.music.listen.Models
import app.still.music.listen.SoundSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/*
 * What listening on the phone shows (listen/): Settings' Listening group,
 * Start radio and Similar songs in a song's menu, songs that sound like what
 * was typed in Search, and the vibe words to browse by. Everything here
 * works without home.
 */

/** The model download belongs to the place chosen for learning. */
@Composable
internal fun ListeningGroup() {
    val th = LocalStill.current
    val context = LocalContext.current
    val rec = Recommendations
    val size = Formatter.formatShortFileSize(context, Models.TOTAL)
    val here = Formatter.formatShortFileSize(context, Listening.modelBytes)
    Group(stringResource(R.string.learn_where)) {
        if (Sync.connected) {
            val note = when {
                rec.remote && rec.unavailable -> R.string.taste_away
                SharedProfile.peers.listening == "unavailable" -> R.string.home_needs_models
                else -> R.string.learn_home_note
            }
            SettingsRow({ GlyphIcon(StillGlyph.Wifi, th.c.muted, 20.dp) }, stringResource(R.string.learn_home),
                stringResource(note), onClick = { if (!rec.remote) rec.configure(home = true) },
                choice = rec.remote, tap = Tap.Segment, chevron = false) {
                if (rec.remote) GlyphIcon(StillGlyph.Check, th.c.text, 20.dp)
            }
            Hairline()
        }
        val detail = when {
            Listening.models == "ready" -> stringResource(R.string.models_here, here)
            Listening.models == "getting" -> stringResource(R.string.listen_models_getting, here, size)
            Listening.models == "problem" && Listening.on -> stringResource(R.string.models_retry, here, size)
            Listening.modelBytes > 0 -> stringResource(R.string.models_resume, here, size)
            else -> stringResource(R.string.models_charge, size)
        }
        if (Sync.connected) {
            SettingsRow({ GlyphIcon(StillGlyph.Devices, th.c.muted, 20.dp) }, stringResource(R.string.learn_both), detail,
                onClick = { if (rec.remote) rec.configure(home = false) }, choice = !rec.remote, tap = Tap.Segment, chevron = false) {
                if (!rec.remote) GlyphIcon(StillGlyph.Check, th.c.text, 20.dp)
            }
        } else SettingsRow(StillGlyph.Phone, stringResource(R.string.listen_on), detail)
        if (Listening.models == "getting") ModelBar(Listening.modelBytes.toFloat() / Models.TOTAL)
        if (rec.remote && Listening.modelBytes > 0 && !Listening.removing) {
            Hairline()
            SettingsRow(StillGlyph.Trash, stringResource(R.string.models_free, here), stringResource(R.string.models_keep),
                onClick = Listening::offerRemoval, chevron = false)
        }
        Hairline()
        SettingsRow({ GlyphIcon(StillGlyph.Mix, th.c.muted, 20.dp) }, stringResource(R.string.listen_title),
            if (Listening.on && Listening.hearing.isNotBlank()) stringResource(R.string.listen_hearing, Listening.hearing)
            else stringResource(R.string.listen_heard, Listening.heard, Listening.songs))
    }
}

/** How much of the models is here: a thin line under the row, in the text colour. */
@Composable
private fun ModelBar(k: Float) {
    val th = LocalStill.current
    Box(Modifier.fillMaxWidth().underWords().padding(end = 16.dp, bottom = 10.dp).height(3.dp).clip(CircleShape).background(th.c.text.copy(alpha = 0.1f))) {
        Box(Modifier.fillMaxWidth(k.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape).background(th.c.text))
    }
}

/* ------------------------------------------------------- song menu */

/** The song as sound, once some device has heard it; null before. */
private fun heardSong(t: Track): SoundSpace.Song? = Listening.space.byId[t.id]?.takeIf { it.v != null }

/** Starts a radio from [t], or null while no device has heard the song. */
@Composable
fun radioFrom(ui: Ui, t: Track): (() -> Unit)? {
    @Suppress("UNUSED_VARIABLE") val v = Listening.version
    heardSong(t) ?: return null
    val name = stringResource(R.string.radio_of, t.title)
    return { startRadio(ui, t, name) }
}

fun startFreeplay(ui: Ui) {
    val ticket = ++app.still.music.Playback.request
    val snap = ui.library.now
    ui.scope.launch {
        val ids = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.still.music.Freeplay.batch(snap)
        }
        if (ticket != app.still.music.Playback.request) return@launch
        if (ids.isEmpty()) app.still.music.Toasts.show(app.still.music.StillMusicApp.text(R.string.no_freeplay))
        else ui.deck.freeplay(ids)
    }
}

/** app.js startRadio: the song, then a 40 song walk from it. */
fun startRadio(ui: Ui, t: Track, name: String) {
    val space = Listening.space
    val seed = space.byId[t.id] ?: return
    val snap = ui.library.now
    // The walk weighs every song forty times: worked out off the main thread, played when it is ready.
    ui.scope.launch {
        val ids = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.still.music.Perf.time("radio") {
                listOf(t.id) + app.still.music.Stats.radio(space, snap, seed, 40, snap.history.take(10).toSet())
            }
        }
        app.still.music.ShuffleMemory.mark(name, "radio:${t.id}")
        // The song a radio starts from is one you picked: it sets the mood (docs/mood.md).
        app.still.music.MoodSession.picked(t.id)
        ui.deck.playAll(ids, 0, name)
        // After play(), which forgets any radio before it: this queue is one, so a skip steers it.
        app.still.music.Stats.radioSeed = t.id
    }
}

private const val SIMILAR = "like:"

/** The page of songs like one song (Route.Mix("like:<id>")), as a mix. */
@Composable
fun similarMix(id: String): Mix? {
    if (!id.startsWith(SIMILAR)) return null
    @Suppress("UNUSED_VARIABLE") val v = Listening.version
    val snap = LocalUi.current.library.now
    val t = snap.byId[id.removePrefix(SIMILAR)] ?: return null
    val space = Listening.space
    val similar = SoundSpace.similar(space.byId[t.id], space.songs, 30).mapNotNull { snap.byId[it.id] }
    return Mix(id, t.title, listOf(t) + similar, stringResource(R.string.similar))
}

/* ----------------------------------------------------------- search */

/** Songs that sound like the words typed (sound.js byDescription), the words heard by both models here. */
@Composable
fun rememberSoundHits(q: String, exclude: List<Track>): List<Track> {
    var hits by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val text = q.trim()
    LaunchedEffect(text, Listening.on, Listening.models, Listening.version) {
        if (!Listening.on || text.length < 2 || Listening.models != "ready" || !Listening.space.ready) { hits = null; return@LaunchedEffect }
        delay(380)
        val ids = suspendCancellableCoroutine { c -> Listening.describe(text) { c.resume(it) } }
        hits = text to ids
    }
    val snap = LocalUi.current.library.now
    val shown = hits?.takeIf { it.first == text } ?: return emptyList()
    val skip = exclude.map { it.id }.toSet()
    return shown.second.filter { it !in skip }.mapNotNull { snap.byId[it] }.take(12)
}

fun LazyListScope.soundHitRows(q: String, hits: List<Track>, searched: (Track) -> Unit, ui: Ui) {
    if (hits.isEmpty()) return
    item(key = "sound-h") { SectionHeader(stringResource(R.string.sound_search, q.trim())) }
    itemsIndexed(hits, key = { _, t -> "s:" + t.id }) { i, t ->
        val from = stringResource(R.string.sound_search, q.trim())
        SongRow(t, { searched(t); ui.deck.play(hits.ids(), i, from) })
    }
}

