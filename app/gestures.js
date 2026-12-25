/* Still Music's touch layer. Learned from Still for Android (Browser.kt):
   the finger owns what it touches and moves it 1:1, the axis locks after a
   few pixels, a swipe commits past 28 % of the way or on a flick, and the
   release hands the finger's speed to a spring (DROP ω24 and STRIP_SPRING
   ω22, both critically damped, in still-browser/design/tokens.json, as are
   the sheet and row swipe thresholds below). Edges resist with
   Still's stretch curve. Haptics follow Still: a tick when something
   switches, a firmer tap when a threshold arms, a double tap to confirm. */

const $ = (s, el = document) => el.querySelector(s);
const reduce = matchMedia('(prefers-reduced-motion: reduce)');
const DROP = { omega: 24, zeta: 1 };
const STRIP = { omega: 22, zeta: 1 }; // tokens.json springs.STRIP_SPRING
const EASE = 'cubic-bezier(.16, 1, .3, 1)';
// tokens.json shape: sheetCloseFraction, sheetCloseVelocity (px/s).
const SHEET_CLOSE = .35, SHEET_FLICK = 900;

/* ---------------------------------------------------------------- haptics */

// The web can only vibrate, so each Android HapticFeedbackConstants meaning is a short pattern (ms): press = VIRTUAL_KEY,
// tick = CLOCK_TICK, segment = SEGMENT_TICK, arm/disarm = GESTURE_THRESHOLD_ACTIVATE/DEACTIVATE, long = LONG_PRESS,
// confirm = CONFIRM, reject = REJECT. DESIGN.md (ecosystem) has the rule.
const BUZZ = { press: 8, tick: 6, segment: 6, arm: 12, disarm: 5, long: 16, confirm: [8, 50, 14], reject: [14, 40, 14, 40, 14] };
let lastBuzz = 0;
function buzz(kind = 'tick') {
  // One answer per touch: a control's own call right after the shared one stays quiet.
  const now = performance.now();
  if (now - lastBuzz < 40) return;
  lastBuzz = now;
  try { navigator.vibrate?.(BUZZ[kind] ?? 6); } catch {}
}
/** The kit's haptic (StillUI.haptic), felt in this app's patterns: it knows whether haptics are on, and plays
    the moment's sound when a pack brings one. `moment` names a sound its kind has none for. */
export const haptic = (kind = 'tick', moment) => window.StillUI?.haptic(kind, moment);
export const hapticKinds = Object.keys(BUZZ);

/** The tap a control says by its role: switch tick, radio and tab segment, anything else a press. */
export const tapFor = (el) => {
  const role = el.getAttribute('role');
  return role === 'switch' || role === 'checkbox' ? 'tick' : role === 'radio' || role === 'tab' ? 'segment' : 'press';
};
/** The sound a control makes with a pack's sounds on: a switch or a button that stays pressed says on or off, a
    choice or a section that is not open yet ticks, anything else nothing. */
export const soundFor = (el) => {
  const kind = tapFor(el), state = el.getAttribute(kind === 'tick' ? 'aria-checked' : 'aria-pressed');
  if (state === 'true' || state === 'false') return state === 'true' ? 'toggle-off' : 'toggle-on';
  if (kind === 'tick') return el.checked ? 'toggle-off' : 'toggle-on';
  if (kind === 'segment') return 'tick';
  return el.matches('.tabbar > *, .lib-go') && el.getAttribute('aria-current') !== 'page' ? 'tick' : null;
};

/**
 * Every control on the phone layout answers in the hand, once, here: buttons and rows press, switches tick,
 * radios and tabs tick when the choice changes, sliders tick per step (twenty along a long track) and land firmer at
 * their ends and default, the seek bar ticks only on 10 s marks. `api.duration()` is the song's length in seconds.
 */
export function initControlHaptics(api) {
  const on = () => api.phone();
  window.StillUI?.setHapticHandler(buzz);
  // The tap comes on press, not on release (still-ecosystem DESIGN.md, Haptics; December 2026),
  // so the hand feels the control the moment it is touched. A keyboard's click has no press: it buzzes then.
  const answer = (e) => {
    if (!e.isTrusted) return;
    const el = e.target.closest?.('button, [role=button], [role=switch], [role=radio], [role=tab], [role=menuitem], summary, a[href], .tr, .tile, .mrow');
    if (!el || el.disabled || el.getAttribute('aria-disabled') === 'true' || el.matches('input[type=range]')) return;
    const kind = tapFor(el), kits = /(^|\s)st-/.test(el.className);
    // The kit's own switches and choices answer themselves.
    if (kits && kind !== 'press') return;
    // A choice already chosen says nothing.
    if ((kind === 'segment') && (el.getAttribute('aria-checked') === 'true' || el.getAttribute('aria-selected') === 'true')) return;
    const sound = kits ? null : soundFor(el);
    if (on()) haptic(kind, sound);
    else if (sound) window.StillUI?.sounds.play(sound);
  };
  document.addEventListener('pointerdown', (e) => { if (e.isPrimary && e.button === 0) answer(e); }, true);
  document.addEventListener('click', (e) => { if (e.detail === 0) answer(e); }, true);
  const felt = new WeakMap();
  document.addEventListener('input', (e) => {
    const r = e.target;
    if (!on() || !(r instanceof HTMLInputElement) || r.type !== 'range') return;
    const min = +r.min || 0, max = +r.max || 100, v = +r.value, span = Math.max(1e-9, max - min);
    const last = felt.get(r);
    felt.set(r, v);
    if (last === undefined || last === v) return;
    if (r.classList.contains('seek')) {
      const d = api.duration?.() || 0;
      const sec = (x) => (x - min) / span * d;
      if (v <= min || v >= max || (d > 0 && Math.floor(sec(v) / 10) !== Math.floor(sec(last) / 10))) haptic('tick');
      return;
    }
    const steps = Math.round(span / (+r.step || 1)), stops = Math.min(steps, 20);
    const def = r.dataset.default != null ? +r.dataset.default : r.defaultValue !== '' ? +r.defaultValue : null;
    if (v <= min || v >= max || (def != null && v === def)) haptic('arm');
    else if (Math.floor((v - min) / span * stops) !== Math.floor((last - min) / span * stops)) haptic('tick');
  }, true);
  addEventListener('pointerdown', (e) => { if (e.target instanceof HTMLInputElement && e.target.type === 'range') felt.set(e.target, +e.target.value); }, true);
}

/* ----------------------------------------------------------------- spring */

/** Moves a value to `to` like Still's springs, starting at the finger's speed (px/s). */
export function spring(from, to, v0, { omega, zeta }, frame, done) {
  if (reduce.matches) { frame(to); done?.(); return () => {}; }
  let x = from, v = v0 || 0, last = performance.now(), raf = 0;
  const step = (now) => {
    const dt = Math.min(.064, (now - last) / 1000);
    last = now;
    const n = Math.max(1, Math.ceil(dt / .004)), h = dt / n;
    for (let i = 0; i < n; i++) {
      v += (-omega * omega * (x - to) - 2 * zeta * omega * v) * h;
      x += v * h;
    }
    if (Math.abs(x - to) < .3 && Math.abs(v) < 12) { frame(to); done?.(); return; }
    frame(x);
    raf = requestAnimationFrame(step);
  };
  raf = requestAnimationFrame(step);
  return () => cancelAnimationFrame(raf);
}

/** Still's edge stretch: past the end a page moves at most 7.5 % of its width. */
const stretch = (dx, w) => {
  const d = Math.abs(dx) / w;
  return Math.sign(dx) * w * .075 * d / (d + .35);
};
/** Soft rubber band past a limit. */
const rubber = (x, limit) => {
  const a = Math.abs(x);
  if (a <= limit) return x;
  return Math.sign(x) * (limit + (a - limit) * .25);
};

/* ------------------------------------------------------------------ drag */

let swallowUntil = 0;
addEventListener('click', (e) => {
  if (performance.now() < swallowUntil) { e.stopPropagation(); e.preventDefault(); }
}, true);

/**
 * One finger, one element. `pick` finds the element under the pointer,
 * `down` may refuse, `start` runs once the axis is known (return false to
 * let the browser have it), `move` follows, `end` gets the release speed,
 * `tap` runs when the finger never moved, `after` always runs last.
 */
function drag(root, { pick = () => root, axis = 'both', down, start, move, end, tap, after }) {
  root.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || !e.isPrimary) return;
    const el = pick(e);
    if (!el || (down && down(e, el) === false)) return;
    const g = { el, x0: e.clientX, y0: e.clientY, dx: 0, dy: 0, vx: 0, vy: 0, lock: null, on: false, pts: [[e.timeStamp, e.clientX, e.clientY]] };
    const mv = (ev) => {
      if (ev.pointerId !== e.pointerId) return;
      g.dx = ev.clientX - g.x0;
      g.dy = ev.clientY - g.y0;
      g.pts.push([ev.timeStamp, ev.clientX, ev.clientY]);
      if (g.pts.length > 12) g.pts.shift();
      if (!g.lock) {
        if (Math.hypot(g.dx, g.dy) < 8) return;
        g.lock = Math.abs(g.dx) > Math.abs(g.dy) ? 'x' : 'y';
        if ((axis !== 'both' && g.lock !== axis) || (start && start(g) === false)) return stop('abandon');
        try { el.setPointerCapture(e.pointerId); } catch {}
        g.on = true;
      }
      if (ev.cancelable) ev.preventDefault();
      move(g);
    };
    const up = (ev) => { if (ev.pointerId === e.pointerId) stop(ev.type === 'pointercancel' ? 'cancel' : 'up', ev); };
    const stop = (how, ev) => {
      removeEventListener('pointermove', mv);
      removeEventListener('pointerup', up);
      removeEventListener('pointercancel', up);
      if (g.on) {
        const [t1, x1, y1] = g.pts[g.pts.length - 1];
        const old = g.pts.find(([t]) => t1 - t <= 100) || g.pts[0];
        const dt = Math.max(8, t1 - old[0]);
        g.vx = (x1 - old[1]) / dt * 1000;
        g.vy = (y1 - old[2]) / dt * 1000;
        g.cancelled = how === 'cancel';
        swallowUntil = performance.now() + 350;
        end?.(g);
      } else if (how === 'up') tap?.(g, ev);
      after?.(g);
    };
    addEventListener('pointermove', mv, { passive: false });
    addEventListener('pointerup', up);
    addEventListener('pointercancel', up);
  });
}

/* --------------------------------------------------------------- gestures */

/**
 * What moves with the finger by itself: the full player as a sheet, the cover's reel, the mini
 * player and the seek line. What each swipe does is the person's, a pack's or the app's choice
 * (contracts/gestures.json): api.action(trigger) names it. Next, previous and open play out here,
 * under the finger; everything else goes through the kit (bindPlaces, below).
 * api: phone(), action(trigger), neighbour(dir) -> track|null, go(dir), coverHtml(track),
 * openNp(follow), closeNp(now), progress() -> 0..1, duration(), scrub(on), preview(p), seek(p)
 */
export function initGestures(api) {
  const np = $('#np');
  const scrim = $('#npScrim');
  const H = () => np.offsetHeight || innerHeight;
  /** The song a swipe goes to: 1 the next, -1 the one before, 0 when it does something else. side: 1 is a finger going left. */
  const songOf = (place, side) => SONG_STEP[api.action(`${place}.${side > 0 ? 'swipeLeft' : 'swipeRight'}`)] || 0;

  // ---- the full player as a sheet: pull it down from the top or the cover
  let sheetY = 0, sheetAnim = null;
  const setSheet = (y) => {
    sheetY = y;
    np.style.translate = `0 ${y}px`;
    scrim.style.opacity = String(.32 * Math.max(0, 1 - y / H()));
  };
  const sheet = {
    start(g) {
      if (g.dy < 0 || np.scrollTop > 2) return false;
      sheetAnim?.();
      np.style.transition = 'none';
      scrim.hidden = false;
      return true;
    },
    move(g) { setSheet(Math.max(0, g.dy) || rubber(g.dy, 0) * .12); },
    end(g) {
      const close = !g.cancelled && (sheetY / H() > SHEET_CLOSE || g.vy > SHEET_FLICK);
      if (close) haptic('tick');
      sheetAnim = spring(sheetY, close ? H() : 0, g.vy, DROP, setSheet, () => {
        scrim.hidden = true;
        if (close) api.closeNp(true);
        else { np.style.translate = ''; np.style.transition = ''; }
      });
    },
  };
  drag($('.np-top'), { axis: 'y', down: () => api.phone(), start: sheet.start, move: sheet.move, end: sheet.end });

  // ---- the cover: slide it to the next or previous song
  const art = $('.np-art');
  const reel = $('.np-reel');
  const GAP = 28;
  let ghost = null, gdir = 0, reelAnim = null;
  const W = () => art.offsetWidth + GAP;
  const setReel = (x) => { reel.style.translate = `${x}px 0`; };
  const ghostFor = (dir) => {
    if (gdir === dir) return ghost;
    ghost?.remove();
    ghost = null;
    gdir = dir;
    const step = songOf('cover', dir), t = step && api.neighbour(step);
    if (!t) return null;
    ghost = document.createElement('div');
    ghost.className = 'np-ghost';
    ghost.style.left = `${dir * W()}px`;
    ghost.innerHTML = api.coverHtml(t);
    reel.append(ghost);
    return ghost;
  };
  const clearReel = () => { reel.style.translate = ''; ghost?.remove(); ghost = null; gdir = 0; };
  drag(art, {
    axis: 'both',
    down: () => { reelAnim?.(); },
    start: (g) => (g.lock === 'y' ? (api.phone() ? sheet.start(g) : false) : !!songOf('cover', g.dx < 0 ? 1 : -1)),
    move: (g) => {
      if (g.lock === 'y') return sheet.move(g);
      const dir = g.dx < 0 ? 1 : -1;
      setReel(ghostFor(dir) ? g.dx : stretch(g.dx, W()));
    },
    end: (g) => {
      if (g.lock === 'y') return sheet.end(g);
      const dir = g.dx < 0 ? 1 : -1;
      const w = W();
      const p = Math.abs(g.dx) / w;
      const flick = (-g.vx * dir) / w;
      const go = !!ghost && gdir === dir && !g.cancelled && (p > .28 || (flick > .75 && p > .04));
      const step = songOf('cover', dir);
      const from = ghost ? g.dx : stretch(g.dx, w);
      if (go) haptic('tick');
      reelAnim = spring(from, go ? -dir * w : 0, g.vx, STRIP, setReel, () => {
        if (go) api.go(step);
        clearReel();
        if (go) enter($('.np-titles'), dir);
      });
    },
  });

  // ---- the mini player: sideways skips, up opens the full player under the finger
  const mini = $('.player .p-now');
  let miniAnim = null;
  const setMini = (x) => {
    mini.style.translate = `${x}px 0`;
    mini.style.opacity = String(Math.max(0, 1 - Math.abs(x) / mini.offsetWidth * 1.2));
  };
  drag(mini, {
    axis: 'both',
    down: (e) => api.phone() && !e.target.closest('[data-like]'),
    start: (g) => {
      miniAnim?.();
      if (g.lock === 'x') return !!songOf('mini', g.dx < 0 ? 1 : -1);
      if (g.dy > 0 || api.action('mini.swipeUp') !== 'open') return false;
      api.openNp(true);
      scrim.hidden = false;
      setSheet(H());
      return true;
    },
    move: (g) => {
      if (g.lock === 'y') return setSheet(Math.max(rubber(H() + g.dy, 0) * .12 + Math.max(0, H() + g.dy) * .88, 0));
      const dir = g.dx < 0 ? 1 : -1;
      setMini(songOf('mini', dir) && api.neighbour(songOf('mini', dir)) ? g.dx : stretch(g.dx, mini.offsetWidth));
    },
    end: (g) => {
      if (g.lock === 'y') {
        const h = H();
        const open = !g.cancelled && ((-g.vy / h) > .7 || (sheetY / h < .7 && g.vy < 1100));
        if (open) haptic('arm');
        sheetAnim = spring(sheetY, open ? 0 : h, g.vy, DROP, setSheet, () => {
          scrim.hidden = true;
          if (open) { np.style.translate = ''; np.style.transition = ''; api.focusNp?.(); }
          else api.closeNp(true);
        });
        return;
      }
      const dir = g.dx < 0 ? 1 : -1;
      const w = mini.offsetWidth;
      const step = songOf('mini', dir), has = !!step && !!api.neighbour(step);
      const p = Math.abs(g.dx) / w;
      const go = has && !g.cancelled && (p > .28 || ((-g.vx * dir) / w > .75 && p > .04));
      if (go) haptic('tick');
      const from = has ? g.dx : stretch(g.dx, w);
      miniAnim = spring(from, go ? -dir * w : 0, g.vx, STRIP, setMini, () => {
        mini.style.translate = '';
        mini.style.opacity = '';
        if (!go) return;
        api.go(step);
        enter(mini, dir);
      });
    },
  });

  // ---- the seek line: grab it anywhere, it moves from where it is (never jumps)
  const seekWrap = $('.np-seek');
  let p0 = 0, p = 0, atEdge = false;
  drag(seekWrap, {
    axis: 'x',
    down: () => {
      if (!api.phone() && !matchMedia('(pointer: coarse)').matches) return false;
      if (!api.duration()) return false;
      p0 = p = api.progress();
      atEdge = false;
      api.scrub(true);
      seekWrap.classList.add('held');
      return true;
    },
    move: (g) => {
      p = Math.min(1, Math.max(0, p0 + g.dx / seekWrap.offsetWidth));
      const edge = p === 0 || p === 1;
      if (edge && !atEdge) haptic('tick');
      atEdge = edge;
      api.preview(p);
    },
    end: (g) => { if (!g.cancelled) api.seek(p); },
    after: () => { seekWrap.classList.remove('held'); api.scrub(false); },
  });
}

/** The new song's text slides in from the side it came from. */
function enter(el, dir) {
  if (!el || reduce.matches) return;
  el.animate([{ translate: `${dir * 36}px 0`, opacity: 0 }, { translate: '0 0', opacity: 1 }], { duration: 380, easing: EASE });
}

/* -------------------------------------- what the person or a pack chose */

const SONG_STEP = { next: 1, previous: -1 };
const isOpen = (trigger, name) => trigger === 'mini.swipeUp' && name === 'open';
const isReel = (trigger, name) => /^(cover|mini)\.swipe(Left|Right)$/.test(trigger) && name in SONG_STEP;

/** One double click does one thing. The browser counts two presses close in time and place as one double click
    wherever they land: when the first click opened a part under the pointer (`opens`: the side panel's or the bar's
    cover opens the big player), the second press is no click or double click of that part as well (its picture, a
    pack's like). `win`: where clicks arrive; returns a function that stops it. */
export function oneThingPerDoubleClick(opens, win = window) {
  let opened = null; // { from: what the first click opened something from, at }
  const click = (e) => {
    if (!e.isTrusted) return;
    if (e.detail >= 2 && opened && e.timeStamp - opened.at < 700 && !opened.from.contains(e.target)) {
      e.stopImmediatePropagation();
      e.preventDefault();
      return;
    }
    if (e.type === 'click' && e.detail <= 1) {
      const from = e.target?.closest?.(opens);
      opened = from ? { from, at: e.timeStamp } : null;
    }
  };
  win.addEventListener('click', click, true);
  win.addEventListener('dblclick', click, true);
  return () => { win.removeEventListener('click', click, true); win.removeEventListener('dblclick', click, true); };
}

/**
 * Binds every place of contracts/gestures.json through the kit. places: { cover, bar, mini, row: [el, rows] },
 * actions: { name: (target, info) }, icons for the rows' hints. Returns { again() }: called when a choice changed.
 */
export function bindPlaces({ action, actions, icons, places, phone, busy }) {
  const UI = window.StillUI;
  if (!UI) return { again() {} };
  // What the finger moves itself (initGestures) is not the kit's to move as well.
  const forPlaces = { gesture: (t) => { const name = action(t); return isReel(t, name) || isOpen(t, name) ? null : name; } };
  // A press on a control in the bar is that control's: a double click on Next is two songs further.
  let over = null;
  for (const type of ['dblclick', 'auxclick', 'pointerdown', 'wheel']) places.bar.addEventListener(type, (e) => { over = e; }, { capture: true, passive: true });
  const off = (sel) => !over?.target.closest?.(sel);
  oneThingPerDoubleClick('[data-cmd="big"]');
  const free = () => over?.type === 'wheel' || off(over?.type === 'dblclick' ? 'a, button, input' : 'a, input');
  let offs = [];
  const again = () => {
    for (const off of offs) off();
    offs = [
      UI.gestures(places.cover, { place: 'cover', actions, packs: forPlaces }),
      UI.gestures(places.bar, { place: 'bar', actions, packs: forPlaces, when: free }),
      UI.gestures(places.mini, { place: 'mini', actions, packs: forPlaces, when: () => phone() && off('[data-like], [data-cmd="hit"]') }),
      UI.gestures(places.row[0], { place: 'row', rows: places.row[1], actions, icons, packs: forPlaces, when: () => true }),
    ];
  };
  again();
  // A letter that starts a search is typed by the page itself (app.js), so it is not taken here.
  const forKeys = { gesture: (t) => { const name = action(t); return name === 'search' && /^key\.[a-z]$/.test(t) ? null : name; } };
  UI.keys({ actions, packs: forKeys, when: (e) => !busy(e) });
  return { again };
}
