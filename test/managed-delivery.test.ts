import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { link, mkdir, mkdtemp, readFile, realpath, rm, symlink, writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CodexAppServer } from '../src/connector/codex-app-server.js';
import { CollaborationWorker } from '../src/connector/collaboration-worker.js';
import { ManagedDebugApk, managedArtifacts } from '../src/connector/managed-artifacts.js';
import { uploadPublicationArtifacts } from '../src/connector/publication-artifacts.js';
import { observedDebugBuild, observedPublicationTest } from '../src/connector/publication-execution.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { managedTestReport } from '../src/shared/managed-checks.js';
import { managedChecklist, requestedArtifacts } from '../src/server/managed-checklist.js';
import { RoomAttachments } from '../src/server/room-attachments.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

// A format fixture only. Installation and signing are separate release checks.
function apkFixture() {
  const header = Buffer.alloc(32);
  header.writeUInt32LE(0x04034b50);
  const entry = Buffer.alloc(46);
  entry.writeUInt32LE(0x02014b50);
  entry.writeUInt16LE(19, 28);
  return Buffer.concat([header, entry, Buffer.from('AndroidManifest.xml')]);
}

function court(root: string, files: RoomAttachments, request: string) {
  const agents = Array.from({ length: 9 }, (_, i) => ({ id: 'pc-' + i, name: 'node-' + i, aliases: [], online: true, runtime: 'codex' }));
  const identity = (id: string) => 'identity:' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => agents, identityForRoute: identity,
    taskArtifacts: (id, ids, scope) => files.workerArtifacts(id, ids, scope) });
  const { project } = board.edit('collab.createProject', { name: 'Delivery', roomTemplate: 'three-provinces',
    coordinatorRouteId: agents[0].id, workerRouteIds: agents.slice(1).map(agent => agent.id),
    workspacesByRoute: Object.fromEntries(agents.map(agent => [agent.id, root])) }, identity, agents);
  const projectId = project.id;
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: project.coordinatorId, managed: true,
    managedWorkspace: root }, identity, agents);
  const messageId = randomUUID();
  board.sendRoomMessage({ projectId, messageId, text: request, managed: true },
    { id: 'owner', name: 'Owner', isOwner: true }, agents, identity);
  function take(n: number) {
    const id = agents[n].id;
    const assigned = board.claim(id, identity(id), true, { managedControl: true, managedResume: true, publicationWrite: true,
      workerArtifacts: true, largePatches: true }).assignment;
    assert.ok(assigned, 'expected assignment for ' + n);
    return assigned;
  }
  function reply(n: number, result: string) {
    const { task, claimId } = take(n);
    const id = agents[n].id;
    board.finish(id, identity(id), { projectId, taskId: task.id, claimId, result, status: 'completed' });
    return task;
  }
  reply(1, '拟案');
  reply(2, '准行\n允许执行');
  reply(0, '@工部 【改动】修改文件，交付 Debug APK 和测试报告');
  const writer = agents[8].id;
  return { projectId, messageId, board, take, reply, writer, key: identity(writer) };
}

test('only explicit owner requests can select automatic files, including a report listed after another file', () => {
  for (const value of ['交付 Debug APK 和测试报告', '不用上传代码，只交付调试版 APK 和测试报告', 'Deliver the Debug APK and test report']) {
    assert.deepEqual(requestedArtifacts(value), { debugApk: true, testReport: true });
  }
  assert.deepEqual(requestedArtifacts('交付 TXT 文件和测试报告'), { testReport: true });
  assert.deepEqual(requestedArtifacts('交付 app-debug.apk，无需测试报告'), { debugApk: true });
  for (const value of ['生成本地 Debug APK', '提供 Debug APK 路径', '请给我 Release APK', '交付 PDF 格式测试报告', '附上测试报告.docx',
    '不要提供 Debug APK 或测试报告', '交付 Debug APK\n\n管理员本次补充：\n检查逻辑即可', '运行全部测试']) {
    assert.equal(requestedArtifacts(value), undefined, value);
  }
  const files = new RoomAttachments(null);
  const other = court(process.cwd(), files, '【改动】修复功能并运行测试').take(8);
  assert.match(other.task.instructions, /交付 Debug APK/);
  assert.equal(other.requestedArtifacts, undefined, 'a Bot cannot authorize extra uploads');
  for (const owner of ['编译 Debug APK，但不要上传', '给我 Debug APK，只要路径', '只在本地编译，禁止分享']) {
    const job = court(process.cwd(), files, '【改动】' + owner).take(8);
    assert.equal(job.workerArtifacts, undefined, owner);
    assert.equal(job.requestedArtifacts, undefined, owner);
    assert.equal(job.task.roomManaged?.checklist?.some(i => i.kind === 'file'), false, owner);
  }
});

test('only an independent, standard debug assemble invocation provides build evidence, never a test receipt', () => {
  for (const command of ['gradlew assembleDebug', './gradlew :app:assembleDebug', '.\\gradlew.bat --offline app:assembleDebug',
    'pwsh -Command ".\\gradlew.bat :app:assembleDebug --no-daemon"', "/bin/bash -lc './gradlew :app:assembleDebug'"]) {
    assert.ok(observedDebugBuild(command), command);
    assert.equal(observedPublicationTest(command, 0), undefined);
  }
  for (const command of ['echo gradlew assembleDebug', './gradlew :other:assembleDebug', './gradlew :app:assembleRelease',
    './gradlew assembleDebug || true', 'cd ../other && ./gradlew assembleDebug', './gradlew assembleDebug -Psecret=sample']) {
    assert.equal(observedDebugBuild(command), false, command);
  }
});

test('no automatic upload for stale, failed, switched, linked or mislabeled builds', async t => {
  const temp = await realpath(await mkdtemp(join(tmpdir(), 'managed-output-')));
  t.after(() => rm(temp, { recursive: true, force: true, maxRetries: 3 }));
  const root = join(temp, 'tree');
  const dir = join(root, 'app', 'build', 'outputs', 'apk', 'debug');
  const apk = join(dir, 'app-debug.apk');
  await mkdir(dir, { recursive: true });
  const tracker = new ManagedDebugApk(root);
  const grant = { url: '/api/room-attachments/test', token: '1'.repeat(43), expiresAt: Date.now() + 60_000 };
  const upload = () => uploadPublicationArtifacts('ws://127.0.0.1:1/ws', root,
    managedArtifacts([], tracker.snapshot), grant, AbortSignal.timeout(5000), { projectId: 'test', claimId: 'test' });
  const privateFile = join(temp, 'private.apk');
  await writeFile(privateFile, apkFixture());
  await writeFile(apk, apkFixture());
  tracker.observe('stale');
  tracker.observe('stale', true);
  assert.equal(tracker.snapshot, undefined);
  for (const id of ['failed', 'mismatch', 'hardlink']) {
    await rm(apk);
    tracker.observe(id);
    if (id === 'hardlink') await link(privateFile, apk);
    else await writeFile(apk, apkFixture());
    tracker.observe(id === 'mismatch' ? 'different-build' : id, id !== 'failed');
    assert.equal(tracker.snapshot, undefined, id);
  }
  await rm(apk);
  tracker.observe('invalid');
  await writeFile(apk, 'private log');
  tracker.observe('invalid', true);
  await assert.rejects(upload(), /artifact_apk_invalid/);
  await rm(apk);
  tracker.observe('switched');
  await writeFile(apk, apkFixture());
  tracker.observe('switched', true);
  assert.ok(tracker.snapshot);
  tracker.observe('rebuild');
  tracker.observe('rebuild', true);
  assert.ok(tracker.snapshot, 'an up-to-date repeat of this same fresh build still has proof');
  await writeFile(apk, Buffer.concat([apkFixture(), Buffer.from('changed')]));
  await assert.rejects(upload(), /artifact_path_invalid/);
  await rm(dir, { recursive: true });
  const external = join(temp, 'extern');
  await mkdir(external);
  await symlink(external, dir, 'junction');
  tracker.observe('linked');
  await writeFile(join(external, 'app-debug.apk'), apkFixture());
  tracker.observe('linked', true);
  await assert.rejects(upload(), /artifact_path_invalid/);
});

test('manual files retain priority within the four-file quota and a forged report cannot satisfy the checklist', () => {
  const apk = { size: 512, mtimeMs: 1, ctimeMs: 1, dev: '1', ino: '1' };
  const tests = [{ command: 'npm test', exitCode: 0 }];
  const names = ['1.zip', '2.pdf', '3.json', '4.png'];
  assert.equal(managedArtifacts(names, apk, tests).length, 4);
  assert.equal(managedArtifacts(['custom.apk'], apk).length, 1);
  assert.equal(managedArtifacts(['custom.apk', 'test-report.md'], apk, tests).length, 2);
  for (const name of ['.env.local', 'credentials.json', 'id_ed25519', 'debug.jks', 'local.properties', 'secrets.yml']) {
    assert.throws(() => managedArtifacts([name], apk, tests), /artifact_selection_invalid/);
  }
  const { task } = court(process.cwd(), new RoomAttachments(null), '【改动】交付测试报告').take(8);
  task.publicationTests = tests;
  task.publicationArtifacts = [{ id: 'old', projectId: 'project', name: 'test-report.md', size: 100, createdAt: 1, sha256: '0'.repeat(64) }];
  const list = managedChecklist('交付测试报告', [], task, true);
  assert.equal(list.find(i => i.kind === 'file')?.status, 'missing');
  task.publicationArtifacts[0].sha256 = createHash('sha256').update(managedTestReport(tests)).digest('hex');
  assert.deepEqual(managedChecklist('交付 README.md 和测试报告', [], task, true)
    .filter(i => i.kind === 'file').map(i => i.status), ['missing', 'passed']);
  assert.deepEqual(managedChecklist('交付 test-report.md', [], task, true)
    .filter(i => i.kind === 'file').map(i => i.status), ['passed']);
});

for (const privateBuild of [false, true]) test(privateBuild
  ? 'explicit local builds keep evidence off the network and out of the code patch'
  : 'managed work on a real isolated checkout delivers the requested build and observed checks back to the original post', async t => {
  const temp = await realpath(await mkdtemp(join(tmpdir(), 'aia-evidence-')));
  t.after(() => rm(temp, { recursive: true, force: true, maxRetries: 3 }));
  const source = join(temp, 'source');
  await mkdir(source);
  const git = (...args: string[]) => execFileSync('git', ['-c', 'core.hooksPath=/dev/null', ...args],
    { cwd: source, encoding: 'utf8', windowsHide: true });
  git('init', '--quiet');
  git('config', 'core.autocrlf', 'false');
  await writeFile(join(source, 'result'), 'original\n');
  await writeFile(join(source, '.gitignore'), 'app/build/\n');
  await writeFile(join(source, 'check.test.cjs'), "require('node:assert/strict').equal(require('node:fs').readFileSync('result','utf8').trim(), 'updated'); console.log('check-executed');\n");
  git('add', '.');
  git('-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.test', 'commit', '--no-gpg-sign', '--quiet', '-m', 'base');
  await writeFile(join(source, 'result'), 'private draft\n');
  const files = new RoomAttachments(join(temp, 'uploads'));
  const server = createServer((req, res) => void files.handle(req, res)).listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => { server.closeAllConnections(); server.close(); });
  const address = server.address();
  assert.ok(address && typeof address === 'object');
  const origin = 'http://127.0.0.1:' + address.port;
  const { projectId, messageId, board, take, reply, writer, key } = court(source, files,
    '【改动】修复功能，交付 Debug APK 和测试报告。' + (privateBuild ? '请勿上传文件。' : '') + '\nnode --test check.test.cjs');
  const assigned: CollabAssignment = take(8);
  const apk = apkFixture();
  const worker = new CollaborationWorker({
    allowedRoots: [source], collaborationRoots: [source], worktreeStore: join(temp, 'store'), relayUrl: origin.replace('http:', 'ws:') + '/ws',
    runtimeName: 'codex', collaborationPermissionMode: 'full', isBusy: () => false,
    createRuntime(cwd, _mode, _search, readOnly, publication, _model, _approval, requestedChecks) {
      const codex = new CodexAppServer({ runtimeCwd: cwd, publication, readOnly, requestedChecks });
      codex.ensureStarted = async () => {};
      codex.rpcRaw = async method => method === 'config/read' ? { config: {} }
        : method === 'thread/start' ? { thread: { id: 'thread' } } : { turn: { id: 'turn' } };
      const start = codex.startTurn.bind(codex);
      codex.startTurn = async options => {
        const reply = await start(options);
        const turn = { threadId: 'thread', turnId: 'turn' };
        const apkDir = join(cwd, 'app', 'build', 'outputs', 'apk', 'debug');
        const build = { type: 'commandExecution', cwd, id: 'build', command: './gradlew :app:assembleDebug' };
        await writeFile(join(cwd, 'result'), 'updated\n');
        codex.handleNotification('item/started', { ...turn, item: build });
        await mkdir(apkDir, { recursive: true });
        await writeFile(join(apkDir, 'app-debug.apk'), apk);
        await writeFile(join(apkDir, 'private.jks'), 'not evidence');
        if (privateBuild) await writeFile(join(cwd, '.aianywhere-evidence', 'private.txt'), 'private-result');
        codex.handleNotification('item/completed', { ...turn, item: { ...build, status: 'completed', exitCode: 0 } });
        const check = { type: 'commandExecution', cwd, id: 'test', command: 'node --test check.test.cjs' };
        codex.handleNotification('item/started', { ...turn, item: check });
        const checkOutput = execFileSync(process.execPath, ['--test', 'check.test.cjs'], {
          cwd, windowsHide: true, encoding: 'utf8', env: { ...process.env, NODE_TEST_CONTEXT: undefined },
        });
        assert.match(checkOutput, /check-executed/);
        codex.handleNotification('item/completed', { ...turn, item: { ...check, status: 'completed', exitCode: 0, aggregatedOutput: 'private-output' } });
        codex.handleNotification('item/completed', { ...turn, item: { type: 'agentMessage', phase: 'final_answer', text: 'Implemented' } });
        codex.handleNotification('turn/completed', turn);
        return reply;
      };
      return codex;
    },
    send(frame) {
      const { action, payload, requestId } = frame;
      let data: unknown = {};
      if (action === 'collab.claim') data = { assignment: assigned };
      if (action === 'collab.worktreeReady') board.recordWorktree(writer, key, payload);
      if (action === 'collab.workerArtifactGrant') data = files.grant(projectId, () => true, board.workerArtifactScope(writer, key, payload));
      if (action === 'collab.finish') board.finish(writer, key, payload);
      queueMicrotask(() => {
        worker.accept({ type: 'relay.response', requestId, ok: true, data });
        if (action === 'collab.finish') worker.close();
      });
      return true;
    },
  });
  await worker.run();
  const work = board.list().projects[0].tasks.find(row => row.id === assigned.task.id)!;
  assert.equal(work.status, 'completed', work.result);
  assert.equal(work.artifactIssue, undefined);
  assert.equal(work.roomMessageId, messageId);
  if (privateBuild) {
    assert.equal(work.publicationArtifacts, undefined);
    assert.deepEqual(files.list(projectId), []);
    assert.doesNotMatch(board.taskPatch(projectId, work.id).content, /private-result|private\.txt|app-debug\.apk/);
    return;
  }
  assert.deepEqual(work.publicationArtifacts?.map(file => file.name).sort(), ['app-debug.apk', 'test-report.md']);
  const grant = files.grant(projectId, () => true);
  for (const file of work.publicationArtifacts!) {
    const download = await fetch(origin + grant.url + '/' + file.id, { headers: { Authorization: 'Bearer ' + grant.token } });
    const bytes = Buffer.from(await download.arrayBuffer());
    assert.equal(download.status, 200);
    assert.equal(createHash('sha256').update(bytes).digest('hex'), file.sha256);
    if (file.name.endsWith('.apk')) {
      assert.equal(file.proofKind, 'apk');
      assert.deepEqual(bytes, apk);
    } else {
      assert.match(bytes.toString(), /node --test check\.test\.cjs.*0/);
      assert.doesNotMatch(bytes.toString(), /private|Implemented|identity:|[\\/]/);
    }
  }
  assert.deepEqual(work.publicationTests, [{ command: 'node --test check.test.cjs', exitCode: 0 }]);
  assert.ok(work.worktreePatchHash);
  const review = reply(2, '验收通过\n已核对测试与成果');
  assert.equal(review.roomMessageId, messageId);
  const summary = reply(0, '汇总完毕');
  assert.equal(summary.roomManaged?.verdict, 'passed');
  assert.equal(summary.roomMessageId, messageId);
  assert.equal(summary.roomManaged?.checklist?.filter(i => i.kind === 'file' && i.status === 'passed').length, 2);
  assert.equal(await readFile(join(source, 'result'), 'utf8'), 'private draft\n');
});
