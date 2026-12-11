import { useEffect, useMemo, useRef, useState } from 'react';
import type { CollabProject, CollabTask } from '../../src/shared/collaboration';
import { t, dateLocale } from './i18n';
import { RoomAttachmentList, useRoomAttachmentAccess, type RoomAttachmentRequest } from './room-attachments';
import { managedRole, managedVerdict, recoveryLabel, RoomReplyProgress } from './room-reply-progress';
import { rememberDirectDevice } from './direct-channels';
import { reportText, stateLabels, workEntries, type CenterView, type DirectDevice, type WorkEntry } from './work-center';
import { ProjectMemory, type ProjectPolicy } from './project-memory';
import { TaskPush } from './task-push';
import { AcceptanceChecklist, Handover } from './managed-evidence';
import './work-center-panel.css';

const clock = new Intl.DateTimeFormat(dateLocale, { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' });
const views = { tasks: t('全局任务指挥中心', 'Task center'), deliveries: t('成果交付中心', 'Deliveries') };

type Props = {
  policy: Omit<ProjectPolicy, 'project'>;
  projects: CollabProject[];
  viewerId?: string;
  devices: DirectDevice[];
  name: (id: string) => string;
  request: RoomAttachmentRequest;
  online: boolean;
  error: string;
  refresh(): void;
  view: CenterView;
  changeView(view?: CenterView): void;
  openThread(projectId: string, spaceId: string, messageId: string): void;
};

function download(filename: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function Patch({ projectId, task, request, online }: { projectId: string; task: CollabTask } & Pick<Props, 'request' | 'online'>) {
  const [patch, setPatch] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState(false);
  async function load() {
    setLoading(true);
    setFailed(false);
    try {
      setPatch((await request<{ content: string }>('collab.taskPatch', { projectId, taskId: task.id })).content);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }
  return <div className="center-patch">
    <code title={task.worktreePatchHash}>SHA-256 · {task.worktreePatchHash?.slice(0, 12)}</code>
    {patch == null
      ? <button type="button" disabled={loading || !online} onClick={() => void load()}>
          {loading ? t('读取中…', 'Loading…') : t('查看补丁', 'View patch')}</button>
      : <><button type="button" onClick={() => setPatch(undefined)}>{t('收起', 'Hide')}</button>
          <button type="button" onClick={() => download(task.id + '.patch', patch)}>{t('下载补丁', 'Download patch')}</button>
          <pre dir="ltr">{patch || t('没有代码改动', 'No changes')}</pre></>}
    {failed && <span role="alert">{t('读取或校验补丁失败，请重试。', 'Could not read or verify this patch. Try again.')}</span>}
  </div>;
}

function stageLabel(task: CollabTask) {
  if (task.roomCourtStage) return {
    draft: t('拟案', 'Draft'), review: t('方案复核', 'Review'), dispatch: t('派工', 'Dispatch'),
  }[task.roomCourtStage];
  return managedRole(task) || task.title;
}

function Details({ entry, name, request, online, openThread, view, back, policy }: Pick<Props, 'policy' | 'name' | 'request' | 'online' | 'openThread' | 'view'> &
  { entry: WorkEntry; back(): void }) {
  const { project, tasks, message, run, summary, focus } = entry;
  const access = useRoomAttachmentAccess(project.id, online ? request : undefined);
  const source = new URLSearchParams({ project: project.id });
  if (run) {
    source.set('run', run.id);
    if (run.workspaceId) source.set('workspace', run.workspaceId);
  } else source.set('section', 'tasks');
  const recent = [...entry.current].reverse();
  const pending = run?.status === 'proposed' && !run.archivedAt;
  const checklist = summary?.roomManaged?.checklist ?? recent.find(task => task.roomManaged?.checklist)?.roomManaged?.checklist;
  const receipt = summary?.result ? summary : recent.find(task => task.deliveryReceipt || task.result);
  const hasDelivery = (task: CollabTask) => task.publicationTests?.length || task.worktreePatchHash || task.deliveryReceipt ||
    task.publicationArtifacts?.length || task.artifactIssue || task.workerHistory?.some(old => old.artifacts?.length);
  const delivery = recent.filter(hasDelivery);
  const earlier = [...entry.replaced].reverse().filter(hasDelivery);
  const retained = new Set(recent.find(task => task.roomManaged?.retainedWorkIds)?.roomManaged?.retainedWorkIds);
  function item(task: CollabTask) {
    return <article key={task.id}>
        <strong>{task.roomAgentName || task.title}</strong> · {managedRole(task) || clock.format(task.updatedAt)}
        {retained.has(task.id) && <span> · {t('沿用回执', 'Reused')}</span>}
        {task.artifactIssue && <p className="collab-error">{t('成果文件未完整送达', 'Incomplete delivery')} · {task.artifactIssue}</p>}
        {!!task.publicationArtifacts?.length && <RoomAttachmentList files={task.publicationArtifacts} access={access} />}
        {task.workerHistory?.map(history => !!history.artifacts?.length && <details key={history.attempt}>
          <summary>{t('历史文件', 'Earlier files')} · {history.attempt}</summary>
          <RoomAttachmentList files={history.artifacts} access={access} />
        </details>)}
        {task.publicationTests?.map(({ command, exitCode }, index) => <div className="center-test" key={index}>
          <code>{command}</code><b data-ok={exitCode === 0}>{t('退出码', 'Exit')} {exitCode}</b>
        </div>)}
        {task.worktree && <p className="center-meta">{task.worktree.branch}<br />{task.worktree.path}</p>}
        {task.worktreePatchHash && <Patch key={task.worktreePatchHash} task={task} projectId={project.id} request={request} online={online} />}
        {task.deliveryReceipt && <p>Git · <code>{task.deliveryReceipt.commit}</code>
          {task.deliveryReceipt.pr?.startsWith('https://github.com/') &&
            <> · <a href={task.deliveryReceipt.pr} target="_blank" rel="noopener">GitHub PR ↗</a></>}</p>}
    </article>;
  }
  return <section className="center-details" aria-label={t('任务详情', 'Task details')}>
    <div className="center-tools">
      <button type="button" className="center-back" onClick={back}>← {t('列表', 'List')}</button>
      <span className="center-state" data-state={entry.state}>{stateLabels[entry.state]}</span>
      <span className="center-tools-spacer" />
      <button type="button" onClick={() => download('AI-Anywhere-' + (focus?.id ?? run?.id) + '.txt', reportText(entry))}>{t('导出报告', 'Export report')}</button>
      {message ? <button type="button" className="collab-primary"
        onClick={() => openThread(project.id, message.workspaceId || '', message.id)}>{t('查看原帖', 'Open thread')} ↗</button>
        : <a href={'/workspace?' + source} target="_blank" rel="noopener">{pending ? t('查看并确认方案', 'Review plan') : run ? t('打开作业', 'Open run') : t('项目任务', 'Project tasks')} ↗</a>}
    </div>
    <div className="center-path">{entry.latestAccepted && <strong className="center-latest">{t('最新验收通过', 'Latest accepted')} · </strong>}{project.name}{entry.round && ' / ' + t('第 ' + entry.round + ' 轮', 'Round ' + entry.round)}</div>
    <h3>{entry.title}</h3>
    <div className="center-meta">{clock.format(entry.updated)} · {entry.routes.map(name).join(' / ') || t('等待分配', 'Unassigned')}</div>
    {pending && <section className="center-report">
      <h4>{t('等待发布者确认方案', 'Waiting for plan confirmation')}</h4>
      {run.constraints && <p>{t('限制', 'Constraints')} · {run.constraints}</p>}
      {run.acceptance && <p>{t('验收要求', 'Acceptance criteria')} · {run.acceptance}</p>}
      {run.plan?.steps.length ? <ol>{run.plan.steps.map(step => <li key={step.key}>{step.title} · {name(step.assigneeId)}</li>)}</ol>
        : <p>{t('打开作业，添加分工并确认后开始执行。', 'Open the run, assign steps and confirm the plan to start.')}</p>}
    </section>}
    {checklist?.length ? <AcceptanceChecklist items={checklist} /> : null}
    {focus?.roomManaged?.reconnectingAt && <p role="status">{t('连接已中断，等待自动恢复', 'Waiting to resume after disconnect')}</p>}
    {focus?.approval?.decision === null && <pre>{focus.approval.summary}</pre>}
    {focus?.workerEvents?.filter(e => !e.repliedAt).map(event => <pre key={event.id}>{event.message}</pre>)}
    {receipt?.result && <section className="center-report">
      <h4>{receipt === summary ? t('总指挥汇总', 'Coordinator summary') : t('最新回报', 'Latest report')}</h4>
      <pre>{receipt.result}</pre>
      {receipt.status === 'completed' && policy.canManage && <ProjectMemory key={receipt.id} {...policy} project={project}
        suggestion={receipt.result} />}
    </section>}
    {(!!delivery.length || !!earlier.length) && <section className="center-delivery">
      <h4>{t('交付与验收', 'Deliverables & checks')}</h4>
      {delivery.map(item)}
      {!!earlier.length && <details className="center-history">
        <summary>{t('返工前的交付 · 已替换', 'Replaced deliveries')} · {earlier.length}</summary>
        {earlier.map(item)}
      </details>}
    </section>}
    {!!tasks.length && <><h4>{t('执行记录', 'Activity')} · {tasks.length}</h4>
    <ol className="center-stages">
      {tasks.map(task => <li key={task.id} data-state={task.status}>
        <div><strong>{task.roomAgentName || name(task.deviceId || task.targetDeviceId || '')}</strong>
          <time>{clock.format(task.updatedAt)}</time></div>
        <p>{stageLabel(task)} · {task.status === 'failed' ? t('失败', 'Failed') : stateLabels[task.status]}</p>
        {task.handover && <Handover value={task.handover} name={name} />}
        {managedVerdict(task) && <p>{managedVerdict(task)}</p>}
        {task.roomManaged?.phase === 'summary' && recoveryLabel(task) && <p>{recoveryLabel(task)}</p>}
        {task.result && task !== receipt && <details><summary>{t('查看回报', 'View report')}</summary><pre>{task.result}</pre></details>}
        {task.roomProgress && <RoomReplyProgress task={task} sentAt={task.createdAt} />}
      </li>)}
    </ol></>}
    {view === 'deliveries' && !delivery.length && <p className="center-meta">{t('只有文字报告，没有交付文件。', 'Report only. No files attached.')}</p>}
  </section>;
}


const deliveryFilters = {
  files: t('文件', 'Files'), patches: t('代码补丁', 'Patches'), checks: t('测试', 'Tests'),
};
const taskFilters = {
  attention: stateLabels.attention, running: stateLabels.running, queued: stateLabels.queued,
  blocked: stateLabels.blocked, completed: stateLabels.completed, cancelled: stateLabels.cancelled,
};

export default function WorkCenter({ policy, projects, viewerId, devices, name, request, online, error, refresh, view, changeView, openThread }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [query, setQuery] = useState('');
  const [projectId, setProject] = useState('');
  const [routeId, setRoute] = useState('');
  const [filter, setFilter] = useState('');
  const [selected, select] = useState('');
  const [limit, setLimit] = useState(50);
  useEffect(() => {
    const el = dialog.current!;
    el.showModal();
    el.querySelector<HTMLButtonElement>('header button[aria-pressed=true]')?.focus({ preventScroll: true });
    return () => el.close();
  }, []);
  const rows = useMemo(() => workEntries(projects, view), [projects, view]);
  const routes = new Set([...devices.map(d => d.deviceId), ...rows.flatMap(row => row.routes)]);
  const needle = query.toLowerCase().trim();
  const base = rows.filter(row => (!projectId || row.project.id === projectId) && (!routeId || row.routes.includes(routeId)) &&
    (!needle || [row.project.name, row.title, ...row.routes.map(name), ...row.current.flatMap(task =>
      [task.roomAgentName, task.title, task.worktree?.branch, ...(task.publicationArtifacts?.map(file => file.name) ?? [])])]
      .some(text => text?.toLowerCase().includes(needle))));
  function matches(row: WorkEntry, key: string) {
    if (key === 'files' || key === 'patches' || key === 'checks') return row[key] > 0;
    return row.state === key;
  }
  const result = filter ? base.filter(row => matches(row, filter)) : base;
  const current = result.find(row => row.key === selected);
  const entry = current || result[0];
  const tabs = view === 'tasks' ? taskFilters : deliveryFilters;
  const direct = !projectId && view === 'tasks' ? devices.filter(device => (!routeId || routeId === device.deviceId) &&
    (!needle || device.name.toLowerCase().includes(needle)) &&
    (!filter || (filter === 'attention' && online && device.online && !!device.approval) ||
      (filter === 'running' && online && device.online && !!device.running))) : [];
  function reset() { select(''); setLimit(50); }
  return <dialog ref={dialog} className="work-center" data-detail={!!current} aria-label={views[view]}
    onCancel={event => { event.preventDefault(); changeView(); }}>
    <header>
      {(['tasks', 'deliveries'] as const).map(tab => <button key={tab} type="button" aria-pressed={view === tab}
        onClick={() => { reset(); setFilter(''); setRoute(''); changeView(tab); }}>{views[tab]}</button>)}
      <span className="center-tools-spacer" />
      <button type="button" className="center-refresh" disabled={!online} aria-label={t('刷新', 'Refresh')} onClick={refresh}>↻</button>
      <button type="button" className="collab-close" aria-label={t('关闭', 'Close')} onClick={() => changeView()}>×</button>
    </header>
    {(!online || error) && <p role="status" className="collab-error">{online ? error : t('连接中断，以下为上次同步内容。', 'Disconnected. Showing the last synchronized data.')}</p>}
    <div className="center-panes">
      <section className="center-inbox">
        {view === 'tasks' && <details className="center-task-push">
          <summary>{t('任务通知与离线提醒', 'Task notifications & catch-up')}</summary>
          <TaskPush request={request} viewerId={viewerId} projects={projects} />
        </details>}
        <div className="center-filters">
          <input type="search" value={query} aria-label={t('搜索任务或文件', 'Search tasks or files')}
            placeholder={t('搜索任务、Agent 或文件', 'Search tasks, agents or files')}
            onChange={event => { reset(); setQuery(event.currentTarget.value); }} />
          <select value={projectId} aria-label={t('按项目筛选', 'Project filter')} onChange={e => { reset(); setProject(e.target.value); }}>
            <option value="">{t('全部项目', 'All projects')}</option>
            {projects.map(p => <option value={p.id} key={p.id}>{p.name}</option>)}
          </select>
          <select value={routeId} aria-label={t('按设备筛选', 'Device filter')} onChange={e => { reset(); setRoute(e.target.value); }}>
            <option value="">{t('全部设备', 'All devices')}</option>
            {[...routes].map(id => <option value={id} key={id}>{name(id)}</option>)}
          </select>
        </div>
        {!!direct.length && <details className="center-direct" open>
          <summary>{t('设备直聊', 'Direct chats')} · {direct.length}</summary>
          {direct.map(device => {
            const available = device.online && online;
            const count = (n?: number) => n == null ? '—' : String(n) + (device.partial ? '+' : '');
            return <a key={device.deviceId} href="/" target="_blank" rel="noopener"
              onClick={() => rememberDirectDevice(viewerId || '', device.deviceId)}>
              <strong>{device.name}</strong>
              <span>{available ? t('运行 ', 'Running ') + count(device.running) + ' · ' + t('审批 ', 'Approval ') + count(device.approval)
                : t('离线', 'Offline')} ↗</span>
            </a>;
          })}
        </details>}
        <div className="center-counts">
          {Object.entries({ '': view === 'tasks' ? t('项目任务', 'Project tasks') : t('全部成果', 'All results'), ...tabs }).map(([key, label]) =>
            <button type="button" key={key} aria-pressed={filter === key} onClick={() => { reset(); setFilter(key); }}>
              {label} <b>{key ? base.filter(row => matches(row, key)).length : base.length}</b>
            </button>)}
        </div>
        <div className="center-list">
          {!result.length && <p role="status">{t('暂无匹配的项目记录', 'No matching project entries')}</p>}
          {result.slice(0, limit).map(row =>
            <button type="button" key={row.key} aria-current={row === entry} onClick={() => select(row.key)}>
              <span className="center-row-top"><span className="center-state" data-state={row.state}>{stateLabels[row.state]}</span>
                <span>{row.project.name}</span><time>{clock.format(row.updated)}</time></span>
              <strong>{row.title}</strong>
              <span className="center-meta">{row.latestAccepted && <strong className="center-latest">{t('最新验收通过', 'Latest accepted')} · </strong>}{row.round && t('第 ' + row.round + ' 轮 · ', 'Round ' + row.round + ' · ')}
                {view === 'deliveries'
                  ? [row.files && t(row.files + ' 个文件', row.files + ' files'), row.patches && t(row.patches + ' 份补丁', row.patches + ' patches'),
                      row.checks && t(row.checks + ' 条测试记录', row.checks + ' checks')].filter(Boolean).join(' · ') || t('文字报告', 'Report')
                  : row.run?.status === 'proposed' ? t('待确认方案', 'Awaiting plan confirmation')
                  : row.focus && [row.focus.roomAgentName || row.routes.map(name).join(' / '), managedRole(row.focus) || recoveryLabel(row.focus)].filter(Boolean).join(' · ')}
              </span>
            </button>)}
          {result.length > limit && <button type="button" onClick={() => setLimit(limit + 50)}>{t('更多记录', 'Show more')}</button>}
        </div>
      </section>
      {entry ? <Details key={entry.key} policy={policy} entry={entry} name={name} request={request} online={online} openThread={openThread}
        view={view} back={() => select('')} /> : <div className="center-empty">{view === 'tasks' ? t('项目任务会显示在这里', 'Project tasks appear here') : t('文件、补丁和报告会显示在这里', 'Files, patches and reports appear here')}</div>}
    </div>
  </dialog>;
}
