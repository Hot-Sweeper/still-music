package app.still.music

import app.still.music.SongMatch.Want
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The phone's song matcher (SongMatch.kt): another version of a song is never taken for the one a list wants,
 * and the same recording is still found however a source spells it. The same cases as server/test/match.test.mjs.
 */
class SongMatchTest {
    // Every case of a test is checked, and all that went wrong are told at once.
    private val wrong = ArrayList<String>()
    private fun takes(w: Want, title: String, artist: String, duration: Double) {
        val f = SongMatch.fit(w, title, artist, duration)
        if (f < 0.7) wrong += "takes ${w.title} / ${w.artist} @${w.seconds} <- $title / $artist @$duration: $f"
    }
    private fun refuses(w: Want, title: String, artist: String, duration: Double) {
        val f = SongMatch.fit(w, title, artist, duration)
        if (f >= 0.7) wrong += "refuses ${w.title} / ${w.artist} @${w.seconds} <- $title / $artist @$duration: $f"
    }
    private fun check() = assertEquals(emptyList<String>(), wrong)

    /** A style remix is never the original. */
    @Test fun aStyleRemixIsNeverTheOriginal() {
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME HARDSTYLE", "vxnrsh", 104.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME (Hardstyle)", "vxnrsh", 105.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME HARDSTYLE", "vxnrsh, TRXSHBXY", 104.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME (Hardstyle)", "vxnrsh, TRXSHBXY", 105.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY, vxnrsh", 104.0), "MONTAGEM POLYCHROME HARDSTYLE", "vxnrsh, TRXSHBXY", 104.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY, vxnrsh", 104.0), "MONTAGEM POLYCHROME (Hardstyle)", "vxnrsh, TRXSHBXY", 105.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME HARDSTYLE", "TRXSHBXY", 104.0)
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME (Hardstyle)", "TRXSHBXY", 105.0)
        refuses(Want("AL NACER! - Sped Up", "ALXIKE", 120.0), "AL NACER! - JUMPSTYLE (Sped Up)", "ALXIKE", 120.0)
        refuses(Want("AL NACER! - JUMPSTYLE (Sped Up)", "ALXIKE", 120.0), "AL NACER! (Sped Up)", "ALXIKE", 120.0)
        refuses(Want("AL NACER!", "ALXIKE", 140.0), "AL NACER! - JUMPSTYLE", "ALXIKE", 140.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Jumpstyle)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name - Hardtekk", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Tekk Remix)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Techno)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Bass Boosted)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name - Nightcore", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (8D Audio)", "A", 150.0)
        refuses(Want("MONTAGEM CORAL", "A", 150.0), "MONTAGEM CORAL PHONK", "A", 150.0)
        refuses(Want("MONTAGEM CORAL", "A", 150.0), "MONTAGEM CORAL (FUNK)", "A", 150.0)
        refuses(Want("Song Name (Remix)", "A", 150.0), "Song Name (Funk Remix)", "A", 150.0)
        refuses(Want("Song Name (Funk Remix)", "A", 150.0), "Song Name (Phonk Remix)", "A", 150.0)
        refuses(Want("Long Song Name Here (Funk Remix)", "A", 150.0), "Long Song Name Here (Phonk Remix)", "A", 150.0)
        refuses(Want("Long Song Name Here", "A", 150.0), "Long Song Name Here (House Mix)", "A", 150.0)
        refuses(Want("Song Name (Skrillex Remix)", "A", 150.0), "Song Name (Remix)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Radio Edit)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Club Mix)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Extended Mix)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (VIP)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Bootleg)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Flip)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name - Rework", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Instrumental)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Acapella)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Live)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Acoustic)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Karaoke)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Cover)", "A", 150.0)
        refuses(Want("Song Name", "A", 150.0), "Song Name (Sped Up)", "A", 150.0)
        check()
    }
    /** Another word and another lead artist is another recording, whatever the length. */
    @Test fun anotherWordAndAnotherLeadIsAnotherRecording() {
        refuses(Want("MONTAGEM POLYCHROME", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME CORAL", "vxnrsh, TRXSHBXY", 104.0)
        refuses(Want("Welcome to the Sister Location", "SayMaxWell & MiatriSs", 231.6), "Welcome to the Sister Location (feat. DeltaHedron)", "JazeCinema", 234.0)
        takes(Want("Song Title Here", "A", 150.0), "Song Title Here (Official Audio)", "B, A", 150.0)
        check()
    }
    /** A source that drops the version name counts at the same length. */
    @Test fun aDroppedVersionNameCountsAtTheSameLength() {
        takes(Want("HIPNOTIZE ME - Slowed", "A", 133.0), "HIPNOTIZE ME", "A", 133.0)
        takes(Want("AL NACER! (Sped Up)", "ALXIKE", 120.0), "AL NACER!", "ALXIKE", 120.4)
        refuses(Want("AL NACER! - JUMPSTYLE (Sped Up)", "ALXIKE", 120.0), "AL NACER!", "ALXIKE", 120.0)
        refuses(Want("MONTAGEM POLYCHROME HARDSTYLE", "TRXSHBXY", 104.0), "MONTAGEM POLYCHROME", "TRXSHBXY", 104.0)
        refuses(Want("Song Name (8D Audio)", "A", 150.0), "Song Name", "A", 150.0)
        refuses(Want("Song Name (Remix)", "A", 150.0), "Song Name", "A", 150.0)
        takes(Want("Song Name (Slowed + Reverb)", "A", 180.0), "Song Name", "A", 180.0)
        refuses(Want("HIPNOTIZE ME - Slowed", "A", 133.0), "HIPNOTIZE ME", "A", 136.0)
        refuses(Want("HIPNOTIZE ME", "A", 133.0), "HIPNOTIZE ME - Slowed", "A", 133.0)
        check()
    }
    /** The same recording is found however it is spelled. */
    @Test fun theSameRecordingIsFoundHoweverItIsSpelled() {
        takes(Want("Blinding Lights", "The Weeknd", 200.0), "Blinding Lights", "The Weeknd", 201.0)
        takes(Want("Song Name", "A, B", 150.0), "Song Name", "B, A", 150.0)
        takes(Want("Song Name (feat. B)", "A", 150.0), "Song Name", "A, B", 151.0)
        takes(Want("Song Name", "A, B", 150.0), "Song Name (feat. B)", "A", 151.0)
        takes(Want("Song Name (Slowed)", "A", 150.0), "Song Name - Slowed", "A", 150.0)
        takes(Want("Song Name (Slowed + Reverb)", "A", 150.0), "Song Name - Slowed & Reverb", "A", 152.0)
        takes(Want("Song Name (Sped Up)", "A", 150.0), "Song Name (Sped Up Version)", "A", 150.0)
        takes(Want("Canção Bonita", "Beyoncé", 150.0), "Cancao Bonita", "Beyonce", 150.0)
        takes(Want("Song Name - 2011 Remaster", "A", 150.0), "Song Name", "A", 150.0)
        takes(Want("Song Name - Original Mix", "A", 150.0), "Song Name", "A", 150.0)
        takes(Want("Song Name - Radio Edit", "A", 150.0), "Song Name (Radio Edit)", "A", 150.0)
        takes(Want("Song Name - Extended Mix", "A", 300.0), "Song Name (Extended Mix)", "A", 301.0)
        takes(Want("Song Name - Skrillex Remix", "A, Skrillex", 150.0), "Song Name (Skrillex Remix)", "A, Skrillex", 150.0)
        takes(Want("Song Name (Funk Remix)", "A", 150.0), "Song Name - Funk Remix", "A", 150.0)
        takes(Want("MONTAGEM POLYCHROME HARDSTYLE", "vxnrsh", 104.0), "MONTAGEM POLYCHROME (HARDSTYLE)", "vxnrsh", 104.0)
        takes(Want("Song Name (Hardstyle Remix)", "A", 150.0), "Song Name - Hardstyle Remix", "A", 150.0)
        takes(Want("Welcome to the Sister Location (Fnaf:sl Song)", "SayMaxWell & MiatriSs", 231.6), "Welcome to the Sister Location (Fnaf:sl Song)", "SayMaxWell, MiatriSs", 232.0)
        takes(Want("Welcome to the Sister Location (feat. DeltaHedron)", "Jaze Cinema, SayMaxWell", 233.1), "Welcome to the Sister Location (feat. DeltaHedron)", "JazeCinema", 234.0)
        takes(Want("Under Pressure", "Queen"), "Under Pressure", "Queen, David Bowie", 248.0)
        takes(Want("MONTAGEM X FUNK", "A", 150.0), "MONTAGEM X FUNK", "A", 150.0)
        takes(Want("FUNK DO BOUNCE", "A", 150.0), "Funk do Bounce", "A", 151.0)
        takes(Want("BRAZILIAN PHONK MANO", "A", 150.0), "Brazilian Phonk Mano", "A", 150.0)
        takes(Want("Techno Syndrome", "The Immortals", 210.0), "Techno Syndrome", "The Immortals", 210.0)
        takes(Want("Mix It Up", "A", 150.0), "Mix It Up", "A", 150.0)
        takes(Want("Love Story (Taylor's Version)", "Taylor Swift", 235.0), "Love Story (Taylor’s Version)", "Taylor Swift", 235.0)
        takes(Want("Live Forever", "Oasis", 276.0), "Live Forever - Remastered", "Oasis", 277.0)
        check()
    }
    /** The old refusals stand. */
    @Test fun theOldRefusalsStand() {
        refuses(Want("Limousine", "X"), "Limousine (Slowed)", "X", 200.0)
        refuses(Want("FNAF 2 Song", "SayMaxWell", 250.0), "FNAF 2 Song (2026 Remake)", "SayMaxWell", 251.0)
        refuses(Want("Song", "A", 200.0), "Song", "B, A", 210.0)
        refuses(Want("Past Lives", "sapientdream", 153.0), "Past Lives", "Someone", 152.0)
        refuses(Want("Music Box Remix (feat. DeltaHedron)", "Jaze Cinema"), "Music Box Remix (feat. DeltaHedron & DHeusta)", "Jaze Cinema", 200.0)
        check()
    }

    /** Song keys are kept as imports stored them. */
    @Test fun songKeysAreKeptAsImportsStoredThem() {
        assertEquals("montagem polychrome hardstyle||vxnrsh", SongMatch.songKey("MONTAGEM POLYCHROME HARDSTYLE", "vxnrsh"))
        assertEquals("al nacer jumpstyle up|sped|alxike", SongMatch.songKey("AL NACER! - JUMPSTYLE (Sped Up)", "ALXIKE"))
        assertEquals("song skrillex|remix|a", SongMatch.songKey("Song (Skrillex Remix)", "A"))
    }

    /** An upload is read as "Artist - Title", either way round, and stays strict (match.test.mjs, December 2026). */
    @Test fun anUploadIsReadAsArtistTitleEitherWayRoundAndStaysStrict() {
        fun up(upload: String, channel: String, duration: Double) =
            SongMatch.Cand("v", upload, channel, duration, item = Unit, video = true, upload = upload, channel = channel)
        fun fit(w: Want, x: SongMatch.Cand<Unit>) = SongMatch.fit(w, x)
        val failed = ArrayList<String>()
        fun atLeast(f: Double, what: String) { if (f < 0.9) failed += "$what: $f" }
        fun none(f: Double, what: String) { if (f != 0.0) failed += "$what: $f" }
        // Found only as uploads (December 2026's missing songs).
        atLeast(fit(Want("SCROOM", "KHAOS", 85.0), up("Scroom - Khaos", "YIPPEE", 84.0)), "Scroom - Khaos")
        atLeast(fit(Want("MONTAGEM VOCA", "DJ Zarek, SUNJI, ALZO", 72.0), up("DJ Zarek, SUNJI, ALZO - MONTAGEM VOCA", "Dubstep N Trap", 74.0)), "artists - title")
        atLeast(fit(Want("Analog Horror Funk - Super Slowed", "qqPues, DJ Raulipues", 172.0), up("Analog Horror Funk - Super Slowed", "qq Pues", 173.0)), "the channel's song")
        atLeast(fit(Want("MONTAGEM VOCA", "DJ Zarek, SUNJI, ALZO", 72.0), up("DJ Zarek · SUNJI · ALZO - MONTAGEM VOCA", "Catusic", 73.0)), "artists with dots")
        // Another version, another length or nobody the list names: never.
        none(fit(Want("MONTAGEM VOCA", "DJ Zarek, SUNJI, ALZO", 72.0), up("DJ Zarek, SUNJI, ALZO - MONTAGEM VOCA (Super Slowed + Reverb)", "Almighty sounds", 108.0)), "another version")
        none(fit(Want("La La La", "Chi X", 297.0), up("Chi X (chyxz) - La La La (Phonk Remix)", "chyxz", 297.0)), "a remix")
        none(fit(Want("WASTELAND", "KHAOS", 126.0), up("WASTELAND - Mortal Kombat", "Soundtracks", 126.0)), "nobody named")
        // An ordinary song is fitted as before.
        atLeast(fit(Want("SCROOM", "KHAOS", 85.0), SongMatch.Cand("s", "SCROOM", "KHAOS", 85.0, item = Unit)), "an ordinary song")
        assertEquals(emptyList<String>(), failed)
    }

    /** The readings themselves, as app/match.js gives them: a dash first, a dot or a bar only without one. */
    @Test fun anUploadsReadings() {
        assertEquals(listOf("Scroom - Khaos" to "YIPPEE", "Khaos" to "Scroom", "Scroom" to "Khaos", "Scroom (Khaos)" to "YIPPEE"),
            SongMatch.readings("Scroom - Khaos", "YIPPEE"))
        assertEquals(listOf("A · B | C" to "ch", "B - C" to "A", "A" to "B - C", "A (B - C)" to "ch"), SongMatch.readings("x", "y", "A · B | C", "ch"))
        assertEquals(listOf("A | B" to "ch", "B" to "A", "A" to "B", "A (B)" to "ch"), SongMatch.readings("A | B", "ch"))
        assertEquals(listOf("Bare title" to "Artist"), SongMatch.readings("Bare title", "Artist"))
        // A dot splits artists now; song keys stay as imports stored them.
        assertEquals(listOf("zarek", "sunji", "alzo"), SongMatch.artistsOf("DJ Zarek · SUNJI · ALZO"))
        assertEquals("voca||djzareksunjialzo", SongMatch.songKey("VOCA", "DJ Zarek · SUNJI · ALZO"))
    }
}
