/* A cover seen big (December 2026: to take a closer look at a playlist's
   pictures). A click on a page header's cover (or on one of a mosaic's four)
   (or on the full view's cover, the playing song's: December 2026, "in dieser Ansicht auch")
   lifts that picture out of its place and grows it to fit the window on a
   dimmed canvas, on the settle spring; the full size picture (`data-big`)
   takes over once it has loaded. Its corners stay the size they look on the
   page while it grows, and turn into the big picture's own ("the corner
   radius should satisfyingly adjust"); going back they turn back.

   Looking closer, like a free camera (December 2026):
   - the wheel zooms in and out around the pointer (1x to 8x), smoothly;
   - dragging with the middle button (or the left one) moves the picture;
   - two fingers pinch and move it, the picture staying under the fingers;
     a double tap zooms in there or back out;
   - past an edge or a zoom limit it gives way a little and springs back on
     release; a flick carries on a bit.
   A click (or tap) puts it back where it came from, once it is zoomed out; a
   click on a zoomed picture zooms it back out first. Escape or the back key
   always put it back. The arrows go through a mosaic's pictures.
   Reduced motion: it fades in and out where it lands, and zoom has no glide. */
import { SETTLE, still } from './change.js';

// The full view's cover only on the computer: on the phone layout the cover is swiped and double tapped.
const SEL = '.hero .cover img, #npCover:not(.swap-old) img';
const narrow = matchMedia('(max-width: 760px)');
const PAD = 48; // px kept free around the big picture
const R_BIG = 14; // the big picture's corner radius, as it looks
const Z_MAX = 8;
const OMEGA = 22; // the settle spring (critically damped), as in change.js
let V = null; // { el: the picture clicked, all: its mosaic's pictures, i, back }
let box, pic;
let from = null, openedAt = 0; // what was clicked last, and when
let B = null; // the big picture's resting place (zoom 1)
const cur = { z: 1, x: 0, y: 0 }, vel = { z: 0, x: 0, y: 0 }, goal = { z: 1, x: 0, y: 0 };
let raf = 0, last = 0;
let sharpen = null; // app.js: a drawn cover drawn again at the size it shows at

export function initViewer({ label = 'Cover', sharpen: sh = null } = {}) {
  sharpen = sh;
  box = document.createElement('div');
  box.className = 'viewer';
  box.hidden = true;
  box.setAttribute('role', 'dialog');
  box.setAttribute('aria-modal', 'true');
  box.setAttribute('aria-label', label);
  box.tabIndex = -1;
  pic = document.createElement('img');
  pic.alt = '';
  pic.draggable = false;
  box.append(pic);
  document.body.append(box);

  document.addEventListener('click', (e) => {
    const img = e.target.closest?.(SEL);
    if (!img || V || !img.complete || !img.naturalWidth) return;
    if (img.closest('#npCover') && (narrow.matches || !img.closest('.np.open'))) return;
    e.preventDefault();
    open(img);
  });
  gestures();
  // The first click of a double click on the playing song's cover opened this: the double click is the cover's.
  box.addEventListener('dblclick', (e) => {
    if (openedAt < performance.now() - 600 || !from?.closest('#npCover')) return;
    from.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true, clientX: e.clientX, clientY: e.clientY }));
  });
  document.addEventListener('keydown', (e) => {
    if (!V) return;
    if (e.key === 'Escape' || e.key === 'BrowserBack') { e.preventDefault(); e.stopImmediatePropagation(); close(); }
    else if ((e.key === 'ArrowRight' || e.key === 'ArrowLeft') && V.all.length > 1) {
      e.preventDefault(); e.stopImmediatePropagation();
      show((V.i + (e.key === 'ArrowRight' ? 1 : V.all.length - 1)) % V.all.length);
    } else if (e.key === '+' || e.key === '=' || e.key === '-') {
      e.preventDefault();
      zoomAt(innerWidth / 2, innerHeight / 2, e.key === '-' ? 1 / 1.6 : 1.6);
    } else if (e.key === '0') { e.preventDefault(); fit(); }
    else if (e.key === 'Tab') e.preventDefault();
  }, true);
  // The page moving under it (a redraw, another page) ends the view where it is.
  addEventListener('hashchange', () => { if (V) close(true); });
  addEventListener('resize', () => { if (V) { place(); jump({ z: 1, x: 0, y: 0 }); } });
}

/* ------------------------------------------------------------ places */

/** The place the picture takes: as big as the window allows, its own shape kept. */
function target(img) {
  const side = Math.min(innerWidth - PAD * 2, innerHeight - PAD * 2);
  const r = img.naturalHeight / img.naturalWidth || 1;
  const w = r > 1 ? side / r : side, h = r > 1 ? side : side * r;
  return { left: (innerWidth - w) / 2, top: (innerHeight - h) / 2, width: w, height: h };
}
function place() {
  B = target(V.el);
  Object.assign(pic.style, { left: B.left + 'px', top: B.top + 'px', width: B.width + 'px', height: B.height + 'px' });
  return B;
}
/** The four corners a picture shows on the page: a cover's own radius, and on a
    mosaic's picture only the corner it shares with the cover. tl, tr, br, bl in px. */
function cornersOf(img) {
  const cov = img.closest('.cover');
  const R = parseFloat(getComputedStyle(cov).borderTopLeftRadius) || 0;
  const a = img.getBoundingClientRect(), c = cov.getBoundingClientRect();
  const near = (p, q) => Math.abs(p - q) < 2;
  return [
    near(a.left, c.left) && near(a.top, c.top),
    near(a.right, c.right) && near(a.top, c.top),
    near(a.right, c.right) && near(a.bottom, c.bottom),
    near(a.left, c.left) && near(a.bottom, c.bottom),
  ].map((on) => (on ? R : 0));
}
const CORNERS = ['borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomRightRadius', 'borderBottomLeftRadius'];
/** Corners that look `r` px (each) on a picture scaled by sx, sy. */
const corners = (r, sx, sy) => Object.fromEntries(CORNERS.map((k, i) => [k, `${r[i] / sx}px ${r[i] / sy}px`]));

/** The flight between the picture's place on the page and its big place: keyframes whose
    corners look the size they should at every step (a scaled box scales its corners too). */
function flight(el, toPage) {
  const r = el.getBoundingClientRect();
  const sx0 = r.width / B.width, sy0 = r.height / B.height;
  const x0 = r.left - B.left, y0 = r.top - B.top;
  const small = cornersOf(el), big = [R_BIG, R_BIG, R_BIG, R_BIG];
  // From where it is now (perhaps zoomed) when it goes back.
  const s = toPage ? { z: cur.z, x: cur.x, y: cur.y } : { z: 1, x: 0, y: 0 };
  const N = 16, frames = [];
  for (let k = 0; k <= N; k++) {
    const p = toPage ? 1 - k / N : k / N; // 0 on the page, 1 big
    const sx = sx0 + (s.z - sx0) * p, sy = sy0 + (s.z - sy0) * p;
    const x = x0 + (s.x - x0) * p, y = y0 + (s.y - y0) * p;
    const look = small.map((v, i) => v + (big[i] - v) * p);
    frames.push({ offset: k / N, transform: `translate(${x}px, ${y}px) scale(${sx}, ${sy})`, ...corners(look, sx, sy) });
  }
  return frames;
}

/* ------------------------------------------------------------ open, close */

function open(img) {
  const all = [...img.closest('.cover').querySelectorAll('img')];
  V = { el: img, all, i: all.indexOf(img), back: document.activeElement };
  from = img;
  openedAt = performance.now();
  pic.src = img.currentSrc || img.src;
  box.hidden = false;
  place();
  jump({ z: 1, x: 0, y: 0 });
  upgrade(img);
  sharper(img);
  img.style.visibility = 'hidden';
  if (still()) box.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 160, easing: 'ease' });
  else {
    box.animate([{ backgroundColor: 'transparent' }, {}], { duration: 220, easing: 'ease' });
    pic.animate(flight(img, false), SETTLE);
  }
  box.focus({ preventScroll: true });
}
/** The full size picture, once it is here (a mosaic's are 480 px, a song's cover may be bigger). */
function upgrade(img) {
  const big = img.dataset.big;
  if (!big || big === pic.src) return;
  const want = V;
  const im = new Image();
  im.onload = () => { if (V === want && V.el === img && !V.sharp) pic.src = big; };
  im.src = big;
}
/** A drawn cover is drawn again as big as it shows here (a playlist's header is 640 px). */
function sharper(img) {
  const want = V;
  sharpen?.(img, Math.max(B.width, B.height))?.then((url) => {
    if (url && V === want && V.el === img) { V.sharp = true; pic.src = url; }
  });
}
function show(i) {
  V.el.style.visibility = '';
  V.i = i;
  V.el = V.all[i];
  V.el.style.visibility = 'hidden';
  pic.src = V.el.currentSrc || V.el.src;
  place();
  jump({ z: 1, x: 0, y: 0 });
  V.sharp = false;
  upgrade(V.el);
  sharper(V.el);
  if (!still()) pic.animate([{ opacity: .4 }, { opacity: 1 }], { duration: 180, easing: 'ease-out' });
}
function close(now = false) {
  const v = V;
  if (!v || v.closing) return;
  cancelAnimationFrame(raf); raf = 0;
  const done = () => { V = null; box.hidden = true; pic.removeAttribute('src'); v.el.style.visibility = ''; jump({ z: 1, x: 0, y: 0 }); };
  const there = v.el.isConnected && v.el.getBoundingClientRect().width;
  V = { ...v, closing: true };
  if (now || still() || !there) {
    if (now) done();
    else box.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 140, easing: 'ease' }).onfinish = done;
  } else {
    box.animate([{}, { backgroundColor: 'transparent' }], { duration: 200, easing: 'ease', fill: 'forwards' });
    const a = pic.animate(flight(v.el, true), { ...SETTLE, fill: 'forwards' });
    a.onfinish = () => { done(); a.cancel(); box.getAnimations().forEach((x) => x.cancel()); };
  }
  v.back?.focus?.({ preventScroll: true });
}

/* ------------------------------------------------------------ the camera */

/** Where the picture may rest at zoom z: centred while it fits the window, else no gap at an edge. */
function bounds(z) {
  const W = B.width * z, H = B.height * z;
  const ax = W <= innerWidth ? [(innerWidth - W) / 2 - B.left, (innerWidth - W) / 2 - B.left] : [innerWidth - W - B.left, -B.left];
  const ay = H <= innerHeight ? [(innerHeight - H) / 2 - B.top, (innerHeight - H) / 2 - B.top] : [innerHeight - H - B.top, -B.top];
  return { ax, ay };
}
const clamp = (v, [lo, hi]) => Math.min(hi, Math.max(lo, v));
/** Past a limit it gives way less and less (a rubber band). */
const give = (v, [lo, hi], k = 0.35) => (v < lo ? lo - (lo - v) * k : v > hi ? hi + (v - hi) * k : v);
const giveZ = (z) => (z < 1 ? 1 - (1 - z) * 0.4 : z > Z_MAX ? Z_MAX + (z - Z_MAX) * 0.25 : z);
/** A resting place for a camera: zoom within 1 to Z_MAX, the picture within bounds. */
function rest(c) {
  const z = Math.min(Z_MAX, Math.max(1, c.z));
  // Zooming back toward 1 keeps the point at the window's centre where it was.
  const k = z / c.z, cx = innerWidth / 2 - B.left, cy = innerHeight / 2 - B.top;
  const x = cx - (cx - c.x) * k, y = cy - (cy - c.y) * k;
  const { ax, ay } = bounds(z);
  return { z, x: clamp(x, ax), y: clamp(y, ay) };
}

function paint() {
  const z = cur.z;
  pic.style.transform = z === 1 && !cur.x && !cur.y ? '' : `translate(${cur.x}px, ${cur.y}px) scale(${z})`;
  // Corners that look R_BIG however far it is zoomed.
  pic.style.borderRadius = `${R_BIG / z}px`;
  box.classList.toggle('zoomed', z > 1.01);
}
function jump(c) {
  Object.assign(cur, c); Object.assign(goal, c);
  vel.z = vel.x = vel.y = 0;
  cancelAnimationFrame(raf); raf = 0;
  paint();
}
/** Glide to `goal` on the settle spring, from the speed it has. */
function glide() {
  if (still()) return jump({ ...goal });
  if (raf) return;
  last = performance.now();
  const step = (now) => {
    let dt = Math.min(0.05, (now - last) / 1000);
    last = now;
    while (dt > 0) {
      const h = Math.min(dt, 1 / 240);
      for (const k of ['z', 'x', 'y']) {
        const a = -2 * OMEGA * vel[k] - OMEGA * OMEGA * (cur[k] - goal[k]);
        vel[k] += a * h;
        cur[k] += vel[k] * h;
      }
      dt -= h;
    }
    const near = Math.abs(cur.z - goal.z) < 1e-3 && Math.abs(cur.x - goal.x) < 0.3 && Math.abs(cur.y - goal.y) < 0.3
      && Math.abs(vel.x) < 5 && Math.abs(vel.y) < 5 && Math.abs(vel.z) < 0.01;
    if (near) { Object.assign(cur, goal); vel.z = vel.x = vel.y = 0; raf = 0; paint(); return; }
    paint();
    raf = requestAnimationFrame(step);
  };
  raf = requestAnimationFrame(step);
}
/** Zoom by `f` keeping the point (px, py) of the window where it is. */
function zoomAt(px, py, f) {
  const z = Math.min(Z_MAX, Math.max(1, goal.z * f));
  const ux = (px - B.left - goal.x) / goal.z, uy = (py - B.top - goal.y) / goal.z;
  const x = px - B.left - z * ux, y = py - B.top - z * uy;
  const { ax, ay } = bounds(z);
  Object.assign(goal, { z, x: clamp(x, ax), y: clamp(y, ay) });
  glide();
}
function fit() { Object.assign(goal, { z: 1, x: 0, y: 0 }); glide(); }

/* ------------------------------------------------------------ gestures */

function gestures() {
  box.addEventListener('wheel', (e) => {
    if (!V || V.closing) return;
    e.preventDefault();
    const d = e.deltaY * (e.deltaMode === 1 ? 33 : e.deltaMode === 2 ? innerHeight : 1);
    // A touchpad pinch comes as a wheel with Ctrl: finer steps.
    zoomAt(e.clientX, e.clientY, Math.exp(-d * (e.ctrlKey ? 0.01 : 0.0022)));
  }, { passive: false });
  // The middle button's own scrolling (autoscroll) never starts here.
  box.addEventListener('mousedown', (e) => { if (e.button === 1) e.preventDefault(); });
  box.addEventListener('auxclick', (e) => e.preventDefault());

  const P = new Map(); // pointer id → { x, y }
  let g = null; // the gesture: { x0, y0, c0, d0, mx, my, ux, uy, moved, track }
  let tap = { at: 0, x: 0, y: 0 }, tapTimer = 0;
  const start = () => {
    const pts = [...P.values()];
    const mx = pts.reduce((a, p) => a + p.x, 0) / pts.length, my = pts.reduce((a, p) => a + p.y, 0) / pts.length;
    const d0 = pts.length > 1 ? Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y) : 0;
    cancelAnimationFrame(raf); raf = 0;
    Object.assign(goal, cur);
    vel.z = vel.x = vel.y = 0;
    // The point of the picture under the fingers (in its own, unzoomed px).
    g = { mx, my, d0, z0: cur.z, ux: (mx - B.left - cur.x) / cur.z, uy: (my - B.top - cur.y) / cur.z, moved: g?.moved || false, track: [] };
  };
  box.addEventListener('pointerdown', (e) => {
    if (!V || V.closing || (e.button !== 0 && e.button !== 1)) return;
    e.preventDefault();
    box.setPointerCapture(e.pointerId);
    P.set(e.pointerId, { x: e.clientX, y: e.clientY, type: e.pointerType });
    start();
  });
  box.addEventListener('pointermove', (e) => {
    if (!g || !P.has(e.pointerId)) return;
    P.set(e.pointerId, { x: e.clientX, y: e.clientY, type: e.pointerType });
    const pts = [...P.values()];
    const mx = pts.reduce((a, p) => a + p.x, 0) / pts.length, my = pts.reduce((a, p) => a + p.y, 0) / pts.length;
    if (!g.moved && Math.hypot(mx - g.mx, my - g.my) < (e.pointerType === 'mouse' ? 4 : 8) && pts.length < 2) return;
    g.moved = true;
    const raw = pts.length > 1 && g.d0 ? g.z0 * Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y) / g.d0 : g.z0;
    const z = giveZ(raw);
    // The same point of the picture stays under the fingers (or the pointer).
    const x = mx - B.left - z * g.ux, y = my - B.top - z * g.uy;
    const { ax, ay } = bounds(Math.min(Z_MAX, Math.max(1, z)));
    Object.assign(cur, { z, x: give(x, ax), y: give(y, ay) });
    paint();
    const now = performance.now();
    g.track.push({ t: now, x: cur.x, y: cur.y });
    while (g.track.length > 2 && now - g.track[0].t > 90) g.track.shift();
  });
  const end = (e) => {
    if (!P.has(e.pointerId)) return;
    const type = P.get(e.pointerId).type;
    P.delete(e.pointerId);
    if (P.size) { start(); return; } // one finger lifted: the other carries on
    const moved = g?.moved;
    const track = g?.track || [];
    g = null;
    if (e.type === 'pointercancel') { Object.assign(goal, rest(cur)); return glide(); }
    if (moved) {
      // A flick carries on a little, then rests within bounds.
      const a = track[0], b = track.at(-1);
      const dt = a && b ? (b.t - a.t) / 1000 : 0;
      if (dt > 0.01 && cur.z >= 1 && cur.z <= Z_MAX) {
        vel.x = (b.x - a.x) / dt; vel.y = (b.y - a.y) / dt;
      }
      Object.assign(goal, rest({ z: cur.z, x: cur.x + vel.x * 0.12, y: cur.y + vel.y * 0.12 }));
      return glide();
    }
    if (e.button === 1) return; // a middle click alone does nothing
    // A tap or click: a double tap zooms there or back out; a single one zooms
    // back out when zoomed, else puts the picture back.
    if (type !== 'mouse') {
      const now = performance.now();
      if (now - tap.at < 300 && Math.hypot(e.clientX - tap.x, e.clientY - tap.y) < 30) {
        clearTimeout(tapTimer); tap.at = 0;
        if (goal.z > 1.01) fit(); else zoomAt(e.clientX, e.clientY, 2.5);
        return;
      }
      tap = { at: now, x: e.clientX, y: e.clientY };
      clearTimeout(tapTimer);
      tapTimer = setTimeout(() => { if (goal.z > 1.01) fit(); else close(); }, 300);
      return;
    }
    if (goal.z > 1.01) fit(); else close();
  };
  box.addEventListener('pointerup', end);
  box.addEventListener('pointercancel', end);
}
