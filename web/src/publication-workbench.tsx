import { useId, useRef, useState, type PointerEvent } from 'react';
import type { CollabProject, CollabPublication, CollabTask, PublicationAgent, PublicationPlan, PublicationStep } from '../../src/shared/collaboration';
import { PublishedPatch, statusLabels } from './collaboration-tasks';
import { t } from './i18n';
import { PublicationCard, PublicationForm, publicationIssue, publicationStages } from './room-publication';
import './publication-workbench.scss';

type Position = { x: number; y: number };
type WorkbenchPlan = PublicationPlan & { layout?: Record<string, Position> };
type Run = CollabPublication & {
  coordinatorId?: string;
  manual?: boolean;
  mode?: 'compare';
  selectedCandidateId?: string;
  plan?: WorkbenchPlan;
};
export type RunProject = CollabProject & { coordinatorId?: string; publications?: Run[] };
export type RunAgent = PublicationAgent & { id: string; name: string };

type Commit = (action: string, payload: Record<string, unknown>) => Promise<CollabProject | undefined>;
type RunProps = {
  project: RunProject;
  agents: RunAgent[];
  viewerId?: string;
  selectedId: string;
  busy: boolean;
  select(id: string): void;
  name(id: string): string;
  commit: Commit;
  loadPatch(taskId: string): Promise<string>;
};

const columns = 3;
const maxSteps = 8;
const rowHeight = 78;
const graphWidth = 600;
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
  return task.status === 'running' && task.approval?.decision === null ? t('等待批准', 'Awaiting approval') : statusLabels[task.status];
}

function StepGraph({ plan, selected, editable, taskByStep, name, select, move }: {
  plan: WorkbenchPlan; selected?: string; editable: boolean; taskByStep: Map<string, CollabTask>;
  name(id: string): string; select(key: string): void; move(key: string, point: Position): void;
}) {
  const arrowId = useId();
  const canvas = useRef<HTMLDivElement>(null);
  const drag = useRef<{ key: string; pointerId: number; x: number; y: number }>();
  const [dragAt, setDragAt] = useState<{ key: string; point: Position }>();
  const layout = plan.layout ?? {};
  const rows = Math.min(maxSteps, Math.max(plan.steps.length + 1, 2, ...Object.values(layout).map(point => point.y + 1)));
  const height = rows * rowHeight;
  const locations = { ...layout, ...(dragAt && { [dragAt.key]: dragAt.point }) };

  function pointAt(event: PointerEvent<HTMLButtonElement>) {
    const rect = canvas.current?.getBoundingClientRect();
    if (!rect || rect.width === 0) return;
    return position(Math.floor((event.clientX - rect.left) * columns / rect.width),
      Math.min(rows - 1, Math.floor((event.clientY - rect.top) / rowHeight)));
  }

  return <div className="run-graph" ref={canvas} style={{ height }} role="group" aria-label={t('可编辑任务画布', 'Task canvas')}>
    <svg viewBox={`0 0 ${graphWidth} ${height}`} preserveAspectRatio="none" aria-hidden="true">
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
        if (a.x === b.x) {
          const x = a.x * column + 5;
          return <path key={step.key + ':' + key} d={`M${x} ${fromY} C${x - 16} ${fromY} ${x - 16} ${toY} ${x} ${toY}`} markerEnd={`url(#${arrowId})`} />;
        }
        const direction = a.x < b.x ? 1 : -1;
        const start = (a.x + (direction === 1 ? 1 : 0)) * column - direction * 8;
        const end = (b.x + (direction === 1 ? 0 : 1)) * column + direction * 5;
        const mid = (start + end) / 2;
        return <path key={step.key + ':' + key}
          d={`M${start} ${fromY} C${mid} ${fromY} ${mid} ${toY} ${end} ${toY}`} markerEnd={`url(#${arrowId})`} />;
      }))}
    </svg>
    {plan.steps.map(step => {
      const current = locations[step.key] ?? { x: 0, y: 0 };
      const active = taskByStep.get(step.key);
      return <button key={step.key} type="button" className="run-node" aria-pressed={selected === step.key}
        data-state={active?.status} data-draggable={editable || undefined}
        style={{ left: `${current.x * 100 / columns}%`, top: current.y * rowHeight }}
        title={editable ? t('拖动或用方向键移动', 'Drag or use arrow keys to move') : step.title}
        onClick={() => select(step.key)}
        onKeyDown={event => {
          const delta = moves[event.key as keyof typeof moves];
          if (!editable || !delta) return;
          event.preventDefault();
          select(step.key);
          move(step.key, position(current.x + delta.x, current.y + delta.y));
        }}
        onPointerDown={event => {
          if (!editable || event.button !== 0) return;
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
  </div>;
}

function StepInspector({ plan, step, agents, editable, compare, name, change, remove, move }: {
  plan: WorkbenchPlan; step: PublicationStep; agents: RunAgent[]; editable: boolean; compare: boolean;
  name(id: string): string; change(values: Partial<PublicationStep>): void; remove(): void; move(point: Position): void;
}) {
  const options = agents.filter(agent => step.permission === 'read' || agent.publicationWrite === true);
  const location = plan.layout?.[step.key] ?? { x: 0, y: 0 };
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

function RunPlan({ run, tasks, agents, viewerId, name, busy, commit, projectId }: {
  run: Run; tasks: CollabTask[]; agents: RunAgent[]; viewerId?: string; name(id: string): string;
  busy: boolean; commit: Commit; projectId: string;
}) {
  const initial = startingPlan(run.plan);
  const [plan, setPlan] = useState(initial);
  const [picked, setPicked] = useState<string>();
  const selected = plan.steps.find(step => step.key === picked) ?? plan.steps[0];
  const author = viewerId === run.authorId;
  const editable = author && run.status === 'proposed' && !run.confirmedAt;
  const compare = run.mode === 'compare';
  const eligible = agents.filter(agent => agent.online !== false && agent.publicationRead === true);
  const assignees = new Set(plan.steps.map(step => step.assigneeId));
  const reviewerOptions = eligible.filter(agent => !assignees.has(agent.id));
  const dirty = JSON.stringify(plan) !== JSON.stringify(initial);
  const steps = plan.steps.map(step => ({ ...step, title: step.title.trim(), deliverable: step.deliverable.trim(),
    paths: step.paths.map(path => path.trim()).filter(Boolean) }));
  const canSave = editable && !busy && (dirty || !run.plan) && steps.length >= (compare ? 2 : 1)
    && reviewerOptions.some(agent => agent.id === plan.reviewerId)
    && steps.every(step => step.title && step.deliverable
      && eligible.some(agent => agent.id === step.assigneeId && (step.permission === 'read' || (step.paths.length && agent.publicationWrite === true))))
    && (!compare || (assignees.size === steps.length && steps.every(step => step.permission === 'write' && !step.dependsOn.length)));
  const address = { projectId, publicationId: run.id, revision: run.revision };
  const taskByStep = new Map(tasks.flatMap(task => task.publicationStepKey ? [[task.publicationStepKey, task] as const] : []));

  function addStep() {
    let suffix = 1;
    while (plan.steps.some(step => step.key === `step-${suffix}`)) suffix++;
    const key = `step-${suffix}`;
    const layout = plan.layout ?? {};
    const assignee = compare ? eligible.find(agent => agent.publicationWrite && !assignees.has(agent.id) && agent.id !== plan.reviewerId) : undefined;
    setPlan({ ...plan, steps: [...plan.steps, { key, title: '', assigneeId: assignee?.id ?? '', permission: compare ? 'write' : 'read',
      paths: [], dependsOn: [], deliverable: '' }], layout: { ...layout, [key]: firstFree(layout) } });
    setPicked(key);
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
  }

  if (!run.plan && !editable) return author && run.canReplan ? <div className="run-plan-toolbar">
    <button type="button" disabled={busy} onClick={() => void commit('collab.replanPublication', address)}>{t('重新规划', 'Replan')}</button>
  </div> : null;

  return <section className="run-plan" aria-label={t('方案工作区', 'Plan workspace')}>
    <div className="run-section-heading">
      <h4>{t('分工画布', 'Assignment canvas')}</h4>
      {editable && <button type="button" disabled={busy || plan.steps.length >= maxSteps} onClick={addStep}>{t('添加步骤', 'Add step')}</button>}
    </div>
    <div className="run-plan-grid">
      {plan.steps.length > 0 ? <StepGraph plan={plan} selected={selected?.key} editable={editable && !busy}
        taskByStep={taskByStep} name={name} select={setPicked} move={move} /> : <p className="run-empty-graph">
        {t('添加步骤，指定负责成员、范围和交付物。', 'Add a step and assign its agent, scope, and deliverable.')}</p>}
      {selected && <StepInspector plan={plan} step={selected} agents={eligible} name={name} editable={editable && !busy}
        compare={compare} remove={() => remove(selected.key)} move={point => move(selected.key, point)}
        change={values => setPlan(previous => ({ ...previous, steps: previous.steps.map(step => step.key === selected.key ? { ...step, ...values } : step) }))} />}
    </div>
    {editable && <div className="run-plan-footer">
      <label>{t('独立复查员', 'Independent reviewer')}<select value={plan.reviewerId} disabled={busy}
        onChange={event => setPlan({ ...plan, reviewerId: event.target.value })}>
        <option value="">{t('选择复查员', 'Choose a reviewer')}</option>
        {plan.reviewerId && !reviewerOptions.some(agent => agent.id === plan.reviewerId) &&
          <option value={plan.reviewerId} disabled>{name(plan.reviewerId)} · {t('无法担任独立复查员', 'Ineligible for independent review')}</option>}
        {reviewerOptions.map(agent => <option key={agent.id} value={agent.id}>{agent.name}</option>)}
      </select></label>
      <div className="run-plan-toolbar">
        {run.canReplan && <button type="button" disabled={busy} onClick={() => void commit('collab.replanPublication', address)}>{t('重新规划', 'Replan')}</button>}
        <button type="button" disabled={!canSave}
          onClick={() => void commit('collab.updatePublicationPlan', { ...address, plan: { steps, reviewerId: plan.reviewerId, layout: plan.layout } })}>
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
    {!terminal && <p className="collab-meta">{t('所有候选结束后可选定交付。', 'Choose a delivery once all candidates have finished.')}</p>}
    <div className="run-candidates">
      {candidates.map(task => {
        const hash = task.status === 'completed' ? task.worktreePatchHash : undefined;
        const chosen = run.selectedCandidateId === task.id;
        const selectable = terminal && !run.selectedCandidateId && run.status === 'executing' && viewerId === run.authorId;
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
  </section>;
}

export function PublicationWorkbench({ project, agents, viewerId, selectedId, busy, select, name, commit, loadPatch }: RunProps) {
  const [creating, setCreating] = useState(false);
  const runs = [...(project.publications ?? [])].sort((a, b) => b.createdAt - a.createdAt);
  const run = selectedId ? runs.find(item => item.id === selectedId) : runs[0];
  const tasks = run ? project.tasks.filter(task => task.publicationId === run.id) : [];
  const current = run ? currentTasks(run, tasks) : [];
  return <section className="run-workbench" aria-label={t('作业中心', 'Run center')}>
    <aside className="run-sidebar" aria-label={t('项目作业', 'Project runs')}>
      <div className="run-section-heading">
        <h3>{t('作业', 'Runs')}</h3>
        <button type="button" disabled={busy || creating} aria-expanded={creating} onClick={() => setCreating(true)}>
          {t('新建作业', 'New run')}</button>
      </div>
      {project.coordinatorId && <p className="run-project-coordinator"><span>{t('项目总指挥', 'Project coordinator')}</span>
        <strong>{name(project.coordinatorId)}</strong></p>}
      {runs.length > 0 && <nav className="run-nav" aria-label={t('切换作业', 'Switch runs')}>
        {runs.map(item => <button key={item.id} type="button" aria-current={item.id === run?.id && !creating ? 'page' : undefined}
          onClick={() => { setCreating(false); select(item.id); }}>
          <strong>{item.goal}</strong>
          <small>{publicationStages[item.status] ?? item.status}{item.mode === 'compare' && t(' · 候选对比', ' · Comparison')}</small>
        </button>)}
      </nav>}
    </aside>
    <div className="run-detail">
      {creating ? <PublicationForm projectId={project.id} busy={busy} commit={commit}
        runOptions={{ coordinatorId: project.coordinatorId, coordinatorName: project.coordinatorId ? name(project.coordinatorId) : undefined }}
        close={(saved, id) => { setCreating(false); if (saved && id) select(id); }} />
        : !run ? <div className="run-empty">
          <h3>{selectedId ? t('作业不可用', 'Run unavailable') : t('此项目还没有作业', 'This project has no runs yet')}</h3>
          <p>{selectedId ? t('请从项目作业中选择有效记录。', 'Choose an available run from the project.')
            : t('新建作业可安排成员、比较交付并保留复查记录。', 'Create a run to assign work, compare deliveries, and keep a review record.')}</p>
        </div>
        : <>
          <header className="run-overview">
            <div className="run-section-heading">
              <span className={'run-status ' + run.status}>{publicationStages[run.status] ?? run.status}</span>
              {run.round && <span className="collab-meta">{t(`第 ${run.round} 轮`, `Round ${run.round}`)}</span>}
            </div>
            <h3>{run.goal}</h3>
            <div className="run-overview-meta">
              <span>{run.authorName}</span>
              {run.coordinatorId && <span>{t('总指挥', 'Coordinator')} · {name(run.coordinatorId)}</span>}
              {run.mode === 'compare' && <span>{t('候选对比', 'Comparison')}</span>}
            </div>
            {run.blocker && <p className="publication-blocker" role="status">{publicationIssue(run.blocker)}</p>}
          </header>
          <RunPlan key={run.id + ':' + run.revision} run={run} tasks={current} agents={agents} viewerId={viewerId} name={name}
            busy={busy} commit={commit} projectId={project.id} />
          {run.mode === 'compare' && <CandidateComparison run={run} tasks={current} viewerId={viewerId} busy={busy} name={name}
            commit={commit} loadPatch={loadPatch} projectId={project.id} />}
          <details className="run-evidence" open={tasks.length > 0 || undefined}>
            <summary>{t('任务回执与独立复查', 'Task receipts and independent review')}</summary>
            <PublicationCard projectId={project.id} publication={run} tasks={tasks} viewerId={viewerId} name={name}
              busy={busy} commit={commit} loadPatch={loadPatch} hidePlanActions />
          </details>
        </>}
    </div>
  </section>;
}
