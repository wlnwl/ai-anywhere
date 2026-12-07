import { lazy, Suspense, useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import type { CollabProject, ProjectWorkspace } from '../../src/shared/collaboration';
import type { HostRequest } from './workspace-host-connection';
import type { RoomAttachmentRequest } from './room-attachments';
import { makeId } from './app-utils';
import { t } from './i18n';
import { WorkspaceBrowserPanel } from './workspace-browser-panel';
import './workspace-developer-tools.css';

const Files = lazy(() => import('./project-file-editor').then((m) => ({ default: m.ProjectFileEditor })));
const Worktrees = lazy(() =>
  import('./developer-worktree-panel').then((m) => ({ default: m.DeveloperWorktreePanel })),
);
const Terminal = lazy(() => import('./native-terminal-panel').then((m) => ({ default: m.NativeTerminalPanel })));
const Android = lazy(() => import('./android-device-panel').then((m) => ({ default: m.AndroidDevicePanel })));
const titles = {
  files: t('文件编辑器', 'File editor'),
  terminal: t('终端', 'Terminal'),
  trees: t('Git 工作树', 'Git worktrees'),
  browser: t('浏览器', 'Browser'),
  host: t('主机状态', 'Host status'),
  android: t('Android 设备', 'Android devices'),
  orca: t('连接 Orca', 'Connect Orca'),
};
type Kind = keyof typeof titles;
type Tab = { kind: Kind; id: string };
type Tabs = { tabs: Tab[]; active: string; beside: string };
const newTab = (kind: Kind): Tab => ({ kind, id: makeId() });
const isKind = (value: unknown): value is Kind => typeof value === 'string' && Object.hasOwn(titles, value);
function initialTabs(key: string): Tabs {
  const params = new URLSearchParams(location.search);
  const target = params.get('devtool');
  try {
    const last = JSON.parse(sessionStorage.getItem(key) ?? 'null') as Tabs | null;
    if (
      last?.tabs.length &&
      last.tabs.length <= 16 &&
      last.tabs.every((tab) => isKind(tab.kind) && typeof tab.id === 'string') &&
      last.tabs.some((tab) => tab.id === last.active)
    )
      return last;
  } catch {
    /* A blocked store uses the default file tab. */
  }
  const tab = isKind(target) ? { kind: target, id: params.get('devtab') || 'popout-' + target } : newTab('files');
  return { tabs: [tab], active: tab.id, beside: '' };
}

type Props = {
  project: CollabProject;
  space?: ProjectWorkspace;
  onlineIds: string[];
  knownIds: string[];
  requestHost?: HostRequest;
  name(id: string): string;
  legacy?: ReactNode;
};
export function WorkspaceDeveloperTools({
  project,
  space,
  onlineIds,
  knownIds,
  requestHost,
  name,
  legacy,
}: Props) {
  const section = useRef<HTMLElement>(null);
  const hosts = project.members.filter(
    (member) =>
      member.enabled &&
      !!member.workspace &&
      knownIds.includes(member.deviceId) &&
      (!space?.routeId || space.routeId === member.deviceId),
  );
  const defaultHost = (hosts.find(host => onlineIds.includes(host.deviceId)) ?? hosts[0])?.deviceId || '';
  const [picked, choose] = useState(() => new URLSearchParams(location.search).get('devhost') || defaultHost);
  useEffect(() => {
    if (!picked && defaultHost) choose(defaultHost);
  }, [picked, defaultHost]);
  const route = picked || defaultHost;
  const available = hosts.some((host) => host.deviceId === route);
  return (
    <section
      ref={section}
      className="workspace-tools"
      aria-label={t('工作区开发工具', 'Workspace developer tools')}
    >
      <header className="workspace-tools-host">
        <label>
          {t('运行主机', 'Host')}{' '}
          <select
            aria-label={t('运行主机', 'Host')}
            value={route}
            onChange={(e) => {
              if (section.current?.querySelector('[data-dirty="true"]')) {
                if (
                  !window.confirm(
                    t('切换主机会关闭未保存的编辑，继续吗？', 'Switch hosts and discard unsaved changes?'),
                  )
                )
                  return;
              }
              choose(e.target.value);
            }}
          >
            {!hosts.length && <option value="">{t('未绑定项目主机', 'No project host')}</option>}
            {picked && !available && <option value={picked}>{name(picked)}</option>}
            {hosts.map((m) => (
              <option key={m.deviceId} value={m.deviceId}>
                {name(m.deviceId)} · {onlineIds.includes(m.deviceId) ? t('在线', 'Online') : t('离线', 'Offline')}
              </option>
            ))}
          </select>
        </label>
      </header>
      <HostTabs
        key={JSON.stringify([project.id, space?.id, route])}
        route={route}
        projectId={project.id}
        workspaceId={space?.id}
        available={available}
        online={onlineIds.includes(route)}
        requestHost={requestHost}
        legacy={legacy}
      />
    </section>
  );
}

function HostTabs({
  route,
  projectId,
  workspaceId,
  available,
  online,
  requestHost,
  legacy,
}: {
  route: string;
  projectId: string;
  workspaceId?: string;
  available: boolean;
  online: boolean;
  requestHost?: HostRequest;
  legacy?: ReactNode;
}) {
  const params = new URLSearchParams(location.search);
  const windowKey = params.get('devtab') || params.get('devtool') || '';
  const key = JSON.stringify(['aia.devtools', projectId, workspaceId, route, windowKey]);
  const [{ tabs, active, beside }, setLayout] = useState(() => initialTabs(key));
  const [kind, selectKind] = useState<Kind>('files');
  const [worktreeId, setTree] = useState(() => {
    try {
      return sessionStorage.getItem(key + '.tree') || params.get('devtree') || 'main';
    } catch {
      return params.get('devtree') || 'main';
    }
  });
  const dirtyTabs = useRef(new Set<string>());
  const root = useRef<HTMLDivElement>(null);
  const [revision, retry] = useState(0);
  const request: RoomAttachmentRequest = useCallback(
    (action, payload) => {
      if (!available || !requestHost) return Promise.reject(new Error('workspace_host_unavailable'));
      return requestHost(route, action, payload);
    },
    [available, requestHost, route],
  );
  const context = { projectId, workspaceId, deviceId: route };
  useEffect(() => {
    try {
      sessionStorage.setItem(key, JSON.stringify({ tabs, active, beside }));
    } catch {
      /* Storage is optional. */
    }
  }, [key, tabs, active, beside]);
  useEffect(() => {
    const warn = (event: BeforeUnloadEvent) => {
      if (dirtyTabs.current.size) {
        event.preventDefault();
        event.returnValue = true;
      }
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, []);
  function markDirty(id: string, dirty: boolean) {
    if (dirty) dirtyTabs.current.add(id);
    else dirtyTabs.current.delete(id);
    root.current?.setAttribute('data-dirty', String(dirtyTabs.current.size > 0));
  }
  function add(split: boolean) {
    if (tabs.length >= 16) return;
    const tab = newTab(kind);
    setLayout({ tabs: [...tabs, tab], active: split ? active : tab.id, beside: split ? tab.id : beside });
  }
  function close(id: string) {
    if (
      dirtyTabs.current.has(id) &&
      !window.confirm(t('关闭并丢弃未保存的编辑？', 'Discard unsaved edits and close this tab?'))
    )
      return;
    const next = tabs.filter((tab) => tab.id !== id);
    if (!next.length) next.push(newTab('browser'));
    markDirty(id, false);
    setLayout({
      tabs: next,
      active: id === active ? beside || next[0].id : active,
      beside: id === active || id === beside ? '' : beside,
    });
  }
  function popout() {
    const url = new URL(location.href);
    url.searchParams.set('section', 'native');
    url.searchParams.set('popout', '1');
    url.searchParams.set('devtool', tabs.find((tab) => tab.id === active)!.kind);
    url.searchParams.set('devtab', active);
    url.searchParams.set('devtree', worktreeId);
    if (route) url.searchParams.set('devhost', route);
    window.open(url.href, '_blank', 'noopener');
  }
  function setWorktree(id: string) {
    if (
      id !== worktreeId &&
      dirtyTabs.current.size &&
      !window.confirm(t('切换工作树并丢弃未保存的编辑？', 'Change worktree and discard unsaved edits?'))
    )
      return;
    if (id !== worktreeId) {
      dirtyTabs.current.clear();
      root.current?.setAttribute('data-dirty', 'false');
      setTree(id);
      try {
        sessionStorage.setItem(key + '.tree', id);
      } catch {
        /* Storage is optional. */
      }
    }
  }
  return (
    <div className="tools-tabs" ref={root}>
      <div className="tools-actions">
        <select
          aria-label={t('新标签类型', 'New tab type')}
          value={kind}
          onChange={(e) => selectKind(e.target.value as Kind)}
        >
          {(Object.keys(titles) as Kind[])
            .filter((k) => k !== 'orca' || legacy)
            .map((k) => (
              <option key={k} value={k}>
                {titles[k]}
              </option>
            ))}
        </select>
        <button disabled={tabs.length >= 16} onClick={() => add(false)}>
          {t('新标签', 'New tab')}
        </button>
        <button disabled={tabs.length >= 16} onClick={() => add(true)}>
          {t('向右分屏', 'Split right')}
        </button>
        {beside && (
          <button onClick={() => setLayout({ tabs, active, beside: '' })}>{t('合并视图', 'Unsplit')}</button>
        )}
        <button onClick={popout}>{t('独立窗口', 'Open window')}</button>
      </div>
      <div className="tools-tab-strip" aria-label={t('已打开的工具', 'Open tools')}>
        {tabs.map((tab) => (
          <div key={tab.id}>
            <button
              aria-pressed={active === tab.id || beside === tab.id}
              onClick={() => setLayout({ tabs, active: tab.id, beside: beside === tab.id ? active : beside })}
            >
              {titles[tab.kind]}
            </button>
            <button aria-label={t('关闭', 'Close') + ' ' + titles[tab.kind]} onClick={() => close(tab.id)}>
              ×
            </button>
          </div>
        ))}
      </div>
      <div className="tools-panes" data-split={Boolean(beside)}>
        {tabs.map((tab) => {
          const visible = tab.id === active || tab.id === beside;
          const slot = tab.id === beside ? 'second' : 'first';
          const access = Boolean(requestHost && available);
          const props = { request, context, worktreeId, hostId: route, tabKey: tab.id };
          return (
            <article key={tab.id} hidden={!visible} data-slot={slot} aria-label={titles[tab.kind]}>
              <Suspense fallback={<p>{t('正在打开工具…', 'Opening tool…')}</p>}>
                {tab.kind === 'browser' ? (
                  <WorkspaceBrowserPanel
                    key={worktreeId}
                    projectId={projectId}
                    context={context}
                    worktreeId={worktreeId}
                    request={access ? request : undefined}
                  />
                ) : tab.kind === 'orca' ? (
                  (legacy ?? <p>{t('未配置 Orca。', 'Orca is not configured.')}</p>)
                ) : !access ? (
                  <p>
                    {!requestHost
                      ? t('项目管理员可打开主机工具。', 'Host tools are available to project administrators.')
                      : t(
                          '请先在项目设置中启用已连接的主机并指定项目目录。',
                          'Enable a connected host and configure its folder in project settings.',
                        )}
                  </p>
                ) : (
                  <>
                    {!online && (
                      <p role="status">
                        {t('主机离线。请启动对应连接器。', 'Host offline. Start the selected connector.')}
                      </p>
                    )}
                    {tab.kind === 'files' && (
                      <Files key={worktreeId} {...props} onDirtyChange={(value) => markDirty(tab.id, value)} />
                    )}
                    {tab.kind === 'trees' && (
                      <Worktrees
                        request={request}
                        context={context}
                        activeId={worktreeId}
                        onSelect={setWorktree}
                        canWrite={online}
                      />
                    )}
                    {tab.kind === 'terminal' && <Terminal key={worktreeId} {...props} />}
                    {tab.kind === 'android' && <Android {...props} />}
                    {tab.kind === 'host' && (
                      <HostStatus
                        request={request}
                        projectId={projectId}
                        workspaceId={workspaceId}
                        deviceId={route}
                        refresh={revision}
                        retry={() => retry((v) => v + 1)}
                      />
                    )}
                  </>
                )}
              </Suspense>
            </article>
          );
        })}
      </div>
    </div>
  );
}

type Status = {
  name: string;
  platform: string;
  cpus: number;
  freeMemory: number;
  totalMemory: number;
  uptimeSeconds: number;
  distributions: string[];
};
function HostStatus({
  request,
  projectId,
  workspaceId,
  deviceId,
  refresh,
  retry,
}: {
  request: RoomAttachmentRequest;
  projectId: string;
  workspaceId?: string;
  deviceId: string;
  refresh: number;
  retry(): void;
}) {
  const [status, setStatus] = useState<Status>();
  const [runtime, setRuntime] = useState<{
    deviceId?: string;
    activeTurn?: unknown;
    capabilities?: { workspaceTools?: boolean };
  }>();
  const [error, setError] = useState('');
  useEffect(() => {
    let live = true;
    setError('');
    setStatus(undefined);
    setRuntime(undefined);
    request<{ deviceId?: string; activeTurn?: unknown; capabilities?: { workspaceTools?: boolean } }>(
      'connector.status',
      {},
    ).then(
      (value) => {
        if (live) setRuntime(value);
      },
      () => undefined,
    );
    request<Status>('workspace.host.status', { projectId, workspaceId, deviceId }).then(
      (value) => {
        if (live) setStatus(value);
      },
      (e) => {
        if (live) setError(e.message);
      },
    );
    return () => {
      live = false;
    };
  }, [request, projectId, workspaceId, deviceId, refresh]);
  return (
    <section>
      <button onClick={retry}>{t('刷新主机状态', 'Refresh host status')}</button>
      {runtime && (
        <p>
          {runtime.deviceId || deviceId} ·{' '}
          {runtime.activeTurn ? t('执行中', 'Active turn') : t('无活动轮次', 'No active turn')} ·{' '}
          {runtime.capabilities?.workspaceTools
            ? t('支持工作区工具', 'Workspace tools enabled')
            : t(
                '尚未启用工作区工具，请检查节点版本和项目根目录设置。',
                'Workspace tools unavailable. Check connector version and configured roots.',
              )}
        </p>
      )}
      {error && <p role="alert">{error}</p>}
      {status && (
        <dl>
          {[
            [t('主机', 'Host'), status.name],
            [t('系统', 'Platform'), status.platform],
            ['CPU', String(status.cpus)],
            [
              t('可用 / 总内存', 'Free / total memory'),
              [status.freeMemory, status.totalMemory]
                .map((bytes) => (bytes / 2 ** 30).toFixed(1) + ' GiB')
                .join(' / '),
            ],
            [t('运行时间', 'Uptime'), Math.floor(status.uptimeSeconds / 60) + ' min'],
            ...(status.platform === 'win32'
              ? [['WSL', status.distributions.join(', ') || t('未发现发行版', 'No distributions found')]]
              : []),
          ].map(([label, value]) => (
            <div key={label}>
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
      )}
    </section>
  );
}
