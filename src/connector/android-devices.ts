import { execFile } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { promisify } from 'node:util';
import type { AndroidDevice, AndroidFrame } from '../shared/android-device.js';
import { hasOperatorGrant } from './operator-grants.js';

const runFile = promisify(execFile);
const serialPattern = /^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,159}$/;
type HostContext = { clientDeviceId: string; projectId: string; root: string; worktreeId: string };
type FrameRecord = { id: string; width: number; height: number; updated: number };
type Adb = (args: string[]) => Promise<Buffer>;

export function parseAndroidDevices(output: string) {
  return output.split(/\r?\n/).flatMap((line) => {
    const match = /^(\S+)\s+(device|offline|unauthorized|recovery|sideload|bootloader)(?:\s+(.*))?$/u.exec(line.trim());
    if (!match || !serialPattern.test(match[1])) return [];
    return [{
      serial: match[1],
      state: match[2],
      model: match[3]?.match(/(?:^|\s)model:(\S+)/)?.[1]?.replaceAll('_', ' ') || '',
    } satisfies AndroidDevice];
  });
}

function defaultAdb() {
  const name = process.platform === 'win32' ? 'adb.exe' : 'adb';
  const roots = [
    process.env.ANDROID_HOME,
    process.env.ANDROID_SDK_ROOT,
    process.platform === 'win32' && process.env.LOCALAPPDATA
      ? join(process.env.LOCALAPPDATA, 'Android', 'Sdk')
      : undefined,
  ];
  const path =
    roots
      .filter((p): p is string => !!p)
      .map((p) => join(p, 'platform-tools', name))
      .find((p) => existsSync(p)) || name;
  return async (args: string[]) =>
    (
      await runFile(path, args, {
        windowsHide: true,
        timeout: 10000,
        maxBuffer: 12 * 1024 * 1024,
        encoding: 'buffer',
      })
    ).stdout;
}

export function createAndroidDevices({ stateDir, adb = defaultAdb() }: { stateDir: string; adb?: Adb }) {
  const frames = new Map<string, FrameRecord>();
  async function readyDevices() {
    let output: Buffer;
    try {
      output = await adb(['devices', '-l']);
    } catch {
      throw new Error('android_adb_unavailable');
    }
    return parseAndroidDevices(output.toString('utf8'));
  }
  async function dispatch(action: string, payload: Record<string, unknown>, scope: HostContext) {
    const granted = hasOperatorGrant(stateDir, 'android', scope.clientDeviceId);
    if (action === 'workspace.android.access') return { granted };
    if (!granted) throw new Error('android_local_grant_required');
    const devices = await readyDevices();
    if (action === 'workspace.android.list') return { devices };
    const serial = payload.serial;
    if (typeof serial !== 'string' || !devices.some((d) => d.serial === serial && d.state === 'device'))
      throw new Error('android_device_unavailable');
    const key = JSON.stringify([scope.clientDeviceId, scope.projectId, scope.worktreeId, scope.root, serial]);
    const args = ['-s', serial];
    if (action === 'workspace.android.screenshot') {
      const raw = await adb([...args, 'exec-out', 'screencap', '-p']);
      // The display can rotate independently from the viewport used to render this JPEG.
      const sharp = (await import('sharp')).default;
      const input = sharp(raw, { limitInputPixels: 40_000_000 });
      const { width, height } = await input.metadata();
      if (!width || !height) throw new Error('android_invalid_frame');
      const jpeg = await input
        .resize({ width: 1080, height: 1600, fit: 'inside', withoutEnlargement: true })
        .jpeg({ quality: 78 })
        .toBuffer();
      const id = randomUUID(),
        now = Date.now();
      for (const [k, frame] of frames) if (now - frame.updated > 60_000) frames.delete(k);
      frames.set(key, { id, width, height, updated: now });
      return { jpeg: jpeg.toString('base64'), frameId: id, width, height } satisfies AndroidFrame;
    }
    if (action !== 'workspace.android.tap' && action !== 'workspace.android.back')
      throw new Error('android_unknown_action');
    const frame = frames.get(key);
    if (!frame || frame.id !== payload.frameId || Date.now() - frame.updated > 60_000)
      throw new Error('android_refresh_frame');
    let command: string[];
    if (action === 'workspace.android.back') command = ['keyevent', 'KEYCODE_BACK'];
    else {
      const { x, y } = payload;
      if (
        typeof x !== 'number' ||
        typeof y !== 'number' ||
        !Number.isFinite(x) ||
        !Number.isFinite(y) ||
        x < 0 ||
        x > 1 ||
        y < 0 ||
        y > 1
      )
        throw new Error('android_invalid_point');
      command = ['tap', String(Math.round(x * (frame.width - 1))), String(Math.round(y * (frame.height - 1)))];
    }
    frames.delete(key);
    await adb([...args, 'shell', 'input', ...command]);
    return {};
  }
  return { dispatch };
}
