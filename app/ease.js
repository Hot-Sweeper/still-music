/** One of Still's curves (a CSS cubic-bezier, e.g. --still-ease), as a function of time 0..1. */
export function easeOf(css) {
  const [x1, y1, x2, y2] = (css.match(/[\d.]+/g) || [.16, 1, .3, 1]).map(Number);
  const at = (a, b, t) => 3 * a * t * (1 - t) ** 2 + 3 * b * t * t * (1 - t) + t ** 3;
  return (x) => { let lo = 0, hi = 1; for (let i = 0; i < 24; i++) { const m = (lo + hi) / 2; if (at(x1, x2, m) < x) lo = m; else hi = m; } return at(y1, y2, (lo + hi) / 2); };
}
