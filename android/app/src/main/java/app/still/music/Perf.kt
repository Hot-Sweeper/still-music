package app.still.music

import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos

/**
 * Timing marks in the log (tag StillPerf), read by tools/perf.sh: how long
 * the app takes to start, open a page, answer a keystroke and start a song.
 * A mark costs one clock read; nothing is kept.
 */
object Perf {
    private const val TAG = "StillPerf"
    /** Milliseconds since this process was started by the system. */
    fun sinceStart(): Long = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
    fun log(msg: String) { Log.i(TAG, msg) }
    inline fun <T> time(what: String, block: () -> T): T {
        val t0 = SystemClock.uptimeMillis()
        return block().also { log("$what ${SystemClock.uptimeMillis() - t0}ms") }
    }

    @Volatile private var started: String? = null
    @Volatile private var at = 0L
    /** Something the person did (a tap, a keystroke): timed until end(what). */
    fun start(what: String) { started = what; at = SystemClock.uptimeMillis() }
    fun end(what: String) { if (started == what) { started = null; log("$what ${SystemClock.uptimeMillis() - at}ms") } }
    /** A step on the way to end(what), with the time so far. */
    fun lap(what: String, step: String) { if (started == what) log("$what.$step ${SystemClock.uptimeMillis() - at}ms") }

    @Volatile var firstFrame = false
}

/** Ends the mark `what` once the frame showing this has been drawn. */
@Composable
fun DrawnMark(what: String, key: Any? = Unit) {
    LaunchedEffect(key) { withFrameNanos { }; Perf.end(what) }
}
