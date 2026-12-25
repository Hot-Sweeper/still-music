// node tools/transition-lab.cjs --folder ~/Music --out /path/to/new-folder --seed 91 --count 4 --style both
// A reproducible listening reel, rendered offline through Still's own Web Audio chain.
// Requires desktop/node_modules and ffmpeg with the MP3 encoder. Use --match
// to filter file names (regular expression). The same seed, input list and
// options reproduce the pairs. Compare numbered clips and their pairs.json.
// No playback, remote URLs, credentials or library writes.
const fs = require('node:fs');
const path = require('node:path');
const { execFileSync, spawnSync } = require('node:child_process');
const { parseArgs } = require('node:util');
const rate = 48000;
const run = (args, input) => execFileSync('ffmpeg', ['-nostdin','-hide_banner','-v','error',...args],
  {input, maxBuffer:128*1024*1024, timeout:90000});

function launch() {
  const { values: opt } = parseArgs({options: {
    folder:{type:'string'}, out:{type:'string'}, match:{type:'string',default:'.'},
    count:{type:'string',default:'4'}, seed:{type:'string',default:'91'},
    style:{type:'string',default:'both'}, amount:{type:'string',default:'subtle'},
  }});
  const count = Number(opt.count), seed = Number(opt.seed);
  if (!opt.folder || !opt.out || !Number.isInteger(count) || count < 1 || count > 32 || !Number.isSafeInteger(seed))
    throw Error('Supply --folder, --out, integer --seed and --count from 1 to 32');
  const { TRANSITIONS, AMOUNTS } = require('../app/chain.js');
  if (!TRANSITIONS.includes(opt.style) || !AMOUNTS.includes(opt.amount)) throw Error('Unknown transition style or amount');
  const out = path.resolve(opt.out), folder = fs.realpathSync(opt.folder);
  const match = new RegExp(opt.match,'i');
  const files = fs.readdirSync(folder,{withFileTypes:true}).filter(f => f.isFile() &&
    /\.(flac|mp3|wav|opus|ogg|m4a|aac)$/i.test(f.name) && match.test(f.name)).map(f => f.name).sort();
  if (files.length*(files.length-1) < count) throw Error('Not enough distinct ordered pairs');
  // Sample ordered pairs without allocating the whole Cartesian product.
  let state = seed >>> 0;
  function random(n) {
    state = (Math.imul(state,1664525) + 1013904223) >>> 0;
    return Math.floor(state / 2**32 * n);
  }
  const drawn = new Set(), pairs = [];
  while (pairs.length < count) {
    const index = random(files.length*(files.length-1));
    if (drawn.has(index)) continue;
    drawn.add(index);
    const i = Math.floor(index/(files.length-1)), j = index%(files.length-1);
    pairs.push([files[i],files[j >= i ? j+1 : j]]);
  }
  const parent = fs.realpathSync(path.dirname(out));
  const {bavail,bsize} = fs.statfsSync(parent);
  if (bavail*bsize < 256*1024*1024) throw Error('Not enough room for audition clips');
  fs.mkdirSync(out); // Never replace a prior run.
  const profile = fs.mkdtempSync(path.join(out,'.offline-'));
  const env = {...process.env, TMPDIR:profile, XDG_CACHE_HOME:profile};
  for (const k of ['DISPLAY','WAYLAND_DISPLAY','ELECTRON_RUN_AS_NODE','ELECTRON_ENABLE_LOGGING']) delete env[k];
  try {
    execFileSync(path.resolve(__dirname,'../desktop/node_modules/electron/dist/electron'),
      [__filename,'--ozone-platform=headless','--disable-gpu','--disable-dev-shm-usage','--user-data-dir='+profile,
        JSON.stringify({folder,out,pairs,seed,style:opt.style,amount:opt.amount})],
      {env, stdio:'inherit', timeout:count*90000});
  } finally { fs.rmSync(profile,{recursive:true,force:true}); }
}

// Meter before encoding. Levels are stereo RMS in dBFS. A quiet window can be
// intentional, so these measurements prioritise clips for listening, not grading.
function metrics(buf, start, end) {
  const x = new Float32Array(buf.buffer,buf.byteOffset,buf.byteLength/4);
  const block = rate*.02*2, levels = [];
  let peak=0, gap=0, longest=0;
  for (let i=Math.max(0,Math.floor(start*50))*block; i+block<=Math.min(x.length,Math.ceil(end*50)*block); i+=block) {
    let power = 0;
    for (let j=i;j<i+block;j++) { power+=x[j]**2; peak=Math.max(peak,Math.abs(x[j])); }
    const db = 10*Math.log10(Math.max(1e-12,power/block));
    gap = db < -55 ? gap+20 : 0;
    longest = Math.max(longest,gap);
    levels.push(db);
  }
  const round = x => Math.round(x*10)/10;
  if (!levels.length || !Number.isFinite(peak)) throw Error('Invalid render');
  // Largest change across contiguous 200 ms blocks. A kick or a strong
  // downbeat can account for a large delta too, so inspect it by ear.
  const powers = levels.map(db => 10**(db/10));
  const rms = i => 10*Math.log10(powers.slice(i,i+10).reduce((a,b)=>a+b)/10);
  let jump = 0;
  for (let i=10;i+10<=powers.length;i++) jump=Math.max(jump,Math.abs(rms(i)-rms(i-10)));
  return {quietMs:longest, jump200msDb:round(jump), peakDb:Number((20*Math.log10(Math.max(1e-6,peak))).toFixed(3)),
    min20msDb:round(Math.min(...levels)), max20msDb:round(Math.max(...levels))};
}

async function render({folder,out,pairs,seed,style,amount}) {
  const { BrowserWindow } = require('electron');
  const { measureSamples } = await import('../app/chain.js');
  const { planBlend } = await import('../app/blend.js');
  const win = new BrowserWindow({show:false,webPreferences:{offscreen:true,backgroundThrottling:false}});
  await win.loadFile(path.join(__dirname,'transition-lab.html'));
  const call = (fn,...args) => win.webContents.executeJavaScript(fn+'(...'+JSON.stringify(args)+')');
  const cache = new Map(), clips=[];
  const file = name => ['-protocol_whitelist','file','-i',path.join(folder,name),'-vn'];
  function analyse(name) {
    if (!cache.has(name)) {
      // Match desktop/decode-worker.mjs. Measure peaks before mono downmix
      // and resampling so the production gain cap has both channels.
      const {stdout:buf,stderr,status,error} = spawnSync('ffmpeg',['-nostdin','-hide_banner','-nostats',
        ...file(name),'-af','astats=metadata=0:measure_perchannel=none:measure_overall=Peak_level',
        '-ac','1','-ar','22050','-f','f32le','pipe:1'],{maxBuffer:128*1024*1024,timeout:90000});
      if (error || status !== 0) throw error || Error(String(stderr));
      const peak = /Peak level dB:\s*(-?[\d.]+)/.exec(String(stderr));
      const samples = new Float32Array(buf.buffer,buf.byteOffset,buf.length/4);
      const song = {...measureSamples(samples,22050,peak ? Math.ceil(+peak[1]*10)/10 : null),duration:samples.length/22050};
      if (!song.edges || song.duration < 8 || song.loud == null) throw Error('Need a longer audible recording: '+name);
      cache.set(name,song);
    }
    return cache.get(name);
  }
  for (const [from,to] of pairs) {
    const a=analyse(from), b=analyse(to), p=planBlend(a,b);
    if (!p?.out || !p?.in || !Number.isFinite(p.at) || p.at<0 || !(p.outDur>0 && p.outDur<=20))
      throw Error('Invalid transition for '+from+' to '+to);
    const lead=Math.min(5,p.at), duration=lead+p.outDur+5;
    const pcm = (name,offset) => run(['-ss',String(offset),...file(name),'-t',String(duration),'-ac','2','-ar',String(rate),'-f','f32le','pipe:1']).toString('base64');
    await call('loadDeck',0,pcm(from,p.at-lead));
    await call('loadDeck',1,pcm(to,p.offset));
    const parameters = {...p,out:Array.from(p.out),in:Array.from(p.in)};
    const mixed = await call('mix',{rate,lead,duration,style,amount,a,b,plan:parameters});
    const bytes=Buffer.from(mixed,'base64');
    const name=String(clips.length+1).padStart(2,'0')+'.mp3';
    const meters=metrics(bytes,lead-.5,lead+p.outDur+.5);
    run(['-f','f32le','-ar',String(rate),'-ac','2','-i','pipe:0','-af','afade=t=in:d=0.08,afade=t=out:st='+(duration-.16)+':d=0.15',
      '-c:a','libmp3lame','-b:a','192k','-n',path.join(out,name)],bytes);
    const report={name,from,to,bpm:[a.feel?.bpm,b.feel?.bpm],kind:p.kind,at:lead,overlap:p.outDur,land:lead+p.land-p.at,
      trimEnd:a.duration-p.end,trimStart:p.offset,swap:p.swap, ...meters};
    clips.push(report);
    console.log(JSON.stringify(report));
    fs.writeFileSync(path.join(out,'pairs.json'),JSON.stringify({seed,style,amount,clips},null,2)+'\n');
  }
}
if (!process.versions.electron) launch();
else {
  const { app }=require('electron');
  app.disableHardwareAcceleration();
  app.whenReady().then(()=>render(JSON.parse(process.argv.at(-1)))).then(()=>app.exit(0),err=>{ console.error(err); app.exit(1); });
}
