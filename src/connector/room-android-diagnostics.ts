import { open, readdir, realpath, stat } from 'node:fs/promises';
import { createConnection } from 'node:net';
import { delimiter, dirname, isAbsolute, join } from 'node:path';
import { parseAndroidDevices } from './android-devices.js';

const windows = process.platform === 'win32';
const executable = (name: string) => name + (windows ? '.exe' : '');
const localPaths = (paths: Array<string | undefined>) => [...new Set(paths.filter(
  (path): path is string => !!path && isAbsolute(path) && !/^[\\/]{2}/.test(path),
))];

function directoryNames(path: string) {
  return readdir(path, { withFileTypes: true }).then(
    entries => entries.filter(entry => entry.isDirectory()).map(entry => entry.name),
    () => [],
  );
}

function isFile(path: string) {
  return stat(path).then(info => info.isFile(), () => false);
}

async function jdkRelease(home?: string) {
  if (!home) return null;
  const file = join(home, 'release');
  const javacPresent = await isFile(join(home, 'bin', executable('javac')));
  let version = null;
  if (await isFile(file)) {
    const handle = await open(file).catch(() => null);
    if (handle) {
      try {
        const buffer = Buffer.alloc(4096);
        const { bytesRead } = await handle.read(buffer);
        version = /^JAVA_VERSION="([\w.+-]{1,48})"\r?$/m.exec(buffer.toString('utf8', 0, bytesRead))?.[1] ?? null;
      } catch {
        // A partial inventory still reports whether the compiler exists.
      } finally {
        await handle.close();
      }
    }
  }
  return { version, javacPresent };
}

async function javaInventory(env: NodeJS.ProcessEnv) {
  const [configuredHome] = localPaths([env.JAVA_HOME]);
  const javaLocations = localPaths((env.PATH ?? '').split(delimiter)).slice(0, 64);
  const candidates = await Promise.all(javaLocations.map(async path => {
    const java = join(path, executable('java'));
    return await isFile(java) ? java : undefined;
  }));
  const java = candidates.find(Boolean);
  const resolved = java && await realpath(java).catch(() => java);
  const homes = localPaths([env.ProgramFiles && join(env.ProgramFiles, 'Java'), env.USERPROFILE && join(env.USERPROFILE, '.jdks')]);
  const installed = await Promise.all(homes.map(async home => {
    const names = await directoryNames(home);
    return Promise.all(names.filter(name => /^(?:jdk|jbr|openjdk)[\w.-]{0,75}$/i.test(name)).slice(0, 16)
      .map(name => jdkRelease(join(home, name))));
  }));
  return {
    configuredHome: await jdkRelease(configuredHome),
    javaOnPath: !!java,
    pathJavaVersion: (await jdkRelease(resolved ? dirname(dirname(resolved)) : undefined))?.version ?? null,
    installedJdkVersions: [...new Set(installed.flat().flatMap(jdk => jdk?.javacPresent && jdk.version ? [jdk.version] : []))].sort(),
  };
}

async function sdkInventory(env: NodeJS.ProcessEnv) {
  const roots = localPaths([env.ANDROID_HOME, env.ANDROID_SDK_ROOT, env.LOCALAPPDATA && join(env.LOCALAPPDATA, 'Android', 'Sdk')]);
  const sdks = await Promise.all(roots.map(async (root) => {
    const [platforms, buildTools, platformToolsPresent, sdkManagerPresent] = await Promise.all([
      directoryNames(join(root, 'platforms')),
      directoryNames(join(root, 'build-tools')),
      isFile(join(root, 'platform-tools', executable('adb'))),
      isFile(join(root, 'cmdline-tools', 'latest', 'bin', windows ? 'sdkmanager.bat' : 'sdkmanager')),
    ]);
    return {
      platforms: platforms.filter(name => /^android-\d{1,4}(?:\.\d{1,3}){0,2}$/.test(name)).sort().slice(0, 32),
      buildTools: buildTools.filter(name => /^\d{1,4}(?:\.\d{1,3}){0,2}$/.test(name)).sort().slice(0, 32),
      platformToolsPresent,
      sdkManagerPresent,
    };
  }));
  return sdks.find(sdk => sdk.platforms.length || sdk.buildTools.length || sdk.platformToolsPresent || sdk.sdkManagerPresent) ?? null;
}

const maxAdbReply = 16 * 1024;
const adbRequest = 'host:devices-l';
const adbPacket = adbRequest.length.toString(16).padStart(4, '0') + adbRequest;
type AdbInventory =
  | { status: 'available'; devices: number; states: Record<string, number> }
  | { status: 'unavailable' };

/** Read only the already-running local ADB server. The request never starts a daemon or selects a device. */
async function localAdbDevices(signal?: AbortSignal, port = 5037) {
  if (signal?.aborted) return;
  const payload = await new Promise<string | undefined>(resolve => {
    const socket = createConnection({ host: '127.0.0.1', port });
    let received = Buffer.alloc(0);
    const close = (data?: string) => {
      clearTimeout(deadline);
      signal?.removeEventListener('abort', stop);
      socket.destroy();
      resolve(data);
    };
    const stop = () => close();
    const deadline = setTimeout(stop, 1500);
    signal?.addEventListener('abort', stop, { once: true });
    socket.once('connect', () => socket.write(adbPacket));
    socket.once('error', stop);
    socket.once('close', stop);
    socket.on('data', (chunk: Buffer) => {
      if (received.length + chunk.length > maxAdbReply + 8) return stop();
      received = Buffer.concat([received, chunk]);
      if (received.length < 8) return;
      const length = received.toString('ascii', 4, 8);
      if (received.toString('ascii', 0, 4) !== 'OKAY' || !/^[a-f0-9]{4}$/i.test(length)) return stop();
      const bytes = parseInt(length, 16);
      if (bytes > maxAdbReply) return stop();
      if (received.length >= bytes + 8) close(received.toString('utf8', 8, bytes + 8));
    });
  });
  if (payload !== undefined) return parseAndroidDevices(payload);
}

// Correlate a connected test with one unambiguous local ADB target. This never
// selects a phone, starts a daemon or sends its private serial to the relay.
export async function localTestDevice(target: string, signal?: AbortSignal, port = 5037) {
  const online = (await localAdbDevices(signal, port))?.filter(device => device.state === 'device');
  if (online?.length !== 1) return;
  const { serial, model } = online[0];
  if (!model || /^(?:emulator-|localhost:|127\.|0\.0\.0\.0:)/i.test(serial) || /emulator|sdk[_ ]|simulator|virtual|mumu/i.test(model)) return;
  const canonical = (s: string) => s.toLowerCase().replace(/[\s_-]/g, '').replace(/^(小米|xiaomi)/, 'mi').replace(/^红米/, 'redmi');
  if (target !== 'Android 真机' && canonical(target) !== canonical(model)) return;
  return serial;
}

export async function readLocalAdbInventory(signal?: AbortSignal, port = 5037): Promise<AdbInventory> {
  const devices = await localAdbDevices(signal, port);
  if (devices === undefined) return { status: 'unavailable' };
  const states: Record<string, number> = {};
  for (const device of devices) states[device.state] = (states[device.state] ?? 0) + 1;
  return { status: 'available', devices: devices.length, states };
}

export async function readRoomAndroidDiagnostics(signal: AbortSignal, env = process.env, readAdb = readLocalAdbInventory) {
  const [sdk, java, adb] = await Promise.all([sdkInventory(env), javaInventory(env), readAdb(signal)]);
  return { sdk, java, adb };
}

export type RoomAndroidDiagnostics = Awaited<ReturnType<typeof readRoomAndroidDiagnostics>>;
