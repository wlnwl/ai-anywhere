import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { mkdir, mkdtemp, readFile, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CollaborationWorker } from '../src/connector/collaboration-worker.js';
import { commandStage, ManagedActivity } from '../src/connector/managed-activity.js';
import { activityWarning, nextPulse } from '../src/server/managed-control.js';
import { transferPaths, type ManagedActivity as Pulse } from '../src/shared/managed-policy.js';
import type { CollabAssignment, CollabTask } from '../src/shared/collaboration.js';
import type { BridgeFrame } from '../src/shared/protocol.js';

test('managed stages use separate clocks for real progress, transport and long builds', () => {
  const now = 1_800_000;
  const activity: Pulse = {stage:'build', sequence:4, heartbeatAt:now, progressAt:now-5*60_000};
  const task = {roomManaged:{activity}} as CollabTask;
  assert.equal(activityWarning(task, now), undefined);
  activity.stage = 'model';
  assert.equal(activityWarning(task, now), 'stalled');
  activity.stage = 'test';
  assert.equal(activityWarning(task, now), undefined);
  activity.stage = 'download';
  activity.progressAt = now - 13*60_000;
  assert.equal(activityWarning(task, now), 'stalled');
  assert.equal(nextPulse(activity,{stage:'download', sequence:4},now+50_000)?.progressAt, activity.progressAt);
  activity.stage = 'approval';
  assert.equal(activityWarning(task, now), undefined);
  assert.equal(activityWarning(task, now + 95_000), 'heartbeat');
  task.roomManaged!.deadline = now;
  assert.equal(activityWarning(task, now), 'deadline');
  assert.equal(commandStage('./gradlew assembleDebug',false),'build');
  assert.equal(commandStage('curl -fsS example.org',false),'download');
  assert.equal(commandStage('npm test',true),'test');
  assert.equal(commandStage('git status',false),'tool');
});

test('no preservation with an open command, an approval or an unknown terminal state', () => {
  const a = new ManagedActivity(async () => {});
  assert.equal(a.canPreserve,false);
  a.tool('tool');
  a.fail();
  assert.equal(a.canPreserve,false);
  a.toolDone();
  assert.equal(a.canPreserve,true);
  a.deny();
  assert.equal(a.canPreserve,false);
  a.close();
});

test('controlled transfer accepts a regular patch only, never metadata, credentials or renamed files', () => {
  const patch = 'diff --git a/file b/file\n--- a/file\n+++ b/file\n@@ -1 +1 @@\n-a\n+b\n';
  assert.deepEqual(transferPaths(patch), ['file']);
  for (const path of ['.env','test/../other','foo/.git/bar','a/credentials.cfg','data.pem','foo\\bar','a*','foo//bar','secrets/f.txt'])
    assert.equal(transferPaths(patch.replaceAll('file',path)),undefined, path);
  assert.equal(transferPaths(patch + patch), undefined);
  assert.equal(transferPaths(patch.replace('--- a/', 'new file mode 100644\n--- a/')), undefined);
  assert.equal(transferPaths(patch.replace('b/file','b/foo')), undefined);
});

test('after a stopped turn the connector snapshots the work under lock and resumes on a fresh worktree', async t => {
  const temp = await realpath(await mkdtemp(join(tmpdir(),'aia-handoff-')));
  t.after(() => rm(temp, {recursive:true,force:true,maxRetries:3}));
  const root = join(temp,'source');
  await mkdir(root);
  const git = (...args:string[]) => execFileSync('git',['-c','core.hooksPath=/dev/null',...args],
    {cwd:root,windowsHide:true,encoding:'utf8'}).trim();
  git('init','--quiet');
  git('config','core.autocrlf','false');
  await writeFile(join(root,'file.txt'),'baseline\n');
  await writeFile(join(root,'proof.test.cjs'),"require('node:assert/strict').equal(require('node:fs').readFileSync('file.txt','utf8'), 'repaired\\n');\n");
  git('add','.');
  git('-c','user.name=Fixture','-c','user.email=fixture@example.test','commit','-qm','base','--no-gpg-sign');
  const base = git('rev-parse','HEAD');
  await writeFile(join(root,'file.txt'),'personal draft\n');
  const original: CollabAssignment = {
    workspace:root,projectId:'project',projectName:'Test',context:'',files:[],previousResults:[],
    claimId:'first',largePatchesSupported:true,managedControl:{remainingMs:120_000,preserveWork:true},
    task:{id:'original',title:'edit',roomMessageId:'post',roomBotId:'works',instructions:'test',
      targetDeviceId:'pc',deviceId:'pc',fileIds:[],status:'running',result:'',createdAt:1,updatedAt:1,
      worktreeMode:'required',workspaceEdits:true,roomManaged:{phase:'work',attempt:1}},
  };
  const trees = new Set<string>();
  let exitConfirmed = false;
  async function execute(assignment:CollabAssignment, step:'stop'|'repair'|'unknown'|'extra'|'verify') {
    let finished: BridgeFrame | undefined;
    let claimed = false;
    const worker = new CollaborationWorker({
      allowedRoots:[root], collaborationRoots:[root], worktreeStore:join(temp,'store'),
      runtimeName:'codex',collaborationPermissionMode:'full',isBusy:()=>false,
      createRuntime(cwd) {
        assert.notEqual(root,cwd);
        assert.ok(!trees.has(cwd));
        trees.add(cwd);
        return new class extends EventEmitter {
          async ensureStarted() {}
          async startTurn(turn:BridgeFrame) {
            const emit = (event:string,payload:BridgeFrame) => this.emit('turn-event',
              {event,requestId:turn.requestId,payload:{threadId:'t',turnId:'turn',...payload}});
            emit('turn.started',{});
            if (step === 'stop' || step === 'unknown') {
              await writeFile(join(cwd,'file.txt'),'partial\n');
              emit('turn.ended',{reason:'failed',error:'HTTP 429'});
            } else {
              if (step === 'verify') {
                assert.match(turn.text,/补证任务/);
                assert.equal(await readFile(join(cwd,'file.txt'),'utf8'),'repaired\n');
              } else {
                assert.match(turn.text,/候补接管/);
                assert.equal(await readFile(join(cwd,'file.txt'),'utf8'),'partial\n');
                await writeFile(join(cwd,'file.txt'),'repaired\n');
              }
              if (step === 'extra') await writeFile(join(cwd,'other.txt'),'out of scope');
              emit('tool.started',{runningCheck:true});
              const probe = spawnSync(process.execPath,['--test','proof.test.cjs'],{
                cwd,windowsHide:true,encoding:'utf8',env:{...process.env,NODE_TEST_CONTEXT:undefined},
              });
              emit('tool.completed',{testEvidence:{command:'node --test proof.test.cjs',exitCode:probe.status}});
              emit('turn.final',{text:'repaired'});
              emit('turn.ended',{reason:'completed'});
            }
            return {threadId:'t'};
          }
          async readTurnDiff(): Promise<never> { throw Error('unexpected diff'); }
          async respondApproval(): Promise<never> { throw Error('unexpected approval'); }
          async stopTurn() { return {stopped:true}; }
          async closeForHandoff() { return exitConfirmed = step === 'stop'; }
          async close() {}
        }();
      },
      send(frame) {
        if (frame.action === 'collab.claim') { assert.ok(!claimed); claimed = true; }
        if (frame.action === 'collab.finish') finished = frame.payload;
        queueMicrotask(() => {
          worker.accept({type:'relay.response',requestId:frame.requestId,ok:true,
            data:frame.action === 'collab.claim' ? {assignment} : {}});
          if (finished) worker.close();
        });
        return true;
      },
    });
    await worker.run();
    assert.ok(finished);
    return finished;
  }
  const uncertain = await execute({...original,claimId:'unknown'},'unknown');
  assert.ok(!uncertain.writerStopped && !uncertain.worktreePatch);
  const first = await execute(original,'stop');
  assert.ok(exitConfirmed);
  assert.equal(first.status,'failed');
  assert.equal(first.writerStopped,true,first.result);
  assert.match(first.worktreePatch, /-baseline\n\+partial/);
  const transfer = {hash:first.worktreePatchHash,base,sourceId:original.task.id,routeId:'other',paths:['file.txt']};
  const next:CollabAssignment = {...original,claimId:'second',managedControl:{remainingMs:90_000,preserveWork:false},
    patches:[{taskId:original.task.id,base,content:first.worktreePatch}],
    task:{...original.task,id:'rev',deviceId:'other',gitBaseline:base,
      handover:{from:'pc',to:'other',at:Date.now(),reason:'reviewed stop'},
      roomManaged:{phase:'work',attempt:2,priorWorkId:original.task.id,transfer}}};
  const backup = await execute(next,'repair');
  assert.equal(backup.status,'completed',backup.result);
  assert.match(backup.worktreePatch, /-baseline\n\+repaired/);
  assert.equal(backup.publicationTests[0].exitCode,0);
  const proof = await execute({...original,claimId:'proof',managedControl:{remainingMs:60_000,preserveWork:false},
    patches:[{taskId:next.task.id,base,content:backup.worktreePatch}],
    task:{...original.task,id:'proof',roomManaged:{phase:'work',attempt:2,recovery:'verify',priorWorkId:next.task.id}}},'verify');
  assert.equal(proof.status,'completed',proof.result);
  assert.equal(proof.worktreePatchHash,backup.worktreePatchHash);
  assert.equal(proof.publicationTests[0].exitCode,0);
  const extra = await execute({...next,claimId:'extra'},'extra');
  assert.equal(extra.status,'failed');
  assert.ok(!extra.worktreePatch);
  assert.equal(git('rev-parse','HEAD'),base);
  assert.equal(await readFile(join(root,'file.txt'),'utf8'),'personal draft\n');
  assert.equal(trees.size,5);
});
