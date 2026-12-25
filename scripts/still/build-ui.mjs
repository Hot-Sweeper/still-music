#!/usr/bin/env node
// Builds what a Still app reads but cannot fetch, from the one source of each
// (plans/APP-STRUCTURE.md, The skeleton). The web UI is opened as a file, so
// it gets plain scripts; Android gets its string resources.
//
//   <ui>/strings.js       strings/en.json and de.json: the only words people read
//   <ui>/app-info.js      still-app.json, contracts/*.json and this version's
//                         whatsnew/<version>/notes.json
//   <android contract>    the contract as JSON, when paths.androidContract names a file
//   <android>/app/src/main/res/values/strings.xml and values-de/strings.xml
//                         the same words for Compose, when the app has android/
//
// Android's words. Without "strings": { "android": ... } in still-app.json every
// key goes into strings.xml as resName(key) (home.named -> R.string.home_named),
// {name} placeholders as %1$s, the template's way: one set of words for both.
// An app whose web and Android words differ (Still Music) says
//   "strings": { "android": { "prefix": "android.", "shared": ["sound.mono"] } }
// Then Android gets the keys under prefix, named without it (android.play_all ->
// R.string.play_all), written in Android's own format (%1$s, %d, %% as in the
// XML), plus the web keys named in shared (R.string.sound_mono), and nothing
// else; strings.js leaves the prefix's keys out. Either way K and K__one become
// <plurals name="K"> (other and one), app_name comes from still-app.json name
// (translatable="false"), and every text reads back in aapt exactly as written.
//
//   node scripts/still/build-ui.mjs [app]          write them
//   node scripts/still/build-ui.mjs [app] --check  fail when they are stale
//
// One source in still-ecosystem/kit/; each app has a pinned copy in
// scripts/still/ (kit/sync.mjs, "kits": { "tools": "scripts/still" }), so the
// app builds alone. Never edit the copy: change it here, then sync.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const LANGS = ['en', 'de'];

/** The app folder: the argument, else the app this copy sits in (scripts/still/ is two down). */
export function appRoot(args = process.argv.slice(2)) {
  const given = args.find((a) => !a.startsWith('--'));
  if (given) return path.resolve(given);
  const here = path.dirname(fileURLToPath(import.meta.url));
  const up = path.resolve(here, '..', '..');
  return fs.existsSync(path.join(up, 'still-app.json')) ? up : process.cwd();
}

export function load(root) {
  const read = (p) => JSON.parse(fs.readFileSync(path.join(root, p), 'utf8'));
  const app = read('still-app.json');
  const paths = { ui: 'ui', strings: 'strings', contracts: 'contracts', whatsnew: 'whatsnew', ...app.paths };
  // An app not yet on strings/ (Still Music today) gets empty words; the check says so.
  const missing = LANGS.filter((l) => !fs.existsSync(path.join(root, paths.strings, `${l}.json`)));
  const strings = Object.fromEntries(LANGS.map((l) => [l, missing.includes(l) ? {} : read(`${paths.strings}/${l}.json`)]));
  return { root, app, paths, strings, read, missing };
}

const holes = (s) => [...String(s).matchAll(/\{(\w+)\}/g)].map((m) => m[1]);

/** Android resource names: home.named -> home_named. */
export const resName = (key) => key.replace(/[^A-Za-z0-9_]/g, '_');

/** still-app.json "strings": { "android": { prefix, shared } }, or null: every key, the template's way. */
export const androidConfig = (app) => app.strings?.android || null;

/**
 * The words Android gets, in en.json's order: [{ name, key, native, one }]. native: written in Android's own
 * format (the prefix's keys); one: the key of the plural's one form, when K__one makes K a <plurals>.
 */
export function androidWords(ctx) {
  const cfg = androidConfig(ctx.app);
  const shared = new Set(cfg?.shared || []);
  const picked = [];
  for (const key of Object.keys(ctx.strings.en)) {
    if (key.startsWith('$')) continue;
    if (!cfg) picked.push({ key, name: resName(key), native: false });
    else if (cfg.prefix && key.startsWith(cfg.prefix)) picked.push({ key, name: key.slice(cfg.prefix.length), native: true });
    else if (shared.has(key)) picked.push({ key, name: resName(key), native: false });
  }
  const keys = new Set(picked.map((w) => w.key));
  return picked
    .filter((w) => !(w.key.endsWith('__one') && keys.has(w.key.slice(0, -5))))
    .map((w) => ({ ...w, one: keys.has(`${w.key}__one`) ? `${w.key}__one` : null }));
}

/** XML and aapt escapes, so the text reads back exactly as written (spaces at the ends kept in quotes). */
function aaptText(s) {
  let out = String(s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/"/g, '\\"').replace(/\n/g, '\\n').replace(/\t/g, '\\t');
  if (/^[@?]/.test(out)) out = `\\${out}`;
  return /^\s|\s$|\s\s/.test(String(s)) ? `"${out}"` : out;
}

function xmlText(s, order) {
  // {name} placeholders become positional %1$s in the order English uses them; a % beside them is doubled.
  const out = aaptText(String(s).replace(/%/g, order.length ? '%%' : '%'));
  return out.replace(/\{(\w+)\}/g, (_, k) => (order.includes(k) ? `%${order.indexOf(k) + 1}$s` : `{${k}}`));
}

function stringsXml(ctx, lang) {
  const { app, strings } = ctx;
  const lines = ['<?xml version="1.0" encoding="utf-8"?>', `<!-- Generated by scripts/still/build-ui.mjs from strings/${lang}.json. Do not edit. -->`, '<resources>'];
  const words = androidWords(ctx);
  if (lang === 'en' && !words.some((w) => w.name === 'app_name')) lines.push(`    <string name="app_name" translatable="false">${aaptText(app.name)}</string>`);
  for (const w of words) {
    // A word in Android's format as it is; the web's {name} placeholders in the order English uses them.
    const order = w.native ? [] : [...new Set([w.key, w.one].filter(Boolean).flatMap((k) => holes(strings.en[k] ?? '')))];
    const text = (s) => (w.native ? aaptText(s) : xmlText(s, order));
    if (w.one) {
      const forms = [['one', strings[lang][w.one]], ['other', strings[lang][w.key]]].filter(([, s]) => typeof s === 'string');
      if (!forms.length) continue;
      lines.push(`    <plurals name="${w.name}">`, ...forms.map(([q, s]) => `        <item quantity="${q}">${text(s)}</item>`), '    </plurals>');
      continue;
    }
    const s = strings[lang][w.key];
    if (typeof s !== 'string') continue;
    // A web word with a % and no placeholders is no format: aapt must not read it as one.
    const formatted = !w.native && !order.length && s.includes('%') ? ' formatted="false"' : '';
    lines.push(`    <string name="${w.name}"${formatted}>${text(s)}</string>`);
  }
  lines.push('</resources>', '');
  return lines.join('\n');
}

/** What the app offers packs, in one object, its strings keys turned into the words people read ({ en, de }).
    read(name) gives contracts/<name>.json as an object, or null when there is none. */
export function contractOf(app, strings, read) {
  const contract = { app: app.id, version: app.contracts?.[app.id] ?? 1 };
  for (const name of ['layouts', 'settings', 'images', 'gestures', 'slots']) {
    const c = read(name);
    if (!c) continue;
    for (const [k, v] of Object.entries(c)) if (!['$comment', 'app', 'version'].includes(k)) contract[k] = v;
  }
  // A slot's sees is a strings key: the page gets the words, { en, de }, for the review sheet.
  // So are its title and where it shows (shows).
  if (Array.isArray(contract.slots)) {
    contract.slots = contract.slots.map((s) => ({ ...s, ...Object.fromEntries(['sees', 'title', 'shows'].filter((k) => typeof s?.[k] === 'string' && typeof strings.en[s[k]] === 'string')
      .map((k) => [k, Object.fromEntries(LANGS.map((l) => [l, strings[l][s[k]] ?? strings.en[s[k]]]))])) }));
  }
  // The words a person reads in the layout and gesture rows, the same way: a strings key becomes { en, de }.
  const worded = (o) => {
    if (!o || typeof o !== 'object') return o;
    const out = { ...o };
    for (const k of ['title', 'line', 'like']) if (typeof o[k] === 'string' && typeof strings.en[o[k]] === 'string') out[k] = Object.fromEntries(LANGS.map((l) => [l, strings[l][o[k]] ?? strings.en[o[k]]]));
    for (const k of ['options', 'members', 'choices']) if (Array.isArray(o[k])) out[k] = o[k].map(worded);
    return out;
  };
  for (const k of ['layouts', 'settings', 'actions', 'gestures']) if (Array.isArray(contract[k])) contract[k] = contract[k].map(worded);
  return contract;
}

/** { relative path: content } of every generated file. */
export function files(root) {
  const ctx = load(root);
  const { app, paths, strings, read } = ctx;
  const banner = (from) => `// Generated by scripts/still/build-ui.mjs from ${from}. Do not edit.\n`;
  const contract = contractOf(app, strings, (name) => {
    const file = `${paths.contracts}/${name}.json`;
    return fs.existsSync(path.join(root, file)) ? read(file) : null;
  });
  const notesDir = `${paths.whatsnew}/${app.version}`;
  let notes = null;
  if (fs.existsSync(path.join(root, notesDir, 'notes.json'))) {
    const raw = read(`${notesDir}/notes.json`);
    // Media paths in notes are relative to the notes; the page lives in the ui folder.
    const up = path.relative(path.join(root, paths.ui), path.join(root, notesDir)).split(path.sep).join('/');
    const fix = (n) => ({ ...n, new: (n.new || []).map((x) => (x.media?.src ? { ...x, media: { ...x.media, src: `${up}/${x.media.src}` } } : x)) });
    notes = Object.fromEntries(LANGS.map((l) => [l, raw[l] && fix({ app: app.name, version: app.version, date: raw.date, ...raw[l] })]));
  }
  const info = { id: app.id, name: app.name, version: app.version, forms: app.forms || ['desktop'], updates: app.updates || { source: '', keys: [] } };
  // Android's own words (androidConfig prefix) stay out of the web's.
  const prefix = androidConfig(app)?.prefix;
  const web = prefix ? Object.fromEntries(LANGS.map((l) => [l, Object.fromEntries(Object.entries(strings[l]).filter(([k]) => !k.startsWith(prefix)))])) : strings;
  const out = {
    [`${paths.ui}/strings.js`]: `${banner('strings/en.json and strings/de.json')}const STRINGS = ${JSON.stringify(web, null, 1)}\n`,
    [`${paths.ui}/app-info.js`]: `${banner('still-app.json, contracts/ and whatsnew/')}const APP = ${JSON.stringify(info)}\nconst CONTRACT = ${JSON.stringify(contract, null, 1)}\nconst NOTES = ${JSON.stringify(notes, null, 1)}\n`,
  };
  if (!fs.existsSync(path.join(root, paths.ui))) { delete out[`${paths.ui}/strings.js`]; delete out[`${paths.ui}/app-info.js`]; }
  if (paths.android && fs.existsSync(path.join(root, paths.android, 'app'))) {
    const res = `${paths.android}/app/src/main/res`;
    out[`${res}/values/strings.xml`] = stringsXml(ctx, 'en');
    out[`${res}/values-de/strings.xml`] = stringsXml(ctx, 'de');
    // The same contract for rememberStillPacks, where still-app.json asks for it.
    // What it says comes later on Android ("later": ["android"]) stays out: a phone never offers what it does not do.
    if (paths.androidContract) out[paths.androidContract] = `${JSON.stringify(onAndroid(contract))}\n`;
  }
  return out;
}

/** That contract as the Android app gets it, without what it does not do yet ("later": ["android"]). */
export const onAndroid = (c) => {
  const now = (list) => list.filter((x) => !(Array.isArray(x?.later) && x.later.includes('android')));
  const out = { ...c };
  if (Array.isArray(c.gestures)) out.gestures = now(c.gestures);
  if (Array.isArray(c.layouts)) out.layouts = c.layouts.map((l) => (Array.isArray(l.options) ? { ...l, options: now([l]).length ? now(l.options) : [] } : l));
  return out;
};

/** Generated files that differ from what files() would write. */
export function stale(root) {
  return Object.entries(files(root))
    .filter(([p, body]) => { const full = path.join(root, p); return !fs.existsSync(full) || fs.readFileSync(full, 'utf8') !== body; })
    .map(([p]) => p);
}

export function write(root) {
  const written = [];
  for (const [p, body] of Object.entries(files(root))) {
    const full = path.join(root, p);
    if (fs.existsSync(full) && fs.readFileSync(full, 'utf8') === body) continue;
    fs.mkdirSync(path.dirname(full), { recursive: true });
    fs.writeFileSync(full, body);
    written.push(p);
  }
  return written;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const args = process.argv.slice(2);
  const root = appRoot(args);
  try {
    if (args.includes('--check')) {
      const lines = stale(root);
      if (lines.length) { for (const l of lines) console.error(`${l} is stale: run node scripts/still/build-ui.mjs`); process.exit(1); }
      console.log('Generated strings and app info are current.');
    } else {
      const w = write(root);
      console.log(w.length ? `Wrote ${w.join(', ')}.` : 'Generated files were already current.');
    }
  } catch (e) {
    console.error(e.message);
    process.exit(1);
  }
}
