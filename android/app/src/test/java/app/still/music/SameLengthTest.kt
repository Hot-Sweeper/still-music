package app.still.music

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A list's song is kept only by a library song of about its length (12 s, app.js sameLength): one source's
 * 11 s cut of MONTAGEM POLYCHROME (2:15) once filled a Spotify Liked Songs row (December 2026).
 */
@RunWith(RobolectricTestRunner::class)
class SameLengthTest {
    private fun track(id: String, duration: Double) =
        Track(JSONObject().put("id", id).put("title", "MONTAGEM POLYCHROME").put("artist", "TRXSHBXY").put("duration", duration))

    private fun list(vararg items: JSONObject) =
        Playlist(JSONObject().put("id", "pl").put("name", "Liked").put("created", 1).put("items", JSONArray(items.toList())))

    private fun item(seconds: Double, trackId: String? = null) = JSONObject().put("title", "MONTAGEM POLYCHROME").put("artist", "TRXSHBXY")
        .put("seconds", seconds).also { if (trackId != null) it.put("trackId", trackId) }

    @Test fun anElevenSecondCutNeverKeepsTheSong() {
        val cut = track("cut", 11.0)
        val snap = Snapshot(tracks = listOf(cut), playlists = listOf(list(item(135.0), item(135.0, "cut"))))
        snap.resolve(snap.playlists[0]).forEach { assertNull(it.track) }
    }

    @Test fun theSameRecordingWithinTwelveSecondsKeepsIt() {
        val song = track("song", 140.0)
        val snap = Snapshot(tracks = listOf(song), playlists = listOf(list(item(135.0), item(135.0, "song"))))
        snap.resolve(snap.playlists[0]).forEach { assertEquals("song", it.track?.id) }
    }

    @Test fun anUnknownLengthStillLinks() {
        val song = track("song", 0.0)
        val snap = Snapshot(tracks = listOf(song), playlists = listOf(list(item(135.0, "song"), item(0.0))))
        snap.resolve(snap.playlists[0]).forEach { assertEquals("song", it.track?.id) }
    }

    @Test fun aWrongLinkedCutGivesWayToTheRightRecording() {
        val cut = track("cut", 11.0)
        val song = track("song", 135.0)
        val snap = Snapshot(tracks = listOf(cut, song), playlists = listOf(list(item(135.0, "cut"))))
        assertEquals("song", snap.resolve(snap.playlists[0]).single().track?.id)
    }
}
