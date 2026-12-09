import assert from 'node:assert/strict';
import { register } from 'node:module';
import test, { type TestContext } from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import { COLLAB_ROOM_MAX_TEXT, type CollabProject } from '../src/shared/collaboration.js';
import { RESEARCH_ACK, RESEARCH_ERROR, RESEARCH_QUOTE, RESEARCH_READY, parseResearchQuote } from '../src/shared/research-quote.js';
import { findResearchProject } from '../web/src/research-room-draft.js';

const project: CollabProject = { id: 'via-desktop', name: '资料聊天室', context: '团队共同查资料、核对来源并整理结论。引用资料时请附可打开的来源链接。',
  createdAt: 1, members: [], tasks: [] };
const quote = { id: '5d5f3017-599e-455d-98b5-c234a3fc0468', text: 'First fact.\nSecond fact.', url: 'https://example.org/source?q=one#note' };
const panel = { origin: 'chrome-extension://' + 'a'.repeat(32), channel: 'a'.repeat(32), accountId: 'alice' };

test('research destination requires its dedicated marker and refuses ambiguous legacy projects', () => {
  assert.equal(findResearchProject([{...project, id:'wrong', context:''}, project]), project);
  assert.equal(findResearchProject([project, {...project,id:'other'}]), undefined);
  assert.equal(findResearchProject([{...project,id:'84e9256c-7ec3-560c-8025-a14fcca6f6e2'},project])?.id, '84e9256c-7ec3-560c-8025-a14fcca6f6e2');
  assert.equal(parseResearchQuote({...quote, url:'javascript:alert(1)'}), null);
  assert.equal(parseResearchQuote({...quote, url:'https://user:password@site.invalid/'}), null);
  assert.deepEqual(parseResearchQuote(quote), quote);
});

async function mountTestRoom(t: TestContext) {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format:'module', source:'', shortCircuit:true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const storage = () => {
    const data = new Map<string,string>();
    return { getItem: (k: string) => data.get(k) ?? null, setItem: (k: string,v: string) => data.set(k,v), removeItem: (k: string) => data.delete(k) };
  };
  const local = storage(), session = storage();
  const posted: { type:string; id?:string }[] = [];
  const parent = { postMessage(value: {type:string;id?:string}, origin: string) { assert.equal(origin,panel.origin); posted.push(value); } };
  const copied: string[] = [];
  for (const [key,value] of Object.entries({ window, document, localStorage:local, sessionStorage:session, parent, Element:window.Element, Node:window.Node,
    navigator:{ userAgent:'test', clipboard:{ writeText:async (text:string) => { copied.push(text); } } }, getSelection:() => null,
    requestAnimationFrame:(cb: FrameRequestCallback) => cb(0), IS_REACT_ACT_ENVIRONMENT:true })) {
    const previous = Object.getOwnPropertyDescriptor(globalThis,key);
    Object.defineProperty(globalThis,key,{ configurable:true, value });
    t.after(() => previous ? Object.defineProperty(globalThis,key,previous) : Reflect.deleteProperty(globalThis,key));
  }
  window.HTMLTextAreaElement.prototype.setSelectionRange = () => {};
  const { createRoot } = await import('react-dom/client');
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const root = createRoot(document.getElementById('root')!);
  return {window,document,local,session,posted,parent,root,CollaborationRoom,copied};
}

test('a native selection appends once to the authenticated room draft, survives remount and never submits', async t => {
  const {window,document,local,session,posted,parent,root,CollaborationRoom} = await mountTestRoom(t);
  const key = JSON.stringify(['aianywhere.room.draft','alice',project.id,'']);
  session.setItem(key,'Original unsent draft  ');
  const render = (account: string) => act(async () => {
    root.render(createElement(CollaborationRoom, {project, agents:[], busy:false, viewerId:account, researchPanel:{...panel,accountId:account},
      async commit() { assert.fail('Quoting must never write a message to the relay'); } }));
  });
  const deliver = (changes: Record<string,unknown> = {}, origin = panel.origin, source:unknown = parent) => act(async () => {
    const event = Object.assign(new window.Event('message'), {origin,source,data:{type:RESEARCH_QUOTE,channel:panel.channel,accountId:'alice',quote,...changes}});
    window.dispatchEvent(event);
  });
  const value = () => document.querySelector('textarea')!.defaultValue;
  try {
    await render('alice');
    assert.ok(posted.some(item => item.type === RESEARCH_READY));
    assert.equal(value(),'Original unsent draft  ');
    await deliver({},'https://untrusted.example');
    await deliver({},panel.origin,{});
    await deliver({channel:'stale'});
    await deliver({accountId:'bob'});
    assert.equal(value(),'Original unsent draft  ');
    await deliver();
    const expected = 'Original unsent draft  \n\n> First fact.\n> Second fact.\n' + quote.url;
    assert.equal(value(),expected);
    assert.equal(posted.at(-1)?.type,RESEARCH_ACK);
    assert.equal(document.querySelectorAll('[role="log"] article').length,0);
    await act(async () => root.render(null));
    await render('alice');
    await deliver();
    assert.equal(value(),expected);
    assert.equal(posted.at(-1)?.id,quote.id);
    await deliver({quote:{...quote,id:'5d5f3017-599e-455d-98b5-c234a3fc0469',text:'x'.repeat(COLLAB_ROOM_MAX_TEXT)}});
    assert.equal(posted.at(-1)?.type,RESEARCH_ERROR);
    assert.equal(value(),expected);
    await render('bob'); await deliver();
    assert.equal(value(),'');
    assert.ok(local.getItem(key)?.includes(quote.id));
  } finally { await act(async () => root.unmount()); }
});

test('research and ordinary room menus copy discussion, append to the active draft, dismiss, and preserve native links', async t => {
  const { window, document, session, root, CollaborationRoom, copied } = await mountTestRoom(t);
  const question = 'Check the [source](https://example.org/record).';
  const answer = 'The record agrees.';
  const discussion: CollabProject = { ...project,
    roomMessages:[{ id:'question', authorId:'alice', authorName:'Alice', text:question, targetDeviceIds:[], createdAt:1 }],
    tasks:[{ id:'answer', title:'Answer', instructions:'', result:answer, fileIds:[], status:'completed',
      roomMessageId:'question', roomAgentName:'Dot', targetDeviceId:'agent', deviceId:'agent', createdAt:2, updatedAt:3 }] };
  session.setItem(JSON.stringify(['aianywhere.room.draft','alice',project.id,'']), 'My unsent note');
  const assigned: unknown[] = [];
  const render = async (data: CollabProject) => act(async () => root.render(createElement(CollaborationRoom, {
    project:data, viewerId:'alice', agents:[], busy:false, assign(text, device) { assigned.push([text, device]); },
    async commit() { assert.fail('Menu actions must not submit a message'); }
  })));
  const rightClick = async (selector: string) => {
    const event = Object.assign(new window.Event('contextmenu', {bubbles:true,cancelable:true}),{button:2,clientX:50,clientY:60});
    const target = document.querySelector(selector);
    assert.ok(target, selector);
    await act(async () => { target.dispatchEvent(event); });
    return event.defaultPrevented;
  };
  const menu = () => document.querySelector('[role="menu"]');
  const choose = async (name:string) => {
    const item = Array.from(menu()!.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')).find(el => el.textContent === name);
    assert.ok(item, name);
    await act(async () => { item.click(); });
    assert.equal(menu(),null);
  };
  try {
    await render(discussion);
    assert.equal(document.querySelectorAll('.room-assign').length, 1);
    const more = document.querySelector<HTMLButtonElement>('.room-response .room-reply-more')!;
    await act(async () => more.click());
    assert.equal(more.getAttribute('aria-expanded'), 'true');
    await choose('分配为任务');
    assert.deepEqual(assigned, [[answer, 'agent']]);
    assert.equal(more.getAttribute('aria-expanded'), 'false');
    const before = document.querySelector('[role="log"]')!.textContent;
    assert.equal(await rightClick('.room-post:not(.room-response) .progress-markdown'),true);
    await choose('复制消息');
    assert.equal(copied.at(-1),question);
    assert.equal(await rightClick('.room-response .progress-markdown'),true);
    await choose('复制上下文');
    assert.equal(copied.at(-1),'Alice\n' + question + '\n\nDot\n' + answer);
    assert.equal(await rightClick('.room-post a'),false);
    assert.equal(menu(),null);
    await rightClick('.room-response .progress-markdown');
    await choose('引用到草稿');
    assert.equal(document.querySelector('textarea')!.defaultValue,'My unsent note\n\n> Dot\n> ' + answer);
    assert.equal(document.querySelector('[role="log"]')!.textContent,before);
    await rightClick('.room-post .progress-markdown');
    const escape = Object.assign(new window.Event('keydown',{bubbles:true,cancelable:true}),{key:'Escape'});
    await act(async () => { menu()!.dispatchEvent(escape); });
    assert.equal(escape.defaultPrevented,true);
    assert.equal(menu(),null);
    assert.equal(document.querySelector('textarea')!.defaultValue,'My unsent note\n\n> Dot\n> ' + answer);
    await render({...discussion,id:'ordinary',name:'Other',context:''});
    assert.equal(await rightClick('.room-post .progress-markdown'),true);
    await choose('引用到草稿');
    assert.equal(document.querySelector('textarea')!.defaultValue, '> Alice\n> ' + question);
  } finally { await act(async () => root.unmount()); }
});
