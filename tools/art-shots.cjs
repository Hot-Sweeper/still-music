// Renders tools/art-gallery.html headless (Electron offscreen, no window) and writes each sheet as a
// JPEG. Usage: electron --ozone-platform=headless tools/art-shots.cjs <out dir> "<query string>"
// Run it with a test profile only (it sets its own userData under /dev/shm).
const { app, BrowserWindow } = require('electron');
const fs = require('fs'), path = require('path');
const [out, query = ''] = process.argv.slice(-2);
const profile = fs.mkdtempSync('/dev/shm/art-shots-');
app.setPath('userData', profile);
// Chromium's helpers still write into the profile after the main process ends, so a detached shell
// removes it a moment later
process.on('exit', () => {
  fs.rmSync(profile, { recursive: true, force: true });
  require('child_process').spawn('sh', ['-c', 'sleep 3; rm -rf "$0"', profile], { detached: true, stdio: 'ignore' }).unref();
});
app.whenReady().then(async () => {
  fs.mkdirSync(out, { recursive: true });
  const win = new BrowserWindow({ show: false, width: 1600, height: 1000, webPreferences: { offscreen: true, webSecurity: false } });
  win.webContents.on('console-message', (e) => { const m = e.message ?? arguments[2]; if (/ERROR|ms /.test(m)) console.log(m); });
  await win.loadURL('file://' + path.join(__dirname, 'art-gallery.html') + (query ? '?' + query : ''));
  const t0 = Date.now();
  while (!(await win.webContents.executeJavaScript('!!window.DONE'))) {
    if (Date.now() - t0 > 600000) { console.log('timeout'); break; }
    await new Promise((r) => setTimeout(r, 300));
  }
  const sheets = await win.webContents.executeJavaScript('window.SHEETS.map((s) => [s.name, s.canvas.toDataURL("image/jpeg", 0.86)])');
  for (const [name, url] of sheets) fs.writeFileSync(path.join(out, name + '.jpg'), Buffer.from(url.split(',')[1], 'base64'));
  const timing = await win.webContents.executeJavaScript('window.TIMING || null');
  if (timing) fs.writeFileSync(path.join(out, 'timing.json'), JSON.stringify(timing, null, 1));
  console.log('sheets', sheets.map((s) => s[0]).join(' '));
  fs.rmSync(app.getPath('userData'), { recursive: true, force: true });
  app.quit();
});
