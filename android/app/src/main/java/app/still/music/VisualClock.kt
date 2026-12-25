package app.still.music

/**
 * Song time for the drawings on one playing deck. With a full audio buffer ExoPlayer
 * can leave currentPosition unchanged for a second. Count from the renderer's sample
 * time, even on the first frame after opening the player or waking the screen.
 *
 * Only [renderedAtMs] is written on the playback thread. The main thread reads the
 * clock while playing and resets it on a pause, buffering, seek or track change.
 */
internal class VisualClock {
    @Volatile var renderedAtMs = -1L
    private var startMs = -1L
    private var parked = -1L
    private var lastReading = -1L
    private var lastSample = -1L
    private var lastFrame = 0L
    private var position = 0.0
    private var lastShown = 0L

    fun reset(nowMs: Long, waitingAt: Long = -1L) {
        parked = waitingAt
        startMs = nowMs
        lastReading = -1L
        lastShown = 0L
    }

    fun positionMs(reading: Long, speed: Float, nowMs: Long): Long {
        // Ready can precede the first audible frame by the output queue's
        // entire latency. Only extrapolate after the playback head moves.
        if (reading == parked) return reading
        parked = -1L
        val sample = renderedAtMs
        val first = lastReading < 0
        // A position can change just before render publishes its timestamp. In that
        // case keep running for one frame instead of pairing it with the old time.
        if (first || (reading != lastReading && sample != lastSample)) {
            val at = maxOf(startMs, sample).takeIf { it >= 0 } ?: nowMs
            position = reading + (nowMs - at).coerceAtLeast(0) * speed.toDouble()
            lastReading = reading
            lastSample = sample
        } else {
            position += (nowMs - lastFrame) * speed.toDouble()
        }
        lastFrame = nowMs
        return position.toLong().coerceAtLeast(lastShown).also { lastShown = it }
    }
}
