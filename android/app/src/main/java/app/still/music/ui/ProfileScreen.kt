package app.still.music.ui

import app.still.kit.*
import android.icu.text.ListFormatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.still.music.Connect
import app.still.music.R
import app.still.music.Recommendations
import app.still.music.SharedProfile
import app.still.music.Sync
import app.still.music.track
import app.still.music.listen.Listening
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun RecommendationSettings() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val rec = Recommendations
    Column {
        Group(null) {
            SettingsRow({ GlyphIcon(StillGlyph.Gem, th.c.muted, 20.dp) }, stringResource(R.string.taste_on),
                stringResource(when { rec.enabled -> R.string.taste_disable; Sync.connected -> R.string.taste_note; else -> R.string.taste_local }),
                onClick = { rec.configure(on = !rec.enabled) }, switch = rec.enabled) { StillSwitch(rec.enabled) }
            if (rec.enabled) {
                Hairline()
                val peers = SharedProfile.peers
                if (Sync.connected) {
                    LaunchedEffect(Unit) { SharedProfile.sync() }
                    if (peers.profile.isNotEmpty()) ProfileCode(peers)
                }
                val waiting = Sync.connected && peers.profile.isEmpty()
                SettingsRow(StillGlyph.History, stringResource(R.string.your_profile),
                    stringResource(if (waiting) R.string.profile_waiting else R.string.profile_note),
                    onClick = { ui.push(Route.Profile) })
                Hairline()
                MoreSettings(stringResource(R.string.taste_explore)) {
                    SwitchRow(StillGlyph.Search, stringResource(R.string.taste_explore),
                        stringResource(R.string.taste_explore_note), rec.explore) { rec.configure(sources = it) }
                }
            }
        }
        if (rec.enabled) ListeningGroup()
    }
}

@Composable
private fun ProfileCode(peers: SharedProfile.Peers) {
    val locale = LocalConfiguration.current.locales[0]
    val detail = if (peers.names.isEmpty()) stringResource(R.string.profile_alone)
        else stringResource(R.string.profile_shared, ListFormatter.getInstance(locale).format(peers.names))
    SettingsRow(StillGlyph.Link, stringResource(R.string.profile_code, peers.profile), detail)
    Hairline()
    if (peers.devices.isEmpty()) return

    fun deviceLines() = peers.devices.joinToString("\n") { device ->
        val name = if (device.here) text(R.string.profile_here, device.name) else device.name
        val status = if (device.learns) name else text(R.string.profile_device_off, name)
        if (device.at > 0) text(R.string.profile_device_ago, status, ago(device.at)) else status
    }
    val lines by produceState(deviceLines(), peers.devices, locale) {
        while (true) { value = deviceLines(); delay(60_000) }
    }
    SettingsRow(StillGlyph.Devices, stringResource(R.string.profile_device_list), lines)
    Hairline()
}

@Composable
internal fun ProfileScreen() {
    val title = stringResource(R.string.your_profile)
    val snap = LocalUi.current.library.now
    val peers = SharedProfile.peers
    val state = rememberScrollState()
    val summary by produceState<SharedProfile.Summary?>(null, snap, peers, Recommendations.revision, Listening.version) {
        value = withContext(Dispatchers.Default) { SharedProfile.summary(snap) }
    }
    LaunchedEffect(Unit) { SharedProfile.sync() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(state).padding(horizontal = LocalFrame.current.side)) {
            Spacer(Modifier.height(topRoom() + 52.dp))
            PageTitle(title)
            summary?.let { ProfileDetails(it, peers) }
            Spacer(Modifier.height(bottomRoom()))
        }
        BackBar(title, (state.value / 120f).coerceIn(0f, 1f))
    }
}

/**
 * What your touches said lately, and how often a song Still chose was let run (docs/signals.md, app.js noticedRows):
 * the one number every change to the picks is measured by, then the last touches in plain words. This phone only.
 */
@Composable
private fun Noticed() {
    val snap = LocalUi.current.library.now
    val rows by produceState<List<Pair<String, String>>?>(null, snap, Recommendations.revision) {
        value = withContext(Dispatchers.Default) { noticedRows(snap) }
    }
    val list = rows ?: return
    Group(stringResource(R.string.rec_noticed)) {
        list.forEachIndexed { i, (title, note) ->
            if (i > 0) Hairline()
            SettingsRow(if (i <= 1) StillGlyph.Gem else StillGlyph.History, title, note)
        }
    }
}

/**
 * The rows of What Still noticed: how many touches are kept, the hit rate, then the last touches and skips, newest first,
 * ten rows in all. A `tuned` right after its own speed or reverb row says nothing more and is left out (app.js noticedRows).
 */
internal fun noticedRows(snap: app.still.music.Snapshot, now: Long = app.still.music.Profile.clock()): List<Pair<String, String>> {
    val log = app.still.music.SignalLog.rows()
    val (n, kept) = app.still.music.listen.Signals.hitRate(log, now)
    val (wasN, wasKept) = app.still.music.listen.Signals.hitRate(log, now - 7 * 86_400_000L)
    val out = ArrayList<Pair<String, String>>()
    out += text(R.string.rec_touches, java.text.NumberFormat.getIntegerInstance().format(app.still.music.Diary.rows)) to text(R.string.rec_touches_note)
    out += (if (n >= 5) text(R.string.rec_hits, kept.toString(), n.toString()) else text(R.string.rec_hitsSoon)) to
        (if (n >= 5 && wasN >= 5) text(R.string.rec_hitsBefore, wasKept.toString(), wasN.toString()) else text(R.string.rec_hits_note))
    for (i in log.indices.reversed()) {
        if (out.size >= 10) break
        val r = log[i]
        if (r.kind == "tuned" && (maxOf(0, i - 2) until i).any { j -> log[j].let { (it.kind == "speed" || it.kind == "reverb") && it.id == r.id && r.at - it.at < 1000 } }) continue
        val t = snap.track(r.id) ?: continue
        val word = when (r.kind) {
            "end" -> if (r.how == "skipped") text(R.string.rec_skippedAt, clock((r.s ?: 0) * 1000L)) else null
            "speed" -> text(R.string.rec_did_speed, app.still.music.Speed.label((r.to ?: 1.0).toFloat()))
            "reverb" -> text(R.string.rec_did_reverb, Math.round((r.to ?: 0.0) * 100).toString())
            else -> NOTICED[r.kind]?.let { text(it) }
        }
        if (word != null) out += word to text(R.string.rec_noticedAt, t.title, ago(r.at))
    }
    return out
}

private val NOTICED = mapOf(
    "hit" to R.string.rec_didHit, "save" to R.string.rec_didSave, "like" to R.string.rec_didLike, "repeat" to R.string.rec_didRepeat,
    "again" to R.string.rec_didAgain, "replay" to R.string.rec_didReplay, "louder" to R.string.rec_didLouder, "softer" to R.string.rec_didSofter,
    "look" to R.string.rec_didLook, "tuned" to R.string.rec_didTune, "ahead" to R.string.rec_didAhead, "unlike" to R.string.rec_didUnlike,
    "less" to R.string.rec_didLess, "gone" to R.string.rec_didGone, "passed" to R.string.rec_didPass, "removed" to R.string.rec_didRemove,
)

@Composable
internal fun ProfileDetails(summary: SharedProfile.Summary, peers: SharedProfile.Peers) {
    val th = LocalStill.current
    val synced by produceState(if (peers.synced == 0L) "" else ago(peers.synced), peers.synced) {
        while (peers.synced > 0L) { value = ago(peers.synced); delay(60_000) }
    }
    Group(stringResource(R.string.profile_favourites)) {
        SettingsRow({ GlyphIcon(StillGlyph.Artist, th.c.muted, 20.dp) }, stringResource(R.string.profile_artists),
            summary.artists.joinToString(", ").ifEmpty { stringResource(R.string.profile_early) })
        Hairline()
        SettingsRow({ GlyphIcon(StillGlyph.Mix, th.c.muted, 20.dp) }, stringResource(R.string.profile_sounds),
            summary.sounds.joinToString(", ").replaceFirstChar { it.titlecase() }.ifEmpty { stringResource(R.string.profile_no_sound) })
    }
    Group(stringResource(R.string.profile_listening)) {
        SettingsRow(StillGlyph.Play, stringResource(R.string.profile_plays, summary.plays), stringResource(R.string.profile_plays_note))
        Hairline()
        SettingsRow(StillGlyph.Star, stringResource(R.string.profile_saves, summary.saves), stringResource(R.string.profile_saves_note))
        Hairline()
        SettingsRow({ GlyphIcon(StillGlyph.SkipNext, th.c.muted, 20.dp) }, stringResource(R.string.profile_skips, summary.skips),
            stringResource(R.string.profile_skips_note))
    }
    Noticed()
    Group(stringResource(R.string.profile_devices)) {
        val names = listOfNotNull(Connect.name.takeIf { summary.here }) + peers.names
        SettingsRow(StillGlyph.Devices, stringResource(R.string.profile_from),
            names.joinToString(", ").ifEmpty { stringResource(R.string.profile_none) })
        Hairline()
        val note = when {
            !Sync.connected -> stringResource(R.string.profile_local)
            peers.synced == 0L -> stringResource(R.string.profile_pending)
            SharedProfile.waiting || Sync.problem != null -> stringResource(R.string.profile_away, synced)
            else -> synced
        }
        SettingsRow({ GlyphIcon(StillGlyph.Sync, th.c.muted, 20.dp) }, stringResource(R.string.profile_synced), note)
    }
}
