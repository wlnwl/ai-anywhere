import { createServer } from 'node:http';
import { once } from 'node:events';
import { createServer as createAdb } from 'node:net';
import { localTestDevice } from '../src/connector/room-android-diagnostics.js';
import { WorkerFileProof } from '../src/server/worker-file-proof.js';
import { RoomAttachments } from '../src/server/room-attachments.js';
import { WORKER_EVIDENCE_DIR, ROOM_ATTACHMENT_MAX_BYTES } from '../src/shared/room-attachments.js';
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { mkdir, mkdtemp, readFile, readdir, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationWorker } from '../src/connector/collaboration-worker.js';
import { observedPublicationTest } from '../src/connector/publication-execution.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';
import type { BridgeFrame } from '../src/shared/protocol.js';

test('managed Works hands off an isolated Git patch and observed test while ordinary chat stays read-only', async t => {
  const temp = await realpath(await mkdtemp(join(tmpdir(), 'managed-court-')));
  t.after(() => rm(temp, { recursive: true, force: true, maxRetries: 3 }));
  const files = new RoomAttachments(join(temp, 'attachments'));
  const server = createServer((req, res) => void files.handle(req, res));
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => { server.closeAllConnections(); server.close(); });
  const address = server.address();
  assert.ok(address && typeof address === 'object');
  const relayUrl = 'ws://127.0.0.1:' + address.port + '/ws';
  const artifact = Buffer.alloc(ROOM_ATTACHMENT_MAX_BYTES + 101, 77);
  const root = join(temp, 'project');
  await mkdir(root);
  const git = (...args: string[]) => execFileSync('git', ['-c', 'core.hooksPath=/dev/null', ...args],
    { cwd: root, encoding: 'utf8', windowsHide: true }).trim();
  git('init', '--quiet');
  git('config', 'core.autocrlf', 'false');
  await writeFile(join(root, 'tracked.txt'), 'baseline\n');
  await writeFile(join(root, 'probe.test.cjs'), "require('node:assert/strict').equal(require('node:fs').readFileSync('tracked.txt','utf8').trim(), 'implemented');\n");
  git('add', '.');
  git('-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.test', 'commit', '--no-gpg-sign', '--quiet', '-m', 'base');
  const base = git('rev-parse', 'HEAD');
  await writeFile(join(root, 'tracked.txt'), 'uncommitted user edit\n');

  const ordinary: CollabAssignment = {
    workspace: root, projectId: 'court', projectName: 'Court', claimId: 'chat', context: '', files: [], previousResults: [],
    task: { id: 'chat', title: 'chat', roomMessageId: 'post', roomBotId: 'works', instructions: 'Explain the change',
      targetDeviceId: 'pc', deviceId: 'pc', fileIds: [], status: 'running', result: '', createdAt: 1, updatedAt: 1,
      worktreeMode: 'off', workspaceEdits: false },
  };
  const managed: CollabAssignment = {
    ...ordinary, claimId: 'work', largePatchesSupported: true, workerArtifacts: true, requestedChecks: ['node --test probe.test.cjs'],
    task: { ...ordinary.task, id: 'work', instructions: 'Implement the change',
      roomManaged: { phase: 'work', attempt: 1 }, workspaceEdits: true, worktreeMode: 'required' },
  };
  const assignments = [managed, ordinary];
  const reports: BridgeFrame[] = [];
  const decisions: boolean[] = [];
  let worktree: BridgeFrame | undefined;
  let scratch = '';
  const worker: CollaborationWorker = new CollaborationWorker({
    relayUrl, allowedRoots: [root], collaborationRoots: [root], worktreeStore: join(temp, 'store'),
    runtimeName: 'codex', collaborationPermissionMode: 'full', isBusy: () => false,
    createRuntime(cwd, mode, _search, readOnly, restricted, _model, _approval, checks) {
      const writing = reports.length === 0;
      assert.notEqual(cwd, root);
      assert.equal(mode, 'ask');
      assert.equal(readOnly, !writing);
      assert.equal(restricted, writing);
      return new class extends EventEmitter {
        async ensureStarted() {}
        async startTurn(options: BridgeFrame) {
          const emit = (event: string, payload: BridgeFrame) => this.emit('turn-event', {
            event, requestId: options.requestId, payload: { threadId: 'thread', turnId: 'turn', ...payload },
          });
          assert.equal(options.cwd, cwd);
          emit('approval.requested', { approvalId: 'outside-scope', summary: 'Request elevation' });
          if (writing) {
            assert.match(options.text, /aianywhere-evidence/);
            await writeFile(join(cwd, WORKER_EVIDENCE_DIR, 'debug.apk'), artifact);
            assert.equal(worktree?.path, cwd);
            assert.equal(worktree?.base, base);
            assert.equal(await readFile(join(cwd, 'tracked.txt'), 'utf8'), 'baseline\n');
            await writeFile(join(cwd, 'tracked.txt'), 'implemented\n');
            const probe = spawnSync(process.execPath, ['--test', 'probe.test.cjs'], {
              cwd, windowsHide: true, encoding: 'utf8', env: { ...process.env, NODE_TEST_CONTEXT: undefined },
            });
            assert.equal(probe.status, 0, probe.stdout + probe.stderr);
            emit('tool.completed', { testEvidence: observedPublicationTest('node --test probe.test.cjs', probe.status, checks) });
          } else {
            scratch = cwd;
            assert.deepEqual(await readdir(cwd), []);
            assert.match(options.text, /leave the workspace unchanged/);
          }
          emit('turn.final', { text: writing ? 'Implemented' : 'Explained' });
          emit('turn.ended', { reason: 'completed' });
          return { threadId: 'thread' };
        }
        async respondApproval(id: unknown, approved: boolean) {
          decisions.push(approved);
          return { approvalId: String(id), approved };
        }
        async readTurnDiff(): Promise<never> { throw Error('unexpected runtime diff'); }
        async stopTurn() { return { stopped: true }; }
        async close() {}
      }();
    },
    send(frame) {
      if (frame.action === 'collab.worktreeReady') {
        assert.equal(frame.payload.taskId, 'work');
        worktree = frame.payload;
      }
      if (frame.action === 'collab.finish') reports.push(frame.payload);
      queueMicrotask(() => {
        worker.accept({ type: 'relay.response', requestId: frame.requestId, ok: true,
          data: frame.action === 'collab.claim' ? { assignment: assignments.shift() }
            : frame.action === 'collab.workerArtifactGrant' ? files.grant('court', () => true, { taskId: 'work', attempt: 1 }) : {} });
        if (reports.length === 2) worker.close();
      });
      return true;
    },
  });
  await worker.run();
  const [work, chat] = reports;
  assert.equal(work.status, 'completed', work.result);
  assert.deepEqual(work.publicationTests, [{ command: 'node --test probe.test.cjs', exitCode: 0 }]);
  assert.equal(work.artifactIssue, undefined);
  const [apk] = files.workerArtifacts('court', work.artifactIds, { taskId: 'work', attempt: 1 });
  assert.equal(apk.name, 'debug.apk');
  assert.equal(apk.proofKind, undefined, 'large dummy bytes do not become a valid APK solely by file extension');
  assert.equal(apk.size, artifact.length);
  assert.equal(apk.sha256, createHash('sha256').update(artifact).digest('hex'));
  const reader = new RoomAttachments(join(temp, 'attachments'));
  assert.equal(reader.list('court')[0].sha256, apk.sha256);
  const grant = files.grant('court', () => true);
  const response = await fetch('http://127.0.0.1:' + address.port + grant.url + '/' + apk.id, {
    headers: { Authorization: 'Bearer ' + grant.token },
  });
  assert.equal(response.status, 200);
  assert.ok(Buffer.from(await response.arrayBuffer()).equals(artifact));
  assert.doesNotMatch(work.worktreePatch, /debug\.apk/);
  assert.match(work.worktreePatch, /-baseline\n\+implemented/);
  assert.equal(work.worktreePatchHash, createHash('sha256').update(work.worktreePatch).digest('hex'));
  assert.match(work.result, /verified Git patch/);
  assert.doesNotMatch(work.result, /diff --git|tracked\.txt|-baseline|\+implemented/);
  assert.equal(git('rev-parse', 'HEAD'), base);
  assert.equal(await readFile(join(root, 'tracked.txt'), 'utf8'), 'uncommitted user edit\n');
  assert.equal(chat.status, 'completed', chat.result);
  assert.equal(chat.result, 'Explained');
  assert.equal(chat.worktreePatchHash, undefined);
  assert.equal(chat.publicationTests, undefined);
  assert.deepEqual(decisions, [false, false]);
  await assert.rejects(readdir(scratch), { code: 'ENOENT' });
});

test('only a named test file from the owner request can appear in a managed receipt', () => {
  const command = 'node --test test/example.test.cjs';
  assert.deepEqual(observedPublicationTest('pwsh -Command "' + command + '"', 0, [command]), { command, exitCode: 0 });
  assert.equal(observedPublicationTest(command, 0, ['node --test test/other.test.cjs'])?.command, 'node --test');
  for (const raw of ['node --test ../private.test.cjs', 'node --test /private.test.cjs', 'node --test private', command + ' secret']) {
    assert.equal(observedPublicationTest(raw, 1, [raw])?.command, 'node --test');
  }
  assert.equal(observedPublicationTest(command + ' || true', 0, [command]), undefined);
});

test('the relay distinguishes renamed logs, ordinary ZIP files, APKs and screenshots across streamed chunks', () => {
  const header = Buffer.alloc(32);
  header.writeUInt32LE(0x04034b50);
  const entry = Buffer.alloc(46);
  entry.writeUInt32LE(0x02014b50);
  entry.writeUInt16LE(19, 28);
  const sample = Buffer.concat([header, entry, Buffer.from('AndroidManifest.xml')]);
  for (let i = 1; i < sample.length; i++) {
    const proof = new WorkerFileProof('app-debug.apk');
    proof.update(sample.subarray(0, i));
    proof.update(sample.subarray(i));
    assert.equal(proof.kind(), 'apk');
  }
  const plain = new WorkerFileProof('app.apk');
  plain.update(Buffer.from('log: fake report AndroidManifest.xml'));
  assert.equal(plain.kind(), undefined);
  const archive = new WorkerFileProof('app.apk');
  archive.update(Buffer.concat([header, Buffer.from('AndroidManifest.xml')]));
  assert.equal(archive.kind(), 'archive');
  const photo = new WorkerFileProof('layout.png');
  for (const byte of Buffer.from('89504e470d0a1a0a0000000d494844520000043800000960', 'hex')) photo.update(Buffer.from([byte]));
  assert.equal(photo.kind(), 'image');
});

test('a requested device proof uses a local listing only and cannot match a second device or obvious emulator', async t => {
  let listing = 'phone\tdevice model:MI_9\n';
  const queries: string[] = [];
  const server = createAdb(socket => socket.once('data', data => {
    queries.push(data.toString());
    socket.end('OKAY' + Buffer.byteLength(listing).toString(16).padStart(4,'0') + listing);
  })).listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => server.close());
  const port = (server.address() as { port: number }).port;
  const read = (model = '小米 9') => localTestDevice(model, undefined, port);
  assert.equal(await read(), 'phone');
  assert.equal(await read('小米 10'), undefined);
  listing += 'phone2\tdevice model:Xiaomi_9\n';
  assert.equal(await read(), undefined);
  listing = '127.0.0.1:5555\tdevice model:MI_9\n';
  assert.equal(await read(), undefined);
  listing = 'phone\toffline model:MI_9\n';
  assert.equal(await read(), undefined);
  assert.deepEqual(queries, Array(5).fill('000ehost:devices-l'));
});
