// Read Chromium's RGB/RGBA screenshots without a native image dependency.
import { inflateSync } from 'node:zlib';
export function pixels(base64) {
  const png = Buffer.from(base64, 'base64'), parts = [];
  let width, height, channels;
  for (let at = 8; at < png.length;) {
    const n = png.readUInt32BE(at), kind = png.toString('ascii', at + 4, at + 8), b = png.subarray(at + 8, at + 8 + n);
    if (kind === 'IHDR') { width = b.readUInt32BE(0); height = b.readUInt32BE(4); channels = b[9] === 2 ? 3 : b[9] === 6 ? 4 : 0; if (b[8] !== 8 || !channels) throw Error('expected an 8 bit RGB screenshot'); }
    if (kind === 'IDAT') parts.push(b);
    at += n + 12;
  }
  const raw = inflateSync(Buffer.concat(parts)), stride = width * channels, data = Buffer.alloc(stride * height);
  let at = 0;
  for (let y = 0; y < height; y++) {
    const filter = raw[at++];
    for (let x = 0; x < stride; x++) {
      const a = x >= channels ? data[y * stride + x - channels] : 0, b = y ? data[(y - 1) * stride + x] : 0, c = y && x >= channels ? data[(y - 1) * stride + x - channels] : 0;
      const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
      data[y * stride + x] = raw[at++] + [0, a, b, Math.floor((a + b) / 2), pa <= pb && pa <= pc ? a : pb <= pc ? b : c][filter];
    }
  }
  return { width, height, at: (x, y) => data[(y * width + x) * channels] };
}

// Integrating antialias coverage locates a symmetric glyph more precisely than an arbitrary hard
// threshold. Double triangles use the ink box, as the design specifies, rather than their mass.
export function discInk(image, rect, dpr, fill, box = false, glyphRect = rect) {
  const points = [[], []];
  for (let y = Math.max(0, Math.floor(rect.y * dpr)); y < Math.min(image.height, Math.ceil((rect.y + rect.height) * dpr)); y++) {
    for (let x = Math.max(0, Math.floor(rect.x * dpr)); x < Math.min(image.width, Math.ceil((rect.x + rect.width) * dpr)); x++) {
      const v = image.at(x, y), shape = Math.min(v, fill), ink = Math.max(0, v - fill);
      if (shape) points[0].push([x + .5, y + .5, shape]);
      if (ink > 1 && x + .5 >= glyphRect.x * dpr && x + .5 <= (glyphRect.x + glyphRect.width) * dpr && y + .5 >= glyphRect.y * dpr && y + .5 <= (glyphRect.y + glyphRect.height) * dpr) points[1].push([x + .5, y + .5, ink]);
    }
  }
  return points.map((p, i) => {
    if (!p.length) throw Error('no visible disc or glyph');
    if (box) return [0, 1].map((k) => (Math.min(...p.map((v) => v[k])) + Math.max(...p.map((v) => v[k]))) / 2);
    const mass = p.reduce((n, v) => n + v[2], 0);
    return [0, 1].map((k) => p.reduce((n, v) => n + v[k] * v[2], 0) / mass);
  });
}

// Runs in the real renderer. Every symbol is sampled on its 24 grid, including round strokes
// and secondary fills; getBBox alone omits the stroke and can hide a clipped or lopsided drawing.
export function iconInkBoxes(icons) {
  const canvas = document.createElement('canvas'); canvas.width = canvas.height = 480;
  const g = canvas.getContext('2d', { willReadFrequently: true });
  return Object.entries(icons).map(([name, ic]) => {
    g.resetTransform(); g.clearRect(0, 0, 480, 480); g.scale(20, 20);
    g.lineCap = g.lineJoin = 'round'; g.lineWidth = ic.stroke ?? 1.8;
    const path = new Path2D(ic.d);
    if (ic.fill) g.fill(path);
    if ((ic.stroke ?? 1.8) > 0) g.stroke(path);
    if (ic.fillPath) g.fill(new Path2D(ic.fillPath));
    const a = g.getImageData(0, 0, 480, 480).data;
    let l = 480, t = 480, r = 0, b = 0;
    for (let y = 0; y < 480; y++) for (let x = 0; x < 480; x++) if (a[(y * 480 + x) * 4 + 3] > 16) {
      l = Math.min(l, x); t = Math.min(t, y); r = Math.max(r, x + 1); b = Math.max(b, y + 1);
    }
    return { name, box: [l, t, r, b].map((n) => n / 20), offset: [(l + r) / 40 - 12, (t + b) / 40 - 12] };
  });
}
