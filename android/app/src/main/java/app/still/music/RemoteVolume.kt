package app.still.music

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import kotlin.math.roundToInt

internal const val VOLUME_HINT_MS = 1500L

/** One volume for the system panel, the keys and Now Playing. Main thread only. */
internal object RemoteVolume {
    private val main = Handler(Looper.getMainLooper())
    var controller: android.media.session.MediaController? = null
    private var device: Device? = null
    private var reported: Int? = null
    private var target: Int? = null
    private var lastAudible = 80
    private var busy = false
    private var pending = false
    private var step: Int? = null
    private var nextAt = 0L
    private var generation = 0
    // An older home answers 400. Try it again now and then: the home may have been
    // updated meanwhile, and nobody should have to restart the app for that.
    private var unsupportedAt = 0L
    val unsupported get() = unsupportedAt != 0L && SystemClock.uptimeMillis() - unsupportedAt < RETRY_MS
    private const val RETRY_MS = 30_000L
    private var presses = 0
    private val flush = Runnable { send() }
    // An older echo must not pull the slider back under a finger. If no answer comes,
    // go back to the last level the player actually reported.
    private val settle = Runnable {
        hint = null
        target = null
        Connect.onRouteChanged?.invoke()
    }
    var hint by mutableStateOf<Int?>(null)
        private set
    val level get() = target ?: reported ?: 80

    /** The system volume panel counts in these steps, so one press there is one press here (like Cast). */
    const val STEPS = 16
    val units get() = (level * STEPS / 100.0).roundToInt()
    fun setUnits(units: Int) = set((units.coerceIn(0, STEPS) * 100.0 / STEPS).roundToInt())

    fun sync(owner: Device?, session: JSONObject?) {
        if (owner != device) {
            device = owner
            generation++
            unsupportedAt = 0L
            presses = 0
            main.removeCallbacksAndMessages(null)
            busy = false
            pending = false
            step = null
            nextAt = 0L
            lastAudible = 80
            target = null
            hint = null
        }
        reported = session?.optDouble("volume")?.takeIf { it in 0.0..1.0 }?.let { (it * 100).roundToInt() }
        if (!pending && !busy && target == reported) target = null
    }

    private fun local(direction: Int) {
        StillMusicApp.instance.getSystemService(AudioManager::class.java)
            .adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    fun adjust(direction: Int) {
        if (device == null) return
        if (unsupported) return local(direction)
        presses += direction
        // Until the first volume report, never turn an estimate into an absolute
        // setting. In particular a volume-down press must never make it louder.
        val delta = (direction * 100.0 / STEPS).roundToInt()
        val relative = if (reported == null)
            ((step ?: 0) + delta).coerceIn(-100, 100) else null
        // Known level: move to the next step on the panel's grid, so the panel and the computer agree.
        val next = if (relative == null) ((units + direction).coerceIn(0, STEPS) * 100.0 / STEPS).roundToInt() else level + delta
        change(next, relative)
    }
    fun mute(muted: Boolean) = set(if (muted) 0 else lastAudible)

    fun set(percent: Int) = change(percent, null)

    private fun change(percent: Int, relative: Int?) {
        step = relative
        if (device == null || unsupported) return
        if (level > 0) lastAudible = level
        target = percent.coerceIn(0, 100)
        hint = target.takeIf { relative == null }
        main.removeCallbacks(settle)
        Connect.onRouteChanged?.invoke()
        pending = true
        if (!busy && !main.hasCallbacks(flush)) main.postAtTime(flush, nextAt)
    }

    private fun send() {
        val to = device ?: return
        val value = target ?: return
        val version = generation
        pending = false
        busy = true
        nextAt = SystemClock.uptimeMillis() + 100
        val body = JSONObject().put("action", "volume").put("to", to.id).put("from", Connect.id)
        val sent = presses
        val delta = step
        step = null
        if (delta != null) body.put("step", delta / 100.0) else body.put("value", value / 100.0)
        if (to.run.isNotBlank()) body.put("run", to.run)
        Connect.send("POST", "/api/command", body) done@{ _, error ->
            if (version != generation) return@done
            busy = false
            // An older home cannot route volume. Replay the rocker presses it
            // swallowed, including any coalesced during the request, just once.
            if ((error as? HomeError)?.status == 400) {
                unsupportedAt = SystemClock.uptimeMillis()
                pending = false
                step = null
                val count = presses
                presses = 0
                settle.run()
                repeat(kotlin.math.abs(count)) { local(count.compareTo(0)) }
                return@done
            }
            presses -= sent
            if (pending) main.postAtTime(flush, nextAt)
            else main.postDelayed(settle, VOLUME_HINT_MS)
        }
    }
}
