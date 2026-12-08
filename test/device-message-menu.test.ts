import assert from 'node:assert/strict';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement, Fragment } from 'react';
import { ConversationTimeline } from '../web/src/conversation-timeline.js';
import { appendMessageQuote } from '../web/src/room-message-menu.js';
import { useDeviceComposerDraft } from '../web/src/device-composer-draft.js';
import type { TimelineItem } from '../web/src/history-utils.js';

test('device chat right-click copies a selection or one turn and appends only to the open draft', async t => {
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  const copied: string[] = [];
  let selection: Partial<Selection> | null = null;
  for (const [key, value] of Object.entries({
    window, document, Element: window.Element, HTMLElement: window.HTMLElement, Node: window.Node, getSelection: () => selection,
    navigator: { userAgent: 'test', clipboard: { writeText: async (s: string) => { copied.push(s); } } },
    IS_REACT_ACT_ENVIRONMENT: true,
  })) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => previous ? Object.defineProperty(globalThis, key, previous) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  await import('../web/src/message-bubble.js');
  const root = createRoot(document.querySelector('main')!);
  const timeline: TimelineItem[] = [
    { id: 'previous', kind: 'assistant', text: 'Other turn', historyTurnId: 'first' },
    { id: 'user', kind: 'user', text: 'The question', historyTurnId: 'second' },
    { id: 'answer', kind: 'assistant', text: 'The actual answer', historyTurnId: 'second' },
    { id: 'next', kind: 'user', text: 'New question' },
    { id: 'live', kind: 'assistant', text: 'Live answer' },
  ];
  function Chat({ env, thread }: {env: string; thread: string | null}) {
    const [draft, setDraft, adoptNewThreadDraft] = useDeviceComposerDraft('viewer', env, thread);
    return createElement(Fragment, null,
      createElement(ConversationTimeline, {
        key: env + '/' + thread, agentLabel: 'agy', threadId: thread, environmentId: env, timeline,
        onQuoteMessage: target => setDraft(current => appendMessageQuote(current, target)),
        messageListRef: { current: null }, messageContentRef: { current: null },
        creatingNewSession: false, initialHistoryLoaded: true, nextCursor: null, historyLoading: false,
        olderHistoryError: false, olderHistoryAutoLoadEnabled: false, knownAttachments: {}, attachmentUrls: {},
        executionActive: false, progressAnimationReady: true, liveProgressItemId: null,
        onScroll() {}, onLoadOlder() {}, onDownloadFile() {}, onReadTextFile: async () => assert.fail(),
        onReadTurnDiff: async () => assert.fail(), onReadVisualization: async () => '', onReadPreviewImage: async () => '',
      }), createElement('textarea', { value: draft, readOnly: true }),
      createElement('button', { id: 'adopt', onClick: () => adoptNewThreadDraft('assigned') }, 'adopt'),
      createElement('button', { id: 'seed', onClick: () => setDraft('Original draft  ') }, 'seed'));
  }
  const render = (env = 'pc', thread: string | null = 'chat') => act(async () => root.render(createElement(Chat, { env, thread })));
  const open = async (element: Element) => {
    const event = Object.assign(new window.Event('contextmenu', { bubbles: true, cancelable: true }), { button: 2, clientX: 20, clientY: 25 });
    await act(async () => { element.dispatchEvent(event); });
    return event.defaultPrevented;
  };
  const click = async (label: string) => {
    const item = [...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')].find(el => el.textContent === label);
    assert.ok(item, label);
    await act(async () => { item.click(); });
  };
  const text = () => document.querySelector('textarea')!.value;
  const bubble = (id: string) => document.querySelector<HTMLElement>(`[data-timeline-id="${id}"]`)!;
  try {
    await render();
    await act(async () => { document.querySelector<HTMLButtonElement>('#seed')!.click(); });
    assert.ok(await open(bubble('answer')));
    await click('复制上下文');
    assert.deepEqual(copied, ['你: The question\n\nagy: The actual answer']);
    assert.ok(await open(bubble('live')));
    await click('复制上下文');
    assert.equal(copied[1], '你: New question\n\nagy: Live answer');
    assert.ok(await open(bubble('answer')));
    await click('复制消息');
    assert.equal(copied[2], 'The actual answer');
    const selected = bubble('answer').querySelector('.message')!;
    selection = { isCollapsed: false, anchorNode: selected, focusNode: selected, toString: () => 'actual' };
    assert.ok(await open(selected));
    await click('复制选文');
    assert.equal(copied[3], 'actual');
    assert.ok(await open(selected));
    await click('引用到草稿');
    const quoted = 'Original draft  \n\n> agy\n> actual';
    assert.equal(text(), quoted);
    assert.equal(document.querySelectorAll('.message-block.copyable').length, timeline.length);
    for (const tag of ['a', 'button', 'input']) {
      const control = document.createElement(tag);
      selected.append(control);
      assert.equal(await open(control), false);
      assert.equal(document.querySelector('[role="menu"]'), null);
      control.remove();
    }
    await open(selected);
    await render('pc', 'other');
    assert.equal(document.querySelector('[role="menu"]'), null);
    assert.equal(text(), '');
    await render('vps', 'chat');
    assert.equal(text(), '');
    await render();
    assert.equal(text(), quoted);
    await render('pc', null);
    await act(async () => { document.querySelector<HTMLButtonElement>('#seed')!.click(); });
    await act(async () => { document.querySelector<HTMLButtonElement>('#adopt')!.click(); });
    await render('pc', 'assigned');
    assert.equal(text(), 'Original draft  ');
    await render('pc', null);
    assert.equal(text(), '');
  } finally {
    await act(async () => root.unmount());
  }
});
