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
    members: ['server', 'second', 'fixed', 'remote'].map(deviceId => ({ deviceId, enabled: true, workspace: '/repo' })) };
  let revision = 0, reads = 0;
  const writes: Record<string, unknown>[] = [];
  let apply = (_action: string, _data: Record<string, unknown>) => {};
  let error = 'request_timeout';
  const request = async <T,>(action: string, data: Record<string, unknown>) => {
    if (action === 'collab.list') {
      reads++;
      return { projects: [project], canManageChannels: true, agentCatalog: [
        { id: 'server', name: 'Server', host: 'build-server', runtime: 'codex', aliases: [], botModels: [
          { id: 'reasoner', label: 'Reasoner', efforts: ['low', 'high', 'xhigh', 'ultra'] }, { id: 'quick', efforts: ['low'] },
        ] },
        { id: 'second', name: 'Second CLI', host: 'build-server', runtime: 'antigravity', aliases: [], botModels: [{ id: 'solo', efforts: [] }] },
        { id: 'fixed', name: 'Fixed', host: 'assistant-host', runtime: 'dot', aliases: [] },
        { id: 'remote', name: 'Remote Codex', host: 'other-server', runtime: 'codex', aliases: [],
          botModels: [{ id: 'remote-model', efforts: ['low', 'high'] }] },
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
    assert.equal(slider().getAttribute('max'), '4');
    assert.equal(slider().getAttribute('aria-valuetext'), '默认');
    await editField('input[name=reasoningEffort]', '3');
    assert.equal(slider().closest('.reasoning-slider')?.getAttribute('data-effort'), 'xhigh');
    assert.equal(slider().getAttribute('aria-valuetext'), '极高');
    await editField('input[name=reasoningEffort]', '4');
    assert.equal(slider().closest('.reasoning-slider')?.getAttribute('data-effort'), 'ultra');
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
    assert.equal(document.querySelector('.project-bot-open-presets'), null, 'existing roles are edited in place');
    await click('.project-bot-agent-trigger');
    assert.equal(document.querySelector('[data-model=reasoner]')?.getAttribute('aria-selected'), 'true');
    assert.equal(slider().getAttribute('aria-valuetext'), '高');
    assert.deepEqual(visibleModels(), ['reasoner', 'quick', 'solo'], 'an existing role sees both runtimes on this computer');
    await click('[data-route=second][data-model=solo]');
    assert.match(document.querySelector('.project-bot-agent-trigger')!.textContent!, /Second CLI · solo/);
    assert.equal(slider().value, '0', 'switching from Codex to agy resets its old reasoning level');
    await escapePicker();
    apply = () => {};
    await submit();
    assert.deepEqual(writes.at(-1), { projectId: project.id, id: expected.id, expectedRouteId: 'server', routeId: 'second',
      name: expected.name, instructions: expected.instructions, model: 'solo', reasoningEffort: null });
    assert.ok(dialog(), 'a snapshot of the old runtime cannot confirm the edit');
    project = { ...project, bots: [{ ...expected, routeId: 'second', model: 'solo', reasoningEffort: undefined }] };
    await render();
    assert.ok(!dialog());

    await click('.fusion-bot-edit');
    await chooseHost('other-server');
    await click('.project-bot-agent-trigger');
    assert.deepEqual(visibleModels(), ['remote-model']);
    assert.equal(document.querySelector('.bot-agent-default')?.getAttribute('aria-pressed'), 'true');
    await escapePicker();
    error = 'collab_bot_route_changed';
    await submit();
    assert.match(dialog()!.querySelector('[role=alert]')!.textContent!, /重新打开 Bot 设置/);
    assert.deepEqual(writes.at(-1), { projectId: project.id, id: expected.id, expectedRouteId: 'second', routeId: 'remote',
      name: expected.name, instructions: expected.instructions, model: null, reasoningEffort: null });
    await click('.project-bot-close');

    project = { ...project, bots: [expected] };
    error = 'request_timeout';
    await render();
    await click('.fusion-bot-edit');
    await click('.project-bot-agent-trigger');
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

    await click('.project-bot-close');
    await click('.fusion-bots-create');
    await chooseHost('other-server');
    await click('.project-bot-agent-trigger');
    await click('[data-model=remote-model]');
    await editField('input[name=reasoningEffort]', '2');
    await escapePicker();

    const { orcaBotPresets } = await import('../web/src/orca-bot-presets.js');
    const selected = orcaBotPresets.find(preset => preset.id === 'bug-investigation')!;
    assert.ok(selected);
    assert.match(selected.name, /[\u3400-\u9fff]/u, 'the default locale exposes Chinese preset names');
    const writesBeforeBrowsing = writes.length;
    await click('.project-bot-open-presets');
    const search = 'input.project-bot-preset-search, .project-bot-preset-search input';
    await editField(search, 'no-matching-orca-preset');
    assert.equal(document.querySelectorAll('[data-orca-preset]').length, 0);
    await click('.project-bot-preset-back');
    assert.equal(document.querySelector<HTMLInputElement>('dialog input[name=name]')!.value, '');
    await click('.project-bot-open-presets');
    await click('[data-orca-preset="pr-review"]');
    await click('.project-bot-open-presets');
    await editField(search, selected.name);
    assert.deepEqual([...document.querySelectorAll('[data-orca-preset]')].map(el => el.getAttribute('data-orca-preset')), [selected.id]);
    await click('[data-orca-preset="bug-investigation"]');
    assert.equal(document.querySelector<HTMLInputElement>('dialog input[name=name]')!.value, selected.name);
    // React initializes a freshly mounted textarea via defaultValue. LinkeDOM does not reflect it to value.
    assert.equal(document.querySelector<HTMLTextAreaElement>('dialog textarea[name=instructions]')!.defaultValue, selected.instructions);
    assert.equal(writes.length, writesBeforeBrowsing, 'browsing or choosing a preset never creates a bot');
    assert.equal(document.querySelector<HTMLButtonElement>('dialog button[type=submit]')!.disabled, false);
    error = 'request_timeout';
    apply = (_action, data) => {
      project = { ...project, bots: [{ id: String(data.createId), name: selected.name, instructions: selected.instructions,
        routeId: 'remote', model: 'remote-model', reasoningEffort: 'high' }] };
    };
    await submit();
    const saved = writes.at(-1)!;
    assert.match(String(saved.createId), /^bot:[\da-f-]{36}$/);
    assert.deepEqual(saved, { projectId: project.id, createId: saved.createId, routeId: 'remote', name: selected.name,
      instructions: selected.instructions, model: 'remote-model', reasoningEffort: 'high' });
    assert.equal(dialog(), null, 'the board confirms the selected preset and runtime on readback');

    await click('.fusion-bots-create');
    await click('.project-bot-open-presets');
    const { threeProvincesRoles } = await import('../src/shared/three-provinces.js');
    const ministry = threeProvincesRoles.find(role => role.id === 'works')!;
    const category = document.querySelector<HTMLSelectElement>('.project-bot-preset-filters select')!;
    await act(async () => {
      for (const previous of category.querySelectorAll<HTMLOptionElement>('option[selected]')) previous.selected = false;
      category.querySelector<HTMLOptionElement>('option[value="three-provinces"]')!.selected = true;
      category.dispatchEvent(new window.Event('change', { bubbles: true }));
    });
    assert.deepEqual([...document.querySelectorAll('.project-bot-preset-list strong')].map(el => el.textContent),
      threeProvincesRoles.map(role => role.name));
    await editField(search, '代码实现');
    assert.deepEqual([...document.querySelectorAll('.project-bot-preset-list strong')].map(el => el.textContent), ['工部（代码实现与构建）']);
    await click('[data-orca-preset="works"]');
    assert.equal(document.querySelector<HTMLInputElement>('dialog input[name=name]')!.value, ministry.name);
    assert.equal(document.querySelector<HTMLTextAreaElement>('dialog textarea[name=instructions]')!.defaultValue, ministry.instructions);
    await input('name', '工部 Android');
    apply = (_action, data) => {
      project = { ...project, bots: [{ id: String(data.createId), name: String(data.name), instructions: String(data.instructions), routeId: String(data.routeId) }] };
    };
    await submit();
    assert.equal(writes.at(-1)?.name, '工部 Android');
    assert.equal(writes.at(-1)?.instructions, ministry.instructions);
    assert.equal(dialog(), null);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
