package app.still.music

import java.text.Normalizer
import java.util.Locale

/**
 * Is a found song (from a music source) the song a list wants? A line by
 * line port of app/match.js, so the phone decides exactly like the home and
 * the computers (MatchParityTest checks it against the JavaScript on many
 * cases, tools/match-reference.mjs).
 *
 * A song from a list is matched by its title, its artists and its length.
 * Anything that makes it another recording is a different song, never a
 * near match: a version word ("Slowed", "Remix", "Live", "Remake"), other
 * featured artists, another lead artist, or a length more than a few
 * seconds off. A style a remix is made in ("Hardstyle", "Funk Remix", "Club
 * Mix", "Radio Edit") is a version too, even at the same length. A song by nobody the list names is never taken. Anything
 * unsure is skipped, never guessed.
 *
 * JavaScript's \s, \b and \d differ from Java's and Android's (ICU), so they
 * are spelled out here as JavaScript means them.
 */
object SongMatch {
    /** A song a list wants. */
    data class Want(val title: String, val artist: String, val seconds: Double = 0.0, val album: String = "")

    /**
     * A song a source found; `item` is whatever the caller keeps with it. [video]: an upload, not a catalogue song
     * (a home's plugin may fall back to them), named [upload] on [channel] when the source says.
     */
    data class Cand<T>(val id: String, val title: String, val artist: String, val duration: Double = 0.0, val album: String = "", val albumId: String? = null, val item: T,
                       val video: Boolean = false, val upload: String? = null, val channel: String? = null)

    data class Release(val id: String, val title: String)
    class Page<T>(val albums: List<Release>, val singles: List<Release>, val top: List<Cand<T>>)

    /** A source's pages: an artist by name, an album's songs by id. Blocking; null when there is none. */
    interface Catalogue<T> {
        fun artist(name: String): Page<T>?
        fun album(id: String): List<Cand<T>>?
    }

    sealed class Result<out T> {
        data class Found<T>(val song: Cand<T>, val fit: Double, val looked: Int) : Result<T>()
        /** Nothing fits: `none` when the source found nothing at all. */
        data class Skip(val none: Boolean, val looked: Int) : Result<Nothing>()
    }

    // Words that only describe a release, never a different recording.
    private val NOISE = setOf("remaster", "remastered", "version", "original", "mix", "edit", "radio", "single", "album", "clean", "explicit", "mono", "stereo", "from", "the", "feat", "ft", "featuring", "with", "prod", "by")
    // Version words that change the recording, so they must be on both sides.
    private val DIFFERS = setOf("slowed", "reverb", "sped", "speed", "nightcore", "daycore", "remix", "live", "acoustic", "instrumental", "acapella", "extended", "karaoke", "cover", "remake", "reimagined", "rework", "reworked", "redux", "rerecorded", "bootleg", "vip", "flip", "mashup", "demo", "reprise", "orchestral", "piano", "lofi", "unplugged", "chopped", "screwed", "8d", "ultra", "super", "hyper")

    /** JavaScript's \s. */
    private const val S = "[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"
    /** JavaScript's \w, for its \b. */
    private const val W = "[A-Za-z0-9_]"
    /** \b before a word character, \b after one. */
    private const val B0 = "(?<!$W)"
    private const val B1 = "(?!$W)"

    private val marks = Regex("\\p{M}+")
    private val notWord = Regex("[^\\p{L}\\p{N}]+")
    private val year = Regex("^(19|20)[0-9][0-9]$")

    // Only for fitting songs (song keys stay as imports stored them): the styles a remix or an edit is made in,
    // versions as much as DIFFERS. Genre words that are often part of a name ("MONTAGEM X FUNK") are fine when
    // both titles have them; on one side only they are another recording.
    private val STYLES = setOf("hardstyle", "jumpstyle", "hardtekk", "hardtek", "tekk", "frenchcore", "rawstyle", "gabber", "techno", "phonk", "funk", "boosted", "bassboosted", "remixed", "mix", "edit")
    // A remix, a mix or an edit is named by the word before it: whose or which ("Skrillex Remix", "Funk Remix", "Club Mix").
    private val MADE = setOf("remix", "mix", "edit", "version", "bootleg", "flip", "rework", "reworked", "vip", "cover")
    // Only a change of tempo makes the length tell the cuts of a song apart; a remix can be as long as its original.
    private val TEMPO = setOf("slowed", "sped", "nightcore", "daycore", "screwed", "ultra", "super", "hyper")
    private val WITH_TEMPO = TEMPO + setOf("reverb", "chopped")
    // Words that name an upload, not the song in it.
    private val UPLOAD = setOf("official", "audio", "video", "lyrics", "lyric", "visualizer", "visualiser", "hd", "4k", "hq", "music", "mv")
    private val withWho = Regex("[(\\[]$S*(feat|ft|featuring|with|prod)$B1[^)\\]]*[)\\]]")
    private val fromWhere = Regex("[(\\[]$S*from$B1[^)\\]]*[)\\]]|[(\\[][^)\\]]*$B0(soundtrack|ost|motion picture|score)$B1[^)\\]]*[)\\]]")
    private val featTail = Regex("$S(feat|ft|featuring)\\.?$S.*?(?=$S[-(\\[]|\\z)")
    private val reWord = Regex("${B0}re-(record|work|make|imagine)")
    private val split = Regex("$S*(?:,|;|&|/|${B0}x$B1|${B0}and$B1|${B0}feat\\.?|${B0}ft\\.?|${B0}featuring|${B0}with|${B0}vs\\.?)$S*")
    /** artistsOf's split also takes a middle dot ("DJ Zarek · SUNJI · ALZO"); songKey's stays as imports stored it. */
    private val splitArtists = Regex("$S*(?:,|;|&|/|·|${B0}x$B1|${B0}and$B1|${B0}feat\\.?|${B0}ft\\.?|${B0}featuring|${B0}with|${B0}vs\\.?)$S*")
    private val dash = Regex("$S+[-\u2013\u2014]$S+")
    private val dotOrBar = Regex("$S+[·|]$S+")
    private val featuring = Regex("[(\\[]$S*(?:feat|ft|featuring|with)$B1\\.?$S*([^)\\]]*)[)\\]]|$S(?:feat|ft|featuring)\\.?$S(.*?)(?=$S[-(\\[]|\\z)", RegexOption.IGNORE_CASE)
    private val bareWith = Regex("[(\\[]$S*(feat|ft|featuring|with)$B1[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val firstOf = Regex(",|&| x ", RegexOption.IGNORE_CASE)

    fun fold(s: String?): String = Normalizer.normalize(s.orEmpty(), Normalizer.Form.NFKD).replace(marks, "").lowercase(Locale.ROOT)
    private fun words(s: String?): List<String> = fold(s).replace("&", " and ").split(notWord).filter { it.isNotEmpty() }

    /** A title without who it features: "Song (feat. X) - Slowed" is "song slowed". */
    fun titleWords(s: String?): List<String> {
        val t = fold(s).replace(withWho, " ").replace(fromWhere, " ").replace(featTail, " ").replace(reWord, "re$1")
        return words(t)
    }

    private fun coreOf(ws: List<String>) = ws.filter { it !in NOISE && it !in DIFFERS && !year.matches(it) }
    private fun versionOf(ws: List<String>): Set<String> = ws.filter { it in DIFFERS }.map { if (it == "speed") "sped" else if (it == "reworked") "rework" else it }.toSet()

    /** A title's words for fitting: its core and its kind (version, style, whose remix). */
    private class Cut(val core: List<String>, val kind: Set<String>)
    private fun cut(ws: List<String>): Cut {
        val kind = versionOf(ws).toMutableSet(); val rest = ArrayList<String>()
        ws.forEachIndexed { i, w ->
            // "Original Mix" is the original.
            if (w == "mix" && ws.getOrNull(i - 1) == "original") return@forEachIndexed
            if (w in STYLES) kind += if (w == "bassboosted") "boosted" else if (w == "remixed") "remix" else w
            else if (ws.getOrNull(i + 1) in MADE && w !in NOISE && w !in DIFFERS && w !in UPLOAD && !year.matches(w) && w != "up" && w != "down") kind += w
            else rest += w
        }
        return Cut(coreOf(rest), kind)
    }

    /** A song's name whatever its version: "FUNK RYZEN", "FUNK RYZEN (Super Slowed)" and "FUNK RYZEN - Sped Up" are one song. */
    private val NAMES = java.util.concurrent.ConcurrentHashMap<String, String>() // a radio asks for the whole library's names again and again
    fun songName(title: String?): String {
        val key = title.orEmpty()
        NAMES[key]?.let { return it }
        if (NAMES.size > 20000) NAMES.clear()
        return nameOf(key).also { NAMES[key] = it }
    }
    private val anyBracket = Regex("[(\\[][^)\\]]*[)\\]]")
    private val versionTail = Regex("$S[-\u2013]$S[^-\u2013]*\\z")
    private fun nameOf(title: String): String {
        fun version(s: String) = words(s).any { it in DIFFERS }
        // A bracket or a tail that names a version goes whole ("(Slowed to Perfection)"), a tail that is a name stays ("X - Part 2").
        val inner = title.replace(anyBracket) { if (version(it.value)) " " else it.value }
        val bare = versionTail.find(inner)?.let { m -> if (version(m.value)) inner.replaceRange(m.range, " ") else inner } ?: inner
        val ws = titleWords(bare)
        val name = cut(ws.filterIndexed { i, w -> !((w == "up" && ws.getOrNull(i - 1).let { it == "sped" || it == "speed" }) || (w == "down" && ws.getOrNull(i - 1) == "slowed")) }).core
        // A song may be called "Slowed" or "Funk": then that is its name.
        return (name.ifEmpty { ws.ifEmpty { titleWords(title) } }).joinToString(" ")
    }
    /** Another version of a song ("Slowed", "Remix", "Live"), not the song itself. */
    fun isVersion(title: String?): Boolean = titleWords(title).any { it in DIFFERS }

    /**
     * Songs already there, whatever their version (app/match.js songsSeen): [has] says whether one of them is
     * this song, by one of its artists (an unknown artist could be anyone); [add] puts one in and says whether it
     * was new. Suggestions never bring one song twice, slowed or sped up (December 2026).
     */
    class Seen {
        private val by = HashMap<String, HashSet<String>>()
        @Synchronized fun has(title: String?, artist: String?): Boolean {
            val there = by[songName(title)] ?: return false
            val who = artistsOf(artist)
            return who.isEmpty() || "" in there || who.any { it in there }
        }
        @Synchronized fun add(title: String?, artist: String?): Boolean {
            val fresh = !has(title, artist); val name = songName(title); val who = artistsOf(artist)
            if (name.isEmpty()) return true
            val set = by.getOrPut(name) { HashSet() }
            if (who.isEmpty()) set += "" else set += who
            return fresh
        }
    }
    fun <T> songsSeen(list: Iterable<T> = emptyList(), title: (T) -> String?, artist: (T) -> String?) = Seen().also { s -> for (x in list) s.add(title(x), artist(x)) }

    /** "DJ Paul Elstak" is "Paul Elstak", "The Prodigy" is "Prodigy": a title in front of a name is not part of it. */
    fun artistsOf(s: String?): List<String> = fold(s).split(splitArtists).map { a ->
        val w = words(a).toMutableList()
        if (w.size > 1 && w[0] in setOf("dj", "mc", "the")) w.removeAt(0)
        w.joinToString("")
    }.filter { it.isNotEmpty() }

    /** Who a title says it features: "Song (feat. A & B)" is {a, b}; empty when it names nobody. */
    fun featuring(title: String?): Set<String> {
        val m = featuring.find(title.orEmpty()) ?: return emptySet()
        return artistsOf(m.groups[1]?.value ?: m.groups[2]?.value).toSet()
    }

    /** A key that finds the same song in two lists, whatever their spelling: title core, version, first artist. */
    fun songKey(title: String?, artist: String?): String {
        val ws = titleWords(title)
        val lead = fold(artist).split(split).map { words(it).joinToString("") }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return "${coreOf(ws).joinToString(" ")}|${versionOf(ws).sorted().joinToString(" ")}|$lead"
    }

    /** How alike two cores are, 0 to 1. */
    private fun likeness(x: List<String>, y: List<String>): Double {
        if (x.isEmpty() || y.isEmpty()) return if (x.joinToString(" ") == y.joinToString(" ")) 1.0 else 0.0
        if (x.joinToString(" ") == y.joinToString(" ")) return 1.0
        val sa = x.toSet(); val sb = y.toSet()
        val both = sa.count { it in sb }
        return (2.0 * both) / (sa.size + sb.size)
    }

    /** How well a found song fits a wanted one, 0 to 1; 0 means it is a different song. */
    fun fit(want: Want, title: String, artist: String, duration: Double): Double {
        val w = cut(titleWords(want.title)); val x = cut(titleWords(title))
        val d = if (want.seconds > 0 && duration > 0) Math.abs(want.seconds - duration) else null
        val wv = w.kind; val xv = x.kind
        // A source sometimes drops the version from a title: a found song naming no version counts only at the same
        // length to the second, and only for a change of tempo ("Slowed", "Sped Up"): a remix or a style can be
        // exactly as long as the original.
        val unnamed = xv.isEmpty() && wv.any { it in TEMPO } && wv.all { it in WITH_TEMPO } && d != null && d <= 1
        if (wv != xv && !unnamed) return 0.0
        val t = likeness(w.core, x.core)
        if (t < 0.75) return 0.0
        // A word one title has and the other has not, besides what names an upload ("Official Audio").
        val other = w.core.any { it !in x.core && it !in UPLOAD } || x.core.any { it !in w.core && it !in UPLOAD }
        // A word more or less in the name is another mix unless the length says otherwise.
        if (t < 1 && !(d != null && d <= 2)) return 0.0
        // Both name who they feature, and not the same people: another collab.
        val wf = featuring(want.title); val xf = featuring(title)
        if (wf.isNotEmpty() && xf.isNotEmpty() && wf != xf) return 0.0
        val wa = artistsOf(want.artist); val xa = artistsOf(artist)
        // Featured artists often sit in the title instead of the artists, on either side.
        val wAll = (wa + wf).toSet(); val xAll = (xa + xf).toSet()
        // A different length means a different recording (or the wrong song with the same name).
        if (d != null && d > 12) return 0.0
        val length = if (d == null) 0.6 else if (d <= 2) 1.0 else if (d <= 5) 0.85 else 0.5
        val shared = wa.count { it in xAll }
        val a: Double
        if (wa.isEmpty()) a = 0.5
        else if (shared == 0) return 0.0
        else {
            // The lead artists must be on both sides. Another lead counts only at the same length to the second, and
            // with the same name: another word as well is someone else's mix ("MONTAGEM POLYCHROME CORAL" by vxnrsh).
            val leadsMeet = wa[0] in xAll && (xa.isEmpty() || xa[0] in wAll)
            if (!leadsMeet && !(d != null && d <= 1 && !other)) return 0.0
            a = if (leadsMeet) (if (shared == wa.size) 1.0 else 0.9) else 0.7
        }
        if (a < 0.9 && d != null && d > 5) return 0.0
        return t * 0.45 + a * 0.35 + length * 0.2
    }

    /**
     * An upload read as songs (app/match.js readings): its name is usually "Artist - Title (Version)",
     * sometimes "Title - Artist", or a bare title from the artist's own channel. Title and artist of each reading.
     */
    fun readings(title: String, artist: String, upload: String? = null, channel: String? = null): List<Pair<String, String>> {
        val name = upload?.ifEmpty { null } ?: title
        val by = channel?.ifEmpty { null } ?: artist
        val out = arrayListOf(name to by)
        // A dash splits artist from title; a middle dot or a bar only when there is no dash
        // ("DJ Zarek · SUNJI · ALZO - MONTAGEM VOCA" lists its artists with dots).
        val parts = name.split(dash).takeIf { it.size > 1 } ?: name.split(dotOrBar)
        if (parts.size > 1) {
            val a = parts[0]; val b = parts.drop(1).joinToString(" - ")
            out += b to a
            out += a to b
            // "Analog Horror Funk - Super Slowed" from qq Pues: the channel's song, its version after the dash.
            out += "$a ($b)" to by
        }
        return out
    }

    /** A found song's fit; an upload is fitted in each of its readings and the best one counts, as strictly as any song. */
    fun <T> fit(want: Want, x: Cand<T>): Double =
        if (x.video) readings(x.title, x.artist, x.upload, x.channel).maxOf { (t, a) -> fit(want, t, a, x.duration) }.coerceAtLeast(0.0)
        else fit(want, x.title, x.artist, x.duration)

    /**
     * Two searches, then the lead artist's releases of this title; the best fit at 0.7 or more, else a skip.
     * `search(q, n)` throws when the source cannot be reached; that only counts before anything was found.
     */
    fun <T> match(want: Want, search: (String, Int) -> List<Cand<T>>, catalogue: Catalogue<T>?): Result<T> {
        val firstArtist = want.artist.split(firstOf)[0].trim()
        val bare = want.title.replace(bareWith, "").trim()
        val seen = LinkedHashMap<String, Double>()
        val hits = ArrayList<Cand<T>>()
        var best: Cand<T>? = null
        var bestFit = 0.0
        for (q in listOf("$firstArtist $bare", "$bare ${want.artist}")) {
            val found = try { search(q.trim(), 12) } catch (e: Exception) { if (seen.isEmpty()) throw e; emptyList() }
            for (x in found) {
                if (seen.containsKey(x.id)) continue
                hits += x
                val f = fit(want, x)
                seen[x.id] = f
                if (f > bestFit) { best = x; bestFit = f }
            }
            if (bestFit >= 0.9) break
        }
        if (bestFit < 0.9 && catalogue != null) {
            try {
                for (x in fromReleases(want, firstArtist, catalogue, hits)) {
                    if (seen.containsKey(x.id)) continue
                    val f = fit(want, x)
                    seen[x.id] = f
                    if (f > bestFit) { best = x; bestFit = f }
                }
            } catch (_: Exception) { /* the search's answer stands */ }
        }
        val b = best
        if (b != null && bestFit >= 0.7) return Result.Found(b, Math.round(bestFit * 100) / 100.0, seen.size)
        return Result.Skip(seen.isEmpty(), seen.size)
    }

    /**
     * The songs on releases that may hold this title (six releases at most): releases named exactly like the song or
     * its album first, then near names. Strangers' releases of the same name never count.
     */
    private fun <T> fromReleases(want: Want, name: String, catalogue: Catalogue<T>, hits: List<Cand<T>>): List<Cand<T>> {
        val w = cut(titleWords(want.title))
        fun core(title: String) = coreOf(titleWords(title)).joinToString(" ")
        fun near(title: String): Boolean { val t = cut(titleWords(title)); return (t.kind == w.kind || t.kind.isEmpty()) && likeness(w.core, t.core) >= 0.75 }
        fun exact(title: String) = core(title) == core(want.title) || (want.album.isNotEmpty() && core(title) == core(want.album))
        val wa = artistsOf(want.artist)
        val ours = hits.filter { x -> !x.albumId.isNullOrEmpty() && artistsOf(x.artist).any { it in wa } }.map { Release(it.albumId!!, it.album) }
        val page = if (name.isNotEmpty()) runCatching { catalogue.artist(name) }.getOrNull() else null
        val own = (page?.singles.orEmpty() + page?.albums.orEmpty())
        // A popular song on an album whose name is not the song's.
        val popular = page?.top.orEmpty().filter { !it.albumId.isNullOrEmpty() && near(it.title) }.map { Release(it.albumId!!, it.title) }
        val ids = ArrayList<String>()
        fun add(r: Release) { if (r.id.isNotEmpty() && r.id !in ids) ids += r.id }
        val all = ours + own + popular
        for (r in all) if (exact(r.title)) add(r)
        for (r in all) if (near(r.title)) add(r)
        val out = ArrayList<Cand<T>>()
        for (id in ids.take(6)) {
            val tracks = runCatching { catalogue.album(id) }.getOrNull()
            for (x in tracks.orEmpty()) if (near(x.title)) out += x
        }
        return out
    }
}
