import { build } from 'vite';

// The shipped MV3 worker and panel are ES modules; resolve their shipped chunks for the VM.
export async function builtScript(name: 'background' | 'sidepanel') {
  const result = await build({ configFile: false, logLevel: 'silent', publicDir: false,
    build: { write: false, minify: false, lib: { entry: `extension/dist/${name}.js`, formats: ['iife'], name: 'Fixture' } } });
  const output = Array.isArray(result) ? result[0] : result;
  if (!('output' in output)) throw new Error('Cannot bundle extension fixture');
  return output.output[0].code;
}
