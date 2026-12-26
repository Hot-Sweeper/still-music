# Bringing the Spotify and Apple Music library over

## Bring your music over (the page for it)

The first start shows it; later it is in the + menu and in Settings, Library. One field takes everything:

- **A Spotify profile link** (profile, ⋯, Copy link to profile) shows every playlist on that profile with its cover and song count. You pick; your own are picked already, ones by other people are not.
- **Copied songs.** Spotify shows Liked songs and private playlists to nobody but their owner. In Spotify on a computer: open the list, Ctrl+A, Ctrl+C, paste. They become the playlist "Liked on Spotify", and at a home with a music source each one is also liked in Still Music when it arrives.
- **Playlist, album and song links** from Spotify and Apple Music, one or many.

Nothing is signed in to: Spotify's pages are read as any visitor sees them (`server/links.mjs`: `lookAt`, `readProfile`, `readSongs`, `readLink`). A home does the reading and makes the playlists (`POST /api/import/look`, `POST /api/import`); without a home the desktop app and the phone read by themselves and keep the playlists there. **Get the songs too** is offered when a music source that can save is on; switched off, only the lists come over. Without such a source the songs show under Missing songs until you add the files.

## Spotify

**Quickest, no developer account:** spotify.com, Account, Privacy settings, "Download your data", tick *Account data*. The mail with the zip arrives within a few days. Inside, `Playlist1.json` (sometimes `Playlist2.json`...) holds every playlist you own or saved, and `YourLibrary.json` holds liked songs and saved albums.

```json
{ "playlists": [ { "name": "late drive", "items": [
  { "track": { "trackName": "...", "artistName": "...", "albumName": "...", "trackUri": "spotify:track:..." } }
] } ] }
```

**Richer, later:** the Spotify Web API (own app in Development mode, Premium needed) also gives ISRC codes and lengths, which make matching nearly exact. Phase 3 can use it if the export matches too loosely.

## Apple Music

- **Music app (Mac, or iTunes / Apple Music on Windows):** select a playlist, File, Library, Export Playlist, *Unicode Text*. Gives a tab separated `.txt` (UTF-16) with Name, Artist, Album, Total Time and more. Or File, Library, Export Library for one big XML with every playlist.
- **privacy.apple.com:** "Request a copy of your data", Apple Media Services. Includes the Apple Music library and playlists as CSV and JSON. Works without a Mac.

## Matching

1. ISRC equal (when the source has it): match.
2. Normalised artist and title equal (lower case, accents removed, "feat." parts, brackets like "(Remastered 2011)" and "- Radio Edit" dropped), length within 3 s when known: match.
3. Otherwise the song goes to the Wanted list with store links.

## Where lossless comes from

| Source | Quality | Notes |
| --- | --- | --- |
| Qobuz store | FLAC up to 24 bit / 192 kHz | Largest lossless store, files are yours |
| Bandcamp | FLAC, ALAC | Most money goes to the artist |
| 7digital, HDtracks | FLAC, some hi-res | |
| iTunes Store purchases | AAC 256 kbit/s, no DRM | Already bought songs can be downloaded again from the Music app |
| CDs | FLAC, bit perfect | Rip with whipper (Linux) or Exact Audio Copy (Windows) |

Songs downloaded inside the Apple Music or Spotify apps are encrypted and tied to the subscription; they cannot be moved over.
