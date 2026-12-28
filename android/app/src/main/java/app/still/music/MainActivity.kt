package app.still.music

import app.still.kit.*
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaController
import android.view.KeyEvent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.still.music.ui.StillMusicUi
import app.still.music.ui.Ui

/**
 * The phone app: native screens in Compose (ui/), the library kept on the
 * phone (Library.kt), synced with home (Sync.kt), played by PlaybackService
 * through a media controller (Playback.kt). Edge to edge (the kit's SystemBars,
 * ui/App.kt), the system's predictive back, Still's look.
 */
class MainActivity : ComponentActivity() {
    private var ui: Ui? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ui?.let { take(it, intent) }
    }

    /** What another app or the camera handed over, once: not again after a rotation, nor when opened from the recents. */
    private fun take(ui: Ui, intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        ui.imports.receive(intent)
        ui.showPlayer(intent)
        ui.join.receive(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The last song on the pill at once; the player service is bound right after the first frame.
        Playback.peek(this)
        // Another Still app's card grew into Now Playing already: it is there in the first frame (docs/session.md).
        val open = savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 && app.still.music.ui.playerAtOnce(intent)
        setContent {
            StillMusicUi(Playback, StillMusicApp.instance.library, Sound.theme, open) {
                ui = it
                // After this first composition, not within it: what it opens starts reading at once.
                if (savedInstanceState == null) window.decorView.post { take(it, intent) }
            }
        }
        // Whatever moves moves at the display's full rate (120 Hz on the Pixel): this panel's "normal" content category
        // is 60 Hz, which halves drags and swipes. The vote is the screen's own, so it counts for every frame it draws;
        // a still screen draws none and costs nothing.
        if (Build.VERSION.SDK_INT >= 35) (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))?.requestedFrameRate = android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        // The player's notification needs this from Android 13 on; asked once.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val p = getSharedPreferences("still", MODE_PRIVATE)
            if (!p.getBoolean("asked-notifications", false)) {
                p.edit().putBoolean("asked-notifications", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            else -> return super.dispatchKeyEvent(event)
        }
        if (Connect.remote == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            val controller = RemoteVolume.controller
            if (!RemoteVolume.unsupported && controller?.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE)
                controller.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
            else RemoteVolume.adjust(direction)
        }
        return true
    }

    private var begun = false
    /** The network work of an open app, begun once the first frame is up so it never holds the screen back. */
    private val begin = Runnable {
        begun = true
        Playback.connect(this)
        Sync.autoConnect()
        Sync.resume()
        // Still Connect: the live line to home while the app is open (and while the music plays, see PlaybackService).
        Connect.hold("app")
        if (Sync.connected) Mirror.kick()
        StillMusicApp.instance.checkUpdate()
        // The first open of a new version: what it brought, once.
        WhatsNew.showIfDue(this)
        // Back in front: does the account from home still work there? (A stale copy is fetched again.)
        StillMusicApp.io { Accounts.recheck() }
    }

    override fun onStart() {
        super.onStart()
        // In front: an update never installs while you use the app.
        StillMusicApp.instance.updater.cameToFront()
        // Discovery in the background goes on only while the app is in use (Recommendations, Discover).
        Recommendations.cameToFront()
        // Posted now, it runs right after the first frame is drawn.
        window.decorView.post(begin)
    }

    override fun onPause() {
        // At once, before the screen composes again: whoever waits for the open player hears that it is gone.
        PlayerShown.open = false
        super.onPause()
    }

    override fun onStop() {
        window.decorView.removeCallbacks(begin)
        if (begun) {
            Sync.pause()
            Connect.release("app")
        }
        begun = false
        Recommendations.left()
        // What was set and left alone belongs to its song now, and the diary is written (Touches.left).
        Touches.left()
        // Left: a verified update installs now, unless music plays (then when it stops, Updater.kt).
        if (!isChangingConfigurations) StillMusicApp.instance.updater.left()
        super.onStop()
    }
}
