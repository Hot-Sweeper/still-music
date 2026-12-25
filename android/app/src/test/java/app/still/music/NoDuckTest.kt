package app.still.music

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.audio.BlendJob
import app.still.music.audio.BlendProcessor
import app.still.music.audio.SpaceProcessor
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * December 2026: "the app is dunking the volume if the song gets loud. I don't ever want that."
 * Nothing in the playback path may turn the music down because it got loud: every level is a static
 * gain per song (or a crossfade's planned curve). Android's LoudnessEnhancer did ride the gain (its
 * compressor pulled loud passages down after a quiet song was turned up); it is gone, and a quiet
 * song comes up only as far as its own loudest sample allows.
 */
@RunWith(AndroidJUnit4::class)
class NoDuckTest {
    private val fs = 44100

    /* ------------------------------------------------------------ the math */

    @Test fun aQuietSongComesUpAsFarAsItsPeakAllows() {
        // Wanted +9 dB, loudest sample at -6 dBFS: up 5.5 dB, to -0.5 dBFS.
        assertEquals(5.5, Leveling.cap(9.0, -6.0), 1e-9)
        // Room enough: as far as wanted.
        assertEquals(4.0, Leveling.cap(4.0, -12.0), 1e-9)
        // Already at full scale: not up at all.
        assertEquals(0.0, Leveling.cap(6.0, 0.0), 1e-9)
        assertEquals(0.0, Leveling.cap(6.0, 0.3), 1e-9)
        // Turning down is never held back.
        assertEquals(-7.0, Leveling.cap(-7.0, null), 1e-9)
        assertEquals(-7.0, Leveling.cap(-7.0, -1.0), 1e-9)
    }

    @Test fun onlyAutomaticGainUsesTheEstimatedPeak() {
        assertEquals(0.0, Leveling.room(null), 0.0)
        assertEquals(0.0, Leveling.cap(12.0, null), 0.0)
        assertEquals(2.5, Leveling.songGain(SongLevel(6.0, null, estimate = -3.0), Adjust.NONE), 0.0)
        // Down still works; a Volume set by hand stays as asked.
        assertEquals(-5.0, Leveling.songGain(SongLevel(-5.0, null), Adjust(gain = 0f)), 0.0)
        assertEquals(5.5, Leveling.songGain(SongLevel(6.0, null, estimate = -3.0), Adjust(gain = 3f)), 0.0)
        assertEquals(1.0, Leveling.songGain(SongLevel(-5.0, null), Adjust(gain = 6f)), 0.0)
        // Known: level and Volume together, held under -0.5 dBFS.
        assertEquals(2.5, Leveling.songGain(SongLevel(4.0, -3.0), Adjust(gain = 6f)), 1e-9)
        assertEquals(1.0, Leveling.songGain(SongLevel(-5.0, -3.0), Adjust(gain = 6f)), 1e-9)
    }

    @Test fun aPeakIsKeptPerSongAndFile() {
        val t = Track(JSONObject().put("id", "nd-peak").put("size", 1234))
        Peaks.set(t, null)
        assertNull(Peaks.of(t))
        Peaks.set(t, -4.25)
        assertEquals(-4.25, Peaks.of(t)!!, 1e-6)
        // The same song with a new file is measured anew.
        assertNull(Peaks.of(Track(JSONObject().put("id", "nd-peak").put("size", 999))))
        // Home's absolute peak takes priority over an older local measurement.
        val synced = Track(JSONObject(t.raw.toString()).put("peakDb", -1.2))
        assertEquals(-1.2, Peaks.of(synced)!!, 1e-9)
        Peaks.set(t, Peaks.dbfs(0f))
        assertNull(Peaks.of(t))
        Peaks.set(t, null)
        assertEquals(-6.0, Peaks.dbfs(0.5f), 1e-9)
        assertEquals(-3.0, Peaks.dbfs(0.707f), 1e-9)
    }

    @Test fun guardIsStraightThroughThePeakMarginAndBoundedAboveIt() {
        val knee = 10.0.pow(-Leveling.MARGIN / 20).toFloat()
        for (x in listOf(0f, .1f, -.5f, .8f, knee, -knee)) assertEquals(x, SongSoundProcessor.soft(x), 0f)
        for (x in listOf(.95f, 1f, 2f, 8f, -3f)) {
            val y = SongSoundProcessor.soft(x)
            assertTrue(abs(y) <= 1f && abs(y) > knee && y * x > 0)
        }
    }

    @Test fun noLoudnessEnhancerOrOtherGainRiderAnywhere() {
        val src = File("src/main/java")
        assertTrue("sources at ${src.absolutePath}", src.isDirectory)
        val riders = listOf("LoudnessEnhancer", "DynamicsProcessing", "AutomaticGainControl", "limiter-worklet")
        val hits = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> riders.firstOrNull { it in line && !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") }?.let { "${f.name}:${i + 1}: $it" } }
        }.toList()
        assertTrue("gain riders in the app: $hits", hits.isEmpty())
    }

    /* ------------------------------------------------------------ the sound */

    /** Float stereo, the same on both sides: `n` frames of 1 kHz whose amplitude is `amp(i)`. */
    private fun signal(n: Int, amp: (Int) -> Double) = FloatArray(n) { i -> (amp(i) * sin(2 * PI * 1000.3 * i / fs)).toFloat() }

    private fun buffer(x: FloatArray, from: Int, n: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
        for (i in from until from + n) { b.putFloat(x[i]); b.putFloat(x[i]) }
        b.flip()
        return b
    }

    /** Runs `x` through the processors in a row, in 1024 frame buffers, and returns the left side. */
    private fun chain(x: FloatArray, vararg ps: AudioProcessor): FloatArray {
        val out = FloatArray(x.size)
        var at = 0; var got = 0
        while (at < x.size) {
            val n = minOf(1024, x.size - at)
            var b = buffer(x, at, n)
            for (p in ps) { p.queueInput(b); b = p.output }
            while (b.remaining() >= 8) { out[got++] = b.float; b.float }
            at += n
        }
        assertEquals(x.size, got)
        return out
    }

    private fun song(id: String, level: SongLevel, adjust: Adjust? = null): SongSoundProcessor {
        val p = SongSoundProcessor(lookup = { adjust }, level = { if (it == id) level else SongLevel.NONE })
        p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT))
        p.flush(meta(id))
        return p
    }

    private fun meta(id: String, atUs: Long = 0L): AudioProcessor.StreamMetadata {
        val tl = SinglePeriodTimeline(600_000_000L, true, false, false, null, MediaItem.Builder().setMediaId(id).build())
        return AudioProcessor.StreamMetadata.Builder().setTimeline(tl).setPeriodUid(tl.getUidOfPeriod(0)).setPositionOffsetUs(atUs).build()
    }

    private fun db(x: Double) = 20 * log10(x)

    /** dB from input to output for every sample loud enough to measure and below the clip guard. */
    private fun ratios(x: FloatArray, y: FloatArray, skip: Int = 0): List<Pair<Int, Double>> =
        (skip until x.size).filter { abs(x[it]) > 1e-3 && abs(y[it]) < 0.89 }.map { it to db(y[it].toDouble() / x[it]) }

    @Test fun aNewLibraryReferenceReachesThePlayingDeckWithoutChangingItsVolume() {
        val lib = StillMusicApp.instance.library
        val quiet = Track(JSONObject("""{"id":"quiet","loud":-20}"""))
        lib.set(Snapshot(tracks = listOf(quiet)))
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val deck = service.get().cur!!
            deck.player.volume = .4f
            val p = deck.song
            p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT))
            p.flush(meta(quiet.id))
            val x = signal(fs / 4) { 0.05 }
            // The deck's attenuation contributes no extra room. The default crest gives 2.5 dB.
            for ((_, gain) in ratios(x, chain(x, p))) assertEquals(2.5, gain, .01)
            val added = List(20) { Track(JSONObject().put("id", "new-$it").put("loud", -12).put("peakDb", -3)) }
            lib.edit { it.copy(tracks = it.tracks + added) }
            shadowOf(Looper.getMainLooper()).idle()
            // Median -12, crest 9. After the settings glide the same song can reach the new target.
            for ((_, gain) in ratios(x, chain(x, p), skip = fs / 10)) assertEquals(8.0, gain, .01)
            assertEquals(.4f, deck.player.volume, 0f)
        } finally {
            service.destroy()
        }
    }

    @Test fun desktopFixturesKeepTheSameGainThroughQuietAndLoudPassages() {
        fun check(loud: Double, peak: Double?, burst: Double, want: Double, volume: Float = 0f) {
            val x = signal(fs / 2) { i -> 10.0.pow((if (i < fs / 4) -40.0 else burst) / 20) }
            val level = SongLevel(Leveling.gain(loud), peak, estimate = loud + Leveling.CREST)
            val y = chain(x, song("fixture", level, Adjust(gain = volume)))
            for (part in listOf(0 until fs / 4, fs / 4 until x.size)) {
                val input = part.maxOf { abs(x[it]) }
                val output = part.maxOf { abs(y[it]) }
                assertEquals("loud=$loud peak=$peak volume=$volume", want, db(output.toDouble() / input), .001)
            }
        }
        check(-26.0, -6.0, -6.0, 5.5)
        check(-6.0, -1.0, -1.0, -8.0)
        check(-26.0, null, -9.0, 8.5)
        check(-14.0, -2.0, -2.0, 1.5, 4f)
        check(-14.0, null, -8.0, 4.0, 4f)
    }

    @Test fun aQuietSongWithAKnownPeakGetsExactlyItsRoom() {
        // Wanted +9 dB (Even out loudness), loudest sample at -6 dBFS: exactly +5.5 dB, as one plain gain.
        val x = signal(fs / 2) { 10.0.pow(-30 / 20.0) }
        val y = chain(x, song("quiet", SongLevel(9.0, -6.0)))
        for ((i, r) in ratios(x, y)) assertEquals("sample $i", 5.5, r, 0.01)
    }

    @Test fun aSongWithoutAPeakOrEstimateIsNotTurnedUp() {
        val x = signal(fs / 4) { 0.1 }
        // Wanted +9 dB, peak unknown: the sound passes untouched.
        val y = chain(x, song("unknown", SongLevel(9.0, null)))
        assertArrayEquals(x, y, 0f)
        // Turning down still works.
        val z = chain(x, song("loud", SongLevel(-4.0, null)))
        for ((i, r) in ratios(x, z)) assertEquals("sample $i", -4.0, r, 0.01)
    }

    @Test fun aPeakMeasuredMidSongWaitsForTheSongsNextStart() {
        var level = SongLevel(9.0, null, estimate = -6.0)
        val p = SongSoundProcessor(lookup = { null }, level = { level })
        p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT))
        p.flush(meta("s"))
        val x = signal(fs / 4) { 0.05 }
        for ((_, gain) in ratios(x, chain(x, p))) assertEquals(5.5, gain, 0.01)
        // Measured now, and a setting changed too: the gain may change for the setting, never for the peak.
        level = level.copy(peak = -10.0)
        p.relevel()
        for ((_, gain) in ratios(x, chain(x, p))) assertEquals(5.5, gain, 0.01)
        // The sink flushes mid song too (a seek, a timing check): still as it was.
        p.flush(meta("s", atUs = 30_000_000L))
        for ((_, gain) in ratios(x, chain(x, p))) assertEquals(5.5, gain, 0.01)
        // The song's next start brings the room in.
        p.flush(meta("s"))
        val y = chain(x, p)
        for ((i, r) in ratios(x, y)) assertEquals("sample $i", 9.0, r, 0.01)
    }

    @Test fun aLoudBurstAfterAQuietPassageKeepsTheSameGain() {
        // A quiet song turned up (+12 wanted, peak -3 dBFS: +2.5 dB), through the whole chain a deck has:
        // the song's own sound, the blend (none now) and the space (off). Two seconds at -30 dBFS, then a
        // burst at -3 dBFS. A compressor would pull the burst down (and pump back up); here every sample
        // under the knee leaves at the same +2.5 dB, before and after the step.
        val n = 4 * fs
        val x = signal(n) { i -> if (i < 2 * fs) 10.0.pow(-30 / 20.0) else 10.0.pow(-3 / 20.0) }
        val blend = BlendProcessor().apply { configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT)); flush(meta("quiet")) }
        val space = SpaceProcessor { 0f }.apply { configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT)); flush(meta("quiet")) }
        val y = chain(x, song("quiet", SongLevel(12.0, -3.0)), blend, space)
        val r = ratios(x, y)
        val before = r.filter { it.first < 2 * fs }; val after = r.filter { it.first >= 2 * fs }
        assertTrue(before.size > fs && after.size > fs / 4)
        for ((i, v) in r) assertEquals("sample $i", 2.5, v, 0.01)
        // Right after the step, too: no attack, no release.
        val step = after.filter { it.first < 2 * fs + fs / 10 }
        assertTrue(step.isNotEmpty())
        for ((i, v) in step) assertEquals("sample $i just after the burst", 2.5, v, 0.01)
        // The burst lands on the knee at -0.5 dBFS, unchanged by the guard.
        assertTrue(y.maxOf { abs(it) } < 1f)
    }

    @Test fun crossfadeGainsAreThePlannedCurvesOnly() {
        // Both decks of a 2 s blend, the music stepping from -30 to -3 dBFS halfway: each deck's gain is its
        // curve at that moment and nothing else, however loud the music gets.
        val n = 3 * fs
        val x = signal(n) { i -> if (i < fs) 10.0.pow(-30 / 20.0) else 10.0.pow(-3 / 20.0) }
        val rise = FloatArray(96) { (it / 95.0).pow(0.5).toFloat() }
        val fall = FloatArray(96) { kotlin.math.cos(it / 95.0 * PI / 2).toFloat() }
        for ((role, curve) in listOf(BlendJob.Role.IN to rise, BlendJob.Role.OUT to fall)) {
            val p = BlendProcessor()
            p.configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_FLOAT))
            p.flush(meta("b"))
            val job = BlendJob(role, "b", 0.0, 1.0, curve, 2.0, null)
            job.live = true
            p.job = job
            val y = chain(x, p)
            var checked = 0
            for (i in 0 until 2 * fs) {
                val g = BlendProcessor.curveAt(curve, 2.0, i.toDouble() / fs)
                if (abs(x[i]) < 1e-3 || g < 1e-3) continue
                assertEquals("$role sample $i", g, y[i].toDouble() / x[i], 1e-4)
                checked++
            }
            assertTrue(checked > fs)
        }
    }
}
