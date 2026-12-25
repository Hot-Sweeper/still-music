// blocks: an isometric cube field, edge to edge. A true 30 degree isometric grid of square columns
// whose heights rise in terraces (bleed), as a stepped ziggurat toward the composition point
// (centre) or as a rolling wave (diagonal). One light from above and to one side gives every
// column three clean values: the top lightest, one side mid, the other dark. Heights pick the
// tone from the palette's ramp, a few columns carry the accent. Drawn back to front, crisp.
import { clamp, sig, fbm, rgba, mixLab, mulberry } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, light, comp, seed } = S;
  const R = mulberry((seed ^ 0xb10c5) >>> 0);
  const kind = comp.kind === 'centre' || comp.kind === 'diagonal' ? comp.kind : 'bleed';
  // grid: n columns per side, the diamond far wider than the square so no edge ever shows
  const n = Math.round(clamp(12 + 10 * clamp(0.4 * V.urban + 0.3 * V.T + 0.3 * V.chaos + 0.2 * sig(z[9]) - 0.35 * V.calm), 12, 22));
  const A = 1.75, cw = A / n, iso = Math.tan(Math.PI / 6); // half-width of a cell and its height ratio
  const step = 0.5; // heights come in half cells: terraces, never mush
  const tall = 2 + 3 * clamp(0.35 * V.aggr + 0.3 * V.urban + 0.3 * V.E + 0.2 * sig(z[10]) - 0.2 * V.calm);
  const ox = z[0] * 1.7 + 11, oy = z[1] * 1.7 - 4, f = 0.12 + 0.08 * clamp(V.chaos + 0.3 * V.T);
  // the composition point in grid coordinates (inverse of the projection at ground level)
  const yc = 0.5;
  const toGrid = (x, y) => { const a = (x - 0.5) / cw, b = (y - yc) / (cw * iso); return [(a + b) / 2 + n / 2, (b - a) / 2 + n / 2]; };
  const [pi, pj] = toGrid(comp.x, comp.y + 0.12);
  const wa = R() * Math.PI * 2, wk = 0.45 + 0.25 * R(), wph = R() * 6;
  const H = new Float32Array(n * n);
  let hiH = 0;
  for (let j = 0; j < n; j++) for (let i = 0; i < n; i++) {
    let h;
    if (kind === 'centre') {
      const d = Math.max(Math.abs(i + 0.5 - pi), Math.abs(j + 0.5 - pj));
      h = tall * 1.2 * clamp(1 - d / (n * 0.32)) + 0.6 * fbm(i * f + ox, j * f + oy, 2);
    } else if (kind === 'diagonal') {
      const u = (i * Math.cos(wa) + j * Math.sin(wa)) * wk;
      h = tall * 0.5 * (1 + Math.sin(u + wph + 0.8 * Math.sin((i - j) * 0.17))) + 0.5 * fbm(i * f + ox, j * f + oy, 2);
    } else {
      const v = fbm(i * f + ox, j * f + oy, 3);
      h = tall * clamp((v - 0.3) / 0.45) ** 1.4;
    }
    h = Math.max(0, Math.round(h / step) * step);
    H[j * n + i] = h;
    if (h > hiH) hiH = h;
  }
  // colours: tone by height along the palette's ramp, three face values from one light
  const ramp = light ? [mixLab(pal.paper, pal.c[3], 0.25), pal.c[3], pal.c[4]] : [pal.c[1], pal.c[2], pal.c[3]];
  const tone = (t) => (t < 0.5 ? mixLab(ramp[0], ramp[1], t / 0.5) : mixLab(ramp[1], ramp[2], (t - 0.5) / 0.5));
  const dark = light ? mixLab(pal.ink, pal.c[1], 0.3) : mixLab(pal.c[0], [0, 0, 0], 0.4);
  const leftLit = !comp.flip;
  const faces = (base) => {
    const top = mixLab(base, light ? [255, 255, 255] : pal.c[4], light ? 0.45 : 0.35);
    const lit = base, shade = mixLab(base, dark, 0.62);
    return leftLit ? [top, lit, shade] : [top, shade, lit];
  };
  const accChance = 0.02 + 0.05 * V.happy + 0.04 * V.digital;
  const acc = new Uint8Array(n * n);
  for (let k = 0; k < n * n; k++) acc[k] = H[k] > 0 && R() < accChance ? 1 : 0;
  // ground
  ctx.fillStyle = rgba(mixLab(ramp[0], dark, 0.25));
  ctx.fillRect(0, 0, 1, 1);
  const P = (x, y, h) => [0.5 + (x - y) * cw, yc + (x + y - n) * cw * iso - h * cw * 2 * iso];
  const lw = Math.max(0.8, N / 700) / N;
  ctx.lineJoin = 'round';
  // back to front: rising i + j, then by i
  for (let s = 0; s <= 2 * (n - 1); s++) {
    for (let i = Math.max(0, s - n + 1); i <= Math.min(n - 1, s); i++) {
      const j = s - i, k = j * n + i, h = H[k];
      const g = 0.012;
      const x0 = i + g, x1 = i + 1 - g, y0 = j + g, y1 = j + 1 - g;
      const T0 = P(x0, y0, h), T1 = P(x1, y0, h), T2 = P(x1, y1, h), T3 = P(x0, y1, h);
      const B1 = P(x1, y0, 0), B2 = P(x1, y1, 0), B3 = P(x0, y1, 0);
      // cull what can not reach the square
      if (T0[1] > 1.02 && B2[1] > 1.02) continue;
      if (B1[0] < -0.02 || B3[0] > 1.02 || B2[1] < -0.02) continue;
      const base = acc[k] ? pal.acc : tone(hiH ? h / hiH : 0);
      const [cTop, cL, cR] = faces(base);
      // silhouette first in the dark value, so faces never show a hairline seam
      ctx.fillStyle = rgba(cR);
      ctx.beginPath(); ctx.moveTo(...T0); ctx.lineTo(...T1); ctx.lineTo(...B1); ctx.lineTo(...B2); ctx.lineTo(...B3); ctx.lineTo(...T3); ctx.closePath(); ctx.fill();
      if (h > 0) {
        ctx.fillStyle = rgba(cL); // the face toward the viewer's left (x0..x1 at y1)
        ctx.beginPath(); ctx.moveTo(...T3); ctx.lineTo(...T2); ctx.lineTo(...B2); ctx.lineTo(...B3); ctx.closePath(); ctx.fill();
        ctx.fillStyle = rgba(cR); // the face toward the right (y0..y1 at x1)
        ctx.beginPath(); ctx.moveTo(...T2); ctx.lineTo(...T1); ctx.lineTo(...B1); ctx.lineTo(...B2); ctx.closePath(); ctx.fill();
        // a soft contact shade at the foot of each face
        const gr = ctx.createLinearGradient(0, B2[1] - cw * 0.6, 0, B2[1]);
        gr.addColorStop(0, rgba(dark, 0)); gr.addColorStop(1, rgba(dark, 0.22));
        ctx.fillStyle = gr;
        ctx.beginPath(); ctx.moveTo(...T3); ctx.lineTo(...T2); ctx.lineTo(...T1); ctx.lineTo(...B1); ctx.lineTo(...B2); ctx.lineTo(...B3); ctx.closePath(); ctx.fill();
      }
      ctx.fillStyle = rgba(cTop);
      ctx.beginPath(); ctx.moveTo(...T0); ctx.lineTo(...T1); ctx.lineTo(...T2); ctx.lineTo(...T3); ctx.closePath(); ctx.fill();
      // the lit front edges, one hair of light
      ctx.strokeStyle = rgba(light ? [255, 255, 255] : pal.c[4], light ? 0.55 : 0.22);
      ctx.lineWidth = lw;
      ctx.beginPath(); ctx.moveTo(...T3); ctx.lineTo(...T2); ctx.lineTo(...T1); ctx.stroke();
    }
  }
}

export default { name: 'blocks', ground: 'any', comps: ['bleed', 'centre', 'diagonal', 'framed'], draw };
