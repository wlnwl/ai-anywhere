import assert from 'node:assert/strict';
import { register } from 'node:module';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import type { CollabProject, CollabTask } from '../src/shared/collaboration.js';

test('room threads keep each worker’s evidence and reply background on the originating reply', async t => {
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
  const { setPalette } = await import('../web/src/appearance.js');
  const root = createRoot(document.getElementById('root')!);
  const sent = Date.UTC(2026, 0, 1);
  t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: sent + 10_000 });
  const message = (id: string, at: number) => ({
    id, authorId: 'user', authorName: 'Owner', text: id, createdAt: at, targetDeviceIds: [],
  });
  function reply(id: string, roomMessageId: string, status: CollabTask['status'], data: Partial<CollabTask> = {}): CollabTask {
    return { id, roomMessageId, title: id, instructions: '', fileIds: [], roomAgentName: id, targetDeviceId: id,
      deviceId: id, createdAt: sent, updatedAt: sent + 6_000, result: '', status, ...data };
  }
  const codex = reply('Codex', 'one', 'running', { roomProgress: {
    claimedAt: sent + 300, events: [{ kind: 'received', at: sent + 450 }, { kind: 'testing', at: sent + 2500 }],
  } });
  const reviewer = reply('AGY', 'one', 'running', { approval: { id: 'approval', summary: 'Review file?', decision: null } });
  const old = reply('Dot', 'two', 'completed', { result: 'Existing reply' });
  const queued = reply('Cue', 'two', 'queued');
  const first = 'api:dot:d', second = 'api:dot:h';
  const project: CollabProject = { id: 'room', name: 'Room', context: '', createdAt: sent,
    members: [first, second].map(deviceId => ({ deviceId, workspace: '', enabled: true })),
    roomMessages: [{ ...message('one', sent), targetDeviceIds: ['Codex', 'AGY', 'Missing'] }, message('two', sent + 1000)],
    tasks: [codex, reviewer, old, queued] };
  const decisions: unknown[] = [];
  const render = (tasks: CollabTask[]) => act(async () => {
    root.render(createElement(CollaborationRoom, { project: { ...project, tasks }, busy: false, agents: [], canApproveRoomTools: true,
      configure() {}, assign() {}, commit: async (action, payload) => { decisions.push({ action, payload }); return undefined; } }));
  });
  function worker(thread: string, name: string) {
    const rows = [...document.querySelectorAll<HTMLElement>(`article[id$="-message-${thread}"] .room-response`)];
    const row = rows.find(el => el.querySelector('.room-byline strong')?.textContent === name);
    assert.ok(row, `reply for ${name} in ${thread}`);
    return row;
  }
  const heading = (row: HTMLElement) => row.querySelector('summary')!.textContent;
  const receipt = (thread: string) => document.querySelector(`article[id$="-message-${thread}"] .room-thread-receipt`)?.textContent;
  const steps = (row: HTMLElement) => [...row.querySelectorAll('li')].map(li => li.querySelector('span')!.textContent);
  async function expand(row: HTMLElement) {
    // Linkedom supplies no default action for <summary>. Dispatch the native state after a click.
    const details = row.querySelector('details')!;
    await act(async () => {
      details.querySelector('summary')!.click();
      details.open = true;
      details.dispatchEvent(new window.Event('toggle'));
    });
  }
  try {
    await render(project.tasks);
    const running = worker('one', 'Codex'), approval = worker('one', 'AGY');
    const legacy = worker('two', 'Dot'), waiting = worker('two', 'Cue');
    assert.equal(document.querySelectorAll('.room-response').length, 4);
    assert.match(receipt('one')!, /已回复 0\/3.*Codex 回复中.*AGY 待审批/);
    assert.match(receipt('two')!, /已回复 1\/2.*Cue 排队中/);
    assert.equal(heading(running), '已启动测试或检查');
    assert.equal(heading(approval), '等待你批准');
    assert.equal(heading(waiting), '等待节点领取');
    assert.deepEqual(steps(legacy), ['中继收到消息', '回复完成']);
    assert.match(legacy.textContent!, /Existing reply/);
    assert.equal(running.querySelector('details p'), null);
    await expand(running);
    assert.match(running.querySelector('details p')!.textContent!, /00:10/);
    assert.equal(running.querySelector('li:last-child span:last-child')?.textContent, '+2.5 s');
    await act(async () => t.mock.timers.tick(1000));
    assert.match(running.querySelector('details p')!.textContent!, /00:11/);
    assert.equal(waiting.querySelector('details p'), null);
    await expand(waiting);
    assert.match(waiting.querySelector('details p')!.textContent!, /00:10/);
    assert.deepEqual(steps(waiting), ['中继收到消息']);
    await act(async () => approval.querySelector<HTMLButtonElement>('.collab-approval-actions button')!.click());
    assert.deepEqual(decisions, [{ action: 'collab.decideApproval',
      payload: { projectId: 'room', taskId: 'AGY', approvalId: 'approval', decision: 'allow' } }]);

    const completed = { ...codex, status: 'completed' as const, result: 'Tests passed', updatedAt: sent + 12000 };
    const failed = { ...reviewer, status: 'failed' as const, result: 'worker_disconnected' };
    await render([completed, failed, old, { ...queued, status: 'cancelled' }]);
    assert.match(receipt('one')!, /已回复 1\/3.*AGY 回复失败/);
    assert.match(receipt('two')!, /已回复 1\/2.*Cue 已取消/);
    assert.match(worker('one', 'Codex').textContent!, /Tests passed/);
    assert.equal(worker('one', 'Codex').querySelector('details p'), null);
    assert.match(worker('one', 'AGY').querySelector('.collab-error')!.textContent!, /worker_disconnected/);
    assert.equal(worker('one', 'AGY').querySelector('.collab-approval-actions'), null);
    assert.equal(heading(worker('two', 'Cue')), '已取消');
    assert.deepEqual(steps(worker('two', 'Cue')), ['中继收到消息', '已取消']);
    assert.doesNotMatch(document.querySelector('article[id$="-message-two"]')!.textContent!, /Tests passed|worker_disconnected/);

    const twin = (id: string, thread: string, agentId: string) => reply(id, thread, 'completed', {
      targetDeviceId: agentId, roomAgentName: '同名 Dot', result: id,
    });
    await render([twin('dot-a', 'one', first), twin('dot-b', 'one', second), twin('dot-a-again', 'two', first)]);
    const bubbles = () => [...document.querySelectorAll<HTMLElement>('[data-assistant-reply]')];
    const surfaces = () => bubbles().map(bubble => bubble.style.getPropertyValue('--reply-surface'));
    const night = surfaces();
    assert.equal(night.length, 3);
    assert.ok(bubbles().every(row => row.matches('.room-response') && row.style.getPropertyValue('--reply-identity')));
    assert.ok(night.every(surface => /^#[0-9A-F]{6}$/i.test(surface)));
    assert.notEqual(night[0], night[1]);
    assert.equal(night[0], night[2]);
    assert.equal(document.querySelectorAll('.room-post:not(.room-response) [data-assistant-reply]').length, 0);
    await act(async () => setPalette('github-light'));
    const day = surfaces();
    assert.notEqual(day[0], night[0]);
    assert.notEqual(day[0], day[1]);
    assert.equal(day[0], day[2]);
  } finally { await act(async () => root.unmount()); }
});
