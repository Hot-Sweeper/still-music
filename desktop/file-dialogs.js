// The system's file windows (main.js pick:music, pick:exports, mirror:pick, listening:pick) in the
// app's language. The page knows it (Settings, More, Language, or the system's), so it sends the
// words with the call, from strings/en.json and de.json under "pick." (app.js FILES). A page from
// before this sends none: then the English ones below, as it always was.
'use strict';

const MUSIC = ['mp3', 'flac', 'wav', 'm4a', 'aac', 'alac', 'ogg', 'opus', 'aiff', 'aif'];
const EXPORTS = ['json', 'txt', 'xml'];

/** A word from the page: text, on one line, not too long; else the fallback. */
function word(v, fallback) {
  if (typeof v !== 'string') return fallback;
  const s = v.replace(/[\x00-\x1f\x7f]+/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 160);
  return s || fallback;
}
const given = (w) => (w && typeof w === 'object' ? w : {});

/** Add music: songs or folders of them. */
function musicDialog(words) {
  const w = given(words);
  return {
    title: word(w.title, 'Add music'),
    properties: ['openFile', 'openDirectory', 'multiSelections'],
    filters: [{ name: word(w.files, 'Music'), extensions: MUSIC }],
  };
}

/** Import playlists: a Spotify or Apple Music data export. */
function exportsDialog(words) {
  const w = given(words);
  return {
    title: word(w.title, 'Import playlists'),
    properties: ['openFile', 'multiSelections'],
    filters: [{ name: word(w.files, 'Spotify or Apple Music export'), extensions: EXPORTS }],
  };
}

/** A folder: where every song is kept, or the listening files. */
function folderDialog(words, { current, fallback = '' } = {}) {
  const w = typeof words === 'string' ? { title: words } : given(words);
  return {
    title: word(w.title, fallback),
    ...(typeof current === 'string' && current ? { defaultPath: current } : {}),
    properties: ['openDirectory', 'createDirectory'],
  };
}

module.exports = { musicDialog, exportsDialog, folderDialog, MUSIC, EXPORTS };
