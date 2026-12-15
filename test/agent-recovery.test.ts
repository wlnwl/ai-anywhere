import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import test, { type TestContext } from 'node:test';
import { setImmediate as settle } from 'node:timers/promises';
import { AgentChannels, type AgentChannel } from '../src/server/agent-channels.js';
import { ApiTaskRunner } from '../src/server/api-task-runner.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { createBridgeServer } from '../src/server/server.js';

test('a failed turn brings forward the next idle probe; cold channels take turns and login is not polled aggressively', async t => {
  t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: 1_000_000 });
  const channels = new AgentChannels(null);
  const ids = ['api:muse', 'api:dot', 'api:login'];
  t.mock.method(channels, 'list', () => ids.map(id => ({ id, name: id, model: id, enabled: true, baseUrl: '',
    provider: id === ids[0] ? 'botark-muse' : 'botark-dot', botArkMode: 'cloud' } as AgentChannel)));
  const probes: string[] = [];
  t.mock.method(channels, 'probe', async (id: string) => {
    probes.push(id);
    if (id === ids[2]) channels.health.failure(id, 'botark_native_login_required');
    else if (probes.length > 1 && id === ids[0]) channels.health.failure(id, 'botark_cloud_unreachable');
    else channels.health.success(id, Date.now(), true);
    return channels.health.read(id);
  });
  const server = createBridgeServer({ connectorToken: 'fixture-native-health-accounts-only', requireAccount: true,
    deviceRegistryPath: null, agentChannels: channels });
  t.after(() => server.close());
  await server.listen(0, '127.0.0.1');
  const tick = async () => { t.mock.timers.tick(45_000); await settle(); };
  await tick();
  channels.health.failure(ids[0], 'botark_native_not_ready');
  await tick();
  await tick();
  assert.deepEqual(probes, ids);
  await tick();
  assert.equal(probes.at(-1), ids[0]);
  channels.health.failure(ids[1], 'botark_native_unconfirmed');
  await tick();
  await tick();
  assert.ok(probes.slice(4).includes(ids[1]));
  assert.equal(probes.filter(id => id === ids[2]).length, 1);
  assert.equal(channels.health.read(ids[1]).lastSuccess, undefined);
});

function coolingQueue(t: TestContext) {
  t.mock.timers.enable({ apis: ['Date', 'setTimeout'], now: 1_000_000 });
  const sent: string[] = [];
  const channels = new AgentChannels(null, { fetch: async (_url, init) => {
    sent.push(JSON.parse(String(init?.body)).model);
    return Response.json({ choices: [{ message: { content: 'done' }, finish_reason: 'stop' }] });
  } });
  const board = new CollaborationBoard(null, () => []);
  const identity = (id: string) => id;
  const projectId = board.edit('collab.createProject', { name: 'Fixture' }, identity).project.id;
  const queue = (model: string, time?: number) => {
    const { id } = channels.save({ name: model, provider: 'deepseek', model, apiKey: 'fixture' });
    board.edit('collab.configureMember', { projectId, deviceId: id, enabled: true }, identity);
    board.edit('collab.addTask', { projectId, targetDeviceId: id, title: model,
      ...(time && { notBefore: time, scheduleId: randomUUID() }) }, identity, [], 'sender');
    return id;
  };
  const runner = new ApiTaskRunner(board, channels, () => {});
  t.after(() => runner.close());
  const task = (id: string) => board.list().projects[0].tasks.find(task => task.targetDeviceId === id)!;
  return { queue, runner, health: channels.health, task, sent, board, projectId };
}

test('an unsent job waits out its first network cooldown without occupying workers or losing a scheduled wake-up', async t => {
  const { queue, runner, health, task, sent } = coolingQueue(t);
  const cold = queue('cold');
  for (let i = 0; i < 3; i++) health.failure(cold, 'botark_cloud_unreachable');
  queue('ready');
  queue('planned', Date.now() + 5000);
  runner.wake(); runner.wake();
  await settle();
  assert.equal(task(cold).status, 'queued');
  assert.equal(runner.busy(cold), false);
  assert.deepEqual(sent, ['ready']);
  t.mock.timers.tick(5000);
  await settle();
  assert.deepEqual(sent, ['ready', 'planned']);
  t.mock.timers.tick(54_999);
  assert.equal(task(cold).status, 'queued');
  t.mock.timers.tick(1);
  runner.wake(); runner.wake();
  await settle();
  assert.deepEqual(sent, ['ready', 'planned', 'cold']);
  assert.equal(task(cold).status, 'completed');
});

test('a cancelled job never leaves the queue for dispatch; shutdown removes the cooldown timer', async t => {
  const { queue, runner, health, task, sent, board, projectId } = coolingQueue(t);
  const cold = queue('cancel', Date.now() + 10);
  health.failure(cold, 'agent_api_http_429');
  runner.wake();
  t.mock.timers.tick(20);
  assert.equal(task(cold).status, 'queued');
  board.manageFlow('collab.cancelScheduled', { projectId, taskId: task(cold).id }, { id: 'sender', name: 'Sender', owner: true });
  t.mock.timers.tick(60_000);
  await settle();
  assert.equal(task(cold).status, 'cancelled');
  const pending = queue('pending');
  health.failure(pending, 'agent_api_http_429');
  runner.wake();
  await runner.close();
  t.mock.timers.tick(60_000);
  assert.equal(task(pending).status, 'queued');
  assert.deepEqual(sent, []);
});

test('a repeated cooldown does not extend the first wait; login errors remain visible immediately', async t => {
  const { queue, runner, health, task, sent } = coolingQueue(t);
  const cold = queue('limited'), login = queue('login');
  health.failure(cold, 'agent_api_http_429');
  health.failure(login, 'agent_api_http_401');
  runner.wake();
  await settle();
  assert.equal(task(login).result, 'agent_login_required');
  assert.equal(task(cold).status, 'queued');
  t.mock.timers.tick(30_000);
  health.failure(cold, 'agent_api_http_429');
  t.mock.timers.tick(30_000);
  await settle();
  assert.equal(task(cold).result, 'agent_api_http_429');
  assert.equal(task(cold).status, 'failed');
  assert.deepEqual(sent, []);
});
