import { useId, useRef, useState } from 'react';
import type { CollabTask } from '../../src/shared/collaboration';
import type { Run, RunProject } from './publication-workbench';
import { t } from './i18n';
import { publicationStages } from './room-publication';
import './publication-workbench.css';

export function needsReply(task: CollabTask) {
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
