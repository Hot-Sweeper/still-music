// The app's words for tests that load app modules in Node: a page gets them from app/strings.js
// (const STRINGS); here they come straight from strings/. Import this before the app's modules.
import fs from 'node:fs';
const read = (l) => JSON.parse(fs.readFileSync(new URL(`../../strings/${l}.json`, import.meta.url), 'utf8'));
globalThis.STRINGS = { en: read('en'), de: read('de') };
