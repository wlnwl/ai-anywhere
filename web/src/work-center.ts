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
  title: string;
  state: State;
  round?: number;
  updated: number;
  routes: string[];
  files: number;
  patches: number;
  checks: number;
  summary?: CollabTask;
  focus: CollabTask;
};

export function needsAnswer(task: CollabTask) {
  return (task.status === 'running' || task.status === 'queued') &&
    (task.approval?.decision === null || !!task.workerEvents?.some(event => !event.repliedAt) ||
     !!(task.decisionGate && !task.decisionGate.releasedAt));
}

function summarize(tasks: CollabTask[], run?: CollabPublication): State {
  if (tasks.some(needsAnswer) || run?.status === 'proposed') return 'attention';
  if (tasks.some(task => task.status === 'running')) return 'running';
  if (run?.status === 'blocked') return 'blocked';
  const latest = tasks.at(-1)!;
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
    const groups = new Map<string, CollabTask[]>();
    for (const task of project.tasks) {
      const round = task.roomCourtRun ?? 1;
      if (task.roomMessageId) latest.set(task.roomMessageId, Math.max(round, latest.get(task.roomMessageId) ?? 0));
      const key = task.roomMessageId ? 'post:' + task.roomMessageId + ':' + round
        : task.publicationId ? 'run:' + task.publicationId : 'task:' + task.id;
      const group = groups.get(key);
      if (group) group.push(task);
      else groups.set(key, [task]);
    }
    for (const [id, tasks] of groups) {
      const first = tasks[0];
      if (view === 'tasks' && first.roomMessageId && (first.roomCourtRun ?? 1) !== latest.get(first.roomMessageId)) continue;
      const message = first.roomMessageId ? messages.get(first.roomMessageId) : undefined;
      const run = first.publicationId ? runs.get(first.publicationId) : undefined;
      const summary = tasks.find(task => task.roomManaged?.phase === 'summary' || task.roomReturnForTaskId);
      const files = tasks.reduce((count, task) => count + (task.publicationArtifacts?.length ?? 0) +
        (task.workerHistory ?? []).reduce((n, attempt) => n + (attempt.artifacts?.length ?? 0), 0), 0);
      const patches = tasks.filter(task => task.worktreePatchHash).length;
      const checks = tasks.reduce((n, task) => n + (task.publicationTests?.length ?? 0), 0);
      if (view === 'deliveries' && !files && !patches && !checks && !summary?.result &&
          !tasks.some(task => task.artifactIssue || task.deliveryReceipt || (!task.roomMessageId && task.status === 'completed' && task.result))) continue;
      const focus = tasks.find(needsAnswer) ?? tasks.find(task => task.status === 'running') ??
        tasks.find(task => task.status === 'queued') ?? summary ?? tasks.at(-1)!;
      const routes = new Set(tasks.flatMap(task => task.deviceId || task.targetDeviceId || []));
      rows.push({
        key: project.id + ':' + id, project, message, run, tasks, routes: [...routes],
        title: run?.goal || message?.text || first.title, round: first.roomCourtRun, focus, summary,
        updated: Math.max(...tasks.map(task => task.updatedAt)), state: summarize(tasks, run), files, patches, checks,
      });
    }
  }
  return rows.sort((a, b) => b.updated - a.updated);
}

export function reportText(row: WorkEntry) {
  return [row.project.name + ' · ' + row.title, stateLabels[row.state], new Date(row.updated).toISOString(),
    ...row.tasks.map(task => [
      task.roomAgentName || task.title, task.id, task.status, task.roomManaged?.reason, task.result,
      task.worktree?.path, task.worktree?.branch, task.worktreePatchHash, task.deliveryReceipt?.pr,
      ...(task.publicationTests ?? []).map(test => test.command + ' · exit ' + test.exitCode),
      ...(task.publicationArtifacts ?? []).map(file => file.name + ' · ' + file.size + ' B · ' + file.sha256),
    ].filter(Boolean).join('\n')),
  ].join('\n\n');
}
