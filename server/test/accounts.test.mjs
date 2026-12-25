// A source's account carried from one device to the others through the home
// (SPEC.md, Accounts): the setting it lives in, its revision in /api/library,
// the owner-only fetch and forgetting it.
// Run: node --test server/test/
// Temp files go to STILL_MUSIC_TEST_DIR (default: the system temp folder).

import test from 'node:test';
import assert from 'node:assert/strict';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { checkManifest, accountKey, createPlugins } from '../plugins.mjs';
import { writeZip } from '../zip.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = process.env.STILL_MUSIC_TEST_DIR || os.tmpdir();
const quiet = { log() {}, warn() {}, error() {} };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const manifest = {
  id: 'org.example.tube', name: 'Tube', version: '1.0.0', description: 'Finds songs on Tube',
  author: 'Test', app: 'still-music', kind: 'music-source', entry: 'plugin.mjs', idPrefix: 'tb',
  capabilities: ['search'], permissions: { network: ['music.example.com'], programs: [] },
  settings: [
    { key: 'cookies', type: 'file', secret: true, title: 'Premium account', note: 'A cookies.txt' },
    { key: 'low', type: 'switch', default: true, title: 'Gentle' },
  ],
};
// Reads its account at each use, like a plugin that hands it to a program.
const CODE = `
import fs from 'node:fs';
export default function (still) {
  return {
    async search() { return []; },
    async who() { return { pid: process.pid, cookies: still.settings.cookies ? fs.readFileSync(still.settings.cookies, 'utf8') : null }; },
    async age() { throw Object.assign(new Error('Age-restricted: needs a signed-in account'), { code: 'needs-account' }); },
  };
}`;
const pack = (m = manifest) => writeZip([
  { name: 'still-plugin.json', data: Buffer.from(JSON.stringify(m)) },
  { name: 'plugin.mjs', data: Buffer.from(CODE) },
]);
const JAR = '# Netscape HTTP Cookie File\n.example.com\tTRUE\t/\tTRUE\t2000000000\tSID\tfirst\n';
const JAR2 = JAR.replace('first', 'second');

async function tempDir(name) {
  const dir = path.join(ROOT, `still-accounts-test-${name}-${process.pid}-${Date.now()}`);
  await fsp.mkdir(dir, { recursive: true });
  return dir;
}

test('the account setting: marked, or the old secret cookies file', () => {
  assert.equal(accountKey(checkManifest(manifest, 'still-music')), 'cookies');
  const marked = checkManifest({ ...manifest, settings: [{ key: 'jar', type: 'file', account: true, title: 'Account' }, { key: 'cookies', type: 'file', secret: true, title: 'Other' }] }, 'still-music');
  assert.equal(accountKey(marked), 'jar');
  assert.equal(marked.settings[0].account, true);
  // Only a file can be an account; a plain cookies text or a non-secret file is not.
  assert.equal(accountKey(checkManifest({ ...manifest, settings: [{ key: 'cookies', type: 'text', title: 'A' }] }, 'still-music')), null);
  assert.equal(accountKey(checkManifest({ ...manifest, settings: [{ key: 'cookies', type: 'file', title: 'A' }] }, 'still-music')), null);
  assert.equal(checkManifest({ ...manifest, settings: [{ key: 'x', type: 'text', account: true, title: 'A' }] }, 'still-music').settings[0].account, undefined);
});

test('host: an account sent again keeps the plugin running, moves its rev, and clearing it removes the file', { timeout: 30000 }, async (t) => {
  const data = await tempDir('host');
  const plugins = await createPlugins({ data, log: quiet });
  t.after(async () => { await plugins.close(); await fsp.rm(data, { recursive: true, force: true }); });

  await plugins.install(await plugins.fetchInto(pack()));
  assert.deepEqual(plugins.accounts(), {});
  assert.equal(plugins.entryOf('org.example.tube').accountKey, 'cookies');
  assert.equal(plugins.entryOf('org.example.tube').account, null);

  await plugins.putFile('org.example.tube', 'cookies', Buffer.from(JAR));
  const first = plugins.accounts()['org.example.tube'];
  assert.ok(first.rev > 0);
  assert.equal(first.prefix, 'tb');
  const file = path.join(plugins.paths.data('org.example.tube'), 'files', 'cookies');
  assert.equal((await fsp.stat(file)).mode & 0o777, 0o600);
  // Secrets never come back in the plugin's entry, only that they are set.
  assert.deepEqual(plugins.entryOf('org.example.tube').values.cookies, { set: true });
  const a = await plugins.call('org.example.tube', 'who');
  assert.equal(a.cookies, JAR);

  // Refreshed: same place, new words, new rev, the same process (nothing it does is cut off).
  await plugins.putFile('org.example.tube', 'cookies', Buffer.from(JAR2));
  const second = plugins.accounts()['org.example.tube'];
  assert.ok(second.rev > first.rev);
  const b = await plugins.call('org.example.tube', 'who');
  assert.equal(b.pid, a.pid);
  assert.equal(b.cookies, JAR2);
  assert.equal((await plugins.readAccount('org.example.tube')).cookies, JAR2);

  // Other settings leave the account's rev alone.
  await plugins.setValues('org.example.tube', { low: false });
  assert.equal(plugins.accounts()['org.example.tube'].rev, second.rev);

  await plugins.setEnabled('org.example.tube', false);
  assert.deepEqual(plugins.accounts(), {});
  await assert.rejects(plugins.readAccount('org.example.tube'), (e) => e.status === 404);
  await plugins.setEnabled('org.example.tube', true);
  assert.equal(plugins.accounts()['org.example.tube'].rev, second.rev);

  // Cleared: gone from the list, its file deleted, nothing to fetch.
  await plugins.setValues('org.example.tube', { cookies: null });
  assert.deepEqual(plugins.accounts(), {});
  await assert.rejects(fsp.access(file));
  await assert.rejects(plugins.readAccount('org.example.tube'), (e) => e.status === 404);
});

test('host: whether the account still works, asked of its service, goes into accounts (stale state)', { timeout: 30000 }, async (t) => {
  const data = await tempDir('stale');
  const asked = [];
  let answer = { account: true, premium: true };
  const plugins = await createPlugins({ data, log: quiet, checkAccount: async (m, text) => { asked.push(text); return answer; } });
  t.after(async () => { await plugins.close(); await fsp.rm(data, { recursive: true, force: true }); });
  const id = 'org.example.tube';
  await plugins.install(await plugins.fetchInto(pack()));
  // No account: nothing to ask, nothing to say.
  assert.equal(await plugins.checkAccount(id), null);
  assert.equal(asked.length, 0);

  await plugins.putFile(id, 'cookies', Buffer.from(JAR));
  // Not asked yet: nothing known, so nothing said.
  assert.equal(plugins.accounts()[id].state, undefined);
  await plugins.checkAccount(id);
  assert.deepEqual(asked, [JAR]);
  assert.equal(plugins.accounts()[id].state, 'signed-in');
  assert.equal(plugins.accounts()[id].premium, true);
  assert.ok(plugins.accounts()[id].checked > 0);
  assert.equal(plugins.entryOf(id).account.state, 'signed-in');

  // The same account is asked at most once in five minutes.
  answer = { account: false, premium: false };
  await plugins.checkAccount(id);
  assert.equal(asked.length, 1);
  assert.equal(plugins.accounts()[id].state, 'signed-in');

  // A new account forgets what was known and is asked again at once.
  await plugins.putFile(id, 'cookies', Buffer.from(JAR2));
  assert.equal(plugins.accounts()[id].state, undefined);
  await plugins.checkAccount(id);
  assert.equal(asked.length, 2);
  assert.equal(plugins.accounts()[id].state, 'signed-out');
  assert.equal(plugins.accounts()[id].premium, undefined);

  // A song that needs an account fails while one is set: the new one is asked right then.
  answer = { account: true, premium: false };
  await plugins.putFile(id, 'cookies', Buffer.from(JAR));
  await assert.rejects(plugins.call(id, 'age'), (e) => e.code === 'needs-account');
  await plugins.checkAccount(id);
  assert.equal(asked.length, 3);
  assert.equal(plugins.accounts()[id].state, 'signed-in');
  assert.equal(plugins.accounts()[id].premium, false);

  // A service that cannot be asked (offline) leaves the last answer as it was.
  const offline = await tempDir('stale-offline');
  const flaky = await createPlugins({ data: offline, log: quiet, checkAccount: async () => { throw new Error('offline'); } });
  t.after(async () => { await flaky.close(); await fsp.rm(offline, { recursive: true, force: true }); });
  await flaky.install(await flaky.fetchInto(pack()));
  await flaky.putFile(id, 'cookies', Buffer.from(JAR));
  await flaky.checkAccount(id);
  assert.equal(flaky.accounts()[id].state, undefined);
});

/* --------------------------------------------------------- through the home */

const freePort = () => new Promise((ok) => { const s = net.createServer().listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => ok(port)); }); });

async function startHome(t) {
  const dir = await tempDir('home');
  const music = path.join(dir, 'music');
  await fsp.mkdir(music, { recursive: true });
  const port = await freePort();
  const child = spawn(process.execPath, [path.join(HERE, '..', 'home.mjs')], {
    env: { ...process.env, STILL_MUSIC_DATA: path.join(dir, 'data'), STILL_MUSIC_LIBRARY: music, STILL_MUSIC_PORT: String(port), STILL_MUSIC_NAME: 'Test home', STILL_MUSIC_OWNER: 'owner@example.com', STILL_MUSIC_MODELS: path.join(dir, 'models') },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let out = '';
  child.stdout.on('data', (b) => { out += b; });
  child.stderr.on('data', (b) => { out += b; });
  t.after(async () => { child.kill('SIGTERM'); await new Promise((r) => child.once('exit', r)); await fsp.rm(dir, { recursive: true, force: true }); });
  const base = `http://127.0.0.1:${port}`;
  for (let i = 0; i < 100; i++) {
    if (await fetch(`${base}/api/hello`).then((r) => r.ok, () => false)) return { base, log: () => out };
    await sleep(100);
  }
  throw new Error(`the home did not start: ${out}`);
}

test('home: devices learn of the account in /api/library and fetch it with their token only', { timeout: 60000 }, async (t) => {
  const { base } = await startHome(t);
  const { token } = await (await fetch(`${base}/api/pair`, { method: 'POST', body: JSON.stringify({ device: 'Pixel' }) })).json();
  const auth = { authorization: `Bearer ${token}` };
  const lib = async () => (await (await fetch(`${base}/api/library`, { headers: auth })).json()).accounts;

  const added = await fetch(`${base}/api/plugins/install`, { method: 'POST', headers: { ...auth, 'content-type': 'application/octet-stream' }, body: pack() });
  assert.equal(added.status, 201);
  assert.deepEqual(await lib(), {});
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: auth })).status, 404);

  // What the desktop does when it shares the Still browser's sign-in.
  const put = await fetch(`${base}/api/plugins/org.example.tube/files/cookies`, { method: 'PUT', headers: auth, body: JAR });
  assert.equal(put.status, 200);
  const one = (await lib())['org.example.tube'];
  assert.ok(one.rev > 0);
  assert.equal(one.prefix, 'tb');

  const got = await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: auth });
  assert.equal(got.status, 200);
  assert.equal(got.headers.get('cache-control'), 'no-store');
  const body = await got.json();
  assert.equal(body.cookies, JAR);
  assert.equal(body.rev, one.rev);
  assert.equal(body.key, 'cookies');

  // No token, a wrong token, someone else's login, plain http through a proxy: nothing.
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`)).status, 401);
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: { authorization: 'Bearer nope' } })).status, 401);
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: { ...auth, 'tailscale-user-login': 'someone@example.com' } })).status, 403);
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: { ...auth, 'x-forwarded-for': '100.64.0.9' } })).status, 403);
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: { ...auth, 'tailscale-user-login': 'owner@example.com', 'x-forwarded-proto': 'http' } })).status, 403);
  // The owner through tailscale serve's https.
  const viaTls = await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: { ...auth, 'tailscale-user-login': 'owner@example.com', 'x-forwarded-proto': 'https' } });
  assert.equal(viaTls.status, 200);
  // The plugin's entry still never shows it.
  const entry = (await (await fetch(`${base}/api/plugins/org.example.tube`, { headers: auth })).json()).plugin;
  assert.deepEqual(entry.values.cookies, { set: true });
  assert.ok(!JSON.stringify(entry).includes('first'));

  // Refreshed: the rev moves, so phones fetch it again.
  await fetch(`${base}/api/plugins/org.example.tube/files/cookies`, { method: 'PUT', headers: auth, body: JAR2 });
  const two = (await lib())['org.example.tube'];
  assert.ok(two.rev > one.rev);
  assert.equal((await (await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: auth })).json()).cookies, JAR2);

  // Removed at home: gone from the library, so phones forget it.
  const cleared = await fetch(`${base}/api/plugins/org.example.tube/settings`, { method: 'PUT', headers: { ...auth, 'content-type': 'application/json' }, body: JSON.stringify({ values: { cookies: null } }) });
  assert.equal(cleared.status, 200);
  assert.deepEqual(await lib(), {});
  assert.equal((await fetch(`${base}/api/plugins/org.example.tube/account`, { headers: auth })).status, 404);

  // And with the plugin removed too.
  await fetch(`${base}/api/plugins/org.example.tube/files/cookies`, { method: 'PUT', headers: auth, body: JAR });
  assert.ok((await lib())['org.example.tube']);
  await fetch(`${base}/api/plugins/org.example.tube`, { method: 'DELETE', headers: auth });
  assert.deepEqual(await lib(), {});
});

test('extensions: static color package and a paired, pinned saved sound provider', async t => {
  const { base } = await startHome(t);
  const { token } = await (await fetch(base + '/api/pair', {method:'POST', body:JSON.stringify({device:'Phone'})})).json();
  const headers = {authorization:'Bearer ' + token};
  const api = base + '/api/plugins';
  async function install(manifest, code) {
    const files = [{name:'still-plugin.json',data:Buffer.from(JSON.stringify(manifest))}];
    if (code) files.push({name:'plugin.mjs',data:Buffer.from(code)});
    const result = await fetch(api + '/install', {method:'POST', headers:{...headers,'content-type':'application/octet-stream'},body:writeZip(files)});
    assert.equal(result.status,201,await result.text());
    return (await (await fetch(api + '/' + manifest.id,{headers})).json()).plugin;
  }
  const m = {id:'test.colors',app:'still-music',kind:'music-extension',name:'Colors',description:'Test',author:'Test',version:'1.0.0',capabilities:['theme'],
    theme:{oled:{canvas:'#000000',surface:'#111111',text:'#ffffff',muted:'#aaaaaa',accent:'#ffccff'}}};
  assert.throws(() => checkManifest({...m,entry:'plugin.mjs'}),/no code/);
  assert.throws(() => checkManifest({...m,permissions:{network:['example.com']}}),/no code/);
  const colors = await install(m);
  assert.deepEqual(colors.theme,m.theme);
  assert.equal(colors.state,'running');
  const p = await install({...m,id:'test.sounds',capabilities:['context'],theme:undefined,entry:'plugin.mjs'},
    'export default () => ({context(args) {return {sounds:[{title:JSON.stringify(args),artist:"A",secret:"ignored"}]}}})');
  const post = (item,sha256) => fetch(api+'/'+item.id+'/context',{method:'POST',headers,body:JSON.stringify({sha256,history:['private']})});
  assert.equal((await post(colors,colors.sha256)).status,404);
  assert.equal((await post(p,'wrong')).status,409);
  assert.deepEqual(await (await post(p,p.sha256)).json(),{sounds:[{title:'{"limit":200}',artist:'A'}]});
  await fetch(api+'/'+p.id,{method:'PUT',headers,body:JSON.stringify({enabled:false})});
  assert.equal((await post(p,p.sha256)).status,404);
});
