import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import { startHome } from './home-fixture.mjs';

/** A request with its own Host and Origin, as a browser sends them (fetch cannot set Host). */
function ask(base, route, { method = 'GET', host, origin, token, body } = {}) {
  const u = new URL(base + route);
  return new Promise((ok, fail) => {
    const req = http.request({ hostname: u.hostname, port: u.port, path: u.pathname + u.search, method, headers: {
      ...(host ? { host } : {}), ...(origin ? { origin } : {}), ...(token ? { authorization: `Bearer ${token}` } : {}),
      ...(body ? { 'content-type': 'application/json' } : {}),
    } }, (res) => {
      let text = '';
      res.on('data', (c) => { text += c; });
      res.on('end', () => ok({ status: res.statusCode, text }));
    });
    req.on('error', fail);
    req.end(body ? JSON.stringify(body) : undefined);
  });
}

const empty = async (music, data) => {
  await fs.mkdir(data);
  await fs.writeFile(path.join(data, 'library.json'), JSON.stringify({ tracks: {} }));
};

// DNS rebinding: a page on the home's own machine whose name now points at 127.0.0.1 reaches the
// home as "this machine", with an Origin that matches its own Host. It must get nothing: no pairing,
// no library, not even the hello.
test('a page whose own name points at this machine cannot pair or read', async (t) => {
  const { base } = await startHome(t, empty);
  const port = new URL(base).port;
  const evil = `rebind.example.com:${port}`;
  const pair = await ask(base, '/api/pair', { method: 'POST', host: evil, origin: `http://${evil}`, body: { device: 'page' } });
  assert.equal(pair.status, 403);
  assert.ok(!pair.text.includes('token'));
  assert.equal((await ask(base, '/api/hello', { host: evil, origin: `http://${evil}` })).status, 403);
  // A token the page somehow has does not help either.
  const token = JSON.parse((await ask(base, '/api/pair', { method: 'POST', body: { device: 'real' } })).text).token;
  assert.equal((await ask(base, '/api/library', { host: evil, token })).status, 403);
  assert.equal((await ask(base, '/', { host: evil })).status, 403);
});

test('this machine, its tailnet name and plain addresses still get in', async (t) => {
  const { base } = await startHome(t, empty);
  const port = new URL(base).port;
  for (const host of [`127.0.0.1:${port}`, `localhost:${port}`, `[::1]:${port}`, 'ares.tail1234.ts.net:4747', 'ARES.TAIL1234.TS.NET', `10.0.2.2:${port}`, '100.101.102.103']) {
    const r = await ask(base, '/api/hello', { host });
    assert.equal(r.status, 200, host);
  }
  // The app pairs through tailscale serve with the tailnet name and no Origin.
  const pair = await ask(base, '/api/pair', { method: 'POST', host: 'ares.tail1234.ts.net:4747', body: { device: 'Pixel' } });
  assert.equal(pair.status, 200);
  assert.ok(JSON.parse(pair.text).token);
});

// /api/hello answers any page (CORS), so it names no Tailscale login.
test('hello names the home, not its owner', async (t) => {
  const { base } = await startHome(t, empty);
  const hello = await (await fetch(base + '/api/hello')).json();
  assert.equal(hello.app, 'still-music-home');
  assert.equal(hello.you, undefined);
  assert.ok(!JSON.stringify(hello).includes('this machine'));
});

// Disconnect on a device: its token stops working at home, other devices keep theirs.
test('a device can give its token back', async (t) => {
  const { base } = await startHome(t, empty);
  const pair = async (device) => (await (await fetch(base + '/api/pair', { method: 'POST', body: JSON.stringify({ device }) })).json()).token;
  const phone = await pair('Pixel'), desk = await pair('Studio');
  const library = (token) => fetch(base + '/api/library', { headers: { authorization: `Bearer ${token}` } }).then((r) => r.status);
  assert.equal(await library(phone), 200);
  const gone = await fetch(base + '/api/pair', { method: 'DELETE', headers: { authorization: `Bearer ${phone}` } });
  assert.equal(gone.status, 200);
  assert.equal(await library(phone), 401);
  assert.equal(await library(desk), 200);
  // Without a token there is nothing to give back.
  assert.equal((await fetch(base + '/api/pair', { method: 'DELETE' })).status, 401);
});
