import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { researchRecipients } from '../mobile-android/engine/research-recipients.js';

function court(prefix = 'api:') {
  const routes = Array.from({ length: 9 }, (_, index) => prefix + 'court-' + index);
  const agents = routes.map(id => ({ id, name: id, aliases: [], online: true, botModels: [{ id: id + '-model', efforts: ['high'] }] }));
  const identity = (id: string) => 'key:' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => agents, identityForRoute: identity });
  const { project } = board.edit('collab.createProject', { name: '庭议', roomTemplate: 'three-provinces',
    coordinatorRouteId: routes[0], workerRouteIds: routes.slice(1),
    ...(!prefix && { workspacesByRoute: Object.fromEntries(routes.map(route => [route, '/repo'])) }) }, identity, agents);
  const bots = project.bots!;
  const send = (to: string[] = [], text = '梳理项目需求', authorId = 'owner') => board.sendRoomMessage({ projectId: project.id, messageId: randomUUID(),
    text, targetDeviceIds: to }, { id: authorId, name: authorId }, agents, identity).project;
  const claim = (index: number) => board.claim(routes[index], identity(routes[index]), true, { botModels: agents[index].botModels }).assignment;
  const finish = (index: number, output: string, status = 'completed') => {
    const a = claim(index);
    assert.ok(a);
    board.finish(routes[index], identity(routes[index]), { projectId: project.id, taskId: a.task.id, claimId: a.claimId, result: output, status });
    return a;
  };
  return { board, project, identity, bots, send, claim, finish, agents, tasks: () => board.list().projects[0].tasks };
}

test('the court reviews the actual draft before dispatching six ministries and gathering their receipts', () => {
  const { bots, send, claim, finish, tasks } = court();
  const messageId = send().roomMessages![0].id;
  assert.equal(claim(0), null);
  assert.equal(claim(2), null);
  finish(1, '拟案 A17\n@[' + bots[3].id + '] 提前派发');
  assert.equal(claim(3), null);
  const review = finish(2, '准行\n逐项验收。');
  assert.ok(review.previousResults.some(text => text.includes('拟案 A17')));
  const dispatch = finish(0, bots.slice(3).map(bot => '@[' + bot.id + '] 交付' + bot.name + '清单').join('\n'));
  assert.ok(dispatch.previousResults.some(text => text.includes('逐项验收')));
  assert.equal(tasks().length, 10);
  for (let i = 3; i < 9; i++) {
    assert.equal(claim(0), null);
    finish(i, bots[i].name + '回执');
  }
  const summary = finish(0, '六部回执已齐');
  assert.equal(summary.task.roomAgentName, bots[0].name);
  assert.equal(summary.previousResults.length, 6);
  assert.ok(tasks().every(task => task.roomMessageId === messageId && task.workspaceEdits === false));
});

test('the court revises in the original discussion, preserves the lead job, and still dispatches all six ministries', () => {
  const { board, project, identity, bots, send, claim, finish, agents, tasks } = court();
  send([bots[0].id], '确认继续支持 Android 13');
  send([bots[0].id], '建议改为 Android 15', 'another-member');
  finish(0, '已收悉');
  finish(0, '已收悉');
  const root = send();
  const rootId = root.roomMessages!.at(-1)!.id;
  const leadId = root.tasks.at(-1)!.id;
  const roomTasks = () => tasks().filter(t => t.roomMessageId === rootId);
  finish(1, '拟案：检查版本');
  const feedback = '退回修订\n按已有约定补上离线回归的验收步骤。';
  const initialReview = finish(2, feedback);
  assert.ok(initialReview.task.instructions.includes('退回修订'));
  board.finish(agents[2].id, identity(agents[2].id), {
    projectId: project.id, taskId: initialReview.task.id, claimId: initialReview.claimId, result: feedback, status: 'completed',
  });
  assert.deepEqual(roomTasks().map(t => [t.roomCourtStage, t.roomCourtRevision ?? false]),
    [['draft', false], ['review', false], ['draft', true], ['review', true], ['dispatch', false]]);
  assert.equal(claim(0), null);
  const revision = finish(1, '修订：加入离线回归。');
  assert.ok(revision.previousResults.some(text => text.includes('退回修订')));
  const earlier = revision.previousResults.find(text => text.includes('earlierAuthorMessages'))!;
  assert.match(earlier, /Android 13/);
  assert.doesNotMatch(earlier, /Android 15/);
  assert.equal(claim(0), null);
  const secondReview = finish(2, '准行\n通过修订稿。');
  assert.ok(secondReview.previousResults.some(text => text.includes('加入离线回归')));
  const dispatch = finish(0, bots.slice(3).map(bot => '@[' + bot.id + '] 完成约定的检查').join('\n'));
  assert.equal(dispatch.task.id, leadId);
  assert.equal(roomTasks().length, 12);
  for (let i = 3; i < 9; i++) finish(i, '检查完成');
  assert.equal(finish(0, '六部结果汇总').task.roomReturnForTaskId, leadId);
  assert.ok(roomTasks().every(t => t.workspaceEdits === false));
});

test('the second review cannot restart the loop or dispatch without approval', () => {
  const { bots, send, claim, finish, tasks } = court();
  send();
  finish(1, '拟案 A');
  finish(2, '退回修订\n补充测试标准。');
  finish(1, '拟案 B');
  finish(2, '退回修订\n需要更多依据。');
  const report = finish(0, '@[' + bots[3].id + '] 派工');
  assert.ok(report.previousResults.some(text => text.includes('未获准派工')));
  assert.equal(claim(3), null);
  assert.equal(tasks().length, 5);
});

test('an owner continuation can finish under the original post with a new round and scoped diagnostics', () => {
  const { board, project, identity, bots, send, claim, finish, agents, tasks } = court('');
  const message = send().roomMessages![0];
  finish(1, '原拟案');
  finish(2, '退回\n现有依据不足。');
  const earlierDispatch = finish(0, '等待补充现有工具链。').task;
  const payload = { projectId: project.id, messageId: message.id, expectedDispatchId: earlierDispatch.id,
    note: '先核查现有 SDK，只读。', androidDiagnostics: true };
  assert.throws(() => board.continueCourt({ ...payload, expectedDispatchId: randomUUID() }, agents, identity),
    /collab_room_continue_conflict/);
  const opened = board.continueCourt(payload, agents, identity).project;
  assert.deepEqual(opened.roomMessages!.map(row => [row.id, row.text]), [[message.id, message.text]]);
  assert.deepEqual(opened.tasks.map(t => t.roomCourtRun), [undefined, undefined, undefined, 2, 2, 2]);
  assert.equal(board.continueCourt(payload, agents, identity).project.tasks.length, 6, 'duplicate resume returns the same round');
  const current = opened.tasks.at(-1)!;
  assert.throws(() => board.continueCourt({ ...payload, expectedDispatchId: current.id }, agents, identity),
    /collab_room_continue_unavailable/);
  assert.equal(claim(0), null);
  const draft = finish(1, '新拟案：盘点工具链');
  assert.equal(draft.roomAndroidDiagnostics, true);
  assert.match(draft.task.instructions, /先核查现有 SDK/);
  assert.ok(draft.previousResults.some(row => row.includes('原拟案')));
  assert.ok(draft.previousResults.some(row => row.includes('等待补充现有工具链')));
  finish(2, '退回修订\n补充设备状态。');
  assert.equal(finish(1, '修订：同时核查设备').roomAndroidDiagnostics, true);
  finish(2, '准行\n可以开展只读核查。');
  finish(0, bots.slice(3).map(bot => '@[' + bot.id + '] 检查权限内资料').join('\n'));
  assert.equal(tasks().filter(t => t.roomCourtRun === 2).length, 12, 'a prior round consumes no ministry seats');
  assert.ok(tasks().every(t => t.roomMessageId === message.id && t.workspaceEdits === false));
  assert.throws(() => board.continueCourt({ ...payload, expectedDispatchId: current.id }, agents, identity),
    /collab_room_continue_unavailable/);
  for (let i = 3; i < 9; i++) {
    assert.equal(claim(0), null);
    assert.equal(finish(i, '结果已回报').roomAndroidDiagnostics, true);
  }
  const summary = finish(0, '回报已收齐，汇总在原帖。');
  assert.equal(summary.task.roomReturnForTaskId, current.id);
  assert.equal(summary.previousResults.length, 6);
  assert.equal(board.continueCourt(payload, agents, identity).project.tasks.length, 15);
  const nextStage = { projectId: project.id, messageId: message.id, expectedDispatchId: current.id, note: '请工部复核原版构建结果。' };
  assert.throws(() => board.continueCourt({ ...nextStage, note: ' ' }, agents, identity),
    /collab_room_next_stage_required/);
  const continued = board.continueCourt(nextStage, agents, identity).project;
  assert.deepEqual(continued.roomMessages!.map(row => row.id), [message.id]);
  assert.deepEqual(continued.tasks.slice(-3).map(task => task.roomCourtRun), [3, 3, 3]);
  assert.equal(board.continueCourt(nextStage, agents, identity).project.tasks.length, 18);
  const nextDraft = finish(1, '拟案：核对构建交付。');
  assert.match(nextDraft.task.instructions, /复核原版构建结果/);
  assert.ok(nextDraft.previousResults.some(row => row.includes('回报已收齐，汇总在原帖。')));
  assert.equal(nextDraft.roomAndroidDiagnostics, undefined);
});

test('a node that went offline before review finishes cannot receive automatic revisions', () => {
  const { send, finish, agents, tasks } = court();
  send();
  finish(1, '拟案 A');
  agents[1].online = false;
  finish(2, '退回修订\n补充测试标准。');
  assert.equal(tasks().length, 3);
  assert.equal(tasks().at(-1)?.roomDispatchIssue, 'collab_room_revision_unavailable');
  const report = finish(0, '原执行节点暂不可用。');
  assert.ok(report.previousResults.some(text => text.includes('原执行节点当前不可用')));
});

test('rejection, unclear review or a missing draft prevents ministry dispatch even if the lead requests it', () => {
  for (const [draftStatus, verdict, draft] of [
    ['completed', '退回\n缺少样本', '拟案记录'],
    ['completed', '无法判断', '拟案记录'],
    ['failed', '准行\n拟案不可用', 'collab_room_tool_denied'],
    ['completed', '准行', 'Task finished without a final message.'],
  ]) {
    const { bots, send, claim, finish, tasks } = court();
    send();
    finish(1, draft, draftStatus);
    finish(2, verdict);
    const report = finish(0, '@[' + bots[8].id + '] 绕过复核尝试派发');
    assert.ok(report.previousResults.some(text => text.includes('本轮未获准派工')));
    assert.equal(claim(8), null);
    assert.equal(tasks().length, 3);
  }
});

test('an unavailable office blocks the suite atomically while direct consultation remains available', () => {
  const { send, agents, bots, tasks, claim } = court();
  agents[2].online = false;
  assert.throws(() => send(), /collab_court_offices_unavailable/);
  assert.equal(tasks().length, 0);
  send([bots[8].id]);
  assert.equal(claim(8)?.task.roomCourtStage, undefined);
  assert.equal(tasks().length, 1);
});

test('changing the court lead to another runtime preserves the in-flight summary and routes the next consultation to its new model', () => {
  const { board, project, identity, bots, agents, send, claim, finish } = court();
  const [lead] = bots;
  const original = agents[0], destination = agents[6];
  const save = (route: typeof original) => board.edit('collab.saveBot', {
    ...lead, projectId: project.id, expectedRouteId: original.id, routeId: route.id,
    model: route.botModels[0].id, reasoningEffort: 'high',
  }, identity, agents);
  save(original);
  const firstId = send().roomMessages![0].id;
  finish(1, '拟案 A');
  finish(2, '准行\n按方案执行。');
  const dispatch = claim(0)!;
  assert.equal(dispatch.task.roomBotId, lead.id);
  save(destination);
  board.finish(original.id, identity(original.id), { projectId: project.id, taskId: dispatch.task.id,
    claimId: dispatch.claimId, status: 'completed', result: '@[' + bots[3].id + '] 调配人员' });
  finish(3, '人员已安排');
  const summary = finish(0, '人员安排已汇总').task;
  assert.equal(summary.roomMessageId, firstId);
  assert.equal(summary.roomReturnForTaskId, dispatch.task.id);
  assert.equal(summary.botModel, original.botModels[0].id);
  send([lead.id]);
  assert.equal(claim(0), null);
  const next = claim(6)!.task;
  assert.equal(next.roomBotId, lead.id);
  assert.equal(next.botModel, destination.botModels[0].id);
});

test('an Android short mention consults one ministry on a shared host and is safe to retry', () => {
  const routes = ['codex', 'agy'].map(name => ({ id: 'api:' + name, name, aliases: [], online: true }));
  const identity = (id: string) => 'key:' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => routes, identityForRoute: identity });
  const { project } = board.edit('collab.createProject', {
    name: '并行值守', roomTemplate: 'three-provinces', coordinatorRouteId: routes[0].id,
    workerRouteIds: Array.from({ length: 8 }, (_, i) => routes[i % 2].id),
  }, identity, routes);
  const bots = project.bots!;
  const ministry = bots.find(bot => bot.name === '兵部（测试与故障排查）')!;
  const text = '@兵部 请核对测试结果';
  const preview = researchRecipients(text, [], routes, bots, project.roomResponderIds, text.length);
  assert.deepEqual(preview.targetIds, [ministry.id]);
  const payload = { projectId: project.id, messageId: randomUUID(), text, targetDeviceIds: preview.targetIds };
  const send = () => board.sendRoomMessage(payload, { id: 'member', name: 'Member' }, routes, identity).project;
  send();
  const room = send();
  assert.deepEqual(room.roomMessages!.map(msg => msg.id), [payload.messageId]);
  assert.deepEqual(room.tasks.map(task => [task.roomMessageId, task.roomBotId, task.targetDeviceId]),
    [[payload.messageId, ministry.id, ministry.routeId]]);
});
