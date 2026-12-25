package app.still.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC
import androidx.core.content.ContextCompat
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.sign

/** The phone's media stream, independent of deck fades, song gain and the remote volume panel. */
internal class PhoneVolume(private val app: Context, private val changed: (Int?) -> Unit) : BroadcastReceiver() {
    private val audio = app.getSystemService(AudioManager::class.java)

    init {
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION").apply {
            addAction("android.media.STREAM_MUTE_CHANGED_ACTION")
        }
        ContextCompat.registerReceiver(app, this, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun close() = app.unregisterReceiver(this)

    // Always read Android's actual level. A broadcast can also be for another stream,
    // or arrive after the report for the command that caused it.
    private var reported: Double? = null
    private var observed = level()
    override fun onReceive(context: Context, intent: Intent) {
        val current = level()
        if (current != reported || current != observed) notifyChange(current)
    }

    // Only show a hint for an actual media level change. Reporting to home
    // is debounced separately and can lag several presses behind the UI.
    private fun notifyChange(current: Double?) {
        val previous = observed
        observed = current
        // Every change of the media stream, whoever made it (the keys, a command from another device): what it says
        // about the song that plays is Touches' to judge.
        if (current != previous) Touches.volume(previous, current)
        changed(current?.takeUnless { it == previous }?.let { (it * 100).roundToInt() })
    }

    private fun maximum() = if (audio.isVolumeFixed) 0 else audio.getStreamMaxVolume(STREAM_MUSIC)
    private fun index() = if (audio.isStreamMute(STREAM_MUSIC)) 0 else audio.getStreamVolume(STREAM_MUSIC)
    private fun level(): Double? {
        val max = maximum()
        return if (max > 0) index().coerceIn(0, max).toDouble() / max else null
    }

    fun snapshot() = level().also { reported = it }

    fun command(d: JSONObject) {
        fun number(key: String) = (d.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }
        val max = maximum()
        val value = number("value")
        val target = if (value != null) {
            (value.coerceIn(0.0, 1.0) * max).roundToInt()
        } else {
            val step = number("step")?.coerceIn(-1.0, 1.0) ?: return
            // A small turn of the crown should still move one Android index.
            val delta = (step * max).roundToInt()
            index() + if (delta == 0) step.sign.toInt() else delta
        }
        if (max > 0) {
            try {
                audio.setStreamVolume(STREAM_MUSIC, target.coerceIn(0, max), 0)
            } catch (_: SecurityException) {
                // Android can refuse a change under Do Not Disturb.
            }
        }
        // Even a refused or clamped adjustment gets an answer.
        notifyChange(level())
    }
}
