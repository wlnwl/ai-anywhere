import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { EventEmitter, once } from 'node:events';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { WebSocket } from 'ws';
import { CollaborationWorker } from '../src/connector/collaboration-worker.js';
import { createBridgeServer } from '../src/server/server.js';
import { createConnectorAuthProof } from '../src/shared/auth.js';
import type { CollabAssignment, CollabProject } from '../src/shared/collaboration.js';
import { createDeviceAuthProof, createDeviceIdentity } from '../src/shared/device-auth.js';
import { managedWorkInRound } from '../src/shared/managed-policy.js';
import { DEVICE_KEY_AUTH_CONTEXT } from '../src/shared/pairing-auth.js';
import { requireCurrentProtocol } from '../src/shared/protocol-contract.js';
import { safeSend, type BridgeFrame } from '../src/shared/protocol.js';

async function rpc(socket: WebSocket, action: string, payload = {}) {
  const requestId = randomUUID();
  const reply = new Promise<BridgeFrame>(resolve => {
    function receive(bytes: Buffer) {
      const frame = JSON.parse(String(bytes));
      if (frame.requestId !== requestId) return;
      socket.off('message', receive);
      resolve(frame);
    }
    socket.on('message', receive);
  });
  assert.ok(safeSend(socket, { type: 'relay.request', action, requestId, payload }));
  const response = await reply;
  assert.equal(response.ok, true, action + ' ' + response.error);
  return response.data;
}

test('a managed post completes after the owner disconnects, a failed read, a lost writer ACK and targeted repair', { timeout: 90_000 }, async t => {
  const dir = await realpath(await mkdtemp(join(tmpdir(), 'aia-court-')));
  const root = join(dir, 'repo');
  const connectorToken = randomUUID();
  const relay = createBridgeServer({ connectorToken, requireAccount: true, deviceRegistryPath: join(dir, 'registry.json') });
  t.after(async () => {
    await relay.close();
    await rm(dir, { recursive: true, force: true, maxRetries: 5 });
  });
  await mkdir(root);
  const git = (...args: string[]) => execFileSync('git', ['-c', 'core.hooksPath=/dev/null', ...args],
    { cwd: root, encoding: 'utf8', windowsHide: true }).trim();
  git('init', '--quiet');
  git('config', 'core.autocrlf', 'false');
  await writeFile(join(root, 'result.txt'), 'baseline\n');
  await writeFile(join(root, 'repair.test.cjs'),
    "require('node:assert/strict').equal(require('node:fs').readFileSync('result.txt', 'utf8'), 'ready\\n');\n");
  git('add', '.');
  git('-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.test', 'commit', '-qm', 'baseline', '--no-gpg-sign');
  const base = git('rev-parse', 'HEAD');
  await writeFile(join(root, 'result.txt'), 'private draft\n');

  const { port } = await relay.listen(0, '127.0.0.1');
  const origin = 'http://127.0.0.1:' + port;
  const url = 'ws://127.0.0.1:' + port + '/ws';
  const identities = { owner: createDeviceIdentity(), office: createDeviceIdentity(), works: createDeviceIdentity() };
  async function connect(name: keyof typeof identities) {
    const identity = identities[name];
    const role = name === 'owner' ? 'client' : 'connector';
    const routeDeviceId = role === 'connector' ? name : undefined;
    if (!relay.deviceRegistry.isApproved(role, identity)) {
      const pending = relay.deviceRegistry.requestPairing({ role, routeDeviceId, address: '127.0.0.1',
        device: { id: identity.id, publicKey: identity.publicKey, signature: '0'.repeat(128), label: name } });
      relay.deviceRegistry.approve(pending.requestId);
    }
    const socket = new WebSocket(url);
    const hello = JSON.parse(String((await once(socket, 'message'))[0]));
    const proof = routeDeviceId ? createConnectorAuthProof(connectorToken, hello.challenge, routeDeviceId) : DEVICE_KEY_AUTH_CONTEXT;
    const device = createDeviceAuthProof(identity, { role, challenge: hello.challenge, routeDeviceId, authProof: proof }, name);
    socket.send(JSON.stringify({ type: routeDeviceId ? 'auth.connector' : 'auth.device', role, device,
      ...(routeDeviceId && { deviceId: routeDeviceId, proof }), protocol: requireCurrentProtocol(hello.protocol) }));
    assert.equal(JSON.parse(String((await once(socket, 'message'))[0])).type, 'auth.ok');
    return socket;
  }
  const bootstrap = await connect('owner');
  await rpc(bootstrap, 'team.bootstrap', { username: 'owner', password: randomUUID() });
  bootstrap.close();
  const owner = await connect('owner');
  const office = await connect('office');
  let writer = await connect('works');
  const read = { runtimeName: 'antigravity', managedResume: true, managedControl: true, publicationRead: true };
  await rpc(office, 'collab.claim', read);
  await rpc(writer, 'collab.claim', { ...read, runtimeName: 'codex', worktrees: true, publicationWrite: true });
  const { project } = await rpc(owner, 'collab.createProject', { name: '交付验收', roomTemplate: 'three-provinces',
    coordinatorRouteId: 'office', workerRouteIds: [...Array(7).fill('office'), 'works'],
    workspacesByRoute: { office: root, works: root } });
  const projectId = project.id, messageId = randomUUID();
  await rpc(owner, 'collab.configureCoordinator', { projectId, coordinatorId: project.coordinatorId, managed: true, managedWorkspace: root });
  await rpc(owner, 'collab.room.send', { projectId, messageId, managed: true,
    text: '【改动】将 result.txt 改为 ready，交付 TXT 文件和测试报告。\nnode --test repair.test.cjs' });
  owner.close();
  await once(owner, 'close');

  // The role replies are scripted. Scheduling and all decisions about repairing,
  // accepting, and publishing must come from the relay while the owner is away.
  async function reply(stage: string, result: string, status: 'completed' | 'failed' = 'completed') {
    const assignment: CollabAssignment = (await rpc(office, 'collab.claim', read)).assignment;
    assert.ok(assignment, 'expected ' + stage);
    const { task, claimId } = assignment;
    assert.equal(task.roomCourtStage ?? task.roomManaged?.phase, stage);
    assert.equal(task.workspaceEdits, false);
    await rpc(office, 'collab.finish', { projectId, taskId: task.id, claimId, status, result });
    return assignment;
  }
  await reply('draft', '草拟实现与测试计划');
  const failedReview = await reply('review', 'collab_agy_publication_network_error', 'failed');
  const review = await reply('review', '准行\n范围明确');
  assert.equal(review.task.id, failedReview.task.id);
  assert.notEqual(review.claimId, failedReview.claimId);
  assert.equal(review.task.roomManaged?.reconnectAttempts, 1);
  await reply('dispatch', '@工部 【改动】修改并验证 result.txt，交付 TXT 和测试报告\n@兵部 检查验收要求');
  const independent = await reply('work', '预期文件内容为 ready');
  assert.equal((await rpc(office, 'collab.claim', read)).assignment, null);

  const writes: string[] = [];
  const exits: number[] = [];
  let finishReplays = 0;
  async function implement(attempt: 1 | 2, dropAck = false) {
    const reports: BridgeFrame[] = [];
    const commands: string[] = [];
    const lost = Promise.withResolvers<void>();
    const send = (frame: BridgeFrame) => {
      commands.push(frame.action);
      if (frame.action === 'collab.finish') reports.push(frame);
      return safeSend(writer, frame);
    };
    const worker = new CollaborationWorker({
      allowedRoots: [root], collaborationRoots: [root], worktreeStore: join(dir, 'trees'), relayUrl: url,
      runtimeName: 'codex', collaborationPermissionMode: 'full', isBusy: () => false, send,
      createRuntime(cwd) {
        assert.notEqual(cwd, root);
        assert.ok(!writes.includes(cwd));
        writes.push(cwd);
        return new class extends EventEmitter {
          async ensureStarted() {}
          async startTurn(options: BridgeFrame) {
            const emit = (event: string, payload = {}) => this.emit('turn-event',
              { requestId: options.requestId, event, payload: { threadId: 'thread', turnId: 'turn', ...payload } });
            emit('turn.started');
            const path = join(cwd, 'result.txt');
            assert.equal(await readFile(path, 'utf8'), attempt === 1 ? 'baseline\n' : 'broken\n');
            await writeFile(path, attempt === 1 ? 'broken\n' : 'ready\n');
            emit('tool.started', { runningCheck: true });
            const result = spawnSync(process.execPath, ['--test', 'repair.test.cjs'],
              { cwd, windowsHide: true, env: { ...process.env, NODE_TEST_CONTEXT: undefined } });
            assert.equal(result.status, attempt === 1 ? 1 : 0);
            exits.push(result.status);
            emit('tool.completed', { testEvidence: { command: 'node --test repair.test.cjs', exitCode: result.status } });
            if (attempt === 2) await writeFile(join(cwd, '.aianywhere-evidence', 'result.txt'), await readFile(path));
            emit('turn.final', { text: '已执行回归测试' });
            emit('turn.ended', { reason: 'completed' });
            return { threadId: 'thread' };
          }
          async readTurnDiff(): Promise<never> { throw new Error('unexpected diff'); }
          async respondApproval(): Promise<never> { throw new Error('unexpected approval'); }
          async stopTurn() { return { stopped: true }; }
          async close() {}
        }();
      },
    });
    t.after(() => worker.close());
    const receive = (bytes: Buffer) => {
      const response = JSON.parse(String(bytes));
      const finished = reports.length && response.requestId === reports.at(-1)!.requestId;
      if (finished && dropAck && reports.length === 1 && response.ok) {
        lost.resolve();
        return;
      }
      worker.accept(response);
      if (finished) worker.close();
    };
    writer.on('message', receive);
    try {
      const running = worker.run();
      if (dropAck) {
        await Promise.race([lost.promise, running.then(() => assert.fail('expected completed write'))]);
        assert.ok(worker.disconnect());
        writer.terminate();
        writer = await connect('works');
        writer.on('message', receive);
        assert.ok(worker.reconnect(send));
      }
      await running;
    } finally {
      writer.off('message', receive);
      worker.close();
    }
    assert.equal(reports.length, dropAck ? 2 : 1);
    assert.equal(reports[0].payload.status, 'completed', reports[0].payload.result);
    assert.equal(commands.filter(action => action === 'collab.claim').length, 1);
    assert.equal(commands.filter(action => action === 'collab.resumeManaged').length, dropAck ? 1 : 0);
    assert.deepEqual(reports.at(-1), reports[0]);
    finishReplays += reports.length - 1;
  }
  await implement(1);
  await reply('acceptance', '验收通过\n误报，实际测试仍失败');
  assert.equal((await rpc(office, 'collab.claim', read)).assignment, null, 'failed check must block summary');
  await implement(2, true);
  const accepted = await reply('acceptance', '验收通过\n测试和结果均已核实');
  assert.deepEqual(accepted.task.roomManaged?.retainedWorkIds, [independent.task.id]);
  const summary = await reply('summary', '已修复并交付');
  assert.equal(summary.task.roomManaged?.verdict, 'passed');
  assert.ok(summary.task.roomManaged.checklist?.every(item => item.status === 'passed'));
  assert.equal((await rpc(office, 'collab.claim', read)).assignment, null);
  assert.deepEqual(exits, [1, 0]);
  assert.equal(writes.length, 2);

  const phone = await connect('owner');
  const done: CollabProject = (await rpc(phone, 'collab.list', { projectId })).projects[0];
  assert.deepEqual(done.roomMessages?.map(msg => msg.id), [messageId]);
  assert.equal(done.tasks.length, 9);
  assert.ok(done.tasks.every(task => task.roomMessageId === messageId && task.status === 'completed' && !task.approval));
  assert.equal(done.tasks.at(-1)?.result, '已修复并交付');
  const { workers } = managedWorkInRound(done.tasks);
  assert.equal(workers.length, 2);
  const work = workers.find(task => task.workspaceEdits)!;
  assert.equal(work.roomManaged?.attempt, 2);
  assert.equal(work.roomManaged.failureKind, 'tests');
  assert.equal(work.worktree?.base, base);
  const { content } = await rpc(phone, 'collab.taskPatch', { projectId, taskId: work.id });
  assert.equal(createHash('sha256').update(content).digest('hex'), work.worktreePatchHash);
  assert.match(content, /-baseline\n\+ready/);
  assert.doesNotMatch(content, /private draft|\.aianywhere-evidence/);
  assert.deepEqual(work.publicationArtifacts?.map(file => file.name).sort(), ['result.txt', 'test-report.md']);
  const grant = await rpc(phone, 'collab.roomAttachmentGrant', { projectId });
  for (const file of work.publicationArtifacts!) {
    const link = origin + grant.url + '/' + file.id;
    assert.equal((await fetch(link)).status, 401);
    const download = await fetch(link, { headers: { Authorization: 'Bearer ' + grant.token } });
    assert.equal(download.status, 200);
    const bytes = Buffer.from(await download.arrayBuffer());
    assert.equal(createHash('sha256').update(bytes).digest('hex'), file.sha256);
    if (file.name === 'result.txt') assert.equal(bytes.toString(), 'ready\n');
    else assert.match(bytes.toString(), /node --test repair\.test\.cjs.*0/);
  }
  assert.equal(git('rev-parse', 'HEAD'), base);
  assert.equal(await readFile(join(root, 'result.txt'), 'utf8'), 'private draft\n');
  t.diagnostic(JSON.stringify({
    posts: done.roomMessages!.length, phases: done.tasks.map(task => task.roomCourtStage ?? task.roomManaged?.phase),
    readRetries: review.task.roomManaged.reconnectAttempts, writeTurns: writes.length, finishReplays, exits,
    verdict: summary.task.roomManaged.verdict, patch: work.worktreePatchHash,
    downloads: work.publicationArtifacts!.map(({ name, sha256, size }) => ({ name, sha256, size })),
  }));
});
