import { useEffect, useId, useRef, useState, type CSSProperties, type DragEvent, type ReactNode } from 'react';
import { COLLAB_TASK_MAX_FILE_BYTES, type CollabFile, type CollabProject, type CollabPublication, type CollabTask, type PublicationAgent, type PublicationPlan, type PublicationStep } from '../../src/shared/collaboration';
import { validatePublicationPlan } from '../../src/shared/publication-plan';
import { ROOM_ATTACHMENT_MAX_TASK_BYTES, ROOM_ATTACHMENT_MAX_TASK_FILES, isRoomTaskText, type RoomAttachment } from '../../src/shared/room-attachments';
import { IssueLinks, RunStartGate } from './task-flow-controls';
import { MessageMarkdown } from './message-markdown';
import { PublishedPatch, statusLabels } from './collaboration-tasks';
import { dateLocale, t } from './i18n';
import { PublicationCard, PublicationForm, publicationIssue, publicationStages } from './room-publication';
import { PublicationCandidateReview } from './publication-candidate-review';
import { RoomAttachmentList, useRoomAttachmentAccess, type AttachmentAccess, type RoomAttachmentRequest } from './room-attachments';
import './publication-workbench.css';

type Position = { x: number; y: number };
type PlanLink = { source: string; target: string };
type WorkbenchPlan = PublicationPlan & { layout?: Record<string, Position>; brief?: { constraints: string; acceptance: string } };
type Run = CollabPublication & {
  coordinatorId?: string;
  manual?: boolean;
  mode?: 'compare';
  selectedCandidateId?: string;
  plan?: WorkbenchPlan;
  previousPlan?: { revision: number; plan: WorkbenchPlan };
};
export type RunProject = CollabProject & { coordinatorId?: string; publications?: Run[] };
export type RunAgent = PublicationAgent & { id: string; name: string };

type Commit = (action: string, payload: Record<string, unknown>) => Promise<CollabProject | undefined>;
type RunProps = {
  project: RunProject;
  flowOwner?: boolean;
  agents: RunAgent[];
  viewerId?: string;
  selectedId: string;
  busy: boolean;
  initialExecution?: boolean;
  request?: RoomAttachmentRequest;
  attachmentForRun?: RoomAttachment;
  clearAttachment?(): void;
  openSection?(section: 'room' | 'tasks' | 'settings'): void;
  navWidth?: number;
  resizeNav?(pixels: number): void;
  externalNavigation?: { creating: boolean; onCreatingChange(creating: boolean): void };
  select(id: string): void;
  name(id: string): string;
  commit: Commit;
  loadPatch(taskId: string): Promise<string>;
};

const columns = 3;
const maxSteps = 8;
const rowHeight = 78;
const graphWidth = 600;
const agentDragType = 'application/x-aianywhere-agent';
const moves = {
  ArrowLeft: { x: -1, y: 0 }, ArrowRight: { x: 1, y: 0 },
  ArrowUp: { x: 0, y: -1 }, ArrowDown: { x: 0, y: 1 },
};

function position(x: number, y: number): Position {
  return { x: Math.max(0, Math.min(columns - 1, Math.round(x))), y: Math.max(0, Math.min(maxSteps - 1, Math.round(y))) };
}

function at(a: Position, b: Position) {
  return a.x === b.x && a.y === b.y;
}

function firstFree(layout: Record<string, Position>): Position {
  const occupied = Object.values(layout);
  for (let y = 0; y < maxSteps; y++) {
    for (let x = 0; x < columns; x++) {
      if (!occupied.some(other => at(other, { x, y }))) return { x, y };
    }
  }
  return { x: 0, y: 0 };
}

function startingPlan(plan?: WorkbenchPlan): WorkbenchPlan {
  if (!plan) return { steps: [], reviewerId: '', layout: {} };
  const layout: Record<string, Position> = {};
  for (const step of plan.steps) {
    const saved = plan.layout?.[step.key];
    const dependencies = step.dependsOn.flatMap(key => layout[key] ? [layout[key]] : []);
    const next = saved ? position(saved.x, saved.y) : position(
      Math.max(0, ...dependencies.map(other => other.x + 1)),
      Math.max(0, ...dependencies.map(other => other.y)),
    );
    layout[step.key] = Object.values(layout).some(other => at(next, other)) ? firstFree(layout) : next;
  }
  return { ...plan, layout };
}

function dependsOn(steps: PublicationStep[], key: string, target: string, visited = new Set<string>()): boolean {
  if (key === target) return true;
  if (visited.has(key)) return false;
  visited.add(key);
  return steps.find(step => step.key === key)?.dependsOn.some(parent => dependsOn(steps, parent, target, visited)) ?? false;
}

function currentTasks(run: Run, tasks: CollabTask[]) {
  return tasks.filter(task => task.publicationId === run.id && (task.publicationRound ?? 1) === (run.round ?? 1));
}

function taskState(task?: CollabTask) {
  if (!task) return t('未分派', 'Not dispatched');
  if (task.status === 'running' && task.workerEvents?.some(event => event.attempt === task.workerAttempt && event.reply === undefined)) {
    return t('等待答复', 'Awaiting answer');
  }
  return task.status === 'running' && task.approval?.decision === null ? t('等待批准', 'Awaiting approval') : statusLabels[task.status];
}

function needsReply(task: CollabTask) {
  return task.status === 'running' && (task.approval?.decision === null || task.workerEvents?.some(event =>
    event.attempt === task.workerAttempt && event.reply === undefined));
}

function runState(run: Run, waiting: boolean) {
  if (run.archivedAt) return 'archived';
  if (waiting || run.blocker || run.status === 'proposed' || run.status === 'blocked') return 'attention';
  if (run.status === 'completed') return 'completed';
  return 'running';
}

export function PaneDivider({ width, resize, right = false, railId }: {
  width: number; resize(pixels: number): void; right?: boolean; railId?: string;
}) {
  const min = right ? 200 : 176, max = right ? 400 : 360;
  const clamp = (pixels: number) => resize(Math.max(min, Math.min(max, Math.round(pixels))));
  return <div className={railId ? 'fusion-rail-divider' : right ? 'run-context-divider' : 'run-nav-divider'} role="separator" tabIndex={0}
    aria-label={railId ? t('调整项目导航宽度', 'Resize project navigation') : right ? t('调整详情面板宽度', 'Resize detail pane') : t('调整作业导航宽度', 'Resize run navigation')}
    aria-controls={railId}
    aria-orientation="vertical" aria-valuemin={min} aria-valuemax={max} aria-valuenow={width}
    onPointerDown={event => { if (event.button === 0) event.currentTarget.setPointerCapture(event.pointerId); }}
    onPointerMove={event => {
      if (!event.currentTarget.hasPointerCapture(event.pointerId)) return;
      const rect = event.currentTarget.parentElement!.getBoundingClientRect();
      clamp(right ? rect.right - event.clientX : event.clientX - rect.left);
    }}
    onKeyDown={event => {
      const delta = event.key === 'ArrowLeft' ? -16 : event.key === 'ArrowRight' ? 16 : 0;
      if (delta) { event.preventDefault(); clamp(width + (right ? -delta : delta)); }
    }} />;
}

export function RunSidebar({ project, runs, currentId, currentWorktreeId, creating, busy, onCreate, select, name, selectWorktree }: {
  project: RunProject; runs: Run[]; currentId?: string; creating: boolean; busy: boolean;
  currentWorktreeId?: string; onCreate(): void; select(id: string): void; name(id: string): string;
  selectWorktree?(task: CollabTask): void;
}) {
  const [query, setQuery] = useState('');
  const [expanded, setExpanded] = useState(false);
  const filterId = useId();
  const mobileToggle = useRef<HTMLButtonElement>(null);
  const waiting = new Set(project.tasks.filter(needsReply).map(task => task.publicationId));
  const filter = query.trim().toLocaleLowerCase();
  const groups = [
    ['attention', t('待处理', 'Needs attention')], ['running', t('进行中', 'In progress')],
    ['completed', t('已完成', 'Completed')], ['archived', t('已归档', 'Archived')],
  ] as const;
  const visible = runs.filter(run => !filter || [run.goal, run.authorName, run.coordinatorId ? name(run.coordinatorId) : '']
    .some(value => value.toLocaleLowerCase().includes(filter)));
  const trees = new Map(project.tasks.filter(task => task.worktree && (selectWorktree || !currentId || task.publicationId === currentId)).map(task => [
    JSON.stringify([task.deviceId || task.targetDeviceId, task.worktree!.path]), task,
  ]));
  return <aside className="run-sidebar" data-open={expanded} aria-label={t('作业导航', 'Run navigation')} onKeyDown={event => {
    if (event.key === 'Escape' && expanded) { event.preventDefault(); setExpanded(false); mobileToggle.current?.focus(); }
  }}>
    <header className="run-sidebar-header">
      <h3>{t('作业导航', 'Run navigator')}</h3>
      <button ref={mobileToggle} type="button" className="run-mobile-toggle" aria-expanded={expanded}
        onClick={() => setExpanded(previous => !previous)}>{t('作业列表', 'Run list')}</button>
      {(selectWorktree || currentId || creating) && <button type="button" className="run-create" disabled={busy || creating} aria-expanded={creating}
        onClick={onCreate}><span aria-hidden="true">+</span> {t('新建作业', 'New run')}</button>}
    </header>
    <div className="run-sidebar-content">
      <button type="button" className="run-home-link" aria-current={!currentId && !creating ? 'page' : undefined}
        onClick={() => { setExpanded(false); select(''); }}>{t('项目概览', 'Project overview')}</button>
      {runs.length > 0 && <label className="run-filter" htmlFor={filterId}>{t('搜索作业', 'Find a run')}
        <input id={filterId} type="search" value={query} placeholder={t('按名称或成员搜索', 'Search by name or member')}
          onChange={event => setQuery(event.target.value)} />
      </label>}
      <nav className="run-nav" aria-label={t('切换作业', 'Switch runs')}>
        {groups.map(([group, label]) => {
          const items = visible.filter(run => runState(run, waiting.has(run.id)) === group);
          if (!items.length) return null;
          return <section key={group} aria-label={label} className="run-nav-group">
            <h4>{label}<span>{items.length}</span></h4>
            {items.map(run => <button key={run.id} type="button" title={run.goal} data-state={group}
              aria-current={run.id === currentId && !creating ? 'page' : undefined}
              onClick={() => { setExpanded(false); select(run.id); }}>
              <span className="run-nav-dot" aria-hidden="true" />
              <span className="run-nav-label"><strong>{run.goal}</strong><small>{waiting.has(run.id) ? t('有待处理的请求', 'Action requested') :
                run.archivedAt ? t('已归档', 'Archived') : publicationStages[run.status] ?? run.status}</small></span>
            </button>)}
          </section>;
        })}
      </nav>
      {!visible.length && filter && <p className="run-nav-empty collab-meta">{t('没有匹配的作业', 'No matching runs')}</p>}
      {trees.size > 0 && <details className="run-tree-nav" open><summary>{t('工作树', 'Worktrees')} · {trees.size}</summary>
        <ul>{[...trees].map(([key, task]) => <li key={key}>
          {selectWorktree ? <button type="button" className="fusion-worktree-link" title={task.worktree!.path}
            aria-current={task.id === currentWorktreeId ? 'true' : undefined}
            onClick={() => selectWorktree(task)}>
            <strong>{task.worktree!.branch}</strong><small>{task.title}</small>
          </button> : <>
            <strong title={task.worktree!.branch}>{task.worktree!.branch}</strong>
            <span>{task.deviceId || task.targetDeviceId ? name((task.deviceId || task.targetDeviceId)!) : task.title}</span>
            <code title={task.worktree!.path}>{task.worktree!.path}</code>
          </>}
        </li>)}</ul></details>}
    </div>
    {project.coordinatorId && <div className="run-project-coordinator"><span>{t('项目总指挥', 'Project coordinator')}</span>
      <strong>{name(project.coordinatorId)}</strong></div>}
  </aside>;
}

function StepGraph({ plan, selected, linkSource, selectedLink, editable, taskByStep, name, select, move, pickLink, dropAgent }: {
  plan: WorkbenchPlan; selected?: string; editable: boolean; taskByStep: Map<string, CollabTask>;
  linkSource?: string; selectedLink?: PlanLink;
  name(id: string): string; select(key: string): void; move(key: string, point: Position): void;
  pickLink(link: PlanLink): void; dropAgent(agentId: string, point: Position, stepKey?: string): void;
}) {
  const arrowId = useId();
  const canvas = useRef<HTMLDivElement>(null);
  const drag = useRef<{ key: string; pointerId: number; x: number; y: number } | undefined>(undefined);
  const pan = useRef<{ pointerId: number; x: number; y: number; left: number; top: number } | undefined>(undefined);
  const [dragAt, setDragAt] = useState<{ key: string; point: Position }>();
  const [zoom, setZoom] = useState(100);
  const layout = plan.layout ?? {};
  const rows = Math.min(maxSteps, Math.max(2, ...Object.values(layout).map(point => point.y + 2)));
  const height = rows * rowHeight;
  const locations = { ...layout, ...(dragAt && { [dragAt.key]: dragAt.point }) };

  function pointAt(event: { clientX: number; clientY: number }) {
    const rect = canvas.current?.getBoundingClientRect();
    if (!rect || !rect.width || !rect.height) return;
    return position(Math.floor((event.clientX - rect.left) * columns / rect.width),
      Math.min(rows - 1, Math.floor((event.clientY - rect.top) * rows / rect.height)));
  }

  function allowAgentDrop(event: DragEvent) {
    if (editable && event.dataTransfer.types.includes(agentDragType)) {
      event.preventDefault();
      event.dataTransfer.dropEffect = 'copy';
    }
  }

  function receiveAgent(event: DragEvent, stepKey?: string) {
    if (!editable || !event.dataTransfer.types.includes(agentDragType)) return;
    event.preventDefault();
    event.stopPropagation();
    const point = pointAt(event);
    if (point) dropAgent(event.dataTransfer.getData(agentDragType), point, stepKey);
  }

  return <div className="run-graph-panel">
    <div className="run-graph-toolbar">
      <label>{t('画布缩放', 'Canvas zoom')} <select value={zoom} onChange={event => setZoom(Number(event.target.value))}>
        {[100, 125, 150, 200].map(level => <option key={level} value={level}>{level}%</option>)}
      </select></label>
      {zoom !== 100 && <button type="button" onClick={() => setZoom(100)}>{t('适应宽度', 'Fit width')}</button>}
    </div>
    <div className="run-graph-viewport" tabIndex={0} aria-label={t('平移画布', 'Pan canvas')}
      onPointerDown={event => {
        const view = event.currentTarget;
        if (event.pointerType !== 'mouse' || event.button !== 0 || event.target !== canvas.current ||
          (view.clientWidth >= view.scrollWidth && view.clientHeight >= view.scrollHeight)) return;
        pan.current = { pointerId: event.pointerId, x: event.clientX, y: event.clientY, left: view.scrollLeft, top: view.scrollTop };
        view.setPointerCapture(event.pointerId);
      }}
      onPointerMove={event => {
        const start = pan.current;
        if (start?.pointerId !== event.pointerId) return;
        event.currentTarget.scrollTo(start.left + start.x - event.clientX, start.top + start.y - event.clientY);
      }}
      onLostPointerCapture={event => { if (pan.current?.pointerId === event.pointerId) pan.current = undefined; }}>
      <div className="run-graph" ref={canvas} style={{ height: height * zoom / 100, width: zoom + '%' }} role="group"
        aria-label={t('可编辑任务画布', 'Task canvas')} onDragOver={allowAgentDrop} onDrop={receiveAgent}>
        <svg viewBox={`0 0 ${graphWidth} ${height}`} preserveAspectRatio="none" aria-label={t('任务依赖关系', 'Task dependencies')}>
          <defs><marker id={arrowId} refX="5" refY="3" markerWidth="6" markerHeight="6" orient="auto">
            <path d="M0 0 L6 3 L0 6" fill="currentColor" />
          </marker></defs>
          {plan.steps.flatMap(step => step.dependsOn.map(key => {
            const a = locations[key];
            const b = locations[step.key];
            if (!a || !b) return null;
            const column = graphWidth / columns;
            const fromY = a.y * rowHeight + 35;
            const toY = b.y * rowHeight + 35;
            let path: string;
            if (a.x === b.x) {
              const x = a.x * column + 5;
              path = `M${x} ${fromY} C${x - 16} ${fromY} ${x - 16} ${toY} ${x} ${toY}`;
            } else {
              const direction = a.x < b.x ? 1 : -1;
              const start = (a.x + (direction === 1 ? 1 : 0)) * column - direction * 8;
              const end = (b.x + (direction === 1 ? 0 : 1)) * column + direction * 5;
              const mid = (start + end) / 2;
              path = `M${start} ${fromY} C${mid} ${fromY} ${mid} ${toY} ${end} ${toY}`;
            }
            const active = selectedLink?.source === key && selectedLink.target === step.key;
            const label = `${plan.steps.find(parent => parent.key === key)?.title || key} → ${step.title || step.key}`;
            function inspect() { pickLink({ source: key, target: step.key }); }
            return <g className="run-graph-link" key={step.key + ':' + key} data-active={active || undefined}>
              <path d={path} markerEnd={`url(#${arrowId})`} aria-hidden="true" />
              <path className="run-graph-link-hit" d={path} role="button" tabIndex={0} aria-pressed={active}
                aria-label={label} onClick={inspect} onKeyDown={event => {
                  if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); inspect(); }
                }} />
            </g>;
          }))}
        </svg>
        {plan.steps.length === 0 && <p className="run-empty-graph">{t('把 Agent 拖到这里，或点击 Agent 添加步骤。', 'Drop an agent here or select one to add a step.')}</p>}
        {plan.steps.map(step => {
          const current = locations[step.key] ?? { x: 0, y: 0 };
          const active = taskByStep.get(step.key);
          return <button key={step.key} type="button" className="run-node" aria-pressed={selected === step.key}
            data-state={active?.status} data-draggable={editable && !linkSource || undefined} data-link-source={linkSource === step.key || undefined}
            style={{ left: `${current.x * 100 / columns}%`, top: current.y * rowHeight * zoom / 100, height: 64 * zoom / 100 }}
            title={editable ? t('拖动或用方向键移动', 'Drag or use arrow keys to move') : step.title}
            onClick={() => select(step.key)}
            onDragOver={allowAgentDrop} onDrop={event => receiveAgent(event, step.key)}
            onKeyDown={event => {
              const delta = moves[event.key as keyof typeof moves];
              if (!editable || linkSource || !delta) return;
              event.preventDefault();
              select(step.key);
              move(step.key, position(current.x + delta.x, current.y + delta.y));
            }}
            onPointerDown={event => {
              if (!editable || linkSource || event.button !== 0) return;
              drag.current = { key: step.key, pointerId: event.pointerId, x: event.clientX, y: event.clientY };
              event.currentTarget.setPointerCapture?.(event.pointerId);
              select(step.key);
            }}
            onPointerMove={event => {
              const saved = drag.current;
              if (saved?.pointerId !== event.pointerId || Math.hypot(event.clientX - saved.x, event.clientY - saved.y) < 5) return;
              const next = pointAt(event);
              if (next) setDragAt({ key: step.key, point: next });
            }}
            onPointerUp={event => {
              const saved = drag.current;
              if (saved?.pointerId === event.pointerId && Math.hypot(event.clientX - saved.x, event.clientY - saved.y) >= 5) {
                const next = pointAt(event);
                if (next) move(step.key, next);
              }
              drag.current = undefined;
              setDragAt(undefined);
            }}
            onPointerCancel={() => { drag.current = undefined; setDragAt(undefined); }}>
            <strong>{step.title || t('未命名步骤', 'Untitled step')}</strong>
            <span>{step.assigneeId ? name(step.assigneeId) : t('未指派成员', 'No assignee')}</span>
            <small>{taskState(active)}</small>
          </button>;
        })}
      </div>
    </div>
  </div>;
}

function StepInspector({ plan, step, agents, attachments, sharedFiles, editable, compare, name, change, remove, move }: {
  plan: WorkbenchPlan; step: PublicationStep; agents: RunAgent[]; editable: boolean; compare: boolean;
  attachments: RoomAttachment[]; sharedFiles: CollabFile[];
  name(id: string): string; change(values: Partial<PublicationStep>): void; remove(): void; move(point: Position): void;
}) {
  const options = agents.filter(agent => step.permission === 'read' || agent.publicationWrite === true);
  const location = plan.layout?.[step.key] ?? { x: 0, y: 0 };
  const selectedAttachments = step.attachmentIds ?? [];
  const selectedFiles = step.fileIds ?? [];
  const encoder = new TextEncoder();
  const sharedBytes = sharedFiles.reduce((sum, file) => sum + (selectedFiles.includes(file.id) ? encoder.encode(file.text).length : 0), 0);
  const selectedBytes = attachments.reduce((sum, file) => sum + (selectedAttachments.includes(file.id) ? file.size : 0), sharedBytes);
  return <fieldset className="run-step-inspector" disabled={!editable}>
    <legend>{t('步骤属性', 'Step properties')}</legend>
    <label>{t('标题', 'Title')}<input value={step.title} maxLength={160} onChange={event => change({ title: event.target.value })} /></label>
    <label>{t('负责成员', 'Assignee')}<select value={step.assigneeId} onChange={event => change({ assigneeId: event.target.value })}>
      <option value="">{t('选择成员', 'Choose an agent')}</option>
      {step.assigneeId && !options.some(agent => agent.id === step.assigneeId) &&
        <option value={step.assigneeId} disabled>{name(step.assigneeId)} · {t('当前不可用', 'Unavailable')}</option>}
      {options.map(agent => <option key={agent.id} value={agent.id}>{agent.name}</option>)}
    </select></label>
    <label>{t('执行权限', 'Execution permission')}<select value={step.permission} disabled={compare || !editable}
      onChange={event => change({ permission: event.target.value === 'write' ? 'write' : 'read' })}>
      <option value="read">{t('只读', 'Read only')}</option><option value="write">{t('隔离工作树修改', 'Edit in an isolated worktree')}</option>
    </select></label>
    <label>{t('文件范围（每行一个相对路径）', 'File scope (one relative path per line)')}<textarea rows={2}
      value={step.paths.join('\n')} onChange={event => change({ paths: event.target.value.split('\n') })} /></label>
    <label>{t('交付物', 'Deliverable')}<textarea rows={2} maxLength={2000} value={step.deliverable}
      onChange={event => change({ deliverable: event.target.value })} /></label>
    {(editable && attachments.length > 0 || selectedAttachments.length > 0) && <details className="run-step-attachments" open={selectedAttachments.length > 0 || undefined}>
      <summary>{t('聊天室附件', 'Chat attachments')}{selectedAttachments.length > 0 && ` · ${selectedAttachments.length}`}</summary>
      <p className="collab-meta">{t('只会传送选中的 UTF-8 文本。', 'Only selected UTF-8 text files are sent.')}</p>
      <div className="run-step-dependencies">{attachments.filter(file => editable || selectedAttachments.includes(file.id)).map(file => {
        const checked = selectedAttachments.includes(file.id);
        const supported = isRoomTaskText(file);
        return <label key={file.id} className="collab-check"><input type="checkbox" checked={checked}
          disabled={!supported || !checked && (selectedAttachments.length >= ROOM_ATTACHMENT_MAX_TASK_FILES || selectedBytes + file.size > ROOM_ATTACHMENT_MAX_TASK_BYTES)}
          onChange={event => change({ attachmentIds: event.target.checked ? [...selectedAttachments, file.id] : selectedAttachments.filter(id => id !== file.id) })} />
          <span>{file.name}{!supported && t(' · 此节点仅接收文本', ' · Text inputs only')}</span></label>;
      })}</div>
    </details>}
    {(editable && sharedFiles.length > 0 || selectedFiles.length > 0) && <details className="run-step-attachments" open={selectedFiles.length > 0 || undefined}>
      <summary>{t('项目共享文件', 'Project files')}{selectedFiles.length > 0 && ` · ${selectedFiles.length}`}</summary>
      <div className="run-step-dependencies">{sharedFiles.filter(file => editable || selectedFiles.includes(file.id)).map(file => {
        const checked = selectedFiles.includes(file.id);
        return <label key={file.id} className="collab-check"><input type="checkbox" checked={checked}
          disabled={!checked && selectedBytes + encoder.encode(file.text).length > COLLAB_TASK_MAX_FILE_BYTES}
          onChange={event => change({ fileIds: event.target.checked ? [...selectedFiles, file.id] : selectedFiles.filter(id => id !== file.id) })} />
          <span>{file.name}</span></label>;
      })}</div>
    </details>}
    {!compare && plan.steps.length > 1 && <fieldset className="run-step-dependencies">
      <legend>{t('前置步骤', 'Prerequisites')}</legend>
      {plan.steps.filter(candidate => candidate.key !== step.key).map(candidate => <label key={candidate.key} className="collab-check">
        <input type="checkbox" checked={step.dependsOn.includes(candidate.key)} disabled={dependsOn(plan.steps, candidate.key, step.key)}
          onChange={event => change({ dependsOn: event.target.checked ? [...step.dependsOn, candidate.key] : step.dependsOn.filter(key => key !== candidate.key) })} />
        {candidate.title || candidate.key}
      </label>)}
    </fieldset>}
    {editable && <div className="run-step-tools">
      {([[t('左移', 'Move left'), '←', moves.ArrowLeft], [t('右移', 'Move right'), '→', moves.ArrowRight],
        [t('上移', 'Move up'), '↑', moves.ArrowUp], [t('下移', 'Move down'), '↓', moves.ArrowDown]] as const).map(([label, glyph, delta]) => {
        const next = position(location.x + delta.x, location.y + delta.y);
        return <button type="button" key={label} aria-label={label} title={label} disabled={at(location, next)}
          onClick={() => move(next)}>{glyph}</button>;
      })}
      <button type="button" className="run-remove-step" onClick={remove}>{t('移除步骤', 'Remove step')}</button>
    </div>}
  </fieldset>;
}

function RunPlan({ run, tasks, agents, attachments, sharedFiles, attachmentForRun, clearAttachment, viewerId, name, busy, commit, projectId, divider }: {
  divider: ReactNode;
  run: Run; tasks: CollabTask[]; agents: RunAgent[]; viewerId?: string; name(id: string): string;
  attachments: RoomAttachment[]; sharedFiles: CollabFile[]; attachmentForRun?: RoomAttachment; clearAttachment?(): void;
  busy: boolean; commit: Commit; projectId: string;
}) {
  const brief = run.plan?.brief ?? { constraints: run.constraints ?? '', acceptance: run.acceptance ?? '' };
  const initial = { ...startingPlan(run.plan), brief };
  const [draft, setDraft] = useState<{ base: WorkbenchPlan; revision: number; plan: WorkbenchPlan }>();
  const [picked, setPicked] = useState<string>();
  const [linkSource, setLinkSource] = useState<string>();
  const [selectedLink, setSelectedLink] = useState<PlanLink>();
  const [notice, setNotice] = useState('');
  const [check, setCheck] = useState(false);
  const [replanCoordinator, setReplanCoordinator] = useState('');
  const [inspectorOpen, setInspectorOpen] = useState(true);
  const dirty = !!draft && JSON.stringify(draft.plan) !== JSON.stringify(draft.base);
  const conflict = dirty && draft.revision !== run.revision;
  const plan = dirty ? draft.plan : initial;
  const selected = plan.steps.find(step => step.key === picked) ?? plan.steps[0];
  const author = viewerId === run.authorId;
  const editable = author && (run.status === 'proposed' || run.status === 'blocked') && !run.confirmedAt;
  const compare = run.mode === 'compare';
  const eligible = agents.filter(agent => agent.online !== false && agent.publicationRead === true);
  const assignees = new Set(plan.steps.map(step => step.assigneeId));
  const reviewerOptions = eligible.filter(agent => !assignees.has(agent.id));
  const steps = plan.steps.map(step => ({ ...step, title: step.title.trim(), deliverable: step.deliverable.trim(),
    paths: step.paths.map(path => path.trim()).filter(Boolean) }));
  const proposal = { steps, reviewerId: plan.reviewerId, layout: plan.layout, brief: plan.brief && {
    constraints: plan.brief.constraints.trim(), acceptance: plan.brief.acceptance.trim() } };
  let issue = '';
  if (editable) {
    try {
      validatePublicationPlan(proposal, agents.map(agent => ({ ...agent, aliases: [] })), run.mode, true);
    } catch (error) {
      issue = publicationIssue(error instanceof Error ? error.message : 'collab_publication_invalid_plan');
    }
  }
  const canSave = editable && !busy && !conflict && (dirty || !run.plan) && !issue;
  const address = { projectId, publicationId: run.id, revision: run.revision };
  const taskByStep = new Map(tasks.flatMap(task => task.publicationStepKey ? [[task.publicationStepKey, task] as const] : []));

  function setPlan(update: WorkbenchPlan | ((previous: WorkbenchPlan) => WorkbenchPlan)) {
    setDraft({ base: dirty ? draft.base : initial, revision: dirty ? draft.revision : run.revision,
      plan: typeof update === 'function' ? update(plan) : update });
    setNotice('');
  }

  function addStep(agentId?: string, target?: Position) {
    if (plan.steps.length >= maxSteps) {
      setNotice(t('每个方案最多八个步骤。', 'A plan can have up to eight steps.'));
      return;
    }
    let suffix = 1;
    while (plan.steps.some(step => step.key === `step-${suffix}`)) suffix++;
    const key = `step-${suffix}`;
    const layout = plan.layout ?? {};
    const assignee = agentId ?? (compare ? eligible.find(agent => agent.publicationWrite && !assignees.has(agent.id) && agent.id !== plan.reviewerId)?.id : undefined);
    const spot = target && !Object.values(layout).some(other => at(target, other)) ? target : firstFree(layout);
    setPlan({ ...plan, steps: [...plan.steps, { key, title: '', assigneeId: assignee ?? '', permission: compare ? 'write' : 'read',
      paths: [], dependsOn: [], deliverable: '' }],
      layout: { ...layout, [key]: spot } });
    setPicked(key);
  }

  function assignAgent(agentId: string, point?: Position, stepKey?: string) {
    const agent = eligible.find(item => item.id === agentId);
    const step = plan.steps.find(item => item.key === stepKey);
    if (!agent || agentId === plan.reviewerId ||
      ((compare || step?.permission === 'write') && agent.publicationWrite !== true) ||
      (compare && plan.steps.some(item => item.key !== stepKey && item.assigneeId === agentId))) {
      setNotice(t('这个 Agent 无法接手该步骤。请核对项目权限和独立复查员。', 'This agent cannot take this step. Check its capabilities and the independent reviewer.'));
      return;
    }
    if (!step) return addStep(agentId, point);
    setPlan({ ...plan, steps: plan.steps.map(item => item.key === step.key ? { ...item, assigneeId: agentId } : item) });
    setPicked(step.key);
  }

  function pickStep(key: string) {
    setPicked(key);
    setSelectedLink(undefined);
    if (!linkSource) return;
    if (dependsOn(plan.steps, linkSource, key)) {
      setNotice(t('这条依赖会形成循环。请选择其他步骤。', 'That connection would create a cycle. Choose a different step.'));
      return;
    }
    const target = plan.steps.find(step => step.key === key);
    if (!target) return;
    if (!target.dependsOn.includes(linkSource)) setPlan({ ...plan, steps: plan.steps.map(step => step.key === key
      ? { ...step, dependsOn: [...step.dependsOn, linkSource] } : step) });
    setSelectedLink({ source: linkSource, target: key });
    setLinkSource(undefined);
  }

  function removeLink({ source, target }: PlanLink) {
    setPlan({ ...plan, steps: plan.steps.map(step => step.key === target
      ? { ...step, dependsOn: step.dependsOn.filter(parent => parent !== source) } : step) });
    setSelectedLink(undefined);
  }

  function arrange() {
    const ordered: PublicationStep[] = [];
    while (ordered.length < plan.steps.length) {
      const next = plan.steps.find(step => !ordered.includes(step) && step.dependsOn.every(parent => ordered.some(previous => previous.key === parent)));
      if (!next) return;
      ordered.push(next);
    }
    setPlan({ ...plan, layout: startingPlan({ ...plan, steps: ordered, layout: undefined }).layout });
  }

  function move(key: string, point: Position) {
    setPlan(previous => {
      const layout = { ...previous.layout };
      const from = layout[key];
      if (!from || at(from, point)) return previous;
      const occupied = Object.keys(layout).find(other => other !== key && at(layout[other], point));
      if (occupied) layout[occupied] = from;
      layout[key] = point;
      return { ...previous, layout };
    });
  }

  function remove(key: string) {
    const layout = { ...plan.layout };
    delete layout[key];
    setPlan({ ...plan, layout, steps: plan.steps.filter(step => step.key !== key).map(step => ({
      ...step, dependsOn: step.dependsOn.filter(parent => parent !== key),
    })) });
    if (linkSource === key) setLinkSource(undefined);
    if (selectedLink?.source === key || selectedLink?.target === key) setSelectedLink(undefined);
  }

  const replanControls = author && run.canReplan && <div className="run-plan-toolbar">
    <label>{t('换总指挥', 'Change coordinator')}<select value={replanCoordinator} disabled={busy || dirty}
      onChange={event => setReplanCoordinator(event.target.value)}>
      <option value="">{t('沿用本次总指挥', 'Keep this run’s coordinator')}</option>
      {eligible.map(agent => <option key={agent.id} value={agent.id}>{agent.name}</option>)}
    </select></label>
    <button type="button" disabled={busy || dirty} onClick={() => void commit('collab.replanPublication',
      { ...address, ...(replanCoordinator && { coordinatorId: replanCoordinator }) })}>{t('重新规划', 'Replan')}</button>
    {!run.manual && <button type="button" disabled={busy || dirty} onClick={() => void commit('collab.replanPublication',
      { ...address, manual: true })}>{t('转为手工编排', 'Switch to a manual plan')}</button>}
  </div>;
  if (!run.plan && !editable) return replanControls || null;

  return <section className="run-plan" aria-label={t('方案工作区', 'Plan workspace')}>
    <div className="run-section-heading run-pane-heading">
      <h4>{t('分工画布', 'Assignment canvas')}</h4>
      {selected && <button type="button" aria-expanded={inspectorOpen} onClick={() => setInspectorOpen(previous => !previous)}>
        {inspectorOpen ? t('收起步骤属性', 'Hide step properties') : t('显示步骤属性', 'Show step properties')}</button>}
    </div>
    {editable && <div className="run-plan-toolbar run-graph-actions">
      <button type="button" disabled={busy || plan.steps.length >= maxSteps} onClick={() => addStep()}>{t('添加步骤', 'Add step')}</button>
      <button type="button" disabled={busy || plan.steps.length < 2} onClick={arrange}>{t('自动排列', 'Auto-arrange')}</button>
      {!compare && <button type="button" disabled={busy || !selected || plan.steps.length < 2} aria-pressed={Boolean(linkSource)}
        onClick={() => { setLinkSource(linkSource ? undefined : selected?.key); setNotice(''); }}>{linkSource
          ? t('取消连接', 'Cancel connection') : t('连接选中步骤', 'Connect selected step')}</button>}
      <button type="button" disabled={busy} onClick={() => setCheck(true)}>{t('检查方案', 'Check plan')}</button>
    </div>}
    {linkSource && <p className="collab-meta" role="status">{t('点击后续步骤，或用 Tab 移到步骤并按 Enter。', 'Choose the following step by clicking it or pressing Enter when it has focus.')}</p>}
    {notice && <p className="collab-error" role="status">{notice}</p>}
    {editable && attachmentForRun && isRoomTaskText(attachmentForRun) && <button type="button"
      disabled={busy || !selected || (selected.attachmentIds?.length ?? 0) >= ROOM_ATTACHMENT_MAX_TASK_FILES || selected.attachmentIds?.includes(attachmentForRun.id)}
      onClick={() => {
        if (!selected) return;
        setPlan({ ...plan, steps: plan.steps.map(step => step.key === selected.key ?
          { ...step, attachmentIds: [...(step.attachmentIds ?? []), attachmentForRun.id] } : step) });
        clearAttachment?.();
      }}>{t('把附件加入当前步骤', 'Attach the file to the selected step')}</button>}
    {check && <p className={issue ? 'collab-error' : 'collab-meta'} role="status">{issue || t('方案通过检查。保存后即可确认。', 'Plan checks passed. Save it before confirmation.')}</p>}
    {conflict && <div className="run-draft-conflict" role="status">
      <p>{t('此方案有新版本。你可以查看新版，或把当前编辑重新应用到新版草稿，再检查并保存。', 'A newer plan is available. Load it, or reapply your changes to the latest draft before checking and saving.')}</p>
      <div className="run-plan-toolbar">
        <button type="button" disabled={busy} onClick={() => { setDraft(undefined); setLinkSource(undefined); setSelectedLink(undefined); }}>{t('查看最新方案', 'Load latest plan')}</button>
        <button type="button" disabled={busy} onClick={() => setDraft({ base: initial, revision: run.revision, plan })}>{t('重新应用我的编辑', 'Reapply my changes')}</button>
      </div>
    </div>}
    {editable && <div className="run-agent-palette" role="group" aria-label={t('参与 Agent', 'Available agents')}>
      {(compare ? eligible.filter(agent => agent.publicationWrite) : eligible).map(agent => <button key={agent.id} type="button"
        disabled={busy || agent.id === plan.reviewerId} draggable={!busy && agent.id !== plan.reviewerId}
        title={t('点击添加，拖到卡片可改派', 'Click to add, or drop on a step to reassign')}
        onDragStart={event => { event.dataTransfer.setData(agentDragType, agent.id); event.dataTransfer.effectAllowed = 'copy'; }}
        onClick={() => assignAgent(agent.id)}><strong>{agent.name}</strong>
        <small>{agent.publicationWrite ? t('可编辑仓库', 'Repository write') : t('只读', 'Read only')}</small></button>)}
    </div>}
    {editable && <details className="run-plan-brief" open={!plan.brief?.acceptance || undefined}>
      <summary>{t('限制与验收标准', 'Constraints and acceptance')}</summary>
      <label>{t('限制', 'Constraints')}<textarea maxLength={2000} rows={2} value={plan.brief?.constraints ?? ''} disabled={busy}
        onChange={event => setPlan({ ...plan, brief: { constraints: event.target.value, acceptance: plan.brief?.acceptance ?? '' } })} /></label>
      <label>{t('验收标准', 'Acceptance criteria')}<textarea maxLength={2000} rows={3} value={plan.brief?.acceptance ?? ''} disabled={busy}
        onChange={event => setPlan({ ...plan, brief: { constraints: plan.brief?.constraints ?? '', acceptance: event.target.value } })} /></label>
    </details>}
    <div className="run-plan-grid" data-inspector={Boolean(inspectorOpen && selected)}>
      <StepGraph plan={plan} selected={selected?.key} editable={editable && !busy} linkSource={linkSource} selectedLink={selectedLink}
        taskByStep={taskByStep} name={name} select={pickStep} move={move} pickLink={link => { setSelectedLink(link); setLinkSource(undefined); }}
        dropAgent={(id, point, key) => assignAgent(id, point, key)} />
      {selected && inspectorOpen && divider}
      {selected && <aside hidden={!inspectorOpen} className="run-inspector-pane" aria-label={t('步骤属性', 'Step properties')}><StepInspector plan={plan} step={selected} agents={eligible} attachments={attachments} sharedFiles={sharedFiles} name={name} editable={editable && !busy}
        compare={compare} remove={() => remove(selected.key)} move={point => move(selected.key, point)}
        change={values => { setSelectedLink(undefined); setPlan(previous => ({ ...previous, steps: previous.steps.map(step =>
          step.key === selected.key ? { ...step, ...values } : step) })); }} /></aside>}
    </div>
    {selectedLink && <div className="run-link-details">
      <p>{t('前置步骤完成后启动后续步骤。', 'The following step starts after its prerequisite completes.')}{' '}
        {plan.steps.find(step => step.key === selectedLink.source)?.title || selectedLink.source} → {plan.steps.find(step => step.key === selectedLink.target)?.title || selectedLink.target}</p>
      {editable && <button type="button" disabled={busy} onClick={() => removeLink(selectedLink)}>{t('移除这条依赖', 'Remove this dependency')}</button>}
    </div>}
    {editable && <div className="run-plan-footer">
      <label>{t('独立复查员', 'Independent reviewer')}<select value={plan.reviewerId} disabled={busy}
        onChange={event => setPlan({ ...plan, reviewerId: event.target.value })}>
        <option value="">{t('选择复查员', 'Choose a reviewer')}</option>
        {plan.reviewerId && !reviewerOptions.some(agent => agent.id === plan.reviewerId) &&
          <option value={plan.reviewerId} disabled>{name(plan.reviewerId)} · {t('无法担任独立复查员', 'Ineligible for independent review')}</option>}
        {reviewerOptions.map(agent => <option key={agent.id} value={agent.id}>{agent.name}</option>)}
      </select></label>
      <div className="run-plan-toolbar">
        {replanControls}
        {run.previousPlan && <button type="button" disabled={busy || dirty} onClick={() => void commit('collab.updatePublicationPlan',
          { ...address, restorePrevious: true })}>{t(`恢复方案 v${run.previousPlan.revision}`, `Restore plan v${run.previousPlan.revision}`)}</button>}
        <button type="button" disabled={!canSave}
          onClick={async () => {
            const updated = await commit('collab.updatePublicationPlan', { ...address, plan: proposal });
            if (updated) { setDraft(undefined); setCheck(false); }
          }}>
          {t('保存方案', 'Save plan')}</button>
        <button type="button" className="collab-primary" disabled={busy || dirty || !run.plan || !!run.blocker}
          onClick={() => void commit('collab.confirmPublication', address)}>{t('确认方案并开工', 'Confirm plan and start')}</button>
      </div>
    </div>}
  </section>;
}

function CandidateComparison({ run, tasks, projectId, viewerId, busy, name, commit, loadPatch }: {
  run: Run; tasks: CollabTask[]; projectId: string; viewerId?: string; busy: boolean;
  name(id: string): string; commit: Commit; loadPatch(taskId: string): Promise<string>;
}) {
  const candidates = tasks.filter(task => task.publicationRole === 'work');
  const terminal = candidates.every(task => task.status === 'completed' || task.status === 'failed');
  if (candidates.length === 0) return null;

  return <section className="run-compare" aria-label={t('候选交付对比', 'Compare candidate deliveries')}>
    <div className="run-section-heading"><h4>{t('候选交付', 'Candidate deliveries')}</h4></div>
    {!terminal && !run.selectedCandidateId && <p className="collab-meta">{t('可以等待其他候选。现在选定会关闭尚未认领的候选，已认领的候选可以完成。', 'You can wait for the other candidates. Selecting now closes unclaimed candidates while running candidates may finish.')}</p>}
    <div className="run-candidates">
      {candidates.map(task => {
        const hash = task.status === 'completed' ? task.worktreePatchHash : undefined;
        const chosen = run.selectedCandidateId === task.id;
        const selectable = !run.selectedCandidateId && run.status === 'executing' && viewerId === run.authorId;
        return <article className="run-candidate" key={task.id} data-chosen={chosen || undefined}>
          <div className="run-section-heading">
            <h5>{task.title}</h5>
            <span className={'run-status ' + task.status}>{chosen ? t('已选定', 'Selected') : taskState(task)}</span>
          </div>
          {task.targetDeviceId && <p className="collab-meta">{name(task.targetDeviceId)}</p>}
          {hash && <>
            <p className="collab-meta">{t('补丁校验值', 'Patch digest')} · <code>{hash.slice(0, 12)}</code></p>
            <PublishedPatch key={hash} load={() => loadPatch(task.id)} />
          </>}
          {!!task.publicationTests?.length && <ul className="run-test-records" aria-label={t('测试记录', 'Test records')}>
            {task.publicationTests.map((test, index) => <li key={index}><code>{test.command}</code>
              <span className={test.exitCode === 0 ? '' : 'collab-error'}>{t('退出码 ', 'Exit code ')}{test.exitCode}</span>
            </li>)}
          </ul>}
          {task.status === 'completed' && !task.publicationTests?.length && <p className="collab-meta">
            {t('未上报测试记录。', 'No test records reported.')}</p>}
          {task.status === 'failed' && task.result && <p className="collab-error">{publicationIssue(task.result)}</p>}
          {hash && selectable && <button type="button" disabled={busy} onClick={() => void commit('collab.choosePublicationCandidate',
            { projectId, publicationId: run.id, revision: run.revision, taskId: task.id, patchHash: hash })}>
            {t('选定并交给独立复查', 'Select for independent review')}</button>}
        </article>;
      })}
    </div>
    <PublicationCandidateReview projectId={projectId} run={run} candidates={candidates} viewerId={viewerId} reviewTask={tasks.find(task => task.publicationRole === 'review')}
      busy={busy} commit={commit} loadPatch={loadPatch} />
  </section>;
}

function WorkerReports({ task, projectId, author, busy, commit, attachmentAccess }: {
  task: CollabTask; projectId: string; author: boolean; busy: boolean; commit: Commit; attachmentAccess?: AttachmentAccess;
}) {
  if (!task.workerEvents?.length && !task.workerHistory?.length) return null;
  return <section className="run-evidence run-worker-report" aria-label={t('Worker 回报', 'Worker reports')}>
      {task.workerEvents?.map(event => {
        const awaiting = task.status === 'running' && event.attempt === task.workerAttempt && event.reply === undefined;
        return <div className="run-worker-event" key={`${event.attempt}:${event.id}`}>
          <strong>{event.event === 'ask' ? t('提问', 'Question') : t('阻塞升级', 'Escalation')}</strong>
          <p>{event.message}</p>
          {event.reply !== undefined ? <p><strong>{t('答复', 'Answer')}</strong> · {event.reply}</p> : awaiting && author ?
            <form className="collab-fields" onSubmit={submit => {
              submit.preventDefault();
              const reply = String(new FormData(submit.currentTarget).get('reply') ?? '').trim();
              if (reply && !busy) void commit('collab.replyWorkerEvent', { projectId, taskId: task.id, eventId: event.id, reply });
            }}><label>{t('答复 Worker', 'Answer worker')}<textarea name="reply" required maxLength={1200} rows={2} disabled={busy} /></label>
              <button type="submit" className="collab-primary" disabled={busy}>{t('答复并继续', 'Answer and resume')}</button></form>
            : <p className="collab-meta">{awaiting ? t('正在等待发布者答复', 'Waiting for the publisher') : t('此次执行已结束', 'This attempt ended')}</p>}
        </div>;
      })}
      {task.workerHistory?.map(item => <details key={item.attempt}>
        <summary>{t(`第 ${item.attempt} 次执行回执`, `Attempt ${item.attempt} receipt`)}</summary>
        <div className="progress-markdown"><MessageMarkdown text={item.result} highlightCode /></div>
        {!!item.artifacts?.length && <RoomAttachmentList files={item.artifacts} access={attachmentAccess} />}
      </details>)}
  </section>;
}

function RunContext({ run, name }: { run: Run; name(id: string): string }) {
  const brief = run.plan?.brief ?? run;
  return <aside className="run-context-panel" aria-label={t('作业详情', 'Run details')}>
    <header className="run-pane-heading"><h4>{t('作业详情', 'Run details')}</h4></header>
    <dl><dt>{t('发布者', 'Publisher')}</dt><dd>{run.authorName}</dd>
      {run.coordinatorId && <><dt>{t('总指挥', 'Coordinator')}</dt><dd>{name(run.coordinatorId)}</dd></>}
      {run.plan?.reviewerId && <><dt>{t('独立复查', 'Independent review')}</dt><dd>{name(run.plan.reviewerId)}</dd></>}
      {run.plan?.baseline && <><dt>{t('基线', 'Base')}</dt><dd><code title={run.plan.baseline}>{run.plan.baseline.slice(0, 12)}</code></dd></>}
    </dl>
    {(brief.constraints || brief.acceptance) && <dl className="run-context-brief">
      {brief.constraints && <><dt>{t('限制', 'Constraints')}</dt><dd>{brief.constraints}</dd></>}
      {brief.acceptance && <><dt>{t('验收标准', 'Acceptance criteria')}</dt><dd>{brief.acceptance}</dd></>}
    </dl>}
  </aside>;
}

function RunDelivery({ run, tasks, projectId, author, busy, name, commit }: {
  run: Run; tasks: CollabTask[]; projectId: string; author: boolean; busy: boolean; name(id: string): string; commit: Commit;
}) {
  const [github, setGitHub] = useState(false);
  const task = tasks.find(item => item.id === run.deliveryTaskId);
  const address = { projectId, publicationId: run.id, revision: run.revision };
  const receipt = task?.deliveryReceipt;
  const readOnly = run.plan?.steps.every(step => step.permission === 'read');
  const awaitingWorkers = tasks.some(item => item.status === 'queued' || item.status === 'running');
  const worktrees = tasks.flatMap(item => [item.worktree, ...(item.workerHistory?.map(attempt => attempt.worktree) ?? [])]
    .flatMap(tree => tree ? [{ ...tree, title: item.title, deviceId: item.targetDeviceId, running: item.status === 'running' && item.worktree?.path === tree.path }] : []));
  const prStates = { draft: t('草稿', 'Draft'), open: t('开放', 'Open'), closed: t('已关闭', 'Closed'), merged: t('已合并', 'Merged') };
  const checkStates = { pending: t('检查进行中', 'Checks pending'), passed: t('检查通过', 'Checks passed'),
    failed: t('检查失败', 'Checks failed'), none: t('无检查结果', 'No checks reported') };
  return <section className="run-evidence run-delivery" aria-label={t('交付与归档', 'Delivery and archive')}>
    <div className="run-section-heading"><h4>{t('交付与归档', 'Delivery and archive')}</h4>
      {run.archivedAt ? <span className="run-status completed">{t('已归档', 'Archived')}</span>
        : task && <span className={'run-status ' + task.status}>{statusLabels[task.status]}</span>}</div>
    {receipt ? <>
      <p>{t('提交', 'Commit')} <code>{receipt.commit}</code></p>
      <p>{t('分支', 'Branch')} <code>{receipt.branch}</code></p>
      {receipt.pr && <p><a href={receipt.pr} target="_blank" rel="noreferrer">{t('打开 GitHub PR', 'Open PR on GitHub')}</a>
        {receipt.prStatus ? <> · {prStates[receipt.prStatus.state]} · {checkStates[receipt.prStatus.checks]} · <time
          dateTime={new Date(receipt.prStatus.checkedAt).toISOString()}>{new Date(receipt.prStatus.checkedAt).toLocaleString(dateLocale)}</time></>
          : <> · {t('等待核对状态', 'Status awaiting verification')}</>}</p>}
      {task?.status === 'failed' && <p className="collab-error">{publicationIssue(task.result.split('\n')[0])}</p>}
      {run.archivedAt ? <p className="collab-meta"><time dateTime={new Date(run.archivedAt).toISOString()}>{new Date(run.archivedAt).toLocaleString(dateLocale)}</time></p>
        : author && <div className="run-plan-toolbar">
          {receipt.pr && <button type="button" disabled={busy || task?.status === 'queued' || task?.status === 'running'}
            onClick={() => void commit('collab.refreshPublicationDelivery', address)}>{t('刷新 PR 与检查状态', 'Refresh PR and checks')}</button>}
          <button type="button" disabled={busy || awaitingWorkers || task?.status !== 'completed' || Boolean(receipt.pr && receipt.prStatus?.state !== 'merged')}
            onClick={() => void commit('collab.archivePublication', address)}>{t('归档 Run', 'Archive run')}</button>
        </div>}
    </> : task ? <>
      {task.deliveryTarget && <p className="collab-meta"><code>{task.deliveryTarget.repo}</code> · <code>{task.deliveryTarget.base}</code></p>}
      <p className="collab-meta">{t('交付分支', 'Delivery branch')} · <code>aianywhere/delivery-{task.id}</code></p>
      {task.status === 'failed' && <><p className="collab-error">{publicationIssue(task.result.split('\n')[0])}</p>
        {author && <button type="button" disabled={busy} onClick={() => void commit('collab.retryTask', { projectId, taskId: task.id })}>
          {t('重试交付', 'Retry delivery')}</button>}</>}
    </> : readOnly ? <>
      <p className="collab-meta">{t('只读任务已通过复查，交付物保存在评审页。', 'The read-only run passed review. Find its reports under Review.')}</p>
      {author && !run.archivedAt && <button type="button" disabled={busy || awaitingWorkers}
        onClick={() => void commit('collab.archivePublication', address)}>{t('归档 Run', 'Archive run')}</button>}
    </> : author ? <form className="collab-fields" onSubmit={event => {
      event.preventDefault();
      if (busy) return;
      const form = new FormData(event.currentTarget);
      const target = { repo: String(form.get('repo') ?? '').trim(), base: String(form.get('base') ?? '').trim() };
      if (!github || (target.repo && target.base)) void commit('collab.deliverPublication', { ...address, ...(github && { github: target }) });
    }}>
      <label className="collab-check"><input type="checkbox" disabled={busy} checked={github}
        onChange={event => setGitHub(event.target.checked)} />{t('同时创建 GitHub 草稿 PR', 'Also open a draft PR on GitHub')}</label>
      {github && <>
        <label>{t('GitHub 仓库', 'GitHub repository')}<input name="repo" maxLength={140} placeholder="owner/repo" required disabled={busy} /></label>
        <label>{t('目标分支', 'Base branch')}<input name="base" maxLength={128} required disabled={busy} /></label>
      </>}
      <button type="submit" className="collab-primary" disabled={busy}>{github ? t('生成提交并开草稿 PR', 'Commit and open draft PR') : t('生成 Git 提交', 'Create Git commit')}</button>
    </form> : <p className="collab-meta">{t('等待发布者交付。', 'Waiting for the publisher to deliver.')}</p>}
    {worktrees.length > 0 && <details className="publication-worktree">
      <summary>{t('保留的 Git worktree', 'Retained Git worktrees')} · {worktrees.length}</summary>
      <ul>{worktrees.map((tree, i) => <li key={`${tree.path}:${i}`}>
        <strong>{tree.title}</strong>{tree.deviceId && <> · {name(tree.deviceId)}</>}{tree.running && t(' · 执行中', ' · Running')}
        <div><code>{tree.path}</code></div><div><code>{tree.branch}</code></div>
      </li>)}</ul>
    </details>}
  </section>;
}

export function PublicationWorkbench({ project, agents, viewerId, flowOwner, selectedId, busy, initialExecution, request, attachmentForRun, clearAttachment,
  select, name, commit, loadPatch, openSection, navWidth = 232, resizeNav, externalNavigation }: RunProps) {
  const runOptions = { coordinatorId: project.coordinatorId, coordinatorName: project.coordinatorId ? name(project.coordinatorId) : undefined, agents };
  const [localCreating, setLocalCreating] = useState(false);
  const creating = externalNavigation?.creating ?? localCreating;
  const setCreating = externalNavigation?.onCreatingChange ?? setLocalCreating;
  const [contextWidth, setContextWidth] = useState(280);
  const contextDivider = <PaneDivider right width={contextWidth} resize={setContextWidth} />;
  const attachmentAccess = useRoomAttachmentAccess(project.id, request);
  const [sharedFiles, setSharedFiles] = useState<CollabFile[]>([]);
  useEffect(() => {
    if (!request) return;
    let current = true;
    request<{ files: CollabFile[] }>('collab.files.list', { projectId: project.id }).then(({ files }) => {
      if (current) setSharedFiles(files);
    }).catch(() => { if (current) setSharedFiles([]); });
    return () => { current = false; };
  }, [project.id, request]);
  const runs = [...(project.publications ?? [])].sort((a, b) => b.createdAt - a.createdAt);
  const run = runs.find(item => item.id === selectedId);
  const [view, setView] = useState<'canvas' | 'execution' | 'review' | 'delivery'>(() => initialExecution ? 'execution' : run?.archivedAt ? 'delivery' : 'canvas');
  const [taskId, setTaskId] = useState('');
  const tasks = run ? project.tasks.filter(task => task.publicationId === run.id) : [];
  const current = run ? currentTasks(run, tasks) : [];
  const workers = current.filter(task => task.publicationRole === 'work' || task.publicationRole === 'planner');
  const awaiting = workers.filter(needsReply);
  const work = workers.find(task => task.id === taskId) ?? awaiting[0] ?? workers.find(task => task.status === 'running') ?? workers[0];
  const reviewing = current.find(task => task.publicationRole === 'review');
  const receiptProps = { projectId: project.id, tasks, viewerId, name, busy, commit, loadPatch, attachmentAccess };
  const attachments = Array.from(new Map(project.roomMessages?.flatMap(message => message.attachments?.map(file => [file.id, file] as const) ?? [])).values()).reverse();
  const devices = agents.filter(agent => !agent.id.startsWith('api:'));
  const onlineCount = devices.filter(agent => agent.online).length;
  const channelCount = agents.length - devices.length;
  return <section className="run-workbench" data-external-navigation={!!externalNavigation} style={{ '--run-nav-width': navWidth + 'px', '--run-context-width': contextWidth + 'px' } as CSSProperties} aria-label={t('作业中心', 'Run center')}>
    {!externalNavigation && <RunSidebar project={project} runs={runs} currentId={selectedId} creating={creating} busy={busy} name={name}
      onCreate={() => setCreating(true)} select={id => {
        setCreating(false);
        setTaskId('');
        setView(runs.find(item => item.id === id)?.archivedAt ? 'delivery' : 'canvas');
        select(id);
      }} />}
    {!externalNavigation && resizeNav && <PaneDivider width={navWidth} resize={resizeNav} />}
    <div className="run-detail">
      {attachmentForRun && <div className="run-link-details" role="status">
        <p><strong>{attachmentForRun.name}</strong> · {isRoomTaskText(attachmentForRun)
          ? t('打开待确认的 Run，在画布选择要接收它的步骤。', 'Open a draft run and choose the step that should receive it.')
          : t('此类文件可在聊天室下载，当前任务资料支持 UTF-8 文本。', 'Download this file in chat. Tasks currently accept UTF-8 text inputs.')}</p>
        <button type="button" onClick={clearAttachment}>{t('取消选用附件', 'Clear file selection')}</button>
      </div>}
      {creating ? <PublicationForm projectId={project.id} busy={busy} commit={commit}
        runOptions={runOptions}
        close={(saved, id) => { setCreating(false); if (saved && id) { setView('canvas'); select(id); } }} />
        : !run && selectedId ? <div className="run-empty" role="status"><h3>{t('作业不可用', 'Run unavailable')}</h3>
          <button type="button" onClick={() => select('')}>{t('返回项目概览', 'Return to project overview')}</button></div>
        : !run ? <section className="run-home" aria-label={t('项目概览', 'Project overview')}>
          <header className="run-home-head"><h2>{t('项目概览', 'Project overview')}</h2>
            {!externalNavigation && <button type="button" className="collab-primary" disabled={busy} onClick={() => setCreating(true)}>
              <span aria-hidden="true">+</span> {t('新建作业', 'New run')}</button>}</header>
          {project.context && <details className="run-project-context"><summary>{t('项目上下文', 'Project context')}</summary><p>{project.context}</p></details>}
          <section className="run-home-panel"><header><h3>{t('最近作业', 'Recent runs')}</h3><span>{runs.length}</span></header>
            {runs.length ? <ul className="run-recent-list">{runs.slice(0, 5).map(item => <li key={item.id}>
              <button type="button" onClick={() => select(item.id)}><strong>{item.goal}</strong>
                <span>{item.archivedAt ? t('已归档', 'Archived') : publicationStages[item.status]}</span></button></li>)}</ul>
              : <p>{t('还没有作业。通过「新建作业」填写目标，再选择自动规划或手动分工。', 'No runs yet. Choose New run, describe the goal, then select automatic or manual planning.')}</p>}
          </section>
          <section className="run-home-panel"><header><h3>{t('项目成员', 'Project agents')}</h3>
            <span>{t(`${onlineCount} / ${devices.length} 台设备在线 · ${channelCount} 个通道已接入`,
              `${onlineCount} / ${devices.length} devices online · ${channelCount} channels connected`)}</span></header>
            {agents.length ? <ul className="run-agent-overview">{agents.map(agent => {
              const channel = agent.id.startsWith('api:');
              return <li key={agent.id}>
                <i className={channel ? 'channel' : agent.online ? 'online' : ''} aria-hidden="true" />
                <div><strong title={agent.name}>{agent.name}</strong>
                  <small>{agent.runtime && agent.runtime + ' · '}{channel ? t('已接入', 'Connected') : agent.online ? t('在线', 'Online') : t('离线', 'Offline')}</small>
                </div></li>;
            })}</ul>
              : <p>{t('在项目设置中启用执行设备或添加助手后，成员会显示在这里。', 'Enable a worker or add an assistant in project settings to see it here.')}</p>}
            {openSection && <div className="run-home-actions">
              <button type="button" onClick={() => openSection('room')}>{t('进入聊天室', 'Open chat room')}</button>
              <button type="button" onClick={() => openSection('settings')}>{t('管理项目成员', 'Manage project agents')}</button>
            </div>}
          </section>
        </section>
        : <>
          <header className="run-overview">
            <div className="run-overview-title">
              <h3>{run.goal}</h3>
              <span className={'run-status ' + run.status}>{run.archivedAt ? t('已归档', 'Archived') : publicationStages[run.status] ?? run.status}</span>
            </div>
            <RunStartGate projectId={project.id} runId={run.id} tasks={project.tasks} gateId={run.startGateId}
              locked={!!run.confirmedAt || !!run.archivedAt} owner={!!flowOwner} busy={busy} commit={commit} />
            <IssueLinks key={run.id} projectId={project.id} runId={run.id} links={run.issueLinks} busy={busy}
              editable={!!flowOwner || viewerId === run.authorId} commit={commit} />
            {run.blocker && <p className="publication-blocker" role="status">{publicationIssue(run.blocker)}</p>}
          </header>
          <nav className="run-view-tabs" aria-label={t('Run 详情', 'Run details')}>
            {([['canvas', t('画布', 'Canvas')], ['execution', t('执行', 'Execution')],
              ['review', t('评审', 'Review')], ['delivery', t('交付', 'Delivery')]] as const).map(([key, label]) =>
              <button type="button" key={key} aria-current={view === key ? 'page' : undefined} onClick={() => setView(key)}>{label}
                {key === 'execution' && awaiting.length > 0 && <span className="run-tab-count" aria-label={t('待处理事项', 'Pending requests')}>{awaiting.length}</span>}</button>)}
          </nav>
          <div className="run-view-body">
            <div hidden={view !== 'canvas'}>
              <RunPlan key={run.id} run={run} tasks={current} agents={agents} attachments={attachments} sharedFiles={sharedFiles} divider={contextDivider}
                attachmentForRun={attachmentForRun} clearAttachment={clearAttachment} viewerId={viewerId} name={name}
                busy={busy} commit={commit} projectId={project.id} />
            </div>
            {view === 'execution' && <>
              <div className="run-content-split">
                <section className="run-execution-pane" aria-label={t('Worker 执行', 'Worker execution')}>
                  {workers.length > 0 && <nav className="run-worker-tabs" aria-label={t('切换 Worker', 'Switch workers')}>
                    {workers.map(task => <button type="button" key={task.id} title={task.title}
                      aria-current={work?.id === task.id ? 'page' : undefined} onClick={() => setTaskId(task.id)}>
                      <span className={'run-status ' + (needsReply(task) ? 'blocked' : task.status)}>{task.title}</span>
                    </button>)}
                  </nav>}
                  {work ? <div className="run-pane-body">
                    <header className="run-section-heading"><h4>{work.title}</h4><span className={'run-status ' + (needsReply(work) ? 'blocked' : work.status)}>{taskState(work)}</span></header>
                    <p className="collab-meta">{(work.deviceId || work.targetDeviceId) && name(work.deviceId || work.targetDeviceId!)}</p>
                    <WorkerReports task={work} projectId={project.id} author={viewerId === run.authorId} busy={busy} commit={commit}
                      attachmentAccess={attachmentAccess} />
                    <PublicationCard {...receiptProps} publication={run} focusedTaskId={work.id} />
                  </div> : <p className="collab-meta run-pane-body">{t('确认方案后将在这里显示 Worker。', 'Workers appear here after the plan is confirmed.')}</p>}
                  {(run.round ?? 1) > 1 && <details className="run-past-rounds"><summary>{t('历史执行回执', 'Past execution reports')}</summary>
                    <PublicationCard {...receiptProps} publication={run} hidePlanActions />
                  </details>}
                </section>
                {contextDivider}<RunContext run={run} name={name} />
              </div>
            </>}
            {view === 'review' && <div className="run-content-split run-review-split"><div className="run-review-pane">
              {run.mode === 'compare' && <CandidateComparison run={run} tasks={current} viewerId={viewerId} busy={busy} name={name}
                commit={commit} loadPatch={loadPatch} projectId={project.id} />}
              {run.mode !== 'compare' && <PublicationCard {...receiptProps} publication={run} hidePlanActions />}
            </div>{contextDivider}{run.mode === 'compare' ? <aside className="run-context-panel" aria-label={t('独立复查', 'Independent review')}>
              <header className="run-pane-heading"><h4>{t('独立复查', 'Independent review')}</h4></header>
              {reviewing ? <div className="run-pane-body"><PublicationCard {...receiptProps} publication={run} focusedTaskId={reviewing.id} />
              </div> : <p className="collab-meta run-pane-body">{t('选定候选后开始独立复查。', 'Independent review starts after you select a candidate.')}</p>}
            </aside> : <RunContext run={run} name={name} />}</div>}
            {view === 'delivery' && <div className="run-content-split"><div className="run-pane-body">
              {run.status === 'completed' ?
              <RunDelivery key={run.id} run={run} tasks={tasks} name={name}
                projectId={project.id} author={viewerId === run.authorId} busy={busy} commit={commit} /> :
              <p className="collab-meta">{t('独立复查通过后可生成 Git 提交。', 'Create a Git commit after independent review passes.')}</p>}
            </div>{contextDivider}<RunContext run={run} name={name} /></div>}
          </div>
          <footer className="run-statusbar" aria-label={t('运行状态', 'Run status')}>
            <span>{t(`方案 v${run.revision}`, `Plan v${run.revision}`)}</span>
            {run.round && <span>{t(`第 ${run.round} 轮`, `Round ${run.round}`)}</span>}
            {run.plan?.baseline && <span>{t('基线', 'Base')} <code title={run.plan.baseline}>{run.plan.baseline.slice(0, 10)}</code></span>}
            {workers.length > 0 && <span>{t('完成', 'Done')} {workers.filter(task => task.status === 'completed').length}/{workers.length}</span>}
            {awaiting.length > 0 && <button type="button" onClick={() => { setTaskId(awaiting[0].id); setView('execution'); }}>
              {t(`${awaiting.length} 项待处理`, `${awaiting.length} awaiting action`)}</button>}
          </footer>
        </>}
    </div>
  </section>;
}
