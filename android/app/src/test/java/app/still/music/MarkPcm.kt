package app.still.music

import app.still.music.audio.LevelRing
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Two seconds of mono PCM for the drawing and clock tests. */
internal fun LevelRing.tone(vararg frequencies: Int, startUs: Long = 0L, on: (Int) -> Boolean = { true }) {
    val rate = 48000
    val samples = ByteBuffer.allocate(rate * 2 * 4).order(ByteOrder.nativeOrder())
    repeat(rate * 2) { i ->
        val sample = if (!on(i)) 0.0 else frequencies.sumOf { sin(2 * PI * it * i / rate) } / frequencies.size
        samples.putFloat(sample.toFloat())
    }
    begin(null, rate, startUs)
    samples.flip()
    write(samples, 1, true)
}
