import assert from 'node:assert/strict';
import { once } from 'node:events';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { readLocalAdbInventory, readRoomAndroidDiagnostics } from '../src/connector/room-android-diagnostics.js';

test('room ADB inventory uses only the fixed local listing query and sends aggregate states to the model', async t => {
  const requests: string[] = [];
  const payload = 'private-serial\tdevice model:Private_Phone\n192.0.2.5:5555\toffline\nexample\tunauthorized\n';
  const server = createServer(socket => {
    socket.once('data', data => {
      requests.push(data.toString('ascii'));
      socket.write('OK');
      setImmediate(() => socket.end('AY' + Buffer.byteLength(payload).toString(16).padStart(4, '0') + payload));
    });
  }).listen(0, '127.0.0.1');
  t.after(() => server.close());
  await once(server, 'listening');
  const port = (server.address() as { port: number }).port;
  const result = await readLocalAdbInventory(undefined, port);
  assert.deepEqual(requests, ['000ehost:devices-l']);
  assert.deepEqual(result, { status: 'available', devices: 3, states: { device: 1, offline: 1, unauthorized: 1 } });
});

test('room ADB inventory does not mistake an incomplete listing for zero devices', async t => {
  const server = createServer(socket => {
    socket.once('data', () => socket.end('OKAY0010partial'));
  }).listen(0, '127.0.0.1');
  t.after(() => server.close());
  await once(server, 'listening');
  const port = (server.address() as { port: number }).port;
  assert.deepEqual(await readLocalAdbInventory(undefined, port), { status: 'unavailable' });
  assert.deepEqual(await readLocalAdbInventory(AbortSignal.abort(), port), { status: 'unavailable' });
});

test('room diagnostics distinguish Java home from PATH and report only installed SDK versions and bounded data', async t => {
  const root = await mkdtemp(join(tmpdir(), 'room-env-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const sdk = join(root, 'sdk');
  const configured = join(root, 'configured-jdk');
  const programFiles = join(root, 'program-files');
  const jdk = join(programFiles, 'Java', 'jdk-21');
  const java = process.platform === 'win32' ? 'java.exe' : 'java';
  const javac = process.platform === 'win32' ? 'javac.exe' : 'javac';
  for (const folder of [join(configured, 'bin'), join(jdk, 'bin'), join(sdk, 'platforms', 'android-35'),
    join(sdk, 'platforms', 'untrusted-directory'), join(sdk, 'build-tools', '36.0.0'), join(sdk, 'platform-tools')]) {
    await mkdir(folder, { recursive: true });
  }
  await writeFile(join(configured, 'release'), 'JAVA_VERSION="1.8.0_402"\nPRIVATE=hidden\n');
  await writeFile(join(jdk, 'release'), 'JAVA_VERSION="21.0.4"\n');
  await writeFile(join(jdk, 'bin', java), 'dummy executable that must not run');
  await writeFile(join(jdk, 'bin', javac), '');
  await writeFile(join(sdk, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb'), '');
  const facts = await readRoomAndroidDiagnostics(new AbortController().signal,
    { JAVA_HOME: configured, PATH: join(jdk, 'bin'), ProgramFiles: programFiles, ANDROID_SDK_ROOT: sdk },
    async () => ({ status: 'unavailable' }));
  assert.deepEqual(facts, {
    sdk: { platforms: ['android-35'], buildTools: ['36.0.0'], platformToolsPresent: true, sdkManagerPresent: false },
    java: { configuredHome: { version: '1.8.0_402', javacPresent: false }, javaOnPath: true, pathJavaVersion: '21.0.4', installedJdkVersions: ['21.0.4'] },
    adb: { status: 'unavailable' },
  });
});
