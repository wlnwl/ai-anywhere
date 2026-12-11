import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import { createServer, request } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test, { type TestContext } from 'node:test';
import { RoomAttachments } from '../src/server/room-attachments.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import {
  ROOM_ATTACHMENT_MAX_BYTES, ROOM_ATTACHMENT_MAX_FILES, ROOM_ATTACHMENT_MAX_PER_MESSAGE, type RoomAttachment,
} from '../src/shared/room-attachments.js';

async function serve(t: TestContext) {
  const directory = await mkdtemp(join(tmpdir(), 'anywhere-room-attachments-'));
  let store = new RoomAttachments(directory);
  const server = createServer(async (req, res) => {
    if (!await store.handle(req, res)) res.writeHead(404).end();
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(async () => {
    server.closeAllConnections();
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await rm(directory, { recursive: true, force: true });
  });
  const address = server.address();
  assert.ok(address && typeof address === 'object');
  return {
    origin: `http://127.0.0.1:${address.port}`,
    get store() { return store; },
    restart() { store = new RoomAttachments(directory); },
  };
}

function authorization(token: string) {
  return { authorization: `Bearer ${token}` };
}

function uploadHeaders(token: string, name: string) {
  return {
    ...authorization(token),
    'content-type': 'application/octet-stream',
    'x-attachment-name': encodeURIComponent(name),
  };
}

test('retrying an acknowledged or interrupted upload reuses its attachment after reconnect and restart', async t => {
  const host = await serve(t);
  const projectId = 'retry-room';
  const id = randomUUID();
  const upload = (body: string) => {
    const grant = host.store.grant(projectId, () => true);
    return fetch(host.origin + grant.url, { method: 'POST', headers: { ...uploadHeaders(grant.token, 'reconnect.log'), 'X-Attachment-Id': id }, body });
  };
  const responses = await Promise.all([upload('original'), upload('original')]);
  for (const response of responses) assert.equal(response.status, 201);
  const [first, second] = await Promise.all(responses.map(response => response.json()));
  assert.deepEqual(first, second);
  assert.equal(first.attachment.id, id);
  host.restart();
  assert.deepEqual(await (await upload('original')).json(), first);
  assert.equal((await upload('changed')).status, 409);
  assert.deepEqual(host.store.list(projectId), [first.attachment]);
});

test('Worker files can be published only by and for the exact claimed worktree attempt', async t => {
  const host = await serve(t);
  const baseline = 'a'.repeat(40);
  const members = ['codex', 'reviewer'].map(id => ({ id, name: id, aliases: [], online: true, publicationRead: true,
    publicationWrite: true, publicationBaseline: baseline }));
  const identity = (id: string) => 'key-' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => members, identityForRoute: identity,
    taskArtifacts: (projectId, ids, scope) => host.store.workerArtifacts(projectId, ids, scope) });
  const projectId = board.edit('collab.createProject', { name: 'Evidence fixture' }, identity).project.id;
  for (const { id } of members) board.edit('collab.configureMember', { projectId, deviceId: id, workspace: '/repo', enabled: true }, identity);
  const publicationId = randomUUID(), author = { id: 'owner', name: 'Owner' };
  board.publication('collab.publishTask', { projectId, messageId: publicationId, goal: 'Capture a test report', manual: true }, author);
  board.publication('collab.updatePublicationPlan', { projectId, publicationId, revision: 1,
    plan: { reviewerId: 'reviewer', steps: [{ key: 'fix', title: 'Fix', assigneeId: 'codex', permission: 'write',
      paths: ['src.ts'], dependsOn: [], deliverable: 'Patch' }] } }, author);
  board.publication('collab.confirmPublication', { projectId, publicationId, revision: 2 }, author);
  const assignment = board.claim('codex', identity('codex'), true, { publicationRead: true, publicationWrite: true,
    workerReplies: true, workerArtifacts: true }).assignment!;
  assert.equal(assignment.workerArtifacts, true);
  const address = { projectId, taskId: assignment.task.id, claimId: assignment.claimId };
  assert.throws(() => board.workerArtifactScope('codex', identity('codex'), address), /artifacts_invalid/);
  board.recordWorktree('codex', identity('codex'), { ...address, base: baseline, path: '/worker/worktree', branch: 'aianywhere/run' });
  assert.throws(() => board.workerArtifactScope('codex', 'wrong-key', address), /claim_mismatch/);
  const scope = board.workerArtifactScope('codex', identity('codex'), address);
  const worker = host.store.grant(projectId, () => true, scope);
  const user = host.store.grant(projectId, () => true);
  const upload = async (grant: typeof worker) => (await (await fetch(host.origin + grant.url, { method: 'POST',
    headers: uploadHeaders(grant.token, 'tests.log'), body: 'Passed' })).json()).attachment as RoomAttachment;
  const produced = await upload(worker);
  const unrelated = await upload(user);
  assert.deepEqual(produced.worker, scope);
  assert.equal((await fetch(host.origin + worker.url, { headers: authorization(worker.token) })).status, 403);
  assert.throws(() => host.store.workerArtifacts(projectId, [produced.id], { ...scope, attempt: scope.attempt + 1 }), /artifacts_invalid/);
  const patch = 'diff --git a/src.ts b/src.ts\n--- a/src.ts\n+++ b/src.ts\n@@ -1 +1 @@\n-before\n+after\n';
  const finish = (id: string) => board.finish('codex', identity('codex'), { ...address, status: 'completed', result: 'Fixed',
    worktreePatch: patch, worktreePatchHash: createHash('sha256').update(patch).digest('hex'), artifactIds: [id] });
  assert.throws(() => finish(unrelated.id), /artifacts_invalid/);
  finish(produced.id);
  finish(produced.id);
  assert.deepEqual(board.list().projects[0].tasks.find(task => task.id === assignment.task.id)?.publicationArtifacts, [produced]);
  const download = await fetch(`${host.origin}${user.url}/${produced.id}`, { headers: authorization(user.token) });
  assert.equal(await download.text(), 'Passed');
});

test('a confirmed Run sends only a step’s selected UTF-8 room attachments to its assigned worker', async t => {
  const host = await serve(t);
  const agents = ['worker', 'reviewer'].map(id => ({ id, name: id, aliases: [], online: true, publicationRead: true }));
  const identity = (id: string) => 'key-' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => agents, identityForRoute: identity,
    taskAttachments: (projectId, ids) => host.store.taskText(projectId, ids) });
  const projectId = board.edit('collab.createProject', { name: 'Orca attachments' }, identity).project.id;
  for (const { id } of agents) board.edit('collab.configureMember', { projectId, deviceId: id, workspace: '/workspace', enabled: true }, identity);
  const upload = async (id: string, name: string, body: string | Uint8Array<ArrayBuffer>) => {
    const grant = host.store.grant(id, () => true);
    const response = await fetch(host.origin + grant.url, { method: 'POST', headers: uploadHeaders(grant.token, name), body });
    assert.equal(response.status, 201);
    return (await response.json()).attachment as RoomAttachment;
  };
  const first = await upload(projectId, '需求.md', '已核对的数据');
  const second = await upload(projectId, 'unselected.txt', 'Only the chat can see this');
  const binary = await upload(projectId, 'fake.txt', Uint8Array.of(255));
  const unrelated = await upload('other-project', 'other.txt', 'Belongs to another project');
  const author = { id: 'owner', name: 'Owner' };
  board.sendRoomMessage({ projectId, messageId: randomUUID(), text: '' }, author, agents, identity, [first, second, binary]);
  const publicationId = randomUUID();
  board.publication('collab.publishTask', { projectId, messageId: publicationId, goal: 'Read the project note', manual: true }, author);
  const step = { key: 'read', title: 'Read the note', assigneeId: 'worker', permission: 'read', paths: [], dependsOn: [], deliverable: 'Summary' };
  const save = (id: string) => board.publication('collab.updatePublicationPlan', { projectId, publicationId, revision: 1,
    plan: { reviewerId: 'reviewer', steps: [{ ...step, attachmentIds: [id] }] } }, author);
  assert.throws(() => save(unrelated.id), /room_attachment_not_found/);
  assert.throws(() => save(binary.id), /room_attachment_task_text_required/);
  save(first.id);
  host.restart();
  board.publication('collab.confirmPublication', { projectId, publicationId, revision: 2 }, author);
  const worker = board.claim('worker', identity('worker'), true, { publicationRead: true }).assignment!;
  assert.deepEqual(worker.task.publicationAttachmentIds, [first.id]);
  assert.deepEqual(worker.task.publicationAttachmentHashes, { [first.id]: first.sha256 });
  assert.deepEqual(worker.files, [{ id: first.id, name: '需求.md', text: '已核对的数据', sha256: first.sha256 }]);
  board.finish('worker', identity('worker'), { projectId, taskId: worker.task.id, claimId: worker.claimId, status: 'completed', result: 'Summary' });
  const reviewer = board.claim('reviewer', identity('reviewer'), true, { publicationRead: true }).assignment!;
  assert.deepEqual(reviewer.files, []);
  assert.throws(() => board.publication('collab.archivePublication', { projectId, publicationId, revision: 2 }, author), /collab_publication_archive_active/);
  board.finish('reviewer', identity('reviewer'), { projectId, taskId: reviewer.task.id, claimId: reviewer.claimId,
    status: 'completed', result: JSON.stringify({ decision: 'pass', evidence: 'Read-only summary verified' }) });
  assert.ok(board.publication('collab.archivePublication', { projectId, publicationId, revision: 2 }, author).project.publications?.[0].archivedAt);
});

test('same-name room attachments keep distinct bytes and metadata through a restart', async t => {
  const host = await serve(t);
  const projectId = 'first-room';
  const name = '会议 草稿.bin';
  const grant = host.store.grant(projectId, () => true);
  assert.equal(grant.url, '/api/room-attachments/first-room');
  const files = [Uint8Array.of(0, 128, 255), Uint8Array.of(13, 10)];
  const records: RoomAttachment[] = [];
  for (const body of files) {
    const response: Response = await fetch(host.origin + grant.url, {
      method: 'POST', headers: uploadHeaders(grant.token, name), body,
    });
    assert.equal(response.status, 201);
    const { attachment }: { attachment: RoomAttachment } = await response.json();
    assert.ok(attachment.id);
    assert.ok(attachment.createdAt);
    assert.deepEqual(attachment, {
      id: attachment.id, projectId, name, size: body.length, createdAt: attachment.createdAt,
      sha256: createHash('sha256').update(body).digest('hex'),
    });
    records.push(attachment);
  }
  assert.notEqual(records[0].id, records[1].id);
  host.restart();
  const reopened = host.store.grant(projectId, () => true);
  const headers = authorization(reopened.token);
  const list = await fetch(host.origin + reopened.url, { headers });
  assert.equal(list.status, 200);
  const { attachments } = await list.json();
  assert.deepEqual(new Set(attachments), new Set(records));
  assert.deepEqual(new Set(await host.store.list(projectId)), new Set(records));
  for (const [index, record] of records.entries()) {
    assert.deepEqual(await host.store.resolve(projectId, [record.id]), [record]);
    const download = await fetch(`${host.origin}${reopened.url}/${record.id}`, { headers });
    assert.equal(download.status, 200);
    assert.match(download.headers.get('content-disposition') ?? '', /^attachment(?:;|$)/i);
    assert.deepEqual(new Uint8Array(await download.arrayBuffer()), files[index]);
  }
});

test('room attachment grants authorize each operation within their own project', async t => {
  const host = await serve(t);
  let active = true;
  const first = host.store.grant('first-room', () => active);
  const second = host.store.grant('second-room', () => true);
  const firstUrl = host.origin + first.url;
  const secondUrl = host.origin + second.url;
  const post = { method: 'POST', headers: uploadHeaders(first.token, 'a.txt'), body: 'abc' };
  const created = await fetch(firstUrl, post);
  assert.equal(created.status, 201);
  const { attachment } = await created.json();
  const firstFile = `${firstUrl}/${attachment.id}`;
  const secondFile = `${secondUrl}/${attachment.id}`;
  assert.equal((await fetch(firstUrl)).status, 401);
  assert.equal((await fetch(firstFile)).status, 401);
  assert.equal((await fetch(`${firstUrl}?token=${encodeURIComponent(first.token)}`)).status, 404);
  assert.equal((await fetch(secondUrl, { headers: authorization(first.token) })).status, 401);
  assert.equal((await fetch(secondUrl, post)).status, 401);
  assert.equal((await fetch(firstFile, { headers: authorization(second.token) })).status, 401);
  assert.equal((await fetch(secondFile, { headers: authorization(second.token) })).status, 404);
  active = false;
  assert.equal((await fetch(firstUrl, { headers: authorization(first.token) })).status, 401);
  assert.equal((await fetch(firstFile, { headers: authorization(first.token) })).status, 401);
  assert.equal((await fetch(firstUrl, post)).status, 401);
  assert.deepEqual(await host.store.list('first-room'), [attachment]);
  assert.deepEqual(await host.store.list('second-room'), []);
  assert.throws(() => host.store.resolve('second-room', [attachment.id]));
  t.mock.method(Date, 'now', () => second.expiresAt);
  assert.equal((await fetch(secondUrl, { headers: authorization(second.token) })).status, 401);
});

test('an upload revoked while its body is arriving cannot publish a file', { timeout: 10_000 }, async t => {
  const host = await serve(t);
  let active = true;
  let onAuthorization: (() => void) | undefined;
  const grant = host.store.grant('room', () => { onAuthorization?.(); return active; });
  const checked = new Promise<void>(resolve => { onAuthorization = resolve; });
  const upload = request(host.origin + grant.url, { method: 'POST', headers: uploadHeaders(grant.token, 'a.bin') });
  const result = once(upload, 'response');
  upload.write('first bytes');
  await checked;
  active = false;
  upload.end('last bytes');
  const [response] = await result;
  response.resume();
  assert.equal(response.statusCode, 401);
  host.restart();
  assert.deepEqual(await host.store.list('room'), []);
});

test('a chunked upload exceeding the byte limit receives 413 without publishing a partial file', async t => {
  const host = await serve(t);
  const grant = host.store.grant('room', () => true);
  const upload = request(host.origin + grant.url, { method: 'POST', headers: uploadHeaders(grant.token, 'big.bin') });
  const result = once(upload, 'response');
  upload.write(Buffer.alloc(ROOM_ATTACHMENT_MAX_BYTES));
  upload.end(Buffer.from([1]));
  const [response] = await result;
  response.resume();
  assert.equal(response.statusCode, 413);
  host.restart();
  assert.deepEqual(await host.store.list('room'), []);
});

test('room file and message selection limits admit exactly their configured maximum', async t => {
  const host = await serve(t);
  const grant = host.store.grant('room', () => true);
  const url = host.origin + grant.url;
  const post = { method: 'POST', headers: uploadHeaders(grant.token, 'sample.txt'), body: 'x' };
  const ids: string[] = [];
  for (let i = 0; i < ROOM_ATTACHMENT_MAX_FILES; i++) {
    const response = await fetch(url, post);
    assert.equal(response.status, 201);
    const { attachment } = await response.json();
    ids.push(attachment.id);
  }
  assert.equal((await fetch(url, post)).status, 409);
  const selected = ids.slice(0, ROOM_ATTACHMENT_MAX_PER_MESSAGE);
  assert.deepEqual(host.store.resolve('room', selected).map(file => file.id), selected);
  assert.throws(() => host.store.resolve('room', ids.slice(0, ROOM_ATTACHMENT_MAX_PER_MESSAGE + 1)));
  assert.throws(() => host.store.resolve('room', [ids[0], ids[0]]));
  host.restart();
  assert.deepEqual(new Set(host.store.list('room').map(file => file.id)), new Set(ids));
});

test('resumed downloads enforce grant, range bounds and file identity after reconnect', async t => {
  const host = await serve(t);
  const projectId = 'resume-room';
  const id = randomUUID();
  const first = host.store.grant(projectId, () => true);
  const url = host.origin + first.url;
  const response = await fetch(url,{method:'POST',headers:{...uploadHeaders(first.token,'report.txt'),'X-Attachment-Id':id},body:'abcdefghij'});
  assert.equal(response.status,201);
  host.restart();
  const grant = host.store.grant(projectId, () => true);
  const get = (range: string, token=grant.token, tag?: string) => fetch(url+'/'+id,{headers:{
    ...authorization(token),range,...(tag && {'If-Range':tag}) }});
  assert.equal((await get('bytes=1-',first.token)).status,401);
  const r = await get('bytes=3-');
  assert.equal(r.status,206);
  assert.equal(r.headers.get('Content-Range'),'bytes 3-9/10');
  assert.equal(await r.text(),'defghij');
  assert.equal(await (await get('bytes=0-2')).text(),'abc');
  assert.equal(await (await get('bytes=-2')).text(),'ij');
  assert.equal((await get('bytes=20-')).status,416);
  assert.equal((await get('bytes=2-4,8-9')).status,416);
  assert.equal((await get('bytes=3-',grant.token,'"changed"')).status,200);
});
