import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, ProjectWorkspace } from '../src/shared/collaboration.js';

test('workspace creation opens the chosen project and host, retries one creation, and navigates back to the project room', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const address = new URL('https://workspace.test/workspace?project=local&section=room');
  Object.defineProperty(window, 'location', { value: address, configurable: true });
  Object.defineProperty(window, 'history', { value: {
    replaceState(_state: unknown, _title: string, url: URL) { address.href = url.href; },
  }, configurable: true });
  Object.assign(window.HTMLElement.prototype, { showModal() {}, close() {} });
  const saved = new Map<string, string>();
  const globals = { localStorage: { getItem: (key: string) => saved.get(key) ?? null, setItem: (key: string, value: string) => saved.set(key, value) }, window, document, IS_REACT_ACT_ENVIRONMENT: true, requestAnimationFrame: (cb: FrameRequestCallback) => cb(0) };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.getElementById('root')!);
  const projects: CollabProject[] = [
    { id: 'local', name: 'Local project', createdAt: 1, context: '', tasks: [], members: [
      { deviceId: 'desktop', enabled: true, workspace: 'C:/repo' },
    ] },
    { id: 'remote', name: 'Remote project', createdAt: 2, context: '', tasks: [], members: [
      { deviceId: 'cloud', enabled: true, workspace: '/repo/cloud' },
      { deviceId: 'worker', enabled: true, workspace: '/repo/worker' },
      { deviceId: 'api:foo', enabled: true, workspace: '' },
    ] },
  ];
  const catalog = [
    { id: 'desktop', name: 'Desktop Codex', host: 'workstation' },
    { id: 'cloud', name: 'Cloud Codex', host: 'cloud-vps' },
    { id: 'worker', name: 'Worker Codex', host: 'worker-vps' },
    { id: 'api:foo', name: 'API agent', host: 'api-only' },
  ].map(route => ({ ...route, runtime: 'codex', aliases: [], online: true }));
  const writes: Record<string, unknown>[] = [];
  const reads: Record<string, unknown>[] = [];
  const request = async <T,>(action: string, data: Record<string, unknown>) => {
    if (action === 'collab.list') {
      reads.push(data);
      const project = projects.find(item => item.id === data.projectId)!;
      return { projects, canManageChannels: true, agentCatalog: catalog.filter(route => project.members.some(member => member.deviceId === route.id)) } as T;
    }
    if (action === 'collab.createWorkspace') {
      writes.push(data);
      if (writes.length === 1) throw Error('request_timeout');
      const index = projects.findIndex(project => project.id === data.projectId);
      const space: ProjectWorkspace = { id: String(data.createId), routeId: String(data.routeId), name: String(data.name), createdAt: 3 };
      projects[index] = { ...projects[index], workspaces: [space], roomMessages: [
        { id: 'project-note', text: 'Only in the project room', authorId: 'user', authorName: 'User', targetDeviceIds: [], createdAt: 4 },
        { id: 'space-note', workspaceId: space.id, text: 'Only in the workspace room', authorId: 'user', authorName: 'User', targetDeviceIds: [], createdAt: 5 },
      ] };
      return { project: projects[index] } as T;
    }
    return { files: [] } as T;
  };
  function element<T extends Element>(selector: string) {
    const found = document.querySelector<T>(selector);
    assert.ok(found, selector);
    return found;
  }
  const click = (selector: string) => act(async () => element<HTMLElement>(selector).click());
  const select = (name: string, value: string) => act(async () => {
    const picker = element<HTMLSelectElement>('dialog select[name=' + name + ']');
    element<HTMLOptionElement>('dialog select[name=' + name + '] option[value="' + value + '"]').selected = true;
    picker.dispatchEvent(new window.Event('change', { bubbles: true }));
  });
  const submit = () => act(async () => {
    element('dialog form').dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true }));
  });
  const activeSpace = '.fusion-rail-workspaces li button[aria-current=page]';
  try {
    await act(async () => root.render(createElement(Board, { view: 'board', isOwner: true, setView() {}, onClose() {}, request,
      revision: 0, relayOnline: true, deviceIds: catalog.map(route => route.id), onlineIds: catalog.map(route => route.id), labels: {} })));
    await click('nav[aria-label=Bots] .fusion-bots-create');
    assert.ok(document.querySelector('.project-bot-dialog'));
    assert.ok(!document.querySelector('.workspace-create-dialog'));
    await click('.project-bot-close');
    assert.equal(element('.workspace-mode button').getAttribute('aria-pressed'), 'true');
    await click('.workspace-mode button:last-child');
    await click('.fusion-rail-workspaces .fusion-bots-create');
    assert.ok(document.querySelector('.workspace-create-dialog'));
    assert.ok(!document.querySelector('.project-bot-dialog'));
    assert.match(element('.workspace-host-trigger').textContent!, /workstation/);
    await select('agent', 'desktop');
    await select('project', 'remote');
    assert.equal(element<HTMLSelectElement>('dialog select[name=agent]').value, '', 'changing projects clears the previous agent');
    await click('.workspace-host-trigger');
    const choices = [...document.querySelectorAll<HTMLElement>('.workspace-host-options button')];
    assert.deepEqual(choices.map(button => button.querySelector('span')?.textContent), ['cloud-vps', 'worker-vps']);
    await act(async () => choices[1].click());
    assert.match(element('.workspace-create-form details code').textContent!, /\/repo\/worker/);
    assert.deepEqual([...document.querySelectorAll<HTMLOptionElement>('dialog select[name=agent] option')].map(o => o.value), ['', 'worker']);
    await submit();
    assert.ok(document.querySelector('.workspace-create-dialog [role=alert]'), 'missing receipt leaves the draft available to retry');
    assert.equal(writes[0].projectId, 'remote');
    assert.equal(writes[0].routeId, 'worker');
    assert.equal(writes[0].name, 'worker-vps');
    assert.ok(!('agentId' in writes[0]));
    assert.ok(reads.some(read => read.projectId === 'remote'), 'target project directory is requested');
    await submit();
    assert.equal(writes.length, 2);
    assert.deepEqual(writes[0], writes[1], 'retry reuses the same workspace ID');
    assert.ok(!document.querySelector('.workspace-create-dialog'));
    assert.match(element(activeSpace).textContent!, /worker-vps/);
    assert.equal(address.searchParams.get('workspace'), writes[0].createId);
    assert.equal(address.searchParams.get('project'), 'remote');
    assert.ok(reads.some(read => read.workspaceId === writes[0].createId));
    assert.match(document.body.textContent!, /Only in the workspace room/);
    assert.doesNotMatch(document.body.textContent!, /Only in the project room/);
    await click('.fusion-rail-chat');
    assert.equal(address.searchParams.get('workspace'), null);
    assert.equal(address.searchParams.get('project'), 'remote');
    assert.equal(element('.fusion-activity button[aria-label=协作聊天室]').getAttribute('aria-current'), 'page');
    assert.ok(!document.querySelector(activeSpace));
    assert.match(document.body.textContent!, /Only in the project room/);
    assert.doesNotMatch(document.body.textContent!, /Only in the workspace room/);
    await click('.fusion-rail-workspaces li button');
    assert.match(element(activeSpace).textContent!, /worker-vps/);
    assert.equal(address.searchParams.get('workspace'), writes[0].createId);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
