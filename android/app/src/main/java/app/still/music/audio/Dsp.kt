package app.still.music.audio

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The sound chain's own filters and reverb, in plain Kotlin (no Android in
 * here, so the tests run them on the computer). The numbers follow the
 * desktop (app/chain.js), which runs on Chromium's Web Audio.
 */

/**
 * A two channel biquad with exactly the coefficients of Chromium's Web Audio
 * BiquadFilterNode (third_party/blink/renderer/platform/audio/biquad.cc).
 * Lowpass and highpass take Q in dB, as Web Audio does:
 * alpha = sin(w0) / (2 * 10^(Q / 20)). A cutoff at or above Nyquist lets a
 * lowpass pass everything and a highpass nothing, a cutoff at or below 0 the
 * other way round, as in Chromium. Changing the cutoff keeps the state, so a
 * filter can be swept while it plays. Direct form I with double state, as
 * Chromium runs it, with denormals flushed.
 */
class Biquad {
    var b0 = 1.0; private set
    var b1 = 0.0; private set
    var b2 = 0.0; private set
    var a1 = 0.0; private set
    var a2 = 0.0; private set
    private val x1 = DoubleArray(2)
    private val x2 = DoubleArray(2)
    private val y1 = DoubleArray(2)
    private val y2 = DoubleArray(2)

    fun lowpass(fs: Double, hz: Double, qDb: Double) {
        val cutoff = (hz / (fs / 2)).coerceIn(0.0, 1.0)
        when {
            cutoff >= 1.0 -> set(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
            cutoff > 0.0 -> {
                val g = 10.0.pow(-0.05 * qDb)
                val w0 = PI * cutoff
                val cosw = cos(w0)
                val alpha = 0.5 * sin(w0) * g
                val b1 = 1.0 - cosw
                val b0 = 0.5 * b1
                set(b0, b1, b0, 1.0 + alpha, -2.0 * cosw, 1.0 - alpha)
            }
            else -> set(0.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        }
    }

    fun highpass(fs: Double, hz: Double, qDb: Double) {
        val cutoff = (hz / (fs / 2)).coerceIn(0.0, 1.0)
        when {
            cutoff >= 1.0 -> set(0.0, 0.0, 0.0, 1.0, 0.0, 0.0)
            cutoff > 0.0 -> {
                val g = 10.0.pow(-0.05 * qDb)
                val w0 = PI * cutoff
                val cosw = cos(w0)
                val alpha = 0.5 * sin(w0) * g
                val b1 = -1.0 - cosw
                val b0 = -0.5 * b1
                set(b0, b1, b0, 1.0 + alpha, -2.0 * cosw, 1.0 - alpha)
            }
            else -> set(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        }
    }

    /** Chromium's SetNormalizedCoefficients: everything over a0. */
    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        val k = 1.0 / a0
        this.b0 = b0 * k; this.b1 = b1 * k; this.b2 = b2 * k; this.a1 = a1 * k; this.a2 = a2 * k
    }

    /** One sample of channel `ch` (0 or 1). */
    fun process(x: Float, ch: Int): Float {
        val xd = x.toDouble()
        var y = b0 * xd + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
        if (abs(y) < 1e-30) y = 0.0
        x2[ch] = x1[ch]; x1[ch] = xd
        y2[ch] = y1[ch]; y1[ch] = y
        return y.toFloat()
    }

    fun reset() { x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0) }
}

/**
 * A stereo plate (a hall like plate, Jot's feedback delay network): the
 * desktop's crossfade reverb and the reverb slider on the phone, one per use.
 *
 * Signal path, per side: a pre-delay, then six Schroeder allpasses (input
 * diffusion: Dattorro's four lengths and gains and two more, different per
 * side, so a click turns into a soft burst). Early echoes are taken from the
 * diffused input (16 taps per side between 1.5 and 40 ms, with the signs of
 * the lines' first pass) while the tail builds up. Both sides feed 16 delay
 * lines (35 to 106 ms, prime lengths, about 1 s together: more than the
 * 0.15 modes per Hz per second of decay that a smooth tail needs, up to 6 s)
 * with orthogonal sign patterns (bent sequences, so the first mix already
 * spreads each side evenly over all lines). The lines are mixed by a 16 x 16
 * Hadamard matrix (lossless, every line feeds every other) and each loses
 * exactly what makes the tail fall 60 dB in its time, more in the highs: a
 * one pole filter per line (Jot's absorption filter) halves the decay time
 * at 6.5 kHz, like air in a big room, so the tail darkens as it rings. Every
 * line's length drifts slowly (0.1 to 0.9 Hz, half a millisecond, at most
 * 5 cents; half the lines read with cubic, half with linear interpolation),
 * which keeps the modes from standing still: no metallic ring, no flutter.
 * Left and right are read with two further orthogonal sign patterns, so the
 * tail is wide (the sides are uncorrelated) and a centred voice still sits
 * in the middle.
 *
 * Level: the desktop's impulse response has unit energy per channel (left
 * runs with IR_L, right with IR_R), so its send gain is its level. Here an
 * impulse into one side comes out with energy 0.5 on each side (before the
 * wet high and low cut): a centred signal is as loud as on the desktop and a
 * hard panned one carries the same total power. The network is measured
 * once per sample rate (one short decay, about 12 ms of work, cached), and
 * other decays follow a measured curve, so any decay is calibrated without
 * running anything (at the normal drift; `mod` far from 1 shifts it a little).
 * `decay` is the broadband decay (Schroeder T30 times 2): the mids ring a
 * little longer, the highs shorter.
 *
 * Then the wet high cut and low cut (Web Audio biquads, Q in dB). [set] can
 * be called while it rings: decay, cutoffs and level glide (about 30 ms),
 * the pre-delay slides. Float, denormal safe (a tiny offset rides on the
 * input, the filters flush). [quiet] is true once everything inside has
 * fallen under about -100 dBFS; [process] then costs next to nothing.
 *
 * Every loop is longer than a block of 32 frames, so the network runs a
 * block at a time: each step is a plain loop over the block (reads, mixing,
 * writes) rather than one frame through everything.
 */
class Plate private constructor(val fs: Int, calibrating: Boolean) {
    constructor(fs: Int) : this(fs, false)

    class Params(
        /** Seconds to fall by 60 dB (Schroeder T30 times 2, broadband; the highs fall sooner). */
        val decay: Double,
        /** Seconds before the reverb starts, up to 0.1. */
        val preDelay: Double,
        /** The wet signal's high cut (Web Audio lowpass), Hz. */
        val highCut: Double,
        /** The wet signal's low cut (Web Audio highpass), Hz. */
        val lowCut: Double,
        /** Q of both cuts, in dB as in Web Audio. */
        val qDb: Double = 0.5,
        /** How far the delay lines drift, 0 (still) to 1 (normal), at most 2. */
        val mod: Double = 1.0,
    ) {
        companion object {
            /** The desktop's crossfade reverb (app/chain.js FX): "subtle", "medium" or "strong". */
            fun crossfade(amount: String): Params = when (amount) {
                "medium" -> Params(2.0, VERB_PRE, 5500.0, VERB_LOW)
                "strong" -> Params(2.5, VERB_PRE, 6500.0, VERB_LOW)
                else -> Params(1.6, VERB_PRE, 4500.0, VERB_LOW)
            }

            /**
             * The reverb slider, 0..1: a room of 1.8 s at the bottom to a 4 s
             * hall at the top, with a pre-delay from 20 to 40 ms that keeps the
             * voice clear of its tail. The bigger it gets the darker (high cut
             * 6.5 down to 5 kHz) and the cleaner in the lows (low cut 150 up to
             * 250 Hz), so a wet mix never turns to mud.
             */
            fun space(amount: Double): Params {
                val a = amount.coerceIn(0.0, 1.0)
                return Params(1.8 + 2.2 * a.pow(1.5), 0.020 + 0.020 * a, 6500.0 - 1500.0 * a, 150.0 + 100.0 * a)
            }

            const val VERB_PRE = 0.012
            const val VERB_LOW = 180.0
        }
    }

    // The lines, one buffer each (flat), written together at `pos`.
    private val lineLen = IntArray(N) { prime((LINE_MS[it] * fs / 1000).roundToInt()) }
    private val modDepth = MOD_MS * fs / 1000
    private val size = pow2(lineLen.max() + (modDepth * 2).toInt() + 8)
    private val mask = size - 1
    private val lines = FloatArray(N * size)

    // Early echoes: the diffused input kept for 40 ms, read at 16 taps per side.
    private val tapL = IntArray(N) { max(BLOCK, (TAP_L[it] * fs / 1000).roundToInt()) }
    private val tapR = IntArray(N) { max(BLOCK, (TAP_R[it] * fs / 1000).roundToInt()) }
    private val erSize = pow2(max(tapL.max(), tapR.max()) + BLOCK + 1)
    private val erMask = erSize - 1
    private val erL = FloatArray(erSize)
    private val erR = FloatArray(erSize)

    // Input diffusion, six allpasses per side.
    private val apLenL = IntArray(AP_N) { max(BLOCK + 1, prime((AP_MS_L[it] * fs / 1000).roundToInt())) }
    private val apLenR = IntArray(AP_N) { max(BLOCK + 1, prime((AP_MS_R[it] * fs / 1000).roundToInt())) }
    private val apSize = pow2(max(apLenL.max(), apLenR.max()) + 1)
    private val apMask = apSize - 1
    private val apL = FloatArray(AP_N * apSize)
    private val apR = FloatArray(AP_N * apSize)

    private val preSize = pow2((MAX_PRE * fs).toInt() + BLOCK + 8)
    private val preMask = preSize - 1
    private val preL = FloatArray(preSize)
    private val preR = FloatArray(preSize)

    // Per line: absorption filter (coefficients, state), drifting length, LFO as a turning phasor.
    private val damp = FloatArray(N)
    private val gb = FloatArray(N)
    private val ga = FloatArray(N)
    private val dNow = DoubleArray(N) { lineLen[it].toDouble() }
    private val dStep = DoubleArray(N)
    private val lfoC = DoubleArray(N) { cos(it * 2.399963) }
    private val lfoS = DoubleArray(N) { sin(it * 2.399963) }
    private val turnC = DoubleArray(N) { cos(2 * PI * LFO_HZ[it] * BLOCK / fs) }
    private val turnS = DoubleArray(N) { sin(2 * PI * LFO_HZ[it] * BLOCK / fs) }

    // One block's worth: the two diffused inputs, every line's samples, the two outputs.
    private val bl = FloatArray(BLOCK)
    private val br = FloatArray(BLOCK)
    private val v = FloatArray(N * BLOCK)
    private val ol = FloatArray(BLOCK)
    private val or = FloatArray(BLOCK)

    private val hc = Biquad()
    private val lc = Biquad()

    // Where the parameters are now (gliding) and where they go.
    private var target = Params.crossfade("subtle")
    private var decayNow = target.decay
    private var hcNow = target.highCut
    private var lcNow = target.lowCut
    private var qNow = target.qDb
    private var modNow = target.mod
    private var preNow = 0.0
    private var preStep = 0.0
    private var gainL = 0f
    private var gainR = 0f
    private var gliding = true
    private var blockLeft = 0

    /** The level calibration (none while calibrating: unit gain). */
    private val cal = if (calibrating) null else calibration(fs)

    // Quiet: frames counted since the last input and output above the floor.
    private var pos = 0L
    private var lastIn = Long.MIN_VALUE / 2
    private var lastOut = Long.MIN_VALUE / 2
    private val settle = (MAX_PRE * fs).toLong() + AP_N.toLong() * apSize + size + 64

    /** True once all that is inside has fallen under about -100 dBFS (and no input came since). */
    val quiet: Boolean get() = pos - lastIn > settle && pos - lastOut > settle

    init { apply(snap = true) }

    /** New parameters: they glide there while it rings, and are there at once while it is quiet. */
    fun set(p: Params) {
        target = p
        gliding = true
        if (quiet) apply(snap = true)
    }

    /** Silence inside, at once. */
    fun clear() {
        lines.fill(0f); erL.fill(0f); erR.fill(0f); apL.fill(0f); apR.fill(0f); preL.fill(0f); preR.fill(0f); damp.fill(0f)
        hc.reset(); lc.reset()
        lastIn = Long.MIN_VALUE / 2; lastOut = Long.MIN_VALUE / 2
        apply(snap = true)
    }

    /** The wet signal for `n` frames of input (written to outL and outR, nothing added). */
    fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        if (quiet) {
            var loud = false
            for (i in 0 until n) if (abs(inL[i]) > FLOOR || abs(inR[i]) > FLOOR) { loud = true; break }
            if (!loud) {
                // Nothing inside, nothing coming: silence, and the parameters land where they go.
                for (i in 0 until n) { outL[i] = 0f; outR[i] = 0f }
                pos += n
                if (gliding) apply(snap = true)
                return
            }
        }
        run(inL, inR, outL, outR, n, filters = true)
    }

    /** The network itself; `filters` false leaves out the wet cuts (calibration and tests). */
    internal fun run(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int, filters: Boolean) {
        var done = 0
        while (done < n) {
            if (blockLeft == 0) control()
            val m = min(blockLeft, n - done)
            block(inL, inR, done, m)
            for (f in 0 until m) {
                var l = ol[f]; var r = or[f]
                if (filters) { l = lc.process(hc.process(l, 0), 0); r = lc.process(hc.process(r, 1), 1) }
                outL[done + f] = l; outR[done + f] = r
            }
            blockLeft -= m
            done += m
        }
    }

    /** `m` frames (at most a block) from inL and inR at `at`, into ol and or. */
    private fun block(inL: FloatArray, inR: FloatArray, at: Int, m: Int) {
        val p0 = pos
        val bl = bl; val br = br; val v = v; val lines = lines; val mask = mask; val size = size

        // Pre-delay (whole samples at rest, sliding while it changes), with the denormal guard.
        var loud = false
        val pm = preMask
        for (f in 0 until m) {
            val xl = inL[at + f]; val xr = inR[at + f]
            if (abs(xl) > FLOOR || abs(xr) > FLOOR) loud = true
            val w = ((p0 + f) and pm.toLong()).toInt()
            preL[w] = xl + DC; preR[w] = xr + DC
            val d = preNow + preStep * f
            val di = d.toInt(); val t = (d - di).toFloat()
            val a = (w - di) and pm; val b = (a - 1) and pm
            bl[f] = preL[a] + t * (preL[b] - preL[a])
            br[f] = preR[a] + t * (preR[b] - preR[a])
        }
        preNow += preStep * m
        if (loud) lastIn = p0 + m

        // Input diffusion: every allpass is longer than a block, so each runs as one loop.
        val aw = (p0 and apMask.toLong()).toInt()
        for (k in 0 until AP_N) {
            val g = AP_G[k]
            allpass(apL, k * apSize, apLenL[k], aw, g, bl, m)
            allpass(apR, k * apSize, apLenR[k], aw, g, br, m)
        }

        // Early echoes: each tap as it would come out of its line on the first pass (the same signs).
        val e0 = (p0 and erMask.toLong()).toInt()
        val em = erMask
        for (f in 0 until m) { erL[(e0 + f) and em] = bl[f]; erR[(e0 + f) and em] = br[f]; ol[f] = 0f; or[f] = 0f }
        for (k in 0 until N) {
            val ll = ER[k]; val lr = ER[N + k]; val rl = ER[2 * N + k]; val rr = ER[3 * N + k]
            val tl = e0 - tapL[k]; val tr = e0 - tapR[k]
            for (f in 0 until m) {
                val a = (tl + f) and em; val b = (tr + f) and em
                ol[f] += ll * erL[a] + lr * erR[a]
                or[f] += rl * erL[b] + rr * erR[b]
            }
        }

        // Read the lines at their drifting lengths (cubic Hermite or linear), the outputs, the absorption.
        val w0 = (p0 and mask.toLong()).toInt()
        for (i in 0 until N) {
            val base = i * size
            val vb = i * BLOCK
            var d = dNow[i]
            val step = dStep[i]
            val sl = OUT_L[i]; val sr = OUT_R[i]
            val b = gb[i]; val a = ga[i]
            var z = damp[i]
            if (i % 2 == 1) {
                // Every other line: linear interpolation (half the work; the drift is slow).
                for (f in 0 until m) {
                    d += step
                    val di = d.toInt()
                    val t = (d - di).toFloat()
                    val r = w0 + f - di
                    val x0 = lines[base + (r and mask)]
                    val s = x0 + t * (lines[base + ((r - 1) and mask)] - x0)
                    ol[f] += sl * s
                    or[f] += sr * s
                    z = b * s + a * z
                    v[vb + f] = z
                }
            } else for (f in 0 until m) {
                d += step
                val di = d.toInt()
                val t = (d - di).toFloat()
                val r = w0 + f - di
                val xm1 = lines[base + ((r + 1) and mask)]
                val x0 = lines[base + (r and mask)]
                val x1 = lines[base + ((r - 1) and mask)]
                val x2 = lines[base + ((r - 2) and mask)]
                val c1 = 0.5f * (x1 - xm1)
                val c2 = xm1 - 2.5f * x0 + 2f * x1 - 0.5f * x2
                val c3 = 0.5f * (x2 - xm1) + 1.5f * (x0 - x1)
                val s = ((c3 * t + c2) * t + c1) * t + x0
                // The outputs, then the absorption.
                ol[f] += sl * s
                or[f] += sr * s
                z = b * s + a * z
                v[vb + f] = z
            }
            dNow[i] = d
            damp[i] = z
        }

        // Lossless mixing: the fast Walsh-Hadamard transform across the lines, over 4.
        var len = 1
        while (len < N) {
            var i = 0
            while (i < N) {
                for (j in i until i + len) {
                    val ja = j * BLOCK; val jb = (j + len) * BLOCK
                    for (f in 0 until m) { val a = v[ja + f]; val b = v[jb + f]; v[ja + f] = a + b; v[jb + f] = a - b }
                }
                i += len shl 1
            }
            len = len shl 1
        }

        // Back into the lines, with the input.
        for (i in 0 until N) {
            val base = i * size
            val vb = i * BLOCK
            val sl = IN_L[i] * IN_GAIN; val sr = IN_R[i] * IN_GAIN
            for (f in 0 until m) lines[base + ((w0 + f) and mask)] = 0.25f * v[vb + f] + sl * bl[f] + sr * br[f]
        }

        // Level, and whether anything is still above the floor.
        val gl = gainL; val gr = gainR
        var peak = 0f
        for (f in 0 until m) {
            val l = ol[f] * gl; val r = or[f] * gr
            ol[f] = l; or[f] = r
            peak = max(peak, max(abs(l), abs(r)))
        }
        if (peak > FLOOR) lastOut = p0 + m
        pos = p0 + m
    }

    /** Schroeder allpass over a block, in place: delay `len` (more than a block) in `buf` from `base`. */
    private fun allpass(buf: FloatArray, base: Int, len: Int, w: Int, g: Float, x: FloatArray, m: Int) {
        val am = apMask
        for (f in 0 until m) {
            val z = buf[base + ((w + f - len) and am)]
            val u = x[f] + g * z
            buf[base + ((w + f) and am)] = u
            x[f] = z - g * u
        }
    }

    /** Every BLOCK frames: the drift of each line for the next block, and the parameters' glide. */
    private fun control() {
        blockLeft = BLOCK
        if (gliding) apply(snap = false)
        val depth = modDepth * modNow
        for (i in 0 until N) {
            val c = lfoC[i] * turnC[i] - lfoS[i] * turnS[i]
            val s = lfoC[i] * turnS[i] + lfoS[i] * turnC[i]
            val k = 1.5 - 0.5 * (c * c + s * s)
            lfoC[i] = c * k; lfoS[i] = s * k
            dStep[i] = (lineLen[i] + depth * lfoS[i] - dNow[i]) / BLOCK
        }
        // The pre-delay slides by at most 1/64 sample per sample (a quarter tone at most, inside the wet).
        val pTo = (target.preDelay.coerceIn(0.0, MAX_PRE) * fs).roundToInt().toDouble()
        preStep = if (preNow == pTo) 0.0 else if (abs(pTo - preNow) <= BLOCK / 64.0) (pTo - preNow) / BLOCK else Math.signum(pTo - preNow) / 64.0
    }

    /** Moves the parameters toward the target (or onto it) and works out the coefficients. */
    private fun apply(snap: Boolean) {
        val t = target
        val k = if (snap) 1.0 else GLIDE_K
        val decay = t.decay.coerceIn(0.1, 30.0)
        decayNow = glide(decayNow, decay, k)
        hcNow = glide(hcNow, t.highCut, k)
        lcNow = glide(lcNow, t.lowCut, k)
        qNow += (t.qDb - qNow) * k
        val mod = t.mod.coerceIn(0.0, 2.0)
        modNow += (mod - modNow) * k
        if (snap) { preNow = (t.preDelay.coerceIn(0.0, MAX_PRE) * fs).roundToInt().toDouble(); preStep = 0.0 }
        if (decayNow == decay && hcNow == t.highCut && lcNow == t.lowCut && abs(qNow - t.qDb) < 1e-6 && abs(modNow - mod) < 1e-6) {
            qNow = t.qDb; modNow = mod; gliding = false
        }
        val tt = decayNow * DECAY_TRIM
        absorb(lineLen, fs, tt, gb, ga)
        val c = cal
        if (c == null) { gainL = 1f; gainR = 1f } else {
            val e = shape(tt)
            gainL = sqrt(0.5 / (c[0] * e)).toFloat()
            gainR = sqrt(0.5 / (c[1] * e)).toFloat()
        }
        hc.lowpass(fs.toDouble(), hcNow, qNow)
        lc.highpass(fs.toDouble(), lcNow, qNow)
    }

    companion object {
        private const val N = 16
        private const val BLOCK = 32
        private const val MAX_PRE = 0.1
        private const val IN_GAIN = 0.25f
        private const val DC = 1e-18f
        /** -100 dBFS, in and out. */
        private const val FLOOR = 1e-5f
        /** Per block of 32 frames: about 30 ms to settle at 48 kHz. */
        private const val GLIDE_K = 0.06
        /** Where the decay time is half that of the mids. */
        const val DAMP_HZ = 6500.0
        /**
         * The mids ring this much longer than `decay`, so that the broadband
         * decay (Schroeder T30 times 2, with the highs falling sooner) is `decay`.
         */
        private const val DECAY_TRIM = 1.14
        /** How far the drifting lines move (ms, peak); every other line drifts. */
        private const val MOD_MS = 0.5
        private const val ER_GAIN = 0.6f
        private const val TAP_MAX = 40.0

        /** The lines, ms (about 0.73 s together: more than 0.15 modes per Hz per second of decay up to 4.9 s, Schroeder's bound). */
        private val LINE_MS = doubleArrayOf(34.5, 37.35, 39.9, 43.35, 46.8, 50.1, 54.15, 58.2, 63.15, 67.5, 73.35, 78.45, 85.2, 91.35, 98.85, 106.2)
        private val LFO_HZ = doubleArrayOf(0.11, 0.17, 0.23, 0.29, 0.31, 0.37, 0.41, 0.47, 0.53, 0.59, 0.61, 0.67, 0.71, 0.79, 0.83, 0.89)
        /** Input diffusion: six allpasses per side (Dattorro's four, then two more). */
        private const val AP_N = 6
        private val AP_MS_L = doubleArrayOf(4.77, 3.60, 12.73, 9.31, 17.3, 6.1)
        private val AP_MS_R = doubleArrayOf(4.31, 3.29, 11.87, 8.67, 15.9, 6.9)
        private val AP_G = floatArrayOf(0.75f, 0.75f, 0.625f, 0.625f, 0.6f, 0.6f)
        // Sign patterns: in from the left, in from the right, out to the left, out to the right.
        // Bent sequences (flat after one Hadamard mix); each pair orthogonal.
        private val IN_L = floatArrayOf(1f, 1f, 1f, -1f, 1f, 1f, 1f, -1f, 1f, 1f, 1f, -1f, -1f, -1f, -1f, 1f)
        private val IN_R = floatArrayOf(1f, -1f, 1f, 1f, -1f, 1f, -1f, -1f, -1f, 1f, -1f, -1f, -1f, 1f, -1f, -1f)
        private val OUT_L = floatArrayOf(1f, 1f, -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f, 1f, 1f, 1f, -1f, 1f, -1f)
        private val OUT_R = floatArrayOf(1f, -1f, 1f, -1f, 1f, 1f, 1f, 1f, -1f, 1f, 1f, -1f, -1f, -1f, 1f, 1f)
        /** Early taps inside the lines, per side, in ms: spread over 1.5 ms to TAP_MAX in a shuffled order. */
        private val TAP_ORDER_L = intArrayOf(7, 0, 12, 2, 15, 5, 9, 1, 13, 4, 14, 3, 10, 6, 11, 8)
        private val TAP_ORDER_R = intArrayOf(2, 9, 0, 12, 5, 15, 3, 10, 7, 1, 11, 14, 4, 13, 6, 8)
        private val TAP_L = DoubleArray(N) { 1.5 * (TAP_MAX / 1.5).pow((TAP_ORDER_L[it] + 0.0) / (N - 1)) }
        private val TAP_R = DoubleArray(N) { 1.5 * (TAP_MAX / 1.5).pow((TAP_ORDER_R[it] + 0.5) / (N - 0.5)) }
        /** The early taps' gains: left from left, left from right, right from left, right from right. */
        private val ER = FloatArray(4 * N) {
            val k = it % N
            val out = if (it < 2 * N) OUT_L[k] else OUT_R[k]
            val inp = if (it / N % 2 == 0) IN_L[k] else IN_R[k]
            out * inp * IN_GAIN * ER_GAIN
        }

        private fun glide(now: Double, to: Double, k: Double): Double {
            if (k >= 1.0) return to
            // In ratio (pitch, time), so a sweep sounds even.
            val r = ln(to / now)
            return if (abs(r) < 1e-4) to else now * exp(r * k)
        }

        private fun pow2(n: Int): Int { var p = 1; while (p < n) p = p shl 1; return p }

        private fun prime(n: Int): Int {
            var p = max(n, 2)
            while (true) {
                var ok = true
                var d = 2
                while (d * d <= p) { if (p % d == 0) { ok = false; break }; d++ }
                if (ok) return p
                p++
            }
        }

        /**
         * Jot's absorption per line: a one pole low pass g (1 - a) / (1 - a z^-1)
         * whose gain at DC makes a line of length m fall 60 dB in `t` seconds
         * and at DAMP_HZ in t / 2 (twice the loss in dB).
         */
        private fun absorb(len: IntArray, fs: Int, t: Double, gb: FloatArray, ga: FloatArray) {
            val c = cos(2 * PI * min(DAMP_HZ, fs * 0.45) / fs)
            for (i in len.indices) {
                val g = 10.0.pow(-3.0 * len[i] / (fs * t))
                val k = g * g
                val p = 1 - k * c
                val q = 1 - k
                val a = if (q < 1e-12) 0.0 else (p - sqrt(max(0.0, p * p - q * q))) / q
                ga[i] = a.toFloat()
                gb[i] = (g * (1 - a)).toFloat()
            }
        }

        private val cals = ConcurrentHashMap<Int, DoubleArray>()

        /**
         * Per sample rate, once: the energy each side puts out for an impulse
         * (the mean over an impulse into either side), measured at one decay
         * (0.8 s inside the network, about 12 ms of work). Other decays follow
         * the shape of [ENERGY], so any decay is calibrated without running
         * anything: [0] scales it for the left output, [1] for the right.
         */
        internal fun calibration(fs: Int): DoubleArray = cals.getOrPut(fs) {
            val e = energies(fs, CAL_T)
            val s = shape(CAL_T)
            doubleArrayOf(e[0] / s, e[1] / s)
        }
        private const val CAL_T = 0.8

        /** The network's impulse energy (unit gains) at decays 0.2 * 1.25^k s inside the network, measured at 48 kHz. */
        private val ENERGY = doubleArrayOf(
            1.0890, 1.1118, 1.1132, 1.1302, 1.1447, 1.1725, 1.2028, 1.2509, 1.3201, 1.4023, 1.5644, 1.6437,
            1.8310, 2.0619, 2.3219, 2.6345, 3.0290, 3.4515, 3.9814, 4.6063, 5.3476, 6.1680, 7.1238, 8.2157,
        )

        /** [ENERGY] at any decay, straight lines between its points in log-log. */
        internal fun shape(t: Double): Double {
            val x = (ln(t / 0.2) / ln(1.25)).coerceIn(0.0, ENERGY.size - 1.0)
            val k = min(x.toInt(), ENERGY.size - 2)
            val f = x - k
            return exp(ln(ENERGY[k]) * (1 - f) + ln(ENERGY[k + 1]) * f)
        }

        /** Mean energy at the left and right output over an impulse into either side, raw network at unit gain. */
        internal fun energies(fs: Int, t: Double): DoubleArray {
            val p = Plate(fs, calibrating = true)
            p.set(Params(t / DECAY_TRIM, 0.0, fs.toDouble(), 0.0, 0.0, 1.0))
            val n = ((t * 1.1 + 0.15) * fs).toInt()
            var el = 0.0; var er = 0.0
            val blk = 1024
            val one = FloatArray(blk); val zero = FloatArray(blk); val ol = FloatArray(blk); val or = FloatArray(blk)
            for (side in 0..1) {
                p.clear()
                var done = 0
                one[0] = 1f
                while (done < n) {
                    val m = min(blk, n - done)
                    if (side == 0) p.run(one, zero, ol, or, m, filters = false) else p.run(zero, one, ol, or, m, filters = false)
                    one[0] = 0f
                    for (i in 0 until m) { el += ol[i].toDouble() * ol[i]; er += or[i].toDouble() * or[i] }
                    done += m
                }
            }
            return doubleArrayOf(el / 2, er / 2)
        }
    }
}
