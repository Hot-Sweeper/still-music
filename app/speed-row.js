// The two sliders of Speed and reverb (speed.js) under the full player's controls, side by side: the look of a
// song's own sound (songsound.css: filled from the default to the knob, a tick at 1.00x). The name on the
// left; the value on the right only while the slider is held or away from its default. A double click goes back
// to the default, the wheel and the arrow keys move in steps of 0.05 and 5 %. The knob follows the hand at once
// and glides to whatever else changes it (a reset, the next song's own speed).

import { MIN, MAX, STEP, REVERB_STEP, snap, snapReverb, reverbAt, label } from './speed.js';
import { spring } from './gestures.js';

/** Still's ROOM spring (still-browser/design/tokens.json), as the phone's knob. */
const ROOM = { omega: 30, zeta: 1 };
/** How long the wheel counts as a hand on the slider after its last turn. */
const WHEEL_HOLD = 700;
/** A place along the track (0 to 1), under the knob's middle; at an end the fill runs out to the track's cap. */
const stop = (f) => (f <= 0 ? '0%' : f >= 1 ? '100%' : `calc(var(--k) / 2 + ${f} * (100% - var(--k)))`);

/**
 * `box`: the row's element. `words`: { speed, reverb, hint(key), percent(n) }. `move(key, value)` is
 * called with 'speed' or 'reverb' for every new value by hand.
 */
export function createSpeedRow(box, { words: W, move }) {
  const KEYS = {
    speed: { name: W.speed, plain: 1, min: MIN, max: MAX, at: snap, step: (v, n) => snap(v + n * STEP), text: label },
    reverb: { name: W.reverb, plain: 0, min: 0, max: 1, at: reverbAt, step: (v, n) => snapReverb(v + n * REVERB_STEP), text: (v) => W.percent(Math.round(v * 100)) },
  };
  // step="any" lets the knob glide; the values keep their own steps (at).
  box.innerHTML = Object.entries(KEYS).map(([k, s]) => `<div class="np-fx" data-fx="${k}">
      <div class="ss-top"><label for="np-${k}">${s.name}</label><span class="np-fx-v" aria-hidden="true"></span></div>
      <div class="ss-track">${s.plain > s.min ? `<i style="--f:${(s.plain - s.min) / (s.max - s.min)}"></i>` : ''}<input id="np-${k}" class="ss-range" type="range" min="${s.min}" max="${s.max}" step="any" data-default="${s.plain}"></div>
    </div>`).join('');
  for (const [k, s] of Object.entries(KEYS)) {
    s.el = box.querySelector(`[data-fx="${k}"]`);
    s.range = s.el.querySelector('input');
    s.out = s.el.querySelector('.np-fx-v');
    s.frac = (v) => Math.max(0, Math.min(1, (v - s.min) / (s.max - s.min)));
    s.value = s.shown = s.to = s.plain;
    draw(s, s.plain);
  }

  function draw(s, v) {
    s.shown = v;
    s.range.value = v;
    const a = s.frac(s.plain), b = s.frac(v);
    s.range.style.setProperty('--from', stop(Math.min(a, b)));
    s.range.style.setProperty('--to', stop(Math.max(a, b)));
  }
  /** `follow`: the value moves by itself, step by step (Smooth FX), or the hand is on it: no glide of the knob's own. */
  function show(s, v, follow) {
    s.value = v;
    const text = s.text(v);
    if (s.out.textContent !== text) { s.out.textContent = text; s.range.setAttribute('aria-valuetext', text); }
    s.el.classList.toggle('on', Math.abs(v - s.plain) > .001);
    if (follow || s.hand || !box.offsetParent) { s.stop?.(); s.stop = null; s.to = v; return draw(s, v); }
    if (s.to === v) return;
    s.stop?.();
    s.to = v;
    const span = (s.max - s.min) / 1000; // the spring counts in thousandths of the track
    s.stop = spring(s.shown / span, v / span, 0, ROOM, (x) => draw(s, x * span), () => { s.stop = null; draw(s, v); });
  }
  const set = (k, v) => { const s = KEYS[k]; if (Math.abs(v - s.value) < .0005) return; show(s, v); move(k, v); };
  const keyOf = (e) => e.target.closest?.('.np-fx')?.dataset.fx;
  const hold = (s, on) => { clearTimeout(s.rest); s.el.classList.toggle('held', on); };

  box.addEventListener('pointerdown', (e) => {
    const s = KEYS[keyOf(e)];
    if (!s || e.target !== s.range || e.button !== 0) return;
    s.hand = true;
    hold(s, true);
    // The pointer can leave the slider while it drags, so its release is heard on the window.
    const up = () => { s.hand = false; hold(s, false); for (const t of ['pointerup', 'pointercancel']) removeEventListener(t, up, true); };
    for (const t of ['pointerup', 'pointercancel']) addEventListener(t, up, true);
  });
  box.addEventListener('input', (e) => {
    const k = keyOf(e), s = KEYS[k], v = s.at(+s.range.value);
    s.stop?.(); s.stop = null;
    draw(s, v); // onto its step at once
    set(k, v);
  });
  box.addEventListener('dblclick', (e) => { const k = keyOf(e); if (k) set(k, KEYS[k].plain); });
  box.addEventListener('keydown', (e) => {
    const k = keyOf(e), s = KEYS[k];
    if (!s || e.ctrlKey || e.metaKey || e.altKey) return;
    // Space means nothing to a slider: it stays the player's, also after a click in here.
    if (e.key === ' ') { e.preventDefault(); e.stopPropagation(); box.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', code: 'Space', bubbles: true })); return; }
    const to = { ArrowRight: 1, ArrowUp: 1, ArrowLeft: -1, ArrowDown: -1 }[e.key];
    const v = to ? s.step(s.value, to) : { Home: s.min, End: s.max, Delete: s.plain, Backspace: s.plain }[e.key];
    if (v == null) return;
    e.preventDefault();
    e.stopPropagation();
    set(k, v);
  });
  // One notch of a mouse is one step; a touchpad's small moves add up to one. Up is more.
  let turn = 0, turnedAt = 0;
  box.addEventListener('wheel', (e) => {
    const k = keyOf(e), s = KEYS[k];
    if (!s || e.ctrlKey || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
    e.preventDefault();
    e.stopPropagation();
    const d = -e.deltaY * (e.deltaMode ? 40 : 1);
    let n = 0;
    if (Math.abs(d) >= 40) n = Math.sign(d) * Math.max(1, Math.round(Math.abs(d) / 120));
    else {
      if (e.timeStamp - turnedAt > 250 || turn * d < 0) turn = 0;
      turn += d;
      if (Math.abs(turn) >= 40) { n = Math.sign(turn); turn = 0; }
    }
    turnedAt = e.timeStamp;
    if (!n) return;
    hold(s, true);
    s.rest = setTimeout(() => hold(s, false), WHEEL_HOLD);
    set(k, s.step(s.value, n));
  }, { passive: false });

  return {
    /** What is heard now ({ speed, reverb }); `reverbs`: false where there is no reverb to be had. */
    paint(fx, { follow = false, reverbs = true } = {}) {
      show(KEYS.speed, fx.speed, follow);
      show(KEYS.reverb, fx.reverb, follow);
      KEYS.reverb.el.hidden = !reverbs;
      // How to put it back, for a finger or a mouse, whichever this window has now.
      for (const [k, s] of Object.entries(KEYS)) s.range.setAttribute('aria-description', W.hint(k));
    },
  };
}
