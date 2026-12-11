import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';
import type { DirectTurn } from '../src/shared/direct-chat.js';

test('Bot opens a private chat with isolated drafts, delivery and history, and separate activity, edit and room actions', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null });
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
  const privateTurns: DirectTurn[] = [];
  const sends: Record<string, unknown>[] = [];
  let viewerId = 'user';
  const request = async <T,>(action: string, payload: Record<string, unknown>) => {
    calls.push(action);
    if (action === 'botDirect.history') {
      assert.equal(payload.projectId, project.id);
      assert.ok(bots.some(bot => bot.id === payload.botId));
      return { turns: viewerId === 'user' && payload.botId === bots[0].id ? [...privateTurns] : [], hasMore: false } as T;
    }
    if (action === 'botDirect.send') {
      sends.push(payload);
      const turn: DirectTurn = { clientMessageId: String(payload.clientMessageId), text: String(payload.text), createdAt: 30, updatedAt: 30, status: 'pending' };
      privateTurns.push(turn);
      return { turn } as T;
    }
    return (action === 'collab.list' ? { projects: [project], viewerId, canManageChannels: true, agentCatalog: [
      { id: 'agy', name: 'agy', runtime: 'antigravity', host: 'desktop', online: true, aliases: [] },
    ] } : { files: [] }) as T;
  };
  let revision = 0;
  const render = () => act(async () => root.render(createElement(Board, { view: 'board', isOwner: true, setView() {}, onClose() {}, request,
    revision: ++revision, directRevisions: { ['project-bot:court:' + bots[0].id]: revision }, relayOnline: true, deviceIds: ['agy'], onlineIds: ['agy'], labels: {} })));
  const click = async (element: HTMLElement | null | undefined) => {
    assert.ok(element, 'expected clickable element');
    await act(async () => element.click());
  };
  const selectBot = (name: string) => click([...document.querySelectorAll<HTMLButtonElement>('.fusion-bot-row button')]
    .find(button => button.querySelector('strong')?.textContent === name));
  const openActivity = () => click(document.querySelector<HTMLButtonElement>('.project-bot-activity-button'));
  const field = () => document.querySelector<HTMLTextAreaElement>('.project-bot-chat textarea')!;
  const type = async (text: string) => {
    Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!.set!.call(field(), text);
    await act(async () => { field().dispatchEvent(new window.Event('input', { bubbles: true })); });
  };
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
    assert.equal(document.querySelector('.bot-activity-panel'), null);
    assert.match(document.querySelector('.project-bot-chat .conversation-title')!.textContent!, /兵部/);
    assert.ok(document.querySelector('.project-bot-chat + .workspace-dock-region[hidden]'));
    const shared = () => document.querySelector('.project-bot-chat .direct-room-history')!;
    assert.match(shared().textContent!, /请核对重连测试/);
    assert.doesNotMatch(shared().textContent!, /请检查权限|AUDIT_FAILED|UNATTRIBUTED|INTERNAL_/);
    assert.equal(shared().querySelector('details summary')?.textContent, '执行详情');
    assert.match(shared().querySelector('details li:last-child')?.textContent ?? '', /已启动测试或检查/);
    assert.ok(document.querySelector('.project-bot-chat button[aria-label="发送"] [data-send-arrow]'));
    assert.equal(document.querySelector('.project-bot-chat .direct-empty'), null);
    await type('仅给兵部的草稿');
    await selectBot('刑部');
    assert.equal(field().defaultValue, '');
    await type('仅给刑部的草稿');
    await selectBot('兵部');
    assert.equal(field().defaultValue, '仅给兵部的草稿');
    assert.equal(sends.length, 0);
    await act(async () => { document.querySelector('.project-bot-chat form.composer')!.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); });
    assert.equal(sends.length, 1);
    assert.deepEqual(sends[0], { projectId: project.id, botId: bots[0].id, clientMessageId: privateTurns[0].clientMessageId, text: '仅给兵部的草稿' });
    assert.match(document.querySelector('.project-bot-chat [role=log]')!.textContent!, /等待助手回复/);
    privateTurns[0] = { ...privateTurns[0], status: 'completed', reply: 'PRIVATE_REPLY', updatedAt: 40 };
    await render();
    assert.match(document.querySelector('.project-bot-chat [role=log]')!.textContent!, /PRIVATE_REPLY/);
    assert.doesNotMatch(document.querySelector('.project-room')!.textContent!, /PRIVATE_REPLY|仅给兵部/);
    await selectBot('刑部');
    assert.doesNotMatch(document.querySelector('.project-bot-chat [role=log]')!.textContent!, /PRIVATE_REPLY/);
    assert.equal(field().defaultValue, '仅给刑部的草稿');
    await selectBot('兵部');
    await openActivity();
    assert.deepEqual(ids(), ['recheck']);
    assert.match(dialog().textContent!, /请核对重连测试/);
    assert.match(dialog().textContent!, /已启动测试或检查/);
    assert.doesNotMatch(dialog().textContent!, /AUDIT_FAILED|UNATTRIBUTED|INTERNAL_/);
    const milestone = [...dialog().querySelectorAll('li')].find(row => row.textContent?.includes('已启动测试或检查'));
    assert.equal(milestone?.querySelector('time')?.getAttribute('dateTime'), new Date(1007).toISOString());
    project = { ...project, tasks: [{ ...first, status: 'completed', result: 'RECONNECT_OK', updatedAt: 1010 }, second, legacy] };
    await render();
    assert.deepEqual(ids(), ['recheck']);
    assert.match(shared().querySelector('.direct-reply .message.assistant')?.textContent ?? '', /RECONNECT_OK/);
    assert.doesNotMatch(shared().textContent!, /PRIVATE_REPLY/);
    assert.match(dialog().textContent!, /RECONNECT_OK/);
    assert.match(dialog().textContent!, /当前没有进行中的任务/);
    await click(panelButton('查看原消息'));
    assert.equal(document.querySelector('.bot-activity-panel'), null);
    assert.ok(document.querySelector('.room-thread[id$="msg-0"]'), 'source opened in its workspace');
    assert.ok(scrolled.some(id => id.endsWith('msg-0')), 'scrolled to this specific message');
    await selectBot('刑部');
    assert.match(shared().textContent!, /请检查权限.*AUDIT_FAILED/);
    assert.doesNotMatch(shared().textContent!, /RECONNECT_OK|PRIVATE_REPLY/);
    await openActivity();
    assert.deepEqual(ids(), ['audit']);
    assert.match(dialog().textContent!, /AUDIT_FAILED/);
    assert.doesNotMatch(dialog().textContent!, /RECONNECT_OK/);
    await click(panelButton('在聊天室点名'));
    assert.equal(document.querySelector('.bot-activity-panel'), null);
    assert.match(document.querySelector<HTMLTextAreaElement>('.project-room textarea')!.value, /@\[刑部\]/);
    await selectBot('户部');
    await openActivity();
    assert.deepEqual(ids(), []);
    assert.match(dialog().textContent!, /暂无执行记录/);
    await click(panelButton('关闭'));
    assert.ok(field());
    await click(document.querySelector('.project-bot-chat button[aria-label="返回项目聊天室"]'));
    assert.equal(field(), null);
    viewerId = 'other-user';
    await render();
    await selectBot('兵部');
    assert.doesNotMatch(document.querySelector('.project-bot-chat [role=log]')!.textContent!, /PRIVATE_REPLY/);
    await click(shared().querySelector('button'));
    assert.equal(field(), null);
    assert.ok(document.querySelector('.room-thread[id$="msg-0"]'));
    await selectBot('刑部');
    assert.equal(field().defaultValue, '');
    await click(document.querySelector('button[aria-label="编辑 兵部"]'));
    assert.ok(document.querySelector('dialog.project-bot-dialog input[name=name]'));
    assert.equal(sends.length, 1);
    assert.ok(calls.every(action => ['collab.list', 'collab.files', 'botDirect.history', 'botDirect.send'].includes(action)), 'private chat never sends a room message or publishes a task');
  } finally { await act(async () => root.unmount()); }
});
