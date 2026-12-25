# Bringing the Spotify and Apple Music library over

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
