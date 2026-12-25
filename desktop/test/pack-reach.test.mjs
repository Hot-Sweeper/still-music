// How far a pack's look reaches in Still Music on the computer (still-ecosystem plans/ACCEPTANCE.md, F2; the
// friend test of 22 December 2026, faults 4, 5, 11, 12 and 15): its font and text size reach every word, its
// corners every chip, field, button and tile (things round by meaning stay round), its muted colour the quietest
// text, its own player bar at the top gets the room Still's own bar has, and one double click does one thing.
// With Still's own look every value comes out as before (the pictures before and after are compared by hand).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import * as P from '../../app/vendor/still/still-packs.js';
import { mutedFromPack, rowFromPack } from '../../app/packs.js';
// gestures.js reads the motion setting and listens to the page when it loads.
globalThis.matchMedia ??= () => ({ matches: false, addEventListener() {} });
globalThis.addEventListener ??= () => {};
const { oneThingPerDoubleClick } = await import('../../app/gestures.js');

const read = (f) => fs.readFileSync(new URL(`../../app/${f}`, import.meta.url), 'utf8');
const SHEETS = ['app.css', 'songsound.css'];
/** Every declaration of a property in a sheet: [selector, value], comments taken out. */
function decls(css, prop) {
  const out = [];
  const plain = css.replace(/\/\*[\s\S]*?\*\//g, '');
  for (const m of plain.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const sel = m[1].trim().replace(/\s+/g, ' ');
    for (const d of m[2].split(';')) {
      const at = d.indexOf(':');
      if (at > 0 && d.slice(0, at).trim() === prop) out.push([sel, d.slice(at + 1).trim()]);
    }
  }
  return out;
}

test('the font: every word takes the kit family, which a pack\'s font replaces', () => {
  const css = read('app.css');
  const families = SHEETS.flatMap((f) => decls(read(f), 'font-family'));
  assert.deepEqual(families, [[':root', 'var(--st-font)']], 'one family for the app, the kit\'s');
  // No second copy of Inter or the hyphen: the kit's faces are the ones.
  assert.doesNotMatch(css, /@font-face/);
  // Shorthands only inherit.
  for (const f of SHEETS) for (const [sel, v] of decls(read(f), 'font')) assert.match(v, /^inherit$/, `${f} ${sel}`);
  // The letter on a dragged song is drawn in the page's family.
  assert.match(read('songdrag.js'), /px \$\{cs\.fontFamily/);
});

test('the text size: every size in the app\'s sheets follows the pack\'s scale', () => {
  for (const f of SHEETS) {
    for (const [sel, v] of decls(read(f), 'font-size')) {
      // Letters on a cover grow with the cover (cqi, its --s), everything else with --st-type.
      if (/var\(--st-type\)|cqi\b|var\(--(np-)?s\)|^inherit$/.test(v)) continue;
      assert.fail(`${f}: ${sel} { font-size: ${v} } does not follow a pack's text size`);
    }
  }
});

// Round by meaning, or Still's own geometry the kit keeps for everyone (menus and toasts): these keep their shape.
const ROUND = [
  /^::-webkit-scrollbar-thumb$/, // the scroll bar
  /\.bigplay\.wide$/, /\.sk-play$/, // the play button and its placeholder
  /^\.sg-pill$/, // the song being dragged
  /^\.toast\b|\.toast-(act|body)/, // the toast
  /^\.menu\b(?! \.cover)(?! \.song-sound \.(btn|eq-chip))/, /^\.menu-hl$/, // menus
  /^a\.np-from$/, // the full player's "Playing from", a link
  /\.np-seek\.held/, /^\.sk-line$|^\.hero h1 \.sk-line$/, // the held seek bar, placeholder lines
  /^\.top-control/, // the window's own buttons
  /^\.switch$/, // a switch
];
test('the corners: a pack\'s radius reaches every chip, field, button, tile and cover; 0 is square', () => {
  const left = [];
  for (const f of SHEETS) {
    for (const [sel, v] of decls(read(f), 'border-radius')) {
      if (/^(0|0px|inherit|50%)$/.test(v)) continue; // square, or a circle
      if (/^(\d+(\.\d+)?px ?)+$/.test(v) && Math.max(...v.split(' ').map(parseFloat)) <= 3) continue; // hairlines and bars
      if (/var\(--still-radius|var\(--st-r\)|var\(--r(-sm|-lg)?\)|var\(--sg-r\)/.test(v)) {
        // Concentric corners scale what they add too, so 0 stays 0.
        for (const [, px] of v.matchAll(/\+ (\d+px)(?! \* var\(--still-radius)/g)) assert.fail(`${f}: ${sel} adds ${px} that a pack's 0 keeps`);
        continue;
      }
      if (ROUND.some((r) => sel.split(',').every((s) => r.test(s.trim())))) continue;
      left.push(`${f}: ${sel} { border-radius: ${v} }`);
    }
  }
  assert.deepEqual(left, [], 'corners a pack cannot reach');
});

test('the corners: a pill is Still\'s 999 px at 1 and follows the pack below it', () => {
  const css = read('app.css') + read('songsound.css');
  // The app's own pills take the kit's rule (ROUND2-ADOPT, pack-findings 4): no --round of its own any more.
  assert.doesNotMatch(css, /--round\b/);
  const pills = [...css.matchAll(/border-radius: max\(calc\((\d+)px \* var\(--st-r\)\), var\(--st-round\)\)/g)];
  assert.ok(pills.length >= 5, 'the app\'s own pills follow the kit\'s rule');
  const stRound = (r) => Math.min(999, Math.max(0, 999 + (r - 1) * 99999));
  const pill = (half, r) => Math.max(half * r, stRound(r));
  assert.equal(pill(19, 1), 999, 'drawn exactly as before');
  assert.equal(pill(19, 0), 0);
  assert.ok(Math.abs(pill(19, 0.3) - 5.7) < 1e-9);
  assert.ok(pill(19, 1.5) > 19, 'rounder than half the height: a pill');
  // The kit's search field and its Freeplay, on Home and the search page: the kit's own pills follow the
  // corners since web kit 150, so the app keeps no rule of its own for them.
  const kit = fs.readFileSync(new URL('../../app/vendor/still/still-ui.css', import.meta.url), 'utf8');
  assert.match(kit, /\.st-search \{[^}]*border-radius: max\(calc\(26px \* var\(--st-r\)\), var\(--st-round\)\);/);
  assert.match(kit, /\.st-search-action \{[^}]*border-radius: max\(calc\(18px \* var\(--st-r\)\), var\(--st-round\)\);/);
  assert.match(kit, /--st-round: clamp\(0px, calc\(999px \+ \(var\(--st-r\) - 1\) \* 99999px\), 999px\);/);
  assert.doesNotMatch(css, /\.st-search(-action)?\b[^{]*\{[^}]*border-radius/, 'no own rule for the kit\'s search');
});

// A pack with its own muted colours (the loud test pack), and one that changes only the corners.
const CARNIVAL = new URL('./fixtures/carnival/', import.meta.url);
const files = (dir, pre = '') => Object.fromEntries(fs.readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory()
  ? Object.entries(files(new URL(`${e.name}/`, dir), `${pre}${e.name}/`)) : [[pre + e.name, new Uint8Array(fs.readFileSync(new URL(e.name, dir)))]])));
const MUTED = JSON.parse(fs.readFileSync(new URL('still-pack.json', CARNIVAL), 'utf8'));
const CORNERS = { format: 1, id: 'org.test.corners', name: 'Corners', version: '1.0.0', author: 'Test', look: [{ shape: { radius: 0.5 } }] };
const enc = (o) => new TextEncoder().encode(JSON.stringify(o));
const engine = () => P.createPacks({ app: 'still-music', appName: 'Still Music', contract: { app: 'still-music', version: 1 }, root: null, store: P.memoryStore() });

test('quiet text: where a pack gives the muted colour, song lengths and times take it; Still\'s greys stay otherwise', async () => {
  const packs = engine();
  assert.deepEqual(mutedFromPack(packs.look()), [], 'Still alone: its own greys');
  await packs.add(P.writeZip({ 'still-pack.json': enc(CORNERS) }));
  packs.setOn(CORNERS.id, true);
  assert.deepEqual(mutedFromPack(packs.look()), [], 'a pack without a muted colour changes no grey');
  await packs.add(P.writeZip(files(CARNIVAL)));
  packs.setOn(MUTED.id, true);
  assert.deepEqual(mutedFromPack(packs.look()), ['oled', 'dark', 'light']);
  packs.setOn(MUTED.id, false);
  assert.deepEqual(mutedFromPack(packs.look()), [], 'off: Still\'s greys again');
  assert.deepEqual(mutedFromPack(null), []);

  const css = read('app.css');
  for (const cx of ['oled', 'dark', 'light']) assert.ok(css.includes(`:root[data-theme="${cx}"][data-pack-muted~="${cx}"]`), cx);
  assert.match(css, /\[data-pack-muted~="light"\] \{ --faint: var\(--still-muted\); \}/);
  // Song lengths, times and the menu's heads are --faint.
  for (const sel of ['.tr .d', '.time', '.np-times']) assert.ok(decls(css, 'color').some(([s, v]) => s === sel && v === 'var(--faint)'), sel);
  const app = read('app.js');
  assert.match(app, /if \(ch\.includes\('look'\)\) paintQuiet\(\);/);
  assert.match(app, /\['packMuted', mutedFromPack\(look\)\]/);
});

test('the row that plays takes the fill a pack gives for what is open, and stays Still\'s soft grey without one', async () => {
  const packs = engine();
  assert.deepEqual(rowFromPack(packs.look()), [], 'Still alone');
  await packs.add(P.writeZip(files(CARNIVAL)));
  packs.setOn(MUTED.id, true);
  assert.deepEqual(rowFromPack(packs.look()), ['oled', 'dark', 'light']);
  const css = read('app.css');
  for (const cx of ['oled', 'dark', 'light']) assert.ok(css.includes(`:root[data-theme="${cx}"][data-pack-row~="${cx}"]`), cx);
  for (const sel of ['.tr.current', '.li[aria-current="page"]']) assert.ok(css.includes(`${sel} { background: var(--row-on); }`), sel);
  assert.match(read('app.js'), /\['packRow', rowFromPack\(look\)\]/);
});

test('the player at the top: a pack\'s own bar ends where Still\'s own bar\'s buttons end, before the window\'s', () => {
  const css = read('app.css');
  const own = decls(css, 'padding-right').find(([s]) => s === '.app[data-player="top"]:not([data-lib-side="hidden"]) .p-right');
  assert.deepEqual(own?.[1], 'var(--controls-w)');
  const frame = decls(css, 'width').find(([s]) => s === '.app[data-player="top"]:not([data-lib-side="hidden"]) #player > .st-slot-frame');
  // An iframe does not stretch between left and right (300 px), so its width is set.
  assert.deepEqual(frame?.[1], 'calc(100% - var(--controls-w))');
});

/** A window of events, enough for oneThingPerDoubleClick. */
function fakeWindow() {
  const on = { click: [], dblclick: [] };
  return {
    addEventListener: (t, fn) => on[t].push(fn),
    removeEventListener: (t, fn) => { on[t] = on[t].filter((f) => f !== fn); },
    /** One event at `target`; returns whether it reached the page (not stopped). */
    fire(type, target, detail, timeStamp) {
      let stopped = false;
      const e = { type, target, detail, timeStamp, isTrusted: true, stopImmediatePropagation() { stopped = true; }, preventDefault() {} };
      for (const fn of on[type]) fn(e);
      return !stopped;
    },
  };
}
/** An element in a tree of names: closest() matches its own name or an ancestor's, as a selector of names. */
function el(name, parent = null) {
  const me = { name, parent, contains: (o) => { for (let x = o; x; x = x.parent) if (x === me) return true; return false; } };
  me.closest = (sel) => { for (let x = me; x; x = x.parent) if (sel.split(',').map((s) => s.trim()).includes(x.name)) return x; return null; };
  return me;
}

test('one double click does one thing: the second press is not the click of the big player the first one opened', () => {
  const win = fakeWindow();
  const stop = oneThingPerDoubleClick('[data-cmd="big"]', win);
  const side = el('[data-cmd="big"]'), sideImg = el('img', side);
  const npArt = el('.np-art'), npImg = el('img', npArt);
  // The side panel's cover: its click opens the big player; the second press lands on the big cover.
  assert.equal(win.fire('click', sideImg, 1, 1000), true, 'the first click opens');
  assert.equal(win.fire('click', npImg, 2, 1180), false, 'no click on the big cover: its picture stays shut');
  assert.equal(win.fire('dblclick', npImg, 2, 1180), false, 'no double click there: a pack\'s like does not run');
  // A real double click on the big cover is the cover's.
  assert.equal(win.fire('click', npImg, 1, 3000), true);
  assert.equal(win.fire('dblclick', npImg, 2, 3150), true, 'a double click of its own');
  // The same control twice still counts: a double click on the side cover that stayed under the pointer.
  assert.equal(win.fire('click', sideImg, 1, 5000), true);
  assert.equal(win.fire('dblclick', sideImg, 2, 5150), true);
  // Later than a double click: an ordinary click again.
  win.fire('click', sideImg, 1, 7000);
  assert.equal(win.fire('click', npImg, 2, 7800), true);
  stop();
  assert.equal(win.fire('click', sideImg, 1, 9000) && win.fire('dblclick', npImg, 2, 9100), true, 'stopped: nothing held');
  // The app binds it to what opens the big player.
  assert.match(read('gestures.js'), /oneThingPerDoubleClick\('\[data-cmd="big"\]'\);/);
});
