// Listens to songs and reads text, fully offline.
//  - EmbeddingGemma 2 (text + audio encoders): one space for a song's sound, its
//    name and any words, so "soft female vocals" or "kpop" find songs either way.
//  - CLAP (larger_clap_music_and_speech): trained on music, it tells beats and
//    genres apart better; the app averages both for similarity.
// The model files live in STILL_MUSIC_MODELS and are only read here: nothing in this file can
// reach the network. They come through desktop/listening-files.js, after the person said yes.
//
// Runs as a process of its own on the computer (desktop/main.js), so the app can close while a
// model is in the middle of a song: a thread cannot be stopped inside the model's native code,
// and the app waited for it and then crashed. The home and the phone's tools run it as a thread.
import os from 'node:os';
import { parentPort as thread } from 'node:worker_threads';
import {
  env, AutoConfig, AutoProcessor, AutoTokenizer, AutoModel,
  ClapAudioModelWithProjection, ClapTextModelWithProjection,
} from '@huggingface/transformers';

const port = thread || process.parentPort;
env.allowRemoteModels = false;
env.allowLocalModels = true;
env.localModelPath = process.env.STILL_MUSIC_MODELS;
env.useFSCache = false;

// Listening is background work: this thread drops to the lowest CPU priority
// (on Linux the model's own threads, started from here, inherit it, and the main
// process makes the whole process run on idle CPU time only) and the models use
// at most 2 cores, so exports, games and the music never wait.
try { os.setPriority(19); } catch {}
const session_options = { intraOpNumThreads: Math.max(1, Math.min(2, Math.floor(os.availableParallelism() / 4))), interOpNumThreads: 1 };

const CLAP = 'Xenova/larger_clap_music_and_speech';
const GEMMA = 'onnx-community/embeddinggemma-2-ONNX';

const once = (fn) => { let p; return () => (p ||= fn()); };

const clapAudio = once(async () => ({
  processor: await AutoProcessor.from_pretrained(CLAP),
  model: await ClapAudioModelWithProjection.from_pretrained(CLAP, { dtype: 'q8', session_options }),
}));
const clapText = once(async () => ({
  tokenizer: await AutoTokenizer.from_pretrained(CLAP),
  model: await ClapTextModelWithProjection.from_pretrained(CLAP, { dtype: 'q8', session_options }),
}));
// Text and audio only: the vision encoder is never loaded.
const gemma = once(async () => {
  const config = await AutoConfig.from_pretrained(GEMMA);
  config.vision_config = null;
  return {
    processor: await AutoProcessor.from_pretrained(GEMMA),
    model: await AutoModel.from_pretrained(GEMMA, { config, dtype: 'q4', device: 'cpu', session_options }),
  };
});

function normalize(v) {
  let n = 0;
  for (const x of v) n += x * x;
  n = Math.sqrt(n) || 1;
  return Float32Array.from(v, (x) => x / n);
}

async function embedAudio(windows) {
  const { processor, model } = await clapAudio();
  const sum = new Float32Array(512);
  for (const w of windows) {
    const inputs = await processor(w);
    const { audio_embeds } = await model(inputs);
    const v = normalize(audio_embeds.data);
    for (let i = 0; i < v.length; i++) sum[i] += v[i];
  }
  return normalize(sum);
}

async function embedClapText(texts) {
  const { tokenizer, model } = await clapText();
  const inputs = tokenizer(texts, { padding: true, truncation: true });
  const { text_embeds } = await model(inputs);
  const d = text_embeds.dims[1];
  return texts.map((_, i) => normalize(text_embeds.data.slice(i * d, (i + 1) * d)));
}

const PREFIX = { query: 'task: search result | query: ', doc: '' };
async function embedGemma(texts, kind) {
  const { processor, model } = await gemma();
  const { sentence_embedding } = await model(await processor(texts.map((t) => (PREFIX[kind] ?? '') + t)));
  const d = sentence_embedding.dims[1];
  return texts.map((_, i) => normalize(sentence_embedding.data.slice(i * d, (i + 1) * d)));
}

/** One clip of mono 16 kHz audio, no prefix: lands in the same space as text. */
async function embedGemmaAudio(pcm) {
  const { processor, model } = await gemma();
  const { sentence_embedding } = await model(await processor(null, null, [[pcm]]));
  return normalize(sentence_embedding.data);
}

// One job at a time keeps memory flat and the app responsive.
let chain = Promise.resolve();
port.on('message', (m) => {
  const msg = thread ? m : m.data; // a process gets its messages as events
  chain = chain.then(async () => {
    try {
      let result;
      if (msg.type === 'audio') result = await embedAudio(msg.windows);
      else if (msg.type === 'clapText') result = await embedClapText(msg.texts);
      else if (msg.type === 'gemma') result = await embedGemma(msg.texts, msg.mode);
      else if (msg.type === 'gemmaAudio') result = await embedGemmaAudio(msg.pcm);
      port.postMessage({ kind: 'result', id: msg.id, result });
    } catch (err) {
      port.postMessage({ kind: 'result', id: msg.id, error: String(err?.stack || err) });
    }
  });
});
