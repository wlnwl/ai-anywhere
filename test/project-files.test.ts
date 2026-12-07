import assert from 'node:assert/strict';
import { link, mkdir, mkdtemp, readFile, realpath, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { handleProjectFiles } from '../src/connector/project-files.js';
import { exportBotTemplate, readBotTemplate } from '../web/src/project-bot-template.js';

test('file editor lists/searches the bound checkout, preserves BOM and newlines, and keeps conflicting drafts off disk', async t => {
  const root = await realpath(await mkdtemp(join(tmpdir(), 'aia-editor-')));
  t.after(() => rm(root, { recursive: true, force: true }));
  await mkdir(join(root, 'src'));
  await mkdir(join(root, '.git'));
  const entry = 'src/中文.ts';
  await writeFile(join(root, entry), '\uFEFFone\r\ntwo\r\n');
  const request = (name: string, body: Record<string, unknown>) => handleProjectFiles('workspace.files.' + name, body, root);
  assert.deepEqual(await request('list', {}), { entries: [{ name: 'src', kind: 'directory' }] });
  assert.deepEqual(await request('find', { query: '中文' }), { files: [entry], truncated: false });
  const original = await request('read', { path: entry });
  assert.equal('text' in original && original.text, 'one\ntwo\n');
  const revision = 'revision' in original && original.revision;
  const saves = await Promise.allSettled(['left\n', 'right\n'].map(text => request('save', { path: entry, text, revision })));
  assert.equal(saves.filter(r => r.status === 'fulfilled').length, 1);
  assert.match(await readFile(join(root, entry), 'utf8'), /^\uFEFF(?:left|right)\r\n$/u);
  await assert.rejects(request('save', { path: entry, text: 'stale', revision }), /workspace_file_changed/);
});

test('project editor protects connector state, links and non-text files across navigation, search and saves', async t => {
  const root = await realpath(await mkdtemp(join(tmpdir(), 'aia-editor-')));
  t.after(() => rm(root, { recursive: true, force: true }));
  const privateRoot = join(root, 'connector-state');
  await mkdir(privateRoot);
  await writeFile(join(privateRoot, 'only-private.txt'), 'private');
  await writeFile(join(root, 'binary.bin'), Buffer.from([0, 0xff]));
  const request = (name: string, body: Record<string, unknown>) => handleProjectFiles('workspace.files.' + name, body, root, [privateRoot]);
  await symlink(privateRoot, join(root, 'alias'), process.platform === 'win32' ? 'junction' : 'dir');
  await link(join(privateRoot, 'only-private.txt'), join(root, 'hard.txt'));
  for (const path of ['../outside', '.git/config', '/absolute']) await assert.rejects(request('read', { path }), /workspace_path_invalid/);
  await assert.rejects(request('read', { path: 'connector-state/only-private.txt' }), /workspace_access_denied/);
  await assert.rejects(request('read', { path: 'alias/only-private.txt' }), /workspace_link_unsupported/);
  await assert.rejects(request('read', { path: 'hard.txt' }), /workspace_file_unsupported/);
  await assert.rejects(request('read', { path: 'binary.bin' }), /workspace_encoding_invalid/);
  assert.deepEqual(await request('find', { query: 'only-private' }), { files: [], truncated: false });
  const listed = await request('list', {});
  assert.ok('entries' in listed && !listed.entries?.some(entry => entry.name === 'connector-state' || entry.name === 'alias'));
});

test('bot templates round-trip only public persona fields and reject embedded routing or authorization', () => {
  const bot = { name: 'Review', instructions: 'Check the result.', model: 'reasoner', reasoningEffort: 'high',
    routeId: 'private-runtime', id: 'old-id', projectId: 'original', apiKey: 'fixture-only' };
  const data = exportBotTemplate(bot);
  assert.deepEqual(readBotTemplate(data), { name: 'Review', instructions: 'Check the result.', model: 'reasoner', reasoningEffort: 'high' });
  assert.throws(() => readBotTemplate(JSON.stringify({ ...JSON.parse(data), routeId: 'original' })), /invalid_bot_template/);
  assert.throws(() => readBotTemplate('{}'), /invalid_bot_template/);
});
