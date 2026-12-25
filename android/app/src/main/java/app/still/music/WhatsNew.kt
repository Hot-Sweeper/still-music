package app.still.music

import app.still.kit.*
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.kit.WhatsNewNotes
import app.still.kit.WhatsNewStore
import java.io.File

/**
 * What's new (still-ecosystem DESIGN.md, What's new): what an update changed, shown once the first time the new
 * version opens, and again from Settings, Updates. A release carries it as `whatsnew.json` beside the build; the
 * updater fetches it with the update and keeps it (filesDir/whatsnew/<versionCode>/), so it shows after the
 * install, offline too. The notes, the store and the sheet are the kit's (WhatsNewNotes, WhatsNewStore,
 * WhatsNewSheet); here is only which notes the sheet shows now.
 */
object WhatsNew {
    /** The notes the sheet shows now; null when it is closed. */
    var shown by mutableStateOf<WhatsNewNotes?>(null)

    fun dir(context: Context, versionCode: Int): File = WhatsNewStore.dir(context, versionCode)

    /** This version's notes, when an update brought them. */
    fun current(context: Context, versionCode: Int = BuildConfig.VERSION_CODE): WhatsNewNotes? = WhatsNewStore.current(context, versionCode)

    /** The first open of a new version: its notes, once (marked seen as it shows; a version without notes too). */
    fun showIfDue(context: Context, versionCode: Int = BuildConfig.VERSION_CODE): Boolean {
        val notes = WhatsNewStore.due(context, versionCode) ?: return false
        shown = notes
        return true
    }

    /** Settings, Updates: open this version's notes again. */
    fun open(context: Context) { current(context)?.let { shown = it } }

    fun close() { shown = null }
}
