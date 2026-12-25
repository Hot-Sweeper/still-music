package app.still.music

import android.content.Context
import android.content.SharedPreferences
import app.still.kit.AndroidPackChecks
import app.still.kit.PacksState
import app.still.kit.packs.FolderPackStore
import app.still.kit.packs.Json
import app.still.kit.packs.StillPacks
import java.io.File

/**
 * Still packs in Still Music for Android (still-ecosystem plans/PACK-FORMAT.md; the web's app/packs.js). A pack
 * changes how the app looks, sits, sounds and answers to gestures: exactly what `contracts/` offers the phone
 * (assets/still-contract.json, made from them by `node scripts/still/build-ui.mjs`). Never what keeps it safe:
 * home, plugins and updates are not packable. The engine is the kit's (app.still.kit.packs.StillPacks, the twin
 * of still-packs.js); the packs live in the app's private files/packs/.
 */
object Packs {
    /** The contract for the phone: the contracts as the shared build writes them, without what is "later" here. */
    fun contract(context: Context): String? =
        runCatching { context.assets.open("still-contract.json").use { it.readBytes().decodeToString() } }.getOrNull()

    /** The packs the app runs on now: set by the UI's root (rememberStillPacks), null before it or in plain tests. */
    @Volatile var state: PacksState? = null
        set(v) {
            field = v
            // The UI let go of its engine: the one for the rest of the app reads what it left behind.
            if (v == null) runCatching { quiet?.reload() }
        }

    private var context: Context? = null
    private var quiet: StillPacks? = null

    /**
     * Before anything reads a setting (StillMusicApp). A new start reads the packs afresh (a test's app is a new
     * one with its own files each time), and every place that keeps a setting reads it again.
     */
    fun init(context: Context) {
        this.context = context.applicationContext
        quiet = null
        Packed.changed()
    }

    /**
     * The engine: the UI's while it is there, else one the app keeps for itself (playback in the background reads
     * settings before any screen opened). Both read the same files/packs/.
     */
    fun engine(): StillPacks? = state?.engine ?: quiet ?: context?.let { c ->
        runCatching {
            val text = contract(c)
            @Suppress("UNCHECKED_CAST") val parsed = text?.let { Json.parse(it) as? Map<String, Any?> }
            StillPacks("still-music", c.getString(R.string.app_name), "phone", parsed, FolderPackStore(File(c.filesDir, "packs")),
                c.resources.configuration.locales[0].language, AndroidPackChecks(c))
        }.getOrNull()?.also { quiet = it }
    }

    /** A pack (or Still's own default) for a setting nobody set by hand. */
    fun default(key: String, fallback: Boolean): Boolean = Packed.bool(key, fallback)
}

/**
 * Settings a pack may change (contracts/settings.json), kept by the packs engine like on the computer (app/packs.js
 * PACKED): your own choice wins over every pack, sync takes it to your other devices with the kit's own rules, and
 * a pack's default fills in where you chose nothing. Each place that keeps one reads it into its own state with
 * [follow], so playback and drawing never wait on the engine.
 */
object Packed {
    private val readers = LinkedHashMap<String, () -> Unit>()

    /** Runs [read] now and again whenever a pack or the person changes a setting; [who] keeps one reader per place. */
    fun follow(who: String, read: () -> Unit) { synchronized(readers) { readers[who] = read }; read() }

    /** A pack, the person or sync changed something: every place reads its settings again. */
    fun changed() = synchronized(readers) { readers.values.toList() }.forEach { runCatching(it) }

    fun value(key: String): Any? = runCatching { Packs.engine()?.setting(key) }.getOrNull()
    fun bool(key: String, fallback: Boolean): Boolean = value(key) as? Boolean ?: fallback
    fun text(key: String, fallback: String): String = value(key) as? String ?: fallback
    fun number(key: String, fallback: Double): Double = (value(key) as? Number)?.toDouble() ?: fallback

    /** Your own choice for [key] (null takes it back: the pack's or Still's again). */
    fun set(key: String, v: Any?) {
        runCatching { Packs.engine()?.setUserSetting(key, v) }
        changed()
    }

    /** You chose [key] yourself (not a pack, not Still's default). */
    fun yours(key: String): Boolean = runCatching { Packs.engine()?.resolved?.settings?.get(key)?.from == "user" }.getOrDefault(false)

    /**
     * What a setting was kept as before packs (SharedPreferences "still", the desktop's own names) and the
     * contract key it moved to. Moved once, at the first start with packs (the desktop's moveSettings): the old
     * value becomes your own choice and the old entry goes. Device-bound choices (theme, sound, the library's
     * own order, speed) stay where they are.
     */
    internal val MOVED: List<Pair<String, String>> = listOf(
        "haptics" to "feel.haptics",
        "np-light" to "player.coverLight",
        "page-light" to "pages.coverLight",
        "bounce" to "cover.bounce",
        "live-bars" to "rows.live",
        "mark-live" to "logo.live",
        "autoplay" to "playback.autoplay",
        "xfade" to "playback.crossfade",
        "xfade-style" to "playback.crossfadeStyle",
        "xfade-amount" to "playback.crossfadeAmount",
        "shuffle-memory" to "shuffle.memory",
        "hits-button" to "player.goosebumps",
        "lib-sort" to "library.sort",
        "lib-albums" to "library.albums",
        "lib-artists" to "library.artists",
        "lib-missing" to "library.missing",
    )

    /** The old value as the contract takes it, or null when it was the default anyway or means something else here. */
    internal fun moved(old: String, v: Any?, prefs: SharedPreferences): Any? = when (old) {
        // "" was Cover light's default (Glow), and an old Now Playing switch turned off meant Off.
        "np-light" -> (v as? String)?.takeIf { it == "off" || it == "glow" || it == "deep" }
        "page-light" -> (v as? String)?.takeIf { it == "off" || it == "glow" }
        "bounce" -> (v as? Number)?.toDouble()?.takeIf { it.isFinite() }?.coerceIn(0.0, 2.0)
        // Your own order of the playlists stays on this phone with the library (ListSort).
        "lib-sort" -> (v as? String)?.takeIf { it == "played" || it == "added" || it == "name" }
        else -> v
    }

    /** The move, once: run at start, before anything reads its settings. */
    fun move(prefs: SharedPreferences) {
        val engine = Packs.engine() ?: return
        val all = prefs.all
        val e = prefs.edit()
        var any = false
        // Before Cover light there was one switch, off by default: a phone that turned it off keeps it off.
        if (!all.containsKey("np-light") && all["np-cover"] == false) runCatching { engine.setUserSetting("player.coverLight", "off") }.onSuccess { any = true }
        if (all.containsKey("np-cover")) e.remove("np-cover")
        for ((old, key) in MOVED) {
            if (!all.containsKey(old)) continue
            val v = moved(old, all[old], prefs)
            val mine = runCatching { engine.resolved.settings[key]?.from == "user" }.getOrDefault(false)
            if (v != null && !mine) runCatching { engine.setUserSetting(key, v) }.onSuccess { any = true }
            // Your own order is no setting: it stays (ListSort reads it).
            if (old == "lib-sort" && all[old] == "custom") continue
            e.remove(old)
        }
        e.apply()
        if (any) changed()
    }
}

/**
 * The phone layout as the packs and you chose it (the web's paintLayout, contracts/layouts.json, phone): Still's
 * own or Base, and in either which tabs show in which order, where they sit, the mini player as a floating pill
 * or a bar, the player opening as a sheet or the whole screen, the library as a list or a grid, and Home's sections.
 */
data class PackLayout(
    val base: Boolean,
    val tabsTop: Boolean,
    val playerSheet: Boolean,
    /** The mini player as a bar edge to edge (Base's) instead of Still's floating pill. */
    val miniBar: Boolean = base,
    /** The tabs, in their order: Page names (home, search, library, settings). */
    val tabs: List<String> = DEFAULT_TABS,
    val libraryGrid: Boolean = false,
    /** Home's sections in order, or null for Still Music's own order on the phone (nothing chosen). */
    val home: List<String>? = null,
    /** The name of the pack that speaks about the tabs (Base, or one that sets tabs.*), or null: Still's own. */
    val tabsFrom: String? = null,
) {
    /** The tabs are on screen with Navigation at [nav] (Nav.layout: yours, else the pack's, else Swipe). */
    fun bar(nav: NavLayout): Boolean = nav.hasBar

    companion object {
        val DEFAULT_TABS = listOf("home", "search", "library")
        val Still = PackLayout(base = false, tabsTop = false, playerSheet = false)

        fun of(state: PacksState?): PackLayout = of(state?.engine)

        fun of(engine: StillPacks?): PackLayout {
            val l = engine?.layout() ?: return Still
            val o = l.options
            val base = l.name == "base"
            val tabs = (o["tabs.shown"] as? List<*>)?.filterIsInstance<String>()?.filter { it in TABS }?.distinct()
                ?.let { if ("home" in it) it else listOf("home") + it } ?: DEFAULT_TABS
            // Home's order: only when a pack or you chose one; Still's own default keeps the phone's own order.
            val home = (o["home.sections"] as? List<*>)?.filterIsInstance<String>()
                ?.takeIf { runCatching { engine.resolved.layout.options["home.sections"]?.from }.getOrNull().let { f -> f != null && f != app.still.kit.packs.Look.STILL_ID } }
            // Who speaks about the tabs: a pack that set tabs.*, else a pack that picked Base (its tabs always show).
            val tabsBy = listOf("tabs.shown", "tabs.position").firstNotNullOfOrNull { k ->
                runCatching { engine.resolved.layout.options[k]?.from }.getOrNull()?.takeIf { it != app.still.kit.packs.Look.STILL_ID && it != "user" }
            } ?: runCatching { engine.resolved.layout.from }.getOrNull()?.takeIf { base && it != app.still.kit.packs.Look.STILL_ID }
                ?.let { if (it == "user") app.still.kit.packs.Look.BASE_ID else it }
            return PackLayout(
                base = base,
                tabsTop = o["tabs.position"] == "top",
                playerSheet = (o["player.open"] ?: if (base) "sheet" else "full") == "sheet",
                miniBar = (o["mini.style"] ?: if (base) "bar" else "floating") == "bar",
                tabs = tabs,
                libraryGrid = o["library.view"] == "grid",
                home = home,
                tabsFrom = tabsBy?.let { id -> engine.row(id)?.name ?: id },
            )
        }

        private val TABS = setOf("home", "search", "library", "settings")
    }
}
