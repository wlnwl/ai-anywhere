import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { CodexAppServer } from '../src/connector/codex-app-server.js';

test('a compressed or rotated rollout still gets a live snapshot from Codex', async () => {
  const server = new CodexAppServer();
  server.ensureStarted = async () => {};
  server.sessionMetadata.set('cold', { path: join(tmpdir(), 'moved-away.jsonl'), cwd: process.cwd(), canAcceptDirectInput: true });
  server.rpcRaw = async (method, params) => {
    assert.equal(method, 'thread/turns/list');
    assert.deepEqual(params, { threadId: 'cold', limit: 2, sortDirection: 'desc', itemsView: 'full' });
    return { data: [{ id: 'turn', status: 'completed', items: [{ type: 'agentMessage', phase: 'final_answer', text: 'Saved reply' }] }] } as any;
  };
  const page = await server.listSessionTurns('cold', { mode: 'live' });
  assert.equal(page.source, 'appServer');
  assert.equal(page.turns[0].items[0].text, 'Saved reply');
});

test('an unloaded page uses only the native metadata for the requested thread and preserves rollout paging', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'anywhere-cold-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const path = join(directory, 'record.jsonl');
  await writeFile(path, JSON.stringify({type:'event_msg', payload:{type:'task_started', turn_id:'t'}}) + '\n'
    + JSON.stringify({type:'response_item', payload:{type:'message', role:'assistant', phase:'final_answer', content:[{type:'output_text', text:'Valid local reply'}]}}) + '\n');
  const server = new CodexAppServer({ allowedRoots: [directory] });
  server.ensureStarted = async () => {};
  const methods: string[] = [];
  server.rpcRaw = async (method, params) => {
    methods.push(method);
    if (method === 'thread/turns/list') throw new Error('thread not loaded: saved');
    assert.equal(method, 'thread/read');
    assert.deepEqual(params, { threadId: 'saved', includeTurns: false });
    return { thread: { id: 'saved', cwd: directory, path } } as any;
  };
  const page = await server.listSessionTurns('saved');
  assert.equal(page.source, 'rolloutPage');
  assert.ok(page.turns.some(turn => turn.items.some(item => item.text === 'Valid local reply')));
  assert.deepEqual(methods, ['thread/turns/list', 'thread/read']);
  await assert.rejects(server.listSessionTurns('saved', {cursor:'native-cursor'}), /thread not loaded/);
});

test('only an exact missing thread produces a recoverable missing-history signal', async () => {
  const server = new CodexAppServer();
  server.ensureStarted = async () => {};
  server.rpcRaw = async () => { throw new Error('thread not loaded: gone'); };
  await assert.rejects(server.listSessionTurns('gone'), /^Error: session_history_not_found$/);
  await assert.rejects(server.listSessionTurns('other'), /^Error: thread not loaded: gone$/);
  server.rpcRaw = async method => {
    if (method === 'thread/turns/list') throw new Error('thread not loaded: gone');
    throw new Error('app_server_offline');
  };
  await assert.rejects(server.listSessionTurns('gone'), /app_server_offline/);
  server.rpcRaw = async method => {
    if (method === 'thread/turns/list') throw new Error('thread not loaded: gone');
    return {thread:{id:'another', cwd:process.cwd(), path:'another.jsonl'}} as any;
  };
  await assert.rejects(server.listSessionTurns('gone'), /session_delivery_mismatch/);
});

test('summary and full are independent preferences for a live snapshot and a reopened session', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'anywhere-items-view-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const path = join(dir, 'sample.jsonl');
  const publicSummary = { type: 'reasoning', summary: ['visible summary'] };
  const final = { type: 'agentMessage', phase: 'final_answer', text: 'finished' };
  await writeFile(path, [
    { type: 'event_msg', payload: { type: 'task_started', turn_id: 'turn' } },
    { type: 'response_item', payload: publicSummary },
    { type: 'event_msg', payload: { type: 'agent_message', phase: 'final_answer', message: final.text } },
  ].map(row => JSON.stringify(row)).join('\n') + '\n');
  const server = new CodexAppServer({ allowedRoots: [dir] });
  server.ensureStarted = async () => {};
  server.sessionMetadata.set('chat', { path, cwd: dir, canAcceptDirectInput: true });
  const nativeViews: unknown[] = [];
  server.rpcRaw = async (method, params) => {
    if (method === 'thread/read') return { thread: { id: 'chat', cwd: dir, path } } as any;
    assert.equal(method, 'thread/turns/list');
    nativeViews.push(params.itemsView);
    const user = {type: 'userMessage', text: 'question'};
    const items = params.itemsView === 'summary' ? [user, final] : [user, publicSummary, final];
    return { data: [{ id: 'turn', items, status: 'completed' }] } as any;
  };
  for (const itemsView of ['full', 'summary', 'full'] as const) {
    const live = await server.listSessionTurns('chat', { mode: 'live', itemsView });
    const reopened = await server.readSession('chat', { itemsView });
    for (const response of [live, reopened]) {
      const texts = response.turns.flatMap(turn => turn.items.map(item => item.text));
      assert.equal(texts.includes('visible summary'), itemsView === 'full');
      assert.ok(texts.includes('finished'));
    }
  }
  assert.deepEqual(nativeViews, ['full', 'summary', 'full']);
});
