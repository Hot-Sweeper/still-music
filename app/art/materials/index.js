// Object materials, by name. A material exports default:
//   { name, ground?: 'dark' | 'light' | 'any', relief?, comps?, backdrops?: [allowed backdrops],
//     forms?: [allowed forms], avoid?: [texture names], print?: bool, noReflect?: bool,
//     render(ctx, N, S, form) }   // ctx: unit transform, backdrop already drawn; form: forms.js
// S = { z, V (vibe), pal, light, comp, rnd, seed, form, backdrop, lightInfo: { mood, L, L2?, rim, soft, fill, warm? } }.
import chrome from './chrome.js';
import iris from './iris.js';
import glass from './glass.js';
import clay from './clay.js';
import gel from './gel.js';
import neon from './neon.js';
import facets from './facets.js';
import halftone from './halftone.js';
import riso from './riso.js';
import papercut from './papercut.js';
import contour from './contour.js';
import stained from './stained.js';
import pixel from './pixel.js';
import wire from './wire.js';
import emboss from './emboss.js';

export const MATERIALS = Object.fromEntries([chrome, iris, glass, clay, gel, neon, facets, halftone, riso, papercut, contour, stained, pixel, wire, emboss].filter((m) => !m.stub).map((m) => [m.name, m]));
