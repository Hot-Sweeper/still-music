// The page light (app/pageglow.js): the phone's PageGlow.kt rules on plain pixels.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as PG from '../../app/pageglow.js';

const hex = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16) / 255);
const OLED = { dark: true, deep: true, text: hex('#eef0ee'), muted: hex('#8d918e') };
/** A cover of one colour (with a darker half, so it has light and shade), SHEET a side. */
function cover(rgb, shade = 0.4) {
  const n = PG.SHEET, px = new Uint8ClampedArray(n * n * 4);
  for (let i = 0; i < n * n; i++) {
    const k = (i % n) < n / 2 ? 1 : shade;
    px[i * 4] = rgb[0] * k; px[i * 4 + 1] = rgb[1] * k; px[i * 4 + 2] = rgb[2] * k; px[i * 4 + 3] = 255;
  }
  return px;
}
const hue = (r, g, b) => { const hi = Math.max(r, g, b), c = hi - Math.min(r, g, b); if (!c) return 0; const h = hi === r ? ((g - b) / c + 6) % 6 : hi === g ? (b - r) / c + 2 : (r - g) / c + 4; return h * 60; };

test('the fall: full inside the core, nothing at the rim, eased between', () => {
  assert.equal(PG.fall(0), 1);
  assert.equal(PG.fall(0.22), 1);
  assert.equal(PG.fall(1), 0);
  assert.ok(PG.fall(0.5) > PG.fall(0.7) && PG.fall(0.7) > 0);
});

test('the look: Deep is darker than Glow, and both keep the words readable', () => {
  const deep = PG.look(OLED), glow = PG.look({ ...OLED, deep: false });
  assert.ok(deep.limit > 0 && deep.limit < glow.limit);
  // The text on the brightest light keeps 4.5:1 (its luminance against the ceiling).
  const text = PG.luminance(...OLED.text.map(PG.linear));
  assert.ok((text + 0.05) / (glow.limit + 0.05) >= 4.5);
  const light = PG.look({ dark: false, deep: false, text: hex('#1b1c1b'), muted: hex('#6b6f6c') });
  assert.equal(light.dark, false);
  assert.ok(light.limit > 0.3);
  assert.notEqual(PG.lookKey(deep), PG.lookKey(glow));
});

test('a red cover lights red, under the ceiling, fully', () => {
  const lk = PG.look(OLED);
  const made = PG.make([cover([220, 40, 30])], lk);
  assert.equal(made.pixels.length, PG.SIZE * PG.SIZE * 4);
  assert.equal(made.strength, 1);
  const mid = (PG.SIZE * PG.SIZE / 2 + PG.SIZE / 4) * 4;
  const [r, g, b] = made.pixels.slice(mid, mid + 3);
  assert.ok(r > g && r > b, `red leads: ${[r, g, b]}`);
  const h = hue(r, g, b);
  assert.ok(h < 20 || h > 340, `hue ${h}`);
  // Nothing brighter than the ceiling allows (one step of dither aside).
  for (let p = 0; p < made.pixels.length; p += 4) {
    const l = PG.luminance(...[0, 1, 2].map((k) => PG.linear(made.pixels[p + k] / 255)));
    assert.ok(l <= lk.limit + 0.01);
  }
});

test('grey art glows at half; a grey first cover gives way to a colourful one', () => {
  assert.equal(PG.strength(cover([128, 128, 128])), 0.5);
  const grey = cover([120, 120, 120]), blue = cover([30, 60, 230]);
  assert.equal(PG.lead([grey, blue, grey, grey]), 1);
  assert.equal(PG.lead([blue, grey, grey, grey]), 0);
});

test('one mood: two hues in one cover never blur into brown', () => {
  // Half red, half green: blurred as it is, the middle turns brown.
  const n = PG.SHEET, px = new Uint8ClampedArray(n * n * 4);
  for (let i = 0; i < n * n; i++) {
    const red = (i % n) < n * 0.6;
    px.set(red ? [230, 30, 40, 255] : [40, 200, 60, 255], i * 4);
  }
  const made = PG.make([px], PG.look(OLED));
  const mid = (PG.SIZE * PG.SIZE / 2 + PG.SIZE / 2) * 4;
  const h = hue(...made.pixels.slice(mid, mid + 3));
  assert.ok(h < 25 || h > 335, `drawn toward the lead's red, not brown: ${h}`);
});

test('yellow leans toward amber, other hues stay', () => {
  const [r, g, b] = PG.warm([0.9, 0.85, 0.1]);
  assert.ok(hue(r, g, b) < hue(0.9, 0.85, 0.1));
  assert.deepEqual(PG.warm([0.1, 0.3, 0.9]), [0.1, 0.3, 0.9]);
});

test('the mask stops run from full to nothing', () => {
  const s = PG.maskStops(4);
  assert.match(s, /^rgb\(0 0 0 \/ 1\.0000\) 0\.0%/);
  assert.match(s, /rgb\(0 0 0 \/ 0\.0000\) 100\.0%$/);
});
