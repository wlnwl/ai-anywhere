import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { PubMember } from '../src/server/task-publications.js';
import { parsePublicationPlan, publicationPath } from '../src/shared/publication-plan.js';
import type { PublicationStep } from '../src/shared/collaboration.js';

const base = 'a'.repeat(40);
const owner = { id: 'alice', name: 'Alice' };
const other = { id: 'bob', name: 'Bob' };
const caps = { publicationRead: true, publicationWrite: true };
const key = (id: string) => 'approved-' + id;
const review = JSON.stringify({ decision: 'pass', evidence: 'Inspected the reported patch and test evidence.' });
function step(id: string, assigneeId: string, paths: string[] = ['src/tool.ts']): PublicationStep {
  return {
    key: id,
    title: 'Update ' + id,
    assigneeId,
    permission: 'write',
    paths,
    dependsOn: [],
    deliverable: 'Verified patch'
  };
}

function setup(path: string | null = null) {
  const members: PubMember[] = ['cx', 'agy', 'second', 'api:reader'].map((id) => ({
    id,
    name: id,
    aliases: [],
    runtime: id === 'cx' ? 'codex' : id === 'agy' ? 'antigravity' : 'other',
    online: true,
    publicationRead: true,
    publicationWrite: !id.startsWith('api:'),
    publicationBaseline: base
  }));
  const directory = { agents: () => members, identityForRoute: key };
  const board = new CollaborationBoard(path, () => [], directory);
  const projectId = board.edit('collab.createProject', { name: 'Team' }, key).project.id;
  for (const { id } of members)
    board.edit('collab.configureMember', { projectId, deviceId: id, enabled: true, workspace: '/repo' }, key);
  const view = () => board.list().projects[0];
  const publish = (id = randomUUID()) => {
    board.publication(
      'collab.publishTask',
      { projectId, messageId: id, goal: 'Build tool', constraints: 'Keep typed', acceptance: 'Tests pass' },
      owner
    );
    return id;
  };
  const claim = (id: string) => board.claim(id, key(id), true, caps).assignment!;
  const finish = (id: string, result: string, extra: Record<string, unknown> = {}) => {
    const assignment = claim(id);
    assert.ok(assignment);
    const payload = {
      projectId,
      taskId: assignment.task.id,
      claimId: assignment.claimId,
      status: 'completed',
      result,
      ...extra
    };
    board.finish(id, key(id), payload);
    return { assignment, payload };
  };
  const propose = (id: string, steps: PublicationStep[]) => {
    const { assignment } = finish('cx', JSON.stringify({ steps, reviewerId: 'agy' }));
    assert.equal(assignment.task.publicationId, id);
  };
  const confirm = (id: string, revision = 1) =>
    board.publication('collab.confirmPublication', { projectId, publicationId: id, revision }, owner);
  return { board, projectId, members, directory, view, publish, claim, finish, propose, confirm };
}

test('a saved Bot coordinator sends a read-only planner with its persona and model to its authorized route', t => {
  const dir = mkdtempSync(join(tmpdir(), 'bot-planner-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const db = join(dir, 'board.json');
  const { board, projectId, members, directory } = setup(db);
  const models = [{ id: 'planner-model', efforts: ['high'] }];
  members[1].botModels = models;
  const bot = board.edit('collab.saveBot', { projectId, name: 'Sprint lead', instructions: 'Prioritize release blockers.',
    routeId: 'agy', model: 'planner-model', reasoningEffort: 'high' }, key, members).project.bots![0];
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: bot.id }, key);
  const restored = new CollaborationBoard(db, () => [], directory);
  assert.equal(restored.list().projects[0].coordinatorId, bot.id);
  members[1].online = false;
  const messageId = randomUUID();
  const request = { projectId, messageId, goal: 'Plan the release' };
  assert.equal(restored.publication('collab.publishTask', request, owner).project.publications![0].status, 'blocked');
  assert.equal(restored.claim('cx', key('cx'), true, caps).assignment, null);
  members[1].online = true;
  assert.equal(restored.claim('agy', 'different-identity', true, caps).assignment, null);
  const assigned = restored.claim('agy', key('agy'), true, { ...caps, botModels: models }).assignment!;
  assert.equal(assigned.task.publicationRole, 'planner');
  assert.equal(assigned.task.roomMessageId, undefined);
  assert.equal(assigned.task.targetDeviceId, 'agy');
  assert.equal(assigned.task.workspaceEdits, false);
  assert.equal(assigned.task.roomBotId, bot.id);
  assert.equal(assigned.task.botModel, 'planner-model');
  assert.equal(assigned.task.botReasoningEffort, 'high');
  assert.match(assigned.task.instructions, /Sprint lead/);
  assert.match(assigned.task.instructions, /Prioritize release blockers/);
  restored.finish('agy', key('agy'), { projectId, taskId: assigned.task.id, claimId: assigned.claimId,
    status: 'completed', result: JSON.stringify({ steps: [step('edit', bot.id)], reviewerId: 'cx' }) });
  assert.equal(restored.list().projects[0].publications![0].status, 'blocked');
  assert.equal(restored.list().projects[0].tasks.length, 1);
  restored.edit('collab.removeBot', { projectId, id: bot.id }, key);
  assert.equal(restored.list().projects[0].coordinatorId, undefined);
});

test('selecting a Bot for one run preserves the project default and clearing its route releases the default', () => {
  const { board, projectId, members, publish, view } = setup();
  const id = board.edit('collab.saveBot', { projectId, name: 'API lead', routeId: 'api:reader' }, key, members).project.bots![0].id;
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: 'cx' }, key);
  members[0].online = false;
  const publicationId = publish();
  const request = { projectId, publicationId, revision: 1 };
  members[3].publicationRead = false;
  assert.throws(() => board.edit('collab.configureCoordinator', { projectId, coordinatorId: id }, key), /coordinator_unavailable/);
  assert.throws(() => board.publication('collab.replanPublication', { ...request, coordinatorId: id }, owner), /coordinator_unavailable/);
  members[3].publicationRead = true;
  board.publication('collab.replanPublication', { ...request, coordinatorId: id }, owner);
  assert.equal(view().coordinatorId, 'cx');
  assert.equal(view().publications![0].coordinatorId, id);
  assert.equal(view().tasks[0].targetDeviceId, 'api:reader');
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: id }, key);
  board.edit('collab.configureMember', { projectId, deviceId: 'api:reader', enabled: false }, key);
  assert.equal(view().coordinatorId, undefined);
});

test('an offline default coordinator can be replaced for this run and the publisher can restore a prior validated draft', () => {
  const { board, projectId, members, view, finish, confirm } = setup();
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: 'cx' }, key);
  members[0].online = false;
  const publicationId = randomUUID();
  board.publication('collab.publishTask', { projectId, messageId: publicationId, goal: 'Fix sync', constraints: 'Keep the relay compatible' }, owner);
  const run = () => view().publications![0];
  const request = (revision: number) => ({ projectId, publicationId, revision });
  assert.equal(run().status, 'blocked');
  assert.throws(() => board.publication('collab.replanPublication', { ...request(1), coordinatorId: 'cx' }, owner), /coordinator_unavailable/);
  board.publication('collab.replanPublication', { ...request(1), coordinatorId: 'second' }, owner);
  finish('second', JSON.stringify({ steps: [step('repair', 'second')], reviewerId: 'agy',
    brief: { constraints: 'Change the protocol', acceptance: 'Reconnect after switching networks' } }));
  assert.equal(view().coordinatorId, 'cx');
  assert.equal(run().coordinatorId, 'second');
  const proposed = run().plan!;
  assert.deepEqual(proposed.brief, { constraints: 'Keep the relay compatible', acceptance: 'Reconnect after switching networks' });
  board.publication('collab.updatePublicationPlan', { ...request(2), plan: { ...proposed,
    brief: { ...proposed.brief, acceptance: 'A temporary alternate criterion' } } }, owner);
  assert.throws(() => board.publication('collab.updatePublicationPlan', { ...request(2), restorePrevious: true }, owner), /stale/);
  board.publication('collab.updatePublicationPlan', { ...request(3), restorePrevious: true }, owner);
  assert.deepEqual(run().plan?.brief, proposed.brief);
  confirm(publicationId, 4);
  assert.match(view().tasks.find(task => task.publicationRole === 'work')!.instructions, /Reconnect after switching networks/);
  assert.match(view().tasks.find(task => task.publicationRole === 'review')!.instructions, /Reconnect after switching networks/);
});

test('a Run planner can propose a graph while the owner start gate fences its workers until manual release', () => {
  const f = setup(), runId = f.publish(), gateId = randomUUID();
  const projectId = f.projectId, admin = { ...owner, owner: true };
  f.board.manageFlow('collab.addDecisionGate', { projectId, gateId, title: 'Approve rollout' }, admin);
  assert.throws(() => f.board.manageFlow('collab.setRunGate', { projectId, runId, gateId },
    { ...other, owner: false }), /account_forbidden/);
  f.board.manageFlow('collab.setRunGate', { projectId, runId, gateId }, admin);
  f.propose(runId, [step('repair', 'cx')]);
  f.confirm(runId);
  assert.equal(f.view().publications![0].startGateId, gateId);
  assert.throws(() => f.board.manageFlow('collab.setRunGate', { projectId, runId, gateId: null }, admin), /gate_run_locked/);
  assert.equal(f.claim('cx'), null);
  assert.equal(f.claim('agy'), null);
  f.board.manageFlow('collab.releaseDecisionGate', { projectId, taskId: gateId }, admin);
  assert.equal(f.claim('agy'), null);
  const assigned = f.claim('cx');
  assert.equal(assigned.task.publicationId, runId);
  assert.equal(assigned.task.publicationRole, 'work');
});

test('publication binds the original author, checked file scopes, disclosed baseline, independent review and a single confirmed task graph', () => {
  const f = setup(),
    id = f.publish(),
    plan = [step('first', 'cx', ['src']), step('second', 'second', ['SRC/tool.ts'])];
  const pub = () => f.view().publications![0];
  assert.equal(f.view().roomMessages![0].publicationId, id);
  assert.equal(f.publish(id), id);
  assert.equal(f.view().tasks.length, 1);
  assert.equal(f.board.claim('cx', key('cx')).assignment, null);
  assert.throws(() => f.confirm(id), /not_ready/);
  f.propose(id, plan);
  assert.equal(pub().status, 'proposed');
  assert.equal(pub().plan?.baseline, base);
  assert.deepEqual(pub().plan?.steps[1].dependsOn, ['first']);
  const request = { projectId: f.projectId, publicationId: id, revision: 1 };
  assert.throws(
    () => f.board.publication('collab.confirmPublication', { ...request, authorId: owner.id }, other),
    /author_required/
  );
  assert.throws(() => f.confirm(id, 0), /stale/);
  f.members[0].publicationBaseline = 'b'.repeat(40);
  assert.match(pub().blocker!, /baseline_mismatch/);
  assert.throws(() => f.confirm(id), /baseline_mismatch/);
  f.members[0].publicationBaseline = base;
  f.members[0].name = 'Renamed';
  assert.match(pub().blocker!, /binding_changed/);
  f.members[0].name = 'cx';
  f.confirm(id);
  f.confirm(id);
  const tasks = f.view().tasks;
  assert.equal(tasks.length, 4);
  assert.equal(tasks[1].worktreeMode, 'required');
  assert.deepEqual(tasks[1].allowedPaths, ['src']);
  assert.equal(tasks[3].workspaceEdits, false);
  assert.equal(tasks[3].worktreeMode, 'off');
  assert.ok(tasks.every((t) => !t.roomMessageId));
  assert.equal(f.claim('second'), null);
  const assigned = f.claim('cx');
  assert.throws(
    () =>
      f.board.recordWorktree('cx', key('cx'), {
        projectId: f.projectId,
        taskId: assigned.task.id,
        claimId: assigned.claimId,
        path: '/tmp/wt',
        branch: 'task',
        base: 'b'.repeat(40)
      }),
    /baseline_mismatch/
  );
  f.board.finish('cx', key('cx'), {
    projectId: f.projectId,
    taskId: assigned.task.id,
    claimId: assigned.claimId,
    status: 'completed',
    result: 'I wrote it.'
  });
  assert.equal(pub().blocker, 'collab_publication_task_failed');
  assert.throws(
    () => f.board.edit('collab.retryTask', { ...request, taskId: assigned.task.id }, key, [], other.id),
    /author_required/
  );
});

test('overlapping publications and legacy writes wait for each other, and detached patch/test receipts reach the reviewer', () => {
  const f = setup(),
    a = f.publish();
  f.propose(a, [step('a', 'cx', ['src'])]);
  const b = f.publish();
  f.propose(b, [step('b', 'second', ['src/main.ts'])]);
  f.confirm(a);
  f.confirm(b);
  const assignment = f.claim('cx');
  assert.equal(f.claim('second'), null);
  f.board.edit(
    'collab.addTask',
    { projectId: f.projectId, title: 'legacy edit', targetDeviceId: 'agy', workspaceEdits: true },
    key
  );
  assert.equal(f.claim('agy'), null);
  const common = { projectId: f.projectId, taskId: assignment.task.id, claimId: assignment.claimId };
  f.board.recordWorktree('cx', key('cx'), { ...common, path: '/tmp/pub-a', branch: 'task', base });
  const patch = 'diff --git a/src/main.ts b/src/main.ts\n--- a/src/main.ts\n+++ b/src/main.ts\n@@ -1 +1 @@\n-x\n+y\n';
  const hash = createHash('sha256').update(patch).digest('hex');
  const receipt = {
    ...common,
    status: 'completed',
    result: 'Implemented and tested.',
    worktreePatch: patch,
    worktreePatchHash: hash,
    publicationTests: [{ command: 'npm test', exitCode: 0 }]
  };
  f.board.finish('cx', key('cx'), receipt);
  f.board.finish('cx', key('cx'), receipt);
  const reviewed = f.claim('agy');
  assert.equal(reviewed.task.publicationRole, 'review');
  assert.deepEqual(
    reviewed.patches?.map((p) => p.content),
    [patch]
  );
  assert.match(reviewed.previousResults.join(''), /npm test/);
  const reviewerReceipt = {
    projectId: f.projectId,
    taskId: reviewed.task.id,
    claimId: reviewed.claimId,
    status: 'completed',
    result: review
  };
  f.board.finish('agy', key('agy'), reviewerReceipt);
  const legacy = f.claim('agy');
  assert.equal(legacy.task.title, 'legacy edit');
  assert.equal(f.claim('second'), null);
  f.board.finish('agy', key('agy'), {
    projectId: f.projectId,
    taskId: legacy.task.id,
    claimId: legacy.claimId,
    status: 'completed',
    result: 'done'
  });
  assert.equal(f.claim('second').task.publicationId, b);
});

test('a published draft recovers from unavailable planners, invalid plans and restart; old revisions cannot run', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'pub-board-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json'),
    f = setup(path);
  f.members.forEach((m) => (m.online = false));
  const id = f.publish(),
    request = { projectId: f.projectId, publicationId: id };
  assert.equal(f.view().publications![0].blocker, 'collab_publication_no_planner');
  f.members.forEach((m) => (m.online = true));
  f.board.publication('collab.replanPublication', { ...request, revision: 1 }, owner);
  f.finish('cx', '{"steps":42}');
  assert.equal(f.view().publications![0].status, 'blocked');
  f.board.publication('collab.replanPublication', { ...request, revision: 2 }, owner);
  assert.throws(() => f.board.publication('collab.replanPublication', { ...request, revision: 2 }, owner), /stale/);
  f.claim('cx');
  const recovered = new CollaborationBoard(path, () => [], f.directory);
  assert.equal(recovered.list().projects[0].publications![0].canReplan, true);
  assert.ok(!recovered.list().projects[0].tasks.some((t) => t.publicationRole === 'work'));
});

test('rejected independent review supports an author-approved bounded revision retaining previous attempts', () => {
  const f = setup(),
    id = f.publish(),
    read = { ...step('report', 'api:reader', []), permission: 'read' as const };
  f.propose(id, [read]);
  f.confirm(id);
  f.finish('api:reader', 'Initial report');
  const rejected = f.finish('agy', JSON.stringify({ decision: 'changes_requested', evidence: 'Explain the missing test.' }))
    .assignment.task;
  const request = { projectId: f.projectId, publicationId: id, revision: 1, reviewTaskId: rejected.id };
  assert.throws(() => f.board.publication('collab.revisePublication', request, other), /author_required/);
  f.board.publication('collab.revisePublication', request, owner);
  assert.throws(() => f.board.publication('collab.revisePublication', request, owner), /stale/);
  assert.equal(f.view().publications![0].blocker, undefined);
  const repaired = f.finish('api:reader', 'New report').assignment;
  assert.match(repaired.previousResults.join(''), /Initial report/);
  assert.match(repaired.task.instructions, /missing test/);
  assert.equal(repaired.task.workspaceEdits, false);
  f.finish('agy', review);
  assert.equal(f.view().publications![0].status, 'completed');
  assert.equal(f.view().tasks.find((t) => t.id === rejected.id)?.status, 'failed');
});

test('first available restricted planner resumes a blocked publication without starting execution', () => {
  const f = setup();
  f.members.forEach((member) => (member.online = false));
  const id = f.publish();
  const planner = f.members[0];
  planner.online = true;
  planner.publicationBlocker = 'workspace_unavailable';
  assert.equal(f.claim('cx'), null);
  planner.publicationBlocker = 'git_baseline_missing';
  delete planner.publicationBaseline;
  f.members[1].online = true;
  const proposal = { ...step('read', 'cx', []), permission: 'read' };
  f.finish('cx', JSON.stringify({ steps: [proposal], reviewerId: 'agy' }));
  assert.equal(f.view().publications![0].status, 'proposed');
  assert.equal(f.view().tasks.filter((t) => t.publicationId === id).length, 1);
  assert.throws(
    () => parsePublicationPlan(JSON.stringify({ steps: [step('write', 'cx')], reviewerId: 'agy' }), f.members),
    /baseline/
  );
  planner.publicationBlocker = 'workspace_unavailable';
  assert.equal(f.view().publications![0].blocker, 'workspace_unavailable');
});

test('planner output rejects escalation, unavailable routes, independent-review collisions, unsafe paths and dependency cycles', () => {
  const f = setup();
  const parse = (steps: unknown[], reviewerId = 'agy') =>
    parsePublicationPlan(JSON.stringify({ steps, reviewerId }), f.members);
  const reads = parse([{...step('a','cx'),permission:'read'},{...step('b','second'),permission:'read'}]);
  assert.deepEqual(reads.steps.map(s=>s.dependsOn),[[],[]]);
  for (const p of [
    '../outside',
    'C:/path',
    'a//b',
    'src/',
    'a\\b',
    '.git/HEAD',
    '.git~1/HEAD',
    'foo/*',
    'src/con.txt',
    'a\u0000b',
    'x.'
  ])
    assert.throws(() => publicationPath(p));
  assert.throws(() => parse([step('first', 'api:reader')]), /capability/);
  assert.throws(() => parse([step('first', 'cx')], 'cx'), /independent/);
  assert.throws(() => parse([{ ...step('first', 'cx'), permission: 'full' }]), /invalid_plan/);
  assert.throws(
    () =>
      parse([
        { ...step('first', 'cx'), dependsOn: ['second'] },
        { ...step('second', 'second'), dependsOn: ['first'] }
      ]),
    /dependencies/
  );
  assert.throws(() => parse([{ ...step('first', 'cx'), commands: ['run it'] }]), /invalid_plan/);
});
