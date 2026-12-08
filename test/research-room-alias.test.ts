import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject } from '../src/shared/collaboration.js';
import type { ResearchPanel } from '../web/src/research-room-draft.js';

test('research link resolves a unique project and preserves ordinary workspace and side panel routing', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format:'module', source:'', shortCircuit:true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  let url = new URL('https://example.org/workspace');
  const history = { state: {}, replaceState(_state: unknown, _title: string, next: URL) { url = new URL(next); } };
  for (const [key, value] of Object.entries({
    window, document, history, IS_REACT_ACT_ENVIRONMENT: true, requestAnimationFrame: (fn: FrameRequestCallback) => fn(0),
  })) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => previous ? Object.defineProperty(globalThis, key, previous) : Reflect.deleteProperty(globalThis, key));
  }
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'location');
  Object.defineProperty(globalThis, 'location', { configurable: true, get: () => url });
  t.after(() => previous ? Object.defineProperty(globalThis, 'location', previous) : Reflect.deleteProperty(globalThis, 'location'));
  const { createRoot } = await import('react-dom/client');
  const { default: CollaborationBoard } = await import('../web/src/collaboration-board.js');
  const root = createRoot(document.querySelector('main')!);
  const research: CollabProject = { id: 'research', name: '资料聊天室',
    context: '团队共同查资料、核对来源并整理结论。引用资料时请附可打开的来源链接。', createdAt: 1, members: [], tasks: [],
    roomMessages: [{ id: 'r', authorId: 'u', authorName: 'User', createdAt: 1, text: 'research discussion', targetDeviceIds: [] }] };
  const unrelated: CollabProject = { ...research, id: 'other', context: '',
    roomMessages: [{ ...research.roomMessages![0], text: 'unrelated discussion' }] };
  let instance = 0;
  async function open(query: string, projects: CollabProject[], researchPanel?: ResearchPanel) {
    url = new URL('https://example.org/workspace?' + query);
    const calls: Record<string, unknown>[] = [];
    const request = async <T,>(action: string, data: Record<string, unknown>) => {
      if (action === 'collab.list') { calls.push(data); return { projects, viewerId: 'u' } as T; }
      assert.equal(action, 'collab.files.list');
      return { files: [] } as T;
    };
    await act(async () => root.render(createElement(CollaborationBoard, {
      key: ++instance, researchPanel, view: 'board', setView() {}, deviceIds: [], onlineIds: [], labels: {},
      revision: 1, isOwner: false, onClose() {}, relayOnline: true, request,
    })));
    return calls;
  }
  try {
    const alias = 'research=1&section=room';
    const calls = await open(alias + '&workspace=stale&project=other&run=stale&keep=yes', [unrelated, research]);
    assert.match(document.querySelector('.project-room')!.textContent!, /research discussion/);
    assert.equal(url.searchParams.get('project'), 'research');
    assert.equal(url.searchParams.get('section'), 'room');
    assert.equal(url.searchParams.get('keep'), 'yes');
    for (const key of ['research', 'workspace', 'run']) assert.equal(url.searchParams.has(key), false);
    assert.equal(calls.some(call => call.projectId === 'other' || call.workspaceId), false);
    assert.equal(calls.at(-1)?.projectId, 'research');
    for (const projects of [[unrelated], [unrelated, research, { ...research, id: 'duplicate' }]]) {
      await open(alias, projects);
      assert.match(document.body.textContent!, /未找到唯一的资料聊天室/);
      assert.equal(document.querySelector('.project-room'), null);
      assert.equal(url.searchParams.has('project'), false);
    }
    await open('project=other&section=room', [research, unrelated]);
    assert.match(document.querySelector('.project-room')!.textContent!, /unrelated discussion/);
    const download = document.querySelector('.workspace-head-actions a[href="/download.html"]');
    assert.equal(download?.getAttribute('target'), '_blank');
    assert.ok(download?.getAttribute('rel')?.split(' ').includes('noopener'));
    await open(alias, [unrelated, research], { accountId: 'wrong-account', origin: 'chrome-extension://' + 'a'.repeat(32), channel: 'a'.repeat(32) });
    assert.match(document.body.textContent!, /请登录资料项目所在的团队账号/);
    assert.equal(document.querySelector('.project-room'), null);
    assert.equal(document.querySelector('.collab-head'), null);
    assert.equal(document.querySelector('a[href="/download.html"]'), null);
  } finally { await act(async () => root.unmount()); }
});
