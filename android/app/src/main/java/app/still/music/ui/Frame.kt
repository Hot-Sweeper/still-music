package app.still.music.ui

import app.still.kit.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.VectorConverter

/*
 * The window as the layout sees it. Nothing here asks which way the phone is held: a phone on its side, a
 * tablet, a foldable and a split screen are all just a window of some size with some sides to keep clear, so
 * each gets the layout its shape asks for. A phone held upright (narrower than [Frame.MEASURE]) gets exactly
 * the layout it always had: every value below falls back to the portrait one there.
 */

/**
 * The window's size and the room its sides need: the camera's cutout and a navigation bar on the side
 * (three buttons on a phone held sideways), from [WindowInsets.safeDrawing], left and right.
 */
@Immutable
data class Frame(val width: Dp, val height: Dp, val left: Dp = 0.dp, val right: Dp = 0.dp) {
    /** Wider than tall with room for two columns: a phone on its side, a tablet, a wide split screen. */
    val wide: Boolean get() = width > height && width >= WIDE_MIN

    /**
     * The room kept on each side of a page's words and rows: the larger of the safe sides on both (so a page
     * stays centred whichever side the camera is on), and enough to keep the column to [MEASURE]. 0 upright.
     */
    val side: Dp get() = maxOf(maxOf(left, right), (width - MEASURE) / 2)

    /** A sheet's width: the window's, up to [SHEET] (centred), never into the safe sides. */
    val sheet: Dp get() = minOf(width - maxOf(left, right) * 2, SHEET)

    /** Where the bottom chrome goes for this window (see [ChromePlace]). */
    fun chrome(bar: Boolean, tabs: Int, orb: Boolean, player: Boolean, base: app.still.music.PackLayout = app.still.music.PackLayout.Still): ChromePlace {
        val edge = maxOf(Chrome.islandSide, maxOf(left, right) + 8.dp)
        if (!wide && (base.base || base.miniBar || base.tabsTop)) {
            // Base's tabs are edge to edge, Still's float with their sides; the mini player is a bar edge to edge or
            // Still's pill (a pack's or your choice). Base and its bar: the bar flush on the tabs, as Base always was.
            val below = bar && !base.tabsTop
            val w = minOf(width - edge * 2, STACKED_MAX)
            val l = (width - w) / 2
            val (barL, barR) = if (base.base) 0.dp to width else l to l + w
            val (miniL, miniR) = if (base.miniBar) 0.dp to width else l to l + w
            val gap = if (below && !(base.base && base.miniBar)) Chrome.miniGap else 0.dp
            val lift = if (below) Chrome.island + gap else 0.dp
            return ChromePlace(miniL, miniR, barL, barR, false, lift + (if (player) Chrome.mini else 0.dp), lift)
        }
        if (!wide) {
            // Stacked, as on a phone held upright: the pill over the bar, both as wide as the window less its sides,
            // never wider than a pill can be read (a tablet held upright).
            val w = minOf(width - edge * 2, STACKED_MAX)
            val l = (width - w) / 2
            return ChromePlace(l, l + w, l, l + w, false, Chrome.height(bar, player), if (bar) Chrome.island + Chrome.miniGap else 0.dp)
        }
        // Side by side: the pill on the left, the bar on the right, one row, centred, so the pages keep their height.
        val row = minOf(width - edge * 2, ROW_MAX)
        val rowL = (width - row) / 2
        val barW = Chrome.islandInset * 2 + TAB_W * tabs + if (orb) Chrome.miniGap + Chrome.island else 0.dp
        val tall = maxOf(if (bar) Chrome.island else 0.dp, if (player) Chrome.mini else 0.dp)
        val lift = if (bar) (Chrome.island - Chrome.mini) / 2 else 0.dp
        return when {
            bar && player -> ChromePlace(rowL, rowL + row - barW - Chrome.miniGap, rowL + row - barW, rowL + row, true, tall, lift)
            bar -> ChromePlace(rowL, rowL + row, (width - barW) / 2, (width + barW) / 2, true, tall, lift)
            else -> {
                val w = minOf(row, MINI_ALONE)
                ChromePlace((width - w) / 2, (width + w) / 2, rowL, rowL + row, true, tall, lift)
            }
        }
    }

    companion object {
        /** From this width a window wider than tall lays out in columns. */
        val WIDE_MIN = 600.dp
        /** A page's column at most: rows, words and settings never run wider (a tablet, a phone on its side). */
        val MEASURE = 760.dp
        /** A sheet at most. */
        val SHEET = 560.dp
        /** The stacked pill and bar at most (a tablet held upright). */
        val STACKED_MAX = 520.dp
        /** The row of pill and bar at most, side by side. */
        val ROW_MAX = 720.dp
        /** The pill on its own (no bar) at most, side by side. */
        val MINI_ALONE = 480.dp
        /** A tab's cell in a bar beside the pill. */
        val TAB_W = 88.dp
    }
}

/**
 * Where the bottom chrome sits, in dp from the window's left edge: the mini player's pill and the bar (the
 * island, with two tabs the round search button too), [beside] each other or stacked, [height] what they stand
 * above [islandBottom] together, and [miniLift] how far the pill's bottom is above it.
 */
@Immutable
data class ChromePlace(val miniLeft: Dp, val miniRight: Dp, val barLeft: Dp, val barRight: Dp, val beside: Boolean, val height: Dp, val miniLift: Dp)

val LocalFrame = compositionLocalOf { Frame(412.dp, 915.dp) }

/** The window's frame for a root [width] by [height]: the sides from the cutout and the bars, or [TestInsets] in tests. */
@Composable
fun frameOf(width: Dp, height: Dp): Frame {
    val d = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val l = TestInsets.left ?: with(d) { safe.getLeft(d, LayoutDirection.Ltr).toDp() }
    val r = TestInsets.right ?: with(d) { safe.getRight(d, LayoutDirection.Ltr).toDp() }
    return Frame(width, height, l, r)
}

/** The bottom chrome's place for this window and the app's layout now. */
@Composable
fun chromePlace(ui: Ui, player: Boolean = ui.deck.currentId != null): ChromePlace =
    LocalFrame.current.chrome(barShown(ui), ui.pages.size, ui.layout == app.still.music.NavLayout.TwoTabs, player, baseLayout())

/** The tabs are on screen: always in Base, else in every layout but Swipe (PackLayout.bar). */
@Composable
fun barShown(ui: Ui): Boolean = baseLayout().bar(ui.layout)

/**
 * Where the chrome sits as a pack or you chose it (Base, tabs on top, the mini player as a bar, the player as a sheet)
 * while the window is upright; a wide window keeps Still's own row of pill and tabs. Which tabs there are and the
 * rest of the layout hold for every window ([LocalPackLayout]).
 */
@Composable
fun baseLayout(): app.still.music.PackLayout {
    val l = LocalPackLayout.current
    return if (!LocalFrame.current.wide) l else l.copy(base = false, tabsTop = false, playerSheet = false, miniBar = false)
}

/**
 * [target], gliding on the drop spring when it changes in the same window (the pill coming or going), at once
 * when the window itself changed ([window]): a turned phone lays out anew, it never animates into it.
 */
@Composable
fun glideDp(target: Dp, window: Any): Dp {
    val a = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(target, Dp.VectorConverter) }
    var seen by androidx.compose.runtime.remember { mutableStateOf(window) }
    androidx.compose.runtime.LaunchedEffect(target, window) {
        if (window != seen) { seen = window; a.snapTo(target) }
        else a.animateTo(target, androidx.compose.animation.core.spring(1f, StillTokens.dropSpring.stiffness))
    }
    return if (window != seen) target else a.value
}
