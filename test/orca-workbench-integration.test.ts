import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { deliverPublication, verifiedPublicationPr } from '../src/connector/publication-delivery.js';
import { applyPrerequisitePatches, captureWorktreePatch, git, prepareTaskWorktree, worktreeHandoff } from '../src/connector/git-worktree.js';
import { workerReport } from '../src/connector/publication-execution.js';
import { WORKER_EVIDENCE_DIR } from '../src/shared/room-attachments.js';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import type { PubMember } from '../src/server/task-publications.js';

for (const github of [undefined, { repo: 'example/aianywhere', base: 'main' }]) test(
  github ? 'PR status refresh keeps the verified commit and can archive only once GitHub reports a merge' :
    'a manually edited Run claims isolated candidates, answers a Worker once, reviews only the chosen patch and delivers a repeatable Git commit', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'anywhere-orca-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const repository = join(directory, 'repository');
  const store = join(directory, 'worktrees');
  await mkdir(repository);
  const signal = new AbortController().signal;
  const runGit = async (args: string[]) => (await git(repository, args, signal)).stdout.toString().trim();
  await runGit(['init']);
  await writeFile(join(repository, 'feature.txt'), 'baseline\n');
  await runGit(['add', '--', 'feature.txt']);
  await runGit(['-c', 'user.name=Orca Fixture', '-c', 'user.email=orca@example.test', 'commit', '--no-gpg-sign', '-m', 'Base']);
  const base = await runGit(['rev-parse', 'HEAD']);
  const members: PubMember[] = ['codex', 'claude', 'agy'].map(id => ({
    id, name: id, aliases: [], runtime: id, online: true, publicationRead: true, publicationWrite: id !== 'agy', publicationDelivery: id !== 'agy', publicationBaseline: base,
  }));
  const identity = (id: string) => 'approved-' + id;
  const board = new CollaborationBoard(join(directory, 'board.json'), () => [], { agents: () => members, identityForRoute: identity });
  const projectId = board.edit('collab.createProject', { name: 'Orca fixture' }, identity).project.id;
  const author = { id: 'author', name: 'Author' };
  const runId = randomUUID();
  const read = () => board.list().projects[0];
  const run = () => read().publications![0];
  for (const { id } of members) {
    board.edit('collab.configureMember', { projectId, deviceId: id, enabled: true, workspace: repository }, identity);
  }
  board.edit('collab.configureCoordinator', { projectId, coordinatorId: 'codex' }, identity);
  board.publication('collab.publishTask', { projectId, messageId: runId, goal: 'Improve feature', manual: true, mode: 'compare' }, author);
  assert.equal(run().coordinatorId, 'codex');
  const input = { projectId, publicationId: runId, revision: 1 };
  board.publication('collab.updatePublicationPlan', { ...input, plan: {
    reviewerId: 'agy',
    steps: ['codex', 'claude'].map(id => ({
      key: id, title: id + ' alternative', assigneeId: id, permission: 'write',
      paths: ['feature.txt'], dependsOn: [], deliverable: 'Patch and tests',
    })),
    layout: { codex: { x: 20, y: 20 }, claude: { x: 20, y: 120 } },
  } }, author);
  assert.throws(() => board.publication('collab.confirmPublication', input, author), /stale/);
  const revision = { ...input, revision: 2 };
  board.publication('collab.confirmPublication', revision, author);
  board.publication('collab.confirmPublication', revision, author);
  const capabilities = { publicationRead: true, publicationWrite: true, workerReplies: true, publicationDelivery: true };
  const claim = (device: string) => board.claim(device, identity(device), true, capabilities).assignment;
  const first = claim('codex')!;
  const second = claim('claude')!;
  assert.ok(first && second);
  assert.deepEqual(first.patches ?? [], []);
  assert.deepEqual(second.patches ?? [], []);
  const tree = (await prepareTaskWorktree(repository, first, signal, store))!;
  const secondTree = (await prepareTaskWorktree(repository, second, signal, store))!;
  assert.notEqual(tree.path, secondTree.path);
  const work = { projectId, taskId: first.task.id, claimId: first.claimId };
  board.recordWorktree('codex', identity('codex'), { ...work, path: tree.path, base: tree.base, branch: tree.branch });
  const question = { ...work, eventId: randomUUID(), event: 'ask', message: 'Can this replace the old text?' };
  assert.equal(board.workerEvent('codex', identity('codex'), question).changed, true);
  assert.equal(board.workerEvent('codex', identity('codex'), question).changed, false);
  assert.throws(() => board.workerEvent('codex', 'wrong-identity', question), /claim_mismatch/);
  assert.throws(() => board.replyWorkerEvent({ ...question, reply: 'Yes' }, 'another member'), /author_required/);
  assert.throws(() => board.finish('codex', identity('codex'), { ...work, status: 'completed', result: 'premature' }), /reply_pending/);
  board.replyWorkerEvent({ ...question, reply: 'Yes' }, author.id);
  assert.equal(board.workerEvent('codex', identity('codex'), question).reply, 'Yes');
  const escalation = { ...work, eventId: randomUUID(), event: 'escalation', message: 'The scope may need another file' };
  assert.equal(board.workerEvent('codex', identity('codex'), escalation).changed, true);
  board.replyWorkerEvent({ ...escalation, reply: 'Keep the approved scope' }, author.id);
  assert.equal(board.workerEvent('codex', identity('codex'), escalation).reply, 'Keep the approved scope');
  assert.deepEqual(read().tasks.find(task => task.id === work.taskId)?.allowedPaths, ['feature.txt']);

  await writeFile(join(tree.path, 'feature.txt'), 'winner\n');
  await writeFile(join(secondTree.path, 'feature.txt'), 'other candidate\n');
  await mkdir(join(tree.path, WORKER_EVIDENCE_DIR));
  await writeFile(join(tree.path, WORKER_EVIDENCE_DIR, 'tests.log'), 'Actual fixture output');
  tree.evidence = true;
  const handoff = await worktreeHandoff(tree, 'Verified patch', signal, ['feature.txt']);
  assert.ok(handoff.worktreePatchHash);
  assert.doesNotMatch(handoff.result, /tests\.log/);
  const patch = await captureWorktreePatch(tree, base, signal, false, ['feature.txt']);
  const patchHash = createHash('sha256').update(patch).digest('hex');
  assert.equal(handoff.worktreePatchHash, patchHash);
  board.finish('codex', identity('codex'), {
    ...work, status: 'completed', result: 'Verified patch', worktreePatchHash: patchHash, worktreePatch: patch.toString(),
  });
  board.finish('claude', identity('claude'), {
    projectId, taskId: second.task.id, claimId: second.claimId, status: 'failed', result: 'Fixture check failed',
  });
  const retryCandidate = () => board.edit('collab.retryTask', { projectId, taskId: second.task.id }, identity, [], author.id);
  retryCandidate();
  assert.equal(claim('agy'), null);
  assert.throws(() => board.publication('collab.choosePublicationCandidate', { ...revision, taskId: first.task.id, patchHash: 'incorrect' }, author), /invalid_candidate/);
  board.publication('collab.choosePublicationCandidate', { ...revision, taskId: first.task.id, patchHash }, author);
  assert.equal(read().tasks.find(task => task.id === second.task.id)?.result, 'collab_publication_candidate_superseded');
  assert.throws(retryCandidate, /candidate_superseded/);
  assert.equal(claim('claude'), null);
  const review = claim('agy')!;
  assert.deepEqual(review.task.prerequisiteIds, [first.task.id]);
  assert.deepEqual(review.patches?.map(value => value.taskId), [first.task.id]);
  board.finish('agy', identity('agy'), {
    projectId, taskId: review.task.id, claimId: review.claimId, status: 'completed',
    result: JSON.stringify({ decision: 'pass', evidence: 'Compared the chosen patch only' }),
  });
  const deliveryRequest = { ...revision, github };
  members[0].publicationDelivery = false;
  assert.throws(() => board.publication('collab.deliverPublication', deliveryRequest, author), /connector_update_required/);
  members[0].publicationDelivery = true;
  board.publication('collab.deliverPublication', deliveryRequest, author);
  board.publication('collab.deliverPublication', deliveryRequest, author);
  const delivery = claim('codex')!;
  assert.equal(delivery.task.publicationRole, 'delivery');
  const deliveryTree = (await prepareTaskWorktree(repository, delivery, signal, store))!;
  await applyPrerequisitePatches(deliveryTree, delivery.patches!, signal);
  const localTask = { ...delivery.task, deliveryTarget: undefined };
  let receipt = await deliverPublication(deliveryTree, localTask, signal);
  assert.deepEqual(await deliverPublication(deliveryTree, localTask, signal), receipt);
  assert.equal(await runGit(['show', receipt.commit + ':feature.txt']), 'winner');
  assert.equal(await runGit(['show', 'HEAD:feature.txt']), 'baseline');
  board.recordWorktree('codex', identity('codex'), { projectId, taskId: delivery.task.id, claimId: delivery.claimId,
    path: deliveryTree.path, branch: deliveryTree.branch, base: deliveryTree.base });
  const finishDelivery = (claimId: string, recoveredDelivery?: true) => board.finish('codex', identity('codex'), { projectId, taskId: delivery.task.id,
    claimId, status: 'completed', result: 'Verified commit', deliveryReceipt: receipt, recoveredDelivery });
  if (github) {
    await runGit(['remote', 'add', 'origin', 'https://github.com/example/aianywhere.git']);
    await runGit(['remote', 'set-url', '--add', '--push', 'origin', 'git@github.com:example/aianywhere.git']);
    await runGit(['remote', 'set-url', '--add', '--push', 'origin', 'git@github.com:other/unrelated.git']);
    await assert.rejects(deliverPublication(deliveryTree, delivery.task, signal), /remote_mismatch/);
    const row = { url: 'https://github.com/example/aianywhere/pull/27', state: 'OPEN', isDraft: true, isCrossRepository: false,
      headRefOid: receipt.commit, headRefName: receipt.branch, baseRefName: github.base, statusCheckRollup: [{ status: 'QUEUED' }] };
    receipt = { ...receipt, ...verifiedPublicationPr(row, github, receipt.commit, receipt.branch) };
    assert.equal(receipt.prStatus?.state, 'draft');
    assert.equal(receipt.prStatus?.checks, 'pending');
    board.disconnected(delivery.claimId);
    members[0].publicationBaseline = '1'.repeat(40);
    board.edit('collab.retryTask', { projectId, taskId: delivery.task.id }, identity, [], author.id);
    const recovered = claim('codex')!;
    assert.equal(recovered.task.id, delivery.task.id);
    assert.equal(recovered.task.worktree, undefined);
    assert.deepEqual(recovered.patches, delivery.patches);
    assert.throws(() => finishDelivery(recovered.claimId), /invalid_receipt/);
    finishDelivery(recovered.claimId, true);
    assert.throws(() => board.publication('collab.archivePublication', { ...revision, mergeVerified: true }, author), /not_ready/);
    assert.throws(() => board.publication('collab.refreshPublicationDelivery', revision, { id: 'another', name: 'Another' }), /author_required/);
    board.publication('collab.refreshPublicationDelivery', revision, author);
    board.publication('collab.refreshPublicationDelivery', revision, author);
    const refresh = claim('codex')!;
    assert.equal(refresh.task.id, delivery.task.id);
    assert.equal(refresh.task.workspaceEdits, false);
    assert.equal(refresh.task.worktreeMode, 'off');
    assert.deepEqual(refresh.task.deliveryReceipt, receipt);
    assert.deepEqual(refresh.patches ?? [], []);
    assert.throws(() => verifiedPublicationPr({ ...row, headRefOid: '2'.repeat(40) }, github, receipt.commit, receipt.branch), /pr_mismatch/);
    assert.throws(() => verifiedPublicationPr({ ...row, isCrossRepository: true }, github, receipt.commit, receipt.branch), /pr_mismatch/);
    assert.equal(verifiedPublicationPr({ ...row, statusCheckRollup: null }, github, receipt.commit, receipt.branch).prStatus.checks, 'none');
    const merged = { ...row, state: 'MERGED', isDraft: false, statusCheckRollup: [{ status: 'COMPLETED', conclusion: 'SUCCESS' }] };
    receipt = { ...receipt, ...verifiedPublicationPr(merged, github, receipt.commit, receipt.branch, receipt.pr) };
    assert.equal(receipt.prStatus?.checks, 'passed');
    finishDelivery(refresh.claimId);
  } else finishDelivery(delivery.claimId);
  board.publication('collab.archivePublication', revision, author);
  assert.ok(run().archivedAt);
  const restored = new CollaborationBoard(join(directory, 'board.json'), () => [], { agents: () => members, identityForRoute: identity });
  assert.deepEqual(restored.list().projects[0].tasks.find(task => task.id === delivery.task.id)?.deliveryReceipt, receipt);
});

test('Worker report parsing accepts a structured event and keeps ordinary prose as the final handoff', () => {
  assert.deepEqual(workerReport('{"event":"ask","message":" Need a decision "}'), { event: 'ask', message: 'Need a decision' });
  assert.deepEqual(workerReport('```json\n{"event":"escalation","message":"Scope change"}\n```'), { event: 'escalation', message: 'Scope change' });
  assert.deepEqual(workerReport('{"event":"worker_done","message":"Done","artifacts":["reports/tests.log"]}'),
    { event: 'worker_done', message: 'Done', artifacts: ['reports/tests.log'] });
  assert.equal(workerReport('Result: {"event":"ask","message":"quoted data"}'), undefined);
});

test('GitHub delivery ownership is exclusive across projects targeting the same normalized repository and base', () => {
  const base = 'a'.repeat(40);
  const members = ['first', 'second', 'reviewer'].map(id => ({ id, name: id, aliases: [], online: true,
    publicationRead: true, publicationWrite: id !== 'reviewer', publicationDelivery: id !== 'reviewer', publicationBaseline: base }));
  const identity = (id: string) => 'fixture-' + id;
  const board = new CollaborationBoard(null, () => [], { agents: () => members, identityForRoute: identity });
  const author = { id: 'owner', name: 'Owner' };
  const capabilities = { publicationRead: true, publicationWrite: true, publicationDelivery: true };
  const claim = (id: string) => board.claim(id, identity(id), true, capabilities).assignment;
  const patch = 'diff --git a/src.ts b/src.ts\n--- a/src.ts\n+++ b/src.ts\n@@ -1 +1 @@\n-before\n+after\n';
  for (const worker of ['first', 'second']) {
    const projectId = board.edit('collab.createProject', { name: worker }, identity).project.id;
    for (const id of [worker, 'reviewer']) board.edit('collab.configureMember', { projectId, deviceId: id,
      enabled: true, workspace: '/workspace/' + worker }, identity);
    const publicationId = randomUUID();
    board.publication('collab.publishTask', { projectId, messageId: publicationId, goal: worker, manual: true }, author);
    board.publication('collab.updatePublicationPlan', { projectId, publicationId, revision: 1,
      plan: { reviewerId: 'reviewer', steps: [{ key: 'fix', title: 'Fix', assigneeId: worker, permission: 'write',
        paths: ['src.ts'], dependsOn: [], deliverable: 'Patch' }] } }, author);
    const request = { projectId, publicationId, revision: 2 };
    board.publication('collab.confirmPublication', request, author);
    const work = claim(worker)!;
    const workAddress = { projectId, taskId: work.task.id, claimId: work.claimId };
    board.recordWorktree(worker, identity(worker), { ...workAddress, base, path: '/trees/' + worker, branch: 'task-' + worker });
    board.finish(worker, identity(worker), { ...workAddress, status: 'completed', result: 'Fixed',
      worktreePatch: patch, worktreePatchHash: createHash('sha256').update(patch).digest('hex') });
    const review = claim('reviewer')!;
    board.finish('reviewer', identity('reviewer'), { projectId, taskId: review.task.id, claimId: review.claimId, status: 'completed',
      result: JSON.stringify({ decision: 'pass', evidence: 'Verified independent changes' }) });
    board.publication('collab.deliverPublication', { ...request, github: {
      repo: worker === 'first' ? 'Org/Repo' : 'org/repo', base: 'main',
    } }, author);
  }
  const running = claim('first')!;
  assert.equal(running.task.publicationRole, 'delivery');
  assert.equal(claim('second'), null);
  board.disconnected(running.claimId);
  assert.equal(claim('second')?.task.publicationRole, 'delivery');
});
