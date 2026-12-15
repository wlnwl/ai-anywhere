import type { CollabProject, CollabPublication, CollabRoomMessage, CollabTask } from '../../src/shared/collaboration';
import { t } from './i18n';
import { managedWorkInRound } from '../../src/shared/managed-policy';

export type CenterView = 'tasks' | 'deliveries';
export type DirectDevice = { deviceId: string; name: string; online: boolean; running?: number; approval?: number; updatedAt?: number; partial?: boolean };

export const stateLabels = {
  attention: t('待处理', 'Needs attention'),
  running: t('运行中', 'Running'),
  queued: t('排队中', 'Queued'),
  blocked: t('受阻', 'Blocked'),
  completed: t('已完成', 'Completed'),
  cancelled: t('已取消', 'Cancelled'),
};
type State = keyof typeof stateLabels;
export type WorkEntry = {
  key: string;
  project: CollabProject;
  message?: CollabRoomMessage;
  run?: CollabPublication;
  tasks: CollabTask[];
  current: CollabTask[];
  replaced: CollabTask[];
  latestAccepted?: boolean;
  title: string;
  state: State;
  round?: number;
  managed?: ManagedRound;
  updated: number;
  routes: string[];
  files: number;
  patches: number;
  checks: number;
  summary?: CollabTask;
  focus?: CollabTask;
};

export function needsAnswer(task: CollabTask) {
  return (task.status === 'running' || task.status === 'queued') &&
    (task.approval?.decision === null || !!task.roomManaged?.activity?.warning || task.roomManaged?.queueIssue === 'offline' || !!task.workerEvents?.some(event => !event.repliedAt) ||
     !!(task.decisionGate && !task.decisionGate.releasedAt));
}

function inFlight(task: CollabTask) {
  return task.status === 'running' || task.status === 'queued';
}

export const legacyEmptyReply = 'Task finished without a final message.';

export function managedFailure(code: string) {
  if (code === 'collab_managed_read_stalled') return t('只读任务持续没有进展，已确认进程停止。', 'The read-only step stopped making progress. Its process has stopped.');
  if (code === 'collab_managed_stop_unconfirmed') return t('暂时无法确认原进程已停止。请先核对现场，避免重复执行。', 'Could not confirm the original process stopped. Check the worker before retrying.');
}

// Acceptance and summary are preallocated at dispatch. Only a live worker or a
// real blocker should take precedence over the earliest still-pending step.
export function managedRound(tasks: readonly CollabTask[]) {
  if (!tasks.some(task => task.roomManaged)) return null;
  const round = Math.max(...tasks.map(task => task.roomCourtRun ?? 1));
  const rows = tasks.filter(task => task.roomManaged && (task.roomCourtRun ?? 1) === round);
  if (!rows.length) return null;
  const { workers, retained } = managedWorkInRound(rows);
  const completed = workers.filter(task => task.status === 'completed' && task.result.trim() && task.result.trim() !== legacyEmptyReply).length;
  const pending = workers.filter(inFlight).length;
  const current = rows.filter(task => task.roomManaged!.phase !== 'work' || workers.includes(task));
  const active = current.filter(inFlight);
  const summary = current.find(task => task.roomManaged!.phase === 'summary');
  const focus = active.find(task => task.approval?.decision === null) ??
    active.find(task => task.roomManaged!.reconnectingAt != null) ?? active.find(needsAnswer) ??
    active.find(task => task.status === 'running') ?? active[0] ?? summary ?? current.at(-1)!;
  const started = Math.min(...rows.map(task => task.createdAt));
  // Warnings and heartbeats can update a running row without any real work.
  const progress = Math.max(...current.map(task => Math.max(task.roomManaged!.activity?.progressAt ?? 0,
    task.roomProgress?.events.at(-1)?.at ?? 0, inFlight(task) ? 0 : task.updatedAt)));
  const ended = active.length ? undefined : Math.max(...current.map(task => task.updatedAt));
  const accepted = ended != null && summary?.status === 'completed' && summary.roomManaged!.verdict === 'passed';
  return { round, current, workers, retained, completed, pending, summary, focus, started, progress, ended, accepted };
}
export type ManagedRound = NonNullable<ReturnType<typeof managedRound>>;

function summarize(tasks: CollabTask[], run?: CollabPublication): State {
  if (tasks.some(needsAnswer) || run?.status === 'proposed') return 'attention';
  if (tasks.some(task => task.status === 'running')) return 'running';
  if (run?.status === 'blocked') return 'blocked';
  const latest = tasks.at(-1);
  if (!latest) return 'queued';
  if (latest.roomManaged?.phase === 'summary' && latest.status === 'completed') {
    return latest.roomManaged.verdict === 'passed' ? 'completed' : 'blocked';
  }
  if (tasks.some(task => task.status === 'queued')) return 'queued';
  if (tasks.some(task => task.status === 'failed' || task.roomDispatchIssue || task.roomManaged?.verdict === 'blocked')) return 'blocked';
  return latest.status === 'cancelled' ? 'cancelled' : 'completed';
}

// Treat a managed round as one job. A completed draft or an earlier failed
// attempt must not inflate the queue or overrule the final receipt.
export function workEntries(projects: CollabProject[], view: CenterView) {
  const rows: WorkEntry[] = [];
  for (const project of projects) {
    const messages = new Map(project.roomMessages?.map(message => [message.id, message]));
    const runs = new Map(project.publications?.map(run => [run.id, run]));
    const latest = new Map<string, number>();
    const accepted = new Map<string, number>();
    const groups = new Map<string, CollabTask[]>();
    // A manually composed plan has a publication but no workers until confirmation.
    if (view === 'tasks') for (const run of runs.values()) {
      if (!run.archivedAt && run.status === 'proposed') groups.set('run:' + run.id, []);
    }
    for (const task of project.tasks) {
      const round = task.roomCourtRun ?? 1;
      if (task.roomMessageId) latest.set(task.roomMessageId, Math.max(round, latest.get(task.roomMessageId) ?? 0));
      const key = task.publicationId ? 'run:' + task.publicationId :
        task.roomMessageId ? 'post:' + task.roomMessageId + ':' + round : 'task:' + task.id;
      const group = groups.get(key);
      if (group) group.push(task);
      else groups.set(key, [task]);
    }
    for (const [id, tasks] of groups) {
      const first = tasks[0];
      const run = id.startsWith('run:') ? runs.get(id.slice(4)) : undefined;
      if (view === 'tasks' && (run?.archivedAt || (first?.roomMessageId &&
          (first.roomCourtRun ?? 1) !== latest.get(first.roomMessageId)))) continue;
      const message = !run && first?.roomMessageId ? messages.get(first.roomMessageId) : undefined;
      const managed = managedRound(tasks) ?? undefined;
      const summary = managed?.summary ?? tasks.find(task => task.roomReturnForTaskId);
      // Rework only replaces the rejected seats. A retained department still contributes its last valid receipt.
      const replaced = tasks.filter(task =>
        (task.roomManaged?.phase === 'work' && !managed?.workers.includes(task)) ||
        (run && (task.publicationRole === 'work' || task.publicationRole === 'review') &&
          (task.publicationRound ?? 1) < (run.round ?? 1)));
      const removed = new Set(replaced);
      const current = tasks.filter(task => !removed.has(task));
      const files = current.reduce((count, task) => count + (task.publicationArtifacts?.length ?? 0), 0);
      const patches = current.filter(task => task.worktreePatchHash).length;
      const checks = current.reduce((n, task) => n + (task.publicationTests?.length ?? 0), 0);
      if (view === 'deliveries' && !files && !patches && !checks && !summary?.result &&
          !tasks.some(task => task.artifactIssue || task.deliveryReceipt || task.workerHistory?.some(h => h.artifacts?.length) ||
            (!task.roomMessageId && task.status === 'completed' && task.result))) continue;
      const focus = managed?.focus ?? current.find(needsAnswer) ?? current.find(task => task.status === 'running') ??
        current.find(task => task.status === 'queued') ?? summary ?? current.at(-1);
      const routes = new Set(current.flatMap(task => task.deviceId || task.targetDeviceId || []));
      const round = first?.roomCourtRun ?? (first?.roomManaged ? 1 : undefined);
      const state = summarize(current, run);
      if (first?.roomMessageId && round && state === 'completed' && summary?.roomManaged?.verdict === 'passed')
        accepted.set(first.roomMessageId, Math.max(round, accepted.get(first.roomMessageId) ?? 0));
      rows.push({
        key: project.id + ':' + id, project, message, run, tasks, current, replaced, routes: [...routes],
        title: run?.goal || message?.text || first.title, round, focus, summary, managed,
        updated: Math.max(run?.createdAt || 0, managed?.progress ?? 0, ...tasks.map(task => task.updatedAt)), state, files, patches, checks,
      });
    }
    if (view === 'deliveries') for (const row of rows) {
      if (row.project === project && row.round && row.message && accepted.has(row.message.id))
        row.latestAccepted = row.round === accepted.get(row.message.id);
    }
  }
  return rows.sort((a, b) => b.updated - a.updated);
}

export function reportText(row: Pick<WorkEntry, 'project' | 'title' | 'state' | 'updated' | 'run' | 'tasks' | 'replaced'>) {
  return [row.project.name + ' · ' + row.title, stateLabels[row.state], new Date(row.updated).toISOString(),
    row.run?.acceptance,
    ...row.tasks.map(task => [
      row.replaced.includes(task) ? t('历史版本 · 已替换', 'History · Replaced') : '',
      task.roomManaged?.systemSummaryCause ? t('系统汇总', 'System summary') : task.roomAgentName || task.title,
      task.id, task.status, task.roomManaged?.reason, managedFailure(task.result) ?? task.result,
      ...(task.roomManaged?.phase === 'summary' ? (task.roomManaged.checklist ?? []).map(item =>
        [item.label, item.status, item.evidence].filter(Boolean).join(' · ')) : []),
      task.worktree?.path, task.worktree?.branch, task.worktreePatchHash, task.deliveryReceipt?.pr,
      ...(task.publicationTests ?? []).map(test => test.command + ' · exit ' + test.exitCode),
      ...(task.publicationArtifacts ?? []).map(file => file.name + ' · ' + file.size + ' B · ' + file.sha256),
    ].filter(Boolean).join('\n')),
  ].join('\n\n');
}
