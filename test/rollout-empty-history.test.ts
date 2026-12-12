import assert from 'node:assert/strict';
import { appendFile, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CodexAppServer } from '../src/connector/codex-app-server.js';
import { readRolloutModelSettings, readRolloutPermissionMode, readRolloutTail, internals } from '../src/connector/rollout-tail.js';

const row = (type: string, payload: object) => JSON.stringify({ type, payload }) + '\n';
const message = (text: string) => row('response_item', { type: 'message', role: 'assistant',
  phase: 'commentary', content: [{ type: 'output_text', text }] });
const text = (page: Awaited<ReturnType<typeof readRolloutTail>>) => page.turns.flatMap(t => t.items.map(i => i.text)).join('\n');
async function fixture(t: test.TestContext) {
  const directory = await mkdtemp(join(tmpdir(), 'anywhere-empty-history-'));
  const filePath = join(directory, 'rollout.jsonl');
  t.after(async () => { internals.rolloutCache.delete(filePath); await rm(directory, { recursive: true, force: true }); });
  return filePath;
}

test('settings scans skip tool bodies but retain escaped and split records, ignoring an incomplete tail', async t => {
  const filePath = await fixture(t);
  const old = row('turn_context', { model: 'old', service_tier: 'fast' }).replace('turn_context', 'turn_\\u0063ontext');
  const next = row('event_msg', { type: 'thread_settings_applied', thread_settings: {
    model: 'new', reasoning_effort: 'high', approval_policy: 'on-request',
  } }).replace('thread_settings_applied', 'thread_\\u0073ettings_applied');
  const tool = row('response_item', { type: 'function_call_output', output: 'unrelated'.repeat(200) });
  const tail = tool.repeat(2000) + next + message('turn_context') + row('turn_context', { model: 'pending' }).trimEnd();
  // The first reverse read starts inside the older setting. Its service tier must survive the overlap.
  const padding = 4 * 1024 * 1024 - Buffer.byteLength(tail) - Buffer.byteLength(old) + 20;
  await writeFile(filePath, old + '{}'.padEnd(padding - 1) + '\n' + tail);
  const parsed = t.mock.method(JSON, 'parse');
  assert.deepEqual(await readRolloutModelSettings(filePath), {
    model: 'new', reasoningEffort: 'high', serviceTier: 'fast',
  });
  assert.equal(await readRolloutPermissionMode(filePath), 'ask');
  assert.ok(!parsed.mock.calls.some(call => call.arguments[0] === tool.trimEnd()));
});

test('history and live polling cross a multi-megabyte compaction followed only by tools', async (t) => {
  const filePath = await fixture(t);
  const prefix = message('older '.repeat(100000)) + message('Most recent visible reply');
  const compacted = row('compacted', { replacement_history: ['x'.repeat(7 * 1024 * 1024)] });
  await writeFile(filePath, prefix + compacted
    + row('event_msg', { type: 'task_started', turn_id: 'current-task' })
    + row('response_item', { type: 'custom_tool_call_output', output: 'tool data'.repeat(70000) })
    + row('event_msg', { type: 'token_count', info: {} }));
  const page = await readRolloutTail({ filePath, threadId: 'large', paged: true });
  assert.match(text(page), /Most recent visible reply/);
  assert.ok(page.nextCursor);
  assert.equal(page.turns[0].status, 'inProgress');
  const live = await readRolloutTail({ filePath, threadId: 'large' });
  assert.match(text(live), /Most recent visible reply/);
  await appendFile(filePath, message('New response after compaction'));
  const updated = await readRolloutTail({ filePath, threadId: 'large' });
  assert.match(text(updated), /Most recent visible reply[\s\S]*New response after compaction/);
});

test('empty-range scans stop at a byte budget and their cursor continues backwards', async (t) => {
  const filePath = await fixture(t);
  await writeFile(filePath, message('Before a very large internal record')
    + row('compacted', { replacement_history: ['x'.repeat(19 * 1024 * 1024)] })
    + row('event_msg', { type: 'token_count', info: {} }));
  const page = await readRolloutTail({ filePath, threadId: 'bounded', paged: true });
  assert.equal(text(page), '');
  assert.ok(page.nextCursor);
  const next = await readRolloutTail({ filePath, threadId: 'bounded', paged: true, cursor: page.nextCursor });
  assert.match(text(next), /Before a very large internal record/);
  assert.equal(next.nextCursor, null);
});

test('a summary page containing only public progress keeps its cursor to an older unphased answer', async t => {
  const filePath = await fixture(t);
  await writeFile(filePath, row('event_msg', { type: 'agent_message', message: 'Older answer' })
    + row('response_item', { type: 'function_call_output', output: 'x'.repeat(600 * 1024) })
    + row('response_item', { type: 'reasoning', summary: [{ type: 'summary_text', text: 'Checking…' }] }));
  const server = new CodexAppServer();
  server.ensureStarted = async () => {};
  server.isLargeSession = async () => true;
  server.sessionMetadata.set('paged-test', { path: filePath, cwd: tmpdir(), canAcceptDirectInput: true });
  const first = await server.listSessionTurns('paged-test', { itemsView: 'summary' });
  assert.deepEqual(first.turns.flatMap(turn => turn.items), []);
  assert.ok(first.nextCursor);
  const older = await server.listSessionTurns('paged-test', { itemsView: 'summary', cursor: first.nextCursor });
  assert.deepEqual(older.turns.flatMap(turn => turn.items.map((item: { text: string }) => item.text)), ['Older answer']);
  assert.equal(older.nextCursor, null);
  const full = await server.listSessionTurns('paged-test', { itemsView: 'full' });
  assert.deepEqual(full.turns.flatMap(turn => turn.items.map((item: { text: string }) => item.text)), ['Checking…']);
});
