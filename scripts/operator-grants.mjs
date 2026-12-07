import { mkdir, readdir, unlink, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';

const [feature, verb, ...args] = process.argv.slice(2);
const options = Array.from(args);
const dirFlag = options.indexOf('--state-dir');
const stateDir =
  dirFlag === -1
    ? process.env.BRIDGE_STATE_DIR ||
      join(homedir(), '.aianywhere', ...(process.env.BRIDGE_AGENT === 'antigravity' ? ['antigravity'] : []))
    : options.splice(dirFlag, 2)[1];
const [fingerprint] = options;
const validId = /^[a-f0-9]{64}$/;
if (
  !stateDir ||
  !['terminal', 'android'].includes(feature) ||
  !['grant', 'revoke', 'list'].includes(verb) ||
  (verb === 'list' ? options.length !== 0 : options.length !== 1 || !validId.test(fingerprint))
) {
  console.error(
    'Usage: node scripts/operator-grants.mjs terminal|android grant|revoke|list [browser-device-fingerprint] [--state-dir CONNECTOR_STATE_DIR]',
  );
  process.exitCode = 2;
} else {
  const folder = join(resolve(stateDir), 'operator-grants', feature);
  if (verb === 'grant') {
    await mkdir(folder, { recursive: true, mode: 0o700 });
    await writeFile(join(folder, fingerprint), '', { mode: 0o600 });
    console.log('Granted ' + feature + ' access to ' + fingerprint + ' on this host.');
  } else if (verb === 'revoke') {
    await unlink(join(folder, fingerprint)).catch((error) => {
      if (error.code !== 'ENOENT') throw error;
    });
    console.log('Revoked ' + feature + ' access for ' + fingerprint + '.');
  } else {
    const files = await readdir(folder).catch((error) => {
      if (error.code === 'ENOENT') return [];
      throw error;
    });
    console.log(files.filter((name) => validId.test(name)).join('\n'));
  }
}
