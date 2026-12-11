import assert from 'node:assert/strict';
import { createPublicKey, randomUUID, verify } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { setImmediate } from 'node:timers/promises';
import { WebSocket } from 'ws';
import { ProjectAlerts, pushEndpoint } from '../src/server/project-alerts.js';
import { createBridgeServer } from '../src/server/server.js';
import type { TeamSession } from '../src/server/team-accounts.js';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';
import { createDeviceAuthProof, createDeviceIdentity, type DeviceIdentity } from '../src/shared/device-auth.js';
import { DEVICE_KEY_AUTH_CONTEXT } from '../src/shared/pairing-auth.js';
import { requireCurrentProtocol } from '../src/shared/protocol-contract.js';

const actor: TeamSession = { accountId: 'user', username: 'test-owner', role: 'owner', deviceId: 'phone', bindingId: 'bound' };
const endpoint = 'https://fcm.googleapis.com/fcm/send/fixture-only';
const work: CollabTask = { id: 'run', title: 'private title', instructions: 'private input', targetDeviceId: 'pc',
  status: 'completed', fileIds: [], deviceId: 'pc', result: 'private report', createdAt: 1, updatedAt: 2 };
const project: CollabProject = { id: 'private-id', name: 'private project', context: '', members: [], createdAt: 1, tasks: [work] };
const counts = { completed: 0, failed: 0, input: 0, approval: 0 };
const bearer = (token: string) => ({ Authorization: 'Bearer ' + token });

test('project alert push sends a provider-bound signed VAPID wakeup with no message and removes expired subscriptions', async () => {
  const calls: { url: string; init?: RequestInit }[] = [];
  const provider: typeof fetch = async (url, init) => {
    calls.push({url: String(url), init});
    return new Response(null, {status: calls.length === 1 ? 201 : 410});
  };
  const service = new ProjectAlerts(null, [], () => true, provider);
  const list = () => service.handle(actor, 'web-key', 'collab.alertList', {});
  const key = list().publicKey;
  assert.ok(key);
  assert.throws(() => pushEndpoint('http://fcm.googleapis.com/fcm/send/example'), /endpoint_invalid/);
  assert.throws(() => pushEndpoint('https://example.test/notifications'), /endpoint_invalid/);
  service.handle(actor, 'web-key', 'collab.alertRegister', { endpoint });
  assert.throws(() => service.handle({...actor, deviceId: 'other'}, 'other-key', 'collab.alertRegister', {endpoint}), /endpoint_in_use/);
  assert.equal(list().subscribed, true);
  const before = Math.floor(Date.now() / 1000);
  service.update([project]);
  service.update([project]);
  await setImmediate();
  assert.equal(calls.length, 1);
  const [{ url, init }] = calls;
  assert.equal(url, endpoint);
  assert.equal(init?.method, 'POST');
  assert.equal(init?.body, undefined);
  assert.equal(init?.redirect, 'error');
  const headers = new Headers(init?.headers);
  assert.equal(headers.get('TTL'), '86400');
  assert.equal(headers.get('Topic'), 'aia-project');
  const match = /^vapid t=([^.]+)\.([^.]+)\.([\w-]+), k=([\w-]+)$/.exec(headers.get('Authorization') || '');
  assert.ok(match);
  const [,header,body,signature,publicKey] = match;
  assert.equal(publicKey, key);
  const raw = Buffer.from(publicKey, 'base64url');
  assert.equal(raw.length, 65);
  assert.equal(raw[0], 4);
  const decoded = (value: string) => JSON.parse(Buffer.from(value, 'base64url').toString());
  assert.deepEqual(decoded(header), {typ:'JWT', alg:'ES256'});
  const {exp, ...claims} = decoded(body);
  assert.deepEqual(claims, {aud: new URL(endpoint).origin, sub: 'https://github.com/wlnwl/ai-anywhere'});
  assert.ok(exp >= before + 3600 && exp <= Math.floor(Date.now() / 1000) + 3600);
  const pub = createPublicKey({format:'jwk', key:{kty:'EC', crv:'P-256', x:raw.subarray(1,33).toString('base64url'),
    y:raw.subarray(33).toString('base64url')}});
  assert.ok(verify('sha256', Buffer.from(header + '.' + body), {key:pub,dsaEncoding:'ieee-p1363'}, Buffer.from(signature,'base64url')));
  service.update([{...project,tasks:[{...work,status:'failed'}]}]);
  await setImmediate();
  assert.equal(calls.length, 2);
  assert.equal(list().subscribed, false);
  service.update([project]);
  assert.equal(calls.length, 2);
  assert.equal(list().seq, 3);
});

test('project alert long poll authenticates each request and wakeup, with counts only and no duplicate alert', {timeout: 15000}, async t => {
  let enabled = true;
  const service = new ProjectAlerts(null, [], (current, key) => enabled && current.bindingId === actor.bindingId && key === 'key');
  const relay = createServer((req, res) => service.poll(req,res));
  t.after(() => { service.close(); relay.closeAllConnections(); relay.close(); });
  relay.listen(0, '127.0.0.1');
  await once(relay, 'listening');
  const address = relay.address();
  assert.ok(address && typeof address !== 'string');
  const url = 'http://127.0.0.1:' + address.port + '/api/task-alerts';
  const register = () => {
    const token = service.handle(actor, 'key', 'collab.alertRegister', {}).token;
    assert.ok(token);
    return token;
  };
  const token = register();
  const headers = bearer(token);
  assert.equal((await fetch(url)).status, 401);
  assert.equal((await fetch(url, {headers:bearer('a'.repeat(43))})).status,401);
  assert.equal((await fetch(url, {headers,method:'POST'})).status,401);
  assert.equal((await fetch(url+'?since=-1', {headers})).status,400);
  assert.deepEqual(await (await fetch(url,{headers})).json(),{seq:0,counts});
  const ready = once(relay,'request');
  const waiting = fetch(url+'?wait=1&since=0',{headers});
  await ready;
  const state: CollabProject = {...project, tasks: [
    work, {...work,id:'approval',status:'running',approval:{id:'q',decision:null,summary:'private action'}},
    {...work,id:'input',status:'queued',decisionGate:{createdBy:'owner'}},
    {...work,id:'summary',roomManaged:{phase:'summary',attempt:2,verdict:'blocked'}},
    {...work,id:'internal',roomManaged:{phase:'work',attempt:1}},
  ]};
  service.update([state]);
  service.update([state]);
  const response = await waiting;
  assert.equal(response.status, 200);
  assert.match(response.headers.get('cache-control')!, /no-store/);
  assert.deepEqual(await response.json(),{seq:4,counts:{approval:1,input:1,completed:1,failed:1}});
  assert.deepEqual(await (await fetch(url+'?since=4',{headers})).json(),{seq:4,counts});
  const rotated = register();
  assert.equal((await fetch(url,{headers})).status,401);
  const bound = once(relay,'request');
  const pending = fetch(url+'?wait=1&since=4',{headers:bearer(rotated)});
  await bound;
  service.handle(actor,'key','collab.alertDisable',{});
  assert.equal((await pending).status,401);
  const active = register();
  enabled = false;
  assert.equal((await fetch(url,{headers:bearer(active)})).status,401);
  assert.throws(() => service.handle(actor,'key','collab.alertList',{}), /account_forbidden/);
});

test('push outage persists catch-up records, retains VAPID key across restart and prunes removed projects', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'anywhere-project-alerts-'));
  t.after(() => rm(dir,{force:true,recursive:true}));
  const path = join(dir,'alerts.json');
  let attempts = 0;
  const offline: typeof fetch = async () => { attempts++; throw Error('offline'); };
  const service = new ProjectAlerts(path,[],() => true,offline);
  const token = service.handle(actor, 'key','collab.alertRegister',{}).token;
  assert.ok(token);
  const browser = {...actor,deviceId:'browser'};
  service.handle(browser,'web-key','collab.alertRegister',{endpoint});
  const key = service.handle(browser,'web-key','collab.alertList',{}).publicKey;
  service.update([project]);
  service.close();
  const saved = await readFile(path,'utf8');
  assert.ok(!saved.includes(token));
  assert.doesNotMatch(saved,/private title|private input|private report/);
  const restarted = new ProjectAlerts(path,[project],() => true,offline);
  restarted.update([project]);
  assert.equal(attempts,1);
  const list = () => restarted.handle(browser,'web-key','collab.alertList',{});
  assert.equal(list().publicKey,key);
  assert.equal(list().subscribed,true);
  assert.deepEqual(list().events?.map(({seq,kind})=>[seq,kind]),[[1,'completed']]);
  restarted.update([{...project,tasks:[work,{...work,id:'other',status:'failed'}]}]);
  assert.deepEqual(list().events?.map(({seq,kind})=>[seq,kind]),[[1,'completed'],[2,'failed']]);
  restarted.update([]);
  assert.equal(list().seq,2);
  assert.deepEqual(list().events,[]);
  restarted.close();
});

async function connect(port: number, identity: DeviceIdentity) {
  const socket = new WebSocket('ws://127.0.0.1:' + port + '/ws');
  const challenge = JSON.parse(String((await once(socket,'message'))[0]));
  assert.equal(challenge.type,'auth.challenge');
  const auth = once(socket,'message');
  socket.send(JSON.stringify({type:'auth.device',role:'client',protocol:requireCurrentProtocol(challenge.protocol),
    device:createDeviceAuthProof(identity, {challenge:challenge.challenge,role:'client',authProof:DEVICE_KEY_AUTH_CONTEXT},'Test phone')}));
  assert.equal(JSON.parse(String((await auth)[0])).type,'auth.ok');
  return socket;
}

async function rpc(socket: WebSocket, action: string, payload = {}) {
  const requestId = randomUUID();
  const frame = new Promise<any>(resolve => {
    function receive(raw: Buffer) {
      const item = JSON.parse(String(raw));
      if (item.type === 'relay.response' && item.requestId === requestId) {
        socket.off('message', receive);
        resolve(item);
      }
    }
    socket.on('message',receive);
  });
  socket.send(JSON.stringify({type:'relay.request',requestId,action,payload}));
  return frame;
}

test('bound Android device catches up after going offline and a real relay restart, then loses access when revoked', {timeout:30000}, async t => {
  const dir = await mkdtemp(join(tmpdir(),'anywhere-alert-relay-'));
  const options = {connectorToken: 'test-connector-token-longer-than-32-characters', requireAccount:true, deviceRegistryPath: join(dir,'devices.json')};
  let relay = createBridgeServer(options);
  t.after(async () => { await relay.close(); await rm(dir,{recursive:true,force:true}); });
  let {port} = await relay.listen(0,'127.0.0.1');
  const pc = createDeviceIdentity();
  const phone = createDeviceIdentity();
  const pair = relay.deviceRegistry.requestPairing({role:'client',device:{id:pc.id,publicKey:pc.publicKey,signature:'0'.repeat(128),label:'Owner'},address:'127.0.0.1'});
  relay.deviceRegistry.approve(pair.requestId);
  const bootstrap = await connect(port,pc);
  assert.equal((await rpc(bootstrap,'team.bootstrap',{username:'owner',password:'fixture owner passphrase'})).ok,true);
  let owner = await connect(port,pc);
  const credentials = {username:'member',password:'fixture member passphrase'};
  assert.equal((await rpc(owner,'team.createMember',credentials)).ok,true);
  const login = await connect(port,phone);
  assert.equal((await rpc(login,'collab.alertRegister')).error,'account_login_required');
  assert.equal((await rpc(login,'team.login',credentials)).ok,true);
  const bound = await connect(port,phone);
  const registration = await rpc(bound,'collab.alertRegister');
  assert.equal(registration.ok,true);
  const token = registration.data.token;
  assert.match(token,/^[\w-]{43}$/);
  const disconnected = once(bound,'close');
  bound.close();
  await disconnected;
  const projectId = (await rpc(owner,'collab.createProject',{name:'Hidden project'})).data.project.id;
  const plan = {projectId,messageId:randomUUID(),manual:true,goal:'Private project goal',acceptance:'Private validation'};
  assert.equal((await rpc(owner,'collab.publishTask',plan)).ok,true);
  assert.equal((await rpc(owner,'collab.publishTask',plan)).ok,true);
  await relay.close();
  relay = createBridgeServer(options);
  ({port} = await relay.listen(0,'127.0.0.1'));
  const poll = (since:number) => fetch('http://127.0.0.1:' + port + '/api/task-alerts?since=' + since,{headers:bearer(token)});
  assert.deepEqual(await (await poll(0)).json(),{seq:1,counts:{...counts,input:1}});
  assert.deepEqual(await (await poll(1)).json(),{seq:1,counts});
  const reconnected = await connect(port,phone);
  const list = await rpc(reconnected,'collab.alertList');
  assert.equal(list.ok,true);
  assert.equal(list.data.events.length,1);
  assert.equal(list.data.events[0].projectId,projectId);
  owner = await connect(port,pc);
  const removed = once(reconnected,'close');
  assert.equal((await rpc(owner,'team.revokeDevice',{deviceId:phone.id})).ok,true);
  assert.equal((await removed)[0],4403);
  assert.equal((await poll(1)).status,401);
});
