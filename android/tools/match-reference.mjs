// The matching rules of app/match.js on many made-up cases, written as a
// table the phone's port (SongMatch.kt) must reproduce exactly
// (MatchParityTest). Run: node android/tools/match-reference.mjs > android/app/src/test/resources/match-cases.tsv
import { fit, songKey, titleWords, artistsOf, featuring, songName, songsSeen } from '../../app/match.js';

const titles = [
  'Past Lives', 'Past Lives (Slowed + Reverb)', 'Past Lives - Sped Up', 'past lives (feat. Holly)', 'Past Lives (feat. Holly & Max)',
  'AL NACER!', 'AL NACER! (Sped Up)', 'AL NACER! - JUMPSTYLE (Sped Up)', 'Song (2022 Remaster)', 'Song - Remastered 2011',
  'Song (Live at Wembley)', 'Song [Radio Edit]', 'Song (From "TRON: Legacy"/Score)', 'Song [Original Soundtrack]', 'Song - Re-recorded',
  'Song (Rerecorded)', 'Beyoncé Song', 'Beyonce Song', 'Hello feat. Adele - Remix', 'Hello ft. Adele', 'Schöne Grüße', 'Schone Grusse (Acoustic)',
  'Love & Hate', 'Love and Hate', 'Ünïcödé Tïtle', 'Song (with Someone)', 'Song (prod. Metro)', 'Interlude', '1999', 'Nightcore - Song',
  'Song feat. X', 'Song (HARDSTYLE)', 'Song - Phonk Remix', 'Song (Funk)', 'Song (Sped Up) - JUMPSTYLE', 'Song (X Remix)', 'Song (Speed Up)', 'Song (Reworked)', 'Song (Rework)', 'Monster (8D Audio)', 'Ultra Song', 'Søng ø', 'Песня (Remix)', 'Песня',
];
const artists = [
  'sapientdream', 'Sapientdream, Holly', 'Jaze Cinema, SayMaxWell', 'SayMaxWell & MiatriSs', 'DJ Paul Elstak', 'Paul Elstak', 'The Prodigy', 'Prodigy',
  'JazeCinema', 'A x B', 'A and B', 'Beyoncé', 'Beyonce', 'Someone feat. Other', 'Max vs. Holly', '', 'Ölaf; Björk', 'MC Hammer', 'Тест',
];
const lengths = [0, 153, 152, 154.5, 157, 160, 170];
const rows = [];
let n = 0;
for (let i = 0; i < titles.length; i++) for (let j = 0; j < artists.length; j += 2) {
  const wt = titles[i], wa = artists[j];
  for (const [k, xt] of titles.entries()) {
    if ((i * 7 + j * 3 + k) % 5) continue;
    const xa = artists[(j + k) % artists.length];
    const ws = lengths[(i + j) % lengths.length], xs = lengths[(k + i) % lengths.length];
    rows.push([wt, wa, ws, xt, xa, xs, fit({ title: wt, artist: wa, seconds: ws }, { title: xt, artist: xa, duration: xs })]);
    n++;
  }
  // The same song by the same artists at nearby lengths.
  for (const xs of lengths) rows.push([wt, wa, 153, wt, wa, xs, fit({ title: wt, artist: wa, seconds: 153 }, { title: wt, artist: wa, duration: xs })]);
}
const clean = (s) => String(s).replace(/[\t\n]/g, ' ');
for (const r of rows) console.log(['fit', ...r.map(clean)].join('\t'));
for (const t of titles) for (const a of artists) console.log(['key', clean(t), clean(a), songKey(t, a)].join('\t'));
for (const t of titles) console.log(['words', clean(t), titleWords(t).join(' '), [...featuring(t)].join(' ')].join('\t'));
for (const a of artists) console.log(['artists', clean(a), artistsOf(a).join(' ')].join('\t'));
// A song's name whatever its version (songName), and which songs are one song by one artist (songsSeen).
const names = [...titles, 'FUNK RYZEN', 'FUNK RYZEN (Super Slowed)', 'FUNK RYZEN - Super Slowed', 'Impacto Fantasma', 'Impacto Fantasma - Sped Up',
  'Hands Up', 'Hands Up (Sped Up)', 'Hands Up - Slowed Down', 'X - Part 2', 'X', 'Slowed', 'Slowed (Sped Up)', 'Funk', 'Song (Slowed to Perfection)',
  'Song - Speed Up', 'A - B - Remix', 'Song – Nightcore', 'Night Drive (feat. Holly) [Ultra Slowed]', 'Montagem X Funk (Phonk Remix)', ''];
for (const t of names) console.log(['name', clean(t), songName(t)].join('\t'));
const people = ['Artist 1', 'artist 1', 'Artist 1, Holly', 'Holly & Artist 1', 'Artist 2', ''];
const seen = songsSeen([{ title: 'FUNK RYZEN', artist: 'Artist 1' }, { title: 'Hands Up (Sped Up)', artist: 'Artist 2, Max' }, { title: 'Nobody', artist: '' }]);
for (const t of names) for (const a of people) console.log(['seen', clean(t), clean(a), seen.has({ title: t, artist: a })].join('\t'));
