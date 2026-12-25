// Zip files for plugins (.stillplugin): read and written with Node's own zlib,
// no dependencies. Only what a plugin folder needs: stored or deflated files,
// no encryption, no zip64. Reading refuses anything that could land outside the
// folder it is unpacked into (absolute paths, "..", drive letters, links) and
// anything too big, so a hostile file cannot fill the disk.

import zlib from 'node:zlib';

const LIMITS = { files: 1000, bytes: 64 * 1024 * 1024 };

/** [{ name, data }] → a zip Buffer. Names use "/" and are relative. */
export function writeZip(files) {
  const locals = [], centrals = [];
  let offset = 0;
  const time = dosTime(new Date());
  for (const f of files) {
    const name = Buffer.from(f.name.replace(/\\/g, '/'), 'utf8');
    const raw = Buffer.isBuffer(f.data) ? f.data : Buffer.from(f.data);
    const packed = zlib.deflateRawSync(raw, { level: 9 });
    const useDeflate = packed.length < raw.length;
    const body = useDeflate ? packed : raw;
    const crc = zlib.crc32(raw) >>> 0;
    const head = Buffer.alloc(30);
    head.writeUInt32LE(0x04034b50, 0);
    head.writeUInt16LE(20, 4);
    head.writeUInt16LE(0x0800, 6); // names are UTF-8
    head.writeUInt16LE(useDeflate ? 8 : 0, 8);
    head.writeUInt16LE(time.time, 10);
    head.writeUInt16LE(time.date, 12);
    head.writeUInt32LE(crc, 14);
    head.writeUInt32LE(body.length, 18);
    head.writeUInt32LE(raw.length, 22);
    head.writeUInt16LE(name.length, 26);
    head.writeUInt16LE(0, 28);
    locals.push(head, name, body);
    const c = Buffer.alloc(46);
    c.writeUInt32LE(0x02014b50, 0);
    c.writeUInt16LE(0x031e, 4); // made by: unix, 3.0
    c.writeUInt16LE(20, 6);
    c.writeUInt16LE(0x0800, 8);
    c.writeUInt16LE(useDeflate ? 8 : 0, 10);
    c.writeUInt16LE(time.time, 12);
    c.writeUInt16LE(time.date, 14);
    c.writeUInt32LE(crc, 16);
    c.writeUInt32LE(body.length, 20);
    c.writeUInt32LE(raw.length, 24);
    c.writeUInt16LE(name.length, 28);
    c.writeUInt32LE((0o100644 << 16) >>> 0, 38); // a plain file, rw-r--r--
    c.writeUInt32LE(offset, 42);
    centrals.push(c, name);
    offset += head.length + name.length + body.length;
  }
  const central = Buffer.concat(centrals);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(files.length, 8);
  end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(central.length, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, central, end]);
}

function dosTime(d) {
  return {
    time: (d.getHours() << 11) | (d.getMinutes() << 5) | Math.floor(d.getSeconds() / 2),
    date: ((Math.max(1980, d.getFullYear()) - 1980) << 9) | ((d.getMonth() + 1) << 5) | d.getDate(),
  };
}

/** A safe relative path inside the folder, or null. */
export function safeName(name) {
  const n = String(name).replace(/\\/g, '/');
  if (!n || n.startsWith('/') || /^[a-zA-Z]:/.test(n) || n.includes('\0')) return null;
  const parts = n.split('/').filter((p) => p !== '' && p !== '.');
  if (!parts.length || parts.some((p) => p === '..')) return null;
  return parts.join('/');
}

/** A zip Buffer → [{ name, data }] (folders left out). Throws on anything unsafe. */
export function readZip(buf, limits = LIMITS) {
  let at = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 22 - 65535); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { at = i; break; }
  }
  if (at < 0) throw new Error('This is not a plugin file (no zip directory).');
  const count = buf.readUInt16LE(at + 10);
  let p = buf.readUInt32LE(at + 16);
  if (count > limits.files) throw new Error('This plugin has too many files.');
  const out = [];
  let total = 0;
  for (let k = 0; k < count; k++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error('This plugin file is damaged.');
    const flags = buf.readUInt16LE(p + 8);
    const method = buf.readUInt16LE(p + 10);
    const crc = buf.readUInt32LE(p + 16);
    const csize = buf.readUInt32LE(p + 20);
    const size = buf.readUInt32LE(p + 24);
    const nlen = buf.readUInt16LE(p + 28), xlen = buf.readUInt16LE(p + 30), clen = buf.readUInt16LE(p + 32);
    const attr = buf.readUInt32LE(p + 38) >>> 16;
    const local = buf.readUInt32LE(p + 42);
    const rawName = buf.subarray(p + 46, p + 46 + nlen).toString('utf8');
    p += 46 + nlen + xlen + clen;
    if (rawName.endsWith('/')) continue; // a folder
    if (flags & 1) throw new Error('Encrypted plugin files are not supported.');
    if ((attr & 0o170000) === 0o120000) throw new Error('Plugins cannot contain links.');
    const name = safeName(rawName);
    if (!name) throw new Error(`Unsafe path in the plugin file: ${rawName}`);
    total += size;
    if (total > limits.bytes) throw new Error('This plugin is too big.');
    if (buf.readUInt32LE(local) !== 0x04034b50) throw new Error('This plugin file is damaged.');
    const start = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28);
    const body = buf.subarray(start, start + csize);
    let data;
    if (method === 0) data = Buffer.from(body);
    else if (method === 8) data = zlib.inflateRawSync(body, { maxOutputLength: Math.max(1, size) });
    else throw new Error('This plugin file uses a packing it cannot read.');
    if (data.length !== size || (zlib.crc32(data) >>> 0) !== crc) throw new Error('This plugin file is damaged.');
    out.push({ name, data });
  }
  return out;
}
