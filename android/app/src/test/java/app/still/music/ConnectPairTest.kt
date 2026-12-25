package app.still.music

import app.still.kit.*
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.still.music.PlaybackMarkTest.Speaker
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.io.File
import java.time.Duration
import kotlin.math.abs

/** Live half of tools/connect-rig/pair.mjs. Only the AudioTrack is simulated.
 * Keep Robolectric's main looper close to real time. Date samples with the
 * unshifted clock, independently of Connect's estimate or the accepted plan. */
@RunWith(AndroidJUnit4::class)
@Config(shadows = [Speaker::class])
class ConnectPairTest {
    @Test fun realDesktop() {
        val path = System.getenv("STILL_CONNECT_PAIR")
        assumeTrue("requires the live desktop rig", !path.isNullOrBlank())
        val dir = File(path!!)
        val config = File(dir, "pair.json")
        File(dir, "waiting").createNewFile()
        val end = System.currentTimeMillis() + 120_000
        while (!config.exists()) {
            check(System.currentTimeMillis() < end) { "Waiting for pair.mjs" }
            Thread.sleep(100)
        }
        val options = JSONObject(config.readText())
        val base = options.getString("base")
        require(base.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+")))
        Fixtures.load()
        Sync.pretend("Rig", 1, base, options.getString("token"))
        Connect.reset()
        LiveLevels.resetForTest()
        Speaker.delayMs = 180
        Speaker.head = 0
        Speaker.startMs = null
        ShadowAudioTrack.setMinBufferSize(12000)
        val oldClock = Connect.clock
        val shift = options.getLong("shift")
        Connect.clock = { System.currentTimeMillis() + shift }
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val p = service.get().cur!!.player
            val main = shadowOf(Looper.getMainLooper())
            val start = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            val wav = File(options.getString("wav"))
            Connect.hold("pair")
            File(dir, "frames").bufferedWriter().use { out ->
                var next = 0
                var close: (() -> Unit)? = null
                var opened = 0L
                var cmd = File(dir, "cmd$next")
                var last = 0L
                while (true) {
                    val delta = System.currentTimeMillis() - start - SystemClock.elapsedRealtime()
                    if (delta < 2) { Thread.sleep(1); continue }
                    main.idleFor(Duration.ofMillis(delta))
                    p.playerError?.let { throw it }
                    val now = System.currentTimeMillis()
                    check(now < end) { "Desktop rig did not finish" }
                    val code = Speaker.output?.code() ?: -1
                    val gain = if (p.isPlaying && code >= 0) p.volume else 0f
                    out.write("$now $gain $code ${Connect.skew + shift} ${p.currentPosition}\n")
                    if (now - last >= 50) { out.flush(); last = now }
                    if (!cmd.exists()) continue
                    val action = cmd.readText()
                    val desk = Connect.devices.find { it.id == options.getString("desk") }
                    if (action == "start" && (desk == null || abs(Connect.skew + shift) > 10)) continue
                    if (action == "phone") {
                        if (close == null) {
                            close = Playback.openingDevices()
                            opened = now
                        }
                        if (now - opened < app.still.kit.StillTokens.sheetEnterMs) continue
                    }
                    val tap = System.currentTimeMillis()
                    when (action) {
                        "start" -> {
                            p.setMediaItem(MediaItem.Builder().setMediaId("satellites").setUri(Uri.fromFile(wav)).build(), 1000)
                            p.prepare()
                            p.play()
                        }
                        "desk" -> Playback.playOn(checkNotNull(desk))
                        "phone" -> {
                            Playback.playOn(null)
                            close?.invoke()
                            close = null
                        }
                        "stop" -> break
                        else -> error("Unknown move: $action")
                    }
                    val temp = File(dir, "ack.tmp")
                    temp.writeText("$tap ${Connect.name}")
                    check(temp.renameTo(File(dir, "ack$next")))
                    cmd = File(dir, "cmd${++next}")
                }
            }
        } finally {
            service.destroy()
            Speaker.startMs = null
            Speaker.delayMs = null
            Speaker.output = null
            Connect.reset()
            Connect.clock = oldClock
            LiveLevels.resetForTest()
        }
    }
}
