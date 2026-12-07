import assert from 'node:assert/strict';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement, Fragment } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { ChatOutline, ChatOutlineButton, jumpToChatEntry, useChatOutline, type ChatOutlineEntry } from '../web/src/chat-outline.js';

function Outline({ entries, onJump }: { entries: ChatOutlineEntry[]; onJump(id: string): void | boolean }) {
  const outline = useChatOutline();
  return createElement(Fragment, null, createElement(ChatOutlineButton, { outline }), createElement(ChatOutline, { outline, entries, onJump }));
}

test('closed outlines render on the server without accessing the viewport', () => {
  const html = renderToStaticMarkup(createElement(Outline, { entries: [], onJump() {} }));
  assert.match(html, /aria-expanded="false"/);
  assert.doesNotMatch(html, /<aside/);
});

test('the outline tracks selection, closes on desktop shrink, and returns focus after narrow selection or Escape', async () => {
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  let narrow = false;
  let mediaListener: ((event: { matches: boolean }) => void) | undefined;
  Object.defineProperty(window, 'matchMedia', { value: () => ({
    get matches() { return narrow; },
    addEventListener: (_: string, listener: typeof mediaListener) => { mediaListener = listener; },
    removeEventListener: () => { mediaListener = undefined; },
  }) });
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { configurable: true, value });
  const { createRoot } = await import('react-dom/client');
  const root = createRoot(document.getElementById('root')!);
  const jumped: string[] = [];
  const render = (entries: ChatOutlineEntry[]) => act(async () => { root.render(createElement(Outline, { entries, onJump: id => { jumped.push(id); } })); });
  const click = (element: Element) => act(async () => { element.dispatchEvent(new window.Event('click', { bubbles: true })); });
  const entries = [{ id: 'one', text: '  第一个\n问题 ' }, { id: 'two', text: '' }];
  try {
    await render([]);
    const toggle = document.querySelector('.chat-outline-toggle')!;
    let focused = 0;
    Object.defineProperty(toggle, 'focus', { value: () => { focused++; } });
    await click(toggle);
    const panel = document.querySelector('.chat-outline')!;
    assert.equal(toggle.getAttribute('aria-controls'), panel.id);
    assert.match(panel.textContent!, /暂无已加载的消息/);
    await render(entries);
    const [first, second] = Array.from(document.querySelectorAll('.chat-outline-list button'));
    assert.match(first.textContent!, /第一个 问题/);
    assert.match(second.textContent!, /消息没有文字/);
    await click(second);
    assert.equal(second.getAttribute('aria-current'), 'location');
    assert.deepEqual(jumped, ['two']);
    await act(async () => { narrow = true; mediaListener?.({ matches: true }); });
    assert.equal(document.querySelector('.chat-outline'), null);
    assert.equal(toggle.getAttribute('aria-expanded'), 'false');
    const beforeNarrowFocus = focused;
    await click(toggle);
    await click(document.querySelector('.chat-outline-list button')!);
    assert.deepEqual(jumped, ['two', 'one']);
    assert.equal(document.querySelector('.chat-outline'), null);
    assert.equal(focused, beforeNarrowFocus + 1);
    await click(toggle);
    await act(async () => {
      document.querySelector('.chat-outline-close')!.dispatchEvent(Object.assign(new window.Event('keydown', { bubbles: true }), { key: 'Escape' }));
    });
    assert.equal(document.querySelector('.chat-outline'), null);
    assert.equal(focused, beforeNarrowFocus + 2);
  } finally {
    await act(async () => { root.unmount(); });
    for (const [key, descriptor] of previous) { if (descriptor) Object.defineProperty(globalThis, key, descriptor); else Reflect.deleteProperty(globalThis, key); }
  }
});

test('jumping uses the exact timeline ID and scrolls only the provided container', () => {
  const id = 'id with ["punctuation"]';
  const container = {
    scrollTop: 30,
    getBoundingClientRect: () => ({ top: 100 }),
    querySelectorAll: (selector: string) => {
      assert.equal(selector, '[data-timeline-id]');
      return [{ dataset: { timelineId: id }, getBoundingClientRect: () => ({ top: 250 }) }];
    },
  } as unknown as HTMLElement;
  assert.equal(jumpToChatEntry(container, id), true);
  assert.equal(container.scrollTop, 168);
  assert.equal(jumpToChatEntry(container, 'unknown'), false);
  assert.equal(container.scrollTop, 168);
  assert.equal(jumpToChatEntry(null, id), false);
});
