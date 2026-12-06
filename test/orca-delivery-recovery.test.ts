import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { applyPrerequisitePatches, git, prepareTaskWorktree } from '../src/connector/git-worktree.js';
import { deliverPublication, recoverPublicationDelivery } from '../src/connector/publication-delivery.js';
import type { CollabAssignment } from '../src/shared/collaboration.js';

test('recovers a lost PR receipt from the approved commit after the registered checkout advances', async t => {
  const directory = await realpath(await mkdtemp(join(tmpdir(), 'aianywhere-orca-delivery-recovery-')));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const cwd = join(directory, 'repo');
  await mkdir(cwd);
  const signal = new AbortController().signal;
  const gitText = async (...args: string[]) => (await git(cwd, args, signal)).stdout.toString().trimEnd();
  await gitText('init');
  await gitText('config', 'user.name', 'Delivery Test');
  await gitText('config', 'user.email', 'example@example.test');
  await gitText('config', 'core.autocrlf', 'false');
  await gitText('remote', 'add', 'origin', 'https://github.com/example/approved.git');
  await writeFile(join(cwd, 'feature.txt'), 'before\n');
  await gitText('add', 'feature.txt');
  await gitText('commit', '-m', 'base');
  const base = await gitText('rev-parse', 'HEAD');
  await writeFile(join(cwd, 'feature.txt'), 'approved\n');
  const { stdout: patch } = await git(cwd, ['diff', '--binary', '--src-prefix=a/', '--dst-prefix=b/'], signal);
  await gitText('restore', 'feature.txt');

  const taskId = randomUUID();
  const target = { repo: 'example/approved', base: 'main' };
  const assignment: CollabAssignment = {
    projectId: 'project', projectName: 'Delivery', context: '', workspace: cwd, claimId: 'first-attempt',
    files: [], previousResults: [], patches: [{ taskId: 'selected', base, content: patch.toString() }],
    task: {
      id: taskId, title: 'Delivery', instructions: 'Apply the approved fix', targetDeviceId: 'worker', deviceId: 'worker',
      status: 'running', result: '', createdAt: Date.UTC(2026, 11, 6), updatedAt: Date.UTC(2026, 11, 6),
      fileIds: [], publicationId: 'run', publicationRole: 'delivery', gitBaseline: base, allowedPaths: ['feature.txt'],
      worktreeMode: 'required', workspaceEdits: true, deliveryTarget: target,
    },
  };
  const noLookup = async () => { throw new Error('unexpected GitHub lookup'); };
  assert.equal(await recoverPublicationDelivery(cwd, assignment, signal, noLookup), undefined);
  const store = join(directory, 'worktrees');
  const tree = await prepareTaskWorktree(cwd, assignment, signal, store);
  assert.ok(tree);
  await applyPrerequisitePatches(tree, assignment.patches!, signal);
  const original = await deliverPublication(tree, { ...assignment.task, deliveryTarget: undefined }, signal);

  await writeFile(join(cwd, 'unrelated.txt'), 'later\n');
  await gitText('add', 'unrelated.txt');
  await gitText('commit', '-m', 'advance checkout');
  await writeFile(join(cwd, 'feature.txt'), 'unsaved developer work\n');
  const head = await gitText('rev-parse', 'HEAD');
  const worktrees = await gitText('worktree', 'list', '--porcelain');
  const status = await gitText('status', '--porcelain');
  const retry = { ...assignment, claimId: 'recovery-attempt' };
  const pr = {
    url: 'https://github.com/example/approved/pull/14', state: 'OPEN', isDraft: true, isCrossRepository: false,
    headRefOid: original.commit, headRefName: original.branch, baseRefName: target.base, statusCheckRollup: null,
  };
  const lookups: string[][] = [];
  const recovered = await recoverPublicationDelivery(cwd, retry, signal, async (repository, workdir, _, args) => {
    assert.deepEqual(repository, target);
    assert.equal(workdir, cwd);
    lookups.push(args);
    return JSON.stringify([pr]);
  });
  assert.deepEqual(lookups.map(args => args.slice(0, 8)), [
    ['pr', 'list', '--state', 'all', '--head', original.branch, '--base', target.base],
  ]);
  assert.equal(recovered?.commit, original.commit);
  assert.equal(recovered?.pr, pr.url);
  assert.equal(recovered?.prStatus?.state, 'draft');
  assert.equal(await gitText('rev-parse', 'HEAD'), head);
  assert.equal(await gitText('worktree', 'list', '--porcelain'), worktrees);
  assert.equal(await gitText('status', '--porcelain'), status);

  const wrongPatch = { ...retry, patches: [{ ...assignment.patches![0], content: patch.toString().replace('+approved', '+changed') }] };
  await assert.rejects(recoverPublicationDelivery(cwd, wrongPatch, signal, noLookup), /collab_delivery_branch_changed/);
  await assert.rejects(recoverPublicationDelivery(cwd, retry, signal, async () => JSON.stringify([{ ...pr, headRefOid: head }])), /collab_delivery_pr_mismatch/);
  await assert.rejects(recoverPublicationDelivery(cwd, retry, signal, async () => JSON.stringify([{ ...pr, baseRefName: 'other' }])), /collab_delivery_pr_mismatch/);
  assert.equal(await recoverPublicationDelivery(cwd, retry, signal, async () => '[]'), undefined);
  await assert.rejects(prepareTaskWorktree(cwd, retry, signal, store), /collab_publication_baseline_mismatch/);

  await gitText('remote', 'set-url', 'origin', 'https://github.com/example/wrong.git');
  await assert.rejects(recoverPublicationDelivery(cwd, retry, signal, noLookup), /collab_delivery_remote_mismatch/);
});
