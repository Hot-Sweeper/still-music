package app.still.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import app.still.music.audio.LevelTap
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Compare every mark and row bar against app.js vizFrame for three seconds of music and one of pause.
 * The fixture columns are Hz, frame, then five mark scales and three visible row heights in thousandths.
 */
class LiveMarkParityTest {
    @After fun reset() = LiveLevels.resetForTest()

    // PCM16 drum loop from android/tools/mark-reference.mjs.
    private val rate = 48000
    private fun drumLoop(): ByteBuffer {
        val pcm = ByteBuffer.allocateDirect(3 * rate * 2).order(ByteOrder.nativeOrder())
        var seed = 7
        repeat(3 * rate) { i ->
            seed = seed * 1664525 + 1013904223
            val noise = seed.toUInt().toDouble() / 2147483648 - 1
            val t = (i % rate).toDouble() / rate
            val k = t % .5
            val kick = .65 * exp(-24 * k) * sin(2 * PI * 68 * k)
            val hat = .24 * exp(-110 * (t % .25))
            val snare = if (t >= .5) .32 * exp(-30 * k) else 0.0
            pcm.putShort((30000 * (kick + noise * (hat + snare))).roundToInt().toShort())
        }
        pcm.flip()
        return pcm
    }

    @Test fun desktopHeightsAt60Hz() = compare(60)
    @Test fun desktopHeightsAt120Hz() = compare(120)

    @Test fun truncatedPlayerMillisecondsKeepEveryHop() = compare(120, truncate = true)

    private fun compare(hz: Int, truncate: Boolean = false) {
        LiveLevels.resetForTest()
        LiveLevels.watch(hz.toFloat())
        val tap = LevelTap()
        tap.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        tap.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(0L).build())
        val clock = VisualClock().apply { renderedAtMs = 0 }
        var ms = 0L
        var playing = true
        LiveLevels.add(LiveLevels.Source(tap.ring, { playing }, { clock.positionMs(0, 1f, ms) }))
        val pcm = drumLoop()
        val reference = javaClass.getResourceAsStream("/mark-heights.tsv")!!.bufferedReader().readLines()
            .filter { it.startsWith("$hz\t") }
        var worst = 0f
        var rows = 0f
        for (i in 1..4 * hz) {
            if (i == 3 * hz + 1) { playing = false; LiveLevels.unwatch() }
            // Sink works a quarter second ahead. The display reads by audible song time.
            if (playing && i % (hz / 4) == 1) {
                pcm.limit(pcm.position() + rate / 4 * 2)
                tap.queueInput(pcm)
                tap.output
            }
            ms = if (truncate) i * 1000L / hz else (i * 1000L + hz - 1) / hz
            LiveLevels.frame(i * 1_000_000_000L / hz)
            val expected = reference[i - 1].split('\t').drop(2).map { it.toFloat() / 1000 }
            for (b in 0..4) worst = max(worst, abs(expected[b] - LiveLevels.mark(b)))
            for (b in 0..2) rows = max(rows, abs(expected[5 + b] - LiveLevels.bar(b)))
        }
        assertTrue("$hz Hz max error: mark $worst, rows $rows", max(worst, rows) < .001f)
    }
}
