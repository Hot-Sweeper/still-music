package app.still.music

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import java.io.ByteArrayOutputStream

/**
 * What the system's media player (notification, Quick Settings, lock screen, Bluetooth, Android Auto)
 * shows beyond title and artist: the gem that likes the song, and the song's picture.
 */
@OptIn(UnstableApi::class)
object MediaControls {
    /** The session command behind the gem. */
    const val LIKE = "app.still.music.LIKE"
    val likeCommand = SessionCommand(LIKE, Bundle.EMPTY)

    /** The gem as the app draws it (ic_gem: outline, ic_gem_filled: liked), in the overflow slot Android shows custom actions in. */
    fun likeButton(context: Context, liked: Boolean): CommandButton =
        CommandButton.Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setCustomIconResId(if (liked) R.drawable.ic_gem_filled else R.drawable.ic_gem)
            .setDisplayName(context.getString(if (liked) R.string.unlike else R.string.like))
            .setSessionCommand(likeCommand)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

    /** The Now Playing heart's own path (Player.kt): a preview is liked while it is saved. */
    fun like(library: Library, t: Track, onlyOn: Boolean = false) {
        if (t.preview) {
            Web.likePreview(t, onlyOn)
            return
        }
        if (onlyOn && t.id in library.now.liked) return
        library.toggleLike(t.id)
    }
}

/**
 * The picture the app shows for a song, as bytes for the media session (artworkData). System UI cannot
 * read the app's files or a home address with a token, and a drawn cover has no file at all, so the
 * picture travels inside the session: at most 512 px, JPEG, a few tens of KB.
 */
object MediaArt {
    private const val SIDE = 512

    /** Covers that are a file or an address the player loads itself (stored copy, home's cover, a search result's): kept as artworkUri. */
    fun real(t: Track): Boolean = t.preview || Mirror.coverFile(t.id) != null || (t.hasCover && Sync.connected)

    /** How the session names a cover that comes from home: no address, no token. Only [SessionArt] reads it. */
    const val SCHEME = "still-cover"

    /**
     * The song's real cover as the session names it. Everything that can see the session (the lock screen,
     * Bluetooth, a watch, any app allowed to read media sessions) gets artworkUri as it is, so home's address
     * with the device token (`?t=`) never goes there: such a cover is `still-cover://song/<id>`, and only this
     * app's [SessionArt] turns it back into home's address. A stored copy stays a file, which only this app can read.
     */
    fun uri(t: Track): android.net.Uri? {
        val src = Covers.sourceOf(t) ?: return null
        if (src.startsWith("file:")) return android.net.Uri.fromFile(java.io.File(src.removePrefix("file:")))
        val key = Sync.token
        val home = Sync.base?.let { src.startsWith(it) } == true || (!key.isNullOrEmpty() && (src.contains(key) || src.contains(Home.enc(key))))
        return if (home) android.net.Uri.Builder().scheme(SCHEME).authority("song").appendPath(t.id).build() else android.net.Uri.parse(src)
    }

    /** Where a cover the session names is really read from, in this app only: home's address (with its token) for [SCHEME]. */
    fun source(uri: android.net.Uri): android.net.Uri? {
        if (uri.scheme != SCHEME) return uri
        val id = uri.lastPathSegment ?: return null
        val t = StillMusicApp.instance.library.now.track(id) ?: return null
        val src = Covers.sourceOf(t) ?: return null
        return if (src.startsWith("file:")) android.net.Uri.fromFile(java.io.File(src.removePrefix("file:"))) else android.net.Uri.parse(src)
    }

    /** What the song's picture is drawn from right now; a new signature means the session's picture is out of date. */
    fun signature(t: Track): String = if (real(t)) "cover" else ArtCovers.key(t) + "|" + (Covers.sourceOf(t) ?: "")

    private val kept = object : LruCache<String, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    /** The drawn picture's bytes if already made for this signature. */
    fun cached(t: Track): ByteArray? = kept.get(t.id + "|" + signature(t))

    /** Draws (or fetches) the song's picture as the app shows it, and keeps it for [cached]. */
    suspend fun make(t: Track): ByteArray? {
        val sig = signature(t)
        val src = Covers.sourceOf(t)
        // Home's drawn picture when it is there, else the phone draws it itself: the order SongCover uses.
        val image = (if (src != null) Covers.load(Covers.keyOf(t), src, SIDE) else null) ?: ArtCovers.load(t, SIDE) ?: return null
        val bytes = encode(image.asAndroidBitmap())
        kept.put(t.id + "|" + sig, bytes)
        return bytes
    }

    /** The song's picture at the size of a small card (SessionCard's neighbours): about 15 KB. */
    suspend fun small(t: Track): ByteArray? = image(t, SMALL)?.let { encode(it.asAndroidBitmap(), SMALL) }
    private const val SMALL = 256

    /** ...and as big as it comes (CoverProvider): the original where there is one, else the drawing at its largest. */
    suspend fun large(t: Track): androidx.compose.ui.graphics.ImageBitmap? =
        Covers.sourceOf(t)?.let { Covers.full(Covers.keyOf(t), it) } ?: image(t, 1080)

    private suspend fun image(t: Track, px: Int) =
        Covers.sourceOf(t)?.let { Covers.load(Covers.keyOf(t), it, px) } ?: ArtCovers.load(t, px)

    fun encode(b: Bitmap, side: Int = SIDE): ByteArray {
        val k = side.toFloat() / maxOf(b.width, b.height)
        val scaled = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
}

/**
 * The session's picture loader (notification, lock screen, the platform session): Media3's own, except that a
 * [MediaArt.SCHEME] cover is read from home here, inside the app, so the token stays in this process.
 */
@OptIn(UnstableApi::class)
class SessionArt(private val inner: androidx.media3.common.util.BitmapLoader) : androidx.media3.common.util.BitmapLoader {
    override fun supportsMimeType(mimeType: String) = inner.supportsMimeType(mimeType)
    override fun decodeBitmap(data: ByteArray) = inner.decodeBitmap(data)
    override fun loadBitmap(uri: android.net.Uri): com.google.common.util.concurrent.ListenableFuture<Bitmap> =
        MediaArt.source(uri)?.let(inner::loadBitmap) ?: com.google.common.util.concurrent.Futures.immediateFailedFuture(IllegalStateException("no cover for $uri"))
}
