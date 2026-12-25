package app.still.music

import androidx.compose.runtime.staticCompositionLocalOf
import app.still.kit.sync.PhoneSync

/**
 * Sync with the person's own devices (still-ecosystem plans/HOME-SYNC.md, the phone's side) through the kit's
 * PhoneSync, as Still Music on the computers: the packs, and the settings Packs.CONTRACT names (the kit reads the
 * contract from the packs; none is marked local). A yes to a pack's code stays on this phone and never travels:
 * the sync has nothing to ask about it (the kit's Devices group).
 * Its code runs only where it was made for: the pack's parts here stay the app's own. Beside Still Music's own home (Sync.kt), which keeps the library and never
 * carries packs. Null below Android 13, or while the Keystore does not answer: Settings, Home says which.
 */
val LocalPhoneSync = staticCompositionLocalOf<PhoneSync?> { null }
