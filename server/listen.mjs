// Use the same offline workers as the computer, one song at a time. No
// credentials, library history or remote model requests enter either worker.
import { Worker } from 'node:worker_threads';
import { readFile, access } from 'node:fs/promises';
import path from 'node:path';
import { packVec } from '../app/home.js';
import { VIBES, clapPrompt, gemmaPrompt } from '../app/sound.js';

function worker(file, models) {
  const w = new Worker(new URL('../desktop/' + file, import.meta.url), {
    env: { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot || '', STILL_MUSIC_MODELS: models },
  });
  let active, failed;
  function fail(e) { failed = e; active?.reject(e); }
  w.on('error', fail);
  w.on('exit', () => fail(new Error('Listening stopped')));
  w.on('message', msg => {
    if (!active) return;
    if (msg.error) active.reject(new Error(msg.error));
    else active.resolve(msg.result);
    active = null;
  });
  return {
    run: message => new Promise((resolve, reject) => {
      if (failed) return reject(failed);
      active = { resolve, reject };
      w.postMessage({ ...message, id: 1 });
    }),
    close: () => w.terminate(),
  };
}

export async function hear(t, file, decode, embed) {
  const result = {};
  if (!t.clap || !t.eg) {
    const clips = await decode({ type: 'clips', src: { path: file } });
    if (!t.clap) result.clap = packVec(await embed({ type: 'audio', windows: clips.clap }));
    if (!t.eg) result.eg = packVec(await embed({ type: 'gemmaAudio', pcm: clips.eg }));
  }
  if (!t.name) {
    const doc = `title: ${t.title || 'none'} | text: ${[t.artist, t.album].filter(Boolean).join(', ') || 'song'}`;
    result.name = packVec((await embed({ type: 'gemma', mode: 'doc', texts: [doc] }))[0]);
  }
  return result;
}

export async function homeListening(conf, lib, abs, changed, writeAtomic) {
  const cache = path.join(conf.data, 'vibe-words.json');
  const sig = VIBES.map(v => clapPrompt(v) + '|' + gemmaPrompt(v)).join('\n');
  let words = await readFile(cache, 'utf8').then(JSON.parse).catch(() => null);
  if (words?.sig !== sig) words = null;
  let busy = false, retry = 0, status = 'waiting';
  async function run() {
    if (busy || Date.now() < retry) return;
    busy = true;
    let decode, embed;
    try {
      const songs = Object.values(lib.tracks).filter(t => !t.clap || !t.eg || !t.name);
      if (words && !songs.length) { status = 'ready'; return; }
      await access(path.join(conf.models, 'Xenova/larger_clap_music_and_speech'));
      status = 'listening';
      embed = worker('embed-worker.mjs', conf.models);
      if (!words) {
        const clap = await embed.run({ type: 'clapText', texts: VIBES.map(clapPrompt) });
        const eg = await embed.run({ type: 'gemma', mode: 'query', texts: VIBES.map(gemmaPrompt) });
        words = { sig, clap: clap.map(packVec), eg: eg.map(packVec) };
        await writeAtomic(cache, JSON.stringify(words));
      }
      decode = worker('decode-worker.mjs', conf.models);
      let missed = false;
      for (const t of songs) {
        if (lib.tracks[t.id] !== t) continue;
        try {
          const result = await hear(t, abs(t), decode.run, embed.run);
          if (lib.tracks[t.id] !== t) continue;
          for (const [k, v] of Object.entries(result)) t[k] ||= v;
          changed(t);
        } catch { missed = true; }
      }
      status = missed ? 'waiting' : 'ready';
    } catch (e) {
      status = 'unavailable';
      retry = Date.now() + 600000;
      console.warn('Home listening unavailable:', e.message);
    } finally {
      decode?.close();
      embed?.close();
      busy = false;
    }
  }
  return (needWords) => {
    void run();
    return { listening: status, words: needWords ? words : undefined };
  };
}
