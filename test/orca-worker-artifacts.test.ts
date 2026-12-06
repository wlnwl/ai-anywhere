import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer, type IncomingHttpHeaders } from 'node:http';
import { link, mkdir, mkdtemp, rm, symlink, truncate, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test, { type TestContext } from 'node:test';
import { uploadPublicationArtifacts } from '../src/connector/publication-artifacts.js';
import { ROOM_ATTACHMENT_MAX_BYTES, type RoomAttachment } from '../src/shared/room-attachments.js';

async function fixture(t: TestContext) {
  const directory = await mkdtemp(join(tmpdir(), 'anywhere-worker-evidence-'));
  const worktree = join(directory, 'worktree');
  await mkdir(worktree);
  const scope = { projectId: 'test-project', claimId: randomUUID() };
  const grant = { url: '/api/room-attachments/test-project', token: '1'.repeat(43), expiresAt: Date.now() + 60_000 };
  const requests: { url?: string; method?: string; headers: IncomingHttpHeaders; bytes: Buffer }[] = [];
  const saved = new Map<string, RoomAttachment>();
  let behavior: 'normal' | 'redirect' | 'badReceipt' = 'normal';
  const server = createServer(async (request, response) => {
    const chunks: Buffer[] = [];
    for await (const chunk of request) chunks.push(chunk);
    const bytes = Buffer.concat(chunks);
    requests.push({ url: request.url, method: request.method, headers: request.headers, bytes });
    if (behavior === 'redirect') { response.writeHead(302, { Location: '/unexpected-destination' }).end(); return; }
    const id = String(request.headers['x-attachment-id']);
    const attachment = saved.get(id) ?? { id, projectId: scope.projectId,
      name: decodeURIComponent(String(request.headers['x-attachment-name'])), size: bytes.length,
      sha256: createHash('sha256').update(bytes).digest('hex'), createdAt: Date.now() };
    saved.set(id, attachment);
    response.writeHead(201, { 'Content-Type': 'application/json' }).end(JSON.stringify({
      attachment: behavior === 'badReceipt' ? { ...attachment, sha256: '0'.repeat(64) } : attachment,
    }));
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(async () => {
    server.closeAllConnections();
    await new Promise<void>(resolve => server.close(() => resolve()));
    await rm(directory, { recursive: true, force: true });
  });
  const address = server.address();
  assert.ok(address && typeof address !== 'string');
  const relayUrl = `ws://127.0.0.1:${address.port}/ws`;
  const upload = (paths: string[], access = grant, claim = scope) =>
    uploadPublicationArtifacts(relayUrl, worktree, paths, access, AbortSignal.timeout(5000), claim);
  return { directory, worktree, scope, grant, requests, saved, upload, behavior: (next: typeof behavior) => { behavior = next; } };
}

test('the Worker uploads exact bytes with a scoped grant and retries the same claim and file with the same attachment ID', async t => {
  const f = await fixture(t);
  const name = '验证报告.log';
  const bytes = Buffer.from('结果\n');
  await mkdir(join(f.worktree, 'reports'));
  await writeFile(join(f.worktree, 'reports', name), bytes);
  const path = 'reports/' + name;
  const [first] = await f.upload([path]);
  const [retry] = await f.upload([path]);
  assert.deepEqual(first, retry);
  assert.equal(first.name, name);
  assert.equal(first.size, bytes.length);
  assert.equal(first.sha256, createHash('sha256').update(bytes).digest('hex'));
  assert.match(first.id, /^[a-f0-9-]{36}$/);
  assert.equal(f.saved.size, 1);
  for (const request of f.requests) {
    assert.equal(request.url, f.grant.url);
    assert.equal(request.method, 'POST');
    assert.equal(request.headers.authorization, 'Bearer ' + f.grant.token);
    assert.equal(request.headers['content-type'], 'application/octet-stream');
    assert.equal(request.headers['x-attachment-id'], first.id);
    assert.deepEqual(request.bytes, bytes);
  }
  const [newClaim] = await f.upload([path], f.grant, { ...f.scope, claimId: randomUUID() });
  await writeFile(join(f.worktree, 'reports', name), 'New test result');
  const [changed] = await f.upload([path]);
  assert.notEqual(newClaim.id, first.id);
  assert.notEqual(changed.id, first.id);
});

test('outside paths, linked files, excess size and a different project grant are rejected before upload', async t => {
  const f = await fixture(t);
  const outside = join(f.directory, 'outside');
  await mkdir(outside);
  await writeFile(join(outside, 'report.log'), 'not in the worktree');
  await symlink(outside, join(f.worktree, 'linked-dir'), 'junction');
  await link(join(outside, 'report.log'), join(f.worktree, 'hard.log'));
  await writeFile(join(f.worktree, 'large.log'), 'x');
  await truncate(join(f.worktree, 'large.log'), ROOM_ATTACHMENT_MAX_BYTES + 1);
  await assert.rejects(f.upload(['../outside/report.log']), /invalid_path/);
  await assert.rejects(f.upload(['linked-dir/report.log']), /artifact_path_invalid/);
  await assert.rejects(f.upload(['hard.log']), /artifact_path_invalid/);
  await assert.rejects(f.upload(['large.log']), /artifact_too_large/);
  await assert.rejects(f.upload(['1', '2', '3', '4', '5']), /artifact_selection_invalid/);
  await assert.rejects(f.upload(['large.log'], { ...f.grant, url: '/api/room-attachments/other-project' }), /artifact_grant_invalid/);
  assert.equal(f.requests.length, 0);
});

test('the Worker verifies receipts and does not follow upload redirects', async t => {
  const f = await fixture(t);
  await writeFile(join(f.worktree, 'test.log'), 'test result');
  f.behavior('badReceipt');
  await assert.rejects(f.upload(['test.log']), /artifact_receipt_invalid/);
  f.behavior('redirect');
  await assert.rejects(f.upload(['test.log']), /artifact_upload_failed/);
  assert.deepEqual(f.requests.map(request => request.url), [f.grant.url, f.grant.url]);
});
