// The looks Still brings along (ui/packs/themes): packs in the app itself, so putting one on asks
// nothing of the network. A tile each on the Packs page, drawn from the pack's own colours for the
// theme on screen, its name in its own font; one at a time, like the theme picker (still-ui.js, looksGroup).
package app.still.kit

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.still.kit.packs.AddResult
import app.still.kit.packs.Json
import app.still.kit.packs.Look
import app.still.kit.packs.Market
import app.still.kit.packs.PackText
import app.still.kit.packs.obj
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun isLook(id: String) = id.startsWith(Look.THEME_ID)

/** Where they lie: index.json and a <name>.stillpack each (ui/build-tokens.mjs makes them). Null: not there. */
internal fun interface LookFiles { fun read(name: String): ByteArray? }
private class LookAssets(private val context: Context) : LookFiles {
    override fun read(name: String) = runCatching { context.assets.open("still-themes/$name").use { it.readBytes() } }.getOrNull()
}

/** One tile. [id] null: Still's own look, which takes any other off. */
internal class BundledLook(val id: String?, val file: String, val name: String, val line: String, val version: String, val look: StillLook, val word: LookWord?) {
    /** Its pack comes once at a time: pressed, another one, and this one again, the first would take the file away from the second. */
    val coming = Mutex()
}

/** A name drawn in its pack's title font: y grows down, the line it stands on is 0, [x] and [w] are where its ink begins and how wide it is at [em]. */
internal class LookWord(val path: Path, val x: Float, val w: Float, val em: Float) {
    /** How much it is scaled to stand [size] px tall in [room] px, and where its zero is then. */
    fun place(size: Float, room: Float, rtl: Boolean): Pair<Float, Float> {
        val s = minOf(size / em, room / w)
        return s to (if (rtl) room - (x + w) * s else -x * s)
    }
    companion object {
        fun of(v: Any?): LookWord? = runCatching {
            val m = v as Map<*, *>
            val (x, _, w, _) = (m["box"] as List<*>).map { (it as Number).toFloat() }
            LookWord(PathParser().parsePathString(m["d"] as String).toPath(), x, w, (m["em"] as Number).toFloat()).takeIf { w > 0f && it.em > 0f }
        }.getOrNull()
    }
}

/** The app's bundled looks: read off the main thread, one worn at a time. */
@Stable
internal class BundledLooks(private val packs: PacksState, private val files: LookFiles) {
    constructor(packs: PacksState, context: Context) : this(packs, LookAssets(context))

    /** Still first, then theirs in the order of the index; empty when this app brings none, null until that is known. */
    var list by mutableStateOf<List<BundledLook>?>(null); private set

    private class Wish(val id: String?)
    /** Pressed and on its way: the ring is there already. */
    private var wanted by mutableStateOf<Wish?>(null)
    private var turn = 0
    private var reading: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    fun dispose() = scope.cancel()

    /** The look in use, or about to be; null is Still's own. */
    fun chosen(): String? = wanted.let { if (it != null) it.id else packs.engine.firstOn(::isLook) }

    /** It has a tile here. True until that is known, so no card comes and goes; one from a newer app has none, and gets its card. */
    fun has(id: String): Boolean = isLook(id) && list.let { l -> l == null || l.any { it.id == id } }

    /** Reads what the tiles show, once. The Packs row does it too, so they stand there when the page opens. */
    fun load() {
        if (reading == null) reading = scope.launch { list = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(emptyList()) } }
    }
    private fun read(): List<BundledLook> {
        val index = files.read("index.json")?.let { Json.parse(String(it, Charsets.UTF_8)) } as? List<*> ?: return emptyList()
        // One that cannot be read is left out, the others stay.
        val looks = index.mapNotNull { runCatching { one(it.obj()) }.getOrNull() }
        return if (looks.isEmpty()) looks else listOf(BundledLook(null, "", "Still", "", "", StillLook.Still, null)) + looks
    }
    private fun one(entry: Map<String, Any?>): BundledLook {
        val pack = entry["pack"].obj()
        val id = pack["id"] as String
        require(isLook(id))
        return BundledLook(id, entry["file"] as String, pack["name"] as String, PackText.of(pack["description"], packs.engine.lang), pack["version"] as String, StillLook.of(packs.engine.lookOf(pack)), LookWord.of(entry["word"]))
    }

    /**
     * Puts [look] on in the place of the one before ([StillPacks.wearOne][app.still.kit.packs.StillPacks.wearOne]); one not here yet, or here in an
     * older version, is read and checked off the main thread first. Pressed again meanwhile, the last press counts.
     * [before] runs just before the page changes, [onFail] with the reason when it cannot be put on.
     */
    fun wear(look: BundledLook, before: () -> Unit = {}, onFail: (String?) -> Unit = {}) {
        val mine = ++turn
        wanted = Wish(look.id)
        scope.launch {
            val r = if (newer(look)) put(look, before) { mine == turn } else { before(); AddResult(true) }
            if (mine != turn) return@launch // another one was pressed while this one came: that one stays
            val ok = r.ok && try { packs.engine.wearOne(look.id, ::isLook); true } catch (_: IOException) { false }
            wanted = null
            if (!ok) onFail(r.reason)
        }
    }

    /** Reads one, checks it and adds it, unless [still] says by then that nobody wants it any more. */
    private suspend fun put(look: BundledLook, before: () -> Unit = {}, still: () -> Boolean): AddResult = look.coming.withLock {
        if (!still()) return AddResult(false)
        val ready = withContext(Dispatchers.IO) { runCatching { files.read("${look.file}.stillpack")?.let(packs.engine::prepare) }.getOrNull() } ?: return AddResult(false)
        if (ready.id != look.id || !still()) { packs.engine.discard(ready); return AddResult(false, ready.reason) }
        before()
        // A full phone cannot write it down: said as any other refusal.
        try { packs.engine.add(ready, "still") } catch (_: IOException) { AddResult(false) }
    }

    /**
     * The app came with a newer version of the one that is on: it takes its place without a word, with the person's own
     * choices. Not when it was taken off, or taken away, while the newer one was read.
     */
    fun freshen() {
        val look = worn() ?: return
        val was = turn
        if (wanted == null && newer(look)) scope.launch { put(look) { turn == was && worn() == look && newer(look) } }
    }
    private fun worn() = packs.engine.firstOn(::isLook)?.let { id -> list?.firstOrNull { it.id == id } }
    /** Not here yet, or here in an older version. */
    private fun newer(look: BundledLook) = look.id != null && packs.engine.row(look.id).let { it == null || Market.compareVersions(look.version, it.version) > 0 }
}

/** Two tiles beside each other at least, more as they fit (still-ui.css: minmax(132px, 1fr), 14 apart). */
internal fun lookColumns(room: Dp): Int = maxOf(2, ((room + LookGap) / (132.dp + LookGap)).toInt())
private val LookGap = 14.dp

/** Where [PagePlace] knows the group by, so the tiles stay under the finger while a new look draws the page anew. */
private const val LOOKS_PLACE = "looks"

/** "From Still": one tile per look, Still's own first. Nothing while there is none to show. */
@Composable
internal fun LooksGroup(packs: PacksState, toasts: StillToasts, place: PagePlace) {
    packs.version
    val looks = packs.looks.list
    if (looks.isNullOrEmpty()) return
    val th = LocalStill.current
    val view = LocalView.current
    val res = LocalContext.current.resources
    val chosen = packs.looks.chosen()
    val intoView = remember { BringIntoViewRequester() }
    StaysPut(packs, place, LOOKS_PLACE, intoView)
    Column(Modifier.fillMaxWidth().onPlaced { place.cards[LOOKS_PLACE] = it }.bringIntoViewRequester(intoView).padding(horizontal = 16.dp).padding(top = 20.dp)) {
        SectionTitle(stringResource(R.string.still_looks))
        BasicText(stringResource(R.string.still_looks_line), Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp).offset(y = (-4).dp), style = th.type.small.copy(color = th.c.muted))
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            val columns = lookColumns(maxWidth)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(LookGap)) {
                for (row in looks.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(LookGap)) {
                    for (look in row) key(look.id.orEmpty()) {
                        LookTile(look, look.id == chosen, Modifier.weight(1f)) {
                            if (look.id != chosen) {
                                Tactile.play(view, Tap.Segment)
                                packs.looks.wear(look, { place.hold(LOOKS_PLACE) }) { why ->
                                    Tactile.play(view, Tap.Reject)
                                    toasts.error(listOfNotNull(res.getString(R.string.still_looks_failed, look.name), why).joinToString(". "))
                                }
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** A small window in the look's own colours: its name and one row of a list. The chosen one's ring stands 3 dp off it, round like it. */
@Composable
private fun LookTile(look: BundledLook, on: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val th = LocalStill.current
    val m = th.motion
    val c = if (!th.dark) look.look.light else if (th.name == "oled") look.look.oled else look.look.dark
    val r = look.look.shape.radius
    val reduced = reducedMotion()
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ring by animateFloatAsState(if (on) 1f else 0f, tween(if (reduced) 0 else m.pressOutMs, easing = m.easeOut), label = "ring")
    val corner = th.corner(14.dp)
    val shape = rounded(14.dp)
    val line = if (look.id == null) stringResource(R.string.still_looks_own) else look.line
    val said = listOf(look.name, line).filter { it.isNotBlank() }.joinToString(". ")
    // The name grows with the phone's letters; the tile with the name.
    val word = with(LocalDensity.current) { 19.sp.toDp() }
    Box(
        modifier
            .pressable(source, th.shape.rowPressScale)
            .drawBehind {
                fun around(gap: Dp, width: Dp, color: Color, alpha: Float) {
                    val out = (gap + width / 2).toPx()
                    drawRoundRect(color, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(corner.toPx() + out), Stroke(width.toPx()), alpha)
                }
                // The keyboard's is the thicker one and in the accent, also round the chosen tile.
                if (focused) around(2.5.dp, StillPress.ringWidth, th.c.accent, StillPress.RING)
                else if (ring > 0f) scale(if (reduced) 1f else lerp(0.97f, 1f, ring)) { around(3.dp, 1.5.dp, th.c.text, ring) }
            }
            .clip(shape)
            .semantics { contentDescription = said; selected = on }
            .clickable(source, null, role = Role.RadioButton, tap = Tap.None, onClick = onPick),
    ) {
        Column(
            Modifier.fillMaxWidth().height(73.dp + word).background(c.canvas).border(1.dp, c.text.copy(alpha = 0.15f), shape).padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp).clearAndSetSemantics { },
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            LookName(look, word, c.text, Modifier.fillMaxWidth().padding(horizontal = 6.dp).height(word))
            Row(
                Modifier.fillMaxWidth().clip(round(9.dp * r)).background(c.soulFill).border(1.dp, c.soulEdge, round(9.dp * r)).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(20.dp).clip(round(5.dp * r)).background(c.accent))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth(0.62f).height(3.dp).clip(round(2.dp * r)).background(c.text))
                    Box(Modifier.fillMaxWidth(0.38f).height(3.dp).clip(round(2.dp * r)).background(c.muted))
                }
            }
        }
    }
}
/** Corners as the tile's own look has them, not the one on the page. */
private fun round(at: Dp) = RoundedCornerShape(at)

/** The name in its own font where the pack brings one, else in Inter: the same size, on the same line. */
@Composable
private fun LookName(look: BundledLook, size: Dp, color: Color, modifier: Modifier) {
    val word = look.word
    if (word == null) {
        val px = with(LocalDensity.current) { size.toSp() }
        BasicText(look.name, modifier.wrapContentHeight(unbounded = true), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Inter, fontWeight = FontWeight(650), fontSize = px, lineHeight = px, letterSpacing = (-0.01).em, color = color))
        return
    }
    Canvas(modifier) {
        val (s, x) = word.place(this.size.height, this.size.width, layoutDirection == LayoutDirection.Rtl)
        // Where Inter's line stands in a line as tall as its letters are.
        withTransform({ translate(x, this@Canvas.size.height * 0.8636f); scale(s, s, Offset.Zero) }) { drawPath(word.path, color) }
    }
}
