package app.still.music

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException

/*
 * Still Music's player inside other Still apps (Still Control's music card, Still Launcher): what the system's media
 * session does not say by itself, told in the session's extras, and the commands behind it. The contract is
 * docs/session.md; a key or a command there keeps its meaning, new ones raise [SessionCard.VERSION].
 */

/** The Still apps that may work the player beyond play, skip, seek and the gem: by name and by the key they are signed with. */
object StillApps {
    private val keys = mapOf(
        "app.still.control" to "9b51c8e7d20994bdcb28918eed2ef3addbe3be003be62ad8c7425799be5a5402",
        "app.still.launcher" to "b681de7bd246b242967604c4c9c4bf5d2d84758859f89fd0a9f9fd589f35f8f8",
    )

    /** Whether [pkg] running as [uid] is one of them, or this app itself. A name alone proves nothing: the uid must own it and its signature must be the known one. */
    fun trusted(context: Context, pkg: String?, uid: Int): Boolean = trusted(context, pkg, uid, keys)

    internal fun trusted(context: Context, pkg: String?, uid: Int, keys: Map<String, String>): Boolean {
        if (pkg == null) return false
        val pm = context.packageManager
        if (pm.getPackagesForUid(uid)?.contains(pkg) != true) return false
        if (pkg == context.packageName) return true
        val key = keys[pkg] ?: return BuildConfig.DEBUG && pkg.removeSuffix(".test") in keys && pm.checkSignatures(context.packageName, pkg) == PackageManager.SIGNATURE_MATCH
        // One signer, and that one's certificate as it is now: a key replaced later is a new line above.
        val signers = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners }.getOrNull() ?: return false
        return signers.size == 1 && sha256(signers[0].toByteArray()) == key
    }

    private fun sha256(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

/** Whether Now Playing is fully open on the screen, its picture drawn (PlayerLayer says so): another app's own picture of it may go. */
internal object PlayerShown {
    var open = false
        set(v) { if (v != field) { field = v; onChange?.invoke() } }
    var onChange: (() -> Unit)? = null
}

/** The session's extras and commands for a Still app's music card. Everything here runs on the main thread, pictures aside. */
@OptIn(UnstableApi::class)
internal class SessionCard(private val context: Context, private val session: () -> MediaSession?, private val local: () -> Player?) {
    private val main = StillMusicApp.instance.main
    private val lib get() = StillMusicApp.instance.library

    /** What the card shows; equal means nothing to tell. */
    private data class Beside(val t: Track, val sign: String, val liked: Boolean)
    private data class State(val song: Track?, val sign: String?, val liked: Int, val star: Int, val shuffle: Int, val repeat: Int,
                             val device: String?, val light: String, val open: Boolean, val next: Beside?, val afterNext: Beside?, val previous: Beside?)
    private var shown: State? = null
    /** Whether what was told last still waits for a neighbour's small cover. */
    private var bare = false
    private val covers = LruCache<String, ByteArray>(8)

    private val tell = Runnable { refresh() }
    /** Something the card shows may have changed: looked at once, after everything that changes with it. */
    fun soon() { main.removeCallbacks(tell); main.post(tell) }
    fun close() { main.removeCallbacks(tell); shown = null }

    private fun beside(id: String?): Beside? = lib.now.track(id)?.let { Beside(it, it.id + "|" + CoverProvider.version(it), lib.isLiked(it.id)) }

    private fun moment(id: String?) = if (!ShuffleMemory.button) null
        else ShuffleMemory.moment(id, lib.now, there = Connect.remote != null, beforeThere = Playback.previousId)

    private fun songNow(): String? = if (Connect.remote != null) Connect.remoteTrackId() else local()?.currentMediaItem?.mediaId

    private class Sides(val previous: String? = null, val next: String? = null, val afterNext: String? = null)
    /** The songs either side, in the order they really play: another device's queue, or this phone's with its skip path. */
    private fun sides(id: String?): Sides {
        if (Connect.remote != null) return Playback.upNext.let { Sides(Playback.previousId, it.firstOrNull()?.id, it.getOrNull(1)?.id) }
        val p = local() ?: return Sides()
        val tl = p.currentTimeline
        if (tl.isEmpty) return Sides()
        val mode = if (p.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else p.repeatMode
        fun at(i: Int) = if (i == C.INDEX_UNSET) null else p.getMediaItemAt(i)
        val ahead = tl.getNextWindowIndex(p.currentMediaItemIndex, mode, p.shuffleModeEnabled)
        val next = at(ahead)
        val skip = MoodTree.target(id, p.currentPosition, next?.mediaMetadata?.extras?.getBoolean(PlaybackService.QUEUED) == true)
        return Sides(at(tl.getPreviousWindowIndex(p.currentMediaItemIndex, mode, p.shuffleModeEnabled))?.mediaId, next?.let { skip ?: it.mediaId },
            if (next == null) null else if (skip != null) Playback.skipAfter(skip) else at(tl.getNextWindowIndex(ahead, mode, p.shuffleModeEnabled))?.mediaId)
    }

    private fun state(): State {
        val id = songNow()
        val t = lib.now.track(id)
        val remote = Connect.remote
        val around = sides(id)
        val m = moment(id)
        val shuffled = if (remote != null) Connect.remoteShuffle() else local()?.shuffleModeEnabled == true
        val repeats = if (remote != null) (if (Connect.remoteRepeat()) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF) else local()?.repeatMode ?: Player.REPEAT_MODE_OFF
        return State(t, t?.let(CoverProvider::version), if (t == null) 0 else if (lib.isLiked(t.id)) 2 else 1,
            if (m == null) 0 else if (ShuffleMemory.isOn(m.key)) 2 else 1, if (shuffled) 2 else 1,
            when (repeats) { Player.REPEAT_MODE_ALL -> 2; Player.REPEAT_MODE_ONE -> 3; else -> 1 },
            remote?.name, Sound.playerLight, PlayerShown.open, beside(around.next), beside(around.afterNext), beside(around.previous))
    }

    fun refresh() {
        val s = session() ?: return
        val now = state()
        if (now == shown) return
        shown = now
        send(s, now)
        // The star and the gem never wait for a picture: small covers not at hand follow.
        if (bare) StillMusicApp.io {
            for (b in listOfNotNull(now.next, now.previous, now.afterNext)) if (covers.get(b.sign) == null)
                runCatching { runBlocking { withTimeoutOrNull(20_000) { MediaArt.small(b.t) } } }.getOrNull()?.let { covers.put(b.sign, it) }
            main.post { if (shown == now) session()?.let { send(it, now) } }
        }
    }

    private fun send(s: MediaSession, now: State) {
        bare = false
        s.setSessionExtras(Bundle().apply {
            putInt(CONTRACT, VERSION)
            now.song?.let { putString(SONG, it.id); putString(ARTWORK, CoverProvider.uri(context, it).toString()) }
            if (now.liked > 0) putInt(MediaControls.LIKE, now.liked)
            putInt(GOOSEBUMPS, now.star)
            putInt(SHUFFLE, now.shuffle)
            putInt(REPEAT, now.repeat)
            now.device?.let { putString(DEVICE, it) }
            putString(LIGHT, now.light)
            putInt(OPEN, if (now.open) 1 else 0)
            now.next?.let { putString(NEXT, it.t.id); putBundle("next", side(it)) }
            now.afterNext?.let { putBundle("afterNext", side(it)) }
            now.previous?.let { putString(PREVIOUS_ID, it.t.id); putBundle("previous", side(it)) }
        })
    }

    private fun side(b: Beside) = Bundle().apply {
        putString("id", b.t.id)
        putInt("liked", if (b.liked) 2 else 1)
        putString("title", b.t.title)
        putString("artist", b.t.artist)
        putLong("duration", (b.t.duration * 1000).toLong())
        putString("artwork", CoverProvider.uri(context, b.t).toString())
        covers.get(b.sign)?.let { putByteArray("cover", it) } ?: run { bare = true }
    }

    /**
     * One of the card's commands, or null when it is none. [args] may name the song the hand saw ("id"): the gem then
     * likes that very song, the star does nothing when another one plays by now. "on" says what is wanted instead of
     * the other way round, "onlyOn" that a like is never taken back (the cover's double tap). [still]: a Still app asks.
     */
    fun run(command: String, args: Bundle, still: Boolean): Int? {
        if (command != MediaControls.LIKE && command !in COMMANDS) return null
        val id = songNow() ?: return SessionResult.RESULT_ERROR_INVALID_STATE
        val seen = args.getString("id") ?: id
        // Any song by its name only for Still apps; everyone else reaches the one playing.
        if (seen != id && !(still && command == MediaControls.LIKE)) return SessionResult.RESULT_ERROR_INVALID_STATE
        val want = if (args.getBoolean("onlyOn")) true else if (args.containsKey("on")) args.getBoolean("on") else null
        val p = local()
        when (command) {
            // The same path as the Now Playing gem: this phone's word at once, home on the next sync.
            MediaControls.LIKE -> (lib.now.track(seen) ?: return SessionResult.RESULT_ERROR_BAD_VALUE).let { t -> if (want == null || want != lib.isLiked(t.id)) MediaControls.like(lib, t, onlyOn = want == true) }
            // Now Playing's star: the same moment, the same toast.
            GOOSEBUMPS -> {
                val m = moment(id) ?: return SessionResult.RESULT_ERROR_INVALID_STATE
                if (want == null || want != ShuffleMemory.isOn(m.key)) ShuffleMemory.toggle(m)
            }
            SHUFFLE -> if (Connect.remote != null) Connect.tell("shuffle", if (want ?: !Connect.remoteShuffle()) 1.0 else 0.0)
                else p?.let { it.shuffleModeEnabled = want ?: !it.shuffleModeEnabled }
            REPEAT -> if (Connect.remote != null) Connect.tell("repeat", if (Connect.remoteRepeat()) 0.0 else 1.0)
                else p?.let { it.repeatMode = when (it.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
            // The player's swipe right (Playback.previousSong): the song before, wherever this one is.
            PREVIOUS -> if (Connect.remote != null) Connect.tell("prev") else {
                val before = sides(id).previous
                if (before != null) { Profile.chose(before); MoodSession.picked(before) } else Profile.replay(id)
                session()?.player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() else it.seekTo(0) }
            }
        }
        soon()
        return SessionResult.RESULT_SUCCESS
    }

    companion object {
        /** Raised when docs/session.md gains something. */
        const val VERSION = 1
        const val CONTRACT = "app.still.music.CONTRACT"
        const val SONG = "app.still.music.SONG"
        const val ARTWORK = "app.still.music.ARTWORK"
        const val DEVICE = "app.still.music.DEVICE"
        const val LIGHT = "app.still.music.LIGHT"
        const val OPEN = "app.still.music.OPEN"
        const val NEXT = "app.still.music.NEXT"
        const val PREVIOUS_ID = "app.still.music.PREVIOUS"
        /** Commands, and under the same name their state in the extras. The gem's is [MediaControls.LIKE]. */
        const val GOOSEBUMPS = "app.still.music.GOOSEBUMPS"
        const val SHUFFLE = "app.still.music.SHUFFLE"
        const val REPEAT = "app.still.music.REPEAT"
        const val PREVIOUS = "app.still.music.PREVIOUS_SONG"
        val COMMANDS = listOf(GOOSEBUMPS, SHUFFLE, REPEAT, PREVIOUS)
        val sessionCommands = COMMANDS.map { SessionCommand(it, Bundle.EMPTY) }
    }
}

/**
 * A song's cover as big as it comes, for the Still apps' large cover view: `content://<app>.covers/song/<id>`, with `?v=<version>` where
 * the session names it (a new picture, a new address).
 * Read only, only covers, only for [StillApps]; the address never holds home's token. A stored cover is its own file,
 * any other is fetched or drawn and kept for a moment as JPEG.
 */
class CoverProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        if (!StillApps.trusted(context, callingPackage, Binder.getCallingUid())) throw SecurityException("Still apps only")
        if (mode != "r") throw FileNotFoundException("read only")
        val id = uri.pathSegments.takeIf { it.size == 2 && it[0] == "song" }?.get(1) ?: throw FileNotFoundException()
        val t = onMain { StillMusicApp.instance.library.now.track(id) } ?: throw FileNotFoundException("no such song")
        // The rest reads as this app itself, not in the caller's name.
        val caller = Binder.clearCallingIdentity()
        try {
            val stored = if (t.preview) null else Mirror.coverFile(t.id)?.takeIf { it.isFile }
            return ParcelFileDescriptor.open(stored ?: made(context, t) ?: throw FileNotFoundException("no cover"), ParcelFileDescriptor.MODE_READ_ONLY)
        } finally { Binder.restoreCallingIdentity(caller) }
    }

    /** A provider is open for calls before the app itself has started: asked on the main thread, which gets there after that. */
    private fun <T> onMain(ask: () -> T): T? {
        val main = android.os.Looper.getMainLooper()
        if (main.isCurrentThread) return ask()
        val task = java.util.concurrent.FutureTask(ask)
        android.os.Handler(main).post(task)
        return runCatching { task.get(10, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
    }

    private fun made(context: Context, t: Track): File? = synchronized(lock) {
        val dir = File(context.cacheDir, "session-covers").apply { mkdirs() }
        val name = java.security.MessageDigest.getInstance("SHA-256").digest((t.id + "|" + version(t)).toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ".jpg"
        val file = File(dir, name)
        if (file.isFile) { file.setLastModified(System.currentTimeMillis()); return file }
        val image = runBlocking { withTimeoutOrNull(20_000) { MediaArt.large(t) } } ?: return null
        val tmp = File(dir, "$name.tmp")
        tmp.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 94, it) }
        if (!tmp.renameTo(file)) return null
        dir.listFiles().orEmpty().filter { it.name.endsWith(".jpg") }.sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        file
    }

    override fun getType(uri: Uri) = "image/*"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    companion object {
        private val lock = Any()
        private const val KEEP = 6

        /** Another picture for the same song is another address, so a reader's own cache never shows the old one. */
        internal fun version(t: Track) = Integer.toHexString((MediaArt.signature(t) + (Mirror.coverFile(t.id)?.lastModified() ?: 0L)).hashCode())
        fun uri(context: Context, t: Track): Uri = Uri.Builder().scheme("content").authority(context.packageName + ".covers")
            .appendPath("song").appendPath(t.id).appendQueryParameter("v", version(t)).build()
    }
}
