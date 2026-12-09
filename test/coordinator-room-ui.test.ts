import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

test('create a coordinator room from the workbench and send the coordinator an ordinary message', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  Object.assign(window.HTMLElement.prototype, {
    showModal() { this.setAttribute('open', ''); },
    close() { this.removeAttribute('open'); },
  });
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const address = new URL('https://team.test/workspace');
  const globals = { window, document, location: address, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (cb: FrameRequestCallback) => cb(0),
    history: { replaceState(_state: unknown, _title: string, url: URL) { address.href = url.href; } } };
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable: true });
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.querySelector('main')!);
  const source: CollabProject = { id: 'source', name: 'Existing', context: '', createdAt: 1,
    members: [{ deviceId: 'pc', enabled: true, workspace: 'D:/dev' }], tasks: [] };
  const team: CollabProject = { ...source, id: 'team', name: '总指挥聊天室', roomResponderIds: ['lead'],
    coordinatorRoom: { leadBotId: 'lead', workerBotIds: ['worker', 'second'] },
    bots: [{ id: 'lead', routeId: 'pc', name: '总指挥', instructions: '' },
      { id: 'worker', routeId: 'pc', name: '执行 Bot 1', instructions: '' },
      { id: 'second', routeId: 'api:test', name: '执行 Bot 2', instructions: '' }],
    members: [...source.members, { deviceId: 'api:test', enabled: true, workspace: '' }] };
  const projects = [source];
  const catalog = ['pc', 'api:test', 'unbound', 'offline'].map(id => ({ id, name: id, aliases: [], runtime: 'test', online: id !== 'offline', publicationRead: true }));
  const writes: { action: string; payload: Record<string, unknown> }[] = [];
  let supported = true;
  let canManage = false;
  const request = async <T,>(action: string, payload: Record<string, unknown>) => {
    if (action === 'collab.list') return { projects, coordinatorRoomTemplate: supported, canManageChannels: canManage, agentCatalog: catalog, viewerId: 'user' } as T;
    if (action === 'collab.files.list') return { files: [] } as T;
    writes.push({ action, payload });
    if (action === 'collab.createProject' && writes.length === 1) throw Error('request_timeout');
    if (action === 'collab.createProject') projects.push(team);
    if (action === 'collab.configureCoordinator') {
      team.coordinatorId = payload.coordinatorId as string || undefined;
      team.roomResponderIds = [team.coordinatorId ?? 'lead'];
    }
    return { project: team } as T;
  };
  let renderKey = 0;
  const open = (owner: boolean) => act(async () => root.render(createElement(Board, { key: ++renderKey,
    view: 'board', setView() {}, onClose() {}, isOwner: owner, relayOnline: true, request, revision: 0, deviceIds: ['pc'], onlineIds: ['pc'], labels: {} })));
  const element = <E extends Element>(selector: string) => {
    const el = document.querySelector<E>(selector);
    assert.ok(el, selector);
    return el;
  };
  const click = (selector: string) => act(async () => element<HTMLElement>(selector).click());
  const choose = (name: string, value: string) => act(async () => {
    const selector = 'select[name="' + name + '"]';
    // linkedom only clears the previous selection within the same optgroup.
    for (const previous of document.querySelectorAll<HTMLOptionElement>(selector + ' option[selected]')) previous.selected = false;
    element<HTMLOptionElement>(selector + ' option[value="' + value + '"]').selected = true;
    element(selector).dispatchEvent(new window.Event('change', { bubbles: true }));
  });
  const submit = (selector: string) => act(async () => {
    element(selector).dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true }));
  });
  try {
    for (const [owner, capability] of [[false, true], [true, false]]) {
      supported = capability;
      await open(owner);
      await click('.workspace-project-add');
      assert.ok(document.querySelector('.project-create-form'));
      assert.equal(document.querySelector('[name=roomTemplate]'), null);
    }
    supported = true;
    await open(true);
    await click('.workspace-project-add');
    await choose('roomTemplate', 'coordinator');
    assert.equal(element<HTMLSelectElement>('[name=coordinatorRouteId]').value, 'pc');
    assert.equal(document.querySelector('[value=offline]'), null);
    assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, false);
    await choose('coordinatorRouteId', 'unbound');
    assert.ok(document.querySelector('[name=workspace-unbound]'));
    assert.equal(element<HTMLButtonElement>('.project-create-form .collab-primary').disabled, true);
    await choose('coordinatorRouteId', 'pc');
    await click('.project-create-form details > button');
    await choose('worker-1', 'api:test');
    await submit('.project-create-form');
    assert.match(element('.collab-error').textContent!, /request_timeout/);
    await submit('.project-create-form');
    const createId = writes[0].payload.createId;
    assert.match(String(createId), /^[a-f0-9-]{36}$/);
    assert.deepEqual(writes[1], writes[0]);
    assert.deepEqual(writes[0], { action: 'collab.createProject', payload: { name: '总指挥聊天室', context: '', createId, roomTemplate: 'coordinator',
      coordinatorRouteId: 'pc', workerRouteIds: ['pc', 'api:test'], sourceProjectId: 'source' } });
    assert.equal(address.searchParams.get('section'), 'room');
    assert.equal(address.searchParams.get('project'), 'team');
    assert.equal(element('.room-heading h3').textContent, '总指挥聊天室');
    assert.match(element('.room-empty').textContent!, /把第一项任务交给总指挥/);
    assert.equal(element('.room-auto-names').textContent, '总指挥');
    assert.match(element('.room-api-notice').textContent!, /分工时可能向模型 API/);
    const input = element<HTMLTextAreaElement>('.room-mention-field textarea');
    const goal = '整理发布清单';
    const descriptor = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!;
    descriptor.set!.call(input, goal);
    await act(async () => { input.dispatchEvent(new window.Event('input', { bubbles: true })); });
    await submit('form.room-composer');
    assert.equal(writes[2]?.action, 'collab.room.send');
    assert.equal(writes[2]?.payload.projectId, 'team');
    assert.equal(writes[2]?.payload.text, goal);
    assert.deepEqual(writes[2]?.payload.targetDeviceIds, []);
    catalog.find(route => route.id === 'api:test')!.runtime = 'botark-dot';
    await open(true);
    assert.equal(element('.room-heading h3').textContent, '总指挥聊天室');
    assert.equal(document.querySelector('.room-api-notice'), null);
    async function settings() {
      const button = [...document.querySelectorAll('button')].find(node => node.getAttribute('aria-label') === '项目设置');
      assert.ok(button);
      await act(async () => button.click());
      return element<HTMLSelectElement>('dialog[open] select[name=projectCoordinatorId]');
    }
    assert.equal((await settings()).disabled, true);
    canManage = true;
    address.searchParams.set('section', 'settings');
    await open(true);
    const picker = () => element<HTMLSelectElement>('dialog[open] select[name=projectCoordinatorId]');
    assert.deepEqual([...picker().querySelectorAll('optgroup')].map(group => group.label || group.getAttribute('label')), ['项目 Bot', 'Agent']);
    assert.deepEqual([...picker().querySelectorAll('option')].map(option => option.value), ['', 'lead', 'worker', 'second', 'pc', 'api:test']);
    for (const id of ['worker', 'pc', '']) {
      await choose('projectCoordinatorId', id);
      assert.deepEqual(writes.at(-1), { action: 'collab.configureCoordinator', payload: { projectId: 'team', coordinatorId: id || null } });
      await open(true);
      assert.equal(picker().value, id);
    }
    team.bots = [];
    await open(true);
    const emptyGroup = element('select[name=projectCoordinatorId] optgroup[label="项目 Bot"]');
    assert.match(emptyGroup.querySelector('option[disabled]')?.textContent ?? '', /还没有 Bot/);
    const createBot = element<HTMLButtonElement>('section:has(>h3>label[for=project-coordinator]) button');
    await import('../web/src/project-bot-dialog.js');
    await act(async () => createBot.click());
    assert.ok(document.querySelector('dialog.project-bot-dialog[open]'));
    assert.ok(document.querySelector('dialog.workspace-tool-drawer[open]'));
  } finally { await act(async () => root.unmount()); }
});
