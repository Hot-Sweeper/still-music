package app.still.music

import app.still.music.MusicLink.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLinkTest {
    @Test fun spotify() {
        for ((path, kind) in mapOf("playlist" to Kind.Playlist, "album" to Kind.Album, "track" to Kind.Song)) {
            val url = "https://open.spotify.com/intl-de/$path/37i9dQZF1DX4WYpdgoIcn6?si=123"
            val link = MusicLink(url, "Spotify", kind)
            assertEquals(link, MusicLink.parse("  $url\n"))
            assertEquals(link, MusicLink.shared("Check this out!\n($url)"))
            assertEquals(kind, MusicLink.parse("play.spotify.com/$path/37i9dQZF1DX4WYpdgoIcn6")?.kind)
        }
    }

    @Test fun appleMusic() {
        for ((path, kind) in mapOf(
            "playlist/chill/pl.64ad66f4-123" to Kind.Playlist,
            "album/r%C3%BCckweg/132456" to Kind.Album,
            "album/r%C3%BCckweg/132456?l=de&i=9876" to Kind.Song,
            "song/rain/234567" to Kind.Song,
        )) {
            val url = "https://music.apple.com/de/$path"
            assertEquals(MusicLink(url, "Apple Music", kind), MusicLink.parse(url))
            assertEquals(kind, MusicLink.parse("geo.music.apple.com/us/$path")?.kind)
        }
    }

    @Test fun unsupported() {
        for (text in listOf("", "radiohead", "https://spotify.link/abcdefg", "spotify:track:abc",
            "https://open.spotify.com/playlist/", "open.spotify.com/artist/37i9dQZF1DX4WYpdgoIcn6",
            "https://open.spotify.com.invalid/track/0123456789", "https://open.spotify.com@bad.example/album/0123456789",
            "music.apple.com/de/song/xyz", "music.apple.com/us/playlist/test/1234", "https://music.apple.com/?i=3",
            "https://example.org/?url=https://open.spotify.com/track/0123456789")) {
            assertNull(text, MusicLink.shared(text))
        }
    }
}
