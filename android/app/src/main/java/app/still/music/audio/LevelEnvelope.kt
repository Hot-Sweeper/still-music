package app.still.music.audio

import java.util.Base64
import kotlin.math.roundToInt

/**
 * Eight bytes per 60 Hz song frame. Apply the local follower once on the
 * analysis worker, so a seek or opening Home midway through a song gives
 * exactly the same heights as listening from the beginning.
 */
internal class LevelEnvelope private constructor(private val data: ByteArray) {
    private val last = data.size / bands - 1

    fun read(seconds: Double, out: FloatArray) {
        val frame = (seconds * HZ).coerceIn(0.0, last.toDouble())
        val i = frame.toInt()
        val f = (frame - i).toFloat()
        val a = i * bands
        val b = minOf(i + 1, last) * bands
        for (k in 0 until bands) {
            val x = data[a + k].toInt() and 255
            val y = data[b + k].toInt() and 255
            out[k] = (x + (y - x) * f) / 255f
        }
    }

    companion object {
        private const val HZ = 60
        private val bands = BandAnalyser.BANDS.size

        /** The kick page's levels.js, as raw band means before the follower. */
        fun parse(encoded: String): LevelEnvelope? {
            if (encoded.isEmpty() || encoded.length > 20 * 60 * HZ * bands * 4 / 3) return null
            val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
            if (bytes.isEmpty() || bytes.size % bands != 0) return null
            val follow = LevelFollower()
            val raw = FloatArray(bands)
            for (p in bytes.indices step bands) {
                for (i in raw.indices) raw[i] = (bytes[p + i].toInt() and 255) / 255f
                follow.step(raw)
                for (i in raw.indices) bytes[p + i] = (follow.now[i] * 255f).roundToInt().toByte()
            }
            return LevelEnvelope(bytes)
        }
    }
}
