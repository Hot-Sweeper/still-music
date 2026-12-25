/* Song change transitions. When the current song changes (its id, never a
   seek or a pause), the surfaces that show it change with it instead of
   swapping in one frame:
   - covers: the old one stays until the new image is decoded, then the new
     one settles in from 96 % (from the side the song came from) over it while
     the old one sinks back to 97 % and fades;
   - words: the old lines leave upward, the new ones come in from below, one
     after another; blocks under them that move because a title gained or lost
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
const EASE = token('--ease', 'cubic-bezier(.16, 1, .3, 1)');
const EASE_OUT = token('--ease-out', 'cubic-bezier(0, 0, .58, 1)');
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
export const D = { settle: SETTLE.duration, coverFade: 240, coverOut: 380, textOut: 160, textIn: 320, textFade: 240, listFade: 160, fade: 240, plain: 160 };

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
      : run(p, [from, { opacity: 0, transform: `translateY(${-dir * 8}px)` }], { duration: D.textOut, delay: i * 20, easing: EASE, fill: 'forwards' });
  });
  if (left) cleared(left, () => g.remove()); else g.remove();
  return () => {
    [...box.children].forEach((p, i) => {
      if (still()) return run(p, [{ opacity: 0 }, { opacity: 1 }], { duration: D.plain, easing: EASE_OUT, fill: 'backwards' });
      const delay = 30 + i * 25;
      run(p, [{ opacity: 0 }, { opacity: 1 }], { duration: D.textFade, delay, easing: EASE_OUT, fill: 'backwards' });
      run(p, [{ transform: `translateY(${dir * 12}px)` }, { transform: 'none' }], { duration: D.textIn, delay, easing: EASE, fill: 'backwards' });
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
