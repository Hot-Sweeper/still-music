// Beat impact analysis for the now playing cover bounce.
// Self-contained ES module: no imports, no DOM. Runs in a Web Worker and in Node.
//
//   const r = findImpacts(pcm, sampleRate); // in a worker: kicks, bass, tempo, character
//   const b = bounceOf(r);                 // what the cover does: { idx, W (spring), punch }
//   const p = pulseAt(b.idx, t);           // about -0.25..0.97, C1-continuous, cheap per frame
//
// How it works
// 1. Downsample to about 11 kHz, normalise loudness.
// 2. Onset strength per candidate band:
//    kick  : the rise below 100 Hz, weighted by how loud the sub gets against
//            the mix, how much of the rise sits there rather than in 150 to
//            600 Hz, and whether it falls in pitch (see analyse)
//    low   : time-domain low rise alone: 808s, bass hits, kicks over a sustain
//    bass  : the low rise, loud enough to be the bass and not a snare's leak
//    snare : STFT flux 1.5 to 5 kHz, weighted by how many groups rise at once,
//            so noisy snares and claps count and tonal cowbells or vocals do not
//    broad : mean flux of all bands
//    The STFT flux is SuperFlux style (each group against the max of its
//    neighbours two frames earlier), so sustains, glides and vibrato barely count.
// 3. Per band: adaptive peak picking (local mean plus spread, absolute dB floor,
//    tempo aware minimum spacing), pattern support (hits that repeat 1, 2 or 4
//    beats away keep their strength), local plus global normalisation and
//    loudness weighting. The band with the best periodicity x grid regularity x
//    contrast x density (1 to 4 strong hits per second) wins.
// 4. Confidence comes from the winner's groove (how strongly its onsets repeat
//    one, two or four beats on, times its grid regularity); kicks and bass are
//    judged against the groove's tempo too. Below about 0.15 hits fade out
//    completely (ambient, choir, film score), above about 0.42 they all stay.
// 5. Tempo (folded into 60 to 180 bpm, with a confidence) and the song's
//    character: how hard it hits, 0 to 1 (punchOf). bounceOf turns all of it
//    into what the cover does.

const TARGET_SR = 11025;
const N = 512;            // STFT window
const LAG = 2;            // SuperFlux frame lag
const MIN_GAP = 0.14;     // seconds between hits, at least
const KICK_GAP = 0.1;     // seconds between two kicks that both glide (see pickPeaks)
const DROP_BELOW = 0.12;  // strengths under this are ghost notes and dropped
const CONF_LO = 0.15, CONF_HI = 0.42;
const ABS_FLOOR = { kick: 1.5, low: 3, bass: 2, snare: 0.8, broad: 1.5 };
const KNOCK = 6;          // onset strength (dB) of a clear pitched kick the sub missed
const LOW_BIAS = 0.0117; // seconds, time-domain low band (measured on synthetic kicks)
const TIME_BIAS = 0.0175; // seconds added to every hit time (measured on synthetic kicks)
/** Raised when the result changes, so stored impacts are found again. */
export const VERSION = 8;

// ---------------------------------------------------------------- resampling

function downsample(pcm, sr) {
  const factor = Math.max(1, Math.round(sr / TARGET_SR));
  if (factor === 1) return { x: Float32Array.from(pcm, (v) => (Number.isFinite(v) ? v : 0)), fs: sr };
  // Windowed sinc low-pass, evaluated only at output samples.
  const taps = 6 * factor + 1;
  const half = (taps - 1) / 2;
  const fc = 0.45 / factor;
  const h = new Float32Array(taps);
  let sum = 0;
  for (let i = 0; i < taps; i++) {
    const m = i - half;
    const sinc = m === 0 ? 2 * fc : Math.sin(2 * Math.PI * fc * m) / (Math.PI * m);
    const w = 0.42 - 0.5 * Math.cos((2 * Math.PI * i) / (taps - 1)) + 0.08 * Math.cos((4 * Math.PI * i) / (taps - 1));
    h[i] = sinc * w;
    sum += h[i];
  }
  for (let i = 0; i < taps; i++) h[i] /= sum;
  const outLen = Math.floor(pcm.length / factor);
  const x = new Float32Array(outLen);
  const n = pcm.length;
  for (let o = 0; o < outLen; o++) {
    const c = o * factor - half;
    let acc = 0;
    if (c >= 0 && c + taps <= n) {
      for (let i = 0; i < taps; i++) acc += pcm[c + i] * h[i];
    } else {
      for (let i = 0; i < taps; i++) {
        const j = c + i;
        if (j >= 0 && j < n) acc += pcm[j] * h[i];
      }
    }
    x[o] = Number.isFinite(acc) ? acc : 0; // a NaN sample only blanks its neighbourhood
  }
  return { x, fs: sr / factor };
}

// ---------------------------------------------------------------- FFT

function makeFFT(n) {
  // Complex radix-2 FFT of size n (in place), used as a real FFT of size 2n.
  const levels = Math.log2(n) | 0;
  const rev = new Uint32Array(n);
  for (let i = 0; i < n; i++) {
    let r = 0;
    for (let b = 0; b < levels; b++) r |= ((i >> b) & 1) << (levels - 1 - b);
    rev[i] = r;
  }
  const cos = new Float64Array(n / 2);
  const sin = new Float64Array(n / 2);
  for (let i = 0; i < n / 2; i++) {
    cos[i] = Math.cos((2 * Math.PI * i) / n);
    sin[i] = Math.sin((2 * Math.PI * i) / n);
  }
  return function fft(re, im) {
    for (let i = 0; i < n; i++) {
      const j = rev[i];
      if (j > i) {
        let t = re[i]; re[i] = re[j]; re[j] = t;
        t = im[i]; im[i] = im[j]; im[j] = t;
      }
    }
    for (let size = 2; size <= n; size <<= 1) {
      const halfSize = size >> 1;
      const step = n / size;
      for (let i = 0; i < n; i += size) {
        for (let j = i, k = 0; j < i + halfSize; j++, k += step) {
          const l = j + halfSize;
          const tr = re[l] * cos[k] + im[l] * sin[k];
          const ti = -re[l] * sin[k] + im[l] * cos[k];
          re[l] = re[j] - tr; im[l] = im[j] - ti;
          re[j] += tr; im[j] += ti;
        }
      }
    }
  };
}

// ---------------------------------------------------------------- features

function analyse(x, fs) {
  const hop = Math.round(fs / 86);
  const frames = x.length >= N ? Math.floor((x.length - N) / hop) + 1 : 0;
  const binHz = fs / N;
  const bin = (hz) => Math.max(1, Math.min(N / 2 - 1, Math.round(hz / binHz)));
  const bands = {
    low: [bin(30), bin(150)],
    mid: [bin(150), bin(1500) - 1],
    snare: [bin(1500), bin(5000)],
  };
  const kMax = bin(5000);

  // Loudness normalisation so the log floor means the same in every song.
  let ss = 0;
  for (let i = 0; i < x.length; i++) ss += x[i] * x[i];
  const rms = Math.sqrt(ss / Math.max(1, x.length)) || 1e-9;
  const gain = 0.2 / rms;
  const gamma = 80 * gain; // log(1 + gamma*|X|): about 80 dB of useful range

  const win = new Float32Array(N);
  for (let i = 0; i < N; i++) win[i] = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / N);
  const M = N / 2;
  const fft = makeFFT(M);
  const re = new Float64Array(M);
  const im = new Float64Array(M);
  const tc = new Float64Array(M + 1);
  const ts = new Float64Array(M + 1);
  for (let k = 0; k <= M; k++) { tc[k] = Math.cos((Math.PI * k) / M); ts[k] = Math.sin((Math.PI * k) / M); }

  // Bins are pooled into groups before the log: single bins in the low band,
  // pairs in the mid band, triples in the snare band. Same picture, a third of the logs.
  const gStart = [], gEnd = [], gBand = [];
  const addGroups = (lo, hi, size, band) => {
    for (let k = lo; k <= hi; k += size) { gStart.push(k); gEnd.push(Math.min(hi, k + size - 1)); gBand.push(band); }
  };
  addGroups(1, bands.low[0] - 1, 1, 3); // below the low band: energy only
  addGroups(bands.low[0], bands.low[1], 1, 0);
  addGroups(bands.low[1] + 1, bands.mid[1], 2, 1);
  addGroups(bands.snare[0], bands.snare[1], 3, 2);
  const G = gStart.length;
  const nG = [0, 0, 0, 0];
  for (let g = 0; g < G; g++) nG[gBand[g]]++;
  const lmTop = bin(600), subTop = bin(100);
  let nLM = 0, nSub = 0;
  for (let g = 0; g < G; g++) {
    if (gBand[g] === 1 && gEnd[g] <= lmTop) nLM++;
    if (gBand[g] === 0 && gEnd[g] <= subTop) nSub++;
  }
  const pw = new Float64Array(kMax + 1);

  const ring = [];
  for (let i = 0; i <= LAG; i++) ring.push(new Float32Array(G + 2));
  const onLow = new Float32Array(frames);
  const onMid = new Float32Array(frames);
  const onLowMid = new Float32Array(frames); // 150 to 600 Hz: a bass note's harmonics, a snare's body
  const onSub = new Float32Array(frames);    // 30 to 100 Hz: where a kick or an 808 lands
  const eSub = new Float32Array(frames);
  const cLow = new Float32Array(frames);     // where the low end's energy sits, in Hz (a kick falls in pitch)
  const pitchLow = new Float32Array(frames); // the strongest pitch under 250 Hz, in Hz
  const cTop = bin(250);
  const onSnare = new Float32Array(frames);
  const onSnareRaw = new Float32Array(frames);
  const eLow = new Float32Array(frames);  // band energy in dB
  const eSnare = new Float32Array(frames);
  const eAll = new Float32Array(frames);
  const DB = 10 / Math.LN10;
  const g2 = gain * gain;

  for (let f = 0; f < frames; f++) {
    const off = f * hop;
    for (let i = 0; i < M; i++) {
      re[i] = x[off + 2 * i] * win[2 * i];
      im[i] = x[off + 2 * i + 1] * win[2 * i + 1];
    }
    fft(re, im);
    for (let k = 1; k <= kMax; k++) {
      const mk = M - k;
      const zr = re[k], zi = im[k];
      const wr = k === M ? re[0] : re[mk];
      const wi = k === M ? im[0] : im[mk];
      const ar = 0.5 * (zr + wr), ai = 0.5 * (zi - wi);
      const br = 0.5 * (zi + wi), bi = -0.5 * (zr - wr);
      const xr = ar + tc[k] * br + ts[k] * bi;
      const xi = ai + tc[k] * bi - ts[k] * br;
      pw[k] = xr * xr + xi * xi;
    }
    let cw = 0, cs = 0;
    for (let k = 1; k <= cTop; k++) { cw += pw[k]; cs += k * pw[k]; }
    cLow[f] = cw > 0 ? (cs / cw) * binHz : 0;
    let pk = 1;
    for (let k = 2; k <= cTop; k++) if (pw[k] > pw[pk]) pk = k;
    { const a = Math.sqrt(pw[pk - 1] || 0), b = Math.sqrt(pw[pk]), c = Math.sqrt(pw[pk + 1] || 0), den = a - 2 * b + c;
      pitchLow[f] = (pk + (den < 0 ? Math.max(-0.5, Math.min(0.5, (0.5 * (a - c)) / den)) : 0)) * binHz; }
    const L = ring[f % (LAG + 1)];
    const P = ring[(f + 1) % (LAG + 1)]; // frame f - LAG
    let pLow = 0, pSn = 0, pAll = 0, pSub = 0;
    for (let g = 0; g < G; g++) {
      let p = 0;
      for (let k = gStart[g]; k <= gEnd[g]; k++) p += pw[k];
      pAll += p;
      const band = gBand[g];
      if (band === 0) { pLow += p; if (gEnd[g] <= subTop) pSub += p; } else if (band === 2) pSn += p;
      L[g + 1] = Math.log(1 + Math.sqrt(p / (gEnd[g] - gStart[g] + 1)) * gamma);
    }
    L[0] = L[1]; L[G + 1] = L[G];
    let sLow = 0, sMid = 0, sSn = 0, cSn = 0, sLM = 0, sSub = 0;
    if (f >= LAG) {
      for (let g = 1; g <= G; g++) {
        let ref = P[g];
        if (P[g - 1] > ref) ref = P[g - 1];
        if (P[g + 1] > ref) ref = P[g + 1];
        const d = L[g] - ref;
        if (d > 0) {
          const band = gBand[g - 1];
          if (band === 0) { sLow += d; if (gEnd[g - 1] <= subTop) sSub += d; }
          else if (band === 1) { sMid += d; if (gEnd[g - 1] <= lmTop) sLM += d; }
          else if (band === 2) { sSn += d; if (d > 0.25) cSn++; }
        }
      }
    }
    // mean rise per group, in dB
    onLow[f] = (sLow / nG[0]) * 2 * DB;
    onMid[f] = (sMid / nG[1]) * 2 * DB;
    onLowMid[f] = (sLM / nLM) * 2 * DB;
    onSub[f] = (sSub / nSub) * 2 * DB;
    eSub[f] = DB * Math.log(pSub * g2 + 1e-12);
    // Snares and claps are noise: they rise in most of the band at once. Tonal
    // parts (cowbells, vocals, leads) rise in a few harmonics, so weight by the
    // share of rising groups.
    onSnareRaw[f] = (sSn / nG[2]) * 2 * DB;
    onSnare[f] = onSnareRaw[f] * Math.min(1, (2 * cSn) / nG[2]);
    eLow[f] = DB * Math.log(pLow * g2 + 1e-12);
    eSnare[f] = DB * Math.log(pSn * g2 + 1e-12);
    eAll[f] = DB * Math.log(pAll * g2 + 1e-12);
  }
  const onBroad = new Float32Array(frames);
  for (let f = 0; f < frames; f++) onBroad[f] = (onLow[f] + onMid[f] + onSnareRaw[f]) / 3;
  const frameT = (f) => (f * hop + N / 4) / fs;
  const low = lowTransient(x, fs, gain, hop, frames, frameT);
  // Kick: what lands in the sub (30 to 100 Hz), told apart from what only
  // looks like it there (measured on mixes with known kicks, December 2026):
  //  - a bass note rises across its harmonics (150 to 600 Hz) as much as in
  //    the sub, a kick or an 808 mostly in the sub (share 0.52 to 0.83 against
  //    0.22 to 0.31): `rw`;
  //  - a snare's body leaks into the low band and, with nothing else down
  //    there, rises as much as a kick, but stays 12 to 16 dB under the mix,
  //    where kicks reach it: `lw`;
  //  - a steady bass line hides a kick from the time domain envelope (4 dB of
  //    rise), not from the spectral rise in the sub (3.5 against 1 dB);
  //  - a kick falls in pitch, a bass note holds it: `dw`.
  // The time comes from the time domain rise when there is one (sharper).
  // The mix a hit is judged against is the one playing around it (the 95th
  // percentile within about 3 s), not the song's loudest part: in a quieter
  // passage (a filtered build, a breakdown) the kicks of Dancing Nihilist
  // (Slowed) rose 12 to 22 dB yet sat 15 to 20 dB under the loudest mix, and
  // were all taken for a snare's leak (December 2026). At most 15 dB lower, so
  // a soft thump in near silence stays out. Kicks only: a bass note still has
  // to be loud against the whole song to count.
  const gRef = percentile(eAll, 0.95);
  const refAt = localRef(eAll, Math.round(rate3(fs, hop)), gRef);
  const smooth = (a, b, v) => { const u = Math.max(0, Math.min(1, (v - a) / (b - a))); return u * u * (3 - 2 * u); };
  const onKick = new Float32Array(frames);
  const knockF = new Float32Array(frames);
  const onBass = new Float32Array(frames);
  const kickTime = new Float32Array(frames);
  const nearW = Math.round(0.35 * fs / hop);
  const overF = new Float32Array(frames);
  // Where a kick's pitch glide starts: the strongest pitch under 250 Hz tops
  // out at 65 to 140 Hz and falls step by step by 25 Hz or more within 60 ms
  // (82, 66, 53, 48, 46 Hz), not under 35. The fall in Hz, at the top frame.
  const glideAt = new Float32Array(frames);
  for (let f = 1; f + 6 < frames; f++) {
    const p = pitchLow[f];
    // (the frame before may be higher: a harmonic the kick drowns out, the
    // pitch dropping by more than a quarter, 209 then 82 Hz or 206 then 132;
    // not the same glide going on from a higher start, 149 then 129, which
    // is a pitched kick's tail)
    if (p < 65 || p > 140 || p < pitchLow[f + 1] || (pitchLow[f - 1] >= p && p >= 0.75 * pitchLow[f - 1])) continue;
    let bot = p, steps = 0;
    for (let j = f + 1; j <= f + 5; j++) { if (pitchLow[j] > bot + 3) break; if (pitchLow[j] < bot - 1) steps++; bot = Math.min(bot, pitchLow[j]); }
    // It falls from the first frame on (a note that ends holds its pitch,
    // then drops to nothing: 79, 78, 77, 75, 44, 25) and ends on a tone.
    const prompt = pitchLow[f + 1] <= p - 3 && pitchLow[f + 2] <= pitchLow[f + 1] - 3;
    if (steps >= 2 && prompt && bot >= 35 && p - bot >= 25) glideAt[f] = p - bot;
  }
  const peakAt = (g) => { let e = -1e9; for (let j = g; j < Math.min(frames, g + 5); j++) if (eSub[j] > e) e = eSub[j]; return e; };
  for (let f = 0; f < frames; f++) {
    let es = -1e9, el = -1e9, lm = 0, sn = 0;
    for (let j = f; j < Math.min(frames, f + 5); j++) { if (eSub[j] > es) es = eSub[j]; if (eLow[j] > el) el = eLow[j]; }
    for (let j = Math.max(0, f - 1); j <= Math.min(frames - 1, f + 1); j++) { if (onLowMid[j] > lm) lm = onLowMid[j]; if (onSnare[j] > sn) sn = onSnare[j]; }
    const ref = refAt[f];
    const lw = smooth(-10, -3, es - ref);
    const rw = smooth(0.4, 0.6, onSub[f] / (onSub[f] + lm + 1));
    // A kick falls in pitch over its first 30 ms (kicks 58 to 130 Hz, bass
    // notes under 46): a soft weight, as some 808s barely fall.
    let hi = 0, lo = 1e9;
    for (let j = Math.max(0, f - 1); j <= Math.min(frames - 1, f + 1); j++) if (cLow[j] > hi) hi = cLow[j];
    for (let j = f + 2; j <= Math.min(frames - 1, f + 5); j++) if (cLow[j] < lo) lo = cLow[j];
    const dw = 0.5 + 0.5 * smooth(25, 55, hi - lo);
    // A thin kick (high-passed in a build, or under a loud mix) stays well
    // under the mix, like a snare's leak, but it still rises mostly below
    // 100 Hz and falls in pitch: those keep 60 % of their weight.
    const thin = 0.6 * smooth(-20, -15, es - ref) * smooth(0.55, 0.75, onSub[f] / (onSub[f] + lm + 1)) * smooth(25, 45, hi - lo) * (1 - smooth(6, 15, sn));
    // A pitched kick over a held low end (Brazilian funk, 808 kicks): the sub
    // and the time domain barely rise at its start, since the last kick's
    // tail fills the band at the same level, but the low end's pitch resets.
    // Its strongest pitch under 250 Hz jumps up (the new kick starts at 120
    // to 210 Hz) and glides back down frame by frame (208, 177, 149, 129, 114
    // Hz); a snare's tone or a new bass note only switches, and a bass line
    // wobbles by a bin (December 2026).
    // Taken at the frame where the pitch tops out, so a kick is one peak.
    const top = f > 1 && f + 1 < frames && pitchLow[f] >= pitchLow[f + 1] && pitchLow[f] > pitchLow[f - 1];
    const pkPre = f > 1 ? Math.min(pitchLow[f - 1], pitchLow[f - 2]) : 1e9, jp = f;
    let run = 0, jj = jp;
    while (jj + 1 < frames && run < 8 && pitchLow[jj + 1] < pitchLow[jj] - 2 && pitchLow[jj + 1] > pitchLow[jj] - 50) { jj++; run++; }
    const knock = top ? KNOCK * smooth(35, 60, pitchLow[jp] - pkPre) * smooth(30, 50, pitchLow[jp] - pitchLow[jj]) * smooth(1.5, 3.5, run) * lw : 0;
    // A held bass note between the kicks (phonk's 808 line under a short
    // kick): it starts from the silence the last kick's tail left, so the sub
    // rises more than at the kick itself, which lands over the held note. But
    // the note holds its level (within 1 to 4 dB 120 ms on) and stays 6 to 9
    // dB under the kicks around it, where a kick falls 22 to 26 dB (LANÇA NA
    // MÃO, December 2026). Held and under a louder sub within 0.35 s: a note.
    let jp2 = f;
    for (let j = f; j < Math.min(frames, f + 5); j++) if (eSub[j] > eSub[jp2]) jp2 = j;
    let after = -1e9;
    for (let j = jp2 + 9; j <= Math.min(frames - 1, jp2 + 11); j++) if (eSub[j] > after) after = eSub[j];
    let near = -1e9;
    for (let j = Math.max(0, f - nearW); j <= Math.min(frames - 1, f + nearW); j++) if (eSub[j] > near) near = eSub[j];
    let note = after > -1e9 ? smooth(3, 7, near - es) * (1 - smooth(4, 10, es - after)) : 0;
    // The same in a denser funk line (BOLADO, December 2026): the 808 notes
    // between the kicks hold one pitch (45 to 50 Hz, within a few Hz over 60
    // ms) and sit only 3 dB under the kicks, which glide down from 80 Hz. A
    // flat start with a gliding kick at least as loud within 0.35 s: a note.
    let pmin = 1e9, pmax = 0;
    for (let j = f; j < Math.min(frames, f + 5); j++) { if (pitchLow[j] < pmin) pmin = pitchLow[j]; if (pitchLow[j] > pmax) pmax = pitchLow[j]; }
    if (pmax - pmin <= 8 && !glideAt[f] && !(f > 0 && glideAt[f - 1]) && !(f + 1 < frames && glideAt[f + 1])) {
      for (let g = Math.max(0, f - nearW); g <= Math.min(frames - 1, f + nearW); g++) {
        if (glideAt[g] && Math.abs(g - f) > 2 && peakAt(g) >= es - 1.5) { note = Math.max(note, 1); break; }
      }
    }
    // The kick that lands on such a note barely rises per band (the note
    // fills some of them), but the sub as a whole jumps 6 to 10 dB within a
    // frame or two to the loudest level around, its pitch falls (67 to 46 Hz,
    // 74 to 41) and it dies away (5 to 40 dB 120 ms on; LANÇA NA MÃO,
    // Limousine). It counts by that jump, at the frame of the steepest step
    // (`overF`, added after the knocks).
    let over = 0;
    if (f > 3 && after > -1e9 && f + 5 < frames) {
      const step = (j) => eSub[j] - eSub[j - 1];
      let steep = true;
      for (let j = Math.max(1, f - 2); j <= Math.min(frames - 1, f + 2); j++) if (j !== f && step(j) > step(f)) { steep = false; break; }
      if (steep) {
        const pre = Math.min(eSub[f - 3], eSub[f - 2], eSub[f - 1]);
        const p0 = Math.max(pitchLow[f], pitchLow[f + 1]), p1 = Math.min(pitchLow[f + 3], pitchLow[f + 4], pitchLow[f + 5]);
        // the note it lands on: held (within 2 to 4 dB over the 70 ms
        // before) and at most 11 to 14 dB under the kick
        let hmin = 1e9, hmax = -1e9;
        for (let j = Math.max(0, f - 6); j <= f - 1; j++) { if (eSub[j] < hmin) hmin = eSub[j]; if (eSub[j] > hmax) hmax = eSub[j]; }
        const held = (1 - smooth(2, 4, hmax - hmin)) * smooth(-14, -11, hmin - es);
        over = (es - pre) * held * smooth(4, 6, es - pre) * smooth(-3, -1, es - near) * smooth(3, 5, es - after) * smooth(12, 20, p0 - p1) * (p0 < 140 ? 1 : 0) * lw;
      }
    }
    // A gliding kick among them that barely rises (3 dB over the notes)
    // counts by its glide: about 10 for a 35 Hz fall, the loudest around.
    if (glideAt[f]) over = Math.max(over, 0.3 * Math.min(45, glideAt[f]) * smooth(-3, -1, es - near) * lw);
    onKick[f] = onSub[f] * Math.max(lw, thin) * rw * dw * (1 - 0.85 * note);
    overF[f] = over;
    knockF[f] = knock;
    // Bass: any note or hit starting in the low band, loud enough to be the
    // song's bass rather than a snare's leak (which comes with a snare's noise).
    onBass[f] = low.onset[f] * smooth(-6, -2, el - gRef) * (1 - smooth(6, 15, sn));
    // The spectral rise lags the time domain one by a frame or two: take the
    // sharpest time domain rise around it for the time.
    let jt = -1, bt = 2;
    for (let j = Math.max(0, f - 2); j <= Math.min(frames - 1, f + 1); j++) if (low.onset[j] >= bt) { bt = low.onset[j]; jt = j; }
    kickTime[f] = jt >= 0 ? low.time[jt] : frameT(f) + TIME_BIAS;
  }
  addKnocks(onKick, knockF, fs / hop);
  // After the knocks: a kick over a held note is not the pitched kick they look for.
  for (let f = 0; f < frames; f++) if (overF[f] > onKick[f]) onKick[f] = overF[f];
  // A kick's glide: its strongest pitch under 250 Hz starts between 70 and
  // 170 Hz and falls, step by step, by at least 35 Hz to under 70 Hz within
  // about 60 ms (kicks 100 to 50 Hz). A bass line switching notes or
  // harmonics jumps instead.
  const glide = new Uint8Array(frames);
  for (let f = 1; f + 6 < frames; f++) {
    let jt = f - 1;
    for (let j = f; j <= f + 1; j++) if (pitchLow[j] > pitchLow[jt]) jt = j;
    const top = pitchLow[jt];
    if (top < 70 || top > 170) continue;
    let bot = top, steps = 0;
    for (let j = jt + 1; j <= jt + 5 && j < frames; j++) {
      if (pitchLow[j] > bot + 3) break;
      if (pitchLow[j] < bot - 2) steps++;
      bot = Math.min(bot, pitchLow[j]);
    }
    glide[f] = top - bot >= 35 && bot < 70 && steps >= 2 ? 1 : 0;
  }
  return {
    hop, fs, frames, rate: fs / hop, frameT, lowTime: low.time, kickTime, glide,
    onset: { kick: onKick, low: low.onset, bass: onBass, snare: onSnare, broad: onBroad },
    feat: { cLow, pLow: pitchLow, stLow: onLow, sub: onSub, knock: knockF, lowMid: onLowMid, mid: onMid, snare: onSnare, eSub, eLow, eAll },
    energy: { kick: eSub, low: eLow, bass: eLow, snare: eSnare, broad: eAll },
  };
}

// Pitched kicks (`knock` above) count where the sub's rise missed them, and
// only in a song whose kicks are mostly of that kind: the knocks the sub's
// rise missed (nothing over a quarter of a clear kick within 0.2 s) outnumber
// the kicks it found (peaks over a quarter of a clear kick). In other songs the
// same glide is a bass note's slide between the kicks (Limousine) or is
// already a kick found (most phonk). They count at 0.6 of a clear kick (the
// 98th percentile, at least KNOCK), less when the jump or the glide is unsure.
function addKnocks(onKick, knock, rate) {
  const n = onKick.length, k = [];
  for (let f = 0; f < n; f++) if (onKick[f] > 0.5) k.push(onKick[f]);
  if (!k.length) return;
  const clear = percentile(k, 0.98);
  const w = Math.round(0.15 * rate), kw = Math.round(0.2 * rate);
  let strong = 0;
  for (let f = 0; f < n; f++) {
    if (onKick[f] < 0.25 * clear) continue;
    let top = true;
    for (let j = Math.max(0, f - w); j <= Math.min(n - 1, f + w); j++) if (onKick[j] > onKick[f]) { top = false; break; }
    if (top) strong++;
  }
  const missed = [];
  for (let f = 0; f < n; f++) {
    if (knock[f] < 0.3 * KNOCK) continue;
    let near = 0;
    for (let j = Math.max(0, f - kw); j <= Math.min(n - 1, f + kw); j++) if (onKick[j] > near) near = onKick[j];
    if (near < 0.25 * clear) missed.push(f);
  }
  if (missed.length < 8 || missed.length < 1.05 * strong) return;
  const at = Math.max(0.6 * clear, KNOCK);
  for (const f of missed) onKick[f] = Math.max(onKick[f], at * (knock[f] / KNOCK));
}

// Low band onsets in the time domain. A kick or 808 attack rises by 10 to 30 dB
// within a few ms; a sidechained bass coming back or a long 808 sustain rises
// slowly. The STFT window smears both alike, so the low band uses a 20 ms energy
// envelope at about 3 ms steps and measures the rise over 12 ms.
const rate3 = (fs, hop) => (3 * fs) / hop; // frames in 3 s
// Per frame: the 95th percentile of the mix energy within about +-r frames
// (from 1 s blocks), kept between gRef - 15 dB and gRef.
function localRef(e, r, gRef) {
  const n = e.length, B = Math.max(1, Math.round(r / 3)), nb = Math.ceil(n / B);
  const bp = new Float32Array(nb);
  for (let b = 0; b < nb; b++) bp[b] = percentile(e.subarray(b * B, Math.min(n, (b + 1) * B)), 0.95);
  const out = new Float32Array(n), k = Math.ceil(r / B);
  for (let f = 0; f < n; f++) {
    const b0 = Math.floor(f / B);
    let m = -1e9;
    for (let b = Math.max(0, b0 - k); b <= Math.min(nb - 1, b0 + k); b++) if (bp[b] > m) m = bp[b];
    out[f] = Math.max(gRef - 15, Math.min(gRef, m));
  }
  return out;
}

function biquad(type, f0, fs, q) {
  const w = (2 * Math.PI * f0) / fs, c = Math.cos(w), al = Math.sin(w) / (2 * q);
  let b0, b1, b2;
  if (type === 'lp') { b0 = (1 - c) / 2; b1 = 1 - c; b2 = b0; }
  else { b0 = (1 + c) / 2; b1 = -(1 + c); b2 = b0; }
  const a0 = 1 + al;
  return [b0 / a0, b1 / a0, b2 / a0, (-2 * c) / a0, (1 - al) / a0];
}

function lowTransient(x, fs, gain, hop, frames, frameT) {
  // Runs at a quarter of the rate: a 4-sample box average is enough of an
  // anti-alias filter in front of the 125 Hz low-pass.
  const D = 4, fd = fs / D;
  const fl = [biquad('lp', 125, fd, 0.707), biquad('lp', 125, fd, 0.707), biquad('hp', 35, fd, 0.707)];
  const st = new Float64Array(fl.length * 4); // x1 x2 y1 y2 per stage
  const hs = Math.max(1, Math.round(hop / 4)); // block length in input samples
  const hsd = Math.max(1, Math.round(hs / D)); // block length after decimation
  const blocks = Math.floor(x.length / (hsd * D));
  const be = new Float32Array(blocks);
  let bi = 0, acc = 0, cnt = 0;
  for (let i = 0; i + D <= blocks * hsd * D; i += D) {
    let v = 0.25 * (x[i] + x[i + 1] + x[i + 2] + x[i + 3]);
    for (let k = 0; k < 3; k++) {
      const c = fl[k], o = k * 4;
      const y = c[0] * v + c[1] * st[o] + c[2] * st[o + 1] - c[3] * st[o + 2] - c[4] * st[o + 3];
      st[o + 1] = st[o]; st[o] = v; st[o + 3] = st[o + 2]; st[o + 2] = y;
      v = y;
    }
    acc += v * v;
    if (++cnt === hsd) { be[bi++] = acc; acc = 0; cnt = 0; }
  }
  const blockT = (hsd * D) / fs;
  const wb = Math.max(1, Math.round(0.02 / blockT));
  const E = new Float32Array(blocks);
  let run = 0;
  const g2 = gain * gain;
  for (let m = 0; m < blocks; m++) {
    run += be[m];
    if (m >= wb) run -= be[m - wb];
    E[m] = (10 / Math.LN10) * Math.log((Math.max(0, run) / (wb * hsd)) * g2 + 1e-7);
  }
  const lag = Math.max(1, Math.round(0.012 / blockT));
  const onset = new Float32Array(frames);
  const time = new Float32Array(frames);
  // onset time of block m: the energy window ends at (m+1) blocks; the steepest
  // rise sits a few ms after the attack
  const tOf = (m) => (m + 1) * blockT - LOW_BIAS;
  let m = lag;
  for (let f = 0; f < frames; f++) {
    const tEnd = frameT(f) + hop / fs / 2;
    let best = 0, bt = frameT(f);
    while (m < blocks && tOf(m) < tEnd) {
      const d = E[m] - E[m - lag];
      if (d > best) { best = d; bt = tOf(m); }
      m++;
    }
    onset[f] = best;
    time[f] = bt;
  }
  return { onset, time };
}

// ---------------------------------------------------------------- helpers

function percentile(arr, q) {
  if (!arr.length) return 0;
  const a = Float32Array.from(arr).sort();
  const i = Math.min(a.length - 1, Math.max(0, Math.round(q * (a.length - 1))));
  return a[i];
}

function movingStats(o, w) {
  // mean and std over [n-w, n+w], via prefix sums
  const n = o.length;
  const c1 = new Float64Array(n + 1), c2 = new Float64Array(n + 1);
  for (let i = 0; i < n; i++) { c1[i + 1] = c1[i] + o[i]; c2[i + 1] = c2[i] + o[i] * o[i]; }
  const mean = new Float32Array(n), std = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const a = Math.max(0, i - w), b = Math.min(n, i + w + 1), m = b - a;
    const mu = (c1[b] - c1[a]) / m;
    mean[i] = mu;
    std[i] = Math.sqrt(Math.max(0, (c2[b] - c2[a]) / m - mu * mu));
  }
  return { mean, std };
}

// Tempo from the autocorrelation of an onset envelope, with a prior around 120 bpm.
function tempo(o, rate) {
  const n = o.length;
  if (n < rate * 4) return { bpm: null, strength: 0, groove: 0, period: 0 };
  let mu = 0;
  for (let i = 0; i < n; i++) mu += o[i];
  mu /= n;
  const d = new Float32Array(n);
  for (let i = 0; i < n; i++) d[i] = o[i] - mu;
  const minLag = Math.floor((rate * 60) / 200), maxLag = Math.ceil((rate * 60) / 50);
  const ac = new Float32Array(maxLag * 2 + 2);
  let a0 = 0;
  for (let i = 0; i < n; i++) a0 += d[i] * d[i];
  if (a0 <= 0) return { bpm: null, strength: 0, groove: 0, period: 0 };
  // Stride keeps this cheap on long songs; the envelope is smooth enough.
  const stride = n > 30000 ? 2 : 1;
  for (let lag = 1; lag < ac.length; lag++) {
    let s = 0;
    for (let i = 0; i + lag < n; i += stride) s += d[i] * d[i + lag];
    ac[lag] = (s * stride) / a0;
  }
  let best = -1, bestLag = 0;
  for (let lag = minLag; lag <= maxLag; lag++) {
    // harmonic sum: beat lag plus half weight at the bar subdivisions
    const v = ac[lag] + 0.5 * ac[Math.min(ac.length - 1, 2 * lag)];
    const bpm = (60 * rate) / lag;
    const prior = Math.exp(-0.5 * Math.pow(Math.log2(bpm / 120) / 0.9, 2));
    const score = v * prior;
    if (score > best) { best = score; bestLag = lag; }
  }
  if (bestLag <= 0 || best <= 0) return { bpm: null, strength: 0, groove: 0, period: 0 };
  // parabolic refinement
  const y0 = ac[bestLag - 1], y1 = ac[bestLag], y2 = ac[bestLag + 1];
  const den = y0 - 2 * y1 + y2;
  const shift = den !== 0 ? Math.max(-0.5, Math.min(0.5, (0.5 * (y0 - y2)) / den)) : 0;
  const lag = bestLag + shift;
  // How strongly the onsets repeat one beat, two (kicks on 1 and 3: hip hop,
  // trap) or four beats (a bar) on. Half-time kicks barely repeat after one
  // beat: Akon's Lonely scored 0.004 there and 0.86 two beats on, so its kicks
  // were faded out and the cover breathed instead (December 2026).
  const at = (L) => { if (L < ac.length) return ac[L]; let s = 0; for (let i = 0; i + L < n; i += stride) s += d[i] * d[i + L]; return (s * stride) / a0; };
  const groove = Math.max(ac[bestLag], at(2 * bestLag), at(4 * bestLag));
  return { bpm: (60 * rate) / lag, strength: Math.max(0, ac[bestLag]), groove: Math.max(0, groove), period: lag / rate };
}

function blur(o, r) {
  const out = new Float32Array(o.length), w = [];
  let sw = 0;
  for (let k = -r; k <= r; k++) { const v = Math.exp(-0.5 * (k / (r / 2)) ** 2); w.push(v); sw += v; }
  for (let i = 0; i < o.length; i++) {
    let s = 0;
    for (let k = -r; k <= r; k++) s += (o[i + k] || 0) * w[k + r];
    out[i] = s / sw;
  }
  return out;
}

// ---------------------------------------------------------------- peaks

function pickPeaks(o, energy, rate, minGap, absFloor, glide) {
  const n = o.length;
  const { mean, std } = movingStats(o, Math.round(rate * 0.6));
  // Absolute floor (in dB of rise) keeps soft swells in ambient songs from counting at all.
  const floor = Math.max(absFloor, 0.12 * percentile(o, 0.995));
  const w = Math.max(1, Math.round(rate * 0.06));
  const cands = [];
  for (let i = 1; i < n - 1; i++) {
    const v = o[i];
    const th = mean[i] + 0.7 * std[i];
    if (v < th || v < floor) continue;
    let isMax = true;
    for (let j = Math.max(0, i - w); j <= Math.min(n - 1, i + w); j++) {
      if (o[j] > v || (o[j] === v && j < i)) { isMax = false; break; }
    }
    if (!isMax) continue;
    const y0 = o[i - 1], y2 = o[i + 1];
    const den = y0 - 2 * v + y2;
    const shift = den !== 0 ? Math.max(-0.5, Math.min(0.5, (0.5 * (y0 - y2)) / den)) : 0;
    cands.push({ i, f: i + shift, h: v - mean[i] });
  }
  // Loudness weight: hits in quiet passages count less.
  const e95 = percentile(energy, 0.95);
  for (const c of cands) {
    let e = -1e9;
    for (let j = c.i; j < Math.min(energy.length, c.i + Math.round(rate * 0.08)); j++) if (energy[j] > e) e = energy[j];
    const lw = Math.min(1, Math.max(0, (e - (e95 - 24)) / 24));
    c.lw = 0.15 + 0.85 * lw * lw;
    c.raw = c.h * c.lw;
  }
  // Greedy minimum spacing, strongest first. Two kicks that both fall in
  // pitch like a kick (`glide`) may sit as close as KICK_GAP: fast songs play
  // kicks an eighth apart (flatlining by crys, 173 bpm: pairs 0.17 s apart,
  // both from 100 to 50 Hz), and the tempo-wide spacing kept one of each
  // pair (December 2026). A held 808's new note does not glide and keeps the
  // full spacing.
  const gapF = minGap * rate, closeF = Math.min(minGap, KICK_GAP) * rate;
  const order = cands.slice().sort((a, b) => b.raw - a.raw);
  const taken = new Uint8Array(n);
  const keep = [];
  for (const c of order) {
    let ok = true;
    const gl = glide ? glide[c.i] : 0;
    const a = Math.max(0, Math.floor(c.f - gapF + 1)), b = Math.min(n - 1, Math.ceil(c.f + gapF - 1));
    for (let j = a; j <= b; j++) if (taken[j] && !(gl && taken[j] === 2 && Math.abs(j - c.f) >= closeF)) { ok = false; break; }
    if (!ok) continue;
    taken[c.i] = gl ? 2 : 1;
    keep.push(c);
  }
  keep.sort((a, b) => a.f - b.f);
  return keep;
}

// Strength = onset height, softly capped and normalised against the nearby
// hits (about 6 s each side) blended with the whole song, times the loudness
// weight and pattern support. The cap and the local reference stop a few
// rises out of silence (an 808 intro, a drop after a pause) from dwarfing the
// kicks of the full beat, while quiet passages stay small through loudness.
function normalise(peaks, rate) {
  if (!peaks.length) return peaks;
  const H = 2 * percentile(peaks.map((p) => p.h), 0.75) || 1;
  for (const p of peaks) p.hc = H * (1 - Math.exp(-p.h / H));
  const globalRef = percentile(peaks.map((p) => p.hc), 0.85) || 1;
  const span = 6 * rate;
  let a = 0, b = 0;
  const win = [];
  for (const p of peaks) {
    while (a < peaks.length && peaks[a].f < p.f - span) a++;
    while (b < peaks.length && peaks[b].f <= p.f + span) b++;
    let ref = globalRef;
    if (b - a >= 6) {
      win.length = 0;
      for (let j = a; j < b; j++) win.push(peaks[j].hc);
      ref = Math.max(0.6 * globalRef, Math.min(globalRef * 1.5, percentile(win, 0.85)));
    }
    p.s = Math.min(1, p.hc / ref) * p.lw * (p.sup ?? 1);
  }
  const top = percentile(peaks.map((p) => p.s), 0.95);
  if (top > 0 && top < 0.85) for (const p of peaks) p.s = Math.min(1, (p.s * 0.85) / top);
  return peaks;
}

// ---------------------------------------------------------------- scoring

// Groove hits repeat: a kick or snare usually has a partner 1, 2 or 4 beats
// away (4 covers syncopated trap and funk patterns that repeat per bar).
// Isolated onsets (vocal plosives, fills, one-off FX) keep less strength.
function patternSupport(peaks, rate, period) {
  if (!(period > 0) || peaks.length < 4) return;
  const P = period * rate, tol = 0.03 * rate;
  const fsArr = peaks.map((p) => p.f);
  const near = (f) => {
    let lo = 0, hi = fsArr.length - 1;
    while (hi - lo > 1) { const m = (lo + hi) >> 1; if (fsArr[m] < f) lo = m; else hi = m; }
    let best = -1;
    for (const j of [lo, hi]) if (Math.abs(fsArr[j] - f) <= tol && (best < 0 || peaks[j].raw > peaks[best].raw)) best = j;
    return best < 0 ? 0 : peaks[best].raw;
  };
  const sup = peaks.map((p) => {
    let m = 0;
    for (const k of [1, 2, 4]) m = Math.max(m, Math.min(near(p.f - k * P), near(p.f + k * P)) * 0.5 + Math.max(near(p.f - k * P), near(p.f + k * P)) * 0.5);
    return Math.min(1, m / Math.max(1e-9, p.raw));
  });
  peaks.forEach((p, i) => { p.sup = 0.55 + 0.45 * sup[i]; });
}

function bandScore(name, o, energy, rate, duration, minGap, glide) {
  // Kick and bass onsets are sparse spikes: a frame of jitter between two kicks
  // would hide their period, so the tempo is read from them blurred (about 35 ms).
  const tp = tempo(name === 'kick' || name === 'bass' ? blur(o, Math.max(1, Math.round(rate * 0.035))) : o, rate);
  let peaks = pickPeaks(o, energy, rate, minGap, ABS_FLOOR[name], name === 'kick' ? glide : null);
  patternSupport(peaks, rate, tp.period);
  peaks = normalise(peaks, rate).filter((p) => p.s >= DROP_BELOW);
  const strong = peaks.filter((p) => p.s >= 0.35);
  const rateHz = strong.length / Math.max(1, duration);
  // contrast: how far hits stand above the band's background, in dB of mean rise
  const med = percentile(o, 0.5);
  const hitH = percentile(strong.map((p) => p.h + 0), 0.5);
  const contrast = hitH / (hitH + med + 1);
  // density: 1 to 4 strong hits per second is ideal
  const lr = Math.log2(Math.max(0.01, rateHz) / 2);
  const density = Math.exp(-0.5 * Math.pow(lr / 1.1, 2));
  const regular = onGrid(strong, rate, tp.period);
  const prior = { kick: 1.05, low: 1.0, snare: 0.8, broad: 0.7, bass: 0.6 }[name];
  const score = prior * (0.25 + tp.strength) * (0.3 + regular) * contrast * density;
  return { name, peaks, tempo: tp, score, rateHz, contrast, density, regular, periodicity: tp.strength, groove: tp.groove };
}

// regularity: how many strong hits sit near the tempo grid (or its half).
// Two kicks closer than half a beat (see KICK_GAP) sit on its quarter.
function onGrid(strong, rate, period) {
  if (!(period > 0) || strong.length <= 4) return 0;
  let near = 0;
  for (let k = 1; k < strong.length; k++) {
    const dt = (strong[k].f - strong[k - 1].f) / rate;
    const half = period / 2;
    const r = dt / half;
    const err = Math.abs(r - Math.round(r)) * half;
    if ((Math.round(r) >= 1 && err < 0.035) || (r < 0.75 && Math.abs(dt - half / 2) < 0.035)) near++;
  }
  return near / (strong.length - 1);
}

// The kick and bass bands read their own tempo from a few sparse hits and
// sometimes land on a wrong one (a syncopated 808 at 97 bpm in a 160 bpm
// song): judged against the groove's tempo too, they keep the better reading.
function againstGroove(r, best, A) {
  const P = best.tempo.period;
  if (r === best || !(P > 0)) return r;
  const strong = r.peaks.filter((p) => p.s >= 0.35);
  const o = blur(A.onset[r.name], Math.max(1, Math.round(A.rate * 0.035)));
  const n = o.length;
  let mu = 0;
  for (let i = 0; i < n; i++) mu += o[i];
  mu /= Math.max(1, n);
  let a0 = 0;
  for (let i = 0; i < n; i++) a0 += (o[i] - mu) ** 2;
  const at = (L) => { let s = 0; for (let i = 0; i + L < n; i += 2) s += (o[i] - mu) * (o[i + L] - mu); return a0 > 0 ? (2 * s) / a0 : 0; };
  const L = Math.round(P * A.rate);
  const groove = Math.max(0, at(L), at(2 * L), at(4 * L));
  const regular = onGrid(strong, A.rate, P);
  return groove * regular > r.groove * r.regular ? { ...r, groove, regular } : r;
}

function sustainLabel(peaks, energy, rate) {
  // 808s keep ringing: low band energy 250 ms after the hit is still close to the peak.
  const drops = [];
  for (const p of peaks) {
    if (p.s < 0.4) continue;
    let e0 = -1e9;
    for (let j = p.i; j < Math.min(energy.length, p.i + Math.round(rate * 0.06)); j++) e0 = Math.max(e0, energy[j]);
    const j1 = Math.min(energy.length - 1, p.i + Math.round(rate * 0.25));
    drops.push(e0 - energy[j1]);
  }
  if (drops.length < 4) return 'kick';
  return percentile(drops, 0.5) < 7 ? 'bass' : 'kick';
}

// ---------------------------------------------------------------- public API

function run(pcm, sampleRate) {
  const { x, fs } = downsample(pcm, sampleRate);
  const A = analyse(x, fs);
  const duration = x.length / fs;
  // First pass tempo on the broad envelope sets the minimum spacing, so fast
  // songs (drum and bass, hardcore) keep only the main hits.
  const tb = tempo(A.onset.broad, A.rate);
  let minGap = MIN_GAP;
  if (tb.period > 0) minGap = Math.max(MIN_GAP, Math.min(0.26, 0.42 * tb.period));
  const results = A.frames < A.rate * 2 ? [] :
    ['kick', 'low', 'snare', 'broad', 'bass'].map((b) => bandScore(b, A.onset[b], A.energy[b], A.rate, duration, minGap, A.glide));
  let ss = 0;
  for (let i = 0; i < x.length; i++) ss += x[i] * x[i];
  const loud = 10 * Math.log10(ss / Math.max(1, x.length) + 1e-12);
  return { A, fs, duration, tb, minGap, results, loud };
}

// The autocorrelation often lands on half or double tempo. If the strong hits
// mostly sit half a period apart, the faster tempo is the one people tap.
function refineBpm(bpm, peaks, rate) {
  if (!bpm) return null;
  const strong = peaks.filter((p) => p.s >= 0.5);
  if (strong.length > 8) {
    const P = 60 / bpm;
    let half = 0, full = 0;
    for (let k = 1; k < strong.length; k++) {
      const d = (strong[k].f - strong[k - 1].f) / rate;
      if (Math.abs(d - P / 2) < 0.12 * P / 2) half++;
      else if (Math.abs(d - P) < 0.12 * P) full++;
    }
    if (half > 1.5 * full && bpm * 2 <= 200) bpm *= 2;
  }
  return Math.round(bpm * 10) / 10;
}

/** pcm: Float32Array mono, sampleRate: number.
 *  Returns { hits: [{ t, s }], band, bpm, confidence, kicks, bass }: the hits
 *  of the band the groove rides on; `kicks` ({ hits, confidence }), the kick
 *  and 808 hits alone; `bass` (the same), the notes and hits of the bass, for
 *  songs without a clear kick. The full view bounces to the kicks, else to the
 *  bass, and never to snares, claps or vocals.
 *  opts.band ('kick' | 'low' | 'bass' | 'snare' | 'broad') forces a band, for testing. */
export function findImpacts(pcm, sampleRate, opts = {}) {
  const none = { hits: [], confidence: 0 };
  const empty = { v: VERSION, hits: [], band: 'broad', bpm: null, confidence: 0, kicks: none, bass: none, tempo: { bpm: null, conf: 0 }, character: null };
  if (!pcm || !pcm.length || !(sampleRate > 0)) return empty;
  const { A, tb, results, loud } = run(pcm, sampleRate);
  if (!results.length) return empty;
  const groove = results.filter((r) => r.name !== 'bass');
  let best = groove.slice().sort((a, b) => b.score - a.score)[0];
  if (opts.band) best = results.find((r) => r.name === opts.band) || best;
  const main = hitsOf(best, A);
  const pick = (name) => { const r = results.find((x) => x.name === name); const h = r === best ? main : hitsOf(againstGroove(r, best, A), A); return { hits: h.hits, confidence: h.confidence }; };
  const bpm = refineBpm(best.tempo.bpm || tb.bpm, best.peaks, A.rate);
  const kicks = steadyKicks(pick('kick'), A), bass = pick('bass');
  const tempo = tempoOf(bpm, best);
  return { v: VERSION, ...main, bpm, kicks, bass, tempo, character: characterOf(A, loud, kicks, tempo) };
}

// The tempo people tap, folded into 60 to 180 bpm, and how sure it is: the
// groove band's repetition (one, two or four beats on) times how many of its
// strong hits sit on the half beat grid.
// A steady kick (four on the floor, or every other beat) is the same drum on
// every beat, but under a loud sustained low end (a distorted bass, a slowed
// track) its rise below 100 Hz comes and goes: in Dancing Nihilist (Slowed)
// the sub rose 10 to 15 dB on some beats and 0 to 3 on the next, so only
// some kicks were found and the found ones ranged from a fifth to full
// strength (December 2026). When most kicks sit one interval apart, a gap of
// two to four intervals between two kicks is filled on that grid wherever the
// low band rises at all (at least 2 dB in 12 ms), and kicks on the grid are
// held to at least 0.7 of their neighbours' strength. A pattern that is not
// steady (boom bap, syncopated trap) is left as found.
function steadyKicks(kicks, A) {
  const h = kicks.hits;
  if (h.length < 8) return kicks;
  const strong = h.filter((x) => x.s >= 0.2);
  const iv = [];
  for (let k = 1; k < strong.length; k++) { const d = strong[k].t - strong[k - 1].t; if (d >= 0.25 && d <= 1.6) iv.push(d); }
  if (iv.length < 8) return kicks;
  // the most common interval, in 10 ms bins smoothed over 3
  const bins = new Map();
  for (const d of iv) { const b = Math.round(d * 100); for (const o of [-1, 0, 1]) bins.set(b + o, (bins.get(b + o) || 0) + (o ? 0.5 : 1)); }
  let I = 0, best = 0;
  for (const [b, c] of bins) if (c > best) { best = c; I = b / 100; }
  const on = (d, n) => Math.abs(d - n * I) <= Math.max(0.035, 0.06 * I);
  if (iv.filter((d) => on(d, 1)).length < 0.5 * iv.length) return kicks;
  const L = A.onset.low, rate = A.rate, w = Math.round(0.045 * rate);
  const out = h.map((x) => ({ ...x }));
  const add = [];
  for (let k = 1; k < strong.length; k++) {
    const a = strong[k - 1], b = strong[k], d = b.t - a.t;
    // a gap of two to four intervals: a kick on each missing grid point where the low band rises
    const n = Math.round(d / I);
    if (n < 2 || n > 4 || !on(d, n)) continue;
    for (let j = 1; j < n; j++) {
      const g = a.t + (j * d) / n;
      if (out.some((x) => Math.abs(x.t - g) < 0.06)) continue;
      const f0 = Math.round(g * rate);
      let bf = -1, bv = 0;
      for (let f = Math.max(0, f0 - w); f <= Math.min(L.length - 1, f0 + w); f++) if (L[f] > bv) { bv = L[f]; bf = f; }
      if (bf < 0 || bv < 2) continue;
      add.push({ t: A.lowTime[bf], s: 0, ev: Math.min(1, (bv - 2) / 4) });
    }
  }
  const all = out.concat(add).sort((x, y) => x.t - y.t);
  // Strength: a kick on the grid (a neighbour one interval away) is held to
  // at least 0.7 of the strong kicks around it (the 75th percentile within 4 s);
  // a filled one gets 0.6 to 0.8 of that, by how much the low band rose.
  const grid = all.map((x, i) => (i > 0 && on(x.t - all[i - 1].t, 1)) || (i < all.length - 1 && on(all[i + 1].t - x.t, 1)));
  const local = all.map((x) => percentile(all.filter((y) => Math.abs(y.t - x.t) <= 4 && y.ev == null).map((y) => y.s), 0.75));
  for (let i = 0; i < all.length; i++) {
    const x = all[i];
    if (x.ev != null) x.s = local[i] * (0.6 + 0.2 * x.ev);
    else if (grid[i]) x.s = Math.max(x.s, 0.7 * local[i]);
  }
  return { hits: all.map((x) => ({ t: Math.round(x.t * 1000) / 1000, s: Math.round(x.s * 1000) / 1000 })), confidence: kicks.confidence };
}

function tempoOf(bpm, best) {
  if (!bpm) return { bpm: null, conf: 0 };
  while (bpm > 180) bpm /= 2;
  while (bpm < 60) bpm *= 2;
  const conf = Math.max(0, Math.min(1, 1.4 * Math.sqrt(Math.max(0, best.groove)) * best.regular));
  return { bpm: Math.round(bpm * 10) / 10, conf: Math.round(conf * 1000) / 1000 };
}

// How hard the song hits, 0 (a ballad, brushed drums, a soft bass) to 1
// (funk, phonk, EDM): see characterOf below.
function characterOf(A, loud, kicks, tempo) {
  const r1 = (v) => Math.round(v * 10) / 10;
  const low = percentile(A.onset.low, 0.99);     // dB a low attack rises in 12 ms
  const sharp = percentile(A.onset.snare, 0.99); // dB the noisy top rises at once (snares, claps)
  const dark = percentile(A.feat.eAll, 0.5) - percentile(A.energy.snare, 0.5); // dB the top sits under the mix
  const c = { low: r1(low), sharp: r1(sharp), loud: r1(loud), dark: r1(dark), kick: kicks.confidence, bpm: tempo.bpm, tc: tempo.conf };
  return { punch: punchOf(c), ...c };
}

// How many strong hits a second where the band plays, not over the whole song:
// an intro, a breakdown or a bridge without drums does not make a steady beat a
// sparse one. Besomorph's Lost in Translation has a clear kick in 100 of its
// 219 s, one every 1.2 to 1.5 s; counted over the whole song its kicks came to
// 0.36 a second and were faded out, so the cover bounced to its wobble bass
// (December 2026). A gap longer than 4 s counts as 4 s, and at least 35 % of
// the song counts as playing, so a few hits in a corner of a song stay few.
function activeRate(r, A) {
  const strong = r.peaks.filter((p) => p.s >= 0.35).sort((a, b) => a.f - b.f);
  const duration = A.frames / A.rate;
  let span = 0;
  for (let k = 1; k < strong.length; k++) span += Math.min(4, (strong[k].f - strong[k - 1].f) / A.rate);
  return strong.length / Math.max(1, span, 0.35 * duration);
}

function hitsOf(best, A) {
  let band = best.name;
  if (band === 'low') band = sustainLabel(best.peaks, A.energy.low, A.rate);

  // Confidence: a groove is periodic, regular and stands out from the background.
  const conf = Math.max(0, Math.min(1,
    1.6 * Math.sqrt(Math.max(0, best.groove)) * (0.4 + 0.6 * best.regular) * best.contrast * Math.min(1, activeRate(best, A) / 0.8)));

  // Without a clear groove (ambient, choir, film score) the hits fade out:
  // below CONF_LO nothing is left, above CONF_HI everything stays. The view
  // breathes instead when hits are few or confidence is low.
  const u = Math.max(0, Math.min(1, (conf - CONF_LO) / (CONF_HI - CONF_LO)));
  const g = u * u * (3 - 2 * u);
  const peaks = best.peaks.map((p) => ({ ...p, s: p.s * g })).filter((p) => p.s >= DROP_BELOW);

  const timeOf = best.name === 'low' || best.name === 'bass' ? (p) => A.lowTime[p.i]
    : best.name === 'kick' ? (p) => A.kickTime[p.i]
    : (p) => A.frameT(p.f) + TIME_BIAS;
  const hits = peaks.map((p) => ({
    t: Math.round(timeOf(p) * 1000) / 1000,
    s: Math.round(p.s * 1000) / 1000,
  }));
  return { hits, band: hits.length ? band : 'broad', confidence: Math.round(conf * 1000) / 1000 };
}

/** Internals for review tooling (not needed by the app). */
export function _debugAnalyse(pcm, sampleRate) {
  return run(pcm, sampleRate);
}

// ---------------------------------------------------------------- character

// How hard the song hits, 0 (a ballad, brushed drums, a soft bass) to 1
// (funk, phonk, EDM). No one measure tells them apart on the 36 library songs
// it was tuned on (December 2026), a blend does: a clear kick groove, how
// sharply the low end attacks, how sharply the noisy top attacks (snares,
// claps), how loud and dense the master is, the tempo and how dark the sound
// is. Cigarettes After Sex, Mad World or a piano lands at 0 to 0.3; Akon's
// Lonely, funk, phonk, house and rock at 1. The ramp is steep on purpose: what
// is not clearly soft keeps the full bounce.
const sstep = (v, a, b) => { const u = Math.max(0, Math.min(1, (v - a) / (b - a))); return u * u * (3 - 2 * u); };
export function punchOf(c) {
  // The kick groove weighs least: a soft kit can be just as clear as a hard one.
  const raw = 0.1 * sstep(c.kick, 0.15, 0.7) + 0.25 * sstep(c.low, 7, 18) + 0.15 * sstep(c.sharp, 4.5, 12)
    + 0.2 * sstep(c.loud, -12, -4) + 0.15 * sstep(c.bpm || 0, 90, 140) + 0.15 * (1 - sstep(c.dark ?? 0, 12, 24));
  return Math.round(sstep(raw, 0.15, 0.45) * 1000) / 1000;
}

// ---------------------------------------------------------------- bounce
//
// What the cover does with a song's impacts. Two layers, blended by the
// song's own measures, never switched:
//  - hits: the kicks, as clear as the kick groove is (confidence 0.08 to 0.3
//    brings them in), each as strong as it is against the song's strong kicks;
//  - body: the bass notes between the kicks, rounder and smaller, more of
//    them the less clear the kick is.
// The song's punch sets the rest: a soft song moves less (a third of a hard
// one), soft hits shrink more than strong ones, the attack is longer and
// centred on the hit, the release lasts about a beat and eases out like a
// raised cosine, there is hardly any wind-up, and the spring that follows
// the curve is slower. A hard song keeps the snap. Weak hits are dropped.
// Nothing to follow (no kick, no bass): the cover stays still.

export function bounceOf(r) {
  if (!r) return null;
  const ch = r.character;
  const p = ch ? ch.punch : 1; // found before the character existed: the old motion
  const q = 1 - p;
  const kc = r.kicks?.confidence || 0, bc = r.bass?.confidence || 0;
  const gate = (c) => sstep(c, 0.08, 0.3) * (0.7 + 0.3 * Math.min(1, c / 0.5));
  const wK = sstep(kc, 0.08, 0.3);
  const gK = gate(kc) * (r.kicks?.hits?.length ? 1 : 0);
  const gB = gate(bc) * (1 - 0.8 * wK);
  const amp = 0.3 + 0.7 * p;
  const gamma = 0.75 + 0.85 * q; // a soft song's quiet hits shrink, a hard song's stay
  const norm = (hits) => {
    const top = hits.map((h) => h.s).sort((a, b) => a - b)[Math.floor(0.9 * (hits.length - 1))] || 1;
    return (h) => Math.min(1, h.s / top) ** gamma;
  };
  const list = [];
  const kh = gK > 0 ? r.kicks.hits : [];
  if (kh.length) { const n = norm(kh); for (const h of kh) list.push({ t: h.t, s: n(h) * gK, q }); }
  const bh = gB > 0 ? (r.bass?.hits || []) : [];
  if (bh.length) {
    const n = norm(bh), kt = kh.map((h) => h.t);
    let j = 0;
    for (const h of bh) {
      while (j < kt.length && kt[j] < h.t - 0.08) j++;
      if (j < kt.length && Math.abs(kt[j] - h.t) <= 0.08) continue; // the kick has it
      list.push({ t: h.t, s: n(h) * gB * (0.55 + 0.45 * (1 - wK)), q: Math.max(q, 0.75) });
    }
  }
  const beat = r.tempo?.bpm && r.tempo.conf >= 0.35 ? 60 / r.tempo.bpm : null;
  const hits = spaced(clearOf(list.filter((h) => h.s >= 0.1), 0.45 * p), beat, 1.5 + 2 * q).map((h) => ({ ...h, s: h.s * amp }));
  if (!hits.length) return null;
  return { idx: prepare(hits, { beat }), W: Math.round(60 - 34 * q), punch: p, kick: Math.round(gK * 100) / 100, body: Math.round(gB * 100) / 100, n: hits.length };
}

// In a hard song a hit under 0.45 of the strong hits around it (the 75th
// percentile within 2 s) is a ghost note or a guess, not a kick you feel: it
// is dropped, so the cover does not fake a bounce between the real ones (BTS,
// Like Animals). The share falls with the punch; a soft song's quiet hits are
// already small and round.
function clearOf(list, share) {
  if (!(share > 0)) return list;
  const t = list.map((h) => h.t), out = [];
  let a = 0, b = 0;
  for (let i = 0; i < list.length; i++) {
    while (t[a] < t[i] - 2) a++;
    while (b < list.length && t[b] <= t[i] + 2) b++;
    const near = [];
    for (let j = a; j < b; j++) near.push(list[j].s);
    if (list[i].s >= share * percentile(near, 0.75)) out.push(list[i]);
  }
  return out;
}

// A ghost note before the kick, a weak kick just after it or a bass note
// riding along made the cover stutter (BTS, Like Animals, December 2026): a hit
// within 0.6 of a beat of one at least 1.5 times as strong is dropped (in a
// soft song up to 3.5 times: its swells are slow and round, and a quieter bass
// note between them is part of the line, Moby), and within a quarter beat,
// at most 0.12 s (a flam), the weaker one always is: read at half tempo, a
// quarter beat is a fast song's eighth (flatlining, 0.17 s). Two comparable
// kicks half a beat apart (phonk's double kick) both stay; the second rides
// on the first (see prepare).
function spaced(list, beat, ratio = 1.5) {
  const B = beat || 0.45;
  const near = Math.max(0.15, 0.6 * B), flam = Math.max(0.08, Math.min(0.12, 0.25 * B));
  const order = list.slice().sort((a, b) => b.s - a.s);
  const kept = [];
  for (const h of order) {
    if (kept.some((k) => { const d = Math.abs(k.t - h.t); return d < flam || (d < near && k.s >= ratio * h.s); })) continue;
    kept.push(h);
  }
  return kept.sort((a, b) => a.t - b.t);
}

// ---------------------------------------------------------------- pulse
//
// Each hit adds a kernel: rest, a small wind-up dip (smoothstep), the attack
// to the peak, then the release back to rest. Its shape comes from the hit's
// roundness q: at 0 (a hard song's kick) a fast ease-out attack peaking 30 ms
// after the hit and a front-loaded release, as before; at 1 an attack centred
// on the hit and a raised cosine release lasting about a beat. Every piece
// starts and ends with zero slope, so each kernel is C1. Kernels are summed
// and passed through a soft limiter that is linear up to 0.82 and eases into
// 1, so the sum is C1 and bounded too. A ghost note rides on top of a strong
// hit's release instead of cutting it short, and a fast run of strong hits
// rides high with small ripples instead of stacking into a jitter. The
// wind-up shrinks when the previous hit is close, so it never eats into that
// hit's peak.

const WINDUP = 0.15;   // wind-up length (dip from rest), at most
const PRE = 0.025;     // hard: dip bottom sits this long before the hit
const RISE = 0.03;     // hard: peak sits this long after the hit (attack = PRE + RISE)
const RELEASE = 0.42;  // hard, tempo unknown: peak back to rest, at most
const RELEASE_MIN = 0.2; // release no shorter than this
const DIP = 0.24;      // wind-up depth relative to strength
const KNEE = 0.82;     // soft limiter knee

function smooth(u) { return u * u * (3 - 2 * u); }
function easeAttack(u) { const v = 1 - u; return 1 - v * v * v * (1 + 3 * u); }
function easeRelease(u) { const v = 1 - u; return 1 - v * v * v * v * (1 + 4 * u); }
function limit(x) {
  if (x <= KNEE) return x;
  const y = (x - KNEE) / (1 - KNEE);
  return KNEE + (1 - KNEE) * Math.tanh(y);
}
// a lone full-strength hit should peak at 1
const GAIN = (() => { let lo = 1, hi = 3; for (let i = 0; i < 40; i++) { const m = (lo + hi) / 2; if (limit(m) < 0.97) lo = m; else hi = m; } return lo; })();

function kernel(P, j, tau) {
  const pre = P.hp[j], rise = P.hq2[j], w = P.hw[j], r = P.hr[j], s = P.hs[j], q = P.hq[j];
  if (tau <= -pre - w || tau >= rise + r) return 0;
  const dip = P.hd[j] * s * Math.sqrt(w / WINDUP);
  if (tau < -pre) return -dip * smooth((tau + pre + w) / w);
  if (tau < rise) { const u = (tau + pre) / (pre + rise); return -dip + (s + dip) * (easeAttack(u) * (1 - q) + smooth(u) * q); }
  const u = (tau - rise) / r;
  return s * (1 - (easeRelease(u) * (1 - q) + smooth(u) * q));
}

const cache = new WeakMap();

/** Builds a sorted index for fast pulseAt lookups. hits: [{ t, s, q? }], q
 *  the roundness (0 a hard kick, 1 a soft swell). opts.beat: one beat in
 *  seconds when the tempo is known, so the release lasts a share of it.
 *  pulseAt calls it for you and caches it per hits array. */
export function prepare(hits, opts = {}) {
  if (hits && hits.ht) return hits;
  const src = (Array.isArray(hits) ? hits : []).filter((h) => h && Number.isFinite(h.t)).slice().sort((a, b) => a.t - b.t);
  // merge hits closer than 100 ms (keep the stronger one)
  const list = [];
  for (const h of src) {
    const s = Math.max(0, Math.min(1, +h.s || 0)), q = Math.max(0, Math.min(1, +h.q || 0));
    const last = list[list.length - 1];
    if (last && h.t - last.t < 0.1) { if (s > last.s) { last.t = h.t; last.s = s; last.q = q; } continue; }
    list.push({ t: h.t, s, q });
  }
  const T = opts.beat > 0 ? opts.beat : null;
  const n = list.length;
  const ht = new Float64Array(n), hs = new Float32Array(n), hw = new Float32Array(n), hr = new Float32Array(n);
  const hp = new Float32Array(n), hq2 = new Float32Array(n), hq = new Float32Array(n), hd = new Float32Array(n);
  let before = 0, after = 0;
  for (let i = 0; i < n; i++) {
    const q = list[i].q;
    ht[i] = list[i].t;
    hs[i] = list[i].s * GAIN;
    hq[i] = q;
    // attack: 55 ms, hard; up to a third of a beat (100 to 200 ms), soft, centred on the hit
    const att = PRE + RISE + q * (Math.max(0.1, Math.min(0.2, 0.3 * (T || 0.6))) - PRE - RISE);
    hp[i] = att * (PRE / (PRE + RISE) + q * (0.5 - PRE / (PRE + RISE)));
    hq2[i] = att - hp[i];
    const gap = i ? list[i].t - list[i - 1].t : Infinity;
    // No wind-up right after a hit: a dip between two hits half a beat to a
    // beat apart made the cover shake (-2 %, +8 %, -2 %, +8 %). Full from a beat.
    const B = T || 0.45;
    hd[i] = DIP * (1 - 0.7 * q) * smooth(Math.max(0, Math.min(1, (gap - 0.5 * B) / (0.5 * B))));
    hw[i] = Math.max(0.03, Math.min(WINDUP, 0.5 * (gap - hp[i] - hq2[i])));
  }
  // Release: about a beat's share (0.75 of it hard, 1.1 soft) when the tempo
  // is known, else the old length; it settles before the next comparably strong
  // hit winds up, so the motion reads as pop, settle, pull back, pop (not a
  // sawtooth) and never runs into the next beat. Weaker hits in between do not
  // shorten it; they ride on top. So does a strong hit less than 0.9 of a beat
  // on (a syncopated or rolling kick): the cover stays up through the run with
  // a ripple on each hit instead of dropping to rest between them.
  for (let i = 0; i < n; i++) {
    const q = hq[i];
    const most = RELEASE + q * (1 - RELEASE);
    const want = T ? Math.max(RELEASE_MIN, Math.min(most, (0.75 + 0.35 * q) * T)) : RELEASE + q * (0.8 - RELEASE);
    let j = i + 1;
    while (j < n && list[j].s < 0.6 * list[i].s && ht[j] - ht[i] < 1) j++;
    const ride = j < n && ht[j] - ht[i] < 0.9 * (T || 0.45);
    const room = j < n && !ride ? ht[j] - ht[i] - hp[j] - hw[j] - hq2[i] - 0.02 : want;
    hr[i] = Math.max(RELEASE_MIN, Math.min(want, room));
    before = Math.max(before, hp[i] + hw[i]);
    after = Math.max(after, hq2[i] + hr[i]);
  }
  return { ht, hs, hw, hr, hp, hq2, hq, hd, before, after, last: 0 };
}

/** Bounce at time t (seconds): about -0.25..0.97, negative is the wind-up,
 *  the top is the peak just after a strong hit. Accepts the hits array (the
 *  prepared index is cached per array, so treat it as immutable) or
 *  prepare(hits). Sequential calls are O(1); seeks cost one binary search. */
export function pulseAt(hits, t) {
  let p = hits && hits.ht ? hits : cache.get(hits);
  if (!p) { p = prepare(hits); if (hits && typeof hits === 'object') cache.set(hits, p); }
  const { ht } = p;
  const n = ht.length;
  if (!n || !Number.isFinite(t)) return 0;
  // first hit whose kernel may still be running: ht >= t - after
  const from = t - p.after;
  let i = p.last;
  if (i > 0 && ht[i - 1] >= from) i = 0; // moved backwards: search again
  if (i === 0 || i >= n || ht[i] < from - 2) {
    let lo = 0, hi = n;
    while (lo < hi) { const m = (lo + hi) >> 1; if (ht[m] < from) lo = m + 1; else hi = m; }
    i = lo;
  } else {
    while (i < n && ht[i] < from) i++;
  }
  p.last = i;
  let x = 0;
  for (let j = i; j < n && ht[j] < t + p.before; j++) x += kernel(p, j, t - ht[j]);
  return x >= 0 ? limit(x) : x;
}
