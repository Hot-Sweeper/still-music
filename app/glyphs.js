/* Shuffle, repeat and the speaker as glyphs that live (DESIGN.md, What a press brings). Each button keeps
   its <use> (tests and packs read its href, and a pack's own icon shows through it whole); beside it
   stands the same drawing in parts, which can move. While a pack draws one of these icons
   (still-icons.js sets symbol.__siBy), that button shows the pack's <use> again and our parts hide.
   - Shuffle on: the strands draw anew from the left through each other and the tips land on them.
     Off: the tips give 1.5 px and settle. The first paint moves nothing.
   - Repeat: the glyph is the same under half a turn, so every change (off, all, one) turns it another
     180 degrees on the strip spring and it lands on its own shape; the 1 is written in and stays upright.
   - Speaker: drawn from the level. Each wave opens from its middle over its own part of the way, the
     same while dragging; at 0 the waves are folded and the cross draws, one stroke after the other.
   Reduced motion: states change or fade, nothing turns or travels. */
import { SETTLE, EASE, EASE_STRONG } from './change.js';

const NS = 'http://www.w3.org/2000/svg';
const reduce = matchMedia('(prefers-reduced-motion: reduce)');

/** The shared set's drawings, cut into the parts that move. */
const PARTS = {
  shuffle: [['s sa', 'M4 7.5h3c4.2 0 5.8 9 10 9h3'], ['s sb', 'M4 16.5h3c1.5 0 2.6-1.1 3.5-2.6'], ['s sc', 'M13.5 10.1C14.4 8.6 15.5 7.5 17 7.5h3'],
    ['tip ta', 'M17.5 5 20 7.5 17.5 10'], ['tip tb', 'M17.5 14 20 16.5 17.5 19']],
  repeat: [['turn', 'M5 11.5V10a2.5 2.5 0 0 1 2.5-2.5H19 M16.5 5 19 7.5 16.5 10 M19 12.5V14a2.5 2.5 0 0 1-2.5 2.5H5 M7.5 19 5 16.5 7.5 14'], ['one', 'M11.3 10.8l1.2-.8v4']],
  volume: [['body', 'M4.5 9.5v5h3.2L12 18.5v-13L7.7 9.5Z'], ['w w1', 'M15.5 9a4.2 4.2 0 0 1 0 6'], ['w w2', 'M18 6.5a7.8 7.8 0 0 1 0 11'],
    ['x x1', 'M15.5 9.5l5 5'], ['x x2', 'M20.5 9.5l-5 5']],
};
/** The symbols whose drawing each one stands for: a pack that draws any of them shows its own. */
const SYMBOLS = { shuffle: ['shuffle'], repeat: ['repeat', 'repeat-one'], volume: ['volume-high', 'volume-low', 'volume-mute'] };

/** How far each wave of the speaker is open at level `v` (0 to 1): the first over 0 to .2, the second over .4 to .6. */
export function waves(v) {
  const part = (a, b) => Math.min(1, Math.max(0, (v - a) / (b - a)));
  return v <= 0 ? [0, 0] : [Math.max(.12, part(0, .2)), part(.4, .6)];
}
/** Repeat's next angle: every change of state turns it on by half a turn; the same state stays. */
export const turnTo = (deg, was, now) => (was === undefined || was === now ? deg : deg + 180);

const LIVE = new WeakMap(); // svg -> { kind, g, state, deg }

function build(svg, kind) {
  if (LIVE.has(svg)) return LIVE.get(svg);
  const g = document.createElementNS(NS, 'g');
  g.setAttribute('class', `gl gl-${kind}`);
  g.setAttribute('aria-hidden', 'true');
  for (const [cls, d] of PARTS[kind]) {
    const p = document.createElementNS(NS, 'path');
    p.setAttribute('class', cls);
    p.setAttribute('d', d);
    // One unit long, so a line can be drawn in and out with its dash, whatever its real length.
    if (!cls.startsWith('body') && !cls.startsWith('turn')) p.setAttribute('pathLength', '1');
    g.append(p);
  }
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.append(g);
  svg.classList.add('gl-host');
  const s = { kind, g, state: undefined, deg: 0 };
  LIVE.set(svg, s);
  return s;
}

/** Each running animation of a part, so a new press starts from where it shows. */
const play = (el, frames, opts) => {
  for (const a of el.getAnimations()) if (a.id === 'gl') a.cancel();
  return el.animate(frames, { id: 'gl', ...opts });
};

function shuffleTo(s, on) {
  const was = s.state;
  s.state = on;
  if (was === undefined || was === on || reduce.matches) return;
  const ease = EASE, strong = EASE_STRONG;
  const [a, b, c, ta, tb] = s.g.children;
  if (on) {
    // The long strand runs through; the short one reaches the crossing and goes on beyond it. Both
    // start a little way in, so the glyph never shows empty for a frame.
    const draw = [{ strokeDashoffset: 1.02 }, { strokeDashoffset: 0 }];
    play(a, [{ strokeDashoffset: .8 }, { strokeDashoffset: 0 }], { duration: 340, easing: ease });
    play(b, [{ strokeDashoffset: .6 }, { strokeDashoffset: 0 }], { duration: 150, easing: strong });
    play(c, draw, { duration: 260, delay: 110, easing: ease, fill: 'backwards' });
    // The tips land a pixel past the strands' ends and pull back, the last bit of their way.
    for (const t of [ta, tb]) play(t, [{ opacity: 0, transform: 'translateX(-3px)' }, { opacity: 1, offset: .3 }, { transform: 'translateX(1px)', offset: .72 }, { opacity: 1, transform: 'none' }], { duration: 300, delay: 150, easing: strong, fill: 'backwards' });
  } else {
    for (const t of [ta, tb]) play(t, [{ transform: 'none' }, { transform: 'translateX(-1.5px)', offset: .3 }, { transform: 'none' }], { duration: 280, easing: strong });
  }
}

function repeatTo(s, state) {
  const was = s.state;
  s.state = state;
  s.g.classList.toggle('is-one', state === 'one');
  const deg = turnTo(s.deg, was, state);
  if (deg === s.deg) return;
  const turn = s.g.querySelector('.turn');
  s.deg = deg;
  turn.style.rotate = `${deg}deg`;
  if (reduce.matches) return;
  // Mid turn: from the angle it shows, so fast presses carry on instead of jumping back.
  const running = turn.getAnimations().some((x) => x.id === 'gl');
  const from = running ? getComputedStyle(turn).rotate : `${deg - 180}deg`;
  play(turn, [{ rotate: from === 'none' ? '0deg' : from }, { rotate: `${deg}deg` }], SETTLE);
}

function volumeTo(s, v) {
  const [w1, w2] = waves(v);
  s.g.style.setProperty('--w1', w1.toFixed(3));
  s.g.style.setProperty('--w2', w2.toFixed(3));
  s.g.classList.toggle('muted', v <= 0);
  s.state = v;
}

/* Packs: our parts step aside while a pack draws the icon, so its own shows whole. */
let watch = null;
const hosts = new Set();
function own(svg, kind) {
  const by = SYMBOLS[kind].some((n) => (document.getElementById(`i-${n}`)?.__siBy ?? null) != null);
  svg.classList.toggle('gl-live', !by);
}
function watchPacks() {
  if (watch || typeof MutationObserver !== 'function') return;
  watch = new MutationObserver(() => { for (const [svg, kind] of hosts) own(svg, kind); });
  for (const kind of Object.keys(SYMBOLS)) for (const n of SYMBOLS[kind]) {
    const sym = document.getElementById(`i-${n}`);
    if (sym) watch.observe(sym, { childList: true });
  }
}

/** Gives every button of these glyphs its parts. `root` is searched for them. */
export function initGlyphs(root = document) {
  const add = (svg, kind) => { if (!svg || LIVE.has(svg)) return; build(svg, kind); hosts.add([svg, kind]); own(svg, kind); };
  for (const b of root.querySelectorAll('[data-cmd="shuffle"]')) add(b.querySelector('svg.ic'), 'shuffle');
  for (const b of root.querySelectorAll('[data-cmd="repeat"]')) add(b.querySelector('svg.ic'), 'repeat');
  add(root.querySelector('#muteBtn svg.ic'), 'volume');
  watchPacks();
}

const of = (b) => LIVE.get(b?.querySelector?.('svg.ic'));
/** Shuffle's buttons show `on`. */
export const glyphShuffle = (buttons, on) => { for (const b of buttons) { const s = of(b); if (s) shuffleTo(s, !!on); } };
/** Repeat's buttons show `state`: false, 'all' or 'one'. */
export const glyphRepeat = (buttons, state) => { for (const b of buttons) { const s = of(b); if (s) repeatTo(s, state || 'off'); } };
/** The speaker shows level `v`. */
export const glyphVolume = (button, v) => { const s = of(button); if (s) volumeTo(s, v); };
