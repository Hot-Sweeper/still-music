// Optics: the signature finish of the drawn covers. After a cover is drawn, the light that made it
// passes through something: a lens with little depth of field, a curved glass, rising heat, a pane
// of fluted or frosted glass, a lens ball, a moving camera, a leak of light at the film's edge.
// An optic exports default:
//   { name, on: 'any' | 'dark' | 'light', vibe: { axis: weight }, fits?(info) => bool, apply(ctx, N, S, amount) }
// info: { family, object, form, comp, backdrop, light }. apply gets ctx in pixels (identity
// transform), N the size, S the cover state (pal, light, comp, seed, z, V), amount 0.4..1.
// It must read at 40 px and stay calm at 700 px: optics bend, soften and focus, they never add noise.
import dof from './dof.js';
import lens from './lens.js';
import heat from './heat.js';
import glass from './glass.js';
import lensball from './lensball.js';
import motion from './motion.js';
import leak from './leak.js';

const LIST = [dof, lens, heat, glass, lensball, motion, leak];

export const OPTICS = Object.fromEntries(LIST.filter((m) => !m.stub).map((m) => [m.name, m]));
