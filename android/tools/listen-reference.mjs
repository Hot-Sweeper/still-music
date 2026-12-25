// What the computer hears, as the reference the phone must match
// (ListenParityTest). For each song: the left channel decoded at 48 kHz
// (<n>.f32), the clips app/sound.js cuts from it, and the vectors
// desktop/embed-worker.mjs makes of them, the very worker the desktop runs.
// Also the vibe words, search queries and names, their token ids and the
// models' input features, so a difference can be found where it starts.
//
//   node listen-reference.mjs <models dir> <out dir> <song> [<song> ...]
//
// The models dir is only read: transformers.js finds every file there.
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { Worker } from 'node:worker_threads';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '..', '..');
const [models, out, ...songs] = process.argv.slice(2);
fs.mkdirSync(out, { recursive: true });
const tf = await import(path.join(root, 'desktop/node_modules/@huggingface/transformers/src/transformers.js'));
tf.env.cacheDir = models;
tf.env.allowLocalModels = false;
const { VIBES, clapPrompt, gemmaPrompt, clipsOf, prepare, similar, radio, mixes, vibesOf, topVibes, byDescription } = await import(path.join(root, 'app/sound.js'));

const worker = new Worker(path.join(root, 'desktop/embed-worker.mjs'), { env: { ...process.env, STILL_MUSIC_MODELS: models } });
let next = 0;
const waiting = new Map();
worker.on('message', (m) => {
  if (m.kind !== 'result') return;
  const w = waiting.get(m.id); waiting.delete(m.id);
  m.error ? w.fail(new Error(m.error)) : w.ok(m.result);
});
const ask = (msg) => new Promise((ok, fail) => { const id = ++next; waiting.set(id, { ok, fail }); worker.postMessage({ ...msg, id }); });
const arr = (v) => Array.from(v, Number);
const writeF32 = (file, a) => fs.writeFileSync(path.join(out, file), Buffer.from(Float32Array.from(a).buffer));

const ref = { songs: [], texts: {} };
for (const [n, song] of songs.entries()) {
  // ffmpeg stands in for the browser's decoder: both sides start from these samples.
  const pcm = execFileSync('ffmpeg', ['-v', 'error', '-i', song, '-af', 'pan=mono|c0=c0', '-ar', '48000', '-f', 'f32le', '-'], { maxBuffer: 1 << 30 });
  const ch = new Float32Array(pcm.buffer, pcm.byteOffset, pcm.byteLength / 4).slice();
  fs.writeFileSync(path.join(out, `${n}.f32`), Buffer.from(ch.buffer));
  clipsOf.ctx = { decodeAudioData: async () => ({ getChannelData: () => ch }) };
  const clips = await clipsOf({ arrayBuffer: async () => null });
  const clap = await ask({ type: 'audio', windows: clips.clap });
  const eg = await ask({ type: 'gemmaAudio', pcm: clips.eg });
  ref.songs.push({ file: `${n}.f32`, name: path.basename(song), windows: clips.clap.length, egLength: clips.eg.length, clap: arr(clap), eg: arr(eg) });
  if (n === 0) {
    // The models' inputs for the first song: the first CLAP window and the EmbeddingGemma 2 clip.
    const cp = await tf.AutoProcessor.from_pretrained('Xenova/larger_clap_music_and_speech');
    const ci = await cp(clips.clap[0]);
    writeF32('clap-mel.f32', ci.input_features.data); ref.clapMelDims = ci.input_features.dims;
    const gp = await tf.AutoProcessor.from_pretrained('onnx-community/embeddinggemma-2-ONNX');
    const gi = await gp(null, null, [[clips.eg]]);
    writeF32('gemma-features.f32', gi.input_features.data); ref.gemmaDims = gi.input_features.dims;
    ref.gemmaMask = arr(gi.input_features_mask.data); ref.gemmaIds = arr(gi.input_ids.data);
  }
  console.log(`heard ${path.basename(song)}: ${clips.clap.length} windows, ${clips.eg.length} samples`);
}

const docs = ['title: Still Awake | text: Halden', 'title: Müde Straße 🌙 | text: Nächte, Café Ünder', 'title: none | text: song', 'title: 夜の街 | text: シティポップ, 2024', 'title: KPOP!!  ok | text: x'];
const queries = ['soft female vocals', 'kpop', 'dark synthwave for late nights', 'Straße'];
ref.texts.clapVibes = (await ask({ type: 'clapText', texts: VIBES.map(clapPrompt) })).map(arr);
ref.texts.gemmaVibes = (await ask({ type: 'gemma', texts: VIBES.map(gemmaPrompt), mode: 'query' })).map(arr);
ref.texts.clapQueries = await Promise.all(queries.map(async (q) => arr((await ask({ type: 'clapText', texts: [`${q} music`] }))[0])));
ref.texts.gemmaQueries = await Promise.all(queries.map(async (q) => arr((await ask({ type: 'gemma', texts: [q], mode: 'query' }))[0])));
ref.texts.docs = (await ask({ type: 'gemma', texts: docs, mode: 'doc' })).map(arr);
ref.texts.input = { vibes: VIBES, clapVibes: VIBES.map(clapPrompt), gemmaVibes: VIBES.map(gemmaPrompt), queries, docs };
// Token ids, exactly as the models get them.
const ct = await tf.AutoTokenizer.from_pretrained('Xenova/larger_clap_music_and_speech');
const gt = await tf.AutoTokenizer.from_pretrained('onnx-community/embeddinggemma-2-ONNX');
const ids = (t) => t.input_ids.tolist().map((r) => r.map(Number));
ref.tokens = {
  clapVibes: ids(ct(VIBES.map(clapPrompt), { padding: true, truncation: true })),
  clapQueries: queries.map((q) => ids(ct([`${q} music`], { padding: true, truncation: true }))[0]),
  gemmaVibes: ids(gt(VIBES.map((v) => 'task: search result | query: ' + gemmaPrompt(v)), { padding: true })),
  gemmaDocs: ids(gt(docs, { padding: true })),
  gemmaQueries: queries.map((q) => ids(gt(['task: search result | query: ' + q], { padding: true }))[0]),
};

// sound.js itself on a made up library (seeded, so always the same): five
// groups of songs, a few near copies, names on some. The phone's SoundSpace
// must give the same mixes, similar songs, radio, words and search results.
{
  let seed = 7;
  const rand = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648; };
  const gauss = () => Math.sqrt(-2 * Math.log(rand() + 1e-12)) * Math.cos(2 * Math.PI * rand());
  const unit = (v) => { const n = Math.hypot(...v) || 1; return Float32Array.from(v, (x) => x / n); };
  const around = (c, spread) => unit(Array.from(c, (x) => x + spread * gauss()));
  const centers = Array.from({ length: 5 }, () => ({ clap: unit(Array.from({ length: 512 }, gauss)), eg: unit(Array.from({ length: 768 }, gauss)) }));
  const tracks = [];
  for (let i = 0; i < 46; i++) {
    const c = centers[i % 5];
    const id = Math.floor(rand() * 2 ** 40).toString(16).padStart(10, '0') + i;
    tracks.push({ id, clap: around(c.clap, 0.06), eg: around(c.eg, 0.05), name: i % 3 ? around(c.eg, 0.08) : undefined });
  }
  // Near copies of a few songs: other files of the same recording.
  for (const i of [0, 7, 12]) tracks.push({ id: tracks[i].id + 'b', clap: around(tracks[i].clap, 0.004), eg: around(tracks[i].eg, 0.004) });
  const words = { clap: ref.texts.clapVibes.map((v) => Float32Array.from(v)), eg: ref.texts.gemmaVibes.map((v) => Float32Array.from(v)) };
  prepare(tracks, words);
  const ids = (ts) => ts.map((t) => t.id);
  ref.sound = {
    tracks: tracks.map((t) => ({ id: t.id, clap: arr(t.clap), eg: arr(t.eg), name: t.name ? arr(t.name) : null })),
    mixes: mixes(tracks).map((m) => ({ id: m.id, name: m.name, also: m.also ?? null, ids: ids(m.tracks) })),
    similar: Object.fromEntries([0, 5, 9, 47].map((i) => [tracks[i].id, ids(similar(tracks[i], tracks))])),
    radio: Object.fromEntries([3, 11].map((i) => [tracks[i].id, ids(radio(tracks[i], tracks, 30, new Set([tracks[20].id]), { hour: 12, now: 0, random: () => .5 }))])),
    vibes: Object.fromEntries(tracks.slice(0, 10).map((t) => [t.id, vibesOf(t, 3)])),
    top: topVibes(tracks),
    described: queries.map((_, i) => ids(byDescription(tracks, Float32Array.from(ref.texts.clapQueries[i]), Float32Array.from(ref.texts.gemmaQueries[i])))),
  };
}
fs.writeFileSync(path.join(out, 'ref.json'), JSON.stringify(ref));
console.log(`reference in ${out}`);
await worker.terminate();
