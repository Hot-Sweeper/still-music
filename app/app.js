import { centreControls } from './centre.js';
// The shared library, window.StillUI (still-ecosystem ui/): before anything here uses it.
import './vendor/still/still-ui.global.js';
import { elapsed } from './listening-profile.js';
import { masterKey, isMaster, savedCovers } from './art-master.js';
import { forYou } from './for-you.js';
import { artistNames } from './recommend.js';
// Still Music. Library, playlists and playback live in this app (IndexedDB)
// until a home is connected (server/home.mjs). On the computer, songs are
// listened to by a local model so recommendations come from how they sound.
import { readTags } from './tags.js';
import { readExport, buildIndex, findMatch, matchKey, versionOf, normalize } from './importers.js';
import { matchSong, searchable, lookThrough, songsSeen } from './match.js';
import * as RF from './recent.js';
import { addedOn, within, topOf } from './base.js';
import { initGestures, initControlHaptics, bindPlaces, haptic } from './gestures.js';
import { createHome, HEARD as HOME_HEARD, packTrack, unpackTrack, packVec, unpackVec } from './home.js';
import { planAt, planGlided } from './blend.js';
import { createSpeed, createGlider, label as speedLabel, songGlide, handGlide, glideMs, inSpeed } from './speed.js';
import { createSpaces } from './space.js';
import { createSpeedRow } from './speed-row.js';
import { createFits } from './fits.js';
import { createDiary } from './diary.js';
import { createThumbs } from './thumbs.js';
import { blendSettings } from './blend-settings.js';
import { createSettings } from './settings-page.js';
import { pluginExtras } from './plugin-extras.js';
import { createPluginsUI } from './plugins.js';
import { createUpdatesUI } from './updates-ui.js';
import { settingsSeen, markSettingsSeen } from './settings-found.js';
import { backgroundMeasure, knownFields, mergeMeasurements } from './edge-sync.js';
import { createChain, measure, autoMeasure, FEEL_V, EDGES_V, BANDS as EQ_BANDS, PRESETS, RANGE as EQ_RANGE, LEVELS, TARGET, CREST } from './chain.js';
import { createSongSound, dbLabel, hzLabel } from './songsound.js';
import { eqCurve, boostsAdjust, plainAdjust } from './adjust.js';
import * as PG from './pageglow.js';
import { coverOut, coverIn, coverReset, textOut, fadeIn, blocksOut, listOut, glideOut, shelfOut, tileHover, layoutOut, SETTLE, D as MOTION, EASE, EASE_OUT } from './change.js';
import { initMorph, morphOpen, morphClose, morphSong, settleText, flying } from './morph.js';
import { setLine, scanLines, keepLine, refitLine } from './marquee.js';
import { initReorder } from './reorder.js';
import { initGlyphs, glyphShuffle, glyphRepeat, glyphVolume } from './glyphs.js';
import { initViewer } from './viewer.js';
import { initSongDrag, draggingHere, isSongDrag } from './songdrag.js';
import { metaOf, pictureOf, wantsFull, applyPatch, deviceIcon } from './connect-sync.js';
import { ICONS, HOME as HOME_KEY, iconKey, iconDevices, pickedIcon } from './device-icons.js';
import { inspireNeighbours } from './soundart-near.js';
import { freeplay } from './freeplay.js';
import { runPlan, pickBy, packLibrary, addEvent, shareOf, takeShared, fitted } from './upnext.js';
import { endWith, touched, seekKind, takeBack, logged, trustOf, hitRate, openingOf, PASSED, REMOVED, LEARNED, LOG_DAYS, LOG_KEPT } from './signals.js';
import { session, searchRun, SESSION_GAP } from './mood.js';
import { smartShuffle, hitAfter, hitKey, hitOf, mergeMemory, settleMemory } from './shuffle.js';
import { pathOf, PATH } from './goosebumps.js';
import { startPacks, appContract, PACKED, mutedFromPack, rowFromPack } from './packs.js';
import { createJoin } from './join.js';
import { createBring, canBring } from './bring.js';
import { createSlots, songFor, nextFor, coverText } from './slots.js';
import { actionOf, places, inOrder, HOME, BUTTONS } from './arrange.js';
import { LANG, langChoice, saveLang, w, words } from './words.js';
import * as SP from './song-places.js';
import { VIBES, vibesOf, clapPrompt, gemmaPrompt, clipsOf, prepare, prepareFeel, tempoGap, spreadArtists, similar, dot, mixes, mixPlan, mixesFrom, hidden, byDescription, titleCase, songKey } from './sound.js';

/* --------------------------------------------------------------- strings */

const T = { ...words('t', {
  songBy: ['t', 'a'],
  songsHere: ['n'],
  songsInList: ['n'],
  missingSummary: ['n'],
  songsCount: ['n'],
  ofHave: ['a', 'b'],
  added: ['n'],
  adding: ['n', 'of'],
  skipped: ['n'],
  unreadable: ['f', 'more'],
  imported: ['n', 's'],
  notAudio: ['f'],
  cantPlay: ['t'],
  nothingFor: ['q'],
  webTitle: ['n'],
  webDown: ['n'],
  webGot: ['t'],
  webGetFailed: ['t'],
  webAdult: ['t'],
  webNoMatch: ['t'],
  getAll: ['n'],
  gotAll: ['n', 'of'],
  linkWhat: ['src', 'kind'],
  linkNote: ['kind'],
  linkGo: ['kind'],
  linkSong: ['t'],
  linkGetting: ['n', 'of'],
  fromDownloads: ['n'],
  playlistName: ['n'],
  addedTo: ['n'],
  removedFrom: ['n'],
  addedGetting: ['n'],
  addToList: ['n'],
  getFailedIn: ['t', 'n'],
  songGone: ['t'],
  songGoneAll: ['t'],
  archivedSong: ['t'],
  unarchivedSong: ['t'],
  keepAsk: ['n'],
  songsN: ['n'],
  versionsN: ['n'],
  allVersions: ['n'],
  queuedN: ['n'],
  addedN: ['n'],
  fileGone: ['t'],
  playingOn: ['n'],
  switchFailed: ['n'],
  deviceGone: ['n'],
  deviceSilent: ['n'],
  mixSub: ['a', 'b'],
  radioOf: ['t'],
  nextFrom: ['n'],
  listening: ['a', 'b'],
  uiSize: ['n'],
  soundSearch: ['q'],
  minutes: ['m'],
  hours: ['h', 'm'],
  deleted: ['n'],
  moreBy: ['n'],
  hitSaved: ['a', 'b'],
  hitSavedOne: ['b'],
}), base: words('base', { none: ['q'], noneLib: ['q'] }), uiSize: (n) => w(n === 100 ? 't.uiSize__full' : 't.uiSize', { n }) };
document.documentElement.lang = LANG;
// Labels in index.html name their strings/ key in data-i18n-label.
for (const el of document.querySelectorAll('[data-i18n-label]')) el.setAttribute('aria-label', w(el.dataset.i18nLabel));

/* ------------------------------------------------------------- utilities */

const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
/** Puts fresh markup into a part of the page that is already showing, changing only
 * what differs: what stays keeps its loaded artwork, its scroll and its running
 * animations, so a background refresh (sync, listening) never blinks or replays. */
function patch(el, html) {
  const t = document.createElement('template');
  t.innerHTML = html;
  morph(el, t.content);
}
const keyOf = (n) => (n.nodeType === 1 ? n.getAttribute('data-id') ?? n.getAttribute('data-key') : null);
/* A row on its way out (change.js leaves it a moment to fade, .swap-ghost) is no part of the page: it
   is never taken for a row that stays, and it goes when its fade ends, not here. */
const isGhost = (n) => n?.nodeType === 1 && n.classList.contains('swap-ghost');
const pastGhosts = (n) => { while (isGhost(n)) n = n.nextSibling; return n; };
function morph(to, from) {
  const keyed = new Map();
  for (const c of to.children) { const k = isGhost(c) ? null : keyOf(c); if (k != null) keyed.has(k) ? keyed.get(k).push(c) : keyed.set(k, [c]); }
  let cur = pastGhosts(to.firstChild);
  for (let n of [...from.childNodes]) {
    const k = keyOf(n);
    let o = k != null ? keyed.get(k)?.shift() : cur && keyOf(cur) == null ? cur : null;
    if (o && (o.nodeType !== n.nodeType || o.nodeName !== n.nodeName)) o = null;
    // A row of a long list stands in for itself (ROWKEEP): the same as on screen, it only moves and
    // takes its new place number; otherwise it is read now and compared like any other.
    const job = n.nodeType === 1 && n.hasAttribute('data-keep') ? ROWKEEP.jobs[n.getAttribute('data-keep')] : null;
    if (job) {
      if (o && o._sig === job.sig) {
        if (o === cur) cur = pastGhosts(cur.nextSibling); else to.insertBefore(o, cur);
        keepAt(o, job);
        continue;
      }
      n = rowNode(job);
    }
    if (!o) { to.insertBefore(n, cur); continue; }
    if (o === cur) cur = pastGhosts(cur.nextSibling); else to.insertBefore(o, cur);
    if (job) o._sig = job.sig;
    if (o.nodeType !== 1) { if (o.nodeValue !== n.nodeValue) o.nodeValue = n.nodeValue; continue; }
    if (o.tagName === 'INPUT') {
      if (o.type === 'checkbox' || o.type === 'radio') o.checked = n.hasAttribute('checked');
      else if (o !== document.activeElement) o.value = n.getAttribute('value') ?? '';
    }
    if (o.isEqualNode(n) || keepLine(o, n)) continue;
    const art = o.getAttribute('data-art');
    for (const { name } of [...o.attributes]) if (!n.hasAttribute(name) && !['data-shelf-moving', 'data-hover'].includes(name) && !(name === 'style' && o.matches('.tile,.quick,.top-card'))) o.removeAttribute(name);
    for (const { name, value } of n.attributes) {
      // Asked back for the picture it shows: a swap still on its way is called off.
      if (o.getAttribute(name) === value) { if (name === 'src') o._next = null; continue; }
      if (name === 'src' && o.tagName === 'IMG' && o.complete && o.naturalWidth) { swapReady(o, value); continue; }
      o.setAttribute(name, value);
    }
    // A part the page mounts itself (the Packs page) keeps what it holds.
    if (!o.hasAttribute('data-mount')) morph(o, n);
    // A cover kept in place but asking for another drawing (a mix with new songs) asks for it now.
    if (o.hasAttribute('data-art') && o.getAttribute('data-art') !== art) artMoved(o);
    if (o.tagName === 'SELECT') { const pick = n.querySelector('option[selected]'); if (pick) o.value = pick.value; }
  }
  while (cur) { const next = pastGhosts(cur.nextSibling); cur.remove(); cur = next; }
}
/* Long lists change cheaply (December 2026: one song unliked on a page of 3,000 redrew every row,
   110 to 250 ms). A page drawn again (render, not a new page) hands patch() a stand-in for every row
   of a long list: a row whose markup is what was drawn last time (its signature, without its place
   number) keeps its element as it is, so only rows that changed are read and compared. Rows keep
   their keys, so order, gliding (change.js glideOut), drag and keys work on the same elements. */
const ROWKEEP = { on: false, rec: false, jobs: [], lists: [], t: document.createElement('template') };
/** A row's markup without its place in the list. */
const rowSig = (html) => html.replace(/ data-idx="\d+"/, '').replace(/<span class="num">[^<]*<\/span>/, '<span class="num"></span>');
function rowNode(job) {
  ROWKEEP.t.innerHTML = job.html;
  const el = ROWKEEP.t.content.firstElementChild;
  el._sig = job.sig;
  return el;
}
/** A kept row at its new place: its index and number. */
function keepAt(o, job) {
  if (job.idx != null && o.getAttribute('data-idx') !== job.idx) o.setAttribute('data-idx', job.idx);
  const num = o.firstElementChild?.firstElementChild;
  if (num?.classList.contains('num') && num.textContent !== job.num) num.textContent = job.num;
}
/** Rows drawn whole (a new page, or added later by fillRows) learn what they were drawn from. */
function rowSigs(ol, htmls, from = 0) {
  let i = 0, el = ol.firstElementChild;
  for (; el && isGhost(el); el = el.nextElementSibling);
  for (let k = 0; k < from && el; k++) do el = el.nextElementSibling; while (el && isGhost(el));
  for (; el && i < htmls.length; i++) { el._sig = rowSig(htmls[i]); do el = el.nextElementSibling; while (el && isGhost(el)); }
}
/** A picture on screen changes to another only once that one is decoded: no empty frame between
    (a playlist's cover after its first songs were reordered blinked for a frame). */
function swapReady(img, src) {
  if (img._next === src) return;
  img._next = src;
  const pre = new Image();
  pre.src = src;
  const done = () => { if (img._next === src) { img._next = null; img.src = src; } };
  pre.decode().then(done, done);
}
const esc = (s = '') => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const uid = () => (crypto.randomUUID ? crypto.randomUUID() : Date.now().toString(36) + Math.random().toString(36).slice(2));
const fmt = (s) => {
  if (!Number.isFinite(s)) return '';
  s = Math.round(s);
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), r = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${r}` : `${m}:${r}`;
};
const total = (ts) => {
  const s = ts.reduce((a, t) => a + (Number.isFinite(t.duration) ? t.duration : 0), 0);
  const h = Math.floor(s / 3600), m = Math.round((s % 3600) / 60);
  return h ? T.hours(h, m) : T.minutes(m);
};
// How much room songs take, as a file manager on Windows counts it (GB of 1024³): "9,4 GB", "640 MB". Unknown sizes count nothing.
const bytes = (ts) => {
  const b = ts.reduce((a, t) => a + (Number.isFinite(t.size) ? t.size : 0), 0);
  if (!b) return '';
  const gb = b / 1024 ** 3, mb = b / 1024 ** 2;
  const n = (v, digits) => window.StillUI.num(v, { digits, lang: LANG });
  return gb >= 1 ? `${n(gb, gb < 100 ? 1 : 0)} GB` : `${n(Math.max(1, mb), 0)} MB`;
};
/* Still packs (packs.js): made before the first paint. A pack changes the default of a few
   settings (packs.js PACKED); a setting you changed yourself is stored and keeps your value. */
let PK = null;
let SLOTS = null; // the parts a pack's module may draw (slots.js), once the page has them
let settingHeard = null; // a setting of the sound or the player changed: the diary writes it down, once it is there
let SETTINGS = null; // the Settings page (settings-page.js), once the app is up
/** What a setting is now. The ones in the contract (packs.js PACKED) are kept by the packs engine: yours
    first, then a pack's, then Still's; that is also how they reach your other devices. The rest, about
    this device and its ears, stays in this window's own storage. */
/** Settings of the sound and the player a change of which is a touch (the diary, diary.js). */
const HEARD_SETTINGS = new Set(['eq-on', 'eq-gains', 'level', 'level-to', 'mono', 'soft', 'eq-guard', 'xfade', 'xfade-style', 'xfade-amount', 'autoplay']);
const store = {
  get(k, d) {
    if (PACKED[k] && PK?.packs) return PK.packs.setting(PACKED[k]) ?? d;
    try { const v = localStorage.getItem('still-music-' + k); return v === null ? d : JSON.parse(v); } catch { return d; }
  },
  set(k, v) {
    if (HEARD_SETTINGS.has(k)) settingHeard?.(k, v);
    const key = PACKED[k], now = key && PK?.packs?.resolved?.settings?.[key];
    if (now) { if (now.from !== 'user' || now.value !== v) PK.packs.setUserSetting(key, v); return; }
    try { localStorage.setItem('still-music-' + k, JSON.stringify(v)); } catch {}
  },
  /** The value you or a pack chose, null while it is Still's own. */
  chosen(k) { const r = PK?.packs?.resolved?.settings?.[PACKED[k] || k]; return r && r.from !== window.StillUI?.packs?.STILL_ID ? r.value : null; },
};
// Until Settings were opened once on this device the gear stays in sight (settings-found.js, app.css
// .gear-keep). Read before this start keeps anything, so a fresh profile is told from a used one.
if (!settingsSeen()) document.getElementById('app').classList.add('gear-keep');
/* Even out loudness, where songs are levelled to (December 2026: "it makes the songs quieter,
   it breaks everything"): the typical song plays as loud as with it off, louder
   songs come down and quieter ones come up. Up is capped by the song's peak plus the headroom
   the volume slider leaves (it turns the song down before the chain); a song whose peak is not
   measured yet is taken to peak the library's 95th percentile crest above its loudness. On a
   1677 songs at 44 % volume: 33 stay more than 1 dB short (fixed -14: 296, and 3 dB quieter). */
const LVL = { mid: null, crest: CREST, head: 0 };
function levelRef() {
  const louds = [], crests = [];
  for (const t of S.every || []) {
    if (t.loud == null || t.loudFailed || t.web) continue;
    louds.push(t.loud);
    if (Number.isFinite(t.peakDb)) crests.push(t.peakDb - t.loud);
  }
  const at = (a, p) => a.sort((x, y) => x - y)[Math.floor(p * (a.length - 1))];
  LVL.mid = louds.length >= 20 ? at(louds, .5) : null;
  LVL.crest = crests.length >= 20 ? at(crests, .95) : CREST;
}
/** Where songs are levelled to: the library's middle, moved by Quiet, Normal or Loud. */
function levelTarget() { return (LVL.mid ?? TARGET) + (LEVELS[store.get('level-to', 'normal')] ?? 0); }
/** Tells the chain the target, the crest and the slider's headroom (any of them may have changed). */
function syncLevel() {
  const v = store.get('volume', .8);
  LVL.head = v > 0 ? Math.min(40, -20 * Math.log10(v)) : 0;
  try {
    chain.set('target', levelTarget(), .5);
    chain.set('crest', LVL.crest, .5);
    chain.set('head', LVL.head, .5);
  } catch { /* the chain is not made yet: it starts from levelTarget() */ }
}
// Emptying the field goes back to Home with its pill still focused (December 2026);
// back in history when search was opened from Home, so no extra step is left behind.
// Opened empty (`empty`, see searchOpened), it goes back to the empty page: what you looked for last.
const SEARCH = { fromHome: false, focusHome: false, empty: false, room: 0, kind: null };
/** Search was opened, whichever way (render): empty, or come back to since (its place in history remembers). */
const searchOpened = (arg) => { SEARCH.empty = !arg || !!history.state?.empty; };
/** The page an address belongs to: every letter typed in search is a new address, not a new page. */
const pageOf = (r) => (r || '').replace(/^#\/search(\/.*)?$/, '#/search/');
const DESK = window.stillDesktop || null;
/** This computer's sync service (still-ecosystem plans/HOME-SYNC.md), one host for Devices and Packs. */
const SYNC_HOST = DESK?.sync ? { call: (name, args) => DESK.sync(name, args) } : null;
/** The page and preload.js are read again on a reload, the main process only on a
    restart: a newer page can ask an older main process for something it does not
    answer yet. Such a call falls back or stays quiet, it never breaks the window. */
const deskMissing = (err) => /No handler registered/i.test(String(err?.message || err));
// The device pixel ratio as a CSS number, so tiny things (the playing bars)
// snap to whole device pixels; it changes between monitors (150 %, 130 %).
(function watchDpr() {
  document.documentElement.style.setProperty('--dpr', devicePixelRatio);
  matchMedia(`(resolution: ${devicePixelRatio}dppx)`).addEventListener('change', watchDpr, { once: true });
})();
if (DESK) document.documentElement.classList.add('desk');
centreControls(DESK);
/** Nothing of this app was ever kept in this browser or profile: its first start, so nothing is new yet (updates-ui.js). */
// The packs this app uses, from the folder every Still app shares (or this browser): their look is
// on the page before anything paints, the layout and settings are read from here on.
PK = await startPacks({ DESK, lang: LANG, form: matchMedia('(max-width: 760px)').matches ? 'phone' : 'desktop',
  // A narrow window has the phone's layout and still a mouse and keys.
  input: DESK || !matchMedia('(pointer: coarse)').matches ? 'desktop' : null });
// The engine, for the kit's slot check (scripts/still/slot-check.mjs) and the developer tools.
window.stillPacks = PK.packs;
/** Where a pack gives the muted colour, the quietest text takes it too (app.css [data-pack-muted]), and where it
    gives the fill of what is open, the row that plays takes that ([data-pack-row]). */
function paintQuiet() {
  const look = PK?.packs?.look?.(), on = document.documentElement.dataset;
  for (const [key, cx] of [['packMuted', mutedFromPack(look)], ['packRow', rowFromPack(look)]]) {
    if (cx.length) on[key] = cx.join(' ');
    else delete on[key];
  }
}
paintQuiet();
/* Settings, Cover light: where the cover's colours are used, kept on this device.
   Player: off (plain), glow (the cover's light over the full view) or deep (the light
   stays round the cover and falls into black; the light theme keeps glow). Pages: the
   glow behind playlist, album and artist headers, or off. Both off is Minimal. */
const playerLight = () => store.get('np-light', 'glow');
const pageLight = () => store.get('page-light', 'glow');
function paintLight() {
  const r = document.documentElement.classList, pl = playerLight();
  r.toggle('np-plain', pl === 'off');
  r.toggle('np-deep', pl === 'deep');
  r.toggle('page-plain', pageLight() === 'off');
}
paintLight();
// On the computer, home calls go through the main process (desktop/main.js).
const home = createHome({ NATIVE: DESK, store });
/** Plays from this device: a file here, a song added on this device, or a stored copy. */
const isHere = SP.isHere;
/** The top bar's state (see BAR below search): its leave timer, and whether the pointer is on it. */
const BAR = { timer: 0, over: false, items: [] };
const MARK = '<svg class="mark" viewBox="0 0 30 22" aria-hidden="true"><rect x="0" y="7" width="4" height="8" rx="2"/><rect x="6.5" y="3" width="4" height="16" rx="2"/><rect x="13" y="0" width="4" height="22" rx="2"/><rect x="19.5" y="3" width="4" height="16" rx="2"/><rect x="26" y="7" width="4" height="8" rx="2"/></svg>';
const icon = (id) => `<svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><use href="#i-${id}"/></svg>`;
/** Play and pause as one glyph: two halves of the triangle that morph into the two bars. */
const PP = '<svg class="ic pp" viewBox="0 0 24 24" aria-hidden="true"><path class="pp-a"/><path class="pp-b"/></svg>';
const attr = (o) => esc(JSON.stringify(o));
const phone = () => matchMedia('(max-width: 760px)').matches;
// Settings, Updates and What's new (updates-ui.js, desktop/updates.js): the last group, as in every Still app.
const UPD = createUpdatesUI({ desk: DESK, lang: LANG, phone, store, toast: (...a) => toast(...a), onChange: () => SETTINGS?.paint() });
/** A portrait window (a monitor turned upright): clearly taller than wide, height over
    1.15 times the width, never the phone's layout. Only the window's shape decides, and
    no layout changes the window, so the switch can not flip back and forth at the line. */
const TALL = 1.15;
const isTall = () => !phone() && innerHeight > innerWidth * TALL;
/** Portrait keeps its own choices (library width, which panel is open) apart from landscape. */
const panelKey = () => (isTall() ? 'panel-tall' : 'panel');

let toastTimer;
let GLOW_WAS = 0; // the old page's scroll when a new page came in (glowGhost)
/** `cover`: a cover's markup shown at the left; `bold`: the part of msg that names it, shown brighter. */
/* Still's toast. It rises on a spring with a hint of scale; a cover drops in, with a
   small badge popping on its corner when one is given; a toast that follows one still
   showing changes in place instead of stacking (as on the phone, December 2026), and the
   pointer resting on it holds it. sub: a second, muted line under the bold name. */
/** `open`: the toast itself opens what it is about (a playlist), its button stays its own (Undo).
    `error`: it says something went wrong: Still's own look under every pack, its sound, a refusal in the hand, and
    a screen reader says it at once; the same failure again only keeps it there. As the kit's toast it waits while
    the pointer or the focus is on it, gives the focus back, and Ctrl+Z is its Undo. */
let toastNow = null; // the toast on screen: { failed, undo, gone }
const failed = (msg, action) => toast(msg, action, { error: true });
function toast(msg, action, { cover = '', bold = '', badge = '', sub = '', open = null, openLabel = '', error = false, gone = null } = {}) {
  if (!msg) return;
  const el = $('#toast'), was = el.classList.contains('on'), again = error && was && toastNow?.failed === msg;
  toastNow?.gone?.(); // the one before it is over
  if (!again) window.StillUI?.sounds.play(error ? 'error' : 'toast');
  if (error && !again) haptic('reject', null);
  let text = esc(msg);
  const name = bold && esc(bold), at = name ? text.indexOf(name) : -1;
  if (at >= 0) text = `${text.slice(0, at)}<b>${name}</b>${text.slice(at + name.length)}`;
  toastBack(el);
  el.classList.toggle('with-cover', !!cover);
  for (const c of ['st-trusted', 'st-trusted-sheet']) el.classList.toggle(c, error);
  el.setAttribute('aria-live', error ? 'assertive' : 'polite');
  const cov = cover ? `<span class="toast-cov">${cover}${badge ? `<span class="toast-badge">${icon(badge)}</span>` : ''}</span>` : '';
  const words = sub ? `<span class="toast-msg two"><b>${name}</b><span>${esc(sub)}</span></span>` : `<span class="toast-msg">${text}</span>`;
  const body = open ? `<button class="toast-body" type="button" title="${esc(openLabel)}">${cov}${words}</button>` : `${cov}${words}`;
  if (!again || action) el.innerHTML = `${body}${action ? `<button class="toast-act">${esc(action.label)}</button>` : ''}`;
  const close = (acted) => { clearTimeout(toastTimer); toastBack(el); el.classList.remove('on'); toastNow = null; if (acted !== true) gone?.(); };
  const act = () => { close(true); action.run(); };
  toastNow = { failed: error ? msg : null, undo: action?.label === T.undo ? act : null, gone };
  if (action) el.querySelector('.toast-act').onclick = act;
  if (open) el.querySelector('.toast-body').onclick = () => { close(); open(); };
  el.classList.remove('swap');
  if (was && !again) { void el.offsetWidth; el.classList.add('swap'); }
  el.classList.add('on');
  // Still's toast: 3200 ms, 6000 ms with an action (tokens.json durations).
  const hold = action ? 6000 : 3200;
  const arm = (ms) => { clearTimeout(toastTimer); toastTimer = setTimeout(close, ms); };
  const go = () => { if (el.classList.contains('on') && !el.matches(':hover') && !el.contains(document.activeElement)) arm(Math.min(hold, 2400)); };
  el.onpointerenter = () => clearTimeout(toastTimer);
  el.onpointerleave = () => setTimeout(go);
  el.onfocusin = (e) => { if (e.relatedTarget && !el.contains(e.relatedTarget)) toastFrom = e.relatedTarget; clearTimeout(toastTimer); };
  el.onfocusout = () => setTimeout(go);
  arm(hold);
  /** Changes its words in place, silently (a count going on). False once it is gone or another toast is there. */
  const line = el.querySelector('.toast-msg');
  return (next) => {
    if (!line.isConnected || !el.classList.contains('on')) return false;
    line.textContent = next;
    arm(hold);
    return true;
  };
}
/** The focus was on the toast: back to where it came from. */
let toastFrom = null;
function toastBack(el) {
  if (el.contains(document.activeElement)) { if (toastFrom?.isConnected) toastFrom.focus({ preventScroll: true }); else document.activeElement.blur(); }
}
document.addEventListener('keydown', (e) => {
  if (!toastNow?.undo || e.defaultPrevented || e.shiftKey || e.altKey || !(e.ctrlKey || e.metaKey) || e.key.toLowerCase() !== 'z' || e.target.closest?.('input:not([type="range"]), textarea, select, [contenteditable]')) return;
  e.preventDefault();
  toastNow.undo();
});
/** "Plays next" or "Added to the queue" with the song's cover, its name and artist, and Undo. */
function queueToast(id, line, badge, undo) {
  const t = S.byId.get(id);
  if (!t) return toast(line, { label: T.undo, run: undo });
  toast(t.title, { label: T.undo, run: undo }, { cover: cover(t, 'xs'), bold: t.title, badge, sub: [line, t.artist].filter(Boolean).join(' · ') });
}

/* -------------------------------------------------------------- database */

const db = await new Promise((res, rej) => {
  const req = indexedDB.open('still-music', 2);
  req.onupgradeneeded = (e) => {
    if (e.oldVersion < 1) {
      req.result.createObjectStore('tracks', { keyPath: 'id' });
      req.result.createObjectStore('playlists', { keyPath: 'id' });
    }
    if (e.oldVersion < 2) {
      // Artist and album pages from the home, kept so they open at once next time.
      req.result.createObjectStore('catalog', { keyPath: 'key' });
      // Sound-drawn covers, kept so they never have to be drawn twice.
      req.result.createObjectStore('art', { keyPath: 'key' });
    }
  };
  req.onsuccess = () => res(req.result);
  req.onerror = () => rej(req.error);
});
const all = (name) => new Promise((res, rej) => {
  const r = db.transaction(name).objectStore(name).getAll();
  r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error);
});
/** A write's end. No room left can show only when it is finished, and then the database says `abort`, never `error`. */
const settle = (tx, res, rej) => {
  tx.oncomplete = res;
  tx.onerror = tx.onabort = () => rej(tx.error || new Error('the database stopped the save'));
};
const putAll = (name, items) => new Promise((res, rej) => {
  const tx = db.transaction(name, 'readwrite');
  items.forEach((i) => tx.objectStore(name).put(i));
  settle(tx, res, rej);
});
// Rows show songs' own pictures from small copies (thumbs.js), made when the page has time.
const THUMBS = createThumbs({ px: 128, idle: (fn) => (window.requestIdleCallback ? requestIdleCallback(fn, { timeout: 3000 }) : setTimeout(fn, 200)) });
const [CAT_SAVED, ART_SAVED] = await Promise.all([all('catalog').catch(() => []), all('art').catch(() => []), THUMBS.ready()]);
const AHEAD = { timer: 0, asked: 0 }; // artists asked ahead, see askAhead
const remove = (name, id) => new Promise((res, rej) => {
  const tx = db.transaction(name, 'readwrite');
  tx.objectStore(name).delete(id);
  settle(tx, res, rej);
});

/* ----------------------------------------------------------------- state */

const S = {
  tracks: [], byId: new Map(), playlists: [], index: buildIndex([]), downloads: [],
  likes: store.get('likes', []), history: store.get('history', []), archived: new Set(store.get('archived', [])), every: [],
  queue: [], qi: -1, ctx: null, order: null, shuffle: false, repeat: false, autoFrom: Infinity, joined: new Set(),
  autoplay: store.get('autoplay', true), panel: storedPanel(), filter: null,
  sound: { words: null, mixes: [] },
};
// Still Connect (see the section below): this device's lasting id, and the
// listening session as the home last told it.
// A copy of the profile (a test copy, a backup put back somewhere else) is another device: an id of its own.
const PROFILE = DESK?.profile || '';
if (PROFILE && store.get('device-profile', PROFILE) !== PROFILE) store.set('device-id', '');
if (PROFILE) store.set('device-profile', PROFILE);
if (!store.get('device-id')) store.set('device-id', `d${uid().replace(/-/g, '').slice(0, 20)}`);
const ME = store.get('device-id');
// This start of the app: copies of one device that are open at once are kept apart by it (connect.mjs).
const RUN = uid().replace(/-/g, '').slice(0, 12);
const C = { session: null, devices: [], skew: 0, rtt: 0, skewAt: 0, live: null, name: '', sent: null, sig: '', sentAt: 0, raf: 0, ready: false, retry: 0, out: Promise.resolve() };
const coverUrls = new Map();

// Songs from a music source (a plugin at home) that are only being listened to,
// not kept: id "<source prefix>:<its id at the source>", e.g. "bc:123".
const PREVIEWS = new Map();
/** A queue id of a song only being listened to. Library ids never have a colon. */
const isFoundId = (id) => /^[a-z][a-z0-9]{1,7}:/.test(id || '');
/** Songs that just came into the library (a download, a sync, an undo): id -> when.
    Their rows and tiles write themselves in once (see .arrive in app.css). */
const ARRIVED = new Map();
const isNew = (id) => Date.now() - (ARRIVED.get(id) || 0) < 6000;
async function load() {
  const had = S.byId;
  // S.every is every kept song (sync, mirror, measuring); S.tracks is what the
  // library shows: every song but the archived ones.
  S.every = (await all('tracks')).sort((a, b) => b.added - a.added);
  levelRef();
  syncLevel();
  S.tracks = S.every.filter((t) => !S.archived.has(t.id));
  S.byId = new Map(S.every.map((t) => [t.id, t]));
  for (const t of PREVIEWS.values()) S.byId.set(t.id, t);
  clearTimeout(THUMBS.timer);
  THUMBS.timer = setTimeout(() => THUMBS.keepOnly(new Set(S.every.map((t) => t.id))), 10000);
  S.playlists = (await all('playlists')).sort((a, b) => a.created - b.created);
  S.index = buildIndex(S.every);
  // A big first sync is not an arrival; a few new songs are.
  if (had.size) {
    const now = Date.now();
    for (const [id, at] of ARRIVED) if (now - at > 6000) ARRIVED.delete(id);
    const fresh = S.every.filter((t) => !had.has(t.id));
    if (fresh.length && fresh.length <= 30) {
      for (const t of fresh) ARRIVED.set(t.id, now);
      // Once written in, they are plain rows again.
      setTimeout(() => $$('.arrive').forEach((e) => { if (!isNew(e.dataset.id || e.dataset.arrive)) e.classList.remove('arrive'); }), 6100);
    }
  }
  // Fresh objects from the database: what is derived from the vectors comes back
  // from the last time (the same songs give the same numbers); new songs are worked
  // out on the mix worker a moment later.
  if ((S.sound.words || PREP.sig) && !reusePrep(S.every)) soundSoon();
  setTimeout(drawnPass, 0);
  rec.refresh();
}

/** Playlist items resolved against the library: { item, track|null }. */
/** A list's song and a library song are one recording only at about the same length (12 s, as
    match.js allows): a source's 11 s cut of a 2:15 song leaves the list's song missing (December 2026). */
const sameLength = (item, t) => !item.seconds || !t?.duration || Math.abs(item.seconds - t.duration) <= 12;
const whenSame = (item, t) => (t && sameLength(item, t) ? t : null);
// The name is looked up only for a row whose own song is not there: this runs over every list on every draw.
const resolve = (pl) => pl.items.map((item) => ({ item, track: whenSame(item, item.trackId && S.byId.get(item.trackId)) || whenSame(item, findMatch(item, S.index)) }));
const likedTracks = () => S.likes.map((id) => S.byId.get(id)).filter(Boolean);
/* Whether a song is liked, from a set made once per task (and again when the likes change): a list of
   3,000 rows asked the whole list of likes for each of its hearts (December 2026). */
const LIKED = { of: null, n: -1, set: null };
const likesChanged = () => { LIKED.set = null; };
function isLiked(id) {
  if (!LIKED.set || LIKED.of !== S.likes || LIKED.n !== S.likes.length) {
    Object.assign(LIKED, { of: S.likes, n: S.likes.length, set: new Set(S.likes) });
    queueMicrotask(likesChanged);
  }
  return LIKED.set.has(id);
}

function missingAll() {
  const seen = new Map();
  for (const pl of S.playlists) {
    for (const { item, track } of resolve(pl)) {
      if (track) continue;
      const k = matchKey(item.title, item.artist);
      if (!seen.has(k)) seen.set(k, { item, lists: [] });
      const e = seen.get(k);
      if (!e.lists.includes(pl.name)) e.lists.push(pl.name);
    }
  }
  return [...seen.values()];
}

/* ---------------------------------------------------------------- covers */

function coverUrl(t, px) {
  if (t?.web) return t.art || null;
  if (!t?.cover) {
    if (!t?.remote || !t.hasCover) return null;
    return home.connected ? home.coverUrl(t.id, px) : null;
  }
  if (px === 128) { const thumb = THUMBS.url(t); if (thumb) return thumb; }
  if (!coverUrls.has(t.id)) coverUrls.set(t.id, URL.createObjectURL(t.cover));
  return coverUrls.get(t.id);
}
// Row initials already carry their cap-height box, so alignment never walks their DOM.
const letter = (s) => `<span class="st-ink-label">${esc((s || '?').trim().charAt(0).toUpperCase() || '?')}</span>`;
// No artwork: the song's own loudness over time, drawn as Still's bars.
function wave(peaks, bars) {
  const step = peaks.length / bars;
  const vals = Array.from({ length: bars }, (_, i) => peaks[Math.floor(i * step)]);
  const pad = bars > 10 ? 14 : 16;
  const w = (100 - pad * 2) / bars;
  return `<svg class="wave" viewBox="0 0 100 100" aria-hidden="true">${vals.map((v, i) => {
    const h = Math.max(w * .9, v * (bars > 10 ? 52 : 60));
    return `<rect x="${(pad + i * w + w * .2).toFixed(2)}" y="${(50 - h / 2).toFixed(2)}" width="${(w * .6).toFixed(2)}" height="${h.toFixed(2)}" rx="${(w * .3).toFixed(2)}"/>`;
  }).join('')}</svg>`;
}
const small = (cls) => /\b(xs|sm|ms|q|hd)\b/.test(cls);

/* One master per song, shared by indexing, the player, rows and home.
   Only changing collections are subject to the drawing cache limit. */
const ART_KEEP = 1500;
const ART_V = 4;
const ART = { urls: new Map(), last: new Map(), at: new Map(), waiting: new Map(), queue: [],
  index: null, worker: null, busy: false, seen: new WeakSet(), io: null, masters: new Map(), homeAt: new Map() };
// A song has one drawing at one size in a chosen look (lookKey), so it counts with its master here.
const artBase = (key) => key.replace(/^look:\w+:(?!group:|mix:)(.*)@\d+$/, '$1').replace(/^look:\w+:/, '').replace(/\|[^@]*/, '');
for (const e of savedCovers(ART_SAVED, ART_V)) {
  if (isMaster(e.key)) ART.masters.set(e.key, e.blob);
  if (e.homeAt) ART.homeAt.set(e.key, e.homeAt);
  const url = URL.createObjectURL(e.blob);
  ART.urls.set(e.key, url);
  if (!isMaster(e.key)) ART.at.set(e.key, e.at || 0);
  if ((ART.at.get(ART.last.get(artBase(e.key))?.key) ?? -1) <= (e.at || 0)) ART.last.set(artBase(e.key), { key: e.key, url });
}
function keepArt(key, blob, homeAt) {
  if (homeAt) ART.homeAt.set(key, homeAt);
  const at = Date.now();
  if (isMaster(key)) ART.masters.set(key, blob);
  else ART.at.set(key, at);
  putAll('art', [{ key, blob, at, v: ART_V, homeAt }]).catch(() => {});
  if (ART.at.size > ART_KEEP * 1.2) {
    const old = [...ART.at].sort((a, b) => a[1] - b[1]).slice(0, ART.at.size - ART_KEEP);
    for (const [k] of old) { ART.at.delete(k); remove('art', k).catch(() => {}); }
  }
}
/* What a cover is drawn from: only what the song carries itself, the same on
   every device through home (its two sound vectors, loudness, peaks), so a
   song looks the same everywhere and always. The worker reads it against
   fixed numbers (songFeatures in soundart.js), never against this library. */
const songArt = (t) => ({ id: t.id, clap: t.clap || null, eg: t.eg || null, loud: t.loud ?? null, peaks: t.peaks || null, bpm: t.bpm ?? null, feel: feelArt(t.feel) });
// The song's measured feel (tempo, beat, punch, brightness: chain.js feelOf) travels with it through home.
const feelArt = (f) => (f?.bpm ? { bpm: f.bpm, pulse: f.pulse, punch: f.punch, bright: f.bright } : null);
const soundFeatures = (t) => ({ song: { ...songArt(t), ...inspireOf(t) } });
/* Colour from similar songs: a song without artwork takes its palette from
   the real covers of the three songs that sound most like it (art/inspire.js
   finds their dominant colours in the worker). The neighbours come only from
   what every device has the same through home: songs at home with artwork,
   added before this one, by their own sound (inspireNeighbours in soundart.js),
   read as home's 128 px copies. So the phone finds the same colours (it draws
   with soundart.js too). Worked out once, then kept with the song
   ('art-inspire-2', a few numbers a song). Only pixels are read, never names.
   'art-inspire' (before December 2026) came from this computer's own library
   and its own copies of the covers: the phone could never find the same. */
try { localStorage.removeItem('still-music-art-inspire'); } catch {}
const INSPIRE = { saved: store.get('art-inspire-2', {}), covered: null, n: -1, timer: 0 };
function inspireOf(t) {
  const kept = INSPIRE.saved[t.id];
  if (kept) return { inspire: kept };
  if (!t.clap || !home.connected) return {};
  if (INSPIRE.n !== S.every.length) { INSPIRE.covered = S.every.filter((x) => x.home && x.hasCover && !x.web && !x.preview); INSPIRE.n = S.every.length; }
  const near = inspireNeighbours(t, INSPIRE.covered, 3);
  if (!near.length) return {};
  return { inspireFrom: near.map((n) => ({ url: home.coverUrl(n.id, 128), sim: n.sim })) };
}
function keepInspire(id, colours) {
  if (!id || !colours || INSPIRE.saved[id]) return;
  INSPIRE.saved[id] = colours;
  clearTimeout(INSPIRE.timer);
  INSPIRE.timer = setTimeout(() => store.set('art-inspire-2', INSPIRE.saved), 1500);
}
/* Raw CLAP vectors all lean the same way; minus the library's mean they
   spread out, and so do the pictures. prepare() does this when a song has
   both vectors; this covers songs with only the sound one. */
const CLAP_MEAN = { n: -1, m: null };
function centred(v) {
  if (!v) return null;
  const heard = S.every.filter((t) => t.clap?.length === v.length);
  if (heard.length < 8) return v;
  if (CLAP_MEAN.n !== heard.length) {
    const m = new Float32Array(v.length);
    for (const t of heard) for (let i = 0; i < m.length; i++) m[i] += t.clap[i] / heard.length;
    CLAP_MEAN.n = heard.length;
    CLAP_MEAN.m = m;
  }
  return Array.from(v, (x, i) => x - CLAP_MEAN.m[i]);
}
/** Many songs as one sound (a mix): their joined vector and shared words (blendFeatures in soundart.js). */
const blendFeatures = (seed, tracks, title) => ({ blend: { seed, title, songs: tracks.filter((t) => t.clap || t.loud != null).slice(0, 400).map(songArt) } });
/* How covers are drawn when a pack or the person chose it (contracts/settings.json covers.style and
   covers.colors): one kind of drawing (art/styles.js), the pack's own colours, or both. Such a
   drawing is this device's alone: it has a key of its own and never becomes the song's master, so
   home and the other devices keep the picture the song was given, and "as the song sounds" brings
   it back at once. tags: every look used in this session, so a drawing asked for just before
   another look was chosen is still drawn as it was asked. */
const LOOKART = { tag: '', looks: new Map() };
const hexOf = (c) => { const v = window.StillUI?.packs?.parseColor?.(c); return v ? '#' + v.slice(0, 3).map((x) => Math.round(x).toString(16).padStart(2, '0')).join('') : null; };
/** The colours of the pack in use for the drawing (art/palette.js themePalette), the same in OLED, dark and light. */
function packColours(look = PK?.packs?.resolved?.look) {
  const at = (cx, k) => hexOf(look?.colors?.[cx]?.[k]?.value);
  return { ground: at('dark', 'still-canvas'), text: at('dark', 'still-text'), accent: at('dark', 'still-accent'), second: at('light', 'still-accent'), paper: at('light', 'still-canvas'), ink: at('light', 'still-text') };
}
const tagOf = (look) => hashOf(JSON.stringify(look)).toString(36);
const hashOf = (s) => { let h = 2166136261; for (let i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 16777619); return h >>> 0; };
/** Reads which look the covers are drawn in; true when it is another one than before. */
function takeArtLook() {
  const style = store.get('art-style', 'every'), own = store.get('art-colors', 'song') === 'pack';
  const look = { ...(style !== 'every' ? { style } : {}), ...(own ? { colours: packColours() } : {}) };
  const tag = Object.keys(look).length ? tagOf(look) : '';
  if (tag === LOOKART.tag) return false;
  LOOKART.tag = tag;
  if (tag) LOOKART.looks.set(tag, look);
  // What was asked for in another look and is not drawn yet would only be in the way.
  ART.queue = ART.queue.filter((k) => SHARP.done.has(k) || (tag ? k.startsWith(`look:${tag}:`) : !k.startsWith('look:')));
  return true;
}
/** n covers of this library as they would look, for the Packs page: { style, colors: 'song' | 'pack', look (the
    engine's resolved one) }. Their songs are ones without a picture; an empty library shows made up ones. */
function artSamples({ style = 'every', colors = 'song', look: worn } = {}, n = 4, px = 192) {
  const look = { ...(style !== 'every' ? { style } : {}), ...(colors === 'pack' ? { colours: packColours(worn) } : {}) };
  const tag = tagOf(look), songs = S.every.filter((t) => t.clap && !t.cover && !t.hasCover && !t.web && !t.preview).slice(0, n);
  LOOKART.looks.set(tag, look);
  return Promise.all(Array.from({ length: n }, (_, i) => {
    const t = songs[i], base = `look:${tag}:sample:${t?.id ?? i}`, key = `${base}@${px}`;
    const had = SHARP.best.get(base);
    if (had) return had.url;
    if (!SHARP.wait.has(key)) SHARP.wait.set(key, new Promise((done) => {
      SHARP.done.set(key, done);
      ART.waiting.set(key, () => (t ? soundFeatures(t) : { song: { id: `still-${i * 7}` } }));
      ART.queue.unshift(key);
      pumpArt();
    }));
    return SHARP.wait.get(key);
  }));
}
const lookKey = (key) => (LOOKART.tag ? `look:${LOOKART.tag}:${key}` : key);
const plainKey = t => t.web || t.preview ? 'preview:' + t.id + '|s' : masterKey(t.id);
const artKey = t => (LOOKART.tag ? lookKey((t.web || t.preview ? 'preview:' : '') + t.id + '|s@640') : plainKey(t));
const DRAWN = { ok: false, failed: new Set(), busy: false, again: false };
function drawnUrl(t, px) {
  if (!t?.drawn || t.web || LOOKART.tag) return null;
  if (t.drawn.at && ART.homeAt.get(artKey(t)) === t.drawn.at) return ART.urls.get(artKey(t));
  if (!home.connected || DRAWN.failed.has(t.id)) return null;
  return home.drawnUrl(t.id, px, t.drawn.at);
}
// Save one full copy for offline use when the first thumbnail is actually seen.
// One download at a time, never an eager download of the entire library.
const homeCovers = new Set();
let savingCover = false;
async function saveHomeCovers() {
  if (savingCover) return;
  savingCover = true;
  try {
    for (const id of homeCovers) {
      try {
        const t = S.byId.get(id);
        if (!t?.drawn || !home.connected || t.hasCover || t.cover) continue;
        const key = plainKey(t), at = t.drawn.at;
        if (!at || ART.homeAt.get(key) === at) continue;
        const response = await fetch(home.drawnUrl(id, 0, at));
        if (!response.ok) continue;
        const blob = await response.blob();
        if (!blob.size || !blob.type.startsWith('image/') || S.byId.get(id)?.drawn?.at !== at) continue;
        const url = URL.createObjectURL(blob);
        ART.urls.set(key, url);
        ART.last.set(artBase(key), { key, url });
        keepArt(key, blob, at);
      } catch { /* Retry on the next visit when the home is reachable. */ }
      finally { homeCovers.delete(id); }
    }
  } finally { savingCover = false; }
}
document.addEventListener('load', e => {
  const img = e.target;
  if (!img?.dataset?.drawn || img.src.startsWith('blob:')) return;
  homeCovers.add(img.dataset.drawn);
  saveHomeCovers();
}, true);
// Home's picture not there (home away): this device's own drawing stands in, never a broken image.
document.addEventListener('error', (e) => {
  const img = e.target, id = img?.dataset?.drawn;
  if (img?.tagName !== 'IMG' || !id) return;
  DRAWN.failed.add(id);
  const span = img.parentElement, t = S.byId.get(id);
  if (!t || !span?.classList.contains('cover')) return;
  const cls = [...span.classList].filter((c) => c !== 'cover' && c !== 'gen').join(' ');
  span.insertAdjacentHTML('afterend', artCover(artKey(t), () => soundFeatures(t), cls));
  span.remove();
}, true);
// A cover from home that did not come (home restarting, the tailnet away): never a broken
// image. It hides (app.css img.failed) and asks again after 2, 5, 15, 30 and 60 s.
const COVER_WAIT = [2000, 5000, 15000, 30000, 60000];
document.addEventListener('error', (e) => {
  const img = e.target;
  if (img?.tagName !== 'IMG' || img.dataset.drawn || !/\/api\/(songs|playlists)\/[^/]+\/cover/.test(img.src)) return;
  img.classList.add('failed');
  const n = +(img.dataset.tries || 0);
  if (n >= COVER_WAIT.length) return;
  img.dataset.tries = n + 1;
  setTimeout(() => { if (img.isConnected) img.src = img.src.replace(/&r=\d+$/, '') + '&r=' + (n + 1); }, COVER_WAIT[n]);
}, true);
document.addEventListener('load', (e) => { if (e.target?.classList?.contains('failed')) e.target.classList.remove('failed'); }, true);
// A visible request and a background request for the same key share one worker job.
function masterFor(t) {
  const key = plainKey(t);
  if (ART.masters.has(key)) return Promise.resolve(ART.masters.get(key));
  return new Promise(done => {
    ART.index = { key, done };
    ART.waiting.set(key, () => soundFeatures(t));
    pumpArt();
  });
}
async function drawnPass() {
  if (DRAWN.busy) { DRAWN.again = true; return; }
  DRAWN.busy = true;
  try {
    for (const { id } of S.every) {
      const t = S.byId.get(id);
      if (!t || t.cover || t.hasCover || t.web || t.preview || t.drawn) continue;
      const key = plainKey(t);
      const upload = t.home && DRAWN.ok && home.connected;
      if (ART.masters.has(key) && !upload) continue;
      // Let the audio index supply the sound first when it can.
      if (!ART.masters.has(key) && canListen() && !t.heardFailed && (!t.clap || !t.eg)) continue;
      const blob = await masterFor(t);
      if (!blob) { if (!ART.worker) break; continue; }
      if (upload && home.connected && S.byId.get(id) === t && !t.drawn) {
        try {
          const b = new Uint8Array(await blob.arrayBuffer());
          let bin = '';
          for (let i = 0; i < b.length; i += 0x8000) bin += String.fromCharCode(...b.subarray(i, i + 0x8000));
          const r = await home.call(`/api/songs/${encodeURIComponent(id)}/drawn`, { method: 'POST', body: { v: ART_V, key, image: btoa(bin) } });
          const live = S.byId.get(id);
          if (r?.drawn && live?.home && !live.drawn) {
            live.drawn = r.drawn;
            await putAll('tracks', [live]);
            if (r.kept) keepArt(key, blob, r.drawn.at);
            else render(); // another device supplied the master
          }
        } catch (err) {
          console.warn('drawn cover', err.status);
          if (!err.status) break;
        }
      }
      await new Promise(resolve => setTimeout(resolve, 400));
    }
  } finally {
    DRAWN.busy = false;
    if (DRAWN.again) { DRAWN.again = false; setTimeout(drawnPass, 400); }
  }
}
/** The cover for something without artwork: its drawing when ready, else an empty frame that fills in. */
function artCover(key, features, cls, extra = '') {
  // Only dynamic collections render separate sizes. Songs share their full drawing.
  // A page header's is 640 (December 2026: they looked soft at 320).
  const px = /\bxl\b/.test(cls) ? 960 : /\b(side|lg)\b/.test(cls) ? 640 : /\bmd\b/.test(cls) ? 480 : 0;
  if (px && !isMaster(key) && !/@\d+$/.test(key)) key += '@' + px;
  if (bigCls(cls)) SHARP.make.set(key, features);
  const url = ART.urls.get(key);
  if (url) return `<span class="cover gen ${cls}" data-art="${esc(key)}"><img src="${sharpUrl(key, url)}" alt="">${extra}</span>`;
  ART.waiting.set(key, features); // a function: worked out only if drawn
  const was = ART.last.get(artBase(key))?.url;
  return `<span class="cover gen pending ${cls}" data-art="${esc(key)}">${was ? `<img src="${was}" alt="">` : ''}${extra}</span>`;
}
/* Sharper where it shows big (December 2026: "our procedural images are very low
   resolution"). A drawing seen bigger than it was drawn (a song's 960 px drawing in the
   full view on a sharp screen, a playlist's header in the cover viewer) is drawn again at
   the size it shows at, and the sharper one takes over in place. Only for this session:
   the saved and shared drawing stays as it is, so nothing is drawn twice for good. */
const SHARP = { make: new Map(), wait: new Map(), done: new Map(), best: new Map() };
const bigCls = (cls) => /\b(xl|side|lg)\b/.test(cls);
const sharpBase = (key) => key.replace(/@\d+$/, '');
/** The sharper drawing of `key` when there is one, else `url`. */
const sharpUrl = (key, url) => SHARP.best.get(sharpBase(key))?.url || url;
/** Draws `img` (a drawn cover) again for `css` px on this screen; the new picture's url, or null
    when it is sharp enough already or cannot be drawn. */
function sharpen(img, css) {
  const span = img?.closest?.('.cover.gen');
  const want = css * (devicePixelRatio || 1);
  if (!span || !want || img.naturalWidth >= want * 0.92) return null;
  let key = span.dataset.art, make = key && SHARP.make.get(key);
  const t = !make && img.dataset.drawn && S.byId.get(img.dataset.drawn);
  if (t) { key = artKey(t); make = () => soundFeatures(t); }
  if (!make) return null;
  const base = sharpBase(key), px = Math.min(2048, Math.ceil(want / 256) * 256);
  const had = SHARP.best.get(base);
  if (had?.px >= px) return Promise.resolve(had.url);
  const k = base + '@' + px;
  if (!SHARP.wait.has(k)) {
    SHARP.wait.set(k, new Promise((done) => {
      SHARP.done.set(k, done);
      ART.waiting.set(k, make);
      ART.queue = [k, ...ART.queue.filter((x) => x !== k)];
      pumpArt();
    }));
  }
  return SHARP.wait.get(k);
}
// A big drawn cover that comes in softer than the screen shows it is drawn again.
document.addEventListener('load', (e) => {
  const img = e.target;
  if (img?.tagName !== 'IMG' || img.closest('.viewer') || !img.closest('.cover.gen.xl, .cover.gen.side, .cover.gen.lg')) return;
  const css = img.closest('.cover').getBoundingClientRect().width;
  sharpen(img, css)?.then((url) => { if (url && img.isConnected && img.src !== url) img.src = url; });
}, true);
function artWorker() {
  if (ART.worker !== null) return ART.worker;
  try {
    ART.worker = new Worker(new URL('./soundart-worker.js', import.meta.url), { type: 'module' });
    ART.worker.onmessage = ({ data }) => {
      ART.busy = false;
      if (data.inspire) keepInspire(data.id, data.inspire);
      if (ART.index?.key === data.key) {
        ART.index.done(data.blob || null);
        ART.index = null;
      }
      ART.waiting.delete(data.key);
      const sharpDone = SHARP.done.get(data.key);
      if (sharpDone) {
        SHARP.done.delete(data.key);
        const url = data.blob ? URL.createObjectURL(data.blob) : null;
        const base = sharpBase(data.key), px = +data.key.split('@').pop();
        if (url && !(SHARP.best.get(base)?.px >= px)) SHARP.best.set(base, { px, url });
        SHARP.wait.delete(data.key);
        sharpDone(url);
        pumpArt();
        return;
      }
      if (data.blob) {
        const pinned = ART.homeAt.has(data.key);
        const url = pinned ? ART.urls.get(data.key) : URL.createObjectURL(data.blob);
        ART.urls.set(data.key, url);
        ART.last.set(artBase(data.key), { key: data.key, url });
        if (!pinned) keepArt(data.key, data.blob);
        // The song that plays, drawn in a chosen look: its light and the system's player take it too.
        const on = LOOKART.tag && current();
        if (on && data.key === artKey(on)) { updateNow(); renderSide(); }
        for (const el of [...PENDING].filter((el) => el.dataset.art === data.key)) {
          el.classList.remove('pending');
          // The last drawing of this cover, if it showed one, turns into the new one in place.
          const img = el.querySelector('img');
          if (img) img.src = url;
          else el.insertAdjacentHTML('afterbegin', `<img class="drawn" src="${url}" alt="">`);
        }
      } else console.warn('sound art', data.error);
      pumpArt();
    };
    ART.worker.onerror = (e) => { console.warn('sound art worker', e.message); ART.worker = false; ART.busy = false; ART.index?.done(null); ART.index = null; };
  } catch (err) { console.warn('sound art worker', err); ART.worker = false; }
  return ART.worker;
}
function pumpArt() {
  if (ART.busy || (!ART.queue.length && !ART.index)) return;
  const w = artWorker();
  if (!w) { ART.index?.done(null); ART.index = null; return; }
  while (ART.queue.length || ART.index) {
    const key = ART.queue.shift() || ART.index.key;
    const make = ART.waiting.get(key);
    if (!make || ART.urls.has(key)) {
      if (ART.index?.key === key) { ART.index.done(ART.masters.get(key)); ART.index = null; }
      continue;
    }
    ART.busy = true;
    w.postMessage({ key, f: make(), look: LOOKART.looks.get(/^look:(\w+):/.exec(key)?.[1]), size: isMaster(key) ? 960 : Number(key.split('@')[1]) || 320 });
    return;
  }
}
/** Frames waiting for a drawing ask for it once they come near the screen. */
const PENDING = document.getElementsByClassName('pending'); // live, so no document scans
function wantArt(el) {
  const key = el.dataset.art;
  if (key && !ART.urls.has(key) && !ART.queue.includes(key)) ART.queue.push(key);
}
function watchArt(nodes) {
  ART.io ??= new IntersectionObserver((seen) => {
    for (const e of seen) {
      if (!e.isIntersecting) continue;
      ART.io.unobserve(e.target);
      wantArt(e.target);
    }
    pumpArt();
  }, { rootMargin: '300px' });
  for (const n of nodes) {
    if (!n.isConnected) continue;
    const found = n.matches('.cover.pending[data-art]') ? [n] : n.querySelectorAll('.cover.pending[data-art]');
    for (const el of found) {
      if (ART.seen.has(el)) continue;
      ART.seen.add(el);
      // Song rows skip their layout while off screen and say when they come near
      // (below), which costs nothing per scrolled frame; a thousand observed
      // covers cost several milliseconds a frame.
      if (!el.closest('.tracks > .tr')) ART.io.observe(el);
    }
  }
}
/** A frame that patch() kept in place now waits for another drawing: watched again. */
function artMoved(el) {
  ART.seen.delete(el);
  ART.io?.unobserve(el);
  watchArt([el]);
  // Song rows are not watched (see above); one on screen asks at once.
  if (el.closest('.tracks > .tr') && (el.checkVisibility?.({ contentVisibilityAuto: true }) ?? true)) { wantArt(el); pumpArt(); }
}
document.addEventListener('contentvisibilityautostatechange', (e) => {
  if (e.skipped || !e.target.classList?.contains('tr')) return;
  const found = e.target.querySelectorAll('.cover.pending[data-art]');
  for (const el of found) wantArt(el);
  if (found.length) pumpArt();
}, true);
let artNodes = [];
new MutationObserver((records) => {
  const first = !artNodes.length;
  for (const r of records) for (const n of r.addedNodes) if (n.nodeType === 1 && n.tagName !== 'IMG') artNodes.push(n);
  if (first && artNodes.length) requestAnimationFrame(() => { const n = artNodes; artNodes = []; watchArt(n); barsWatch(); });
}).observe(document.body, { childList: true, subtree: true });

// Covers come at the size they show at (device pixels, with room for 2x screens):
// a 48 px row needs 128, a tile or header 480, the side panel and full view the original.
const coverPx = (cls) => (/\b(xs|ms|q)\b/.test(cls) ? 128 : /\b(sm|md|lg)\b/.test(cls) ? 480 : 0);

/* A pack's default cover (contracts/images.json, cover) for songs without artwork, in place of the
   one Still draws from their sound. One picture for every row, so a long list costs nothing: a
   drawing is made into a picture once per theme, in the text colour. */
const PACK_COVER = { key: 'null', url: null, turn: 0 };
async function loadPackCover() {
  // A kind of drawing the person chose themselves goes before a pack's one picture for all.
  const packs = PK?.packs, chosen = packs?.resolved.settings['covers.style']?.from === 'user' && LOOKART.tag;
  const r = chosen ? null : packs?.resolved.images.cover;
  const ink = getComputedStyle(document.documentElement).getPropertyValue('--still-text').trim() || '#fff';
  const key = r ? JSON.stringify([packs.edition, r.from, r.path || r.svg, r.svg ? ink : '']) : 'null';
  if (key === PACK_COVER.key) return false;
  const turn = ++PACK_COVER.turn;
  PACK_COVER.key = key;
  let url = null;
  try {
    const got = r && await packs.image('cover');
    const from = got && URL.createObjectURL(got.svg ? new Blob([got.svg.replace(/currentColor/gi, ink).replace(/<svg(?![^>]*\sxmlns=)/, '<svg xmlns="http://www.w3.org/2000/svg"')], { type: 'image/svg+xml' }) : got.blob);
    if (from) {
      const img = new Image();
      img.src = from;
      await img.decode();
      const c = Object.assign(document.createElement('canvas'), { width: 960, height: 960 });
      const w = img.naturalWidth || 960, h = img.naturalHeight || 960, k = Math.max(960 / w, 960 / h);
      c.getContext('2d').drawImage(img, (960 - w * k) / 2, (960 - h * k) / 2, w * k, h * k);
      url = URL.createObjectURL(await new Promise((done) => c.toBlob(done, 'image/webp', .92)));
      URL.revokeObjectURL(from);
    }
  } catch (e) { console.warn('a pack cover could not be drawn', e); }
  if (turn !== PACK_COVER.turn) { if (url) URL.revokeObjectURL(url); return false; }
  const old = PACK_COVER.url;
  PACK_COVER.url = url;
  if (old) setTimeout(() => URL.revokeObjectURL(old), 10000); // once nothing on screen shows it
  return true;
}
const packCover = (cls, extra = '') => `<span class="cover pack ${cls}"><img src="${PACK_COVER.url}" alt="" decoding="async">${extra}</span>`;
/** The picture that stands for a song: its artwork, a pack's default cover, or the one drawn from its sound. */
const pictureUrl = (t, px) => coverUrl(t, px) || PACK_COVER.url || (LOOKART.tag && t && !t.web ? ART.urls.get(artKey(t)) : null) || drawnUrl(t, 480);

function cover(t, cls = '', fallback) {
  const url = coverUrl(t, coverPx(cls));
  // A page header's cover can be seen big (viewer.js): it names its full size picture.
  const big = /\blg\b/.test(cls) && t?.remote && !t.cover ? coverUrl(t, 0) : '';
  if (url) return `<span class="cover ${cls}"><img src="${esc(url)}"${big ? ` data-big="${esc(big)}"` : ''} alt="" loading="lazy" decoding="async"></span>`;
  if (PACK_COVER.url && t?.id && !t.web) return packCover(cls);
  const drawn = drawnUrl(t, coverPx(cls)) && (bigCls(cls) ? sharpUrl(artKey(t), drawnUrl(t, coverPx(cls))) : drawnUrl(t, coverPx(cls)));
  if (drawn) return `<span class="cover gen ${cls}"><img src="${esc(drawn)}"${/\blg\b/.test(cls) ? ` data-big="${esc(drawnUrl(t, 0))}"` : ''} data-drawn="${esc(t.id)}" alt="" loading="lazy" decoding="async"></span>`;
  if (t?.id) return artCover(artKey(t), () => soundFeatures(t), cls);
  return `<span class="cover ${cls}">${letter(fallback ?? t?.title)}</span>`;
}
function groupCover(tracks, cls, name) {
  // Songs kept at home count like songs here, and an album's cover counts once: a list of one album wears that album's cover.
  const seen = new Set(), arts = [];
  for (const t of tracks) {
    const key = t?.album ? `${t.artist}|${t.album}` : t?.id;
    if (!t || arts.length === 4 || seen.has(key) || !coverUrl(t, 480)) continue;
    seen.add(key);
    arts.push(t);
  }
  // Each tile keyed by its song: a reordered list moves the pictures it has instead of loading them anew.
  if (arts.length === 4 && !small(cls)) return `<span class="cover grid4 ${cls}">${arts.map((t) => { const big = !t.cover && coverUrl(t, 0); return `<img data-key="g:${esc(t.id)}" src="${esc(coverUrl(t, 480))}"${big ? ` data-big="${esc(big)}"` : ''} alt="" decoding="async">`; }).join('')}</span>`;
  if (arts.length) return cover(arts[0], cls);
  const some = tracks.filter(Boolean);
  if (some.length && PACK_COVER.url) return packCover(cls);
  if (some.length) return artCover(lookKey(`group:${name}|${some.length}`), () => blendFeatures(`group:${name}`, some, name), cls);
  return `<span class="cover ${cls}">${letter(name)}</span>`;
}
// An imported playlist keeps the cover it had at its source (kept at home; without a home, with the playlist here).
const likedThere = (pl) => pl.imports?.some((i) => i.ref.startsWith('Spotify:songs:')) && !resolve(pl).some((r) => r.track);
const listArt = new Map();
function listArtUrl(pl) {
  if (!listArt.has(pl.id)) listArt.set(pl.id, URL.createObjectURL(pl.art));
  return listArt.get(pl.id);
}
const listCover = (pl, cls) => (pl.hasCover && home.connected
  ? `<span class="cover ${cls}"><img src="${esc(home.playlistCoverUrl(pl.id))}" alt="" loading="lazy"></span>`
  : pl.art ? `<span class="cover ${cls}"><img src="${esc(listArtUrl(pl))}" alt="" loading="lazy"></span>`
  : likedThere(pl) ? iconCover('gem-filled', cls, 'liked')
  : groupCover(resolve(pl).map((r) => r.track), cls, pl.name));
const iconCover = (ic, cls, kind = '') => `<span class="cover icon ${kind} ${cls}">${icon(ic)}</span>`;
/**
 * A mix shows four of its songs (December 2026, Tim: "4 cover arts of the songs in that mood"): the first artworks
 * in it, each album once. With fewer than four, songs without artwork fill up with the picture drawn from their sound.
 */
function mixCover(m, cls = '') {
  const arts = new Map();
  for (const t of m.tracks) if (arts.size < 4 && coverUrl(t, 480)) { const key = t.album ? `${t.artist}|${t.album}` : t.id; if (!arts.has(key)) arts.set(key, t); }
  const plain = arts.size < 4 && !PACK_COVER.url && !small(cls) ? m.tracks.filter((t) => !coverUrl(t, 480)).slice(0, 4 - arts.size) : [];
  if (!plain.length || arts.size + plain.length < 4) return groupCover(m.tracks, cls, m.name);
  return `<span class="cover grid4 ${cls}">${[...arts.values(), ...plain].map((t) => cover(t, 'md')).join('')}</span>`;
}

/* ------------------------------------------------------------ adding music */

const AUDIO = /\.(mp3|flac|wav|m4a|aac|alac|ogg|oga|opus|aiff?|wma)$/i;
const EXPORT = /\.(json|txt|xml)$/i;

async function peaksOf(file, n = 48) {
  try {
    peaksOf.ctx ||= new OfflineAudioContext(1, 1, 44100);
    const buf = await peaksOf.ctx.decodeAudioData(await file.arrayBuffer());
    const ch = buf.getChannelData(0);
    const size = Math.floor(ch.length / n);
    const out = [];
    for (let i = 0; i < n; i++) {
      let sum = 0, k = 0;
      for (let j = i * size; j < (i + 1) * size; j += 32) { sum += ch[j] * ch[j]; k++; }
      out.push(Math.sqrt(sum / Math.max(k, 1)));
    }
    const max = Math.max(...out) || 1;
    return out.map((v) => Math.round((v / max) ** .8 * 100) / 100);
  } catch {
    return null;
  }
}

async function duration(src) {
  const a = new Audio();
  const url = typeof src === 'string' ? src : URL.createObjectURL(src);
  a.preload = 'metadata';
  a.src = url;
  const d = await new Promise((res) => {
    const t = setTimeout(() => res(NaN), 5000);
    a.onloadedmetadata = () => { clearTimeout(t); res(a.duration); };
    a.onerror = () => { clearTimeout(t); res(NaN); };
  });
  if (typeof src !== 'string') URL.revokeObjectURL(url);
  return d;
}

// On the computer a song is a path on disk; in a browser it is the file itself.
const asFile = async (e) => (e instanceof File ? e : new File([await DESK.readFile(e.path)], e.name));
/** Songs in Downloads that are not in the library yet. */
const newDownloads = () => { const have = new Set(S.every.map((t) => t.path).filter(Boolean)); return S.downloads.filter((d) => !have.has(d.path)); };
/* Copies kept here that are not there now (their drive not mounted, their folder gone): while the home answers
   these songs play from it. Nothing is written: the next start asks for the copy again. */
const COPY_AWAY = new Set();
/** A song as it can be played now: without its file while its copy is away. */
const asPlayed = (t) => (t?.home && COPY_AWAY.has(t.id) && home.connected ? { ...t, path: null } : t);
/** A song that would not load: true when it is a copy that is not there and the home can play it instead. */
async function homeInstead(t) {
  if (!SP.copyOf(t) || !t.home || !home.connected || COPY_AWAY.has(t.id) || await DESK.exists(t.path)) return false;
  COPY_AWAY.add(t.id);
  return true;
}
/** Where the desktop's own decoder finds a song: its file, or its stream from home. */
const songSrc = (song) => {
  const t = asPlayed(song);
  return t.path ? { path: t.path } : !t.blob && t.home && home.connected ? { url: home.songUrl(t.id) } : null;
};
const fileOf = async (song) => {
  const t = asPlayed(song);
  if (t.path) return asFile({ path: t.path, name: t.file || 'song' });
  if (t.blob) return t.blob;
  // A song that lives at home: fetched whole, to be heard or measured.
  // Not cached (the disk cache stays small), and given up after 2 minutes, so a
  // home that restarts mid-song cannot leave measuring or listening waiting forever.
  const r = await fetch(t.web ? home.previewUrl(sidOf(t)) : home.songUrl(t.id), { cache: 'no-store', signal: AbortSignal.timeout(120000) });
  if (!r.ok) throw new Error(`home said ${r.status}`);
  return new File([await r.blob()], t.file || 'song');
};

/** Songs being added are kept in the library this many at a time, so a closed window loses only the last few. */
const ADD_BATCH = 25;
/**
 * Puts files into the library: songs, playlist exports. Resolves with the songs' ids in the files' order,
 * also of those that were there already. `first`: called with the first one as soon as it is in the library,
 * while the others still come.
 */
async function addFiles(files, { first = null } = {}) {
  files = [...files].map((f) => (DESK && f instanceof File && DESK.pathFor(f) ? { path: DESK.pathFor(f), name: f.name, size: f.size } : f));
  // A folder dropped among them: the songs in it. One without songs stays, and is named below.
  const maybe = DESK?.filesIn ? files.filter((f) => f.path && !AUDIO.test(f.name) && !EXPORT.test(f.name)).map((f) => f.path) : [];
  const inside = maybe.length ? await DESK.filesIn(maybe).catch(() => ({})) : {};
  files = files.flatMap((f) => (inside[f.path]?.length ? inside[f.path] : [f]));
  const audioFiles = files.filter((f) => AUDIO.test(f.name) || f.type?.startsWith('audio/'));
  const exports = files.filter((f) => !audioFiles.includes(f) && EXPORT.test(f.name));
  const other = files.filter((f) => !audioFiles.includes(f) && !exports.includes(f));
  if (other.length) failed(T.notAudio(other[0].name));

  const ids = [];
  if (audioFiles.length) {
    const have = new Map(S.every.flatMap((t) => [[`${matchKey(t.title, t.artist)}|${t.size}`, t.id], [t.path, t.id]]).filter(([k]) => k));
    const unread = [];
    let fresh = [], added = 0, skipped = 0, full = false, say = null, said = Date.now() + 1200;
    const start = Date.now();
    const keep = async () => {
      if (!fresh.length) return;
      await putAll('tracks', fresh);
      added += fresh.length;
      fresh = [];
    };
    const started = async (id) => {
      const go = first;
      first = null;
      if (fresh.length) { await keep(); await load(); }
      go(id);
    };
    for (const [i, f] of audioFiles.entries()) {
      // A folder of songs takes minutes: its line counts on, once a second.
      if (audioFiles.length > 1 && Date.now() > said) {
        const words = T.adding(i + 1, audioFiles.length);
        if (!say?.(words) && !$('#toast').classList.contains('on')) say = toast(words);
        said = Date.now() + 1000;
      }
      const there = f.path && have.get(f.path);
      if (there) { skipped++; ids.push(there); if (first) await started(there); continue; }
      let track;
      try {
        const file = await asFile(f);
        const tags = await readTags(file);
        const key = `${matchKey(tags.title, tags.artist)}|${file.size}`;
        const same = have.get(key);
        if (same) { skipped++; ids.push(same); if (first) await started(same); continue; }
        track = { id: uid(), ...tags, file: f.name, size: file.size, added: start + i };
        if (!tags.cover) track.peaks = await peaksOf(file);
        if (f.path) { track.path = f.path; track.duration = await duration(DESK.fileUrl(f.path)); }
        else { track.blob = file; track.type = file.type; track.duration = await duration(file); }
        have.set(key, track.id);
        if (f.path) have.set(f.path, track.id);
      } catch (err) {
        console.warn('a song could not be read', f.name, err);
        unread.push(f.name);
        continue;
      }
      fresh.push(track);
      ids.push(track.id);
      try {
        if (first) await started(track.id);
        else if (fresh.length >= ADD_BATCH) await keep();
      } catch (err) { console.warn('songs could not be kept', err); full = true; break; }
    }
    if (!full) await keep().catch((err) => { console.warn('songs could not be kept', err); full = true; });
    if (full) { const lost = new Set(fresh.map((t) => t.id)); ids.splice(0, ids.length, ...ids.filter((id) => !lost.has(id))); }
    const wrong = full ? T.addFull : unread.length ? T.unreadable(unread[0], unread.length - 1) : '';
    const what = [added ? T.added(added) : '', skipped ? T.skipped(skipped) : '', wrong].filter(Boolean).join('. ');
    wrong ? failed(what) : toast(what);
  }

  for (const f of exports) {
    try {
      const lists = await readExport(await asFile(f));
      const now = Date.now();
      const docs = lists.map((l, i) => ({ id: uid(), ...l, created: now + i }));
      await putAll('playlists', docs);
      soonSync();
      toast(T.imported(docs.length, docs[0].source));
    } catch (err) {
      failed(err.message);
    }
  }
  await load();
  render();
  analyze();
  return ids;
}

/* Files and folders opened with Still Music (its icon, "Open with", a second start of it): they join the
   library as a drop does, and the first song starts at once, a folder's others right after it. */
async function openFiles() {
  const files = await DESK?.openedFiles?.();
  if (!files?.length) return;
  // The home's first word about the music comes before a song starts here, or it would put its own over it.
  while (!C.ready) await new Promise((r) => setTimeout(r, 50));
  let slot = null;
  const ids = await addFiles(files, { first: (id) => { playQueue([id], 0, null, true, true); slot = entries()[S.qi]; } });
  const rest = [...new Set(ids)].slice(1);
  // Something else was started meanwhile: that stays, the songs are in the library.
  const at = entries().indexOf(slot);
  if (rest.length && at >= 0) insertAll(Math.max(at, S.qi) + 1, rest, '');
}
/** One start after the other. */
let openings = Promise.resolve();
const openNext = () => { openings = openings.then(openFiles).catch((err) => console.warn('opened files', err)); };

/* --------------------------------------------------------------- listening
   Each song is heard once by two models, CLAP (music) and EmbeddingGemma 2
   (sound and words in one space), and its name is read once by EmbeddingGemma
   2. The vectors stay on the song; nothing leaves the machine. */

const A = { running: false, done: 0, total: 0, show: false, leaving: false, want: 0, since: 0, ended: 0, timer: 0, rest: 0, modelsOk: false, away: new Map() };
const docText = (t) => `title: ${t.title || 'none'} | text: ${[t.artist, t.album].filter(Boolean).join(', ') || 'song'}`;
/* The listening files (desktop/listening-files.js, about 603 MB): the two models that hear songs.
   Nothing comes before the person says yes (askListen on Home, or Settings, Library), and music
   plays without them. Null in a browser: only the computer app hears songs. */
let LF = await (DESK?.listening?.state().catch(() => null) ?? null);
/** This is the app that hears songs, whether its files are here or not. */
const hears = () => !!LF;
const canListen = () => !!LF?.ready;
/** At home only (Settings, Where Still learns): this computer loads no listening models, once home has said it listens.
    A home from before that (no profile exchange yet) or one without its models leaves listening here. */
const learnsHomeOnly = () => rec.enabled && rec.remote && home.connected && ['waiting', 'listening', 'ready'].includes(rec.shared.listening);
const listensHere = () => canListen() && !learnsHomeOnly();
/** The file a song was when it could not be heard: it is tried again only once that changes. */
const heardSig = (t) => [t.path || '', t.file || '', t.size || ''].join('|');
const cannotHear = (t) => t.heardFailed && t.failedOn === heardSig(t);
// A song whose file did not answer (a drive not mounted, home away) waits a while.
const AWAY_WAIT = 10 * 60000;
const awayNow = (t) => { const a = A.away.get(t.id); return !!a && a.sig === heardSig(t) && Date.now() - a.at < AWAY_WAIT; };
const reachable = (t) => !!(t.path || t.blob || (t.home && home.connected));
const toHear = () => S.every.filter((t) => (!t.clap || !t.eg) && !cannotHear(t) && reachable(t) && !awayNow(t));

async function analyze() {
  if (!canListen()) {
    // Without the listening files songs are still measured, and what home heard still counts.
    if (hears() && wantsMeasure()) levelPass();
    return refreshSound();
  }
  if (A.running || Date.now() < A.rest) return;
  // Home hears new songs; their vectors come with the library.
  if (learnsHomeOnly()) return refreshSound();
  const todo = toHear();
  const named = S.every.filter((t) => !t.name);
  if (!todo.length && !named.length) return refreshSound();
  A.running = true; A.done = 0; A.total = todo.length;
  console.info('listening', { songs: todo.length, names: named.length });
  settleCard();
  // Songs heard before keep their mixes, Similar and radio while the new ones are
  // heard: without this a start with many new songs showed none of them until the
  // last one was done (an open mix page stayed empty for an hour).
  if (!S.sound.mixes.length) await refreshSound().catch((err) => console.warn('sound before listening', String(err?.message || err)));
  let trouble = null, misses = 0;
  for (const t of todo) {
    let got = null, failed = false;
    try {
      const src = DESK.listenSong && songSrc(t);
      if (src) {
        // Decoded, measured and heard in the main process: nothing heavy on this thread.
        got = await DESK.listenSong(src);
      } else {
        const file = await fileOf(t);
        const clips = await clipsOf(file);
        got = {
          measure: measured(t) ? null : await measure(file).catch(() => ({ loud: null, edges: null, feel: null })),
          clap: t.clap || await DESK.embedAudio(clips.clap),
          eg: t.eg || await DESK.embedGemmaAudio(clips.eg),
        };
      }
    } catch (err) {
      const why = String(err?.message || err);
      // Not the file but the models, before they heard anything this session: the
      // song is not to blame. A few of those in a row and listening rests a while.
      if (!canListen()) { trouble = err; break; } // the listening files went (Settings, Remove)
      const unsure = modelTrouble(why) && !A.modelsOk;
      if (unsure && ++misses >= 3) { trouble = err; break; }
      if (unsure || /\baway:/.test(why)) {
        A.away.set(t.id, { sig: heardSig(t), at: Date.now() });
        A.done++; settleCard();
        continue;
      }
      console.warn('listening failed', t.title, why);
      failed = true;
    }
    if (!failed) { A.modelsOk = true; misses = 0; }
    // The library may have been read again meanwhile (a sync): the song as it is now
    // gets what was heard. One deleted meanwhile stays deleted.
    const live = S.byId.get(t.id);
    for (const o of new Set([t, live].filter(Boolean))) {
      if (failed) { o.heardFailed = true; o.failedOn = heardSig(o); }
      else {
        if (!measured(o) && got.measure) setMeasure(o, got.measure);
        o.clap ||= got.clap;
        o.eg ||= got.eg;
        if (o.heardFailed) o.heardFailed = false; // and home hears it is heard now
        delete o.failedOn;
      }
      delete o.gemma; // the first text model's vectors, replaced by EmbeddingGemma 2
    }
    if (live) {
      await putAll('tracks', [live]);
      if (!live.cover && !live.hasCover && !live.drawn) drawnPass();
    }
    A.done++;
    settleCard();
  }
  if (!trouble) {
    try {
      for (let i = 0; i < named.length; i += 16) {
        const batch = named.slice(i, i + 16);
        const vecs = await DESK.embedGemma(batch.map(docText), 'doc');
        const lives = [];
        batch.forEach((t, k) => {
          const live = S.byId.get(t.id);
          for (const o of new Set([t, live].filter(Boolean))) { o.name = vecs[k]; delete o.gemma; }
          if (live) lives.push(live);
        });
        await putAll('tracks', lives);
      }
    } catch (err) { trouble = err; }
  }
  // The files were taken away meanwhile: nothing to try again.
  if (trouble && !canListen()) trouble = null;
  if (trouble) {
    // The models did not start (or stopped): no song is marked, listening tries again later.
    console.warn('listening rests', String(trouble?.message || trouble));
    A.rest = Date.now() + AWAY_WAIT;
    setTimeout(analyze, AWAY_WAIT + 1000);
  }
  A.running = false; A.ended = Date.now();
  settleCard();
  soonSync();
  if (wantsMeasure()) levelPass();
  await refreshSound();
}
/** Whether a failure came from somewhere other than the song's file (the models). */
const modelTrouble = (why) => !!(DESK.listenSong || DESK.embedAudio) && !/\bunreadable:|decode audio/i.test(why);

/** The mood words as vectors: worked out once, then kept, so a normal start
    never wakes the models (they take a few seconds and 1.6 GB of memory). */
const vibeSig = () => VIBES.map((v) => `${clapPrompt(v)}|${gemmaPrompt(v)}`).join('\n');
/** The same words worked out by home (server/listen.mjs), kept like this computer's own. */
function acceptVibeWords(w) {
  const ok = (list, n) => Array.isArray(list) && list.length === VIBES.length && list.every((x) => typeof x === 'string' && unpackVec(x).length === n);
  if (w?.sig !== vibeSig() || !ok(w.clap, 512) || !ok(w.eg, 768)) return;
  store.set('vibe-words', { sig: w.sig, clap: w.clap, eg: w.eg });
  if (!S.sound.words) soundSoon();
}
async function vibeWords() {
  const sig = vibeSig();
  const kept = store.get('vibe-words');
  if (kept?.sig === sig) return { clap: kept.clap.map(unpackVec), eg: kept.eg.map(unpackVec) };
  const [clap, eg] = await Promise.all([DESK.embedClapText(VIBES.map(clapPrompt)), DESK.embedGemma(VIBES.map(gemmaPrompt), 'query')]);
  store.set('vibe-words', { sig, clap: clap.map(packVec), eg: eg.map(packVec) });
  return { clap, eg };
}
async function refreshSound() {
  if (!S.every.some((t) => t.clap && t.eg)) return;
  // At home only or without the listening files, the words wait for home instead of waking the models here.
  // Only the words: how alike two songs are needs none, and without it everything Still picks was a guess
  // (December 2026: a new computer whose home had not sent the words yet picked without knowing any sound).
  const wait = !S.sound.words && (!hears() || learnsHomeOnly() || !canListen()) && store.get('vibe-words')?.sig !== vibeSig();
  if (!S.sound.words && !wait) S.sound.words = await vibeWords();
  await prepareOff(S.every, S.sound.words);
  prepareFeel(S.every);
  rec.refresh();
  planSoon(0);
  if (wait) return;
  drawnPass();
  const ask = ++MIX.asked;
  const m = await mixesOff(S.tracks);
  if (ask === MIX.asked) S.sound.mixes = m;
  showMixes();
  // Autoplay can pick songs only once the sound is known: top up what waited for it.
  if (current() && topUpQueue()) { paintUpNext(); renderSide(); }
}
function showMixes() {
  const route = location.hash || '#/';
  if (/^#\/($|mix|search)/.test(route) || route === '#/') render();
  else paintLib(route);
  // The side panel on every page: after a start it was drawn before the sound
  // was known, and said a heard song had not been listened to yet.
  renderSide();
}
let soundTimer = 0;
const soundSoon = () => { clearTimeout(soundTimer); soundTimer = setTimeout(refreshSound, 300); };
/** The sums behind the sound features run on a worker (mix-worker.js), so the window never waits for them. */
const MIX = { worker: undefined, id: 0, jobs: new Map(), asked: 0 };
function mixJob(msg, transfer = []) {
  const w = mixWorker();
  if (!w) return Promise.resolve({});
  const id = ++MIX.id;
  return new Promise((done) => { MIX.jobs.set(id, done); w.postMessage({ ...msg, id }, transfer); });
}
// The centred vectors and mood scores, per song, with what they were made from.
const PREP = { sig: '', words: null, v: new Map(), z: new Map() };
const heardOf = (tracks) => tracks.filter((t) => t.clap && t.eg);
const prepSig = (heard) => heard.map((t) => `${t.id}:${t.clap.length}:${t.clap[0]}:${t.eg[0]}`).join();
/** Puts the last results on these song objects (until the new ones come, close enough);
    false when the songs heard have changed since. */
function reusePrep(tracks) {
  const heard = heardOf(tracks);
  for (const t of heard) {
    if (PREP.v.has(t.id)) hidden(t, 'v', PREP.v.get(t.id));
    if (PREP.z.has(t.id)) hidden(t, 'z', PREP.z.get(t.id));
  }
  return PREP.words === S.sound.words && prepSig(heard) === PREP.sig;
}
async function prepareOff(tracks, words) {
  const heard = heardOf(tracks);
  if (!heard.length || reusePrep(tracks)) return;
  const sig = prepSig(heard);
  const r = await mixJob({ type: 'prepare', claps: heard.map((t) => t.clap), egs: heard.map((t) => t.eg), words });
  if (!r.v) { prepare(heard, words); } else heard.forEach((t, i) => { hidden(t, 'v', r.v[i]); if (r.z) hidden(t, 'z', r.z[i]); });
  PREP.sig = sig; PREP.words = words;
  PREP.v = new Map(heard.map((t) => [t.id, t.v]));
  PREP.z = new Map(heard.filter((t) => t.z).map((t) => [t.id, t.z]));
  // The library may have been read again meanwhile: its objects get the same.
  if (S.every !== tracks) reusePrep(S.every);
}
function mixWorker() {
  if (MIX.worker === undefined) {
    try {
      MIX.worker = new Worker(new URL('./mix-worker.js', import.meta.url), { type: 'module' });
      MIX.worker.onmessage = ({ data }) => { MIX.jobs.get(data.id)?.(data); MIX.jobs.delete(data.id); };
      MIX.worker.onerror = () => { for (const done of MIX.jobs.values()) done({}); MIX.jobs.clear(); MIX.worker = null; };
    } catch { MIX.worker = null; }
  }
  return MIX.worker;
}
async function mixesOff(tracks) {
  const plan = mixPlan(tracks);
  if (!plan) return [];
  // One block of numbers, handed over rather than copied.
  const d = plan.list[0].v.length, flat = new Float32Array(plan.list.length * d);
  plan.list.forEach((t, i) => flat.set(t.v, i * d));
  const r = await mixJob({ flat, d, k: plan.k }, [flat.buffer]);
  return r.assign ? mixesFrom(plan, r) : mixes(tracks);
}

/* What listening shows. A few new songs (a sync, a download) are heard quietly;
   only a long wait gets the card: many songs, or the listening files coming. It fades in once there is progress to show, stays at least a few seconds
   and leaves calmly, so it never blinks. Settings always say what is going on. */
const CARD = { many: 20, after: 1500, least: 3000, full: 900, out: 260 };
const cardWanted = () => getting() || (A.running && A.total >= CARD.many);
function settleCard() {
  clearTimeout(A.timer);
  const now = Date.now();
  if (cardWanted()) {
    A.leaving = false;
    if (!A.show) {
      A.want ||= now;
      const wait = A.want + CARD.after - now;
      if (wait > 0) A.timer = setTimeout(settleCard, wait);
      else if (getting() || A.done > 0) { A.show = true; A.since = now; }
    }
  } else {
    A.want = 0;
    if (A.show && !A.leaving) {
      // At least a few seconds in all, and the full bar for a moment before it goes.
      const wait = Math.max(A.since + CARD.least, A.ended + CARD.full) - now;
      if (wait > 0) A.timer = setTimeout(settleCard, wait);
      else { A.leaving = true; A.timer = setTimeout(() => { A.show = A.leaving = false; paintListen(); }, CARD.out); }
    }
  }
  paintListen();
}
/** The listening progress shows in one place: the library's foot on the computer. Cards carry it
    only where that foot is not seen (the phone, the narrow library rail). */
const listenInCards = () => { try { return phone() || size.lib === 'mini'; } catch { return phone(); } }; // size is set further down
const listenSpot = () => (listenInCards() ? '<div data-listen></div>' : '');
function listenHTML() {
  if (!A.show) return '';
  const dl = getting(), p = dl ? LF.have / LF.total : A.total ? A.done / A.total : 1;
  return `<div class="listen" style="--p:${p.toFixed(3)}">
    <span class="listen-t${dl || A.running ? ' shimmer' : ''}">${esc(dl ? LISTEN.getting(mb(LF.have), mb(LF.total)) : T.listening(A.done, A.total))}</span>${dl ? `<button class="listen-stop" type="button" data-listen-set="listen-stop">${esc(T.cancel)}</button>` : ''}
    <span class="listen-bar"><i></i></span></div>`;
}
/** Kept in place, so the bar fills smoothly and a render in between replays nothing. */
function paintListen() {
  const html = listenHTML();
  $$('[data-listen]').forEach((el) => { el.hidden = !A.show; el.classList.toggle('listen-out', A.leaving); patch(el, html); });
  SETTINGS?.paint();
}
/** The system's file windows in the app's language (desktop/file-dialogs.js). */
const FILES = words('pick');
const LISTEN = words('listen', {
  askNote: ['b'],
  get: ['b'],
  getting: ['a', 'b'],
  paused: ['a', 'b'],
  waiting: ['a', 'b'],
  removeNote: ['b'],
  removeAsk: ['b'],
  'trouble.space': ['b'],
});
const getting = () => LF?.busy === 'getting';
/** Megabytes as a download is counted everywhere else: 603 MB, not 575. */
const mb = (b) => Math.round(b / 1e6).toLocaleString(LANG);
/** Home asks once, only while it would help: songs are here, nothing has heard them, and no answer was given yet. */
const askListen = () => hears() && S.tracks.length > 0 && !LF.ready && !LF.busy && !LF.have && !LF.wanted && !LF.error && !learnsHomeOnly() && !store.get('listen-later', false);
const askCard = () => `<section class="listen-ask" data-key="listen-ask"><div><h2>${esc(LISTEN.ask)}</h2><p class="sub">${esc(LISTEN.askNote(mb(LF.total)))}</p></div>
    <div class="btns"><button class="btn primary" type="button" data-listen-set="listen-get">${esc(LISTEN.get(mb(LF.total)))}</button><button class="btn" type="button" data-listen-set="listen-later">${esc(LISTEN.later)}</button></div></section>`;
/** Settings, Library: what listening is for, the files' state, where they are and Remove. */
function listenRows() {
  const says = { key: 'listen', kind: 'info', title: SET.listen, note: listenNote() };
  if (!hears() || LF.ready) return [says, ...(hears() ? listenPlace() : [])];
  const a = mb(LF.have), b = mb(LF.total);
  const trouble = LF.error === 'space' ? LISTEN.trouble.space(mb(LF.total - LF.have)) : LISTEN.trouble[LF.error];
  const files = (title, note, label, what) => ({ key: 'listen-files', kind: 'update', icon: 'download', title, note, label, onAction: what && (() => listenSet(what)) });
  let first;
  if (LF.busy === 'moving') first = files(LISTEN.moving, LISTEN.movingNote);
  else if (getting()) first = files(LISTEN.getting(a, b), LISTEN.plays, T.cancel, 'listen-stop');
  else if (LF.error) first = files(LISTEN.waiting(a, b), trouble, LISTEN.again, 'listen-get');
  else if (LF.have) first = files(LISTEN.paused(a, b), LISTEN.plays, LISTEN.goOn, 'listen-get');
  else first = files(LISTEN.ask, LISTEN.askNote(b), LISTEN.get(b), 'listen-get');
  const bar = (getting() || LF.error || LF.have) && LF.busy !== 'moving' && {
    key: 'listen-bar', kind: 'own', make: () => made('<div class="set-bar" aria-hidden="true"><span class="listen-bar"><i></i></span></div>'),
    paint: (el) => el.style.setProperty('--p', (LF.have / LF.total).toFixed(3)),
  };
  return [first, bar, ...listenPlace()].filter(Boolean);
}
/** The same in one line, for the first page. */
const listenNow = () => (!hears() || LF.ready ? listenNote() : getting() ? LISTEN.getting(mb(LF.have), mb(LF.total)) : LF.busy ? LISTEN.moving
  : LF.error ? LISTEN.waiting(mb(LF.have), mb(LF.total)) : LF.have ? LISTEN.paused(mb(LF.have), mb(LF.total)) : LISTEN.ask);
const listenPlace = () => [
  LF.busy !== 'moving' && LF.kind !== 'env' && { key: 'listen-folder', kind: 'action', title: LISTEN.folder, note: LF.dir, run: () => listenSet('listen-folder') },
  LF.have && LF.removable && !LF.busy && { key: 'listen-remove', kind: 'action', title: LISTEN.remove, note: LISTEN.removeNote(mb(LF.have)), run: () => listenSet('listen-remove') },
].filter(Boolean);
/** Word from the main process: the foot, the rows and Home follow; once the files are whole, listening starts. */
function listeningIs(v) {
  if (!v || !LF) return;
  const was = LF, asked = askListen();
  LF = v;
  settleCard();
  const key = (s) => `${s.ready}|${s.busy}|${s.error}|${s.dir}|${!!s.have}`;
  const route = location.hash || '#/';
  SETTINGS?.paint();
  if (key(was) !== key(v) && (route === '#/' || asked !== askListen())) render();
  if (v.ready && !was.ready) { A.rest = 0; A.modelsOk = false; analyze(); }
}
DESK?.listening?.onState(listeningIs);
function listenSet(key) {
  if (key === 'listen-later') { store.set('listen-later', true); render(); return toast(LISTEN.laterToast); }
  if (key === 'listen-get') { store.set('listen-later', true); return DESK.listening.get().then(listeningIs); }
  if (key === 'listen-stop') return DESK.listening.stop().then(listeningIs);
  if (key === 'listen-folder') return DESK.listening.pick(LISTEN.folderPick).then(listeningIs);
  if (key === 'listen-remove') return toast(LISTEN.removeAsk(mb(LF.have)), { label: LISTEN.removeGo, run: () => DESK.listening.remove().then((v) => { listeningIs(v); toast(LISTEN.removed); }) });
}

/* ---------------------------------------------------------------- player */

// Two decks, so a song can fade into the next. `audio` is always the one
// playing the current song; events from the other one are ignored.
const decks = [new Audio(), new Audio()];
for (const d of decks) d.preload = 'auto';
let audio = decks[0];
const onAudio = (type, fn) => decks.forEach((d) => d.addEventListener(type, (e) => { if (e.target === audio) fn(e); }));
const chain = createChain(decks, {
  eq: store.get('eq-on', false), gains: store.get('eq-gains', PRESETS.flat.slice()),
  level: store.get('level', true), mono: store.get('mono', false), soft: store.get('soft', true),
  guard: store.get('eq-guard', true), target: levelTarget(),
}, {
  // Where the reverb cannot run, its slider is not offered and nothing pretends to have it.
  spaces: (ctx) => (FXS.places = createSpaces(ctx, askReverb)),
  spaceSoon: () => { askReverb(); return SPEED.now.shown; },
});
onAudio('play', () => chain.start());
// A minute paused, the sound chain rests (chain.rest): nothing renders silence all evening.
const CHAIN_REST = { timer: 0 };
onAudio('pause', () => { clearTimeout(CHAIN_REST.timer); CHAIN_REST.timer = setTimeout(() => decks.every((d) => d.paused) && chain.rest(), 60000); });
onAudio('play', () => clearTimeout(CHAIN_REST.timer));

/* Speed and reverb in the player (speed.js): the media element does the speed, each deck's place in the
   chain the reverb. What a song sounds at is set when a deck is pointed at it (cue); a hand on a slider
   glides there in 160 ms, and with Smooth FX one song's speed and reverb glide into the next one's. */
// What fits a song is learned from what a hand sets and then leaves alone (fits.js, docs/signals.md).
const FITS = createFits(store, { on: () => rec.enabled, song: (id) => S.byId.get(id) });
const SPEED = createSpeed(store, { fits: FITS, hand: (key, id, to, was) => { FITS.hand(id, key, to, LS.id === id ? LS.heard : 0); fxTouched(key, id, was, to); } });
const FXS = { now: new Map(), turning: new Set(), places: null, reverbs: true, timer: 0 };
/** With the setting on: is there a reverb to be had, and it gets ready while nothing plays (chain.makeRoom). */
function askReverb() {
  if (!SPEED.now.shown || !FXS.places) return;
  chain.makeRoom();
  FXS.places.ready.then((ok) => { if (ok !== FXS.reverbs) { FXS.reverbs = ok; speedChanged(); } });
}
onAudio('pause', askReverb);
/** The speed and reverb a deck is at now. */
const fxAt = (deck) => FXS.now.get(deck) || { speed: 1, reverb: 0 };
/**
 * Puts a deck at a speed and reverb (over `ms` for the reverb; 0: another song begins here, so everything is
 * simply there). Chromium copies a song at 1.00x as it is, and only there with preservesPitch on; any other
 * speed goes through one of two stretchers, by Keep pitch. From one of these three ways to another it leaves a
 * hole of up to a millisecond: under playing music that happens in a short dip (chain.dip). So a song nobody
 * touches plays at 1.00x untouched, and one that was slowed down keeps its stretcher, also back at 1.00x, until
 * it ends or the setting is switched off.
 */
function soundAt(deck, fx, ms) {
  FXS.now.set(deck, fx);
  const { keepPitch, shown } = SPEED.now, fresh = ms === 0 || deck.paused;
  chain.space(deck, { amount: FXS.reverbs ? fx.reverb : 0, speed: fx.speed, keepPitch }, ms);
  // Songs that glide into each other are off the copy from the start, or from the moment Smooth FX is switched on: a glide has no room for a dip.
  const pitch = (rate) => (!asIs(rate) ? keepPitch : fresh || !shown || SPEED.glides ? keepPitch || !SPEED.glides : deck.preservesPitch);
  const turn = () => {
    const rate = rateFor(fxAt(deck).speed), keep = pitch(rate);
    if (deck.preservesPitch !== keep) deck.preservesPitch = keep;
    // Both: a deck pointed at another song takes the default one.
    if (deck.defaultPlaybackRate !== rate) deck.defaultPlaybackRate = rate;
    if (deck.playbackRate !== rate) deck.playbackRate = rate;
  };
  if (fresh) return turn();
  if (FXS.turning.has(deck)) return; // the dip under way brings the newest
  const rate = rateFor(fx.speed);
  if (pitch(rate) === deck.preservesPitch && !(deck.preservesPitch && asIs(rate) !== asIs(deck.playbackRate))) return turn();
  FXS.turning.add(deck);
  chain.dip(() => {
    FXS.turning.delete(deck);
    turn();
    // Later than the end of its glide, which left the word to the home to this.
    if (deck === audio && !GLIDER.glide) connectReport({ force: true });
  }, { rest: 20 });
}
/** What the element plays for a speed. Where songs glide into each other with their pitch kept, 1.00x is a hair less (3 cents, nobody hears it), so no glide meets the hole above. */
const rateFor = (speed) => (SPEED.glides && SPEED.now.keepPitch && !MOVE.cur && asIs(speed) ? .998 : speed);
/** Chromium takes the first step beside 1.00x for 1.00x. */
const asIs = (rate) => Math.abs(rate - 1) < .0015;
const GLIDER = createGlider({
  now: () => performance.now(), post: (f, ms) => setTimeout(f, ms), cancel: (id) => clearTimeout(id),
  apply(deck, fx) {
    soundAt(deck, fx);
    // The sliders go along with what is heard; under a hand they are where the hand is.
    if (deck === audio && !GLIDER.glide?.hand && !np.hidden) paintSpeed();
  },
  // The old song's deck rides along until its curve is over.
  holds: (deck) => deck === audio || (chain.crossing && deck === chain.spare),
  // The home hears of a new speed once, when it is reached (keepPlace is quiet until then).
  landed() { paintSpeed(); if (!FXS.turning.has(audio)) connectReport({ force: true }); },
});
/** The song being heard now, which may glide on into the next one. */
const sounding = () => (!audio.paused && !chain.pausing) || audio.ended;
/** What the song waiting on the spare deck waits at: its own, or the playing song's where the two will glide together. */
const waitFx = (b) => SPEED.fxOf(SPEED.glides && XF.plan && !XF.plan.gapless && XF.id === b.id ? current()?.id : b.id);
/** A setting or a slider changed something. */
function speedChanged() {
  const to = SPEED.fxOf(current()?.id);
  const were = GLIDER.settingsChanged(to, SPEED.glides);
  if (GLIDER.glide) soundAt(audio, fxAt(audio)); // it goes on; the pitch may be another
  else {
    const g = sounding() && handGlide(fxAt(audio), to, performance.now());
    if (g) GLIDER.start(g, were?.length ? were : [audio]); else soundAt(audio, to);
  }
  const spare = chain.spare, b = !chain.crossing && S.byId.get(spare.dataset.id);
  if (b) soundAt(spare, waitFx(b), 0);
  askReverb();
  // The next blend is planned again for the new speed, once the slider rests.
  clearTimeout(FXS.timer);
  FXS.timer = setTimeout(replanBlend, 600);
  paintSpeed();
  SETTINGS?.paint();
  SLOTS?.soon();
}
SPEED.listen(speedChanged);
/* The sliders under the full player's controls (speed-row.js). Another device's music is not steered from
   here, so while one plays they are away. */
const SPD = { ...words('speed', { per_song_note: ['low', 'high'], fit_count: ['n'], and_reverb_note: ['low', 'high'] }), reverb: words('reverb', { value: ['p'] }) };
const SPEEDROW = createSpeedRow($('#npSpeed'), {
  words: { speed: w('speed'), reverb: w('reverb'), hint: (key) => w(`${key}.reset_hint`, { touch: coarse() }), percent: SPD.reverb.value },
  move: (key, v) => (key === 'speed' ? SPEED.set(current()?.id, v) : SPEED.setReverb(current()?.id, v)),
});
const speedShows = () => SPEED.visible && !remote();
function paintSpeed() {
  const box = $('#npSpeed'), on = speedShows();
  if (box.hidden === on) {
    // Everything under it makes room (in portrait the cover too), and it fades in where it stands.
    const go = np.hidden ? null : layoutOut($$('.np-art, .np-side > :not(.np-speed)'));
    box.hidden = !on;
    np.classList.toggle('speeds', on);
    if (go) refitLine($('#npTitle'));
    go?.();
    if (on && go) fadeIn([box], { delay: 90 });
  }
  if (!on) return;
  const gliding = GLIDER.glide && !GLIDER.glide.hand;
  SPEEDROW.paint(gliding ? fxAt(audio) : SPEED.fxOf(current()?.id), { follow: !!gliding, reverbs: FXS.reverbs });
}
/** Settings, Sound: what the sliders are, and a speed for every song. While it is off nothing here changes a song. */
function speedRows() {
  const v = SPEED.now, sw = (key, title, note) => ({ key: `speed-${key}`, kind: 'switch', title, note, on: v[key], set: (on) => SPEED.use(key, on) });
  if (!v.shown) return [sw('shown', SPD.shown, SPD.shown_note)];
  const pct = (x) => SPD.reverb.value(Math.round(x * 100));
  const range = (key, title, value, min, max, usual, format, set) => ({ key: `speed-${key}`, kind: 'slider', title, min, max, step: .05, value, usual, format, set });
  return [
    sw('shown', SPD.shown, v.hidden ? SPD.hidden_note : SPD.shown_note),
    rec.enabled && { ...sw('fit', SPD.fit, FITS.count ? SPD.fit_count(FITS.count) : SPD.fit_note), on: FITS.use, set: (on) => { FITS.setUse(on); speedChanged(); } },
    sw('keepPitch', SPD.pitch, SPD.pitch_note),
    sw('perSong', SPD.per_song, SPD.per_song_note(speedLabel(v.low), speedLabel(v.high))),
    ...(v.perSong ? [
      // One end moved past the other takes it along.
      range('low', SPD.low, v.low, .5, 1.5, .8, speedLabel, (x) => SPEED.useRange(x, Math.max(x, v.high))),
      range('high', SPD.high, v.high, .5, 1.5, 1.2, speedLabel, (x) => SPEED.useRange(Math.min(x, v.low), x)),
      FXS.reverbs && sw('perSongReverb', SPD.and_reverb, SPD.and_reverb_note(pct(v.reverbLow), pct(v.reverbHigh))),
      ...(FXS.reverbs && v.perSongReverb ? [
        range('reverbLow', SPD.reverb.low, v.reverbLow, 0, 1, 0, pct, (x) => SPEED.useReverbRange(x, Math.max(x, v.reverbHigh))),
        range('reverbHigh', SPD.reverb.high, v.reverbHigh, 0, 1, .75, pct, (x) => SPEED.useReverbRange(Math.min(x, v.reverbLow), x)),
      ] : []),
      sw('smooth', SPD.smooth_fx, SPD.smooth_fx_note),
    ] : []),
  ];
}
/** The playing song's menu: the sliders put away or brought back, what they are set to plays on. */
const speedItem = () => (SPEED.now.shown && !remote() ? [{ label: SPEED.now.hidden ? SPD.show : SPD.hide, icon: 'clock', run: () => SPEED.use('hidden', !SPEED.now.hidden) }] : []);
/** The music moves here (Still Connect) at the speed it has there: this song goes on at it. */
function holdRate(rate) {
  const id = current()?.id;
  SPEED.hold(id, rate);
  GLIDER.stop();
  soundAt(audio, SPEED.fxOf(id), 0);
  paintSpeed();
}
// Each song's own balance, width, swap and volume (songsound.js), synced like edits.
const SS = createSongSound({
  chain, decks, store, esc, LANG, haptic,
  // Auto: the desktop's own decoder (both channels, off the window's thread), or the browser's and a worker.
  // A main process older than this page (running since before an update, see
  // deskMissing) has no song:auto yet: the window measures the song itself.
  analyse: async (t) => {
    const src = DESK?.autoSong && songSrc(t);
    if (src) { try { return await DESK.autoSong(src); } catch (err) { if (!deskMissing(err)) throw err; } }
    return autoMeasure(await fileOf(t));
  },
  byId: (id) => S.byId.get(id), putAll: (...a) => putAll(...a), soonSync: () => soonSync(), onSaved: () => renderSide(),
  share: (id, adjust, live) => { if (live && LS.id === id && !LS.touches?.tuned) touch('tuned', id); if (!live) note('sound', id, adjust); return shareSound(id, adjust, live); },
});
// Sound that has not started yet (a found song the home is still fetching, a stream
// catching up) shows itself: a ring around the play buttons and on the song's row,
// and a breathing progress bar, so a tap never seems to do nothing.
const starting = (on) => { $('#app').classList.toggle('starting', on); $$('.pb.play, .np-ctl .pb').forEach((b) => b.toggleAttribute('aria-busy', on)); };
// Only a song on its way to playing shows the ring; one readied paused (the last song at a start) does not.
onAudio('loadstart', () => { if (!audio.paused) starting(true); });
onAudio('waiting', () => { if (!audio.paused) starting(true); });
for (const ev of ['playing', 'error', 'pause', 'emptied']) onAudio(ev, () => starting(false));
onAudio('canplay', () => { if (audio.paused) starting(false); });
const deckUrls = new Map();
/** Points a deck at a song: its file, its blob, or the stream from home. `fx`: the speed and reverb it starts at. */
function cue(deck, song, fx = SPEED.fxOf(song.id)) {
  const t = asPlayed(song);
  deck.dataset.id = t.id;
  SS.cue(deck, song);
  soundAt(deck, fx, 0);
  if (deckUrls.has(deck)) URL.revokeObjectURL(deckUrls.get(deck));
  deckUrls.delete(deck);
  // Songs from home stream with CORS, or the sound chain would hear silence.
  const own = t.path ? DESK.fileUrl(t.path) : '';
  deck.crossOrigin = (own && !own.startsWith('still-file:')) || t.blob ? null : 'anonymous';
  // What it really plays from (the player's source line, the keep pass waiting for the line): what is loaded, not what the library says now.
  deck.dataset.from = '';
  if (own) deck.src = own;
  else if (t.blob) { const u = URL.createObjectURL(t.blob); deckUrls.set(deck, u); deck.src = u; }
  else if (t.web && home.connected) deck.src = home.previewUrl(sidOf(t));
  else if (home.connected) deck.src = home.songUrl(t.id);
  else return;
  deck.dataset.from = SP.fromOf(t);
}
const current = () => S.byId.get(S.queue[S.qi]);
/** Where the playing song comes from, as its deck really loaded it ('here', 'home', 'preview'), or null. */
const fromNow = (t) => (t && !remote() && audio.dataset.id === t.id ? audio.dataset.from || null : null);
/** A preview's music source, by name. */
const sourceName = (t) => (WEB.sources || []).find((x) => (t.source && x.id === t.source) || x.prefix === t.id.slice(0, t.id.indexOf(':')))?.name || '';
/** One quiet line: on this computer, streaming from home, or a preview from its source. */
function sourceLine(t) {
  const f = fromNow(t);
  return f === 'here' ? KEEP.onHere : f === 'home' ? KEEP.streams(homeName()) : f === 'preview' ? KEEP.preview(sourceName(t)) : '';
}

/* Where a song plays from is its own, not the queue's. S.ctx names the list the
   queue was started from; songs that joined later (Play next, a song tapped in
   Similar in your library or in search) and autoplay's picks are not from it, so
   the panel never says a song plays from a playlist it is not in. */
/** A song joining the queue from outside its list (one already in the list stays the list's). */
function join(id) {
  if (!S.queue.slice(0, Math.min(S.autoFrom, S.queue.length)).includes(id)) S.joined.add(id);
}
/** True when the song at queue place `i` came from the list the queue plays from. */
function fromCtx(i = S.qi) {
  const id = S.queue[i];
  if (!S.ctx || !id || i >= S.autoFrom) return false;
  const [kind, ...rest] = (S.ctx.key || '').split(':');
  // A playlist names only its own songs, whatever joined the queue.
  if (kind === 'playlist') { const pl = S.playlists.find((p) => p.id === rest.join(':')); return !!pl && resolve(pl).some((r) => r.track?.id === id); }
  return !S.joined.has(id);
}

/** The key of the list the current song really plays from, else null: what every "this list is playing" mark follows. */
const playingFrom = () => (fromCtx() ? S.ctx.key || null : null);
/** Sidebar rows: the bars sit on the list the song really comes from, and only there. */
function markLists() {
  const pk = playingFrom();
  $$('.li[data-key]').forEach((el) => el.classList.toggle('playing', !!pk && el.dataset.key === pk));
  barsWatch();
}

/* Every place in the queue has its own token (docs/connect-queue.md), so another device can say
   "this copy of that song, after that one" and mean exactly one place, even with a song in the
   queue twice. ENT.ids lines up with ENT.q, the queue as it was when they were last lined up.
   A change made without the helpers below (a new list, a refill, shuffle) is lined up again on
   the next look: each song keeps its tokens in order, a song new to the queue gets a new one.
   The helpers move a token with its exact place, which matters only for a song in it twice. */
const ENT = { ids: [], q: [] };
const newToken = () => crypto.randomUUID?.() || `t${Date.now().toString(36)}${Math.random().toString(36).slice(2, 12)}`;
const goodTokens = (ids, n) => Array.isArray(ids) && ids.length === n && ids.every((x) => typeof x === 'string' && /^[\w-]{4,64}$/.test(x)) && new Set(ids).size === n;
/** The tokens of the queue's places, in queue order. */
function entries() {
  const q = S.queue;
  if (ENT.q.length === q.length && ENT.q.every((id, i) => id === q[i])) return ENT.ids;
  const pool = new Map();
  ENT.q.forEach((id, i) => { if (!pool.has(id)) pool.set(id, []); pool.get(id).push(ENT.ids[i]); });
  ENT.ids = q.map((id) => pool.get(id)?.shift() || newToken());
  ENT.q = q.slice();
  return ENT.ids;
}
/** Puts song `id` in the queue at place `at`, with its own token (`tok`: one given by another device). */
function qInsert(at, id, tok = newToken()) {
  entries();
  S.queue.splice(at, 0, id);
  ENT.ids.splice(at, 0, tok);
  ENT.q = S.queue.slice();
  return tok;
}
/** Takes the song at place `at` out of the queue, with its token. */
function qRemove(at) {
  entries();
  S.queue.splice(at, 1);
  const [tok] = ENT.ids.splice(at, 1);
  ENT.q = S.queue.slice();
  return tok;
}
/** The next song is planned again (a queue changed under the crossfade). */
function replanNext() { XF.key = null; clearTimeout(XF.timer); XF.timer = 0; }

/* Starting something new while songs you added still wait (December 2026, as Apple Music
   asks): a small question where you clicked, Clear queue or Keep queue; anything else (Escape, a
   click elsewhere) starts nothing. Kept songs play right after the new first song. Only for a
   click or key here (user activation): another device's command never asks. */
/** The last thing touched was a key, not the pointer: a menu opened now has its first row ready. */
let keysLast = false;
document.addEventListener('keydown', () => { keysLast = true; }, true);
const POINT = { x: innerWidth / 2, y: innerHeight / 2, at: 0 };
document.addEventListener('pointerdown', (e) => { keysLast = false; Object.assign(POINT, { x: e.clientX, y: e.clientY, at: Date.now() }); }, true);
/** Songs you added (Play next, Add to queue) that have not played yet, in order. */
const addedAhead = () => S.queue.slice(S.qi + 1, Math.min(S.autoFrom, S.queue.length)).filter((id) => S.joined?.has(id));
function playQueue(ids, start = 0, ctx = null, chosen = false, keep = null) {
  const added = keep === null && current() && navigator.userActivation?.isActive ? addedAhead() : [];
  if (added.length) {
    const near = Date.now() - POINT.at < 5000;
    setTimeout(() => openMenu(near ? POINT.x : innerWidth / 2, near ? POINT.y : innerHeight / 3, [
      { head: T.keepAsk(added.length) },
      { label: T.clearQueue, icon: 'close', run: () => playQueue(ids, start, ctx, chosen, false) },
      { label: T.keepQueue, icon: 'add-to-queue', run: () => playQueue(ids, start, ctx, chosen, true) },
    ]), 0);
    return;
  }
  const kept = keep ? addedAhead() : [];
  notePlayed(ctx);
  S.queue = ids.slice();
  S.order = null;
  S.ctx = ctx;
  S.joined = new Set();
  S.autoFrom = Infinity;
  S.autoSaid = false;
  // A new queue: what was held or taken out in the old one is free again; songs you keep are your own queue.
  PLAN.held.clear();
  PLAN.mine.clear();
  PLAN.removed.clear();
  S.ownQueued = !!kept.length;
  if (S.shuffle) {
    // A song chosen to start plays first; the shuffle button (start -1) lets the round choose.
    S.queue = shuffleOrder(S.queue, start >= 0 ? S.queue[start] : null);
    start = 0;
  }
  start = Math.max(0, start);
  if (kept.length) { S.queue.splice(start + 1, 0, ...kept); for (const id of kept) S.joined.add(id); }
  soundedAs();
  SPEED.newQueue();
  loadAt(start, true, chosen || (ids.length === 1 && ctx?.key !== 'freeplay'), true);
}

/** Shuffled, with one artist's songs spread apart when that can be done. */
function shuffleInPlace(a) {
  for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; }
  return spreadArtists(a, (id) => S.byId.get(id)?.artist);
}

/** `fresh`: a new list, which starts at its own speed; a skip while playing glides there with Smooth FX. */
function loadAt(i, autoplay, chosen = false, fresh = false) {
  const t = S.byId.get(S.queue[i]);
  if (!t) return;
  const glides = SPEED.glides && autoplay && !fresh && sounding();
  GLIDER.stop();
  S.qi = i;
  XF.key = null;
  clearTimeout(XF.timer); XF.timer = 0;
  chain.reset();
  chain.set('trackPeak', t.peakDb ?? null, 0);
  chain.set('trackDb', t.loud ?? null, 0);
  cue(audio, t, glides ? fxAt(audio) : undefined);
  if (glides) audio.addEventListener('playing', () => {
    const g = current() === t && !GLIDER.glide && songGlide(SPEED.glides, fxAt(audio), SPEED.fxOf(t.id), performance.now());
    if (g) GLIDER.start(g, [audio]);
  }, { once: true });
  RETRY.id = null;
  clearTimeout(RETRY.timer);
  if (autoplay) chain.play().catch(async (err) => {
    if (stopped(err)) return;
    if (fromHome(t) || await homeInstead(t)) return retrySoon(t, true, 0);
    failed(t.path && !(await DESK.exists(t.path)) ? T.fileGone(t.title) : T.cantPlay(t.title));
  });
  arrived(t, chosen);
}
/* A song that streams from home and could not load (December 2026: home was
   being redeployed, the song stayed silent and its cover broke): it tries
   again by itself, after 1, 2, 4, 8 and then every 15 s for two minutes, from
   where it was, playing again if it was meant to. The ring on the play button
   says it is on its way; one quiet toast says home is away. Another song ends
   the waiting. */
const RETRY = { id: null, n: 0, timer: 0, at: 0, play: false, since: 0 };
const fromHome = (song) => { const t = asPlayed(song); return !!t && !t.path && !t.blob; };
function retrySoon(t, play, at) {
  if (current() !== t) return;
  clearTimeout(RETRY.timer);
  if (RETRY.id !== t.id) Object.assign(RETRY, { id: t.id, n: 0, since: Date.now() });
  RETRY.play = play;
  RETRY.at = at || RETRY.at || 0;
  if (Date.now() - RETRY.since > 120000) { RETRY.id = null; starting(false); return failed(T.cantPlay(t.title)); }
  if (RETRY.n === 1) failed(T.homeRetry);
  if (play) starting(true);
  RETRY.timer = setTimeout(() => {
    if (current() !== t || RETRY.id !== t.id) return;
    RETRY.n++;
    cue(audio, t);
    if (RETRY.at) audio.addEventListener('loadedmetadata', () => { if (current() === t) audio.currentTime = Math.min(RETRY.at, (audio.duration || RETRY.at) - 1); }, { once: true });
    audio.addEventListener('playing', () => { if (RETRY.id === t.id) RETRY.id = null; }, { once: true });
    if (RETRY.play) chain.play().catch((err) => { if (!stopped(err)) retrySoon(t, true); });
    else audio.addEventListener('error', () => retrySoon(t, false), { once: true });
  }, !RETRY.n && COPY_AWAY.has(t.id) ? 0 : Math.min(15000, 1000 * 2 ** RETRY.n)); // its first try at home: at once
}
// A stream that breaks off mid song (home gone away): the same, from where it stopped. So does a copy whose drive went.
onAudio('error', async () => {
  const t = current(), play = !audio.paused, at = audio.currentTime;
  if (!(fromHome(t) || await homeInstead(t)) || RETRY.id === t.id) return;
  retrySoon(t, play, at);
});
// The next song waits on the spare deck: with its copy away it waits there from home, at the blend's place in it.
for (const deck of decks) deck.addEventListener('error', async () => {
  const t = deck === audio ? null : S.byId.get(deck.dataset.id);
  if (!t || !(await homeInstead(t)) || deck === audio || deck.dataset.id !== t.id) return;
  if (XF.id !== t.id || XF.key !== `${S.qi}:${current()?.id}`) return;
  cue(deck, t, fxAt(deck));
  if (XF.plan?.offset) deck.currentTime = XF.plan.offset;
});
/** What follows every song change, cut or crossfade. */
function arrived(t, chosen = false) {
  // Every start is planned anew: a song that repeats keeps its place and its name.
  XF.seek = XF.key = null;
  // Another device's speed was for the song that came from there.
  if (SPEED.held !== t.id) { soundedAs(); SPEED.hold(null); }
  paintSpeed();
  noteListen(t, chosen);
  if (HIT.last !== t.id) { HIT.before = HIT.last; HIT.last = t.id; }
  hitNextUp(t);
  // Said once, when the first autoplay song starts (they are queued earlier for the crossfade).
  if (S.qi >= S.autoFrom && !S.autoSaid) { S.autoSaid = true; toast(T.autoplayed); }
  // Measured now if it never was: it can be turned down at once. It is turned up only
  // from its next start (with its peak known), never in the middle of a song.
  if ((t.loud == null || needsPeak(t)) && (store.get('level', true) || boostsAdjust(t.adjust))) measureTrack(t).then(() => { if (current() === t) { chain.set('trackDb', t.loud ?? null); paintLevel(); } });
  paintLevel();
  // The next found song in line is fetched now, so it starts at once too.
  for (const k of [1, 2]) { const after = S.byId.get(S.queue[S.qi + k]); if (after?.web) warmFound(sidOf(after)); }
  // This song and the next are measured early, so the crossfade is planned well before the end.
  // The next one's peak too, so it can be turned up from its first second.
  if (crossfades() || store.get('level', true)) setTimeout(() => { if (current() !== t) return; measureTrack(t); const nx = S.byId.get(S.queue[S.qi + 1]); if (nx) measureTrack(nx); }, 3000);
  if (!t.web) {
    S.history = [t.id, ...S.history.filter((id) => id !== t.id)].slice(0, 60);
    store.set('history', S.history);
  }
  updateNow();
}

function toggle(at) {
  if (pressedBefore(at)) return;
  // Another device holds the music: while it plays, this pauses it there; when it
  // is paused, the music starts here (the device menu sends it elsewhere).
  if (remote()) return C.session.playing ? tell('pause') : takeHere();
  if (!current()) {
    if (S.tracks.length) playQueue(S.tracks.map((t) => t.id), 0, { name: T.all, key: 'all' });
    return;
  }
  if (audio.paused || chain.pausing) chain.play().catch(async (err) => { if (stopped(err)) return; if (fromHome(current()) || await homeInstead(current())) return retrySoon(current(), true, audio.currentTime); failed(T.cantPlay(current().title)); });
  else chain.pause();
  updatePlaying();
  // Other devices hear it at the press, not when the soft pause has faded out (half a second later),
  // and a play pressed inside that fade (no new playing event) is heard too.
  if (mine()) connectReport({ force: true });
}
/** A play() that a pause or the next song cut short: nothing went wrong. */
const stopped = (err) => err?.name === 'AbortError';
/* A press made before the last play or pause was on screen (the window was busy
   and the press waited) was meant for the state before, which it already got:
   two such presses would undo each other, so the later one does nothing. */
let pressedAt = -1;
function pressedBefore(at) {
  // On the page's own clock: a key from the desktop says when it was pressed (wall clock).
  const e = window.event;
  const when = at ? performance.now() - Math.max(0, Date.now() - at) : e?.timeStamp || 0;
  if (when && when < pressedAt) return true;
  pressedAt = performance.now() + 60; // about when the change is on screen
  return false;
}
/* How each song is listened to on this device: [plays, skips, last played].
   A song heard past half (or a minute) is a play; one left within its first
   30 s (or first half, if shorter) is a skip. Radio and autoplay use it, and
   songs skipped this session steer the rest of a radio away from them. */
const STATS = store.get('stats', {});
const LS = { id: null, heard: 0 };
let statsTimer = 0;
S.skipped = [];
/* A skip is not always a no (December 2026: "sometimes skipping a song doesn't mean I don't
   like it, sometimes it means I just listened to this often or I already know the song and I'm
   trying to find new songs right now"). A song you know (liked, played three times, or played in
   the last three days) skipped early only rests: it waits a few days and says nothing against
   your taste, its sound or its artist. Three such skips within a month with no full listen between
   them do count as skips: then it is no longer only worn out. Two of them within ten minutes mean
   you are looking for something new: for the next half hour radio, autoplay and Freeplay lean to
   songs you barely know (EXPLORE), and what they lined up already is picked again. */
const TIRED = store.get('tired', {}); // id -> [last skip of the known song, such skips since its last full listen]
const KNOWN_DAYS = 3, TIRED_LIMIT = 3, EXPLORE_GAP = 10 * 60000, EXPLORE_FOR = 30 * 60000;
const EXPLORE = { skips: [], until: 0 };
const exploring = () => Date.now() < EXPLORE.until;
const knownSong = (id, st) => isLiked(id) || st[0] >= 3 || (st[0] >= 1 && Date.now() - (st[2] || 0) < KNOWN_DAYS * 864e5);
const taste = (t) => {
  const st = STATS[t.id];
  return { plays: st?.[0] || 0, skips: st?.[1] || 0, last: st?.[2] || 0, liked: isLiked(t.id), tired: TIRED[t.id]?.[0] || 0, listed: listed().has(t.id) };
};
/** The songs in your playlists: not liked and long not heard, they are old gems to Still's picks (sound.js kindOf). */
const LISTED = { set: new Set(), at: -1e9, key: '' };
function listed() {
  // Looked through again at most every ten seconds, and only when a list or the library changed.
  if (performance.now() - LISTED.at < 10000) return LISTED.set;
  LISTED.at = performance.now();
  const key = `${S.tracks.length}|${S.playlists.map((p) => `${p.id}:${p.items.length}`).join()}`;
  if (key !== LISTED.key) {
    LISTED.key = key;
    LISTED.set = new Set(S.playlists.flatMap((p) => resolve(p).map((r) => r.track?.id)).filter(Boolean));
  }
  return LISTED.set;
}
const extras = pluginExtras({ home, store, root: document.documentElement, learning: () => rec.enabled,
  changed: () => rec.refresh(), failed: () => failed(T.savedSoundsFailed) });
const rec = forYou({ store, home, mixJob, context: extras.matches, tracks: () => S.tracks, taste, kept: x => !!mineOf(x), vibes: () => S.sound.mixes,
  // The shared profile (docs/profile-sync.md): this installation's Connect id and name, and the
  // mood words from home when this computer has not worked them out itself.
  device: () => ({ id: ME, name: C.name || 'Computer' }), finds: !!DESK, sounds: (t) => vibesOf(t),
  words: { needed: () => store.get('vibe-words')?.sig !== vibeSig(), accept: acceptVibeWords },
  changed() {
    if (['', '#/', '#/home'].includes(location.hash) || location.hash.startsWith('#/settings')) render();
  },
});
const radioOpts = () => ({ taste, explore: exploring(), affinity: rec.scores, avoid: S.skipped.filter(x => Date.now() - x.at < 1800000).map(x => S.byId.get(x.id)) });
/* Shuffle that remembers and goosebumps (app/shuffle.js, docs/shuffle-memory.md). MEM is what this
   device knows: when songs last played (any device), when each list's round began, the moments
   that gave goosebumps. MEM_OUT is what home has not had yet; it goes with the next sync. */
const MEM = store.get('shuffle-mem', { played: {}, rounds: {}, hits: {} });
const MEM_OUT = store.get('shuffle-mem-out', { played: {}, rounds: {}, hits: {} });
let memTimer = 0;
function memSave(now = false) {
  clearTimeout(memTimer);
  const go = () => { store.set('shuffle-mem', MEM); store.set('shuffle-mem-out', MEM_OUT); };
  if (now) go(); else memTimer = setTimeout(go, 1500);
}
const memId = (id) => typeof id === 'string' && /^[\w-]{4,64}$/.test(id);
/** When each song last played: shared times, and this device's own plays from before the memory. */
function playedTimes() {
  const m = { ...MEM.played };
  for (const [id, st] of Object.entries(STATS)) if ((st[2] || 0) > (m[id] || 0)) m[id] = st[2];
  return m;
}
const hitsOn = () => Object.entries(MEM.hits).filter(([, h]) => h.on).map(([k]) => hitOf(k));
/** What your goosebumps moments teach the picks (goosebumps.js): each with the songs that led to it. A moment
    from before those were kept takes them from what was heard here just before it, else only its first song. */
const HEARD_TO = new Map();
function moments() {
  let ends = null;
  return Object.entries(MEM.hits).filter(([k, h]) => h.on && S.byId.get(hitOf(k).to)?.v).sort(([, a], [, b]) => b.at - a.at).slice(0, 200).map(([k, h]) => {
    const { from, to } = hitOf(k);
    if (h.path) return { to, path: h.path };
    const key = `${k}@${h.at}`;
    if (!HEARD_TO.has(key)) {
      ends ||= rec.profile.ends();
      const before = session(ends.filter((e) => e.at < h.at && e.id !== to), h.at);
      HEARD_TO.set(key, before.at(-1)?.id === from ? pathOf(before, to) : from ? [`h:${from}`] : []);
    }
    return { to, path: HEARD_TO.get(key) };
  }).filter((m) => m.path.length);
}
/** A song heard for a few seconds counts as played (a skip too: it had its turn this round). */
function markPlayed(id) {
  const t = S.byId.get(id);
  if (!memId(id) || !t || t.preview || t.web) return;
  MEM.played[id] = MEM_OUT.played[id] = Date.now();
  memSave();
}
/** The order a shuffled queue plays in: the list's round goes on where it left off. */
function shuffleOrder(ids, first = null) {
  const spread = (a) => spreadArtists(a, (id) => S.byId.get(id)?.artist);
  if (!store.get('shuffle-memory', true)) {
    const rest = ids.slice();
    if (first != null) rest.splice(rest.indexOf(first), 1);
    shuffleInPlace(rest);
    return first == null ? rest : [first, ...rest];
  }
  const key = S.ctx?.key || '';
  const was = (key && MEM.rounds[key]) || 0;
  const { order, roundAt } = smartShuffle(ids, { played: playedTimes(), roundAt: was, hits: hitsOn(), first, spread });
  if (key && roundAt !== was && key.length <= 300) { MEM.rounds[key] = MEM_OUT.rounds[key] = roundAt; memSave(); }
  return order;
}
/* The goosebumps button (Settings, Playback): the song before and the one playing now are kept as a
   moment. Pressed again, the moment is taken back. It also counts as a save for what you like. */
// undo: per moment, what takes its save back (two moments close together each undo their own).
const HIT = { before: null, last: null, undo: new Map() };
const hitHere = () => store.get('hits-button', true);
function momentNow() {
  const t = current();
  if (!t || !memId(t.id) || t.preview || t.web) return null;
  // Another device plays: the song before is the one before it in that device's queue.
  const from = remote() ? S.queue[S.qi - 1] : HIT.last === t.id ? HIT.before : HIT.last;
  return { t, from: memId(from) && from !== t.id && S.byId.get(from) ? from : null };
}
function paintHit() {
  const show = hitHere();
  const m = show ? momentNow() : null;
  const on = !!(m && MEM.hits[hitKey(m.from, m.t.id)]?.on);
  for (const b of $$('#pHit, #npHit')) {
    b.hidden = !show;
    b.disabled = !m; // a song only listened to has no moment to keep
    b.setAttribute('aria-pressed', on);
    b.querySelector('use').setAttribute('href', on ? '#i-star-filled' : '#i-star');
  }
  $('#np')?.classList.toggle('hits', show);
}
function setHit(key, on) {
  // The songs that led to it go along: the picks learn from the whole way there, not only the pair.
  const { from, to } = hitOf(key), way = on ? pathOf(moodEvents(), to) : [];
  if (from && way.length && way.at(-1).slice(2) !== from) way.push(`h:${from}`);
  const path = way.length ? way.slice(-PATH) : from ? [`h:${from}`] : null;
  MEM.hits[key] = MEM_OUT.hits[key] = { on, at: Date.now(), ...(on && path ? { path } : {}) };
  memSave(true);
  paintHit();
  planSoon(600);
  soonSync();
}
function toggleHit() {
  const m = momentNow();
  if (!m) return;
  const key = hitKey(m.from, m.t.id);
  const on = !MEM.hits[key]?.on;
  setHit(key, on);
  const takeBack = () => { HIT.undo.get(key)?.(); HIT.undo.delete(key); };
  if (!on) { takeBack(); return; }
  HIT.undo.set(key, noteSave(m.t.id, null));
  const before = m.from && S.byId.get(m.from);
  toast(before ? T.hitSaved(before.title, m.t.title) : T.hitSavedOne(m.t.title), { label: T.undo, run: () => { setHit(key, false); takeBack(); } });
}
/** Autoplay, a radio or Freeplay: a moment's second song plays right after its first. Your own lists keep their order. */
function hitNextUp(t) {
  if (S.shuffle || remote() || addedAhead().length) return;
  const key = S.ctx?.key || '';
  if (!(key === 'freeplay' || key.startsWith('radio:') || S.qi + 1 >= S.autoFrom)) return;
  const have = (id) => { const x = S.byId.get(id); return !!x && !x.preview && !isArchived(id); };
  const to = hitAfter(t.id, hitsOn(), { played: playedTimes(), have, skip: new Set(S.queue.slice(0, S.qi + 2)) });
  if (!to) return;
  const j = S.queue.indexOf(to, S.qi + 1);
  if (j > S.qi) qRemove(j);
  PLAN.held.add(qInsert(S.qi + 1, to));
  replanNext();
  renderSide();
}
/* Every touch says something (app/signals.js, docs/signals.md; December 2026: "every micro
   interaction of the user can mean things"). What you do while a song plays is counted on its listen
   (LS.touches) and goes into its one event at the end, with a strength. Everything is written into the
   diary (diary.js), on this device and only while Learn what I like is on. SIG.log is the part of it
   that is learned from: which touches mean something for you, and how often a pick was let run. */
const DIARY = createDiary({ on: () => rec.enabled });
const SIG = { log: [], trust: {}, timer: 0, vol: null, volTimer: 0, seek: null, seekTimer: 0, fx: {}, fxTimer: 0, set: new Map() };
/** One touch into the diary: what it was, the song it was about (else the playing one), a few plain values. */
const note = (kind, id = current()?.id, x = null) => DIARY.note(kind, id || null, x);
(async () => {
  await DIARY.tidy();
  if (!rec.enabled) return;
  const old = await DIARY.since(Date.now() - LOG_DAYS * 864e5, LEARNED);
  // What happened while the diary opened is in both.
  const first = SIG.log[0]?.[0] ?? Infinity;
  SIG.log = [...old.filter((r) => r[0] < first), ...SIG.log].slice(-LOG_KEPT);
  SIG.trust = trustOf(SIG.log);
})().catch((err) => console.warn('diary', err));
addEventListener('pagehide', () => { if (FITS.settle(LS.id, LS.heard, S.byId.get(LS.id)?.duration)) SETTINGS?.paint(); DIARY.flush(); });
function sigLog(kind, id, x) {
  if (!rec.enabled) return;
  note(kind, id, x);
  SIG.log = logged(SIG.log, x === undefined ? [Date.now(), kind, id] : [Date.now(), kind, id, x]);
  clearTimeout(SIG.timer);
  SIG.timer = setTimeout(() => { SIG.trust = trustOf(SIG.log); }, 2000);
}
/** Learning was turned off: the diary and what fits which song go with it. */
function sigForget() { clearTimeout(SIG.timer); SIG.log = []; SIG.trust = {}; DIARY.forget(); FITS.forget(); speedChanged(); }
/** The speed or the reverb settled (0.9 s) after a hand on it: one touch, from where it began. */
function fxTouched(key, id, was, to) {
  SIG.fx[key] ||= { id, was };
  SIG.fx[key].to = to;
  clearTimeout(SIG.fxTimer);
  SIG.fxTimer = setTimeout(() => {
    const all = SIG.fx;
    SIG.fx = {};
    for (const [k, m] of Object.entries(all)) {
      if (Math.abs(m.to - m.was) < .005) continue;
      sigLog(k === 's' ? 'speed' : 'reverb', m.id, [+m.was.toFixed(2), +m.to.toFixed(2)]);
      // Making it fit is care for the song; putting it back to how it was recorded is none.
      if (m.to !== (k === 's' ? 1 : 0) && LS.id === m.id && !LS.touches?.tuned) touch('tuned', m.id);
    }
  }, 900);
}
/** A setting of the sound or the player changed by hand: once it rests. */
settingHeard = (key, value) => {
  clearTimeout(SIG.set.get(key));
  SIG.set.set(key, setTimeout(() => { SIG.set.delete(key); note('setting', undefined, [key, value]); }, 900));
};
/** You did something while `id` plays here. Both continuations are worked out again with it. */
function touch(kind, id = LS.id) {
  // Not about the playing song: written down, it says nothing about the moment.
  if (!id || LS.id !== id || LS.moodDone || remote()) return note(kind, id);
  (LS.touches ||= {})[kind] = (LS.touches[kind] || 0) + 1;
  sigLog(kind, id);
  planSoon(600);
}
/** Taken back (Undo, or the button pressed again). */
function untouch(kind, id = LS.id) {
  note('undo', id, kind);
  if (LS.id === id && LS.touches?.[kind]) { LS.touches[kind]--; planSoon(600); }
}
/** A song that did not play was turned down: jumped over in Up next, or taken out of it. */
function passedOver(id, w, kind) {
  const t = S.byId.get(id);
  if (!t || t.web || t.preview) return;
  MOOD.events = addEvent(moodEvents(), { id, how: 'skipped', w });
  sigLog(kind, id);
  store.set('mood', { events: MOOD.events, alive: MOOD.alive });
}
/** The place in the song moved by hand (a drag counts once, from where it began). */
onAudio('seeking', () => {
  if (LS.id === audio.dataset.id && RETRY.id !== LS.id && LS.heard > 1) {
    SIG.seek ||= { id: LS.id, from: LS.position ?? LS.lastAt ?? 0 };
    clearTimeout(SIG.seekTimer);
    SIG.seekTimer = setTimeout(() => {
      const was = SIG.seek;
      SIG.seek = null;
      if (!was || LS.id !== was.id || audio.dataset.id !== was.id) return;
      const kind = seekKind(was.from, audio.currentTime, audio.duration, LS.heard);
      if (kind === 'ahead') LS.aheadAt = LS.heard;
      note('seek', was.id, [Math.round(was.from), Math.round(audio.currentTime)]);
      if (kind) touch(kind);
    }, 500);
  }
  LS.position = null;
  LS.sought = true;
});
/** The volume settled after a change by hand: clearly up or down says something about the song. */
function volTouched(before) {
  SIG.vol ??= before;
  clearTimeout(SIG.volTimer);
  SIG.volTimer = setTimeout(() => {
    const from = SIG.vol, to = volNow();
    SIG.vol = null;
    if (from !== to) note('volume', undefined, [+from.toFixed(2), +to.toFixed(2)]);
    if (!from || !to || audio.paused || !(LS.heard > 1)) return; // muted, or nothing playing yet
    if (to - from >= .08) touch('louder'); else if (from - to >= .12) touch('softer');
  }, 900);
}
/* A pause of a few minutes ends the session (December 2026: "dann heißt es einfach nur, ich
   habe pausiert"): whatever comes after it, another song started or this one skipped, says
   nothing against the paused song, so its early end is no skip. Heard long enough it still
   counts as a play. */
const REST = 3 * 60000;
onAudio('pause', () => { if (LS.id === audio.dataset.id && !audio.ended) { LS.pausedAt = Date.now(); note('paused', LS.id, Math.round(audio.currentTime)); } });
onAudio('play', () => { if (LS.pausedAt) note('resumed', LS.id, Math.round((Date.now() - LS.pausedAt) / 1000)); if (LS.pausedAt && Date.now() - LS.pausedAt >= REST) { LS.rested = true; planSoon(0); } LS.pausedAt = 0; });
onAudio('pause', () => { MOOD.alive = Date.now(); store.set('mood', { events: MOOD.events, alive: MOOD.alive }); });
onAudio('error', () => { if (audio.dataset.id === LS.id) LS.failed = true; });
onAudio('timeupdate', () => {
  if (LS.id !== audio.dataset.id) return;
  if (LS.position != null) LS.heard += elapsed(LS.position, audio.currentTime, audio.seeking);
  LS.position = LS.lastAt = audio.currentTime;
  if (!audio.paused) MOOD.alive = Date.now();
  if (!LS.marked && LS.heard >= 3) { LS.marked = true; markPlayed(LS.id); }
  if (!audio.error && LS.heard > 0) LS.failed = false;
});
/** The touches the long term profile does not hear another way (a like, a save, less are recorded there themselves). */
const QUIET = ['again', 'replay', 'louder', 'look', 'tuned', 'repeat'];
const quietTouches = (t) => Object.fromEntries(QUIET.filter((k) => t?.[k]).map((k) => [k, t[k]]));
function finishListen() {
  const was = S.byId.get(LS.id);
  if (!was) return;
  const d = was.duration || 0;
  const saved = LS.saved || (isLiked(was.id) && !LS.liked);
  const rested = LS.rested || (LS.pausedAt && Date.now() - LS.pausedAt >= REST);
  moodListen(was, { duration: d, saved, rested });
  if (LS.heard > .5) FITS.ended(was.id, { heard: LS.heard, duration: d, ran: d > 0 && LS.heard >= d * .66 && !LS.away, from: LS.from, again: current()?.id === was.id });
  if (LS.failed || LS.away || LS.heard <= .5) return;
  const st = (STATS[was.id] ||= [0, 0, 0]);
  // Left behind after a long pause, short of a play: not counted at all.
  if (rested && LS.heard < Math.min(60, (d || 120) * .5)) return;
  if (LS.chosen && LS.heard >= Math.min(30, (d || 60) * .5)) S.skipped = [];
  const now = Date.now(), early = !saved && !LS.sought && !LS.back && LS.heard < Math.min(30, (d || 60) * .5);
  const tired = TIRED[was.id], times = tired && now - tired[0] < 30 * 864e5 ? tired[1] + 1 : 1;
  const known = early && knownSong(was.id, st) && times < TIRED_LIMIT;
  rec.profile.record('listen', was.id, { ...LS, duration:d, saved, known, touch: touched(quietTouches(LS.touches), SIG.trust) });
  if (LS.heard >= Math.min(60, (d || 120) * .5)) { st[0]++; st[2] = now; if (TIRED[was.id]) { delete TIRED[was.id]; store.set('tired', TIRED); } }
  else if (known) {
    TIRED[was.id] = [now, times];
    store.set('tired', TIRED);
    // Rule 3 (docs/mood.md): looking for something new only when the song fitted the moment.
    if (LS.fitted !== false) knownSkip(now);
  } else if (early) {
    if (TIRED[was.id]) { delete TIRED[was.id]; store.set('tired', TIRED); }
    st[1]++;
    S.skipped.push({ id:was.id, at:Date.now() });
    S.skipped = S.skipped.slice(-8);
  }
  rec.refresh();
  clearTimeout(statsTimer);
  statsTimer = setTimeout(() => store.set('stats', STATS), 2000);
}
/** A known song skipped: the second within ten minutes starts (or a further one keeps) a half hour of new songs. */
function knownSkip(now) {
  EXPLORE.skips = [...EXPLORE.skips.filter((at) => now - at < EXPLORE_GAP), now];
  if (EXPLORE.skips.length < 2) return;
  const was = exploring();
  EXPLORE.until = now + EXPLORE_FOR;
  if (was) return;
  planSoon(0);
  toast(T.exploring, { label: T.undo, run: () => { EXPLORE.until = 0; EXPLORE.skips = []; planSoon(0); } });
}
/* The mood of this listening session (docs/mood.md; December 2026, after a drive: a calm stretch he
   had queued ended in an aggressive song, it was skipped and the next one was just as aggressive, "das
   darf nie passieren"). What happened since you started listening, newest last, { id, how, at }: a song
   you chose (a tap, your queue, a radio's start) is picked, one Still chose that you let play is heard,
   one left early is skipped (a song you like or know too: right now it was the wrong one). Kept in
   memory and over a restart for the length of a session (45 minutes without music end it); never a
   profile, a label or a setting. */
// opening: the earlier session Freeplay begins like, in memory only.
const MOOD = { events: [], alive: 0, opening: null };
{
  const m = store.get('mood', null);
  if (Array.isArray(m?.events) && Date.now() - (m.alive || 0) < SESSION_GAP) Object.assign(MOOD, { events: m.events, alive: m.alive });
}
/** The session's events now: none once 45 minutes passed without music (here or on the device that plays). */
function moodEvents() {
  const alive = !audio.paused ? Date.now() : MOOD.alive;
  return Date.now() - alive >= SESSION_GAP ? [] : session(MOOD.events, alive);
}
/** What the listen in LS says about the moment if it ended now: { how, w } or null (signals.js). */
const listenEnd = (o) => endWith({ ...LS, ...o, failed: LS.failed || LS.away, search: searchRun(moodEvents()) }, SIG.trust);
/** What the playing song sounds at and why, kept before a new song or list changes it: its listen is judged by it. */
function soundedAs() { if (LS.id) LS.from ||= SPEED.from(LS.id); }
/** What the end of the listen in LS says about the moment, kept once. */
function moodListen(was, { duration, saved, rested }) {
  if (LS.moodDone || was.web || was.preview) return;
  LS.moodDone = true;
  const end = listenEnd({ duration, saved, rested });
  // How it sounded to the end: volume, speed, reverb, and whether the last two were a hand's, the song's own, a guess ...
  const fx = LS.from ||= SPEED.from(was.id);
  const more = { by: LS.picked ? 'me' : LS.still ? 'still' : 'list', s: Math.round(LS.heard), d: Math.round(duration), v: +volNow().toFixed(2), sp: +fx.s[0].toFixed(2), sf: fx.s[1], rv: +fx.r[0].toFixed(2), rf: fx.r[1] };
  if (!end) { if (LS.heard > .5) note('left', was.id, more); return; }
  const { how, w } = end;
  // Whether a skipped song fitted the mood before it: only then was a known song left because it is known.
  if (how === 'skipped') LS.fitted = fitted(moodEvents(), (id) => S.byId.get(id), was);
  MOOD.events = addEvent(moodEvents(), { id: was.id, how, w, probe: LS.probe });
  sigLog('end', was.id, { how, w, ...more });
  MOOD.alive = Date.now();
  store.set('mood', { events: MOOD.events, alive: MOOD.alive });
}
/** After you add songs (a burst counts once, 0.6 s), what Still picks follows them. */
function moodSoon() {
  S.ownQueued = true;
  planSoon(600);
}
function noteListen(t, chosen = false) {
  // Another song chosen while this one played: it gave way to it, not a plain no.
  LS.other = chosen && !LS.back && LS.id !== t.id;
  finishListen();
  // Back to a song you had skipped: that skip was a slip.
  if (chosen) { const ev = moodEvents(), left = takeBack(ev, t.id); if (left !== ev) { MOOD.events = left; store.set('mood', { events: MOOD.events, alive: MOOD.alive }); } }
  clearTimeout(SIG.seekTimer);
  SIG.seek = null;
  Object.assign(LS, { id:t.id, heard:0, position:0, chosen, failed:false, saved:false, sought:false, pausedAt:0, rested:false, marked:false,
    // For the mood: chosen by you (a tap, your queue, a radio's start), tried by Still as a probe, left with Next, the music gone to another device.
    picked:chosen || S.joined.has(t.id) || PLAN.mine.has(entries()[S.qi]) || S.ctx?.key === 'radio:' + t.id, probe:!!PLAN.probe && entries()[S.qi] === PLAN.probe, byNext:false, away:false, moodDone:false, fitted:null,
    touches:null, from:null, back:false, other:false, aheadAt:0, lastAt:0, still:kindAt(S.qi) === 'pick',
    liked:isLiked(t.id), list:rec.enabled && S.ctx?.key?.startsWith('playlist:') && fromCtx() ? S.ctx.key.slice(9) : null });
  note('start', t.id, { by: LS.picked ? 'me' : LS.still ? 'still' : 'list', from: S.ctx?.key || null, page: placeNow(), sh: S.shuffle ? 1 : 0 });
}
/** The page in sight, without what was typed in search. */
const placeNow = () => (location.hash || '#/').slice(1).replace(/^\/search\/.*$/, '/search').slice(0, 120);
function noteSave(id, list) {
  if (!rec.enabled || !id) return;
  if (LS.id === id) LS.saved = true;
  touch(list ? 'save' : 'hit', id);
  const undo = rec.profile.record('save', id, { list, quick:LS.id === id && LS.heard > .5 && LS.heard <= 30 });
  rec.refresh();
  return () => { undo?.(); untouch(list ? 'save' : 'hit', id); rec.refresh(); };
}
function noteQueue(id) {
  if (!rec.enabled) return;
  rec.profile.record('queue', id);
  rec.refresh();
}
/* What plays next, as a tree (docs/mood.md, rule 5): while a song plays, two continuations are ready,
   one if it is heard and one if it is skipped. The queue (and Up next) shows the first; Next, the
   media keys, a swipe, a command from another device and a skip on the lock screen all come through
   next(), which switches to the second when the song is left early. Both are worked out again
   whenever the queue or the mood changes, on the worker (mix-worker.js, upnext.js) so a pick never
   holds up a frame; the skip path's first song waits loaded on the spare deck. */
// mine and held: places (tokens) you queued by hand, and of Still's songs ones kept where they are.
const PLAN = { timer: 0, due: 0, asked: '', done: '', skip: null, probe: null, mine: new Set(), held: new Set(), removed: new Set(), lib: '', ask: 0 };
/** Autoplay keeps the queue topped up, so Up next never runs dry: under ten songs left, twenty more join. */
const UP_MIN = 10, FREEPLAY_READY = 3, RADIO_AHEAD = 20;
/** The library's big lists: once you queue songs of your own there, what is left follows the mood (rule 7). */
const BIG_LISTS = new Set(['all', 'liked', 'recent']);
function planMode() {
  const key = S.ctx?.key || '';
  if (key === 'freeplay' || key.startsWith('radio:')) return 'picks';
  return (S.shuffle || BIG_LISTS.has(key)) && S.ownQueued ? 'mood' : 'list';
}
/** What the place `i` after the playing song is to the plan (upnext.js): mine, held, list or pick. */
function kindAt(i, mode = planMode()) {
  const tok = entries()[i];
  if (S.joined.has(S.queue[i]) || PLAN.mine.has(tok)) return 'mine';
  if (PLAN.held.has(tok)) return 'held';
  return i >= S.autoFrom || mode === 'picks' ? 'pick' : 'list';
}
const freeplayDeny = () => {
  const blocked = rec.profile.blockedIds();
  return S.tracks.filter((t) => t.preview || t.web || !(isHere(t) || home.connected) || blocked.has(t.id)).map((t) => t.id);
};
const tasteRows = () => S.tracks.map((t) => { const m = taste(t); return m.plays || m.skips || m.last || m.liked || m.tired || m.listed ? [t.id, m.plays, m.skips, m.last, m.liked ? 1 : 0, m.tired, m.listed ? 1 : 0] : null; }).filter(Boolean);
/** The plan's question in plain data. `n`: at most this many of Still's places (a quick answer here). */
function planQuestion(n = null, paths = ['heard', 'skipped'], here = false) {
  const t = current(), mode = planMode();
  const ahead = S.queue.slice(S.qi + 1).map((id, k) => ({ id, kind: kindAt(S.qi + 1 + k, mode) }));
  const picks = ahead.filter((x) => x.kind === 'pick').length;
  const want = S.ctx?.key === 'freeplay' ? FREEPLAY_READY : mode === 'picks' ? Math.max(picks, RADIO_AHEAD)
    : !S.autoplay ? 0 : ahead.length < UP_MIN ? picks + 2 * UP_MIN : picks;
  return {
    events: planEvents(), current: { id: t.id, ...heardWith(), probe: LS.id === t.id && LS.probe },
    ahead, auto: S.autoFrom === Infinity ? -1 : Math.max(0, S.autoFrom - S.qi - 1), mode, want,
    skip: [...PLAN.removed], recent: [...S.queue.slice(Math.max(0, S.qi - 40), S.qi + 1).reverse(), ...S.history.slice(0, 30)],
    deny: S.ctx?.key === 'freeplay' ? freeplayDeny() : [],
    avoid: S.skipped.filter((x) => Date.now() - x.at < 1800000).map((x) => x.id),
    explore: exploring(), hour: new Date().getHours(), now: Date.now(), history: S.history.slice(0, 40), moments: moments(),
    ...(here ? {} : { taste: tasteRows(), affinity: [...(rec.scores || [])] }), n, paths,
  };
}
/** How strongly the playing song counts if you hear it through, with what you did in it so far. */
function heardWith() {
  const here = LS.id === current()?.id;
  return (here && endWith({ heard: 1e4, duration: 1, picked: LS.picked, touches: LS.touches, search: searchRun(moodEvents()) }, SIG.trust)) || { how: here && LS.picked ? 'picked' : 'heard', w: 1 };
}
/** The events the plan reads: a radio starts the mood anew from its song (what came before it is another moment). */
function planEvents() {
  const ev = moodEvents(), key = S.ctx?.key || '';
  // Freeplay's first songs: how an earlier session like this one began, until this one has three of its own.
  if (key === 'freeplay' && ev.length < 3 && MOOD.opening?.length) return [...MOOD.opening, ...ev];
  if (!key.startsWith('radio:')) return ev;
  const seed = key.slice(6);
  if (current()?.id === seed && S.qi === 0) return [];
  const at = ev.map((e) => e.id).lastIndexOf(seed);
  return at >= 0 ? ev.slice(at) : ev;
}
/** Everything the plan depends on: an answer for another state is not used. */
function planSig() {
  const ev = moodEvents(), mode = planMode();
  return [S.qi, entries()[S.qi], S.queue.slice(S.qi + 1, S.qi + 61).join(), S.queue.slice(S.qi + 1, S.qi + 61).map((_, k) => kindAt(S.qi + 1 + k, mode)[0]).join(''),
    S.queue.length, ev.length, ev[ev.length - 1]?.at || 0, Object.values(heardWith()).join(), exploring(), S.shuffle, S.repeat, S.autoplay, S.autoFrom, mode, S.ctx?.key || ''].join('|');
}
/** Plans again soon (a burst of changes counts once); the sooner of two waits wins unless `ms` is a burst's. */
function planSoon(ms = 30) {
  const due = Date.now() + ms;
  if (PLAN.timer && PLAN.due <= due && ms < 600) return;
  clearTimeout(PLAN.timer);
  PLAN.due = due;
  PLAN.timer = setTimeout(() => { PLAN.timer = 0; askPlan(); }, ms);
}
const planHere = () => current() && !remote() && !S.repeat && S.queue.length && S.byId.size;
/** The library as the worker keeps it, sent again when the songs or their sound changed. */
function libraryOut() {
  let nv = 0, ne = 0;
  for (const t of S.tracks) { if (t.v) nv++; if (t.energy != null) ne++; }
  const sig = `${S.tracks.length}|${nv}|${ne}|${PREP.sig.length}|${S.tracks[0]?.id}|${S.tracks.at(-1)?.id}`;
  if (sig === PLAN.lib) return;
  PLAN.lib = sig;
  const { msg, transfer } = packLibrary(S.tracks);
  mixJob({ type: 'pick-library', ...msg }, transfer);
}
async function askPlan() {
  if (!planHere()) return;
  const sig = planSig();
  if (sig === PLAN.done || sig === PLAN.asked) return;
  PLAN.asked = sig;
  const ask = ++PLAN.ask, q = planQuestion();
  if (mixWorker()) libraryOut();
  const r = mixWorker() ? await mixJob({ type: 'plan', q }) : {};
  if (ask !== PLAN.ask) return;
  PLAN.asked = '';
  // No worker: worked out here. The worker failed: the first few places here, and the library goes again.
  if (r.error) PLAN.lib = '';
  const p = r.plan || (!mixWorker() ? runPlan(q, localLib()) : r.error ? runPlan({ ...q, n: FREEPLAY_READY }, localLib()) : null);
  if (p && planSig() === sig) tookPlan(p);
}
function tookPlan(p) {
  // The next song about to blend in (its handover is near): it stays; the plan comes again with the next song.
  const locked = XF.key === `${S.qi}:${current()?.id}` && (XF.timer || (XF.plan && audio.duration - audio.currentTime < 12));
  if (!locked) applyPath(p.heard);
  PLAN.done = planSig();
  PLAN.skip = { sig: PLAN.done, path: p.skipped };
  readySkip();
}
/** Puts a continuation in the queue after the playing song (what the plan gives is the whole rest). */
function applyPath(path) {
  if (!path) return;
  const ahead = path.ahead.filter((id) => S.byId.has(id));
  const was = S.queue.slice(S.qi + 1);
  if (ahead.length === was.length && ahead.every((id, k) => id === was[k])) return;
  S.queue = [...S.queue.slice(0, S.qi + 1), ...ahead];
  if (S.autoFrom > S.qi) S.autoFrom = path.auto >= 0 && path.auto < ahead.length ? S.qi + 1 + path.auto : Infinity;
  const at = path.probe ? ahead.indexOf(path.probe) : -1;
  PLAN.probe = at >= 0 ? entries()[S.qi + 1 + at] : null;
  if (S.queue[S.qi + 1] !== was[0]) replanNext();
  renderSide();
  paintUpNext();
  saveHere(true);
  if (mine()) connectSoon();
}
/** Next, pressed while the song is still early: the skip path. False when the song counts as heard (the queue's next is right). */
function takeSkipPath() {
  const t = current();
  if (!t || !planHere() || LS.id !== t.id) return false;
  const rested = LS.rested || (LS.pausedAt && Date.now() - LS.pausedAt >= REST);
  if (listenEnd({ duration: t.duration || 0, saved: LS.saved || (isLiked(t.id) && !LS.liked), rested })?.how !== 'skipped') return false;
  const sig = planSig();
  // Not worked out yet (a skip right at the start): the first of it here, at once; the rest follows with the next song.
  const path = PLAN.skip?.sig === sig ? PLAN.skip.path : runPlan(planQuestion(1, ['skipped'], true), localLib()).skipped;
  applyPath(path);
  PLAN.skip = null;
  return true;
}
const localLib = () => ({ tracks: S.tracks, byId: S.byId, taste, affinity: rec.scores || new Map() });
/** The skip path's first song waits on the spare deck, loaded (only a song on this computer: nothing streams for it). */
function readySkip() {
  const id = PLAN.skip?.path?.ahead[0], t = asPlayed(S.byId.get(id)), spare = chain.spare;
  if (!t || !(t.path || t.blob) || XF.key === `${S.qi}:${current()?.id}` || chain.crossing || spare === audio) return;
  // Once per song: one that would not load is not tried again and again (playReady then loads as before).
  if (spare.dataset.id === id) return;
  cue(spare, t);
}
/** The song at place `i` from the spare deck, when it waits there (no loading, no gap): true if it did. */
function playReady(i) {
  const b = S.byId.get(S.queue[i]), spare = chain.spare;
  if (!b || spare.dataset.id !== b.id || spare.error || spare.readyState < 2 || chain.crossing || XF.key === `${S.qi}:${current()?.id}`) return false;
  replanNext();
  XF.plan = null;
  if (spare.currentTime) spare.currentTime = 0;
  crossTo(b, { inDur: .02, outDur: .05, cut: true }).catch((err) => { if (!stopped(err)) failed(T.cantPlay(b.title)); });
  S.qi = i;
  RETRY.id = null;
  clearTimeout(RETRY.timer);
  arrived(b);
  return true;
}
/** Songs picked here at once, for a queue that ran dry before the plan came (and to show what would follow). */
function picksNow(n) {
  const t = current();
  if (!t) return [];
  const free = S.ctx?.key === 'freeplay';
  const deny = free ? new Set(freeplayDeny()) : null;
  const events = [...moodEvents(), { id: t.id, how: LS.picked ? 'picked' : 'heard' }, ...S.queue.slice(S.qi + 1).map((id, k) => ({ id, how: kindAt(S.qi + 1 + k) === 'mine' ? 'picked' : 'heard' }))];
  const skip = new Set([...S.queue.slice(S.qi), ...PLAN.removed]);
  return pickBy(events, n, { tracks: S.tracks, byId: S.byId, taste, affinity: rec.scores || new Map() }, {
    pool: deny ? S.tracks.filter((x) => !deny.has(x.id)) : S.tracks, skip, recent: [...S.queue.slice(0, S.qi).reverse(), ...S.history.slice(0, 20)], avoid: radioOpts().avoid, explore: exploring(), history: S.history, moments: moments(),
  }).ids.map((id) => S.byId.get(id)).filter(Boolean);
}
function startFreeplay() {
  const deny = new Set(freeplayDeny());
  const pool = S.tracks.filter((t) => !deny.has(t.id));
  if (!pool.length) return failed(T.noFreeplay);
  // The first song now: from your taste and the last sound you played when nothing is known about the
  // moment (the old Freeplay), else from the mood. The few after it come with the plan.
  // An earlier session at this hour says how to begin (signals.js openingOf); it is asked only then.
  const own = moodEvents();
  MOOD.opening = own.length ? null : openingOf(rec.profile.ends()).filter((e) => S.byId.get(e.id)?.v);
  const events = own.length ? own : MOOD.opening;
  const first = pool.length === 1 ? pool : events.length
    ? pickBy(events, 1, { tracks: S.tracks, byId: S.byId, taste, affinity: rec.scores || new Map() }, { pool, recent: S.history.slice(0, 30), avoid: radioOpts().avoid, explore: exploring(), history: S.history, moments: moments() }).ids.map((id) => S.byId.get(id))
    : freeplay(pool, S.history, 1, radioOpts());
  if (!first.length) return failed(T.noFreeplay);
  S.shuffle = S.repeat = false;
  playQueue(first.map((t) => t.id), 0, { name: 'Freeplay', key: 'freeplay' });
}
/** What Still picks comes with the plan; this only asks for it (true when songs joined at once). */
function topUpQueue() {
  planSoon(30);
  return false;
}
/** Turned off, autoplay takes back the songs it added that have not played yet. */
const setAutoplay = (on) => store.set('autoplay', on);
/** Autoplay was turned on or off (takeSettings): off, the songs it had added leave the queue. */
function takeAutoplay() {
  S.autoplay = store.get('autoplay', true);
  if (!S.autoplay && S.autoFrom !== Infinity) { S.queue.length = Math.max(S.autoFrom, S.qi + 1); if (S.autoFrom > S.qi) S.autoFrom = Infinity; }
  updateNow();
}
/** The full view's Up next: the queue, then the songs autoplay added, under its name. */
function paintUpNext(dir = 1) {
  const up = S.queue.slice(S.qi + 1, S.qi + 40).map((id, k) => [S.byId.get(id), S.qi + 1 + k]).filter(([u]) => u);
  const key = rowKeys();
  const ol = $('#upNext');
  // Rows keep their identity (the song, not its place), so when the next song
  // becomes the current one the list slides up a row instead of redrawing.
  REORDER.release(ol);
  const slide = listOut(ol, ':scope > li[data-key]');
  const grip = !remote();
  patch(ol, up.length
    ? up.map(([u, q]) => `${q === S.autoFrom && q > S.qi + 1 ? `<li class="np-auto" data-key="auto">${esc(T.autoplay)}</li>` : ''}<li data-key="${esc(key(u.id, q))}">${miniRow(u, { q, grip })}</li>`).join('')
    : `<li class="sub" style="padding:6px 8px">${esc(T.nothingUpNext)}</li>`);
  slide?.(dir);
}
/** Moves the song at queue place `from` to before place `before` (both still to
    come), by hand (reorder.js). `auto`: it lands among autoplay's songs. The
    crossfade plans the next song anew, and the change goes out like any other
    (updateNow saves the queue and tells the home). */
function moveInQueue(from, before, auto) {
  if (remote() || from <= S.qi || before <= S.qi || from >= S.queue.length) return;
  const id = S.queue[from];
  const wasAuto = from >= S.autoFrom, wasPick = kindAt(from) === 'pick';
  const tok = qRemove(from);
  if (wasPick) PLAN.held.add(tok);
  if (!wasAuto && S.autoFrom !== Infinity) S.autoFrom--;
  const to = Math.min(before > from ? before - 1 : before, S.queue.length);
  if (to < from) noteQueue(id);
  note('moved', id, to - from);
  qInsert(to, id, tok);
  if (S.autoFrom !== Infinity && (to < S.autoFrom || (to === S.autoFrom && !auto))) S.autoFrom++;
  if (wasAuto && to < S.autoFrom) S.joined.add(id);
  XF.key = null;
  clearTimeout(XF.timer);
  XF.timer = 0;
  updateNow();
}
/* The library's playlists, held and moved by hand (reorder.js): the order shown,
   with the moved one in its new place, becomes Your order. */
const LIBORDER = initReorder({
  sel: '[data-arrange]',
  head: () => false,
  canMove: (el) => !!el.dataset.key?.startsWith('playlist:'),
  qOf: (el) => [...el.parentElement.children].filter((c) => c.dataset.key?.startsWith('playlist:')).indexOf(el),
  move: (from, before) => {
    const ids = sortedLists().map((p) => p.id);
    const [id] = ids.splice(from, 1);
    ids.splice(before > from ? before - 1 : before, 0, id);
    store.set('lib-order', ids);
    store.set('lib-own', true);
    paintLib();
    updateNow();
  },
});
/* A playlist's songs, held and moved by hand like on the phone: every row,
   missing songs too. The list shows the new order at once, then it is saved
   and synced; Undo puts the song back. */
const PLORDER = initReorder({
  sel: '[data-plorder]',
  head: () => false,
  // The page scrolls under the stuck column heads and the player bar: the edges are theirs.
  seen: (sc) => {
    const r = sc.getBoundingClientRect();
    const bar = $('#player')?.getBoundingClientRect();
    return { top: r.top + ($('#view .thead')?.offsetHeight || 0), bottom: bar?.height && bar.top < r.bottom ? bar.top : r.bottom };
  },
  canMove: (el) => el.dataset.key != null,
  qOf: (el) => [...el.parentElement.children].indexOf(el),
  move: (from, before) => {
    const id = $('#view [data-plorder]')?.dataset.plorder;
    if (id) moveInPlaylist(id, from, before > from ? before - 1 : before);
  },
});
/** Moves a playlist's song from place `from` to place `to`. */
function moveInPlaylist(id, from, to, { undo = true } = {}) {
  const pl = S.playlists.find((p) => p.id === id);
  if (!pl || from === to || !pl.items[from] || to < 0 || to >= pl.items.length) return;
  const [it] = pl.items.splice(from, 1);
  pl.items.splice(to, 0, it);
  pl.updated = Date.now();
  const ol = $(`#view [data-plorder="${CSS.escape(id)}"]`);
  // The rows glide from where they show, the held one too (render, pageGlide).
  PLORDER.release(ol);
  render();
  // Sent at once (not after soonSync's pause): the other devices hear of it over the live line.
  putAll('playlists', [pl]).then(() => syncHome(), (err) => failed(String(err?.message || err)));
  if (!undo) return;
  const same = JSON.stringify(it);
  toast(T.songMoved, { label: T.undo, run: () => {
    // Found again by its contents: a sync may have read the list anew meanwhile.
    const now = S.playlists.find((p) => p.id === id);
    if (!now) return;
    const at = JSON.stringify(now.items[to]) === same ? to : now.items.findIndex((x) => JSON.stringify(x) === same);
    if (at >= 0) moveInPlaylist(id, at, Math.min(from, now.items.length - 1), { undo: false });
  } });
}
const REORDER = initReorder({
  canMove: (el) => { const q = Number(el.querySelector('[data-q]')?.dataset.q); return !remote() && q > S.qi; },
  qOf: (el) => Number(el.querySelector('[data-q]').dataset.q),
  move: moveInQueue,
});
/** Keys for queue rows: the place's own token, so a row keeps its identity when two copies of a song cross. */
function rowKeys() {
  const ids = entries();
  return (id, q) => 'e:' + (ids[q] ?? id);
}
/** What autoplay (or Freeplay) would add after the queue, by the mood: for a queue that ran dry before the
    plan came, and to show what would follow. Worked out once for each state of the queue. */
const AUTO = { sig: '', n: 0, picks: [] };
function autoplayPicks(n = 3) {
  if (!current() || (planMode() !== 'picks' && !S.autoplay)) return [];
  const sig = planSig();
  if (AUTO.sig !== sig || AUTO.n < n) Object.assign(AUTO, { sig, n, picks: picksNow(n) });
  return AUTO.picks.slice(0, n);
}
/* Smart crossfade. Every song is measured once (edgesOf and feelOf in
   chain.js): where its sound starts and stops, the shape of its first 8 and
   last 12 seconds, its tempo and beat grid. blend.js plans each pair from
   that: a song that fades out blends across its fade (up to 12 s) and the
   next one's first strong beat lands where it has dropped 12 dB; one that
   ends on a cut or a last hit plays it out at full and the next one's first
   beat lands right after, on the old one's grid, with at most 1.5 s
   together. The new song's curve keeps the loudness level through the
   handover, the new song comes in without its bass and the basses trade
   places on the beat (the DJ bass swap). Songs not measured (found songs) get
   a plain 6 s blend. Albums play as made, with no gap.
   A seek that lands near the blend or past it (someone looking for the
   ending) turns it off for that song: the ending plays out as it is and the
   next song starts where the sound stops. Seeking back earlier brings the
   blend back. */
const XF = { key: null, plan: null, i: -1, id: null, timer: 0, seek: null };
/** How far before the blend a seek still counts as going to the ending. */
const NEAR_END = 4;
/** Song seconds in a real second (speed.js): every place in a plan is song time, every wait and curve real time. */
const pace = () => audio.playbackRate || 1;
/** True when the last seek in this song landed at its ending: no blend then. */
const toEnding = (p) => XF.seek?.key === p.key && XF.seek.t > p.at - NEAR_END * pace();
/** When the next song comes in: on the planned beat, or where the sound stops after a seek to the ending (never inside the silence after it). */
const handAt = (p) => (toEnding(p) ? (XF.seek.t < p.end - .1 * pace() ? p.end - .05 * pace() : Infinity) : p.at);
onAudio('seeking', () => {
  XF.seek = { key: `${S.qi}:${current()?.id}`, t: audio.currentTime };
  clearTimeout(XF.timer); XF.timer = 0;
  // An echo already sending this song's last hit is called off; it comes again if the seek goes back.
  if (XF.plan?.echoed) { XF.plan.echoed = false; chain.calm(); }
  chain.clearSpace();
  // After a seek the song is at its own speed. (A song that just came in was only wound back to its start.)
  if (GLIDER.glide && performance.now() - GLIDER.glide.start > 100) { GLIDER.seeked(); connectReport({ force: true }); }
});
const crossfades = () => store.get('xfade', true) && !(S.ctx?.key?.startsWith('album:') && !S.shuffle);
/* How a blend sounds (Settings, under Smart crossfade, blend-settings.js). */
const XFS = blendSettings({ store, lang: LANG });
const xfFx = XFS.fx;
/** The handover planned from both songs' measured ends and starts (blend.js), at the speeds they will have. */
function fadePlan(a, b) {
  const from = SPEED.of(a.id), to = SPEED.of(b.id), on = SPEED.glides;
  const p = planAt(a, b, from, inSpeed(on, from, to), { level: store.get('level', true), target: levelTarget(), room: { head: LVL.head, crest: LVL.crest }, duration: audio.duration });
  // With Smooth FX both songs glide to the new one's speed while they blend.
  return p && on ? { ...planGlided(p, from, to, glideMs(p.outDur) / 1000), glide: p.outDur } : p;
}
/** The speed changed with the next song waiting already: the blend is worked out again, the deck keeps its song. */
function replanBlend() {
  const a = current(), b = S.byId.get(XF.id), was = XF.plan;
  if (!was || was.gapless || !b || XF.key !== `${S.qi}:${a?.id}` || chain.crossing) return;
  const plan = fadePlan(a, b);
  if (!plan) return;
  clearTimeout(XF.timer); XF.timer = 0;
  XF.plan = { ...plan, key: was.key, echoed: was.echoed };
}
/**
 * The song waiting on the spare deck takes over (chain.cross) and `audio` is its deck then. It starts at its
 * own speed and reverb; with Smooth FX it starts at what is heard and glides there, over a `blend` (real
 * seconds) together with the old song, so the two never pull apart in tempo.
 */
function crossTo(b, how, blend = null) {
  const old = audio, from = fxAt(old), to = SPEED.fxOf(b.id);
  const g = songGlide(SPEED.glides && sounding(), from, to, performance.now(), blend);
  GLIDER.stop();
  soundAt(chain.spare, g ? from : to, 0);
  const started = chain.cross({ trackDb: b.loud ?? null, trackPeak: b.peakDb ?? null, ...how });
  audio = chain.deck;
  if (g) GLIDER.start(g, blend == null ? [audio] : [audio, old]);
  return started;
}
/** The next song's place, adding autoplay picks when the queue runs out. */
function upcoming() {
  if (S.repeat === 'one' && current()) return S.qi;
  const i = stillThere(S.qi + 1), first = S.repeat === 'all' ? stillThere(0) : -1;
  if (i >= 0 || first >= 0) return i >= 0 ? i : first;
  const more = autoplayPicks();
  if (!more.length) return -1;
  if (S.autoFrom === Infinity && planMode() !== 'picks') S.autoFrom = S.queue.length;
  S.queue.push(...more.map((t) => t.id));
  renderSide();
  return S.queue.length - more.length;
}
/** The first place from `i` on whose song is still there: one can be deleted while it plays or waits, here or on
    another device, and the music goes on past it. -1: none is. */
const stillThere = (i) => S.queue.findIndex((id, k) => k >= i && S.byId.has(id));
/** Repeat is off (false), the list ('all') or this song ('one'), as on the phone (Playback.kt). Your other
    devices only hear on or off: on from there (`true`) leaves a song's own repeat here as it is. */
function setRepeat(to) {
  const was = S.repeat;
  S.repeat = to === true ? was || 'all' : to;
  if (was === S.repeat || (was !== 'one' && S.repeat !== 'one' && S.qi + 1 < S.queue.length)) return;
  // Another song follows now: planned again. An echo already sending this one's last hit is called off, as by a seek.
  if (XF.plan?.echoed) chain.calm();
  XF.plan = null;
  replanNext();
}
async function crossTick() {
  if (audio.paused || chain.pausing || chain.crossing || scrubbing) return;
  readySkip();
  const a = current(), d = audio.duration;
  if (!a || !d || !Number.isFinite(d) || (d - audio.currentTime) / pace() > 30) return;
  const key = `${S.qi}:${a.id}`;
  if (XF.key !== key) {
    XF.key = key; XF.plan = null;
    const i = upcoming();
    const b = S.byId.get(S.queue[i]);
    if (!b) return;
    Object.assign(XF, { i, id: b.id });
    // Albums play as made: no blend, but the next song is loaded and
    // waiting on the spare deck, so it starts the moment this one ends.
    // A song that follows itself (this song on repeat, or a list of one) does the same: it never blends into itself.
    if (i === S.qi || !crossfades()) { cue(chain.spare, b); XF.plan = { gapless: true }; return; }
    await Promise.all([measureTrack(a), measureTrack(b)]);
    const plan = fadePlan(a, b);
    if (XF.key !== key || XF.id !== b.id || !plan) return;
    XF.plan = { ...plan, key };
    cue(chain.spare, b, waitFx(b));
    chain.spare.currentTime = plan.offset;
    chain.prepare(xfFx());
  }
  // The last stretch is timed to the millisecond, so the blend lands on the beat.
  const p = XF.plan;
  if (!p || p.gapless || XF.timer) return;
  const wait = (nextAt(p) - audio.currentTime) / pace();
  if (wait < .4) XF.timer = setTimeout(fireCross, Math.max(0, wait * 1000 - 30));
}
/** An echo out goes first (a hit ending with an effect style), then the handover. */
const echoes = (p) => p.echoAt != null && xfFx().style !== 'smooth' && !toEnding(p);
const nextAt = (p) => (echoes(p) && !p.echoed ? p.echoAt : handAt(p));
function fireCross() {
  XF.timer = 0;
  const p = XF.plan, a = current();
  if (!p || !a || p.key !== `${S.qi}:${a.id}`) return;
  // Paused, sent back or still scrubbing meanwhile: the plan waits for the next tick.
  if (echoes(p) && !p.echoed) {
    if (audio.paused || chain.pausing || chain.crossing || scrubbing || audio.currentTime < p.echoAt - .5) return;
    const soon = (p.echoAt - audio.currentTime) / pace();
    if (soon > .006) { XF.timer = setTimeout(fireCross, soon * 1000); return; }
    p.echoed = true;
    chain.echo({ amount: xfFx().amount, peak: (p.last - audio.currentTime) / pace(), stop: (p.stop - audio.currentTime) / pace() });
    return crossTick();
  }
  const at = handAt(p);
  if (audio.paused || chain.pausing || chain.crossing || scrubbing || audio.currentTime < at - .5) return;
  // A timer can wake early: wait out the rest (a new deck takes about 20 ms to sound).
  const early = (at - audio.currentTime) / pace() - .02;
  if (early > .006) { XF.timer = setTimeout(fireCross, early * 1000); return; }
  const b = S.byId.get(S.queue[XF.i]);
  if (!b || b.id !== XF.id) { XF.plan = null; return; }
  // After a seek to the ending: the ending has played out, the next song follows at once.
  if (toEnding(p)) {
    XF.plan = null;
    crossTo(b, { inDur: .05, outDur: .3 }).catch(() => {});
    S.qi = XF.i;
    return arrived(b);
  }
  XF.plan = null;
  const late = Math.max(0, audio.currentTime - p.at) / pace();
  const outDur = p.out ? Math.max(.02, p.outDur - late) : Math.max(.2, Math.min(p.outDur - late, (p.end - audio.currentTime) / pace()));
  const swap = p.swap != null ? p.swap - late : null;
  if (store.get('debug')) (window.__xf ||= []).push({ ...p, out: null, in: null, firedAt: audio.currentTime, from: a.feel, to: b.feel, edges: a.edges, toEdges: b.edges });
  // A fade takes the chosen effects across it; a hit ending had its echo already.
  const fx = p.kind === 'fade' || p.kind === 'plain' ? xfFx() : { style: 'smooth' };
  crossTo(b, { inDur: Math.min(p.inDur, outDur), outDur, hold: p.hold, swap, curves: p.out ? { out: p.out, in: p.in } : null, ...fx }, p.glide ?? outDur).catch(() => {});
  S.qi = XF.i;
  arrived(b);
}
/** A timer that matters only while music plays here: any deck starting starts it, and it ends
    itself once every deck is paused (a paused player woke 30 times a second for nothing). */
function whilePlaying(fn, ms) {
  let id = 0;
  const tick = () => { fn(); if (decks.every((d) => d.paused)) { clearInterval(id); id = 0; } };
  const go = () => { if (!id) id = setInterval(tick, ms); };
  for (const d of decks) d.addEventListener('play', go);
  if (decks.some((d) => !d.paused)) go();
}
whilePlaying(crossTick, 100);
if (store.get('debug')) Object.assign(window, { __XF: XF, __decks: decks });
/** A song ended: the next one takes over from the spare deck when it is waiting there, or loads now. */
function ended() {
  const b = S.byId.get(S.queue[XF.i]), spare = chain.spare;
  // Waiting there: an album's next song, or the blend's when a seek went past where the sound stops.
  const ready = XF.plan && XF.key === `${S.qi}:${current()?.id}` && b?.id === XF.id && spare.dataset.id === b.id && !spare.error;
  if (!ready) {
    const previous = LS.id;
    next(true);
    if (previous && LS.id === previous && audio.ended) {
      finishListen();
      LS.heard = 0;
      LS.moodDone = false;
      LS.from = null;
    }
    return;
  }
  XF.plan = null;
  crossTo(b, { inDur: .02, outDur: .05 }).catch(() => failed(T.cantPlay(b.title)));
  S.qi = XF.i;
  arrived(b);
}

/** The next song. Left early (Next, a media key, a swipe, the lock screen, another device), the skip
    path's first (rule 5); `ended`: the song ran out, the queue's next. */
function next(ended = false) {
  if (remote()) return tell('next');
  // Only running out repeats the song; Next still goes on to the next one.
  if (ended && S.repeat === 'one' && current()) return loadAt(S.qi, true);
  if (!ended && current() && LS.id === current().id && !audio.paused) LS.byNext = true;
  if (!ended) takeSkipPath();
  const i = stillThere(S.qi + 1), first = S.repeat === 'all' ? stillThere(0) : -1;
  if (i >= 0) return playReady(i) || loadAt(i, true);
  if (first >= 0) return loadAt(first, true);
  const more = autoplayPicks();
  if (more.length) {
    if (S.autoFrom === Infinity && planMode() !== 'picks') S.autoFrom = S.queue.length;
    S.queue.push(...more.map((t) => t.id));
    loadAt(S.queue.length - more.length, true);
  }
}
/** The song before (the cover swiped back): this one is left for it, not turned down. */
function prevSong() { LS.back = true; loadAt(S.qi - 1, true, true); }
function prev() {
  if (remote()) return tell('prev');
  if (audio.currentTime > 3 || S.qi === 0) {
    if (current() && LS.heard >= Math.min(30,(current().duration || 120) / 2)) noteListen(current(), true);
    audio.currentTime = 0;
  } else prevSong();
}
function setShuffle(on) {
  S.shuffle = on;
  if (!S.queue.length) return updateNow();
  const cur = S.queue[S.qi];
  if (on) {
    S.order = S.queue.slice();
    const rest = shuffleOrder(S.queue.filter((id) => id !== cur));
    S.queue = [cur, ...rest];
    S.qi = 0;
  } else if (S.order) {
    S.queue = S.order;
    S.qi = S.queue.indexOf(cur);
    S.order = null;
  }
  updateNow();
}
/** A radio from a song: the song first (picked by you), then the mood it sets, planned on the worker. */
function startRadio(t) {
  if (!t?.v) return failed(T.notHeard);
  S.shuffle = false;
  playQueue([t.id], 0, { name: T.radioOf(t.title), key: 'radio:' + t.id }, true);
}
/** A song further down Up next, chosen: Still's songs before it were seen and passed over (the next five). */
function jumpTo(i) {
  const past = [];
  for (let k = S.qi + 1; k < i && past.length < 5; k++) if (kindAt(k) === 'pick') past.push(S.queue[k]);
  loadAt(i, true, true);
  for (const id of past) passedOver(id, PASSED, 'passed');
  if (past.length) planSoon(0);
}
function playNow(id) {
  if (!current()) return playQueue([id], 0, null);
  join(id);
  S.queue.splice(S.qi + 1, 0, id);
  loadAt(S.qi + 1, true, true);
}

/* -------------------------------------------------------------- the bars
   The playing bars and the five-bar mark move with the music itself: an
   analyser splits the sound into bands, each bar follows one band with a
   quick rise and a slow fall, and the levels adapt to how loud a song is. */

const viz = { ctx: null, an: null, data: null, raf: 0, t: 0, lv: Float32Array.from([0, 0, 0, 1, 1, 1, 1, 1]), vel: new Float32Array(8), peak: new Float32Array(8).fill(.25), floor: new Float32Array(8).fill(.6) };
const still = matchMedia('(prefers-reduced-motion: reduce)');
// Bands in Hz: three for the playing bars (bass, mids, highs), five for the mark.
const BANDS = [[35, 160], [250, 2000], [2500, 11000], [35, 110], [110, 400], [400, 1600], [1600, 5000], [5000, 14000]];

const VIZ_ROWS = document.getElementsByClassName('tr current'), VIZ_ITEMS = document.getElementsByClassName('li playing');
// Two choices in Settings: the playing song's bars (live-bars) and the logo (mark-live,
// December 2026). A logo told to rest stands still, without the gentle loop either (html.mark-still).
const liveRows = () => store.get('live-bars', true), liveMark = () => store.get('mark-live', true);
document.documentElement.classList.toggle('mark-still', !liveMark());
function vizStart() {
  if (still.matches || (!liveRows() && !liveMark())) return;
  try {
    chain.start();
    if (!chain.analyser) return;
    viz.ctx = chain.context;
    viz.an = chain.analyser;
    viz.data ||= new Uint8Array(viz.an.frequencyBinCount);
    viz.rows = liveRows();
    viz.markOn = liveMark();
    document.documentElement.classList.toggle('live', viz.rows);
    document.documentElement.classList.toggle('live-mark', viz.markOn);
    if (!viz.raf) viz.raf = requestAnimationFrame(vizFrame);
  } catch (err) {
    console.warn('no live bars', err);
  }
}

function vizFrame(now = performance.now()) {
  viz.raf = 0;
  if (barsResting()) { viz.t = 0; return; } // out of sight: barsRest() starts it again
  const playing = !audio.paused;
  const dt = viz.t ? Math.min(.034, (now - viz.t) / 1000) : 1 / 60;
  viz.t = now;
  if (playing) viz.an.getByteFrequencyData(viz.data);
  const hz = viz.ctx.sampleRate / viz.an.fftSize;
  let moving = false;
  BANDS.forEach(([lo, hi], b) => {
    // At rest the playing bars sink and the mark stands at full height.
    let target = b >= 3 ? 1 : 0;
    if (playing) {
      const a = Math.max(1, Math.round(lo / hz)), z = Math.max(a + 1, Math.round(hi / hz));
      let sum = 0;
      for (let i = a; i < z; i++) sum += viz.data[i];
      const v = sum / (z - a) / 255;
      // Against the band's own recent average, so hits jump and gaps fall;
      // the recent peak sets the range, so quiet and loud songs both move.
      viz.floor[b] = viz.floor[b] * .95 + v * .05;
      viz.peak[b] = Math.max(v, viz.peak[b] * .985, viz.floor[b] + .06);
      const base = viz.floor[b] * .9;
      target = Math.min(1, Math.max(0, (v - base) / (viz.peak[b] - base)) ** 1.3);
    }
    const cur = viz.lv[b];
    if (!playing && b >= 3) {
      // Paused, the logo eases back into its own shape on a critically damped spring
      // (about 0.4 s, starting from rest): no snap (December 2026).
      const w = 13;
      viz.vel[b] += (-2 * w * viz.vel[b] - w * w * (cur - target)) * dt;
      viz.lv[b] = cur + viz.vel[b] * dt;
      if (Math.abs(viz.lv[b] - target) > .002 || Math.abs(viz.vel[b]) > .02) moving = true;
      else { viz.lv[b] = target; viz.vel[b] = 0; }
      return;
    }
    viz.vel[b] = 0;
    viz.lv[b] = cur + (target - cur) * (target > cur ? .55 : .14);
    if (Math.abs(viz.lv[b] - target) > .002) moving = true;
  });
  // Live lists of the playing rows: searching a page of 1,300 songs every frame cost 2 ms.
  // Each bar slides down by what it lacks of full height (22 % at rest): a
  // transform only, so no frame lays out. Rows scrolled away are skipped.
  const np = BARS.cover ? $('#np') : null; // under the full view only its own bars are drawn
  if (viz.rows) for (const rows of [VIZ_ROWS, VIZ_ITEMS]) for (const row of rows) {
    if (np && !np.contains(row)) continue;
    const eq = row.getElementsByClassName('eq')[0];
    if (eq && !eq.classList.contains('off')) for (let k = 0; k < 3; k++) eq.children[k]?.style.setProperty('--y', ((1 - viz.lv[k]) * .78).toFixed(3));
  }
  // Every Still Music mark moves with the music (the bar's, the library's, Home's): a live list, a few elements.
  if (viz.markOn) for (const m of (viz.mark ||= document.getElementsByClassName('mark-bars'))) if (!np || np.contains(m)) for (let k = 0; k < 5; k++) m.children[k]?.style.setProperty('transform', `scaleY(${(.4 + .6 * viz.lv[3 + k]).toFixed(3)})`);
  if (playing || moving) viz.raf = requestAnimationFrame(vizFrame);
  else viz.t = 0;
}
onAudio('play', vizStart);
onAudio('pause', () => { if (viz.ctx && !viz.raf) viz.raf = requestAnimationFrame(vizFrame); });

/* Out of sight, the bars rest: behind the full view, in a hidden or
   minimized window, or scrolled away (the seek lines and times too, see
   seen()). The loops pause (html.bars-rest, or
   .off on one row's bars) and the live bars ask for no frames, so a song
   playing unseen costs no drawing at all. The window's state comes from the
   main process: a music player is never throttled, so the page itself is
   never told it is hidden (desktop/main.js). */
const BARS = { io: null, seen: [], win: false, cover: false, t: 0 };
// Hidden or minimized, every bar rests. The full view rests only what it covers: its own
// bars keep moving (they froze there before, December 2026).
const barsResting = () => document.hidden || BARS.win;
function barsRest() {
  seeWake();
  const rest = barsResting(), html = document.documentElement;
  const changed = html.classList.contains('bars-rest') !== rest || html.classList.contains('bars-cover') !== BARS.cover;
  if (!changed) return;
  html.classList.toggle('bars-rest', rest);
  html.classList.toggle('bars-cover', BARS.cover);
  if (!rest && viz.ctx && !viz.raf && (html.classList.contains('live') || html.classList.contains('live-mark'))) viz.raf = requestAnimationFrame(vizFrame);
  if (!rest) beatWake();
}
/** Watches the bars of the playing rows, so ones scrolled out of view stop. */
function barsWatch() {
  BARS.io ??= new IntersectionObserver((seen) => { for (const e of seen) e.target.classList.toggle('off', !e.isIntersecting); });
  BARS.seen = BARS.seen.filter((el) => el.isConnected || BARS.io.unobserve(el));
  for (const rows of [VIZ_ROWS, VIZ_ITEMS]) for (const row of rows) {
    const eq = row.getElementsByClassName('eq')[0];
    if (eq && !BARS.seen.includes(eq)) { BARS.seen.push(eq); BARS.io.observe(eq); }
  }
}
document.addEventListener('visibilitychange', barsRest);
DESK?.onWindowState((st) => { BARS.win = !!st.hidden; barsRest(); });
// Ctrl+Plus, Ctrl+Minus and Ctrl+0 size the whole window (preload.js); the toast says where it is.
DESK?.onSize?.((n) => toast(T.uiSize(n)));
// A window being used is in sight, whatever the window system said last (Wayland
// never reports a minimized window coming back): the pointer or a key there ends the rest.
for (const type of ['focus', 'pointermove', 'pointerdown', 'keydown', 'wheel']) window.addEventListener(type, () => { if (BARS.win) { BARS.win = false; barsRest(); } }, { passive: true });
// The full view covers everything once it has come in; it leaves at once.
new MutationObserver(() => {
  const np = $('#np'), on = !np.hidden && np.classList.contains('open');
  clearTimeout(BARS.t);
  if (!on) { BARS.cover = false; barsRest(); } else if (!BARS.cover) BARS.t = setTimeout(() => { BARS.cover = true; barsRest(); }, 600);
}).observe($('#np'), { attributes: true, attributeFilter: ['class', 'hidden'] });

onAudio('ended', ended);
onAudio('play', updatePlaying);
onAudio('pause', updatePlaying);
onAudio('timeupdate', updateTime);
onAudio('loadedmetadata', updateTime);
for (const d of decks) d.volume = store.get('volume', .8);
syncLevel();

let scrubbing = false;
// The seek lines glide: painted every frame while playing, not only on
// timeupdate (which fires about four times a second).
// The line's fill is drawn from --p every frame. Its value moves the knob,
// and setting it lays the slider out again, which cost a layout every frame
// (scrolling while a song played stuttered): it is set four times a second,
// or every frame while the knob shows under the pointer.
const SEEKS = $$('.seek');
const PHONE = matchMedia('(max-width: 760px)'); // where the bar's thin line shows (app.css)
/** Whether a seek line or time can be seen: none in a hidden or minimized
    window, only the full view's once it covers the player, only the player's
    while the full view is closed. What cannot be seen is not drawn; it is
    brought up to date the moment it shows again (seeWake). */
function seen(el) {
  if (document.hidden || BARS.win) return false;
  const inNp = el.closest('#np');
  return $('#np').hidden ? !inNp : !BARS.cover || !!inNp;
}
let seekAt = 0;
/* audio.currentTime moves in uneven steps while playing (1 to 23 ms from one 16.7 ms frame to the
   next, measured December 2026), so the line and its knob twitched. The line follows an even clock
   at the playback rate instead, pulled a little towards the reported time each frame; a seek, a
   pause or a gap snaps it there. */
const SEEKCLK = { pos: 0, at: 0 };
function seekPos() {
  const raw = playPos(), now = performance.now();
  let pos = raw;
  if (!remote() && !audio.paused && SEEKCLK.at && now - SEEKCLK.at < 250) {
    const guess = SEEKCLK.pos + ((now - SEEKCLK.at) / 1000) * (audio.playbackRate || 1);
    if (Math.abs(raw - guess) < 0.12) pos = guess + (raw - guess) * 0.08;
  }
  SEEKCLK.pos = pos; SEEKCLK.at = now;
  return pos;
}
/* The seek line runs to a new place (another song, an arrow key's skip, another device's jump) on
   the strip spring (omega 22, critically damped) instead of blinking over. Only the distance left
   moves on the spring, so a song playing on meanwhile is followed exactly. A step smaller than
   1 % is playback and is followed 1:1; after a pause in drawing (a hidden window) it is simply
   right. `R` holds what runs; returns where the line shows now (0 to 1). */
const SEEKRUN = { last: null, at: 0, off: 0, v: 0, t0: 0 };
function seekRun(R, p, now, calm = false) {
  const w = 22, t = (now - R.t0) / 1000;
  // Where the distance left is now, and how fast it closes.
  const e = Math.exp(-w * t), off = R.off ? (R.off + (R.v + w * R.off) * t) * e : 0, v = R.off ? (R.v - w * (R.v + w * R.off) * t) * e : 0;
  const jump = R.last != null && Math.abs(p - R.last) > .01 && now - R.at < 250 && !calm;
  if (jump) Object.assign(R, { off: off + R.last - p, v, t0: now });
  else if (Math.abs(off) < .0005 || now - R.at >= 250 || calm) Object.assign(R, { off: 0, v: 0 });
  R.last = p; R.at = now;
  return R.off ? Math.min(1, Math.max(0, p + (jump ? R.off : off))) : p;
}
function paintSeek() {
  const d = playDur();
  const now = performance.now(), due = now - seekAt > 250;
  const p = scrubbing ? (SEEKRUN.last = d ? Math.min(1, seekPos() / d) : 0) : seekRun(SEEKRUN, d ? Math.min(1, seekPos() / d) : 0, now, still.matches);
  if (due) seekAt = now;
  if (!scrubbing) for (const r of SEEKS) {
    if (!seen(r)) continue;
    r.style.setProperty('--p', p * 100 + '%');
    if (due || r.matches(':hover, :focus-visible')) r.value = p * 1000;
  }
  if (PHONE.matches && seen($('#pLine'))) $('#pLine').style.setProperty('--p', p);
  // Paused, a run still needs its frames until it has arrived.
  if (!SEEKRUN.off || document.hidden) return;
  // A run just begun does not wait for the slow timer of a line that only follows the song.
  if (seekLate) { clearTimeout(seekRaf); seekRaf = 0; seekLate = false; }
  if (!seekRaf) seekRaf = requestAnimationFrame(seekFrame);
}
/* The line is drawn as often as it moves half a pixel of the screen, every frame at most: a
   four-minute song moves a 500 px line by 0.03 px a frame, and was drawn 60 times a second
   (December 2026). Under the pointer (the knob shows) every frame. */
const SEEKW = new WeakMap();
const seekSize = new ResizeObserver((es) => { for (const e of es) SEEKW.set(e.target, e.contentRect.width); });
for (const r of [...SEEKS, $('#pLine')]) if (r) seekSize.observe(r);
function seekGap() {
  if (SEEKRUN.off) return 0; // a run glides every frame
  const d = playDur(), rate = remote() ? rateOf(C.session?.rate) : audio.playbackRate || 1;
  let w = 0;
  for (const r of SEEKS) {
    if (!seen(r)) continue;
    if (r.matches(':hover, :focus-visible')) return 0;
    w = Math.max(w, SEEKW.get(r) || 0);
  }
  if (PHONE.matches && seen($('#pLine'))) w = Math.max(w, SEEKW.get($('#pLine')) || 0);
  const px = d ? (w * devicePixelRatio * rate) / d : 0;
  // At least five times a second: the line's clock and its runs count a call older than 250 ms as a jump.
  return px > 0 ? Math.min(200, 500 / px) : 200;
}
/** A frame or a timer, whichever the line needs next. */
const paced = (fn) => { const gap = seekGap(); return gap < 34 ? requestAnimationFrame(fn) : setTimeout(fn, gap); };
let seekRaf = 0, seekLate = false; // seekLate: what waits is a timer, not a frame
function seekSoon() {
  seekLate = seekGap() >= 34;
  seekRaf = paced(seekFrame);
}
function seekFrame() {
  seekRaf = 0;
  seekLate = false;
  // Nothing to see (window hidden or minimized): nothing drawn until seeWake().
  if (document.hidden || BARS.win) return;
  paintSeek();
  // Paused, a run (seekRun) still needs its frames until it has arrived.
  if (!seekRaf && (!audio.paused || SEEKRUN.off)) seekSoon();
}
onAudio('playing', () => { if (!seekRaf) seekSoon(); });
/** Something came into sight (the window, the player, the full view): it shows the time now. */
function seeWake() {
  updateTime();
  if (!audio.paused && !seekRaf) seekSoon();
  if (!C.raf && remote() && C.session?.playing) C.raf = paced(remoteFrame);
}
// Only a changed text is written: the clock moves once a second, timeupdate
// fires four times, and every write laid the page out again.
const setText = (el, text) => { if (el.textContent !== text) el.textContent = text; };
function updateTime() {
  const d = playDur();
  paintSeek();
  $$('.time.cur, .np-times .cur').forEach((el) => { if (seen(el)) setText(el, fmt(playPos())); });
  $$('.time.dur, .np-times .dur').forEach((el) => { if (seen(el)) setText(el, fmt(d)); });
  if ('mediaSession' in navigator && d && Number.isFinite(d) && !remote()) {
    try { navigator.mediaSession.setPositionState({ duration: d, position: Math.min(audio.currentTime, d), playbackRate: pace() }); } catch {}
  }
}
function setRange(r, v) {
  r.value = v;
  r.style.setProperty('--p', (v / r.max) * 100 + '%');
}
$$('.seek').forEach((r) => {
  r.addEventListener('pointerdown', () => { scrubbing = true; });
  r.addEventListener('input', () => {
    setRange(r, r.value);
    if (remote()) return;
    const d = audio.duration;
    if (d) audio.currentTime = (r.value / 1000) * d;
  });
  r.addEventListener('change', () => {
    scrubbing = false;
    if (remote()) seekThere((r.value / 1000) * playDur());
  });
});
// A press that ends without a change (no move) still ends the scrub.
for (const ev of ['pointerup', 'pointercancel']) addEventListener(ev, () => { scrubbing = false; }, true);
const vol = $('#vol');
let lastVol = audio.volume || .8;
function paintVol(v = audio.volume) {
  setRange(vol, v * 100);
  SLOTS?.soon();
  $('#muteBtn use').setAttribute('href', v === 0 ? '#i-volume-mute' : v < .5 ? '#i-volume-low' : '#i-volume-high');
  glyphVolume($('#muteBtn'), v);
}
initGlyphs();
paintVol();
// Every way the level changes (slider, mute, another device's volume keys) goes through here, and the
// player tells the home the settled level soon after (docs/connect-volume.md).
let volTimer = 0;
/* Levels from another device (its slider streams up to 10 a second, its keys step 1/16) glide there
   over 120 ms on an ease-out instead of jumping (December 2026: the slider here stuttered while it
   slid on the phone). A new level mid glide carries on from where the glide is. Reports and the next step
   count from the level aimed at, so the phone never sees its own value come back in between. */
/* The volume's glide. It moves on frames while the window is drawn and on a timer when it is
   not: a window in the background gets no frames, so a volume change from the phone waited
   until the window was focused again (December 2026). */
const VOLG = { on: false, raf: 0, late: 0, from: 0, to: 0, t0: 0 };
const VOL_GLIDE = 120;
const volNow = () => (VOLG.on ? VOLG.to : audio.volume);
function setVolume(v, glide = false) {
  v = Math.min(1, Math.max(0, v));
  volTouched(volNow());
  if (v) lastVol = v;
  store.set('volume', v);
  syncLevel();
  if (glide) {
    Object.assign(VOLG, { from: audio.volume, to: v, t0: performance.now() });
    if (still.matches) paintVol(v);
    if (!VOLG.on) volFrame();
  } else {
    cancelAnimationFrame(VOLG.raf); clearTimeout(VOLG.late); VOLG.on = false;
    for (const d of decks) d.volume = v;
    paintVol();
  }
  clearTimeout(volTimer);
  volTimer = setTimeout(() => { if (mine()) connectReport({ force: true }); }, 250);
}
function volFrame(now = performance.now()) {
  cancelAnimationFrame(VOLG.raf); clearTimeout(VOLG.late);
  const k = Math.min(1, Math.max(0, (now - VOLG.t0) / VOL_GLIDE));
  const v = k < 1 ? VOLG.from + (VOLG.to - VOLG.from) * (1 - (1 - k) ** 3) : VOLG.to;
  for (const d of decks) d.volume = v;
  // Reduced motion: the slider shows the level at once; the sound still ramps (no click).
  if (!still.matches) paintVol(v);
  VOLG.on = k < 1;
  if (VOLG.on) { VOLG.raf = requestAnimationFrame(volFrame); VOLG.late = setTimeout(volFrame, 40); }
}
vol.addEventListener('input', () => setVolume(vol.value / 100));
// It glides like a level from another device, so the speaker's waves fold in before its cross is drawn.
function mute() { setVolume(volNow() ? 0 : lastVol, true); }

/* The page header's Play pill (icon and word, centred): "Pause" is longer than "Play", so the icon
   would jump sideways when it turns (December 2026: "it confuses my head"). It glides there on
   the settle spring instead, and the new word comes in from where the old one was. Measured before
   the change (where it shows now, mid glide too) and after; returns what runs after the change. */
function pillGlide(b) {
  if (still.matches) return null;
  const icon = b.querySelector('.pp'), word = () => b.querySelector(b.classList.contains('on') ? '.w-pause' : '.w-play');
  if (!icon) return null;
  const x0 = icon.getBoundingClientRect().left, w0 = word()?.getBoundingClientRect().left;
  for (const el of [icon, ...b.querySelectorAll('.w-play, .w-pause')]) for (const a of el.getAnimations()) if (a.id === 'pill') a.cancel();
  return () => {
    const dx = x0 - icon.getBoundingClientRect().left, w = word();
    if (Math.abs(dx) > .5) icon.animate([{ transform: `translateX(${dx}px)` }, { transform: 'none' }], { ...SETTLE, id: 'pill' });
    if (w && w0 != null) {
      const dw = w0 - w.getBoundingClientRect().left;
      w.animate([{ transform: `translateX(${dw}px)`, opacity: 0 }, { opacity: 1, offset: .45 }, { transform: 'none', opacity: 1 }], { ...SETTLE, id: 'pill' });
    }
  };
}
function updatePlaying() {
  SLOTS?.soon();
  const playing = isPlaying();
  if (playing) beatWake();
  const app = $('#app'), html = document.documentElement;
  // The looping logo (no live analyser) would snap upright when the loop stops:
  // each bar eases from where it was back into the logo's own shape instead.
  const settle = !playing && app.classList.contains('playing') && !still.matches
    && !html.classList.contains('live-mark') && !html.classList.contains('mark-still')
    ? [...document.querySelectorAll('.mark-bars i')].map((el) => [el, getComputedStyle(el).transform]) : [];
  app.classList.toggle('playing', playing);
  for (const [el, t] of settle) if (t && t !== 'none') el.animate([{ transform: t }, { transform: 'none' }], { duration: 420, easing: 'cubic-bezier(.45, 0, .2, 1)' });
  document.body.classList.toggle('paused', !playing);
  $$('[data-cmd="play"]').forEach((b) => {
    b.classList.toggle('on', playing);
    b.setAttribute('aria-label', playing ? T.pause : T.play);
  });
  // A collection's play buttons show pause while its music plays; a tile's
  // stays out while its music is the current one, playing or paused.
  $$('.bigplay[data-key], .fab:is([data-key], [data-one])').forEach((b) => {
    const mine = playsThis(b), on = playing && mine;
    const glide = on !== b.classList.contains('on') && b.classList.contains('wide') ? pillGlide(b) : null;
    b.classList.toggle('on', on);
    glide?.();
    b.classList.toggle('mine', mine);
    if (b.hasAttribute('aria-label')) b.setAttribute('aria-label', on ? T.pause : T.play);
  });
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = playing ? 'playing' : 'paused';
  // Update by itself never restarts the app while music plays.
  UPD.playing(playing);
}

/** The same markup with an id on its outer element. */
const withId = (html, id) => html.replace(/^<(\w+)/, `<$1 id="${id}"`);
/* What updateNow paints, as one string: a page change with the same song only
   marks the playing rows instead of rebuilding the player and the panel. */
let nowSig = '';
const nowSigOf = (t) => [t?.id, t?.title, t?.artist, t?.album, t?.hasCover, t?.format, t?.quality, S.ctx?.key, S.ctx?.name, S.shuffle, S.repeat, S.qi, S.queue.length, S.queue[S.qi + 1], !$('#np').hidden].join('|');
function nowSoon() {
  if (nowSigOf(current()) !== nowSig) return updateNow();
  markNow();
}
function markNow() {
  const t = current();
  $$('#view .tr.current').forEach((el) => { if (el.dataset.id !== t?.id) el.classList.toggle('current', false); });
  if (t) $$(`#view .tr[data-id="${t.id}"]`).forEach((el) => el.classList.add('current'));
  const sid = sidOf(t);
  if (sid) $$(`#view .tr[data-web="${CSS.escape(sid)}"]`).forEach((el) => el.classList.add('current'));
  markLists();
  paintLikes();
}
/* Song changes: which way the music moved (the next song, or back to the one
   before) and whether a swipe already carried the cover there (the phone's
   cover and mini player slide the neighbour in under the finger). Only a new
   song id counts, so seeking, pausing and refreshes never play a transition.
   See change.js. */
const SW = { id: null, prev: null, next: null, dir: 1, quiet: 0 };
/* Two songs show the same picture: a web song's same artwork, or the same album by
   the same artist with artwork on both. Each song's cover has its own address, so
   the album tells. Drawn covers are drawn from each song's own sound: never the same. */
function sameCover(a, b) {
  if (!a || !b || a.id === b.id) return false;
  if (a.web || b.web) return !!a.art && a.art === b.art;
  const art = (t) => !!t.cover || (!!t.remote && !!t.hasCover);
  const norm = (v) => (v || '').trim().toLowerCase();
  const lead = (t) => norm((t.artist || '').split(/,|&| feat\.? | ft\.? /i)[0]); // a featured guest is still the same album
  return art(a) && art(b) && !!norm(a.album) && norm(a.album) === norm(b.album) && lead(a) === lead(b);
}
function songMove(t) {
  const go = !!t && SW.id != null && t.id !== SW.id;
  const same = go && sameCover(S.byId.get(SW.id), t);
  if (go) SW.dir = t.id === SW.prev && t.id !== SW.next ? -1 : 1;
  const quiet = go && performance.now() - SW.quiet < 600;
  if (go) SW.quiet = 0;
  SW.id = t?.id ?? null;
  SW.prev = S.queue[S.qi - 1];
  SW.next = S.queue[S.qi + 1];
  return { go, dir: SW.dir, quiet, same };
}
/** Puts a cover into its frame: as a transition when `swap` says how, else
    only when it changed (a refresh mid transition leaves it running). */
const COVER_HTML = new Map();
function setCover(id, html, swap) {
  const el = $(`#${id}`);
  html = withId(html, id);
  if (!swap && COVER_HTML.get(id) === html) return;
  COVER_HTML.set(id, html);
  const host = el.parentElement;
  if (!swap) { coverReset(host); el.outerHTML = html; return; }
  const ghost = coverOut(el);
  host.insertAdjacentHTML('beforeend', html);
  coverIn(ghost, host.lastElementChild, swap);
}
/** Over the title on the computer: where it plays from (December 2026: not twice, once at the
    top and the album over the title), else the album when it is not the song's own name. */
function overTitle(t, from = t && ctxTarget(t)) {
  if (!t) return;
  const alb = $('#npAlbum');
  const albName = t.album && t.album.toLowerCase() !== (t.title || '').toLowerCase() ? t.album : '';
  const over = from && !phone();
  alb.innerHTML = over ? `${esc(T.playingFrom)} <b>${esc(from.name)}</b>` : esc(albName);
  alb.classList.toggle('from', !!over);
  const albTo = over ? from.href : albName ? albumHref(t) : null;
  if (albTo) alb.href = albTo; else alb.removeAttribute('href');
  if (over && from.spot != null) alb.dataset.spot = from.spot; else delete alb.dataset.spot;
}
/** Repeat's button: off, on, or on with a small 1 for this song. While another device plays: on or off there. */
function paintRepeat() {
  const one = S.repeat === 'one' && !remote();
  for (const b of $$('[data-cmd="repeat"]')) {
    b.setAttribute('aria-pressed', !!S.repeat);
    b.setAttribute('aria-label', one ? w('repeat.one') : T.repeat);
    b.querySelector('use')?.setAttribute('href', one ? '#i-repeat-one' : '#i-repeat');
  }
  glyphRepeat($$('[data-cmd="repeat"]'), one ? 'one' : S.repeat ? 'all' : false);
}
/** Shuffle's buttons: on or off (here, or there while another device plays). */
function paintShuffle() {
  const bs = $$('[data-cmd="shuffle"]');
  for (const b of bs) b.setAttribute('aria-pressed', !!S.shuffle);
  glyphShuffle(bs, S.shuffle);
}
function updateNow() {
  const t = current();
  SLOTS?.soon();
  nowSig = nowSigOf(t);
  const sw = songMove(t);
  askAhead();
  $('#app').classList.toggle('has-song', !!t);
  paintHit();
  paintShuffle();
  paintRepeat();
  if (t) {
    const artist = t.artist || T.unknownArtist;
    // The full view shows the change when it is open; under it the player bar
    // changes at once. A swipe already moved the cover and the words itself.
    // Mid flight (morph.js) the flying cover shows the change itself and the words are its own.
    const fly = flying();
    const big = sw.go && !np.hidden && !fly, bar = sw.go && np.hidden && !sw.quiet, dir = sw.dir;
    if (big) settleText();
    const npBlocks = big ? blocksOut($$('.np-side > :not(.np-meta)'), $('.np-side')) : null;
    const npWords = big && !sw.quiet ? textOut($('.np-titles'), dir) : null;
    const pHeart = bar ? blocksOut([$('#pLike')], $('.p-now')) : null;
    const pWords = bar ? textOut($('.p-meta'), dir) : null;
    const was = big ? [$('#npFrom').textContent, $('#npQuality').textContent, $('#npAlbum').textContent] : null;
    setCover('pCover', cover(t, 'sm'), bar && { dir, travel: 0, from: .9, out: .94, same: sw.same });
    // One line each, scrolling when too long (marquee.js); a new song starts them again.
    const line = { restart: sw.go }, words = esc(t.title), by = artistLinks(t.artist);
    setLine($('#pTitle'), words, line);
    setLine($('#npTitle'), words, line);
    // The bar marks only the exception, like a row: a song that is not on this computer.
    setLine($('#pArtist'), (fromNow(t) && fromNow(t) !== 'here' ? awayMark(sourceLine(t)) : '') + by, line);
    setLine($('#npArtist'), by, line);
    $('#pTitle').href = t.album ? `#/album/${encodeURIComponent(`${t.album}|${t.artist}`)}` : '#/songs';
    $('#pLike').dataset.like = $('#npLike').dataset.like = t.id;
    setCover('npCover', cover(t, 'xl'), big && !sw.quiet && { dir, same: sw.same, onStart: beatBackdrop });
    if (fly && sw.go) { morphSong(); beatBackdrop(); }
    // No format or quality under the seek bar (December 2026: nothing to do with it there;
    // the song lists' Quality column still shows it when wanted). What it plays from instead, quietly.
    $('#npQuality').textContent = sourceLine(t);
    const from = ctxTarget(t);
    const fromHtml = from ? `${esc(T.playingFrom)} <b>${esc(from.name)}</b>` : '';
    $('#npFrom').outerHTML = from?.href ? `<a class="np-from" id="npFrom" href="${from.href}"${spotAttr(from)}>${fromHtml}</a>` : `<span class="np-from" id="npFrom">${fromHtml}</span>`;
    overTitle(t, from);
    if (!$('#np').hidden) beatSong(t);
    topUpQueue();
    paintUpNext(dir);
    pWords?.();
    pHeart?.();
    if (big) {
      npWords?.();
      npBlocks?.();
      if ($('#npFrom').textContent !== was[0]) fadeIn([$('#npFrom')]);
      if (sw.quiet && $('#npAlbum').textContent !== was[2]) fadeIn([$('#npAlbum')]);
      if ($('#npQuality').textContent !== was[1]) fadeIn([$('#npQuality')], { delay: 100 });
    }
    document.title = `${t.title} · ${artist}`;
    if ('mediaSession' in navigator) {
      const url = pictureUrl(t) || ART.urls.get(artKey(t));
      navigator.mediaSession.metadata = new MediaMetadata({
        title: t.title, artist, album: t.album || '',
        artwork: url ? [{ src: url, sizes: '512x512', type: t.cover?.type || (t.hasCover ? 'image/jpeg' : 'image/webp') }] : [],
      });
    }
  } else {
    coverReset($('#pCover').parentElement);
    COVER_HTML.delete('pCover');
    $('#pCover').innerHTML = MARK;
    // Nothing playing: the corner stays empty (app.css hides it), no words asking for a song.
    setLine($('#pTitle'), '');
    setLine($('#pArtist'), '');
    $('#pTitle').removeAttribute('href');
    document.title = 'Still Music';
  }
  // The playing row, the playing collection and the panel follow the song.
  $$('.tr.current').forEach((el) => el.classList.remove('current'));
  if (t) $$(`.tr[data-id="${t.id}"]`).forEach((el) => el.classList.add('current'));
  // Found songs (listened to, or kept from a source) light up their search row too.
  const sid = sidOf(t);
  if (sid) $$(`.tr[data-web="${CSS.escape(sid)}"]`).forEach((el) => el.classList.add('current'));
  markLists();
  paintLikes();
  renderSide();
  updatePlaying();
  connectSoon();
  paintRecentShelf();
}

if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession;
  ms.setActionHandler('play', () => (remote() ? (C.session.playing ? null : takeHere()) : chain.play()));
  ms.setActionHandler('pause', () => (remote() ? tell('pause') : chain.pause()));
  ms.setActionHandler('nexttrack', next);
  ms.setActionHandler('previoustrack', prev);
  try { ms.setActionHandler('seekto', (e) => { if (remote()) seekThere(e.seekTime); else audio.currentTime = e.seekTime; }); } catch {}
}


/* ----------------------------------------------------------------- likes */

/* Liking a song only being listened to (found, not kept) keeps it first. The heart
   fills at the tap and stays full while it downloads; once it is in, the kept copy
   is liked. A second tap meanwhile takes the like back (the download goes on). */
const LIKING = new Set();
/** The kept copy of a found song's id, if it is in the library. */
const keptOfFound = (id) => mineOf(WEB.songs.get(id.slice(id.indexOf(':') + 1)));
/** Whether a heart shows full: the song is liked, or it is a found song being liked or kept and liked. */
const hearted = (id) => isLiked(id) || (isFoundId(id) && (LIKING.has(id) || isLiked(keptOfFound(id)?.id)));
/* Liking: the gem turns in, rocks once as it lands, and one thin ring opens from it (
   December 2026, picked from three review rounds; app.css gem-in). Every gem of that song
   on screen plays it, so a like from a menu or the Calculator key shows in the row and the
   player too. Unliking only settles. */
function popHeart(id, on = true, also = null) {
  if (on) haptic('tick');
  const gems = new Set([...document.querySelectorAll(`[data-like="${CSS.escape(id)}"]`), also].filter(Boolean));
  for (const b of gems) {
    if (!b.getClientRects().length) continue;
    b.classList.remove('pop', 'unpop'); void b.offsetWidth; b.classList.add(on ? 'pop' : 'unpop');
    b.querySelector('.gem-fx')?.remove();
    if (!on || still.matches) continue;
    const fx = document.createElement('span');
    fx.className = 'gem-fx';
    fx.setAttribute('aria-hidden', 'true');
    fx.innerHTML = '<b></b>';
    b.append(fx);
    setTimeout(() => fx.remove(), 760);
  }
  // The Liked songs row takes the song in a moment later: its gem gives one small beat (8 %), no turn.
  const kept = on && !still.matches ? $('#libRows [data-key="liked"] .cover .ic') : null;
  if (kept?.getClientRects().length) {
    for (const a of kept.getAnimations()) a.cancel();
    kept.animate([{ scale: 1 }, { scale: 1.08, offset: .4 }, { scale: 1 }], { duration: 360, delay: 260, easing: EASE });
  }
}
function toggleLike(id, btn, quiet = false) {
  if (isFoundId(id)) {
    const mine = keptOfFound(id);
    if (mine) return toggleLike(mine.id, btn);
    if (LIKING.delete(id)) return paintLikes();
    LIKING.add(id);
    paintLikes();
    popHeart(id);
    return getSong(id.slice(id.indexOf(':') + 1)).then((t) => {
      const want = LIKING.delete(id);
      if (t && want && !isLiked(t.id)) toggleLike(t.id, null, true); // the found gem already played it
      else paintLikes();
    });
  }
  const at = S.likes.indexOf(id);
  if (at >= 0) S.likes.splice(at, 1);
  else S.likes.unshift(id);
  likesChanged();
  store.set('likes', S.likes);
  // The listening profile hears it too: a like taken back and given again soon after is
  // the song wanted now (listening-profile.js), not only a song liked once.
  rec.profile.record(at < 0 ? 'like' : 'unlike', id);
  if (at < 0) { untouch('unlike', id); touch('like', id); } else { untouch('like', id); touch('unlike', id); }
  rec.refresh();
  likeLog[id] = { on: at < 0, at: Date.now() };
  store.set('like-log', likeLog);
  likeSeen[id] = likeLog[id].at;
  store.set('like-seen', likeSeen);
  syncHome(); // Send the tap now so other devices can play the same gem motion.
  paintLikes();
  if (!quiet) popHeart(id, at < 0, btn); // btn: a found song's gem, named by its found id
  const n = $('.li[data-key="liked"] .li-sub');
  if (n) n.textContent = T.songsCount(likedTracks().length);
  if (location.hash === '#/liked') render();
}
/* The Calculator key (KDE runs `still-music --like`): likes or unlikes what
   plays and says so in a system notification with the cover, like Spotify did. */
DESK?.onCommand?.((c, at) => {
  if (c === 'like') likeFromKey();
  if (c === 'play-pause') toggle(at);
  if (c === 'next') next();
  if (c === 'previous') prev();
});
async function likeFromKey() {
  const t = current();
  if (!t) return DESK.notify({ title: 'Still Music', body: T.nothingPlaying });
  const on = !hearted(t.id);
  toggleLike(t.id);
  DESK.notify({ title: on ? T.likedNote : T.unlikedNote, body: [t.title, t.artist].filter(Boolean).join('\n'), image: await coverPng() });
}
/** The playing song's cover (real or drawn) as a small PNG for the notification. */
function coverPng() {
  const src = $('#pCover img')?.currentSrc || $('#pCover img')?.src;
  if (!src) return Promise.resolve(null);
  return new Promise((done) => {
    const im = new Image();
    if (!/^(blob|data):/.test(src)) im.crossOrigin = 'anonymous';
    im.onload = () => {
      try {
        const c = document.createElement('canvas');
        c.width = c.height = 256;
        c.getContext('2d').drawImage(im, 0, 0, 256, 256);
        done(c.toDataURL('image/png'));
      } catch { done(null); }
    };
    im.onerror = () => done(null);
    im.src = src;
  });
}
function paintLikes() {
  SLOTS?.soon();
  $$('[data-like]').forEach((b) => {
    const on = hearted(b.dataset.like);
    if (b.getAttribute('aria-pressed') === String(on)) return;
    b.setAttribute('aria-pressed', on);
    b.setAttribute('aria-label', on ? T.unlike : T.like);
    b.querySelector('use')?.setAttribute('href', on ? '#i-gem-filled' : '#i-gem');
  });
}

/* ------------------------------------------------------------- the panels */

/** A heart for any song, playing or not. */
function likeBtn(id, cls, tag = 'button') {
  const on = hearted(id);
  return `<${tag} class="like ${cls}" data-like="${id}" ${tag === 'button' ? 'type="button"' : 'role="button" tabindex="0"'} aria-pressed="${on}" aria-label="${esc(on ? T.unlike : T.like)}">${icon(on ? 'gem-filled' : 'gem')}</${tag}>`;
}
const GRIP = `<span class="grip" aria-hidden="true"><svg class="ic"><use href="#i-grip"/></svg></span>`;
function miniRow(t, { q, play, key, grip } = {}) {
  const data = q !== undefined ? `data-q="${q}"` : `data-now="${t.id}"`;
  // A div, not a button, so each artist inside can be its own link.
  return `<div class="mrow-w${grip ? ' can-move' : ''}"${key ? ` data-key="${esc(key)}"` : ''}>${grip ? GRIP : ''}<div class="mrow" role="button" tabindex="0" ${data} data-id="${esc(t.id)}">${cover(t, 'ms')}<span class="tt"><span class="t">${esc(t.title)}</span><span class="a">${artistLinks(t.artist)}</span></span></div>${likeBtn(t.id, 'mlike')}</div>`;
}

/** Hidden (a pack's or your layout), only the song's own sound still opens there: it has no other place. */
const sideOpen = () => !!current() && !!S.panel && !phone() && (LAYOUT.places.playing !== 'hidden' || S.panel === 'sound' || S.panel === 'queue');
// The column opens at once and the panel slides in; closing, the panel
// fades out first and only then gives its column back.
function showSide(open) {
  const app = $('#app');
  if (open) {
    clearTimeout(showSide.t);
    // Already showing: a refresh of what is in it, so nothing slides.
    if (app.classList.contains('side-open') && !app.classList.contains('side-closing')) return;
    app.classList.remove('side-closing');
    app.classList.add('side-open', 'side-entering');
    clearTimeout(showSide.e);
    showSide.e = setTimeout(() => app.classList.remove('side-entering'), 460);
    return;
  }
  if (!app.classList.contains('side-open') || app.classList.contains('side-closing')) return;
  clearTimeout(showSide.e);
  app.classList.remove('side-entering');
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) { app.classList.remove('side-open', 'side-np'); return; }
  app.classList.add('side-closing');
  showSide.t = setTimeout(() => app.classList.remove('side-open', 'side-closing', 'side-np'), 170);
}
/* Leaving covers, words and rows (change.js) are not in the markup, so a
   refresh would drop them, and it would show a cover still waiting for its
   image: they step aside while the panel is patched and come back after. */
function keepSwaps(root) {
  const gone = [...root.querySelectorAll('.swap-ghost, .swap-old')].map((g) => [g, g.parentElement, g.parentElement.firstElementChild === g]);
  const waiting = [...root.querySelectorAll('[data-swap]')].map((e) => [e, e.getAttribute('style')]);
  for (const [g] of gone) g.remove();
  return () => {
    for (const [g, p, first] of gone) if (p.isConnected) (first ? p.prepend(g) : p.append(g));
    for (const [e, style] of waiting) if (e.isConnected) { e.dataset.swap = 'wait'; e.setAttribute('style', style); }
  };
}
const SIDE_NOW = { id: null, panel: null };
/** The side panel's queue, open in its card or not (kept). An older 'queue' panel opens it. */
const SIDEQ = { open: !!store.get('side-queue', false) };
/** Every song to come, for the open card: the songs from where it plays, autoplay's, and what
    autoplay would add (faded), each part named once there is more than one. */
function queueRows(t, key, named = false) {
  const rest = S.queue.slice(S.qi + 1).map((id, k) => [S.byId.get(id), S.qi + 1 + k]).filter(([u]) => u);
  const fromCtx = rest.filter(([, i]) => i < S.autoFrom), fromAuto = rest.filter(([, i]) => i >= S.autoFrom);
  const preview = !rest.length || S.qi + 1 >= S.queue.length ? autoplayPicks(5) : [];
  const grip = !remote(), parts = (fromCtx.length ? 1 : 0) + (fromAuto.length ? 1 : 0) + (preview.length ? 1 : 0);
  const row = ([u, i]) => miniRow(u, { q: i, key: key(u.id, i), grip });
  return (fromCtx.length ? (named || parts > 1 ? `<h4 data-key="h:ctx">${esc(S.ctx ? T.nextFrom(S.ctx.name) : T.nextUp)}</h4>` : '') + fromCtx.slice(0, 60).map(row).join('') : '')
    + (fromAuto.length ? `<h4 data-key="h:auto">${esc(T.autoplay)}</h4>${fromAuto.slice(0, 40).map(row).join('')}` : '')
    + (preview.length ? `<h4 data-key="h:pre">${esc(T.autoplayNext)}</h4><div class="faded">${preview.map((u) => miniRow(u, { key: 'p:' + u.id })).join('')}</div>` : '');
}
/* Opening the queue: the card grows down to hold it on the strip spring while the cards under it
   fade and sink away, its new rows fade in one after another; closing, it shrinks back to one row
   and the cards come back. Reduced motion: it changes at once. */
function toggleSideQueue() {
  const opening = !SIDEQ.open;
  const set = () => { SIDEQ.open = opening; store.set('side-queue', opening); };
  if (!sideOpen() || S.panel !== 'np') { set(); S.panel = 'np'; store.set(panelKey(), 'np'); return renderSide(); }
  const sc = $('#sideIn .side-scroll'), card = sc?.querySelector(':scope > .card.next');
  if (!card || still.matches) { set(); return renderSide(); }
  for (const a of card.getAnimations()) if (a.id === 'sideq') a.cancel();
  const sr = sc.getBoundingClientRect(), cr = card.getBoundingClientRect();
  const h0 = Math.min(cr.height, sr.bottom - cr.top + 40);
  // Opening: the cards under it leave as they show now (they are gone from the page).
  const ghosts = opening ? [...sc.querySelectorAll(':scope > .card:not(.next)')].map((c) => {
    const r = c.getBoundingClientRect(), g = c.cloneNode(true);
    g.removeAttribute('data-key'); g.inert = true; g.setAttribute('aria-hidden', 'true');
    Object.assign(g.style, { position: 'absolute', top: `${r.top - sr.top + sc.scrollTop}px`, left: `${r.left - sr.left}px`, width: `${r.width}px`, margin: '0', pointerEvents: 'none' });
    return g;
  }) : [];
  const had = new Set(card.querySelectorAll('.next-list [data-key]'));
  set();
  renderSide();
  const card2 = sc.querySelector(':scope > .card.next');
  if (!card2) return;
  for (const g of ghosts) {
    sc.append(g);
    g.animate([{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateY(16px)' }], { duration: MOTION.listFade, easing: 'cubic-bezier(0, 0, .58, 1)', fill: 'forwards' }).finished.then(() => g.remove(), () => g.remove());
  }
  const r2 = card2.getBoundingClientRect(), h1 = Math.min(r2.height, sr.bottom - r2.top + 40);
  if (Math.abs(h1 - h0) > 1) {
    card2.style.overflow = 'hidden';
    const a = card2.animate([{ height: `${h0}px` }, { height: `${h1}px` }], { ...SETTLE, id: 'sideq' });
    const done = () => { card2.style.overflow = ''; };
    a.finished.then(done, done);
  }
  if (opening) {
    const fresh = [...card2.querySelectorAll('.next-list > [data-key], .next-list > .faded > [data-key], .switch-row')].filter((r) => !had.has(r) && r.getBoundingClientRect().top < sr.bottom);
    fadeIn(fresh.slice(0, 14), { delay: 60, step: 22 });
  } else {
    if (sc.scrollTop) sc.scrollTo({ top: 0, behavior: 'smooth' });
    fadeIn([...sc.querySelectorAll(':scope > .card:not(.next)')], { delay: 140, step: 40 });
  }
}
/** Base: the queue as a view of its own in the panel, what plays on top of it. */
function queueView(t, key) {
  return `<div class="side-head queue-head"><h2>${esc(T.queue)}</h2>${panelClose()}</div>
    <div class="side-scroll"><h3 data-key="h:now">${esc(T.nowPlaying)}</h3>${miniRow(t, { key: 'now:' + t.id })}
      <section class="card next open" data-key="next"><div class="next-list"${remote() ? '' : ' data-reorder'}>${queueRows(t, key, true)}</div>${autoplayRow()}</section></div>`;
}
const autoplayRow = () => (hears() ? `<label class="switch-row"><span><b>${esc(T.autoplay)}</b><span class="sub">${esc(T.autoplayText)}</span></span>
            <input type="checkbox" class="switch" data-cmd="autoplay" ${S.autoplay ? 'checked' : ''}></label>` : '');
const panelClose = () => `<button class="ib sm" data-cmd="panel-close" aria-label="${esc(T.close)}" title="${esc(T.close)}">${icon('close')}</button>`;
function renderSide() {
  if (S.panel === 'queue' && !baseDesk()) S.panel = 'np'; // only Base has the queue as a view of its own
  const open = sideOpen();
  showSide(open);
  fitLib();
  paintPlaces();
  $$('[data-cmd="panel-np"]').forEach((b) => b.setAttribute('aria-pressed', open && S.panel !== 'queue'));
  $('.p-queue').setAttribute('aria-pressed', open && S.panel === 'queue');
  // Portrait: the dock and the player bar are one surface; with now playing in
  // it the bar drops its own cover and words (app.css), and its button folds
  // the details away or brings them back.
  const npBtn = $('.p-right [data-cmd="panel-np"]');
  const npLabel = !isTall() || baseDesk() ? T.nowPlayingView : open && S.panel === 'np' ? T.hideDetails : T.showDetails;
  npBtn.setAttribute('aria-label', npLabel);
  npBtn.title = npLabel;
  if (open) $('#app').classList.toggle('side-np', S.panel === 'np');
  if (!open) return;
  const t = current();
  const el = $('#sideIn');
  // Another song or another panel starts at the top; a refresh keeps its place.
  const fresh = el.dataset.for !== `${S.panel}:${t.id}`;
  el.dataset.for = `${S.panel}:${t.id}`;
  // No close button: the panel closes when its edge is pulled narrow (seams below).
  // The queue has a way back to now playing, where the bar's panel button used to lead.
  const back = `<button class="ib sm" data-cmd="panel-np" aria-label="${esc(T.nowPlaying)}" title="${esc(T.nowPlaying)}">${icon('back')}</button>`;
  // A new song in a panel already showing changes like the full view does.
  const app = $('#app');
  const showing = SIDE_NOW.panel === S.panel && app.classList.contains('side-open') && !app.classList.contains('side-entering') && np.hidden;
  const moved = showing && SIDE_NOW.id != null && SIDE_NOW.id !== t.id, other = SIDE_NOW.id !== t.id;
  const dir = SW.id === t.id ? SW.dir : 1;
  const same = moved && sameCover(S.byId.get(SIDE_NOW.id), t);
  SIDE_NOW.id = t.id;
  SIDE_NOW.panel = S.panel;
  const key = rowKeys();

  // The song's own sound (songsound.js) as the panel's page (December 2026).
  // It is drawn once per song: the sliders keep their state while it shows.
  if (S.panel === 'sound') {
    if (t.web) { S.panel = 'np'; return renderSide(); }
    if (!fresh && el.querySelector('.song-sound')) return;
    el.innerHTML = SS.html(t, { back });
    SS.bind(el, t.id, () => { S.panel = 'np'; renderSide(); });
    return;
  }
  if (S.panel === 'queue') {
    patch(el, queueView(t, key));
    scanLines(el);
  } else {
    // The queue opens inside its card (December 2026: not a page of its own): the card reaches
    // down with every song to come, the cards under it step aside, the cover stays on top.
    const QX = SIDEQ.open && !baseDesk();
    const sim = QX ? [] : similar(t, S.tracks, 5);
    const nx = S.byId.get(S.queue[S.qi + 1]) || autoplayPicks(1)[0];
    const sc0 = el.querySelector('.side-scroll');
    let swap = null;
    if (moved && sc0) {
      const frame = sc0.querySelector(':scope > .side-cover');
      const old = frame?.querySelector(':scope > .cover:not(.swap-old)');
      // Measured before anything changes: the leaving cover stops taking room once it is lifted out.
      const blocks = blocksOut(sc0.querySelectorAll(':scope > :not(.side-cover, .side-meta)'), sc0);
      // The list moves on by a whole row: the next song goes up and out as it becomes this one,
      // the one after it comes up from below (December 2026: "dass du die Motion fühlst").
      const next = listOut(sc0.querySelector(':scope > .card.next > .next-list'), ':scope > [data-key], :scope > .faded > [data-key]', { start: true, travel: 1, fade: MOTION.fade });
      const words = textOut(sc0.querySelector('.side-meta .tt'), dir);
      swap = { blocks, next, words, ghost: old ? coverOut(old) : null };
    }
    const restore = keepSwaps(el);
    const was = swap ? new Map([...sc0.children].map((c) => [c, c.innerHTML])) : null;
    // The cover is keyed by its song, so a new song gets a new frame and the old one can leave.
    // Where the song plays from and its sound and file show only when asked (Settings, Layout).
    const from = shows('side-from'), details = store.get('side-details', false);
    patch(el, `<div class="side-head${from ? '' : ' bare'}">${from ? ctxHead(t) : ''}${from && baseDesk() ? panelClose() : ''}</div>
      <div class="side-scroll">
        <button class="side-cover" data-key="cover" data-cmd="big" aria-label="${esc(T.fullView)}">${cover(t, 'side').replace(/^<span/, `<span data-key="cov:${esc(t.id)}"`)}</button>
        <div class="side-meta" data-key="meta">
          <div class="tt"><a class="t mq" data-mq="auto" href="${t.album ? `#/album/${encodeURIComponent(`${t.album}|${t.artist}`)}` : '#/songs'}">${esc(t.title)}</a>
          <span class="a mq" data-mq="auto">${artistLinks(t.artist)}</span>
          ${sourceLine(t) ? `<span class="src" data-key="src">${esc(sourceLine(t))}</span>` : ''}</div>
          <span class="side-acts">${t.web ? '' : `<button class="ib sm toggle" data-song-sound="${esc(t.id)}" aria-pressed="${!plainAdjust(t.adjust)}" aria-label="${esc(SS.T.menu)}" title="${esc(SS.T.menu)}">${icon('equalizer')}</button>`}<button class="ib sm like" data-like="${t.id}">${icon('gem')}</button></span>
        </div>
        ${nx ? `<section class="card next${QX ? ' open' : ''}" data-key="next"><div class="card-head"><h3>${esc(T.nextInQueue)}</h3><button class="ib sm toggle" data-cmd="panel-queue" aria-pressed="${QX}" aria-label="${esc(QX ? T.closeQueue : T.openQueue)}" title="${esc(QX ? T.closeQueue : T.openQueue)}">${icon('queue')}</button></div>
          <div class="next-list"${QX && !remote() ? ' data-reorder' : ''}>${QX ? queueRows(t, key) : S.queue[S.qi + 1] ? miniRow(nx, { q: S.qi + 1, key: key(nx.id, S.qi + 1) }) : `<div class="faded">${miniRow(nx, { key: 'p:' + nx.id })}</div>`}</div>
          ${QX ? autoplayRow() : ''}</section>` : ''}
        ${QX ? '' : sim.length ? `<section class="card" data-key="similar"><div class="card-head"><h3>${esc(T.similar)}</h3>
          <button class="ib sm" data-cmd="radio" aria-label="${esc(T.startRadio)}" title="${esc(T.startRadio)}">${icon('radio')}</button></div>
          ${sim.map((u) => miniRow(u)).join('')}</section>`
            : hears() && !t.v ? `<section class="card" data-key="similar"><h3>${esc(T.similar)}</h3><p class="sub">${esc(T.notHeard)}</p>${listenSpot()}</section>` : ''}
        ${details && !t.web && !QX ? SS.card(t) : ''}
        ${details && !QX ? `<section class="card file" data-key="file"><h3>${esc(T.fileInfo)}</h3>
          <p><b>${esc([t.format, t.quality].filter(Boolean).join(' ') || '')}</b></p>
          <p class="sub fname">${esc(t.file || '')}</p>
          ${t.path ? `<button class="pill" data-cmd="show-file">${icon('folder')}${esc(T.showFile)}</button>` : ''}
        </section>` : ''}
      </div>`);
    restore();
    scanLines(el);
    const sc = el.querySelector('.side-scroll');
    if (sc && fresh && sc.scrollTop) { window.StillUI.quietScroll(sc); sc.scrollTop = 0; }
    // A new song without a transition (the panel was out of sight): nothing may stay behind.
    if (!swap && other && sc?.querySelector(':scope > .side-cover')) coverReset(sc.querySelector(':scope > .side-cover'));
    if (swap && sc) {
      const frame = sc.querySelector(':scope > .side-cover');
      const now = frame?.querySelector(':scope > .cover:not(.swap-old)');
      if (swap.ghost && now && swap.ghost !== now) { if (swap.ghost.parentElement !== frame) frame.prepend(swap.ghost); coverIn(swap.ghost, now, { dir, same, axis: 'y', travel: .06 }); }
      swap.words?.();
      swap.next?.(dir);
      // Cards and words that changed with the song fade in where they stand.
      fadeIn([...sc.children].filter((c) => !c.matches('.side-cover, .side-meta, .card.next') && was.get(c) !== c.innerHTML), { delay: 40, step: 30 });
      swap.blocks?.();
    }
  }
  paintLikes();
  paintListen();
  paintSideGlow();
  syncBeat();
}

/* ------------------------------------------------------------ full view */

const np = $('#np');
let npReturn = null;
// `follow`: a finger is pulling the sheet up; gestures.js moves it. Else the
// button clicked, if any: on the computer the cover flies from there (morph.js).
const morphs = () => !phone() && !still.matches;
function openNp(follow) {
  if (!current()) return;
  note('full');
  if (follow !== true && morphs()) {
    if (np.hidden) npReturn = document.activeElement;
    else if (np.classList.contains('open')) return;
    clearTimeout(closeNp.t);
    // The big cover lands at rest and eases into the bounce from there (beatStart); the
    // side cover flies from where its bounce has it, then rests under the flight.
    cancelAnimationFrame(BEAT.raf); BEAT.raf = 0;
    Object.assign($('.np-beat').style, { scale: '', willChange: '' });
    document.body.classList.add('np-up');
    np.hidden = false;
    np.classList.add('open');
    fitNp(false); // portrait or not, before the cover's landing place is measured
    beatSong(current());
    beatBackdrop();
    morphOpen(np, follow);
    beatStop();
    focusNp();
    return;
  }
  npReturn = document.activeElement;
  document.body.classList.add('np-up');
  np.hidden = false;
  fitNp(false);
  beatSong(current());
  beatStart();
  beatBackdrop(); // also with reduced motion, where the beat loop never runs
  if (follow === true) { np.style.transition = 'none'; np.classList.add('open'); return; }
  requestAnimationFrame(() => requestAnimationFrame(() => np.classList.add('open')));
  focusNp();
}
// On the computer there is no close button (the background, Escape, the player's cover close it): the view itself takes focus.
function focusNp() { (phone() ? $('[data-cmd="big-close"]') : np).focus({ preventScroll: true }); }
// `now`: a finger already slid it away, so hide it without a second slide.
function closeNp(now) {
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  // The side panel's light fades back in while the full view leaves.
  document.body.classList.remove('np-up');
  if (now !== true && np.classList.contains('morph')) {
    if (!np.classList.contains('open')) return;
    morphClose(np);
    npReturn?.focus?.({ preventScroll: true });
    return;
  }
  np.classList.remove('open');
  if (now === true) {
    np.hidden = true;
    syncBeat();
    np.style.translate = '';
    np.style.transition = '';
  } else {
    clearTimeout(closeNp.t);
    closeNp.t = setTimeout(() => { if (!np.classList.contains('open')) { np.hidden = true; syncBeat(); } }, 480);
  }
  npReturn?.focus?.({ preventScroll: true });
}

/** Base's button for it: the full view on the whole screen. Leaving either (Escape too) leaves both. */
function fullScreen(el) {
  if (!current()) return;
  openNp(el);
  document.documentElement.requestFullscreen().catch(() => {}); // refused: the full view in its window
}
document.addEventListener('fullscreenchange', () => { if (!document.fullscreenElement && np.classList.contains('open')) closeNp(); });
// A link in the full view (artist, album, where it plays from) opens its page under it.
np.addEventListener('click', (e) => { if (e.target.closest('a[href^="#/"]')) closeNp(); });
// On the computer a click on the background (anywhere but the cover, the words, the controls and the queue) closes it.
np.addEventListener('click', (e) => {
  if (phone() || !np.classList.contains('open') || e.button !== 0) return;
  if (e.target.closest('.np-art, .np-titles, .np-meta button, .np-seek, .np-ctl, .np-speed, .np-queue li, .np-from, a, button, input')) return;
  if (getSelection()?.toString()) return;
  closeNp();
});
initMorph({
  landed: () => beatStart(),
  // The big cover flies back from where its bounce is; the side cover it lands on waits at
  // rest (hidden under the flight) and eases into the bounce once it is there.
  hold: () => { cancelAnimationFrame(BEAT.raf); BEAT.raf = 0; for (const c of $$('#side .side-cover > .cover')) c.style.transform = ''; },
  closed: () => syncBeat(),
  sidePanel: () => sideOpen() && S.panel === 'np',
});
/* Portrait (isTall): the full view stacks the cover over the words and gives
   Up next the rest of the height (`.np.tall` in app.css). Crossing the line
   while the view shows, the cover glides from where it was (FLIP). */
function fitNp(glide = true) {
  const tall = isTall();
  if (tall !== np.classList.contains('tall')) {
    const go = glide && !np.hidden ? layoutOut($$('.np-art, .np-side > *')) : null;
    np.classList.toggle('tall', tall);
    refitLine($('#npTitle'));
    go?.();
  } else refitLine($('#npTitle'));
}
new ResizeObserver(() => { if (!np.hidden) fitNp(); }).observe(np);

/* The cover bounces to the kick. Each song is decoded once and its kicks
   found in a worker (impacts.js tells a kick from a bass note, a snare's
   leak or a voice), with its tempo and how hard it hits. The kicks and,
   rounder and smaller, the bass notes between them are blended by how clear
   each is (bounceOf); a soft song moves less and slower, in long rounded
   swells, a hard one keeps the snap. Never the snare, claps or vocals, and
   with nothing to follow the cover stays still. Because the hits are known
   ahead, the cover leans back just before one lands and swells into it, then
   settles. (A sway with the bass and a slow breath without kicks were tried,
   December 2026, and taken out: only the bounce moves it.) */
const BEAT = {
  raf: 0, id: null, data: null, worker: null, jobs: new Map(), cache: new Map(), mod: null,
  x: 0, v: 0, k: 0, last: 0, bgSrc: null, bgTick: 0, layer: 0, on: false,
};
const beatMod = () => (BEAT.mod ||= import('./impacts.js'));
function beatWorker() {
  if (BEAT.worker) return BEAT.worker;
  BEAT.worker = new Worker(new URL('./impacts-worker.js', import.meta.url), { type: 'module' });
  BEAT.worker.onmessage = ({ data }) => { BEAT.jobs.get(data.id)?.(data); BEAT.jobs.delete(data.id); };
  BEAT.worker.onerror = (e) => { for (const done of BEAT.jobs.values()) done({ error: e.message || 'worker failed' }); BEAT.jobs.clear(); };
  return BEAT.worker;
}
async function impactsOf(t) {
  if (BEAT.cache.has(t.id)) return BEAT.cache.get(t.id);
  const job = (async () => {
    // A song only being listened to (a plugin's, not kept) is measured from the stream it plays from,
    // so its cover bounces too (December 2026: only downloaded songs bounced).
    const src = DESK?.impactsOf && (songSrc(t) || (t.web && home.connected ? { url: home.previewUrl(sidOf(t)) } : null));
    let r = src ? await DESK.impactsOf(src).catch((err) => { console.warn('impacts on desktop', err); return null; }) : null;
    if (!r) r = await impactsHere(t);
    const mod = await beatMod();
    // Found by an older impacts.js (a desktop main process not restarted): find it here.
    if (r.v !== mod.VERSION) r = await impactsHere(t).catch(() => r);
    const b = mod.bounceOf(r);
    const W = b?.W || 60;
    return { ...r, kidx: b?.idx || null, W, lead: peakLead(mod, b?.idx, W), bounce: b && { punch: b.punch, kick: b.kick, body: b.body, n: b.n } };
  })().catch((err) => { console.warn('impacts', t.title, err); return null; });
  BEAT.cache.set(t.id, job);
  while (BEAT.cache.size > 40) BEAT.cache.delete(BEAT.cache.keys().next().value);
  return job;
}
/* How far ahead of a hit the spring must sample for the cover to peak on it (docs/connect-clock.md):
   the song's strongest kernel alone at time zero, the spring run over it from rest in 4 ms steps,
   the time of its top. As android/tools/impacts-fixtures.mjs peakLead, the phone's reference. */
function peakLead(mod, idx, W) {
  if (!idx?.ht?.length) return 1 / W;
  let j = 0;
  for (let i = 1; i < idx.hs.length; i++) if (idx.hs[i] > idx.hs[j]) j = i;
  const one = { ...idx, ht: [0], last: 0 };
  for (const k of ['hs', 'hw', 'hr', 'hp', 'hq2', 'hq', 'hd']) one[k] = [idx[k][j]];
  let x = 0, v = 0, peak = 0, lead = 0;
  for (let i = -75; i <= 75; i++) {
    const t = i * .004;
    v += (W * W * (mod.pulseAt(one, t) - x) - 2 * W * v) * .004;
    x += v * .004;
    if (x > peak) { peak = x; lead = t; }
  }
  return lead;
}
async function impactsHere(t) {
  const file = await fileOf(t);
  impactsOf.ctx ||= new OfflineAudioContext(1, 1, 22050);
  const buf = await impactsOf.ctx.decodeAudioData(await file.arrayBuffer());
  const chans = Array.from({ length: buf.numberOfChannels }, (_, c) => buf.getChannelData(c).slice());
  const res = await new Promise((done) => {
    BEAT.jobs.set(t.id, done);
    beatWorker().postMessage({ id: t.id, chans, rate: buf.sampleRate }, chans.map((ch) => ch.buffer));
  });
  if (res.error || !res.r) throw new Error(res.error || 'no impacts');
  return res.r;
}
function beatSong(t) {
  if (!t || BEAT.id === t.id) return;
  BEAT.id = t.id;
  BEAT.data = null;
  // Another device playing: its song is analysed here all the same, and the cover follows
  // that device's place (December 2026: the big view bounces whichever device plays).
  if (still.matches || !bounceGain()) return;
  impactsOf(t).then((d) => { if (BEAT.id === t.id) { BEAT.data = d; beatWake(); } });
}
function beatStart() {
  if (still.matches || !(BEAT.g = bounceGain())) return;
  BEAT.on = true;
  if (BEAT.raf) return;
  // From rest every time it starts (a cover that just landed, here or in the side panel): the motion
  // eases in over most of a second instead of picking up mid bounce (December 2026).
  BEAT.x = BEAT.v = BEAT.k = 0;
  BEAT.last = performance.now();
  BEAT.raf = requestAnimationFrame(beatFrame);
}
/* The side panel's cover bounces too, with the same setting (December 2026: as on the phone):
   the loop runs while the full view or the side panel's cover is in sight. The side cover moves by
   transform, so its paused rest (scale .91, app.css) stays its own. */
const sideBeatCover = () => (sideOpen() && S.panel === 'np' ? $('#side .side-cover > .cover:not(.swap-old)') : null);
function syncBeat() {
  if (!$('#np').hidden || sideBeatCover()) {
    beatSong(current());
    beatStart();
    // The loop may rest (paused, settled): the backdrop follows the song all the same.
    if (!BEAT.raf && !$('#np').hidden) beatBackdrop();
  } else beatStop();
}
/* The loop asks for frames only while the cover can move: while the music plays, or settles after
   it stopped, in a window in sight. Then it rests, and costs nothing, until the music starts again
   (updatePlaying) or the window comes back (barsRest). */
function beatWake() {
  if (!BEAT.on || BEAT.raf || barsResting()) return;
  BEAT.last = performance.now();
  BEAT.raf = requestAnimationFrame(beatFrame);
}
function beatStop() {
  BEAT.on = false;
  cancelAnimationFrame(BEAT.raf);
  BEAT.raf = 0;
  BEAT.x = BEAT.v = BEAT.k = 0;
  Object.assign($('.np-beat').style, { scale: '', willChange: '' });
  for (const c of $$('#side .side-cover > .cover')) Object.assign(c.style, { transform: '', willChange: '' });
  for (const i of $$('.np-bg i')) i.style.scale = '';
  $('.np-halo').style.opacity = '';
}
// What the cover follows at song time `t`: the hits, else rest.
function beatTarget(t) {
  const d = BEAT.data, m = BEAT.modReady;
  return d?.kidx && m ? m.pulseAt(d.kidx, t) : 0;
}
beatMod().then((m) => { BEAT.modReady = m; }, () => {});
if (store.get('debug')) Object.assign(window, { __BEAT: BEAT, __chain: chain, __S: S, __remote: () => remote(), __picks: () => autoplayPicks(),
  __PLAN: PLAN, __MOOD: MOOD, __LS: LS, __next: () => next(), __playNext: (id) => playNext(id), __deck: () => audio, __render: () => render() });
function beatFrame(now) {
  BEAT.raf = 0;
  if (barsResting()) return; // out of sight: beatWake() when it shows again
  const dt = Math.min(.05, Math.max(0, now - BEAT.last) / 1000);
  BEAT.last = now;
  // The place heard now (heardPos; another device's from its reports, its output delay is its
  // own), sampled ahead by the song's measured lead (peakLead), so the spring peaks on the hit.
  // A soft song's spring is slower (down to ω 26), so its swells are rounder.
  const W = BEAT.data?.W || 60, lead = BEAT.data?.lead ?? 1 / W;
  const playing = isPlaying();
  const rem = remote();
  const at = rem ? remotePos() : heardPos();
  const rate = rem ? rateOf(C.session?.rate) : rateOf(audio.playbackRate);
  // `k` brings the motion in when the music starts (and its hits are known: an analysis that
  // arrives late eases in too) and out when it stops, on wall time, as on the phone.
  const on = playing && !!BEAT.data?.kidx;
  BEAT.k += ((on ? 1 : 0) - BEAT.k) * Math.min(1, dt * (on ? 2.2 : 4));
  // A critically damped spring, so a jump (a seek, a new song) never snaps. It runs in song
  // time, in steps of at most 4 ms (one long frame would otherwise fling it past), each step
  // following the hits at its own moment.
  const ds = dt * (playing ? rate : 1);
  for (let n = Math.max(1, Math.ceil(ds / .004)), h = ds / n, i = 0; i < n; i++) {
    const target = playing ? beatTarget(at + lead - (n - 1 - i) * h) : 0;
    const a = W * W * (target * BEAT.k - BEAT.x) - 2 * W * BEAT.v;
    BEAT.v += a * h;
    BEAT.x += BEAT.v * h;
  }
  // Settings, "Cover bounce": `g` scales the motion (0 to 2, 1 as made).
  const x = BEAT.x * BEAT.g;
  const sc = (1 + x * .095).toFixed(4);
  Object.assign((BEAT.el ||= $('.np-beat')).style, { willChange: 'scale', scale: sc });
  // The side cover: the one in the frame now (a new song brings a new one).
  if (!BEAT.side?.isConnected || BEAT.side.classList.contains('swap-old')) {
    BEAT.side = sideBeatCover();
  }
  // Its own layer while it moves, so each frame only moves it and never paints the picture again.
  if (BEAT.side) Object.assign(BEAT.side.style, { willChange: 'transform', transform: `scale(${sc})` });
  const bs = (1 + Math.max(0, x) * .018).toFixed(4);
  for (const i of (BEAT.bgs ||= $$('.np-bg i'))) i.style.scale = bs;
  (BEAT.halo ||= $('.np-halo')).style.opacity = (BEAT.k * (.2 + Math.max(0, x) * .45)).toFixed(3);
  if (!np.hidden && ++BEAT.bgTick % 20 === 1) beatBackdrop();
  if (on || BEAT.k > .001 || Math.abs(BEAT.x) > .0005 || Math.abs(BEAT.v) > .005) BEAT.raf = requestAnimationFrame(beatFrame);
  // Settled: no layer is kept for a cover that stands still.
  else {
    Object.assign(BEAT.el.style, { willChange: '', scale: '' });
    if (BEAT.side) Object.assign(BEAT.side.style, { willChange: '', transform: '' });
  }
}
/* Settings, "Cover bounce": how far the cover moves with the beat, from Off
   to Strong (0 to 200 %, the strength it was made with in the middle). Kept
   on this device, like the player's other looks. Off stops the beat loop and
   skips the song analysis; reduced motion keeps the cover still whatever
   this says. One row in Settings, More. */
const BOUNCE = words('bounce');
const bounceGain = () => store.get('bounce', 1);
const bounceNote = (g) => (g ? BOUNCE.on : BOUNCE.off);
function setBounce(g) {
  BEAT.g = g;
  if (!g) { beatStop(); BEAT.id = null; BEAT.data = null; return; }
  syncBeat();
}
/* The backdrop and the halo: the cover drawn small and blurred on a canvas. */
function beatBackdrop() {
  const img = $('#npCover img');
  const src = img?.currentSrc || img?.src || null;
  if (src === BEAT.bgSrc) return;
  BEAT.bgSrc = src;
  const layers = $$('.np-bg i');
  const show = (url, raw) => {
    if (BEAT.bgSrc !== src) return;
    BEAT.layer ^= 1;
    const on = layers[BEAT.layer], off = layers[BEAT.layer ^ 1];
    on.style.backgroundImage = url ? `url("${url}")` : '';
    on.classList.toggle('raw', !!raw);
    on.classList.toggle('on', !!url);
    off.classList.remove('on');
    // The halo crossfades with the backdrop: two layers, like it.
    const halos = $$('.np-halo i');
    halos[BEAT.layer].style.backgroundImage = url ? `url("${url}")` : '';
    halos[BEAT.layer].classList.toggle('on', !!url);
    halos[BEAT.layer ^ 1].classList.remove('on');
  };
  if (!src) return show(null);
  const im = new Image();
  if (!/^(blob|data):/.test(src)) im.crossOrigin = 'anonymous';
  // Drawn in a worker where it can be: blurring a big cover took 50 ms on the page.
  if (backdropWorker()) {
    const id = ++BEAT.bgJob;
    BEAT.bgDone.set(id, (d) => d.url ? show(d.url) : drawHere());
    BEAT.bgWorker.postMessage({ id, src, N: 160 });
    return;
  }
  drawHere();
  function drawHere() {
  im.onload = () => {
    try {
      const N = 160, c = document.createElement('canvas');
      c.width = c.height = N;
      const g = c.getContext('2d');
      g.filter = 'blur(11px) saturate(1.5)';
      g.drawImage(im, -24, -24, N + 48, N + 48);
      show(c.toDataURL('image/jpeg', .86));
    } catch { show(src, true); }
  };
  im.onerror = () => show(src, true);
  im.src = src;
  }
}
function backdropWorker() {
  if (BEAT.bgWorker !== undefined) return BEAT.bgWorker;
  BEAT.bgJob = 0;
  BEAT.bgDone = new Map();
  try {
    BEAT.bgWorker = new Worker(new URL('./backdrop-worker.js', import.meta.url), { type: 'module' });
    BEAT.bgWorker.onmessage = ({ data }) => { BEAT.bgDone.get(data.id)?.(data); BEAT.bgDone.delete(data.id); };
    BEAT.bgWorker.onerror = () => { for (const done of BEAT.bgDone.values()) done({}); BEAT.bgDone.clear(); BEAT.bgWorker = null; };
  } catch { BEAT.bgWorker = null; }
  return BEAT.bgWorker;
}

/* --------------------------------------------------------------- archive
   Songs you keep but do not want to see (FL projects, voice notes, sketches):
   out of the library, home, mixes, radio and search on every device. They stay
   kept, stay in playlists you put them in, and live on the Archived page. */

const isArchived = (id) => S.archived.has(id);
const archivedTracks = () => S.every.filter((t) => S.archived.has(t.id));
/** Mixes come from the songs the library shows. */
function refreshMixes() {
  if (!S.sound.words || !S.sound.mixes.length) return;
  const ask = ++MIX.asked;
  mixesOff(S.tracks).then((m) => { if (ask === MIX.asked) { S.sound.mixes = m; showMixes(); } });
}
async function setArchived(t, on, { quiet = false } = {}) {
  if (on) { S.archived.add(t.id); touch('gone', t.id); } else { S.archived.delete(t.id); untouch('gone', t.id); }
  store.set('archived', [...S.archived]);
  archiveLog[t.id] = { on, at: Date.now() };
  store.set('archive-log', archiveLog);
  soonSync();
  await load();
  refreshMixes();
  render();
  if (!quiet) toast(on ? T.archivedSong(t.title) : T.unarchivedSong(t.title), { label: T.undo, run: () => setArchived(t, !on, { quiet: true }) });
}

/* --------------------------------------------------------------- library */

/** The library beside the page, pulled narrow: covers only. Its own page always has the names. */
const libMini = () => (size.lib === 'mini' || libTight()) && !phone() && !libHidden();
function libItem({ href, key, cov, name, sub, route }) {
  return `<a class="li ${key && playingFrom() === key ? 'playing' : ''}" href="${href}" ${key ? `data-key="${esc(key)}"` : ''} ${route === href ? 'aria-current="page"' : ''} ${libMini() ? `title="${esc(name)}"` : ''}>
    ${cov}<span class="li-tt"><span class="li-t">${esc(name)}</span><span class="li-sub">${esc(sub)}</span></span>
    <span class="eq" aria-hidden="true"><i></i><i></i><i></i></span></a>`;
}
/* The library's playlists in the order chosen with the sort button (December 2026):
   Recently played (the default; lists never played follow, newest first),
   Recently added, A to Z, or Your order, which a playlist dragged to another
   place switches to (LIBORDER). On this device only for now. */
const SORTS = ['played', 'added', 'name', 'custom'];
const libSort = () => (store.get('lib-own', false) ? 'custom' : store.get('lib-sort', 'played'));
const sortWord = (k) => ({ played: T.sortPlayed, added: T.sortAdded, name: T.sortName, custom: T.sortCustom })[k];
const sortLabel = () => sortWord(libSort());
function setSort(k) {
  if (!SORTS.includes(k)) return;
  // Your order starts from the order shown, so choosing it changes nothing until a list is moved.
  if (k === 'custom' && libSort() !== 'custom') store.set('lib-order', sortedLists().map((p) => p.id));
  // Your own order is this library's, not a setting: it stays here.
  store.set('lib-own', k === 'custom');
  if (k !== 'custom') store.set('lib-sort', k);
  paintLib();
  updateNow();
}
function sortedLists() {
  const ls = S.playlists.slice();
  const newest = (a, b) => (b.created || 0) - (a.created || 0);
  const how = libSort();
  if (how === 'added') return ls.sort(newest);
  if (how === 'name') return ls.sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: 'base', numeric: true }));
  if (how === 'custom') {
    const at = new Map((store.get('lib-order') || []).map((id, i) => [id, i]));
    // Lists made since the order was set come first, newest on top.
    return ls.sort((a, b) => {
      const ia = at.get(a.id), ib = at.get(b.id);
      if (ia == null || ib == null) return ia == null && ib == null ? newest(a, b) : ia == null ? -1 : 1;
      return ia - ib;
    });
  }
  return byPlayed(ls);
}
/** Playlists, the last played first; never played ones follow, newest first. */
function byPlayed(ls) {
  const played = store.get('list-played') || {};
  return ls.sort((a, b) => (played[b.id] || 0) - (played[a.id] || 0) || (b.created || 0) - (a.created || 0));
}
/** A playlist started: it is the most recently played (for the library's default order). */
function notePlayed(ctx) {
  const id = ctx?.key?.startsWith('playlist:') && ctx.key.slice(9);
  if (!id) return;
  store.set('list-played', { ...(store.get('list-played') || {}), [id]: Date.now() });
  if (libSort() === 'played' && !phone()) requestAnimationFrame(() => paintLib());
}
/** Settings, Layout: Albums and Artists can leave the library's buttons (on by default). */
const libShows = (k) => !k || (k !== 'mixes' && (k === 'albums' ? store.get('lib-albums', true) : k === 'artists' ? store.get('lib-artists', true) : true));
/** Still Music's mark (index.html), the bars that move while music plays. */
const LIVE_MARK = document.querySelector('.top .brand .mark')?.outerHTML || '';
/* What the packs choose (packs.js): the layout (Still's own, or Base: the layout people know,
   in Still's look), its options, and the logo. Still's own is the default; nothing changes
   unless a pack is on. */
const LAYOUT = { name: 'still', options: {}, places: places({}) };
/** Still Music's moving mark in a host the page keeps (data-mount): a pack's logo lies in its place (paintLogo). */
const brandMark = () => `<span class="mark-host" data-mount data-key="mark">${LIVE_MARK}</span>`;
/** Base (a pack's layout), in any window; `baseDesk` in the computer's wide one. */
const isBase = () => LAYOUT.name === 'base';
const baseDesk = () => isBase() && !phone();
/** What Still leaves out until asked and Base shows until told otherwise (Settings, Layout): the album beside a song, where a song plays from. */
const shows = (k) => (baseDesk() ? store.chosen(k) ?? true : store.get(k, false));
/** A pack or the person hides the library beside the page: a menu at the top leads to Home, Search and its own page. */
const libHidden = () => !phone() && LAYOUT.places.libSide === 'hidden';
function paintLayout() {
  const L = PK?.packs?.layout() || { name: 'still', options: {} };
  LAYOUT.name = L.name;
  LAYOUT.options = L.options || {};
  $('#app').dataset.layout = L.name; // app.css places Base by [data-layout="base"] (contracts/layouts.json)
  // The five buttons in the middle of the bar: which, in what order.
  const shown = LAYOUT.options['player.buttons'] || Object.keys(BUTTONS);
  for (const [k, cmd] of Object.entries(BUTTONS)) {
    const b = $(`#player .p-ctl > [data-cmd="${cmd}"]`);
    b.style.order = shown.includes(k) ? shown.indexOf(k) : '';
    b.hidden = !shown.includes(k);
  }
  paintPlaces();
  paintCols();
  paintDevButton();
  applySizes();
}
/** Where the parts sit now (arrange.js), as data attributes app.css places by: after a change of the
    layout, the window's shape or the side panel. */
function paintPlaces() {
  const a = $('#app');
  const P = LAYOUT.places = places(LAYOUT.options, { phone: phone(), tall: isTall(), side: sideOpen() });
  const want = { libSide: P.libSide, libView: P.libView, playing: P.playing, player: P.player, tabs: tabsShown().length > 1 ? P.tabs : 'none', mini: P.mini, playerOpen: P.playerOpen };
  for (const [k, v] of Object.entries(want)) if (a.dataset[k] !== v) a.dataset[k] = v;
}
/** The logo: a pack's (images, logo) lies in the place of every mark on the page, drawn by the kit. */
/* A pack's pictures (contracts/images.json): each lies in a frame that does not scroll, under the
   part. The page's frame shows Home's, search's or the library's (the library as a page), and none
   on the other pages. The kit draws them again with every change and every theme. */
const PICTURE = {
  home: (el) => window.StillUI.background(el, 'home'),
  search: (el) => window.StillUI.background(el, 'search'),
  library: (el) => window.StillUI.background(el, 'library'),
  playing: (el) => window.StillUI.background(el, 'playing'),
  panel: (el) => window.StillUI.background(el, 'panel'),
  none: (el) => window.StillUI.background(el, 'none'),
};
const PICTURES = new Map(); // frame -> { place, part }
function paintPicture(id, place) {
  if (PICTURES.get(id)?.place === place || !PK?.packs) return;
  PICTURES.get(id)?.part.stop();
  PICTURES.set(id, { place, part: PICTURE[place]($('#' + id)) });
}
function paintPictures(view) {
  paintPicture('viewFrame', ['home', 'search', 'library'].includes(view) ? view : 'none');
  paintPicture('libFrame', 'library');
  paintPicture('side', 'panel');
  paintPicture('np', 'playing');
}
function paintLogo() {
  for (const m of $$('.mark-host > .mark, .top .brand > .mark')) if (!m.classList.contains('st-logo')) window.StillUI?.logo(m);
}
/** Where a route is, for the links that lead there: 'home', 'search' or the page's own name. */
const libAt = (route) => (route || '#/').match(/^#\/([^/?]*)/)?.[1] || 'home';
const goLink = (k, href, label, on) => `<a class="lib-go" href="${href}" data-key="go-${k}"${on ? ' aria-current="page"' : ''}>${icon(k)}<span>${esc(label)}</span></a>`;
/** The library hidden beside the page: Home, Search and Your library in a band at the top. */
function paintBand(tab) {
  const band = $('#band');
  if (band.hidden !== !libHidden()) band.hidden = !libHidden();
  // Base has Home and search in its top bar already.
  if (!band.hidden) patch(band, [['home', '#/', T.home], ['search', '#/search', T.searchShort], ['library', '#/library', T.library]].filter(([k]) => k === 'library' || !baseDesk()).map(([k, href, label]) => goLink(k, href, label, k === tab)).join(''));
}
const libFilters = () => [['playlists', T.filterPlaylists], ['albums', T.filterAlbums], ['artists', T.filterArtists]].filter(([k]) => libShows(k));
function setFilter(k) { S.filter = S.filter === k ? null : k; paintLib(); if (isBase() && libAt(location.hash) === 'library') render(); updateNow(); }
/** A search field that is its magnifier until it is used (base.css .find). */
const findField = (attrs, label, value) => `<label class="st-search st-sm find" title="${esc(label)}">${icon('search')}<input type="search" ${attrs} autocomplete="off" spellcheck="false" placeholder="${esc(label)}" aria-label="${esc(label)}" value="${esc(value)}"></label>`;
/** Base's library, its head: the name folds the column to covers and back, the plus adds, a search and the order stand over the list. */
function baseLibHead(page, mini, chips) {
  const fold = mini ? T.expandLib : T.collapseLib;
  const sort = `${T.sortLists}: ${sortLabel()}`;
  return `<div class="lib-head">${page ? `<h2 class="lib-title">${esc(T.library)}</h2>`
    : `<button class="lib-title" data-cmd="lib-fold" aria-expanded="${!mini}" title="${esc(fold)}"${mini ? ` aria-label="${esc(fold)}"` : ''}>${icon('library')}<span>${esc(T.library)}</span></button>`}
      <button class="ib sm lib-new" data-cmd="create" aria-haspopup="menu" aria-label="${esc(T.newPlaylist)}" title="${esc(T.newPlaylist)}">${icon('plus')}</button></div>
    <div class="lib-filter"><div class="chips">${chips}</div></div>
    <div class="lib-find">${findField('data-lib-find', T.base.findLib, S.libQ || '')}<button class="lib-order" data-cmd="sort-lists" aria-haspopup="menu" aria-label="${esc(sort)}" title="${esc(sort)}"><span>${esc(sortLabel())}</span>${icon('chevrons-up-down')}</button></div>`;
}
/** The library, its head and its list: beside the page, or as a page of its own (`page`: the narrow window's tab, or the library hidden beside the page). */
function renderLib(route, page = phone()) {
  const miss = missingAll().length;
  if (!libShows(S.filter)) S.filter = null;
  const f = S.filter;
  const base = isBase(), find = base ? (S.libQ || '').trim() : '';
  // Looking for something in Base's library goes through all three kinds, or the one whose chip is on.
  const found = (list, say) => (find ? lookThrough(searchable(list, say), find) : list);
  const kind = (word, sub) => (base ? `${word} · ${sub}` : sub);
  // Sound mixes are Home's alone (December 2026): no Mixes chip and no mix rows here.
  const chips = libFilters().map(([k, label]) => `<button class="chip" data-filter="${k}" aria-pressed="${f === k}">${esc(label)}</button>`).join('');
  const items = [];
  if (!f && !find) {
    items.push(libItem({ href: '#/liked', key: 'liked', cov: iconCover('gem-filled', 'ms', 'liked'), name: T.liked, sub: kind(T.kindPlaylist, T.songsCount(likedTracks().length)), route }));
    items.push(libItem({ href: '#/songs', key: 'all', cov: iconCover('songs', 'ms'), name: T.all, sub: [T.songsCount(S.tracks.length), bytes(S.tracks)].filter(Boolean).join(' · '), route }));
    if (miss && store.get('lib-missing', true)) items.push(libItem({ href: '#/wanted', key: 'wanted', cov: iconCover('missing', 'ms'), name: T.wanted, sub: T.missingSummary(miss).split(' ').slice(0, 2).join(' '), route }));
    const arch = archivedTracks().length;
    if (arch) items.push(libItem({ href: '#/archived', key: 'archived', cov: iconCover('archive', 'ms'), name: T.archived, sub: T.songsCount(arch), route }));
  }
  if (!f || f === 'playlists') {
    for (const p of found(sortedLists(), (p) => [p.name])) items.push(libItem({ href: '#/playlist/' + p.id, key: 'playlist:' + p.id, cov: listCover(p, 'ms'), name: p.name, sub: kind(T.kindPlaylist, T.songsCount(p.items.length)), route }));
  }
  // Create closes the playlists, a row like theirs (its menu: a new playlist, music, imports).
  if (!base && (!f || f === 'playlists')) items.push(`<button class="li li-add" data-key="create" data-cmd="create" aria-haspopup="menu"${libMini() ? ` title="${esc(T.newPlaylist)}"` : ''}>${iconCover('plus', 'ms')}<span class="li-tt"><span class="li-t">${esc(T.newPlaylist)}</span></span></button>`);
  if (f === 'albums' || (find && !f && libShows('albums'))) {
    for (const a of find ? lookThrough(lookIn().albums, find) : albums()) items.push(libItem({ href: '#/album/' + encodeURIComponent(a.key), key: 'album:' + a.key, cov: cover(a.tracks[0], 'ms', a.name), name: a.name, sub: `${T.kindAlbum} · ${a.artist || T.unknownArtist}`, route }));
  }
  if (f === 'artists' || (find && !f && libShows('artists'))) {
    for (const [name, ts] of find ? lookThrough(lookIn().artists, find) : artists()) items.push(libItem({ href: '#/artist/' + encodeURIComponent(name), key: 'artist:' + name, cov: cover(ts[0], 'ms round', name), name, sub: T.kindArtist, route }));
  }
  if (find && !items.length) items.push(`<p class="sub lib-none">${esc(T.base.noneLib(find))}</p>`);
  const mini = libMini() && !page;
  // The window's top bar hides until wanted (app.css .top), so Still Music's mark heads the library and leads home.
  // On a phone the bar stays and shows the mark: the library tab keeps its name.
  const head = page
    ? `<div class="lib-head"><h2 class="lib-title">${icon('library')}<span>${esc(T.library)}</span></h2></div>`
    : `<div class="lib-head"><a class="brand" href="#/" aria-label="Still Music"${mini ? ' title="Still Music"' : ''}>${brandMark()}<span>Still Music</span></a></div>`;
  // Sorting belongs with the filters it orders (December 2026: alone beside the logo it looked misplaced).
  const sorter = page && phone() ? '' : `<button class="lib-sort" data-cmd="sort-lists" aria-haspopup="menu" aria-label="${esc(`${T.sortLists}: ${sortLabel()}`)}" title="${esc(`${T.sortLists}: ${sortLabel()}`)}">${icon('chevrons-up-down')}</button>`;
  return [base ? baseLibHead(page, mini, chips) : `${head}
    <div class="lib-filter"><div class="chips">${chips}</div>${sorter}</div>`,
    `<nav class="lib-list" data-arrange>${items.join('')}</nav>
    <div class="lib-foot${A.leaving ? ' listen-out' : ''}" data-listen${A.show ? '' : ' hidden'}>${listenHTML()}</div>`];
}
/** The library beside the page: its head (a slot, slots.js) and its list. */
function paintLib(route = location.hash || '#/') {
  const [head, rows] = renderLib(route);
  patch($('#libHead'), head);
  // A playlist made, deleted, sorted or pinned, or another chip: the rows glide (change.js glideOut). While
  // one is held the list stays under the hand; dropped, it lands from where it was held (LIBORDER).
  const list = $('#libRows .lib-list');
  const glide = list && !LIBORDER.held() ? glideOut(list, '[data-key]', list) : null;
  const counts = list ? libCounts(list) : null;
  patch($('#libRows'), rows);
  glide?.();
  if (counts) countsIn(counts);
  SLOTS?.soon();
}
/* A count in the library ("12 songs") that changed comes in anew: from below when songs came, from
   above when they went. A row whose words changed otherwise (a new name) just shows them. */
const countOf = (s) => { const m = /\d[\d.,\s]*/.exec(s); return m ? +m[0].replace(/\D/g, '') : null; };
function libCounts(list) {
  const was = new Map();
  for (const el of list.querySelectorAll(':scope > [data-key] .li-sub')) was.set(el, el.textContent);
  return was;
}
function countsIn(was) {
  for (const [el, text] of was) {
    if (!el.isConnected || el.textContent === text) continue;
    const a = countOf(text), b = countOf(el.textContent);
    if (a == null || b == null || a === b) continue;
    for (const x of el.getAnimations()) x.cancel();
    // The fade and a short blur are done in the first part; the 6 px settle on the spring.
    el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: still.matches ? 150 : 120, easing: EASE_OUT });
    if (still.matches) continue;
    el.animate([{ filter: 'blur(3px)' }, { filter: 'blur(0)' }], { duration: 160, easing: EASE_OUT });
    el.animate([{ transform: `translateY(${b > a ? 6 : -6}px)` }, { transform: 'none' }], SETTLE);
  }
}

/* The theme you chose (System, Light, Dark or OLED) is the kit's: its picker in Settings saves it and
   index.html applies it before the first paint. What Music does besides, whenever it changes: */
document.addEventListener('still-theme', ({ detail: { theme: th, choice } }) => {
  // data-theme for app.css; data-still-theme, for the shared tokens, the kit has set.
  document.documentElement.dataset.theme = th;
  extras.apply();
  // The canvas (tokens.json still-canvas), a plugin's theme included.
  $('meta[name="theme-color"]').content = getComputedStyle(document.documentElement).getPropertyValue('--still-canvas').trim() || '#000000';
  DESK?.setTheme?.(choice);
  // The side panel's light moves at once: behind the panel in OLED, inside it in the other themes.
  paintSideGlow();
  SETTINGS?.paint();
  freshPackCover();
});
DESK?.setTheme?.(window.StillUI.theme.get());
// A right click in a text field: Cut, Copy, Paste, Select all, done by the window (main.js), never by the page.
if (DESK?.edit) window.StillUI.fieldMenu({ run: DESK.edit });
/* -------------------------------------------------------------- settings
   One page from the kit with Music's own groups in front (settings-page.js), and a page of its own
   for each long group: the rows used most stand on the first page. What each row is about, says and
   does is here; every change applies at once, nothing to save. */
const SET = words('set', {
  eqOn: ['p'],
  eqHint: ['touch'],
  band: ['hz'],
  levelUp: ['d'],
  levelDown: ['d'],
  levelMeasure: ['d', 'n'],
  homeUse: ['n'],
  homeSongs: ['n'],
  homeOn: ['n'],
  homeJoined: ['n'],
  homeLeft: ['n'],
  homeUnsent: ['n'],
  homeState: ['there', 'here', 'at'],
  homeSending: ['d', 'n', 'h'],
  homeSendNote: ['n'],
  mirrorStopped: ['n'],
  mirrorStopConfirm: ['n'],
  downloads: ['n'],
  listenDone: ['n'],
  listenRun: ['d', 'n'],
});

const made = (html) => { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstElementChild; };
/** A switch row of the page for one of the app's own settings. */
const setSwitch = (key, d, title, note, then) => ({ key, kind: 'switch', title, note, on: store.get(key, d), set: (on) => { store.set(key, on); then?.(on); } });
const setAction = (key, title, note, run, more) => ({ key, kind: 'action', title, note, run, ...more });
const setInfo = (key, title, note) => ({ key, kind: 'info', title, note });
// Plugins live at home: what each may do, its switch and settings, the order of the music sources (plugins.js).
const PLUG = createPluginsUI({ home, extras, esc, toast, lang: LANG, phone, haptic, onSignedIn: signedInForMusic, onChange: () => loadSources().then(() => paintWeb()) });
/** Song lists show Album and Quality as columns only when asked (Settings, Layout; app.css `.hide-al`, `.hide-q`). */
function paintCols() {
  $('#app').classList.toggle('hide-al', !shows('col-album'));
  $('#app').classList.toggle('hide-q', !store.get('col-quality', false));
  $('#app').classList.toggle('rows-compact', compactRows());
}
/** Base's song lists as single lines without covers (their own view button), on this computer only. */
const compactRows = () => baseDesk() && store.get('list-view', 'list') === 'compact';
/** The height a row of a song list takes (app.css, base.css), for the rows still to come. */
const rowHeight = () => (compactRows() ? 36 : 58);
paintCols();
function listenNote() {
  if (!hears()) return SET.listenPhone;
  if (A.running) return SET.listenRun(A.done, A.total);
  return SET.listenDone(S.every.filter((t) => t.eg).length);
}
const REC = words('rec', {
  plays: ['n'],
  saves: ['n'],
  skips: ['n'],
  finderHome: ['n'],
  finderAway: ['n'],
  finderHere: ['n'],
  finderOther: ['d', 'n'],
  profileCode: ['c'],
  profileShared: ['n'],
  thisOne: ['n'],
  deviceOff: ['n'],
  deviceAgo: ['n', 't'],
  behind: ['t'],
  hits: ['k', 'n'],
  hitsBefore: ['k', 'n'],
  didSpeed: ['v'],
  didReverb: ['p'],
  touches: ['n'],
  noticedAt: ['s', 't'],
  skippedAt: ['s'],
  modelsHere: ['b'],
  bothGet: ['b'],
});
/** Recommendations on the first page: learn at all, look for new music, and what was learned. */
function recommendationRows() {
  const note = rec.enabled ? REC.disable : home.connected ? REC.together : REC.note;
  const learn = { key: 'rec-enabled', kind: 'switch', title: REC.enabled, note, on: rec.enabled, set: (on) => { rec.configure('enabled', on); if (!on) { extras.stopLearning(); sigForget(); } render(); } };
  if (!rec.enabled) return [learn];
  return [learn,
    { key: 'rec-explore', kind: 'switch', title: REC.explore, note: home.connected ? REC.sources : REC.pair + ' ' + REC.sources, on: rec.explore, set: (on) => { rec.configure('explore', on); render(); } },
    finderRow(),
    setAction('taste', REC.profile, home.connected ? REC.together : REC.profileNote, () => { rec.shared.sync(); openSettings('taste'); })];
}
/** Who looks for new songs ahead of time: the home, or one of your computers. Not there with a home from before this. */
function finderRow() {
  if (!rec.explore || !home.connected || !rec.finder || !(DESK || rec.finders.length)) return null;
  const others = rec.finders.filter((d) => d.id !== ME && d.name), at = rec.finder, there = others.find((d) => d.id === at);
  return { key: 'rec-finder', kind: 'chips', title: REC.finder, value: at === ME || there ? at : 'home',
    note: at === ME ? REC.finderHere(homeName()) : there ? REC.finderOther(there.name, homeName()) : REC.finderHome(homeName()),
    choices: [{ value: 'home', title: homeName() }, ...(DESK ? [{ value: ME, title: T.thisComputer }] : []), ...others.map((d) => ({ value: d.id, title: d.name }))],
    set: async (v) => { if (!await rec.choose(v)) toast(REC.finderAway(homeName())); } };
}
/** The proof that every device learns as one (December 2026: "not training three different
    algorithms"): the home's profile code, the same on every device paired with it. */
function profileCodeRow() {
  if (!home.connected) return null;
  const sh = rec.shared;
  if (!sh.profile) return setInfo('profile-code', REC.profile, REC.profileWaiting);
  const others = sh.devices.filter((d) => !d.here && d.learns).map((d) => d.name);
  const list = others.length > 1 ? w('t.and', { a: others.slice(0, -1).join(', '), b: others.at(-1) }) : others[0];
  return setInfo('profile-code', REC.profileCode(sh.profile), others.length ? REC.profileShared(list) : REC.profileAlone);
}
/** What shapes the recommendations: never a guess at how you feel, only what you played, saved and skipped. */
function profileRows() {
  let p;
  try { p = rec.overview(); } catch (err) { console.warn('profile', err); return []; }
  const sh = rec.shared;
  const names = [...(p.here ? [C.name || 'Computer'] : []), ...sh.names.filter((n) => !p.here || n !== C.name)];
  const sounds = p.sounds.join(', ');
  let synced;
  if (!home.connected) synced = REC.local;
  else if (!sh.synced) synced = REC.pending;
  else if (sh.waiting || HS.error) synced = REC.behind(ago(sh.synced));
  else synced = ago(sh.synced);
  return [profileCodeRow(),
    setInfo('artists', REC.artists, p.artists.join(', ') || REC.early),
    setInfo('sounds', REC.sounds, sounds ? sounds[0].toUpperCase() + sounds.slice(1) : REC.noSound),
    setInfo('plays', REC.plays(p.plays), REC.playsNote),
    setInfo('saves', REC.saves(p.saves), REC.savesNote),
    setInfo('skips', REC.skips(p.skips), REC.skipsNote),
    setInfo('from', home.connected && sh.devices.length ? REC.devices : REC.from, home.connected && sh.devices.length
      ? sh.devices.map((d) => (d.here ? REC.thisOne(d.name) : !d.learns ? REC.deviceOff(d.name) : d.at ? REC.deviceAgo(d.name, ago(d.at)) : d.name)).join(' · ')
      : names.join(', ') || REC.none),
    setInfo('synced', REC.synced, synced)];
}
/** What your touches said lately, and how often a song Still chose was let run (docs/signals.md). This computer only. */
const NOTICED = { hit: REC.didHit, save: REC.didSave, like: REC.didLike, repeat: REC.didRepeat, again: REC.didAgain, replay: REC.didReplay, louder: REC.didLouder, softer: REC.didSofter,
  look: REC.didLook, tuned: REC.didTune, ahead: REC.didAhead, unlike: REC.didUnlike, less: REC.didLess, gone: REC.didGone, passed: REC.didPass, removed: REC.didRemove };
function noticedRows() {
  const now = hitRate(SIG.log), was = hitRate(SIG.log, Date.now() - 7 * 864e5);
  const rows = [setInfo('touches', REC.touches(window.StillUI.num(DIARY.rows)), REC.touchesNote), setInfo('hits', now.n >= 5 ? REC.hits(now.kept, now.n) : REC.hitsSoon, now.n >= 5 && was.n >= 5 ? REC.hitsBefore(was.kept, was.n) : REC.hitsNote)];
  for (let i = SIG.log.length; i-- && rows.length < 10;) {
    const [at, kind, id, x] = SIG.log[i], t = S.byId.get(id);
    // Its speed or reverb set says it already.
    if (kind === 'tuned' && SIG.log.slice(Math.max(0, i - 2), i).some((r) => (r[1] === 'speed' || r[1] === 'reverb') && r[2] === id && at - r[0] < 1000)) continue;
    const word = kind === 'speed' ? REC.didSpeed(speedLabel(x?.[1] ?? 1)) : kind === 'reverb' ? REC.didReverb(Math.round((x?.[1] || 0) * 100)) : kind === 'end' ? (x?.how === 'skipped' ? REC.skippedAt(fmt(x.s || 0)) : null) : NOTICED[kind];
    if (t && word) rows.push(setInfo('noticed-' + i, word, REC.noticedAt(t.title, ago(at))));
  }
  return rows;
}
/** Only when paired: a computer without a home learns here. */
function whereRows() {
  if (!home.connected) return [];
  // The files themselves, their folder and Remove are in Settings, Library (listenRows).
  const here = LF?.ready ? REC.modelsHere(`${mb(LF.total)} MB`) : hears() ? REC.bothGet(mb(LF.total)) : REC.bothNote;
  const homeNote = rec.remote && rec.unavailable ? REC.away
    : rec.shared.listening === 'unavailable' ? REC.homeNeeds : REC.homeOnlyNote;
  return [{ key: 'learn', kind: 'chips', title: REC.where, note: rec.remote ? homeNote : here, value: rec.remote ? 'home' : 'both',
    choices: [{ value: 'home', title: REC.homeOnly }, { value: 'both', title: REC.both }],
    set: (v) => {
      const remote = v === 'home';
      if (rec.remote !== remote) rec.configure('remote', remote);
      render();
      // Back to learning here: songs home has not heard yet are heard on this computer.
      if (!remote) analyze();
    } }];
}
/** One version of each song in a row put together from two. */
function songsOnce(list) {
  const seen = songsSeen();
  return list.filter((x) => !seen.has(x) && (seen.add(x), true));
}
/** How many tiles Home's rows were filled for; 0 when none of them depends on it. */
const LINE_FILL = { room: 0 };
/** Home's three sections of what to play next: { foryou, releases, discover }. withReleases: New has a place of its own on Home. */
function recommendations(row, withReleases = true) {
  const picks = rec.picks.filter(id => !rec.profile.blocked(id)).map(id => S.byId.get(id)).filter(t => t && !isArchived(t.id));
  // The whole page shows everything; Home's row as much as the widest window holds.
  const whole = row === 'shelf whole', most = whole ? Infinity : phone() ? 12 : 24;
  const room = phone() ? 6 : Math.min(most, Math.max(1, tileRoom($('#view').clientWidth)));
  LINE_FILL.room = 0;
  const tracks = picks.slice(0, most), ids = tracks.map(t => t.id);
  const ctx = { name: REC.picks, key: 'for-you' };
  // Found songs play as previews; their tile opens the album they come from. Kept ones drop out.
  const visible = x => !mineOf(x) && !rec.known(x) && !rec.profile.blocked(foundId(x)) && !rec.profile.restPreview(foundId(x));
  const found = (title, key, list, more = []) => {
    const songs = list.filter(visible).sort((a,b) =>
      Number(!!rec.profile.downranked(a.artist)) - Number(!!rec.profile.downranked(b.artist))).slice(0, most);
    if (!songs.length) return '';
    for (const x of songs) WEB.songs.set(x.id, x);
    const play = [...songs.map(x => previewOf(x).id), ...more.map(t => t.id)], from = { name: title, key };
    return homeShelf(title, [...songs.map((x, start) => tile({
      href: x.albumId ? '#/release/' + encodeURIComponent(x.albumId) : '#/album/' + encodeURIComponent(`${x.album || x.title}|${x.artist || ''}`),
      preview: true, play: { ids: play, start, ctx: from }, cov: imgCover(x.cover, 'md'), t: x.title, a: x.artist || T.unknownArtist })),
    ...more.map((t, i) => tile({ play: { ids: play, start: songs.length + i, ctx: from }, cov: cover(t, 'md'), t: t.title, a: t.artist || T.unknownArtist }))], row, key === 'explore' ? 'discover' : key);
  };
  const newOnes = rec.releases.filter(visible);
  // New songs that do not fill a row of their own lead Discover instead.
  const apart = withReleases && newOnes.length >= (whole ? 1 : room);
  const next = whole ? [...newOnes, ...rec.suggestions] : songsOnce(apart || !withReleases ? rec.suggestions : [...newOnes, ...rec.suggestions]);
  // Too few found for the line: the next of your own picks, which For you has no room for, finish it.
  const have = next.filter(visible).length, short = whole ? 0 : room - have;
  const more = short > 0 && short < room ? picks.slice(room, room + short) : [];
  // Drawn anew for another room whenever a wider or narrower window would fill these rows otherwise.
  if (!whole && ((have && have < most && picks.length > room) || (withReleases && newOnes.length))) LINE_FILL.room = room;
  return {
    foryou: homeShelf(REC.picks, tracks.map((t, start) =>
      tile({ play: { ids, start, ctx }, cov: cover(t, 'md'), t: t.title, a: t.artist || T.unknownArtist })), row, 'foryou'),
    releases: apart ? found(REC.releases, 'releases', newOnes) : '',
    discover: found(REC.discover, 'explore', next, more),
  };
}
const SETP = words('page', {
  blend: ['eq', 'x'],
  eqOn: ['p'],
});
/** The first page: Music's own groups, then what the kit builds for every Still app. */
function mainSettings() {
  const eq = store.get('eq-on', false) ? SETP.eqOn(SET.presets[eqPreset()]) : SETP.eqOff;
  const touch = matchMedia('(pointer: coarse)').matches || phone();
  return {
    shape: [LANG, touch, UPD.shape()].join(),
    groups: [
      { id: 'playback', title: SET.playback, rows: () => [
        { key: 'autoplay', kind: 'switch', title: SET.autoplay, note: SET.autoplayNote, on: S.autoplay, set: setAutoplay },
        setSwitch('shuffle-memory', true, SET.shufMem, SET.shufMemNote),
        setSwitch('hits-button', true, SET.hits, SET.hitsNote),
        setAction('sound', SETP.sound, SETP.blend(eq, store.get('xfade', true)), () => openSettings('sound')),
      ] },
      { id: 'library', title: SETP.library, rows: () => [
        setAction('add', SET.add, SET.addNote, () => act('add')),
        setAction('import', SET.import, SET.importNote, () => act('import')),
        setAction('link', SET.link, SET.linkNote, () => act('bring')),
        DESK && newDownloads().length && setAction('downloads', SET.downloads(newDownloads().length), SET.downloadsNote, () => act('downloads')),
        setAction('listening', LISTEN.title, listenNow(), () => openSettings('library')),
        // Plugins live at the home, so without one there is no page for them.
        home.connected && setAction('sources', SETP.sources, SETP.sourcesNote, () => openSettings('sources')),
        home.connected ? setAction('devices', SET.homeOn(home.conf.name), homeNote(), () => openSettings('devices'))
          : setAction('devices', SET.homeFind, SET.homeFindNote, () => { openSettings('devices'); if (!HS.found && !HS.finding) findHomes(); }),
      ] },
      { id: 'taste', title: REC.title, rows: recommendationRows },
      { id: 'layout', title: SETP.layout, rows: () => [
        setAction('arrange', SETP.arrange, SETP.arrangeNote, () => openSettings('layout')),
        setAction('gestures', SETP.about, SETP.aboutNote, () => openSettings('about')),
      ] },
    ],
    theme: { id: 'theme', rows: () => [setAction('cover-light', LIGHT.title, LIGHT.line, () => openSettings('appearance'))] },
    more: { id: 'more', rows: () => [
      { key: 'bounce', kind: 'slider', title: BOUNCE.title, note: bounceNote(bounceGain()), min: 0, max: 200, step: 10, usual: 100, value: Math.round(bounceGain() * 100),
        format: (v) => (v ? `${v} %` : BOUNCE.min), set: (v) => store.set('bounce', v / 100) },
      setSwitch('live-bars', true, SET.live, SET.liveNote),
      setSwitch('mark-live', true, SET.mark, SET.markNote),
    ] },
    page: {
      lang: LANG, app: { name: 'Still Music', version: UPD.version() }, onClose: leaveSettings,
      packs: PK?.packs, onPacks: () => openSettings('packs'),
      ...(touch ? { haptics: { on: store.get('haptics', true), onChange: (on) => store.set('haptics', on) } } : {}),
      // This computer's other devices: the sync service every Still app here shares.
      ...(SYNC_HOST ? { devices: { host: SYNC_HOST, home: 'library' } } : {}),
      language: { value: langChoice(), onChange: setLanguage },
      labels: UPD.labels(), updates: UPD.page(),
    },
  };
}
/** The pages behind the first one (#/settings/<name>). */
const SETTING_PAGES = {
  sound: () => ({ title: SETP.sound, groups: [
    { id: 'blend', title: SETP.between, rows: () => [setSwitch('xfade', true, SET.xfade, SET.xfadeNote), ...(store.get('xfade', true) ? XFS.rows() : [])] },
    { id: 'sound', title: SET.sound, rows: soundRows },
    { id: 'speed', title: SPD.section, rows: speedRows },
  ] }),
  library: () => ({ title: LISTEN.title, groups: [{ id: 'listen', rows: listenRows }] }),
  sources: () => home.connected && ({ title: SETP.sources, groups: [], tail: () => { PLUG.load(); return made(PLUG.section()); } }),
  taste: () => rec.enabled && ({ title: REC.profile, groups: [{ id: 'profile', rows: profileRows }, { id: 'where', rows: whereRows }, { id: 'noticed', title: REC.noticed, rows: noticedRows }] }),
  devices: () => { learnPaired(); return { title: SETP.devices, trusted: true, groups: [{ id: 'home', rows: homeRows }, { id: 'icons', title: ICON_W.title, rows: iconRows }] }; },
  appearance: () => ({ title: LIGHT.title, groups: [{ id: 'light', rows: lightRows }, { id: 'art', title: ARTW.title, rows: artRows }] }),
  layout: () => {
    const desk = !phone();
    return { title: SETP.layout, shape: desk, groups: [
      { id: 'arrange', fixed: () => (PK?.packs ? window.StillUI.layoutGroup(PK.packs).rows : []), rows: () => (desk ? [setAction('widths', SET.resetW, SET.resetWNote, () => { setSide(null); setLib(null); })] : []) },
      { id: 'library', title: SETP.library, rows: () => (desk ? [
        { key: 'rail', kind: 'switch', title: SET.rail, note: SET.railNote, on: size.lib === 'mini', set: (on) => setLib(on ? 'mini' : (size.libWas || null)) },
        setSwitch('lib-albums', true, SET.libAlbums, SET.libAlbumsNote),
        setSwitch('lib-artists', true, SET.libArtists, SET.libArtistsNote),
        setSwitch('lib-missing', true, SET.libMissing, SET.libMissingNote),
      ] : []) },
      { id: 'lists', title: SETP.lists, rows: () => (desk ? [
        { ...setSwitch('col-album', false, SET.colAlbum, SET.colAlbumNote), on: shows('col-album') },
        setSwitch('col-quality', false, SET.colQuality, SET.colQualityNote),
      ] : []) },
      { id: 'playing', title: SETP.playing, rows: () => [
        ...(desk ? [{ ...setSwitch('side-from', false, SET.sideFrom, SET.sideFromNote), on: shows('side-from') }, setSwitch('side-details', false, SET.sideDetails, SET.sideDetailsNote)] : []),
      ] },
    ] };
  },
  about: () => ({ title: SETP.about, groups: [
    { id: 'gestures', fixed: () => (PK?.packs ? window.StillUI.gesturesGroup(PK.packs, { fixed: phone() ? [] : [{ title: SET.keys, note: SET.keysNote }, { title: SET.mouse, note: SET.mouseNote }, ...(DESK ? ['window'] : [])] }).rows : []), rows: () => [] },
    { id: 'fixed', title: SETP.fixed, rows: () => [setInfo('swipes', SET.gestures, SET.gesturesNote)] },
  ] }),
  // Layout and gestures have a page of their own here: the Packs page links to them. The kit comes as a module, which cannot tell where it lies, so the looks it brings along are named.
  packs: () => PK?.packs && ({ el: () => window.StillUI.packsPage(PK.packs, { onClose: settingsBack, closeLabel: SETP.back, arrange: { layout: () => openSettings('layout'), gestures: () => openSettings('about') }, looks: 'vendor/still/packs/themes', covers: artSamples, ...(SYNC_HOST ? { sync: SYNC_HOST } : {}) }) }),
};
SETTINGS = createSettings({
  UI: window.StillUI, host: () => $('.set-host'), main: mainSettings, pages: SETTING_PAGES,
  back: settingsBack, backLabel: SETP.back, gone: () => location.replace('#/settings'),
});
/** Where a settings page goes back to: the page it was opened from, else the first one put in its place. */
const SETNAV = { deep: 0 }; // how many pages were opened one from the other since the first one
function openSettings(page) {
  SETNAV.deep = /^#\/settings\/?$/.test(location.hash) ? 1 : SETNAV.deep + 1;
  location.hash = `#/settings/${page}`;
}
function settingsBack() {
  if (SETNAV.deep) { SETNAV.deep--; history.back(); }
  else location.replace('#/settings');
}
/** Every word is read once at the start, so another language starts the page again: at the same place
    (LANG_BACK), with the same queue and song (saveHere), playing on when it played. */
const LANG_BACK = 'still-music-language-back';
let langBack = null;
try { langBack = sessionStorage.getItem(LANG_BACK); sessionStorage.removeItem(LANG_BACK); } catch {}
function setLanguage(choice) {
  const was = LANG, now = saveLang(choice);
  if (now === was) return;
  try { sessionStorage.setItem(LANG_BACK, !remote() && !audio.paused ? 'play' : 'rest'); } catch {}
  saveHere(true);
  location.reload();
}
/** After a change of language: More is open and Language in sight, as they were. */
function backToLanguage() {
  const row = $('.set-host [data-row="language"]');
  if (langBack === null || !row) return;
  const more = $('.set-host .st-more');
  if (more?.getAttribute('aria-expanded') === 'false') more.click();
  row.scrollIntoView({ block: 'center' });
  row.querySelector('[aria-checked="true"]')?.focus({ preventScroll: true });
}
/* ---------------------------------------------------------- sound settings
   The equalizer is a curve you hold: a smooth line through six dots, each
   dragged up or down anywhere in its column, snapping to flat with a tick.
   Presets are words; touching a dot makes it Custom. */

const EQ_LO = Math.log(28), EQ_HI = Math.log(22000);
const eqX = (hz) => (Math.log(hz) - EQ_LO) / (EQ_HI - EQ_LO);
const eqY = (g) => (EQ_RANGE - Math.max(-EQ_RANGE, Math.min(EQ_RANGE, g))) / (2 * EQ_RANGE);
const eqGains = () => store.get('eq-gains', PRESETS.flat.slice());
const eqPreset = (g = eqGains()) => Object.keys(PRESETS).find((k) => PRESETS[k].every((v, i) => v === g[i])) || 'custom';
const eqNote = () => (store.get('eq-on', false) ? SET.eqOn(SET.presets[eqPreset()]) : SET.eqNote);
const coarse = () => matchMedia('(pointer: coarse)').matches || phone();

function eqCard() {
  const g = eqGains(), pick = eqPreset(g);
  const chips = [...Object.keys(PRESETS), 'custom'].map((k) => `<button class="st-chip" type="button" role="radio" aria-checked="${k === pick}" ${k === 'custom' ? 'disabled' : `data-preset="${k}"`}>${esc(SET.presets[k])}</button>`).join('');
  const dots = EQ_BANDS.map((hz, i) => `<button class="eq-dot" type="button" role="slider" data-band="${i}" aria-label="${esc(SET.band(hzLabel(hz) + ' Hz'))}" aria-valuemin="${-EQ_RANGE}" aria-valuemax="${EQ_RANGE}" aria-valuenow="${g[i]}" aria-valuetext="${dbLabel(g[i])}" style="--x:${eqX(hz)};--y:${eqY(g[i])}"><span class="eq-val">${dbLabel(g[i])}</span></button>`).join('');
  const freqs = EQ_BANDS.map((hz) => `<span style="--x:${eqX(hz)}">${hzLabel(hz)}</span>`).join('');
  const card = made(`<div class="eq-card">
    <div class="st-chips" role="radiogroup" aria-label="${esc(SET.eq)}">${chips}</div>
    <div class="eq-graph"><div class="eq-plot">
      <svg viewBox="0 0 1000 200" preserveAspectRatio="none" aria-hidden="true"><path class="eq-zero" d="M0 100H1000"/><path class="eq-fill"/><path class="eq-line"/></svg>
      ${dots}
    </div><div class="eq-freqs" aria-hidden="true">${freqs}</div></div>
    <p class="eq-hint">${esc(SET.eqHint(coarse()))}</p>
  </div>`);
  card.addEventListener('click', (e) => { const b = e.target.closest('[data-preset]'); if (b) setEq(PRESETS[b.dataset.preset].slice()); });
  return card;
}
/** Settings, Sound: what the chain (chain.js) does to everything that plays. */
function soundRows() {
  const eq = store.get('eq-on', false), level = store.get('level', true);
  return [
    { key: 'eq', kind: 'switch', title: SET.eq, note: eqNote(), on: eq, set: (on) => { store.set('eq-on', on); chain.set('eq', on); SETTINGS.paint(); } },
    eq && { key: 'eq-card', kind: 'own', make: eqCard, paint: (el) => drawEq(eqGains(), el) },
    setSwitch('eq-guard', true, SET.guard, SET.guardNote, (on) => chain.set('guard', on)),
    { key: 'level', kind: 'switch', title: SET.level, note: levelNote(), on: level, set: (on) => { store.set('level', on); chain.set('level', on); if (on) levelPass(); SETTINGS.paint(); } },
    level && { key: 'level-to', kind: 'chips', title: SET.levelTo, value: store.get('level-to', 'normal'), choices: Object.keys(LEVELS).map((k) => ({ value: k, title: SET.levels[k] })),
      set: (k) => { store.set('level-to', k); syncLevel(); SETTINGS.paint(); } },
    setSwitch('soft', true, SET.soft, SET.softNote),
    setSwitch('mono', false, SET.mono, SET.monoNote, (on) => chain.set('mono', on)),
  ].filter(Boolean);
}
function drawEq(g = eqGains(), card = $('.eq-card')) {
  if (!card) return;
  // A monotone curve through the dots, flat out to both edges (adjust.js eqCurve, the phone's too).
  const d = eqCurve(g);
  card.querySelector('.eq-line').setAttribute('d', d);
  card.querySelector('.eq-fill').setAttribute('d', `M0 100L${d.slice(1)}L1000 100Z`);
  card.querySelectorAll('.eq-dot').forEach((d, i) => {
    d.style.setProperty('--y', eqY(g[i]));
    d.setAttribute('aria-valuenow', g[i]);
    d.setAttribute('aria-valuetext', dbLabel(g[i]));
    d.querySelector('.eq-val').textContent = dbLabel(g[i]);
  });
  const pick = eqPreset(g);
  card.querySelectorAll('.st-chip').forEach((c) => c.setAttribute('aria-checked', (c.dataset.preset || 'custom') === pick));
}
/** Sets all six bands; `keep` false only while a dot is held (stored on release). */
function setEq(g, keep = true) {
  chain.set('gains', g);
  if (keep) store.set('eq-gains', g);
  drawEq(g);
  if (keep) SETTINGS.paint();
}
function initEq() {
  let held = null;
  const plotOf = () => $('.eq-plot');
  document.addEventListener('pointerdown', (e) => {
    const plot = e.target.closest('.eq-plot');
    if (!plot || e.button > 0) return;
    const box = plot.getBoundingClientRect();
    // The nearest column takes the drag, so a dot never has to be hit exactly.
    const fx = (e.clientX - box.left) / box.width;
    const i = e.target.closest('.eq-dot') ? +e.target.closest('.eq-dot').dataset.band
      : EQ_BANDS.map((hz, k) => [Math.abs(eqX(hz) - fx), k]).sort((a, b) => a[0] - b[0])[0][1];
    const g = eqGains();
    const now = performance.now();
    if (held?.last && held.last.i === i && now - held.last.t < 320) {
      g[i] = 0; setEq(g); haptic('tick'); held = null; e.preventDefault(); return;
    }
    held = { i, g, y0: e.clientY, g0: g[i], h: box.height, id: e.pointerId, moved: false, at: now };
    plot.setPointerCapture(e.pointerId);
    plot.querySelectorAll('.eq-dot')[i].classList.add('held');
    plot.querySelectorAll('.eq-dot')[i].focus({ preventScroll: true });
    e.preventDefault();
  });
  document.addEventListener('pointermove', (e) => {
    if (!held || e.pointerId !== held.id) return;
    const dy = e.clientY - held.y0;
    if (!held.moved && Math.abs(dy) < 3) return;
    held.moved = true;
    let v = held.g0 - dy / held.h * 2 * EQ_RANGE;
    v = Math.max(-EQ_RANGE, Math.min(EQ_RANGE, Math.round(v * 2) / 2));
    if (Math.abs(v) < .75) v = 0; // flat is a little sticky
    if (v !== held.g[held.i]) {
      if ((v === 0) !== (held.g[held.i] === 0) || Math.abs(v) === EQ_RANGE) haptic('tick');
      held.g[held.i] = v;
      setEq(held.g, false);
    }
  });
  const end = (e) => {
    if (!held || e.pointerId !== held.id) return;
    plotOf()?.querySelectorAll('.eq-dot')[held.i]?.classList.remove('held');
    if (held.moved) { store.set('eq-gains', held.g); SETTINGS.paint(); held = null; return; }
    held = { last: { i: held.i, t: held.at } };
  };
  document.addEventListener('pointerup', end);
  document.addEventListener('pointercancel', end);
  document.addEventListener('dblclick', (e) => { if (e.target.closest('.eq-plot')) e.preventDefault(); });
  document.addEventListener('keydown', (e) => {
    const dot = e.target.closest?.('.eq-dot');
    if (!dot) return;
    const step = e.shiftKey ? 3 : .5;
    const d = { ArrowUp: step, ArrowRight: step, ArrowDown: -step, ArrowLeft: -step }[e.key];
    const g = eqGains(), i = +dot.dataset.band;
    if (d != null) g[i] = Math.max(-EQ_RANGE, Math.min(EQ_RANGE, g[i] + d));
    else if (e.key === 'Home' || e.key === 'Delete' || e.key === 'Backspace') g[i] = 0;
    else return;
    e.preventDefault();
    e.stopPropagation();
    setEq(g);
  }, true);
}

/* Loudness: each song is measured once (decoded small, 400 ms blocks) and
   stored, so it plays at the level it should from the first second. */
const LV = { running: false, done: 0, total: 0 };
const measured = (t) => t.loudFailed || (t.loud != null && t.edges !== undefined && (t.edges === null || t.edges.v >= EDGES_V) && (t.feel === null || t.feel?.v >= FEEL_V));
/* The song's highest sample (peakDb, dBFS, null for silence or unknown) caps how far
   Even out loudness and boosts may turn it up (chain.js peakRoom). Songs measured
   before it existed get it when they are next played or, kept on this computer,
   in the level pass; songs from home are not fetched again just for it. A main
   process older than this page measures without it: those songs wait for the next start. */
const NOPEAK = new Set();
const needsPeak = (t) => t.peakDb === undefined && !t.loudFailed && !t.web && !NOPEAK.has(t.id);
function setMeasure(t, m) {
  t.loud ??= m.loud;
  const before = { edges: t.edges, feel: t.feel };
  mergeMeasurements(t, m);
  t.edges ??= null;
  t.feel ??= null;
  if (t.homeKeys) t.homeKeys = knownFields(t, before, t.homeKeys);
  if (m.peakDb !== undefined) t.peakDb = m.peakDb; else NOPEAK.add(t.id);
  feelSoon();
}
/** Energy against the whole library, worked out again shortly after songs are measured. */
let feelTimer = 0;
const feelSoon = () => { clearTimeout(feelTimer); feelTimer = setTimeout(() => prepareFeel(S.every), 400); };
const measuring = new Map();
function measureTrack(t) {
  if ((measured(t) && !needsPeak(t)) || t.web) return Promise.resolve();
  if (!measuring.has(t)) {
    measuring.set(t, (async () => {
      let m;
      try {
        const src = DESK?.measureSong && songSrc(t);
        m = src ? await DESK.measureSong(src) : await measure(await fileOf(t));
      } catch (err) {
        console.warn('measuring failed', t.title, err);
        // Keep usable older edges when a remote upgrade fails offline.
        if (t.edges && !t.path && !t.blob) return;
        if (S.byId.get(t.id) === t) {
          t.loudFailed = true;
          await putAll('tracks', [t]);
        }
        return;
      }
      setMeasure(t, m);
      // Sync can reload the library while the decoder is working.
      const live = S.byId.get(t.id);
      if (!live) return;
      if (live !== t) setMeasure(live, m);
      await putAll('tracks', [live]);
      if (live.home) soonSync();
    })().finally(() => measuring.delete(t)));
  }
  return measuring.get(t);
}
/** Even out loudness and the crossfade both need every song measured. */
const wantsMeasure = () => store.get('level', true) || store.get('xfade', true);
async function levelPass() {
  if (LV.running) return;
  // Up to 0.9.28 a computer without ffmpeg (Windows) noted every song as one that cannot be measured: they get another go.
  if (DESK && !DESK.measureSong && !store.get('level-again', false)) {
    store.set('level-again', true);
    const again = S.every.filter((t) => t.loudFailed);
    for (const t of again) t.loudFailed = undefined;
    if (again.length) await putAll('tracks', again);
  }
  prepareFeel(S.every);
  const todo = S.every.filter(t => backgroundMeasure(t, home.connected, measured(t), needsPeak(t)));
  if (!todo.length) return;
  Object.assign(LV, { running: true, done: 0, total: todo.length });
  paintLevel();
  for (const t of todo) {
    if (!wantsMeasure()) break;
    await measureTrack(t);
    LV.done++;
    if (current() === t) chain.set('trackDb', t.loud ?? null);
    paintLevel();
    // Gently: songs from home are fetched whole to be measured.
    await new Promise((r) => setTimeout(r, t.path || t.blob ? 30 : 250));
  }
  LV.running = false;
  paintLevel();
  soonSync();
}
function levelNote() {
  if (!store.get('level', true)) return SET.levelNote;
  if (LV.running) return SET.levelMeasure(LV.done, LV.total);
  const t = current();
  if (!t || t.loud == null) return SET.levelNote;
  const d = Math.round(chain.levelDb() * 10) / 10;
  const n = window.StillUI.num(Math.abs(d), { lang: LANG });
  return d > 0 ? SET.levelUp(n) : d < 0 ? SET.levelDown(n) : SET.levelSame;
}
function paintLevel() { SETTINGS?.paint(); }

/* ----------------------------------------------------------------- home
   Every device shows the same library: songs, likes, playlists and what was
   heard. The home (server/home.mjs) keeps the files; songs added
   here are sent there, songs from there stream from it. Your Tailscale
   login decides who gets in. Sync runs by itself; the button only hurries it. */

const likeLog = store.get('like-log', {});
// When each like was last given, as far as this device knows (its own taps, home's word):
// home saying a newer time means the song was liked again elsewhere, so it goes on top.
const likeSeen = store.get('like-seen', {});
// Song details changed here (title, artist, album), kept until home has them.
const editLog = store.get('edit-log', {});
const archiveLog = store.get('archive-log', {});
const deadLists = store.get('dead-lists', {});
const deadSongs = store.get('dead-songs', {}); // deleted here, to be deleted at home after the undo window
const HS = { busy: false, found: null, finding: false, error: '', send: null, timer: 0 };
const fieldsOf = (t) => HOME_HEARD.filter((k) => t[k] != null);
function soonSync() {
  if (!home.connected) return;
  clearTimeout(HS.timer);
  HS.timer = setTimeout(() => syncHome(), 2500);
}
async function syncHome() {
  // A change heard while a sync runs is fetched right after it (a like must not wait for the next check).
  if (HS.busy) { HS.again = true; return; }
  if (!home.connected) return;
  extras.refresh();
  // Which music sources the home has (they can change in Settings, Plugins, on any device).
  loadSources().then(() => { if (/^#\/search\//.test(location.hash)) paintWeb(); });
  HS.busy = true;
  HS.error = '';
  paintHome();
  // Left while an answer was on its way: that answer belongs to no home any more and changes nothing here.
  const conf = home.conf, left = () => home.conf !== conf;
  const still = (v) => { if (left()) throw new Error('left'); return v; };
  let changed = false;
  const flips = []; // likes given or taken on another device
  try {
    // What this device knows that home does not: likes, playlists, heard songs.
    const first = !home.conf.rev;
    if (first) for (const id of S.likes) likeLog[id] ||= { on: true, at: Date.now() };
    if (first) for (const id of S.archived) archiveLog[id] ||= { on: true, at: Date.now() };
    const lists = S.playlists.filter((pl) => (pl.updated || pl.created || 0) > (pl.pushed || 0)).map((pl) => { const { pushed, art, ...rest } = pl; return { ...rest, updated: pl.updated || pl.created }; });
    const dead = Object.entries(deadLists).map(([id, at]) => ({ id, deleted: true, updated: at }));
    const heard = S.every.filter((t) => t.home && fieldsOf(t).some((k) => !(t.homeKeys || []).includes(k)))
      .map((t) => packTrack({ id: t.id, ...Object.fromEntries(fieldsOf(t).filter((k) => !(t.homeKeys || []).includes(k)).map((k) => [k, t[k]])) }));
    const sentLikes = { ...likeLog }, sentArchive = { ...archiveLog };
    const sentEdits = Object.entries(editLog).filter(([id]) => S.byId.get(id)?.home);
    const edits = sentEdits.map(([id, e]) => ({ id, title: e.title, artist: e.artist, album: e.album }));
    const sounds = SS.outgoing();
    // What this device keeps (docs/song-places.md): only to a home that knows places, only when it changed.
    const keepIds = placesOk() ? S.every.filter((t) => t.home && isHere(t)).map((t) => t.id) : null;
    const toldAll = store.get('keeps-told', null);
    const told = toldAll?.base === home.conf.base ? toldAll.ids : null;
    const keeps = keepIds && SP.keepsReport(told, keepIds);
    if (keeps) keeps.kind = 'computer';
    // Shuffle memory (app/shuffle.js): what played, rounds begun, goosebumps moments.
    const sentMem = { played: { ...MEM_OUT.played }, rounds: { ...MEM_OUT.rounds }, hits: { ...MEM_OUT.hits } };
    const memNews = Object.values(sentMem).some((m) => Object.keys(m).length);
    const sentIcons = { ...ICONS_OUT }, iconNews = Object.keys(sentIcons).length > 0;
    if (keeps || memNews || iconNews || lists.length || dead.length || heard.length || edits.length || sounds.length || Object.keys(sentLikes).length || Object.keys(sentArchive).length) {
      const said = still(await home.call('/api/changes', { method: 'POST', body: { playlists: [...lists, ...dead], likes: sentLikes, archived: sentArchive, tracks: [...heard, ...edits, ...sounds], ...sentMem, ...(iconNews ? { icons: sentIcons } : {}), ...(keeps ? { keeps } : {}) } }));
      SS.sent(sounds, said);
      if (keeps) { const now = SP.keepsTold(told, said?.keeps, keepIds); store.set('keeps-told', now ? { base: home.conf.base, ids: now } : null); }
      // Shuffle memory is settled below, once home's library shows it keeps it.
      for (const [id, e] of sentEdits) if (editLog[id]?.at === e.at) delete editLog[id];
      store.set('edit-log', editLog);
      for (const id of Object.keys(sentLikes)) if (likeLog[id]?.at === sentLikes[id].at) delete likeLog[id];
      store.set('like-log', likeLog);
      for (const d of dead) delete deadLists[d.id];
      store.set('dead-lists', deadLists);
      // A list changed again while this was on its way: only what went counts as sent, the newer change goes next.
      const went = new Map(lists.map((l) => [l.id, l.updated]));
      const pushed = S.playlists.filter((pl) => went.has(pl.id)).map((pl) => ({ ...pl, pushed: went.get(pl.id) }));
      // Only what home says it keeps counts as sent; an older home keeps no feel,
      // so that goes again once home is updated.
      const kept = said?.fields;
      // A newer measurement may have arrived while this request was in flight.
      // Only acknowledge the fields actually sent at the accepted version.
      const sent = new Map(heard.map(h => [h.id, h]));
      const acknowledged = S.every.filter(t => t.home && sent.has(t.id));
      for (const t of acknowledged) {
        const update = sent.get(t.id);
        const keys = fieldsOf(update).filter(k => kept ? kept.includes(k) : k !== 'feel');
        t.homeKeys = [...new Set([...(t.homeKeys || []), ...knownFields(t, { edges: t.edges, ...update }, keys)])];
      }
      if (pushed.length) await putAll('playlists', pushed);
      if (acknowledged.length) await putAll('tracks', acknowledged);
    }

    // Songs deleted here are deleted at home (once the undo has had its time).
    for (const [id, at] of Object.entries(deadSongs)) {
      if (Date.now() - at < 6500) { soonSync(); continue; }
      await home.call(`/api/songs/${encodeURIComponent(id)}`, { method: 'DELETE' });
      delete deadSongs[id];
      store.set('dead-songs', deadSongs);
    }

    // What home has that this device does not.
    // Up to 0.9.25 sending songs home skipped what other devices had changed meanwhile: one whole pull per
    // home gets that again. It is no first sync, so no like or archive of this device is given anew by it.
    const whole = first || store.get('home-whole', '') !== home.conf.base;
    const lib = still(await home.call(`/api/library?since=${whole ? 0 : home.conf.rev}`));
    // Deleted on some device: gone here too (your own files stay on disk, copies go).
    for (const id of lib.removed || []) { const t = S.byId.get(id); if (t) { await forgetTrack(t); changed = true; } }
    const put = [];
    for (const raw of lib.tracks) {
      const st = unpackTrack(raw);
      if (deadSongs[st.id]) continue;
      const keys = fieldsOf(st);
      const mine = S.byId.get(st.id);
      if (mine) {
        mergeMeasurements(mine, st);
        for (const k of keys) if (mine[k] == null) mine[k] = st[k];
        // Details edited on another device (unless this one has its own edit waiting to go).
        if (!editLog[st.id]) for (const k of ['title', 'artist', 'album']) if (st[k] != null && st[k] !== mine[k]) mine[k] = st[k];
        // Sound settings changed on another device: the newest wins, and a playing deck follows at once.
        SS.take(mine, st);
        // Home's drawn cover is the one every device shows.
        if (st.drawn) mine.drawn = st.drawn;
        mine.home = true;
        mine.homeKeys = knownFields(mine, st, keys);
        if (typeof st.explicit === 'boolean') mine.explicit = st.explicit;
        mine.hasCover = st.hasCover;
        put.push(mine);
      } else {
        const { file, ...rest } = st;
        put.push({ ...rest, file, remote: true, home: true, homeKeys: keys });
      }
    }
    still();
    if (put.length) { await putAll('tracks', put); changed = true; }
    // Songs home no longer has (only on a full pull) leave the devices that only streamed them.
    if (lib.ids) {
      const there = new Set(lib.ids);
      for (const t of S.every) {
        if (there.has(t.id) || !S.byId.has(t.id)) continue;
        if (t.remote) await forgetTrack(t);
        // Your own song that home lost (a new home, a reset): it goes there again.
        else if (t.home) { delete t.home; delete t.homeKeys; await putAll('tracks', [t]); }
        else continue;
        changed = true;
      }
    }
    for (const pl of lib.playlists) {
      const mine = S.playlists.find((p) => p.id === pl.id);
      if (pl.deleted) { if (mine) { await remove('playlists', pl.id); changed = true; } continue; }
      if (!mine || (pl.updated || 0) > (mine.updated || mine.created || 0)) { await putAll('playlists', [{ ...pl, ...(mine?.art ? { art: mine.art } : {}), pushed: pl.updated }]); changed = true; }
    }
    // Shuffle memory: what went is settled only if home keeps it (an older home drops it and sends none).
    if (memNews && settleMemory(MEM_OUT, sentMem, lib)) memSave(true);
    if (mergeMemory(MEM, { played: lib.played, rounds: lib.rounds, hits: lib.hits })) { memSave(); paintHit(); }
    takeIcons(lib.icons, sentIcons);
    // Likes: home's word, except where this device changed its mind since.
    const likes = new Set(S.likes);
    // Liked on another device since the last word (new, or taken back and given again there):
    // on top of Liked songs, the latest first, like a tap here. The first word only takes note.
    const fresh = [];
    for (const [id, l] of Object.entries(lib.likes || {})) {
      if (likeLog[id]) continue;
      const seen = likeSeen[id];
      if (l.at) likeSeen[id] = l.at;
      if (l.on && !likes.has(id)) { likes.add(id); changed = true; flips.push([id, true]); if (first) S.likes.push(id); else fresh.push([id, l.at || 0]); }
      else if (l.on && seen != null && l.at > seen && !first) { S.likes.splice(S.likes.indexOf(id), 1); fresh.push([id, l.at]); changed = true; }
      if (!l.on && likes.has(id)) { S.likes.splice(S.likes.indexOf(id), 1); likes.delete(id); changed = true; flips.push([id, false]); }
    }
    for (const [id] of fresh.sort((a, b) => a[1] - b[1])) S.likes.unshift(id);
    likesChanged();
    store.set('likes', S.likes);
    store.set('like-seen', likeSeen);
    if (rec.unavailable) rec.refresh();
    // Archived songs: the same rule. A home from before archiving has no word on
    // them, so what was sent stays in the log until a home that knows takes it.
    if (lib.archived) {
      for (const id of Object.keys(sentArchive)) if (archiveLog[id]?.at === sentArchive[id].at) delete archiveLog[id];
      store.set('archive-log', archiveLog);
    }
    for (const [id, a] of Object.entries(lib.archived || {})) {
      if (archiveLog[id] || !!a.on === S.archived.has(id)) continue;
      if (a.on) S.archived.add(id); else S.archived.delete(id);
      changed = true;
    }
    store.set('archived', [...S.archived]);
    still();
    home.setRev(lib.rev);
    if (whole) store.set('home-whole', home.conf.base);
    // A home that knows which device keeps which song says so; an older one is never told.
    store.set('home-places', lib.places >= 1 ? home.conf.base : '');
    // A home that keeps drawn covers says so; an older one never gets them.
    DRAWN.ok = lib.drawn >= 1;
    DRAWN.failed.clear();
    if (changed) { await load(); refreshMixes(); }
    if (first) flips.length = 0;
    // Shown now: a song moved in a playlist on the phone moves here as the finger lets go,
    // its rows gliding.
    if (changed) redrawSynced();
    // Covers this computer draws for every device (in the background, after all else).
    drawnPass();
  } catch (err) {
    if (left()) { HS.busy = HS.again = false; if (home.connected) setTimeout(syncHome, 0); return paintHome(); }
    console.warn('sync failed', err);
    HS.error = err.status === 401 ? SET.homeLost : SET.homeAway;
  }
  HS.busy = false;
  if (HS.again) { HS.again = false; setTimeout(syncHome, 0); }
  paintHome();
  if (changed) {
    if (!location.hash.startsWith('#/settings') && !PLORDER.held()) render();
    analyze();
    if (wantsMeasure()) levelPass();
  }
  // A like given or taken on another device plays here too, on every gem of that song on screen,
  // once the page is drawn again (not for the first pull or a big batch, which are no one's gesture).
  if (flips.length && flips.length <= 5) { paintLikes(); for (const [id, on] of flips) popHeart(id, on); }
  // Then every song from home comes to this device too.
  if (!HS.error) mirrorPass();
  // The shared listening profile goes after the library, so home knows every song it names.
  if (!HS.error) rec.shared.sync();
  // The slow work goes on by itself, so likes and playlists never wait for it: songs only on this
  // device go home, so every device can play them, and songs without a length get one.
  if (!HS.error && store.get('home-send', true)) sendHome();
  if (!HS.error) learnLengths();
}
/** Home has something newer. While songs are sent home every one of them says so: then a look every 10 s is enough. */
function newerAtHome(rev) {
  if (!(rev > (home.conf?.rev || 0))) return;
  if (!HS.send) return syncHome();
  HS.look ||= setTimeout(() => { HS.look = 0; syncHome(); }, 10000);
}
/** Songs that came from home without a length (scanned there) get one here, 40 at a time. */
async function learnLengths() {
  if (HS.lengths) return;
  HS.lengths = true;
  let got = 0;
  try {
    for (const { id } of S.every.filter((t) => t.remote && !t.duration).slice(0, 40)) {
      if (!home.connected) break;
      const d = await duration(home.songUrl(id));
      // The library may have been read again meanwhile: the length goes on the song as it is now.
      const t = S.byId.get(id);
      if (d && t && !t.duration) { t.duration = d; await putAll('tracks', [t]); got++; }
    }
  } catch (err) { console.warn('song lengths', err); }
  HS.lengths = false;
  if (got) { redrawSynced(); soonSync(); }
}
/** The page again after a sync brought changes; its rows glide to their new places (render, pageGlide). */
function redrawSynced() {
  if (location.hash.startsWith('#/settings') || PLORDER.held()) return;
  render();
}
/** A song deleted at home, or here: out of the library; a copy made by the mirror is deleted too. */
async function forgetTrack(t) {
  if (t.mirrored && t.path) await DESK?.mirrorDrop?.(mirrorDir(), t.path).catch(() => {});
  await remove('tracks', t.id);
  S.byId.delete(t.id);
}
async function deleteSong(t) {
  touch('gone', t.id);
  await remove('tracks', t.id);
  // Whatever plays keeps playing; later places in the queue skip it.
  S.queue = [...S.queue.slice(0, S.qi + 1), ...S.queue.slice(S.qi + 1).filter((id) => id !== t.id)];
  const everywhere = !!(t.home && home.connected);
  if (everywhere) {
    deadSongs[t.id] = Date.now();
    store.set('dead-songs', deadSongs);
    clearTimeout(HS.timer);
    HS.timer = setTimeout(() => syncHome(), 7000);
  }
  let undone = false;
  const drop = setTimeout(() => { if (!undone && t.mirrored && t.path) DESK?.mirrorDrop?.(mirrorDir(), t.path).catch(() => {}); }, 7000);
  await load();
  render();
  toast(everywhere ? T.songGoneAll(t.title) : T.songGone(t.title), {
    label: T.undo,
    run: async () => {
      undone = true;
      untouch('gone', t.id);
      clearTimeout(drop);
      delete deadSongs[t.id];
      store.set('dead-songs', deadSongs);
      await putAll('tracks', [t]);
      await load();
      render();
    },
  });
}
/** The home had this file already under an id of its own: this song is that one from now on, with its likes and
    places here. One that plays now keeps its id until it is sent again. */
async function takeTwin(id, there) {
  if (current()?.id === id && isPlaying()) return;
  const mine = S.byId.get(id), theirs = S.byId.get(there) || { id: there, homeKeys: [] };
  const { remote, ...rest } = theirs;
  const one = { ...mine, ...rest, ...(theirs.path || theirs.blob ? {} : { path: mine.path, blob: mine.blob, type: mine.type }), file: mine.file, home: true };
  for (const k of ['path', 'blob', 'type']) if (one[k] === undefined) delete one[k];
  const at = Date.now(), swap = (x) => (x === id ? there : x), swapAll = (list) => [...new Set(list.map(swap))];
  if (isLiked(id)) { likeLog[there] ||= { on: true, at }; likeLog[id] = { on: false, at }; }
  if (S.archived.has(id)) { archiveLog[there] ||= { on: true, at }; archiveLog[id] = { on: false, at }; }
  if (editLog[id]) { editLog[there] ||= editLog[id]; delete editLog[id]; }
  for (const m of [MEM, MEM_OUT]) if (m.played[id]) { m.played[there] = Math.max(m.played[id], m.played[there] || 0); delete m.played[id]; }
  S.likes = swapAll(S.likes);
  S.history = swapAll(S.history);
  S.archived = new Set(swapAll([...S.archived]));
  S.queue = S.queue.map(swap);
  if (S.order) S.order = S.order.map(swap);
  store.set('likes', S.likes); store.set('history', S.history); store.set('archived', [...S.archived]);
  store.set('like-log', likeLog); store.set('archive-log', archiveLog); store.set('edit-log', editLog);
  memSave();
  for (const deck of decks) if (deck.dataset.id === id) deck.dataset.id = there;
  const lists = S.playlists.filter((pl) => pl.items.some((x) => x.trackId === id))
    .map((pl) => ({ ...pl, updated: at, items: pl.items.map((x) => (x.trackId === id ? { ...x, trackId: there } : x)) }));
  if (lists.length) await putAll('playlists', lists);
  await putAll('tracks', [one]);
  await remove('tracks', id);
  await load();
  redrawSynced();
}
/** Songs only on this device, sent home one after the other beside the sync. A sync reads the library again
    meanwhile, so each song is looked up anew before and after its upload. HS.send is this run: one at a time,
    and leaving the home ends it (leaveHome). */
async function sendHome() {
  const todo = S.every.filter((t) => !t.home && (t.path || t.blob));
  if (HS.send || !home.connected || !todo.length) return;
  const run = HS.send = { done: 0, total: todo.length };
  let sent = 0;
  const unsent = HS.unsent = new Set();
  paintHome();
  for (const { id } of todo) {
    const t = S.byId.get(id);
    if (t && !t.home) {
      const was = { ...t }; // what goes, as it is now
      try {
        const there = await home.upload(t, fileOf);
        if (HS.send !== run) return;
        const now = S.byId.get(id);
        if (now && there !== id) await takeTwin(id, there);
        else if (now) { now.home = true; now.homeKeys = knownFields(now, was, fieldsOf(was)); await putAll('tracks', [now]); }
        // Deleted here while it went: it goes at home too, once the undo has had its time.
        else { deadSongs[id] = Date.now(); store.set('dead-songs', deadSongs); }
        sent++;
      } catch (err) { console.warn('sending failed', t.title, err); unsent.add(id); }
      if (HS.send !== run) return;
    }
    run.done++;
    paintHome();
  }
  HS.send = null;
  paintHome();
  // What home now says about them (cover, revision), and what other devices changed meanwhile.
  if (sent) syncHome();
}

/* ---------------------------------------------------------------- keep
   Songs kept on this computer (docs/song-places.md): every song from home ("Keep all on
   this computer"), or the songs, albums and playlists asked for. The computer copies them
   into Music/Still Music, or the folder picked in Settings (desktop/keep-files.js), and they
   play from the copy once it is there. Only copies made here are ever removed; the person's
   own files never. The phone keeps its own (android/, Mirror.kt). A row marks only the
   exception: a song that streams from home. */
const KEEP = words('keep', {
  streams: ['h'], preview: ['s'], seen: ['when'], asking: ['h'], oldHome: ['h'], away: ['h'], notHere: ['h'],
  allNote: ['h'], offer: ['n', 'h'], offerSpace: ['n', 'size', 'free'], going: ['d', 'n'], now: ['t'], paused: ['d', 'n'],
  kept: ['t'], keptN: ['n'], removed: ['t'], removedN: ['n'], stopAway: ['h'], state: ['d', 'n'],
});
const MR = { busy: false, title: '', problem: '', look: '', owned: false, held: false, release: null, dflt: '', free: null, freeAt: 0, copied: 0 };
const homeName = () => home.conf?.name || KEEP.homeWord;
// Before songs could be kept one by one, a picked folder meant every song (Settings, Music at home).
if (store.get('keep-all', null) === null) store.set('keep-all', !!store.get('mirror-dir', ''));
// Each choice is also written at once by the computer itself (keep-files.json): the page's storage is
// written lazily, and a restart must find keeping where it was. At start that copy wins.
const KEEP_KEYS = ['keep-all', 'keep-ids', 'keep-lists', 'keep-not', 'keep-paused'];
function keepSet(k, v) {
  store.set(k, v);
  DESK?.mirrorAsk?.(Object.fromEntries(KEEP_KEYS.map((x) => [x, store.get(x, null)]))).catch(() => {});
}
MR.ready = (DESK?.mirrorAsk?.() || Promise.resolve(null)).then((a) => {
  let changed = false;
  if (a) for (const k of KEEP_KEYS) { if (a[k] != null && JSON.stringify(a[k]) !== JSON.stringify(store.get(k, null))) { store.set(k, a[k]); changed = true; } }
  else if (DESK?.mirrorAsk) keepSet('keep-all', store.get('keep-all', false));
  // The page may have been drawn with what the page's storage still had. Still starting (the app
  // awaits at its top), the first drawing reads these values itself and drawing now would throw.
  if (changed && !location.hash.startsWith('#/settings')) { try { render(); } catch { /* not started yet */ } }
}).catch((err) => console.warn('keep choices', err));
const keepAll = () => !!DESK?.mirrorGet && store.get('keep-all', false);
const keepPaused = () => store.get('keep-paused', false);
/** The folder songs are kept in: the one picked in Settings, else Music/Still Music. */
const mirrorDir = () => (DESK?.mirrorGet ? store.get('mirror-dir', '') || MR.dflt : '');
const pickedDir = () => !!store.get('mirror-dir', '');
DESK?.mirrorDefault?.().then((d) => { MR.dflt = d || ''; });
/** A playlist's or an album's songs, by its key (playlist:<id>, album:<album|artist>). */
function songsOf(key) {
  const [kind, ...rest] = key.split(':');
  const arg = rest.join(':');
  if (kind === 'playlist') { const pl = S.playlists.find((p) => p.id === arg); return pl ? resolve(pl).filter((r) => r.track).map((r) => r.track.id) : []; }
  if (kind === 'album') return (albums().find((a) => a.key === arg)?.tracks || []).map((t) => t.id);
  return [];
}
const keepAsk = () => ({ all: keepAll(), ids: store.get('keep-ids', []), lists: store.get('keep-lists', []), not: store.get('keep-not', []) });
const keepWanted = () => SP.wanted(S.every, keepAsk(), songsOf);
const keepNow = () => SP.progress(S.every, keepWanted(), store.get('keep-ids', []));
const awayMark = (say = KEEP.streams(homeName())) => { const w = esc(say); return `<span class="away" role="img" title="${w}" aria-label="${w}">${icon(homeIcon())}</span>`; };

/* A song streaming from home needs the line more than copying does: while the playing one has
   less than 12 s loaded ahead (30 s to go on again), copying waits and its download stops,
   to go on from its .part. Checked on the deck's own events, no timer. */
function holdCheck() {
  const t = current();
  const held = !!t && audio.dataset.id === t.id && SP.needsLine(audio, audio.dataset.from, MR.held ? 30 : 12);
  if (held === MR.held) return;
  MR.held = held;
  if (held && MR.busy) DESK?.mirrorAbort?.();
  if (!held) MR.release?.();
  paintKeep();
}
for (const ev of ['waiting', 'stalled', 'playing', 'progress', 'timeupdate', 'pause', 'emptied', 'ended']) onAudio(ev, holdCheck);
const lineFree = () => (MR.held ? new Promise((r) => { MR.release = () => { MR.release = null; r(); }; }) : null);
const aborted = (err) => /abort/i.test(String(err?.name || '') + String(err?.message || err));

/** Whether one of these paths is there. */
const anyThere = async (paths) => { for (const p of paths) if (await DESK.exists(p)) return true; return false; };
/**
 * The kept copies, looked at once a start and again when a few of them from all over do not answer: true to go
 * on. Single ones deleted by hand are forgotten, so they come again. With the folder away, or most of them gone
 * at once with their artist folders (a drive not mounted leaves an empty one, and copying on would fill the
 * system's drive), nothing is forgotten and nothing copied: they play from home until they are back.
 */
async function copiesThere(dir) {
  const copies = S.every.filter(SP.copyOf);
  if (!copies.length) return true;
  const some = await anyThere([0, .25, .5, .75].map((k) => copies[Math.floor(k * copies.length)].path));
  if (MR.look === (some ? 'there' : 'away')) return some;
  const gone = [];
  for (const t of copies) if (await DESK.exists(t.path)) COPY_AWAY.delete(t.id); else gone.push(t);
  const away = gone.length > 0 && ((await DESK.mirrorFree(dir, { create: !pickedDir() })) == null
    || (gone.length * 2 > copies.length && !(await anyThere(new Set(gone.map((t) => t.path.replace(/[\\/][^\\/]*$/, '')))))));
  MR.look = away ? 'away' : 'there';
  for (const t of gone) {
    if (away) { COPY_AWAY.add(t.id); continue; }
    COPY_AWAY.delete(t.id);
    delete t.path; delete t.mirrored;
    await putAll('tracks', [t]);
  }
  return !away;
}

async function mirrorPass() {
  await MR.ready;
  const dir = mirrorDir();
  if (!dir || !home.connected || MR.busy || keepPaused()) return;
  MR.busy = true;
  MR.problem = '';
  let fails = 0;
  const skip = new Set();
  try {
    // Copies made before keep-files.json are written down there, so they can still be removed.
    if (!MR.owned) { MR.owned = true; await DESK.mirrorOwn?.(dir, S.every.filter((t) => t.mirrored && t.path).map((t) => ({ id: t.id, path: t.path, size: t.size }))); }
    if (!(await copiesThere(dir))) { MR.problem = KEEP.missing; return; }
    for (;;) {
      if (mirrorDir() !== dir || !home.connected || keepPaused()) break;
      const t = keepNow().left.find((x) => S.byId.has(x.id) && !deadSongs[x.id] && !skip.has(x.id));
      if (!t) break;
      await lineFree();
      if (mirrorDir() !== dir || keepPaused()) break;
      const free = await DESK.mirrorFree(dir, { create: !pickedDir() });
      const fits = SP.room(free, t.size);
      if (fits === 'missing') { MR.problem = KEEP.missing; break; }
      MR.free = free; MR.freeAt = Date.now();
      if (fits === 'full') { MR.problem = KEEP.full; break; }
      MR.title = t.title || t.file || '';
      paintKeep();
      try {
        const r = await DESK.mirrorGet({ base: home.conf.base, token: home.conf.token, id: t.id, dir, artist: t.artist, file: t.file, size: t.size });
        fails = 0;
        if (!r?.path) { skip.add(t.id); continue; }
        // The library may have been reloaded meanwhile: the copy goes on the current object.
        const now = S.byId.get(t.id);
        if (!now) { await DESK.mirrorDrop(dir, r.path); continue; }
        for (const x of new Set([now, t])) { x.path = r.path; x.mirrored = true; }
        COPY_AWAY.delete(t.id);
        await putAll('tracks', [now]);
        MR.copied++;
        // Its rows lose the mark where they stand (no redraw under the pointer).
        // Changed by hand, so the next draw compares the row again (ROWKEEP).
        $$(`.tr[data-id="${CSS.escape(t.id)}"] .away`).forEach((el) => { el.closest('.tr')._sig = null; el.remove(); });
      } catch (err) {
        // Paused, or a stream needed the line: the .part stays and the loop decides.
        if (aborted(err)) continue;
        console.warn('copying failed', t.title, err);
        if (++fails >= 3) { MR.problem = KEEP.stopAway(homeName()); break; }
        skip.add(t.id);
      }
    }
  } finally {
    MR.busy = false;
    MR.title = '';
    const left = keepNow().left.length;
    if (!left && MR.copied && keepAll()) toast(KEEP.done);
    if (!left) MR.copied = 0;
    paintKeep();
    // What is kept here goes home with the next sync (places), not in a sync of its own.
  }
}
function setKeepAll(on) {
  keepSet('keep-all', on);
  if (on) { keepSet('keep-not', []); keepSet('keep-paused', false); store.set('keep-offer-gone', true); }
  paintKeep();
  mirrorPass();
}
function pauseKeep(on) {
  keepSet('keep-paused', on);
  if (on) DESK?.mirrorAbort?.();
  paintKeep();
  if (!on) mirrorPass();
}
/** Keep these songs (one, an album's, a playlist's) here; `key` keeps the list, so songs added to it later come too. */
function keepSongs(ts, key, name) {
  const ids = ts.map((t) => t.id);
  const not = new Set(store.get('keep-not', []));
  for (const id of ids) not.delete(id);
  keepSet('keep-not', [...not]);
  if (key) keepSet('keep-lists', [...new Set([...store.get('keep-lists', []), key])]);
  else keepSet('keep-ids', [...new Set([...store.get('keep-ids', []), ...ids])]);
  keepSet('keep-paused', false);
  toast(ids.length === 1 && !key ? KEEP.kept(ts[0].title) : KEEP.keptN(ids.length));
  paintKeep();
  mirrorPass();
}
/** Remove them from this computer: only copies made here, never home's or another device's, never your own files. Undo for 7 s. */
function removeSongs(ts, key, name) {
  const was = { ids: store.get('keep-ids', []), lists: store.get('keep-lists', []), not: store.get('keep-not', []) };
  const ids = new Set(ts.map((t) => t.id));
  keepSet('keep-ids', was.ids.filter((id) => !ids.has(id)));
  if (key) keepSet('keep-lists', was.lists.filter((k) => k !== key));
  keepSet('keep-not', [...new Set([...was.not, ...ids])]);
  const copies = ts.filter(SP.copyOf);
  let undone = false;
  const drop = setTimeout(async () => {
    if (undone) return;
    const dir = mirrorDir();
    for (const t of copies) {
      if (!t.mirrored || !t.path || keepWanted().has(t.id)) continue;
      await DESK.mirrorDrop(dir, t.path).catch(() => {});
      for (const x of new Set([t, S.byId.get(t.id)].filter(Boolean))) { delete x.path; delete x.mirrored; }
      await putAll('tracks', [S.byId.get(t.id) || t]);
    }
    if (copies.length) { await load(); if (!location.hash.startsWith('#/settings')) render(); }
    paintKeep();
  }, 7000);
  paintKeep();
  toast(ts.length === 1 && !key ? KEEP.removed(ts[0].title) : KEEP.removedN(ts.length), { label: T.undo, run: () => {
    undone = true;
    clearTimeout(drop);
    keepSet('keep-ids', was.ids); keepSet('keep-lists', was.lists); keepSet('keep-not', was.not);
    paintKeep();
    mirrorPass();
  } });
}
/** Keep and Remove for a song's, an album's or a playlist's menu: only what applies. */
function keepItems(ts, key = null, name = '') {
  const can = SP.keepActions(ts, keepWanted(), { can: !!DESK?.mirrorGet, connected: home.connected });
  return can.map((k) => (k === 'keep'
    ? { label: KEEP.keep, icon: 'download', run: () => keepSongs(ts, key, name) }
    : { label: KEEP.remove, icon: 'close', run: () => removeSongs(ts, key, name) }));
}

async function pickMirror() {
  const was = mirrorDir();
  const dir = await DESK.mirrorPick(was || undefined, { title: FILES.mirror });
  if (!dir || dir === was) return;
  store.set('mirror-dir', dir);
  MR.free = null;
  // Copies move along to the new folder instead of coming down again.
  if (was) {
    for (const t of S.every.filter((x) => x.mirrored && x.path)) {
      const p = await DESK.mirrorMove(was, dir, t.path).catch(() => null);
      if (p) t.path = p; else { delete t.path; delete t.mirrored; }
      await putAll('tracks', [t]);
    }
  }
  COPY_AWAY.clear();
  MR.look = '';
  paintKeep();
  mirrorPass();
}
function stopMirror() {
  const copies = S.every.filter((t) => t.mirrored && t.path);
  const stop = async () => {
    const dir = mirrorDir();
    keepSet('keep-all', false);
    keepSet('keep-ids', []);
    keepSet('keep-lists', []);
    keepSet('keep-not', []);
    DESK.mirrorAbort?.();
    for (const t of copies) {
      await DESK.mirrorDrop(dir, t.path).catch(() => {});
      delete t.path;
      delete t.mirrored;
      await putAll('tracks', [t]);
    }
    paintKeep();
    toast(SET.mirrorStopped(copies.length));
  };
  if (!copies.length) return stop();
  toast(SET.mirrorStopConfirm(copies.length), { label: SET.mirrorStopGo, run: stop });
}
/** Where keeping stands, in one line: copying (and what), paused, why it stopped, or how many are here. */
function keepNote() {
  const p = keepNow();
  if (MR.look === 'away' && S.every.some(SP.copyOf)) return KEEP.missing;
  if (!keepAll() && !p.left.length) return p.all ? KEEP.state(p.done, p.all) : KEEP.allNote(homeName());
  if (!p.left.length) return KEEP.state(p.done, p.all);
  if (keepPaused()) return KEEP.paused(p.done, p.all);
  if (MR.problem) return MR.problem;
  if (MR.held && MR.busy) return `${KEEP.going(p.done + 1, p.all)} · ${KEEP.waits}`;
  if (MR.busy && MR.title) return `${KEEP.going(p.done + 1, p.all)} · ${KEEP.now(MR.title)}`;
  return KEEP.going(p.done + 1, p.all);
}
/* Settings, Music at home: the same words as the offer and the menus. */
const mirrorRows = () => {
  if (!DESK?.mirrorGet) return [];
  const p = keepNow();
  return [
    setSwitch('keep-all', false, KEEP.all, keepNote(), (on) => setKeepAll(on)),
    p.left.length && setAction('keep-pause', keepPaused() ? KEEP.resume : KEEP.pause, keepNote(), () => pauseKeep(!keepPaused())),
    setAction('mirror-pick', KEEP.folder, mirrorDir() || SET.mirrorPick, pickMirror, { icon: icon('folder') }),
    S.every.some((t) => t.mirrored && t.path) && setAction('mirror-stop', KEEP.removeAll, KEEP.removeAllNote, stopMirror),
  ];
};

/* The offer to keep everything, and then its progress: on the page with all songs, and once on
   Home while this computer keeps few of them (it can be put away there). One line and one button. */
function keepOffer(where) {
  if (!DESK?.mirrorGet || !home.connected) return '';
  const p = keepNow();
  const going = keepAll() && p.left.length > 0;
  if (where === 'home' ? !(going || SP.offers(S.every, { connected: true, keepAll: keepAll(), gone: store.get('keep-offer-gone', false) })) : !going && (keepAll() || !S.every.some(SP.streams))) return '';
  return `<div class="keep-offer" data-keep-offer="${where}" role="group" aria-label="${esc(KEEP.all)}">${keepOfferIn(where)}</div>`;
}
function keepOfferIn(where) {
  const p = keepNow();
  const going = keepAll() && p.left.length > 0;
  if (!MR.freeAt || Date.now() - MR.freeAt > 30000) freeSoon();
  const all = S.every.filter(SP.streams);
  const size = bytes(all);
  const free = MR.free != null ? bytes([{ size: MR.free }]) : '';
  const say = going
    ? `<b>${esc(keepPaused() ? KEEP.paused(p.done, p.all) : KEEP.going(Math.min(p.all, p.done + 1), p.all))}</b><span class="sub">${esc(MR.problem || (keepPaused() ? '' : MR.held && MR.busy ? KEEP.waits : MR.title ? KEEP.now(MR.title) : ''))}</span>`
    : `<b>${esc(KEEP.offer(all.length, homeName()))}</b><span class="sub">${esc(size ? KEEP.offerSpace(all.length, size, free) : '')}</span>`;
  const act = going
    ? `<button class="btn" type="button" data-keep="${keepPaused() ? 'resume' : 'pause'}">${icon(keepPaused() ? 'play' : 'pause')}${esc(keepPaused() ? KEEP.resume : KEEP.pause)}</button>`
    : `<button class="btn primary" type="button" data-keep="all">${icon('download')}${esc(KEEP.all)}</button>`;
  const gone = where === 'home' && !going ? `<button class="ib sm" type="button" data-keep="gone" aria-label="${esc(KEEP.notNow)}" title="${esc(KEEP.notNow)}">${icon('close')}</button>` : '';
  return `<p class="keep-say" aria-live="polite">${say}</p><span class="keep-acts">${act}${gone}</span>`;
}
/** Free space where songs go, asked quietly; the line shows it once known. */
function freeSoon() {
  const dir = mirrorDir();
  if (!dir || MR.asking) return;
  MR.asking = true;
  DESK.mirrorFree(dir, { create: !pickedDir() }).then((f) => { MR.free = f; MR.freeAt = Date.now(); }).finally(() => { MR.asking = false; paintKeep(true); });
}
/** The offer lines and Settings follow what keeping does, in place. */
function paintKeep(quiet = false) {
  for (const el of $$('[data-keep-offer]')) {
    const html = keepOfferIn(el.dataset.keepOffer);
    if (el.innerHTML === html) continue;
    // The focused button keeps focus when the line changes under it.
    const had = el.contains(document.activeElement) ? document.activeElement.dataset.keep : null;
    el.innerHTML = html;
    if (had) el.querySelector('[data-keep]')?.focus({ preventScroll: true });
  }
  if (!quiet) SETTINGS?.paint();
}
document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-keep]');
  if (!b) return;
  const k = b.dataset.keep;
  if (k === 'all') setKeepAll(true);
  else if (k === 'pause') pauseKeep(true);
  else if (k === 'resume') pauseKeep(false);
  else if (k === 'gone') {
    store.set('keep-offer-gone', true);
    const line = b.closest('.keep-offer');
    line?.remove();
    $('#homeSearch')?.focus({ preventScroll: true });
  }
});

/* Where it is: each of your devices that keeps the song. This computer knows itself; home says
   what the others told it (server/places.mjs), with when a device was last seen if that is long ago. */
const placesOk = () => home.connected && store.get('home-places', '') === home.conf.base;
const when = (ms) => {
  const rtf = new Intl.RelativeTimeFormat(LANG, { numeric: 'auto' });
  const d = (ms - Date.now()) / 864e5;
  return Math.abs(d) >= 1 ? rtf.format(Math.round(d), 'day') : rtf.format(Math.round(d * 24), 'hour');
};
function placesHtml(t, report) {
  const rows = SP.placesOf(t, { home: home.connected || t.home ? homeName() : null, report: report?.devices ? report : null });
  const kindIcon = (r) => (r.kind === 'home' ? homeIcon() : iconFor(r.kind === 'this' ? C.name : r.name) || ({ this: 'laptop', phone: 'phone', tablet: 'tablet', watch: 'watch' })[r.kind] || 'computer');
  const li = rows.map((r) => {
    const name = r.kind === 'this' ? KEEP.thisComputer : r.name;
    const sub = r.kind === 'home' ? KEEP.yourHome : r.kind === 'this' ? (r.own ? KEEP.ownFile : KEEP.copy) : r.seen ? KEEP.seen(when(r.seen)) : '';
    return `<li>${icon(kindIcon(r))}<span class="pl-t"><b>${esc(name)}</b>${sub ? `<span class="sub">${esc(sub)}</span>` : ''}</span></li>`;
  }).join('');
  const note = !t.home ? KEEP.onlyHere
    : !home.connected ? KEEP.away(homeName())
    : !placesOk() ? KEEP.oldHome(homeName())
    : !report ? KEEP.asking(homeName())
    : report.away ? KEEP.away(homeName())
    : !isHere(t) ? KEEP.notHere(homeName()) : '';
  const keep = keepItems([t]).find((it) => it.icon === 'download');
  return `<div class="menu-head" id="placesHead">${esc(KEEP.where)}</div><ul class="places-list" aria-labelledby="placesHead">${li}</ul>${note ? `<p class="menu-note">${esc(note)}</p>` : ''}${keep ? `<button role="menuitem" data-places-keep>${icon('download')}<span>${esc(KEEP.keep)}</span></button>` : ''}`;
}
function openPlaces(t, x, y) {
  menuReturn = document.activeElement;
  menu.items = [];
  menu.innerHTML = `<div class="places" role="group" aria-labelledby="placesHead" tabindex="-1" aria-live="polite">${placesHtml(t, null)}</div>`;
  placeMenu(x, y);
  const box = menu.querySelector('.places');
  box.focus({ preventScroll: true });
  const paint = (report) => {
    if (!menu.contains(box)) return;
    box.innerHTML = placesHtml(t, report);
    placeMenu(parseFloat(menu.style.left), parseFloat(menu.style.top));
  };
  box.addEventListener('click', (e) => { if (e.target.closest('[data-places-keep]')) { closeMenu(); keepSongs([t]); } });
  if (placesOk() && t.home) home.call(`/api/places?ids=${encodeURIComponent(t.id)}`, { timeout: 8000 }).then(paint, () => paint({ away: true }));
}
/** The first start finds the home on your Tailscale devices and connects; nothing to click. */
async function autoConnect() {
  if (home.connected || store.get('home-left', false) || !DESK) return;
  try {
    const f = await home.find();
    if (f.homes.length === 1 && !home.connected) await connectHome(f.homes[0]);
    else HS.found = f;
  } catch { /* no tailnet now: Settings, Your devices */ }
}

async function findHomes() {
  HS.finding = true;
  HS.found = null;
  paintHome();
  try { HS.found = await home.find(); } catch { HS.found = { homes: [] }; }
  HS.finding = false;
  paintHome();
}
async function connectHome(h) {
  await leftForGood(); // a home left a moment ago
  try {
    await home.connect(h);
    store.set('home-left', false);
    HS.found = null;
    paintHome();
    toast(SET.homeJoined(home.conf.name));
    await syncHome();
  } catch (err) {
    HS.error = err.status === 403 ? SET.homeNotYours : SET.homeAway;
    paintHome();
  }
}
/** Leaves the home at once and offers Undo. What cannot be made again (the copies in the keep folder, what was
    learned) goes only when the toast has gone (leftForGood), or at the next start if the app was closed meanwhile. */
async function leaveHome() {
  await leftForGood();
  const own = JOIN.isHere();
  const { name } = home.conf, copies = [];
  const was = { conf: home.conf, told: store.get('keeps-told', null), places: store.get('home-places', ''), learn: null, gone: [], marks: new Map(), pushed: new Map() };
  // Chosen: the next start does not connect by itself.
  store.set('home-left', true);
  HS.send = HS.unsent = null; // songs still going there stop (sendHome)
  store.set('keeps-told', null);
  store.set('home-places', '');
  was.icons = [{ ...ICONS_NOW }, { ...ICONS_OUT }];
  setIcons({}, {});
  [paired, pairedAt] = [[], 0];
  for (const t of S.every) {
    if (t.remote) {
      was.gone.push(t);
      if (t.mirrored && t.path) copies.push([mirrorDir(), t.path]);
      await remove('tracks', t.id);
      S.byId.delete(t.id);
    } else if (t.home) { was.marks.set(t.id, { home: t.home, homeKeys: t.homeKeys }); delete t.home; delete t.homeKeys; await putAll('tracks', [t]); }
  }
  for (const pl of S.playlists) if (pl.pushed) { was.pushed.set(pl.id, pl.pushed); delete pl.pushed; await putAll('playlists', [pl]); }
  store.set('left', { copies, forget: rec.remote || rec.explore, here: JOIN.isHere() });
  if (rec.remote || rec.explore) was.learn = rec.configure('enabled', false);
  extras.sync([]);
  // What home said about the profile belongs to that home; an answer on its way is dropped.
  rec.shared.clear();
  home.leave();
  closeLive();
  await load();
  paintHome();
  toast(own ? JOIN_W.hereOff : SET.homeLeft(name), { label: T.undo, run: () => backHome(was) }, { gone: leftForGood });
}
async function leftForGood() {
  const left = store.get('left', null);
  if (!left) return;
  store.set('left', null);
  if (left.forget) sigForget();
  if (left.here) await JOIN.stop(); // this computer was the home itself (join.js)
  for (const [dir, path] of left.copies) await DESK?.mirrorDrop?.(dir, path).catch(() => {});
}
/** Undo: the same home with the same songs, copies and learning, as if nothing had happened. */
async function backHome(was) {
  store.set('left', null);
  home.back(was.conf);
  store.set('home-left', false);
  store.set('keeps-told', was.told);
  store.set('home-places', was.places);
  setIcons(...was.icons);
  await putAll('tracks', [...was.gone, ...S.every.filter((t) => was.marks.has(t.id)).map((t) => Object.assign(t, was.marks.get(t.id)))]);
  await putAll('playlists', S.playlists.filter((p) => was.pushed.has(p.id)).map((p) => Object.assign(p, { pushed: was.pushed.get(p.id) })));
  was.learn?.();
  await load();
  paintHome();
  openLive();
  syncHome();
}
/** "2 min ago", "yesterday", "3 days ago": the kit's words. */
const ago = (ms) => window.StillUI.sinceWords(ms, LANG);
function homeNote() {
  if (HS.error) return HS.error;
  if (HS.send) return SET.homeSending(HS.send.done, HS.send.total, home.conf.name);
  if (HS.busy) return SET.homeSyncing;
  const here = S.every.filter(isHere).length, there = S.every.filter((t) => t.home).length;
  const state = SET.homeState(there, here, home.conf.at ? ago(home.conf.at) : '');
  const unsent = store.get('home-send', true) && HS.unsent ? S.every.filter((t) => !t.home && HS.unsent.has(t.id)).length : 0;
  return unsent ? `${state}. ${SET.homeUnsent(unsent)}` : state;
}
/** Settings, Music at home: find a home and use it, then what goes to and from it. */
function homeRows() {
  const turns = icon('sync');
  if (JOIN.isHere()) {
    return [{ key: 'home-here', kind: 'switch', title: JOIN_W.hereOn, note: HS.error || HS.send ? homeNote() : JOIN_W.hereOnNote(homeNote()), on: true, set: (on) => { if (!on) leaveHome(); } },
      JOIN.phoneRow(),
      setAction('home-sync', SET.homeSync, SET.homeSyncNote, syncHome, { icon: turns, busy: HS.busy })];
  }
  if (home.connected) {
    return [setInfo('home', SET.homeOn(home.conf.name), homeNote()),
      ...(DESK ? [JOIN.phoneRow()] : []),
      setAction('home-sync', SET.homeSync, SET.homeSyncNote, syncHome, { icon: turns, busy: HS.busy }),
      setSwitch('home-send', true, SET.homeSend, SET.homeSendNote(home.conf.name), (on) => { if (on) syncHome(); }),
      ...mirrorRows(),
      setAction('home-leave', SET.homeLeave, SET.homeLeaveNote, leaveHome)];
  }
  const f = HS.found;
  let note = SET.homeFindNote;
  if (HS.finding) note = SET.homeLooking;
  else if (HS.error) note = HS.error;
  else if (f && !f.homes.length) note = f.tailscale === false ? SET.homeNoTailscale : SET.homeNone;
  return [setAction('home-find', SET.homeFind, note, findHomes, { icon: turns, busy: HS.finding }),
    ...(JOIN.canHost ? [JOIN.hostRow()] : []),
    ...(f?.homes || []).map((h) => setAction(`home:${h.base}`, SET.homeUse(h.name), SET.homeSongs(h.songs), () => connectHome({ base: h.base, name: h.name }))),
    f && !f.homes.length && { key: 'home-at', kind: 'own', make: homeAt }];
}
/** Phone and computer together (join.js). */
const JOIN_W = words('join', { hereOnNote: ['state'], needsAs: ['login'], said: ['t'], joined: ['d'] });
const JOIN = createJoin({ NATIVE: DESK, home, W: JOIN_W, connect: connectHome, paint: paintHome,
  ui: { ask: (o) => window.StillUI.ask(o), esc, toast: (...a) => toast(...a), icon } });
/* An icon of your own for each device (device-icons.js). */
const ICON_W = words('icons', { pick: ['n'] });
let paired = [], pairedAt = 0;
function setIcons(now, out) {
  for (const [to, from] of [[ICONS_NOW, now], [ICONS_OUT, out]]) { for (const k of Object.keys(to)) delete to[k]; Object.assign(to, from); }
  store.set('device-icons', ICONS_NOW);
  store.set('device-icons-out', ICONS_OUT);
}
/** The home's icons after a sync. An older home has none to say: what was picked waits for one that does. */
function takeIcons(theirs, sent = {}) {
  if (!theirs) return;
  const out = Object.fromEntries(Object.entries(ICONS_OUT).filter(([k, v]) => sent[k]?.at !== v.at));
  const next = { ...theirs, ...out }, look = JSON.stringify(ICONS_NOW);
  setIcons(next, out);
  if (JSON.stringify(ICONS_NOW) !== look) paintIcons();
}
/** Every place that shows a device: the bar, the marks in the lists, the settings. */
function paintIcons() {
  paintConnect();
  for (const use of $$('.away use')) use.setAttribute('href', `#i-${homeIcon()}`);
  paintHome();
}
function pickIcon(key, id) {
  const v = { icon: id, at: Date.now() };
  setIcons({ ...ICONS_NOW, [key]: v }, { ...ICONS_OUT, [key]: v });
  paintIcons();
  syncHome(); // The other devices show it a moment later.
}
/** Who is connected here: asked as the page opens, not at every change on it. */
async function learnPaired() {
  if (!home.connected || Date.now() - pairedAt < 15000) return;
  pairedAt = Date.now();
  const got = await home.call('/api/devices', { timeout: 8000 }).catch(() => null);
  if (!got?.devices || JSON.stringify(got.devices) === JSON.stringify(paired)) return;
  paired = got.devices;
  paintHome();
}
const plainIcon = (d) => (d.what === 'home' ? 'home' : ownGlyph(d.device));
function iconRows() {
  if (!home.connected || !C.name) return [];
  const whats = { home: KEEP.yourHome, this: KEEP.thisComputer };
  return iconDevices({ home: homeName(), me: meNow(), paired, open: C.devices }).map((d) => setAction(`icon:${d.key}`, d.name,
    whats[d.what] || ICON_W[d.device.kind ? ownGlyph({ ...d.device, out: null }) : 'other'],
    () => openIcons(d), { icon: icon(pickedIcon(ICONS_NOW, d.key, hasIcon) || plainIcon(d)) }));
}
/** The icons to pick from, in a menu at the end of the device's row. */
function openIcons(d) {
  const row = $(`.set-host [data-row="${CSS.escape(`icon:${d.key}`)}"]`), r = row?.getBoundingClientRect();
  if (!r) return;
  const now = pickedIcon(ICONS_NOW, d.key, hasIcon);
  menuReturn = document.activeElement;
  menu.items = [];
  const cell = (id) => `<button role="menuitemradio" aria-checked="${id === now}" data-icon="${id}" title="${esc(ICON_W[id])}" aria-label="${esc(ICON_W[id])}">${icon(id)}</button>`;
  menu.innerHTML = `<div class="icon-pick" role="group" tabindex="-1" aria-label="${esc(ICON_W.pick(d.name))}"><div class="icon-grid">${ICONS.filter(hasIcon).map(cell).join('')}</div><button class="icon-auto" role="menuitemradio" aria-checked="${!now}" data-icon="">${icon(plainIcon(d))}<span>${esc(ICON_W.auto)}</span>${now ? '' : icon('check')}</button></div>`;
  placeMenu(r.right - 262, r.bottom + 4);
  const box = menu.querySelector('.icon-pick');
  (keysLast ? box.querySelector('[aria-checked="true"]') : box).focus({ preventScroll: true });
  box.addEventListener('click', (e) => {
    const b = e.target.closest('[data-icon]');
    if (!b) return;
    closeMenu();
    if (b.dataset.icon !== now) pickIcon(d.key, b.dataset.icon);
  });
}
/** The home's address, typed. */
function homeAt() {
  const form = made(`<form class="st-settings-row st-info home-at"><input name="at" placeholder="${esc(SET.homeAtHint)}" aria-label="${esc(SET.homeAtHint)}" autocomplete="off" spellcheck="false"><button class="st-chip" type="submit">${esc(SET.homeAtGo)}</button></form>`);
  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    HS.finding = true;
    paintHome();
    const h = await home.findAt(form.elements.at.value || '');
    HS.finding = false;
    if (h) return connectHome(h);
    HS.error = SET.homeNotThere;
    paintHome();
    HS.error = '';
  });
  return form;
}
function paintHome() { SETTINGS?.paint(); }

/** The plugins' switch rows (plugins.js) are markup that is drawn again often, so a knob is wired to
    StillUI.grabSwitch the moment a finger lands on it. A slide flips its row with 'still-flip', which
    plugins.js takes like the row's click (the click after a slide is swallowed). The kit's own rows
    do all this themselves. */
function grabSwitches() {
  const wired = new WeakSet();
  document.addEventListener('pointerdown', (e) => {
    const sw = e.target.closest?.('.plug-section [role=switch] > .st-switch');
    if (!sw || wired.has(sw) || !window.StillUI?.grabSwitch) return;
    wired.add(sw);
    const row = sw.parentElement;
    window.StillUI.grabSwitch(sw, {
      on: () => row.getAttribute('aria-checked') === 'true',
      disabled: () => row.getAttribute('aria-disabled') === 'true' || row.getAttribute('aria-busy') === 'true',
      set: () => row.dispatchEvent(new CustomEvent('still-flip', { bubbles: true })),
    });
  }, true);
}
/* Settings, Cover light: Minimal, then Player and Pages, each a row of choices (paintLight). */
const LIGHT = words('light');
const lightNote = (kind) => {
  if (kind === 'page') return LIGHT.pagesNote[pageLight()];
  const v = playerLight();
  return v === 'deep' && document.documentElement.dataset.theme === 'light' ? LIGHT.playerNote.deepLight : LIGHT.playerNote[v];
};
const lightChoice = (kind, keys, value) => ({ key: `light-${kind}`, kind: 'chips', title: kind === 'page' ? LIGHT.pages : LIGHT.player, note: lightNote(kind), value,
  choices: keys.map((k) => ({ value: k, title: LIGHT[k] })), set: (v) => store.set(kind === 'page' ? 'page-light' : 'np-light', v) });
const lightRows = () => [
  { key: 'light-minimal', kind: 'switch', title: LIGHT.minimal, note: LIGHT.minimalNote, on: playerLight() === 'off' && pageLight() === 'off', set: setMinimal },
  lightChoice('player', ['off', 'glow', 'deep'], playerLight()),
  lightChoice('page', ['off', 'glow'], pageLight()),
];
/* How covers are drawn (LOOKART): the kind and the colours, for songs without a picture of their own. */
const ARTW = words('art');
const ART_STYLES = ['every', 'shapes', 'clay', 'paper', 'nature', 'night', 'screen', 'silk'];
const artChoice = (key, keys, usual, title, note) => ({ key, kind: 'chips', title, note, value: store.get(key, usual), choices: keys.map((k) => ({ value: k, title: ARTW[k] })), set: (v) => store.set(key, v) });
const artRows = () => [
  artChoice('art-style', ART_STYLES, 'every', w('setting.artStyle'), w('setting.artStyle.line')),
  artChoice('art-colors', ['song', 'pack'], 'song', w('setting.artColors'), w('setting.artColors.line')),
];
/** Minimal on keeps what was chosen, to come back to when it is turned off again. */
function setMinimal(on) {
  if (on) store.set('light-before', [playerLight(), pageLight()]);
  const [was] = store.get('light-before', []) || [];
  store.set('np-light', on ? 'off' : ['glow', 'deep'].includes(was) ? was : 'glow');
  store.set('page-light', on ? 'off' : 'glow');
}
function leaveSettings() {
  if (!location.hash.startsWith('#/settings')) return;
  // From a page opened from the list: all steps back at once.
  const steps = location.hash.startsWith('#/settings/') ? 1 + SETNAV.deep : 1;
  SETNAV.deep = 0;
  if (history.length > steps && settingsFrom) history.go(-steps);
  else location.hash = settingsFrom || '#/';
}
let settingsFrom = null;

/* ----------------------------------------------------------------- views */

const thead = (showAlbum, dates = false) => `<div class="thead ${showAlbum ? '' : 'noalbum'}"><span class="n">#</span><span>${esc(T.title)}</span>${showAlbum ? `<span class="al">${esc(T.album)}</span>` : ''}${dates ? `<span class="dt">${esc(T.base.dateAdded)}</span>` : ''}<span class="q">${esc(T.quality)}</span><span></span><span class="d" aria-label="${esc(T.duration)}">${icon('clock')}</span></div>`;
/* A page opened fresh draws its first 40 rows (two screens) at once; the rest
   are added 60 a frame after the first paint (fillRows), so a 1315 song list
   opens as fast as a short one and no frame does much. Play and shuffle always
   get every song. */
let rowCap = Infinity;
const FILL = [];
function trackRows(rows, { ctx, showAlbum = true, numbered = true, getting = false, arrange = null } = {}) {
  const playable = rows.filter((r) => r.track).map((r) => r.track.id);
  const dates = baseDesk() && showAlbum;
  // Base looks through a list on its page: the rows left keep their place in the whole list (`at`), which still is what plays.
  const q = listQ(ctx?.key);
  if (q) {
    rows = within(rows, q, ({ track, item }) => { const it = item || track; return [it.title, it.artist, it.album]; });
    arrange = null;
    if (!rows.length) return `<p class="sub list-none">${esc(T.base.none(q))}</p>`;
  }
  // A playlist that can be rearranged (PLORDER): every row, missing ones too, carries a key
  // that follows the song (a second copy of it counts on), so rows glide to their new places.
  const keys = arrange ? arrangeKeys(rows) : null;
  const k = (i) => (keys ? ` data-key="${esc(keys[i])}"` : '');
  // Rows still to come hold their room, so the scrollbar does not jump when they land.
  const later = rows.length > rowCap * 1.5 ? rows.length - rowCap : 0;
  const cur = current()?.id;
  const fetching = fetchingKeys();
  const head = thead(showAlbum, dates);
  const row = (r, i) => {
    i = r.at ?? i;
    const t = r.track, it = r.item || t;
    const n = `<span class="n"><span class="num">${numbered ? i + 1 : ''}</span>${t ? `<span class="eq"><i></i><i></i><i></i></span>${icon('play')}` : ''}</span>`;
    // A missing song says what its sources answered, under its name (always in sight, whatever the columns).
    const note = t ? null : wantNote(it);
    const xp = (t ? t.explicit : note?.song?.explicit) ? `<span class="xp" title="${esc(T.explicit)}" aria-label="${esc(T.explicit)}"><span class="st-ink-label">E</span></span>` : '';
    // Only the exception is marked: a song that streams from home. Kept songs show nothing extra.
    const away = t && SP.streams(t) ? awayMark() : '';
    const why = !note ? '' : note.why === 'adult' ? T.wantAdult : note.why === 'none' ? T.wantNone : note.why === 'failed' ? T.wantFailed : note.why === 'check' ? T.wantCheck : T.wantFound;
    const whyEl = why ? `<span class="why ${note.why || 'found'}"> · ${esc(why)}</span>` : '';
    const main = `<span class="main">${t ? cover(t, 'ms') : `<span class="cover ms">${letter(it.title)}</span>`}<span class="tt"><span class="t">${esc(it.title)}</span><span class="a">${away}${xp}${artistLinks(it.artist)}${whyEl}</span></span></span>`;
    if (!t && fetching.has(matchKey(it.title, it.artist))) return `<li class="tr missing fetching"${k(i)}>${n}${main}<span class="want getting">${dlMark({ want: matchKey(it.title, it.artist) })}</span><span></span><span class="d">${fmt(it.seconds)}</span></li>`;
    if (!t && (getting || WEB.queued.has(wantKey(it)))) return `<li class="tr missing queued"${k(i)}>${n}${main}<span class="want">${esc(T.inLine)}</span><span></span><span class="d">${fmt(it.seconds)}</span></li>`;
    if (!t) {
      const q = encodeURIComponent(`${it.artist} ${it.title}`);
      const signIn = note?.why === 'adult' && canSignIn(note.song);
      const find = note?.why === 'none';
      const action = signIn ? `<button class="link want-signin" type="button" data-cmd="source-sign-in" data-source="${esc(note.song.source)}">${esc(T.signInSource)}</button>`
        : find ? `<a class="get" href="#/search/${q}" title="${esc(T.wantSearch)}" aria-label="${esc(T.wantSearch)}">${icon('search')}</a>`
        : canSave() ? getButton(wantKey(it), { want: { title: it.title, artist: it.artist, album: it.album }, retry: !!note?.why }) : '<span></span>';
      return `<li class="tr missing"${k(i)}>${n}${main}<span class="want">${esc(T.notIn)} · <a href="https://www.qobuz.com/de-de/search?q=${q}" target="_blank" rel="noreferrer">Qobuz</a> · <a href="https://bandcamp.com/search?q=${q}" target="_blank" rel="noreferrer">Bandcamp</a></span>${action}${signIn ? '' : `<span class="d">${fmt(it.seconds)}</span>`}</li>`;
    }
    const album = showAlbum ? `<span class="al">${t.album ? `<a href="#/album/${encodeURIComponent(`${t.album}|${t.artist}`)}">${esc(t.album)}</a>` : ''}</span>` : '';
    const date = dates ? `<span class="dt">${esc(addedOn(it.added ?? t.added, LANG))}</span>` : '';
    return `<li class="tr ${cur && t.id === cur ? 'current' : ''} ${isNew(t.id) ? 'arrive' : ''}" data-id="${esc(t.id)}" data-idx="${i}"${k(i)} tabindex="0">${n}${main}${album}${date}<span class="q">${esc([t.format, t.quality].filter(Boolean).join(' '))}</span>${likeBtn(t.id, '')}<span class="d">${fmt(t.duration)}</span></li>`;
  };
  let fill = '';
  if (later) {
    const job = { id: FILL.length + 1, rows, row, at: rowCap };
    FILL.push(job);
    fill = ` data-fill="${job.id}" style="padding-bottom:${later * rowHeight()}px"`;
  }
  // A long list drawn by render: drawn whole, its rows' markup is noted (ROWKEEP.lists); drawn again,
  // each keyed row is a stand-in (ROWKEEP.jobs).
  const list = ROWKEEP.rec && rows.length > 60 ? ROWKEEP.lists.push([]) - 1 : -1;
  const out = list < 0 ? row : (r, i) => {
    const html = row(r, i);
    if (!ROWKEEP.on) { ROWKEEP.lists[list].push(html); return html; }
    const open = /^<li\b[^>]*>/.exec(html)?.[0] || '';
    const id = / data-id="([^"]*)"/.exec(open)?.[1], key = / data-key="([^"]*)"/.exec(open)?.[1];
    if (id == null && key == null) return html;
    const n = ROWKEEP.jobs.push({ html, sig: rowSig(html), idx: / data-idx="(\d+)"/.exec(open)?.[1] ?? null, num: /<span class="num">([^<]*)<\/span>/.exec(html)?.[1] ?? '' }) - 1;
    return `<li${id != null ? ` data-id="${id}"` : ''}${key != null ? ` data-key="${key}"` : ''} data-keep="${n}"></li>`;
  };
  return `${head}<ol class="tracks ${showAlbum ? '' : 'noalbum'}"${arrange ? ` data-plorder="${esc(arrange)}"` : ''}${list < 0 ? '' : ` data-rows="${list}"`} data-ctx='${attr(ctx || {})}' data-ids="${playable.join(',')}"${fill}>${(later ? rows.slice(0, rowCap) : rows).map(out).join('')}</ol>`;
}
/** Keys for a playlist's rows: its own entry id when it has one, else the song, counted on for copies. */
function arrangeKeys(rows) {
  const seen = new Map();
  return rows.map(({ item, track }) => {
    const b = item.entryId ? 'e:' + item.entryId : track ? 't:' + track.id : wantKey(item);
    const n = seen.get(b) || 0;
    seen.set(b, n + 1);
    return n ? `${b}#${n}` : b;
  });
}
/** The rest of capped lists, 60 rows a frame; a page left or redrawn meanwhile stops it. */
function fillRows(jobs, route) {
  const step = () => {
    if (location.hash !== route) return;
    let more = false;
    for (const job of jobs) {
      const ol = $(`#view ol[data-fill="${job.id}"]`);
      if (!ol || job.at >= job.rows.length) continue;
      const end = Math.min(job.rows.length, job.at + 60);
      const htmls = job.rows.slice(job.at, end).map((r, k) => job.row(r, job.at + k));
      ol.insertAdjacentHTML('beforeend', htmls.join(''));
      rowSigs(ol, htmls, job.at);
      job.at = end;
      const left = job.rows.length - end;
      if (left) { ol.style.paddingBottom = `${left * rowHeight()}px`; more = true; }
      else { ol.style.paddingBottom = ''; delete ol.dataset.fill; }
    }
    if (more) requestAnimationFrame(step);
  };
  requestAnimationFrame(() => requestAnimationFrame(step));
}

const asRows = (tracks) => tracks.map((track) => ({ track }));

function albums() {
  const map = new Map();
  for (const t of S.tracks) {
    if (!t.album) continue;
    const k = `${t.album}|${t.artist}`;
    if (!map.has(k)) map.set(k, { key: k, name: t.album, artist: t.artist, tracks: [] });
    map.get(k).tracks.push(t);
  }
  return [...map.values()];
}
function artists() {
  const map = new Map();
  for (const t of S.tracks) {
    const names = splitArtists(t.artist);
    for (const a of names.length ? names : [T.unknownArtist]) {
      if (!map.has(a)) map.set(a, []);
      map.get(a).push(t);
    }
  }
  return [...map.entries()].sort((a, b) => a[0].localeCompare(b[0]));
}

function emptyState() {
  return `<div class="empty-state">
    <svg class="mark" viewBox="0 0 30 22" aria-hidden="true"><rect x="0" y="7" width="4" height="8" rx="2"/><rect x="6.5" y="3" width="4" height="16" rx="2"/><rect x="13" y="0" width="4" height="22" rx="2"/><rect x="19.5" y="3" width="4" height="16" rx="2"/><rect x="26" y="7" width="4" height="8" rx="2"/></svg>
    <h1>${esc(BRING.B.title)}</h1>
    <p class="sub">${esc(BRING.B.or)}</p>
    ${BRING.field()}
    <div class="btns">${newDownloads().length ? `<button class="btn primary" data-act="downloads">${icon('note')}${esc(T.fromDownloads(newDownloads().length))}</button>` : ''}<button class="btn" data-act="add">${icon('plus')}${esc(T.addMusic)}</button><button class="btn" data-act="import">${icon('import')}${esc(T.importLists)}</button></div>
    <p class="hint">${esc(T.dropHint)}</p>
  </div>`;
}

/** Big header with the cover, then the play row (Spotify's order, Still's look). */
/* A page's menu (⋯, the play row's round button on the right): set by hero() as the page is drawn. */
let heroMore = [];
/** A collection's header, the phone's: the cover, the name and its line, then its row of actions, exactly the
    phone's: Shuffle round on the left, a wide Play in the middle (Pause while this list plays), one round action
    on the right. A page that can do more ([more]: delete, start radio, add music) has ⋯ there, and its menu
    holds the rest too: the missing songs to get ([get]), then the whole list into the queue. A page without
    keeps [side] (its missing songs to get) or Add to queue in that place. */
function hero({ cov, title, sub, ids, ctx, side = '', get = null, more = [], picture = '' }) {
  const h1 = typeof title === 'object'
    ? `<h1 class="rename" contenteditable="plaintext-only" spellcheck="false" data-rename="${title.id}" title="${esc(T.rename)}">${esc(title.name)}</h1>`
    : `<h1>${esc(title)}</h1>`;
  const on = playingFrom() === ctx.key && !audio.paused;
  heroMore = more.length ? [get, ids.length && { label: T.addQueue, icon: 'add-to-queue', run: () => queueAll(ids) }, '-', ...more].filter(Boolean) : [];
  if (heroMore[0] === '-') heroMore.shift();
  const off = ids.length ? '' : ' disabled';
  if (isBase()) return baseHero({ cov, h1, sub, ids, ctx, side, get, more, picture, on, off });
  const words = `<span class="w-play">${esc(T.play)}</span><span class="w-pause">${esc(T.pause)}</span>`;
  // Nothing to play yet (a list still coming in): the same buttons, resting, so the row keeps its shape.
  const shuffle = `<button class="ra" data-play='${attr({ ids, ctx, shuffle: true })}' aria-label="${esc(T.shuffle)}" title="${esc(T.shuffle)}"${off}>${icon('shuffle')}</button>`;
  const play = `<button class="pb bigplay wide ${on ? 'on' : ''}" data-key="${esc(ctx.key)}"${ids.length ? ` data-play='${attr({ ids, ctx })}'` : ''} aria-label="${esc(on ? T.pause : T.play)}"${off}>${PP}${words}</button>`;
  const right = more.length ? `<button class="ra" data-hero-more aria-haspopup="menu" aria-label="${esc(T.moreActs)}" title="${esc(T.moreActs)}">${icon('more')}</button>`
    : side || `<button class="ra" data-queue-all="${esc(ids.join(','))}" aria-label="${esc(T.addQueue)}" title="${esc(T.addQueue)}"${off}>${icon('add-to-queue')}</button>`;
  return `<header class="hero">${cov}<div class="meta">${h1}<p class="sub">${sub}</p>
    <div class="actions">${shuffle}${play}${right}</div></div></header>`;
}
/* Base: the cover at the left with the kind, the name and its line beside it; under them a row with Play, Shuffle and
   what else the page can do, and at its end the list's own search and how its songs show. An artist with a picture
   from the catalogue has it across the whole header instead (`picture`). */
const KIND = { playlist: 'kindPlaylist', liked: 'kindLiked', album: 'kindAlbum', mix: 'kindMix', all: 'kindAll', archived: 'kindAll', artist: 'kindArtist', 'artist-top': 'kindArtist' };
let heroGet = null;
function baseHero({ cov, h1, sub, ids, ctx, side, get, more, picture, on, off }) {
  heroGet = get;
  heroMore = more;
  const kind = ctx.key.split(':')[0], songs = !kind.startsWith('artist');
  const act = (cls, attrs, label, ic, dis = off) => `<button class="ib ${cls}" ${attrs} aria-label="${esc(label)}" title="${esc(label)}"${dis}>${icon(ic)}</button>`;
  return `<header class="hero ${picture ? 'wide' : ''}"${picture ? ` data-picture="${esc(picture)}"` : ''}>${picture ? '' : cov}<div class="meta"><p class="kind">${esc(T[KIND[kind]])}</p>${h1}<p class="sub">${sub}</p></div></header>
    <div class="hero-row"><button class="pb bigplay ${on ? 'on' : ''}" data-key="${esc(ctx.key)}"${ids.length ? ` data-play='${attr({ ids, ctx })}'` : ''} aria-label="${esc(on ? T.pause : T.play)}"${off}>${PP}</button>
      ${act('', `data-play='${attr({ ids, ctx, shuffle: true })}'`, T.shuffle, 'shuffle')}
      ${get ? act('', 'data-cmd="hero-get"', get.label, get.icon, '') : side}
      ${act('', `data-queue-all="${esc(ids.join(','))}"`, T.addQueue, 'add-to-queue')}
      ${more.length ? act('', 'data-hero-more aria-haspopup="menu"', T.moreActs, 'more', '') : ''}
      ${songs && ids.length ? `<span class="hero-end">${findField(`data-list-find="${esc(ctx.key)}"`, T.base.find, listQ(ctx.key))}
        <button class="view-as" data-cmd="list-view" aria-haspopup="menu" title="${esc(T.base.view)}"><span>${esc(compactRows() ? T.base.compact : T.base.list)}</span>${icon('queue')}</button></span>` : ''}</div>`;
}
/** What is looked for in the open list (Base), and in which; another page starts without. */
const LISTQ = { key: null, q: '' };
const listQ = (key) => (isBase() && key && LISTQ.key === key ? LISTQ.q : '');
/** The whole list at the end of the queue you made, before any autoplay songs: one toast for all of it. */
function queueAll(ids) {
  if (!ids.length) return;
  if (ids.length === 1) return addToQueue(ids[0]);
  if (!current()) return playQueue(ids, 0, null);
  insertAll(Math.max(S.qi + 1, Math.min(S.autoFrom, S.queue.length)), ids, T.addedN(ids.length));
}
/** Several songs right after the playing one, in their order (an album's Play next). */
function playNextAll(ids) {
  if (!ids.length) return;
  if (ids.length === 1) return playNext(ids[0]);
  if (!current()) return playQueue(ids, 0, null);
  insertAll(S.qi + 1, ids, T.queuedN(ids.length));
}
/** Puts songs you added in at `at`, with a toast whose Undo takes back those not played yet
    (December 2026: an album added by a slip should be one click to take back). */
function insertAll(at, ids, line) {
  for (const id of ids) { noteQueue(id); join(id); }
  const toks = ids.map((id, k) => qInsert(at + k, id));
  for (const tok of toks) PLAN.mine.add(tok);
  if (S.autoFrom !== Infinity) S.autoFrom += ids.length;
  updateNow();
  moodSoon();
  toast(line, { label: T.undo, run: () => {
    for (const tok of toks.slice().reverse()) {
      const i = entries().indexOf(tok);
      if (i > S.qi) unqueue(S.queue[i], i);
    }
  } });
}
/* What a right click on an album, a release or a playlist does, with what it is on top
   (December 2026: somebody could not tell an album from a song in the menu). An album that is
   one song in several versions ("FUNK DO LICAO", its Slowed, Super Slowed...) queues only
   its original with Play next and Add to queue; all versions are one more row. */
function listItems({ kind, ids, titles = [], play }) {
  const n = ids.length;
  const one = n > 1 && titles.length === n && titles.every((t) => songKey(t) === songKey(titles[0]));
  const main = one ? Math.max(0, titles.findIndex((t) => !versionOf(t.title))) : -1;
  const pick = one ? [ids[main]] : ids;
  return [
    { head: one ? `${T.kindSong} · ${T.versionsN(n)}` : n ? `${kind} · ${T.songsN(n)}` : kind },
    { label: T.play, icon: 'play', run: play },
    ...(n ? [{ label: T.playNext, icon: 'play-next', run: () => playNextAll(pick) },
      { label: T.addQueue, icon: 'add-to-queue', run: () => queueAll(pick) }] : []),
    ...(one ? [{ label: T.allVersions(n), icon: 'add-to-queue', run: () => queueAll(ids) }] : []),
  ];
}

/** Where the music plays from, at the top of the side panel: its cover and
    name, a link back to that playlist, album, mix or artist. */
/** Where this song plays from: its name, page and cover (and in a playlist, its row).
    Null when it is not from the queue's list (Play next, a song tapped elsewhere). */
function ctxTarget(t) {
  if (!fromCtx()) return S.qi >= S.autoFrom ? { name: T.autoplay, href: null, cov: iconCover('radio', 'hd') } : null;
  const name = S.ctx.name || T.nowPlaying;
  const [kind, ...rest] = (S.ctx.key || '').split(':');
  const arg = rest.join(':');
  let href = null, cov = null, spot = null;
  if (kind === 'playlist') { const pl = S.playlists.find((p) => p.id === arg); if (pl) { href = '#/playlist/' + pl.id; cov = listCover(pl, 'hd'); spot = spotIn(resolve(pl), t.id); } }
  else if (kind === 'album') { const a = albums().find((x) => x.key === arg); href = '#/album/' + encodeURIComponent(arg); cov = cover(a?.tracks[0] || t, 'hd', a?.name); }
  else if (kind === 'mix') { const m = S.sound.mixes.find((x) => x.id === arg); if (m) { href = '#/mix/' + m.id; cov = mixCover(m, 'hd'); } }
  else if (kind === 'artist' || kind === 'artist-top') { href = '#/artist/' + encodeURIComponent(arg); cov = cover(S.tracks.find((x) => x.artist === arg) || t, 'hd round', arg); }
  else if (kind === 'liked') { href = '#/liked'; cov = iconCover('gem-filled', 'hd', 'liked'); }
  else if (kind === 'all') { href = '#/songs'; cov = iconCover('songs', 'hd'); }
  else if (kind === 'archived') { href = '#/archived'; cov = iconCover('archive', 'hd'); }
  else if (kind === 'sound' || kind === 'web') { href = '#/search/' + encodeURIComponent(arg); }
  else if (kind === 'search') { href = '#/search'; }
  else if (kind === 'recent' || kind === 'played') { href = '#/'; }
  return { name, href, cov, spot };
}
/** The playing song's row in a playlist: the same place the queue plays when the song is there twice. */
function spotIn(rows, id) {
  const places = rows.flatMap((r, i) => (r.track?.id === id ? [i] : []));
  if (!places.length) return null;
  const k = S.shuffle ? 0 : S.queue.slice(0, S.qi).filter((x) => x === id).length;
  return places[Math.min(k, places.length - 1)];
}
const spotAttr = (from) => (from?.spot != null ? ` data-spot="${from.spot}"` : '');
function ctxHead(t) {
  const from = ctxTarget(t) || { name: T.nowPlaying };
  const { name, href, cov } = from;
  const inner = `${cov || ''}<h2>${esc(name)}</h2>`;
  return href ? `<a class="ctx" href="${href}" title="${esc(name)}"${spotAttr(from)}>${inner}</a>` : `<div class="ctx">${inner}</div>`;
}
/* A playlist's "Playing from" opens it at the playing song: the page draws every
   row at once, the row glides to the middle and lights once, then fades. */
const SPOT = { route: null, idx: -1 };
function goSpot(link, e) {
  SPOT.route = link.getAttribute('href');
  SPOT.idx = Number(link.dataset.spot);
  // Already on that page: no new address, so no render; go there now.
  if (location.hash === SPOT.route) { e.preventDefault(); showSpot(); }
}
function showSpot() {
  if (!SPOT.route || SPOT.route !== (location.hash || '#/')) return;
  const idx = SPOT.idx;
  SPOT.route = null;
  requestAnimationFrame(() => {
    const row = $(`#view .tracks .tr[data-idx="${idx}"]`);
    if (!row) return;
    row.scrollIntoView({ block: 'center', behavior: still.matches ? 'auto' : 'smooth' });
    row.classList.remove('spot');
    void row.offsetWidth; // a second press lights it again
    row.classList.add('spot');
    row.addEventListener('animationend', (ev) => { if (ev.animationName === 'spot') row.classList.remove('spot'); });
  });
}

/** A hero name shrinks until its longest word fits, so it never breaks inside a
    word ("Roadste / r"). Runs after every render and resize, before paint. */
function fitHero() {
  if (isBase()) {
    $$('#view .hero h1').forEach(fitName);
    // An artist's picture is drawn behind the page, as high as its header (base.css .view-frame).
    const wide = $('#view .hero.wide');
    if (wide) for (const [k, val] of [['--hero-picture', `url(${JSON.stringify(wide.dataset.picture)})`], ['--hero-h', `${wide.offsetHeight + 40}px`]]) $('#viewFrame').style.setProperty(k, val);
    return;
  }
  for (const h of $$('#view .hero h1')) {
    // No room beside the cover for the longest word: the cover goes on top.
    const hero = h.closest('.hero');
    hero.classList.toggle('stack', false);
    if (!fitLine(h, 24, false)) { hero.classList.toggle('stack', true); fitLine(h, 20); }
  }
}
/** Base's big name: as large as leaves it two lines at most (base.css --fit). */
function fitName(h) {
  for (const k of [1, .8, .64, .5, .4, .32]) {
    h.style.setProperty('--fit', k);
    if (h.scrollWidth <= h.clientWidth + 1 && h.offsetHeight < 2.5 * parseFloat(getComputedStyle(h).lineHeight)) return;
  }
}
/** Shrinks a name until every word fits; true when it does. Breaking inside a word is the last resort. */
function fitLine(h, min, mayBreak = true) {
  h.style.fontSize = '';
  h.style.overflowWrap = '';
  if (!h.clientWidth) return true;
  // Text width follows the font size, so one proportional step usually lands;
  // at most three layouts, where shrinking 3 px at a time took up to a dozen.
  let size = parseFloat(getComputedStyle(h).fontSize);
  for (let k = 0; k < 3 && size > min && h.scrollWidth > h.clientWidth + 1; k++) {
    size = Math.max(min, Math.floor(size * h.clientWidth / h.scrollWidth) - (k ? 1 : 0));
    h.style.fontSize = size + 'px';
  }
  const fits = h.scrollWidth <= h.clientWidth + 1;
  if (!fits && mayBreak) h.style.overflowWrap = 'anywhere';
  return fits;
}

/* The page light (pageglow.js, the phone's PageGlow.kt): the header's art blurred
   into light, in one mood, in an ellipse round the header's cover that falls into
   the panel and scrolls with the page (app.css .view.panel::before). The picture is
   made once per page and look (96 px, a few ms) and kept for the session; only the
   numbers that place it change as the page does. */
const LIGHTS = new Map();
const LIGHT_STOPS = PG.maskStops();
let lightNoise = null;
/** A 64 px tile of white and black at up to two steps of 255: no bands in the light's long fall. */
function noiseTile() {
  if (lightNoise) return lightNoise;
  const n = 64, c = document.createElement('canvas');
  c.width = c.height = n;
  const g = c.getContext('2d'), d = g.createImageData(n, n);
  let x = 0x2545f491;
  for (let i = 0; i < n * n; i++) {
    x ^= x << 13; x ^= x >>> 17; x ^= x << 5;
    const v = (x >>> 8) & 255;
    d.data.fill(v >= 128 ? 255 : 0, i * 4, i * 4 + 3);
    d.data[i * 4 + 3] = v % 3;
  }
  g.putImageData(d, 0, 0);
  return (lightNoise = `url("${c.toDataURL()}")`);
}
const rgbOf = (css) => (css.match(/[\d.]+/g) || [0, 0, 0]).slice(0, 3).map((n) => +n / 255);
/** The theme's look for the light: Deep's darker, richer light where the player is Deep (unchosen, OLED), as on the phone. */
function lightLook() {
  const th = document.documentElement.dataset.theme || 'oled', dark = th !== 'light';
  const chosen = store.chosen('np-light');
  const deep = dark && (chosen === 'deep' || (chosen == null && th === 'oled'));
  const probe = document.createElement('i');
  probe.style.cssText = 'position:absolute;visibility:hidden;color:var(--text);background-color:var(--muted)';
  document.body.append(probe);
  const cs = getComputedStyle(probe);
  const lk = PG.look({ dark, deep, text: rgbOf(cs.color), muted: rgbOf(cs.backgroundColor) });
  probe.remove();
  return lk;
}
/** A cover's pixels, SHEET a side (null if it cannot be read). */
function coverPixels(src) {
  return new Promise((done) => {
    const im = new Image();
    if (!/^(blob|data):/.test(src)) im.crossOrigin = 'anonymous';
    im.onload = () => {
      try {
        const n = PG.SHEET, c = document.createElement('canvas');
        c.width = c.height = n;
        const g = c.getContext('2d', { willReadFrequently: true });
        g.drawImage(im, 0, 0, n, n);
        done(g.getImageData(0, 0, n, n).data);
      } catch { done(null); }
    };
    im.onerror = () => done(null);
    im.src = src;
  });
}
async function makeLight(urls, lk) {
  const covers = (await Promise.all(urls.slice(0, urls.length >= 4 ? 4 : 1).map(coverPixels))).filter(Boolean);
  // The mosaic's four, or one: three would fill the wrong corners.
  const made = PG.make(covers.length === 4 || covers.length === 1 ? covers : covers.slice(0, 1), lk);
  if (!made) return null;
  const c = document.createElement('canvas');
  c.width = c.height = PG.SIZE;
  c.getContext('2d').putImageData(new ImageData(made.pixels, PG.SIZE, PG.SIZE), 0, 0);
  const blob = await new Promise((r) => c.toBlob(r, 'image/png'));
  return blob ? { url: URL.createObjectURL(blob), strength: made.strength * (lk.dark ? 1 : PG.LIGHT_K) } : null;
}
/** Places the light (its numbers live on the page's frame, where Base draws it) on the header's cover: the halo centred on it, the band from the page's top down past the header into the first songs. */
function placeLight() {
  const v = $('#view'), cov = v.querySelector('.hero .cover');
  if (!cov || !v.classList.contains('lit')) return;
  const vr = v.getBoundingClientRect(), cr = cov.getBoundingClientRect();
  if (!cr.width) return;
  const songs = v.querySelector('.tracks');
  const top = vr.top - v.scrollTop;
  const cx = cr.left + cr.width / 2 - vr.left, cy = cr.top + cr.height / 2 - top;
  const end = (songs ? songs.getBoundingClientRect().top : cr.bottom) - top + PG.TAIL;
  const set = (k, val) => v.parentElement.style.setProperty(k, val);
  set('--pl-cx', `${cx}px`); set('--pl-cy', `${cy}px`); set('--pl-r', `${PG.HALO * cr.width}px`);
  set('--pl-h', `${end}px`); set('--pl-bx', `${Math.max(PG.BAND_X * v.clientWidth, 1.6 * cr.width)}px`);
  set('--pl-band', String(PG.BAND)); set('--pl-stops', LIGHT_STOPS);
}
/* The old page's light does not stop at the page's edge (as on the phone, December 2026):
   a copy of it stays where it stood on screen and fades while the new one rises, so two
   lit pages crossfade from one colour into the other. */
const GLOW_VARS = ['--pl-url', '--pl-k', '--pl-noise', '--pl-cx', '--pl-cy', '--pl-r', '--pl-h', '--pl-bx', '--pl-band', '--pl-stops'];
function glowGhost(v) {
  if (!v.classList.contains('lit') || !v.classList.contains('glowing') || still.matches) return;
  const g = document.createElement('div');
  g.className = 'pl-ghost';
  g.setAttribute('aria-hidden', 'true');
  for (const k of GLOW_VARS) g.style.setProperty(k, v.parentElement.style.getPropertyValue(k));
  g.style.top = `${v.scrollTop - GLOW_WAS}px`;
  v.append(g);
  g.addEventListener('animationend', () => g.remove(), { once: true });
}
/* The side panel cover's light is the page light's (pageglow.js, the phone's PageGlow.kt): the cover
   blurred until only its light is left, toned for the theme so the words on it keep their contrast and
   drawn toward one mood, as a halo round the cover falling on the phone's curve (December 2026: the
   plain blur looked nothing like the phone). Off with Settings, Cover light, Player off. */
const SIDE_LIGHT = { key: '', made: null };
/* On OLED the panels are the canvas itself, so the light is not cut at the side panel's edge: it lives on a
   layer behind every panel (#sideLight, the panels turn see through on OLED) and fades into the black
   (December 2026). Dark and light keep it inside the side panel, whose fill ends it. */
const oled = () => (document.documentElement.dataset.theme || 'oled') === 'oled';
function sideLightLayer() {
  let l = document.getElementById('sideLight');
  if (!l) { l = document.createElement('div'); l.id = 'sideLight'; l.setAttribute('aria-hidden', 'true'); document.body.prepend(l); }
  return l;
}
function paintSideGlow() {
  const sc = $('#side .side-scroll'), t = current();
  const cov = sc?.querySelector(':scope > .side-cover');
  const url = !cov || !t || !sideOpen() || S.panel !== 'np' || playerLight() === 'off' ? '' : pictureUrl(t, 480);
  const lk = url ? lightLook() : null;
  const key = url ? `${url}|${PG.lookKey(lk)}|${oled() ? 'o' : 'p'}` : '';
  const layer = sideLightLayer(), on = oled() ? layer : sc, off = on === layer ? sc : layer;
  off?.classList.remove('lit', 'glowing');
  const show = (made, at) => {
    if (!on) return;
    on.classList.toggle('lit', !!made);
    if (!made) return on.classList.remove('glowing');
    on.style.setProperty('--pl-url', `url("${made.url}")`);
    on.style.setProperty('--pl-k', made.strength.toFixed(3));
    on.style.setProperty('--pl-noise', noiseTile());
    placeSideLight();
    // Drawn again with the same light (the panel is redrawn often, which clears these): it stays as it was.
    if (at === 'now') on.classList.add('glowing');
    else requestAnimationFrame(() => { if (SIDE_LIGHT.key === key) on.classList.add('glowing'); });
  };
  if (key === SIDE_LIGHT.key) return show(SIDE_LIGHT.made, 'now');
  Object.assign(SIDE_LIGHT, { key, made: null });
  on?.classList.remove('glowing');
  if (!key) return show(null);
  const done = (made) => { if (SIDE_LIGHT.key !== key) return; SIDE_LIGHT.made = made; show(made); };
  if (LIGHTS.has(key)) return done(LIGHTS.get(key));
  makeLight([url], lk).then((made) => { LIGHTS.set(key, made); done(made); }).catch((err) => console.warn('side light', err));
}
/** As placeLight: the halo centred on the cover, the band from the top down past the song's name. */
function placeSideLight() {
  const sc = $('#side .side-scroll'), cov = sc?.querySelector(':scope > .side-cover > .cover:not(.swap-old)');
  const layer = document.getElementById('sideLight');
  const el = layer?.classList.contains('lit') ? layer : sc?.classList.contains('lit') ? sc : null;
  if (!el || !cov) return;
  const cr = cov.getBoundingClientRect();
  if (!cr.width) return;
  // The layer is the window (fixed); in the panel, the scrolling content.
  const box = el === layer ? { left: 0, top: 0 } : (() => { const r = sc.getBoundingClientRect(); return { left: r.left, top: r.top - sc.scrollTop }; })();
  // Unscaled: a paused cover sits back at .91, the light stays where it is.
  const w = cov.offsetWidth;
  const cx = cr.left + cr.width / 2 - box.left, cy = cr.top + cr.height / 2 - box.top;
  const meta = sc.querySelector(':scope > .side-meta');
  const under = (meta ? meta.getBoundingClientRect().bottom : cr.bottom) - box.top;
  const end = under + PG.TAIL;
  const set = (k, val) => el.style.setProperty(k, val);
  set('--pl-cx', `${cx}px`); set('--pl-cy', `${cy}px`); set('--pl-r', `${PG.HALO * w}px`);
  sideLightShape(set, cx, cy, w, (cr.bottom - box.top + under) / 2);
  set('--pl-h', `${end}px`); set('--pl-bx', `${Math.max(PG.BAND_X * sc.clientWidth, 1.6 * w)}px`);
  set('--pl-band', String(PG.BAND)); set('--pl-stops', LIGHT_STOPS);
}
/* The side light's shape (December 2026): the page's round halo read as "too circular",
   with too little light under the cover, and an oval left the cover's top corners dark. So it
   is the light of a square, like a soft shadow of the cover: the page's fall (PG.fall) across
   and the same fall up and down, multiplied, which lights the corners as evenly as the sides.
   Down it stays full to the middle of the title, then falls over .8 cover widths, so the
   words sit in the light. `cx, cy`: the cover's middle; `down`: where the fall below starts. */
function sideLightShape(set, cx, cy, w, down) {
  const r = PG.HALO * w, rb = .8 * w, plat = Math.max(0, down - cy), h = r + plat + rb, n = 16;
  const stop = (a, p) => `rgb(0 0 0 / ${a.toFixed(4)}) ${p.toFixed(2)}%`;
  const across = [], along = [];
  for (let i = -n; i <= n; i++) across.push(stop(PG.fall(Math.abs(i) / n), (i + n) / (2 * n) * 100));
  for (let i = 0; i <= n; i++) along.push(stop(PG.fall(1 - i / n), r * i / n / h * 100));
  for (let i = 0; i <= n; i++) along.push(stop(PG.fall(i / n), (r + plat + rb * i / n) / h * 100));
  set('--pl-sl', `${cx - r}px`); set('--pl-st', `${cy - r}px`); set('--pl-sw', `${2 * r}px`); set('--pl-sh', `${h}px`);
  set('--pl-sx', `linear-gradient(to right, ${across.join(', ')})`);
  set('--pl-sy', `linear-gradient(to bottom, ${along.join(', ')})`);
}
// On OLED the layer stands still while the panel scrolls: it follows the cover.
document.addEventListener('scroll', (e) => { if (e.target.matches?.('#side .side-scroll') && oled()) requestAnimationFrame(placeSideLight); }, true);
new ResizeObserver(() => requestAnimationFrame(placeSideLight)).observe($('#side'));
function paintGlow() {
  const v = $('#view');
  // Settings, Cover light, Pages off: no light is made at all.
  const urls = pageLight() === 'off' ? [] : [...v.querySelectorAll('.hero .cover img')].map((i) => i.getAttribute('src')).filter(Boolean);
  const lk = urls.length ? lightLook() : null;
  const key = urls.length ? `${urls.join(' ')}|${PG.lookKey(lk)}` : '';
  if (key === (v.dataset.glow || '')) { if (key) requestAnimationFrame(placeLight); return; }
  v.dataset.glow = key;
  // A new page's light rises from nothing; the old one never fades into the new.
  // The reset is drawn for one frame before the light comes up.
  const light = (made) => {
    glowGhost(v);
    v.classList.add('glow-reset');
    v.classList.remove('glowing');
    v.classList.toggle('lit', !!made);
    if (made) {
      v.parentElement.style.setProperty('--pl-url', `url("${made.url}")`);
      v.parentElement.style.setProperty('--pl-k', made.strength.toFixed(3));
      v.parentElement.style.setProperty('--pl-noise', noiseTile());
    }
    const was = v.dataset.glow;
    requestAnimationFrame(() => {
      placeLight();
      requestAnimationFrame(() => {
        if (v.dataset.glow !== was) return;
        v.classList.remove('glow-reset');
        if (made) v.classList.add('glowing');
      });
    });
  };
  if (!key) return light(null);
  if (LIGHTS.has(key)) return light(LIGHTS.get(key));
  light(null);
  makeLight(urls, lk).then((made) => {
    LIGHTS.set(key, made);
    while (LIGHTS.size > 120) { const [k, old] = LIGHTS.entries().next().value; if (old) URL.revokeObjectURL(old.url); LIGHTS.delete(k); }
    if (v.dataset.glow === key && made) light(made);
  }).catch((err) => console.warn('page light', err));
}
// The light follows the page as it changes size (the window, the panels, a header that stacks).
new ResizeObserver(() => requestAnimationFrame(placeLight)).observe($('#view'));

/* Artist faces for shelves, kept on the device once found. */
const FACES = new Map(Object.entries(store.get('faces', {})));
const splitArtists = (s) => (s || '').split(/\s*(?:,|&|\sx\s|\sfeat\.?\s|\sft\.?\s|\swith\s)\s*/i).map((x) => x.trim()).filter(Boolean);
const ARTIST_JOIN = /(\s*(?:,|&|\sx\s|\sfeat\.?\s|\sft\.?\s|\swith\s)\s*)/i;
/** The page a song comes from: its album, or for a song without one its
    single or EP from the catalogue (found by title and artist). */
function albumHref(t) {
  if (t.web && t.albumId) return '#/release/' + encodeURIComponent(t.albumId);
  return '#/album/' + encodeURIComponent(`${t.album || t.title}|${t.artist || ''}`);
}
/** "A, B feat. C" with each artist a link to their page. */
function artistLinks(s) {
  if (!s || s === T.unknownArtist) return esc(s || T.unknownArtist);
  return s.split(ARTIST_JOIN).map((part, i) => (i % 2 ? esc(part) : part.trim() ? `<a class="art" href="#/artist/${encodeURIComponent(part.trim())}">${esc(part)}</a>` : '')).join('');
}
function faces(names) {
  const missing = names.filter((n) => !FACES.has(n));
  if (missing.length && home.connected) {
    const ask = missing.slice(0, 16);
    const got = catalog('faces:' + ask.join('|'), '/api/web/faces?names=' + encodeURIComponent(ask.join('|')));
    if (Array.isArray(got)) {
      ask.forEach((n, i) => FACES.set(n, got[i] ? { id: got[i].id, image: got[i].image } : null));
      store.set('faces', Object.fromEntries([...FACES].slice(-600)));
    }
  }
  return FACES;
}
/** The artists a playlist is made of, most songs first, as faces that open their pages. */
function artistShelf(rows) {
  const count = new Map();
  for (const r of rows) for (const n of splitArtists(r.track?.artist || r.item?.artist)) if (n !== T.unknownArtist) count.set(n, (count.get(n) || 0) + 1);
  const names = [...count].sort((a, b) => b[1] - a[1]).slice(0, 12).map(([n]) => n);
  if (names.length < 2) return '';
  const f = faces(names);
  return `<h2 class="sec">${esc(T.artistsHere)}</h2><div class="shelf faces">${names.map((n) => {
    const face = f.get(n);
    if (face?.id) CAT.artistIds.set(n, face.id);
    // Not asked yet: a round skeleton, not a letter that would swap for a face.
    const cov = face?.image ? imgCover(face.image, 'md round') : !f.has(n) && home.connected ? '<span class="cover md round sk"></span>' : `<span class="cover md round">${letter(n)}</span>`;
    return tile({ href: '#/artist/' + encodeURIComponent(n), round: true, cov, t: n, a: T.songsInList(count.get(n)) });
  }).join('')}</div>`;
}

/** What a play button starts, so it can show pause while exactly that plays. */
// A song tile (one song, or one place in a shared list like Recently played)
// matches its song; a collection tile matches its collection.
const playKey = (play) => (play?.start != null || play?.ids?.length === 1 ? `data-one="${esc(play.ids[play.start || 0])}"` : play?.ctx?.key ? `data-key="${esc(play.ctx.key)}"` : '');
// Always a real true or false: classList.toggle(name, undefined) flips the class.
const playsThis = (el) => !!current() && ((!!el.dataset.key && playingFrom() === el.dataset.key) || (!!el.dataset.one && current().id === el.dataset.one));
// `listed`: its shelf holds the songs once (data-ids), so a page of thousands of songs does not carry the whole list in every tile.
function tile({ href, play, cov, t, a, round, preview, listed }) {
  const song = (preview || !href) && (play?.start != null || play?.ids?.length === 1) ? play.ids[play.start || 0] : null;
  // A song opens where it comes from, like a row's album link; its button plays. A preview too:
  // a song's tile is never one big play button (December 2026).
  const known = song && (S.byId.get(song) || PREVIEWS.get(song));
  if (!href && known) href = albumHref(known);
  const relId = !play && href?.startsWith('#/release/') ? decodeURIComponent(href.slice(10)) : '';
  const tag = href ? `a class="tile ${round ? 'round' : ''}" href="${href}"${song ? ` data-song="${esc(song)}"` : ''}${relId ? ` data-release="${esc(relId)}"` : ''}` : `button class="tile" data-play='${attr(play)}'`;
  // A release from a music source plays from its tile too: its songs are asked for on the press (December 2026).
  const rel = !play && href?.startsWith('#/release/') ? decodeURIComponent(href.slice(10)) : '';
  const fab = play && href ? `<span class="pb fab" data-play='${attr(listed ? { ...play, ids: undefined } : play)}' ${playKey(play)} role="button" aria-label="${esc(T.play)}">${PP}</span>`
    : rel ? `<span class="pb fab" data-release-play="${esc(rel)}"${relKey(rel) ? ` data-key="${esc(relKey(rel))}"` : ''} role="button" aria-label="${esc(T.play)}">${PP}</span>`
    : !href ? `<span class="pb fab" ${playKey(play)} aria-hidden="true">${PP}</span>` : '';
  const tagged = song && isNew(song) ? tag.replace('class="tile', `data-arrive="${esc(song)}" class="tile arrive`) : tag;
  // A song's artists each lead to their page, its title to where it comes from (the tile's own link).
  const words = `<span class="t">${esc(t)}</span><span class="a">${song && href ? tileArtists(a) : esc(a)}</span>`;
  return `<${tagged} data-key="${esc(song ? 'song:' + song : href || t)}"><span class="tile-cov">${cov}${song ? likeBtn(song, 'tlike', 'span') : ''}${fab}</span>${words}</${href ? 'a' : 'button'}>`;
}
/** artistLinks for inside a tile: the tile is a link already and links cannot nest, so each
    name is a span that goes to its artist (the click listener under [data-artist-link]; the kit's own
    buttons use data-go, so this one has a name of its own). */
function tileArtists(s) {
  if (!s || s === T.unknownArtist) return esc(s || T.unknownArtist);
  return s.split(ARTIST_JOIN).map((part, i) => (i % 2 ? esc(part) : part.trim() ? `<span class="art" role="link" data-artist-link="#/artist/${encodeURIComponent(part.trim())}">${esc(part)}</span>` : '')).join('');
}
document.addEventListener('click', (e) => {
  const go = e.target.closest?.('[data-artist-link]');
  if (!go) return;
  e.preventDefault();
  e.stopPropagation();
  location.hash = go.dataset.artistLink;
}, true);
/** A release's songs as a queue: kept ones as they are, the rest as previews (as its page plays them). */
async function releaseQueue(id) {
  const key = `release:${id}`;
  let cat = CAT.data.get(key);
  if (!cat?.tracks?.length && home.connected) {
    cat = await home.call(`/api/web/album?id=${encodeURIComponent(id)}`).then((r) => r.album ?? null, () => null);
    if (cat) { CAT.data.set(key, cat); CAT.at.set(key, Date.now()); keepCatalog(key, cat); }
  }
  if (!cat?.tracks?.length) return null;
  for (const x of cat.tracks) WEB.songs.set(x.id, x);
  return { ids: cat.tracks.map((x) => previewOf(x).id), ctx: { name: cat.title, key: relKey(id) } };
}
/** The queue key a release plays under (as its page's), once its songs are known: its tile's button then shows pause. */
function relKey(id) {
  const cat = CAT.data.get(`release:${id}`);
  if (!cat?.title) return '';
  const by = cat.artist || T.unknownArtist, a = albums().find((x) => x.key === `${cat.title}|${by}`);
  return 'album:' + (a?.key || `${cat.title}|${by}`);
}
async function playRelease(id, btn) {
  const key = relKey(id);
  if (key && playingFrom() === key && current()) return toggle();
  const q = await releaseQueue(id);
  if (!q) return failed(T.noResults);
  if (btn) btn.dataset.key = q.ctx.key;
  playQueue(q.ids, 0, q.ctx, true);
}
document.addEventListener('click', (e) => {
  const b = e.target.closest?.('[data-release-play]');
  if (!b) return;
  e.preventDefault();
  e.stopPropagation();
  playRelease(b.dataset.releasePlay, b);
}, true);
document.addEventListener('contextmenu', (e) => {
  const tileEl = e.target.closest?.('.tile[data-release]');
  if (!tileEl) return;
  e.preventDefault();
  const id = tileEl.dataset.release, cat = CAT.data.get(`release:${id}`);
  if (phone() && e.isTrusted) haptic('long');
  const known = cat?.tracks?.length ? cat.tracks : null;
  const later = (fn) => async () => { const q = await releaseQueue(id); if (q) fn(q.ids); else failed(T.noResults); };
  const items = known
    ? (() => { for (const x of known) WEB.songs.set(x.id, x); return listItems({ kind: T.kindAlbum, ids: known.map((x) => previewOf(x).id), titles: known, play: () => playRelease(id) }); })()
    : [{ head: T.kindAlbum }, { label: T.play, icon: 'play', run: () => playRelease(id) },
      { label: T.playNext, icon: 'play-next', run: later(playNextAll) }, { label: T.addQueue, icon: 'add-to-queue', run: later(queueAll) }];
  openMenu(e.clientX, e.clientY, [
    ...items,
    '-',
    ...(cat?.artist ? artistItems(cat.artist) : []),
    { label: T.goAlbum, icon: 'album', run: () => { location.hash = '#/release/' + encodeURIComponent(id); } },
  ]);
});
function quick({ href, play, cov, name, key }) {
  return `<a class="quick" href="${href}" ${key ? `data-key="${esc(key)}"` : ''}>${cov}<span class="t">${esc(name)}</span>${play ? `<span class="pb fab" data-play='${attr(play)}' ${playKey(play)} role="button" aria-label="${esc(T.play)}">${PP}</span>` : ''}</a>`;
}
const mixPlay = (m) => ({ ids: m.tracks.map((t) => t.id), ctx: { name: titleCase(m.name), key: 'mix:' + m.id } });

const albumTile = (a) => tile({ href: '#/album/' + encodeURIComponent(a.key), play: { ids: a.tracks.map((t) => t.id), ctx: { name: a.name, key: 'album:' + a.key } }, cov: cover(a.tracks[0], 'md', a.name), t: a.name, a: a.artist || T.unknownArtist });
const artistTile = ([name, ts]) => tile({ href: '#/artist/' + encodeURIComponent(name), round: true, play: { ids: ts.map((t) => t.id), ctx: { name, key: 'artist:' + name } }, cov: cover(ts[0], 'md round', name), t: name, a: T.kindArtist });
const listTile = (p) => tile({ href: '#/playlist/' + p.id, cov: listCover(p, 'md'), t: p.name, a: T.songsCount(p.items.length) });
/** What search looks through besides playlists, folded once a library: S.tracks is a new list whenever songs come, go or change. */
const LOOK = { of: null };
function lookIn() {
  if (LOOK.of !== S.tracks) Object.assign(LOOK, { of: S.tracks,
    songs: searchable(S.tracks, (t) => [t.title || '', t.artist, t.album]),
    artists: searchable(artists().filter(([name]) => name !== T.unknownArtist), ([name]) => [name]),
    albums: searchable(albums(), (a) => [a.name, a.artist]) });
  return LOOK;
}
const songsFound = (q) => lookThrough(lookIn().songs, q);
/** Search's one row of tiles over the songs: up to three artists, three albums, then playlists. Where fewer
    fit (`room`), the kind with the most gives way, on a tie artists, then albums: a playlist is never pushed out of sight by them. */
function tilesFound(q, room) {
  const kinds = [lookThrough(lookIn().artists, q).slice(0, 3), lookThrough(lookIn().albums, q).slice(0, 3),
    lookThrough(searchable(S.playlists, (p) => [p.name]), q).slice(0, room)];
  while (kinds.flat().length > Math.max(1, room)) kinds.reduce((a, b) => (b.length > a.length ? b : a)).pop();
  return [...kinds[0].map(artistTile), ...kinds[1].map(albumTile), ...kinds[2].map(listTile)];
}
/** How many tiles one row of a page this wide holds (app.css .shelf: 168 px and a gap of 4, the row 12 px narrower than its page). */
const tileRoom = (page) => Math.floor((page - 12 + 4) / (168 + 4));
/** The page got wider or narrower (the panel opened, the window's edge): search's row, and Home's rows filled to the end of the line, are drawn for their new room. */
const refitTiles = () => {
  if (phone()) return;
  const room = tileRoom($('#view').clientWidth);
  if ($('#view .search-tiles') ? room !== SEARCH.room : LINE_FILL.room && $('#view .shelf.one') && Math.min(24, Math.max(1, room)) !== LINE_FILL.room) render();
};
const mixTile = (m) => tile({ href: '#/mix/' + m.id, play: mixPlay(m), cov: mixCover(m, 'md'), t: titleCase(m.name), a: T.songsCount(m.tracks.length) });
/** One of Home's rows. In Base its name leads to all of it (`key`: its page, home/<key>), where it is the whole page. */
function homeShelf(title, tiles, row, key, under = '', ids = null) {
  if (!tiles.length) return '';
  const all = isBase() && key, open = all && row === 'shelf whole';
  return `${open ? `<h1 class="page">${esc(title)}</h1>` : all ? secHead(title, '#/home/' + key) : `<h2 class="sec">${esc(title)}</h2>`}${under}<div class="${row}" data-key="shelf:${esc(key)}"${ids ? ` data-ids="${ids.join(',')}"` : ''}>${tiles.join('')}</div>`;
}
/** A row of songs, each of which plays on through the row. */
function songShelf(title, songs, row, key, from) {
  const ids = songs.map((t) => t.id);
  return homeShelf(title, songs.map((t, start) => tile({ listed: true, play: { ids, start, ctx: { name: title, key: from } }, cov: cover(t, 'md'), t: t.title, a: t.artist || T.unknownArtist })), row, key, '', ids);
}
/** Playing updates only Recently played, not the recommendation rows beside it. */
function paintRecentShelf() {
  if (!['', '#/', '#/home', '#/home/recent'].includes(location.hash)) return;
  const box = $('#view [data-key="shelf:recent"]');
  if (!box) {
    if ($('#view .v-home') && (LAYOUT.options['home.sections'] || HOME).includes('recent')
      && S.history.some(id => S.byId.has(id) && !isArchived(id))) render();
    return;
  }
  const songs = S.history.map(id => S.byId.get(id)).filter(t => t && !isArchived(t.id)).slice(0, box.classList.contains('whole') ? Infinity : phone() ? 16 : 24);
  const ids = songs.map(t => t.id).join(',');
  if (box.dataset.ids === ids) return;
  const glide = shelfOut(box, $('#view'));
  const template = document.createElement('template');
  template.innerHTML = songShelf(T.recentPlayed, songs, box.className, 'recent', 'played');
  const fresh = template.content.querySelector('.shelf');
  box.dataset.ids = ids;
  patch(box, fresh.innerHTML);
  paintPictures('home');
  fitShelves();
  updatePlaying();
  glide?.();
}
/** Base: Home's chips, the kinds of music there are here, each a page of its own. */
function homeChips(at) {
  const all = [['', T.base.all, true], ['playlists', T.playlists, S.playlists.length], ['albums', T.albums, S.tracks.some((t) => t.album)], ['artists', T.artists, S.tracks.length], ['mixes', T.mixes, S.sound.mixes.length]];
  return `<nav class="chips home-chips" aria-label="${esc(T.home)}">${all.filter(([, , has]) => has).map(([k, label]) => `<a class="chip" href="#/${k ? 'home/' + k : ''}"${at === k ? ' aria-current="page"' : ''}>${esc(label)}</a>`).join('')}</nav>`;
}
const VIEWS = {
  home(section = '') {
    if (!S.tracks.length && !S.playlists.length) return emptyState();
    const miss = missingAll().length;
    if (!isBase()) section = '';
    const some = section ? Infinity : phone() ? 16 : 24; // a row's worth, or its whole page (Base)
    const recent = S.tracks.slice(0, section ? 500 : some); // the newest: the page of all songs has the rest
    const played = S.history.map((id) => S.byId.get(id)).filter((t) => t && !isArchived(t.id)).slice(0, some);
    const liked = likedTracks();
    const quicks = section ? [] : [
      quick({ href: '#/liked', key: 'liked', cov: iconCover('gem-filled', 'q', 'liked'), name: T.liked, play: liked.length ? { ids: liked.map((t) => t.id), ctx: { name: T.liked, key: 'liked' } } : null }),
      ...S.sound.mixes.slice(0, isBase() ? 0 : 3).map((m) => quick({ href: '#/mix/' + m.id, key: 'mix:' + m.id, cov: mixCover(m, 'q'), name: titleCase(m.name), play: mixPlay(m) })),
      ...(isBase() ? byPlayed(S.playlists.slice()) : S.playlists).slice(0, 7).map((p) => {
        const ids = resolve(p).filter((r) => r.track).map((r) => r.track.id);
        return quick({ href: '#/playlist/' + p.id, key: 'playlist:' + p.id, cov: listCover(p, 'q'), name: p.name, play: ids.length ? { ids, ctx: { name: p.name, key: 'playlist:' + p.id } } : null });
      }),
      quick({ href: '#/songs', key: 'all', cov: iconCover('songs', 'q'), name: T.all, play: { ids: S.tracks.map((t) => t.id), ctx: { name: T.all, key: 'all' } } }),
    ].slice(0, 8);
    // The computer's Home (December 2026): the live mark, the name and a search pill like Still's new
    // tab, then shelves of one row each (as many as fit, never a row holding one or two tiles), no quick pick
    // grid (it read as Spotify) and nothing that only says the obvious. The phone keeps its quick picks.
    const desk = !phone();
    const row = section ? 'shelf whole' : desk || isBase() ? 'shelf one' : 'shelf';
    // Which sections, in what order: the layout's (contracts/layouts.json, home.sections).
    const order = section ? [section] : LAYOUT.options['home.sections'] || HOME;
    const mixSection = S.sound.mixes.length
      ? homeShelf(T.mixes, S.sound.mixes.map(mixTile), row, 'mixes', desk || isBase() ? '' : `<p class="sub sec-sub">${esc(T.mixesSub)}</p>`)
      : A.running || getting() ? `<h2 class="sec">${esc(T.mixes)}</h2><div class="listen-card">${listenSpot()}<p class="sub">${esc(T.listenWhy)}</p></div>` : askListen() ? askCard() : '';
    const free = S.tracks.length ? `<button type="button" class="${isBase() ? 'chip' : desk ? 'st-search-action' : 'pill'} freeplay" data-cmd="freeplay">${icon('play')}Freeplay</button>` : '';
    const head = isBase() ? `<div class="home-top">${homeChips(section)}${free}</div>` : desk ? `<header class="home-head"><h1 class="home-brand st-search-brand">${brandMark()}Still Music</h1>
      <div class="home-search st-search" data-key="search-pill"><label for="homeSearch">${icon('search')}</label><input id="homeSearch" type="search" autocomplete="off" spellcheck="false" placeholder="${esc(T.searchMusic)}" aria-label="${esc(T.searchShort)}">${free}</div></header>` : free;
    const parts = {
      shortcuts: desk && !isBase() ? '' : `<div class="quicks">${quicks.join('')}</div>`,
      recent: songShelf(T.recentPlayed, played, row, 'recent', 'played'),
      ...recommendations(row, order.includes('releases')),
      mixes: mixSection,
      playlists: order.includes('playlists') ? homeShelf(T.playlists, sortedLists().map(listTile), row, 'playlists') : '',
      added: order.includes('added') ? songShelf(T.recent, recent, row, 'added', 'recent') : '',
      missing: miss && !desk && store.get('lib-missing', true) ? `<h2 class="sec">${esc(T.wanted)}</h2><p class="sub">${esc(T.missingSummary(miss))}</p><div class="btns"><a class="btn" href="#/wanted">${icon('missing')}${esc(T.seeWanted)}</a></div>` : '',
      // Only where a pack or the person asks for them: the library has both.
      albums: order.includes('albums') ? homeShelf(T.albums, albums().slice(0, some).map(albumTile), row, 'albums') : '',
      artists: order.includes('artists') ? homeShelf(T.artists, artists().slice(0, some).map(artistTile), row, 'artists') : '',
    };
    return `${head}
      ${desk && !section ? keepOffer('home') : ''}
      ${baseDesk() && !section ? parts.shortcuts : ''}
      ${inOrder(order, parts).join('\n      ')}
      ${!S.tracks.length ? `<div class="btns"><button class="btn primary" data-act="add">${icon('plus')}${esc(T.addMusic)}</button></div>` : ''}`;
  },
  songs() {
    const ids = S.tracks.map((t) => t.id);
    const ctx = { name: T.all, key: 'all' };
    // Keeping every song here: one line under the header, and in its menu (docs/song-places.md).
    const keepMore = !DESK?.mirrorGet || !home.connected ? []
      : !keepAll() ? (S.every.some(SP.streams) ? [{ label: KEEP.all, icon: 'download', run: () => setKeepAll(true) }] : [])
      : keepNow().left.length ? [keepPaused() ? { label: KEEP.resume, icon: 'play', run: () => pauseKeep(false) } : { label: KEEP.pause, icon: 'pause', run: () => pauseKeep(true) }] : [];
    return hero({ cov: iconCover('songs', 'lg'), title: T.all, sub: esc([T.songsCount(ids.length), total(S.tracks), bytes(S.tracks)].filter(Boolean).join(', ')), ids, ctx,
      more: [{ label: T.addMusic, icon: 'plus', run: () => act('add') }, ...keepMore] })
      + keepOffer('songs')
      + trackRows(asRows(S.tracks), { ctx });
  },
  archived() {
    const ts = archivedTracks();
    const ctx = { name: T.archived, key: 'archived' };
    return hero({ cov: iconCover('archive', 'lg'), title: T.archived, sub: esc(ts.length ? `${T.songsCount(ts.length)}, ${total(ts)}` : T.archivedEmpty), ids: ts.map((t) => t.id), ctx })
      + `<p class="sub archive-note">${esc(T.archivedNote)}</p>`
      + (ts.length ? trackRows(asRows(ts), { ctx }) : '');
  },
  liked() {
    const ts = likedTracks();
    const ctx = { name: T.liked, key: 'liked' };
    return hero({ cov: iconCover('gem-filled', 'lg', 'liked'), title: T.liked, sub: esc(ts.length ? `${T.songsCount(ts.length)}, ${total(ts)}` : T.likedEmpty), ids: ts.map((t) => t.id), ctx })
      + (ts.length ? trackRows(asRows(ts), { ctx }) : '');
  },
  albums() {
    return `<h1 class="page">${esc(T.albums)}</h1><div class="shelf">${albums().map(albumTile).join('') || `<p class="sub">${esc(T.noResults)}</p>`}</div>`;
  },
  album(key) {
    key = decodeURIComponent(key);
    // A song without an album stands as its own single until the catalogue knows better.
    const lone = S.tracks.filter((t) => !t.album && `${t.title}|${t.artist || ''}` === key);
    const a = albums().find((x) => x.key === key) || (lone.length ? { key, name: lone[0].title, artist: lone[0].artist, tracks: lone } : null);
    const [name, artist = ''] = a ? [a.name, a.artist || ''] : key.split('|');
    return albumView(a, catalog(`album:${key}`, `/api/web/album?title=${encodeURIComponent(name)}&artist=${encodeURIComponent(artist)}`));
  },
  // An album known only from the catalogue (an artist's page links here).
  release(id) {
    return albumView(null, catalog(`release:${id}`, `/api/web/album?id=${encodeURIComponent(id)}`));
  },
  artists() {
    return `<h1 class="page">${esc(T.artists)}</h1><div class="shelf">${artists().map(artistTile).join('')}</div>`;
  },
  artist(name) {
    name = decodeURIComponent(name);
    const ts = S.tracks.filter((t) => (t.artist || T.unknownArtist) === name || splitArtists(t.artist).includes(name));
    const ctx = { name, key: 'artist:' + name };
    const id = CAT.artistIds.get(name);
    const cat = name === T.unknownArtist ? null : artistCatalog(name);
    const top = cat?.top || [];
    const ids = ts.length ? ts.map((t) => t.id) : top.map((x) => previewOf(x).id);
    const cov = cat?.image ? imgCover(cat.image, 'lg round') : cover(ts[0], 'lg round', name);
    const sub = [cat?.audience, ts.length ? T.songsHere(ts.length) : ''].filter(Boolean).join(' · ');
    for (const x of cat?.similar || []) CAT.artistIds.set(x.name, x.id);
    if (!ts.length && cat === null) return `<p class="sub">${esc(T.noResults)}</p>`;
    const own = ts.length ? `<h2 class="sec ${top.length ? '' : 'first'}">${esc(T.inYourLibrary)}</h2><div class="cat-list">${trackRows(asRows(ts), { ctx })}</div>` : '';
    // Base: the popular songs, then what they released, then yours; without a catalogue your own albums stand in.
    const late = isBase() && top.length;
    return hero({ cov, title: cat?.name || name, sub: esc(sub), ids, ctx: ts.length ? ctx : { name, key: 'artist-top:' + name }, picture: cat?.image || '',
      more: ts[0]?.v ? [{ label: T.startRadio, icon: 'radio', run: () => startRadio(ts[0]) }] : [] })
      + (cat === undefined ? `<h2 class="sec first">${esc(T.popular)}</h2>${skRows(5, { head: true })}` : '')
      + (top.length ? `<h2 class="sec first">${esc(T.popular)}</h2>${catList(top, { name, key: 'artist-top:' + name })}` : '')
      + (late ? '' : own)
      + (cat === undefined ? skHead(T.albums) + skShelf(8) + skHead(T.fansLike) + skShelf(8, { round: true }) : '')
      + releaseShelf(T.albums, cat?.albums) + releaseShelf(T.singles, cat?.singles)
      + (isBase() && !cat ? homeShelf(T.albums, albums().filter((a) => splitArtists(a.artist).includes(name)).map(albumTile), 'shelf') : '')
      + (late ? own : '')
      + (cat?.similar?.length ? `<h2 class="sec">${esc(T.fansLike)}</h2><div class="shelf">${cat.similar.map((x) => tile({ href: '#/artist/' + encodeURIComponent(x.name), round: true, cov: imgCover(x.image, 'md round'), t: x.name, a: T.kindArtist })).join('')}</div>` : '')
      + (cat?.about ? `<h2 class="sec">${esc(T.about)}</h2><p class="about">${esc(cat.about)}</p>` : '');
  },
  playlist(id) {
    const pl = S.playlists.find((p) => p.id === id);
    if (!pl) return `<p class="sub">${esc(T.noResults)}</p>`;
    const rows = resolve(pl);
    if (rows.some((r) => !r.track)) queueMicrotask(() => lookAheadWanted(rows.filter((r) => !r.track).map((r) => r.item)));
    const have = rows.filter((r) => r.track).map((r) => r.track);
    const ctx = { name: pl.name, key: 'playlist:' + pl.id };
    return hero({ cov: listCover(pl, 'lg'), title: { name: pl.name, id: pl.id }, sub: (isBase() && pl.source ? `<b>${esc(pl.source)}</b> · ` : '') + esc(`${importing(pl.id) ? T.linkGetting(have.length, rows.length) : have.length === rows.length ? T.songsCount(rows.length) : T.ofHave(have.length, rows.length)}${have.length ? `, ${total(have)}` : ''}`), ids: have.map((t) => t.id), ctx,
      get: getAllItem(importing(pl.id) ? [] : rows.filter((r) => !r.track).map((r) => r.item)),
      more: [...keepItems(have, 'playlist:' + pl.id, pl.name), { label: T.deletePlaylist, icon: 'trash', danger: true, run: () => deletePlaylist(pl.id) }] })
      + `<div class="cat-list">${trackRows(rows, { ctx, getting: importing(pl.id), arrange: importing(pl.id) ? null : pl.id })}</div>`
      + artistShelf(rows);
  },
  mix(id) {
    const m = S.sound.mixes.find((x) => x.id === id);
    if (!m) return S.sound.mixes.length || !(A.running || getting()) ? `<p class="sub">${esc(T.noResults)}</p>` : `<div class="listen-card" style="margin-top:24px">${listenSpot()}<p class="sub">${esc(T.listenWhy)}</p></div>`;
    const { ids, ctx } = mixPlay(m);
    const mood = VIBES.includes(m.name) ? T.mixSub(m.name, m.also) + ' · ' : '';
    return hero({ cov: mixCover(m, 'lg'), title: titleCase(m.name), sub: esc(`${mood}${T.songsCount(ids.length)}, ${total(m.tracks)}`), ids, ctx })
      + trackRows(asRows(m.tracks), { ctx });
  },
  bring: () => BRING.view(),
  wanted() {
    const miss = missingAll();
    queueMicrotask(() => lookAheadWanted(miss.map((m) => m.item)));
    const head = `<header class="hero">${iconCover('missing', 'lg')}<div class="meta"><h1>${esc(T.wanted)}</h1><p class="sub">${esc(miss.length ? T.wantedText : S.playlists.length ? T.wantedEmpty : T.emptyText)}</p>
      <div class="actions">${getAllBtn(miss.map((m) => m.item))}<button class="btn" data-act="add">${icon('plus')}${esc(T.addMusic)}</button></div></div></header>`;
    if (!miss.length) return head + (S.playlists.length ? '' : `<div class="btns"><button class="btn" data-act="import">${icon('import')}${esc(T.importLists)}</button></div>`);
    return head + trackRows(miss.map((m) => ({ item: m.item })), {});
  },
  library() {
    return `<div class="lib phone-lib">${renderLib(location.hash, true).join('')}</div>
      <div class="btns"><button class="btn" data-act="add">${icon('plus')}${esc(T.addMusic)}</button><button class="btn" data-act="import">${icon('import')}${esc(T.importLists)}</button></div>`;
  },
  settings(sub) { return `<div class="set-host" data-mount data-key="set-${esc(sub)}"></div>`; },
  search(q = '') {
    const raw = decodeURIComponent(q);
    q = raw.trim();
    if (isBase()) return baseSearch(q);
    // On the computer the page is headed by Home's search pill, moved up to the top (render glides it there).
    const wide = !phone();
    const head = wide ? `<div class="search-top"><label class="home-search st-search" data-key="search-pill">${icon('search')}<input id="searchPage" type="search" autocomplete="off" spellcheck="false" placeholder="${esc(T.searchMusic)}" aria-label="${esc(T.searchShort)}" value="${esc(raw)}"></label></div>` : '';
    if (!q) {
      // No sound tags to browse (December 2026: no tags anywhere): what you looked for last, as on the phone.
      if (wide) return head + recentFinds();
      return `<h1 class="page">${esc(T.searchShort)}</h1>${recentFinds()}
        ${S.sound.mixes.length ? `<h2 class="sec">${esc(T.mixes)}</h2><div class="shelf">${S.sound.mixes.map(mixTile).join('')}</div>` : ''}`;
    }
    const ts = songsFound(q);
    const sound = listensHere() && S.tracks.some((t) => t.v) && q.length >= 3;
    queueVibeSearch(q);
    if (linkOf(q)) return head + linkHits(q);
    queueWebSearch(q);
    // One row, as many as fit (app.css .shelf); always there, so songs found or not keep their covers on the page.
    SEARCH.room = wide ? tileRoom($('#view').clientWidth) : 4;
    const tiles = tilesFound(q, SEARCH.room);
    return `${head}<div class="${wide ? 'shelf one' : 'shelf'} search-tiles" role="group" aria-label="${esc(`${T.artists}, ${T.albums}, ${T.playlists}`)}">${tiles.join('')}</div>
      ${ts.length ? `<h2 class="sec ${tiles.length ? '' : 'first'}">${esc(T.songs)}</h2>${trackRows(asRows(ts.slice(0, 50)), { ctx: { name: T.searchShort, key: 'search' } })}` : ''}
      ${sound ? `<div id="vibeHits" data-query="${esc(q)}">${vibeHits(q)}</div>` : ''}
      <div id="webHits" class="${ts.length || tiles.length ? '' : 'first'}" data-query="${esc(q)}">${webHits(q)}</div>
      <p class="sub search-empty">${esc(T.nothingFor(q))}</p>`;
  },
};

/* ------------------------------------------------------------ search in Base
   The field is the top bar's. Empty, the page shows what you opened from search last and the library to browse;
   with words in it, the one thing they most likely mean beside its songs, then a row of each kind; a chip keeps to one. */

/** The library's kinds, as tiles to browse: its name, how much is in it, and a picture of it. */
function browseTiles() {
  // Each with a cover of its own, as long as there are enough of them.
  const seen = new Set();
  const pic = (ts) => { const t = ts.find((t) => t && coverUrl(t) && !seen.has(coverUrl(t))) || ts[0]; seen.add(coverUrl(t)); return cover(t, 'md'); };
  const all = [
    S.playlists.length && ['#/home/playlists', T.playlists, listCover(sortedLists()[0], 'md')],
    ['#/home/albums', T.albums, pic(S.tracks.filter((t) => t.album))],
    ['#/home/artists', T.artists, pic(S.tracks)],
    ['#/liked', T.liked, iconCover('gem-filled', 'md', 'liked')],
    ['#/songs', T.all, iconCover('songs', 'md')],
    ['#/home/added', T.recent, pic(S.tracks)],
    // The moods heard in the songs are the mixes; genres and years are not known here.
    ...S.sound.mixes.map((m) => ['#/mix/' + m.id, titleCase(m.name), pic(m.tracks)]),
  ].filter(Boolean);
  return `<h2 class="sec">${esc(T.base.browse)}</h2><div class="browse">${all.map(([href, name, pic]) => `<a class="browse-tile" href="${href}"><b>${esc(name)}</b>${pic}</a>`).join('')}</div>`;
}
/** The top result as a large card: it opens its page, its button plays; a song's plays the song. */
function topCard({ kind, x }) {
  const as = {
    artist: () => ({ href: '#/artist/' + encodeURIComponent(x[0]), cov: cover(x[1][0], 'md round', x[0]), name: x[0], sub: esc(T.kindArtist), play: { ids: x[1].map((t) => t.id), ctx: { name: x[0], key: 'artist:' + x[0] } } }),
    album: () => ({ href: '#/album/' + encodeURIComponent(x.key), cov: cover(x.tracks[0], 'md', x.name), name: x.name, sub: `${esc(T.kindAlbum)} · ${tileArtists(x.artist)}`, play: { ids: x.tracks.map((t) => t.id), ctx: { name: x.name, key: 'album:' + x.key } } }),
    playlist: () => { const ids = resolve(x).filter((r) => r.track).map((r) => r.track.id); return { href: '#/playlist/' + x.id, cov: listCover(x, 'md'), name: x.name, sub: esc(`${T.kindPlaylist} · ${T.songsCount(x.items.length)}`), play: ids.length && { ids, ctx: { name: x.name, key: 'playlist:' + x.id } } }; },
    song: () => ({ href: albumHref(x), cov: cover(x, 'md'), name: x.title, sub: `${esc(T.kindSong)} · ${tileArtists(x.artist)}`, play: { ids: [x.id], ctx: { name: T.searchShort, key: 'search' } } }),
  }[kind]();
  return `<a class="top-card" href="${as.href}"${kind === 'song' ? ` data-id="${esc(x.id)}"` : ''}>${as.cov}<b>${esc(as.name)}</b><span class="a">${as.sub}</span>${as.play ? `<span class="pb fab" data-play='${attr(as.play)}' ${playKey(as.play)} role="button" aria-label="${esc(T.play)}">${PP}</span>` : ''}</a>`;
}
function baseSearch(q) {
  if (!q) SEARCH.kind = null;
  if (!q) return `${FINDS.length ? recentFinds() : ''}${S.tracks.length || S.playlists.length ? browseTiles() : ''}`;
  if (linkOf(q)) return linkHits(q);
  queueVibeSearch(q);
  queueWebSearch(q);
  const lists = searchable(S.playlists, (p) => [p.name]);
  const hits = { songs: songsFound(q), playlists: lookThrough(lists, q), albums: lookThrough(lookIn().albums, q), artists: lookThrough(lookIn().artists, q) };
  const names = { songs: T.songs, playlists: T.playlists, albums: T.albums, artists: T.artists }, tiles = { playlists: listTile, albums: albumTile, artists: artistTile };
  const chips = [['', T.base.all], ...Object.entries(names)].map(([k, label]) => `<button class="chip" data-search-kind="${k}" aria-pressed="${(SEARCH.kind || '') === k}">${esc(label)}</button>`).join('');
  const top = topOf(q, [['artist', lookIn().artists], ['playlist', lists], ['album', lookIn().albums], ['song', lookIn().songs]]);
  const songs = (n, album) => trackRows(asRows(hits.songs.slice(0, n)), { ctx: { name: T.searchShort, key: 'search' }, showAlbum: album });
  const row = (k) => (hits[k].length ? `<div class="sec-row"><h2 class="sec">${esc(names[k])}</h2><button class="sec-all" type="button" data-search-kind="${k}">${esc(T.showAll)}</button></div><div class="shelf one">${hits[k].slice(0, 16).map(tiles[k]).join('')}</div>` : '');
  const kind = SEARCH.kind;
  const body = kind && kind !== 'songs' ? `<div class="shelf whole">${hits[kind].map(tiles[kind]).join('')}</div>`
    : `${kind ? (hits.songs.length ? songs(50, true) : '') : `${top ? `<div class="found"><section><h2 class="sec">${esc(T.base.top)}</h2>${topCard(top)}</section>${hits.songs.length ? `<section><h2 class="sec">${esc(T.songs)}</h2>${songs(4, false)}</section>` : ''}</div>` : ''}${row('artists')}${row('albums')}${row('playlists')}`}
      ${listensHere() && S.tracks.some((t) => t.v) && q.length >= 3 ? `<div id="vibeHits" data-query="${esc(q)}">${vibeHits(q)}</div>` : ''}
      <div id="webHits" data-query="${esc(q)}">${webHits(q)}</div>`;
  const none = !kind || kind === 'songs' ? !top && !hits.songs.length : !hits[kind].length;
  return `<div class="chips search-chips">${chips}</div>${body}${none ? `<p class="sub search-empty">${esc(T.nothingFor(q))}</p>` : ''}`;
}
document.addEventListener('click', (e) => {
  const k = e.target.closest('[data-search-kind]')?.dataset.searchKind;
  if (k == null) return;
  SEARCH.kind = k || null;
  render();
  $('#view').scrollTop = 0;
});

/* ---------------------------------------- recent, on the empty search page */

const FOUND = words('recent');
let FINDS = RF.read(store.get('search-recent', []));
const keepFinds = (list) => { FINDS = list; store.set('search-recent', list); };
/** What a press in search's results opens or plays: an artist, an album or a playlist, else its row's song. A like or a download is neither. */
function foundBy(el) {
  if (!el.closest('.v-search') || el.closest('.recent, [data-like], .get')) return null;
  const song = el.closest('.top-card[data-id]');
  if (song) return { k: 'song', id: song.dataset.id };
  const link = el.closest('a[href]')?.getAttribute('href').match(/^#\/(artist|album|playlist)\/(.+)$/);
  if (link) return { k: link[1], id: decodeURIComponent(link[2]) };
  const row = el.closest('.tr'), x = WEB.songs.get(row?.dataset.web);
  if (!x) return row?.dataset.id ? { k: 'song', id: row.dataset.id } : null;
  const { have, ...raw } = slimSong(x);
  return { k: 'found', id: foundId(x), raw };
}
const noteFind = (el) => { const e = foundBy(el); if (e) keepFinds(RF.put(FINDS, e)); };
// Before the press does its work: it may leave the page or draw it anew.
document.addEventListener('click', (e) => noteFind(e.target), true);
document.addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.target.matches?.('.tr')) noteFind(e.target); }, true);

/** One of them as the library knows it now: its song `t`, or a name with its page. Null for what is lost since. */
function findNow(e) {
  if (e.raw && !WEB.songs.has(e.raw.id)) WEB.songs.set(e.raw.id, { ...e.raw });
  if (e.k === 'song' || e.k === 'found') {
    // Found then and kept since, it is the kept one; not kept, it needs the home to play.
    const t = e.raw ? previewOf(WEB.songs.get(e.raw.id)) : S.byId.get(e.id);
    return t && !isArchived(t.id) && (!t.web || home.connected) ? { e, t, name: t.title } : null;
  }
  if (e.k === 'playlist') { const p = S.playlists.find((x) => x.id === e.id); return p ? { e, name: p.name, sub: `${T.kindPlaylist} · ${T.songsCount(p.items.length)}`, cov: listCover(p, 'ms') } : null; }
  const x = lookIn()[e.k === 'artist' ? 'artists' : 'albums'].find(({ x }) => (x.key ?? x[0]) === e.id)?.x;
  if (!x) return null;
  return e.k === 'artist' ? { e, name: x[0], sub: `${T.kindArtist} · ${T.songsCount(x[1].length)}`, cov: cover(x[1][0], 'ms round', x[0]) }
    : { e, name: x.name, sub: [T.kindAlbum, x.artist].filter(Boolean).join(' · '), cov: cover(x.tracks[0], 'ms', x.name) };
}
/** Before typing: the songs, artists, albums and playlists you last opened or played from search, newest first, each a
    plain row (no tiles: browsing is what Home and the library are for). A song plays on into the ones under it. */
function recentFinds() {
  const seen = new Set(), rows = FINDS.map(findNow).filter((r) => r && !seen.has(r.t?.id ?? RF.keyOf(r.e)) && seen.add(r.t?.id ?? RF.keyOf(r.e)));
  const ids = rows.filter((r) => r.t).map((r) => r.t.id), cur = current()?.id;
  for (const r of rows) if (r.t?.web) pageWarm.push(r.t.sid);
  const head = `<div class="sec-row"><h2 class="sec">${esc(w('recent'))}</h2>${rows.length ? `<button class="sec-all" type="button" data-finds-clear>${esc(w('clear'))}</button>` : ''}</div>`;
  if (!rows.length) return `${head}<p class="sub">${esc(FOUND.none)}</p>`;
  return `${head}<ol class="tracks recent" data-ctx='${attr({ name: w('recent'), key: 'search' })}' data-ids="${esc(ids.join(','))}">${rows.map(({ e, t, name, sub, cov }) => {
    const words = (a) => `<span class="tt"><span class="t">${esc(name)}</span><span class="a">${a}</span></span>`;
    const away = `<button class="get" type="button" data-find-off="${esc(RF.keyOf(e))}" title="${esc(FOUND.remove)}" aria-label="${esc(`${FOUND.remove}: ${name}`)}">${icon('close')}</button>`;
    if (!t) return `<li class="tr go" data-key="${esc(RF.keyOf(e))}"><a class="main" href="#/${e.k}/${encodeURIComponent(e.id)}">${cov}${words(esc(sub))}</a><span></span><span></span><span></span>${away}</li>`;
    const mark = (SP.streams(t) ? awayMark() : '') + (t.explicit || e.raw?.explicit ? `<span class="xp" title="${esc(T.explicit)}" aria-label="${esc(T.explicit)}"><span class="st-ink-label">E</span></span>` : '');
    return `<li class="tr ${t.id === cur ? 'current' : ''}" data-id="${esc(t.id)}" tabindex="0"><span class="main">${cover(t, 'ms')}${words(mark + artistLinks(t.artist))}</span><span class="n"><span class="eq"><i></i><i></i><i></i></span></span>${likeBtn(t.id, '')}<span class="d">${fmt(t.duration)}</span>${away}</li>`;
  }).join('')}</ol>`;
}
document.addEventListener('click', (e) => {
  const off = e.target.closest('[data-find-off]');
  if (!off && !e.target.closest('[data-finds-clear]')) return;
  const was = FINDS, at = off ? was.findIndex((x) => RF.keyOf(x) === off.dataset.findOff) : 0;
  e.preventDefault();
  e.stopPropagation(); // the row under the cross does not play
  if (off && at < 0) return;
  const gone = off ? [was[at]] : was, row = off?.closest('.tr');
  const place = row && [...row.parentElement.children].indexOf(row);
  keepFinds(off ? was.filter((x) => x !== was[at]) : []);
  toast(off ? FOUND.removed : FOUND.cleared, { label: T.undo, run() { keepFinds(RF.putBack(FINDS, gone, off ? at : Infinity)); render(); } });
  foldRow(row, false).then(() => {
    render();
    // With the keyboard the next row's cross is where the pressed one was; with none left, the field.
    if (!e.detail) ($$('.recent [data-find-off]')[place] || $$('.recent [data-find-off]').at(-1) || searchField() || search)?.focus();
  });
}, true);

/* ------------------------------------------------------- search by sound */

const vibeCache = new Map();
let vibeTimer;
function queueVibeSearch(q) {
  if (vibeCache.has(q) || !listensHere()) return;
  clearTimeout(vibeTimer);
  vibeTimer = setTimeout(async () => {
    try {
      const [[c], [g]] = await Promise.all([DESK.embedClapText([`${q} music`]), DESK.embedGemma([q], 'query')]);
      const exact = new Set(songsFound(q).map((t) => t.id));
      vibeCache.set(q, byDescription(S.tracks, c, g).filter((t) => !exact.has(t.id)).slice(0, 12).map((t) => t.id));
    } catch (err) { console.warn(err); vibeCache.set(q, []); }
    const el = $('#vibeHits');
    if (el && el.dataset.query === q) { el.innerHTML = vibeHits(q); updateNow(); }
  }, 280);
}
// While a new query is on its way, the last answer stays, dimmed, instead of the section blinking away.
let vibeLast = null;
function vibeHits(q) {
  const fresh = vibeCache.has(q);
  const shown = fresh ? q : vibeLast;
  if (fresh) vibeLast = q;
  const ts = (vibeCache.get(shown) || []).map((id) => S.byId.get(id)).filter(Boolean);
  if (!ts.length) return '';
  return `<div class="${fresh ? '' : 'stale'}"><h2 class="sec">${esc(T.soundSearch(shown))}</h2>${trackRows(asRows(ts), { ctx: { name: T.soundSearch(shown), key: 'sound:' + shown } })}</div>`;
}
/* ------------------------------------------------------ any song there is
   Search reaches past the library when the home has a music source (a plugin,
   Settings, Plugins): the home asks the source and, on a tap, saves the song
   into the library with its cover, credits and lyrics. From there it reaches
   every device like any other song. With no source, search is the library
   alone and missing songs stay in Wanted. */

const WEB = { found: new Map(), from: new Map(), songs: new Map(), getting: new Map(), queued: new Set(), timer: 0, sources: null };
/** The music sources at home, in order (GET /api/web/sources); null until known. */
async function loadSources() {
  if (!home.connected) { WEB.sources = null; return; }
  try { WEB.sources = (await home.call('/api/web/sources')).sources || []; } catch (err) {
    // A home from before plugins answers 404 and still finds songs itself.
    WEB.sources = err.status === 404 ? [{ id: '', name: '', prefix: 'web', capabilities: ['search', 'album', 'artist', 'faces', 'stream', 'save'] }] : WEB.sources;
  }
}
const canFind = () => home.connected && (!WEB.sources || WEB.sources.some((x) => x.capabilities.includes('search')));
const canSave = () => home.connected && (!WEB.sources || WEB.sources.some((x) => x.capabilities.includes('save')));
/** The prefix of a found song's source (older answers carry none: the first source's). */
const canSignIn = (song) => window.stillDesktop?.accountSignIn && song?.source && WEB.sources?.some(s => s.id === song.source && s.signIn);
const prefixOf = (x) => x?.prefix || WEB.sources?.[0]?.prefix || 'web';
/** A found song's queue id: "<prefix>:<id>". */
const foundId = (x) => `${prefixOf(x)}:${x.id}`;
/** A song's own id at its source: previews carry it, kept songs keep it under their source's prefix. */
function sidOf(t) {
  if (!t) return null;
  if (t.sid) return t.sid;
  for (const x of WEB.sources || []) if (t[x.prefix]) return t[x.prefix];
  return t.web && isFoundId(t.id) ? t.id.slice(t.id.indexOf(':') + 1) : null;
}
/* What a song being saved shows (DESIGN.md, Downloads): a small ring and one word, from what
   the home really knows (GET /api/web/progress). Finding: no bytes yet (the source is asked for
   the stream, a few seconds), a short arc turns. Downloading: the ring fills to the share of the bytes.
   Saving: full, while tags, cover and lyrics are written. Rows carry the phase in their HTML, so a
   render keeps it; between renders the poll changes only `data-ph` and `--p` in place. */
const PROG = { byId: new Map(), byWant: new Map(), on: false, off: 0 };
const RING = '<span class="ring" aria-hidden="true"><svg class="rf" viewBox="0 0 16 16"><circle class="rt" cx="8" cy="8" r="6.25"/><circle class="rp" cx="8" cy="8" r="6.25" pathLength="100"/></svg><svg class="rs" viewBox="0 0 16 16"><circle cx="8" cy="8" r="6.25" pathLength="100"/></svg></span>';
/** What the home says about a song: by its id at the source, or (a wanted song) by its name or the id this app asked for. */
function progOf({ sid, want }) {
  if (sid) return PROG.byId.get(sid);
  return PROG.byWant.get(want) || PROG.byId.get(WEB.getting.get('want:' + want)?.sid);
}
const dlPhase = (f) => (f?.phase === 'downloading' ? ['downloading', Math.max(0, Math.min(1, +f.p || 0))] : f?.phase === 'saving' ? ['saving', 1] : ['finding', 0]);
function dlMark(ref) {
  const [ph, p] = dlPhase(progOf(ref));
  const words = [['finding', T.dlFinding], ['downloading', T.comingIn], ['saving', T.dlSaving]].map(([k, w]) => `<i data-w="${k}">${esc(w)}</i>`).join('');
  return `<span class="dlx" data-ph="${ph}" ${ref.sid ? `data-dl-sid="${esc(ref.sid)}"` : `data-dl-want="${esc(ref.want)}"`} style="--p:${p}">${RING}<span class="dlw">${words}</span></span>`;
}
/** Anything being fetched right now: a Get here, or an import at home. */
const fetchingNow = () => WEB.getting.size > 0 || IMP.jobs.some((j) => j.state !== 'done' && j.getting?.length);
/** Asks the home how far its downloads are, twice a second, only while something is fetched. */
function watchProgress() {
  if (PROG.on || !home.connected || Date.now() < PROG.off || !fetchingNow()) return;
  PROG.on = true;
  (async function tick() {
    if (!home.connected || !fetchingNow()) { PROG.on = false; PROG.byId.clear(); PROG.byWant.clear(); return; }
    let wait = 500;
    try {
      const { fetching = [] } = await home.call('/api/web/progress');
      PROG.byId = new Map(fetching.map((f) => [f.id, f]));
      PROG.byWant = new Map(fetching.filter((f) => f.want).map((f) => [matchKey(f.want.title, f.want.artist), f]));
      paintProgress();
    } catch (err) {
      // An older home has no progress to tell: the rows stay at Finding, nothing to say about it.
      if (err.status === 404) { PROG.off = Date.now() + 5 * 60000; PROG.on = false; return; }
      wait = 3000;
    }
    setTimeout(tick, wait);
  })();
}
/** Moves the rings and words in place: no render, no layout. */
function paintProgress() {
  for (const el of document.querySelectorAll('.dlx')) {
    const [ph, p] = dlPhase(progOf(el.dataset.dlSid ? { sid: el.dataset.dlSid } : { want: el.dataset.dlWant }));
    if (el.dataset.ph !== ph) el.dataset.ph = ph;
    if (el.style.getPropertyValue('--p') !== String(p)) el.style.setProperty('--p', p);
  }
  alignTurns();
}
/** The ring's turn and the cover's light run on the page's own clock, so a row drawn anew
    (search hits are replaced whole) goes on where the last one was instead of starting over. */
function alignTurns() {
  if (!document.querySelector('.tr.fetching')) return;
  for (const a of document.getAnimations()) if ((a.animationName === 'ring-turn' || a.animationName === 'dl-light') && a.startTime !== 0) a.startTime = 0;
}
/** Songs being downloaded right now, as match keys: by an import at home or a Get here. */
function fetchingKeys() {
  const keys = new Set();
  for (const j of IMP.jobs) if (j.state !== 'done') for (const g of j.getting || []) keys.add(matchKey(g.title, g.artist));
  for (const k of WEB.getting.keys()) if (k.startsWith('want:')) keys.add(k.slice(5));
  return keys;
}
function queueWebSearch(q) {
  if (!canFind() || WEB.found.has(q)) return;
  clearTimeout(WEB.timer);
  WEB.timer = setTimeout(async () => {
    let r = null;
    try { r = await home.call(`/api/web/search?q=${encodeURIComponent(q)}`); } catch (err) { console.warn(err); }
    if (r) {
      // No source at home (any more): search is the library alone, nothing more to say.
      if (r.sources === 0) WEB.sources = (WEB.sources || []).filter((x) => !x.capabilities.includes('search'));
      for (const x of r.songs || []) WEB.songs.set(x.id, x);
      WEB.found.set(q, (r.songs || []).map((x) => x.id));
      WEB.from.set(q, r.source?.name || '');
      if (WEB.found.size > 60) { const old = WEB.found.keys().next().value; WEB.found.delete(old); WEB.from.delete(old); }
    }
    paintWeb(q, r ? null : T.webDown(WEB.sources?.find((x) => x.capabilities.includes('search'))?.name));
  }, 250);
}
function paintWeb(q = $('#webHits')?.dataset.query, note) {
  const el = $('#webHits');
  if (el && el.dataset.query === q) { el.innerHTML = webHits(q, note); updateNow(); alignTurns(); }
}
function webHits(q, note) {
  if (!canFind()) return '';
  const name = WEB.from.get(q) ?? WEB.from.get(WEB.last) ?? WEB.sources?.find((x) => x.capabilities.includes('search'))?.name;
  const head = `<h2 class="sec">${esc(T.webTitle(name))}</h2>`;
  let ids = WEB.found.get(q);
  // Typing on: the last answer stays, dimmed, until the new one is here.
  const stale = !ids && !note && WEB.last && WEB.found.get(WEB.last);
  if (ids) WEB.last = q;
  else if (stale) ids = stale;
  if (!ids) return head + (note ? `<p class="sub web-note">${esc(note)}</p>` : skRows(5, { label: T.webLooking }));
  if (!ids.length) return head + `<p class="sub web-note">${esc(T.noResults)}</p>`;
  return head + `<ol class="tracks web ${stale ? 'stale' : ''}">${ids.map((id, i) => webRow(WEB.songs.get(id), i)).join('')}</ol>`;
}
// The kept copy of a catalogue song: what the home says, unless that is another
// version ("(Slowed)" is not the original), else the library's own match.
const mineOf = (x) => {
  if (!x) return null;
  const said = x.have && S.byId.get(x.have);
  if (said && versionOf(said.title) === versionOf(x.title)) return said;
  return S.index?.byKey.get(matchKey(x.title, x.artist)) || null;
};
// `away`: on album and artist pages a song not kept says so; in search that goes without saying.
function webRow(x, i, { showAlbum = true, away = false } = {}) {
  const mine = mineOf(x);
  const small = mine && coverUrl(mine) ? null : x.cover?.replace(/=w1200-h1200/, '=w120-h120');
  const art = mine && coverUrl(mine) ? cover(mine, 'ms') : small ? `<span class="cover ms"><img src="${esc(small)}" alt="" loading="lazy" decoding="async"></span>` : `<span class="cover ms">${letter(x.title)}</span>`;
  const xp = x.explicit ? `<span class="xp" title="${esc(T.explicit)}" aria-label="${esc(T.explicit)}"><span class="st-ink-label">E</span></span>` : '';
  const cur = current()?.id;
  const album = !showAlbum ? '' : x.albumId && away ? `<span class="al"><a href="#/release/${esc(x.albumId)}">${esc(x.album)}</a></span>` : `<span class="al">${esc(x.album)}</span>`;
  const busy = !mine && WEB.getting.has(x.id);
  const q = mine ? esc([mine.format, mine.quality].filter(Boolean).join(' ')) : busy ? dlMark({ sid: x.id }) : away ? esc(T.notDownloaded) : '';
  const d = x.duration || mine?.duration;
  return `<li class="tr ${cur && (cur === mine?.id || cur === foundId(x)) ? 'current' : ''} ${!mine && away ? 'away' : ''} ${busy ? 'fetching' : ''} ${mine && isNew(mine.id) ? 'arrive' : ''}" data-web="${esc(x.id)}" ${mine ? `data-id="${esc(mine.id)}"` : ''} tabindex="0"><span class="n"><span class="num">${Number(x.n) || i + 1}</span><span class="eq"><i></i><i></i><i></i></span>${icon('play')}</span>`
    + `<span class="main">${art}<span class="tt"><span class="t">${esc(x.title)}</span><span class="a">${xp}${artistLinks(x.artist)}</span></span></span>`
    + `${album}<span class="q">${q}</span>`
    + `${mine || canSave() ? getButton(x.id, { have: !!mine }) : '<span></span>'}<span class="d">${d ? fmt(d) : ''}</span></li>`;
}
/** Save button: an arrow, a turning ring while the home fetches, a check once it is in. */
function getButton(key, { have = false, want, retry = false } = {}) {
  if (have) return `<span class="get done" title="${esc(T.inLibrary)}" aria-label="${esc(T.inLibrary)}">${icon('check')}</span>`;
  const busy = WEB.getting.has(key);
  const label = retry ? T.wantRetry : T.getSong;
  const data = want ? `data-want='${attr(want)}'` : `data-get="${esc(key)}"`;
  return `<button class="get ${busy ? 'busy' : ''}" ${data} data-key="${esc(key)}" title="${esc(label)}" aria-label="${esc(label)}" ${busy ? 'aria-busy="true"' : ''}>${icon(busy ? 'loading' : retry ? 'sync' : 'get')}</button>`;
}
const wantKey = (it) => 'want:' + matchKey(it.title, it.artist);
/** The same, as a line in a page's ⋯ menu. */
function getAllItem(items) {
  if (!canSave() || !items.length) return null;
  const list = items.map((it) => ({ title: it.title, artist: it.artist }));
  return { label: T.getAll(items.length), icon: 'get', run: () => getAll(list) };
}
function getAllBtn(items) {
  if (!canSave() || !items.length) return '';
  return `<button class="btn" data-get-all='${attr(items.map((it) => ({ title: it.title, artist: it.artist })))}'>${icon('search')}${esc(T.findMatches)}</button>`;
}
function paintGets() {
  for (const b of $$('.get[data-key]')) {
    const busy = WEB.getting.has(b.dataset.key);
    if (b.classList.contains('busy') === busy) continue;
    b.classList.toggle('busy', busy);
    b.innerHTML = icon(busy ? 'loading' : 'get');
    busy ? b.setAttribute('aria-busy', 'true') : b.removeAttribute('aria-busy');
  }
}

/** Fetches a found song into the library at home, then here. `play` plays it once it is in. */
async function getSong(id, { play = false, key = id, quiet = false } = {}) {
  const x = WEB.songs.get(id);
  if (!x) return null;
  const mine = mineOf(x);
  if (mine) { if (play) playNow(mine.id); return mine; }
  if (WEB.getting.has(key)) { if (play) WEB.getting.get(key).play = true; return WEB.getting.get(key).done; }
  const undoSave = !quiet && noteSave(foundId(x));
  const job = { play, sid: id };
  WEB.getting.set(key, job);
  // The row shows it is on its way (the cover's light, the ring and its word).
  render();
  watchProgress();
  job.done = (async () => {
    try {
      const { track } = await home.call('/api/web/get', { method: 'POST', body: { song: x } });
      x.have = track.id;
      if (!S.byId.has(track.id)) {
        const t = unpackTrack(track);
        await putAll('tracks', [{ ...t, remote: true, home: true, homeKeys: fieldsOf(t) }]);
        await load();
      }
      rec.profile.rename(foundId(x), track.id);
      FITS.rename(foundId(x), track.id);
      keptWhilePlaying(foundId(x), track.id);
      if (!quiet) toast(T.webGot(track.title));
      if (job.play) playNow(track.id);
      return S.byId.get(track.id);
    } catch (err) {
      if (undoSave) undoSave();
      console.warn(err);
      // Some sources give some songs only to a signed-in adult: say so, with the way to sign in once.
      const adult = /age.restricted|signed-in account/i.test(err.message || '');
      WANT.why.set(key, adult ? 'adult' : 'failed');
      if (adult && canSignIn(x)) toast(T.webAdult(x.title), { label: T.signInSource, run: () => PLUG.signInSource(x.source) });
      else if (!quiet) failed(T.webGetFailed(x.title));
      return null;
    } finally {
      WEB.getting.delete(key);
      render();
    }
  })();
  return job.done;
}
/** A song kept while it is queued as a preview becomes the kept song in place: the queue,
    the decks and the listen count follow it to its new id, so the side panel shows its heart,
    its file and its neighbours at once. What plays goes on as it is; nothing loads again. */
function keptWhilePlaying(from, to) {
  if (from === to || !S.byId.has(to) || !S.queue.includes(from)) return;
  const swap = (ids) => ids.map((id) => (id === from ? to : id));
  entries(); // its places keep their tokens under the new id
  S.queue = swap(S.queue);
  ENT.q = swap(ENT.q);
  if (S.order) S.order = swap(S.order);
  if (S.joined?.delete(from)) S.joined.add(to);
  for (const d of decks) if (d.dataset.id === from) d.dataset.id = to;
  if (LS.id === from) LS.id = to;
  if (current()?.id === to) {
    S.history = [to, ...S.history.filter((id) => id !== to)].slice(0, 60);
    store.set('history', S.history);
  }
  updateNow();
}
/** A found song as something the player can play: the kept one if it is in the library, else a preview. */
function previewOf(x) {
  const mine = mineOf(x);
  if (mine) return mine;
  const id = foundId(x);
  if (!PREVIEWS.has(id)) {
    // Its source id also sits under the source's prefix, the way kept songs and other devices carry it.
    PREVIEWS.set(id, { id, sid: x.id, [prefixOf(x)]: x.id, ...(x.source ? { source: x.source } : {}), web: true, title: x.title, artist: x.artist, album: x.album, duration: x.duration, art: x.cover?.replace(/=w1200-h1200/, '=w544-h544') || null, added: 0 });
    if (PREVIEWS.size > 200) { const old = PREVIEWS.keys().next().value; if (old !== current()?.id) PREVIEWS.delete(old); }
  }
  const t = PREVIEWS.get(id);
  S.byId.set(id, t);
  return t;
}
/** Tap on a found song: it plays at once, streamed through the home; the arrow keeps it. */
function playFound(id, row) {
  const ol = row?.closest('ol');
  const q = $('#webHits')?.dataset.query;
  const keys = ol?.dataset.ctx ? $$('.tr[data-web]', ol).map((r) => r.dataset.web) : WEB.found.get(q) || [id];
  const ids = keys.map((k) => WEB.songs.get(k)).filter(Boolean);
  const at = Math.max(0, ids.findIndex((x) => x.id === id));
  const list = ids.map((x) => previewOf(x).id);
  if (current()?.id === list[at]) return toggle();
  playQueue(list, at, ol?.dataset.ctx ? JSON.parse(ol.dataset.ctx) : { name: T.webTitle(WEB.from.get(q)), key: 'web:' + q }, true);
}
const warmed = new Set();
/** The pointer resting on a found song asks the home to look up its stream, so the tap plays at once. */
function warmFound(id) {
  if (warmed.has(id) || !home.connected) return;
  warmed.add(id);
  home.call(`/api/web/stream/${id}`, { method: 'POST' }).catch(() => warmed.delete(id));
}
/** The places in your playlists that wanted this song now point at it, whatever
    its tags say ("Slushii, sapientdream" for "sapientdream, Slushii"). */
async function linkWanted(it, t) {
  const key = matchKey(it.title, it.artist);
  for (const pl of S.playlists) {
    let changed = false;
    for (const x of pl.items) if (!x.trackId && matchKey(x.title, x.artist) === key && sameLength(x, t)) { x.trackId = t.id; changed = true; }
    if (changed) await savePlaylist(pl);
  }
}
/* Missing songs, looked up ahead (December 2026: "aren't they online?").
   While Missing songs or a playlist with missing rows is open, each song is
   matched against the music sources one at a time, quietly (background=1: the
   home warms no previews), and the answer is kept on this device for three
   days: Found (with E when the source marks it explicit), Not found, or after a
   try Age-restricted (sign in once) or Download failed. Get then uses the found
   song at once. Nothing is downloaded until Get is pressed. */
const WANT = { check: store.get('want-check', {}) || {}, queue: [], running: false, why: new Map() };
const WANT_FRESH = 3 * 86400000;
const wantNote = (it) => WANT.check[wantKey(it)] || null;
function signedInForMusic() {
  for (const v of Object.values(WANT.check)) if (v?.why === 'adult') delete v.why;
  store.set('want-check', WANT.check);
  if (/^#\/(wanted|playlist\/)/.test(location.hash)) render();
}
function noteWant(key, v) {
  if (v) WANT.check[key] = { ...v, at: Date.now() };
  else delete WANT.check[key];
  store.set('want-check', WANT.check);
}
/** A found song small enough to keep: no sound vectors. */
const slimSong = ({ clap, eg, ...x }) => x;
async function matchWanted(it, background = false) {
  const bg = background ? '&background=1' : '';
  const search = async (q) => {
    const songs = (await home.call(`/api/web/search?q=${encodeURIComponent(q)}${bg}`)).songs || [];
    for (const x of songs) WEB.songs.set(x.id, x);
    return songs;
  };
  // The artist's own releases, when search does not show the right version (see match.js).
  const catalogue = {
    artist: async (name) => (await home.call(`/api/web/artist?name=${encodeURIComponent(name)}`)).artist,
    album: async (id) => (await home.call(`/api/web/album?id=${encodeURIComponent(id)}${bg}`)).album,
  };
  return matchSong(it, search, catalogue);
}
function lookAheadWanted(items) {
  if (!home.connected || !canSave()) return;
  const now = Date.now();
  for (const it of items) {
    const k = wantKey(it), c = WANT.check[k];
    if (c && (c.why === 'adult' || c.why === 'failed' || now - c.at < WANT_FRESH)) continue;
    if (WEB.getting.has(k) || WANT.queue.some((q) => wantKey(q) === k)) continue;
    WANT.queue.push(it);
  }
  if (!WANT.running && WANT.queue.length) runWantQueue();
}
async function runWantQueue() {
  WANT.running = true;
  try {
    while (WANT.queue.length && home.connected) {
      const it = WANT.queue.shift(), k = wantKey(it);
      if (WEB.getting.has(k) || !missingAll().some((m) => wantKey(m.item) === k)) continue;
      let m;
      try { m = await matchWanted(it, true); } catch { WANT.queue.length = 0; break; } // the home or the source is away: try again next time
      noteWant(k, m?.song ? { song: slimSong(m.song) } : { why: 'none' });
      if (/^#\/(wanted|playlist\/)/.test(location.hash)) render();
      await new Promise((r) => setTimeout(r, 300));
    }
  } finally { WANT.running = false; }
}
/** A wanted song (from an imported playlist): fetched only when a found song is the same
    recording (title, version, featured and lead artists, length; see match.js), never a near one. */
async function getWanted(it, { quiet = false } = {}) {
  const key = wantKey(it);
  if (WEB.getting.has(key)) return WEB.getting.get(key).done;
  const job = {};
  WEB.getting.set(key, job);
  render();
  watchProgress();
  job.done = (async () => {
    const known = wantNote(it)?.song;
    let m = known ? { song: known } : null;
    if (!m) try { m = await matchWanted(it); } catch (err) {
      WEB.getting.delete(key);
      noteWant(key, { why: 'check' });
      if (!quiet) toast(T.wantCheck);
      render();
      return null;
    }
    WEB.getting.delete(key);
    if (!m?.song) { noteWant(key, { why: 'none' }); if (!quiet) failed(T.webNoMatch(it.title)); paintGets(); render(); return null; }
    // An upload is saved under the list's own names ("SCROOM" by KHAOS), not the video's ("Scroom - Khaos" by YIPPEE).
    const song = m.song.video ? { ...m.song, title: it.title, artist: it.artist, album: it.album || '' } : m.song;
    WEB.songs.set(song.id, song);
    WANT.why.delete(key);
    const t = await getSong(song.id, { key, quiet });
    if (t) { noteWant(key, null); await linkWanted(it, t); }
    else {
      noteWant(key, { song: slimSong(m.song), why: WANT.why.get(key) || 'failed' });
      render();
    }
    return t;
  })();
  return job.done;
}
/** Every missing song of a list, two at a time so the home stays quick. */
/* ------------------------------------------------------------ catalogue
   Albums and artists past the library: an album page shows every song of the
   album, kept or not (not kept ones play as previews and have the arrow to
   keep them), and an artist page shows their most played songs, albums,
   singles and artists like them, all from the home's music source. */

/* Every answer is kept on this device (IndexedDB "catalog"), so a page seen once
   opens at once, also after a restart. One older than CAT_FRESH is shown as kept
   and asked again quietly; the page changes only if the answer did. */
const CAT_FRESH = 12 * 3600e3, CAT_KEEP = 600;
const CAT = { data: new Map(CAT_SAVED.map((e) => [e.key, e.d])), at: new Map(CAT_SAVED.map((e) => [e.key, e.at])), asked: new Set(), artistIds: new Map(), shown: new Set(), reading: false };
for (const e of CAT_SAVED) for (const x of [...(e.d?.tracks || []), ...(e.d?.top || [])]) WEB.songs.set(x.id, x);
function keepCatalog(key, d) {
  CAT.at.set(key, Date.now());
  putAll('catalog', [{ key, d, at: Date.now() }]).catch(() => {});
  if (CAT.at.size > CAT_KEEP * 1.2) {
    const old = [...CAT.at].sort((a, b) => a[1] - b[1]).slice(0, CAT.at.size - CAT_KEEP);
    for (const [k] of old) { CAT.at.delete(k); remove('catalog', k).catch(() => {}); }
  }
}
/** An artist's catalogue page, by id once known, else by name (the first name of a credit). */
function artistCatalog(name) {
  const id = CAT.artistIds.get(name);
  return catalog(`artist:${name}`, id ? `/api/web/artist?id=${encodeURIComponent(id)}` : `/api/web/artist?name=${encodeURIComponent(name.split(/,|&|\sx\s|\sfeat\.?\s/i)[0].trim())}`);
}

/* Songs not kept yet stream through the home, which needs a few seconds (the
   source's own fetching) before the first byte; once warm they start in milliseconds. So the home
   warms ahead of you: the songs on the page you are on (the first five not kept),
   whatever you rest the pointer on, the next two in the queue. Leaving a page hands
   the home a new list, and what had not started yet is dropped. */
let pageWarm = [];
const WARM = { sent: '', timer: 0 };
function warmPage() {
  const ids = [...new Set(pageWarm)].slice(0, 5);
  pageWarm = [];
  const key = ids.join(',');
  if (key === WARM.sent || !home.connected) return;
  clearTimeout(WARM.timer);
  // A page only passed through on the way somewhere else asks for nothing.
  WARM.timer = setTimeout(() => {
    WARM.sent = key;
    home.call('/api/web/warm', { method: 'POST', body: { ids } }).catch(() => {});
  }, ids.length ? 250 : 0);
}
// Resting on an album, single or artist: its page is fetched (the home warms its
// first songs as it answers), so it opens at once and plays at once.
let hoverTimer = 0;
document.addEventListener('pointerover', (e) => {
  const a = e.target.closest?.('a[href^="#/release/"], a[href^="#/artist/"]');
  clearTimeout(hoverTimer);
  if (!a || !home.connected) return;
  hoverTimer = setTimeout(() => {
    const [, kind, arg] = a.getAttribute('href').match(/^#\/(release|artist)\/(.+)$/) || [];
    if (kind === 'release') catalog(`release:${arg}`, `/api/web/album?id=${encodeURIComponent(arg)}`);
    else if (kind === 'artist' && decodeURIComponent(arg) !== T.unknownArtist) artistCatalog(decodeURIComponent(arg));
  }, 120);
}, { passive: true });
/* Artist pages are asked ahead while nothing else is going on, one every few
   seconds: the artists of what plays and what comes next first, then the
   library's own (most songs first). Each answer is kept (see CAT), so an artist
   page opens at once, the first time too. */
function artistsAhead() {
  const names = [], seen = new Set();
  const add = (a) => { for (const n of splitArtists(a)) if (n !== T.unknownArtist && !seen.has(n)) { seen.add(n); names.push(n); } };
  for (const id of S.queue.slice(Math.max(0, S.qi), S.qi + 12)) add(S.byId.get(id)?.artist);
  const count = new Map();
  for (const t of S.tracks) for (const n of splitArtists(t.artist)) count.set(n, (count.get(n) || 0) + 1);
  for (const [n] of [...count].sort((a, b) => b[1] - a[1])) add(n);
  return names.filter((n) => !CAT.data.has(`artist:${n}`) && !CAT.asked.has(`artist:${n}`));
}
function askAhead() {
  // A few hundred per session at most; what is kept stays kept, so the rest follows next time.
  if (AHEAD.timer || !home.connected || AHEAD.asked >= 300) return;
  AHEAD.timer = setTimeout(() => {
    const go = () => {
      AHEAD.timer = 0;
      const [next] = document.hidden ? [] : artistsAhead();
      if (next) { AHEAD.asked++; artistCatalog(next); askAhead(); }
    };
    if (window.requestIdleCallback) requestIdleCallback(go, { timeout: 3000 }); else go();
  }, 4000);
}
/** A catalogue answer: undefined while the home looks it up, null when there is none (or no home). */
function catalog(key, route) {
  if (CAT.reading) CAT.shown.add(key);
  const kept = CAT.data.has(key);
  if (kept && (CAT.asked.has(key) || Date.now() - (CAT.at.get(key) || 0) < CAT_FRESH)) return CAT.data.get(key);
  if (!home.connected) return kept ? CAT.data.get(key) : null;
  if (!CAT.asked.has(key)) {
    CAT.asked.add(key);
    home.call(route).then((r) => r.album ?? r.artist ?? r.faces ?? null, (err) => { console.warn('catalogue', err); return undefined; }).then((d) => {
      // A failed ask keeps what was kept (or says there is none, when nothing was).
      if (d === undefined) { if (!CAT.data.has(key)) CAT.data.set(key, null); else return; }
      else {
        const same = kept && JSON.stringify(CAT.data.get(key)) === JSON.stringify(d);
        CAT.data.set(key, d);
        if (d) keepCatalog(key, d);
        if (same) return;
      }
      for (const x of [...(d?.tracks || []), ...(d?.top || [])]) WEB.songs.set(x.id, x);
      // Asked ahead (resting the pointer on a link, artists ahead) and the page opened
      // meanwhile: it shows the answer now. A page that does not show it stays as it is.
      if (CAT.shown.has(key)) render();
    });
  }
  return kept ? CAT.data.get(key) : undefined;
}
const imgCover = (url, cls) => (url ? `<span class="cover ${cls}"><img src="${esc(url)}" alt="" loading="lazy" decoding="async"></span>` : `<span class="cover ${cls}"></span>`);
/* Skeletons (DESIGN.md, Skeletons): while something loads, its shape stands
   where it will be, in a quiet grey that one slow light passes over. Same
   sizes as the real thing, so nothing moves when it arrives. */
// Steady widths that still look like different words, the same on every render.
const skW = (i, lo, hi) => { const f = Math.abs(Math.sin(i * 12.9898 + lo * 78.233) * 43758.5453) % 1; return Math.round(lo + (hi - lo) * f); };
const skLine = (w) => `<span class="sk sk-line" style="width:${w}"></span>`;
function skRows(n, { showAlbum = true, label = T.catLooking, head = false } = {}) {
  return `${head ? `<div class="cat-list">${thead(showAlbum)}` : ''}<ol class="tracks sk-list ${showAlbum ? '' : 'noalbum'}" role="status" aria-label="${esc(label)}">${Array.from({ length: n }, (_, i) =>
    `<li class="tr sk-row" aria-hidden="true"><span class="n"></span><span class="main"><span class="cover ms sk"></span><span class="tt"><span class="t">${skLine(skW(i, 34, 78) + '%')}</span><span class="a">${skLine(skW(i + 7, 18, 44) + '%')}</span></span></span>`
    + `${showAlbum ? `<span class="al">${skLine(skW(i + 3, 30, 70) + '%')}</span>` : ''}<span class="q"></span><span></span><span class="d">${skLine('32px')}</span></li>`).join('')}</ol>${head ? '</div>' : ''}`;
}
function skShelf(n, { round = false } = {}) {
  return `<div class="shelf sk-shelf" aria-hidden="true">${Array.from({ length: n }, (_, i) =>
    `<span class="tile ${round ? 'round' : ''}"><span class="tile-cov"><span class="cover md sk ${round ? 'round' : ''}"></span></span><span class="t">${skLine(skW(i, 46, 84) + '%')}</span><span class="a">${skLine(skW(i + 5, 24, 50) + '%')}</span></span>`).join('')}</div>`;
}
const skHead = (title) => `<h2 class="sec">${title ? esc(title) : skLine('150px')}</h2>`;
/** A whole album page before anything about it is known. */
const skAlbum = () => `<div role="status" aria-label="${esc(T.catLooking)}"><header class="hero" aria-hidden="true"><span class="cover lg sk"></span><div class="meta"><h1>${skLine('min(62%, 460px)')}</h1><p class="sub">${skLine('min(46%, 260px)')}</p><div class="actions"><span class="sk sk-play"></span></div></div></header>`
  + `</div>${skRows(8, { showAlbum: false, head: true })}`;
/** Catalogue songs as a list that plays in place: kept songs as themselves, the rest as previews. */
function catList(songs, ctx, { showAlbum = true } = {}) {
  for (const x of songs) if (!mineOf(x)) pageWarm.push(x.id);
  songs = within(songs, listQ(ctx.key), (x) => [x.title, x.artist]);
  if (!songs.length) return `<p class="sub list-none">${esc(T.base.none(listQ(ctx.key)))}</p>`;
  const head = thead(showAlbum);
  return `<div class="cat-list">${head}<ol class="tracks web cat ${showAlbum ? '' : 'noalbum'}" data-ctx='${attr(ctx)}'>${songs.map((x, i) => webRow(x, x.at ?? i, { showAlbum, away: true })).join('')}</ol></div>`;
}
function releaseShelf(title, list) {
  if (!list?.length) return '';
  return `<h2 class="sec">${esc(title)}</h2><div class="shelf">${list.map((x) => tile({ href: '#/release/' + encodeURIComponent(x.id), cov: imgCover(x.cover, 'md'), t: x.title, a: x.sub })).join('')}</div>`;
}
/** Get every song of a catalogue list that is not kept yet, two at a time. */
function getIdsBtn(songs, { round = false } = {}) {
  if (!home.connected || !songs.length) return '';
  if (round) return `<button class="ra" data-get-ids="${esc(songs.map((x) => x.id).join(','))}" aria-label="${esc(T.getAll(songs.length))}" title="${esc(T.getAll(songs.length))}">${icon('get')}</button>`;
  return `<button class="btn" data-get-ids="${esc(songs.map((x) => x.id).join(','))}">${icon('get')}${esc(T.getAll(songs.length))}</button>`;
}
async function getIds(ids, btn) {
  btn?.setAttribute('disabled', '');
  const todo = [...ids];
  let got = 0;
  const worker = async () => { while (todo.length) if (await getSong(todo.shift(), { quiet: true })) got++; };
  await Promise.all([worker(), worker()]);
  toast(T.gotAll(got, ids.length));
  render();
}
function albumView(a, cat) {
  if (!a && cat) a = albums().find((x) => x.key === `${cat.title}|${cat.artist}`) || null;
  if (!a && !cat) return cat === undefined ? skAlbum() : `<p class="sub">${esc(T.noResults)}</p>`;
  const title = cat?.title || a.name, by = cat?.artist || a?.artist || T.unknownArtist;
  if (cat?.artistId) CAT.artistIds.set(by, cat.artistId);
  const ctx = { name: title, key: 'album:' + (a?.key || `${title}|${by}`) };
  const songs = cat?.tracks || [];
  const kept = new Set(songs.map((x) => mineOf(x)?.id).filter(Boolean));
  const extra = a ? a.tracks.filter((t) => !kept.has(t.id)) : [];
  const ids = [...songs.map((x) => previewOf(x).id), ...(songs.length ? extra : a.tracks).map((t) => t.id)];
  const own = a?.tracks.find((t) => coverUrl(t));
  const cov = own ? cover(own, 'lg', title) : cat?.cover ? imgCover(cat.cover, 'lg') : cover(a?.tracks[0], 'lg', title);
  // All of it kept: just how many ("33 of 33 in your library" says the obvious).
  const count = songs.length && kept.size < songs.length ? T.ofHave(kept.size, T.songsCount(songs.length)) : T.songsCount(songs.length || a.tracks.length);
  const sub = `<b>${artistLinks(by)}</b> · ${esc([cat?.year, `${count}, ${total(songs.length ? songs : a.tracks)}`].filter(Boolean).join(' · '))}`;
  return hero({ cov, title, sub, ids, ctx, side: getIdsBtn(songs.filter((x) => !mineOf(x)), { round: true }) })
    + (songs.length ? catList(songs, ctx, { showAlbum: false }) : trackRows(asRows(a.tracks), { ctx, showAlbum: false }))
    + (cat === undefined ? skHead() + skShelf(8) : '')
    + (songs.length && extra.length ? `<h2 class="sec">${esc(T.alsoHere)}</h2><div class="cat-list">${trackRows(asRows(extra), { ctx, showAlbum: false })}</div>` : '')
    + releaseShelf(T.otherVersions, cat?.versions)
    + albumMore({ title, by, own: a?.tracks || songs.map(mineOf).filter(Boolean), cat });
}

/* The end of an album page, as on Spotify: more by its artist, the artists
   their fans like, and albums from the library that sound like this one
   (from the songs' own sound, see DESIGN.md, Album pages). One row each. */
const secHead = (label, href) => `<div class="sec-row"><h2 class="sec">${href ? `<a href="${href}">${esc(label)}</a>` : esc(label)}</h2>${href ? `<a class="sec-all" href="${href}">${esc(T.showAll)}</a>` : ''}</div>`;
function albumMore({ title, by, own, cat }) {
  const first = splitArtists(by)[0] || '';
  const known = first && first !== T.unknownArtist;
  const href = known ? '#/artist/' + encodeURIComponent(first) : '';
  if (cat?.artistId && first && !CAT.artistIds.has(first)) CAT.artistIds.set(first, cat.artistId);
  const art = known && home.connected ? artistCatalog(first) : null;
  const name = art?.name || first;
  let out = '';
  if (art === undefined) out += secHead(T.moreBy(name), href) + skShelf(8) + secHead(T.fansLike) + skShelf(8, { round: true });
  else if (art) {
    const same = normalize(title);
    const more = [...(art.albums || []), ...(art.singles || [])].filter((x) => x.id !== cat?.id && normalize(x.title) !== same);
    if (more.length) out += secHead(T.moreBy(name), href) + `<div class="shelf row1">${more.slice(0, 12).map((x) => tile({ href: '#/release/' + encodeURIComponent(x.id), cov: imgCover(x.cover, 'md'), t: x.title, a: x.sub })).join('')}</div>`;
    for (const x of art.similar || []) CAT.artistIds.set(x.name, x.id);
    if (art.similar?.length) out += secHead(T.fansLike) + `<div class="shelf row1">${art.similar.slice(0, 12).map((x) => tile({ href: '#/artist/' + encodeURIComponent(x.name), round: true, cov: imgCover(x.image, 'md round'), t: x.name, a: T.kindArtist })).join('')}</div>`;
  }
  const like = soundAlikeAlbums(title, first, own);
  if (like.length >= 2) out += secHead(T.soundsLike) + `<div class="shelf row1">${like.map((x) => tile({ href: '#/album/' + encodeURIComponent(x.key), play: { ids: x.tracks.map((t) => t.id), ctx: { name: x.name, key: 'album:' + x.key } }, cov: cover(x.tracks[0], 'md', x.name), t: x.name, a: x.artist || T.unknownArtist })).join('')}</div>`;
  return out;
}
/** One direction for a set of songs: the mean of their sound vectors, unit length. */
function centroid(ts) {
  let vs = ts.map((t) => t.v || centred(t.clap)).filter(Boolean);
  if (!vs.length) return null;
  vs = vs.filter((v) => v.length === vs[0].length);
  const c = new Float32Array(vs[0].length);
  for (const v of vs) for (let i = 0; i < c.length; i++) c[i] += v[i];
  let n = 0;
  for (let i = 0; i < c.length; i++) n += c[i] * c[i];
  n = Math.sqrt(n) || 1;
  for (let i = 0; i < c.length; i++) c[i] /= n;
  return c;
}
const ALIKE = new Map();
/** Library albums by other artists, closest in sound first. The seed is the album's
    own kept songs, or for an album not kept yet the artist's songs in the library. */
function soundAlikeAlbums(title, first, own) {
  const key = `${title}|${first}|${S.every.length}|${own.length}`;
  if (ALIKE.has(key)) return ALIKE.get(key);
  let seed = centroid(own);
  if (!seed && first) seed = centroid(S.tracks.filter((t) => splitArtists(t.artist).includes(first)));
  let out = [];
  if (seed) {
    const same = normalize(title), me = first.toLowerCase();
    out = albums()
      .filter((x) => normalize(x.name) !== same && !splitArtists(x.artist).some((n) => n.toLowerCase() === me))
      .map((x) => [x, centroid(x.tracks)]).filter(([, c]) => c)
      .map(([x, c]) => [x, dot(seed, c)]).sort((a, b) => b[1] - a[1])
      .slice(0, 10).map(([x]) => x);
  }
  if (ALIKE.size > 40) ALIKE.clear();
  ALIKE.set(key, out);
  return out;
}

/* --------------------------------------------------- import from a link
   A public Spotify or Apple Music link (pasted into search, or Import from a
   link) goes to the home: it makes the playlist at once, or joins the one it
   already is, and saves the songs in the background, two at a time. The
   playlist shows here right away and its songs fill in with each sync. */

const IMP = { jobs: [], timer: 0, sum: '', busy: false };
/** What a pasted link points at: { source, kind } or null. */
function linkOf(text) {
  const m = /^\s*(?:https?:\/\/)?(open\.spotify\.com|play\.spotify\.com|(?:geo\.)?music\.apple\.com)\/(\S+)\s*$/i.exec(text || '');
  if (!m) return null;
  const rest = m[2];
  const kind = /[?&]i=\d+/.test(rest) || /(^|\/)(track|song)\//.test(rest) ? 'song' : /(^|\/)album\//.test(rest) ? 'album' : /(^|\/)playlist\//.test(rest) ? 'playlist' : null;
  return kind && { source: /spotify/i.test(m[1]) ? 'Spotify' : 'Apple Music', kind };
}
function linkHits(q) {
  const l = linkOf(q);
  const body = BRING.able()
    ? `<p class="sub">${esc(T.linkNote(l.kind))}</p><div class="btns"><button class="btn primary" data-import-link="${esc(q)}" ${IMP.busy ? 'aria-busy="true" disabled' : ''}>${icon(IMP.busy ? 'loading' : 'get')}${esc(T.linkGo(l.kind))}</button></div>`
    : `<p class="sub">${esc(T.linkConnect)}</p>`;
  return `<h2 class="sec first">${esc(T.linkWhat(l.source, l.kind))}</h2>${body}`;
}
async function importLink(url) {
  if (!home.connected) return BRING.look(url);
  if (IMP.busy) return;
  IMP.busy = true;
  if (location.hash.startsWith('#/search')) render();
  try {
    const r = await home.call('/api/import', { method: 'POST', body: { url: url.trim() } });
    IMP.jobs = [r.job, ...IMP.jobs.filter((j) => j.id !== r.job.id)];
    if (r.playlist) {
      await putAll('playlists', [{ ...r.playlist, pushed: r.playlist.updated }]);
      await load();
    } else toast(T.linkSong(r.job.name));
    search.value = '';
    search.placeholder = T.search;
    search.blur();
    if (r.playlist) location.hash = '#/playlist/' + r.playlist.id;
    else history.back();
    pollImports();
  } catch (err) {
    console.warn(err);
    failed(err.message || T.webDown());
  } finally {
    IMP.busy = false;
    if (location.hash.startsWith('#/search')) render();
  }
}
const importsFor = (plId) => IMP.jobs.filter((j) => j.playlistId === plId && j.state !== 'done');
const importing = (plId) => importsFor(plId).length > 0;
/**
 * While songs arrive, the home is asked every few seconds; each new song
 * brings a sync, which fills the playlist in and moves its line
 * ("Getting 34 of 120 songs" in place of "34 of 120 in your library").
 */
async function pollImports() {
  clearTimeout(IMP.timer);
  IMP.timer = 0;
  if (!home.connected) return;
  try { IMP.jobs = (await home.call('/api/import')).jobs || []; } catch (err) { console.warn(err); IMP.timer = setTimeout(pollImports, 20000); return; }
  const active = IMP.jobs.filter((j) => j.state !== 'done');
  const sum = IMP.jobs.map((j) => `${j.id}:${j.state}:${j.have + j.saved}`).join();
  const now = IMP.jobs.flatMap((j) => (j.getting || []).map((g) => g.title)).join('|');
  if (now !== IMP.now) { IMP.now = now; if (/^#\/(playlist|wanted)/.test(location.hash)) render(); }
  watchProgress();
  if (sum !== IMP.sum) {
    const first = !IMP.sum;
    IMP.sum = sum;
    if (!first) { soonSync(); if (!active.length) setTimeout(soonSync, 9000); }
  }
  if (active.length) IMP.timer = setTimeout(pollImports, 4000);
}

async function getAll(items, btn) {
  btn?.setAttribute('disabled', '');
  const todo = [...items];
  for (const it of todo) WEB.queued.add(wantKey(it));
  render();
  let got = 0;
  const worker = async () => {
    while (todo.length) {
      const it = todo.shift();
      WEB.queued.delete(wantKey(it));
      const job = getWanted(it, { quiet: true });
      render();
      if (await job) got++;
    }
  };
  await Promise.all([worker(), worker()]);
  toast(T.gotAll(got, items.length));
  render();
}

/* ---------------------------------------------------------------- router */

const scrollMemo = new Map();
let lastRoute = null;
/* Songs that go, come or change places on a page already showing (unliked on Liked songs, taken out
   of a playlist, sorted, deleted, a sync) glide there instead of jumping (change.js glideOut). Not on
   search, which answers while you type, nor while a field has the focus. */
function pageGlide(v, view) {
  if (view === 'search' || document.activeElement?.matches?.('input:not([type="range"]), textarea, [contenteditable="true"]')) return null;
  const runs = [];
  for (const shelf of v.querySelectorAll('.shelf:not(.sk-shelf), .quicks')) { const r = shelfOut(shelf, v); if (r) runs.push(r); }
  for (const ol of v.querySelectorAll('ol.tracks:not(.sk-list)')) { const r = glideOut(ol, 'li', v); if (r) runs.push(r); }
  return runs.length ? () => runs.forEach((r) => r()) : null;
}
function render() {
  const route = location.hash || '#/';
  const [, name = '', arg = ''] = route.match(/^#\/([^/]*)\/?(.*)$/) || [];
  const view = VIEWS[name || 'home'] ? (name || 'home') : 'home';
  const v = $('#view');
  if (lastRoute) scrollMemo.set(lastRoute, v.scrollTop);
  // Only a new page slides in; a refresh of the same page (sync, new mixes) stays
  // still, and so does typing in search.
  // A refresh of the page already showing changes only what differs, so covers don't blink.
  const fresh = pageOf(route) !== pageOf(lastRoute);
  if (fresh && view === 'search') searchOpened(arg);
  // Coming back to a spot deep in a list: everything at once, so the place is there.
  // So does a page opened at the playing song (showSpot).
  rowCap = fresh && !(scrollMemo.get(route) > 2000) && SPOT.route !== route ? 40 : Infinity;
  pageWarm = [];
  FILL.length = 0;
  // Which catalogue answers this page shows: one arriving later redraws it (see catalog).
  CAT.shown = new Set();
  CAT.reading = true;
  // What was looked for in one list is not looked for in the next, nor the kind search showed.
  if (fresh) LISTQ.key = null;
  if (view !== 'search') SEARCH.kind = null;
  let body;
  Object.assign(ROWKEEP, { on: !fresh, rec: true, jobs: [], lists: [] });
  try { body = VIEWS[view](arg); } finally { CAT.reading = false; ROWKEEP.rec = false; }
  const html = `<div class="view-page v-${view}">${body}</div>`;
  warmPage();
  rowCap = Infinity;
  // Between Home and search the search pill is one thing: it glides from where it was to where it lands,
  // and only the rest of the page comes in.
  const was = (lastRoute || '#/').match(/^#\/([^/]*)/)?.[1] || 'home';
  const pillFrom = fresh && !phone() && view !== was && [view, was].every((x) => x === 'home' || x === 'search')
    ? v.querySelector('[data-key="search-pill"]')?.getBoundingClientRect() : null;
  if (fresh) note('page', null, placeNow());
  if (fresh) GLOW_WAS = v.scrollTop; // where the old page's light stood, for its fade (paintGlow)
  const glide = fresh ? null : pageGlide(v, view);
  if (!fresh) patch(v, html);
  if (fresh) v.innerHTML = html.replace('class="view-page ', `class="view-page ${pillFrom ? 'glide-in' : 'page-in'} `);
  if (fresh) for (const ol of v.querySelectorAll('ol[data-rows]')) rowSigs(ol, ROWKEEP.lists[+ol.dataset.rows] || []);
  Object.assign(ROWKEEP, { on: false, jobs: [], lists: [] });
  // The rest of a long list, once the first rows are on screen.
  if (FILL.length) fillRows(FILL.slice(), route);
  const app = $('#app');
  [...app.classList].filter((c) => c.startsWith('route-') && c !== `route-${view}`).forEach((c) => app.classList.remove(c));
  app.classList.add(`route-${view}`);
  if (route !== lastRoute) { window.StillUI.quietScroll(v); v.scrollTop = scrollMemo.get(route) || 0; }
  // Opening an artist to see what else they have says you like them (listening-profile.js, shared).
  // While one of theirs plays, or a song of that album, it is a word for that song too.
  if (route !== lastRoute && lastRoute && current()?.artist && !LS.touches?.look) {
    const t = current();
    let of = '';
    try { of = decodeURIComponent(arg).trim().toLowerCase(); } catch {}
    if (view === 'artist' ? of && [t.artist.toLowerCase(), ...artistNames(t.artist)].includes(of) : view === 'album' && t.album && route === albumHref(t)) touch('look');
  }
  if (route !== lastRoute && view === 'artist' && rec.enabled) {
    let name = '';
    try { name = decodeURIComponent(arg); } catch {}
    if (name && rec.profile.record('artist', 'artist:' + name.trim().toLowerCase(), { artist: name })) rec.refresh();
  }
  if (pillFrom) glidePill(v.querySelector('[data-key="search-pill"]'), pillFrom);
  if (SEARCH.focusHome && view !== 'search') { SEARCH.focusHome = false; document.getElementById('homeSearch')?.focus({ preventScroll: true }); }
  lastRoute = route;
  paintLib(route);
  const tab = view === 'settings' ? 'settings' : view === 'search' ? 'search' : (view === 'home' ? 'home' : 'library');
  $('.utility-button').classList.toggle('panel-open', view === 'settings');
  $('.utility-button').setAttribute('aria-pressed', view === 'settings');
  if (view === 'settings' && $('#app').classList.contains('gear-keep')) { markSettingsSeen(); $('#app').classList.remove('gear-keep'); }
  if (view === 'settings') SETTINGS.mount(arg); else window.StillUI?.settings.forget();
  const sections = tabsShown();
  const tabsHtml = sections
    .map(([k, href, label]) => (k === 'settings' // a button: it opens Settings, and pressed again leaves them
      ? `<button type="button" data-cmd="settings" ${tab === k ? 'aria-current="page"' : ''}>${icon(k)}<span>${esc(label)}</span></button>`
      : `<a href="${href}" ${tab === k ? 'aria-current="page"' : ''}>${icon(k)}<span>${esc(label)}</span></a>`)).join('');
  // Written only when it changed: a new tab bar is a change of the page, and every change costs a restyle.
  if (TABS.html !== tabsHtml || !TABS.own.firstChild) { TABS.html = tabsHtml; TABS.own.innerHTML = tabsHtml; }
  paintBand(tab);
  paintLogo();
  paintPictures(view);
  const open = sections.findIndex(([k]) => k === tab);
  // Tabs on top scroll when they do not fit: the open one is always in sight.
  const lit = TABS.own.querySelector('[aria-current]'), bar = $('#tabbar');
  if (lit && bar.scrollWidth > bar.clientWidth) bar.scrollLeft = lit.offsetLeft - (bar.clientWidth - lit.offsetWidth) / 2;
  TABS.state = { tabs: sections.map(([id, , title]) => ({ id, title })), ...(open >= 0 ? { active: open } : {}) };
  SLOTS?.soon();
  if (view !== 'search') $('#search').value = '';
  if (isBase()) paintSearchField(view, arg);
  if (view === 'search') {
    if (searchField()) window.StillUI.searchClear(searchField()); // drawn anew, so its x is put back
    if (fresh && !phone()) focusSearchField();
  }
  // Writes first, then the one layout read (the title fit), so a page change lays out once.
  paintGlow();
  nowSoon();
  updatePlaying();
  paintListen();
  fitHero();
  fitShelves();
  glide?.();
  alignTurns();
  requestAnimationFrame(markStuck);
  showSpot();
}
/** Base: the field in the top bar says what the page shows, and the Home button and it which of them is open. */
function paintSearchField(view, arg) {
  const said = view === 'search' ? decodeURIComponent(arg) : '';
  if (search.value !== said) search.value = said;
  view === 'home' ? $('.top-home').setAttribute('aria-current', 'page') : $('.top-home').removeAttribute('aria-current');
}
/** Tiles past the end of a row are not there for the keyboard either, and in Base a row that shows everything needs no "Show all". */
function fitShelves() {
  if (phone()) return;
  const rows = $$('#view :is(.shelf.one, .shelf.faces)').map((shelf) => {
    const tiles = [...shelf.children].filter(t => !t.classList?.contains('swap-ghost')), top = tiles[0]?.offsetTop;
    return { head: shelf.previousElementSibling, tiles: tiles.map((t) => [t, t.offsetTop > top]) };
  });
  for (const { head, tiles } of rows) {
    for (const [t, out] of tiles) t.inert = out;
    const all = head?.querySelector('.sec-all');
    if (all) all.hidden = !tiles.some(([, out]) => out);
  }
}
/** The narrow window's tabs: [name, address, word], the layout's pick (contracts/layouts.json, tabs.shown). */
function tabsShown() {
  const all = { home: ['home', '#/', T.home], search: ['search', '#/search', T.searchShort], library: ['library', '#/library', T.libraryShort], settings: ['settings', '#/settings', T.settings] };
  return inOrder(LAYOUT.options['tabs.shown'] || ['home', 'search', 'library'], all);
}
/** The section tabs as last drawn, for the slot: [{ id, title }] and which one is open. */
const TABS = { own: Object.assign(document.createElement('div'), { className: 'tabbar-own' }), state: { tabs: [] } };
/** The search pill from its old place to its new one (a transform only), on Still's strong ease out. */
function glidePill(el, from) {
  if (!el || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const to = el.getBoundingClientRect();
  const dx = from.left + from.width / 2 - (to.left + to.width / 2), dy = from.top - to.top;
  if (Math.abs(dx) < 1 && Math.abs(dy) < 1) return;
  const ease = getComputedStyle(document.documentElement).getPropertyValue('--still-ease-out-strong').trim() || 'ease-out';
  el.animate([{ transform: `translate(${dx}px, ${dy}px)` }, { transform: 'none' }], { duration: 420, easing: ease });
}
new ResizeObserver(() => { fitHero(); refitTiles(); fitShelves(); }).observe($('#view'));

/* ---------------------------------------------------------------- events */

function command(cmd, el) {
  const t = current();
  note('do', t?.id, { a: cmd });
  switch (cmd) {
    case 'play': return toggle();
    case 'next': return next();
    case 'prev': return prev();
    case 'hit': return toggleHit();
    case 'shuffle': if (remote()) return remoteMode('shuffle', !S.shuffle); return setShuffle(!S.shuffle);
    case 'repeat':
      if (remote()) return remoteMode('repeat', !S.repeat);
      setRepeat(!S.repeat ? 'all' : S.repeat === 'all' ? 'one' : false);
      // Said once a listen, whichever repeat it is; off takes it back.
      if (!S.repeat) untouch('repeat'); else if (!LS.touches?.repeat) touch('repeat');
      return updateNow();
    case 'mute': return mute();
    case 'devices': return deviceMenu(el);
    case 'back': return history.back();
    case 'forward': return history.forward();
    case 'big': return openNp(el);
    case 'big-close': return closeNp();
    case 'freeplay': return startFreeplay();
    case 'radio': return startRadio(t);
    case 'show-file': return t?.path && DESK.showInFolder(t.path);
    case 'panel-queue':
      if (!baseDesk()) return toggleSideQueue();
      // Base: the queue is a view of its own; pressed again, the panel is back as it was.
      S.panel = sideOpen() && S.panel === 'queue' ? storedPanel() : 'queue';
      return renderSide();
    case 'lib-fold': return foldLib();
    case 'fullscreen': return fullScreen(el);
    case 'hero-get': return heroGet?.run();
    case 'list-view': {
      const r = el.getBoundingClientRect();
      const pick = (v) => () => { store.set('list-view', v); paintCols(); render(); };
      return openMenu(r.right - 220, r.bottom + 6, [{ head: T.base.view },
        { label: T.base.list, icon: 'playlist', on: !compactRows(), run: pick('list') }, { label: T.base.compact, icon: 'queue', on: compactRows(), run: pick('compact') }]);
    }
    case 'panel-np': {
      // One button in the player bar: it opens now playing and closes the panel again;
      // from the song's own sound (opened inside the panel) it goes back to now playing.
      const want = 'np';
      S.panel = sideOpen() && S.panel === want ? null : want;
      store.set(panelKey(), S.panel);
      return renderSide();
    }
    case 'panel-close': S.panel = null; store.set(panelKey(), null); return renderSide();
    case 'autoplay': return setAutoplay(el.checked);
    case 'settings':
      // Like Still's utility button: it opens Settings, and closes it again.
      if (location.hash.startsWith('#/settings')) return leaveSettings();
      settingsFrom = location.hash || '#/';
      location.hash = '#/settings';
      return;
    case 'source-sign-in': return PLUG.signInSource(el.dataset.source);
    case 'sort-lists': {
      const r = el.getBoundingClientRect();
      return openMenu(r.left, r.bottom + 6, [{ head: T.sortLists },
        ...SORTS.map((k) => ({ label: sortWord(k), icon: { played: 'history', added: 'clock', name: 'chevrons-up-down', custom: 'grip' }[k], on: libSort() === k, run: () => setSort(k) }))]);
    }
    case 'create': {
      const r = el.getBoundingClientRect();
      return openMenu(r.left, r.bottom + 6, [
        { label: T.newPlaylist, icon: 'playlist', run: () => newPlaylist() },
        { label: T.addMusic, icon: 'plus', run: () => act('add') },
        { label: T.importLists, icon: 'import', run: () => act('import') },
        { label: T.importLink, icon: 'get', run: () => act('bring') },
        ...(newDownloads().length ? [{ label: T.fromDownloads(newDownloads().length), icon: 'note', run: () => act('downloads') }] : []),
      ]);
    }
  }
}
/** Bring your music over (bring.js): from a Spotify profile, links or copied songs to playlists here. */
const BRING = createBring({ S, T, esc, icon, iconCover, home, DESK, render: () => render(), putAll, load, uid, matchKey, canSave: () => canSave(),
  songOf: (it) => resolve({ items: [it] })[0]?.track || null,
  like: (ids) => { for (const id of ids.reverse()) if (!isLiked(id)) toggleLike(id, null, true); },
  sync: () => soonSync(), jobs: () => pollImports() });
// Pasted into search: a whole profile or many links (and without a home any link) belong on that page.
document.addEventListener('paste', (e) => {
  if (!['search', 'searchPage', 'homeSearch'].includes(e.target.id)) return;
  const text = e.clipboardData?.getData('text') || '';
  if (!canBring(text) || (home.connected && linkOf(text) && !/\buser[/:]/i.test(text))) return;
  e.preventDefault();
  void BRING.look(text);
});
/** Opened by hand: a link that was just copied is looked at at once. */
async function openBring() {
  location.hash = '#/bring';
  let text = '';
  try { text = (await navigator.clipboard?.readText?.()) || ''; } catch { /* no clipboard access: paste by hand */ }
  if (canBring(text)) return BRING.look(text);
  document.getElementById('bringField')?.focus();
}
function act(a) {
  if (a === 'add') return DESK ? DESK.pickMusic({ title: FILES.music, files: FILES.musicFiles }).then(addFiles) : $('#pickMusic').click();
  if (a === 'import') return DESK ? DESK.pickExports({ title: FILES.lists, files: FILES.listsFiles }).then(addFiles) : $('#pickExport').click();
  if (a === 'bring') return openBring();
  if (a === 'downloads') return addFiles(newDownloads());
  if (a === 'newpl') return newPlaylist();
}

// A pointer click leaves no focus behind on links and buttons: otherwise the
// next key press (Space to pause) shows a keyboard ring around a tile and
// the key goes to the link instead of the player.
document.addEventListener('click', (e) => {
  if (!e.detail || e.target.closest('input, .eq-plot, .menu')) return;
  const el = e.target.closest('a, button, [tabindex]');
  if (el) requestAnimationFrame(() => { if (document.activeElement === el) el.blur(); });
}, true);

document.addEventListener('click', (e) => {
  const spot = e.target.closest('a[data-spot]');
  if (spot) return goSpot(spot, e);
  const like = e.target.closest('[data-like]');
  if (like) { e.preventDefault(); return toggleLike(like.dataset.like, like); }
  const get = e.target.closest('[data-get]');
  if (get) { e.preventDefault(); return getSong(get.dataset.get); }
  const want = e.target.closest('[data-want]');
  if (want) { e.preventDefault(); return getWanted(JSON.parse(want.dataset.want)); }
  const many = e.target.closest('[data-get-all]');
  if (many) { e.preventDefault(); return getAll(JSON.parse(many.dataset.getAll), many); }
  const byIds = e.target.closest('[data-get-ids]');
  if (byIds) { e.preventDefault(); return getIds(byIds.dataset.getIds.split(','), byIds); }
  if (BRING.click(e)) return e.preventDefault();
  const fromLink = e.target.closest('[data-import-link]');
  if (fromLink) { e.preventDefault(); return importLink(fromLink.dataset.importLink); }
  const found = e.target.closest('.tr[data-web]');
  if (found && !e.target.closest('a, .get')) return playFound(found.dataset.web, found);
  // On the phone the mini player opens the full view.
  if (phone() && e.target.closest('.p-now')) { e.preventDefault(); return openNp(); }

  const listen = e.target.closest('[data-listen-set]');
  if (listen) return listenSet(listen.dataset.listenSet);

  const c = e.target.closest('[data-cmd]');
  if (c && c.dataset.cmd !== 'autoplay') return command(c.dataset.cmd, c);

  const a = e.target.closest('[data-act]')?.dataset.act;
  if (a) return act(a);

  const filter = e.target.closest('[data-filter]');
  if (filter) return setFilter(filter.dataset.filter);

  const play = e.target.closest('[data-play]');
  if (play) {
    e.preventDefault();
    const { ids = play.closest('[data-ids]').dataset.ids.split(','), ctx, start = 0, shuffle } = JSON.parse(play.dataset.play);
    // The play button of what is already playing (or a whole tile that is one) pauses and resumes it.
    const own = play.matches('.bigplay, .fab') ? play : play.querySelector(':scope > .tile-cov > .fab');
    if (own && playsThis(own)) return toggle();
    if (shuffle !== undefined) S.shuffle = !!shuffle;
    else if (play.classList.contains('bigplay')) S.shuffle = false;
    return playQueue(ids, shuffle ? -1 : start, ctx, !shuffle && !!play.closest('[data-song]'));
  }

  const radioBtn = e.target.closest('[data-radio]');
  if (radioBtn) return startRadio(S.byId.get(radioBtn.dataset.radio));

  const del = e.target.closest('[data-delete]');
  if (del) return deletePlaylist(del.dataset.delete);
  const all = e.target.closest('[data-queue-all]');
  if (all) return queueAll(all.dataset.queueAll.split(',').filter(Boolean));
  const dots = e.target.closest('[data-hero-more]');
  if (dots) { const r = dots.getBoundingClientRect(); return openMenu(r.right - 220, r.bottom + 6, heroMore); }

  // An artist named in a queue row opens their page; the rest of the row plays.
  const q = !e.target.closest('a.art') && e.target.closest('[data-q]');
  if (q) return jumpTo(Number(q.dataset.q));
  const now = !e.target.closest('a.art') && e.target.closest('[data-now]');
  if (now) return playNow(now.dataset.now);

  if (e.target.closest('a')) return;
  const row = e.target.closest('.tr[data-id]');
  if (row) playRow(row);
});
document.addEventListener('pointerover', (e) => { const r = e.target.closest?.('.tr[data-web]'); if (r) warmFound(r.dataset.web); });
document.addEventListener('pointerdown', (e) => { const r = e.target.closest?.('.tr[data-web]'); if (r) warmFound(r.dataset.web); }, { passive: true });
document.addEventListener('change', (e) => {
  if (e.target.matches('[data-cmd="autoplay"]')) command('autoplay', e.target);
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && e.target.matches?.('.tr[data-id]:not([data-web])')) playRow(e.target);
  if ((e.key === 'Enter' || e.key === ' ') && e.target.matches?.('.mrow')) { e.preventDefault(); e.target.click(); }
  if (e.key === 'Enter' && e.target.matches?.('.tr[data-web]')) playFound(e.target.dataset.web, e.target);
  // preventDefault: a settings page underneath (the kit closes it with Escape) stays.
  if (e.key === 'Escape' && !menu.hidden) { e.preventDefault(); return closeMenu(); }
  if (e.key === 'Escape' && np.classList.contains('open')) { e.preventDefault(); return closeNp(); }
  // The side panel's Sound page goes back to now playing (songsound.js; its own fields handle it first).
  if (e.key === 'Escape' && S.panel === 'sound' && sideOpen() && !e.target.closest?.('input:not([type=range]):not([type=checkbox]), textarea')) { S.panel = 'np'; return renderSide(); }
  // In a field of a settings page Escape leaves the field, not the page (the kit takes Escape there).
  if (e.key === 'Escape' && location.hash.startsWith('#/settings') && e.target.matches?.('input:not([type=range]), textarea')) { e.preventDefault(); return e.target.blur(); }
  // Ctrl+, opens Settings and closes them again, as in every Still app.
  if (e.key === ',' && (e.ctrlKey || e.metaKey) && !e.altKey) { e.preventDefault(); return command('settings'); }
  // Base: Ctrl+L goes to the search field, as Ctrl+K does.
  if (e.key === 'l' && (e.ctrlKey || e.metaKey) && !e.altKey && baseDesk()) { e.preventDefault(); return openSearch(); }
  // The other keys (Space, /, Ctrl+K, Ctrl+F, letters) are gestures (ACTIONS, contracts/gestures.json); a Mac's browser has Cmd+K.
  if (e.key === 'k' && e.metaKey) { e.preventDefault(); openSearch(); }
  if (e.altKey && e.key === 'ArrowLeft') history.back();
  if (e.altKey && e.key === 'ArrowRight') history.forward();
  if ((e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) && e.target.matches?.('[data-id]')) {
    e.preventDefault();
    const r = e.target.getBoundingClientRect();
    trackMenu(e.target, r.left + 48, r.bottom - 8);
  }
  if (e.key === 'Enter' && e.target.matches?.('[data-rename]')) { e.preventDefault(); e.target.blur(); }
});
function playRow(row) {
  const list = row.closest('.tracks');
  const ids = list.dataset.ids.split(',').filter(Boolean);
  const ctx = JSON.parse(list.dataset.ctx || '{}');
  if (current()?.id === row.dataset.id) return toggle();
  playQueue(ids, ids.indexOf(row.dataset.id), ctx.name ? ctx : null, true);
}

$('#pickMusic').addEventListener('change', (e) => { addFiles(e.target.files); e.target.value = ''; });
$('#pickExport').addEventListener('change', (e) => { addFiles(e.target.files); e.target.value = ''; });

const search = $('#search');
search.setAttribute('aria-label', T.searchShort);
search.placeholder = T.search;
window.StillUI.searchClear(search); // the x, and Escape empties the field before it leaves
search.addEventListener('input', () => {
  const target = '#/search/' + encodeURIComponent(search.value);
  if (location.hash.startsWith('#/search')) history.replaceState(null, '', target);
  else history.pushState(null, '', target);
  render();
  search.focus();
});
// Base's field stands on every page: reached with Tab it waits, clicked or typed into it opens search.
search.closest('.search').addEventListener('click', (e) => { if (baseDesk() && !e.target.closest('button')) openSearch(); });
search.addEventListener('focus', () => { if (!baseDesk() && !location.hash.startsWith('#/search')) { history.pushState(null, '', '#/search'); render(); search.focus(); } });
search.addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && baseDesk()) search.blur();
  else if (e.key === 'Escape') { search.value = ''; search.blur(); history.back(); }
  if (e.key === 'Enter' && linkOf(search.value)) { e.preventDefault(); importLink(search.value); }
});
search.addEventListener('blur', () => { search.placeholder = T.search; });

/* The top bar (app.css .top) on the computer: settings and the window's controls,
   out of sight until the pointer comes to them, in the window's top right corner
   (December 2026: only where they are). They come like Still's
   bar (still-window.js showChrome) and leave 300 ms after the pointer does.
   Search is no part of it here: it has its own page (searchField). The pointer
   is read from moves over the page: the top edge moves the window and may not
   tell the page it is there. */
const barWide = () => !phone() && !isBase(); // Base's bar always stands
/** The corner the controls live in: where they sit, a little wider once they are out. */
function inCorner(x, y, open) {
  const r = $('.top .top-controls').getBoundingClientRect();
  return x >= r.left - (open ? 96 : 48) && y <= r.bottom + (open ? 40 : 12);
}
/** Opens the bar the way Still's comes (still-window.js showChrome): the places nearest the cursor first, the rest wave out from it. */
function barShow(cursorX = innerWidth) {
  clearTimeout(BAR.timer);
  const app = $('#app');
  // The full view covers the bar; open under it, it would still take the clicks there.
  if (app.classList.contains('bar-open') || document.getElementById('np')?.hidden === false) return;
  // All reads before any write, so opening lays out once.
  BAR.items = $$('.top .top-control').map((el) => { const r = el.getBoundingClientRect(); return { el, center: r.left + r.width / 2 }; });
  for (const { el, center } of BAR.items) {
    el.style.setProperty('--enter-delay', `${Math.min(140, Math.round(Math.abs(center - cursorX) / 6))}ms`);
    el.style.setProperty('--entry-x', `${Math.max(-18, Math.min(18, (cursorX - center) / 22))}px`);
  }
  app.classList.add('bar-open');
}
function barSoon(ms = 300) {
  clearTimeout(BAR.timer);
  BAR.timer = setTimeout(() => { if (!BAR.over) { $('#app').classList.remove('bar-open'); } }, ms);
}
document.addEventListener('pointermove', (e) => {
  if (!barWide() || e.pointerType === 'touch') return;
  const open = $('#app').classList.contains('bar-open');
  BAR.over = inCorner(e.clientX, e.clientY, open);
  if (BAR.over) barShow(e.clientX);
  else if (open) barSoon();
}, { passive: true });
// Out through the top right corner (towards the system's own bar, or onto the window's resize edge, which the
// system keeps for itself): the controls come or stay. Beside them over the right edge they wait a little
// longer; out anywhere else, they go.
document.documentElement.addEventListener('mouseleave', (e) => {
  if (!barWide()) return;
  const near = inCorner(e.clientX, e.clientY, $('#app').classList.contains('bar-open'));
  // Left of the controls the top edge moves the window (.win-grab): sliding away along it is leaving too.
  BAR.over = near && e.clientY <= 16 && e.clientX >= $('.win-grab').getBoundingClientRect().right;
  if (BAR.over) barShow(e.clientX); else barSoon(near ? 1200 : 300);
});
// Another window is in use now: nothing left standing here.
window.addEventListener('blur', () => { BAR.over = false; barSoon(1200); });

/* Search on the computer: its own page, headed by Home's search pill moved
   up to the top (glidePill). Typing a letter anywhere, /, Ctrl+K or Ctrl+F opens it with
   the field focused, and so does typing into Home's search pill. On a phone the
   top bar's field stays. */
const searchField = () => document.getElementById('searchPage');
function openSearch(text = '') {
  if (phone()) return search.focus();
  if (baseDesk()) {
    if (text) { search.value += text; search.dispatchEvent(new Event('input')); } else if (libAt(location.hash) !== 'search') location.hash = '#/search';
    search.focus();
    return;
  }
  const f = searchField();
  if (f) { f.focus(); if (text) { f.value += text; f.dispatchEvent(new Event('input', { bubbles: true })); } return; }
  SEARCH.fromHome = false;
  location.hash = '#/search/' + encodeURIComponent(text);
}
/* Base's two small searches: what is typed in the library's or in a list's own field shows there at once. */
document.addEventListener('input', ({ target: f }) => {
  if (f.matches('[data-lib-find]')) { S.libQ = f.value; if (f.closest('#view')) render(); else paintLib(); updateNow(); }
  if (f.matches('[data-list-find]')) { Object.assign(LISTQ, { key: f.dataset.listFind, q: f.value.trim() }); render(); }
});
document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape' || !e.target.matches?.('.find input')) return;
  e.preventDefault();
  if (!e.target.value) return e.target.blur();
  e.target.value = '';
  e.target.dispatchEvent(new Event('input', { bubbles: true }));
});
/** After the search page is drawn anew: its field takes the focus, the caret at the end. */
function focusSearchField() {
  const f = searchField();
  if (!f || document.activeElement === f) return;
  f.focus({ preventScroll: true });
  f.setSelectionRange(f.value.length, f.value.length);
}
// Home's field: the first letter goes on to the search page, whose field carries on with it.
document.addEventListener('input', (e) => {
  if (e.target.id !== 'homeSearch' || !e.target.value) return;
  const text = e.target.value;
  e.target.value = '';
  SEARCH.fromHome = true;
  location.hash = '#/search/' + encodeURIComponent(text);
});
document.addEventListener('keydown', (e) => {
  if (e.target.id !== 'homeSearch') return;
  if (e.key === 'Escape') e.target.blur();
  // Nothing typed yet: Enter opens the page itself, with what you looked for last.
  if (e.key === 'Enter' && !e.target.value) { e.preventDefault(); openSearch(); }
});
document.addEventListener('input', (e) => {
  if (e.target.id !== 'searchPage') return;
  if (!e.target.value && !SEARCH.empty) {
    SEARCH.focusHome = true;
    if (SEARCH.fromHome) { SEARCH.fromHome = false; return history.back(); }
    history.replaceState(null, '', '#/');
    return render();
  }
  history.replaceState({ empty: SEARCH.empty }, '', '#/search/' + encodeURIComponent(e.target.value));
  render();
});
document.addEventListener('keydown', (e) => {
  if (e.target.id !== 'searchPage') return;
  if (e.key === 'Escape') { e.target.blur(); history.back(); }
  if (e.key === 'Enter' && linkOf(e.target.value)) { e.preventDefault(); importLink(e.target.value); }
});
// Typing anywhere searches: a letter outside a field opens search with it, unless the person or a pack gave it something else to do.
document.addEventListener('keydown', (e) => {
  if (e.key.length !== 1 || e.key === ' ' || e.key === '/' || e.ctrlKey || e.metaKey || e.altKey || e.isComposing) return;
  if (e.target.closest?.('input, textarea, select, [contenteditable]') || !menu.hidden || np.classList.contains('open')) return;
  if (/^[a-z]$/.test(e.key) && appContract().gestures?.some((g) => g.trigger === `key.${e.key}`) && actionFor(`key.${e.key}`) !== 'search') return;
  if (phone()) return search.focus();
  e.preventDefault();
  openSearch(e.key);
});

// Drop files anywhere.
let dragDepth = 0;
const drop = $('#drop');
$('#dropLabel').textContent = T.dropHere;
// No "Up next" heading in the full view (December 2026: it says the obvious); screen readers still hear the list's name.
$('#upNext').setAttribute('aria-label', T.upNext);
// Only files from outside: a song, a cover or a link picked up in this window never asks to import.
const hasFiles = (e) => !draggingHere() && !isSongDrag(e) && [...(e.dataTransfer?.types || [])].includes('Files');
// On the settings page files go to where they are dropped (a .stillplugin on Plugins), so no overlay covers it.
window.addEventListener('dragenter', (e) => { if (!hasFiles(e) || location.hash.startsWith('#/settings')) return; dragDepth++; drop.classList.add('on'); });
window.addEventListener('dragleave', () => { if (--dragDepth <= 0) { dragDepth = 0; drop.classList.remove('on'); } });
window.addEventListener('dragover', (e) => { if (hasFiles(e)) e.preventDefault(); });
window.addEventListener('drop', (e) => {
  // Taken already (a song onto a playlist, a plugin onto Plugins).
  if (e.defaultPrevented || !hasFiles(e)) return;
  e.preventDefault();
  dragDepth = 0; drop.classList.remove('on');
  addFiles(e.dataTransfer.files);
});

/* Picking a song up (songdrag.js): from its cover or its row, onto a playlist,
   Liked songs or the queue. The same paths as the song menu: Add to playlist
   (a song not kept yet takes its place and is fetched at home, with the
   "Added to" toast), the heart, the queue. */
const SONG_SRC = '#npCover, .side-cover, #pCoverBtn, .tr[data-id], .tr[data-web], .mrow[data-id], .tile[data-song]';
function dragSource(target) {
  // The phone layout keeps its sideways swipes on rows (gestures.js); the library is a tab there.
  const el = !phone() && target.closest?.(SONG_SRC);
  if (!el) return null;
  let t = null, x = null;
  if (el.matches('#npCover, .side-cover, #pCoverBtn')) t = current();
  else if (el.dataset.id || el.dataset.song) t = S.byId.get(el.dataset.id || el.dataset.song);
  else x = WEB.songs.get(el.dataset.web);
  if (t?.web) x = foundOf(t); // a preview in the queue: the found song it plays
  if (!t && !x) return null;
  const s = t || x;
  return { el, song: { t: t && !t.web ? t : null, x, preview: t?.web ? t : null, title: s.title, artist: s.artist } };
}
/** The kept song, or the found one's kept copy. */
const keptOf = (song) => song.t || mineOf(song.x);
function inPlaylist(pl, song) {
  const k = keptOf(song), key = matchKey(song.title, song.artist);
  return resolve(pl).some((r) => (k && r.track?.id === k.id) || matchKey(r.item.title, r.item.artist) === key);
}
// Asked many times a second while the song hovers: worked out once per drag and place.
const ZONE_OK = { song: null, seen: new Map() };
function zoneOk(song, key, fn) {
  if (ZONE_OK.song !== song) { ZONE_OK.song = song; ZONE_OK.seen.clear(); }
  if (!ZONE_OK.seen.has(key)) ZONE_OK.seen.set(key, fn());
  return ZONE_OK.seen.get(key);
}
function dropZone(target, song, from) {
  if (!target.closest) target = target.parentElement;
  if (!target) return null;
  const list = (id) => S.playlists.find((p) => p.id === id);
  const plZone = (el, id) => { const pl = list(id); return pl && zoneOk(song, 'pl:' + id, () => !inPlaylist(pl, song)) ? { el, kind: 'playlist', id } : null; };
  const likedZone = (el) => (zoneOk(song, 'liked', () => !isLiked(keptOf(song)?.id) && !(song.x && isLiked('yt:' + song.x.id))) ? { el, kind: 'liked' } : null);
  const pl = target.closest('.li[data-key^="playlist:"], .quick[data-key^="playlist:"], a.tile[href^="#/playlist/"]');
  if (pl) return plZone(pl, pl.dataset.key ? pl.dataset.key.slice(9) : pl.getAttribute('href').slice(11));
  const liked = target.closest('.li[data-key="liked"], .quick[data-key="liked"], a.tile[href="#/liked"]');
  if (liked) return likedZone(liked);
  // The queue: a list of it (not the one the song came from: that is rearranged by hand), or its button.
  const q = target.closest('[data-reorder], [data-cmd="panel-queue"]');
  if (q) return !remote() && current() && !from.closest('[data-reorder]') ? (q.matches('[data-reorder]') ? { el: q, kind: 'queue', list: q } : { el: q, kind: 'queue-end' }) : null;
  // An open playlist or Liked songs takes it anywhere on its page.
  const view = target.closest('#view');
  if (view) {
    const here = (location.hash.match(/^#\/playlist\/(.+)$/) || [])[1];
    if (here) return plZone(view, here);
    if (location.hash === '#/liked') return likedZone(view);
  }
  return null;
}
/** Into the queue before place `before` (after the playing song at the earliest);
    `auto`: among autoplay's songs, else with the songs you added. */
function queueAt(id, before, auto) {
  if (current()) noteQueue(id);
  if (!current()) return playQueue([id], 0, null);
  join(id);
  const to = Math.max(S.qi + 1, Math.min(before, S.queue.length));
  qInsert(to, id);
  if (S.autoFrom !== Infinity && (to < S.autoFrom || (to === S.autoFrom && !auto))) S.autoFrom++;
  XF.key = null;
  clearTimeout(XF.timer);
  XF.timer = 0;
  updateNow();
}
function dropSong(z, song, before, auto) {
  const found = song.x;
  if (z.kind === 'playlist') {
    const pl = S.playlists.find((p) => p.id === z.id);
    if (!pl) return;
    if (song.t) return addToPlaylist(pl.id, song.t);
    return addMissing(pl, { title: found.title, artist: found.artist, album: found.album, seconds: found.duration }, found);
  }
  if (z.kind === 'liked') {
    toggleLike(song.t ? song.t.id : 'yt:' + found.id);
    return toast(T.likedNote, null, { cover: iconCover('gem-filled', 'xs', 'liked'), bold: T.liked });
  }
  const id = song.t?.id || (song.preview || previewOf(found)).id;
  if (z.kind === 'queue') return queueAt(id, before, auto);
  addToQueue(id);
}
initViewer({ label: T.coverBig, sharpen });
initSongDrag({
  sourceAt: dragSource,
  zoneAt: dropZone,
  drop: dropSong,
  claimed: (t) => REORDER.claims(t) || PLORDER.claims(t),
  label: (song) => T.songBy(song.title || '', song.artist || ''),
  place: () => S.qi,
});

// Accessible names for icon buttons.
$$('[data-label]').forEach((b) => {
  const k = b.dataset.label;
  b.setAttribute('aria-label', k === 'play' ? T.play : T[k] || k);
  if (b.matches('.p-right .ib, .hist .ib, .top-r .ib, .top-home')) b.title = T[k] || k;
});

/* --------------------------------------------------------- still connect */

// Like Spotify Connect (server/connect.mjs): the home keeps what you listen to
// (the song, its place, the queue, shuffle and repeat) and which device plays
// it. Every open device hears each change at once over one live line; the
// others follow along and their player becomes a remote for the one playing.
// Starting a song on a device takes the music there and the other one goes
// quiet. Without a home it still holds here: the last song, its place and the
// queue come back at the next start.

const homeNow = () => Date.now() + C.skew;
/* The home's clock (docs/connect-clock.md): from a round trip, its time sits at the trip's
   midpoint, so the network cancels out; the fastest trip of the last minute wins. GET
   /api/clock measures one three times when the live line opens, then every 30 s; session
   replies count too. A live line event only says when it left the home (one trip short), so
   it is a lower bound until a trip has measured the clock, and never moves it after. */
const CLOCK = { trips: [], gen: 0, timer: 0, old: false, bound: null };
function skewFrom(now, t0, t1 = t0) {
  if (!Number.isFinite(now)) return;
  const rtt = t1 - t0;
  if (rtt === 0) {
    if (C.skewAt) return;
    const b = now - t0;
    if (CLOCK.bound === null || b > CLOCK.bound) C.skew = CLOCK.bound = b;
    return;
  }
  if (!(rtt > 0) || rtt > 5000) return;
  CLOCK.trips.push({ rtt, off: now - (t0 + t1) / 2, at: t1 });
  CLOCK.trips = CLOCK.trips.filter((x) => t1 - x.at <= 60000);
  const best = CLOCK.trips.reduce((a, b) => (b.rtt <= a.rtt ? b : a));
  Object.assign(C, { skew: best.off, rtt: best.rtt, skewAt: best.at });
}
/** One clock probe, for this live line only (a reply from a closed one is dropped). */
async function probeClock(gen) {
  if (gen !== CLOCK.gen || CLOCK.old || !home.connected) return;
  const t0 = Date.now();
  try {
    const r = await home.call('/api/clock', { timeout: 5000 });
    if (gen === CLOCK.gen) skewFrom(r?.now, t0, Date.now());
  } catch (err) {
    // An older home: one session fetch measures it instead.
    if (err.status === 404 && gen === CLOCK.gen) { CLOCK.old = true; refetchSession(); }
  }
}
function startClock() {
  stopClock();
  const gen = CLOCK.gen;
  [0, 250, 500].forEach((ms) => setTimeout(() => probeClock(gen), ms));
  CLOCK.timer = setInterval(() => probeClock(gen), 30000);
}
function stopClock() { CLOCK.gen++; clearInterval(CLOCK.timer); }
/* What this device is and what it plays through (desktop/audio-out.js; server/connect.mjs OUT_KINDS):
   the Play on menu shows each as exactly as it can. A browser says what it can tell. */
const ME_IS = { kind: null, out: null };
const myKind = () => ME_IS.kind || (/iPad|Tablet/i.test(navigator.userAgent) ? 'tablet' : /Mobi|Android/i.test(navigator.userAgent) ? 'phone' : 'computer');
/** A device's glyph that is in this app's icons (the shared set may not have them all yet). */
const hasIcon = (id) => !!document.getElementById('i-' + id);
const ownGlyph = (d) => deviceIcon(d, hasIcon);
/* The icon picked for a device (device-icons.js; Settings, Your devices) wins over the one it would get. ICONS_NOW
   is the home's word, ICONS_OUT what was picked here and the home has not shown yet. */
const ICONS_NOW = store.get('device-icons', {});
const ICONS_OUT = store.get('device-icons-out', {});
const iconFor = (name) => pickedIcon(ICONS_NOW, iconKey(name), hasIcon);
const homeIcon = () => pickedIcon(ICONS_NOW, HOME_KEY, hasIcon) || 'home';
const glyphOf = (d) => iconFor(d.id === ME ? C.name : d.name) || ownGlyph(d);
const meNow = () => ({ id: ME, name: C.name, kind: myKind(), out: ME_IS.out });
async function learnDevice() {
  const info = await DESK?.deviceInfo?.().catch(() => null);
  if (!info) return;
  ME_IS.kind = info.kind || null;
  ME_IS.out = info.out || null;
  DESK.onDeviceOut?.((o) => {
    ME_IS.out = o || null;
    if (home.connected && C.live) home.call('/api/device', { method: 'PUT', body: { id: ME, run: RUN, out: ME_IS.out } }).catch(() => {});
  });
}
/** The session's device is this one (this start of it, when the home names the run). */
const isMe = (d) => d?.id === ME && (!d.run || d.run === RUN);
const mine = () => !C.session?.device || isMe(C.session.device);
/** The device playing for you somewhere else, while it is open; null when it is this one. */
function remoteDevice() {
  const d = C.session?.device;
  if (!d || isMe(d) || !home.connected || d.id === C.deaf) return null;
  return C.devices.find((x) => x.id === d.id) || null;
}
const remote = () => !!remoteDevice();
const rateOf = (v) => (Number.isFinite(v) && v >= .25 && v <= 4 ? v : 1);
/** Where the song is on the device that plays it, at home time `at` (now): what is heard there. */
function remotePos(at = homeNow()) {
  const s = C.session;
  if (!s) return 0;
  const p = (s.pos || 0) + (s.playing ? Math.max(0, at - (s.at || 0)) / 1000 * rateOf(s.rate) : 0);
  return s.dur ? Math.min(p, s.dur) : p;
}
/** The song second heard from this computer now: the element's clock less the sound still on
    its way out (the output's own timestamp), at its speed. Paused, the playhead as it is. Both the
    drawing and the reports read this. */
function heardPos() {
  const t = audio.currentTime || 0;
  if (audio.paused) return t;
  return Math.max(0, t - chain.outDelay() * (audio.playbackRate || 1));
}
const playPos = () => (remote() ? remotePos() : audio.currentTime || 0);
const playDur = () => {
  if (remote()) return C.session.dur || current()?.duration || 0;
  return Number.isFinite(audio.duration) && audio.duration ? audio.duration : current()?.duration || 0;
};
const isPlaying = () => (remote() ? !!C.session.playing : !audio.paused && !chain.pausing);

/** Songs in the queue that are only being listened to travel along, so other devices can play them too. */
// Each carries its source id under its source's prefix ({ bc: "123" } for "bc:123"), as every device reads it.
const webOf = (ids) => Object.fromEntries(ids.filter(isFoundId).map((id) => S.byId.get(id)).filter(Boolean)
  .map((t) => [t.id, { [t.id.slice(0, t.id.indexOf(':'))]: sidOf(t), title: t.title, artist: t.artist, album: t.album, duration: t.duration, art: t.art }]));
function snapshot(full) {
  const t = current();
  const d = audio.duration;
  // The place heard now, and when on the home's clock: one sample (docs/connect-clock.md).
  const pos = heardPos(), posAt = Math.round(homeNow());
  const s = {
    id: ME, run: RUN, name: C.name, kind: myKind(),
    track: t?.id || null, meta: metaOf(t), qi: S.qi, pos: +pos.toFixed(3), posAt, rate: rateOf(audio.playbackRate),
    // Both handover curves are ready once the sound chain is (docs/connect-handoff.md).
    handoffV: chain.ready ? 1 : 0,
    dur: +(Number.isFinite(d) && d ? d : t?.duration || 0).toFixed(2),
    playing: !audio.paused && !chain.pausing, shuffle: S.shuffle, repeat: !!S.repeat, volume: +volNow().toFixed(4),
  };
  if (full) Object.assign(s, { queue: S.queue, entryIds: entries().slice(), ctx: S.ctx, order: S.order, autoFrom: Number.isFinite(S.autoFrom) ? S.autoFrom : null, web: webOf(S.queue), mood: shareOf(moodEvents()) });
  return s;
}
/** What this device listened to last, for the next start (with or without a home). */
function saveHere(now) {
  if (!current() || remote()) return;
  if (now !== true && Date.now() - (C.savedAt || 0) < 2000) return;
  C.savedAt = Date.now();
  store.set('here', { ...snapshot(true), repeat: S.repeat, joined: [...S.joined], at: Date.now() });
}

/** The longest a report waits for the home before the next one goes (ms). */
const REPORT_WAIT = 10000;
let connectTimer = 0;
function connectSoon(ms = 300) { clearTimeout(connectTimer); connectTimer = setTimeout(() => connectReport(), ms); }
/**
 * Tells the home what plays here. `claim` takes the music to this device; `force` sends even when only the place changed.
 * One report at a time, in order (two on the way at once could reach the home the wrong way round and leave it
 * an older queue than this device thinks it has); each says what plays when its turn comes.
 */
function connectReport(opts = {}) {
  clearTimeout(connectTimer);
  const turn = C.out.then(() => sendReport(opts));
  C.out = turn.catch(() => {});
  return turn;
}
async function sendReport({ claim = false, force = false, loadId = null, failed = false, editId = null, queueOk = false, full: whole = false, handoff = null } = {}) {
  if (!C.ready) return;
  saveHere();
  if (!home.connected || !current()) return;
  if (!claim && !mine()) return;
  // A pick's receipt goes once, with everything, and never with a claim.
  if (claim) loadId = editId = null;
  // Everything whenever anything but the place changed, and every half minute (connect-sync.js).
  const picture = pictureOf({ track: current()?.id, qi: S.qi, shuffle: S.shuffle, repeat: S.repeat, queue: S.queue, entryIds: entries(), autoFrom: S.autoFrom, ctx: S.ctx, order: S.order });
  // A queue edit's receipt (docs/connect-queue.md) always comes with the whole queue as it now is.
  const full = whole || !!loadId || !!editId || wantsFull({ claim, picture, sent: C.sent, now: Date.now() });
  // A timed claim carries its plan (docs/connect-handoff.md); it never goes into the session kept here.
  const body = { ...snapshot(full), ...(claim ? { claim: true } : {}), ...(claim && handoff ? { handoff } : {}), ...(loadId ? { loadId } : {}), ...(editId ? { editId, queueOk } : {}), ...(failed ? { playing: false } : {}) };
  const sig = JSON.stringify([body.track, body.qi, body.playing, body.shuffle, body.repeat, body.volume]);
  if (!claim && !force && !full && !loadId && !editId && sig === C.sig && Date.now() - C.sentAt < 9000) return;
  C.sig = sig;
  C.sentAt = Date.now();
  try {
    // Reports go one at a time: one the home never answers must not hold up the next for long.
    const t0 = Date.now();
    const r = await home.call('/api/session', { method: 'PUT', body, timeout: REPORT_WAIT });
    if (full) C.sent = { picture, at: Date.now() };
    skewFrom(r.now, t0, Date.now());
    const { id, run, name, kind, claim: _, loadId: __, editId: ___, queueOk: ____, posAt: _____, handoff: ______, ...rest } = body;
    // An answer older than what the line brought meanwhile changes nothing.
    if (!(C.session?.seq > r.seq)) C.session = { ...(C.session || {}), ...rest, device: { id, name, kind, run }, at: r.at, seq: r.seq };
    // The home kept another queue than the one this report counted on: everything again.
    if (r.need === 'full') { C.sent = null; connectSoon(0); }
    // The accepted plan: the music fades in here (unless the live line already brought it).
    if (r.handoff) takeHandoff(r.handoff, true);
    paintConnect();
    return r;
  } catch (err) {
    // 409: another device took the music meanwhile; its session arrives on the live line.
    if (err.status !== 409) console.warn('connect report failed', err);
    return { status: err.status || 0 };
  }
}
/* The home projects this computer's place from its last report, and a device taking the music lines up
   with that projection. The sound here can leave it with no event at all: a new output's delay settles
   over its first seconds (10 to 30 ms a second), and a sink can lengthen its buffer at once (about 200 ms,
   run G2 in docs/connect-handoff.md). So while it plays here, the place heard is checked against that
   projection every 50 ms; when the median of the last five checks is more than PLACE_OFF apart, it goes
   out fresh, at most every PLACE_GAP ms. The median lets one jittery reading (a Bluetooth output's
   timestamp) pass without a report, and a real shift still goes out within about 150 ms. */
const PLACE_OFF = .008, PLACE_GAP = 100, PLACE_N = 5;
let placeOut = false;
const placeOffs = [];
function keepPlace() {
  const s = C.session;
  const steady = !placeOut && C.ready && home.connected && s?.playing && isMe(s.device) && s.track === current()?.id
    && !audio.paused && !chain.pausing && !audio.seeking && audio.readyState >= 3 && chain.ready && chain.context.state === 'running'
    && rateOf(s.rate) === rateOf(audio.playbackRate);
  if (!steady) { placeOffs.length = 0; return; }
  placeOffs.push(heardPos() - remotePos());
  if (placeOffs.length > PLACE_N) placeOffs.shift();
  if (placeOffs.length < 3 || Date.now() - C.sentAt < PLACE_GAP) return;
  const mid = [...placeOffs].sort((a, b) => a - b)[placeOffs.length >> 1];
  if (Math.abs(mid) <= PLACE_OFF) return;
  placeOffs.length = 0;
  placeOut = true;
  connectReport({ force: true }).finally(() => { placeOut = false; });
}
/* The cold desktop (docs/connect-handoff.md): the first sound since this app or page started (or after
   30 s of silence) opens a new output, whose delay grows by about 40 ms over its first seconds and
   settles only after 15 to 20 s.
   A handover onto it drifted up to 21 ms behind during its fade. So while another device plays music
   this computer could take over on the timed handover, the output opens and stays open (silent, see
   chain.warm), and WARM_LINGER after that stops it lets go. A browser tab waits for a first click.
   Nobody at this computer (no input for 10 minutes, or locked, as the system tells; asked every 5 s),
   it stays closed: music playing elsewhere for hours never keeps a stream, and Bluetooth headphones on
   this computer, busy. Where the system cannot tell (Wayland's idle time), it counts as in use. */
const WARM_LINGER = 120000, WARM_ASK = 5000;
let warmUntil = 0, warmAway = false, warmAsked = -Infinity;
function warmOutput() {
  const s = C.session;
  const could = home.connected && s?.playing && s.device && !isMe(s.device) && s.handoffV === 1 && (DESK || navigator.userActivation?.hasBeenActive);
  // The system is asked only while it matters: no music elsewhere, no question to the main process.
  if (could && DESK?.idleState && Date.now() - warmAsked >= WARM_ASK) {
    warmAsked = Date.now();
    DESK.idleState().then((st) => { warmAway = st === 'idle' || st === 'locked'; }, () => {});
  }
  if (!warmAway && could) warmUntil = Date.now() + WARM_LINGER;
  chain.warm(!warmAway && Date.now() < warmUntil);
}
/** The whole session again, when a change from the home was missed or does not fit (connect-sync.js). */
let refetching = null;
function refetchSession() {
  if (refetching || !home.connected) return;
  const t0 = Date.now();
  refetching = home.call('/api/session').then((r) => {
    skewFrom(r?.now, t0, Date.now());
    if (r?.session && !(C.session?.seq > r.session.seq)) takeSession(r.session);
  }).catch(() => {}).finally(() => { refetching = null; });
}

/** Takes on another device's session: its queue, its song, shuffle and repeat. */
function adopt(s) {
  const was = S.queue[S.qi];
  for (const [id, w] of Object.entries(s.web || {})) {
    if (S.byId.has(id)) continue;
    const t = { id, web: true, ...w };
    PREVIEWS.set(id, t);
    S.byId.set(id, t);
  }
  if (Array.isArray(s.queue)) {
    S.queue = s.queue.slice();
    // The player's own tokens, when it sent them; else the songs keep theirs (entries).
    if (goodTokens(s.entryIds, S.queue.length)) { ENT.ids = s.entryIds.slice(); ENT.q = S.queue.slice(); }
  }
  if ('qi' in s) S.qi = s.qi;
  // Which songs joined from outside the list: kept on this device (the home does not carry it).
  if (Array.isArray(s.joined)) S.joined = new Set(s.joined);
  else if ('ctx' in s && s.ctx?.key !== S.ctx?.key) S.joined = new Set();
  if ('ctx' in s) S.ctx = s.ctx;
  if ('order' in s) S.order = s.order;
  if ('autoFrom' in s) S.autoFrom = s.autoFrom ?? Infinity;
  if ('shuffle' in s) S.shuffle = !!s.shuffle;
  if ('repeat' in s) S.repeat = s.repeat === 'one' ? 'one' : !!s.repeat && (S.repeat || 'all');
  // The mood goes along (docs/mood.md, Still Connect): the player's last events, while its session lasts.
  // A player that sends none (an older one) leaves this device's own.
  const mood = takeShared(s.mood);
  if (mood && (s.playing || !s.pausedAt || homeNow() - s.pausedAt < SESSION_GAP)) { MOOD.events = mood; MOOD.alive = Date.now(); store.set('mood', { events: MOOD.events, alive: MOOD.alive }); }
  if (s.track && S.queue[S.qi] !== s.track) {
    const i = S.queue.indexOf(s.track);
    // A song that is not in the queue it came with (the rest is on its way): that song, never another one.
    if (i >= 0) S.qi = i;
    else { S.queue = [s.track]; S.qi = 0; S.order = null; S.ctx = null; }
  }
  // This song on repeat was meant for that song: with another one, the other device's "on" is its list.
  if (S.repeat === 'one' && s.repeat !== 'one' && S.queue[S.qi] !== was) S.repeat = 'all';
}
/** Readies the current song on this device, paused at `pos`, so pressing play goes on from there. */
function cueHere(pos) {
  const t = current();
  if (!t) return;
  if (audio.dataset.id !== t.id) loadAt(S.qi, false);
  if (Math.abs((audio.currentTime || 0) - pos) > 1.5) audio.currentTime = pos;
  updateTime();
}
/** After any news from the home: follow the device that plays, or stand ready to go on here. */
function follow() {
  const s = C.session;
  if (s && !isMe(s.device) && !remote() && audio.paused) cueHere(remotePos());
  paintConnect();
}

function takeSession(s, patch, handoff = null) {
  // Anything from a device is its answer, and shows it is awake.
  const from = (patch || s)?.device?.id;
  if (from && C.expect?.to === from) { clearTimeout(C.expect.timer); C.expect = null; }
  if (from && C.deaf === from) C.deaf = null;
  const first = !C.ready;
  C.ready = true;
  C.session = s;
  // A timed claim this device made, accepted: it fades in at the planned time (or the reply already did).
  if (handoff && s && isMe(s.device)) takeHandoff(handoff, true);
  if (!s || isMe(s.device)) return paintConnect();
  loadLost();
  // The first word from the home at a start: what this device remembers may be
  // newer (played without a home); then it is the session.
  const here = first && store.get('here');
  if (here?.at && here.at > (s.at || 0) - C.skew && !s.playing) { connectReport({ claim: true }); return paintConnect(); }
  // The music was being moved there and that device now plays: done.
  if (C.hand && from === C.hand.to) { clearTimeout(C.hand.timer); C.hand = null; }
  // This device is taking the music over and is not heard yet: the old one plays on meanwhile.
  if (C.hand?.to === ME) { adopt(patch || s); return paintConnect(); }
  // Another device plays now: this one fades out over it, on the planned curve when the claim
  // names this player (docs/connect-handoff.md), else at once (it only said so once it was heard).
  const mineOut = handoff && handoff.from === ME && handoff.run === RUN;
  if (mineOut) takeHandoff(handoff, false);
  else if (s.playing && !audio.paused && !chain.pausing) chain.pause({ fade: HAND_FADE });
  // The song here was left because the music went there: that says nothing about it.
  if (s.playing) LS.away = true;
  adopt(patch || s);
  updateNow();
  follow();
}

/** The device button is there with a home; in Base always, as people know it (alone, its menu says so). */
function paintDevButton() { $('#devBtn').hidden = !home.connected && !baseDesk(); }
function paintConnect() {
  const b = $('#devBtn');
  if (!b) return;
  paintDevButton();
  // While the music moves, the button already names where it goes (to here: no name).
  const d = C.hand ? (C.hand.to === ME ? null : C.hand) : remoteDevice();
  b.classList.toggle('remote', !!d);
  b.classList.toggle('handing', !!C.hand);
  $('#app').classList.toggle('remote', !!remoteDevice());
  paintSpeed();
  paintRepeat(); // "repeat this song" belongs to the player that has the music
  const glyph = d ? `#i-${glyphOf(d)}` : '#i-devices';
  if ((d?.name || '') !== $('span', b).textContent || glyph !== $('use', b).getAttribute('href')) {
    b.classList.remove('morph'); void b.offsetWidth; b.classList.add('morph');
  }
  $('span', b).textContent = d ? d.name : '';
  $('use', b).setAttribute('href', glyph);
  b.setAttribute('aria-label', d ? T.playingOn(d.name) : T.devices);
  b.title = d ? T.playingOn(d.name) : T.devices;
  updatePlaying();
  updateTime();
  if (d && C.session.playing && !C.raf) C.raf = paced(remoteFrame);
}
function remoteFrame() {
  C.raf = 0;
  if (document.hidden || BARS.win) return; // seeWake() when it shows again
  if (!scrubbing) updateTime();
  if (remote() && C.session.playing) C.raf = paced(remoteFrame);
}

/** Asks the device that plays to do something (from its remote: this one). */
async function tell(action, value, to = C.session?.device?.id) {
  if (!to) return;
  const name = C.devices.find((d) => d.id === to)?.name || C.session?.device?.name || '';
  // Shown at once; the device's own report confirms it a moment later.
  if (C.session && to === C.session.device?.id && (action === 'play' || action === 'pause')) {
    Object.assign(C.session, { pos: remotePos(), at: homeNow(), playing: action === 'play' });
    paintConnect();
  }
  // The device says what it did a moment later. One that stays silent (asleep, or
  // its app frozen while its line looks open) loses the controls, so a press here
  // is never swallowed twice. The wait starts before the command goes out: a quick
  // device can answer on the live line before the home has answered this call.
  clearTimeout(C.expect?.timer);
  const expect = action === 'transfer' ? null : { to, timer: setTimeout(() => {
    if (C.expect !== expect) return;
    C.expect = null;
    C.deaf = to;
    failed(T.deviceSilent(name));
    paintConnect();
    follow();
  }, 3000) };
  C.expect = expect;
  const run = to === C.session?.device?.id ? C.session.device.run : undefined;
  try { await home.call('/api/command', { method: 'POST', body: { to, run, action, value, from: ME } }); }
  catch {
    if (expect && C.expect === expect) { clearTimeout(expect.timer); C.expect = null; }
    failed(T.deviceGone(name));
  }
}
/**
 * A song's sound moved here while another device plays (Still Connect): it goes
 * there as `sound` commands, so it is heard while the control moves. One at a
 * time, the newest waiting one replacing any older (a drag sends what it has
 * reached, never a backlog); a home or device that does not know `sound` is
 * not an error, the sync brings the change all the same.
 */
const SOUND = { busy: false, next: null };
function shareSound(song, adjust, live) {
  const to = remoteDevice()?.id;
  if (!to || !adjust) return;
  SOUND.next = { to, action: 'sound', song, adjust: { ...adjust, at: adjust.at || Date.now() }, live, from: ME };
  if (SOUND.busy) return;
  (async () => {
    SOUND.busy = true;
    while (SOUND.next) {
      const body = SOUND.next;
      SOUND.next = null;
      try { await home.call('/api/command', { method: 'POST', body }); } catch {}
    }
    SOUND.busy = false;
  })();
}
function seekThere(sec) {
  if (!C.session) return;
  Object.assign(C.session, { pos: sec, at: homeNow() });
  updateTime();
  tell('seek', sec);
}
/* Moving the music between devices (Still Connect), seamless (December 2026): the new
   device starts at the exact place and says it plays only once it is heard; the old one then
   fades out over it (HAND_FADE), so there is no silence and no long double play. Paused stays
   paused (a transfer with value 0). The device button names the new device at once; a move
   that has not started after HAND_WAIT gives up quietly and the music plays where it was. */
const HAND_FADE = .35, HAND_WAIT = 4500;
/** Plays here, from where the other device is. `play: false` takes the music over paused.
    `handoff`: the home's proposed plan, with a transfer from a player that can fade on time. */
function takeHere({ play = true, handoff = null } = {}) {
  const t = current();
  if (!t) return;
  const from = C.session && !isMe(C.session.device) ? C.session.device : null;
  // A player that fades on the shared clock (docs/connect-handoff.md): a timed handover.
  if (play && from && C.session.playing && C.session.handoffV === 1 && !MOVE.cur) return moveHere(from, handoff);
  const pos = remote() || !mine() ? remotePos() : audio.currentTime;
  cueHere(pos);
  // The song goes on at the speed it has there.
  if (from) holdRate(rateOf(C.session.rate));
  const claim = (playing) => {
    if (C.hand?.to === ME) { clearTimeout(C.hand.timer); C.hand = null; }
    if (C.session && !isMe(C.session.device)) {
      C.session = { ...C.session, device: { id: ME, name: C.name, kind: myKind(), run: RUN }, playing, pos: audio.currentTime || pos, at: homeNow() };
      connectReport({ claim: true });
    }
    paintConnect();
  };
  if (!play) return claim(false);
  const started = chain.play().catch((err) => { if (stopped(err)) return; if (fromHome(t)) return retrySoon(t, true, pos); failed(T.cantPlay(t.title)); });
  if (!from || !C.session?.playing) { claim(true); return started; }
  // An older player: it plays on until this one is heard.
  clearTimeout(C.hand?.timer);
  const hand = C.hand = { to: ME, timer: setTimeout(() => {
    if (C.hand !== hand) return;
    C.hand = null;
    chain.pause({ fade: HAND_FADE });
    failed(T.switchFailed(T.thisComputer));
    follow();
  }, HAND_WAIT) };
  paintConnect();
  const heard = () => {
    if (C.hand !== hand) return;
    if (audio.paused || !(audio.currentTime > 0) || audio.readyState < 3) return void requestAnimationFrame(heard);
    // It took a moment to start: catch up with where the other device is now, so the place never goes back.
    const want = remotePos();
    if (want - audio.currentTime > .3) audio.currentTime = want;
    claim(true);
  };
  requestAnimationFrame(heard);
  return started;
}
/* The timed handover (docs/connect-handoff.md, December 2026: "the audio smoothly moves
   from one speaker to the other, with no pause"). This computer starts the song muted, lines
   its sound up with what the other device plays to within 12 ms (seeking while still muted,
   never once heard), then claims the music for a time T a moment ahead. Once the home accepts,
   the two devices cross over the same 1.2 s on the home's clock: this one rises on sin, the
   other falls on cos, so together they keep one level. Nothing is heard here, and nothing
   changes there, before the claim is accepted; without that within HAND_WAIT the music stays. */
const MOVE = { cur: null, done: new Set() };
const MOVE_FADE = 1.2, MOVE_ERR = .012;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** Home time `at` (ms) as the context time heard then. */
const heardAtHome = (at) => chain.heardAt(performance.now() + (at - homeNow()));
/** A sample of this output against the other device's place: their difference (s, + is ahead)
    once the sound runs steadily, else null. Taken over about 130 ms, the median of 11. */
async function moveError(move) {
  const xs = [];
  let first = null;
  for (let i = 0; i < 11; i++) {
    if (MOVE.cur !== move) return null;
    if (audio.paused || audio.seeking || audio.readyState < 3 || !chain.ready || chain.context.state !== 'running') return null;
    const at = homeNow(), here = heardPos();
    if (!first) first = { at, here };
    xs.push(here - remotePos(at));
    await sleep(12);
  }
  const at = homeNow(), here = heardPos();
  // Running at its speed: at 1.00x 130 ms of clock gave about 130 ms of song.
  const ran = (here - first.here) / ((at - first.at) / 1000);
  if (!(Math.abs(ran / rateOf(C.session?.rate) - 1) < .15)) return null;
  xs.sort((a, b) => a - b);
  return xs[xs.length >> 1];
}
async function moveHere(from, proposal) {
  const t = current();
  const id = proposal?.id && proposal.from === from.id ? proposal.id : uid();
  const move = MOVE.cur = { id, from: from.id, run: from.run || '', track: t.id, ends: Date.now() + HAND_WAIT };
  clearTimeout(C.hand?.timer);
  C.hand = { to: ME, timer: 0 };
  paintConnect();
  const live = () => MOVE.cur === move && C.session?.playing && C.session.device?.id === move.from
    && (C.session.device.run || '') === move.run && current()?.id === move.track && Date.now() < move.ends;
  // The other device keeps the music until a claim is accepted; tell it the plan moves on (advice only).
  const advise = (at) => home.call('/api/command', { method: 'POST', body: { to: move.from, run: move.run || undefined, action: 'handoff', from: ME, handoff: { id, from: move.from, run: move.run, at: Math.round(at), pos: 0 } } }).catch(() => {});
  if (!proposal || proposal.at - homeNow() < 1200) advise(homeNow() + 1200);
  // Muted, ahead by about what a start and the output take, so the first measure is close. The
  // element's clock waits while it starts or seeks, so a seek once it runs needs little lead.
  let lag = 0;
  if (audio.dataset.id !== t.id) loadAt(S.qi, false);
  // At the speed the song has there, also when that changes meanwhile (a hand on its slider): every lead is song time.
  const rate = () => rateOf(C.session?.rate);
  const keepRate = () => { if (Math.abs(audio.playbackRate - rate()) >= .001) holdRate(rate()); };
  keepRate();
  audio.currentTime = remotePos() + ((chain.ready ? chain.outDelay() : .06) + .08) * rate();
  try { await chain.play({ hold: true }); } catch (err) { if (!stopped(err)) console.warn('handover start', err); }
  let tries = 0;
  while (live()) {
    keepRate();
    const err = await moveError(move);
    if (!live()) break;
    if (err === null) { await sleep(20); continue; }
    if (Math.abs(err) > MOVE_ERR * rate()) {
      // Off: seek while muted, learning how long a seek takes here.
      if (tries++) lag = Math.max(0, Math.min(.6, lag - err));
      audio.currentTime = remotePos() + chain.outDelay() * rate() + lag;
      await sleep(20);
      continue;
    }
    // In time. T a moment ahead: what the reply takes there and back, and room for the other device to hear of it.
    const at = Math.round(homeNow() + Math.min(800, Math.max(400, 250 + 2 * (C.rtt || 100))));
    const pos = Math.round(remotePos(at) * 1000) / 1000;
    move.at = at;
    if (store.get('debug')) (window.__moves ||= []).push({ id, err, tries, lag, delay: chain.outDelay(), ms: HAND_WAIT - (move.ends - Date.now()) });
    const r = await connectReport({ claim: true, handoff: { id, from: move.from, run: move.run, at, pos } });
    if (MOVE.cur !== move || move.accepted) return;
    if (r && !r.status) return; // accepted: takeHandoff runs the fade in
    // Refused (409: late, or out of time): measure again while the move still stands.
    if (r?.status && r.status !== 409) break;
  }
  if (MOVE.cur !== move || move.accepted) return;
  // Not in time: the music stays where it was.
  MOVE.cur = null;
  if (C.hand?.to === ME) C.hand = null;
  chain.pause({ fade: 0 });
  chain.handFree();
  if (C.session && !isMe(C.session.device)) failed(T.switchFailed(T.thisComputer));
  follow();
}
/**
 * An accepted plan, from the PUT reply or the live line, whichever comes first (once each): the
 * claim this computer made fades in from silence, or (`incoming` false) this computer, the
 * player it names, fades out from where it is and pauses after T + 1.2 s. Late, either starts at
 * the curve's share already gone. The curves run on the audio clock, so a hidden window keeps them.
 */
function takeHandoff(h, incoming) {
  if (!h?.id || !Number.isFinite(h.at) || MOVE.done.has(h.id)) return;
  if (incoming && MOVE.cur?.id !== h.id) return;
  MOVE.done.add(h.id);
  if (MOVE.done.size > 20) MOVE.done.delete(MOVE.done.values().next().value);
  const ends = h.at + MOVE_FADE * 1000;
  if (incoming) {
    const move = MOVE.cur;
    move.accepted = true;
    if (C.hand?.to === ME) C.hand = null;
    chain.hand('in', heardAtHome(h.at), MOVE_FADE);
    setTimeout(() => { if (MOVE.cur === move) MOVE.cur = null; }, Math.max(0, ends - homeNow()));
    paintConnect();
    return;
  }
  if (audio.paused || !chain.ready) return;
  chain.hand('out', heardAtHome(h.at), MOVE_FADE);
  // Paused only once it is silent; the next play here starts at its usual level.
  // (Not when the music is already on its way back here: that start is muted until its own claim.)
  setTimeout(() => { if (!mine() && !MOVE.cur && !audio.paused) chain.pause({ fade: 0 }); }, Math.max(0, ends - homeNow()) + 60);
}
/** Sends the music to another device; this one plays on until that one is heard. */
function handTo(d) {
  const play = isPlaying();
  clearTimeout(C.hand?.timer);
  const hand = C.hand = { to: d.id, name: d.name, kind: d.kind, out: d.out, timer: setTimeout(() => {
    if (C.hand !== hand) return;
    C.hand = null;
    failed(T.switchFailed(d.name));
    paintConnect();
  }, HAND_WAIT) };
  paintConnect();
  tell('transfer', play ? 1 : 0, d.id);
}
/** Shuffle or repeat pressed here while another device plays: shown at once, done there
    (its report confirms it). An older home or device that does not know the command leaves
    it to this screen only; its next report puts the button back. */
async function remoteMode(action, on) {
  const d = C.session?.device;
  if (!d?.id) return;
  if (action === 'shuffle') S.shuffle = on; else S.repeat = on && (S.repeat || 'all');
  paintShuffle();
  paintRepeat();
  await home.call('/api/command', { method: 'POST', body: { to: d.id, run: d.run, action, value: on ? 1 : 0, from: ME } }).catch(() => {});
}
/* A song or list picked on another device while this one plays (docs/connect-load.md): it plays here,
   and the report that says so carries the pick's loadId once, so the picker knows. The picker plays it
   itself 2.5 s after sending; by then this device has either confirmed or said it could not. */
const LOAD = { id: null, track: null, timer: 0, lost: null };
const LOAD_WAIT = 2500;
function loadHere(d) {
  const { loadId, queue, qi, ctx } = d;
  const age = d.now ? Date.now() + C.skew - d.now : 0;
  if (!mine() || typeof loadId !== 'string' || !Array.isArray(queue) || !Number.isInteger(qi) || typeof queue[qi] !== 'string' || age > LOAD_WAIT) return;
  // Previews the picker listens to come with what they are; the selected song is never swapped for another.
  adopt({ web: d.web || {} });
  const want = queue[qi];
  if (!S.byId.has(want)) return loadFailed(loadId, false);
  const ids = queue.filter((id) => S.byId.has(id));
  S.shuffle = d.shuffle === true;
  if (ctx?.key === 'freeplay') S.repeat = false;
  clearTimeout(LOAD.timer);
  Object.assign(LOAD, { id: loadId, track: want, lost: null });
  LOAD.timer = setTimeout(() => {
    if (LOAD.id !== loadId) return;
    // Still not playing (a slow stream): stop and say so, the picker plays it at once instead.
    if (current()?.id === want) loadFailed(loadId, true);
    else clearLoad();
  }, Math.max(300, LOAD_WAIT - Math.max(0, age) - 150));
  // Chosen on another device: what played here was not skipped.
  LS.away = true;
  playQueue(ids, ids.indexOf(want), ctx ? { name: ctx.name, ...(ctx.key ? { key: ctx.key } : {}) } : null, true);
  updateNow();
}
function clearLoad() { clearTimeout(LOAD.timer); LOAD.id = null; LOAD.track = null; }
/** The pick cannot play here: stop trying and tell the picker at once, in a report that claims nothing. */
function loadFailed(loadId, stop) {
  const track = LOAD.track;
  clearLoad();
  if (stop) {
    LOAD.lost = track;
    RETRY.id = null; clearTimeout(RETRY.timer); starting(false);
    if (!audio.paused) audio.pause();
  }
  connectReport({ force: true, loadId, failed: true });
}
/** The music went to another device while a pick was still starting here: it must not start late and take it back. */
function loadLost() {
  if (!LOAD.id) return;
  LOAD.lost = LOAD.track;
  clearLoad();
  RETRY.id = null; clearTimeout(RETRY.timer); starting(false);
  if (!audio.paused) audio.pause();
}
/* The queue changed on another device while this one plays (docs/connect-queue.md): a song moved,
   taken out, played next or added, named by its place's token. It goes through the same code as this
   computer's own queue controls, and the report that follows says once whether it was done, with the
   queue as it now is. The phone shows its change at once and takes it back after 2.5 s without word.
   Never plays, pauses, seeks or takes the music; a song held in a drag here goes first. */
const QEDIT_WAIT = 2500;
function queueEdit(d) {
  const { editId, op, entry, after, id } = d;
  if (typeof editId !== 'string' || !mine()) return;
  const age = d.now ? homeNow() - d.now : 0;
  const answer = (ok) => { saveHere(true); connectReport({ force: true, editId, queueOk: ok }); };
  if (!current() || remote() || age >= QEDIT_WAIT) return answer(false);
  // A row held here: the edit waits for it to land (or runs out of time), then finds its places again.
  if (REORDER.held()) { setTimeout(() => queueEdit(d), 100); return; }
  const ids = entries();
  if (op === 'move') {
    const from = ids.indexOf(entry), anchor = after === null ? S.qi : ids.indexOf(after);
    if (from <= S.qi || anchor < S.qi || entry === after) return answer(false);
    moveInQueue(from, anchor + 1, false);
  } else if (op === 'remove') {
    const at = ids.indexOf(entry);
    if (at <= S.qi) return answer(false);
    // One of Still's songs taken out does not come back in this queue.
    if (kindAt(at) === 'pick') { PLAN.removed.add(S.queue[at]); passedOver(S.queue[at], REMOVED, 'removed'); }
    unqueue(S.queue[at], at);
  } else if (op === 'playNext' || op === 'add') {
    adopt({ web: d.web || {} });
    if (typeof id !== 'string' || !S.byId.has(id) || ids.includes(editId)) return answer(false);
    S.ownQueued = true;
    if (op === 'playNext') playNext(id, editId);
    else addToQueue(id, editId);
  } else return answer(false);
  replanNext();
  answer(true);
}
function onCommand(d) {
  const { action, value, step, song, adjust, live } = d;
  if (action === 'queue') return queueEdit(d);
  if (action === 'load') return loadHere(d);
  if (action === 'sound') return SS.remote(song, adjust, live);
  // Another device's volume keys: only while the music is still here; never starts, seeks or takes it.
  if (action === 'volume') {
    if (!mine()) return;
    const v = Number.isFinite(value) ? value : Number.isFinite(step) ? volNow() + step : null;
    if (v != null) setVolume(Math.round(Math.min(1, Math.max(0, v)) * 10000) / 10000, true);
    return;
  }
  if (action === 'shuffle') { if (S.shuffle !== (value !== 0)) setShuffle(value !== 0); return; }
  if (action === 'repeat') { setRepeat(value !== 0); return updateNow(); }
  if (action === 'transfer') return takeHere({ play: value !== 0, handoff: d.handoff || null });
  // A receiver's revised plan is only news: the music stays where it is until a claim is accepted.
  // While it plays here, the place goes out fresh: the receiver lines up with the last report,
  // which can be 10 s old and taken while a new output still settled (34 to 50 ms off measured
  // right after a start, docs/connect-handoff.md Findings). The gain stays as it is.
  if (action === 'handoff') {
    const h = d.handoff;
    if (h?.from === ME && (!h.run || h.run === RUN) && mine() && isPlaying()) connectReport({ force: true });
    return;
  }
  if (!current()) return;
  if (action === 'play') { if (audio.dataset.id !== current().id) return takeHere(); if (audio.paused || chain.pausing) { chain.play(); updatePlaying(); connectReport({ force: true }); } return; }
  if (action === 'pause') { if (!audio.paused && !chain.pausing) { chain.pause(); updatePlaying(); connectReport({ force: true }); } return; }
  if (action === 'toggle') return toggle();
  if (action === 'next') return next();
  if (action === 'prev') return prev();
  if (action === 'seek' && Number.isFinite(value)) { audio.currentTime = value; updateTime(); }
}

function deviceMenu(btn) {
  const others = C.devices.filter((d) => d.id !== ME);
  const on = remoteDevice()?.id || ME;
  const r = btn.getBoundingClientRect();
  const pick = (d) => async () => {
    if (d.id === ME) { if (on !== ME) takeHere({ play: !!C.session?.playing }); return; }
    if (d.id === on) return;
    // The place goes to the home first, so the other device starts exactly here.
    if (mine()) await connectReport({ force: true, full: true });
    handTo(d);
  };
  openMenu(r.right - 240, r.top - 8, [
    { head: T.playOn },
    { label: T.thisComputer, icon: glyphOf(meNow()), on: on === ME, run: pick({ id: ME }) },
    ...others.map((d) => ({ label: d.name, icon: glyphOf(d), on: on === d.id, run: pick(d) })),
    ...(others.length ? [] : [{ note: T.onlyHere }]),
  ], { up: true });
}

/** The live line to the home: the session, who is open, and commands for this device. */
function openLive() {
  if (!home.connected || C.live || !C.name) return;
  const c = home.conf;
  const q = new URLSearchParams({ t: c.token, id: ME, name: C.name, kind: myKind(), run: RUN, ...(ME_IS.out ? { out: JSON.stringify(ME_IS.out) } : {}) });
  const es = new EventSource(`${c.base}/api/live?${q}`);
  C.live = es;
  const data = (e) => { const d = JSON.parse(e.data); skewFrom(d.now, Date.now()); return d; };
  // A command that took more than 4 s to arrive (this device was asleep) is old news:
  // whoever sent it has seen that nothing happened and moved on.
  const fresh = (e) => { const d = JSON.parse(e.data); return !d.now || Date.now() + C.skew - d.now < 4000 ? d : null; };
  es.addEventListener('session', (e) => { const d = data(e); takeSession(d.session, null, d.handoff || null); });
  es.addEventListener('patch', (e) => {
    const { patch } = data(e);
    // In order: an older change is dropped, a missed one or one that does not fit fetches the whole session.
    const r = applyPatch(C.session, patch);
    if (r.stale) return;
    takeSession(r.session, patch);
    if (r.refetch) refetchSession();
  });
  es.addEventListener('devices', (e) => { C.devices = data(e).devices; follow(); paintHome(); });
  // The library changed on another device (a like, a playlist): fetch it now instead of at the next check.
  es.addEventListener('library', (e) => newerAtHome(data(e).rev));
  // Another device learned something (a play, a skip, an artist looked at): one profile, fetched now.
  es.addEventListener('profile', () => { if (rec.enabled) rec.shared.sync(); });
  // The home (or the computer that looks for new songs) found some: Home's row is there before it is opened.
  es.addEventListener('suggestions', () => rec.pull());
  es.addEventListener('command', (e) => { const d = fresh(e); if (d) onCommand(d); });
  es.addEventListener('open', () => { C.retry = 0; startClock(); });
  es.addEventListener('error', () => {
    // The browser tries again by itself; a closed line (home gone, token refused) is reopened later.
    if (es.readyState !== EventSource.CLOSED) return;
    stopClock();
    C.live = null;
    C.devices = [];
    paintConnect();
    setTimeout(openLive, Math.min(60000, 3000 * 2 ** C.retry++));
  });
}
function closeLive() { stopClock(); C.live?.close(); C.live = null; C.devices = []; paintConnect(); }

/** At a start: the last song comes back, paused where it stopped. */
function restoreHere() {
  const h = store.get('here');
  if (!h?.queue?.length) return;
  // The mood of a start comes from what was kept of the session (MOOD), never from this old picture.
  adopt({ ...h, mood: undefined });
  if (!current()) { S.queue = []; S.qi = -1; return; }
  cueHere(h.pos || 0);
}
async function startConnect() {
  const host = await DESK?.deviceName?.()?.catch?.(() => '');
  await learnDevice();
  C.name = prettyHost(host || navigator.userAgentData?.platform || 'Computer');
  restoreHere();
  if (!home.connected) C.ready = true;
  onAudio('playing', () => {
    // A muted start for a timed handover claims only once it is in time (moveHere).
    if (MOVE.cur) return;
    const id = current()?.id;
    if (LOAD.id && id === LOAD.track && mine()) { const loadId = LOAD.id; clearLoad(); return connectReport({ force: true, loadId }); }
    // A pick that started after the music went elsewhere: it stops, and takes nothing back.
    if (LOAD.lost && id === LOAD.lost && !mine()) { LOAD.lost = null; return audio.pause(); }
    connectReport(mine() ? { force: true } : { claim: true });
  });
  onAudio('pause', () => connectReport({ force: true }));
  onAudio('seeked', () => connectReport({ force: true }));
  setInterval(() => { if (!audio.paused) connectReport(); }, 10000);
  whilePlaying(keepPlace, 50);
  setInterval(warmOutput, 1000);
  addEventListener('pagehide', () => saveHere(true));
  addEventListener('beforeunload', () => saveHere(true));
  openLive();
  // Without a live line (no home yet) the first report waits for nothing.
  setTimeout(() => { C.ready = true; }, 6000);
}
const prettyHost = (h) => h.replace(/\.(local|lan|home)$/i, '').replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());

/* ------------------------------------------------------------------ menu */

const menu = document.createElement('div');
menu.className = 'menu';
menu.setAttribute('role', 'menu');
menu.hidden = true;
menu.tabIndex = -1;
document.body.append(menu);
let menuReturn = null;

/* items: { label, icon | cov | lead, run, danger?, on?, sub? } or '-', { head }, { note }. An item with
   `sub` (a function giving more items) opens them in the same menu, under a row back to where it was. */
function openMenu(x, y, items, { up = false, within = false } = {}) {
  if (!within) menuReturn = document.activeElement;
  flyClose(true);
  menu.innerHTML = menuRows(items);
  menu.items = items;
  // A long list opened before must not leave the next one scrolled (quietly: nobody scrolled).
  if (menu.scrollTop) { window.StillUI.quietScroll(menu); menu.scrollTop = 0; }
  placeMenu(x, y, up);
  // With the keys its first row is ready; with the pointer the menu itself has the focus, so Enter never runs a row nobody sees lit.
  (keysLast ? menu.querySelector('button') : menu)?.focus({ preventScroll: true });
}
function menuRows(items) {
  const cls = (it) => [it.danger && 'danger', it.on && 'on', it.cov && 'with-cover', it.back && 'back'].filter(Boolean).join(' ');
  return '<i class="menu-hl" aria-hidden="true"></i>' + items.map((it, i) => (it === '-' ? '<hr>'
    : it.head ? `<div class="menu-head">${esc(it.head)}</div>`
    : it.note ? `<p class="menu-note">${esc(it.note)}</p>`
    : `<button role="menuitem" data-i="${i}"${cls(it) ? ` class="${cls(it)}"` : ''}${it.on ? ' aria-current="true"' : ''}${it.sub ? ' aria-haspopup="menu"' : ''}>${it.cov || it.lead || icon(it.icon || 'note')}<span>${esc(it.label)}</span>${it.on ? icon('check') : it.sub ? icon('chevron-right') : ''}</button>`)).join('');
}
/* On the computer a row with more (Add to playlist) opens its list beside the menu as the
   pointer rests on it, the way menus there do (December 2026); on the phone the list
   still opens in the same menu under a row back. */
const fly = document.createElement('div');
fly.className = 'menu fly';
fly.setAttribute('role', 'menu');
fly.hidden = true;
document.body.append(fly);
let flyFrom = null, flyTimer = 0;
function flyOpen(b, focus = false) {
  clearTimeout(flyTimer);
  if (flyFrom === b && !fly.hidden) { if (focus) fly.querySelector('button')?.focus({ preventScroll: true }); return; }
  const it = menu.items[b.dataset.i];
  if (!it?.sub) return;
  flyFrom?.classList.remove('open');
  flyFrom = b;
  b.classList.add('open');
  b.setAttribute('aria-expanded', 'true');
  fly.items = it.sub();
  fly.innerHTML = menuRows(fly.items);
  fly.hidden = false;
  const m = menu.getBoundingClientRect(), r = b.getBoundingClientRect(), w = fly.offsetWidth, h = fly.offsetHeight;
  const right = m.right + w + 4 <= innerWidth - 8;
  const left = right ? m.right + 4 : Math.max(8, m.left - w - 4);
  const top = Math.max(8, Math.min(r.top - 5, innerHeight - h - 8));
  Object.assign(fly.style, { left: left + 'px', top: top + 'px', transformOrigin: `${right ? 0 : w}px ${r.top + r.height / 2 - top}px` });
  fly.classList.toggle('to-left', !right);
  fly.classList.remove('on');
  void fly.offsetWidth;
  fly.classList.add('on');
  if (focus) fly.querySelector('button')?.focus({ preventScroll: true });
}
function flyClose(now = false) {
  clearTimeout(flyTimer);
  if (fly.hidden) return;
  if (!now) { flyTimer = setTimeout(() => flyClose(true), 220); return; }
  fly.hidden = true;
  flyFrom?.classList.remove('open');
  flyFrom?.removeAttribute('aria-expanded');
  flyFrom = null;
}
const flies = () => !phone() && matchMedia('(hover: hover)').matches;
fly.addEventListener('pointerenter', () => clearTimeout(flyTimer));
fly.addEventListener('pointerover', (e) => { const b = e.target.closest('button[data-i]'); if (b) menuLight(b); });
fly.addEventListener('pointerleave', () => menuLight(null, fly));
fly.addEventListener('click', (e) => {
  const b = e.target.closest('[data-i]');
  if (!b) return;
  e.stopPropagation();
  const it = fly.items[b.dataset.i];
  closeMenu();
  if (it) note('menu', undefined, it.icon || 'item');
  it?.run();
});
fly.addEventListener('keydown', (e) => {
  const bs = $$('button', fly);
  const i = bs.indexOf(document.activeElement);
  const go = (k) => { e.preventDefault(); bs[(k + bs.length) % bs.length].focus(); };
  if (e.key === 'ArrowDown') go(i + 1);
  if (e.key === 'ArrowUp') go(i - 1);
  if (e.key === 'ArrowLeft' || e.key === 'Escape') { e.preventDefault(); const b = flyFrom; flyClose(true); b?.focus({ preventScroll: true }); }
  if (e.key === 'Tab') { e.preventDefault(); closeMenu(); }
});
fly.addEventListener('focusin', (e) => { if (e.target.matches('button[data-i]:focus-visible')) menuLight(e.target); });
function placeMenu(x, y, up = false) {
  menu.hidden = false;
  const r = menu.getBoundingClientRect();
  if (up) y -= r.height;
  const left = Math.max(16, Math.min(x, innerWidth - r.width - 16));
  const top = Math.max(16, Math.min(y, innerHeight - r.height - 16));
  Object.assign(menu.style, { left: left + 'px', top: top + 'px', transformOrigin: `${x - left}px ${y - top}px` });
  menu.classList.remove('on');
  void menu.offsetWidth;
  menu.classList.add('on');
}
/** A song's title, artist and album, changed in place (the menu becomes a small form). */
function editSong(t, x, y) {
  menuReturn = document.activeElement;
  menu.items = [];
  const field = (k, label) => `<label><span>${esc(label)}</span><input name="${k}" value="${esc(t[k] || '')}" spellcheck="false" autocomplete="off"></label>`;
  menu.innerHTML = `<form class="edit-song"><div class="menu-head">${esc(T.editDetails)}</div>
    ${field('title', T.title)}${field('artist', T.kindArtist)}${field('album', T.album)}
    <p class="menu-note">${esc(T.editNote)}</p>
    <div class="edit-btns"><button type="button" class="btn" data-cancel>${esc(T.cancel)}</button><button class="btn primary">${esc(T.save)}</button></div></form>`;
  placeMenu(x, y);
  const form = menu.querySelector('form');
  form.querySelector('[name="artist"]').focus({ preventScroll: true });
  form.querySelector('[data-cancel]').onclick = () => closeMenu();
  form.onsubmit = (e) => {
    e.preventDefault();
    const f = new FormData(form), v = (k) => String(f.get(k) || '').trim();
    closeMenu();
    saveDetails(t, { title: v('title') || t.title, artist: v('artist'), album: v('album') });
  };
}
/** A song's own sound (balance, width, swap, volume): the menu becomes four controls in place. */
function songSound(t, x, y, up) {
  // The playing song on the computer: the side panel turns to its sound, in place of a menu over everything.
  if (!phone() && current()?.id === t.id && !t.web) {
    closeMenu();
    if (!np.hidden) closeNp();
    S.panel = 'sound';
    return renderSide();
  }
  menuReturn = document.activeElement;
  menu.items = [];
  menu.innerHTML = SS.html(t);
  placeMenu(x, y, up);
  // placeMenu measures while the opening scale (.96) is on, about 20 px short on a
  // panel this tall, so its place is set again from its real size.
  const w = menu.offsetWidth, h = menu.offsetHeight;
  menu.style.left = `${Math.max(8, Math.min(x, innerWidth - w - 8))}px`;
  menu.style.top = `${Math.max(8, Math.min(up ? y - h : y, innerHeight - h - 8))}px`;
  SS.bind(menu, t.id, closeMenu);
}
document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-song-sound]');
  const t = b && S.byId.get(b.dataset.songSound);
  if (!t) return;
  // Above the card's link, its right edge on the link's (the panel is about 300 px wide).
  const r = b.getBoundingClientRect();
  songSound(t, r.right - 300, r.top - 6, true);
});
async function saveDetails(t, next) {
  if (['title', 'artist', 'album'].every((k) => (t[k] || '') === next[k])) return;
  for (const k of ['title', 'artist', 'album']) { if (next[k]) t[k] = next[k]; else delete t[k]; }
  editLog[t.id] = { ...next, at: Date.now() };
  store.set('edit-log', editLog);
  await putAll('tracks', [t]);
  await load();
  render();
  toast(T.detailsSaved);
  soonSync();
}
/** The row or tile a menu belongs to keeps its light until the menu closes. */
let menuOnEl = null;
function menuOn(el) {
  menuOnEl?.classList.remove('menu-on');
  menuOnEl = el || null;
  menuOnEl?.classList.add('menu-on');
}
function closeMenu() {
  flyClose(true);
  if (menu.hidden) return;
  menuOn(null);
  menu.hidden = true;
  menuReturn?.focus?.({ preventScroll: true });
}
menu.addEventListener('click', (e) => {
  const b = e.target.closest('[data-i]');
  if (!b) return;
  e.stopPropagation();
  const it = menu.items[b.dataset.i];
  if (it.sub && flies()) return flyOpen(b, e.detail === 0);
  if (it.sub) {
    // The same menu shows the sub list where it stands, with a row back to the first one.
    const r = menu.getBoundingClientRect(), first = menu.items;
    const back = { label: it.label, icon: 'back', back: true, run: () => openMenu(r.left, r.top, first, { within: true }) };
    return openMenu(r.left, r.top, [back, '-', ...it.sub()], { within: true });
  }
  if (it.back) return it.run();
  closeMenu();
  it.run();
});
/* The highlight glides to the row under the pointer, or to the one the keys reached; it appears in place. */
function menuLight(b, m = b?.closest('.menu') || menu) {
  const hl = m.querySelector('.menu-hl');
  if (!hl) return;
  m.querySelector('button.lit')?.classList.remove('lit');
  if (!b) return hl.classList.remove('on');
  b.classList.add('lit');
  const first = !hl.classList.contains('on');
  if (first) hl.style.transition = 'none';
  hl.style.transform = `translateY(${b.offsetTop}px)`;
  hl.style.height = b.offsetHeight + 'px';
  hl.classList.toggle('danger', b.classList.contains('danger'));
  if (first) { void hl.offsetWidth; hl.style.transition = ''; }
  hl.classList.add('on');
}
menu.addEventListener('pointerover', (e) => {
  const b = e.target.closest('button[data-i]');
  if (!b) return;
  menuLight(b);
  if (!flies()) return;
  // Resting on a row with more opens its list; moving on to another row closes it, after a
  // moment, so a pointer on its way across to the list does not lose it.
  if (b.hasAttribute('aria-haspopup')) { clearTimeout(flyTimer); if (flyFrom !== b) flyTimer = setTimeout(() => flyOpen(b), 120); }
  else if (b !== flyFrom) flyClose();
});
menu.addEventListener('pointerleave', () => { const f = document.activeElement; menuLight(menu.contains(f) && f.matches('button[data-i]:focus-visible') ? f : null); });
menu.addEventListener('focusin', (e) => { if (e.target.matches('button[data-i]:focus-visible')) menuLight(e.target); });
menu.addEventListener('keydown', (e) => {
  if (menu.querySelector('form')) { if (e.key === 'Escape') { e.preventDefault(); closeMenu(); } return; }
  if (menu.querySelector('.places') && e.key === 'Escape') { e.preventDefault(); closeMenu(); return; }
  const bs = $$('button', menu);
  // The icons to pick from stand in rows of six: up and down go a row on, left and right one icon.
  const cell = menu.querySelector('.icon-grid') && /^Arrow/.test(e.key) && bs.indexOf(document.activeElement);
  if (cell !== null && cell !== false) {
    e.preventDefault();
    const last = bs.length - 1, to = cell < 0 ? 0 : cell + { ArrowRight: 1, ArrowLeft: -1, ArrowDown: cell === last ? 1 : 6, ArrowUp: -6 }[e.key];
    return bs[to > last ? (cell === last ? 0 : last) : to < 0 ? last : to].focus();
  }
  if (!bs.length) { if (e.key === 'Tab') { e.preventDefault(); closeMenu(); } return; }
  const i = bs.indexOf(document.activeElement);
  const go = (k) => { e.preventDefault(); bs[(k + bs.length) % bs.length].focus(); };
  // Opened with the pointer, no row has the focus yet: the keys go on from the one it lit, else from the first or last.
  const from = i >= 0 ? i : bs.findIndex((b) => b.classList.contains('lit'));
  if (e.key === 'ArrowDown') go(from + 1);
  if (e.key === 'ArrowUp') go(from < 0 ? -1 : from - 1);
  if (e.key === 'Home') go(0);
  if (e.key === 'End') go(bs.length - 1);
  if (e.key === 'ArrowRight' && bs[i]?.hasAttribute('aria-haspopup')) { e.preventDefault(); if (flies()) flyOpen(bs[i], true); else bs[i].click(); }
  if (e.key === 'ArrowLeft' && menu.querySelector('button.back')) { e.preventDefault(); menu.querySelector('button.back').click(); }
  if (e.key === 'Tab') { e.preventDefault(); closeMenu(); }
});
document.addEventListener('pointerdown', (e) => { if (!menu.hidden && !menu.contains(e.target) && !fly.contains(e.target)) closeMenu(); }, true);
window.addEventListener('blur', closeMenu);
$('#view').addEventListener('scroll', closeMenu, { passive: true });
/** A table header turns solid only while it is stuck to the top of the page. */
function markStuck() {
  const v = $('#view'), top = v.getBoundingClientRect().top;
  for (const h of $$('.thead', v)) h.classList.toggle('stuck', v.scrollTop > 0 && h.getBoundingClientRect().top - top < 1);
}
$('#view').addEventListener('scroll', () => requestAnimationFrame(markStuck), { passive: true });
// A page that slides in is not at its place yet when it is drawn (back to a spot down a list).
$('#view').addEventListener('animationend', (e) => { if (e.target.matches('.view-page')) markStuck(); });

document.addEventListener('contextmenu', (e) => {
  const row = e.target.closest('.tr[data-id], .tr[data-web], .tr.missing, .mrow[data-id]');
  const tileSong = !row && e.target.closest('.tile[data-song]');
  if (!row && !tileSong) return;
  e.preventDefault();
  if (phone() && e.isTrusted) haptic('long');
  menuOn(row || tileSong);
  queueMicrotask(() => { if (menu.hidden) menuOn(null); });
  // Songs not in the library yet: catalogue and search rows, and missing rows of playlists.
  if (row && !row.dataset.id) return row.dataset.web ? foundMenu(WEB.songs.get(row.dataset.web), e.clientX, e.clientY, row) : wantMenu(row, e.clientX, e.clientY);
  trackMenu(row || { dataset: { id: tileSong.dataset.song }, matches: () => false }, e.clientX, e.clientY);
});

/* The playing song's own menu from its cover (December 2026: add it to a playlist and so on
   from the cover): the side panel's, the full view's and the player bar's, like a row's. */
document.addEventListener('contextmenu', (e) => {
  const at = e.target.closest?.('.side-cover, #npCover, .np-art, .np-speed, #pCoverBtn');
  const t = at && current();
  if (!t) return;
  e.preventDefault();
  if (phone() && e.isTrusted) haptic('long');
  trackMenu(playingRow(t), e.clientX, e.clientY);
});

/* A playlist's own menu, from a right click on it in the library or on its tile (December
   2026: deleting one should not need its page). */
document.addEventListener('contextmenu', (e) => {
  const a = e.target.closest('a[href^="#/playlist/"]');
  if (!a || e.target.closest('.tr:not(.go), .mrow')) return;
  const pl = S.playlists.find((x) => '#/playlist/' + x.id === a.getAttribute('href'));
  if (!pl) return;
  e.preventDefault();
  if (phone() && e.isTrusted) haptic('long');
  const ids = resolve(pl).filter((r) => r.track).map((r) => r.track.id);
  const ctx = { name: pl.name, key: 'playlist:' + pl.id };
  const items = [];
  if (ids.length) items.push(...listItems({ kind: T.kindPlaylist, ids, play: () => playQueue(ids, 0, ctx, true) }), '-');
  const keepPl = keepItems(ids.map((id) => S.byId.get(id)).filter(Boolean), 'playlist:' + pl.id, pl.name);
  if (keepPl.length) items.push(...keepPl, '-');
  items.push({ label: T.deletePlaylist, icon: 'trash', danger: true, run: () => deletePlaylist(pl.id) });
  openMenu(e.clientX, e.clientY, items);
});
/* An album in the library, from its tile or row. */
document.addEventListener('contextmenu', (e) => {
  const a = e.target.closest('a[href^="#/album/"]');
  if (!a || e.defaultPrevented || e.target.closest('.tr:not(.go), .mrow, .np, #side, .p-now')) return;
  const key = decodeURIComponent(a.getAttribute('href').slice(8));
  const al = albums().find((x) => x.key === key);
  if (!al?.tracks.length) return;
  e.preventDefault();
  if (phone() && e.isTrusted) haptic('long');
  const ids = al.tracks.map((t) => t.id), ctx = { name: al.name, key: 'album:' + al.key };
  openMenu(e.clientX, e.clientY, [
    ...listItems({ kind: T.kindAlbum, ids, titles: al.tracks, play: () => playQueue(ids, 0, ctx, true) }),
    '-',
    ...(al.artist ? artistItems(al.artist) : []),
    { label: T.goAlbum, icon: 'album', run: () => { location.hash = a.getAttribute('href'); } },
    ...(keepItems(al.tracks, 'album:' + al.key).length ? ['-', ...keepItems(al.tracks, 'album:' + al.key, al.name)] : []),
  ]);
});
/* What gestures and keys do (contracts/gestures.json): each action once, for the song under the finger
   (a row) or the one that plays. target: the part it happened on; info: { trigger, event, step }. */
const actionFor = (trigger) => actionOf(PK?.packs, appContract(), trigger);
const songAt = (target) => S.byId.get(target?.closest?.('.tr[data-id]')?.dataset.id) || current();
/** Where a menu opens: under the pointer, or in the middle of the part for a key. */
function pointOf(target, info) {
  if (info?.event?.clientX) return [info.event.clientX, info.event.clientY];
  const b = (target?.getBoundingClientRect ? target : $('#player')).getBoundingClientRect();
  return [b.x + b.width / 2, b.y + b.height / 2];
}
let skipped = -1e9; // when the wheel last turned over the skipping part
const louder = (by) => setVolume(volNow() + by, true);
/** The speed a step up or down from a key or the wheel. It says so where its slider is not in sight, and turns the sliders on if they were off: nothing plays at a speed that has no control. */
function faster(steps) {
  const t = current();
  if (!t || remote()) return;
  const from = SPEED.of(t.id); // what is heard, before the switch gives the song another
  if (!SPEED.now.shown) SPEED.use('shown', true);
  SPEED.set(t.id, from + steps * .05);
  if (np.hidden || !speedShows()) toast(`${w('speed')} ${speedLabel(SPEED.of(t.id))}`);
}
function seekBy(sec) {
  if (remote()) return seekThere(Math.max(0, Math.min(playDur(), playPos() + sec)));
  if (audio.duration) { audio.currentTime = Math.max(0, Math.min(audio.duration - .5, audio.currentTime + sec)); paintSeek(); }
}
/** The song on the cover is liked with the burst over it; liking it again changes nothing. */
function likeCover(t) {
  if (!hearted(t.id)) toggleLike(t.id, $(`#npLike[data-like="${t.id}"]`));
  const b = $('.np-burst');
  b.classList.remove('go');
  void b.offsetWidth;
  b.classList.add('go');
}
function playlistsFor(t, x, y) {
  if (!t.web) return openMenu(x, y, [{ head: T.addTo }, ...addToItems(null, (p) => addToPlaylist(p.id, t), () => newPlaylist(t))[0].sub()]);
  const f = foundOf(t), it = { title: f.title, artist: f.artist, album: f.album, seconds: f.duration };
  openMenu(x, y, [{ head: T.addTo }, ...addToItems(null, (p) => addMissing(p, it, f), () => newPlaylist(null, { it, x: f }))[0].sub()]);
}
const ACTIONS = {
  play: () => toggle(),
  next: () => next(),
  previous: () => prev(),
  back10: () => seekBy(-10),
  forward10: () => seekBy(10),
  volume: (el, { step = 1 }) => louder(step * .05),
  louder: () => louder(.05),
  quieter: () => louder(-.05),
  speed: (el, { step = 1 }) => faster(step),
  faster: () => faster(1),
  slower: () => faster(-1),
  // One turn of the wheel is one song, however many steps it says.
  skip(el, { step = -1, event }) {
    const at = event?.timeStamp ?? performance.now();
    if (at - skipped > 300) step < 0 ? next() : prev();
    skipped = at;
  },
  seek: (el, { step = 1 }) => seekBy(step * 5),
  mute: () => mute(),
  like(el, { trigger }) { const t = songAt(el); if (t) trigger.startsWith('cover.') ? likeCover(t) : toggleLike(t.id); },
  shuffle: () => command('shuffle'),
  repeat: () => command('repeat'),
  playNext(el) { const t = songAt(el); if (t) playNext(t.id); },
  queue(el) { const t = songAt(el); if (t) addToQueue(t.id); },
  playlist(el, info) { const t = songAt(el); if (t) playlistsFor(t, ...pointOf(el, info)); },
  radio(el) { const t = songAt(el); if (t) startRadio(t); },
  menu(el, info) { const t = songAt(el); if (t) trackMenu(playingRow(t, t === current() && !el?.closest?.('.tr')), ...pointOf(el, info)); },
  open: () => { if (current()) openNp($('#pCoverBtn')); },
  panel: () => command('panel-np'),
  search: () => openSearch(),
  home: () => { location.hash = '#/'; },
  // The library is a page when it is not beside the others; beside them, it takes the focus.
  library: () => { if (phone() || libHidden()) location.hash = '#/library'; else $('#lib .lib-list :is(a, button)')?.focus(); },
};
/* What the slots show a module and what it may do there (contracts/slots.json, slots.js): the song that
   plays and where it is, the tabs, the words over the library. Never the library itself. */
const COVER = { key: null, text: '' }; // the playing cover as text, made only while a module shows
function nowState() {
  const t = current(), url = t && pictureUrl(t, 480);
  if (COVER.key !== url) {
    Object.assign(COVER, { key: url, text: '' });
    coverText(url).then((text) => { if (COVER.key === url) { COVER.text = text; SLOTS.soon(); } });
  }
  return { song: songFor(t, COVER.text), playing: isPlaying(), position: playPos() || 0, duration: playDur() || 0, liked: !!t && hearted(t.id), shuffle: !!S.shuffle, repeat: !!S.repeat, volume: volNow(), next: nextFor(S.queue.slice(S.qi + 1, S.qi + 11).map((id) => S.byId.get(id))) };
}
/** The full player's, with its two sliders while they are there. */
const fullState = () => ({ ...nowState(), speed: speedShows() ? SPEED.of(current()?.id) : null, reverb: speedShows() && FXS.reverbs ? SPEED.reverbOf(current()?.id) : null });
const nowActions = {
  play: () => { if (!isPlaying()) toggle(); },
  pause: () => { if (isPlaying()) toggle(); },
  next, previous: prev,
  seek: ({ to }) => { if (remote()) seekThere(Math.min(to, playDur())); else if (audio.duration) { audio.currentTime = Math.min(to, audio.duration - .5); paintSeek(); } },
  volume: ({ to }) => setVolume(to, true),
  like: () => ACTIONS.like(null, { trigger: 'slot' }),
  shuffle: ACTIONS.shuffle, repeat: ACTIONS.repeat,
};
function startSlots() {
  const go = { home: '#/', search: '#/search', library: '#/library' };
  const open = ({ id }) => { if (id === 'settings') command('settings'); else if (go[id]) location.hash = go[id]; };
  SLOTS = createSlots({
    UI: window.StillUI, packs: PK?.packs,
    // The kit is imported by another module here, so it cannot see its own address.
    frame: new URL('vendor/still/slot-frame.html', location.href).href,
    back: () => { renderSide(); placeSideLight(); fitHero(); },
    states: {
      'still-music.tabs': () => TABS.state,
      'still-music.player': nowState, 'still-music.full': fullState, 'still-music.panel': nowState,
      'still-music.library': () => ({ open: ['home', 'search'].find((k) => k === libAt(location.hash || '#/')) || 'none', filters: libFilters().map(([id, title]) => ({ id, title })), filter: S.filter || '', sorts: SORTS.map((id) => ({ id, title: sortWord(id) })), sort: libSort(), narrow: libMini() }),
    },
    actions: {
      'still-music.tabs': { open },
      'still-music.player': { ...nowActions, open: ACTIONS.open, panel: ACTIONS.panel },
      'still-music.full': { ...nowActions, speed: ({ to }) => { if (speedShows()) SPEED.set(current()?.id, to); }, reverb: ({ to }) => { if (speedShows()) SPEED.setReverb(current()?.id, to); }, close: () => closeNp() },
      'still-music.panel': { ...nowActions, open: ACTIONS.open, close: () => command('panel-close') },
      'still-music.library': { open, filter: ({ id }) => { if (libShows(id)) setFilter(id); }, sort: ({ id }) => setSort(id) },
    },
  });
  SLOTS.set('still-music.tabs', $('#tabbar'), TABS.own);
  SLOTS.set('still-music.player', $('#player'));
  SLOTS.set('still-music.full', $('#npBody'));
  SLOTS.set('still-music.panel', $('#side'));
  SLOTS.set('still-music.library', $('#libTop'));
  setInterval(() => { if (isPlaying() && !barsResting()) SLOTS.soon(); }, 1000); // what cannot be seen waits
}
function lessItem(id, artist) {
  if (rec.enabled && rec.profile.blocked(id)) return [];
  return [{ label: REC.less, icon: 'less-like-this', run() {
    // Without learning there is nothing to steer: the toast offers to turn it on, then it counts.
    if (!rec.enabled) return toast(REC.lessOff, { label: REC.turnOn, run() { rec.configure('enabled', true); lessItem(id, artist)[0]?.run(); } });
    const undo = rec.profile.record('less', id, { artist });
    touch('less', id);
    rec.refresh();
    if (['', '#/', '#/home'].includes(location.hash)) render();
    toast(REC.fewer, { label:T.undo, run() { undo?.(); untouch('less', id); rec.refresh(); } });
  } }];
}
/** What stands for the row when the playing song's menu opens from its cover: no list around it. */
const playingRow = (t, playing = true) => ({ dataset: { id: t.id }, matches: () => false, closest: () => null, playing });
function trackMenu(row, x, y) {
  const t = S.byId.get(row.dataset.id);
  if (!t) return;
  note('asked', t.id);
  if (t.web) return foundMenu(foundOf(t), x, y, row); // a preview in the queue
  const here = (location.hash.match(/^#\/playlist\/(.+)$/) || [])[1];
  const inList = here && row.matches('.tr');
  const items = [
    { label: T.playNext, icon: 'play-next', run: () => playNext(t.id) },
    { label: T.addQueue, icon: 'add-to-queue', run: () => addToQueue(t.id) },
    ...quickAdd(row, t, (p) => addToPlaylist(p.id, t)),
    ...lessItem(t.id, t.artist),
    ...(t.v ? [{ label: T.startRadio, icon: 'radio', run: () => startRadio(t) }] : []),
    { label: isLiked(t.id) ? T.unlike : T.like, icon: isLiked(t.id) ? 'gem-filled' : 'gem', run: () => toggleLike(t.id) },
    '-',
    ...artistItems(t.artist),
    { label: T.goAlbum, icon: 'album', run: () => { location.hash = albumHref(t); } },
    '-',
    ...addToItems(here, (p) => addToPlaylist(p.id, t), () => newPlaylist(t)),
  ];
  const idx = Number(row.dataset?.idx), entry = inList && S.playlists.find((p) => p.id === here)?.items[idx];
  if (entry) items.push('-', { label: T.removeFrom, icon: 'close', run: () => removeFromPlaylist(here, entry, idx) });
  // Where it is, and keeping it here (docs/song-places.md).
  items.push('-', ...(home.connected || t.home ? [{ label: KEEP.where, icon: 'devices', run: () => openPlaces(t, x, y) }] : []), ...keepItems([t]));
  if (t.path) items.push({ label: T.showFile, icon: 'folder', run: () => DESK.showInFolder(t.path) });
  if (items.at(-1) === '-') items.pop();
  items.push('-',
    ...(t.web ? [] : [SS.menuItem(t, () => songSound(t, x, y))]),
    ...(row.playing ? speedItem() : []),
    // Details are for your own files; a song from a music source comes with its own (December 2026).
    ...(sidOf(t) || t.yt ? [] : [{ label: T.editDetails, icon: 'edit', run: () => editSong(t, x, y) }]),
    { label: isArchived(t.id) ? T.unarchive : T.archive, icon: isArchived(t.id) ? 'unarchive' : 'archive', run: () => setArchived(t, !isArchived(t.id)) },
    { label: T.deleteSong, icon: 'trash', danger: true, run: () => deleteSong(t) });
  openMenu(x, y, items);
}
/** Go to artist, one entry per artist, each with the artist's picture once it is known. */
function artistItems(artist) {
  const names = splitArtists(artist).length ? splitArtists(artist) : [T.unknownArtist];
  askFaces(names.filter((n) => n !== T.unknownArtist));
  return names.map((n) => ({ label: names.length > 1 ? n : T.goArtist, lead: faceSlot(n), run: () => { location.hash = '#/artist/' + encodeURIComponent(n); } }));
}
/** An artist's picture from what the device keeps: the faces asked for shelves, or their page. */
const faceOf = (n) => FACES.get(n)?.image || CAT.data.get('artist:' + n)?.image || null;
const faceImg = (url) => `<img src="${esc(url.replace(/=w\d+-h\d+(-l90-rj)?$/, '=w96-h96$1'))}" alt="" decoding="async">`;
// A fixed slot, so a picture arriving while the menu is open swaps in without moving anything.
const faceSlot = (n) => (faceOf(n) ? `<span class="face">${faceImg(faceOf(n))}</span>` : `<span class="face none" data-face="${esc(n)}">${icon('artist')}</span>`);
// A picture that does not load (offline) leaves the glyph, never a broken image.
menu.addEventListener('error', (e) => {
  const slot = e.target.parentElement;
  if (e.target.tagName !== 'IMG' || !slot?.classList.contains('face')) return;
  slot.classList.add('none');
  slot.innerHTML = icon('artist');
}, true);
const FACE_ASKED = new Set();
/** Pictures not kept yet are asked for once, quietly, and land in the open menu. */
function askFaces(names) {
  const ask = names.filter((n) => !faceOf(n) && !FACES.has(n) && !FACE_ASKED.has(n)).slice(0, 16);
  if (!ask.length || !home.connected) return;
  for (const n of ask) FACE_ASKED.add(n);
  home.call('/api/web/faces?names=' + encodeURIComponent(ask.join('|'))).then((r) => {
    const got = r?.faces || [];
    ask.forEach((n, i) => FACES.set(n, got[i] ? { id: got[i].id, image: got[i].image } : null));
    store.set('faces', Object.fromEntries([...FACES].slice(-600)));
    for (const el of menu.querySelectorAll('.face.none[data-face]')) {
      const url = faceOf(el.dataset.face);
      if (!url) continue;
      el.classList.remove('none');
      el.innerHTML = faceImg(url);
    }
  }, () => { for (const n of ask) FACE_ASKED.delete(n); });
}
/** "Add to <the playlist open in the view>", right under Play next: not on that playlist's
    own rows, and not when the song is in it already. `song`: a kept song, found song or item. */
function quickAdd(row, song, add) {
  const here = (location.hash.match(/^#\/playlist\/(.+)$/) || [])[1];
  const pl = here && S.playlists.find((p) => p.id === here);
  if (!pl || row?.closest?.('#view')) return [];
  const key = matchKey(song.title, song.artist);
  if (resolve(pl).some((r) => (song.id && r.track?.id === song.id) || matchKey(r.item.title, r.item.artist) === key)) return [];
  return [{ label: T.addToList(pl.name), cov: listCover(pl, 'xs'), run: () => add(pl) }];
}
/** Add to playlist: one row that opens every playlist (with the cover the library shows for it), then New playlist. */
const addToItems = (here, add, make) => [{ label: T.addTo, icon: 'playlist', sub: () => [
  ...S.playlists.filter((p) => p.id !== here).map((p) => ({ label: p.name, cov: listCover(p, 'xs'), run: () => add(p) })),
  { label: T.newPlaylist, icon: 'plus', run: make },
] }];
/** A preview's found song (the catalogue entry it was played from). */
function foundOf(t) {
  const sid = sidOf(t);
  if (!WEB.songs.has(sid)) WEB.songs.set(sid, { id: sid, prefix: t.id.slice(0, t.id.indexOf(':')), ...(t.source ? { source: t.source } : {}), title: t.title, artist: t.artist, album: t.album, duration: t.duration });
  return WEB.songs.get(sid);
}
/** A song not in the library yet (album and artist pages, search, a preview in the queue):
    the song menu's entries that make sense before it is kept. Adding it to a playlist gets it. */
function foundMenu(x, px, py, row) {
  if (!x) return;
  const here = (location.hash.match(/^#\/playlist\/(.+)$/) || [])[1];
  const it = { title: x.title, artist: x.artist, album: x.album, seconds: x.duration };
  const items = [
    { label: T.playNext, icon: 'play-next', run: () => playNext(previewOf(x).id) },
    { label: T.addQueue, icon: 'add-to-queue', run: () => addToQueue(previewOf(x).id) },
    ...lessItem(foundId(x), x.artist),
    ...quickAdd(row, { title: x.title, artist: x.artist }, (p) => addMissing(p, it, x)),
    { label: hearted(foundId(x)) ? T.unlike : T.like, icon: hearted(foundId(x)) ? 'gem-filled' : 'gem', run: () => toggleLike(foundId(x)) },
    ...(canSave() && !WEB.getting.has(x.id) ? [{ label: T.getSong, icon: 'get', run: () => getSong(x.id) }] : []),
    '-',
    ...artistItems(x.artist),
    ...(x.albumId ? [{ label: T.goAlbum, icon: 'album', run: () => { location.hash = '#/release/' + x.albumId; } }] : []),
    '-',
    ...addToItems(here, (p) => addMissing(p, it, x), () => newPlaylist(null, { it, x })),
    ...(row?.playing && speedItem().length ? ['-', ...speedItem()] : []),
  ];
  openMenu(px, py, items);
}
/** A missing row: a playlist's song not in the library, or one on the Wanted page. */
function wantMenu(row, x, y) {
  const here = (location.hash.match(/^#\/playlist\/(.+)$/) || [])[1];
  const idx = [...row.parentElement.children].indexOf(row);
  const pl = here && S.playlists.find((p) => p.id === here);
  const it = pl ? pl.items[idx] : location.hash === '#/wanted' ? missingAll()[idx]?.item : null;
  if (!it) return;
  const copy = { ...it };
  delete copy.trackId;
  const items = [
    ...(home.connected && !WEB.getting.has(wantKey(it)) ? [{ label: T.getSong, icon: 'get', run: () => getWanted(it) }, '-'] : []),
    ...artistItems(it.artist),
    '-',
    ...addToItems(here, (p) => addMissing(p, copy), () => newPlaylist(null, { it: copy })),
  ];
  if (pl) items.push('-', { label: T.removeFrom, icon: 'close', run: () => removeFromPlaylist(here, it, idx) });
  openMenu(x, y, items);
}

/** Right after the playing song. `tok`: the place's token when another device sent it (then no toast). */
function playNext(id, tok) {
  if (current()) noteQueue(id);
  if (!current()) return playQueue([id], 0, null);
  note('queued', id, 'next');
  join(id);
  const slot = qInsert(S.qi + 1, id, tok);
  PLAN.mine.add(slot);
  if (S.autoFrom !== Infinity) S.autoFrom++;
  updateNow();
  if (!tok) { queueToast(id, T.queued, 'play-next', () => unqueue(id, entries().indexOf(slot))); moodSoon(); }
}
/** Takes back a song just queued, if it has not played yet. */
function unqueue(id, at) {
  if (at <= S.qi || S.queue[at] !== id) return;
  note('unqueued', id);
  qRemove(at);
  if (S.autoFrom !== Infinity && at < S.autoFrom) S.autoFrom--;
  updateNow();
}
/** At the end of the queue you made, before any autoplay songs (never before the playing song). */
function addToQueue(id, tok) {
  if (!current()) return playQueue([id], 0, null);
  noteQueue(id);
  note('queued', id, 'last');
  join(id);
  const slot = qInsert(Math.max(S.qi + 1, Math.min(S.autoFrom, S.queue.length)), id, tok);
  PLAN.mine.add(slot);
  if (S.autoFrom !== Infinity) S.autoFrom++;
  updateNow();
  if (!tok) { queueToast(id, T.addedQueue, 'add-to-queue', () => unqueue(id, entries().indexOf(slot))); moodSoon(); }
}
const itemOf = (t) => ({ title: t.title, artist: t.artist, album: t.album, seconds: t.duration, trackId: t.id });

async function savePlaylist(pl) {
  pl.updated = Date.now();
  await putAll('playlists', [pl]);
  soonSync();
  await load();
  render();
}
async function addToPlaylist(id, t) {
  const pl = S.playlists.find((p) => p.id === id);
  pl.items.push(itemOf(t));
  const undoSave = noteSave(t.id, id);
  try { await savePlaylist(pl); } catch (err) { undoSave?.(); throw err; }
  listToast(pl, T.addedTo(pl.name), () => { undoSave?.(); unaddFrom(id, (x) => x.trackId === t.id); });
}
/** A song not kept yet takes its place at once (a missing row) and is fetched at home. */
async function addMissing(pl, it, x) {
  const item = { ...it };
  pl.items.push(item);
  if (x) noteSave(foundId(x), pl.id);
  if (home.connected) fetchInto(pl, item, x);
  await savePlaylist(pl);
  listToast(pl, (home.connected ? T.addedGetting : T.addedTo)(pl.name), () => unaddFrom(pl.id, (x) => !x.trackId && x.title === item.title && x.artist === item.artist));
}
/** Gets a playlist's missing song (`x`: the found song it came from, else matched like any
    wanted song); once it lands every place that wants it links to it. A failure leaves the
    missing row with its arrow. */
function fetchInto(pl, it, x) {
  const key = wantKey(it);
  if (WEB.getting.has(key)) return;
  let done;
  if (x) {
    // Held under the wanted key too, so the playlist's row shows it coming in.
    const job = {};
    WEB.getting.set(key, job);
    done = job.done = getSong(x.id, { quiet: true }).then(async (t) => {
      WEB.getting.delete(key);
      if (t) await linkWanted(it, t); else render();
      return t;
    });
  } else done = getWanted(it, { quiet: true });
  done.then((t) => {
    if (t) return;
    const now = S.playlists.find((p) => p.id === pl.id) || pl; // named meanwhile, perhaps
    listToast(now, T.getFailedIn(it.title, now.name));
  });
}
/** A toast about a playlist: its cover at the left, its name brighter. Unless the playlist is open,
    the toast itself opens it (December 2026, as on the phone); its button is Undo when there
    is one to give, else Open. */
function listToast(pl, msg, undo = null) {
  const there = location.hash === '#/playlist/' + pl.id;
  const go = there ? null : () => { location.hash = '#/playlist/' + pl.id; };
  const action = undo ? { label: T.undo, run: undo } : go ? { label: T.openList, run: go } : null;
  toast(msg, action, { cover: listCover(pl, 'xs'), bold: pl.name, open: go, openLabel: T.openThisList });
}
/** Takes back the last copy of a song just added to a playlist (the toast's Undo). */
async function unaddFrom(id, same) {
  const pl = S.playlists.find((p) => p.id === id);
  const at = pl ? pl.items.findLastIndex(same) : -1;
  if (at < 0) return;
  pl.items.splice(at, 1);
  await savePlaylist(pl);
}
/** Where a playlist's entry stands now, `idx` when its menu opened: a sync meanwhile may have brought a new
    list, longer or shorter. Of two copies of a song it is the nearer one. */
function entryAt(items, x, idx) {
  const same = (y) => y === x || (x.trackId && y.trackId ? x.trackId === y.trackId : x.title === y.title && x.artist === y.artist);
  return items.reduce((at, y, i) => (same(y) && (at < 0 || Math.abs(i - idx) < Math.abs(at - idx)) ? i : at), -1);
}
async function removeFromPlaylist(id, entry, idx) {
  const pl = S.playlists.find((p) => p.id === id);
  const at = pl ? entryAt(pl.items, entry, idx) : -1;
  if (at < 0) return;
  const [gone] = pl.items.splice(at, 1);
  await savePlaylist(pl);
  listToast(pl, T.removedFrom(pl.name), async () => {
    const now = S.playlists.find((p) => p.id === id);
    if (!now) return;
    now.items.splice(Math.min(at, now.items.length), 0, gone);
    await savePlaylist(now);
  });
}
const libRow = (id) => $(`#lib .li[href="#/playlist/${CSS.escape(id)}"]`);
/** A library row folds shut (deleting) or opens again (Undo), on Still's curve. */
function foldRow(el, open) {
  if (!el || still.matches) return Promise.resolve();
  const h = el.offsetHeight;
  const shut = { height: '0px', opacity: 0, transform: 'scale(.94)', paddingTop: '0px', paddingBottom: '0px', marginTop: '0px', marginBottom: '0px' };
  const full = { height: h + 'px', opacity: 1, transform: 'none' };
  el.style.overflow = 'hidden';
  const a = el.animate(open ? [shut, full] : [full, shut], { duration: open ? 320 : 260, easing: 'cubic-bezier(.23, 1, .32, 1)' });
  return a.finished.catch(() => {}).finally(() => { el.style.overflow = ''; });
}
async function deletePlaylist(id) {
  const pl = S.playlists.find((p) => p.id === id);
  if (!pl) return;
  const cov = listCover(pl, 'xs');
  await foldRow(libRow(id), false);
  await remove('playlists', id);
  deadLists[id] = Date.now();
  store.set('dead-lists', deadLists);
  soonSync();
  await load();
  toast(pl.name, { label: T.undo, async run() {
    delete deadLists[id];
    store.set('dead-lists', deadLists);
    await savePlaylist(pl);
    foldRow(libRow(id), true);
  } }, { cover: cov, bold: pl.name, badge: 'trash', sub: T.playlistDeleted });
  if (location.hash === '#/playlist/' + id) location.hash = '#/';
  else render();
}
async function newPlaylist(t, want) {
  const n = S.playlists.filter((p) => p.source === 'Still Music').length + 1;
  const pl = { id: uid(), name: T.playlistName(n), source: 'Still Music', items: want ? [{ ...want.it }] : t ? [itemOf(t)] : [], created: Date.now() };
  if (t || want?.x) noteSave(t?.id || foundId(want.x), pl.id);
  if (want && home.connected) fetchInto(pl, pl.items[0], want.x);
  await putAll('playlists', [pl]);
  soonSync();
  await load();
  location.hash = '#/playlist/' + pl.id;
  // Straight into naming it.
  requestAnimationFrame(() => {
    const h = $('[data-rename]');
    if (!h) return;
    h.focus();
    getSelection().selectAllChildren(h);
  });
}
document.addEventListener('focusout', async (e) => {
  const h = e.target.closest?.('[data-rename]');
  if (!h) return;
  const pl = S.playlists.find((p) => p.id === h.dataset.rename);
  const name = h.textContent.trim();
  if (!pl || !name || name === pl.name) { h.textContent = pl?.name || ''; return; }
  pl.name = name;
  await savePlaylist(pl);
});

/* -------------------------------------------------------------- start up */

if (DESK) {
  S.downloads = await DESK.scanDownloads();
  // Still's window controls, markup as in still-window.js / Still Player.
  // The restore state's back corner is the back stroke of the shared
  // window-restore icon, drawn alone so it can slide in on its own.
  const ctl = $('.top-controls');
  ctl.insertAdjacentHTML('beforeend', `
    <button class="top-control minimize-control" type="button" data-win="minimize" aria-label="${esc(T.minimize)}"><svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true"><use href="#i-window-minimize"/></svg></button>
    <button class="top-control maximize-control" type="button" data-win="maximize" aria-label="${esc(T.maximize)}"><svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true"><path class="restore-back" d="M9.5 6.5h6.3a1.7 1.7 0 0 1 1.7 1.7v6.3"/><use class="maximize-front" href="#i-window-maximize"/></svg></button>
    <button class="top-control close-control danger" type="button" data-win="close" aria-label="${esc(T.close)}"><svg class="control-icon" viewBox="0 0 24 24" aria-hidden="true"><use href="#i-window-close"/></svg></button>`);
  ctl.addEventListener('click', (e) => { const b = e.target.closest('[data-win]'); if (b) DESK[b.dataset.win](); });
  const setWin = (st) => ctl.querySelector('.maximize-control').classList.toggle('restore', st.maximized || st.fullscreen);
  DESK.onWindowState(setWin);
  DESK.windowState().then(setWin);
  // Double-click on the empty top band maximizes, like a title bar.
  $('.top').addEventListener('dblclick', (e) => { if (!e.target.closest('a, button, input, label')) DESK.maximize(); });
}

/* ----------------------------------------------------------------- seams */
// The edges between the panels are Still's tile seam: grab one to resize.
// Pulled narrow, the library snaps to a rail of covers. Double-click a seam
// to snap it: library to the rail and back, side panel to its default width.
const LIB = { min: 220, max: 520, mini: 88, snap: 168 };
/* Pulled narrower than snap, the side panel closes; from the window's right
   edge (its seam stays there, closed) pulled past snap, it opens again. */
const SIDE = { min: 308, max: 600, snap: 220 };
const VIEW_MIN = 420;
/* Portrait: the side panel is a dock under the view (its seam drags its
   height) and the library starts as the rail. Each shape remembers its own
   library width; the dock its height. */
const DOCK = { min: 280, viewMin: 360 };
const libKeys = (tall) => (tall ? ['lib-w-tall', 'lib-was-tall'] : ['lib-w', 'lib-was']);
const libOf = (tall) => { const [w, was] = libKeys(tall); return { lib: store.get(w, (store.chosen('library.covers') ?? tall) ? 'mini' : null), libWas: store.get(was, null) }; };
const size = { tall: isTall(), ...libOf(isTall()), side: store.get('side-w', null), dock: store.get('dock-h', null) };

const cssPx = (name) => parseFloat(getComputedStyle($('#app')).getPropertyValue(name)) || 0;
const libWidth = () => (libHidden() ? 0 : libMini() ? LIB.mini : cssPx('--lib-w'));
// Which way a panel grows when its edge is pulled: the library's to the right, the side panel's to the left, unless they changed sides.
const grows = (lib) => (lib ? (LAYOUT.places.libSide === 'right' ? -1 : 1) : LAYOUT.places.playing === 'left' ? 1 : -1);
const sideWidth = () => size.side || (innerWidth <= 1180 ? 316 : 356);
/** Base in a window too small for library, page and panel together: the library is its rail until the panel closes. */
const libTight = () => baseDesk() && sideOpen() && !size.tall && innerWidth - 16 - (size.lib || (innerWidth <= 1180 ? 272 : 320)) - sideWidth() < VIEW_MIN;
const room = (other) => $('#app').clientWidth - 16 - other - VIEW_MIN;
// A height kept from a taller window counts as what the dock really has now.
const dockHeight = () => (size.dock ? Math.min(size.dock, dockRoom()) : $('#side').offsetHeight + 8);
const dockRoom = () => innerHeight - cssPx('--top-h') - cssPx('--player-h') - DOCK.viewMin;

function applySizes() {
  const st = $('#app').style;
  if (size.lib || libMini()) st.setProperty('--lib-w', (size.lib === 'mini' || libMini() ? LIB.mini : size.lib) + 'px');
  else st.removeProperty('--lib-w');
  if (size.side) st.setProperty('--side-open-w', size.side + 'px');
  else st.removeProperty('--side-open-w');
  if (size.dock) st.setProperty('--dock-open-h', size.dock + 'px');
  else st.removeProperty('--dock-open-h');
  $('#app').classList.toggle('tall', size.tall);
  $('#app').classList.toggle('lib-mini', libMini());
  $('.seam-side').setAttribute('aria-orientation', size.tall ? 'horizontal' : 'vertical');
  const set = (el, min, max, now, label) => {
    el.setAttribute('aria-valuemin', min); el.setAttribute('aria-valuemax', max);
    el.setAttribute('aria-valuenow', Math.round(now)); el.setAttribute('aria-label', label);
  };
  set($('.seam-lib'), LIB.mini, LIB.max, libWidth(), T.resizeLib);
  if (size.tall) set($('.seam-side'), DOCK.min, Math.round(dockRoom()), dockHeight(), T.resizeSide);
  else set($('.seam-side'), SIDE.min, SIDE.max, sideWidth(), T.resizeSide);
}
// Rail and list swap with motion even mid-drag; plain dragging follows the hand.
function snapMotion() {
  $('#app').classList.add('snapping');
  clearTimeout(snapMotion.t);
  snapMotion.t = setTimeout(() => $('#app').classList.remove('snapping'), 360);
}
/** The library's rail and back, whatever made it one. */
const foldLib = () => setLib(!libMini() ? 'mini' : size.lib === 'mini' ? size.libWas || null : size.lib);
/** The rail follows the room there is (libTight; without Base there is nothing to follow). */
function fitLib() {
  const tight = libTight();
  if (tight === !!fitLib.tight) return;
  fitLib.tight = tight;
  snapMotion();
  applySizes();
  paintLib();
  updateNow();
}
function setLib(w, animate = true) {
  // Asked for in full where there is no room for it: the panel makes way.
  if (w !== 'mini' && libTight()) setPanel(null);
  const was = size.lib;
  if (typeof w === 'number') w = Math.round(Math.max(LIB.min, Math.min(w, LIB.max, room(sideOpen() && !size.tall ? sideWidth() : 0))));
  if (w === was) return;
  const [kw, kwas] = libKeys(size.tall);
  if (w === 'mini' && was !== 'mini') { size.libWas = was; store.set(kwas, was); }
  size.lib = w;
  store.set(kw, w);
  const swap = (w === 'mini') !== (was === 'mini');
  if (swap && animate) snapMotion();
  applySizes();
  if (swap) { paintLib(); updateNow(); }
}
function setDock(h) {
  if (typeof h === 'number') h = Math.round(Math.max(DOCK.min, Math.min(h, dockRoom())));
  if (h === size.dock) return;
  size.dock = h;
  store.set('dock-h', h);
  applySizes();
}
/** The window crossed the portrait line (resized, or moved to an upright
    monitor): the panels take their places for that shape at once (the grid
    never animates), the library keeps that shape's width, and the side
    panel arrives at its new place (beside or under the view) like it opens. */
function fitWindow() {
  const tall = isTall();
  // Same shape, new height: the dock's seam reports the room it has now.
  if (tall === size.tall) { if (tall) applySizes(); return fitLib(); }
  const wasMini = size.lib === 'mini';
  Object.assign(size, { tall }, libOf(tall));
  S.panel = storedPanel();
  paintPlaces();
  if ((size.lib === 'mini') !== wasMini) snapMotion();
  applySizes();
  $('#app').classList.remove('side-open', 'side-closing', 'side-np');
  if ((size.lib === 'mini') !== wasMini) { paintLib(); updateNow(); }
  else renderSide();
  // Settings shows this shape's choices (library as covers only).
  if (location.hash.startsWith('#/settings')) render();
}
addEventListener('resize', fitWindow);
/** The side panel kept for this window's shape. The queue was a panel of its own before December 2026:
    it now opens inside now playing's card. */
function storedPanel() {
  const p = store.get(panelKey(), 'np');
  if (p !== 'queue') return p;
  store.set('side-queue', true);
  store.set(panelKey(), 'np');
  return 'np';
}
/** Opens the side panel on [panel] ('np', 'sound') or closes it (null), kept for this window's shape. */
function setPanel(panel) {
  S.panel = panel;
  store.set(panelKey(), panel);
  renderSide();
}
function setSide(w) {
  if (typeof w === 'number') w = Math.round(Math.max(SIDE.min, Math.min(w, SIDE.max, room(libWidth()))));
  if (w === size.side) return;
  size.side = w;
  store.set('side-w', w);
  applySizes();
}

for (const seam of $$('.seam')) {
  const lib = seam.dataset.seam === 'lib';
  let drag = null;
  seam.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || phone()) return;
    e.preventDefault();
    seam.setPointerCapture(e.pointerId);
    drag = { x: e.clientX, y: e.clientY, w: lib ? libWidth() : size.tall ? dockHeight() : sideOpen() ? sideWidth() : 0 };
    seam.classList.add('dragging');
    $('#app').classList.add('resizing');
  });
  seam.addEventListener('pointermove', (e) => {
    if (!drag) return;
    const dx = e.clientX - drag.x;
    if (!lib && size.tall) return setDock(drag.w - (e.clientY - drag.y));
    if (!lib) {
      const w = drag.w + dx * grows(false);
      if (w < SIDE.snap) return sideOpen() && setPanel(null);
      if (!sideOpen()) setPanel('np');
      return setSide(Math.max(w, SIDE.min));
    }
    const w = drag.w + dx * grows(true);
    setLib(w < LIB.snap ? 'mini' : Math.max(w, LIB.min));
  });
  const end = () => {
    if (!drag) return;
    drag = null;
    seam.classList.remove('dragging');
    $('#app').classList.remove('resizing');
  };
  seam.addEventListener('pointerup', end);
  seam.addEventListener('lostpointercapture', end);
  const snap = () => {
    if (lib) foldLib();
    else if (size.tall) setDock(null);
    else if (!sideOpen()) setPanel('np');
    else { snapMotion(); setSide(null); }
  };
  seam.addEventListener('dblclick', snap);
  seam.addEventListener('keydown', (e) => {
    const step = e.shiftKey ? 64 : 16;
    if (!lib && size.tall) {
      const d = { ArrowUp: 1, ArrowDown: -1 }[e.key];
      if (d) { e.preventDefault(); return setDock(dockHeight() + d * step); }
      if (e.key === 'Enter') { e.preventDefault(); return snap(); }
      return;
    }
    const cur = lib ? libWidth() : sideOpen() ? sideWidth() : 0;
    const dir = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
    let next;
    if (dir) next = cur + dir * step * grows(lib);
    else if (e.key === 'Home') next = lib ? LIB.mini : SIDE.min;
    else if (e.key === 'End') next = lib ? LIB.max : SIDE.max;
    else if (e.key === 'Enter') { e.preventDefault(); return snap(); }
    else return;
    e.preventDefault();
    // Closed, its seam at the window's edge: any step outward opens it.
    if (!lib && !sideOpen()) return next > cur && setPanel('np');
    if (!lib && next < SIDE.snap) return setPanel(null);
    if (!lib) return setSide(next);
    if (size.lib === 'mini' && next > LIB.mini) return setLib(LIB.min);
    setLib(next < LIB.min ? 'mini' : next);
  });
}
applySizes();

/* -------------------------------------------------------------- gestures */

/** The song a swipe would bring: next in the queue (or what autoplay or repeat would play), or the one before. */
function neighbour(dir) {
  if (!current()) return null;
  if (dir < 0) return S.qi > 0 ? S.byId.get(S.queue[S.qi - 1]) : null;
  const i = stillThere(S.qi + 1);
  if (i >= 0) return S.byId.get(S.queue[i]);
  if (S.repeat === 'all' && S.queue.length > 1) return S.byId.get(S.queue[stillThere(0)]);
  return autoplayPicks(1)[0] || null;
}
window.StillUI?.setHaptics(store.get('haptics', true));
// A pack's sounds (six moments, StillUI.sounds) never over music, here or on the device that plays.
window.StillUI?.sounds.quietWhen(() => decks.some((d) => !d.paused && !d.muted) || !!(remote() && C.session.playing));
// And while the computer is in Do Not Disturb or another app plays (still-quiet.mjs in the shell).
if (DESK?.quietWatch) window.StillUI?.sounds.quietFrom(DESK.quietWatch);
// The kit's toasts (Packs, Devices) stand clear of the player and the tabs.
window.StillUI?.toastInset([$('#player'), $('#tabbar')]);
initControlHaptics({ phone, duration: () => playDur() });
grabSwitches();
initGestures({
  phone,
  neighbour,
  // The swipe already carried the cover and the words: the change itself stays quiet.
  go: (dir) => { SW.quiet = performance.now(); return dir > 0 ? next() : prevSong(); },
  coverHtml: (t) => cover(t, 'xl'),
  openNp, closeNp, focusNp,
  action: actionFor,
  duration: () => playDur(),
  progress: () => (playDur() ? playPos() / playDur() : 0),
  scrub: (on) => { scrubbing = on; },
  preview: (p) => {
    const d = playDur();
    $$('.np .seek').forEach((r) => setRange(r, p * 1000));
    $('.np-times .cur').textContent = fmt(p * d);
  },
  seek: (p) => { if (remote()) seekThere(p * playDur()); else if (audio.duration) audio.currentTime = p * audio.duration; paintSeek(); },
});

const GESTURES = bindPlaces({
  // Each gesture and key is a touch too; the ones that go on through command() are written there.
  action: actionFor, actions: Object.fromEntries(Object.entries(ACTIONS).map(([k, run]) => [k, (el, info) => { note('do', songAt(el)?.id, { a: k, by: info?.trigger }); return run(el, info); }])), phone,
  icons: Object.fromEntries(Object.entries({ playNext: 'play-next', queue: 'add-to-queue', like: 'gem', playlist: 'playlist', radio: 'radio' }).map(([k, ic]) => [k, icon(ic).replace('"ic"', '"st-ic"')])),
  places: { cover: $('.np-art'), bar: $('#player'), mini: $('.player .p-now'), row: [$('#view'), '.tr[data-id]'] },
  // A key is left to an open menu, and Space to a row, a check box or a slider that has the focus.
  busy: (e) => !menu.hidden || (e.key === ' ' && !!e.target.closest?.('.tr, .mrow, input')),
});

leftForGood(); // closed while Undo of leaving a home was still there
startSlots();
initEq();
paintLayout();
takeArtLook();
await loadPackCover();
/** Puts every setting of the contract (packs.js PACKED) to work, whoever changed it: you here, you on
    another device, or a pack. What is read where it is used (shuffle, the library's rows) needs
    nothing. The song that plays goes on. */
function takeSettings() {
  const light = document.documentElement.className;
  paintLight();
  if (light !== document.documentElement.className) {
    // The glow of the page and of the side panel comes back, or goes, at once.
    const v = $('#view');
    if (v) { v.dataset.glow = '-'; paintGlow(); }
    paintSideGlow();
  }
  if (viz.took !== `${liveRows()}${liveMark()}`) {
    viz.took = `${liveRows()}${liveMark()}`;
    document.documentElement.classList.toggle('mark-still', !liveMark());
    cancelAnimationFrame(viz.raf);
    viz.raf = 0;
    document.documentElement.classList.remove('live', 'live-mark');
    $$('.eq i').forEach((el) => { el.style.removeProperty('--y'); });
    $$('.mark-bars i').forEach((el) => { el.style.transform = ''; });
    if (!audio.paused) vizStart();
  }
  window.StillUI?.setHaptics(store.get('haptics', true));
  if (S.autoplay !== store.get('autoplay', true)) takeAutoplay();
  chain.set('soft', store.get('soft', true));
  XF.key = null; XF.plan = null; // the next blend is planned again, one that runs ends as it began
  if (wantsMeasure()) levelPass();
  if (BEAT.g !== bounceGain()) setBounce(bounceGain());
  paintHit();
  paintCols();
  // A list switched off while it was the one shown: back to everything.
  if (!libShows(S.filter)) S.filter = null;
  Object.assign(size, libOf(size.tall));
  applySizes();
}
/** A pack went on or off, or another Still app changed the shared list: what moved is painted again. */
PK?.on((d) => {
  const ch = d?.changed || [];
  if (ch.includes('look')) paintQuiet();
  if (ch.includes('settings')) takeSettings();
  if (ch.includes('layout')) paintLayout();
  if (ch.includes('layout') || ch.includes('settings')) renderSide();
  // On a settings page a changed setting only moves its row; the pages behind it are drawn when they open.
  if (ch.length && ch.every((c) => c === 'settings') && location.hash.startsWith('#/settings')) { SETTINGS.paint(); paintLib(); }
  else if (ch.some((c) => ['layout', 'settings', 'images', 'list'].includes(c))) render();
  if (ch.includes('gestures')) GESTURES.again();
  freshPackCover();
});
/** Another default cover (a pack, or the theme its drawing takes its colour from): every cover in sight follows. */
const freshPackCover = async () => { const drawn = takeArtLook(); if (await loadPackCover() || drawn) { render(); updateNow(); renderSide(); } };
matchMedia('(max-width: 760px)').addEventListener('change', () => { PK?.packs?.setForm(phone() ? 'phone' : 'desktop'); paintLayout(); render(); overTitle(current()); });
await load();
render();
// Only now: before the first drawing not everything it needs is there (the waits above), and it reads the address itself.
window.addEventListener('hashchange', render);
matchMedia('(max-width: 760px)').addEventListener('change', renderSide);
backToLanguage();
analyze();
if (wantsMeasure()) levelPass();
// Home: the first start connects by itself, then sync runs now, every 3 minutes and after changes.
startConnect().then(() => {
  // Another language was just chosen (setLanguage): the song that played goes on.
  if (langBack === 'play' && current() && !remote() && audio.paused) toggle();
  DESK?.onOpened?.(openNext);
  openNext();
});
autoConnect().then(() => { syncHome(); pollImports(); openLive(); });
setInterval(syncHome, 3 * 60 * 1000);
/* A change on another device (a like on the phone, a playlist) shows here within seconds, not
   at the next full sync (December 2026): the home's revision is cheap to ask for (/api/hello,
   older homes too), and a newer one syncs at once. Only while the window is in sight. */
async function revCheck() {
  if (!home.connected || HS.busy || document.hidden || BARS.win) return;
  const r = await home.call('/api/hello', { timeout: 4000 }).catch(() => null);
  newerAtHome(r?.rev);
}
setInterval(revCheck, 10000);
window.addEventListener('focus', revCheck);
// Imports started on another device show their progress here too.
setInterval(() => { if (!IMP.timer) pollImports(); }, 60 * 1000);

// Development only: ?seed=dev-media/seed.json fills an empty library from local files.
const seed = new URLSearchParams(location.search).get('seed');
if (seed && !S.tracks.length && !S.playlists.length) {
  const list = await (await fetch(seed)).json();
  const base = new URL(seed, location.href);
  const files = await Promise.all(list.map(async (p) => {
    const blob = await (await fetch(new URL(p, base))).blob();
    return new File([blob], p.split('/').pop(), { type: blob.type });
  }));
  await addFiles(files);
}
// What's new once after an update, and the Updates group's state (updates-ui.js).
UPD.init();

tileHover(document);
