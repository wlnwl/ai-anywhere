import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { COLLAB_ROOM_MAX_MESSAGES } from '../src/shared/collaboration.js';

const agents = [
  { id: 'codex', name: 'Codex on Work-PC', aliases: [], webSearch: true },
  { id: 'agy', name: 'AGY', aliases: [], webSearch: false },
];
const identity = (route: string) => route + '-approved';

test('signed-in peers acknowledge only received discussion messages from the same room', t => {
  const root = mkdtempSync(join(tmpdir(), 'team-receipt-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const path = join(root, 'board.json');
  const board = new CollaborationBoard(path, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Team receipts' }, identity).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: 'codex', enabled: true, workspace: '/repo' }, identity);
  const space = board.edit('collab.createWorkspace', { projectId, createId: 'workspace:' + randomUUID(),
    routeId: 'codex', name: 'Discussion' }, identity, agents).workspace!;
  const [room, workspace, targeted] = [randomUUID(), randomUUID(), randomUUID()];
  const author = { id: 'alice', name: 'Alice' };
  for (const payload of [{messageId: room}, {messageId: workspace, workspaceId: space.id},
      {messageId: targeted, targetDeviceIds: ['codex']}]) {
    board.sendRoomMessage({ projectId, text: 'Hello', ...payload }, author, agents, identity);
  }
  const ack = { projectId, messageIds: [room, workspace, targeted, randomUUID()] };
  assert.equal(board.acknowledgeRoomMessages(ack, 'alice'), false);
  assert.equal(board.acknowledgeRoomMessages(ack, 'bob'), true);
  assert.equal(board.acknowledgeRoomMessages(ack, 'bob'), false);
  const received = () => new CollaborationBoard(path, () => []).list().projects[0].roomMessages!.map(m => !!m.receivedAt);
  assert.deepEqual(received(), [true, false, false]);
  assert.equal(board.acknowledgeRoomMessages({ ...ack, workspaceId: space.id }, 'bob'), true);
  assert.deepEqual(received(), [true, true, false]);
});

test('a room send waits for every original recipient and retains genuine delivery across failures and restart', t => {
  const root = mkdtempSync(join(tmpdir(), 'room-delivery-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const path = join(root, 'board.json');
  const board = new CollaborationBoard(path, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Receipts' }, identity).project.id;
  const targets = [agents[0], { id: 'api:test', name: 'API', aliases: [], webSearch: false }];
  for (const agent of targets) board.edit('collab.configureMember', {
    projectId, deviceId: agent.id, enabled: true, workspace: '/repo',
  }, identity);
  const messageId = randomUUID();
  board.sendRoomMessage({ projectId, messageId, text: 'Confirm', targetDeviceIds: targets.map(a => a.id) },
    { id: 'alice', name: 'Alice' }, targets, identity);
  const [native, api] = targets.map(a => {
    const task = board.claim(a.id, identity(a.id)).assignment!;
    return { projectId, taskId: task.task.id, claimId: task.claimId };
  });
  const message = () => board.list().projects[0].roomMessages![0];
  assert.equal(message().receivedAt, undefined, 'relay claims are not endpoint receipts');
  board.roomMilestone('codex', identity('codex'), { ...native, kind: 'received' });
  assert.deepEqual(message().receivedTargetIds, ['codex']);
  assert.equal(message().receivedAt, undefined);
  board.finish('codex', identity('codex'), { ...native, status: 'failed', result: 'generation failed' });
  assert.equal(message().receivedAt, undefined);
  board.roomMilestone('api:test', identity('api:test'), { ...api, kind: 'received' });
  const receivedAt = message().receivedAt;
  assert.ok(receivedAt);
  board.finish('api:test', identity('api:test'), { ...api, status: 'failed', result: 'truncated reply' });
  assert.equal(new CollaborationBoard(path, () => []).list().projects[0].roomMessages![0].receivedAt, receivedAt);

  // Pre-receipt releases wrote a synthetic 'received' milestone for an API
  // task before contacting the provider. It cannot upgrade an old failed send.
  const legacy = JSON.parse(readFileSync(path, 'utf8'));
  delete legacy.projects[0].roomMessages[0].receivedAt;
  writeFileSync(path, JSON.stringify(legacy));
  const historical = new CollaborationBoard(path, () => []).list().projects[0].roomMessages![0];
  assert.equal(historical.receivedAt, undefined);
  assert.deepEqual(historical.receivedTargetIds, ['codex']);
});

test('room timing is limited to the current claim, survives reload and never accepts worker timestamps or output', t => {
  const dir = mkdtempSync(join(tmpdir(), 'aia-room-progress-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const board = new CollaborationBoard(path, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Team' }, identity).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: 'codex', enabled: true, workspace: '/repo' }, identity);
  board.sendRoomMessage({ projectId, messageId: randomUUID(), text: 'Run checks', targetDeviceIds: ['codex'] },
    { id: 'alice', name: 'Alice' }, agents, identity);
  const job = board.claim('codex', identity('codex')).assignment!;
  const scope = { projectId, taskId: job.task.id, claimId: job.claimId };
  const note = (kind: string) => board.roomMilestone('codex', identity('codex'), { ...scope, kind, at: 1, body: 'private' });
  assert.throws(() => board.roomMilestone('agy', identity('agy'), { ...scope, kind: 'started' }), /claim_mismatch/);
  assert.throws(() => note('private command'), /invalid_room_progress/);
  for (const kind of ['received', 'started', 'testing', 'reply']) {
    assert.equal(note(kind), true);
    assert.equal(note(kind), false);
  }
  board.finish('codex', identity('codex'), { ...scope, status: 'completed', result: 'OK' });
  assert.throws(() => note('tool'), /claim_mismatch/);
  const task = new CollaborationBoard(path, () => []).list().projects[0].tasks[0];
  assert.deepEqual(task.roomProgress!.events.map(event => event.kind), ['received', 'started', 'testing', 'reply']);
  for (const event of task.roomProgress!.events) {
    assert.ok(event.at >= task.roomProgress!.claimedAt && event.at <= task.updatedAt);
    assert.deepEqual(Object.keys(event).sort(), ['at', 'kind']);
  }
});

test('room invitations survive restart and bind one reply per agent to the original message', t => {
  const dir = mkdtempSync(join(tmpdir(), 'anywhere-room-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  let board = new CollaborationBoard(path, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Team' }, identity).project.id;
  for (const agent of agents) board.edit('collab.configureMember', { projectId, deviceId: agent.id, enabled: true, workspace: '/repo' }, identity);
  const author = { id: 'alice', name: 'Alice' };
  const sender = (payload: Record<string, unknown>) => board.sendRoomMessage({ projectId, messageId: randomUUID(), ...payload }, author, agents, identity);
  sender({ text: 'We ship on Tuesday.' });
  const request = { projectId, messageId: randomUUID(), text: 'Any blockers?', targetDeviceIds: ['codex', 'agy'] };
  const { project } = sender(request);
  assert.equal(project.roomMessages!.length, 2);
  assert.deepEqual(project.tasks.map(task => task.roomAgentName), agents.map(agent => agent.name));
  board = new CollaborationBoard(path, () => []);
  assert.equal(sender(request).project.tasks.length, 2);
  assert.throws(() => sender({ ...request, text: 'Other' }), /message_conflict/);
  assert.throws(() => board.sendRoomMessage(request, { id: 'other', name: 'Other' }, agents, identity), /message_conflict/);
  assert.throws(() => sender({ text: 'Hi', targetDeviceIds: ['elsewhere'] }), /unknown_target/);
  sender({ text: 'Future conversation' });
  const first = board.claim('codex', identity('codex')).assignment!;
  assert.equal(first.task.roomMessageId, request.messageId);
  assert.equal(first.task.workspaceEdits, false);
  assert.equal(first.task.worktreeMode, 'off');
  assert.match(first.previousResults.join(''), /ship on Tuesday/);
  assert.doesNotMatch(first.previousResults.join(''), /Future conversation/);
  board.finish('codex', identity('codex'), { projectId, taskId: first.task.id, claimId: first.claimId, result: 'Tests passed', status: 'completed' });
  sender({ text: 'What was the verdict?', targetDeviceIds: ['codex'] });
  assert.match(board.claim('codex', identity('codex')).assignment!.previousResults.join(''), /Tests passed/);
  const restored = new CollaborationBoard(path, () => []).list().projects[0];
  assert.equal(restored.tasks.find(task => task.id === first.task.id)?.result, 'Tests passed');
});

test('bounded room history preserves pending conversations and their invited agents', () => {
  const board = new CollaborationBoard(null, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Room' }, identity).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: 'agy', enabled: true, workspace: '/repo' }, identity);
  const post = (text: string, targetDeviceIds: string[] = []) => board.sendRoomMessage({ projectId, messageId: randomUUID(), text, targetDeviceIds },
    { id: 'bob', name: 'Bob' }, agents, identity).project;
  const first = post('Review this?', ['agy']).roomMessages![0];
  for (let i = 0; i < COLLAB_ROOM_MAX_MESSAGES; i++) post('Update ' + i);
  const saved = board.list().projects[0];
  assert.equal(saved.roomMessages!.length, COLLAB_ROOM_MAX_MESSAGES);
  assert.ok(saved.roomMessages!.some(message => message.id === first.id));
  assert.equal(saved.roomMessages!.at(-1)!.text, 'Update ' + (COLLAB_ROOM_MAX_MESSAGES - 1));
  const assign = (value: unknown) => board.edit('collab.addTask', { projectId, title: 'From discussion', targetDeviceId: 'agy',
    worktreeMode: 'auto', workspaceEdits: value }, identity).project.tasks.at(-1)!;
  assert.equal(assign(false).workspaceEdits, false);
  assert.equal(assign(true).workspaceEdits, true);
  assert.equal(assign('node').workspaceEdits, undefined);
  assert.throws(() => assign('false'), /invalid_permissions/);
});

test('a search request is validated for each actual target and only claimed by a capable worker', () => {
  const board = new CollaborationBoard(null, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Search' }, identity).project.id;
  const edit = (action: string, data: Record<string, unknown>) => board.edit('collab.' + action, { projectId, ...data }, identity, agents);
  for (const agent of agents) edit('configureMember', { deviceId: agent.id, workspace: '/repo', enabled: true });
  const send = (targetDeviceIds: string[], webSearch: unknown) => board.sendRoomMessage({ projectId, messageId: randomUUID(),
    text: 'Look up the release', webSearch, targetDeviceIds }, { id: 'alice', name: 'Alice' }, agents, identity);
  assert.throws(() => send([], true), /web_search_unavailable/);
  assert.throws(() => send(['codex', 'agy'], true), /web_search_unavailable/);
  assert.throws(() => send(['codex'], 'false'), /invalid_web_search/);
  assert.throws(() => edit('addTask', { title: 'Search', targetDeviceId: 'agy', webSearch: true }), /web_search_unavailable/);
  assert.throws(() => edit('addPlan', { title: 'Plan', workflowId: randomUUID(), webSearch: true,
    planText: 'First\nSecond', stepTargets: ['codex', 'agy'] }), /web_search_unavailable/);
  assert.throws(() => edit('addWorkflow', { title: 'Work', workflowId: randomUUID(), webSearch: true, expectedOutput: 'Proof',
    targetDeviceId: 'codex', parts: [{deviceId:'agy', scope:'verify'}, {deviceId:'codex', scope:'read'}] }), /web_search_unavailable/);
  assert.equal(board.list().projects[0].tasks.length, 0);
  assert.equal(send(['codex'], true).project.roomMessages?.[0].webSearch, true);
  assert.equal(board.claim('codex', identity('codex')).assignment, null);
  assert.equal(board.claim('codex', identity('codex'), true, { webSearch: true }).assignment?.task.webSearch, true);
  const plan = edit('addPlan', { title: 'Supported steps', workflowId: randomUUID(), webSearch: true, planText: 'Read\nReview' });
  assert.ok(plan.project.tasks.every(task => task.webSearch));
});

type Member = (typeof agents)[number];
function createRoom(members: Member[], path: string | null = null) {
  const identities = new Map(members.map(agent => [agent.id, identity(agent.id)]));
  const resolve = (id: string) => identities.get(id);
  const directory = { agents: () => members, identityForRoute: resolve };
  const board = new CollaborationBoard(path, () => [], directory);
  const projectId = board.edit('collab.createProject', { name: 'Team' }, resolve).project.id;
  for (const member of members) board.edit('collab.configureMember', { projectId, deviceId: member.id, enabled: true, workspace: '/repo' }, resolve);
  const send = (text: string, extra: Record<string, unknown> = {}) => board.sendRoomMessage({ projectId, messageId: randomUUID(), text, ...extra },
    { id: 'alice', name: 'Alice' }, members, resolve).project;
  const finish = (id: string, result: string, search = false) => {
    const assignment = board.claim(id, identity(id), true, { webSearch: search }).assignment!;
    assert.ok(assignment);
    const receipt = { projectId, taskId: assignment.task.id, claimId: assignment.claimId, result, status: 'completed' };
    board.finish(id, identity(id), receipt);
    return { assignment, receipt };
  };
  return { board, projectId, send, finish, identities, resolve, directory };
}

test('named workspaces persist, retry once and accept only authorized host routes and agents on that host', t => {
  const dir = mkdtempSync(join(tmpdir(), 'anywhere-workspace-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const members = [
    { ...agents[0], host: 'tokyo' }, { ...agents[1], host: 'tokyo' },
    { ...agents[0], id: 'remote', host: 'osaka' }, { ...agents[0], id: 'api:model', host: 'tokyo' },
  ];
  const { board, resolve, projectId, directory } = createRoom(members, path);
  const create = (payload: Record<string, unknown>) => board.edit('collab.createWorkspace', {
    projectId, createId: 'workspace:' + randomUUID(), name: 'First', ...payload,
  }, resolve, members);
  const bot = board.edit('collab.saveBot', { projectId, name: 'Planner', routeId: 'agy' }, resolve, members).project.bots![0];
  const selection = { createId: 'workspace:' + randomUUID(), routeId: 'codex', agentId: bot.id };
  const first = create(selection).workspace!;
  assert.deepEqual(create(selection).workspace, first);
  assert.throws(() => create({ ...selection, name: 'Changed' }), /workspace_create_conflict/);
  assert.throws(() => create({ name: 'fIrSt' }), /workspace_name_taken/);
  assert.throws(() => create({ name: 'Invalid host', routeId: 'api:model' }), /workspace_host_unavailable/);
  assert.throws(() => create({ name: 'Cross host', routeId: 'remote', agentId: bot.id }), /workspace_agent_unavailable/);
  assert.throws(() => create({ name: 'Cross type', routeId: 'codex', agentId: 'api:model' }), /workspace_agent_unavailable/);
  assert.throws(() => create({ name: 'Unassigned', agentId: 'codex' }), /workspace_host_unavailable/);
  const second = create({ name: 'Planning' }).workspace!;
  const other = board.edit('collab.createProject', { name: 'Other' }, resolve).project.id;
  assert.throws(() => create({ projectId: other, routeId: 'codex' }), /workspace_host_unavailable/);
  const restored = new CollaborationBoard(path, () => [], directory);
  assert.deepEqual(restored.list().projects.find(item => item.id === projectId)?.workspaces, [first, second]);
  assert.deepEqual(restored.edit('collab.createWorkspace', { projectId, name: first.name, ...selection }, resolve, members).workspace, first);
});

test('workspace chats keep separate history and receipts, prefer the chosen bot, and retain explicit invitations', () => {
  const { board, projectId, finish, send, resolve, identities } = createRoom(agents);
  const bot = board.edit('collab.saveBot', { projectId, name: 'Author', routeId: 'codex' }, resolve, agents).project.bots![0];
  const create = (name: string, agentId?: string) => board.edit('collab.createWorkspace', {
    projectId, createId: 'workspace:' + randomUUID(), name, routeId: 'codex', agentId,
  }, resolve, agents).workspace!;
  const first = create('First', bot.id), second = create('Second');
  send('project-only history');
  send('second-only history', { workspaceId: second.id });
  const request = { workspaceId: first.id, messageId: randomUUID() };
  assert.deepEqual(send('first-only history', request).roomMessages!.at(-1)!.targetDeviceIds, [bot.id]);
  const firstReply = finish('codex', 'private first reply').assignment;
  assert.equal(firstReply.task.roomBotId, bot.id);
  assert.doesNotMatch(firstReply.previousResults.join(' '), /project-only|second-only/);
  assert.throws(() => send('first-only history', { ...request, workspaceId: second.id }), /message_conflict/);
  assert.throws(() => send('invalid', { workspaceId: 'missing' }), /workspace_not_found/);
  assert.deepEqual(send('@AGY continue', { workspaceId: first.id }).roomMessages!.at(-1)!.targetDeviceIds, ['agy']);
  const peerHistory = finish('agy', 'done').assignment.previousResults.join(' ');
  assert.match(peerHistory, /first-only history/); assert.match(peerHistory, /private first reply/);
  assert.doesNotMatch(peerHistory, /project-only|second-only/);
  send('@AGY continue');
  const legacy = finish('agy', 'ok').assignment.previousResults.join(' ');
  assert.match(legacy, /project-only/); assert.doesNotMatch(legacy, /first-only|second-only|private first/);
  const user = { id: 'alice', name: 'Alice' };
  const publication = { projectId, workspaceId: second.id, messageId: randomUUID(), goal: 'Deliver feature', manual: true };
  const published = board.publication('collab.publishTask', publication, user).project;
  assert.equal(published.roomMessages!.at(-1)!.workspaceId, second.id);
  assert.equal(published.publications!.at(-1)!.workspaceId, second.id);
  assert.throws(() => board.publication('collab.publishTask', { ...publication, workspaceId: first.id }, user), /message_conflict/);
  assert.throws(() => board.publication('collab.publishTask', { ...publication, workspaceId: 'bad' }, user), /workspace_not_found/);
  identities.set('codex', 'new-identity');
  board.edit('collab.configureMember', { projectId, deviceId: 'codex', enabled: true, workspace: '/repo' }, resolve);
  assert.throws(() => send('No silent reassignment', { workspaceId: first.id }), /workspace_host_unavailable/);
});

test('removing a workspace bot or secondary member clears stale workspace agent bindings without breaking unmentioned chat', () => {
  const members = [{ ...agents[0], host: 'tokyo' }, { ...agents[1], host: 'tokyo' }];
  const { board, projectId, send, resolve } = createRoom(members);
  const codexBot = board.edit('collab.saveBot', { projectId, name: 'Reviewer', routeId: 'codex' }, resolve, members).project.bots![0];
  const agyBot = board.edit('collab.saveBot', { projectId, name: 'Analyst', routeId: 'agy' }, resolve, members).project.bots![1];
  const create = (name: string, agentId: string) => board.edit('collab.createWorkspace', {
    projectId, createId: 'workspace:' + randomUUID(), name, routeId: 'codex', agentId,
  }, resolve, members).workspace!;
  const botSpace = create('BotSpace', codexBot.id);
  const peerBotSpace = create('PeerBotSpace', agyBot.id);
  const peerRouteSpace = create('PeerRouteSpace', 'agy');

  board.edit('collab.removeBot', { projectId, id: codexBot.id }, resolve, members);
  const afterBotRemoval = board.list().projects[0].workspaces!.find(w => w.id === botSpace.id)!;
  assert.equal(afterBotRemoval.agentId, undefined);
  assert.equal(afterBotRemoval.routeId, 'codex');
  assert.deepEqual(send('Continue after bot deletion', { workspaceId: botSpace.id }).roomMessages!.at(-1)!.targetDeviceIds, []);

  board.edit('collab.configureRoomResponders', { projectId, roomResponderIds: ['codex'] }, resolve, members);
  board.edit('collab.configureMember', { projectId, deviceId: 'agy', enabled: false, workspace: '' }, resolve, members);
  for (const space of [peerBotSpace, peerRouteSpace]) {
    const updated = board.list().projects[0].workspaces!.find(w => w.id === space.id)!;
    assert.equal(updated.agentId, undefined);
    assert.equal(updated.routeId, 'codex');
    assert.deepEqual(send('Continue after peer removal', { workspaceId: space.id }).roomMessages!.at(-1)!.targetDeviceIds, ['codex']);
  }
});

test('project bots persist as distinct speakers on a single worker and hand results back to their caller', t => {
  const dir = mkdtempSync(join(tmpdir(), 'anywhere-bot-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const { board, projectId, finish, send, resolve, directory } = createRoom(agents, path);
  const save = (name: string, instructions: string, routeId = 'codex') =>
    board.edit('collab.saveBot', { projectId, name, instructions, routeId }, resolve, agents).project.bots!.at(-1)!;
  const writer = save('Writer', 'Draft the report.');
  const editor = save('Editor', 'Review the evidence.');
  assert.notEqual(writer.id, editor.id);
  assert.throws(() => save('editor', ''), /name_taken/);
  assert.throws(() => save('Author', '', 'unapproved'), /route_unavailable/);
  assert.throws(() => save('AGY', ''), /name_taken/);
  const message = send('请 @Writer 起草').roomMessages!.at(-1)!;
  assert.deepEqual(message.targetDeviceIds, [writer.id]);
  const remove = (id: string) => board.edit('collab.removeBot', { projectId, id }, resolve);
  assert.throws(() => remove(writer.id), /bot_busy/);
  const original = finish('codex', '@Editor review this report').assignment;
  assert.match(original.task.instructions, /Draft the report/);
  assert.equal(original.task.workspaceEdits, false);
  const review = finish('codex', '@Writer evidence checked').assignment;
  assert.equal(review.task.roomParentTaskId, original.task.id);
  assert.equal(review.task.roomBotId, editor.id);
  assert.match(review.task.instructions, /Review the evidence/);
  const handoff = finish('codex', 'Release ready').assignment;
  assert.equal(handoff.task.roomReturnForTaskId, original.task.id);
  assert.equal(handoff.task.roomBotId, writer.id);
  assert.equal(handoff.task.roomMessageId, message.id);
  board.edit('collab.configureRoomResponders', { projectId, roomResponderIds: [writer.id] }, resolve, agents);
  assert.deepEqual(new CollaborationBoard(path, () => [], directory).list().projects[0].bots, [writer, editor]);
  remove(writer.id);
  const project = board.list().projects[0];
  assert.deepEqual(project.roomResponderIds, []);
  assert.equal(project.tasks[0].roomAgentName, 'Writer');
  assert.throws(() => send('请 @Writer 回复'), /mention_unknown/);
});

test('a replacement connector cannot claim a project bot turn created for the original identity', () => {
  const { board, projectId, send, identities, resolve } = createRoom(agents);
  const bot = board.edit('collab.saveBot', { projectId, name: 'Reviewer', routeId: 'codex' }, resolve, agents).project.bots![0];
  send('@Reviewer check this');
  identities.set('codex', 'replacement');
  assert.equal(board.claim('codex', 'replacement').assignment, null);
  assert.throws(() => send('Next', { targetDeviceIds: [bot.id] }), /unknown_target/);
  const { project } = board.edit('collab.configureMember', { projectId, deviceId: 'codex', workspace: '/repo', enabled: true }, resolve);
  assert.deepEqual(project.bots, []);
  assert.equal(project.tasks[0].status, 'failed');
  assert.equal(board.claim('codex', 'replacement').assignment, null);
  assert.throws(() => board.edit('collab.retryTask', { projectId, taskId: project.tasks[0].id }, resolve), /bot_not_found/);
});

test('a retried project bot creation keeps its original identity and cannot overwrite a different configuration', () => {
  const { board, projectId, resolve } = createRoom(agents);
  const payload = { projectId, name: 'Author', routeId: 'codex', instructions: 'Draft reports', createId: 'bot:' + randomUUID() };
  const save = (data: Record<string, unknown>) => board.edit('collab.saveBot', data, resolve, agents).project.bots!;
  const [bot] = save(payload);
  assert.equal(bot.id, payload.createId);
  assert.deepEqual(save(payload), [bot]);
  assert.throws(() => save({ ...payload, instructions: 'Different role' }), /bot_create_conflict/);
  assert.throws(() => save({ ...payload, id: bot.id }), /bot_invalid_id/);
  assert.throws(() => save({ ...payload, createId: 'bot:invalid' }), /bot_invalid_id/);
  assert.deepEqual(board.list().projects[0].bots, [bot]);
});

test('moving a bot validates the destination and keeps queued replies on the originally selected runtime and model', () => {
  const routes = agents.map((route, i) => ({ ...route, botModels: [
    { id: i ? 'gemini' : 'gpt', efforts: ['high'] }, { id: 'shared', efforts: i ? [] : ['high'] },
  ] }));
  const { board, projectId, resolve, send, identities } = createRoom(routes);
  const save = (patch: Record<string, unknown>) => board.edit('collab.saveBot',
    { projectId, name: '兵部', routeId: 'codex', ...patch }, resolve, routes).project.bots![0];
  const bot = save({ model: 'gpt', reasoningEffort: 'high' });
  const first = send('@兵部 第一次').tasks[0];
  const move = { id: bot.id, routeId: 'agy', expectedRouteId: 'codex', model: 'gemini', reasoningEffort: null };
  assert.throws(() => save({ ...move, model: 'gpt' }), /model_unavailable/);
  identities.set('agy', 'new-key');
  assert.throws(() => save(move), /route_unavailable/);
  identities.set('agy', identity('agy'));
  const moved = save(move);
  assert.equal(moved.id, bot.id);
  assert.deepEqual(save(move), moved);
  assert.throws(() => save({ id: bot.id }), /route_changed/);
  assert.throws(() => save({ ...move, name: 'Stale edit' }), /route_changed/);
  const second = send('@兵部 第二次').tasks.at(-1)!;
  const claim = (id: string) => board.claim(id, identity(id), true, { botModels: routes.find(route => route.id === id)!.botModels }).assignment!.task;
  const oldTask = claim('codex'), newTask = claim('agy');
  assert.deepEqual([oldTask.id, oldTask.roomMessageId, oldTask.botModel, oldTask.botReasoningEffort], [first.id, first.roomMessageId, 'gpt', 'high']);
  assert.deepEqual([newTask.id, newTask.roomMessageId, newTask.botModel, newTask.botReasoningEffort], [second.id, second.roomMessageId, 'gemini', undefined]);
  save({ id: bot.id, expectedRouteId: 'agy', model: 'shared', reasoningEffort: 'high' });
  assert.throws(() => save({ ...move, model: 'shared', reasoningEffort: 'high' }), /effort_unavailable/);
  const defaults = save({ id: bot.id, routeId: 'agy', expectedRouteId: 'codex' });
  assert.equal(defaults.model, undefined);
  assert.equal(defaults.reasoningEffort, undefined);
});

test('workspace bots keep their host binding when moved between runtimes on the same computer', () => {
  const routes = [{ ...agents[0], host: 'pc' }, { ...agents[1], host: 'pc' }, { ...agents[1], id: 'other', host: 'other-pc' }];
  const { board, projectId, resolve, send } = createRoom(routes);
  const save = (patch: Record<string, unknown>) => board.edit('collab.saveBot',
    { projectId, routeId: 'codex', name: '兵部', ...patch }, resolve, routes).project.bots![0];
  const bot = save({});
  const { workspace } = board.edit('collab.createWorkspace', { projectId, createId: 'workspace:' + randomUUID(),
    routeId: 'codex', name: 'Local', agentId: bot.id }, resolve, routes);
  save({ id: bot.id, expectedRouteId: 'codex', routeId: 'agy' });
  assert.throws(() => save({ id: bot.id, expectedRouteId: 'agy', routeId: 'other' }), /workspace_agent_unavailable/);
  const task = send('Check', { workspaceId: workspace!.id }).tasks[0];
  assert.deepEqual([task.roomBotId, task.targetDeviceId], [bot.id, 'agy']);
});

test('replacing a moved bot’s previous connector cannot inherit queued tasks or dispatch from a revoked claim', () => {
  const { board, projectId, resolve, send, identities } = createRoom(agents);
  const save = (patch: Record<string, unknown>) => board.edit('collab.saveBot',
    { projectId, name: 'Author', routeId: 'codex', ...patch }, resolve, agents).project.bots![0];
  const bot = save({});
  send('@Author first');
  const running = board.claim('codex', identity('codex')).assignment!;
  const queued = send('@Author next').tasks.at(-1)!;
  save({ id: bot.id, expectedRouteId: 'codex', routeId: 'agy' });
  identities.set('codex', 'replacement');
  board.finish('codex', identity('codex'), { projectId, taskId: running.task.id, claimId: running.claimId,
    status: 'completed', result: '@[agy] Forward this' });
  board.edit('collab.configureMember', { projectId, deviceId: 'codex', enabled: true, workspace: '/repo' }, resolve);
  assert.throws(() => board.edit('collab.retryTask', { projectId, taskId: queued.id }, resolve), /route_unavailable/);
  assert.equal(board.claim('codex', 'replacement').assignment, null);
  assert.equal(board.list().projects[0].tasks.length, 2);
  assert.equal(board.claim('agy', identity('agy')).assignment, null);
  assert.equal(send('@Author use the new binding').tasks.at(-1)?.targetDeviceId, 'agy');
});

test('bot selections survive a restart, snapshot every turn and reject unsupported worker claims', t => {
  const dir = mkdtempSync(join(tmpdir(), 'room-models-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const botModels = [{ id: 'fast', efforts: ['low', 'high'] }, { id: 'basic', efforts: [] }];
  const routes = agents.map(agent => ({ ...agent, botModels }));
  const { board, projectId, send, resolve, directory } = createRoom(routes, path);
  const save = (payload: Record<string, unknown>, catalog: typeof agents = routes) =>
    board.edit('collab.saveBot', { projectId, routeId: 'codex', name: 'Author', ...payload }, resolve, catalog).project.bots![0];
  const initial = { createId: 'bot:' + randomUUID(), model: 'fast', reasoningEffort: 'high' };
  const bot = save(initial);
  assert.deepEqual(save(initial, agents), bot);
  assert.throws(() => save({ ...initial, reasoningEffort: 'low' }), /bot_create_conflict/);
  assert.throws(() => save({ id: bot.id, model: 'absent' }), /bot_model_unavailable/);
  assert.throws(() => save({ id: bot.id, reasoningEffort: 'unknown' }), /bot_effort_unavailable/);
  assert.throws(() => save({ id: bot.id, model: null }), /bot_effort_unavailable/);
  assert.equal(save({ id: bot.id, instructions: 'Updated' }, agents).reasoningEffort, 'high');
  const task = send('Check this', { targetDeviceIds: [bot.id] }).tasks[0];
  assert.deepEqual([task.botModel, task.botReasoningEffort], ['fast', 'high']);
  const updated = save({ id: bot.id, model: 'basic', reasoningEffort: null });
  assert.equal(updated.reasoningEffort, undefined);
  const restored = new CollaborationBoard(path, () => [], directory);
  assert.deepEqual(restored.list().projects[0].bots, [updated]);
  assert.equal(restored.claim('codex', identity('codex')).assignment, null);
  const failed = restored.list().projects[0].tasks[0];
  assert.equal(failed.status, 'failed');
  assert.match(failed.result, /bot_model_unavailable/);
  restored.edit('collab.retryTask', { projectId, taskId: task.id }, resolve);
  assert.equal(restored.claim('codex', identity('codex'), true, { botModelsPending: true }).assignment, null);
  assert.equal(restored.list().projects[0].tasks[0].status, 'queued');
  const ordinary = restored.edit('collab.addTask', { projectId, title: 'Ordinary', instructions: 'Run without pinned model', targetDeviceId: 'codex' }, resolve).project.tasks.at(-1)!;
  assert.equal(restored.claim('codex', identity('codex'), true, { botModelsPending: true }).assignment?.task.id, ordinary.id);
  const ordinaryClaim = restored.list().projects[0].tasks.find(item => item.id === ordinary.id)!;
  assert.equal(ordinaryClaim.status, 'running');
  assert.equal(restored.list().projects[0].tasks[0].status, 'queued');
  restored.finish('codex', identity('codex'), { projectId, taskId: ordinary.id, claimId: (restored as any).state.claims[ordinary.id].claimId, status: 'completed', result: 'ok' });
  const claimed = restored.claim('codex', identity('codex'), true, { botModels }).assignment!.task;
  assert.deepEqual([claimed.botModel, claimed.botReasoningEffort], ['fast', 'high']);
});

test('room resolves human mentions on the relay and preserves the original request for replay after membership changes', () => {
  const { board, send, identities } = createRoom(agents);
  const messageId = randomUUID();
  const request = { messageId, targetDeviceIds: ['codex'] };
  const text = '请 @AGY 检查这个建议。';
  const project = send(text, request);
  assert.deepEqual(project.roomMessages![0].targetDeviceIds, ['codex', 'agy']);
  assert.equal(project.roomMessages![0].text, text);
  assert.deepEqual(project.tasks.map(task => task.targetDeviceId), ['codex', 'agy']);
  identities.set('agy', 'replaced-key');
  assert.equal(send(text, request).tasks.length, 2);
  assert.throws(() => send(text), /collab_mention_unknown/);
  assert.throws(() => send('Use this target', { targetDeviceIds: ['agy'] }), /collab_unknown_target/);
  assert.throws(() => send(text, { messageId, targetDeviceIds: [] }), /collab_room_message_conflict/);
  assert.equal(board.list().projects[0].roomMessages!.length, 1);
  const code = '    @AGY this is an indented code sample';
  const sample = send(code);
  assert.equal(sample.roomMessages!.at(-1)!.text, code);
  assert.deepEqual(sample.roomMessages!.at(-1)!.targetDeviceIds, []);
});

test('only deliberate room calls dispatch safe child tasks with caller context, depth, and exactly-once receipts', t => {
  const dir = mkdtempSync(join(tmpdir(), 'anywhere-room-call-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const members = [...agents, { id: 'third', name: 'Third', aliases: [], webSearch: false },
    { id: 'fourth', name: 'Fourth', aliases: [], webSearch: false }];
  const { board, send, finish, directory } = createRoom(members, path);
  const initial = send('Original human request', { targetDeviceIds: ['codex'] });
  const root = initial.roomMessages![0];
  const reply = ['Review notes mention @Fourth.', '> @Fourth quoted', '```text', '@Fourth code', '```',
    '@Unknown skip', '@AGY check the readme', '@AGY duplicate dispatch', '@[codex] ping myself'].join('\n');
  const { assignment, receipt } = finish('codex', reply);
  assert.match(assignment.previousResults.join('\n'), /@\[AGY\]/);
  assert.deepEqual(board.finish('codex', identity('codex'), receipt), { ok: true });
  const project = board.list().projects[0];
  assert.equal(project.tasks[0].result, reply);
  assert.equal(project.tasks.length, 2);
  const child = project.tasks[1];
  assert.deepEqual([child.targetDeviceId, child.roomParentTaskId, child.roomCallerName, child.roomMessageId, child.roomCallDepth],
    ['agy', assignment.task.id, 'Codex on Work-PC', root.id, 1]);
  assert.equal(child.instructions, 'check the readme');
  assert.equal(child.workspaceEdits, false);
  assert.equal(child.worktreeMode, 'off');
  assert.deepEqual(child.fileIds, []);
  const peer = finish('agy', '@Third verify the example\n@[agy] call myself').assignment;
  assert.match(peer.previousResults.join('\n'), /Original human request/);
  assert.match(peer.previousResults.join('\n'), /Codex on Work-PC/);
  const last = finish('third', '@Fourth try a third hop').assignment;
  assert.equal(last.task.roomCallDepth, 2);
  assert.match(last.previousResults.at(-1)!, /Return to your direct caller.*@\[AGY\]/);
  assert.doesNotMatch(last.previousResults.at(-1)!, /Fourth/);
  const restored = new CollaborationBoard(path, () => [], directory);
  assert.equal(restored.list().projects[0].tasks.length, 3);
  assert.deepEqual(restored.finish('codex', identity('codex'), receipt), { ok: true });
  assert.equal(restored.list().projects[0].tasks.length, 3);
});

test('room forwarding respects search, current binding, enabled membership, and the total participant budget', () => {
  const members = Array.from({ length: 13 }, (_, i) => ({ id: 'p' + i, name: 'P' + i, aliases: [], webSearch: i !== 1 }));
  const { board, projectId, send, finish, identities, resolve } = createRoom(members);
  send('Research this', { targetDeviceIds: ['p0'], webSearch: true });
  identities.set('p2', 'new-owner');
  board.edit('collab.configureMember', { projectId, deviceId: 'p3', enabled: false, workspace: '/repo' }, resolve);
  const result = members.map(agent => '@[' + agent.id + '] investigate').join('\n');
  const { assignment } = finish('p0', result, true);
  const roster = assignment.previousResults.at(-1)!;
  assert.doesNotMatch(roster, /@\[P[0123]\]/);
  assert.match(roster, /@\[P4\]/);
  const tasks = board.list().projects[0].tasks;
  assert.equal(tasks[0].result, result);
  assert.deepEqual(tasks.map(t => t.targetDeviceId), ['p0','p4','p5','p6','p7','p8','p9','p10']);
  assert.ok(tasks.every(t => t.webSearch));
  assert.equal(board.claim('p4', identity('p4')).assignment, null);
  finish('p4', '@P0 Here are the search results.', true);
  assert.equal(board.list().projects[0].tasks.length, tasks.length);
});

test('reply with unresolved calls is retained when no safe dispatch is possible', () => {
  const members = [agents[0], { id: 'a', name: 'Twin', aliases: [], webSearch: false }, { id: 'b', name: 'Twin', aliases: [], webSearch: false }];
  const { board, send, finish } = createRoom(members);
  send('Reply', { targetDeviceIds: ['codex'] });
  const result = '@Twin take a look\n@[missing] no such member\n@[b]';
  const { assignment } = finish('codex', result);
  assert.match(assignment.previousResults.join(''), /@\[a\]/);
  assert.equal(board.list().projects[0].tasks.length, 1);
  assert.equal(board.list().projects[0].tasks[0].result, result);
});

test('a full room saves a substantial completed reply even when its optional child cannot fit', () => {
  const { board, send, finish } = createRoom(agents);
  let posts = 0;
  for (; posts < 50; posts++) {
    try { send('x'.repeat(1000), { targetDeviceIds: ['codex'] }); }
    catch (err) { assert.match(String(err), /collab_room_busy/); break; }
  }
  assert.ok(posts > 10 && posts < 50);
  const reply = 'x'.repeat(30_000) + '\n@AGY final review';
  finish('codex', reply);
  assert.equal(board.list().projects[0].tasks[0].result, reply);
  assert.equal(board.list().projects[0].tasks.length, posts);
});

test('a direct caller can receive one explicit result across sibling branches and its follow-up is terminal', () => {
  const members = [...agents, { id: 'extra', name: 'Extra', aliases: [], webSearch: false },
    { id: 'last', name: 'Last', aliases: [], webSearch: false }];
  const { board, send, finish } = createRoom(members);
  send('Original', { targetDeviceIds: ['codex'] });
  const caller = finish('codex', '@AGY inspect the release\n@Extra check documentation').assignment;
  const reply = 'The tests passed.\n@[codex] Use this result in your answer.';
  const { assignment: peer, receipt } = finish('agy', reply);
  assert.match(peer.previousResults.at(-1)!, /Return to your direct caller.*@\[Codex on Work-PC\]/);
  board.finish('agy', identity('agy'), receipt);
  const second = finish('extra', '@[codex] Here is my summary.');
  assert.doesNotMatch(second.assignment.previousResults.at(-1)!, /Return to your direct caller/);
  const followup = finish('codex', '@Last do more').assignment;
  assert.equal(followup.task.roomReturnForTaskId, caller.task.id);
  assert.equal(followup.task.roomParentTaskId, peer.task.id);
  assert.equal(followup.task.roomCallerName, 'AGY');
  assert.equal(followup.task.roomMessageId, caller.task.roomMessageId);
  assert.deepEqual([followup.task.workspaceEdits, followup.task.worktreeMode, followup.task.fileIds], [false, 'off', []]);
  assert.match(followup.previousResults.join('\n'), /inspect the release/);
  assert.match(followup.previousResults.join('\n'), /The tests passed/);
  assert.equal(board.list().projects[0].tasks.length, 4);
});

test('depth two may return to its immediate caller and cannot address the original speaker', () => {
  const members = [...agents, { id: 'third', name: 'Third', aliases: [], webSearch: false }];
  const { board, send, finish } = createRoom(members);
  send('Start', { targetDeviceIds: ['codex'] });
  finish('codex', '@AGY inspect');
  const middle = finish('agy', '@Third verify').assignment;
  finish('third', '@[codex] Try to skip the caller\n@AGY Verified, please summarize.');
  const result = finish('agy', '@[codex] Try forwarding the result again.').assignment;
  assert.equal(result.task.roomReturnForTaskId, middle.task.id);
  assert.equal(result.task.roomCallDepth, 2);
  assert.deepEqual(board.list().projects[0].tasks.map(task => task.targetDeviceId), ['codex', 'agy', 'third', 'agy']);
});

test('an identity replacing a caller cannot claim its queued return', () => {
  const { board, projectId, send, finish, identities, resolve } = createRoom(agents);
  send('Start', { targetDeviceIds: ['codex'] });
  finish('codex', '@AGY inspect');
  finish('agy', '@[codex] Read my report.');
  identities.set('codex', 'replacement');
  board.edit('collab.configureMember', { projectId, deviceId: 'codex', enabled: true, workspace: '/repo' }, resolve);
  const stale = board.list().projects[0].tasks.at(-1)!;
  assert.equal(stale.status, 'failed');
  assert.throws(() => board.edit('collab.retryTask', { projectId, taskId: stale.id }, resolve), /collab_unknown_target/);
  assert.equal(board.claim('codex', 'replacement').assignment, null);
});

test('muse and dot assistants reply directly without @ while other members still require @ or explicit selection', () => {
  const members = [
    ...agents,
    { id: 'api:botark-muse:1', name: 'Muse · muse · test-transit', aliases: ['muse'], runtime: 'botark-muse', webSearch: false },
    { id: 'api:botark-dot:1', name: 'Dot · one · test-transit', aliases: ['dot'], runtime: 'botark-dot', webSearch: false },
    { id: 'api:botark-dot:2', name: 'Dot · test-transit', aliases: ['dot'], runtime: 'botark-dot', webSearch: false },
    { id: 'api:botark-cue:1', name: 'Cue · cue · test-transit', aliases: ['cue'], runtime: 'botark-cue', webSearch: false },
    { id: 'api:deepseek', name: 'deepseek', aliases: [], runtime: 'api', webSearch: false },
  ];
  const { board, projectId, send, identities, resolve } = createRoom(members);
  const autoId = randomUUID();
  const auto = send('Hello team', { messageId: autoId, targetDeviceIds: [] });
  assert.deepEqual(auto.roomMessages![0].explicitTargetDeviceIds, []);
  assert.deepEqual(auto.roomMessages![0].targetDeviceIds, ['api:botark-muse:1', 'api:botark-dot:1', 'api:botark-dot:2']);
  assert.deepEqual(auto.tasks.map(task => task.targetDeviceId), ['api:botark-muse:1', 'api:botark-dot:1', 'api:botark-dot:2']);

  // Replay after membership changes must remain idempotent with explicit empty targets.
  identities.set('api:botark-dot:2', 'changed');
  assert.equal(send('Hello team', { messageId: autoId, targetDeviceIds: [] }).tasks.length, 3);

  const mention = send('@[codex] Please review');
  assert.deepEqual(mention.tasks.slice(3).map(task => task.targetDeviceId), ['codex']);

  const manual = send('Check cue status', { targetDeviceIds: ['api:botark-cue:1'] });
  assert.deepEqual(manual.tasks.slice(4).map(task => task.targetDeviceId), ['api:botark-cue:1']);

  assert.throws(() => send('Search without explicit target', { webSearch: true, targetDeviceIds: [] }), /collab_web_search_unavailable/);
  void board;
  void projectId;
  void resolve;
});

test('a project can choose, disable and reset automatic room replies without changing explicit invitations', t => {
  const dir = mkdtempSync(join(tmpdir(), 'anywhere-room-responders-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const members = [...agents, { id: 'dot', name: 'Dot', aliases: [], runtime: 'botark-dot', webSearch: false }];
  const { board, projectId, directory, resolve, send } = createRoom(members, path);
  const configure = (roomResponderIds: unknown) =>
    board.edit('collab.configureRoomResponders', { projectId, roomResponderIds }, resolve, members);
  const talk = (text: string, options = {}) => send(text, options).roomMessages!.at(-1)!.targetDeviceIds;
  assert.deepEqual(talk('Before configuration'), ['dot']);
  configure(['agy', 'codex']);
  assert.deepEqual(new CollaborationBoard(path, () => [], directory).list().projects[0].roomResponderIds, ['agy', 'codex']);
  const messageId = randomUUID();
  assert.deepEqual(talk('After configuration', { messageId }), ['agy', 'codex']);
  assert.deepEqual(talk('Explicit invitation to @Dot'), ['dot']);
  assert.deepEqual(talk('Use search', { targetDeviceIds: ['codex'], webSearch: true }), ['codex']);
  assert.throws(() => talk('Search', { webSearch: true }), /web_search_unavailable/);
  const attachment = { projectId, id: randomUUID(), name: 'note.txt', size: 5, sha256: 'a'.repeat(64), createdAt: Date.now() };
  const attached = board.sendRoomMessage({ projectId, messageId: randomUUID(), text: '' }, { id: 'alice', name: 'Alice' }, members, resolve, [attachment]);
  assert.deepEqual(attached.project.roomMessages!.at(-1)!.targetDeviceIds, []);

  configure([]);
  assert.deepEqual(talk('Auto replies off'), []);
  assert.deepEqual(talk('Manual only', { targetDeviceIds: ['codex'] }), ['codex']);
  const replay = send('After configuration', { messageId });
  assert.deepEqual(replay.roomMessages!.find(message => message.id === messageId)?.targetDeviceIds, ['agy', 'codex']);
  assert.equal(replay.tasks.filter(task => task.roomMessageId === messageId).length, 2);
  configure(null);
  assert.equal(board.list().projects[0].roomResponderIds, undefined);
  assert.deepEqual(talk('Back to default'), ['dot']);
});

test('room settings reject invalid or unbound members and never substitute another automatic responder', () => {
  const members = [...agents, { id: 'dot', name: 'Dot', aliases: [], runtime: 'botark-dot', webSearch: false }];
  const { board, projectId, identities, resolve, send } = createRoom(members);
  const configure = (roomResponderIds: unknown) => board.edit('collab.configureRoomResponders', { projectId, roomResponderIds }, resolve, members);
  for (const invalid of [undefined, 'agy', ['agy', 'agy'], ['a', 'b', 'c', 'd', 'e']]) {
    assert.throws(() => configure(invalid), /collab_room_invalid_targets/);
  }
  assert.throws(() => configure(['unknown']), /collab_unknown_target/);
  configure(['agy']);
  identities.set('agy', 'other-key');
  assert.throws(() => configure(['agy']), /collab_unknown_target/);
  assert.deepEqual(send('Key changed').roomMessages!.at(-1)!.targetDeviceIds, []);
  board.edit('collab.configureMember', { projectId, deviceId: 'agy', enabled: true, workspace: '/repo' }, resolve);
  assert.deepEqual(board.list().projects[0].roomResponderIds, []);
  assert.deepEqual(send('Replacement device').roomMessages!.at(-1)!.targetDeviceIds, []);
  const other = board.edit('collab.createProject', { name: 'Second' }, resolve).project.id;
  assert.throws(() => board.edit('collab.configureRoomResponders', { projectId: other, roomResponderIds: ['codex'] }, resolve, members), /collab_unknown_target/);
});
