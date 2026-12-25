/* Rearranging the queue by hand (the full view's Up next, the side panel's open queue).
   A list says it can be rearranged with `data-reorder`; its items are its
   children with `data-key` (song rows and the Autoplay heading between them).
   On hover a row shows a grip; dragging it (or the row itself, past a few
   pixels, so a click still plays) lifts the row (Still's lift: scale 1.035
   over 240 ms) and it follows the pointer one to one, the rows it passes slide
   out of its way on the page strip spring, and near the list's top or bottom
   edge the list scrolls. Letting go hands the new order to the queue; the
   list then redraws and its rows glide from where they are to their places
   (change.js listOut), the dropped row too. Escape puts everything back.
   Alt+Up and Alt+Down move a focused row. Reduced motion: no lift, rows move
   at once. A row taken sideways (not by its grip) is picked up as a song
   instead (songdrag.js), to drop on a playlist or Liked songs.
   The library's playlists use the same lift with their own list (`sel`,
   December 2026): a row is its own link, so it can be held by itself. */
import { SETTLE, still } from './change.js';

const EDGE = 44; // px from a scrolling list's edge where it starts to scroll

/** `canMove(item)`: may this item be moved; `qOf(item)`: its place in the queue;
    `move(from, before, intoAutoplay)`: put queue place `from` before place `before`.
    `sel`: which lists (the queue's by default); `head(item)`: is it the Autoplay heading.
    `seen(scroller)`: the part of the scrolling box in sight, { top, bottom } (default: all of it),
    for a page that scrolls under a sticky header or a player bar. */
export function initReorder({ canMove, qOf, move, sel = '[data-reorder]', head, seen = (sc) => sc.getBoundingClientRect() }) {
  // Each list keeps its own press and drag: one list's handlers never pick up another's row.
  let P = null; // pointer down on a row, not dragging yet
  let G = null; // a drag
  const itemOf = (t) => {
    const box = t.closest?.(sel);
    if (!box) return null;
    let el = t;
    while (el && el.parentElement !== box) el = el.parentElement;
    return el?.dataset.key != null ? { box, el } : null;
  };

  document.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || e.pointerType === 'touch' || G) return;
    const hit = itemOf(e.target);
    const ctl = hit && e.target.closest('button, a, input');
    if (!hit || !canMove(hit.el) || (ctl && ctl !== hit.el)) return;
    P = { ...hit, id: e.pointerId, x: e.clientX, y: e.clientY, grip: !!e.target.closest('.grip') };
  });
  document.addEventListener('pointermove', (e) => {
    if (G) { G.py = e.clientY; follow(); return; }
    if (!P || e.pointerId !== P.id) return;
    const dx = e.clientX - P.x, dy = e.clientY - P.y;
    P.dx = dx; P.dy = dy;
    if (Math.abs(dy) > (P.grip ? 2 : 6) && Math.abs(dy) > Math.abs(dx)) begin(e);
    else if (Math.abs(dx) > 10) P = null;
  });
  // The click that ends a drag (also one cancelled with Escape while held) does not play the row.
  let guarded = false;
  const unguard = () => { if (guarded) setTimeout(() => { guarded = false; window.removeEventListener('click', guard, true); }, 0); };
  document.addEventListener('pointerup', () => { P = null; if (G) drop(); unguard(); });
  document.addEventListener('pointercancel', () => { P = null; if (G) cancel(); unguard(); });
  /** Does rearranging own a drag starting at `t`? A held row, the grip, or a row
      that can move going more up or down than sideways. Anything else may be
      picked up as a song (the browser's drag starts after a few pixels). */
  const claims = (t) => {
    if (!t.closest?.(sel)) return false;
    if (G) return true;
    if (!P) return !t.closest('.mrow, .tr'); // headings, the grip of a row that cannot move
    return P.grip || Math.abs(P.dy || 0) >= Math.abs(P.dx || 0);
  };
  document.addEventListener('dragstart', (e) => { if (claims(e.target)) e.preventDefault(); });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && G) { e.preventDefault(); e.stopImmediatePropagation(); cancel(); return; }
    if (!e.altKey || (e.key !== 'ArrowUp' && e.key !== 'ArrowDown')) return;
    const hit = itemOf(e.target);
    if (!hit || !canMove(hit.el)) return;
    e.preventDefault();
    const all = items(hit.box), movable = all.filter(canMove);
    const i = movable.indexOf(hit.el), q = qOf(hit.el);
    const head = all.findIndex(isHead);
    const across = (a, b) => head >= 0 && all.indexOf(a) < head && head < all.indexOf(b);
    if (e.key === 'ArrowUp') {
      const prev = movable[i - 1];
      if (!prev) return;
      // Over the Autoplay heading first: the song becomes the last of yours.
      if (across(prev, hit.el)) return move(q, q, false);
      return move(q, qOf(prev), afterHead(all, prev));
    }
    const nx = movable[i + 1];
    if (!nx) return;
    if (across(hit.el, nx)) return move(q, qOf(nx), true);
    const to = movable[i + 2];
    move(q, to ? qOf(to) : qOf(nx) + 1, afterHead(all, nx));
  }, true);

  const items = (box) => [...box.children].filter((c) => c.dataset.key != null && !c.classList.contains('swap-ghost'));
  const isHead = head || ((c) => !c.querySelector('[data-q]') && /auto/.test(c.dataset.key));
  /** Is `c` under the Autoplay heading? */
  const afterHead = (all, c) => { const h = all.findIndex(isHead); return h >= 0 && all.indexOf(c) > h; };

  function begin(e) {
    const { box, el } = P;
    const all = items(box);
    const movable = all.filter(canMove);
    const first = all.indexOf(movable[0]), last = all.indexOf(movable[movable.length - 1]);
    const range = all.slice(first, last + 1);
    const br = box.getBoundingClientRect();
    const tops = range.map((c) => c.getBoundingClientRect().top - br.top + box.scrollTop);
    const hs = range.map((c, i) => (i + 1 < range.length ? tops[i + 1] - tops[i] : c.getBoundingClientRect().height));
    const idx = range.indexOf(el);
    G = { box, el, range, tops, hs, idx, slot: idx, h: hs[idx], c0: P.y - br.top + box.scrollTop, py: e.clientY, raf: 0, pid: P.id, sc: scroller(box) };
    // The page scrolled under a held row (the wheel, or the edge below) moves the row along.
    G.sc?.addEventListener('scroll', follow, { passive: true });
    P = null;
    try { box.setPointerCapture(G.pid); } catch {}
    for (const c of range) if (c !== el) c.style.transition = still() ? '' : `transform ${SETTLE.duration}ms ${SETTLE.easing}`;
    el.classList.add('lifting');
    box.classList.add('reordering');
    document.documentElement.classList.add('grabbing');
    guarded = true;
    window.addEventListener('click', guard, true);
    follow();
  }

  function follow() {
    const { box, el, range, tops, hs, idx } = G;
    const br = box.getBoundingClientRect();
    // It stays within the list: past the first or the last row there is nowhere to put it.
    const dy = Math.max(tops[0] - tops[idx], Math.min(tops[range.length - 1] - tops[idx], G.py - br.top + box.scrollTop - G.c0));
    // The lift's scale works on the move too: divided out, the row stays under the hand however far it goes.
    G.dy = dy;
    el.style.transform = `translateY(${dy / (parseFloat(getComputedStyle(el).scale) || 1)}px)`;
    const mid = tops[idx] + hs[idx] / 2 + dy;
    let slot = idx;
    for (let i = idx + 1; i < range.length; i++) if (mid > tops[i] + hs[i] / 2) slot = i;
    for (let i = idx - 1; i >= 0; i--) if (mid < tops[i] + hs[i] / 2) slot = i;
    if (slot !== G.slot) {
      G.slot = slot;
      range.forEach((c, i) => {
        if (c === el) return;
        const s = idx < i && i <= slot ? -G.h : slot <= i && i < idx ? G.h : 0;
        c.style.transform = s ? `translateY(${s}px)` : '';
      });
    }
    // Near the edge of the list, or of the page it sits in when it does not scroll itself, it scrolls.
    const sc = G.sc;
    const sr = sc && seen(sc);
    let v = !sc ? 0 : G.py < sr.top + EDGE ? -(sr.top + EDGE - G.py) / 3 : G.py > sr.bottom - EDGE ? (G.py - (sr.bottom - EDGE)) / 3 : 0;
    // A page stops once the list's own end is in sight: nothing to drop on past it.
    if (sc !== box && ((v > 0 && br.bottom <= sr.bottom) || (v < 0 && br.top >= sr.top))) v = 0;
    cancelAnimationFrame(G.raf);
    if (v) G.raf = requestAnimationFrame(() => {
      if (!G) return;
      const before = sc.scrollTop;
      sc.scrollTop += Math.max(-14, Math.min(14, v));
      if (sc.scrollTop !== before) follow();
    });
  }

  /** What scrolls when the hand nears an edge: the list itself, or the nearest box around it that scrolls. */
  function scroller(box) {
    for (let el = box; el && el !== document.body; el = el.parentElement) {
      if (el.scrollHeight > el.clientHeight + 1 && (el === box || /auto|scroll/.test(getComputedStyle(el).overflowY))) return el;
    }
    return null;
  }
  function guard(ev) { ev.preventDefault(); ev.stopImmediatePropagation(); }
  function end(keep) {
    const g = G;
    G = null;
    cancelAnimationFrame(g.raf);
    g.sc?.removeEventListener('scroll', follow);
    try { g.box.releasePointerCapture(g.pid); } catch {}
    g.el.classList.remove('lifting');
    if (g.dy != null) g.el.style.transform = `translateY(${g.dy}px)`; // where it shows, now at its own size
    g.box.classList.remove('reordering');
    document.documentElement.classList.remove('grabbing');
    for (const c of g.range) {
      c.style.transition = '';
      // Kept: the redraw measures rows where they show and glides them on (listOut).
      if (!keep) {
        if (!still() && c.style.transform) {
          const from = c.style.transform;
          c.style.transform = '';
          c.animate([{ transform: from }, { transform: 'none' }], SETTLE);
        } else c.style.transform = '';
      }
    }
    return g;
  }
  function cancel() { if (G) end(false); }
  function drop() {
    if (G.slot === G.idx) return void end(false);
    const g = end(true);
    const order = g.range.filter((c) => c !== g.el);
    order.splice(g.slot, 0, g.el);
    const at = order.indexOf(g.el);
    const before = order.slice(at + 1).find(canMove) || null;
    const lastQ = Math.max(...order.filter(canMove).map(qOf));
    // Under the Autoplay heading (or in a list that is all autoplay) it is one of autoplay's.
    const all = items(g.box), h = all.findIndex(isHead), hi = order.findIndex(isHead);
    const auto = h >= 0 && (h < all.indexOf(g.range[0]) || (hi >= 0 && at > hi));
    move(qOf(g.el), before ? qOf(before) : lastQ + 1, auto);
    // Nothing redrew it (the move was refused): put the rows back.
    for (const c of g.range) if (c.isConnected && c.style.transform) {
      const from = c.style.transform;
      c.style.transform = '';
      if (!still()) c.animate([{ transform: from }, { transform: 'none' }], SETTLE);
    }
  }
  return {
    claims,
    /** A list about to be redrawn while a row is held: the drag ends and the rows glide from where they are. */
    release(box) { if (G && (!box || G.box === box)) end(true); },
    /** A row is held right now. */
    held: () => !!G,
  };
}
