import assert from 'node:assert/strict';
import test from 'node:test';
import { act, createElement, Fragment, useState } from 'react';
import { parseHTML } from 'linkedom';
import { ConversationTimeline, type TimelineBubbleArrival } from '../web/src/conversation-timeline.js';
import { useSendPlane } from '../web/src/send-plane.js';
import type { TimelineItem } from '../web/src/history-utils.js';

test('Codex receipt follows the message through confirmation and a new thread ID, without replaying arrival', async t => {
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  for (const [key, value] of Object.entries({
    window, document, HTMLElement: window.HTMLElement, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: () => 1, cancelAnimationFrame: () => {},
  })) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => previous ? Object.defineProperty(globalThis, key, previous) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  await import('../web/src/message-bubble.js');
  const root = createRoot(document.querySelector('main')!);
  const items: TimelineItem[] = [
    { id: 'older', kind: 'user', text: 'Earlier' },
    { id: 'sent', kind: 'user', text: 'This message' },
  ];
  const springs: HTMLElement[] = [];
  const mounts: HTMLElement[] = [];
  function Chat({ threadId, stage }: { threadId: string | null; stage?: 'sent' | 'received' }) {
    const plane = useSendPlane('same selection');
    const [arrival, setArrival] = useState<TimelineBubbleArrival | null>(null);
    return createElement(Fragment, null,
      createElement(ConversationTimeline, {
        key: String(threadId), threadId, environmentId: 'pc', timeline: [items[0], {...items[1], deliveryState: stage}], bubbleArrival: arrival,
        messageListRef: { current: null }, messageContentRef: { current: null },
        creatingNewSession: false, initialHistoryLoaded: true, nextCursor: null, historyLoading: false,
        olderHistoryError: false, olderHistoryAutoLoadEnabled: false, knownAttachments: {}, attachmentUrls: {},
        executionActive: false, progressAnimationReady: true, liveProgressItemId: null,
        onScroll() {}, onLoadOlder() {}, onDownloadFile() {}, onReadTextFile: async () => { throw Error(); },
        onReadTurnDiff: async () => { throw Error(); }, onReadVisualization: async () => '', onReadPreviewImage: async () => '',
      }),
      createElement('button', { ref: plane.ref, onClick: () => {
        const receipt = plane.launch();
        setArrival({ itemId: 'sent', onMount: node => {
          if (!node) return;
          mounts.push(node);
          Object.defineProperty(node, 'animate', { configurable: true, value: () => {
            springs.push(node);
            return { cancel() {} };
          } });
          receipt.arrive(node);
        } });
        receipt.confirm();
      } }, plane.icon), plane.overlay);
  }
  const bubble = () => document.querySelector<HTMLElement>('[data-timeline-id="sent"] .message.user')!;
  try {
    await act(async () => root.render(createElement(Chat, { threadId: null })));
    const icon = document.querySelector('.send-plane-icon')!;
    const button = icon.closest('button')!;
    Object.defineProperties(button, { clientWidth: { value: 36 }, clientHeight: { value: 36 } });
    Object.defineProperty(icon, 'getBoundingClientRect', { value: () => ({ left: 200, top: 200, width: 17, height: 17 }) });
    await act(async () => { button.dispatchEvent(new window.Event('click', { bubbles: true })); });
    assert.equal(document.querySelector('[data-receipt]'), null, 'animation alone cannot acknowledge either stage');
    assert.equal(button.querySelectorAll('svg').length, 1, 'the button only contains its plane');
    await act(async () => root.render(createElement(Chat, { threadId: null, stage: 'sent' })));
    const first = bubble();
    assert.equal(first.querySelectorAll('[data-receipt=sent] path').length, 1);
    await act(async () => root.render(createElement(Chat, { threadId: null, stage: 'received' })));
    assert.equal(first.querySelectorAll('[data-receipt=received] path').length, 2);
    await act(async () => root.render(createElement(Chat, { threadId: 'server-id', stage: 'received' })));
    const replacement = bubble();
    assert.notEqual(first, replacement);
    assert.deepEqual(mounts, [first, replacement]);
    assert.deepEqual(springs, [first]);
    assert.equal(replacement.querySelectorAll('[data-receipt=received] path').length, 2);
    assert.equal(document.contains(first), false);
    assert.equal(document.querySelectorAll('[data-receipt]').length, 1);
  } finally {
    await act(async () => root.unmount());
  }
});
