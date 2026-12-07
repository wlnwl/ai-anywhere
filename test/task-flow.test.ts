import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { AgentChannels, type AgentChannel } from '../src/server/agent-channels.js';
import { ApiTaskRunner } from '../src/server/api-task-runner.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { issueReference } from '../src/shared/issue-reference.js';

const identity = (id: string) => id;
const owner = { owner: true, id: 'owner', name: 'Owner' };
const member = { owner: false, id: 'writer', name: 'Writer' };
function project(board: CollaborationBoard, deviceId = 'worker') {
  const projectId = board.edit('collab.createProject', { name: 'Fixture' }, identity).project.id;
  board.edit('collab.configureMember', { projectId, deviceId, workspace: '/repo', enabled: true }, identity);
  return projectId;
}

test('manual gates never lease a worker, require completed prerequisites and an owner release, and persist a single audit record', t => {
  const dir = mkdtempSync(join(tmpdir(), 'aia-gates-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = join(dir, 'board.json');
  const board = new CollaborationBoard(file, () => []);
  const projectId = project(board);
  const prerequisite = board.edit('collab.addTask', { projectId, title: 'Check' }, identity).project.tasks[0];
  const gateId = randomUUID(), gate = { projectId, gateId, title: 'Approve', prerequisiteIds: [prerequisite.id] };
  assert.throws(() => board.manageFlow('collab.addDecisionGate', gate, member), /account_forbidden/);
  board.manageFlow('collab.addDecisionGate', gate, owner);
  board.manageFlow('collab.addDecisionGate', gate, owner);
  board.edit('collab.addTask', { projectId, title: 'Ship', dependsOnTaskId: gateId }, identity);
  assert.throws(() => board.manageFlow('collab.releaseDecisionGate', { projectId, taskId: gateId }, owner), /prerequisite_pending/);
  const claim = board.claim('worker', 'worker').assignment!;
  assert.equal(claim.task.id, prerequisite.id);
  board.finish('worker', 'worker', { projectId, taskId: claim.task.id, claimId: claim.claimId, status: 'completed', result: 'Checked' });
  assert.equal(board.claim('worker', 'worker').assignment, null);
  assert.throws(() => board.manageFlow('collab.releaseDecisionGate', { projectId, taskId: gateId }, member), /account_forbidden/);
  const approve = () => board.manageFlow('collab.releaseDecisionGate', { projectId, taskId: gateId }, owner).project.tasks.find(t => t.id === gateId)!;
  const audit = approve().decisionGate!;
  assert.equal(audit.releasedBy, owner.id); assert.equal(audit.releasedName, owner.name);
  assert.ok(audit.releasedAt); assert.deepEqual(approve().decisionGate, audit);
  const restored = new CollaborationBoard(file, () => []);
  assert.deepEqual(restored.list().projects[0].tasks.find(row => row.id === gateId)?.decisionGate, audit);
  assert.equal(restored.claim('worker', 'worker').assignment?.task.title, 'Ship');
});

test('scheduled work honors persisted time, routes and cancellation; retries of the scheduling request do not duplicate a task', t => {
  const board = new CollaborationBoard(null, () => []);
  const projectId = project(board);
  const clock = t.mock.method(Date, 'now', () => 1000);
  const args = { projectId, title: 'Future job', targetDeviceId: 'worker', notBefore: 2000, scheduleId: randomUUID() };
  const create = () => board.edit('collab.addTask', args, identity, [], member.id);
  create(); create();
  assert.equal(board.list().projects[0].tasks.length, 1);
  assert.equal(board.claim('worker', 'worker').assignment, null);
  clock.mock.mockImplementation(() => 2001);
  create();
  assert.equal(board.claim('worker', 'unapproved').assignment, null);
  assert.throws(() => board.manageFlow('collab.cancelScheduled', { projectId, taskId: args.scheduleId }, { ...member, id: 'other' }), /account_forbidden/);
  const cancel = () => board.manageFlow('collab.cancelScheduled', { projectId, taskId: args.scheduleId }, member);
  assert.equal(cancel().project.tasks[0].status, 'cancelled');
  cancel();
  assert.equal(board.claim('worker', 'worker').assignment, null);
  const second = { ...args, notBefore: 2100, scheduleId: randomUUID() };
  board.edit('collab.addTask', second, identity, [], owner.id); clock.mock.mockImplementation(() => 2200);
  const job = board.claim('worker', 'worker').assignment!;
  assert.equal(job.task.schedule?.startedAt, 2200);
  assert.throws(() => board.manageFlow('collab.cancelScheduled', { projectId, taskId: second.scheduleId }, owner), /already_started/);
});

test('an API worker wakes at the scheduled time without new messages and releases its timer on shutdown', async t => {
  const id = 'api:schedule-test', board = new CollaborationBoard(null, () => []);
  const projectId = project(board, id);
  const channels = new AgentChannels(null);
  t.mock.method(channels, 'list', () => [{ id, enabled: true, provider: 'deepseek' }] as AgentChannel[]);
  t.mock.method(channels, 'run', async () => 'done');
  const done = Promise.withResolvers<void>();
  const runner = new ApiTaskRunner(board, channels, () => {
    if (board.list().projects[0].tasks[0].status === 'completed') done.resolve();
  });
  t.after(() => runner.close());
  board.edit('collab.addTask', { projectId, title: 'Wake later', targetDeviceId: id, notBefore: Date.now() + 400 }, identity, [], owner.id);
  runner.wake();
  assert.equal(board.list().projects[0].tasks[0].status, 'queued');
  const timer = setTimeout(() => done.reject(new Error('scheduled worker did not run')), 5000);
  try { await done.promise; } finally { clearTimeout(timer); }
});

test('tracker links stay in the addressed task or run and follow authenticated actor permissions', () => {
  const board = new CollaborationBoard(null, () => []);
  const projectId = project(board);
  const taskId = board.edit('collab.addTask', { projectId, title: 'Track me' }, identity).project.tasks[0].id;
  const runId = randomUUID();
  board.publication('collab.publishTask', { projectId, messageId: runId, goal: 'Study', manual: true }, member);
  const link = { projectId, taskId, url: 'https://github.com/org/repo/issues/17?token=secret#fragment', operation: 'add' };
  assert.throws(() => board.manageFlow('collab.linkIssue', link, member), /account_forbidden/);
  board.manageFlow('collab.linkIssue', link, owner);
  const linked = board.manageFlow('collab.linkIssue', link, owner).project;
  assert.deepEqual(linked.tasks[0].issueLinks, [{ provider: 'GitHub', url: 'https://github.com/org/repo/issues/17', label: 'org/repo#17' }]);
  assert.equal(linked.publications![0].issueLinks, undefined);
  const runLink = { projectId, runId, operation: 'add', url: 'https://gitlab.example.net/group/sub/repo/-/merge_requests/12' };
  assert.throws(() => board.manageFlow('collab.linkIssue', runLink, { ...member, id: 'other' }), /account_forbidden/);
  const added = board.manageFlow('collab.linkIssue', runLink, member).project.publications![0];
  assert.equal(added.issueLinks?.[0].label, 'group/sub/repo!12');
  assert.equal(board.manageFlow('collab.linkIssue', { ...runLink, operation: 'remove' }, member).project.publications![0].issueLinks?.length, 0);
  assert.equal(issueReference('https://jira.example.com/browse/ABC-42').provider, 'Jira');
  assert.equal(issueReference('https://linear.app/acme/issue/TEAM-12/a-title').provider, 'Linear');
  for (const url of ['http://github.com/a/b/issues/1', 'javascript:alert(1)', 'https://me:pw@github.com/a/b/issues/1', 'https://example.com/anything']) {
    assert.throws(() => issueReference(url), /collab_invalid_issue_url/);
  }
});
