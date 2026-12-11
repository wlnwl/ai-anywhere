import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';
import { startWorkspaceList } from '../web/src/workspace-first-read.js';

test('the first workspace read asks for device counts only in the global task center', () => {
  const sent: Record<string, unknown>[] = [];
  const request = async (_: string, payload: Record<string, unknown>) => sent.push(payload);
  startWorkspaceList(request, '?center=tasks&project=team', false);
  startWorkspaceList(request, '?center=deliveries', false);
  startWorkspaceList(request, '?center=tasks', true);
  assert.deepEqual(sent, [{ projectId: 'team', includeDirectDevices: true }, { projectId: '' }, { projectId: '' }]);
});

test('task and delivery centers separate managed rounds, authorize downloads, inspect patches and return to the original workspace', async t => {
  register('data:text/javascript,' + encodeURIComponent(`export function load(url, context, next) {
    return url.endsWith('.css') ? { format: 'module', source: '', shortCircuit: true } : next(url, context);
  }`), import.meta.url);
  const { window, document } = parseHTML('<html><body><main></main></body></html>');
  Object.assign(window.HTMLElement.prototype, {
    showModal() { this.setAttribute('open', ''); }, close() { this.removeAttribute('open'); },
    scrollIntoView() {},
  });
  Object.defineProperty(document, 'oninput', { value: null, configurable: true });
  const address = new URL('https://team.test/workspace?center=tasks');
  const access: string[] = [];
  const globals = { window, document, location: address, IS_REACT_ACT_ENVIRONMENT: true,
    requestAnimationFrame: (cb: FrameRequestCallback) => cb(0),
    fetch: async (url: string, options: RequestInit) => {
      assert.equal(new Headers(options.headers).get('Authorization'), 'Bearer ticket');
      access.push(url);
      return new Response('test');
    },
    history: { replaceState(_state: unknown, _title: string, url: URL) { address.href = url.href; } } };
  for (const [key, value] of Object.entries(globals)) {
    const old = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { value, configurable: true });
    t.after(() => old ? Object.defineProperty(globalThis, key, old) : Reflect.deleteProperty(globalThis, key));
  }
  const { createRoot } = await import('react-dom/client');
  const { default: Board } = await import('../web/src/collaboration-board.js');
  const { workEntries, reportText } = await import('../web/src/work-center.js');
  const { verifyAttachment } = await import('../web/src/room-attachments.js');
  const root = createRoot(document.querySelector('main')!);
  const bare: CollabProject = { name: 'One', id: '1', context: '', createdAt: 1, members: [], tasks: [] };
  const bytes = 'test';
  const file = { id: 'file', projectId: '2', sha256: createHash('sha256').update(bytes).digest('hex'), size: 4, name: 'report.txt', createdAt: 2 };
  const signal = new AbortController().signal;
  await assert.rejects(verifyAttachment(new Blob(['fake']), file, signal), /integrity/);
  await assert.rejects(verifyAttachment(new Blob(['t']), file, signal), /integrity/);
  const multi = Buffer.alloc(2 * 1024 * 1024 + 1, 75);
  await verifyAttachment(new Blob([multi]), { size: multi.length, sha256: createHash('sha256').update(multi).digest('hex') }, signal);
  const base: CollabTask = { id: 'task', roomMessageId: 'post', roomCourtRun: 1, roomAgentName: 'Lead', status: 'completed',
    targetDeviceId: 'pc', deviceId: 'pc', fileIds: [], createdAt: 1, updatedAt: 1, result: 'Done', instructions: 'A', title: 'test' };
  const team: CollabProject = { ...bare, id: '2', name: 'Two', workspaces: [{ id: 'space', name: 'Android', createdAt: 1 }],
    roomMessages: [{ id: 'post', authorId: 'owner', authorName: 'owner', text: 'Upgrade flow', workspaceId: 'space', createdAt: 2,
      targetDeviceIds: ['pc'] }], tasks: [
      { ...base, id: 'previous', roomManaged: { phase: 'summary', verdict: 'blocked', attempt: 3 }, result: 'Earlier failed' },
      { ...base, roomCourtRun: 2, roomManaged: { phase: 'work', attempt: 1 }, publicationArtifacts: [file], worktreePatchHash: '12345',
        publicationTests: [{ command: 'node --test', exitCode: 0 }], updatedAt: 3 },
      { ...base, roomCourtRun: 2, id: 'verify', roomManaged: { phase: 'acceptance', attempt: 1, failureKind: 'evidence', recovery: 'verify',
        verdict: 'rework', reason: 'Missing record' } },
      { ...base, roomCourtRun: 2, id: 'summary', updatedAt: 5, roomManaged: { phase: 'summary', attempt: 2, verdict: 'passed' } },
    ] };
  const active: CollabProject = { ...bare, tasks: [{ ...base, id: 'waiting', status: 'running', roomMessageId: undefined,
    roomCourtRun: undefined, title: 'Release', approval: { id: 'tool', summary: 'Device access', decision: null } }] };
  const projects = [active, team];
  const rows = workEntries(projects, 'tasks');
  assert.deepEqual(rows.map(row => row.state), ['completed', 'attention']);
  assert.match(reportText(rows[0]), /report.txt/);
  assert.equal(workEntries(projects, 'deliveries').length, 2);
  const requests: string[] = [];
  const request = async <T,>(action: string, payload: Record<string, unknown>) => {
    requests.push(action);
    if (action === 'collab.list') return { projects, viewerId: 'owner', directDevices: payload.includeDirectDevices ?
      [{ deviceId: 'pc', name: 'Workstation', online: true, approval: 1, partial: true },
       { deviceId: 'server', name: 'Cluster', online: false, approval: 6, running: 9 }] : undefined } as T;
    if (action === 'collab.taskPatch') {
      assert.deepEqual(payload, { projectId: '2', taskId: 'task' });
      return { content: 'diff --git a/demo b/demo' } as T;
    }
    if (action === 'collab.roomAttachmentGrant') {
      assert.deepEqual(payload, { projectId: '2' });
      return { url: '/api/room-attachments/2', expiresAt: Date.now() + 60000, token: 'ticket' } as T;
    }
    if (action === 'collab.room.received') return { project: team } as T;
    throw Error(action);
  };
  function find(selector: string) {
    const element = document.querySelector<HTMLElement>(selector);
    assert.ok(element, selector);
    return element;
  }
  const click = (selector: string) => act(async () => find(selector).click());
  try {
    await act(async () => root.render(createElement(Board, { view: 'board', setView() {}, onClose() {}, isOwner: true,
      relayOnline: true, request, revision: 0, deviceIds: ['pc'], onlineIds: ['pc'], labels: {} })));
    assert.match(find('.center-direct').textContent!, /运行 — · 审批 1\+/);
    assert.doesNotMatch(find('.center-direct').textContent!, /审批 6/);
    assert.equal(document.querySelectorAll('.center-list button').length, 2);
    assert.match(find('.center-stages').textContent!, /缺少凭据 · 仅补验/);
    await click('.center-counts button:nth-child(2)');
    assert.match(find('.center-details').textContent!, /Device access/);
    await click('.work-center > header button:nth-child(2)');
    assert.equal(address.searchParams.get('center'), 'deliveries');
    assert.equal(document.querySelectorAll('.center-list button').length, 2);
    await click('.center-counts button:nth-child(2)');
    assert.equal(document.querySelectorAll('.center-list button').length, 1);
    assert.equal(access.length, 0);
    await click('.center-delivery .room-attachment-item button');
    assert.deepEqual(access, ['/api/room-attachments/2/file']);
    assert.equal(find('.center-delivery .room-attachment-item pre').textContent, 'test');
    await click('.center-patch button');
    assert.match(find('.center-patch pre').textContent!, /diff --git/);
    await click('.center-tools .collab-primary');
    assert.equal(document.querySelector('.work-center'), null);
    assert.equal(address.searchParams.has('center'), false);
    assert.equal(address.searchParams.get('project'), '2');
    assert.equal(address.searchParams.get('workspace'), 'space');
    assert.match(find('.room-thread').textContent!, /Upgrade flow/);
    assert.ok(!requests.some(action => action === 'collab.room.send'));
  } finally { await act(async () => root.unmount()); }
});
