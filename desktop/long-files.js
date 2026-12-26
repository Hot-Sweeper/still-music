// Songs whose path is longer than Windows takes in a file address (260 letters): the page asks for
// still-file://song/<path> and gets the file from here, in the parts the player asks for.
'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { Readable } = require('node:stream');

const SCHEME = 'still-file';
const TYPES = { mp3: 'audio/mpeg', flac: 'audio/flac', wav: 'audio/wav', m4a: 'audio/mp4', m4b: 'audio/mp4', aac: 'audio/aac', alac: 'audio/mp4', ogg: 'audio/ogg', oga: 'audio/ogg', opus: 'audio/ogg' };

/** `bytes=a-b` within a file of `size` bytes: [first, last], null for all of it, false for a part that is not there. */
function part(range, size) {
  const m = /^bytes=(\d*)-(\d*)$/.exec(range || '');
  if (!m || (!m[1] && !m[2])) return null;
  const from = m[1] ? +m[1] : Math.max(0, size - +m[2]);
  const to = m[1] && m[2] ? Math.min(+m[2], size - 1) : size - 1;
  return from <= to ? [from, to] : false;
}

async function answer(request, mayRead) {
  const file = decodeURIComponent(new URL(request.url).pathname.slice(1));
  if (!path.isAbsolute(file) || !mayRead(file)) return new Response(null, { status: 403 });
  let size;
  try { size = (await fs.promises.stat(file)).size; } catch { return new Response(null, { status: 404 }); }
  const want = part(request.headers.get('range'), size);
  if (want === false) return new Response(null, { status: 416, headers: { 'content-range': `bytes */${size}` } });
  const [start, end] = want || [0, size - 1];
  const headers = {
    'content-type': TYPES[path.extname(file).slice(1).toLowerCase()] || 'application/octet-stream',
    'content-length': String(end - start + 1), 'accept-ranges': 'bytes', 'access-control-allow-origin': '*',
    ...(want ? { 'content-range': `bytes ${start}-${end}/${size}` } : {}),
  };
  const body = request.method === 'HEAD' || !size ? null : Readable.toWeb(fs.createReadStream(file, { start, end }));
  return new Response(body, { status: want ? 206 : 200, headers });
}

/** Before the app is ready. */
function register(protocol) {
  protocol.registerSchemesAsPrivileged([{ scheme: SCHEME, privileges: { standard: true, secure: true, stream: true, supportFetchAPI: true, corsEnabled: true } }]);
}
/** Once it is ready. */
const serve = (protocol, mayRead) => protocol.handle(SCHEME, (request) => answer(request, mayRead));

module.exports = { register, serve, answer, part };
