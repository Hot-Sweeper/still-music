// Theme before first paint (index.html loads this ahead of its styles): the saved choice, else OLED.
// System follows the computer's light or dark (never OLED).
try {
  const c = localStorage.getItem('still-theme') || 'oled';
  const th = c === 'system' ? (matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark') : c;
  // data-still-theme drives the shared tokens (vendor/still/still-tokens.css).
  document.documentElement.dataset.theme = document.documentElement.dataset.stillTheme = th;
} catch {}
