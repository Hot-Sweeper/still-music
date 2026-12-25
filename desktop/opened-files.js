// Files and folders Still Music was opened with: dropped on its icon, "Open with", or named on a
// second start. main.js hands them to the page (files:opened), which adds and plays them.
'use strict';
const path = require('node:path');
const { fileURLToPath } = require('node:url');

/** One word of a start as a path, or null: an option, the app's own folder, an address that is no file. */
function pathIn(word, cwd, appPath) {
  if (typeof word !== 'string' || !word || word.startsWith('-')) return null;
  let p;
  try { p = word.startsWith('file:') ? fileURLToPath(word) : path.resolve(cwd, word); } catch { return null; }
  return p === path.resolve(appPath) ? null : p;
}

/** The paths a start names, relative ones from the folder it was started in. */
const openedPaths = (argv, cwd, appPath) => [...new Set(argv.slice(1).map((a) => pathIn(a, cwd, appPath)).filter(Boolean))];

/** The words for starting again by itself (an update): without them, or the songs would start over. */
const againArgs = (argv, cwd, appPath) => argv.slice(1).filter((a) => !pathIn(a, cwd, appPath));

module.exports = { openedPaths, againArgs };
