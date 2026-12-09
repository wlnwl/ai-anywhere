import assert from 'node:assert/strict';
import test from 'node:test';
import { appendFile, mkdtemp, rename, rm, utimes, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { readRolloutTail, internals } from '../src/connector/rollout-tail.js';

const row = (text: string) => JSON.stringify({ type: 'response_item', payload: {
  type: 'message', role: 'assistant', phase: 'final_answer', content: [{ type: 'output_text', text }],
} }) + '\n';

test('desktop polling and reopened history keep public summary parts, commentary and final answer exactly once', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'rollout-public-summary-'));
  const filePath = join(directory, 'rollout.jsonl');
  t.after(async () => { internals.rolloutCache.delete(filePath); await rm(directory, { recursive: true, force: true }); });
  const encode = (type: string, payload: object) => JSON.stringify({ type, payload }) + '\n';
  const turnId = 'summary-turn';
  const read = async (paged = false) => (await readRolloutTail({ filePath, threadId: 'summary-thread', paged })).turns
    .flatMap(turn => turn.items.map(item => [item.turnId, item.phase, item.text]));
  const summary = ['**Inspecting**', 'Comparing the two available builds.'];
  const thinking = encode('event_msg', { type: 'item_completed', item: { type: 'Reasoning', id: 'r1',
    summary_text: summary, raw_content: ['PRIVATE'] } });
  await writeFile(filePath, encode('event_msg', { type: 'task_started', turn_id: turnId }) + thinking);
  const wanted: (string | undefined)[][] = [[turnId, 'commentary', summary.join('\n\n')]];
  assert.deepEqual(await read(), wanted);
  await appendFile(filePath, encode('response_item', { type: 'reasoning', id: 'r1', encrypted_content: 'PRIVATE',
    content: [{ type: 'reasoning_text', text: 'PRIVATE' }], summary: summary.map(text => ({ type: 'summary_text', text })) })
    + encode('event_msg', { type: 'item_completed', item: { type: 'AgentMessage', phase: 'commentary',
      content: [{ type: 'Text', text: 'I found the mismatch.' }] } })
    + encode('response_item', { type: 'message', role: 'assistant', phase: 'commentary',
      content: [{ type: 'output_text', text: 'I found the mismatch.' }] }));
  wanted.push([turnId, 'commentary', 'I found the mismatch.']);
  assert.deepEqual(await read(), wanted);
  await appendFile(filePath, encode('event_msg', { type: 'item_completed', item: { type: 'AgentMessage', phase: 'partial_answer',
    content: [{ type: 'Text', text: 'First result.' }] } })
    + encode('response_item', { type: 'message', role: 'assistant', phase: 'partial_answer',
      content: [{ type: 'output_text', text: 'First result.' }] })
    + encode('event_msg', { type: 'agent_message', message: 'Legacy update.' })
    + encode('event_msg', { type: 'agent_reasoning_raw_content', text: 'PRIVATE' })
    + encode('response_item', { type: 'reasoning', text: 'PRIVATE', summary: [], encrypted_content: 'PRIVATE' })
    + encode('response_item', { type: 'message', role: 'assistant', channel: 'analysis', content: [{ type: 'output_text', text: 'PRIVATE' }] })
    + encode('response_item', { type: 'message', role: 'assistant', phase: 'analysis', content: [{ type: 'output_text', text: 'PRIVATE' }] })
    + encode('response_item', { type: 'message', role: 'assistant', phase: 'final_answer', content: [{ type: 'reasoning_text', text: 'PRIVATE' }] })
    + encode('event_msg', { type: 'item_completed', item: { type: 'AgentMessage', phase: 'final_answer',
      content: [{ type: 'Text', text: 'Fixed.' }] } })
    + encode('event_msg', { type: 'task_complete', turn_id: turnId, last_agent_message: 'Fixed.' }));
  wanted.push([turnId, 'commentary', 'First result.'], [turnId, undefined, 'Legacy update.'], [turnId, 'final_answer', 'Fixed.']);
  assert.deepEqual(await read(), wanted);
  assert.deepEqual(await read(true), wanted);
  internals.rolloutCache.delete(filePath);
  assert.deepEqual(await read(), wanted);
});

test('legacy unphased answers survive missing completion text and matching receipts promote once across polling', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'rollout-unphased-answer-'));
  const filePath = join(directory, 'rollout.jsonl');
  t.after(async () => { internals.rolloutCache.delete(filePath); await rm(directory, { recursive: true, force: true }); });
  const encode = (type: string, payload: object) => JSON.stringify({ type, payload }) + '\n';
  const start = (id: string) => encode('event_msg', { type: 'task_started', turn_id: id });
  const answer = '完整的旧版回复。'.repeat(650);
  const legacy = encode('response_item', { type: 'message', role: 'assistant', content: [{ type: 'output_text', text: answer }] });
  const readAnswers = async (paged = false) => (await readRolloutTail({ filePath, threadId: 'old', paged })).turns
    .flatMap(turn => turn.items.filter(item => item.type === 'agentMessage').map(item => [item.turnId, item.phase, item.text]));
  await writeFile(filePath, start('first') + legacy + encode('event_msg', { type: 'task_complete', turn_id: 'first' })
    + start('second') + legacy);
  const kept = ['first', undefined, answer];
  assert.deepEqual(await readAnswers(), [kept, ['second', undefined, answer]]);
  await appendFile(filePath, encode('response_item', { type: 'function_call', call_id: 'c1', name: 'exec', arguments: 'PRIVATE' })
    + encode('event_msg', { type: 'task_complete', turn_id: 'second', last_agent_message: answer }));
  const completed = [kept, ['second', 'final_answer', answer]];
  assert.deepEqual(await readAnswers(), completed);
  assert.deepEqual(await readAnswers(true), completed);
});

test('rollout cache follows append, same-size rewrites, replacement and truncate-regrow', async (t) => {
  const directory = await mkdtemp(join(tmpdir(), 'rollout-cache-'));
  const path = join(directory, 'rollout.jsonl');
  t.after(async () => { internals.rolloutCache.delete(path); await rm(directory, { recursive: true, force: true }); });
  const read = () => readRolloutTail({ filePath: path, threadId: 'cache-test' });
  const text = (result: Awaited<ReturnType<typeof read>>) => result.turns.flatMap((turn) => turn.items.map((item) => item.text)).join('\n');
  await writeFile(path, row('first'));
  assert.match(text(await read()), /first/);
  await appendFile(path, row('second'));
  assert.match(text(await read()), /first[\s\S]*second/);
  await writeFile(path, row('other') + row('latest'));
  await utimes(path, new Date(), new Date(Date.now() + 1000));
  assert.doesNotMatch(text(await read()), /first|second/);
  assert.match(text(await read()), /latest/);
  await writeFile(path, row('rewritten with more bytes than the previously cached file'.repeat(6)));
  assert.doesNotMatch(text(await read()), /other|latest/);
  const replacement = join(directory, 'replacement');
  await writeFile(replacement, row('replacement '.repeat(80)));
  await rename(replacement, path);
  assert.match(text(await read()), /replacement/);
  assert.doesNotMatch(text(await read()), /rewritten/);
});
