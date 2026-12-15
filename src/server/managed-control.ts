import type { CollabProject, CollabTask } from '../shared/collaboration.js';
import { activityStages, activityTimeout, managedBounds, managedDefaults, managedPolicy, sameRound, type ManagedActivity } from '../shared/managed-policy.js';

export function configureManagedPolicy(project: CollabProject, data: unknown) {
  if (project.coordinatorRoom?.template !== 'three-provinces' || !data || typeof data !== 'object')
    throw new Error('collab_managed_policy_invalid');
  const values = data as Record<string, unknown>;
  const policy = { ...managedDefaults };
  for (const key of Object.keys(managedBounds) as (keyof typeof managedBounds)[]) {
    const [min, max] = managedBounds[key];
    const value = values[key];
    if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max)
      throw new Error('collab_managed_policy_invalid');
    policy[key] = value;
  }
  if (typeof values.diagnostics !== 'boolean' || typeof values.writeTransfer !== 'boolean')
    throw new Error('collab_managed_policy_invalid');
  if (values.writeTransfer && (!project.coordinatorRoom.managed || !project.failoverRoutes?.length))
    throw new Error('collab_managed_backup_required');
  project.managedPolicy = { ...policy, diagnostics: values.diagnostics, writeTransfer: values.writeTransfer };
}

export function roundDeadline(project: CollabProject, task: CollabTask) {
  // The dispatch clock covers waiting for a worker, drafting, work, review and every revision.
  const since = project.tasks.find(t => sameRound(task, t) && t.roomManaged!.deadline)?.roomManaged?.deadline;
  return since ?? task.createdAt + managedPolicy(project).maxMinutes * 60_000;
}

export function startActivity(project: CollabProject, task: CollabTask, now: number, supported: boolean) {
  const mode = task.roomManaged!;
  mode.deadline = roundDeadline(project, task);
  mode.reworkLimit = managedPolicy(project).maxReworks;
  mode.startedAt = now;
  delete mode.queueIssue;
  delete mode.activity;
  if (supported) mode.activity = { stage: 'model', heartbeatAt: now, progressAt: now, sequence: 0 };
}

export function nextPulse(old: ManagedActivity | undefined, payload: Record<string, unknown>, now: number) {
  const stage = activityStages.find(s => payload.stage === s);
  const sequence = payload.sequence;
  if (!old || !stage || typeof sequence !== 'number' || !Number.isSafeInteger(sequence) || sequence < 0)
    throw new Error('collab_managed_invalid_progress');
  if (sequence < old.sequence) return;
  const moved = sequence > old.sequence;
  if (!moved && old.stage !== stage) return;
  // Persist the first phase change immediately. Subsequent token streams are coalesced.
  if (!old.warning && stage === old.stage && now - old.heartbeatAt < 45_000) return;
  const next: ManagedActivity = { heartbeatAt: now, progressAt: moved ? now : old.progressAt, sequence, stage };
  if (old.warning === 'deadline' || (!moved && old.warning === 'stalled')) next.warning = old.warning;
  return next;
}

export function activityWarning(task: CollabTask, now: number): ManagedActivity['warning'] {
  const mode = task.roomManaged;
  const activity = mode?.activity;
  if (!mode || !activity || mode.reconnectingAt) return;
  if (mode.deadline && now >= mode.deadline) return 'deadline';
  if (now - activity.heartbeatAt >= 90_000) return 'heartbeat';
  if (activity.stage !== 'approval' && now - activity.progressAt >= activityTimeout(activity.stage, !!task.workspaceEdits))
    return 'stalled';
}

export function queueIssue(project: CollabProject, task: CollabTask, active: number, now: number): NonNullable<CollabTask['roomManaged']>['queueIssue'] {
  // Review and summary seats are reserved before the work starts. Their wait
  // belongs to the executor only after the final prerequisite has returned.
  let readyAt = task.updatedAt;
  for (const id of task.roomSummaryTaskIds ?? []) {
    const other = project.tasks.find(row => row.id === id);
    if (!other || other.status === 'queued' || other.status === 'running') return;
    readyAt = Math.max(readyAt, other.updatedAt);
  }
  if (active >= managedPolicy(project).maxParallel) return 'capacity';
  if (now - readyAt >= 90_000) return 'waiting';
}

export function blockExpired(task: CollabTask, now: number) {
  const mode = task.roomManaged!;
  task.status = 'failed';
  task.updatedAt = now;
  task.result = 'collab_managed_budget_reached';
  mode.verdict = 'blocked';
  mode.failureKind = 'stalled';
  mode.recovery = 'manual';
  mode.reason = '本轮执行时间已用完，未启动后续步骤。核对已有成果后可继续原帖。';
  delete mode.queueIssue;
}
