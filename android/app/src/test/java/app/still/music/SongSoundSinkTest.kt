package app.still.music

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A song's own sound through the player's real audio path: the very audio
 * sink PlaybackService gives ExoPlayer (PlaybackService.soundSink, a
 * DefaultAudioSink with SongSoundProcessor in it), fed 16 bit PCM the way
 * the audio renderer feeds it, read back from Android's AudioTrack (what
 * would reach the speaker).
 */
@RunWith(AndroidJUnit4::class)
class SongSoundSinkTest {
    private val rate = 44100
    private val written = ByteArrayOutputStream()
    private val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> synchronized(written) { written.write(bytes) } }
    private var pts = 0L
    /** DefaultAudioSink fades a fresh AudioTrack in over its first 20 ms (maybeRampUpVolume); compared after it. */
    private val RAMP = 2048

    @Before fun setUp() {
        // Room for 0.75 s in the AudioTrack (Robolectric's never plays, so what fits is what is heard).
        ShadowAudioTrack.setMinBufferSize(rate * 4)
        ShadowAudioTrack.addAudioDataListener(listener)
        SongSound.index(emptyList())
        SongSound.settle()
    }

    @After fun tearDown() { ShadowAudioTrack.removeAudioDataListener(listener); SongSound.index(emptyList()); SongSound.settle() }

    private fun song(id: String, adjust: JSONObject? = null) = Track(JSONObject().put("id", id).put("title", id).put("artist", "Test").apply { if (adjust != null) put("adjust", adjust) })

    private fun sink(id: String): AudioSink {
        val sink = PlaybackService.soundSink(ApplicationProvider.getApplicationContext())
        val tl = SinglePeriodTimeline(10_000_000, true, false, false, null, MediaItem.Builder().setMediaId(id).build())
        val fmt = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setChannelCount(2).setSampleRate(rate).build()
        sink.configure(AudioSink.AudioSinkConfig.Builder(fmt).setTimeline(tl).setMediaPeriodId(MediaSource.MediaPeriodId(tl.getUidOfPeriod(0))).build())
        sink.play()
        return sink
    }

    /** n frames of the same 1 kHz tone on both sides, as the decoder hands them over. */
    private fun tone(n: Int, from: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until n) { val v = Math.round(0.5 * sin(2 * PI * 1000 * (from + i) / rate) * 32767).toShort(); b.putShort(v); b.putShort(v) }
        b.flip()
        return b
    }

    private var frames = 0
    /** Hands `n` frames to the sink in decoder sized pieces (1024 frames). */
    private fun feed(sink: AudioSink, n: Int) {
        var left = n
        while (left > 0) {
            val k = minOf(1024, left)
            val b = tone(k, frames)
            var tries = 0
            while (!sink.handleBuffer(b, pts, 1)) { if (++tries > 50) error("the sink took no more after ${frames} frames") }
            pts += k * 1_000_000L / rate; frames += k; left -= k
        }
    }

    /** What reached the AudioTrack, as left and right. */
    private fun heard(): Pair<FloatArray, FloatArray> {
        val bytes = synchronized(written) { written.toByteArray() }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        val n = bytes.size / 4
        return FloatArray(n) { bb.getShort(it * 4) / 32768f } to FloatArray(n) { bb.getShort(it * 4 + 2) / 32768f }
    }

    private fun rms(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { (x[it] * x[it]).toDouble() } / (to - from)).toFloat()

    @Test fun aKeptSoundIsHeardFromTheSongsFirstSample() {
        SongSound.index(listOf(song("a", Adjust(pan = -1f, at = 5).toJson())))
        val s = sink("a")
        feed(s, 8192)
        val (l, r) = heard()
        assertTrue("the AudioTrack got ${l.size} frames", l.size >= 4096)
        // Balance hard left: the right side is silent from the very first sample, the left as it was.
        for (i in 0 until 4096) assertEquals("frame $i", 0f, r[i], 0f)
        assertEquals(0.5f / sqrt(2f), rms(l, RAMP, 4096), 0.002f)
    }

    @Test fun aSliderIsHeardWhileItMoves() {
        SongSound.index(listOf(song("a")))
        val s = sink("a")
        feed(s, 8192)
        // The finger moves Balance to the left (the sheet's SongSound.live): the next buffers are already turned.
        SongSound.live("a", Adjust(pan = -1f))
        feed(s, 8192)
        val (l, r) = heard()
        assertTrue(l.size >= 16384)
        assertEquals(0.5f / sqrt(2f), rms(r, RAMP, 8192), 0.002f)
        // Within the 50 ms glide (2205 frames) the right side is gone.
        assertEquals(0f, rms(r, 8192 + 2300, 16384), 0.0005f)
        assertEquals(0.5f / sqrt(2f), rms(l, 8192, 16384), 0.002f)
    }

    @Test fun aFlatEqualizerPassesEverySampleUntouched() {
        SongSound.index(listOf(song("a", JSONObject().put("eq", org.json.JSONArray(listOf(0, 0, 0, 0, 0, 0))).put("at", 5))))
        val s = sink("a")
        feed(s, 8192)
        val (l, r) = heard()
        val bytes = tone(8192, 0)
        for (i in RAMP until 8192) {
            val v = bytes.getShort(i * 4) / 32768f
            assertEquals("frame $i", v, l[i], 0f); assertEquals("frame $i", v, r[i], 0f)
        }
    }

    @Test fun anEqualizerBoostIsHeard() {
        // +6 dB at 1 kHz, less the 60 % headroom: 2.4 dB louder.
        SongSound.index(listOf(song("a", Adjust(eq = listOf(0f, 0f, 0f, 6f, 0f, 0f), at = 5).toJson())))
        val s = sink("a")
        feed(s, 16384)
        val (l, _) = heard()
        val db = 20 * kotlin.math.log10(rms(l, 4096, 16384) / (0.5f / sqrt(2f)))
        assertEquals(2.4f, db, 0.1f)
    }
}
