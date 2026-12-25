// smoke: a veil of rising smoke filling the frame, or ink drifting through water, drawn as
// hundreds of thin trails carried by a curl noise field. Each trail is released at a different
// moment, so they meet different turbulence and the plume opens into curls and veils. One side is
// lit: trails there are pale, on the far side they fall into the darker tone. Dark songs get smoke
// on black, quiet light ones ink on paper. Trail counts are fixed, so every size is the same.
import { clamp, sig, curl, mixc, mixLab, rgba, fillGrad, blurred, bloom, rng } from '../kit.js';

function draw(ctx, N, S) {
  const { z, V, pal, comp, light } = S;
  const kind = comp.kind, flip = comp.flip ? -1 : 1;
  const R = rng(S.seed ^ 0x5302);
  const ox = z[2] * 3 + 21, oy = z[3] * 3 + 4;
  const sc = 1.4 + 1.0 * sig(z[4]) + 0.6 * V.chaos; // size of the curls
  const amt = 0.8 + 0.7 * V.aggr + 0.6 * V.chaos - 0.3 * V.calm; // how hard they curl
  const bg0 = light ? pal.paper : mixc(pal.c[0], [0, 0, 0], 0.45), bg1 = light ? mixc(pal.paper, pal.c[3], 0.12) : mixc(pal.c[1], pal.c[0], 0.65);
  fillGrad(ctx, [[0, bg0], [1, bg1]], light ? 90 : 270);

  // smoke rises across the whole frame from a broad source below (heavier around the song's x),
  // or drifts in on a diagonal from one corner; the light comes from one side
  const diag = kind === 'diagonal';
  const cx = kind === 'bleed' ? 0.5 + 0.1 * flip : kind === 'thirds' ? comp.x : 0.5;
  const sig0 = kind === 'bleed' ? 0.34 : 0.24;
  const gauss = () => (R() + R() + R() - 1.5) * 0.8;
  const src = diag
    ? () => { const t = gauss() * 0.5, d = Math.pow(R(), 1.6) * 0.55; return [(comp.flip ? 1.04 : -0.04) + flip * (-t * 0.7 + d * 0.7), 1.04 - t * 0.7 - d * 0.7]; }
    : () => [cx + gauss() * sig0 * 1.3, 1.05 - 0.55 * Math.pow(R(), 2)];
  const dir = diag ? () => { const a = -Math.PI / 2 + 0.7 * flip + (R() - 0.5) * 0.3; return [Math.cos(a), Math.sin(a)]; }
    : () => [0.15 * (R() - 0.5), -1];
  const lightSide = z[5] > 0 ? 1 : -1;
  const steps = 170, h = 0.006, chunk = 10;
  const width = (light ? 0.0018 : 0.0016) * (1.25 - 0.4 * V.aggr);
  const lo = light ? mixLab(pal.ink, pal.c[1], 0.35) : mixLab(pal.c[2], pal.c[3], 0.4), hi = light ? pal.ink : mixLab(pal.c[4], [255, 255, 255], 0.25);
  const sheetA = light ? 0.17 : 0.12, edgeA = light ? 0.55 : 0.42;
  // sheets: the band between two neighbouring trails, released a moment apart, so it widens,
  // twists and folds; folds read as bright crisp edges, like smoke photographed on black
  const trail = (x, y, dx, dy, tOff, seg) => {
    const pts = [[x, y]];
    for (let k = 0; k < seg; k++) {
      const age = k / steps;
      const [cxv, cyv] = curl(x * sc + ox, y * sc + oy - age * 1.4 + tOff);
      const turb = (0.25 + 1.2 * Math.pow(age, 1.2)) * amt;
      const lam = 1 - 0.45 * age; // the push of the source fades
      const vx = dx * lam + cxv * turb * 0.9, vy = dy * lam + cyv * turb * 0.9;
      const len = Math.hypot(vx, vy) || 1;
      x += (vx / len) * h; y += (vy / len) * h;
      pts.push([x, y]);
    }
    return pts;
  };
  ctx.save();
  ctx.lineJoin = 'round';
  ctx.globalCompositeOperation = light ? 'source-over' : 'lighter';
  const sheets = 40;
  for (let i = 0; i < sheets; i++) {
    const [x, y] = src();
    const [dx, dy] = dir();
    const tOff = (i / sheets) * 4;
    const seg = Math.round(steps * (0.6 + 0.4 * R()));
    const wd = 0.006 + 0.016 * R();
    const A = trail(x, y, dx, dy, tOff, seg), B = trail(x + wd, y, dx, dy, tOff + 0.12 + 0.2 * R(), seg);
    const side = clamp(0.5 + (x - cx) * 2.2 * lightSide);
    const col = R() < 0.12 ? pal.acc : mixLab(lo, hi, side);
    // fill the sheet in chunks so it can fade with height
    for (let c0 = 0; c0 < seg; c0 += chunk) {
      const c1 = Math.min(seg, c0 + chunk), t = c0 / seg;
      const fade = (1 - 0.7 * t) * Math.min(1, (c0 + chunk) / (chunk * 2));
      ctx.fillStyle = rgba(col, sheetA * fade);
      ctx.beginPath();
      ctx.moveTo(A[c0][0], A[c0][1]);
      for (let k = c0 + 1; k <= c1; k++) ctx.lineTo(A[k][0], A[k][1]);
      for (let k = c1; k >= c0; k--) ctx.lineTo(B[k][0], B[k][1]);
      ctx.closePath(); ctx.fill();
      ctx.strokeStyle = rgba(col, edgeA * fade);
      ctx.lineWidth = width;
      ctx.beginPath(); ctx.moveTo(A[c0][0], A[c0][1]);
      for (let k = c0 + 1; k <= c1; k++) ctx.lineTo(A[k][0], A[k][1]);
      ctx.moveTo(B[c0][0], B[c0][1]);
      for (let k = c0 + 1; k <= c1; k++) ctx.lineTo(B[k][0], B[k][1]);
      ctx.stroke();
    }
  }
  ctx.restore();
  // a veil: the same smoke, softly spread, makes the body between the filaments
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  const soft = blurred(ctx.canvas, N, 0.025);
  ctx.globalCompositeOperation = light ? 'source-over' : 'lighter';
  ctx.globalAlpha = light ? 0.35 : 0.45 + 0.3 * V.dreamy;
  ctx.drawImage(soft, 0, 0, N, N);
  ctx.restore();
  if (!light) bloom(ctx, N, 0.3);
}

export default { name: 'smoke', ground: 'dark', comps: ['bleed', 'diagonal', 'thirds', 'symmetric'], avoid: ['paper', 'print'], draw };
