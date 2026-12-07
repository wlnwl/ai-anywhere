import { createRequire } from 'node:module';
import { basename, relative, join } from 'node:path';
import { configuredSshHosts, sshTerminalCommand } from './terminal-hosts.js';
import { hasOperatorGrant } from './operator-grants.js';
import type { NativeTerminalInfo, TerminalPage } from '../shared/native-terminal.js';

type TerminalContext = {
  root: string;
  clientDeviceId: string;
  projectId: string;
  worktreeId: string;
};
type Pty = {
  onData(cb: (s: string) => void): unknown;
  onExit(cb: (e: { exitCode: number }) => void): unknown;
  resize(cols: number, rows: number): void;
  write(data: string): void;
  kill(): void;
  // node-pty 1.1 keeps its Windows socket worker alive when a quiet console closes (upstream #887).
  _agent?: { _conoutSocketWorker?: { dispose(): void } };
};
type Binding = {
  spawn(
    file: string,
    args: string[],
    options: {
      cwd: string;
      cols: number;
      rows: number;
      name: string;
      env: Record<string, string>;
      useConptyDll: boolean;
    },
  ): Pty;
};
type Session = {
  scope: TerminalContext;
  info: NativeTerminalInfo;
  proc: Pty;
  text: string;
  base: number;
  waiters: Set<() => void>;
  seenWrites: Set<string>;
};

const load = createRequire(import.meta.url);
const MAX_BACKLOG = 256 * 1024;
const MAX_PACKET = 32768;
const uuid = /^[\da-f]{8}-[\da-f]{4}-[\da-f]{4}-[\da-f]{4}-[\da-f]{12}$/i;
const envKeys =
  /^(path|home|user|logname|lang|lc_[a-z_]+|term_program|tmpdir|tmp|temp|systemroot|windir|userprofile|localappdata|appdata|programfiles(\(x86\))?|commonprogramfiles(\(x86\))?|programdata|comspec|pathext|homedrive|homepath|username|computername|psmodulepath|shell|ssh_auth_sock)$/i;
function terminalSize(value: unknown, max: number) {
  if (typeof value !== 'number' || !Number.isInteger(value) || value < 2 || value > max)
    throw new Error('terminal_invalid_size');
  return value;
}

export function createNativeTerminals({ stateDir }: { stateDir: string }) {
  const sessions = new Map<string, Session>();
  let binding: Binding | undefined;
  function pty() {
    if (!binding) {
      try {
        binding = load('node-pty') as Binding;
      } catch {
        throw new Error('terminal_runtime_unavailable');
      }
    }
    return binding;
  }
  function wake(s: Session) {
    for (const resolve of s.waiters) resolve();
    s.waiters.clear();
  }
  function remove(s: Session) {
    sessions.delete(s.info.id);
    if (s.info.exitCode === null) {
      s.info.exitCode = -1;
      try {
        s.proc.kill();
        s.proc._agent?._conoutSocketWorker?.dispose();
      } catch {
        /* A process can exit before the native handle closes. */
      }
    }
    wake(s);
  }
  function sameScope(a: TerminalContext, b: TerminalContext) {
    return (
      a.clientDeviceId === b.clientDeviceId &&
      a.projectId === b.projectId &&
      a.worktreeId === b.worktreeId &&
      relative(a.root, b.root) === ''
    );
  }
  function granted(id: string) {
    return hasOperatorGrant(stateDir, 'terminal', id);
  }
  // A local revoke also terminates unattended sessions after the browser disconnects.
  const sweep = setInterval(() => {
    for (const session of sessions.values()) if (!granted(session.scope.clientDeviceId)) remove(session);
  }, 5000);
  sweep.unref();

  async function dispatch(action: string, payload: Record<string, unknown>, scope: TerminalContext) {
    const allowed = granted(scope.clientDeviceId);
    if (action === 'workspace.terminal.access') {
      let supported = true;
      try {
        pty();
      } catch {
        supported = false;
      }
      return { granted: allowed, supported };
    }
    if (!allowed) throw new Error('terminal_local_grant_required');
    if (action === 'workspace.terminal.hosts') return { hosts: await configuredSshHosts() };
    if (action === 'workspace.terminal.list') {
      return {
        terminals: [...sessions.values()].filter((s) => sameScope(s.scope, scope)).map((s) => ({ ...s.info })),
      };
    }
    const id = payload.id;
    if (typeof id !== 'string' || !uuid.test(id)) throw new Error('terminal_invalid_id');
    const sshLaunch =
      action === 'workspace.terminal.open' && payload.sshHost
        ? sshTerminalCommand(payload.sshHost, await configuredSshHosts())
        : null;
    const existing = sessions.get(id);
    if (existing && !sameScope(existing.scope, scope)) throw new Error('terminal_not_found');
    if (action === 'workspace.terminal.open') {
      if (existing) return { ...existing.info };
      if (
        sessions.size >= 32 ||
        [...sessions.values()].filter((s) => s.scope.clientDeviceId === scope.clientDeviceId).length >= 8
      ) {
        throw new Error('terminal_limit_reached');
      }
      const cols = terminalSize(payload.cols, 500),
        rows = terminalSize(payload.rows, 240);
      const localShell =
        process.platform === 'win32'
          ? join(
              process.env.SystemRoot || 'C:\\Windows',
              'System32',
              'WindowsPowerShell',
              'v1.0',
              'powershell.exe',
            )
          : process.env.SHELL || '/bin/sh';
      const launch = sshLaunch ?? {
        file: localShell,
        args: process.platform === 'win32' ? ['-NoLogo'] : [],
        label: basename(localShell),
      };
      const env: Record<string, string> = {
        TERM: 'xterm-256color',
        COLORTERM: 'truecolor',
      };
      for (const [k, v] of Object.entries(process.env)) if (v !== undefined && envKeys.test(k)) env[k] = v;
      let proc: Pty;
      try {
        proc = pty().spawn(launch.file, launch.args, {
          cols,
          rows,
          cwd: scope.root,
          name: 'xterm-256color',
          env,
          // The bundled ConPTY closes its console clients without forking a process-list helper.
          useConptyDll: process.platform === 'win32',
        });
      } catch {
        throw new Error('terminal_runtime_unavailable');
      }
      const info: NativeTerminalInfo = {
        id,
        cols,
        rows,
        label: launch.label,
        exitCode: null,
      };
      const s: Session = {
        scope: { ...scope },
        info,
        proc,
        text: '',
        base: 0,
        waiters: new Set(),
        seenWrites: new Set(),
      };
      sessions.set(id, s);
      proc.onData((data) => {
        s.text += data;
        if (s.text.length > MAX_BACKLOG) {
          const drop = s.text.length - MAX_BACKLOG;
          s.text = s.text.slice(drop);
          s.base += drop;
        }
        wake(s);
      });
      proc.onExit(({ exitCode }) => {
        proc._agent?._conoutSocketWorker?.dispose();
        s.info.exitCode = exitCode;
        wake(s);
      });
      return { ...info };
    }
    if (!existing) throw new Error('terminal_not_found');
    const s = existing;
    if (action === 'workspace.terminal.close') {
      remove(s);
      return {};
    }
    if (action === 'workspace.terminal.read') {
      const cursor = payload.cursor;
      if (typeof cursor !== 'number' || !Number.isSafeInteger(cursor) || cursor < 0)
        throw new Error('terminal_invalid_cursor');
      if (cursor === s.base + s.text.length && s.info.exitCode === null) {
        if (s.waiters.size >= 8) throw new Error('terminal_read_limit');
        await new Promise<void>((done) => {
          const finish = () => {
            clearTimeout(timer);
            s.waiters.delete(finish);
            done();
          };
          const timer = setTimeout(finish, 1800);
          s.waiters.add(finish);
        });
      }
      if (!granted(scope.clientDeviceId)) throw new Error('terminal_local_grant_required');
      const offset = Math.min(s.text.length, Math.max(0, cursor - s.base));
      const text = s.text.slice(offset, offset + MAX_PACKET);
      const next = s.base + offset + text.length;
      return {
        text,
        next,
        truncated: cursor < s.base,
        exitCode: next === s.base + s.text.length ? s.info.exitCode : null,
      } satisfies TerminalPage;
    }
    if (s.info.exitCode !== null) throw new Error('terminal_exited');
    if (action === 'workspace.terminal.resize') {
      const cols = terminalSize(payload.cols, 500),
        rows = terminalSize(payload.rows, 240);
      s.proc.resize(cols, rows);
      s.info.cols = cols;
      s.info.rows = rows;
      return {};
    }
    if (action === 'workspace.terminal.write') {
      const { text, inputId } = payload;
      if (
        typeof inputId !== 'string' ||
        !uuid.test(inputId) ||
        typeof text !== 'string' ||
        text.length > MAX_PACKET
      )
        throw new Error('terminal_invalid_input');
      if (!s.seenWrites.has(inputId)) {
        s.proc.write(text);
        s.seenWrites.add(inputId);
        if (s.seenWrites.size > 256) s.seenWrites.delete(s.seenWrites.values().next().value!);
      }
      return {};
    }
    throw new Error('terminal_unknown_action');
  }
  return {
    dispatch,
    hasWorkingDirectory: (cwd: string) =>
      [...sessions.values()].some((s) => s.info.exitCode === null && relative(cwd, s.scope.root) === ''),
    shutdown() {
      clearInterval(sweep);
      for (const s of sessions.values()) remove(s);
    },
  };
}
