package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.still.music.Connect
import app.still.music.Device
import app.still.music.DeviceIcons
import app.still.music.Home
import app.still.music.R
import app.still.music.Sync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What each icon is called, for TalkBack and as a device's kind. */
private val iconNames = mapOf("home" to R.string.icons_home, "house" to R.string.icons_house, "village" to R.string.icons_village, "castle" to R.string.icons_castle,
    "storage" to R.string.icons_storage, "computer" to R.string.icons_computer, "desktop" to R.string.icons_desktop, "laptop" to R.string.icons_laptop,
    "tablet" to R.string.icons_tablet, "phone" to R.string.icons_phone, "watch" to R.string.icons_watch, "tv" to R.string.icons_tv,
    "speaker" to R.string.icons_speaker, "speaker-bluetooth" to R.string.icons_speaker_bluetooth, "headphones" to R.string.icons_headphones,
    "radio" to R.string.icons_radio, "car" to R.string.icons_car, "bike" to R.string.icons_bike, "train" to R.string.icons_train, "cafe" to R.string.icons_cafe,
    "mountain" to R.string.icons_mountain, "star" to R.string.icons_star, "heart" to R.string.icons_heart, "gem" to R.string.icons_gem)

/** The one it gets by itself. */
private val DeviceIcons.Row.plain get() = if (home) StillGlyph.Home else plainGlyph(kind, null, id, name)
private val DeviceIcons.Row.glyph get() = DeviceIcons.now[key]?.let(StillGlyph::of) ?: plain

/** Settings, Home: an icon of your own for the home and each device (DeviceIcons.kt), the same on all of them. */
@Composable
internal fun DeviceIconsGroup() {
    val base = Sync.base ?: return
    val token = Sync.token ?: return
    val th = LocalStill.current
    var paired by remember(base) { mutableStateOf<JSONArray?>(null) }
    LaunchedEffect(base, token) {
        withContext(Dispatchers.IO) { runCatching { (Home.request(base, "/api/devices", token, timeout = 8000, read = 8000) as JSONObject).optJSONArray("devices") }.getOrNull() }
            ?.let { paired = it }
    }
    var picking by remember { mutableStateOf<DeviceIcons.Row?>(null) }
    val rows = DeviceIcons.rows(Sync.name, Device(Connect.id, Connect.name, Connect.kind), paired, Connect.devices)
    Group(stringResource(R.string.icons_title)) {
        rows.forEachIndexed { i, d ->
            if (i > 0) Hairline()
            val what = when {
                d.home -> R.string.icons_your_home
                d.here -> R.string.this_phone
                d.kind.isBlank() -> R.string.icons_other
                else -> iconNames[d.plain.id] ?: R.string.icons_other
            }
            SettingsRow({ GlyphIcon(d.glyph, th.c.muted, 20.dp) }, d.name, stringResource(what), onClick = { picking = d })
        }
    }
    Sheet(open = picking != null, onDismiss = { picking = null }) {
        val d = lastOf(picking) ?: return@Sheet
        IconPicker(d) { icon -> picking = null; if (icon != (DeviceIcons.now[d.key] ?: "")) DeviceIcons.pick(d.key, icon) }
    }
}

@Composable
private fun IconPicker(d: DeviceIcons.Row, pick: (String) -> Unit) {
    val th = LocalStill.current
    val now = DeviceIcons.now[d.key]?.takeIf { StillGlyph.of(it) != null }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        SectionTitle(stringResource(R.string.icons_pick, d.name))
        for (line in DeviceIcons.ICONS.chunked(6)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (id in line) {
                val glyph = StillGlyph.of(id) ?: continue
                val name = stringResource(iconNames.getValue(id))
                Box(Modifier.size(52.dp).clip(CircleShape).background(if (id == now) th.c.text.copy(alpha = 0.1f) else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(remember { MutableInteractionSource() }, MenuPress, role = Role.RadioButton) { pick(id) }
                    .semantics { contentDescription = name; selected = id == now }, contentAlignment = Alignment.Center) {
                    GlyphIcon(glyph, if (id == now) th.c.text else th.c.muted, 24.dp)
                }
            }
        }
    }
    MenuItem({ GlyphIcon(d.plain, th.c.text) }, stringResource(R.string.icons_auto)) { pick("") }
}
