import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, ProjectBot } from '../src/shared/collaboration.js';

test('the bot editor selects node-specific models and efforts and reconciles receipts by complete configuration', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null });
  Object.defineProperty(window, 'location', { value: { protocol: 'https:', search: '?project=p' }, configurable: true });
  Object.assign(window.HTMLElement.prototype, { showModal() {}, close() {} });
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true, requestAnimationFrame: (cb: FrameRequestCallback) => cb(0) };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.getElementById('root')!);
  let project: CollabProject = { id: 'p', name: 'Team', context: '', createdAt: 1, tasks: [],
    members: ['server', 'second', 'fixed'].map(deviceId => ({ deviceId, enabled: true, workspace: '/repo' })) };
  let revision = 0, reads = 0;
  const writes: Record<string, unknown>[] = [];
  let apply = (_action: string, _data: Record<string, unknown>) => {};
  let error = 'request_timeout';
  const request = async <T,>(action: string, data: Record<string, unknown>) => {
    if (action === 'collab.list') {
      reads++;
      return { projects: [project], canManageChannels: true, agentCatalog: [
        { id: 'server', name: 'Server', host: 'build-server', runtime: 'codex', aliases: [], botModels: [
          { id: 'reasoner', label: 'Reasoner', efforts: ['low', 'high'] }, { id: 'quick', efforts: ['low'] },
        ] },
        { id: 'second', name: 'Second CLI', host: 'build-server', runtime: 'antigravity', aliases: [], botModels: [{ id: 'solo', efforts: [] }] },
        { id: 'fixed', name: 'Fixed', host: 'assistant-host', runtime: 'dot', aliases: [] },
      ] } as T;
    }
    if (action === 'collab.saveBot' || action === 'collab.removeBot') { writes.push(data); apply(action, data); throw Error(error); }
    return { files: [] } as T;
  };
  const render = () => act(async () => root.render(createElement(Board, { view: 'board', isOwner: true, setView() {}, onClose() {}, request,
    revision: ++revision, relayOnline: true, deviceIds: ['server'], onlineIds: ['server'], labels: {} })));
  const click = (selector: string) => act(async () => { const el = document.querySelector<HTMLElement>(selector); assert.ok(el, selector); el.click(); });
  const submit = () => act(async () => { document.querySelector('dialog form')!.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); });
  const input = (name: 'name' | 'instructions', value: string) => act(async () => {
    const el = document.querySelector('dialog [name=' + name + ']')!;
    if (name === 'name') el.setAttribute('type', 'text');
    const proto = name === 'name' ? window.HTMLInputElement.prototype : window.HTMLTextAreaElement.prototype;
    Object.getOwnPropertyDescriptor(proto, 'value')!.set!.call(el, value);
    el.dispatchEvent(new window.Event('input', { bubbles: true }));
  });
  const dialog = () => document.querySelector('dialog.project-bot-dialog');
  const slider = () => document.querySelector<HTMLInputElement>('dialog input[name=reasoningEffort]')!;
  const visibleModels = () => [...document.querySelectorAll('.bot-agent-list [data-model]')].map(button => button.getAttribute('data-model'));
  const editField = (selector: string, value: string) => act(async () => {
    const el = document.querySelector<HTMLInputElement>(selector)!;
    Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')!.set!.call(el, value);
    el.dispatchEvent(new window.Event('input', { bubbles: true }));
  });
  const escapePicker = () => act(async () => {
    const event = new window.Event('keydown', { bubbles: true, cancelable: true });
    Object.defineProperty(event, 'key', { value: 'Escape' });
    slider().dispatchEvent(event);
  });
  const chooseHost = async (host: string) => {
    await click('.workspace-host-trigger');
    const choice = [...document.querySelectorAll<HTMLElement>('[role=menuitemradio]')].find(el => el.textContent?.includes(host));
    assert.ok(choice);
    await act(async () => choice.click());
  };
  try {
    await render();
    await click('.fusion-bots-create');
    const nameField = document.querySelector<HTMLInputElement>('dialog input[name=name]')!;
    const createButton = document.querySelector<HTMLButtonElement>('dialog button[type=submit]')!;
    const nameHint = () => document.querySelector('dialog .project-bot-submit-hint');
    assert.match(dialog()!.querySelector('.project-bot-identity')!.textContent!, /Bot 名称\s*[（(]必填[）)]/);
    assert.equal(nameHint()?.textContent, '填写名称后即可创建 Bot。');
    assert.equal(nameField.getAttribute('aria-describedby'), nameHint()!.id);
    assert.ok(createButton.disabled);
    await input('instructions', 'Review releases');
    await input('name', '   ');
    assert.equal(nameHint()?.textContent, '填写名称后即可创建 Bot。');
    assert.ok(createButton.disabled);
    await input('name', 'QA');
    assert.equal(createButton.disabled, false, 'the default model and effort are sufficient');
    assert.ok(!nameHint()?.textContent?.includes('填写名称'));
    await click('.project-bot-agent-trigger');
    assert.deepEqual(visibleModels(), ['reasoner', 'quick', 'solo']);
    assert.ok(slider().disabled);
    await editField('.bot-agent-search input', 'Second CLI');
    assert.deepEqual(visibleModels(), ['solo']);
    await click('[data-model=solo]');
    assert.ok(slider().disabled);
    await editField('.bot-agent-search input', 'asoner');
    assert.deepEqual(visibleModels(), ['reasoner']);
    await click('[data-model=reasoner]');
    assert.equal(slider().getAttribute('max'), '2');
    await editField('input[name=reasoningEffort]', '2');
    assert.equal(slider().getAttribute('aria-valuetext'), '高');
    await editField('.bot-agent-search input', '');
    await click('[data-model=quick]');
    assert.equal(slider().getAttribute('max'), '1');
    assert.equal(slider().value, '0');
    await escapePicker();
    assert.equal(document.querySelector('.bot-agent-popup'), null);
    await chooseHost('assistant-host');
    await click('.project-bot-agent-trigger');
    assert.deepEqual(visibleModels(), []);
    assert.ok(slider().disabled);
    await escapePicker();
    await chooseHost('build-server');
    await click('.project-bot-agent-trigger');
    assert.equal(document.querySelector('.bot-agent-default')?.getAttribute('aria-pressed'), 'true');
    await click('[data-model=reasoner]');
    await editField('input[name=reasoningEffort]', '2');
    await escapePicker();
    await input('instructions', 'Check releases');
    assert.equal(nameField.value, 'QA', 'switching hosts and models preserves the bot name');
    assert.equal(createButton.disabled, false);
    const before = reads;
    apply = (_action, data) => {
      // A bot with identical text but a different ID came from a different creation.
      project = { ...project, bots: [{ id: 'bot:other', name: String(data.name), instructions: String(data.instructions), routeId: 'server' }] };
    };
    await submit();
    assert.ok(reads > before, 'timeout requests a new project snapshot');
    assert.equal(writes[0].name, 'QA');
    assert.equal(writes[0].instructions, 'Check releases');
    assert.equal(writes[0].routeId, 'server');
    assert.equal(writes[0].model, 'reasoner');
    assert.equal(writes[0].reasoningEffort, 'high');
    assert.ok(dialog());
    const expected: ProjectBot = { id: String(writes[0].createId), name: 'QA', instructions: 'Check releases', routeId: 'server',
      model: 'reasoner', reasoningEffort: 'high' };
    apply = () => { project = { ...project, bots: [{ ...expected, reasoningEffort: 'low' }] }; };
    await submit();
    assert.equal(writes[1].createId, expected.id);
    assert.equal(writes.length, 2, 'only explicit submits perform writes');
    assert.ok(dialog(), 'a different effort cannot confirm the submitted config');
    project = { ...project, bots: [expected] };
    await render();
    assert.ok(!dialog(), 'exact creation is confirmed by readback');

    await click('.fusion-bot-edit');
    await click('.project-bot-agent-trigger');
    assert.equal(document.querySelector('[data-model=reasoner]')?.getAttribute('aria-selected'), 'true');
    assert.equal(slider().getAttribute('aria-valuetext'), '高');
    await click('.bot-agent-default');
    await escapePicker();
    await input('instructions', 'Check migrations');
    apply = () => {};
    await submit();
    assert.equal(writes.at(-1)!.model, null);
    assert.equal(writes.at(-1)!.reasoningEffort, null);
    assert.ok(dialog(), 'same ID and name but a different role cannot confirm an edit');
    project = { ...project, bots: [{ id: expected.id, name: expected.name, routeId: expected.routeId, instructions: 'Check migrations' }] };
    await render();
    assert.ok(!dialog(), 'a subsequent shared project update confirms the edit');

    await click('.fusion-bot-edit');
    await click('.project-bot-remove');
    await click('.project-bot-actions button:last-child');
    assert.ok(dialog(), 'an existing bot cannot confirm deletion');
    error = 'collab_bot_not_found';
    apply = () => { project = { ...project, bots: [] }; };
    await click('.project-bot-actions button:last-child');
    assert.equal(writes.at(-1)!.id, expected.id);
    assert.ok(!dialog(), 'retrying a committed deletion confirms absence on readback');

    await click('.fusion-bots-create');
    await input('name', 'QA');
    error = 'account_forbidden';
    const priorReads = reads;
    await submit();
    assert.equal(reads, priorReads);
    assert.match(dialog()!.querySelector('[role=alert]')!.textContent!, /account_forbidden/);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
