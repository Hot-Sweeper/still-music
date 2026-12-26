// A home's place on the person's own tailnet: is Tailscale there, and `tailscale serve` for the home's port,
// so their other devices reach it at https://<this computer>.<tailnet>.ts.net:<port>. Used by the desktop
// app when it is the home itself (desktop/home-host.js) and by the server's setup (server/setup.sh).
//
//   node server/tailnet.mjs            shares the home and shows the code a phone scans
//   node server/tailnet.mjs --status   only says how things stand, as JSON
import { execFile, spawn } from 'node:child_process';
import { realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const TAILSCALE = process.env.STILL_MUSIC_TAILSCALE || (process.platform === 'win32' ? 'C:\\Program Files\\Tailscale\\tailscale.exe' : 'tailscale');
const ask = (args, timeout = 8000) => new Promise((res) => execFile(TAILSCALE, args, { timeout, windowsHide: true, maxBuffer: 32e6 }, (err, out) => res(err && !out ? null : out)));
const parsed = (text) => { try { return JSON.parse(text); } catch { return null; } };

/** How Tailscale stands here: `state` is 'ready', 'none' (not installed, or not running), 'login' (nobody signed in) or 'off'. */
export async function status() {
  const st = parsed(await ask(['status', '--json']));
  if (!st) return { state: 'none' };
  if (/NeedsLogin|NeedsMachineAuth|NoState/.test(st.BackendState)) return { state: 'login', url: st.AuthURL || '' };
  if (st.BackendState !== 'Running') return { state: 'off' };
  return { state: 'ready', name: (st.Self?.DNSName || '').replace(/\.$/, ''), login: st.User?.[st.Self?.UserID]?.LoginName || '' };
}

/** What `tailscale serve` has at this port: null, or where it leads. */
async function servedAt(name, port) {
  const web = parsed(await ask(['serve', 'status', '--json']))?.Web || {};
  return web[`${name}:${port}`]?.Handlers?.['/']?.Proxy ?? (web[`${name}:${port}`] ? 'something else' : null);
}
const ours = (proxy, port) => new RegExp(`^(https?://)?(127\\.0\\.0\\.1|localhost):${port}/?$`).test(proxy || '');

/**
 * Shares the home on the tailnet and answers { url } (https, for every device of the same login), or
 * { trouble } with what stands in the way: 'none', 'login', 'off' as in status(); 'https' (the tailnet
 * has HTTPS or Serve switched off: `url` is Tailscale's own page for it), 'rights' (Linux: this user may
 * not, `run` is the command that allows it once), 'taken' (something else has the port), 'other' with `said`.
 */
export async function share(port, { wait = 20000 } = {}) {
  const st = await status();
  if (st.state !== 'ready') return { trouble: st.state, url: st.url };
  if (!st.name) return { trouble: 'https', url: 'https://login.tailscale.com/admin/dns' };
  const url = `https://${st.name}:${port}`;
  const now = await servedAt(st.name, port);
  if (ours(now, port)) return { url, login: st.login };
  if (now) return { trouble: 'taken', port };
  const said = await new Promise((res) => {
    // Where Serve is not switched on yet the command shows an address and waits there: that is an answer too.
    let text = '';
    const p = spawn(TAILSCALE, ['serve', '--bg', `--https=${port}`, `http://127.0.0.1:${port}`], { stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
    const end = (code) => { clearTimeout(timer); res({ code, text }); };
    const timer = setTimeout(() => { p.kill(); end(null); }, wait);
    const hear = (b) => { text += b; if (/https:\/\/login\.tailscale\.com\/\S+/.test(text)) { p.kill(); end(null); } };
    p.stdout.on('data', hear);
    p.stderr.on('data', hear);
    p.on('error', (err) => { text += err.message; end(1); });
    p.on('exit', end);
  });
  if (said.code === 0 && ours(await servedAt(st.name, port), port)) return { url, login: st.login };
  const page = said.text.match(/https:\/\/login\.tailscale\.com\/\S+/)?.[0];
  if (page || /https (is |must be )?(not |dis)?enabled|enable https/i.test(said.text)) return { trouble: 'https', url: page || 'https://login.tailscale.com/admin/dns' };
  if (/access denied|permission denied|operator|must be root/i.test(said.text)) return { trouble: 'rights', run: 'sudo tailscale set --operator=$USER' };
  return { trouble: 'other', said: said.text.trim().split('\n')[0].slice(0, 200) };
}

/** Takes the home off the tailnet again; anything else served there stays. */
export async function unshare(port) {
  const st = await status();
  if (st.state === 'ready' && ours(await servedAt(st.name, port), port)) await ask(['serve', `--https=${port}`, 'off']);
}

/** The page a phone opens from the code: the app to install, and the way into this home (server/download.html). */
export const joinPage = (url) => `${url}/app`;

const direct = () => { try { return realpathSync(process.argv[1]) === realpathSync(fileURLToPath(import.meta.url)); } catch { return false; } };
if (direct()) {
  if (process.argv.includes('--status')) console.log(JSON.stringify(await status()));
  else {
    const port = +process.env.STILL_MUSIC_PORT || 4747;
    const got = await share(port);
    if (got.url && !got.trouble) {
      const { qrText } = await import('../app/qr.js');
      console.log(`\n${qrText(joinPage(got.url))}\n\n  Phone: scan this with the camera. It needs Tailscale with the same login.\n  Computer: open Still Music, Settings, Your devices. It finds this home by itself.\n  Browser: ${got.url}\n`);
    } else {
      const why = {
        none: 'Tailscale is not running here. Get it from https://tailscale.com/download, then sign in with: tailscale up',
        login: `Sign in to Tailscale first: ${got.url || 'tailscale up'}`,
        off: 'Tailscale is switched off here. Switch it on with: tailscale up',
        https: `Tailscale needs HTTPS switched on once for your network. Open this, then try again: ${got.url}`,
        rights: `This user may not change Tailscale here. Allow it once, then try again: ${got.run}`,
        taken: `Something else already uses port ${port} on your Tailscale address (tailscale serve status).`,
        other: `Tailscale said: ${got.said}`,
      };
      console.error(why[got.trouble]);
      process.exitCode = 1;
    }
  }
}
