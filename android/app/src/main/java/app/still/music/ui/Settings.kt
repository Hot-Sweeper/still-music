package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.ArtCovers
import app.still.music.BuildConfig
import app.still.music.Leveling
import app.still.music.Mirror
import app.still.music.Nav
import app.still.music.Packed
import app.still.music.R
import app.still.music.Sound
import app.still.music.StillMusicApp
import app.still.music.Sync
import app.still.music.SyncProblem
import app.still.music.UpdateProblem
import androidx.compose.ui.graphics.graphicsLayer

/**
 * A group of settings on one quiet card, as in Still (Sheet.kt SettingsList): 16 dp corners, the text at 5 %, 20 dp
 * apart. [line]: what the group gives you, muted under its title, for a shared setting that is a group here (Cover light).
 */
@Composable
internal fun Group(title: String?, line: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val th = LocalStill.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 20.dp)) {
        if (title != null) SectionTitle(title)
        if (line != null) BasicText(line, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp).offset(y = (-4).dp),
            style = ThemeType.small.copy(color = th.c.muted, fontSize = 12.5.sp))
        Column(
            Modifier.fillMaxWidth().clip(rounded(16.dp)).background(th.c.text.copy(alpha = StillTokens.emptySlotFill)),
            content = content,
        )
    }
}

internal fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000).toInt()
    return when {
        min < 1 -> text(R.string.just_now)
        min < 60 -> text(R.string.min_ago, min)
        else -> text(R.string.hours_ago, min / 60)
    }
}

@Composable
fun SettingsScreen(page: SettingsPage? = null) {
    app.still.music.DrawnMark("open:settings")
    val title = stringResource(page?.title ?: R.string.settings)
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val bar by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf {
        if (state.firstVisibleItemIndex > 0) 1f else (state.firstVisibleItemScrollOffset / 120f).coerceIn(0f, 1f)
    } }
    Box(Modifier.fillMaxSize()) {
        val side = LocalFrame.current.side
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().testTag("settings-list"), state, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = side, end = side, top = topRoom() + 52.dp)) {
            item(key = "title") { PageTitle(title) }
            when (page) {
                null -> {
                    item(key = "index") { SettingsIndex() }
                    item(key = "updates") { UpdatesGroup() }
                }
                SettingsPage.Appearance -> item { CoverLightGroup() }
                SettingsPage.Navigation -> item { NavigationSettings() }
                SettingsPage.Sound -> {
                    item { SoundGroup() }
                    item { PlaybackSettings() }
                }
                SettingsPage.Library -> item {
                    if (Sync.connected) MirrorGroup()
                    else Group(stringResource(R.string.library_links)) { LibraryRowsSwitches() }
                }
                SettingsPage.Sources -> {
                    item { MusicFromGroup { label, rows -> Group(label, content = rows) } }
                    item { PluginsGroup { label, rows -> Group(label, content = rows) } }
                }
                SettingsPage.Recommendations -> item { RecommendationSettings() }
                SettingsPage.Devices -> {
                    // Music's own home (the library) first, then the kit's devices (packs and settings), as on the
                    // computer. The kit's Home row stays out: one thing is called Home here (DESIGN.md, Words).
                    item(key = "home") { HomeGroup() }
                    if (Sync.connected) item(key = "icons") { DeviceIconsGroup() }
                    item(key = "devices") {
                        DevicesGroup(app.still.music.LocalPhoneSync.current, app.still.music.Toasts.queue, LocalPacks.current,
                            home = false, title = stringResource(R.string.your_devices))
                    }
                }
                // The kit's Packs page (PacksPage): its short notes go to the app's toasts.
                // Layout and gestures have pages of their own here, so the Packs page leaves them out. With sync, a pack
                // whose file came from none of the devices is named there, with Remove.
                SettingsPage.Packs -> item { LocalPacks.current?.let { PacksPage(it, app.still.music.Toasts.queue, arrange = false, sync = app.still.music.LocalPhoneSync.current) } }
                SettingsPage.Arrange -> item {
                    // Swipe hides the tabs: the Tabs rows wait, saying why, until Navigation has a bar (the kit's waiting).
                    val why = stringResource(R.string.tabs_hidden)
                    LocalPacks.current?.let { LayoutGroup(it, app.still.music.Toasts.queue, waiting = { key -> if (key.startsWith("tabs.") && !Nav.layout.hasBar) why else null }) }
                }
                SettingsPage.Gestures -> item { GestureSettings() }
            }
            item(key = "end") { Spacer(Modifier.height(bottomRoom())) }
        }
        // Settings among the tabs: its first page is a tab's own, with nothing to go back to.
        BackBar(title, bar, back = page != null || Page.Settings !in LocalUi.current.pages)
    }
}

/**
 * Settings, Library: which rows appear at the top of Library. Live, kept on this phone (Nav.kt);
 * playlist rows are independent of these switches.
 */
@Composable
private fun LibraryRowsSwitches() {
    val th = LocalStill.current
    val nav = app.still.music.Nav
    SettingsRow({ GlyphIcon(StillGlyph.Album, th.c.muted, 20.dp) }, stringResource(R.string.lib_albums), stringResource(R.string.lib_albums_note),
        onClick = { nav.useLibAlbums(!nav.libAlbums) }, switch = nav.libAlbums) { StillSwitch(nav.libAlbums) }
    Hairline()
    SettingsRow({ GlyphIcon(StillGlyph.Artist, th.c.muted, 20.dp) }, stringResource(R.string.lib_artists), stringResource(R.string.lib_artists_note),
        onClick = { nav.useLibArtists(!nav.libArtists) }, switch = nav.libArtists) { StillSwitch(nav.libArtists) }
    Hairline()
    SettingsRow({ GlyphIcon(StillGlyph.Missing, th.c.muted, 20.dp) }, stringResource(R.string.lib_missing), stringResource(R.string.lib_missing_note),
        onClick = { nav.useLibMissing(!nav.libMissing) }, switch = nav.libMissing) { StillSwitch(nav.libMissing) }
}

/**
 * Settings, Cover light: where the cover's colours are used. Minimal turns it all off in one tap (and back to
 * what was chosen before); Player is Off, Glow or Deep (NowBackdrop.kt), Cover bounce Off to Strong
 * (CoverBounce.kt), Pages Off or Glow (PageGlow.kt).
 * Kept on this device only, like the theme.
 */
@Composable
private fun CoverLightGroup() {
    Group(stringResource(R.string.cover_light), stringResource(R.string.cover_light_line)) {
        SwitchRow(StillGlyph.Palette, stringResource(R.string.light_minimal), stringResource(R.string.light_minimal_note), Sound.minimal) { Sound.useMinimal(it) }
        Hairline()
        MoreSettings(stringResource(R.string.look_more)) {
            CoverOptions()
            Hairline()
            DrawnCovers()
            Hairline()
            LiveBarsSwitch()
            Hairline()
            LiveMarkSwitch()
        }
    }
}

@Composable
private fun CoverOptions() {
    val th = LocalStill.current
    val keys = listOf("off", "glow", "deep")
    val shown = BackdropMath.variant(th, Sound.playerLight)
    val picked = Sound.playerLight.ifEmpty { shown }
    val playerNote = when {
        picked == "deep" && shown == "glow" -> R.string.light_player_deep_light
        picked == "deep" -> R.string.light_player_deep
        picked == "glow" -> R.string.light_player_glow
        else -> R.string.light_player_off
    }
    ChoiceRow(StillGlyph.Image, stringResource(R.string.light_player), stringResource(playerNote),
        listOf(stringResource(R.string.light_off), stringResource(R.string.light_glow), stringResource(R.string.light_deep)), keys.indexOf(picked)) { Sound.usePlayerLight(keys[it]) }
    Hairline()
    // The cover bouncing to the kicks in Now Playing, as on the desktop (CoverBounce.kt).
    CoverBounceRow()
    Hairline()
    val page = if (Sound.pageLight == "off") 0 else 1
    ChoiceRow(StillGlyph.File, stringResource(R.string.light_pages), stringResource(if (page == 0) R.string.light_pages_off else R.string.light_pages_glow),
        listOf(stringResource(R.string.light_off), stringResource(R.string.light_glow)), page) { Sound.usePageLight(if (it == 0) "off" else "glow") }
}

/** How covers are drawn for songs without a picture (the computer's rows of the same names): yours, else the pack's. */
@Composable
private fun DrawnCovers() {
    ArtCovers.look // a pack or another device changed it: read again
    val styles = ArtCovers.STYLES
    val names = listOf(R.string.art_every, R.string.art_shapes, R.string.art_clay, R.string.art_paper, R.string.art_nature, R.string.art_night, R.string.art_screen, R.string.art_silk)
    ChipsRow(StillGlyph.Edit, stringResource(R.string.setting_artStyle), stringResource(R.string.setting_artStyle_line), names.map { stringResource(it) },
        styles.indexOf(Packed.text("covers.style", "every")).coerceAtLeast(0), wrap = true) { Packed.set("covers.style", styles[it]) }
    Hairline()
    ChipsRow(StillGlyph.Palette, stringResource(R.string.setting_artColors), stringResource(R.string.setting_artColors_line), listOf(stringResource(R.string.art_song), stringResource(R.string.art_pack)),
        if (Packed.text("covers.colors", "song") == "pack") 1 else 0) { Packed.set("covers.colors", if (it == 1) "pack" else "song") }
}

@Composable
private fun HomeGroup() {
    val th = LocalStill.current
    Group(null) {
        if (Sync.connected) {
            val lib = StillMusicApp.instance.library.now
            SettingsRow(StillGlyph.Wifi, stringResource(R.string.home_on, Sync.name), stringResource(R.string.home_state, maxOf(Sync.homeSongs, lib.tracks.size), Mirror.shownDone))
            Hairline()
            SettingsRow({ GlyphIcon(StillGlyph.Sync, th.c.muted, 20.dp) }, stringResource(R.string.home_sync),
                syncStatus(),
                shimmer = Sync.busy, onClick = { Sync.now() }, chevron = false)
            Sync.problem?.let { p ->
                Hairline()
                BasicText(stringResource(when (p) { SyncProblem.Away -> R.string.home_away; SyncProblem.Lost -> R.string.home_lost; SyncProblem.NotYours -> R.string.home_not_yours }),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = ThemeType.small.copy(color = if (p == SyncProblem.Away) th.c.muted else th.danger, fontSize = 13.5.sp))
            }
            Hairline()
            MoreSettings(stringResource(R.string.device_more)) {
                SettingsRow(StillGlyph.Close, stringResource(R.string.home_leave), stringResource(R.string.home_leave_note), onClick = { Sync.leave() }, chevron = false)
            }
        } else {
            LaunchedEffect(Unit) { if (Sync.found == null && !Sync.finding) Sync.findHomes() }
            val found = Sync.found
            BasicText(stringResource(R.string.pair_how), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.5.sp))
            Hairline()
            when {
                Sync.finding -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(th.c.muted, 18.dp); Spacer(Modifier.width(12.dp))
                    ShimmerText(stringResource(R.string.home_looking), ThemeType.small.copy(color = th.c.muted, fontSize = 14.sp))
                }
                found.isNullOrEmpty() -> BasicText(stringResource(R.string.home_none), Modifier.padding(16.dp), style = ThemeType.small.copy(color = th.c.muted, fontSize = 14.sp))
                else -> found.forEachIndexed { i, h ->
                    if (i > 0) Hairline()
                    SettingsRow(StillGlyph.Computer, stringResource(R.string.home_use, h.name), stringResource(R.string.home_songs, h.songs), onClick = { Sync.connect(h) })
                }
            }
            Sync.problem?.let { p ->
                BasicText(stringResource(if (p == SyncProblem.NotYours) R.string.home_not_yours else R.string.home_away), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = ThemeType.small.copy(color = th.danger, fontSize = 13.5.sp))
            }
            Hairline()
            var at by rememberSaveable { mutableStateOf("") }
            var missed by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(46.dp).clip(rounded(12.dp)).background(th.c.text.copy(alpha = 0.07f)).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                    if (at.isEmpty()) BasicText(stringResource(R.string.home_at_hint), style = ThemeType.body.copy(color = th.c.muted, fontSize = 15.sp))
                    BasicTextField(at, { at = it; missed = false }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = ThemeType.body.copy(color = th.c.text, fontSize = 15.sp), cursorBrush = SolidColor(th.c.text),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (at.isNotBlank()) Sync.connectTo(at.trim()) { ok -> missed = !ok } }))
                }
                Spacer(Modifier.width(8.dp))
                ActionPill(stringResource(R.string.home_at_go), { if (at.isNotBlank()) Sync.connectTo(at.trim()) { ok -> missed = !ok } }, filled = true)
            }
            if (missed) BasicText(stringResource(R.string.home_not_there), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = ThemeType.small.copy(color = th.danger, fontSize = 13.5.sp))
            SettingsRow({ GlyphIcon(StillGlyph.Sync, th.c.muted, 20.dp) }, stringResource(R.string.home_find), null, onClick = { Sync.findHomes() }, chevron = false)
        }
    }
}

@Composable
private fun MirrorGroup() {
    var on by remember { mutableStateOf(Mirror.on) }
    var mobile by remember { mutableStateOf(Mirror.mobile) }
    val total = maxOf(Mirror.shownTotal, StillMusicApp.instance.library.now.tracks.size)
    val detail = when {
        !on -> stringResource(R.string.mirror_off)
        Mirror.shownProblem == "away" -> stringResource(R.string.mirror_away)
        Mirror.shownProblem == "wifi" -> stringResource(R.string.mirror_wifi)
        Mirror.shownProblem == "full" -> stringResource(R.string.mirror_full)
        Mirror.shownTitle.isNotBlank() -> stringResource(R.string.mirror_state, Mirror.shownDone, total) + ", " + stringResource(R.string.mirror_getting, Mirror.shownTitle)
        else -> stringResource(R.string.mirror_state, Mirror.shownDone, total)
    }
    Group(null) {
        SwitchRow(StillGlyph.Storage, stringResource(R.string.mirror_phone), detail, on) { on = it; Mirror.configure(on = it) }
        if (on) {
            Hairline()
            SwitchRow(StillGlyph.Wifi, stringResource(R.string.mirror_mobile), if (mobile) null else stringResource(R.string.mirror_mobile_note), mobile) { mobile = it; Mirror.configure(mobile = it) }
        }
        Hairline()
        MoreSettings(stringResource(R.string.library_more)) { LibraryRowsSwitches() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoundGroup() {
    val th = LocalStill.current
    Group(null) {
        LevelRow()
        Hairline()
        Row(Modifier.padding(start = 14.dp, top = 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(StillGlyph.Equalizer, th.c.muted, 20.dp)
            Spacer(Modifier.width(14.dp))
            BasicText(stringResource(R.string.eq), Modifier.weight(1f), style = ThemeType.body.copy(color = th.c.text, fontWeight = FontWeight(560)))
            if (Sound.preset == "custom") BasicText(stringResource(R.string.sound_eq_custom), style = ThemeType.small.copy(color = th.c.muted, fontSize = 13.sp))
        }
        FlowRow(Modifier.underWords().padding(end = 12.dp, top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Sound.PRESETS.keys.forEach { key ->
                val chosen = Sound.preset == key
                Box(
                    Modifier.height(40.dp).clip(pillShape()).background(if (chosen) th.c.text else th.c.text.copy(alpha = 0.08f))
                        .clickable(role = Role.RadioButton, tap = if (chosen) Tap.None else null) { Sound.usePreset(key) }.semantics { selected = chosen }.padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(stringResource(presetNames.getValue(key)), style = ThemeType.label.copy(color = if (chosen) th.canvas else th.c.text, fontSize = 14.sp))
                }
            }
        }
        // The curve, the same as a song's own (EqCurve): heard while a dot moves, kept when it lets go.
        EqCurve(
            Sound.gains, th.c.text.copy(alpha = StillTokens.emptySlotFill).compositeOver(th.canvas),
            onMove = { Sound.useGains(it, keep = false) }, onDone = { Sound.useGains(Sound.gains) },
            modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
        )
    }
}

internal val presetNames = mapOf(
    "flat" to R.string.eq_flat, "bass" to R.string.eq_bass, "warm" to R.string.eq_warm, "vocal" to R.string.eq_vocal,
    "bright" to R.string.eq_bright, "night" to R.string.eq_night, "loud" to R.string.eq_loud,
)

/**
 * Updates: the last group, the same in every Still app (still-ecosystem DESIGN.md, Updates), drawn by the kit
 * (UpdatesGroup). Still Music's own updater (Updater.kt) does the work and fills the kit's UpdateInfo.
 */
@Composable
internal fun UpdatesGroup(up: app.still.music.Updater = StillMusicApp.instance.updater) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val r = up.available
    // This version's What's new, again (kept from the update that brought it).
    val notes = remember(r) { app.still.music.WhatsNew.current(context) }
    app.still.kit.UpdatesGroup(updateInfo(up, notes != null), onCheck = { up.checkNow() }, onInstall = { up.installNow() },
        onAuto = { up.useAuto(it) }, onWhatsNew = { app.still.music.WhatsNew.shown = notes }, title = stringResource(R.string.updates))
}

/** What the updater says now, in the kit's words: the offer, its progress, a problem as one plain line. */
@Composable
internal fun updateInfo(up: app.still.music.Updater, whatsNew: Boolean): app.still.kit.UpdateInfo {
    val r = up.available
    val problem = when (up.problem) {
        UpdateProblem.Damaged -> stringResource(R.string.update_damaged)
        UpdateProblem.WrongKey -> stringResource(R.string.update_wrong_key)
        UpdateProblem.Failed -> stringResource(R.string.update_failed, up.problemDetail ?: "")
        UpdateProblem.Unreachable -> if (r != null) stringResource(R.string.update_unreachable) else null
        else -> null
    }
    return app.still.kit.UpdateInfo(
        appName = stringResource(R.string.app_name), version = BuildConfig.VERSION_NAME,
        checking = up.checking, unreachable = up.unreachable,
        offer = r?.let { app.still.kit.UpdateOffer(it.versionName, it.notes) },
        progress = up.progress, allow = up.problem == UpdateProblem.Allow,
        waits = r != null && up.ready == r, problem = problem, auto = up.auto,
        previous = up.previous?.versionName, whatsNew = whatsNew, checked = up.checked,
    )
}

/** Loudness levelling: Settings' switch row, with music's own wave glyph, and how loud while it is on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LevelRow() {
    val th = LocalStill.current
    SettingsRow({ GlyphIcon(StillGlyph.Mix, th.c.muted, 20.dp) }, stringResource(R.string.level), stringResource(R.string.level_note),
        onClick = { Sound.useLevel(!Sound.level) }, switch = Sound.level) { StillSwitch(Sound.level) }
    if (Sound.level) {
        val names = mapOf("quiet" to R.string.level_quiet, "normal" to R.string.level_normal, "loud" to R.string.level_loud)
        FlowRow(Modifier.underWords().padding(end = 12.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Leveling.LEVELS.keys.forEach { key ->
                val chosen = Sound.levelTo == key
                Box(
                    Modifier.height(40.dp).clip(pillShape()).background(if (chosen) th.c.text else th.c.text.copy(alpha = 0.08f))
                        .clickable(role = Role.RadioButton, tap = if (chosen) Tap.None else null) { Sound.useLevelTo(key) }.semantics { selected = chosen }.padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(stringResource(names.getValue(key)), style = ThemeType.label.copy(color = if (chosen) th.canvas else th.c.text, fontSize = 14.sp))
                }
            }
        }
    }
}
