// Injected into the desktop page (test only): records the output after the handover gain (the
// analyser's pass-through) by exact context frame, through an AudioWorklet, and how context time
// maps to this machine's clock at the output (getOutputTimestamp). The home runs on this machine,
// so its clock is Date.now() here.
(() => {
  if (window.__tap) return 'again';
  const T = window.__tap = { maps: [], els: [] };
  const N = 48000 * 12;
  const code = `registerProcessor('rig-tap', class extends AudioWorkletProcessor {
    constructor() { super(); this.L = new Float32Array(1024); this.R = new Float32Array(1024); this.n = 0; this.f0 = 0; }
    process(ins) {
      const x = ins[0];
      if (this.n === 0) this.f0 = currentFrame;
      const l = x[0] || new Float32Array(128), r = x[1] || l;
      this.L.set(l, this.n); this.R.set(r, this.n); this.n += 128;
      if (this.n === 1024) { this.port.postMessage([this.f0, this.L.slice(), this.R.slice()]); this.n = 0; }
      return true;
    }
  });`;
  const attach = async () => {
    const ch = window.__chain, ctx = ch?.context, an = ch?.analyser;
    if (!ctx || !an) return setTimeout(attach, 20);
    const sr = T.sr = ctx.sampleRate;
    await ctx.audioWorklet.addModule(URL.createObjectURL(new Blob([code], { type: 'text/javascript' })));
    const node = new AudioWorkletNode(ctx, 'rig-tap', { numberOfInputs: 1, numberOfOutputs: 1, channelCount: 2, channelCountMode: 'explicit' });
    const sink = ctx.createGain(); sink.gain.value = 0; node.connect(sink); sink.connect(ctx.destination);
    an.connect(node);
    T.ring = [new Float32Array(N), new Float32Array(N)];
    T.have = new Uint32Array(N);
    T.last = 0;
    node.port.onmessage = ({ data: [f0, L, R] }) => {
      for (let i = 0; i < L.length; i++) { const k = (f0 + i) % N; T.ring[0][k] = L[i]; T.ring[1][k] = R[i]; T.have[k] = f0 + i + 1; }
      T.last = Math.max(T.last, f0 + L.length);
    };
    setInterval(() => {
      const c = ctx.currentTime, ts = ctx.getOutputTimestamp(), pn = performance.now(), dn = Date.now();
      if (ts.contextTime > 0) T.maps.push([c, dn - pn + ts.performanceTime - ts.contextTime * 1000, ctx.outputLatency, ctx.baseLatency]);
      if (T.maps.length > 5000) T.maps.splice(0, 1000);
      const el = window.__decks.find((x) => !x.paused);
      if (el) T.els.push([Math.round(c * sr), el.currentTime, pn, c]);
      if (T.els.length > 4000) T.els.splice(0, 1000);
    }, 8);
    T.dump = (secs) => {
      const n = Math.min(N, Math.round(secs * sr)), from = T.last - n;
      const L = new Float32Array(n), R = new Float32Array(n);
      let miss = 0;
      const holes = [];
      for (let i = Math.max(0, -from); i < n; i++) {
        const k = (from + i) % N;
        if (T.have[k] !== from + i + 1) {
          // A skipped worklet block is unknown, never an old ring sample.
          if (holes.at(-1)?.[1] === i) holes.at(-1)[1]++;
          else holes.push([i, i + 1]);
          miss++;
          continue;
        }
        L[i] = T.ring[0][k]; R[i] = T.ring[1][k];
      }
      const enc = (x) => { const u = new Uint8Array(x.buffer); let s = ''; for (let i = 0; i < u.length; i += 8192) s += String.fromCharCode.apply(null, u.subarray(i, i + 8192)); return btoa(s); };
      return { from, sr, miss, holes, L: enc(L), R: enc(R), maps: T.maps.slice(-800), els: T.els.filter((e) => e[0] > from) };
    };
  };
  attach();
  return 'ok';
})()
