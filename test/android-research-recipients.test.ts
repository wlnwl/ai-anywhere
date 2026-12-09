import assert from 'node:assert/strict';
import test from 'node:test';
import { researchRecipients } from '../mobile-android/engine/research-recipients.js';

const routes = [
  { id: 'api:dot', name: 'Dot', aliases: [], runtime: 'botark-dot', webSearch: true },
  { id: 'api:custom', name: 'DeepSeek', aliases: [], runtime: 'openai', webSearch: false },
];

test('Android shows room defaults, while web search requires explicit capable recipients', () => {
  assert.deepEqual(researchRecipients('查资料', [], routes, []), {
    names: ['Dot'], explicit: false, searchable: false, api: false,
  });
  assert.deepEqual(researchRecipients('@Dot 查资料', ['api:dot'], routes, []), {
    names: ['Dot'], explicit: true, searchable: true, api: false,
  });
  assert.deepEqual(researchRecipients('查资料', [], routes, [], []), {
    names: [], explicit: false, searchable: false, api: false,
  });
});

test('Android preserves the API disclosure for a default responder and a mixed message', () => {
  assert.deepEqual(researchRecipients('查资料', [], routes, [], ['api:custom']), {
    names: ['DeepSeek'], explicit: false, searchable: false, api: true,
  });
  assert.deepEqual(researchRecipients('@Dot 查资料', ['api:custom'], routes, []), {
    names: ['Dot', 'DeepSeek'], explicit: true, searchable: false, api: true,
  });
  assert.ok(researchRecipients('@[不存在] 查资料', [], routes, []).error);
  assert.equal(researchRecipients('引用 `@DeepSeek`', [], routes, []).api, false);
});
