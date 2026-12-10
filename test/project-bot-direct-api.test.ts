import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import test from 'node:test';
import { AgentChannels } from '../src/server/agent-channels.js';
import { ApiTaskRunner } from '../src/server/api-task-runner.js';
import { channelBotModels } from '../src/server/channel-bot-models.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { ProjectBotDirectChats } from '../src/server/project-bot-direct-chats.js';

test('an API Bot answers the private chat with its selected model, role and effort', { timeout: 15_000 }, async t => {
  const requests: Array<{ model: string; reasoning_effort: string; messages: Array<{ role: string; content: string }> }> = [];
  const upstream = createServer(async (req, res) => {
    const chunks: Buffer[] = [];
    for await (const chunk of req) chunks.push(chunk);
    requests.push(JSON.parse(Buffer.concat(chunks).toString('utf8')));
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ choices: [{ message: { content: 'private fixture reply' }, finish_reason: 'stop' }] }));
  });
  upstream.listen(0, '127.0.0.1');
  await once(upstream, 'listening');
  t.after(() => { upstream.closeAllConnections(); upstream.close(); });
  const address = upstream.address();
  assert.ok(address && typeof address !== 'string');
  const channels = new AgentChannels(null, { fetch: (url, init) => {
    assert.equal(new URL(String(url)).pathname, '/v1/chat/completions');
    return fetch('http://127.0.0.1:' + address.port, init);
  } });
  const route = channels.save({ provider: 'openai-compatible', name: 'Fixture API', apiKey: 'fixture-key',
    model: 'base', models: ['base', 'expert'], modelEfforts: { expert: ['high'] }, enabled: true });
  const catalog = [{ id: route.id, name: route.name, aliases: [], online: true, botModels: channelBotModels(route) }];
  const resolve = (id: string) => id === route.id ? id : undefined;
  const board = new CollaborationBoard(null, () => [], { agents: () => catalog, identityForRoute: resolve });
  const projectId = board.edit('collab.createProject', { name: 'Fixture' }, resolve).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: route.id, enabled: true, workspace: '' }, resolve);
  const bot = board.edit('collab.saveBot', { projectId, name: 'QA', instructions: 'check reproductions', routeId: route.id,
    model: 'expert', reasoningEffort: 'high' }, resolve, catalog).project.bots![0];
  let done!: () => void;
  const finished = new Promise<void>(res => { done = res; });
  const chats = new ProjectBotDirectChats(null, (p, b) => board.botDirectTarget(p, b, catalog, resolve), () => {
    if (chats.history('alice', projectId, bot.id).turns[0]?.status !== 'pending') done();
  });
  let publicChanges = 0;
  const runner = new ApiTaskRunner(board, channels, () => { publicChanges++; }, undefined, chats);
  t.after(() => runner.close());
  chats.send('alice', projectId, bot.id, 'private-1', 'Alice private test');
  runner.wake();
  assert.equal(chats.history('alice', projectId, bot.id).turns[0].receivedAt, undefined);
  await finished;
  assert.equal(requests.length, 1);
  const [request] = requests;
  assert.equal(request.model, 'expert');
  assert.equal(request.reasoning_effort, 'high');
  assert.match(request.messages[0].content, /one-to-one/);
  assert.match(request.messages[1].content, /check reproductions/);
  assert.match(request.messages[1].content, /Alice private test/);
  assert.equal(chats.history('alice', projectId, bot.id).turns[0].reply, 'private fixture reply');
  assert.ok(chats.history('alice', projectId, bot.id).turns[0].receivedAt);
  assert.deepEqual(chats.history('bob', projectId, bot.id).turns, []);
  assert.equal(publicChanges, 0);
  assert.doesNotMatch(JSON.stringify(board.list()), /Alice private test|private fixture reply/);
});

test('relay API worker claiming a room task does not acknowledge delivery before a provider response, including refusal', async () => {
  let refuse!: (response: Response) => void;
  const response = new Promise<Response>(resolve => { refuse = resolve; });
  const channels = new AgentChannels(null, { fetch: () => response });
  const api = channels.save({ provider: 'openai-compatible', name: 'API', apiKey: 'test', model: 'test', enabled: true });
  const identity = (id: string) => id;
  const board = new CollaborationBoard(null, () => []);
  const projectId = board.edit('collab.createProject', { name: 'Team' }, identity).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: api.id, enabled: true }, identity);
  board.sendRoomMessage({ projectId, messageId: randomUUID(), text: 'Hello', targetDeviceIds: [api.id] },
    { id: 'alice', name: 'Alice' }, [{ id: api.id, name: api.name, aliases: [] }], identity);
  let done!: () => void;
  const finished = new Promise<void>(resolve => { done = resolve; });
  const runner = new ApiTaskRunner(board, channels, () => {
    if (board.list().projects[0].tasks[0].status === 'failed') done();
  });
  runner.wake();
  const project = () => board.list().projects[0];
  assert.equal(project().tasks[0].status, 'running');
  assert.deepEqual(project().tasks[0].roomProgress?.events, []);
  assert.equal(project().roomMessages![0].receivedAt, undefined);
  refuse(new Response(null, { status: 429 }));
  await finished;
  assert.equal(project().roomMessages![0].receivedAt, undefined);
  await runner.close();
});
