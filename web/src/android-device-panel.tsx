import { useCallback, useEffect, useRef, useState } from 'react';
import type { HostToolProps } from '../../src/shared/native-terminal';
import type { AndroidDevice, AndroidFrame } from '../../src/shared/android-device';
import { loadOrCreateBrowserDeviceIdentity } from './device-identity';
import { t } from './i18n';
import './android-device-panel.css';

export function AndroidDevicePanel(props: HostToolProps) {
  return (
    <DeviceScreen
      key={JSON.stringify([props.hostId, props.context.projectId, props.context.workspaceId, props.worktreeId])}
      {...props}
    />
  );
}
const errors: Record<string, string> = {
  android_adb_unavailable: t(
    '宿主未找到可用的 Android SDK Platform-Tools (adb)。',
    'Android SDK Platform-Tools (adb) are unavailable on this host.',
  ),
  android_device_unavailable: t(
    '设备已离线或尚未授权 USB 调试。',
    'The device is offline or has not authorized USB debugging.',
  ),
  android_refresh_frame: t('画面已过期，请重新获取截图。', 'This frame is stale. Refresh the screenshot.'),
  android_local_grant_required: t(
    '本机尚未授权当前浏览器访问 Android 设备。',
    'This browser needs Android device access on the host.',
  ),
};
function description(e: unknown) {
  const code = e instanceof Error ? e.message : String(e);
  return errors[code] || code;
}
function DeviceScreen({ request, context, worktreeId }: HostToolProps) {
  const [devices, setDevices] = useState<AndroidDevice[]>([]);
  const [serial, setSerial] = useState('');
  const [frame, setFrame] = useState<AndroidFrame>();
  const [granted, setGranted] = useState<boolean>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  const latest = useRef(request);
  latest.current = request;
  const { projectId, workspaceId, deviceId } = context;
  const call = useCallback(
    <T,>(action: string, args: Record<string, unknown> = {}) =>
      latest.current<T>('workspace.android.' + action, { projectId, workspaceId, deviceId, worktreeId, ...args }),
    [projectId, workspaceId, deviceId, worktreeId],
  );
  useEffect(() => {
    let live = true;
    setBusy(true);
    setError('');
    setFrame(undefined);
    void (async () => {
      const result = await call<{ granted: boolean }>('access');
      if (!live) return;
      setGranted(result.granted);
      const list = result.granted ? (await call<{ devices: AndroidDevice[] }>('list')).devices : [];
      if (live) {
        setDevices(list);
        setSerial((s) =>
          list.some((d) => d.serial === s && d.state === 'device')
            ? s
            : list.find((d) => d.state === 'device')?.serial || '',
        );
      }
    })()
      .catch((e) => {
        if (live) {
          setDevices([]);
          setSerial('');
          setError(description(e));
        }
      })
      .finally(() => {
        if (live) setBusy(false);
      });
    return () => {
      live = false;
    };
  }, [call, version]);
  async function interact(action: 'screenshot' | 'back' | 'tap', point?: { x: number; y: number }) {
    if (!serial || busy) return;
    setBusy(true);
    setError('');
    try {
      if (action !== 'screenshot') {
        await call(action, { serial, frameId: frame?.frameId, ...point });
        setFrame(undefined);
      }
      setFrame(await call<AndroidFrame>('screenshot', { serial }));
    } catch (e) {
      setFrame(undefined);
      setError(description(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="android-device-panel" aria-label={t('Android 设备', 'Android devices')}>
      <header>
        <strong>Android</strong>
        {!!devices.length && (
          <select
            aria-label={t('设备', 'Device')}
            value={serial}
            disabled={busy}
            onChange={(e) => {
              setSerial(e.target.value);
              setFrame(undefined);
            }}
          >
            {devices.map((d) => (
              <option key={d.serial} value={d.serial} disabled={d.state !== 'device'}>
                {d.model || d.serial} · {d.state}
              </option>
            ))}
          </select>
        )}
        <button type="button" disabled={busy} onClick={() => setVersion((v) => v + 1)}>
          {t('刷新设备', 'Refresh devices')}
        </button>
        {serial && (
          <button type="button" disabled={busy} onClick={() => void interact('screenshot')}>
            {t('获取画面', 'Capture screen')}
          </button>
        )}
        {frame && (
          <button type="button" disabled={busy} onClick={() => void interact('back')}>
            {t('返回', 'Back')}
          </button>
        )}
      </header>
      {error && <p role="alert">{error}</p>}
      {granted === false && (
        <p>
          {t(
            '在宿主 AI Anywhere 目录授权当前浏览器后，刷新设备。',
            'Grant this browser access in the AI Anywhere directory on the host, then refresh devices.',
          )}{' '}
          <code>node scripts/operator-grants.mjs android grant {loadOrCreateBrowserDeviceIdentity().id}</code>
        </p>
      )}
      {granted && !busy && !error && !devices.length && (
        <p role="status">
          {t(
            '未发现 Android 设备。请启动模拟器或连接已开启 USB 调试的设备。',
            'No Android devices found. Start an emulator or attach a device with USB debugging enabled.',
          )}
        </p>
      )}
      {frame && (
        <div className="android-device-image">
          <img
            src={'data:image/jpeg;base64,' + frame.jpeg}
            alt={t('当前设备截图，点击画面发送触控', 'Device screenshot. Click a point to tap it.')}
            onClick={(e) => {
              const b = e.currentTarget.getBoundingClientRect();
              if (b.width && b.height)
                void interact('tap', { x: (e.clientX - b.left) / b.width, y: (e.clientY - b.top) / b.height });
            }}
          />
        </div>
      )}
    </section>
  );
}
