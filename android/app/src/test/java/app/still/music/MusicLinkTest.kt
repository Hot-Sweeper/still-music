package app.still.music

import app.still.music.MusicLink.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun profiles() {
        for (text in listOf("https://open.spotify.com/user/some.one?si=12", "spotify:user:some.one", "Look at me https://open.spotify.com/user/some.one")) {
            val link = checkNotNull(MusicLink.shared(text)) { text }
            assertEquals(Kind.Profile, link.kind)
            assertEquals("some.one", link.id)
            assertEquals("https://open.spotify.com/user/some.one", link.page)
        }
        // A playlist's old address names its owner too.
        assertEquals(Kind.Playlist, MusicLink.parse("https://open.spotify.com/user/some.one/playlist/37i9dQZF1DX4WYpdgoIcn6")?.kind)
        assertNull(MusicLink.parse("https://open.spotify.com/user/"))
    }

    @Test fun anAppsOwnAddressBecomesAWebLink() {
        val link = MusicLink.parse("spotify:playlist:37i9dQZF1DX4WYpdgoIcn6")
        assertEquals("https://open.spotify.com/playlist/37i9dQZF1DX4WYpdgoIcn6", link?.url)
        assertEquals("Spotify:37i9dQZF1DX4WYpdgoIcn6", link?.ref)
    }

    @Test fun aPasteOfManyKeepsOrderAndDropsRepeats() {
        val ids = (1..3000).map { "song%018d".format(it) }
        val paste = (ids + ids.take(5)).joinToString("\n") { "https://open.spotify.com/track/$it?si=a" }
        assertEquals(ids, MusicLink.all(paste).map { it.id }.toList())
        assertEquals("Apple Music:9876", MusicLink.parse("https://music.apple.com/de/album/x/132456?i=9876")?.ref)
    }

    @Test fun whatBelongsOnThePage() {
        val playlist = "https://open.spotify.com/playlist/37i9dQZF1DX4WYpdgoIcn6"
        val song = "https://open.spotify.com/track/0123456789012345678901"
        assertTrue(MusicLink.needsPage("https://open.spotify.com/user/someone", true))
        assertTrue(MusicLink.needsPage("$song\nhttps://open.spotify.com/track/1123456789012345678901", true))
        assertFalse(MusicLink.needsPage(playlist, true))
        assertTrue(MusicLink.needsPage(playlist, false))
        assertFalse(MusicLink.needsPage(song, false))
        assertFalse(MusicLink.needsPage("just some words", false))
        assertFalse(MusicLink.needsPage(null, false))
    }
}
