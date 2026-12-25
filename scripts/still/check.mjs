#!/usr/bin/env node
// The one check of every Still app (plans/APP-STRUCTURE.md, Checks that fail
// the build), generalized from Still Storage's and Still Player's own.
//
//   node scripts/still/check.mjs [app]         the static checks
//   node scripts/still/check.mjs [app] --all   those, then the app's tests
//
// Kit pin       a file in a kit copy differs from its sha256 in KIT.json, or
//               something else sits in the copy
// Kit fresh     the ecosystem's kit is newer than a copy (when still-ecosystem
//               is beside the app, at ~/Projects/still-ecosystem, or named by
//               STILL_ECOSYSTEM, older name STILL_ECOSYSTEM_DIR). Newer means
//               committed there; a copy that tries uncommitted kit work fails
// Words         strings/ keys in English and German, placeholders, em and en
//               dashes and spaced hyphens, the "Never" column of DESIGN.md Words;
//               a German word left in en.json, English left in de.json (the same
//               value in both, brands aside); every key the UI and the Android app
//               use exists (R.string and R.plurals); Android's own format args
//               (%1$s, %d) in German only where English has them; the generated
//               files are current
// Typed words   words people read typed straight into the UI's code
//               (textContent, innerText, title, placeholder, aria-label, alt,
//               in markup too) instead of looked up in strings/
// What's new    whatsnew/<version>/notes.json in English and German, the same
//               number of items, its media present
// Version       still-app.json, package.json and the Android versionName agree
// Contracts     contracts/*.json valid, and everything they offer packs and the
//               person read by the code: each layout, layout option (its values
//               and the members of its lists), setting, image, page with a
//               background, slot, action, gesture and key; nothing about safety
//               (home, updates, agents, permissions, modules) left open to packs.
//               With an Android app
//               the phone's half is looked for in its Kotlin, the desktop's in
//               the web UI. A row's title is a strings key or { en, de }
// New parts     a member of a list (sections, tabs, buttons) that came after 23 December 2026
//               says since when: "since": "2027-01-10" on it, or on the whole list
// Could offer   not a failure, printed after the checks: shared parts the app
//               draws (tabs, a mini player, row swipes, keys, covers, icons, a
//               home page) that its contracts do not offer yet
// Stray values  colours or curves typed outside the kit beyond the app's
//               allowlist (scripts/stray-allow.json), which may only shrink
// Still alone   the built-in Still pack alone gives exactly the kit's tokens
//               and the still layout in every form; Base gives base where the
//               contract offers it
// Own packs     Still's own packs in the marketplace leave nothing out in this
//               app (when still-ecosystem is at hand)
// Core clean    core/ (and android/core) reaches for the UI, a kit or the words
// Docs          README, CLAUDE, AGENTS and DESIGN without em or en dashes
// App           scripts/check-app.mjs, when the app has checks of its own:
//               export default (ctx) => [lines]
// Tests         --all: node --test over test/*.test.mjs and test/test-*.js,
//               Python's unittest over test/test_*.py (test/ as a package, so its
//               __init__.py sets the paths), and still-app.json check.tests commands
//
// still-app.json "check" may say: { "words": { "allow": ["server"], "keys": ["agent.server"],
//   "same": ["Pack"] }, "typed": { "allow": ["Still"], "files": ["ui/fixture.js"] },
//   "ui": ["ui/app.js", ...], "tests": [["cmd", "arg", ...]], "strayAllow": "scripts/stray-allow.json" }
// words.allow     a Never word with another meaning in this app (Still Storage's agent server)
// words.keys      strings/ keys that may say a Never word
// words.same      values that are rightly the same in English and German
// typed.allow     literal texts the UI may type (a symbol, a sample); a line
//                 ending in the comment "still-check: typed" is allowed too
// typed.files     UI files left out of Typed words (fixtures, demos)
//
// One source in still-ecosystem/kit/; each app runs its pinned copy in
// scripts/still/ (kit/sync.mjs, "kits": { "tools": "scripts/still" }).
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import * as Build from './build-ui.mjs';

const DASHES = /[\u2013\u2014]/;
// A hyphen or two standing in for a dash: "Done - next", "Done -- next".
const FAKE_DASH = /\S\s(-|--)\s\S/;
// Android's format args in its own words (build-ui.mjs, "strings": { "android" }).
const ARGS = /%(\d+\$)?(\.\d+)?[sdf]|%%/g;
// DESIGN.md Words, the Never column, as patterns (Say in brackets). An app with
// another meaning for one (Still Storage's agent server) allows it in
// still-app.json check.words.allow or check.words.keys. Remove and Delete
// depend on what happens to the thing, so a reviewer checks those.
const NEVER = {
  en: {
    server: /\bservers?\b/i, computer: /\bcomputers?\b/i, hub: /\bhubs?\b/i, // Home
    pair: /\b(un)?pair(s|ed|ing)?\b/i, link: /\blink(s|ed|ing)? (this|your|a|the) (phone|device|computer|home)\b/i, // Connect, Disconnect
    'disconnect this': /\bdisconnect this (phone|device)\b/i,
    appearance: /\bappearance\b/i, // Theme
    about: /^about\b/i, software: /\bsoftware\b/i, // Updates
    'theme file': /\btheme files?\b/i, skin: /\bskins?\b/i, // Pack
  },
  de: {
    server: /\bserver(n|s)?\b/i, computer: /\bcomputer(n|s)?\b/i, hub: /\bhubs?\b/i,
    koppeln: /\b(ent)?koppel(n|t|ung)?\b/i, erscheinungsbild: /\berscheinungsbild\b/i,
    software: /\bsoftware\b/i, 'über': /^über\b/i, skin: /\bskins?\b/i, paket: /\bpaket(e|en)?\b/i, themendatei: /\bthemendatei(en)?\b/i,
  },
};
// Words the same in English and German by design (DESIGN.md Words and Still's names).
const SAME_OK = /^(still|still \w+|pack|packs|oled|ok|english|deutsch|updates?|tabs?|inter|home|agents?|plugins?|base|ember|ink|mb|gb|kb|tb|max|min|status|info|start|stop|version|e-?mail|link|links|online|offline|playlist|playlists|cover|album|alben|song|songs|video|videos|filter|name|details|system|design|zoom|pause|play|mono|stereo|audio|web|app|apps|hd|4k|cpu|gpu|ram|usb|wlan|wifi|bluetooth|qr|id|url|api|ai|ki|pdf|png|jpg|svg|zip|json|csv)$/i;
// A German word in English text: its letters give it away.
const GERMAN_LETTERS = /[äöüßÄÖÜ]/;
const STRAY = /#[0-9a-f]{3,8}\b(?![\w-])|rgba?\([^)]*\)|hsla?\([^)]*\)|cubic-bezier\([^)]*\)|Color\(0x[0-9a-f]+\)/gi;

const sha = (file) => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
function walk(dir, base = dir) {
  if (!fs.existsSync(dir)) return [];
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((d) => {
    const full = path.join(dir, d.name);
    return d.isDirectory() ? walk(full, base) : [path.relative(base, full).split(path.sep).join('/')];
  });
}

/** What Still's own marketplace packs (marketplace/packs) leave out in an app they have parts for. */
export async function ownPacks(ecosystem, app, contract) {
  const { checkPack, readFolder } = await import(pathToFileURL(path.join(ecosystem, 'ui', 'packs', 'check.mjs')));
  const dir = path.join(ecosystem, 'marketplace', 'packs');
  const lines = [];
  for (const name of fs.readdirSync(dir).sort()) {
    const r = await checkPack(readFolder(path.join(dir, name)), { app: app.id, appName: app.name, contract });
    if (!r.ok) lines.push(`${name} is refused: ${r.reason}`);
    else if (r.parts.length) for (const d of r.left) lines.push(`${r.name} ${r.version} leaves out ${d.where}: ${d.reason} (fix it in still-ecosystem/marketplace/packs/${name})`);
  }
  return lines;
}

/** The still-ecosystem folder this app's kits come from, or null: STILL_ECOSYSTEM (older name:
    STILL_ECOSYSTEM_DIR) and nothing else when it is set, then beside the app, then ~/Projects. */
export function ecosystemFor(root) {
  const named = process.env.STILL_ECOSYSTEM || process.env.STILL_ECOSYSTEM_DIR;
  const at = named ? [path.resolve(named)] : [path.join(root, '..', 'still-ecosystem'), path.join(os.homedir(), 'Projects', 'still-ecosystem')];
  return at.find((p) => fs.existsSync(path.join(p, 'kit', 'sync.mjs'))) || null;
}

/** Problems as `Group: line`. [] when everything passes. */
export async function check(root, { fresh = true } = {}) {
  const fails = [];
  const say = (group, lines) => { for (const l of lines) fails.push(`${group}: ${l}`); };
  const has = (p) => fs.existsSync(path.join(root, p));
  const text = (p) => fs.readFileSync(path.join(root, p), 'utf8');
  const ctx = Build.load(root);
  const { app, paths, strings } = ctx;
  const opts = app.check || {};

  // Kit pin: KIT.json alone is enough, so it runs without the ecosystem.
  {
    const lines = [];
    for (const [kind, dir] of Object.entries(app.kits || {})) {
      const full = path.join(root, dir);
      let pin;
      try { pin = JSON.parse(fs.readFileSync(path.join(full, 'KIT.json'), 'utf8')); } catch { lines.push(`${dir}/KIT.json is missing: sync the ${kind} kit`); continue; }
      for (const [f, want] of Object.entries(pin.files || {})) {
        const file = path.join(full, f);
        if (!fs.existsSync(file)) lines.push(`${dir}/${f} is missing`);
        else if (sha(file) !== want) lines.push(`${dir}/${f} was edited here: change it in still-ecosystem, then sync`);
      }
      for (const f of walk(full)) if (f !== 'KIT.json' && f !== 'build' && !f.startsWith('build/') && !(f in (pin.files || {}))) lines.push(`${dir}/${f} is not part of the kit: keep app files outside ${dir}`);
    }
    say('Kit pin', lines);
  }

  // Kit fresh: only with the ecosystem at hand.
  const where = fresh && ecosystemFor(root);
  {
    const named = process.env.STILL_ECOSYSTEM || process.env.STILL_ECOSYSTEM_DIR;
    if (fresh && named && !where) say('Kit fresh', [`STILL_ECOSYSTEM is ${named}, but there is no kit/sync.mjs there`]);
    if (where) {
      const S = await import(pathToFileURL(path.join(where, 'kit', 'sync.mjs')));
      say('Kit fresh', S.check(root).filter((l) => / older than /.test(l)).map((l) => `${l} (node ${path.join(where, 'kit', 'sync.mjs')} ${root})`));
    }
  }

  // Words.
  const allow = new Set((opts.words?.allow || []).map((w) => w.toLowerCase()));
  const neverKeys = new Set(opts.words?.keys || []);
  const neverIn = (lang, s) => Object.entries(NEVER[lang]).filter(([w]) => !allow.has(w)).find(([, re]) => re.test(String(s).trim()))?.[0];
  const sameOk = new Set((opts.words?.same || []).map((w) => w.toLowerCase()));
  // Only placeholders, numbers, symbols and Still's names: nothing to translate.
  const bare = (s) => String(s).replace(/\{\w+\}/g, '').replace(ARGS, '').replace(new RegExp(`\\b(${[app.name, 'Still'].filter(Boolean).map((x) => x.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})\\b`, 'g'), '').replace(/[^\p{L}]+/gu, ' ').trim();
  {
    const lines = ctx.missing.map((l) => `${paths.strings}/${l}.json is missing: every word people read lives there`);
    const holes = (s) => new Set([...String(s).matchAll(/\{(\w+)\}/g)].map((m) => m[1]));
    const keys = new Set(Build.LANGS.flatMap((l) => Object.keys(strings[l]).filter((k) => !k.startsWith('$'))));
    for (const k of keys) {
      for (const l of Build.LANGS) {
        const s = strings[l][k];
        if (typeof s !== 'string') { lines.push(`strings/${l}.json: "${k}" is missing`); continue; }
        if (DASHES.test(s)) lines.push(`strings/${l}.json: "${k}" has an em or en dash`);
        else if (FAKE_DASH.test(s)) lines.push(`strings/${l}.json: "${k}" uses a hyphen as a dash: rewrite with a comma, colon or full stop`);
        const bad = !neverKeys.has(k) && neverIn(l, s);
        if (bad) lines.push(`strings/${l}.json: "${k}" says "${bad}" (DESIGN.md Words, Never)`);
      }
      {
        const en = strings.en[k], de = strings.de[k];
        if (typeof en === 'string' && GERMAN_LETTERS.test(en)) lines.push(`strings/en.json: "${k}" looks German (${JSON.stringify(en.slice(0, 40))})`);
        if (typeof en === 'string' && en === de) {
          const words = bare(en);
          if (words && !sameOk.has(en.toLowerCase()) && !words.split(' ').every((w) => SAME_OK.test(w) || sameOk.has(w.toLowerCase()))) lines.push(`strings/de.json: "${k}" is the English ${JSON.stringify(en.slice(0, 40))}: translate it, or name it in still-app.json check.words.same`);
        }
      }
      // German may leave a placeholder out, never add one.
      const en = strings.en[k], de = strings.de[k];
      if (typeof en === 'string' && typeof de === 'string') {
        const extra = [...holes(de)].filter((h) => !holes(en).has(h));
        if (extra.length) lines.push(`strings/de.json: "${k}" has {${extra.join('}, {')}} that English lacks`);
      }
    }
    // Android's own words: valid, unique names; German keeps to English's format args (it may leave one out).
    const cfg = Build.androidConfig(app);
    if (cfg) {
      for (const k of cfg.shared || []) if (!(k in strings.en)) lines.push(`still-app.json strings.android.shared names "${k}", which strings/en.json does not have`);
      const seen = new Map();
      for (const w of Build.androidWords(ctx)) {
        if (!/^[a-z][A-Za-z0-9_]*$/.test(w.name)) lines.push(`strings/en.json: "${w.key}" makes R.string.${w.name}, not a valid Android name`);
        if (seen.has(w.name)) lines.push(`strings/en.json: "${w.key}" and "${seen.get(w.name)}" both make R.string.${w.name}`);
        seen.set(w.name, w.key);
        if (!w.native) continue;
        const forms = [w.key, w.one].filter(Boolean);
        const en = new Set(forms.flatMap((k) => String(strings.en[k] ?? '').match(ARGS) || []).filter((a) => a !== '%%'));
        for (const k of forms) {
          const extra = (String(strings.de[k] ?? '').match(ARGS) || []).filter((a) => a !== '%%' && !en.has(a));
          if (extra.length) lines.push(`strings/de.json: "${k}" has ${[...new Set(extra)].join(', ')} that English lacks`);
        }
      }
    }
    for (const p of Build.stale(root)) lines.push(`${p} is stale: run node scripts/still/build-ui.mjs`);
    // Every key the web UI asks for by name exists.
    for (const f of uiFiles(root, paths, opts)) {
      const body = text(f);
      const used = [
        ...[...body.matchAll(/data-i18n(?:-label|-title)?="([\w.-]+)"/g)].map((m) => m[1]),
        // t('key') or t('key', vars); a key built at run time (t('wn.' + k)) is not checked here.
        ...[...body.matchAll(/\bt\(\s*['"]([\w.-]+)['"]\s*[,)]/g)].map((m) => m[1]),
      ];
      for (const k of new Set(used)) if (!(k in strings.en)) lines.push(`${f} uses "${k}", which strings/en.json does not have`);
      if (DASHES.test(body)) lines.push(`${f} has an em or en dash`);
    }
    say('Words', lines);
  }

  // Typed words: what people read comes from strings/, never from a literal.
  {
    const lines = [];
    const typedAllow = new Set(opts.typed?.allow || []);
    const skipFiles = new Set(opts.typed?.files || []);
    for (const f of uiFiles(root, paths, opts).filter((x) => /\.(m?js|html)$/.test(x) && !skipFiles.has(x))) {
      for (const t of typedTexts(text(f))) {
        if (t.allowed || typedAllow.has(t.text) || !bare(t.text)) continue;
        const say_ = `${f}:${t.line}: ${t.where} ${JSON.stringify(t.text.slice(0, 48))}`;
        if (DASHES.test(t.text) || FAKE_DASH.test(t.text)) lines.push(`${say_} has a dash`);
        const bad = neverIn('en', t.text) || neverIn('de', t.text);
        if (bad) lines.push(`${say_} says "${bad}" (DESIGN.md Words, Never)`);
        lines.push(`${say_} is typed into the UI: put it in strings/en.json and de.json and look it up (or allow it in still-app.json check.typed.allow)`);
      }
    }
    say('Typed words', lines);
  }

  {
    const lines = [];
    // And every R.string and R.plurals the Android app uses (the kit's own are still_*).
    if (paths.android && has(`${paths.android}/app/src`)) {
      const words = Build.androidWords(ctx);
      const names = { string: new Set(['app_name', ...words.filter((w) => !w.one).map((w) => w.name)]), plurals: new Set(words.filter((w) => w.one).map((w) => w.name)) };
      for (const f of walk(path.join(root, paths.android, 'app', 'src')).filter((x) => /\.kt$/.test(x))) {
        const body = fs.readFileSync(path.join(root, paths.android, 'app', 'src', f), 'utf8');
        for (const m of body.matchAll(/\bR\.(string|plurals)\.(\w+)/g)) if (!m[2].startsWith('still_') && !names[m[1]].has(m[2])) lines.push(`${paths.android}/app/src/${f} uses R.${m[1]}.${m[2]}, which strings/en.json does not have`);
        if (DASHES.test(body)) lines.push(`${paths.android}/app/src/${f} has an em or en dash`);
      }
    }
    say('Words', lines);
  }

  // What's new.
  {
    const lines = [];
    const dir = `${paths.whatsnew}/${app.version}`;
    if (!has(`${dir}/notes.json`)) lines.push(`${dir}/notes.json is missing: every version has What's new in English and German`);
    else {
      let notes = null;
      try { notes = JSON.parse(text(`${dir}/notes.json`)); } catch (e) { lines.push(`${dir}/notes.json: ${e.message}`); }
      if (notes) {
        for (const l of Build.LANGS) if (!notes[l]?.summary && !notes[l]?.new?.length) lines.push(`${dir}/notes.json: "${l}" is empty`);
        for (const g of ['new', 'changed', 'removed']) if ((notes.en?.[g] || []).length !== (notes.de?.[g] || []).length) lines.push(`${dir}/notes.json: ${g} has another number of items in German`);
        if (DASHES.test(JSON.stringify(notes))) lines.push(`${dir}/notes.json has an em or en dash`);
        for (const l of Build.LANGS) {
          const n = notes[l] || {};
          const texts = [n.summary, ...['new', 'changed', 'removed'].flatMap((g) => (n[g] || []).flatMap((x) => [x.title, x.line, x.was, x.now, x.media?.alt]))].filter((x) => typeof x === 'string');
          for (const t of texts) { const bad = neverIn(l, t); if (bad) lines.push(`${dir}/notes.json: "${l}" says "${bad}" (DESIGN.md Words, Never): ${JSON.stringify(t.slice(0, 48))}`); }
        }
        for (const l of Build.LANGS) for (const x of [...(notes[l]?.new || []), ...(notes[l]?.changed || [])]) if (x.media?.src && !has(`${dir}/${x.media.src}`)) lines.push(`${dir}/${x.media.src} is missing`);
      }
    }
    say("What's new", lines);
  }

  // Version: one number everywhere.
  {
    const lines = [];
    if (has('package.json')) {
      const v = JSON.parse(text('package.json')).version;
      if (v && v !== app.version) lines.push(`package.json says ${v}, still-app.json ${app.version}`);
    }
    const gradle = paths.android && `${paths.android}/app/build.gradle.kts`;
    if (gradle && has(gradle)) {
      const v = /versionName\s*=\s*"([^"]+)"/.exec(text(gradle))?.[1];
      if (v !== app.version) lines.push(`${gradle} says ${v}, still-app.json ${app.version}`);
    }
    say('Version', lines);
  }

  // Contracts.
  const contract = { app: app.id, version: app.contracts?.[app.id] ?? 1 };
  {
    const lines = [];
    for (const name of ['layouts', 'settings', 'images', 'gestures', 'slots']) {
      const f = `${paths.contracts}/${name}.json`;
      // gestures.json came later: an app without one offers no gestures.
      if (!has(f)) { if (name !== 'gestures') lines.push(`${f} is missing`); continue; }
      let c;
      try { c = JSON.parse(text(f)); } catch (e) { lines.push(`${f}: ${e.message}`); continue; }
      if (c.app !== app.id || !Number.isInteger(c.version)) lines.push(`${f} needs "app": "${app.id}" and an integer version`);
      for (const [k, v] of Object.entries(c)) if (!['$comment', 'app', 'version'].includes(k)) contract[k] = v;
      if (DASHES.test(JSON.stringify(c))) lines.push(`${f} has an em or en dash`);
    }
    // "fonts": false in one of them: the app keeps its own fonts, and a pack's page says so.
    if (contract.fonts != null && typeof contract.fonts !== 'boolean') lines.push('"fonts" in the contract is false when the app keeps its own fonts, or not there at all');
    const ui = uiFiles(root, paths, opts).map(text).join('\n');
    const names = (contract.layouts || []).map((l) => l.name);
    if (!names.includes('still')) lines.push(`${paths.contracts}/layouts.json has no still layout`);
    for (const n of new Set(names)) if (n !== 'still' && !places(contract, n, ui, kotlin(root, paths))) lines.push(`layout ${n} is in the contract, but the UI never places it (a rule for data-layout="${n}", or an option it sets differently from still that the UI reads)`);
    for (const s of contract.settings || []) if (!ui.includes(`'${s.key}'`) && !ui.includes(`"${s.key}"`)) lines.push(`setting ${s.key} is in the contract, but the UI never reads it`);
    lines.push(...unread(contract, app, ui, kotlin(root, paths), strings), ...newParts(contract, app.id));
    // What is about safety is never a pack's and never synced; the contract says so itself.
    const { isNever } = app.kits?.web && has(`${app.kits.web}/still-packs.js`) ? await import(pathToFileURL(path.join(root, app.kits.web, 'still-packs.js'))) : {};
    if (isNever) {
      for (const s of contract.settings || []) if (isNever(s.key) && s.packable !== false) lines.push(`setting ${s.key} is about safety: say "packable": false`);
      for (const a of contract.actions || []) if (isNever(a.name, 'action') && a.packable !== false) lines.push(`action ${a.name} is about safety: say "packable": false`);
      for (const k of new Set((contract.layouts || []).flatMap((l) => (l.options || []).map((o) => o.key)))) if (isNever(k, 'option')) lines.push(`option ${k} is about safety (or reads like it): it cannot be a layout option`);
    }
    // Every slot says in plain words what it shows a module (the review sheet's line): a strings key in en and de.
    for (const sl of Array.isArray(contract.slots) ? contract.slots : []) {
      if (sl?.id && !quoted(sl.id).test(ui) && !(sl.id.startsWith(`${app.id}.`) && new RegExp(`\\}${rx(sl.id.slice(app.id.length))}\``).test(ui)) && !quoted(sl.id).test(kotlin(root, paths))) lines.push(`slot ${sl.id} is in the contract, but the UI never places it (StillUI.slot)`);
      // sees and title always; shows when the app has it in one form only.
      const oneForm = Array.isArray(sl?.forms) && sl.forms.length === 1;
      if (sl?.forms != null && !(Array.isArray(sl.forms) && sl.forms.length && sl.forms.every((f) => f === 'phone' || f === 'desktop'))) lines.push(`slot ${sl?.id}: "forms" names phone and desktop`);
      for (const [field, what, max, need] of [['sees', 'what the slot shows a module, in plain words', 200, true], ['title', 'what a person calls it, like "Section tabs"', 32, true], ['shows', 'where to find it, in words that follow "Shows", like "on the phone\'s tab bar"', 60, oneForm]]) {
        const key = sl?.[field];
        if (key == null && !need) continue;
        if (typeof key !== 'string' || !key) { lines.push(`slot ${sl?.id}: "${field}" is missing (a strings key: ${what})`); continue; }
        for (const l of Build.LANGS) {
          const w = strings[l]?.[key];
          if (typeof w !== 'string' || !w.trim()) lines.push(`slot ${sl.id}: strings/${l}.json has no "${key}"`);
          else if (w.length > max) lines.push(`slot ${sl.id}: "${key}" in ${l} is longer than ${max} characters`);
        }
      }
    }
    say('Contracts', lines);
  }

  // Stray values: the allowlist may only shrink. A count or the exact values.
  {
    const lines = [];
    const file = opts.strayAllow || 'scripts/stray-allow.json';
    const list = has(file) ? JSON.parse(text(file)) : {};
    const allowed = list.files || list.allow || {};
    const scan = [...uiFiles(root, paths, opts), ...shellFiles(root, paths)];
    for (const f of scan) {
      // Comments are not code: /* */ and // everywhere, # in Python.
      const body = text(f).replace(/\/\*[\s\S]*?\*\//g, '').replace(f.endsWith('.py') ? /^\s*#.*$/gm : /^\s*\/\/.*$/gm, '');
      const found = (body.match(STRAY) || []).filter((v) => !v.includes('var('));
      const may = allowed[f];
      if (Array.isArray(may)) {
        const left = [...may];
        for (const v of found) { const i = left.indexOf(v); if (i >= 0) left.splice(i, 1); else lines.push(`${f}: ${v} is typed here; use the kit's tokens`); }
        if (left.length) lines.push(`${f}: ${left.join(', ')} no longer used; take it off ${file}`);
      } else {
        const n = may ?? 0;
        if (found.length > n) lines.push(`${f} has ${found.length} typed colours or curves (${found.slice(0, 4).join(', ')}), ${n} allowed: use the kit's tokens`);
        else if (found.length < n) lines.push(`${f} is down to ${found.length}; lower ${file} to keep it there`);
      }
    }
    say('Stray values', lines);
  }

  // Still alone: nothing installed gives the kit's own look and the still layout.
  if (app.kits?.web && has(`${app.kits.web}/still-packs.js`)) {
    const lines = [];
    const P = await import(pathToFileURL(path.join(root, app.kits.web, 'still-packs.js')));
    const css = text(`${app.kits.web}/still-tokens.css`);
    const theirs = {};
    for (const m of css.matchAll(/([^{}]+)\{([^}]*)\}/g)) {
      const sel = m[1].replace(/\/\*[\s\S]*?\*\//g, '');
      const b = sel.includes('"light"') ? 'light' : sel.includes('"dark"') ? 'dark' : sel.includes('"oled"') ? 'oled' : 'root';
      theirs[b] = { ...theirs[b], ...Object.fromEntries([...m[2].matchAll(/(--[\w-]+):\s*([^;]+);/g)].map((d) => [d[1], d[2].trim()])) };
    }
    for (const form of app.forms || ['desktop']) {
      const o = { app: app.id, form, contract };
      const still = P.validatePack(P.STILL_PACK, new Map(), { ...o, builtin: true }).pack;
      const base = P.validatePack(P.BASE_PACK, new Map(), { ...o, builtin: true }).pack;
      const r = P.resolveStack([{ pack: base, on: false }, { pack: still, on: true }], o);
      const mine = P.lookVars(r.look);
      for (const [b, vars] of Object.entries(theirs)) for (const [k, v] of Object.entries(vars)) if (mine[b]?.[k] !== v) lines.push(`${form} ${b} ${k}: kit ${v}, Still pack ${mine[b]?.[k] ?? 'nothing'}`);
      if (r.layout.name !== 'still') lines.push(`${form}: layout is ${r.layout.name}, not still`);
      for (const s of contract.settings || []) if (r.settings[s.key]?.value !== s.default) lines.push(`${form}: setting ${s.key} resolves to ${r.settings[s.key]?.value}, default ${s.default}`);
      const offersBase = (contract.layouts || []).some((l) => l.name === 'base' && (!l.forms || l.forms.includes(form)));
      if (offersBase) {
        const on = P.resolveStack([{ pack: base, on: true }, { pack: still, on: true }], o);
        if (on.layout.name !== 'base') lines.push(`${form}: Base turned on gives ${on.layout.name}, not base`);
      }
    }
    say('Still alone', lines);
  }

  // Own packs: the packs Still itself puts in the marketplace leave nothing out here.
  if (where && fs.existsSync(path.join(where, 'marketplace', 'packs'))) say('Own packs', await ownPacks(where, app, contract));

  // Core clean: core says what happened; the UI words it and draws it.
  {
    const lines = [];
    const BAD = [/QtWebEngine/, /QtWebChannel/, /vendor\/still/, /still-ui/, /\bStillUI\b/, /strings\/(en|de)\.json/, /\bdocument\./, /['"](\.\.?\/)+ui\//, /\bandroidx\.compose\b/, /\bapp\.still\.kit\b/, /\bandroid\.(view|widget|app)\b/];
    const dirs = [paths.core || 'core', paths.android && `${paths.android}/core/src/main`].filter(Boolean);
    for (const d of dirs) {
      for (const f of walk(path.join(root, d)).filter((x) => /\.(mjs|js|py|kt|cpp|h)$/.test(x) && !x.includes('__pycache__'))) {
        const body = fs.readFileSync(path.join(root, d, f), 'utf8');
        for (const bad of BAD) if (bad.test(body)) lines.push(`${d}/${f} mentions ${bad.source}`);
      }
    }
    say('Core clean', lines);
  }

  // Docs.
  say('Docs', ['README.md', 'CLAUDE.md', 'AGENTS.md', 'DESIGN.md'].filter((f) => has(f) && DASHES.test(text(f))).map((f) => `${f} has an em or en dash`));

  // The app's own.
  if (has('scripts/check-app.mjs')) {
    const own = await import(pathToFileURL(path.join(root, 'scripts', 'check-app.mjs')));
    say('App', (await own.default({ root, app, paths, strings, contract })) || []);
  }
  return fails;
}

/* What the contracts offer and the code never reads. A name counts as read when
   the code says it: in quotes, as a key of an object, or in a CSS attribute
   selector. In an app with an Android half, what is for the phone must be in the
   Kotlin and what is for the desktop in the web UI; without one the web UI has both. */
const rx = (s) => String(s).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const quoted = (s) => new RegExp(`(["'\`])${rx(s)}\\1`);
const said = (s) => new RegExp(`(["'\`=])${rx(s)}(["'\`\\]])|(^|[\\s{,(])${rx(s)}\\s*[:,}(]`, 'm');
/** Whether the code gives layout [name] a face of its own: a rule names it, or it is Still's with
    other defaults and the UI reads each option it sets differently. */
export function places(contract, name, ui, kt = '') {
  if (new RegExp(`data-layout=["']?${rx(name)}\\b`).test(ui)) return true;
  const both = (l) => l.forms || ['desktop', 'phone'];
  const mine = (contract.layouts || []).filter((l) => l.name === name);
  return mine.length > 0 && mine.every((l) => {
    const still = (contract.layouts || []).filter((x) => x.name === 'still' && both(x).some((f) => both(l).includes(f))).flatMap((x) => x.options || []);
    const other = (l.options || []).filter((o) => JSON.stringify(o.default) !== JSON.stringify(still.find((x) => x.key === o.key)?.default));
    return other.length > 0 && other.every((o) => quoted(o.key).test(`${ui}\n${kt}`));
  });
}
/** "later": ["android"] on a layout, an option or a gesture: the web app has it, the Android app follows. */
const isLater = (entry) => Array.isArray(entry?.later) && entry.later.includes('android');
export function unread(contract, app, ui, kt, strings) {
  const lines = [];
  const web = { code: ui, name: 'the UI' }, android = { code: kt, name: 'the Android app' };
  // Where each form's code is: [{ code, name }]. An entry with "later": ["android"] is what the
  // web has and the Android app follows with: then the web's code has to read it.
  const homes = (forms, entry) => {
    const f = forms || app.forms || ['desktop'];
    if (!kt || isLater(entry)) return [web];
    return [...(f.includes('desktop') && (app.forms || ['desktop']).includes('desktop') ? [web] : []), ...(f.includes('phone') ? [android] : [])];
  };
  const need = (what, forms, re, verb = 'reads', entry) => { for (const h of homes(forms, entry)) if (!re.test(h.code)) lines.push(`${what} is in the contract, but ${h.name} never ${verb} it`); };
  const words = (what, o) => {
    if (o?.title === undefined) return;
    const t = typeof o.title === 'string' ? Object.fromEntries(Build.LANGS.map((l) => [l, strings[l]?.[o.title]])) : o.title || {};
    for (const l of Build.LANGS) if (typeof t[l] !== 'string' || !t[l].trim()) lines.push(`${what}: its title has no ${l} words (${typeof o.title === 'string' ? `strings/${l}.json has no "${o.title}"` : 'a strings key, or { en, de }'})`);
  };
  const valueOf = (c) => (c && typeof c === 'object' ? c.value : c);
  const spec = (what, o, forms, read = true) => {
    words(what, o);
    for (const c of o.choices || []) words(`${what} ${valueOf(c)}`, c);
    for (const m of o.members || []) words(`${what} ${valueOf(m)}`, m);
    for (const m of o.required || []) if (!(o.members || []).some((x) => valueOf(x) === m)) lines.push(`${what}: required ${m} is not a member`);
    if (!read) return;
    // The default may be what happens when nothing is said, so only the others must be named.
    if (o.type === 'choice') for (const c of o.choices || []) if (valueOf(c) !== o.default) need(`${what} ${valueOf(c)}`, forms, said(valueOf(c)), 'places', o);
    if (o.type === 'list') for (const m of o.members || []) need(`${what} ${valueOf(m)}`, forms, said(valueOf(m)), 'places', o);
  };
  // Said to come later, and there already: the mark hides the next mistake.
  const arrived = (what) => lines.push(`${what} is marked "later" for Android, but the Android app has it now: take the mark away`);
  for (const l of contract.layouts || []) for (const own of l.options || []) {
    const o = isLater(l) ? { ...own, later: l.later } : own, what = `layout ${l.name}: option ${o.key}`;
    if (kt && isLater(o) && quoted(o.key).test(kt)) arrived(what);
    need(what, l.forms, quoted(o.key), 'reads', o);
    spec(what, o, l.forms, homes(l.forms, o).every((h) => quoted(o.key).test(h.code)));
  }
  for (const s of contract.settings || []) if (s.type === 'list') spec(`setting ${s.key}`, s);

  // Pictures: shown on one of the app's screens at least.
  const code = `${ui}\n${kt}`;
  for (const i of contract.images || []) {
    if (i === 'icons/*' || i.startsWith('icons/')) {
      if (!/packs\.create\(|\bcreatePacksUI\b|rememberStillPacks|\bP\.create\(/.test(code)) lines.push(`image ${i} is in the contract, but no code starts the kit's packs (StillUI.packs.create), so its icons never change`);
      continue;
    }
    const place = /^background\/(.+)$/.exec(i)?.[1];
    const q = `['"]${rx(place || i)}['"]`;
    const shows = place ? new RegExp(`[bB]ackground\\([^;]{0,120}?${q}`)
      : i === 'cover' ? /\b(?:StillUI|UI)\??\.cover\(|\bStillCover\(|image\(\s*['"]cover['"]/
      : i === 'logo' ? new RegExp(`\\b(?:StillUI|UI)\\??\\.logo\\(|image\\(\\s*${q}|images\\[\\s*${q}|PackImage\\(\\s*${q}`)
      : new RegExp(`image\\(\\s*${q}|images\\[\\s*${q}|PackImage\\(\\s*${q}`);
    if (!shows.test(code)) lines.push(`image ${i} is in the contract, but the UI never shows it${place ? ` (StillUI.background(el, '${place}'))` : i === 'cover' ? ' (StillUI.cover(el))' : i === 'logo' ? ' (StillUI.logo(el))' : ''}`);
  }

  // Gestures and keys: the trigger is bound, and every action it may do exists.
  const homesOf = new Map(); // action -> where its triggers are
  for (const g of contract.gestures || []) {
    const [place, name] = String(g.trigger).split('.');
    const f = g.forms || app.forms || ['desktop'];
    // What an action must be done by: every app that has one of its triggers already.
    for (const a of g.actions || []) for (const h of homes(f, g)) homesOf.set(a, (homesOf.get(a) || new Set()).add(h));
    const bound = place === 'key' ? /\b(?:StillUI|UI)\??\.keys\(|\bstillKeys\(|keyTrigger\(/ : new RegExp(`place\\s*[:=]\\s*['"]${rx(place)}['"]|[gG]estures\\(\\s*['"]${rx(place)}['"]${place === 'row' ? '|\\bStillSwipeRow\\(' : ''}`);
    if (kt && isLater(g) && (quoted(g.trigger).test(kt) || bound.test(kt))) arrived(`gesture ${g.trigger}`);
    for (const h of homes(f, g)) if (!quoted(g.trigger).test(h.code) && !bound.test(h.code)) lines.push(`gesture ${g.trigger} is in the contract, but ${h.name} never listens for it (${place === 'key' ? 'StillUI.keys({ actions })' : `StillUI.gestures(el, { place: '${place}', actions })`})`);
    if (name === undefined) lines.push(`gesture ${g.trigger} is not a trigger Still knows (PACK-FORMAT.md, Gestures)`);
    words(`gesture ${g.trigger}`, g);
    for (const a of g.actions || []) if (!(contract.actions || []).some((x) => x.name === a)) lines.push(`gesture ${g.trigger} offers ${a}, which is not among the actions`);
  }
  for (const a of contract.actions || []) {
    if (!homesOf.has(a.name)) lines.push(`action ${a.name} is in the contract, but no gesture or key offers it`);
    else for (const h of homesOf.get(a.name)) if (!said(a.name).test(h.code)) lines.push(`action ${a.name} is in the contract, but ${h.name} never does it`);
    if (a.title === undefined) lines.push(`action ${a.name}: its title is missing (a strings key, or { en, de })`);
    words(`action ${a.name}`, a);
  }
  return lines;
}

/* New parts (PACK-FORMAT.md, New parts of an app). A pack or a person's list hides what it
   leaves out, but only what it could know, so a member that came later says since when it is
   there. What each app had in its lists on 23 December 2026, the day this rule began. This list
   never grows: whatever is not in it needs its day. */
const LISTS_FROM = '2026-12-23'; // LISTS_FROM in ui/still-arrange.js
const FIRST_LISTS = {
  'still': {
    'still bar.buttons': 'back forward reload bookmarks history downloads chat settings tool minimize maximize close bookmark share',
    'still newtab.sections': 'brand search sites bookmarks',
    'base bar.buttons': 'back forward reload bookmarks history downloads chat settings tool minimize maximize close newTab tabs menu',
    'base newtab.sections': 'brand search sites bookmarks',
    'tool_button': 'downloads agents history bookmarks settings chat permissions browser theme original tabdock',
  },
  'still-music': {
    'still player.buttons': 'shuffle previous play next repeat',
    'still home.sections': 'recent foryou releases discover mixes playlists added albums artists shortcuts missing',
    'still tabs.shown': 'home search library settings',
    'base player.buttons': 'shuffle previous play next repeat',
    'base home.sections': 'recent foryou releases discover mixes playlists added albums artists shortcuts missing',
    'base tabs.shown': 'home search library settings',
  },
  'still-player': {
    'still controls.shown': 'previous play next time seek mute volume fullscreen',
    'base controls.shown': 'previous play next time seek mute volume fullscreen',
  },
  'still-storage': {
    'still map.views': 'map flat directories grid',
    'still list.views': 'files folders growth review',
    'base map.views': 'map flat directories grid',
    'base list.views': 'files folders growth review',
  },
  'still-health': {
    'still views.order': 'today journal physical',
    'still today.sections': 'schedule places tomorrow capture plan tasks water routines',
    'base views.order': 'today journal physical',
    'base today.sections': 'schedule places tomorrow capture plan tasks water routines',
  },
  'still-manager': {
    'still views.order': 'apps packs devices',
    'base views.order': 'apps packs devices',
  },
};
/** Members of the contract's lists that do not say since when they are there, or say it wrong. */
export function newParts(contract, id) {
  const lines = [], first = FIRST_LISTS[id] || {};
  const real = (d) => typeof d === 'string' && /^\d{4}-\d\d-\d\d$/.test(d) && !Number.isNaN(Date.parse(d)) && new Date(d).toISOString().startsWith(d);
  const list = (what, key, o) => {
    if (o.type !== 'list') return;
    const had = (first[key] || '').split(' ');
    // A list that is new as a whole says it once.
    if (!first[key] && o.since === undefined && (o.members || []).some((m) => !m?.since)) { lines.push(`${what} is a new list and does not say since when: "since": "<the day of the release that brings it>" beside its key`); return; }
    if (o.since !== undefined && !(real(o.since) && o.since > LISTS_FROM)) lines.push(`${what}: "since" must be a day after ${LISTS_FROM}, such as "2027-01-10"`);
    for (const m of o.members || []) {
      const name = m && typeof m === 'object' ? m.value : m, since = (m && typeof m === 'object' && m.since) || o.since;
      if (!/^[^-\s].{0,59}$/.test(name)) lines.push(`${what} ${name}: a member's name has 1 to 60 letters and does not start with "-"`);
      if (had.includes(name)) continue;
      if (since === undefined) lines.push(`${what} ${name} is new and does not say since when, so packs and people's own lists from before would hide it: { "value": "${name}", "since": "<the day of the release that brings it>" }`);
      else if (since !== o.since && !(real(since) && since > LISTS_FROM)) lines.push(`${what} ${name}: "since" must be a day after ${LISTS_FROM}, such as "2027-01-10"`);
    }
  };
  for (const l of contract.layouts || []) {
    if (l.like === undefined) continue;
    const says = Build.LANGS.map((x) => (typeof l.like === 'object' ? l.like?.[x] : null));
    if (says.some((x) => typeof x !== 'string' || !x.trim() || x.length > 40)) lines.push(`layout ${l.name}: "like" names a kind of app in both languages, up to 40 letters: { "en": "music apps", "de": "Musik-Apps" }`);
  }
  for (const l of contract.layouts || []) for (const o of l.options || []) list(`layout ${l.name}: option ${o.key}`, `${l.name} ${o.key}`, o);
  for (const s of contract.settings || []) list(`setting ${s.key}`, s.key, s);
  return lines;
}

/** The Android app's own Kotlin (not the kit copy, not generated), as one text. '' without one. */
function kotlin(root, paths) {
  if (!paths.android) return '';
  const dir = path.join(root, paths.android);
  const kits = Object.values(JSON.parse(fs.readFileSync(path.join(root, 'still-app.json'), 'utf8')).kits || {}).map((k) => `${k}/`);
  return walk(dir).filter((f) => f.endsWith('.kt') && /(^|\/)src\/main\//.test(f) && !kits.some((k) => `${paths.android}/${f}`.startsWith(k)))
    .map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n').replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
}

/** Where the app still builds the shared Settings groups itself (DESIGN.md, The Settings page): lines to read, never failures. */
export function ownSettings(root) {
  const { app, paths } = Build.load(root);
  const out = [];
  for (const p of uiFiles(root, paths, app.check || {})) {
    const code = blankComments(fs.readFileSync(path.join(root, p), 'utf8'));
    const at = (re) => { const m = re.exec(code); return m && `${p}:${code.slice(0, m.index).split('\n').length}`; };
    const page = !/\bsettingsPage\(/.test(code) && at(/\b(?:StillUI|UI)\.(?:themePicker|devicesGroup)\(/);
    if (page) out.push(`${page} builds a shared group: StillUI.settingsPage gives Theme, Agents, Devices, Language and Updates in one order and one set of words`);
    const due = !/\bwhatsNew\.after\(/.test(code) && at(/\bwhatsnew\b[^;\n]{0,40}!==\s*[\w.]*version/i);
    if (due) out.push(`${due} opens What's new on any other version, also on a fresh install: StillUI.whatsNew.after(seen, version)`);
  }
  return out;
}

/** A row's line (DESIGN.md, Words, Full stops): one sentence has none at its end, two or more each have theirs. What is wrong, or null. */
export function fullStop(text) {
  const t = String(text).trim();
  if (/[.!?…:]["”“)]?\s+\S/.test(t.replace(/\b(z\. ?B|e\.g|i\.e|d\. ?h|Min|Std|Nr)\./g, '$1'))) return /[.!?…:]["”“)]?$/.test(t) || !/[.!?]["”“)]?\s+\S/.test(t) ? null : 'needs a full stop at its end too';
  return /(?<!\.|\b(?:Min|Std))\.$/.test(t) ? 'is one sentence, so it has no full stop' : null;
}
/** Words the kit itself writes one way: lines to read, never failures. A line is what a key ending in line or note says. */
export function smallWords(root) {
  const { paths, strings } = Build.load(root), out = [];
  for (const l of Build.LANGS) for (const [k, s] of Object.entries(strings[l])) {
    if (typeof s !== 'string') continue;
    const why = /(^|[._])(line|note)$|(Line|Note)$/.test(k) && fullStop(s);
    if (why) out.push(`${paths.strings}/${l}.json: "${k}" ${why}`);
    if (/\bStill-Apps?\b/.test(s)) out.push(`${paths.strings}/${l}.json: "${k}" says "Still-App": it is "Still App", without a hyphen`);
  }
  return out;
}

/** Shared things the app draws but does not offer packs and the person: lines to read, never failures. */
export function hints(root) {
  const { app, paths } = Build.load(root);
  const c = {};
  for (const name of ['layouts', 'settings', 'images', 'gestures']) {
    const f = path.join(root, paths.contracts, `${name}.json`);
    if (fs.existsSync(f)) Object.assign(c, JSON.parse(fs.readFileSync(f, 'utf8')));
  }
  const ui = uiFiles(root, paths, app.check || {}).map((p) => fs.readFileSync(path.join(root, p), 'utf8')).join('\n'), kt = kotlin(root, paths), code = `${ui}\n${kt}`;
  const options = (c.layouts || []).flatMap((l) => l.options || []), images = c.images || [], gestures = (c.gestures || []).map((g) => g.trigger);
  const on = (place) => gestures.some((g) => g.startsWith(`${place}.`));
  const out = [];
  const waits = [...(c.layouts || []).flatMap((l) => (l.options || []).filter((o) => isLater(l) || isLater(o)).map((o) => o.key)), ...(c.gestures || []).filter(isLater).map((g) => g.trigger)];
  if (waits.length) out.push(`on Android later, as the contract says: ${[...new Set(waits)].join(', ')}`);
  if (!images.includes('icons/*')) out.push('its icons: "icons/*" in contracts/images.json (the kit redraws them, nothing else to do)');
  if (!images.some((i) => i.startsWith('background/'))) out.push('a picture behind a page: "background/<place>" in contracts/images.json and StillUI.background(el, place)');
  if (!images.includes('cover') && /(?<!viewport-fit=|size:\s*|fit:\s*)\b(covers?|poster|artwork)\b/i.test(code)) out.push('its default cover: "cover" in contracts/images.json and StillUI.cover(el)');
  if (/st-tabbar|\bTabBar\(|NavigationBar\(/.test(code) && !options.some((o) => /tab/i.test(o.key))) out.push('its tabs: which, in what order, at which edge (options of a layout in contracts/layouts.json)');
  if ((c.layouts || []).length && !options.some((o) => o.type === 'list')) out.push('the order of something: no layout has a list option (contracts/layouts.json, "type": "list")');
  if ((c.layouts || []).some((l) => l.name === 'base' && !l.like)) out.push('Base in this app\'s words: "like": { "en": "music apps", "de": "Musik-Apps" } on the layout base (the kind of app people know it from, never a product)');
  for (const l of c.layouts || []) for (const o of l.options || []) if (!o.title) out.push(`layout ${l.name}: option ${o.key} to the person too: give it a title and it shows as a row under Layout`);
  if (/rowSwipe\(|st-swipe-row|SwipeRow\(/.test(code) && !on('row')) out.push('what swiping a row does: row.swipeLeft and row.swipeRight in contracts/gestures.json');
  if (/\bmini[- ]?(player|bar)\b/i.test(code) && !on('mini')) out.push('the mini player\'s swipes: mini.swipeUp and the others in contracts/gestures.json');
  if (/addEventListener\(\s*['"]keydown|onkeydown/.test(ui) && !on('key')) out.push('its keys: key.<key> in contracts/gestures.json and StillUI.keys({ actions })');
  return out;
}

/* Typed words. Comments become blanks (lines kept), then three kinds of place
   where people read text: a property set to a literal (el.textContent = 'Hi',
   also title, placeholder, innerText, ariaLabel, alt), setAttribute with one
   of those names, and those attributes in markup (title="Hi"); toast('Hi')
   too. Text inside a call (t('key'), fill(...)) and ${...} is a lookup, not
   typed; markup with data-i18n on the same tag is filled from strings/. */
export function typedTexts(source) {
  const code = blankComments(source);
  const lines = source.split('\n');
  const lineOf = (i) => code.slice(0, i).split('\n').length;
  const out = [];
  const push = (i, where, text) => {
    const line = lineOf(i);
    out.push({ line, where, text, allowed: /still-check:\s*typed/.test(lines[line - 1] || '') });
  };
  const PROPS = /\.(textContent|innerText|title|placeholder|ariaLabel|alt)\s*\+?=(?!=)/g;
  for (const m of code.matchAll(PROPS)) for (const t of topLiterals(code, m.index + m[0].length, 'statement')) push(m.index, m[1], t);
  for (const m of code.matchAll(/\bsetAttribute\(\s*(['"])(aria-label|title|placeholder|alt)\1\s*,/g)) for (const t of topLiterals(code, m.index + m[0].length, 'argument')) push(m.index, m[2], t);
  for (const m of code.matchAll(/(?:\bStillUI\.|\bUI\.|[^.\w])toast\(/g)) for (const t of topLiterals(code, m.index + m[0].length, 'argument')) push(m.index, 'toast', t);
  for (const m of code.matchAll(/\s(aria-label|title|placeholder|alt)=\\?(["'])((?:(?!\\?\2).)*)\\?\2/g)) {
    const tagStart = code.lastIndexOf('<', m.index), tagEnd = code.indexOf('>', m.index);
    const tag = code.slice(tagStart, tagEnd < 0 ? undefined : tagEnd);
    if (/data-i18n/.test(tag)) continue;
    const text = m[3].replace(/\$\{[^}]*\}/g, ' ').trim();
    if (/\p{L}/u.test(text)) push(m.index, m[1], text);
  }
  return out;
}

function blankComments(s) {
  let out = '', i = 0, q = null;
  while (i < s.length) {
    const c = s[i], d = s[i + 1];
    if (q) {
      out += c;
      if (c === '\\') { out += s[i + 1] ?? ''; i += 2; continue; }
      if (c === q) q = null;
      i++;
      continue;
    }
    if (c === '/' && d === '/') { while (i < s.length && s[i] !== '\n') { out += ' '; i++; } continue; }
    if (c === '/' && d === '*') { const end = s.indexOf('*/', i + 2); const stop = end < 0 ? s.length : end + 2; out += s.slice(i, stop).replace(/[^\n]/g, ' '); i = stop; continue; }
    if (c === '"' || c === "'" || c === '`') q = c;
    out += c;
    i++;
  }
  return out;
}

// The string literals at the top level of an expression starting at i: the
// statement (up to ; or the line's end at depth 0) or one argument (up to , or )).
function topLiterals(code, i, kind) {
  const found = [];
  let depth = 0;
  for (; i < code.length; i++) {
    const c = code[i];
    if (c === '"' || c === "'" || c === '`') {
      let j = i + 1, body = '';
      while (j < code.length && code[j] !== c) {
        if (code[j] === '\\') { body += code[j + 1]; j += 2; continue; }
        if (c === '`' && code[j] === '$' && code[j + 1] === '{') {
          let k = j + 2, n = 1;
          while (k < code.length && n) { if (code[k] === '{') n++; else if (code[k] === '}') n--; k++; }
          body += ' ';
          j = k;
          continue;
        }
        body += code[j];
        j++;
      }
      // A literal compared with (x === 'open') is a value, not words.
      const compared = /(===?|!==?)\s*$/.test(code.slice(Math.max(0, i - 8), i)) || /^\s*(===?|!==?)/.test(code.slice(j + 1, j + 9));
      if (depth === 0 && !compared && /\p{L}/u.test(body)) found.push(body.trim());
      i = j;
      continue;
    }
    if ('([{'.includes(c)) depth++;
    else if (')]}'.includes(c)) { if (depth === 0) break; depth--; }
    else if (depth === 0 && (c === ';' || (c === ',' && kind === 'argument') || (c === '\n' && kind === 'statement' && !/[+?:]\s*$/.test(code.slice(Math.max(0, i - 40), i)) && !/^\s*[+?:.]/.test(code.slice(i + 1, i + 40))))) break;
  }
  return found;
}

/** The web UI's own files: not the kit copy, not the generated ones. */
function uiFiles(root, paths, opts) {
  if (opts.ui) return opts.ui;
  const dir = path.join(root, paths.ui);
  if (!fs.existsSync(dir)) return [];
  const skip = new Set(['strings.js', 'app-info.js']);
  const kits = Object.values(JSON.parse(fs.readFileSync(path.join(root, 'still-app.json'), 'utf8')).kits || {}).map((k) => `${k}/`);
  return walk(dir).map((f) => `${paths.ui}/${f}`).filter((f) => /\.(js|mjs|css|html)$/.test(f) && !skip.has(path.basename(f)) && !kits.some((k) => f.startsWith(k)));
}

/** The desktop shell's files: they may not type colours either. */
function shellFiles(root, paths) {
  const d = paths.desktop || 'desktop';
  const dir = path.join(root, d);
  if (!fs.existsSync(dir)) return [];
  return walk(dir).filter((f) => /\.(js|mjs|cjs|py)$/.test(f) && !f.startsWith('node_modules/') && !f.includes('__pycache__')).map((f) => `${d}/${f}`);
}

/** The app's tests. Returns how many runs failed. */
export function tests(root, app = JSON.parse(fs.readFileSync(path.join(root, 'still-app.json'), 'utf8'))) {
  let bad = 0;
  const run = (cmd, args) => {
    const r = spawnSync(cmd, args, { cwd: root, stdio: 'inherit' });
    if (r.status !== 0) { console.error(`Tests: ${[cmd, ...args].join(' ')} failed`); bad++; }
  };
  const dir = path.join(root, app.paths?.test || 'test');
  // node:test files, and plain test-*.js scripts (they pass by exiting 0).
  const js = walk(dir).filter((f) => /\.test\.m?js$/.test(f) || /^test-[\w.-]+\.m?js$/.test(path.basename(f))).map((f) => path.join(dir, f));
  if (js.length) run(process.execPath, ['--test', '--test-reporter=dot', ...js]);
  if (walk(dir).some((f) => /^test_.*\.py$/.test(path.basename(f)))) run('python', ['-B', '-m', 'unittest', 'discover', '-s', path.relative(root, dir) || '.', '-t', '.', '-q']);
  for (const c of app.check?.tests || []) run(c[0], c.slice(1));
  return bad;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const args = process.argv.slice(2);
  const root = Build.appRoot(args);
  try {
    const fails = await check(root, { fresh: !args.includes('--pin-only') });
    const more = hints(root), own = ownSettings(root), small = smallWords(root);
    const could = () => { if (more.length) console.log(`Could offer packs and the person:\n${more.map((l) => `  ${l}`).join('\n')}`); if (own.length) console.log(`Settings is not the kit's one page yet:\n${own.map((l) => `  ${l}`).join('\n')}`); if (small.length) console.log(`Small words (DESIGN.md, Words):\n${small.map((l) => `  ${l}`).join('\n')}`); };
    if (fails.length) { for (const l of fails) console.error(l); could(); process.exit(1); }
    console.log('Kit pin, kit fresh, words, typed words, What\'s new, version, contracts, new parts, stray values, Still alone, own packs, core clean and docs pass.');
    could();
    if (args.includes('--all')) {
      if (tests(root)) process.exit(1);
      console.log('Tests pass.');
    }
  } catch (e) {
    console.error(e.stack || e.message);
    process.exit(1);
  }
}
