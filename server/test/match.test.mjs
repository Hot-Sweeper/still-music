// The song matcher (app/match.js): another version of a song is never taken
// for the one a list wants, and the same recording is still found however a
// source spells it. Run: node --test server/test/*.test.mjs
// The phone's port (android SongMatch.kt) has the same cases in SongMatchTest.kt.

import test from 'node:test';
import assert from 'node:assert/strict';
import { fit, songKey } from '../../app/match.js';

const want = (title, artist, seconds) => ({ title, artist, seconds });
const found = (title, artist, duration) => ({ title, artist, duration });
// Every case of a test is checked, and all that went wrong are told at once.
let wrong = [];
const takes = (w, x) => { const f = fit(w, x); if (f < 0.7) wrong.push(`takes ${w.title} / ${w.artist} @${w.seconds} <- ${x.title} / ${x.artist} @${x.duration}: ${f.toFixed(2)}`); };
const refuses = (w, x) => { const f = fit(w, x); if (f >= 0.7) wrong.push(`refuses ${w.title} / ${w.artist} @${w.seconds} <- ${x.title} / ${x.artist} @${x.duration}: ${f.toFixed(2)}`); };
const cases = (name, body) => test(name, () => { wrong = []; body(); assert.deepEqual(wrong, []); });

cases('a style remix is never the original', () => {
  // The import that took a hardstyle remix by someone else for the song (fit 0.88).
  for (const [wa, xa] of [['TRXSHBXY', 'vxnrsh'], ['TRXSHBXY', 'vxnrsh, TRXSHBXY'], ['TRXSHBXY, vxnrsh', 'vxnrsh, TRXSHBXY'], ['TRXSHBXY', 'TRXSHBXY']]) {
    refuses(want('MONTAGEM POLYCHROME', wa, 104), found('MONTAGEM POLYCHROME HARDSTYLE', xa, 104));
    refuses(want('MONTAGEM POLYCHROME', wa, 104), found('MONTAGEM POLYCHROME (Hardstyle)', xa, 105));
  }
  refuses(want('AL NACER! - Sped Up', 'ALXIKE', 120), found('AL NACER! - JUMPSTYLE (Sped Up)', 'ALXIKE', 120));
  refuses(want('AL NACER! - JUMPSTYLE (Sped Up)', 'ALXIKE', 120), found('AL NACER! (Sped Up)', 'ALXIKE', 120));
  refuses(want('AL NACER!', 'ALXIKE', 140), found('AL NACER! - JUMPSTYLE', 'ALXIKE', 140));
  refuses(want('Song Name', 'A', 150), found('Song Name (Jumpstyle)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name - Hardtekk', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Tekk Remix)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Techno)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Bass Boosted)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name - Nightcore', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (8D Audio)', 'A', 150));
  refuses(want('MONTAGEM CORAL', 'A', 150), found('MONTAGEM CORAL PHONK', 'A', 150));
  refuses(want('MONTAGEM CORAL', 'A', 150), found('MONTAGEM CORAL (FUNK)', 'A', 150));
  refuses(want('Song Name (Remix)', 'A', 150), found('Song Name (Funk Remix)', 'A', 150));
  refuses(want('Song Name (Funk Remix)', 'A', 150), found('Song Name (Phonk Remix)', 'A', 150));
  refuses(want('Long Song Name Here (Funk Remix)', 'A', 150), found('Long Song Name Here (Phonk Remix)', 'A', 150));
  refuses(want('Long Song Name Here', 'A', 150), found('Long Song Name Here (House Mix)', 'A', 150));
  refuses(want('Song Name (Skrillex Remix)', 'A', 150), found('Song Name (Remix)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Radio Edit)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Club Mix)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Extended Mix)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (VIP)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Bootleg)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Flip)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name - Rework', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Instrumental)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Acapella)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Live)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Acoustic)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Karaoke)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Cover)', 'A', 150));
  refuses(want('Song Name', 'A', 150), found('Song Name (Sped Up)', 'A', 150));
});

cases('another word and another lead artist is another recording, whatever the length', () => {
  refuses(want('MONTAGEM POLYCHROME', 'TRXSHBXY', 104), found('MONTAGEM POLYCHROME CORAL', 'vxnrsh, TRXSHBXY', 104));
  refuses(want('Welcome to the Sister Location', 'SayMaxWell & MiatriSs', 231.6), found('Welcome to the Sister Location (feat. DeltaHedron)', 'JazeCinema', 234));
  // Only a word that names the upload, not the song, is let through.
  takes(want('Song Title Here', 'A', 150), found('Song Title Here (Official Audio)', 'B, A', 150));
});

cases('a source that drops the version name counts at the same length', () => {
  takes(want('HIPNOTIZE ME - Slowed', 'A', 133), found('HIPNOTIZE ME', 'A', 133));
  takes(want('AL NACER! (Sped Up)', 'ALXIKE', 120), found('AL NACER!', 'ALXIKE', 120.4));
  // Only a change of tempo makes the length say which cut it is: a remix can be as long as its original.
  refuses(want('AL NACER! - JUMPSTYLE (Sped Up)', 'ALXIKE', 120), found('AL NACER!', 'ALXIKE', 120));
  refuses(want('MONTAGEM POLYCHROME HARDSTYLE', 'TRXSHBXY', 104), found('MONTAGEM POLYCHROME', 'TRXSHBXY', 104));
  refuses(want('Song Name (8D Audio)', 'A', 150), found('Song Name', 'A', 150));
  refuses(want('Song Name (Remix)', 'A', 150), found('Song Name', 'A', 150));
  takes(want('Song Name (Slowed + Reverb)', 'A', 180), found('Song Name', 'A', 180));
  refuses(want('HIPNOTIZE ME - Slowed', 'A', 133), found('HIPNOTIZE ME', 'A', 136));
  refuses(want('HIPNOTIZE ME', 'A', 133), found('HIPNOTIZE ME - Slowed', 'A', 133));
});

cases('the same recording is found however it is spelled', () => {
  takes(want('Blinding Lights', 'The Weeknd', 200), found('Blinding Lights', 'The Weeknd', 201));
  takes(want('Song Name', 'A, B', 150), found('Song Name', 'B, A', 150));
  takes(want('Song Name (feat. B)', 'A', 150), found('Song Name', 'A, B', 151));
  takes(want('Song Name', 'A, B', 150), found('Song Name (feat. B)', 'A', 151));
  takes(want('Song Name (Slowed)', 'A', 150), found('Song Name - Slowed', 'A', 150));
  takes(want('Song Name (Slowed + Reverb)', 'A', 150), found('Song Name - Slowed & Reverb', 'A', 152));
  takes(want('Song Name (Sped Up)', 'A', 150), found('Song Name (Sped Up Version)', 'A', 150));
  takes(want('Canção Bonita', 'Beyoncé', 150), found('Cancao Bonita', 'Beyonce', 150));
  takes(want('Song Name - 2011 Remaster', 'A', 150), found('Song Name', 'A', 150));
  takes(want('Song Name - Original Mix', 'A', 150), found('Song Name', 'A', 150));
  takes(want('Song Name - Radio Edit', 'A', 150), found('Song Name (Radio Edit)', 'A', 150));
  takes(want('Song Name - Extended Mix', 'A', 300), found('Song Name (Extended Mix)', 'A', 301));
  takes(want('Song Name - Skrillex Remix', 'A, Skrillex', 150), found('Song Name (Skrillex Remix)', 'A, Skrillex', 150));
  takes(want('Song Name (Funk Remix)', 'A', 150), found('Song Name - Funk Remix', 'A', 150));
  takes(want('MONTAGEM POLYCHROME HARDSTYLE', 'vxnrsh', 104), found('MONTAGEM POLYCHROME (HARDSTYLE)', 'vxnrsh', 104));
  takes(want('Song Name (Hardstyle Remix)', 'A', 150), found('Song Name - Hardstyle Remix', 'A', 150));
  takes(want('Welcome to the Sister Location (Fnaf:sl Song)', 'SayMaxWell & MiatriSs', 231.6), found('Welcome to the Sister Location (Fnaf:sl Song)', 'SayMaxWell, MiatriSs', 232));
  takes(want('Welcome to the Sister Location (feat. DeltaHedron)', 'Jaze Cinema, SayMaxWell', 233.1), found('Welcome to the Sister Location (feat. DeltaHedron)', 'JazeCinema', 234));
  takes(want('Under Pressure', 'Queen'), found('Under Pressure', 'Queen, David Bowie', 248));
  // Style words that are part of the name, on both sides.
  takes(want('MONTAGEM X FUNK', 'A', 150), found('MONTAGEM X FUNK', 'A', 150));
  takes(want('FUNK DO BOUNCE', 'A', 150), found('Funk do Bounce', 'A', 151));
  takes(want('BRAZILIAN PHONK MANO', 'A', 150), found('Brazilian Phonk Mano', 'A', 150));
  takes(want('Techno Syndrome', 'The Immortals', 210), found('Techno Syndrome', 'The Immortals', 210));
  takes(want('Mix It Up', 'A', 150), found('Mix It Up', 'A', 150));
  takes(want('Love Story (Taylor\'s Version)', 'Taylor Swift', 235), found('Love Story (Taylor’s Version)', 'Taylor Swift', 235));
  takes(want('Live Forever', 'Oasis', 276), found('Live Forever - Remastered', 'Oasis', 277));
});

cases('the old refusals stand', () => {
  refuses(want('Limousine', 'X'), found('Limousine (Slowed)', 'X', 200));
  refuses(want('FNAF 2 Song', 'SayMaxWell', 250), found('FNAF 2 Song (2026 Remake)', 'SayMaxWell', 251));
  refuses(want('Song', 'A', 200), found('Song', 'B, A', 210));
  refuses(want('Past Lives', 'sapientdream', 153), found('Past Lives', 'Someone', 152));
  refuses(want('Music Box Remix (feat. DeltaHedron)', 'Jaze Cinema'), found('Music Box Remix (feat. DeltaHedron & DHeusta)', 'Jaze Cinema', 200));
});

test('song keys are kept as imports stored them', () => {
  assert.equal(songKey('MONTAGEM POLYCHROME HARDSTYLE', 'vxnrsh'), 'montagem polychrome hardstyle||vxnrsh');
  assert.equal(songKey('AL NACER! - JUMPSTYLE (Sped Up)', 'ALXIKE'), 'al nacer jumpstyle up|sped|alxike');
  assert.equal(songKey('Song (Skrillex Remix)', 'A'), 'song skrillex|remix|a');
});

test('An upload is read as "Artist - Title", either way round, and stays strict', () => {
  const up = (upload, channel, duration) => ({ title: upload, artist: channel, channel, upload, duration, video: true });
  // Found only as uploads (December 2026's missing songs).
  assert.ok(fit(want('SCROOM', 'KHAOS', 85), up('Scroom - Khaos', 'YIPPEE', 84)) >= 0.9);
  assert.ok(fit(want('MONTAGEM VOCA', 'DJ Zarek, SUNJI, ALZO', 72), up('DJ Zarek, SUNJI, ALZO - MONTAGEM VOCA', 'Dubstep N Trap', 74)) >= 0.9);
  assert.ok(fit(want('Analog Horror Funk - Super Slowed', 'qqPues, DJ Raulipues', 172), up('Analog Horror Funk - Super Slowed', 'qq Pues', 173)) >= 0.9);
  assert.ok(fit(want('MONTAGEM VOCA', 'DJ Zarek, SUNJI, ALZO', 72), up('DJ Zarek · SUNJI · ALZO - MONTAGEM VOCA', 'Catusic', 73)) >= 0.9);
  // Another version, another length or nobody the list names: never.
  assert.equal(fit(want('MONTAGEM VOCA', 'DJ Zarek, SUNJI, ALZO', 72), up('DJ Zarek, SUNJI, ALZO - MONTAGEM VOCA (Super Slowed + Reverb)', 'Almighty sounds', 108)), 0);
  assert.equal(fit(want('La La La', 'Chi X', 297), up('Chi X (chyxz) - La La La (Phonk Remix)', 'chyxz', 297)), 0);
  assert.equal(fit(want('WASTELAND', 'KHAOS', 126), up('WASTELAND - Mortal Kombat', 'Soundtracks', 126)), 0);
  // An ordinary song is fitted as before.
  assert.ok(fit(want('SCROOM', 'KHAOS', 85), found('SCROOM', 'KHAOS', 85)) >= 0.9);
});
