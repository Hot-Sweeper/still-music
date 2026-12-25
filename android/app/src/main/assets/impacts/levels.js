// Offline counterpart of BandAnalyser.kt. Keep the same bin width and time
// span at the kick page's 22050 Hz as a 2048 sample window at 44100 Hz.
// The highest mark band ends at Nyquist. Each frame ENDS at its song time.
const N = 1024, HZ = 60;
const bands = [[35, 160], [250, 2000], [2500, 11000],
  [35, 110], [110, 400], [400, 1600], [1600, 5000], [5000, 14000]];

export function levelMap(pcm, rate) {
  const count = Math.ceil(pcm.length * HZ / rate);
  if (!count || count > 20 * 60 * HZ) return null;
  const out = new Uint8Array(count * bands.length);
  const bins = bands.map(pair => pair.map(f => Math.min(N / 2, Math.max(1, Math.round(f * N / rate)))));
  const re = new Float32Array(N), im = new Float32Array(N), rev = new Uint16Array(N);
  const win = new Float32Array(N), cos = new Float32Array(N), sin = new Float32Array(N);
  const smooth = new Float32Array(N / 2), bytes = new Uint8ClampedArray(N / 2);
  for (let i = 0; i < N; i++) {
    rev[i] = (rev[i >> 1] >> 1) | ((i & 1) * (N / 2));
    const a = 2 * Math.PI * i / N;
    cos[i] = Math.cos(a);
    sin[i] = -Math.sin(a);
    win[i] = .42 - .5 * Math.cos(a) + .08 * Math.cos(2 * a);
  }
  for (let frame = 0; frame < count; frame++) {
    const start = Math.round(frame * rate / HZ) - N;
    for (let i = 0; i < N; i++) re[rev[i]] = start + i < 0 ? 0 : pcm[start + i] * win[i];
    im.fill(0);
    for (let half = 1; half < N; half *= 2) {
      const step = N / (2 * half);
      for (let base = 0; base < N; base += 2 * half) {
        for (let j = base, k = 0; j < base + half; j++, k += step) {
          const l = j + half;
          const r = re[l] * cos[k] - im[l] * sin[k];
          const i = re[l] * sin[k] + im[l] * cos[k];
          re[l] = re[j] - r; im[l] = im[j] - i;
          re[j] += r; im[j] += i;
        }
      }
    }
    for (let i = 1; i < bytes.length; i++) {
      const mag = Math.sqrt(re[i] ** 2 + im[i] ** 2) / N;
      smooth[i] = .5 * (smooth[i] + mag);
      bytes[i] = Math.floor((20 * Math.log10(smooth[i]) + 90) * 255 / 70);
    }
    for (let b = 0; b < bins.length; b++) {
      const [lo, hi] = bins[b];
      let sum = 0;
      for (let i = lo; i < hi; i++) sum += bytes[i];
      out[frame * bins.length + b] = Math.round(sum / (hi - lo));
    }
  }
  // Send 480 bytes per second of music across the bridge, never the PCM.
  let binary = '';
  for (let i = 0; i < out.length; i += 8192) binary += String.fromCharCode(...out.subarray(i, i + 8192));
  return btoa(binary);
}
