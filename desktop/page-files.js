// What the page may read from this computer. Songs by their name, since the library is a list of their
// paths; any other file (a playlist export) only after the person handed it over: picked, dropped on the
// window or opened with the app, since this start. main.js asks before it reads or sends one.
'use strict';

const SONG = /\.(mp3|flac|wav|m4a|m4b|aac|alac|ogg|oga|opus|aiff?|aifc|wma|mp2|mka|weba|caf|amr|ac3|ape|wv)$/i;

function createPageFiles() {
  const given = new Set();
  const isSong = (p) => typeof p === 'string' && SONG.test(p);
  return {
    isSong,
    /** The person handed these paths over. */
    give(...paths) { for (const p of paths) if (typeof p === 'string' && p && !isSong(p)) given.add(p); },
    mayRead: (p) => isSong(p) || given.has(p),
  };
}

module.exports = { createPageFiles };
