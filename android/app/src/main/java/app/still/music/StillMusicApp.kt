package app.still.music

import app.still.kit.*
import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import java.util.concurrent.Executors

class StillMusicApp : Application() {
    /** Network and file work, off the main thread; a few at a time is plenty. */
    val pool = Executors.newFixedThreadPool(4)
    val main = Handler(Looper.getMainLooper())
    lateinit var updater: Updater
        internal set
    lateinit var library: Library
        private set

    override fun onCreate() {
        super.onCreate()
        val t0 = android.os.SystemClock.uptimeMillis()
        instance = this
        // Every request (home, covers and faces from search, Hugging Face, the player's streams) says only the app's
        // name and version: Android's default (Dalvik/2.1.0 … Pixel 10 Pro XL Build/…) names the phone and its build.
        System.setProperty("http.agent", Updates.userAgent(BuildConfig.VERSION_NAME))
        // Debug builds log every haptic (StillHaptic): an emulator cannot vibrate.
        app.still.kit.Tactile.log = BuildConfig.DEBUG
        updater = Updater(this)
        // Packs first: the settings a pack may change are read through its engine, moved there once (Packs.kt).
        Packs.init(this)
        Packed.move(getSharedPreferences("still", MODE_PRIVATE))
        // A pack's six sounds stay silent while music plays, here or on a device this phone plays on (the kit
        // already holds them while any other app plays).
        app.still.kit.Sounds.quietWhen { Playback.playing.also { if (it) android.util.Log.d("StillSounds", "held: music is playing") } }
        Sound.init(this)
        Packed.follow("ArtCovers") { ArtCovers.takeLook() }
        LiveLevels.init(this)
        Peaks.init(filesDir)
        Xfade.init(this)
        Speed.init(this)
        // Every hand on the speed or the reverb: the diary, the touch, what fits the song (Touches, Fits, docs/signals.md).
        Speed.fitsOf = { FitsFile.fits }
        Speed.hand = { key, id, to, was -> Touches.fx(key, id, was, to) }
        Speed.heardOf = { id -> Profile.meter.heardNow(id, Playback.positionMs()) }
        Speed.handsHere = { Connect.remote == null }
        Nav.init(this)
        ListSort.init(this)
        library = Library.create(this)
        // Read on its own thread while the screen gets ready; whoever needs it first waits for it.
        library.loadInBackground {
            Mirror.warmCovers()
            Sound.libraryChanged(library)
            // Albums, artists and what search looks in, ready before anyone opens them.
            Perf.time("library.warm") { library.now.warm() }
            OwnSongs.sweep()
            PlaylistArt.sweep(library.now.playlists.map { it.id }.toSet())
        }
        Connect.init(this)
        Accounts.init(this)
        Sync.init(this, library)
        SharedProfile.restore()
        // Search, previews and keeping: from the home or a plugin on this phone (Sources.kt).
        Sources.init(this)
        // Updates also come while the app is closed: a check every six hours on Wi-Fi (Updater.kt).
        runCatching { Updater.schedule(this) }
        Perf.log("app.onCreate ${android.os.SystemClock.uptimeMillis() - t0}ms")
    }

    /** A newer build? Asked of the paired home, or of the release source without one; on start and after connecting. */
    fun checkUpdate() = updater.check()

    companion object {
        lateinit var instance: StillMusicApp
            private set

        fun io(block: () -> Unit) { instance.pool.execute { runCatching(block).onFailure { android.util.Log.w("StillMusic", "background work failed", it) } } }
        fun text(@StringRes id: Int, vararg args: Any): String = instance.getString(id, *args)
    }
}
