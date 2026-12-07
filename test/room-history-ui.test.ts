import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';

test('room history pages whole threads, keeps the reading position, and can open an older attachment in context', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true, requestAnimationFrame: (cb: FrameRequestCallback) => cb(0) };
  for (const [key, value] of Object.entries(globals)) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => previous ? Object.defineProperty(globalThis, key, previous) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { CollaborationRoom } = await import('../web/src/collaboration-room.js');
  const root = createRoot(document.getElementById('root')!);
  const message = (i: number) => ({ id: 'msg-' + i, text: 'Message ' + i, targetDeviceIds: [], authorId: 'me', authorName: 'Me', createdAt: i });
  const project: CollabProject = {
    id: 'project', name: 'Project', createdAt: 1, context: '', members: [],
    roomMessages: Array.from({ length: 115 }, (_, i) => message(i)),
    tasks: [{ id: 'reply', title: 'Reply', instructions: '', fileIds: [], status: 'completed', result: 'Reply in thread 12',
      roomMessageId: 'msg-12', targetDeviceId: 'worker', deviceId: 'worker', createdAt: 12, updatedAt: 12 }],
  };
  project.roomMessages![2].attachments = [{ id: 'note', projectId: project.id, name: 'note.txt', size: 2, sha256: '', createdAt: 2 }];
  const render = (data: CollabProject, space?: { id: string; name: string; createdAt: number }) => act(async () => {
    root.render(createElement(CollaborationRoom, { project: data, space, busy: false, agents: [], assign() {}, configure() {}, commit: async () => undefined }));
  });
  const threads = () => [...document.querySelectorAll<HTMLElement>('.room-thread')];
  try {
    await render(project);
    assert.equal(threads().length, 50);
    assert.ok(threads()[0].id.endsWith('msg-65'));
    const pane = document.querySelector<HTMLElement>('.room-history')!;
    Object.defineProperties(pane, { clientHeight: { value: 100 }, scrollHeight: { get: () => threads().length * 20 } });
    const scroll = (top: number) => act(async () => {
      pane.scrollTop = top;
      pane.dispatchEvent(new window.Event('scroll'));
    });
    const first = threads()[0];
    Object.defineProperty(first, 'getBoundingClientRect', { value: () => ({ top: threads().indexOf(first) * 20 - pane.scrollTop }) });
    await scroll(900);
    await scroll(10);
    assert.equal(threads().length, 100);
    assert.equal(pane.scrollTop, 1010);
    assert.equal(first.getBoundingClientRect().top, -10);
    const updated = { ...project, roomMessages: [...project.roomMessages!, message(115)] };
    await render(updated);
    assert.equal(threads().length, 101);
    assert.ok(threads()[0].id.endsWith('msg-15'));
    await act(async () => { [...document.querySelectorAll('button')].find(button => button.textContent === '附件历史')!.click(); });
    await act(async () => { document.querySelector<HTMLButtonElement>('.room-file-source button')!.click(); });
    assert.ok(threads()[0].id.endsWith('msg-2'));
    assert.equal(document.querySelector('.room-response')?.closest('article')?.id.endsWith('msg-12'), true);
    await act(async () => { document.querySelector<HTMLButtonElement>('.room-load-older')!.click(); });
    assert.equal(threads().length, 116);
    assert.equal(document.querySelector('.room-load-older'), null);
    const trimmed = { ...updated, roomMessages: [...updated.roomMessages.slice(1), message(116)] };
    await render(trimmed);
    assert.equal(threads().length, 116);
    assert.ok(threads()[0].id.endsWith('msg-1'));
    await render(updated, { id: 'other', name: 'Other', createdAt: 1 });
    assert.equal(threads().length, 0);
    await render(updated);
    assert.equal(threads().length, 50);
  } finally { await act(async () => root.unmount()); }
});
