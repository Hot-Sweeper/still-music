package app.still.music.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * One deck's half of a crossfade (app/chain.js cross() and transitionFx(), DESIGN.md Smart crossfade and
 * How songs blend), worked into the samples on their way to the speaker. Everything is scheduled by the
 * song's own time (the sink tells every stream where it starts), not by a clock: the sink runs this up to
 * three quarters of a second ahead of what is heard, and a schedule tied to the samples lands where it was
 * planned however far ahead it runs. The only thing timed by the clock is when the next deck starts
 * (PlaybackService), and both decks' curves follow their own songs from there.
 *
 * The outgoing deck (Role.OUT): its song through the bass swap's low cut (12 Hz until the swap, then
 * 220 Hz), then the filter style's low pass sweeping down, times its curve; a send from before the curve
 * into a plate that rises with the blend and rings on after the song is gone. A song that ends on a hit
 * gets only the echo: its last beats sent into the plate, the hit itself dry.
 * The incoming deck (Role.IN): its curve, one high pass for the style and bass swap, fully open
 * by the beat; after the blend it settles back onto its plain samples over 40 ms and from then on passes
 * every sample through untouched.
 *
 * Outside a blend this copies its input bit for bit and computes nothing.
 */

/** Desktop's transition amounts (chain.js FX), the plate's from [Plate.Params.crossfade]. */
class FxAmount(val lpEnd: Double, val lpQ: Double, val hpFrom: Double, val verb: Double, val name: String) {
    companion object {
        fun of(amount: String) = when (amount) {
            "medium" -> FxAmount(450.0, 1.5, 350.0, 2.0, "medium")
            "strong" -> FxAmount(320.0, 2.2, 400.0, 5.0, "strong")
            else -> FxAmount(650.0, 1.0, 300.0, -1.0, "subtle")
        }
    }
}

/**
 * What one deck does in one blend. `t0` is the song second where the blend starts on this deck (the old
 * song's `at`, the new song's `offset`); from there every time is in wall seconds `w`, the song's seconds
 * divided by its `speed`, so two decks at different speeds still share one clock.
 */
class BlendJob(
    val role: Role,
    /** The song this is for: a stream of any other song passes by. */
    val song: String,
    val t0: Double,
    val speed: Double,
    /** Gain over [0, curveDur] (wall s), evenly spaced; its last value holds after. */
    val curve: FloatArray,
    val curveDur: Double,
    /** The bass swap, wall s after the start, or null. */
    val swap: Double?,
    val fx: Fx? = null,
    val echo: Echo? = null,
    /** The old deck's other ways to end, picked by where its last seek landed (the same rule as [Rule]). */
    val rule: Rule? = null,
    val alt: BlendJob? = null,
) {
    enum class Role { OUT, IN }

    /** What a seek does to a planned blend (app.js toEnding and handAt). */
    enum class Mode { FULL, QUICK, NONE }

    /**
     * A seek that lands within 4 s (wall) of where the blend would start, or past it, turns the blend off
     * for that song: the ending plays as it is and the next song comes in where the sound stops (QUICK),
     * or, after a seek into the silence behind it, when the file ends (NONE). Seeking back earlier brings it back.
     */
    class Rule(val at: Double, val end: Double, val speed: Double) {
        fun mode(seek: Double?): Mode = when {
            seek == null || seek <= at - NEAR_END * speed -> Mode.FULL
            seek < end - 0.1 * speed -> Mode.QUICK
            else -> Mode.NONE
        }
        companion object { const val NEAR_END = 4.0 }
    }

    /** Where this song's last seek landed (song s), null when none: the variant the old deck starts with. */
    @Volatile var seek: Double? = null
    /** The service has started the new deck: from now on this blend is under way. */
    @Volatile var live = false

    /** The filter and reverb styles over a blend of `dur` wall s; `lead` is the share it stays at full (chain.js transitionFx). */
    class Fx(val filter: Boolean, val reverb: Boolean, val dur: Double, val lead: Double, val amount: FxAmount)

    /** The echo out of a hit ending: sent from song second `at`, rising over `rise` wall s, held until `close`, then shut in 80 ms. */
    class Echo(val at: Double, val rise: Double, val close: Double, val amount: FxAmount)

    /** End now (pause, skip, a seek mid-blend): the old song goes in 40 ms, the new one is at full in 40 ms. */
    @Volatile var quick = false
    /** The echo is called off (a pause or seek before the handover). */
    @Volatile var noEcho = false
    /** Set here once this deck's part is over: OUT silent and rung out, IN back on its plain samples. */
    @Volatile var done = false
    /** Set here once the deck has sounded its first blended sample (the old deck reached `t0`). */
    @Volatile var started = false
}

@OptIn(UnstableApi::class)
class BlendProcessor(private val onDone: ((BlendJob) -> Unit)? = null) : BaseAudioProcessor() {
    @Volatile var job: BlendJob? = null
        set(v) { field = v; fresh = true; silenced = false }
    /** The user's reverb on this deck (0..1): the blend's own plate is thinned by it, so they never pile up. */
    @Volatile var space = 0f
    /** When the song ends before the plate has rung out, the tail goes on after the end (the old deck after a handover). */
    @Volatile var ringOut = false
    /** The song passing through, from the sink's timeline. */
    @Volatile var song: String? = null
        private set

    /** Where the current stream started (song s) and how many frames of it went by. */
    private var pos0 = 0.0
    private var frames = 0L
    @Volatile private var fresh = true
    /**
     * Set once this deck went silent over another song (read ahead past its own while a blend was cued). If the
     * blend is then called off, the deck plays that stretch again (PlaybackService.Decks.setOut).
     */
    @Volatile var silenced = false
    private var eos = false

    // State of the job in hand, reset at a new job or a jump.
    private var running: BlendJob? = null
    private val cut = Biquad()
    private val lp = Biquad()
    private var plate: Plate? = null
    private var plateFor: String? = null
    private var quickAt = Double.NaN
    private var quickFrom = 1.0
    private var settleAt = Double.NaN
    private var plateOn = false
    private var buf = FloatArray(0)
    private var l = FloatArray(0); private var r = FloatArray(0)
    private var wl = FloatArray(0); private var wr = FloatArray(0)
    private var sl = FloatArray(0); private var sr = FloatArray(0)
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        if (e != C.ENCODING_PCM_16BIT && e != C.ENCODING_PCM_FLOAT || inputAudioFormat.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    /** Debug builds: what the deck's part does (PlaybackService logs it as StillBlend). */
    @Volatile var trace: ((String) -> Unit)? = null

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val uid = streamMetadata.periodUid
        val tl = streamMetadata.timeline
        val id = if (uid != null && !tl.isEmpty) runCatching { tl.getWindow(tl.getPeriodByUid(uid, period).windowIndex, window).mediaItem.mediaId }.getOrNull() else null
        val at = streamMetadata.positionOffsetUs / 1e6
        val fs = inputAudioFormat.sampleRate.coerceAtLeast(1)
        // The sink drains and flushes at every gapless boundary and timing check: the same stream going on keeps its state.
        val goesOn = id != null && id == song && abs(at - (pos0 + frames.toDouble() / fs)) < 0.005
        if (id != null) song = id
        pos0 = at; frames = 0
        eos = false
        trace?.invoke("flush $id at ${"%.3f".format(at)} goes on $goesOn, job ${running?.role} live ${running?.live}")
        if (!goesOn) jumped()
    }

    override fun onReset() { song = null; pos0 = 0.0; frames = 0; jumped(); plate = null; plateFor = null }

    override fun onQueueEndOfStream() { eos = true }

    /** A new stream or a seek: whatever the job had going starts over from where the stream now is. */
    private fun jumped() {
        val j = running
        // A seek on the new deck once the blend is under way (a skip, a seek, a jump in the queue) ends its part
        // there; cued again before that (another variant), it begins anew.
        if (j != null && j.live && j.role == BlendJob.Role.IN) finish(j)
        // The old deck after the handover goes silent at any jump (its queue running on, a repeat): its part is over.
        if (j != null && j.live && j.role == BlendJob.Role.OUT) finish(j)
        // The old deck before the handover: where the seek landed picks how it ends (BlendJob.Rule).
        job?.let { o -> if (o.rule != null && !o.live && song == o.song) o.seek = pos0 }
        running = null
        fresh = true
        cut.reset(); lp.reset()
        plate?.clear(); plateOn = false
        quickAt = Double.NaN; settleAt = Double.NaN
    }

    private fun finish(j: BlendJob) {
        if (j.done) return
        trace?.invoke("finish ${j.role} quick ${j.quick} at ${"%.3f".format(pos0 + frames / inputAudioFormat.sampleRate.coerceAtLeast(1).toDouble())}")
        j.done = true
        onDone?.invoke(j)
    }

    override fun isEnded(): Boolean = super.isEnded() && !(eos && tailLeft())

    private fun tailLeft(): Boolean = ringOut && plateOn && plate?.quiet == false

    override fun getOutput(): ByteBuffer {
        // After the song's last sample: the plate rings on by itself, a few thousand frames at a time.
        if (eos && !hasPendingOutput() && tailLeft()) {
            val n = 2048
            val ch = inputAudioFormat.channelCount
            val bytes = if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            val silence = ByteBuffer.allocate(n * ch * bytes).order(java.nio.ByteOrder.nativeOrder())
            process(silence, tail = true)
        }
        return super.getOutput()
    }

    override fun queueInput(inputBuffer: ByteBuffer) = process(inputBuffer, tail = false)

    private fun process(inputBuffer: ByteBuffer, tail: Boolean) {
        val start = inputBuffer.position()
        val end = inputBuffer.limit()
        if (start == end) return
        val ch = inputAudioFormat.channelCount
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytes = if (float) 4 else 2
        val n = (end - start) / (bytes * ch)
        val fs = inputAudioFormat.sampleRate.toDouble()
        val j = current()
        val x0 = pos0 + frames / fs
        frames += n
        // Nothing to do here: every sample as it came.
        if (j == null || !busy(j, x0, n / fs)) {
            val out = replaceOutputBuffer(end - start)
            out.put(inputBuffer); out.flip()
            return
        }
        if (l.size < n) { l = FloatArray(n); r = FloatArray(n); wl = FloatArray(n); wr = FloatArray(n); sl = FloatArray(n); sr = FloatArray(n) }
        for (i in 0 until n) {
            if (float) { l[i] = inputBuffer.getFloat(); r[i] = if (ch == 2) inputBuffer.getFloat() else l[i] }
            else { l[i] = inputBuffer.getShort() / 32768f; r[i] = if (ch == 2) inputBuffer.getShort() / 32768f else l[i] }
        }
        inputBuffer.position(end)
        run(j, x0, n, fs, tail)
        val out = replaceOutputBuffer(n * ch * bytes)
        for (i in 0 until n) {
            if (ch == 2) {
                if (float) { out.putFloat(l[i]); out.putFloat(r[i]) } else { out.putShort(pcm16(l[i])); out.putShort(pcm16(r[i])) }
            } else {
                val m = (l[i] + r[i]) * 0.5f
                if (float) out.putFloat(m) else out.putShort(pcm16(m))
            }
        }
        out.flip()
    }

    /** The job for the stream passing now, picked up once it is set (never halfway through a buffer). */
    private fun current(): BlendJob? {
        if (fresh) {
            fresh = false
            val o = job
            val j = if (o?.rule == null) o else when (o.rule.mode(o.seek)) {
                BlendJob.Mode.FULL -> o
                BlendJob.Mode.QUICK -> o.alt
                BlendJob.Mode.NONE -> null
            }
            if (j !== running) {
                trace?.invoke("job ${j?.role} curve ${j?.curveDur} t0 ${j?.t0} for $song")
                running = j
                cut.reset(); lp.reset(); plate?.clear(); plateOn = false
                quickAt = Double.NaN; settleAt = Double.NaN
            }
        }
        val j = running ?: return null
        // The old deck sounds only its own song: past it (its queue running on, read ahead before the handover
        // or after it) it is silent, as the new deck plays that song. Over, once the handover was.
        if (j.song != song) {
            if (j.role != BlendJob.Role.OUT) return null
            silenced = true
            if (j.live) finish(j)
            return j
        }
        // The new song once settled is its own again; the old one, once its part is over, stays silent until the deck stops.
        if (j.done && j.role == BlendJob.Role.IN) return null
        return j
    }

    /** True when this stretch of song (from `x0`, `len` s) needs any work. */
    private fun busy(j: BlendJob, x0: Double, len: Double): Boolean {
        val w1 = (x0 + len - j.t0) / j.speed
        if (j.role == BlendJob.Role.IN || j.done || j.song != song) return true
        val e = j.echo?.takeIf { !j.noEcho }
        // Before the blend (and the echo) begins, nothing happens.
        val from = if (e != null) min(0.0, (e.at - j.t0) / j.speed) else 0.0
        return w1 >= from || plateOn || j.quick
    }

    private fun run(j: BlendJob, x0: Double, n: Int, fs: Double, tail: Boolean) {
        if (j.role == BlendJob.Role.OUT) out(j, x0, n, fs, tail) else into(j, x0, n, fs)
    }

    /* ----------------------------------------------------------------- the old song */

    private fun out(j: BlendJob, x0: Double, n: Int, fs: Double, tail: Boolean) {
        if (j.done || j.song != song) { java.util.Arrays.fill(l, 0, n, 0f); java.util.Arrays.fill(r, 0, n, 0f); return }
        val fx = j.fx
        val amount = fx?.amount ?: j.echo?.amount
        val usePlate = (fx?.reverb == true || (j.echo != null && !j.noEcho)) && amount != null
        if (usePlate) ensurePlate(fs, amount!!)
        val thin = (1f - space).coerceIn(0f, 1f)
        val dt = 1.0 / fs / j.speed
        val w0 = (x0 - j.t0) / j.speed
        if (j.quick && quickAt.isNaN()) { quickAt = w0; quickFrom = gainAt(j, w0) }
        if (!j.started && w0 >= 0) j.started = true
        val lead = fx?.lead ?: 0.0
        val peak = if (fx?.reverb == true) db(fx.amount.verb) else 0.0
        val e = j.echo?.takeIf { !j.noEcho }
        val eTop = if (e != null) db(e.amount.verb - 4) else 0.0
        val ew0 = if (e != null) (x0 - e.at) / j.speed else 0.0
        var anySend = false
        for (i in 0 until n) {
            val w = w0 + i * dt
            if (i and 15 == 0) {
                if (j.swap != null) {
                    val position = (w - j.swap + TRADE) / TRADE
                    cut.highpass(fs, sweepAt(CUT_OPEN, CUT_BASS, 64, 1.0, 0.0, position), FLAT_Q)
                }
                if (fx?.filter == true) {
                    val k = ((w - 0.03) / (fx.dur - 0.03)).coerceIn(0.0, 1.0)
                    lp.lowpass(fs, if (w < 0.03) LP_OPEN else sweepAt(LP_OPEN, fx.amount.lpEnd, 128, 1.15, lead, k), FLAT_Q + (fx.amount.lpQ - FLAT_Q) * ease(max(0.0, (k - lead) / (1 - lead))))
                }
            }
            var a = l[i]; var b = r[i]
            if (j.swap != null) { a = cut.process(a, 0); b = cut.process(b, 1) }
            var send = 0.0
            var sa = a; var sb = b
            if (fx?.filter == true) {
                val fa = lp.process(a, 0); val fb = lp.process(b, 1)
                val k = (w / 0.03).coerceIn(0.0, 1.0).toFloat()
                sa = fa; sb = fb
                a = a + (fa - a) * k; b = b + (fb - b) * k
            }
            if (fx?.reverb == true && w >= 0) send = when {
                w <= fx.dur -> peak * sin(max(0.0, (curvePos(w / fx.dur, 64) - lead) / (1 - lead)) * PI / 2)
                w < fx.dur + 0.08 -> peak * (1 - (w - fx.dur) / 0.08)
                else -> 0.0
            }
            if (e != null) {
                val ew = ew0 + i * dt
                val es = when {
                    ew < 0 -> 0.0
                    ew < e.rise -> eTop * sin(curvePos(ew / e.rise, 32) * PI / 2)
                    ew < max(e.rise, e.close) -> eTop
                    ew < max(e.rise, e.close) + 0.08 -> eTop * (1 - (ew - max(e.rise, e.close)) / 0.08)
                    else -> 0.0
                }
                send += es
            }
            if (j.quick) send *= max(0.0, 1 - (w - quickAt) / 0.08)
            val s = (send * thin).toFloat()
            if (s != 0f) anySend = true
            sl[i] = sa * s; sr[i] = sb * s
            val g = gainOut(j, w).toFloat()
            l[i] = if (tail) 0f else a * g; r[i] = if (tail) 0f else b * g
        }
        val p = plate
        if (usePlate && p != null && (anySend || plateOn)) {
            p.process(sl, sr, wl, wr, n)
            for (i in 0 until n) { l[i] += wl[i]; r[i] += wr[i] }
            plateOn = anySend || !p.quiet
        }
        val wEnd = w0 + n * dt
        val over = (j.quick && wEnd >= quickAt + 0.1) || (wEnd >= j.curveDur + 0.1 && (fx?.dur ?: 0.0).let { wEnd >= it + 0.1 })
        if (over && !plateOn && (e == null || (x0 - e.at) / j.speed + n * dt >= max(e.rise, e.close) + 0.1)) finish(j)
    }

    private fun gainOut(j: BlendJob, w: Double): Double {
        if (j.quick && !quickAt.isNaN()) return quickFrom * max(0.0, 1 - (w - quickAt) / 0.04)
        return gainAt(j, w)
    }

    /* ----------------------------------------------------------------- the new song */

    private fun into(j: BlendJob, x0: Double, n: Int, fs: Double) {
        val fx = j.fx?.takeIf { it.filter }
        val dt = 1.0 / fs / j.speed
        val w0 = (x0 - j.t0) / j.speed
        if (!j.started) j.started = true
        // An interruption can arrive long after the first buffer set the original settle time.
        if (settleAt.isNaN()) settleAt = max(j.curveDur, fx?.dur ?: 0.0) + 0.1
        if (j.quick && quickAt.isNaN()) {
            quickAt = w0
            quickFrom = gainAt(j, w0)
            settleAt = min(settleAt, quickAt + 0.04)
        }
        for (i in 0 until n) {
            val w = w0 + i * dt
            if (i and 15 == 0) {
                if (j.swap != null || fx != null) cut.highpass(fs, hpAt(j.swap, fx, w), FLAT_Q)
            }
            val dryA = l[i]; val dryB = r[i]
            var a = dryA; var b = dryB
            if (j.swap != null || fx != null) { a = cut.process(a, 0); b = cut.process(b, 1) }
            val g = (if (j.quick) quickFrom + (1 - quickFrom) * min(1.0, (w - quickAt) / 0.04) else gainAt(j, w)).toFloat()
            a *= g; b *= g
            // Settling: from the blend's path to the song's own samples over 40 ms.
            val k = ((w - settleAt) / 0.04).coerceIn(0.0, 1.0).toFloat()
            l[i] = if (k >= 1f) dryA else a + (dryA - a) * k
            r[i] = if (k >= 1f) dryB else b + (dryB - b) * k
        }
        if (w0 + n * dt >= settleAt + 0.04 && j.live) finish(j)
    }

    // One high pass for both moves, as in chain.js. Open it ahead of
    // the beat so the new kick arrives with its bass already in place.
    private fun hpAt(swap: Double?, fx: BlendJob.Fx?, w: Double): Double {
        if (swap == null) return if (fx == null) CUT_OPEN
            else sweepAt(fx.amount.hpFrom, CUT_OPEN, 128, 1.0, 0.0, w / (fx.dur * 0.85))
        val before = swap - TRADE
        val held = if (fx != null) FILTER_BASS else CUT_BASS
        return if (w >= before) sweepAt(held, CUT_OPEN, 64, 1.0, 0.0, (w - before) / TRADE)
            else if (fx != null) sweepAt(fx.amount.hpFrom, held, 64, 1.0, 0.0, w / (before - 0.001))
            else held
    }

    private fun ensurePlate(fs: Double, a: FxAmount) {
        val key = "${a.name}@${fs.toInt()}"
        if (plateFor == key && plate != null) return
        val p = plate?.takeIf { it.fs == fs.toInt() } ?: Plate(fs.toInt())
        p.set(Plate.Params.crossfade(a.name))
        plate = p; plateFor = key
    }

    companion object {
        const val CUT_OPEN = 12.0
        const val CUT_BASS = 220.0
        const val LP_OPEN = 20000.0
        private const val FILTER_BASS = 270.0
        private const val TRADE = 0.09
        private const val FLAT_Q = -3.010299956639812 // Butterworth Q in dB
        private fun ease(x: Double) = x * x * (3 - 2 * x)

        fun db(x: Double) = 10.0.pow(x / 20)

        /** A curve's value at wall second `w`: setValueCurveAtTime's straight lines between evenly spaced points; its ends hold. */
        fun gainAt(j: BlendJob, w: Double): Double = curveAt(j.curve, j.curveDur, w)

        fun curveAt(c: FloatArray, dur: Double, w: Double): Double {
            if (c.isEmpty()) return 1.0
            if (w <= 0) return c[0].toDouble()
            if (w >= dur || c.size == 1) return c[c.size - 1].toDouble()
            val k = w / dur * (c.size - 1)
            val i = floor(k).toInt().coerceIn(0, c.size - 2)
            val f = k - i
            return c[i] + (c[i + 1] - c[i]) * f
        }

        /** Where `x` (0..1 of a curve's span) falls once quantised to `n` points as setValueCurveAtTime does: linear between them. */
        private fun curvePos(x: Double, @Suppress("UNUSED_PARAMETER") n: Int) = x.coerceIn(0.0, 1.0)

        /**
         * chain.js sweep(a, b, n, shape, from) read at `x` (0..1 of its span): n points from `a` to `b` in
         * equal steps of pitch, `shape` above 1 lingering at `a`, `from` the share held at `a`, straight lines between points.
         */
        fun sweepAt(a: Double, b: Double, n: Int, shape: Double, from: Double, x: Double): Double {
            if (x <= from) return a
            if (x >= 1.0) return b
            val k = x * (n - 1)
            val i = floor(k).toInt().coerceIn(0, n - 2)
            fun pt(m: Int): Double { val u = max(0.0, (m.toDouble() / (n - 1) - from) / (1 - from)); return a * (b / a).pow(ease(u.pow(shape))) }
            val f = k - i
            return pt(i) + (pt(i + 1) - pt(i)) * f
        }

        /** The send's curves are 64 and 32 points (chain.js curveN); read straight between them. */
        @Suppress("unused") private fun sendShape(x: Double) = sin(x * PI / 2)

        private fun pcm16(x: Float): Short = Math.round(x * 32768f).coerceIn(-32768, 32767).toShort()
    }
}
