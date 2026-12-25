// node android/tools/mark-reference.mjs regenerates LiveMarkParityTest's desktop heights.
// Run the real vizFrame with a minimal DOM. Node lacks AnalyserNode, so implement its
// Blackman window, smoothed magnitudes and byte conversion using the app's FFT.
import { readFileSync, writeFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const source = name => readFileSync(new URL('../../app/' + name, import.meta.url), 'utf8');
const app = source('app.js');
const setup = app.match(/const viz = .*\n/)[0] + app.match(/const BANDS = .*\n/)[0];
const frame = app.match(/function vizFrame\([^]*?\n}/)[0];
const fft = runInNewContext(source('impacts.js').match(/function makeFFT\([^]*?\n}/)[0] + '\nmakeFFT');
const an = {};
runInNewContext(source('chain.js').match(/an\.fftSize = .*\n/)[0], { an });
const { fftSize: n, smoothingTimeConstant: s, minDecibels: min, maxDecibels: max } = an;
const transform = fft(n);
const window = Float64Array.from({ length: n }, (_, i) =>
  .42 - .5 * Math.cos(2 * Math.PI * i / n) + .08 * Math.cos(4 * Math.PI * i / n));

const sampleRate = 48000;
// 120 BPM. Kick, offbeat hats and a snare on the backbeat. Same PCM16 as the test.
let seed = 7;
const pcm = Int16Array.from({ length: sampleRate * 3 }, (_, i) => {
  seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
  const noise = seed / 2147483648 - 1;
  const t = i % sampleRate / sampleRate, k = t % .5;
  return Math.round(30000 * (.65 * Math.exp(-24 * k) * Math.sin(2 * Math.PI * 68 * k)
    + noise * (.24 * Math.exp(-110 * (t % .25)) + (t >= .5 ? .32 * Math.exp(-30 * k) : 0))));
});

function reference(hz) {
  const smooth = new Float64Array(n / 2);
  const heights = [];
  const children = (offset, count) => Array.from({ length: count }, (_, i) => ({
    style: { setProperty(key, value) {
      heights[offset + i] = key === '--y' ? 1 - Number(value) : Number(value.slice(7, -1));
    } },
  }));
  const eq = { classList: { contains: () => false }, children: children(5, 3) };
  const audio = { paused: false };
  const viz = runInNewContext(setup + frame + '\n({viz, vizFrame})', {
    BARS: {}, barsResting: () => false, requestAnimationFrame: () => 1, audio,
    VIZ_ROWS: [{ getElementsByClassName: () => [eq] }], VIZ_ITEMS: [],
  });
  let end = 0;
  function getByteFrequencyData(data) {
    const re = window.map((w, j) => w * (pcm[end - n + j] || 0) / 32768);
    const im = new Float64Array(n);
    transform(re, im);
    for (let b = 0; b < data.length; b++) {
      smooth[b] = s * smooth[b] + (1 - s) * Math.hypot(re[b], im[b]) / n;
      data[b] = Math.min(255, Math.max(0, 255 * (20 * Math.log10(smooth[b]) - min) / (max - min)));
    }
  }
  Object.assign(viz.viz, { ctx: { sampleRate }, an: { ...an, getByteFrequencyData }, data: new Uint8Array(n / 2),
    rows: true, markOn: true, mark: [{ children: children(0, 5) }] });
  const lines = [];
  for (let i = 1; i <= 4 * hz; i++) {
    audio.paused = i > 3 * hz;
    end = i * sampleRate / hz;
    viz.vizFrame(i * 1000 / hz);
    lines.push([hz, i, ...heights.map(h => Math.round(h * 1000))].join('\t'));
  }
  return lines;
}
writeFileSync(new URL('../app/src/test/resources/mark-heights.tsv', import.meta.url),
  [60, 120].flatMap(reference).join('\n') + '\n');
