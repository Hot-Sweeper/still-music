// Lens ball: a big crystal sphere in front of the picture, cropped by the frame or filling about
// two thirds of it (never a small ball in the middle). Inside, the picture refracted and turned
// upside down, magnified at the centre and squeezed toward the rim, with colour fringes at the
// rim, a fresnel darkening, a thin bright rim line, a soft specular and a soft caustic on the far
// side from the light. Outside, the picture stays as it is.
import { clamp, rgba, smooth } from '../kit.js';
import { chAt, fold, lightDir, blurSmall, maskOf, over, PIXEL, PRINT } from './_optics.js';

function apply(ctx, N, S, amount) {
  const R = S.rnd, c = S.comp || {};
  const sym = c.kind === 'symmetric';
  let cx, cy, rad;
  if (sym || R() < 0.4) {
    rad = 0.33 + 0.03 * R(); // two thirds of the frame, about centred
    cx = sym ? 0.5 : 0.5 + (R() - 0.5) * 0.12; cy = 0.5 + (R() - 0.5) * 0.12;
  } else {
    rad = 0.42 + 0.16 * R(); // big and off centre, cropped by one or two sides
    const a = R() * Math.PI * 2, d = 0.22 + 0.12 * R();
    cx = 0.5 + Math.cos(a) * d; cy = 0.5 + Math.sin(a) * d;
  }
  const [lx, ly] = lightDir(S);
  const zoom = 0.95 + 0.25 * amount, ca = 0.012 + 0.012 * amount;
  const src = ctx.getImageData(0, 0, N, N), d = src.data;
  const img = ctx.getImageData(0, 0, N, N), o = img.data;
  const x0 = Math.max(0, Math.floor((cx - rad) * N) - 1), x1 = Math.min(N - 1, Math.ceil((cx + rad) * N) + 1);
  const y0 = Math.max(0, Math.floor((cy - rad) * N) - 1), y1 = Math.min(N - 1, Math.ceil((cy + rad) * N) + 1);
  const CX = cx * N - 0.5, CY = cy * N - 0.5, RN = rad * N;
  for (let y = y0; y <= y1; y++) {
    for (let x = x0; x <= x1; x++) {
      const dx = x - CX, dy = y - CY, dd = Math.hypot(dx, dy);
      const cov = clamp(RN - dd + 0.5);
      if (cov <= 0) continue;
      const rho = Math.min(1, dd / RN), ux = dd > 1e-6 ? dx / dd : 0, uy = dd > 1e-6 ? dy / dd : 0;
      // inverted: a point near the rim looks far out on the opposite side
      const g = RN * zoom * (0.55 * rho + 1.05 * rho * rho * rho), r3 = rho * rho * rho * ca;
      const fres = 1 - 0.3 * Math.pow(rho, 6);
      const i = (y * N + x) * 4;
      for (let q = 0; q < 3; q++) {
        const gq = g * (1 + (q - 1) * r3);
        const v = chAt(d, N, fold(CX - ux * gq, N), fold(CY - uy * gq, N), q) * fres;
        o[i + q] = d[i + q] + (v - d[i + q]) * cov + 0.5;
      }
    }
  }
  ctx.putImageData(img, 0, 0);
  // toward the rim the world is squeezed hard: soften it there (clipped to the ball, crisp outline)
  ctx.save();
  ctx.setTransform(N, 0, 0, N, 0, 0);
  ctx.beginPath(); ctx.arc(cx, cy, rad, 0, Math.PI * 2); ctx.clip();
  over(ctx, N, blurSmall(ctx.canvas, N, 0.004), { mask: maskOf(64, (x, y) => smooth(0.62, 0.97, Math.hypot(x - cx, y - cy) / rad) * 0.85) });
  ctx.restore();

  // light on the glass, drawn in cover units and clipped to the ball
  const tint = (() => { const i = ((Math.round(clamp(cy - ly * rad * 0.5) * (N - 1))) * N + Math.round(clamp(cx - lx * rad * 0.5) * (N - 1))) * 4; return [o[i], o[i + 1], o[i + 2]]; })();
  const tk = 255 / Math.max(40, tint[0], tint[1], tint[2]);
  const caustic = tint.map((v) => Math.min(255, v * tk * 0.85 + 30));
  ctx.save();
  ctx.setTransform(N, 0, 0, N, 0, 0);
  ctx.beginPath(); ctx.arc(cx, cy, rad, 0, Math.PI * 2); ctx.clip();
  ctx.globalCompositeOperation = 'screen';
  // the caustic: light gathered on the side away from the light
  const kx = cx - lx * rad * 0.6, ky = cy - ly * rad * 0.6, kr = rad * 0.42;
  let gr = ctx.createRadialGradient(kx, ky, 0, kx, ky, kr);
  const ka = 0.22 + 0.2 * amount;
  gr.addColorStop(0, rgba(caustic, ka)); gr.addColorStop(0.45, rgba(caustic, ka * 0.4)); gr.addColorStop(1, rgba(caustic, 0));
  ctx.fillStyle = gr; ctx.fillRect(kx - kr, ky - kr, 2 * kr, 2 * kr);
  // the specular: a soft window of light on the lit side
  const sx = cx + lx * rad * 0.52, sy = cy + ly * rad * 0.52, sr = rad * 0.2;
  gr = ctx.createRadialGradient(sx, sy, 0, sx, sy, sr);
  gr.addColorStop(0, 'rgba(255,255,255,0.55)'); gr.addColorStop(0.35, 'rgba(255,255,255,0.22)'); gr.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = gr; ctx.fillRect(sx - sr, sy - sr, 2 * sr, 2 * sr);
  // the rim: a thin line, bright where it faces the light
  const lw = Math.max(1.2 / N, 0.003);
  const rg = ctx.createLinearGradient(cx + lx * rad, cy + ly * rad, cx - lx * rad, cy - ly * rad);
  rg.addColorStop(0, 'rgba(255,255,255,0.8)'); rg.addColorStop(0.5, 'rgba(255,255,255,0.22)'); rg.addColorStop(1, 'rgba(255,255,255,0.4)');
  ctx.strokeStyle = rg; ctx.lineWidth = lw;
  ctx.beginPath(); ctx.arc(cx, cy, rad - lw * 0.6, 0, Math.PI * 2); ctx.stroke();
  ctx.restore();
}

export default {
  name: 'lensball',
  on: 'any',
  vibe: { dreamy: 0.6, lux: 0.5, calm: 0.3, organic: 0.2, prior: -0.02 },
  fits: (info) => !PIXEL.has(info.family) && !PRINT.has(info.family),
  apply,
};
