package app.still.music

import app.still.kit.*
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How the phone app gets around (Settings, Layout, Navigation). Kept on this device only, like the theme.
 * What you picked yourself wins, then a pack, then Still's own: while you never picked one, a pack that
 * speaks about the tabs (Base, or one setting tabs) gets them ([Nav.fromPack]); untouched Swipe is no choice.
 *
 * - [Swipe]: Home and Library side by side with no bar at all; a swipe changes the page, a pull down on Home
 *   searches. The default, for new installs and for everyone who had the three tabs before.
 * - [TwoTabs]: the same two pages in a bar of two tabs, with a round search button beside it.
 * - [ThreeTabs]: Home, Search and Library in the bar, as before.
 */
enum class NavLayout(val key: String) {
    Swipe("swipe"), TwoTabs("two"), ThreeTabs("three");

    /** A bar sits at the bottom (the island): every layout but [Swipe]. */
    val hasBar: Boolean get() = this != Swipe

    companion object {
        fun of(key: String?): NavLayout = entries.firstOrNull { it.key == key } ?: Swipe

        /** The tabs a pack asks for: three when Search is among them, else two (search opens from the round button). */
        fun forTabs(tabs: List<String>): NavLayout = if ("search" in tabs) ThreeTabs else TwoTabs
    }
}

/** Tabs a pack decides while you never picked a Navigation: the layout they need and the pack's name. */
data class PackNav(val layout: NavLayout, val from: String)

object Nav {
    private var prefs: SharedPreferences? = null

    /** Your own pick in Settings, Navigation, or null while you never picked one. An older version's stored pick counts. */
    var chosen by mutableStateOf<NavLayout?>(null); private set
    /** The tabs a pack decides (Ui.follow), or null when no pack speaks about tabs. */
    var fromPack by mutableStateOf<PackNav?>(null); internal set
    /** The layout in use: yours, else the pack's, else Swipe. */
    val layout: NavLayout get() = chosen ?: fromPack?.layout ?: NavLayout.Swipe
    /** A pack decides the layout now (Settings says so, with the way back to your own). */
    val packDecides: Boolean get() = chosen == null && fromPack != null
    /** The tabs as a pack or you chose them (contracts/layouts.json tabs.shown), set by the UI's root (Ui.follow). */
    var tabs by mutableStateOf(PackLayout.DEFAULT_TABS); internal set

    /**
     * Settings, Navigation: the Albums and Artists rows at the top of Library. On by default; off, the row goes
     * and the pages still open from a song (its menu) or a search. Kept by the packs engine, under the contract's keys.
     */
    var libAlbums by mutableStateOf(true); private set
    var libArtists by mutableStateOf(true); private set
    var libMissing by mutableStateOf(true); private set

    fun showMissing(snapshot: Snapshot) = libMissing && snapshot.missing.isNotEmpty()

    fun init(context: Context) {
        val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
        prefs = p
        chosen = p.getString("nav-layout", null)?.let { NavLayout.of(it) }
        fromPack = null
        // Kept by the packs engine (Packed): a pack may change them, your own choice wins.
        Packed.follow("Nav") {
            libAlbums = Packed.bool("library.albums", true)
            libArtists = Packed.bool("library.artists", true)
            libMissing = Packed.bool("library.missing", true)
        }
    }

    fun use(l: NavLayout) {
        chosen = l
        prefs?.edit()?.putString("nav-layout", l.key)?.apply()
    }

    /** Takes your own pick back: the pack's tabs, or Swipe. */
    fun forget() {
        chosen = null
        prefs?.edit()?.remove("nav-layout")?.apply()
    }

    fun useLibAlbums(on: Boolean) { libAlbums = on; Packed.set("library.albums", on) }
    fun useLibArtists(on: Boolean) { libArtists = on; Packed.set("library.artists", on) }
    fun useLibMissing(on: Boolean) { libMissing = on; Packed.set("library.missing", on) }
}
