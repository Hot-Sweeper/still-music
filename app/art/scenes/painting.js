// painting: an oil painting made of brush strokes, filling the whole canvas. A motif is first laid
// out as a soft colour study (a landscape under a low sun, a calm sea, stacked colour fields, or a
// few broad gestures), then painted over in three passes of strokes, broad to fine. Each stroke
// follows the form it describes (along the hills, around the sun, across the fields), carries
// its own small shift of colour, and catches the light on the edge that faces the sun: impasto.
// No noise anywhere: all the texture is in the strokes.
import { clamp, mix, smooth, sig, fbm, perlin, TAU, mixLab, oklab, fromOklab, rgba, rng } from '../kit.js';

const G = 96; // the study grid: colour and stroke direction

/** The motif as a study: colour and stroke angle per grid cell, plus where detail lives. */
function study(S, motif, light) {
  const { pal, V, z, comp } = S;
  const R = rng(S.seed ^ 0x9a17);
  const col = new Float32Array(G * G * 3), ang = new Float32Array(G * G), det = new Float32Array(G * G);
  const L = (c) => oklab(c);
  const lab = (a, b, t) => [mix(a[0], b[0], t), mix(a[1], b[1], t), mix(a[2], b[2], t)];
  const sunX = comp.flip ? 0.7 : 0.3;
  const o = R() * 50;
  let at, sunDisc = null;
  if (motif === 'land' || motif === 'sea') {
    const hz = motif === 'sea' ? 0.5 + 0.12 * Math.tanh(z[3]) : 0.6 + 0.08 * Math.tanh(z[3]);
    const sunY = hz - 0.17 - 0.1 * sig(z[6]), sunR = 0.065 + 0.035 * sig(z[7]);
    // value structure: dark ground keeps a dusk (bright low sky, dark land), light ground a day
    const skyTop = L(light ? mixLab(pal.paper, pal.c[3], 0.45) : mixLab(pal.c[1], pal.c[0], 0.3));
    const skyLow = L(light ? mixLab(pal.paper, pal.acc, 0.3) : mixLab(pal.c[3], pal.acc, 0.45));
    const sun = L(light ? mixLab(pal.acc, pal.paper, 0.15) : mixLab(pal.c[4], pal.acc, 0.25));
    const hills = light
      ? [mixLab(pal.c[3], pal.paper, 0.25), mixLab(pal.c[2], pal.c[3], 0.4), pal.c[2], mixLab(pal.c[1], pal.acc2, 0.2)]
      : [mixLab(pal.c[2], pal.c[3], 0.45), mixLab(pal.c[2], pal.c[1], 0.2), mixLab(pal.c[1], pal.acc2, 0.2), mixLab(pal.c[1], pal.c[2], 0.15)];
    const hl = hills.map(L);
    sunDisc = { x: sunX, y: sunY, r: sunR, c: sun, sky: (x) => { let m = hz; for (let k = 0; k < nh; k++) m = Math.min(m, hy(k, x)); return m; } };
    const nh = motif === 'sea' ? 1 : 3 + (R() < 0.5 ? 1 : 0);
    const hy = (k, x) => {
      // hill k's ridge line: far ones low and soft, near ones taller and bolder
      const base = hz - 0.02 + (k / Math.max(1, nh)) * (motif === 'sea' ? 0 : 0.26);
      const amp = motif === 'sea' ? 0.025 : 0.05 + 0.05 * k + 0.08 * V.aggr;
      return base - amp * fbm(x * (1.6 + 0.6 * k) + o + k * 7.3, k * 3.1, 3) * 1.6 + amp * 0.5;
    };
    at = (x, y) => {
      // the sky first
      const t = clamp((y - 0.02) / (hz - 0.02));
      let c = lab(skyTop, skyLow, t * t);
      const ds = Math.hypot(x - sunX, (y - sunY) * 1.15);
      c = lab(c, sun, 0.55 * Math.exp(-((ds / 0.3) ** 2)) * (1 - 0.5 * t)); // the glow around the sun
      let a = ds < 0.42 ? Math.atan2(y - sunY, x - sunX) + Math.PI / 2 : 0.1 * perlin(x * 3 + o, y * 3); // strokes circle the sun
      let d = 0.3 * Math.exp(-((ds / 0.2) ** 2));
      if (ds < sunR) { c = sun; d = 0.2; }
      d += smooth(0.012, 0, Math.abs(ds - sunR)) * 0.8;
      if (motif === 'sea' && y > hz) {
        // the sea: the sky mirrored and darkened, a path of light under the sun
        const ty = clamp((y - hz) / (1 - hz));
        c = lab(lab(skyLow, hl[1], 0.45 + 0.3 * ty), hl[2], ty * 0.6);
        const path = Math.exp(-(((x - sunX) / (0.05 + 0.16 * ty)) ** 2)) * (0.5 + 0.5 * Math.sin((y - hz) * 120 / (0.3 + ty) + perlin(x * 8, y * 8) * 3));
        c = lab(c, sun, clamp(path * 0.85 * (1 - 0.6 * ty)));
        a = 0.04 * perlin(x * 4, y * 9 + o);
        d = 0.25 + 0.6 * path;
      }
      for (let k = 0; k < nh; k++) {
        const ry = hy(k, x);
        if (y > ry && !(motif === 'sea' && y > hz)) {
          // a hill: lit on the side facing the sun, aerial haze on the far ones
          const e = 0.008;
          const slope = (hy(k, x + e) - hy(k, x - e)) / (2 * e);
          const face = clamp(0.5 - slope * (sunX > x ? -1 : 1) * 1.2, 0, 1);
          const below = clamp((y - ry) / 0.25);
          let hc = hl[Math.min(3, k + (4 - nh))];
          hc = [hc[0] + (face - 0.5) * 0.07 * (1 - below) - 0.04 * below, hc[1], hc[2]];
          const haze = nh > 1 ? (1 - k / (nh - 1)) * 0.35 : 0;
          c = lab(hc, skyLow, haze);
          c = lab(c, sun, 0.4 * face * smooth(0.02, 0, y - ry)); // the ridge facing the sun catches it
          a = Math.atan(slope) * (1 - below) + 0.25 * perlin(x * 5 + k, y * 5 + o) * below;
          d = smooth(0.03, 0, y - ry) * 0.9 + 0.15;
        }
      }
      return [c, a, d];
    };
  } else if (motif === 'field') {
    // stacked colour fields with soft brushed edges, the ground showing round them
    const ground = L(light ? mixLab(pal.paper, pal.c[3], 0.2) : mixLab(pal.c[0], pal.c[1], 0.6));
    const pool = (light ? [pal.acc, pal.c[2], pal.acc2, pal.c[1]] : [pal.acc, pal.c[3], pal.acc2, pal.c[2]]).map((c) => mixLab(c, pal.c[2], 0.2));
    const n = 2 + (R() < 0.55 ? 1 : 0), m = 0.075, gap = 0.035;
    const hs = Array.from({ length: n }, () => 0.6 + R());
    const tot = hs.reduce((a, b) => a + b, 0);
    const rects = [];
    let y0 = m;
    hs.forEach((h, i) => { const hh = (h / tot) * (1 - 2 * m - gap * (n - 1)); rects.push([y0, y0 + hh, L(pool[(i + (R() < 0.5 ? 1 : 0)) % pool.length])]); y0 += hh + gap; });
    at = (x, y) => {
      let c = ground, a = 0.15 * perlin(x * 3 + o, y * 3), d = 0.1;
      for (const [ya, yb, rc] of rects) {
        const w = 0.012 + 0.01 * fbm(x * 9 + o, y * 9, 2);
        const ex = Math.min(smooth(m - w, m + w, x), smooth(1 - m + w, 1 - m - w, x));
        const ey = Math.min(smooth(ya - w, ya + w, y), smooth(yb + w, yb - w, y));
        const cov = ex * ey;
        if (cov > 0) {
          const inner = [rc[0] + 0.04 * (fbm(x * 2.5 + o, y * 4, 3) - 0.5), rc[1], rc[2]];
          c = lab(c, inner, cov);
          a = mix(a, 0.06 * perlin(x * 4, y * 7 + o), cov);
          d = mix(d, 0.15, cov) + (cov > 0.05 && cov < 0.95 ? 0.25 : 0);
        }
      }
      return [c, a, d];
    };
  } else {
    // gesture: three or four broad sweeps of colour across a calm ground
    const ground = L(light ? mixLab(pal.paper, pal.c[3], 0.12) : mixLab(pal.c[0], pal.c[1], 0.35));
    const pool = light ? [pal.acc, pal.c[1], pal.acc2, pal.c[2]] : [pal.acc, pal.c[3], pal.acc2, pal.c[4]];
    const sweeps = [];
    const ns = 3 + (R() < 0.4 ? 1 : 0);
    for (let s = 0; s < ns; s++) {
      const pts = [];
      const y0 = 0.15 + 0.7 * (s + 0.5) / ns + (R() - 0.5) * 0.12, tilt = (R() - 0.5) * 0.6 + (comp.flip ? 0.25 : -0.25);
      const amp = 0.06 + 0.1 * R(), fr = 1 + 1.5 * R(), ph = R() * TAU;
      for (let k = 0; k <= 40; k++) { const t = -0.1 + 1.2 * (k / 40); pts.push([t, y0 + tilt * (t - 0.5) + amp * Math.sin(t * fr * TAU * 0.5 + ph)]); }
      sweeps.push({ pts, w: 0.05 + 0.06 * R() * (1 - s * 0.1), c: L(pool[s % pool.length]) });
    }
    at = (x, y) => {
      let c = ground, a = 0.6 * (comp.flip ? 1 : -1) + 0.3 * perlin(x * 2 + o, y * 2), d = 0.1;
      for (const sw of sweeps) {
        let best = 1e9, ba = 0;
        for (let k = 0; k < sw.pts.length - 1; k++) {
          const [ax, ay] = sw.pts[k], [bx, by] = sw.pts[k + 1];
          const dx = bx - ax, dy = by - ay, t = clamp(((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy));
          const ex = x - ax - dx * t, ey = y - ay - dy * t, dd = ex * ex + ey * ey;
          if (dd < best) { best = dd; ba = Math.atan2(dy, dx); }
        }
        const dist = Math.sqrt(best), wob = sw.w * (0.85 + 0.3 * fbm(x * 6 + o, y * 6, 2));
        const cov = smooth(wob + 0.01, wob - 0.01, dist);
        if (cov > 0) {
          const edge = dist / wob; // lighter in the middle of the load, drier at the edges
          c = lab(c, [sw.c[0] + 0.05 * (0.5 - edge), sw.c[1], sw.c[2]], cov);
          a = ba; d = 0.25 + 0.5 * smooth(0.6, 1, edge);
        }
      }
      return [c, a, d];
    };
  }
  for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) {
    const [c, a, d] = at((i + 0.5) / G, (j + 0.5) / G);
    const k = j * G + i;
    col[k * 3] = c[0]; col[k * 3 + 1] = c[1]; col[k * 3 + 2] = c[2]; ang[k] = a; det[k] = clamp(d);
  }
  return { col, ang, det, sunX, sunDisc, motif };
}

/** Bilinear colour (OKLab) from the study grid. */
function colAt(st, x, y) {
  const fx = clamp(x * G - 0.5, 0, G - 1.001), fy = clamp(y * G - 0.5, 0, G - 1.001);
  const i = Math.floor(fx), j = Math.floor(fy), u = fx - i, v = fy - j;
  const out = [0, 0, 0];
  for (let c = 0; c < 3; c++) {
    const p = (jj, ii) => st.col[((j + jj) * G + i + ii) * 3 + c];
    out[c] = mix(mix(p(0, 0), p(0, 1), u), mix(p(1, 0), p(1, 1), u), v);
  }
  return out;
}
const cell = (arr, x, y) => arr[clamp(Math.floor(y * G), 0, G - 1) * G + clamp(Math.floor(x * G), 0, G - 1)];

function draw(ctx, N, S) {
  const { V, z, light } = S;
  const r = rng(S.seed ^ 0x9a1e7);
  const w = (V.organic + V.calm + V.sad) - (V.E + V.happy * 0.5);
  const roll = r();
  const m = roll < 0.42 + 0.1 * w ? 'land' : roll < 0.62 + 0.05 * w ? 'sea' : roll < 0.82 ? 'field' : 'gesture';
  const st = study(S, m, light);

  // the underpainting: the study, softly scaled up (strokes cover it almost everywhere)
  const uc = new OffscreenCanvas(G, G), u = uc.getContext('2d'), img = u.createImageData(G, G);
  for (let k = 0; k < G * G; k++) {
    const c = fromOklab([st.col[k * 3], st.col[k * 3 + 1], st.col[k * 3 + 2]]);
    img.data[k * 4] = c[0]; img.data[k * 4 + 1] = c[1]; img.data[k * 4 + 2] = c[2]; img.data[k * 4 + 3] = 255;
  }
  u.putImageData(img, 0, 0);
  ctx.save();
  ctx.imageSmoothingEnabled = true; ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(uc, 0, 0, 1, 1);
  ctx.restore();

  // the light comes from the sun's side, a little from above
  const la = (st.sunX > 0.5 ? -0.35 : Math.PI + 0.35);
  const lx = Math.cos(la), ly = -Math.abs(Math.sin(la));
  const px = 1 / N, fine = N >= 120; // bristle marks only where a pixel can show them
  ctx.lineCap = 'round';
  ctx.lineJoin = 'round';
  const passes = [
    { n: 240, w: 0.055, l: 0.15, dmin: 0 },
    { n: 650, w: 0.03, l: 0.085, dmin: 0 },
    { n: 900, w: 0.015, l: 0.045, dmin: 0.25 },
  ];
  const jit = 0.022 + 0.02 * V.chaos + 0.01 * sig(z[9]);
  for (const P of passes) {
    const cols = Math.ceil(Math.sqrt(P.n));
    for (let s = 0; s < P.n; s++) {
      // jittered grid order, so strokes cover evenly and overlap like a painter's
      const gi = s % cols, gj = Math.floor(s / cols);
      const x = (gi + r()) / cols, y = (gj + r()) / Math.ceil(P.n / cols);
      const e1 = r(), e2 = r(), e3 = r(), e4 = r(), e5 = r();
      const d = cell(st.det, x, y);
      if (d < P.dmin && e1 > 0.25) continue;
      const a = cell(st.ang, x, y) + (e2 - 0.5) * 0.35;
      const len = P.l * (0.7 + 0.6 * e3), wid = Math.max(P.w * (0.75 + 0.5 * e4), px * 1.2);
      const ca = Math.cos(a), sa = Math.sin(a);
      const x0 = x - ca * len / 2, y0 = y - sa * len / 2, x1 = x + ca * len / 2, y1 = y + sa * len / 2;
      const bend = (e5 - 0.5) * len * 0.25, mx = x - sa * bend, my = y + ca * bend;
      const c = colAt(st, x, y);
      const col = [c[0] + (e1 - 0.5) * jit, c[1] + (e3 - 0.5) * jit * 0.25, c[2] + (e4 - 0.5) * jit * 0.25];
      const path = () => { ctx.beginPath(); ctx.moveTo(x0, y0); ctx.quadraticCurveTo(mx, my, x1, y1); };
      ctx.strokeStyle = rgba(fromOklab(col));
      ctx.lineWidth = wid;
      path(); ctx.stroke();
      if (!fine) continue;
      // impasto: the ridge facing the light catches it, the far ridge falls into shadow
      const nx = -sa, ny = ca, facing = nx * lx + ny * ly; // >0: the +normal side faces the light
      const sgn = facing >= 0 ? 1 : -1, k = Math.abs(facing);
      ctx.save();
      ctx.lineWidth = wid * 0.16;
      ctx.translate(nx * wid * 0.34 * sgn, ny * wid * 0.34 * sgn);
      ctx.strokeStyle = rgba(fromOklab([col[0] + 0.09, col[1], col[2]]), 0.25 + 0.35 * k);
      path(); ctx.stroke();
      ctx.translate(-nx * wid * 0.68 * sgn, -ny * wid * 0.68 * sgn);
      ctx.strokeStyle = rgba(fromOklab([col[0] - 0.08, col[1], col[2]]), 0.18 + 0.25 * k);
      path(); ctx.stroke();
      // bristle tracks inside the stroke
      ctx.translate(nx * wid * 0.5 * sgn, ny * wid * 0.5 * sgn);
      ctx.lineWidth = Math.max(px * 0.8, wid * 0.07);
      ctx.strokeStyle = rgba(fromOklab([col[0] + 0.035, col[1], col[2]]), 0.35);
      path(); ctx.stroke();
      ctx.restore();
    }
  }
  // the sun last, a clean disc laid with a loaded knife: round, a lit rim, a soft halo
  const sd = st.sunDisc;
  if (sd) {
    ctx.save();
    // the disc may sink behind the hills: clip it to the sky
    ctx.beginPath(); ctx.moveTo(0, 0); ctx.lineTo(1, 0);
    for (let k = 64; k >= 0; k--) ctx.lineTo(k / 64, sd.sky(k / 64));
    ctx.closePath(); ctx.clip();
    ctx.beginPath(); ctx.arc(sd.x, sd.y, sd.r, 0, TAU);
    ctx.fillStyle = rgba(fromOklab(sd.c)); ctx.fill();
    // a thin ring of glow just outside the disc
    const g = ctx.createRadialGradient(sd.x, sd.y, sd.r * 0.98, sd.x, sd.y, sd.r * 1.6);
    g.addColorStop(0, rgba(fromOklab(sd.c), 0.45)); g.addColorStop(1, rgba(fromOklab(sd.c), 0));
    ctx.fillStyle = g; ctx.fillRect(sd.x - sd.r * 2, sd.y - sd.r * 2, sd.r * 4, sd.r * 4);
    ctx.restore();
  }
}

export default { name: 'painting', ground: 'any', comps: ['bleed', 'framed'], texture: false, avoid: ['dither', 'mosaic', 'crt', 'glitch', 'vhs', 'screen'], draw };
