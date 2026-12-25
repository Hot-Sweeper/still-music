/* One line titles. The playing song's title and artist always take exactly one
   line, so a song change never moves what sits under or beside them.

   A line that does not fit (the full view first shrinks its title, down to a
   floor) scrolls like a carousel, as in Apple Music: it rests at its start,
   eases into an even speed leftward and eases out of it again (half sine
   ramps of 0.9 s, so it never starts or stops abruptly) until a copy of it, one gap behind, stands
   where it began, and rests again; the edges fade softly while it moves. The
   rest is 2.5 s for lines that run by themselves (the full view, the side
   panel) and short for lines that run while the pointer rests on them (the
   player bar: content first, the bar stays calm until reached for). Leaving
   such a line glides it back home. Hovering a running line does not pause it:
   whoever points at it wants to read on, not see it cut mid word.

   The motion is one Web Animation on transform (on the compositor, no layout
   per frame). It restarts with every song, stops while the line is out of
   sight (the full view closed, the panel scrolled away) and never runs with
   reduced motion, where the line ends in an ellipsis instead.

   Markup: a host with class "mq" and data-mq="auto" or "hover"; data-fit=".7"
   lets it shrink to fit, to that share of its size (never under 26 px). The
   host keeps its own box; inside it, .mq-w clips (with a gutter for the fade
   just outside the host's start) and .mq-r rolls. */

const reduce = matchMedia('(prefers-reduced-motion: reduce)');
const EASE = getComputedStyle(document.documentElement).getPropertyValue('--ease').trim() || 'cubic-bezier(.16, 1, .3, 1)';
const REST = 2500, REST_HOVER = 600, HOME = 380;
const RAMP = 0.9; // s the glide takes to reach its even speed, and to come to rest
/** The glide's place over its time as a CSS linear() curve: a half sine ramp up to an even
    speed, the even speed, a half sine ramp down (`run`: seconds at the even speed alone). */
function rollCurve(run, ramp) {
  const T = run + ramp, D = run; // distance in "seconds at even speed"
  const x = (t) => {
    const ramped = (u) => (u - ramp / Math.PI * Math.sin(Math.PI * u / ramp)) / 2;
    if (t <= ramp) return ramped(t);
    if (t >= T - ramp) return D - ramped(T - t);
    return ramp / 2 + (t - ramp);
  };
  const pts = [];
  const N = 48;
  for (let k = 0; k <= N; k++) {
    // Denser samples on the ramps, where the curve bends.
    const f = k / N, t = f < .25 ? (f / .25) * ramp : f > .75 ? T - ((1 - f) / .25) * ramp : ramp + ((f - .25) / .5) * (T - 2 * ramp);
    pts.push(`${(x(t) / D).toFixed(5)} ${(t / T * 100).toFixed(3)}%`);
  }
  return `linear(${pts.join(', ')})`;
}
/** Speed: about one letter height a second, so big and small titles read alike, within calm bounds (px/s). */
const speedOf = (fs) => Math.min(64, Math.max(28, fs * 1.1));
const FLOOR = 26;
const SLACK = .5; // px a line may run into its end gutter and still count as fitting

const LINES = new Map(); // host -> { src, w, over, seen, hovered, anim, rest, d, total }
const io = new IntersectionObserver((entries) => {
  for (const e of entries) {
    const st = LINES.get(e.target);
    if (!st || st.seen === e.isIntersecting) continue;
    st.seen = e.isIntersecting;
    if (st.seen) play(e.target); else halt(e.target);
  }
});
const ro = new ResizeObserver((entries) => {
  for (const e of entries) {
    const st = LINES.get(e.target);
    const w = e.target.clientWidth;
    if (st && w !== st.w) fit(e.target);
  }
});

// A line measured before Inter had loaded was measured in the fallback font: it could
// read as fitting, then overflow without ever running. Measure every line again once fonts land.
document.fonts?.addEventListener?.('loadingdone', () => { for (const host of LINES.keys()) if (host.isConnected) fit(host); });

const roller = (host) => host.firstElementChild?.firstElementChild;
const wrap = (html) => `<span class="mq-w"><span class="mq-r">${html}</span></span>`;

function own(host) {
  let st = LINES.get(host);
  if (st) return st;
  LINES.set(host, (st = { src: null, w: 0, over: false, seen: false, hovered: false, anim: null }));
  io.observe(host);
  ro.observe(host);
  if (host.dataset.mq === 'hover') {
    host.addEventListener('pointerenter', () => { st.hovered = true; play(host); });
    host.addEventListener('pointerleave', () => { st.hovered = false; home(host); });
  }
  return st;
}

/** Puts `html` into a line. A new song (`restart`) starts its carousel again even with the same words. */
export function setLine(host, html, { restart = true } = {}) {
  if (!host) return;
  const st = own(host);
  if (!restart && st.src === html && roller(host)) return;
  halt(host);
  st.src = html;
  host.innerHTML = wrap(html);
  fit(host);
}

/** Takes up lines drawn from a template (the side panel) after a patch. */
export function scanLines(root) {
  for (const host of LINES.keys()) if (!host.isConnected) forget(host);
  for (const host of root.querySelectorAll('.mq[data-mq]')) {
    if (roller(host)?.classList.contains('mq-r')) continue;
    setLine(host, host.innerHTML);
  }
}

/** For patch(): a line that already shows these words is kept as it is (its
    carousel runs on); only its other attributes follow the template. */
export function keepLine(o, n) {
  const st = LINES.get(o);
  if (!st || n.nodeType !== 1 || st.src !== n.innerHTML || !roller(o)) return false;
  for (const { name } of [...o.attributes]) if (name !== 'class' && !n.hasAttribute(name)) o.removeAttribute(name);
  for (const { name, value } of n.attributes) if (name !== 'class' && o.getAttribute(name) !== value) o.setAttribute(name, value);
  return true;
}

/** Measures again (the window or the layout changed). */
export function refitLine(host) { if (LINES.has(host)) fit(host); }

/** Shrinks the words to fit when the line may (data-fit), then tells whether they still overflow. */
function fit(host) {
  const st = LINES.get(host), r = roller(host);
  if (!st || !r) return;
  halt(host);
  st.w = host.clientWidth;
  if (!host.isConnected || !st.w) return;
  const box = host.firstElementChild, cs = getComputedStyle(box);
  // Exact widths, not offsetWidth's whole pixels, with half a pixel of slack: in whole pixels with
  // a pixel's slack a title over by less than a pixel read as fitting, and the browser cut it with
  // "..." (December 2026: "MONTAGEM EMPI..."); compared exactly, a line in a box as wide as its
  // own words (the side panel's) read as over by rounding alone and ran ("TE QUERO AQUÍ").
  // A line within the slack shows whole: no ellipsis at rest (app.css), the fade gutter takes it.
  // Divided by the box's scale, so a line measured mid animation reads its own size.
  const sc = box.offsetWidth ? box.getBoundingClientRect().width / box.offsetWidth : 1;
  const avail = box.getBoundingClientRect().width / sc - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
  const wide = () => r.getBoundingClientRect().width / sc;
  if (host.dataset.fit) {
    r.style.fontSize = '';
    const base = parseFloat(cs.fontSize);
    const min = Math.min(base, Math.max(FLOOR, base * +host.dataset.fit));
    // Text width follows the font size, so one proportional step usually lands (aimed a pixel short).
    let size = base;
    for (let k = 0; k < 3 && size > min && wide() > avail + SLACK; k++) {
      size = Math.max(min, Math.floor(size * (avail - 1) / wide() * 10) / 10 - k * .5);
      r.style.fontSize = size + 'px';
    }
  }
  st.over = wide() > avail + SLACK;
  host.classList.toggle('mq-over', st.over);
  play(host);
}

/** Starts the carousel when the line overflows, shows and may move. */
function play(host) {
  const st = LINES.get(host), r = roller(host);
  if (!st || !r || st.anim || !st.over || !st.seen || reduce.matches) return;
  if (host.dataset.mq === 'hover' && !st.hovered) return;
  host.classList.add('mq-run');
  const copy = document.createElement('span');
  copy.className = 'mq-c';
  copy.setAttribute('aria-hidden', 'true');
  copy.innerHTML = st.src;
  copy.querySelectorAll('a, button').forEach((a) => a.setAttribute('tabindex', '-1'));
  r.append(copy);
  // The copy's words start one gap after the line's end: rolled that far, the copy stands where the line began.
  const d = copy.offsetLeft + parseFloat(getComputedStyle(copy).paddingLeft);
  const rest = host.dataset.mq === 'hover' ? REST_HOVER : REST;
  const v = speedOf(parseFloat(getComputedStyle(r).fontSize));
  // It eases into its even speed and out of it again (December 2026: "no abrupt stop"):
  // the speed rises and falls on a half sine over `ramp`, so the glide takes ramp longer than at an even speed.
  const ramp = Math.min(RAMP, d / v * 0.8);
  const glide = (d / v + ramp) * 1000;
  const total = rest + glide;
  Object.assign(st, { d, rest, total });
  st.anim = r.animate([
    { transform: 'translateX(0)' },
    { transform: 'translateX(0)', offset: rest / total, easing: rollCurve(d / v, ramp) },
    { transform: `translateX(${-d}px)` },
  ], { duration: total, iterations: Infinity, easing: 'linear' });
}

/** Stops at once and shows the line at rest (with its ellipsis when it overflows). */
function halt(host) {
  const st = LINES.get(host);
  if (!st) return;
  st.anim?.cancel();
  st.anim = null;
  host.classList.remove('mq-run');
  roller(host)?.querySelector(':scope > .mq-c')?.remove();
}

/** The pointer left: the line glides to the nearer of its two homes (the
    start, or the copy's start, which looks the same), then rests. */
function home(host) {
  const st = LINES.get(host), r = roller(host);
  const a = st?.anim;
  if (!a || !r) return halt(host);
  const t = (a.currentTime || 0) % st.total;
  const x = t <= st.rest ? 0 : -st.d * (t - st.rest) / (st.total - st.rest);
  a.cancel();
  if (!x) return halt(host);
  const to = x > -st.d / 2 ? 0 : -st.d;
  const back = (st.anim = r.animate([{ transform: `translateX(${x}px)` }, { transform: `translateX(${to}px)` }], { duration: HOME, easing: EASE }));
  back.finished.then(() => { if (st.anim === back) halt(host); }, () => {});
}

function forget(host) { halt(host); LINES.delete(host); io.unobserve(host); ro.unobserve(host); }
const all = () => { for (const host of LINES.keys()) if (host.isConnected) fit(host); else forget(host); };
reduce.addEventListener('change', all);
document.fonts?.ready.then(all);
document.fonts?.addEventListener('loadingdone', all);
