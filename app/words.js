/* The words people read (still-ecosystem plans/APP-STRUCTURE.md, strings/): strings/en.json and
   strings/de.json are the only source; scripts/still/build-ui.mjs writes them into app/strings.js
   (const STRINGS), which index.html loads before the app.

   A word with parts that change takes {name} placeholders. Its variants sit beside it under the
   same key with a double underscore, and w() picks one from the values it is given:
     key__<value>   the value of `kind` or `side` (a song, an album; left, right)
     key__no_<p>    when p is empty, zero or false ("More songs" when no source is named)
     key__one       when n is 1 ("1 song")
   words(prefix, params) gives every key under a prefix as an object, the way the app reads its
   words (T.home, SET.presets.flat): plain words as text, words with parts as functions taking
   their values in the order params names them. */
const LANG_KEY = 'still-music-language';
/** Settings, More, Language: 'system' (the default), 'en' or 'de', kept on this device. */
export function langChoice() {
  try { const v = globalThis.localStorage?.getItem(LANG_KEY); return v === 'en' || v === 'de' ? v : 'system'; } catch { return 'system'; }
}
const langFor = (choice) => (choice === 'en' || choice === 'de' ? choice : (globalThis.navigator?.language || 'en').toLowerCase().startsWith('de') ? 'de' : 'en');
/** Keeps the choice and gives the language it means; the page takes it at its next start (app.js setLanguage). */
export function saveLang(choice) {
  try { choice === 'system' ? localStorage.removeItem(LANG_KEY) : localStorage.setItem(LANG_KEY, choice); } catch {}
  return langFor(choice);
}
export const LANG = langFor(langChoice());
// strings.js declares STRINGS with const: a global name, not a property of globalThis.
// eslint-disable-next-line no-undef
const STR = (typeof STRINGS !== 'undefined' && STRINGS) || globalThis.STRINGS || { en: {}, de: {} };

const pick = (key, lang = LANG) => STR[lang]?.[key] ?? STR.en[key];
const fill = (s, vars) => String(s).replace(/\{(\w+)\}/g, (m, k) => (k in vars ? String(vars[k]) : m));

/** The word for a key in this app's language, its placeholders filled from vars. */
export function w(key, vars = {}, lang = LANG) {
  const has = (k) => pick(k, lang) != null;
  let k = key;
  const falsy = Object.keys(vars).find((p) => !vars[p] && has(`${key}__no_${p}`));
  const chosen = ['kind', 'side'].find((p) => vars[p] != null && has(`${key}__${vars[p]}`));
  if (chosen) k = `${key}__${vars[chosen]}`;
  else if (falsy) k = `${key}__no_${falsy}`;
  else if (vars.n === 1 && has(`${key}__one`)) k = `${key}__one`;
  const s = pick(k, lang);
  return s == null ? key : fill(s, vars);
}

/** Every word under prefix, nested by its dots: text, or a function for those named in params. */
export function words(prefix, params = {}, lang = LANG) {
  const out = {};
  for (const full of Object.keys(STR.en)) {
    if (!full.startsWith(`${prefix}.`) || full.includes('__')) continue;
    const path = full.slice(prefix.length + 1).split('.');
    let o = out;
    for (const p of path.slice(0, -1)) o = o[p] ||= {};
    const names = params[path.join('.')];
    o[path.at(-1)] = names ? (...a) => w(full, Object.fromEntries(names.map((p, i) => [p, a[i]])), lang) : pick(full, lang);
  }
  return out;
}
