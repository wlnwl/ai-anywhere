import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';

function room(workers: string[], path: string | null = null) {
  const lead = 'api:lead';
  const agents = [...new Set([lead, ...workers])].map(id => ({ id, name: id.replace(/^api:/, ''), aliases: [], publicationRead: true }));
  const identity = (id: string) => 'key:' + id;
  const directory = { agents: () => agents, identityForRoute: identity };
  const board = new CollaborationBoard(path, () => [], directory);
  const project = board.edit('collab.createProject', { name: 'Demo', roomTemplate: 'coordinator',
    coordinatorRouteId: lead, workerRouteIds: workers,
    workspacesByRoute: Object.fromEntries(workers.filter(id => !id.startsWith('api:')).map(id => [id, '/repo'])) }, identity, agents).project;
  const projectId = project.id;
  const send = (text: string, targets: string[] = []) => board.sendRoomMessage({ projectId, text, messageId: randomUUID(),
    targetDeviceIds: targets }, { id: 'publisher', name: 'Pat' }, agents, identity).project;
  const claim = (id: string) => {
    const assignment = board.claim(id, identity(id)).assignment;
    assert.ok(assignment);
    return assignment;
  };
  const finish = (id: string, assignment: ReturnType<typeof claim>, result: string, status = 'completed') =>
    board.finish(id, identity(id), { projectId, taskId: assignment.task.id, claimId: assignment.claimId, result, status });
  return { board, directory, project, projectId, send, claim, finish, identity };
}

test('ordinary team request dispatches scoped bot assignments and collects successful and failed workers into one terminal reply', () => {
  const lead = 'api:lead', a = 'api:a', b = 'api:b';
  const { board, project, send, claim, finish, identity } = room([a, b]);
  const [coordinator, first, second] = project.bots!;
  const thread = send('Compare the release notes');
  assert.deepEqual(thread.roomMessages![0].targetDeviceIds, [coordinator.id]);
  const planning = claim(lead);
  const roster = planning.previousResults.at(-1)!;
  assert.match(roster, new RegExp(first.name));
  assert.doesNotMatch(roster, /@\[lead\]|@\[a\]/);
  const plan = `@[${first.id}] Check dates\n@[${second.id}] Check sources\n@[${first.id}] Check dates`;
  finish(lead, planning, plan);
  const tasks = () => board.list().projects[0].tasks;
  assert.equal(tasks().length, 4);
  assert.deepEqual(tasks().slice(1, 3).map(t => t.roomBotId), [first.id, second.id]);
  assert.ok(tasks().every(t => t.workspaceEdits === false && t.worktreeMode === 'off' && t.roomMessageId === thread.roomMessages![0].id));
  const firstTask = claim(a);
  const secondTask = claim(b);
  assert.equal(board.claim(lead, identity(lead)).assignment, null);
  const ok = `Source A is dated Friday.\n@[${coordinator.id}] Premature return`;
  finish(a, firstTask, ok);
  assert.equal(board.claim(lead, identity(lead)).assignment, null);
  finish(b, secondTask, 'Source B timed out', 'failed');
  finish(b, secondTask, 'Source B timed out', 'failed');
  assert.equal(tasks().length, 4);
  const summary = claim(lead);
  assert.equal(summary.task.roomBotId, coordinator.id);
  assert.throws(() => board.edit('collab.retryTask', { projectId: project.id, taskId: secondTask.task.id }, identity), /collab_room_batch_closed/);
  assert.match(summary.task.instructions, /Compare the release notes/);
  assert.deepEqual(summary.previousResults.map(line => JSON.parse(line)), [
    { worker: first.name, status: 'completed', result: ok, assignment: 'Check dates' },
    { worker: second.name, status: 'failed', result: 'Source B timed out', assignment: 'Check sources' },
  ]);
  finish(lead, summary, `Friday was verified. Source B is unavailable.\n@[${first.id}] More`);
  finish(lead, planning, plan);
  assert.equal(tasks().length, 4);
  assert.equal(board.claim(a, identity(a)).assignment, null);
});

test('one route runs distinct bots sequentially and a dropped worker returns a failed receipt across restart', t => {
  const dir = mkdtempSync(join(tmpdir(), 'coordinator-room-'));
  t.after(() => rmSync(dir, { force: true, recursive: true }));
  const path = join(dir, 'board.json'), lead = 'api:lead';
  const { board, project, send, claim, finish, identity, directory } = room([lead], path);
  const [coordinator, worker] = project.bots!;
  send('Check a claim');
  finish(lead, claim(lead), `@[${worker.id}] Trace the source`);
  const attempt = claim(lead);
  assert.equal(attempt.task.roomBotId, worker.id);
  assert.ok(board.disconnected(attempt.claimId));
  const resumed = new CollaborationBoard(path, () => [], directory);
  const summary = resumed.claim(lead, identity(lead)).assignment!;
  assert.equal(summary.task.roomBotId, coordinator.id);
  assert.match(summary.previousResults[0], /failed.*disconnected/);
  assert.equal(resumed.list().projects[0].tasks.length, 3);
});

test('explicitly addressing the lead keeps ordinary room routing and does not start a batch summary', () => {
  const { board, project, send, claim, finish, identity } = room(['api:worker']);
  const [coordinator, worker] = project.bots!;
  send(`@[${coordinator.id}] Quick question`);
  const explicit = claim('api:lead');
  assert.equal(explicit.task.roomWorkerBotIds, undefined);
  finish('api:lead', explicit, `@[${worker.id}] Thoughts?`);
  finish('api:worker', claim('api:worker'), 'One standalone reply');
  assert.equal(board.list().projects[0].tasks.length, 2);
  assert.equal(board.claim('api:lead', identity('api:lead')).assignment, null);
});

test('a promoted bot and a raw agent coordinate independently across setting changes and reset to the template lead', () => {
  const raw = 'local-codex', api = 'api:lead';
  const { board, project, projectId, send, claim, finish, identity, directory } = room([raw]);
  const [original, promoted] = project.bots!;
  const select = (coordinatorId: string | null) => board.edit('collab.configureCoordinator',
    { projectId, coordinatorId }, identity, directory.agents()).project;
  assert.deepEqual(select(promoted.id).roomResponderIds, [promoted.id]);
  const oldMessage = send('Compare the drafts').roomMessages!.at(-1)!;
  const firstLead = claim(raw);
  assert.equal(firstLead.task.roomBotId, promoted.id);
  assert.deepEqual(firstLead.task.roomWorkerBotIds, [original.id]);
  assert.match(firstLead.task.instructions, /项目聊天室的总指挥/);

  assert.deepEqual(select(raw).roomResponderIds, [raw]);
  const newMessage = send('Check the final draft').roomMessages!.at(-1)!;
  assert.deepEqual(newMessage.targetDeviceIds, [raw]);
  finish(raw, firstLead, `@[${original.id}] Compare the two drafts`);
  const firstWork = claim(api);
  assert.equal(firstWork.task.roomBotId, original.id);
  assert.doesNotMatch(firstWork.task.instructions, /你是项目聊天室的总指挥/);
  finish(api, firstWork, 'The second draft has one extra item.');

  const secondLead = claim(raw);
  assert.equal(secondLead.task.roomBotId, undefined);
  assert.deepEqual(secondLead.task.roomWorkerBotIds, [promoted.id]);
  assert.ok(secondLead.previousResults.some(line => line.includes('你是项目聊天室的总指挥')));
  finish(raw, secondLead, `@[${promoted.id}] Find any remaining errors`);
  assert.deepEqual(select(null).roomResponderIds, [original.id]);
  const firstSummary = claim(raw);
  assert.equal(firstSummary.task.roomMessageId, oldMessage.id);
  assert.equal(firstSummary.task.roomBotId, promoted.id);
  finish(raw, firstSummary, 'The drafts differ by one item.');
  const secondWork = claim(raw);
  assert.equal(secondWork.task.roomBotId, promoted.id);
  finish(raw, secondWork, 'Found one error.');
  const secondSummary = claim(raw);
  assert.equal(secondSummary.task.roomMessageId, newMessage.id);
  assert.equal(secondSummary.task.roomBotId, undefined);
  assert.equal(secondSummary.task.targetDeviceId, raw);
  assert.match(secondSummary.previousResults[0], /Found one error/);
  finish(raw, secondSummary, 'Please fix the final draft.');
  assert.deepEqual(send('Next task').roomMessages!.at(-1)!.targetDeviceIds, [original.id]);
});

test('independently configured room responders stay independent of the project planner', () => {
  const { board, project, projectId, identity, directory } = room(['api:worker']);
  const [original, worker] = project.bots!;
  const edit = (action: string, change: Record<string, unknown>) =>
    board.edit(action, { projectId, ...change }, identity, directory.agents()).project;
  edit('collab.configureCoordinator', { coordinatorId: worker.id });
  const detached = edit('collab.configureRoomResponders', { roomResponderIds: [original.id] });
  assert.equal(detached.coordinatorRoom, undefined);
  assert.deepEqual(edit('collab.configureCoordinator', { coordinatorId: 'api:worker' }).roomResponderIds, [original.id]);
  assert.deepEqual(edit('collab.configureCoordinator', { coordinatorId: null }).roomResponderIds, [original.id]);
});

test('a full room preserves the coordinator answer and reports a batch that could not be dispatched', () => {
  const { board, project, send, claim, finish } = room(['api:a', 'api:b']);
  let posted = 0;
  for (; posted < 50; posted++) {
    try { send('x'.repeat(1000)); }
    catch (error) { assert.match(String(error), /collab_room_busy/); break; }
  }
  assert.ok(posted > 10 && posted < 50);
  const [, first, second] = project.bots!;
  const result = 'x'.repeat(30000) + `\n@[${first.id}] Verify dates\n@[${second.id}] Verify sources`;
  const dispatch = claim('api:lead');
  finish('api:lead', dispatch, result);
  finish('api:lead', dispatch, result);
  const tasks = board.list().projects[0].tasks;
  assert.equal(tasks.length, posted);
  assert.equal(tasks[0].result, result);
  assert.equal(tasks[0].roomDispatchIssue, 'collab_room_busy');
});

test('the coordinator reports malformed and unassigned requests atomically and ignores ordinary prose and examples', () => {
  const { board, project, send, claim, finish } = room(['api:worker']);
  const [, worker] = project.bots!;
  for (const [result, issue] of [
    ['prefix\n@[removed] Find a source', 'collab_room_invalid_assignment'],
    [`@[${worker.id}] Validate dates\n@[missing] Read a report`, 'collab_room_invalid_assignment'],
    [`@[${worker.id}] Validate dates\n@[api:worker] Use the raw route`, 'collab_room_worker_unavailable'],
    [`@[${worker.id}] Validate dates\n@[${worker.id}] ` + 'z'.repeat(4001), 'collab_room_invalid_assignment'],
    [`@[${worker.id}]`, 'collab_room_invalid_assignment'],
    ['Email contact@example.test or see the examples below.\n\n> @unknown sample\n\n`@bad unknown`\n\n```\n@old sample\n```', undefined],
  ] as const) {
    const thread = send('Please take a look').roomMessages!.at(-1)!;
    finish('api:lead', claim('api:lead'), result);
    const tasks = board.list().projects[0].tasks.filter(task => task.roomMessageId === thread.id);
    assert.equal(tasks.length, 1);
    assert.equal(tasks[0].roomDispatchIssue, issue);
  }
});
