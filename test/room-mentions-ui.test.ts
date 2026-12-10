import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

test('the room combines typed and roster invitations, resolves ambiguous picks by ID, and gates web search', async () => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (callback: FrameRequestCallback) => callback(0) };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const root = createRoot(document.getElementById('root')!);
  const routes = [
    {id:'local', name:'Codex', webSearch:true, aliases:[]},
    {id:'api:one', name:'Dot 1', webSearch:false, aliases:['dot']},
    {id:'api:two', name:'Dot 2', webSearch:false, aliases:['dot']},
    {id:'other', name:'Codex', webSearch:true, aliases:[]},
  ].map(route => ({...route, runtime:'test', availability:'在线', online:true}));
  const project: CollabProject = {id:'proj', name:'Proj', createdAt:1, context:'', members:[],
    roomMessages:[{id:'thread', text:'Start', targetDeviceIds:[], authorId:'me', authorName:'User', createdAt:1}],
    tasks:[{id:'child', title:'Invite', instructions:'Inspect the tests', roomParentTaskId:'parent', roomCallerName:'Dot 2',
      roomMessageId:'thread', roomAgentName:'Codex', fileIds:[], status:'queued', targetDeviceId:'local', deviceId:null,
      result:'', createdAt:1, updatedAt:1}]};
  project.tasks.push({...project.tasks[0], id:'return', roomReturnForTaskId:'parent', roomParentTaskId:'child',
    roomCallerName:'Codex', targetDeviceId:'api:two', instructions:'Please confirm receipt'});
  const writes: Record<string, unknown>[] = [];
  try {
    await act(async () => root.render(createElement(CollaborationRoom, {project, agents:routes, busy:false, assign(){}, configure(){},
      async commit(action, payload) { assert.equal(action, 'collab.room.send'); writes.push(payload); return project; } })));
    assert.match(document.querySelector('.room-invitation')!.textContent!, /由 Dot 2 邀请.*Inspect the tests/);
    assert.match(document.querySelectorAll('.room-invitation')[1].textContent!, /Codex 回传给 Dot 2.*Please confirm receipt/);
    assert.equal(document.querySelector('.room-thread-receipt'), null, 'agent handoffs are not user invitations');
    const input = document.querySelector('textarea')!;
    input.setSelectionRange = (start, end) => { input.selectionStart = start!; input.selectionEnd = end!; };
    const type = async (value: string) => {
      const descriptor = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!;
      descriptor.set!.call(input, value);
      input.setSelectionRange(value.length, value.length);
      await act(async () => { input.dispatchEvent(new window.Event('input', {bubbles:true})); });
    };
    const key = async (value: string, isComposing = false) => {
      const event = new window.Event('keydown', {bubbles:true, cancelable:true});
      Object.defineProperties(event, {key:{value}, isComposing:{value:isComposing}});
      await act(async () => { input.dispatchEvent(event); });
    };
    const search = document.querySelector('.room-search input')!;
    const send = document.querySelector('button.room-send')!;
    await type('请 @Codex');
    assert.equal(send.hasAttribute('disabled'), true);
    assert.match(document.querySelector('[role=status]')!.textContent!, /多个成员/);
    const options = () => [...document.querySelectorAll<HTMLButtonElement>('[role=option]')];
    assert.deepEqual(options().map(option => option.textContent), ['Codex · local', 'Codex · other']);
    await key('ArrowDown');
    assert.match(options().find(option => option.getAttribute('aria-selected') === 'true')!.textContent!, /other/);
    await key('Enter', true);
    assert.equal(input.value, '请 @Codex');
    await key('ArrowUp');
    await key('Enter');
    assert.equal(input.value, '请 @[local] ');
    assert.equal(send.hasAttribute('disabled'), false);
    assert.equal(search.hasAttribute('disabled'), false);
    const groups = Array.from(document.querySelectorAll('.room-roster details'));
    assert.deepEqual(groups.map(group => Array.from(group.querySelectorAll('button')).map(button => button.title)),
      [['Codex', 'Codex'], ['Dot 1', 'Dot 2']]);
    const codex = groups[0].querySelector<HTMLButtonElement>('button[title="Codex"]')!;
    const dot = groups[1].querySelector<HTMLButtonElement>('button[title="Dot 1"]')!;
    await act(async () => { codex.click(); dot.click(); });
    assert.equal(search.hasAttribute('disabled'), true);
    assert.match(document.querySelector('.room-composer')!.textContent!, /模型 API/);
    assert.match(document.querySelector('.room-composer-recipients')!.textContent!, /发给.*Codex.*Dot 1/);
    assert.match(document.getElementById(search.getAttribute('aria-describedby')!)!.textContent!, /Dot 1 不支持联网/);
    await act(async () => document.querySelector<HTMLButtonElement>('.room-search-hint button')!.click());
    assert.ok(document.querySelector('.room-people.open button[data-search-agent]'));
    await act(async () => { document.querySelector('form')!.dispatchEvent(new window.Event('submit', {bubbles:true, cancelable:true})); });
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0].targetDeviceIds, ['local', 'api:one']);
    assert.equal(writes[0].text, '请 @[local] ');
    assert.equal(writes[0].webSearch, undefined);
    assert.equal(input.value, '');
    await type('Hi @');
    assert.equal(options().length, 4);
    await key('Escape');
    assert.equal(options().length, 0);
    await act(async () => { document.querySelector<HTMLButtonElement>('.room-mention')!.click(); });
    await act(async () => { options().find(option => option.textContent === 'Dot 2')!.click(); });
    assert.equal(input.value, 'Hi @[Dot 2] ');
    for (const source of ['mail me@example', 'an inline `@co` example', '    @co']) {
      await type(source);
      assert.equal(options().length, 0);
    }
    await type('');
    const shortcut = document.querySelector<HTMLButtonElement>('.room-shortcuts > button')!;
    assert.equal(shortcut.getAttribute('aria-expanded'), 'false');
    assert.equal(document.querySelector('.room-shortcuts-panel'), null);
    await act(async () => shortcut.click());
    const prompt = document.querySelector<HTMLButtonElement>('.room-shortcuts-panel .prompt-chips button')!;
    assert.equal(shortcut.getAttribute('aria-expanded'), 'true');
    await act(async () => prompt.click());
    assert.match(input.value, /请各位从不同视角分析/);
    assert.equal(shortcut.getAttribute('aria-expanded'), 'false');
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});

test('the room advertises direct replies for muse and dot without @ and submits explicit targets when @-mentioned', async () => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (callback: FrameRequestCallback) => callback(0) };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const root = createRoot(document.getElementById('root')!);
  const routes = [
    { id: 'api:botark-muse:1', name: 'Muse · muse · test-transit', aliases: ['muse'], runtime: 'botark-muse', webSearch: false },
    { id: 'api:botark-dot:1', name: 'Dot · one · test-transit', aliases: ['dot'], runtime: 'botark-dot', webSearch: false },
    { id: 'api:botark-dot:2', name: 'Dot · test-transit', aliases: ['dot'], runtime: 'botark-dot', webSearch: false },
    { id: 'api:botark-cue:1', name: 'Cue · cue · test-transit', aliases: ['cue'], runtime: 'botark-cue', webSearch: false },
    { id: 'codex', name: 'Codex', aliases: [], runtime: 'codex', webSearch: true },
  ].map(route => ({ ...route, availability: '在线', online: true }));
  const project: CollabProject = { id: 'proj', name: 'Proj', createdAt: 1, context: '', members: [], roomMessages: [], tasks: [] };
  const writes: Record<string, unknown>[] = [];
  try {
    const renderRoom = (next: CollabProject, online = true) => act(async () => {
      root.render(createElement(CollaborationRoom, {
        project: next, viewerId: 'self', online, agents: routes, busy: false, assign() {}, configure() {},
        commit: async (_action, payload) => { writes.push(payload); return project; },
      }));
    });
    const own = { id: 'my-message', authorId: 'self', authorName: 'You', text: 'Ready?', createdAt: 1, targetDeviceIds: ['codex'] };
    const other = { ...own, id: 'other-message', authorId: 'other', authorName: 'Other', receivedAt: 4 };
    const task = { id:'claim', title:'Work', instructions:'', fileIds:[], deviceId:'codex', targetDeviceId:'codex', roomMessageId:own.id, result:'', createdAt:1, updatedAt:2 };
    await renderRoom({ ...project, roomMessages: [own, other], tasks: [{ ...task, status: 'queued' }] });
    const activity = () => document.querySelector('.room-composer [data-beam-activity]')?.getAttribute('data-beam-activity');
    assert.equal(document.querySelectorAll('.room-post [data-receipt=sent] path').length, 1);
    const outgoing = document.querySelector('.room-post-outgoing')!;
    assert.equal(outgoing.querySelector('.room-byline strong')?.textContent, 'You');
    assert.ok(outgoing.querySelector('.room-outgoing-content [data-receipt=sent]'));
    assert.equal(document.querySelectorAll('.room-post-outgoing').length, 1);
    assert.ok(outgoing.parentElement?.querySelector('.room-response'), 'agent replies stay in the original thread');
    assert.equal(document.querySelector('.room-post [data-receipt=received]'), null, 'other member messages do not show my delivery state');
    assert.equal(activity(), 'idle');
    const active: CollabProject = { ...project, roomMessages: [{ ...own, receivedAt: 3 }, other], tasks: [{ ...task, status: 'running' }] };
    await renderRoom(active);
    assert.equal(document.querySelectorAll('.room-post [data-receipt=received] path').length, 2);
    assert.equal(activity(), 'running');
    await renderRoom(active, false);
    assert.equal(activity(), 'idle');
    await renderRoom(project);
    const auto = document.querySelector('.room-targets-auto');
    assert.ok(auto);
    assert.match(auto.textContent!, /Muse · muse · test-transit/);
    assert.match(auto.textContent!, /Dot · one · test-transit/);
    assert.match(auto.textContent!, /Dot · test-transit/);
    assert.doesNotMatch(auto.textContent!, /Cue · cue · test-transit/);
    assert.equal(document.querySelector('.room-api-notice'), null, 'BotArk auto-responders should not be labelled as model APIs');
    const directCount = [...document.querySelectorAll('.room-roster button')].filter(btn => btn.textContent?.includes('无需 @')).length;
    assert.equal(directCount, 3);
    const input = document.querySelector('textarea')!;
    const send = document.querySelector<HTMLButtonElement>('button.room-send')!;
    const search = document.querySelector<HTMLInputElement>('.room-search input')!;
    const type = async (value: string) => { await act(async () => {
      Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!.set!.call(input, value);
      input.selectionStart = input.selectionEnd = value.length;
      input.dispatchEvent(new window.Event('input', { bubbles: true }));
    }); };
    await type('Direct question without mention');
    assert.equal(send.hasAttribute('disabled'), false);
    assert.equal(search.hasAttribute('disabled'), true);
    await act(async () => { document.querySelector('form')!.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); });
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0].targetDeviceIds, []);

    await type('@Codex please check');
    assert.equal(document.querySelector('.room-targets-auto'), null);
    assert.equal(search.hasAttribute('disabled'), false);
    await act(async () => { document.querySelector('form')!.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true })); });
    assert.equal(writes.length, 2);
    assert.deepEqual(writes[1].targetDeviceIds, ['codex']);
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});

test('room tool approvals stay under the original post and only owners can act on them', async () => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const root = createRoot(document.getElementById('root')!);
  const task: CollabProject['tasks'][number] = {
    id: 'reply', title: 'Reply', instructions: '', roomMessageId: 'message', roomAgentName: 'agy',
    deviceId: 'agy', targetDeviceId: 'agy', status: 'running', result: '', fileIds: [], createdAt: 1, updatedAt: 2,
    approval: { id: 'approval', decision: null, summary: 'read file /project/private-notes.md' },
  };
  const project: CollabProject = {
    id: 'proj', name: 'Proj', createdAt: 1, context: '', members: [], tasks: [task],
    roomMessages: [{ id: 'message', text: 'Inspect the workspace.', targetDeviceIds: ['agy'], authorId: 'owner', authorName: 'Owner', createdAt: 1 }],
  };
  const writes: [string, Record<string, unknown>][] = [];
  const render = (canApproveRoomTools: boolean, reply = task) => act(async () => {
    root.render(createElement(CollaborationRoom, {
      project: { ...project, tasks: [reply] }, viewerId: canApproveRoomTools ? 'owner' : 'member',
      agents: [], busy: false, canApproveRoomTools,
      async commit(action, payload) { writes.push([action, payload]); return project; },
    }));
  });
  try {
    await render(false);
    const response = () => document.querySelector('.room-thread .room-response')!;
    assert.match(response().textContent!, /等待管理员批准工具/);
    assert.doesNotMatch(response().textContent!, /private-notes|允许一次|拒绝/);
    await render(true);
    assert.match(response().textContent!, /等待你批准/);
    assert.equal(response().querySelector('.room-tool-approval pre')?.textContent, task.approval?.summary);
    const buttons = Array.from(response().querySelectorAll<HTMLButtonElement>('.collab-approval-actions button'));
    assert.deepEqual(buttons.map(button => button.textContent), ['允许一次', '拒绝']);
    await act(async () => buttons[0].click());
    assert.deepEqual(writes, [['collab.decideApproval', { projectId: 'proj', taskId: 'reply', approvalId: 'approval', decision: 'allow' }]]);
    for (const [result, expected] of [
      ['collab_room_tool_denied', /工具请求被拒绝/],
      ['collab_room_no_final_reply', /未返回回复正文/],
      ['Task finished without a final message.', /未返回回复正文/],
    ] as const) {
      await render(true, { ...task, approval: undefined, result, status: result.startsWith('Task ') ? 'completed' : 'failed' });
      assert.match(response().textContent!, expected);
      assert.doesNotMatch(response().textContent!, /等待你批准|允许一次|without a final message/);
      assert.match(document.querySelector('.room-thread-receipt')!.textContent!, /已回复 0\/1/);
    }
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
