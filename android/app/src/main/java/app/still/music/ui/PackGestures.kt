package app.still.music.ui

import android.content.res.Resources
import androidx.compose.ui.geometry.Rect
import app.still.music.MediaControls
import app.still.music.Packs
import app.still.music.R
import app.still.music.Track

/*
 * What a gesture does (contracts/gestures.json): each trigger has a fixed list of safe actions, "nothing" included,
 * and the person, a pack or Still Music chose one (the kit's engine resolves it). The phone's triggers: a row's two
 * swipes, the big cover's double tap, hold and sideways swipes, and the mini player's swipes and hold. The motion and
 * haptics of each place stay its own (RowSwipe.kt, CoverDeck.kt, PlayerDrags); only what it does comes from here.
 */
object PackGestures {
    /**
     * The action on [trigger] now, or null for nothing. [usual] stands in where no engine is (a plain test): what
     * Still Music always did there.
     */
    fun of(trigger: String, usual: String?): String? {
        val engine = Packs.engine() ?: return usual
        return runCatching { engine.gesture(trigger) }.getOrElse { usual }
    }

    /** The action's name in the person's words, for TalkBack's menu (a gesture is never the only way). */
    fun title(action: String): String =
        runCatching { Packs.engine()?.actionTitle(action) }.getOrNull()?.takeIf { it.isNotBlank() } ?: action

    /**
     * Runs [action] on [t]: the same everywhere a gesture can do it. [from] is where the song's cover is on screen
     * (a queued song flies from there into its toast). [likeOnly]: a like never takes one back (the cover's double tap).
     */
    fun run(ui: Ui, t: Track, action: String, res: Resources, from: Rect? = null, likeOnly: Boolean = false) {
        when (action) {
            "play" -> if (ui.deck.currentId == t.id) ui.deck.toggle() else ui.deck.play(listOf(t.id), 0, t.title)
            "next" -> ui.deck.next()
            "previous" -> ui.deck.previousSong()
            "like" -> MediaControls.like(ui.library, t, likeOnly)
            "playNext" -> queueSong(ui.deck, t, next = true, res, from)
            "queue" -> queueSong(ui.deck, t, next = false, res, from)
            "playlist" -> ui.pickPlaylist(t)
            "radio" -> startRadio(ui, t, res.getString(R.string.radio_of, t.title))
            "menu" -> if (ui.expand.value >= 1f && ui.deck.currentId == t.id) ui.openPlayerMenu(t) else ui.menu = t
            "open" -> ui.openPlayer()
        }
    }
}
