// The desktop's bar follower (app/app.js, vizFrame, "the bars") on a fixed run of band
// levels, for LiveLevelsMathTest.followsTheDesktopFrameForFrame: the playing bars' bass
// (band 0) and the mark's first bar (band 3), five places. The last two frames are
// paused. Run: node android/tools/livebars-reference.mjs
const seq = [0.2, 0.8, 0.8, 0.1, 0.5, 0, 0, 0.9, 0.9, 0.9, 0.3, 0.6];
const bands = [0, 3];
const lv = bands.map((b) => (b >= 3 ? 1 : 0)), peak = bands.map(() => 0.25), floor = bands.map(() => 0.6);
const out = bands.map(() => []);
let velocity = 0;
seq.forEach((v, n) => {
  const playing = n < 10;
  bands.forEach((b, k) => {
    // From here to the end of the step, as vizFrame has it.
    let target = b >= 3 ? 1 : 0;
    if (playing) {
      floor[k] = floor[k] * .95 + v * .05;
      peak[k] = Math.max(v, peak[k] * .985, floor[k] + .06);
      const base = floor[k] * .9;
      target = Math.min(1, Math.max(0, (v - base) / (peak[k] - base)) ** 1.3);
    }
    const cur = lv[k];
    if (!playing && b >= 3) {
      velocity += (-26 * velocity - 169 * (cur - target)) / 60;
      lv[k] = cur + velocity / 60;
    } else lv[k] = cur + (target - cur) * (target > cur ? .55 : .14);
    out[k].push(lv[k].toFixed(5));
  });
});
console.log('bar ', out[0].join(', '));
console.log('mark', out[1].join(', '));
