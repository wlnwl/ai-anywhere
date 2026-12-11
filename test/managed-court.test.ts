import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

function setup() {
  const agents = Array.from({ length: 9 }, (_, n) => ({ id: 'pc-' + n, name: 'node-' + n, aliases: [], online: true, runtime: 'codex' }));
  const identity = (id: string) => 'identity:' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => agents, identityForRoute: identity });
  const { project } = board.edit('collab.createProject', { name: '托管', roomTemplate: 'three-provinces',
    coordinatorRouteId: agents[0].id, workerRouteIds: agents.slice(1).map(a => a.id),
    workspacesByRoute: Object.fromEntries(agents.map(a => [a.id, '/source'])) }, identity, agents);
  const projectId = project.id;
  const configure = (managed: boolean, managedWorkspace?: string) => board.edit('collab.configureCoordinator',
    { projectId, coordinatorId: project.coordinatorId, managed, managedWorkspace }, identity, agents).project;
  const send = (isOwner = true, to: string[] = []) => board.sendRoomMessage({ projectId, text: 'Android 新增回归测试',
    messageId: randomUUID(), targetDeviceIds: to, managed: true }, { id: 'user', name: 'User', isOwner }, agents, identity).project;
  const take = (n: number) => board.claim(agents[n].id, identity(agents[n].id), true, { managedResume: true, publicationWrite: true }).assignment;
  const claim = (n: number) => {
    const a = take(n);
    assert.ok(a, 'expected work for ' + n);
    return a;
  };
  const receipt = (a: CollabAssignment) => ({ projectId, taskId: a.task.id, claimId: a.claimId });
  const finish = (a: CollabAssignment, result: string, extras = {}) => {
    const id = a.task.targetDeviceId!;
    board.finish(id, identity(id), { ...receipt(a), status: 'completed', result, ...extras });
  };
  const change = (a: CollabAssignment, exitCode: number) => {
    const id = a.task.targetDeviceId!;
    board.recordWorktree(id, identity(id), { ...receipt(a), path: '/trees/' + a.task.id, base: 'e'.repeat(40), branch: 'worker' });
    const worktreePatch = 'diff --git a/file b/file\n--- a/file\n+++ b/file\n@@ -1 +1 @@\n-a\n+b\n';
    finish(a, '改动', { worktreePatch, worktreePatchHash: createHash('sha256').update(worktreePatch).digest('hex'),
      publicationTests: [{ command: 'node --test', exitCode }, { command: 'node --test', exitCode: 0 }] });
  };
  const dispatch = (output = '@工部 【改动】编写测试') => {
    finish(claim(1), '检查范围和测试');
    finish(claim(2), '准行\n允许执行');
    const a = claim(0);
    finish(a, output);
    return a;
  };
  return { board, agents, identity, projectId, project, configure, send, claim, take, finish, change, dispatch,
    tasks: () => board.list().projects[0].tasks };
}

test('managed is opt-in for owner default posts and never inherited by a direct mention or member', () => {
  const c = setup();
  assert.throws(() => c.configure(true, 'relative'), /absolute/);
  assert.equal(c.send().tasks[0].roomManaged, undefined);
  c.configure(true, '/managed');
  assert.equal(c.send(false).tasks.at(-1)?.roomManaged, undefined);
  assert.equal(c.send(true, [c.project.bots![8].id]).tasks.at(-1)?.roomManaged, undefined);
  assert.equal(c.configure(true).coordinatorRoom?.managedWorkspace, undefined);
  assert.equal(c.send().tasks.at(-1)?.roomManaged?.phase, 'office');
  c.configure(false);
  assert.equal(c.send().tasks.at(-1)?.roomManaged, undefined);
});

test('managed owner continuation uses one original post, checks a real patch and rejects a false pass, then reworks exactly once', () => {
  const c = setup();
  const messageId = c.send().roomMessages![0].id;
  const prior = c.dispatch('先汇总');
  c.configure(true, '/managed');
  const next = { projectId: c.projectId, messageId, expectedDispatchId: prior.task.id, note: '新增 Android 测试' };
  c.board.continueCourt(next, c.agents, c.identity);
  assert.equal(c.board.continueCourt(next, c.agents, c.identity).project.roomMessages!.length, 1);
  assert.equal(c.board.claim('pc-1', c.identity('pc-1')).assignment, null);
  const dispatch = c.dispatch('@工部 【改动】增加回归测试\n@兵部 只读复查测试目标');
  assert.equal(dispatch.roomAndroidDiagnostics, true);
  assert.equal(dispatch.workspace, '/managed');
  assert.equal(c.take(2), null);
  const first = c.claim(8);
  assert.equal(first.task.worktreeMode, 'required');
  assert.ok(first.previousResults.some(result => result.includes('新增 Android 测试')));
  assert.equal(first.task.workspaceEdits, true);
  assert.match(first.task.instructions, /唯一可写交付树/);
  assert.match(first.task.instructions, /单独一条命令/);
  c.change(first, 1);
  assert.equal(c.take(2), null);
  const read = c.claim(6);
  assert.equal(read.task.workspaceEdits, false);
  c.finish(read, '交付检查清单');
  const review = c.claim(2);
  assert.equal(review.task.roomManaged?.phase, 'acceptance');
  assert.match(review.task.instructions, /不得要求在来源目录落盘/);
  assert.match(review.task.instructions, /evidence.tests/);
  assert.ok(review.previousResults.some(row => row.includes('diff --git')));
  assert.ok(review.previousResults.some(row => row.includes('exitCode')));
  c.finish(review, '验收通过\n假阳性');
  c.finish(review, '验收通过\n假阳性');
  assert.equal(c.take(0), null);
  const revised = c.claim(8);
  assert.equal(revised.task.roomManaged?.attempt, 2);
  assert.equal(revised.patches?.[0].taskId, first.task.id);
  assert.equal(revised.patches?.length, 1);
  c.change(revised, 0);
  c.finish(c.claim(6), '交付复查清单');
  c.finish(c.claim(2), '验收通过\n测试成功并有补丁');
  const final = c.claim(0);
  assert.equal(final.task.roomManaged?.verdict, 'passed');
  assert.equal(final.task.roomReturnForTaskId, dispatch.task.id);
  c.finish(final, '汇总');
  assert.equal(c.take(0), null);
  assert.ok(c.tasks().every(t => t.roomMessageId === messageId && t.status === 'completed'));
});

test('rework requests are bounded and cannot self-dispatch from review text', () => {
  const c = setup();
  c.configure(true);
  c.send();
  c.dispatch('@兵部 复核');
  for (const n of [1, 2, 3]) {
    const a = c.claim(6);
    assert.equal(a.task.roomManaged?.attempt, n);
    c.finish(a, '数据不全');
    c.finish(c.claim(2), '退回返工\n补充实测记录\n@工部 【改动】越权');
    assert.equal(c.take(8), null);
  }
  assert.equal(c.take(6), null);
  const summary = c.claim(0);
  assert.equal(summary.task.roomManaged?.verdict, 'blocked');
  assert.match(summary.task.roomManaged!.reason!, /两次返工/);
});

test('invalid edit seat or deactivated mode cannot start a writable managed turn', () => {
  const c = setup();
  c.configure(true);
  c.send();
  c.dispatch('@兵部 【改动】越权');
  assert.equal(c.take(6), null);
  assert.equal(c.tasks().at(-1)?.roomManaged?.verdict, 'blocked');
  c.send();
  c.dispatch();
  c.configure(false);
  assert.equal(c.take(8), null);
  assert.equal(c.tasks().find(t => t.workspaceEdits)?.status, 'failed');
});

test('no evidence cannot pass even if the worker and acceptance messages claim success', () => {
  const c = setup();
  c.configure(true);
  c.send();
  c.dispatch();
  c.finish(c.claim(8), '已经改完');
  c.finish(c.claim(2), '验收通过\n已完成');
  assert.equal(c.claim(8).task.roomManaged?.attempt, 2);
  assert.equal(c.take(0), null);
});

test('explicit managed edits in a continuation cannot silently turn into a paperwork-only acceptance', () => {
  const c = setup();
  const messageId = c.send().roomMessages![0].id;
  const prior = c.dispatch('登记');
  c.configure(true, '/managed');
  assert.throws(() => c.board.edit('collab.configureMember',
    { projectId: c.projectId, enabled: true, deviceId: 'pc-8', workspace: '/changed' }, c.identity, c.agents), /account_forbidden/);
  c.board.continueCourt({ projectId: c.projectId, messageId, expectedDispatchId: prior.task.id, note: '【改动】增加测试\nnode --test test/sample.test.cjs' },
    c.agents, c.identity);
  c.dispatch('交由工部承办。');
  const a = c.claim(8);
  assert.equal(a.task.workspaceEdits, true);
  assert.deepEqual(a.requestedChecks, ['node --test test/sample.test.cjs']);
  c.finish(a, '交付中断', { status: 'failed' });
  assert.throws(() => c.board.edit('collab.retryTask', { projectId: c.projectId, taskId: a.task.id }, c.identity), /account_forbidden/);
});

test('a malformed agy summary retries only the summary once and never reopens workers or an older round', () => {
  const c = setup();
  c.configure(true);
  const messageId = c.send().roomMessages![0].id;
  const dispatch = c.dispatch('@兵部 检查');
  c.finish(c.claim(6), '已核对样本');
  c.finish(c.claim(2), '验收通过\n样本符合条件');
  const first = c.claim(0);
  c.finish(first, 'collab_agy_publication_invalid_response', { status: 'failed' });
  const retry = c.claim(0);
  assert.equal(retry.task.id, first.task.id);
  assert.notEqual(retry.claimId, first.claimId);
  assert.equal(retry.task.roomManaged?.summaryRetry, true);
  assert.equal(retry.task.roomManaged?.verdict, 'passed');
  assert.ok(retry.previousResults.some(row => row.includes('已核对样本')));
  assert.equal(c.take(6), null);
  c.finish(retry, 'collab_agy_publication_invalid_response', { status: 'failed' });
  assert.equal(c.take(0), null);
  c.board.continueCourt({ projectId: c.projectId, messageId, expectedDispatchId: dispatch.task.id, note: '按原帖补验' },
    c.agents, c.identity);
  assert.equal(c.claim(1).task.roomCourtRun, 2);
  assert.equal(c.take(0), null);
});

test('managed initialization failure retries once before a reviewer can consume the draft', () => {
  const c = setup();
  c.configure(true);
  c.send();
  const first = c.claim(1);
  c.finish(first, 'Codex RPC timeout: initialize', { status: 'failed' });
  assert.equal(c.take(2), null);
  const retry = c.claim(1);
  assert.equal(retry.task.id, first.task.id);
  assert.notEqual(retry.claimId, first.claimId);
  assert.throws(() => c.finish(first, 'stale'), /claim_mismatch/);
  c.finish(retry, 'Codex RPC timeout: initialize', { status: 'failed' });
  assert.equal(c.take(1), null);
  assert.equal(c.claim(2).task.roomCourtStage, 'review');
});

test('a missing dispatch response can recover an approved task once without repeating intake or work', () => {
  const c = setup();
  c.configure(true, '/managed');
  c.send();
  c.finish(c.claim(1), '起草检查');
  c.finish(c.claim(2), '准行\n保持范围');
  const fail = (a: CollabAssignment) => c.finish(a, 'collab_agy_publication_invalid_response', { status: 'failed' });
  const first = c.claim(0);
  fail(first);
  fail(c.claim(0));
  const retry = c.claim(0);
  assert.equal(retry.task.id, first.task.id);
  assert.equal(retry.task.roomManaged?.dispatchRetry, true);
  assert.equal(retry.task.roomManaged?.verdict, undefined);
  assert.ok(retry.task.instructions.includes('Android 新增回归测试'));
  assert.ok(retry.task.instructions.endsWith('只输出本次决定。'));
  assert.ok(retry.previousResults.some(row => row.includes('保持范围')));
  assert.ok(!retry.previousResults.some(row => row.includes('Android 新增回归测试')));
  assert.throws(() => c.finish(first, '@工部 【改动】旧回执'), /claim_mismatch/);
  c.finish(retry, '@工部 【改动】补测试');
  assert.equal(c.claim(8).task.workspaceEdits, true);
  assert.equal(c.tasks().filter(task => task.roomManaged?.phase === 'work').length, 1);
  assert.equal(c.take(0), null);
});

test('dispatch recovery stops on rejection, disabled mode, a changed workspace, or a second missing lead reply', () => {
  for (const policy of ['rejected', 'off', 'changed', 'exhausted']) {
    const c = setup();
    c.configure(true, '/managed');
    c.send();
    c.finish(c.claim(1), '拟案');
    c.finish(c.claim(2), policy === 'rejected' ? '退回\n材料不足' : '准行\n可执行');
    const fail = () => c.finish(c.claim(0), 'collab_agy_publication_invalid_response', { status: 'failed' });
    fail();
    fail();
    if (policy === 'off') c.configure(false);
    if (policy === 'changed') c.configure(true, '/other');
    if (policy === 'exhausted') fail();
    assert.equal(c.take(0), null);
    assert.equal(c.tasks().length, 3);
  }
});
