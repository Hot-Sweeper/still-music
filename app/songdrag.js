/* Picking a song up (desktop, mouse or pen). Any song can be dragged by its
   cover or its row: the full view's cover, the side panel's, the player bar's,
   song rows, mini rows, Up next, found songs and song tiles. What travels is
   the cover with the corners covers have here and a pill with the title and
   artist on Still's lifted surface, drawn once per drag into one element that
   is made on the first press and kept off screen.
   A drop target lights up only when the song can go there (`zoneAt` decides,
   the app does the rest in `drop`): a playlist it is not in yet, Liked songs
   when it is not liked yet, the queue (rows part where it will land, on the
   page strip spring, like rearranging does). Anywhere else shows nothing, and
   Escape cancels (the system's own drag loop). Out of the window it is only
   "Title by Artist" as plain text: never a path, an address or a file.
   Rows that can be rearranged (reorder.js) keep their pointer drag: there a
   native drag starts only when the hand goes sideways, never from the grip. */
import { SETTLE, still } from './change.js';

export const SONG_TYPE = 'application/x-still-song';
const SIZE = 72; // the cover in the drag image, CSS px
const PAD = 14; // .song-ghost's padding at the top and left (room for the lifted shadow)
let ghost = null;
let D = null; // the drag in flight
let inside = false; // any drag that started in this window (a link, a picture, a song), until its dragend
let leaveTimer = 0;
let lastDrag = 0; // when the last drag event came (a buttonless pointer long after it means the drag is over)
const QUIET = 800; // ms
let qi = () => -1; // the playing song's place in the queue

/** Is something from this window being dragged? (Files from outside then are not.) */
export const draggingHere = () => inside || !!D;
/** Does this drag carry a song picked up here? (Its marker is readable during the whole drag.) */
export const isSongDrag = (e) => [...(e.dataTransfer?.types || [])].includes(SONG_TYPE);

/** `sourceAt(target)`: { el, song: { title, artist, ... } } or null.
    `zoneAt(target, song, from)`: { el, kind, list? } when the song can be dropped there.
    `drop(zone, song, before, auto)`: `before` is the queue place a queue drop lands before,
    `auto` says it lands among autoplay's songs.
    `claimed(target)`: true when rearranging owns this press (reorder.js).
    `label(song)`: the plain text it is outside the window. `place()`: the playing song's queue place. */
export function initSongDrag({ sourceAt, zoneAt, drop, claimed, label, place }) {
  qi = place;
  // Made draggable when pressed (the browser decides on the press), and the drag image is
  // made then too: it has to be in the page and laid out before the drag starts.
  document.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || e.pointerType === 'touch') return;
    const s = sourceAt(e.target);
    if (!s) return;
    s.el.draggable = true;
    ghost ||= makeGhost();
  }, true);
  // A drag whose dragend never came (Chromium sends it to the element it started on, and
  // that row may have been redrawn meanwhile): a pointer with no button down, well after
  // the last drag event, means it is over. Not sooner: around the drop the system may send
  // the pointer back before the drop itself arrives.
  document.addEventListener('pointermove', (e) => {
    if (e.buttons || !(inside || D) || performance.now() - lastDrag < QUIET) return;
    inside = false;
    finish();
  }, true);
  const seen = () => { lastDrag = performance.now(); };
  for (const t of ['drag', 'dragenter', 'dragover', 'dragleave', 'drop']) document.addEventListener(t, seen, true);

  const ended = () => { inside = false; finish(); };
  document.addEventListener('dragstart', (e) => {
    inside = true;
    seen();
    // Its dragend comes to the element the drag started on, even once it is out of the page.
    e.target.addEventListener?.('dragend', ended, { once: true });
    if (e.defaultPrevented) return;
    const s = sourceAt(e.target);
    if (!s) {
      // Pictures and links elsewhere would carry an address out (file:// here): nothing travels.
      if (e.target.closest?.('img, a')) e.preventDefault();
      return;
    }
    // A row that can be rearranged: up or down (or from the grip) rearranges.
    if (claimed?.(e.target)) { e.preventDefault(); return; }
    const dt = e.dataTransfer;
    // Everything the browser put in goes, files too: clearData() leaves files in, and a
    // picture under the hand comes as one (the cover, named "cover.jpg"), which would leave
    // the window and, dropped here, ask to be imported. (Pictures cannot be picked up on
    // their own, app.css: the drag starts on the song's element; this is the second lock.)
    dt.items.clear();
    if (dt.types.length) { e.preventDefault(); return; }
    dt.setData('text/plain', label(s.song));
    dt.setData(SONG_TYPE, '1');
    dt.effectAllowed = 'copy';
    ghost ||= makeGhost();
    paint(ghost, s.el, s.song);
    dt.setDragImage(ghost, PAD - 6, PAD - 6);
    D = { song: s.song, from: s.el, zone: null, before: Infinity, auto: false, gap: null };
  });

  const over = (e) => {
    // Files without the song's marker come from outside: whatever was left of a drag here is over.
    if (!isSongDrag(e) && [...(e.dataTransfer?.types || [])].includes('Files')) { inside = false; finish(); }
    if (!D) return;
    clearTimeout(leaveTimer);
    const z = zoneAt(e.target, D.song, D.from);
    setZone(z);
    if (!z) return; // not preventing the default: the system shows that nothing happens here
    e.preventDefault();
    e.dataTransfer.dropEffect = 'copy';
    if (z.kind === 'queue') part(z.list, e.clientY);
  };
  document.addEventListener('dragenter', over);
  document.addEventListener('dragover', over);
  // Leaving the window: no dragenter follows.
  document.addEventListener('dragleave', (e) => {
    if (!D || e.relatedTarget) return;
    clearTimeout(leaveTimer);
    leaveTimer = setTimeout(() => D && setZone(null), 80);
  });
  document.addEventListener('drop', (e) => {
    if (!D) return;
    e.preventDefault();
    // Where it was let go (asked again, should a highlight have gone out meanwhile).
    const zone = D.zone?.el.contains(e.target) ? D.zone : zoneAt(e.target, D.song, D.from);
    const { song, before, auto } = D;
    if (!zone) return finish();
    finish(zone.kind === 'queue');
    drop(zone, song, before, auto);
    settle();
  });
  document.addEventListener('dragend', ended);
  // Called off (here, by rearranging or by the page): no drag, so no dragend either.
  window.addEventListener('dragstart', (e) => { if (e.defaultPrevented) ended(); });
}

function setZone(z) {
  if (D.zone?.el === z?.el) return;
  D.zone?.el.classList.remove('drop-on');
  if (D.zone?.kind === 'queue') unpart();
  D.zone = z;
  D.before = Infinity;
  D.auto = false;
  z?.el.classList.add('drop-on');
}

/** Ends the drag. `keep`: the queue's parted rows stay where they show, so the
    redraw glides them on from there (change.js listOut), as rearranging does. */
function finish(keep) {
  clearTimeout(leaveTimer);
  if (!D) return;
  D.zone?.el.classList.remove('drop-on');
  if (D.zone?.kind === 'queue' && !keep) unpart();
  D = null;
}

/* ------------------------------------------------------------ the queue */

// Rows measured when the song comes over the list, so parting them does not move the target.
function part(list, y) {
  let g = D.gap;
  if (!g || g.list !== list) {
    const rows = [...list.children].filter((c) => c.dataset.key != null || c.classList.contains('faded'));
    const lr = list.getBoundingClientRect();
    const tops = rows.map((c) => c.getBoundingClientRect().top - lr.top + list.scrollTop);
    const hs = rows.map((c) => c.getBoundingClientRect().height);
    const q = rows.map((c) => Number(c.querySelector('[data-q]')?.dataset.q ?? NaN));
    // The Autoplay heading (queue panel) or line (Up next): below it is autoplay's.
    const head = rows.findIndex((c) => /^(h:)?auto$/.test(c.dataset.key || ''));
    // One row's step (rows may overlap their neighbours' margins), else its height.
    const k = rows.findIndex((c, i) => !Number.isNaN(q[i]) && !Number.isNaN(q[i + 1]));
    const h = k >= 0 ? tops[k + 1] - tops[k] : hs[rows.findIndex((c, i) => !Number.isNaN(q[i]))] || 56;
    g = D.gap = { list, rows, tops, hs, q, h, head, slot: -1 };
    for (const c of rows) c.style.transition = still() ? '' : `transform ${SETTLE.duration}ms ${SETTLE.easing}`;
  }
  const lr = list.getBoundingClientRect();
  const at = y - lr.top + list.scrollTop;
  // The first song still to come (or the Autoplay heading) whose middle is below the
  // pointer: the song lands before it. Under all of them: after the last.
  const can = (i) => g.q[i] > qi() || i === g.head;
  let slot = -1;
  for (let i = 0; i < g.rows.length; i++) if (can(i) && at < g.tops[i] + g.hs[i] / 2) { slot = i; break; }
  if (slot < 0) slot = g.rows.findLastIndex((c, i) => can(i)) + 1;
  if (slot <= 0) slot = g.rows.findIndex((c, i) => g.q[i] === qi()) + 1; // nothing to come yet: after the playing song
  let before = Infinity;
  for (let i = slot; i < g.rows.length; i++) if (g.q[i] > qi()) { before = g.q[i]; break; }
  D.before = before;
  D.auto = g.head >= 0 && slot > g.head;
  if (slot === g.slot) return;
  g.slot = slot;
  g.rows.forEach((c, i) => { c.style.transform = i >= slot ? `translateY(${g.h}px)` : ''; });
}
function unpart() {
  const g = D?.gap;
  if (!g) return;
  D.gap = null;
  for (const c of g.rows) {
    c.style.transition = '';
    if (!c.style.transform) continue;
    const from = c.style.transform;
    c.style.transform = '';
    if (!still() && c.isConnected) c.animate([{ transform: from }, { transform: 'none' }], SETTLE);
  }
}
// Rows left parted for a redraw that did not come (the queue did not change): back to their places.
function settle() {
  requestAnimationFrame(() => {
    for (const c of document.querySelectorAll('[data-reorder] > [style*="translateY"]')) {
      const from = c.style.transform;
      c.style.transform = '';
      c.style.transition = '';
      if (!still()) c.animate([{ transform: from }, { transform: 'none' }], SETTLE);
    }
  });
}

/* ------------------------------------------------------------ the image */

function makeGhost() {
  const el = document.createElement('div');
  el.className = 'song-ghost';
  el.setAttribute('aria-hidden', 'true');
  el.innerHTML = '<canvas class="sg-cover"></canvas><span class="sg-pill"><b></b><span></span></span>';
  document.body.append(el);
  return el;
}

/** Draws the song's cover as it shows on `from` (a picture, a drawn cover, the
    waveform of a song without art, or its letter) with the covers' corners. */
function paint(el, from, song) {
  const cv = el.querySelector('canvas');
  const dpr = Math.max(1, window.devicePixelRatio || 1);
  const px = Math.round(SIZE * dpr);
  if (cv.width !== px) { cv.width = cv.height = px; }
  const ctx = cv.getContext('2d');
  const cs = getComputedStyle(el);
  const r = parseFloat(cs.getPropertyValue('--sg-r')) || 10;
  const box = from.matches('.cover') ? from : from.querySelector('.cover');
  ctx.clearRect(0, 0, px, px);
  ctx.save();
  ctx.beginPath();
  ctx.roundRect(0, 0, px, px, r * dpr);
  ctx.clip();
  ctx.fillStyle = (box && getComputedStyle(box).backgroundColor) || cs.getPropertyValue('--sg-fill');
  if (!ctx.fillStyle || /rgba\(0, 0, 0, 0\)|transparent/.test(ctx.fillStyle)) ctx.fillStyle = cs.getPropertyValue('--sg-fill').trim() || '#222';
  ctx.fillRect(0, 0, px, px);
  const img = [...(box?.querySelectorAll('img') || [])].reverse().find((i) => i.complete && i.naturalWidth);
  const wave = box?.querySelector('svg.wave');
  let drawn = false;
  if (img) {
    try {
      const s = Math.min(img.naturalWidth, img.naturalHeight);
      ctx.drawImage(img, (img.naturalWidth - s) / 2, (img.naturalHeight - s) / 2, s, s, 0, 0, px, px);
      drawn = true;
    } catch {}
  }
  if (!drawn && wave) {
    ctx.fillStyle = getComputedStyle(wave).fill || cs.color;
    const k = px / 100;
    for (const b of wave.querySelectorAll('rect')) {
      const [x, y, w, h, rx] = ['x', 'y', 'width', 'height', 'rx'].map((a) => Number(b.getAttribute(a)) * k);
      ctx.beginPath();
      ctx.roundRect(x, y, w, h, rx || 0);
      ctx.fill();
    }
    drawn = true;
  }
  if (!drawn) {
    ctx.fillStyle = cs.color;
    ctx.font = `600 ${Math.round(px * .38)}px ${cs.fontFamily || 'Inter, system-ui, sans-serif'}`; // a pack's font too
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.fillText((song.title || '?').trim().charAt(0).toUpperCase() || '?', px / 2, px / 2 + px * .02);
  }
  ctx.restore();
  el.querySelector('.sg-pill b').textContent = song.title || '';
  el.querySelector('.sg-pill span').textContent = song.artist || '';
}
