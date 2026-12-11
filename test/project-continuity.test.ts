import test from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

function fixture(file: string | null = null) {
  const agents = Array.from({length:9}, (_, n) => ({ id:'pc-'+n, name:'Dev '+n, runtime:n===7?'antigravity':'codex', online:true, aliases:[] }));
  const keys = new Map(agents.map(a=>[a.id,randomUUID()]));
  const identity = (id: string) => keys.get(id)!;
  const open = () => new CollaborationBoard(file, () => [], { agents:()=>agents,identityForRoute:identity });
  const board = open();
  const project = board.edit('collab.createProject',{name:'demo',roomTemplate:'three-provinces',coordinatorRouteId:'pc-0',
    workerRouteIds: agents.slice(1).map(a=>a.id), workspacesByRoute:Object.fromEntries(agents.map(a=>[a.id,'/source']))},identity,agents).project;
  const projectId = project.id;
  board.edit('collab.configureCoordinator',{projectId,coordinatorId:project.coordinatorId,managed:true,managedWorkspace:'/source'},identity,agents);
  const edit = (action:string, data:object, owner=true) => board.edit('collab.'+action,{projectId,...data},identity,agents,'owner',owner).project;
  const post = () => board.sendRoomMessage({projectId,text:'检查代码',messageId:randomUUID()}, {id:'owner',name:'Owner',isOwner:true}, agents,identity);
  const take = (n:number) => board.claim('pc-'+n,identity('pc-'+n),true,{managedResume:true,publicationWrite:true}).assignment;
  const finish = (a:CollabAssignment,result:string,status='completed') => board.finish(a.task.deviceId!, identity(a.task.deviceId!),
    {projectId, taskId:a.task.id, claimId:a.claimId, status,result});
  return {board,open,edit,post,take,finish,keys,agents,projectId};
}

test('project knowledge survives restart, owner edits are versioned and scoped to new assignments', t=>{
  const dir=mkdtempSync(join(tmpdir(),'memory-'));
  t.after(()=>rmSync(dir,{recursive:true,force:true}));
  const f=fixture(join(dir,'saved.json'));
  const fact={kind:'rule',text:'verified JDK 21'};
  assert.throws(()=>f.edit('saveMemory',fact,false),/forbidden/);
  const item=f.edit('saveMemory',fact).memory![0];
  assert.equal(f.open().list().projects[0].memory![0].text,fact.text);
  const other = f.board.edit('collab.createProject',{name:'other'},()=>undefined).project;
  assert.equal(other.memory,undefined);
  assert.throws(()=>f.board.edit('collab.saveMemory',{projectId:other.id,...fact,id:item.id,expectedAt:item.updatedAt},
    ()=>undefined,[],'owner',true),/conflict/);
  const revised=f.edit('saveMemory',{...fact,text:'new fact',id:item.id,expectedAt:item.updatedAt}).memory![0];
  assert.throws(()=>f.edit('deleteMemory',{id:item.id,expectedAt:item.updatedAt}),/conflict/);
  f.post();
  const a=f.take(1)!;
  assert.match(a.context,/new fact/);
  f.finish(a,'draft');
  f.edit('deleteMemory',{id:revised.id,expectedAt:revised.updatedAt});
  assert.doesNotMatch(f.take(2)!.context,/new fact/);
  assert.equal(f.open().list().projects[0].memory!.length,0);
});

test('only authorized failovers can take an offline office and complete the original thread',()=>{
  const f=fixture();
  assert.throws(()=>f.edit('setFailover',{routes:['pc-7']},false),/forbidden/);
  assert.throws(()=>f.edit('setFailover',{routes:['api:unknown']}),/invalid/);
  f.edit('setFailover',{routes:['pc-7','pc-6']});
  f.agents[1].online=false;
  f.post();
  assert.equal(f.take(6),null);
  const draft=f.take(7)!;
  assert.equal(draft.task.handover?.from,'pc-1');
  assert.equal(draft.task.deviceId,'pc-7');
  assert.equal(f.take(1),null);
  f.finish(draft,'检查范围');
  f.finish(f.take(2)!,'准行\n按方案进行');
  f.finish(f.take(0)!,'@兵部 只读检查');
  f.finish(f.take(6)!,'检查结果');
  f.finish(f.take(2)!,'验收通过\n检查完成');
  f.finish(f.take(0)!,'汇总');
  assert.equal(f.board.list().projects[0].tasks.at(-1)!.roomManaged?.verdict,'passed');
});

test('expired read is fenced and handed over, a stale key never gets a claim',()=>{
  const f=fixture();
  f.edit('setFailover',{routes:['pc-7','pc-6']});
  f.post();
  const original=f.take(1)!;
  assert.ok(f.board.holdManagedClaim(original.claimId));
  assert.equal(f.take(7),null);
  f.board.disconnected(original.claimId);
  f.keys.set('pc-7',randomUUID());
  assert.equal(f.take(7),null);
  const backup=f.take(6)!;
  assert.notEqual(backup.claimId,original.claimId);
  assert.throws(()=>f.finish(original,'late'),/claim/);
  f.finish(backup,'ok');
});

test('read quota failure reroutes once, an uncertain write stays on its original worktree',()=>{
  const f=fixture();
  f.edit('setFailover',{routes:['pc-7']});
  f.post();
  f.finish(f.take(1)!,'HTTP 429 quota','failed');
  f.finish(f.take(7)!,'draft');
  f.finish(f.take(2)!,'准行\n已读');
  f.finish(f.take(0)!,'@工部 【改动】写回测试');
  const write=f.take(8)!;
  assert.equal(write.task.workspaceEdits,true);
  f.board.holdManagedClaim(write.claimId);
  f.board.disconnected(write.claimId);
  assert.equal(f.take(7),null);
  assert.equal(f.board.list().projects[0].tasks.find(task=>task.id===write.task.id)?.status,'failed');
});
