package app.still.music

import app.still.kit.*
import org.json.JSONObject

/**
 * How one song hands over to the next, the phone's port of app/blend.js
 * (planBlend and its helpers), line for line: where the blend starts, how
 * long it lasts and the shape of both curves, from what the home measured of
 * the two songs (edgesOf and feelOf in app/chain.js, synced in each track's
 * `edges`, `feel` and `loud`). Pure code, no Android: BlendParityTest checks
 * it against the JavaScript on a few hundred cases (tools/blend-reference.mjs).
 *
 * JavaScript semantics kept on purpose: the curves are Float32Array in JS
 * (the old song's curve, the softened new one and the final new one are
 * rounded to float32 at the same steps, the pooling in `rising` stays in
 * doubles), `||` treats 0 and NaN as missing, Math.max and Math.min pass NaN
 * on, an index past an envelope's end reads as undefined (NaN here), and the
 * transcendental functions are StrictMath (fdlibm, as V8's Math).
 *
 * Speed (planAt): each deck may play at its own speed (pitch following,
 * 0.5x to 1.5x). The plan is then made in wall clock time, so the 12 s and
 * soft intro limits and the curves are what the listener hears.
 */
object Blend {
    /** The envelopes in `edges` are in steps of this many seconds (chain.js EDGE_STEP). */
    const val EDGE_STEP = .25
    const val TARGET = Sound.TARGET

    /**
     * Where a song's sound starts and stops (edgesOf in chain.js), in seconds of
     * the song: `in`, `end`, `out`, `rise`, `last`, and the level every 0.25 s
     * over the first 8 s from `in` (`head`) and the last 12 s up to `end`
     * (`tail`), in dB against the song's loudness; null for songs measured
     * before the envelopes were.
     */
    class Edges(val inAt: Double, val end: Double, val out: Double, val rise: Double, val last: Double?, val head: DoubleArray?, val tail: DoubleArray?)

    /** The song's beat (feelOf): `bpm`, one beat's time `beat`, how clear it is (`pulse`, 0 to 1). */
    class Feel(val bpm: Double?, val beat: Double?, val pulse: Double)

    /** What planBlend reads of a track. */
    class Song(val loud: Double?, val duration: Double?, val edges: Edges?, val feel: Feel?, val peakDb: Double? = null) {
        companion object {
            /**
             * From the home's track JSON (Track.raw), read as the JS reads it: a
             * missing or null number is null (JS `undefined`/`null`), a missing
             * pulse never counts as a clear beat, and edges count as measured
             * only with a numeric `end` (all the home ever writes; missing
             * `in`, `rise` and `out` read as 0, 0 and `end`).
             */
            fun of(raw: JSONObject, peakDb: Double? = num(raw, "peakDb")): Song {
                val e = raw.optJSONObject("edges")?.takeIf { num(it, "end") != null }?.let { e ->
                    val end = num(e, "end")!!
                    Edges(num(e, "in") ?: 0.0, end, num(e, "out") ?: end, num(e, "rise") ?: 0.0, num(e, "last"), nums(e, "head"), nums(e, "tail"))
                }
                val f = (raw.optJSONObject("feel") ?: raw.optJSONObject("edges")?.optJSONObject("grid"))?.let { Feel(num(it, "bpm"), num(it, "beat"), num(it, "pulse") ?: 0.0) }
                return Song(num(raw, "loud"), num(raw, "duration"), e, f, peakDb)
            }

            private fun num(o: JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
            private fun nums(o: JSONObject, k: String): DoubleArray? = o.optJSONArray(k)?.let { a -> DoubleArray(a.length()) { a.optDouble(it) } }
        }
    }

    /**
     * The plan for handing over from `a` (playing) to `b` (next), as planBlend
     * returns it: `kind` 'fade', 'cut', 'ring' or 'plain' (not measured, a 6 s
     * blend); `at` when `b` starts (from `offset`, past its silence), `end`
     * where `a`'s sound stops, `stop` where its curve reaches 0, `land` where
     * `b`'s first strong beat lands; `outDur`/`inDur` the length of both curves
     * (`out` and `inn`, evenly spaced), `hold` the share `a` stays at full,
     * `swap` the bass swap (seconds after `at`) or null, `echoAt` (hit endings)
     * where to start sending the last hit into the reverb, `last` where `a`
     * was last at full. `out`, `inn`, `echoAt` and `last` are null for 'plain';
     * `echoAt` is null for 'fade'.
     *
     * From plan() every time is in seconds of the songs (both at speed 1). From
     * planAt(): `at`, `end`, `stop`, `land`, `echoAt` and `last` are in `a`'s
     * song time, `offset` in `b`'s song time, and `outDur`, `inDur`, `swap` and
     * the curves (their points evenly over `outDur`) in wall clock seconds.
     */
    class Plan(
        val kind: String, val at: Double, val end: Double, val stop: Double, val land: Double, val offset: Double,
        val outDur: Double, val inDur: Double, val hold: Double, val swap: Double?,
        val out: FloatArray?, val inn: FloatArray?, val echoAt: Double?, val last: Double?,
    )

    // JS truthiness of a number: null, 0 and NaN are false.
    private fun truthy(x: Double?): Double? = x?.takeIf { it != 0.0 && !it.isNaN() }

    /** One beat in seconds, when the song has a clear one. */
    fun beatOf(t: Song?): Double? {
        val f = t?.feel ?: return null
        val bpm = truthy(f.bpm) ?: return null
        return if (bpm > 0 && bpm.isFinite() && f.pulse >= .3) 60 / bpm else null
    }

    /** The first beat of a song's grid at or after `x` seconds (`x` itself without a clear beat). */
    fun nextBeat(t: Song, x: Double): Double {
        val p = truthy(beatOf(t)) ?: return x
        val beat = t.feel!!.beat ?: 0.0 // JS: null + number is the number
        return beat + Math.ceil((x - beat) / p - 1e-3) * p
    }

    private const val FULL = -6.0
    private const val QUIET = -12.0
    private const val GONE = -18.0 // dB against the song's loudness
    private const val DT = .01 // curve resolution, s
    private const val LIMIT = 1.0 // dB the new song may add over the level line
    private const val MAX_FADE = 12.0
    private const val MAX_HIT = 1.5

    /** `arr[k]` as JS reads it: undefined (NaN) for a NaN or out of range index. */
    private fun at(arr: DoubleArray, k: Double): Double = if (k.isNaN() || k < 0 || k >= arr.size) Double.NaN else arr[k.toInt()]

    /** The song's level (dB against its loudness) `x` seconds into it, near its end. */
    private fun tailAt(t: Song, x: Double): Double {
        val e = t.edges!!
        if (x >= e.end) return -70.0
        val tail = e.tail
        if (tail != null && tail.isNotEmpty()) {
            val k = Math.floor((x - (e.end - tail.size * EDGE_STEP)) / EDGE_STEP)
            return at(tail, k.coerceIn(0.0, tail.lastIndex.toDouble()))
        }
        // Measured before the envelopes were: full until `out`, then down to -30 dB at the end.
        return if (x < e.out) 0.0 else -30 * (x - e.out) / Math.max(.05, e.end - e.out)
    }

    /** The song's level `y` seconds after its sound starts. */
    private fun headAt(t: Song, y: Double): Double {
        val e = t.edges
        if (y < 0) return -70.0
        if (e == null) return 0.0
        val head = e.head
        if (head != null && head.isNotEmpty()) return at(head, Math.min((head.size - 1).toDouble(), Math.floor(y / EDGE_STEP)))
        return if (y < e.rise) -10.0 else 0.0
    }

    /** The end of the last moment the old song is at or above `db`, scanning back from its end. */
    private fun lastAbove(t: Song, db: Double): Double {
        val e = t.edges!!
        val tail = e.tail
        val n = if (tail != null && tail.isNotEmpty()) e.end - tail.size * EDGE_STEP else e.out - 1
        var x = e.end - EDGE_STEP
        while (x >= n) {
            if (tailAt(t, x + EDGE_STEP / 2) >= db) return Math.min(e.end, x + EDGE_STEP)
            x -= EDGE_STEP
        }
        return n
    }

    /** The middle level of a song's loud parts in an envelope (dB against its loudness), 0 if none. */
    private fun bodyOf(env: DoubleArray?): Double {
        val loud = (env ?: DoubleArray(0)).filter { it >= FULL }.sorted()
        return if (loud.isNotEmpty()) loud[loud.size / 2] else 0.0
    }

    /** When the new song first reaches full, seconds after its sound starts (its rise if not measured). */
    private fun arrivalOf(t: Song): Double {
        val e = t.edges ?: return 0.0
        val head = e.head
        if (head != null && head.isNotEmpty()) { val k = head.indexOfFirst { it >= FULL }; return if (k < 0) e.rise else k * EDGE_STEP }
        return e.rise
    }

    /** The same level the chain gives the song (`level` is on/off, `target` its Quiet/Normal/Loud level). */
    private fun gainOf(t: Song, level: Boolean, target: Double, crest: Double): Double =
        if (level) Leveling.cap(Leveling.gain(t.loud, target), t.peakDb, t.loud?.plus(crest)) else 0.0
    private fun pw(db: Double): Double = StrictMath.pow(10.0, db / 10)

    /** Closest non-decreasing sequence (pool adjacent violators), in doubles. */
    private fun rising(y: DoubleArray): DoubleArray {
        val v = DoubleArray(y.size)
        val n = IntArray(y.size)
        var m = 0
        for (x in y) {
            v[m] = x; n[m] = 1; m++
            while (m > 1 && v[m - 2] > v[m - 1]) {
                val b = v[m - 1]; val nb = n[m - 1]; val a = v[m - 2]; val na = n[m - 2]
                m -= 2
                v[m] = (a * na + b * nb) / (na + nb); n[m] = na + nb; m++
            }
        }
        val out = DoubleArray(y.size)
        var i = 0
        for (j in 0 until m) repeat(n[j]) { out[i++] = v[j] }
        return out
    }

    /** Moving average over `w` points (a monotone curve stays monotone), summed in doubles, kept as float32. */
    private fun soften(y: FloatArray, w: Int): FloatArray {
        if (w < 2) return y
        val out = FloatArray(y.size)
        val h = w / 2
        for (i in y.indices) {
            var s = 0.0
            var c = 0
            for (k in Math.max(0, i - h)..Math.min(y.size - 1, i + h)) { s += y[k].toDouble(); c++ }
            out[i] = (s / c).toFloat()
        }
        return out
    }

    /**
     * Both gain curves over [s, s + span] (old song time): the old one at 1 until
     * `land`, then a quarter cosine to 0 at `stop`; the new one solved from both
     * envelopes so the sum follows the level line.
     */
    private fun curves(a: Song, b: Song, s: Double, land: Double, stop: Double, span: Double, offset: Double, level: Boolean, target: Double, crest: Double, ramp: Double): Pair<FloatArray, FloatArray> {
        val n = Math.max(3, (Math.round(span / DT) + 1).toInt())
        val dt = span / (n - 1)
        val la = a.loud ?: TARGET
        val lb = b.loud ?: TARGET
        val levelA = la + gainOf(a, level, target, crest)
        val levelB = lb + gainOf(b, level, target, crest)
        val ra = levelA + bodyOf(a.edges?.tail)
        val rb = levelB + bodyOf(b.edges?.head)
        val ga = FloatArray(n)
        val gb = FloatArray(n)
        val pa = DoubleArray(n)
        val pb = DoubleArray(n)
        val r = DoubleArray(n)
        val startB = b.edges?.inAt ?: 0.0
        for (i in 0 until n) {
            val x = s + i * dt
            ga[i] = (if (x <= land) 1.0 else if (x >= stop) 0.0 else StrictMath.cos(((x - land) / (stop - land)) * Math.PI / 2)).toFloat()
            pa[i] = pw(levelA + tailAt(a, x))
            pb[i] = pw(levelB + headAt(b, offset - startB + (x - s)))
            r[i] = ra + (rb - ra) * Math.min(1.0, (x - s) / Math.max(DT, stop - s))
        }
        // As loud as the old one leaves room for, up to LIMIT over the line (so a
        // quiet intro can be heard under the old song's last moment), never down again.
        // Only the old song's presence holds it back: from `land` on it is at full, its own dynamics untouched.
        val want = DoubleArray(n) { i ->
            if (s + i * dt >= land) 1.0
            else { val g = ga[i].toDouble(); Math.sqrt(Math.max(0.0, Math.min(1.0, (pw(r[i] + LIMIT) - g * g * pa[i]) / pb[i]))) }
        }
        val w = Math.round(Math.min(.15, span / 8) / dt).toInt()
        val rose = rising(want)
        val g = soften(FloatArray(n) { rose[it].toFloat() }, w)
        // In no faster than `ramp` seconds (20 ms at least: no click as it starts), at 1 by the end.
        val rn = Math.max(2, Math.round(Math.max(.02, ramp) / dt).toInt())
        for (i in 0 until n) gb[i] = if (i < rn) Math.min(g[i].toDouble(), StrictMath.sin((i.toDouble() / rn) * Math.PI / 2)).toFloat() else g[i]
        for (i in n - 2 downTo 1) gb[i] = Math.max(gb[i].toDouble(), gb[i+1] - dt / .08).toFloat()
        gb[n - 1] = 1f
        return ga to gb
    }

    // Score the level hole around each possible landing, as in app/blend.js.
    private fun fadeStart(a: Song, b: Song, land: Double, earliest: Double, preferred: Double, toBeat: Double, period: Double?, locked: Boolean): Double {
        val available = land - earliest
        val step = Math.max(.05, period ?: .125)
        var best = Math.min(available, preferred)
        var cost = Double.POSITIVE_INFINITY
        var lead = Math.max(0.0, toBeat)
        while (lead <= available + 1e-6) {
            if (lead >= .45) {
                var loss = .35 * Math.abs(lead - preferred)
                var x = -.875
                while (x <= .375) {
                    val old = tailAt(a, land + x)
                    val incoming = headAt(b, lead + x)
                    loss += Math.max(0.0, -9 - Math.max(old, incoming))
                    x += EDGE_STEP
                }
                if (!locked) loss += 1.8 * Math.max(0.0, lead - toBeat - .5)
                if (loss < cost) { cost = loss; best = lead }
            }
            lead += step
        }
        return Math.max(earliest, land - best)
    }

    /**
     * The plan for handing over from `a` (playing) to `b` (next), in `a`'s time
     * (see Plan). `level` is Even out loudness (both songs at the same level),
     * `target` its level, `duration` `a`'s length when neither its edges nor its
     * track know it. Null when `a`'s length is not known at all.
     */
    fun plan(a: Song, b: Song, level: Boolean = true, target: Double = TARGET, duration: Double? = null, crest: Double = Leveling.CREST): Plan? {
        val o = a.edges
        val end = truthy(o?.end) ?: truthy(a.duration) ?: truthy(duration) ?: return null
        if (end <= 0 || !end.isFinite()) return null
        val offset = truthy(b.edges?.inAt) ?: 0.0
        if (o == null) {
            // Not measured (a found song): a plain 6 s blend, as before.
            val at = Math.max(0.0, end - 6)
            return Plan("plain", at, end, end, end, offset, end - at, (end - at) * .5, .3, null, null, null, null, null)
        }
        val pa = truthy(beatOf(a)) // JS `pa || .5`, `if (pa)`: a 0 beat counts as none
        val pb = truthy(beatOf(b))
        val both = pa != null && pb != null
        val ratio = if (pa != null && pb != null) Math.max(pa,pb) / Math.min(pa,pb) else 0.0
        val locked = both && (ratio <= 1.045 || Math.abs(ratio - 2) <= .09)
        // Preserve a quiet passage even when its loudest bin is below FULL.
        val strongest = o.tail?.maxOrNull() ?: 0.0
        val reference = if (strongest < FULL) strongest else 0.0
        val tFull = Math.max(o.inAt, lastAbove(a, FULL + reference))
        val tGone = lastAbove(a, GONE + reference)
        val fade = tGone - tFull >= 2.5
        // How long the new song takes from its first sound to its first strong beat.
        val arrive = arrivalOf(b)
        val toBeat = if (pb != null) nextBeat(b, offset + arrive) - offset else arrive
        val kind: String
        var land: Double
        var s: Double
        var stop: Double
        if (fade) {
            kind = "fade"
            land = Math.min(end, lastAbove(a, QUIET + reference))
            if (pa != null) { val g = nextBeat(a, land - pa / 2); if (g <= end) land = g }
            val earliest = Math.max(end - MAX_FADE, o.inAt)
            land = Math.max(land, earliest)
            val preferred = maxOf(.5, toBeat, Math.min(land - tFull, if (locked) 8.0 else 2.0))
            s = fadeStart(a, b, land, earliest, preferred, toBeat, pb, locked)
            stop = Math.min(end, land + 4)
        } else {
            val ring = end - tFull
            kind = if (ring < .4) "cut" else "ring"
            if (kind == "cut") {
                land = end
                // On the grid when a beat of the old song is that close.
                if (pa != null) { val g = nextBeat(a, end - .08); if (g <= end) land = g }
            } else {
                land = Math.min(end, tFull + .5)
                if (pa != null) { val g = nextBeat(a, tFull + .25); if (g <= tFull + 1.2) land = Math.min(end, g) }
            }
            if (kind == "ring" && tailAt(a, tFull + .125) < -16 + reference && headAt(b, 0.0) >= FULL)
                land = Math.min(land, tFull + .04)
            land = Math.max(o.inAt, land)
            val soft = (b.edges?.head?.size ?: 0) > 0 && arrive > MAX_HIT
            val pre = Math.max(0.0, Math.min(if (soft) 6.0 else MAX_HIT, toBeat))
            s = Math.max(o.inAt, land - pre)
            stop = if (kind == "cut") Math.max(end, land) + .02 else Math.min(end, land + 1)
        }
        stop = Math.max(stop, land + .02)
        val span = Math.max(stop, land + .05) - s
        // A fade brings the new song up over most of the way to `land`; a hit joins at once.
        val ramp = if (kind == "fade") Math.min(4.0, Math.max(.5, (land - s) * .6)) else Math.max(.02, Math.min(1.2, (land - s) * .65))
        val (out, inn) = curves(a, b, s, land, stop, span, offset, level, target, crest, ramp)
        val hold = Math.max(0, out.indexOfFirst { it.toDouble() < .97 }).toDouble() / out.size
        val swap = if (locked && land - s >= .3) land - s else null
        // A hit's last moment rings on into the reverb: send it from a beat before.
        val echoAt = if (kind != "fade") Math.max(o.inAt, Math.min(s, tFull - Math.max(.5, pa ?: .5) - .25)) else null
        return Plan(kind, s, end, stop, land, offset, span, span, hold, swap, out, inn, echoAt, tFull)
    }

    /**
     * plan() with each deck at its own speed (pitch following): `a` plays at
     * `speedA`, `b` at `speedB` (0.5 to 1.5). Both songs are first turned into
     * wall clock time (every edge time divided by its speed, the beat grid
     * scaled, the 0.25 s envelopes resampled to 0.25 s of wall time), the plan is
     * made there, and its times are given back where the player needs them:
     * `at`, `end`, `stop`, `land`, `echoAt` and `last` in `a`'s song time,
     * `offset` in `b`'s song time, `outDur`, `inDur`, `swap` and the curves in
     * wall seconds (the curves' points evenly over `outDur`). `duration` is
     * `a`'s length in its song time. At speed 1 for both it is plan() exactly.
     * With a clear beat in both songs, a landing on both grids lands on both
     * grids in wall time too, as both grids were scaled.
     */
    fun planAt(a: Song, b: Song, speedA: Double, speedB: Double, level: Boolean = true, target: Double = TARGET, duration: Double? = null, crest: Double = Leveling.CREST): Plan? {
        val p = plan(wall(a, speedA), wall(b, speedB), level, target, duration?.let { it / speedA }, crest) ?: return null
        if (speedA == 1.0 && speedB == 1.0) return p
        return Plan(
            p.kind, p.at * speedA, p.end * speedA, p.stop * speedA, p.land * speedA, p.offset * speedB,
            p.outDur, p.inDur, p.hold, p.swap, p.out, p.inn, p.echoAt?.let { it * speedA }, p.last?.let { it * speedA },
        )
    }

    /** A song as heard at `speed`: its times in wall clock seconds. */
    internal fun wall(t: Song, speed: Double): Song {
        if (speed == 1.0) return t
        val e = t.edges?.let { e ->
            Edges(e.inAt / speed, e.end / speed, e.out / speed, e.rise / speed, e.last?.let { it / speed }, e.head?.let { resample(it, speed) }, e.tail?.let { resample(it.reversedArray(), speed).reversedArray() })
        }
        val f = t.feel?.let { f -> Feel(f.bpm?.let { it * speed }, f.beat?.let { it / speed }, f.pulse) }
        return Song(t.loud, t.duration?.let { it / speed }, e, f, t.peakDb)
    }

    /**
     * An envelope in 0.25 s steps of song time, counted from its anchor (`in`
     * for the head; the tail is passed reversed, counted back from `end`), as
     * 0.25 s steps of wall time at `speed`: each wall step reads the song's
     * level at its middle, between the two nearest steps' middles.
     */
    private fun resample(v: DoubleArray, speed: Double): DoubleArray {
        if (v.isEmpty()) return v
        val m = Math.max(1, Math.round(v.size / speed).toInt())
        return DoubleArray(m) { j ->
            val u = Math.min((v.size - 1).toDouble(), Math.max(0.0, (j + .5) * speed - .5))
            val k = Math.floor(u).toInt()
            val f = u - k
            if (f == 0.0 || k + 1 >= v.size) v[k] else v[k] * (1 - f) + v[k + 1] * f
        }
    }
}
