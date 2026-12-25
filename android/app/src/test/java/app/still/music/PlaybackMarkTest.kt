package app.still.music

import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
@Config(shadows = [PlaybackMarkTest.Speaker::class])
class PlaybackMarkTest {
    // Robolectric normally accepts the whole file instantly and reports all those
    // frames as played. Model a 600 ms output buffer and a moving hardware head.
    // Nothing above AudioTrack is replaced, including Media3's clock and renderer.
    @Implements(AudioTrack::class)
    class Speaker : ShadowAudioTrack() {
        companion object {
            @Volatile var head = 0
            @Volatile var startMs: Long? = null
            @Volatile var timestamps = 0
            // Handoff fixture only. Each new sink (including a seek) gets
            // its own delayed presentation head and time-coded PCM.
            @Volatile var delayMs: Long? = null
            @Volatile var output: Speaker? = null
        }

        // A replacement track can receive PCM before play(). Using the old
        // track's clock here would let it prefill seconds beyond the buffer.
        private var sinkStartMs: Long? = null
        private var pausedAtMs: Long? = null

        @Synchronized @Implementation override fun getPlaybackHeadPosition(): Int {
            // The cover and level tests supply a scheduled start or a manual head.
            val start = if (delayMs == null) {
                startMs ?: return head
            } else {
                sinkStartMs ?: return 0
            }
            val now = pausedAtMs ?: SystemClock.elapsedRealtime()
            return ((now - start).coerceAtLeast(0) * 48).toInt()
        }

        @Synchronized @Implementation fun getTimestamp(timestamp: AudioTimestamp): Boolean {
            if (delayMs == null && startMs == null) return false
            if (pausedAtMs != null) return false
            timestamp.framePosition = getPlaybackHeadPosition().toLong()
            timestamp.nanoTime = System.nanoTime()
            if (timestamp.framePosition == 0L) return false
            timestamps++
            return true
        }

        @Synchronized @Implementation fun native_start() {
            val delay = delayMs ?: return
            val now = SystemClock.elapsedRealtime()
            val start = sinkStartMs
            if (start == null) sinkStartMs = now + delay
            else pausedAtMs?.let { sinkStartMs = start + (now - it) }
            pausedAtMs = null
            output = this
        }

        @Synchronized @Implementation fun native_pause() {
            if (sinkStartMs != null && pausedAtMs == null) pausedAtMs = SystemClock.elapsedRealtime()
        }

        @Synchronized @Implementation override fun flush() {
            super.flush()
            if (delayMs != null) {
                sinkStartMs = null
                pausedAtMs = null
                written = 0
            }
        }

        // Check the retained frame range and read under the same lock as writes.
        private val codes by lazy { ShortArray(48000 * 12) }
        @Synchronized fun code(atFrame: Int? = null): Int {
            val frame = atFrame ?: getPlaybackHeadPosition()
            val end = written / 4
            if (frame <= 0 || frame >= end || frame < end - codes.size) return -1
            return codes[frame % codes.size].toInt() and 0xffff
        }

        private var written = 0
        @Synchronized @Implementation override fun native_write_native_bytes(data: ByteBuffer, offset: Int, size: Int, format: Int, blocking: Boolean): Int {
            val n = minOf(size, (getPlaybackHeadPosition() + 28800) * 4 - written)
            if (n <= 0) return 0
            val accepted = super.native_write_native_bytes(data, offset, n, format, blocking)
            if (accepted <= 0) return accepted
            if (delayMs != null) {
                val samples = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until accepted step 4) codes[((written + i) / 4) % codes.size] = samples.getShort(offset + i)
            }
            written += accepted
            return accepted
        }
        @Implementation override fun native_write_native_bytes(data: Any, offset: Int, size: Int, format: Int, blocking: Boolean): Int =
            native_write_native_bytes(data as ByteBuffer, offset, size, format, blocking)
    }

    private val rate = 48000

    private fun withSink(test: (AudioTrack) -> Unit) {
        val track = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder()
            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(28800 * 4).build()
        Speaker.delayMs = 180
        try {
            test(track)
        } finally {
            track.release()
            Speaker.delayMs = null
            Speaker.startMs = null
            Speaker.output = null
        }
    }

    @Test fun handoffResumeKeepsThePausedHeadUntilFlush() = withSink { track ->
        track.play()
        SystemClock.sleep(180 + 240)
        assertEquals(240 * 48, track.playbackHeadPosition)
        track.pause()
        SystemClock.sleep(360)
        assertEquals(240 * 48, track.playbackHeadPosition)
        track.play()
        SystemClock.sleep(1)
        assertEquals(241 * 48, track.playbackHeadPosition)
        track.play()
        assertEquals(241 * 48, track.playbackHeadPosition)
        track.pause()
        track.flush()
        assertEquals(0, track.playbackHeadPosition)
        track.play()
        SystemClock.sleep(180)
        assertEquals(0, track.playbackHeadPosition)
        SystemClock.sleep(1)
        assertEquals(48, track.playbackHeadPosition)
    }

    @Test fun handoffPrerollCannotInheritThePreviousHead() = withSink { old ->
        old.play()
        SystemClock.sleep(17000)
        old.pause()
        withSink { next ->
            val data = ByteBuffer.allocateDirect(rate * 13 * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(rate * 13) { data.putInt(21555 + it / 48) }
            data.flip()
            val accepted = next.write(data, data.remaining(), AudioTrack.WRITE_NON_BLOCKING)
            next.play()
            SystemClock.sleep(181)
            assertEquals("accepted ${accepted / 192} ms", 21556, Speaker.output!!.code())
            assertEquals(600 * 192, accepted)

            // Fill the ring past the first second, then check both edges.
            SystemClock.sleep(12400)
            assertEquals(data.remaining(), next.write(data, data.remaining(), AudioTrack.WRITE_NON_BLOCKING))
            val sink = Speaker.output!!
            assertEquals(-1, sink.code(rate - 1))
            assertEquals(22555, sink.code(rate))
            assertEquals(33556, sink.code(12001 * 48))
            assertEquals(-1, sink.code(rate * 13))
            assertEquals(33956, sink.code())
            next.pause()
            SystemClock.sleep(500)
            next.play()
            SystemClock.sleep(1)
            assertEquals(33957, sink.code())
            next.pause()
            next.flush()
            assertEquals(-1, sink.code(rate))
        }
    }

    private fun clicks(): File {
        val bytes = rate * 3 * 4
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        repeat(rate * 3) { i ->
            val t = i.toDouble() / rate
            val k = hits.lastOrNull { it <= i / 48 } ?: -1000
            val offset = (i - k * 48) / 48000.0
            val v = if (offset < .08) (27000 * sin(2 * PI * 70 * t) * sin(PI * offset / .08)).toInt() else 0
            b.putShort(v.toShort()).putShort(v.toShort())
        }
        return File(StillMusicApp.instance.cacheDir, "clicks.wav").apply { writeBytes(b.array()) }
    }

    private val hits = listOf(350, 1130, 2170)

    @Test fun homeOpenedAfterPrerollStillFollowsEveryAudibleHit() {
        Fixtures.load()
        Connect.reset()
        LiveLevels.resetForTest()
        val bytes = ByteArrayOutputStream()
        Speaker.head = 0
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, data, _ -> bytes.write(data) }
        ShadowAudioTrack.addAudioDataListener(listener)
        ShadowAudioTrack.setMinBufferSize(rate / 4)
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val deck = controller.get().cur!!
            val p = deck.player
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            assertEquals(2, LiveLevels.decks)
            for (d in controller.get().decks) assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
                d.player.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode)
            val bass = mutableMapOf<Int, Float>()
            val treble = mutableMapOf<Int, Float>()
            p.setMediaItem(MediaItem.Builder().setMediaId("clicks").setUri(Uri.fromFile(clicks())).build())
            p.prepare()
            p.play()
            var start = 0L
            var ms = 0
            for (step in 0..500) {
                main.idleFor(Duration.ofMillis(16))
                Thread.sleep(3)
                p.playerError?.let { throw it }
                if (!p.isPlaying) {
                    if (p.playbackState == Player.STATE_ENDED) break
                    continue
                }
                if (ms == 0) {
                    if (bytes.size() < rate * 4 * 3 / 5) continue
                    // First hit has already passed through all four processors.
                    assertEquals(0, LiveLevels.watching)
                    start = System.nanoTime()
                    LiveLevels.watch(60f)
                }
                LiveLevels.frame(SystemClock.elapsedRealtimeNanos())
                bass[ms] = LiveLevels.mark(0)
                treble[ms] = LiveLevels.mark(4)
                // The playback head uses elapsedRealtime and the timestamp tracker
                // also uses nanoTime, which Robolectric leaves on real time.
                ms += 16
                Thread.sleep((ms - (System.nanoTime() - start) / 1000000).coerceAtLeast(0))
                Speaker.head = ms * 48
                if (ms > 2850) break
            }
            assertTrue("played $ms ms", ms > 2750)
            val output = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            for (hit in hits) {
                val peak = bass.filterKeys { it in hit..hit + 135 }.maxOf { it.value }
                val quiet = bass.filterKeys { it in hit - 100 until hit }.maxOf { it.value }
                val high = treble.filterKeys { it in hit..hit + 135 }.maxOf { it.value }
                println("Hit at $hit ms: bass $quiet to $peak, treble $high")
                assertTrue("no hit at AudioTrack", (hit * 48 until (hit + 80) * 48).any { abs(output.getShort(it * 4).toInt()) > 12000 })
                assertTrue("silent before hit", ((hit - 100) * 48 until hit * 48).all { output.getShort(it * 4).toInt() == 0 })
                assertTrue("bass at $hit ms: $bass", peak > .85f && quiet < .55f)
                assertTrue("treble at $hit ms: $treble", high < .55f)
            }
            LiveLevels.unwatch()
        } finally {
            controller.destroy()
            ShadowAudioTrack.removeAudioDataListener(listener)
            LiveLevels.resetForTest()
            Connect.reset()
        }
    }
}
