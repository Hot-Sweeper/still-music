package app.still.music

import androidx.compose.ui.semantics.getOrNull
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

/** A deck that only remembers what it was asked, for screens without a player. */
class FakeDeck : Deck {
    override var currentId by mutableStateOf<String?>(null)
    override var playing by mutableStateOf(false)
    override var loading by mutableStateOf(false)
    override var upNext by mutableStateOf<List<QueueEntry>>(emptyList())
    override var previousId by mutableStateOf<String?>(null)
    override var shuffle by mutableStateOf(false)
    override var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    override var from by mutableStateOf("")
    override var durationMs by mutableLongStateOf(0L)
    var position = 0L
    val calls = mutableListOf<String>()

    override fun positionMs() = position
    override fun play(ids: List<String>, start: Int, from: String) {
        calls += "play:${ids.joinToString(",")}@$start"
        currentId = ids[start]; this.from = from; playing = true
        upNext = ids.drop(start + 1).mapIndexed { i, id -> QueueEntry(id, start + 1 + i, false) }
    }
    override fun toggle(at: Long) { calls += "toggle"; playing = !playing }
    /** The songs before the current one, nearest first, as the real player has them. */
    private var history by mutableStateOf(emptyList<String>())
    override val earlier: List<String> get() = if (previousId != null && history.firstOrNull() == previousId) history else listOfNotNull(previousId)

    /**
     * A player that has not answered yet: skips and seeks wait (in order) until [catchUp], as a
     * player in another process or on another device does for a moment.
     */
    var lag = false
    private val waiting = mutableListOf<() -> Unit>()
    /** The player answers: everything asked of it while it lagged happens now, in order. */
    fun catchUp() { val w = waiting.toList(); waiting.clear(); w.forEach { it() } }
    private fun later(block: () -> Unit) { if (lag) waiting += block else block() }

    /** Moves on like the real player: the next song plays, the one that played becomes the one before. */
    override fun next() {
        calls += "next"
        later {
            val to = upNext.firstOrNull() ?: return@later
            val back = earlier
            history = listOfNotNull(currentId) + back
            previousId = currentId; currentId = to.id; upNext = upNext.drop(1)
        }
    }
    override fun previous() { calls += "previous" }
    /** Back like the real player: the one before plays, the one that played is next again. */
    override fun previousSong() {
        calls += "previousSong"
        later {
            val to = previousId ?: return@later
            val back = earlier.drop(1)
            currentId?.let { upNext = listOf(QueueEntry(it, 0, false)) + upNext }
            currentId = to; previousId = back.firstOrNull(); history = back
        }
    }
    override fun seek(ms: Long) { calls += "seek:$ms"; later { position = ms } }
    /** Queued by hand like the real player: Play next right after the current song, Add to queue after the songs queued before. */
    private var slot = 1000
    override fun insertAll(ids: List<String>, next: Boolean): List<String> {
        ids.forEach { calls += if (next) "playNext:$it" else "addToQueue:$it" }
        val at = if (next) 0 else upNext.takeWhile { it.queued }.size
        upNext = upNext.take(at) + ids.map { QueueEntry(it, slot++, true) } + upNext.drop(at)
        return emptyList()
    }
    override fun jump(entry: QueueEntry) { calls += "jump:${entry.id}" }
    override fun remove(entry: QueueEntry) { calls += "remove:${entry.id}"; upNext = upNext - entry }
    override fun move(entry: QueueEntry, places: Int) { calls += "move:${entry.id}:$places" }
    override fun shuffleTo(on: Boolean) { calls += "shuffle:$on"; shuffle = on }
    override fun cycleRepeat() { calls += "repeat" }
    override var playingOn by mutableStateOf<Device?>(null)
    override var otherDevices by mutableStateOf<List<Device>>(emptyList())
    override var canConnect by mutableStateOf(true)
    override fun playOn(device: Device?) {
        calls += "playOn:${device?.name ?: "here"}"
        // As Still Connect does: the switch is on its way until [land] (or at once, for the screens that only need the result).
        if (switching) handoff = Handoff((handoff?.n ?: 0) + 1, device, playingOn, playing, Handoff.State.Going) else playingOn = device
    }
    override var handoff by mutableStateOf<Handoff?>(null)
    /** Play on leaves the switch on its way, as a real one is until the device it went to is heard. */
    var switching = false
    /** The device it went to is heard there ([Handoff.State.Done]), or not in time ([Handoff.State.Failed]: it stays). */
    fun land(state: Handoff.State = Handoff.State.Done) {
        val h = handoff ?: return
        if (state == Handoff.State.Done) playingOn = h.to
        handoff = h.copy(state = state)
    }
}

/** A small library of made-up songs with painted covers. */
object Fixtures {
    const val longCredit = "MXZI, DJ Samir, Tyree Cooper, Gomes & Polychrome"

    data class Song(val id: String, val title: String, val artist: String, val album: String, val seconds: Int, val hue: Int)

    val songs = listOf(
        Song("night-drive", "Night Drive", "Neon Harbor", "Coastline", 214, 0xFF3B5BDB.toInt()),
        Song("paper-moons", "Paper Moons", "Ivy Lane", "Paper Moons", 187, 0xFFE8590C.toInt()),
        Song("glass-garden", "Glass Garden", "The Quiet Hours", "Greenhouse", 243, 0xFF2F9E44.toInt()),
        Song("low-tide", "Low Tide", "Neon Harbor", "Coastline", 199, 0xFF1098AD.toInt()),
        Song("satellites", "Satellites", "Mara Vale", "Orbit", 228, 0xFF7048E8.toInt()),
        Song("copper-sky", "Copper Sky", "Ivy Lane", "Paper Moons", 205, 0xFFD9480F.toInt()),
        Song("slow-motion", "Slow Motion", "Juno Park", "Afterglow", 176, 0xFFC2255C.toInt()),
        Song("blue-hour", "Blue Hour", "The Quiet Hours", "Greenhouse", 262, 0xFF1C7ED6.toInt()),
        Song("polaroid", "Polaroid", "Mara Vale", "Orbit", 191, 0xFFF08C00.toInt()),
        Song("open-water", "Open Water", "Neon Harbor", "Coastline", 233, 0xFF0B7285.toInt()),
        Song("first-light", "First Light", "Juno Park", "Afterglow", 207, 0xFFE64980.toInt()),
        Song("static-hearts", "Static Hearts", "Solenne", "Frequencies", 219, 0xFF5F3DC4.toInt()),
    )

    val playlistId = "pl-roadtrip"

    fun track(s: Song, i: Int) = Track(
        JSONObject().put("id", s.id).put("title", s.title).put("artist", s.artist).put("album", s.album).put("duration", s.seconds)
            .put("hasCover", true).put("added", 1_760_000_000_000L - i * 86_400_000L).put("file", "${s.id}.opus")
    )

    val tracks by lazy { songs.mapIndexed { i, s -> track(s, i) } }
    fun t(id: String) = tracks.first { it.id == id }

    fun playlist(): Playlist {
        val items = JSONArray()
        listOf("night-drive", "satellites", "paper-moons").forEach { items.put(PlaylistItem.of(t(it)).raw) }
        items.put(JSONObject().put("title", "Harbour Lights").put("artist", "Solenne").put("album", "Frequencies").put("seconds", 201))
        items.put(JSONObject().put("title", "Long Way Home").put("artist", "Juno Park").put("album", "Afterglow").put("seconds", 240))
        listOf("blue-hour", "open-water").forEach { items.put(PlaylistItem.of(t(it)).raw) }
        return Playlist(JSONObject().put("id", playlistId).put("name", "Road trip").put("source", "Spotify").put("created", 1).put("items", items))
    }

    fun playlist2(): Playlist {
        val items = JSONArray()
        listOf("glass-garden", "blue-hour", "first-light", "slow-motion").forEach { items.put(PlaylistItem.of(t(it)).raw) }
        return Playlist(JSONObject().put("id", "pl-sunday").put("name", "Sunday morning").put("source", "Still Music").put("created", 2).put("items", items))
    }

    /** Let the last profile callback finish before Robolectric discards this test's main looper.
     * The next test can reuse the same singleton with a new application and fake home. */
    fun awaitProfileIdle() {
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val until = System.nanoTime() + 5_000_000_000L
        while (SharedProfile.sending) {
            main.idle()
            check(System.nanoTime() < until) { "Profile exchange still in flight" }
            if (SharedProfile.sending) Thread.sleep(5)
        }
    }

    /** Puts the made-up library in place of the app's, with covers already in memory. */
    fun load(): Library {
        val lib = StillMusicApp.instance.library
        // Where this phone plays is kept across tests in one JVM (PhoneOutput.current); headphones another test
        // plugged in would otherwise still be "connected". Read it again from this test's own audio.
        PhoneOutput.refresh()
        Sync.pretend("Ares", 1284)
        Sound.hold()
        lib.set(
            Snapshot(
                tracks = tracks,
                playlists = listOf(playlist(), playlist2()),
                likes = listOf("satellites", "night-drive", "glass-garden"),
                history = listOf("night-drive", "paper-moons", "glass-garden", "satellites", "copper-sky", "low-tide"),
                mixes = listOf(
                    Mix("mix-1", StillMusicApp.text(R.string.mix_named, "Neon Harbor"), listOf(t("night-drive"), t("low-tide"), t("open-water"), t("satellites"), t("blue-hour"))),
                    Mix("mix-2", StillMusicApp.text(R.string.mix_named, "Ivy Lane"), listOf(t("paper-moons"), t("copper-sky"), t("polaroid"), t("first-light"))),
                    Mix("mix-3", StillMusicApp.text(R.string.mix_named, "Juno Park"), listOf(t("slow-motion"), t("first-light"), t("static-hearts"), t("glass-garden"))),
                ),
            )
        )
        tracks.forEachIndexed { i, tr -> paint(tr.id, songs[i].hue, i) }
        return lib
    }

    /** A cover: a soft two-colour gradient with a glow, different for every song. */
    fun paint(key: String, hue: Int, seed: Int) {
        for (px in listOf(160, 400, 1080)) {
            // Small enough that all of them stay in Covers' memory at once.
            val n = minOf(px, 360)
            val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val dark = android.graphics.Color.argb(255, (android.graphics.Color.red(hue) * 0.25).toInt(), (android.graphics.Color.green(hue) * 0.25).toInt(), (android.graphics.Color.blue(hue) * 0.3).toInt())
            c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, n.toFloat(), n.toFloat(), hue, dark, Shader.TileMode.CLAMP) })
            val cx = n * (0.25f + (seed % 3) * 0.25f)
            val cy = n * (0.3f + (seed % 2) * 0.35f)
            c.drawCircle(cx, cy, n * 0.42f, Paint().apply { shader = RadialGradient(cx, cy, n * 0.42f, android.graphics.Color.argb(150, 255, 255, 255), android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP) })
            Covers.put(key, px, bmp.asImageBitmap())
        }
    }

    /** What a music source answers for "night" in the tests. */
    fun found(): List<WebSong> = listOf(
        web("aBcDeF12345", "Night Drive", "Neon Harbor", "Coastline", have = "night-drive"),
        web("ZyXwVu98765", "Nightfall", "Aurora Fields", "Northern Songs"),
        web("Qwerty01234", "Night Swim", "Lumen", "Night Swim", explicit = true),
        web("Asdfgh56789", "Midnight City Lights", "Palo Verde", "Late Shows"),
    ).onEachIndexed { i, x -> paint("yt:" + x.id, listOf(0xFF364FC7, 0xFF087F5B, 0xFF862E9C, 0xFFE67700)[i].toInt(), i) }

    private fun web(id: String, title: String, artist: String, album: String, have: String? = null, explicit: Boolean = false): WebSong {
        val o = JSONObject().put("id", id).put("title", title).put("artist", artist).put("album", album).put("duration", 200).put("explicit", explicit)
            .put("cover", "https://lh3.googleusercontent.com/$id=w1200-h1200-l90-rj")
        if (have != null) o.put("have", have) else o.put("have", JSONObject.NULL)
        return WebSong.from(o)
    }

    const val LRC = """[00:12.00]Headlights on the empty road
[00:16.50]Radio low, the city slows
[00:21.00]Every sign a silver line
[00:25.40]Counting exits, losing time
[00:30.00]Night drive, night drive
[00:34.20]Hold the wheel and hold the sky
[00:38.80]Night drive, night drive
[00:43.10]Leave the lights of town behind
[00:48.00]
[00:52.00]Window down, the air is cold"""
}

/**
 * Now Playing's queue or lyrics the way TalkBack reaches them: the big title's custom action ("Queue", "Lyrics").
 * Sighted, the queue rises with a swipe up and the lyrics come from the song menu.
 */
fun androidx.compose.ui.test.junit4.ComposeTestRule.openPanel(label: String) {
    val has = androidx.compose.ui.test.SemanticsMatcher("has the action $label") { n ->
        n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions)?.any { it.label == label } == true
    }
    val node = onAllNodes(has).fetchSemanticsNodes().first()
    val action = node.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == label }
    runOnUiThread { action.action() }
    waitForIdle()
}
