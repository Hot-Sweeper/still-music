package app.still.music.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import app.still.music.R
import app.still.kit.*

/**
 * Settings, Navigation: the three ways to get around, each shown as itself (a small phone with
 * its bar, or its dots), the chosen one forward with a ring, the others stepping back. One line under them
 * says what the chosen one does. A tap changes it at once.
 */
@Composable
fun NavPicker(chosen: app.still.music.NavLayout, own: Boolean = true, onPick: (app.still.music.NavLayout) -> Unit) {
    val t = LocalStill.current
    val view = androidx.compose.ui.platform.LocalView.current
    val options = listOf(
        app.still.music.NavLayout.Swipe to R.string.nav_swipe,
        app.still.music.NavLayout.TwoTabs to R.string.nav_two,
        app.still.music.NavLayout.ThreeTabs to R.string.nav_three,
    )
    val note = when (chosen) {
        app.still.music.NavLayout.Swipe -> R.string.nav_swipe_note
        app.still.music.NavLayout.TwoTabs -> R.string.nav_two_note
        app.still.music.NavLayout.ThreeTabs -> R.string.nav_three_note
    }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            options.forEach { (layout, label) ->
                val on = layout == chosen
                val lit by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, tween(220, easing = StillTokens.easeOut), label = "lit")
                val grow by androidx.compose.animation.core.animateFloatAsState(if (on) 1.06f else 1f, tween(320, easing = StillTokens.easeOvershoot), label = "grow")
                val name = stringResource(label)
                Column(
                    Modifier.weight(1f).clip(rounded(14.dp))
                        .semantics { contentDescription = name; selected = on; role = Role.RadioButton }
                        .clickable(tap = Tap.None) { if (!on || !own) { Tactile.play(view, Tap.Segment); onPick(layout) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Canvas(Modifier.size(width = 50.dp, height = 88.dp).graphicsLayer { scaleX = grow; scaleY = grow; alpha = 0.5f + 0.5f * lit }) {
                        drawNavSketch(layout, t, lit)
                    }
                    Spacer(Modifier.height(8.dp))
                    BasicText(name, color = { t.quiet.mix(t.c.text, lit) },
                        style = ThemeType.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = androidx.compose.ui.text.font.FontWeight(if (on) 620 else 520)))
                }
            }
        }
        BasicText(stringResource(note), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
            style = ThemeType.small.copy(color = t.quiet, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/** A small phone showing a layout: the screen's edge, its search pill, its mini player and its bar (or two dots). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNavSketch(layout: app.still.music.NavLayout, t: StillTheme, lit: Float) {
    val u = size.width / 50f
    val edge = Stroke(1.5f * u)
    val line = t.c.text.copy(alpha = 0.28f).mix(t.c.text, lit)
    val soft = t.c.text.copy(alpha = 0.12f + 0.08f * lit)
    val r = androidx.compose.ui.geometry.CornerRadius(9f * u)
    // The phone, its ring the chosen one's.
    drawRoundRect(line, Offset(edge.width / 2f, edge.width / 2f), androidx.compose.ui.geometry.Size(size.width - edge.width, size.height - edge.width), r, style = edge)
    val side = 6f * u
    val w = size.width - 2 * side
    fun pill(y: Float, h: Float, x: Float = side, width: Float = w, color: Color = soft) =
        drawRoundRect(color, Offset(x, y), androidx.compose.ui.geometry.Size(width, h), androidx.compose.ui.geometry.CornerRadius(h / 2f))
    // Content: a title and a few rows.
    pill(9f * u, 3f * u, width = 18f * u, color = line.copy(alpha = line.alpha * 0.8f))
    if (layout != app.still.music.NavLayout.ThreeTabs) pill(15f * u, 6f * u)
    for (i in 0 until 3) pill((26f + i * 7f) * u, 3f * u, width = (if (i % 2 == 0) 30f else 24f) * u)
    val bottom = size.height - 6f * u
    when (layout) {
        app.still.music.NavLayout.Swipe -> {
            pill(bottom - 8f * u, 8f * u)
            // The two dots above the mini player.
            drawCircle(line, 1.4f * u, Offset(size.width / 2f - 2.6f * u, bottom - 12.5f * u))
            drawCircle(soft, 1.4f * u, Offset(size.width / 2f + 2.6f * u, bottom - 12.5f * u))
        }
        app.still.music.NavLayout.TwoTabs -> {
            val bar = 9f * u
            pill(bottom - bar, bar, width = w - bar - 2f * u)
            drawCircle(soft, bar / 2f, Offset(side + w - bar / 2f, bottom - bar / 2f))
            pill(bottom - bar - 9.5f * u, 7.5f * u)
        }
        app.still.music.NavLayout.ThreeTabs -> {
            val bar = 9f * u
            pill(bottom - bar, bar)
            pill(bottom - bar - 9.5f * u, 7.5f * u)
        }
    }
}
