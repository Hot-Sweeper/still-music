package app.still.music.ui

import app.still.kit.*
import android.view.View
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import app.still.music.Deck
import app.still.music.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/*
 * Skipping by sliding the cover, in Now Playing and in the mini player's
 * pill: one model, two looks.
 *
 * Now Playing is a carousel (December 2026: "make the animation worlds
 * better when I swipe the cover art, the peeking"). The playing song's cover
 * sits in the middle; the song before waits just off the left edge, the next
 * one just off the right, each a step away (the cover, a 24 dp gap, and the
 * neighbour at its waiting size), so as the finger moves they peek in: real
 * covers, smaller (0.86) and dimmed (a 45 % scrim), growing and brightening
 * as they come to the middle while the one leaving shrinks and dims the same
 * way. The gap stays constant through a slide, wider when the cover rests
 * smaller so a neighbour clears the edge. Each cover follows the finger one to one. With no song that
 * way it gives like a rubber band (at most 14 % of a step) and always comes
 * back. Picked up, the middle cover lifts (Still's lift, a deeper soft shadow),
 * which it gives back as it leaves.
 *
 * The mark is felt and seen, as on a row swipe: crossing it ticks (armed)
 * and the incoming cover's scrim lifts; coming back under it ticks lighter
 * and undoes it. Letting go goes by the armed state (or a clear flick): the
 * music changes at once and the carousel carries on with the finger's speed
 * on a critically damped spring until the neighbour is exactly in the middle,
 * where it simply is the top cover (it already is that picture, at that size).
 * Otherwise it springs back, also with the finger's speed.
 *
 * The pill is a strip (strip): cover and words are one slot that moves with
 * the finger, the next song's slot comes in beside it, as it always did.
 *
 * Every cover is drawn by its own keyed picture, so no picture is ever
 * swapped under the eye: the song that arrives is the very picture that
 * peeked in.
 *
 * Skips come as fast as the finger: a finger taking the carousel while a skip
 * still lands takes it exactly where it is (every value changes in the same
 * call, [DeckValue], never a frame later). In Now Playing the arriving cover
 * becomes the middle one where it is and the one leaving its neighbour, so
 * nothing moves; in the pill the leaving slot flies on ([Flight]). The songs
 * either side are the queue's around the song on top, so a second skip goes
 * on from there even before the player has caught up.
 */

/** The numbers and the pure rules of the deck. Distances in px unless named. */
internal object DeckMath {
    /** Now Playing: past this share of a step letting go skips. */
    const val BIG_COMMIT = 0.30f
    /** Now Playing: a flick (dp/s) skips once the finger has gone this far (dp). */
    const val BIG_FLICK_DP = 650f
    const val BIG_FLICK_MIN_DP = 12f
    /** No song that way: the rubber band gives this share of a step at most. */
    const val WALL = 0.14f
    /** Past a whole step (a song that way): the rubber band beyond it, this share of a step at most. */
    const val OVER = 0.10f
    /** The cover under the finger lifts by Still's lift (scale), and its shadow with it. */
    val LIFT = StillTokens.liftScale - 1f

    /** A neighbour waiting at its side: its size and how much darker it is (a scrim of black). */
    const val SIDE_SCALE = 0.86f
    const val SIDE_DIM = 0.45f
    /** Armed, the incoming cover's scrim lifts by this share. */
    const val ARM_LIGHT = 0.45f
    /** Between a cover and its neighbour (dp): the player's own side margin, so a waiting one sits just off the edge. */
    const val GAP_DP = 24f
    /** The shadow at rest, a share of the lifted one. */
    const val REST_SHADOW = 0.45f

    /** The title slides this far (dp) for a whole step, and is gone by this share of it (the next one comes in from there). */
    const val TITLE_TRAVEL_DP = 96f
    const val TITLE_GONE = 0.55f

    /** From the middle to a neighbour's middle (px), for a cover [cover] px wide: the gap stays [gap] between their edges. */
    fun step(cover: Float, gap: Float): Float = cover * (1f + SIDE_SCALE) / 2f + gap

    /** A small or paused cover leaves more room beside it. Keep the waiting cover's near edge
     * outside that room, scaling the finger and the strip together so they still move one to one. */
    fun travelScale(step: Float, cover: Float, rest: Float, edge: Float): Float =
        maxOf(rest, (edge + cover * rest * SIDE_SCALE / 2f) / step)

    /** How far a neighbour on [dir] (1 the next song, waiting right, brought in by a pull left) has come to the middle (0..1). */
    fun reveal(x: Float, exit: Float, dir: Int): Float = if (exit <= 0f) 0f else (-dir * x / exit).coerceIn(0f, 1f)

    /**
     * The carousel's offset for the finger's travel [raw]: one to one while a song is that way ([can]), with a
     * rubber band past a whole [step]; a rubber band of at most [wall] when there is none.
     */
    fun travel(raw: Float, step: Float, wall: Float, can: Boolean): Float = when {
        !can -> resist(raw, wall)
        abs(raw) <= step -> raw
        else -> sign(raw) * (step + resist(abs(raw) - step, step * OVER))
    }

    /** The finger's travel that [travel] turns into [x] (a carousel caught where it is). */
    fun untravel(x: Float, step: Float, wall: Float, can: Boolean): Float = when {
        !can -> unresist(x, wall)
        abs(x) <= step -> x
        else -> sign(x) * (step + abs(unresist(abs(x) - step, step * OVER)))
    }

    /** How fast [travel] moves for a finger moving at [v] at [raw]. */
    fun travelVelocity(raw: Float, v: Float, step: Float, wall: Float, can: Boolean): Float = when {
        !can -> resistVelocity(raw, v, wall)
        abs(raw) <= step -> v
        else -> resistVelocity(abs(raw) - step, v, step * OVER)
    }

    /** The pill's travel for the finger's: one to one at first, then heavier, never past [limit]. */
    fun travel0(finger: Float, limit: Float): Float = resist(finger, limit)

    /** A title [pos] steps from the middle: its alpha (whole there, gone by [TITLE_GONE]). */
    fun titleAlpha(pos: Float): Float = smooth(1f - abs(pos) / TITLE_GONE)

    fun smooth(v: Float): Float { val c = v.coerceIn(0f, 1f); return c * c * (3f - 2f * c) }
}

/**
 * One deck of covers (Now Playing has one, the mini player another). The
 * state is read in layers only; the gesture feeds [start], [drag], [release].
 */
@Stable
internal class CoverDeck(private val scope: CoroutineScope, private val view: View, val blend: CoverBlend? = null) {
    /** The top cover's offset, px (negative: pulled toward the next song). In Now Playing in the cover's own px at full size ([unit]). */
    val x = DeckValue(0f)
    /** The pill: a lane's width (the next slot is there). Now Playing: one step ([DeckMath.step]), where a neighbour waits. */
    var exit by mutableFloatStateOf(1f)
    /** Screen px per carousel px, including the extra room at the sides when paused. */
    var unit: () -> Float = { 1f }
    /** Set the gesture distances once per touch, in the strip's current units. */
    var onGrab: () -> Unit = {}
    /** Letting go past this finger travel skips (px). */
    var commit = 1f
    /** A flick: this fast (px/s), once the finger has gone [minFlick]. */
    var flick = 1f
    var minFlick = 1f
    /** The cover gives this much at most toward a side with no song (px). */
    var wall = 1f
    /** Armed, the finger must come back this far under the mark to disarm (the row swipe's edge). */
    var hysteresis = RowSwipe.HYSTERESIS_DP * view.resources.displayMetrics.density
    /** The system asks for less motion: the cover stays, a skip crossfades. */
    var reduced = false
    /** What a skip does to the music: +1 the next song, -1 the one before. */
    var onSkip: (Int) -> Unit = {}
    /** The song the skip under way brings in (read in [onSkip]): what the cover showed is what plays. */
    var skipTo: String? = null; private set
    /**
     * What sliding toward a side does (PackGestures): +1 is the side a swipe to the left brings in, -1 the other.
     * "next" and "previous" bring that song in (the songs either side follow it, [around]); any other action (a
     * pack's or your choice) arms like a skip and runs as the finger lets go ([onAction]), and the cover goes back.
     * null: nothing, the cover gives as it does at the end of the queue.
     */
    var sideAction: (Int) -> String? = { if (it > 0) "next" else "previous" }
    var onAction: (String) -> Unit = {}

    /** That side does something other than changing the song. */
    private fun acts(side: Int): Boolean = sideAction(side).let { it != null && it != "next" && it != "previous" }
    /** The song the player plays now (read while drawing, so it is always this frame's). */
    var current: () -> String? = { null }
    /**
     * The songs either side of a song in the queue as the player has it now (before, after): the
     * playing one's neighbours, or a song's a skip or two ahead of the player ([around]).
     */
    var around: (String) -> Pair<String?, String?> = { null to null }
    /** The springs' natural frequency: Still's drop spring in Now Playing, its ring spring in the pill. */
    var omega = StillTokens.dropSpring.omega

    /** Fixed while a slide and its landing are under way: the song before, the playing one, the next. */
    var held by mutableStateOf<Triple<Track?, Track, Track?>?>(null); private set
    /** After a landing: the song on top until the player itself has moved on to it. */
    var shown by mutableStateOf<String?>(null)
    /**
     * Covers still on their way out when the finger took the next one (or, with less motion,
     * fading), oldest first: each flies on by itself, so quick skips one after another never cut one short.
     */
    val flights = mutableStateListOf<Flight>()
    /** The last cover to leave, while it is still on its way. */
    val leaving: Track? get() = flights.lastOrNull()?.track
    /** The top cover's own arrival (its reveal), below 1 only when a landing was taken over by the finger. */
    val arrive = DeckValue(1f)
    /** How armed the deck looks (0..1), toward [armSide]: it springs at the mark, it does not follow the finger. */
    val arm = DeckValue(0f)
    /** The side [arm] shows: +1 the next song's cover, -1 the one before. */
    var armSide by mutableStateOf(0); private set
    /** The cover under the finger, lifted (0..1): larger, its shadow deeper. */
    val lift = DeckValue(0f)
    /** Taken over mid landing: the armed look the arriving cover had, which it lets go of as the middle cover. */
    val topArm = DeckValue(0f)
    /**
     * Now Playing, taken over mid landing (or caught springing back) already past the mark toward [catchSide]: that
     * side arms only a little further on ([catchMark]), so taking a skip on its way never sends it back by itself.
     */
    private var catchSide = 0
    private var catchMark = 0f
    /** The finger's travel when it took the deck: a flick is judged by its own way, not by where the deck was. */
    private var raw0 = 0f
    /** A swipe already brought its own words in. Start a fresh title transition at rest. */
    var titleEpoch by mutableIntStateOf(0); private set
    /** Taken over mid landing: how the arriving cover looked, which the top cover goes on from as [arrive] runs to 1. */
    private val from = Look().also { it.shadow = DeckMath.REST_SHADOW }
    /** On the cover backdrop: the shadow is darker, so it still reads on colour. */
    var dark = false
    /**
     * The mini player's pill: no depth, a strip. Each song is a whole slot (cover and words) a
     * lane's width ([exit]) apart; the finger slides the strip, the next song's slot comes in
     * from its side, and the one landed on simply is the middle one. The rules (the mark, its
     * feel, letting go) are the deck's own.
     */
    var strip = false
    /** How far the top cover (or the strip) gives toward a side that has a song, as a share of [exit]. */
    var reach = 1f

    /** The song a skip under way lands on: the words change to it as the finger lets go. */
    private var landing by mutableStateOf<Track?>(null)
    val arriving: Track? get() = landing
    private var landingDir = 0
    private var job: Job? = null
    private var raw = 0f
    /** Armed toward: +1 the next song, -1 the one before, 0 not armed (see [deckArmed]). */
    var armed = 0; private set
    private var hasNext = false
    private var hasPrevious = false

    /** Under the finger now (between [start] and [release]). */
    var dragging = false; private set

    private fun limit(raw: Float): Float {
        val can = if (raw < 0f) hasNext else hasPrevious
        return if (can) exit * reach else wall
    }

    /** A song is that way (the finger's travel [raw] brings it in). */
    private fun can(raw: Float): Boolean = if (raw < 0f) hasNext else hasPrevious

    /** The offset for the finger's travel: the pill's rubber band, or Now Playing's one to one carousel. */
    private fun travelOf(raw: Float): Float = if (strip) DeckMath.travel0(raw, limit(raw)) else DeckMath.travel(raw, exit, wall, can(raw))

    private fun launchNow(block: suspend CoroutineScope.() -> Unit) = scope.launch(start = CoroutineStart.UNDISPATCHED, block = block)

    /**
     * A finger takes the deck with [songs] (before, playing, next) as they are now. A skip still
     * landing goes on by itself: its cover keeps flying out, the one arriving becomes the top
     * cover from where it is, so taking it never jumps. A cover springing back is caught where it is.
     * Everything changes here, in this call: the first move of the finger already starts from it.
     */
    fun start(songs: () -> Triple<Track?, Track, Track?>?): Boolean {
        if (!strip) return startBig(songs)
        val going = landing
        val h0 = held
        if (going != null && h0 != null) {
            val dir = landingDir
            // The arriving cover becomes the top one exactly as it looks now, and goes on from there.
            // (The top cover's look first: it reads the arrival it may itself still be in.)
            val top = look(Role.Top, Look())
            look(if (dir > 0) Role.After else Role.Before, from)
            val v = x.velocity
            job?.cancel(); job = null
            landing = null
            held = null
            showOnTop(going)
            fly(h0.second, top.x, v, -dir * exit, top.scale, top.shadow)
            armSide = 0
            arm.snapTo(0f)
            x.snapTo(0f)
            lift.snapTo(0f)
            arrive.snapTo(0f)
            launchNow { arrive.animateTo(1f, calmSpring(1f, 0f, omega)) }
        } else {
            // Springing back (or resting): caught where it is.
            job?.cancel(); job = null
            x.stop()
        }
        val h = held ?: songs() ?: return false
        held = h
        // Picked up: it lifts as it starts to move.
        if (!reduced && !strip) launchNow { lift.animateTo(1f, StillTokens.roomSpring.spec()) }
        hasNext = h.third != null || acts(1)
        hasPrevious = h.first != null || acts(-1)
        raw = if (x.value == 0f) 0f else unresist(x.value, limit(x.value))
        // Caught on its way back: armed only if it still is past the mark (no tick, nothing crossed).
        armed = deckArmed(0, raw, commit, 0f, hasNext, hasPrevious)
        showArmed(armed)
        dragging = true
        return true
    }

    /**
     * Now Playing's carousel taken by a finger. A skip still landing: the arriving cover becomes the middle one
     * exactly where it is and the one leaving its neighbour (the same pictures, the same places), and the finger
     * goes on from there. Springing back or at rest: caught where it is.
     */
    private fun startBig(songs: () -> Triple<Track?, Track, Track?>?): Boolean {
        onGrab()
        val going = landing
        val h0 = held
        catchSide = 0
        if (going != null && h0 != null) {
            val dir = landingDir
            val k = if (armSide == dir) arm.value else 0f
            val x1 = x.value + dir * exit
            job?.cancel(); job = null
            landing = null
            held = null
            showOnTop(going)
            val s = songs() ?: return false
            // The one leaving stays beside it whatever the queue says it is now, so nothing changes under the eye.
            held = if (dir > 0) Triple(h0.second, s.second, s.third) else Triple(s.first, s.second, h0.second)
            titleEpoch++
            armSide = 0
            arm.snapTo(0f)
            lift.snapTo(0f)
            x.snapTo(x1)
            topArm.snapTo(k)
            launchNow { topArm.animateTo(0f, StillTokens.roomSpring.spec()) }
        } else {
            job?.cancel(); job = null
            x.stop()
        }
        val h = held ?: songs() ?: return false
        held = h
        if (!reduced) launchNow { lift.animateTo(1f, StillTokens.roomSpring.spec()) }
        hasNext = h.third != null || acts(1)
        hasPrevious = h.first != null || acts(-1)
        raw = if (x.value == 0f) 0f else DeckMath.untravel(x.value, exit, wall, can(x.value))
        raw0 = raw
        // Already past the mark: that side arms only a little further on, never by itself.
        if (abs(raw) >= commit - hysteresis) { catchSide = -sign(raw).toInt(); catchMark = abs(raw) + hysteresis }
        armed = 0
        showArmed(0)
        dragging = true
        return true
    }

    /** The finger moved [dx] px sideways. */
    fun drag(dx: Float) {
        if (!dragging) return
        raw += if (strip) dx else dx / unit().coerceAtLeast(0.1f)
        val s = travelOf(raw)
        if (!reduced) x.snapTo(s)
        val side = -sign(raw).toInt()
        // Back under the mark on the side it was caught past (or over to the other side): that side's mark is the usual one again.
        if (catchSide != 0 && (side != catchSide || abs(raw) < commit - hysteresis)) catchSide = 0
        val mark = if (side != 0 && side == catchSide) maxOf(commit, catchMark) else commit
        val now = deckArmed(armed, raw, mark, hysteresis, hasNext, hasPrevious)
        if (now != armed) {
            armed = now
            feel(now != 0)
            showArmed(now)
        }
    }

    /** The row swipe's own haptic: crisp as it arms, lighter as it disarms. Only ever on a crossing. */
    private fun feel(on: Boolean) {
        RowSwipe.hapticArm(view, on)
        if (app.still.music.BuildConfig.DEBUG) android.util.Log.d("StillHaptic", if (on) "Arm deck" else "Disarm deck")
    }

    /** The armed look for [side] (0: none), on a short spring both ways. */
    private fun showArmed(side: Int) {
        if (side != 0) armSide = side
        val to = if (side != 0) 1f else 0f
        if (arm.value == to && !arm.isRunning) return
        if (reduced) arm.snapTo(to) else launchNow { arm.animateTo(to, StillTokens.roomSpring.spec()) }
    }

    /**
     * The finger let go at [vx] px/s, or the gesture was taken away ([cancelled]): then the
     * cover only goes back, whatever it was about to do.
     */
    fun release(vx: Float, cancelled: Boolean = false) {
        if (!dragging) return
        dragging = false
        val h = held ?: return
        val wasArmed = armed
        val u = if (strip) 1f else unit().coerceAtLeast(0.1f)
        // Now Playing judges a flick by the finger's own way since it took the carousel (it may have been caught off the middle).
        val dir = if (cancelled) 0 else deckDecision(if (strip) raw else raw - raw0, vx, wasArmed, flick, minFlick, hasNext, hasPrevious)
        val v = if (reduced) 0f else if (strip) resistVelocity(raw, vx, limit(raw)) else DeckMath.travelVelocity(raw, vx / u, exit, wall, can(raw))
        val from = x.value
        armed = 0
        catchSide = 0
        if (dir == 0) {
            // Only a gesture taken away can be armed here: it goes back, and says so.
            if (wasArmed != 0) { feel(false); showArmed(0) }
            launchNow { lift.animateTo(0f, StillTokens.roomSpring.spec()) }
            job = launchNow {
                x.animateTo(0f, calmSpring(-from, v, omega), initialVelocity = v)
                held = null
            }
            return
        }
        // A side that does something else (like, add to queue): it runs, and the cover goes back.
        if ((if (dir > 0) h.third else h.first) == null && acts(dir)) {
            if (wasArmed != dir) feel(true)
            sideAction(dir)?.let(onAction)
            showArmed(0)
            launchNow { lift.animateTo(0f, StillTokens.roomSpring.spec()) }
            job = launchNow {
                x.animateTo(0f, calmSpring(-from, v, omega), initialVelocity = v)
                held = null
            }
            return
        }
        // A clear flick arms as it lets go: the same tick, the same look, then the skip.
        if (wasArmed != dir) { feel(true); showArmed(dir) }
        val to = (if (dir > 0) h.third else h.first)!!
        // The music changes as the finger lets go; the title follows it, the cover lands on its own spring.
        blend?.slideTo(to.id)
        skipTo = to.id
        onSkip(dir)
        skipTo = null
        if (reduced) {
            // Less motion: the new cover is simply there, the old one fades over it.
            held = null
            showOnTop(to)
            fade(h.second)
            lift.snapTo(0f)
            return
        }
        landing = to
        landingDir = dir
        val end = -dir * exit
        job = launchNow {
            x.animateTo(end, calmSpring(end - from, v, omega), initialVelocity = v)
            land()
        }
    }

    /** The outgoing cover is beyond the edge already. Rebase the same strip in this frame. */
    private fun land() {
        val to = landing ?: return
        landing = null
        held = null
        job = null
        showOnTop(to)
        if (!strip) titleEpoch++
        armSide = 0
        arm.snapTo(0f)
        lift.snapTo(0f)
        topArm.snapTo(0f)
        x.snapTo(0f)
    }

    /**
     * The other place's deck (Now Playing's and the pill's are partners): a song one of them
     * puts on top ahead of the player is on top in the other too, so opening or closing right
     * after a skip never shows the song before for a moment.
     */
    var partner: CoverDeck? = null

    /** [t] on top from now on: until the player itself plays it (should it never, for a few seconds). */
    private fun showOnTop(t: Track, mirror: Boolean = true) {
        if (current() == t.id) shown = null
        else {
            shown = t.id
            scope.launch { delay(3000); if (shown == t.id && held == null) shown = null }
        }
        if (mirror) partner?.takeIf { it.held == null && !it.dragging }?.showOnTop(t, mirror = false)
    }

    /** The player moved on: once it plays the song on top, the deck follows the player again. */
    fun playerMoved() {
        if (shown != null && current() == shown) shown = null
    }

    /** A cover on its way out: from where it was, at the finger's speed, keeping the scale, shadow and scrim it had. */
    class Flight(val track: Track, x: Float, val scale: Float, val shadow: Float, val n: Int) {
        val x = DeckValue(x)
        val alpha = DeckValue(1f)
    }

    private var flown = 0

    private fun fly(t: Track, from: Float, v: Float, to: Float, scale: Float, shadow: Float) {
        val f = Flight(t, from, scale, shadow, ++flown)
        flights += f
        launchNow {
            try { f.x.animateTo(to, calmSpring(to - from, v, omega), initialVelocity = v) } finally { flights.remove(f) }
        }
    }

    private fun fade(t: Track) {
        val f = Flight(t, 0f, 1f, DeckMath.REST_SHADOW, ++flown)
        flights += f
        launchNow {
            try { f.alpha.animateTo(0f, tween(StillTokens.segmentSlideMs, easing = StillTokens.easeOut)) } finally { flights.remove(f) }
        }
    }

    /** The song on top, given what the player plays. */
    fun top(current: Track?, find: (String) -> Track?): Track? = held?.second ?: shown?.let(find) ?: current

    /**
     * One cover to draw: the song, the role it was made for, and its key. A song's cover is
     * made once and keeps its picture whatever role it moves to; only a song that is in the
     * deck twice (the same song next, say) gets a second picture of its own ([twin]). A cover
     * flying out carries its [flight].
     */
    data class Card(val role: Role, val track: Track, val key: String, val twin: Boolean, val flight: Flight? = null)

    /**
     * The covers to draw, back to front: the ones behind (both kept made, so an uncovered
     * one is never new), the top one, and the ones still flying out. The ones behind are the
     * queue's songs around [top] ([around]); [find] gives a song by its id.
     */
    fun cards(top: Track, find: (String) -> Track?): List<Card> {
        val h = held
        val prev = if (h != null) h.first else around(top.id).first?.let(find)
        val next = if (h != null) h.third else around(top.id).second?.let(find)
        val out = ArrayList<Card>(4 + flights.size)
        val used = HashSet<String>()
        used += top.id
        // A cover flying out keeps the picture it had on top; a song also waiting behind gets a twin there.
        val flying = flights.map { f -> if (used.add(f.track.id)) Card(Role.Leaving, f.track, f.track.id, false, f) else Card(Role.Leaving, f.track, "${f.track.id}@Leaving${f.n}", true, f) }
        fun add(role: Role, t: Track) { out += if (used.add(t.id)) Card(role, t, t.id, false) else Card(role, t, "${t.id}@$role", true) }
        if (prev != null) add(Role.Before, prev)
        if (next != null) add(Role.After, next)
        out += Card(Role.Top, top, top.id, false)
        out += flying
        return out
    }

    enum class Role { Before, After, Top, Leaving }

    /**
     * What the song [id] is in the deck right now, from the state of this very frame. The
     * covers are drawn by role read here, while they are drawn, never by the role they were
     * composed with: a frame whose composition is a step behind (the moment a skip lands)
     * still draws every cover where it belongs, so no cover ever shows in another's place.
     */
    fun roleOf(id: String): Role? {
        if (id == topId()) return Role.Top
        if (flights.any { it.track.id == id }) return Role.Leaving
        return when (id) { sideId(-1) -> Role.Before; sideId(1) -> Role.After; else -> null }
    }

    /** The song on top in this very frame (as [roleOf] reads it): the backdrop's song (NowBackdrop.kt). */
    fun topId(): String? = held?.second?.id ?: shown ?: current()

    /** The song waiting behind on [side] (+1 the next one, -1 the one before) in this very frame, if any. */
    fun sideId(side: Int): String? {
        val h = held
        if (h != null) return if (side > 0) h.third?.id else h.first?.id
        val top = topId() ?: return null
        val (b, a) = around(top)
        return if (side > 0) a else b
    }

    /**
     * Where the title of the song [id] is, in steps from the middle (0 the middle, 1 a whole step right), or null
     * when its title is not shown. With less motion only the top one is, in the middle.
     */
    fun titleAt(id: String): Float? {
        val role = roleOf(id) ?: return null
        val p = if (reduced || exit <= 0f) 0f else x.value / exit
        return when (role) {
            Role.Top -> p
            Role.After -> if (reduced) null else p + 1f
            Role.Before -> if (reduced) null else p - 1f
            Role.Leaving -> null
        }
    }

    /** How far the cover on [side] is uncovered now (0..1); with less motion nothing ever is. */
    fun uncovered(side: Int): Float = if (reduced) 0f else DeckMath.reveal(x.value, exit, side)

    /** A twin keeps the role it was made for while the deck still has that song there. */
    private fun twinRole(c: Card): Role? {
        val id = c.track.id
        return when (c.role) {
            Role.Leaving -> if (c.flight != null && c.flight in flights) Role.Leaving else null
            Role.Before -> if (sideId(-1) == id) Role.Before else null
            Role.After -> if (sideId(1) == id) Role.After else null
            Role.Top -> null
        }
    }

    /** The flight [c] is drawn by: its own while it lasts, else the last one of its song. */
    private fun flightOf(c: Card): Flight? = c.flight?.takeIf { it in flights } ?: flights.lastOrNull { it.track.id == c.track.id }

    /** Where [c] is drawn now (see [look]), into [out]; no longer in the deck: not drawn. Allocates nothing. */
    fun lookInto(c: Card, out: Look): Look {
        val role = (if (c.twin) twinRole(c) else roleOf(c.track.id)) ?: return gone(out)
        return look(role, out, if (role == Role.Leaving) flightOf(c) ?: return gone(out) else null)
    }

    /** No longer in the deck (for a frame, until the composition catches up): not drawn, and in the pill off the lane too. */
    private fun gone(out: Look): Look {
        out.hidden()
        if (strip) out.x = 2 * exit
        return out
    }
    fun lookOf(c: Card): Look = lookInto(c, Look())

    /**
     * Where a cover of [role] is drawn, relative to the deck's place, into [out]. The top cover
     * moves with the finger, lifted; a cover behind waits smaller, darker and softer cornered,
     * off to its side, and slides in a part of the way the top cover goes. Armed, it springs
     * toward the top cover's look, but becomes it only as the top cover leaves, so two full
     * covers never lie on each other.
     */
    fun look(role: Role, out: Look, flight: Flight? = null): Look {
        if (strip) return stripLook(role, out, flight)
        val x0 = if (reduced) 0f else x.value
        when (role) {
            Role.Top -> {
                // Leaving the middle it shrinks and dims as its neighbour grows, and gives back its lift and shadow.
                val p = (abs(x0) / exit).coerceIn(0f, 1f)
                val lv = if (reduced) 0f else lift.value
                out.x = x0
                out.scale = lerp(1f, DeckMath.SIDE_SCALE, p) * (1f + DeckMath.LIFT * lv * (1f - p))
                out.alpha = 1f
                out.shadow = lerp(DeckMath.REST_SHADOW, 1f, lv) * (1f - p)
                out.dim = DeckMath.SIDE_DIM * p * (1f - DeckMath.ARM_LIGHT * topArm.value)
                out.corner = 1f
                out.behind = false
            }
            Role.Leaving -> {
                val f = flight ?: flights.lastOrNull() ?: return out.hidden()
                out.x = f.x.value; out.scale = f.scale; out.alpha = f.alpha.value; out.shadow = f.shadow
                out.dim = 0f; out.corner = 1f
                out.behind = false
            }
            Role.Before, Role.After -> {
                val side = if (role == Role.After) 1 else -1
                val p = if (reduced) 0f else DeckMath.reveal(x0, exit, side)
                // At rest not drawn, but in its place just off the edge, so it never seems to come from elsewhere.
                if (p <= 0f) { out.hidden(); out.x = side * exit; out.behind = true; return out }
                val k = if (armSide == side) arm.value else 0f
                out.x = x0 + side * exit
                out.scale = lerp(DeckMath.SIDE_SCALE, 1f, p)
                out.alpha = 1f
                out.shadow = DeckMath.REST_SHADOW * p
                out.dim = DeckMath.SIDE_DIM * (1f - p) * (1f - DeckMath.ARM_LIGHT * k)
                out.corner = 1f
                out.behind = true
            }
        }
        return out
    }

    /** The pill's strip: a slot's place, a lane's width either side of the middle one, a little fainter away from it. */
    private fun stripLook(role: Role, out: Look, flight: Flight?): Look {
        val x0 = if (reduced) 0f else x.value
        val a = arrive.value
        val f = if (role == Role.Leaving) flight ?: flights.lastOrNull() ?: return out.hidden() else null
        val sx = when (role) {
            Role.Top -> x0 + if (a < 1f) from.x * (1f - a) else 0f
            Role.Leaving -> f!!.x.value
            Role.Before, Role.After -> {
                val side = if (role == Role.After) 1 else -1
                // Drawn only while it slides in from its side.
                if (DeckMath.reveal(x0, exit, side) <= 0f) { out.hidden(); out.x = side * exit; out.scale = 1f; out.behind = true; return out }
                x0 + side * exit
            }
        }
        out.x = sx; out.scale = 1f; out.shadow = 0f; out.dim = 0f; out.corner = 1f
        out.alpha = (1f - 0.5f * (abs(sx) / exit).coerceIn(0f, 1f)) * (f?.alpha?.value ?: 1f)
        out.behind = role == Role.Before || role == Role.After
        return out
    }

    /**
     * How a cover is drawn: offset (px), scale (round its centre), alpha, its shadow (0 none, 1
     * lifted), a black scrim over it (0..1) and its corner radius as a share of the top cover's.
     * Mutable, so a frame allocates nothing.
     */
    class Look {
        var x = 0f; var scale = 1f; var alpha = 1f; var shadow = 0f; var dim = 0f; var corner = 1f
        /** A cover waiting behind (not the top one, nor one flying out). */
        var behind = false
        fun hidden(): Look { x = 0f; scale = DeckMath.SIDE_SCALE; alpha = 0f; shadow = 0f; dim = 0f; corner = 1f; behind = false; return this }
    }

    /** The shadow under the covers, made once (see [DeckShadow]). */
    val shadow = DeckShadow()

    /** How far the top cover has gone toward its way out (0..1): the mini player's words quieten with it. */
    val progress: Float get() = if (reduced) 0f else (abs(x.value) / exit).coerceIn(0f, 1f)
}

/**
 * One of the deck's values (an offset, how lifted or armed): it springs like an Animatable, but
 * changes in the very call that changes it. A snap (or the start of a new spring) stops the
 * motion running and takes the value over at once, never a frame later once the stopped
 * motion has let go of it, so a finger taking the deck mid-motion starts from what is on
 * screen and its first move already counts from there.
 */
@Stable
internal class DeckValue(initial: Float) {
    private var v by mutableFloatStateOf(initial)
    val value: Float get() = v
    /** Its speed now (units per second), while it springs. */
    var velocity = 0f; private set
    private var owner: Job? = null
    val isRunning: Boolean get() = owner != null

    /** At [to], at once; a motion under way stops (its coroutine is cancelled, as an Animatable's would be). */
    fun snapTo(to: Float) { stop(); v = to }

    /** Stays where it is now. */
    fun stop() { val o = owner; owner = null; velocity = 0f; o?.cancel() }

    /** Springs (or glides) to [to] from where it is, on this coroutine's frames, until it is there or taken over. */
    suspend fun animateTo(to: Float, spec: AnimationSpec<Float>, initialVelocity: Float = velocity) {
        val me = currentCoroutineContext()[Job]
        val before = owner
        owner = me
        if (before !== me) before?.cancel()
        try {
            androidx.compose.animation.core.animate(v, to, initialVelocity, spec) { value, speed ->
                if (owner === me) { v = value; velocity = speed }
            }
            if (owner === me) { v = to; velocity = 0f }
        } finally {
            if (owner === me) owner = null
        }
    }
}

/**
 * The songs either side of [id] in the queue as the player has it now (before, after): the
 * playing song's neighbours, or those of a song a skip or two ahead of it (or behind), so a
 * deck that is ahead of the player still has the songs to go on to.
 */
internal fun Deck.around(id: String): Pair<String?, String?> {
    val cur = currentId ?: return null to null
    // Next shows (and plays) the skip path's first song while the song playing is left early (docs/mood.md).
    if (id == cur) return previousId to skipNext()
    skipAfter(id)?.let { return cur to it }
    if (id == altNext) return cur to null
    val up = upNext
    val i = up.indexOfFirst { it.id == id }
    if (i >= 0) return (if (i == 0) cur else up[i - 1].id) to up.getOrNull(i + 1)?.id
    val back = earlier
    val j = back.indexOf(id)
    if (j >= 0) return back.getOrNull(j + 1) to (if (j == 0) cur else back[j - 1])
    return null to null
}

/**
 * A soft, large, low shadow for a cover: an ambient blur and a closer key one, made once as a
 * small bitmap for the cover's size and corner and drawn stretched (a blur needs no detail), so
 * a frame only draws one picture with an alpha. Darker on the cover backdrop, so it reads on colour.
 */
internal class DeckShadow {
    private var bmp: androidx.compose.ui.graphics.ImageBitmap? = null
    private var madeFor = -1L
    private var pad = 0f

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, strength: Float, radius: Float, dark: Boolean) = with(scope) {
        if (strength <= 0.003f || size.width <= 0f) return@with
        val key = (size.width.toLong() shl 32) or radius.toLong()
        if (bmp == null || key != madeFor) { make(this, radius); madeFor = key }
        val b = bmp ?: return@with
        val grow = 6.dp.toPx() * strength
        val drop = 4.dp.toPx() * strength
        drawImage(
            b, dstOffset = androidx.compose.ui.unit.IntOffset((-pad - grow).toInt(), (-pad - grow + drop).toInt()),
            dstSize = androidx.compose.ui.unit.IntSize((size.width + 2 * (pad + grow)).toInt(), (size.height + 2 * (pad + grow)).toInt()),
            alpha = (strength * if (dark) 0.85f else 0.55f).coerceAtMost(1f),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
        )
    }

    private fun make(scope: androidx.compose.ui.graphics.drawscope.DrawScope, radius: Float) = with(scope) {
        val q = 0.25f // made at a quarter of the size
        val ambient = 26.dp.toPx(); val key = 9.dp.toPx()
        pad = ambient * 2f
        val w = ((size.width + 2 * pad) * q).toInt().coerceAtLeast(1); val h = ((size.height + 2 * pad) * q).toInt().coerceAtLeast(1)
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun layer(blur: Float, dy: Float, alpha: Int) {
            paint.color = android.graphics.Color.argb(alpha, 0, 0, 0)
            paint.maskFilter = android.graphics.BlurMaskFilter((blur * q).coerceAtLeast(0.5f), android.graphics.BlurMaskFilter.Blur.NORMAL)
            c.drawRoundRect(pad * q, (pad + dy) * q, (pad + size.width) * q, (pad + size.height + dy) * q, radius * q, radius * q, paint)
        }
        layer(ambient, 10.dp.toPx(), 110)
        layer(key, 4.dp.toPx(), 90)
        bmp = out.asImageBitmap()
    }
}

/**
 * Sideways on Now Playing's cover and its title: the deck. The axis is decided
 * once, by the same rule as the player's own drags, from the same distance, so
 * exactly one of them owns a gesture; then it keeps it until the finger lifts.
 * Taken away (the system cancels it), the cover only goes back.
 */
internal fun Modifier.deckSwipe(deck: CoverDeck, enabled: () -> Boolean, songs: () -> Triple<Track?, Track, Track?>?): Modifier = pointerInput(deck) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!enabled()) return@awaitEachGesture
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        val slop = viewConfiguration.touchSlop
        var over: Offset? = null
        while (over == null) {
            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (!ch.pressed || ch.isConsumed) return@awaitEachGesture
            tracker.addPosition(ch.uptimeMillis, ch.position)
            val d = ch.position - down.position
            val a = decideAxis(d.x, d.y, slop) ?: continue
            if (a != Axis.Sideways) return@awaitEachGesture
            over = d * (1f - slop / d.getDistance())
            ch.consume()
        }
        if (!deck.start(songs)) return@awaitEachGesture
        var lifted = false
        try {
            deck.drag(over.x)
            while (true) {
                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                // A lift that arrives already used is the system taking the gesture away.
                if (!ch.pressed) { lifted = !ch.isConsumed; ch.consume(); break }
                if (ch.isConsumed) break // A second finger took the cover for a pinch.
                tracker.addPosition(ch.uptimeMillis, ch.position)
                deck.drag(ch.positionChange().x)
                ch.consume()
            }
        } finally {
            deck.release(if (lifted) tracker.calculateVelocity().x else 0f, cancelled = !lifted)
        }
    }
}

/** Covers the deck will uncover next, made ahead at the size they are shown, so an uncovered cover is never a new one. */
internal suspend fun preloadCovers(songs: List<Track>, px: Int) {
    for (t in songs) {
        val source = app.still.music.Covers.sourceOf(t)
        if (source != null) app.still.music.Covers.load(app.still.music.Covers.keyOf(t), source, px)
        else if (app.still.music.ArtCovers.ready()) app.still.music.ArtCovers.load(t, px)
        delay(1)
    }
}
