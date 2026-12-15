import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { createBridgeServer } from '../src/server/server.js';

test('Android downloads are opt-in, hot-published, version-pinned and independent of private files', async t => {
  const root = await mkdtemp(join(tmpdir(), 'android-release-'));
  const deviceRegistryPath = join(root, 'devices.json');
  const publicDir = join(root, 'dist');
  await mkdir(publicDir);
  await writeFile(join(publicDir, 'index.html'), 'web app');
  const releases = deviceRegistryPath + '.android-releases';
  const relay = createBridgeServer({ connectorToken: 'test-token-that-is-longer-than-32-characters',
    deviceRegistryPath, publicDir, requireAccount: true });
  t.after(async () => { await relay.close(); await rm(root, { recursive: true, force: true }); });
  const { port } = await relay.listen(0, '127.0.0.1');
  const base = 'http://127.0.0.1:' + port + '/downloads/android/';
  const marker = base + 'latest.json';
  const tag = 'android-v0.9.3';
  const url = base + tag + '/AIAnywhere.apk';
  const bytes = Buffer.from('test-release-content');
  const sha256 = createHash('sha256').update(bytes).digest('hex');
  assert.equal((await fetch(marker)).status, 404);
  await mkdir(releases);
  await writeFile(join(releases, 'other.apk'), 'not for publication');
  const publish = (version: string) => writeFile(join(releases, 'release.json'),
    JSON.stringify({ version, size: bytes.length, sha256, privateNote: 'do not expose' }));
  await publish('0.9.3');
  assert.equal((await fetch(marker)).status, 404, 'do not advertise a missing APK');
  const apk = join(releases, tag + '.apk');
  await writeFile(apk, bytes.subarray(1));
  assert.equal((await fetch(marker)).status, 404, 'do not advertise a truncated APK');
  await writeFile(apk, Buffer.alloc(bytes.length));
  assert.equal((await fetch(url)).status, 404, 'reject same-size but incorrect image');
  await writeFile(apk, bytes);
  const active = await fetch(marker);
  assert.equal(active.status, 200);
  assert.equal(active.headers.get('cache-control'), 'no-store');
  assert.deepEqual(await active.json(), { tag_name: tag, draft: false, prerelease: false,
    assets: [{ name: 'AIAnywhere.apk', size: bytes.length, digest: 'sha256:' + sha256,
      browser_download_url: 'https://github.com/wlnwl/ai-anywhere/releases/download/' + tag + '/AIAnywhere.apk' }] });
  const head = await fetch(url, { method: 'HEAD' });
  assert.equal(head.headers.get('content-type'), 'application/vnd.android.package-archive');
  assert.equal(head.headers.get('content-length'), String(bytes.length));
  assert.equal(head.headers.get('accept-ranges'), 'bytes');
  assert.equal(head.headers.get('etag'), '"' + sha256 + '"');
  assert.equal((await head.arrayBuffer()).byteLength, 0);
  const get = (range: string, extra: Record<string,string> = {}) => fetch(url, { headers: { Range: range, ...extra } });
  const first = await get('bytes=0-0');
  const rest = await get('bytes=1-', { 'If-Range': head.headers.get('etag')! });
  assert.equal(first.status, 206);
  assert.equal(rest.status, 206);
  assert.deepEqual(Buffer.concat([Buffer.from(await first.arrayBuffer()), Buffer.from(await rest.arrayBuffer())]), bytes);
  assert.equal(await (await get('bytes=-7')).text(), 'content');
  assert.equal((await get('bytes=50-')).status, 416);
  assert.equal((await get('bytes=4-1')).status, 416);
  assert.equal((await get('bytes=1-', { 'If-Range': '"old"' })).status, 200);
  for (const name of ['other.apk','release.json','android-v9.9.9/AIAnywhere.apk',tag + '/debug.apk']) {
    assert.equal((await fetch(base + name)).status, 404);
  }
  assert.equal((await fetch(url, { method: 'POST' })).status, 405);
  await publish('0.9.3-beta');
  assert.equal((await fetch(marker)).status, 404);
  assert.equal((await fetch(url)).status, 404);
});
