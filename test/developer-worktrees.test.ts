import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdir, mkdtemp, readFile, realpath, rm, stat, unlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, relative } from 'node:path';
import test, { type TestContext } from 'node:test';
import type { DeveloperWorktree, DeveloperWorktreeList } from '../src/shared/developer-worktrees.js';
import { handleDeveloperWorktree, resolveDeveloperCheckout, type DeveloperWorktreeContext } from '../src/connector/developer-worktrees.js';

const git = (cwd: string, ...args: string[]) => execFileSync('git', args, { cwd, encoding: 'utf8', windowsHide: true }).trim();

async function fixture(t: TestContext) {
  const temp = await realpath(await mkdtemp(join(tmpdir(), 'aia-developer-worktrees-')));
  const ctx: DeveloperWorktreeContext = { projectId: 'development', root: join(temp, 'repo'), stateDir: join(temp, 'state') };
  t.after(async () => {
    assert.equal(relative(await realpath(tmpdir()), dirname(temp)), '');
    assert.match(basename(temp), /^aia-developer-worktrees-/);
    await rm(temp, { recursive: true, force: true, maxRetries: 3 });
  });
  await mkdir(ctx.root); await mkdir(ctx.stateDir);
  git(ctx.root, 'init', '-q');
  git(ctx.root, 'config', 'user.email', 'fixture@example.invalid');
  git(ctx.root, 'config', 'user.name', 'Fixture');
  git(ctx.root, 'config', 'commit.gpgsign', 'false');
  git(ctx.root, 'config', 'core.autocrlf', 'false');
  await writeFile(join(ctx.root, 'base.txt'), 'base\n');
  await writeFile(join(ctx.root, '.gitignore'), '*.ignored\n');
  git(ctx.root, 'add', '.');
  git(ctx.root, 'commit', '-qm', 'Initial commit');
  return { temp, ctx };
}
async function list(ctx: DeveloperWorktreeContext) {
  return await handleDeveloperWorktree('workspace.worktrees.list', {}, ctx) as DeveloperWorktreeList;
}
async function create(ctx: DeveloperWorktreeContext, name: string, parentId?: string) {
  return (await handleDeveloperWorktree('workspace.worktrees.create', { name, parentId }, ctx) as { worktree: DeveloperWorktree }).worktree;
}
function remove(ctx: DeveloperWorktreeContext, worktreeId: string, confirm = true) {
  return handleDeveloperWorktree('workspace.worktrees.remove', { worktreeId, confirm }, ctx);
}

test('developer worktrees branch from the selected checkout, persist lineage and preserve branches on clean removal', async t => {
  const { ctx } = await fixture(t);
  assert.deepEqual((await list(ctx)).worktrees.map(tree => tree.id), ['main']);
  const feature = await create(ctx, 'feature/search');
  const path = await resolveDeveloperCheckout(ctx, feature.id);
  assert.equal(await readFile(join(path, 'base.txt'), 'utf8'), 'base\n');
  assert.equal(git(path, 'branch', '--show-current'), 'aianywhere/dev/feature/search');
  await writeFile(join(path, 'new.txt'), 'feature');
  git(path, 'add', '.'); git(path, 'commit', '-qm', 'Add feature');
  const child = await create(ctx, 'child', feature.id);
  assert.equal(child.parentId, feature.id);
  assert.equal(child.base, git(path, 'rev-parse', 'HEAD'));
  assert.equal(await readFile(join(await resolveDeveloperCheckout(ctx, child.id), 'new.txt'), 'utf8'), 'feature');
  assert.equal((await list(ctx)).worktrees.find(row => row.id === feature.id)?.removable, true);
  await remove(ctx, feature.id);
  assert.deepEqual((await list(ctx)).worktrees.map(row => row.id), ['main', child.id]);
  assert.equal(git(ctx.root, 'rev-parse', 'refs/heads/' + feature.branch), child.base);
  await assert.rejects(stat(path), { code: 'ENOENT' });
  await assert.rejects(create(ctx, 'feature/search'), /workspace_worktree_branch_exists/);
});

test('workspace scope isolates the primary checkout, unrelated Git worktrees, other projects and unbound paths', async t => {
  const { temp, ctx } = await fixture(t);
  git(ctx.root, 'worktree', 'add', '-q', '-b', 'aianywhere/task-123', join(temp, 'other'));
  const feature = await create(ctx, 'design');
  const other = { ...ctx, projectId: 'other-project' };
  assert.deepEqual((await list(other)).worktrees.map(tree => tree.id), ['main']);
  await assert.rejects(resolveDeveloperCheckout(other, feature.id), /workspace_worktree_not_found/);
  await assert.rejects(resolveDeveloperCheckout(ctx, '../other'), /workspace_worktree_invalid_id/);
  await assert.rejects(remove(ctx, 'main'), /workspace_worktree_protected/);
  await assert.rejects(remove(ctx, feature.id, false), /workspace_worktree_confirmation_required/);
  await assert.rejects(create(ctx, 'bad..branch'), /workspace_worktree_invalid_name/);
  await assert.rejects(create(ctx, '--foo'), /workspace_worktree_invalid_name/);
  assert.equal((await list(ctx)).worktrees.length, 2);
  const noGit = { ...ctx, root: join(temp, 'regular') };
  await mkdir(noGit.root);
  assert.deepEqual(await list(noGit), { repository: false, worktrees: [] });
  assert.equal(await resolveDeveloperCheckout(noGit), noGit.root);
});

test('worktree removal keeps dirty, ignored, locked, busy and switched-away checkouts intact', async t => {
  const { ctx } = await fixture(t);
  const tree = await create(ctx, 'guard');
  const path = await resolveDeveloperCheckout(ctx, tree.id);
  await writeFile(join(path, 'local.ignored'), 'private');
  await assert.rejects(remove(ctx, tree.id), /workspace_worktree_dirty/);
  assert.equal(await readFile(join(path, 'local.ignored'), 'utf8'), 'private');
  await unlink(join(path, 'local.ignored'));
  await writeFile(join(path, 'new.txt'), 'source');
  await assert.rejects(remove(ctx, tree.id), /workspace_worktree_dirty/);
  git(path, 'add', 'new.txt');
  await assert.rejects(remove(ctx, tree.id), /workspace_worktree_dirty/);
  git(path, 'commit', '-qm', 'Keep source');
  await assert.rejects(remove({ ...ctx, isBusy: cwd => cwd === path }, tree.id), /workspace_worktree_busy/);
  git(ctx.root, 'worktree', 'lock', path);
  await assert.rejects(remove(ctx, tree.id), /workspace_worktree_protected/);
  git(ctx.root, 'worktree', 'unlock', path);
  git(path, 'switch', '-q', '-c', 'manual-branch');
  await assert.rejects(remove(ctx, tree.id), /workspace_worktree_protected/);
  assert.equal((await list(ctx)).worktrees.find(item => item.id === tree.id)?.removable, false);
});
