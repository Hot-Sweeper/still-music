// Per song sound: balance, width, blend ears, swap and volume for one song,
// kept with the song and synced to every device (the math and the rules:
// adjust.js). Auto listens to the song (autoadjust.js, in a worker or the
// desktop's decoder) and sets balance, width and blend for it.
//
// The panel is the song menu turned into a few sliders in place, like Edit
// details: from the song's menu (Sound settings) and from the side panel's
// Sound card. Every move is heard at once (the chain ramps it over 50 ms) and
// saved a moment after the last one; a log keyed by song id, with the change's
// `at`, holds it until home has it (like edits and archiving).

import { ADJUST_PLAIN, EQ, cleanAdjust, cleanEq, eqCurve, flatEq, plainAdjust, newerAdjust } from './adjust.js';
import { PRESETS } from './chain.js';
import { easeOf } from './ease.js';
import { words } from './words.js';

/** How long Auto's sliders take to reach their new values (Still's sheet enter, tokens.json). */
const SLIDE = 380;

// Its words: strings/en.json and de.json under "sound." (words.js).

// The look lives beside this file, so app.css stays as it is.
if (typeof document !== 'undefined' && !document.querySelector('link[data-songsound]')) {
  const link = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: new URL('./songsound.css', import.meta.url).href });
  link.dataset.songsound = '';
  document.head.append(link);
}

const pct = (x) => Math.round(x * 100);
/** The sliders: their range in slider steps, the song value of a step, the default, and the sticky spots. */
const SLIDERS = {
  pan: { min: -100, max: 100, step: 1, from: (v) => v / 100, to: (x) => Math.round(x * 100), plain: 0, detents: [0], zone: 4 },
  width: { min: 0, max: 200, step: 1, from: (v) => v / 100, to: (x) => Math.round(x * 100), plain: 100, detents: [0, 100], zone: 5 },
  feed: { min: 0, max: 100, step: 1, from: (v) => v / 100, to: (x) => Math.round(x * 100), plain: 0, detents: [0], zone: 3 },
  gain: { min: -12, max: 6, step: .1, from: (v) => Math.round(v * 10) / 10, to: (x) => x, plain: 0, detents: [0], zone: .4 },
};
const frac = (k, v) => (v - SLIDERS[k].min) / (SLIDERS[k].max - SLIDERS[k].min);
const LABEL = { pan: 'balance', width: 'width', feed: 'feed', gain: 'volume' };

/* The song's own equalizer: the global one's curve, smaller (app.js eqCard, adjust.js eqCurve). */
const EQ_LO = Math.log(28), EQ_HI = Math.log(22000);
const eqX = (hz) => (Math.log(hz) - EQ_LO) / (EQ_HI - EQ_LO);
const eqY = (g) => (EQ.range - Math.max(-EQ.range, Math.min(EQ.range, g))) / (2 * EQ.range);
/* Numbers as the page's language writes them (the kit's StillUI.num): 2.4k, 2,4k. */
const num = (v) => window.StillUI.num(v, { digits: 1 });
export const hzLabel = (hz) => (hz >= 1000 ? `${num(hz / 1000)}k` : `${hz}`);
export const dbLabel = (g) => { const n = num(Math.abs(g)); return `${n === '0' ? '' : g > 0 ? '+' : '−'}${n} dB`; };
const FLAT = EQ.bands.map(() => 0);
const gainsOf = (eq) => (eq ? eq.slice() : FLAT.slice());
const presetOf = (g) => Object.keys(PRESETS).find((k) => PRESETS[k].every((v, i) => v === g[i])) || 'custom';

/**
 * `share(id, adjust, live)` makes a change heard on the device that plays,
 * when that is another one (Still Connect): `live` while a control moves,
 * then once more when it is kept.
 */
export function createSongSound({ chain, decks, store, byId, putAll, soonSync, analyse = null, onSaved = () => {}, haptic = () => {}, share = () => {}, esc, LANG = 'en' }) {
  const T = words('sound', {
    left: ['p'],
    right: ['p'],
    widthPct: ['p'],
    widthSum: ['p'],
    feedPct: ['p'],
    feedSum: ['p'],
    louder: ['side', 'db'],
    apart: ['p'],
    phase: ['p'],
    only: ['side'],
    band: ['hz'],
    eqSum: ['p'],
  }, LANG);
  // Case is code: the preset's name lower case in English.
  const eqSum = T.eqSum;
  T.eqSum = (p) => eqSum(LANG === 'de' ? p : p.toLowerCase());
  /** Song id -> the `at` of its change that home has not taken yet. */
  const log = store.get('adjust-log', {});
  let open = null; // { id, root } while a panel shows
  const saving = new Map();
  const listening = new Set(); // songs Auto is listening to
  let gliding = null; // Auto's sliders on their way: { id, stop }
  // Settings moved but not stored yet: the library can be read again meanwhile
  // (a sync), which gives fresh song objects without them.
  const pending = new Map();

  const valueText = {
    pan: (x) => (Math.abs(x) < .005 ? T.centre : x < 0 ? T.left(pct(-x)) : T.right(pct(x))),
    width: (x) => (x === 0 ? T.mono : x === 1 ? T.normal : T.widthPct(pct(x))),
    feed: (x) => (pct(x) === 0 ? T.off : T.feedPct(pct(x))),
    gain: dbLabel,
  };
  const valuesOf = (t) => ({ ...ADJUST_PLAIN, ...(cleanAdjust(t?.adjust) || {}) });

  /** A few quiet words for a song with settings, '' for one without. */
  function summary(t) {
    const a = t?.adjust;
    if (plainAdjust(a)) return '';
    const v = valuesOf(t), out = [];
    if (v.pan) out.push(valueText.pan(v.pan));
    if (v.width !== 1) out.push(v.width === 0 ? T.monoSum : T.widthSum(pct(v.width)));
    if (v.feed) out.push(T.feedSum(pct(v.feed)));
    if (v.swap) out.push(T.swapped);
    if (v.gain) out.push(valueText.gain(v.gain));
    if (!flatEq(v.eq)) out.push(T.eqSum(T.presets[presetOf(v.eq)]));
    const s = out.join(', ');
    return s.charAt(0).toUpperCase() + s.slice(1);
  }

  /** Applies a song's settings to every deck that holds it (a crossfade can have it on one, a repeat on both). */
  function hear(t, glide) { for (const d of decks) if (d.dataset.id === t.id) chain.adjust(d, t.adjust || null, glide); }

  // No words under the lines: the value at the right says it, a tick marks each
  // sticky spot inside a line. The longer words stay for screen readers.
  function slider(k, x, about = '') {
    const s = SLIDERS[k], v = s.to(x);
    const ticks = s.detents.filter((d) => d > s.min && d < s.max).map((d) => `<i style="--f:${frac(k, d)}"></i>`).join('');
    return `<div class="ss-row" data-k="${k}">
      <div class="ss-top"><label for="ss-${k}">${esc(T[LABEL[k]])}</label><output for="ss-${k}">${esc(valueText[k](x))}</output></div>
      <div class="ss-track">${ticks}<input id="ss-${k}" class="ss-range" type="range" min="${s.min}" max="${s.max}" step="${s.step}" value="${v}" data-k="${k}" aria-valuetext="${esc(valueText[k](x))}"${about ? ` aria-description="${esc(about)}"` : ''}></div>
    </div>`;
  }

  /** The panel. `side`: { back } puts it in the computer's side panel instead of a menu
      (December 2026: the floating menu sat on top of everything): headed like the
      queue (back, its name, Auto), scrolling under the head, Reset at its foot, no Done. */
  function html(t, side = null) {
    const v = valuesOf(t);
    const autoBtn = analyse ? `<button type="button" class="ss-autobtn" data-auto title="${esc(T.autoTitle)}" ${listening.has(t.id) ? 'aria-busy="true" disabled' : ''}>${esc(T.auto)}</button>` : '';
    const body = `${slider('pan', v.pan)}
      ${slider('width', v.width)}
      ${slider('feed', v.feed, T.feedHint)}
      ${slider('gain', v.gain)}
      <label class="ss-swap"><span>${esc(T.swap)}</span><input type="checkbox" class="switch" data-k="swap" ${v.swap ? 'checked' : ''}></label>
      ${eqHtml(gainsOf(v.eq))}`;
    const reset = `<button type="button" class="btn" data-reset ${plainAdjust(t.adjust) ? 'disabled' : ''}>${esc(T.reset)}</button>`;
    // The song is the one the panel was opened from, so only screen readers get its name.
    const label = `aria-label="${esc(`${T.head}: ${t.title || ''}`)}" aria-description="${esc(T.note)}"`;
    if (side) return `<form class="song-sound in-side" data-id="${esc(t.id)}" ${label}>
      <div class="side-head queue-head ss-head">${side.back}<div class="ss-title"><h2 class="menu-head">${esc(T.card)}</h2><div class="ss-auto" aria-hidden="true"></div></div>${autoBtn}</div>
      <p class="ss-said" aria-live="polite"></p>
      <div class="side-scroll ss-body">${body}<div class="ss-foot">${reset}</div></div>
    </form>`;
    return `<form class="song-sound" data-id="${esc(t.id)}" ${label}>
      <div class="ss-head"><div class="ss-title"><div class="menu-head">${esc(T.head)}</div><div class="ss-auto" aria-hidden="true"></div></div>${autoBtn}</div>
      <p class="ss-said" aria-live="polite"></p>
      ${body}
      <div class="edit-btns">${reset}<button class="btn primary">${esc(T.done)}</button></div>
    </form>`;
  }

  /** The equalizer: preset words, then the curve with a dot per band (drag up or down, double click: flat). */
  function eqHtml(g) {
    const pick = presetOf(g);
    const chips = [...Object.keys(PRESETS), 'custom'].map((k) => `<button class="st-chip" type="button" role="radio" aria-checked="${k === pick}" ${k === 'custom' ? 'disabled' : `data-ss-preset="${k}"`}>${esc(T.presets[k])}</button>`).join('');
    const dots = EQ.bands.map((hz, i) => `<button class="ss-eqdot" type="button" role="slider" data-band="${i}" aria-label="${esc(T.band(hzLabel(hz) + ' Hz'))}" aria-valuemin="${-EQ.range}" aria-valuemax="${EQ.range}" aria-valuenow="${g[i]}" aria-valuetext="${dbLabel(g[i])}" style="--x:${eqX(hz)};--y:${eqY(g[i])}"><span class="eq-val">${dbLabel(g[i])}</span></button>`).join('');
    const freqs = EQ.bands.map((hz) => `<span style="--x:${eqX(hz)}">${hzLabel(hz)}</span>`).join('');
    return `<div class="ss-eq">
      <div class="ss-top"><span class="ss-eqhead">${esc(T.eq)}</span></div>
      <div class="st-chips ss-chips" role="radiogroup" aria-label="${esc(T.eq)}">${chips}</div>
      <div class="ss-eqplot"><svg viewBox="0 0 1000 200" preserveAspectRatio="none" aria-hidden="true"><path class="eq-zero" d="M0 100H1000"/><path class="eq-fill"/><path class="eq-line"/></svg>${dots}</div>
      <div class="eq-freqs" aria-hidden="true">${freqs}</div>
    </div>`;
  }
  function paintEq(root, eq) {
    const box = root.querySelector('.ss-eq');
    if (!box) return;
    const g = gainsOf(eq), d = eqCurve(g), pick = presetOf(g);
    box.querySelector('.eq-line').setAttribute('d', d);
    box.querySelector('.eq-fill').setAttribute('d', `M0 100L${d.slice(1)}L1000 100Z`);
    box.querySelectorAll('.ss-eqdot').forEach((el, i) => {
      el.style.setProperty('--y', eqY(g[i]));
      el.setAttribute('aria-valuenow', g[i]);
      el.setAttribute('aria-valuetext', dbLabel(g[i]));
      el.querySelector('.eq-val').textContent = dbLabel(g[i]);
    });
    box.querySelectorAll('.st-chip').forEach((c) => c.setAttribute('aria-checked', (c.dataset.ssPreset || 'custom') === pick));
  }

  /**
   * Where the fill starts or ends on the line: on the thumb's centre (a sticky
   * spot's tick), except at either end of the line, where it runs out to the
   * track's rounded cap so no sliver of empty track shows before it.
   */
  const stop = (f) => (f <= 0 ? '0%' : f >= 1 ? '100%' : `calc(7px + ${f} * (100% - 14px))`);

  /** Puts the values on the controls (after a move, a reset, or a change from another device). */
  function paint(root, v, except) {
    for (const k of Object.keys(SLIDERS)) {
      const r = root.querySelector(`.ss-range[data-k="${k}"]`), s = SLIDERS[k];
      if (!r) continue;
      if (r !== except) r.value = s.to(v[k]);
      const a = frac(k, s.plain), b = frac(k, s.to(v[k]));
      r.style.setProperty('--from', stop(Math.min(a, b)));
      r.style.setProperty('--to', stop(Math.max(a, b)));
      r.setAttribute('aria-valuetext', valueText[k](v[k]));
      root.querySelector(`.ss-row[data-k="${k}"] output`).textContent = valueText[k](v[k]);
    }
    const sw = root.querySelector('[data-k="swap"]');
    if (sw) sw.checked = v.swap;
    paintEq(root, v.eq);
    const reset = root.querySelector('[data-reset]');
    if (reset) reset.disabled = plainAdjust(v);
  }

  /** Stores the song a moment after the last move, logs it for home and lets the side panel know. */
  function saveSoon(id) {
    clearTimeout(saving.get(id));
    saving.set(id, setTimeout(async () => {
      saving.delete(id);
      const t = byId(id), a = pending.get(id);
      pending.delete(id);
      if (!t || !a) return;
      if (newerAdjust(a, t.adjust)) t.adjust = a;
      log[id] = t.adjust.at;
      store.set('adjust-log', log);
      share(id, t.adjust, false);
      await putAll('tracks', [t]);
      onSaved(t);
      soonSync();
    }, 350));
  }

  /** A change from this device: newest `at`, heard at once (unless Auto's glide takes it there), saved soon. */
  function change(id, patch, except, quiet = false) {
    const t = byId(id);
    if (!t) return;
    if (!quiet && gliding?.id === id) gliding.stop();
    if (pending.has(id) && newerAdjust(pending.get(id), t.adjust)) t.adjust = pending.get(id);
    t.adjust = cleanAdjust({ ...valuesOf(t), ...patch, at: Math.max(Date.now(), (t.adjust?.at || 0) + 1) });
    pending.set(id, t.adjust);
    if (!quiet) {
      hear(t);
      share(id, t.adjust, true);
      if (open?.id === id && open.root.isConnected) paint(open.root, t.adjust, except);
    }
    saveSoon(id);
  }

  /**
   * What Auto did, in the open panel of song `id`: a few words take the
   * title's place for a moment (a toast's time) and the whole sentence goes to
   * screen readers. Touching a control puts the title back at once.
   */
  let saidTimer = 0;
  function say(id, words, sentence = words) {
    const root = open?.id === id && open.root.isConnected && open.root;
    if (!root) return;
    root.querySelector('.ss-said').textContent = sentence;
    clearTimeout(saidTimer);
    const head = root.querySelector('.ss-head');
    if (!words) { head.classList.remove('said'); return; }
    root.querySelector('.ss-auto').textContent = words.charAt(0).toUpperCase() + words.slice(1);
    head.classList.add('said');
    const toast = parseFloat(getComputedStyle(root).getPropertyValue('--still-dur-toast')) || 3200;
    saidTimer = setTimeout(() => head.classList.remove('said'), toast);
  }
  const unsay = (root) => { clearTimeout(saidTimer); root.querySelector('.ss-head')?.classList.remove('said'); };
  const busy = (id, on) => {
    const b = open?.id === id && open.root.isConnected && open.root.querySelector('[data-auto]');
    if (b) { b.disabled = on; b.toggleAttribute('aria-busy', on); }
  };

  /**
   * What Auto found, as one line, and the values it wants. The analysis is of
   * the song as recorded; with swap on, left and right trade places.
   */
  function verdict(r, v) {
    const flip = (side) => (v.swap ? (side === 'left' ? 'right' : 'left') : side);
    const want = { pan: v.swap ? -r.pan : r.pan, width: r.width, feed: r.feed };
    const parts = [], words = [];
    if (r.found?.only) { parts.push(T.only(flip(r.found.only))); words.push(T.did.only); } else {
      if (want.pan) { parts.push(T.louder(want.pan > 0 ? 'left' : 'right', num(Math.abs(r.found.diff)))); words.push(T.did.pan); }
      if (want.width < 1) { parts.push(T.phase(pct(want.width))); words.push(T.did.width); }
      if (want.feed) { parts.push(T.apart(pct(want.feed))); words.push(T.did.feed); }
    }
    return { want, parts, words };
  }

  /** Auto: listens to the song, then glides the sliders (and the sound) to what it found and saves it like a move. */
  async function auto(id) {
    const t = byId(id);
    if (!t || !analyse || listening.has(id)) return;
    listening.add(id);
    busy(id, true);
    say(id, '', T.listening);
    let r = null;
    try { r = await analyse(t); } catch (err) { console.warn('auto', t.title, err); }
    listening.delete(id);
    busy(id, false);
    if (!r) { say(id, T.did.failed, T.failed); return; }
    const now = byId(id) || t, v = valuesOf(now);
    const { want, parts, words } = verdict(r, v);
    const same = ['pan', 'width', 'feed'].every((k) => SLIDERS[k].to(want[k]) === SLIDERS[k].to(v[k]));
    if (same) { say(id, parts.length ? T.did.same : T.did.fine, parts.length ? T.same : T.fine); return; }
    const line = parts.length ? parts.join(', ') : T.back;
    say(id, words.length ? words.join(', ') : T.did.back, line.charAt(0).toUpperCase() + line.slice(1));
    haptic('tick');
    glide(id, v, want);
  }

  /** Moves the sliders and the sound from `from` to `to` over SLIDE ms; a touch on the panel stops it where the song already is. */
  function glide(id, from, to) {
    gliding?.stop();
    change(id, to, null, true);
    const t = byId(id);
    const still = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (still || typeof requestAnimationFrame !== 'function') { hear(t); if (open?.id === id && open.root.isConnected) paint(open.root, valuesOf(t)); return; }
    const ease = easeOf(getComputedStyle(document.documentElement).getPropertyValue('--ease'));
    const t0 = performance.now();
    let raf = 0;
    const g = gliding = { id, stop() { cancelAnimationFrame(raf); if (gliding === g) gliding = null; } };
    const frame = (now) => {
      const k = Math.min(1, (now - t0) / SLIDE), e = ease(k);
      const mid = { ...valuesOf(t), ...Object.fromEntries(['pan', 'width', 'feed'].map((x) => [x, from[x] + (to[x] - from[x]) * e])) };
      if (k >= 1) { g.stop(); hear(t); } else { for (const d of decks) if (d.dataset.id === id) chain.adjust(d, mid); share(id, { ...mid, at: t.adjust.at }, true); }
      if (open?.id === id && open.root.isConnected) paint(open.root, k >= 1 ? valuesOf(t) : mid);
      if (k < 1) raf = requestAnimationFrame(frame);
    };
    raf = requestAnimationFrame(frame);
  }

  /** Wires a panel made by html() inside `root`; `close` closes it. */
  function bind(root, id, close) {
    const form = root.querySelector('.song-sound');
    clearTimeout(saidTimer);
    open = { id, root: form };
    const t = byId(id);
    paint(form, valuesOf(t));
    let pointer = false;
    const inZone = new Map();
    const value = (r) => {
      const k = r.dataset.k, s = SLIDERS[k];
      let v = +r.value;
      // Sticky spots only under the pointer: arrow keys still step through them.
      if (pointer) {
        const near = s.detents.find((d) => Math.abs(v - d) < s.zone);
        if (near != null) v = near;
        if ((near != null) !== !!inZone.get(k)) { inZone.set(k, near != null); if (near != null) haptic('tick'); }
      }
      return s.from(v);
    };
    // The pointer can leave the panel while it drags, so its release is heard on the window.
    form.addEventListener('pointerdown', (e) => {
      if (e.target.closest('.ss-range, .ss-swap, [data-reset]')) unsay(form);
      if (!e.target.matches('.ss-range')) return;
      if (gliding?.id === id) gliding.stop();
      pointer = true;
      const up = () => { pointer = false; removeEventListener('pointerup', up, true); removeEventListener('pointercancel', up, true); };
      addEventListener('pointerup', up, true);
      addEventListener('pointercancel', up, true);
    });
    form.addEventListener('input', (e) => {
      const r = e.target;
      unsay(form);
      if (r.matches('.ss-range')) {
        const k = r.dataset.k, x = value(r);
        if (pointer && SLIDERS[k].to(x) !== +r.value) r.value = SLIDERS[k].to(x);
        change(id, { [k]: x }, r);
      } else if (r.dataset.k === 'swap') change(id, { swap: r.checked });
    });
    // Double click (or tap) a slider: back to its default.
    form.addEventListener('dblclick', (e) => {
      const r = e.target.closest('.ss-row')?.querySelector('.ss-range');
      if (!r) return;
      const k = r.dataset.k;
      change(id, { [k]: SLIDERS[k].from(SLIDERS[k].plain) });
    });
    form.addEventListener('click', (e) => {
      if (e.target.closest('[data-auto]')) { auto(id); return; }
      if (e.target.closest('[data-reset]')) change(id, { ...ADJUST_PLAIN });
      const chip = e.target.closest('[data-ss-preset]');
      if (chip) { unsay(form); haptic('tick'); change(id, { eq: cleanEq(PRESETS[chip.dataset.ssPreset]) }); }
    });
    // The equalizer's curve: the nearest column takes the drag, half a dB a step, flat a little sticky.
    let held = null;
    const eqNow = () => gainsOf(valuesOf(byId(id) || t).eq);
    form.addEventListener('pointerdown', (e) => {
      const plot = e.target.closest('.ss-eqplot');
      if (!plot || e.button > 0) return;
      unsay(form);
      const box = plot.getBoundingClientRect(), fx = (e.clientX - box.left) / box.width;
      const dot = e.target.closest('.ss-eqdot');
      const i = dot ? +dot.dataset.band : EQ.bands.map((hz, k) => [Math.abs(eqX(hz) - fx), k]).sort((a, b) => a[0] - b[0])[0][1];
      const g = eqNow(), now = performance.now();
      if (held?.last && held.last.i === i && now - held.last.t < 320) { g[i] = 0; held = null; haptic('tick'); change(id, { eq: cleanEq(g) }); e.preventDefault(); return; }
      held = { i, g, y0: e.clientY, g0: g[i], h: box.height, id: e.pointerId, moved: false, at: now, plot };
      plot.setPointerCapture(e.pointerId);
      plot.querySelectorAll('.ss-eqdot')[i].classList.add('held');
      plot.querySelectorAll('.ss-eqdot')[i].focus({ preventScroll: true });
      e.preventDefault();
    });
    form.addEventListener('pointermove', (e) => {
      if (!held?.plot || e.pointerId !== held.id) return;
      const dy = e.clientY - held.y0;
      if (!held.moved && Math.abs(dy) < 3) return;
      held.moved = true;
      let v = held.g0 - dy / held.h * 2 * EQ.range;
      v = Math.max(-EQ.range, Math.min(EQ.range, Math.round(v * 2) / 2));
      if (Math.abs(v) < .75) v = 0;
      if (v === held.g[held.i]) return;
      if ((v === 0) !== (held.g[held.i] === 0) || Math.abs(v) === EQ.range) haptic('tick');
      held.g[held.i] = v;
      change(id, { eq: cleanEq(held.g) });
    });
    const eqUp = (e) => {
      if (!held?.plot || e.pointerId !== held.id) return;
      held.plot.querySelectorAll('.ss-eqdot')[held.i]?.classList.remove('held');
      held = held.moved ? null : { last: { i: held.i, t: held.at } };
    };
    form.addEventListener('pointerup', eqUp);
    form.addEventListener('pointercancel', eqUp);
    form.addEventListener('keydown', (e) => {
      const dot = e.target.closest?.('.ss-eqdot');
      if (!dot) return;
      const step = e.shiftKey ? 3 : .5, i = +dot.dataset.band, g = eqNow();
      const d = { ArrowUp: step, ArrowRight: step, ArrowDown: -step, ArrowLeft: -step }[e.key];
      if (d != null) g[i] = Math.max(-EQ.range, Math.min(EQ.range, g[i] + d));
      else if (e.key === 'Home' || e.key === 'Delete' || e.key === 'Backspace') g[i] = 0;
      else return;
      e.preventDefault();
      change(id, { eq: cleanEq(g) });
    });
    form.addEventListener('submit', (e) => { e.preventDefault(); close(); });
    // In the side panel it is a page, not a menu: nothing takes the keys (Space still plays), Escape goes back.
    if (form.classList.contains('in-side')) form.addEventListener('keydown', (e) => { if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); } });
    else form.querySelector('.ss-range').focus({ preventScroll: true });
  }

  return {
    T,
    html,
    bind,
    summary,
    /** The menu entry; `on` (a check) when the song has settings. */
    menuItem: (t, run) => ({ label: T.menu, icon: 'equalizer', on: !plainAdjust(t.adjust), run }),
    /** The side panel's quiet card: what the song's settings are, and the way to them. */
    card: (t) => `<section class="card ss-card"><div class="card-head"><h3>${esc(T.card)}</h3><button class="link" data-song-sound="${esc(t.id)}">${esc(T.adjust)}</button></div><p class="sub">${esc(summary(t) || T.plain)}</p></section>`,
    /**
     * Another device's remote moves this song's sound (Still Connect, `sound`):
     * heard at once while it moves; the last one is kept like a change from
     * home (newest wins, not logged: the device that made it sends it home).
     */
    remote(id, a, live) {
      const t = byId(id);
      if (!a) return;
      if (live) {
        for (const d of decks) if (d.dataset.id === id) chain.adjust(d, a);
        if (open?.id === id && open.root.isConnected) paint(open.root, { ...ADJUST_PLAIN, ...a });
        return;
      }
      if (t && this.take(t, { adjust: a })) { putAll('tracks', [t]); onSaved(t); } else if (t) hear(t);
    },
    /** A deck was pointed at a song: its settings land at once, before it sounds. */
    cue(deck, t) { chain.adjust(deck, t?.adjust || null, 0); },
    /** What goes home in POST /api/changes `tracks`: songs home keeps whose settings changed here. */
    outgoing() {
      const out = [];
      for (const id of Object.keys(log)) {
        const t = byId(id);
        if (!t) { delete log[id]; continue; }
        if (t.home && t.adjust) out.push({ id, adjust: t.adjust });
      }
      store.set('adjust-log', log);
      return out;
    },
    /** After the send: only a home that lists `adjust` in its fields has it; an older home gets it again later. */
    sent(list, said) {
      if (!said?.fields?.includes('adjust')) return;
      for (const { id, adjust } of list) if (log[id] === adjust.at) delete log[id];
      store.set('adjust-log', log);
    },
    /**
     * A song from home: its settings replace ours when they are newer and no
     * newer change of ours is waiting to go. The playing deck follows at once.
     * Returns true when they were taken.
     */
    take(mine, st) {
      const a = cleanAdjust(st?.adjust);
      const ours = pending.get(mine.id) || mine.adjust;
      if (!a || !newerAdjust(a, ours) || (log[mine.id] && log[mine.id] >= a.at)) return false;
      pending.delete(mine.id);
      if (gliding?.id === mine.id) gliding.stop();
      mine.adjust = a;
      hear(mine);
      if (open?.id === mine.id && open.root.isConnected) paint(open.root, a);
      return true;
    },
  };
}
