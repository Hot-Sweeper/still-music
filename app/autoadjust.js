// Auto: listens to a song once and finds the sound settings it needs
// (adjust.js). Pure and the same on the phone: it takes the song's two
// channels and their sample rate (the app decodes at 22050 Hz, which is
// plenty and fast) and returns { pan, width, feed } plus what it found, so
// the panel can say it in words. Swap and volume are never touched: a swapped
// song cannot be heard in the numbers, and Even out loudness already levels.
//
// THE RULES, exactly:
//
// 1. Windows of 100 ms. Each gets three sums over its samples, twice: on the
//    "level" signal (the song through a one pole high pass at 100 Hz, so the
//    deep bass does not outweigh what the ear hears as level) and on the
//    "low" signal (the song through a one pole low pass at 1000 Hz, where
//    crossfeed acts and where a hard panned bass or drum kit gives itself away):
//      LL = sum L^2, RR = sum R^2, LR = sum L * R.
//    One pole: y[i] = (1 - x) * s[i] + x * y[i - 1], x = exp(-2 pi f / rate);
//    the high pass is s[i] - y[i] with f = 100.
// 2. Silence and quiet passages are left out: a window counts when its level
//    power (LL + RR) / (2 * samples) is above -60 dBFS and above the mean power
//    of those windows less 20 dB. Fewer than 10 windows count: nothing found.
// 3. One side only: when one side's level energy (sum of LL or RR over the
//    windows that count) is 25 dB or more under the other's, the song is
//    width 0 (mono, the same on both ears), feed 0, pan 0. Done.
// 4. Phase: mid M = (L + R) / 2 and side S = (L - R) / 2, from the sums:
//      EM = (LL + RR + 2 LR) / 4,  ES = (LL + RR - 2 LR) / 4  (level signal).
//    When ES > 1.5 * EM (more side than middle: out of phase, a polarity or
//    phase problem), width = sqrt(EM / ES), rounded down to 0.05, at least 0.5.
//    Otherwise width stays 1: Auto never widens.
// 5. Feed, on the low signal with that width (S scaled by width):
//      per window k: m = EM_k, s = width^2 * ES_k, rho_k = |m - s| / (m + s)
//      (1 = mono, also mono out of phase, which feed would only thin out;
//      0 = the sides share nothing or one side is silent), weighted by the
//      window's low energy m + s:
//        rho  = sum((m + s) * rho_k) / sum(m + s)
//        one  = share of that energy in windows whose louder side is 10 dB or
//               more over the other (LL_k / RR_k >= 10 or <= 0.1)
//      feed = max((0.6 - rho) / (0.6 - 0.15), one / 0.4), clamped to 0..1,
//      rounded to 0.05; under 0.15 it is 0 (a well mixed song is left alone).
//    So a song whose lows are 60 % or more shared gets none (well mixed songs
//    measure 0.75 to 0.95), one shared 15 % or less (1960s stereo: drums
//    left, voice right) gets all of it, and so does one with 40 % of its
//    energy in passages heard on one side only.
// 6. Balance, last, on what the ears get: the level signal through width,
//    then the feed (adjust.js feedSamples at this rate), summed over the
//    windows that count:  diff = 10 * log10(sum L'^2 / sum R'^2)  in dB.
//    Under 1 dB apart: pan 0. Otherwise the louder side is turned down by
//      fix = min(|diff| * (1 - feed / 2), 6) dB,
//      pan = 1 - 10^(-fix / 20), positive (turning the left down) when the
//      left is louder, rounded to 0.01.
//    Two things keep it from overcorrecting: it measures after the feed,
//    which already evens out part of it, and in a song that needs feed part
//    of the difference is the arrangement (a voice on one side), not a fault,
//    so at feed 1 only half of it is corrected.
//
// The rules treat left and right alike, so with swap on the app mirrors the
// result (pan changes sign, left and right trade places in the words).

import { feedSamples } from './adjust.js';

export const AUTO = Object.freeze({
  win: 0.1, levelCut: 100, lowCut: 1000, gateAbs: -60, gateRel: -20, minWindows: 10,
  oneSide: 25, phase: 1.5, minWidth: 0.5,
  rhoNone: 0.6, rhoFull: 0.15, oneDb: 10, oneFull: 0.4, minFeed: 0.15,
  panMin: 1, panMax: 6,
});

const pole = (f, rate) => Math.exp(-2 * Math.PI * f / rate);

/** The analysis. `L` and `R` are Float32Arrays of one length (mono: give the same array twice). */
export function autoAdjust(L, R, rate) {
  const A = AUTO, len = Math.min(L.length, R.length), w = Math.max(1, Math.round(A.win * rate)), nw = Math.floor(len / w);
  const plain = { pan: 0, width: 1, feed: 0 };
  const found = { windows: 0, diff: 0, rho: 1, one: 0, side: 0, only: null };
  if (nw < A.minWindows) return { ...plain, found };
  // 1. The two filtered signals, and their sums per window.
  const hL = new Float32Array(len), hR = new Float32Array(len);
  const xh = pole(A.levelCut, rate), xl = pole(A.lowCut, rate);
  const lev = new Float64Array(nw * 3), low = new Float64Array(nw * 3);
  let yhl = 0, yhr = 0, yll = 0, ylr = 0;
  for (let k = 0; k < nw; k++) {
    let a = 0, b = 0, c = 0, d = 0, e = 0, f = 0;
    for (let i = k * w, end = i + w; i < end; i++) {
      const l = L[i], r = R[i];
      yhl = (1 - xh) * l + xh * yhl; yhr = (1 - xh) * r + xh * yhr;
      const hl = l - yhl, hr = r - yhr;
      hL[i] = hl; hR[i] = hr;
      a += hl * hl; b += hr * hr; c += hl * hr;
      yll = (1 - xl) * l + xl * yll; ylr = (1 - xl) * r + xl * ylr;
      d += yll * yll; e += ylr * ylr; f += yll * ylr;
    }
    lev.set([a, b, c], k * 3); low.set([d, e, f], k * 3);
  }
  // 2. The windows that count.
  const pow = (k) => (lev[k * 3] + lev[k * 3 + 1]) / (2 * w);
  const abs = 10 ** (A.gateAbs / 10);
  let sum = 0, n = 0;
  for (let k = 0; k < nw; k++) if (pow(k) > abs) { sum += pow(k); n++; }
  if (n < A.minWindows) return { ...plain, found };
  const gate = Math.max(abs, (sum / n) * 10 ** (A.gateRel / 10));
  const keep = [];
  for (let k = 0; k < nw; k++) if (pow(k) > gate) keep.push(k);
  found.windows = keep.length;
  if (keep.length < A.minWindows) return { ...plain, found };
  let LL = 0, RR = 0, LR = 0;
  for (const k of keep) { LL += lev[k * 3]; RR += lev[k * 3 + 1]; LR += lev[k * 3 + 2]; }
  // 3. One side only.
  const tiny = 1e-12;
  if (Math.min(LL, RR) <= Math.max(LL, RR) * 10 ** (-A.oneSide / 10)) {
    found.only = LL > RR ? 'left' : 'right';
    found.diff = 10 * Math.log10((LL + tiny) / (RR + tiny));
    return { pan: 0, width: 0, feed: 0, found };
  }
  // 4. Phase.
  const EM = (LL + RR + 2 * LR) / 4, ES = (LL + RR - 2 * LR) / 4;
  found.side = ES / Math.max(EM, tiny);
  let width = 1;
  if (ES > A.phase * EM) width = Math.max(A.minWidth, Math.floor(Math.sqrt(Math.max(EM, 0) / ES) * 20 + 1e-9) / 20);
  // 5. Feed.
  let we = 0, wr = 0, one = 0;
  for (const k of keep) {
    const ll = low[k * 3], rr = low[k * 3 + 1], lr = low[k * 3 + 2];
    const m = Math.max(0, (ll + rr + 2 * lr) / 4), s = width * width * Math.max(0, (ll + rr - 2 * lr) / 4), e = m + s;
    if (e <= tiny) continue;
    we += e; wr += Math.abs(m - s);
    const ratio = (ll + tiny) / (rr + tiny);
    if (ratio >= 10 ** (A.oneDb / 10) || ratio <= 10 ** (-A.oneDb / 10)) one += e;
  }
  const rho = we ? wr / we : 1;
  found.rho = rho; found.one = we ? one / we : 0;
  let feed = Math.max((A.rhoNone - rho) / (A.rhoNone - A.rhoFull), found.one / A.oneFull);
  feed = Math.round(Math.min(1, Math.max(0, feed)) * 20) / 20;
  if (feed < A.minFeed) feed = 0;
  // 6. Balance, on what the ears get.
  let eL = hL, eR = hR;
  if (width !== 1) {
    const same = (1 + width) / 2, other = (1 - width) / 2;
    eL = new Float32Array(len); eR = new Float32Array(len);
    for (let i = 0; i < len; i++) { eL[i] = same * hL[i] + other * hR[i]; eR[i] = other * hL[i] + same * hR[i]; }
  }
  if (feed) [eL, eR] = feedSamples(eL, eR, { feed }, rate);
  let sL = 0, sR = 0;
  for (const k of keep) for (let i = k * w, end = i + w; i < end; i++) { sL += eL[i] * eL[i]; sR += eR[i] * eR[i]; }
  const diff = 10 * Math.log10((sL + tiny) / (sR + tiny));
  found.diff = diff;
  let pan = 0;
  if (Math.abs(diff) >= A.panMin) pan = Math.sign(diff) * Math.round((1 - 10 ** (-Math.min(Math.abs(diff) * (1 - feed / 2), A.panMax) / 20)) * 100) / 100;
  return { pan, width, feed, found };
}
