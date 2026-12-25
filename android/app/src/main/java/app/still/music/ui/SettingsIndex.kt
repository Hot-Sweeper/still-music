package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.still.music.Mirror
import app.still.music.MusicFrom
import app.still.music.Nav
import app.still.music.NavLayout
import app.still.music.R
import app.still.music.Recommendations
import app.still.music.Sound
import app.still.music.Sources
import app.still.music.Sync
import app.still.music.SyncProblem
import app.still.music.Xfade
import kotlinx.coroutines.delay

/** The pages a Settings row opens (each with a back round). */
enum class SettingsPage(val title: Int, val icon: StillGlyph) {
    // still-ecosystem DESIGN.md, Words: Theme (never Appearance), Home (never devices or server).
    /** Cover light: the Theme group's own row (the swatches and Packs sit on the first page). */
    Appearance(R.string.cover_light, StillGlyph.Image),
    Navigation(R.string.nav_title, StillGlyph.Phone),
    Sound(R.string.sound, StillGlyph.Equalizer),
    Library(R.string.tab_library, StillGlyph.Library),
    Sources(R.string.sources_plugins, StillGlyph.Globe),
    Recommendations(R.string.taste_title, StillGlyph.Gem),
    Devices(R.string.devices, StillGlyph.Home),
    /** Still packs (Packs.kt): the kit's Packs page, from Theme. */
    Packs(R.string.packs, StillGlyph.Palette),
    /** Layout: what sits where (the kit's LayoutGroup). */
    Arrange(R.string.page_arrange, StillGlyph.Grip),
    /** Layout: what each gesture does (the kit's GesturesGroup) and the ones nobody can change. */
    Gestures(R.string.gestures, StillGlyph.Pointer),
}

/**
 * The first page of Settings, in the kit's order and words (still-ecosystem DESIGN.md, The Settings page): Music's own
 * rows first, the most used first (Connect to your home leads while there is none), Layout as Music's own last group,
 * then Theme with the swatches, Packs and Cover light, Haptics, Devices, More with Language, and Updates last.
 */
@Composable
internal fun SettingsIndex() {
    val ui = LocalUi.current
    val th = LocalStill.current
    val packs = LocalPacks.current
    @Composable fun Row(page: SettingsPage) = SettingsRow({ StillIcon(page.icon, th.c.muted, 20.dp) }, stringResource(page.title), summary(page),
        onClick = { ui.push(Route.Preferences(page)) })
    @Composable fun Rows(pages: List<SettingsPage>) = pages.forEachIndexed { i, page -> if (i > 0) Hairline(); Row(page) }
    // Music's own: keep connecting a home in reach when opening Settings from an empty library. Layout is Music's
    // own last group (what sits where, what gestures do), as on the computer.
    Group(null) { Rows(listOfNotNull(SettingsPage.Devices.takeIf { !Sync.connected }, SettingsPage.Sound, SettingsPage.Library, SettingsPage.Sources, SettingsPage.Recommendations)) }
    Group(stringResource(app.still.kit.R.string.still_layout)) { Rows(listOf(SettingsPage.Navigation, SettingsPage.Arrange, SettingsPage.Gestures)) }
    // Theme: the swatches, Packs, then Music's own Cover light.
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 20.dp)) {
        SectionTitle(stringResource(R.string.theme))
        ThemeSwatches(Sound.theme) { Sound.useTheme(it) }
    }
    Group(null) {
        packs?.let { PacksRow(it) { ui.push(Route.Preferences(SettingsPage.Packs)) }; Hairline() }
        Row(SettingsPage.Appearance)
    }
    // Haptics answers its own switch: one buzz as it comes on (the proof it works), nothing as it goes off. The kit's
    // SwitchRow plays before the change, while haptics are still off, so this row plays after it.
    val view = androidx.compose.ui.platform.LocalView.current
    Group(null) {
        SettingsRow(StillGlyph.Haptics, stringResource(R.string.haptics), stringResource(R.string.haptics_note), tap = Tap.None, chevron = false, switch = Sound.haptics,
            onClick = { val on = !Sound.haptics; Sound.useHaptics(on); if (on) Tactile.play(view, Tap.On) }) { StillSwitch(Sound.haptics) }
    }
    if (Sync.connected) Group(null) { Row(SettingsPage.Devices) }
    LanguageGroup()
}

/**
 * More, folded: Language, which follows the system unless you choose one (Android's own per app language, from
 * Android 13; before it the system's is the only one, and the row is not shown).
 */
@Composable
private fun LanguageGroup() {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val lm = context.getSystemService(android.app.LocaleManager::class.java) ?: return
    val tags = listOf("", "en", "de")
    var chosen by remember { mutableStateOf(lm.applicationLocales.get(0)?.language.orEmpty().takeIf { it in tags } ?: "") }
    Group(null) {
        MoreSettings(null) {
            ChoiceRow(StillGlyph.Globe, stringResource(R.string.language), stringResource(R.string.language_line),
                listOf(stringResource(R.string.language_system), stringResource(R.string.language_en), stringResource(R.string.language_de)), tags.indexOf(chosen)) { i ->
                chosen = tags[i]
                lm.applicationLocales = if (tags[i].isEmpty()) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(tags[i])
            }
        }
    }
}

@Composable
private fun summary(page: SettingsPage): String = when (page) {
    SettingsPage.Appearance -> stringResource(if (Sound.minimal) R.string.light_minimal else R.string.cover_light_line)
    SettingsPage.Navigation -> stringResource(when (Nav.layout) {
        NavLayout.Swipe -> R.string.nav_swipe
        NavLayout.TwoTabs -> R.string.nav_two
        NavLayout.ThreeTabs -> R.string.nav_three
    }).let { name -> Nav.fromPack?.takeIf { Nav.packDecides }?.let { stringResource(R.string.nav_from_line, name, it.from) } ?: name }
    SettingsPage.Arrange -> stringResource(R.string.arrange_note)
    SettingsPage.Gestures -> stringResource(R.string.gestures_note)
    SettingsPage.Sound -> stringResource(if (Xfade.on) R.string.blend_on else R.string.blend_off,
        stringResource(presetNames[Sound.preset] ?: R.string.sound_eq_custom))
    SettingsPage.Library -> when {
        !Sync.connected -> songsText(LocalUi.current.library.now.shown.size)
        !Mirror.on -> stringResource(R.string.library_stream)
        Mirror.shownProblem == "full" -> stringResource(R.string.mirror_full)
        Mirror.shownProblem == "wifi" -> stringResource(R.string.mirror_wifi)
        Mirror.shownProblem == "away" -> stringResource(R.string.mirror_away)
        else -> stringResource(R.string.library_download)
    }
    SettingsPage.Sources -> stringResource(when (Sources.from) {
        MusicFrom.Home -> R.string.from_home
        MusicFrom.HomeThenPhone -> R.string.from_both
        MusicFrom.Phone -> R.string.from_phone
    })
    SettingsPage.Recommendations -> stringResource(when {
        !Recommendations.enabled -> R.string.learning_off
        !Sync.connected -> R.string.learning_here
        Recommendations.remote -> R.string.learning_home
        else -> R.string.learning_both
    })
    SettingsPage.Packs -> LocalPacks.current?.let { it.version; it.engine.describe() }.orEmpty()
    SettingsPage.Devices -> if (Sync.connected) stringResource(R.string.device_status, Sync.name, syncStatus())
        else stringResource(R.string.home_line)
}

@Composable
internal fun syncStatus(): String {
    val at = Sync.syncedAt
    if (Sync.busy) return stringResource(R.string.home_syncing)
    if (Sync.problem == SyncProblem.Away) return stringResource(R.string.mirror_away)
    if (Sync.problem != null) return stringResource(R.string.sync_failed)
    if (at == 0L) return stringResource(R.string.home_sync_note)
    val age by produceState(ago(at), at) {
        while (true) {
            value = ago(at)
            delay(60_000)
        }
    }
    return stringResource(R.string.home_synced, age)
}
