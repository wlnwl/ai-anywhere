import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import test from 'node:test';
import { parseHTML } from 'linkedom';
import { act, createElement } from 'react';
import { createRoot } from 'react-dom/client';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { TaskFlowControls } from '../web/src/task-flow-controls.js';

test('workbench controls record release, unlink the selected task issue, and cancel a scheduled task', async () => {
  const board = new CollaborationBoard(null, () => []);
  const identity = (id: string) => id;
  const admin = { id: 'admin', name: '用户甲', owner: true };
  const projectId = board.edit('collab.createProject', { name: 'QA' }, identity).project.id;
  const gateId = randomUUID(), jobId = randomUUID();
  board.manageFlow('collab.addDecisionGate', { projectId, gateId, title: '审阅补丁' }, admin);
  board.manageFlow('collab.linkIssue', { projectId, taskId: gateId, operation: 'add', url: 'https://github.com/example/tool/issues/42' }, admin);
  board.edit('collab.addTask', { projectId, title: '定时验证', notBefore: Date.now() + 60_000, scheduleId: jobId }, identity, [], admin.id);
  const { window, document } = parseHTML('<html><body><div id="root"></div></body></html>');
  const globals = { window, document, IS_REACT_ACT_ENVIRONMENT: true };
  const previous = Object.keys(globals).map(key => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
  for (const [key, value] of Object.entries(globals)) Object.defineProperty(globalThis, key, { value, configurable: true });
  const root = createRoot(document.getElementById('root')!);
  let isOwner = false;
  const render = () => root.render(createElement(TaskFlowControls, {
    projectId, owner: isOwner, busy: false, tasks: board.list().projects[0].tasks, viewerId: isOwner ? admin.id : 'member',
    commit: async (action, payload) => { const { project } = board.manageFlow(action, payload, admin); render(); return project; }
  }));
  const button = (text: string) => Array.from(document.querySelectorAll('button')).find(item => item.textContent === text);
  try {
    await act(render);
    assert.equal(button('放行'), undefined);
    assert.equal(button('取消定时'), undefined);
    assert.equal(button('解除关联'), undefined);
    assert.equal(document.querySelector('a')?.getAttribute('href'), 'https://github.com/example/tool/issues/42');
    isOwner = true;
    await act(render);
    for (const label of ['放行', '解除关联', '取消定时']) {
      const control = button(label);
      assert.ok(control, label); await act(async () => { control.click(); });
    }
    assert.match(document.body.textContent!, /已放行 · 用户甲/);
    assert.match(document.body.textContent!, /已取消/);
    assert.equal(document.querySelector('a'), null);
    assert.equal(board.list().projects[0].tasks.find(task => task.id === jobId)?.status, 'cancelled');
  } finally {
    await act(async () => root.unmount());
    for (const [key, previousValue] of previous) {
      if (previousValue) Object.defineProperty(globalThis, key, previousValue);
      else Reflect.deleteProperty(globalThis, key);
    }
  }
});
