// Textures: a surface laid over a finished cover (another style mixed in). A texture exports
// default: { name, on: 'any' | 'dark' | 'light', apply(ctx, N, S, amount) } (amount 0.3..0.9).
import film from './film.js';
import print from './print.js';
import screen from './screen.js';
import crt from './crt.js';
// glitch.js is kept but not offered: its broken slices read as a failed render, not a finish
import dither from './dither.js';
import reeded from './reeded.js';
import mosaic from './mosaic.js';
import paper from './paper.js';
import lines from './lines.js';
import vhs from './vhs.js';

export const TEXTURES = Object.fromEntries([film, print, screen, crt, dither, reeded, mosaic, paper, lines, vhs].filter((m) => !m.stub).map((m) => [m.name, m]));
