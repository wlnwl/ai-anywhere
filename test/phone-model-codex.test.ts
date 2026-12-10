import assert from 'node:assert/strict';
import test, { type TestContext } from 'node:test';
import { sampleCodex } from '../src/connector/phone-model-codex.js';
import { CodexAppServer } from '../src/connector/codex-app-server.js';

function mockSampling(t: TestContext, answer: string | null) {
  const calls: { method: string; params: Record<string, unknown> }[] = [];
  t.mock.method(CodexAppServer.prototype, 'ensureStarted', async () => {});
  t.mock.method(CodexAppServer.prototype, 'close', async () => {});
  t.mock.method(CodexAppServer.prototype, 'rpcRaw', async (method: string, params: Record<string, unknown>) => {
    calls.push({ method, params });
    switch (method) {
      case 'config/read': return { config: { mcp_servers: { host: {} } } };
      case 'thread/start': return { thread: { id: 'own-thread' } };
      case 'turn/start': return { turn: { id: 'seed-turn' } };
      case 'thread/read': return { thread: { turns: [{ id: 'seed-turn', status: 'completed' }] } };
      case 'thread/sample': return { text: answer };
      case 'thread/inject_items': case 'thread/delete': case 'thread/archive': return {};
      default: throw Error('Unexpected ' + method);
    }
  });
  return calls;
}

test('phone pictures enter the sample history in order, never a tool-executing turn', async t => {
  const calls = mockSampling(t, '{"text":"page one, page two"}');
  const pages = ['data:image/jpeg;base64,page-one', 'data:image/jpeg;base64,page-two'];
  const prompt = 'Compare the two scanned pages';
  assert.equal(await sampleCodex('codex', 'example', prompt, process.cwd(), undefined, pages), '{"text":"page one, page two"}');
  assert.deepEqual(calls.map(call => call.method), ['config/read', 'thread/start', 'turn/start', 'thread/read',
    'thread/inject_items', 'thread/sample', 'thread/delete']);
  assert.deepEqual(calls[2].params.input, [{ type: 'text', text: 'Reply with READY.' }]);
  assert.deepEqual(calls[4].params, { threadId: 'own-thread', items: [{
    type: 'message', role: 'user', content: pages.map(image_url => ({ type: 'input_image', image_url })),
  }] });
  assert.deepEqual(calls[5].params, { threadId: 'own-thread', expectedTurnId: 'seed-turn', model: 'example',
    prompt, disableMcp: true, interruptOnCancel: true });
  assert.deepEqual(calls[6].params, { threadId: 'own-thread' });
});

test('a tool attempt in a visual sample fails without starting another turn', async t => {
  const calls = mockSampling(t, null);
  await assert.rejects(sampleCodex('codex', 'example', 'question', process.cwd(), undefined, ['image']),
    /phone_model_no_final_text/);
  assert.equal(calls.filter(call => call.method === 'turn/start').length, 1);
  assert.equal(calls.at(-1)?.method, 'thread/delete');
});

test('text-only phone inference keeps its existing sample and archive lifecycle', async t => {
  const calls = mockSampling(t, '{"text":"ok"}');
  await sampleCodex('codex', 'example', 'question', process.cwd());
  assert.deepEqual(calls.map(call => call.method), ['config/read', 'thread/start', 'turn/start', 'thread/read',
    'thread/sample', 'thread/archive']);
});
