import type { CollabProject, CollabTask } from '../shared/collaboration.js';

type TargetState = {
  projects: readonly CollabProject[];
  bindings: Record<string, Record<string, string>>;
  claims: Record<string, { deviceIdentity: string }>;
};

export type OrcaWorktreeTarget = {
  projectId: string;
  taskId: string;
  workerAttempt?: number;
  deviceId: string;
  deviceIdentity: string;
  platform: 'win32' | 'posix';
  workspace: string;
  worktree: NonNullable<CollabTask['worktree']>;
};

export function orcaWorkspacePlatform(path: string): OrcaWorktreeTarget['platform'] | undefined {
  if (!path || path.length > 4096 || /[\x00-\x1f\x7f]/.test(path)) return;
  if (/^[a-z]:[\\/]/i.test(path) || /^(?:\\\\|\/\/)[^\\/?\.][^\\/]*[\\/][^\\/]+/.test(path)) return 'win32';
  if (path.startsWith('/') && !path.startsWith('//')) return 'posix';
}

/** Resolve only the current attempt; historical rows do not retain the original connector identity. */
export function resolveOrcaWorktreeTarget(state: TargetState, payload: Record<string, unknown>,
  approvedIdentityForRoute: (deviceId: string) => string | undefined): OrcaWorktreeTarget {
  const project = state.projects.find(row => row.id === payload.projectId);
  if (!project) throw new Error('collab_project_not_found');
  const task = project.tasks.find(row => row.id === payload.taskId);
  if (!task) throw new Error('collab_task_not_found');
  const { worktree, deviceId, workerAttempt } = task;
  if (!worktree || !deviceId || deviceId.startsWith('api:') || task.roomMessageId || task.status === 'queued') {
    throw new Error('orca_worktree_unavailable');
  }
  if (payload.attempt !== undefined && payload.attempt !== workerAttempt) {
    throw new Error('orca_worktree_attempt_changed');
  }

  const member = project.members.find(row => row.deviceId === deviceId && row.enabled);
  const deviceIdentity = state.claims[task.id]?.deviceIdentity;
  if (!member || !deviceIdentity || state.bindings[project.id]?.['route:' + deviceId] !== deviceIdentity ||
      approvedIdentityForRoute(deviceId) !== deviceIdentity) {
    throw new Error('orca_worktree_connector_changed');
  }
  const platform = orcaWorkspacePlatform(worktree.path);
  if (!platform || orcaWorkspacePlatform(member.workspace) !== platform ||
      !/^aianywhere\/task-[0-9a-f]{24}$/.test(worktree.branch) || !/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/i.test(worktree.base)) {
    throw new Error('orca_worktree_invalid_target');
  }

  return { projectId: project.id, taskId: task.id, workerAttempt, deviceId, deviceIdentity, platform,
    workspace: member.workspace, worktree: { path: worktree.path, branch: worktree.branch, base: worktree.base } };
}
