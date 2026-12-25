package app.still.music

import app.still.music.audio.BlendJob
import app.still.music.audio.FxAmount
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Smart crossfade on the phone (app.js crossTick, fireCross; DESIGN.md Smart crossfade): when the song
 * playing is within 30 s of its end, the next one is planned from both songs' measured edges and feel
 * (Blend.planAt, in wall time so each deck's own speed counts), cued on the spare deck at its first sound,
 * and started on the planned beat; both decks then follow their curves by their own songs' time
 * ([BlendJob], in audio/BlendProcessor.kt). Songs not measured yet get a plain 6 s blend. Two songs of one
 * album one after the other, in order, stay gapless and untouched (the player plays them as made).
 *
 * Pausing, skipping or seeking mid-blend ends it at once. A seek that lands within 4 s of where the blend
 * would start, or past it, turns the blend off for that song: the ending plays out as it is and the next
 * song comes in where the sound stops, or when the file ends after a seek into the silence behind it.
 * Seeking back earlier brings the blend back. The rule is [BlendJob.Rule], shared with the deck itself.
 *
 * The players are behind [XfDecks], so all of this runs in tests with a fake clock.
 */
class Crossfade(private val d: XfDecks) {
    /** A blend worked out and cued: the old deck carries `out`, the spare is cued with `into` for the variant in force. */
    class Cued(val key: String, val next: Int, val nextId: String, val plan: Blend.Plan, val out: BlendJob, val full: BlendJob, val quick: BlendJob, val speedA: Double, val speedB: Double = speedA) {
        var mode = BlendJob.Mode.FULL
        val into get() = if (mode == BlendJob.Mode.QUICK) quick else full
        fun handAt(): Double = when (mode) {
            BlendJob.Mode.FULL -> plan.at
            BlendJob.Mode.QUICK -> plan.end - 0.05 * speedA
            BlendJob.Mode.NONE -> Double.POSITIVE_INFINITY
        }
    }

    /** A blend under way: the old deck's job (whichever variant it is on) and the new one's. */
    class Live(val out: BlendJob, val into: BlendJob, val plan: Blend.Plan)

    var cued: Cued? = null; private set
    var live: Live? = null; private set
    /** The song (queue place and id) whose plan was last tried, so a song without one is not planned again every tick. */
    private var tried: String? = null
    /** Where this song's last seek landed: key and song seconds (app.js XF.seek). */
    private var seek: Pair<String, Double>? = null
    private val tick = Runnable { tick() }
    private val fire = Runnable { fire() }

    /**
     * Looks again: plans when the end is near and has the current deck call the start when its sound reaches
     * the planned second ([XfDecks.fireAt]: the player's own clock, to the millisecond). Cheap; nothing runs far from an ending.
     */
    fun tick() {
        d.cancel(tick); d.cancelFire()
        if (!d.playing() || live != null) return
        val key = d.currentKey() ?: return
        val dur = d.duration() ?: return
        val pos = d.position()
        val speed = d.speedNow()
        val left = (dur - pos) / speed
        if (left > LOOK + 1) { d.post(((left - LOOK) * 1000).toLong(), tick); return }
        var c = cued
        if (c != null && c.key != key) { drop(); c = null }
        if (c == null) {
            if (tried == key) return
            tried = key
            c = plan(key) ?: return
        }
        val at = c.handAt()
        if (at == Double.POSITIVE_INFINITY) return
        // The new deck takes a moment to sound: it is started that much early, so it lands on the beat.
        d.fireAt(at - d.latency() * speed, fire)
    }

    private fun plan(key: String): Cued? {
        val a = d.currentId() ?: return null
        val next = d.nextIndex()
        if (next < 0) return null
        val b = d.idAt(next) ?: return null
        if (!d.crossfades(a, b)) return null
        // With Smooth FX transition the new song comes in at the old one's speed (FxGlide); otherwise at its own.
        val sa = d.speedOf(a); val sb = d.inSpeed(a, b)
        val plan = Blend.planAt(d.song(a), d.song(b), sa, sb, d.level(), d.target(), d.duration(), d.crest()) ?: return null
        val (style, amount) = d.style()
        val jobs = jobs(a, b, plan, sa, sb, style, amount)
        val c = Cued(key, next, b, plan, jobs.first, jobs.second, jobs.third, sa, sb)
        // A seek this song made before it was planned counts too.
        c.out.seek = seek?.takeIf { it.first == key }?.second
        c.mode = c.out.rule!!.mode(c.out.seek)
        if (c.mode == BlendJob.Mode.NONE) { d.setOut(c.out); cued = c; return c }
        if (!d.cue(next, b, plan.offset, c.into, sb)) return null
        d.setOut(c.out)
        cued = c
        return c
    }

    /** Starts the new song: the spare deck plays and becomes the current one; the old one plays out its curve. */
    private fun fire() {
        val c = cued ?: return
        if (!d.playing() || c.key != d.currentKey() || c.mode == BlendJob.Mode.NONE) return tick()
        // The next song changed in the queue, or the spare deck is not ready: no blend this time.
        if (d.idAt(c.next) != c.nextId || d.nextIndex() != c.next || !d.cueReady()) { drop(); return }
        val outJob = if (c.mode == BlendJob.Mode.QUICK) c.out.alt!! else c.out
        val inJob = c.into
        outJob.live = true; c.out.live = true; inJob.live = true
        cued = null
        live = Live(outJob, inJob, c.plan)
        d.start()
    }

    /** The old deck's part is over (silent, rung out) or its song ended: it stops. */
    fun outDone() {
        val l = live ?: return
        if (!l.out.done) l.out.done = true
        d.stopOld(quick = false)
        if (l.into.done) { live = null; tick() }
    }

    /** The new deck settled back onto its own samples. */
    fun inDone() {
        val l = live ?: return
        if (l.out.done) { live = null; tick() }
    }

    /** Pause on the current deck. Mid-blend: the blend ends at once. Before it: an echo already sounding is called off. */
    fun paused() {
        d.cancelFire(); d.cancel(tick)
        live?.let { end() ; return }
        cued?.let { c -> if (c.plan.echoAt != null && d.position() >= c.plan.echoAt) { c.out.noEcho = true; c.out.alt?.noEcho = true } }
    }

    /** Ends a blend under way now (pause, skip, seek, another song chosen). */
    fun end() {
        val l = live ?: return
        l.out.quick = true; l.into.quick = true
        live = null
        d.stopOld(quick = true)
    }

    /**
     * The current deck jumped: `key` is where it is now (queue place and song), `pos` its song second,
     * `bySeek` true for a seek within the song (false: another song). Mid-blend that ends the blend; before it,
     * a seek picks the variant (BlendJob.Rule) and a jump to another song drops the plan.
     */
    fun jumped(key: String?, pos: Double, bySeek: Boolean) {
        d.cancelFire(); d.cancel(tick)
        if (live != null) end()
        if (key != null && bySeek) seek = key to pos
        val c = cued
        if (c != null) {
            if (!bySeek || key != c.key) drop()
            else {
                c.out.seek = pos
                val m = c.out.rule!!.mode(pos)
                if (m != c.mode) {
                    val was = c.mode
                    c.mode = m
                    when {
                        m == BlendJob.Mode.NONE -> d.dropCue()
                        was == BlendJob.Mode.NONE -> if (!d.cue(c.next, c.nextId, c.plan.offset, c.into, c.speedB)) { drop() }
                        else -> d.recue(c.into)
                    }
                }
            }
        }
        if (key != tried) tried = null
        tick()
    }

    /** The settings, the queue or a song's speed changed: whatever was planned is worked out again. */
    fun replan() {
        if (live != null) return
        drop()
        tried = null
        tick()
    }

    private fun drop() {
        val c = cued ?: return
        cued = null
        d.setOut(null)
        if (c.mode != BlendJob.Mode.NONE) d.dropCue()
    }

    companion object {
        /** How far ahead of a song's end its blend is planned and the next song cued (wall s). */
        const val LOOK = 30.0
        /** Shorter blends than this stay plain: an effect needs time to be heard as a move (chain.js FX_MIN). */
        const val FX_MIN = 1.5
        /** The plain equal power curves (chain.js curve), `hold` keeping the first share at full. */
        fun curve(up: Boolean, hold: Double = 0.0) = FloatArray(96) { i ->
            val x = max(0.0, (i / 95.0 - hold) / (1 - hold))
            (if (up) sin(x * PI / 2) else cos(x * PI / 2)).toFloat()
        }

        /**
         * Both decks' jobs for a plan (app.js fireCross and chain.js cross): the old deck's full blend with its
         * quick variant for a seek to the ending, the new deck's full and quick ones. A fade or plain blend
         * takes the chosen effects across it when it lasts 1.5 s or more; a hit ending gets its echo instead.
         */
        fun jobs(a: String, b: String, p: Blend.Plan, sa: Double, sb: Double, style: String, amount: String): Triple<BlendJob, BlendJob, BlendJob> {
            val fxAmount = FxAmount.of(amount)
            val fading = p.kind == "fade" || p.kind == "plain"
            val outDur = max(0.02, p.outDur)
            val fx = if (fading && style != "smooth" && style in STYLES && outDur >= FX_MIN)
                BlendJob.Fx(filter = style == "filter" || style == "both", reverb = style == "reverb" || style == "both", dur = outDur, lead = max(0.0, p.hold - 0.1), amount = fxAmount)
            else null
            val echo = if (!fading && style != "smooth" && style in STYLES && p.echoAt != null && p.last != null)
                BlendJob.Echo(p.echoAt, max(0.05, (p.last - p.echoAt) / sa), (p.stop - p.echoAt) / sa, fxAmount) else null
            val outCurve = p.out ?: curve(false, p.hold)
            val inCurve = p.inn ?: curve(true)
            val inDur = if (p.inn != null) outDur else max(0.02, min(p.inDur, outDur))
            val swap = p.swap?.takeIf { it > 0.2 && it < outDur }
            val quickOut = BlendJob(BlendJob.Role.OUT, a, p.end - 0.05 * sa, sa, curve(false), 0.3, null)
            val out = BlendJob(BlendJob.Role.OUT, a, p.at, sa, outCurve, outDur, swap, fx, echo, BlendJob.Rule(p.at, p.end, sa), quickOut)
            val full = BlendJob(BlendJob.Role.IN, b, p.offset, sb, inCurve, inDur, swap, fx)
            val quick = BlendJob(BlendJob.Role.IN, b, p.offset, sb, curve(true), 0.05, null)
            return Triple(out, full, quick)
        }

        val STYLES = listOf("smooth", "filter", "reverb", "both")
        val AMOUNTS = listOf("subtle", "medium", "strong")

        /**
         * Two songs of one album one after the other, in its order: they play as made, gapless (desktop: an
         * album played in order). Read from the songs themselves, so it holds however the queue was made.
         */
        fun sameAlbum(a: Track?, b: Track?, shuffled: Boolean): Boolean =
            !shuffled && a != null && b != null && a.album.isNotBlank() && a.album == b.album && a.artist == b.artist
    }
}

/** The two decks as the crossfade sees them (PlaybackService; tests fake them). Times are song seconds unless named wall. */
interface XfDecks {
    fun post(delayMs: Long, r: Runnable)
    fun cancel(r: Runnable)
    /**
     * Runs `r` when the current deck's sound reaches song second `at` (or soon, when it is already there).
     * The player's own clock: the position the app sees can lag the sound by up to a second.
     */
    fun fireAt(at: Double, r: Runnable)
    fun cancelFire()
    fun playing(): Boolean
    /** The current deck's queue place and song, "index:id". */
    fun currentKey(): String?
    fun currentId(): String?
    fun position(): Double
    fun duration(): Double?
    /** The current deck's speed now. */
    fun speedNow(): Double
    /** The speed a song gets on its deck. */
    fun speedOf(id: String): Double
    /** The speed song `b` comes in at after `a` in a blend: its own, or `a`'s with Smooth FX transition (FxGlide). */
    fun inSpeed(a: String, b: String): Double = speedOf(b)
    /** The next song's place in the queue, in play order; -1 when none. */
    fun nextIndex(): Int
    fun idAt(index: Int): String?
    fun song(id: String): Blend.Song
    fun crossfades(a: String, b: String): Boolean
    fun level(): Boolean
    fun target(): Double
    fun crest(): Double
    /** Style and amount (Settings, How songs blend). */
    fun style(): Pair<String, String>
    /** How long the spare deck takes from play to sound (wall s). */
    fun latency(): Double
    /** The old deck's job (null: none). */
    fun setOut(job: BlendJob?)
    /** Loads the next song on the spare deck, paused at `offset` with `job`; false when it cannot. */
    fun cue(index: Int, id: String, offset: Double, job: BlendJob, speed: Double): Boolean
    /** The cued song with another job (a seek changed the variant): cued again from its start. */
    fun recue(job: BlendJob)
    fun dropCue()
    /** The spare deck has the song ready to sound. */
    fun cueReady(): Boolean
    /** The spare plays and becomes the current deck (session, focus, queue); the old one plays its curve out. */
    fun start()
    /** The old deck stops: at once (`quick`), or its part is over. */
    fun stopOld(quick: Boolean)
}
