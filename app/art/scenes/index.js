// Scenes: whole pictures that are not one object (skies, landscapes, fields, patterns). A scene
// exports default: { name, ground: 'dark' | 'light' | 'any', comps: [...], print?, avoid?, draw(ctx, N, S) }
// where ctx has the unit transform and the scene fills the whole square.
import aurora from './aurora.js';
import galaxy from './galaxy.js';
import synthwave from './synthwave.js';
import dunes from './dunes.js';
import ridges from './ridges.js';
import smoke from './smoke.js';
import flow from './flow.js';
import spiro from './spiro.js';
import orbits from './orbits.js';
import marble from './marble.js';
import turing from './turing.js';
import moire from './moire.js';
import bauhaus from './bauhaus.js';
import mosh from './mosh.js';
import scope from './scope.js';
import blocks from './blocks.js';
import cells from './cells.js';
import silk from './silk.js';
import topo from './topo.js';
import origami from './origami.js';
import painting from './painting.js';
import pixelscape from './pixelscape.js';
import milkyway from './milkyway.js';
import risegrid from './risegrid.js';

export const SCENES = Object.fromEntries([aurora, galaxy, synthwave, dunes, ridges, smoke, flow, spiro, orbits, marble, turing, moire, bauhaus, mosh, scope, blocks, cells, silk, topo, origami, painting, pixelscape, milkyway, risegrid].filter((m) => !m.stub).map((m) => [m.name, m]));
