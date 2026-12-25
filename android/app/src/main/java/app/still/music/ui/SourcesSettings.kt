package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.Accounts
import app.still.music.Home
import app.still.music.Hop
import app.still.music.MusicFrom
import app.still.music.R
import app.still.music.Sources
import app.still.music.StillMusicApp
import app.still.music.Sync
import app.still.music.Toasts
import app.still.music.PluginExtras
import app.still.music.Recommendations
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginHost
import app.still.music.plugins.Trust
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Settings, Where music comes from: three choices, each a row that is the
 * choice, and a live line saying where songs come from right now.
 */
@Composable
fun MusicFromGroup(group: @Composable (String, @Composable ColumnScope.() -> Unit) -> Unit) {
    val th = LocalStill.current
    val from = Sources.from
    group(stringResource(R.string.from_title)) {
        val choices = listOf(
            Triple(MusicFrom.Home, R.string.from_home, if (Sync.connected) R.string.from_home_note else R.string.from_home_none),
            Triple(MusicFrom.HomeThenPhone, R.string.from_both, R.string.from_both_note),
            Triple(MusicFrom.Phone, R.string.from_phone, R.string.from_phone_note),
        )
        choices.forEachIndexed { i, (f, title, note) ->
            if (i > 0) Hairline()
            val chosen = f == from
            val glyph = when (f) { MusicFrom.Home -> StillGlyph.Computer; MusicFrom.HomeThenPhone -> StillGlyph.Devices; MusicFrom.Phone -> StillGlyph.Phone }
            Box(Modifier.semantics { selected = chosen; role = Role.RadioButton }) {
                SettingsRow(glyph, stringResource(title), stringResource(note), onClick = { Sources.use(f) }) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { if (chosen) GlyphIcon(StillGlyph.Check, th.c.text, 20.dp) }
                }
            }
        }
        Hairline()
        // What is true right now: where the next search goes.
        val plugins = PluginHost.all
        val now = remember(from, plugins, Sync.connected, Sources.lastHop) { Sources.hops("search").firstOrNull() }
        val line = when (now) {
            is Hop.AtHome -> stringResource(R.string.from_now_home, Sync.name)
            is Hop.OnPhone -> stringResource(if (from != MusicFrom.Phone && Sync.connected && Home.away()) R.string.from_now_phone_away else R.string.from_now_phone, now.plugin.name)
            null -> stringResource(if (Sync.connected) R.string.source_unavailable else R.string.from_now_nothing)
        }
        BasicText(line, Modifier.underWords().padding(end = 16.dp, top = 12.dp, bottom = 12.dp), style = ThemeType.small.copy(color = th.quiet, fontSize = 13.5.sp))
        // A source signed in with the account the home keeps for it (the sign-in shared from the desktop).
        for (u in Accounts.using.values.sortedBy { it.name }) {
            val said = stringResource(if (u.premium == true) R.string.account_from_home_premium else R.string.account_from_home, u.name)
            BasicText(said, Modifier.underWords().padding(end = 16.dp, bottom = 12.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
        }
        // The account from home stopped working and the home's copy did too: a quiet line, never a popup.
        if (Accounts.needsSignIn) {
            BasicText(stringResource(R.string.account_needs_sign_in), Modifier.underWords().padding(end = 16.dp, bottom = 12.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
        }
    }
}

/** Settings, Plugins: the ones on this phone (added after their sheet) and the home's, as SPEC.md says. */
@Composable
fun PluginsGroup(group: @Composable (String, @Composable ColumnScope.() -> Unit) -> Unit) {
    val th = LocalStill.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { PluginHost.refresh() } }
    val base = Sync.base
    var home by remember(base) { mutableStateOf<List<JSONObject>?>(null) }
    LaunchedEffect(Sync.connected, base) {
        home = if (!Sync.connected) null else withContext(Dispatchers.IO) {
            runCatching {
                val r = Home.request(Sync.base!!, "/api/plugins", Sync.token, timeout = 4000, read = 8000) as JSONObject
                r.optJSONArray("plugins")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            }.getOrNull()
        }
        if (base != null) home?.let { PluginExtras.accept(base, it) }
    }
    val lang = LocalConfiguration.current.locales[0]?.language ?: "en"
    group(stringResource(R.string.plugins)) {
        Label(stringResource(R.string.plugins_phone))
        val all = PluginHost.all
        if (all.isEmpty()) SettingsRow(StillGlyph.Phone, stringResource(R.string.plugins_none), stringResource(R.string.plugins_none_note))
        all.forEachIndexed { i, p ->
            if (i > 0) Hairline()
            PhonePluginRow(p, lang)
            PluginExtras.phone(p)?.let { ExtraRows(it) }
        }
        val h = home
        if (Sync.connected && h != null) {
            Hairline()
            Label(stringResource(R.string.plugins_home))
            if (h.isEmpty()) SettingsRow(StillGlyph.Computer, stringResource(R.string.plugins_home_none), stringResource(R.string.plugins_home_note))
            h.forEachIndexed { i, o ->
                if (i > 0) Hairline()
                val d = o.opt("description").let { if (it is JSONObject) it.optString(lang).ifBlank { it.optString("en") } else it as? String }.orEmpty()
                val on = o.optBoolean("enabled")
                SettingsRow(StillGlyph.Computer, o.optString("name"), listOf(if (on) stringResource(R.string.plugin_on_home) else stringResource(R.string.plugin_off), d).filter { it.isNotBlank() }.joinToString(" · "))
                if (base != null) PluginExtras.home(base, o)?.let { ExtraRows(it) }
            }
        }
    }
}

@Composable
private fun ExtraRows(offer: PluginExtras.Offer) {
    for (cap in listOf("theme", "context")) {
        if (!offer.has(cap)) continue
        Hairline()
        val theme = cap == "theme"
        val title = stringResource(if (theme) R.string.extra_theme else R.string.extra_context)
        val icon = if (theme) StillGlyph.Palette else StillGlyph.Search
        if (!theme && (!Recommendations.enabled || (offer.phone == null && Sources.from == MusicFrom.Phone))) {
            SettingsRow(icon, title, stringResource(if (!Recommendations.enabled) R.string.extra_learn else R.string.extra_home))
        } else {
            SwitchRow(icon, title, stringResource(if (theme) R.string.extra_theme_note else R.string.extra_context_note),
                PluginExtras.selected(cap) == offer.key) { PluginExtras.choose(cap, if (it) offer.key else null) }
        }
    }
}

@Composable
private fun Label(text: String) {
    val th = LocalStill.current
    BasicText(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp, fontWeight = FontWeight(600)))
}

@Composable
private fun PhonePluginRow(p: PhonePlugin, lang: String) {
    val outdated = p.pkg in PluginHost.outdated
    val detail = when {
        p.problem != null -> stringResource(R.string.plugin_broken)
        p.verdict is Trust.Verdict.Refused -> stringResource(R.string.plugin_refused)
        p.verdict is Trust.Verdict.New -> stringResource(R.string.plugin_new)
        p.verdict is Trust.Verdict.Review -> stringResource(R.string.plugin_review)
        outdated -> stringResource(R.string.plugin_update)
        !p.on -> stringResource(R.string.plugin_off)
        else -> p.manifest?.description(lang).orEmpty().ifBlank { null }
    }
    if (p.trusted) SettingsRow(StillGlyph.Phone, p.name, detail, onClick = { PluginSheet.shown = p }) {
        // The switch alone turns it on or off; the rest of the row opens its sheet.
        val shown = p.on && !outdated
        Box(
            Modifier.clip(rounded(16.dp)).clickable(role = Role.Switch, tap = Tactile.flip(!p.on)) { PluginHost.setOn(p, !p.on) }
                .semantics { toggleableState = androidx.compose.ui.state.ToggleableState(shown) }.padding(6.dp),
        ) { StillSwitch(shown) { on -> if (on != p.on) PluginHost.setOn(p, on) } }
    }
    else SettingsRow(StillGlyph.Phone, p.name, detail, onClick = { PluginSheet.shown = p })
}

/* ------------------------------------------------------------------ the sheet */

/** Which plugin's sheet is open (from Settings). */
object PluginSheet {
    var shown by mutableStateOf<PhonePlugin?>(null)
}

/**
 * The plugin's sheet: before first use (and again when its signer changed or
 * it can do more), its name, author, what it may do in plain words and its
 * signing certificate's fingerprint, with Add and Cancel. For an added one,
 * the same facts with Ask it first and Remove (Undo in the toast).
 */
@Composable
fun PluginSheetHost() {
    val shown = PluginSheet.shown
    var last by remember { mutableStateOf<PhonePlugin?>(null) }
    if (shown != null) last = shown
    val p = last ?: return
    Sheet(open = shown != null, onDismiss = { PluginSheet.shown = null }) { PluginFacts(p) }
}

@Composable
private fun PluginFacts(p: PhonePlugin) {
    val feel = LocalFeel.current
    val th = LocalStill.current
    val lang = LocalConfiguration.current.locales[0]?.language ?: "en"
    val m = p.manifest
    val v = p.verdict
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)) {
        BasicText(p.name, style = ThemeType.heading.copy(color = th.c.text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight(680)))
        if (m != null) BasicText(stringResource(R.string.plugin_by, m.author.ifBlank { "?" }, m.version), Modifier.padding(top = 2.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
        m?.description(lang)?.ifBlank { null }?.let { BasicText(it, Modifier.padding(top = 12.dp), style = ThemeType.body.copy(color = th.c.text, fontSize = 15.sp)) }

        if (v is Trust.Verdict.Refused) {
            Spacer(Modifier.height(14.dp))
            Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_refused), strong = true)
            Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_asks, v.extra.joinToString(", ") { it.removePrefix("android.permission.") }), strong = true)
        } else if (m != null && p.problem == null) {
            val review = v as? Trust.Verdict.Review
            if (review?.otherSigner == true) { Spacer(Modifier.height(14.dp)); Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_signer_changed), strong = true) }
            if (review != null && (review.newHosts.isNotEmpty() || review.newPermissions.isNotEmpty())) {
                Heading(stringResource(R.string.plugin_may_new))
                if (review.newHosts.isNotEmpty()) Line({ GlyphIcon(StillGlyph.Globe, it, 16.dp) }, reaches(review.newHosts.sorted()), strong = true)
                review.newPermissions.forEach { perm -> Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_asks, perm.removePrefix("android.permission.")), strong = true) }
            }
            Heading(stringResource(R.string.plugin_may))
            if (m.can("search")) Line({ GlyphIcon(StillGlyph.Search, it, 16.dp) }, stringResource(R.string.plugin_cap_search))
            if (m.can("stream")) Line({ GlyphIcon(StillGlyph.Play, it, 16.dp) }, stringResource(R.string.plugin_cap_stream))
            if (m.can("save")) Line({ GlyphIcon(StillGlyph.Download, it, 16.dp) }, stringResource(R.string.plugin_cap_save))
            if (m.can("album") || m.can("artist")) Line({ GlyphIcon(StillGlyph.Album, it, 16.dp) }, stringResource(R.string.plugin_cap_pages))
            if (m.can("faces")) Line({ GlyphIcon(StillGlyph.Artist, it, 16.dp) }, stringResource(R.string.plugin_cap_faces))
            if (m.can("lyrics")) Line({ GlyphIcon(StillGlyph.Lyrics, it, 16.dp) }, stringResource(R.string.plugin_cap_lyrics))
            if (m.can("theme")) Line({ GlyphIcon(StillGlyph.Palette, it, 16.dp) }, stringResource(R.string.extra_theme_note))
            if (m.can("context")) Line({ GlyphIcon(StillGlyph.Search, it, 16.dp) }, stringResource(R.string.extra_context_note))
            if (m.account) Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_account))
            Line({ GlyphIcon(StillGlyph.Globe, it, 16.dp) }, if (m.hosts.isEmpty()) stringResource(R.string.plugin_offline) else reaches(m.hosts))
            Line({ GlyphIcon(StillGlyph.Storage, it, 16.dp) }, stringResource(R.string.plugin_sandbox))
            // Honest about what Android can hold it to.
            if (m.hosts.isNotEmpty()) BasicText(stringResource(R.string.plugin_internet_note),
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(rounded(12.dp)).background(th.c.text.copy(alpha = 0.06f)).padding(horizontal = 12.dp, vertical = 10.dp),
                style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp, lineHeight = 18.sp))
        } else {
            Spacer(Modifier.height(14.dp)); Line({ GlyphIcon(StillGlyph.Key, it, 16.dp) }, stringResource(R.string.plugin_broken), strong = true)
        }

        Heading(stringResource(R.string.plugin_fingerprint))
        BasicText(p.seen.cert, style = ThemeType.small.copy(color = th.c.text, fontSize = 12.5.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace))
        BasicText(stringResource(R.string.plugin_app, p.pkg), Modifier.padding(top = 6.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 12.5.sp))

        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val close = { PluginSheet.shown = null }
            when {
                p.trusted -> {
                    if (PluginHost.all.count { it.trusted } > 1 && PluginHost.all.firstOrNull { it.trusted }?.pkg != p.pkg)
                        ActionPill(stringResource(R.string.plugin_first), { PluginHost.first(p); close() }, Modifier.weight(1f))
                    val removed = stringResource(R.string.plugin_removed, p.name)
                    val undo = stringResource(R.string.plugin_undo)
                    ActionPill(stringResource(R.string.plugin_remove), {
                        feel?.play(Tap.Confirm); PluginHost.remove(p); close()
                        Toasts.show(removed, undo) { PluginHost.add(p) }
                    }, Modifier.weight(1f))
                }
                v is Trust.Verdict.Refused || p.problem != null || m == null ->
                    ActionPill(stringResource(R.string.plugin_close), close, Modifier.weight(1f))
                else -> {
                    ActionPill(stringResource(R.string.plugin_cancel), close, Modifier.weight(1f))
                    val added = stringResource(R.string.plugin_added, p.name)
                    ActionPill(stringResource(R.string.plugin_add), { PluginHost.add(p); close(); Toasts.show(added) }, Modifier.weight(1f), filled = true)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun reaches(hosts: List<String>): String =
    if (hosts.size == 1) stringResource(R.string.plugin_reaches, hosts[0]) else stringResource(R.string.plugin_reaches_more, hosts[0], hosts.size - 1)

@Composable
private fun Heading(text: String) {
    val th = LocalStill.current
    BasicText(text, Modifier.padding(top = 18.dp, bottom = 6.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp, fontWeight = FontWeight(600)))
}

/** One thing it may do, in plain words after its icon (.st-perms): muted, and in text colour when it asks for attention (never red). */
@Composable
private fun Line(icon: @Composable (androidx.compose.ui.graphics.Color) -> Unit, text: String, strong: Boolean = false) {
    val th = LocalStill.current
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp).size(18.dp), contentAlignment = Alignment.Center) { icon(if (strong) th.c.text else th.c.muted) }
        Spacer(Modifier.width(12.dp))
        BasicText(text, style = ThemeType.body.copy(color = th.c.text, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = if (strong) FontWeight(600) else FontWeight(400)))
    }
}
