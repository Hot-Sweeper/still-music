package app.still.music

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.listen.Listening
import app.still.music.listen.ListeningProfile
import app.still.music.listen.ListeningProfile.ArtistSignal
import app.still.music.listen.Preference
import app.still.music.listen.SoundSpace
import org.json.JSONArray
import org.json.JSONObject

/** One row per recording, without play times, actions, playlist IDs or names. Likes
 * already sync with the library and must only enter the combined vote once. */
data class Contribution(val plays: Int, val skips: Int, val saves: Int, val extra: Double, val noticed: Boolean) {
    fun row(id: String): JSONArray = JSONArray().put(id).put(plays).put(skips).put(saves).put(extra).put(noticed)

    fun combine(other: Contribution?) = if (other == null) this else Contribution(
        plays + other.plays, skips + other.skips, saves + other.saves, extra + other.extra, noticed || other.noticed)

    fun weight(liked: Boolean): Double = ListeningProfile.clamp(
        Preference.vote(SoundSpace.Taste(plays, skips, 0, liked), includeSkips = false) + extra)

    companion object {
        fun read(a: JSONArray) = Contribution(a.getInt(1), a.getInt(2), a.getInt(3), a.getDouble(4), a.getBoolean(5))
    }
}

object SharedProfile {
    data class Device(val name: String, val here: Boolean, val at: Long, val learns: Boolean)
    data class Peers(val rows: Map<String, Contribution> = emptyMap(), val devices: List<Device> = emptyList(),
                     val synced: Long = 0, val listening: String = "", val profile: String = "",
                     val artists: Map<String, ArtistSignal> = emptyMap()) {
        val names = devices.filter { !it.here && it.learns }.map { it.name }
    }
    data class Summary(val artists: List<String>, val sounds: List<String>, val plays: Int, val skips: Int,
                       val saves: Int, val here: Boolean)

    var peers by mutableStateOf(Peers()); private set
    var waiting by mutableStateOf(false); private set
    private val prefs get() = StillMusicApp.instance.getSharedPreferences("shared-profile", 0)
    private val main get() = StillMusicApp.instance.main
    private var epoch = 0
    internal var sending = false; private set
    private var again = false
    private val tick = Runnable { sync() }

    private val code = Regex("[0-9A-Z]{4}-[0-9A-Z]{4}")

    private fun timestamp(value: Any?): Long? {
        val n = (value as? Number)?.toDouble() ?: return null
        return n.toLong().takeIf { it in 0..9_007_199_254_740_991L && it.toDouble() == n }
    }

    // Only the most recent response for this home. The local part always comes
    // directly from the meter and bounded profile, even without a connection.
    private fun parse(json: JSONObject, at: Long): Peers {
        val others = json.getJSONArray("others")
        val installations = json.getJSONArray("devices")
        val rows = (0 until others.length()).associate {
            val a = others.getJSONArray(it)
            a.getString(0) to Contribution.read(a)
        }
        val devices = (0 until installations.length()).mapNotNull {
            val d = installations.optJSONObject(it) ?: return@mapNotNull null
            val name = (d.opt("name") as? String)?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            Device(name, d.opt("here") == true, timestamp(d.opt("at")) ?: 0, d.opt("learns") != false)
        }
        val artists = mutableMapOf<String, ArtistSignal>()
        val signals = json.optJSONArray("artists") ?: JSONArray()
        for (i in 0 until signals.length()) {
            val row = signals.optJSONArray(i)?.takeIf { it.length() == 3 } ?: continue
            val name = (row.opt(0) as? String)?.takeIf { it.isNotBlank() } ?: continue
            val interest = (row.opt(1) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: continue
            val lessAt = timestamp(row.opt(2)) ?: continue
            artists[name] = ArtistSignal(interest, lessAt)
        }
        val profile = json.optString("profile").takeIf { code.matches(it) }.orEmpty()
        return Peers(rows, devices, at, json.optString("listening"), profile, artists)
    }

    fun restore() {
        val home = Sync.base ?: return
        val ticket = epoch
        StillMusicApp.io {
            if (prefs.getString("home", null) != home || !Recommendations.enabled) return@io
            val data = prefs.getString("response", null) ?: return@io
            val saved = parse(JSONObject(data), prefs.getLong("at", 0))
            main.post {
                if (ticket == epoch && peers.synced < saved.synced && Sync.base == home && Recommendations.enabled) {
                    peers = saved
                    Recommendations.refresh()
                }
            }
        }
    }

    fun clear(withdraw: Boolean) {
        epoch++
        peers = Peers()
        waiting = false
        main.removeCallbacks(tick)
        prefs.edit().remove("response").remove("at").remove("home")
            .putString("withdraw", if (withdraw) Sync.base else null).apply()
        if (withdraw) changed()
    }

    fun changed() {
        main.removeCallbacks(tick)
        if (Sync.connected) main.postDelayed(tick, 2500)
    }

    fun sync() {
        val base = Sync.base ?: return
        val token = Sync.token ?: return
        val on = Recommendations.enabled
        if (!on && prefs.getString("withdraw", null) != base) return
        if (sending) { again = true; return }
        main.removeCallbacks(tick)
        sending = true
        val ticket = epoch
        val snap = StillMusicApp.instance.library.now
        StillMusicApp.io {
            val response = runCatching {
                val rows = JSONArray()
                if (on) for (v in Recommendations.votes(snap).list) {
                    val c = v.local
                    if (c.noticed || c.plays + c.skips + c.saves > 0 || c.extra != 0.0) rows.put(c.row(v.id))
                }
                val artists = JSONArray()
                if (on) for ((name, signal) in Profile.core.artists()) {
                    // A long credit must not make home reject the whole contribution.
                    if (name.length <= 150) artists.put(JSONArray().put(name).put(signal.interest).put(signal.lessAt))
                }
                val seq = maxOf(System.currentTimeMillis(), prefs.getLong("seq", 0) + 1)
                check(prefs.edit().putLong("seq", seq).commit())
                val body = JSONObject().put("device", Connect.id).put("name", Connect.name).put("seq", seq)
                    .put("learn", on).put("words", on && Listening.needsWords).put("rows", rows).put("artists", artists)
                val json = Home.request(base, "/api/profile", token, "POST", body, read = 15000) as JSONObject
                val accepted = json.getLong("seq")
                if (accepted > seq) prefs.edit().putLong("seq", accepted).apply()
                check(accepted == seq)
                val at = System.currentTimeMillis()
                val data = parse(json, at)
                if (on) json.optJSONObject("words")?.let { Listening.acceptWords(it) }
                json.remove("words")
                data to json.toString()
            }
            main.post {
                sending = false
                if (ticket == epoch && Sync.base == base && Sync.token == token && Recommendations.enabled == on) {
                    waiting = response.isFailure
                    response.onSuccess { (data, json) ->
                        val edit = prefs.edit().remove("withdraw")
                        if (on) {
                            edit.putString("home", base).putLong("at", data.synced).putString("response", json)
                            val changed = peers.rows != data.rows || peers.artists != data.artists
                            peers = data
                            if (changed) Recommendations.refresh()
                        }
                        edit.apply()
                    }
                }
                if (again) { again = false; sync() }
            }
        }
    }

    fun summary(snap: Snapshot): Summary {
        val artists = mutableMapOf<String, Double>()
        val sounds = mutableMapOf<String, Double>()
        var plays = 0
        var skips = 0
        var saves = 0
        var here = false
        for (v in Recommendations.votes(snap).list) {
            val c = v.total
            plays += c.plays
            skips += c.skips
            saves += c.saves
            here = here || v.local.noticed || v.local.skips > 0
            if (v.weight <= 0) continue
            for (artist in snap.byId[v.id]?.artistNames.orEmpty()) {
                artists[artist] = (artists[artist] ?: 0.0) + v.weight
            }
            for (sound in SoundSpace.vibesOf(Listening.space.byId[v.id])) {
                sounds[sound] = (sounds[sound] ?: 0.0) + v.weight
            }
        }
        fun top(scores: Map<String, Double>) = scores.entries.sortedByDescending { it.value }.take(4).map { it.key }
        return Summary(top(artists), top(sounds), plays, skips, saves, here)
    }
}
