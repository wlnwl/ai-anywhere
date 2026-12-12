import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { test } from 'node:test';

test('public check inspects the index, including forced files, without echoing credentials', t => {
  const cwd = mkdtempSync(join(tmpdir(), 'public-check-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const env = { ...process.env };
  for (const key of ['GIT_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE', 'GIT_COMMON_DIR']) delete env[key];
  const git = (...args) => execFileSync('git', args, { cwd, env });
  const check = () => spawnSync(process.execPath, [resolve('scripts/check-public.mjs')], { cwd, env, encoding: 'utf8' });
  git('init', '-q');
  const write = (file, content) => writeFileSync(join(cwd, file), content);
  write('.env.example', 'BRIDGE_CONNECTOR_TOKEN=\n');
  write('demo.txt', 'https://example.org\n');
  git('add', '.env.example', 'demo.txt');
  const fake = 'sk-' + 'A'.repeat(30);
  write('demo.txt', fake);
  assert.equal(check().status, 0);
  write('node.txt', 'pc-' + 'b'.repeat(32));
  write('chat.txt', '01' + 'a'.repeat(6) + '-0000-7000-8000-000000000001');
  write('local.sqlite', Buffer.from([0, 1]));
  write('.env.example', 'BRIDGE_CONNECTOR_TOKEN=' + 'b'.repeat(32));
  git('add', '-f', '--', '.');
  write('demo.txt', 'clean');
  const result = check();
  assert.equal(result.status, 1);
  for (const file of ['demo.txt', 'chat.txt', 'node.txt', 'local.sqlite', '.env.example']) {
    assert.ok(result.stderr.includes(JSON.stringify(file)));
  }
  assert.ok(!(result.stdout + result.stderr).includes(fake));
});
