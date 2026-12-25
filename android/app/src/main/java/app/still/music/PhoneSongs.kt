package app.still.music

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Add songs from this phone (Library, +): the files picked in the system's picker join the library one at a time
 * (OwnSongs.addFile), off the main thread. A pick while one runs joins the same run. Taking a while, it says how far
 * it is; at the end one toast counts what was added, what the library already had and what is no song Still plays.
 */
object PhoneSongs {
    private val main = Handler(Looper.getMainLooper())

    /** Files are being added (read on the main thread). */
    var busy by mutableStateOf(false); private set

    private val waiting = ArrayDeque<Uri>()
    private var total = 0
    private var done = 0
    private val counts = IntArray(OwnSongs.Picked.entries.size)
    private var finished: ((added: Int) -> Unit)? = null

    /** A run that lasts longer than this shows how far it is, again every [EVERY_MS]. */
    private const val FIRST_MS = 700L
    private const val EVERY_MS = 2500L

    private val progress = object : Runnable {
        override fun run() {
            if (!busy) return
            Toasts.show(StillMusicApp.text(R.string.phone_adding, minOf(done + 1, total), total))
            main.postDelayed(this, EVERY_MS)
        }
    }

    /** Adds [uris] (the picker's answer; empty when it was closed). [then] hears how many were added, at the end. On the main thread. */
    fun add(uris: List<Uri>, then: (added: Int) -> Unit = {}) {
        if (uris.isEmpty()) return
        waiting.addAll(uris)
        total += uris.size
        finished = then
        if (busy) return
        busy = true
        main.postDelayed(progress, FIRST_MS)
        next()
    }

    private fun next() {
        val uri = waiting.removeFirstOrNull() ?: return end()
        StillMusicApp.io {
            val r = runCatching { OwnSongs.addFile(uri) }
                .onFailure { android.util.Log.w("StillMusic", "could not add a picked file", it) }
                .getOrDefault(OwnSongs.Picked.UNPLAYABLE)
            main.post { counts[r.ordinal]++; done++; next() }
        }
    }

    private fun end() {
        main.removeCallbacks(progress)
        val added = counts[OwnSongs.Picked.ADDED.ordinal]
        Toasts.show(summary(added, counts[OwnSongs.Picked.HAD.ordinal], counts[OwnSongs.Picked.UNPLAYABLE.ordinal], Sync.connected))
        val then = finished
        total = 0; done = 0; counts.fill(0); finished = null
        busy = false
        then?.invoke(added)
    }

    /** "Added 3 songs. 1 was already in your library. 1 is not a song Still can play." */
    internal fun summary(added: Int, had: Int, unplayable: Int, home: Boolean): String {
        val res = StillMusicApp.instance.resources
        val parts = mutableListOf<String>()
        parts += if (added > 0) res.getQuantityString(R.plurals.phone_added, added, added) else StillMusicApp.text(R.string.phone_none)
        if (had > 0) parts += res.getQuantityString(R.plurals.phone_had, had, had)
        if (unplayable > 0) parts += res.getQuantityString(R.plurals.phone_unplayable, unplayable, unplayable)
        // Without a home they stay here, and go there once one is connected (OwnSongs.send after its first sync).
        if (added > 0 && !home) parts += res.getQuantityString(R.plurals.phone_kept_here, added)
        return parts.joinToString(". ")
    }
}
