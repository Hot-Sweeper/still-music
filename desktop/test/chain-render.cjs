// Electron main for no-duck.test.mjs: opens chain-render.html with no window
// and no GPU, runs each case from argv, writes the answers to stdout as JSON.
const { app, BrowserWindow } = require('electron');
const path = require('node:path');
const cases = JSON.parse(process.argv.at(-1));
app.disableHardwareAcceleration();
app.whenReady().then(async () => {
  let out;
  try {
    const w = new BrowserWindow({ show: false, webPreferences: { offscreen: true, backgroundThrottling: false } });
    await w.loadFile(path.join(__dirname, 'chain-render.html'));
    await w.webContents.executeJavaScript('new Promise((r) => { const t = () => (window.ready ? r() : setTimeout(t, 20)); t(); })');
    out = [];
    for (const c of cases) out.push(await w.webContents.executeJavaScript(`render(${JSON.stringify(c)})`));
  } catch (err) { out = { error: String(err?.stack || err) }; }
  process.stdout.write('RESULT ' + JSON.stringify(out) + '\n', () => app.exit(0));
});
