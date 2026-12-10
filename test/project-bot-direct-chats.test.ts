import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { ProjectBotDirectChats } from '../src/server/project-bot-direct-chats.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

const caps = { botModels: [{ id: 'role-model', efforts: ['high'] }] };
const route = { id: 'codex', name: 'Codex', aliases: [], online: true, ...caps };
const identify = (id: string) => id === route.id ? 'key' : undefined;
const target = (projectId: string, botId: string) => ({
  projectName: projectId, workspace: '/repo', identity: 'key', online: true,
  bot: { id: botId, name: botId, routeId: route.id, instructions: 'Review dependencies.', model: 'role-model', reasoningEffort: 'high' },
});
const receipt = (assignment: CollabAssignment) => ({
  taskId: assignment.task.id, projectId: assignment.projectId, claimId: assignment.claimId,
});

test('project Bot conversations serialize a dialog, carry role and private context, and isolate accounts, projects and Bots', () => {
  const changes: string[][] = [];
  const store = new ProjectBotDirectChats(null, target, (...key) => changes.push(key));
  const send = (owner: string, project: string, bot: string, text: string) => store.send(owner, project, bot, 'same', text);
  const first = send('a', 'p1', 'planner', 'pin Tuesday');
  assert.deepEqual(send('a', 'p1', 'planner', 'pin Tuesday'), first);
  assert.throws(() => send('a', 'p1', 'planner', 'different'), /direct_message_id_conflict/);
  store.send('a', 'p1', 'planner', 'next', 'which day?');
  send('b', 'p1', 'planner', 'different owner');
  send('a', 'p2', 'planner', 'different project');
  send('a', 'p1', 'reviewer', 'different bot');
  assert.equal(store.claim('codex', 'wrong', caps), null);
  const claim = () => store.claim('codex', 'key', caps);
  const assigned = claim()!;
  assert.equal(store.history('a', 'p1', 'planner').turns[0].receivedAt, undefined);
  assert.equal(assigned.task.roomBotId, 'planner');
  assert.equal(assigned.task.botModel, 'role-model');
  assert.equal(assigned.task.botReasoningEffort, 'high');
  for (const text of ['planner', 'Review dependencies.', 'pin Tuesday']) assert.ok(assigned.task.instructions.includes(text));
  assert.equal(assigned.task.workspaceEdits, false);
  assert.equal(assigned.task.worktreeMode, 'off');
  assert.equal(assigned.task.roomMessageId, assigned.task.id);
  assert.deepEqual(assigned.files, []);
  assert.deepEqual(assigned.previousResults, []);
  for (const label of ['different owner', 'different project', 'different bot']) {
    const other = claim()!;
    assert.ok(other.task.instructions.includes(label));
    assert.deepEqual(other.previousResults, []);
    store.finish('codex', 'key', { ...receipt(other), status: 'completed', result: label });
  }
  assert.equal(claim(), null);
  const message = { ...receipt(assigned), status: 'completed', result: 'Tuesday @reviewer' };
  assert.throws(() => store.finish('other', 'key', message), /claim_mismatch/);
  assert.throws(() => store.finish('codex', 'wrong', message), /claim_mismatch/);
  assert.throws(() => store.finish('codex', 'key', { ...message, claimId: 'wrong' }), /claim_mismatch/);
  assert.ok(store.roomMilestone('codex', 'key', { ...message, kind: 'started' }));
  const receivedAt = store.history('a', 'p1', 'planner').turns[0].receivedAt;
  assert.ok(receivedAt);
  assert.equal(store.roomMilestone('codex', 'key', { ...message, kind: 'started' }), false);
  store.finish('codex', 'key', message);
  assert.equal(store.history('a', 'p1', 'planner').turns[0].receivedAt, receivedAt);
  store.finish('codex', 'key', { ...message, result: 'late duplicate' });
  const followup = claim()!;
  assert.deepEqual(followup.previousResults.map(item => JSON.parse(item)), [{ user: 'pin Tuesday', assistant: 'Tuesday @reviewer' }]);
  assert.equal(claim(), null);
  assert.deepEqual(store.history('a', 'p1', 'planner').turns.map(turn => turn.text), ['pin Tuesday', 'which day?']);
  assert.equal(store.history('b', 'p1', 'planner').turns[0].reply, 'different owner');
  assert.deepEqual(store.history('b', 'p1', 'reviewer').turns, []);
  assert.deepEqual(changes.at(-1), ['a', 'p1', 'planner']);
});

test('private queue survives restart without replaying an already claimed turn or resurrecting late replies', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'project-bot-dm-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const open = () => new ProjectBotDirectChats(directory, target, () => {});
  let store = open();
  store.send('a', 'p', 'b', 'first', 'already claimed');
  store.send('a', 'p', 'b', 'next', 'not yet claimed');
  assert.equal(store.runningInProject('p'), false);
  const first = store.claim('codex', 'key', caps)!;
  assert.equal(store.runningInProject('p'), true);
  assert.equal(store.runningInProject('p', 'another-bot'), false);
  assert.equal(store.runningInProject('p', 'b'), true);
  store = open();
  assert.equal(store.runningInProject('p'), false);
  assert.equal(store.send('a', 'p', 'b', 'first', 'already claimed').error, 'direct_delivery_unknown');
  store.finish('codex', 'key', { ...receipt(first), status: 'completed', result: 'late reply' });
  const next = store.claim('codex', 'key', caps)!;
  assert.ok(next.task.instructions.includes('not yet claimed'));
  assert.deepEqual(next.previousResults, []);
  assert.ok(store.disconnected(next.claimId));
  store.finish('codex', 'key', { ...receipt(next), status: 'completed', result: 'late reply' });
  assert.deepEqual(open().history('a', 'p', 'b').turns.map(turn => turn.error), ['direct_delivery_unknown', 'direct_delivery_unknown']);
  assert.equal(open().claim('codex', 'key', caps), null);
  store.send('other', 'p', 'b', 'first', 'remove this account too');
  store.send('a', 'p', 'keep', 'first', 'different Bot');
  store.send('a', 'other', 'b', 'first', 'different project');
  store.removeProject('p', 'b');
  store.removeProject('p', 'b');
  store = open();
  assert.deepEqual(store.history('a', 'p', 'b').turns, []);
  assert.deepEqual(store.history('other', 'p', 'b').turns, []);
  assert.equal(store.history('a', 'p', 'keep').turns.length, 1);
  store.removeProject('p');
  assert.deepEqual(open().history('a', 'p', 'keep').turns, []);
  assert.equal(open().history('a', 'other', 'b').turns.length, 1);
});

test('queued private turns recheck bound host and model availability without joining the shared board', () => {
  const board = new CollaborationBoard(null, () => []);
  const p = board.edit('collab.createProject', { name: 'Team', context: 'shared room context' }, identify).project.id;
  board.edit('collab.configureMember', { projectId: p, deviceId: route.id, workspace: '/repo', enabled: true }, identify);
  const bot = board.edit('collab.saveBot', { projectId: p, routeId: route.id, name: 'Analyst', model: 'role-model', reasoningEffort: 'high' }, identify, [route]).project.bots![0];
  let identity = 'key';
  const store = new ProjectBotDirectChats(null, () => board.botDirectTarget(p, bot.id, [route], () => identity), () => {});
  assert.ok(board.projectHasBot(p, bot.id));
  assert.equal(board.projectHasBot(p, 'missing'), false);
  const before = board.list();
  store.send('a', p, bot.id, 'one', 'keep this private');
  identity = 'replacement';
  assert.equal(store.claim('codex', 'replacement', caps), null);
  assert.equal(store.history('a', p, bot.id).turns[0].error, 'collab_bot_route_unavailable');
  assert.throws(() => store.send('a', p, bot.id, 'two', 'try again'), /collab_bot_route_unavailable/);
  identity = 'key';
  store.send('a', p, bot.id, 'two', 'model unavailable');
  assert.equal(store.claim('codex', 'key', { botModelsPending: true }), null);
  assert.equal(store.history('a', p, bot.id).turns[1].status, 'pending');
  assert.equal(store.claim('codex', 'key', { botModels: [] }), null);
  assert.equal(store.history('a', p, bot.id).turns[1].error, 'collab_bot_model_unavailable');
  store.send('a', p, bot.id, 'three', 'reply privately');
  const assigned = store.claim('codex', 'key', caps)!;
  assert.equal(assigned.context, '');
  store.finish('codex', 'key', { ...receipt(assigned), status: 'completed', result: '@Analyst stays private' });
  assert.deepEqual(board.list(), before);
});
