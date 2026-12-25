package app.still.music.ui

import app.still.kit.*
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/*
 * The rules and the physics behind the island's gestures: grabbing the tab
 * pill, pulling the player up and down, sliding the mini player to skip.
 * Everything here is plain arithmetic (unit tested in GestureMathTest); the
 * screens only feed it the finger and draw what it says.
 */

/** Which way a drag goes, decided once from its first few dp. */
enum class Axis { Sideways, Upright }

/**
 * The axis of a drag once it has moved past the touch slop; null before.
 * Sideways only when it is clearly more sideways than upright, so a slightly
 * slanted pull still opens the player.
 */
fun decideAxis(dx: Float, dy: Float, slop: Float): Axis? {
    if (dx * dx + dy * dy < slop * slop) return null
    return if (abs(dx) > abs(dy) * 1.15f) Axis.Sideways else Axis.Upright
}

/**
 * Resistance that grows with the distance: one to one at first, then ever
 * heavier, never past [limit]. Its slope at zero is one, so the start of a
 * drag never jumps.
 */
fun resist(raw: Float, limit: Float): Float = if (limit <= 0f) 0f else sign(raw) * limit * (1f - exp(-abs(raw) / limit))

/** The finger's distance that [resist] turns into [shown]: catching a slide that is still springing back. */
fun unresist(shown: Float, limit: Float): Float {
    if (limit <= 0f) return 0f
    val k = (abs(shown) / limit).coerceAtMost(0.999f)
    return -sign(shown) * limit * ln(1f - k)
}

/** How fast [resist]'s output moves for a finger moving at [velocity] at [raw]. */
fun resistVelocity(raw: Float, velocity: Float, limit: Float): Float = if (limit <= 0f) 0f else velocity * exp(-abs(raw) / limit)

/**
 * A critically damped spring that never passes its target: when the finger
 * hands over more speed than the spring would carry ([omega] times the
 * distance), the spring is stiffened to exactly that speed, so the motion
 * keeps the finger's speed and eases in without a bounce.
 */
fun calmSpring(distance: Float, velocity: Float, omega: Float, maxOmega: Float = 90f): SpringSpec<Float> {
    val d = abs(distance)
    val toward = velocity * sign(distance)
    val w = if (d > 1e-3f && toward > omega * d) min(toward / d, maxOmega) else omega
    return spring(dampingRatio = 1f, stiffness = w * w)
}

/* ------------------------------------------------------------- the player */

/**
 * Pulling past this share of the travel from where the player was opens or closes it: the full player is one of
 * Still's sheets, so it goes at 35 % (tokens.json sheetCloseFraction) or on a flick ([PLAYER_FLING_DP]), like
 * every sheet (still-ecosystem DESIGN.md, Back (Android)).
 */
const val PlayerCommit = StillTokens.sheetCloseFraction

/** Past this share of a sheet's height a let go closes it (the kit's sheet, tokens.json sheetCloseFraction). */
const val SHEET_CLOSE_AT = app.still.kit.StillTokens.sheetCloseFraction

/** A downward flick this fast (dp/s) closes a sheet from anywhere (tokens.json sheetCloseVelocity). */
const val SHEET_FLING_DP = app.still.kit.StillTokens.sheetCloseVelocity

/** A flick this fast (dp/s) opens or closes the player from anywhere (tokens.json sheetCloseVelocity, as [SHEET_FLING_DP]). */
const val PLAYER_FLING_DP = StillTokens.sheetCloseVelocity

/**
 * Where the player goes when the finger lets go. [e]: 0 mini player, 1 full;
 * [velocity]: in travels per second, positive opening; [flick]: the speed
 * (same units) at which the direction of the flick decides.
 */
fun expandTarget(e: Float, velocity: Float, startedOpen: Boolean, flick: Float): Float {
    if (abs(velocity) >= flick) return if (velocity > 0f) 1f else 0f
    return if (startedOpen) (if (e < 1f - PlayerCommit) 0f else 1f) else (if (e > PlayerCommit) 1f else 0f)
}

/** Whether the finger alone (where it is now) would change the player's state: the threshold the haptics mark. */
fun expandArmed(e: Float, startedOpen: Boolean): Boolean = if (startedOpen) e < 1f - PlayerCommit else e > PlayerCommit

/**
 * [expandArmed] with the cover deck's margin: once armed, the finger must come back [margin] (in travels, 8 dp)
 * under the mark to disarm, so a finger resting on it does not flutter.
 */
fun expandArmedStep(e: Float, startedOpen: Boolean, armed: Boolean, margin: Float): Boolean =
    if (!armed) expandArmed(e, startedOpen)
    else if (startedOpen) e < 1f - PlayerCommit + margin else e > PlayerCommit - margin

/**
 * The player's glide after the finger lets go (or after a tap): a critically
 * damped spring carrying a second one. The goal springs towards the target
 * (stiffened so it never passes it, see [calmSpring]); the player follows
 * the goal with a spring on their difference in speed. It starts with the
 * finger's own speed and no sudden push (from rest it eases in rather than
 * jumping to full acceleration), carries a flick, and comes to rest on an
 * exponential tail: no hard stop, no bounce. Values in travels (0..1),
 * speeds in travels per second.
 */
class Glide(start: Float, velocity: Float, val target: Float, omega: Float = GoalOmega, private val follow: Float = FollowOmega, private val bounds: ClosedFloatingPointRange<Float> = 0f..1f) {
    var value = start; private set
    var velocity = velocity; private set
    private var goal = start
    private var goalVelocity = velocity
    private val omega: Float
    /** Close enough to call it there (for the haptic as it lands). */
    val arrived get() = abs(value - target) < 0.004f
    var done = false; private set

    init {
        val d = abs(target - start)
        val toward = velocity * sign(target - start)
        this.omega = if (d > 1e-4f && toward > omega * d) min(toward / d, 150f) else omega
    }

    /** Moves the glide on by [dt] seconds; true once it is at rest on the target. */
    fun step(dt: Float): Boolean {
        if (done) return true
        var left = dt.coerceIn(0f, 0.05f)
        while (left > 0f) {
            val h = min(left, 0.0005f)
            left -= h
            val ga = -omega * omega * (goal - target) - 2f * omega * goalVelocity
            goalVelocity += ga * h
            goal += goalVelocity * h
            val a = -follow * follow * (value - goal) - 2f * follow * (velocity - goalVelocity)
            velocity += a * h
            value += velocity * h
        }
        // A flick near the end may carry the follower a hair past the target: the player stays within its two places.
        value = value.coerceIn(bounds.start, bounds.endInclusive)
        if (abs(value - target) < 0.0005f && abs(velocity) < 0.02f) { value = target; velocity = 0f; done = true }
        return done
    }

    companion object {
        /** The goal's spring: about 0.45 s response (stiffness about 200), damping ratio 1. Softer than Still's drop spring on purpose: the player travels the whole screen. */
        const val GoalOmega = 14f
        /** How closely the player follows the goal: Still's room spring. */
        val FollowOmega = StillTokens.roomSpring.omega
    }
}

/* ------------------------------------------------------------ skip swipes */

/** Past this share of the lane the mini player's slide skips. */
const val SkipCommit = 0.28f

/**
 * What a sideways release on the mini player does: +1 the next song, -1 the
 * one before, 0 back in place. [raw]: how far the finger went (negative to
 * the left, which brings the next song); [velocity]: its speed; [page]: the
 * lane's width; [flick] and [minFlick]: a flick's speed and the least
 * distance it must already have gone, both in px.
 */
fun skipDecision(raw: Float, velocity: Float, page: Float, hasNext: Boolean, hasPrevious: Boolean, flick: Float, minFlick: Float): Int =
    deckDecision(raw, velocity, deckArmed(0, raw, page * SkipCommit, 0f, hasNext, hasPrevious), flick, minFlick, hasNext, hasPrevious)

/**
 * Which way a cover deck is armed after the finger's travel [raw] (negative to
 * the left, which brings the next song): +1 the next song, -1 the one before, 0
 * none. It arms at [commit] toward a side that has a song, and once armed it
 * stays so until the finger comes back [hysteresis] under the mark, the same
 * edge the row swipe has, so a finger resting on the mark never flickers.
 */
fun deckArmed(armed: Int, raw: Float, commit: Float, hysteresis: Float, hasNext: Boolean, hasPrevious: Boolean): Int {
    val s = -sign(raw).toInt()
    if (s == 0 || !(if (s > 0) hasNext else hasPrevious)) return 0
    val a = abs(raw)
    return when {
        a >= commit -> s
        armed == s && a >= commit - hysteresis -> s
        else -> 0
    }
}

/**
 * What letting go of a cover deck does (CoverDeck.kt): +1 the next song, -1
 * the one before, 0 back in place. Only the [armed] state decides, the one the
 * finger has felt: armed, it skips whatever the finger does last; unarmed, it
 * falls back, unless it is a clear flick, [flick] px/s or more the way it was
 * going, once it has gone [minFlick]. There is no third answer.
 */
fun deckDecision(raw: Float, velocity: Float, armed: Int, flick: Float, minFlick: Float, hasNext: Boolean, hasPrevious: Boolean): Int {
    if (armed != 0) return armed
    val s = -sign(raw).toInt()
    val thrown = abs(velocity) >= flick && sign(velocity) == sign(raw) && abs(raw) >= minFlick
    return when {
        !thrown -> 0
        s > 0 && hasNext -> 1
        s < 0 && hasPrevious -> -1
        else -> 0
    }
}

/* ---------------------------------------------------------------- the pill */

/** How far (in tabs) the grabbed pill may be pulled past the first or last tab. */
const val PillOverreach = 0.09f

/** The grabbed pill's place in tabs, with rubber banding past the ends. */
fun pillPlace(raw: Float, last: Int): Float = when {
    raw < 0f -> resist(raw, PillOverreach)
    raw > last -> last + resist(raw - last, PillOverreach)
    else -> raw
}

/**
 * Where [x] (px from the island's left edge, as touch reports it) is in tabs,
 * 0 at the first tab's centre. The tabs sit [inset] in from both ends; right
 * to left the first tab is on the right, so the count runs from there.
 */
fun pillTabsAt(x: Float, width: Float, inset: Float, tabs: Int, rtl: Boolean): Float {
    val cell = (width - 2f * inset) / tabs
    val fromStart = if (rtl) width - x else x
    return (fromStart - inset) / cell - 0.5f
}

/** A finger's speed along the island (px per second) in tabs per second: right to left, moving left goes forward. */
fun pillTabsVelocity(vx: Float, cell: Float, rtl: Boolean): Float = (if (rtl) -vx else vx) / cell

/**
 * The lens's distance from the finger when it is taken, in tabs. Taken on
 * the lens itself (the finger within its tab), the lens keeps that distance:
 * it moves with the finger one to one from the very first frame and never
 * jumps on the touch. Taken on another tab, null: it glides over to the finger.
 */
fun pillGrabReach(from: Float, finger: Float): Float? = (from - finger).takeIf { abs(it) <= 0.5f }

/** The tab a released pill settles on: the nearest one, looking a little ahead along the finger's speed (tabs per second). */
fun pillTarget(at: Float, velocity: Float, last: Int): Int = (at + velocity * 0.05f).roundToInt().coerceIn(0, last)

/* --------------------------------------------------------------- haptics */

/** What a gesture says through the hand. */
enum class Touch { Lift, Segment, Arm, Disarm, Confirm }

/**
 * Gesture haptics from Android's own vocabulary. performHapticFeedback keeps
 * to the system's touch feedback setting; Settings, Feel your swipes turns
 * them off here too. Android 14 has the gesture constants; 12 and 13 get the
 * nearest older ones.
 */
object Gestures {
    /** Debug builds log every haptic (StillHaptic), since an emulator cannot vibrate. */
    private val log = app.still.music.BuildConfig.DEBUG

    fun feel(view: View?, touch: Touch) {
        Tactile.play(view, when (touch) {
            Touch.Lift -> Tap.Lift
            Touch.Segment -> Tap.Segment
            Touch.Arm -> Tap.Arm
            Touch.Disarm -> Tap.Disarm
            Touch.Confirm -> Tap.Confirm
        })
    }
}
