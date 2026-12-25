package app.still.music

import app.still.kit.*
import androidx.compose.ui.geometry.Rect
import app.still.kit.StillToasts
import app.still.kit.ToastLook

/** What a toast about a song did: the glyph that pops on its cover's corner (the row swipe's own for the queue). */
enum class ToastMark { PlayNext, Queue, Liked, Added, Deleted, Goosebumps }

/**
 * One short note at a time above the player, with an optional action (Undo). [text] is the whole sentence (what
 * TalkBack reads). A toast about a song ([song]) shows its cover with [mark] on its corner, its title, and under
 * it a short [verb] and the artist ("Plays next · Neon Harbor", as on the desktop); [from] is where the song's cover was on screen (window px) when it was queued,
 * so it can fly from there into the toast.
 */
data class Toast(
    override val text: String,
    override val action: String? = null,
    override val run: (() -> Unit)? = null,
    val song: Track? = null,
    val verb: String? = null,
    val mark: ToastMark? = null,
    val from: Rect? = null,
    override val id: Long = System.nanoTime(),
    val view: (() -> Unit)? = null,
    val playlist: Playlist? = null,
    val tracks: List<Track> = emptyList(),
    /** The result of saving a preview has to reach the player or the still-open song sheet. */
    val previewSave: Boolean = false,
    /** A tap on the toast itself goes there (the playlist a song was just added to). */
    val open: (() -> Unit)? = null,
) : app.still.kit.Toast(text, action, run, id)

/**
 * The toasts, one at a time: the kit's queue (StillToasts: replace, the clock and its accessibility times, hold,
 * Undo's commit) carrying Still Music's own toasts, which ToastHost.kt draws (a song's cover, its mark, the flight).
 */
object Toasts {
    /** The kit's queue. */
    val queue: StillToasts by lazy { StillToasts(StillMusicApp.instance) }
    private var plain: Pair<app.still.kit.Toast, Toast>? = null
    /** What shows: one of Still Music's toasts, or a kit one (the Packs page's) seen as a plain toast. */
    val shown: Toast?
        get() {
            val k = queue.shown ?: return null
            if (k is Toast) return k
            plain?.let { (from, to) -> if (from === k) return to }
            return Toast(k.text, k.action, k.run, id = k.id).also { plain = k to it }
        }
    /** A finger is on it: its clock stands still until it lets go. */
    val held: Boolean get() = queue.held

    fun undoable(text: String, undo: () -> Unit, commit: () -> Unit) =
        queue.put(Toast(text, StillMusicApp.text(app.still.music.R.string.undo), undo), commit)

    /** After a finger lets go, this long before it leaves (the desktop's 2.4 s after the pointer leaves it). */
    const val RESUME_MS = ToastLook.RESUME_MS

    fun previewSave(text: String) = queue.put(Toast(text, previewSave = true))

    fun show(text: String, action: String? = null, view: (() -> Unit)? = null, run: (() -> Unit)? = null) =
        queue.put(Toast(text, action, run, view = view))

    /** A toast about [song]: its cover with [mark], its title, then [verb] and its artist; [text] is the whole sentence. */
    fun song(song: Track, verb: String, mark: ToastMark, text: String, action: String? = null, from: Rect? = null, open: (() -> Unit)? = null, run: (() -> Unit)? = null) =
        queue.put(Toast(text, action, run, song, verb, mark, from, open = open))

    fun deleted(playlist: Playlist, tracks: List<Track>, text: String, undo: String, run: () -> Unit) =
        queue.put(Toast(text, undo, run, verb = text, mark = ToastMark.Deleted, playlist = playlist, tracks = tracks))

    /** Still's toast times (3200 ms, 6000 ms with an action), or what the accessibility settings ask for. */
    internal fun lifetime(action: Boolean): Long = queue.lifetime(action)

    /** A finger lands on the toast ([on]) or lets go: its time stops while it is held, and it leaves RESUME_MS after. */
    fun hold(on: Boolean) = queue.hold(on)

    fun act() = queue.act()
    fun dismiss() = queue.dismiss()
}
