import test from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { get } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { WebSocket } from 'ws';
import { DeviceRegistry } from '../src/server/device-registry.js';
import { decodeNativeOrcaWorkspaces, findNativeOrcaWorkspace } from '../src/server/orca-native-workspaces.js';
import type { OrcaWorktreeTarget } from '../src/server/orca-worktree-target.js';
import { createBridgeServer } from '../src/server/server.js';
import { TeamAccounts } from '../src/server/team-accounts.js';
import { createDeviceAuthProof, createDeviceIdentity, type DeviceIdentity } from '../src/shared/device-auth.js';
import { createConnectorAuthProof } from '../src/shared/auth.js';
import { DEVICE_KEY_AUTH_CONTEXT } from '../src/shared/pairing-auth.js';
import { requireCurrentProtocol } from '../src/shared/protocol-contract.js';

const connectorToken = 'test-connector-credential-only-0000';
const workspace = 'D:/repo/example';
const runtimeOrigin = 'https://orca-runtime.example.test';
const pairingMarker = 'fake-pairing-fixture-marker';
const pairing = 'orca://pair?token=' + pairingMarker;
const webUrl = runtimeOrigin + '/web-index.html#' + new URLSearchParams({ pairing });
const worktree = { path: 'D:/store/worktrees/task-one', base: 'a'.repeat(40), branch: 'aianywhere/task-' + 'b'.repeat(24) };
const request = { projectId: 'project', taskId: 'task', attempt: 2 };

function approve(registry: DeviceRegistry, identity: DeviceIdentity, role: 'client' | 'connector', routeDeviceId?: string) {
  const { requestId } = registry.requestPairing({
    role, routeDeviceId,
    device: { id: identity.id, publicKey: identity.publicKey, signature: '0'.repeat(128), label: 'Test device' },
    address: '127.0.0.1',
  });
  assert.ok(registry.approve(requestId));
}

async function authenticate(socket: WebSocket, identity: DeviceIdentity) {
  const [raw] = await once(socket, 'message');
  const challenge = JSON.parse(String(raw));
  assert.equal(challenge.type, 'auth.challenge');
  const role = 'client';
  const auth = once(socket, 'message');
  socket.send(JSON.stringify({
    type: 'auth.device', role, protocol: requireCurrentProtocol(challenge.protocol),
    device: createDeviceAuthProof(identity, { challenge: challenge.challenge, role, authProof: DEVICE_KEY_AUTH_CONTEXT }, 'Test device'),
  }));
  const [result] = await auth;
  return JSON.parse(String(result));
}

function rpc(socket: WebSocket, action: string, payload: Record<string, unknown> = {}) {
  return new Promise<{ ok: boolean; error?: string; data?: unknown }>((resolve) => {
    const requestId = randomUUID();
    const receive = (raw: Buffer) => {
      const frame = JSON.parse(raw.toString());
      if (frame.type !== 'relay.response' || frame.requestId !== requestId) return;
      socket.off('message', receive);
      resolve(frame);
    };
    socket.on('message', receive);
    socket.send(JSON.stringify({ type: 'relay.request', requestId, action, payload }));
  });
}

async function http(url: string) {
  const incoming = await new Promise<import('node:http').IncomingMessage>((resolve, reject) => get(url, resolve).on('error', reject));
  const body = [];
  for await (const chunk of incoming) body.push(Buffer.from(chunk));
  return { status: incoming.statusCode, csp: incoming.headers['content-security-policy'] ?? '', permissions: incoming.headers['permissions-policy'] ?? '', body: Buffer.concat(body).toString() };
}

test('Orca native runtime binding must match the approved connector and stay on a separate web origin', () => {
  const target: OrcaWorktreeTarget = {
    projectId: 'project', taskId: 'task', deviceId: 'worker', deviceIdentity: 'worker-key', workspace, worktree, platform: 'win32',
  };
  const configured = decodeNativeOrcaWorkspaces([{ deviceIdentity: 'worker-key', workspace, webUrl }]);
  assert.throws(() => findNativeOrcaWorkspace(configured, target, runtimeOrigin), /orca_runtime_same_origin/);
  assert.throws(() => findNativeOrcaWorkspace(configured, { ...target, deviceIdentity: 'other-key' }, 'https://somewhere.example'),
    /orca_runtime_not_configured/);
  assert.throws(() => findNativeOrcaWorkspace(configured, { ...target, workspace: 'D:/repo/another' }, 'https://somewhere.example'),
    /orca_runtime_not_configured/);
});

test('relay grants Orca only to a signed-in owner for the authoritative worktree', { timeout: 15_000 }, async t => {
  const dir = await mkdtemp(join(tmpdir(), 'orca-worktree-relay-'));
  const registryPath = join(dir, 'devices.json');
  const publicDir = join(dir, 'public');
  const owner = createDeviceIdentity(), member = createDeviceIdentity(), worker = createDeviceIdentity();
  const registry = new DeviceRegistry(registryPath);
  approve(registry, owner, 'client');
  approve(registry, member, 'client');
  approve(registry, worker, 'connector', 'worker');
  const accounts = new TeamAccounts(registryPath + '.team.json');
  const ownerSession = await accounts.bootstrap('owner', 'fixture only passphrase', owner.id);
  await accounts.createMember(ownerSession, 'member', 'fixture member passphrase');
  await accounts.login('member', 'fixture member passphrase', member.id);
  await writeFile(registryPath + '.orca-workspaces.json', JSON.stringify([{ deviceIdentity: worker.id, workspace, webUrl }, { deviceIdentity: 'loopback-worker', workspace, webUrl: 'http://127.0.0.1:47685/web-index.html' }]));
  await writeFile(registryPath + '.collab.json', JSON.stringify({
    version: 1,
    projects: [{
      id: 'project', name: 'Fixture', context: '', members: [{ deviceId: 'worker', enabled: true, workspace }], createdAt: 1,
      workspaces: [
        { id: 'named', name: 'Named', routeId: 'worker', createdAt: 1 },
        { id: 'empty', name: 'Empty', routeId: 'worker', createdAt: 2 },
        { id: 'stale', name: 'Old host', routeId: 'worker', createdAt: 3 },
        { id: 'auto', name: 'Auto', createdAt: 4 },
      ],
      publications: [{ id: 'pub', workspaceId: 'named' }],
      tasks: [{ id: 'task', title: 'Worktree', status: 'completed', deviceId: 'worker', workerAttempt: 2, worktree },
        { id: 'scoped-task', title: 'Scoped worktree', publicationId: 'pub', status: 'completed', deviceId: 'worker', workerAttempt: 2, worktree }],
    }, {
      id: 'new-project', name: 'New project', context: '', members: [{ deviceId: 'worker', enabled: true, workspace }], createdAt: 2, tasks: [],
    }, {
      id: 'unbound-project', name: 'Unbound project', context: '', members: [{ deviceId: 'worker', enabled: true, workspace }], createdAt: 3, tasks: [],
    }, {
      id: 'disabled-project', name: 'Disabled worker', context: '', members: [{ deviceId: 'worker', enabled: false, workspace }], createdAt: 4, tasks: [],
    }, {
      id: 'different-checkout', name: 'Different checkout', context: '', members: [{ deviceId: 'worker', enabled: true, workspace: workspace + '-other' }], createdAt: 5, tasks: [],
    }],
    bindings: {
      project: { 'route:worker': worker.id, 'named:host': worker.id, 'empty:host': worker.id, 'stale:host': 'replaced-identity' },
      'new-project': { 'route:worker': worker.id },
      'unbound-project': {},
      'disabled-project': { 'route:worker': worker.id },
      'different-checkout': { 'route:worker': worker.id },
    },
    claims: { task: { deviceIdentity: worker.id }, 'scoped-task': { deviceIdentity: worker.id } },
  }));
  await mkdir(publicDir);
  await writeFile(join(publicDir, 'index.html'), '<!doctype html><title>Test workspace</title>');
  const relay = createBridgeServer({ requireAccount: true, connectorToken, deviceRegistry: registry, publicDir });
  const sockets: WebSocket[] = [];
  t.after(async () => {
    for (const socket of sockets) socket.terminate();
    await relay.close();
    await rm(dir, { recursive: true, force: true });
  });
  const { port } = await relay.listen(0, '127.0.0.1');
  const url = 'ws://127.0.0.1:' + port + '/ws';
  const ownerSocket = new WebSocket(url), memberSocket = new WebSocket(url);
  sockets.push(ownerSocket, memberSocket);
  const [signedOwner, signedMember] = await Promise.all([authenticate(ownerSocket, owner), authenticate(memberSocket, member)]);
  assert.equal(signedOwner.teamAuth.account.role, 'owner');
  assert.equal(signedMember.teamAuth.account.role, 'member');

  const host = new WebSocket(url);
  sockets.push(host);
  const [hello] = await once(host, 'message');
  const challenge = JSON.parse(String(hello));
  const proof = createConnectorAuthProof(connectorToken, challenge.challenge, 'worker');
  const accepted = once(host, 'message');
  host.send(JSON.stringify({ type: 'auth.connector', role: 'connector', deviceId: 'worker', proof,
    protocol: requireCurrentProtocol(challenge.protocol), device: createDeviceAuthProof(worker, {
      challenge: challenge.challenge, role: 'connector', routeDeviceId: 'worker', authProof: proof }, 'Test worker') }));
  assert.equal(JSON.parse(String((await accepted)[0])).type, 'auth.ok');
  const clientScope = { projectId: 'project', clientId: signedOwner.clientId, clientDeviceId: owner.id };
  assert.deepEqual((await rpc(host, 'collab.hostWorkspace', { ...clientScope, path: '/untrusted' })).data, { workspace });
  assert.deepEqual((await rpc(host, 'collab.hostWorkspace', { ...clientScope, workspaceId: 'named' })).data, { workspace });
  assert.equal((await rpc(host, 'collab.hostWorkspace', { ...clientScope, workspaceId: 'stale' })).error, 'workspace_host_unbound');
  assert.equal((await rpc(host, 'collab.hostWorkspace', { ...clientScope, projectId: 'unbound-project' })).error, 'workspace_host_unbound');
  assert.equal((await rpc(host, 'collab.hostWorkspace', { ...clientScope, clientDeviceId: member.id })).error, 'workspace_access_denied');
  assert.equal((await rpc(host, 'collab.hostWorkspace', { ...clientScope, clientId: signedMember.clientId, clientDeviceId: member.id })).error, 'workspace_access_denied');

  const ownerDirectory = await rpc(ownerSocket, 'collab.list', { projectId: request.projectId });
  const memberDirectory = await rpc(memberSocket, 'collab.list', { projectId: request.projectId });
  assert.deepEqual((ownerDirectory.data as {nativeWorkspace?: unknown}).nativeWorkspace,
    { projectId: request.projectId, taskId: request.taskId });
  assert.equal((memberDirectory.data as {nativeWorkspace?: unknown}).nativeWorkspace, undefined);
  assert.ok(!JSON.stringify(ownerDirectory).includes(pairingMarker));
  const action = 'collab.openOrcaWorktree';
  const denied = await rpc(memberSocket, action, request);
  assert.equal(denied.error, 'account_forbidden');
  assert.equal(denied.data, undefined);
  const response = await rpc(ownerSocket, action, { ...request, deviceId: 'other-route', path: 'D:/granted-by-client' });
  assert.equal(response.ok, true, response.error);
  assert.deepEqual(response.data, { webUrl, path: worktree.path, branch: worktree.branch });
  assert.equal((await rpc(ownerSocket, action, { ...request, attempt: 1 })).error, 'orca_worktree_attempt_changed');
  const rootDirectory = await rpc(ownerSocket, 'collab.list', { projectId: 'new-project' });
  assert.deepEqual((rootDirectory.data as {nativeWorkspace?: unknown}).nativeWorkspace, { projectId: 'new-project' });
  assert.ok(!JSON.stringify(rootDirectory).includes(pairingMarker));
  const rootDenied = await rpc(memberSocket, action, { projectId: 'new-project' });
  assert.equal(rootDenied.error, 'account_forbidden');
  assert.equal(rootDenied.data, undefined);
  const rootLaunch = await rpc(ownerSocket, action, { projectId: 'new-project', path: 'D:/caller-controlled' });
  assert.equal(rootLaunch.ok, true, rootLaunch.error);
  assert.deepEqual(rootLaunch.data, { webUrl, path: workspace });
  for (const projectId of ['unbound-project', 'disabled-project', 'different-checkout']) {
    const directory = await rpc(ownerSocket, 'collab.list', { projectId });
    assert.equal((directory.data as {nativeWorkspace?: unknown}).nativeWorkspace, undefined);
    assert.equal((await rpc(ownerSocket, action, { projectId })).error, 'orca_runtime_not_configured');
  }
  assert.equal((await rpc(ownerSocket, action, { projectId: 'new-project', taskId: 'task' })).error, 'collab_task_not_found');
  assert.equal((await rpc(ownerSocket, action, { projectId: 'new-project', attempt: 2 })).error, 'orca_worktree_attempt_changed');
  const scope = { projectId: 'project', workspaceId: 'named' };
  const native = async (workspaceId: string) =>
    ((await rpc(ownerSocket, 'collab.list', { ...scope, workspaceId })).data as { nativeWorkspace?: unknown }).nativeWorkspace;
  assert.deepEqual(await native('named'), { ...scope, taskId: 'scoped-task' });
  assert.deepEqual(await native('empty'), { ...scope, workspaceId: 'empty' });
  assert.deepEqual((await rpc(ownerSocket, action, { ...scope, taskId: 'scoped-task' })).data, response.data);
  assert.deepEqual((await rpc(ownerSocket, action, { ...scope, workspaceId: 'empty' })).data, rootLaunch.data);
  assert.equal((await rpc(ownerSocket, action, { ...scope, taskId: 'task' })).error, 'orca_worktree_unavailable');
  assert.equal((await rpc(ownerSocket, action, { projectId: 'project', taskId: 'scoped-task' })).error, 'orca_worktree_unavailable');
  for (const workspaceId of ['stale', 'auto', 'unknown']) {
    assert.equal(await native(workspaceId), undefined);
    assert.equal((await rpc(ownerSocket, action, { ...scope, workspaceId })).error, 'orca_runtime_not_configured');
  }
  assert.equal((await rpc(memberSocket, action, scope)).error, 'account_forbidden');
  registry.remove('connector', worker.id);
  assert.equal((await rpc(ownerSocket, action, { projectId: 'new-project' })).error, 'orca_runtime_not_configured');
  assert.equal((await rpc(ownerSocket, action, request)).error, 'orca_worktree_connector_changed');

  const base = 'http://127.0.0.1:' + port;
  const [workbench, direct, config, registrySibling] = await Promise.all([
    http(base + '/workspace?project=project'), http(base + '/'), http(base + '/config.js'), http(base + '/devices.json.orca-workspaces.json'),
  ]);
  assert.equal(workbench.status, 200);
  assert.match(workbench.csp, /frame-src 'self' blob: https:\/\/orca-runtime\.example\.test http:\/\/127\.0\.0\.1:47685;/);
  assert.match(workbench.permissions, /loopback-network=\(self "http:\/\/127\.0\.0\.1:47685"\)/);
  assert.doesNotMatch(direct.permissions, /loopback-network/);
  for (const result of [direct, config, registrySibling]) assert.doesNotMatch(result.csp, /orca-runtime\.example\.test/);
  for (const result of [workbench, direct, config, registrySibling]) {
    assert.ok(!result.body.includes(pairingMarker));
    assert.ok(!result.csp.includes(pairingMarker));
  }
});
