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

const courtRoutes = [
  { id: 'pc-codex', name: 'Codex', aliases: [], online: true },
  { id: 'pc-agy', name: 'agy', aliases: [], online: false },
];
const war = { id: 'bot-war', name: '兵部（测试与故障排查）', routeId: 'pc-agy', instructions: '' };
const lead = { id: 'bot-lead', name: '尚书省（总指挥、派工与汇总）', routeId: 'pc-codex', instructions: '' };
const disabled = { ...war, id: 'bot-disabled', routeId: 'removed-route' };
const court = (text: string, caret = text.length, selected: string[] = []) =>
  researchRecipients(text, selected, courtRoutes, [lead, war, disabled], [lead.id], caret);

test('Android court completes short names to the assigned Bot, showing its duties and host availability', () => {
  const text = '请 @兵部';
  const choice = { id: war.id, name: war.name, online: false, mention: `@[${war.name}]` };
  const preview = court(text);
  assert.deepEqual(preview.completion, { start: 2, end: 5, choices: [choice] });
  assert.deepEqual(preview.targetIds, [war.id]);
  assert.deepEqual(preview.names, [war.name]);
  assert.deepEqual(court('请 @兵').completion?.choices, [choice]);
  assert.ok(court('请 @兵').error);
  assert.deepEqual(court(choice.mention + ' 核对本次测试', undefined, [war.id]).targetIds, [war.id]);
  assert.deepEqual(court('@').completion?.choices.map(c => c.id), [lead.id, war.id]);
});

test('Android court leaves unmentioned dispatch to the project template and ignores quoted mentions', () => {
  for (const text of ['请起草计划', '示例 `@兵部`', '> @兵部', '    @兵部']) {
    const preview = court(text);
    assert.deepEqual(preview.targetIds, []);
    assert.deepEqual(preview.names, [lead.name]);
    assert.equal(preview.completion, null);
  }
  assert.equal(court('@兵部', -1).completion, null);
  assert.deepEqual(court('请处理', undefined, [war.id]).targetIds, [war.id]);
});

test('Android court offers stable Bot IDs when two eligible Bots have the same display name', () => {
  const bots = [war, { ...war, id: 'bot-war-copy' }];
  const preview = researchRecipients('@兵部', [], courtRoutes, bots, [], 3);
  assert.ok(preview.error);
  assert.deepEqual(preview.completion?.choices.map(c => c.mention), ['@[bot-war]', '@[bot-war-copy]']);
  assert.deepEqual(researchRecipients('@[bot-war-copy] 核对', [], courtRoutes, bots, [], -1).targetIds, ['bot-war-copy']);
});
