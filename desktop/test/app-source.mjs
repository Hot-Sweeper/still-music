// Pieces of app/app.js for tests in Node: the page's one module cannot be loaded without a window, so a
// test takes the functions it is about, by name and as they are written, and gives them what they use.
import fs from 'node:fs';

const src = fs.readFileSync(new URL('../../app/app.js', import.meta.url), 'utf8');

/** The source of top level functions and constants of app.js, by name. */
export function source(...names) {
  return names.map((name) => {
    const at = src.match(new RegExp(`\\n(?:async )?function ${name}\\(|\\nconst ${name} = `))?.index;
    if (at == null) throw new Error(`app.js has no ${name}`);
    const line = src.slice(at + 1, src.indexOf('\n', at + 1));
    const whole = line.endsWith(';') || line.endsWith('}') ? line : src.slice(at + 1).match(/^[\s\S]*?\n(?:\}\)?;?|\]\)?;)(?=\n)/)?.[0];
    if (!whole) throw new Error(`where does ${name} end?`);
    return whole;
  }).join('\n');
}

/**
 * Runs those pieces with `env` as everything around them: what a piece changes there (a counter, a
 * replaced list) is changed in `env`. Returns them by name.
 */
export function run(names, env = {}) {
  return new Function('env', `with (env) {\n${source(...names)}\nreturn { ${names.join(', ')} };\n}`)(env);
}
