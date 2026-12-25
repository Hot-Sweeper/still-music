package app.still.music.ui

import app.still.kit.*
import androidx.compose.runtime.Composable
import app.still.kit.WhatsNewSheet
import app.still.music.WhatsNew

/** What's new after an update (WhatsNew.kt), in the kit's sheet: Continue, a swipe down or right, Back or the scrim close it. */
@Composable
fun WhatsNewHost() = WhatsNewSheet(WhatsNew.shown) { WhatsNew.close() }
