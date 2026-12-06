import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import type { CollabTask } from '../shared/collaboration.js';
import { publicationGitHubTarget, type PublicationDeliveryReceipt, type PublicationGitHubTarget, type PublicationPrStatus } from '../shared/publication-delivery.js';
import { captureWorktreePatch, git, type TaskWorktree } from './git-worktree.js';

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

export async function refreshPublicationDelivery(cwd: string, task: CollabTask, signal: AbortSignal): Promise<PublicationDeliveryReceipt> {
  const previous = task.deliveryReceipt;
  if (!previous?.pr) throw new Error('collab_delivery_invalid_assignment');
  const target = publicationGitHubTarget(task.deliveryTarget);
  const number = previous.pr.split('/').at(-1);
  if (!number || !/^\d+$/.test(number)) throw new Error('collab_delivery_invalid_assignment');
  const row = JSON.parse(await runGh(target, cwd, signal, ['pr', 'view', number, '--json', prFields]));
  return { ...previous, ...verifiedPublicationPr(row, target, previous.commit, previous.branch, previous.pr) };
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
  const message = 'AI Anywhere · ' + task.instructions.replace(/\s+/g, ' ').trim().slice(0, 110);
  const commit = (await git(tree.path, ['-c', 'user.name=AI Anywhere', '-c', 'user.email=ai-anywhere@localhost',
    '-c', 'commit.gpgSign=false', 'commit-tree', indexTree, '-p', tree.base, '-m', message],
    signal, { commitDate: new Date(task.createdAt).toISOString() })).stdout.toString().trim();
  const ref = 'refs/heads/' + branch;
  try { await git(tree.path, ['update-ref', ref, commit, ''], signal); }
  catch (error) {
    signal.throwIfAborted();
    const current = (await git(tree.path, ['rev-parse', '--verify', ref], signal)).stdout.toString().trim();
    if (current !== commit) throw new Error('collab_delivery_branch_changed', { cause: error });
  }
  if (!task.deliveryTarget) return { commit, branch };

  const target = publicationGitHubTarget(task.deliveryTarget);
  for (const flag of [[], ['--push']]) {
    const remotes = (await git(tree.path, ['remote', 'get-url', '--all', ...flag, 'origin'], signal)).stdout.toString().trim().split(/\r?\n/);
    if (remotes.some(remote => {
      const github = /^(?:https:\/\/github\.com\/|git@github\.com:|ssh:\/\/git@github\.com\/)([^\s?#]+)$/i.exec(remote);
      return github?.[1].replace(/\.git$/i, '').toLowerCase() !== target.repo;
    })) throw new Error('collab_delivery_remote_mismatch');
  }
  const gh = (args: string[]) => runGh(target, tree.path, signal, args);
  const lookup = async () => {
    const rows = JSON.parse(await gh(['pr', 'list', '--state', 'all', '--head', branch, '--base', target.base, '--json', prFields]));
    if (!Array.isArray(rows) || rows.length > 1) throw new Error('collab_delivery_pr_ambiguous');
    return rows.length ? verifiedPublicationPr(rows[0], target, commit, branch) : undefined;
  };
  let pr = await lookup();
  if (!pr) {
    const base = (await git(tree.path, ['ls-remote', '--heads', 'origin', 'refs/heads/' + target.base], signal)).stdout.toString().trim().split(/\s+/)[0];
    if (base !== tree.base) throw new Error('collab_delivery_base_changed');
    await git(tree.path, ['-c', 'remote.origin.mirror=false', 'push', '--porcelain', '--no-follow-tags', '--recurse-submodules=no',
      'origin', commit + ':' + ref], signal);
    await gh(['pr', 'create', '--draft', '--head', branch, '--base', target.base, '--title', message,
      '--body', 'Reviewed AI Anywhere run.\n\nBase: ' + tree.base + '\nCommit: ' + commit]);
    pr = await lookup();
    if (!pr) throw new Error('collab_delivery_pr_not_confirmed');
  }
  return { commit, branch, ...pr };
}
