/* The full view grows out of the cover you clicked (desktop).

   One layer flies: a copy of the cover, sized and placed where the full
   view's cover sits, moved and scaled by one transform from the cover that
   was clicked (the side panel's, the player bar's; the expand button uses the
   player bar's) to its big place. Its corners go from the small cover's
   radius to the big one's and a soft shadow grows under it. Meanwhile the
   full view's light fades in behind and, once the cover has travelled most
   of the way, the words rise in one after another. Closing plays it the
   other way: the words go first, the cover flies back to the side panel (or
   the player bar) and the light fades as it lands.

   The flight is a spring (Still's stretch spring, carrying a second one on the
   room spring, so it eases in from rest and settles on a soft tail with no
   bounce), worked out ahead and handed to the compositor as a CSS linear()
   curve. Its state is known at every moment, so a new flight (closing while
   it opens, a resize) starts from where the cover shows with the speed it
   has. Only transform and opacity move, apart from the corner radius of the
   one flying layer.

   Reduced motion and the phone never come here (a plain crossfade, the
   sheet). */

import { ready } from './change.js';

const $ = (s) => document.querySelector(s);
const root = getComputedStyle(document.documentElement);
const tok = (name, or) => root.getPropertyValue(name).trim() || or;
const num = (name, or) => parseFloat(tok(name, '')) || or;
const EASE = tok('--still-ease', 'cubic-bezier(.16, 1, .3, 1)');
const EASE_OUT = tok('--still-ease-out', 'cubic-bezier(0, 0, .58, 1)');

/* Still's tokens (still-browser/design/tokens.json): springs STRETCH (omega 17)
   and STRIP (omega 22), each carrying a ROOM follower (omega 30), all
   critically damped; durations sheetEnter 380, peekEnter 320, peekExit 160,
   segmentSlide 240. */
const ROOM = num('--still-spring-room-omega', 30);
export const SPRING = { open: [num('--still-spring-stretch-omega', 17), ROOM], close: [num('--still-spring-strip-omega', 22), ROOM] };
export const T = {
  backdropIn: num('--still-dur-sheet-enter', 380), // the light fades in
  textIn: num('--still-dur-peek-enter', 320), // each line rises
  textFade: num('--still-dur-segment-slide', 240), // and fades in
  textOut: num('--still-dur-peek-exit', 160), // closing: the words go first
  artFade: num('--still-dur-segment-slide', 240), // a sharper or a new cover over the flying one
  step: 24, // between lines coming in
  stepOut: 12,
  rise: 14, // px the lines rise
  sink: 6, // px they sink going
  textAt: .6, // the words start once the cover has travelled this share
  shrink: .92, // no cover to fly from or to: the big one scales from (to) this and fades
};

/* ---------------------------------------------------------------- spring */
/** Two critically damped springs in a chain (the second follows the first)
    from state `s`, toward 1. Sampled every `STEP` ms until at rest. */
const STEP = 8;
function chain([w1, w2], s = { x1: 0, v1: 0, x2: 0, v2: 0 }) {
  let { x1, v1, x2, v2 } = s;
  const pts = [{ x1, v1, x2, v2 }], h = .001;
  for (let i = 1; i <= 2000; i++) {
    const a1 = w1 * w1 * (1 - x1) - 2 * w1 * v1; v1 += a1 * h; x1 += v1 * h;
    const a2 = w2 * w2 * (x1 - x2) - 2 * w2 * v2; v2 += a2 * h; x2 += v2 * h;
    if (i % STEP) continue;
    pts.push({ x1, v1, x2, v2 });
    if (Math.abs(1 - x1) < .002 && Math.abs(1 - x2) < .002 && Math.abs(v1) < .03 && Math.abs(v2) < .03) break;
  }
  pts[pts.length - 1] = { x1: 1, v1: 0, x2: 1, v2: 0 };
  const duration = (pts.length - 1) * STEP;
  return {
    pts, duration,
    easing: `linear(${pts.map((p) => +p.x2.toFixed(4)).join(', ')})`,
    at(t) { // the state `t` ms in
      const f = Math.max(0, Math.min(pts.length - 1, t / STEP)), i = Math.floor(f), j = Math.min(pts.length - 1, i + 1), k = f - i;
      const a = pts[i], b = pts[j], l = (p) => a[p] + (b[p] - a[p]) * k;
      return { x1: l('x1'), v1: l('v1'), x2: l('x2'), v2: l('v2') };
    },
    when(q) { // ms until the follower first reaches `q`
      const i = pts.findIndex((p) => p.x2 >= q);
      return (i < 0 ? pts.length - 1 : i) * STEP;
    },
  };
}

/* -------------------------------------------------------------- geometry */
const lerp = (a, b, q) => a + (b - a) * q;
const lerpR = (a, b, q) => a.map((v, i) => lerp(v, b[i], q));
const rectOf = (r) => [r.left, r.top, r.width, r.height];
const scaled = (R, s) => [R[0] + R[2] * (1 - s) / 2, R[1] + R[3] * (1 - s) / 2, R[2] * s, R[3] * s];
const tf = (R, F) => `translate(${(R[0] - F[0]).toFixed(2)}px, ${(R[1] - F[1]).toFixed(2)}px) scale(${(R[2] / F[2]).toFixed(5)}, ${(R[3] / F[3]).toFixed(5)})`;

/** Where a cover shows (its box, with every scale on the way) and its visible corner radius. */
function measure(cov) {
  const r = cov.getBoundingClientRect();
  const s = cov.offsetWidth ? r.width / cov.offsetWidth : 1;
  const cs = getComputedStyle(cov);
  return { R: rectOf(r), radius: (parseFloat(cs.borderTopLeftRadius) || 0) * s, shadow: cs.boxShadow };
}
/** A small cover that can be flown from or to: on screen whole and inside its scroll area. */
function spotOf(frame) {
  const cov = frame?.querySelector(':scope > .cover:not(.swap-old)');
  if (!cov || !frame.isConnected) return null;
  // Not drawn at all (display or visibility): nothing to fly from. Opacity is ours (hiding it mid flight).
  if (cov.checkVisibility && !cov.checkVisibility({ visibilityProperty: true })) return null;
  const r = cov.getBoundingClientRect();
  if (r.width < 8 || r.height < 8) return null;
  const box = frame.closest('.side-scroll')?.getBoundingClientRect() || { left: 0, top: 0, right: innerWidth, bottom: innerHeight };
  const tol = 2;
  if (r.left < Math.max(0, box.left) - tol || r.top < Math.max(0, box.top) - tol || r.right > Math.min(innerWidth, box.right) + tol || r.bottom > Math.min(innerHeight, box.bottom) + tol) return null;
  return { frame, cov, ...measure(cov) };
}
const SIDE = () => $('#side .side-scroll > .side-cover');
const BAR = () => $('#pCoverBtn');
const which = (frame) => (frame?.classList.contains('side-cover') ? 'side' : frame ? 'bar' : null);

/* ----------------------------------------------------------------- layer */
let layer, shade, clip;
function makeLayer() {
  if (layer) return;
  layer = document.createElement('div');
  layer.className = 'np-flight';
  layer.setAttribute('aria-hidden', 'true');
  layer.hidden = true;
  layer.innerHTML = '<i class="np-flight-shade"></i><div class="np-flight-clip"></div>';
  shade = layer.firstElementChild;
  clip = layer.lastElementChild;
  document.body.append(layer);
}
/** A copy of a cover to fly, `size` px wide on screen at most. An image (decoded
    where it shows) is painted on a canvas at once: an <img> copy would be decoded
    again for the new scale and show its frame empty for a frame or two. */
function artClone(cov, size) {
  const img = cov.querySelector(':scope > img');
  if (img?.complete && img.naturalWidth) {
    const cv = document.createElement('canvas');
    const n = Math.max(1, Math.min(1600, Math.round(size * devicePixelRatio)));
    cv.width = cv.height = n;
    const w = img.naturalWidth, h = img.naturalHeight, m = Math.min(w, h);
    try { cv.getContext('2d').drawImage(img, (w - m) / 2, (h - m) / 2, m, m, 0, 0, n, n); } catch { /* not drawable: the tile shows */ }
    const box = document.createElement('span');
    box.className = 'cover';
    box.append(cv);
    return box;
  }
  const c = cov.cloneNode(true);
  for (const e of [c, ...c.querySelectorAll('[id], [data-key], [data-art], [data-swap]')]) {
    e.removeAttribute('id'); e.removeAttribute('data-key'); e.removeAttribute('data-art'); e.removeAttribute('data-swap');
  }
  c.classList.remove('pending', 'swap-old');
  c.removeAttribute('style');
  c.querySelectorAll('img').forEach((i) => { i.loading = 'eager'; i.classList.remove('drawn'); });
  // A cover drawn on a canvas: its pixels, not an empty canvas.
  const from = cov.querySelectorAll('canvas'), to = c.querySelectorAll('canvas');
  to.forEach((cv, i) => { try { cv.getContext('2d').drawImage(from[i], 0, 0); } catch { /* tainted or empty */ } });
  return c;
}
const srcOf = (cov) => { const i = cov?.querySelector('img'); return i ? (i.currentSrc || i.src) : null; };

/* ----------------------------------------------------------------- state */
let api = null;
let F = null; // the flight: { id, dir, from, to, r0, r1, sh0, sh1, op1, frame, sim, anim, rAnim, sAnim, opAnim, art, land }
let bdAnim = null; // the full view's opacity (its light, behind)
let words = []; // the words' animations
let npReady = null;
let seq = 0;

export function initMorph(a) {
  api = a;
  makeLayer();
  // The window changed size mid flight: the flight goes on to where things are now.
  addEventListener('resize', () => { if (F) requestAnimationFrame(() => F && retarget()); });
}
export const flying = () => !!F;

/** The state of the flight now, from the curve it runs on: no style is read. */
function stateNow() {
  const t = Math.min(F.sim.duration, Math.max(0, F.anim.currentTime ?? 0));
  const st = F.sim.at(t), q = st.x2;
  return {
    st, q, rect: lerpR(F.from, F.to, q), r: lerp(F.r0, F.r1, q), sh: lerp(F.sh0, F.sh1, q),
    op: F.opAnim?.playState === 'running' ? +getComputedStyle(layer).opacity : F.op1,
  };
}
/** The spring's state for a new flight from `now` to `to`, keeping the speed it has. */
function carry(now, to) {
  const d0 = F.to.map((v, i) => v - F.from[i]);
  const d1 = to.map((v, i) => v - now.rect[i]);
  const len = d1.reduce((a, v) => a + v * v, 0);
  if (len < 4) return undefined;
  const k = d0.reduce((a, v, i) => a + v * d1[i], 0) / len;
  const c = (v, m) => Math.max(-m, Math.min(m, v));
  return { x1: c((now.st.x1 - now.st.x2) * k, 1.5), v1: c(now.st.v1 * k, 30), x2: 0, v2: c(now.st.v2 * k, 15) };
}

/** Starts a flight of the layer from `from` to `to` (screen rects), the layer laid out at `frame`. */
function fly({ dir, from, to, r0, r1, sh0, sh1, op0, op1, frame, state, spring, land }) {
  const old = F;
  old?.anim.cancel(); old?.rAnim?.cancel(); old?.sAnim?.cancel(); old?.opAnim?.cancel();
  if (!old || old.frame.some((v, i) => Math.abs(v - frame[i]) > .5)) {
    Object.assign(layer.style, { left: `${frame[0]}px`, top: `${frame[1]}px`, width: `${frame[2]}px`, height: `${frame[3]}px` });
  }
  layer.hidden = false;
  layer.style.visibility = '';
  const sim = chain(spring, state);
  const opts = { duration: sim.duration, easing: sim.easing, fill: 'both' };
  const anim = layer.animate([{ transform: tf(from, frame) }, { transform: tf(to, frame) }], opts);
  // The corners as they show: the layer is scaled, so its own radius is the visible one over the scale.
  const every = Math.max(1, Math.ceil(sim.pts.length / 40));
  const rKeys = [];
  for (let i = 0; i < sim.pts.length; i += every) rKeys.push(i);
  if (rKeys[rKeys.length - 1] !== sim.pts.length - 1) rKeys.push(sim.pts.length - 1);
  const radii = rKeys.map((i) => {
    const q = sim.pts[i].x2, s = Math.max(.02, lerp(from[2], to[2], q) / frame[2]);
    return { borderRadius: `${Math.max(0, lerp(r0, r1, q) / s).toFixed(2)}px`, offset: i / (sim.pts.length - 1) };
  });
  const rAnim = clip.animate(radii, { duration: sim.duration, fill: 'both' });
  const sAnim = shade.animate([{ opacity: sh0 }, { opacity: sh1 }], opts);
  let opAnim = null;
  if (op0 !== op1) opAnim = layer.animate([{ opacity: op0 }, { opacity: op1 }], { duration: op1 > op0 ? T.artFade : T.textOut * 1.5, easing: EASE_OUT, fill: 'both' });
  else layer.style.opacity = String(op1);
  F = { ...(old || {}), art: old?.art ?? 0, id: old?.dir === dir ? old.id : ++seq, dir, from, to, r0, r1, sh0, sh1, op1, frame, sim, anim, rAnim, sAnim, opAnim, land };
  const me = F;
  anim.finished.then(() => { if (F === me) me.land(me); }, () => {});
  return F;
}

/** Holds a new flight, and all that moves with it, until the copy of the cover
    can show whole (decoded), at most 150 ms; then hides the real covers and goes.
    Usually that is the next frame: the image is already decoded where it shows. */
function gate(art, reveal) {
  const id = F.id;
  const all = () => [F.anim, F.rAnim, F.sAnim, F.opAnim, bdAnim, ...words].filter(Boolean);
  all().forEach((a) => a.pause());
  layer.style.visibility = 'hidden';
  const imgs = [...art.querySelectorAll('img')];
  Promise.race([Promise.all(imgs.map((i) => i.decode().catch(() => {}))), new Promise((r) => setTimeout(r, 150))]).then(() => {
    if (F?.id !== id) return;
    layer.style.visibility = '';
    reveal();
    all().forEach((a) => a.play());
  });
}

/* ------------------------------------------------------------------ words */
const UNITS = ['.np-top', '#npAlbum', '#npTitle', '#npArtist', '#npLike', '.np-seek', '.np-ctl', '.np-speed', '.np-queue'];
const units = () => UNITS.map((s) => $(s)).filter((el) => el && el.getClientRects().length);
/** Opacity and translate as they show now: read only while our own animations move them. */
function wordsNow(els) {
  if (!words.length) return null;
  const m = new Map(els.map((el) => { const cs = getComputedStyle(el); return [el, { o: +cs.opacity, y: parseFloat((cs.translate.split(' ')[1]) || 0) || 0 }]; }));
  words.forEach((a) => a.cancel());
  words = [];
  return m;
}
function wordsIn(delay) {
  const els = units(), now = wordsNow(els);
  els.forEach((el, i) => {
    const w = now?.get(el) || { o: 0, y: T.rise };
    const d = delay + i * T.step * (1 - (w.o || 0));
    words.push(el.animate([{ opacity: w.o }, { opacity: 1 }], { duration: T.textFade, delay: d, easing: EASE_OUT, fill: 'backwards' }));
    words.push(el.animate([{ translate: `0 ${w.y}px` }, { translate: '0 0' }], { duration: T.textIn, delay: d, easing: EASE, fill: 'backwards' }));
  });
}
function wordsOut() {
  const els = units(), now = wordsNow(els);
  els.forEach((el, i) => {
    const w = now?.get(el) || { o: 1, y: 0 };
    const d = i * T.stepOut;
    words.push(el.animate([{ opacity: w.o }, { opacity: 0 }], { duration: T.textOut, delay: d, easing: EASE_OUT, fill: 'both' }));
    words.push(el.animate([{ translate: `0 ${w.y}px` }, { translate: `0 ${T.sink}px` }], { duration: T.textOut, delay: d, easing: EASE, fill: 'both' }));
  });
}
/** A song change while the words still rise: they stand at once, so the change's own transition takes over cleanly. */
export function settleText() {
  if (F?.dir === 'close') return;
  words.forEach((a) => a.cancel());
  words = [];
}

/* ------------------------------------------------------------- backdrop */
function backdrop(np, to, { delay = 0, duration }) {
  let from = to ? 0 : 1;
  if (bdAnim) { from = +getComputedStyle(np).opacity; bdAnim.cancel(); }
  bdAnim = np.animate([{ opacity: from }, { opacity: to }], { duration, delay, easing: EASE_OUT, fill: 'both' });
}

/* ------------------------------------------------------------ open, close */
const npCover = () => $('#npCover');
function setSpot(kind) {
  const app = $('#app');
  app.classList.toggle('fly-side', kind === 'side');
  app.classList.toggle('fly-bar', kind === 'bar');
}

/** Opens the full view from `from` (the button clicked, if any). `np` is shown already and laid out. */
export function morphOpen(np, from) {
  const cov = npCover();
  np.classList.add('morph', 'flying');
  npReady = ready(cov, 1500);
  const T1 = measure(cov);
  let spot = null, art = null;
  const to = T1.R, frame = to;
  if (F) {
    // Closing still: turn around from where the cover is, with its speed.
    const now = stateNow();
    fly({ dir: 'open', from: now.rect, to, r0: now.r, r1: T1.radius, sh0: now.sh, sh1: 1, op0: now.op, op1: 1, frame, state: carry(now, to), spring: SPRING.open, land: landOpen });
  } else {
    const frameEl = from?.closest?.('.side-cover') ? SIDE() : BAR();
    spot = spotOf(frameEl) || spotOf(frameEl === BAR() ? SIDE() : BAR());
    art = artClone(spot?.cov || cov, to[2]);
    clip.replaceChildren(art);
    shade.style.boxShadow = T1.shadow;
    const r0 = spot ? spot.radius : T1.radius;
    fly({ dir: 'open', from: spot ? spot.R : scaled(to, T.shrink), to, r0, r1: T1.radius, sh0: 0, sh1: 1, op0: spot ? 1 : 0, op1: 1, frame, spring: SPRING.open, land: landOpen });
    // The full view's own image, sharper than a small cover's: over it once decoded, mid flight.
    if (spot && srcOf(spot.cov) !== srcOf(cov)) upgrade(cov);
  }
  backdrop(np, 1, { duration: T.backdropIn });
  wordsIn(F.sim.when(T.textAt));
  if (art) { const kind = which(spot?.frame); gate(art, () => setSpot(kind)); }
  function landOpen(me) {
    npReady.then(() => {
      if (F !== me) return;
      np.classList.remove('flying');
      setSpot(null);
      layer.hidden = true;
      me.anim.cancel(); me.rAnim.cancel(); me.sAnim.cancel(); me.opAnim?.cancel();
      clip.replaceChildren();
      bdAnim?.cancel(); bdAnim = null;
      F = null;
      api.landed();
    });
  }
}

/** A sharper or a new cover fades in over the flying one once it can show whole. */
function upgrade(cov, fade = T.artFade) {
  if (!F) return;
  const n = ++F.art;
  ready(cov, 1500).then(() => {
    if (!F || F.art !== n) return;
    const c = artClone(cov, F.frame[2]);
    clip.append(c);
    c.animate([{ opacity: 0 }, { opacity: 1 }], { duration: fade, easing: EASE_OUT }).finished.then(() => {
      while (c.previousElementSibling) c.previousElementSibling.remove();
    }, () => {});
  });
}

/** The song changed mid flight: the flying cover turns into the new one. */
export function morphSong() {
  if (!F) return;
  npReady = ready(npCover(), 1500);
  upgrade(npCover());
}

/** Closes the full view: the words go, the cover flies back, the light fades as it lands. */
export function morphClose(np) {
  np.classList.remove('open');
  let from, r0, sh0 = 1, op0 = 1, art = null;
  const now = F ? stateNow() : null; // opening still: turn around from where the cover is
  if (now) ({ rect: from, r: r0, sh: sh0, op: op0 } = now);
  else {
    const cov = npCover();
    const m = measure(cov);
    from = m.R; r0 = m.radius;
    art = artClone(cov, from[2]);
    clip.replaceChildren(art);
    shade.style.boxShadow = m.shadow;
    layer.style.opacity = '1';
    api.hold(); // the bounce stops where it is; the layer starts exactly there
  }
  const spot = (api.sidePanel() && spotOf(SIDE())) || spotOf(BAR());
  const hide = () => { np.classList.add('flying'); setSpot(which(spot?.frame)); };
  if (!art) hide();
  const frame = F ? F.frame : from;
  const to = spot ? spot.R : scaled(from, T.shrink);
  const f = fly({ dir: 'close', from, to, r0, r1: spot ? spot.radius : r0, sh0, sh1: 0, op0, op1: spot ? 1 : 0, frame, state: now ? carry(now, to) : undefined, spring: SPRING.close, land: landClose });
  wordsOut();
  // The light fades while the cover is on its way and is gone as it lands.
  const a = f.sim.when(.3), b = f.sim.when(.95);
  backdrop(np, 0, { delay: a, duration: Math.max(120, b - a) });
  if (art) gate(art, hide);
  function landClose(f) {
    // A song change on the way: the small cover's own change, hidden under the
    // flight, is over as the flight lands with the new cover, so the two meet.
    const app = $('#app'), fr = app.classList.contains('fly-side') ? SIDE() : app.classList.contains('fly-bar') ? BAR() : null;
    fr?.getAnimations({ subtree: true }).forEach((a) => { if (a.id === 'swap') a.finish(); });
    np.hidden = true;
    np.classList.remove('morph', 'flying');
    setSpot(null);
    layer.hidden = true;
    f.anim.cancel(); f.rAnim.cancel(); f.sAnim.cancel(); f.opAnim?.cancel();
    clip.replaceChildren();
    bdAnim?.cancel(); bdAnim = null;
    words.forEach((w) => w.cancel()); words = [];
    F = null;
    api.closed();
  }
}

/** After a resize: the same flight, on to where its end is now. */
function retarget() {
  const now = stateNow();
  if (F.dir === 'open') {
    const m = measure(npCover());
    fly({ ...F, from: now.rect, to: m.R, r0: now.r, r1: m.radius, sh0: now.sh, sh1: 1, op0: now.op, op1: 1, frame: m.R, state: carry(now, m.R), spring: SPRING.open, land: F.land });
  } else {
    const spot = (api.sidePanel() && spotOf(SIDE())) || spotOf(BAR());
    setSpot(which(spot?.frame));
    const to = spot ? spot.R : scaled(now.rect, T.shrink);
    fly({ ...F, from: now.rect, to, r0: now.r, r1: spot ? spot.radius : now.r, sh0: now.sh, sh1: 0, op0: now.op, op1: spot ? 1 : 0, frame: F.frame, state: carry(now, to), spring: SPRING.close, land: F.land });
  }
}
