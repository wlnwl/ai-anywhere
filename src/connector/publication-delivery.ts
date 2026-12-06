import { execFile } from 'node:child_process';
import { mkdtemp, rm, rmdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { promisify } from 'node:util';
import { COLLAB_PATCH_MAX_BYTES, type CollabAssignment, type CollabTask } from '../shared/collaboration.js';
import { publicationGitHubTarget, type PublicationDeliveryReceipt, type PublicationGitHubTarget, type PublicationPrStatus } from '../shared/publication-delivery.js';
import { captureWorktreePatch, git, registeredGitBase, type TaskWorktree } from './git-worktree.js';

const exec = promisify(execFile);
const prFields = 'url,state,isDraft,isCrossRepository,headRefOid,headRefName,baseRefName,statusCheckRollup';

async function runGh(target: PublicationGitHubTarget, cwd: string, signal: AbortSignal, args: string[]) {
  try {
    return (await exec('gh', [...args, '--repo', 'github.com/' + target.repo], {
      cwd, signal, windowsHide: true, env: { ...process.env, GH_PROMPT_DISABLED: '1' },
    })).stdout;
  } catch {
    signal.throwIfAborted();
    throw new Error('collab_delivery_github_unavailable');
  }
}

async function verifyDeliveryRemote(cwd: string, target: PublicationGitHubTarget, signal: AbortSignal) {
  for (const flag of [[], ['--push']]) {
    const remotes = (await git(cwd, ['remote', 'get-url', '--all', ...flag, 'origin'], signal)).stdout.toString().trim().split(/\r?\n/);
    if (remotes.some(remote => {
      const github = /^(?:https:\/\/github\.com\/|git@github\.com:|ssh:\/\/git@github\.com\/)([^\s?#]+)$/i.exec(remote);
      return github?.[1].replace(/\.git$/i, '').toLowerCase() !== target.repo;
    })) throw new Error('collab_delivery_remote_mismatch');
  }
}

export function verifiedPublicationPr(value: unknown, target: PublicationGitHubTarget, commit: string, branch: string, expectedUrl?: string) {
  if (!value || typeof value !== 'object') throw new Error('collab_delivery_pr_mismatch');
  const row = value as Record<string, unknown>;
  const prefix = 'https://github.com/' + target.repo + '/pull/';
  const url = row.url;
  const rollup = row.statusCheckRollup === null ? [] : row.statusCheckRollup;
  if (typeof url !== 'string' || !url.toLowerCase().startsWith(prefix) || !/^\d+$/.test(url.slice(prefix.length)) ||
      (expectedUrl !== undefined && url !== expectedUrl) || row.headRefOid !== commit || row.headRefName !== branch ||
      row.baseRefName !== target.base || row.isCrossRepository !== false || typeof row.isDraft !== 'boolean' ||
      !Array.isArray(rollup)) throw new Error('collab_delivery_pr_mismatch');
  let state: PublicationPrStatus['state'];
  switch (row.state) {
    case 'OPEN': state = row.isDraft ? 'draft' : 'open'; break;
    case 'CLOSED': state = 'closed'; break;
    case 'MERGED': state = 'merged'; break;
    default: throw new Error('collab_delivery_pr_mismatch');
  }
  const success = ['SUCCESS', 'SKIPPED', 'NEUTRAL'];
  const failure = ['FAILURE', 'ERROR', 'CANCELLED', 'ACTION_REQUIRED', 'STARTUP_FAILURE', 'STALE', 'TIMED_OUT'];
  let checks: PublicationPrStatus['checks'] = rollup.length ? 'passed' : 'none';
  for (const check of rollup) {
    const outcome = check?.status === 'COMPLETED' ? check.conclusion : check?.state;
    if (failure.includes(outcome)) { checks = 'failed'; break; }
    if (!success.includes(outcome)) checks = 'pending';
  }
  return { pr: url, prStatus: { state, checks, checkedAt: Date.now() } satisfies PublicationPrStatus };
}

async function lookupDeliveryPr(gh: (args: string[]) => Promise<string>, target: PublicationGitHubTarget, commit: string, branch: string) {
  const rows = JSON.parse(await gh(['pr', 'list', '--state', 'all', '--head', branch, '--base', target.base, '--json', prFields]));
  if (!Array.isArray(rows) || rows.length > 1) throw new Error('collab_delivery_pr_ambiguous');
  return rows.length ? verifiedPublicationPr(rows[0], target, commit, branch) : undefined;
}

function deliveryMessage(task: CollabTask) {
  return 'AI Anywhere · ' + task.instructions.replace(/\s+/g, ' ').trim().slice(0, 110);
}

async function deliveryCommit(cwd: string, task: CollabTask, base: string, tree: string, signal: AbortSignal) {
  const { stdout } = await git(cwd, ['-c', 'user.name=AI Anywhere', '-c', 'user.email=ai-anywhere@localhost',
    '-c', 'commit.gpgSign=false', 'commit-tree', tree, '-p', base, '-m', deliveryMessage(task)],
    signal, { commitDate: new Date(task.createdAt).toISOString() });
  return stdout.toString().trim();
}

export async function refreshPublicationDelivery(cwd: string, task: CollabTask, signal: AbortSignal): Promise<PublicationDeliveryReceipt> {
  const previous = task.deliveryReceipt;
  if (!previous?.pr) throw new Error('collab_delivery_invalid_assignment');
  const target = publicationGitHubTarget(task.deliveryTarget);
  const number = previous.pr.split('/').at(-1);
  if (!number || !/^\d+$/.test(number)) throw new Error('collab_delivery_invalid_assignment');
  const row = JSON.parse(await runGh(target, cwd, signal, ['pr', 'view', number, '--json', prFields]));
  return { ...previous, ...verifiedPublicationPr(row, target, previous.commit, previous.branch, previous.pr) };
}

/** Reconcile a lost first receipt without checking out, pushing or creating a PR. */
export async function recoverPublicationDelivery(cwd: string, { task, patches }: CollabAssignment, signal: AbortSignal,
  github = runGh): Promise<PublicationDeliveryReceipt | undefined> {
  if (!task.deliveryTarget) return;
  const baseline = task.gitBaseline;
  if (!/^[a-f0-9-]{36}$/i.test(task.id) || !baseline || !/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/.test(baseline) ||
      !task.allowedPaths?.length || !patches?.length) throw new Error('collab_delivery_invalid_assignment');
  const checkout = await registeredGitBase(cwd, signal);
  if (!checkout) return;
  const branch = 'aianywhere/delivery-' + task.id;
  const target = publicationGitHubTarget(task.deliveryTarget);
  const ref = 'refs/heads/' + branch;
  const commit = await git(checkout.root, ['rev-parse', '--verify', '--quiet', ref + '^{commit}'], signal)
    .then(({ stdout }) => stdout.toString().trim()).catch((error: unknown) => {
      signal.throwIfAborted();
      if ((error as {code?: number}).code === 1) return undefined;
      throw error;
    });
  if (!commit) return;
  await verifyDeliveryRemote(checkout.root, target, signal);
  // Replay the approved patches in a temporary index from the original base. The
  // developer's current checkout and its index may have advanced independently.
  const temp = await mkdtemp(join(tmpdir(), 'aianywhere-delivery-index-'));
  const index = join(temp, 'index');
  try {
    await git(checkout.root, ['read-tree', baseline], signal, { index });
    for (const { base, content } of patches) {
      if (base !== baseline || !content.startsWith('diff --git ') || Buffer.byteLength(content) > COLLAB_PATCH_MAX_BYTES) {
        throw new Error('collab_delivery_invalid_assignment');
      }
      const apply = ['apply', '--cached', '--whitespace=nowarn'];
      try {
        await git(checkout.root, [...apply, '-'], signal, { index, input: content });
      } catch (error) {
        signal.throwIfAborted();
        // Match delivery's handling of a dependency already contained in an earlier patch.
        await git(checkout.root, [...apply, '--reverse', '--check', '-'], signal, { index, input: content }).catch(() => {
          signal.throwIfAborted();
          throw new Error('collab_delivery_branch_changed', { cause: error });
        });
      }
    }
    const expected = (await git(checkout.root, ['write-tree'], signal, { index })).stdout.toString().trim();
    if (await deliveryCommit(checkout.root, task, baseline, expected, signal) !== commit) {
      throw new Error('collab_delivery_branch_changed');
    }
  } finally {
    await rm(index, { force: true });
    await rm(index + '.lock', { force: true });
    await rmdir(temp);
  }

  const pr = await lookupDeliveryPr(args => github(target, checkout.root, signal, args), target, commit, branch);
  return pr ? { commit, branch, ...pr } : undefined;
}

/** Rebuild one reviewed delivery from its staged patches. A retry reconstructs the same commit. */
export async function deliverPublication(tree: TaskWorktree, task: CollabTask, signal: AbortSignal): Promise<PublicationDeliveryReceipt> {
  if (!/^[a-f0-9-]{36}$/i.test(task.id) || !task.allowedPaths?.length || !tree.inheritedTree) {
    throw new Error('collab_delivery_invalid_assignment');
  }
  const patch = await captureWorktreePatch(tree, tree.base, signal, true, task.allowedPaths);
  if (!patch.length) throw new Error('collab_delivery_empty_patch');
  const indexTree = (await git(tree.path, ['write-tree'], signal)).stdout.toString().trim();
  if (indexTree !== tree.inheritedTree) throw new Error('collab_delivery_index_changed');
  const branch = 'aianywhere/delivery-' + task.id;
  const commit = await deliveryCommit(tree.path, task, tree.base, indexTree, signal);
  const ref = 'refs/heads/' + branch;
  try { await git(tree.path, ['update-ref', ref, commit, ''], signal); }
  catch (error) {
    signal.throwIfAborted();
    const current = (await git(tree.path, ['rev-parse', '--verify', ref], signal)).stdout.toString().trim();
    if (current !== commit) throw new Error('collab_delivery_branch_changed', { cause: error });
  }
  if (!task.deliveryTarget) return { commit, branch };

  const target = publicationGitHubTarget(task.deliveryTarget);
  await verifyDeliveryRemote(tree.path, target, signal);
  const gh = (args: string[]) => runGh(target, tree.path, signal, args);
  const lookup = () => lookupDeliveryPr(gh, target, commit, branch);
  let pr = await lookup();
  if (!pr) {
    const base = (await git(tree.path, ['ls-remote', '--heads', 'origin', 'refs/heads/' + target.base], signal)).stdout.toString().trim().split(/\s+/)[0];
    if (base !== tree.base) throw new Error('collab_delivery_base_changed');
    await git(tree.path, ['-c', 'remote.origin.mirror=false', 'push', '--porcelain', '--no-follow-tags', '--recurse-submodules=no',
      'origin', commit + ':' + ref], signal);
    await gh(['pr', 'create', '--draft', '--head', branch, '--base', target.base, '--title', deliveryMessage(task),
      '--body', 'Reviewed AI Anywhere run.\n\nBase: ' + tree.base + '\nCommit: ' + commit]);
    pr = await lookup();
    if (!pr) throw new Error('collab_delivery_pr_not_confirmed');
  }
  return { commit, branch, ...pr };
}
