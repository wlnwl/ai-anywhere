import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { EventEmitter, once } from 'node:events';
import { readFileSync } from 'node:fs';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test, { type TestContext } from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { WebSocket } from 'ws';
import { CollaborationWorker, type CollaborationRuntime } from '../src/connector/collaboration-worker.js';
import { ManagedActivity } from '../src/connector/managed-activity.js';
import { createBridgeServer } from '../src/server/server.js';
import { createConnectorAuthProof } from '../src/shared/auth.js';
import { createDeviceAuthProof, createDeviceIdentity } from '../src/shared/device-auth.js';
import { requireCurrentProtocol } from '../src/shared/protocol-contract.js';
import { safeSend, type BridgeFrame } from '../src/shared/protocol.js';

const connectorToken = 'a-managed-reconnect-test-only-connector-token';
const caps = { runtimeName: 'codex', managedResume: true, worktrees: true, publicationRead: true, publicationWrite: true };

async function setup(t: TestContext, options: { writable?: boolean; unmanaged?: boolean; grace?: number } = {}) {
  const root = await mkdtemp(join(tmpdir(), 'anywhere-managed-reconnect-'));
  const path = join(root, 'registry.json');
  const identity = createDeviceIdentity();
  const boardPath = path + '.collab.json';
  const deviceId = 'pc-codex';
  const task = { id: 'task', roomMessageId: 'message', title: 'Check', instructions: 'Check', targetDeviceId: deviceId,
    workspaceEdits: !!options.writable, worktreeMode: options.writable ? 'required' : 'off', fileIds: [], deviceId: null, result: '', status: 'queued',
    createdAt: 1, updatedAt: 1, ...(!options.unmanaged && { roomManaged: { phase: options.writable ? 'work' : 'summary', attempt: 1, workspace: root } }) };
  await writeFile(boardPath, JSON.stringify({ version: 1, claims: {}, bindings: { project: { ['route:' + deviceId]: identity.id } },
    projects: [{ id: 'project', name: 'Example', context: '', members: [{ deviceId, enabled: true, workspace: root }],
      coordinatorRoom: { template: 'three-provinces', managed: true, managedWorkspace: root },
      roomMessages: [{ id: 'message', targetDeviceIds: [deviceId], text: 'Check', authorName: 'Owner', createdAt: 1 }], tasks: [task] }] }));
  const create = () => createBridgeServer({ connectorToken, deviceRegistryPath: path, managedReconnectGraceMs: options.grace });
  let relay = create();
  let endpoint = await relay.listen(0);
  t.after(async () => { await relay.close(); await rm(root, { recursive: true, force: true }); });
  async function connect(route = deviceId, key = identity) {
    if (!relay.deviceRegistry.isApproved('connector', key)) {
      const request = relay.deviceRegistry.requestPairing({ role: 'connector', routeDeviceId: route, address: '127.0.0.1',
        device: { id: key.id, publicKey: key.publicKey, signature: '0'.repeat(128), label: route } });
      relay.deviceRegistry.approve(request.requestId);
    }
    const socket = new WebSocket('ws://127.0.0.1:' + endpoint.port + '/ws');
    const { challenge, protocol } = JSON.parse(String((await once(socket, 'message'))[0]));
    const proof = createConnectorAuthProof(connectorToken, challenge, route);
    const device = createDeviceAuthProof(key, { challenge, role: 'connector', routeDeviceId: route, authProof: proof }, route);
    socket.send(JSON.stringify({ type: 'auth.connector', deviceId: route, role: 'connector', proof, device, protocol: requireCurrentProtocol(protocol) }));
    assert.equal(JSON.parse(String((await once(socket, 'message'))[0])).type, 'auth.ok');
    return socket;
  }
  async function restart() {
    await relay.close();
    relay = create();
    endpoint = await relay.listen(0);
  }
  function state() { return JSON.parse(readFileSync(boardPath, 'utf8')).projects[0].tasks[0]; }
  async function waitForStatus(status: string) {
    for (let i = 0; i < 200; i++) {
      const current = state();
      if (current.status === status) return current;
      await delay(10);
    }
    assert.fail('task did not reach ' + status);
  }
  return { connect, restart, state, waitForStatus, root };
}

async function rpc(socket: WebSocket, action: string, payload: BridgeFrame) {
  const requestId = randomUUID();
  socket.send(JSON.stringify({ type: 'relay.request', requestId, action, payload }));
  for (;;) {
    const response = JSON.parse(String((await once(socket, 'message'))[0]));
    if (response.requestId === requestId) return response;
  }
}

test('managed lease survives a relay restart, fences other routes and handles a lost finish acknowledgement', { timeout: 45_000 }, async t => {
  const { connect, restart, state } = await setup(t);
  const original = await connect();
  assert.equal((await rpc(original, 'collab.claim', { runtimeName: 'codex' })).data.assignment, null);
  const { assignment } = (await rpc(original, 'collab.claim', caps)).data;
  assert.equal(assignment.roomToolApprovals, undefined);
  assert.ok(assignment.task.roomManaged.deadline > Date.now(), 'legacy queued round receives a new deadline');
  const scope = { projectId: 'project', taskId: 'task', claimId: assignment.claimId };
  await restart();
  assert.ok(state().roomManaged.reconnectingAt);
  assert.equal(state().roomManaged.deadline, assignment.task.roomManaged.deadline, 'restarts must not extend the grant');
  const wrongRoute = await connect('other', createDeviceIdentity());
  assert.equal((await rpc(wrongRoute, 'collab.resumeManaged', { ...caps, ...scope })).error, 'collab_claim_mismatch');
  const resumed = await connect();
  assert.equal((await rpc(resumed, 'collab.claim', caps)).data.assignment, null);
  assert.equal((await rpc(resumed, 'collab.resumeManaged', { ...caps, ...scope, claimId: 'wrong' })).error, 'collab_claim_mismatch');
  const finish = { ...scope, result: 'one answer', status: 'completed' };
  assert.equal((await rpc(resumed, 'collab.finish', finish)).error, 'collab_claim_mismatch');
  assert.equal((await rpc(resumed, 'collab.resumeManaged', { ...caps, ...scope })).data.state, 'running');
  assert.equal(state().roomManaged.reconnectingAt, undefined);
  assert.equal((await rpc(resumed, 'collab.roomMilestone', { ...scope, kind: 'started' })).ok, true);
  assert.equal((await rpc(resumed, 'collab.finish', finish)).ok, true);
  resumed.terminate();
  const retry = await connect();
  assert.equal((await rpc(retry, 'collab.resumeManaged', { ...caps, ...scope })).data.state, 'finished');
  assert.equal((await rpc(retry, 'collab.finish', finish)).ok, true);
  assert.equal((await rpc(retry, 'collab.finish', { ...finish, result: 'different' })).ok, false);
  assert.equal(state().result, 'one answer');
  assert.equal((await rpc(retry, 'collab.claim', caps)).data.assignment, null);
});

test('expired managed read-only work gets one new claim, while the expired claim stays fenced', { timeout: 45_000 }, async t => {
  const { connect, waitForStatus } = await setup(t, { grace: 30 });
  const first = await connect();
  const original = (await rpc(first, 'collab.claim', caps)).data.assignment;
  first.terminate();
  const queued = await waitForStatus('queued');
  assert.equal(queued.roomManaged.reconnectAttempts, 1);
  const second = await connect();
  const next = (await rpc(second, 'collab.claim', caps)).data.assignment;
  assert.notEqual(next.claimId, original.claimId);
  assert.equal((await rpc(second, 'collab.resumeManaged', { ...caps, projectId: 'project', taskId: 'task',
    claimId: original.claimId })).error, 'collab_claim_mismatch');
  second.terminate();
  assert.equal((await waitForStatus('failed')).roomManaged.reconnectAttempts, 1);
});

for (const opts of [{ writable: true }, { unmanaged: true }]) {
  test('no automatic replay for ' + (opts.writable ? 'writes after lease expiry' : 'ordinary room tasks'), { timeout: 45_000 }, async t => {
    const { connect, waitForStatus } = await setup(t, { ...opts, grace: opts.writable ? 30 : 60_000 });
    const first = await connect();
    const { assignment } = (await rpc(first, 'collab.claim', caps)).data;
    assert.ok(assignment);
    first.terminate();
    const failed = await waitForStatus('failed');
    assert.match(failed.result, /disconnected/);
    assert.equal(failed.roomManaged?.reconnectingAt, undefined);
    assert.equal((await rpc(await connect(), 'collab.claim', caps)).data.assignment, null);
  });
}

class Runtime extends EventEmitter implements CollaborationRuntime {
  turns = 0;
  closed = false;
  stopped = false;
  private requestId?: string;
  async ensureStarted() {}
  async startTurn(options: BridgeFrame) {
    this.turns++;
    this.requestId = options.requestId;
    this.emit('turn-event', { requestId: this.requestId, event: 'turn.started', payload: { threadId: 'thread' } });
    this.emit('started');
    return { threadId: 'thread' };
  }
  finish() {
    for (const event of ['turn.final', 'turn.ended']) {
      this.emit('turn-event', { requestId: this.requestId, event, payload: { threadId: 'thread', text: 'complete', reason: 'completed' } });
    }
  }
  async respondApproval(): Promise<never> { throw new Error('unexpected approval'); }
  async readTurnDiff() { return { threadId: 'thread', turnId: 'turn', content: '', truncated: false, size: 0 }; }
  async stopTurn() { this.stopped = true; return { stopped: true }; }
  async close() { this.closed = true; }
}

test('worker keeps one simulated turn through offline completion, interrupted rebind and lost result ACK', { timeout: 45_000 }, async t => {
  const { root, connect, state } = await setup(t);
  const runtime = new Runtime();
  const first = await connect();
  const sends: BridgeFrame[] = [];
  const sender = (socket: WebSocket, dropFinish = false) => {
    let finishId: string | undefined;
    socket.on('message', raw => {
      const frame = JSON.parse(String(raw));
      if (finishId && frame.requestId === finishId) {
        if (dropFinish) { socket.terminate(); return; }
        worker.accept(frame);
        worker.close();
      } else worker.accept(frame);
    });
    return (frame: BridgeFrame) => {
      sends.push(frame);
      if (frame.action === 'collab.finish') finishId = frame.requestId;
      return safeSend(socket, frame);
    };
  };
  const worker = new CollaborationWorker({ allowedRoots: [root], collaborationRoots: [root], runtimeName: 'codex',
    isBusy: () => false, createRuntime: () => runtime, send: sender(first) });
  t.after(() => worker.close());
  const run = worker.run();
  await once(runtime, 'started');
  first.terminate();
  assert.ok(worker.disconnect());
  runtime.finish();
  await delay(30);
  assert.equal(sends.filter(item => item.action === 'collab.finish').length, 0);
  assert.ok(worker.reconnect(() => true));
  assert.ok(worker.disconnect());
  const second = await connect();
  assert.ok(worker.reconnect(sender(second, true)));
  await once(second, 'close');
  assert.ok(worker.disconnect());
  assert.equal(state().status, 'completed');
  assert.ok(worker.reconnect(sender(await connect())));
  await run;
  assert.equal(runtime.turns, 1);
  assert.equal(sends.filter(item => item.action === 'collab.claim').length, 1);
  const finishes = sends.filter(item => item.action === 'collab.finish');
  assert.equal(finishes.length, 2);
  assert.deepEqual(finishes[0], finishes[1]);
  assert.equal(state().result, 'complete');
  assert.equal(state().roomProgress.events.filter((row: BridgeFrame) => row.kind === 'started').length, 1);
  assert.ok(runtime.closed && !runtime.stopped);
});

test('a rejected rebind stops a running local turn without publishing or requesting another job', { timeout: 45_000 }, async t => {
  const { root, connect } = await setup(t);
  const runtime = new Runtime();
  const first = await connect();
  const actions: string[] = [];
  const worker = new CollaborationWorker({ allowedRoots: [root], collaborationRoots: [root], runtimeName: 'codex',
    isBusy: () => false, createRuntime: () => runtime,
    send(frame) { actions.push(frame.action); return safeSend(first, frame); } });
  first.on('message', raw => worker.accept(JSON.parse(String(raw))));
  t.after(() => worker.close());
  const run = worker.run();
  await once(runtime, 'started');
  first.terminate();
  assert.ok(worker.disconnect());
  assert.ok(worker.reconnect(frame => {
    actions.push(frame.action);
    queueMicrotask(() => worker.accept({ type: 'relay.response', requestId: frame.requestId, ok: false, error: 'collab_claim_mismatch' }));
    return true;
  }));
  await run;
  assert.equal(runtime.turns, 1);
  assert.ok(runtime.closed && runtime.stopped);
  assert.deepEqual(actions.filter(action => action !== 'collab.roomMilestone'), ['collab.claim', 'collab.resumeManaged']);
});

test('managed read timeout requires two quiet windows and never interrupts tools, approvals or live progress', t => {
  t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: Date.now() });
  const step = 4 * 60_000;
  const task = new ManagedActivity(async () => {});
  const signal = task.watchRead(new AbortController().signal);
  t.mock.timers.tick(step);
  assert.equal(signal.aborted, false);
  task.publicSummary('检查中');
  t.mock.timers.tick(step);
  assert.equal(signal.aborted, false);
  task.updateProgress({ changedFiles: 2 });
  task.mark('reply');
  t.mock.timers.tick(step);
  assert.equal(signal.aborted, false);
  task.tool('test');
  t.mock.timers.tick(3 * step);
  task.mark('reply');
  t.mock.timers.tick(3 * step);
  assert.equal(signal.aborted, false, 'writing a message does not release a running tool');
  task.toolDone();
  t.mock.timers.tick(step);
  assert.equal(signal.aborted, false);
  t.mock.timers.tick(step);
  assert.equal(signal.aborted, true);
  task.close();
  const approval = new ManagedActivity(async () => {});
  const waiting = approval.watchRead(new AbortController().signal);
  approval.deny();
  t.mock.timers.tick(3 * step);
  assert.equal(waiting.aborted, false);
  approval.close();
});

test('an AGY first-response guard respects opaque tool activity and the round deadline', t => {
  t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: Date.now() });
  const round = new AbortController();
  const task = new ManagedActivity(async () => {});
  const signal = task.watchRead(round.signal, true);
  task.mark('reply');
  t.mock.timers.tick(10 * 60_000);
  assert.equal(signal.aborted, false, 'AGY reported activity and may now be busy with a tool');
  round.abort();
  assert.ok(signal.aborted);
  assert.equal(task.stalledRead, false, 'round deadline is not a retry signal');
  task.close();
});

for (const confirmed of [true, false]) {
  test('a silent managed read reports a ' + (confirmed ? 'confirmed stop' : 'manual check without stop confirmation'), { timeout: 10_000 }, async t => {
    const root = await mkdtemp(join(tmpdir(), 'aia-quiet-read-'));
    t.after(() => rm(root, { recursive: true, force: true }));
    const runtime = new class extends Runtime {
      async closeForHandoff() { await this.close(); return confirmed; }
    }();
    const assignment = {
      projectId: 'project', projectName: 'Test', workspace: root, context: '', previousResults: [], files: [],
      claimId: 'claim', managedControl: { remainingMs: 720_000, preserveWork: false },
      task: { id: 'read', roomMessageId: 'post', targetDeviceId: 'test', instructions: 'Read', workspaceEdits: false,
        worktreeMode: 'off', roomManaged: { phase: 'office', attempt: 1 } },
    };
    let receipt: BridgeFrame | undefined;
    const worker: CollaborationWorker = new CollaborationWorker({
      runtimeName: 'codex', isBusy: () => false, allowedRoots: [root], collaborationRoots: [root], createRuntime: () => runtime,
      send(frame) {
        queueMicrotask(() => {
          worker.accept({ type: 'relay.response', ok: true, requestId: frame.requestId,
            data: frame.action === 'collab.claim' ? { assignment } : { ok: true } });
          if (frame.action === 'collab.finish') { receipt = frame.payload; worker.close(); }
        });
        return true;
      },
    });
    t.after(() => worker.close());
    t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: Date.now() });
    const pending = worker.run();
    await once(runtime, 'started');
    t.mock.timers.tick(8 * 60_000);
    await pending;
    assert.equal(runtime.stopped, true);
    assert.equal(runtime.closed, true);
    assert.equal(receipt?.status, 'failed');
    assert.equal(receipt?.result, confirmed ? 'collab_managed_read_stalled' : 'collab_managed_stop_unconfirmed');
    assert.equal(receipt?.writerStopped, undefined);
  });
}
