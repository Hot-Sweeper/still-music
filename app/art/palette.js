// Still Music cover art: palettes.
//
// A palette is five tones from dark to bright (c[0] the ground of a dark cover, c[4] the
// brightest light), two accents (acc, acc2), and a paper and an ink for covers printed on a light
// ground. It comes from one of two places:
//   1. Inspiration: the dominant colours of the real covers of the song's nearest neighbours
//      (inspire.js, measured once and stored with the song). The strongest colour leads, the
//      others fill the tones they fit, and colour theory adds what is missing: analogous for calm
//      and dreamy songs, split complementary for happy ones, complementary for hard ones, one
//      colour and a single opposite accent for dark ones. Mood then sets the light and the chroma.
//   2. Without inspiration: one of the hand tuned families below, picked by the song's vibe
//      (vibe.js), then turned a little in hue and chroma by its sound.

import { clamp, mix, hex, toHex, oklch, fromOklch, ramp, fromLut, mixLab } from './kit.js';

// name: [c0..c4], acc, acc2, paper, ink, and the vibe it suits (axes of vibe.js).
export const FAMILIES = {
  night:    { c: ['#04070a', '#0a2630', '#12707a', '#4fd1c5', '#eafff9'], acc: '#ff5a3c', acc2: '#ffd166', paper: '#e9efe9', ink: '#0a2630', v: { dark: 1, cold: 0.7, digital: 0.6 } },
  ember:    { c: ['#070302', '#2a0a04', '#8a2408', '#f06a1a', '#ffdca6'], acc: '#ffb000', acc2: '#ff3d6e', paper: '#f2e6d6', ink: '#2a0a04', v: { aggr: 0.8, warm: 1, urban: 0.6, grit: 0.6 } },
  seaglass: { c: ['#020b0b', '#08302f', '#2f8577', '#9fdcc6', '#f1fff8'], acc: '#e9c46a', acc2: '#f28482', paper: '#eef4ee', ink: '#08302f', v: { calm: 1, organic: 0.6, dreamy: 0.5 } },
  dusk:     { c: ['#0b0607', '#2b1015', '#7a2e35', '#e0805a', '#ffe2bd'], acc: '#ffd166', acc2: '#7a5cff', paper: '#f4e8dc', ink: '#2b1015', v: { sad: 0.8, dreamy: 0.6, warm: 0.6, retro: 0.4 } },
  silver:   { c: ['#050505', '#181818', '#5c5c5c', '#bdbdbd', '#ffffff'], acc: '#e8e8e8', acc2: '#9a9a9a', paper: '#ecebe8', ink: '#111111', v: { dark: 0.5, sad: 0.5, aggr: 0.3, mono: 1 } },
  ice:      { c: ['#020509', '#071c33', '#155a8a', '#6cc4f0', '#effbff'], acc: '#ffd27a', acc2: '#b388ff', paper: '#eaf1f6', ink: '#071c33', v: { cold: 1, calm: 0.5, dreamy: 0.4, digital: 0.4 } },
  moss:     { c: ['#040604', '#0f2014', '#355e3b', '#a8c080', '#f4f2d8'], acc: '#e07a3a', acc2: '#f2c14e', paper: '#efeedf', ink: '#0f2014', v: { organic: 1, calm: 0.5, warm: 0.2 } },
  gold:     { c: ['#060504', '#231a0b', '#7a5a1c', '#d9ab52', '#fff1cf'], acc: '#d0502e', acc2: '#3a6ea5', paper: '#f3ead6', ink: '#231a0b', v: { warm: 0.8, organic: 0.5, urban: 0.4, lux: 0.7 } },
  crimson:  { c: ['#050102', '#220306', '#7a0a12', '#e3262c', '#fff0e8'], acc: '#ffffff', acc2: '#ff8a3d', paper: '#efe6e2', ink: '#220306', v: { aggr: 1, dark: 0.7, urban: 0.6, grit: 0.5 } },
  coral:    { c: ['#0a0606', '#321311', '#c2473b', '#ff8a6b', '#fff1e4'], acc: '#5fe0b8', acc2: '#ffd166', paper: '#fbefe6', ink: '#321311', v: { happy: 1, warm: 0.8 } },
  hyper:    { c: ['#060507', '#2e0b20', '#c41f6e', '#ff5fa8', '#fff0f7'], acc: '#c8ff3a', acc2: '#4de1ff', paper: '#fbeef4', ink: '#2e0b20', v: { happy: 0.6, digital: 0.8, chaos: 0.6, sat: 1 } },
  acid:     { c: ['#040502', '#141f04', '#4b7a0a', '#b6f02a', '#f6ffd8'], acc: '#ff4f1f', acc2: '#9b5cff', paper: '#f1f4e4', ink: '#141f04', v: { digital: 1, chaos: 0.6, aggr: 0.3, sat: 0.8 } },
  violet:   { c: ['#05030a', '#1a0f33', '#4b2a8c', '#a98bff', '#f3eeff'], acc: '#ff7ad9', acc2: '#5ef0ff', paper: '#f0ecf8', ink: '#1a0f33', v: { dark: 0.6, dreamy: 0.7, retro: 0.6, digital: 0.4 } },
  synth:    { c: ['#07030d', '#22093a', '#7a1a8c', '#ff3fa4', '#ffe1f3'], acc: '#ffb13b', acc2: '#29e6ff', paper: '#f6e9f1', ink: '#22093a', v: { retro: 1, dark: 0.5, sat: 0.7 } },
  phonk:    { c: ['#030203', '#170709', '#4d0f1c', '#b3203d', '#f2d6dc'], acc: '#8a5cff', acc2: '#e8e8e8', paper: '#ebe3e4', ink: '#170709', v: { dark: 1, aggr: 0.8, urban: 0.8, grit: 0.9 } },
  funk:     { c: ['#060404', '#231208', '#7f3a0c', '#f2a20c', '#fff3d1'], acc: '#18c29c', acc2: '#ff3f6b', paper: '#f7ecd7', ink: '#231208', v: { warm: 1, happy: 0.6, urban: 0.6, grit: 0.5, sat: 0.6 } },
  tropic:   { c: ['#020807', '#063228', '#0c8a6a', '#2fe0a8', '#effff7'], acc: '#ff6b3d', acc2: '#ffd23f', paper: '#ecf6ef', ink: '#063228', v: { happy: 0.7, warm: 0.4, organic: 0.4, sat: 0.7 } },
  sand:     { c: ['#0b0805', '#2e2015', '#8c6a48', '#e0c49c', '#fbf4e8'], acc: '#c2452d', acc2: '#2d5d7c', paper: '#f4ecdf', ink: '#2e2015', v: { organic: 0.8, calm: 0.6, warm: 0.6, sad: 0.2 } },
  ink:      { c: ['#06080d', '#121a2b', '#2b3d63', '#8796b8', '#eef1f7'], acc: '#e3483b', acc2: '#e8b04a', paper: '#eeece6', ink: '#121a2b', v: { sad: 0.7, organic: 0.4, cold: 0.5, mono: 0.4 } },
  rose:     { c: ['#0a0507', '#2c111c', '#8c3c5c', '#f0a0bd', '#fff0f5'], acc: '#ffd8a8', acc2: '#7fd1c7', paper: '#fbeff2', ink: '#2c111c', v: { dreamy: 0.8, happy: 0.4, lux: 0.5, sad: 0.2 } },
  cobalt:   { c: ['#020309', '#060d33', '#1430b8', '#5c8bff', '#eaf0ff'], acc: '#ffcf3f', acc2: '#ff5a5a', paper: '#eceff8', ink: '#060d33', v: { cold: 0.8, digital: 0.6, aggr: 0.3, sat: 0.8 } },
  toxic:    { c: ['#030403', '#0e1610', '#2a4a2a', '#7cff6b', '#eaffe6'], acc: '#ff2e6e', acc2: '#c9c9c9', paper: '#eaf0e8', ink: '#0e1610', v: { dark: 0.7, digital: 0.6, chaos: 0.7, aggr: 0.5 } },
};
export const FAMILY_NAMES = Object.keys(FAMILIES);

/** Turn a colour by deg in OKLCh and scale its chroma by k. */
function adjust(c, deg, k = 1, dl = 0) {
  const [L, C, H] = oklch(c);
  return fromOklch(clamp(L + dl, 0, 1), C * k, H + deg);
}

/** The palette object families draw with. c: five tones, acc, acc2, paper, ink, lut, tone(t). */
export function finalize(name, c, acc, acc2, paper, ink, extra = {}) {
  const lut = ramp(c.map((x, i) => [i / 4, x]));
  const tone = (t) => fromLut(lut, t);
  /** A ramp from paper (0) through the inks to the darkest ink (1), for light covers. */
  const plut = ramp([[0, paper], [0.35, mixLab(paper, c[3], 0.6)], [0.7, c[2]], [1, ink]]);
  const ptone = (t) => fromLut(plut, t);
  return { name, c, acc, acc2, paper, ink, lut, tone, plut, ptone, ...extra, hex: [...c, acc, acc2].map(toHex) };
}

/** A family palette, turned by `shift` degrees and with chroma times `sat`. */
export function familyPalette(name, shift = 0, sat = 1) {
  const f = FAMILIES[name];
  const c = f.c.map((h, i) => adjust(hex(h), shift, i === 0 ? 1 : sat));
  return finalize(name, c, adjust(hex(f.acc), shift * 0.6, sat), adjust(hex(f.acc2), shift * 0.6, sat), adjust(hex(f.paper), shift * 0.3, 1), adjust(hex(f.ink), shift, sat), { shift, sat, from: 'family' });
}

const hueDist = (a, b) => { const d = Math.abs(a - b) % 360; return d > 180 ? 360 - d : d; };

/**
 * A palette from inspiration colours [[r, g, b, weight], ...] and the mood:
 * mood = { scheme: 'analogous' | 'split' | 'complement' | 'mono' | 'triad', bright (-1..1),
 *          sat (0.5..1.4), warm (-1..1), shift (degrees from the sound, small) }.
 */
export function inspiredPalette(cols, mood) {
  const list = cols.map(([r, g, b, w]) => { const rgb = [r, g, b]; const [L, C, H] = oklch(rgb); return { rgb, L, C, H, w }; });
  const chroma = list.filter((x) => x.C > 0.045);
  // The lead: the colour with the most weight, chroma counting double.
  const lead = [...(chroma.length ? chroma : list)].sort((a, b) => b.w * (0.4 + b.C * 6) - a.w * (0.4 + a.C * 6))[0];
  const neutral = !chroma.length;
  const H0 = (lead.H + mood.shift + 360) % 360;
  const satK = mood.sat;
  // A second hue from the covers, if one stands apart from the lead.
  const second = chroma.filter((x) => hueDist(x.H, lead.H) > 45).sort((a, b) => b.w * b.C - a.w * a.C)[0];
  const theory = {
    analogous: [H0 + 35, H0 - 30],
    split: [H0 + 150, H0 + 210],
    complement: [H0 + 180, H0 + 25],
    mono: [H0 + 180, H0 + 15],
    triad: [H0 + 120, H0 + 240],
  }[mood.scheme] || [H0 + 180, H0 + 30];
  const baseC = neutral ? 0.02 : clamp(lead.C, 0.06, 0.2) * satK;
  // Tones: dark ground to bright light; shadows lean cool or warm with the mood.
  const lean = mood.warm * 18;
  const Ls = [0.13, 0.27, 0.5, 0.76, 0.96].map((L, i) => clamp(L + mood.bright * (i === 0 ? 0.04 : i === 4 ? 0.01 : 0.06), 0.05, 0.98));
  const Cs = [0.35, 0.6, 1, 0.85, 0.22];
  const hs = [H0 - lean * 1.2 - 10, H0 - lean * 0.5, H0, H0 + lean * 0.4 + 6, H0 + lean + 12];
  let c = Ls.map((L, i) => fromOklch(L, baseC * Cs[i] * (mood.scheme === 'mono' ? 0.8 : 1), hs[i]));
  // The covers' own colours take the tone they sit nearest, half way, so the palette is theirs.
  for (const x of list) {
    if (x.w < 0.12) continue;
    let k = 0;
    for (let i = 1; i < 5; i++) if (Math.abs(Ls[i] - x.L) < Math.abs(Ls[k] - x.L)) k = i;
    if (k === 0 || k === 4) continue;
    // Only a near hue is blended, in LCh (hue along the short way, chroma kept): mixing far
    // hues in Lab meets in grey, the murky mid tone. A far hue is left to the accents.
    const [, Ck, Hk] = oklch(c[k]);
    const dh = ((x.H + mood.shift - Hk + 540) % 360) - 180;
    if (Math.abs(dh) > 60 && x.C > 0.03 && !neutral) continue;
    c[k] = fromOklch(Ls[k], Math.max(Ck, mix(Ck, Math.min(x.C, 0.22) * satK, 0.55)), Hk + dh * 0.55);
  }
  const accH = second && mood.scheme !== 'mono' ? second.H + mood.shift : theory[0];
  const accC = clamp((second ? second.C : baseC + 0.05) * 1.15, 0.09, 0.24) * satK;
  const acc = fromOklch(clamp(0.72 + mood.bright * 0.05, 0.55, 0.85), accC, accH);
  const acc2 = fromOklch(0.8, clamp(baseC * 1.1, 0.06, 0.2), theory[1]);
  const paper = fromOklch(0.95, 0.012 + 0.01 * Math.abs(mood.warm), mood.warm >= 0 ? 75 : 240);
  const ink = fromOklch(0.2, Math.min(baseC, 0.08), H0);
  return finalize('inspired', c, acc, acc2, paper, ink, { from: 'covers', scheme: mood.scheme, lead: toHex(lead.rgb) });
}

/**
 * A palette from a pack's own colours: { ground, text, accent, second, paper, ink } as hex. Every cover
 * stays in the pack's world and still differs from the next: the song's roll picks which colour
 * leads (the accent, a near hue, the ground's own hue, the second colour) and how strong it is.
 */
export function themePalette(from, mood, roll) {
  const read = (c, or) => { try { return hex(/^#[0-9a-f]{6}$/i.test(c) ? c : or); } catch { return hex(or); } };
  const ground = read(from.ground, '#0b0b0b'), text = read(from.text, '#f2f2f2');
  const accent = read(from.accent, '#bdbdbd'), second = read(from.second, from.accent || '#8c8c8c');
  const [gL, gC, gH] = oklch(ground), [aL, aC, aH] = oklch(accent), [, sC, sH] = oklch(second);
  const grey = aC < 0.03; // a black and white pack stays black and white
  const ways = [
    { H: aH, C: aC, w: 3 }, { H: aH + 24, C: aC, w: 1.6 }, { H: aH - 24, C: aC, w: 1.6 },
    ...(gC > 0.012 ? [{ H: gH, C: Math.max(0.05, aC * 0.75), w: 2.6 }] : []),
    ...(sC > 0.03 ? [{ H: sH, C: sC * 0.9, w: 1.2 }] : []),
  ];
  let at = roll() * ways.reduce((n, x) => n + x.w, 0), way = ways[0];
  for (const x of ways) { way = x; at -= x.w; if (at <= 0) break; }
  const H = grey ? aH : way.H + (roll() - 0.5) * 10;
  const C = grey ? aC : clamp(way.C, 0.035, 0.19) * clamp(0.85 + (mood.sat - 0.85) * 0.4, 0.75, 1.15);
  const lift = mood.bright * 0.05 + (roll() - 0.5) * 0.05;
  const base = gL < 0.4 ? fromOklch(clamp(gL * 0.8 + 0.03, 0.05, 0.2), Math.min(gC, 0.06), gH) : fromOklch(0.13, Math.min(C * 0.35, 0.05), H);
  const c = [base, fromOklch(0.28 + lift * 0.5, C * 0.6, H - 6), fromOklch(0.5 + lift, C, H), fromOklch(clamp(aL, 0.7, 0.84) + lift * 0.6, C * 0.9, H + 5), mixLab(text, fromOklch(0.96, C * 0.2, H), 0.4)];
  const other = way.H === aH ? (sC > 0.03 ? second : fromOklch(0.78, grey ? aC : C, aH + 40)) : accent;
  const acc2 = grey ? fromOklch(0.62, aC, aH) : fromOklch(0.8, C * 0.8, H + (roll() < 0.5 ? 38 : -38));
  return finalize('pack', c, other, acc2, read(from.paper, '#f1efe9'), read(from.ink, '#1a1a1a'), { from: 'pack' });
}
