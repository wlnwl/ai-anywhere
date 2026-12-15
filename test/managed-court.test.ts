import { managedDefaults } from '../src/shared/managed-policy.js';
import { checkedTransfer } from '../src/connector/managed-activity.js';
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

function setup(file: string | null = null, uploads: Record<string, { name: string; proofKind?: 'apk' | 'image' | 'pdf' }> = {}) {
  const agents = Array.from({ length: 9 }, (_, n) => ({ id: 'pc-' + n, name: 'node-' + n, aliases: [], online: true, runtime: 'codex' }));
  const identity = (id: string) => 'identity:' + id;
  const makeBoard = () => new CollaborationBoard(file, () => [], {
    agents: () => agents, identityForRoute: identity,
    taskArtifacts(projectId, ids, worker) {
      assert.ok(Array.isArray(ids));
      return ids.map(id => ({ id, ...(uploads[id] ?? {name: 'test.log'}), sha256: createHash('sha256').update(id).digest('hex'), projectId, size: 123, createdAt: 1, worker }));
    },
  });
  let board = makeBoard();
  const { project } = board.edit('collab.createProject', { name: '托管', roomTemplate: 'three-provinces',
    coordinatorRouteId: agents[0].id, workerRouteIds: agents.slice(1).map(a => a.id),
    workspacesByRoute: Object.fromEntries(agents.map(a => [a.id, '/source'])) }, identity, agents);
  const projectId = project.id;
  const configure = (managed: boolean, managedWorkspace?: string) => board.edit('collab.configureCoordinator',
    { projectId, coordinatorId: project.coordinatorId, managed, managedWorkspace }, identity, agents).project;
  const send = (isOwner = true, to: string[] = [], text = 'Android 新增回归测试') => board.sendRoomMessage({ projectId, text,
    messageId: randomUUID(), targetDeviceIds: to, managed: true }, { id: 'user', name: 'User', isOwner }, agents, identity).project;
  const take = (n: number) => board.claim(agents[n].id, identity(agents[n].id), true, { managedResume: true, managedControl: true, publicationWrite: true, workerArtifacts: true }).assignment;
  const claim = (n: number) => {
    const a = take(n);
    assert.ok(a, 'expected work for ' + n);
    return a;
  };
  const receipt = (a: CollabAssignment) => ({ projectId, taskId: a.task.id, claimId: a.claimId });
  const finish = (a: CollabAssignment, result: string, extras = {}) => {
    const id = a.task.deviceId ?? a.task.targetDeviceId!;
    board.finish(id, identity(id), { ...receipt(a), status: 'completed', result, ...extras });
  };
  const change = (a: CollabAssignment, exitCode: number, command = 'node --test', replacement = 'b', extras = {}) => {
    const id = a.task.deviceId ?? a.task.targetDeviceId!;
    board.recordWorktree(id, identity(id), { ...receipt(a), path: '/trees/' + a.task.id, base: 'e'.repeat(40), branch: 'worker' });
    const worktreePatch = 'diff --git a/file b/file\n--- a/file\n+++ b/file\n@@ -1 +1 @@\n-a\n+' + replacement + '\n';
    finish(a, '改动', { worktreePatch, worktreePatchHash: createHash('sha256').update(worktreePatch).digest('hex'),
      publicationTests: [{ command, exitCode }, { command, exitCode: 0 }], ...extras });
  };
  const dispatch = (output = '@工部 【改动】编写测试') => {
    finish(claim(1), '检查范围和测试');
    finish(claim(2), '准行\n允许执行');
    const a = claim(0);
    finish(a, output);
    return a;
  };
  return { get board() { return board; }, restart() { board = makeBoard(); },
    agents, identity, projectId, project, configure, send, claim, take, receipt, finish, change, dispatch,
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
  assert.equal(revised.task.roomManaged?.failureKind, 'tests');
  assert.equal(revised.task.roomManaged?.recovery, 'repair');
  c.change(revised, 0);
  assert.equal(c.take(6), null);
  const verified = c.claim(2);
  assert.deepEqual(verified.task.roomManaged?.retainedWorkIds, [read.task.id]);
  assert.ok(verified.previousResults.some(row => row.includes('交付检查清单')));
  c.finish(verified, '验收通过\n测试成功并有补丁');
  const final = c.claim(0);
  assert.deepEqual(final.task.roomManaged?.retainedWorkIds, [read.task.id]);
  assert.ok(final.previousResults.some(row => row.includes('交付检查清单')));
  assert.equal(final.task.roomManaged?.failureKind, undefined);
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
  const draft = c.claim(1);
  assert.equal(draft.task.roomCourtRun, 2);
  assert.ok(draft.previousResults.some(row => row.includes('previousCheckpoint') && row.includes('已核对样本')));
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

test('named test proof is collected on the previous patch after restart, without rerunning successful peers', t => {
  const root = mkdtempSync(join(tmpdir(), 'aia-managed-checkpoint-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const c = setup(join(root, 'board.json'));
  const command = 'node --test test/validate-preview-receipts.test.cjs';
  c.configure(true, '/managed');
  c.send(true, [], '【改动】复验\n' + command);
  c.dispatch('@工部 【改动】补验\n@兵部 核对范围');
  const first = c.claim(8);
  c.change(first, 0); // A redacted command alone is not proof of the owner's requested target.
  const peer = c.claim(6);
  c.finish(peer, '范围已核对');
  c.finish(c.claim(2), '验收通过\n工部称已完成');
  c.restart();
  assert.equal(c.take(6), null);
  const evidence = c.claim(8);
  assert.equal(evidence.task.roomManaged?.failureKind, 'evidence');
  assert.equal(evidence.task.roomManaged?.recovery, 'verify');
  assert.match(evidence.task.instructions, /保持代码与补丁不变/);
  assert.equal(evidence.patches?.[0].taskId, first.task.id);
  assert.deepEqual(evidence.requestedChecks, [command]);
  const route = evidence.task.targetDeviceId!;
  assert.ok(c.board.holdManagedClaim(evidence.claimId));
  c.restart();
  assert.equal(c.take(8), null);
  assert.equal(c.take(2), null);
  assert.deepEqual(c.board.runningManagedClaims(), [evidence.claimId]);
  assert.throws(() => c.board.resumeManagedClaim(route, 'another-device', c.receipt(evidence)), /claim_mismatch/);
  assert.equal(c.board.resumeManagedClaim(route, c.identity(route), c.receipt(evidence)), 'running');
  c.change(evidence, 0, command);
  c.restart();
  assert.equal(c.board.resumeManagedClaim(route, c.identity(route), c.receipt(evidence)), 'finished');
  assert.equal(c.take(8), null);
  const review = c.claim(2);
  assert.ok(review.previousResults.some(row => row.includes(command)));
  assert.ok(review.previousResults.some(row => row.includes('范围已核对')));
  c.finish(review, '验收通过\n测试文件及补丁已核对');
  c.restart();
  const summary = c.claim(0);
  assert.equal(summary.task.roomManaged?.verdict, 'passed');
  assert.deepEqual(summary.task.roomManaged?.retainedWorkIds, [peer.task.id]);
  assert.equal(c.tasks().filter(row => row.roomBotId === peer.task.roomBotId).length, 1);
});

test('unchanged patch and redacted tests stop repeat evidence loops, even when reviews claim success', () => {
  const c = setup();
  c.configure(true, '/managed');
  c.send(true, [], '【改动】复验\nnode --test test/file.test.js');
  c.dispatch();
  for (const attempt of [1, 2]) {
    const a = c.claim(8);
    assert.equal(a.task.roomManaged?.attempt, attempt);
    c.change(a, 0);
    c.finish(c.claim(2), '验收通过\n工部报告通过');
  }
  assert.equal(c.take(8), null);
  const summary = c.claim(0);
  assert.equal(summary.task.roomManaged?.verdict, 'blocked');
  assert.equal(summary.task.roomManaged?.failureKind, 'stalled');
  assert.equal(summary.task.roomManaged?.recovery, 'manual');
  assert.match(summary.task.roomManaged!.reason!, /停止重复返工/);
});

test('evidence-only rework cannot silently replace the patch, and a failed write is never replayed', () => {
  for (const failure of ['changed', 'disconnected']) {
    const c = setup();
    c.configure(true, '/managed');
    c.send();
    c.dispatch();
    c.change(c.claim(8), 0);
    c.finish(c.claim(2), '退回返工\n补证：工部\n请补测试记录');
    const evidence = c.claim(8);
    assert.equal(evidence.task.roomManaged?.recovery, 'verify');
    if (failure === 'changed') c.change(evidence, 0, 'node --test', 'changed');
    else {
      const { targetDeviceId: route, id } = evidence.task;
      c.board.recordWorktree(route!, c.identity(route!), { projectId: c.projectId, taskId: id, claimId: evidence.claimId,
        path: '/tree', base: 'e'.repeat(40), branch: 'feature' });
      c.board.disconnected(evidence.claimId);
    }
    c.finish(c.claim(2), '验收通过\n错误结论');
    assert.equal(c.take(8), null);
    const summary = c.claim(0);
    assert.equal(summary.task.roomManaged?.verdict, 'blocked');
    assert.equal(summary.task.roomManaged?.failureKind, failure === 'changed' ? 'implementation' : 'execution');
  }
});

test('returning only a named read-only ministry preserves successful Works receipts and its diff', () => {
  const c = setup();
  c.configure(true, '/managed');
  c.send();
  c.dispatch('@工部 【改动】修复\n@兵部 复核范围');
  const work = c.claim(8);
  c.change(work, 0);
  c.finish(c.claim(6), '仅检查环境');
  c.finish(c.claim(2), '退回返工\n返工：兵部\n核对覆盖范围');
  assert.equal(c.take(8), null);
  const retry = c.claim(6);
  assert.equal(retry.task.workspaceEdits, false);
  c.finish(retry, '已覆盖');
  const review = c.claim(2);
  assert.deepEqual(review.task.roomManaged?.retainedWorkIds, [work.task.id]);
  assert.ok(review.previousResults.some(row => row.includes('diff --git')));
  c.finish(review, '验收通过\n范围与补丁已核对');
  const summary = c.claim(0);
  assert.equal(summary.task.roomManaged?.verdict, 'passed');
  assert.ok(summary.previousResults.some(row => row.includes('patchHash')));
});

test('a failed upload needs a new file receipt even when a later worker and review claim success', () => {
  for (const upload of [true, false]) {
    const c = setup();
    c.configure(true, '/managed');
    c.send();
    c.dispatch();
    const first = c.claim(8);
    assert.equal(first.workerArtifacts, true);
    c.change(first, 0, 'node --test', 'b', { artifactIssue: 'upload_failed' });
    const check = c.claim(2);
    assert.ok(check.previousResults.some(row => row.includes('upload_failed')));
    c.finish(check, '验收通过\n声称交付成功');
    const next = c.claim(8);
    assert.equal(next.task.roomManaged?.failureKind, 'evidence');
    assert.equal(next.task.roomManaged?.recovery, 'verify');
    const fileId = randomUUID();
    c.change(next, 0, 'node --test', 'b', upload ? { artifactIds: [fileId] } : {});
    const review = c.claim(2);
    if (upload) assert.ok(review.previousResults.some(row => row.includes('test.log')));
    c.finish(review, '验收通过\n测试通过');
    const summary = c.claim(0);
    assert.equal(summary.task.roomManaged?.verdict, upload ? 'passed' : 'blocked');
    if (upload) {
      assert.ok(summary.previousResults.some(row => row.includes('test.log')));
      assert.equal(c.tasks().find(t => t.id === next.task.id)?.publicationArtifacts?.[0].id, fileId);
    } else assert.equal(summary.task.roomManaged?.failureKind, 'stalled');
    assert.equal(c.take(8), null);
  }
});

test('a reviewer cannot add a new department, and changed project scope halts rework', () => {
  for (const scope of ['new department', 'workspace']) {
    const c = setup();
    c.configure(true, '/managed');
    c.send();
    c.dispatch();
    c.change(c.claim(8), 0);
    const review = c.claim(2);
    if (scope === 'workspace') c.configure(true, '/changed');
    c.finish(review, '退回返工\n返工：' + (scope === 'workspace' ? '工部' : '兵部') + '\n再检查');
    assert.equal(c.take(6), null);
    assert.equal(c.take(8), null);
    assert.equal(c.claim(0).task.roomManaged?.verdict, 'blocked');
  }
});

test('a saved handoff from the original managed schema is available after restart, scoped to the original workspace', t => {
  for (const changed of [false, true]) {
    const root = mkdtempSync(join(tmpdir(), 'aia-managed-handoff-'));
    t.after(() => rmSync(root, { recursive: true, force: true }));
    const c = setup(join(root, 'board.json'));
    c.configure(true, '/managed');
    const messageId = c.send().roomMessages![0].id;
    const dispatch = c.dispatch();
    const work = c.claim(8);
    c.change(work, 0);
    c.finish(c.claim(2), '验收通过\n已核对');
    c.finish(c.claim(0), '总指挥已汇总');
    const patch = c.tasks().find(task => task.id === work.task.id)!.worktreePatchHash!;
    c.restart();
    if (changed) c.configure(true, '/other');
    c.board.continueCourt({ projectId: c.projectId, messageId, expectedDispatchId: dispatch.task.id, note: '检查下一阶段' },
      c.agents, c.identity);
    const draft = c.claim(1);
    const checkpoint = draft.previousResults.find(row => row.includes('previousCheckpoint'));
    if (changed) assert.equal(checkpoint, undefined);
    else {
      assert.ok(checkpoint);
      const saved = JSON.parse(checkpoint).previousCheckpoint;
      assert.equal(saved.verdict, 'passed');
      assert.equal(saved.workers[0].patchHash, patch);
      assert.equal(saved.workers[0].tests[0].exitCode, 0);
      assert.equal(saved.workers[0].worktree.path, '/trees/' + work.task.id);
    }
    assert.equal(draft.patches, undefined);
    assert.equal(c.take(8), null);
  }
});

test('permanent environment failures stop once, while a transient read-only failure retries just that worker', () => {
  for (const result of ['collab_git_committed_base_required', 'collab_bot_model_unavailable', 'transient']) {
    const c = setup();
    c.configure(true, '/managed');
    c.send();
    c.dispatch('@工部 【改动】修复\n@兵部 复核');
    const write = c.claim(8);
    const peer = c.claim(6);
    if (result === 'transient') {
      c.change(write, 0);
      c.finish(peer, result, { status: 'failed' });
    } else {
      c.finish(write, result, { status: 'failed' });
      c.finish(peer, '复核已完成');
    }
    c.finish(c.claim(2), '退回返工\n请处理执行异常');
    assert.equal(c.take(8), null);
    if (result === 'transient') {
      const retry = c.claim(6);
      assert.equal(retry.task.roomManaged?.recovery, 'retry');
      assert.equal(retry.task.workspaceEdits, false);
    } else {
      assert.equal(c.take(6), null);
      const summary = c.claim(0);
      assert.equal(summary.task.roomManaged?.verdict, 'blocked');
      assert.equal(summary.task.roomManaged?.failureKind, 'external');
    }
  }
});

test('owner-requested APK cannot pass without a download, or with just a log despite a positive review', () => {
  for (const artifactIds of [[], [randomUUID()]]) {
    const c = setup();
    c.configure(true, '/managed');
    c.send(true, [], '【改动】交付可下载的新版 Debug APK');
    c.dispatch('@工部 【改动】修复布局并打包\n@兵部 复查布局');
    c.change(c.claim(8), 0, 'gradlew testDebugUnitTest', 'b', { artifactIds });
    c.finish(c.claim(6), '布局已复核');
    c.finish(c.claim(2), '验收通过\n代码和单元测试正常。');
    const job = c.claim(8);
    assert.equal(job.task.roomManaged?.recovery, 'verify');
    assert.match(job.task.roomManaged!.reason!, /APK/i);
    assert.equal(c.take(6), null);
    assert.equal(c.take(0), null);
  }
});

test('the same owner checklist follows the original post through proof-only rework and ignores filenames without format proof', () => {
  const apk = randomUUID(), picture = randomUUID(), renamed = randomUUID();
  const c = setup(null, {
    [apk]: { name: 'app-debug.apk', proofKind: 'apk' },
    [picture]: { name: 'screen.png', proofKind: 'image' },
    [renamed]: { name: 'renamed.apk' },
  });
  c.configure(true, '/managed');
  const post = c.send(true, [], '【改动】请交付可下载的新版 Debug APK，在Pixel 8 上测试旋转屏幕后恢复列表位置，附实测截图。\n./gradlew :app:connectedDebugAndroidTest');
  const office = post.tasks.at(-1)!.roomManaged!;
  assert.ok(office.checklist!.every(item => item.status === 'pending'));
  assert.deepEqual(office.checklist!.map(row => row.kind), ['patch','tests','tests','file','screenshot','device','review']);
  c.dispatch();
  const worker = c.claim(8);
  assert.equal(worker.task.roomManaged!.deviceTarget, 'Pixel 8');
  assert.ok(worker.roomAndroidDiagnostics);
  c.change(worker, 0, 'gradlew connectedDebugAndroidTest', 'b', { artifactIds: [renamed] });
  c.finish(c.claim(2), '验收通过\n已经看见设备和文件');
  const checklist = c.tasks().find(t => t.roomManaged?.phase === 'summary')!.roomManaged!.checklist!;
  for (const kind of ['device','screenshot','file'])
    assert.equal(checklist.find(r => r.kind === kind)?.status, 'missing');
  const next = c.claim(8);
  assert.equal(next.task.roomManaged!.recovery, 'verify');
  assert.equal(next.task.roomManaged!.deviceTarget, 'Pixel 8');
  c.change(next, 0, 'gradlew connectedDebugAndroidTest', 'b', { artifactIds: [apk, picture], deviceTestMatched: true });
  c.finish(c.claim(2), '验收通过\n完整文件与测试回执齐备');
  const summary = c.claim(0).task.roomManaged!;
  assert.equal(summary.verdict, 'passed');
  assert.ok(summary.checklist!.every(item => item.status === 'passed'));
  assert.match(summary.checklist!.find(i => i.kind === 'file')!.evidence!, /app-debug\.apk/);
});

test('a matching APK and screenshot alone cannot spoof the requested device and its test', () => {
  const apk = randomUUID(), picture = randomUUID();
  const c = setup(null, {
    [apk]: { name: 'app-debug.apk', proofKind: 'apk' }, [picture]: { name: 'screen.png', proofKind: 'image' },
  });
  c.configure(true, '/managed');
  c.send(true, [], '【改动】交付 APK，用Pixel 8 真机测试，附截图。');
  c.dispatch();
  const worker = c.claim(8);
  assert.throws(() => c.finish(worker, '真机通过', { deviceTestMatched: true,
    publicationTests: [{ command: 'gradlew testDebugUnitTest', exitCode: 0 }] }), /invalid_tests/);
  c.change(worker, 0, 'gradlew connectedDebugAndroidTest', 'b', { artifactIds: [apk,picture] });
  c.finish(c.claim(2), '验收通过\n已在真机上测试');
  assert.match(c.claim(8).task.roomManaged!.reason!, /Pixel 8/);
});

test('explicit PDF delivery and requested npm checks cannot be replaced by an unrelated successful test', () => {
  const pdf = randomUUID();
  const c = setup(null, { [pdf]: { name: 'report.pdf', proofKind: 'pdf' } });
  c.configure(true, '/managed');
  c.send(true, [], '【改动】导出 PDF 报告，不需要 APK 或截图。\nnpm run typecheck');
  c.dispatch();
  c.change(c.claim(8), 0, 'node --test', 'b', { artifactIds: [pdf] });
  c.finish(c.claim(2), '验收通过\n已上传');
  const next = c.claim(8);
  assert.match(next.task.roomManaged!.reason!, /npm run typecheck/);
  c.change(next, 0, 'npm run typecheck', 'b', { artifactIds: [pdf] });
  c.finish(c.claim(2), '验收通过\n证据齐全');
  const summary = c.claim(0).task.roomManaged!;
  assert.equal(summary.verdict, 'passed');
  assert.ok(!summary.checklist!.some(row => /APK|截图/.test(row.label)));
});

function supervised(options: Partial<typeof managedDefaults> = {}) {
  const c = setup();
  Object.assign(c.agents[6], { runtime: 'antigravity', publicationWrite: true, publicationBaseline: 'e'.repeat(40), managedControl: true });
  c.configure(true, '/source');
  c.board.edit('collab.setFailover', {projectId: c.projectId, routes: ['pc-6', 'pc-8']}, c.identity, [], 'owner', true);
  const save = (policy: unknown, owner = true) => c.board.edit('collab.setManagedPolicy', { projectId: c.projectId, policy },
    c.identity, [], 'owner', owner).project.managedPolicy;
  const current = save({ ...managedDefaults, ...options })!;
  return { c, current, save };
}

test('managed limits require owner, integer bounds, explicit backup grant and current enrollment', () => {
  const { c, save, current } = supervised();
  assert.throws(() => save(current, false), /account_forbidden/);
  for (const invalid of [{maxParallel: 7}, {maxMinutes: 3}, {maxMinutes: Infinity}, {maxRepeated: 1},
    {maxReworks: 0.5}, {diagnostics: 1}, {writeTransfer: 'yes'}])
    assert.throws(() => save({ ...current, ...invalid }), /policy_invalid/);
  assert.equal(save({ ...current, writeTransfer: true })?.writeTransfer, true);
  const project = c.board.edit('collab.setFailover', {projectId: c.projectId, routes: []}, c.identity, [], 'owner', true).project;
  assert.equal(project.managedPolicy?.writeTransfer, false);
  assert.throws(() => save({ ...current, writeTransfer: true }), /backup_required/);
});

test('one managed round shares execution slots, a single deadline and an Android diagnostics choice', () => {
  const { c } = supervised({maxParallel: 1, maxMinutes: 5, diagnostics: false});
  c.send(true, [], 'Android 改动并检查 ADB 和 JDK');
  const dispatch = c.dispatch('@工部 【改动】增加回归测试\n@兵部 核对范围');
  const writer = c.claim(8);
  assert.ok(writer.managedControl!.remainingMs > 0 && writer.managedControl!.remainingMs <= 300_000);
  assert.equal(writer.task.roomManaged!.deadline, dispatch.task.roomManaged!.deadline);
  assert.ok(!writer.roomAndroidDiagnostics);
  assert.equal(c.take(6), null);
  c.board.checkManagedActivity();
  assert.equal(c.tasks().find(row => row.targetDeviceId === 'pc-6')?.roomManaged?.queueIssue, 'capacity');
  c.change(writer, 0);
  assert.equal(c.claim(6).task.roomManaged?.queueIssue, undefined);
  c.board.checkManagedActivity(dispatch.task.roomManaged!.deadline! + 10);
  assert.equal(c.take(2), null);
  assert.ok(c.tasks().some(row => row.result === 'collab_managed_budget_reached'));
  assert.ok(!c.tasks().some(row => row.roomManaged?.verdict === 'passed'));
});

test('heartbeat cannot fake progress, carry private data, or continue after a claim ended', () => {
  const {c} = supervised();
  c.send();
  const a = c.claim(1);
  const id = c.identity('pc-1');
  const pulse = (stage: string, sequence: number, who = id) => c.board.managedPulse('pc-1', who,
    {...c.receipt(a), stage, sequence, command: 'PRIVATE-NEVER-STORE'});
  assert.throws(() => pulse('build', 1, 'stranger'), /claim_mismatch/);
  assert.throws(() => pulse('command', 1), /invalid_progress/);
  assert.equal(pulse('build', 1), true);
  const report = () => c.tasks().find(t => t.id === a.task.id)!.roomManaged!.activity!;
  const first = report();
  assert.equal(first.stage, 'build');
  assert.equal(pulse('reply', 0), false);
  assert.equal(pulse('model', 1), false);
  assert.doesNotMatch(JSON.stringify(report()), /PRIVATE/);
  c.board.checkManagedActivity(first.heartbeatAt + 91_000);
  assert.equal(report().warning, 'heartbeat');
  assert.ok(pulse('reply', 2));
  assert.equal(report().warning, undefined);
  c.finish(a, '拟案');
  assert.throws(() => pulse('reply', 3), /claim_mismatch/);
});

test('only a verified stopped writer and independent return can move a patch to another host on the same baseline', () => {
  const {c} = supervised({writeTransfer:true});
  c.send(true, [], '改动已有文件并测试');
  const dispatch = c.dispatch();
  const first = c.claim(8);
  assert.equal(first.managedControl?.preserveWork,true);
  c.change(first, 1, 'node --test','draft',{status:'failed', writerStopped:true});
  assert.equal(c.take(6),null);
  c.finish(c.claim(2),'退回返工\n返工：工部\n补上失败测试');
  assert.equal(c.take(8), null);
  const backup = c.claim(6);
  assert.deepEqual(checkedTransfer(backup),['file']);
  assert.equal(backup.managedControl?.preserveWork,false);
  assert.equal(backup.task.handover?.from,'pc-8');
  assert.equal(backup.task.handover?.to,'pc-6');
  assert.equal(backup.task.roomMessageId, dispatch.task.roomMessageId);
  const corrupt = structuredClone(backup);
  corrupt.patches![0].content += 'tampered';
  assert.throws(() => checkedTransfer(corrupt), /invalid_handoff/);
  c.change(backup,0,'node --test','repaired');
  const review = c.claim(2);
  assert.ok(review.previousResults.some(text => text.includes('repaired')));
  c.finish(review, '验收通过\n已核对候补的新测试回执');
  assert.equal(c.claim(0).task.roomManaged?.verdict, 'passed');
});

test('an AGY handoff with no command execution gets one same-round proof on the original writer', () => {
  for (const outcome of ['passed', 'changed', 'missing', 'failed'] as const) {
    const {c} = supervised({writeTransfer:true, maxReworks:1});
    c.send(true, [], '修复现有文件\nnode --test');
    const original = c.dispatch();
    c.change(c.claim(8),1,'node --test','draft',{status:'failed',writerStopped:true});
    c.finish(c.claim(2),'退回返工\n返工：工部\n补上失败测试');
    const backup = c.claim(6);
    assert.deepEqual(checkedTransfer(backup),['file']);
    // The restricted AGY runner can return edits but cannot run shell commands.
    c.change(backup,0,'node --test','repair',{publicationTests:[]});
    // A completed transfer remains eligible for proof if the backup goes offline before review.
    if (outcome === 'passed') Object.assign(c.agents[6], { online:false,runtime:'',managedControl:false,publicationWrite:false });
    c.finish(c.claim(2),'退回返工\n补证：工部\n缺少测试记录');
    assert.equal(c.take(0),null,'no summary before verification');
    assert.equal(c.take(6),null,'never reassign the proof to a command-restricted writer');
    const proof = c.claim(8);
    assert.equal(proof.task.roomManaged?.recovery, 'verify');
    assert.equal(proof.task.roomManaged?.attempt, 2);
    assert.equal(proof.task.roomMessageId, original.task.roomMessageId);
    assert.equal(proof.task.roomManaged?.priorWorkId,backup.task.id);
    assert.equal(proof.managedControl?.preserveWork,false);
    assert.equal(proof.task.handover,undefined);
    assert.match(proof.patches![0].content,/\+repair/);
    c.change(proof,outcome === 'failed' ? 1 : 0,'node --test',outcome === 'changed' ? 'altered' : 'repair',
      outcome === 'missing' ? { publicationTests: [] } : {});
    const review = c.claim(2);
    assert.deepEqual(review.task.roomSummaryTaskIds,[proof.task.id]);
    c.finish(review,'验收通过\n已复查本轮交付');
    assert.equal(c.take(8),null,'a proof cannot create free rework');
    assert.equal(c.take(6),null);
    const summary = c.claim(0);
    assert.equal(summary.task.roomManaged?.verdict,outcome === 'passed' ? 'passed' : 'blocked');
    assert.equal(summary.task.roomManaged?.attempt,2);
    assert.equal(summary.previousResults.filter(s=>s.includes('/trees/'+proof.task.id)).length,1);
    assert.equal(summary.previousResults.filter(s=>s.includes('/trees/'+backup.task.id)).length,0);
  }
});

test('an explicit implementation defect in an AGY handoff uses the normal rework budget', () => {
  for (const maxReworks of [1, 2]) {
    const {c} = supervised({writeTransfer:true, maxReworks});
    c.send(true, [], '修复现有文件\nnode --test');
    c.dispatch();
    c.change(c.claim(8),1,'node --test','draft',{status:'failed',writerStopped:true});
    c.finish(c.claim(2),'退回返工\n返工：工部\n补上失败测试');
    const backup = c.claim(6);
    c.change(backup,0,'node --test','repair',{publicationTests:[]});
    c.finish(c.claim(2),'退回返工\n返工：工部\n修复硬编码返回值');
    if (maxReworks === 1) {
      assert.equal(c.take(8),null);
      assert.equal(c.claim(0).task.roomManaged?.verdict,'blocked');
    } else {
      const work = c.claim(8);
      assert.equal(work.task.roomManaged?.attempt,3);
      assert.equal(work.task.roomManaged?.recovery,'repair');
      assert.match(work.task.instructions,/修复硬编码返回值/);
      assert.equal(work.task.roomManaged?.priorWorkId,backup.task.id);
    }
  }
});

test('missing stop, different baseline, revoked grant, or premature acceptance cannot authorize a backup write', () => {
  for (const fault of ['uncertain','different','revoked','premature','unavailable','declined']) {
    const {c, save} = supervised({writeTransfer:true});
    c.send(true, [], '修改已有文件');
    c.dispatch();
    const writer = c.claim(8);
    if (fault === 'uncertain') {
      c.board.recordWorktree('pc-8', c.identity('pc-8'), {...c.receipt(writer),path:'/trees/keep',base:'e'.repeat(40),branch:'keep'});
      c.finish(writer,'connection interrupted',{status:'failed'});
    } else c.change(writer,1,'node --test','draft',{status:'failed',writerStopped:true});
    if (fault === 'different') Object.assign(c.agents[6],{publicationBaseline:'a'.repeat(40)});
    if (fault === 'unavailable') c.agents[6].online=false;
    if (fault === 'declined') save(managedDefaults);
    c.finish(c.claim(2),fault === 'premature' ? '验收通过\n无需返工' : '退回返工\n返工：工部\n仅修复失败部分');
    if (fault === 'revoked') save(managedDefaults);
    assert.equal(c.take(6),null, fault);
    assert.equal(c.take(8),null, fault);
    if (fault === 'revoked') {
      save({...managedDefaults,writeTransfer:true});
      assert.equal(c.take(6),null,'restoring permission must not replay cancelled transfers');
      c.finish(c.claim(2), '退回返工\n授权发生变化');
    }
    assert.equal(c.claim(0).task.roomManaged?.verdict, 'blocked', fault);
  }
});

test('no rework budget stops even a valid return, with no duplicate writer', () => {
  const {c} = supervised({maxReworks:0});
  c.send();
  c.dispatch();
  c.change(c.claim(8),1);
  c.finish(c.claim(2),'退回返工\n返工：工部\n仍有测试失败');
  assert.equal(c.take(8),null);
  assert.equal(c.claim(0).task.roomManaged?.verdict,'blocked');
});

test('an authorized backup can revise a failed-over draft and dispatch in the same post', () => {
  const { c } = supervised();
  c.agents[1].online = false;
  const post = c.send().roomMessages![0];
  const draft = c.claim(6);
  assert.equal(draft.task.handover?.from, 'pc-1');
  c.finish(draft, '初稿');
  const review = c.claim(2);
  c.finish(review, '退回修订\n加上验收条件');
  assert.equal(c.take(0), null, 'the lead must wait for the revision');
  const revision = c.claim(6);
  assert.equal(revision.task.roomCourtRevision, true);
  assert.equal(revision.task.handover?.from, 'pc-1');
  assert.ok(revision.previousResults.some(content => content.includes('加上验收条件')));
  c.finish(revision, '修订稿');
  c.finish(c.claim(2), '准行\n已核对');
  c.finish(c.claim(0), '@兵部 核对范围');
  c.finish(c.claim(6), '已核对');
  c.finish(c.claim(2), '验收通过\n已核对回执');
  const summary = c.claim(0);
  assert.equal(summary.task.roomManaged?.verdict, 'passed');
  c.finish(summary, '核对完成');
  assert.ok(c.tasks().every(t => t.roomMessageId === post.id && t.status === 'completed'));
});

test('a slow primary keeps its unclaimed read for 90s, then an authorized free backup may take it once', () => {
  const { c } = supervised();
  const draft = c.send().tasks[0];
  c.board.checkManagedActivity(draft.createdAt + 89_000);
  assert.equal(c.take(6), null);
  c.board.checkManagedActivity(draft.createdAt + 91_000);
  assert.equal(c.take(4), null);
  const backup = c.claim(6);
  assert.equal(backup.task.id, draft.id);
  assert.match(backup.task.handover!.reason, /等待|认领/);
  assert.equal(c.take(1), null);
  assert.equal(c.take(8), null);
  c.board.checkManagedActivity(draft.createdAt + 195_000);
  assert.equal(c.take(8), null, 'heartbeat warning cannot reassign a live claim');
  c.finish(backup, '拟案');
  const ready = c.tasks().find(t => t.roomCourtStage === 'review')!;
  assert.equal(ready.roomManaged?.queueIssue, undefined);
  c.finish(c.claim(2), '准行\n通过');
  c.finish(c.claim(0), '@工部 【改动】实施');
  c.board.checkManagedActivity(draft.createdAt + 365_000);
  assert.equal(c.take(6), null, 'no takeover of a queued write');
  assert.equal(c.claim(8).task.workspaceEdits, true);
});

test('a completed dependency starts a fresh read wait window, even after a long execution', t => {
  t.mock.timers.enable({ apis: ['Date'], now: Date.now() });
  const { c } = supervised();
  c.send();
  const draft = c.claim(1);
  t.mock.timers.tick(180_000);
  c.finish(draft, '耗时的拟案');
  c.board.checkManagedActivity();
  const ready = c.tasks().find(t => t.roomCourtStage === 'review')!;
  assert.equal(ready.roomManaged?.queueIssue, undefined);
  assert.equal(c.take(6), null);
  t.mock.timers.tick(91_000);
  c.board.checkManagedActivity();
  const backup = c.claim(6);
  assert.equal(backup.task.id, ready.id);
  assert.equal(c.take(2), null);
});

test('managed read interruptions retry with a new claim before dependent work, at most once', () => {
  for (const result of ['collab_agy_publication_network_error', 'collab_room_no_final_reply', 'collab_managed_read_stalled']) {
    const { c } = supervised();
    c.send();
    const first = c.claim(1);
    c.finish(first, result, { status: 'failed' });
    assert.equal(c.take(2), null, result);
    const retry = c.claim(6);
    assert.equal(retry.task.id, first.task.id);
    assert.notEqual(retry.claimId, first.claimId);
    assert.throws(() => c.finish(first, '过期回执'), /claim_mismatch/);
    c.finish(retry, result, { status: 'failed' });
    assert.equal(c.take(6), null);
    assert.equal(c.take(1), null);
    assert.equal(c.take(8), null);
    assert.equal(c.claim(2).task.roomCourtStage, 'review');
  }
});

test('an unreadable acceptance is corrected once without repeating work or converting explicit denials', () => {
  for (const response of ['结果符合。', '验收通过', '需要协助\n缺少设备授权']) {
    const c = setup();
    c.configure(true);
    c.send();
    c.dispatch('@兵部 只读核对');
    c.finish(c.claim(6), '已核对');
    const check = c.claim(2);
    c.finish(check, response);
    if (!response.startsWith('需要协助')) {
      assert.equal(c.take(0), null);
      assert.equal(c.take(6), null);
      const retry = c.claim(2);
      assert.equal(retry.task.id, check.task.id);
      assert.notEqual(retry.claimId, check.claimId);
      assert.ok(retry.previousResults.some(content => content.includes('已核对')));
      c.finish(retry, response === '验收通过' ? response : '验收通过\n回执符合');
    }
    assert.equal(c.take(2), null);
    assert.equal(c.claim(0).task.roomManaged?.verdict, response === '结果符合。' ? 'passed' : 'blocked');
    assert.equal(c.tasks().filter(row => row.roomManaged?.phase === 'work').length, 1);
  }
});

test('system receipts close a verified job after a second missing summary, even across restart', t => {
  const root = mkdtempSync(join(tmpdir(), 'aia-summary-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const artifact = randomUUID();
  const c = setup(join(root, 'board.json'), { [artifact]: { name: 'app-debug.apk', proofKind: 'apk' } });
  c.configure(true, '/source');
  const post = c.send(true, [], '【改动】修复缺陷，交付 Debug APK').roomMessages![0];
  c.dispatch('@工部 【改动】修复并测试\n@兵部 检查兼容性');
  c.change(c.claim(8), 1);
  c.finish(c.claim(6), '通过兼容检查');
  c.finish(c.claim(2), '退回返工\n返工：工部\n修复测试');
  c.change(c.claim(8), 0, 'node --test', 'fixed', { artifactIds: [artifact] });
  c.finish(c.claim(2), '验收通过\n补丁和测试记录可信');
  const first = c.claim(0);
  c.finish(first, 'collab_agy_publication_network_error', { status: 'failed' });
  c.restart();
  const retry = c.claim(0);
  assert.equal(retry.task.id, first.task.id);
  c.finish(retry, 'collab_room_no_final_reply', { status: 'failed' });
  c.restart();
  c.finish(retry, 'collab_room_no_final_reply', { status: 'failed' });
  assert.throws(() => c.finish(retry, 'unexpected'), /not_running/);
  const summary = c.tasks().at(-1)!;
  assert.equal(summary.status, 'completed');
  assert.equal(summary.roomManaged?.systemSummaryCause, 'collab_room_no_final_reply');
  assert.equal(summary.roomMessageId, post.id);
  assert.match(summary.result, /^系统汇总.*尚书省/);
  assert.match(summary.result, /通过兼容检查/);
  assert.match(summary.result, /app-debug\.apk/);
  assert.match(summary.result, /node --test/);
  assert.equal(c.take(8), null);
  assert.equal(c.take(0), null);
  assert.equal(c.tasks().filter(t => t.roomManaged?.phase === 'summary').length, 1);
});

test('system receipts never turn a rejection, cancellation, unsettled stop or permission change into completion', () => {
  for (const fault of ['blocked', 'cancelled', 'uncertain', 'permission']) {
    const c = setup();
    c.configure(true, '/source');
    c.send();
    c.dispatch('@兵部 核实');
    c.finish(c.claim(6), '已核实');
    c.finish(c.claim(2), fault === 'blocked' ? '需要协助\n无授权' : '验收通过\n已核实');
    c.finish(c.claim(0), 'collab_room_no_final_reply', { status: 'failed' });
    const retry = c.claim(0);
    if (fault === 'permission') c.configure(false);
    c.finish(retry, fault === 'cancelled' ? 'cancelled' :
      fault === 'uncertain' ? 'collab_managed_stop_unconfirmed' : 'collab_room_no_final_reply', { status: 'failed' });
    assert.equal(c.tasks().at(-1)?.status, 'failed', fault);
    assert.equal(c.tasks().at(-1)?.roomManaged?.systemSummaryCause, undefined);
    assert.equal(c.take(0), null);
  }
});

test('unconfirmed stops and explicit user interruptions cannot silently re-run the same ministry', () => {
  for (const error of ['collab_managed_stop_unconfirmed', 'cancelled', 'interrupted', 'collaboration_human_input_required']) {
    const { c } = supervised();
    c.send();
    c.dispatch('@兵部 核实');
    c.finish(c.claim(6), error, { status: 'failed' });
    assert.equal(c.take(8), null);
    c.finish(c.claim(2), '退回返工\n再次核实');
    assert.equal(c.take(6), null, error);
    const summary = c.claim(0);
    assert.equal(summary.task.roomManaged?.verdict, 'blocked');
    assert.equal(summary.task.roomManaged?.recovery, 'manual');
  }
});
