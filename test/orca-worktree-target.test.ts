import test from 'node:test';
import assert from 'node:assert/strict';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';
import { resolveOrcaWorktreeTarget } from '../src/server/orca-worktree-target.js';

const base = 'a'.repeat(40);
const branch = 'aianywhere/task-' + 'b'.repeat(24);
const route = 'codex-desktop';
const device = 'approved-connector-fingerprint';

function fixture(workspace = 'D:/repos/example', path = 'D:/state/worktrees/example') {
  const worktree = { path, base, branch };
  const task: CollabTask = {
    id: 'task', title: 'Fix reconnect', instructions: 'Inspect and repair the retry loop',
    workspaceEdits: true, targetDeviceId: route, deviceId: route, status: 'completed', workerAttempt: 2,
    fileIds: [], result: '', worktree, createdAt: 1, updatedAt: 2,
    workerHistory: [{ attempt: 1, deviceId: route, worktree: { ...worktree, path: path + '-old' }, result: '', completedAt: 1 }],
  };
  const project: CollabProject = {
    id: 'project', name: 'Example', context: '', members: [{ deviceId: route, workspace, enabled: true }],
    tasks: [task], createdAt: 1,
  };
  return { projects: [project], bindings: { project: { ['route:' + route]: device } }, claims: { task: { deviceIdentity: device } } };
}

const request = { projectId: 'project', taskId: 'task', attempt: 2 };
const approved = (deviceId: string) => deviceId === route ? device : undefined;

test('Orca targets the recorded connector and retained worktree on either platform', () => {
  for (const [platform, workspace, path] of [
    ['win32', 'D:/repos/example', 'D:/state/worktrees/example'],
    ['posix', '/home/worker/repos/example', '/var/lib/aianywhere/worktrees/example'],
  ]) {
    const state = fixture(workspace, path);
    assert.deepEqual(resolveOrcaWorktreeTarget(state, { ...request, path: '/unrelated', deviceId: 'other' }, approved), {
      projectId: 'project', taskId: 'task', workerAttempt: 2, deviceId: route, deviceIdentity: device,
      workspace, platform, worktree: { path, base, branch },
    });
  }
});

test('Orca rejects a stale attempt, changed identity, or mismatched project/worktree platform', () => {
  const state = fixture();
  assert.throws(() => resolveOrcaWorktreeTarget(state, { ...request, attempt: 1 }, approved), /orca_worktree_attempt_changed/);
  assert.throws(() => resolveOrcaWorktreeTarget(state, request, () => 'rejoined-connector'), /orca_worktree_connector_changed/);
  assert.throws(() => resolveOrcaWorktreeTarget({ ...state, claims: {} }, request, approved), /orca_worktree_connector_changed/);
  assert.throws(() => resolveOrcaWorktreeTarget(fixture('/home/project'), request, approved), /orca_worktree_invalid_target/);
  state.projects[0].members[0].enabled = false;
  assert.throws(() => resolveOrcaWorktreeTarget(state, request, approved), /orca_worktree_connector_changed/);
});
