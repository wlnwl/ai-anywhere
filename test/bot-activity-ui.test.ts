import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';

test('opening a Bot shows its own live work and history, with separate edit, mention and source actions', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(window, 'location', { value: { protocol: 'https:', search: '?project=court&section=room' }, configurable: true });
  const scrolled: string[] = [];
  Object.assign(window.HTMLElement.prototype, {
    showModal() { this.setAttribute('open', ''); }, close() { this.removeAttribute('open'); },
    scrollIntoView() { scrolled.push(this.id); },
  });
  window.HTMLTextAreaElement.prototype.setSelectionRange = () => {};
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true, requestAnimationFrame: (cb: FrameRequestCallback) => cb(0) };
  for (const [key, value] of Object.entries(globals)) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable: true });
    t.after(() => previous ? Object.defineProperty(globalThis, key, previous) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.getElementById('root')!);
  const bots = ['兵部', '刑部', '户部'].map((name, index) => ({
    id: 'bot:' + index, name, routeId: index < 2 ? 'agy' : 'missing', instructions: 'INTERNAL_ROLE_PROMPT',
  }));
  const messages = ['请核对重连测试', '请检查权限'].map((text, i) => ({
    id: 'msg-' + i, workspaceId: 'lab', text, targetDeviceIds: [bots[i].id], authorId: 'user', authorName: 'User', createdAt: 1000 + i,
  }));
  const first: CollabTask = {
    id: 'recheck', roomBotId: bots[0].id, roomAgentName: '旧的显示名', title: 'Group chat', roomMessageId: messages[0].id,
    instructions: 'INTERNAL_DISPATCH_INSTRUCTIONS', fileIds: [], botModel: 'gemini-test', roomCourtStage: 'review',
    status: 'running', result: '', targetDeviceId: 'agy', deviceId: 'agy', createdAt: 1001, updatedAt: 1007,
    roomProgress: { claimedAt: 1002, events: [{ kind: 'testing', at: 1007 }] },
  };
  // A second Bot and a legacy unowned task run on the same host. Neither belongs to the selected Bot.
  const second: CollabTask = { ...first, id: 'audit', roomBotId: bots[1].id, roomAgentName: bots[1].name,
    roomMessageId: messages[1].id, status: 'failed', result: 'AUDIT_FAILED' };
  const legacy: CollabTask = { ...first, id: 'legacy', roomBotId: undefined, roomAgentName: bots[0].name,
    status: 'completed', result: 'UNATTRIBUTED' };
  let project: CollabProject = { id: 'court', name: '三省六部', createdAt: 1, context: '', bots,
    members: [{ deviceId: 'agy', enabled: true, workspace: '/repo' }], workspaces: [{ id: 'lab', name: 'Lab', createdAt: 1 }],
    roomMessages: messages, tasks: [first, second, legacy] };
  const calls: string[] = [];
  const request = async <T,>(action: string) => {
    calls.push(action);
    return (action === 'collab.list' ? { projects: [project], viewerId: 'user', canManageChannels: true, agentCatalog: [
      { id: 'agy', name: 'agy', runtime: 'antigravity', host: 'desktop', online: true, aliases: [] },
    ] } : { files: [] }) as T;
  };
  let revision = 0;
  const render = () => act(async () => root.render(createElement(Board, { view: 'board', isOwner: true, setView() {}, onClose() {}, request,
    revision: ++revision, relayOnline: true, deviceIds: ['agy'], onlineIds: ['agy'], labels: {} })));
  const click = async (element: HTMLElement | null | undefined) => {
    assert.ok(element, 'expected clickable element');
    await act(async () => element.click());
  };
  const selectBot = (name: string) => click([...document.querySelectorAll<HTMLButtonElement>('.fusion-bot-row button')]
    .find(button => button.querySelector('strong')?.textContent === name));
  const dialog = () => {
    const el = document.querySelector<HTMLElement>('.bot-activity-panel');
    assert.ok(el, 'expected Bot activity dialog');
    return el;
  };
  const ids = () => [...dialog().querySelectorAll<HTMLElement>('[data-task-id]')].map(item => item.dataset.taskId);
  const panelButton = (label: string) => [...dialog().querySelectorAll<HTMLButtonElement>('button')].find(button =>
    button.textContent?.trim() === label || button.getAttribute('aria-label') === label);
  try {
    await render();
    await selectBot('兵部');
    assert.deepEqual(ids(), ['recheck']);
    assert.match(dialog().textContent!, /请核对重连测试/);
    assert.match(dialog().textContent!, /已启动测试或检查/);
    assert.doesNotMatch(dialog().textContent!, /AUDIT_FAILED|UNATTRIBUTED|INTERNAL_/);
    const milestone = [...dialog().querySelectorAll('li')].find(row => row.textContent?.includes('已启动测试或检查'));
    assert.equal(milestone?.querySelector('time')?.getAttribute('dateTime'), new Date(1007).toISOString());
    project = { ...project, tasks: [{ ...first, status: 'completed', result: 'RECONNECT_OK', updatedAt: 1010 }, second, legacy] };
    await render();
    assert.deepEqual(ids(), ['recheck']);
    assert.match(dialog().textContent!, /RECONNECT_OK/);
    assert.match(dialog().textContent!, /当前没有进行中的任务/);
    await click(panelButton('查看原消息'));
    assert.equal(document.querySelector('.bot-activity-panel'), null);
    assert.ok(document.querySelector('.room-thread[id$="msg-0"]'), 'source opened in its workspace');
    assert.ok(scrolled.some(id => id.endsWith('msg-0')), 'scrolled to this specific message');
    await selectBot('刑部');
    assert.deepEqual(ids(), ['audit']);
    assert.match(dialog().textContent!, /AUDIT_FAILED/);
    assert.doesNotMatch(dialog().textContent!, /RECONNECT_OK/);
    await click(panelButton('在聊天室点名'));
    assert.equal(document.querySelector('.bot-activity-panel'), null);
    assert.match(document.querySelector<HTMLTextAreaElement>('.project-room textarea')!.value, /@\[刑部\]/);
    await selectBot('户部');
    assert.deepEqual(ids(), []);
    assert.match(dialog().textContent!, /暂无执行记录/);
    await click(panelButton('关闭'));
    await click(document.querySelector('button[aria-label="编辑 兵部"]'));
    assert.ok(document.querySelector('dialog.project-bot-dialog input[name=name]'));
    assert.ok(calls.every(action => ['collab.list', 'collab.files'].includes(action)), 'inspecting or mentioning a Bot never sends a message or runs a task');
  } finally { await act(async () => root.unmount()); }
});
