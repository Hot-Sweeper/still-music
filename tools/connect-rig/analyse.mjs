// Overlap measurement from a tap dump: the desktop's level (1 kHz pilot) and its place in the song
// (noise cross-correlated against the source), against the ideal phone on the same home clock.
import fs from 'node:fs';
const f32 = (b64) => { const u = Buffer.from(b64, 'base64'); return new Float32Array(u.buffer, u.byteOffset, u.length / 4); };
export function wavLeft(file) {
  const b = fs.readFileSync(file), n = (b.length - 44) / 4, x = new Float32Array(n);
  for (let i = 0; i < n; i++) x[i] = b.readInt16LE(44 + i * 4) / 32767;
  return x;
}
const median = (xs) => { const s = xs.slice().sort((a, b) => a - b); return s[s.length >> 1]; };
export function readTap(dump, src) {
  const L = f32(dump.L), R = f32(dump.R), sr = dump.sr, W = 480;
  // The output's own mapping near each frame (it settles over a new context's first seconds).
  const maps = dump.maps;
  const offAt = (c) => median(maps.filter((m) => Math.abs(m[0] - c) < .15).map((m) => m[1]).concat([]).length ? maps.filter((m) => Math.abs(m[0] - c) < .15).map((m) => m[1]) : [maps.reduce((a, b) => (Math.abs(b[0] - c) < Math.abs(a[0] - c) ? b : a))[1]]);
  const homeOf = (i) => { const c = (dump.from + i) / sr; return c * 1000 + offAt(c); }; // presentation time of recorded frame i
  const rms = (x, a) => { let s = 0; for (let i = a; i < a + W; i++) s += x[i] * x[i]; return Math.sqrt(s / W); };
  function correlate(i, want, c0, span) {
    let best = -1, bestLag = 0;
    let ex = 0; for (let j = i; j < i + W; j++) ex += L[j] * L[j];
    for (let d = c0 - span; d <= c0 + span; d++) {
      const s0 = want + d;
      if (s0 < 0 || s0 + W > src.length) continue;
      let xy = 0, yy = 0;
      for (let j = 0; j < W; j++) { const y = src[s0 + j]; xy += L[i + j] * y; yy += y * y; }
      const c = xy / Math.sqrt(ex * yy);
      if (c > best) { best = c; bestLag = d; }
    }
    return { best, bestLag };
  }
  return { L, R, sr, W, maps, homeOf, rms, correlate };
}
export function analyse(dump, src, h, incoming) {
  const { L, R, sr, W, maps, homeOf, rms, correlate } = readTap(dump, src);
  const T = h.at;
  // Full level: the desktop alone (after the fade in, before the fade out).
  const steady = [];
  for (let i = 0; i + W < R.length; i += W) { const t = homeOf(i + W / 2); if (incoming ? t > T + 1400 : t < T - 150 && t > T - 1500) steady.push(rms(R, i)); }
  const full = median(steady);
  const offs = maps.map((m) => m[1]);
  const res = { sr, miss: dump.miss, offSpread: +(Math.max(...offs) - Math.min(...offs)).toFixed(1), outLat: median(dump.maps.map((m) => m[2])), full: +full.toFixed(5), windows: 0, lowDb: Infinity, highDb: -Infinity, silentBefore: 0, errMin: Infinity, errMax: -Infinity, corrMin: 1, measured: 0, series: [] };
  let lag = null;
  for (let i = 0; i + W < L.length; i += 192) {
    const t = homeOf(i + W / 2);
    if (t < T - 600 || t > T + 1800) continue;
    const k = Math.max(0, Math.min(1, (t - T) / 1200));
    const gd = rms(R, i) / full, gp = incoming ? Math.cos(k * Math.PI / 2) : Math.sin(k * Math.PI / 2);
    const db = 10 * Math.log10(gd * gd + gp * gp);
    res.windows++;
    res.lowDb = Math.min(res.lowDb, db); res.highDb = Math.max(res.highDb, db);
    if (incoming && t < T - 10) res.silentBefore = Math.max(res.silentBefore, gd);
    if (!(t >= T && t < T + 1200 && gd > .05)) continue;
    // Where the phone is at t, in source frames, for the window's first frame.
    const want = Math.round((h.pos + (t - T) / 1000) * sr) - W / 2;
    let { best, bestLag } = correlate(i, want, lag ?? 0, lag === null ? Math.round(.25 * sr) : 96);
    // A jump in the output's timestamp (5 to 15 ms on a new output) moves the place past the near
    // search: search wide again rather than lose the rest of the overlap.
    if (best < .5 && lag !== null) ({ best, bestLag } = correlate(i, want, 0, Math.round(.25 * sr)));
    if (best < .5) continue;
    lag = bestLag;
    const e = lag / sr * 1000; // + : the desktop plays a later place than the phone
    res.measured++;
    res.corrMin = Math.min(res.corrMin, best);
    res.errMin = Math.min(res.errMin, e); res.errMax = Math.max(res.errMax, e);
    res.series.push([Math.round(t - T), +e.toFixed(1)]);
  }
  for (const k of ['lowDb', 'highDb', 'errMin', 'errMax', 'silentBefore', 'corrMin', 'outLat']) res[k] = +(+res[k]).toFixed(3);
  return res;
}
