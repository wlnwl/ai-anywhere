import { useCallback, useEffect, useRef, useState } from 'react';
import type { HostToolProps, NativeTerminalInfo, TerminalPage } from '../../src/shared/native-terminal';
import { loadOrCreateBrowserDeviceIdentity } from './device-identity';
import { t } from './i18n';
import '@xterm/xterm/css/xterm.css';
import './native-terminal-panel.css';

const errors: Record<string, string> = {
  terminal_local_grant_required: t(
    '此宿主尚未授权该浏览器使用终端。',
    'This browser needs terminal access on the host.',
  ),
  terminal_runtime_unavailable: t(
    '宿主未安装可用的 node-pty 或系统 shell。',
    'The host needs a working node-pty installation and system shell.',
  ),
  terminal_not_found: t('该终端已关闭，请刷新终端列表。', 'The terminal has closed. Refresh the terminal list.'),
  terminal_limit_reached: t(
    '终端数量已达上限，请先关闭不用的终端。',
    'Close an unused terminal before opening another.',
  ),
};
function describe(reason: unknown) {
  const message = reason instanceof Error ? reason.message : String(reason);
  return errors[message] || message;
}
type TerminalApi = <T>(action: string, args?: Record<string, unknown>) => Promise<T>;

export function NativeTerminalPanel(props: HostToolProps) {
  const { hostId, context, worktreeId } = props;
  return (
    <TerminalWorkspace
      key={JSON.stringify([hostId, context.projectId, context.workspaceId, worktreeId, props.tabKey])}
      {...props}
    />
  );
}

function TerminalWorkspace({ request, context, worktreeId, hostId, tabKey }: HostToolProps) {
  const ref = useRef(request);
  ref.current = request;
  const { projectId, workspaceId, deviceId } = context;
  const call: TerminalApi = useCallback(
    <T,>(action: string, args?: Record<string, unknown>) =>
      ref.current<T>('workspace.terminal.' + action, { projectId, workspaceId, deviceId, worktreeId, ...args }),
    [projectId, workspaceId, deviceId, worktreeId],
  );
  const [access, setAccess] = useState<{ granted: boolean; supported: boolean }>();
  const [hosts, setHosts] = useState<string[]>([]);
  const [sshHost, setSshHost] = useState('');
  const [items, setItems] = useState<NativeTerminalInfo[]>([]);
  const selectionKey = JSON.stringify(['aianywhere.terminal', hostId, projectId, workspaceId, worktreeId, tabKey]);
  const [active, setActive] = useState(() => {
    try {
      return sessionStorage.getItem(selectionKey) || '';
    } catch {
      return '';
    }
  });
  useEffect(() => {
    try {
      sessionStorage.setItem(selectionKey, active);
    } catch {
      /* Storage may be disabled. */
    }
  }, [selectionKey, active]);
  const [revision, setRevision] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    let live = true;
    setBusy(true);
    setError('');
    void (async () => {
      const status = await call<{ granted: boolean; supported: boolean }>('access');
      if (!live) return;
      setAccess(status);
      const { terminals } =
        status.granted && status.supported
          ? await call<{ terminals: NativeTerminalInfo[] }>('list')
          : { terminals: [] };
      if (!live) return;
      setItems(terminals);
      if (status.granted && status.supported) {
        try {
          const { hosts } = await call<{ hosts: string[] }>('hosts');
          if (!live) return;
          setHosts(hosts);
          setSshHost((current) => (hosts.includes(current) ? current : ''));
        } catch (e) {
          if (live) setError(describe(e));
        }
      }
      setActive((id) => (terminals.some((x) => x.id === id) ? id : ''));
    })()
      .catch((e) => {
        if (live) {
          setError(describe(e));
          setAccess(undefined);
          setItems([]);
          setActive('');
        }
      })
      .finally(() => {
        if (live) setBusy(false);
      });
    return () => {
      live = false;
    };
  }, [call, revision]);

  async function open() {
    setBusy(true);
    setError('');
    try {
      const item = await call<NativeTerminalInfo>('open', {
        id: crypto.randomUUID(),
        cols: 80,
        rows: 24,
        sshHost: sshHost || undefined,
      });
      setItems((list) => [...list, item]);
      setActive(item.id);
    } catch (e) {
      setError(describe(e));
    } finally {
      setBusy(false);
    }
  }
  async function close() {
    if (!active) return;
    setBusy(true);
    setError('');
    try {
      await call('close', { id: active });
      setItems((list) => list.filter((i) => i.id !== active));
      setActive(items.find((i) => i.id !== active)?.id || '');
    } catch (e) {
      setError(describe(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="host-terminal" aria-label={t('宿主终端', 'Host terminal')}>
      <header className="host-terminal-tools">
        {items.length ? (
          <select
            value={active}
            aria-label={t('选择终端', 'Select terminal')}
            onChange={(e) => setActive(e.target.value)}
          >
            <option value="">{t('选择终端', 'Select terminal')}</option>
            {items.map((item, i) => (
              <option key={item.id} value={item.id}>
                {item.label} · {i + 1}
              </option>
            ))}
          </select>
        ) : (
          <strong>{t('终端', 'Terminal')}</strong>
        )}
        {access?.granted && !!hosts.length && (
          <select
            aria-label={t('终端目标', 'Terminal destination')}
            value={sshHost}
            onChange={(e) => setSshHost(e.target.value)}
          >
            <option value="">{t('本地 Shell', 'Local shell')}</option>
            {hosts.map((host) => (
              <option key={host} value={host}>
                SSH · {host}
              </option>
            ))}
          </select>
        )}
        {access?.granted && access.supported && (
          <button type="button" disabled={busy} onClick={() => void open()}>
            {t('新建终端', 'New terminal')}
          </button>
        )}
        {active && (
          <button type="button" disabled={busy} onClick={() => void close()}>
            {t('结束终端', 'End terminal')}
          </button>
        )}
        <button type="button" disabled={busy} onClick={() => setRevision((r) => r + 1)}>
          {t('重新连接', 'Reconnect')}
        </button>
      </header>
      {error && <p role="alert">{error}</p>}
      {access && !access.granted && (
        <div className="host-terminal-hint">
          <p>
            {t(
              '在宿主的 AI Anywhere 目录运行以下命令，授权当前浏览器以宿主用户身份使用终端，然后点「重新连接」。',
              'Run this in the AI Anywhere directory on the host to grant this browser a shell as the host user, then reconnect.',
            )}
          </p>
          <code>node scripts/operator-grants.mjs terminal grant {loadOrCreateBrowserDeviceIdentity().id}</code>
          <p>
            {t(
              '自定义连接器状态目录可在命令末尾加 --state-dir 和该目录。',
              'For a custom connector state directory, append --state-dir and its path.',
            )}
          </p>
        </div>
      )}
      {access && !access.supported && <p role="status">{errors.terminal_runtime_unavailable}</p>}
      {active && access?.granted && <TerminalScreen key={active + ':' + revision} id={active} call={call} />}
    </section>
  );
}

function TerminalScreen({ id, call }: { id: string; call: TerminalApi }) {
  const surface = useRef<HTMLDivElement>(null);
  const [notice, setNotice] = useState('');
  useEffect(() => {
    let live = true;
    let cleanup = () => {};
    void (async () => {
      const [{ Terminal }, { FitAddon }] = await Promise.all([import('@xterm/xterm'), import('@xterm/addon-fit')]);
      if (!live || !surface.current) return;
      const terminal = new Terminal({
        fontSize: 13,
        cursorBlink: true,
        scrollback: 3000,
        theme: { background: '#10161e', foreground: '#e6edf3', cursor: '#9dc5f5' },
      });
      const fit = new FitAddon();
      terminal.loadAddon(fit);
      terminal.open(surface.current);
      fit.fit();
      terminal.focus();
      let input = '',
        sending = false,
        ended = false;
      let sizeTimer: ReturnType<typeof setTimeout> | undefined;
      const fail = (e: unknown) => {
        if (live) {
          terminal.options.disableStdin = true;
          ended = true;
          setNotice(describe(e));
        }
      };
      const flush = async () => {
        if (sending) return;
        sending = true;
        try {
          while (live && !ended && input) {
            const text = input.slice(0, 8192);
            input = input.slice(text.length);
            await call('write', { id, text, inputId: crypto.randomUUID() });
          }
        } catch (e) {
          fail(e);
        } finally {
          sending = false;
        }
      };
      const data = terminal.onData((text) => {
        if (!ended) {
          input += text;
          void flush();
        }
      });
      const resize = () => {
        if (ended || !surface.current?.clientWidth || !surface.current?.clientHeight) return;
        fit.fit();
        clearTimeout(sizeTimer);
        sizeTimer = setTimeout(() => {
          if (live && !ended)
            void call('resize', {
              id,
              cols: Math.min(500, Math.max(2, terminal.cols)),
              rows: Math.min(240, Math.max(2, terminal.rows)),
            }).catch(fail);
        }, 100);
      };
      const observer = new ResizeObserver(resize);
      observer.observe(surface.current);
      cleanup = () => {
        clearTimeout(sizeTimer);
        observer.disconnect();
        data.dispose();
        terminal.dispose();
      };
      let cursor = 0;
      while (live && !ended) {
        const page = await call<TerminalPage>('read', { id, cursor });
        if (!live || ended) break;
        if (page.truncated) terminal.reset();
        if (page.text) await new Promise<void>((resolve) => terminal.write(page.text, resolve));
        cursor = page.next;
        if (page.exitCode !== null) {
          ended = true;
          terminal.options.disableStdin = true;
          setNotice(t('进程已退出，退出码 ', 'Process exited with code ') + page.exitCode);
        }
      }
    })().catch((e) => {
      if (live) {
        cleanup();
        setNotice(describe(e));
      }
    });
    return () => {
      live = false;
      cleanup();
    };
  }, [call, id]);
  return (
    <>
      {notice && <p role="status">{notice}</p>}
      <div ref={surface} className="host-terminal-screen" />
    </>
  );
}
