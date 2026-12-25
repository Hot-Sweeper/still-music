// Add songs from this phone: the system's file picker for audio, its answer handed to PhoneSongs.
package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import app.still.music.PhoneSongs
import app.still.music.R
import app.still.music.StillMusicApp
import app.still.music.Toasts

/**
 * The picker lives at the root, not in the + sheet, so its answer still arrives after the sheet has closed.
 * Several files at once; the picker grants read access to what was picked, so no storage permission is asked.
 */
@Composable
internal fun PhoneSongsHost(ui: Ui) {
    val feel = LocalFeel.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        PhoneSongs.add(uris) { added -> feel?.play(if (added > 0) Tap.Confirm else Tap.Reject) }
    }
    DisposableEffect(picker) {
        ui.pickSongs = {
            runCatching { picker.launch(arrayOf("audio/*")) }
                .onFailure { Toasts.show(StillMusicApp.text(R.string.phone_no_picker)) }
        }
        onDispose { ui.pickSongs = null }
    }
}
