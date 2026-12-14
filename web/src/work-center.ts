import type { CollabProject, CollabPublication, CollabRoomMessage, CollabTask } from '../../src/shared/collaboration';
import { t } from './i18n';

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
      const summary = tasks.find(task => task.roomManaged?.phase === 'summary' || task.roomReturnForTaskId);
      // Rework only replaces the rejected seats. A retained department still contributes its last valid receipt.
      const attempt = Math.max(1, ...tasks.map(task => task.roomManaged?.phase === 'work' ? task.roomManaged.attempt : 1));
      const kept = new Set([...tasks].reverse().find(task => task.roomManaged?.attempt === attempt &&
        task.roomManaged.retainedWorkIds)?.roomManaged?.retainedWorkIds);
      const replaced = tasks.filter(task =>
        (task.roomManaged?.phase === 'work' && task.roomManaged.attempt < attempt && !kept.has(task.id)) ||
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
      const focus = current.find(needsAnswer) ?? current.find(task => task.status === 'running') ??
        current.find(task => task.status === 'queued') ?? summary ?? current.at(-1);
      const routes = new Set(current.flatMap(task => task.deviceId || task.targetDeviceId || []));
      const round = first?.roomCourtRun ?? (first?.roomManaged ? 1 : undefined);
      const state = summarize(current, run);
      if (first?.roomMessageId && round && state === 'completed' && summary?.roomManaged?.verdict === 'passed')
        accepted.set(first.roomMessageId, Math.max(round, accepted.get(first.roomMessageId) ?? 0));
      rows.push({
        key: project.id + ':' + id, project, message, run, tasks, current, replaced, routes: [...routes],
        title: run?.goal || message?.text || first.title, round, focus, summary,
        updated: Math.max(run?.createdAt || 0, ...tasks.map(task => task.updatedAt)), state, files, patches, checks,
      });
    }
    if (view === 'deliveries') for (const row of rows) {
      if (row.project === project && row.round && row.message && accepted.has(row.message.id))
        row.latestAccepted = row.round === accepted.get(row.message.id);
    }
  }
  return rows.sort((a, b) => b.updated - a.updated);
}

export function reportText(row: WorkEntry) {
  return [row.project.name + ' · ' + row.title, stateLabels[row.state], new Date(row.updated).toISOString(),
    row.run?.acceptance,
    ...row.tasks.map(task => [
      row.replaced.includes(task) ? t('历史版本 · 已替换', 'History · Replaced') : '',
      task.roomAgentName || task.title, task.id, task.status, task.roomManaged?.reason, task.result,
      task.worktree?.path, task.worktree?.branch, task.worktreePatchHash, task.deliveryReceipt?.pr,
      ...(task.publicationTests ?? []).map(test => test.command + ' · exit ' + test.exitCode),
      ...(task.publicationArtifacts ?? []).map(file => file.name + ' · ' + file.size + ' B · ' + file.sha256),
    ].filter(Boolean).join('\n')),
  ].join('\n\n');
}
