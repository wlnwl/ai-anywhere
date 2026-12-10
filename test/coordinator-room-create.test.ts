import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { threeProvincesRoles } from '../src/shared/three-provinces.js';

const catalog = [
  { id: 'pc', name: 'Codex', aliases: [] },
  { id: 'api:research', name: 'Research', aliases: [] },
];
const identity = (route: string) => catalog.some(agent => agent.id === route) ? route + '-key' : undefined;
const template = { name: 'Team room', roomTemplate: 'coordinator', coordinatorRouteId: 'pc', workerRouteIds: ['api:research'] };

test('coordinator room creation atomically reuses a project binding and keeps only the lead as the initial responder', t => {
  const dir = mkdtempSync(join(tmpdir(), 'coordinator-room-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const board = new CollaborationBoard(path, () => []);
  const source = board.edit('collab.createProject', { name: 'Existing' }, identity).project;
  board.edit('collab.configureMember', { projectId: source.id, enabled: true, workspace: '/repo', deviceId: 'pc' }, identity);
  const payload = { ...template, sourceProjectId: source.id, createId: randomUUID() };
  const { project } = board.edit('collab.createProject', payload, identity, catalog);
  const { leadBotId, workerBotIds } = project.coordinatorRoom!;
  assert.deepEqual(project.members, [
    { deviceId: 'pc', enabled: true, workspace: '/repo' }, { deviceId: 'api:research', enabled: true, workspace: '' },
  ]);
  assert.deepEqual(project.roomResponderIds, [leadBotId]);
  assert.deepEqual([leadBotId, ...workerBotIds], project.bots!.map(bot => bot.id));
  assert.deepEqual(project.bots!.map(bot => bot.routeId), ['pc', 'api:research']);
  const restored = new CollaborationBoard(path, () => []);
  assert.deepEqual(restored.edit('collab.createProject', payload, identity, catalog).project, project);
  assert.throws(() => restored.edit('collab.createProject', { ...payload, workerRouteIds: ['pc'] }, identity, catalog), /create_conflict/);
  assert.throws(() => restored.edit('collab.createProject', { ...payload, workspacesByRoute: { pc: '/different' } }, identity, catalog), /create_conflict/);
  assert.throws(() => restored.edit('collab.createProject', { ...payload, sourceProjectId: 'a-different-source' }, identity, catalog), /create_conflict/);
  const first = restored.sendRoomMessage({ projectId: project.id, messageId: randomUUID(), text: 'Compare the options' },
    { id: 'me', name: 'Publisher' }, catalog, identity).project;
  assert.equal(first.tasks.length, 1);
  assert.equal(first.tasks[0].roomBotId, leadBotId);
  assert.equal(first.tasks[0].workspaceEdits, false);
  assert.equal(first.tasks[0].worktreeMode, 'off');
  assert.equal(restored.list().projects[0].bots, undefined);
});

test('a coordinator and workers may share one approved backend with separately addressable roles', () => {
  const board = new CollaborationBoard(null, () => []);
  const { project } = board.edit('collab.createProject', { ...template, workerRouteIds: ['pc', 'pc', 'pc'],
    workspacesByRoute: { pc: 'D:/repo' } }, identity, catalog);
  assert.equal(project.members.length, 1);
  assert.equal(new Set(project.bots!.map(bot => bot.name)).size, 4);
  const projectId = project.id;
  const [first, second, last] = project.coordinatorRoom!.workerBotIds;
  const remove = (id: string) => board.edit('collab.removeBot', { projectId, id }, identity).project;
  assert.deepEqual(remove(first).coordinatorRoom!.workerBotIds, [second, last]);
  remove(second);
  assert.equal(remove(last).coordinatorRoom, undefined);
  const secondRoom = board.edit('collab.createProject', { ...template, coordinatorRouteId: 'api:research' }, identity, catalog).project;
  const detached = board.edit('collab.configureRoomResponders', { projectId: secondRoom.id,
    roomResponderIds: secondRoom.coordinatorRoom!.workerBotIds }, identity, catalog).project;
  assert.equal(detached.coordinatorRoom, undefined);
});

test('invalid templates and stale workspace identities create no partial project or usable route', () => {
  const board = new CollaborationBoard(null, () => []);
  const create = (changes: Record<string, unknown>) => board.edit('collab.createProject', { ...template, ...changes }, identity, catalog);
  assert.throws(() => create({ roomTemplate: 'unknown' }), /invalid_room_template/);
  assert.throws(() => create({ workerRouteIds: [] }), /invalid_targets/);
  assert.throws(() => create({ workerRouteIds: Array(4).fill('pc') }), /invalid_targets/);
  assert.throws(() => create({}), /workspace_absolute_required/);
  assert.throws(() => create({ workspacesByRoute: { pc: 'relative' } }), /workspace_absolute_required/);
  assert.throws(() => create({ workspacesByRoute: { pc: '/repo' }, workerRouteIds: ['api:unapproved'] }), /bot_route_unavailable/);
  assert.throws(() => board.edit('collab.createProject', { ...template, coordinatorRouteId: 'api:research' },
    identity, []), /bot_route_unavailable/);
  assert.equal(board.list().projects.length, 0);
  const source = board.edit('collab.createProject', { name: 'Source' }, identity).project;
  board.edit('collab.configureMember', { projectId: source.id, enabled: true, workspace: '/original', deviceId: 'pc' }, () => 'old-key');
  assert.throws(() => create({ sourceProjectId: source.id }), /workspace_binding_changed/);
  assert.equal(board.list().projects.length, 1);
});

test('Three Provinces creates nine distinct bots with shared or separate route bindings and survives a retried create after restart', t => {
  const dir = mkdtempSync(join(tmpdir(), 'three-provinces-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const path = join(dir, 'board.json');
  const board = new CollaborationBoard(path, () => []);
  const payload = { name: '三省六部', roomTemplate: 'three-provinces', createId: randomUUID(),
    coordinatorRouteId: 'pc', workspacesByRoute: { pc: '/repo' },
    workerRouteIds: ['api:research', 'pc', 'pc', 'api:research', 'pc', 'api:research', 'pc', 'pc'] };
  const { project } = board.edit('collab.createProject', payload, identity, catalog);
  const bots = project.bots!;
  assert.equal(bots.length, 9);
  assert.equal(new Set(bots.map(bot => bot.id)).size, 9);
  assert.deepEqual(bots.map(bot => [bot.name, bot.instructions]), threeProvincesRoles.map(role => [role.name, role.instructions]));
  assert.deepEqual(bots.map(bot => bot.routeId), [payload.coordinatorRouteId, ...payload.workerRouteIds]);
  assert.deepEqual(project.members.map(member => member.deviceId), ['pc', 'api:research']);
  assert.deepEqual(project.coordinatorRoom, { template: 'three-provinces', leadBotId: bots[0].id, draftBotId: bots[1].id,
    reviewBotId: bots[2].id, workerBotIds: bots.slice(1).map(bot => bot.id) });
  assert.equal(project.coordinatorId, bots[0].id);
  assert.deepEqual(project.roomResponderIds, [bots[0].id]);

  const restored = new CollaborationBoard(path, () => []);
  assert.deepEqual(restored.edit('collab.createProject', payload, identity, catalog).project, project);
  assert.throws(() => restored.edit('collab.createProject', { ...payload, workerRouteIds: [...payload.workerRouteIds].reverse() },
    identity, catalog), /create_conflict/);
  assert.throws(() => restored.edit('collab.createProject', { ...payload, roomTemplate: 'coordinator', workerRouteIds: ['pc'] },
    identity, catalog), /create_conflict/);
  assert.equal(restored.list().projects.length, 1);
});

test('Three Provinces requires all eight approved worker slots and commits nothing on an invalid final route', () => {
  const board = new CollaborationBoard(null, () => []);
  const create = (workerRouteIds: string[]) => board.edit('collab.createProject', { name: '三省六部', roomTemplate: 'three-provinces',
    coordinatorRouteId: 'api:research', workerRouteIds }, identity, catalog);
  for (const count of [0, 1, 7, 9]) assert.throws(() => create(Array(count).fill('api:research')), /invalid_targets/);
  assert.throws(() => create([...Array(7).fill('api:research'), 'api:unapproved']), /bot_route_unavailable/);
  assert.equal(board.list().projects.length, 0);
  const { project } = create(Array(8).fill('api:research'));
  assert.equal(project.members.length, 1);
  assert.equal(project.bots!.length, 9);
});
