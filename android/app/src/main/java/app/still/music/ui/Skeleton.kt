package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Skeletons: while something loads, its place holds the final layout's
 * exact shapes (cover squares, round faces, text lines of realistic widths)
 * in a quiet grey, the text colour at 7 %. One soft light band sweeps across
 * the whole screen every 1.6 s; every skeleton reads the same clock and its
 * own place on screen, so the band runs through all of them as one, and it
 * leaves the screen before it comes back, so the loop has no seam. With less
 * motion asked for, the grey stays still. The real content then crossfades
 * in over it at the same size, so nothing moves.
 */

private const val SweepMs = 1600L

/** Where the band is, 0..1 of its way across, shared by every skeleton; null when motion is reduced. */
@Composable
private fun sweep(): State<Float>? {
    if (reducedMotion()) return null
    return produceState(0f) { while (true) withFrameMillis { value = (it % SweepMs) / SweepMs.toFloat() } }
}

/** Paints this element as a skeleton of the given shape. */
@Composable
fun Modifier.skeleton(shape: Shape = RoundedCornerShape(4.dp)): Modifier {
    val th = LocalStill.current
    val phase = sweep()
    val screen = LocalWindowInfo.current.containerSize.width.toFloat().coerceAtLeast(1f)
    val at = remember { FloatArray(1) }
    val base = th.c.text.copy(alpha = 0.07f)
    val light = th.c.text.copy(alpha = 0.075f)
    return this
        .onGloballyPositioned { at[0] = it.positionInRoot().x }
        .drawWithCache {
            val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            val band = screen * 0.55f
            onDrawBehind {
                drawPath(path, base)
                val p = phase?.value ?: return@onDrawBehind
                // The band's centre on screen, travelling from off the left edge to off the right.
                val centre = -band / 2f + p * (screen + band) - at[0]
                clipPath(path) {
                    drawRect(Brush.horizontalGradient(
                        0f to light.copy(alpha = 0f), 0.5f to light, 1f to light.copy(alpha = 0f),
                        startX = centre - band / 2f, endX = centre + band / 2f,
                    ))
                }
            }
        }
}

/** A text line's skeleton: exactly as tall as one line of that style, a bar about the height of its letters, as wide as asked. */
@Composable
fun SkeletonLine(width: Dp, style: TextStyle, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(1)
    val d = LocalDensity.current
    val lineH = remember(style, d) { with(d) { measurer.measure("Ag", style, maxLines = 1).size.height.toDp() } }
    val barH = with(d) { style.fontSize.toDp() } * 0.62f
    Box(modifier.then(if (width != Dp.Unspecified) Modifier.width(width) else Modifier).height(lineH), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(barH).skeleton(RoundedCornerShape(barH / 2)))
    }
}

/** Widths that look like real titles and names, picked by position so a list of skeletons is not a stack of equal bars. */
private val titleWidths = listOf(148, 112, 176, 96, 132, 160, 120)
private val subWidths = listOf(104, 140, 84, 118, 92, 128, 110)

/** A song row's skeleton (SongRow: 64 dp, 48 dp cover, title and artist, the options button's room). */
@Composable
fun SongRowSkeleton(i: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).skeleton(rounded(Corners.ROW)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SkeletonLine(titleWidths[i % titleWidths.size].dp, ThemeType.body.copy(fontSize = 15.5.sp))
            SkeletonLine(subWidths[i % subWidths.size].dp, ThemeType.small.copy(fontSize = 13.sp))
        }
        Spacer(Modifier.width(48.dp))
    }
}

/** A shelf's skeleton (Shelf and ShelfCard: 148 dp squares 14 dp apart, two lines under each). */
@Composable
fun ShelfSkeleton(count: Int = 4, width: Dp = 148.dp, radius: Dp = 8.dp) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(count) { i ->
            Column(Modifier.width(width).padding(bottom = 4.dp)) {
                Box(Modifier.size(width).skeleton(rounded(radius)))
                Spacer(Modifier.height(ShelfSpacing.caption))
                SkeletonLine((width.value * (0.42f + 0.12f * (i % 3))).dp, ThemeType.body.copy(fontSize = 14.sp))
                Spacer(Modifier.height(ShelfSpacing.credit))
                SkeletonLine((width.value * 0.46f).dp, ThemeType.small.copy(fontSize = 12.5.sp))
            }
        }
    }
}

/** The lyrics panel's skeleton: big lines like the words to come. */
@Composable
fun LyricsSkeleton() {
    val widths = listOf(0.82f, 0.64f, 0.9f, 0.55f, 0.74f, 0.6f, 0.86f)
    Column(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 24.dp, vertical = 16.dp)) {
        widths.forEach { w ->
            Box(Modifier.fillMaxWidth(w).padding(vertical = 7.dp)) {
                SkeletonLine(Dp.Unspecified, ThemeType.heading.copy(fontSize = 22.sp, lineHeight = 29.sp), Modifier.fillMaxWidth())
            }
        }
    }
}
