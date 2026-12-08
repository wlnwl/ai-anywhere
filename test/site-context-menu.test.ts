import assert from 'node:assert/strict';
import { register } from 'node:module';
import test, { type TestContext } from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement, Fragment, type ReactNode } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

const project: CollabProject = { id: 'research', name: '资料聊天室', context: '团队共同查资料、核对来源并整理结论。引用资料时请附可打开的来源链接。',
  members: [], tasks: [], createdAt: 1 };
const source = 'https://app.example/workspace?project=source&section=room';
const key = JSON.stringify(['aianywhere.room.draft', 'alice', project.id, '']);

register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
  return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
}`), import.meta.url);

async function mountPage(t: TestContext) {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const storage = () => {
    const entries = new Map<string, string>();
    return { getItem: (k: string) => entries.get(k) ?? null, setItem: (k: string, v: string) => entries.set(k, v), removeItem: (k: string) => entries.delete(k) };
  };
  const local = storage(), session = storage();
  const clipboard: string[] = [], requests: string[] = [];
  let selected = '', viewerId = 'alice';
  const globals = {
    window, document, Element: window.Element, Node: window.Node, HTMLElement: window.HTMLElement,
    HTMLTextAreaElement: window.HTMLTextAreaElement, HTMLInputElement: window.HTMLInputElement, CustomEvent: window.CustomEvent,
    location: { href: source + '&pair=fake-handshake#private' }, localStorage: local, sessionStorage: session,
    navigator: { userAgent: 'test', clipboard: { writeText: async (text: string) => { clipboard.push(text); } } },
    getSelection: () => ({ toString: () => selected }), IS_REACT_ACT_ENVIRONMENT: true,
  };
  const prior = Object.keys(globals).map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)] as const);
  for (const [k, value] of Object.entries(globals)) Object.defineProperty(globalThis, k, { value, configurable: true });
  const { createRoot } = await import('react-dom/client');
  const { SiteContextMenu } = await import('../web/src/site-context-menu.js');
  const root = createRoot(document.getElementById('root')!);
  t.after(async () => {
    try { await act(async () => root.unmount()); }
    finally { for (const [k, descriptor] of prior) descriptor ? Object.defineProperty(globalThis, k, descriptor) : Reflect.deleteProperty(globalThis, k); }
  });
  async function render(child?: ReactNode, available = true) {
    const children = createElement(Fragment, null, createElement('main', { id:'blank' },
      createElement('p', { id:'passage' }, '引用第一行\n第二行'), createElement('a', { href: 'https://app.example/reference' }, '参考来源'),
      createElement('input', { type:'password' }), createElement('textarea', { id:'editor', defaultValue:'editable words' }),
      createElement('div', { id:'editable' }, 'editable text')), child);
    await act(async () => root.render(createElement(SiteContextMenu, { children, access: { accountId: 'alice', available,
      async request<T>(action: string) {
        requests.push(action);
        assert.equal(action, 'collab.list');
        return { viewerId, projects: [project] } as T;
      }
    } })));
  }
  const menu = () => document.querySelector('[role="menu"]');
  const items = () => [...(menu()?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]') ?? [])];
  async function rightClick(selector: string, shiftKey = false) {
    const target = document.querySelector(selector);
    assert.ok(target, selector);
    const event = Object.assign(new window.Event('contextmenu', { bubbles: true, cancelable: true }), { button:2, clientX:50, clientY:60, shiftKey });
    await act(async () => { target.dispatchEvent(event); });
    return event.defaultPrevented;
  }
  async function choose(label: string) {
    const button = items().find(el => el.textContent === label);
    assert.ok(button && !button.disabled, label);
    await act(async () => { button.click(); });
    assert.equal(menu(), null);
  }
  return { render, rightClick, choose, items, menu, document, session, local, clipboard, requests,
    select(text: string) { selected = text; }, switchViewer(id: string) { viewerId = id; } };
}

test('blank areas, links and selected text have distinct page actions; Shift and native editing remain available', async t => {
  const ui = await mountPage(t);
  await ui.render();
  assert.equal(await ui.rightClick('#blank'), true);
  assert.deepEqual(ui.items().map(el => el.textContent), ['打开资料聊天室', '复制页面链接', '刷新页面']);
  await ui.choose('复制页面链接');
  assert.deepEqual(ui.clipboard, [source]);
  const anchor = ui.document.querySelector<HTMLAnchorElement>('#blank a')!;
  // Linkedom exposes href but does not implement HTMLAnchorElement.protocol.
  Object.defineProperty(anchor, 'protocol', { get: () => new URL(anchor.href).protocol });
  assert.equal(await ui.rightClick('#blank a'), true);
  await ui.choose('复制链接地址');
  assert.equal(ui.clipboard.at(-1), 'https://app.example/reference');

  ui.select('引用第一行');
  assert.equal(await ui.rightClick('#passage', true), false);
  assert.equal(ui.menu(), null);
  assert.equal(await ui.rightClick('[type=password]'), false);
  assert.equal(await ui.rightClick('#passage'), true);
  await ui.choose('复制选文');
  assert.equal(ui.clipboard.at(-1), '引用第一行');
  ui.select('');
  ui.document.getElementById('editable')!.setAttribute('contenteditable', 'true');
  assert.equal(await ui.rightClick('#editable'), false);
  const editor = ui.document.querySelector<HTMLTextAreaElement>('#editor')!;
  editor.value = 'editable words';
  editor.selectionStart = editor.selectionEnd = 0;
  assert.equal(await ui.rightClick('#editor'), false);
  assert.equal(ui.menu(), null);
  editor.selectionEnd = 8;
  assert.equal(await ui.rightClick('#editor'), true);
  await ui.choose('复制选文');
  assert.equal(ui.clipboard.at(-1), 'editable');
  assert.deepEqual(ui.requests, []);
});

test('quoting page text updates the signed-in research room draft once with its source and never sends', async t => {
  const ui = await mountPage(t);
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const room = createElement(CollaborationRoom, { project, viewerId: 'alice', agents: [], busy: false,
    async commit() { assert.fail('Quoting must never send to the room'); } });
  const original = 'Existing unsent draft  ';
  const excerpt = '引用第一行\n第二行';
  const expected = original + '\n\n> 引用第一行\n> 第二行\n' + source;
  ui.session.setItem(key, original);
  await ui.render(room);
  const draft = () => ui.document.querySelector<HTMLTextAreaElement>('textarea:not(#editor)')!;
  assert.equal(draft().defaultValue, original);
  ui.select(excerpt);
  await ui.rightClick('#passage');
  await ui.choose('引用到资料聊天室');
  assert.deepEqual(ui.requests, ['collab.list']);
  assert.equal(draft().defaultValue, expected);
  assert.equal(ui.document.querySelectorAll('[role=log] article').length, 0);
  assert.match(ui.document.querySelector('[role=status] a')!.getAttribute('href')!, /project=research/);
  await ui.render();
  await ui.render(room);
  assert.equal(draft().defaultValue, expected);
  assert.equal(JSON.parse(ui.local.getItem(key)!).applied.length, 1);
  ui.switchViewer('bob');
  await ui.rightClick('#passage');
  await ui.choose('引用到资料聊天室');
  assert.equal(draft().defaultValue, expected);
  assert.equal(ui.local.getItem(JSON.stringify(['aianywhere.room.draft', 'bob', project.id, ''])), null);
  assert.equal(ui.document.querySelectorAll('[role=log] article').length, 0);
  await ui.render(room, false);
  await ui.rightClick('#passage');
  assert.equal(ui.items().find(el => el.textContent === '引用到资料聊天室')?.disabled, true);
});
