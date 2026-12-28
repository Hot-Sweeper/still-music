/* Song change transitions. When the current song changes (its id, never a
   seek or a pause), the surfaces that show it change with it instead of
   swapping in one frame:
   - covers: the old one stays until the new image is decoded, then the new
     one settles in from 96 % (from the side the song came from) over it while
     the old one sinks back to 97 % and fades;
   - words: the old lines leave upward, the new ones come in from below, one
     after another, each clearing a short blur as it fades; blocks under them that move because a title gained or lost
     a line glide to their place (FLIP), nothing jumps;
   - lists (Up next, Next in queue, the queue): rows keep their identity, so
     the list slides up one row, the row that leaves fades out as it goes and
     a new row fades in.
   Every step is a Web Animation on transform and opacity (on the compositor),
   tagged "swap", so a new change measures where things are on screen, cancels
   what runs and starts from there: fast skipping never stacks or jumps.
   Reduced motion: plain short crossfades, nothing travels. */

const reduce = matchMedia('(prefers-reduced-motion: reduce)');
const root = getComputedStyle(document.documentElement);
const token = (name, or) => root.getPropertyValue(name).trim() || or;
export const EASE = token('--ease', 'cubic-bezier(.16, 1, .3, 1)');
export const EASE_OUT = token('--ease-out', 'cubic-bezier(0, 0, .58, 1)');
export const EASE_STRONG = token('--ease-out-strong', EASE);
/* Still's timings (still-browser/design/tokens.json durations: peekEnter 320,
   peekExit 160, segmentSlide 240, sheetEnter 380) and its page strip spring
   (springs.STRIP_SPRING, omega 22, critically damped), the same spring the
   phone's cover swipe settles on. As a CSS linear() curve: until the spring
   is within half a percent (7.5 / omega, about 340 ms). */
const STRIP = 22;
const springCurve = (omega, n = 28) => {
  const end = 7.5 / omega, pts = [];
  for (let i = 0; i <= n; i++) { const w = omega * end * i / n; pts.push(i === n ? 1 : +(1 - (1 + w) * Math.exp(-w)).toFixed(4)); }
  return { easing: `linear(${pts.join(', ')})`, duration: Math.round(end * 1000) };
};
export const SETTLE = springCurve(STRIP);
/** Durations (ms), see DESIGN.md "Song changes". */
export const D = { blur: 160, settle: SETTLE.duration, coverFade: 240, coverOut: 380, textOut: 160, textIn: 320, textFade: 240, listFade: 160, fade: 240, plain: 160 };

/* What runs is kept here rather than asked with getAnimations() or
   getComputedStyle(), which would make the browser work out styles first:
   an element at rest is read from its own style, for free. */
const LIVE = new WeakMap();
const run = (el, frames, opts) => {
  const a = el.animate(frames, { id: 'swap', ...opts });
  let set = LIVE.get(el);
  if (!set) LIVE.set(el, (set = new Set()));
  set.add(a);
  const done = () => set.delete(a);
  a.finished.then(done, done);
  return a;
};
const moving = (el) => LIVE.get(el)?.size > 0;
const stop = (el) => { const set = LIVE.get(el); if (set) { for (const a of [...set]) a.cancel(); set.clear(); } };
/** Opacity and transform as they show now: computed only while something moves them. */
const shown = (el) => {
  if (!moving(el)) return { o: el.style.opacity || '1', t: el.style.transform || 'none' };
  const cs = getComputedStyle(el);
  return { o: cs.opacity, t: cs.transform };
};
/** Shows as it would with no transition: fully there, not moved (the side cover breathes at scale(1)). */
const atRest = (el) => {
  if (el.style.opacity !== '' && +el.style.opacity !== 1) return false;
  const t = el.style.transform;
  if (!t || t === 'none') return true;
  try { return new DOMMatrix(t).isIdentity; } catch { return false; }
};
const cleared = (a, fn) => a.finished.then(fn, () => {});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
export const still = () => reduce.matches;

/** Resolves once a cover can be shown whole: a drawing still on its way
    (sound-drawn covers) has arrived and its image is decoded. Never waits
    longer than `max`, so a slow cover can not hold the change back. */
export function ready(el, max = 450) {
  const wait = (async () => {
    if (el.classList.contains('pending')) {
      await new Promise((done) => {
        const mo = new MutationObserver(() => { if (!el.classList.contains('pending')) { mo.disconnect(); done(); } });
        mo.observe(el, { attributes: true, attributeFilter: ['class'] });
        setTimeout(() => { mo.disconnect(); done(); }, max);
      });
    }
    const img = el.querySelector('img');
    if (img) { img.loading = 'eager'; await img.decode().catch(() => {}); }
  })();
  return Promise.race([wait, sleep(max)]);
}

/* ---------------------------------------------------------------- covers */
const HOST = new WeakMap(); // cover frame -> { n, ghost }
const hostOf = (el) => { let s = HOST.get(el); if (!s) HOST.set(el, (s = { n: 0, ghost: null })); return s; };

/** Holds an element exactly as it shows now (mid animation too) and keeps it. */
function freeze(el) {
  const { o, t } = shown(el);
  stop(el);
  el.style.opacity = o;
  el.style.transform = t === 'none' ? '' : t;
  el.removeAttribute('id');
  el.removeAttribute('data-swap');
  el.classList.add('swap-old');
  el.setAttribute('aria-hidden', 'true');
  el.inert = true;
  return el;
}

/** First half of a cover change: what shows now becomes the leaving cover.
    A cover that was still waiting to show (skipped past before it decoded)
    goes at once and the one before it stays the leaving one. */
export function coverOut(old) {
  const host = old.parentElement, s = hostOf(host);
  s.n++;
  let ghost;
  if (old.dataset.swap === 'wait' && s.ghost?.isConnected) { old.remove(); ghost = s.ghost; }
  else ghost = freeze(old);
  s.ghost = ghost;
  // Fast skipping: at most two covers leave at once, older ones go.
  const gone = host.querySelectorAll(':scope > .swap-old');
  for (let i = 0; i < gone.length - 2; i++) gone[i].remove();
  return ghost;
}

/** Second half: `el` (already in the frame, after the leaving one) waits for
    its image, then settles in over the old one, which sinks back and fades.
    `same`: it shows the same picture, so once decoded it simply takes over. */
export function coverIn(ghost, el, { dir = 1, travel = .03, from = .96, out = .97, axis = 'x', same = false, onStart } = {}) {
  const s = hostOf(el.parentElement), n = s.n;
  el.dataset.swap = 'wait';
  el.style.opacity = '0';
  ready(el).then(() => {
    if (s.n !== n || !el.isConnected) return; // a newer change took over
    el.removeAttribute('data-swap');
    el.style.opacity = '';
    onStart?.();
    // The same picture (the next song from the same album), the old one at rest: it only takes its place.
    if (same && atRest(ghost)) { ghost.remove(); if (s.ghost === ghost) s.ghost = null; return; }
    const o = ghost.style.opacity === '' ? 1 : +ghost.style.opacity;
    let a;
    if (still()) {
      run(el, [{ opacity: 0 }, { opacity: 1 }], { duration: D.plain, easing: EASE_OUT });
      a = run(ghost, [{ opacity: o }, { opacity: 0 }], { duration: D.plain, easing: EASE_OUT, fill: 'forwards' });
    } else {
      const x = (p) => `${(p * 100).toFixed(2)}%`, tr = axis === 'y' ? 'translateY' : 'translateX';
      run(el, [{ opacity: 0 }, { opacity: 1 }], { duration: D.coverFade, easing: EASE_OUT });
      run(el, [{ transform: `${tr}(${x(dir * travel)}) scale(${from})` }, { transform: 'none' }], SETTLE);
      // The old cover stays solid while the new one covers it, so the frame never dims.
      a = run(ghost, [{ opacity: o, transform: ghost.style.transform || 'none' }, { opacity: o, offset: .3 },
        { opacity: 0, transform: `${tr}(${x(-dir * travel * .7)}) scale(${out})` }], { duration: D.coverOut, easing: EASE, fill: 'forwards' });
    }
    cleared(a, () => { ghost.remove(); if (s.ghost === ghost) s.ghost = null; });
  });
}

/** The frame shows something new without a song change (a drawing arrived): no transition. */
export function coverReset(host) {
  const s = hostOf(host);
  s.n++;
  s.ghost = null;
  host.querySelectorAll(':scope > .swap-old').forEach((g) => g.remove());
}

/* ----------------------------------------------------------------- words */
const ghostOf = (box) => {
  const g = box.cloneNode(true);
  g.removeAttribute('id');
  g.querySelectorAll('[id]').forEach((e) => e.removeAttribute('id'));
  g.querySelectorAll('[data-like]').forEach((e) => e.removeAttribute('data-like'));
  g.classList.add('swap-ghost');
  g.setAttribute('aria-hidden', 'true');
  g.inert = true;
  return g;
};

/** Before the words of `box` change: a copy of them, just as they show, leaves
    (up for the next song, down for the one before). Returns what brings the
    new words in, to be called once they are in place. */
export function textOut(box, dir = 1) {
  const host = box?.parentElement;
  if (!host || !box.offsetParent) return null;
  const parts = [...box.children];
  const now = parts.map(shown);
  parts.forEach(stop);
  const hr = host.getBoundingClientRect(), br = box.getBoundingClientRect();
  const g = ghostOf(box);
  // A line scrolling (marquee.js) leaves from where it stands, not from its start.
  const rolls = g.querySelectorAll('.mq-run .mq-r');
  if (rolls.length) box.querySelectorAll('.mq-run .mq-r').forEach((r, i) => { if (rolls[i]) rolls[i].style.transform = getComputedStyle(r).transform; });
  Object.assign(g.style, {
    position: 'absolute', margin: '0', pointerEvents: 'none',
    left: `${br.left - hr.left - host.clientLeft}px`, top: `${br.top - hr.top - host.clientTop}px`, width: `${br.width}px`, height: `${br.height}px`,
  });
  host.append(g);
  const old = host.querySelectorAll(':scope > .swap-ghost');
  for (let i = 0; i < old.length - 2; i++) old[i].remove();
  let left = null;
  [...g.children].forEach((p, i) => {
    const from = { opacity: now[i]?.o ?? 1, transform: now[i]?.t || 'none' };
    left = still()
      ? run(p, [from, { opacity: 0, transform: from.transform }], { duration: D.plain, easing: EASE_OUT, fill: 'forwards' })
      : run(p, [{ ...from, filter: 'blur(0)' }, { opacity: 0, transform: `translateY(${-dir * 6}px)`, filter: 'blur(3px)' }], { duration: D.textOut, delay: i * 20, easing: EASE, fill: 'forwards' });
  });
  if (left) cleared(left, () => g.remove()); else g.remove();
  return () => {
    [...box.children].forEach((p, i) => {
      if (still()) return run(p, [{ opacity: 0 }, { opacity: 1 }], { duration: D.plain, easing: EASE_OUT, fill: 'backwards' });
      const delay = 30 + i * 25;
      // The fade and a 4 px blur clear in the first half; the 6 px settle on Still's ease.
      run(p, [{ opacity: 0 }, { opacity: 1 }], { duration: D.textFade, delay, easing: EASE_OUT, fill: 'backwards' });
      run(p, [{ filter: 'blur(4px)' }, { filter: 'blur(0)' }], { duration: D.blur, delay, easing: EASE_OUT, fill: 'backwards' });
      run(p, [{ transform: `translateY(${dir * 6}px)` }, { transform: 'none' }], { duration: D.textIn, delay, easing: EASE, fill: 'backwards' });
    });
  };
}

/** Fades content that was replaced in place (chips, cards): opacity only. */
export function fadeIn(els, { delay = 60, step = 30 } = {}) {
  [...els].forEach((el, i) => {
    run(el, [{ opacity: 0 }, { opacity: 1 }], { duration: still() ? D.plain : D.fade, delay: still() ? 0 : delay + i * step, easing: EASE_OUT, fill: 'backwards' });
  });
}

/* ---------------------------------------------------------- blocks, lists */
const posIn = (el, ref, rr) => { const r = el.getBoundingClientRect(); return [r.left - rr.left, r.top - rr.top + ref.scrollTop]; };

/** Blocks that may move when something before them changes size (a title
    with one more line, a heart after a shorter title): where they show now;
    the returned function glides them from there to their new place. */
export function blocksOut(els, ref) {
  if (!ref?.offsetParent) return null;
  const rr = ref.getBoundingClientRect();
  const was = new Map([...els].map((el) => [el, posIn(el, ref, rr)]));
  was.forEach((_, el) => stop(el));
  return () => {
    if (still() || !ref.isConnected) return;
    const r2 = ref.getBoundingClientRect();
    for (const [el, [x, y]] of was) {
      if (!el.isConnected) continue;
      const [x2, y2] = posIn(el, ref, r2);
      const dx = x - x2, dy = y - y2;
      if (Math.abs(dx) > .5 || Math.abs(dy) > .5) run(el, [{ transform: `translate(${dx}px, ${dy}px)` }, { transform: 'none' }], SETTLE);
    }
  };
}

/** Blocks that change place and size with the layout (the full view turning
    portrait or back): where they show now on screen; the returned function
    brings them to their new place. Blocks marked `data-glide="scale"` (the
    cover) glide there on the spring, growing or shrinking from their old size.
    The others would cross the cover on the way, so they fade in where they
    land, coming the last few pixels from the side they came from. */
export function layoutOut(els) {
  const was = new Map([...els].map((el) => { stop(el); return [el, el.getBoundingClientRect()]; }));
  return () => {
    if (still()) return;
    const near = (d) => Math.max(-24, Math.min(24, d));
    for (const [el, a] of was) {
      if (!el.isConnected || !a.width) continue;
      const b = el.getBoundingClientRect();
      if (!b.width) continue;
      if (el.dataset.glide === 'scale') {
        // Centre to centre, so the scale (around the centre) lands on the old box.
        const s = a.width / b.width;
        const dx = a.left + a.width / 2 - (b.left + b.width / 2), dy = a.top + a.height / 2 - (b.top + b.height / 2);
        if (Math.abs(dx) < .5 && Math.abs(dy) < .5 && Math.abs(s - 1) < .002) continue;
        run(el, [{ transform: `translate(${dx}px, ${dy}px) scale(${s})` }, { transform: 'none' }], SETTLE);
        continue;
      }
      const dx = a.left - b.left, dy = a.top - b.top;
      if (Math.abs(dx) < .5 && Math.abs(dy) < .5) continue;
      run(el, [{ opacity: 0 }, { opacity: 1 }], { duration: D.fade, delay: 120, easing: EASE_OUT, fill: 'backwards' });
      run(el, [{ transform: `translate(${near(dx)}px, ${near(dy)}px)` }, { transform: 'none' }], { ...SETTLE, delay: 120, fill: 'backwards' });
    }
  };
}

/** A list whose rows carry `data-key` (the same song keeps its key): before it
    changes, where every row shows; the returned function slides the rows that
    stayed from there, lets the rows that left fade out moving with them and
    fades the new ones in. Only rows on screen are animated. `start`: leaving
    rows are laid over the list at its start (a card whose last row has its
    own margin), else at its end. `travel`: how far, in rows, a row that
    leaves or comes moves when no row stayed to say (a one row list); `fade`:
    how long the leaving one takes to go. */
export function listOut(box, sel, { start = false, travel = .6, fade = D.listFade } = {}) {
  if (!box?.offsetParent) return null;
  const br = box.getBoundingClientRect();
  if (!br.height) return null;
  const at = (r, b) => r.top - b.top - box.clientTop + box.scrollTop;
  const first = new Map();
  for (const el of box.querySelectorAll(sel)) {
    const r = el.getBoundingClientRect();
    first.set(el.dataset.key, { el, y: at(r, br), x: r.left - br.left - box.clientLeft + box.scrollLeft, w: r.width, h: r.height, vis: r.bottom > br.top && r.top < br.bottom });
  }
  // A row held by a drag (reorder.js) lets go here: it glides on from where it shows.
  for (const f of first.values()) { stop(f.el); f.el.style.transform = ''; f.el.style.transition = ''; }
  return (dir = 1) => {
    if (!box.isConnected) return;
    const b2 = box.getBoundingClientRect();
    if (still()) {
      if (first.size) run(box, [{ opacity: .35 }, { opacity: 1 }], { duration: D.plain, easing: EASE_OUT });
      return;
    }
    const now = [...box.querySelectorAll(sel)].map((el) => {
      const r = el.getBoundingClientRect();
      return { el, f: first.get(el.dataset.key), y: at(r, b2), h: r.height, vis: r.bottom > b2.top && r.top < b2.bottom };
    });
    const kept = new Set(now.map((n) => n.el.dataset.key));
    // How far the rows that stayed moved: usually one row up.
    const moved = now.filter((n) => n.f).map((n) => n.y - n.f.y).filter((d) => Math.abs(d) > .5).sort((a, b) => a - b);
    const shift = moved.length ? moved[moved.length >> 1] : null;
    for (const n of now) {
      if (n.f) {
        const d = n.f.y - n.y;
        if (Math.abs(d) > .5 && (n.f.vis || n.vis)) run(n.el, [{ transform: `translateY(${d}px)` }, { transform: 'none' }], SETTLE);
      } else if (n.vis && first.size) {
        const from = -(shift ?? -dir * n.h * travel);
        run(n.el, [{ opacity: 0 }, { opacity: 1 }], { duration: D.fade, delay: 80, easing: EASE_OUT, fill: 'backwards' });
        run(n.el, [{ transform: `translateY(${from}px)` }, { transform: 'none' }], { ...SETTLE, fill: 'backwards' });
      }
    }
    for (const [key, f] of first) {
      if (kept.has(key) || f.el.isConnected || !f.vis) continue;
      const g = f.el;
      g.classList.add('swap-ghost');
      g.removeAttribute('data-key');
      g.setAttribute('aria-hidden', 'true');
      g.inert = true;
      Object.assign(g.style, { position: 'absolute', top: `${f.y}px`, left: `${f.x}px`, width: `${f.w}px`, margin: '0', pointerEvents: 'none' });
      if (start) box.prepend(g); else box.append(g);
      const to = shift ?? -dir * f.h * travel;
      run(g, [{ transform: 'none' }, { transform: `translateY(${to}px)` }], { ...SETTLE, fill: 'forwards' });
      cleared(run(g, [{ opacity: 1 }, { opacity: 0 }], { duration: fade, easing: EASE_OUT, fill: 'forwards' }), () => g.remove());
    }
    const ghosts = box.querySelectorAll(':scope > .swap-ghost');
    for (let i = 0; i < ghosts.length - 6; i++) ghosts[i].remove();
  };
}

/* ------------------------------------------------------------ long lists */
/** The key a row of a long list goes by: its own key (a playlist's copy of a song), else its song. */
export const rowKey = (el) => el.getAttribute('data-key') ?? el.getAttribute('data-id');

/** The children of `box` (rows in reading order, leaving rows aside) that show between `top` and
    `bottom` on screen, each with its box. Found by halving, so a list of thousands of rows costs
    about as much as one of ten. */
export function rowsNear(box, top, bottom) {
  const kids = [];
  for (const c of box.children) if (!c.classList.contains('swap-ghost')) kids.push(c);
  let lo = 0, hi = kids.length;
  while (lo < hi) { const m = (lo + hi) >> 1; if (kids[m].getBoundingClientRect().bottom <= top) lo = m + 1; else hi = m; }
  const out = [];
  for (let i = lo; i < kids.length; i++) {
    const r = kids[i].getBoundingClientRect();
    if (r.top >= bottom) break;
    out.push([kids[i], r]);
  }
  return out;
}

/** How rows near the visible part change, from where they were (`first`) to where they are (`now`):
    which glide and by how much, which come and which go. Both are lists of { k, x, y, vis }. */
export function glidePlan(first, now) {
  const was = new Map(first.map((f) => [f.k, f])), here = new Set(now.map((n) => n.k));
  const move = [], come = [];
  for (const n of now) {
    const f = was.get(n.k);
    if (!f) { if (n.vis) come.push(n); continue; }
    const dx = f.x - n.x, dy = f.y - n.y;
    if ((Math.abs(dx) > .5 || Math.abs(dy) > .5) && (f.vis || n.vis)) move.push({ ...n, dx, dy });
  }
  const go = first.filter((f) => !here.has(f.k) && f.vis);
  // How far the rows that stayed moved, most of them: a row coming in at an edge comes along with them.
  const ys = move.map((m) => -m.dy).sort((a, b) => a - b);
  return { move, come, go, shift: ys.length ? ys[ys.length >> 1] : 0 };
}

/** A long list (a page's songs, the library) about to change: rows near what shows are measured,
    so when songs go, come or change places the rows that stayed glide to their new places on the
    spring, rows that went fade where they stood and new ones fade in. `scroller` is what scrolls
    the list. Rows are the children matching `sel` (a plain selector, tested on each) with a key (rowKey). The rows a drag held (reorder.js) let go
    here and glide on from where they show. Returns what animates once the list has changed. */
export function glideOut(box, sel, scroller = box) {
  if (!box?.offsetParent) return null;
  const vr = scroller.getBoundingClientRect();
  if (!vr.height) return null;
  const pad = Math.min(vr.height / 2, 360);
  const measure = (b, v) => {
    const out = [];
    for (const [el, r] of rowsNear(box, v.top - pad, v.bottom + pad)) {
      const k = el.matches(sel) ? rowKey(el) : null;
      if (k == null) continue;
      out.push({ el, k, x: r.left - b.left - box.clientLeft + box.scrollLeft, y: r.top - b.top - box.clientTop + box.scrollTop, w: r.width, h: r.height, vis: r.bottom > v.top && r.top < v.bottom });
    }
    return out;
  };
  const first = measure(box.getBoundingClientRect(), vr);
  if (!first.length) return null;
  for (const f of first) { stop(f.el); if (f.el.style.transform) f.el.style.transform = ''; if (f.el.style.transition) f.el.style.transition = ''; }
  return () => {
    if (!box.isConnected || !box.offsetParent) return;
    const v2 = scroller.getBoundingClientRect();
    const { move, come, go, shift } = glidePlan(first, measure(box.getBoundingClientRect(), v2));
    const calm = still();
    if (!calm) for (const m of move) run(m.el, [{ transform: `translate(${m.dx}px, ${m.dy}px)` }, { transform: 'none' }], SETTLE);
    for (const n of come) {
      if (n.el.classList.contains('arrive')) continue; // a song just downloaded comes in its own way
      run(n.el, [{ opacity: 0 }, { opacity: 1 }], { duration: calm ? D.plain : D.fade, delay: calm ? 0 : 80, easing: EASE_OUT, fill: 'backwards' });
      const from = Math.max(-n.h, Math.min(n.h, shift));
      if (!calm && Math.abs(from) > .5) run(n.el, [{ transform: `translateY(${-from}px)` }, { transform: 'none' }], { ...SETTLE, fill: 'backwards' });
    }
    for (const f of go) {
      // Taken out: the row itself stays a moment. Moved far away: a copy of it stays where it was.
      const g = f.el.isConnected ? f.el.cloneNode(true) : f.el;
      for (const a of ['id', 'data-key', 'data-id', 'tabindex', 'aria-current']) g.removeAttribute(a);
      g.classList.remove('arrive', 'current');
      g.classList.add('swap-ghost');
      g.setAttribute('aria-hidden', 'true');
      g.inert = true;
      Object.assign(g.style, { position: 'absolute', top: `${f.y}px`, left: `${f.x}px`, width: `${f.w}px`, height: `${f.h}px`, margin: '0', pointerEvents: 'none', transform: '' });
      // First in the list, so the rows gliding into its place pass over it.
      box.prepend(g);
      if (!calm) run(g, [{ transform: 'none' }, { transform: 'scale(.985)' }], { duration: D.listFade, easing: EASE_OUT, fill: 'forwards' });
      cleared(run(g, [{ opacity: 1 }, { opacity: 0 }], { duration: calm ? D.plain : D.listFade, easing: EASE_OUT, fill: 'forwards' }), () => g.remove());
    }
    const ghosts = box.querySelectorAll(':scope > .swap-ghost');
    for (let i = 40; i < ghosts.length; i++) ghosts[i].remove();
  };
}


/* ----------------------------------------------------------- cover shelves */
const SHELF = new WeakMap();
let resumeShelfHover = () => {};
const FLIGHT = new WeakMap();
/** Critically damped strip spring, with velocity carried through an interruption. */
export function shelfSpring(x, v, t) {
  const b = v + STRIP * x, e = Math.exp(-STRIP * t);
  return { x: (x + b * t) * e, v: (v - STRIP * b * t) * e };
}
/** A soft start, an even middle and a quiet landing. The last part is one 3 px swing.
 * Initial velocity belongs to the interrupted flight, not to the new destination. */
export function shelfTravel(x, v, t, ms) {
  const duration = ms / 1000, u = Math.max(0, Math.min(1, t / duration)), a = Math.min(1, u / .84);
  const ramp = .2;
  const area = q => .5 * (q - ramp / Math.PI * Math.sin(Math.PI * q / ramp));
  const q = a < ramp ? area(a) / .8 : a > 1 - ramp ? 1 - area(1 - a) / .8 : (a - .1) / .8;
  const speed = a < ramp ? (1 - Math.cos(Math.PI * a / ramp)) / 1.6 : a > 1 - ramp ? (1 - Math.cos(Math.PI * (1 - a) / ramp)) / 1.6 : 1.25;
  const h = u * (1 - u) ** 3, dh = (1 - u) ** 2 * (1 - 4 * u);
  const z = Math.max(0, (u - .84) / .16), over = Math.sign(x) * Math.min(3, Math.abs(x) * .012);
  const swing = u > .84 ? over * Math.sin(Math.PI * z) ** 2 : 0;
  const swingV = u > .84 ? over * Math.PI * Math.sin(2 * Math.PI * z) / (.16 * duration) : 0;
  return { x: x * (1 - q) + v * duration * h - swing,
    v: (u < .84 ? -x * speed / (.84 * duration) : 0) + v * dh - swingV };
}
export const shelfTravelMs = steps => Math.min(520, 420 + Math.max(0, steps - 1) * 20);
/** The neighbour makes room just before the cover passes it. Delays go from right to left,
 * so the distance between adjacent captions can only grow, never squeeze their words. */
export function shelfPassDelay(progress, duration) {
  let lo = 0, hi = duration * .84;
  for (let i = 0; i < 20; i++) {
    const mid = (lo + hi) / 2;
    if (1 - shelfTravel(1, 0, mid / 1000, duration).x < progress) lo = mid; else hi = mid;
  }
  return Math.max(60, Math.min(220, hi - 80));
}
const SHELF_WORDS = new WeakMap();
const captionState = el => [...el.querySelectorAll(':scope > .t,:scope > .a')].map(text => {
  const cs = SHELF_WORDS.has(el) ? getComputedStyle(text) : null;
  const range = document.createRange(); range.selectNodeContents(text);
  const width = Math.min(text.clientWidth, range.getBoundingClientRect().width);
  return { text, width, opacity: cs?.opacity ?? 1, transform: cs?.transform || 'none', filter: cs?.filter || 'none' };
});
export function shelfPlan(first, now) {
  const p = glidePlan(first, now);
  p.move.sort((a, b) => a.x - b.x);
  return p;
}
const shelfKids = (box) => [...box.children].filter((el) => !el.classList.contains('swap-ghost') && el.matches('.tile,.quick'));
/** One shared capture/play transaction for keyed tile rows. Only visible shelves are measured.
 * Retained nodes travel intact; removals briefly retain their actual node, never a second drawing.
 * Sampled spring keyframes run on the compositor, without a layout or JS loop per frame. */
export function shelfOut(box, scroller) {
  const old = SHELF.get(box);
  if (document.hidden || !box.offsetParent) { old?.stop(false); box.getAnimations({ subtree: true }).filter(a => ['shelf-arrive', 'shelf-words'].includes(a.id)).forEach(a => a.cancel()); return null; }
  const br = box.getBoundingClientRect(), vr = scroller.getBoundingClientRect();
  if (br.bottom <= vr.top || br.top >= vr.bottom || !br.height) { old?.stop(false); return null; }
  const read = () => {
    const b = box.getBoundingClientRect();
    const kids = shelfKids(box), strip = box.matches('.one,.row1,.faces');
    const lead = kids[0]?.getBoundingClientRect();
    const stride = kids.length > 1 ? kids[1].offsetLeft - kids[0].offsetLeft : lead?.width || 0;
    return kids.map((el, i) => {
      const r = el.getBoundingClientRect(), wrapped = strip && el.offsetTop > kids[0].offsetTop;
      const endX = wrapped ? kids[0].offsetLeft + i * stride - el.offsetLeft : 0;
      const endY = wrapped ? kids[0].offsetTop - el.offsetTop : 0;
      const flying = FLIGHT.has(el);
      return { el, k: rowKey(el) ?? el.getAttribute('href'), x: r.left - b.left + box.scrollLeft + (flying ? 0 : endX), y: r.top - b.top + box.scrollTop + (flying ? 0 : endY),
        endX, endY, words: captionState(el), w: r.width, h: wrapped ? lead.height : r.height,
        vis: !wrapped && !el.inert && r.right > Math.max(b.left, vr.left) && r.left < Math.min(b.right, vr.right) && r.top < Math.min(b.bottom, vr.bottom) };
    });
  };
  const first = read(), scroll = box.scrollLeft;
  return () => {
    if (!box.isConnected) { old?.stop(false); return; }
    box.scrollLeft = scroll;
    // Read visual positions before cancelling anything. Incoming nodes have no old flight.
    const velocities = new Map(first.map((f) => {
      const a = FLIGHT.get(f.el), t = a ? Math.max(0, (a.animation.currentTime - a.delay) / 1000) : 0;
      const sample = a?.travel ? (x, v) => shelfTravel(x, v, t, a.duration) : (x, v) => shelfSpring(x, v, t);
      return [f.el, a ? [sample(a.x, a.vx).v, sample(a.y, a.vy).v] : [0, 0]];
    }));
    old?.stop(false);
    const now = read(), plan = shelfPlan(first, now);
    if (!plan.move.length && !plan.come.length && !plan.go.length) return;
    const calm = still(), animations = new Set(), cleanups = [];
    let timer;
    const state = { stop(resume = true) {
      clearTimeout(timer);
      for (const a of animations) a.cancel();
      for (const fn of cleanups) fn();
      box.removeAttribute('data-shelf-moving');
      if (SHELF.get(box) === state) SHELF.delete(box);
      if (resume) resumeShelfHover(box);
    } };
    SHELF.set(box, state);
    box.setAttribute('data-shelf-moving', '');
    shelfKids(box).forEach(el => el.removeAttribute('data-hover'));
    const play = (el, frames, options) => {
      const a = el.animate(frames, { id: 'shelf', fill: 'backwards', ...options });
      animations.add(a);
      // Keep finished effects until cleanup too: fill:both must not leave a layer behind.
      a.finished.catch(() => {});
      return a;
    };
    const stride = now.length > 1 ? Math.abs(now[1].x - now[0].x) || now[0].w : now[0]?.w || 180;
    const leader = plan.move.filter(m => m.dx > stride * .6).sort((a, b) => b.dx - a.dx)[0];
    const leaderMs = leader ? shelfTravelMs(Math.max(1, Math.abs(leader.dx) / stride)) : 0;
    const tightWords = now.some(n => n.words.some(w => w.width > stride - 32));
    let last = calm ? 150 : 430;
    plan.move.forEach((m, i) => {
      if (calm) { play(m.el, [{ opacity: .4 }, { opacity: 1 }], { duration: 150 }); return; }
      const [vx, vy] = velocities.get(m.el) || [0, 0];
      const travel = m === leader || Math.abs(m.dx) > stride * 1.35 || Math.abs(m.dy) > m.h * 1.35;
      const duration = travel ? shelfTravelMs(Math.max(1, Math.hypot(m.dx, m.dy) / stride)) : SETTLE.duration;
      const interrupted = Math.abs(vx) + Math.abs(vy) > 1;
      const pass = leader && m.dx < 0 ? (leader.x + leader.dx - (m.x + m.dx)) / leader.dx : null;
      const delay = interrupted || travel ? 0 : pass != null ? shelfPassDelay(pass, leaderMs) : tightWords ? 0 : Math.min(i * 20, 100);
      const sample = t => travel ? [shelfTravel(m.dx, vx, t, duration).x, shelfTravel(m.dy, vy, t, duration).x] : [shelfSpring(m.dx, vx, t).x, shelfSpring(m.dy, vy, t).x];
      const count = 60;
      const offsets = Array.from({ length: count + 1 }, (_, j) => j === count ? [0, 0] : sample(duration * j / count / 1000));
      const frames = offsets.map(([x, y]) => ({ transform: `translate(${m.endX + x}px,${m.endY + y}px)` }));
      const animation = play(m.el, frames, { duration, delay, easing: 'linear', fill: 'both' });
      const flight = { animation, delay, x: m.dx, y: m.dy, vx, vy, travel, duration };
      FLIGHT.set(m.el, flight);
      last = Math.max(last, duration + delay);
      if (!m.vis) play(m.el, [{ opacity: 1 }, { opacity: 0 }], { duration: 130, easing: EASE_OUT, fill: 'both' });
      cleanups.push(() => { if (FLIGHT.get(m.el) === flight) FLIGHT.delete(m.el); });
      if (travel || SHELF_WORDS.has(m.el)) {
        const words = first.find(f => f.el === m.el)?.words || m.words;
        SHELF_WORDS.get(m.el)?.forEach(a => a.cancel());
        const captionAt = Math.max(duration * .84 + 40, leader ? 430 : 0), end = captionAt + 100;
        const wordAnimations = [];
        for (const w of words) {
          const runWords = (frames, options = {}) => {
            const a = w.text.animate(frames, { id: 'shelf-words', duration: end, fill: 'backwards', ...options });
            a.finished.catch(() => {}); wordAnimations.push(a);
          };
          runWords([{ opacity: w.opacity }, { opacity: 0, offset: 60 / end }, { opacity: 0, offset: captionAt / end }, { opacity: 1 }]);
          runWords([{ filter: w.filter }, { filter: 'blur(0px)', offset: 60 / end }, { filter: 'blur(0px)', offset: (captionAt - .1) / end }, { filter: 'blur(4px)', offset: captionAt / end }, { filter: 'blur(0px)' }]);
          // Hold the old words still while they fade. Hidden, move them to their destination;
          // the cover alone crosses the row and its caption returns in the open space.
          const old = w.transform === 'none' ? new DOMMatrix() : new DOMMatrix(w.transform);
          const captionFrames = Array.from({ length: 81 }, (_, j) => {
            const ms = end * j / 80, [x, y] = ms >= duration ? [0, 0] : sample(ms / 1000);
            return { offset: j / 80, transform: ms <= 60 ? `translate(${old.m41 + m.dx - x}px,${old.m42 + m.dy - y}px)` : `translate(${-x}px,${-y}px)` };
          });
          const [cutX, cutY] = sample(.06);
          captionFrames.push({ offset: 60 / end, transform: `translate(${old.m41 + m.dx - cutX}px,${old.m42 + m.dy - cutY}px)` },
            { offset: 60 / end, transform: `translate(${-cutX}px,${-cutY}px)` });
          captionFrames.sort((a, b) => a.offset - b.offset);
          runWords(captionFrames, { easing: 'linear' });
        }
        SHELF_WORDS.set(m.el, wordAnimations);
        Promise.allSettled(wordAnimations.map(a => a.finished)).then(() => { if (SHELF_WORDS.get(m.el) === wordAnimations) SHELF_WORDS.delete(m.el); });
        last = Math.max(last, end);
      }
      if (travel) {
        m.el.style.zIndex = '2';
        cleanups.push(() => m.el.style.removeProperty('z-index'));
      }
    });
    // Arrivals belong to the retained cover, not to the layout transaction: a second change
    // redirects its tile while the cover keeps clearing, with no reset of opacity or scale.
    const arrive = (el, frames, options) => el.animate(frames, { id: 'shelf-arrive', fill: 'backwards', ...options });
    for (const n of plan.come) {
      const cover = n.el.querySelector('.tile-cov') || n.el;
      arrive(cover, [{ opacity: 0 }, { opacity: 1 }], { duration: 150, delay: calm ? 0 : 90, easing: EASE_OUT });
      for (const text of n.el.querySelectorAll(':scope > .t,:scope > .a')) arrive(text, [{ opacity: 0 }, { opacity: 1 }], { duration: 150, delay: calm ? 0 : 210 });
      if (!calm) {
        arrive(cover, [{ transform: 'scale(.94)' }, { transform: 'scale(1.012)', offset: .78 }, { transform: 'none' }], { duration: 340, delay: 90, easing: EASE });
        arrive(cover, [{ filter: 'blur(6px)' }, { filter: 'blur(0)' }], { duration: 160, delay: 90, easing: EASE_OUT });
      }
    }
    const rightShift = plan.move.some((m) => m.dx < 0);
    for (const f of plan.go) {
      if (f.el.isConnected) continue;
      const g = f.el;
      g.classList.add('swap-ghost'); g.inert = true; g.setAttribute('aria-hidden', 'true');
      Object.assign(g.style, { position: 'absolute', left: `${f.x}px`, top: `${f.y}px`, width: `${f.w}px`, height: `${f.h}px`, margin: '0', pointerEvents: 'none' });
      box.append(g); cleanups.push(() => g.remove());
      play(g, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: calm ? 'none' : `translateX(${rightShift ? f.w : 6}px)` }], { duration: calm ? 150 : 130, easing: EASE_OUT, fill: 'forwards' });
    }
    timer = setTimeout(() => state.stop(), Math.ceil(last + (calm ? 0 : 20)));
  };
}

/** Continuous entry timing: nearer corner leads; the centre favours Play. */
export function tileDelays(x, y, w, h) {
  const gem = Math.hypot(x - 24, y - 24), play = Math.hypot(w - 34 - x, h - 34 - y);
  const favour = Math.max(-1, Math.min(1, (gem - play + 20) / Math.max(1, Math.hypot(w, h) * .65)));
  return { play: 30 + Math.max(0, -favour) * 70, gem: 30 + Math.max(0, favour) * 70 };
}
export function tileHover(root) {
  let active = null, pointer = null;
  const enter = (e) => {
    const tile = e.target.closest?.('.tile,.quick,.top-card');
    if (!tile || tile.contains(e.relatedTarget) || tile.closest('[data-shelf-moving]')) return;
    const b = (tile.querySelector('.tile-cov') || tile).getBoundingClientRect(), d = tileDelays(e.clientX - b.left, e.clientY - b.top, b.width, b.height);
    tile.style.setProperty('--play-wait', `${d.play}ms`); tile.style.setProperty('--gem-wait', `${d.gem}ms`);
    tile.setAttribute('data-hover', '');
    active = { tile, b, d, at: performance.now() };
  };
  resumeShelfHover = (box) => {
    if (!pointer) return;
    const tile = document.elementFromPoint(pointer.x, pointer.y)?.closest('.tile,.quick,.top-card');
    if (tile && box.contains(tile)) enter({ target: tile, relatedTarget: null, clientX: pointer.x, clientY: pointer.y });
  };
  root.addEventListener('pointerover', enter);
  root.addEventListener('pointerout', e => {
    const tile = e.target.closest?.('.tile,.quick,.top-card');
    if (tile && !tile.contains(e.relatedTarget)) {
      tile.removeAttribute('data-hover');
      tile.style.removeProperty('--play-wait'); tile.style.removeProperty('--gem-wait');
      if (active?.tile === tile) active = null;
    }
  });
  root.addEventListener('pointermove', (e) => {
    pointer = { x: e.clientX, y: e.clientY };
    const hovered = e.target.closest?.('.tile,.quick,.top-card');
    if (hovered && !hovered.hasAttribute('data-hover') && !hovered.closest('[data-shelf-moving]')) enter({ target: hovered, relatedTarget: null, clientX: e.clientX, clientY: e.clientY });
    if (!active || !active.tile.contains(e.target)) return;
    const { tile, b, d, at } = active;
    if (performance.now() - at < d.gem && Math.hypot(e.clientX - b.left - 24, e.clientY - b.top - 24) < 48) {
      tile.style.setProperty('--gem-wait', '0ms');
      // A CSS delay already scheduled does not retime itself when its variable changes.
      // Consume only the waiting time, so radius and glass begin here without a jump.
      for (const a of tile.querySelector('.tlike')?.getAnimations({ subtree: true }) || []) {
        if (!['--r', 'opacity', 'scale'].includes(a.transitionProperty)) continue;
        const glyphLead = a.effect.target?.classList?.contains('ic') ? 65 : 0;
        const wait = Math.max(0, a.effect.getTiming().delay - glyphLead);
        if (a.currentTime < wait) a.currentTime = wait;
      }
      active = null;
    }
  });
}
