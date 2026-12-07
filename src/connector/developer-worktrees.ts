import { randomUUID } from 'node:crypto';
import { lstat, mkdir, readFile, realpath, unlink, writeFile } from 'node:fs/promises';
import { basename, dirname, isAbsolute, join, relative, sep } from 'node:path';
import type { DeveloperWorktree, DeveloperWorktreeList } from '../shared/developer-worktrees.js';
import { git, key, listGitWorktrees, registeredGitBase, withWorktreeWriteLock } from './git-worktree.js';

export type DeveloperWorktreeContext = {
  // The request broker supplies this root from the approved project/connector binding.
  root: string;
  stateDir: string;
  projectId: string;
  signal?: AbortSignal;
  isBusy?(checkout: string): boolean;
};

type Marker = { name: string; parentId: string; base: string };
type LocalTree = DeveloperWorktree & { path: string };
const treeId = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const revision = /^(?:[a-f0-9]{40}|[a-f0-9]{64})$/;
const branchPrefix = 'aianywhere/dev/';

function validName(name: unknown): name is string {
  return typeof name === 'string' && name.length <= 80 && /^[\p{L}\p{N}][\p{L}\p{N}_.\/-]*$/u.test(name);
}

async function directory(path: string, create: boolean) {
  if (create) await mkdir(path, { mode: 0o700 }).catch(error => {
    if (error.code !== 'EEXIST') throw error;
  });
  const stat = await lstat(path).catch(error => {
    if (error.code !== 'ENOENT') throw error;
    return undefined;
  });
  if (!stat) return false;
  if (!stat.isDirectory() || relative(path, await realpath(path))) throw new Error('workspace_worktree_store_invalid');
  return true;
}

async function repository(ctx: DeveloperWorktreeContext, signal: AbortSignal, create: boolean) {
  const checkout = await registeredGitBase(ctx.root, signal, !create);
  if (!checkout) return;
  const storage = join(await realpath(ctx.stateDir), 'developer-worktrees');
  const inside = relative(checkout.root, storage);
  if (inside !== '..' && !inside.startsWith('..' + sep) && !isAbsolute(inside)) {
    // A project may contain the configured connector state. Listing its own checkout is still useful.
    if (create) throw new Error('collab_git_store_inside_project');
    return { ...checkout, scope: undefined };
  }
  const scope = join(storage, key(ctx.projectId, checkout.root));
  const exists = await directory(storage, create) && await directory(scope, create);
  return { ...checkout, scope: exists ? scope : undefined };
}

async function registeredTrees(repo: NonNullable<Awaited<ReturnType<typeof repository>>>, signal: AbortSignal) {
  const raw = (await listGitWorktrees(repo.root, signal)).stdout.toString();
  const trees: LocalTree[] = [];
  for (const record of raw.split('\0\0')) {
    const fields = record.split('\0');
    const path = fields.find(line => line.startsWith('worktree '))?.slice(9);
    const head = fields.find(line => line.startsWith('HEAD '))?.slice(5);
    if (!path || !head || !revision.test(head)) continue;
    const branch = fields.find(line => line.startsWith('branch refs/heads/'))?.slice(18);
    const locked = fields.some(line => /^locked(?: |$)/.test(line));
    if (!relative(repo.root, path)) {
      trees.unshift({ id: 'main', name: basename(repo.root), path: repo.root, head, branch, locked, removable: false });
      continue;
    }
    const id = basename(path);
    if (!repo.scope || relative(repo.scope, dirname(path)) || !treeId.test(id) ||
        fields.some(line => /^prunable(?: |$)/.test(line)) || !await directory(path, false)) continue;
    let marker: Marker;
    try { marker = JSON.parse(await readFile(join(repo.scope, id + '.json'), 'utf8')); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code === 'ENOENT') continue;
      throw new Error('workspace_worktree_metadata_invalid');
    }
    if (!marker || !validName(marker.name) || !revision.test(marker.base) ||
        (marker.parentId !== 'main' && !treeId.test(marker.parentId))) throw new Error('workspace_worktree_metadata_invalid');
    trees.push({ id, name: marker.name, base: marker.base, parentId: marker.parentId, path, head, branch, locked, removable: !locked && branch === branchPrefix + marker.name });
  }
  return trees;
}

function selected(trees: LocalTree[], id: unknown) {
  if (id !== undefined && id !== 'main' && (typeof id !== 'string' || !treeId.test(id))) throw new Error('workspace_worktree_invalid_id');
  const tree = trees.find(item => item.id === (id ?? 'main'));
  if (!tree) throw new Error('workspace_worktree_not_found');
  return tree;
}

export async function resolveDeveloperCheckout(ctx: DeveloperWorktreeContext, worktreeId?: unknown) {
  if (worktreeId === undefined || worktreeId === 'main') return ctx.root;
  const signal = ctx.signal ?? AbortSignal.timeout(30000);
  const repo = await repository(ctx, signal, false);
  if (!repo) throw new Error('workspace_worktree_not_found');
  return selected(await registeredTrees(repo, signal), worktreeId).path;
}

function publicTree({ path: _path, ...tree }: LocalTree): DeveloperWorktree { return tree; }

export async function handleDeveloperWorktree(action: string, payload: Record<string, unknown>, ctx: DeveloperWorktreeContext) {
  const create = action === 'workspace.worktrees.create';
  if (!create && action !== 'workspace.worktrees.list' && action !== 'workspace.worktrees.remove') throw new Error('unsupported_action');
  const signal = ctx.signal ?? AbortSignal.timeout(120000);
  const repo = await repository(ctx, signal, create);
  if (!repo) {
    if (action === 'workspace.worktrees.list') return { repository: false, worktrees: [] } satisfies DeveloperWorktreeList;
    throw new Error('collab_git_worktree_required');
  }
  const trees = await registeredTrees(repo, signal);
  if (action === 'workspace.worktrees.list') return { repository: true, worktrees: trees.map(publicTree) } satisfies DeveloperWorktreeList;
  if (create) {
    const parent = selected(trees, payload.parentId);
    const name = typeof payload.name === 'string' ? payload.name.trim() : '';
    if (!validName(name)) throw new Error('workspace_worktree_invalid_name');
    const branch = branchPrefix + name;
    await git(repo.root, ['check-ref-format', 'refs/heads/' + branch], signal).catch(() => {
      throw new Error('workspace_worktree_invalid_name');
    });
    if ((await git(repo.root, ['branch', '--list', branch], signal)).stdout.length) throw new Error('workspace_worktree_branch_exists');
    const id = randomUUID();
    const path = join(repo.scope!, id);
    const marker: Marker = { name, base: parent.head, parentId: parent.id };
    const record = join(repo.scope!, id + '.json');
    await writeFile(record, JSON.stringify(marker), { mode: 0o600, flag: 'wx' });
    try { await withWorktreeWriteLock(repo.root, signal, active => git(repo.root, ['worktree', 'add', '-b', branch, path, parent.head], active)); }
    catch {
      // An interrupted Git may already have registered the checkout. Keep the marker for recovery.
      if (!(await lstat(path).catch(error => { if (error.code !== 'ENOENT') throw error; }))) await unlink(record);
      throw new Error('workspace_worktree_create_failed');
    }
    return { worktree: { id, ...marker, head: parent.head, branch, locked: false, removable: true } satisfies DeveloperWorktree };
  }
  const tree = selected(trees, payload.worktreeId);
  if (payload.confirm !== true) throw new Error('workspace_worktree_confirmation_required');
  if (!tree.removable || tree.id === 'main' || !repo.scope) throw new Error('workspace_worktree_protected');
  await withWorktreeWriteLock(repo.root, signal, async active => {
    const current = selected(await registeredTrees(repo, active), tree.id);
    if (!current.removable) throw new Error('workspace_worktree_protected');
    if (ctx.isBusy?.(tree.path)) throw new Error('workspace_worktree_busy');
    const status = await git(tree.path, ['status', '--porcelain=v1', '--untracked-files=all', '--ignored=matching', '--ignore-submodules=none', '-z'], active);
    if (status.stdout.length) throw new Error('workspace_worktree_dirty');
    // Without --force Git also checks the index, files, locks, and initialized submodules itself.
    await git(repo.root, ['worktree', 'remove', '--', tree.path], active).catch(() => {
      throw new Error('workspace_worktree_remove_failed');
    });
  });
  await unlink(join(repo.scope, tree.id + '.json'));
  return { removed: tree.id };
}
