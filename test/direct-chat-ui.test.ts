import assert from 'node:assert/strict';
import test from 'node:test';
import { act, createElement, Fragment } from 'react';
import { parseHTML } from 'linkedom';
import type { DirectChannel, DirectTurn } from '../src/shared/direct-chat.js';

test('private assistant picker, delivery recovery and history are scoped by channel and account', async () => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null });
  const saved = new Map<string,string>();
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true,
    localStorage: { getItem: (key: string) => saved.get(key) ?? null, setItem: (key: string, val: string) => saved.set(key,val) } };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { default: Chat } = await import('../web/src/direct-chat.js');
  const { useDirectChannels } = await import('../web/src/direct-channels.js');
  const { EnvironmentSwitcher } = await import('../web/src/environment-switcher.js');
  const root = createRoot(document.getElementById('root')!);
  const channels: DirectChannel[] = [
    { id:'d1', name:'Dot 1', provider:'botark-dot', nodeName:'PC' },
    { id:'d2', name:'Dot 1', provider:'botark-dot', nodeName:'VPS' },
    { id:'m', name:'Muse', provider:'botark-muse', nodeName:'PC' },
    { id:'c', name:'Cue', provider:'botark-cue', nodeName:'PC' },
    { id:'tokyo-dog', name:'Dot · 东京 dog', provider:'dot' },
    { id:'tokyo-dot', name:'Dot · 东京 dot', provider:'dot' },
    { id:'tokyo-cue', name:'Cue · 东京', provider:'openai-compatible' },
  ];
  const readChannels: unknown[] = [];
  const sendCalls: Record<string, unknown>[] = [];
  let account = 'Alice', revision = 0, instance = 0, late: (() => void) | undefined;
  const first: DirectTurn = { clientMessageId:'a', text:'Alice question', reply:'account-specific reply', status:'completed', createdAt:1, updatedAt:2 };
  const older = { ...first, clientMessageId:'older', text:'Earlier question', createdAt:0 };
  let latest = [first];
  const request = async <T,>(action: string, data: Record<string, unknown>) => {
    if (action === 'direct.channels') return { accountId:account, channels } as T;
    if (action === 'direct.history') {
      readChannels.push(data.channelId);
      if (data.channelId === 'm') await new Promise<void>(resolve => { late = resolve; });
      return { turns:account !== 'Alice' || data.channelId !== 'd1' ? [] : data.before ? [older] : latest,
        hasMore:account === 'Alice' && data.channelId === 'd1' && !data.before } as T;
    }
    assert.equal(action, 'direct.send');
    sendCalls.push(data);
    if (sendCalls.length === 1) throw Error('request_timeout');
    const turn: DirectTurn = { clientMessageId:String(data.clientMessageId), text:String(data.text), createdAt:5, updatedAt:5, status:'pending' };
    latest = [...latest, turn];
    return { turn } as T;
  };
  function Harness() {
    const directory = useDirectChannels(account, true, 1, request);
    return createElement(Fragment, null,
      createElement(EnvironmentSwitcher, {value:'codex', environmentIds:['agy','codex'], onlineEnvironmentIds:['agy','codex'],
        directChannels:directory.channels, directChannelId:directory.id, onDirectChange:directory.select, onChange:() => directory.select('')}),
      directory.id && createElement(Chat, {key:account + directory.id, channel:directory.channels?.find(c => c.id === directory.id),
        channelsLoaded:!!directory.channels, directoryError:directory.error, onReloadDirectory:directory.retry,
        online:true, request, revision, openSidebar() {} }));
  }
  const render = () => act(async () => root.render(createElement(Harness, { key:instance })));
  const pick = (label: string) => act(async () => { document.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)!.click(); });
  const submit = () => act(async () => { document.querySelector('form.composer')!.dispatchEvent(new window.Event('submit', {bubbles:true, cancelable:true})); });
  try {
    await render();
    assert.equal(document.querySelectorAll('.assistant-directory-group').length, 2);
    await pick('Dot 1 · PC');
    assert.match(document.querySelector('[role=log]')!.textContent!, /account-specific reply/);
    assert.equal(document.querySelector('.assistant-directory button[aria-pressed=true]')!.getAttribute('aria-label'), 'Dot 1 · PC');
    await act(async () => { document.querySelector<HTMLButtonElement>('.load-older')!.click(); });
    assert.match(document.querySelector('[role=log]')!.textContent!, /Earlier question.*Alice question/);
    const draft = document.querySelector('textarea')!;
    Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')!.set!.call(draft, '    return result;\n');
    await act(async () => { draft.dispatchEvent(new window.Event('input', {bubbles:true})); });
    await submit(); assert.match(document.querySelector('[role=alert]')!.textContent!, /request_timeout/);
    await submit(); assert.equal(sendCalls.length, 2); assert.deepEqual(sendCalls[0], sendCalls[1]);
    assert.equal(sendCalls[1].channelId, 'd1');
    assert.equal(sendCalls[1].text, '    return result;\n');
    assert.match(document.querySelector('[role=log]')!.textContent!, /等待助手回复/);
    const ownBubble = () => document.querySelector(`[data-timeline-id="${sendCalls[1].clientMessageId}"] .message.user`)!;
    assert.equal(ownBubble().querySelectorAll('[data-receipt=sent] path').length, 1);
    assert.equal(document.querySelector('[data-timeline-id="a"] [data-receipt=received]')?.querySelectorAll('path').length, 2, 'older completed turn proves receipt');
    latest = latest.map(turn => turn.status === 'pending' ? { ...turn, receivedAt: 5 } : turn);
    revision++; await render();
    assert.equal(ownBubble().querySelectorAll('[data-receipt=received] path').length, 2);
    assert.equal(document.querySelector('.direct-reply [data-receipt]'), null);
    latest = latest.map(turn => turn.status === 'pending' ? {...turn, updatedAt:6, status:'failed', error:'botark_native_busy'} : turn);
    revision++; await render();
    assert.match(document.querySelector('[role=log]')!.textContent!, /本次回复失败.*botark_native_busy/);
    assert.equal(ownBubble().querySelectorAll('[data-receipt=received] path').length, 2, 'a later reply failure does not undo confirmed receipt');
    assert.match(document.querySelector('[role=log]')!.textContent!, /Earlier question/);
    await pick('Muse · PC'); await pick('Dot 1 · VPS');
    await act(async () => { late!(); });
    assert.equal(document.querySelector('[role=log]')!.textContent, '');
    await pick('Dot · 东京 dog · Dot 事件桥');
    assert.equal(readChannels.at(-1), 'tokyo-dog');
    assert.match(document.querySelector('.direct-empty')!.textContent!, /Dot 的专用事件频道/);
    await pick('Dot · 东京 dot · Dot 事件桥');
    assert.equal(readChannels.at(-1), 'tokyo-dot');
    await pick('Cue · 东京 · 模型 API');
    assert.equal(readChannels.at(-1), 'tokyo-cue');
    assert.match(document.querySelector('.direct-empty')!.textContent!, /API 通道/);
    await pick('Dot 1 · PC'); instance++; await render();
    assert.match(document.querySelector('[role=log]')!.textContent!, /Alice question/);
    account = 'Bob'; await render();
    assert.equal(document.querySelector('[role=log]'), null);
    await pick('Dot 1 · PC'); assert.equal(document.querySelector('[role=log]')!.textContent, '');
    await act(async () => { [...document.querySelectorAll<HTMLButtonElement>('.environment-shortcut')].find(b => b.textContent?.endsWith('codex'))!.click(); });
    assert.equal(document.querySelector('form.composer'), null);
    assert.ok([...saved.values()].every(value => !value.includes('question')), 'only the channel selection is persisted locally');
  } finally {
    await act(async () => root.unmount());
    for (const [key, descriptor] of previous) { if (descriptor) Object.defineProperty(globalThis, key, descriptor); else Reflect.deleteProperty(globalThis, key); }
  }
});

test('assistant message menu quotes the selected passage in the current channel and copies only its turn', async t => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  Object.defineProperty(document, 'oninput', { value: null });
  let selected = '';
  const copied: string[] = [];
  for (const [key, value] of Object.entries({
    window, document, Element: window.Element, Node: window.Node, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (cb: FrameRequestCallback) => cb(0),
    getSelection: () => {
      const node = document.querySelector('.message.assistant p')?.firstChild;
      return { isCollapsed: !selected, anchorNode: node, focusNode: node, toString: () => selected };
    },
    navigator: { userAgent:'test', clipboard:{ writeText:async (text:string) => { copied.push(text); } } }
  })) {
    const prev = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable:true });
    t.after(() => prev ? Object.defineProperty(globalThis,key,prev) : Reflect.deleteProperty(globalThis,key));
  }
  window.HTMLTextAreaElement.prototype.setSelectionRange = () => {};
  const { createRoot } = await import('react-dom/client');
  const { default: Chat } = await import('../web/src/direct-chat.js');
  const root = createRoot(document.getElementById('root')!);
  const question = 'What did you find?';
  const answer = 'First source and [second source](https://example.org/).';
  const turn: DirectTurn = { clientMessageId:'a', text:question, reply:answer, status:'completed', createdAt:1, updatedAt:2 };
  const request = async <T,>(action:string, data:Record<string,unknown>) => {
    assert.equal(action,'direct.history', 'opening and using the menu must not send a message');
    return { turns:data.channelId === 'tokyo-dot' || data.channelId === 'muse' ? [turn] : [], hasMore:false } as T;
  };
  const render = async (id:string, account='alice') => act(async () => root.render(createElement(Chat, {
    key:JSON.stringify([account,id]), channel:id === 'muse' ? {id,name:'Muse',provider:'botark-muse'} : {id,name:'Dot',provider:'dot'},
    channelsLoaded:true, directoryError:'',
    online:true, revision:0, onReloadDirectory() {}, openSidebar() {}, request,
  })));
  const edit = async (text:string) => {
    const field = document.querySelector('textarea')!;
    Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value')!.set!.call(field,text);
    await act(async () => { field.dispatchEvent(new window.Event('input',{bubbles:true})); });
  };
  const rightClick = async (selector:string) => {
    const e = Object.assign(new window.Event('contextmenu',{bubbles:true,cancelable:true}),{button:2,clientX:50,clientY:10});
    await act(async () => { document.querySelector(selector)!.dispatchEvent(e); });
    return e.defaultPrevented;
  };
  const choose = async (text:string) => {
    const button = [...document.querySelectorAll<HTMLButtonElement>('[role=menuitem]')].find(b => b.textContent === text);
    assert.ok(button,text);
    await act(async () => { button.click(); });
    assert.equal(document.querySelector('[role=menu]'),null);
  };
  try {
    await render('tokyo-dot');
    assert.equal(await rightClick('.message.assistant a'), false);
    assert.equal(await rightClick('textarea'), false);
    const seed = 'Unsent draft  ';
    await edit(seed);
    selected = 'First source';
    assert.equal(await rightClick('.message.assistant p'), true);
    await choose('复制选文');
    assert.deepEqual(copied,[selected]);
    await rightClick('.message.assistant p');
    await choose('引用到草稿');
    assert.equal(document.querySelector('textarea')!.defaultValue, seed + '\n\n> Dot\n> First source');
    await rightClick('.message.assistant p');
    await choose('复制上下文');
    assert.equal(copied.at(-1),'你\n' + question + '\n\nDot\n' + answer);
    selected = '';
    await rightClick('.message.user');
    await choose('复制消息');
    assert.equal(copied.at(-1),question);
    await edit('x'.repeat(7999));
    await rightClick('.message.user');
    await choose('引用到草稿');
    assert.equal(document.querySelector('textarea')!.defaultValue.length,7999);
    assert.match(document.querySelector('footer [role=status]')!.textContent!, /字数上限/);
    await rightClick('.message.user');
    await render('muse');
    assert.equal(document.querySelector('[role=menu]'),null);
    assert.equal(document.querySelector('textarea')!.defaultValue,'');
    await edit('x'.repeat(7999));
    await rightClick('.message.assistant p');
    await choose('引用到草稿');
    assert.equal(document.querySelector('textarea')!.defaultValue,'x'.repeat(7999) + '\n\n> Muse\n> ' + answer);
    await render('tokyo-dot');
    await rightClick('.message.user');
    await render('tokyo-dot','bob');
    assert.equal(document.querySelector('[role=menu]'),null);
    assert.equal(document.querySelector('textarea')!.defaultValue,'');
  } finally { await act(async () => root.unmount()); }
});
